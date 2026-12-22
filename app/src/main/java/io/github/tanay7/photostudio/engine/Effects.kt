package io.github.tanay7.photostudio.engine

import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** Bilinear sampling of a small ARGB image stretched over a picture of [fullW] × [fullH]. */
internal class SmallSampler(private val s: SmallImage, fullW: Int, private val fullH: Int) {
    private val i0 = IntArray(fullW); private val i1 = IntArray(fullW); private val fx = FloatArray(fullW)

    init {
        for (x in 0 until fullW) {
            val px = ((x + 0.5f) * s.w / fullW - 0.5f).coerceIn(0f, (s.w - 1).toFloat())
            val a = px.toInt()
            i0[x] = a; i1[x] = min(a + 1, s.w - 1); fx[x] = px - a
        }
    }

    private var r0 = 0; private var r1 = 0; private var fy = 0f

    fun row(y: Int) {
        val py = ((y + 0.5f) * s.h / fullH - 0.5f).coerceIn(0f, (s.h - 1).toFloat())
        val a = py.toInt()
        r0 = a * s.w; r1 = min(a + 1, s.h - 1) * s.w; fy = py - a
    }

    fun sample(x: Int): Int {
        val p = s.pixels
        val a = p[r0 + i0[x]]; val b = p[r0 + i1[x]]; val c = p[r1 + i0[x]]; val d = p[r1 + i1[x]]
        val f = fx[x]
        fun ch(sh: Int): Int {
            val ta = (a shr sh) and 0xFF; val tb = (b shr sh) and 0xFF; val tc = (c shr sh) and 0xFF; val td = (d shr sh) and 0xFF
            val top = ta + (tb - ta) * f
            val bot = tc + (td - tc) * f
            return (top + (bot - top) * fy + 0.5f).toInt()
        }
        return (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }
}

/** Average color of each [block]×[block] square of the picture, aligned to its top-left corner. */
internal class BlockAverages(input: PixelSource, val block: Int) {
    val gw = (input.width + block - 1) / block
    val gh = (input.height + block - 1) / block
    val avg = IntArray(gw * gh)

    init {
        val w = input.width; val h = input.height
        Parallel.forRange(gh, 2) { from, to ->
            val buf = IntArray(w * block)
            val sr = LongArray(gw); val sg = LongArray(gw); val sb = LongArray(gw); val n = IntArray(gw)
            for (by in from until to) {
                val y0 = by * block
                val rows = min(block, h - y0)
                input.read(y0, rows, buf)
                sr.fill(0); sg.fill(0); sb.fill(0); n.fill(0)
                var i = 0
                for (r in 0 until rows) for (x in 0 until w) {
                    val c = buf[i++]; val bx = x / block
                    sr[bx] += ((c shr 16) and 0xFF).toLong(); sg[bx] += ((c shr 8) and 0xFF).toLong(); sb[bx] += (c and 0xFF).toLong(); n[bx]++
                }
                for (bx in 0 until gw) {
                    val m = max(1, n[bx])
                    avg[by * gw + bx] = -0x1000000 or ((sr[bx] / m).toInt() shl 16) or ((sg[bx] / m).toInt() shl 8) or (sb[bx] / m).toInt()
                }
            }
        }
    }
}

/** Focus blur: keeps a round area or a band (tilt-shift) sharp and blurs the rest, with a soft edge between. */
class FocusPass(private val f: FocusBlur) : Pass() {
    private var blurred: SmallImage? = null

    override fun prepare(input: PixelSource, env: PassEnv) {
        val s = input.small(360)
        val r = max(1, (f.strength * 0.035f * min(s.w, s.h)).roundToInt())
        blurred = SmallImage(s.w, s.h, Blur.argb(s.pixels, s.w, s.h, r, 3))
    }

    override fun run(src: IntArray, dst: IntArray, w: Int, h: Int, y0: Int, from: Int, to: Int, env: PassEnv) {
        val sampler = SmallSampler(blurred!!, env.fullW, env.fullH)
        val md = env.minDim.toFloat()
        val cx = f.cx * env.fullW; val cy = f.cy * env.fullH
        val ang = Math.toRadians(f.angle.toDouble())
        val nx = -sin(ang).toFloat(); val ny = cos(ang).toFloat()
        val inner = f.size; val outer = f.size + max(0.01f, f.feather)
        for (yy in from until to) {
            val gy = y0 + yy
            sampler.row(gy)
            var i = yy * w
            for (x in 0 until w) {
                val t = when (f.mode) {
                    FocusMode.Radial -> ColorMath.smoothstep(inner, outer, hypot(x - cx, gy - cy) / md)
                    FocusMode.Linear -> ColorMath.smoothstep(inner, outer, kotlin.math.abs((x - cx) * nx + (gy - cy) * ny) / md)
                    FocusMode.Full -> 1f
                    FocusMode.Off -> 0f
                }
                val c = src[i]
                dst[i] = if (t <= 0.001f) c else {
                    val b = sampler.sample(x)
                    val k = (t * 256f).toInt()
                    val r = (c shr 16) and 0xFF; val g = (c shr 8) and 0xFF; val bl = c and 0xFF
                    (c and -0x1000000) or ((r + ((((b shr 16) and 0xFF) - r) * k shr 8)) shl 16) or
                        ((g + ((((b shr 8) and 0xFF) - g) * k shr 8)) shl 8) or (bl + (((b and 0xFF) - bl) * k shr 8))
                }
                i++
            }
        }
    }
}

/** The artistic effects. */
class ArtPass(private val art: Art) : Pass() {
    private var blocks: BlockAverages? = null
    private var glow: SmallImage? = null

    private fun sketchRadius(env: PassEnv) = max(1, ((0.002f + 0.008f * art.amount) * env.minDim).roundToInt())

    override fun pad(env: PassEnv): Int = when (art.effect) {
        ArtEffect.Cartoon, ArtEffect.Emboss -> 1
        ArtEffect.Sketch -> 3 * sketchRadius(env) + 1
        else -> 0
    }

    override fun prepare(input: PixelSource, env: PassEnv) {
        when (art.effect) {
            ArtEffect.Pixelate -> blocks = BlockAverages(input, max(2, ((0.006f + 0.05f * art.amount) * env.minDim).roundToInt()))
            ArtEffect.Halftone -> blocks = BlockAverages(input, max(4, ((0.008f + 0.03f * art.amount) * env.minDim).roundToInt()))
            ArtEffect.Glow -> {
                val s = input.small(360)
                val bright = IntArray(s.pixels.size) { i ->
                    val c = s.pixels[i]
                    fun sq(v: Int) = v * v / 255
                    -0x1000000 or (sq((c shr 16) and 0xFF) shl 16) or (sq((c shr 8) and 0xFF) shl 8) or sq(c and 0xFF)
                }
                glow = SmallImage(s.w, s.h, Blur.argb(bright, s.w, s.h, max(2, min(s.w, s.h) / 28), 3))
            }
            else -> Unit
        }
    }

    override fun run(src: IntArray, dst: IntArray, w: Int, h: Int, y0: Int, from: Int, to: Int, env: PassEnv) {
        when (art.effect) {
            ArtEffect.Pixelate -> pixelate(dst, w, y0, from, to, src)
            ArtEffect.Halftone -> halftone(dst, w, y0, from, to)
            ArtEffect.Sketch -> sketch(src, dst, w, h, from, to, env)
            ArtEffect.Cartoon, ArtEffect.Emboss -> edges(src, dst, w, h, from, to)
            ArtEffect.Glow -> glow(src, dst, w, y0, from, to, env)
            else -> pointEffect(src, dst, w, from, to)
        }
    }

    private fun pixelate(dst: IntArray, w: Int, y0: Int, from: Int, to: Int, src: IntArray) {
        val b = blocks!!
        for (yy in from until to) {
            val row = ((y0 + yy) / b.block) * b.gw
            var i = yy * w
            for (x in 0 until w) { dst[i] = (src[i] and -0x1000000) or (b.avg[row + x / b.block] and 0xFFFFFF); i++ }
        }
    }

    private fun halftone(dst: IntArray, w: Int, y0: Int, from: Int, to: Int) {
        val b = blocks!!
        val cell = b.block.toFloat()
        val paper = 0xFFFAF8F2.toInt()
        for (yy in from until to) {
            val gy = y0 + yy
            val by = gy / b.block
            val cy = (by + 0.5f) * cell
            var i = yy * w
            for (x in 0 until w) {
                val bx = x / b.block
                val c = b.avg[by * b.gw + bx]
                val l = ColorMath.luma(c) / 255f
                val radius = cell * 0.5f * sqrt(1f - l) * 1.4f
                val d = hypot(x + 0.5f - (bx + 0.5f) * cell, gy + 0.5f - cy)
                val cov = (radius - d + 0.5f).coerceIn(0f, 1f)
                val ink = (((c shr 16) and 0xFF) * 0.8f).toInt() shl 16 or ((((c shr 8) and 0xFF) * 0.8f).toInt() shl 8) or ((c and 0xFF) * 0.8f).toInt()
                dst[i] = if (cov <= 0f) paper else if (cov >= 1f) (-0x1000000 or ink) else mix(paper, -0x1000000 or ink, cov)
                i++
            }
        }
    }

    private fun sketch(src: IntArray, dst: IntArray, w: Int, h: Int, from: Int, to: Int, env: PassEnv) {
        val rad = sketchRadius(env)
        val pad = 3 * rad + 1
        val lo = max(0, from - pad); val hi = min(h, to + pad)
        val rows = hi - lo
        val gray = FloatArray(rows * w) { ColorMath.luma(src[lo * w + it]).toFloat() }
        val inv = FloatArray(gray.size) { 255f - gray[it] }
        val tmp = FloatArray(gray.size)
        repeat(3) { boxFloat(inv, inv, w, rows, rad, tmp) }
        for (y in from until to) {
            var o = y * w; var k = (y - lo) * w
            for (x in 0 until w) {
                val g = gray[k]
                val dodge = if (inv[k] >= 254.5f) 255f else min(255f, g * 255f / (255f - inv[k]))
                val v = ColorMath.clamp8(dodge * dodge / 255f)
                dst[o] = (src[o] and -0x1000000) or (v shl 16) or (v shl 8) or v
                o++; k++
            }
        }
    }

    private fun edges(src: IntArray, dst: IntArray, w: Int, h: Int, from: Int, to: Int) {
        // The brightness of these rows and the ones above and below, worked out once: each is read by up to eight pixels.
        val lo = max(0, from - 1); val hi = min(h, to + 1)
        val luma = IntArray((hi - lo) * w) { ColorMath.luma(src[lo * w + it]) }
        val levels = (7 - (art.amount * 3).toInt()).coerceAtLeast(3)
        val step = 255f / (levels - 1)
        for (y in from until to) {
            var o = y * w
            val up = (max(y - 1, 0) - lo) * w; val row = (y - lo) * w; val down = (min(y + 1, h - 1) - lo) * w
            for (x in 0 until w) {
                val c = src[o]
                val l = max(x - 1, 0); val r = min(x + 1, w - 1)
                if (art.effect == ArtEffect.Emboss) {
                    val e = (128 + (luma[down + r] - luma[up + l]) * (1f + 2f * art.amount)).toInt()
                    val v = ColorMath.clamp8(e)
                    dst[o] = (c and -0x1000000) or (v shl 16) or (v shl 8) or v
                } else {
                    val gx = -luma[up + l] - 2 * luma[row + l] - luma[down + l] + luma[up + r] + 2 * luma[row + r] + luma[down + r]
                    val gy = -luma[up + l] - 2 * luma[up + x] - luma[up + r] + luma[down + l] + 2 * luma[down + x] + luma[down + r]
                    val mag = sqrt((gx * gx + gy * gy).toFloat())
                    val edge = ColorMath.smoothstep(60f, 140f, mag)
                    fun q(v: Int) = ((v / step).roundToInt() * step * (1f - 0.9f * edge)).toInt().coerceIn(0, 255)
                    dst[o] = (c and -0x1000000) or (q((c shr 16) and 0xFF) shl 16) or (q((c shr 8) and 0xFF) shl 8) or q(c and 0xFF)
                }
                o++
            }
        }
    }

    private fun glow(src: IntArray, dst: IntArray, w: Int, y0: Int, from: Int, to: Int, env: PassEnv) {
        val sampler = SmallSampler(glow!!, env.fullW, env.fullH)
        val k = art.amount * 0.85f
        for (yy in from until to) {
            sampler.row(y0 + yy)
            var i = yy * w
            for (x in 0 until w) {
                val c = src[i]; val g = sampler.sample(x)
                fun scr(a: Int, b: Int) = 255 - (255 - a) * (255 - b) / 255
                val s = (scr((c shr 16) and 0xFF, (g shr 16) and 0xFF) shl 16) or (scr((c shr 8) and 0xFF, (g shr 8) and 0xFF) shl 8) or scr(c and 0xFF, g and 0xFF)
                dst[i] = mix(c, (c and -0x1000000) or s, k)
                i++
            }
        }
    }

    private fun pointEffect(src: IntArray, dst: IntArray, w: Int, from: Int, to: Int) {
        val a = art.amount
        val levels = (2 + ((1f - a) * 10f).roundToInt()).coerceAtLeast(2)
        val step = 255f / (levels - 1)
        val c1 = art.color1; val c2 = art.color2
        val thr = (255 * (1f - 0.5f * a)).toInt()
        for (y in from until to) {
            var i = y * w
            for (x in 0 until w) {
                val c = src[i]
                val r = (c shr 16) and 0xFF; val g = (c shr 8) and 0xFF; val b = c and 0xFF
                dst[i] = (c and -0x1000000) or when (art.effect) {
                    ArtEffect.Posterize -> {
                        fun q(v: Int) = ((v / step).roundToInt() * step).toInt().coerceIn(0, 255)
                        (q(r) shl 16) or (q(g) shl 8) or q(b)
                    }
                    ArtEffect.Duotone -> mix(c, mix(c1, c2, ColorMath.luma(r, g, b) / 255f), a) and 0xFFFFFF
                    ArtEffect.Invert -> mix(c, c xor 0xFFFFFF, a) and 0xFFFFFF
                    ArtEffect.Solarize -> {
                        fun s(v: Int) = if (v > thr) 255 - v else v
                        (s(r) shl 16) or (s(g) shl 8) or s(b)
                    }
                    else -> c and 0xFFFFFF
                }
                i++
            }
        }
    }

    companion object {
        fun mix(a: Int, b: Int, t: Float): Int {
            val k = (t.coerceIn(0f, 1f) * 256f).toInt()
            fun ch(s: Int): Int { val x = (a shr s) and 0xFF; val y = (b shr s) and 0xFF; return x + (((y - x) * k) shr 8) }
            return (ch(24) shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
        }
    }
}

/** Film grain: brightness noise, strongest in the midtones, sized relative to the picture so it looks the same at
 *  any resolution (a few pixels across on a full-size photo, about one on the preview). */
class GrainPass(private val amount: Float) : Pass() {
    override fun run(src: IntArray, dst: IntArray, w: Int, h: Int, y0: Int, from: Int, to: Int, env: PassEnv) {
        val cell = max(1f, env.minDim / 1100f)
        val strength = amount * 38f
        val inv = 1f / cell
        for (yy in from until to) {
            val gy = y0 + yy
            val ny = gy * inv
            val iy = ny.toInt(); val fy = ny - iy
            var i = yy * w
            for (x in 0 until w) {
                val nx = x * inv
                val ix = nx.toInt(); val fx = nx - ix
                val n = if (cell <= 1.2f) noise(x, gy) else {
                    val a = noise(ix, iy); val b = noise(ix + 1, iy); val c = noise(ix, iy + 1); val d = noise(ix + 1, iy + 1)
                    val top = a + (b - a) * fx
                    top + (c + (d - c) * fx - top) * fy
                }
                val c = src[i]
                val l = ColorMath.luma(c)
                val wgt = 1f - kotlin.math.abs(l - 128) / 170f
                val d = (n * strength * wgt).toInt()
                dst[i] = (c and -0x1000000) or (ColorMath.clamp8(((c shr 16) and 0xFF) + d) shl 16) or
                    (ColorMath.clamp8(((c shr 8) and 0xFF) + d) shl 8) or ColorMath.clamp8((c and 0xFF) + d)
                i++
            }
        }
    }

    companion object {
        /** Deterministic noise in -1..1 for a lattice point. */
        fun noise(x: Int, y: Int): Float {
            var h = x * 374761393 + y * 668265263
            h = (h xor (h ushr 13)) * 1274126177
            h = h xor (h ushr 16)
            return (h and 0xFFFF) / 32767.5f - 1f
        }
    }
}

/** Puts the passes of an edit in order, skipping every one that would change nothing. */
object Pipeline {
    /**
     * [planesFor] supplies the tone planes the color program needs, made from the input picture (the preview keeps
     * them between renders: they depend on the picture, not on the sliders).
     */
    fun passes(s: EditState, planesFor: (ColorProgram) -> TonePlanes?): List<Pass> {
        val out = ArrayList<Pass>(6)
        val a = s.adjust
        if (a.noiseReduction > 0f) out += NoisePass(a.noiseReduction)
        ColorProgram.compile(s)?.let { p -> out += ColorPass(p, planesFor(p)) }
        if (a.sharpness > 0f) out += SharpenPass(a.sharpness)
        if (s.effects.focus.active) out += FocusPass(s.effects.focus)
        if (s.effects.art.active) out += ArtPass(s.effects.art)
        val recipe = if (s.filter.isIdentity) null else Filters[s.filter.id]
        val grain = (a.grain + (recipe?.grain ?: 0f) * s.filter.intensity).coerceIn(0f, 1f)
        if (grain > 0f) out += GrainPass(grain)
        return out
    }
}
