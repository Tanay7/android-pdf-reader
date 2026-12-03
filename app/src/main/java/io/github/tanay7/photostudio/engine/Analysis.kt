package io.github.tanay7.photostudio.engine

import kotlin.math.ln
import kotlin.math.max

/** Counts of each level of red, green, blue and luma. */
class Histogram(val red: IntArray, val green: IntArray, val blue: IntArray, val luma: IntArray) {
    val total: Int = luma.sum()

    /** The level below which [fraction] of the pixels lie. */
    fun percentile(fraction: Float, h: IntArray = luma): Int {
        val target = (total * fraction).toLong()
        var acc = 0L
        for (i in 0..255) { acc += h[i]; if (acc >= target) return i }
        return 255
    }

    companion object {
        /** Reads every [step]-th pixel in both directions (a preview has plenty). */
        fun of(px: IntArray, w: Int, h: Int, step: Int = 2): Histogram {
            val r = IntArray(256); val g = IntArray(256); val b = IntArray(256); val l = IntArray(256)
            var y = 0
            while (y < h) {
                var i = y * w
                var x = 0
                while (x < w) {
                    val c = px[i]
                    val cr = (c shr 16) and 0xFF; val cg = (c shr 8) and 0xFF; val cb = c and 0xFF
                    r[cr]++; g[cg]++; b[cb]++; l[ColorMath.luma(cr, cg, cb)]++
                    x += step; i += step
                }
                y += step
            }
            return Histogram(r, g, b, l)
        }
    }
}

/**
 * One-tap enhance, as Samsung's "Auto": reads the histogram and sets exposure, contrast, whites, blacks, shadows,
 * highlights, white balance (gray world over the midtones) and a little vibrance. The result is an ordinary set of
 * slider values the user can then change.
 */
object AutoEnhance {
    fun suggest(px: IntArray, w: Int, h: Int): Adjustments {
        val hist = Histogram.of(px, w, h, 3)
        val p1 = hist.percentile(0.005f) / 255f
        val p50 = hist.percentile(0.5f) / 255f
        val p99 = hist.percentile(0.995f) / 255f
        val p5 = hist.percentile(0.05f) / 255f
        val p95 = hist.percentile(0.95f) / 255f

        val medLin = ColorMath.srgbToLinear(p50.coerceIn(0.02f, 0.98f))
        // Aim the median at middle gray (18%), going most of the way: up to +1.3 EV for a dark photo.
        val ev = (ln(0.18f / medLin) / ln(2f)).coerceIn(-1.2f, 1.8f) * 0.7f
        val exposure = ev / 2f

        val blacks = if (p1 > 0.03f) -((p1 - 0.02f) * 3f).coerceIn(0f, 0.5f) else 0f
        val whites = if (p99 < 0.93f) ((0.97f - p99) * 2.5f).coerceIn(0f, 0.5f) else 0f
        val spread = p95 - p5
        val contrast = if (spread < 0.65f) ((0.65f - spread) * 0.8f).coerceIn(0f, 0.3f) else 0f

        val dark = (0 until 40).sumOf { hist.luma[it] }.toFloat() / max(1, hist.total)
        val bright = (230 until 256).sumOf { hist.luma[it] }.toFloat() / max(1, hist.total)
        val shadows = if (dark > 0.15f) (dark * 1.2f).coerceIn(0f, 0.45f) else 0f
        val highlights = if (bright > 0.06f) -(bright * 2.5f).coerceIn(0f, 0.45f) else 0f

        // Gray world over the midtones: a neutral average means no color cast.
        var sr = 0L; var sg = 0L; var sb = 0L; var n = 0
        var i = 0
        while (i < px.size) {
            val c = px[i]
            val r = (c shr 16) and 0xFF; val g = (c shr 8) and 0xFF; val b = c and 0xFF
            val l = ColorMath.luma(r, g, b)
            if (l in 40..215) { sr += r; sg += g; sb += b; n++ }
            i += 7
        }
        var temperature = 0f; var tint = 0f
        if (n > 100) {
            val ar = sr.toFloat() / n; val ag = sg.toFloat() / n; val ab = sb.toFloat() / n
            val avg = (ar + ag + ab) / 3f
            temperature = ((ab - ar) / avg * 1.2f).coerceIn(-0.35f, 0.35f)
            // A green cast (green above the red–blue average) is answered with magenta, i.e. a positive tint.
            tint = ((ag - (ar + ab) / 2f) / avg * 1.5f).coerceIn(-0.25f, 0.25f)
        }
        return Adjustments(
            exposure = exposure, contrast = contrast, whites = whites, blacks = blacks, shadows = shadows,
            highlights = highlights, temperature = temperature, tint = tint, vibrance = 0.18f,
        )
    }
}
