package dev.mb26.kurir.companion

import android.app.Notification
import android.content.ComponentName
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Forwards every Shopee / Lazada notification with its full text to Home Assistant. */
class ShopNotificationListener : NotificationListenerService() {

    companion object {
        @Volatile var connected = false
    }

    private val seen = LinkedHashSet<String>()
    private val seenFile by lazy { File(filesDir, "seen_notifications.txt") }

    override fun onListenerConnected() {
        super.onListenerConnected()
        Prefs.init(this)
        connected = true
        loadSeen()
        EventLog.add("Notification access connected")
        CompanionService.start(this)
        try {
            activeNotifications?.forEach { handle(it) }
        } catch (_: Exception) {
        }
    }

    override fun onListenerDisconnected() {
        connected = false
        EventLog.add("Notification access disconnected, rebinding")
        requestRebind(ComponentName(this, ShopNotificationListener::class.java))
        super.onListenerDisconnected()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn != null) handle(sbn)
    }

    private fun cs(x: android.os.Bundle, key: String): String = x.getCharSequence(key)?.toString()?.trim().orEmpty()

    private fun handle(sbn: StatusBarNotification) {
        if (sbn.packageName !in Prefs.watched) return
        val n = sbn.notification ?: return
        if ((n.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return
        val x = n.extras ?: return
        val title = cs(x, Notification.EXTRA_TITLE)
        val text = cs(x, Notification.EXTRA_TEXT)
        val big = cs(x, Notification.EXTRA_BIG_TEXT)
        val sub = cs(x, Notification.EXTRA_SUB_TEXT)
        val lines = x.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.map { it.toString() } ?: emptyList()
        if (title.isEmpty() && text.isEmpty() && big.isEmpty()) return
        val sig = "${sbn.packageName}|${sbn.postTime}|${(title + text + big).hashCode()}"
        synchronized(seen) {
            if (!seen.add(sig)) return
            while (seen.size > 300) seen.remove(seen.first())
            saveSeen()
        }
        val all = (listOf(title, text, big, sub) + lines).joinToString("\n")
        val shop = Prefs.shopOf(sbn.packageName)
        Ha.fireEvent(
            "kurir_companion_notification",
            JSONObject()
                .put("shop", shop)
                .put("title", title)
                .put("text", text)
                .put("big_text", big)
                .put("sub_text", sub)
                .put("lines", JSONArray(lines))
                .put("posted", Time.iso(sbn.postTime))
                .put("tracking_numbers", JSONArray(Extract.tracking(all)))
                .put("couriers", JSONArray(Extract.couriers(all)))
        )
        EventLog.add("Push $shop: ${title.take(60)}")
    }

    private fun loadSeen() {
        synchronized(seen) {
            seen.clear()
            try {
                if (seenFile.exists()) seenFile.readLines().filter { it.isNotBlank() }.forEach { seen.add(it) }
            } catch (_: Exception) {
            }
        }
    }

    private fun saveSeen() {
        try {
            seenFile.writeText(seen.joinToString("\n"))
        } catch (_: Exception) {
        }
    }
}
