package app.fastmtgscanner

import java.io.InputStream
import java.text.Normalizer
import java.util.zip.GZIPInputStream

/** A name as printed on a card, pointing to the English card it belongs to. */
class PrintedName(val cardId: Int, val langs: List<String>, val key: String, val inText: Boolean)

/** A [weak] match needs confirmation by the layout of the card. */
class Match(val names: List<PrintedName>, val score: Float, weak: Boolean = false) {
    val weak = weak || names.any { it.inText }
    val key get() = names[0].key
}

/** Offline lookup from (noisy) printed names in any language to English card names. */
class CardIndex private constructor(
    private val cards: List<String>,
    private val byKey: Map<String, List<PrintedName>>,
    private val typeWords: Map<String, List<String>>,
    private val russian: Map<String, Int>,
) {
    private val keys = byKey.keys.toTypedArray()

    // Inverted n-gram index in compressed-row form: postings[starts[b] until starts[b + 1]].
    private val starts = IntArray(BUCKETS + 1)
    private val postings: IntArray
    private val gramCount = IntArray(keys.size)

    private val hits = IntArray(keys.size)
    private val cache = object : LinkedHashMap<String, Match?>(256, .75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, Match?>?) = size > 1000
    }

    init {
        val grams = Array(keys.size) { grams(keys[it]) }
        for (g in grams) for (b in g) starts[b + 1]++
        for (i in 0 until BUCKETS) starts[i + 1] += starts[i]
        postings = IntArray(starts[BUCKETS])
        val pos = starts.copyOf()
        for (i in grams.indices) {
            gramCount[i] = grams[i].size
            for (b in grams[i]) postings[pos[b]++] = i
        }
    }

    fun cardName(id: Int) = cards[id]

    /** Languages in which this line could be a type line ("Creature - Elf"), or null. */
    fun typeLine(text: String): List<String>? {
        val t = text.trim().trimStart('/', '|', '.', '-', '•')
        if (t.isEmpty() || t[0].isLowerCase()) return null
        val word = t.split(TYPE_SPLIT, 2)[0]
        val key = normalize(word)
        // Scripts without spaces: OCR often drops the separator, so accept a known prefix.
        return typeWords[key] ?: if (key.isNotEmpty() && isCjk(key[0])) {
            (key.length - 1 downTo 2).firstNotNullOfOrNull { typeWords[key.take(it)] }
        } else null
    }

    fun russianCard(set: String, number: String) =
        russian["${set.lowercase()} ${number.trimStart('0').lowercase()}"]

    @Synchronized
    fun find(text: String): Match? {
        if (cache.containsKey(text)) return cache[text]
        return search(text).also { cache[text] = it }
    }

    private fun search(text: String): Match? {
        val full = normalize(text)
        if (full.isEmpty() || full.length > 60) return null
        byKey[full]?.let { return Match(it, 1f) }
        // The mana cost to the right of the name is often read as trailing junk.
        val words = text.trim().split(' ')
        val variants = mutableListOf(full)
        for (drop in 1..3) {
            if (words.size <= drop || words[words.size - drop].length > 4) break
            val v = normalize(words.dropLast(drop).joinToString(" "))
            if (v.length < 3) break
            byKey[v]?.let { return Match(it, .98f) }
            variants += v
        }
        if (isCjk(full[0])) {
            val v = full.trimEnd { !isCjk(it) }
            byKey[v]?.let { return Match(it, .98f) }
            variants += v
        }
        return variants.distinct().mapNotNull(::fuzzy).maxByOrNull { it.score }
    }

    private fun fuzzy(q: String): Match? {
        val cjk = isCjk(q[0])
        if (q.length < (if (cjk) 3 else 5)) return null
        val g = grams(q)
        val touched = ArrayList<Int>()
        for (b in g) for (p in starts[b] until starts[b + 1]) {
            val i = postings[p]
            if (hits[i]++ == 0) touched.add(i)
        }
        val minHits = maxOf(2, g.size * 2 / 5)
        val top = touched.filter { hits[it] >= minHits }
            .sortedByDescending { 2f * hits[it] / (g.size + gramCount[it]) }.take(40)
        for (i in touched) hits[i] = 0

        var best = -1
        var bestScore = 0f
        var second = 0f
        for (i in top) {
            val k = keys[i]
            val s = 1f - levenshtein(q, k).toFloat() / maxOf(q.length, k.length)
            if (s > bestScore) {
                if (best >= 0 && !sameCard(i, best)) second = bestScore
                best = i
                bestScore = s
            } else if (s > second && !sameCard(i, best)) second = s
        }
        if (best < 0) return null
        val needed = if (cjk) .74f else if (q.length < 8) .85f else .8f
        val weak = cjk && (bestScore < needed || q.length < 4)
        return if (bestScore >= (if (cjk) .6f else needed) && bestScore - second >= (if (weak) .1f else .04f))
            Match(byKey.getValue(keys[best]), bestScore, weak) else null
    }

    private fun sameCard(a: Int, b: Int) =
        byKey.getValue(keys[a])[0].cardId == byKey.getValue(keys[b])[0].cardId

    companion object {
        private const val BUCKETS = 1 shl 17
        private val TYPE_SPLIT = Regex("[\\s,:;～~—–\\-／/・（(]+")
        private val MARKS = Regex("\\p{Mn}+")

        fun load(gzipped: InputStream): CardIndex {
            val cards = ArrayList<String>(40_000)
            val byKey = LinkedHashMap<String, MutableList<PrintedName>>(400_000)
            val types = HashMap<String, List<String>>()
            val russian = HashMap<String, Int>()
            // Few distinct language lists exist; share them.
            val langLists = HashMap<String, List<String>>()
            fun langs(s: String) = langLists.getOrPut(s) { s.split(',') }
            GZIPInputStream(gzipped, 1 shl 16).bufferedReader().forEachLine { line ->
                val f = line.split('\t')
                when (f[0]) {
                    "N" -> cards += f[1]
                    "P" -> normalize(f[3]).let { k ->
                        if (k.isNotEmpty()) byKey.getOrPut(k) { ArrayList(1) } += PrintedName(f[1].toInt(), langs(f[2]), k, f.size > 4)
                    }
                    "T" -> types.merge(normalize(f[2]), langs(f[1])) { a, b -> (a + b).distinct() }
                    "R" -> russian["${f[1]} ${f[2].lowercase()}"] = f[3].toInt()
                }
            }
            return CardIndex(cards, byKey, types, russian)
        }

        fun isCjk(c: Char) = c in '\u3040'..'\u30ff' || c in '\u3400'..'\u9fff' || c in '\uac00'..'\ud7a3'

        /** Lower case letters and digits only, without accents. Keeps Japanese voicing marks. */
        fun normalize(s: String): String {
            val out = StringBuilder(s.length)
            val plain = if (s.any { it.code in 0x80..0x24f }) {
                MARKS.replace(Normalizer.normalize(s, Normalizer.Form.NFD), "").let {
                    Normalizer.normalize(it, Normalizer.Form.NFKC)
                }
            } else Normalizer.normalize(s, Normalizer.Form.NFKC)
            for (c in plain.lowercase()) when {
                c == 'æ' -> out.append("ae")
                c == 'œ' -> out.append("oe")
                c == 'ß' -> out.append("ss")
                c.isLetterOrDigit() || c == 'ー' -> out.append(c)
            }
            return out.toString()
        }

        /** Distinct hashed n-grams: pairs for CJK, triples otherwise, with word boundary padding. */
        private fun grams(k: String): IntArray {
            val n = if (isCjk(k[0])) 2 else 3
            val p = "^$k$"
            if (p.length < n) return intArrayOf(p.hashCode() and (BUCKETS - 1))
            val r = IntArray(p.length - n + 1)
            for (i in r.indices) {
                var h = 0
                for (j in 0 until n) h = h * 31 * 31 + p[i + j].code
                r[i] = (h * -1640531527) ushr 15
            }
            r.sort()
            var m = 0
            for (i in r.indices) if (i == 0 || r[i] != r[i - 1]) r[m++] = r[i]
            return r.copyOf(m)
        }

        private fun levenshtein(a: String, b: String): Int {
            var prev = IntArray(b.length + 1) { it }
            var cur = IntArray(b.length + 1)
            for (i in 1..a.length) {
                cur[0] = i
                for (j in 1..b.length) cur[j] = minOf(
                    prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1,
                )
                val t = prev; prev = cur; cur = t
            }
            return prev[b.length]
        }
    }
}
