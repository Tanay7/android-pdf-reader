package io.github.tanay7.photostudio.render

import android.graphics.Bitmap
import android.graphics.BlendMode
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.util.LruCache
import io.github.tanay7.photostudio.engine.BrushKind
import io.github.tanay7.photostudio.engine.BrushStroke
import io.github.tanay7.photostudio.engine.DrawLayer
import io.github.tanay7.photostudio.engine.ImageLayer
import io.github.tanay7.photostudio.engine.Layer
import io.github.tanay7.photostudio.engine.LayerBlend
import io.github.tanay7.photostudio.engine.ShapeKind
import io.github.tanay7.photostudio.engine.ShapeLayer
import io.github.tanay7.photostudio.engine.StickerLayer
import io.github.tanay7.photostudio.engine.TextAlign
import io.github.tanay7.photostudio.engine.TextLayer
import io.github.tanay7.photostudio.engine.TextStyleSpec
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/**
 * Where the frame (the turned and flipped picture, 0..1 both ways) lies on a canvas: the editor's screen or the
 * exported bitmap. Layers are drawn through it, so they look the same in both.
 */
class FrameMapping(val left: Float, val top: Float, val width: Float, val height: Float) {
    fun x(fx: Float) = left + fx * width
    fun y(fy: Float) = top + fy * height
    fun fx(x: Float) = (x - left) / width
    fun fy(y: Float) = (y - top) / height

    /** The frame's shorter side in canvas pixels: the unit layer sizes are measured in. */
    val unit: Float get() = min(width, height)
}

/** Draws text, stickers, shapes, placed photos and drawings with Android's Canvas — on screen and on export. */
object LayerRenderer {
    private val layouts = LruCache<Triple<String, TextStyleSpec, Int>, StaticLayout>(64)

    fun blendMode(b: LayerBlend): BlendMode = when (b) {
        LayerBlend.Normal -> BlendMode.SRC_OVER
        LayerBlend.Multiply -> BlendMode.MULTIPLY
        LayerBlend.Screen -> BlendMode.SCREEN
        LayerBlend.Overlay -> BlendMode.OVERLAY
        LayerBlend.Darken -> BlendMode.DARKEN
        LayerBlend.Lighten -> BlendMode.LIGHTEN
        LayerBlend.ColorDodge -> BlendMode.COLOR_DODGE
        LayerBlend.ColorBurn -> BlendMode.COLOR_BURN
        LayerBlend.HardLight -> BlendMode.HARD_LIGHT
        LayerBlend.SoftLight -> BlendMode.SOFT_LIGHT
        LayerBlend.Difference -> BlendMode.DIFFERENCE
        LayerBlend.Exclusion -> BlendMode.EXCLUSION
        LayerBlend.Add -> BlendMode.PLUS
        LayerBlend.Hue -> BlendMode.HUE
        LayerBlend.Saturation -> BlendMode.SATURATION
        LayerBlend.Color -> BlendMode.COLOR
        LayerBlend.Luminosity -> BlendMode.LUMINOSITY
    }

    fun typeface(s: TextStyleSpec): Typeface {
        val style = when { s.bold && s.italic -> Typeface.BOLD_ITALIC; s.bold -> Typeface.BOLD; s.italic -> Typeface.ITALIC; else -> Typeface.NORMAL }
        return Typeface.create(Typeface.create(s.font.family, Typeface.NORMAL), style)
    }

    private fun textPaint(s: TextStyleSpec, size: Float) = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        typeface = typeface(s)
        textSize = size
        letterSpacing = s.letterSpacing
        color = s.color
    }

    private fun layout(l: TextLayer, size: Float): StaticLayout {
        val key = Triple(l.text, l.style, (size * 4).toInt())
        layouts.get(key)?.let { return it }
        val paint = textPaint(l.style, size)
        val text = l.text.ifEmpty { " " }
        val width = ceil(text.split('\n').maxOf { Layout.getDesiredWidth(it, paint) } + 2f).toInt().coerceAtLeast(1)
        val align = when (l.style.align) { TextAlign.Left -> Layout.Alignment.ALIGN_NORMAL; TextAlign.Center -> Layout.Alignment.ALIGN_CENTER; TextAlign.Right -> Layout.Alignment.ALIGN_OPPOSITE }
        val sl = StaticLayout.Builder.obtain(text, 0, text.length, paint, width)
            .setAlignment(align).setLineSpacing(0f, l.style.lineSpacing).setIncludePad(false).build()
        layouts.put(key, sl)
        return sl
    }

    /** The layer's own size (before its transform's scale), in canvas pixels. */
    fun size(layer: Layer, map: FrameMapping): Pair<Float, Float> {
        val u = map.unit
        return when (layer) {
            is TextLayer -> {
                val size = layer.style.size * u
                val sl = layout(layer, size)
                val pad = if (layer.style.background) size * 0.5f else size * 0.15f
                (sl.width + pad * 2) to (sl.height + pad * 2)
            }
            is StickerLayer -> (layer.size * u * 1.15f) to (layer.size * u * 1.15f)
            is ShapeLayer -> (layer.width * u) to (layer.height * u)
            is ImageLayer -> (layer.width * u) to (layer.width * u / layer.aspect)
            is DrawLayer -> map.width to map.height
        }
    }

    /** Draws [layers] bottom to top. [images] gives the bitmaps of placed photos by URI. */
    fun drawAll(canvas: Canvas, layers: List<Layer>, map: FrameMapping, images: (String) -> Bitmap?, skip: Long? = null) {
        for (l in layers) if (l.visible && l.id != skip) draw(canvas, l, map, images)
    }

    fun draw(canvas: Canvas, layer: Layer, map: FrameMapping, images: (String) -> Bitmap?) {
        val needsLayer = layer.opacity < 0.999f || layer.blend != LayerBlend.Normal ||
            (layer is DrawLayer && layer.strokes.any { it.kind == BrushKind.Eraser }) || (layer is TextLayer && layer.style.outline > 0f)
        val save = if (needsLayer) {
            val p = Paint().apply { alpha = (layer.opacity * 255).toInt().coerceIn(0, 255); blendMode = blendMode(layer.blend) }
            canvas.saveLayer(bounds(layer, map, canvas), p)
        } else canvas.save()
        if (layer is DrawLayer) {
            drawStrokes(canvas, layer.strokes, map)
        } else {
            val t = layer.transform
            canvas.translate(map.x(t.cx), map.y(t.cy))
            canvas.rotate(t.rotation)
            canvas.scale(if (t.mirror) -t.scale else t.scale, t.scale)
            when (layer) {
                is TextLayer -> drawText(canvas, layer, map)
                is StickerLayer -> drawSticker(canvas, layer, map)
                is ShapeLayer -> drawShape(canvas, layer, map)
                is ImageLayer -> images(layer.uri)?.let { b ->
                    val (w, h) = size(layer, map)
                    canvas.drawBitmap(b, null, RectF(-w / 2, -h / 2, w / 2, h / 2), Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
                }
            }
        }
        canvas.restoreToCount(save)
    }

    /** The area a layer covers on the canvas (for its offscreen buffer): its turned box, clipped to the canvas. */
    private fun bounds(layer: Layer, map: FrameMapping, canvas: Canvas): RectF {
        val cw = canvas.width.toFloat(); val ch = canvas.height.toFloat()
        if (layer is DrawLayer) return RectF(max(0f, map.left), max(0f, map.top), min(cw, map.x(1f)), min(ch, map.y(1f)))
        val (w, h) = size(layer, map)
        val t = layer.transform
        val a = Math.toRadians(t.rotation.toDouble())
        val hw = (abs(w * cos(a)) + abs(h * sin(a))).toFloat() / 2f * t.scale * 1.2f + map.unit * 0.05f
        val hh = (abs(w * sin(a)) + abs(h * cos(a))).toFloat() / 2f * t.scale * 1.2f + map.unit * 0.05f
        val cx = map.x(t.cx); val cy = map.y(t.cy)
        return RectF(max(0f, cx - hw), max(0f, cy - hh), min(cw, cx + hw), min(ch, cy + hh)).also {
            if (it.isEmpty) it.set(0f, 0f, 1f, 1f)
        }
    }

    private fun drawText(c: Canvas, l: TextLayer, map: FrameMapping) {
        val s = l.style
        val size = s.size * map.unit
        val sl = layout(l, size)
        val paint = sl.paint
        val w = sl.width.toFloat(); val h = sl.height.toFloat()
        if (s.background) {
            val pad = size * 0.35f
            val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = s.backgroundColor }
            c.drawRoundRect(RectF(-w / 2 - pad, -h / 2 - pad * 0.7f, w / 2 + pad, h / 2 + pad * 0.7f), size * 0.3f, size * 0.3f, bg)
        }
        c.save()
        c.translate(-w / 2, -h / 2)
        synchronized(sl) { // the layout and its paint are shared by the screen, the Resize preview and a save
            if (s.outline > 0f) {
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = s.outline * size
                paint.strokeJoin = Paint.Join.ROUND
                paint.color = s.outlineColor
                paint.clearShadowLayer()
                sl.draw(c)
            }
            paint.style = Paint.Style.FILL
            paint.color = s.color
            if (s.shadow && !s.background) paint.setShadowLayer(size * 0.08f, 0f, size * 0.04f, 0x99000000.toInt()) else paint.clearShadowLayer()
            sl.draw(c)
        }
        c.restore()
    }

    private fun drawSticker(c: Canvas, l: StickerLayer, map: FrameMapping) {
        val p = TextPaint(Paint.ANTI_ALIAS_FLAG) // its own: a save draws at another size while the screen is drawn
        p.textSize = l.size * map.unit
        p.textAlign = Paint.Align.CENTER
        val fm = p.fontMetrics
        c.drawText(l.emoji, 0f, -(fm.ascent + fm.descent) / 2f, p)
    }

    fun shapePath(kind: ShapeKind, w: Float, h: Float): Path {
        val p = Path()
        val l = -w / 2; val t = -h / 2; val r = w / 2; val b = h / 2
        when (kind) {
            ShapeKind.Rectangle -> p.addRect(l, t, r, b, Path.Direction.CW)
            ShapeKind.RoundRect -> p.addRoundRect(l, t, r, b, min(w, h) * 0.18f, min(w, h) * 0.18f, Path.Direction.CW)
            ShapeKind.Oval -> p.addOval(l, t, r, b, Path.Direction.CW)
            ShapeKind.Triangle -> { p.moveTo(0f, t); p.lineTo(r, b); p.lineTo(l, b); p.close() }
            ShapeKind.Star -> {
                for (i in 0 until 10) {
                    val a = Math.PI / 2 * 3 + i * Math.PI / 5
                    val rad = if (i % 2 == 0) 1f else 0.42f
                    val x = (cos(a) * rad * w / 2).toFloat(); val y = (sin(a) * rad * h / 2).toFloat() + h * 0.05f
                    if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
                }
                p.close()
            }
            ShapeKind.Heart -> {
                p.moveTo(0f, b)
                p.cubicTo(l - w * 0.05f, h * 0.05f, l, t - h * 0.1f, 0f, t + h * 0.25f)
                p.cubicTo(r, t - h * 0.1f, r + w * 0.05f, h * 0.05f, 0f, b)
                p.close()
            }
            ShapeKind.Arrow -> {
                val sh = h * 0.28f
                p.moveTo(l, -sh / 2); p.lineTo(r - w * 0.32f, -sh / 2); p.lineTo(r - w * 0.32f, t); p.lineTo(r, 0f)
                p.lineTo(r - w * 0.32f, b); p.lineTo(r - w * 0.32f, sh / 2); p.lineTo(l, sh / 2); p.close()
            }
            ShapeKind.Line -> { p.moveTo(l, 0f); p.lineTo(r, 0f) }
            ShapeKind.Bubble -> {
                p.addRoundRect(l, t, r, b - h * 0.22f, min(w, h) * 0.2f, min(w, h) * 0.2f, Path.Direction.CW)
                val tail = Path().apply { moveTo(l + w * 0.2f, b - h * 0.25f); lineTo(l + w * 0.12f, b); lineTo(l + w * 0.42f, b - h * 0.25f); close() }
                p.op(tail, Path.Op.UNION)
            }
        }
        return p
    }

    private fun drawShape(c: Canvas, l: ShapeLayer, map: FrameMapping) {
        val w = l.width * map.unit; val h = l.height * map.unit
        val path = shapePath(l.kind, w, h)
        if (l.fill != null && l.kind != ShapeKind.Line) c.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = l.fill; style = Paint.Style.FILL })
        if (l.stroke != null || l.kind == ShapeKind.Line) {
            c.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = l.stroke ?: l.fill ?: -1
                style = Paint.Style.STROKE
                strokeWidth = max(1f, l.strokeWidth * map.unit)
                strokeJoin = Paint.Join.ROUND
                strokeCap = Paint.Cap.ROUND
            })
        }
    }

    /** A smooth path through the stroke's points (quadratic curves through their midpoints). */
    fun strokePath(pts: FloatArray, map: FrameMapping): Path {
        val p = Path()
        if (pts.size < 2) return p
        p.moveTo(map.x(pts[0]), map.y(pts[1]))
        if (pts.size == 2) { p.lineTo(map.x(pts[0]) + 0.1f, map.y(pts[1])); return p }
        var px = map.x(pts[0]); var py = map.y(pts[1])
        for (i in 2 until pts.size step 2) {
            val x = map.x(pts[i]); val y = map.y(pts[i + 1])
            p.quadTo(px, py, (px + x) / 2f, (py + y) / 2f)
            px = x; py = y
        }
        p.lineTo(px, py)
        return p
    }

    fun drawStrokes(c: Canvas, strokes: List<BrushStroke>, map: FrameMapping) {
        for (s in strokes) drawStroke(c, s, map)
    }

    fun drawStroke(c: Canvas, s: BrushStroke, map: FrameMapping) {
        val width = max(1f, s.size * map.unit)
        val alpha = (s.opacity * 255).toInt().coerceIn(0, 255)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
            strokeWidth = width; color = s.color; this.alpha = alpha
        }
        val pts = s.points
        if (pts.size < 2) return
        when (s.kind) {
            BrushKind.Pen -> c.drawPath(strokePath(pts, map), paint)
            BrushKind.Marker -> { paint.alpha = (alpha * 0.75f).toInt(); paint.strokeCap = Paint.Cap.SQUARE; c.drawPath(strokePath(pts, map), paint) }
            BrushKind.Highlighter -> {
                paint.alpha = (alpha * 0.4f).toInt(); paint.strokeWidth = width * 1.8f; paint.strokeCap = Paint.Cap.BUTT
                paint.blendMode = BlendMode.MULTIPLY
                c.drawPath(strokePath(pts, map), paint)
            }
            BrushKind.Neon -> {
                val path = strokePath(pts, map)
                paint.strokeWidth = width * 1.6f
                paint.maskFilter = BlurMaskFilter(width * 1.1f, BlurMaskFilter.Blur.NORMAL)
                c.drawPath(path, paint)
                paint.maskFilter = null
                paint.strokeWidth = width * 0.45f
                paint.color = mixWhite(s.color); paint.alpha = alpha
                c.drawPath(path, paint)
            }
            BrushKind.Spray -> {
                val rnd = Random(s.seed)
                val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = s.color; this.alpha = alpha; style = Paint.Style.FILL }
                val r = width * 1.4f
                for (i in 0 until pts.size / 2) {
                    val x = map.x(pts[i * 2]); val y = map.y(pts[i * 2 + 1])
                    repeat(14) {
                        val a = rnd.nextFloat() * 6.2832f; val d = r * kotlin.math.sqrt(rnd.nextFloat())
                        c.drawCircle(x + cos(a) * d, y + sin(a) * d, max(0.6f, width * 0.06f), dot)
                    }
                }
            }
            BrushKind.Eraser -> {
                paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
                paint.alpha = 255
                c.drawPath(strokePath(pts, map), paint)
            }
            BrushKind.Line, BrushKind.Arrow, BrushKind.Rectangle, BrushKind.Oval -> {
                val x0 = map.x(pts[0]); val y0 = map.y(pts[1])
                val x1 = map.x(pts[pts.size - 2]); val y1 = map.y(pts[pts.size - 1])
                when (s.kind) {
                    BrushKind.Line -> c.drawLine(x0, y0, x1, y1, paint)
                    BrushKind.Arrow -> {
                        c.drawLine(x0, y0, x1, y1, paint)
                        val a = kotlin.math.atan2((y1 - y0).toDouble(), (x1 - x0).toDouble())
                        val head = max(width * 3.5f, map.unit * 0.012f)
                        for (side in listOf(-1, 1)) {
                            val b = a + Math.PI + side * 0.5
                            c.drawLine(x1, y1, x1 + (cos(b) * head).toFloat(), y1 + (sin(b) * head).toFloat(), paint)
                        }
                    }
                    BrushKind.Rectangle -> c.drawRect(min(x0, x1), min(y0, y1), max(x0, x1), max(y0, y1), paint)
                    else -> c.drawOval(min(x0, x1), min(y0, y1), max(x0, x1), max(y0, y1), paint)
                }
            }
        }
    }

    private fun mixWhite(c: Int): Int {
        fun ch(s: Int) = (((c shr s) and 0xFF) + 255) / 2
        return (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }
}
