package nl.shieldremote.protocol

import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.security.MessageDigest
import java.security.Principal
import java.security.PrivateKey
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509ExtendedKeyManager
import javax.net.ssl.X509ExtendedTrustManager

/** SHA-256 van de publieke sleutel, als vaste herkenning van een Shield (los van het IP-adres). */
fun X509Certificate.keyFingerprint(): String =
    MessageDigest.getInstance("SHA-256").digest(publicKey.encoded).joinToString("") { "%02x".format(it) }

internal object ShieldTls {
    const val REMOTE_PORT = 6466
    const val PAIRING_PORT = 6467
    const val CONNECT_TIMEOUT_MS = 5_000
    private const val HANDSHAKE_TIMEOUT_MS = 10_000

    /**
     * Opent een TLS-verbinding met ons clientcertificaat.
     *
     * Een Shield heeft een zelfondertekend certificaat, dus een CA-controle kan niet. In plaats daarvan
     * vergelijken we met [expectedFingerprint]. Die is alleen null bij het koppelen (waar de code op de
     * tv beide certificaten controleert) en bij de eerste verbinding direct daarna.
     *
     * [onSocket] krijgt de socket vóór het verbinden, zodat annuleren hem kan sluiten.
     */
    fun connect(
        host: String,
        port: Int,
        identity: ClientIdentity,
        expectedFingerprint: String?,
        onSocket: (Socket) -> Unit,
    ): SSLSocket {
        val plain = Socket()
        onSocket(plain)
        try {
            plain.connect(InetSocketAddress(host, port), CONNECT_TIMEOUT_MS)
        } catch (e: IOException) {
            plain.close()
            throw ShieldException.Unreachable(e)
        }
        try {
            plain.tcpNoDelay = true
            plain.soTimeout = HANDSHAKE_TIMEOUT_MS
            val context = SSLContext.getInstance("TLS")
            context.init(arrayOf(FixedKeyManager(identity)), arrayOf(PinningTrustManager(expectedFingerprint)), null)
            val socket = context.socketFactory.createSocket(plain, host, port, true) as SSLSocket
            socket.startHandshake()
            return socket
        } catch (e: IOException) {
            plain.close()
            throw classify(e)
        }
    }

    fun peerCertificate(socket: SSLSocket): X509Certificate =
        socket.session.peerCertificates.first() as X509Certificate

    /** Biedt altijd ons certificaat aan, ook als de server een lijst met andere uitgevers meestuurt. */
    private class FixedKeyManager(private val identity: ClientIdentity) : X509ExtendedKeyManager() {
        override fun chooseClientAlias(keyType: Array<out String>?, issuers: Array<out Principal>?, socket: Socket?) = ALIAS
        override fun chooseEngineClientAlias(keyType: Array<out String>?, issuers: Array<out Principal>?, engine: SSLEngine?) = ALIAS
        override fun getClientAliases(keyType: String?, issuers: Array<out Principal>?) = arrayOf(ALIAS)
        override fun getCertificateChain(alias: String?): Array<X509Certificate> = arrayOf(identity.certificate)
        override fun getPrivateKey(alias: String?): PrivateKey = identity.privateKey
        override fun getServerAliases(keyType: String?, issuers: Array<out Principal>?): Array<String>? = null
        override fun chooseServerAlias(keyType: String?, issuers: Array<out Principal>?, socket: Socket?): String? = null
    }

    private class PinningTrustManager(private val expected: String?) : X509ExtendedTrustManager() {
        private fun check(chain: Array<out X509Certificate>?) {
            val certificate = chain?.firstOrNull() ?: throw CertificateException("Geen certificaat")
            if (expected != null && certificate.keyFingerprint() != expected) {
                throw CertificateException(ShieldException.WrongDevice())
            }
        }

        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = check(chain)
        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?, socket: Socket?) = check(chain)
        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?, engine: SSLEngine?) = check(chain)
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?): Unit = throw CertificateException()
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?, socket: Socket?): Unit = throw CertificateException()
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?, engine: SSLEngine?): Unit = throw CertificateException()
        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }

    private const val ALIAS = "client"
}
