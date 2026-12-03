package io.github.tanay7.photostudio.engine

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Box filter of a float image of [w] × [rows], radius [r], clamped at the edges (single-threaded). */
internal fun boxFloat(src: FloatArray, dst: FloatArray, w: Int, rows: Int, r: Int, tmp: FloatArray = FloatArray(src.size)) {
    // Running sums in double precision: a band of an export starts its sums at a different row than the preview's
    // chunk does, and float sums would round differently; in double the results agree.
    val div = 1.0 / (2 * r + 1)
    for (y in 0 until rows) {
        val o = y * w
        var s = 0.0
        for (k in -r..r) s += src[o + k.coerceIn(0, w - 1)]
        for (x in 0 until w) {
            tmp[o + x] = (s * div).toFloat()
            s += src[o + min(x + r + 1, w - 1)].toDouble() - src[o + max(x - r, 0)]
        }
    }
    for (x in 0 until w) {
        var s = 0.0
        for (k in -r..r) s += tmp[k.coerceIn(0, rows - 1) * w + x]
        for (y in 0 until rows) {
            dst[y * w + x] = (s * div).toFloat()
            s += tmp[min(y + r + 1, rows - 1) * w + x].toDouble() - tmp[max(y - r, 0) * w + x]
        }
    }
}

/**
 * Noise reduction: an edge-preserving guided filter on brightness (smooths flat areas, keeps edges), and a plain blur
 * on color, where noise shows as blotches and the eye can't see the lost detail.
 */
class NoisePass(private val amount: Float) : Pass() {
    private val r = 2
    private val rc = 3

    override fun pad(env: PassEnv) = 2 * rc + 2

    override fun run(src: IntArray, dst: IntArray, w: Int, h: Int, y0: Int, from: Int, to: Int, env: PassEnv) {
        val pad = pad(env)
        val lo = max(0, from - pad); val hi = min(h, to + pad)
        val rows = hi - lo
        val n = rows * w
        val yy = FloatArray(n); val cb = FloatArray(n); val cr = FloatArray(n)
        var i = lo * w
        for (k in 0 until n) {
            val c = src[i++]
            val rr = ((c shr 16) and 0xFF).toFloat(); val gg = ((c shr 8) and 0xFF).toFloat(); val bb = (c and 0xFF).toFloat()
            val y = 0.299f * rr + 0.587f * gg + 0.114f * bb
            yy[k] = y; cb[k] = bb - y; cr[k] = rr - y
        }
        val tmp = FloatArray(n)
        val meanI = FloatArray(n); val meanII = FloatArray(n)
        boxFloat(yy, meanI, w, rows, r, tmp)
        val sq = FloatArray(n) { yy[it] * yy[it] }
        boxFloat(sq, meanII, w, rows, r, tmp)
        val eps = (4f + 22f * amount).let { it * it }
        val aa = sq // reuse
        val bbArr = FloatArray(n)
        for (k in 0 until n) {
            val v = meanII[k] - meanI[k] * meanI[k]
            val a = v / (v + eps)
            aa[k] = a; bbArr[k] = meanI[k] * (1f - a)
        }
        boxFloat(aa, meanI, w, rows, r, tmp)
        boxFloat(bbArr, meanII, w, rows, r, tmp)
        val cb2 = FloatArray(n); val cr2 = FloatArray(n)
        boxFloat(cb, cb2, w, rows, rc, tmp); boxFloat(cb2, cb2, w, rows, rc, tmp)
        boxFloat(cr, cr2, w, rows, rc, tmp); boxFloat(cr2, cr2, w, rows, rc, tmp)
        val kl = amount.coerceIn(0f, 1f)
        val kc = (amount * 1.5f).coerceIn(0f, 1f)
        for (y in from until to) {
            var o = y * w
            var k = (y - lo) * w
            for (x in 0 until w) {
                val a = src[o] and -0x1000000
                val yv = yy[k] + (meanI[k] * yy[k] + meanII[k] - yy[k]) * kl
                val cbv = cb[k] + (cb2[k] - cb[k]) * kc
                val crv = cr[k] + (cr2[k] - cr[k]) * kc
                val rr = yv + crv; val bb = yv + cbv
                val gg = (yv - 0.299f * rr - 0.114f * bb) / 0.587f
                dst[o] = a or (ColorMath.clamp8(rr) shl 16) or (ColorMath.clamp8(gg) shl 8) or ColorMath.clamp8(bb)
                o++; k++
            }
        }
    }
}

/** Unsharp mask on brightness only (no colored fringes), ignoring differences of a level or two (noise). */
class SharpenPass(private val amount: Float) : Pass() {
    override fun pad(env: PassEnv) = 2

    override fun run(src: IntArray, dst: IntArray, w: Int, h: Int, y0: Int, from: Int, to: Int, env: PassEnv) {
        val lo = max(0, from - 2); val hi = min(h, to + 2)
        val rows = hi - lo
        val l = IntArray(rows * w)
        for (k in l.indices) l[k] = ColorMath.luma(src[lo * w + k])
        val t = IntArray(rows * w)
        for (y in 0 until rows) {
            val o = y * w
            for (x in 0 until w) {
                val a = l[o + max(x - 2, 0)]; val b = l[o + max(x - 1, 0)]; val c = l[o + x]
                val d = l[o + min(x + 1, w - 1)]; val e = l[o + min(x + 2, w - 1)]
                t[o + x] = a + 4 * b + 6 * c + 4 * d + e
            }
        }
        val k = (amount * 2f * 256f).toInt()
        for (y in from until to) {
            val ry = y - lo
            val r0 = max(ry - 2, 0) * w; val r1 = max(ry - 1, 0) * w; val r2 = ry * w
            val r3 = min(ry + 1, rows - 1) * w; val r4 = min(ry + 2, rows - 1) * w
            var o = y * w
            for (x in 0 until w) {
                val blur = (t[r0 + x] + 4 * t[r1 + x] + 6 * t[r2 + x] + 4 * t[r3 + x] + t[r4 + x]) shr 8
                val d = l[r2 + x] - blur
                val c = src[o]
                dst[o] = if (abs(d) <= 2) c else {
                    val delta = (d * k) shr 8
                    (c and -0x1000000) or (ColorMath.clamp8(((c shr 16) and 0xFF) + delta) shl 16) or
                        (ColorMath.clamp8(((c shr 8) and 0xFF) + delta) shl 8) or ColorMath.clamp8((c and 0xFF) + delta)
                }
                o++
            }
        }
    }
}
