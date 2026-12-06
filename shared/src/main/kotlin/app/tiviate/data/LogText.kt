package app.tiviate.data

/** Log text with links cut down to their server and logins taken out (shared by the event log and Logs). */
object LogText {
    private val USER_INFO = Regex("""(://)[^/\s@"'<>]+@""")
    private val LINK = Regex("""\b([a-z][a-z0-9+.-]*://[^/\s"'<>?#]+)[^\s"'<>]*""", RegexOption.IGNORE_CASE)
    private val SECRET = Regex("""(?i)\b(user(?:name)?|pass(?:word)?|mac|token|key)=([^&\s"'<>]+)""")

    fun clean(text: String): String = text
        .replace(USER_INFO, "$1")
        .replace(LINK, "$1/…")
        .replace(SECRET, "$1=•••")
}
