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
    private val wantedRaw: List<String> = emptyList(),
    /** Shopee list tab to read: "To Receive" (shipped orders), "To Ship" (paid, not handed over yet) or [COMPLETED]. */
    private val shopeeTab: String = "To Receive",
    /** Look for orders Home Assistant does not know yet: read Shopee's short lists to their end. */
    private val discover: Boolean = false,
) {
    /** Product names of the open orders. */
    private val wanted: List<String> = wantedRaw.map { it.substringBefore(TN_MARK).substringBefore(ON_MARK).trim() }
    /** Known tracking number per open order ("" when none), same order as [wanted]. */
    private val wantedTn: List<String> = wantedRaw.map { it.substringAfter(TN_MARK, "").trim().uppercase() }

    /** Order numbers Home Assistant waits for. */
    private val wantedOnList: List<String> = wantedRaw
        .map { it.substringAfter(ON_MARK, "").substringBefore(TN_MARK).trim().uppercase() }
    private val wantedOn: Set<String> = wantedOnList.filter { it.isNotEmpty() }.toSet()

    companion object {
        /** Shopee's list of finished orders, newest first. */
        const val COMPLETED = "Completed"
        /** A card is opened again after this time even when its text has not changed. */
        private const val CACHE_MS = 20 * 60 * 60 * 1000L
        const val SIG_PRODUCT = " || product: "
        /** [Card.closed] of a cancelled or refunded order. */
        const val CANCELLED_CARD = "cancelled"
        const val TN_MARK = " #TN:"
        /** Since 0.5.0 Home Assistant also sends the order number: "name #ON:<order number> #TN:<tracking number>". */
        const val ON_MARK = " #ON:"
        /** An order number with its label, as order detail pages show it (Lazada "Order No.", Shopee "Order ID"). */
        val ORDER_NO_LABELED = Regex(
            "(?i)(?:order\\s*(?:no\\.?|number|id)|หมายเลขคำสั่งซื้อ|เลขที่คำสั่งซื้อ)\\s*[:#]?\\s*#?((?=[0-9A-Z]*\\d)[0-9A-Z]{14,20})\\b"
        )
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

    /** Indexes of [wanted] that a card in the list has named (open or already delivered). */
    private val seenWanted = HashSet<Int>()
    private var detailsBroken = false
    private var scrolled = 0
    /** Cards cut off at the lower edge while an order with the same text was on screen, with the number of scrolls then. */
    private val cutTwins = HashMap<String, Int>()
    /** Lazada: orders further down the list, not on screen yet, whose page has news to read. */
    private var newsBelow = 0
    /** Lazada: order pages opened in this sync, by [Card.sig]. */
    private val tried = HashSet<String>()
    /** Height of the tallest card seen, for the scroll distance. */
    private var tallest = 0
    /** Orders (as in the constructor) that were in Shopee's "To Receive" list before and are gone from it now. */
    var gone: List<String> = emptyList()
        private set
    private val mapIds = ArrayList<String>()
    private var lastMapId: String? = null

    private fun root(): AccessibilityNodeInfo? = a.shopRoot(pkg)
    private fun hashNow(): Int = Nodes.hash(root())
    /** Top edge of the visible recommendation feed below the orders, or null. */
    private fun endTop(r: AccessibilityNodeInfo?): Int? =
        Nodes.find(r) { it.isVisibleToUser && END_OF_LIST.containsMatchIn(Nodes.label(it)) }?.let { Nodes.bounds(it).top }

    /** True once the recommendations are on screen: everything above them has been seen. */
    private fun atEnd(): Boolean = root()?.let { endTop(it) != null } ?: true

    fun run(res: JSONObject) {
        open()
        settle(8000)
        if (root() == null) throw SyncError("app window not found")

        // One pass from top to bottom: each card is handled where it is seen first. A card is only opened when
        // it is new or its text (latest event, delivery date) has changed since it was read.
        val pages = JSONArray()
        val orders = JSONArray()
        // Cancelled Lazada orders that Home Assistant still lists as open, with the order number from their page.
        val closedItems = JSONArray()
        val seenOrders = HashSet<String>()
        var opened = 0
        var unchanged = 0
        var lastHash = 0
        val screen = object : ListScreen<Card> {
            override fun cards(allowCut: Boolean) = root()?.let { findCards(it, allowCut) } ?: emptyList()
            override fun endVisible() = atEnd()
            override fun scroll() = scrollForward(list = true).also { if (it) scrolled++ }
            override fun reopen(): Boolean { cutTwins.clear(); return resetList() }
        }
        // Lazada's list goes on with the whole order history, newest first: stop once it shows finished orders only.
        val walker = ListWalker(
            screen, { c: Card -> c.sig },
            maxScrolls = if (shopeeTab == COMPLETED) 3 else 12,
            isOpen = { it.closed == null && it.onScreen },
            // An order that is still missing may stand below delivered ones.
            maxFinished = { if (pkg != Prefs.LAZADA) Int.MAX_VALUE else if (seenWanted.size < wanted.size) 5 else 2 },
        )
        walker.walk(
            enough = {
                if (blocksRead) seenWanted.size >= wanted.size && newsBelow == 0
                else wanted.isNotEmpty() && seenWanted.size >= wanted.size && !(discover && pkg == Prefs.SHOPEE)
            },
            onScreen = {
                val lines = Nodes.lines(root())
                val h = lines.hashCode()
                if (h != lastHash) {
                    lastHash = h
                    val end = lines.indexOfFirst { END_OF_LIST.containsMatchIn(it) }
                    pages.put((if (end >= 0) lines.subList(0, end) else lines).joinToString("\n"))
                }
            },
        ) { card ->
            val known = if (card.order.isNotEmpty()) listOf(card.order) else Prefs.ordersOfCard(card.identity)
            if (card.closed == CANCELLED_CARD) {
                fun report(number: String) {
                    val i = wantedOnList.indexOf(number)
                    if (i < 0 || !seenWanted.add(i)) return
                    closedItems.put(JSONObject().put("open_item", wanted[i]).put("order_number", number).put("state", "Cancelled"))
                }
                when (CardText.cancelled(known, wantedOn, wantedIdx(card.summary).isNotEmpty())) {
                    CardText.Cancelled.REPORT -> known.forEach(::report)
                    CardText.Cancelled.OPEN -> if (pkg == Prefs.LAZADA && details && opened < maxOrders) {
                        opened++
                        val number = cancelledOrder(card)
                        if (number != null) {
                            Prefs.rememberCard(card.identity, number)
                            report(number)
                        }
                        return@walk if (backToList()) CardResult.BACK_ON_LIST else CardResult.LIST_LOST
                    }
                    CardText.Cancelled.SKIP -> {}
                }
                return@walk CardResult.NOT_OPENED
            }
            val knownWanted = known.filter { it in wantedOn }
            val hits = if (known.isNotEmpty()) knownWanted.map { wantedOnList.indexOf(it) }.toSet() else wantedIdx(card.summary)
            fun put(o: JSONObject): Boolean {
                val key = o.optString("order_number").ifEmpty { o.optJSONArray("tracking_numbers")?.optString(0).orEmpty() }
                    .ifEmpty { card.sig } + " " + (o.optJSONArray("tracking_numbers")?.optString(0) ?: "")
                return seenOrders.add(key).also { if (it) orders.put(o) }
            }
            // The card itself says that the order has arrived; its page is only opened for the time and the last scans.
            fun putDelivered() {
                if (known.size == 1) put(
                    JSONObject().put("order_number", known[0]).put("list_entry", card.summary)
                        .put("list_status", "Delivered").put("tracking_numbers", JSONArray())
                )
            }
            val done = Prefs.reportedDeliveries()
            // The same product was ordered again: the card may be the new order, although it looks like the old one.
            val again = pkg == Prefs.SHOPEE && known.isNotEmpty() && knownWanted.isEmpty() &&
                wanted.indices.any { wantedOnList[it].isNotEmpty() && it !in seenWanted && CardText.sameProduct(tokens(wanted[it]), tokens(card.summary)) }
            // A delivered Shopee order Home Assistant still waits for (or one never read before) is opened once.
            val arrived = pkg == Prefs.SHOPEE && card.closed == "delivered" && (known.isNotEmpty() || shopeeTab != COMPLETED) &&
                (CardText.reportDelivered(known, wantedOn, done) || again)
            if (card.closed != null && !arrived) {
                seenWanted.addAll(hits)
                // Without a list of open orders, old deliveries that were never on their way in this app are no news.
                val followed = card.order.isEmpty() || wantedOn.isNotEmpty() || card.order in Prefs.ordersOfCard(card.identity)
                if (card.closed == "delivered" && followed && known.size == 1 && CardText.reportDelivered(known, wantedOn, done)) {
                    put(
                        JSONObject().put("order_number", known[0]).put("list_entry", card.summary)
                            .put("list_status", "Delivered").put("tracking_numbers", JSONArray())
                    )
                    Prefs.rememberDelivery(known)
                }
                // Home Assistant named its open orders and this one is not among them: it is closed there.
                if (card.closed == "delivered" && wantedOn.isNotEmpty() && knownWanted.isEmpty()) Prefs.rememberDelivery(known)
                return@walk CardResult.NOT_OPENED
            }
            if (card.listOnly) {
                if (put(fromList(card))) unchanged++
                Prefs.rememberCard(card.identity, card.order)
                seenWanted.addAll(hits)
                return@walk CardResult.NOT_OPENED
            }
            val before = Prefs.cachedCard(card.sig, CACHE_MS)
            val number = before?.optString("order_number").orEmpty()
            val sure = pkg != Prefs.SHOPEE || CardText.trustCache(
                number, known, wantedOn, (0 until orders.length()).map { orders.getJSONObject(it).optString("order_number") }.toSet()
            )
            if (before != null && sure && !(pkg == Prefs.SHOPEE && CardText.isLive(card.sig))) {
                if (!card.sellerStatus.isNullOrEmpty()) before.put("list_status", card.sellerStatus)
                if (card.order.isNotEmpty()) before.put("list_entry", card.summary)
                if (put(before.put("unchanged", true))) unchanged++
                if (arrived) Prefs.rememberDelivery(listOf(number))
                // Only this order has been seen, not another one of the same product.
                if (number.isEmpty()) seenWanted.addAll(hits) else wantedOnList.forEachIndexed { i, on -> if (on == number) seenWanted.add(i) }
                return@walk CardResult.NOT_OPENED
            }
            if (!details || opened >= maxOrders) {
                if (arrived) putDelivered()
                if (card.order.isNotEmpty()) put(fromList(card))
                // It is in the list, only its page was not read.
                seenWanted.addAll(hits)
                return@walk CardResult.NOT_OPENED
            }
            opened++
            tried.add(card.sig)
            EventLog.add("Open: ${card.identity.take(50)} | ${if (card.order.isNotEmpty()) card.sig.take(140) else card.sig.takeLast(60)}")
            val o = openOrder(card)
            if (o == null && arrived) putDelivered()
            // The label on the card counts when the page names no state.
            if (arrived) o?.put("list_status", "Delivered")
            if (o != null && put(o)) {
                val number = o.optString("order_number")
                if (arrived) Prefs.rememberDelivery(listOf(number))
                val tns = o.optJSONArray("tracking_numbers") ?: JSONArray()
                val found = (0 until tns.length()).map { tns.getString(it).uppercase() }
                wantedOnList.forEachIndexed { i, on -> if (on.isNotEmpty() && on == number) seenWanted.add(i) }
                // Without an order number the parcel tells; with one, another order in the same parcel is still to be read.
                if (number.isEmpty()) wantedTn.forEachIndexed { i, tn -> if (tn.isNotEmpty() && tn in found) seenWanted.add(i) }
                if (number.isNotEmpty()) {
                    Prefs.rememberCard(card.identity, number)
                    Prefs.cacheCard(card.sig, forLater(o, card))
                }
            }
            if (backToList()) CardResult.BACK_ON_LIST else CardResult.LIST_LOST
        }
        detailsBroken = !walker.complete
        if (detailsBroken) EventLog.add("Could not return to the order list")
        EventLog.add(
            "List read in one pass: ${walker.scrolls} scroll(s), $opened opened, $unchanged unchanged" +
                if (walker.reopened > 0) ", list opened again ${walker.reopened}x" else ""
        )
        if (wanted.isNotEmpty() && seenWanted.size < wanted.size) {
            val missing = wanted.filterIndexed { i, _ -> i !in seenWanted }
            EventLog.add("Not seen in the list: ${missing.joinToString(" / ") { it.take(40) }}")
        }
        if (pkg == Prefs.SHOPEE && shopeeTab == "To Receive") {
            if (walker.complete && walker.scrolls < 12) {
                gone = wantedRaw.filterIndexed { i, _ -> i !in seenWanted && Prefs.wasInReceive(wantedOnList[i]) }
            }
            Prefs.rememberReceive((0 until orders.length()).map { orders.getJSONObject(it).optString("order_number") })
        }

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
            .put("opened", opened)
            .put("unchanged", unchanged)
            .put("scrolls", walker.scrolls)

        if (pkg == Prefs.SHOPEE && details && shopeeTab == "To Receive") {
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

    /** Switches to [shopeeTab] when the purchase list is already open (after reading another tab). */
    private fun switchShopeeTab(): Boolean {
        val r = root() ?: return false
        if (!Nodes.hasText(r, "My Purchases")) return false
        fun labels() = Nodes.all(root(), 400) { it.isVisibleToUser && Nodes.label(it) == shopeeTab }
        val tab = labels().minByOrNull { Nodes.bounds(it).top } ?: return false
        click(tab)
        // The list has changed when a card with this status shows up below the tabs.
        val y = Nodes.bounds(tab).bottom
        if (!Wait.cond(6_000) { labels().any { Nodes.bounds(it).top > y } }) return false
        Thread.sleep(1000)
        return true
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
        // "Completed" is no button on the "Me" page, only a tab of the purchase list.
        val entry = if (shopeeTab == COMPLETED) "To Receive" else shopeeTab
        val tab = Wait.poll(12_000) { Nodes.findText(root(), entry) }
            ?: throw SyncError("Shopee: '$entry' not found")
        click(tab)
        if (!Wait.cond(12_000) { Nodes.hasText(root(), "My Purchases") }) {
            throw SyncError("Shopee: 'My Purchases' did not open")
        }
        Wait.cond(10_000) { rowsVisible() }
        Thread.sleep(1000)
        if (entry != shopeeTab && !switchShopeeTab()) throw SyncError("Shopee: '$shopeeTab' did not open")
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
        Wait.cond(12_000) { rowsVisible() }
        Thread.sleep(1000)
    }

    // ---------- list handling ----------

    /** The order list by its title and tabs; both stay on screen while the list scrolls. */
    private fun isList(r: AccessibilityNodeInfo?): Boolean {
        if (r == null) return false
        if (pkg == Prefs.SHOPEE) return Nodes.hasText(r, "My Purchases")
        val l = Nodes.lines(r)
        return l.contains("My Orders") && l.any { it.equals("To receive", true) }
    }

    /** At least one order has loaded. */
    private fun rowsVisible(): Boolean =
        Nodes.lines(root()).any { it.startsWith("Total") || (pkg == Prefs.LAZADA && isLzEvent(it)) }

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

    /**
     * Scrolls one screen down with a vertical swipe (never sideways into another tab). In the order [list] only so
     * far that a card cut off at the lower edge is complete afterwards, also in landscape.
     */
    private fun scrollForward(list: Boolean = false): Boolean {
        if (atEnd()) return false
        val before = hashNow()
        val height = if (list && pkg == Prefs.SHOPEE) Nodes.scrollable(root())?.let { Nodes.bounds(it).height() } ?: 0 else 0
        if (height <= 0 || !a.dragUp(CardText.scrollStep(height, tallest))) a.swipeUp()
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

    private data class Card(
        /** The card with its latest news: unchanged text means nothing new to read. */
        val sig: String,
        /** The card without its news: the same for the whole life of an order. */
        val identity: String,
        val target: AccessibilityNodeInfo,
        val textNode: AccessibilityNodeInfo,
        val summary: String,
        /** "delivered" or "closed" when the card says so. */
        val closed: String?,
        /** Lazada: status label of a card the seller delivers himself ("In Transit"), null for courier cards. */
        val sellerStatus: String? = null,
        /** A row with the product, not the shop's name above it (that one opens the shop). */
        val productRow: Boolean = true,
        /** Lazada: the product below the event row; it opens the order page. */
        val product: AccessibilityNodeInfo? = null,
        /** Lazada: status label of the card ("To Ship"). */
        val status: String = "",
        /** Lazada: order number from the list itself, "" when the list does not tell. */
        val order: String = "",
        /** Lazada: there is no delivery page, the card says everything. */
        val listOnly: Boolean = false,
        val onScreen: Boolean = true,
        /** Top and bottom of the whole card on screen. */
        val range: Pair<Int, Int> = 0 to 0,
    )

    /** True when the last look at the Lazada list found order numbers in it. */
    private var blocksRead = false

    /**
     * Lazada's list holds number, status and latest event of every loaded order, also of those below the screen.
     * Only an order whose delivery page has news has to be scrolled to; all others are read from here.
     */
    private fun lazadaBlocks(r: AccessibilityNodeInfo, allowCut: Boolean): List<Card> {
        val blocks = Nodes.all(r, 80) { CardText.lazadaOrder(it.viewIdResourceName) != null }.map { n ->
            Triple(n, CardText.lazadaOrder(n.viewIdResourceName)!!, Nodes.all(n, 200) { !it.text.isNullOrBlank() })
        }
        val read = blocks.map { (_, _, texts) -> CardText.lazada(texts.map { it.text.toString() }) }
        var below = 0
        val out = ArrayList<Card>()
        blocks.forEachIndexed { i, (node, number, texts) ->
            val b = read[i]
            // One order can come in several blocks (several shops): it is finished when all of them are.
            val same = blocks.indices.filter { blocks[it].second == number }.map { read[it] }
            val closed = when {
                b.cancelled -> if (same.all { it.cancelled }) CANCELLED_CARD else "closed"
                b.delivered -> if (same.all { it.delivered || it.cancelled }) "delivered" else "closed"
                else -> null
            }
            val sig = "${node.viewIdResourceName} | ${b.status} | ${b.news}"
            val event = texts.firstOrNull { CardText.isLazadaEvent(it.text.toString().trim()) }
            if (closed == null && !b.noPage && sig !in tried && Prefs.cachedCard(sig, CACHE_MS) == null) {
                if (event == null || !event.isVisibleToUser || Nodes.bounds(event).height() < (if (allowCut) 12 else 40)) {
                    below++
                    return@forEachIndexed
                }
            }
            val target = event ?: node
            out.add(
                Card(
                    sig, b.product, target, target, b.entry, closed, status = b.status, order = number,
                    listOnly = closed == null && b.noPage, onScreen = node.isVisibleToUser,
                )
            )
        }
        if (blocks.isNotEmpty() && (!blocksRead || below != newsBelow)) {
            EventLog.add("Orders in the list: ${blocks.size}, news below the screen: $below")
        }
        newsBelow = below
        blocksRead = blocks.isNotEmpty()
        return out
    }

    /** What the Lazada list alone says about an order. */
    private fun fromList(card: Card): JSONObject = JSONObject()
        .put("list_entry", card.summary)
        .put("list_status", card.status)
        .put("tracking_numbers", JSONArray())
        .put("order_number", card.order)
        .apply {
            if (LZ_SELLER.containsMatchIn(card.summary)) {
                put("detail_text", "Seller handles the delivery for this order. #${card.order}")
            }
        }

    private fun findCards(r: AccessibilityNodeInfo, allowCut: Boolean = false): List<Card> {
        if (pkg == Prefs.LAZADA) {
            val blocks = lazadaBlocks(r, allowCut)
            if (blocksRead) return blocks
            // Lazada has changed its page: read the cards by their texts, one screen at a time.
        }
        val screen = Nodes.bounds(r)
        val texts = Nodes.all(r, 400) { n ->
            n.isVisibleToUser && (n.text?.toString()?.trim()?.length ?: 0) >= 15 &&
                !(n.text?.toString() ?: "").contains("฿") &&
                !CardText.isImageName(n.text?.toString().orEmpty())
        }
        val out = ArrayList<Card>()
        val usedTargets = HashSet<String>()
        val why = HashMap<String, Int>()
        val cut = HashSet<String>()
        val end = endTop(r)
        val feedTop = end ?: Int.MAX_VALUE
        // A card that touches the lower edge may hide its last lines; the next screen shows it completely.
        val lowerEdge = if (allowCut || end != null) Int.MAX_VALUE
            else (Nodes.scrollable(r)?.let { Nodes.bounds(it).bottom } ?: screen.bottom) - 6
        fun rej(k: String) { why[k] = (why[k] ?: 0) + 1 }
        if (pkg == Prefs.LAZADA && wanted.isNotEmpty()) {
            // Cancelled Lazada orders have no event row: their product row stands for the card.
            val visible = Nodes.all(r, 400) { n -> n.isVisibleToUser && !(n.text?.toString().isNullOrBlank()) }
            visible.forEachIndexed { i, n ->
                if (!CANCELLED.containsMatchIn(n.text.toString()) || n.text.length > 25) return@forEachIndexed
                val anchor = visible.drop(i + 1)
                    .takeWhile { val v = it.text.toString().trim(); !v.startsWith("Total") && !isLzEvent(v) }
                    .take(12)
                    .firstOrNull {
                        val v = it.text.toString().trim()
                        v.length >= 4 && !CardText.isImageName(v) && !CLOSED.containsMatchIn(v) && !v.contains("฿") &&
                            !LZ_MESSAGE.containsMatchIn(v) && !QTY.containsMatchIn(v)
                    } ?: return@forEachIndexed
                val product = anchor.text.toString().trim()
                val id = "$CANCELLED_CARD | $product"
                out.add(Card(id, id, anchor, anchor, product, CANCELLED_CARD))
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
            var done: String?
            if (pkg == Prefs.LAZADA) {
                // Lazada: the event row of a card opens the delivery detail with courier and tracking number.
                if (!isLzEvent(summary) || QTY.containsMatchIn(summary)) { rej("lzNoEvent"); continue }
                done = if (DELIVERED.containsMatchIn(summary)) "delivered" else null
            } else {
                // Shopee: the product row opens the order with its shipping information.
                if (!QTY.containsMatchIn(summary) && !QTY.containsMatchIn(context)) { rej("noQty"); continue }
                if (!ORDER_HINT.containsMatchIn(summary) && !ORDER_HINT.containsMatchIn(context)) { rej("noHint"); continue }
                done = null
            }
            var sig = "$summary$SIG_PRODUCT"
            var identity = ""
            var sellerStatus: String? = null
            var product: AccessibilityNodeInfo? = null
            var range = b.top to b.bottom
            if (pkg == Prefs.SHOPEE) {
                // The clickable row is the whole card or only its product row; then the card is its parent.
                val own = CardText.shopee(summaryLines, shopeeTab)
                val cardNode = if (own != null) target else target.parent ?: target
                val cardLines = if (own != null) summaryLines else parentLines
                val text = own ?: CardText.shopee(parentLines, shopeeTab)
                if (text == null) { rej("partial"); continue }
                if (Nodes.bounds(cardNode).bottom >= lowerEdge) { rej("cut"); cut.add(text.signature); continue }
                tallest = maxOf(tallest, Nodes.bounds(cardNode).height())
                range = Nodes.bounds(cardNode).let { it.top to it.bottom }
                done = if (text.refunded) CANCELLED_CARD else if (text.delivered) "delivered" else null
                sig = text.signature
                identity = text.identity
            }
            var label = (if (pkg == Prefs.SHOPEE) sig else if (context.length > summary.length) context else summary).take(1500)
            if (pkg == Prefs.LAZADA) {
                // Lazada's delivery detail page names no product: pass the product rows below the event row.
                // Texts inside the event row itself (the event message) are never taken as product name.
                val rows = texts.asSequence()
                    .filter { Nodes.bounds(it).top >= b.bottom && Nodes.bounds(it).top < feedTop }
                    .takeWhile { !isLzEvent(it.text?.toString().orEmpty()) }
                    .filter {
                        val v = it.text?.toString()?.trim().orEmpty()
                        v.length >= 15 && !CardText.isImageName(v) && !LZ_MESSAGE.containsMatchIn(v)
                    }
                    .take(8)
                    .toList()
                val products = rows.map { it.text.toString().trim() }
                product = rows.firstOrNull()
                if (products.isEmpty()) {
                    // Only the event row is on screen: the next screen shows the card with its product.
                    if (!allowCut) { rej("cut"); continue }
                } else {
                    label = "Product: ${products.joinToString(" / ")} | $label"
                    // Event and first product name the card the same way at every scroll position.
                    sig = "$summary$SIG_PRODUCT${products[0]}"
                    identity = products[0]
                }
                if (LZ_SELLER.containsMatchIn(summary)) {
                    // There is no delivery page: the product row opens the order page, which shows the number.
                    if (rows.isEmpty()) { rej("sellerNoProduct"); continue }
                    target = rows[0]
                    sellerStatus = statusAbove(r, t)
                }
            }
            // A delivered or closed card still counts as found: its order needs no further search.
            val closed = done ?: if (pkg == Prefs.LAZADA && CLOSED.containsMatchIn(context)) "closed" else null
            if ((closed == null || pkg == Prefs.SHOPEE && closed == "delivered") && !Safety.isSafe(target)) { rej("unsafe"); continue }
            usedTargets.add(key)
            val tap = if (sellerStatus != null) target else t
            val status = if (pkg == Prefs.LAZADA) statusAbove(r, t) else ""
            out.add(Card(sig, identity, target, tap, label, closed, sellerStatus, QTY.containsMatchIn(summary), product, status, range = range))
        }
        EventLog.add("Cards: ${texts.size} texts, ${out.size} ok, skipped $why")
        // One card per order: prefer the product row over the shop header of the same order.
        return out.groupBy { it.sig }.values.flatMap { g ->
            // Two orders of the same product have the same text, but each has its own place in the list.
            var number = if (pkg == Prefs.SHOPEE) CardText.sameTextOrders(g.map { it.range }) else g.map { 0 }
            val sig = g[0].sig
            if (sig in cut && sig !in cutTwins) cutTwins[sig] = scrolled
            // The one that was cut off before is complete now, and the first one has left the screen.
            if (number.all { it == 0 } && (cutTwins[sig] ?: scrolled) < scrolled) number = number.map { 1 }
            g.indices.groupBy { number[it] }.map { (n, rows) ->
                val card = g[rows.firstOrNull { g[it].productRow } ?: rows.first()]
                if (n == 0) card else card.copy(sig = "${card.sig} #${n + 1}")
            }
        }
    }

    /** The status label right above the event row of a Lazada card ("In Transit"), "" when there is none. */
    private fun statusAbove(r: AccessibilityNodeInfo, event: AccessibilityNodeInfo): String {
        val top = Nodes.bounds(event).top
        return CardText.lazadaStatus(
            Nodes.all(r, 400) { n -> n.isVisibleToUser && !n.text.isNullOrBlank() && Nodes.bounds(n).bottom <= top }
                .sortedBy { Nodes.bounds(it).bottom }
                .map { it.text.toString().trim() }
                .takeLast(4)
        )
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

    /** What is kept of an order page for syncs in which its card has not changed: no address, no map. */
    private fun forLater(o: JSONObject, card: Card): JSONObject = JSONObject(o.toString()).apply {
        if (card.sellerStatus == null) remove("detail_text")
        remove("map_image_id")
        remove("map_url")
    }

    /** Order number of a cancelled Lazada card from its order page, null when the page does not confirm it. */
    private fun cancelledOrder(card: Card): String? {
        val before = hashNow()
        if (!tap(card.textNode)) return null
        if (!Wait.cond(10_000) { val r = root(); r != null && Nodes.hash(r) != before && !isList(r) }) {
            EventLog.add("Cancelled order did not open: ${card.summary.take(40)}")
            return null
        }
        settle(6000)
        var text = Nodes.lines(root()).joinToString(" ")
        if (LZ_ORDER_NO.find(text) == null && scrollForward()) text += " " + Nodes.lines(root()).joinToString(" ")
        val number = LZ_ORDER_NO.find(text)?.groupValues?.get(1)
        val sure = CANCELLED.containsMatchIn(text)
        EventLog.add("Cancelled order ${number ?: "(no order number)"}${if (sure) "" else " (state not shown)"}: ${card.summary.take(40)}")
        return number?.takeIf { sure }
    }

    private fun openOrder(card: Card): JSONObject? {
        if (pkg == Prefs.LAZADA && card.product != null && CardText.noDeliveryPage(card.sig)) return orderPage(card)
        val before = hashNow()
        // Web page rows (Lazada 8.13+) are not clickable nodes: a tap on the row opens them.
        var clicked = if (card.target.isClickable) card.target.performAction(AccessibilityNodeInfo.ACTION_CLICK) else false
        if (!clicked) clicked = tap(card.textNode)
        if (!clicked) { EventLog.add("Could not open: ${card.summary.take(60)}"); return null }
        val moved = Wait.cond(10_000) { val r = root(); r != null && Nodes.hash(r) != before && !isList(r) }
        if (!moved) {
            // Not every packed order has a delivery page yet: number and status are in the list.
            if (card.order.isNotEmpty()) {
                EventLog.add("No delivery page yet (${card.status}): order ${card.order}")
                return fromList(card)
            }
            // An order that is not handed over yet has no delivery page: its order page tells the number.
            if (card.product != null && card.sellerStatus == null) return orderPage(card)
            EventLog.add("Order did not open: ${card.summary.take(60)}")
            return null
        }
        settle(6000)
        if (card.sellerStatus != null) return sellerOrder(card)
        var detailLines = Nodes.lines(root())
        var orderNo: String? = null
        if (pkg == Prefs.LAZADA) {
            orderNo = card.order.ifEmpty { lazadaOrderNumber(detailLines, card) }
            // The Lazada delivery detail is the tracking page itself; its timeline continues below the first screen.
            // "Order received" is its oldest entry: no need to scroll when it is on screen.
            val more = if (detailLines.none { it == "Order received" } && scrollForward()) Nodes.lines(root()) else emptyList()
            detailLines = (detailLines + more.filter { it !in detailLines })
        }
        val o = JSONObject()
            .put("list_entry", card.summary)
            .put("detail_text", detailLines.joinToString("\n").take(5000))
        if (pkg == Prefs.SHOPEE) {
            o.put("list_tab", shopeeTab)
            // Before the tracking page is opened: it is another page.
            orderNo = shopeeOrderNumber()
        }
        lastMapId = null
        val page = if (pkg == Prefs.LAZADA) detailLines.joinToString("\n") else openTracking()
        val tracking = page?.let { CardText.trackingText(it, java.time.LocalDate.now()) }
        if (tracking != null) o.put("tracking_text", tracking.take(5000))
        val all = detailLines.joinToString("\n") + "\n" + (tracking ?: "")
        o.put("tracking_numbers", JSONArray(Extract.tracking(all)))
            .put("couriers", JSONArray(Extract.couriers(all)))
        // The number of the order page counts, not one a courier mentions in the tracking text.
        (card.order.ifEmpty { null } ?: orderNo ?: ORDER_NO_LABELED.find(all)?.groupValues?.get(1)?.uppercase())?.let { o.put("order_number", it) }
        lastMapId?.let {
            o.put("map_image_id", it).put("map_url", "/api/image/serve/$it/original")
        }
        return o
    }

    /**
     * The order number stands below all products of Shopee's order page. The page holds it from the start, also when
     * it is not on screen yet, so nothing has to be scrolled. Without the number Home Assistant cannot use the page.
     */
    private fun shopeeOrderNumber(): String? {
        var no: String? = null
        Wait.cond(5_000) {
            val texts = Nodes.all(root(), 700) { !it.text.isNullOrBlank() }.map { it.text.toString().trim() }
            no = CardText.orderNumber(texts.joinToString("\n"), wantedOn)
            no != null
        }
        EventLog.add("Shopee order number: ${no ?: "not found"}")
        return no
    }

    /**
     * Lazada's delivery detail names no order number, only the order page behind "View Order" does. Without
     * the number Home Assistant cannot tell which order the page belongs to. The order page is opened once
     * per parcel (the number is remembered), and only the number is taken from it.
     */
    private fun lazadaOrderNumber(lines: List<String>, card: Card): String? {
        val text = lines.joinToString("\n")
        ORDER_NO_LABELED.find(text)?.let { return it.groupValues[1] }
        val parcel = Extract.tracking(text).firstOrNull()?.uppercase()
        if (parcel != null) {
            val orders = wantedOnList.filterIndexed { i, _ -> wantedTn[i] == parcel } + Prefs.ordersOfParcel(parcel)
            CardText.orderFor(orders, Prefs.ordersOfCard(card.identity))?.let { return it }
        }
        val button = Nodes.findText(root(), "View Order") ?: return null
        val screen = root() ?: return null
        val before = hashNow()
        val target = Nodes.clickableAncestor(button, 4)
            ?.takeIf { Nodes.bounds(it).height() < Nodes.bounds(screen).height() * 0.3 }
        if (target?.performAction(AccessibilityNodeInfo.ACTION_CLICK) != true && !tap(button)) return null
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

    /** A Lazada order without a delivery page: number from its order page, status from the list, no address. */
    private fun orderPage(card: Card): JSONObject? {
        val before = hashNow()
        if (!isList(root()) || !tap(card.product ?: return null)) return null
        if (!Wait.cond(10_000) { val r = root(); r != null && Nodes.hash(r) != before && !isList(r) }) {
            EventLog.add("Order did not open: ${card.identity.take(60)}")
            return null
        }
        settle(6000)
        val no = pageNumber()
        EventLog.add("No delivery page yet (${card.status.ifEmpty { "no status" }}): order ${no ?: "number not found"}")
        if (no == null) return null
        return JSONObject()
            .put("list_entry", card.summary)
            .put("list_status", card.status)
            .put("tracking_numbers", JSONArray())
            .put("order_number", no)
    }

    /** An order the seller delivers himself: only its number and the status from the list, no address. */
    private fun sellerOrder(card: Card): JSONObject? {
        val no = pageNumber()
        EventLog.add("Seller delivers (${card.sellerStatus}): order ${no ?: "number not found"}")
        if (no == null) return null
        return JSONObject()
            .put("list_entry", card.summary)
            .put("list_status", card.sellerStatus)
            .put("detail_text", "Seller handles the delivery for this order. #$no")
            .put("tracking_numbers", JSONArray())
            .put("order_number", no)
    }

    /** Order number on the open Lazada order page, which may start above it. */
    private fun pageNumber(): String? {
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
        return no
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
            // The oldest entry or the recommendations on screen: the timeline is complete.
            val whole = firstPage.any { it == "Order is placed" || END_OF_LIST.containsMatchIn(it) }
            if (!whole && scrollForward()) sb.append("\n").append(Nodes.lines(root()).joinToString("\n"))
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
            if (isList(r)) {
                Wait.cond(8_000) { rowsVisible() }
                return true
            }
            a.back()
            Wait.cond(3_000) { isList(root()) }
            settle(3000)
        }
        return isList(root())
    }

    /** The only way to tap by position: rows of a web page are no buttons, so nothing else tells what lies there. */
    private fun tap(n: AccessibilityNodeInfo): Boolean {
        if (!Safety.isSafeTap(root(), n)) {
            EventLog.add("Not tapped, it looks like a button: ${Nodes.label(n).take(40)}")
            return false
        }
        return a.tapCenter(n)
    }

    private fun click(n: AccessibilityNodeInfo) {
        val target = if (n.isClickable) n else Nodes.clickableAncestor(n, 6)
        val ok = target?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
        if (!ok) tap(n)
    }
}
