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
    private val BUTTON = Regex("(?i)^(order received|track order|view more|see original|contact seller|rate|buy again)$")
    private val ADS = Regex("(?i)^(you may also like|คุณอาจจะชอบ|recommended for you)$")
    private val LIVE = Regex("(?i)out for delivery|being delivered|attempt\\w* to deliver|delivery attempt|(?<!pick up )on (?:its|the) way to you|กำลังนำส่ง")

    /** [identity]: shop, product, variation and price, the same for the whole life of an order. [signature]: identity plus the latest news. */
    data class Shopee(val identity: String, val signature: String)

    /** Null when the upper part of the card (shop, status, product) is not on screen. */
    fun shopee(lines: List<String>, tab: String): Shopee? {
        val rows = lines.map { it.trim() }.filter { it.isNotEmpty() && !BUTTON.matches(it) }
        val status = rows.indexOfFirst { it.equals(tab, true) }
        val qty = rows.indexOfFirst { QTY.matches(it) }
        if (status < 0 || qty <= status + 1) return null
        // More than one status: these are the texts of several cards.
        if (rows.count { it.equals(tab, true) } > 1) return null
        val total = rows.indexOfFirst { TOTAL.matches(it) }
        if (total < 0) return null
        val amount = (total until rows.size).firstOrNull { AMOUNT.matches(rows[it]) } ?: return null
        return Shopee(rows.subList(0, amount + 1).joinToString(" | "), rows.joinToString(" | "))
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

    /** Status label of a Lazada card, "" for anything else that stands above its event row. */
    fun lazadaStatus(above: List<String>): String =
        above.lastOrNull { Regex("(?i)^(to ship|packed|ready to ship|shipped|in transit|out for delivery|delivered)$").matches(it.trim()) }?.trim().orEmpty()
}
