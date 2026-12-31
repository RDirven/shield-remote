package nl.shieldremote.protocol

import com.google.polo.wire.protobuf.PoloProto.Configuration
import com.google.polo.wire.protobuf.PoloProto.Options
import com.google.polo.wire.protobuf.PoloProto.OuterMessage
import com.google.polo.wire.protobuf.PoloProto.PairingRequest
import com.google.polo.wire.protobuf.PoloProto.Secret
import com.google.protobuf.ByteString
import com.google.protobuf.InvalidProtocolBufferException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.math.BigInteger
import java.net.Socket
import java.security.MessageDigest
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPublicKey
import javax.net.ssl.SSLSocket

/** Berekent het geheim uit beide certificaten en de code op de tv. */
internal object PairingSecret {
    fun compute(client: RSAPublicKey, server: RSAPublicKey, code: String): ByteArray {
        val clean = code.trim()
        if (!clean.matches(Regex("[0-9a-fA-F]{6}"))) {
            throw ShieldException.InvalidCode("De code bestaat uit 6 tekens (0-9, A-F)")
        }
        val bytes = clean.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val hash = MessageDigest.getInstance("SHA-256").run {
            for (n in listOf(client.modulus, client.publicExponent, server.modulus, server.publicExponent)) {
                update(unsigned(n))
            }
            update(bytes, 1, 2)
            digest()
        }
        // Het eerste codeteken-paar is een controlegetal: een tikfout zien we dus zonder de Shield te vragen.
        if (hash[0] != bytes[0]) throw ShieldException.InvalidCode("De code klopt niet")
        return hash
    }

    /** Big-endian zonder de extra nul die Java toevoegt voor het tekenbit. */
    private fun unsigned(n: BigInteger): ByteArray =
        n.toByteArray().let { if (it.size > 1 && it[0] == 0.toByte()) it.copyOfRange(1, it.size) else it }
}

/** Wat we van een Shield weten na het koppelen. */
data class PairedInfo(val fingerprint: String, val certificateName: String)

/**
 * Eén koppelpoging. [start] laat de code op de tv verschijnen; [finish] rondt af. Na een
 * [ShieldException.InvalidCode] blijft de poging open en mag [finish] opnieuw.
 */
class PairingSession(
    private val host: String,
    private val identity: ClientIdentity,
    private val clientName: String,
    private val port: Int = ShieldTls.PAIRING_PORT,
) : AutoCloseable {
    @Volatile private var raw: Socket? = null
    @Volatile private var closed = false
    private var socket: SSLSocket? = null

    suspend fun start() = io {
        val s = ShieldTls.connect(host, port, identity, null) {
            raw = it
            if (closed) it.close()
        }
        socket = s
        exchange(s, message { setPairingRequest(PairingRequest.newBuilder().setServiceName("atvremote").setClientName(clientName)) })
            .requireStep(OuterMessage::hasPairingRequestAck)
        val encoding = Options.Encoding.newBuilder()
            .setType(Options.Encoding.EncodingType.ENCODING_TYPE_HEXADECIMAL)
            .setSymbolLength(6)
        exchange(s, message {
            setOptions(Options.newBuilder().setPreferredRole(Options.RoleType.ROLE_TYPE_INPUT).addInputEncodings(encoding))
        }).requireStep(OuterMessage::hasOptions)
        exchange(s, message {
            setConfiguration(Configuration.newBuilder().setClientRole(Options.RoleType.ROLE_TYPE_INPUT).setEncoding(encoding))
        }).requireStep(OuterMessage::hasConfigurationAck)
    }

    suspend fun finish(code: String): PairedInfo = io {
        val s = socket ?: throw ShieldException.ConnectionLost("Koppelen is niet gestart")
        val server = ShieldTls.peerCertificate(s)
        val serverKey = server.publicKey as? RSAPublicKey
            ?: throw ShieldException.PairingRejected("Onverwacht sleuteltype: ${server.publicKey.algorithm}")
        val secret = PairingSecret.compute(identity.certificate.publicKey as RSAPublicKey, serverKey, code)
        exchange(s, message { setSecret(Secret.newBuilder().setSecret(ByteString.copyFrom(secret))) })
            .requireStep(OuterMessage::hasSecretAck)
        PairedInfo(server.keyFingerprint(), certificateName(server))
    }

    override fun close() {
        closed = true
        runCatching { raw?.close() }
    }

    private fun exchange(s: SSLSocket, request: OuterMessage): OuterMessage {
        Framing.write(s.outputStream, request)
        val bytes = Framing.read(s.inputStream)
            ?: throw ShieldException.ConnectionLost("De Shield verbrak de verbinding tijdens het koppelen")
        val reply = try {
            OuterMessage.parseFrom(bytes)
        } catch (e: InvalidProtocolBufferException) {
            throw ShieldException.PairingRejected("Onleesbaar antwoord: ${e.message}")
        }
        when (reply.status) {
            OuterMessage.Status.STATUS_OK -> return reply
            OuterMessage.Status.STATUS_BAD_SECRET -> throw ShieldException.PairingRejected("De Shield keurde de code af")
            else -> throw ShieldException.PairingRejected("De Shield weigerde het koppelen (${reply.status})")
        }
    }

    private fun OuterMessage.requireStep(expected: (OuterMessage) -> Boolean) {
        if (!expected(this)) throw ShieldException.PairingRejected("Onverwacht antwoord tijdens het koppelen")
    }

    private fun message(fill: OuterMessage.Builder.() -> Unit): OuterMessage =
        OuterMessage.newBuilder().setProtocolVersion(2).setStatus(OuterMessage.Status.STATUS_OK).apply(fill).build()

    private suspend fun <T> io(block: () -> T): T = withContext(Dispatchers.IO) {
        closeOnCancel({ close() }) {
            try {
                block()
            } catch (e: IOException) {
                // Alleen bij een tikfout is de sessie nog bruikbaar.
                if (e !is ShieldException.InvalidCode) close()
                throw classify(e)
            }
        }
    }
}

/** Een Shield noemt zichzelf bijvoorbeeld "atvremote/darcy/darcy/SHIELD Android TV/XX:XX:XX:XX:XX:XX". */
internal fun certificateName(certificate: X509Certificate): String {
    val cn = Regex("CN=([^,]+)").find(certificate.subjectX500Principal.name)?.groupValues?.get(1).orEmpty()
    val parts = cn.split("/")
    return if (parts.size > 1) parts[parts.size - 2] else cn
}
