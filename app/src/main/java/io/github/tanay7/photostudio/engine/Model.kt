package io.github.tanay7.photostudio.engine

/**
 * The whole edit of one picture, as data. Nothing in it is a pixel: every value is normalized (positions to 0..1 of
 * the picture, sizes to its shorter side, amounts to -1..1 or 0..1), so the same edit renders the small preview on
 * screen and the full-resolution export identically, and undo is just going back to an earlier value.
 *
 * Order of rendering (as in Lightroom and Samsung Gallery): retouch on the original pixels → geometry (turns, flips,
 * straighten, perspective, crop) → filter → tone and color → detail → effects → layers (text, stickers, drawing,
 * photos) → border → output size (resize, fit to a social-media frame).
 */
data class EditState(
    val geometry: Geometry = Geometry(),
    val filter: FilterChoice = FilterChoice(),
    val adjust: Adjustments = Adjustments(),
    val curves: Curves = Curves(),
    val levels: LevelsSet = LevelsSet(),
    val hsl: HslMix = HslMix(),
    val grading: ColorGrading = ColorGrading(),
    val effects: Effects = Effects(),
    val retouch: List<RetouchStroke> = emptyList(),
    val layers: List<Layer> = emptyList(),
    val output: OutputSpec = OutputSpec(),
) {
    /** True when the pixel passes (everything between geometry and layers) leave the picture as it is. */
    val pixelsIdentity: Boolean
        get() = filter.isIdentity && adjust == Adjustments() && curves.isIdentity && levels.isIdentity &&
            hsl.isIdentity && grading.isIdentity && effects.pixelsIdentity
}

/** A rectangle in normalized coordinates. */
data class NRect(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
    val centerX: Float get() = (left + right) / 2f
    val centerY: Float get() = (top + bottom) / 2f

    fun contains(x: Float, y: Float) = x in left..right && y in top..bottom

    companion object {
        val Full = NRect(0f, 0f, 1f, 1f)
    }
}

// ---------------------------------------------------------------------------------------------------------------
// Geometry

data class Geometry(
    /** Clockwise quarter turns, 0..3. */
    val quarterTurns: Int = 0,
    val flipH: Boolean = false,
    val flipV: Boolean = false,
    /** Degrees, -45..45. The picture is zoomed just enough that no empty corner shows. */
    val straighten: Float = 0f,
    /** -1..1: keystone between the left and right edges (turns the picture about its vertical axis). */
    val perspectiveH: Float = 0f,
    /** -1..1: keystone between the top and bottom edges (straightens converging verticals of buildings). */
    val perspectiveV: Float = 0f,
    /** The crop, in the frame left by the turns and flips (normalized). */
    val crop: NRect = NRect.Full,
) {
    val hasWarp: Boolean get() = straighten != 0f || perspectiveH != 0f || perspectiveV != 0f
    val isIdentity: Boolean get() = this == Geometry()
}

// ---------------------------------------------------------------------------------------------------------------
// Filters

data class FilterChoice(val id: String = "none", val intensity: Float = 1f) {
    val isIdentity: Boolean get() = id == "none" || intensity <= 0f
}

// ---------------------------------------------------------------------------------------------------------------
// Tone, color and detail

data class Adjustments(
    val exposure: Float = 0f,
    val brightness: Float = 0f,
    val contrast: Float = 0f,
    val highlights: Float = 0f,
    val shadows: Float = 0f,
    val whites: Float = 0f,
    val blacks: Float = 0f,
    val saturation: Float = 0f,
    val vibrance: Float = 0f,
    val temperature: Float = 0f,
    val tint: Float = 0f,
    val hue: Float = 0f,
    val sharpness: Float = 0f,
    val clarity: Float = 0f,
    val dehaze: Float = 0f,
    val noiseReduction: Float = 0f,
    val vignette: Float = 0f,
    val grain: Float = 0f,
    val fade: Float = 0f,
)

/** The adjustments one by one, for the Adjust panel: name, range and how to read and set each. */
enum class Adjust(val label: String, val bipolar: Boolean, val get: (Adjustments) -> Float, val set: (Adjustments, Float) -> Adjustments) {
    Exposure("Exposure", true, { it.exposure }, { a, v -> a.copy(exposure = v) }),
    Brightness("Brightness", true, { it.brightness }, { a, v -> a.copy(brightness = v) }),
    Contrast("Contrast", true, { it.contrast }, { a, v -> a.copy(contrast = v) }),
    Highlights("Highlights", true, { it.highlights }, { a, v -> a.copy(highlights = v) }),
    Shadows("Shadows", true, { it.shadows }, { a, v -> a.copy(shadows = v) }),
    Whites("Whites", true, { it.whites }, { a, v -> a.copy(whites = v) }),
    Blacks("Blacks", true, { it.blacks }, { a, v -> a.copy(blacks = v) }),
    Saturation("Saturation", true, { it.saturation }, { a, v -> a.copy(saturation = v) }),
    Vibrance("Vibrance", true, { it.vibrance }, { a, v -> a.copy(vibrance = v) }),
    Temperature("Warmth", true, { it.temperature }, { a, v -> a.copy(temperature = v) }),
    Tint("Tint", true, { it.tint }, { a, v -> a.copy(tint = v) }),
    Hue("Hue", true, { it.hue }, { a, v -> a.copy(hue = v) }),
    Sharpness("Sharpness", false, { it.sharpness }, { a, v -> a.copy(sharpness = v) }),
    Clarity("Clarity", true, { it.clarity }, { a, v -> a.copy(clarity = v) }),
    Dehaze("Dehaze", true, { it.dehaze }, { a, v -> a.copy(dehaze = v) }),
    NoiseReduction("Noise reduction", false, { it.noiseReduction }, { a, v -> a.copy(noiseReduction = v) }),
    Vignette("Vignette", true, { it.vignette }, { a, v -> a.copy(vignette = v) }),
    Grain("Grain", false, { it.grain }, { a, v -> a.copy(grain = v) }),
    Fade("Fade", false, { it.fade }, { a, v -> a.copy(fade = v) }),
}

data class CurvePoint(val x: Float, val y: Float)

data class Curves(
    val master: List<CurvePoint> = Identity,
    val red: List<CurvePoint> = Identity,
    val green: List<CurvePoint> = Identity,
    val blue: List<CurvePoint> = Identity,
) {
    val isIdentity: Boolean get() = isIdentity(master) && isIdentity(red) && isIdentity(green) && isIdentity(blue)

    fun channel(c: Channel) = when (c) { Channel.RGB -> master; Channel.Red -> red; Channel.Green -> green; Channel.Blue -> blue }
    fun with(c: Channel, pts: List<CurvePoint>) = when (c) {
        Channel.RGB -> copy(master = pts); Channel.Red -> copy(red = pts); Channel.Green -> copy(green = pts); Channel.Blue -> copy(blue = pts)
    }

    companion object {
        val Identity = listOf(CurvePoint(0f, 0f), CurvePoint(1f, 1f))
        /** Every point on the diagonal, and the ends at its ends: beyond the first and last point a curve is flat. */
        fun isIdentity(p: List<CurvePoint>) = p.all { kotlin.math.abs(it.x - it.y) < 1e-4f } && p.any { it.x < 1e-4f } && p.any { it.x > 1f - 1e-4f }
    }
}

enum class Channel(val label: String) { RGB("RGB"), Red("Red"), Green("Green"), Blue("Blue") }

data class Levels(
    val inBlack: Float = 0f,
    val inWhite: Float = 1f,
    /** Midtone gamma, 0.1..9.99 as in Photoshop (1 = unchanged; above 1 brightens). */
    val gamma: Float = 1f,
    val outBlack: Float = 0f,
    val outWhite: Float = 1f,
) {
    val isIdentity: Boolean get() = this == Levels()
}

data class LevelsSet(
    val rgb: Levels = Levels(),
    val red: Levels = Levels(),
    val green: Levels = Levels(),
    val blue: Levels = Levels(),
) {
    val isIdentity: Boolean get() = rgb.isIdentity && red.isIdentity && green.isIdentity && blue.isIdentity
    fun channel(c: Channel) = when (c) { Channel.RGB -> rgb; Channel.Red -> red; Channel.Green -> green; Channel.Blue -> blue }
    fun with(c: Channel, l: Levels) = when (c) {
        Channel.RGB -> copy(rgb = l); Channel.Red -> copy(red = l); Channel.Green -> copy(green = l); Channel.Blue -> copy(blue = l)
    }
}

/** The eight color ranges of an HSL mixer, by the hue each is centered on. */
enum class ColorBand(val label: String, val hue: Float, val swatch: Int) {
    Red("Red", 0f, 0xFFE53935.toInt()),
    Orange("Orange", 30f, 0xFFFB8C00.toInt()),
    Yellow("Yellow", 58f, 0xFFFDD835.toInt()),
    Green("Green", 115f, 0xFF43A047.toInt()),
    Aqua("Aqua", 180f, 0xFF00ACC1.toInt()),
    Blue("Blue", 225f, 0xFF1E88E5.toInt()),
    Purple("Purple", 275f, 0xFF8E24AA.toInt()),
    Magenta("Magenta", 320f, 0xFFD81B60.toInt()),
}

data class HslAdjust(val hue: Float = 0f, val saturation: Float = 0f, val luminance: Float = 0f) {
    val isIdentity: Boolean get() = hue == 0f && saturation == 0f && luminance == 0f
}

data class HslMix(val bands: List<HslAdjust> = List(ColorBand.entries.size) { HslAdjust() }) {
    val isIdentity: Boolean get() = bands.all { it.isIdentity }
    operator fun get(b: ColorBand) = bands[b.ordinal]
    fun with(b: ColorBand, a: HslAdjust) = copy(bands = bands.toMutableList().also { it[b.ordinal] = a })
}

/** One wheel of color grading: a hue (degrees), how much of it (0..1), and a lightness shift (-1..1). */
data class GradeTone(val hue: Float = 0f, val amount: Float = 0f, val lum: Float = 0f) {
    val isIdentity: Boolean get() = amount == 0f && lum == 0f
}

data class ColorGrading(
    val shadows: GradeTone = GradeTone(),
    val midtones: GradeTone = GradeTone(),
    val highlights: GradeTone = GradeTone(),
    /** -1..1: moves the split between shadows and highlights. */
    val balance: Float = 0f,
) {
    val isIdentity: Boolean get() = shadows.isIdentity && midtones.isIdentity && highlights.isIdentity
}

// ---------------------------------------------------------------------------------------------------------------
// Effects

enum class FocusMode(val label: String) { Off("Off"), Radial("Radial"), Linear("Tilt-shift"), Full("Full") }

data class FocusBlur(
    val mode: FocusMode = FocusMode.Off,
    /** Center of the sharp area, normalized to the cropped picture. */
    val cx: Float = 0.5f,
    val cy: Float = 0.5f,
    /** Radius (radial) or half-width (tilt-shift) of the sharp area, relative to the shorter side. */
    val size: Float = 0.25f,
    /** Width of the transition, relative to the shorter side. */
    val feather: Float = 0.25f,
    /** Degrees, for tilt-shift. */
    val angle: Float = 0f,
    /** 0..1: how blurred the rest is. */
    val strength: Float = 0.6f,
) {
    val active: Boolean get() = mode != FocusMode.Off && strength > 0f
}

enum class ArtEffect(val label: String) {
    None("None"), Pixelate("Pixelate"), Halftone("Halftone"), Posterize("Posterize"), Cartoon("Cartoon"),
    Sketch("Sketch"), Emboss("Emboss"), Glow("Glow"), Duotone("Duotone"), Invert("Invert"), Solarize("Solarize");

    /** The amount it starts with: these two replace every color, and by half they would only turn the photo gray. */
    val usual: Float get() = if (this == Duotone || this == Invert) 1f else 0.5f
}

data class Art(val effect: ArtEffect = ArtEffect.None, val amount: Float = 0.5f, val color1: Int = 0xFF1A237E.toInt(), val color2: Int = 0xFFFFC1E3.toInt()) {
    val active: Boolean get() = effect != ArtEffect.None
}

data class Border(
    /** Relative to the shorter side of the picture (0 = no border). */
    val width: Float = 0f,
    val color: Int = 0xFFFFFFFF.toInt(),
    /** Corner rounding of the picture inside the border, relative to its shorter side. */
    val radius: Float = 0f,
) {
    val active: Boolean get() = width > 0f || radius > 0f
}

data class Effects(
    val focus: FocusBlur = FocusBlur(),
    val art: Art = Art(),
    val border: Border = Border(),
) {
    val pixelsIdentity: Boolean get() = !focus.active && !art.active
}

// ---------------------------------------------------------------------------------------------------------------
// Retouch: brush strokes on the original pixels

enum class RetouchTool(val label: String, val usesSource: Boolean = false) {
    Heal("Spot heal"), Clone("Clone", usesSource = true), Smooth("Smooth skin"), Blur("Blur"), Mosaic("Mosaic"),
    Dodge("Lighten"), Burn("Darken"), RedEye("Red eye"),
}

/**
 * One retouch stroke. Points are x,y pairs normalized to the original picture; the radius is relative to its
 * shorter side. Clone and heal copy from the picture shifted by (dx, dy), normalized to its width and height:
 * heal works the offset out once, on the preview, so the export uses exactly the patch the user saw.
 */
class RetouchStroke(
    val tool: RetouchTool,
    val points: FloatArray,
    val radius: Float,
    val hardness: Float = 0.5f,
    val strength: Float = 1f,
    val dx: Float = 0f,
    val dy: Float = 0f,
)

// ---------------------------------------------------------------------------------------------------------------
// Layers

enum class LayerBlend(val label: String) {
    Normal("Normal"), Multiply("Multiply"), Screen("Screen"), Overlay("Overlay"), Darken("Darken"), Lighten("Lighten"),
    ColorDodge("Color dodge"), ColorBurn("Color burn"), HardLight("Hard light"), SoftLight("Soft light"),
    Difference("Difference"), Exclusion("Exclusion"), Add("Add"), Hue("Hue"), Saturation("Saturation"),
    Color("Color"), Luminosity("Luminosity"),
}

/** Where a layer sits: its center (normalized to the frame), scale, rotation (degrees) and mirroring. */
data class LayerTransform(val cx: Float = 0.5f, val cy: Float = 0.5f, val scale: Float = 1f, val rotation: Float = 0f, val mirror: Boolean = false)

enum class FontChoice(val label: String, val family: String) {
    Sans("Sans", "sans-serif"), Medium("Medium", "sans-serif-medium"), Black("Black", "sans-serif-black"),
    Light("Light", "sans-serif-light"), Thin("Thin", "sans-serif-thin"), Condensed("Condensed", "sans-serif-condensed"),
    Serif("Serif", "serif"), Mono("Mono", "monospace"), SerifMono("Typewriter", "serif-monospace"),
    Script("Script", "cursive"), Casual("Casual", "casual"), SmallCaps("Small caps", "sans-serif-smallcaps"),
}

enum class TextAlign { Left, Center, Right }

data class TextStyleSpec(
    val font: FontChoice = FontChoice.Medium,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val color: Int = 0xFFFFFFFF.toInt(),
    /** Text size relative to the frame's shorter side. */
    val size: Float = 0.08f,
    val align: TextAlign = TextAlign.Center,
    /** Outline width relative to the text size (0 = none). */
    val outline: Float = 0f,
    val outlineColor: Int = 0xFF000000.toInt(),
    val shadow: Boolean = true,
    val background: Boolean = false,
    val backgroundColor: Int = 0xCC000000.toInt(),
    val letterSpacing: Float = 0f,
    val lineSpacing: Float = 1f,
)

enum class ShapeKind(val label: String) {
    Rectangle("Rectangle"), RoundRect("Rounded"), Oval("Oval"), Triangle("Triangle"), Star("Star"), Heart("Heart"),
    Arrow("Arrow"), Line("Line"), Bubble("Speech bubble"),
}

enum class BrushKind(val label: String, val isShape: Boolean = false) {
    Pen("Pen"), Marker("Marker"), Highlighter("Highlighter"), Neon("Neon"), Spray("Spray"), Eraser("Eraser"),
    Line("Line", true), Arrow("Arrow", true), Rectangle("Rectangle", true), Oval("Oval", true),
}

/** A drawn stroke: points are x,y pairs normalized to the frame; the size is relative to its shorter side. */
class BrushStroke(val kind: BrushKind, val color: Int, val size: Float, val opacity: Float, val points: FloatArray, val seed: Int = 0)

sealed interface Layer {
    val id: Long
    val visible: Boolean
    val opacity: Float
    val blend: LayerBlend
    val transform: LayerTransform
    val title: String

    fun withCommon(visible: Boolean = this.visible, opacity: Float = this.opacity, blend: LayerBlend = this.blend, transform: LayerTransform = this.transform): Layer =
        when (this) {
            is TextLayer -> copy(visible = visible, opacity = opacity, blend = blend, transform = transform)
            is StickerLayer -> copy(visible = visible, opacity = opacity, blend = blend, transform = transform)
            is ShapeLayer -> copy(visible = visible, opacity = opacity, blend = blend, transform = transform)
            is ImageLayer -> copy(visible = visible, opacity = opacity, blend = blend, transform = transform)
            is DrawLayer -> copy(visible = visible, opacity = opacity, blend = blend, transform = transform)
        }

    fun withId(id: Long): Layer = when (this) {
        is TextLayer -> copy(id = id); is StickerLayer -> copy(id = id); is ShapeLayer -> copy(id = id)
        is ImageLayer -> copy(id = id); is DrawLayer -> copy(id = id)
    }
}

data class TextLayer(
    override val id: Long,
    val text: String,
    val style: TextStyleSpec = TextStyleSpec(),
    override val transform: LayerTransform = LayerTransform(),
    override val visible: Boolean = true,
    override val opacity: Float = 1f,
    override val blend: LayerBlend = LayerBlend.Normal,
) : Layer {
    override val title: String get() = text.lineSequence().firstOrNull()?.take(24)?.ifBlank { "Text" } ?: "Text"
}

data class StickerLayer(
    override val id: Long,
    val emoji: String,
    /** Glyph size relative to the frame's shorter side. */
    val size: Float = 0.2f,
    override val transform: LayerTransform = LayerTransform(),
    override val visible: Boolean = true,
    override val opacity: Float = 1f,
    override val blend: LayerBlend = LayerBlend.Normal,
) : Layer {
    override val title: String get() = "Sticker $emoji"
}

data class ShapeLayer(
    override val id: Long,
    val kind: ShapeKind,
    /** Size relative to the frame's shorter side. */
    val width: Float = 0.35f,
    val height: Float = 0.35f,
    val fill: Int? = null,
    val stroke: Int? = 0xFFFFFFFF.toInt(),
    /** Relative to the frame's shorter side. */
    val strokeWidth: Float = 0.012f,
    override val transform: LayerTransform = LayerTransform(),
    override val visible: Boolean = true,
    override val opacity: Float = 1f,
    override val blend: LayerBlend = LayerBlend.Normal,
) : Layer {
    override val title: String get() = kind.label
}

data class ImageLayer(
    override val id: Long,
    /** A content:// URI of the photo placed on top. */
    val uri: String,
    /** Width relative to the frame's shorter side; the height follows the photo's aspect. */
    val width: Float = 0.5f,
    val aspect: Float = 1f,
    override val transform: LayerTransform = LayerTransform(),
    override val visible: Boolean = true,
    override val opacity: Float = 1f,
    override val blend: LayerBlend = LayerBlend.Normal,
) : Layer {
    override val title: String get() = "Photo"
}

data class DrawLayer(
    override val id: Long,
    val strokes: List<BrushStroke> = emptyList(),
    override val transform: LayerTransform = LayerTransform(),
    override val visible: Boolean = true,
    override val opacity: Float = 1f,
    override val blend: LayerBlend = LayerBlend.Normal,
) : Layer {
    override val title: String get() = "Drawing"
}

// ---------------------------------------------------------------------------------------------------------------
// Output size

enum class FitMode(val label: String) { Fill("Crop to fill"), Fit("Fit whole photo"), Stretch("Stretch") }

enum class Backdrop(val label: String) { Blur("Blurred photo"), Color("Color"), Transparent("Transparent") }

/**
 * The size of the saved picture. [width] = 0 keeps the crop's own size scaled by [scalePercent]; otherwise the
 * picture is made exactly [width]×[height], filling it (cropping the middle), fitting inside it on a backdrop
 * (a blurred copy of itself, a color or transparency — "full photo" profile pictures) or stretching to it.
 */
data class OutputSpec(
    val presetId: String? = null,
    val width: Int = 0,
    val height: Int = 0,
    val scalePercent: Int = 100,
    val fit: FitMode = FitMode.Fill,
    val backdrop: Backdrop = Backdrop.Blur,
    val backdropColor: Int = 0xFFFFFFFF.toInt(),
    /** Shown as a circle in the editor (profile pictures are), and optionally saved round. */
    val circle: Boolean = false,
    val saveRound: Boolean = false,
) {
    val isOriginal: Boolean get() = width == 0 && scalePercent == 100 && !saveRound

    /** The saved size for a crop of [srcW]×[srcH] pixels. */
    fun sizeFor(srcW: Int, srcH: Int): Pair<Int, Int> =
        if (width > 0 && height > 0) width to height
        else maxOf(1, (srcW * scalePercent / 100f).toInt()) to maxOf(1, (srcH * scalePercent / 100f).toInt())
}
