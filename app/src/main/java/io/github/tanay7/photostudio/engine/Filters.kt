package io.github.tanay7.photostudio.engine

import kotlin.math.roundToInt

/**
 * A filter look, written as the same tone and color moves the Adjust tools make, plus optional channel mixing
 * (classic color-matrix looks) and split toning. A recipe compiles once into a [FilterStage]: three lookup tables,
 * one matrix and one tint table, so a filter costs a few table reads per pixel whatever it does.
 */
class FilterRecipe(
    val id: String,
    val name: String,
    val exposure: Float = 0f,
    val contrast: Float = 0f,
    val brightness: Float = 0f,
    val saturation: Float = 0f,
    val temperature: Float = 0f,
    val tint: Float = 0f,
    val fade: Float = 0f,
    val blacks: Float = 0f,
    val whites: Float = 0f,
    val hue: Float = 0f,
    /** Weights of red, green and blue in a black-and-white conversion. */
    val mono: FloatArray? = null,
    /** 3×4 color matrix: rows of r, g, b weights and an offset (0..1). */
    val matrix: FloatArray? = null,
    /** How much of [matrix] to use (0..1). */
    val matrixMix: Float = 1f,
    val master: List<CurvePoint>? = null,
    val red: List<CurvePoint>? = null,
    val green: List<CurvePoint>? = null,
    val blue: List<CurvePoint>? = null,
    val shadowHue: Float = 0f,
    val shadowAmount: Float = 0f,
    val highlightHue: Float = 0f,
    val highlightAmount: Float = 0f,
    val vignette: Float = 0f,
    val grain: Float = 0f,
) {
    val stage: FilterStage by lazy { FilterStage.compile(this) }
}

/** A compiled filter. */
class FilterStage(
    @JvmField val mono: IntArray?,
    @JvmField val matrix: IntArray?,
    @JvmField val lutR: IntArray,
    @JvmField val lutG: IntArray,
    @JvmField val lutB: IntArray,
    @JvmField val split: IntArray?,
) {
    companion object {
        fun compile(f: FilterRecipe): FilterStage {
            val gains = Tone.wbGains(f.temperature, f.tint)
            fun channel(i: Int, curve: List<CurvePoint>?): IntArray {
                var lut = Tone.toneLut(f.exposure, gains[i], f.blacks, f.whites, f.contrast, f.brightness, f.fade)
                if (curve != null) lut = ToneCurves.compose(lut, ToneCurves.lut(curve))
                if (f.master != null) lut = ToneCurves.compose(lut, ToneCurves.lut(f.master))
                return lut
            }
            var m: FloatArray? = f.matrix?.let { mix(it, f.matrixMix) }
            if (f.saturation != 0f || f.hue != 0f) {
                val sh = Tone.satHueMatrix(1f + f.saturation, f.hue * 180f)
                m = if (m == null) sh else Tone.multiply(sh, m)
            }
            val split = if (f.shadowAmount > 0f || f.highlightAmount > 0f)
                Tone.gradingOffsets(GradeTone(f.shadowHue, f.shadowAmount), GradeTone(), GradeTone(f.highlightHue, f.highlightAmount), 0f)
            else null
            return FilterStage(
                mono = f.mono?.let { w -> IntArray(3) { (w[it] * 4096f).roundToInt() } },
                matrix = m?.let { Tone.fixed(it) },
                lutR = channel(0, f.red), lutG = channel(1, f.green), lutB = channel(2, f.blue),
                split = split,
            )
        }

        private fun mix(m: FloatArray, k: Float): FloatArray {
            val id = floatArrayOf(1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f, 0f)
            return FloatArray(12) { id[it] + (m[it] - id[it]) * k }
        }
    }
}

object Filters {
    private fun cp(x: Float, y: Float) = CurvePoint(x, y)
    private val rec709 = floatArrayOf(0.2126f, 0.7152f, 0.0722f)

    private val polaroid = floatArrayOf(1.438f, -0.062f, -0.062f, 0f, -0.122f, 1.378f, -0.122f, 0f, -0.016f, -0.016f, 1.483f, 0f)
    private val kodachrome = floatArrayOf(1.12855f, -0.39673f, -0.03992f, 0.24991f, -0.16404f, 1.08352f, -0.05498f, 0.09698f, -0.16786f, -0.56034f, 1.60148f, 0.13972f)
    private val technicolor = floatArrayOf(1.91252f, -0.85453f, -0.09155f, 0.04624f, -0.30878f, 1.76589f, -0.10601f, -0.27589f, -0.23110f, -0.75018f, 1.84759f, 0.12137f)
    private val brownie = floatArrayOf(0.59970f, 0.34553f, -0.27082f, 0.186f, -0.03770f, 0.86095f, 0.15059f, -0.1449f, 0.24113f, -0.07441f, 0.44972f, -0.02965f)
    private val vintage = floatArrayOf(0.62793f, 0.32021f, -0.03965f, 0.03784f, 0.02578f, 0.64411f, 0.03259f, 0.02926f, 0.04660f, -0.08512f, 0.52416f, 0.02023f)
    private val sepia = floatArrayOf(0.393f, 0.769f, 0.189f, 0f, 0.349f, 0.686f, 0.168f, 0f, 0.272f, 0.534f, 0.131f, 0f)

    val all: List<FilterRecipe> = listOf(
        FilterRecipe("none", "Original"),
        FilterRecipe("vivid", "Vivid", saturation = 0.32f, contrast = 0.16f, exposure = 0.02f),
        FilterRecipe("vivid_warm", "Vivid warm", saturation = 0.28f, contrast = 0.14f, temperature = 0.28f),
        FilterRecipe("vivid_cool", "Vivid cool", saturation = 0.28f, contrast = 0.14f, temperature = -0.28f),
        FilterRecipe("dramatic", "Dramatic", contrast = 0.45f, saturation = -0.22f, blacks = -0.12f, vignette = 0.35f),
        FilterRecipe("warm", "Warm", temperature = 0.42f, tint = 0.04f, saturation = 0.05f),
        FilterRecipe("cool", "Cool", temperature = -0.42f, tint = -0.03f),
        FilterRecipe("golden", "Golden hour", temperature = 0.3f, contrast = 0.1f, saturation = 0.1f, highlightHue = 42f, highlightAmount = 0.35f, shadowHue = 22f, shadowAmount = 0.12f),
        FilterRecipe("faded", "Faded", fade = 0.6f, saturation = -0.25f, contrast = -0.15f),
        FilterRecipe("matte", "Matte", master = listOf(cp(0f, 0.1f), cp(0.25f, 0.27f), cp(0.75f, 0.76f), cp(1f, 0.94f)), saturation = -0.1f),
        FilterRecipe(
            "film", "Film",
            master = listOf(cp(0f, 0.06f), cp(0.25f, 0.22f), cp(0.5f, 0.5f), cp(0.75f, 0.79f), cp(1f, 0.97f)),
            saturation = -0.06f, shadowHue = 190f, shadowAmount = 0.2f, highlightHue = 35f, highlightAmount = 0.14f, grain = 0.25f,
        ),
        FilterRecipe("bleach", "Bleach bypass", saturation = -0.5f, contrast = 0.35f, whites = 0.1f, fade = 0.06f),
        FilterRecipe("cinematic", "Cinematic", contrast = 0.18f, saturation = -0.12f, shadowHue = 195f, shadowAmount = 0.45f, highlightHue = 30f, highlightAmount = 0.35f, vignette = 0.2f),
        FilterRecipe("vintage", "Vintage", matrix = vintage, fade = 0.25f, vignette = 0.35f, brightness = 0.15f),
        FilterRecipe(
            "retro", "Retro",
            red = listOf(cp(0f, 0.05f), cp(0.5f, 0.55f), cp(1f, 1f)),
            blue = listOf(cp(0f, 0.16f), cp(0.5f, 0.45f), cp(1f, 0.82f)),
            fade = 0.25f, saturation = -0.18f,
        ),
        FilterRecipe("polaroid", "Polaroid", matrix = polaroid, matrixMix = 0.8f, fade = 0.12f),
        FilterRecipe("chrome", "Chrome", matrix = kodachrome, matrixMix = 0.85f),
        FilterRecipe("technicolor", "Technicolor", matrix = technicolor, matrixMix = 0.55f),
        FilterRecipe("brownie", "Brownie", matrix = brownie, matrixMix = 0.6f),
        FilterRecipe("lomo", "Lomo", contrast = 0.38f, saturation = 0.28f, tint = -0.08f, vignette = 0.6f),
        FilterRecipe("pastel", "Pastel", brightness = 0.25f, contrast = -0.35f, saturation = -0.3f, tint = 0.12f, fade = 0.2f),
        FilterRecipe("rose", "Rosé", tint = 0.28f, temperature = 0.08f, fade = 0.12f, highlightHue = 340f, highlightAmount = 0.25f),
        FilterRecipe("forest", "Forest", green = listOf(cp(0f, 0f), cp(0.45f, 0.52f), cp(1f, 1f)), temperature = -0.08f, saturation = 0.12f, shadowHue = 150f, shadowAmount = 0.2f),
        FilterRecipe("ocean", "Ocean", temperature = -0.3f, tint = -0.08f, saturation = 0.1f, shadowHue = 200f, shadowAmount = 0.3f),
        FilterRecipe("sunset", "Sunset", temperature = 0.5f, tint = 0.14f, contrast = 0.14f, saturation = 0.15f, highlightHue = 25f, highlightAmount = 0.28f),
        FilterRecipe("cyber", "Cyber", contrast = 0.22f, saturation = 0.18f, shadowHue = 185f, shadowAmount = 0.5f, highlightHue = 300f, highlightAmount = 0.42f),
        FilterRecipe("mono", "Mono", mono = rec709),
        FilterRecipe("noir", "Noir", mono = floatArrayOf(0.3f, 0.6f, 0.1f), contrast = 0.55f, blacks = -0.18f, vignette = 0.3f),
        FilterRecipe("silver", "Silver", mono = rec709, contrast = -0.1f, fade = 0.15f, shadowHue = 215f, shadowAmount = 0.12f),
        FilterRecipe("sepia", "Sepia", matrix = sepia),
        FilterRecipe("selenium", "Selenium", mono = rec709, contrast = 0.15f, shadowHue = 280f, shadowAmount = 0.22f, highlightHue = 35f, highlightAmount = 0.1f),
    )

    private val byId = all.associateBy { it.id }

    operator fun get(id: String): FilterRecipe = byId[id] ?: all[0]
}
