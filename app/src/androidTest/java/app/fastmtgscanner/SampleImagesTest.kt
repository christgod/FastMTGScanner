package app.fastmtgscanner

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.mlkit.vision.common.InputImage
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Runs card scans through recogniser, detector and tracker. Pass a folder with images and an
 * expected.tsv (file, english name, year) as -PsampleDir=...; without it the test is skipped.
 */
@RunWith(AndroidJUnit4::class)
class SampleImagesTest {
    private val inst = InstrumentationRegistry.getInstrumentation()

    /** Extra rotation of the card in degrees: "-e rotate 180". */
    private val rotate = InstrumentationRegistry.getArguments().getString("rotate", "0").toFloat()

    /** Puts the card on a camera-sized frame, slightly tilted and softened. */
    private fun frame(card: Bitmap): Bitmap {
        val out = Bitmap.createBitmap(1440, 1920, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        c.drawColor(Color.rgb(96, 84, 70))
        val s = 1000f / card.width
        c.drawBitmap(card, Matrix().apply { setScale(s, s); postTranslate(220f, 260f); postRotate(2f + rotate, 720f, 960f) },
            Paint(Paint.FILTER_BITMAP_FLAG))
        return out
    }

    @Test fun recognisesSamples() {
        val assets = inst.context.assets
        assumeTrue("expected.tsv" in assets.list("").orEmpty())
        val t0 = System.currentTimeMillis()
        val index = CardIndex.load(inst.targetContext.assets.open("cards.bin"))
        Log.i("SampleTest", "index loaded in ${System.currentTimeMillis() - t0} ms")
        val reader = CardReader(index)
        val tracker = Tracker()
        val ok = HashMap<String, Int>()
        val all = HashMap<String, Int>()
        var wrong = 0
        var now = 0L
        var reads = 0
        var spent = 0L
        for (row in assets.open("expected.tsv").bufferedReader().readLines()) {
            val (file, expected, year) = row.split('\t')
            val lang = file.substringBefore('_')
            val image = InputImage.fromBitmap(frame(BitmapFactory.decodeStream(assets.open(file))), 0)
            val got = ArrayList<String>()
            for (n in 1..8) {
                val t = System.currentTimeMillis()
                val seen = reader.read(image)
                spent += System.currentTimeMillis() - t; reads++
                now += 100
                tracker.update(seen, false, now).forEach { a -> repeat(a.count) { got += "${index.cardName(a.cardId)}:${a.lang}" } }
                if (got.isNotEmpty() && n >= 3) break
            }
            now += 10_000
            tracker.update(emptyList(), true, now)
            val good = got.size == 1 && got[0].let { it.substringBeforeLast(':').split(" // ")[0] == expected && it.endsWith(":$lang") }
            all.merge(lang, 1, Int::plus)
            if (good) ok.merge(lang, 1, Int::plus) else {
                if (got.isNotEmpty()) wrong++
                Log.i("SampleTest", "FAIL $file $year expected=$expected got=$got")
                for (s in (if (lang == "ja") listOf(1) else if (lang.startsWith("zh")) listOf(2) else if (lang == "ko") listOf(3) else listOf(0)))
                    Log.i("SampleTest", "   " + reader.lines(s, image).flatten().joinToString(" | ") { "${it.text}@${it.left},${it.top}h${it.height}" }.take(900))
            }
        }
        val rate = all.keys.sorted().joinToString { "$it ${ok[it] ?: 0}/${all[it]}" }
        Log.i("SampleTest", "RESULT $rate; wrong=$wrong; ${spent / reads} ms per read")
        val readable = all.filterKeys { it != "ru" }
        assertTrue(rate, readable.keys.sumOf { ok[it] ?: 0 } >= readable.values.sum() * 8 / 10)
    }
}
