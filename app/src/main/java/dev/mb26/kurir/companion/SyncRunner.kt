package dev.mb26.kurir.companion

import android.app.ActivityManager
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import org.json.JSONArray
import org.json.JSONObject
import java.util.Collections
import java.util.concurrent.Executors

/**
 * Runs app syncs one after another and reports each result to Home Assistant.
 * A scheduled sync waits while somebody is using the tablet and turns the screen off again afterwards.
 */
object SyncRunner {
    private val exec = Executors.newSingleThreadExecutor()
    private val queued = Collections.synchronizedSet(HashSet<String>())

    /** Longest wait for the tablet to become idle before a scheduled sync is skipped. */
    private const val MAX_WAIT_MS = 45 * 60 * 1000L
    private const val POLL_MS = 20_000L
    /** More than the longest sync needs (three Shopee lists); released as soon as it is done. */
    private const val SYNC_MS = 20 * 60 * 1000L
    /** Syncs skipped for low battery (below [CardText.MIN_BATTERY], not charging), by shop app: made up for later. */
    private val missed = java.util.concurrent.ConcurrentHashMap<String, () -> Unit>()
    /** A screen that is still on this soon after our own lock is still going off: treat it as off. */
    private const val LOCK_SETTLE_MS = 30_000L

    @Volatile var current = ""
        private set
    @Volatile var lastResult = ""
        private set
    @Volatile private var lockedAt = 0L

    /** What a waiting sync has to do: a newer command for the same shop replaces it. */
    private class Job(
        val requestId: String, val details: Boolean?, val force: Boolean, val wanted: List<String>, val discover: Boolean,
    )
    private val waiting = java.util.concurrent.ConcurrentHashMap<String, Job>()
    /** What the running sync does, by shop app. */
    private val active = java.util.concurrent.ConcurrentHashMap<String, Job>()

    /** Whether [new] asks for something the running sync does not read. The same command again would only repeat it. */
    private fun adds(new: Job, running: Job?): Boolean =
        running == null || new.discover && !running.discover || !running.discover && new.wanted.any { it !in running.wanted }

    /**
     * Queues a sync. [force] runs it even while the tablet is in use (the buttons in the app do that).
     * A second request for a shop that is already waiting takes the place of the first: it knows the open orders of now.
     */
    fun request(
        ctx: Context,
        pkg: String,
        requestId: String,
        details: Boolean? = null,
        force: Boolean = false,
        wanted: List<String> = emptyList(),
        discover: Boolean = wanted.isEmpty(),
    ) {
        val shop = Prefs.shopOf(pkg)
        val job = Job(requestId, details, force, wanted, discover)
        synchronized(waiting) {
            if (!queued.add(pkg)) {
                val old = waiting[pkg]
                if (old == null) {
                    val more = adds(job, active[pkg])
                    if (more) waiting[pkg] = job
                    EventLog.add("Sync $shop is already running" + if (more) ", the new one follows" else "")
                } else {
                    waiting[pkg] = Job(requestId, details ?: old.details, force || old.force, wanted, discover || old.discover)
                    EventLog.add("Sync $shop already queued, now with the newest orders")
                }
                return
            }
            waiting[pkg] = job
        }
        EventLog.add("Sync queued: $shop")
        val app = ctx.applicationContext
        exec.execute {
            var later: Job? = null
            try {
                do later = runSync(app, pkg) while (waiting.containsKey(pkg))
            } finally {
                synchronized(waiting) {
                    waiting.remove(pkg)
                    active.remove(pkg)
                    queued.remove(pkg)
                }
                // Only now: a catch-up that starts at once must not find this one still queued.
                later?.let { missed[pkg] = { request(app, pkg, it.requestId, it.details, false, it.wanted, it.discover) } }
            }
        }
    }

    /** Makes up for syncs that were skipped for low battery, as soon as the tablet charges or has enough battery again. */
    fun catchUp(ctx: Context) {
        val bm = ctx.getSystemService(BatteryManager::class.java)
        val level = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        val hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
        // What was missed in the evening is read by the first sync of the next day.
        if (hour !in 7..18) missed.clear()
        if (!CardText.catchUp(missed.isNotEmpty(), bm.isCharging, level, hour)) return
        for (pkg in missed.keys.toList()) {
            val sync = missed.remove(pkg) ?: continue
            EventLog.add("Making up for the skipped ${Prefs.shopOf(pkg)} sync (battery $level %)")
            sync()
        }
    }

    fun dump(ctx: Context, requestId: String, open: String) {
        val app = ctx.applicationContext
        exec.execute { runDump(app, requestId, open) }
    }

    private fun setBusy(shop: String) {
        current = shop
        CompanionService.instance?.let {
            it.updateNotification()
            it.publishStatus()
        }
    }

    /** True while the screen is on - somebody uses the tablet, or a sync just left it on. */
    private fun inUse(ctx: Context): Boolean =
        ctx.getSystemService(PowerManager::class.java).isInteractive &&
            System.currentTimeMillis() - lockedAt > LOCK_SETTLE_MS

    /** Waits until the tablet is idle. Returns false when it stayed in use for [MAX_WAIT_MS]. */
    private fun waitUntilIdle(ctx: Context, shop: String): Boolean {
        if (!inUse(ctx)) return true
        EventLog.add("Sync $shop waits: tablet in use")
        setBusy("$shop (waiting, tablet in use)")
        val until = System.currentTimeMillis() + MAX_WAIT_MS
        while (System.currentTimeMillis() < until) {
            Thread.sleep(POLL_MS)
            // Somebody pressed a sync button in the app: the tablet may be taken over now.
            if (waiting.values.any { it.force }) return true
            if (!inUse(ctx)) {
                // Give a screen that just went off a moment, the user may only have pressed power.
                Thread.sleep(5_000)
                if (!inUse(ctx)) return true
            }
        }
        return false
    }

    private fun cpuLock(ctx: Context, tag: String, ms: Long): PowerManager.WakeLock =
        ctx.getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, tag)
            .apply {
                setReferenceCounted(false)
                acquire(ms)
            }

    /** Runs the waiting sync of a shop. Returns it when it was skipped for low battery and has to be made up for. */
    private fun runSync(ctx: Context, pkg: String): Job? {
        val shop = Prefs.shopOf(pkg)
        fun job() = waiting.getValue(pkg)
        /** From here on a new command is not for this sync any more. */
        fun take(): Job = synchronized(waiting) { waiting.remove(pkg)!!.also { active[pkg] = it } }
        fun skip(why: String, error: String) {
            lastResult = "$shop skipped: $why"
            EventLog.add("Sync $shop skipped: $why")
            Ha.fireEvent(
                "kurir_companion_sync",
                JSONObject().put("shop", shop).put("request_id", job().requestId).put("ok", false)
                    .put("skipped", true).put("error", error).put("finished", Time.iso())
            )
            setBusy("")
        }
        /** Battery level when it is too low for a sync, else null. */
        fun tooLow(): Int? {
            val bm = ctx.getSystemService(BatteryManager::class.java)
            val level = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
            return level.takeIf { !job().force && !bm.isCharging && it in 0 until CardText.MIN_BATTERY }
        }
        // Keeps the CPU running for this sync only, including the wait for an idle tablet.
        val cpu = cpuLock(ctx, "kurir:sync-cpu", MAX_WAIT_MS + SYNC_MS)
        try {
            tooLow()?.let { skip("battery $it %", "battery low"); return take() }
            if (!job().force && !waitUntilIdle(ctx, shop)) {
                skip("tablet in use", "tablet in use")
                take()
                return null
            }
            // The wait can take most of an hour.
            tooLow()?.let { skip("battery $it %", "battery low"); return take() }
            if (!job().force && java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY) !in CardText.SYNC_HOURS) {
                skip("too late in the day", "too late")
                take()
                return null
            }
            val now = take()
            runSyncNow(ctx, pkg, shop, now.requestId, now.details ?: Prefs.readDetails, now.wanted, now.discover)
            return null
        } finally {
            if (cpu.isHeld) cpu.release()
        }
    }

    private fun runSyncNow(ctx: Context, pkg: String, shop: String, rid: String, details: Boolean, wanted: List<String>, discover: Boolean) {
        missed.remove(pkg)
        val t0 = System.currentTimeMillis()
        val res = JSONObject().put("shop", shop).put("request_id", rid).put("started", Time.iso(t0))
        var lock: PowerManager.WakeLock? = null
        var prev = ""
        val screenWasOff = !inUse(ctx)
        EventLog.add("Sync $shop started")
        setBusy(shop)
        try {
            val a = ShopAccessibilityService.instance ?: throw SyncError("accessibility service is not enabled")
            if (ctx.packageManager.getLaunchIntentForPackage(pkg) == null) throw SyncError("$pkg is not installed")
            prev = a.lastAppPackage
            lock = wake(ctx)
            if (wanted.isNotEmpty()) EventLog.add("Sync $shop: ${wanted.size} open order(s) from Home Assistant")
            // A search for new orders also reads Shopee's "To Ship" list: new orders wait there
            // until the seller hands them over, and Shopee sends no mail for most of them.
            val main = ShopFlow(a, pkg, details, Prefs.maxDetailOrders, wanted, discover = discover)
            if (pkg == Prefs.SHOPEE && discover) {
                val ship = JSONObject()
                try {
                    ShopFlow(a, pkg, details, Prefs.maxDetailOrders, wanted, "To Ship", discover).run(ship)
                } catch (e: SyncError) {
                    EventLog.add("Sync $shop: 'To Ship' not read: ${e.message}")
                }
                main.run(res)
                mergeLists(res, ship, "To Ship")
            } else {
                main.run(res)
            }
            // An order that has left "To Receive" is finished ("Order Received" was pressed): read it in "Completed".
            if (main.gone.isNotEmpty()) {
                EventLog.add("No longer in 'To Receive': ${main.gone.joinToString(" / ") { it.take(40) }}")
                val done = JSONObject()
                try {
                    ShopFlow(a, pkg, details, Prefs.maxDetailOrders, main.gone, ShopFlow.COMPLETED).run(done)
                    mergeLists(res, done, ShopFlow.COMPLETED)
                } catch (e: SyncError) {
                    EventLog.add("Sync $shop: '${ShopFlow.COMPLETED}' not read: ${e.message}")
                }
            }
            res.put("ok", true)
        } catch (e: Throwable) {
            res.put("ok", false).put("error", e.message ?: e.javaClass.simpleName)
            EventLog.add("Sync $shop failed: ${e.message}")
        } finally {
            // The shop app may keep a (muted) video or live stream playing in the background.
            // Its audio wakelock then keeps the tablet awake all night - stop it and close the app.
            try {
                releaseShop(ctx, pkg)
                // A shop app that still plays (video, live stream) keeps the tablet awake all night.
                val am = ctx.getSystemService(AudioManager::class.java)
                if (am.isMusicActive) {
                    Thread.sleep(1_500)
                    if (am.isMusicActive) releaseShop(ctx, pkg)
                    if (am.isMusicActive) {
                        res.put("audio_after_sync", true)
                        EventLog.add("Sync $shop: audio still playing after closing the app")
                    }
                }
            } catch (_: Exception) {
            }
            // Bring the previous app back only when somebody was looking at the screen. With the screen
            // off it would just start that app (e.g. a camera app with a live stream) behind the lock screen.
            if (!screenWasOff) {
                try {
                    restore(ctx, prev)
                } catch (_: Exception) {
                }
            } else {
                ShopAccessibilityService.instance?.home()
            }
            lock?.let { if (it.isHeld) it.release() }
            // The sync switched the screen on - switch it off again so the battery is not drained.
            if (screenWasOff) {
                try {
                    Thread.sleep(1_500)
                    ShopAccessibilityService.instance?.lockScreen()
                    lockedAt = System.currentTimeMillis()
                } catch (_: Exception) {
                }
            }
            val secs = (System.currentTimeMillis() - t0) / 1000
            res.put("finished", Time.iso()).put("duration_s", secs)
            val ok = res.optBoolean("ok")
            val orders = res.optJSONArray("orders")?.length() ?: 0
            val summary = if (ok) "ok, $orders orders, ${res.optInt("opened")} opened, ${res.optInt("scrolls")} scrolls, ${secs}s" else "failed: ${res.optString("error")}"
            lastResult = "$shop $summary"
            val stamp = Time.iso() + " " + summary
            if (pkg == Prefs.SHOPEE) Prefs.lastShopee = stamp else Prefs.lastLazada = stamp
            EventLog.add("Sync $shop: $summary")
            res.put("log", EventLog.recent(40))
            Ha.fireEvent("kurir_companion_sync", res)
            setBusy("")
        }
    }

    /** Adds the orders and list text of a second list tab to the result of the first. */
    private fun mergeLists(res: JSONObject, extra: JSONObject, tab: String) {
        val orders = res.optJSONArray("orders") ?: JSONArray().also { res.put("orders", it) }
        extra.optJSONArray("orders")?.let { for (i in 0 until it.length()) orders.put(it.get(i)) }
        val text = extra.optString("list_text")
        if (text.isNotEmpty()) res.put("list_text", (res.optString("list_text") + "\n--- $tab ---\n" + text).take(16000))
        extra.optJSONArray("closed_items")?.let { more ->
            val all = res.optJSONArray("closed_items") ?: JSONArray().also { res.put("closed_items", it) }
            for (i in 0 until more.length()) all.put(more.get(i))
        }
        for (k in listOf("pages", "opened", "unchanged", "scrolls", "maps")) res.put(k, res.optInt(k) + extra.optInt(k))
        val tns = LinkedHashSet<String>()
        for (src in listOf(res, extra)) src.optJSONArray("tracking_numbers")?.let { for (i in 0 until it.length()) tns.add(it.getString(i)) }
        res.put("tracking_numbers", JSONArray(tns.toList()))
    }

    private fun runDump(ctx: Context, rid: String, open: String) {
        var lock: PowerManager.WakeLock? = null
        setBusy("dump")
        val screenWasOff = !inUse(ctx)
        var opened = ""
        try {
            val a = ShopAccessibilityService.instance ?: throw SyncError("accessibility service is not enabled")
            lock = wake(ctx)
            val pkg = when (open) {
                "shopee" -> Prefs.SHOPEE
                "lazada" -> Prefs.LAZADA
                else -> ""
            }
            if (pkg.isNotEmpty()) {
                opened = pkg
                ctx.packageManager.getLaunchIntentForPackage(pkg)?.let {
                    it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    ctx.startActivity(it)
                }
                Thread.sleep(6000)
            }
            val root = if (pkg.isNotEmpty()) a.shopRoot(pkg) else a.rootInActiveWindow
            Ha.fireEvent(
                "kurir_companion_dump",
                JSONObject().put("request_id", rid)
                    .put("package", root?.packageName?.toString() ?: "")
                    .put("nodes", Nodes.dump(root))
            )
            EventLog.add("Screen dump sent")
        } catch (e: Throwable) {
            Ha.fireEvent("kurir_companion_dump", JSONObject().put("request_id", rid).put("error", e.message ?: "error"))
        } finally {
            // As after a sync: nothing may stay on that was off before.
            if (screenWasOff) {
                try {
                    if (opened.isNotEmpty()) releaseShop(ctx, opened)
                    ShopAccessibilityService.instance?.home()
                } catch (_: Exception) {
                }
            }
            lock?.let { if (it.isHeld) it.release() }
            if (screenWasOff) {
                ShopAccessibilityService.instance?.lockScreen()
                lockedAt = System.currentTimeMillis()
            }
            setBusy("")
        }
    }

    @Suppress("DEPRECATION")
    private fun wake(ctx: Context): PowerManager.WakeLock {
        val pm = ctx.getSystemService(PowerManager::class.java)
        val km = ctx.getSystemService(KeyguardManager::class.java)
        val wl = pm.newWakeLock(
            PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP, "kurir:sync"
        )
        wl.acquire(SYNC_MS)
        if (!pm.isInteractive || km.isKeyguardLocked) {
            ctx.startActivity(
                Intent(ctx, WakeActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
            )
            Wait.cond(7000) { pm.isInteractive && !km.isKeyguardLocked }
        }
        if (km.isKeyguardLocked) {
            if (km.isDeviceSecure) throw SyncError("tablet is locked with PIN/pattern")
            EventLog.add("Keyguard still shown, continuing")
        }
        return wl
    }

    /**
     * Takes the audio focus for a moment, so a shop app that honours it pauses its player,
     * then closes the shop app from the recent apps (ends its processes). Without this Lazada
     * kept an audio wakelock for hours after a sync and the tablet never went to sleep.
     */
    private fun releaseShop(ctx: Context, pkg: String) {
        val am = ctx.getSystemService(AudioManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) {
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                .setOnAudioFocusChangeListener { }
                .build()
            am.requestAudioFocus(req)
            Thread.sleep(800)
            am.abandonAudioFocusRequest(req)
        }
        val closed = ShopAccessibilityService.instance?.closeFromRecents(pkg) ?: false
        // Older Android versions still allow this; on 14+ it only affects our own app.
        ctx.getSystemService(ActivityManager::class.java).killBackgroundProcesses(pkg)
        EventLog.add("${Prefs.shopOf(pkg)} app ${if (closed) "closed" else "not closed"} after sync")
    }

    private fun restore(ctx: Context, prev: String) {
        val a = ShopAccessibilityService.instance ?: return
        if (prev.isNotEmpty() && prev !in Prefs.watched && prev != ctx.packageName && prev != a.launcherPackage()) {
            val i = ctx.packageManager.getLaunchIntentForPackage(prev)
            if (i != null) {
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
                ctx.startActivity(i)
                return
            }
        }
        a.home()
    }
}
