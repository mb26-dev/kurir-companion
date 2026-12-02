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
    }

    fun configured(): Boolean = Prefs.haUrl.startsWith("http") && Prefs.token.isNotEmpty()

    private fun queueDir(): File = File(ctx.filesDir, "queue").apply { mkdirs() }

    fun queueSize(): Int = queueDir().listFiles()?.size ?: 0

    /** Queues a Home Assistant event and sends it as soon as HA is reachable. */
    fun fireEvent(type: String, data: JSONObject) {
        data.put("device", Prefs.deviceName).put("app_version", BuildConfig.VERSION_NAME)
        val name = String.format("%013d_%05d.json", System.currentTimeMillis(), seq.incrementAndGet() % 100000)
        try {
            File(queueDir(), name).writeText(JSONObject().put("t", type).put("d", data).toString())
        } catch (e: Exception) {
            EventLog.add("Queue write failed: ${e.message}")
        }
        val files = queueDir().listFiles()?.sortedBy { it.name } ?: emptyList()
        if (files.size > MAX_QUEUE) files.take(files.size - MAX_QUEUE).forEach { it.delete() }
        flushAsync()
    }

    fun flushAsync() {
        exec.execute { flush() }
    }

    private fun flush() {
        if (!configured()) return
        val files = queueDir().listFiles()?.sortedBy { it.name } ?: return
        for (f in files) {
            val item = try {
                JSONObject(f.readText())
            } catch (e: Exception) {
                f.delete(); continue
            }
            val ok = post("/api/events/" + item.optString("t"), item.optJSONObject("d")?.toString() ?: "{}")
            if (!ok) return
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

    private fun post(path: String, body: String): Boolean {
        return try {
            val req = Request.Builder()
                .url(Prefs.haUrl + path)
                .header("Authorization", "Bearer " + Prefs.token)
                .post(body.toRequestBody(jsonType))
                .build()
            http.newCall(req).execute().use { r ->
                if (!r.isSuccessful) EventLog.add("HA $path -> HTTP ${r.code}")
                r.isSuccessful
            }
        } catch (e: Exception) {
            EventLog.add("HA not reachable: ${e.javaClass.simpleName} ${e.message ?: ""}".trim())
            false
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
