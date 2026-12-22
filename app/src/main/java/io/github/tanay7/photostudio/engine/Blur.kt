package io.github.tanay7.photostudio.engine

import kotlin.math.max
import kotlin.math.min

/**
 * Box blurs with running sums: the cost per pixel is the same for a radius of 2 or 200. Three passes of a box blur
 * are within a few percent of a Gaussian, which is how every blur in the editor is made.
 */
object Blur {
    /** Blurs a one-channel plane in place. */
    fun plane(data: FloatArray, w: Int, h: Int, r: Int, passes: Int = 3) {
        if (r <= 0 || w <= 0 || h <= 0) return
        val tmp = FloatArray(data.size)
        repeat(passes) {
            Parallel.forRange(h, 32) { from, to -> for (y in from until to) hLine(data, tmp, y * w, 1, w, r) }
            Parallel.forRange(w, 32) { from, to -> for (x in from until to) hLine(tmp, data, x, w, h, r) }
        }
    }

    /** One line of a box blur: [n] values starting at [start], [step] apart. */
    private fun hLine(src: FloatArray, dst: FloatArray, start: Int, step: Int, n: Int, r: Int) {
        val div = 1f / (2 * r + 1)
        var sum = 0f
        for (k in -r..r) sum += src[start + clamp(k, n) * step]
        var i = start
        for (x in 0 until n) {
            dst[i] = sum * div
            sum += src[start + min(x + r + 1, n - 1) * step] - src[start + max(x - r, 0) * step]
            i += step
        }
    }

    private fun clamp(k: Int, n: Int) = if (k < 0) 0 else if (k >= n) n - 1 else k

    /** Blurs the color of ARGB pixels (alpha is kept), returning a new array. */
    fun argb(src: IntArray, w: Int, h: Int, r: Int, passes: Int = 3): IntArray {
        if (r <= 0) return src.copyOf()
        var a = src.copyOf()
        val b = IntArray(src.size)
        repeat(passes) {
            val inp = a
            Parallel.forRange(h, 32) { from, to -> for (y in from until to) argbLine(inp, b, y * w, 1, w, r) }
            Parallel.forRange(w, 32) { from, to -> for (x in from until to) argbLine(b, inp, x, w, h, r) }
            a = inp
        }
        return a
    }

    /** Box blur of [rows] rows of [w] pixels in place (for bands and small regions; single-threaded). */
    fun argbRegion(px: IntArray, w: Int, h: Int, r: Int, passes: Int = 3) {
        if (r <= 0) return
        val tmp = IntArray(px.size)
        repeat(passes) {
            for (y in 0 until h) argbLine(px, tmp, y * w, 1, w, r)
            for (x in 0 until w) argbLine(tmp, px, x, w, h, r)
        }
    }

    private fun argbLine(src: IntArray, dst: IntArray, start: Int, step: Int, n: Int, r: Int) {
        val div = 2 * r + 1
        // Rounded, both the factor and the result: cut off instead, every pass would darken the picture by up to a level.
        // The sums fit an Int up to a radius of 16,000.
        val inv = ((1 shl 23) + div / 2) / div
        val half = 1 shl 22
        var sr = 0; var sg = 0; var sb = 0
        for (k in -r..r) {
            val c = src[start + clamp(k, n) * step]
            sr += (c shr 16) and 0xFF; sg += (c shr 8) and 0xFF; sb += c and 0xFF
        }
        var i = start
        for (x in 0 until n) {
            val a = src[i] and -0x1000000
            dst[i] = a or (((sr * inv + half) shr 23) shl 16) or (((sg * inv + half) shr 23) shl 8) or ((sb * inv + half) shr 23)
            val add = src[start + min(x + r + 1, n - 1) * step]
            val sub = src[start + max(x - r, 0) * step]
            sr += ((add shr 16) and 0xFF) - ((sub shr 16) and 0xFF)
            sg += ((add shr 8) and 0xFF) - ((sub shr 8) and 0xFF)
            sb += (add and 0xFF) - (sub and 0xFF)
            i += step
        }
    }

    /** Luma (0..255) of ARGB pixels as a float plane. */
    fun lumaPlane(px: IntArray): FloatArray = FloatArray(px.size) { ColorMath.luma(px[it]).toFloat() }
}
