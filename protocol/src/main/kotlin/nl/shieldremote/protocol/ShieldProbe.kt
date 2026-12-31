package nl.shieldremote.protocol

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.Socket

/** Herkent een Shield aan zijn certificaat, om hem terug te vinden na een nieuw IP-adres. */
object ShieldProbe {
    suspend fun fingerprint(host: String, identity: ClientIdentity, port: Int = ShieldTls.REMOTE_PORT): String? =
        withContext(Dispatchers.IO) {
            var raw: Socket? = null
            closeOnCancel({ runCatching { raw?.close() } }) {
                try {
                    ShieldTls.connect(host, port, identity, null) { raw = it }.use {
                        ShieldTls.peerCertificate(it).keyFingerprint()
                    }
                } catch (_: IOException) {
                    null
                }
            }
        }
}
