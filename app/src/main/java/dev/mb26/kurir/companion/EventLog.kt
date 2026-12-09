package dev.mb26.kurir.companion

import android.util.Log
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object EventLog {
    private val lines = ArrayDeque<String>()
    private val fmt = SimpleDateFormat("dd.MM HH:mm:ss", Locale.US)
    private var last = ""

    @Synchronized
    fun add(msg: String) {
        Log.i("KurirCompanion", msg)
        if (msg == last && lines.isNotEmpty()) return
        last = msg
        lines.addLast(fmt.format(Date()) + "  " + msg)
        while (lines.size > 200) lines.removeFirst()
    }

    @Synchronized
    fun text(): String = lines.reversed().joinToString("\n")

    /** The last [n] log lines, oldest first - sent with every sync result so Home Assistant can show why a sync did what it did. */
    @Synchronized
    fun recent(n: Int): String = lines.toList().takeLast(n).joinToString("\n")
}

object Time {
    private val iso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US)
    @Synchronized
    fun iso(ms: Long = System.currentTimeMillis()): String = iso.format(Date(ms))
}
