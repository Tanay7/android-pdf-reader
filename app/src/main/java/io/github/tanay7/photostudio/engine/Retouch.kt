package io.github.tanay7.photostudio.engine

import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * The retouch brushes (Photoshop's spot healing brush, clone stamp, blur, mosaic, dodge and burn, red-eye, and skin
 * smoothing), applied to the original pixels.
 *
 * Spot heal copies a patch from beside the blemish and blends it in "seamlessly": the difference between the patch's
 * surroundings and the blemish's is spread smoothly over the patch (a membrane, i.e. the harmonic interpolation behind
 * Poisson cloning), so the patch takes on the brightness and color around the blemish while keeping its own texture.
 */
object Retouch {
    /** A stroke in pixels of the picture it is applied to. */
    class Px(val tool: RetouchTool, val pts: FloatArray, val radius: Float, val hardness: Float, val strength: Float, val dx: Float, val dy: Float)

    fun toPixels(s: RetouchStroke, w: Int, h: Int): Px {
        val md = min(w, h)
        val pts = FloatArray(s.points.size) { if (it % 2 == 0) s.points[it] * w else s.points[it] * h }
        return Px(s.tool, pts, max(1f, s.radius * md), s.hardness, s.strength, s.dx * w, s.dy * h)
    }

    /** Moves a pixel stroke into a region whose top-left is (ox, oy). */
    fun Px.offset(ox: Int, oy: Int) = Px(tool, FloatArray(pts.size) { if (it % 2 == 0) pts[it] - ox else pts[it] - oy }, radius, hardness, strength, dx, dy)

    /** The box the stroke changes: left, top, right, bottom (exclusive), clipped to w × h. */
    fun bounds(p: Px, w: Int, h: Int, margin: Int = 0): IntArray {
        var l = Float.MAX_VALUE; var t = Float.MAX_VALUE; var r = -Float.MAX_VALUE; var b = -Float.MAX_VALUE
        for (i in p.pts.indices step 2) { l = min(l, p.pts[i]); r = max(r, p.pts[i]); t = min(t, p.pts[i + 1]); b = max(b, p.pts[i + 1]) }
        val e = p.radius + 1 + margin
        return intArrayOf(
            floor(l - e).toInt().coerceIn(0, w), floor(t - e).toInt().coerceIn(0, h),
            ceil(r + e).toInt().coerceIn(0, w), ceil(b + e).toInt().coerceIn(0, h),
        )
    }

    /** Extra pixels around the stroke a tool reads. */
    private fun margin(p: Px): Int = when (p.tool) {
        RetouchTool.Heal -> max(6, (p.radius * 0.5f).toInt())
        RetouchTool.Blur -> 3 * blurRadius(p) + 2
        RetouchTool.Smooth -> 2 * smoothRadius(p) + 2
        RetouchTool.Mosaic -> mosaicBlock(p) + 1
        else -> 0
    }

    /** The region of the picture a stroke reads (its box with margin, plus where clone and heal copy from). */
    fun readBounds(p: Px, w: Int, h: Int): IntArray {
        val b = bounds(p, w, h, margin(p))
        if (!p.tool.usesSource && p.tool != RetouchTool.Heal) return b
        val dx = p.dx.roundToInt(); val dy = p.dy.roundToInt()
        return intArrayOf(
            min(b[0], (b[0] + dx).coerceIn(0, w)), min(b[1], (b[1] + dy).coerceIn(0, h)),
            max(b[2], (b[2] + dx).coerceIn(0, w)), max(b[3], (b[3] + dy).coerceIn(0, h)),
        )
    }

    private fun blurRadius(p: Px) = max(2, (p.radius * 0.22f).roundToInt())
    private fun smoothRadius(p: Px) = max(2, (p.radius * 0.12f).roundToInt())
    private fun mosaicBlock(p: Px) = max(4, (p.radius * 0.35f).roundToInt())

    /** The brush's coverage (0..1) over [box], from soft dabs along the stroke. */
    fun mask(p: Px, box: IntArray): FloatArray {
        val bw = box[2] - box[0]; val bh = box[3] - box[1]
        val m = FloatArray(max(0, bw * bh))
        if (bw <= 0 || bh <= 0) return m
        val r = p.radius
        val inner = r * p.hardness.coerceIn(0f, 0.97f)
        fun stamp(cx: Float, cy: Float) {
            val y0 = max(box[1], floor(cy - r).toInt()); val y1 = min(box[3] - 1, ceil(cy + r).toInt())
            val x0 = max(box[0], floor(cx - r).toInt()); val x1 = min(box[2] - 1, ceil(cx + r).toInt())
            for (y in y0..y1) for (x in x0..x1) {
                val d = hypot(x + 0.5f - cx, y + 0.5f - cy)
                if (d >= r) continue
                val v = if (d <= inner) 1f else 1f - ColorMath.smoothstep(inner, r, d)
                val i = (y - box[1]) * bw + (x - box[0])
                if (v > m[i]) m[i] = v
            }
        }
        val pts = p.pts
        stamp(pts[0], pts[1])
        val spacing = max(1f, r * 0.25f)
        for (i in 2 until pts.size step 2) {
            val ax = pts[i - 2]; val ay = pts[i - 1]; val bx = pts[i]; val by = pts[i + 1]
            val len = hypot(bx - ax, by - ay)
            val n = max(1, (len / spacing).toInt())
            for (k in 1..n) { val t = k / n.toFloat(); stamp(ax + (bx - ax) * t, ay + (by - ay) * t) }
        }
        return m
    }

    /** Applies the stroke to [img] (w × h) in place. */
    fun apply(img: IntArray, w: Int, h: Int, p: Px) {
        val box = bounds(p, w, h)
        val bw = box[2] - box[0]; val bh = box[3] - box[1]
        if (bw <= 0 || bh <= 0) return
        val m = mask(p, box)
        when (p.tool) {
            RetouchTool.Clone -> copyFrom(img, w, h, p, box, m, heal = false)
            RetouchTool.Heal -> copyFrom(img, w, h, p, box, m, heal = true)
            RetouchTool.Blur -> filtered(img, w, h, p, box, m) { reg, rw, rh -> Blur.argbRegion(reg, rw, rh, blurRadius(p)) }
            RetouchTool.Smooth -> filtered(img, w, h, p, box, m) { reg, rw, rh -> guidedSmooth(reg, rw, rh, smoothRadius(p), (10f + 26f * p.strength).pow(2)) }
            RetouchTool.Mosaic -> mosaic(img, w, h, p, box, m)
            RetouchTool.Dodge, RetouchTool.Burn -> dodgeBurn(img, w, p, box, m)
            RetouchTool.RedEye -> redEye(img, w, p, box, m)
        }
    }

    private fun blendInto(img: IntArray, w: Int, box: IntArray, m: FloatArray, strength: Float, source: (x: Int, y: Int) -> Int) {
        val bw = box[2] - box[0]
        for (y in box[1] until box[3]) for (x in box[0] until box[2]) {
            val k = m[(y - box[1]) * bw + (x - box[0])] * strength
            if (k <= 0.002f) continue
            val i = y * w + x
            img[i] = ArtPass.mix(img[i], source(x, y), k) or (img[i] and -0x1000000)
        }
    }

    private fun copyFrom(img: IntArray, w: Int, h: Int, p: Px, box: IntArray, m: FloatArray, heal: Boolean) {
        val dx = p.dx.roundToInt(); val dy = p.dy.roundToInt()
        val bw = box[2] - box[0]; val bh = box[3] - box[1]
        // Read the patch before changing anything: it may overlap the area being painted.
        val patch = IntArray(bw * bh) { i -> img[(box[1] + i / bw + dy).coerceIn(0, h - 1) * w + (box[0] + i % bw + dx).coerceIn(0, w - 1)] }
        if (!heal) {
            blendInto(img, w, box, m, p.strength) { x, y -> patch[(y - box[1]) * bw + (x - box[0])] }
            return
        }
        // Heal: a ring of untouched pixels around the stroke fixes the membrane's edge values.
        val ring = max(3, (p.radius * 0.35f).roundToInt())
        val ob = bounds(p, w, h, ring)
        val ow = ob[2] - ob[0]; val oh = ob[3] - ob[1]
        val om = mask(p, ob)
        val membrane = membrane(img, w, h, ob, om, dx, dy)
        val ox = box[0] - ob[0]; val oy = box[1] - ob[1]
        blendInto(img, w, box, m, p.strength) { x, y ->
            val s = patch[(y - box[1]) * bw + (x - box[0])]
            val mi = ((y - box[1] + oy) * ow + (x - box[0] + ox)) * 3
            if (mi < 0 || mi + 2 >= membrane.size || oh <= 0) s
            else (s and -0x1000000) or (ColorMath.clamp8(((s shr 16) and 0xFF) + membrane[mi]) shl 16) or
                (ColorMath.clamp8(((s shr 8) and 0xFF) + membrane[mi + 1]) shl 8) or ColorMath.clamp8((s and 0xFF) + membrane[mi + 2])
        }
    }

    /**
     * The smooth correction (r, g, b per pixel of [box]) that matches the copied patch to the destination's edge:
     * fixed to (destination − patch) outside the stroke, harmonic (relaxed to the average of its neighbours) inside.
     * Solved on a coarse grid with over-relaxed Gauss–Seidel, then interpolated back up: the result is smooth anyway.
     */
    private fun membrane(img: IntArray, w: Int, h: Int, box: IntArray, m: FloatArray, dx: Int, dy: Int): FloatArray {
        val bw = box[2] - box[0]; val bh = box[3] - box[1]
        val f = max(1, ceil(max(bw, bh) / 48f).toInt())
        val gw = (bw + f - 1) / f; val gh = (bh + f - 1) / f
        val fixed = BooleanArray(gw * gh) { true }
        val sum = Array(3) { FloatArray(gw * gh) }
        val cnt = IntArray(gw * gh)
        for (y in 0 until bh) for (x in 0 until bw) {
            val ci = (y / f) * gw + x / f
            if (m[y * bw + x] > 0.001f) { fixed[ci] = false; continue }
            val d = img[(box[1] + y) * w + box[0] + x]
            val s = img[(box[1] + y + dy).coerceIn(0, h - 1) * w + (box[0] + x + dx).coerceIn(0, w - 1)]
            sum[0][ci] += ((d shr 16) and 0xFF) - ((s shr 16) and 0xFF).toFloat()
            sum[1][ci] += ((d shr 8) and 0xFF) - ((s shr 8) and 0xFF).toFloat()
            sum[2][ci] += (d and 0xFF) - (s and 0xFF).toFloat()
            cnt[ci]++
        }
        val grid = Array(3) { FloatArray(gw * gh) }
        for (ch in 0..2) {
            var mean = 0f; var n = 0
            for (i in 0 until gw * gh) if (fixed[i] && cnt[i] > 0) { grid[ch][i] = sum[ch][i] / cnt[i]; mean += grid[ch][i]; n++ }
            if (n > 0) mean /= n
            for (i in 0 until gw * gh) if (!fixed[i] || cnt[i] == 0) { fixed[i] = false; grid[ch][i] = mean }
        }
        // Cells on the box edge stay fixed (at the mean if nothing was there), so the solve is bounded.
        val g = grid
        repeat(400) {
            for (y in 0 until gh) for (x in 0 until gw) {
                val i = y * gw + x
                if (fixed[i] || x == 0 || y == 0 || x == gw - 1 || y == gh - 1) continue
                for (ch in 0..2) {
                    val a = g[ch]
                    val avg = (a[i - 1] + a[i + 1] + a[i - gw] + a[i + gw]) * 0.25f
                    a[i] += 1.85f * (avg - a[i])
                }
            }
        }
        val out = FloatArray(bw * bh * 3)
        for (y in 0 until bh) {
            val gy = ((y + 0.5f) / f - 0.5f).coerceIn(0f, (gh - 1).toFloat())
            val y0 = gy.toInt(); val y1 = min(y0 + 1, gh - 1); val fy = gy - y0
            for (x in 0 until bw) {
                val gx = ((x + 0.5f) / f - 0.5f).coerceIn(0f, (gw - 1).toFloat())
                val x0 = gx.toInt(); val x1 = min(x0 + 1, gw - 1); val fx = gx - x0
                for (ch in 0..2) {
                    val a = g[ch]
                    val top = a[y0 * gw + x0] + (a[y0 * gw + x1] - a[y0 * gw + x0]) * fx
                    val bot = a[y1 * gw + x0] + (a[y1 * gw + x1] - a[y1 * gw + x0]) * fx
                    out[(y * bw + x) * 3 + ch] = top + (bot - top) * fy
                }
            }
        }
        return out
    }

    private inline fun filtered(img: IntArray, w: Int, h: Int, p: Px, box: IntArray, m: FloatArray, filter: (IntArray, Int, Int) -> Unit) {
        val mg = margin(p)
        val rb = intArrayOf(max(0, box[0] - mg), max(0, box[1] - mg), min(w, box[2] + mg), min(h, box[3] + mg))
        val rw = rb[2] - rb[0]; val rh = rb[3] - rb[1]
        val reg = IntArray(rw * rh) { i -> img[(rb[1] + i / rw) * w + rb[0] + i % rw] }
        filter(reg, rw, rh)
        blendInto(img, w, box, m, p.strength) { x, y -> reg[(y - rb[1]) * rw + (x - rb[0])] }
    }

    private fun mosaic(img: IntArray, w: Int, h: Int, p: Px, box: IntArray, m: FloatArray) {
        val bs = mosaicBlock(p)
        val bx0 = box[0] / bs; val by0 = box[1] / bs
        val bx1 = (box[2] - 1) / bs; val by1 = (box[3] - 1) / bs
        val gw = bx1 - bx0 + 1
        val avg = IntArray(gw * (by1 - by0 + 1))
        for (by in by0..by1) for (bx in bx0..bx1) {
            var r = 0L; var g = 0L; var b = 0L; var n = 0
            for (y in by * bs until min(h, (by + 1) * bs)) for (x in bx * bs until min(w, (bx + 1) * bs)) {
                val c = img[y * w + x]; r += (c shr 16) and 0xFF; g += (c shr 8) and 0xFF; b += c and 0xFF; n++
            }
            n = max(1, n)
            avg[(by - by0) * gw + bx - bx0] = -0x1000000 or ((r / n).toInt() shl 16) or ((g / n).toInt() shl 8) or (b / n).toInt()
        }
        val hard = FloatArray(m.size) { if (m[it] > 0.35f) 1f else 0f }
        blendInto(img, w, box, hard, p.strength) { x, y -> avg[(y / bs - by0) * gw + x / bs - bx0] }
    }

    private fun dodgeBurn(img: IntArray, w: Int, p: Px, box: IntArray, m: FloatArray) {
        val sign = if (p.tool == RetouchTool.Dodge) 1f else -1f
        val bw = box[2] - box[0]
        val lin = ColorMath.toLinear
        for (y in box[1] until box[3]) for (x in box[0] until box[2]) {
            val k = m[(y - box[1]) * bw + (x - box[0])]
            if (k <= 0.002f) continue
            val gain = 2f.pow(sign * 0.75f * p.strength * k)
            val i = y * w + x
            val c = img[i]
            img[i] = (c and -0x1000000) or (ColorMath.encode(lin[(c shr 16) and 0xFF] * gain) shl 16) or
                (ColorMath.encode(lin[(c shr 8) and 0xFF] * gain) shl 8) or ColorMath.encode(lin[c and 0xFF] * gain)
        }
    }

    private fun redEye(img: IntArray, w: Int, p: Px, box: IntArray, m: FloatArray) {
        val bw = box[2] - box[0]
        for (y in box[1] until box[3]) for (x in box[0] until box[2]) {
            val k = m[(y - box[1]) * bw + (x - box[0])] * p.strength
            if (k <= 0.002f) continue
            val i = y * w + x
            val c = img[i]
            val r = (c shr 16) and 0xFF; val g = (c shr 8) and 0xFF; val b = c and 0xFF
            if (r > 50 && r > 1.3f * max(g, b)) {
                val nr = ((g + b) / 2 * 0.9f).toInt()
                img[i] = (c and -0x1000000) or ((r + ((nr - r) * k).toInt()) shl 16) or (((g * (1f - 0.1f * k)).toInt()) shl 8) or (b * (1f - 0.1f * k)).toInt()
            }
        }
    }

    /** Edge-preserving smoothing of each channel by itself (guided filter), for the skin brush. */
    private fun guidedSmooth(px: IntArray, w: Int, h: Int, r: Int, eps: Float) {
        val n = w * h
        val ch = Array(3) { c -> FloatArray(n) { ((px[it] shr (16 - 8 * c)) and 0xFF).toFloat() } }
        val tmp = FloatArray(n); val mI = FloatArray(n); val mII = FloatArray(n); val sq = FloatArray(n)
        for (c in 0..2) {
            val I = ch[c]
            boxFloat(I, mI, w, h, r, tmp)
            for (k in 0 until n) sq[k] = I[k] * I[k]
            boxFloat(sq, mII, w, h, r, tmp)
            for (k in 0 until n) {
                val v = mII[k] - mI[k] * mI[k]
                val a = v / (v + eps)
                sq[k] = a; mII[k] = mI[k] * (1f - a)
            }
            boxFloat(sq, mI, w, h, r, tmp)
            boxFloat(mII, sq, w, h, r, tmp)
            for (k in 0 until n) I[k] = mI[k] * I[k] + sq[k]
        }
        for (k in 0 until n) px[k] = (px[k] and -0x1000000) or (ColorMath.clamp8(ch[0][k]) shl 16) or (ColorMath.clamp8(ch[1][k]) shl 8) or ColorMath.clamp8(ch[2][k])
    }

    /**
     * Where spot heal should copy from: of 64 places around the stroke (16 directions, 4 distances), the one whose
     * surroundings best match the stroke's surroundings (least squared difference over a ring around the stroke).
     * Returns (dx, dy) in pixels.
     */
    fun findHealSource(img: IntArray, w: Int, h: Int, p: Px): Pair<Float, Float> {
        val ring = max(3, (p.radius * 0.35f).roundToInt())
        val box = bounds(p, w, h, ring)
        val bw = box[2] - box[0]; val bh = box[3] - box[1]
        if (bw <= 0 || bh <= 0) return 0f to 0f
        val m = mask(p, box)
        val ringIdx = ArrayList<Int>()
        for (y in 0 until bh step 2) for (x in 0 until bw step 2) if (m[y * bw + x] == 0f) ringIdx += y * bw + x
        val size = max(box[2] - box[0] - 2 * ring, box[3] - box[1] - 2 * ring).coerceAtLeast(4).toFloat()
        var best = Float.MAX_VALUE
        var bestD = 0f to 0f
        for (dist in floatArrayOf(1.15f, 1.6f, 2.2f, 3.0f)) for (k in 0 until 16) {
            val a = k * Math.PI / 8
            val dx = (cos(a) * dist * size).roundToInt(); val dy = (sin(a) * dist * size).roundToInt()
            if (box[0] + dx < 0 || box[1] + dy < 0 || box[2] + dx > w || box[3] + dy > h) continue
            var cost = 0f
            for (i in ringIdx) {
                val x = box[0] + i % bw; val y = box[1] + i / bw
                val c1 = img[y * w + x]; val c2 = img[(y + dy) * w + x + dx]
                val dr = ((c1 shr 16) and 0xFF) - ((c2 shr 16) and 0xFF)
                val dg = ((c1 shr 8) and 0xFF) - ((c2 shr 8) and 0xFF)
                val db = (c1 and 0xFF) - (c2 and 0xFF)
                cost += (dr * dr + dg * dg + db * db).toFloat()
            }
            cost = cost / max(1, ringIdx.size) * (1f + 0.08f * dist)
            if (cost < best) { best = cost; bestD = dx.toFloat() to dy.toFloat() }
        }
        if (best == Float.MAX_VALUE) {
            // Too close to every edge for a full search: take the side with the most room.
            val dx = if (box[0] > w - box[2]) -size else size
            return dx * 1.2f to 0f
        }
        return bestD
    }
}
