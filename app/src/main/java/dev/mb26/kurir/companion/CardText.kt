package dev.mb26.kurir.companion

import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Texts of order cards and tracking pages. Pure Kotlin, see CardTextTest. */
object CardText {
    private val QTY = Regex("(?i)^x\\s?\\d+$")
    private val TOTAL = Regex("(?i)^total\\b.*")
    private val AMOUNT = Regex("^฿.*")
    /** Buttons below a card: they come and go with the scroll position and say nothing about the parcel. */
    private val BUTTON = Regex("(?i)^(order received|track order|view more|see original|contact seller|rate|buy again|return/refund)$")
    /** Status label in the upper right corner of a Shopee card. A delivered order stays in "To Receive" as "Delivered". */
    private val STATUS = setOf("to receive", "to ship", "delivered", "completed")
    private val DONE = setOf("delivered", "completed")
    private val REFUNDED = Regex("(?i)^(refunded|cancelled|canceled|returned)$")
    private val ADS = Regex("(?i)^(you may also like|คุณอาจจะชอบ|recommended for you)$")
    private val LIVE = Regex("(?i)out for delivery|being delivered|attempt\\w* to deliver|delivery attempt|(?<!pick up )on (?:its|the) way to you|กำลังนำส่ง")

    /** [identity]: shop, product, variation and price, the same for the whole life of an order. [signature]: identity plus the latest news. */
    data class Shopee(val identity: String, val signature: String, val delivered: Boolean = false)

    /** Null when the upper part of the card (shop, status, product) is not on screen. */
    fun shopee(lines: List<String>, tab: String): Shopee? {
        val rows = lines.map { it.trim() }.filter { it.isNotEmpty() && !BUTTON.matches(it) }
        fun isStatus(s: String) = s.equals(tab, true) || s.lowercase() in STATUS
        val status = rows.indexOfFirst { isStatus(it) }
        val qty = rows.indexOfFirst { QTY.matches(it) }
        if (status < 0 || qty <= status + 1) return null
        // More than one status: these are the texts of several cards.
        if (rows.count { isStatus(it) } > 1) return null
        val total = rows.indexOfFirst { TOTAL.matches(it) }
        if (total < 0) return null
        val amount = (total until rows.size).firstOrNull { AMOUNT.matches(rows[it]) } ?: return null
        val done = rows[status].lowercase() in DONE
        // The status label changes when the parcel arrives, the order stays the same.
        val identity = rows.subList(0, amount + 1).mapIndexed { i, s -> if (i == status && done) "To Receive" else s }
        return Shopee(identity.joinToString(" | "), rows.joinToString(" | "), done && rows.none { REFUNDED.matches(it) })
    }

    /** How far to scroll a list of height [list] so that a card of height [tallest] cut off at the edge is complete on the next screen. */
    fun scrollStep(list: Int, tallest: Int): Int {
        val card = if (tallest > 0) tallest + tallest / 20 else list / 2
        return (list - card).coerceIn(minOf(200, list / 4), list * 3 / 4)
    }

    /**
     * The order behind a delivery page that names only its parcel, null when it is not certain. One parcel can hold
     * several orders, so the number counts only when it is also known for the product on the card.
     */
    fun orderFor(ordersOfParcel: List<String>, ordersOfCard: List<String>): String? =
        ordersOfParcel.filter { it.isNotEmpty() && it in ordersOfCard }.distinct().singleOrNull()

    private val ORDER_NO = Regex(
        "(?i)(?:order\\s*(?:no\\.?|number|id)|หมายเลขคำสั่งซื้อ|เลขที่คำสั่งซื้อ)\\s*[:#]?\\s*#?([0-9A-Z]{14,20})\\b"
    )

    /** Order number on an order page: the labelled one, or one of the [wanted] numbers; null when it is not on screen. */
    fun orderNumber(page: String, wanted: Set<String>): String? =
        ORDER_NO.find(page)?.groupValues?.get(1)?.uppercase()
            ?: Regex("\\b[0-9A-Z]{14,20}\\b").findAll(page).map { it.value }.firstOrNull { it in wanted }

    /**
     * Whether a delivered card has news for Home Assistant. [known]: orders seen behind this card before, [wanted]:
     * open orders in Home Assistant, empty when the sync was started in the app and nobody named them, [done]:
     * deliveries that have been reported already.
     */
    fun reportDelivered(known: List<String>, wanted: Set<String>, done: Set<String> = emptySet()): Boolean =
        known.isEmpty() || known.any { it in wanted } || (wanted.isEmpty() && known.any { it !in done })

    /** File names of pictures that the shop apps expose as text. */
    private val IMAGE = Regex("(?i)^O1CN|!!|-tps-|\\.(jpe?g|png|webp|gif)(_\\S*)?$|^[0-9a-f]{24,}|^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")

    fun isImageName(s: String): Boolean = IMAGE.containsMatchIn(s.trim())

    /** Event row of a Lazada card that names only the promised date: the seller has not packed the order yet. */
    fun noDeliveryPage(event: String): Boolean = event.trim().startsWith("Get by", true)

    enum class Cancelled { OPEN, REPORT, SKIP }

    /** What to do with a cancelled card. [known]: its order numbers when it has been read before; it is opened only once. */
    fun cancelled(known: List<String>, wanted: Set<String>, nameMatches: Boolean): Cancelled = when {
        known.any { it in wanted } -> Cancelled.REPORT
        known.isEmpty() && nameMatches -> Cancelled.OPEN
        else -> Cancelled.SKIP
    }

    /** The parcel is with the driver: the page may show a live map, so it is read every time. */
    fun isLive(card: String): Boolean = LIVE.containsMatchIn(card)

    /** Tracking text without the recommendations and with real dates, so that it stays right when it is used again later. */
    fun trackingText(text: String, today: LocalDate): String {
        val fmt = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)
        return text.lines().takeWhile { !ADS.matches(it.trim()) }.joinToString("\n") {
            when (it.trim().lowercase()) {
                "today" -> today.format(fmt)
                "yesterday" -> today.minusDays(1).format(fmt)
                else -> it
            }
        }
    }

    private val LZ_BLOCK = Regex("^orderShop_ORDERLOGIC_(\\d{15,16})_")

    /** Order number in the element id of a Lazada order block, null for any other element. */
    fun lazadaOrder(id: String?): String? = id?.let { LZ_BLOCK.find(it)?.groupValues?.get(1) }

    private val LZ_STATUS = Regex(
        "(?i)^(to pay|to ship|seller to pack|packed|ready to ship|shipped|in transit|out for delivery|delivered|completed|" +
            "failed delivery|delivery failed|returned|refunded|cancelled|canceled)$"
    )
    private val LZ_CANCELLED = Regex("(?i)^(cancelled|canceled|refunded|returned)$")
    private val LZ_DATE = Regex("^\\d{1,2} [A-Z][a-z]{2}-\\d{1,2} [A-Z][a-z]{2}\\b")
    private val LZ_SELLER = Regex("(?i)seller handles the delivery")
    private val LZ_PROMISE = Regex("(?i)\\s*get by \\d.*$")
    private val LZ_NO_PRODUCT = Regex("(?i)free returns|warranty|^qty|^total\\b|^refund|^extend confirmation|฿")

    /**
     * One order block of the Lazada list. [news]: latest event without the promised date, which changes without news.
     * [entry]: product and event for Home Assistant. [noPage]: there is no delivery page to read, the list says it all.
     */
    data class Lazada(
        val status: String, val news: String, val product: String, val entry: String,
        val cancelled: Boolean, val delivered: Boolean, val seller: Boolean, val noPage: Boolean,
    )

    fun isLazadaEvent(s: String): Boolean =
        LZ_DATE.containsMatchIn(s) || LZ_SELLER.containsMatchIn(s) || noDeliveryPage(s)

    /** [texts]: all texts of the block in reading order, also those that are not on screen yet. */
    fun lazada(texts: List<String>): Lazada {
        val rows = texts.map { it.trim() }.filter { it.isNotEmpty() && !isImageName(it) }
        val status = rows.firstOrNull { LZ_STATUS.matches(it) }.orEmpty()
        val at = rows.indexOfFirst { isLazadaEvent(it) }
        val event = rows.getOrNull(at).orEmpty()
        val from = if (at >= 0) at + 1 else rows.indexOf(status) + 1
        val products = rows.drop(from).filter { it.length >= 15 && !LZ_NO_PRODUCT.containsMatchIn(it) }.take(8)
            .ifEmpty { rows.drop(from).filter { !LZ_NO_PRODUCT.containsMatchIn(it) }.take(1) }
        val seller = LZ_SELLER.containsMatchIn(event)
        return Lazada(
            status = status,
            news = event.replace(LZ_PROMISE, "").trim(),
            product = products.firstOrNull().orEmpty(),
            entry = (if (products.isEmpty()) "" else "Product: ${products.joinToString(" / ")} | ") + event.ifEmpty { status },
            cancelled = LZ_CANCELLED.matches(status),
            delivered = status.equals("delivered", true) || Regex("(?i)package delivered").containsMatchIn(event),
            seller = seller,
            noPage = event.isEmpty() || seller || noDeliveryPage(event),
        )
    }

    /** Scheduled syncs run only with this much battery, or on the charger. */
    const val MIN_BATTERY = 30

    /** Whether a sync that was skipped for low battery is made up for now. */
    fun catchUp(missed: Boolean, charging: Boolean, battery: Int, hour: Int): Boolean =
        missed && (charging || battery >= MIN_BATTERY) && hour in 7..18

    /** Status label of a Lazada card, "" for anything else that stands above its event row. */
    fun lazadaStatus(above: List<String>): String =
        above.lastOrNull { Regex("(?i)^(to ship|packed|ready to ship|shipped|in transit|out for delivery|delivered)$").matches(it.trim()) }?.trim().orEmpty()
}
