package io.github.tanay7.photostudio.core

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.MediaCodecList
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import androidx.exifinterface.media.ExifInterface
import androidx.heifwriter.AvifWriter
import androidx.heifwriter.HeifWriter
import java.io.File
import java.io.InputStream
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** File formats the editor can save. */
enum class SaveFormat(val label: String, val mime: String, val ext: String, val lossy: Boolean, val alpha: Boolean) {
    Jpeg("JPEG", "image/jpeg", "jpg", true, false),
    Png("PNG", "image/png", "png", false, true),
    Webp("WebP", "image/webp", "webp", true, true),
    WebpLossless("WebP lossless", "image/webp", "webp", false, true),
    Heif("HEIF", "image/heic", "heic", true, false),
    Avif("AVIF", "image/avif", "avif", true, false);

    companion object {
        /** The closest format to the one a picture came in, so "save" keeps it as it was where possible. */
        fun forMime(mime: String?): SaveFormat = when {
            mime == null -> Jpeg
            mime.contains("png") -> Png
            mime.contains("webp") -> Webp
            (mime.contains("heic") || mime.contains("heif")) && Images.heifEncoder -> Heif
            mime.contains("avif") && Images.avifEncoder -> Avif
            mime.contains("gif") || mime.contains("bmp") || mime.contains("icon") -> Png
            else -> Jpeg
        }
    }

    /** Whether a picture of type [mime] can be replaced by one in this format without its name telling a lie. */
    fun holds(mime: String?): Boolean = when (mime?.lowercase()) {
        this.mime -> true
        "image/jpg" -> this == Jpeg
        "image/heif" -> this == Heif
        else -> false
    }
}

data class PhotoDetails(
    val name: String,
    val mime: String,
    val bytes: Long,
    val width: Int,
    val height: Int,
    val date: Long,
    val path: String,
    val camera: String?,
    val lens: String?,
    val aperture: String?,
    val shutter: String?,
    val iso: String?,
    val focal: String?,
    val flash: String?,
    val latLong: DoubleArray?,
)

/** Decoding, probing, encoding and saving of pictures — on Android's own codecs, so every format the phone reads works. */
object Images {
    /** What Android 16 reads (ImageDecoder), as About lists it. */
    val readableFormats = listOf(
        "JPEG", "PNG", "WebP (and animated WebP)", "HEIF / HEIC", "AVIF", "GIF (and animated GIF)", "BMP", "ICO",
        "WBMP", "DNG and camera RAW (ARW, CR2, NEF, NRW, ORF, PEF, RAF, RW2, SRW)",
    )

    val heifEncoder: Boolean by lazy { hasEncoder("video/hevc") }
    val avifEncoder: Boolean by lazy { hasEncoder("video/av01") }

    private fun hasEncoder(type: String) = try {
        MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { it.isEncoder && it.supportedTypes.any { t -> t.equals(type, true) } }
    } catch (_: Exception) { false }

    class Probe(val width: Int, val height: Int, val mime: String?, val animated: Boolean = false)

    private class HeaderOnly(val probe: Probe) : RuntimeException()

    /** Size (as displayed) and type, reading only the header. */
    fun probe(context: Context, uri: Uri): Probe {
        try {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { _, info, _ ->
                throw HeaderOnly(Probe(info.size.width, info.size.height, info.mimeType, info.isAnimated))
            }
        } catch (h: HeaderOnly) {
            return h.probe
        } catch (_: Exception) {
        }
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o) }
        val rot = orientationDegrees(context, uri)
        return if (rot == 90 || rot == 270) Probe(o.outHeight, o.outWidth, o.outMimeType) else Probe(o.outWidth, o.outHeight, o.outMimeType)
    }

    /**
     * A mutable ARGB_8888 sRGB bitmap of the picture, upright, no longer than [maxSide] and no more than [maxPixels]
     * pixels (scaled by the decoder, so a 200-megapixel photo is never held at full size when it needn't be).
     * ImageDecoder handles EXIF orientation, wide-gamut and HDR pictures (converted to sRGB), and animated formats
     * (their first frame).
     */
    fun decode(context: Context, uri: Uri, maxSide: Int = Int.MAX_VALUE, maxPixels: Long = Long.MAX_VALUE): Bitmap {
        val bmp = try {
            decodeWith(context, uri, maxSide, maxPixels, srgb = true)
        } catch (e: Exception) {
            try { decodeWith(context, uri, maxSide, maxPixels, srgb = false) } catch (_: Exception) { decodeLegacy(context, uri, maxSide, maxPixels) ?: throw e }
        }
        if (bmp.config == Bitmap.Config.ARGB_8888 && bmp.isMutable) return bmp
        val copy = bmp.copy(Bitmap.Config.ARGB_8888, true)
        bmp.recycle()
        return copy
    }

    private fun decodeWith(context: Context, uri: Uri, maxSide: Int, maxPixels: Long, srgb: Boolean): Bitmap =
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.isMutableRequired = true
            if (srgb) decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
            decoder.setOnPartialImageListener { true }
            val w = info.size.width; val h = info.size.height
            val s = scaleFor(w, h, maxSide, maxPixels)
            if (s < 1.0) decoder.setTargetSize(max(1, (w * s).roundToInt()), max(1, (h * s).roundToInt()))
        }

    /** Last resort for files ImageDecoder refuses (some truncated or odd JPEGs): BitmapFactory, rotated by EXIF. */
    private fun decodeLegacy(context: Context, uri: Uri, maxSide: Int, maxPixels: Long): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o) }
        if (o.outWidth <= 0) return null
        val s = scaleFor(o.outWidth, o.outHeight, maxSide, maxPixels)
        var sample = 1
        while (s * sample * 2 <= 1.0) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample; inMutable = true; inPreferredConfig = Bitmap.Config.ARGB_8888 }
        val bmp = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) } ?: return null
        val rot = orientationDegrees(context, uri)
        if (rot == 0) return bmp
        val m = Matrix().apply { postRotate(rot.toFloat()) }
        return Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true).copy(Bitmap.Config.ARGB_8888, true)
    }

    private fun scaleFor(w: Int, h: Int, maxSide: Int, maxPixels: Long): Double {
        var s = 1.0
        if (max(w, h) > maxSide) s = min(s, maxSide.toDouble() / max(w, h))
        if (w.toLong() * h > maxPixels) s = min(s, sqrt(maxPixels.toDouble() / (w.toLong() * h)))
        return s
    }

    private fun orientationDegrees(context: Context, uri: Uri): Int = try {
        context.contentResolver.openInputStream(uri)?.use { ExifInterface(it).rotationDegrees } ?: 0
    } catch (_: Exception) { 0 }

    fun displayName(context: Context, uri: Uri): String {
        try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst() && !c.isNull(0)) return c.getString(0)
            }
        } catch (_: Exception) {
        }
        return uri.lastPathSegment?.substringAfterLast('/') ?: "Picture"
    }

    fun fileSize(context: Context, uri: Uri): Long = try {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else -1L
        } ?: -1L
    } catch (_: Exception) { -1L }

    /** The picture's own bytes with location intact, when the user allowed media location; else as Android serves it. */
    private fun openOriginal(context: Context, uri: Uri): InputStream? = try {
        context.contentResolver.openInputStream(if (uri.authority == MediaStore.AUTHORITY) MediaStore.setRequireOriginal(uri) else uri)
    } catch (_: SecurityException) {
        context.contentResolver.openInputStream(uri)
    } catch (_: UnsupportedOperationException) {
        context.contentResolver.openInputStream(uri)
    }

    fun details(context: Context, uri: Uri, item: MediaItem?): PhotoDetails {
        val probe = if (item == null) runCatching { probe(context, uri) }.getOrNull() else null
        var exif: ExifInterface? = null
        try { openOriginal(context, uri)?.use { exif = ExifInterface(it) } } catch (_: Exception) {}
        val e = exif
        fun tag(t: String) = e?.getAttribute(t)?.trim()?.takeIf { it.isNotEmpty() }
        val make = tag(ExifInterface.TAG_MAKE); val model = tag(ExifInterface.TAG_MODEL)
        val camera = listOfNotNull(make, model?.removePrefix(make ?: "")?.trim()).joinToString(" ").ifBlank { null }
        val fNumber = e?.getAttributeDouble(ExifInterface.TAG_F_NUMBER, 0.0) ?: 0.0
        val exposure = e?.getAttributeDouble(ExifInterface.TAG_EXPOSURE_TIME, 0.0) ?: 0.0
        val focal = e?.getAttributeDouble(ExifInterface.TAG_FOCAL_LENGTH, 0.0) ?: 0.0
        val flash = e?.getAttributeInt(ExifInterface.TAG_FLASH, -1) ?: -1
        val ll = e?.latLong?.takeIf { it[0] != 0.0 || it[1] != 0.0 }
        return PhotoDetails(
            name = item?.name ?: displayName(context, uri),
            mime = item?.mime ?: probe?.mime ?: context.contentResolver.getType(uri) ?: "image",
            bytes = item?.size ?: fileSize(context, uri),
            width = item?.width ?: probe?.width ?: 0,
            height = item?.height ?: probe?.height ?: 0,
            date = item?.date ?: (e?.let { exifTime(it, ExifInterface.TAG_DATETIME_ORIGINAL, ExifInterface.TAG_SUBSEC_TIME_ORIGINAL, ExifInterface.TAG_OFFSET_TIME_ORIGINAL) ?: exifTime(it, ExifInterface.TAG_DATETIME, ExifInterface.TAG_SUBSEC_TIME, ExifInterface.TAG_OFFSET_TIME) } ?: 0L),
            path = item?.let { "/" + it.relativePath + it.name } ?: uri.toString(),
            camera = camera,
            lens = tag(ExifInterface.TAG_LENS_MODEL),
            aperture = if (fNumber > 0) "f/" + String.format(java.util.Locale.US, "%.1f", fNumber) else null,
            shutter = if (exposure > 0) (if (exposure >= 1) String.format(java.util.Locale.US, "%.1f s", exposure) else "1/${(1 / exposure).roundToInt()} s") else null,
            iso = tag(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY)?.let { "ISO $it" },
            focal = if (focal > 0) "${focal.roundToInt()} mm" + (tag(ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM)?.let { " ($it mm equiv.)" } ?: "") else null,
            flash = if (flash >= 0) (if (flash and 1 == 1) "Flash fired" else "No flash") else null,
            latLong = ll,
        )
    }

    // -----------------------------------------------------------------------------------------------------------
    // Encoding and saving

    /** Writes [bitmap] to [out]. For a format without transparency its transparent areas are made white first, in place. */
    fun encode(bitmap: Bitmap, format: SaveFormat, quality: Int, out: File) {
        val src = if (!format.alpha && bitmap.hasAlpha()) flatten(bitmap) else bitmap
        when (format) {
            SaveFormat.Heif -> HeifWriter.Builder(out.absolutePath, src.width, src.height, HeifWriter.INPUT_MODE_BITMAP)
                .setQuality(quality).setMaxImages(1).setGridEnabled(src.width.toLong() * src.height > 4_000_000).build().use { w ->
                    w.start(); w.addBitmap(src); w.stop(30_000)
                }
            SaveFormat.Avif -> AvifWriter.Builder(out.absolutePath, src.width, src.height, AvifWriter.INPUT_MODE_BITMAP)
                .setQuality(quality).setMaxImages(1).build().use { w ->
                    w.start(); w.addBitmap(src); w.stop(30_000)
                }
            else -> out.outputStream().buffered().use { s ->
                val fmt = when (format) {
                    SaveFormat.Jpeg -> Bitmap.CompressFormat.JPEG
                    SaveFormat.Png -> Bitmap.CompressFormat.PNG
                    SaveFormat.Webp -> Bitmap.CompressFormat.WEBP_LOSSY
                    else -> Bitmap.CompressFormat.WEBP_LOSSLESS
                }
                if (!src.compress(fmt, if (format.lossy) quality else 100, s)) throw IllegalStateException("The picture could not be encoded as ${format.label}")
            }
        }
        if (src !== bitmap) src.recycle()
    }

    /** White under everything transparent (which these formats would turn black), in [b] itself when it can be drawn on. */
    private fun flatten(b: Bitmap): Bitmap {
        val out = if (b.isMutable) b else b.copy(Bitmap.Config.ARGB_8888, true)
        android.graphics.Canvas(out).drawColor(android.graphics.Color.WHITE, android.graphics.BlendMode.DST_OVER)
        out.setHasAlpha(false) // so the next try at another quality needn't do it again
        return out
    }

    /**
     * Encodes within [maxBytes]: the highest quality that fits (binary search), and if even the lowest is too big,
     * smaller pictures (85% each step). Returns the bitmap actually written (the input or a scaled copy).
     */
    fun encodeWithin(bitmap: Bitmap, format: SaveFormat, quality: Int, maxBytes: Long, out: File): Bitmap {
        var bmp = bitmap
        repeat(14) {
            if (format.lossy) {
                encode(bmp, format, quality, out)
                if (out.length() <= maxBytes) return bmp
                var lo = 5; var hi = quality - 1; var best = -1
                while (lo <= hi) {
                    val q = (lo + hi) / 2
                    encode(bmp, format, q, out)
                    if (out.length() <= maxBytes) { best = q; lo = q + 1 } else hi = q - 1
                }
                if (best >= 0) { encode(bmp, format, best, out); return bmp }
            } else {
                encode(bmp, format, quality, out)
                if (out.length() <= maxBytes) return bmp
            }
            val nw = max(1, (bmp.width * 0.85f).roundToInt()); val nh = max(1, (bmp.height * 0.85f).roundToInt())
            val next = Bitmap.createScaledBitmap(bmp, nw, nh, true)
            if (bmp !== bitmap) bmp.recycle()
            bmp = next
        }
        encode(bmp, format, if (format.lossy) 5 else 100, out)
        return bmp
    }

    private val keptTags = arrayOf(
        ExifInterface.TAG_DATETIME, ExifInterface.TAG_DATETIME_ORIGINAL, ExifInterface.TAG_DATETIME_DIGITIZED,
        ExifInterface.TAG_OFFSET_TIME, ExifInterface.TAG_OFFSET_TIME_ORIGINAL, ExifInterface.TAG_OFFSET_TIME_DIGITIZED,
        ExifInterface.TAG_SUBSEC_TIME, ExifInterface.TAG_SUBSEC_TIME_ORIGINAL, ExifInterface.TAG_MAKE, ExifInterface.TAG_MODEL,
        ExifInterface.TAG_LENS_MAKE, ExifInterface.TAG_LENS_MODEL, ExifInterface.TAG_F_NUMBER, ExifInterface.TAG_EXPOSURE_TIME,
        ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, ExifInterface.TAG_FOCAL_LENGTH, ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM,
        ExifInterface.TAG_FLASH, ExifInterface.TAG_WHITE_BALANCE, ExifInterface.TAG_EXPOSURE_BIAS_VALUE, ExifInterface.TAG_METERING_MODE,
        ExifInterface.TAG_EXPOSURE_PROGRAM, ExifInterface.TAG_ARTIST, ExifInterface.TAG_COPYRIGHT, ExifInterface.TAG_IMAGE_DESCRIPTION,
    )
    private val gpsTags = arrayOf(
        ExifInterface.TAG_GPS_LATITUDE, ExifInterface.TAG_GPS_LATITUDE_REF, ExifInterface.TAG_GPS_LONGITUDE,
        ExifInterface.TAG_GPS_LONGITUDE_REF, ExifInterface.TAG_GPS_ALTITUDE, ExifInterface.TAG_GPS_ALTITUDE_REF,
        ExifInterface.TAG_GPS_TIMESTAMP, ExifInterface.TAG_GPS_DATESTAMP, ExifInterface.TAG_GPS_IMG_DIRECTION,
        ExifInterface.TAG_GPS_IMG_DIRECTION_REF,
    )

    /**
     * Copies the photo's information (date, camera, exposure, and location unless [removeLocation]) from [from] to
     * the encoded [file]. Orientation is set to normal: the pixels were turned upright when they were decoded.
     */
    fun copyMetadata(context: Context, from: Uri?, file: File, format: SaveFormat, removeLocation: Boolean, width: Int, height: Int) {
        if (format == SaveFormat.Heif || format == SaveFormat.Avif) return // ExifInterface can't write these
        try {
            val dst = ExifInterface(file)
            if (from != null) {
                val src = openOriginal(context, from)?.use { ExifInterface(it) }
                if (src != null) {
                    for (t in keptTags) src.getAttribute(t)?.let { dst.setAttribute(t, it) }
                    if (!removeLocation) for (t in gpsTags) src.getAttribute(t)?.let { dst.setAttribute(t, it) }
                }
            }
            dst.setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL.toString())
            dst.setAttribute(ExifInterface.TAG_PIXEL_X_DIMENSION, width.toString())
            dst.setAttribute(ExifInterface.TAG_PIXEL_Y_DIMENSION, height.toString())
            dst.setAttribute(ExifInterface.TAG_SOFTWARE, "Photo Studio")
            dst.saveAttributes()
        } catch (_: Exception) {
            // The picture itself is saved; its information is a nicety.
        }
    }

    /** Adds [file] to the gallery, in Pictures/Photo Studio. */
    fun saveToGallery(context: Context, file: File, displayName: String, format: SaveFormat): Uri {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
            put(MediaStore.Images.Media.MIME_TYPE, format.mime)
            put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Photo Studio")
            put(MediaStore.Images.Media.DATE_TAKEN, System.currentTimeMillis())
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values)
            ?: throw IllegalStateException("Android didn't create the file in Pictures")
        try {
            resolver.openOutputStream(uri)?.use { out -> file.inputStream().use { it.copyTo(out) } }
                ?: throw IllegalStateException("Couldn't write to Pictures")
            resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
        return uri
    }

    /** Overwrites [uri] (the original, or a file chosen with Save as). */
    fun writeTo(context: Context, uri: Uri, file: File) {
        context.contentResolver.openOutputStream(uri, "wt")?.use { out -> file.inputStream().use { it.copyTo(out) } }
            ?: throw IllegalStateException("Couldn't write to the file")
    }

    /** A content:// URI other apps can read, for sharing a file from the cache. */
    fun shareUri(context: Context, file: File): Uri = FileProvider.getUriForFile(context, context.packageName + ".files", file)

    /** Where pictures are written before they are saved or shared. What was shared more than a day ago is removed. */
    fun sharedDir(context: Context) = tidy(File(context.cacheDir, "shared"))

    /** A copy of the picture as it is now, for the editor to save from after writing over the picture itself. */
    fun keepOriginal(context: Context, uri: Uri): File {
        val f = File(tidy(File(context.cacheDir, "originals")), System.nanoTime().toString())
        try {
            openOriginal(context, uri)?.use { i -> f.outputStream().use { i.copyTo(it) } } ?: throw IllegalStateException("The original couldn't be read")
        } catch (e: Exception) {
            f.delete()
            throw e
        }
        return f
    }

    private fun tidy(dir: File): File {
        val old = System.currentTimeMillis() - 24 * 3600_000L
        dir.listFiles()?.forEach { if (it.lastModified() < old) it.delete() }
        dir.mkdirs()
        return dir
    }

    /** The name without its extension, safe to make a file name from: another app gave it, and could put a path in it. */
    fun baseName(name: String): String =
        name.substringBeforeLast('.').replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").trimStart('.').ifBlank { "Photo" }.take(60).trimEnd { it.isHighSurrogate() }

    fun formatBytes(b: Long): String = when {
        b < 0 -> "—"
        b < 1024 -> "$b B"
        b < 1024 * 1024 -> String.format(java.util.Locale.US, "%.0f KB", b / 1024.0)
        else -> String.format(java.util.Locale.US, "%.1f MB", b / 1048576.0)
    }
}

/**
 * An EXIF date and time ("yyyy:MM:dd HH:mm:ss", or with dashes) in milliseconds, read as ExifInterface reads it: with
 * its offset applied when it has one (else as UTC) and its sub-seconds added; null if there is none or it can't be read.
 */
internal fun exifTime(e: ExifInterface, tag: String, subTag: String, offsetTag: String): Long? {
    val s = e.getAttribute(tag)?.trim() ?: return null
    var t: Long? = null
    for (p in arrayOf("yyyy:MM:dd HH:mm:ss", "yyyy-MM-dd HH:mm:ss")) {
        val f = java.text.SimpleDateFormat(p, java.util.Locale.US).apply { timeZone = java.util.TimeZone.getTimeZone("UTC"); isLenient = false }
        t = try { f.parse(s)?.time } catch (_: Exception) { null }
        if (t != null) break
    }
    if (t == null) return null
    val off = e.getAttribute(offsetTag)?.trim()?.let { Regex("([+-])(\\d{2}):(\\d{2})").matchEntire(it) }
    if (off != null) { val ms = (off.groupValues[2].toLong() * 60 + off.groupValues[3].toLong()) * 60_000; t = if (off.groupValues[1] == "+") t - ms else t + ms }
    val sub = e.getAttribute(subTag)?.trim()?.takeWhile { it.isDigit() }?.take(3)
    if (!sub.isNullOrEmpty()) t += sub.padEnd(3, '0').toLong()
    return t
}
