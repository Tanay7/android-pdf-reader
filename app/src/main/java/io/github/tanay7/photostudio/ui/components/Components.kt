package io.github.tanay7.photostudio.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.tanay7.photostudio.ui.theme.AppIcons
import kotlin.math.roundToInt

/** A tool in the editor's tool bar: icon over label, highlighted when chosen. */
@Composable
fun ToolButton(icon: ImageVector, label: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    Column(
        modifier
            .clip(RoundedCornerShape(14.dp))
            .background(if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.14f) else Color.Transparent)
            .clickable(onClick = onClick)
            .widthIn(min = 56.dp)
            .padding(horizontal = 4.dp, vertical = 7.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, null, tint = color, modifier = Modifier.size(24.dp))
        Spacer(Modifier.height(3.dp))
        Text(label, style = MaterialTheme.typography.labelSmall, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** A round icon choice with a caption (adjustment, brush, effect…), showing its value when it has one. */
@Composable
fun OptionButton(icon: ImageVector, label: String, selected: Boolean, onClick: () -> Unit, value: String? = null, modifier: Modifier = Modifier) {
    val primary = MaterialTheme.colorScheme.primary
    Column(modifier.width(72.dp).clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.size(46.dp).clip(CircleShape)
                .background(if (selected) primary else MaterialTheme.colorScheme.surfaceContainerHighest)
                .then(if (value != null && !selected) Modifier.border(1.5.dp, primary.copy(alpha = 0.7f), CircleShape) else Modifier),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, null, tint = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(22.dp))
        }
        Spacer(Modifier.height(4.dp))
        Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
            color = if (selected) primary else MaterialTheme.colorScheme.onSurfaceVariant)
        if (value != null) Text(value, style = MaterialTheme.typography.labelSmall, color = primary, maxLines = 1)
    }
}

/**
 * A slider with its name and value. One whose [range] has zero inside runs -100..100 around it (marked); a double tap
 * on the value puts it back to its [default].
 */
@Composable
fun LabeledSlider(
    label: String,
    value: Float,
    onValueChange: (Float) -> Unit,
    onFinished: () -> Unit,
    modifier: Modifier = Modifier,
    range: ClosedFloatingPointRange<Float> = -1f..1f,
    default: Float = 0f,
    valueText: String = (value * 100).roundToInt().let { if (range.start < 0f && it > 0) "+$it" else "$it" },
    brush: Brush? = null,
) {
    // The gesture below keeps running while the edit changes: it must call what this slider does now, not at first.
    val change by rememberUpdatedState(onValueChange)
    val finished by rememberUpdatedState(onFinished)
    Column(modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface)
            Spacer(Modifier.weight(1f))
            Text(
                valueText, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold,
                color = if (value != default) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).pointerInput(default) {
                    detectTapGestures(onDoubleTap = { change(default); finished() })
                }.padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
        Box(contentAlignment = Alignment.Center) {
            if (brush != null) Box(Modifier.fillMaxWidth().padding(horizontal = 10.dp).height(6.dp).clip(CircleShape).background(brush))
            if (range.start < 0f && range.endInclusive > 0f && brush == null) {
                Box(Modifier.size(width = 2.dp, height = 14.dp).background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)))
            }
            Slider(
                value = value, onValueChange = onValueChange, onValueChangeFinished = onFinished, valueRange = range,
                colors = if (brush != null) SliderDefaults.colors(activeTrackColor = Color.Transparent, inactiveTrackColor = Color.Transparent) else SliderDefaults.colors(),
            )
        }
    }
}

/** A row of segments (one chosen). */
@Composable
fun Segmented(options: List<String>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    SingleChoiceSegmentedButtonRow(modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        options.forEachIndexed { i, s ->
            SegmentedButton(selected = i == selected, onClick = { onSelect(i) }, shape = SegmentedButtonDefaults.itemShape(i, options.size), icon = {}) {
                Text(s, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

/** Chips in a scrolling row. */
@Composable
fun <T> ChipRow(items: List<T>, selected: T?, label: (T) -> String, onSelect: (T) -> Unit, modifier: Modifier = Modifier) {
    LazyRow(modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(items) { it ->
            FilterChip(selected = it == selected, onClick = { onSelect(it) }, label = { Text(label(it), maxLines = 1) })
        }
    }
}

@Composable
fun IconAction(icon: ImageVector, description: String, onClick: () -> Unit, enabled: Boolean = true, tint: Color = MaterialTheme.colorScheme.onSurface) {
    IconButton(onClick = onClick, enabled = enabled) {
        Icon(icon, description, tint = if (enabled) tint else tint.copy(alpha = 0.35f))
    }
}

val PaletteColors = listOf(
    0xFFFFFFFF, 0xFF000000, 0xFF9E9E9E, 0xFFE53935, 0xFFFF7043, 0xFFFFB300, 0xFFFDD835, 0xFF7CB342, 0xFF43A047,
    0xFF00ACC1, 0xFF1E88E5, 0xFF3949AB, 0xFF8E24AA, 0xFFD81B60, 0xFFF8BBD0, 0xFF795548,
).map { it.toInt() }

/** Preset colors in a row, plus a custom color (wheel) and optionally "none". */
@Composable
fun ColorPalette(selected: Int?, onPick: (Int?) -> Unit, modifier: Modifier = Modifier, allowNone: Boolean = false) {
    var custom by remember { mutableStateOf(false) }
    LazyRow(modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (allowNone) item {
            Swatch(null, selected == null) { onPick(null) }
        }
        item {
            Box(
                Modifier.size(34.dp).clip(CircleShape)
                    .background(Brush.sweepGradient(listOf(Color.Red, Color.Yellow, Color.Green, Color.Cyan, Color.Blue, Color.Magenta, Color.Red)))
                    .clickable { custom = true },
                contentAlignment = Alignment.Center,
            ) { Icon(AppIcons.Colorize, "Custom color", tint = Color.White, modifier = Modifier.size(16.dp)) }
        }
        items(PaletteColors) { c -> Swatch(c, selected == c) { onPick(c) } }
    }
    if (custom) ColorPickerDialog(selected ?: 0xFFFFFFFF.toInt(), onDismiss = { custom = false }) { onPick(it); custom = false }
}

@Composable
private fun Swatch(color: Int?, selected: Boolean, onClick: () -> Unit) {
    val ring = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
    Box(
        Modifier.size(34.dp).clip(CircleShape).border(if (selected) 3.dp else 1.dp, ring, CircleShape).padding(if (selected) 4.dp else 1.dp)
            .clip(CircleShape).background(color?.let { Color(it) } ?: Color.Transparent).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (color == null) Icon(AppIcons.Close, "None", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
    }
}

/** Hue, saturation and value, plus a hex code. */
@Composable
fun ColorPickerDialog(initial: Int, onDismiss: () -> Unit, onPick: (Int) -> Unit) {
    val hsv = remember { FloatArray(3).also { android.graphics.Color.colorToHSV(initial, it) } }
    var hue by remember { mutableFloatStateOf(hsv[0]) }
    var sat by remember { mutableFloatStateOf(hsv[1]) }
    var v by remember { mutableFloatStateOf(hsv[2]) }
    val color = android.graphics.Color.HSVToColor(floatArrayOf(hue, sat, v))
    var hex by remember(color) { mutableStateOf(String.format("%06X", color and 0xFFFFFF)) }
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton({ onPick(color) }) { Text("Done") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
        title = { Text("Custom color") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                val hueColor = Color(android.graphics.Color.HSVToColor(floatArrayOf(hue, 1f, 1f)))
                Canvas(
                    Modifier.fillMaxWidth().aspectRatio(1.6f).clip(RoundedCornerShape(12.dp))
                        .pointerInput(Unit) {
                            fun set(o: Offset) { sat = (o.x / size.width).coerceIn(0f, 1f); v = 1f - (o.y / size.height).coerceIn(0f, 1f) }
                            detectTapGestures { set(it) }
                        }
                        .pointerInput(Unit) {
                            detectDragGestures { ch, _ -> sat = (ch.position.x / size.width).coerceIn(0f, 1f); v = 1f - (ch.position.y / size.height).coerceIn(0f, 1f) }
                        },
                ) {
                    drawRect(Brush.horizontalGradient(listOf(Color.White, hueColor)))
                    drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black)))
                    drawCircle(Color.White, 10.dp.toPx(), Offset(sat * size.width, (1 - v) * size.height), style = Stroke(3.dp.toPx()))
                }
                Canvas(
                    Modifier.fillMaxWidth().height(28.dp).clip(CircleShape)
                        .pointerInput(Unit) { detectTapGestures { hue = (it.x / size.width * 360f).coerceIn(0f, 359.9f) } }
                        .pointerInput(Unit) { detectDragGestures { ch, _ -> hue = (ch.position.x / size.width * 360f).coerceIn(0f, 359.9f) } },
                ) {
                    drawRect(Brush.horizontalGradient((0..6).map { Color(android.graphics.Color.HSVToColor(floatArrayOf(it * 60f, 1f, 1f))) }))
                    drawCircle(Color.White, size.height / 2.4f, Offset(hue / 360f * size.width, size.height / 2), style = Stroke(3.dp.toPx()))
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(Modifier.size(44.dp).clip(CircleShape).background(Color(color)).border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape))
                    OutlinedTextField(
                        value = hex, singleLine = true, label = { Text("Hex") }, prefix = { Text("#") },
                        onValueChange = { t ->
                            hex = t.uppercase().filter { it.isDigit() || it in 'A'..'F' }.take(6)
                            if (hex.length == 6) {
                                val c = (0xFF000000 or hex.toLong(16)).toInt()
                                val out = FloatArray(3); android.graphics.Color.colorToHSV(c, out)
                                hue = out[0]; sat = out[1]; v = out[2]
                            }
                        },
                    )
                }
            }
        },
    )
}

/** The rainbow along a hue slider. */
val HueBrush: Brush = Brush.horizontalGradient((0..6).map { Color(android.graphics.Color.HSVToColor(floatArrayOf(it * 60f, 0.85f, 1f))) })
