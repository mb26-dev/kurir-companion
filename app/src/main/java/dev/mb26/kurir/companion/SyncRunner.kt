package dev.mb26.kurir.companion

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import org.json.JSONObject
import java.util.concurrent.Executors

/** Runs app syncs one after another and reports each result to Home Assistant. */
object SyncRunner {
    private val exec = Executors.newSingleThreadExecutor()

    @Volatile var current = ""
        private set
    @Volatile var lastResult = ""
        private set

    fun request(ctx: Context, pkg: String, requestId: String, details: Boolean? = null) {
        EventLog.add("Sync queued: ${Prefs.shopOf(pkg)}")
        val app = ctx.applicationContext
        exec.execute { runSync(app, pkg, requestId, details ?: Prefs.readDetails) }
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

    private fun runSync(ctx: Context, pkg: String, rid: String, details: Boolean) {
        val shop = Prefs.shopOf(pkg)
        val t0 = System.currentTimeMillis()
        val res = JSONObject().put("shop", shop).put("request_id", rid).put("started", Time.iso(t0))
        var lock: PowerManager.WakeLock? = null
        var prev = ""
        EventLog.add("Sync $shop started")
        setBusy(shop)
        try {
            val a = ShopAccessibilityService.instance ?: throw SyncError("accessibility service is not enabled")
            if (ctx.packageManager.getLaunchIntentForPackage(pkg) == null) throw SyncError("$pkg is not installed")
            prev = a.lastAppPackage
            lock = wake(ctx)
            ShopFlow(a, pkg, details, Prefs.maxDetailOrders).run(res)
            res.put("ok", true)
        } catch (e: Throwable) {
            res.put("ok", false).put("error", e.message ?: e.javaClass.simpleName)
            EventLog.add("Sync $shop failed: ${e.message}")
        } finally {
            try {
                restore(ctx, prev)
            } catch (_: Exception) {
            }
            lock?.let { if (it.isHeld) it.release() }
            val secs = (System.currentTimeMillis() - t0) / 1000
            res.put("finished", Time.iso()).put("duration_s", secs)
            val ok = res.optBoolean("ok")
            val orders = res.optJSONArray("orders")?.length() ?: 0
            val summary = if (ok) "ok, $orders order details, ${secs}s" else "failed: ${res.optString("error")}"
            lastResult = "$shop $summary"
            val stamp = Time.iso() + " " + summary
            if (pkg == Prefs.SHOPEE) Prefs.lastShopee = stamp else Prefs.lastLazada = stamp
            Ha.fireEvent("kurir_companion_sync", res)
            EventLog.add("Sync $shop: $summary")
            setBusy("")
        }
    }

    private fun runDump(ctx: Context, rid: String, open: String) {
        var lock: PowerManager.WakeLock? = null
        setBusy("dump")
        try {
            val a = ShopAccessibilityService.instance ?: throw SyncError("accessibility service is not enabled")
            lock = wake(ctx)
            val pkg = when (open) {
                "shopee" -> Prefs.SHOPEE
                "lazada" -> Prefs.LAZADA
                else -> ""
            }
            if (pkg.isNotEmpty()) {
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
            lock?.let { if (it.isHeld) it.release() }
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
        wl.acquire(6 * 60 * 1000L)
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
