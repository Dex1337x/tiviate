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
import java.util.Collections

/** Channel logos, downloaded once per run and kept in memory (most recent 600). */
object Images {
    private val cache = Collections.synchronizedMap(object : LinkedHashMap<String, ImageBitmap?>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ImageBitmap?>?) = size > 600
    })
    private val gate = Semaphore(6)

    suspend fun load(url: String): ImageBitmap? {
        if (cache.containsKey(url)) return cache[url]
        val img = gate.withPermit {
            withContext(Dispatchers.IO) {
                runCatching {
                    Loader.http.newCall(Request.Builder().url(url).header("User-Agent", Loader.UA).build()).execute().use { r ->
                        if (!r.isSuccessful) null else Image.makeFromEncoded(r.body.bytes()).toComposeImageBitmap()
                    }
                }.getOrNull()
            }
        }
        cache[url] = img
        return img
    }
}

@Composable
fun rememberLogo(url: String?): ImageBitmap? {
    var img by remember(url) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(url) { if (!url.isNullOrBlank() && url.startsWith("http")) img = Images.load(url) }
    return img
}
