package io.github.tanay7.photostudio.engine

import kotlin.math.max
import kotlin.math.min

/**
 * The pixel stage of the engine is a list of passes. A pass turns rows of an input picture into the same rows of an
 * output picture; a pass that looks at neighbours (sharpening, noise reduction, sketch) says how many rows around a
 * row it needs ([pad]). The same pass code then serves the preview, where the whole picture is one array processed on
 * all cores, and the export, where a 50-megapixel picture is processed in bands of rows (each with [pad] rows of
 * context) so memory stays small.
 *
 * Coordinates: [run] gets a band [src] of [w] × [h] pixels whose first row is row [y0] of the whole picture, and
 * computes rows [from, to) of the band into [dst] (same layout). Whole-picture data a pass needs — blurred planes,
 * block averages — is gathered first, in [prepare], from the entire input.
 */
abstract class Pass {
    open fun pad(env: PassEnv): Int = 0
    open fun prepare(input: PixelSource, env: PassEnv) {}
    abstract fun run(src: IntArray, dst: IntArray, w: Int, h: Int, y0: Int, from: Int, to: Int, env: PassEnv)
}

class PassEnv(val fullW: Int, val fullH: Int, val token: CancelToken?) {
    val minDim: Int get() = min(fullW, fullH)
}

/** A picture that can be read in rows: an array (preview) or a bitmap (export). */
interface PixelSource {
    val width: Int
    val height: Int

    /** Reads rows [y, y + rows) into [dst], [width] pixels per row. */
    fun read(y: Int, rows: Int, dst: IntArray)
}

class ArraySource(private val pixels: IntArray, override val width: Int, override val height: Int) : PixelSource {
    override fun read(y: Int, rows: Int, dst: IntArray) {
        System.arraycopy(pixels, y * width, dst, 0, rows * width)
    }
}

/** A small copy of a picture, for planes and effects that only need its broad shapes. */
class SmallImage(val w: Int, val h: Int, val pixels: IntArray)

/** A one-channel float image, sampled bilinearly over a picture of any size. */
class Plane(val w: Int, val h: Int, val data: FloatArray) {
    /** For each column x of a [fullW]-wide picture: the two plane columns around it and the weight of the second. */
    fun columns(fullW: Int): Columns {
        val i0 = IntArray(fullW); val i1 = IntArray(fullW); val f = FloatArray(fullW)
        for (x in 0 until fullW) {
            val px = ((x + 0.5f) * w / fullW - 0.5f).coerceIn(0f, (w - 1).toFloat())
            val a = px.toInt()
            i0[x] = a; i1[x] = min(a + 1, w - 1); f[x] = px - a
        }
        return Columns(i0, i1, f)
    }

    class Columns(val i0: IntArray, val i1: IntArray, val f: FloatArray)

    /** Row [y] of a [fullH]-tall picture: offsets of the two plane rows and the weight of the second. */
    fun rowOffsets(y: Int, fullH: Int, out: IntArray): Float {
        val py = ((y + 0.5f) * h / fullH - 0.5f).coerceIn(0f, (h - 1).toFloat())
        val a = py.toInt()
        out[0] = a * w; out[1] = min(a + 1, h - 1) * w
        return py - a
    }

    fun sample(cols: Columns, x: Int, r0: Int, r1: Int, fy: Float): Float {
        val fx = cols.f[x]
        val a = data[r0 + cols.i0[x]]; val b = data[r0 + cols.i1[x]]
        val c = data[r1 + cols.i0[x]]; val d = data[r1 + cols.i1[x]]
        val top = a + (b - a) * fx
        val bottom = c + (d - c) * fx
        return top + (bottom - top) * fy
    }
}

/** Box-filtered copy of [src] no longer than [maxSide] on its long side (exact bins, every pixel counted). */
fun PixelSource.small(maxSide: Int, token: CancelToken? = null): SmallImage {
    val sw = width; val sh = height
    val k = maxSide.toFloat() / max(sw, sh)
    if (k >= 1f) {
        val all = IntArray(sw * sh)
        read(0, sh, all)
        return SmallImage(sw, sh, all)
    }
    val tw = max(1, (sw * k).toInt()); val th = max(1, (sh * k).toInt())
    val col = IntArray(sw) { (it.toLong() * tw / sw).toInt() }
    val out = IntArray(tw * th)
    Parallel.forRange(th, 4, token) { from, to ->
        val sr = IntArray(tw); val sg = IntArray(tw); val sb = IntArray(tw); val sa = IntArray(tw); val n = IntArray(tw)
        var buf = IntArray(0)
        for (ty in from until to) {
            val y0 = (ty.toLong() * sh / th).toInt()
            val y1 = max(y0 + 1, ((ty + 1).toLong() * sh / th).toInt())
            val rows = y1 - y0
            if (buf.size < rows * sw) buf = IntArray(rows * sw)
            read(y0, rows, buf)
            sr.fill(0); sg.fill(0); sb.fill(0); sa.fill(0); n.fill(0)
            var i = 0
            for (r in 0 until rows) for (x in 0 until sw) {
                val c = buf[i++]
                val t = col[x]
                sa[t] += c ushr 24; sr[t] += (c shr 16) and 0xFF; sg[t] += (c shr 8) and 0xFF; sb[t] += c and 0xFF; n[t]++
            }
            for (x in 0 until tw) {
                val m = max(1, n[x])
                out[ty * tw + x] = ((sa[x] / m) shl 24) or ((sr[x] / m) shl 16) or ((sg[x] / m) shl 8) or (sb[x] / m)
            }
        }
    }
    return SmallImage(tw, th, out)
}

/** Runs passes on a picture held in memory, on all cores, ping-ponging between two scratch arrays. */
class InMemoryRunner(private val w: Int, private val h: Int) {
    private var a = IntArray(0)
    private var b = IntArray(0)

    /** Returns the array holding the result: [src] itself when there is nothing to do, else one of the scratches. */
    fun run(passes: List<Pass>, src: IntArray, token: CancelToken?): IntArray {
        if (passes.isEmpty()) return src
        if (a.size != w * h) { a = IntArray(w * h); b = IntArray(w * h) }
        val env = PassEnv(w, h, token)
        var input = src
        var output = a
        for (p in passes) {
            token?.check()
            p.prepare(ArraySource(input, w, h), env)
            val inp = input; val out = output
            Parallel.forRange(h, 24, token) { from, to -> p.run(inp, out, w, h, 0, from, to, env) }
            input = out
            output = if (out === a) b else a
        }
        return input
    }
}
