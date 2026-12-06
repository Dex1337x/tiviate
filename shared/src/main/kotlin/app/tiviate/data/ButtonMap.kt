package app.tiviate.data

/** Remote buttons' own actions as the settings keep them: "keyCode=action" strings. */
object ButtonMap {
    fun encode(map: Map<Int, String>): Set<String> = map.map { (code, action) -> "$code=$action" }.toSet()

    fun decode(entries: Set<String>): Map<Int, String> = entries.mapNotNull { e ->
        val code = e.substringBefore('=').toIntOrNull() ?: return@mapNotNull null
        val action = e.substringAfter('=', "").takeIf { it.isNotEmpty() } ?: return@mapNotNull null
        code to action
    }.toMap()
}
