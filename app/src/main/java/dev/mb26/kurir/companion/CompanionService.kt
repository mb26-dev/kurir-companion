package dev.mb26.kurir.companion

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar

/** Permanent foreground service: HA websocket, status sensor, Wi-Fi/CPU locks while charging, optional own schedule. */
class CompanionService : Service(), HaSocket.Listener {

    companion object {
        @Volatile var instance: CompanionService? = null
        private const val NOTIF_ID = 1
        private const val STATUS_INTERVAL = 60_000L
        private const val ACTION_LINK = "dev.mb26.kurir.companion.LINK_CHECK"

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

    /** Re-evaluates the locks whenever the charger is plugged in or out. */
    private val powerReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            applyLocks()
            publishStatus()
            // Charging is reported a moment after the plug.
            handler.postDelayed({ SyncRunner.catchUp(applicationContext) }, 10_000)
        }
    }

    /** Every screen-on with the app in front and whether a Kurir sync caused it: shows who wakes the tablet. */
    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val busy = SyncRunner.current
            val at = Time.iso()
            // The app that comes to the front a moment later is the one that switched the screen on.
            handler.postDelayed({ recordScreenOn(at, busy) }, 3_000)
        }
    }

    /** Shortly before Home Assistant's hourly command: the tablet may have slept and lost its connection. */
    private val linkReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "kurir:link").acquire(30_000)
            socket.check()
            scheduleLinkCheck()
        }
    }

    private fun linkIntent(): PendingIntent = PendingIntent.getBroadcast(
        this, 2, Intent(ACTION_LINK).setPackage(packageName), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    private fun scheduleLinkCheck() {
        val am = getSystemService(AlarmManager::class.java)
        val at = CardText.nextLinkCheck(java.time.ZonedDateTime.now()).toInstant().toEpochMilli()
        try {
            // Exact alarms are open to apps without battery optimisation; otherwise some minutes late is fine, too.
            if (Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, linkIntent())
            } else {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, linkIntent())
            }
        } catch (e: Exception) {
            EventLog.add("Link check not scheduled: ${e.message}")
        }
    }

    private fun recordScreenOn(at: String, busyAtWake: String) {
        run {
            val busy = busyAtWake.ifEmpty { SyncRunner.current }
            val front = ShopAccessibilityService.instance?.lastAppPackage ?: ""
            val cause = if (busy.isNotEmpty()) "kurir sync $busy" else "not kurir"
            val line = "$at $cause, front: ${front.ifEmpty { "?" }}"
            synchronized(screenOns) {
                screenOns.addLast(line)
                while (screenOns.size > 30) screenOns.removeFirst()
            }
            EventLog.add("Screen on ($cause, front: ${front.ifEmpty { "?" }})")
        }
    }
    private val screenOns = ArrayDeque<String>()

    private fun isCharging(): Boolean {
        val bm = getSystemService(BatteryManager::class.java)
        return bm.isCharging
    }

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
        val powerFilter = IntentFilter().apply {
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
        }
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(powerReceiver, powerFilter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(powerReceiver, powerFilter)
        }
        val screenFilter = IntentFilter(Intent.ACTION_SCREEN_ON)
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(screenReceiver, screenFilter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(screenReceiver, screenFilter)
        }
        applyLocks()
        socket = HaSocket(this)
        socket.start()
        val linkFilter = IntentFilter(ACTION_LINK)
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(linkReceiver, linkFilter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(linkReceiver, linkFilter)
        }
        scheduleLinkCheck()
        handler.postDelayed(tick, 5_000)
        EventLog.add("Service started")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        socket.stop()
        try {
            unregisterReceiver(powerReceiver)
            unregisterReceiver(screenReceiver)
            unregisterReceiver(linkReceiver)
            getSystemService(AlarmManager::class.java).cancel(linkIntent())
        } catch (_: Exception) {
        }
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
            SyncRunner.catchUp(applicationContext)
            Updater.checkIfDue(applicationContext)
            Ha.flushAsync()
            handler.postDelayed(this, STATUS_INTERVAL)
        }
    }

    private fun maybeAutoSync() {
        val minutes = Prefs.autoSyncMinutes
        if (minutes <= 0) return
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        if (hour !in CardText.SYNC_HOURS) return
        val now = System.currentTimeMillis()
        if (now - lastAutoSync < minutes * 60_000L) return
        lastAutoSync = now
        SyncRunner.request(applicationContext, Prefs.SHOPEE, "auto")
        SyncRunner.request(applicationContext, Prefs.LAZADA, "auto")
    }

    @Suppress("DEPRECATION")
    private fun applyLocks() {
        releaseLocks()
        // On battery the tablet may sleep normally: the websocket survives Doze (battery unrestricted)
        // and each sync holds its own wake lock.
        if (!Prefs.keepAwake || !isCharging()) return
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
        val force = data.optBoolean("force", false)
        // Optional: product names of the orders that are still open in Home Assistant. Only matching cards are opened.
        val wanted = ArrayList<String>()
        data.optJSONArray("open_items")?.let { arr ->
            for (i in 0 until arr.length()) arr.optString(i).trim().takeIf { it.isNotEmpty() }?.let(wanted::add)
        }
        // A search for new orders names the open ones as "known_items": the lists are read to the end anyway.
        val discover = !data.has("open_items")
        data.optJSONArray("known_items")?.let { arr ->
            for (i in 0 until arr.length()) arr.optString(i).trim().takeIf { it.isNotEmpty() }?.let(wanted::add)
        }
        EventLog.add("Command from HA: $cmd")
        when (cmd) {
            "sync_shopee" -> SyncRunner.request(applicationContext, Prefs.SHOPEE, rid, details, force, wanted, discover)
            "sync_lazada" -> SyncRunner.request(applicationContext, Prefs.LAZADA, rid, details, force, wanted, discover)
            "sync_all" -> {
                SyncRunner.request(applicationContext, Prefs.SHOPEE, rid, details, force, wanted, discover)
                SyncRunner.request(applicationContext, Prefs.LAZADA, rid, details, force, wanted, discover)
            }
            "dump_screen" -> SyncRunner.dump(applicationContext, rid, data.optString("open", ""))
            "ping", "status" -> {
                publishStatus()
                Ha.fireEvent("kurir_companion_pong", JSONObject().put("request_id", rid))
            }
            "log" -> Ha.fireEvent(
                "kurir_companion_log",
                JSONObject().put("request_id", rid).put("log", EventLog.recent(80))
            )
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
            .put("latest_version", Updater.latest)
            .put("update_available", Updater.available)
            .put("screen_on", JSONArray(synchronized(screenOns) { screenOns.toList().takeLast(12).reversed() }))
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
