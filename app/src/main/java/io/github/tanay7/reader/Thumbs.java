package io.github.tanay7.reader;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.ImageDecoder;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.pdf.PdfRenderer;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.util.LruCache;
import android.util.Size;
import android.widget.TextView;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Enumeration;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingDeque;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Thumbnails for the file browser: a PDF's first page, pictures, a video frame, album art, a comic's first page, book
 * covers, the preview Office and OpenDocument files keep, a mini page of the text of text files and other documents, and
 * a coloured tile with the file type for everything else (also while a thumbnail is being made). They are made in the
 * background, the most recently shown first, and kept in memory and in the app's cache folder, so they show at once the
 * next time. A file's thumbnail is made again when its size or date changes.
 */
final class Thumbs {
    private Thumbs() { }

    /** A file to show: on storage (file) or at a content address (uri); key names it and its version. */
    static final class Src {
        final String key, name; final File file; final Uri uri; final long size; final boolean dir;
        Src(String key, String name, File file, Uri uri, long size, boolean dir) { this.key = key; this.name = name; this.file = file; this.uri = uri; this.size = size; this.dir = dir; }
        static Src of(File f) { return new Src("f" + f.getPath() + ":" + f.length() + ":" + f.lastModified(), f.getName(), f, null, f.length(), f.isDirectory()); }
    }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final LruCache<String, Bitmap> MEM = new LruCache<String, Bitmap>((int) Math.min(32L << 20, Runtime.getRuntime().maxMemory() / 8)) {
        @Override protected int sizeOf(String k, Bitmap b) { return b.getByteCount(); }
    };
    private static final Set<String> PENDING = ConcurrentHashMap.newKeySet(), NONE = ConcurrentHashMap.newKeySet(); // being made; files that have none
    private static final ConcurrentHashMap<String, Integer> WANTED = new ConcurrentHashMap<>(); // keys shown by a card now
    private static final WeakHashMap<TextView, String> BOUND = new WeakHashMap<>(); // card -> key it shows (main thread only)
    private static final LinkedBlockingDeque<Runnable> QUEUE = new LinkedBlockingDeque<Runnable>() {
        @Override public boolean offer(Runnable r) { return offerFirst(r); } // newest first: the cards on screen now
    };
    private static final ThreadPoolExecutor POOL = new ThreadPoolExecutor(2, 2, 10, TimeUnit.SECONDS, QUEUE, r -> {
        Thread t = new Thread(r, "thumbs"); t.setPriority(Thread.MIN_PRIORITY); return t;
    });
    private static final AtomicBoolean PRUNED = new AtomicBoolean();
    static { POOL.allowCoreThreadTimeOut(true); }

    static int dp(Context c, float v) { return Math.round(v * c.getResources().getDisplayMetrics().density); }

    /** Shows s's thumbnail on a card (left of its text): at once if it is known, else its type tile while it is made. null: none. */
    static void bind(TextView tv, Src s) {
        String old = BOUND.put(tv, s == null ? null : s.key);
        if (old != null) WANTED.computeIfPresent(old, (k, n) -> n <= 1 ? null : n - 1);
        if (s == null) { tv.setCompoundDrawablesRelative(null, null, null, null); return; }
        WANTED.merge(s.key, 1, Integer::sum);
        Context c = tv.getContext();
        int w = dp(c, 52), h = dp(c, 64);
        tv.setCompoundDrawablePadding(dp(c, 14));
        Bitmap b = MEM.get(s.key);
        tv.setCompoundDrawablesRelative(b != null ? new Pic(b, dp(c, 6), dp(c, 1)) : tile(c, s, w, h), null, null, null);
        if (b != null || s.dir || NONE.contains(s.key) || !PENDING.add(s.key)) return;
        Context app = c.getApplicationContext();
        POOL.execute(() -> run(app, s, w, h));
    }
    /** The browser is hidden: drop the waiting work (cards shown later ask again). */
    static void pause() { QUEUE.clear(); PENDING.clear(); WANTED.clear(); }

    private static void run(Context c, Src s, int w, int h) {
        Bitmap b = null; boolean none = false;
        try {
            if (!WANTED.containsKey(s.key)) return; // scrolled away before its turn
            File dir = new File(c.getCacheDir(), "thumbs");
            if (PRUNED.compareAndSet(false, true)) prune(dir);
            File f = new File(dir, UUID.nameUUIDFromBytes(s.key.getBytes(StandardCharsets.UTF_8)) + ".webp");
            if (f.isFile()) { // made before; empty: it has none
                if (f.length() == 0) none = true; else b = BitmapFactory.decodeFile(f.getPath());
            }
            if (b == null && !none) {
                b = make(c, s, w, h);
                none = b == null;
                if (dir.isDirectory() || dir.mkdirs()) try (FileOutputStream o = new FileOutputStream(f)) { if (b != null) b.compress(Bitmap.CompressFormat.WEBP_LOSSY, 82, o); } catch (IOException ignored) { }
            }
        } catch (Throwable t) { b = null; none = true; } // unreadable (damaged, locked, gone): not again while the app runs
        finally { PENDING.remove(s.key); }
        if (none) NONE.add(s.key);
        if (b == null) return;
        Bitmap fb = b; MEM.put(s.key, fb);
        MAIN.post(() -> {
            for (Map.Entry<TextView, String> e : BOUND.entrySet())
                if (s.key.equals(e.getValue())) { Context x = e.getKey().getContext(); e.getKey().setCompoundDrawablesRelative(new Pic(fb, dp(x, 6), dp(x, 1)), null, null, null); }
        });
    }
    /** The cache folder stays under 40 MB: the oldest thumbnails go first. */
    private static void prune(File dir) {
        File[] l = dir.listFiles();
        if (l == null) return;
        long total = 0; for (File f : l) total += f.length();
        if (total < 40L << 20) return;
        Arrays.sort(l, (a, b) -> Long.compare(a.lastModified(), b.lastModified()));
        for (File f : l) { if (total < 30L << 20) break; total -= f.length(); f.delete(); }
    }

    // ---------- making a thumbnail: exactly w x h, or null (then the type tile stays) ----------
    static Bitmap make(Context c, Src s, int w, int h) throws IOException {
        String n = s.name.toLowerCase(Locale.ROOT);
        String ext = n.endsWith(".fb2.zip") ? "fbz" : n.lastIndexOf('.') > 0 ? n.substring(n.lastIndexOf('.') + 1) : "";
        if (ext.isEmpty()) { // a file without an extension: what its first bytes say
            byte[] head; try (InputStream in = open(c, s)) { head = in.readNBytes(2048); }
            switch (Docs.sniff(head, head.length)) {
                case "pdf": ext = "pdf"; break; case "picture": ext = "jpg"; break; case "media": ext = "mp4"; break; case "text": ext = "txt"; break;
                default: return null;
            }
        }
        if (ext.equals("pdf")) return pdf(c, s, w, h);
        if (MainActivity.PICS.matcher("x." + ext).matches()) return picture(c, s, w, h);
        if (ext.equals("cbz")) return comic(c, s, w, h);
        if (MainActivity.MEDIA.matcher("x." + ext).matches()) return media(c, s, w, h, MainActivity.kind("x." + ext).equals("VIDEO"));
        switch (ext) {
            case "zip": case "tar": case "tgz": case "gz": return null;
            case "epub": { Bitmap b = epub(c, s, w, h); return b != null ? b : preview(c, s, ext, w, h); }
            case "fb2": { byte[] x = all(c, s, 32 << 20); Bitmap b = x == null ? null : bytes(Docs.fb2Cover(new String(x, StandardCharsets.ISO_8859_1)), w, h); return b != null ? b : preview(c, s, ext, w, h); }
            case "fbz": { Bitmap b = inZip(c, s, w, h, null); return b != null ? b : preview(c, s, ext, w, h); }
            case "mobi": case "azw": case "azw3": case "prc": case "pdb": { PdfLite.Buf x = map(c, s); Bitmap b = x == null ? null : bytes(Docs.mobiCover(x), w, h); return b != null ? b : preview(c, s, ext, w, h); }
            default:
        }
        if (n.matches(".+\\.(docx|docm|dotx|dotm|xlsx|xlsm|xltx|xltm|pptx|pptm|ppsx|ppsm|potx|potm)$")) { // the preview Office keeps, when it saved one
            Bitmap b = inZip(c, s, w, h, new String[]{"docProps/thumbnail.jpeg", "docProps/thumbnail.jpg", "docProps/thumbnail.png"});
            return b != null ? b : preview(c, s, ext, w, h);
        }
        if (n.matches(".+\\.(odt|ott|ods|ots|odp|otp|odg|otg|sxw|sxc|sxi)$")) { // the preview OpenDocument files keep
            Bitmap b = inZip(c, s, w, h, new String[]{"Thumbnails/thumbnail.png"});
            return b != null ? b : preview(c, s, ext, w, h);
        }
        if (ViewerActivity.CONVERT.contains(ext) || ViewerActivity.WEB.contains(ext)) return preview(c, s, ext, w, h);
        return text(c, s, w, h);
    }

    static InputStream open(Context c, Src s) throws IOException {
        InputStream in = s.file != null ? new FileInputStream(s.file) : c.getContentResolver().openInputStream(s.uri);
        if (in == null) throw new IOException("unreadable");
        return in;
    }
    /** The whole file, or null when it is larger than cap. */
    static byte[] all(Context c, Src s, int cap) throws IOException {
        if (s.size > cap) return null;
        try (InputStream in = open(c, s)) { byte[] b = in.readNBytes(cap + 1); return b.length > cap ? null : b; }
    }
    /** The file mapped where it is (any size, nothing copied); null for a stream or an unreadable file. */
    static PdfLite.Buf map(Context c, Src s) {
        try (ParcelFileDescriptor p = fd(c, s)) { return p.getStatSize() > 0 ? PdfLite.Buf.map(new FileInputStream(p.getFileDescriptor()).getChannel()) : null; }
        catch (Exception e) { return null; }
    }
    static ParcelFileDescriptor fd(Context c, Src s) throws IOException {
        ParcelFileDescriptor p = s.file != null ? ParcelFileDescriptor.open(s.file, ParcelFileDescriptor.MODE_READ_ONLY) : c.getContentResolver().openFileDescriptor(s.uri, "r");
        if (p == null) throw new IOException("unreadable");
        return p;
    }
    /** The file as a ZIP read where it is (keep[0]: a descriptor to close afterwards); null if it can't be. */
    static ZipFile zip(Context c, Src s, ParcelFileDescriptor[] keep) {
        File f = s.file != null ? s.file : Ui.inPlace(c, s.uri, keep);
        if (f == null) return null;
        for (Charset cs : new Charset[]{StandardCharsets.UTF_8, Charset.forName("IBM437")}) // names in UTF-8, or an older code page
            try { return new ZipFile(f, cs); } catch (IOException | IllegalArgumentException ignored) { }
        return null;
    }
    static byte[] read(ZipFile z, String name, int cap) throws IOException {
        ZipEntry e = name == null ? null : z.getEntry(name);
        if (e == null || e.isDirectory()) return null;
        try (InputStream in = z.getInputStream(e)) { byte[] b = in.readNBytes(cap + 1); return b.length > cap ? null : b; }
    }
    static void close(ParcelFileDescriptor p) { if (p != null) try { p.close(); } catch (IOException ignored) { } }

    /** The first page, fitted to the width and from its top. */
    static Bitmap pdf(Context c, Src s, int w, int h) throws IOException {
        try (ParcelFileDescriptor p = fd(c, s); PdfRenderer r = new PdfRenderer(p); PdfRenderer.Page pg = r.openPage(0)) {
            Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            b.eraseColor(Color.WHITE);
            float k = (float) w / Math.max(1, pg.getWidth()), ph = pg.getHeight() * k;
            Matrix m = new Matrix(); m.setScale(k, k);
            if (ph < h) m.postTranslate(0, (h - ph) / 2); // a landscape page: in the middle
            pg.render(b, null, m, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
            return b;
        }
    }
    static Bitmap picture(Context c, Src s, int w, int h) throws IOException {
        ImageDecoder.Source src = s.file != null ? ImageDecoder.createSource(s.file) : ImageDecoder.createSource(c.getContentResolver(), s.uri);
        return cover(decode(src, w, h), w, h);
    }
    /** A picture from bytes (a cover, album art, a page of a comic); null for null or undecodable bytes. */
    static Bitmap bytes(byte[] x, int w, int h) {
        if (x == null) return null;
        try { return cover(decode(ImageDecoder.createSource(ByteBuffer.wrap(x)), w, h), w, h); } catch (IOException | RuntimeException e) { return null; }
    }
    /** Decodes a picture no larger than needed to cover w x h, in memory the app can draw (orientation applied by the decoder). */
    static Bitmap decode(ImageDecoder.Source src, int w, int h) throws IOException {
        return ImageDecoder.decodeBitmap(src, (d, info, x) -> {
            d.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
            Size z = info.getSize();
            float k = Math.max((float) w / Math.max(1, z.getWidth()), (float) h / Math.max(1, z.getHeight()));
            if (k < 1) d.setTargetSize(Math.max(1, Math.round(z.getWidth() * k)), Math.max(1, Math.round(z.getHeight() * k)));
        });
    }
    /** Fills w x h with the middle of a picture, on white (for transparent ones). */
    static Bitmap cover(Bitmap src, int w, int h) {
        if (src == null) return null;
        Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(b);
        cv.drawColor(Color.WHITE);
        float k = Math.max((float) w / src.getWidth(), (float) h / src.getHeight());
        Matrix m = new Matrix(); m.setScale(k, k); m.postTranslate((w - src.getWidth() * k) / 2, (h - src.getHeight() * k) / 2);
        cv.drawBitmap(src, m, new Paint(Paint.FILTER_BITMAP_FLAG));
        src.recycle();
        return b;
    }
    /** Album art (audio or video), else a frame from a video with a play mark; null for audio without art. */
    static Bitmap media(Context c, Src s, int w, int h, boolean video) throws IOException {
        try (MediaMetadataRetriever r = new MediaMetadataRetriever()) {
            if (s.file != null) r.setDataSource(s.file.getPath()); else r.setDataSource(c, s.uri);
            Bitmap art = bytes(r.getEmbeddedPicture(), w, h);
            if (art != null || !video) return art;
            Bitmap b = cover(r.getScaledFrameAtTime(-1, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, w * 2, h * 2), w, h);
            if (b != null) { // a play mark in the middle
                Canvas cv = new Canvas(b); Paint p = new Paint(Paint.ANTI_ALIAS_FLAG); float cx = w / 2f, cy = h / 2f, r0 = w / 5f;
                p.setColor(0x99000000); cv.drawCircle(cx, cy, r0, p);
                Path t = new Path(); t.moveTo(cx - r0 * .35f, cy - r0 * .5f); t.lineTo(cx + r0 * .55f, cy); t.lineTo(cx - r0 * .35f, cy + r0 * .5f); t.close();
                p.setColor(Color.WHITE); cv.drawPath(t, p);
            }
            return b;
        }
    }
    /** A comic book's first page, in page order. */
    static Bitmap comic(Context c, Src s, int w, int h) throws IOException {
        ParcelFileDescriptor[] keep = {null};
        try (ZipFile z = zip(c, s, keep)) {
            if (z == null) return null;
            ArrayList<String> ps = new ArrayList<>();
            for (Enumeration<? extends ZipEntry> en = z.entries(); en.hasMoreElements(); ) {
                ZipEntry e = en.nextElement();
                if (!e.isDirectory() && Archives.picture(e.getName()) && !Archives.clutter(e.getName())) ps.add(e.getName());
            }
            if (ps.isEmpty()) return null;
            ps.sort(Archives::natural);
            return bytes(read(z, ps.get(0), 64 << 20), w, h);
        } finally { close(keep[0]); }
    }
    /** An EPUB's cover picture. */
    static Bitmap epub(Context c, Src s, int w, int h) throws IOException {
        ParcelFileDescriptor[] keep = {null};
        try (ZipFile z = zip(c, s, keep)) {
            if (z == null) return null;
            String opf = Docs.epubOpf(Docs.utf8(read(z, "META-INF/container.xml", 1 << 20)));
            String cov = opf == null ? null : Docs.epubCover(Docs.utf8(read(z, opf, 8 << 20)), opf);
            return cov == null ? null : bytes(read(z, cov, 32 << 20), w, h);
        } finally { close(keep[0]); }
    }
    /** A picture kept inside a ZIP: the first of names that is there; with names null, the cover of the first FictionBook in it. */
    static Bitmap inZip(Context c, Src s, int w, int h, String[] names) throws IOException {
        ParcelFileDescriptor[] keep = {null};
        try (ZipFile z = zip(c, s, keep)) {
            if (z == null) return null;
            if (names == null) {
                for (Enumeration<? extends ZipEntry> en = z.entries(); en.hasMoreElements(); ) {
                    ZipEntry e = en.nextElement();
                    if (!e.isDirectory() && e.getName().toLowerCase(Locale.ROOT).endsWith(".fb2")) {
                        byte[] x = read(z, e.getName(), 32 << 20);
                        return x == null ? null : bytes(Docs.fb2Cover(new String(x, StandardCharsets.ISO_8859_1)), w, h);
                    }
                }
                return null;
            }
            for (String n : names) { byte[] x = read(z, n, 16 << 20); if (x != null) return bytes(x, w, h); }
            return null;
        } finally { close(keep[0]); }
    }
    /** A mini page of a document's text, as the reader converts it (files up to 8 MB). */
    static Bitmap preview(Context c, Src s, String ext, int w, int h) throws IOException {
        if (s.size > 8 << 20) return null;
        try (InputStream in = open(c, s)) {
            CharSequence t = ViewerActivity.convert(ext, in, new ArrayList<>());
            return page(t.length() > 1500 ? t.subSequence(0, 1500).toString() : t.toString(), w, h);
        } catch (IOException | RuntimeException | OutOfMemoryError e) { return null; }
    }
    /** A mini page of the start of a text file. */
    static Bitmap text(Context c, Src s, int w, int h) throws IOException {
        byte[] b; try (InputStream in = open(c, s)) { b = in.readNBytes(4096); }
        String[] cs = {null}; boolean[] bom = {false};
        return page(Core.decode(b, true, cs, bom), w, h);
    }
    /** Text drawn small on white, like a page; null for blank text. */
    static Bitmap page(String t, int w, int h) {
        t = t.replace('\t', ' ').replaceAll("[\\x00-\\x08\\x0B-\\x1F\\x7F\\uFFFC]", " ");
        if (t.trim().isEmpty()) return null;
        Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        b.eraseColor(Color.WHITE);
        TextPaint p = new TextPaint(Paint.ANTI_ALIAS_FLAG); p.setColor(0xFF4A4A4A); p.setTextSize(Math.max(5f, w / 13f));
        int m = Math.round(w * .09f);
        StaticLayout l = StaticLayout.Builder.obtain(t, 0, t.length(), p, Math.max(1, w - 2 * m)).setIncludePad(false).setMaxLines(80).build();
        Canvas cv = new Canvas(b);
        cv.clipRect(m, m, w - m, h - m); cv.translate(m, m);
        l.draw(cv);
        return b;
    }

    // ---------- the drawables on the cards ----------
    /** The coloured tile of a file type, with its extension (or a folder). */
    static Drawable tile(Context c, Src s, int w, int h) {
        if (s.dir) return new Tile(0x22808080, "📁", w, h, dp(c, 6));
        String n = s.name.toLowerCase(Locale.ROOT), ext = n.endsWith(".fb2.zip") ? "fb2" : n.lastIndexOf('.') > 0 ? n.substring(n.lastIndexOf('.') + 1) : "";
        int color;
        switch (MainActivity.kind(s.name)) {
            case "PDF": color = 0xFFD93025; break; case "DOCUMENT": color = 0xFF2B579A; break; case "SPREADSHEET": color = 0xFF1E7145; break;
            case "SLIDES": color = 0xFFC43E1C; break; case "E-BOOK": color = 0xFF6A4C93; break; case "E-MAIL": color = 0xFF3F51B5; break;
            case "WEB PAGE": color = 0xFF00838F; break; case "PICTURE": color = 0xFF00897B; break; case "COMIC": color = 0xFFE65100; break;
            case "VIDEO": color = 0xFF37474F; break; case "AUDIO": color = 0xFFC2185B; break; case "ARCHIVE": color = 0xFF6D4C41; break;
            case "TEXT": color = 0xFF546E7A; break; default: color = 0xFF757575;
        }
        String label = ext.isEmpty() ? "FILE" : ext.substring(0, Math.min(4, ext.length())).toUpperCase(Locale.ROOT);
        return new Tile(color, label, w, h, dp(c, 6));
    }
    static final class Tile extends Drawable {
        final Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG), fg = new Paint(Paint.ANTI_ALIAS_FLAG); final String label; final int w, h; final float r;
        Tile(int color, String label, int w, int h, float r) {
            this.label = label; this.w = w; this.h = h; this.r = r;
            bg.setColor(color); fg.setColor(Color.WHITE); fg.setTextAlign(Paint.Align.CENTER); fg.setTypeface(Typeface.DEFAULT_BOLD);
            fg.setTextSize(label.codePointCount(0, label.length()) == 1 ? w * .5f : w * .3f);
            while (fg.measureText(label) > w * .82f) fg.setTextSize(fg.getTextSize() * .9f);
            setBounds(0, 0, w, h);
        }
        final RectF b = new RectF(); // drawn in every frame of a scrolling list: kept, and set when the bounds change
        @Override protected void onBoundsChange(android.graphics.Rect bounds) { b.set(bounds); }
        @Override public void draw(Canvas c) {
            c.drawRoundRect(b, r, r, bg);
            Paint.FontMetrics fm = fg.getFontMetrics();
            c.drawText(label, b.centerX(), b.centerY() - (fm.ascent + fm.descent) / 2, fg);
        }
        @Override public int getIntrinsicWidth() { return w; }
        @Override public int getIntrinsicHeight() { return h; }
        @Override public void setAlpha(int a) { }
        @Override public void setColorFilter(ColorFilter f) { }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
    /** A thumbnail with rounded corners and a faint edge (white pages stay visible on light themes). */
    static final class Pic extends Drawable {
        final Bitmap b; final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG), edge = new Paint(Paint.ANTI_ALIAS_FLAG); final float r;
        Pic(Bitmap b, float r, float stroke) {
            this.b = b; this.r = r;
            p.setShader(new BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP));
            edge.setStyle(Paint.Style.STROKE); edge.setStrokeWidth(stroke); edge.setColor(0x33808080);
            setBounds(0, 0, b.getWidth(), b.getHeight());
        }
        final RectF o = new RectF(), in = new RectF(); // drawn in every frame of a scrolling list: kept, and set when the bounds change
        @Override protected void onBoundsChange(android.graphics.Rect bounds) {
            o.set(bounds);
            Matrix m = new Matrix(); m.setRectToRect(new RectF(0, 0, b.getWidth(), b.getHeight()), o, Matrix.ScaleToFit.FILL);
            p.getShader().setLocalMatrix(m);
            float k = edge.getStrokeWidth() / 2; in.set(o); in.inset(k, k);
        }
        @Override public void draw(Canvas c) {
            c.drawRoundRect(o, r, r, p);
            c.drawRoundRect(in, r, r, edge);
        }
        @Override public int getIntrinsicWidth() { return b.getWidth(); }
        @Override public int getIntrinsicHeight() { return b.getHeight(); }
        @Override public void setAlpha(int a) { p.setAlpha(a); }
        @Override public void setColorFilter(ColorFilter f) { p.setColorFilter(f); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}
