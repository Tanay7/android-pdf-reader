package io.github.tanay7.reader;

import android.annotation.SuppressLint;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.DashPathEffect;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Point;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.pdf.LoadParams;
import android.graphics.pdf.PdfDocument;
import android.graphics.pdf.PdfRenderer;
import android.graphics.pdf.RenderParams;
import android.graphics.pdf.component.PdfPageObject;
import android.graphics.pdf.component.PdfPageObjectType;
import android.graphics.pdf.component.PdfPageTextObject;
import android.graphics.pdf.content.PdfPageGotoLinkContent;
import android.graphics.pdf.content.PdfPageLinkContent;
import android.graphics.pdf.content.PdfPageTextContent;
import android.graphics.pdf.models.FormEditRecord;
import android.graphics.pdf.models.FormWidgetInfo;
import android.graphics.pdf.models.ListItem;
import android.graphics.pdf.models.PageMatchBounds;
import android.graphics.pdf.models.selection.PageSelection;
import android.graphics.pdf.models.selection.SelectionBoundary;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.os.ext.SdkExtensions;
import android.util.Log;
import android.util.LruCache;
import android.util.Pair;
import android.view.ActionMode;
import android.view.GestureDetector;
import android.view.HapticFeedbackConstants;
import android.view.KeyEvent;
import android.view.Menu;
import android.view.MenuItem;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.textclassifier.TextClassifier;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.OverScroller;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

/**
 * PDF view: vertical scroll or page-by-page, optional two-page spreads, lazy page sizes and bitmaps with sharp zoom
 * patches, trimmed margins, annotations (pen, highlighter, shapes, text boxes, stamps, pictures, sticky notes,
 * highlight/underline/strike-out of selected text, cover-and-replace), moving and resizing them, editing the PDF's
 * own text where Android allows it, links with a way back, forms, search, auto-scroll and parallel OCR.
 */
public final class PdfView extends View {
    interface Host { void toggleFocus(); void speak(String s); void state(); }
    static final int PAN = 0, PEN = 1, MARK = 2, ERASE = 3, NOTE = 4, TEXT = 5, LINE = 6, ARROW = 7, RECT = 8, OVAL = 9, SELECT = 10, EDIT = 11;
    static final float G = 12; // gap between pages, in PDF points
    static final String TAG = "LeanReader";

    static final class Ink {
        final int p, c; float w; final boolean m; float[] a = new float[32]; int len; boolean up = true; final Path path = new Path();
        Ink(int p, int c, float w, boolean m) { this.p = p; this.c = c; this.w = w; this.m = m; }
        void add(float x, float y) { // NaN = pen up
            if (len + 2 > a.length) a = Arrays.copyOf(a, a.length * 2);
            a[len++] = x; a[len++] = y;
            if (Float.isNaN(x)) { up = true; return; }
            if (up) { path.moveTo(x, y); path.lineTo(x + .01f, y); up = false; } else path.lineTo(x, y);
        }
        void reset() { len = 0; up = true; path.reset(); }
        /** p' = o + (p - o) * f + d for every point; the line width scales by f too. */
        void map(float ox, float oy, float f, float dx, float dy) {
            float[] o = Arrays.copyOf(a, len); int l = len;
            reset(); w *= f;
            for (int j = 0; j + 1 < l; j += 2) add(Float.isNaN(o[j]) ? Float.NaN : ox + (o[j] - ox) * f + dx, Float.isNaN(o[j + 1]) ? Float.NaN : oy + (o[j + 1] - oy) * f + dy);
        }
    }
    static final class Note { final int p; float x, y; String t; Note(int p, float x, float y, String t) { this.p = p; this.x = x; this.y = y; this.t = t; } }
    /** Text box; st = stamp (framed, bold). */
    static final class Box {
        final int p, c; final boolean st; float x, y, s; String t;
        Box(int p, float x, float y, int c, float s, String t, boolean st) { this.p = p; this.x = x; this.y = y; this.c = c; this.s = s; this.t = t; this.st = st; }
    }
    /** Mark on selected text: kind 0 highlight, 1 underline, 2 strike-out, 3 squiggly. */
    static final class Hl { final int p, c, kind; final float[] r; final String t; Hl(int p, int c, float[] r, String t, int kind) { this.p = p; this.c = c; this.r = r; this.t = t; this.kind = kind; } }
    /** Cover and replace: white boxes over text rectangles r, new text t on top (size s, colour c), its first baseline on the bottom of r's first box. */
    static final class Cover { final int p, c; final float[] r; final float s; String t; Cover(int p, int c, float[] r, float s, String t) { this.p = p; this.c = c; this.r = r; this.s = s; this.t = t; } }
    /** Picture from filesDir/img/f, w x h points with its top-left corner at x,y. */
    static final class Img { final int p; final String f; float x, y, w, h; Img(int p, String f, float x, float y, float w, float h) { this.p = p; this.f = f; this.x = x; this.y = y; this.w = w; this.h = h; } }
    static final class Patch { int p; float s, x, y; Bitmap b; }

    final ExecutorService io = Executors.newSingleThreadExecutor(); // PdfRenderer is single-threaded
    final Handler ui = new Handler(Looper.getMainLooper()), end = new Handler(Looper.getMainLooper()); // end: what a save does last (also when the screen was left meanwhile: close clears only ui)
    final ArrayList<Object> items = new ArrayList<>();
    /** {Boolean added, item}, {"swap", before, after} or {"obj", {page, id}, old text, new text}. */
    final ArrayDeque<Object[]> undo = new ArrayDeque<>(), redo = new ArrayDeque<>();
    final TreeSet<Integer> marks = new TreeSet<>(); // bookmarked pages
    final ArrayDeque<Float> back = new ArrayDeque<>(); // positions before jumps (links, contents, search, go to page)
    final LinkedHashMap<Integer, Bitmap> cache = new LinkedHashMap<>(16, .75f, true);
    final HashSet<Integer> pending = new HashSet<>();
    final ConcurrentHashMap<Integer, ArrayList<RectF>> forms = new ConcurrentHashMap<>();
    final Paint bp = new Paint(Paint.FILTER_BITMAP_FLAG), fill = new Paint(Paint.ANTI_ALIAS_FLAG), sp = new Paint(Paint.ANTI_ALIAS_FLAG),
            tp = new Paint(Paint.ANTI_ALIAS_FLAG), xp = new Paint(Paint.ANTI_ALIAS_FLAG), cov = new Paint(Paint.ANTI_ALIAS_FLAG), hp = new Paint(Paint.ANTI_ALIAS_FLAG);
    final RectF r = new RectF();
    final float[] loc = new float[2];
    final OverScroller fling;
    final float dp, slop;
    final Runnable patchTask = this::patch, autoTask = this::autoStep;
    GestureDetector gd; ScaleGestureDetector sd; Host host;
    PdfRenderer pdf; ParcelFileDescriptor fd; Uri src;
    int n, tool, pen = 0xFFE53935, hl = 0xFFFFD600, hit = -1, gutter = 0xFF777777, paper = Color.WHITE, shape, selPage = -1, downPage, turn;
    /** pw/ph: page size as laid out (visible part scaled to the widest page's width); rw/rh: real size in points; k = pw / visible width. */
    float[] pw = {}, ph = {}, px = {}, py = {}, rw = {}, rh = {}, k = {}, selRects = {};
    float docW = 1, docH = 1, slotW = 1, mh = 1, fit = 1, zoom = 1, sx, sy, want = -1, ax, ay, shown, penW = 2.2f, hlW = 14;
    float cl, ct, cr = 1, cb = 1; // trimmed margins: the visible part of every page, as fractions of its width/height
    volatile int gen, pgen, va = -1, vb = -1, sgen;
    volatile boolean closed;
    boolean multi, stylus, paged, spread, locked, selecting, selBusy, searching; // locked: opened with a password
    volatile boolean formsEdited; // the renderer holds form entries or text edits: set on its thread, where saving looks
    boolean formsDirty, lossy; // unsaved form entries or text edits; the last save could not keep every annotation
    int searched, toSearch;
    final ArrayList<FormEditRecord> edits = new ArrayList<>(); // replayed if the activity is recreated
    final ArrayList<Object[]> objEdits = new ArrayList<>();     // {page, object id, text} given to the PDF's own text, replayed likewise
    boolean[] measured; // renderer thread only: pages whose real size is known
    ActionMode selMode;
    boolean barDrag, exclOn; float barGrab; long barAt; // scroll thumb at the right edge: shown while scrolling, draggable
    float auto; long autoLast; // auto-scroll speed in dp per second (0 = off)
    Object sel; int drag; float lx, ly, dx0, dy0; boolean dragged; Object orig; // SELECT tool: item, drag mode, last point
    final Rect excl = new Rect();
    final Path ribbon = new Path(); String pageLabel; int labelPage = -1, labelN = -1; // drawn in every frame: kept
    final Runnable barHide = this::invalidate;
    final LruCache<String, Bitmap> pics = new LruCache<String, Bitmap>(24 << 20) { @Override protected int sizeOf(String k, Bitmap b) { return b.getAllocationByteCount(); } };
    final HashSet<String> picLoading = new HashSet<>();
    static final Charset WIN = Charset.forName("windows-1252");
    static final float BIG = 1.6e7f; // pixels (64 MB): the largest page image kept; Android refuses to draw bitmaps over 100 MB
    /** Highlight + text annotations, plus stamp and free-text annotations where the OS has those flags (else they are refused). */
    static final RenderParams PARAMS = params();
    @SuppressLint("InlinedApi") // constants are copied in at build time; an OS without them throws, and the fallback applies
    static RenderParams params() {
        int base = RenderParams.FLAG_RENDER_HIGHLIGHT_ANNOTATIONS | RenderParams.FLAG_RENDER_TEXT_ANNOTATIONS;
        try { return new RenderParams.Builder(RenderParams.RENDER_MODE_FOR_DISPLAY).setRenderFlags(base | RenderParams.FLAG_RENDER_STAMP_ANNOTATIONS | RenderParams.FLAG_RENDER_FREETEXT_ANNOTATIONS).build(); }
        catch (RuntimeException e) { return new RenderParams.Builder(RenderParams.RENDER_MODE_FOR_DISPLAY).setRenderFlags(base).build(); }
    }
    /** Android 16 QPR2 (36.1) and later, or the matching system update: the PDF's own text objects can be changed. */
    static final boolean OBJ = objApi();
    @SuppressLint("NewApi")
    static boolean objApi() {
        try { return Build.VERSION.SDK_INT_FULL >= Build.VERSION_CODES_FULL.BAKLAVA_1 || SdkExtensions.getExtensionVersion(Build.VERSION_CODES.S) >= 18; }
        catch (Throwable t) { return false; }
    }
    Ink cur; Point selA, selB; String selText = "";
    ArrayList<Patch> patches = new ArrayList<>();
    ArrayList<float[]> hits = new ArrayList<>();
    ArrayList<String> hitText = new ArrayList<>();

    public PdfView(Context c) {
        super(c);
        dp = getResources().getDisplayMetrics().density;
        slop = ViewConfiguration.get(c).getScaledTouchSlop();
        fling = new OverScroller(c);
        sp.setStyle(Paint.Style.STROKE); sp.setStrokeCap(Paint.Cap.ROUND); sp.setStrokeJoin(Paint.Join.ROUND);
        tp.setTextSize(13 * dp); tp.setTextAlign(Paint.Align.CENTER); tp.setColor(Color.WHITE);
        hp.setStyle(Paint.Style.STROKE); hp.setStrokeWidth(1.5f * dp); hp.setPathEffect(new DashPathEffect(new float[]{6 * dp, 4 * dp}, 0));
        gd = new GestureDetector(c, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onDown(MotionEvent e) { fling.forceFinished(true); downPage = curPage(); return true; }
            @Override public boolean onScroll(MotionEvent a, MotionEvent e, float dx, float dy) {
                if (e.getPointerCount() == 1 && !sd.isInProgress() && !selecting) scrollBy2(dx, dy);
                return true;
            }
            @Override public boolean onFling(MotionEvent a, MotionEvent e, float vx, float vy) {
                if (selecting) return true;
                if (paged && zoom <= 1.05f) { snap(Math.abs(vx) > Math.abs(vy) ? (vx < 0 ? 1 : -1) : 0); return true; }
                fling.fling((int) sx, (int) sy, (int) -vx, (int) -vy, 0, (int) maxX(), 0, (int) maxY());
                postInvalidateOnAnimation(); return true;
            }
            @Override public boolean onDoubleTap(MotionEvent e) { zoomTo(zoom > 1.2f ? 1 : 2.5f, e.getX(), e.getY()); return true; }
            @Override public boolean onSingleTapConfirmed(MotionEvent e) { performClick(); tap(e.getX(), e.getY()); return true; }
            @Override public void onLongPress(MotionEvent e) { if (tool == PAN || tool == EDIT) startSel(e.getX(), e.getY()); }
        });
        sd = new ScaleGestureDetector(c, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            float lx, ly;
            @Override public boolean onScaleBegin(ScaleGestureDetector d) { lx = d.getFocusX(); ly = d.getFocusY(); cur = null; return true; }
            @Override public boolean onScale(ScaleGestureDetector d) {
                float fx = d.getFocusX(), fy = d.getFocusY();
                zoomTo(zoom * d.getScaleFactor(), fx, fy);
                scrollBy2(lx - fx, ly - fy); lx = fx; ly = fy; return true;
            }
            @Override public void onScaleEnd(ScaleGestureDetector d) { snap(0); }
        });
        sd.setQuickScaleEnabled(false);
    }

    // ---------- geometry: screen = doc * S - scroll + centring offset ----------
    float S() { return fit * zoom; }
    float ox() { return Math.max(0, (getWidth() - docW * S()) / 2); }
    float oy() { return Math.max(0, (getHeight() - docH * S()) / 2); }
    float X(float d) { return d * S() - sx + ox(); }
    float Y(float d) { return d * S() - sy + oy(); }
    float maxX() { return Math.max(0, docW * S() - getWidth()); }
    float maxY() { return Math.max(0, docH * S() - getHeight()); }
    /** Visible part of page i (trimmed margins), in real page points: offset and size. */
    float cx(int i) { return rw[i] * cl; }
    float cy(int i) { return rh[i] * ct; }
    float vw(int i) { return rw[i] * (cr - cl); }
    float vh(int i) { return rh[i] * (cb - ct); }
    /** Page i point (real PDF points) -> screen. */
    float sxOf(int i, float u) { return X(px[i] + (u - cx(i)) * k[i]); }
    float syOf(int i, float v) { return Y(py[i] + (v - cy(i)) * k[i]); }
    void clamp() { sx = Math.max(0, Math.min(sx, maxX())); sy = Math.max(0, Math.min(sy, maxY())); }
    void scrollBy2(float dx, float dy) { sx += dx; sy += dy; clamp(); moved(); }
    void moved() { invalidate(); ui.removeCallbacks(patchTask); ui.postDelayed(patchTask, 180); if (selMode != null) selMode.invalidateContentRect();
        barAt = SystemClock.uptimeMillis(); ui.removeCallbacks(barHide); ui.postDelayed(barHide, 2600);
    }
    /** Scroll thumb: {top, length, scroll range, 1 when it flips pages sideways (page-by-page mode)}; null if nothing scrolls. */
    float[] bar() {
        boolean side = paged && zoom <= 1.05f;
        float range = side ? maxX() : maxY(), H = getHeight();
        if (n == 0 || range <= 0 || H <= 0) return null;
        float[] t = Core.thumb(H, side ? getWidth() : H, range, side ? sx : sy, 48 * dp);
        return new float[]{t[0], t[1], range, side ? 1 : 0};
    }
    boolean barVisible() { return barDrag || SystemClock.uptimeMillis() - barAt < 2500; }
    /** Dragging the scroll thumb; returns true while the thumb owns the gesture. */
    boolean barTouch(MotionEvent e) {
        int act = e.getActionMasked(); float y = e.getY(); float[] b = bar();
        if (act == MotionEvent.ACTION_DOWN) {
            barDrag = b != null && barVisible() && e.getX() >= getWidth() - 28 * dp && y >= b[0] - 8 * dp && y <= b[0] + b[1] + 8 * dp;
            if (barDrag) { fling.forceFinished(true); barGrab = y - b[0]; invalidate(); }
            if (e.getX() >= getWidth() - 28 * dp) Log.d(TAG, "edge touch at y " + Math.round(y) + ", thumb " + (b == null ? "none" : Math.round(b[0]) + "+" + Math.round(b[1]))
                    + (barVisible() ? " shown" : " hidden") + (barDrag ? ", grabbed" : ", not grabbed"));
            return barDrag;
        }
        if (!barDrag) return false;
        if (act == MotionEvent.ACTION_MOVE && b != null) {
            float p = Core.thumbPos(getHeight(), b[1], b[2], y - barGrab);
            if (b[3] > 0) sx = p; else sy = p;
            clamp(); moved();
        } else if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) { barDrag = false; snap(0); moved(); Log.d(TAG, "thumb released on page " + (curPage() + 1) + " of " + n); }
        return true;
    }
    void zoomBy(float f) { zoomTo(zoom * f, getWidth() / 2f, getHeight() / 2f); }
    void zoomTo(float z, float fx, float fy) {
        z = Math.max(.5f, Math.min(8, z));
        float s0 = S(), dx = (fx + sx - ox()) / s0, dy = (fy + sy - oy()) / s0;
        zoom = z;
        sx = dx * S() - fx + ox(); sy = dy * S() - fy + oy(); clamp(); moved();
    }
    int pageNear(float x, float y) {
        float s = S(), best = Float.MAX_VALUE; int bi = 0;
        for (int i = 0; i < n; i++) {
            float l = X(px[i]), t = Y(py[i]);
            float dx = Math.max(0, Math.max(l - x, x - (l + pw[i] * s))), dy = Math.max(0, Math.max(t - y, y - (t + ph[i] * s))), d = dx * dx + dy * dy;
            if (d < best) { best = d; bi = i; if (d == 0) break; }
        }
        return bi;
    }
    int curPage() { return pageNear(getWidth() / 2f, getHeight() / 2f); }
    /** Screen position -> page i coordinates in real PDF points (loc[0], loc[1]). */
    void local(int i, float x, float y) { float s = S(); loc[0] = ((x + sx - ox()) / s - px[i]) / k[i] + cx(i); loc[1] = ((y + sy - oy()) / s - py[i]) / k[i] + cy(i); }
    int pageAt(float x, float y) {
        if (n == 0) return -1;
        int i = pageNear(x, y); local(i, x, y);
        return loc[0] >= cx(i) && loc[0] <= cx(i) + vw(i) && loc[1] >= cy(i) && loc[1] <= cy(i) + vh(i) ? i : -1;
    }
    float slotCenter(int p) { return Core.slotCenter(p, spread, slotW, G); }
    void go(int p) {
        if (n == 0) return;
        p = Math.max(0, Math.min(n - 1, p));
        if (paged) sx = slotCenter(p) * S() - getWidth() / 2f; else sy = (py[p] - G / 2) * S();
        clamp(); moved();
    }
    /** A jump the reader may want to undo: the current place is remembered for {@link #goBack}. */
    void jump(int p) {
        if (n == 0) return;
        float now = pos();
        if (back.isEmpty() || Math.abs(back.peek() - now) > .01f) back.push(now);
        while (back.size() > 50) back.removeLast();
        go(p);
        if (host != null) host.state();
    }
    boolean goBack() {
        Float f = back.poll();
        if (f == null) return false;
        place(f);
        if (host != null) host.state();
        return true;
    }
    /** Scrolls to a position from {@link #pos}: page index plus the fraction of it above the top edge. */
    void place(float f) {
        int p = Math.max(0, Math.min((int) f, n - 1)); float fr = f - (int) f;
        if (paged) sx = slotCenter(p) * S() - getWidth() / 2f; else sy = (py[p] + fr * ph[p]) * S();
        clamp(); moved();
    }
    void step(int d) { if (paged && zoom <= 1.05f) { downPage = curPage(); snap(d); } else scrollBy2(0, d * getHeight() * .9f); }
    void snap(int dir) {
        if (!paged || zoom > 1.05f || n == 0) return;
        int per = spread ? 2 : 1, t = Math.max(0, Math.min(n - 1, (dir == 0 ? curPage() : downPage) / per * per + dir * per)); // a swipe turns one page from where it began
        float tx = Math.max(0, Math.min(maxX(), slotCenter(t) * S() - getWidth() / 2f));
        fling.forceFinished(true); fling.startScroll((int) sx, (int) sy, (int) (tx - sx), 0, 260); postInvalidateOnAnimation();
    }
    float pos() {
        if (n == 0 || getHeight() == 0) return Math.max(0, want);
        if (paged) return curPage();
        int p = pageNear(getWidth() / 2f, 1);
        return p + Math.max(0, Math.min(.999f, ((sy - oy()) / S() - py[p]) / Math.max(1, ph[p])));
    }

    // ---------- document & layout ----------
    /**
     * Opens the document showing it at once: only the first page and the page to restore are measured here; the rest
     * get the first page's size until the worker has measured them (in ~40 ms slices between page renders).
     */
    void open(ParcelFileDescriptor f, String pass, Consumer<Exception> done) {
        long t0 = SystemClock.uptimeMillis();
        int at = Math.max(0, (int) want);
        bg(() -> {
            try {
                PdfRenderer rr = pass == null ? new PdfRenderer(f) : new PdfRenderer(f, new LoadParams.Builder().setPassword(pass).build());
                int c = rr.getPageCount(); float[] w = new float[c], h = new float[c]; boolean[] kn = new boolean[c];
                if (c == 0) { rr.close(); throw new IOException("this PDF has no pages"); }
                Exception bad = null; int shown = Math.min(at, c - 1), good = -1; // a page that can't be read stays blank: the others are still shown
                for (int i : new int[]{0, shown, c / 2, c - 1})
                    if (!kn[i] && (i == 0 || i == shown || good < 0)) try (PdfRenderer.Page p = rr.openPage(i)) { w[i] = p.getWidth(); h[i] = p.getHeight(); kn[i] = true; if (good < 0) good = i; } catch (Exception e) { bad = e; }
                if (good < 0) { rr.close(); throw bad; }
                for (int i = 0; i < c; i++) if (!kn[i]) { w[i] = w[good]; h[i] = h[good]; }
                formsEdited = !edits.isEmpty() || !objEdits.isEmpty(); // entries made before the activity was recreated
                for (FormEditRecord r : edits) try (PdfRenderer.Page p = rr.openPage(r.getPageNumber())) { p.applyEdit(r); } catch (Exception ignored) { }
                for (Object[] o : objEdits) objText(rr, (Integer) o[0], (Integer) o[1], (String) o[2]);
                pdf = rr; fd = f; measured = kn;
                ui.post(() -> { size(w, h); layout(); n = c; locked = pass != null; // layout() first: page positions must exist as soon as n > 0, even before the view has a size
                    relayout(); invalidate(); done.accept(null);
                    Log.i(TAG, "opened " + c + " pages in " + (SystemClock.uptimeMillis() - t0) + " ms"); });
                bg(() -> measurePages(rr, kn, 0, t0));
            } catch (Exception e) {
                try { f.close(); } catch (Exception ignored) { }
                ui.post(() -> done.accept(e));
            }
        });
    }
    /** Worker: real sizes of pages not measured yet, about 40 ms at a time, then the next slice queues behind page renders. */
    void measurePages(PdfRenderer rr, boolean[] kn, int from, long t0) {
        if (rr != pdf || closed) return;
        long end = SystemClock.uptimeMillis() + 40; int i = from;
        ArrayList<float[]> got = new ArrayList<>();
        for (; i < kn.length && SystemClock.uptimeMillis() < end; i++) {
            if (kn[i]) continue;
            try (PdfRenderer.Page p = rr.openPage(i)) { got.add(new float[]{i, p.getWidth(), p.getHeight()}); kn[i] = true; } catch (Exception e) { kn[i] = true; } // unreadable: it keeps its estimate
        }
        if (!got.isEmpty()) ui.post(() -> resized(got));
        if (i < kn.length) { int nx = i; bg(() -> measurePages(rr, kn, nx, t0)); }
        else Log.i(TAG, "measured all " + kn.length + " pages in " + (SystemClock.uptimeMillis() - t0) + " ms");
    }
    /** Real page sizes arrived: re-layout where they differ from the estimate, keeping the reading position. */
    void resized(List<float[]> got) {
        if (n == 0) return;
        boolean ch = false;
        for (float[] g : got) {
            int i = (int) g[0];
            if (i < n && (rw[i] != g[1] || rh[i] != g[2])) { rw[i] = g[1]; rh[i] = g[2]; cache.remove(i); ch = true; }
        }
        if (!ch) return;
        float keep = want >= 0 ? want : pos();
        size(rw, rh); patches = new ArrayList<>(); want = keep; relayout(); invalidate();
    }
    /** Every page is shown as wide as the widest one ("fit width" per page), so mixed page sizes all fill the screen. */
    void size(float[] w, float[] h) {
        rw = w; rh = h; int c = w.length; float mx = 1;
        for (int i = 0; i < c; i++) mx = Math.max(mx, vw(i));
        k = new float[c]; pw = new float[c]; ph = new float[c];
        for (int i = 0; i < c; i++) { k[i] = mx / Math.max(1, vw(i)); pw[i] = vw(i) * k[i]; ph[i] = vh(i) * k[i]; }
    }
    void layout() {
        float[][] l = Core.layout(pw, ph, paged, spread, G);
        px = l[0]; py = l[1]; docW = l[2][0]; docH = l[2][1]; slotW = l[2][2]; mh = l[2][3];
    }
    void relayout() {
        if (n == 0 || getWidth() == 0) return;
        layout();
        float f = paged ? Math.min(getWidth() / (slotW + 2 * G), getHeight() / docH) : Math.min(getWidth() / docW, getHeight() * 1.6f / (mh + 2 * G));
        if (f != fit) { fit = f; gen++; cache.clear(); pending.clear(); patches = new ArrayList<>(); }
        if (want >= 0) { float w = want; want = -1; place(w); }
        clamp(); moved();
    }
    void setMode(boolean pg, boolean spr) { if (n > 0 && want < 0) want = pos(); paged = pg; spread = spr; zoom = 1; fit = -1; relayout(); }
    @Override protected void onSizeChanged(int w, int h, int ow, int oh) { if (n > 0 && ow > 0 && want < 0) want = shown; relayout(); }
    /** Runs on the renderer thread; silently dropped once the view is closed. */
    boolean bg(Runnable r) { try { io.execute(r); return true; } catch (RejectedExecutionException e) { return false; } }
    void close() {
        closed = true; sgen++; auto = 0;
        ui.removeCallbacksAndMessages(null); // e.g. a pending patchTask must not run after the activity is gone
        removeCallbacks(autoTask);
        bg(() -> { try { if (pdf != null) pdf.close(); if (fd != null) fd.close(); } catch (Exception ignored) { } });
        io.shutdown();
    }
    void setColors(int[] t, boolean tinted) {
        gutter = t[0]; paper = tinted ? t[1] : Color.WHITE;
        // white -> theme paper, black -> theme ink: dark themes become a real night mode
        ColorMatrixColorFilter cf = tinted ? new ColorMatrixColorFilter(Core.tint(t[1], t[2])) : null;
        bp.setColorFilter(cf); cov.setColorFilter(cf); invalidate(); // cover boxes stand in for the page, so they are tinted like it
    }

    // ---------- trimmed margins ----------
    /** One crop for all pages from the ink on up to 8 sample pages (the current ones and some spread through the file). */
    void trimMargins(boolean on, Runnable done) {
        if (!on || n == 0) { setCrop(new float[]{0, 0, 1, 1}); done.run(); return; }
        int c = n, cur = curPage();
        bg(() -> {
            TreeSet<Integer> pick = new TreeSet<>();
            for (int j = 0; j < 4; j++) pick.add(Math.min(c - 1, cur + j));
            for (int j = 1; j <= 4; j++) pick.add((int) ((long) (c - 1) * j / 5));
            ArrayList<int[]> boxes = new ArrayList<>();
            for (int i : pick) try (PdfRenderer.Page p = pdf.openPage(i)) {
                int w = 160, h = Math.max(1, Math.round(160f * p.getHeight() / Math.max(1, p.getWidth())));
                Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); b.eraseColor(Color.WHITE);
                p.render(b, null, null, PARAMS);
                int[] px = new int[w * h]; b.getPixels(px, 0, w, 0, 0, w, h); b.recycle();
                int[] q = Core.ink(px, w, h, 235);
                boxes.add(q == null ? null : new int[]{q[0], q[1], q[2], q[3], w, h});
            } catch (Exception ignored) { }
            float[] f = Core.trim(boxes, .02f);
            ui.post(() -> { setCrop(f); done.run(); });
        });
    }
    boolean trimmed() { return cl > 0 || ct > 0 || cr < 1 || cb < 1; }
    void setCrop(float[] f) {
        cl = f[0]; ct = f[1]; cr = f[2]; cb = f[3];
        if (n == 0) return;
        float keep = want >= 0 ? want : pos();
        size(rw, rh); gen++; cache.clear(); pending.clear(); patches = new ArrayList<>(); fit = -1; want = keep; relayout();
    }

    // ---------- rendering ----------
    /** Renders page i into a w x h bitmap; m maps page points to pixels (null: the whole page fills the bitmap). */
    Bitmap render(int i, int w, int h, Matrix m) {
        try (PdfRenderer.Page p = pdf.openPage(i)) {
            note(i, p);
            Bitmap b = Bitmap.createBitmap(Math.max(1, w), Math.max(1, h), Bitmap.Config.ARGB_8888);
            b.eraseColor(Color.WHITE);
            p.render(b, null, m, PARAMS);
            if (!forms.containsKey(i)) {
                ArrayList<RectF> f = new ArrayList<>();
                try { for (FormWidgetInfo fw : p.getFormWidgetInfos()) if (!fw.isReadOnly()) f.add(new RectF(fw.getWidgetRect())); } catch (Exception ignored) { }
                forms.put(i, f);
            }
            return b;
        } catch (Exception | OutOfMemoryError e) { return null; }
    }
    /** Worker: the first time a page is opened, its real size replaces the estimate. */
    void note(int i, PdfRenderer.Page p) {
        boolean[] kn = measured;
        if (kn == null || i >= kn.length || kn[i]) return;
        kn[i] = true;
        float[] g = {i, p.getWidth(), p.getHeight()};
        ui.post(() -> resized(Collections.singletonList(g)));
    }
    void request(int i) {
        if (!pending.add(i)) return;
        float q = (float) Math.min(1, Math.sqrt(BIG / Math.max(1, pw[i] * fit * ph[i] * fit))); // very long page: smaller base image, sharpened by patch()
        int g = gen, w = Math.round(pw[i] * fit * q), h = Math.round(ph[i] * fit * q);
        Matrix m = null;
        if (trimmed()) { m = new Matrix(); m.setTranslate(-cx(i), -cy(i)); float z = w / Math.max(1, vw(i)); m.postScale(z, z); }
        Matrix mm = m;
        bg(() -> {
            Bitmap b = i >= va - 2 && i <= vb + 2 && g == gen ? render(i, w, h, mm) : null;
            ui.post(() -> { pending.remove(i); if (b != null && g == gen) { cache.put(i, b); trim(); invalidate(); } });
        });
    }
    void trim() {
        long sum = 0; for (Bitmap b : cache.values()) sum += b.getAllocationByteCount();
        Iterator<Map.Entry<Integer, Bitmap>> it = cache.entrySet().iterator();
        while (sum > (96L << 20) && it.hasNext()) {
            Map.Entry<Integer, Bitmap> e = it.next(); int k = e.getKey();
            if (k < va || k > vb) { sum -= e.getValue().getAllocationByteCount(); it.remove(); }
        }
    }
    /** When zoomed in and idle, re-render just the visible part of each page at full resolution. */
    void patch() {
        if (n == 0 || va < 0) return;
        float s = S(); int g = ++pgen;
        boolean capped = false;
        for (int i = va; i <= vb && i < n; i++) capped |= pw[i] * fit * ph[i] * fit > BIG;
        if (s <= fit * 1.05f && !capped) { patches = new ArrayList<>(); return; }
        int W = getWidth(), H = getHeight();
        ArrayList<float[]> jobs = new ArrayList<>();
        for (int i = va; i <= vb && i < n; i++) {
            float l = X(px[i]), t = Y(py[i]);
            float x0 = Math.max(0, l), y0 = Math.max(0, t), x1 = Math.min(W, l + pw[i] * s), y1 = Math.min(H, t + ph[i] * s);
            if (x1 - x0 >= 1 && y1 - y0 >= 1) jobs.add(new float[]{i, x0 - l, y0 - t, x1 - x0, y1 - y0, cx(i), cy(i)});
        }
        bg(() -> {
            ArrayList<Patch> out = new ArrayList<>();
            for (float[] j : jobs) {
                if (g != pgen) return;
                float sk = s * k[(int) j[0]]; Matrix m = new Matrix(); m.setTranslate(-j[5], -j[6]); m.postScale(sk, sk); m.postTranslate(-j[1], -j[2]);
                Bitmap b = render((int) j[0], (int) j[3], (int) j[4], m);
                if (b == null) continue;
                Patch p = new Patch(); p.p = (int) j[0]; p.s = s; p.x = j[1] / s; p.y = j[2] / s; p.b = b; out.add(p);
            }
            ui.post(() -> { if (g == pgen) { patches = out; invalidate(); } });
        });
    }
    @Override public void computeScroll() {
        if (fling.computeScrollOffset()) { sx = fling.getCurrX(); sy = fling.getCurrY(); clamp(); moved(); postInvalidateOnAnimation(); }
    }
    @Override protected void onDraw(Canvas c) {
        c.drawColor(gutter);
        if (n == 0) return;
        float s = S(); int W = getWidth(), H = getHeight(), a = -1, b = -1;
        for (int i = 0; i < n; i++) {
            float l = X(px[i]), t = Y(py[i]), rr = l + pw[i] * s, bt = t + ph[i] * s;
            if (bt < 0 || t > H || rr < 0 || l > W) continue;
            if (a < 0) a = i;
            b = i;
            r.set(l, t, rr, bt);
            fill.setColor(paper); c.drawRect(r, fill);
            Bitmap bm = cache.get(i);
            if (bm != null) c.drawBitmap(bm, null, r, bp); else request(i);
            for (Patch p : patches) if (p.p == i && p.s == s) c.drawBitmap(p.b, l + p.x * s, t + p.y * s, bp);
            float sk = s * k[i]; // annotations are stored in real page points
            c.save(); c.translate(l, t); c.scale(sk, sk); c.translate(-cx(i), -cy(i)); c.clipRect(cx(i), cy(i), cx(i) + vw(i), cy(i) + vh(i));
            drawAnn(c, i, sk);
            c.restore();
        }
        va = a; vb = b;
        shown = pos(); // position as last drawn, used when the view is resized
        int cp = curPage();
        if (cp != labelPage || n != labelN) { labelPage = cp; labelN = n; pageLabel = (cp + 1) + " / " + n; }
        label(c, pageLabel, H - 32 * dp);
        if (searching) label(c, "Searching… page " + Math.min(searched + 1, toSearch) + " of " + toSearch + " · " + hits.size() + " found", 34 * dp);
        if (sel != null && items.contains(sel)) handles(c, sel);
        float[] sb = barVisible() ? bar() : null;
        if (sb != null) {
            fill.setColor(barDrag ? 0xE6808080 : 0x99808080);
            r.set(W - 9 * dp, sb[0] + 2 * dp, W - 3 * dp, sb[0] + sb[1] - 2 * dp); c.drawRoundRect(r, 3 * dp, 3 * dp, fill);
            int top = (int) sb[0], bot = (int) (sb[0] + sb[1]); // keep the system's edge "back" swipe off the thumb
            if (!exclOn || excl.top != top || excl.bottom != bot) { excl.set(W - (int) (28 * dp), top, W, bot); setSystemGestureExclusionRects(Collections.singletonList(excl)); exclOn = true; }
        } else if (exclOn) { setSystemGestureExclusionRects(Collections.emptyList()); exclOn = false; }
    }
    /** Pill-shaped label centred at height y. */
    void label(Canvas c, String text, float y) {
        float tw = tp.measureText(text) / 2 + 14 * dp, W = getWidth();
        r.set(W / 2f - tw, y - 14 * dp, W / 2f + tw, y + 14 * dp);
        fill.setColor(0x99000000); c.drawRoundRect(r, 14 * dp, 14 * dp, fill);
        c.drawText(text, W / 2f, y + 5 * dp, tp);
    }
    /** SELECT tool: dashed frame, delete handle (top right) and resize handle (bottom right) of the chosen item. */
    void handles(Canvas c, Object o) {
        int p = page(o);
        if (p < 0 || p >= n) return;
        RectF b = bounds(o);
        float l = sxOf(p, b.left), t = syOf(p, b.top), rr = sxOf(p, b.right), bt = syOf(p, b.bottom), q = 11 * dp;
        hp.setColor(0xFF3D7BFD); c.drawRect(l, t, rr, bt, hp);
        fill.setColor(0xFFE53935); c.drawCircle(rr, t, q, fill);
        sp.setColor(Color.WHITE); sp.setStrokeWidth(2 * dp); c.drawLine(rr - q / 2.5f, t - q / 2.5f, rr + q / 2.5f, t + q / 2.5f, sp); c.drawLine(rr - q / 2.5f, t + q / 2.5f, rr + q / 2.5f, t - q / 2.5f, sp);
        if (resizable(o)) { fill.setColor(0xFF3D7BFD); c.drawCircle(rr, bt, q, fill); }
    }
    void drawAnn(Canvas c, int i, float s) {
        float u = dp / s;
        ArrayList<RectF> f = forms.get(i);
        if (f != null) { fill.setColor(0x223D7BFD); for (RectF q : f) c.drawRect(q, fill); }
        for (Object o : items) {
            if (page(o) != i) continue;
            if (o instanceof Note) {
                Note t = (Note) o;
                fill.setColor(0xFFFFC107); c.drawCircle(t.x, t.y, 10 * u, fill);
                fill.setColor(0xFF5D4037); c.drawCircle(t.x, t.y, 3.5f * u, fill);
            } else if (o instanceof Img) {
                Img m = (Img) o; Bitmap bm = pic(m.f, false);
                r.set(m.x, m.y, m.x + m.w, m.y + m.h);
                if (bm != null) c.drawBitmap(bm, null, r, bp); else { fill.setColor(0x33808080); c.drawRect(r, fill); }
            } else drawItem(c, o, sp, fill, xp, cov);
        }
        if (cur != null && cur.p == i) drawInk(c, cur, sp);
        for (int h = 0; h < hits.size(); h++) {
            float[] m = hits.get(h);
            if ((int) m[0] != i) continue;
            fill.setColor(h == hit ? 0x99FF6D00 : 0x55FFB300);
            for (int q = 1; q + 3 < m.length; q += 4) c.drawRect(m[q], m[q + 1], m[q + 2], m[q + 3], fill);
        }
        if (selPage == i) { fill.setColor(0x553D7BFD); rects(c, selRects, fill); }
        if (marks.contains(i)) {
            Path rb = ribbon; float x = cx(i) + vw(i) - 14 * u, y = cy(i);
            rb.reset(); rb.moveTo(x - 16 * u, y); rb.lineTo(x, y); rb.lineTo(x, y + 26 * u); rb.lineTo(x - 8 * u, y + 20 * u); rb.lineTo(x - 16 * u, y + 26 * u); rb.close();
            fill.setColor(0xFFE53935); c.drawPath(rb, fill);
        }
    }
    /** Ink, text marks, text boxes/stamps and cover boxes; the same drawing on screen and in exported pages. */
    static void drawItem(Canvas c, Object o, Paint stroke, Paint fill, Paint text, Paint cover) {
        if (o instanceof Ink) drawInk(c, (Ink) o, stroke);
        else if (o instanceof Hl) drawHl(c, (Hl) o, fill, stroke);
        else if (o instanceof Box) drawBox(c, (Box) o, text);
        else if (o instanceof Cover) {
            Cover v = (Cover) o;
            cover.setStyle(Paint.Style.FILL); cover.setColor(Color.WHITE); rects(c, v.r, cover);
            cover.setColor(v.c); cover.setTextSize(v.s);
            String[] ls = v.t.split("\n", -1);
            for (int j = 0; j < ls.length; j++) c.drawText(ls[j], v.r[0], v.r[3] + v.s * 1.25f * j, cover);
        }
    }
    static void rects(Canvas c, float[] q, Paint p) { for (int j = 0; j + 3 < q.length; j += 4) c.drawRect(q[j], q[j + 1], q[j + 2], q[j + 3], p); }
    static void drawInk(Canvas c, Ink k, Paint p) { p.setColor(k.m ? (k.c & 0xFFFFFF) | 0x66000000 : k.c); p.setStrokeWidth(k.w); c.drawPath(k.path, p); }
    /** Highlight as a translucent fill; underline, strike-out and squiggly as lines placed like PdfLite.markup draws them. */
    static void drawHl(Canvas c, Hl h, Paint fill, Paint stroke) {
        if (h.kind == 0) { fill.setColor((h.c & 0xFFFFFF) | 0x66000000); rects(c, h.r, fill); return; }
        stroke.setColor(h.c);
        for (int j = 0; j + 3 < h.r.length; j += 4) {
            float l = h.r[j], t = h.r[j + 1], rt = h.r[j + 2], bt = h.r[j + 3], ht = bt - t;
            stroke.setStrokeWidth(Math.max(.5f, ht * .07f));
            if (h.kind == 3) {
                Path z = new Path(); float step = Math.max(1, ht / 5); boolean up = true;
                for (float x = l; x <= rt + step / 2; x += step, up = !up) { float y = up ? bt - ht * .2f : bt - ht * .04f; if (x == l) z.moveTo(x, y); else z.lineTo(Math.min(x, rt), y); }
                c.drawPath(z, stroke);
            } else { float y = h.kind == 2 ? t + ht * .55f : bt - ht * .1f; c.drawLine(l, y, rt, y, stroke); }
        }
    }
    static void drawBox(Canvas c, Box b, Paint p) {
        p.setStyle(Paint.Style.FILL); p.setTextSize(b.s); p.setColor(b.c); p.setFakeBoldText(b.st);
        String[] ls = b.t.split("\n", -1); float pad = b.st ? b.s * .35f : 0;
        for (int k = 0; k < ls.length; k++) c.drawText(ls[k], b.x + pad, b.y + pad + b.s * (.9f + 1.25f * k), p);
        if (b.st) { RectF q = boxRect(b, p); p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(b.s * .1f); c.drawRect(q, p); p.setStyle(Paint.Style.FILL); }
        p.setFakeBoldText(false);
    }
    static RectF boxRect(Box b, Paint p) {
        p.setTextSize(b.s); p.setFakeBoldText(b.st); float w = 0; String[] ls = b.t.split("\n", -1);
        for (String l : ls) w = Math.max(w, p.measureText(l));
        p.setFakeBoldText(false);
        float pad = b.st ? b.s * .35f : 0;
        return new RectF(b.x, b.y, b.x + w + 2 * pad + (b.st ? 4 : 0), b.y + ls.length * b.s * 1.25f + 2 * pad);
    }
    static void shape(Ink k, int kind, float x0, float y0, float x1, float y1) {
        k.reset();
        if (kind == RECT) { k.add(x0, y0); k.add(x1, y0); k.add(x1, y1); k.add(x0, y1); k.add(x0, y0); return; }
        if (kind == OVAL) {
            float cx = (x0 + x1) / 2, cy = (y0 + y1) / 2, rx = Math.abs(x1 - x0) / 2, ry = Math.abs(y1 - y0) / 2;
            for (int i = 0; i <= 48; i++) { double a = i * Math.PI / 24; k.add(cx + rx * (float) Math.cos(a), cy + ry * (float) Math.sin(a)); }
            return;
        }
        k.add(x0, y0); k.add(x1, y1);
        if (kind == ARROW) {
            double a = Math.atan2(y1 - y0, x1 - x0), L = 6 + 3 * k.w;
            k.add(Float.NaN, Float.NaN);
            k.add(x1 - (float) (L * Math.cos(a - .5)), y1 - (float) (L * Math.sin(a - .5))); k.add(x1, y1);
            k.add(x1 - (float) (L * Math.cos(a + .5)), y1 - (float) (L * Math.sin(a + .5)));
        }
    }
    /** Picture for an Img item, decoded on the renderer thread (sync: decode right here, for export). */
    Bitmap pic(String f, boolean sync) {
        Bitmap b = pics.get(f);
        if (b != null || sync) return b != null ? b : BitmapFactory.decodeFile(new File(imgDir(getContext()), f).getPath());
        if (picLoading.add(f)) bg(() -> {
            Bitmap d = BitmapFactory.decodeFile(new File(imgDir(getContext()), f).getPath());
            ui.post(() -> { picLoading.remove(f); if (d != null) { pics.put(f, d); invalidate(); } });
        });
        return null;
    }
    static File imgDir(Context c) { File d = new File(c.getFilesDir(), "img"); d.mkdirs(); return d; }

    // ---------- annotation list with undo/redo ----------
    void add(Object o) { items.add(o); undo.push(new Object[]{true, o}); redo.clear(); invalidate(); }
    void remove(Object o) { if (items.remove(o)) { undo.push(new Object[]{false, o}); redo.clear(); if (o == sel) sel = null; invalidate(); } }
    /** Replaces an item with a changed copy (so undo can swap the two back). */
    void swap(Object before, Object after) {
        int i = items.indexOf(before);
        if (i < 0) return;
        items.set(i, after); undo.push(new Object[]{"swap", before, after}); redo.clear(); invalidate();
    }
    void undo() { Object[] a = undo.poll(); if (a == null) return; apply(a, true); redo.push(a); invalidate(); }
    void redo() { Object[] a = redo.poll(); if (a == null) return; apply(a, false); undo.push(a); invalidate(); }
    void apply(Object[] a, boolean back) {
        sel = null;
        if (a[0] instanceof Boolean) { if ((Boolean) a[0] ^ back) items.add(a[1]); else items.remove(a[1]); }
        else if ("swap".equals(a[0])) { int i = items.indexOf(back ? a[2] : a[1]); if (i >= 0) items.set(i, back ? a[1] : a[2]); }
        else if ("obj".equals(a[0])) { int[] pi = (int[]) a[1]; setObjText(pi[0], pi[1], (String) (back ? a[2] : a[3])); }
    }
    void toggleBookmark() { int p = curPage(); if (!marks.remove(p)) marks.add(p); invalidate(); }
    /** {page, label} of notes, text boxes, stamps, covered text and text marks, sorted by page. */
    ArrayList<Object[]> listing() {
        ArrayList<Object[]> l = new ArrayList<>();
        for (Object o : items) {
            if (o instanceof Note) l.add(new Object[]{((Note) o).p, "📝 " + ((Note) o).t});
            else if (o instanceof Box) l.add(new Object[]{((Box) o).p, (((Box) o).st ? "▣ " : "T  ") + ((Box) o).t});
            else if (o instanceof Cover) l.add(new Object[]{((Cover) o).p, "✎ " + ((Cover) o).t});
            else if (o instanceof Hl) l.add(new Object[]{((Hl) o).p, new String[]{"🖍 ", "U̲ ", "S̶ ", "≈ "}[((Hl) o).kind] + ((Hl) o).t});
        }
        l.sort((a, b) -> (Integer) a[0] - (Integer) b[0]);
        return l;
    }
    static int page(Object o) {
        return o instanceof Ink ? ((Ink) o).p : o instanceof Hl ? ((Hl) o).p : o instanceof Box ? ((Box) o).p : o instanceof Note ? ((Note) o).p
                : o instanceof Cover ? ((Cover) o).p : o instanceof Img ? ((Img) o).p : -1;
    }
    /** Bounds of an item in page points. */
    RectF bounds(Object o) {
        if (o instanceof Ink) {
            Ink q = (Ink) o; RectF b = null;
            for (int j = 0; j + 1 < q.len; j += 2) if (!Float.isNaN(q.a[j])) { if (b == null) b = new RectF(q.a[j], q.a[j + 1], q.a[j], q.a[j + 1]); else b.union(q.a[j], q.a[j + 1]); }
            if (b == null) b = new RectF();
            b.inset(-q.w / 2, -q.w / 2); return b;
        }
        if (o instanceof Box) return boxRect((Box) o, xp);
        if (o instanceof Img) { Img m = (Img) o; return new RectF(m.x, m.y, m.x + m.w, m.y + m.h); }
        if (o instanceof Note) { Note t = (Note) o; float q = 12 * dp / Math.max(1e-3f, S() * k[Math.min(t.p, n - 1)]); return new RectF(t.x - q, t.y - q, t.x + q, t.y + q); }
        float[] q = o instanceof Hl ? ((Hl) o).r : o instanceof Cover ? ((Cover) o).r : new float[0];
        RectF b = new RectF(q.length > 3 ? q[0] : 0, q.length > 3 ? q[1] : 0, q.length > 3 ? q[2] : 0, q.length > 3 ? q[3] : 0);
        for (int j = 4; j + 3 < q.length; j += 4) b.union(q[j], q[j + 1], q[j + 2], q[j + 3]);
        return b;
    }
    static boolean movable(Object o) { return o instanceof Ink || o instanceof Box || o instanceof Note || o instanceof Img; }
    static boolean resizable(Object o) { return o instanceof Ink || o instanceof Box || o instanceof Img; }
    Object itemAt(float x, float y, boolean tapOnly) {
        int p = pageAt(x, y);
        if (p < 0) return null;
        float u = loc[0], v = loc[1], s = S() * k[p], tol = 14 * dp / s;
        for (int k = items.size() - 1; k >= 0; k--) {
            Object o = items.get(k);
            if (page(o) != p) continue;
            if (o instanceof Note) { Note t = (Note) o; if (Math.hypot(t.x - u, t.y - v) < 24 * dp / s) return o; }
            else if (o instanceof Box || o instanceof Cover) { if (bounds(o).contains(u, v) || o instanceof Cover && inRects(((Cover) o).r, u, v)) return o; }
            else if (tapOnly) continue;
            else if (o instanceof Img) { if (bounds(o).contains(u, v)) return o; }
            else if (o instanceof Ink) { Ink q = (Ink) o; if (near(q, u, v, tol + q.w / 2)) return o; }
            else if (o instanceof Hl) { if (inRects(((Hl) o).r, u, v)) return o; }
        }
        return null;
    }
    static boolean inRects(float[] r, float u, float v) {
        for (int j = 0; j + 3 < r.length; j += 4) if (u >= r[j] && u <= r[j + 2] && v >= r[j + 1] && v <= r[j + 3]) return true;
        return false;
    }

    // ---------- input ----------
    /** True when (u,v) is within r of any segment of the stroke, not just of its points (NaN separates sub-paths). */
    static boolean near(Ink q, float u, float v, float r) {
        for (int j = 0; j + 1 < q.len; j += 2) {
            if (Float.isNaN(q.a[j])) continue;
            boolean seg = j >= 2 && !Float.isNaN(q.a[j - 2]);
            if ((seg ? Core.segDist(u, v, q.a[j - 2], q.a[j - 1], q.a[j], q.a[j + 1]) : Math.hypot(q.a[j] - u, q.a[j + 1] - v)) < r) return true;
        }
        return false;
    }
    @Override public boolean onTouchEvent(MotionEvent e) {
        int tt = e.getToolType(0), act = e.getActionMasked();
        if (act == MotionEvent.ACTION_DOWN && auto > 0) setAuto(0); // touching the page stops auto-scroll
        if (drag != 0 && e.getPointerCount() > 1) { // a second finger: the move so far stays, then pinch and pan as usual
            if (dragged && orig != null) { undo.push(new Object[]{"swap", orig, sel}); redo.clear(); }
            drag = 0; dragged = false; orig = null;
        }
        if (tool == SELECT && !multi && e.getPointerCount() == 1 && (drag != 0 || act == MotionEvent.ACTION_DOWN) && !barDrag && selTouch(e)) return true;
        sd.onTouchEvent(e);
        if (tt == MotionEvent.TOOL_TYPE_STYLUS || tt == MotionEvent.TOOL_TYPE_ERASER) stylus = true;
        int t = tt == MotionEvent.TOOL_TYPE_ERASER ? ERASE : tool;
        // once a stylus is seen, fingers pan and the pen draws (palm-friendly)
        boolean draw = (t == PEN || t == MARK || t == ERASE || (t >= LINE && t <= OVAL)) && !(stylus && tt == MotionEvent.TOOL_TYPE_FINGER);
        if ((!draw || barDrag) && barTouch(e)) return true; // the thumb is only grabbed when a finger would otherwise pan
        if (!draw) {
            gd.onTouchEvent(e);
            if (selecting && act == MotionEvent.ACTION_MOVE) {
                local(selPage, e.getX(), e.getY());
                Point q = new Point((int) loc[0], (int) loc[1]);
                if (!q.equals(selB)) { selB = q; querySel(); }
            }
            if (act == MotionEvent.ACTION_UP) { if (selecting) endSel(); else if (fling.isFinished()) snap(0); }
            else if (act == MotionEvent.ACTION_CANCEL && selecting) clearSel();
            return true;
        }
        if (e.getPointerCount() > 1) { multi = true; cur = null; invalidate(); }
        if (multi) { if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) { multi = false; snap(0); } return true; }
        float x = e.getX(), y = e.getY();
        if (t == ERASE) { if (act != MotionEvent.ACTION_UP) { Object o = itemAt(x, y, false); if (o != null) remove(o); } return true; }
        if (act == MotionEvent.ACTION_DOWN) {
            int p = pageAt(x, y);
            if (p >= 0) { cur = t == MARK ? new Ink(p, hl, hlW, true) : new Ink(p, pen, penW, false); shape = t >= LINE ? t : 0; ax = loc[0]; ay = loc[1]; cur.add(ax, ay); }
        } else if (cur != null && act == MotionEvent.ACTION_MOVE) {
            if (shape != 0) { local(cur.p, x, y); shape(cur, shape, ax, ay, loc[0], loc[1]); }
            else {
                for (int h = 0; h < e.getHistorySize(); h++) { local(cur.p, e.getHistoricalX(h), e.getHistoricalY(h)); cur.add(loc[0], loc[1]); }
                local(cur.p, x, y); cur.add(loc[0], loc[1]);
            }
            invalidate();
        } else if (cur != null && act == MotionEvent.ACTION_UP) { if (shape == 0 || cur.len > 2) add(cur); cur = null; invalidate(); }
        else if (act == MotionEvent.ACTION_CANCEL) { cur = null; invalidate(); }
        return true;
    }
    /**
     * SELECT tool, one finger: the red handle deletes, the blue one resizes, dragging moves, a tap on a chosen note or
     * text opens it. Returns false (so the page pans) when the finger lands on no item.
     */
    boolean selTouch(MotionEvent e) {
        int act = e.getActionMasked(); float x = e.getX(), y = e.getY();
        if (act == MotionEvent.ACTION_DOWN) {
            drag = 0; dragged = false; dx0 = x; dy0 = y; orig = null;
            float h = 24 * dp;
            if (sel != null && items.contains(sel)) {
                int p = page(sel); RectF b = bounds(sel);
                if (Math.hypot(x - sxOf(p, b.right), y - syOf(p, b.top)) < h) { remove(sel); sel = null; drag = 3; return true; }
                if (resizable(sel) && Math.hypot(x - sxOf(p, b.right), y - syOf(p, b.bottom)) < h) { drag = 2; local(p, x, y); lx = loc[0]; ly = loc[1]; return true; }
                local(p, x, y);
                if (b.contains(loc[0], loc[1])) { drag = movable(sel) ? 1 : 4; lx = loc[0]; ly = loc[1]; return true; }
            }
            Object o = itemAt(x, y, false);
            if (o == null) { if (sel != null) { sel = null; invalidate(); } return false; }
            boolean again = o == sel;
            sel = o; drag = movable(o) ? 1 : 4; lx = loc[0]; ly = loc[1]; invalidate();
            if (!again) drag = -drag; // a first tap only chooses; editing needs a second tap
            return true;
        }
        if (drag == 0) return false;
        if (act == MotionEvent.ACTION_MOVE && Math.abs(drag) <= 2 && sel != null) {
            if (!dragged && Math.hypot(x - dx0, y - dy0) < slop) return true;
            if (!dragged) { dragged = true; orig = sel; Object copy = item(json(sel)); if (copy == null) return true; int i = items.indexOf(sel); if (i < 0) return true; items.set(i, copy); sel = copy; }
            int p = page(sel); local(p, x, y);
            if (Math.abs(drag) == 1) { moveBy(sel, loc[0] - lx, loc[1] - ly); lx = loc[0]; ly = loc[1]; }
            else {
                RectF b = bounds(sel);
                float f = Math.max((loc[0] - b.left) / Math.max(1, b.width()), (loc[1] - b.top) / Math.max(1, b.height()));
                if (f > 0 && b.width() * f >= 6 && b.height() * f >= 6) scaleBy(sel, b.left, b.top, f);
            }
            invalidate();
            return true;
        }
        if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) {
            if (dragged && orig != null) { undo.push(new Object[]{"swap", orig, sel}); redo.clear(); }
            else if (act == MotionEvent.ACTION_UP && drag > 0 && drag != 3 && sel != null) { performClick(); editItem(sel); }
            drag = 0; dragged = false; orig = null; invalidate();
        }
        return true;
    }
    static void moveBy(Object o, float dx, float dy) {
        if (o instanceof Ink) ((Ink) o).map(0, 0, 1, dx, dy);
        else if (o instanceof Box) { ((Box) o).x += dx; ((Box) o).y += dy; }
        else if (o instanceof Note) { ((Note) o).x += dx; ((Note) o).y += dy; }
        else if (o instanceof Img) { ((Img) o).x += dx; ((Img) o).y += dy; }
    }
    static void scaleBy(Object o, float ox, float oy, float f) {
        if (o instanceof Ink) ((Ink) o).map(ox, oy, f, 0, 0);
        else if (o instanceof Box) ((Box) o).s = Math.max(4, Math.min(400, ((Box) o).s * f));
        else if (o instanceof Img) { ((Img) o).w *= f; ((Img) o).h *= f; }
    }
    @Override public boolean performClick() { return super.performClick(); } // accessibility: taps are reported as clicks
    @Override public boolean onGenericMotionEvent(MotionEvent e) {
        if (e.getAction() != MotionEvent.ACTION_SCROLL) return super.onGenericMotionEvent(e);
        float v = e.getAxisValue(MotionEvent.AXIS_VSCROLL);
        if ((e.getMetaState() & KeyEvent.META_CTRL_ON) != 0) zoomTo(zoom * (v > 0 ? 1.1f : .9f), e.getX(), e.getY());
        else scrollBy2(e.getAxisValue(MotionEvent.AXIS_HSCROLL) * 64 * dp, -v * 64 * dp);
        return true;
    }
    void tap(float x, float y) {
        if (selPage >= 0) { // a tap dismisses the selection; with the Edit tool it also edits the word tapped
            if (selMode != null) selMode.finish(); else clearSel();
            if (tool != EDIT) return;
        }
        if (tool == SELECT) return; // handled in selTouch
        Object it = itemAt(x, y, true);
        if (it != null && tool != EDIT) { editItem(it); return; }
        int p = pageAt(x, y);
        float lx = loc[0], ly = loc[1];
        if (p >= 0 && tool == EDIT && pdf != null) { editAt(p, lx, ly); return; }
        if (p >= 0 && (tool == NOTE || tool == TEXT)) {
            Ui.prompt(getContext(), tool == NOTE ? "Sticky note" : "Text box", "", null, v -> {
                if (v == null || v.trim().isEmpty()) return;
                add(tool == TEXT ? new Box(p, lx, ly, pen, 14, v, false) : new Note(p, lx, ly, v));
            });
            return;
        }
        if (p < 0 || pdf == null) { if (host != null) host.toggleFocus(); return; }
        bg(() -> probe(p, lx, ly));
    }
    /** Opens a note, text box, stamp or cover text for editing; an empty text deletes it. */
    void editItem(Object it) {
        String title = it instanceof Note ? "Note · page " + (((Note) it).p + 1) : it instanceof Cover ? "Replacement text" : it instanceof Box ? (((Box) it).st ? "Stamp" : "Text box") : null;
        if (title == null) return;
        String text = it instanceof Note ? ((Note) it).t : it instanceof Cover ? ((Cover) it).t : ((Box) it).t;
        Ui.prompt(getContext(), title, text, "Delete", v -> {
            if (v == null || v.trim().isEmpty() && !(it instanceof Cover)) { remove(it); return; }
            Object after = item(json(it));
            if (after instanceof Note) ((Note) after).t = v; else if (after instanceof Cover) ((Cover) after).t = v; else if (after instanceof Box) ((Box) after).t = v;
            if (after != null) { swap(it, after); if (sel == it) sel = after; }
        });
    }
    /** Worker: tap on a form field, internal link or web link; otherwise toggle focus mode. */
    void probe(int p, float x, float y) {
        try (PdfRenderer.Page pg = pdf.openPage(p)) {
            for (FormWidgetInfo w : pg.getFormWidgetInfos())
                if (!w.isReadOnly() && w.getWidgetRect().contains((int) x, (int) y)) { ui.post(() -> form(p, w, x, y)); return; }
            for (PdfPageGotoLinkContent l : pg.getGotoLinks())
                for (RectF b : l.getBounds()) if (b.contains(x, y)) { int to = l.getDestination().getPageNumber(); ui.post(() -> jump(to)); return; }
            for (PdfPageLinkContent l : pg.getLinkContents())
                for (RectF b : l.getBounds()) if (b.contains(x, y)) { String u = String.valueOf(l.getUri()); ui.post(() -> link(u)); return; }
        } catch (Exception ignored) { }
        ui.post(() -> { if (host != null) host.toggleFocus(); });
    }
    void link(String u) {
        if (Ui.gone(getContext())) return;
        AlertDialog.Builder b = new AlertDialog.Builder(getContext()).setTitle("Link").setMessage(u)
                .setNeutralButton("Copy", (d, w) -> copy(u)).setNegativeButton(android.R.string.cancel, null);
        if (u.matches("(?i)(https?|mailto):.*")) // other schemes (file, intent, tel...) can only be copied
            b.setPositiveButton("Open", (d, w) -> { try { getContext().startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(u))); } catch (Exception e) { Ui.toast(getContext(), "No app can open this link"); } });
        b.show();
    }
    void copy(String s) { getContext().getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("Lean Reader", s)); }
    void form(int p, FormWidgetInfo w, float x, float y) {
        if (Ui.gone(getContext())) return;
        int t = w.getWidgetType(), idx = w.getWidgetIndex();
        if (t == FormWidgetInfo.WIDGET_TYPE_TEXTFIELD)
            Ui.prompt(getContext(), "Fill in field", w.getTextValue(), null, v -> { if (v != null) formEdit(new FormEditRecord.Builder(FormEditRecord.EDIT_TYPE_SET_TEXT, p, idx).setText(v).build(), p); });
        else if (t == FormWidgetInfo.WIDGET_TYPE_COMBOBOX || t == FormWidgetInfo.WIDGET_TYPE_LISTBOX) {
            List<ListItem> li = w.getListItems(); String[] labels = new String[li.size()];
            for (int k = 0; k < labels.length; k++) labels[k] = li.get(k).getLabel();
            if (w.isMultiSelect()) { // a list where more than one may be chosen
                boolean[] on = new boolean[labels.length]; for (int k = 0; k < on.length; k++) on[k] = li.get(k).isSelected();
                new AlertDialog.Builder(getContext()).setMultiChoiceItems(labels, on, (d, k, c) -> on[k] = c).setNegativeButton(android.R.string.cancel, null).setPositiveButton(android.R.string.ok, (d, x0) -> {
                    int m = 0; for (boolean c : on) if (c) m++;
                    int[] pick = new int[m]; m = 0; for (int k = 0; k < on.length; k++) if (on[k]) pick[m++] = k;
                    formEdit(new FormEditRecord.Builder(FormEditRecord.EDIT_TYPE_SET_INDICES, p, idx).setSelectedIndices(pick).build(), p);
                }).show();
            } else new AlertDialog.Builder(getContext()).setItems(labels, (d, k) -> formEdit(new FormEditRecord.Builder(FormEditRecord.EDIT_TYPE_SET_INDICES, p, idx).setSelectedIndices(new int[]{k}).build(), p)).show();
        } else formEdit(new FormEditRecord.Builder(FormEditRecord.EDIT_TYPE_CLICK, p, idx).setClickPoint(new Point((int) x, (int) y)).build(), p);
    }
    void formEdit(FormEditRecord rec, int p) {
        edits.add(rec); formsDirty = true; // at once: the screen may be left before it is applied
        bg(() -> {
            String err = null;
            try (PdfRenderer.Page pg = pdf.openPage(p)) { pg.applyEdit(rec); formsEdited = true; } catch (Exception e) { err = Ui.why(e); }
            String m = err;
            ui.post(() -> { if (m == null) edited(p); else { edits.remove(rec); refused(); Ui.toast(getContext(), "This field could not be changed: " + m); } });
        });
    }
    /** A change to the PDF itself that was not made: without others, there is nothing to save. */
    void refused() { if (edits.isEmpty() && objEdits.isEmpty()) formsDirty = false; }

    // ---------- editing the PDF's own text ----------
    /** EDIT tool: the word under the finger opens the edit dialog. */
    void editAt(int p, float u, float v) {
        bg(() -> {
            float[] q = {}; String t = "";
            try (PdfRenderer.Page pg = pdf.openPage(p)) {
                Point at = new Point((int) u, (int) v);
                PageSelection s = pg.selectContent(new SelectionBoundary(at), new SelectionBoundary(at));
                if (s != null) { Object[] g = gather(s); q = (float[]) g[0]; t = (String) g[1]; }
            } catch (Exception ignored) { }
            float[] fq = q; String ft = t;
            ui.post(() -> { if (fq.length < 4 || ft.trim().isEmpty()) Ui.toast(getContext(), "No text here. A scanned page has none: use Recognize text (OCR) or a text box."); else editText(p, fq, ft); });
        });
    }
    /** {rects, text} of a selection. */
    static Object[] gather(PageSelection s) {
        ArrayList<Float> rs = new ArrayList<>(); StringBuilder t = new StringBuilder();
        for (PdfPageTextContent c : s.getSelectedTextContents()) {
            t.append(c.getText());
            for (RectF q : c.getBounds()) { rs.add(q.left); rs.add(q.top); rs.add(q.right); rs.add(q.bottom); }
        }
        float[] f = new float[rs.size()]; for (int k = 0; k < f.length; k++) f[k] = rs.get(k);
        return new Object[]{f, t.toString()};
    }
    /**
     * Edit dialog for selected text. Replace: changes the text in the PDF itself where Android supports it (Android 16
     * QPR2+), otherwise covers it with a white box and writes the new text on top. Cover & replace: always the latter.
     */
    void editText(int p, float[] q, String t) {
        if (Ui.gone(getContext()) || q.length < 4) return;
        String old = t.trim();
        EditText e = new EditText(getContext());
        e.setTextClassifier(TextClassifier.NO_OP); e.setText(old); e.setSelectAllOnFocus(true);
        FrameLayout f = new FrameLayout(getContext()); int pd = Math.round(22 * dp); f.setPadding(pd, Math.round(8 * dp), pd, 0); f.addView(e);
        AlertDialog.Builder b = new AlertDialog.Builder(getContext()).setTitle("Edit text").setView(f)
                .setMessage(OBJ ? "Replace changes the text in the PDF itself. If letters go missing (the file may lack them), undo and use Cover & replace."
                        : "The new text is written over a white box that hides the old text. The old text stays in the file underneath.")
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton("Replace", (d, w) -> {
                    String v = e.getText().toString();
                    if (OBJ && v.indexOf('\n') < 0) { formsDirty = true; bg(() -> objEdit(p, q, old, v)); }
                    else { Log.i(TAG, "edit: covered and replaced on page " + (p + 1) + " (" + (OBJ ? "more than one line" : "this Android has no text-object editing") + ")"); coverText(p, q, v); }
                });
        if (OBJ) b.setNeutralButton("Cover & replace", (d, w) -> coverText(p, q, e.getText().toString()));
        b.show(); e.requestFocus();
    }
    /** Text boxes are tight around the glyphs (about cap height), so the font is 1.3x a box's height to match the old text. */
    void coverText(int p, float[] q, String v) { add(new Cover(p, Color.BLACK, q.clone(), Math.max(4, (q[3] - q[1]) * 1.3f), v)); }
    static String norm(String s) { return s.replaceAll("\\s+", " ").trim(); }
    /** Worker: replace old with now inside the one text object holding it; when that is not clear-cut, cover and replace instead. */
    @SuppressLint("NewApi")
    void objEdit(int p, float[] q, String old, String now) {
        String why = null, before = null, after = null; int id = -1;
        try (PdfRenderer.Page pg = pdf.openPage(p)) {
            int found = 0; PdfPageTextObject target = null;
            for (Pair<Integer, PdfPageObject> e : pg.getPageObjects()) {
                if (e.second.getPdfObjectType() != PdfPageObjectType.TEXT || old.isEmpty()) continue;
                String s = ((PdfPageTextObject) e.second).getText();
                if (s == null) continue;
                int at = s.indexOf(old);
                boolean whole = at < 0 && norm(s).equals(norm(old));
                if (at < 0 && !whole) continue;
                found += at >= 0 && s.indexOf(old, at + 1) >= 0 ? 2 : 1;
                id = e.first; target = (PdfPageTextObject) e.second; before = s; after = whole ? now : s.substring(0, at) + now + s.substring(at + old.length());
            }
            if (found != 1) why = found == 0 ? "the text is stored in separate pieces" : "the same text appears more than once on this page";
            else { target.setText(after); if (!pg.updatePageObject(id, target)) why = "Android's PDF engine refused the change"; else formsEdited = true; }
        } catch (Exception e) { why = "Android's PDF engine refused the change"; }
        String w = why, b0 = before, a0 = after; int id0 = id;
        ui.post(() -> {
            Log.i(TAG, w == null ? "edit: changed the PDF's own text on page " + (p + 1) : "edit: covered and replaced on page " + (p + 1) + " (" + w + ")");
            if (w != null) { refused(); Ui.toast(getContext(), "Covered and replaced instead: " + w); coverText(p, q, now); return; }
            objEdits.add(new Object[]{p, id0, a0});
            undo.push(new Object[]{"obj", new int[]{p, id0}, b0, a0}); redo.clear();
            edited(p);
        });
    }
    /** Undo/redo of a text edit: worker sets the object's text, then the page is redrawn. */
    void setObjText(int p, int id, String text) {
        bg(() -> {
            boolean ok = objText(pdf, p, id, text); if (ok) formsEdited = true;
            ui.post(() -> { if (ok) { objEdits.add(new Object[]{p, id, text}); edited(p); } else Ui.toast(getContext(), "Could not change the text back"); });
        });
    }
    @SuppressLint("NewApi")
    static boolean objText(PdfRenderer rr, int p, int id, String text) {
        if (!OBJ || rr == null) return false;
        try (PdfRenderer.Page pg = rr.openPage(p)) {
            for (Pair<Integer, PdfPageObject> e : pg.getPageObjects())
                if (e.first == id && e.second instanceof PdfPageTextObject) { ((PdfPageTextObject) e.second).setText(text); return pg.updatePageObject(id, e.second); }
        } catch (Exception ignored) { }
        return false;
    }
    void edited(int p) { formsDirty = true; cache.remove(p); patches = new ArrayList<>(); moved(); if (host != null) host.state(); }

    // ---------- text selection (long-press, drag to extend) ----------
    void startSel(float x, float y) {
        int p = pageAt(x, y);
        if (p < 0 || pdf == null) return;
        if (selMode != null) selMode.finish(); // one selection at a time (this also clears the old highlight)
        selPage = p; selA = new Point((int) loc[0], (int) loc[1]); selB = selA; selecting = true;
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
        querySel();
    }
    void querySel() {
        if (selBusy) return;
        selBusy = true;
        int p = selPage; Point a = selA, b = selB;
        bg(() -> {
            Object[] g = {new float[0], ""};
            try (PdfRenderer.Page pg = pdf.openPage(p)) {
                PageSelection s = pg.selectContent(new SelectionBoundary(a), new SelectionBoundary(b));
                if (s != null) g = gather(s);
            } catch (Exception ignored) { }
            float[] f = (float[]) g[0]; String txt = (String) g[1];
            ui.post(() -> {
                selBusy = false;
                if (selPage < 0) return;                                            // cleared meanwhile
                if (selPage != p || selA != a || selB != b) { querySel(); return; } // stale answer: ask again
                selRects = f; selText = txt; invalidate();
                if (!selecting && selMode == null) endSel();                        // finger already lifted: show the menu now
            });
        });
    }
    void clearSel() { selPage = -1; selRects = new float[0]; selText = ""; selecting = false; invalidate(); }
    void endSel() {
        selecting = false;
        if (selBusy) return; // the pending answer calls endSel again
        if (Ui.gone(getContext()) || !isAttachedToWindow()) { clearSel(); return; } // the answer came after the screen was left
        if (selRects.length == 0) { clearSel(); return; }
        int p = selPage; float[] q = selRects; String t = selText;
        PackageManager pm = getContext().getPackageManager();
        List<ResolveInfo> apps = pm.queryIntentActivities(new Intent(Intent.ACTION_PROCESS_TEXT).setType("text/plain"), 0);
        selMode = startActionMode(new ActionMode.Callback2() {
            @Override public boolean onCreateActionMode(ActionMode m, Menu u) {
                u.add(0, 1, 0, "Copy"); u.add(0, 2, 1, "Highlight"); u.add(0, 5, 2, "Edit text"); u.add(0, 3, 3, "Note");
                u.add(0, 6, 4, "Underline"); u.add(0, 7, 5, "Strike out"); u.add(0, 9, 6, "Squiggly"); u.add(0, 4, 7, "Read aloud"); u.add(0, 8, 8, "Share");
                for (int i = 0; i < apps.size() && i < 20; i++) u.add(0, 100 + i, 20 + i, apps.get(i).loadLabel(pm)); // e.g. an offline dictionary or translator
                return true;
            }
            @Override public boolean onPrepareActionMode(ActionMode m, Menu u) { return false; }
            @Override public boolean onActionItemClicked(ActionMode m, MenuItem it) {
                int id = it.getItemId();
                if (id == 1) copy(t);
                else if (id == 2 || id == 6 || id == 7 || id == 9) add(new Hl(p, id == 2 ? hl : pen, q, t, id == 2 ? 0 : id == 6 ? 1 : id == 7 ? 2 : 3));
                else if (id == 3) Ui.prompt(getContext(), "Note", "", null, v -> { add(new Hl(p, hl, q, t, 0)); if (v != null && !v.trim().isEmpty()) add(new Note(p, q[2], q[1], v)); });
                else if (id == 4 && host != null) host.speak(t);
                else if (id == 5) editText(p, q, t);
                else if (id == 8) getContext().startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, t), "Share text"));
                else if (id >= 100 && id - 100 < apps.size()) {
                    ResolveInfo ri = apps.get(id - 100);
                    try { getContext().startActivity(new Intent(Intent.ACTION_PROCESS_TEXT).setType("text/plain").setClassName(ri.activityInfo.packageName, ri.activityInfo.name)
                            .putExtra(Intent.EXTRA_PROCESS_TEXT, t).putExtra(Intent.EXTRA_PROCESS_TEXT_READONLY, true)); } catch (Exception e) { Ui.toast(getContext(), "That app could not open the text"); }
                }
                m.finish(); return true;
            }
            @Override public void onDestroyActionMode(ActionMode m) { selMode = null; clearSel(); }
            @Override public void onGetContentRect(ActionMode m, View v, Rect out) {
                float l = Float.MAX_VALUE, top = Float.MAX_VALUE, rt = -Float.MAX_VALUE, bt = -Float.MAX_VALUE;
                for (int j = 0; j + 3 < q.length; j += 4) { l = Math.min(l, q[j]); top = Math.min(top, q[j + 1]); rt = Math.max(rt, q[j + 2]); bt = Math.max(bt, q[j + 3]); }
                out.set((int) sxOf(p, l), (int) syOf(p, top), (int) sxOf(p, rt), (int) syOf(p, bt));
            }
        }, ActionMode.TYPE_FLOATING);
    }

    // ---------- search / text / OCR / contents ----------
    /** Search in ~50 ms slices between page renders; matches appear as they are found, the first is shown at once. */
    void find(String q, IntConsumer done) {
        int g = ++sgen, count = n;
        hits = new ArrayList<>(); hitText = new ArrayList<>(); hit = -1; searching = count > 0; searched = 0; toSearch = count;
        invalidate();
        if (count == 0 || !bg(() -> findStep(q, g, 0, count, done))) { searching = false; done.accept(0); }
    }
    void findStep(String q, int g, int from, int count, IntConsumer done) {
        if (g != sgen || closed) return;
        long end = SystemClock.uptimeMillis() + 50; int i = from;
        ArrayList<float[]> res = new ArrayList<>(); ArrayList<String> txt = new ArrayList<>();
        for (; i < count && SystemClock.uptimeMillis() < end; i++) try (PdfRenderer.Page p = pdf.openPage(i)) {
            note(i, p);
            List<PageMatchBounds> ms = p.searchText(q);
            if (ms.isEmpty()) continue;
            StringBuilder all = new StringBuilder(); for (PdfPageTextContent t : p.getTextContents()) all.append(t.getText());
            for (PageMatchBounds m : ms) {
                List<RectF> b = m.getBounds(); float[] f = new float[1 + 4 * b.size()]; f[0] = i; int k = 1;
                for (RectF x : b) { f[k++] = x.left; f[k++] = x.top; f[k++] = x.right; f[k++] = x.bottom; }
                res.add(f);
                int s = Math.max(0, Math.min(all.length(), m.getTextStartIndex()));
                txt.add("p." + (i + 1) + "   …" + all.substring(Math.max(0, s - 40), Math.min(all.length(), s + q.length() + 60)).replace('\n', ' ') + "…");
            }
        } catch (Exception ignored) { }
        int at = i;
        ui.post(() -> {
            if (g != sgen) return;
            boolean first = hits.isEmpty() && !res.isEmpty();
            hits.addAll(res); hitText.addAll(txt); searched = at;
            if (first) { float now = pos(); back.push(now); nextHit(1); if (host != null) host.state(); }
            if (at >= count) { searching = false; done.accept(hits.size()); if (host != null) host.state(); }
            invalidate();
        });
        if (at < count) bg(() -> findStep(q, g, at, count, done));
    }
    void stopSearch() { sgen++; if (searching) { searching = false; invalidate(); if (host != null) host.state(); } }
    void showHit(int i) { hit = i - 1; nextHit(1); }
    void nextHit(int d) {
        if (hits.isEmpty() || n == 0) { invalidate(); return; }
        hit = (hit + d + hits.size()) % hits.size();
        float[] m = hits.get(hit); int p = (int) m[0]; float s = S();
        if (paged && zoom <= 1.05f) { go(p); return; }
        if (m.length > 4) { sy = (py[p] + (m[2] - cy(p)) * k[p]) * s - getHeight() / 3f; sx = (px[p] + (m[1] - cx(p)) * k[p]) * s - getWidth() / 3f; }
        clamp(); moved();
    }
    void pageText(int p, Consumer<String> done) {
        if (p < 0 || p >= n) { ui.post(() -> done.accept("")); return; }
        bg(() -> {
            StringBuilder b = new StringBuilder();
            try (PdfRenderer.Page pg = pdf.openPage(p)) { for (PdfPageTextContent t : pg.getTextContents()) b.append(t.getText()).append('\n'); } catch (Exception ignored) { }
            String s = b.toString().trim();
            ui.post(() -> done.accept(s));
        });
    }
    /** Worker: page bitmap for OCR, at most mp megapixels and 3x. */
    Bitmap ocrBitmap(int p, double mp) {
        try (PdfRenderer.Page pg = pdf.openPage(p)) {
            float w = pg.getWidth(), h = pg.getHeight(), z = (float) Math.min(3, Math.sqrt(mp * 1e6 / Math.max(1, w * h)));
            Bitmap b = Bitmap.createBitmap(Math.max(1, Math.round(w * z)), Math.max(1, Math.round(h * z)), Bitmap.Config.ARGB_8888);
            b.eraseColor(Color.WHITE); pg.render(b, null, null, PARAMS);
            return b;
        } catch (Exception | OutOfMemoryError e) { return null; }
    }
    void ocr(int p, Consumer<String> done) {
        if (p < 0 || p >= n) { ui.post(() -> done.accept(null)); return; }
        Context c = getContext().getApplicationContext();
        bg(() -> {
            Bitmap b = ocrBitmap(p, 12);
            String s = b == null ? null : Ocr.run(c, b);
            ui.post(() -> done.accept(s));
        });
    }
    /**
     * OCR of many pages on every core: one Tesseract per worker thread, pages rendered one at a time on the renderer
     * thread and only as fast as workers free up (bounded memory). progress(done, total); result has page headings.
     */
    AtomicBoolean ocrPages(int[] pages, int threads, BiConsumer<Integer, Integer> progress, Consumer<String> done) {
        AtomicBoolean stop = new AtomicBoolean();
        Context c = getContext().getApplicationContext();
        String[] out = new String[pages.length];
        new Thread(() -> {
            ExecutorService pool = Executors.newFixedThreadPool(threads);
            Semaphore free = new Semaphore(threads); AtomicInteger fin = new AtomicInteger();
            for (int k = 0; k < pages.length && !stop.get() && !closed; k++) {
                free.acquireUninterruptibly();
                int p = pages[k], idx = k;
                CompletableFuture<Bitmap> f = new CompletableFuture<>();
                if (!bg(() -> f.complete(closed ? null : ocrBitmap(p, 6)))) f.complete(null);
                Bitmap b; try { b = f.get(); } catch (Exception e) { b = null; }
                if (b == null) { out[idx] = ""; free.release(); continue; }
                Bitmap bb = b;
                pool.execute(() -> {
                    try { if (!stop.get()) { String s = Ocr.run(c, bb); out[idx] = s == null ? "" : s.trim(); } }
                    finally { bb.recycle(); free.release(); int d = fin.incrementAndGet(); ui.post(() -> { if (!closed) progress.accept(d, pages.length); }); }
                });
            }
            free.acquireUninterruptibly(threads); // every worker has finished
            pool.shutdown();
            StringBuilder s = new StringBuilder();
            for (int k = 0; k < pages.length; k++) if (out[k] != null && !out[k].isEmpty()) s.append("--- Page ").append(pages[k] + 1).append(" ---\n").append(out[k]).append("\n\n");
            String res = s.toString().trim();
            ui.post(() -> { if (!closed) done.accept(stop.get() ? null : res); }); // nothing is shown once the document is closed
        }, "ocr-feeder").start();
        return stop;
    }
    void contents(Consumer<ArrayList<Object[]>> done) {
        Context c = getContext();
        bg(() -> {
            ArrayList<Object[]> out = new ArrayList<>();
            try { out = new PdfLite(read(c, src)).outline(); } catch (Throwable ignored) { }
            ArrayList<Object[]> f = out;
            ui.post(() -> done.accept(f));
        });
    }
    /**
     * The file's bytes where they are: memory-mapped when it is a real file (no copy on the Java heap; past 2 GB in
     * 1 GB windows), else read whole.
     */
    static PdfLite.Buf read(Context c, Uri u) throws IOException {
        try (ParcelFileDescriptor p = c.getContentResolver().openFileDescriptor(u, "r")) {
            FileChannel ch = new FileInputStream(p.getFileDescriptor()).getChannel();
            if (ch.size() > 0) return PdfLite.Buf.map(ch);
        } catch (Exception ignored) { }
        try (InputStream in = c.getContentResolver().openInputStream(u)) { if (in == null) throw new IOException("unreadable"); return new PdfLite.Buf(ByteBuffer.wrap(in.readAllBytes())); }
    }
    static PdfLite.Buf read(File f) throws IOException {
        try (FileInputStream in = new FileInputStream(f)) { return PdfLite.Buf.map(in.getChannel()); }
    }

    // ---------- auto-scroll ----------
    /** dp per second while scrolling (0 stops); page by page it turns a page every 63 - 3 * (speed / 8) seconds. */
    void setAuto(float speed) {
        auto = speed; autoLast = 0; removeCallbacks(autoTask);
        if (speed > 0 && n > 0) postOnAnimation(autoTask);
        if (host != null) host.state();
    }
    void autoStep() {
        if (auto <= 0 || n == 0) return;
        long now = SystemClock.uptimeMillis();
        if (paged && zoom <= 1.05f) {
            if (autoLast == 0) autoLast = now;
            if (now - autoLast >= Math.max(3, 63 - 3 * auto / 8) * 1000) {
                autoLast = now;
                if (curPage() >= n - (spread ? 2 : 1)) { setAuto(0); return; }
                step(1);
            }
            postDelayed(autoTask, 250);
            return;
        }
        float dt = autoLast == 0 ? 0 : Math.min(.1f, (now - autoLast) / 1000f); autoLast = now;
        sy += auto * dp * dt; clamp(); moved();
        if (sy >= maxY() && dt > 0) { setAuto(0); return; }
        postOnAnimation(autoTask);
    }

    // ---------- placing signatures, pictures and stamps ----------
    /** Middle of the visible part of page p, in page points. */
    float[] middle(int p) {
        local(p, getWidth() / 2f, getHeight() / 2f);
        return new float[]{Math.max(cx(p), Math.min(cx(p) + vw(p), loc[0])), Math.max(cy(p), Math.min(cy(p) + vh(p), loc[1]))};
    }
    /** Adds an item and chooses it with the SELECT tool, ready to move and resize. */
    void placed(Object o) { add(o); tool = SELECT; sel = o; invalidate(); if (host != null) host.state(); }
    /** Saved signature strokes (x, y in units of the signature's width, NaN = pen up) placed 35 % of the page wide. */
    void placeSignature(float[] pts, int color) {
        if (n == 0 || pts.length < 2) return;
        int p = curPage(); float w = .35f * vw(p), h = 0; float[] m = middle(p);
        for (int j = 1; j < pts.length; j += 2) if (!Float.isNaN(pts[j])) h = Math.max(h, pts[j]);
        Ink k = new Ink(p, color, Math.max(.8f, w / 160), false);
        for (int j = 0; j + 1 < pts.length; j += 2) k.add(Float.isNaN(pts[j]) ? Float.NaN : m[0] - w / 2 + pts[j] * w, Float.isNaN(pts[j + 1]) ? Float.NaN : m[1] - h * w / 2 + pts[j + 1] * w);
        placed(k);
    }
    void placeImage(String file, int pw0, int ph0) {
        if (n == 0) return;
        int p = curPage(); float w = .4f * vw(p), h = w * ph0 / Math.max(1, pw0); float[] m = middle(p);
        placed(new Img(p, file, m[0] - w / 2, m[1] - h / 2, w, h));
    }
    void placeStamp(String text, int color) {
        if (n == 0) return;
        int p = curPage(); float[] m = middle(p);
        Box b = new Box(p, m[0], m[1], color, Math.max(10, vw(p) / 24), text, true);
        RectF q = boxRect(b, xp); b.x -= q.width() / 2; b.y -= q.height() / 2;
        placed(b);
    }

    // ---------- persistence / save / export ----------
    static JSONObject json(Object o) {
        if (o instanceof Ink) { Ink k = (Ink) o; return Ui.jo("k", "ink", "p", k.p, "c", k.c, "w", k.w, "m", k.m, "a", Core.pts(k.a, k.len)); }
        if (o instanceof Note) { Note t = (Note) o; return Ui.jo("k", "note", "p", t.p, "x", t.x, "y", t.y, "t", t.t); }
        if (o instanceof Box) { Box b = (Box) o; return Ui.jo("k", "box", "p", b.p, "x", b.x, "y", b.y, "c", b.c, "s", b.s, "t", b.t, "st", b.st); }
        if (o instanceof Hl) { Hl h = (Hl) o; return Ui.jo("k", "hl", "p", h.p, "c", h.c, "a", Core.pts(h.r, h.r.length), "t", h.t, "u", h.kind); }
        if (o instanceof Cover) { Cover v = (Cover) o; return Ui.jo("k", "cover", "p", v.p, "c", v.c, "a", Core.pts(v.r, v.r.length), "s", v.s, "t", v.t); }
        if (o instanceof Img) { Img m = (Img) o; return Ui.jo("k", "img", "p", m.p, "f", m.f, "x", m.x, "y", m.y, "w", m.w, "h", m.h); }
        return new JSONObject();
    }
    JSONObject save() {
        JSONArray a = new JSONArray(), bm = new JSONArray();
        for (Object o : items) a.put(json(o));
        for (int m : marks) bm.put(m);
        JSONObject o = Ui.jo("items", a, "bm", bm, "pos", pos(), "zoom", zoom, "turn", turn);
        if (trimmed()) try { o.put("crop", new JSONArray().put(cl).put(ct).put(cr).put(cb)); } catch (Exception ignored) { }
        return o;
    }
    void load(JSONObject o) {
        JSONArray l = o.optJSONArray("items");
        for (int i = 0; l != null && i < l.length(); i++) {
            JSONObject j = l.optJSONObject(i);
            Object it = j == null ? null : item(j);
            if (it != null) items.add(it);
        }
        JSONArray bm = o.optJSONArray("bm");
        for (int i = 0; bm != null && i < bm.length(); i++) marks.add(bm.optInt(i));
        want = (float) o.optDouble("pos", 0); zoom = Math.max(.5f, Math.min(8, (float) o.optDouble("zoom", 1)));
        turn = ((o.optInt("turn", 0) % 360) + 360) % 360 / 90 * 90;
        JSONArray c = o.optJSONArray("crop");
        if (c != null && c.length() == 4) {
            float[] f = {(float) c.optDouble(0, 0), (float) c.optDouble(1, 0), (float) c.optDouble(2, 1), (float) c.optDouble(3, 1)};
            if (f[0] >= 0 && f[1] >= 0 && f[2] <= 1 && f[3] <= 1 && f[2] - f[0] >= .29f && f[3] - f[1] >= .29f) { cl = f[0]; ct = f[1]; cr = f[2]; cb = f[3]; }
        }
    }
    static Object item(JSONObject j) {
        int p = j.optInt("p"), c = j.optInt("c");
        switch (j.optString("k")) {
            case "ink": {
                Ink q = new Ink(p, c, (float) j.optDouble("w", 2), j.optBoolean("m"));
                float[] f = Core.parse(j.optString("a"));
                for (int i = 0; i + 1 < f.length; i += 2) q.add(f[i], f[i + 1]);
                return q.len >= 2 ? q : null;
            }
            case "note": return new Note(p, (float) j.optDouble("x"), (float) j.optDouble("y"), j.optString("t"));
            case "box": return new Box(p, (float) j.optDouble("x"), (float) j.optDouble("y"), c, (float) j.optDouble("s", 14), j.optString("t"), j.optBoolean("st"));
            case "hl": return new Hl(p, c, Core.parse(j.optString("a")), j.optString("t"), Math.max(0, Math.min(3, j.optInt("u"))));
            case "cover": { float[] r = Core.parse(j.optString("a")); return r.length < 4 ? null : new Cover(p, c, r, (float) j.optDouble("s", 10), j.optString("t")); }
            case "img": return j.optString("f").isEmpty() ? null : new Img(p, j.optString("f"), (float) j.optDouble("x"), (float) j.optDouble("y"), (float) j.optDouble("w", 100), (float) j.optDouble("h", 100));
            default: return null;
        }
    }
    /**
     * Worker-built copy for saving, printing or page tools, as a temp file in the cache folder: the renderer's state
     * (form entries, text edits) plus every annotation. flat: drawings become page content; otherwise editable
     * annotations. plain: without password protection. Sets {@link #lossy}. The file is read in place, never copied whole.
     */
    void saveTo(boolean flat, boolean plain, BiConsumer<File, String> done) {
        ArrayList<Object> its = new ArrayList<>(items); int count = n; Context c = getContext();
        bg(() -> {
            boolean fe = formsEdited || plain; // (read here, after the entries given to the renderer before this)
            File out = null, base = null; String msg = null; boolean lz = false;
            try {
                PdfLite.Buf in;
                if (fe) {
                    base = File.createTempFile("base", ".pdf", c.getCacheDir());
                    try (ParcelFileDescriptor o = ParcelFileDescriptor.open(base, ParcelFileDescriptor.MODE_READ_WRITE | ParcelFileDescriptor.MODE_TRUNCATE)) { pdf.write(o, plain); }
                    in = read(base);
                } else in = read(c, src);
                out = File.createTempFile("save", ".pdf", c.getCacheDir());
                try (OutputStream os = new BufferedOutputStream(new FileOutputStream(out), 1 << 16)) {
                    PdfLite L = its.isEmpty() ? null : new PdfLite(in);
                    if (L != null && (L.encrypted() || L.pages.size() != count)) { lz = true; msg = "Saved, but annotations could not be added to this PDF. Use Export flattened PDF instead."; L = null; }
                    if (L == null) in.writeTo(os);
                    else {
                        L.flat = flat;
                        for (Object o : its) {
                            String m = addTo(c, L, o, count);
                            if (m != null) { lz = true; msg = m; }
                        }
                        L.write(os);
                    }
                }
            } catch (Throwable e) { if (out != null) out.delete(); out = null; msg = "Save failed: " + Ui.why(e); }
            if (base != null) base.delete(); // still readable through the mapping until it is dropped
            File res = out; String m = msg; boolean l = lz;
            end.post(() -> { lossy = l; done.accept(res, m); });
        });
    }
    /** Adds one item to a PdfLite update; returns a note when it could not be kept exactly. */
    static String addTo(Context c, PdfLite L, Object o, int count) throws IOException {
        if (page(o) < 0 || page(o) >= count) return null; // an item for a page the file doesn't have
        if (o instanceof Ink) { Ink k = (Ink) o; L.ink(k.p, k.c, k.m, k.w, k.a, k.len); }
        else if (o instanceof Hl) { Hl h = (Hl) o; if (h.kind == 0) L.highlight(h.p, h.c, h.r, h.t); else L.markup(h.p, h.kind, h.c, h.r, h.t); }
        else if (o instanceof Note) { Note t = (Note) o; L.note(t.p, t.x, t.y, t.t); }
        else if (o instanceof Box || o instanceof Cover) {
            String t;
            if (o instanceof Box) { Box b = (Box) o; t = b.t; L.box(b.p, b.x, b.y, b.s, b.c, b.t, b.st, 0, null); }
            else { Cover v = (Cover) o; t = v.t; L.box(v.p, v.r[0], v.r[3] - .9f * v.s, v.s, v.c, v.t, false, Color.WHITE, v.r); } // box() puts the baseline 0.9 size below its top
            if (!WIN.newEncoder().canEncode(t)) return "Saved. Text with non-Latin characters shows as “?” in this copy; Export flattened PDF keeps it.";
        } else if (o instanceof Img) {
            Img m = (Img) o; File f = new File(imgDir(c), m.f);
            if (m.f.endsWith(".jpg")) {
                BitmapFactory.Options op = new BitmapFactory.Options(); op.inJustDecodeBounds = true; BitmapFactory.decodeFile(f.getPath(), op);
                if (op.outWidth <= 0) return "Saved, but a picture file was missing.";
                L.image(m.p, m.x, m.y, m.w, m.h, Files.readAllBytes(f.toPath()), true, op.outWidth, op.outHeight, null);
            } else {
                Bitmap b = BitmapFactory.decodeFile(f.getPath());
                if (b == null) return "Saved, but a picture file was missing.";
                int w = b.getWidth(), h = b.getHeight(); int[] px = new int[w * h]; b.getPixels(px, 0, w, 0, 0, w, h); b.recycle();
                byte[] rgb = new byte[w * h * 3], al = new byte[w * h]; boolean opaque = true;
                for (int i = 0; i < px.length; i++) { int v = px[i]; rgb[3 * i] = (byte) (v >> 16); rgb[3 * i + 1] = (byte) (v >> 8); rgb[3 * i + 2] = (byte) v; al[i] = (byte) (v >>> 24); opaque &= (v >>> 24) == 255; }
                L.image(m.p, m.x, m.y, m.w, m.h, rgb, false, w, h, opaque ? null : al);
            }
        }
        return null;
    }
    /** Worker: page i's real size in points; pages not measured yet only have an estimate in rw/rh. */
    float[] real(int i) {
        try (PdfRenderer.Page p = pdf.openPage(i)) { note(i, p); return new float[]{p.getWidth(), p.getHeight()}; }
        catch (Exception e) { return new float[]{rw[i], rh[i]}; }
    }
    /** Draws page i, z = its real size in points, rendered at k pixels per point, with every annotation on top; for flattened export and page images. */
    void drawPage(Canvas c, int i, float[] z, float k, List<Object> its) throws IOException {
        Bitmap b = render(i, Math.round(z[0] * k), Math.round(z[1] * k), null);
        for (int t = 0; t < 3 && b == null; t++) { k /= 2; b = render(i, Math.round(z[0] * k), Math.round(z[1] * k), null); } // short of memory: less sharp, but there
        if (b == null) { // a page that can't be read stays blank, as it is shown; one that can is never left out unsaid
            boolean there; try (PdfRenderer.Page p = pdf.openPage(i)) { there = p.getIndex() == i; } catch (Exception e) { there = false; }
            if (there) throw new IOException("page " + (i + 1) + " could not be drawn");
        }
        if (b != null) { c.save(); c.scale(z[0] / b.getWidth(), z[1] / b.getHeight()); c.drawBitmap(b, 0, 0, null); c.restore(); b.recycle(); }
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG), f = new Paint(Paint.ANTI_ALIAS_FLAG), t = new Paint(Paint.ANTI_ALIAS_FLAG), v = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setStyle(Paint.Style.STROKE); p.setStrokeCap(Paint.Cap.ROUND); p.setStrokeJoin(Paint.Join.ROUND);
        for (Object o : its) {
            if (page(o) != i) continue;
            if (o instanceof Note) {
                Note n = (Note) o; String[] ls = n.t.split("\n"); float w = 0; f.setTextSize(9);
                for (String l : ls) w = Math.max(w, f.measureText(l));
                f.setColor(0xF2FFF59D); c.drawRect(n.x, n.y, n.x + w + 6, n.y + ls.length * 11 + 5, f);
                f.setColor(Color.BLACK);
                for (int j = 0; j < ls.length; j++) c.drawText(ls[j], n.x + 3, n.y + 11 + j * 11, f);
            } else if (o instanceof Img) {
                Img m = (Img) o; Bitmap bm = pic(m.f, true);
                if (bm != null) c.drawBitmap(bm, null, new RectF(m.x, m.y, m.x + m.w, m.y + m.h), new Paint(Paint.FILTER_BITMAP_FLAG));
            } else drawItem(c, o, p, f, t, v);
        }
    }
    /** Writes a flattened copy: each page rasterised at ~144 dpi with all annotations drawn as vectors on top. */
    void export(OutputStream os, Consumer<String> done) {
        ArrayList<Object> its = new ArrayList<>(items);
        bg(() -> {
            String err = null; PdfDocument d = new PdfDocument();
            try {
                for (int i = 0; i < n; i++) {
                    float[] z = real(i);
                    PdfDocument.Page pg = d.startPage(new PdfDocument.PageInfo.Builder(Math.max(1, Math.round(z[0])), Math.max(1, Math.round(z[1])), i + 1).create());
                    drawPage(pg.getCanvas(), i, z, (float) Math.min(2, Math.sqrt(1.6e7 / Math.max(1, z[0] * z[1]))), its);
                    d.finishPage(pg);
                }
                d.writeTo(os);
                if (os instanceof Ui.Out) ((Ui.Out) os).done();
            } catch (Exception | OutOfMemoryError e) { err = Ui.why(e); }
            finally { d.close(); try { os.close(); } catch (Exception e) { if (err == null) err = Ui.why(e); } }
            String m = err;
            end.post(() -> done.accept(m));
        });
    }
    /** Page p as a PNG picture at up to 2x (16 megapixels), annotations included. */
    @SuppressLint("ThreadConstraint") // lint takes every View method for UI-thread code; drawPage is made for the renderer thread, where this runs
    void savePng(int p, OutputStream os, Consumer<String> done) {
        ArrayList<Object> its = new ArrayList<>(items);
        bg(() -> {
            String err = null;
            try {
                float[] z = real(p);
                float k = (float) Math.min(2, Math.sqrt(1.6e7 / Math.max(1, z[0] * z[1])));
                Bitmap b = Bitmap.createBitmap(Math.max(1, Math.round(z[0] * k)), Math.max(1, Math.round(z[1] * k)), Bitmap.Config.ARGB_8888);
                b.eraseColor(Color.WHITE);
                Canvas c = new Canvas(b); c.scale(k, k);
                drawPage(c, p, z, k, its);
                if (!b.compress(Bitmap.CompressFormat.PNG, 100, os)) err = "could not encode the picture";
                b.recycle();
                if (err == null && os instanceof Ui.Out) ((Ui.Out) os).done();
            } catch (Exception | OutOfMemoryError e) { err = Ui.why(e); }
            finally { try { os.close(); } catch (Exception e) { if (err == null) err = Ui.why(e); } }
            String m = err;
            end.post(() -> done.accept(m));
        });
    }
}
