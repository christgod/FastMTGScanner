package app.fastmtgscanner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.cos
import kotlin.math.sin

class ScannerTest {
    companion object {
        val index by lazy { CardIndex.load(File("src/main/assets/cards.bin").inputStream()) }
    }

    private val detector by lazy { Detector(index) }

    private fun name(text: String) = index.find(text)?.let { index.cardName(it.names[0].cardId) }

    private fun line(text: String, x: Int, y: Int, h: Int = 40) = TextLine(text, x, y, x + text.length * h / 2, y + h)

    private fun names(vararg l: TextLine) = detector.detect(l.toList()).map { index.cardName(it.cardId) + ":" + it.lang }

    @Test fun findsNamesWithOcrNoise() {
        assertEquals("Lightning Bolt", name("Lightning Bolt"))
        assertEquals("Lightning Bolt", name("Lightnlng Bolt"))
        assertEquals("Lightning Bolt", name("Blitzschlag"))
        assertEquals("Lightning Bolt", name("稲妻"))
        assertEquals("Llanowar Elves", name("Llanowar Elves G"))
        assertEquals("Fire // Ice", name("Fire"))
        assertNull(name("Destroy target creature. It can't be regenerated"))
        assertNull(name("Illus. Christopher Rush"))
    }

    @Test fun ignoresNamesInRulesText() {
        assertEquals(
            listOf("Vampire Nighthawk:en"),
            names(line("Vampire Nighthawk", 100, 100), line("Creature — Vampire Shaman", 100, 660), line("Flying", 100, 740, 34),
                line("Lifelink", 100, 780, 34)),
        )
        // Title unreadable: a keyword must not be taken for a card.
        assertEquals(emptyList<String>(), names(line("Creature — Vampire Shaman", 100, 660), line("Lifelink", 100, 780, 34)))
    }

    @Test fun namesUsedInTextNeedTypeLine() {
        assertEquals(emptyList<String>(), names(line("Vol", 100, 700)))
        assertEquals(listOf("Flight:fr"), names(line("Vol", 100, 100), line("Enchantement : aura", 100, 660)))
    }

    @Test fun rulesTextIsNoTypeLine() = assertEquals(
        listOf("Old Flitterfang:fr"),
        names(line("Vieux Volticroc", 324, 327, 55), line("Créature légendaire : rat", 300, 1042, 60),
            line("Vol", 300, 1130, 32), line("Artefact : Le Vieux Volticroc gagne", 290, 1435, 50)),
    )

    @Test fun quoteCreditIsNoCard() {
        val title = line("Shadowblood Ridge", 100, 100)
        assertEquals(listOf("Shadowblood Ridge:en"), names(title, line("—River Song", 100, 820, 38)))
        assertEquals(listOf("Shadowblood Ridge:en"), names(title, line("River Song", 100, 820, 30)))
        assertEquals(listOf("Path of Ancestry:en"), names(line("Path of Ancestry", 100, 100), line("The Second Doctor", 100, 820, 30)))
    }

    @Test fun cardsInAnyDirection() {
        val card = listOf(line("Shadowblood Ridge", 100, 100), line("Land", 100, 660), line("River Song", 100, 860, 30))
        for (deg in listOf(0, 5, 90, 176, 180, 187, 270)) {
            val c = cos(Math.toRadians(deg.toDouble())); val s = sin(Math.toRadians(deg.toDouble()))
            val raw = card.map { l ->
                val p = listOf(l.left to l.top, l.right to l.top, l.right to l.bottom, l.left to l.bottom)
                RawLine(l.text, p.flatMap { (x, y) -> listOf((x * c - y * s).toFloat(), (x * s + y * c).toFloat()) }.toFloatArray())
            }
            val seen = upright(raw).flatMap(detector::detect)
            assertEquals("$deg degrees", listOf("Shadowblood Ridge"), seen.map { index.cardName(it.cardId) })
            assertTrue("$deg degrees", seen[0].sure)
        }
    }

    @Test fun russianBySetAndNumber() =
        assertEquals(listOf("Mysterious Limousine:ru"), names(line("022/281 R", 100, 900, 24), line("SNC RUDAN Sc", 100, 926, 24)))

    @Test fun readsFannedPile() {
        assertEquals(
            listOf("Lightning Bolt:en", "Counterspell:en", "Giant Growth:en"),
            names(line("Lightning Bolt", 100, 100), line("Counterspell", 100, 180), line("Giant Growth", 100, 260), line("Instant", 100, 820)),
        )
    }

    @Test fun typeLineAndCodeDecideLanguage() {
        assertEquals(listOf("Mountain:en"), names(line("Mountain", 100, 100), line("Basic Land — Mountain", 100, 660)))
        assertEquals(
            listOf("Lightning Bolt:de"),
            names(line("Blitzschlag", 100, 100), line("Spontanzauber", 100, 660), line("M10 • DE", 100, 940, 20)),
        )
    }

    // Tracker

    private fun card(id: Int, key: String = "k$id", sure: Boolean = true) = Seen(id, "en", key, sure, line("x", 0, 0))

    private class Run {
        val t = Tracker()
        var now = 0L
        var total = 0
        fun frames(n: Int, vararg s: Seen, moved: Boolean = false) = apply {
            repeat(n) { now += 100; total += t.update(s.toList(), moved, now).sumOf { a -> a.count } }
        }
    }

    @Test fun restingCardCountsOnce() {
        val r = Run().frames(50, card(1))
        assertEquals(1, r.total)
        r.frames(15).frames(20, card(1))
        assertEquals("dropout without motion", 1, r.total)
    }

    @Test fun nextCopyCountsAgain() =
        assertEquals(2, Run().frames(10, card(1)).frames(10, moved = true).frames(10, card(1)).total)

    @Test fun shakyCardCountsOnce() =
        assertEquals(1, Run().frames(5, card(1)).frames(4, moved = true).frames(5, card(1), moved = true).total)

    @Test fun alternatingCardsCountEachTime() =
        assertEquals(3, Run().frames(5, card(1)).frames(10, card(2)).frames(5, card(1)).total)

    @Test fun copiesSideBySide() = assertEquals(3, Run().frames(5, card(1), card(1), card(1)).total)

    @Test fun halvesOfOneCard() = assertEquals(1, Run().frames(5, card(1, "fire"), card(1, "ice")).total)

    @Test fun singleFrameIsNotEnough() = assertEquals(0, Run().frames(1, card(1)).frames(20).total)

    @Test fun importLinks() {
        val text = Export.decklist(listOf(Entry("Fire // Ice", "en", 2), Entry("Lim-Dûl's Vault", "de", 1)))
        assertEquals("https://x.y/i?c=2%20Fire%20%2F%2F%20Ice%0A1%20Lim-D%C3%BBl%27s%20Vault", Export.importLink("https://x.y/i", text))
        assertNull(Export.importLink("https://x.y/i", "1 Island\n".repeat(2000)))
    }

    @Test fun exportsAllLists() {
        val l = listOf("Deck \"A\"" to listOf(Entry("Island", "de", 2)), "B" to listOf(Entry("Swamp", "en", 1)))
        assertEquals("// Deck \"A\"\n2 Island\n\n// B\n1 Swamp\n", Export.sections(l, Export::decklist))
        assertEquals("Count,Name,Language,List\n2,\"Island\",German,\"Deck \"\"A\"\"\"\n1,\"Swamp\",English,\"B\"\n", Export.csvAll(l))
    }

    @Test fun exports() {
        val e = listOf(Entry("Fire // Ice", "en", 1), Entry("Atraxa, Praetors' Voice", "de", 2), Entry("Atraxa, Praetors' Voice", "en", 1))
        assertEquals("3 Atraxa, Praetors' Voice\n1 Fire // Ice\n", Export.decklist(e))
        assertTrue(Export.withLanguage(e).startsWith("2 Atraxa, Praetors' Voice [DE]\n1 Atraxa, Praetors' Voice\n"))
        assertTrue("2,\"Atraxa, Praetors' Voice\",German" in Export.csv(e))
    }
}
