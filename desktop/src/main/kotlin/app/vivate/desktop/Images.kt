package app.vivate.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.jetbrains.skia.Image
import org.jetbrains.skia.Surface
import java.io.File
import java.util.Collections

/**
 * Logos and posters: downloaded (or read from the logos folder) once, shrunk to the size they're shown at, and kept
 * in memory. Big source pictures are what made scrolling stutter, so nothing larger than [MAX] pixels is kept.
 */
object Images {
    private const val MAX = 200
    private val cache = Collections.synchronizedMap(object : LinkedHashMap<String, ImageBitmap?>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ImageBitmap?>?) = size > 1500
    })
    private val gate = Semaphore(8)

    fun cached(url: String): ImageBitmap? = cache[url]

    suspend fun load(url: String, max: Int = MAX): ImageBitmap? {
        val key = "$max|$url"
        if (cache.containsKey(key)) return cache[key]
        val img = gate.withPermit {
            withContext(Dispatchers.IO) {
                runCatching {
                    val bytes = if (url.startsWith("http")) {
                        Loader.http.newCall(Request.Builder().url(url).header("User-Agent", Loader.UA).build()).execute().use { r ->
                            if (!r.isSuccessful) null else r.body.bytes()
                        }
                    } else File(url).takeIf { it.isFile }?.readBytes()
                    bytes?.let { shrink(Image.makeFromEncoded(it), max).toComposeImageBitmap() }
                }.getOrNull()
            }
        }
        cache[key] = img
        return img
    }

    private fun shrink(src: Image, max: Int): Image {
        val scale = minOf(1f, max.toFloat() / maxOf(src.width, src.height))
        if (scale >= 1f) return src
        val w = (src.width * scale).toInt().coerceAtLeast(1)
        val h = (src.height * scale).toInt().coerceAtLeast(1)
        val surface = Surface.makeRasterN32Premul(w, h)
        surface.canvas.drawImageRect(src, org.jetbrains.skia.Rect.makeWH(w.toFloat(), h.toFloat()))
        return surface.makeImageSnapshot()
    }
}

/** "Logos folder" (picons), as on Android: pictures named like a channel ("BBC One.png") replace its logo. */
object LogoFolder {
    private val IMAGES = setOf("png", "jpg", "jpeg", "webp", "gif")
    @Volatile var byName: Map<String, String> = emptyMap()
        private set

    /** "BBC One HD" and "bbc-one-hd.png" meet at "bbconehd". */
    fun key(name: String): String = name.lowercase().filter { it.isLetterOrDigit() }

    fun index(folder: String?) {
        byName = if (folder == null) emptyMap() else runCatching {
            File(folder).walkTopDown().maxDepth(3).filter { it.isFile && it.extension.lowercase() in IMAGES }
                .associate { key(it.nameWithoutExtension) to it.absolutePath }
        }.getOrDefault(emptyMap())
    }

    fun find(c: Channel): String? {
        val m = byName
        if (m.isEmpty()) return null
        return sequenceOf(c.name, c.tvgName, c.epgId).filterNotNull().map(::key).filter { it.isNotEmpty() }.firstNotNullOfOrNull { m[it] }
    }
}

@Composable
fun rememberImage(url: String?, max: Int = 200): ImageBitmap? {
    var img by remember(url) { mutableStateOf(url?.let { Images.cached("$max|$it") }) }
    LaunchedEffect(url) { if (!url.isNullOrBlank() && img == null) img = Images.load(url, max) }
    return img
}
