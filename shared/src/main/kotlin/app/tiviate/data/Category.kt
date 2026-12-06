package app.tiviate.data

/** What the user is browsing/zapping through. Channels without a group appear only under [All]. */
sealed interface Category {
    data object All : Category
    data object Favorites : Category
    /** The favourites of every enabled playlist, playlist by playlist (Reddit: a Mi Box user's idea). */
    data object AllFavorites : Category
    /** Every channel with an archive (an imd-tv idea, 0.7.4). */
    data object CatchUp : Category
    data object Recent : Category
    data class Group(val name: String) : Category
    /** A group the viewer made. */
    data class Custom(val id: Long, val name: String) : Category

    companion object {
        private const val TAG = "tiviate:"

        /** How the last opened category is saved (provider groups by name, as before). */
        fun remember(c: Category): String? = when (c) {
            All -> null
            Favorites -> "${TAG}favorites"
            AllFavorites -> "${TAG}allfavorites"
            CatchUp -> "${TAG}catchup"
            Recent -> "${TAG}recent"
            is Group -> c.name
            is Custom -> "${TAG}custom:${c.id}:${c.name}"
        }

        fun restore(saved: String?): Category = when {
            saved == null -> All
            saved == "${TAG}favorites" -> Favorites
            saved == "${TAG}allfavorites" -> AllFavorites
            saved == "${TAG}catchup" -> CatchUp
            saved == "${TAG}recent" -> Recent
            saved.startsWith("${TAG}custom:") -> saved.removePrefix("${TAG}custom:").let { rest ->
                rest.substringBefore(':').toLongOrNull()?.let { Custom(it, rest.substringAfter(':')) } ?: All
            }
            else -> Group(saved)
        }
    }
}
