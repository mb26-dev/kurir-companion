package dev.mb26.kurir.companion

import android.content.Context
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** REST side of the Home Assistant connection with a small persistent event queue. */
object Ha {
    private lateinit var ctx: Context
    private val jsonType = "application/json; charset=utf-8".toMediaType()
    private val exec = Executors.newSingleThreadExecutor()
    private val seq = AtomicInteger(0)
    private const val MAX_QUEUE = 60

    val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .pingInterval(30, TimeUnit.SECONDS)
        .build()

    fun init(c: Context) {
        ctx = c.applicationContext
        // Left over from a process that ended while writing.
        queueDir().listFiles()?.filter { it.name.endsWith(".part") }?.forEach { it.delete() }
    }

    fun configured(): Boolean = Prefs.haUrl.startsWith("http") && Prefs.token.isNotEmpty()

    private fun queueDir(): File = File(ctx.filesDir, "queue").apply { mkdirs() }

    /** Complete events only: one that is still being written has another ending. */
    private fun queued(): List<File> = queueDir().listFiles()?.filter { it.name.endsWith(".json") }?.sortedBy { it.name } ?: emptyList()

    fun queueSize(): Int = queued().size

    /** Queues a Home Assistant event and sends it as soon as HA is reachable. */
    fun fireEvent(type: String, data: JSONObject) {
        data.put("device", Prefs.deviceName).put("app_version", BuildConfig.VERSION_NAME)
        val name = String.format("%013d_%05d.json", System.currentTimeMillis(), seq.incrementAndGet() % 100000)
        try {
            val part = File(queueDir(), "$name.part")
            part.writeText(JSONObject().put("t", type).put("d", data).toString())
            if (!part.renameTo(File(queueDir(), name))) EventLog.add("Queue write failed: $name")
        } catch (e: Exception) {
            EventLog.add("Queue write failed: ${e.message}")
        }
        val files = queued()
        if (files.size > MAX_QUEUE) {
            // Results of a sync are the last to go.
            val sync = files.filter { try { it.readText().contains("\"t\":\"kurir_companion_sync\"") } catch (_: Exception) { false } }.toSet()
            (files.filter { it !in sync } + sync).take(files.size - MAX_QUEUE).forEach { it.delete() }
        }
        flushAsync()
    }

    fun flushAsync() {
        exec.execute { flush() }
    }

    private fun flush() {
        if (!configured()) return
        for (f in queued()) {
            val item = try {
                JSONObject(f.readText())
            } catch (e: Exception) {
                f.delete(); continue
            }
            val code = post("/api/events/" + item.optString("t"), item.optJSONObject("d")?.toString() ?: "{}")
            // An event Home Assistant cannot read would block all later ones.
            if (code !in 200..299 && code != 400 && code != 413) return
            f.delete()
        }
    }

    fun setState(entityId: String, state: String, attributes: JSONObject) {
        exec.execute {
            if (configured()) {
                post("/api/states/$entityId", JSONObject().put("state", state).put("attributes", attributes).toString())
            }
        }
    }

    /** HTTP status, 0 when Home Assistant was not reached. */
    private fun post(path: String, body: String): Int {
        return try {
            val req = Request.Builder()
                .url(Prefs.haUrl + path)
                .header("Authorization", "Bearer " + Prefs.token)
                .post(body.toRequestBody(jsonType))
                .build()
            http.newCall(req).execute().use { r ->
                if (!r.isSuccessful) EventLog.add("HA $path -> HTTP ${r.code}")
                r.code
            }
        } catch (e: Exception) {
            EventLog.add("HA not reachable: ${e.javaClass.simpleName} ${e.message ?: ""}".trim())
            0
        }
    }

    /** Uploads a JPEG through Home Assistant's image upload API and returns the image id. Blocking. */
    fun uploadImage(bytes: ByteArray, name: String): String? {
        if (!configured()) return null
        return try {
            val body = MultipartBody.Builder().setType(MultipartBody.FORM)
                .addFormDataPart("file", name, bytes.toRequestBody("image/jpeg".toMediaType()))
                .build()
            val req = Request.Builder().url(Prefs.haUrl + "/api/image/upload")
                .header("Authorization", "Bearer " + Prefs.token).post(body).build()
            http.newCall(req).execute().use { r ->
                if (!r.isSuccessful) {
                    EventLog.add("Map upload -> HTTP ${r.code}")
                    null
                } else {
                    JSONObject(r.body?.string() ?: "{}").optString("id").ifEmpty { null }
                }
            }
        } catch (e: Exception) {
            EventLog.add("Map upload failed: ${e.message}")
            null
        }
    }

    /** Blocking connection test, call from a background thread. */
    fun test(): String {
        if (!configured()) return "URL or token missing"
        return try {
            val req = Request.Builder().url(Prefs.haUrl + "/api/")
                .header("Authorization", "Bearer " + Prefs.token).get().build()
            http.newCall(req).execute().use { r ->
                when {
                    r.code == 401 -> "Token rejected (401)"
                    r.isSuccessful -> "OK - " + (r.body?.string()?.take(60) ?: "")
                    else -> "HTTP ${r.code}"
                }
            }
        } catch (e: Exception) {
            "Failed: ${e.javaClass.simpleName} ${e.message ?: ""}"
        }
    }
}
