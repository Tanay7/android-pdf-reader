package io.github.tanay7.reader;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.pdf.LoadParams;
import android.graphics.pdf.PdfDocument;
import android.graphics.pdf.PdfRenderer;
import android.graphics.pdf.RenderParams;
import android.graphics.pdf.content.PdfPageTextContent;
import android.graphics.pdf.models.PageMatchBounds;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.view.GestureDetector;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.widget.OverScroller;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

/** Continuous PDF view: lazy page bitmaps, sharp zoom patches, pen/highlighter/eraser/notes, search. */
public class PdfView extends View {
    static final int PAN = 0, PEN = 1, MARK = 2, ERASE = 3, NOTE = 4;
    static final float G = 12; // gap between pages, in PDF points

    static final class Ink {
        final int p, c; final float w; final boolean m; float[] a = new float[32]; int len; final Path path = new Path();
        Ink(int p, int c, float w, boolean m) { this.p = p; this.c = c; this.w = w; this.m = m; }
        void add(float x, float y) {
            if (len + 2 > a.length) a = Arrays.copyOf(a, a.length * 2);
            a[len++] = x; a[len++] = y;
            if (len == 2) path.moveTo(x, y); else path.lineTo(x, y);
        }
    }
    static final class Note { final int p; final float x, y; String t; Note(int p, float x, float y, String t) { this.p = p; this.x = x; this.y = y; this.t = t; } }
    static final class Patch { int p; float s, x, y; Bitmap b; }

    final ExecutorService io = Executors.newSingleThreadExecutor(); // PdfRenderer is single-threaded
    final Handler ui = new Handler(Looper.getMainLooper());
    final ArrayList<Ink> inks = new ArrayList<>();
    final ArrayList<Note> notes = new ArrayList<>();
    final LinkedHashMap<Integer, Bitmap> cache = new LinkedHashMap<>(16, .75f, true);
    final HashSet<Integer> pending = new HashSet<>();
    final Paint bp = new Paint(Paint.FILTER_BITMAP_FLAG), fill = new Paint(Paint.ANTI_ALIAS_FLAG),
            sp = new Paint(Paint.ANTI_ALIAS_FLAG), tp = new Paint(Paint.ANTI_ALIAS_FLAG);
    final RectF r = new RectF();
    final float[] loc = new float[2];
    final OverScroller fling;
    final float dp;
    final Runnable patchTask = this::patch;
    GestureDetector gd; ScaleGestureDetector sd;
    PdfRenderer pdf; ParcelFileDescriptor fd;
    int n, tool, pen = 0xFFE53935, hl = 0xFFFFD600, hit = -1, gutter = 0xFF777777, paper = Color.WHITE;
    float[] pw = {}, ph = {}, py = {};
    float docW = 1, docH = 1, fit = 1, zoom = 1, sx, sy, want = -1;
    volatile int gen, pgen, va = -1, vb = -1;
    boolean multi, stylus;
    Ink cur;
    ArrayList<Patch> patches = new ArrayList<>();
    ArrayList<float[]> hits = new ArrayList<>();

    public PdfView(Context c) {
        super(c);
        dp = getResources().getDisplayMetrics().density;
        fling = new OverScroller(c);
        sp.setStyle(Paint.Style.STROKE); sp.setStrokeCap(Paint.Cap.ROUND); sp.setStrokeJoin(Paint.Join.ROUND);
        tp.setTextSize(13 * dp); tp.setTextAlign(Paint.Align.CENTER); tp.setColor(Color.WHITE);
        gd = new GestureDetector(c, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onDown(MotionEvent e) { fling.forceFinished(true); return true; }
            @Override public boolean onScroll(MotionEvent a, MotionEvent e, float dx, float dy) {
                if (e.getPointerCount() == 1 && !sd.isInProgress()) scrollBy2(dx, dy);
                return true;
            }
            @Override public boolean onFling(MotionEvent a, MotionEvent e, float vx, float vy) {
                fling.fling((int) sx, (int) sy, (int) -vx, (int) -vy, 0, (int) maxX(), 0, (int) maxY());
                postInvalidateOnAnimation(); return true;
            }
            @Override public boolean onDoubleTap(MotionEvent e) { zoomTo(zoom > 1.2f ? 1 : 2.5f, e.getX(), e.getY()); return true; }
            @Override public boolean onSingleTapConfirmed(MotionEvent e) { tap(e.getX(), e.getY()); return true; }
        });
        sd = new ScaleGestureDetector(c, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            float lx, ly;
            @Override public boolean onScaleBegin(ScaleGestureDetector d) { lx = d.getFocusX(); ly = d.getFocusY(); cur = null; return true; }
            @Override public boolean onScale(ScaleGestureDetector d) {
                float fx = d.getFocusX(), fy = d.getFocusY();
                zoomTo(zoom * d.getScaleFactor(), fx, fy);
                scrollBy2(lx - fx, ly - fy); lx = fx; ly = fy; return true;
            }
        });
        sd.setQuickScaleEnabled(false);
    }

    // ---- geometry: screen = doc * S - scroll (+ centring offset) ----
    float S() { return fit * zoom; }
    float ox() { return Math.max(0, (getWidth() - docW * S()) / 2); }
    float px(int i) { return (docW - pw[i]) / 2; }
    float maxX() { return Math.max(0, docW * S() - getWidth()); }
    float maxY() { return Math.max(0, docH * S() - getHeight()); }
    void clamp() { sx = Math.max(0, Math.min(sx, maxX())); sy = Math.max(0, Math.min(sy, maxY())); }
    void scrollBy2(float dx, float dy) { sx += dx; sy += dy; clamp(); moved(); }
    void moved() { invalidate(); ui.removeCallbacks(patchTask); ui.postDelayed(patchTask, 180); }
    void zoomBy(float f) { zoomTo(zoom * f, getWidth() / 2f, getHeight() / 2f); }
    void zoomTo(float z, float fx, float fy) {
        z = Math.max(.5f, Math.min(8, z));
        float s0 = S(), dx = (fx + sx - ox()) / s0, dy = (fy + sy) / s0;
        zoom = z;
        sx = dx * S() - fx + ox(); sy = dy * S() - fy; clamp(); moved();
    }
    int pageAtY(float y) { float d = (y + sy) / S(); int i = n - 1; while (i > 0 && py[i] > d) i--; return Math.max(0, i); }
    void local(int i, float x, float y) { float s = S(); loc[0] = (x + sx - ox()) / s - px(i); loc[1] = (y + sy) / s - py[i]; }
    int pageAt(float x, float y) {
        if (n == 0) return -1;
        int i = pageAtY(y); local(i, x, y);
        return loc[0] >= 0 && loc[0] <= pw[i] && loc[1] >= 0 && loc[1] <= ph[i] ? i : -1;
    }
    void go(int p) { if (n == 0) return; p = Math.max(0, Math.min(n - 1, p)); sy = (py[p] - G / 2) * S(); clamp(); moved(); }
    float pos() {
        if (n == 0 || getHeight() == 0) return Math.max(0, want);
        int p = pageAtY(0);
        return p + Math.max(0, Math.min(1, (sy / S() - py[p]) / Math.max(1, ph[p])));
    }

    // ---- document ----
    void open(ParcelFileDescriptor f, String pass, Consumer<Exception> done) {
        io.execute(() -> {
            try {
                PdfRenderer rr = pass == null ? new PdfRenderer(f) : new PdfRenderer(f, new LoadParams.Builder().setPassword(pass).build());
                int c = rr.getPageCount(); float[] w = new float[c], h = new float[c];
                for (int i = 0; i < c; i++) try (PdfRenderer.Page p = rr.openPage(i)) { w[i] = p.getWidth(); h[i] = p.getHeight(); }
                pdf = rr; fd = f;
                ui.post(() -> { setPages(w, h); done.accept(null); });
            } catch (Exception e) {
                try { f.close(); } catch (Exception ignored) { }
                ui.post(() -> done.accept(e));
            }
        });
    }
    void setPages(float[] w, float[] h) {
        pw = w; ph = h; n = w.length; py = new float[n];
        float y = G, mw = 1;
        for (int i = 0; i < n; i++) { py[i] = y; y += h[i] + G; mw = Math.max(mw, w[i]); }
        docW = mw + 2 * G; docH = y; relayout(); invalidate();
    }
    void relayout() {
        if (n == 0 || getWidth() == 0) return;
        // fit width, but on wide/landscape windows keep the page a readable size
        float f = Math.min(getWidth() / docW, getHeight() * 1.6f / (ph[0] + 2 * G));
        if (f != fit) { fit = f; gen++; cache.clear(); pending.clear(); patches = new ArrayList<>(); }
        if (want >= 0) { int p = Math.min((int) want, n - 1); sy = (py[p] + (want - p) * ph[p]) * S(); want = -1; }
        clamp(); moved();
    }
    @Override protected void onSizeChanged(int w, int h, int ow, int oh) { if (n > 0 && ow > 0 && want < 0) want = pos(); relayout(); }
    void close() {
        io.execute(() -> { try { if (pdf != null) pdf.close(); if (fd != null) fd.close(); } catch (Exception ignored) { } });
        io.shutdown();
    }
    void setColors(int[] t, boolean tinted) {
        gutter = t[0]; paper = tinted ? t[1] : Color.WHITE;
        ColorMatrixColorFilter cf = null;
        if (tinted) { // map white -> theme paper, black -> theme ink (dark themes become a real night mode)
            float[] m = new float[20];
            for (int c = 0; c < 3; c++) { int sh = 16 - 8 * c; float s = (t[1] >> sh) & 255, k = (t[2] >> sh) & 255; m[c * 6] = (s - k) / 255f; m[c * 5 + 4] = k; }
            m[18] = 1; cf = new ColorMatrixColorFilter(m);
        }
        bp.setColorFilter(cf); invalidate();
    }

    // ---- rendering ----
    Bitmap render(int i, int w, int h, Matrix m) {
        try (PdfRenderer.Page p = pdf.openPage(i)) {
            Bitmap b = Bitmap.createBitmap(Math.max(1, w), Math.max(1, h), Bitmap.Config.ARGB_8888);
            b.eraseColor(Color.WHITE);
            p.render(b, null, m, new RenderParams.Builder(RenderParams.RENDER_MODE_FOR_DISPLAY)
                    .setRenderFlags(RenderParams.FLAG_RENDER_HIGHLIGHT_ANNOTATIONS | RenderParams.FLAG_RENDER_TEXT_ANNOTATIONS).build());
            return b;
        } catch (Exception | OutOfMemoryError e) { return null; }
    }
    void request(int i) {
        if (!pending.add(i)) return;
        int g = gen, w = Math.round(pw[i] * fit), h = Math.round(ph[i] * fit);
        io.execute(() -> {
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
        if (s <= fit * 1.05f) { patches = new ArrayList<>(); return; }
        float o = ox(); int W = getWidth(), H = getHeight();
        ArrayList<float[]> jobs = new ArrayList<>();
        for (int i = va; i <= vb && i < n; i++) {
            float l = px(i) * s - sx + o, t = py[i] * s - sy;
            float x0 = Math.max(0, l), y0 = Math.max(0, t), x1 = Math.min(W, l + pw[i] * s), y1 = Math.min(H, t + ph[i] * s);
            if (x1 - x0 >= 1 && y1 - y0 >= 1) jobs.add(new float[]{i, x0 - l, y0 - t, x1 - x0, y1 - y0});
        }
        io.execute(() -> {
            ArrayList<Patch> out = new ArrayList<>();
            for (float[] j : jobs) {
                if (g != pgen) return;
                Matrix m = new Matrix(); m.setScale(s, s); m.postTranslate(-j[1], -j[2]);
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
        float s = S(), o = ox(); int W = getWidth(), H = getHeight(), a = -1, b = -1;
        for (int i = 0; i < n; i++) {
            float t = py[i] * s - sy, bt = t + ph[i] * s;
            if (bt < 0) continue;
            if (t > H) break;
            if (a < 0) a = i;
            b = i;
            float l = px(i) * s - sx + o;
            r.set(l, t, l + pw[i] * s, bt);
            fill.setColor(paper); c.drawRect(r, fill);
            Bitmap bm = cache.get(i);
            if (bm != null) c.drawBitmap(bm, null, r, bp); else request(i);
            for (Patch p : patches) if (p.p == i && p.s == s) c.drawBitmap(p.b, l + p.x * s, t + p.y * s, bp);
            c.save(); c.translate(l, t); c.scale(s, s); c.clipRect(0, 0, pw[i], ph[i]);
            drawAnn(c, i, s);
            c.restore();
        }
        va = a; vb = b;
        String label = (pageAtY(H / 2f) + 1) + " / " + n;
        float tw = tp.measureText(label) / 2 + 14 * dp;
        r.set(W / 2f - tw, H - 46 * dp, W / 2f + tw, H - 18 * dp);
        fill.setColor(0x99000000); c.drawRoundRect(r, 14 * dp, 14 * dp, fill);
        c.drawText(label, W / 2f, H - 27 * dp, tp);
    }
    void drawAnn(Canvas c, int i, float s) {
        for (Ink k : inks) if (k.p == i) drawInk(c, k, sp);
        if (cur != null && cur.p == i) drawInk(c, cur, sp);
        for (int h = 0; h < hits.size(); h++) {
            float[] m = hits.get(h);
            if ((int) m[0] != i) continue;
            fill.setColor(h == hit ? 0x99FF6D00 : 0x55FFB300);
            for (int q = 1; q + 3 < m.length; q += 4) c.drawRect(m[q], m[q + 1], m[q + 2], m[q + 3], fill);
        }
        float u = dp / s;
        for (Note t : notes) if (t.p == i) {
            fill.setColor(0xFFFFC107); c.drawCircle(t.x, t.y, 10 * u, fill);
            fill.setColor(0xFF5D4037); c.drawCircle(t.x, t.y, 3.5f * u, fill);
        }
    }
    static void drawInk(Canvas c, Ink k, Paint p) {
        p.setColor(k.m ? (k.c & 0xFFFFFF) | 0x66000000 : k.c); p.setStrokeWidth(k.w); c.drawPath(k.path, p);
    }

    // ---- input ----
    @Override public boolean onTouchEvent(MotionEvent e) {
        sd.onTouchEvent(e);
        int tt = e.getToolType(0), act = e.getActionMasked();
        if (tt == MotionEvent.TOOL_TYPE_STYLUS || tt == MotionEvent.TOOL_TYPE_ERASER) stylus = true;
        int t = tt == MotionEvent.TOOL_TYPE_ERASER ? ERASE : tool;
        // once a stylus is seen, fingers pan and the pen draws (palm-friendly)
        boolean draw = (t == PEN || t == MARK || t == ERASE) && !(stylus && tt == MotionEvent.TOOL_TYPE_FINGER);
        if (!draw) { gd.onTouchEvent(e); return true; }
        if (e.getPointerCount() > 1) { multi = true; cur = null; invalidate(); }
        if (multi) { if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) multi = false; return true; }
        float x = e.getX(), y = e.getY();
        if (t == ERASE) { if (act != MotionEvent.ACTION_UP) erase(x, y); return true; }
        if (act == MotionEvent.ACTION_DOWN) {
            int p = pageAt(x, y);
            if (p >= 0) { cur = t == MARK ? new Ink(p, hl, 14, true) : new Ink(p, pen, 2.2f, false); cur.add(loc[0], loc[1]); }
        } else if (cur != null && act == MotionEvent.ACTION_MOVE) {
            for (int h = 0; h < e.getHistorySize(); h++) { local(cur.p, e.getHistoricalX(h), e.getHistoricalY(h)); cur.add(loc[0], loc[1]); }
            local(cur.p, x, y); cur.add(loc[0], loc[1]); invalidate();
        } else if (cur != null && act == MotionEvent.ACTION_UP) {
            if (cur.len == 2) cur.add(cur.a[0] + .1f, cur.a[1]);
            inks.add(cur); cur = null; invalidate();
        } else if (act == MotionEvent.ACTION_CANCEL) { cur = null; invalidate(); }
        return true;
    }
    @Override public boolean onGenericMotionEvent(MotionEvent e) {
        if (e.getAction() != MotionEvent.ACTION_SCROLL) return super.onGenericMotionEvent(e);
        float v = e.getAxisValue(MotionEvent.AXIS_VSCROLL);
        if ((e.getMetaState() & KeyEvent.META_CTRL_ON) != 0) zoomTo(zoom * (v > 0 ? 1.1f : .9f), e.getX(), e.getY());
        else scrollBy2(e.getAxisValue(MotionEvent.AXIS_HSCROLL) * 64 * dp, -v * 64 * dp);
        return true;
    }
    void erase(float x, float y) {
        int p = pageAt(x, y);
        if (p < 0) return;
        float rr = 14 * dp / S();
        for (int k = inks.size() - 1; k >= 0; k--) {
            Ink q = inks.get(k);
            if (q.p != p) continue;
            for (int j = 0; j < q.len; j += 2)
                if (Math.hypot(q.a[j] - loc[0], q.a[j + 1] - loc[1]) < rr + q.w / 2) { inks.remove(k); invalidate(); break; }
        }
    }
    void undo() { if (!inks.isEmpty()) { inks.remove(inks.size() - 1); invalidate(); } }
    void tap(float x, float y) {
        float s = S(), o = ox();
        for (Note t : notes)
            if (t.p < n && Math.hypot((px(t.p) + t.x) * s - sx + o - x, (py[t.p] + t.y) * s - sy - y) < 24 * dp) { editNote(t, false); return; }
        if (tool == NOTE) { int p = pageAt(x, y); if (p >= 0) editNote(new Note(p, loc[0], loc[1], ""), true); }
    }
    void editNote(Note t, boolean fresh) {
        Ui.prompt(getContext(), "Note · page " + (t.p + 1), t.t, fresh ? null : "Delete", v -> {
            if (v == null || v.trim().isEmpty()) notes.remove(t);
            else { t.t = v; if (fresh) notes.add(t); }
            invalidate();
        });
    }

    // ---- search / text ----
    void find(String q, IntConsumer done) {
        io.execute(() -> {
            ArrayList<float[]> res = new ArrayList<>();
            for (int i = 0; i < n; i++) try (PdfRenderer.Page p = pdf.openPage(i)) {
                for (PageMatchBounds m : p.searchText(q)) {
                    List<RectF> b = m.getBounds(); float[] f = new float[1 + 4 * b.size()]; f[0] = i; int k = 1;
                    for (RectF x : b) { f[k++] = x.left; f[k++] = x.top; f[k++] = x.right; f[k++] = x.bottom; }
                    res.add(f);
                }
            } catch (Exception ignored) { }
            ui.post(() -> { hits = res; hit = -1; done.accept(res.size()); nextHit(1); });
        });
    }
    void nextHit(int d) {
        if (hits.isEmpty() || n == 0) { invalidate(); return; }
        hit = (hit + d + hits.size()) % hits.size();
        float[] m = hits.get(hit); int p = (int) m[0]; float s = S();
        if (m.length > 4) { sy = (py[p] + m[2]) * s - getHeight() / 3f; sx = (px(p) + m[1]) * s - getWidth() / 3f; }
        clamp(); moved();
    }
    void pageText(Consumer<String> done) {
        int p = pageAtY(getHeight() / 2f);
        io.execute(() -> {
            StringBuilder b = new StringBuilder();
            try (PdfRenderer.Page pg = pdf.openPage(p)) { for (PdfPageTextContent t : pg.getTextContents()) b.append(t.getText()).append('\n'); } catch (Exception ignored) { }
            String s = b.toString().trim();
            ui.post(() -> done.accept(s));
        });
    }

    // ---- persistence / export ----
    JSONObject save() {
        JSONArray a = new JSONArray(), b = new JSONArray();
        for (Ink k : inks) {
            StringBuilder s = new StringBuilder();
            for (int j = 0; j < k.len; j++) s.append(Math.round(k.a[j] * 10) / 10f).append(' ');
            a.put(Ui.jo("p", k.p, "c", k.c, "w", k.w, "m", k.m, "a", s.toString().trim()));
        }
        for (Note t : notes) b.put(Ui.jo("p", t.p, "x", t.x, "y", t.y, "t", t.t));
        return Ui.jo("ink", a, "notes", b, "pos", pos(), "zoom", zoom);
    }
    void load(JSONObject o) {
        JSONArray a = o.optJSONArray("ink"), b = o.optJSONArray("notes");
        for (int i = 0; a != null && i < a.length(); i++) {
            JSONObject j = a.optJSONObject(i);
            if (j == null) continue;
            Ink k = new Ink(j.optInt("p"), j.optInt("c"), (float) j.optDouble("w", 2), j.optBoolean("m"));
            String[] v = j.optString("a").trim().split(" ");
            for (int q = 0; q + 1 < v.length; q += 2) try { k.add(Float.parseFloat(v[q]), Float.parseFloat(v[q + 1])); } catch (NumberFormatException ignored) { }
            if (k.len >= 4) inks.add(k);
        }
        for (int i = 0; b != null && i < b.length(); i++) {
            JSONObject j = b.optJSONObject(i);
            if (j != null) notes.add(new Note(j.optInt("p"), (float) j.optDouble("x"), (float) j.optDouble("y"), j.optString("t")));
        }
        want = (float) o.optDouble("pos", 0); zoom = Math.max(.5f, Math.min(8, (float) o.optDouble("zoom", 1)));
    }
    /** Writes a flattened copy: each page rasterised at ~144 dpi with ink and notes drawn as vectors on top. */
    void export(OutputStream os, Consumer<String> done) {
        ArrayList<Ink> ks = new ArrayList<>(inks); ArrayList<Note> ns = new ArrayList<>(notes);
        io.execute(() -> {
            String err = null; PdfDocument d = new PdfDocument();
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG), f = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setStyle(Paint.Style.STROKE); p.setStrokeCap(Paint.Cap.ROUND); p.setStrokeJoin(Paint.Join.ROUND); f.setTextSize(9);
            try {
                for (int i = 0; i < n; i++) {
                    PdfDocument.Page pg = d.startPage(new PdfDocument.PageInfo.Builder(Math.max(1, Math.round(pw[i])), Math.max(1, Math.round(ph[i])), i + 1).create());
                    Canvas c = pg.getCanvas();
                    float k = (float) Math.min(2, Math.sqrt(1.6e7 / Math.max(1, pw[i] * ph[i])));
                    Bitmap b = render(i, Math.round(pw[i] * k), Math.round(ph[i] * k), null);
                    if (b != null) { c.save(); c.scale(1 / k, 1 / k); c.drawBitmap(b, 0, 0, null); c.restore(); b.recycle(); }
                    for (Ink q : ks) if (q.p == i) drawInk(c, q, p);
                    for (Note t : ns) if (t.p == i) {
                        String[] ls = t.t.split("\n"); float w = 0;
                        for (String l : ls) w = Math.max(w, f.measureText(l));
                        f.setColor(0xF2FFF59D); c.drawRect(t.x, t.y, t.x + w + 6, t.y + ls.length * 11 + 5, f);
                        f.setColor(Color.BLACK);
                        for (int j = 0; j < ls.length; j++) c.drawText(ls[j], t.x + 3, t.y + 11 + j * 11, f);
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
