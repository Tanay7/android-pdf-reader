package io.github.tanay7.photostudio.engine

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/** sRGB transfer functions as tables, and the small color helpers the pixel loops share. */
object ColorMath {
    private const val ENC = 4096

    /** sRGB 8-bit value → linear light 0..1. */
    @JvmField val toLinear = FloatArray(256) { srgbToLinear(it / 255f) }

    /** Linear light quantized to 1/4096 → sRGB 8-bit value. */
    @JvmField val fromLinear = IntArray(ENC + 1) { (linearToSrgb(it / ENC.toFloat()) * 255f + 0.5f).toInt().coerceIn(0, 255) }

    fun srgbToLinear(v: Float): Float = if (v <= 0.04045f) v / 12.92f else ((v + 0.055f) / 1.055f).pow(2.4f)
    fun linearToSrgb(v: Float): Float = if (v <= 0.0031308f) v * 12.92f else 1.055f * v.coerceAtLeast(0f).pow(1f / 2.4f) - 0.055f

    @JvmStatic fun encode(lin: Float): Int {
        val i = (lin * ENC + 0.5f).toInt()
        return fromLinear[if (i < 0) 0 else if (i > ENC) ENC else i]
    }

    @JvmStatic fun clamp8(v: Int): Int = if (v < 0) 0 else if (v > 255) 255 else v
    @JvmStatic fun clamp8(v: Float): Int = if (v <= 0f) 0 else if (v >= 255f) 255 else (v + 0.5f).toInt()

    /** Rec. 709 luma of 8-bit values, 0..255. */
    @JvmStatic fun luma(r: Int, g: Int, b: Int): Int = (r * 54 + g * 183 + b * 19) shr 8

    @JvmStatic fun luma(c: Int): Int = luma((c shr 16) and 0xFF, (c shr 8) and 0xFF, c and 0xFF)

    @JvmStatic fun argb(a: Int, r: Int, g: Int, b: Int): Int = (a shl 24) or (r shl 16) or (g shl 8) or b

    fun smoothstep(e0: Float, e1: Float, x: Float): Float {
        val t = ((x - e0) / (e1 - e0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t

    /** A fully saturated color of [hueDeg] at mid lightness, as r,g,b in 0..1. */
    fun hueColor(hueDeg: Float): FloatArray {
        val h = ((hueDeg % 360f) + 360f) % 360f / 60f
        val x = 1f - abs(h % 2f - 1f)
        return when (h.toInt()) {
            0 -> floatArrayOf(1f, x, 0f)
            1 -> floatArrayOf(x, 1f, 0f)
            2 -> floatArrayOf(0f, 1f, x)
            3 -> floatArrayOf(0f, x, 1f)
            4 -> floatArrayOf(x, 0f, 1f)
            else -> floatArrayOf(1f, 0f, x)
        }
    }

    /** RGB (0..255) → hue (0..360), saturation and value (0..1), written into [out]. */
    @JvmStatic fun rgbToHsv(r: Int, g: Int, b: Int, out: FloatArray) {
        val mx = max(r, max(g, b))
        val mn = min(r, min(g, b))
        val d = (mx - mn).toFloat()
        out[2] = mx / 255f
        out[1] = if (mx == 0) 0f else d / mx
        if (d == 0f) { out[0] = 0f; return }
        var h = when (mx) {
            r -> (g - b) / d
            g -> 2f + (b - r) / d
            else -> 4f + (r - g) / d
        } * 60f
        if (h < 0f) h += 360f
        out[0] = h
    }

    /** HSV → packed RGB (alpha 0). */
    @JvmStatic fun hsvToRgb(hDeg: Float, s: Float, v: Float): Int {
        val h = (((hDeg % 360f) + 360f) % 360f) / 60f
        val i = h.toInt()
        val f = h - i
        val vv = v * 255f
        val p = vv * (1f - s)
        val q = vv * (1f - s * f)
        val t = vv * (1f - s * (1f - f))
        val r: Float; val g: Float; val b: Float
        when (i) {
            0 -> { r = vv; g = t; b = p }
            1 -> { r = q; g = vv; b = p }
            2 -> { r = p; g = vv; b = t }
            3 -> { r = p; g = q; b = vv }
            4 -> { r = t; g = p; b = vv }
            else -> { r = vv; g = p; b = q }
        }
        return (clamp8(r) shl 16) or (clamp8(g) shl 8) or clamp8(b)
    }
}

/** Builds 256-entry lookup tables from curve points and levels. */
object ToneCurves {
    /** Identity table. */
    fun identity() = IntArray(256) { it }

    /**
     * A smooth curve through [points] (x and y in 0..1), as Photoshop's Curves: monotone cubic interpolation
     * (Fritsch–Carlson), so the curve never overshoots between two points; flat beyond the first and last point.
     */
    fun lut(points: List<CurvePoint>): IntArray {
        val pts = points.sortedBy { it.x }.fold(ArrayList<CurvePoint>()) { acc, p ->
            if (acc.isNotEmpty() && abs(acc.last().x - p.x) < 1e-4f) acc[acc.size - 1] = p else acc.add(p); acc
        }
        if (pts.isEmpty()) return identity()
        if (pts.size == 1) { val v = (pts[0].y * 255f + 0.5f).toInt().coerceIn(0, 255); return IntArray(256) { v } }
        val n = pts.size
        val xs = FloatArray(n) { pts[it].x }
        val ys = FloatArray(n) { pts[it].y }
        val d = FloatArray(n - 1) { (ys[it + 1] - ys[it]) / (xs[it + 1] - xs[it]) }
        val m = FloatArray(n)
        m[0] = d[0]; m[n - 1] = d[n - 2]
        for (i in 1 until n - 1) m[i] = if (d[i - 1] * d[i] <= 0f) 0f else (d[i - 1] + d[i]) / 2f
        for (i in 0 until n - 1) {
            if (d[i] == 0f) { m[i] = 0f; m[i + 1] = 0f; continue }
            val a = m[i] / d[i]
            val b = m[i + 1] / d[i]
            val s = a * a + b * b
            if (s > 9f) {
                val t = 3f / kotlin.math.sqrt(s)
                m[i] = t * a * d[i]; m[i + 1] = t * b * d[i]
            }
        }
        val out = IntArray(256)
        var seg = 0
        for (v in 0..255) {
            val x = v / 255f
            val y = when {
                x <= xs[0] -> ys[0]
                x >= xs[n - 1] -> ys[n - 1]
                else -> {
                    while (seg < n - 2 && x > xs[seg + 1]) seg++
                    val h = xs[seg + 1] - xs[seg]
                    val t = (x - xs[seg]) / h
                    val t2 = t * t; val t3 = t2 * t
                    (2 * t3 - 3 * t2 + 1) * ys[seg] + (t3 - 2 * t2 + t) * h * m[seg] +
                        (-2 * t3 + 3 * t2) * ys[seg + 1] + (t3 - t2) * h * m[seg + 1]
                }
            }
            out[v] = (y * 255f + 0.5f).toInt().coerceIn(0, 255)
        }
        return out
    }

    /** Photoshop's Levels: input black and white points, midtone gamma, output black and white. */
    fun levels(l: Levels): IntArray {
        val span = (l.inWhite - l.inBlack).coerceAtLeast(1e-3f)
        val inv = 1f / l.gamma.coerceIn(0.1f, 9.99f)
        return IntArray(256) { v ->
            val t = ((v / 255f - l.inBlack) / span).coerceIn(0f, 1f).pow(inv)
            ((l.outBlack + t * (l.outWhite - l.outBlack)) * 255f + 0.5f).toInt().coerceIn(0, 255)
        }
    }

    /** a ∘ b: the table that applies [first] then [then]. */
    fun compose(first: IntArray, then: IntArray) = IntArray(256) { then[first[it]] }
}
