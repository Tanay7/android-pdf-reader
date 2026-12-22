package io.github.tanay7.photostudio.render

import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import io.github.tanay7.photostudio.core.Images
import io.github.tanay7.photostudio.engine.ArraySource
import io.github.tanay7.photostudio.engine.ColorProgram
import io.github.tanay7.photostudio.engine.EditState
import io.github.tanay7.photostudio.engine.FilterChoice
import io.github.tanay7.photostudio.engine.Filters
import io.github.tanay7.photostudio.engine.FitMode
import io.github.tanay7.photostudio.engine.Geometry
import io.github.tanay7.photostudio.engine.GeometryMath
import io.github.tanay7.photostudio.engine.Histogram
import io.github.tanay7.photostudio.engine.InMemoryRunner
import io.github.tanay7.photostudio.engine.NRect
import io.github.tanay7.photostudio.engine.Pipeline
import io.github.tanay7.photostudio.engine.Retouch
import io.github.tanay7.photostudio.engine.RetouchStroke
import io.github.tanay7.photostudio.engine.TonePlanes
import io.github.tanay7.photostudio.engine.small
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** What the editor shows: the rendered picture and which part of the frame it is. */
class PreviewFrame(
    val bitmap: Bitmap,
    /** The part of the frame the bitmap shows: the crop, or the whole frame while cropping. */
    val region: NRect,
    /** The frame's size in preview pixels. */
    val frameW: Int,
    val frameH: Int,
    val histogram: Histogram?,
    val version: Long,
)

/**
 * The live preview. Work is done in stages and each stage's result is kept until something it depends on changes:
 * retouch (only new strokes are applied), then geometry, then the pixel passes. Moving a color slider therefore
 * re-runs only the pixel passes, on all cores, over a screen-sized picture; the tone planes the passes read are kept
 * too, as they depend on the picture, not on the sliders.
 */
class PreviewEngine(val source: Bitmap) {
    val width = source.width
    val height = source.height
    private val sourcePixels = source.toPixels()

    private var strokes: List<RetouchStroke> = emptyList()
    private var retouchedPixels = sourcePixels
    private var retouched: Bitmap = source
    private var retouchVersion = 0

    private data class GeoKey(val retouch: Int, val geometry: Geometry, val crop: NRect)
    private var geoKey: GeoKey? = null
    private var geoBitmap: Bitmap = source
    private var geoPixels: IntArray = sourcePixels
    private var runner = InMemoryRunner(width, height)

    private var planes: TonePlanes? = null
    private var planesNeeds = 0

    private val pool = arrayOfNulls<Bitmap>(3)
    private var poolNext = 0
    private var version = 0L

    /** The picture after retouch and geometry (no color), for filter thumbnails. */
    val geometryPixels: IntArray get() = geoPixels
    val geometrySize: Pair<Int, Int> get() = geoBitmap.width to geoBitmap.height

    /** The retouched original (before geometry), for retouch tools that need to look at pixels. */
    val retouchedSource: IntArray get() = retouchedPixels

    @Synchronized
    fun render(s: EditState, cropMode: Boolean): PreviewFrame {
        applyRetouch(s.retouch)
        val g = s.geometry
        val crop = if (cropMode) NRect.Full else g.crop
        val key = GeoKey(retouchVersion, g.copy(crop = NRect.Full), crop)
        if (key != geoKey) {
            val b = GeometryRenderer.render(retouched, g, crop, 1f)
            geoBitmap = b
            geoPixels = if (b === retouched) retouchedPixels else b.toPixels()
            geoKey = key
            planes = null
            if (runnerW != b.width || runnerH != b.height) {
                runner = InMemoryRunner(b.width, b.height); runnerW = b.width; runnerH = b.height
            }
        }
        val w = geoBitmap.width; val h = geoBitmap.height
        val passes = Pipeline.passes(s) { p -> planesFor(p) }
        val out = runner.run(passes, geoPixels)
        val bmp = if (out === geoPixels) geoBitmap else {
            val b = poolBitmap(w, h)
            b.setPixels(out, 0, w, 0, 0, w, h)
            b
        }
        val (fw, fh) = GeometryMath.frameSize(width, height, g)
        return PreviewFrame(bmp, crop, fw, fh, Histogram.of(out, w, h, 3), ++version)
    }

    private var runnerW = width
    private var runnerH = height

    private fun planesFor(p: ColorProgram): TonePlanes? {
        val needs = (if (p.needsLarge) 1 else 0) or (if (p.needsMid) 2 else 0) or (if (p.needsHaze) 4 else 0)
        if (needs == 0) return null
        val cur = planes
        if (cur != null && (planesNeeds and needs) == needs) return cur
        val all = needs or planesNeeds
        val made = TonePlanes.build(ArraySource(geoPixels, geoBitmap.width, geoBitmap.height), all and 1 != 0, all and 2 != 0, all and 4 != 0)
        planes = made; planesNeeds = all
        return made
    }

    private fun poolBitmap(w: Int, h: Int): Bitmap {
        val i = poolNext
        poolNext = (poolNext + 1) % pool.size
        val b = pool[i]
        if (b != null && b.width == w && b.height == h) return b
        return newBitmap(w, h).also { pool[i] = it }
    }

    private fun applyRetouch(list: List<RetouchStroke>) {
        if (list === strokes) return
        val isAppend = list.size > strokes.size && strokes.indices.all { list[it] === strokes[it] }
        val from: Int
        if (!isAppend) {
            if (list.isEmpty()) {
                retouchedPixels = sourcePixels; retouched = source
                strokes = list; retouchVersion++
                return
            }
            retouchedPixels = sourcePixels.copyOf()
            from = 0
        } else {
            if (retouchedPixels === sourcePixels) retouchedPixels = sourcePixels.copyOf()
            from = strokes.size
        }
        for (i in from until list.size) Retouch.apply(retouchedPixels, width, height, Retouch.toPixels(list[i], width, height))
        if (retouched === source) retouched = newBitmap(width, height)
        retouched.setPixels(retouchedPixels, 0, width, 0, 0, width, height)
        strokes = list
        retouchVersion++
    }

    /** Small renders of every filter on the current picture, for the Filters strip. */
    fun filterThumbnails(size: Int): List<Pair<String, Bitmap>> {
        val (w, h) = geometrySize
        val small = ArraySource(geoPixels, w, h).small(size)
        val r = InMemoryRunner(small.w, small.h)
        return Filters.all.map { f ->
            val passes = Pipeline.passes(EditState(filter = FilterChoice(f.id))) { null }
            val px = r.run(passes, small.pixels)
            f.id to Bitmap.createBitmap(px, small.w, small.h, Bitmap.Config.ARGB_8888)
        }
    }

    /** Renders the whole picture as it will be saved (for the Resize tool's preview), up to [maxSide] pixels. */
    fun renderFinal(s: EditState, images: (String) -> Bitmap?, maxSide: Int): Bitmap {
        val frame = render(s, cropMode = false)
        var img = frame.bitmap.copy(Bitmap.Config.ARGB_8888, true)
        drawLayers(img, s, images)
        img = Compose.border(img, s.effects.border)
        val spec = s.output
        val out = if (spec.isOriginal) img else {
            val (tw, th) = spec.sizeFor(img.width, img.height)
            val k = min(1f, maxSide.toFloat() / max(tw, th))
            Compose.output(img, spec.copy(width = if (spec.width > 0) max(1, (tw * k).toInt()) else 0, height = if (spec.width > 0) max(1, (th * k).toInt()) else 0))
        }
        return out
    }

    companion object {
        /** Draws the layers of [s] onto [img], which shows the crop of the frame at its own resolution. */
        fun drawLayers(img: Bitmap, s: EditState, images: (String) -> Bitmap?) {
            if (s.layers.none { it.visible }) return
            val crop = s.geometry.crop
            val fw = img.width / crop.width; val fh = img.height / crop.height
            val map = FrameMapping(-crop.left * fw, -crop.top * fh, fw, fh)
            LayerRenderer.drawAll(Canvas(img), s.layers, map, images)
        }
    }
}

/**
 * The full-resolution render for saving: decodes the original (only as large as the saved size needs, and as memory
 * allows), retouches, applies geometry, runs the pixel passes in bands, draws layers and the border, and fits the
 * output size.
 */
class Exporter(private val context: Context) {
    fun render(uri: Uri, s: EditState, images: (String) -> Bitmap?, progress: (Float) -> Unit): Bitmap {
        progress(0.02f)
        val probe = Images.probe(context, uri)
        val w0 = max(1, probe.width); val h0 = max(1, probe.height)
        val g = s.geometry
        val (fw, fh) = GeometryMath.frameSize(w0, h0, g)
        val cw = g.crop.width * fw; val ch = g.crop.height * fh
        val spec = s.output
        // How much of the original's resolution the saved picture can use (with 1.5× to spare for quality).
        val need = when {
            spec.width == 0 -> spec.scalePercent / 100f
            spec.fit == FitMode.Fit -> min(spec.width / cw, spec.height / ch)
            else -> max(spec.width / cw, spec.height / ch)
        }
        val scale = min(1f, need * 1.5f)
        val cap = memoryCapPixels()
        val maxPixels = min((w0.toLong() * h0 * scale * scale).toLong(), cap).coerceAtLeast(1)

        var bmp = Images.decode(context, uri, maxPixels = maxPixels)
        progress(0.15f)
        if (s.retouch.isNotEmpty()) RetouchRenderer.apply(bmp, s.retouch)
        progress(0.25f)
        val geo = GeometryRenderer.render(bmp, g, g.crop, 1f)
        if (geo !== bmp) bmp.recycle()
        bmp = geo
        progress(0.3f)

        val passes = Pipeline.passes(s) { p -> TonePlanes.build(BitmapSource(bmp), p.needsLarge, p.needsMid, p.needsHaze) }
        bmp = BandRunner.run(passes, bmp) { progress(0.3f + 0.5f * it) }

        PreviewEngine.drawLayers(bmp, s, images)
        progress(0.85f)
        val bordered = Compose.border(bmp, s.effects.border)
        if (bordered !== bmp) bmp.recycle()
        val out = Compose.output(bordered, spec, savedSize(w0, h0, s, bordered.width, bordered.height))
        if (out !== bordered) bordered.recycle()
        progress(0.95f)
        return out
    }

    /** Pixels the export may hold at once: three full bitmaps must fit in what memory Android says is free. */
    private fun memoryCapPixels(): Long {
        val am = context.getSystemService(ActivityManager::class.java)
        val info = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        val byFree = (info.availMem - info.threshold).coerceAtLeast(256L shl 20) / 16
        return min(byFree, 120_000_000L)
    }

    companion object {
        /** The saved size for [s] of an original of [w] × [h], without rendering (for the Save dialog). */
        fun outputSize(w: Int, h: Int, s: EditState): Pair<Int, Int> {
            // Rounded exactly as the render rounds, so the size shown before saving is the size saved.
            var (cw, ch) = GeometryRenderer.outputSize(w, h, s.geometry, s.geometry.crop, 1f)
            if (s.effects.border.width > 0f) { val b = (s.effects.border.width * min(cw, ch)).roundToInt(); cw += 2 * b; ch += 2 * b }
            return s.output.sizeFor(cw, ch)
        }

        /**
         * The size to save when the picture rendered for it is [haveW] × [haveH]: a percentage is of the original's
         * size, not of the smaller copy that was decoded for it. When memory allowed only a smaller picture, it is of that.
         */
        fun savedSize(w: Int, h: Int, s: EditState, haveW: Int, haveH: Int): Pair<Int, Int> {
            if (s.output.width > 0) return s.output.sizeFor(haveW, haveH)
            val (tw, th) = outputSize(w, h, s)
            val k = max(100, s.output.scalePercent) / 100f
            return min(tw, (haveW * k).toInt()) to min(th, (haveH * k).toInt())
        }

        fun megapixels(w: Int, h: Int) = String.format(java.util.Locale.US, "%.1f MP", w * h / 1e6)
    }
}
