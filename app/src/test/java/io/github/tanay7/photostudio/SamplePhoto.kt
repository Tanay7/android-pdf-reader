package io.github.tanay7.photostudio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/**
 * A painted landscape (sunset sky, sun, two mountain ranges, a lake with reflections, a meadow with flowers and
 * pines) generated in code, so tests and the screenshots in docs/ need no photo of anyone's.
 */
object SamplePhoto {
    fun pixels(w: Int = 1200, h: Int = 800, seed: Int = 7): IntArray {
        val rnd = Random(seed)
        val px = IntArray(w * h)
        val horizon = h * 0.58f
        val sunX = w * 0.68f; val sunY = horizon - h * 0.12f; val sunR = h * 0.07f
        fun ridge(x: Float, base: Float, amp: Float, f1: Float, f2: Float, ph: Float) =
            base - amp * (0.55f * sin(x * f1 + ph) + 0.3f * sin(x * f2 + ph * 1.7f) + 0.15f * sin(x * f2 * 2.3f + ph * 0.3f))
        val trees = List(9) { Triple(rnd.nextFloat() * w, h * (0.80f + rnd.nextFloat() * 0.12f), h * (0.12f + rnd.nextFloat() * 0.1f)) }
        val flowers = List(260) { Triple(rnd.nextFloat() * w, h * (0.86f + rnd.nextFloat() * 0.14f), rnd.nextInt(4)) }
        val flowerColors = intArrayOf(0xE53935, 0xFDD835, 0xFFFFFF, 0x8E24AA)

        for (y in 0 until h) for (x in 0 until w) {
            val fx = x.toFloat(); val fy = y.toFloat()
            var r: Float; var g: Float; var b: Float
            val skyY = if (fy < horizon) fy else 2 * horizon - fy // reflection
            val t = (skyY / horizon).coerceIn(0f, 1f)
            r = lerp(40f, 255f, t * t); g = lerp(70f, 150f, t); b = lerp(150f, 110f, t)
            val dSun = hypot(fx - sunX, skyY - sunY)
            val glow = exp(-dSun / (h * 0.18f)) * 0.9f
            r += 120f * glow; g += 90f * glow; b += 40f * glow
            if (dSun < sunR) { r = 255f; g = 238f; b = 190f }
            val far = ridge(fx / w, horizon - h * 0.10f, h * 0.10f, 9f, 23f, 1.1f)
            val near = ridge(fx / w, horizon - h * 0.02f, h * 0.08f, 6f, 17f, 2.4f)
            if (skyY > far) { r = lerp(r, 120f, 0.7f); g = lerp(g, 105f, 0.7f); b = lerp(b, 150f, 0.7f) }
            if (skyY > near) { r = 55f + 15f * sin(fx * 0.05f); g = 62f; b = 92f }
            if (fy >= horizon) {
                val ripple = 0.94f + 0.06f * sin(fy * 0.45f + sin(fx * 0.03f) * 2f)
                r *= 0.72f * ripple; g *= 0.78f * ripple; b *= 0.9f * ripple
            }
            val shore = h * 0.78f + sin(fx / w * PI.toFloat() * 3f) * h * 0.02f
            if (fy > shore) {
                val k = ((fy - shore) / (h - shore)).coerceIn(0f, 1f)
                r = lerp(70f, 25f, k); g = lerp(110f, 70f, k); b = lerp(40f, 20f, k)
                r += 18f * sin(fx * 0.31f + fy * 0.2f); g += 22f * sin(fx * 0.17f - fy * 0.11f)
            }
            for ((tx, ty, th) in trees) {
                val dx = abs(fx - tx); val top = ty - th
                if (fy in top..ty && dx < (fy - top) / th * th * 0.28f) { r = 18f; g = 48f + 20f * ((fy - top) / th); b = 28f }
                if (fy in ty..(ty + th * 0.08f) && dx < th * 0.03f) { r = 60f; g = 40f; b = 25f }
            }
            px[y * w + x] = pack(r, g, b, rnd.nextFloat() * 6f - 3f)
        }
        for ((fx, fy, c) in flowers) {
            val col = flowerColors[c]
            val rad = 2 + (fy / h * 4).toInt()
            for (dy in -rad..rad) for (dx in -rad..rad) {
                if (dx * dx + dy * dy > rad * rad) continue
                val x = (fx + dx).toInt(); val y = (fy + dy).toInt()
                if (x in 0 until w && y in 0 until h) px[y * w + x] = -0x1000000 or col
            }
        }
        return px
    }

    private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t
    private fun pack(r: Float, g: Float, b: Float, n: Float): Int {
        fun c(v: Float) = max(0, min(255, (v + n).toInt()))
        return -0x1000000 or (c(r) shl 16) or (c(g) shl 8) or c(b)
    }
}
