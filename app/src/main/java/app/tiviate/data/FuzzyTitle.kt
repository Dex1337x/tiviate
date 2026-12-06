package app.tiviate.data

import java.text.Normalizer
import java.util.Locale

/**
 * Vivate: forgiving title search for films and series. Accents don't matter ("wrod" finds "Wśród"), provider
 * prefixes such as "PL:" or "EN -" are ignored, and each word may have a typo or two ("wsrod nocnej cisz" still finds
 * "Wśród nocnej ciszy"). Results come back best match first.
 */
object FuzzyTitle {
    private val marks = setOf(
        Character.NON_SPACING_MARK.toInt(),
        Character.COMBINING_SPACING_MARK.toInt(),
        Character.ENCLOSING_MARK.toInt(),
    )
    private val prefix = Regex("""^\s*[\[(|]?\s*[a-z]{2,3}\s*[\])|:\-–]+\s*""")

    /** Lowercase, no accents (ł counts as l), provider prefix removed, only letters, digits and single spaces. */
    fun fold(value: String): String {
        val plain = Normalizer.normalize(value.lowercase(Locale.ROOT).replace('ł', 'l'), Normalizer.Form.NFD)
            .filterNot { Character.getType(it) in marks }
        return plain.replace(prefix, "").replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()
    }

    /** A query prepared once for scoring many titles. */
    class Query(text: String) {
        val folded = fold(text)
        val words = folded.split(' ').filter { it.isNotEmpty() }
    }

    /** 0 = no match; higher is better. */
    fun score(q: Query, title: String): Int {
        if (q.words.isEmpty()) return 0
        val t = fold(title)
        if (t.isEmpty()) return 0
        if (t == q.folded) return 1000
        if (t.startsWith(q.folded)) return 900
        if (t.contains(q.folded)) return 800
        val titleWords = t.split(' ').filter { it.isNotEmpty() }
        var total = 0
        var matched = 0
        for ((i, w) in q.words.withIndex()) {
            val last = i == q.words.lastIndex
            var best = 0
            for (tw in titleWords) {
                val s = wordScore(w, tw, last)
                if (s > best) best = s
            }
            if (best > 0) matched++
            total += best
        }
        // Every word should match; one stray word is allowed in longer queries.
        val needed = if (q.words.size >= 3) q.words.size - 1 else q.words.size
        if (matched < needed) return 0
        return (total * 600) / (q.words.size * 100)
    }

    /** 100 = same word; less for a prefix or a typo; 0 = different word. */
    private fun wordScore(w: String, tw: String, last: Boolean): Int {
        if (w == tw) return 100
        if (tw.startsWith(w) && (last || w.length >= 3)) return 85
        if (w.length < 3) return 0
        val allowed = if (w.length <= 4) 1 else 2
        // Compare against the start of the title word too, so a half-typed last word with a typo still counts.
        val d = minOf(distance(w, tw), if (last && tw.length > w.length) distance(w, tw.take(w.length)) else Int.MAX_VALUE)
        return if (d <= allowed) 70 - d * 15 else 0
    }

    /** Damerau-Levenshtein (optimal string alignment) distance: swapped letters count as one typo. */
    private fun distance(a: String, b: String): Int {
        if (kotlin.math.abs(a.length - b.length) > 2) return 99
        val d = Array(a.length + 1) { IntArray(b.length + 1) }
        for (i in 0..a.length) d[i][0] = i
        for (j in 0..b.length) d[0][j] = j
        for (i in 1..a.length) for (j in 1..b.length) {
            val cost = if (a[i - 1] == b[j - 1]) 0 else 1
            d[i][j] = minOf(d[i - 1][j] + 1, d[i][j - 1] + 1, d[i - 1][j - 1] + cost)
            if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) d[i][j] = minOf(d[i][j], d[i - 2][j - 2] + 1)
        }
        return d[a.length][b.length]
    }
}
