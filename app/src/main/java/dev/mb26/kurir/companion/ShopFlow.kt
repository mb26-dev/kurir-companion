package dev.mb26.kurir.companion

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Rect
import android.net.Uri
import android.view.accessibility.AccessibilityNodeInfo
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream

/**
 * Opens the order list of one shop app, reads it (phase 1) and then opens every open order
 * and its tracking page (phase 2). Only clicks nodes that Safety allows.
 * Shopee tracking pages with a live courier map are photographed and uploaded to Home Assistant.
 */
class ShopFlow(
    private val a: ShopAccessibilityService,
    private val pkg: String,
    private val details: Boolean,
    private val maxOrders: Int,
    /**
     * Orders Home Assistant still waits for: product name, optionally followed by " #TN:" and the tracking
     * number Home Assistant already knows. Empty = open every undelivered card.
     */
    wantedRaw: List<String> = emptyList(),
    /** Shopee list tab to read: "To Receive" (shipped orders) or "To Ship" (paid, not handed over yet). */
    private val shopeeTab: String = "To Receive",
) {
    /** Product names of the open orders. */
    private val wanted: List<String> = wantedRaw.map { it.substringBefore(TN_MARK).substringBefore(ON_MARK).trim() }
    /** Known tracking number per open order ("" when none), same order as [wanted]. */
    private val wantedTn: List<String> = wantedRaw.map { it.substringAfter(TN_MARK, "").trim().uppercase() }

    /** Order numbers Home Assistant waits for. */
    private val wantedOnList: List<String> = wantedRaw
        .map { it.substringAfter(ON_MARK, "").substringBefore(TN_MARK).trim().uppercase() }
    private val wantedOn: Set<String> = wantedOnList.filter { it.isNotEmpty() }.toSet()

    private companion object {
        const val MAX_PAGES = 6
        const val SIG_PRODUCT = " || product: "
        const val TN_MARK = " #TN:"
        /** Since 0.5.0 Home Assistant also sends the order number: "name #ON:<order number> #TN:<tracking number>". */
        const val ON_MARK = " #ON:"
        /** An order number with its label, as order detail pages show it (Lazada "Order No.", Shopee "Order ID"). */
        val ORDER_NO_LABELED = Regex(
            "(?i)(?:order\\s*(?:no\\.?|number|id)|หมายเลขคำสั่งซื้อ|เลขที่คำสั่งซื้อ)\\s*[:#]?\\s*(#?[0-9A-Z]{14,20})"
        )
        /** At most this many unmatched cards are opened per sync to compare tracking numbers. */
        const val MAX_PROBES = 8
        val LIST_MARKERS = listOf("My Purchases", "My Orders", "To Pay", "To Ship", "To Receive", "To Review")
        val TRACK_KW = Regex(
            "(?i)shipping information|order tracking|track order|tracking|track package|logistics|delivery information|" +
                "parcel status|package \\d|ข้อมูลการจัดส่ง|ติดตาม"
        )
        val ORDER_HINT = Regex("(?i)\\bx\\s?\\d+\\b|total|expected delivery|delivered|in transit|to receive|shipped|item")
        val RECOMMEND_HINT = Regex("(?i)\\bsold\\b|ขายแล้ว|you may also like|buy again save")
        val END_OF_LIST = Regex("(?i)you may also like|คุณอาจจะชอบ|recommended for you")
        val QTY = Regex("(?i)\\bx\\s?\\d+\\b|\\bqty\\b")
        val LZ_EVENT = Regex("\\b\\d{1,2} [A-Z][a-z]{2}-\\d{1,2} [A-Z][a-z]{2}\\b")
        /** Shown instead of an event when the seller delivers without a courier. */
        val LZ_SELLER = Regex("(?i)seller handles the delivery")
        fun isLzEvent(s: String): Boolean = LZ_EVENT.containsMatchIn(s) || LZ_SELLER.containsMatchIn(s)
        /** Event messages and labels of a Lazada card that are not product names. */
        val LZ_MESSAGE = Regex(
            "(?i)will attempt to deliver|handed over to|package delivered|get by \\d|in transit|out for delivery|" +
                "arrived at|departed|sorting|free returns|warranty|days free"
        )
        val DELIVERED = Regex(
            "(?i)delivered on|package delivered|parcel (has been )?(successfully )?delivered|order (has been )?delivered|" +
                "delivered successfully|ส่งพัสดุเรียบร้อยแล้ว|จัดส่งสำเร็จ|ได้รับสินค้าแล้ว"
        )
        /** A line that is only a delivered status label ("Delivered"). */
        val DELIVERED_LABEL = Regex("(?i)^(delivered|parcel delivered|จัดส่งแล้ว)$")
        /** Image file names that Shopee/Lazada expose as node text (not product names). */
        val IMAGE_NAME = Regex("(?i)^O1CN|!!|-tps-|\\.(jpe?g|png|webp|gif)(_\\S*)?$|^[0-9a-f]{24,}")
        val STOP_WORDS = setOf(
            "with", "for", "and", "the", "brand", "pcs", "set", "smart", "new", "free", "returns", "days", "qty",
            "total", "item", "items", "order", "shop", "official", "store", "mall", "delivered", "transit", "package",
        )

        fun tokens(s: String): Set<String> =
            Regex("[a-z0-9]{3,}").findAll(s.lowercase()).map { it.value }.filter { it !in STOP_WORDS }.toSet()
        /** Cancelled or refunded (not merely completed). */
        val CANCELLED = Regex("(?i)\\b(cancelled|canceled|refunded|refund completed|returned)\\b|ยกเลิกแล้ว|คืนเงินแล้ว")
        /** Lazada order number on the order detail page. */
        val LZ_ORDER_NO = Regex("\\b(\\d{15,16})\\b")
        val CLOSED = Regex(
            "(?i)\\b(completed|cancelled|canceled|refunded|refund details|cancellation details|returned)\\b|สำเร็จแล้ว|ยกเลิกแล้ว|คืนเงินแล้ว"
        )
    }

    private var markers: List<String> = emptyList()
    /**
     * Undelivered cards whose product name matches no open order. The shop may name a product quite
     * differently from Home Assistant (Lazada: "Chicken Intestines Wrapped in Wires" for cable sleeving),
     * so these are opened when an open order with a known tracking number was not found by name, and kept
     * only when their delivery detail shows that tracking number.
     */
    private val probeSigs = HashSet<String>()
    /** Page of the list currently on screen (phase 1). */
    private var curPage = 0
    /** Open orders found in a cancelled/refunded Lazada block: wanted index -> (page, product text to tap). */
    private val closedHits = LinkedHashMap<Int, Pair<Int, String>>()
    /** Indexes of [wanted] that a card in the list has named (open or already delivered). */
    private val seenWanted = HashSet<Int>()
    private var detailsBroken = false
    private val mapIds = ArrayList<String>()
    private var lastMapId: String? = null

    private fun root(): AccessibilityNodeInfo? = a.shopRoot(pkg)
    private fun hashNow(): Int = Nodes.hash(root())
    /** Top edge of the visible recommendation feed below the orders, or null. */
    private fun endTop(r: AccessibilityNodeInfo?): Int? =
        Nodes.find(r) { it.isVisibleToUser && END_OF_LIST.containsMatchIn(Nodes.label(it)) }?.let { Nodes.bounds(it).top }

    /** True once the recommendation feed has reached the upper half of the screen. */
    private fun atEnd(): Boolean {
        val r = root() ?: return true
        val top = endTop(r) ?: return false
        return top < Nodes.bounds(r).height() * 0.55
    }

    fun run(res: JSONObject) {
        open()
        settle(8000)
        val first = root() ?: throw SyncError("app window not found")
        markers = LIST_MARKERS.filter { Nodes.hasText(first, it) }

        // Phase 1: read the list and note on which page each wanted card is. Stops as soon as every
        // order Home Assistant still waits for has been seen - the rest of the list is not needed.
        val pages = JSONArray()
        val planned = LinkedHashMap<String, Int>()
        val readCards = details && maxOrders > 0
        var lastHash = 0
        var lastPage = 0
        for (page in 0 until MAX_PAGES) {
            val r = root() ?: break
            curPage = page
            val lines = Nodes.lines(r)
            val h = lines.hashCode()
            if (page > 0 && h == lastHash) break
            lastHash = h
            lastPage = page
            val cut = lines.indexOfFirst { END_OF_LIST.containsMatchIn(it) }
            pages.put((if (cut >= 0) lines.subList(0, cut) else lines).joinToString("\n"))
            if (readCards || wanted.isNotEmpty()) findCards(r).forEach {
                planned.putIfAbsent(it.sig, page)
                if (it.probe) probeSigs.add(it.sig)
            }
            if (wanted.isNotEmpty() && seenWanted.size >= wanted.size) {
                EventLog.add("All ${wanted.size} open order(s) found by page ${page + 1}, rest of the list skipped")
                break
            }
            if (atEnd()) break
            if (!scrollForward()) break
        }
        if (wanted.isNotEmpty() && seenWanted.size < wanted.size) {
            val missing = wanted.filterIndexed { i, _ -> i !in seenWanted }
            EventLog.add("Not in the list by name: ${missing.joinToString(" / ") { it.take(40) }}")
        }
        // Cards matched by no name are only worth opening for open orders with a known tracking number
        // that no card named.
        val missingTn = missingTracking()
        if (missingTn.isEmpty()) {
            probeSigs.forEach { planned.remove(it) }
            probeSigs.clear()
        } else if (probeSigs.isNotEmpty()) {
            EventLog.add("Checking ${probeSigs.size} unmatched card(s) for tracking number(s) ${missingTn.joinToString(", ")}")
        }

        // A card at the lower edge shows its event row only; the next page shows it again with its product.
        // Without this the same order was opened twice.
        val named = planned.keys.filter { SIG_PRODUCT in it }.map { it.substringBefore(SIG_PRODUCT) }.toSet()
        planned.keys.filter { SIG_PRODUCT !in it && it in named }.forEach { planned.remove(it) }

        // Phase 2: open only the cards found in phase 1, deepest page first (that page is still on screen).
        val orders = JSONArray()
        if (readCards && planned.isNotEmpty()) readOrders(orders, planned, lastPage)

        // Phase 3: cancelled Lazada orders that HA still lists as open. The order number on their detail page
        // tells Home Assistant exactly which entry is cancelled (no name guessing, e.g. after a reorder).
        val closedItems = JSONArray()
        if (pkg == Prefs.LAZADA && closedHits.isNotEmpty()) readCancelled(closedItems)

        val listText = StringBuilder()
        for (i in 0 until pages.length()) {
            if (i > 0) listText.append("\n--- page ${i + 1} ---\n")
            listText.append(pages.getString(i))
        }
        var all = listText.toString()
        for (i in 0 until orders.length()) {
            val o = orders.getJSONObject(i)
            all += "\n" + o.optString("detail_text") + "\n" + o.optString("tracking_text")
        }
        res.put("list_text", listText.toString().take(16000))
            .put("pages", pages.length())
            .put("orders", orders)
            .put("tracking_numbers", JSONArray(Extract.tracking(all)))
            .put("couriers", JSONArray(Extract.couriers(all)))
            .put("details_complete", !detailsBroken)
            .put("maps", mapIds.size)
            .put("closed_items", closedItems)

        if (pkg == Prefs.SHOPEE && details) {
            Prefs.rotateMapImages(mapIds).forEach { CompanionService.instance?.deleteImage(it) }
        }
    }

    // ---------- opening the order lists ----------

    private fun open() {
        when (pkg) {
            Prefs.SHOPEE -> openShopee()
            Prefs.LAZADA -> openLazada()
            else -> throw SyncError("unsupported app $pkg")
        }
    }

    private fun openShopee() {
        val launch = a.packageManager.getLaunchIntentForPackage(pkg) ?: throw SyncError("Shopee not installed")
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        a.startActivity(launch)
        var me = Wait.poll(20_000) { Nodes.findDesc(root(), "tab_bar_button_me") }
        if (me == null) {
            a.back()
            me = Wait.poll(8_000) { Nodes.findDesc(root(), "tab_bar_button_me") }
        }
        if (me == null) throw SyncError("Shopee: 'Me' tab not found")
        click(me)
        val tab = Wait.poll(12_000) { Nodes.findText(root(), shopeeTab) }
            ?: throw SyncError("Shopee: '$shopeeTab' not found")
        click(tab)
        if (!Wait.cond(12_000) { Nodes.hasText(root(), "My Purchases") }) {
            throw SyncError("Shopee: 'My Purchases' did not open")
        }
        Thread.sleep(1500)
    }

    private fun openLazada() {
        val i = Intent(Intent.ACTION_VIEW, Uri.parse(Prefs.LAZADA_ORDERS_URL))
            .setPackage(pkg)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        a.startActivity(i)
        // Since Lazada 8.13 (12/2026) the order list is a web page: its "Total" rows are often below the
        // first screen, so the list counts as loaded once the "My Orders" page shows an order row or its tabs.
        val loaded = Wait.cond(30_000, 600) {
            val l = Nodes.lines(root())
            l.any { it.contains("Total") || LZ_EVENT.containsMatchIn(it) } ||
                (l.contains("My Orders") && l.any { it.equals("To receive", true) })
        }
        if (!loaded) {
            EventLog.add("Lazada screen: ${Nodes.lines(root()).take(25).joinToString(" | ") { it.take(40) }}")
            throw SyncError("Lazada: order list did not load")
        }
        Thread.sleep(1500)
    }

    // ---------- list handling ----------

    private fun isList(r: AccessibilityNodeInfo?): Boolean {
        if (r == null) return false
        if (markers.isNotEmpty()) return markers.all { Nodes.hasText(r, it) }
        return Nodes.lines(r).count { it.contains("Total") } >= 2
    }

    private fun settle(timeoutMs: Long = 6000) {
        var prev = -1
        val end = System.currentTimeMillis() + timeoutMs
        Thread.sleep(600)
        while (System.currentTimeMillis() < end) {
            val h = hashNow()
            if (h != 0 && h == prev) return
            prev = h
            Thread.sleep(700)
        }
    }

    /** Scrolls the order list one screen down with a vertical swipe (never sideways into another tab). */
    private fun scrollForward(): Boolean {
        if (atEnd()) return false
        val before = hashNow()
        a.swipeUp()
        Thread.sleep(1000)
        settle(4000)
        if (hashNow() != before) return true
        val s = Nodes.scrollable(root()) ?: return false
        if (!s.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)) return false
        Thread.sleep(1000)
        settle(4000)
        return hashNow() != before
    }

    /**
     * Back to the top of the order list: both apps keep their scroll position per tab, so the list
     * is opened again from scratch (Shopee: Me > its tab, Lazada: order URL).
     */
    private fun resetList(): Boolean = try {
        open()
        settle(6000)
        true
    } catch (e: SyncError) {
        EventLog.add("Reopen failed: ${e.message}")
        false
    }

    private class Card(
        val sig: String,
        val target: AccessibilityNodeInfo,
        val textNode: AccessibilityNodeInfo,
        val summary: String,
        val productRow: Boolean,
        /** Name matches no open order: opened only to compare its tracking number. */
        val probe: Boolean = false,
        /** Lazada: status label of a card the seller delivers himself ("In Transit"), null for courier cards. */
        val sellerStatus: String? = null,
    )

    /** Tracking numbers of open orders that no card has named yet. */
    private fun missingTracking(): Set<String> =
        wantedTn.filterIndexed { i, tn -> tn.isNotEmpty() && i !in seenWanted }.toSet()

    private fun findCards(r: AccessibilityNodeInfo): List<Card> {
        val screen = Nodes.bounds(r)
        val texts = Nodes.all(r, 400) { n ->
            n.isVisibleToUser && (n.text?.toString()?.trim()?.length ?: 0) >= 15 &&
                !(n.text?.toString() ?: "").contains("฿") &&
                !IMAGE_NAME.containsMatchIn(n.text?.toString()?.trim() ?: "")
        }
        val out = ArrayList<Card>()
        val usedTargets = HashSet<String>()
        val why = HashMap<String, Int>()
        val feedTop = endTop(r) ?: Int.MAX_VALUE
        fun rej(k: String) { why[k] = (why[k] ?: 0) + 1 }
        if (pkg == Prefs.LAZADA && wanted.isNotEmpty()) {
            // Cancelled / refunded Lazada orders have no event row, so they never become cards. Their product
            // rows still count as "found", otherwise one closed order keeps the whole list being searched.
            val visible = Nodes.all(r, 400) { n -> n.isVisibleToUser && !(n.text?.toString().isNullOrBlank()) }
            visible.forEachIndexed { i, n ->
                if (!CLOSED.containsMatchIn(n.text.toString())) return@forEachIndexed
                val block = visible.drop(i + 1).map { it.text.toString().trim() }
                    .takeWhile { !it.startsWith("Total") && !isLzEvent(it) }
                    .filter { !IMAGE_NAME.containsMatchIn(it) }
                    .take(8)
                val hits = wantedIdx(block.joinToString(" "))
                val anchor = block.firstOrNull {
                    it.length >= 4 && !CLOSED.containsMatchIn(it) && !it.contains("฿") &&
                        !LZ_MESSAGE.containsMatchIn(it) && !QTY.containsMatchIn(it)
                }
                if (anchor != null && CANCELLED.containsMatchIn(n.text.toString())) {
                    hits.forEach { closedHits.putIfAbsent(it, curPage to anchor) }
                }
                if (hits.isNotEmpty() && seenWanted.addAll(hits)) {
                    EventLog.add("Closed in the shop (${n.text.toString().take(20)}): ${hits.joinToString(" / ") { wanted[it].take(40) }}")
                }
            }
        }
        for (t in texts) {
            if (Nodes.bounds(t).top >= feedTop) { rej("feed"); continue }
            var target = Nodes.clickableAncestor(t, 6)
            if (pkg == Prefs.LAZADA && (target == null || Nodes.bounds(target).height() > screen.height() * 0.7)) {
                // Lazada 8.13+ renders the order list as a web page whose rows are not clickable nodes:
                // the event row itself is the target and is opened with a tap.
                target = t
            }
            if (target == null) { rej("noClick"); continue }
            val b = Nodes.bounds(target)
            if (b.isEmpty) { rej("offscreen"); continue }
            val key = b.flattenToString()
            if (key in usedTargets) { rej("dup"); continue }
            if (b.height() > screen.height() * 0.7) { rej("big"); continue }
            val summaryLines = Nodes.lines(target, 60)
            val summary = summaryLines.joinToString(" | ")
            if (RECOMMEND_HINT.containsMatchIn(summary)) { rej("recommend"); continue }
            val parentLines = Nodes.lines(target.parent ?: target, 60)
            val context = (if (parentLines.size <= 35) parentLines else summaryLines).joinToString(" | ")
            val done: String?
            if (pkg == Prefs.LAZADA) {
                // Lazada: the event row of a card opens the delivery detail with courier and tracking number.
                if (!isLzEvent(summary) || QTY.containsMatchIn(summary)) { rej("lzNoEvent"); continue }
                done = if (DELIVERED.containsMatchIn(summary)) "delivered" else null
            } else {
                // Shopee: the product row opens the order with its shipping information.
                if (!QTY.containsMatchIn(summary) && !QTY.containsMatchIn(context)) { rej("noQty"); continue }
                if (!ORDER_HINT.containsMatchIn(summary) && !ORDER_HINT.containsMatchIn(context)) { rej("noHint"); continue }
                val cardLines = if (parentLines.size <= 35) parentLines else summaryLines
                done = if (DELIVERED.containsMatchIn(context) || cardLines.any { DELIVERED_LABEL.matches(it.trim()) }) "delivered" else null
            }
            var sig = (if (pkg == Prefs.SHOPEE) context else summary).take(400)
            var sellerStatus: String? = null
            var label = (if (context.length > summary.length) context else summary).take(1500)
            if (pkg == Prefs.LAZADA) {
                // Lazada's delivery detail page names no product: pass the product rows below the event row.
                // Texts inside the event row itself (the event message) are never taken as product name.
                val rows = texts.asSequence()
                    .filter { Nodes.bounds(it).top >= b.bottom && Nodes.bounds(it).top < feedTop }
                    .takeWhile { !isLzEvent(it.text?.toString().orEmpty()) }
                    .filter {
                        val v = it.text?.toString()?.trim().orEmpty()
                        v.length >= 15 && !IMAGE_NAME.containsMatchIn(v) && !LZ_MESSAGE.containsMatchIn(v)
                    }
                    .take(8)
                    .toList()
                val products = rows.map { it.text.toString().trim() }
                if (products.isNotEmpty()) {
                    label = "Product: ${products.joinToString(" / ")} | $label"
                    // Event and first product name the card the same way at every scroll position.
                    sig = "$summary$SIG_PRODUCT${products[0]}".take(400)
                }
                if (LZ_SELLER.containsMatchIn(summary)) {
                    // There is no delivery page: the product row opens the order page, which shows the number.
                    if (rows.isEmpty()) { rej("sellerNoProduct"); continue }
                    target = rows[0]
                    sellerStatus = statusAbove(r, t)
                }
            }
            val hits = wantedIdx(label)
            // A delivered or closed card still counts as found: its order needs no further search.
            val closed = done ?: if (CLOSED.containsMatchIn(context)) "closed" else null
            val tnKnown = wantedTn.any { it.isNotEmpty() }
            if (closed != null) { seenWanted.addAll(hits); rej(closed); continue }
            if (!Safety.isSafe(target)) { rej("unsafe"); continue }
            if (wanted.isNotEmpty() && hits.isEmpty()) {
                if (tnKnown && sellerStatus == null) {
                    // Maybe an open order under another name: its tracking number decides (phase 2).
                    rej("probe")
                    usedTargets.add(key)
                    out.add(Card(sig, target, t, label, QTY.containsMatchIn(summary), probe = true))
                    continue
                }
                rej("notOpenInHA")
                EventLog.add("Not open in HA: ${label.take(120)}")
                continue
            }
            seenWanted.addAll(hits)
            usedTargets.add(key)
            val tap = if (sellerStatus != null) target else t
            out.add(Card(sig, target, tap, label, QTY.containsMatchIn(summary), sellerStatus = sellerStatus))
        }
        EventLog.add("Cards: ${texts.size} texts, ${out.size} ok, skipped $why")
        // One card per order: prefer the product row over the shop header of the same order.
        return out.groupBy { it.sig }.values.map { g -> g.firstOrNull { it.productRow } ?: g.first() }
    }

    /** The status label right above the event row of a Lazada card ("In Transit"), "" when there is none. */
    private fun statusAbove(r: AccessibilityNodeInfo, event: AccessibilityNodeInfo): String {
        val top = Nodes.bounds(event).top
        return Nodes.all(r, 400) { n -> n.isVisibleToUser && !n.text.isNullOrBlank() && Nodes.bounds(n).bottom <= top }
            .maxByOrNull { Nodes.bounds(it).bottom }
            ?.text?.toString()?.trim().orEmpty().take(40)
    }

    /**
     * True when a card names one of the products Home Assistant still waits for: at least two shared words,
     * or one shared model-like word (letters and digits, e.g. GW3000).
     */
    private fun wantedIdx(text: String): Set<Int> {
        val have = tokens(text)
        return wanted.indices.filter { i ->
            val shared = tokens(wanted[i]).intersect(have)
            shared.size >= 2 || shared.any { t -> t.length >= 4 && t.any(Char::isDigit) && t.any(Char::isLetter) }
        }.toSet()
    }

    /**
     * Opens the cards found in phase 1 and nothing else. Starts with the deepest page, which is still
     * on screen; after each order it goes back to the list (both apps keep the scroll position), so
     * cards on the same page need no new scrolling. Only a card that is not on screen any more
     * reopens the list and scrolls straight to its page.
     */
    private fun readOrders(orders: JSONArray, planned: Map<String, Int>, startPage: Int) {
        val seenTracking = HashSet<String>()
        var probesOpened = 0
        var onPage = startPage
        for ((sig, page) in planned.entries.sortedByDescending { it.value }) {
            if (orders.length() >= maxOrders) break
            var card: Card? = null
            if (onPage == page && isList(root())) card = root()?.let { r -> findCards(r).firstOrNull { it.sig == sig } }
            if (card == null) {
                if (!resetList()) {
                    EventLog.add("Could not return to the order list (markers $markers)")
                    detailsBroken = true
                    return
                }
                onPage = 0
                while (onPage < page && scrollForward()) onPage++
                card = root()?.let { r -> findCards(r).firstOrNull { it.sig == sig } }
                if (card == null && scrollForward()) {
                    onPage++
                    card = root()?.let { r -> findCards(r).firstOrNull { it.sig == sig } }
                }
            }
            if (card == null) {
                EventLog.add("Card not found again: ${sig.take(80)}")
                onPage = -1
                continue
            }
            val probe = sig in probeSigs
            if (probe && (missingTracking().isEmpty() || probesOpened >= MAX_PROBES)) continue
            if (probe) probesOpened++
            val o = openOrder(card)
            if (o != null) {
                val tns = o.optJSONArray("tracking_numbers")
                val found = (0 until (tns?.length() ?: 0)).map { tns!!.getString(it).uppercase() }
                var keep = true
                if (probe) {
                    val idx = wantedTn.indices.firstOrNull { i -> i !in seenWanted && wantedTn[i].isNotEmpty() && wantedTn[i] in found }
                    if (idx == null) {
                        keep = false
                        EventLog.add("Not open in HA (tracking ${found.joinToString(",").ifEmpty { "none" }}): ${card.summary.take(80)}")
                    } else {
                        seenWanted.add(idx)
                        o.put("matched_by_tracking", wantedTn[idx]).put("open_item", wanted[idx])
                        EventLog.add("Matched by tracking number ${wantedTn[idx]}: ${wanted[idx].take(40)}")
                    }
                }
                val key = if (found.isNotEmpty()) found[0] else o.optString("detail_text").hashCode().toString()
                if (keep && seenTracking.add(key)) orders.put(o)
            }
            if (!backToList()) onPage = -1
        }
    }

    private fun readCancelled(out: JSONArray) {
        for ((idx, pa) in closedHits.entries.take(3)) {
            val (page, anchor) = pa
            if (!resetList()) return
            var p = 0
            while (p < page && scrollForward()) p++
            fun findAnchor() = Nodes.find(root()) { it.isVisibleToUser && it.text?.toString()?.trim() == anchor }
            var node = findAnchor()
            if (node == null && scrollForward()) node = findAnchor()
            if (node == null) { EventLog.add("Cancelled order not found again: ${anchor.take(40)}"); continue }
            val before = hashNow()
            if (!a.tapCenter(node)) continue
            if (!Wait.cond(10_000) { val r = root(); r != null && Nodes.hash(r) != before && !isList(r) }) {
                EventLog.add("Cancelled order did not open: ${anchor.take(40)}")
                continue
            }
            settle(6000)
            var lines = Nodes.lines(root())
            if (LZ_ORDER_NO.find(lines.joinToString(" ")) == null && scrollForward()) lines = lines + Nodes.lines(root())
            val text = lines.joinToString(" ")
            val orderNo = LZ_ORDER_NO.find(text)?.groupValues?.get(1)
            val state = if (CANCELLED.containsMatchIn(text)) "Cancelled" else ""
            EventLog.add("Cancelled order ${orderNo ?: "(no order number)"} ${state.ifEmpty { "(state not shown)" }}: ${wanted[idx].take(40)}")
            if (orderNo != null && state.isNotEmpty()) {
                out.put(JSONObject().put("open_item", wanted[idx]).put("order_number", orderNo).put("state", state))
            }
            backToList()
        }
    }

    private fun openOrder(card: Card): JSONObject? {
        val before = hashNow()
        // Web page rows (Lazada 8.13+) are not clickable nodes: a tap on the row opens them.
        var clicked = if (card.target.isClickable) card.target.performAction(AccessibilityNodeInfo.ACTION_CLICK) else false
        if (!clicked) clicked = a.tapCenter(card.textNode)
        if (!clicked) { EventLog.add("Could not open: ${card.summary.take(60)}"); return null }
        val moved = Wait.cond(10_000) { val r = root(); r != null && Nodes.hash(r) != before && !isList(r) }
        if (!moved) { EventLog.add("Order did not open: ${card.summary.take(60)}"); return null }
        settle(6000)
        if (card.sellerStatus != null) return sellerOrder(card)
        var detailLines = Nodes.lines(root())
        var orderNo: String? = null
        if (pkg == Prefs.LAZADA) {
            orderNo = lazadaOrderNumber(detailLines)
            // The Lazada delivery detail is the tracking page itself; its timeline continues below the first screen.
            val more = if (scrollForward()) Nodes.lines(root()) else emptyList()
            detailLines = (detailLines + more.filter { it !in detailLines })
        }
        val o = JSONObject()
            .put("list_entry", card.summary)
            .put("detail_text", detailLines.joinToString("\n").take(5000))
        if (pkg == Prefs.SHOPEE) o.put("list_tab", shopeeTab)
        lastMapId = null
        var tracking = openTracking()
        if (tracking == null && pkg == Prefs.LAZADA) tracking = detailLines.joinToString("\n")
        if (tracking != null) o.put("tracking_text", tracking.take(5000))
        val all = detailLines.joinToString("\n") + "\n" + (tracking ?: "")
        o.put("tracking_numbers", JSONArray(Extract.tracking(all)))
            .put("couriers", JSONArray(Extract.couriers(all)))
        (ORDER_NO_LABELED.find(all)?.groupValues?.get(1) ?: orderNo)?.let { o.put("order_number", it) }
        lastMapId?.let {
            o.put("map_image_id", it).put("map_url", "/api/image/serve/$it/original")
        }
        return o
    }

    /**
     * Lazada's delivery detail names no order number, only the order page behind "View Order" does. Without
     * the number Home Assistant cannot tell which order the page belongs to. The order page is opened once
     * per parcel (the number is remembered), and only the number is taken from it.
     */
    private fun lazadaOrderNumber(lines: List<String>): String? {
        val text = lines.joinToString("\n")
        ORDER_NO_LABELED.find(text)?.let { return it.groupValues[1] }
        val parcel = Extract.tracking(text).firstOrNull()?.uppercase()
        if (parcel != null) {
            val i = wantedTn.indexOf(parcel)
            if (i >= 0) wantedOnList[i].ifEmpty { null }?.let { return it }
            Prefs.orderOf(parcel)?.let { return it }
        }
        val button = Nodes.findText(root(), "View Order") ?: return null
        val screen = root() ?: return null
        val before = hashNow()
        val target = Nodes.clickableAncestor(button, 4)
            ?.takeIf { Nodes.bounds(it).height() < Nodes.bounds(screen).height() * 0.3 }
        if (target?.performAction(AccessibilityNodeInfo.ACTION_CLICK) != true && !a.tapCenter(button)) return null
        if (!Wait.cond(10_000) { val r = root(); r != null && Nodes.hash(r) != before }) {
            EventLog.add("'View Order' did not open")
            return null
        }
        settle(6000)
        fun number(): String? {
            val page = Nodes.lines(root()).joinToString(" ")
            return ORDER_NO_LABELED.find(page)?.groupValues?.get(1)
                ?: LZ_ORDER_NO.findAll(page).map { it.value }.firstOrNull { it in wantedOn }
        }
        var no = number()
        var scrolls = 0
        while (no == null && scrolls < 2 && scrollForward()) {
            scrolls++
            no = number()
        }
        EventLog.add("Order number behind 'View Order': ${no ?: "not found"}")
        if (no != null && parcel != null) Prefs.rememberOrder(parcel, no)
        a.back()
        Wait.cond(8_000) { Nodes.hasText(root(), "View Order") }
        settle(4000)
        return no
    }

    /** An order the seller delivers himself: only its number and the status from the list, no address. */
    private fun sellerOrder(card: Card): JSONObject? {
        fun number(): String? {
            val page = Nodes.lines(root()).joinToString(" ")
            return ORDER_NO_LABELED.find(page)?.groupValues?.get(1)
                ?: LZ_ORDER_NO.findAll(page).map { it.value }.firstOrNull { it in wantedOn }
        }
        var no = number()
        var scrolls = 0
        while (no == null && scrolls < 2 && scrollForward()) {
            scrolls++
            no = number()
        }
        EventLog.add("Seller delivers (${card.sellerStatus}): order ${no ?: "number not found"}")
        if (no == null) return null
        return JSONObject()
            .put("list_entry", card.summary)
            .put("list_status", card.sellerStatus)
            .put("detail_text", "Seller handles the delivery for this order. #$no")
            .put("tracking_numbers", JSONArray())
            .put("order_number", no)
    }

    private fun openTracking(): String? {
        val r = root() ?: return null
        val screen = Nodes.bounds(r)
        val candidates = Nodes.all(r, 60) { n ->
            n.isVisibleToUser && Nodes.label(n).let { TRACK_KW.containsMatchIn(it) || Extract.tracking(it).isNotEmpty() }
        }
        val tried = HashSet<String>()
        for (c in candidates) {
            val target = Nodes.clickableAncestor(c, 5) ?: continue
            val b = Nodes.bounds(target)
            if (!tried.add(b.flattenToString())) continue
            if (b.height().toLong() * b.width() > screen.height().toLong() * screen.width() * 0.6) continue
            if (!Safety.isSafe(target)) continue
            val before = hashNow()
            if (!target.performAction(AccessibilityNodeInfo.ACTION_CLICK)) continue
            if (!Wait.cond(6000) { hashNow() != before }) continue
            settle(6000)
            val firstPage = Nodes.lines(root())
            if (pkg == Prefs.SHOPEE) captureMap(firstPage)
            val sb = StringBuilder(firstPage.joinToString("\n"))
            if (scrollForward()) sb.append("\n").append(Nodes.lines(root()).joinToString("\n"))
            a.back()
            Thread.sleep(1200)
            settle(4000)
            return sb.toString()
        }
        return null
    }

    /** Photographs the live courier map of a Shopee tracking page and uploads it to Home Assistant. */
    private fun captureMap(lines: List<String>) {
        try {
            if (lines.none { it == "Google Map" || it == "Map Marker" }) return
            if (lines.take(6).any { it == "Delivered" || DELIVERED.containsMatchIn(it) }) {
                EventLog.add("Map skipped: parcel delivered")
                return
            }
            val r = root() ?: return
            val screen = Nodes.bounds(r)
            val mapNodes = Nodes.all(r, 10) { n ->
                n.isVisibleToUser && Nodes.label(n).let { it == "Google Map" || it == "Map Marker" || (it.startsWith("©") && it.contains("Google")) }
            }
            if (mapNodes.isEmpty()) { EventLog.add("Map skipped: no map nodes"); return }
            val box = Rect(Nodes.bounds(mapNodes[0]))
            mapNodes.forEach { box.union(Nodes.bounds(it)) }
            // The map spans the full width; when only small marker nodes are exposed, take the area above the copyright line.
            box.left = 0
            box.right = screen.width()
            if (box.height() < screen.height() * 0.15) box.top = (box.bottom - screen.height() * 0.32).toInt()
            box.top = box.top.coerceAtLeast((screen.height() * 0.06).toInt())
            box.bottom = (box.bottom + 8).coerceAtMost(screen.height())
            EventLog.add("Map area ${box.toShortString()} from ${mapNodes.size} nodes")
            if (box.height() < screen.height() * 0.1 || box.height() > screen.height() * 0.7) {
                EventLog.add("Map skipped: odd size")
                return
            }
            Thread.sleep(2500) // map tiles and the courier marker need a moment
            val shot = a.screenshot() ?: run { EventLog.add("Map skipped: no screenshot"); return }
            if (!box.intersect(0, 0, shot.width, shot.height)) return
            var crop = Bitmap.createBitmap(shot, box.left, box.top, box.width(), box.height())
            if (crop.width > 900) {
                crop = Bitmap.createScaledBitmap(crop, 900, (crop.height * 900f / crop.width).toInt(), true)
            }
            val out = ByteArrayOutputStream()
            crop.compress(Bitmap.CompressFormat.JPEG, 80, out)
            val id = Ha.uploadImage(out.toByteArray(), "kurir-map.jpg") ?: return
            lastMapId = id
            mapIds.add(id)
            EventLog.add("Courier map uploaded ($id)")
        } catch (e: Exception) {
            EventLog.add("Map capture failed: ${e.message}")
        }
    }

    private fun backToList(): Boolean {
        repeat(4) {
            val r = root() ?: return false
            if (isList(r)) return true
            a.back()
            Thread.sleep(1300)
            settle(4000)
        }
        return isList(root())
    }

    private fun click(n: AccessibilityNodeInfo) {
        val target = if (n.isClickable) n else Nodes.clickableAncestor(n, 6)
        val ok = target?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
        if (!ok) a.tapCenter(n)
    }
}
