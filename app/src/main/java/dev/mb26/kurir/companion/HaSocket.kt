package dev.mb26.kurir.companion

import android.os.Handler
import android.os.Looper
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject

/** Websocket to Home Assistant: authenticates and listens for kurir_companion_command events. */
class HaSocket(private val listener: Listener) {

    interface Listener {
        fun onSocketState(state: String)
        fun onCommand(data: JSONObject)
    }

    companion object {
        const val COMMAND_EVENT = "kurir_companion_command"
    }

    private val handler = Handler(Looper.getMainLooper())
    private var ws: WebSocket? = null
    @Volatile private var generation = 0
    @Volatile private var running = false
    private var nextId = 1
    private var backoff = 5_000L

    @Volatile var state = "stopped"
        private set

    fun start() {
        running = true
        handler.post { connect() }
    }

    fun stop() {
        running = false
        generation++
        handler.removeCallbacksAndMessages(null)
        ws?.close(1000, "stop")
        ws = null
        setState("stopped")
    }

    fun restart() {
        stop()
        start()
    }

    /** Sends a one-shot websocket command; returns false when not connected. */
    @Synchronized
    fun send(cmd: JSONObject): Boolean {
        val w = ws ?: return false
        if (state != "connected") return false
        cmd.put("id", nextId++)
        return w.send(cmd.toString())
    }

    private fun setState(s: String) {
        if (s == state) return
        state = s
        listener.onSocketState(s)
    }

    private fun connect() {
        if (!running) return
        if (!Ha.configured()) {
            setState("not configured")
            return
        }
        val url = Prefs.haUrl.replaceFirst(Regex("^http"), "ws") + "/api/websocket"
        val gen = ++generation
        nextId = 1
        setState("connecting")
        val req = try {
            Request.Builder().url(url).build()
        } catch (e: Exception) {
            EventLog.add("Invalid HA URL: $url")
            setState("invalid url")
            return
        }
        ws = Ha.http.newWebSocket(req, object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                if (gen == generation) handle(webSocket, text)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (gen == generation) lost("connection failed: ${t.message ?: t.javaClass.simpleName}")
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (gen == generation) lost("closed ($code)")
            }
        })
    }

    private fun handle(socket: WebSocket, text: String) {
        val m = try {
            JSONObject(text)
        } catch (e: Exception) {
            return
        }
        when (m.optString("type")) {
            "auth_required" -> socket.send(
                JSONObject().put("type", "auth").put("access_token", Prefs.token).toString()
            )
            "auth_ok" -> {
                backoff = 5_000L
                socket.send(
                    JSONObject().put("id", nextId++).put("type", "subscribe_events")
                        .put("event_type", COMMAND_EVENT).toString()
                )
                EventLog.add("Connected to Home Assistant")
                setState("connected")
                Ha.flushAsync()
            }
            "auth_invalid" -> {
                EventLog.add("Home Assistant rejected the token")
                setState("auth invalid")
                socket.close(1000, "auth invalid")
            }
            "event" -> m.optJSONObject("event")?.optJSONObject("data")?.let { listener.onCommand(it) }
            "result" -> if (!m.optBoolean("success", true)) {
                EventLog.add("HA websocket error: ${m.optJSONObject("error")?.optString("message")}")
            }
        }
    }

    private fun lost(reason: String) {
        generation++
        ws = null
        if (!running) return
        val authProblem = state == "auth invalid"
        if (!authProblem) {
            EventLog.add("HA websocket $reason")
            setState("disconnected")
        }
        val delay = if (authProblem) 120_000L else backoff
        backoff = (backoff * 2).coerceAtMost(60_000L)
        handler.postDelayed({ connect() }, delay)
    }
}
