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

/** Everything the app keeps between runs. */
data class Config(
    val sources: List<Source> = emptyList(),
    val activeId: String? = null,
    val favorites: List<String> = emptyList(), // "<sourceId>|<channel key>"
    val lastChannel: String? = null,
    val lastGroup: String? = null,
    val volume: Int = 100,
    val accent: Long = 0xFF2F80FF,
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
