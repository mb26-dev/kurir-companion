package dev.mb26.kurir.companion

import android.content.Context
import android.content.SharedPreferences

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

    /** Lazada order number of a parcel, read once behind "View Order" (the last 60 parcels). */
    fun orderOf(parcel: String): String? =
        parcelOrders().firstOrNull { it.startsWith("$parcel=") }?.substringAfter('=')

    fun rememberOrder(parcel: String, order: String) {
        val all = parcelOrders().filter { !it.startsWith("$parcel=") } + "$parcel=$order"
        p.edit().putString("parcel_orders", all.takeLast(60).joinToString(",")).apply()
    }

    private fun parcelOrders(): List<String> =
        (p.getString("parcel_orders", "") ?: "").split(',').filter { it.contains('=') }
}
