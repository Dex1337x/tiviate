package app.vivate.desktop

import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import java.io.File

/** A playlist source, as on Android: Xtream Codes, an M3U link or an M3U file. */
data class Source(
    val id: String,
    val name: String,
    val kind: String, // "xtream", "m3u", "file"
    val url: String = "",
    val user: String = "",
    val pass: String = "",
    val epgUrl: String = "",
    val userAgent: String = "",
)

/** Vivate: where a film or episode was stopped (Continue watching); [key] as in My Library, episodes "<key>:e<n>". */
data class VodProgress(val key: String, val title: String, val poster: String?, val url: String, val positionMs: Long, val durationMs: Long, val updatedAt: Long)

/** Everything the app keeps between runs (the PC's own settings; the Android names where they match). */
data class Config(
    val sources: List<Source> = emptyList(),
    val activeId: String? = null,
    val favorites: List<String> = emptyList(), // "<sourceId>|<channel key>"
    val recent: List<String> = emptyList(),
    val lastChannel: String? = null,
    val lastGroup: String? = null,
    val volume: Int = 100,
    // Appearance
    val accent: Long = 0xFF2F80FF,
    val logoStyle: String = "ROUNDED", // ROUNDED, SQUARE, CIRCLE
    val bigLogos: Boolean = false,
    val logoFolder: String? = null,
    val guideLogosFirst: Boolean = false,
    val clock24: Boolean = true,
    val showNumbers: Boolean = true,
    val numberEachGroup: Boolean = false,
    val hiddenGroups: List<String> = emptyList(), // "<sourceId>|<group>"
    // Playback
    val bufferMs: Int = 1500,
    val hardwareDecoding: Boolean = true,
    val playLastOnStart: Boolean = true,
    val startFullscreen: Boolean = false,
    val deinterlace: Boolean = true,
    val zapBannerSec: Int = 4,
    // Guide
    val guideHours: Int = 3,
    val loadGuide: Boolean = true,
    val loadMovies: Boolean = true,
    // Vivate: My Library, watched and hidden films and series ("<sourceId>|m<id>" / "<sourceId>|s<id>")
    val library: List<String> = emptyList(),
    val watched: List<String> = emptyList(),
    val hiddenVod: List<String> = emptyList(),
    // Remote and controller, as on Android: SideKeys / UpDownMode names
    val sideKeys: String = "LIST_GUIDE",
    val upDown: String = "ZAP",
    val guideBackToChannel: Boolean = false,
    val controller: Boolean = true,
    val progress: List<VodProgress> = emptyList(),
    // VPN (WireGuard through the system's WireGuard tools)
    val vpnProfiles: List<VpnProfile> = emptyList(),
    val vpnActive: String? = null,
    val vpnAuto: Boolean = false,
    val piaUser: String = "",
    val piaPass: String = "",
    val piaRegion: String = "auto",
    // Parental control: a PIN (SHA-256 with a salt) and locked groups "<sourceId>|<group>"
    val pinHash: String? = null,
    val pinSalt: String = "",
    val lockedGroups: List<String> = emptyList(),
    /** Programme reminders "<sourceId>|<channel key>|<start ms>|<title>". */
    val reminders: List<String> = emptyList(),
    /** Stremio-style addon links (manifest.json). */
    val addons: List<String> = emptyList(),
    val theme: String = "NAVY",
    val fontScale: Float = 1f,
    val showClock: Boolean = true,
    val sports: Boolean = false,
    val p2p: Boolean = true,
    /** Use only the guide links set on a playlist, not also the provider's own guide. */
    val onlyMyGuides: Boolean = false,
    /** Owner (14 Dec 2026): guide links for every playlist (one good guide covers most providers). */
    val guides: List<String> = emptyList(),
    // More of Android's settings
    val guideEveryHours: Int = 12,
    val sortChannels: String = "PLAYLIST", // PLAYLIST, NAME, NUMBER
    val tidyNames: Boolean = false,
    val swapUpDown: Boolean = false,
    val audioLanguage: String = "",
    val subtitlesOn: Boolean = false,
    val subtitleLanguage: String = "",
    val showDescriptions: Boolean = true,
    val sportsLeagues: List<String> = emptyList(),
)

/** The settings file: %APPDATA%\Vivate on Windows, ~/.config/vivate on Linux. */
object Store {
    private val moshi = Moshi.Builder().add(KotlinJsonAdapterFactory()).build()
    private val adapter = moshi.adapter(Config::class.java).indent("  ")

    val dir: File by lazy {
        val win = System.getenv("APPDATA")
        val base = if (win != null) File(win, "Vivate") else File(System.getProperty("user.home"), ".config/vivate")
        base.apply { mkdirs() }
    }
    private val file get() = File(dir, "config.json")

    fun load(): Config = runCatching { adapter.fromJson(file.readText()) }.getOrNull() ?: Config()

    fun save(c: Config) {
        runCatching {
            val tmp = File(dir, "config.json.tmp")
            tmp.writeText(adapter.toJson(c))
            if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
        }
    }
}
