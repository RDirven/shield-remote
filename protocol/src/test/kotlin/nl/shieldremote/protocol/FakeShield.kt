package nl.shieldremote.protocol

import com.google.polo.wire.protobuf.PoloProto.Configuration
import com.google.polo.wire.protobuf.PoloProto.ConfigurationAck
import com.google.polo.wire.protobuf.PoloProto.Options
import com.google.polo.wire.protobuf.PoloProto.OuterMessage
import com.google.polo.wire.protobuf.PoloProto.PairingRequestAck
import com.google.polo.wire.protobuf.PoloProto.SecretAck
import nl.shieldremote.protocol.wire.RemoteProto.RemoteAppInfo
import nl.shieldremote.protocol.wire.RemoteProto.RemoteConfigure
import nl.shieldremote.protocol.wire.RemoteProto.RemoteDeviceInfo
import nl.shieldremote.protocol.wire.RemoteProto.RemoteImeKeyInject
import nl.shieldremote.protocol.wire.RemoteProto.RemoteKeyCode
import nl.shieldremote.protocol.wire.RemoteProto.RemoteMessage
import nl.shieldremote.protocol.wire.RemoteProto.RemotePingRequest
import nl.shieldremote.protocol.wire.RemoteProto.RemoteSetActive
import nl.shieldremote.protocol.wire.RemoteProto.RemoteStart
import nl.shieldremote.protocol.wire.RemoteProto.RemoteTextFieldStatus
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.security.KeyStore
import java.security.interfaces.RSAPublicKey
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager
import kotlin.concurrent.thread

/**
 * Nagebouwde Shield met echte TLS, gebaseerd op het gedrag dat androidtvremote2 verwacht.
 * Bewijst dat onze kant klopt met die beschrijving, niet dat een echte Shield zich zo gedraagt.
 */
class FakeShield(pairingPort: Int = 0, remotePort: Int = 0, private val log: (String) -> Unit = {}) : AutoCloseable {
    val identity = ClientIdentity.generate("atvremote/darcy/darcy/SHIELD Android TV/00:11:22:33:44:55")
    private val paired = ConcurrentHashMap.newKeySet<String>()
    val received = CopyOnWriteArrayList<RemoteMessage>()
    private val clients = CopyOnWriteArrayList<SSLSocket>()

    @Volatile var code: String? = null
    @Volatile var isOn = false
    @Volatile var reactToPower = true
    @Volatile var reactToLaunch = true
    val ignoredLinks: MutableSet<String> = ConcurrentHashMap.newKeySet()

    private val pairing = serverSocket(pairingPort, requirePaired = false)
    private val remote = serverSocket(remotePort, requirePaired = true)
    val pairingPort get() = pairing.localPort
    val remotePort get() = remote.localPort

    init {
        accept(pairing, ::servePairing)
        accept(remote, ::serveRemote)
    }

    fun trust(client: ClientIdentity) = paired.add(client.certificate.keyFingerprint())

    fun dropConnections() = clients.forEach { it.close() }

    override fun close() {
        pairing.close()
        remote.close()
        dropConnections()
    }

    private fun serverSocket(port: Int, requirePaired: Boolean): SSLServerSocket {
        val store = KeyStore.getInstance("PKCS12").apply {
            load(null)
            setKeyEntry("k", identity.privateKey, CharArray(0), arrayOf(identity.certificate))
        }
        val keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(store, CharArray(0)) }
        val trust = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) {
                if (requirePaired && chain[0].keyFingerprint() !in paired) throw CertificateException("unknown client")
            }
            override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) = Unit
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }
        val context = SSLContext.getInstance("TLS").apply { init(keys.keyManagers, arrayOf(trust), null) }
        return (context.serverSocketFactory.createServerSocket(port, 50, InetAddress.getLoopbackAddress()) as SSLServerSocket).apply { needClientAuth = true }
    }

    private fun accept(server: ServerSocket, serve: (SSLSocket) -> Unit) = thread(isDaemon = true) {
        while (!server.isClosed) {
            val socket: Socket = runCatching { server.accept() }.getOrNull() ?: break
            thread(isDaemon = true) {
                runCatching { (socket as SSLSocket).use(serve) }.onFailure { log("verbinding beëindigd: $it") }
            }
        }
    }

    private fun servePairing(socket: SSLSocket) {
        val client = socket.session.peerCertificates[0] as X509Certificate
        fun reply(fill: OuterMessage.Builder.() -> Unit) = Framing.write(
            socket.outputStream,
            OuterMessage.newBuilder().setProtocolVersion(2).setStatus(OuterMessage.Status.STATUS_OK).apply(fill).build(),
        )
        while (true) {
            val message = OuterMessage.parseFrom(Framing.read(socket.inputStream) ?: return)
            when {
                message.hasPairingRequest() -> reply { setPairingRequestAck(PairingRequestAck.newBuilder().setServerName("Shield")) }
                message.hasOptions() -> reply { setOptions(Options.getDefaultInstance()) }
                message.hasConfiguration() -> {
                    check(message.configuration.clientRole == Options.RoleType.ROLE_TYPE_INPUT)
                    code = codeFor(client, "A1B2").also { log("KOPPELCODE: $it") }
                    reply { setConfigurationAck(ConfigurationAck.getDefaultInstance()) }
                }
                message.hasSecret() -> {
                    val expected = PairingSecret.compute(client.publicKey as RSAPublicKey, identity.certificate.publicKey as RSAPublicKey, code!!)
                    if (!expected.contentEquals(message.secret.secret.toByteArray())) {
                        reply { setStatus(OuterMessage.Status.STATUS_BAD_SECRET) }
                        return
                    }
                    paired.add(client.keyFingerprint())
                    log("gekoppeld")
                    reply { setSecretAck(SecretAck.newBuilder().setSecret(message.secret.secret)) }
                }
            }
        }
    }

    /** Onafhankelijke berekening van de code zoals de tv die toont. */
    private fun codeFor(client: X509Certificate, nonce: String): String {
        fun strip(b: ByteArray) = b.dropWhile { it == 0.toByte() }.toByteArray()
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        for (key in listOf(client.publicKey, identity.certificate.publicKey)) {
            digest.update(strip((key as RSAPublicKey).modulus.toByteArray()))
            digest.update(strip(key.publicExponent.toByteArray()))
        }
        digest.update(byteArrayOf(0xA1.toByte(), 0xB2.toByte()))
        return "%02X".format(digest.digest()[0]) + nonce
    }

    private fun serveRemote(socket: SSLSocket) {
        socket.startHandshake()
        clients.add(socket)
        fun send(message: RemoteMessage.Builder) = synchronized(socket) { Framing.write(socket.outputStream, message.build()) }
        fun start() = send(RemoteMessage.newBuilder().setRemoteStart(RemoteStart.newBuilder().setStarted(isOn)))
        fun app(name: String) = send(
            RemoteMessage.newBuilder().setRemoteImeKeyInject(
                RemoteImeKeyInject.newBuilder()
                    .setAppInfo(RemoteAppInfo.newBuilder().setAppPackage(name).setCounter(5))
                    .setTextFieldStatus(RemoteTextFieldStatus.newBuilder().setCounterField(141)),
            ),
        )
        send(
            RemoteMessage.newBuilder().setRemoteConfigure(
                RemoteConfigure.newBuilder().setCode1(622)
                    .setDeviceInfo(RemoteDeviceInfo.newBuilder().setVendor("NVIDIA").setModel("SHIELD Android TV")),
            ),
        )
        thread(isDaemon = true) {
            runCatching {
                while (true) {
                    Thread.sleep(5000)
                    send(RemoteMessage.newBuilder().setRemotePingRequest(RemotePingRequest.newBuilder().setVal1(7)))
                }
            }
        }
        while (true) {
            val message = RemoteMessage.parseFrom(Framing.read(socket.inputStream) ?: return)
            received.add(message)
            when {
                message.hasRemoteConfigure() ->
                    send(RemoteMessage.newBuilder().setRemoteSetActive(RemoteSetActive.newBuilder().setActive(622)))
                message.hasRemoteSetActive() -> {
                    start()
                    app(LAUNCHER)
                }
                message.hasRemoteKeyInject() -> {
                    log("toets ${message.remoteKeyInject.keyCode}")
                    when (message.remoteKeyInject.keyCode) {
                        RemoteKeyCode.KEYCODE_POWER -> if (reactToPower) { isOn = !isOn; start() }
                        RemoteKeyCode.KEYCODE_HOME -> app(LAUNCHER)
                        else -> Unit
                    }
                }
                message.hasRemoteImeBatchEdit() -> log("tekst ${message.remoteImeBatchEdit.getEditInfo(0).textFieldStatus.value}")
                message.hasRemoteAppLinkLaunchRequest() -> {
                    val link = message.remoteAppLinkLaunchRequest.appLink
                    log("start $link")
                    if (reactToLaunch && link !in ignoredLinks) {
                        val byLink = when {
                            "netflix" in link -> "com.netflix.ninja"
                            "youtube" in link -> "com.google.android.youtube.tv"
                            else -> null
                        }
                        (link.substringAfter("market://launch?id=", "").ifEmpty { byLink })?.let(::app)
                    }
                }
            }
        }
    }

    companion object {
        const val LAUNCHER = "com.google.android.tvlauncher"
    }
}

fun main() {
    FakeShield(6467, 6466, ::println)
    println("Nagebouwde Shield luistert op 6466/6467 (vanuit de emulator: 10.0.2.2)")
    Thread.currentThread().join()
}
