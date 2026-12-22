package io.github.tanay7.photostudio.ui.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import io.github.tanay7.photostudio.core.Images
import io.github.tanay7.photostudio.core.SaveFormat
import io.github.tanay7.photostudio.engine.Backdrop
import io.github.tanay7.photostudio.engine.FitMode
import io.github.tanay7.photostudio.engine.OutputSpec
import io.github.tanay7.photostudio.engine.PresetGroup
import io.github.tanay7.photostudio.engine.SizePreset
import io.github.tanay7.photostudio.engine.SizePresets
import io.github.tanay7.photostudio.render.Exporter
import io.github.tanay7.photostudio.ui.components.ChipRow
import io.github.tanay7.photostudio.ui.components.ColorPalette
import io.github.tanay7.photostudio.ui.components.LabeledSlider
import io.github.tanay7.photostudio.ui.components.Segmented
import io.github.tanay7.photostudio.ui.theme.AppIcons
import kotlin.math.roundToInt

private fun iconOf(p: SizePreset): ImageVector = when (p.icon) {
    "chat" -> AppIcons.Chat; "camera" -> AppIcons.Camera; "groups" -> AppIcons.Groups; "tag" -> AppIcons.Tag; "work" -> AppIcons.Work
    "video" -> AppIcons.Video; "music" -> AppIcons.MusicNote; "pin" -> AppIcons.PushPin; "badge" -> AppIcons.Badge; "file" -> AppIcons.File
    else -> AppIcons.Image
}

/**
 * Resize: the original size, a percentage or exact pixels, or a ready-made size for a profile picture, post, story,
 * banner, thumbnail or print. A ready-made size fills its shape from the crop (move the crop to choose what shows), or
 * fits the whole photo on a blurred copy of itself, a color or transparency ("full photo, no crop").
 */
@Composable
fun ResizePanel(vm: EditorViewModel, ui: EditorUi) {
    val out = ui.state.output
    val (w, h) = Exporter.outputSize(ui.origW, ui.origH, ui.state)
    var custom by remember { mutableStateOf(false) }
    val preset = SizePresets[out.presetId]
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Saves at $w × $h", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(preset?.title ?: if (out.width > 0) "Custom size" else if (out.scalePercent != 100) "${out.scalePercent}% of the crop" else "Full resolution",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            FilterChip(selected = out.isOriginal && preset == null, onClick = { vm.setPreset(null) }, label = { Text("Original") })
            Spacer(Modifier.width(8.dp))
            FilterChip(selected = preset == null && !out.isOriginal, onClick = { custom = true }, label = { Text("Custom…") })
        }
        if (preset != null) {
            Segmented(FitMode.entries.map { it.label }, out.fit.ordinal, { i ->
                val fit = FitMode.entries[i]
                vm.setOutput(fit.label) { it.copy(fit = fit) }
                if (fit == FitMode.Fill) vm.setPreset(preset)
            })
            when (out.fit) {
                FitMode.Fill -> Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                    OutlinedButton({ vm.selectTool(Tool.Crop) }) { Icon(AppIcons.Crop, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Choose what shows") }
                }
                FitMode.Fit -> {
                    ChipRow(Backdrop.entries, out.backdrop, { it.label }, { b -> vm.setOutput("Backdrop: ${b.label}") { it.copy(backdrop = b) } })
                    if (out.backdrop == Backdrop.Color) ColorPalette(out.backdropColor, { c -> if (c != null) vm.setOutput("Backdrop color") { it.copy(backdropColor = c) } })
                }
                FitMode.Stretch -> Hint("Stretching changes the photo's proportions.")
            }
            if (preset.circle) SwitchRow("Save as a circle (transparent corners)", out.saveRound) { v -> vm.setOutput("Round") { it.copy(saveRound = v) } }
        }
        for (g in PresetGroup.entries) {
            SectionLabel(g.title)
            LazyRow(Modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(SizePresets.all.filter { it.group == g }, key = { it.id }) { p -> PresetCard(p, p.id == out.presetId) { vm.setPreset(p) } }
            }
        }
        Spacer(Modifier.height(8.dp))
    }
    if (custom) CustomSizeDialog(w, h, out, onDismiss = { custom = false }) { spec -> vm.setOutput("Custom size") { spec }; custom = false }
}

@Composable
private fun PresetCard(p: SizePreset, selected: Boolean, onClick: () -> Unit) {
    val c = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
    Column(
        Modifier.widthIn(min = 120.dp).clip(RoundedCornerShape(14.dp)).border(if (selected) 2.dp else 1.dp, c, RoundedCornerShape(14.dp))
            .background(if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.12f) else Color.Transparent).clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(iconOf(p), null, Modifier.size(18.dp), tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
            if (p.circle) Text("  ◯", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.height(6.dp))
        Text(p.title, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(p.subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun CustomSizeDialog(w: Int, h: Int, current: OutputSpec, onDismiss: () -> Unit, onSet: (OutputSpec) -> Unit) {
    var width by remember { mutableStateOf(w.toString()) }
    var height by remember { mutableStateOf(h.toString()) }
    var lock by remember { mutableStateOf(true) }
    val ratio = w.toFloat() / h.coerceAtLeast(1)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Custom size") },
        confirmButton = {
            TextButton({
                val nw = width.toIntOrNull()?.coerceIn(1, 20000); val nh = height.toIntOrNull()?.coerceIn(1, 20000)
                if (nw != null && nh != null) onSet(OutputSpec(width = nw, height = nh, fit = if (lock) FitMode.Stretch else current.fit, backdrop = current.backdrop))
            }) { Text("Set") }
        },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Percentage of the crop", style = MaterialTheme.typography.labelLarge)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(SizePresets.percents) { p -> FilterChip(selected = current.width == 0 && current.scalePercent == p, onClick = { onSet(OutputSpec(scalePercent = p)) }, label = { Text("$p%") }) }
                }
                Text("Long edge", style = MaterialTheme.typography.labelLarge)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(SizePresets.longEdges) { e ->
                        FilterChip(selected = false, onClick = {
                            val (nw, nh) = if (w >= h) e to (e / ratio).roundToInt().coerceAtLeast(1) else (e * ratio).roundToInt().coerceAtLeast(1) to e
                            onSet(OutputSpec(width = nw, height = nh, fit = FitMode.Stretch))
                        }, label = { Text("$e px") })
                    }
                }
                Text("Exact size", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(width, { t -> width = t.filter(Char::isDigit).take(5); if (lock) width.toIntOrNull()?.let { height = (it / ratio).roundToInt().toString() } },
                        Modifier.weight(1f), label = { Text("Width") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                    Text("×")
                    OutlinedTextField(height, { t -> height = t.filter(Char::isDigit).take(5); if (lock) height.toIntOrNull()?.let { width = (it * ratio).roundToInt().toString() } },
                        Modifier.weight(1f), label = { Text("Height") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                }
                Row(Modifier.clickable { lock = !lock }, verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(lock, { lock = it })
                    Text("Keep proportions")
                }
            }
        },
    )
}

/**
 * Save: format, quality, an optional size limit (the highest quality that fits), and what happens to the photo's
 * information (date, camera, location). Saves a copy in Pictures/Photo Studio, shares, saves where you choose, or
 * replaces the original.
 */
@Composable
fun SaveDialog(vm: EditorViewModel, ui: EditorUi, canReplace: Boolean, onDismiss: () -> Unit, onSave: (SaveOptions, SaveTargetKind) -> Unit) {
    var o by remember { mutableStateOf(vm.lastOptions()) }
    val needsAlpha = ui.state.output.saveRound || (ui.state.output.fit == FitMode.Fit && ui.state.output.backdrop == Backdrop.Transparent && ui.state.output.width > 0) ||
        (ui.state.effects.border.radius > 0f && ui.state.effects.border.width == 0f)
    if (needsAlpha && !o.format.alpha) o = o.copy(format = SaveFormat.Png)
    val formats = SaveFormat.entries.filter { (it != SaveFormat.Heif || Images.heifEncoder) && (it != SaveFormat.Avif || Images.avifEncoder) }
    val (w, h) = vm.outputSize()
    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical = 20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Save", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(horizontal = 24.dp))
                Text("$w × $h · ${Exporter.megapixels(w, h)}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 24.dp))
                SectionLabel("Format")
                ChipRow(formats, o.format, { it.label }, { f -> o = o.copy(format = f) })
                if (needsAlpha) Hint("This picture has transparent parts, so it's saved as PNG or WebP.")
                if (o.format.lossy) LabeledSlider("Quality", o.quality / 100f, { o = o.copy(quality = (it * 100).roundToInt().coerceIn(40, 100)) }, {}, range = 0.4f..1f, default = 0.92f, valueText = "${o.quality}")
                SectionLabel("File size")
                ChipRow(listOf(0, 100, 200, 500, 1024, 2048, 5120), o.maxKb, { if (it == 0) "No limit" else if (it < 1024) "Under $it KB" else "Under ${it / 1024} MB" }, { o = o.copy(maxKb = it) })
                SwitchRow("Keep photo information", o.keepMetadata) { o = o.copy(keepMetadata = it) }
                if (o.keepMetadata) SwitchRow("Remove location", o.removeLocation) { o = o.copy(removeLocation = it) }
                Spacer(Modifier.height(4.dp))
                Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Button({ onSave(o, SaveTargetKind.Copy) }, Modifier.fillMaxWidth()) { Icon(AppIcons.Save, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Save a copy") }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedButton({ onSave(o, SaveTargetKind.Share) }, Modifier.weight(1f)) { Text("Share") }
                        OutlinedButton({ onSave(o, SaveTargetKind.SaveAs) }, Modifier.weight(1f)) { Text("Save as…") }
                    }
                    // Only in the format the picture has: its name says what it is.
                    if (canReplace && !ui.animated && o.format.holds(ui.mime)) TextButton({ onSave(o, SaveTargetKind.Replace) }, Modifier.fillMaxWidth()) { Text("Replace original") }
                }
            }
        }
    }
}

enum class SaveTargetKind { Copy, Share, SaveAs, Replace }
