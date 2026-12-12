package app.tiviate.data

import android.content.Context
import android.os.Build
import app.tiviate.BuildConfig
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

/**
 * "Send a report to the developer" (owner, 4 Dec 2026): the report goes to Tiviate's relay (report-relay/ in the
 * source), which files it in the developer's private reports repository. Only when the viewer sends it, or turned on
 * automatic crash reports. What it holds: see PRIVACY.md.
 */
object Reports {
    /**
     * Vivate (owner, 12 Dec 2026): reports go to a private ntfy.sh topic; the developer gets each one on his phone
     * (ntfy app) with the report attached. No account needed anywhere; the topic name is long and random.
     */
    const val RELAY = "https://ntfy.sh/vivate-reports-2e21c7edeeacd4a315922f48"

    /** The relay in use (tests point it at their own server). */
    @Volatile var relay: String = RELAY

    val available: Boolean get() = relay.isNotEmpty()

    /** Sends a [kind] ("report" or "crash") report with the viewer's [note]; the report's number, or an [IOException]. */
    suspend fun send(context: Context, http: OkHttpClient, kind: String, note: String): Int {
        val log = Logs.reportText(context, maxSystemLog = 60_000).takeLast(200_000)
        val number = post(http, relay, kind, note, log, BuildConfig.VERSION_NAME, Build.VERSION.RELEASE, "${Build.MANUFACTURER} ${Build.MODEL}")
        Logs.forgetCrash(context.filesDir)
        EventLog.note("Report", "sent as number $number")
        return number
    }

    /**
     * Something went wrong that Tiviate noticed itself (a stream it can't decode, a broken search index): with
     * "Send crash and problem reports automatically" on, it goes to the developer, at most one a day per device.
     */
    suspend fun sendProblem(context: Context, http: OkHttpClient, note: String) {
        if (!available || !problemDue(context.filesDir, System.currentTimeMillis())) return
        problemSent(context.filesDir, System.currentTimeMillis()) // before sending: a failing relay isn't asked again and again
        runCatching { send(context, http, "problem", note) }
    }

    internal fun problemDue(dir: java.io.File, nowMs: Long): Boolean =
        java.io.File(dir, LAST_PROBLEM).takeIf { it.exists() }?.readText()?.trim()?.toLongOrNull()?.let { nowMs - it >= DAY } ?: true

    internal fun problemSent(dir: java.io.File, nowMs: Long) {
        runCatching { java.io.File(dir, LAST_PROBLEM).writeText(nowMs.toString()) }
    }

    private const val LAST_PROBLEM = "last-problem-report"
    private const val DAY = 86_400_000L

    internal suspend fun post(
        http: OkHttpClient, relay: String, kind: String, note: String, log: String, version: String, android: String, device: String,
    ): Int = withContext(Dispatchers.IO) {
        val number = kotlin.random.Random.nextInt(1000, 10000)
        val cleanNote = Logs.clean(note).take(2_000)
        val text = buildString {
            append("Vivate ").append(kind).append(" #").append(number).append('\n')
            append("Version: ").append(version).append("\nAndroid: ").append(android).append("\nDevice: ").append(device).append("\n\n")
            if (cleanNote.isNotBlank()) append("What happened:\n").append(cleanNote).append("\n\n")
            append(log)
        }
        val ascii = { v: String -> v.map { if (it.code in 32..126) it else '?' }.joinToString("").take(200) }
        val url = relay.toHttpUrl().newBuilder()
            .addQueryParameter("message", cleanNote.ifBlank { "($kind, no note)" }.take(1_000))
            .build()
        val request = Request.Builder().url(url)
            .header("Title", ascii("Vivate $kind #$number: $version, $device"))
            .header("Filename", "vivate-$kind-$number.txt")
            .header("Tags", if (kind == "report") "speech_balloon" else "warning")
            .put(text.toRequestBody("text/plain; charset=utf-8".toMediaType()))
            .build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                val json = runCatching { JSONObject(response.body.string()) }.getOrNull()
                throw IOException(json?.optString("error")?.takeIf { it.isNotEmpty() } ?: "HTTP ${response.code}")
            }
        }
        number
    }
}
