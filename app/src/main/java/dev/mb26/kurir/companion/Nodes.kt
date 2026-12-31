package dev.mb26.kurir.companion

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import org.json.JSONArray
import org.json.JSONObject

/** Helpers to read and search the accessibility node tree. */
object Nodes {
    private val ws = Regex("\\s+")
    private val idLike = Regex("[a-z0-9_.:/-]+")
    private val noise = Regex(
        "^(WVUCWebView|homepage)$|^[0-9a-f]{24,}(-\\d+-\\d+)?$|^O1CN01\\S+$|\\.(jpg|jpeg|png|webp|gif)(_\\S*)?$|^[A-Za-z0-9]{20,}$"
    )

    fun label(n: AccessibilityNodeInfo): String {
        val t = n.text?.toString()?.trim().orEmpty()
        val d = n.contentDescription?.toString()?.trim().orEmpty()
        return if (t.isNotEmpty()) t else d
    }

    private fun isIdLike(s: String) = s.contains('_') && idLike.matches(s)

    /** All visible texts of a subtree in reading order, consecutive duplicates removed. */
    fun lines(root: AccessibilityNodeInfo?, max: Int = 700): List<String> {
        val out = ArrayList<String>()
        if (root == null) return out
        fun add(s: String) {
            val v = s.replace(ws, " ").trim()
            if (v.isEmpty() || noise.containsMatchIn(v)) return
            if (out.isEmpty() || out.last() != v) out.add(v)
        }
        fun walk(n: AccessibilityNodeInfo?, depth: Int) {
            if (n == null || out.size >= max || depth > 70) return
            if (n.isVisibleToUser) {
                val t = n.text?.toString()?.trim().orEmpty()
                val d = n.contentDescription?.toString()?.trim().orEmpty()
                if (t.isNotEmpty()) add(t)
                if (d.isNotEmpty() && d != t && !isIdLike(d)) add(d)
            }
            for (i in 0 until n.childCount) walk(n.getChild(i), depth + 1)
        }
        walk(root, 0)
        return out
    }

    fun hash(root: AccessibilityNodeInfo?): Int = if (root == null) 0 else lines(root).hashCode()

    fun find(root: AccessibilityNodeInfo?, pred: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        if (root == null) return null
        fun walk(n: AccessibilityNodeInfo?, depth: Int): AccessibilityNodeInfo? {
            if (n == null || depth > 70) return null
            if (pred(n)) return n
            for (i in 0 until n.childCount) walk(n.getChild(i), depth + 1)?.let { return it }
            return null
        }
        return walk(root, 0)
    }

    fun all(root: AccessibilityNodeInfo?, max: Int = 400, pred: (AccessibilityNodeInfo) -> Boolean): List<AccessibilityNodeInfo> {
        val out = ArrayList<AccessibilityNodeInfo>()
        if (root == null) return out
        fun walk(n: AccessibilityNodeInfo?, depth: Int) {
            if (n == null || depth > 70 || out.size >= max) return
            if (pred(n)) out.add(n)
            for (i in 0 until n.childCount) walk(n.getChild(i), depth + 1)
        }
        walk(root, 0)
        return out
    }

    fun findDesc(root: AccessibilityNodeInfo?, desc: String): AccessibilityNodeInfo? =
        find(root) { it.contentDescription?.toString() == desc }

    fun findText(root: AccessibilityNodeInfo?, text: String): AccessibilityNodeInfo? =
        find(root) { n ->
            n.isVisibleToUser && (n.text?.toString()?.trim() == text || n.contentDescription?.toString()?.trim() == text)
        }

    fun hasText(root: AccessibilityNodeInfo?, text: String): Boolean = findText(root, text) != null

    fun clickableAncestor(n: AccessibilityNodeInfo?, maxUp: Int = 8): AccessibilityNodeInfo? {
        var c = n
        var i = 0
        while (c != null && i <= maxUp) {
            if (c.isClickable && c.isEnabled) return c
            c = c.parent
            i++
        }
        return null
    }

    fun bounds(n: AccessibilityNodeInfo): Rect {
        val r = Rect()
        n.getBoundsInScreen(r)
        return r
    }

    private fun isHorizontal(n: AccessibilityNodeInfo): Boolean {
        val cls = n.className?.toString() ?: ""
        if (cls.contains("ViewPager") || cls.contains("HorizontalScrollView")) return true
        val ids = n.actionList.map { it.id }
        val h = ids.contains(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_LEFT.id) ||
            ids.contains(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_RIGHT.id)
        val v = ids.contains(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_UP.id) ||
            ids.contains(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_DOWN.id)
        if (h && !v) return true
        val b = bounds(n)
        return n.collectionInfo?.let { it.rowCount <= 1 && it.columnCount > 1 } ?: false || b.height() < b.width() / 4
    }

    /** The vertical list the user scrolls: innermost large vertical scrollable, never a tab pager. */
    fun scrollable(root: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (root == null) return null
        val screen = bounds(root)
        val minArea = screen.width().toLong() * screen.height() * 0.25
        val all = all(root, 60) { it.isScrollable && it.isVisibleToUser && !isHorizontal(it) }
        val big = all.filter { val b = bounds(it); b.width().toLong() * b.height() >= minArea }
        val pool = big.ifEmpty { all }
        val innermost = pool.filter { c -> pool.none { o -> o != c && isAncestor(c, o) } }
        return innermost.ifEmpty { pool }
            .maxByOrNull { val b = bounds(it); b.width().toLong() * b.height().toLong() }
    }

    private fun isAncestor(a: AccessibilityNodeInfo, n: AccessibilityNodeInfo): Boolean {
        var p = n.parent
        var i = 0
        while (p != null && i < 60) {
            if (p == a) return true
            p = p.parent
            i++
        }
        return false
    }

    fun dump(root: AccessibilityNodeInfo?, max: Int = 700): JSONArray {
        val arr = JSONArray()
        if (root == null) return arr
        fun walk(n: AccessibilityNodeInfo?, depth: Int) {
            if (n == null || depth > 70 || arr.length() >= max) return
            val b = bounds(n)
            val o = JSONObject()
                .put("d", depth)
                .put("cls", n.className?.toString()?.substringAfterLast('.') ?: "")
            n.text?.toString()?.takeIf { it.isNotBlank() }?.let { o.put("text", it.take(200)) }
            n.contentDescription?.toString()?.takeIf { it.isNotBlank() }?.let { o.put("desc", it.take(200)) }
            n.viewIdResourceName?.let { o.put("id", it) }
            val flags = StringBuilder()
            if (n.isClickable) flags.append('C')
            if (n.isScrollable) flags.append('S')
            if (n.isVisibleToUser) flags.append('V')
            if (n.isSelected) flags.append('X')
            o.put("f", flags.toString()).put("b", "${b.left},${b.top},${b.right},${b.bottom}")
            arr.put(o)
            for (i in 0 until n.childCount) walk(n.getChild(i), depth + 1)
        }
        walk(root, 0)
        return arr
    }
}

/** Decides which nodes may be clicked: never buttons that confirm, pay, cancel, rate or chat. */
object Safety {
    fun dangerousLabel(s: String): Boolean = CardText.isDangerous(s)

    fun isSafe(target: AccessibilityNodeInfo): Boolean {
        if (dangerousLabel(Nodes.label(target))) return false
        val own = Nodes.lines(target, 40)
        if (own.size <= 2 && own.any { dangerousLabel(it) }) return false
        val buttons = Nodes.all(target, 60) { it != target && it.isClickable }
        for (b in buttons) {
            if (dangerousLabel(Nodes.label(b)) || Nodes.lines(b, 20).any { dangerousLabel(it) }) return false
        }
        return true
    }

    /** For taps by position: neither the text itself nor a button on top of it may be one that does something. */
    fun isSafeTap(root: AccessibilityNodeInfo?, target: AccessibilityNodeInfo): Boolean {
        if (CardText.isAction(Nodes.label(target))) return false
        val b = Nodes.bounds(target)
        val limit = root?.let { Nodes.bounds(it).height() / 4 } ?: return false
        return Nodes.find(root) { n ->
            n.isVisibleToUser && CardText.isAction(Nodes.label(n)) &&
                Nodes.bounds(n).let { it.height() < limit && it.contains(b.centerX(), b.centerY()) }
        } == null
    }
}

object Extract {
    private val trackingRx = Regex(
        "\\b(SPXTH\\d{9,16}[A-Z]?|NJVTH[A-Z0-9]{6,16}|KER(?:TH)?\\d{8,15}|LEX(?:DO|PU|DI|TH)?[A-Z0-9]{8,18}|" +
            "TH\\d{9,16}[A-Z0-9]{0,3}|TH\\d{5}[A-Z0-9]{7,9}|[A-Z]{2}\\d{9}TH|JNT[A-Z0-9]{8,16}|BEST[A-Z0-9]{8,16}|CNTH[A-Z0-9]{8,16}|LXB[A-Z]{2}\\d{9,15})\\b"
    )
    private val couriers = listOf(
        Regex("(?i)shopee express|\\bSPX\\b") to "Shopee Express",
        Regex("(?i)flash express|\\bflash\\b") to "Flash Express",
        Regex("(?i)kerry") to "Kerry Express",
        Regex("(?i)j&t|\\bj and t\\b") to "J&T Express",
        Regex("(?i)ninja ?van") to "Ninja Van",
        Regex("(?i)lazada (logistics|express)|\\bLEX\\b") to "Lazada Express",
        Regex("(?i)best express") to "Best Express",
        Regex("(?i)thailand post|ไปรษณีย์ไทย|\\bEMS\\b") to "Thailand Post",
        Regex("(?i)\\bDHL\\b") to "DHL",
        Regex("(?i)nim express") to "Nim Express",
        Regex("(?i)scg express") to "SCG Express",
        Regex("(?i)inter express") to "Inter Express",
        Regex("(?i)cainiao") to "Cainiao",
    )

    fun tracking(s: String): List<String> =
        trackingRx.findAll(s.uppercase()).map { it.value }.distinct().take(12).toList()

    fun couriers(s: String): List<String> = couriers.filter { it.first.containsMatchIn(s) }.map { it.second }
}

class SyncError(msg: String) : Exception(msg)

object Wait {
    fun <T : Any> poll(timeoutMs: Long, pollMs: Long = 400, block: () -> T?): T? {
        val end = System.currentTimeMillis() + timeoutMs
        while (true) {
            val v = try {
                block()
            } catch (e: Exception) {
                null
            }
            if (v != null) return v
            if (System.currentTimeMillis() >= end) return null
            Thread.sleep(pollMs)
        }
    }

    fun cond(timeoutMs: Long, pollMs: Long = 400, block: () -> Boolean): Boolean =
        poll(timeoutMs, pollMs) { if (block()) true else null } != null
}
