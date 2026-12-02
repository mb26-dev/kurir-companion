package dev.mb26.kurir.companion

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Prefs.init(context)
        EventLog.add("Autostart: ${intent.action?.substringAfterLast('.')}")
        CompanionService.start(context)
    }
}
