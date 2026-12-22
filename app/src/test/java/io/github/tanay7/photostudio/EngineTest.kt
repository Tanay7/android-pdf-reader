package io.github.tanay7.photostudio

import io.github.tanay7.photostudio.engine.Adjustments
import io.github.tanay7.photostudio.core.Images
import io.github.tanay7.photostudio.core.SaveFormat
import io.github.tanay7.photostudio.engine.Art
import io.github.tanay7.photostudio.engine.ArtEffect
import io.github.tanay7.photostudio.engine.AutoEnhance
import io.github.tanay7.photostudio.engine.Blur
import io.github.tanay7.photostudio.engine.ColorBand
import io.github.tanay7.photostudio.engine.ColorGrading
import io.github.tanay7.photostudio.engine.CropHandle
import io.github.tanay7.photostudio.engine.CurvePoint
import io.github.tanay7.photostudio.engine.Curves
import io.github.tanay7.photostudio.engine.EditState
import io.github.tanay7.photostudio.engine.Effects
import io.github.tanay7.photostudio.engine.FilterChoice
import io.github.tanay7.photostudio.engine.Filters
import io.github.tanay7.photostudio.engine.FocusBlur
import io.github.tanay7.photostudio.engine.FocusMode
import io.github.tanay7.photostudio.engine.Geometry
import io.github.tanay7.photostudio.engine.GeometryMath
import io.github.tanay7.photostudio.engine.GradeTone
import io.github.tanay7.photostudio.engine.Histogram
import io.github.tanay7.photostudio.engine.History
import io.github.tanay7.photostudio.engine.HslAdjust
import io.github.tanay7.photostudio.engine.HslMix
import io.github.tanay7.photostudio.engine.InMemoryRunner
import io.github.tanay7.photostudio.engine.Levels
import io.github.tanay7.photostudio.engine.LevelsSet
import io.github.tanay7.photostudio.engine.NRect
import io.github.tanay7.photostudio.engine.OutputSpec
import io.github.tanay7.photostudio.engine.PassEnv
import io.github.tanay7.photostudio.engine.Pipeline
import io.github.tanay7.photostudio.engine.Retouch
import io.github.tanay7.photostudio.engine.RetouchStroke
import io.github.tanay7.photostudio.engine.RetouchTool
import io.github.tanay7.photostudio.engine.SizePresets
import io.github.tanay7.photostudio.engine.TonePlanes
import io.github.tanay7.photostudio.engine.ArraySource
import io.github.tanay7.photostudio.engine.ToneCurves
import io.github.tanay7.photostudio.render.Exporter
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.math.max

/** The image engine on the JVM: correctness of the math, and contact sheets of every look for review. */
class EngineTest {
    private val w = 600
    private val h = 400
    private val photo = SamplePhoto.pixels(w, h)

    private fun render(s: EditState, src: IntArray = photo, rw: Int = w, rh: Int = h): IntArray {
        val passes = Pipeline.passes(s) { p -> TonePlanes.build(ArraySource(src, rw, rh), p.needsLarge, p.needsMid, p.needsHaze) }
        return InMemoryRunner(rw, rh).run(passes, src).copyOf()
    }

    /** Runs passes in bands of [band] rows with padding, as the export does, to compare with the in-memory result. */
    private fun renderBanded(s: EditState, band: Int): IntArray {
        val passes = Pipeline.passes(s) { p -> TonePlanes.build(ArraySource(photo, w, h), p.needsLarge, p.needsMid, p.needsHaze) }
        var input = photo.copyOf()
        for (p in passes) {
            val env = PassEnv(w, h)
            p.prepare(ArraySource(input, w, h), env)
            val out = IntArray(w * h)
            val pad = p.pad(env)
            var y = 0
            while (y < h) {
                val rows = minOf(band, h - y)
                val top = maxOf(0, y - pad); val bottom = minOf(h, y + rows + pad)
                val src = input.copyOfRange(top * w, bottom * w)
                val dst = IntArray(src.size)
                p.run(src, dst, w, bottom - top, top, y - top, y - top + rows, env)
                System.arraycopy(dst, (y - top) * w, out, y * w, rows * w)
                y += rows
            }
            input = out
        }
        return input
    }

    @Test fun untouchedEditHasNoPasses() {
        assertTrue(Pipeline.passes(EditState()) { null }.isEmpty())
        assertTrue(EditState().pixelsIdentity)
    }

    @Test fun identityCurvesAndLevelsAreIdentity() {
        assertArrayEquals(ToneCurves.identity(), ToneCurves.lut(Curves.Identity))
        assertArrayEquals(ToneCurves.identity(), ToneCurves.levels(Levels()))
    }

    @Test fun curveIsMonotoneThroughItsPoints() {
        val lut = ToneCurves.lut(listOf(CurvePoint(0f, 0f), CurvePoint(0.25f, 0.15f), CurvePoint(0.75f, 0.9f), CurvePoint(1f, 1f)))
        for (i in 1..255) assertTrue("curve falls at $i", lut[i] >= lut[i - 1])
        assertTrue("curve(64) = ${lut[64]}", abs(lut[64] - 38) <= 3)
        assertTrue("curve(191) = ${lut[191]}", abs(lut[191] - 229) <= 3)
    }

    @Test fun exposureBrightensAndContrastSpreads() {
        val up = render(EditState(adjust = Adjustments(exposure = 0.4f)))
        assertTrue(meanLuma(up) > meanLuma(photo) + 10)
        val down = render(EditState(adjust = Adjustments(exposure = -0.4f)))
        assertTrue(meanLuma(down) < meanLuma(photo) - 10)
        val spread = render(EditState(adjust = Adjustments(contrast = 0.8f)))
        val h0 = Histogram.of(photo, w, h, 1); val h1 = Histogram.of(spread, w, h, 1)
        assertTrue(h1.percentile(0.9f) - h1.percentile(0.1f) > h0.percentile(0.9f) - h0.percentile(0.1f))
    }

    /** The export runs passes in bands with padding; it must give the preview's pixels (float rounding aside). */
    @Test fun bandedRenderMatchesInMemory() {
        val cases = listOf(
            EditState(
                adjust = Adjustments(exposure = 0.1f, shadows = 0.5f, clarity = 0.4f, sharpness = 0.6f, noiseReduction = 0.5f, vignette = 0.4f, grain = 0.3f),
                effects = Effects(focus = FocusBlur(FocusMode.Radial, strength = 0.7f)),
            ) to 2,
            EditState(effects = Effects(art = Art(ArtEffect.Sketch, 0.5f))) to 1,
            EditState(effects = Effects(art = Art(ArtEffect.Cartoon, 0.5f))) to 1,
            EditState(effects = Effects(art = Art(ArtEffect.Pixelate, 0.5f))) to 0,
        )
        for ((s, tolerance) in cases) {
            val a = render(s)
            val b = renderBanded(s, 37)
            var maxDiff = 0
            for (i in a.indices) for (sh in intArrayOf(0, 8, 16)) maxDiff = max(maxDiff, abs(((a[i] shr sh) and 0xFF) - ((b[i] shr sh) and 0xFF)))
            assertTrue("banded export differs from preview by $maxDiff levels", maxDiff <= tolerance)
        }
    }

    @Test fun everyFilterRendersAndDiffers() {
        for (f in Filters.all.drop(1)) {
            val out = render(EditState(filter = FilterChoice(f.id)))
            var diff = 0L
            for (i in out.indices step 7) diff += abs(ColorMathLuma(out[i]) - ColorMathLuma(photo[i])) + abs((out[i] and 0xFF) - (photo[i] and 0xFF))
            assertTrue("${f.name} changes nothing", diff > 0)
        }
    }

    @Test fun geometryCoversTheFrameAndTurns() {
        val g = Geometry(straighten = 12f, perspectiveV = 0.5f)
        val quad = GeometryMath.warpQuad(1200f, 800f, g)
        assertTrue(GeometryMath.coverScale(quad, 1200f, 800f) <= 1.0001f) // already zoomed to cover
        val m = GeometryMath.toFrame(1200, 800, Geometry(quarterTurns = 1))
        val p = GeometryMath.map(m, 0f, 0f)
        assertEquals(800f, p[0], 0.01f); assertEquals(0f, p[1], 0.01f)
        val inv = GeometryMath.invert(GeometryMath.toFrame(1200, 800, g))
        val back = GeometryMath.map(GeometryMath.toFrame(1200, 800, g), 300f, 200f).let { GeometryMath.map(inv, it[0], it[1]) }
        assertEquals(300f, back[0], 0.05f); assertEquals(200f, back[1], 0.05f)
        val sq = GeometryMath.cropForAspect(1200, 800, 1f)
        assertEquals(800f / 1200f, sq.width, 1e-4f); assertEquals(1f, sq.height, 1e-4f)
    }

    @Test fun historyUndoesAndRedoes() {
        var hist = History()
        hist = hist.push("Exposure", EditState(adjust = Adjustments(exposure = 0.2f)))
        hist = hist.push("Contrast", hist.current.copy(adjust = hist.current.adjust.copy(contrast = 0.3f)))
        assertEquals(0.3f, hist.current.adjust.contrast)
        hist = hist.undo()
        assertEquals(0f, hist.current.adjust.contrast)
        assertTrue(hist.canRedo)
        hist = hist.push("Warmth", hist.current.copy(adjust = hist.current.adjust.copy(temperature = 0.2f)))
        assertTrue(!hist.canRedo)
        assertEquals(3, hist.entries.size)
    }

    @Test fun autoEnhanceBrightensADarkPhoto() {
        val dark = IntArray(photo.size) { val c = photo[it]; -0x1000000 or ((((c shr 16) and 0xFF) / 4) shl 16) or ((((c shr 8) and 0xFF) / 4) shl 8) or ((c and 0xFF) / 4) }
        val a = AutoEnhance.suggest(dark, w, h)
        assertTrue("exposure ${a.exposure}", a.exposure > 0.1f)
        assertTrue(meanLuma(render(EditState(adjust = a), dark)) > meanLuma(dark) + 15)
    }

    @Test fun healRemovesASpot() {
        val img = photo.copyOf()
        val cx = 150; val cy = 330 // the meadow
        for (y in cy - 6..cy + 6) for (x in cx - 6..cx + 6) img[y * w + x] = 0xFFFF00FF.toInt()
        val stroke = RetouchStroke(RetouchTool.Heal, floatArrayOf(cx / w.toFloat(), cy / h.toFloat()), 10f / h, 0.6f)
        val px = Retouch.toPixels(stroke, w, h)
        val (dx, dy) = Retouch.findHealSource(img, w, h, px)
        Retouch.apply(img, w, h, Retouch.Px(px.tool, px.pts, px.radius, px.hardness, 1f, dx, dy))
        val c = img[cy * w + cx]
        assertTrue("still magenta: ${Integer.toHexString(c)}", ((c shr 16) and 0xFF) < 160 || (c and 0xFF) < 160)
    }

    @Test fun socialPresetsAreSane() {
        val wa = SizePresets["wa_dp"]!!
        assertEquals(640, wa.width); assertTrue(wa.circle)
        assertEquals(320, SizePresets["ig_dp"]!!.width)
        assertEquals(1080 to 1350, OutputSpec(width = 1080, height = 1350).sizeFor(4000, 3000))
        assertEquals(2000 to 1500, OutputSpec(scalePercent = 50).sizeFor(4000, 3000))
        assertTrue(SizePresets.all.map { it.id }.toSet().size == SizePresets.all.size)
    }

    /** A blur of a plain color is that color, at every radius: each pass used to darken it a little. */
    @Test fun blurKeepsPlainColors() {
        for (c in intArrayOf(-1, 0xFF808080.toInt(), 0xFF000000.toInt(), 0x80FEDC01.toInt())) for (r in intArrayOf(1, 2, 7, 40, 300)) {
            val px = IntArray(60 * 40) { c }
            assertTrue("radius $r of ${Integer.toHexString(c)}", Blur.argb(px, 60, 40, r).all { it == c })
            Blur.argbRegion(px, 60, 40, r)
            assertTrue("region, radius $r of ${Integer.toHexString(c)}", px.all { it == c })
        }
    }

    /** White and black stay so through a filter's color tables (a black-and-white one made white 254). */
    @Test fun filterMathKeepsWhiteAndBlack() {
        val ends = intArrayOf(-1, 0xFF000000.toInt())
        assertArrayEquals(ends, render(EditState(filter = FilterChoice("mono")), ends, 2, 1))
        assertArrayEquals(ends, render(EditState(adjust = Adjustments(saturation = 0.5f, hue = 0.3f)), ends, 2, 1))
    }

    /** A picture turned by up to 45 degrees still covers its frame, however long it is. */
    @Test fun straightenedPanoramasCoverTheFrame() {
        for ((fw, fh) in listOf(1200f to 800f, 12000f to 600f, 300f to 9000f, 20000f to 200f)) for (a in floatArrayOf(-45f, -12f, 3f, 45f)) {
            val quad = GeometryMath.warpQuad(fw, fh, Geometry(straighten = a, perspectiveH = 0.5f))
            assertEquals("$fw × $fh at $a", 1f, GeometryMath.coverScale(quad, fw, fh), 1e-3f)
        }
    }

    /** Turning and mirroring happen to the picture as it is seen: straightening, perspective and crop go with it. */
    @Test fun turnsAndFlipsMoveTheWholeEdit() {
        val g0 = Geometry(straighten = 9f, perspectiveH = 0.6f, perspectiveV = -0.3f, crop = NRect(0.1f, 0.2f, 0.7f, 0.9f))
        val starts = listOf(g0, GeometryMath.flipped(g0, true), GeometryMath.flipped(g0, false), GeometryMath.turned(g0, true))
        val pw = 900; val ph = 600
        for (g in starts) {
            val (fw, fh) = GeometryMath.frameSize(pw, ph, g)
            val was = GeometryMath.toOutput(pw, ph, g, 1f)
            val cw = g.crop.width * fw; val ch = g.crop.height * fh
            fun check(name: String, n: Geometry, move: (Float, Float) -> Pair<Float, Float>) {
                val now = GeometryMath.toOutput(pw, ph, n, 1f)
                for ((x, y) in listOf(0f to 0f, 900f to 0f, 450f to 300f, 120f to 510f)) {
                    val a = GeometryMath.map(was, x, y); val b = GeometryMath.map(now, x, y); val (ex, ey) = move(a[0], a[1])
                    assertEquals("$name x", ex, b[0], 0.2f); assertEquals("$name y", ey, b[1], 0.2f)
                }
            }
            check("right", GeometryMath.turned(g, true)) { x, y -> ch - y to x }
            check("left", GeometryMath.turned(g, false)) { x, y -> y to cw - x }
            check("mirror", GeometryMath.flipped(g, true)) { x, y -> cw - x to y }
            check("upside down", GeometryMath.flipped(g, false)) { x, y -> x to ch - y }
        }
    }

    /** Crops stay inside the picture, whatever its shape and wherever the frame is dragged (rounding used to throw). */
    @Test fun cropsStayInsideThePicture() {
        fun inside(c: NRect, what: String) = assertTrue("$what: $c", c.left >= 0f && c.top >= 0f && c.right <= 1.0001f && c.bottom <= 1.0001f && c.width > 0f && c.height > 0f)
        for (fw in 1..400 step 7) for (fh in 1..400 step 3) {
            inside(GeometryMath.cropForAspect(fw, fh, fw.toFloat() / fh), "$fw × $fh as it is")
            inside(GeometryMath.cropForAspect(fw, fh, 16f / 9f, NRect(0.9f, 0.9f, 1f, 1f)), "$fw × $fh as 16:9")
        }
        val rnd = kotlin.random.Random(3)
        val shapes = listOf(1080 to 30000, 30000 to 400, 1000 to 1000, 4000 to 3000)
        repeat(20000) {
            val (fw, fh) = shapes[it % shapes.size]
            val aspect = listOf(null, 1f, 16f / 9f, 3f / 4f)[rnd.nextInt(4)]
            var c = GeometryMath.cropForAspect(fw, fh, aspect ?: 1.3f, NRect(rnd.nextFloat(), rnd.nextFloat(), 1f, 1f))
            for (h in CropHandle.entries.shuffled(rnd).take(3)) {
                c = GeometryMath.resizeCrop(c, h, rnd.nextFloat() * 3 - 1.5f, rnd.nextFloat() * 3 - 1.5f, aspect?.let { a -> a * fh / fw })
                inside(c, "$fw × $fh, $h, aspect $aspect")
            }
        }
    }

    /** End points moved in along the diagonal leave a curve flat beyond them: that changes the picture. */
    @Test fun aCurveWithItsEndsMovedInIsNotIdentity() {
        assertTrue(Curves().isIdentity)
        assertTrue(Curves(master = listOf(CurvePoint(0f, 0f), CurvePoint(0.4f, 0.4f), CurvePoint(1f, 1f))).isIdentity)
        val cut = Curves(master = listOf(CurvePoint(0.2f, 0.2f), CurvePoint(0.8f, 0.8f)))
        assertTrue(!cut.isIdentity)
        assertEquals(51, render(EditState(curves = cut), intArrayOf(0xFF000000.toInt()), 1, 1)[0] and 0xFF)
        // Points at the same place, as after a tap right beside another, still make a table.
        assertEquals(256, ToneCurves.lut(listOf(CurvePoint(0f, 0f), CurvePoint(0f, 0.8f), CurvePoint(1f, 1f))).size)
    }

    /** A percentage is of the original, not of the smaller copy decoded for it (25% used to save 9%). */
    @Test fun percentagesAreOfTheOriginal() {
        for (p in SizePresets.percents) {
            val s = EditState(output = OutputSpec(scalePercent = p))
            val want = Exporter.outputSize(4000, 3000, s)
            assertEquals(4000 * p / 100 to 3000 * p / 100, want)
            val k = minOf(1f, p / 100f * 1.5f) // what the export decodes for it
            assertEquals("$p%", want, Exporter.savedSize(4000, 3000, s, (4000 * k).toInt(), (3000 * k).toInt()))
        }
        // Too big for the memory: what could be rendered is saved, not enlarged.
        assertEquals(2000 to 1500, Exporter.savedSize(4000, 3000, EditState(), 2000, 1500))
        assertEquals(1080 to 1350, Exporter.savedSize(4000, 3000, EditState(output = OutputSpec(width = 1080, height = 1350)), 900, 700))
    }

    /** Names from other apps become safe file names, and only a format the name fits may replace the original. */
    @Test fun savedNamesAndFormats() {
        assertEquals("IMG_1", Images.baseName("IMG_1.jpg"))
        assertEquals("_.._databases_x", Images.baseName("../../databases/x.png"))
        assertEquals("Photo", Images.baseName(".png"))
        assertEquals(59, Images.baseName("a".repeat(59) + "😀.jpg").length) // no half of a sign
        assertTrue(SaveFormat.Jpeg.holds("image/jpeg") && SaveFormat.Jpeg.holds("image/jpg") && SaveFormat.Png.holds("image/PNG") && SaveFormat.Heif.holds("image/heif"))
        for (m in listOf("image/x-adobe-dng", "image/gif", "image/bmp", "image/*", null)) assertTrue("$m", SaveFormat.entries.none { it.holds(m) })
    }

    /** Every look drawn once, as contact sheets for review in app/build/engine-previews. */
    @Test fun writeContactSheets() {
        val out = File("build/engine-previews").apply { mkdirs() }
        sheet(File(out, "filters.png"), Filters.all.map { it.name to EditState(filter = FilterChoice(it.id)) })
        val looks = listOf(
            "Original" to EditState(),
            "Auto" to EditState(adjust = AutoEnhance.suggest(photo, w, h)),
            "Exposure +" to EditState(adjust = Adjustments(exposure = 0.35f)),
            "Contrast +" to EditState(adjust = Adjustments(contrast = 0.6f)),
            "Highlights −" to EditState(adjust = Adjustments(highlights = -0.8f)),
            "Shadows +" to EditState(adjust = Adjustments(shadows = 0.8f)),
            "Whites +" to EditState(adjust = Adjustments(whites = 0.7f)),
            "Blacks −" to EditState(adjust = Adjustments(blacks = -0.7f)),
            "Saturation +" to EditState(adjust = Adjustments(saturation = 0.6f)),
            "Vibrance +" to EditState(adjust = Adjustments(vibrance = 0.8f)),
            "Warmth +" to EditState(adjust = Adjustments(temperature = 0.6f)),
            "Tint +" to EditState(adjust = Adjustments(tint = 0.6f)),
            "Hue" to EditState(adjust = Adjustments(hue = 0.3f)),
            "Clarity +" to EditState(adjust = Adjustments(clarity = 0.8f)),
            "Dehaze +" to EditState(adjust = Adjustments(dehaze = 0.7f)),
            "Sharpen" to EditState(adjust = Adjustments(sharpness = 0.8f)),
            "Denoise" to EditState(adjust = Adjustments(noiseReduction = 0.8f)),
            "Vignette" to EditState(adjust = Adjustments(vignette = 0.7f)),
            "Grain" to EditState(adjust = Adjustments(grain = 0.7f)),
            "Fade" to EditState(adjust = Adjustments(fade = 0.7f)),
            "HSL blue→teal" to EditState(hsl = HslMix().with(ColorBand.Blue, HslAdjust(hue = -0.6f, saturation = 0.4f))),
            "Grading" to EditState(grading = ColorGrading(shadows = GradeTone(200f, 0.6f), highlights = GradeTone(35f, 0.5f))),
            "Levels" to EditState(levels = LevelsSet(rgb = Levels(inBlack = 0.1f, inWhite = 0.85f, gamma = 1.3f))),
            "Curves S" to EditState(curves = Curves(master = listOf(CurvePoint(0f, 0f), CurvePoint(0.25f, 0.18f), CurvePoint(0.75f, 0.84f), CurvePoint(1f, 1f)))),
        )
        sheet(File(out, "adjust.png"), looks)
        val effects = ArtEffect.entries.drop(1).map { it.label to EditState(effects = Effects(art = Art(it, it.usual))) } +
            listOf(
                "Radial blur" to EditState(effects = Effects(focus = FocusBlur(FocusMode.Radial, strength = 0.8f))),
                "Tilt-shift" to EditState(effects = Effects(focus = FocusBlur(FocusMode.Linear, cy = 0.6f, size = 0.1f, strength = 0.8f))),
            )
        sheet(File(out, "effects.png"), effects)
    }

    private fun sheet(file: File, looks: List<Pair<String, EditState>>) {
        val cols = 5
        val rows = (looks.size + cols - 1) / cols
        val img = BufferedImage(w * cols, h * rows, BufferedImage.TYPE_INT_ARGB)
        val g = img.createGraphics()
        g.font = g.font.deriveFont(maxOf(12f, h / 18f))
        for ((i, look) in looks.withIndex()) {
            val px = render(look.second)
            val x0 = (i % cols) * w; val y0 = (i / cols) * h
            img.setRGB(x0, y0, w, h, px, 0, w)
            g.color = java.awt.Color(0, 0, 0, 150); g.fillRect(x0, y0, w, g.font.size + 10)
            g.color = java.awt.Color.WHITE; g.drawString(look.first, x0 + 6, y0 + g.font.size + 2)
        }
        g.dispose()
        ImageIO.write(img, "png", file)
    }

    private fun meanLuma(px: IntArray): Int = (px.sumOf { ColorMathLuma(it).toLong() } / px.size).toInt()
    private fun ColorMathLuma(c: Int) = io.github.tanay7.photostudio.engine.ColorMath.luma(c)
}
