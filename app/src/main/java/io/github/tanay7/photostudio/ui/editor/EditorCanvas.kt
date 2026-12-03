package io.github.tanay7.photostudio.ui.editor

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateRotation
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import io.github.tanay7.photostudio.engine.BrushKind
import io.github.tanay7.photostudio.engine.BrushStroke
import io.github.tanay7.photostudio.engine.DrawLayer
import io.github.tanay7.photostudio.engine.FocusMode
import io.github.tanay7.photostudio.engine.GeometryMath
import io.github.tanay7.photostudio.engine.Layer
import io.github.tanay7.photostudio.engine.NRect
import io.github.tanay7.photostudio.engine.RetouchStroke
import io.github.tanay7.photostudio.engine.RetouchTool
import io.github.tanay7.photostudio.engine.TextLayer
import io.github.tanay7.photostudio.render.FrameMapping
import io.github.tanay7.photostudio.render.LayerRenderer
import io.github.tanay7.photostudio.render.PreviewFrame
import io.github.tanay7.photostudio.ui.theme.AppIcons
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** Where the picture is on screen, for drawing and for turning touches into picture coordinates. */
private class CanvasGeo(val img: Rect, val map: FrameMapping?, val region: NRect, val frameW: Int, val frameH: Int, val cw: Float, val ch: Float, val bw: Float, val bh: Float, val fit: Float)

internal enum class CropHandle { Move, L, T, R, B, LT, RT, RB, LB }

/**
 * The picture being edited, and everything done to it by touch: zoom and pan, the crop frame, retouch and drawing
 * brushes, moving, scaling and turning layers, and placing the focus of a focus blur.
 */
@Composable
fun EditorCanvas(
    vm: EditorViewModel,
    ui: EditorUi,
    frame: PreviewFrame?,
    finalPreview: Bitmap?,
    compare: Boolean,
    onEditText: (TextLayer) -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    var zoom by remember { mutableFloatStateOf(1f) }
    var pan by remember { mutableStateOf(Offset.Zero) }
    var cropDragging by remember { mutableStateOf(false) }
    var live by remember { mutableStateOf<List<Offset>>(emptyList()) }
    var finger by remember { mutableStateOf<Offset?>(null) }
    val showFinal = ui.tool == Tool.Resize && finalPreview != null && !compare
    val source = vm.engine?.source
    val bitmap: Bitmap? = when { compare -> source; showFinal -> finalPreview; else -> frame?.bitmap }
    val image = remember(bitmap, frame?.version, showFinal) { bitmap?.asImageBitmap() }
    LaunchedEffect(ui.tool, frame?.region) { if (ui.tool == Tool.Crop || ui.tool == Tool.Resize) { zoom = 1f; pan = Offset.Zero } }

    val deletePainter = rememberVectorPainter(AppIcons.Close)
    val rotatePainter = rememberVectorPainter(AppIcons.Refresh)
    val editPainter = rememberVectorPainter(AppIcons.Edit)
    val copyPainter = rememberVectorPainter(AppIcons.Copy)

    BoxWithConstraints(modifier) {
        val cw = constraints.maxWidth.toFloat(); val ch = constraints.maxHeight.toFloat()
        val pad = with(density) { (if (ui.tool == Tool.Crop) 30.dp else 10.dp).toPx() }
        val bw = (bitmap?.width ?: 1).toFloat(); val bh = (bitmap?.height ?: 1).toFloat()
        val fit = min((cw - 2 * pad) / bw, (ch - 2 * pad) / bh).coerceAtLeast(0.01f)
        val dw = bw * fit * zoom; val dh = bh * fit * zoom
        val left = (cw - dw) / 2 + pan.x; val top = (ch - dh) / 2 + pan.y
        val img = Rect(left, top, left + dw, top + dh)
        val region = if (compare || showFinal) NRect.Full else (frame?.region ?: NRect.Full)
        val map = if (compare || showFinal || frame == null) null
        else FrameMapping(left - region.left / region.width * dw, top - region.top / region.height * dh, dw / region.width, dh / region.height)
        val geo = CanvasGeo(img, map, region, frame?.frameW ?: 1, frame?.frameH ?: 1, cw, ch, bw, bh, fit)

        val geoState = rememberUpdatedState(geo)
        val uiState = rememberUpdatedState(ui)
        val compareState = rememberUpdatedState(compare)
        val handleR = with(density) { 15.dp.toPx() }
        val touch = with(density) { 30.dp.toPx() }

        Canvas(
            Modifier.fillMaxSize().pointerInput(Unit) {
                var lastTap = 0L
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val u = uiState.value
                    val g = geoState.value
                    if (compareState.value) { waitUp(); return@awaitEachGesture }
                    val m = g.map
                    when {
                        u.tool == Tool.Crop && m != null -> {
                            cropDragging = true
                            cropGesture(vm, u, m, down, touch)
                            cropDragging = false
                        }
                        (u.tool == Tool.Retouch || u.tool == Tool.Draw) && m != null -> {
                            finger = down.position
                            val pts = paintGesture(down, onMove = { live = it; finger = it.lastOrNull() }) { z, p, c ->
                                live = emptyList()
                                val q = geoState.value
                                val k = (zoom * z).coerceIn(1f, 8f); val r = k / zoom
                                pan = clampPan(c * (1 - r) + pan * r + p - Offset(q.cw / 2, q.ch / 2) * (1 - r), k, q.fit, q.bw, q.bh, q.cw, q.ch)
                                zoom = k
                            }
                            finger = null
                            live = emptyList()
                            if (pts != null) {
                                if (u.tool == Tool.Draw) commitDraw(vm, u, m, pts) else commitRetouch(vm, u, g, pts, handleR)
                            }
                        }
                        u.tool == Tool.Effects && u.state.effects.focus.mode != FocusMode.Off && u.state.effects.focus.mode != FocusMode.Full -> focusGesture(vm, u, g, down)
                        else -> {
                            val result = layerGesture(vm, u, g, down, handleR, touch) { z, p, c ->
                                val q = geoState.value
                                val k = (zoom * z).coerceIn(1f, 8f); val r = k / zoom
                                pan = clampPan(c * (1 - r) + pan * r + p - Offset(q.cw / 2, q.ch / 2) * (1 - r), k, q.fit, q.bw, q.bh, q.cw, q.ch)
                                zoom = k
                            }
                            when (result) {
                                is GestureResult.EditText -> onEditText(result.layer)
                                GestureResult.Tap -> {
                                    val now = System.currentTimeMillis()
                                    if (now - lastTap < 300 && u.tool != Tool.Resize) {
                                        if (zoom > 1.01f) { zoom = 1f; pan = Offset.Zero } else {
                                            val q = geoState.value
                                            val c = down.position - Offset(q.cw / 2, q.ch / 2)
                                            zoom = 2.5f; pan = clampPan(c * (1 - 2.5f), 2.5f, q.fit, q.bw, q.bh, q.cw, q.ch)
                                        }
                                        lastTap = 0
                                    } else lastTap = now
                                }
                                else -> Unit
                            }
                        }
                    }
                }
            },
        ) {
            if (image == null) return@Canvas
            val border = ui.state.effects.border
            val showBorder = border.active && !compare && !showFinal && ui.tool != Tool.Crop
            if (showBorder) {
                val bpx = border.width * min(img.width, img.height)
                if (bpx > 0f) drawRect(Color(border.color), Offset(img.left - bpx, img.top - bpx), Size(img.width + 2 * bpx, img.height + 2 * bpx))
            }
            val clip = if (showBorder && border.radius > 0f) Path().apply {
                addRoundRect(androidx.compose.ui.geometry.RoundRect(img, CornerRadius(border.radius * min(img.width, img.height))))
            } else null
            fun drawPicture() {
                drawImage(image, dstOffset = IntOffset(img.left.roundToInt(), img.top.roundToInt()), dstSize = IntSize(img.width.roundToInt(), img.height.roundToInt()), filterQuality = FilterQuality.Medium)
                if (map != null && ui.tool != Tool.Crop) {
                    clipRect(img.left, img.top, img.right, img.bottom) {
                        drawIntoCanvas { c -> LayerRenderer.drawAll(c.nativeCanvas, ui.state.layers, map, { vm.overlays[it] }) }
                    }
                }
            }
            if (clip != null) clipPath(clip) { drawPicture() } else drawPicture()

            if (map != null) {
                when (ui.tool) {
                    Tool.Crop -> drawCrop(ui.state.geometry.crop, map, cropDragging)
                    Tool.Draw -> if (live.size >= 2) drawIntoCanvas { c ->
                        val pts = FloatArray(live.size * 2) { i -> if (i % 2 == 0) map.fx(live[i / 2].x) else map.fy(live[i / 2].y) }
                        val b = ui.brush
                        val stroke = BrushStroke(if (b.kind == BrushKind.Eraser) BrushKind.Pen else b.kind, if (b.kind == BrushKind.Eraser) 0x88FFFFFF.toInt() else b.color, b.size, b.opacity, pts)
                        clipRect(img.left, img.top, img.right, img.bottom) { LayerRenderer.drawStroke(c.nativeCanvas, stroke, map) }
                    }
                    Tool.Retouch -> {
                        val r = ui.retouch.size * min(img.width, img.height)
                        if (live.size >= 2) {
                            val p = Path().apply { moveTo(live[0].x, live[0].y); live.drop(1).forEach { lineTo(it.x, it.y) } }
                            drawPath(p, Color(0x66FFFFFF), style = Stroke(r * 2, cap = StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round))
                        }
                        finger?.let { drawCircle(Color.White, r, it, style = Stroke(1.5.dp.toPx())) }
                        ui.cloneSource?.let { (nx, ny) ->
                            val s = sourceToScreen(ui, map, nx, ny)
                            drawCircle(Color.White, r, s, style = Stroke(2.dp.toPx()))
                            drawLine(Color.White, s - Offset(r * 0.5f, 0f), s + Offset(r * 0.5f, 0f), 2.dp.toPx())
                            drawLine(Color.White, s - Offset(0f, r * 0.5f), s + Offset(0f, r * 0.5f), 2.dp.toPx())
                        }
                    }
                    Tool.Effects -> drawFocus(ui, img)
                    else -> Unit
                }
                val sel = ui.state.layers.firstOrNull { it.id == ui.selected }
                if (sel != null && sel !is DrawLayer && ui.tool != Tool.Crop) {
                    drawSelection(sel, map, handleR, deletePainter, rotatePainter, if (sel is TextLayer) editPainter else copyPainter)
                }
            }
            if (showFinal && ui.state.output.circle) {
                val circle = Path().apply { addOval(img) }
                clipPath(circle, clipOp = androidx.compose.ui.graphics.ClipOp.Difference) { drawRect(Color(0xAA000000), img.topLeft, img.size) }
                drawOval(Color.White, img.topLeft, img.size, style = Stroke(1.5.dp.toPx()))
            }
        }
    }
}

private fun clampPan(p: Offset, zoom: Float, fit: Float, bw: Float, bh: Float, cw: Float, ch: Float): Offset {
    val dw = bw * fit * zoom; val dh = bh * fit * zoom
    val mx = max(0f, (dw - cw) / 2 + cw * 0.25f); val my = max(0f, (dh - ch) / 2 + ch * 0.25f)
    return if (zoom <= 1.001f) Offset.Zero else Offset(p.x.coerceIn(-mx, mx), p.y.coerceIn(-my, my))
}

private suspend fun AwaitPointerEventScope.waitUp() {
    do { val e = awaitPointerEvent() } while (e.changes.any { it.pressed })
}

// ------------------------------------------------------------------------------------------------------------
// Crop

private suspend fun AwaitPointerEventScope.cropGesture(vm: EditorViewModel, u: EditorUi, m: FrameMapping, down: PointerInputChange, touch: Float) {
    val c0 = u.state.geometry.crop
    val l = m.x(c0.left); val t = m.y(c0.top); val r = m.x(c0.right); val b = m.y(c0.bottom)
    val p = down.position
    fun near(a: Float, b: Float) = abs(a - b) < touch
    val handle = when {
        near(p.x, l) && near(p.y, t) -> CropHandle.LT
        near(p.x, r) && near(p.y, t) -> CropHandle.RT
        near(p.x, r) && near(p.y, b) -> CropHandle.RB
        near(p.x, l) && near(p.y, b) -> CropHandle.LB
        near(p.x, l) && p.y in t..b -> CropHandle.L
        near(p.x, r) && p.y in t..b -> CropHandle.R
        near(p.y, t) && p.x in l..r -> CropHandle.T
        near(p.y, b) && p.x in l..r -> CropHandle.B
        p.x in l..r && p.y in t..b -> CropHandle.Move
        else -> null
    }
    if (handle == null) { waitUp(); return }
    val (fw, fh) = u.frameW to u.frameH
    val ratio = u.aspect.ratio(fw.toFloat() / fh)?.let { it * fh / fw } // in normalized units: width / height
    var moved = false
    do {
        val ev = awaitPointerEvent()
        val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
        if (!ch.pressed) break
        if (ch.positionChanged()) {
            ch.consume()
            moved = true
            val dx = (ch.position.x - p.x) / m.width; val dy = (ch.position.y - p.y) / m.height
            val next = resizeCrop(c0, handle, dx, dy, ratio)
            vm.preview(vm.ui.value.state.let { it.copy(geometry = it.geometry.copy(crop = next)) })
        }
    } while (true)
    if (moved) vm.commit("Crop")
}

private val EditorUi.frameW: Int get() = GeometryMath.frameSize(previewW, previewH, state.geometry).first
private val EditorUi.frameH: Int get() = GeometryMath.frameSize(previewW, previewH, state.geometry).second

/** The crop after dragging [h] by (dx, dy) (normalized), kept inside the frame, at least 4% big, and in [ratio] if set. */
internal fun resizeCrop(c: NRect, h: CropHandle, dx: Float, dy: Float, ratio: Float?): NRect {
    val minS = 0.04f
    if (h == CropHandle.Move) {
        val x = dx.coerceIn(-c.left, 1f - c.right); val y = dy.coerceIn(-c.top, 1f - c.bottom)
        return NRect(c.left + x, c.top + y, c.right + x, c.bottom + y)
    }
    var l = c.left; var t = c.top; var r = c.right; var b = c.bottom
    if (h == CropHandle.L || h == CropHandle.LT || h == CropHandle.LB) l = (c.left + dx).coerceIn(0f, r - minS)
    if (h == CropHandle.R || h == CropHandle.RT || h == CropHandle.RB) r = (c.right + dx).coerceIn(l + minS, 1f)
    if (h == CropHandle.T || h == CropHandle.LT || h == CropHandle.RT) t = (c.top + dy).coerceIn(0f, b - minS)
    if (h == CropHandle.B || h == CropHandle.LB || h == CropHandle.RB) b = (c.bottom + dy).coerceIn(t + minS, 1f)
    if (ratio == null) return NRect(l, t, r, b)
    // Keep the shape: corners follow the larger change, edges resize the other side about the middle.
    var w = r - l; var hh = b - t
    when (h) {
        CropHandle.L, CropHandle.R -> hh = w / ratio
        CropHandle.T, CropHandle.B -> w = hh * ratio
        else -> if (w / hh > ratio) w = hh * ratio else hh = w / ratio
    }
    val k = minOf(1f, 1f / w, 1f / hh); w *= k; hh *= k
    var nl: Float; var nt: Float
    when (h) {
        CropHandle.L, CropHandle.R -> { nl = if (h == CropHandle.L) r - w else l; nt = c.centerY - hh / 2 }
        CropHandle.T, CropHandle.B -> { nt = if (h == CropHandle.T) b - hh else t; nl = c.centerX - w / 2 }
        CropHandle.LT -> { nl = c.right - w; nt = c.bottom - hh }
        CropHandle.RT -> { nl = c.left; nt = c.bottom - hh }
        CropHandle.RB -> { nl = c.left; nt = c.top }
        else -> { nl = c.right - w; nt = c.top }
    }
    nl = nl.coerceIn(0f, 1f - w); nt = nt.coerceIn(0f, 1f - hh)
    return NRect(nl, nt, nl + w, nt + hh)
}


private fun DrawScope.drawCrop(c: NRect, m: FrameMapping, dragging: Boolean) {
    val r = Rect(m.x(c.left), m.y(c.top), m.x(c.right), m.y(c.bottom))
    val dim = Color(0x99000000)
    val full = Rect(m.left, m.top, m.x(1f), m.y(1f))
    drawRect(dim, full.topLeft, Size(full.width, r.top - full.top))
    drawRect(dim, Offset(full.left, r.bottom), Size(full.width, full.bottom - r.bottom))
    drawRect(dim, Offset(full.left, r.top), Size(r.left - full.left, r.height))
    drawRect(dim, Offset(r.right, r.top), Size(full.right - r.right, r.height))
    val line = 1.dp.toPx()
    drawRect(Color.White, r.topLeft, r.size, style = Stroke(line * 1.5f))
    val grid = Color.White.copy(alpha = if (dragging) 0.55f else 0.25f)
    for (i in 1..2) {
        drawLine(grid, Offset(r.left + r.width * i / 3, r.top), Offset(r.left + r.width * i / 3, r.bottom), line)
        drawLine(grid, Offset(r.left, r.top + r.height * i / 3), Offset(r.right, r.top + r.height * i / 3), line)
    }
    val k = 22.dp.toPx(); val w = 4.dp.toPx()
    for ((x, y, sx, sy) in listOf(Quad(r.left, r.top, 1f, 1f), Quad(r.right, r.top, -1f, 1f), Quad(r.right, r.bottom, -1f, -1f), Quad(r.left, r.bottom, 1f, -1f))) {
        drawLine(Color.White, Offset(x, y), Offset(x + sx * k, y), w, cap = StrokeCap.Square)
        drawLine(Color.White, Offset(x, y), Offset(x, y + sy * k), w, cap = StrokeCap.Square)
    }
    val e = 14.dp.toPx()
    drawLine(Color.White, Offset(r.center.x - e, r.top), Offset(r.center.x + e, r.top), w)
    drawLine(Color.White, Offset(r.center.x - e, r.bottom), Offset(r.center.x + e, r.bottom), w)
    drawLine(Color.White, Offset(r.left, r.center.y - e), Offset(r.left, r.center.y + e), w)
    drawLine(Color.White, Offset(r.right, r.center.y - e), Offset(r.right, r.center.y + e), w)
}

private data class Quad(val a: Float, val b: Float, val c: Float, val d: Float)

// ------------------------------------------------------------------------------------------------------------
// Brushes

/**
 * One finger paints (returns the points, in screen pixels); a second finger turns the gesture into zoom and pan
 * (returns null) so the user can zoom in for detail mid-stroke.
 */
private suspend fun AwaitPointerEventScope.paintGesture(
    down: PointerInputChange,
    onMove: (List<Offset>) -> Unit,
    onTransform: (zoom: Float, pan: Offset, centroid: Offset) -> Unit,
): List<Offset>? {
    val pts = arrayListOf(down.position)
    var painting = true
    down.consume()
    do {
        val ev = awaitPointerEvent()
        val pressed = ev.changes.count { it.pressed }
        if (pressed >= 2) {
            painting = false
            onTransform(ev.calculateZoom(), ev.calculatePan(), ev.calculateCentroid(useCurrent = true))
            ev.changes.forEach { it.consume() }
        } else if (painting) {
            val ch = ev.changes.firstOrNull { it.id == down.id }
            if (ch != null && ch.pressed && ch.positionChanged()) {
                if ((ch.position - pts.last()).getDistance() >= 2f) { pts += ch.position; onMove(pts.toList()) }
                ch.consume()
            }
        }
    } while (ev.changes.any { it.pressed })
    return if (painting) pts else null
}

private fun commitDraw(vm: EditorViewModel, u: EditorUi, m: FrameMapping, pts: List<Offset>) {
    val b = u.brush
    val use = if (b.kind.isShape) listOf(pts.first(), pts.last()) else pts
    val arr = FloatArray(use.size * 2) { i -> if (i % 2 == 0) m.fx(use[i / 2].x) else m.fy(use[i / 2].y) }
    vm.addStroke(BrushStroke(b.kind, b.color, b.size, b.opacity, arr, seed = (System.nanoTime() and 0xFFFFFF).toInt()))
}

/** Screen point → original picture, normalized (retouch works on the original's pixels). */
private fun screenToSource(u: EditorUi, m: FrameMapping, p: Offset): Offset {
    val (fw, fh) = GeometryMath.frameSize(u.previewW, u.previewH, u.state.geometry)
    val inv = GeometryMath.invert(GeometryMath.toFrame(u.previewW, u.previewH, u.state.geometry))
    val o = GeometryMath.map(inv, m.fx(p.x) * fw, m.fy(p.y) * fh)
    return Offset(o[0] / u.previewW, o[1] / u.previewH)
}

private fun sourceToScreen(u: EditorUi, m: FrameMapping, nx: Float, ny: Float): Offset {
    val (fw, fh) = GeometryMath.frameSize(u.previewW, u.previewH, u.state.geometry)
    val f = GeometryMath.map(GeometryMath.toFrame(u.previewW, u.previewH, u.state.geometry), nx * u.previewW, ny * u.previewH)
    return Offset(m.x(f[0] / fw), m.y(f[1] / fh))
}

private fun commitRetouch(vm: EditorViewModel, u: EditorUi, g: CanvasGeo, pts: List<Offset>, @Suppress("UNUSED_PARAMETER") handleR: Float) {
    val m = g.map ?: return
    val rs = u.retouch
    val screenR = rs.size * min(g.img.width, g.img.height)
    val first = screenToSource(u, m, pts.first())
    if (rs.tool == RetouchTool.Clone && u.cloneSource == null) {
        vm.setCloneSource(first.x to first.y)
        return
    }
    val edge = screenToSource(u, m, pts.first() + Offset(screenR, 0f))
    val radius = hypot((edge.x - first.x) * u.previewW, (edge.y - first.y) * u.previewH) / min(u.previewW, u.previewH)
    val use = if (rs.tool == RetouchTool.RedEye) listOf(pts.first()) else pts
    val arr = FloatArray(use.size * 2)
    use.forEachIndexed { i, p -> val s = screenToSource(u, m, p); arr[i * 2] = s.x; arr[i * 2 + 1] = s.y }
    val (dx, dy) = if (rs.tool == RetouchTool.Clone) u.cloneSource!!.let { (sx, sy) -> (sx - first.x) to (sy - first.y) } else 0f to 0f
    vm.addRetouch(RetouchStroke(rs.tool, arr, radius, rs.hardness, rs.strength, dx, dy))
}

// ------------------------------------------------------------------------------------------------------------
// Focus blur

private suspend fun AwaitPointerEventScope.focusGesture(vm: EditorViewModel, u: EditorUi, g: CanvasGeo, down: PointerInputChange) {
    val f0 = u.state.effects.focus
    var f = f0
    var moved = false
    do {
        val ev = awaitPointerEvent()
        val pressed = ev.changes.count { it.pressed }
        if (pressed >= 2) {
            val z = ev.calculateZoom()
            val rot = ev.calculateRotation()
            f = f.copy(size = (f.size * z).coerceIn(0.02f, 1.2f), angle = f.angle + rot)
            moved = true
        } else {
            val ch = ev.changes.firstOrNull { it.id == down.id && it.pressed }
            if (ch != null && ch.positionChanged()) {
                f = f.copy(cx = ((ch.position.x - g.img.left) / g.img.width).coerceIn(0f, 1f), cy = ((ch.position.y - g.img.top) / g.img.height).coerceIn(0f, 1f))
                moved = true
            }
        }
        ev.changes.forEach { if (it.positionChanged()) it.consume() }
        if (moved) vm.preview(vm.ui.value.state.let { it.copy(effects = it.effects.copy(focus = f)) })
    } while (ev.changes.any { it.pressed })
    if (moved) vm.commit("Focus blur")
}

private fun DrawScope.drawFocus(u: EditorUi, img: Rect) {
    val f = u.state.effects.focus
    if (f.mode == FocusMode.Off || f.mode == FocusMode.Full) return
    val md = min(img.width, img.height)
    val c = Offset(img.left + f.cx * img.width, img.top + f.cy * img.height)
    val dash = PathEffect.dashPathEffect(floatArrayOf(10f, 8f))
    val w = 1.5.dp.toPx()
    clipRect(img.left, img.top, img.right, img.bottom) {
        if (f.mode == FocusMode.Radial) {
            drawCircle(Color.White, f.size * md, c, style = Stroke(w))
            drawCircle(Color.White.copy(alpha = 0.6f), (f.size + f.feather) * md, c, style = Stroke(w, pathEffect = dash))
        } else {
            rotate(f.angle, c) {
                val long = hypot(img.width, img.height)
                for ((d, a) in listOf(f.size to 1f, f.size + f.feather to 0.6f)) for (s in listOf(-1f, 1f)) {
                    val y = c.y + s * d * md
                    drawLine(Color.White.copy(alpha = a), Offset(c.x - long, y), Offset(c.x + long, y), w, pathEffect = if (a < 1f) dash else null)
                }
            }
        }
    }
    drawCircle(Color.White, 6.dp.toPx(), c)
}

// ------------------------------------------------------------------------------------------------------------
// Layers

private sealed interface GestureResult {
    data object None : GestureResult
    data object Tap : GestureResult
    class EditText(val layer: TextLayer) : GestureResult
}

/** The four corners of a layer's box on screen (top-left, top-right, bottom-right, bottom-left), with a margin. */
private fun corners(l: Layer, m: FrameMapping, margin: Float): List<Offset> {
    val (w, h) = LayerRenderer.size(l, m)
    val t = l.transform
    val c = Offset(m.x(t.cx), m.y(t.cy))
    val a = Math.toRadians(t.rotation.toDouble())
    val cs = cos(a).toFloat(); val sn = sin(a).toFloat()
    val hw = w * t.scale / 2 + margin; val hh = h * t.scale / 2 + margin
    return listOf(Offset(-hw, -hh), Offset(hw, -hh), Offset(hw, hh), Offset(-hw, hh)).map { p -> c + Offset(p.x * cs - p.y * sn, p.x * sn + p.y * cs) }
}

private fun hit(l: Layer, m: FrameMapping, p: Offset, slop: Float): Boolean {
    if (l is DrawLayer || !l.visible) return false
    val (w, h) = LayerRenderer.size(l, m)
    val t = l.transform
    val d = p - Offset(m.x(t.cx), m.y(t.cy))
    val a = Math.toRadians(-t.rotation.toDouble())
    val x = (d.x * cos(a) - d.y * sin(a)).toFloat() / t.scale
    val y = (d.x * sin(a) + d.y * cos(a)).toFloat() / t.scale
    return abs(x) <= w / 2 + slop / t.scale && abs(y) <= h / 2 + slop / t.scale
}

private suspend fun AwaitPointerEventScope.layerGesture(
    vm: EditorViewModel,
    u: EditorUi,
    g: CanvasGeo,
    down: PointerInputChange,
    handleR: Float,
    slop: Float,
    onTransform: (Float, Offset, Offset) -> Unit,
): GestureResult {
    val m = g.map
    val p = down.position
    val sel = u.state.layers.firstOrNull { it.id == u.selected }
    if (m != null && sel != null && sel !is DrawLayer) {
        val cs = corners(sel, m, handleR * 0.6f)
        if ((p - cs[0]).getDistance() < handleR * 1.4f) { waitUp(); vm.deleteLayer(sel.id); return GestureResult.None }
        if ((p - cs[1]).getDistance() < handleR * 1.4f) {
            waitUp()
            return if (sel is TextLayer) GestureResult.EditText(sel) else { vm.duplicateLayer(sel.id); GestureResult.None }
        }
        if ((p - cs[2]).getDistance() < handleR * 1.4f) {
            // Turn and scale about the layer's center.
            val c = Offset(m.x(sel.transform.cx), m.y(sel.transform.cy))
            val v0 = p - c
            var moved = false
            do {
                val ev = awaitPointerEvent()
                val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                if (ch.positionChanged()) {
                    val v1 = ch.position - c
                    val s = (sel.transform.scale * v1.getDistance() / max(1f, v0.getDistance())).coerceIn(0.05f, 20f)
                    val rot = sel.transform.rotation + Math.toDegrees((atan2(v1.y, v1.x) - atan2(v0.y, v0.x)).toDouble()).toFloat()
                    vm.updateLayer(sel.id, null) { it.withCommon(transform = it.transform.copy(scale = s, rotation = snap(rot))) }
                    ch.consume(); moved = true
                }
            } while (ch.pressed)
            if (moved) vm.commit("Resize layer")
            return GestureResult.None
        }
    }
    val target = if (m == null || u.tool == Tool.Resize) null else u.state.layers.lastOrNull { hit(it, m, p, slop * 0.3f) }
    if (target == null) {
        var moved = false
        do {
            val ev = awaitPointerEvent()
            val pressed = ev.changes.count { it.pressed }
            val zoomed = ev.calculateZoom()
            if (pressed >= 2 || ev.changes.any { (it.position - p).getDistance() > viewConfiguration.touchSlop }) {
                if (pressed >= 2 || moved) onTransform(zoomed, ev.calculatePan(), ev.calculateCentroid(useCurrent = true))
                moved = true
                ev.changes.forEach { if (it.positionChanged()) it.consume() }
            }
        } while (ev.changes.any { it.pressed })
        if (!moved) {
            if (u.selected != null) vm.select(null)
            return GestureResult.Tap
        }
        return GestureResult.None
    }
    val wasSelected = target.id == u.selected
    if (!wasSelected) vm.select(target.id)
    val t0 = target.transform
    var t = t0
    var moved = false
    do {
        val ev = awaitPointerEvent()
        val pressed = ev.changes.count { it.pressed }
        if (pressed >= 2) {
            val z = ev.calculateZoom(); val r = ev.calculateRotation(); val pan = ev.calculatePan()
            t = t.copy(scale = (t.scale * z).coerceIn(0.05f, 20f), rotation = t.rotation + r, cx = t.cx + pan.x / m!!.width, cy = t.cy + pan.y / m.height)
            moved = true
        } else {
            val ch = ev.changes.firstOrNull { it.id == down.id && it.pressed }
            if (ch != null && (moved || (ch.position - p).getDistance() > viewConfiguration.touchSlop)) {
                val d = ch.position - ch.previousPosition
                t = t.copy(cx = t.cx + d.x / m!!.width, cy = t.cy + d.y / m.height)
                moved = true
            }
        }
        if (moved) {
            ev.changes.forEach { if (it.positionChanged()) it.consume() }
            val now = t
            vm.updateLayer(target.id, null) { it.withCommon(transform = now.copy(rotation = snap(now.rotation))) }
        }
    } while (ev.changes.any { it.pressed })
    if (moved) { vm.commit("Move layer"); return GestureResult.None }
    return if (wasSelected && target is TextLayer) GestureResult.EditText(target) else GestureResult.None
}

/** Rotations snap to the nearest right angle within 3°. */
private fun snap(deg: Float): Float {
    val r = (deg / 90f).roundToInt() * 90f
    return if (abs(deg - r) < 3f) r else deg
}

private fun DrawScope.drawSelection(
    l: Layer,
    m: FrameMapping,
    handleR: Float,
    delete: androidx.compose.ui.graphics.vector.VectorPainter,
    rotate: androidx.compose.ui.graphics.vector.VectorPainter,
    extra: androidx.compose.ui.graphics.vector.VectorPainter,
) {
    val cs = corners(l, m, handleR * 0.6f)
    val path = Path().apply { moveTo(cs[0].x, cs[0].y); cs.drop(1).forEach { lineTo(it.x, it.y) }; close() }
    drawPath(path, Color(0x55000000), style = Stroke(3.dp.toPx()))
    drawPath(path, Color.White, style = Stroke(1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 8f))))
    for ((i, painter) in listOf(0 to delete, 1 to extra, 2 to rotate)) {
        val c = cs[i]
        drawCircle(Color.White, handleR, c)
        drawCircle(Color(0x33000000), handleR, c, style = Stroke(1.dp.toPx()))
        val s = handleR * 1.1f
        withTransform({ translate(c.x - s / 2, c.y - s / 2) }) {
            with(painter) { draw(Size(s, s), colorFilter = ColorFilter.tint(Color(0xFF202124))) }
        }
    }
}
