package app.fastmtgscanner

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Uses its own database file, never the user's. */
@RunWith(AndroidJUnit4::class)
class CardStoreTest {
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val file = "store-test.db"

    @Before @After fun clean() { context.deleteDatabase(file) }

    @Test fun upgradeKeepsScannedCards() {
        context.openOrCreateDatabase(file, 0, null).use { db ->
            db.execSQL("CREATE TABLE cards(name TEXT NOT NULL, lang TEXT NOT NULL, count INTEGER NOT NULL, " +
                "changed INTEGER NOT NULL, PRIMARY KEY(name, lang))")
            db.execSQL("INSERT INTO cards VALUES('Bite Down', 'en', 3, 1), ('Arasta of the Endless Web', 'fr', 2, 2)")
            db.version = 1
        }
        CardStore(context, file).use { s ->
            val list = s.lists().single()
            assertEquals(5, list.total)
            assertEquals(listOf(Entry("Arasta of the Endless Web", "fr", 2), Entry("Bite Down", "en", 3)), s.entries(list.id))
        }
    }

    @Test fun listsAreSeparateAndRestorable() = CardStore(context, file).use { s ->
        val a = s.lists().single().id
        val b = s.create("Doctor's deck")
        s.change(a, "Island", "en", 1, true)
        s.change(b, "Island", "en", 2, true)
        s.change(b, "Swamp", "de", 1, true)
        s.change(b, "Island", "en", -1, false)
        assertEquals(listOf(1, 2), s.lists().map { it.total })
        s.rename(b, "Deck B")
        val list = s.lists()[1]
        val cards = s.entries(b)
        assertEquals(listOf("Swamp", "Island"), cards.map { it.name })
        s.delete(b)
        assertEquals(1, s.lists().size)
        s.restore(list, cards)
        assertEquals(list, s.lists()[1])
        assertEquals(cards, s.entries(b))
        s.change(b, "Swamp", "de", -1, false)
        assertEquals(listOf("Island"), s.entries(b).map { it.name })
        s.delete(a); s.delete(b)
        assertEquals(0, s.lists().single().total)
    }
}
