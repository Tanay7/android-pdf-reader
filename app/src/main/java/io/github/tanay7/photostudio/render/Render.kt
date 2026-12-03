package io.github.tanay7.photostudio.render

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import io.github.tanay7.photostudio.engine.Backdrop
import io.github.tanay7.photostudio.engine.Blur
import io.github.tanay7.photostudio.engine.Border
import io.github.tanay7.photostudio.engine.CancelToken
import io.github.tanay7.photostudio.engine.FitMode
import io.github.tanay7.photostudio.engine.Geometry
import io.github.tanay7.photostudio.engine.GeometryMath
import io.github.tanay7.photostudio.engine.NRect
import io.github.tanay7.photostudio.engine.OutputSpec
import io.github.tanay7.photostudio.engine.Parallel
import io.github.tanay7.photostudio.engine.Pass
import io.github.tanay7.photostudio.engine.PassEnv
import io.github.tanay7.photostudio.engine.PixelSource
import io.github.tanay7.photostudio.engine.Retouch
import io.github.tanay7.photostudio.engine.Retouch.offset
import io.github.tanay7.photostudio.engine.RetouchStroke
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** A bitmap read in rows, for the engine's passes. */
class BitmapSource(private val bitmap: Bitmap) : PixelSource {
    override val width: Int get() = bitmap.width
    override val height: Int get() = bitmap.height
    override fun read(y: Int, rows: Int, dst: IntArray) = bitmap.getPixels(dst, 0, bitmap.width, 0, y, bitmap.width, rows)
}

fun newBitmap(w: Int, h: Int): Bitmap = Bitmap.createBitmap(max(1, w), max(1, h), Bitmap.Config.ARGB_8888)

fun Bitmap.toPixels(): IntArray = IntArray(width * height).also { getPixels(it, 0, width, 0, 0, width, height) }

/** Turns, flips, straightens, corrects perspective and crops a picture with one matrix draw (Skia, filtered). */
object GeometryRenderer {
    /** Size in pixels of [crop] of the frame of a [w] × [h] picture, at [scale]. */
    fun outputSize(w: Int, h: Int, g: Geometry, crop: NRect, scale: Float): Pair<Int, Int> {
        val (fw, fh) = GeometryMath.frameSize(w, h, g)
        return max(1, (crop.width * fw * scale).roundToInt()) to max(1, (crop.height * fh * scale).roundToInt())
    }

    fun render(src: Bitmap, g: Geometry, crop: NRect, scale: Float = 1f): Bitmap {
        if (g.copy(crop = NRect.Full).isIdentity && crop == NRect.Full && scale == 1f) return src
        val (ow, oh) = outputSize(src.width, src.height, g, crop, scale)
        val m = GeometryMath.toOutput(src.width, src.height, g, scale, crop)
        val matrix = Matrix().apply { setValues(m) }
        val out = newBitmap(ow, oh)
        Canvas(out).drawBitmap(src, matrix, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
        return out
    }
}

/** Retouch strokes on a bitmap, reading and writing only the area each stroke touches (for big exports). */
object RetouchRenderer {
    fun apply(bitmap: Bitmap, strokes: List<RetouchStroke>) {
        val w = bitmap.width; val h = bitmap.height
        for (s in strokes) {
            val px = Retouch.toPixels(s, w, h)
            val rb = Retouch.readBounds(px, w, h)
            val rw = rb[2] - rb[0]; val rh = rb[3] - rb[1]
            if (rw <= 0 || rh <= 0) continue
            val region = IntArray(rw * rh)
            bitmap.getPixels(region, 0, rw, rb[0], rb[1], rw, rh)
            Retouch.apply(region, rw, rh, px.offset(rb[0], rb[1]))
            bitmap.setPixels(region, 0, rw, rb[0], rb[1], rw, rh)
        }
    }
}

/**
 * Runs passes over a big bitmap in bands of rows, on all cores, ping-ponging between the input bitmap (which it
 * takes over) and one more of the same size. Each band is read with the rows of context its pass needs.
 */
object BandRunner {
    fun run(passes: List<Pass>, input: Bitmap, token: CancelToken?, progress: (Float) -> Unit = {}): Bitmap {
        if (passes.isEmpty()) return input
        val w = input.width; val h = input.height
        var src = input
        var dst = newBitmap(w, h)
        val env = PassEnv(w, h, token)
        for ((index, p) in passes.withIndex()) {
            token?.check()
            p.prepare(BitmapSource(src), env)
            val pad = p.pad(env)
            val band = (1_200_000 / w - 2 * pad).coerceIn(16, 512)
            val bands = (h + band - 1) / band
            val s = src; val d = dst
            Parallel.forRange(bands, 1, token) { from, to ->
                for (b in from until to) {
                    val y = b * band
                    val rows = min(band, h - y)
                    val top = max(0, y - pad); val bottom = min(h, y + rows + pad)
                    val n = (bottom - top) * w
                    val inBuf = IntArray(n); val outBuf = IntArray(n)
                    s.getPixels(inBuf, 0, w, 0, top, w, bottom - top)
                    p.run(inBuf, outBuf, w, bottom - top, top, y - top, y - top + rows, env)
                    d.setPixels(outBuf, (y - top) * w, w, 0, y, w, rows)
                }
            }
            progress((index + 1f) / passes.size)
            val t = src; src = dst; dst = t
        }
        dst.recycle()
        return src
    }
}

/** Resizing, frames and the social-media fit. */
object Compose {
    /**
     * A good-looking resize: halves repeatedly (each halving averages 2 × 2 pixels exactly) until within twice the
     * target, then one filtered scale. A single bilinear scale from 4000 to 640 pixels would skip most pixels and
     * shimmer.
     */
    fun scaleTo(src: Bitmap, w: Int, h: Int): Bitmap {
        if (src.width == w && src.height == h) return src
        var cur = src
        while (cur.width / 2 >= w && cur.height / 2 >= h) {
            val next = Bitmap.createScaledBitmap(cur, max(1, cur.width / 2), max(1, cur.height / 2), true)
            if (cur !== src) cur.recycle()
            cur = next
        }
        val out = Bitmap.createScaledBitmap(cur, max(1, w), max(1, h), true)
        if (cur !== src && cur !== out) cur.recycle()
        return if (out.config == Bitmap.Config.ARGB_8888) out else out.copy(Bitmap.Config.ARGB_8888, true)
    }

    /** The middle part of [src] with the aspect [ratio] (width / height). */
    fun centerCrop(src: Bitmap, ratio: Float): Bitmap {
        val r0 = src.width.toFloat() / src.height
        if (kotlin.math.abs(r0 - ratio) < 1e-3f) return src
        return if (r0 > ratio) {
            val cw = max(1, (src.height * ratio).roundToInt())
            Bitmap.createBitmap(src, (src.width - cw) / 2, 0, cw, src.height)
        } else {
            val ch = max(1, (src.width / ratio).roundToInt())
            Bitmap.createBitmap(src, 0, (src.height - ch) / 2, src.width, ch)
        }
    }

    /** A border around the picture and/or rounded corners. */
    fun border(src: Bitmap, b: Border): Bitmap {
        if (!b.active) return src
        val md = min(src.width, src.height)
        val bw = (b.width * md).roundToInt()
        val out = newBitmap(src.width + 2 * bw, src.height + 2 * bw)
        val c = Canvas(out)
        if (bw > 0) c.drawColor(b.color)
        val rect = RectF(bw.toFloat(), bw.toFloat(), (bw + src.width).toFloat(), (bw + src.height).toFloat())
        if (b.radius > 0f) {
            val r = b.radius * md
            val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                shader = BitmapShader(src, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { setLocalMatrix(Matrix().apply { setTranslate(rect.left, rect.top) }) }
            }
            c.drawRoundRect(rect, r, r, p)
        } else {
            c.drawBitmap(src, rect.left, rect.top, null)
        }
        return out
    }

    /** The saved picture for [spec]: resized, filled, fitted on a backdrop or stretched, and optionally round. */
    fun output(src: Bitmap, spec: OutputSpec): Bitmap {
        val (tw, th) = spec.sizeFor(src.width, src.height)
        var out = when {
            spec.width == 0 -> scaleTo(src, tw, th)
            spec.fit == FitMode.Stretch -> scaleTo(src, tw, th)
            spec.fit == FitMode.Fill -> scaleTo(centerCrop(src, tw.toFloat() / th), tw, th)
            else -> fit(src, tw, th, spec)
        }
        if (spec.saveRound) {
            val round = newBitmap(out.width, out.height)
            val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { shader = BitmapShader(out, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP) }
            Canvas(round).drawOval(RectF(0f, 0f, out.width.toFloat(), out.height.toFloat()), p)
            out = round
        }
        return out
    }

    private fun fit(src: Bitmap, tw: Int, th: Int, spec: OutputSpec): Bitmap {
        val out = newBitmap(tw, th)
        val c = Canvas(out)
        when (spec.backdrop) {
            Backdrop.Color -> c.drawColor(spec.backdropColor)
            Backdrop.Transparent -> Unit
            Backdrop.Blur -> {
                val fill = centerCrop(src, tw.toFloat() / th)
                val sw = max(8, tw / 16); val sh = max(8, th / 16)
                val small = scaleTo(fill, sw, sh)
                val px = IntArray(sw * sh).also { small.getPixels(it, 0, sw, 0, 0, sw, sh) }
                val blurred = Blur.argb(px, sw, sh, max(2, min(sw, sh) / 10), 3)
                val bb = Bitmap.createBitmap(blurred, sw, sh, Bitmap.Config.ARGB_8888)
                c.drawBitmap(bb, null, RectF(0f, 0f, tw.toFloat(), th.toFloat()), Paint(Paint.FILTER_BITMAP_FLAG))
                c.drawColor(0x33000000)
            }
        }
        val k = min(tw.toFloat() / src.width, th.toFloat() / src.height)
        val fw = max(1, (src.width * k).roundToInt()); val fh = max(1, (src.height * k).roundToInt())
        val scaled = scaleTo(src, fw, fh)
        c.drawBitmap(scaled, ((tw - fw) / 2).toFloat(), ((th - fh) / 2).toFloat(), Paint(Paint.FILTER_BITMAP_FLAG))
        return out
    }

    /** A rounded-rectangle path, for previews of rounded corners. */
    fun roundRect(r: RectF, radius: Float) = Path().apply { addRoundRect(r, radius, radius, Path.Direction.CW) }
}
