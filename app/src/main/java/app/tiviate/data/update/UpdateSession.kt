package app.tiviate.data.update

/** In-memory session guard; a fresh app process makes PiP available again. */
object UpdateSession {
    @Volatile var updateDetected: Boolean = false
}
