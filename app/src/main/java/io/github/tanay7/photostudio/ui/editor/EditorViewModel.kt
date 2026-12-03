package io.github.tanay7.photostudio.ui.editor

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.tanay7.photostudio.core.Images
import io.github.tanay7.photostudio.core.SaveFormat
import io.github.tanay7.photostudio.engine.AspectPreset
import io.github.tanay7.photostudio.engine.AutoEnhance
import io.github.tanay7.photostudio.engine.BrushStroke
import io.github.tanay7.photostudio.engine.CancelToken
import io.github.tanay7.photostudio.engine.DrawLayer
import io.github.tanay7.photostudio.engine.EditState
import io.github.tanay7.photostudio.engine.GeometryMath
import io.github.tanay7.photostudio.engine.History
import io.github.tanay7.photostudio.engine.ImageLayer
import io.github.tanay7.photostudio.engine.Layer
import io.github.tanay7.photostudio.engine.NRect
import io.github.tanay7.photostudio.engine.OutputSpec
import io.github.tanay7.photostudio.engine.Retouch
import io.github.tanay7.photostudio.engine.RetouchStroke
import io.github.tanay7.photostudio.engine.RetouchTool
import io.github.tanay7.photostudio.engine.ShapeKind
import io.github.tanay7.photostudio.engine.ShapeLayer
import io.github.tanay7.photostudio.engine.SizePreset
import io.github.tanay7.photostudio.engine.StickerLayer
import io.github.tanay7.photostudio.engine.TextLayer
import io.github.tanay7.photostudio.engine.TextStyleSpec
import io.github.tanay7.photostudio.render.Exporter
import io.github.tanay7.photostudio.render.PreviewEngine
import io.github.tanay7.photostudio.render.PreviewFrame
import io.github.tanay7.photostudio.ui.gallery.Settings
import io.github.tanay7.photostudio.ui.theme.AppIcons
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** The editor's tools, in tool-bar order. */
enum class Tool(val label: String, val icon: ImageVector) {
    Crop("Crop", AppIcons.CropRotate), Filters("Filters", AppIcons.Filters), Adjust("Adjust", AppIcons.Tune),
    Curves("Curves", AppIcons.Curves), Color("Color", AppIcons.Palette), Retouch("Retouch", AppIcons.Healing),
    Effects("Effects", AppIcons.Effects), Text("Text", AppIcons.Text), Stickers("Stickers", AppIcons.Emoji),
    Draw("Draw", AppIcons.Brush), Resize("Resize", AppIcons.Resize),
}

/** Where a save goes. */
sealed interface SaveTarget {
    data object Copy : SaveTarget
    data object Share : SaveTarget
    data class To(val uri: Uri) : SaveTarget
    data object Replace : SaveTarget
}

data class SaveOptions(
    val format: SaveFormat = SaveFormat.Jpeg,
    val quality: Int = 92,
    /** Keep the file under this many kilobytes (0 = no limit). */
    val maxKb: Int = 0,
    val keepMetadata: Boolean = true,
    val removeLocation: Boolean = false,
)

data class RetouchSettings(val tool: RetouchTool = RetouchTool.Heal, val size: Float = 0.04f, val hardness: Float = 0.5f, val strength: Float = 1f)
data class BrushSettings(val kind: io.github.tanay7.photostudio.engine.BrushKind = io.github.tanay7.photostudio.engine.BrushKind.Pen, val color: Int = 0xFFE53935.toInt(), val size: Float = 0.012f, val opacity: Float = 1f)

data class EditorUi(
    val loading: Boolean = true,
    val error: String? = null,
    val name: String = "",
    val mime: String? = null,
    /** The original's size, as displayed. */
    val origW: Int = 0,
    val origH: Int = 0,
    /** The preview source's size (the frame's pixels for layer and retouch math). */
    val previewW: Int = 0,
    val previewH: Int = 0,
    val history: History = History(),
    val state: EditState = EditState(),
    val tool: Tool = Tool.Crop,
    val selected: Long? = null,
    val aspect: AspectPreset = AspectPreset.Free,
    val retouch: RetouchSettings = RetouchSettings(),
    /** Clone's source point, normalized to the original, while it is being set. */
    val cloneSource: Pair<Float, Float>? = null,
    val brush: BrushSettings = BrushSettings(),
    val saving: Boolean = false,
    val progress: Float = 0f,
    val message: String? = null,
    val saved: Uri? = null,
    /** The edit as last saved: leaving with anything else asks first. */
    val savedState: EditState = EditState(),
) {
    val dirty: Boolean get() = state != savedState
}

class EditorViewModel(app: Application) : AndroidViewModel(app) {
    private val context get() = getApplication<Application>()
    private val settings = Settings.of(app)
    private val _ui = MutableStateFlow(EditorUi())
    val ui: StateFlow<EditorUi> = _ui.asStateFlow()

    private val _frame = MutableStateFlow<PreviewFrame?>(null)
    val frame: StateFlow<PreviewFrame?> = _frame.asStateFlow()

    private val _thumbs = MutableStateFlow<List<Pair<String, Bitmap>>>(emptyList())
    val thumbs: StateFlow<List<Pair<String, Bitmap>>> = _thumbs.asStateFlow()

    private val _final = MutableStateFlow<Bitmap?>(null)
    val finalPreview: StateFlow<Bitmap?> = _final.asStateFlow()

    /** Bitmaps of photos placed as layers, by URI. */
    val overlays = mutableStateMapOf<String, Bitmap>()

    var engine: PreviewEngine? = null
        private set
    private var uri: Uri? = null
    private val render = Dispatchers.Default.limitedParallelism(1)
    private val requests = MutableStateFlow<Pair<EditState, Boolean>?>(null)
    private var nextId = 1L
    private var saveJob: Job? = null

    init {
        viewModelScope.launch(render) {
            requests.collectLatest { r ->
                val e = engine ?: return@collectLatest
                if (r == null) return@collectLatest
                val token = CancelToken()
                val handle = kotlin.coroutines.coroutineContext.job.invokeOnCompletion { token.cancel() }
                try {
                    _frame.value = e.render(r.first, r.second, token)
                } catch (_: CancellationException) {
                } finally {
                    handle.dispose()
                }
            }
        }
    }

    /** Opens [u] (once per screen). [preview] lets tests hand in a picture. */
    fun open(u: Uri, mime: String?, previewMaxSide: Int, preview: Bitmap? = null) {
        if (uri == u) return
        uri = u
        val saved = settings.int("retouch_tool", 0)
        viewModelScope.launch {
            try {
                val (bmp, name, probe) = withContext(Dispatchers.IO) {
                    val b = preview ?: Images.decode(context, u, maxSide = previewMaxSide)
                    val p = if (preview != null) Images.Probe(b.width, b.height, mime) else Images.probe(context, u)
                    Triple(b, if (preview != null) "Sample.jpg" else Images.displayName(context, u), p)
                }
                engine = PreviewEngine(bmp)
                _ui.update {
                    it.copy(
                        loading = false, name = name, mime = mime ?: probe.mime, origW = max(1, probe.width), origH = max(1, probe.height),
                        previewW = bmp.width, previewH = bmp.height, retouch = it.retouch.copy(tool = RetouchTool.entries.getOrElse(saved) { RetouchTool.Heal }),
                    )
                }
                requestRender()
            } catch (e: Exception) {
                _ui.update { it.copy(loading = false, error = e.message ?: "This picture couldn't be opened.") }
            }
        }
    }

    // ------------------------------------------------------------------------------------------------------------
    // Editing

    private fun requestRender() {
        val u = _ui.value
        requests.value = u.state to (u.tool == Tool.Crop)
        if (u.tool == Tool.Filters) refreshThumbs()
        if (u.tool == Tool.Resize) refreshFinal()
    }

    /** Shows [s] live, without a history step (while a slider or a handle is being dragged). */
    fun preview(s: EditState) {
        _ui.update { it.copy(state = s) }
        requestRender()
    }

    /** Makes the live state a history step called [label]. */
    fun commit(label: String) {
        _ui.update { it.copy(history = it.history.push(label, it.state)) }
    }

    /** A change that is a step by itself (a button, a chip). */
    fun apply(label: String, f: (EditState) -> EditState) {
        preview(f(_ui.value.state))
        commit(label)
    }

    fun undo() { _ui.update { val h = it.history.undo(); it.copy(history = h, state = h.current) }; fixSelection(); requestRender() }
    fun redo() { _ui.update { val h = it.history.redo(); it.copy(history = h, state = h.current) }; fixSelection(); requestRender() }
    fun jump(i: Int) { _ui.update { val h = it.history.jump(i); it.copy(history = h, state = h.current) }; fixSelection(); requestRender() }

    private fun fixSelection() = _ui.update { u -> if (u.selected != null && u.state.layers.none { it.id == u.selected }) u.copy(selected = null) else u }

    fun selectTool(t: Tool) {
        val was = _ui.value.tool
        _ui.update { it.copy(tool = t, selected = if (t == Tool.Crop) null else it.selected, cloneSource = null) }
        if ((was == Tool.Crop) != (t == Tool.Crop) || t == Tool.Filters || t == Tool.Resize) requestRender()
    }

    fun select(id: Long?) = _ui.update { it.copy(selected = id) }
    fun dismissMessage() = _ui.update { it.copy(message = null) }
    fun setRetouch(r: RetouchSettings) { _ui.update { it.copy(retouch = r, cloneSource = if (r.tool == RetouchTool.Clone) it.cloneSource else null) }; settings.putInt("retouch_tool", r.tool.ordinal) }
    fun setBrush(b: BrushSettings) = _ui.update { it.copy(brush = b) }
    fun setCloneSource(p: Pair<Float, Float>?) = _ui.update { it.copy(cloneSource = p) }

    fun autoEnhance() {
        val e = engine ?: return
        viewModelScope.launch(render) {
            val (w, h) = e.geometrySize
            val a = AutoEnhance.suggest(e.geometryPixels, w, h)
            withContext(Dispatchers.Main) { apply("Auto enhance") { it.copy(adjust = a.copy(sharpness = it.adjust.sharpness, grain = it.adjust.grain, vignette = it.adjust.vignette)) } }
        }
    }

    // Geometry ----------------------------------------------------------------------------------------------------

    private fun frameSize(s: EditState = _ui.value.state): Pair<Int, Int> {
        val u = _ui.value
        return GeometryMath.frameSize(u.previewW, u.previewH, s.geometry)
    }

    /** A quarter turn of the picture as the user sees it (so with one flip on, the frame turns the other way). */
    private fun turned(s: EditState, clockwise: Boolean): EditState {
        val g = s.geometry
        val c = g.crop
        val oneFlip = g.flipH != g.flipV
        val dq = if (clockwise != oneFlip) 1 else 3
        val crop = if (clockwise) NRect(1 - c.bottom, c.left, 1 - c.top, c.right) else NRect(c.top, 1 - c.right, c.bottom, 1 - c.left)
        return s.copy(geometry = g.copy(quarterTurns = (g.quarterTurns + dq) % 4, crop = crop), layers = s.layers.map { turnLayer(it, clockwise) })
    }

    private fun flipped(s: EditState, horizontal: Boolean): EditState {
        val g = s.geometry; val c = g.crop
        val crop = if (horizontal) NRect(1 - c.right, c.top, 1 - c.left, c.bottom) else NRect(c.left, 1 - c.bottom, c.right, 1 - c.top)
        val layers = s.layers.map { l ->
            if (l is DrawLayer) l.copy(strokes = l.strokes.map { st ->
                BrushStroke(st.kind, st.color, st.size, st.opacity, FloatArray(st.points.size) { i ->
                    if ((i % 2 == 0) == horizontal) 1 - st.points[i] else st.points[i]
                }, st.seed)
            }) else {
                val t = l.transform
                l.withCommon(transform = if (horizontal) t.copy(cx = 1 - t.cx, rotation = -t.rotation) else t.copy(cy = 1 - t.cy, rotation = -t.rotation))
            }
        }
        return s.copy(geometry = if (horizontal) g.copy(flipH = !g.flipH, crop = crop) else g.copy(flipV = !g.flipV, crop = crop), layers = layers)
    }

    fun turn(clockwise: Boolean) {
        apply(if (clockwise) "Rotate right" else "Rotate left") { turned(it, clockwise) }
        _ui.update { u -> val a = u.aspect; u.copy(aspect = if (a.isFree || a.isOriginal || a.w == a.h) a else AspectPreset("${a.h}:${a.w}", a.h, a.w)) }
    }

    private fun turnLayer(l: Layer, cw: Boolean): Layer {
        if (l is DrawLayer) return l.copy(strokes = l.strokes.map { s ->
            BrushStroke(s.kind, s.color, s.size, s.opacity, FloatArray(s.points.size).also { o ->
                for (i in s.points.indices step 2) { val (x, y) = GeometryMath.turnPoint(s.points[i], s.points[i + 1], cw); o[i] = x; o[i + 1] = y }
            }, s.seed)
        })
        val t = l.transform
        val (x, y) = GeometryMath.turnPoint(t.cx, t.cy, cw)
        return l.withCommon(transform = t.copy(cx = x, cy = y, rotation = t.rotation + if (cw) 90f else -90f))
    }

    fun flip(horizontal: Boolean) = apply(if (horizontal) "Flip" else "Flip vertical") { flipped(it, horizontal) }

    fun setAspect(a: AspectPreset) {
        _ui.update { it.copy(aspect = a) }
        if (a.isFree) return
        val (fw, fh) = frameSize()
        val ratio = a.ratio(fw.toFloat() / fh) ?: return
        apply("Crop ${a.label}") { s -> s.copy(geometry = s.geometry.copy(crop = GeometryMath.cropForAspect(fw, fh, ratio, s.geometry.crop))) }
    }

    fun resetGeometry() {
        _ui.update { it.copy(aspect = AspectPreset.Free) }
        apply("Reset crop") { s ->
            // Undo flips and turns through the same moves, so layers follow the picture back.
            var out = s
            if (out.geometry.flipH) out = flipped(out, true)
            if (out.geometry.flipV) out = flipped(out, false)
            while (out.geometry.quarterTurns != 0) out = turned(out, false)
            out.copy(geometry = io.github.tanay7.photostudio.engine.Geometry())
        }
    }

    // Layers --------------------------------------------------------------------------------------------------------

    private fun newId() = System.nanoTime() xor (nextId++ shl 40)

    private fun addLayer(label: String, l: Layer) {
        apply(label) { it.copy(layers = it.layers + l) }
        _ui.update { it.copy(selected = l.id) }
    }

    /** Where a new layer goes: the middle of what is shown (the crop). */
    private fun center(): Pair<Float, Float> = _ui.value.state.geometry.crop.let { it.centerX to it.centerY }

    /** A new layer's size relative to the frame, so it covers about the same part of the crop whatever its size. */
    private fun cropScale(): Float = _ui.value.state.geometry.crop.let { min(it.width, it.height) }.coerceIn(0.1f, 1f)

    fun addText(text: String, style: TextStyleSpec) {
        val (cx, cy) = center()
        addLayer("Add text", TextLayer(newId(), text, style.copy(size = style.size * cropScale()), io.github.tanay7.photostudio.engine.LayerTransform(cx, cy)))
    }

    fun addSticker(emoji: String) {
        val (cx, cy) = center()
        addLayer("Add sticker", StickerLayer(newId(), emoji, 0.22f * cropScale(), io.github.tanay7.photostudio.engine.LayerTransform(cx, cy)))
    }

    fun addShape(kind: ShapeKind, color: Int) {
        val (cx, cy) = center()
        val k = cropScale()
        val (w, h) = when (kind) { ShapeKind.Arrow -> 0.4f to 0.18f; ShapeKind.Line -> 0.4f to 0.02f; ShapeKind.Bubble -> 0.4f to 0.3f; else -> 0.3f to 0.3f }
        val filled = kind in setOf(ShapeKind.Heart, ShapeKind.Star, ShapeKind.Arrow, ShapeKind.Bubble)
        addLayer("Add shape", ShapeLayer(newId(), kind, w * k, h * k, fill = if (filled) color else null, stroke = if (filled) null else color,
            strokeWidth = 0.012f * k, transform = io.github.tanay7.photostudio.engine.LayerTransform(cx, cy)))
    }

    fun addImage(u: Uri) {
        viewModelScope.launch {
            val bmp = withContext(Dispatchers.IO) { runCatching { Images.decode(context, u, maxSide = 1600) }.getOrNull() } ?: run {
                _ui.update { it.copy(message = "That photo couldn't be opened.") }; return@launch
            }
            overlays[u.toString()] = bmp
            val (cx, cy) = center()
            addLayer("Add photo", ImageLayer(newId(), u.toString(), 0.5f * cropScale(), bmp.width.toFloat() / bmp.height, io.github.tanay7.photostudio.engine.LayerTransform(cx, cy)))
        }
    }

    fun updateLayer(id: Long, label: String?, f: (Layer) -> Layer) {
        val s = _ui.value.state
        val next = s.copy(layers = s.layers.map { if (it.id == id) f(it) else it })
        preview(next)
        if (label != null) commit(label)
    }

    fun deleteLayer(id: Long) { apply("Delete layer") { s -> s.copy(layers = s.layers.filterNot { it.id == id }) }; select(null) }

    fun duplicateLayer(id: Long) {
        val l = _ui.value.state.layers.firstOrNull { it.id == id } ?: return
        val t = l.transform
        addLayer("Duplicate layer", l.withId(newId()).withCommon(transform = t.copy(cx = (t.cx + 0.04f).coerceAtMost(1f), cy = (t.cy + 0.04f).coerceAtMost(1f))))
    }

    fun moveLayer(id: Long, up: Boolean) = apply(if (up) "Bring forward" else "Send backward") { s ->
        val i = s.layers.indexOfFirst { it.id == id }
        val j = if (up) i + 1 else i - 1
        if (i < 0 || j !in s.layers.indices) s else s.copy(layers = s.layers.toMutableList().also { val t = it[i]; it[i] = it[j]; it[j] = t })
    }

    /** Adds a stroke to the top drawing layer (making one if the top layer isn't a drawing). */
    fun addStroke(st: BrushStroke) {
        val s = _ui.value.state
        val top = s.layers.lastOrNull()
        val layers = if (top is DrawLayer) s.layers.dropLast(1) + top.copy(strokes = top.strokes + st) else s.layers + DrawLayer(newId(), listOf(st))
        apply(if (st.kind == io.github.tanay7.photostudio.engine.BrushKind.Eraser) "Erase" else "Draw") { it.copy(layers = layers) }
    }

    /** Adds a retouch stroke; spot heal first finds where to copy from, on the preview. */
    fun addRetouch(st: RetouchStroke) {
        val e = engine ?: return
        viewModelScope.launch(render) {
            var stroke = st
            if (st.tool == RetouchTool.Heal) {
                val px = Retouch.toPixels(st, e.width, e.height)
                val (dx, dy) = Retouch.findHealSource(e.retouchedSource, e.width, e.height, px)
                stroke = RetouchStroke(st.tool, st.points, st.radius, st.hardness, st.strength, dx / e.width, dy / e.height)
            }
            withContext(Dispatchers.Main) { apply(st.tool.label) { it.copy(retouch = it.retouch + stroke) } }
        }
    }

    // Output size ------------------------------------------------------------------------------------------------

    fun setPreset(p: SizePreset?) {
        if (p == null) { apply("Original size") { it.copy(output = OutputSpec()) }; return }
        val (fw, fh) = frameSize()
        apply(p.title) { s ->
            val out = s.output.copy(presetId = p.id, width = p.width, height = p.height, scalePercent = 100, circle = p.circle, saveRound = s.output.saveRound && p.circle)
            // Fill uses the crop: center it on the preset's shape, so the user can then move it with Adjust crop.
            val crop = if (out.fit == io.github.tanay7.photostudio.engine.FitMode.Fill) GeometryMath.cropForAspect(fw, fh, p.width.toFloat() / p.height, s.geometry.crop) else s.geometry.crop
            s.copy(output = out, geometry = s.geometry.copy(crop = crop))
        }
        _ui.update { it.copy(aspect = AspectPreset(p.title, p.width, p.height)) }
    }

    fun setOutput(label: String, f: (OutputSpec) -> OutputSpec) = apply(label) { it.copy(output = f(it.output)) }

    private var finalJob: Job? = null
    private fun refreshFinal() {
        val e = engine ?: return
        finalJob?.cancel()
        finalJob = viewModelScope.launch(render) {
            delay(120)
            val s = _ui.value.state
            val bmp = runCatching { e.renderFinal(s, { overlays[it] }, 1200) }.getOrNull()
            _final.value = bmp
        }
    }

    private var thumbsKey: Any? = null
    private fun refreshThumbs() {
        val e = engine ?: return
        val key = _ui.value.state.let { it.geometry to it.retouch.size }
        if (key == thumbsKey && _thumbs.value.isNotEmpty()) return
        thumbsKey = key
        viewModelScope.launch(render) {
            delay(150)
            _thumbs.value = runCatching { e.filterThumbnails(180) }.getOrDefault(emptyList())
        }
    }

    // Saving -----------------------------------------------------------------------------------------------------

    fun defaultFormat(): SaveFormat = SaveFormat.entries.getOrNull(settings.int("format", -1)) ?: SaveFormat.forMime(_ui.value.mime)
    fun lastOptions() = SaveOptions(
        format = defaultFormat(), quality = settings.int("quality", 92), maxKb = settings.int("max_kb", 0),
        keepMetadata = settings.bool("keep_meta", true), removeLocation = settings.bool("strip_gps", false),
    )

    fun save(o: SaveOptions, target: SaveTarget, onDone: (Uri?) -> Unit = {}) {
        val src = uri ?: return
        if (saveJob?.isActive == true) return
        settings.putInt("format", o.format.ordinal); settings.putInt("quality", o.quality); settings.putInt("max_kb", o.maxKb)
        settings.putBool("keep_meta", o.keepMetadata); settings.putBool("strip_gps", o.removeLocation)
        val s = _ui.value.state
        _ui.update { it.copy(saving = true, progress = 0f) }
        saveJob = viewModelScope.launch(Dispatchers.Default) {
            val token = CancelToken()
            try {
                val bmp = Exporter(context).render(src, s, { overlays[it] }, token) { p -> _ui.update { it.copy(progress = p) } }
                val base = Images.baseName(_ui.value.name)
                val name = "${base}_edited.${o.format.ext}"
                val file = File(Images.sharedDir(context), name)
                val written = if (o.maxKb > 0) Images.encodeWithin(bmp, o.format, o.quality, o.maxKb * 1024L, file) else { Images.encode(bmp, o.format, o.quality, file); bmp }
                if (o.keepMetadata) Images.copyMetadata(context, src, file, o.format, o.removeLocation, written.width, written.height)
                else Images.copyMetadata(context, null, file, o.format, true, written.width, written.height)
                val out: Uri = withContext(Dispatchers.IO) {
                    when (target) {
                        SaveTarget.Copy -> Images.saveToGallery(context, file, name, o.format)
                        SaveTarget.Share -> Images.shareUri(context, file)
                        is SaveTarget.To -> { Images.writeTo(context, target.uri, file); target.uri }
                        SaveTarget.Replace -> { Images.writeTo(context, src, file); src }
                    }
                }
                val msg = when (target) {
                    SaveTarget.Copy -> "Saved to Pictures/Photo Studio · ${written.width} × ${written.height} · ${Images.formatBytes(file.length())}"
                    SaveTarget.Share -> null
                    is SaveTarget.To -> "Saved · ${Images.formatBytes(file.length())}"
                    SaveTarget.Replace -> "Original replaced · ${Images.formatBytes(file.length())}"
                }
                _ui.update { it.copy(saving = false, progress = 1f, message = msg, saved = out, savedState = s) }
                withContext(Dispatchers.Main) { onDone(out) }
            } catch (e: Throwable) {
                _ui.update { it.copy(saving = false, message = "Couldn't save: ${e.message ?: e.javaClass.simpleName}") }
                withContext(Dispatchers.Main) { onDone(null) }
            }
        }
    }

    /** The saved size for the current edit. */
    fun outputSize(): Pair<Int, Int> = _ui.value.let { Exporter.outputSize(it.origW, it.origH, it.state) }
}
