package io.github.tanay7.photostudio.ui.editor

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign as UiTextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.tanay7.photostudio.engine.BrushKind
import io.github.tanay7.photostudio.engine.DrawLayer
import io.github.tanay7.photostudio.engine.FontChoice
import io.github.tanay7.photostudio.engine.ImageLayer
import io.github.tanay7.photostudio.engine.Layer
import io.github.tanay7.photostudio.engine.LayerBlend
import io.github.tanay7.photostudio.engine.ShapeKind
import io.github.tanay7.photostudio.engine.ShapeLayer
import io.github.tanay7.photostudio.engine.StickerLayer
import io.github.tanay7.photostudio.engine.TextAlign
import io.github.tanay7.photostudio.engine.TextLayer
import io.github.tanay7.photostudio.engine.TextStyleSpec
import io.github.tanay7.photostudio.render.LayerRenderer
import io.github.tanay7.photostudio.ui.components.ChipRow
import io.github.tanay7.photostudio.ui.components.ColorPalette
import io.github.tanay7.photostudio.ui.components.LabeledSlider
import io.github.tanay7.photostudio.ui.components.OptionButton
import io.github.tanay7.photostudio.ui.components.Segmented
import io.github.tanay7.photostudio.ui.theme.AppIcons
import kotlin.math.roundToInt

private fun FontChoice.compose(bold: Boolean = false, italic: Boolean = false) =
    FontFamily(LayerRenderer.typeface(TextStyleSpec(font = this, bold = bold, italic = italic)))

// ---------------------------------------------------------------------------------------------------------------
// Text

/** A text being written: a new one ([layer] null) or an existing layer. */
class TextEdit(val layer: TextLayer?)

@Composable
fun TextPanel(vm: EditorViewModel, ui: EditorUi, onEdit: (TextEdit) -> Unit) {
    val layer = ui.state.layers.firstOrNull { it.id == ui.selected } as? TextLayer
    var tab by rememberSaveable { mutableIntStateOf(0) }
    if (layer == null) {
        Column(Modifier.fillMaxWidth().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Button({ onEdit(TextEdit(null)) }) { Icon(AppIcons.Text, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Add text") }
            Hint("Tap a text on the photo to change it. Drag to move, pinch to resize and turn.")
        }
        return
    }
    val s = layer.style
    fun set(label: String?, f: (TextStyleSpec) -> TextStyleSpec) = vm.updateLayer(layer.id, label) { (it as TextLayer).copy(style = f(it.style)) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton({ onEdit(TextEdit(layer)) }) { Icon(AppIcons.Edit, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("Edit") }
            FilledTonalButton({ onEdit(TextEdit(null)) }) { Icon(AppIcons.Add, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("New text") }
        }
        Segmented(listOf("Font", "Color", "Style"), tab, { tab = it })
        when (tab) {
            0 -> {
                LazyRow(Modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(FontChoice.entries) { f ->
                        FilterChip(selected = f == s.font, onClick = { set("Font") { it.copy(font = f) } },
                            label = { Text(f.label, fontFamily = f.compose(), fontSize = 15.sp) })
                    }
                }
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                    OptionButton(AppIcons.Bold, "Bold", s.bold, { set("Bold") { it.copy(bold = !it.bold) } })
                    OptionButton(AppIcons.Italic, "Italic", s.italic, { set("Italic") { it.copy(italic = !it.italic) } })
                    OptionButton(AppIcons.AlignLeft, "Left", s.align == TextAlign.Left, { set("Align") { it.copy(align = TextAlign.Left) } })
                    OptionButton(AppIcons.AlignCenter, "Center", s.align == TextAlign.Center, { set("Align") { it.copy(align = TextAlign.Center) } })
                    OptionButton(AppIcons.AlignRight, "Right", s.align == TextAlign.Right, { set("Align") { it.copy(align = TextAlign.Right) } })
                }
            }
            1 -> {
                ColorPalette(s.color, { c -> if (c != null) set("Text color") { it.copy(color = c) } })
                LabeledSlider("Opacity", layer.opacity, { v -> vm.updateLayer(layer.id, null) { it.withCommon(opacity = v) } }, { vm.commit("Opacity") },
                    range = 0.05f..1f, default = 1f, valueText = "${(layer.opacity * 100).roundToInt()}%")
            }
            else -> {
                LabeledSlider("Outline", s.outline, { v -> set(null) { it.copy(outline = v) } }, { vm.commit("Outline") }, range = 0f..0.3f, valueText = "${(s.outline * 100).roundToInt()}")
                if (s.outline > 0f) ColorPalette(s.outlineColor, { c -> if (c != null) set("Outline color") { it.copy(outlineColor = c) } })
                SwitchRow("Shadow", s.shadow) { v -> set("Shadow") { it.copy(shadow = v) } }
                SwitchRow("Background", s.background) { v -> set("Background") { it.copy(background = v) } }
                if (s.background) ColorPalette(s.backgroundColor, { c -> if (c != null) set("Background color") { it.copy(backgroundColor = c) } })
                LabeledSlider("Letter spacing", s.letterSpacing, { v -> set(null) { it.copy(letterSpacing = v) } }, { vm.commit("Letter spacing") }, range = -0.1f..0.5f)
                LabeledSlider("Line spacing", s.lineSpacing, { v -> set(null) { it.copy(lineSpacing = v) } }, { vm.commit("Line spacing") }, range = 0.7f..2f, default = 1f,
                    valueText = String.format(java.util.Locale.US, "%.1f", s.lineSpacing))
            }
        }
    }
}

@Composable
fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(horizontal = 16.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Switch(checked, onChange)
    }
}

/** Writing a text: big, in its own font and color, over a dimmed photo, as in Samsung's and Instagram's editors. */
@Composable
fun TextEditorDialog(edit: TextEdit, onDismiss: () -> Unit, onDone: (String, TextStyleSpec) -> Unit) {
    var text by remember { mutableStateOf(edit.layer?.text ?: "") }
    var style by remember { mutableStateOf(edit.layer?.style ?: TextStyleSpec()) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(Color(0xCC000000)).imePadding()) {
            Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onDismiss) { Text("Cancel", color = Color.White) }
                Spacer(Modifier.weight(1f))
                Button({ if (text.isNotBlank()) onDone(text.trimEnd(), style) else onDismiss() }) { Text("Done") }
            }
            Box(Modifier.weight(1f).fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                BasicTextField(
                    value = text, onValueChange = { text = it },
                    textStyle = TextStyle(
                        color = Color(style.color), fontSize = 34.sp, fontFamily = style.font.compose(style.bold, style.italic),
                        fontWeight = if (style.bold) FontWeight.Bold else null, fontStyle = if (style.italic) FontStyle.Italic else null,
                        textAlign = when (style.align) { TextAlign.Left -> UiTextAlign.Start; TextAlign.Center -> UiTextAlign.Center; TextAlign.Right -> UiTextAlign.End },
                    ),
                    cursorBrush = SolidColor(Color.White),
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                    decorationBox = { inner ->
                        Box(contentAlignment = Alignment.Center) {
                            if (text.isEmpty()) Text("Type something", color = Color(0x88FFFFFF), fontSize = 34.sp, textAlign = UiTextAlign.Center, modifier = Modifier.fillMaxWidth())
                            inner()
                        }
                    },
                )
            }
            LazyRow(Modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(FontChoice.entries) { f ->
                    FilterChip(selected = f == style.font, onClick = { style = style.copy(font = f) }, label = { Text(f.label, fontFamily = f.compose(), color = Color.White) })
                }
            }
            Spacer(Modifier.height(8.dp))
            ColorPalette(style.color, { c -> if (c != null) style = style.copy(color = c) })
            Spacer(Modifier.height(16.dp))
        }
    }
}

// ---------------------------------------------------------------------------------------------------------------
// Stickers, shapes and photos

private val emojiSets: List<Pair<String, List<String>>> = listOf(
    "Smileys" to "😀 😁 😂 🤣 😊 😍 🥰 😘 😎 🤩 🥳 😇 🙂 😉 😜 🤪 😏 😴 🤔 🤫 😮 😱 😭 😡 🥺 🤗 🙄 😬 😷 🤠".split(' '),
    "Love" to "❤️ 🧡 💛 💚 💙 💜 🖤 🤍 💕 💖 💘 💝 💞 💓 💗 💋 😻 🌹 💐 💍 🫶".split(' '),
    "Hands" to "👍 👎 👏 🙌 🙏 👌 ✌️ 🤞 🤟 🤘 👋 💪 ✋ 👊 👉 👈 ☝️ 👇".split(' '),
    "Nature" to "🌸 🌺 🌻 🌼 🌷 🍀 🌿 🍁 🍂 🌈 ☀️ 🌙 ⭐ 🌟 ✨ ⚡ 🔥 💧 ❄️ 🌊 🌴 🐶 🐱 🦋 🐝 🦄".split(' '),
    "Food" to "🍕 🍔 🍟 🌮 🍣 🍩 🍪 🎂 🍰 🍦 🍓 🍉 🍎 🥑 ☕ 🍹 🍷 🥂 🍾".split(' '),
    "Party" to "🎉 🎊 🎈 🎁 🏆 🥇 🎵 🎶 🎮 📸 💯 ✅ ❌ ❗ ❓ 💥 💫 💤 💬 👑 💎 🚀 ✈️ 🏖️ 🎄 🎃".split(' '),
)

private val ShapeKind.icon: ImageVector get() = when (this) {
    ShapeKind.Rectangle -> AppIcons.Rectangle; ShapeKind.RoundRect -> AppIcons.CropSquare; ShapeKind.Oval -> AppIcons.Circle
    ShapeKind.Triangle -> AppIcons.Triangle; ShapeKind.Star -> AppIcons.Star; ShapeKind.Heart -> AppIcons.FavoriteFilled
    ShapeKind.Arrow -> AppIcons.Arrow; ShapeKind.Line -> AppIcons.Line; ShapeKind.Bubble -> AppIcons.Chat
}

@Composable
fun StickersPanel(vm: EditorViewModel, ui: EditorUi) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var set by rememberSaveable { mutableIntStateOf(0) }
    var shapeColor by remember { mutableStateOf(0xFFFFFFFF.toInt()) }
    val selected = ui.state.layers.firstOrNull { it.id == ui.selected }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> uri?.let { vm.addImage(it) } }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Segmented(listOf("Emoji", "Shapes", "Photo"), tab, { tab = it })
        when (tab) {
            0 -> {
                ChipRow(emojiSets.indices.toList(), set, { emojiSets[it].first }, { set = it })
                LazyVerticalGrid(GridCells.Adaptive(48.dp), Modifier.fillMaxWidth().heightIn(max = 200.dp), contentPadding = PaddingValues(horizontal = 12.dp)) {
                    items(emojiSets[set].second) { e ->
                        Box(Modifier.size(48.dp).clip(RoundedCornerShape(10.dp)).clickable { vm.addSticker(e) }, contentAlignment = Alignment.Center) {
                            Text(e, fontSize = 28.sp)
                        }
                    }
                }
            }
            1 -> {
                LazyRow(Modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = 10.dp)) {
                    items(ShapeKind.entries) { k -> OptionButton(k.icon, k.label, false, { vm.addShape(k, shapeColor) }) }
                }
                if (selected is ShapeLayer) {
                    SectionLabel("Fill")
                    ColorPalette(selected.fill, { c -> vm.updateLayer(selected.id, "Shape fill") { (it as ShapeLayer).copy(fill = c) } }, allowNone = true)
                    SectionLabel("Outline")
                    ColorPalette(selected.stroke, { c -> vm.updateLayer(selected.id, "Shape outline") { (it as ShapeLayer).copy(stroke = c) } }, allowNone = true)
                    LabeledSlider("Outline width", selected.strokeWidth, { v -> vm.updateLayer(selected.id, null) { (it as ShapeLayer).copy(strokeWidth = v) } }, { vm.commit("Outline width") },
                        range = 0.002f..0.05f, valueText = "${(selected.strokeWidth * 1000).roundToInt()}")
                } else {
                    SectionLabel("Color for new shapes")
                    ColorPalette(shapeColor, { c -> if (c != null) shapeColor = c })
                }
            }
            else -> {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                    Button({ pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) {
                        Icon(AppIcons.AddPhoto, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Add a photo on top")
                    }
                }
                Hint("Placed photos are layers: change how they blend in Layers.")
            }
        }
        if (selected != null && selected !is DrawLayer && (tab != 1 || selected !is ShapeLayer)) LayerQuickControls(vm, selected)
    }
}

/** Opacity and blend mode of the chosen layer. */
@Composable
fun LayerQuickControls(vm: EditorViewModel, layer: Layer) {
    LabeledSlider("Opacity", layer.opacity, { v -> vm.updateLayer(layer.id, null) { it.withCommon(opacity = v) } }, { vm.commit("Opacity") },
        range = 0.05f..1f, default = 1f, valueText = "${(layer.opacity * 100).roundToInt()}%")
    ChipRow(LayerBlend.entries, layer.blend, { it.label }, { b -> vm.updateLayer(layer.id, "Blend: ${b.label}") { it.withCommon(blend = b) } })
}

// ---------------------------------------------------------------------------------------------------------------
// Draw

private val BrushKind.icon: ImageVector get() = when (this) {
    BrushKind.Pen -> AppIcons.Pen; BrushKind.Marker -> AppIcons.Marker; BrushKind.Highlighter -> AppIcons.Highlighter
    BrushKind.Neon -> AppIcons.Flare; BrushKind.Spray -> AppIcons.BlurOn; BrushKind.Eraser -> AppIcons.Eraser
    BrushKind.Line -> AppIcons.Line; BrushKind.Arrow -> AppIcons.Arrow; BrushKind.Rectangle -> AppIcons.Rectangle; BrushKind.Oval -> AppIcons.Circle
}

@Composable
fun DrawPanel(vm: EditorViewModel, ui: EditorUi) {
    val b = ui.brush
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        LazyRow(Modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = 10.dp)) {
            items(BrushKind.entries) { k -> OptionButton(k.icon, k.label, k == b.kind, { vm.setBrush(b.copy(kind = k)) }) }
        }
        if (b.kind != BrushKind.Eraser) ColorPalette(b.color, { c -> if (c != null) vm.setBrush(b.copy(color = c)) })
        LabeledSlider("Size", b.size, { vm.setBrush(b.copy(size = it)) }, {}, range = 0.002f..0.08f, default = 0.012f, valueText = "${(b.size * 1000).roundToInt()}")
        if (b.kind != BrushKind.Eraser) LabeledSlider("Opacity", b.opacity, { vm.setBrush(b.copy(opacity = it)) }, {}, range = 0.1f..1f, default = 1f, valueText = "${(b.opacity * 100).roundToInt()}%")
        Hint(if (b.kind == BrushKind.Eraser) "The eraser removes drawing only, never the photo." else "Draw with one finger; use two to zoom.")
    }
}

// ---------------------------------------------------------------------------------------------------------------
// Layers and history

private fun Layer.icon(): ImageVector = when (this) {
    is TextLayer -> AppIcons.Text; is StickerLayer -> AppIcons.Emoji; is ShapeLayer -> AppIcons.Shapes
    is ImageLayer -> AppIcons.Image; is DrawLayer -> AppIcons.Brush
}

/** Photoshop's Layers panel: top layer first, the photo at the bottom; show/hide, order, opacity, blend, copy, delete. */
@Composable
fun LayersSheet(vm: EditorViewModel, ui: EditorUi, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = MaterialTheme.colorScheme.surfaceContainer) {
        Text("Layers", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
        val layers = ui.state.layers.asReversed()
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 520.dp)) {
            if (layers.isEmpty()) item { Hint("No layers yet. Add text, stickers, shapes, drawings or photos and they appear here.") }
            itemsIndexed(layers, key = { _, l -> l.id }) { i, l ->
                val sel = l.id == ui.selected
                Column(Modifier.fillMaxWidth().background(if (sel) MaterialTheme.colorScheme.primary.copy(alpha = 0.12f) else Color.Transparent)) {
                    Row(Modifier.fillMaxWidth().clickable { vm.select(if (sel) null else l.id) }.padding(start = 8.dp, end = 4.dp, top = 2.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconButton({ vm.updateLayer(l.id, if (l.visible) "Hide layer" else "Show layer") { it.withCommon(visible = !it.visible) } }) {
                            Icon(if (l.visible) AppIcons.Visibility else AppIcons.VisibilityOff, "Show or hide")
                        }
                        Box(Modifier.size(36.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest), contentAlignment = Alignment.Center) {
                            if (l is StickerLayer) Text(l.emoji, fontSize = 20.sp) else Icon(l.icon(), null, Modifier.size(20.dp))
                        }
                        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                            Text(l.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${l.blend.label} · ${(l.opacity * 100).roundToInt()}%", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        IconButton({ vm.moveLayer(l.id, up = true) }, enabled = i > 0) { Icon(AppIcons.ArrowUp, "Bring forward") }
                        IconButton({ vm.moveLayer(l.id, up = false) }, enabled = i < layers.size - 1) { Icon(AppIcons.ArrowDown, "Send backward") }
                        IconButton({ vm.duplicateLayer(l.id) }) { Icon(AppIcons.Copy, "Duplicate") }
                        IconButton({ vm.deleteLayer(l.id) }) { Icon(AppIcons.Delete, "Delete") }
                    }
                    if (sel) { LayerQuickControls(vm, l); Spacer(Modifier.height(8.dp)) }
                }
            }
            item {
                Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(AppIcons.Lock, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(16.dp))
                    Text("Background (the photo)", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
fun HistorySheet(vm: EditorViewModel, ui: EditorUi, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = MaterialTheme.colorScheme.surfaceContainer) {
        Text("History", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
        Hint("Tap a step to go back to it. Making a change from there replaces the steps after it.")
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 520.dp)) {
            itemsIndexed(ui.history.entries) { i, e ->
                val cur = i == ui.history.index
                Row(
                    Modifier.fillMaxWidth().clickable { vm.jump(i) }.background(if (cur) MaterialTheme.colorScheme.primary.copy(alpha = 0.14f) else Color.Transparent)
                        .padding(horizontal = 20.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(10.dp).clip(CircleShape).background(if (i <= ui.history.index) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant))
                    Spacer(Modifier.width(16.dp))
                    Text(e.label, style = MaterialTheme.typography.bodyLarge, color = if (i <= ui.history.index) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                        fontWeight = if (cur) FontWeight.SemiBold else null)
                }
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}
