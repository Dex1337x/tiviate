package app.tiviate.ui

import android.content.Context

/** Android: the language files come from the app's assets. */
fun I18n.use(context: Context, tag: String?) {
    val app = context.applicationContext
    reader = { path -> runCatching { app.assets.open(path).bufferedReader().use { it.readText() } }.getOrNull() }
    use(tag)
}
