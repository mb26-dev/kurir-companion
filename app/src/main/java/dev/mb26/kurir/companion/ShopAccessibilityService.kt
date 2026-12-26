package dev.mb26.kurir.companion

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Path
import android.os.Build
import android.view.Display
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class ShopAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile var instance: ShopAccessibilityService? = null
        private val RELEVANT = listOf(
            "Expected delivery", "Delivered", "Shipping Information", "Tracking", "Parcel", "Order ID", "Order No",
            "To Receive", "In transit", "In Transit", "Out for delivery", "Package", "Courier",
            "พัสดุ", "การจัดส่ง", "คำสั่งซื้อ"
        )
    }

    private val handler = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()

    /** Last app in front that is not a shop app, used to bring it back after a sync. */
    @Volatile var lastAppPackage: String = ""
        private set

    private var pendingPkg = ""
    private var lastPassiveHash = 0
    private var lastPassiveAt = 0L

    override fun onServiceConnected() {
        super.onServiceConnected()
        Prefs.init(this)
        instance = this
        EventLog.add("Accessibility service connected")
        CompanionService.start(this)
    }

    override fun onUnbind(intent: Intent?): Boolean {
        instance = null
        EventLog.add("Accessibility service disconnected")
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        instance = null
        super.onDestroy()
    }

    override fun onInterrupt() {}

    override fun onAccessibilityEvent(e: AccessibilityEvent?) {
        if (e == null) return
        val p = e.packageName?.toString() ?: return
        if (e.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && SyncRunner.current.isEmpty()) {
            if (p != packageName && p != "com.android.systemui" && p != "android" && p !in Prefs.watched && !isIme(p)) {
                lastAppPackage = p
            }
        }
        if (p in Prefs.watched && Prefs.passiveCapture && SyncRunner.current.isEmpty()) {
            pendingPkg = p
            handler.removeCallbacks(passive)
            handler.postDelayed(passive, 2500)
        }
    }

    private fun isIme(p: String): Boolean {
        val ime = Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD) ?: return false
        return ime.startsWith("$p/")
    }

    private val passive = Runnable {
        val pkg = pendingPkg
        worker.execute { capturePassive(pkg) }
    }

    private fun capturePassive(pkg: String) {
        if (SyncRunner.current.isNotEmpty()) return
        val lines = Nodes.lines(shopRoot(pkg))
        if (lines.isEmpty()) return
        val joined = lines.joinToString("\n")
        if (RELEVANT.none { joined.contains(it) }) return
        val h = joined.hashCode()
        val now = System.currentTimeMillis()
        if (h == lastPassiveHash || now - lastPassiveAt < 20_000) return
        lastPassiveHash = h
        lastPassiveAt = now
        Ha.fireEvent(
            "kurir_companion_screen",
            JSONObject()
                .put("shop", Prefs.shopOf(pkg))
                .put("text", joined.take(8000))
                .put("tracking_numbers", JSONArray(Extract.tracking(joined)))
                .put("couriers", JSONArray(Extract.couriers(joined)))
                .put("captured", Time.iso(now))
        )
        EventLog.add("Screen captured from ${Prefs.shopOf(pkg)}")
    }

    /** Root node of the given app's window, or null when the app is not on screen. */
    fun shopRoot(pkg: String): AccessibilityNodeInfo? {
        try {
            for (w in windows) {
                if (w.type != AccessibilityWindowInfo.TYPE_APPLICATION) continue
                val r = w.root ?: continue
                if (r.packageName?.toString() == pkg) return r
            }
        } catch (_: Exception) {
        }
        val r = rootInActiveWindow
        return if (r?.packageName?.toString() == pkg) r else null
    }

    fun launcherPackage(): String {
        val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        return packageManager.resolveActivity(i, 0)?.activityInfo?.packageName ?: ""
    }

    private fun gesture(path: Path, durationMs: Long): Boolean =
        stroke(GestureDescription.StrokeDescription(path, 0, durationMs), durationMs)

    private fun stroke(stroke: GestureDescription.StrokeDescription, durationMs: Long): Boolean {
        val latch = CountDownLatch(1)
        var ok = false
        val g = GestureDescription.Builder()
            .addStroke(stroke)
            .build()
        val sent = dispatchGesture(g, object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                ok = true
                latch.countDown()
            }

            override fun onCancelled(gestureDescription: GestureDescription?) {
                latch.countDown()
            }
        }, null)
        if (!sent) return false
        latch.await(durationMs + 3000, TimeUnit.MILLISECONDS)
        return ok
    }

    fun tapCenter(n: AccessibilityNodeInfo): Boolean {
        val b = Nodes.bounds(n)
        if (b.isEmpty) return false
        val p = Path()
        p.moveTo(b.exactCenterX(), b.exactCenterY())
        return gesture(p, 60)
    }

    fun swipeUp(): Boolean {
        val m = resources.displayMetrics
        val x = m.widthPixels / 2f
        val p = Path()
        p.moveTo(x, m.heightPixels * 0.78f)
        p.lineTo(x, m.heightPixels * 0.30f)
        return gesture(p, 450)
    }

    /** Moves the list up by [px] without momentum: the finger rests before it is lifted. */
    fun dragUp(px: Int): Boolean {
        val m = resources.displayMetrics
        val x = m.widthPixels / 2f
        val y = m.heightPixels * 0.82f
        val end = (y - px).coerceAtLeast(m.heightPixels * 0.2f)
        val move = GestureDescription.StrokeDescription(
            Path().apply { moveTo(x, y); lineTo(x, end) }, 0, 600, true
        )
        if (!stroke(move, 600)) return false
        val rest = Path().apply { moveTo(x, end); lineTo(x, end - 1f) }
        return stroke(move.continueStroke(rest, 0, 250, false), 250)
    }

    fun swipeDown(): Boolean {
        val m = resources.displayMetrics
        val x = m.widthPixels / 2f
        val p = Path()
        p.moveTo(x, m.heightPixels * 0.30f)
        p.lineTo(x, m.heightPixels * 0.85f)
        return gesture(p, 300)
    }

    /** Screenshot of the whole display (Android 11+), or null. Call from a worker thread. */
    fun screenshot(): Bitmap? {
        if (Build.VERSION.SDK_INT < 30) return null
        val latch = CountDownLatch(1)
        var bmp: Bitmap? = null
        takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
            override fun onSuccess(result: ScreenshotResult) {
                try {
                    val hb = result.hardwareBuffer
                    bmp = Bitmap.wrapHardwareBuffer(hb, result.colorSpace)?.copy(Bitmap.Config.ARGB_8888, false)
                    hb.close()
                } catch (e: Exception) {
                    EventLog.add("Screenshot failed: ${e.message}")
                }
                latch.countDown()
            }

            override fun onFailure(errorCode: Int) {
                EventLog.add("Screenshot failed ($errorCode)")
                latch.countDown()
            }
        })
        latch.await(6, TimeUnit.SECONDS)
        return bmp
    }

    /**
     * Removes the app's task from the recent apps, which ends its processes on AOSP.
     * Needed because Android 14+ no longer lets an app end another app's background process,
     * and a shop app can keep a muted player (and with it an audio wakelock) running for hours.
     * Ends on the home screen. Returns true when the app's card was found and dismissed.
     */
    fun closeFromRecents(pkg: String): Boolean {
        val label = try {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
        } catch (_: Exception) {
            return false
        }
        if (!performGlobalAction(GLOBAL_ACTION_RECENTS)) return false
        Thread.sleep(1_500)
        val card = Wait.poll(4_000) { findRecentsCard(label) }
        if (card == null) {
            EventLog.add("Recents: no card for $label (${recentsLabels().take(200)})")
            home()
            return false
        }
        val close = Regex("(?i)close|dismiss|remove|clear|schlie|entfern|ปิด|ลบ")
        val target = generateSequence(card) { it.parent }.take(4).firstNotNullOfOrNull { n ->
            n.actionList.firstOrNull { a -> a.label?.let { close.containsMatchIn(it) } == true }?.let { n to it.id }
        }
        var done = target?.let { (n, id) -> n.performAction(id) } ?: false
        if (!done) {
            // Fling the card up and out of the screen, as a person would.
            val b = Nodes.bounds(card)
            if (!b.isEmpty) {
                val p = Path()
                p.moveTo(b.exactCenterX(), b.exactCenterY())
                p.lineTo(b.exactCenterX(), 0f)
                done = gesture(p, 220)
            }
        }
        Thread.sleep(1_200)
        val gone = findRecentsCard(label) == null
        EventLog.add(if (gone) "Recents: $label closed" else "Recents: $label still listed")
        home()
        return gone && done
    }

    private fun findRecentsCard(label: String): AccessibilityNodeInfo? {
        val root = rootInActiveWindow ?: return null
        if (root.packageName?.toString() != launcherPackage()) return null
        val hits = ArrayList<AccessibilityNodeInfo>()
        fun walk(n: AccessibilityNodeInfo?, depth: Int) {
            if (n == null || depth > 30) return
            val t = (n.contentDescription ?: n.text)?.toString().orEmpty()
            if (t.contains(label, ignoreCase = true)) hits.add(n)
            for (i in 0 until n.childCount) walk(n.getChild(i), depth + 1)
        }
        walk(root, 0)
        return hits.maxByOrNull { val b = Nodes.bounds(it); b.width() * b.height() }
    }

    private fun recentsLabels(): String {
        val root = rootInActiveWindow ?: return "no window"
        val out = ArrayList<String>()
        fun walk(n: AccessibilityNodeInfo?, depth: Int) {
            if (n == null || depth > 30 || out.size > 20) return
            (n.contentDescription ?: n.text)?.toString()?.takeIf { it.isNotBlank() }?.let { out.add(it.take(30)) }
            for (i in 0 until n.childCount) walk(n.getChild(i), depth + 1)
        }
        walk(root, 0)
        return "${root.packageName}: " + out.joinToString(" | ")
    }

    fun back() = performGlobalAction(GLOBAL_ACTION_BACK)

    fun home() = performGlobalAction(GLOBAL_ACTION_HOME)

    /** Turns the screen off (Android 9+). Without a PIN the next sync wakes it again directly. */
    fun lockScreen(): Boolean =
        if (android.os.Build.VERSION.SDK_INT >= 28) performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN) else false
}
