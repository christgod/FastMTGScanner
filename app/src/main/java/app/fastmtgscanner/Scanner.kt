package app.fastmtgscanner

import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlin.math.abs

/**
 * Picks the text recogniser. There is one per script, and running all of them on each frame would
 * be slow. It stays with the script that found the last card and tries others only on misses.
 */
class CardReader(index: CardIndex) {
    private val detector = Detector(index)
    private val recognizers: List<Lazy<TextRecognizer>> = listOf(
        lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) },
        lazy { TextRecognition.getClient(JapaneseTextRecognizerOptions.Builder().build()) },
        lazy { TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build()) },
        lazy { TextRecognition.getClient(KoreanTextRecognizerOptions.Builder().build()) },
    )
    private var home = 0
    private var misses = 0

    /** Blocking; call from a background thread. */
    fun read(image: InputImage): List<Seen> {
        // After a miss go round all scripts, starting with the usual one.
        val script = (home + misses) % recognizers.size
        val lines = lines(script, image)
        val seen = lines.flatMap(detector::detect)
        when {
            seen.isNotEmpty() -> { home = script; misses = 0 }
            lines.sumOf { it.size } >= 3 -> misses++
        }
        return seen
    }

    fun lines(script: Int, image: InputImage): List<List<TextLine>> = upright(
        Tasks.await(recognizers[script].value.process(image)).textBlocks.flatMap(Text.TextBlock::getLines)
            .mapNotNull { l -> l.cornerPoints?.takeIf { it.size == 4 }?.let { p ->
                RawLine(l.text, FloatArray(8) { if (it % 2 == 0) p[it / 2].x.toFloat() else p[it / 2].y.toFloat() })
            } }
    )

    fun close() = recognizers.forEach { if (it.isInitialized()) it.value.close() }
}

/** Feeds camera frames through reader and tracker. */
class FrameAnalyzer(
    private val index: CardIndex,
    private val onAdded: (List<Added>) -> Unit,
) : ImageAnalysis.Analyzer {
    private val reader = CardReader(index)
    private val tracker = Tracker()
    private val motion = Motion()

    @OptIn(ExperimentalGetImage::class)
    override fun analyze(proxy: ImageProxy) = proxy.use {
        val image = it.image ?: return@use
        val start = SystemClock.elapsedRealtime()
        val moved = motion.update(it)
        val seen = try {
            reader.read(InputImage.fromMediaImage(image, it.imageInfo.rotationDegrees))
        } catch (e: Exception) {
            android.util.Log.w("Scanner", "recognition failed", e)
            return@use
        }
        // For tuning over adb: adb logcat -s Scanner
        android.util.Log.i("Scanner", "${SystemClock.elapsedRealtime() - start} ms ${it.width}x${it.height} moved=$moved " +
            seen.joinToString { s -> "${index.cardName(s.cardId)}:${s.lang}${if (s.sure) "!" else ""}" })
        val added = tracker.update(seen, moved, SystemClock.elapsedRealtime())
        if (added.isNotEmpty()) onAdded(added)
    }

    fun close() = reader.close()
}

/** Detects that a large part of the picture changed, e.g. a hand reaching in. */
private class Motion {
    private var last: IntArray? = null

    fun update(p: ImageProxy): Boolean {
        val plane = p.planes[0]
        val cells = IntArray(N * N)
        for (y in 0 until N) for (x in 0 until N) {
            // Average a few spread pixels per cell to be robust against sensor noise.
            var sum = 0
            for (dy in 0 until 4) for (dx in 0 until 4) {
                val py = (y * 4 + dy) * p.height / (N * 4)
                val px = (x * 4 + dx) * p.width / (N * 4)
                sum += plane.buffer.get(py * plane.rowStride + px * plane.pixelStride).toInt() and 0xff
            }
            cells[y * N + x] = sum / 16
        }
        val before = last
        last = cells
        return before != null && cells.indices.count { abs(cells[it] - before[it]) > 28 } > N * N / 8
    }

    private companion object { const val N = 16 }
}
