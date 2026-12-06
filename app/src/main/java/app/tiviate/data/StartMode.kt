package app.tiviate.data

import android.content.Context

/**
 * Vivate: where the app opens. "live" (the TV guide or player, as before), "library" (Movies & Series) or "last"
 * (the section used last, and the addon title that was open). [addonsOnly]: set up without IPTV, Movies & Series is home.
 */
object StartMode {
    private const val PREFS = "vivate_start"
    private fun p(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun mode(c: Context): String = p(c).getString("mode", "live") ?: "live"
    fun setMode(c: Context, m: String) = p(c).edit().putString("mode", m).apply()
    fun addonsOnly(c: Context) = p(c).getBoolean("addons_only", false)
    fun setAddonsOnly(c: Context, on: Boolean) = p(c).edit().putBoolean("addons_only", on).apply()

    fun lastSection(c: Context): String = p(c).getString("last_section", "live") ?: "live"
    fun noteSection(c: Context, s: String) { if (lastSection(c) != s) p(c).edit().putString("last_section", s).apply() }

    data class Title(val type: String, val id: String, val name: String, val poster: String?)
    fun lastTitle(c: Context): Title? = p(c).getString("last_title", null)?.split('\u001F')?.takeIf { it.size == 4 }
        ?.let { Title(it[0], it[1], it[2], it[3].ifEmpty { null }) }
    fun noteTitle(c: Context, t: Title?) = p(c).edit().putString("last_title", t?.let { listOf(it.type, it.id, it.name, it.poster.orEmpty()).joinToString("\u001F") }).apply()

    /** Opens home as chosen: returns the screens to push on top of the usual start. */
    fun screensAtStart(c: Context, hasPlaylist: Boolean): List<app.tiviate.ui.Screen> {
        val library = !hasPlaylist || mode(c) == "library" || (mode(c) == "last" && lastSection(c) == "library")
        if (!library) return emptyList()
        val title = if (mode(c) == "last") lastTitle(c) else null
        return listOfNotNull(app.tiviate.ui.Screen.Library, title?.let { app.tiviate.ui.Screen.AddonDetails(it.type, it.id, it.name, it.poster) })
    }
}
