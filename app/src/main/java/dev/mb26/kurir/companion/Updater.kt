package dev.mb26.kurir.companion

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * In-app updates from the public GitHub releases: checks every few hours, shows a notification
 * when a newer version exists and installs it through the Android package installer.
 */
object Updater {
    private const val API = "https://api.github.com/repos/mb26-dev/kurir-companion/releases/latest"
    private const val CHECK_EVERY_MS = 6 * 60 * 60 * 1000L
    private const val NOTIF_ID = 2

    private val exec = Executors.newSingleThreadExecutor()
    private val http by lazy {
        Ha.http.newBuilder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(false) // never from https to http
            .build()
    }

    /** Newest released version, e.g. "0.3.2" (empty until the first check). */
    @Volatile var latest = ""
        private set
    @Volatile private var apkUrl = ""
    @Volatile private var lastCheck = 0L
    @Volatile private var notifiedFor = ""

    /** Human readable progress for the UI: checking, downloading, confirm, failed … */
    @Volatile var state = ""

    val available: Boolean get() = latest.isNotEmpty() && newer(latest, BuildConfig.VERSION_NAME)

    fun newer(a: String, b: String): Boolean {
        val x = a.split('.').map { it.filter(Char::isDigit).toIntOrNull() ?: 0 }
        val y = b.split('.').map { it.filter(Char::isDigit).toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(x.size, y.size)) {
            val p = x.getOrElse(i) { 0 }
            val q = y.getOrElse(i) { 0 }
            if (p != q) return p > q
        }
        return false
    }

    fun checkIfDue(ctx: Context) {
        if (System.currentTimeMillis() - lastCheck >= CHECK_EVERY_MS) check(ctx, manual = false)
    }

    fun check(ctx: Context, manual: Boolean) {
        val app = ctx.applicationContext
        lastCheck = System.currentTimeMillis()
        exec.execute {
            if (manual) state = "Checking …"
            try {
                val req = Request.Builder().url(API)
                    .header("Accept", "application/vnd.github+json")
                    .header("User-Agent", "kurir-companion/${BuildConfig.VERSION_NAME}")
                    .build()
                http.newCall(req).execute().use { r ->
                    if (!r.isSuccessful) throw IllegalStateException("GitHub answered ${r.code}")
                    val j = JSONObject(r.body?.string() ?: "{}")
                    val tag = j.optString("tag_name").removePrefix("v")
                    val assets = j.optJSONArray("assets")
                    var url = ""
                    if (assets != null) {
                        for (i in 0 until assets.length()) {
                            val a = assets.getJSONObject(i)
                            if (a.optString("name").endsWith(".apk") && a.optString("browser_download_url").startsWith("https://")) url = a.optString("browser_download_url")
                        }
                    }
                    if (tag.isNotEmpty() && url.isNotEmpty()) {
                        latest = tag
                        apkUrl = url
                    }
                }
                state = if (manual) (if (available) "" else "Up to date") else state
                if (available && notifiedFor != latest) {
                    notifiedFor = latest
                    EventLog.add("Update available: v$latest")
                    notifyUpdate(app)
                }
                CompanionService.instance?.publishStatus()
            } catch (e: Exception) {
                if (manual) state = "Check failed: ${e.message}"
                EventLog.add("Update check failed: ${e.message}")
            }
        }
    }

    private fun notifyUpdate(ctx: Context) {
        val pi = PendingIntent.getActivity(
            ctx, 1, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val n = Notification.Builder(ctx, App.UPDATES)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("Kurir Companion v$latest available")
            .setContentText("Tap to open the app and install the update")
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()
        ctx.getSystemService(NotificationManager::class.java).notify(NOTIF_ID, n)
    }

    /** Downloads the release APK and hands it to the package installer. Call from the UI. */
    fun install(ctx: Context) {
        val app = ctx.applicationContext
        val url = apkUrl
        if (url.isEmpty()) {
            state = "No update found yet"
            return
        }
        exec.execute {
            val file = File(app.cacheDir, "update.apk")
            try {
                state = "Downloading v$latest …"
                http.newCall(Request.Builder().url(url).header("User-Agent", "kurir-companion").build()).execute().use { r ->
                    if (!r.isSuccessful) throw IllegalStateException("download answered ${r.code}")
                    val body = r.body ?: throw IllegalStateException("empty download")
                    val total = body.contentLength()
                    body.byteStream().use { input ->
                        file.outputStream().use { out ->
                            val buf = ByteArray(64 * 1024)
                            var done = 0L
                            while (true) {
                                val n = input.read(buf)
                                if (n < 0) break
                                out.write(buf, 0, n)
                                done += n
                                if (total > 0) state = "Downloading v$latest … ${done * 100 / total}%"
                            }
                        }
                    }
                }
                state = "Installing …"
                val installer = app.packageManager.packageInstaller
                val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
                params.setAppPackageName(app.packageName)
                if (Build.VERSION.SDK_INT >= 31) {
                    // Lets later updates install without a prompt once this app is the installer of record.
                    params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
                }
                val id = installer.createSession(params)
                installer.openSession(id).use { s ->
                    s.openWrite("base.apk", 0, file.length()).use { out ->
                        file.inputStream().use { it.copyTo(out) }
                        s.fsync(out)
                    }
                    val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                        (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                    val sender = PendingIntent.getBroadcast(app, id, Intent(app, InstallReceiver::class.java), flags)
                    s.commit(sender.intentSender)
                }
                EventLog.add("Update v$latest handed to the installer")
            } catch (e: Exception) {
                state = "Update failed: ${e.message}"
                EventLog.add("Update failed: ${e.message}")
            } finally {
                file.delete()
            }
        }
    }
}
