package nl.shieldremote.protocol

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import nl.shieldremote.protocol.wire.RemoteProto.RemoteKeyCode
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException
import java.net.ServerSocket
import java.net.SocketException
import javax.net.ssl.SSLException
import javax.net.ssl.SSLHandshakeException

/** Echte TLS-verbindingen op localhost met [FakeShield]. */
abstract class ConnectionTestBase {
    protected val shield = FakeShield()
    protected val phone = ClientIdentity.generate()
    protected val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    protected val client = RemoteClient(scope, phone)

    @After fun cleanUp() {
        scope.cancel()
        shield.close()
    }

    protected fun target(fingerprint: String? = shield.identity.certificate.keyFingerprint()) =
        ShieldTarget("127.0.0.1", fingerprint, shield.remotePort)

    protected suspend fun connected() {
        shield.trust(phone)
        client.connect(target())
        withTimeout(10_000) { client.connection.first { it is ConnectionState.Connected } }
    }

    protected suspend fun failure() = withTimeout(10_000) {
        (client.connection.first { it is ConnectionState.Failed } as ConnectionState.Failed).error
    }

    protected fun powerPresses() = shield.received.count { it.remoteKeyInject.keyCode == RemoteKeyCode.KEYCODE_POWER }
}

class PairingAndErrorsTest : ConnectionTestBase() {
    @Test fun `koppelen, tikfout herstellen en daarna verbinden`() = runBlocking {
        PairingSession("127.0.0.1", phone, "Test", shield.pairingPort).use { session ->
            session.start()
            val code = shield.code!!
            for (wrong in listOf("12", "GGGGGG", (if (code[0] == '0') "1" else "0") + code.drop(1))) {
                try {
                    session.finish(wrong)
                    fail("$wrong had geweigerd moeten worden")
                } catch (_: ShieldException.InvalidCode) {
                }
            }
            val info = session.finish(" ${code.lowercase()} ")
            assertEquals("SHIELD Android TV", info.certificateName)
            client.connect(target(info.fingerprint))
            withTimeout(10_000) { client.connection.first { it is ConnectionState.Connected } }
        }
        Unit
    }

    @Test fun `zonder koppeling volgt NotPaired of ClosedEarly`() = runBlocking {
        client.connect(target())
        // Welke van de twee hangt af van of de TLS-melding aankomt vóór het sluiten.
        val error = withTimeout(10_000) {
            client.connection.map { (it as? ConnectionState.Failed)?.error ?: (it as? ConnectionState.Connecting)?.lastError }
                .first { it != null }
        }
        assertTrue("$error", error is ShieldException.NotPaired || error is ShieldException.ClosedEarly)
    }

    @Test fun `ander apparaat op hetzelfde adres wordt geweigerd`() = runBlocking {
        shield.trust(phone)
        client.connect(target("00"))
        assertTrue(failure() is ShieldException.WrongDevice)
    }

    @Test fun `niet bereikbaar blijft opnieuw proberen`() = runBlocking {
        val port = ServerSocket(0).use { it.localPort }
        client.connect(ShieldTarget("127.0.0.1", null, port))
        val state = withTimeout(10_000) {
            client.connection.first { it is ConnectionState.Connecting && it.lastError != null } as ConnectionState.Connecting
        }
        assertTrue(state.lastError is ShieldException.Unreachable)
    }

    @Test fun `verbreken stopt ook een server die niet antwoordt`() = runBlocking {
        ServerSocket(0).use { silent ->
            client.connect(ShieldTarget("127.0.0.1", null, silent.localPort))
            delay(500)
            client.disconnect()
            withTimeout(3_000) { client.connection.first { it == ConnectionState.Disconnected } }
        }
        Unit
    }

    @Test fun `identiteit overleeft opslaan`() {
        val copy = ClientIdentity.decode(phone.encode())
        assertEquals(phone.certificate, copy.certificate)
        assertEquals(phone.privateKey, copy.privateKey)
    }

    @Test fun `weggevallen verbinding is geen koppelprobleem`() {
        fun lost(e: IOException) = assertTrue("$e", classify(e) is ShieldException.ConnectionLost)
        lost(SocketException("Connection reset"))
        lost(SSLException("Read error: ssl=0x7: I/O error during system call, Connection reset by peer"))
        lost(SSLHandshakeException("connection closed"))
        // Zo meldt Android (Conscrypt) een geweigerd certificaat.
        assertTrue(classify(SSLException("Read error: Failure in SSL library, tlsv1 alert certificate unknown")) is ShieldException.NotPaired)
    }
}

class PowerTest : ConnectionTestBase() {
    @Test fun `aan zet een ingeschakelde Shield nooit uit`() = runBlocking {
        shield.isOn = true
        connected()
        assertEquals(CommandResult.ALREADY_DONE, client.setPower(true))
        delay(200)
        assertEquals(0, powerPresses())
        assertEquals(CommandResult.CONFIRMED, client.setPower(false))
        assertFalse(shield.isOn)
        assertEquals(CommandResult.CONFIRMED, client.setPower(true))
        assertEquals(2, powerPresses())
    }

    @Test fun `dubbel tikken stuurt één keer power`() = runBlocking {
        shield.reactToPower = false
        connected()
        val first = async(Dispatchers.Default) { client.setPower(true) }
        delay(300)
        assertEquals(CommandResult.NOT_SENT, client.setPower(true))
        assertEquals(CommandResult.NOT_CONFIRMED, first.await())
        assertEquals(1, powerPresses())
    }
}

class LaunchTest : ConnectionTestBase() {
    @Test fun `app starten wordt gecontroleerd met de gemelde app`() = runBlocking {
        connected()
        val youtube = "com.google.android.youtube.tv"
        assertEquals(LaunchResult.Started(youtube), client.launchApp(listOf(youtube), setOf(youtube)))
        assertEquals("market://launch?id=$youtube", shield.received.last { it.hasRemoteAppLinkLaunchRequest() }.remoteAppLinkLaunchRequest.appLink)
        assertTrue(client.sendKey(RemoteKey.HOME))
        withTimeout(5_000) { client.state.first { it.currentApp == FakeShield.LAUNCHER } }
        shield.reactToLaunch = false
        assertEquals(LaunchResult.NotConfirmed, client.launchApp(listOf(youtube), setOf(youtube)))
    }
}

class LaunchFallbackAndTextTest : ConnectionTestBase() {
    @Test fun `valt terug op de volgende startmethode`() = runBlocking {
        shield.ignoredLinks += "dood://"
        connected()
        assertEquals(LaunchResult.Started("a.b.c"), client.launchApp(listOf("dood://", "a.b.c"), setOf("a.b.c")))
        assertEquals(LaunchResult.NotConfirmed, client.launchApp(listOf("dood://"), emptySet()))
    }

    @Test fun `tekst gebruikt de tellers van het actieve veld`() = runBlocking {
        connected()
        assertTrue(client.sendText("héllo"))
        withTimeout(5_000) { while (shield.received.none { it.hasRemoteImeBatchEdit() }) delay(20) }
        val edit = shield.received.first { it.hasRemoteImeBatchEdit() }.remoteImeBatchEdit
        assertEquals("héllo", edit.getEditInfo(0).textFieldStatus.value)
        assertEquals(5, edit.imeCounter)
        assertEquals(141, edit.fieldCounter)
    }

    @Test fun `herkent een Shield aan zijn certificaat`() = runBlocking {
        shield.trust(phone)
        assertEquals(shield.identity.certificate.keyFingerprint(), ShieldProbe.fingerprint("127.0.0.1", phone, shield.remotePort))
        assertNull(ShieldProbe.fingerprint("127.0.0.1", phone, ServerSocket(0).use { it.localPort }))
    }
}

class ReconnectTest : ConnectionTestBase() {
    @Test fun `verbindt opnieuw en gebruikt geen oude status`() = runBlocking {
        connected()
        val lost = async(Dispatchers.Default, start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            client.connection.first { it is ConnectionState.Connecting }
        }
        shield.dropConnections()
        withTimeout(5_000) { lost.await() }
        assertNull(client.state.value.isOn)
        assertFalse(client.sendKey(RemoteKey.POWER))
        withTimeout(10_000) { client.connection.first { it is ConnectionState.Connected } }
        assertEquals(0, powerPresses())
    }
}

class KeepAliveTest : ConnectionTestBase() {
    @Test fun `verbinding overleeft pings langer dan de stiltelimiet`() = runBlocking {
        connected()
        val changes = scope.launch { client.connection.first { it !is ConnectionState.Connected } }
        delay(18_000)
        assertTrue(changes.isActive)
    }
}
