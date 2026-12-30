package app.fastmtgscanner

class Added(val cardId: Int, val lang: String, val count: Int, val repeat: Boolean)

/**
 * Decides when a card in view is a new physical card. Each card is counted once and stays "present"
 * until it leaves, however long it lies there. The same name counts again when it was gone and
 * something clearly moved in the picture (a hand placing the next copy), so OCR dropouts on a
 * resting card never count twice.
 */
class Tracker {
    private class State {
        var frames = 0
        var lastSeen = 0L
        var counted = 0
        var more = 0
        var movedSince = false
        val langs = HashMap<String, Int>()
    }

    private val states = HashMap<Int, State>()
    private var lastAdded = -1

    fun update(seen: List<Seen>, moved: Boolean, now: Long): List<Added> {
        val added = ArrayList<Added>()
        val byCard = seen.groupBy { it.cardId }

        val gone = states.iterator()
        while (gone.hasNext()) {
            val (id, s) = gone.next()
            if (id in byCard) continue
            if (moved) s.movedSince = true
            val away = now - s.lastSeen
            val left = if (s.counted == 0) away > 1000
            else away > GONE_MS && (s.movedSince || byCard.values.any { l -> l.any { it.sure } }) || away > 4000
            if (left) gone.remove()
        }

        for ((id, list) in byCard) {
            val s = states[id]?.takeIf {
                // Reappeared in this very frame after a long, disturbed gap.
                !(it.counted > 0 && now - it.lastSeen > GONE_MS && (it.movedSince || moved))
            } ?: State().also { states[id] = it }
            // Glimpses far apart are not evidence for a new card.
            if (now - s.lastSeen > 500) s.more = 0
            s.lastSeen = now
            s.movedSince = false
            s.frames++
            val sure = list.any { it.sure }
            for (x in list) s.langs.merge(x.lang, if (x.sure) 2 else 1, Int::plus)
            // Both halves of a card may be read; only equal names are separate copies.
            val copies = list.groupingBy { it.key }.eachCount().values.max()
            if (copies > s.counted) s.more++ else s.more = 0
            if (s.more >= if (sure) 2 else 3) {
                val lang = s.langs.maxBy { it.value }.key
                added += Added(id, lang, copies - s.counted, id == lastAdded || s.counted > 0)
                s.counted = copies
                s.more = 0
                lastAdded = id
            }
        }
        return added
    }

    private companion object {
        const val GONE_MS = 700L
    }
}
