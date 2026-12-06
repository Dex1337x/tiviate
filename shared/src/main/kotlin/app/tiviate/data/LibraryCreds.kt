package app.tiviate.data

import app.tiviate.core.xtream.XtreamCredentials
import app.tiviate.core.xtream.XtreamUrls
import app.tiviate.core.xtream.xtreamCredentialsFromM3uUrl
import app.tiviate.data.db.PlaylistEntity
import app.tiviate.data.db.PlaylistType

/** The Xtream login a playlist's films and series come from (an M3U link of an Xtream server counts too). */
fun libraryCreds(p: PlaylistEntity): XtreamCredentials? = when (p.type) {
    PlaylistType.XTREAM -> XtreamCredentials(
        XtreamUrls.normalizeServer(requireNotNull(p.xtreamServer)), requireNotNull(p.xtreamUser), requireNotNull(p.xtreamPass),
    )
    PlaylistType.M3U_URL -> p.url?.let(::xtreamCredentialsFromM3uUrl)
    PlaylistType.M3U_FILE, PlaylistType.STALKER -> null
}
