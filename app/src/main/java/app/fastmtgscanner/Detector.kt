package app.fastmtgscanner

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

/** One line of recognised text, in coordinates turned so that the text is upright. */
class TextLine(val text: String, val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val height get() = bottom - top
}

/** A line as found in the image: corners x0, y0, ... clockwise from the top left of the text. */
class RawLine(val text: String, val corners: FloatArray) {
    val angle get() = atan2(corners[3] - corners[1], corners[2] - corners[0])
    val width get() = hypot(corners[2] - corners[0], corners[3] - corners[1])
}

/**
 * Turns lines upright, so cards may lie in any direction. Lines are grouped by quarter turn, one
 * group per direction, and each group is straightened by its own average tilt.
 */
fun upright(lines: List<RawLine>): List<List<TextLine>> =
    lines.groupBy { ((it.angle / (PI / 2)).roundToInt() + 4) % 4 }.map { (_, group) ->
        // Long lines give the most reliable direction, so weight by length.
        val a = atan2(group.sumOf { sin(it.angle) * it.width.toDouble() }, group.sumOf { cos(it.angle) * it.width.toDouble() })
        val c = cos(a)
        val s = sin(a)
        group.map { l ->
            val x = (0..3).map { l.corners[2 * it] * c + l.corners[2 * it + 1] * s }
            val y = (0..3).map { l.corners[2 * it + 1] * c - l.corners[2 * it] * s }
            // Averaged edges: a slightly slanted line must not look taller than it is.
            TextLine(l.text, ((x[0] + x[3]) / 2).roundToInt(), ((y[0] + y[1]) / 2).roundToInt(),
                ((x[1] + x[2]) / 2).roundToInt(), ((y[2] + y[3]) / 2).roundToInt())
        }
    }

/** A card seen in one frame. [sure] means the layout (type line below the name) confirmed it. */
class Seen(val cardId: Int, val lang: String, val key: String, val sure: Boolean, val box: TextLine)

/**
 * Turns the text lines of a frame into cards. A name only counts where a card title can be: names
 * also occur in rules text ("Lightning Bolt deals...") and keywords such as "Lifelink" are card
 * names too. All distances are measured in title heights, so the camera distance doesn't matter.
 */
class Detector(private val index: CardIndex) {
    private class Title(val line: TextLine, val match: Match) {
        var types: List<String>? = null
    }

    fun detect(lines: List<TextLine>): List<Seen> {
        // Rules text can start with a type word too ("artefact : ..."): skip it below a type line.
        val typeLines = ArrayList<Pair<TextLine, List<String>>>()
        for (l in lines.sortedBy { it.top }) {
            val langs = index.typeLine(l.text) ?: continue
            if (typeLines.none { (o, _) -> l.top - o.top < 10 * o.height && abs(l.left - o.left) < 3 * o.height })
                typeLines += l to langs
        }
        val typeSet = typeLines.mapTo(HashSet()) { it.first }
        val titles = lines.filter { it !in typeSet && it.height > 0 && it.text.trimStart().firstOrNull().let { c -> c != null && c !in DASHES } }
            .mapNotNull { l -> index.find(l.text)?.let { Title(l, it) } }
            .toMutableList()

        // Quotes are credited to characters that are cards too. The credit ("- River Song") is set
        // smaller than the title and sits far below it; titles in a fanned pile are equally tall.
        val all = titles.toList()
        titles.removeAll { t ->
            all.any { o ->
                val h = o.line.height
                t.line.height < .8f * h && t.line.top - o.line.top in 13 * h..28 * h &&
                    t.line.left > o.line.left - 2 * h && t.line.left < o.line.left + 18 * h
            }
        }

        // A type line belongs to the closest title above it.
        for ((line, langs) in typeLines) {
            titles.filter { t ->
                val h = t.line.height
                abs(t.line.left - line.left) < 4 * h && line.top - t.line.top in 7 * h..24 * h
            }.minByOrNull { line.top - it.line.top }?.types = langs
        }

        titles.removeAll { it.types == null && it.match.weak }

        // Text right below a type line is rules text, text inside a confirmed card is not a title.
        titles.removeAll { t ->
            t.types == null && (typeLines.any { (l, _) ->
                t.line.top > l.top && t.line.top - l.top < 14 * l.height &&
                    t.line.left > l.left - 2 * l.height && t.line.left < l.left + 18 * l.height
            } || titles.any { o ->
                val h = o.line.height
                o !== t && o.types != null && t.line.top > o.line.top &&
                    t.line.top - o.line.top < 26 * h &&
                    t.line.left > o.line.left - 2 * h && t.line.left < o.line.left + 18 * h
            })
        }

        val codes = lines.flatMap { l ->
            LANG_CODE.findAll(l.text).mapNotNull { m -> CODES[m.groupValues[1].uppercase()]?.let { l to it } }
        }
        val seen = titles.map { t ->
            val h = t.line.height
            val code = codes.filter { (l, _) ->
                l.top - t.line.top in 16 * h..34 * h && abs(l.left - t.line.left) < 8 * h
            }.minByOrNull { (l, _) -> l.top }?.second
            val (id, lang) = resolve(t, code)
            Seen(id, lang, t.match.key, t.types != null && t.match.score >= .7f, t.line)
        }
        return seen.ifEmpty { russian(lines) }
    }

    /** Picks card and language when a name is shared, by printed code first, then type line. */
    private fun resolve(t: Title, code: String?): Pair<Int, String> {
        val names = t.match.names
        if (code != null) names.firstOrNull { code in it.langs }?.let { return it.cardId to code }
        t.types?.let { types ->
            for (n in names) n.langs.firstOrNull { it in types }?.let { return n.cardId to it }
        }
        return names[0].cardId to names[0].langs[0]
    }

    /** Cyrillic can't be read, but Russian cards since 2014 print "SET • RU" and a number. */
    private fun russian(lines: List<TextLine>): List<Seen> = lines.mapNotNull { l ->
        val set = RU_SET.find(l.text)?.groupValues?.get(1) ?: return@mapNotNull null
        lines.filter { it !== l || NUMBER.containsMatchIn(it.text) }
            .filter { abs(it.top - l.top) < 3 * l.height && abs(it.left - l.left) < 12 * l.height }
            .sortedBy { abs(it.top - l.top) }
            .firstNotNullOfOrNull { n ->
                NUMBER.findAll(n.text).firstNotNullOfOrNull { index.russianCard(set, it.groupValues[1]) }
            }?.let { Seen(it, "ru", "ru$it", false, l) }
    }

    private companion object {
        const val DASHES = "-—―–~～"
        val CODES = mapOf(
            "EN" to "en", "DE" to "de", "FR" to "fr", "IT" to "it", "ES" to "es", "SP" to "es",
            "PT" to "pt", "JP" to "ja", "JA" to "ja", "CS" to "zhs", "CT" to "zht",
            "KR" to "ko", "KO" to "ko", "RU" to "ru",
        )
        // "MKM • DE", with whatever the bullet was read as.
        val LANG_CODE = Regex("\\b[A-Z0-9]{3,4}\\s*[^A-Za-z0-9\\s]?\\s*([A-Z][A-Za-z])\\b")
        val RU_SET = Regex("\\b([A-Z0-9]{3,4})\\s*[^A-Za-z0-9\\s]?\\s*RU")
        val NUMBER = Regex("\\b(\\d{1,4})\\b")
    }
}
