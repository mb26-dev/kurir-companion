package dev.mb26.kurir.companion

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONObject

object Prefs {
    const val SHOPEE = "com.shopee.th"
    const val LAZADA = "com.lazada.android"
    const val LAZADA_ORDERS_URL = "https://my.lazada.co.th/customer/order/index/"

    private lateinit var p: SharedPreferences

    fun init(ctx: Context) {
        if (!::p.isInitialized) {
            p = ctx.applicationContext.getSharedPreferences("kurir_companion", Context.MODE_PRIVATE)
        }
    }

    val watched: Set<String> get() = setOf(SHOPEE, LAZADA)

    fun shopOf(pkg: String): String = when (pkg) {
        SHOPEE -> "shopee"
        LAZADA -> "lazada"
        else -> pkg
    }

    var haUrl: String
        get() = p.getString("ha_url", "http://192.168.31.11:8123") ?: ""
        set(v) = p.edit().putString("ha_url", v.trim().trimEnd('/')).apply()

    var token: String
        get() = p.getString("token", "") ?: ""
        set(v) = p.edit().putString("token", v.trim()).apply()

    var deviceName: String
        get() = p.getString("device", "pad_6") ?: "pad_6"
        set(v) {
            val clean = v.trim().lowercase().replace(Regex("[^a-z0-9_]"), "_").ifEmpty { "pad_6" }
            p.edit().putString("device", clean).apply()
        }

    var passiveCapture: Boolean
        get() = p.getBoolean("passive", true)
        set(v) = p.edit().putBoolean("passive", v).apply()

    var readDetails: Boolean
        get() = p.getBoolean("details", true)
        set(v) = p.edit().putBoolean("details", v).apply()

    var maxDetailOrders: Int
        get() = p.getInt("max_details", 8)
        set(v) = p.edit().putInt("max_details", v.coerceIn(0, 20)).apply()

    var autoSyncMinutes: Int
        get() = p.getInt("auto_sync", 0)
        set(v) = p.edit().putInt("auto_sync", v.coerceIn(0, 1440)).apply()

    var keepAwake: Boolean
        get() = p.getBoolean("keep_awake", true)
        set(v) = p.edit().putBoolean("keep_awake", v).apply()

    var lastShopee: String
        get() = p.getString("last_shopee", "") ?: ""
        set(v) = p.edit().putString("last_shopee", v).apply()

    /** Map images of the last two Shopee syncs are kept, older ones are deleted in Home Assistant. */
    fun rotateMapImages(current: List<String>): List<String> {
        val prev = (p.getString("map_prev", "") ?: "").split(',').filter { it.isNotBlank() }
        val cur = (p.getString("map_cur", "") ?: "").split(',').filter { it.isNotBlank() }
        p.edit().putString("map_prev", cur.joinToString(",")).putString("map_cur", current.joinToString(",")).apply()
        return prev.filter { it !in cur && it !in current }
    }

    var lastLazada: String
        get() = p.getString("last_lazada", "") ?: ""
        set(v) = p.edit().putString("last_lazada", v).apply()

    /** Lazada order numbers of a parcel, read once behind "View Order" (the last 60). One parcel can hold several orders. */
    fun ordersOfParcel(parcel: String): List<String> =
        parcelOrders().filter { it.startsWith("$parcel=") }.map { it.substringAfter('=') }

    fun rememberOrder(parcel: String, order: String) {
        val all = parcelOrders().filter { it != "$parcel=$order" } + "$parcel=$order"
        p.edit().putString("parcel_orders", all.takeLast(60).joinToString(",")).apply()
    }

    private fun parcelOrders(): List<String> =
        (p.getString("parcel_orders", "") ?: "").split(',').filter { it.contains('=') }

    /** Shopee orders that have been in the "To Receive" list (the last 60): when one is gone from it, it is finished. */
    fun wasInReceive(order: String): Boolean = order in receiveOrders()

    fun rememberReceive(orders: List<String>) {
        val new = orders.filter { it.isNotEmpty() }
        if (new.isEmpty()) return
        val all = receiveOrders().filter { it !in new } + new
        p.edit().putString("receive_orders", all.takeLast(60).joinToString(",")).apply()
    }

    /** Orders whose delivery is known in Home Assistant (the last 100). */
    fun reportedDeliveries(): Set<String> =
        (p.getString("reported_deliveries", "") ?: "").split(',').filter { it.isNotEmpty() }.toSet()

    fun rememberDelivery(orders: List<String>) {
        val new = orders.filter { it.isNotEmpty() }
        val old = reportedDeliveries()
        if (new.all { it in old }) return
        p.edit().putString("reported_deliveries", (old.filter { it !in new } + new).takeLast(100).joinToString(",")).apply()
    }

    private fun receiveOrders(): List<String> =
        (p.getString("receive_orders", "") ?: "").split(',').filter { it.isNotEmpty() }

    // ---- order cards already read (keys are short hashes of the card text) ----

    private fun key(s: String): String =
        java.security.MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).take(10).joinToString("") { "%02x".format(it) }

    private fun obj(name: String): JSONObject = try {
        JSONObject(p.getString(name, "{}") ?: "{}")
    } catch (_: Exception) {
        JSONObject()
    }

    /** Removes the oldest entries ("at") until [max] are left. */
    private fun trim(o: JSONObject, max: Int) {
        val old = o.keys().asSequence().toList().sortedBy { o.optJSONObject(it)?.optLong("at") ?: 0L }
        old.take((old.size - max).coerceAtLeast(0)).forEach { o.remove(it) }
    }

    /** Order numbers seen behind cards of this shop, product and price (more than one after a reorder). */
    fun ordersOfCard(identity: String): List<String> {
        if (identity.isEmpty()) return emptyList()
        return obj("card_orders").optJSONObject(key(identity))?.optString("orders").orEmpty().split(',').filter { it.isNotEmpty() }
    }

    fun rememberCard(identity: String, order: String) {
        if (identity.isEmpty()) return
        val all = obj("card_orders")
        val orders = (ordersOfCard(identity) - order + order).takeLast(3)
        all.put(key(identity), JSONObject().put("at", System.currentTimeMillis()).put("orders", orders.joinToString(",")))
        trim(all, 80)
        p.edit().putString("card_orders", all.toString()).apply()
    }

    /** What was read behind a card with exactly this text, null when it is new, has changed or is older than [maxAgeMs]. */
    fun cachedCard(sig: String, maxAgeMs: Long): JSONObject? {
        val e = obj("card_cache").optJSONObject(key(sig)) ?: return null
        val age = System.currentTimeMillis() - e.optLong("at")
        return if (age in 0..maxAgeMs) e.optJSONObject("entry") else null
    }

    fun cacheCard(sig: String, entry: JSONObject) {
        val all = obj("card_cache")
        all.put(key(sig), JSONObject().put("at", System.currentTimeMillis()).put("entry", entry))
        trim(all, 40)
        p.edit().putString("card_cache", all.toString()).apply()
    }
}
