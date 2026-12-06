package app.vivate.desktop

import app.tiviate.core.io.Decompress
import app.tiviate.core.m3u.M3uParser
import app.tiviate.core.xmltv.XmltvChannel
import app.tiviate.core.xmltv.XmltvHandler
import app.tiviate.core.xmltv.XmltvParser
import app.tiviate.core.xmltv.XmltvProgramme
import app.tiviate.core.xtream.XtreamCredentials
import app.tiviate.core.xtream.XtreamJson
import app.tiviate.core.xtream.XtreamUrls
import okhttp3.OkHttpClient
import okhttp3.Request
import okio.buffer
import okio.source
import java.io.File
import java.util.concurrent.TimeUnit

data class Channel(
    val key: String,
    val name: String,
    val url: String,
    val logo: String?,
    val group: String,
    val number: Int,
    val epgId: String?,
    val userAgent: String?,
    val referrer: String?,
)

data class Programme(val start: Long, val stop: Long, val title: String, val description: String?)

/** Downloads and parses playlists and guides with the same parsers as the Android app. */
object Loader {
    const val UA = "Vivate/1.0 (Desktop)"

    val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private fun get(url: String, ua: String? = null) =
        http.newCall(Request.Builder().url(url).header("User-Agent", ua?.takeIf { it.isNotBlank() } ?: UA).build()).execute()

    private fun creds(s: Source) = XtreamCredentials(XtreamUrls.normalizeServer(s.url), s.user.trim(), s.pass.trim())

    /** Checks an Xtream login; returns an error message or null when it works. */
    fun checkXtream(s: Source): String? = runCatching {
        get(XtreamUrls.api(creds(s))).use { r ->
            if (!r.isSuccessful) return "Server answered HTTP ${r.code}"
            val acc = XtreamJson.account(r.body.source())
            if (!acc.authorized) "Wrong username or password" else null
        }
    }.getOrElse { it.message ?: it.javaClass.simpleName }

    fun channels(s: Source): List<Channel> = when (s.kind) {
        "xtream" -> xtream(s)
        "file" -> File(s.url).inputStream().use { m3u(s, Decompress.wrap(it)) }
        else -> get(s.url, s.userAgent).use { r ->
            check(r.isSuccessful) { "Playlist answered HTTP ${r.code}" }
            m3u(s, Decompress.wrap(r.body.byteStream()))
        }
    }

    private fun m3u(s: Source, input: java.io.InputStream): List<Channel> {
        val out = ArrayList<Channel>()
        val keys = app.tiviate.core.match.StableKeyAssigner() // same keys as Android, so favourites carry over
        var n = 0
        M3uParser.parse(input.source().buffer()) { e ->
            n++
            out += Channel(
                key = keys.keyFor(null, e.tvgId, e.name, e.groupTitle),
                name = e.name, url = e.url, logo = e.tvgLogo, group = e.groupTitle ?: "Other",
                number = e.tvgChno ?: n, epgId = e.tvgId ?: e.tvgName, userAgent = e.userAgent ?: s.userAgent.ifBlank { null }, referrer = e.referrer,
            )
        }
        return out
    }

    private fun xtream(s: Source): List<Channel> {
        val c = creds(s)
        val cats = get(XtreamUrls.api(c, "get_live_categories")).use { r ->
            check(r.isSuccessful) { "Server answered HTTP ${r.code}" }
            XtreamJson.categories(r.body.source()).associate { it.id to it.name }
        }
        val out = ArrayList<Channel>()
        get(XtreamUrls.api(c, "get_live_streams")).use { r ->
            check(r.isSuccessful) { "Server answered HTTP ${r.code}" }
            var n = 0
            val keys = app.tiviate.core.match.StableKeyAssigner()
            XtreamJson.liveStreams(r.body.source()) { st ->
                n++
                out += Channel(
                    key = keys.keyFor(st.streamId, st.epgChannelId, st.name, cats[st.categoryId]), name = st.name, url = XtreamUrls.live(c, st.streamId, "ts"), logo = st.icon,
                    group = cats[st.categoryId] ?: "Other", number = st.num ?: n, epgId = st.epgChannelId, userAgent = null, referrer = null,
                )
            }
        }
        return out
    }

    fun guideUrl(s: Source): String? = when {
        s.epgUrl.isNotBlank() -> s.epgUrl
        s.kind == "xtream" -> XtreamUrls.xmltv(creds(s))
        else -> null
    }

    /** Programmes from 2 hours ago to 2 days ahead for the given guide ids (matched without case). */
    fun guide(url: String, wanted: Set<String>): Map<String, List<Programme>> {
        val ids = wanted.map { it.lowercase() }.toHashSet()
        val out = HashMap<String, MutableList<Programme>>()
        val now = System.currentTimeMillis()
        get(url).use { r ->
            check(r.isSuccessful) { "Guide answered HTTP ${r.code}" }
            val parser = XmltvParser({ org.kxml2.io.KXmlParser() }, now - 2 * 3_600_000L, now + 48 * 3_600_000L)
            parser.parse(Decompress.wrap(r.body.byteStream()), object : XmltvHandler {
                override fun onChannel(c: XmltvChannel) {}
                override fun wantsChannel(channelId: String) = channelId.lowercase() in ids
                override fun onProgramme(p: XmltvProgramme) {
                    out.getOrPut(p.channelId.lowercase()) { ArrayList() } += Programme(p.startMs, p.stopMs, p.title, p.description)
                }
            })
        }
        return out.mapValues { (_, v) -> v.sortedBy { it.start } }
    }
}
