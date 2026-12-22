package io.github.tanay7.photostudio.ui.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.tanay7.photostudio.engine.Adjust
import io.github.tanay7.photostudio.engine.Art
import io.github.tanay7.photostudio.engine.ArtEffect
import io.github.tanay7.photostudio.engine.AspectPreset
import io.github.tanay7.photostudio.engine.Channel
import io.github.tanay7.photostudio.engine.ColorBand
import io.github.tanay7.photostudio.engine.CurvePoint
import io.github.tanay7.photostudio.engine.Curves
import io.github.tanay7.photostudio.engine.EditState
import io.github.tanay7.photostudio.engine.FilterChoice
import io.github.tanay7.photostudio.engine.Filters
import io.github.tanay7.photostudio.engine.FocusMode
import io.github.tanay7.photostudio.engine.GeometryMath
import io.github.tanay7.photostudio.engine.GradeTone
import io.github.tanay7.photostudio.engine.Histogram
import io.github.tanay7.photostudio.engine.HslAdjust
import io.github.tanay7.photostudio.engine.Levels
import io.github.tanay7.photostudio.engine.RetouchTool
import io.github.tanay7.photostudio.engine.ToneCurves
import io.github.tanay7.photostudio.ui.components.ChipRow
import io.github.tanay7.photostudio.ui.components.ColorPalette
import io.github.tanay7.photostudio.ui.components.HueBrush
import io.github.tanay7.photostudio.ui.components.LabeledSlider
import io.github.tanay7.photostudio.ui.components.OptionButton
import io.github.tanay7.photostudio.ui.components.Segmented
import io.github.tanay7.photostudio.ui.theme.AppIcons
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt

/** A small hint under a tool's controls. */
@Composable
fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp))
}

@Composable
private fun OptionRow(content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit) {
    LazyRow(Modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = 10.dp), horizontalArrangement = Arrangement.spacedBy(2.dp), content = content)
}

private fun pct(v: Float) = (v * 100).roundToInt().let { if (it > 0) "+$it" else "$it" }

// ---------------------------------------------------------------------------------------------------------------
// Crop and rotate

@Composable
fun CropPanel(vm: EditorViewModel, ui: EditorUi) {
    val g = ui.state.geometry
    var mode by rememberSaveable { mutableIntStateOf(0) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ChipRow(AspectPreset.all, AspectPreset.all.firstOrNull { it.label == ui.aspect.label } ?: ui.aspect, { it.label }, { vm.setAspect(it) })
        OptionRow {
            item { OptionButton(AppIcons.RotateLeft, "Left", false, { vm.turn(false) }) }
            item { OptionButton(AppIcons.RotateRight, "Right", false, { vm.turn(true) }) }
            item { OptionButton(AppIcons.Flip, "Flip", g.flipH, { vm.flip(true) }) }
            item { OptionButton(AppIcons.FlipVertical, "Flip vertical", g.flipV, { vm.flip(false) }) }
            item { OptionButton(AppIcons.Reset, "Reset", false, { vm.resetGeometry() }) }
        }
        Segmented(listOf("Straighten", "Vertical", "Horizontal"), mode, { mode = it })
        when (mode) {
            0 -> LabeledSlider("Straighten", g.straighten, { vm.preview(ui.state.copy(geometry = g.copy(straighten = it))) }, { vm.commit("Straighten") },
                range = -45f..45f, valueText = String.format(java.util.Locale.US, "%.1f°", g.straighten))
            1 -> LabeledSlider("Vertical perspective", g.perspectiveV, { vm.preview(ui.state.copy(geometry = g.copy(perspectiveV = it))) }, { vm.commit("Perspective") })
            else -> LabeledSlider("Horizontal perspective", g.perspectiveH, { vm.preview(ui.state.copy(geometry = g.copy(perspectiveH = it))) }, { vm.commit("Perspective") })
        }
    }
}

// ---------------------------------------------------------------------------------------------------------------
// Filters

@Composable
fun FiltersPanel(vm: EditorViewModel, ui: EditorUi, thumbs: List<Pair<String, android.graphics.Bitmap>>) {
    val f = ui.state.filter
    val images = remember(thumbs) { thumbs.associate { it.first to it.second.asImageBitmap() } }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (f.id != "none") LabeledSlider("Intensity", f.intensity, { vm.preview(ui.state.copy(filter = f.copy(intensity = it))) }, { vm.commit("Filter intensity") },
            range = 0f..1f, default = 1f, valueText = "${(f.intensity * 100).roundToInt()}%")
        LazyRow(Modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(Filters.all, key = { it.id }) { r ->
                val sel = r.id == f.id
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(72.dp).clip(RoundedCornerShape(10.dp)).clickable {
                    vm.apply("Filter: ${r.name}") { it.copy(filter = FilterChoice(r.id, if (sel) f.intensity else 1f)) }
                }) {
                    Box(Modifier.size(68.dp).clip(RoundedCornerShape(10.dp)).border(if (sel) 2.5.dp else 0.dp, if (sel) MaterialTheme.colorScheme.primary else Color.Transparent, RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest)) {
                        images[r.id]?.let { Image(it, r.name, contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize()) }
                    }
                    Text(r.name, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        color = if (sel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------------------------
// Adjust

private val Adjust.icon: ImageVector get() = when (this) {
    Adjust.Exposure -> AppIcons.Exposure; Adjust.Brightness -> AppIcons.Brightness; Adjust.Contrast -> AppIcons.Contrast
    Adjust.Highlights -> AppIcons.LightMode; Adjust.Shadows -> AppIcons.DarkMode; Adjust.Whites -> AppIcons.Brightness7
    Adjust.Blacks -> AppIcons.Brightness1; Adjust.Saturation -> AppIcons.WaterDrop; Adjust.Vibrance -> AppIcons.Gradient
    Adjust.Temperature -> AppIcons.Temperature; Adjust.Tint -> AppIcons.InvertColors; Adjust.Hue -> AppIcons.Palette
    Adjust.Sharpness -> AppIcons.Sharpen; Adjust.Clarity -> AppIcons.Hdr; Adjust.Dehaze -> AppIcons.Dehaze
    Adjust.NoiseReduction -> AppIcons.Denoise; Adjust.Vignette -> AppIcons.Vignette; Adjust.Grain -> AppIcons.Grain; Adjust.Fade -> AppIcons.Opacity
}

@Composable
fun AdjustPanel(vm: EditorViewModel, ui: EditorUi) {
    var current by rememberSaveable { mutableStateOf(Adjust.Exposure) }
    val a = ui.state.adjust
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        val v = current.get(a)
        LabeledSlider(current.label, v, { vm.preview(ui.state.copy(adjust = current.set(ui.state.adjust, it))) }, { vm.commit(current.label) },
            range = if (current.bipolar) -1f..1f else 0f..1f)
        OptionRow {
            item { OptionButton(AppIcons.Auto, "Auto", false, { vm.autoEnhance() }) }
            items(Adjust.entries) { adj ->
                val value = adj.get(a)
                OptionButton(adj.icon, adj.label, adj == current, { current = adj }, value = if (value != 0f) pct(value) else null)
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------------------------
// Curves and levels

private val curvePresets: List<Pair<String, List<CurvePoint>>> = listOf(
    "Linear" to Curves.Identity,
    "Soft contrast" to listOf(CurvePoint(0f, 0f), CurvePoint(0.25f, 0.21f), CurvePoint(0.75f, 0.8f), CurvePoint(1f, 1f)),
    "Strong contrast" to listOf(CurvePoint(0f, 0f), CurvePoint(0.25f, 0.15f), CurvePoint(0.75f, 0.86f), CurvePoint(1f, 1f)),
    "Matte" to listOf(CurvePoint(0f, 0.12f), CurvePoint(0.3f, 0.3f), CurvePoint(0.75f, 0.76f), CurvePoint(1f, 0.95f)),
    "Brighten" to listOf(CurvePoint(0f, 0f), CurvePoint(0.45f, 0.58f), CurvePoint(1f, 1f)),
    "Darken" to listOf(CurvePoint(0f, 0f), CurvePoint(0.55f, 0.42f), CurvePoint(1f, 1f)),
    "Negative" to listOf(CurvePoint(0f, 1f), CurvePoint(1f, 0f)),
)

@Composable
fun CurvesPanel(vm: EditorViewModel, ui: EditorUi, histogram: Histogram?) {
    var mode by rememberSaveable { mutableIntStateOf(0) }
    var channel by rememberSaveable { mutableStateOf(Channel.RGB) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Segmented(listOf("Curves", "Levels"), mode, { mode = it })
        ChipRow(Channel.entries, channel, { it.label }, { channel = it })
        val hist = histogram?.let { when (channel) { Channel.RGB -> it.luma; Channel.Red -> it.red; Channel.Green -> it.green; Channel.Blue -> it.blue } }
        val tint = when (channel) { Channel.RGB -> Color.White; Channel.Red -> Color(0xFFFF5252); Channel.Green -> Color(0xFF69F0AE); Channel.Blue -> Color(0xFF448AFF) }
        if (mode == 0) {
            CurveEditor(ui.state.curves.channel(channel), hist, tint,
                onChange = { pts -> vm.preview(ui.state.copy(curves = ui.state.curves.with(channel, pts))) },
                onDone = { vm.commit("Curves") })
            ChipRow(curvePresets, null, { it.first }, { p -> vm.apply("Curves: ${p.first}") { it.copy(curves = it.curves.with(channel, p.second)) } })
            Hint("Tap the curve to add a point, drag to move it, drag it off the box to remove it.")
        } else {
            val l = ui.state.levels.channel(channel)
            fun set(n: Levels) = vm.preview(ui.state.copy(levels = ui.state.levels.with(channel, n)))
            LevelsHistogram(hist, l, tint)
            LabeledSlider("Black point", l.inBlack, { set(l.copy(inBlack = it.coerceAtMost(l.inWhite - 0.02f))) }, { vm.commit("Levels") }, range = 0f..1f, valueText = "${(l.inBlack * 255).roundToInt()}")
            LabeledSlider("Midtones", ln(l.gamma) / ln(10f), { set(l.copy(gamma = 10f.pow(it))) }, { vm.commit("Levels") }, range = -1f..1f,
                valueText = String.format(java.util.Locale.US, "%.2f", l.gamma))
            LabeledSlider("White point", l.inWhite, { set(l.copy(inWhite = it.coerceAtLeast(l.inBlack + 0.02f))) }, { vm.commit("Levels") }, range = 0f..1f, default = 1f, valueText = "${(l.inWhite * 255).roundToInt()}")
            LabeledSlider("Output black", l.outBlack, { set(l.copy(outBlack = it)) }, { vm.commit("Levels") }, range = 0f..1f, valueText = "${(l.outBlack * 255).roundToInt()}")
            LabeledSlider("Output white", l.outWhite, { set(l.copy(outWhite = it)) }, { vm.commit("Levels") }, range = 0f..1f, default = 1f, valueText = "${(l.outWhite * 255).roundToInt()}")
        }
    }
}

private fun DrawScope.drawHistogram(h: IntArray?, color: Color) {
    if (h == null) return
    val max = (h.sortedDescending().getOrNull(3) ?: 1).coerceAtLeast(1).toFloat()
    val path = Path().apply {
        moveTo(0f, size.height)
        for (i in 0..255) lineTo(i / 255f * size.width, size.height - (h[i] / max).coerceAtMost(1f) * size.height)
        lineTo(size.width, size.height); close()
    }
    drawPath(path, color.copy(alpha = 0.22f))
}

/** Photoshop-style curve: a square with the channel's histogram behind the curve and its points. */
@Composable
fun CurveEditor(points: List<CurvePoint>, histogram: IntArray?, tint: Color, onChange: (List<CurvePoint>) -> Unit, onDone: () -> Unit) {
    val pts by rememberUpdatedState(points)
    // The gesture outlives these: called as they were at first, they would undo what was changed since (another channel).
    val change by rememberUpdatedState(onChange)
    val done by rememberUpdatedState(onDone)
    val lut = remember(points) { ToneCurves.lut(points) }
    val grid = MaterialTheme.colorScheme.outlineVariant
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Canvas(
            Modifier.size(220.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceContainerLowest)
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        fun toCurve(o: Offset) = CurvePoint((o.x / size.width).coerceIn(0f, 1f), (1f - o.y / size.height).coerceIn(0f, 1f))
                        val p = toCurve(down.position)
                        val list = pts.sortedBy { it.x }.toMutableList()
                        var idx = list.indexOfFirst { abs(it.x - p.x) * size.width < 36f && abs(it.y - p.y) * size.height < 36f }
                        if (idx < 0) { list.add(p); list.sortBy { it.x }; idx = list.indexOf(p); change(list.toList()) }
                        var removed = false
                        do {
                            val ev = awaitPointerEvent()
                            val ch = ev.changes.first()
                            if (ch.positionChanged()) {
                                ch.consume()
                                val o = ch.position
                                val outside = o.x < -40f || o.x > size.width + 40f || o.y < -40f || o.y > size.height + 40f
                                val cur = list.toMutableList()
                                if (outside && cur.size > 2) { cur.removeAt(idx); removed = true; change(cur) }
                                else if (!removed) {
                                    val lo = if (idx > 0) cur[idx - 1].x + 0.01f else 0f
                                    val hi = if (idx < cur.size - 1) cur[idx + 1].x - 0.01f else 1f
                                    val q = toCurve(o)
                                    cur[idx] = CurvePoint(GeometryMath.within(q.x, lo, hi), q.y) // two points can be too close for a third
                                    list.clear(); list.addAll(cur)
                                    change(cur.toList())
                                }
                            }
                        } while (ch.pressed)
                        done()
                    }
                },
        ) {
            drawHistogram(histogram, tint)
            for (i in 1..3) {
                drawLine(grid, Offset(size.width * i / 4, 0f), Offset(size.width * i / 4, size.height), 1f)
                drawLine(grid, Offset(0f, size.height * i / 4), Offset(size.width, size.height * i / 4), 1f)
            }
            drawLine(grid, Offset(0f, size.height), Offset(size.width, 0f), 1f)
            val curve = Path().apply {
                for (i in 0..255) {
                    val x = i / 255f * size.width; val y = size.height - lut[i] / 255f * size.height
                    if (i == 0) moveTo(x, y) else lineTo(x, y)
                }
            }
            drawPath(curve, tint, style = Stroke(2.5.dp.toPx()))
            for (p in points) {
                val c = Offset(p.x * size.width, (1 - p.y) * size.height)
                drawCircle(Color.Black, 7.dp.toPx(), c)
                drawCircle(tint, 7.dp.toPx(), c, style = Stroke(2.dp.toPx()))
            }
        }
    }
}

@Composable
private fun LevelsHistogram(h: IntArray?, l: Levels, tint: Color) {
    Canvas(Modifier.fillMaxWidth().padding(horizontal = 26.dp).height(72.dp).clip(RoundedCornerShape(6.dp)).background(MaterialTheme.colorScheme.surfaceContainerLowest)) {
        drawHistogram(h, tint)
        fun mark(x: Float, c: Color) = drawLine(c, Offset(x * size.width, 0f), Offset(x * size.width, size.height), 2.dp.toPx())
        mark(l.inBlack, Color.Black.copy(alpha = 0.9f)); mark(l.inWhite, Color.White)
        val mid = l.inBlack + (l.inWhite - l.inBlack) * 0.5f.pow(l.gamma)
        mark(mid, Color.Gray)
        drawRect(Color.Transparent, Offset.Zero, Size(size.width, size.height), style = Stroke(1f))
    }
}

// ---------------------------------------------------------------------------------------------------------------
// Color: HSL mixer and color grading

@Composable
fun ColorPanel(vm: EditorViewModel, ui: EditorUi) {
    var mode by rememberSaveable { mutableIntStateOf(0) }
    var band by rememberSaveable { mutableStateOf(ColorBand.Red) }
    var tone by rememberSaveable { mutableIntStateOf(0) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Segmented(listOf("HSL mixer", "Color grading"), mode, { mode = it })
        if (mode == 0) {
            LazyRow(Modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                items(ColorBand.entries) { b ->
                    val changed = !ui.state.hsl[b].isIdentity
                    Box(Modifier.size(34.dp).clip(CircleShape).border(if (b == band) 3.dp else 0.dp, MaterialTheme.colorScheme.onSurface, CircleShape)
                        .padding(if (b == band) 4.dp else 0.dp).clip(CircleShape).background(Color(b.swatch)).clickable { band = b }, contentAlignment = Alignment.Center) {
                        if (changed) Box(Modifier.size(6.dp).clip(CircleShape).background(Color.White))
                    }
                }
            }
            val h = ui.state.hsl[band]
            fun set(n: HslAdjust) = vm.preview(ui.state.copy(hsl = ui.state.hsl.with(band, n)))
            LabeledSlider("${band.label} hue", h.hue, { set(h.copy(hue = it)) }, { vm.commit("HSL ${band.label}") })
            LabeledSlider("${band.label} saturation", h.saturation, { set(h.copy(saturation = it)) }, { vm.commit("HSL ${band.label}") })
            LabeledSlider("${band.label} luminance", h.luminance, { set(h.copy(luminance = it)) }, { vm.commit("HSL ${band.label}") })
        } else {
            Segmented(listOf("Shadows", "Midtones", "Highlights"), tone, { tone = it })
            val gr = ui.state.grading
            val t = when (tone) { 0 -> gr.shadows; 1 -> gr.midtones; else -> gr.highlights }
            fun set(n: GradeTone) = vm.preview(ui.state.copy(grading = when (tone) { 0 -> gr.copy(shadows = n); 1 -> gr.copy(midtones = n); else -> gr.copy(highlights = n) }))
            LabeledSlider("Hue", t.hue, { set(t.copy(hue = it, amount = if (t.amount == 0f) 0.3f else t.amount)) }, { vm.commit("Color grading") },
                range = 0f..359f, valueText = "${t.hue.roundToInt()}°", brush = HueBrush)
            LabeledSlider("Amount", t.amount, { set(t.copy(amount = it)) }, { vm.commit("Color grading") }, range = 0f..1f)
            LabeledSlider("Luminance", t.lum, { set(t.copy(lum = it)) }, { vm.commit("Color grading") })
            LabeledSlider("Balance", gr.balance, { vm.preview(ui.state.copy(grading = gr.copy(balance = it))) }, { vm.commit("Color grading") })
        }
    }
}

// ---------------------------------------------------------------------------------------------------------------
// Retouch

private val RetouchTool.icon: ImageVector get() = when (this) {
    RetouchTool.Heal -> AppIcons.Healing; RetouchTool.Clone -> AppIcons.Target; RetouchTool.Smooth -> AppIcons.BlurOn
    RetouchTool.Blur -> AppIcons.BlurCircular; RetouchTool.Mosaic -> AppIcons.Mosaic; RetouchTool.Dodge -> AppIcons.LightMode
    RetouchTool.Burn -> AppIcons.DarkMode; RetouchTool.RedEye -> AppIcons.Visibility
}

private val RetouchTool.hint: String get() = when (this) {
    RetouchTool.Heal -> "Paint over a spot, blemish or small object to remove it."
    RetouchTool.Clone -> "Tap where to copy from, then paint where it should go."
    RetouchTool.Smooth -> "Paint over skin to smooth it while keeping edges."
    RetouchTool.Blur -> "Paint to blur, for faces, number plates or backgrounds."
    RetouchTool.Mosaic -> "Paint to pixelate what should stay private."
    RetouchTool.Dodge -> "Paint to lighten an area."
    RetouchTool.Burn -> "Paint to darken an area."
    RetouchTool.RedEye -> "Tap each red eye."
}

@Composable
fun RetouchPanel(vm: EditorViewModel, ui: EditorUi) {
    val r = ui.retouch
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        OptionRow { items(RetouchTool.entries) { t -> OptionButton(t.icon, t.label, t == r.tool, { vm.setRetouch(r.copy(tool = t)) }) } }
        Hint(if (r.tool == RetouchTool.Clone && ui.cloneSource != null) "Paint to copy. Tap Change source to pick another place." else r.tool.hint)
        if (r.tool == RetouchTool.Clone && ui.cloneSource != null) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                AssistChip(onClick = { vm.setCloneSource(null) }, label = { Text("Change source") }, leadingIcon = { Icon(AppIcons.Target, null, Modifier.size(18.dp)) })
            }
        }
        LabeledSlider("Size", r.size, { vm.setRetouch(r.copy(size = it)) }, {}, range = 0.005f..0.2f, default = 0.04f, valueText = "${(r.size * 500).roundToInt()}")
        if (r.tool != RetouchTool.RedEye && r.tool != RetouchTool.Mosaic) {
            LabeledSlider("Hardness", r.hardness, { vm.setRetouch(r.copy(hardness = it)) }, {}, range = 0f..1f, default = 0.5f, valueText = "${(r.hardness * 100).roundToInt()}%")
        }
        LabeledSlider("Strength", r.strength, { vm.setRetouch(r.copy(strength = it)) }, {}, range = 0.05f..1f, default = 1f, valueText = "${(r.strength * 100).roundToInt()}%")
        Hint("Use two fingers to zoom in while you paint.")
    }
}

// ---------------------------------------------------------------------------------------------------------------
// Effects: focus blur, art, frame

private val ArtEffect.icon: ImageVector get() = when (this) {
    ArtEffect.None -> AppIcons.Close; ArtEffect.Pixelate -> AppIcons.Mosaic; ArtEffect.Halftone -> AppIcons.BlurOn
    ArtEffect.Posterize -> AppIcons.Gradient; ArtEffect.Cartoon -> AppIcons.Emoji; ArtEffect.Sketch -> AppIcons.Sketch
    ArtEffect.Emboss -> AppIcons.Texture; ArtEffect.Glow -> AppIcons.Flare; ArtEffect.Duotone -> AppIcons.Contrast
    ArtEffect.Invert -> AppIcons.InvertColors; ArtEffect.Solarize -> AppIcons.LightMode
}

@Composable
fun EffectsPanel(vm: EditorViewModel, ui: EditorUi) {
    var mode by rememberSaveable { mutableIntStateOf(0) }
    val e = ui.state.effects
    fun preview(s: EditState) = vm.preview(s)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Segmented(listOf("Focus blur", "Art", "Frame"), mode, { mode = it })
        when (mode) {
            0 -> {
                val f = e.focus
                ChipRow(FocusMode.entries, f.mode, { it.label }, { m -> vm.apply("Focus blur") { it.copy(effects = it.effects.copy(focus = it.effects.focus.copy(mode = m))) } })
                if (f.mode != FocusMode.Off) {
                    LabeledSlider("Blur", f.strength, { preview(ui.state.copy(effects = e.copy(focus = f.copy(strength = it)))) }, { vm.commit("Focus blur") }, range = 0f..1f, default = 0.6f)
                    if (f.mode != FocusMode.Full) {
                        LabeledSlider("Size", f.size, { preview(ui.state.copy(effects = e.copy(focus = f.copy(size = it)))) }, { vm.commit("Focus blur") }, range = 0.02f..1f, default = 0.25f)
                        LabeledSlider("Transition", f.feather, { preview(ui.state.copy(effects = e.copy(focus = f.copy(feather = it)))) }, { vm.commit("Focus blur") }, range = 0.01f..1f, default = 0.25f)
                        Hint("Drag on the photo to move the sharp area; pinch to resize" + if (f.mode == FocusMode.Linear) " and turn it." else ".")
                    }
                }
            }
            1 -> {
                val a = e.art
                OptionRow {
                    items(ArtEffect.entries) { fx ->
                        OptionButton(fx.icon, fx.label, fx == a.effect, {
                            vm.apply("Effect: ${fx.label}") { it.copy(effects = it.effects.copy(art = Art(fx, fx.usual, a.color1, a.color2))) }
                        })
                    }
                }
                if (a.effect != ArtEffect.None) {
                    LabeledSlider("Amount", a.amount, { preview(ui.state.copy(effects = e.copy(art = a.copy(amount = it)))) }, { vm.commit("Effect amount") }, range = 0f..1f, default = a.effect.usual)
                }
                if (a.effect == ArtEffect.Duotone) {
                    Text("Shadows", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(horizontal = 16.dp))
                    ColorPalette(a.color1, { c -> if (c != null) vm.apply("Duotone") { it.copy(effects = it.effects.copy(art = it.effects.art.copy(color1 = c))) } })
                    Text("Highlights", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(horizontal = 16.dp))
                    ColorPalette(a.color2, { c -> if (c != null) vm.apply("Duotone") { it.copy(effects = it.effects.copy(art = it.effects.art.copy(color2 = c))) } })
                }
            }
            else -> {
                val b = e.border
                LabeledSlider("Border", b.width, { preview(ui.state.copy(effects = e.copy(border = b.copy(width = it)))) }, { vm.commit("Border") }, range = 0f..0.15f, valueText = "${(b.width * 1000).roundToInt() / 10f}%")
                LabeledSlider("Rounded corners", b.radius, { preview(ui.state.copy(effects = e.copy(border = b.copy(radius = it)))) }, { vm.commit("Rounded corners") }, range = 0f..0.25f, valueText = "${(b.radius * 400).roundToInt()}")
                ColorPalette(b.color, { c -> if (c != null) vm.apply("Border color") { it.copy(effects = it.effects.copy(border = it.effects.border.copy(color = c))) } })
                if (b.radius > 0f && b.width == 0f) Hint("Rounded corners without a border are saved transparent (PNG or WebP).")
            }
        }
    }
}

@Composable
fun SectionLabel(text: String) {
    Text(text, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.padding(start = 16.dp, top = 6.dp, bottom = 2.dp))
}
