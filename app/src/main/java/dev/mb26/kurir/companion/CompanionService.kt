package dev.mb26.kurir.companion

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import org.json.JSONObject
import java.util.Calendar

/** Permanent foreground service: HA websocket, status sensor, Wi-Fi/CPU locks, optional own schedule. */
class CompanionService : Service(), HaSocket.Listener {

    companion object {
        @Volatile var instance: CompanionService? = null
        private const val NOTIF_ID = 1
        private const val STATUS_INTERVAL = 60_000L

        fun start(ctx: Context) {
            try {
                ctx.startForegroundService(Intent(ctx, CompanionService::class.java))
            } catch (e: Exception) {
                EventLog.add("Service start refused: ${e.message}")
            }
        }
    }

    private lateinit var socket: HaSocket
    private val handler = Handler(Looper.getMainLooper())
    private val wifiLocks = ArrayList<WifiManager.WifiLock>()
    private var cpuLock: PowerManager.WakeLock? = null
    private val startedAt = System.currentTimeMillis()
    private var lastAutoSync = System.currentTimeMillis()

    val socketState: String get() = if (::socket.isInitialized) socket.state else "stopped"

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        Prefs.init(this)
        instance = this
        val n = buildNotification("Starting")
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID, n)
        }
        applyLocks()
        socket = HaSocket(this)
        socket.start()
        handler.postDelayed(tick, 5_000)
        EventLog.add("Service started")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        socket.stop()
        releaseLocks()
        instance = null
        EventLog.add("Service stopped")
        super.onDestroy()
    }

    fun reconfigure() {
        applyLocks()
        socket.restart()
        publishStatus()
    }

    private val tick = object : Runnable {
        override fun run() {
            publishStatus()
            maybeAutoSync()
            Ha.flushAsync()
            handler.postDelayed(this, STATUS_INTERVAL)
        }
    }

    private fun maybeAutoSync() {
        val minutes = Prefs.autoSyncMinutes
        if (minutes <= 0) return
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        if (hour < 7 || hour >= 22) return
        val now = System.currentTimeMillis()
        if (now - lastAutoSync < minutes * 60_000L) return
        lastAutoSync = now
        SyncRunner.request(applicationContext, Prefs.SHOPEE, "auto")
        SyncRunner.request(applicationContext, Prefs.LAZADA, "auto")
    }

    @Suppress("DEPRECATION")
    private fun applyLocks() {
        releaseLocks()
        if (!Prefs.keepAwake) return
        val wm = applicationContext.getSystemService(WifiManager::class.java)
        val modes = mutableListOf(WifiManager.WIFI_MODE_FULL_HIGH_PERF)
        if (Build.VERSION.SDK_INT >= 29) modes.add(WifiManager.WIFI_MODE_FULL_LOW_LATENCY)
        for (m in modes) {
            try {
                val l = wm.createWifiLock(m, "kurir:wifi$m")
                l.setReferenceCounted(false)
                l.acquire()
                wifiLocks.add(l)
            } catch (e: Exception) {
                EventLog.add("Wi-Fi lock $m failed: ${e.message}")
            }
        }
        val pm = getSystemService(PowerManager::class.java)
        cpuLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "kurir:cpu").apply {
            setReferenceCounted(false)
            acquire()
        }
    }

    private fun releaseLocks() {
        wifiLocks.forEach { if (it.isHeld) it.release() }
        wifiLocks.clear()
        cpuLock?.let { if (it.isHeld) it.release() }
        cpuLock = null
    }

    override fun onSocketState(state: String) {
        updateNotification()
        if (state == "connected") publishStatus()
    }

    override fun onCommand(data: JSONObject) {
        val target = data.optString("device", "")
        if (target.isNotEmpty() && target != Prefs.deviceName) return
        val cmd = data.optString("command")
        val rid = data.optString("request_id", "")
        val details: Boolean? = if (data.has("details")) data.optBoolean("details") else null
        EventLog.add("Command from HA: $cmd")
        when (cmd) {
            "sync_shopee" -> SyncRunner.request(applicationContext, Prefs.SHOPEE, rid, details)
            "sync_lazada" -> SyncRunner.request(applicationContext, Prefs.LAZADA, rid, details)
            "sync_all" -> {
                SyncRunner.request(applicationContext, Prefs.SHOPEE, rid, details)
                SyncRunner.request(applicationContext, Prefs.LAZADA, rid, details)
            }
            "dump_screen" -> SyncRunner.dump(applicationContext, rid, data.optString("open", ""))
            "ping", "status" -> {
                publishStatus()
                Ha.fireEvent("kurir_companion_pong", JSONObject().put("request_id", rid))
            }
            else -> EventLog.add("Unknown command: $cmd")
        }
    }

    fun deleteImage(id: String) {
        if (::socket.isInitialized) socket.send(JSONObject().put("type", "image/delete").put("image_id", id))
    }

    fun publishStatus() {
        val bm = getSystemService(BatteryManager::class.java)
        val busy = SyncRunner.current
        val acc = ShopAccessibilityService.instance != null
        val attrs = JSONObject()
            .put("friendly_name", "Kurir Companion ${Prefs.deviceName}")
            .put("icon", "mdi:package-variant-closed")
            .put("app_version", BuildConfig.VERSION_NAME)
            .put("websocket", socketState)
            .put("accessibility", acc)
            .put("notification_access", ShopNotificationListener.connected)
            .put("battery", bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY))
            .put("charging", bm.isCharging)
            .put("queue", Ha.queueSize())
            .put("busy", busy)
            .put("last_shopee_sync", Prefs.lastShopee)
            .put("last_lazada_sync", Prefs.lastLazada)
            .put("last_result", SyncRunner.lastResult)
            .put("uptime_min", (System.currentTimeMillis() - startedAt) / 60_000)
        val state = when {
            busy.isNotEmpty() -> "syncing"
            !acc -> "needs accessibility"
            else -> "online"
        }
        Ha.setState("sensor.kurir_companion_${Prefs.deviceName}", state, attrs)
    }

    private fun buildNotification(text: String): Notification {
        val pi = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Builder(this, App.CHANNEL)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("Kurir Companion")
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(pi)
            .build()
    }

    fun updateNotification() {
        val busy = SyncRunner.current
        val text = "Home Assistant: $socketState" + if (busy.isNotEmpty()) " · syncing $busy" else ""
        getSystemService(NotificationManager::class.java).notify(NOTIF_ID, buildNotification(text))
    }
}
