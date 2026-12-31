package nl.shieldremote.app

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.core.content.edit
import nl.shieldremote.protocol.ClientIdentity
import org.json.JSONArray
import org.json.JSONObject
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Een gekoppelde Shield. De [fingerprint] is de vaste herkenning; [host] mag veranderen. */
data class SavedShield(
    val fingerprint: String,
    val name: String,
    val host: String,
    val apps: List<TvApp> = AppCatalog.defaults,
    /** Per app de startmethode die op deze Shield het laatst werkte. */
    val workingLinks: Map<String, String> = emptyMap(),
)

class Storage(context: Context) {
    private val prefs = context.getSharedPreferences("shields", Context.MODE_PRIVATE)

    var shields: List<SavedShield>
        get() = JSONArray(prefs.getString("list", "[]")).objects().map { item ->
            SavedShield(
                fingerprint = item.getString("fingerprint"),
                name = item.getString("name"),
                host = item.getString("host"),
                apps = item.optJSONArray("apps")?.objects()?.map(::readApp) ?: AppCatalog.defaults,
                workingLinks = item.optJSONObject("links")?.let { o -> o.keys().asSequence().associateWith(o::getString) }.orEmpty(),
            )
        }
        set(value) = prefs.edit {
            val array = JSONArray()
            value.forEach { shield ->
                array.put(
                    JSONObject()
                        .put("fingerprint", shield.fingerprint)
                        .put("name", shield.name)
                        .put("host", shield.host)
                        .put("apps", JSONArray(shield.apps.map(::writeApp)))
                        .put("links", JSONObject(shield.workingLinks)),
                )
            }
            putString("list", array.toString())
        }

    var selected: String?
        get() = prefs.getString("selected", null)
        set(value) = prefs.edit { putString("selected", value) }

    var lastUpdateCheck: Long
        get() = prefs.getLong("updateCheck", 0)
        set(value) = prefs.edit { putLong("updateCheck", value) }

    /** Bekende apps bewaren we alleen als id, zodat verbeterde links met een update meekomen. */
    private fun writeApp(app: TvApp) = JSONObject().put("id", app.id).apply {
        if (AppCatalog.byId(app.id) == null) put("name", app.name)
    }

    private fun readApp(item: JSONObject): TvApp {
        val id = item.getString("id")
        return AppCatalog.byId(id) ?: AppCatalog.custom(item.optString("name", id), id)
    }

    private fun JSONArray.objects(): List<JSONObject> = List(length(), ::getJSONObject)

    /**
     * De privésleutel staat versleuteld (AES-GCM) opgeslagen; de AES-sleutel zit in de Android Keystore
     * en is daar niet uit te lezen. Is de opslag onleesbaar, dan maken we een nieuwe identiteit en
     * vervallen de koppelingen: die werken met een nieuwe sleutel toch niet meer.
     */
    fun loadOrCreateIdentity(): ClientIdentity {
        prefs.getString("identity", null)?.let { stored ->
            try {
                return ClientIdentity.decode(decrypt(Base64.decode(stored, Base64.NO_WRAP)))
            } catch (_: GeneralSecurityException) {
            } catch (_: IllegalArgumentException) {
            }
            shields = emptyList()
        }
        val identity = ClientIdentity.generate()
        prefs.edit(commit = true) {
            putString("identity", Base64.encodeToString(encrypt(identity.encode()), Base64.NO_WRAP))
        }
        return identity
    }

    private fun encrypt(plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, masterKey()) }
        return cipher.iv + cipher.doFinal(plain)
    }

    private fun decrypt(data: ByteArray): ByteArray {
        require(data.size > IV_SIZE)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, masterKey(), GCMParameterSpec(128, data, 0, IV_SIZE))
        return cipher.doFinal(data, IV_SIZE, data.size - IV_SIZE)
    }

    private fun masterKey(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(
                KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build(),
            )
            generateKey()
        }
    }

    private companion object {
        const val KEY_ALIAS = "identity-wrapper"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_SIZE = 12
    }
}
