package app.tiviate.data.addons

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

/**
 * Vivate: Stremio-style addons (the open Stremio addon protocol, as Stremio and Nuvio use it). An addon is a link to a
 * manifest.json; it can offer catalogs (rows of films and series), meta (details and episodes) and streams (sources).
 * The viewer installs addons by link in Settings, like playlists. Vivate ships none.
 */
object Addons {
    data class Catalog(val type: String, val id: String, val name: String, val searchable: Boolean, val searchOnly: Boolean)
    data class Addon(
        val manifestUrl: String,
        val id: String,
        val name: String,
        val description: String,
        val logo: String?,
        val types: Set<String>,
        val catalogs: List<Catalog>,
        /** resource name to (types, id prefixes) it answers for; empty sets mean "all". */
        val resources: Map<String, Pair<Set<String>, Set<String>>>,
        val idPrefixes: Set<String>,
    ) {
        val base: String get() = manifestUrl.removeSuffix("/manifest.json").trimEnd('/')
        fun handles(resource: String, type: String, id: String): Boolean {
            val r = resources[resource] ?: return false
            val types = r.first.ifEmpty { this.types }
            val prefixes = r.second.ifEmpty { idPrefixes }
            return (types.isEmpty() || type in types) && (prefixes.isEmpty() || prefixes.any { id.startsWith(it) })
        }
    }

    data class Meta(
        val id: String,
        val type: String,
        val name: String,
        val poster: String?,
        val background: String? = null,
        val description: String? = null,
        val year: String? = null,
        val rating: String? = null,
        val genres: List<String> = emptyList(),
        val videos: List<Video> = emptyList(),
    )
    data class Video(val id: String, val title: String, val season: Int, val episode: Int, val released: String?, val thumbnail: String?, val overview: String?)
    data class Stream(
        val addon: String,
        val title: String,
        val url: String?,
        val infoHash: String?,
        val fileIdx: Int?,
        val trackers: List<String>,
        val headers: Map<String, String>,
        val external: String?,
        /** The file's size in bytes, when the addon says so (behaviorHints.videoSize, or "1.4 GB" in its text). */
        val sizeBytes: Long? = null,
    ) {
        val p2p get() = url == null && infoHash != null
    }

    private const val PREFS = "vivate_addons"

    /** Installed addons, in the viewer's order; observable for the screens. */
    var installed by mutableStateOf<List<Addon>>(emptyList())
        private set
    /** P2P (torrent) sources: off until the viewer turns them on in Settings → Addons. */
    var p2p by mutableStateOf(false)
        private set

    fun load(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        p2p = prefs.getBoolean("p2p", false)
        installed = runCatching {
            val a = JSONArray(prefs.getString("manifests", "[]"))
            (0 until a.length()).mapNotNull { i -> a.getJSONObject(i).let { o -> parse(o.getString("url"), o.getJSONObject("manifest")) } }
        }.getOrDefault(emptyList())
    }

    fun setP2p(context: Context, on: Boolean) {
        p2p = on
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("p2p", on).apply()
    }

    private fun save(context: Context, raw: List<Pair<String, JSONObject>>) {
        val a = JSONArray()
        raw.forEach { (url, m) -> a.put(JSONObject().put("url", url).put("manifest", m)) }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("manifests", a.toString()).apply()
    }

    private fun rawList(context: Context): MutableList<Pair<String, JSONObject>> = runCatching {
        val a = JSONArray(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("manifests", "[]"))
        (0 until a.length()).map { i -> a.getJSONObject(i).let { it.getString("url") to it.getJSONObject("manifest") } }.toMutableList()
    }.getOrDefault(mutableListOf())

    /** Adds an addon from its link (stremio:// links work too); returns an error message, or null. */
    suspend fun install(context: Context, http: OkHttpClient, link: String): String? = withContext(Dispatchers.IO) {
        var url = link.trim().replace(Regex("^stremio://", RegexOption.IGNORE_CASE), "https://")
        if (url.isEmpty()) return@withContext "Enter the addon's link"
        if (!url.startsWith("http")) url = "https://$url"
        if (!url.endsWith("/manifest.json")) url = url.trimEnd('/') + "/manifest.json"
        val manifest = runCatching { getJson(http, url) }.getOrElse { return@withContext "Couldn't open that link (${it.message})" }
        parse(url, manifest) ?: return@withContext "That link isn't an addon"
        val list = rawList(context).filterNot { it.first == url }.toMutableList()
        list += url to manifest
        save(context, list)
        load(context)
        null
    }

    /** For backups: the addons in order (link and saved manifest) and the P2P switch. */
    fun export(context: Context): JSONObject {
        val a = JSONArray()
        rawList(context).forEach { (url, m) -> a.put(JSONObject().put("url", url).put("manifest", m)) }
        return JSONObject().put("list", a).put("p2p", p2p)
    }

    /** Restores [export]'s addons, added to the ones already here (same link: replaced). */
    fun import(context: Context, o: JSONObject) {
        val incoming = o.optJSONArray("list") ?: JSONArray()
        // "replace" (the web panel): exactly this list, so an addon removed there goes here too.
        val list = if (o.optBoolean("replace")) mutableListOf() else rawList(context)
        for (i in 0 until incoming.length()) {
            val e = incoming.getJSONObject(i)
            val url = e.getString("url")
            list.removeAll { it.first == url }
            list += url to e.getJSONObject("manifest")
        }
        save(context, list)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("p2p", o.optBoolean("p2p")).apply()
        load(context)
    }

    fun remove(context: Context, url: String) {
        save(context, rawList(context).filterNot { it.first == url })
        load(context)
    }

    fun move(context: Context, url: String, delta: Int) {
        val list = rawList(context)
        val i = list.indexOfFirst { it.first == url }
        val j = i + delta
        if (i < 0 || j !in list.indices) return
        list.add(j, list.removeAt(i))
        save(context, list)
        load(context)
    }

    private fun parse(url: String, m: JSONObject): Addon? = runCatching {
        val types = m.optJSONArray("types").strings().toSet()
        val prefixes = m.optJSONArray("idPrefixes").strings().toSet()
        val resources = HashMap<String, Pair<Set<String>, Set<String>>>()
        m.optJSONArray("resources")?.let { a ->
            for (i in 0 until a.length()) {
                when (val r = a.get(i)) {
                    is String -> resources[r] = emptySet<String>() to emptySet()
                    is JSONObject -> resources[r.getString("name")] = r.optJSONArray("types").strings().toSet() to r.optJSONArray("idPrefixes").strings().toSet()
                }
            }
        }
        val catalogs = m.optJSONArray("catalogs")?.let { a ->
            (0 until a.length()).map { i ->
                val c = a.getJSONObject(i)
                val extras = c.optJSONArray("extra")?.let { e -> (0 until e.length()).map { e.getJSONObject(it) } }.orEmpty()
                val search = extras.firstOrNull { it.optString("name") == "search" }
                Catalog(
                    c.getString("type"), c.getString("id"), c.optString("name", c.getString("id")),
                    searchable = search != null || c.optJSONArray("extraSupported").strings().contains("search"),
                    searchOnly = search?.optBoolean("isRequired") == true || c.optJSONArray("extraRequired").strings().contains("search"),
                )
            }
        }.orEmpty()
        Addon(url, m.optString("id", url), m.optString("name", "Addon"), m.optString("description"), m.optString("logo").ifEmpty { null }, types, catalogs, resources, prefixes)
    }.getOrNull()

    private fun JSONArray?.strings(): List<String> = if (this == null) emptyList() else (0 until length()).mapNotNull { optString(it).ifEmpty { null } }

    private fun getJson(http: OkHttpClient, url: String): JSONObject =
        http.newCall(Request.Builder().url(url).header("User-Agent", "Vivate").build()).execute().use { r ->
            check(r.isSuccessful) { "HTTP ${r.code}" }
            JSONObject(r.body.string())
        }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    /** One page of a catalog (100 titles at most by the protocol); [skip] pages further, [search] searches. */
    suspend fun catalog(http: OkHttpClient, addon: Addon, c: Catalog, skip: Int = 0, search: String? = null): List<Meta> = withContext(Dispatchers.IO) {
        val extra = buildList {
            if (!search.isNullOrBlank()) add("search=${enc(search)}")
            if (skip > 0) add("skip=$skip")
        }.joinToString("&")
        val url = "${addon.base}/catalog/${c.type}/${enc(c.id)}" + (if (extra.isEmpty()) "" else "/$extra") + ".json"
        runCatching { getJson(http, url).optJSONArray("metas") }.getOrNull()?.let { a ->
            (0 until a.length()).mapNotNull { i -> meta(a.getJSONObject(i), c.type) }
        }.orEmpty()
    }

    /** Full details (and episodes) from the first addon that knows the title. */
    suspend fun details(http: OkHttpClient, type: String, id: String, fallback: Meta? = null): Meta? = withContext(Dispatchers.IO) {
        for (a in installed.filter { it.handles("meta", type, id) }) {
            val m = runCatching { getJson(http, "${a.base}/meta/$type/${enc(id)}.json").optJSONObject("meta") }.getOrNull()?.let { meta(it, type) }
            if (m != null) return@withContext m
        }
        fallback
    }

    /** Sources as each addon answers (fastest first on screen), rather than waiting for the slowest. */
    fun streamsAsTheyCome(http: OkHttpClient, type: String, id: String) = kotlinx.coroutines.flow.channelFlow {
        installed.filter { it.handles("stream", type, id) }.forEach { a ->
            launch(Dispatchers.IO) {
                val list = runCatching {
                    val arr = getJson(http, "${a.base}/stream/$type/${enc(id)}.json").optJSONArray("streams") ?: JSONArray()
                    (0 until arr.length()).mapNotNull { i -> stream(a.name, arr.getJSONObject(i)) }
                }.getOrDefault(emptyList())
                send(list)
            }
        }
    }

    /** Sources from every addon that serves streams for this title, asked all at once. */
    suspend fun streams(http: OkHttpClient, type: String, id: String): List<Stream> = coroutineScope {
        installed.filter { it.handles("stream", type, id) }.map { a ->
            async(Dispatchers.IO) {
                runCatching {
                    val arr = getJson(http, "${a.base}/stream/$type/${enc(id)}.json").optJSONArray("streams") ?: JSONArray()
                    (0 until arr.length()).mapNotNull { i -> stream(a.name, arr.getJSONObject(i)) }
                }.getOrDefault(emptyList())
            }
        }.awaitAll().flatten()
    }

    private fun stream(addon: String, s: JSONObject): Stream? {
        val url = s.optString("url").ifEmpty { null }
        val hash = s.optString("infoHash").ifEmpty { null }
        val external = s.optString("externalUrl").ifEmpty { null }
        if (url == null && hash == null && external == null) return null
        val hints = s.optJSONObject("behaviorHints")
        val headers = HashMap<String, String>()
        hints?.optJSONObject("proxyHeaders")?.optJSONObject("request")?.let { h -> h.keys().forEach { k -> headers[k] = h.getString(k) } }
        val trackers = s.optJSONArray("sources").strings().filter { it.startsWith("tracker:") }.map { it.removePrefix("tracker:") }
        val title = listOf(s.optString("name"), s.optString("title"), s.optString("description")).filter { it.isNotBlank() }.joinToString("\n")
        val size = hints?.optLong("videoSize")?.takeIf { it > 0 } ?: sizeFromText(title)
        return Stream(addon, title.ifBlank { addon }, url, hash, if (s.has("fileIdx")) s.optInt("fileIdx") else null, trackers, headers, external, size)
    }

    /** "💾 1.4 GB" (or MB) in an addon's text, as bytes. */
    private fun sizeFromText(text: String): Long? {
        val m = Regex("""(\d+(?:[.,]\d+)?)\s*(GB|GiB|MB|MiB)""", RegexOption.IGNORE_CASE).find(text) ?: return null
        val n = m.groupValues[1].replace(',', '.').toDoubleOrNull() ?: return null
        val unit = if (m.groupValues[2].startsWith("G", ignoreCase = true)) 1024.0 * 1024 * 1024 else 1024.0 * 1024
        return (n * unit).toLong()
    }

    private fun meta(o: JSONObject, fallbackType: String): Meta? {
        val id = o.optString("id").ifEmpty { return null }
        val videos = o.optJSONArray("videos")?.let { a ->
            (0 until a.length()).map { a.getJSONObject(it) }.map { v ->
                Video(
                    v.optString("id"), v.optString("title", v.optString("name")), v.optInt("season"), v.optInt("episode", v.optInt("number")),
                    v.optString("released").ifEmpty { null }, v.optString("thumbnail").ifEmpty { null }, v.optString("overview").ifEmpty { null },
                )
            }.filter { it.id.isNotEmpty() }.sortedWith(compareBy({ if (it.season == 0) Int.MAX_VALUE else it.season }, { it.episode }))
        }.orEmpty()
        return Meta(
            id, o.optString("type", fallbackType), o.optString("name", id), o.optString("poster").ifEmpty { null },
            o.optString("background").ifEmpty { null }, o.optString("description").ifEmpty { null },
            o.optString("releaseInfo").ifEmpty { o.optString("year").ifEmpty { null } }, o.optString("imdbRating").ifEmpty { null },
            o.optJSONArray("genres").strings(), videos,
        )
    }
}
