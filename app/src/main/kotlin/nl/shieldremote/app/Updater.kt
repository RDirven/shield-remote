package nl.shieldremote.app

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInstaller
import android.net.Uri
import android.provider.Settings
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

data class Release(val version: String, val notes: String, val apkUrl: String, val size: Long)

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object UpToDate : UpdateState
    data class Available(val release: Release) : UpdateState
    data class Downloading(val percent: Int) : UpdateState
    data object Installing : UpdateState
    data class Failed(val message: String, val release: Release? = null) : UpdateState
}

/** Haalt nieuwe versies op uit de GitHub-releases. Android weigert een APK met een andere handtekening. */
class Updater(private val context: Context) {

    /** Geeft de nieuwste release, of null als deze versie al de nieuwste is. */
    suspend fun check(): Release? = withContext(Dispatchers.IO) {
        val connection = open(BuildConfig.UPDATE_URL)
        try {
            when (val code = connection.responseCode) {
                200 -> Unit
                404 -> throw IOException("Er is nog geen versie gepubliceerd")
                403, 429 -> throw IOException("GitHub is even niet beschikbaar, probeer het later")
                else -> throw IOException("GitHub gaf fout $code")
            }
            val json = JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
            val tag = json.getString("tag_name")
            if (!isNewer(tag, BuildConfig.VERSION_NAME)) return@withContext null
            val assets = json.getJSONArray("assets")
            val apk = (0 until assets.length()).map(assets::getJSONObject).firstOrNull { it.getString("name").endsWith(".apk") }
                ?: throw IOException("Versie $tag heeft geen APK")
            Release(tag.removePrefix("v"), json.optString("body"), apk.getString("browser_download_url"), apk.getLong("size"))
        } catch (e: JSONException) {
            throw IOException("Onverwacht antwoord van GitHub", e)
        } finally {
            connection.disconnect()
        }
    }

    fun canInstall(): Boolean = context.packageManager.canRequestPackageInstalls()

    fun openInstallPermission() = context.startActivity(
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.fromParts("package", context.packageName, null))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
    )

    /** Downloadt en installeert. Bij succes sluit Android de app, dus dit keert dan meestal niet terug. */
    suspend fun install(release: Release, onProgress: (Int) -> Unit, onInstalling: () -> Unit) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            // De eerste keer vraagt Android nog om bevestiging, daarna kan het zonder.
            setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = withContext(Dispatchers.IO) { installer.createSession(params) }
        val result = CompletableDeferred<String?>()
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
                    PackageInstaller.STATUS_PENDING_USER_ACTION ->
                        IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)
                            ?.let { context.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    PackageInstaller.STATUS_SUCCESS -> result.complete(null)
                    PackageInstaller.STATUS_FAILURE_ABORTED -> result.complete("Installeren is geannuleerd")
                    PackageInstaller.STATUS_FAILURE_STORAGE -> result.complete("Te weinig opslagruimte")
                    PackageInstaller.STATUS_FAILURE_CONFLICT, PackageInstaller.STATUS_FAILURE_INCOMPATIBLE ->
                        result.complete("Deze versie past niet bij de geïnstalleerde app")
                    else -> result.complete(intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "Installeren mislukt")
                }
            }
        }
        val action = "${context.packageName}.INSTALL_RESULT"
        ContextCompat.registerReceiver(context, receiver, IntentFilter(action), ContextCompat.RECEIVER_NOT_EXPORTED)
        var committed = false
        try {
            withContext(Dispatchers.IO) {
                installer.openSession(id).use { session ->
                    download(release, session, onProgress)
                    val intent = Intent(action).setPackage(context.packageName)
                    val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
                    session.commit(PendingIntent.getBroadcast(context, id, intent, flags).intentSender)
                    committed = true
                }
            }
            onInstalling()
            result.await()?.let { throw IOException(it) }
        } finally {
            context.unregisterReceiver(receiver)
            if (!committed) runCatching { installer.abandonSession(id) }
        }
    }

    private suspend fun download(release: Release, session: PackageInstaller.Session, onProgress: (Int) -> Unit) {
        val job = kotlinx.coroutines.currentCoroutineContext()
        val connection = open(release.apkUrl)
        try {
            if (connection.responseCode != 200) throw IOException("Downloaden mislukt (fout ${connection.responseCode})")
            session.openWrite("app.apk", 0, release.size).use { output ->
                connection.inputStream.use { input ->
                    val buffer = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        job.ensureActive()
                        val n = input.read(buffer)
                        if (n < 0) break
                        output.write(buffer, 0, n)
                        total += n
                        onProgress((total * 100 / release.size.coerceAtLeast(1)).toInt().coerceAtMost(100))
                    }
                    if (total != release.size) throw IOException("De download is niet compleet")
                }
                session.fsync(output)
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun open(url: String) = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 10_000
        readTimeout = 20_000
        setRequestProperty("User-Agent", "shield-remote")
    }
}

fun isNewer(tag: String, current: String): Boolean {
    fun parts(v: String): List<Int>? = v.removePrefix("v").split(".").map { it.toIntOrNull() ?: return null }
    val a = parts(tag) ?: return false
    val b = parts(current) ?: return false
    for (i in 0 until maxOf(a.size, b.size)) {
        val difference = a.getOrElse(i) { 0 } - b.getOrElse(i) { 0 }
        if (difference != 0) return difference > 0
    }
    return false
}
