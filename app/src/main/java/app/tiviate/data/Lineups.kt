package app.tiviate.data

import android.content.Context
import app.tiviate.core.match.NameNormalizer
import app.tiviate.data.db.ChannelEntity
import app.tiviate.data.db.CustomGroupEntity
import app.tiviate.data.db.CustomGroupMemberEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * Tiviate Mod: channel line-ups. A real TV service's channel order (Polsat Box, Polish antenna TV…) laid over the
 * viewer's own playlist: each line-up chosen in Settings becomes a group of the playlist's matching channels in that
 * order, optionally with that service's channel numbers. Built in for Poland for now; others can be pasted from the
 * phone (number and name, one per line).
 */
object Lineups {
    data class Entry(val number: Int, val names: List<String>)

    /** Bumped when a pasted line-up is saved or deleted (the groups are laid again). */
    val changes = kotlinx.coroutines.flow.MutableStateFlow(0)

    /** Bumped each time the groups were laid (screens showing a line-up look again). */
    val applied = kotlinx.coroutines.flow.MutableStateFlow(0)

    data class Lineup(
        val id: String, val name: String, val country: String, val flag: String,
        /** The badge in Settings: two letters on a colour (not the provider's own logo). */
        val badge: String, val colour: Long,
        val entries: List<Entry>, val custom: Boolean = false,
        /** Every channel of [country] in the playlist's order, no numbers of its own. */
        val wholeCountry: Boolean = false,
    )

    /** "number name" (or "number|name", "number. name", "number - name") lines; "/" separates other names for it. */
    fun parse(text: String): List<Entry> {
        val out = ArrayList<Entry>()
        var auto = 1
        for (raw in text.lines()) {
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            val m = Regex("""^(\d{1,4})\s*[|.:\-)]?\s*(.+)$""").find(line)
            val number = m?.groupValues?.get(1)?.toIntOrNull() ?: auto
            val name = (m?.groupValues?.get(2) ?: line).trim()
            if (name.isEmpty()) continue
            out += Entry(number, name.split('/').map { it.trim() }.filter { it.isNotEmpty() })
            auto = number + 1
        }
        return out
    }

    // Polsat Box (satellite and IPTV), positions 1-50 as from 1 February 2024 (gsmonline.pl), and Polsat's own.
    private val POLSAT_BOX = """
        1 Polsat
        2 Polsat News
        3 TVP1 / TVP 1
        4 TVP2 / TVP 2
        5 Wydarzenia 24
        6 Polsat News Polityka
        7 TVN 7 / TVN7
        8 TVN
        9 Polsat Play
        10 Polsat Cafe
        11 Polsat Sport / Polsat Sport 1
        12 Polsat Sport Extra / Polsat Sport 2
        13 Polsat Sport News
        14 Eurosport 1 / Eurosport
        15 Eurosport 2
        16 Polsat Games
        17 Polsat Sport Fight
        18 TVP Sport
        19 Polsat News 2
        20 TVN24 / TVN 24
        23 TVP Info
        25 TVN24 Biznes i Swiat / TVN24 BiS
        26 Polsat Film
        27 TV4 / TV 4
        28 TV6 / TV 6
        29 Polsat 2
        30 TV Puls / Puls
        31 Paramount Network
        32 CI Polsat
        33 Zoom TV / Zoom
        34 Kino TV
        35 AXN
        36 AXN White
        37 AXN Black
        38 FX Comedy
        39 Comedy Central
        40 Polsat Comedy Central Extra / Polsat Comedy Extra
        41 Polsat Seriale
        42 Super Polsat
        43 Kino Polska
        44 Warner TV
        45 TV Okazje
        46 ID / Investigation Discovery
        47 FX
        48 TVP Seriale
        49 Epic Drama
        50 SciFi / Sci Fi
        229 Polsat Film 2
        239 Polsat X
        248 Polsat Reality
    """.trimIndent()

    private fun lead(vararg names: String) = names.mapIndexed { i, x -> Entry(i + 1, x.split('/').map { it.trim() }) }

    /** Older ids (the first line-ups) → the country sections that replaced them. */
    fun canonical(id: String): String = when (id) { "pl-polsatbox", "pl-dtt", "pl-all" -> "pl"; else -> id }

    /**
     * One section per country: every channel of that country in the playlist, numbered from 1. The first ones in a
     * well-known service's order (Polsat Box, Saorview, Freeview), the rest after them grouped by kind (news, sport,
     * films, series, kids, documentaries, lifestyle, music), in the playlist's order within each kind.
     */
    val builtIn: List<Lineup> = listOf(
        Lineup("pl", "Polska (Polsat Box)", "pl", "🇵🇱", "PL", 0xFFD9363E, parse(POLSAT_BOX), wholeCountry = true),
        Lineup(
            "ie", "Ireland (Saorview)", "ie", "🇮🇪", "IE", 0xFF1FA35B,
            lead("RTE One / RTE 1 / RTÉ One", "RTE2 / RTE 2 / RTÉ2", "Virgin Media One / Virgin Media 1", "TG4",
                "Virgin Media Two / Virgin Media 2", "Virgin Media Three / Virgin Media 3", "RTE News / RTÉ News",
                "RTEjr / RTÉjr / RTE Jr", "Oireachtas TV", "RTE One +1 / RTÉ One +1", "Virgin Media One +1"),
            wholeCountry = true,
        ),
        Lineup(
            "uk", "UK (Freeview)", "uk", "🇬🇧", "UK", 0xFF3B5BDB,
            lead("BBC One / BBC 1", "BBC Two / BBC 2", "ITV1 / ITV / ITV 1", "Channel 4", "Channel 5 / 5", "ITV2 / ITV 2",
                "BBC Three / BBC 3", "BBC Four / BBC 4", "ITV3 / ITV 3", "ITV4 / ITV 4", "E4", "More4", "Film4", "Dave",
                "Yesterday", "Drama", "5USA", "Quest", "Really", "Pick", "Challenge", "ITVBe / ITV Be", "5Star",
                "CBBC", "CBeebies", "BBC News", "Sky News", "BBC Parliament"),
            wholeCountry = true,
        ),
        Lineup(
            "au", "Australia (Freeview)", "au", "🇦🇺", "AU", 0xFFE8A317,
            lead("ABC / ABC TV", "SBS", "Seven / 7 / Channel 7", "Nine / 9 / Channel 9", "10 / Ten / Channel 10", "ABC News",
                "SBS Viceland", "7two", "7mate", "9Gem", "9Go! / 9Go", "10 Bold / 10Bold", "10 Peach / 10Peach",
                "ABC Kids / ABC Family", "NITV"),
            wholeCountry = true,
        ),
        Lineup(
            "nz", "New Zealand (Freeview)", "nz", "🇳🇿", "NZ", 0xFF2B2B2B,
            lead("TVNZ 1 / TVNZ1", "TVNZ 2 / TVNZ2", "Three / TV3", "Whakaata Maori / Maori Television", "Te Reo",
                "eden", "Bravo", "Rush", "DUKE", "Prime", "Sky Open"),
            wholeCountry = true,
        ),
    )

    /** The kind a channel is, for laying a country's other channels out (lower comes first). */
    private val KINDS = listOf(
        "news" to Regex("(?i)news|info|wiadomo|wydarzenia|biznes|republika|cnn|euronews|parliament"),
        "sport" to Regex("(?i)sport|eurosport|espn|golf|fight|arena|racing|cricket|\\bf1\\b"),
        "film" to Regex("(?i)film|kino|movie|cinema|hbo|filmbox"),
        "series" to Regex("(?i)serial|series|drama|comedy|axn|\\bfx\\b|warner|paramount|sci ?fi"),
        "kids" to Regex("(?i)kids|junior|\\bjr\\b|dzieci|cartoon|disney|nick|mini ?mini|jim ?jam|baby|teletoon|cbbc|cbeebies|boomerang"),
        "docs" to Regex("(?i)discovery|history|historia|geographic|nat ?geo|dokument|planete|animal|explore|nature|science|nauka"),
        "life" to Regex("(?i)food|travel|home|style|kuchnia|hgtv|tlc|lifestyle|fashion|zoom"),
        "music" to Regex("(?i)music|muzyka|mtv|vh1|eska|polo|4fun|kiss|vox|stars|disco"),
        "faith" to Regex("(?i)trwam|religi|god tv|ewtn"),
    )

    private fun kindOf(c: ChannelEntity): Int {
        val text = c.name + " " + (c.groupName ?: "")
        val i = KINDS.indexOfFirst { it.second.containsMatchIn(text) }
        return if (i < 0) -1 else i // general channels first
    }

    private fun prefs(context: Context) = context.getSharedPreferences("tiviate_mod_lineups", Context.MODE_PRIVATE)

    /** The line-ups pasted from the phone. */
    fun customs(context: Context): List<Lineup> {
        val arr = runCatching { JSONArray(prefs(context).getString("custom", "[]")) }.getOrDefault(JSONArray())
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val country = o.optString("country").lowercase().take(2)
            Lineup(
                o.getString("id"), o.optString("name", "My line-up"), country, flagOf(country),
                o.optString("name", "M").take(2).uppercase(), 0xFF2BC2A8, parse(o.optString("text")), custom = true,
            )
        }
    }

    fun saveCustom(context: Context, id: String?, name: String, country: String, text: String): String {
        val arr = runCatching { JSONArray(prefs(context).getString("custom", "[]")) }.getOrDefault(JSONArray())
        val out = JSONArray()
        val newId = id?.takeIf { it.isNotBlank() } ?: "custom-${System.currentTimeMillis()}"
        for (i in 0 until arr.length()) arr.optJSONObject(i)?.takeIf { it.optString("id") != newId }?.let { out.put(it) }
        out.put(JSONObject().put("id", newId).put("name", name.ifBlank { "My line-up" }).put("country", country).put("text", text))
        prefs(context).edit().putString("custom", out.toString()).apply()
        changes.value++
        return newId
    }

    fun deleteCustom(context: Context, id: String) {
        val arr = runCatching { JSONArray(prefs(context).getString("custom", "[]")) }.getOrDefault(JSONArray())
        val out = JSONArray()
        for (i in 0 until arr.length()) arr.optJSONObject(i)?.takeIf { it.optString("id") != id }?.let { out.put(it) }
        prefs(context).edit().putString("custom", out.toString()).apply()
        changes.value++
    }

    fun all(context: Context): List<Lineup> = builtIn + customs(context)

    fun flagOf(country: String): String {
        val c = country.uppercase().let { if (it == "UK") "GB" else it }
        if (c.length != 2 || !c.all { it in 'A'..'Z' }) return "📺"
        return String(Character.toChars(0x1F1E6 + (c[0] - 'A'))) + String(Character.toChars(0x1F1E6 + (c[1] - 'A')))
    }

    /** The group a line-up became in [playlistId] (id and name), when it's turned on. */
    fun groupOf(context: Context, playlistId: Long, lineupId: String): Pair<Long, String>? {
        val p = prefs(context)
        val id = p.getLong("g_${playlistId}_$lineupId", -1L).takeIf { it > 0 } ?: return null
        return id to (p.getString("gn_${playlistId}_$lineupId", null) ?: return null)
    }

    /** Vivate: whether custom group [groupId] is a line-up's section (its channels are numbered 1, 2, 3… in it). */
    fun isSection(context: Context, groupId: Long): Boolean =
        prefs(context).all.any { (k, v) -> k.startsWith("g_") && v == groupId }

    /** The line-up's channel numbers in [playlistId]: number → channel key. */
    fun numbersOf(context: Context, playlistId: Long, lineupId: String): Map<Int, String> {
        val o = runCatching { JSONObject(prefs(context).getString("m_${playlistId}_$lineupId", "{}")) }.getOrDefault(JSONObject())
        return o.keys().asSequence().mapNotNull { k -> k.toIntOrNull()?.let { it to o.getString(k) } }.toMap()
    }

    private fun key(name: String) = NameNormalizer.guideKey(name)

    private fun countryOf(c: ChannelEntity): String? {
        fun norm(x: String?) = when (x) { "gb" -> "uk"; "pol" -> "pl"; "irl" -> "ie"; "aus" -> "au"; else -> x }
        return norm(NameNormalizer.country(c.name)) ?: norm(c.groupName?.let { NameNormalizer.country(it) })
            ?: c.groupName?.lowercase()?.let { g ->
                when {
                    g.contains("poland") || g.contains("polska") || g.contains("polish") -> "pl"
                    g.contains("ireland") || g.contains("irish") || g.contains("eire") -> "ie"
                    g.contains("united kingdom") || g.contains("british") || g.contains("england") || Regex("\\buk\\b").containsMatchIn(g) -> "uk"
                    g.contains("australia") -> "au"
                    g.contains("new zealand") || Regex("\\bnz\\b").containsMatchIn(g) -> "nz"
                    else -> null
                }
            }
    }

    /** Lays the chosen line-ups over the active playlist (again after a sync or a change in Settings). */
    suspend fun apply(graph: app.tiviate.AppGraph) = withContext(Dispatchers.IO) {
        val context = graph.appContext
        val s = graph.settings.settings.first()
        val pid = s.activePlaylistId ?: return@withContext
        val p = prefs(context)
        val edit = p.edit()
        val org = graph.db.organise()
        val chDao = graph.db.channels()
        val existing = org.customGroups(pid).first().associateBy { it.id }
        val wanted = if (s.lineupsOn) s.lineups.map { canonical(it) }.distinct().mapNotNull { id -> all(context).firstOrNull { it.id == id } } else emptyList()

        // Line-ups turned off: their groups go.
        for (l in all(context) + builtIn) {
            if (wanted.any { it.id == l.id }) continue
            val gid = p.getLong("g_${pid}_${l.id}", -1L)
            if (gid > 0) {
                if (gid in existing) { org.clearMembers(gid); org.deleteCustomGroup(gid) }
                edit.remove("g_${pid}_${l.id}").remove("gn_${pid}_${l.id}").remove("m_${pid}_${l.id}")
            }
        }

        // Channel numbers set before: back to the playlist's own.
        val numbered = runCatching { JSONObject(p.getString("n_$pid", "{}")) }.getOrDefault(JSONObject())
        val channels = chDao.allInPlaylist(pid).filter { !it.hidden }
        val byId = channels.associateBy { it.id }
        val newNumbered = JSONObject()

        val index = HashMap<String, MutableList<ChannelEntity>>()
        for (c in channels) index.getOrPut(key(c.name)) { ArrayList() } += c
        val countries = channels.associate { it.id to countryOf(it) }

        val numbersFrom: Lineup? = if (s.lineupNumbers) wanted.firstOrNull() else null
        val setNumbers = HashMap<Long, Int>()
        wanted.forEachIndexed { pos, l ->
            val used = HashSet<Long>()
            val list = ArrayList<Pair<Int, ChannelEntity>>()
            run {
                for (e in l.entries) {
                    val candidates = e.names.flatMap { index[key(it)].orEmpty() }.filter { it.id !in used }
                    // This country's copy first, then an HD one, then the playlist's order.
                    val pick = candidates.sortedWith(
                        compareBy<ChannelEntity>(
                            { if (l.country.isNotEmpty() && countries[it.id] != l.country) 1 else 0 },
                            { if (Regex("(?i)\\b(f?hd|4k|uhd)\\b").containsMatchIn(it.name)) 0 else 1 },
                            { it.sortIndex },
                        ),
                    ).firstOrNull() ?: continue
                    used += pick.id
                    list += e.number to pick
                }
            }
            if (l.wholeCountry || s.lineupRest) {
                // The country's other channels, by kind, in the playlist's order within each.
                for (c in channels.filter { it.id !in used && countries[it.id] == l.country }.sortedWith(compareBy({ kindOf(it) }, { it.sortIndex }))) {
                    used += c.id
                    list += 0 to c
                }
            }
            // A country section is numbered 1, 2, 3… to its last channel.
            if (l.wholeCountry) for (i in list.indices) list[i] = (i + 1) to list[i].second
            val name = "${l.flag} ${l.name}"
            val known = p.getLong("g_${pid}_${l.id}", -1L).takeIf { it in existing }
            val gid: Long = if (known == null) {
                org.insertCustomGroup(CustomGroupEntity(playlistId = pid, name = name, position = -100 + pos))
            } else {
                org.clearMembers(known)
                existing[known]?.let { if (it.name != name || it.position != -100 + pos) org.updateCustomGroup(it.copy(name = name, position = -100 + pos)) }
                known
            }
            org.addMembers(list.mapIndexed { i, (_, c) -> CustomGroupMemberEntity(gid, c.stableKey, i) })
            val map = JSONObject()
            for ((n, c) in list) if (n > 0 && !map.has(n.toString())) map.put(n.toString(), c.stableKey)
            edit.putLong("g_${pid}_${l.id}", gid).putString("gn_${pid}_${l.id}", name).putString("m_${pid}_${l.id}", map.toString())
            if (l == numbersFrom) for ((n, c) in list) if (n > 0 && c.id !in setNumbers) setNumbers[c.id] = n
        }

        // Numbers: give back the old ones no longer wanted, then set the line-up's (remembering what was there).
        for (k in numbered.keys()) {
            val id = k.toLongOrNull() ?: continue
            if (id in setNumbers) { newNumbered.put(k, numbered.getJSONArray(k)); continue }
            val was = numbered.getJSONArray(k)
            if (id in byId) chDao.restoreNumber(id, was.getInt(0), was.optInt(1, -1).takeIf { it >= 0 })
        }
        for ((id, n) in setNumbers) {
            val c = byId[id] ?: continue
            if (!newNumbered.has(id.toString())) newNumbered.put(id.toString(), JSONArray().put(c.number).put(c.ownNumber ?: -1))
            if (c.number != n) chDao.setOwnNumber(id, n)
        }
        edit.putString("n_$pid", newNumbered.toString()).apply()
        applied.value++
    }
}
