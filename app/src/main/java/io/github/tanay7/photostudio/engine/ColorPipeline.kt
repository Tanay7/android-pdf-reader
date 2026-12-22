package io.github.tanay7.photostudio.engine

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/** Builders for the tables and matrices the color pass runs on. */
object Tone {
    /**
     * One channel's tone table: exposure and white balance in linear light (brightened, with a soft shoulder instead of
     * a hard clip; white stays white when nothing is brightened), then blacks, whites, contrast (an S-curve), brightness (midtone gamma) and fade, in display space.
     */
    fun toneLut(exposure: Float, gain: Float, blacks: Float, whites: Float, contrast: Float, brightness: Float, fade: Float): IntArray {
        val k = 2f.pow(exposure * 2f) * gain
        val gamma = 2f.pow(-brightness * 0.9f)
        return IntArray(256) { v ->
            var lin = ColorMath.toLinear[v] * k
            if (k > 1f && lin > 0.75f) {
                val soft = 0.75f + 0.25f * tanh((lin - 0.75f) / 0.25f)
                lin = min(lin, 1f).let { it + (soft - it) * min(1f, (k - 1f) * 2f) }
            }
            var x = ColorMath.linearToSrgb(lin)
            if (blacks != 0f) x += blacks * 0.3f * (1f - x).pow(4)
            if (whites != 0f) x += whites * 0.3f * x.pow(4)
            x = x.coerceIn(0f, 1f)
            if (contrast > 0f) x += (x * x * (3f - 2f * x) - x) * contrast
            else if (contrast < 0f) x = 0.5f + (x - 0.5f) * (1f + contrast * 0.55f)
            x = x.coerceIn(0f, 1f)
            if (gamma != 1f) x = x.pow(gamma)
            if (fade > 0f) x = x * (1f - 0.25f * fade) + 0.2f * fade
            (x * 255f + 0.5f).toInt().coerceIn(0, 255)
        }
    }

    /** White balance as linear gains for red, green and blue, keeping the overall brightness. */
    fun wbGains(temperature: Float, tint: Float): FloatArray {
        val r = 2f.pow(0.35f * temperature + 0.08f * tint)
        val g = 2f.pow(-0.22f * tint)
        val b = 2f.pow(-0.45f * temperature + 0.08f * tint)
        val y = 0.2126f * r + 0.7152f * g + 0.0722f * b
        return floatArrayOf(r / y, g / y, b / y)
    }

    /** Saturation (1 = unchanged) and hue rotation (degrees) as a 3×4 matrix. */
    fun satHueMatrix(s: Float, hueDeg: Float): FloatArray {
        val lr = 0.213f; val lg = 0.715f; val lb = 0.072f
        val sat = floatArrayOf(
            lr + s * (1 - lr), lg - s * lg, lb - s * lb, 0f,
            lr - s * lr, lg + s * (1 - lg), lb - s * lb, 0f,
            lr - s * lr, lg - s * lg, lb + s * (1 - lb), 0f,
        )
        if (hueDeg == 0f) return sat
        val a = Math.toRadians(hueDeg.toDouble())
        val c = cos(a).toFloat(); val n = sin(a).toFloat()
        val hue = floatArrayOf(
            lr + c * (1 - lr) + n * (-lr), lg + c * (-lg) + n * (-lg), lb + c * (-lb) + n * (1 - lb), 0f,
            lr + c * (-lr) + n * 0.143f, lg + c * (1 - lg) + n * 0.140f, lb + c * (-lb) + n * (-0.283f), 0f,
            lr + c * (-lr) + n * (-(1 - lr)), lg + c * (-lg) + n * lg, lb + c * (1 - lb) + n * lb, 0f,
        )
        return multiply(hue, sat)
    }

    /** a × b for 3×4 affine color matrices: b first, then a. */
    fun multiply(a: FloatArray, b: FloatArray): FloatArray {
        val o = FloatArray(12)
        for (r in 0..2) {
            for (c in 0..2) o[r * 4 + c] = a[r * 4] * b[c] + a[r * 4 + 1] * b[4 + c] + a[r * 4 + 2] * b[8 + c]
            o[r * 4 + 3] = a[r * 4] * b[3] + a[r * 4 + 1] * b[7] + a[r * 4 + 2] * b[11] + a[r * 4 + 3]
        }
        return o
    }

    /** A 3×4 matrix in 12-bit fixed point, offsets scaled to 8-bit values. */
    fun fixed(m: FloatArray) = IntArray(12) { if (it % 4 == 3) (m[it] * 255f * 4096f).roundToInt() else (m[it] * 4096f).roundToInt() }

    /**
     * Color grading (and filters' split toning) as offsets to add to r, g and b, by luma: shadows, midtones and
     * highlights each push toward a hue and lighten or darken, blended smoothly across the range.
     */
    fun gradingOffsets(sh: GradeTone, mid: GradeTone, hi: GradeTone, balance: Float): IntArray {
        val p = (0.5f - 0.2f * balance).coerceIn(0.2f, 0.8f)
        val tones = arrayOf(sh, mid, hi)
        val chroma = Array(3) { i ->
            val c = ColorMath.hueColor(tones[i].hue)
            val l = 0.2126f * c[0] + 0.7152f * c[1] + 0.0722f * c[2]
            floatArrayOf(c[0] - l, c[1] - l, c[2] - l)
        }
        val out = IntArray(768)
        for (v in 0..255) {
            val x = v / 255f
            val ws = (1f - ColorMath.smoothstep(0f, p, x)).let { it * it }
            val wh = ColorMath.smoothstep(p, 1f, x).let { it * it }
            val wm = (1f - ws - wh).coerceAtLeast(0f)
            val w = floatArrayOf(ws, wm, wh)
            for (ch in 0..2) {
                var o = 0f
                for (t in 0..2) {
                    if (w[t] == 0f) continue
                    o += w[t] * (tones[t].amount * 0.28f * chroma[t][ch] + tones[t].lum * 0.22f) * 255f
                }
                out[v * 3 + ch] = o.toInt()
            }
        }
        return out
    }
}

/** HSL mixer as per-hue tables (one entry per degree), blended smoothly between neighbouring color bands. */
class HslTables(@JvmField val dHue: FloatArray, @JvmField val satMul: FloatArray, @JvmField val lum: FloatArray) {
    companion object {
        fun build(mix: HslMix): HslTables? {
            if (mix.isIdentity) return null
            val bands = ColorBand.entries
            val dHue = FloatArray(360); val sat = FloatArray(360); val lum = FloatArray(360)
            for (h in 0 until 360) {
                var i = bands.size - 1
                for (k in bands.indices) if (bands[k].hue <= h) i = k
                val j = (i + 1) % bands.size
                val h0 = bands[i].hue
                var h1 = bands[j].hue
                if (h1 <= h0) h1 += 360f
                var hh = h.toFloat()
                if (hh < h0) hh += 360f
                val t = ColorMath.smoothstep(0f, 1f, (hh - h0) / (h1 - h0))
                val a = mix.bands[i]; val b = mix.bands[j]
                dHue[h] = ((1 - t) * a.hue + t * b.hue) * 30f
                sat[h] = 1f + ((1 - t) * a.saturation + t * b.saturation)
                lum[h] = ((1 - t) * a.luminance + t * b.luminance) * 0.5f
            }
            return HslTables(dHue, sat, lum)
        }
    }
}

/**
 * Low-resolution, smooth maps of the picture that local adjustments read: a broad brightness map (shadows and
 * highlights brighten or darken areas, not single pixels, which keeps local contrast), a finer one (clarity is the
 * difference to it) and a haze map with the color of the haze (dehaze, after the dark-channel prior). Made from a
 * small copy of the picture, so making them costs the same for a preview and a 50-megapixel export.
 */
class TonePlanes(val large: Plane?, val mid: Plane?, val haze: Plane?, val atmosphere: IntArray?) {
    companion object {
        fun build(src: PixelSource, large: Boolean, mid: Boolean, haze: Boolean): TonePlanes {
            if (!large && !mid && !haze) return TonePlanes(null, null, null, null)
            val s768 = src.small(768)
            val midPlane = if (mid) lumaPlane(s768, 0.012f) else null
            val s256 = if (large || haze) ArraySource(s768.pixels, s768.w, s768.h).small(256) else null
            val largePlane = if (large) lumaPlane(s256!!, 0.04f) else null
            var hazePlane: Plane? = null
            var atm: IntArray? = null
            if (haze) {
                val s = s256!!
                val n = s.w * s.h
                val dark = FloatArray(n) { i -> val c = s.pixels[i]; min((c shr 16) and 0xFF, min((c shr 8) and 0xFF, c and 0xFF)).toFloat() }
                val eroded = minFilter(dark, s.w, s.h, 3)
                // The haze color: the average of the brightest 0.5% of the dark channel.
                val count = max(1, n / 200)
                val levels = IntArray(256)
                for (v in eroded) levels[v.toInt()]++
                var least = 255; var atLeast = levels[255] // how many are at the level [least] or above
                while (atLeast < count) atLeast += levels[--least]
                var atLevel = count - (atLeast - levels[least]) // of those at the level itself, only as many as are missing
                var ar = 0L; var ag = 0L; var ab = 0L
                for (i in 0 until n) {
                    val v = eroded[i].toInt()
                    if (v < least || v == least && atLevel-- <= 0) continue
                    val c = s.pixels[i]
                    ar += (c shr 16) and 0xFF; ag += (c shr 8) and 0xFF; ab += c and 0xFF
                }
                atm = intArrayOf((ar / count).toInt(), (ag / count).toInt(), (ab / count).toInt())
                val amax = max(1, max(atm[0], max(atm[1], atm[2]))).toFloat()
                for (i in 0 until n) eroded[i] = (1f - 0.95f * eroded[i] / amax).coerceIn(0.08f, 1f)
                Blur.plane(eroded, s.w, s.h, 4)
                hazePlane = Plane(s.w, s.h, eroded)
            }
            return TonePlanes(largePlane, midPlane, hazePlane, atm)
        }

        private fun lumaPlane(s: SmallImage, radius: Float): Plane {
            val p = Blur.lumaPlane(s.pixels)
            Blur.plane(p, s.w, s.h, max(1, (min(s.w, s.h) * radius).toInt()))
            return Plane(s.w, s.h, p)
        }

        private fun minFilter(src: FloatArray, w: Int, h: Int, r: Int): FloatArray {
            val tmp = FloatArray(src.size); val out = FloatArray(src.size)
            for (y in 0 until h) for (x in 0 until w) {
                var m = 255f
                for (k in max(0, x - r)..min(w - 1, x + r)) m = min(m, src[y * w + k])
                tmp[y * w + x] = m
            }
            for (y in 0 until h) for (x in 0 until w) {
                var m = 255f
                for (k in max(0, y - r)..min(h - 1, y + r)) m = min(m, tmp[k * w + x])
                out[y * w + x] = m
            }
            return out
        }
    }
}

/** Every per-pixel tone and color step of an edit, compiled into tables. Null steps are skipped. */
class ColorProgram private constructor(
    @JvmField val filter: FilterStage?,
    @JvmField val filterK: Int,
    @JvmField val toneR: IntArray?,
    @JvmField val toneG: IntArray?,
    @JvmField val toneB: IntArray?,
    @JvmField val localGain: FloatArray?,
    @JvmField val clarity: Float,
    @JvmField val dehaze: Float,
    @JvmField val matrix: IntArray?,
    @JvmField val vibrance: Float,
    @JvmField val hsl: HslTables?,
    @JvmField val grading: IntArray?,
    @JvmField val finR: IntArray?,
    @JvmField val finG: IntArray?,
    @JvmField val finB: IntArray?,
    @JvmField val vignette: Float,
) {
    val needsLarge: Boolean get() = localGain != null
    val needsMid: Boolean get() = clarity != 0f
    val needsHaze: Boolean get() = dehaze != 0f

    companion object {
        fun compile(s: EditState): ColorProgram? {
            val a = s.adjust
            val recipe = if (s.filter.isIdentity) null else Filters[s.filter.id]
            val fk = (s.filter.intensity.coerceIn(0f, 1f) * 256f).toInt()

            val toneIdentity = a.exposure == 0f && a.temperature == 0f && a.tint == 0f && a.blacks == 0f && a.whites == 0f &&
                a.contrast == 0f && a.brightness == 0f && a.fade == 0f
            var tr: IntArray? = null; var tg: IntArray? = null; var tb: IntArray? = null
            if (!toneIdentity) {
                val g = Tone.wbGains(a.temperature, a.tint)
                tr = Tone.toneLut(a.exposure, g[0], a.blacks, a.whites, a.contrast, a.brightness, a.fade)
                tg = Tone.toneLut(a.exposure, g[1], a.blacks, a.whites, a.contrast, a.brightness, a.fade)
                tb = Tone.toneLut(a.exposure, g[2], a.blacks, a.whites, a.contrast, a.brightness, a.fade)
            }

            val local = if (a.shadows != 0f || a.highlights != 0f) FloatArray(256) { v ->
                val x = v / 255f
                val ms = 1f - ColorMath.smoothstep(0.05f, 0.6f, x)
                val mh = ColorMath.smoothstep(0.45f, 0.95f, x)
                val ev = a.shadows * (if (a.shadows > 0f) 1.4f else 0.9f) * ms + a.highlights * (if (a.highlights < 0f) 1.3f else 0.7f) * mh
                2f.pow(ev)
            } else null

            val matrix = if (a.saturation != 0f || a.hue != 0f) Tone.fixed(Tone.satHueMatrix(1f + a.saturation, a.hue * 180f)) else null
            val grading = if (s.grading.isIdentity) null else Tone.gradingOffsets(s.grading.shadows, s.grading.midtones, s.grading.highlights, s.grading.balance)

            var fr: IntArray? = null; var fg: IntArray? = null; var fb: IntArray? = null
            if (!s.levels.isIdentity || !s.curves.isIdentity) {
                val lv = s.levels
                val rgbL = ToneCurves.levels(lv.rgb)
                val master = ToneCurves.lut(s.curves.master)
                fun chan(l: Levels, c: List<CurvePoint>) =
                    ToneCurves.compose(ToneCurves.compose(ToneCurves.compose(ToneCurves.levels(l), rgbL), ToneCurves.lut(c)), master)
                fr = chan(lv.red, s.curves.red); fg = chan(lv.green, s.curves.green); fb = chan(lv.blue, s.curves.blue)
            }
            val vignette = (a.vignette + (recipe?.vignette ?: 0f) * fk / 256f).coerceIn(-1f, 1f)

            val p = ColorProgram(
                filter = recipe?.stage, filterK = fk,
                toneR = tr, toneG = tg, toneB = tb,
                localGain = local, clarity = a.clarity, dehaze = a.dehaze,
                matrix = matrix, vibrance = a.vibrance, hsl = HslTables.build(s.hsl), grading = grading,
                finR = fr, finG = fg, finB = fb, vignette = vignette,
            )
            return if (p.isIdentity) null else p
        }
    }

    private val isIdentity: Boolean
        get() = filter == null && toneR == null && localGain == null && clarity == 0f && dehaze == 0f && matrix == null &&
            vibrance == 0f && hsl == null && grading == null && finR == null && vignette == 0f
}

/** The per-pixel pass: filter, tone, local tone, clarity, dehaze, color, HSL, grading, levels and curves, vignette. */
class ColorPass(private val p: ColorProgram, private val planes: TonePlanes?) : Pass() {
    override fun run(src: IntArray, dst: IntArray, w: Int, h: Int, y0: Int, from: Int, to: Int, env: PassEnv) {
        val fullW = env.fullW; val fullH = env.fullH
        val f = p.filter; val fk = p.filterK
        val tR = p.toneR; val tG = p.toneG; val tB = p.toneB
        val gainLut = p.localGain
        val large = if (gainLut != null) planes?.large else null
        val clarity = p.clarity
        val mid = if (clarity != 0f) planes?.mid else null
        val dehaze = p.dehaze
        val haze = if (dehaze != 0f) planes?.haze else null
        val atm = planes?.atmosphere
        val m = p.matrix
        val vib = p.vibrance
        val hsl = p.hsl
        val gr = p.grading
        val fR = p.finR; val fG = p.finG; val fB = p.finB
        val vig = p.vignette
        val toLin = ColorMath.toLinear

        val largeCols = large?.columns(fullW)
        val midCols = mid?.columns(fullW)
        val hazeCols = haze?.columns(fullW)
        val rows = IntArray(2)
        val hsv = FloatArray(3)
        // Vignette: elliptical, following the picture's shape; squared distances per column, and a table over d².
        val vx = if (vig != 0f) FloatArray(w) { x -> val n = (x + 0.5f - fullW / 2f) / (fullW / 2f); n * n } else null
        val vigLut = if (vig != 0f) FloatArray(1025) { i -> ColorMath.smoothstep(0.3f, 1.25f, sqrt(i / 1024f * 2f)) * 0.85f * abs(vig) } else null
        // Clarity is the difference between a pixel's luma and its neighbourhood's; the neighbourhood map is of the
        // original picture, so it goes through the same tone table first.
        val lumaMap = tG ?: ToneCurves.identity()

        for (yy in from until to) {
            val gy = y0 + yy
            val lf = if (large != null) large.rowOffsets(gy, fullH, rows) else 0f
            val l0 = rows[0]; val l1 = rows[1]
            val mf = if (mid != null) mid.rowOffsets(gy, fullH, rows) else 0f
            val m0 = rows[0]; val m1 = rows[1]
            val hf = if (haze != null) haze.rowOffsets(gy, fullH, rows) else 0f
            val h0 = rows[0]; val h1 = rows[1]
            val vy = if (vig != 0f) ((gy + 0.5f - fullH / 2f) / (fullH / 2f)).let { it * it } else 0f
            var i = yy * w
            for (x in 0 until w) {
                val c = src[i]
                val a = c ushr 24
                var r = (c shr 16) and 0xFF
                var g = (c shr 8) and 0xFF
                var b = c and 0xFF

                if (f != null) {
                    var fr = r; var fg = g; var fb = b
                    val mono = f.mono
                    if (mono != null) { val l = (fr * mono[0] + fg * mono[1] + fb * mono[2] + 2048) shr 12; fr = l; fg = l; fb = l }
                    val fm = f.matrix
                    if (fm != null) {
                        val nr = (fm[0] * fr + fm[1] * fg + fm[2] * fb + fm[3] + 2048) shr 12
                        val ng = (fm[4] * fr + fm[5] * fg + fm[6] * fb + fm[7] + 2048) shr 12
                        val nb = (fm[8] * fr + fm[9] * fg + fm[10] * fb + fm[11] + 2048) shr 12
                        fr = ColorMath.clamp8(nr); fg = ColorMath.clamp8(ng); fb = ColorMath.clamp8(nb)
                    }
                    fr = f.lutR[fr]; fg = f.lutG[fg]; fb = f.lutB[fb]
                    val sp = f.split
                    if (sp != null) {
                        val l = ColorMath.luma(fr, fg, fb) * 3
                        fr = ColorMath.clamp8(fr + sp[l]); fg = ColorMath.clamp8(fg + sp[l + 1]); fb = ColorMath.clamp8(fb + sp[l + 2])
                    }
                    r += ((fr - r) * fk) shr 8; g += ((fg - g) * fk) shr 8; b += ((fb - b) * fk) shr 8
                }

                if (tR != null) { r = tR[r]; g = tG!![g]; b = tB!![b] }

                if (haze != null && atm != null) {
                    val t = haze.sample(hazeCols!!, x, h0, h1, hf)
                    if (dehaze > 0f) {
                        val tt = max(0.25f, 1f - dehaze * 0.9f * (1f - t))
                        r = ColorMath.clamp8((r - atm[0]) / tt + atm[0])
                        g = ColorMath.clamp8((g - atm[1]) / tt + atm[1])
                        b = ColorMath.clamp8((b - atm[2]) / tt + atm[2])
                    } else {
                        val k = -dehaze * 0.55f * (1.2f - t)
                        r = ColorMath.clamp8(r + (atm[0] - r) * k)
                        g = ColorMath.clamp8(g + (atm[1] - g) * k)
                        b = ColorMath.clamp8(b + (atm[2] - b) * k)
                    }
                }

                if (large != null) {
                    val lb = large.sample(largeCols!!, x, l0, l1, lf).toInt().coerceIn(0, 255)
                    val gain = gainLut!![lb]
                    if (gain != 1f) {
                        r = ColorMath.encode(toLin[r] * gain)
                        g = ColorMath.encode(toLin[g] * gain)
                        b = ColorMath.encode(toLin[b] * gain)
                    }
                }

                if (mid != null) {
                    val l = ColorMath.luma(r, g, b)
                    val lb = lumaMap[mid.sample(midCols!!, x, m0, m1, mf).toInt().coerceIn(0, 255)]
                    val xl = l / 255f
                    val d = ((l - lb) * clarity * 1.1f * (4f * xl * (1f - xl) + 0.15f)).toInt()
                    r = ColorMath.clamp8(r + d); g = ColorMath.clamp8(g + d); b = ColorMath.clamp8(b + d)
                }

                if (m != null) {
                    val nr = (m[0] * r + m[1] * g + m[2] * b + 2048) shr 12
                    val ng = (m[4] * r + m[5] * g + m[6] * b + 2048) shr 12
                    val nb = (m[8] * r + m[9] * g + m[10] * b + 2048) shr 12
                    r = ColorMath.clamp8(nr); g = ColorMath.clamp8(ng); b = ColorMath.clamp8(nb)
                }

                if (vib != 0f) {
                    val mx = max(r, max(g, b)); val mn = min(r, min(g, b))
                    val s = (mx - mn) / 255f
                    var k = vib * (1f - s) * (1f - s)
                    if (vib > 0f && r >= g && g >= b) k *= 0.6f // keep skin tones natural
                    val l = ColorMath.luma(r, g, b)
                    r = ColorMath.clamp8(l + (r - l) * (1f + k)); g = ColorMath.clamp8(l + (g - l) * (1f + k)); b = ColorMath.clamp8(l + (b - l) * (1f + k))
                }

                if (hsl != null) {
                    ColorMath.rgbToHsv(r, g, b, hsv)
                    if (hsv[1] > 0.004f) {
                        val hi = hsv[0].toInt().let { if (it >= 360) 0 else it }
                        val s = (hsv[1] * hsl.satMul[hi]).coerceIn(0f, 1f)
                        val v = (hsv[2] * (1f + hsl.lum[hi] * hsv[1])).coerceIn(0f, 1f)
                        val rgb = ColorMath.hsvToRgb(hsv[0] + hsl.dHue[hi], s, v)
                        r = (rgb shr 16) and 0xFF; g = (rgb shr 8) and 0xFF; b = rgb and 0xFF
                    }
                }

                if (gr != null) {
                    val l = ColorMath.luma(r, g, b) * 3
                    r = ColorMath.clamp8(r + gr[l]); g = ColorMath.clamp8(g + gr[l + 1]); b = ColorMath.clamp8(b + gr[l + 2])
                }

                if (fR != null) { r = fR[r]; g = fG!![g]; b = fB!![b] }

                if (vigLut != null) {
                    val d2 = vx!![x] + vy
                    val k = vigLut[min(1024, (d2 * 512f).toInt())]
                    if (vig > 0f) {
                        val mul = 1f - k
                        r = (r * mul).toInt(); g = (g * mul).toInt(); b = (b * mul).toInt()
                    } else {
                        r += ((255 - r) * k).toInt(); g += ((255 - g) * k).toInt(); b += ((255 - b) * k).toInt()
                    }
                }

                dst[i] = (a shl 24) or (r shl 16) or (g shl 8) or b
                i++
            }
        }
    }
}
