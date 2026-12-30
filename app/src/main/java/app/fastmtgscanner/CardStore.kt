package app.fastmtgscanner

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/** [deleted] is the time the list went to the graveyard, null for lists in use. */
data class CardList(val id: Long, val name: String, val total: Int, val deleted: Long? = null)

/** The user's lists. Every change is written at once, so nothing is lost if the app is closed. */
class CardStore(context: Context, file: String = "cards.db") : SQLiteOpenHelper(context, file, null, 3) {
    override fun onCreate(db: SQLiteDatabase) {
        createTables(db)
        db.execSQL("INSERT INTO lists(name) VALUES(?)", arrayOf(FIRST))
    }

    private fun createTables(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE lists(id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL, deleted INTEGER)")
        db.execSQL(
            "CREATE TABLE entries(list INTEGER NOT NULL, name TEXT NOT NULL, lang TEXT NOT NULL, " +
                "count INTEGER NOT NULL, changed INTEGER NOT NULL, PRIMARY KEY(list, name, lang))"
        )
    }

    /** Version 1 had a single list, version 2 no graveyard. SQLiteOpenHelper runs this in a transaction. */
    override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) {
        if (old == 2) {
            db.execSQL("ALTER TABLE lists ADD COLUMN deleted INTEGER")
            return
        }
        createTables(db)
        db.execSQL("INSERT INTO lists(id, name) VALUES(1, ?)", arrayOf(FIRST))
        db.execSQL("INSERT INTO entries SELECT 1, name, lang, count, changed FROM cards")
        db.execSQL("DROP TABLE cards")
    }

    /** Never empty, in order of creation. */
    fun lists(): List<CardList> = query("deleted IS NULL ORDER BY id")

    /** Deleted lists, latest first. */
    fun graveyard(): List<CardList> = query("deleted IS NOT NULL ORDER BY deleted DESC, id DESC")

    private fun query(where: String) = readableDatabase.rawQuery(
        "SELECT id, name, (SELECT TOTAL(count) FROM entries WHERE list = lists.id), deleted FROM lists WHERE $where", null,
    ).use { c ->
        buildList {
            while (c.moveToNext()) add(CardList(c.getLong(0), c.getString(1), c.getInt(2), if (c.isNull(3)) null else c.getLong(3)))
        }
    }

    fun create(name: String): Long = writableDatabase.compileStatement("INSERT INTO lists(name) VALUES(?)")
        .use { it.bindString(1, name); it.executeInsert() }

    fun rename(list: Long, name: String) =
        writableDatabase.execSQL("UPDATE lists SET name = ? WHERE id = ?", arrayOf<Any>(name, list))

    /**
     * Moves a list to the graveyard, where it stays until exiled. Empty lists are not worth keeping.
     * Deleting the last list leaves a fresh empty one.
     */
    fun delete(list: Long, now: Long = System.currentTimeMillis()) = transaction { db ->
        db.execSQL("DELETE FROM lists WHERE id = ? AND NOT EXISTS (SELECT 1 FROM entries WHERE list = lists.id)", arrayOf<Any>(list))
        db.execSQL("UPDATE lists SET deleted = ? WHERE id = ?", arrayOf<Any>(now, list))
        db.execSQL("INSERT INTO lists(name) SELECT ? WHERE NOT EXISTS (SELECT 1 FROM lists WHERE deleted IS NULL)", arrayOf(FIRST))
    }

    /** Brings a list back from the graveyard, to its old place. */
    fun restore(list: Long) = writableDatabase.execSQL("UPDATE lists SET deleted = NULL WHERE id = ?", arrayOf<Any>(list))

    /** Deletes a list in the graveyard for good. */
    fun exile(list: Long) = transaction { db ->
        db.execSQL("DELETE FROM entries WHERE list IN (SELECT id FROM lists WHERE id = ? AND deleted IS NOT NULL)", arrayOf<Any>(list))
        db.execSQL("DELETE FROM lists WHERE id = ? AND deleted IS NOT NULL", arrayOf<Any>(list))
    }

    /** Most recently changed first. */
    fun entries(list: Long): List<Entry> = readableDatabase.rawQuery(
        "SELECT name, lang, count FROM entries WHERE list = ? ORDER BY changed DESC", arrayOf(list.toString()),
    ).use { c -> buildList { while (c.moveToNext()) add(Entry(c.getString(0), c.getString(1), c.getInt(2))) } }

    /** Adds [delta] copies, negative to remove. [touch] moves the entry to the top of the list. */
    fun change(list: Long, name: String, lang: String, delta: Int, touch: Boolean) = transaction { db ->
        val key = arrayOf<Any>(list, name, lang)
        val where = "WHERE list = ? AND name = ? AND lang = ?"
        db.execSQL("INSERT OR IGNORE INTO entries VALUES(?, ?, ?, 0, 0)", key)
        db.execSQL("UPDATE entries SET count = count + ? $where", arrayOf<Any>(delta, *key))
        if (touch) db.execSQL("UPDATE entries SET changed = (SELECT MAX(changed) + 1 FROM entries) $where", key)
        db.execSQL("DELETE FROM entries $where AND count <= 0", key)
    }

    private fun transaction(block: (SQLiteDatabase) -> Unit) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            block(db)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    private companion object { const val FIRST = "My cards" }
}
