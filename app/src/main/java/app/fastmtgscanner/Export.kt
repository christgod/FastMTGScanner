package app.fastmtgscanner

import java.net.URLEncoder

data class Entry(val name: String, val lang: String, val count: Int)

object Export {
    private const val MAX_LINK = 7500

    /** Link to a deck site's import page with the list filled in, null if it would get too long. */
    fun importLink(page: String, decklist: String): String? =
        (page + "?c=" + URLEncoder.encode(decklist.trim(), "UTF-8").replace("+", "%20")).takeIf { it.length <= MAX_LINK }

    val LANGUAGES = linkedMapOf(
        "en" to "English", "de" to "German", "fr" to "French", "it" to "Italian", "es" to "Spanish",
        "pt" to "Portuguese", "ja" to "Japanese", "zhs" to "Chinese Simplified",
        "zht" to "Chinese Traditional", "ko" to "Korean", "ru" to "Russian",
    )

    /** "4 Lightning Bolt": understood by every deck builder, languages merged. */
    fun decklist(entries: List<Entry>) = entries.groupBy { it.name }.toSortedMap()
        .map { (name, l) -> "${l.sumOf { it.count }} $name" }.joinToString("\n", postfix = "\n")

    /** "3 Lightning Bolt [DE]": for reading, English is left unmarked. */
    fun withLanguage(entries: List<Entry>) = entries.sortedWith(compareBy({ it.name }, { it.lang }))
        .joinToString("\n", postfix = "\n") {
            "${it.count} ${it.name}" + if (it.lang == "en") "" else " [${it.lang.uppercase()}]"
        }

    /** Collection import format of Moxfield, ManaBox and others. */
    fun csv(entries: List<Entry>) = entries.sortedWith(compareBy({ it.name }, { it.lang }))
        .joinToString("\n", prefix = "Count,Name,Language\n", postfix = "\n", transform = ::row)

    /** All lists in one text, each under a "// name" heading. */
    fun sections(lists: List<Pair<String, List<Entry>>>, format: (List<Entry>) -> String) =
        lists.joinToString("\n") { (name, entries) -> "// $name\n" + format(entries) }

    /** All lists in one table, with the list name in the last column. */
    fun csvAll(lists: List<Pair<String, List<Entry>>>) = "Count,Name,Language,List\n" + lists.joinToString("") { (list, l) ->
        l.sortedWith(compareBy({ it.name }, { it.lang })).joinToString("") { row(it) + "," + quote(list) + "\n" }
    }

    private fun row(e: Entry) = "${e.count},${quote(e.name)},${LANGUAGES[e.lang] ?: e.lang}"

    private fun quote(s: String) = "\"" + s.replace("\"", "\"\"") + "\""
}
