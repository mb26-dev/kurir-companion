package dev.mb26.kurir.companion

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Prefs.init(this)
        Ha.init(this)
        val nm = getSystemService(NotificationManager::class.java)
        val ch = NotificationChannel(CHANNEL, "Kurir Companion service", NotificationManager.IMPORTANCE_LOW)
        ch.setShowBadge(false)
        nm.createNotificationChannel(ch)
        nm.createNotificationChannel(
            NotificationChannel(UPDATES, "App updates", NotificationManager.IMPORTANCE_DEFAULT)
        )
        EventLog.add("App started (v${BuildConfig.VERSION_NAME})")
    }

    companion object {
        const val CHANNEL = "service"
        const val UPDATES = "updates"
    }
}
