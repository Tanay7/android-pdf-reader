package io.github.tanay7.reader;

import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorMatrixColorFilter;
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
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.view.ActionMode;
import android.view.GestureDetector;
import android.view.HapticFeedbackConstants;
import android.view.KeyEvent;
import android.view.Menu;
import android.view.MenuItem;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.widget.OverScroller;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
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
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

/**
 * PDF view: vertical scroll or page-by-page, optional two-page spreads, lazy page bitmaps with sharp zoom patches,
 * annotations (pen, highlighter, shapes, text boxes, sticky notes, text-selection highlights), links, forms, search.
 */
public final class PdfView extends View {
    interface Host { void toggleFocus(); void speak(String s); }
    static final int PAN = 0, PEN = 1, MARK = 2, ERASE = 3, NOTE = 4, TEXT = 5, LINE = 6, ARROW = 7, RECT = 8, OVAL = 9;
    static final float G = 12; // gap between pages, in PDF points

    static final class Ink {
        final int p, c; final float w; final boolean m; float[] a = new float[32]; int len; boolean up = true; final Path path = new Path();
        Ink(int p, int c, float w, boolean m) { this.p = p; this.c = c; this.w = w; this.m = m; }
        void add(float x, float y) { // NaN = pen up
            if (len + 2 > a.length) a = Arrays.copyOf(a, a.length * 2);
            a[len++] = x; a[len++] = y;
            if (Float.isNaN(x)) { up = true; return; }
            if (up) { path.moveTo(x, y); path.lineTo(x + .01f, y); up = false; } else path.lineTo(x, y);
        }
        void reset() { len = 0; up = true; path.reset(); }
    }
    static final class Note { final int p; final float x, y; String t; Note(int p, float x, float y, String t) { this.p = p; this.x = x; this.y = y; this.t = t; } }
    static final class Box { final int p, c; final float x, y, s; String t; Box(int p, float x, float y, int c, float s, String t) { this.p = p; this.x = x; this.y = y; this.c = c; this.s = s; this.t = t; } }
    static final class Hl { final int p, c; final float[] r; final String t; Hl(int p, int c, float[] r, String t) { this.p = p; this.c = c; this.r = r; this.t = t; } }
    static final class Patch { int p; float s, x, y; Bitmap b; }

    final ExecutorService io = Executors.newSingleThreadExecutor(); // PdfRenderer is single-threaded
    final Handler ui = new Handler(Looper.getMainLooper());
    final ArrayList<Object> items = new ArrayList<>();
    final ArrayDeque<Object[]> undo = new ArrayDeque<>(), redo = new ArrayDeque<>();
    final TreeSet<Integer> marks = new TreeSet<>(); // bookmarked pages
    final LinkedHashMap<Integer, Bitmap> cache = new LinkedHashMap<>(16, .75f, true);
    final HashSet<Integer> pending = new HashSet<>();
    final ConcurrentHashMap<Integer, ArrayList<RectF>> forms = new ConcurrentHashMap<>();
    final Paint bp = new Paint(Paint.FILTER_BITMAP_FLAG), fill = new Paint(Paint.ANTI_ALIAS_FLAG), sp = new Paint(Paint.ANTI_ALIAS_FLAG),
            tp = new Paint(Paint.ANTI_ALIAS_FLAG), xp = new Paint(Paint.ANTI_ALIAS_FLAG);
    final RectF r = new RectF();
    final float[] loc = new float[2];
    final OverScroller fling;
    final float dp;
    final Runnable patchTask = this::patch;
    GestureDetector gd; ScaleGestureDetector sd; Host host;
    PdfRenderer pdf; ParcelFileDescriptor fd; Uri src;
    int n, tool, pen = 0xFFE53935, hl = 0xFFFFD600, hit = -1, gutter = 0xFF777777, paper = Color.WHITE, shape, selPage = -1, downPage;
    /** pw/ph: page size as laid out (each page scaled to the widest page's width); rw/rh: real size in points; k = pw / rw. */
    float[] pw = {}, ph = {}, px = {}, py = {}, rw = {}, rh = {}, k = {}, selRects = {};
    float docW = 1, docH = 1, slotW = 1, mh = 1, fit = 1, zoom = 1, sx, sy, want = -1, ax, ay, shown;
    volatile int gen, pgen, va = -1, vb = -1;
    boolean multi, stylus, paged, spread, formsEdited, selecting, selBusy;
    boolean formsDirty, lossy; // unsaved form entries; the last saveBytes() could not keep every annotation
    final ArrayList<FormEditRecord> edits = new ArrayList<>(); // replayed if the activity is recreated
    ActionMode selMode;
    boolean barDrag, exclOn; float barGrab; long barAt; // scroll thumb at the right edge: shown while scrolling, draggable
    final Rect excl = new Rect();
    final Runnable barHide = this::invalidate;
    static final Charset WIN = Charset.forName("windows-1252");
    static final float BIG = 1.6e7f; // pixels (64 MB): the largest page image kept; Android refuses to draw bitmaps over 100 MB
    /** Highlight + text annotations, plus stamp (8) and free-text (16) annotations where the OS has those flags. */
    static final RenderParams PARAMS = params();
    static RenderParams params() {
        int base = RenderParams.FLAG_RENDER_HIGHLIGHT_ANNOTATIONS | RenderParams.FLAG_RENDER_TEXT_ANNOTATIONS;
        try { return new RenderParams.Builder(RenderParams.RENDER_MODE_FOR_DISPLAY).setRenderFlags(base | 8 | 16).build(); }
        catch (RuntimeException e) { return new RenderParams.Builder(RenderParams.RENDER_MODE_FOR_DISPLAY).setRenderFlags(base).build(); }
    }
    Ink cur; Point selA, selB; String selText = "";
    ArrayList<Patch> patches = new ArrayList<>();
    ArrayList<float[]> hits = new ArrayList<>();
    ArrayList<String> hitText = new ArrayList<>();

    public PdfView(Context c) {
        super(c);
        dp = getResources().getDisplayMetrics().density;
        fling = new OverScroller(c);
        sp.setStyle(Paint.Style.STROKE); sp.setStrokeCap(Paint.Cap.ROUND); sp.setStrokeJoin(Paint.Join.ROUND);
        tp.setTextSize(13 * dp); tp.setTextAlign(Paint.Align.CENTER); tp.setColor(Color.WHITE);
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
            @Override public void onLongPress(MotionEvent e) { if (tool == PAN) startSel(e.getX(), e.getY()); }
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
            return barDrag;
        }
        if (!barDrag) return false;
        if (act == MotionEvent.ACTION_MOVE && b != null) {
            float p = Core.thumbPos(getHeight(), b[1], b[2], y - barGrab);
            if (b[3] > 0) sx = p; else sy = p;
            clamp(); moved();
        } else if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) { barDrag = false; snap(0); moved(); }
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
    void local(int i, float x, float y) { float s = S(); loc[0] = ((x + sx - ox()) / s - px[i]) / k[i]; loc[1] = ((y + sy - oy()) / s - py[i]) / k[i]; }
    int pageAt(float x, float y) {
        if (n == 0) return -1;
        int i = pageNear(x, y); local(i, x, y);
        return loc[0] >= 0 && loc[0] <= rw[i] && loc[1] >= 0 && loc[1] <= rh[i] ? i : -1;
    }
    float slotCenter(int p) { return Core.slotCenter(p, spread, slotW, G); }
    void go(int p) {
        if (n == 0) return;
        p = Math.max(0, Math.min(n - 1, p));
        if (paged) sx = slotCenter(p) * S() - getWidth() / 2f; else sy = (py[p] - G / 2) * S();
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
    void open(ParcelFileDescriptor f, String pass, Consumer<Exception> done) {
        bg(() -> {
            try {
                PdfRenderer rr = pass == null ? new PdfRenderer(f) : new PdfRenderer(f, new LoadParams.Builder().setPassword(pass).build());
                int c = rr.getPageCount(); float[] w = new float[c], h = new float[c];
                for (int i = 0; i < c; i++) try (PdfRenderer.Page p = rr.openPage(i)) { w[i] = p.getWidth(); h[i] = p.getHeight(); }
                boolean re = !edits.isEmpty(); // form entries made before the activity was recreated
                for (FormEditRecord r : edits) try (PdfRenderer.Page p = rr.openPage(r.getPageNumber())) { p.applyEdit(r); } catch (Exception ignored) { }
                pdf = rr; fd = f;
                ui.post(() -> { size(w, h); layout(); n = c; formsEdited |= re; // layout() first: page positions must exist as soon as n > 0, even before the view has a size
                    relayout(); invalidate(); done.accept(null); });
            } catch (Exception e) {
                try { f.close(); } catch (Exception ignored) { }
                ui.post(() -> done.accept(e));
            }
        });
    }
    /** Every page is shown as wide as the widest one ("fit width" per page), so mixed page sizes all fill the screen. */
    void size(float[] w, float[] h) {
        rw = w; rh = h; int c = w.length; float mx = 1;
        for (float v : w) mx = Math.max(mx, v);
        k = new float[c]; pw = new float[c]; ph = new float[c];
        for (int i = 0; i < c; i++) { k[i] = mx / Math.max(1, w[i]); pw[i] = w[i] * k[i]; ph[i] = h[i] * k[i]; }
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
        if (want >= 0) {
            int p = Math.min((int) want, n - 1); float fr = want - p; want = -1;
            if (paged) sx = slotCenter(p) * S() - getWidth() / 2f; else sy = (py[p] + fr * ph[p]) * S();
        }
        clamp(); moved();
    }
    void setMode(boolean pg, boolean spr) { if (n > 0 && want < 0) want = pos(); paged = pg; spread = spr; zoom = 1; fit = -1; relayout(); }
    @Override protected void onSizeChanged(int w, int h, int ow, int oh) { if (n > 0 && ow > 0 && want < 0) want = shown; relayout(); }
    /** Runs on the renderer thread; silently dropped once the view is closed. */
    void bg(Runnable r) { try { io.execute(r); } catch (RejectedExecutionException ignored) { } }
    void close() {
        ui.removeCallbacksAndMessages(null); // e.g. a pending patchTask must not run after the activity is gone
        bg(() -> { try { if (pdf != null) pdf.close(); if (fd != null) fd.close(); } catch (Exception ignored) { } });
        io.shutdown();
    }
    void setColors(int[] t, boolean tinted) {
        gutter = t[0]; paper = tinted ? t[1] : Color.WHITE;
        // white -> theme paper, black -> theme ink: dark themes become a real night mode
        bp.setColorFilter(tinted ? new ColorMatrixColorFilter(Core.tint(t[1], t[2])) : null); invalidate();
    }

    // ---------- rendering ----------
    Bitmap render(int i, int w, int h, Matrix m) {
        try (PdfRenderer.Page p = pdf.openPage(i)) {
            Bitmap b = Bitmap.createBitmap(Math.max(1, w), Math.max(1, h), Bitmap.Config.ARGB_8888);
            b.eraseColor(Color.WHITE);
            p.render(b, null, m, PARAMS);
            if (m == null && !forms.containsKey(i)) {
                ArrayList<RectF> f = new ArrayList<>();
                try { for (FormWidgetInfo fw : p.getFormWidgetInfos()) if (!fw.isReadOnly()) f.add(new RectF(fw.getWidgetRect())); } catch (Exception ignored) { }
                forms.put(i, f);
            }
            return b;
        } catch (Exception | OutOfMemoryError e) { return null; }
    }
    void request(int i) {
        if (!pending.add(i)) return;
        float q = (float) Math.min(1, Math.sqrt(BIG / Math.max(1, pw[i] * fit * ph[i] * fit))); // very long page: smaller base image, sharpened by patch()
        int g = gen, w = Math.round(pw[i] * fit * q), h = Math.round(ph[i] * fit * q);
        bg(() -> {
            Bitmap b = i >= va - 2 && i <= vb + 2 && g == gen ? render(i, w, h, null) : null;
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
            if (x1 - x0 >= 1 && y1 - y0 >= 1) jobs.add(new float[]{i, x0 - l, y0 - t, x1 - x0, y1 - y0});
        }
        bg(() -> {
            ArrayList<Patch> out = new ArrayList<>();
            for (float[] j : jobs) {
                if (g != pgen) return;
                float sk = s * k[(int) j[0]]; Matrix m = new Matrix(); m.setScale(sk, sk); m.postTranslate(-j[1], -j[2]);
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
            c.save(); c.translate(l, t); c.scale(sk, sk); c.clipRect(0, 0, rw[i], rh[i]);
            drawAnn(c, i, sk);
            c.restore();
        }
        va = a; vb = b;
        shown = pos(); // position as last drawn, used when the view is resized
        String label = (curPage() + 1) + " / " + n;
        float tw = tp.measureText(label) / 2 + 14 * dp;
        r.set(W / 2f - tw, H - 46 * dp, W / 2f + tw, H - 18 * dp);
        fill.setColor(0x99000000); c.drawRoundRect(r, 14 * dp, 14 * dp, fill);
        c.drawText(label, W / 2f, H - 27 * dp, tp);
        float[] sb = barVisible() ? bar() : null;
        if (sb != null) {
            fill.setColor(barDrag ? 0xE6808080 : 0x99808080);
            r.set(W - 9 * dp, sb[0] + 2 * dp, W - 3 * dp, sb[0] + sb[1] - 2 * dp); c.drawRoundRect(r, 3 * dp, 3 * dp, fill);
            int top = (int) sb[0], bot = (int) (sb[0] + sb[1]); // keep the system's edge "back" swipe off the thumb
            if (!exclOn || excl.top != top || excl.bottom != bot) { excl.set(W - (int) (28 * dp), top, W, bot); setSystemGestureExclusionRects(Collections.singletonList(excl)); exclOn = true; }
        } else if (exclOn) { setSystemGestureExclusionRects(Collections.emptyList()); exclOn = false; }
    }
    void drawAnn(Canvas c, int i, float s) {
        float u = dp / s;
        ArrayList<RectF> f = forms.get(i);
        if (f != null) { fill.setColor(0x223D7BFD); for (RectF q : f) c.drawRect(q, fill); }
        for (Object o : items) {
            if (o instanceof Ink) { if (((Ink) o).p == i) drawInk(c, (Ink) o, sp); }
            else if (o instanceof Hl) { Hl h = (Hl) o; if (h.p == i) { fill.setColor((h.c & 0xFFFFFF) | 0x66000000); rects(c, h.r, fill); } }
            else if (o instanceof Box) { if (((Box) o).p == i) drawBox(c, (Box) o, xp); }
            else if (o instanceof Note) {
                Note t = (Note) o;
                if (t.p != i) continue;
                fill.setColor(0xFFFFC107); c.drawCircle(t.x, t.y, 10 * u, fill);
                fill.setColor(0xFF5D4037); c.drawCircle(t.x, t.y, 3.5f * u, fill);
            }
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
            Path rb = new Path(); float x = rw[i] - 14 * u;
            rb.moveTo(x - 16 * u, 0); rb.lineTo(x, 0); rb.lineTo(x, 26 * u); rb.lineTo(x - 8 * u, 20 * u); rb.lineTo(x - 16 * u, 26 * u); rb.close();
            fill.setColor(0xFFE53935); c.drawPath(rb, fill);
        }
    }
    static void rects(Canvas c, float[] q, Paint p) { for (int j = 0; j + 3 < q.length; j += 4) c.drawRect(q[j], q[j + 1], q[j + 2], q[j + 3], p); }
    static void drawInk(Canvas c, Ink k, Paint p) { p.setColor(k.m ? (k.c & 0xFFFFFF) | 0x66000000 : k.c); p.setStrokeWidth(k.w); c.drawPath(k.path, p); }
    static void drawBox(Canvas c, Box b, Paint p) {
        p.setTextSize(b.s); p.setColor(b.c);
        String[] ls = b.t.split("\n", -1);
        for (int k = 0; k < ls.length; k++) c.drawText(ls[k], b.x, b.y + b.s * (.9f + 1.25f * k), p);
    }
    RectF boxRect(Box b) {
        xp.setTextSize(b.s); float w = 0; String[] ls = b.t.split("\n", -1);
        for (String l : ls) w = Math.max(w, xp.measureText(l));
        return new RectF(b.x, b.y, b.x + w, b.y + ls.length * b.s * 1.25f);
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

    // ---------- annotation list with undo/redo ----------
    void add(Object o) { items.add(o); undo.push(new Object[]{true, o}); redo.clear(); invalidate(); }
    void remove(Object o) { if (items.remove(o)) { undo.push(new Object[]{false, o}); redo.clear(); invalidate(); } }
    void undo() { Object[] a = undo.poll(); if (a == null) return; if ((Boolean) a[0]) items.remove(a[1]); else items.add(a[1]); redo.push(a); invalidate(); }
    void redo() { Object[] a = redo.poll(); if (a == null) return; if ((Boolean) a[0]) items.add(a[1]); else items.remove(a[1]); undo.push(a); invalidate(); }
    void toggleBookmark() { int p = curPage(); if (!marks.remove(p)) marks.add(p); invalidate(); }
    /** {page, label} of notes, text boxes and text highlights, sorted by page. */
    ArrayList<Object[]> listing() {
        ArrayList<Object[]> l = new ArrayList<>();
        for (Object o : items) {
            if (o instanceof Note) l.add(new Object[]{((Note) o).p, "📝 " + ((Note) o).t});
            else if (o instanceof Box) l.add(new Object[]{((Box) o).p, "T  " + ((Box) o).t});
            else if (o instanceof Hl) l.add(new Object[]{((Hl) o).p, "🖍 " + ((Hl) o).t});
        }
        l.sort((a, b) -> (Integer) a[0] - (Integer) b[0]);
        return l;
    }
    Object itemAt(float x, float y, boolean tapOnly) {
        int p = pageAt(x, y);
        if (p < 0) return null;
        float u = loc[0], v = loc[1], s = S() * k[p], tol = 14 * dp / s;
        for (int k = items.size() - 1; k >= 0; k--) {
            Object o = items.get(k);
            if (o instanceof Note) { Note t = (Note) o; if (t.p == p && Math.hypot(t.x - u, t.y - v) < 24 * dp / s) return o; }
            else if (o instanceof Box) { Box b = (Box) o; if (b.p == p && boxRect(b).contains(u, v)) return o; }
            else if (tapOnly) continue;
            else if (o instanceof Ink) { Ink q = (Ink) o; if (q.p == p && near(q, u, v, tol + q.w / 2)) return o; }
            else if (o instanceof Hl) { Hl h = (Hl) o; if (h.p == p) for (int j = 0; j + 3 < h.r.length; j += 4) if (u >= h.r[j] && u <= h.r[j + 2] && v >= h.r[j + 1] && v <= h.r[j + 3]) return o; }
        }
        return null;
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
        sd.onTouchEvent(e);
        int tt = e.getToolType(0), act = e.getActionMasked();
        if (tt == MotionEvent.TOOL_TYPE_STYLUS || tt == MotionEvent.TOOL_TYPE_ERASER) stylus = true;
        int t = tt == MotionEvent.TOOL_TYPE_ERASER ? ERASE : tool;
        // once a stylus is seen, fingers pan and the pen draws (palm-friendly)
        boolean draw = (t == PEN || t == MARK || t == ERASE || t >= LINE) && !(stylus && tt == MotionEvent.TOOL_TYPE_FINGER);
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
            if (p >= 0) { cur = t == MARK ? new Ink(p, hl, 14, true) : new Ink(p, pen, 2.2f, false); shape = t >= LINE ? t : 0; ax = loc[0]; ay = loc[1]; cur.add(ax, ay); }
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
    @Override public boolean performClick() { return super.performClick(); } // accessibility: taps are reported as clicks
    @Override public boolean onGenericMotionEvent(MotionEvent e) {
        if (e.getAction() != MotionEvent.ACTION_SCROLL) return super.onGenericMotionEvent(e);
        float v = e.getAxisValue(MotionEvent.AXIS_VSCROLL);
        if ((e.getMetaState() & KeyEvent.META_CTRL_ON) != 0) zoomTo(zoom * (v > 0 ? 1.1f : .9f), e.getX(), e.getY());
        else scrollBy2(e.getAxisValue(MotionEvent.AXIS_HSCROLL) * 64 * dp, -v * 64 * dp);
        return true;
    }
    void tap(float x, float y) {
        if (selPage >= 0) { if (selMode != null) selMode.finish(); else clearSel(); return; } // a tap dismisses the selection
        Object it = itemAt(x, y, true);
        if (it instanceof Note) { Note t = (Note) it; edit("Note · page " + (t.p + 1), t.t, it, v -> t.t = v); return; }
        if (it instanceof Box) { Box b = (Box) it; edit("Text box", b.t, it, v -> b.t = v); return; }
        int p = pageAt(x, y);
        float lx = loc[0], ly = loc[1];
        if (p >= 0 && (tool == NOTE || tool == TEXT)) {
            Ui.prompt(getContext(), tool == NOTE ? "Sticky note" : "Text box", "", null, v -> {
                if (v == null || v.trim().isEmpty()) return;
                add(tool == TEXT ? new Box(p, lx, ly, pen, 14, v) : new Note(p, lx, ly, v));
            });
            return;
        }
        if (p < 0 || pdf == null) { if (host != null) host.toggleFocus(); return; }
        bg(() -> probe(p, lx, ly));
    }
    void edit(String title, String text, Object it, Consumer<String> set) {
        Ui.prompt(getContext(), title, text, "Delete", v -> { if (v == null || v.trim().isEmpty()) remove(it); else set.accept(v); invalidate(); });
    }
    /** Worker: tap on a form field, internal link or web link; otherwise toggle focus mode. */
    void probe(int p, float x, float y) {
        try (PdfRenderer.Page pg = pdf.openPage(p)) {
            for (FormWidgetInfo w : pg.getFormWidgetInfos())
                if (!w.isReadOnly() && w.getWidgetRect().contains((int) x, (int) y)) { ui.post(() -> form(p, w, x, y)); return; }
            for (PdfPageGotoLinkContent l : pg.getGotoLinks())
                for (RectF b : l.getBounds()) if (b.contains(x, y)) { int to = l.getDestination().getPageNumber(); ui.post(() -> go(to)); return; }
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
            new AlertDialog.Builder(getContext()).setItems(labels, (d, k) -> formEdit(new FormEditRecord.Builder(FormEditRecord.EDIT_TYPE_SET_INDICES, p, idx).setSelectedIndices(new int[]{k}).build(), p)).show();
        } else formEdit(new FormEditRecord.Builder(FormEditRecord.EDIT_TYPE_CLICK, p, idx).setClickPoint(new Point((int) x, (int) y)).build(), p);
    }
    void formEdit(FormEditRecord rec, int p) {
        edits.add(rec); formsDirty = true;
        bg(() -> {
            try (PdfRenderer.Page pg = pdf.openPage(p)) { pg.applyEdit(rec); } catch (Exception ignored) { }
            ui.post(() -> { formsEdited = true; cache.remove(p); patches = new ArrayList<>(); moved(); });
        });
    }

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
            ArrayList<Float> rs = new ArrayList<>(); StringBuilder t = new StringBuilder();
            try (PdfRenderer.Page pg = pdf.openPage(p)) {
                PageSelection s = pg.selectContent(new SelectionBoundary(a), new SelectionBoundary(b));
                if (s != null) for (PdfPageTextContent c : s.getSelectedTextContents()) {
                    t.append(c.getText());
                    for (RectF q : c.getBounds()) { rs.add(q.left); rs.add(q.top); rs.add(q.right); rs.add(q.bottom); }
                }
            } catch (Exception ignored) { }
            float[] f = new float[rs.size()]; for (int k = 0; k < f.length; k++) f[k] = rs.get(k);
            String txt = t.toString();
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
        selMode = startActionMode(new ActionMode.Callback2() {
            @Override public boolean onCreateActionMode(ActionMode m, Menu u) {
                u.add(0, 1, 0, "Copy"); u.add(0, 2, 0, "Highlight"); u.add(0, 3, 0, "Note"); u.add(0, 4, 0, "Read aloud"); return true;
            }
            @Override public boolean onPrepareActionMode(ActionMode m, Menu u) { return false; }
            @Override public boolean onActionItemClicked(ActionMode m, MenuItem it) {
                int id = it.getItemId();
                if (id == 1) copy(t);
                else if (id == 2) add(new Hl(p, hl, q, t));
                else if (id == 3) Ui.prompt(getContext(), "Note", "", null, v -> { add(new Hl(p, hl, q, t)); if (v != null && !v.trim().isEmpty()) add(new Note(p, q[2], q[1], v)); });
                else if (id == 4 && host != null) host.speak(t);
                m.finish(); return true;
            }
            @Override public void onDestroyActionMode(ActionMode m) { selMode = null; clearSel(); }
            @Override public void onGetContentRect(ActionMode m, View v, Rect out) {
                float l = Float.MAX_VALUE, top = Float.MAX_VALUE, rt = -Float.MAX_VALUE, bt = -Float.MAX_VALUE;
                for (int j = 0; j + 3 < q.length; j += 4) { l = Math.min(l, q[j]); top = Math.min(top, q[j + 1]); rt = Math.max(rt, q[j + 2]); bt = Math.max(bt, q[j + 3]); }
                float z = k[p]; out.set((int) X(px[p] + l * z), (int) Y(py[p] + top * z), (int) X(px[p] + rt * z), (int) Y(py[p] + bt * z));
            }
        }, ActionMode.TYPE_FLOATING);
    }

    // ---------- search / text / OCR / contents ----------
    void find(String q, IntConsumer done) {
        bg(() -> {
            ArrayList<float[]> res = new ArrayList<>(); ArrayList<String> txt = new ArrayList<>();
            for (int i = 0; i < n; i++) try (PdfRenderer.Page p = pdf.openPage(i)) {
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
            ui.post(() -> { hits = res; hitText = txt; hit = -1; done.accept(res.size()); nextHit(1); });
        });
    }
    void showHit(int i) { hit = i - 1; nextHit(1); }
    void nextHit(int d) {
        if (hits.isEmpty() || n == 0) { invalidate(); return; }
        hit = (hit + d + hits.size()) % hits.size();
        float[] m = hits.get(hit); int p = (int) m[0]; float s = S();
        if (paged && zoom <= 1.05f) { go(p); return; }
        if (m.length > 4) { sy = (py[p] + m[2] * k[p]) * s - getHeight() / 3f; sx = (px[p] + m[1] * k[p]) * s - getWidth() / 3f; }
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
    void ocr(int p, Consumer<String> done) {
        if (p < 0 || p >= n) { ui.post(() -> done.accept(null)); return; }
        bg(() -> {
            float z = (float) Math.min(3, Math.sqrt(1.2e7 / Math.max(1, rw[p] * rh[p])));
            Bitmap b = render(p, Math.round(rw[p] * z), Math.round(rh[p] * z), null);
            String s = b == null ? null : Ocr.run(getContext(), b);
            ui.post(() -> done.accept(s));
        });
    }
    void contents(Consumer<ArrayList<Object[]>> done) {
        bg(() -> {
            ArrayList<Object[]> out = new ArrayList<>();
            try (InputStream in = getContext().getContentResolver().openInputStream(src)) { out = new PdfLite(in.readAllBytes()).outline(); } catch (Throwable ignored) { }
            ArrayList<Object[]> f = out;
            ui.post(() -> done.accept(f));
        });
    }

    // ---------- persistence / save / export ----------
    JSONObject save() {
        JSONArray a = new JSONArray(), bm = new JSONArray();
        for (Object o : items) {
            if (o instanceof Ink) { Ink k = (Ink) o; a.put(Ui.jo("k", "ink", "p", k.p, "c", k.c, "w", k.w, "m", k.m, "a", Core.pts(k.a, k.len))); }
            else if (o instanceof Note) { Note t = (Note) o; a.put(Ui.jo("k", "note", "p", t.p, "x", t.x, "y", t.y, "t", t.t)); }
            else if (o instanceof Box) { Box b = (Box) o; a.put(Ui.jo("k", "box", "p", b.p, "x", b.x, "y", b.y, "c", b.c, "s", b.s, "t", b.t)); }
            else if (o instanceof Hl) { Hl h = (Hl) o; a.put(Ui.jo("k", "hl", "p", h.p, "c", h.c, "a", Core.pts(h.r, h.r.length), "t", h.t)); }
        }
        for (int m : marks) bm.put(m);
        return Ui.jo("items", a, "bm", bm, "pos", pos(), "zoom", zoom);
    }
    void load(JSONObject o) {
        JSONArray l = o.optJSONArray("items");
        for (int i = 0; l != null && i < l.length(); i++) {
            JSONObject j = l.optJSONObject(i);
            Object it = j == null ? null : item(j, j.optString("k"));
            if (it != null) items.add(it);
        }
        JSONArray bm = o.optJSONArray("bm");
        for (int i = 0; bm != null && i < bm.length(); i++) marks.add(bm.optInt(i));
        want = (float) o.optDouble("pos", 0); zoom = Math.max(.5f, Math.min(8, (float) o.optDouble("zoom", 1)));
    }
    static int page(Object o) {
        return o instanceof Ink ? ((Ink) o).p : o instanceof Hl ? ((Hl) o).p : o instanceof Box ? ((Box) o).p : o instanceof Note ? ((Note) o).p : -1;
    }
    static Object item(JSONObject j, String k) {
        int p = j.optInt("p"), c = j.optInt("c");
        switch (k) {
            case "ink": {
                Ink q = new Ink(p, c, (float) j.optDouble("w", 2), j.optBoolean("m"));
                float[] f = Core.parse(j.optString("a"));
                for (int i = 0; i + 1 < f.length; i += 2) q.add(f[i], f[i + 1]);
                return q.len >= 2 ? q : null;
            }
            case "note": return new Note(p, (float) j.optDouble("x"), (float) j.optDouble("y"), j.optString("t"));
            case "box": return new Box(p, (float) j.optDouble("x"), (float) j.optDouble("y"), c, (float) j.optDouble("s", 14), j.optString("t"));
            case "hl": return new Hl(p, c, Core.parse(j.optString("a")), j.optString("t"));
            default: return null;
        }
    }
    /** PDF bytes with filled-in forms and real, editable annotations appended (original content untouched). */
    /** flat: drawings become page content (shown by every renderer); otherwise editable annotations. Sets {@link #lossy}. */
    void saveBytes(boolean flat, BiConsumer<byte[], String> done) {
        ArrayList<Object> its = new ArrayList<>(items); boolean fe = formsEdited; int count = n;
        bg(() -> {
            byte[] out = null; String msg = null; boolean lz = false;
            try {
                byte[] base;
                if (fe) {
                    File t = new File(getContext().getCacheDir(), "form.pdf");
                    try (ParcelFileDescriptor o = ParcelFileDescriptor.open(t, ParcelFileDescriptor.MODE_READ_WRITE | ParcelFileDescriptor.MODE_CREATE | ParcelFileDescriptor.MODE_TRUNCATE)) { pdf.write(o, false); }
                    base = Files.readAllBytes(t.toPath());
                    t.delete();
                } else try (InputStream in = getContext().getContentResolver().openInputStream(src)) { base = in.readAllBytes(); }
                out = base;
                if (!its.isEmpty()) {
                    PdfLite L = new PdfLite(base); L.flat = flat;
                    if (L.encrypted() || L.pages.size() != count) { lz = true; msg = "Saved, but annotations could not be added to this PDF. Use Export flattened PDF instead."; }
                    else {
                        for (Object o : its) {
                            if (page(o) >= count) continue;
                            if (o instanceof Ink) { Ink k = (Ink) o; L.ink(k.p, k.c, k.m, k.w, k.a, k.len); }
                            else if (o instanceof Hl) { Hl h = (Hl) o; L.highlight(h.p, h.c, h.r, h.t); }
                            else if (o instanceof Note) { Note t = (Note) o; L.note(t.p, t.x, t.y, t.t); }
                            else if (o instanceof Box) {
                                Box b = (Box) o; L.freeText(b.p, b.x, b.y, b.s, b.c, b.t);
                                if (!WIN.newEncoder().canEncode(b.t)) { lz = true; msg = "Saved. Text boxes with non-Latin characters show as “?” in this copy; Export flattened PDF keeps them."; }
                            }
                        }
                        ByteArrayOutputStream bo = new ByteArrayOutputStream(base.length + 65536);
                        L.write(bo);
                        out = bo.toByteArray();
                    }
                }
            } catch (Throwable e) { out = null; msg = "Save failed: " + e.getMessage(); }
            byte[] res = out; String m = msg; boolean l = lz;
            ui.post(() -> { lossy = l; done.accept(res, m); });
        });
    }
    /** Writes a flattened copy: each page rasterised at ~144 dpi with all annotations drawn as vectors on top. */
    void export(OutputStream os, Consumer<String> done) {
        ArrayList<Object> its = new ArrayList<>(items);
        bg(() -> {
            String err = null; PdfDocument d = new PdfDocument();
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG), f = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setStyle(Paint.Style.STROKE); p.setStrokeCap(Paint.Cap.ROUND); p.setStrokeJoin(Paint.Join.ROUND);
            try {
                for (int i = 0; i < n; i++) {
                    PdfDocument.Page pg = d.startPage(new PdfDocument.PageInfo.Builder(Math.max(1, Math.round(rw[i])), Math.max(1, Math.round(rh[i])), i + 1).create());
                    Canvas c = pg.getCanvas();
                    float k = (float) Math.min(2, Math.sqrt(1.6e7 / Math.max(1, rw[i] * rh[i])));
                    Bitmap b = render(i, Math.round(rw[i] * k), Math.round(rh[i] * k), null);
                    if (b != null) { c.save(); c.scale(1 / k, 1 / k); c.drawBitmap(b, 0, 0, null); c.restore(); b.recycle(); }
                    for (Object o : its) {
                        if (o instanceof Ink && ((Ink) o).p == i) drawInk(c, (Ink) o, p);
                        else if (o instanceof Hl && ((Hl) o).p == i) { f.setColor((((Hl) o).c & 0xFFFFFF) | 0x66000000); rects(c, ((Hl) o).r, f); }
                        else if (o instanceof Box && ((Box) o).p == i) drawBox(c, (Box) o, f);
                        else if (o instanceof Note && ((Note) o).p == i) {
                            Note t = (Note) o; String[] ls = t.t.split("\n"); float w = 0; f.setTextSize(9);
                            for (String l : ls) w = Math.max(w, f.measureText(l));
                            f.setColor(0xF2FFF59D); c.drawRect(t.x, t.y, t.x + w + 6, t.y + ls.length * 11 + 5, f);
                            f.setColor(Color.BLACK);
                            for (int j = 0; j < ls.length; j++) c.drawText(ls[j], t.x + 3, t.y + 11 + j * 11, f);
                        }
                    }
                    d.finishPage(pg);
                }
                d.writeTo(os);
            } catch (Exception e) { err = String.valueOf(e.getMessage()); }
            finally { d.close(); try { os.close(); } catch (Exception ignored) { } }
            String m = err;
            ui.post(() -> done.accept(m));
        });
    }
}
