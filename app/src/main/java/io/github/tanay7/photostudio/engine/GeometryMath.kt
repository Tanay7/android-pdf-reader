package io.github.tanay7.photostudio.engine

import kotlin.math.cos
import kotlin.math.sin

/**
 * The geometry of an edit as 3×3 matrices (row-major, projective), in pure Kotlin so the editor's touch handling, the
 * tests and Android's Canvas all use the same numbers.
 *
 * Original picture (w × h) → oriented frame (quarter turns, flips; fw × fh) → warped (straighten and perspective,
 * zoomed just enough to cover the frame) → crop.
 */
object GeometryMath {
    fun frameSize(w: Int, h: Int, g: Geometry): Pair<Int, Int> = if (g.quarterTurns % 2 != 0) h to w else w to h

    val Identity: FloatArray get() = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)

    /** Original pixel → oriented frame pixel. */
    fun orient(w: Float, h: Float, g: Geometry): FloatArray {
        val q = ((g.quarterTurns % 4) + 4) % 4
        var m = when (q) {
            1 -> floatArrayOf(0f, -1f, h, 1f, 0f, 0f, 0f, 0f, 1f)
            2 -> floatArrayOf(-1f, 0f, w, 0f, -1f, h, 0f, 0f, 1f)
            3 -> floatArrayOf(0f, 1f, 0f, -1f, 0f, w, 0f, 0f, 1f)
            else -> Identity
        }
        val fw = if (q % 2 == 1) h else w
        val fh = if (q % 2 == 1) w else h
        if (g.flipH) m = multiply(floatArrayOf(-1f, 0f, fw, 0f, 1f, 0f, 0f, 0f, 1f), m)
        if (g.flipV) m = multiply(floatArrayOf(1f, 0f, 0f, 0f, -1f, fh, 0f, 0f, 1f), m)
        return m
    }

    /** Corners (top-left, top-right, bottom-right, bottom-left) of the warped picture in the frame, zoomed to cover it. */
    fun warpQuad(fw: Float, fh: Float, g: Geometry): FloatArray {
        val q = floatArrayOf(0f, 0f, fw, 0f, fw, fh, 0f, fh)
        val kh = 0.3f * kotlin.math.abs(g.perspectiveH) * fh / 2f
        if (g.perspectiveH > 0f) { q[3] += kh; q[5] -= kh } else if (g.perspectiveH < 0f) { q[1] += kh; q[7] -= kh }
        val kv = 0.3f * kotlin.math.abs(g.perspectiveV) * fw / 2f
        if (g.perspectiveV > 0f) { q[6] += kv; q[4] -= kv } else if (g.perspectiveV < 0f) { q[0] += kv; q[2] -= kv }
        val cx = fw / 2f; val cy = fh / 2f
        if (g.straighten != 0f) {
            val a = Math.toRadians(g.straighten.toDouble())
            val c = cos(a).toFloat(); val s = sin(a).toFloat()
            for (i in 0 until 4) {
                val x = q[i * 2] - cx; val y = q[i * 2 + 1] - cy
                q[i * 2] = cx + x * c - y * s
                q[i * 2 + 1] = cy + x * s + y * c
            }
        }
        val k = coverScale(q, fw, fh)
        for (i in 0 until 4) {
            q[i * 2] = cx + (q[i * 2] - cx) * k
            q[i * 2 + 1] = cy + (q[i * 2 + 1] - cy) * k
        }
        return q
    }

    /** The least zoom (≥ 1) about the center that makes [quad] cover the whole fw × fh frame. */
    fun coverScale(quad: FloatArray, fw: Float, fh: Float): Float {
        val cx = fw / 2f; val cy = fh / 2f
        fun covers(s: Float): Boolean {
            val corners = floatArrayOf(0f, 0f, fw, 0f, fw, fh, 0f, fh)
            for (i in 0 until 4) {
                // A frame corner scaled toward the center by 1/s must lie inside the unscaled quad.
                val px = cx + (corners[i * 2] - cx) / s
                val py = cy + (corners[i * 2 + 1] - cy) / s
                if (!insideConvex(quad, px, py)) return false
            }
            return true
        }
        if (covers(1f)) return 1f
        var lo = 1f; var hi = 8f
        repeat(32) { val mid = (lo + hi) / 2f; if (covers(mid)) hi = mid else lo = mid }
        return hi
    }

    private fun insideConvex(q: FloatArray, x: Float, y: Float): Boolean {
        var sign = 0
        for (i in 0 until 4) {
            val ax = q[i * 2]; val ay = q[i * 2 + 1]
            val bx = q[(i + 1) % 4 * 2]; val by = q[(i + 1) % 4 * 2 + 1]
            val cross = (bx - ax) * (y - ay) - (by - ay) * (x - ax)
            val s = if (cross > 1e-3f) 1 else if (cross < -1e-3f) -1 else 0
            if (s != 0) { if (sign == 0) sign = s else if (s != sign) return false }
        }
        return true
    }

    /** Original pixel → frame pixel, warp included. */
    fun toFrame(w: Int, h: Int, g: Geometry): FloatArray {
        val (fw, fh) = frameSize(w, h, g)
        val o = orient(w.toFloat(), h.toFloat(), g)
        if (!g.hasWarp) return o
        val quad = warpQuad(fw.toFloat(), fh.toFloat(), g)
        val warp = homography(floatArrayOf(0f, 0f, fw.toFloat(), 0f, fw.toFloat(), fh.toFloat(), 0f, fh.toFloat()), quad)
        return multiply(warp, o)
    }

    /** Original pixel → output pixel of a crop rendered [scale] times its size in frame pixels. */
    fun toOutput(w: Int, h: Int, g: Geometry, scale: Float, crop: NRect = g.crop): FloatArray {
        val (fw, fh) = frameSize(w, h, g)
        val t = floatArrayOf(scale, 0f, -crop.left * fw * scale, 0f, scale, -crop.top * fh * scale, 0f, 0f, 1f)
        return multiply(t, toFrame(w, h, g))
    }

    /** The perspective transform taking the four points [src] to [dst] (x,y pairs). */
    fun homography(src: FloatArray, dst: FloatArray): FloatArray {
        val a = Array(8) { DoubleArray(9) }
        for (i in 0 until 4) {
            val x = src[i * 2].toDouble(); val y = src[i * 2 + 1].toDouble()
            val u = dst[i * 2].toDouble(); val v = dst[i * 2 + 1].toDouble()
            a[i * 2] = doubleArrayOf(x, y, 1.0, 0.0, 0.0, 0.0, -x * u, -y * u, u)
            a[i * 2 + 1] = doubleArrayOf(0.0, 0.0, 0.0, x, y, 1.0, -x * v, -y * v, v)
        }
        for (c in 0 until 8) {
            var p = c
            for (r in c + 1 until 8) if (kotlin.math.abs(a[r][c]) > kotlin.math.abs(a[p][c])) p = r
            val tmp = a[c]; a[c] = a[p]; a[p] = tmp
            val d = a[c][c]
            if (kotlin.math.abs(d) < 1e-12) return Identity
            for (k in c..8) a[c][k] /= d
            for (r in 0 until 8) if (r != c) {
                val f = a[r][c]
                if (f != 0.0) for (k in c..8) a[r][k] -= f * a[c][k]
            }
        }
        return FloatArray(9) { if (it == 8) 1f else a[it][8].toFloat() }
    }

    /** a × b: b first, then a. */
    fun multiply(a: FloatArray, b: FloatArray): FloatArray {
        val o = FloatArray(9)
        for (r in 0..2) for (c in 0..2) o[r * 3 + c] = a[r * 3] * b[c] + a[r * 3 + 1] * b[3 + c] + a[r * 3 + 2] * b[6 + c]
        return o
    }

    fun invert(m: FloatArray): FloatArray {
        val a = m[0].toDouble(); val b = m[1].toDouble(); val c = m[2].toDouble()
        val d = m[3].toDouble(); val e = m[4].toDouble(); val f = m[5].toDouble()
        val g = m[6].toDouble(); val h = m[7].toDouble(); val i = m[8].toDouble()
        val A = e * i - f * h; val B = -(d * i - f * g); val C = d * h - e * g
        val det = a * A + b * B + c * C
        if (kotlin.math.abs(det) < 1e-15) return Identity
        val inv = doubleArrayOf(
            A, -(b * i - c * h), b * f - c * e,
            B, a * i - c * g, -(a * f - c * d),
            C, -(a * h - b * g), a * e - b * d,
        )
        return FloatArray(9) { (inv[it] / det).toFloat() }
    }

    /** Maps the point (x, y) through [m] into [out] (x, y). */
    fun map(m: FloatArray, x: Float, y: Float, out: FloatArray = FloatArray(2)): FloatArray {
        val w = m[6] * x + m[7] * y + m[8]
        out[0] = (m[0] * x + m[1] * y + m[2]) / w
        out[1] = (m[3] * x + m[4] * y + m[5]) / w
        return out
    }

    /** A crop of aspect [ratio] (width / height, in frame pixels) as large as fits, centered on [around]. */
    fun cropForAspect(fw: Int, fh: Int, ratio: Float, around: NRect = NRect.Full): NRect {
        var cw = fw.toFloat(); var ch = cw / ratio
        if (ch > fh) { ch = fh.toFloat(); cw = ch * ratio }
        val nw = cw / fw; val nh = ch / fh
        val cx = around.centerX.coerceIn(nw / 2f, 1f - nw / 2f)
        val cy = around.centerY.coerceIn(nh / 2f, 1f - nh / 2f)
        return NRect(cx - nw / 2f, cy - nh / 2f, cx + nw / 2f, cy + nh / 2f)
    }

    /**
     * A layer position after the frame is turned a quarter clockwise (`cw`) or counter-clockwise, or flipped: layers
     * live in the frame and must turn with the picture under them.
     */
    fun turnPoint(x: Float, y: Float, cw: Boolean): Pair<Float, Float> = if (cw) (1f - y) to x else y to (1f - x)
}
