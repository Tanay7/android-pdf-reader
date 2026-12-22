package io.github.tanay7.reader;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.TypedValue;
import android.view.GestureDetector;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.widget.OverScroller;
import java.util.Arrays;
import java.util.HashMap;
import java.util.NavigableMap;
import java.util.TreeMap;

/**
 * The spreadsheet grid. Column letters along the top and row numbers down the side stay in place (and, if asked, the
 * first row) while the cells scroll; pinch to zoom, fling, or drag the bar on the right edge to move through a long
 * sheet; tap a cell to choose it (tap it again for its whole value), long-press to copy it; arrow keys, Page Up/Down,
 * Home and End move the choice.
 * Rows are read from the Table as they come into view; numbers sit on the right of their cells, text on the left.
 */
final class SheetView extends View {
    interface Host { void chosen(int r, int c); void open(int r, int c); void copy(int r, int c); }
    Sheets.Table t; Host host; final int[] th;
    NavigableMap<Long, String> ed = new TreeMap<>(); int edCols; boolean editable; // changes not yet saved (by SheetSave.key), the columns they reach; a row and a column to type into
    float[] w = new float[0]; double[] cx = {0}; int measured = -1; // column widths and left edges at zoom 1
    float zoom = 1; double sx, sy; int selR, selC; String query; boolean freezeTop, dragging;
    final float rh0, pad, minW, maxW, defW, thumbW;
    // text and head measure at zoom 1; tp and hp draw at the zoom; box outlines the chosen cell
    final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG), head = new Paint(Paint.ANTI_ALIAS_FLAG), tp = new Paint(Paint.ANTI_ALIAS_FLAG), hp = new Paint(Paint.ANTI_ALIAS_FLAG),
            line = new Paint(), fill = new Paint(Paint.ANTI_ALIAS_FLAG), box = new Paint(Paint.ANTI_ALIAS_FLAG);
    final RectF rect = new RectF();
    final OverScroller fling; final GestureDetector gd; final ScaleGestureDetector sg;
    float grab; // where the scroll bar was taken, from its top
    boolean tapped; // a tap was just handled: tell accessibility services

    SheetView(Context c) {
        super(c);
        th = Ui.colors(c);
        float sp = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 1, c.getResources().getDisplayMetrics()), dp = Ui.dp(c, 1);
        text.setTextSize(14 * sp); head.setTextSize(12 * sp); hp.setTextAlign(Paint.Align.CENTER);
        box.setStyle(Paint.Style.STROKE); box.setStrokeWidth(2 * dp);
        rh0 = Math.round(14 * sp * 1.9f); pad = 6 * dp; minW = 44 * dp; maxW = 300 * dp; defW = 80 * dp; thumbW = 6 * dp;
        line.setStrokeWidth(Math.max(1, dp / 2));
        fling = new OverScroller(c);
        setFocusable(true); setFocusableInTouchMode(true);
        gd = new GestureDetector(c, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onDown(MotionEvent e) { fling.forceFinished(true); return true; }
            @Override public boolean onScroll(MotionEvent a, MotionEvent b, float dx, float dy) {
                if (sg.isInProgress()) return false;
                sx += dx; sy += dy; clamp(); invalidate(); return true;
            }
            @Override public boolean onFling(MotionEvent a, MotionEvent b, float vx, float vy) {
                fling.fling((int) sx, (int) Math.min(sy, Integer.MAX_VALUE - 1), (int) -vx, (int) -vy, 0, (int) Math.min(maxX(), Integer.MAX_VALUE - 1), 0, (int) Math.min(maxY(), Integer.MAX_VALUE - 1));
                postInvalidateOnAnimation(); return true;
            }
            @Override public boolean onSingleTapUp(MotionEvent e) {
                int[] h = hit(e.getX(), e.getY());
                if (h != null && h[0] == selR && h[1] == selC && host != null) host.open(h[0], h[1]); else if (h != null) choose(h[0], h[1], false);
                tapped = true;
                return true;
            }
            @Override public void onLongPress(MotionEvent e) { int[] h = hit(e.getX(), e.getY()); if (h != null && host != null) { choose(h[0], h[1], false); host.copy(h[0], h[1]); } }
        });
        gd.setOnDoubleTapListener(null); // two quick taps are two taps: the second shows the cell's whole value
        sg = new ScaleGestureDetector(c, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override public boolean onScale(ScaleGestureDetector d) { zoomAt(d.getScaleFactor(), d.getFocusX(), d.getFocusY()); return true; }
        });
    }

    /** Shows a table from its first cell. */
    void set(Sheets.Table table) { t = table; w = new float[0]; raw = new float[0]; cx = new double[]{0}; measured = -1; sx = sy = 0; selR = selC = 0; fling.forceFinished(true); refresh(); }
    /** The table has grown (it is still being read): columns for new cells, widths from the first rows. */
    void refresh() {
        if (t == null) return;
        int cols = cols(), sample = Math.min(t.rows(), 200);
        if (cols > w.length || sample > measured) widths(cols, sample);
        clamp(); invalidate();
    }
    private float[] raw = new float[0]; // each column's widest value in the rows measured, at zoom 1 (raw.length: the columns measured)
    /** Column widths from the first sample rows: only rows and columns not measured before are measured (this runs as rows are counted). */
    private void widths(int cols, int sample) {
        int old = raw.length, done = Math.max(0, measured);
        if (cols > old) { raw = Arrays.copyOf(raw, cols); for (int c = old; c < cols; c++) raw[c] = Math.max(minW, head.measureText(colName(c)) + 2 * pad); }
        int n = raw.length;
        for (int r = 0; r < sample; r++) {
            int from = r < done ? old : 0; // a row measured before: only its new columns
            if (from >= n) { r = done - 1; continue; }
            String[] row = t.row(r);
            for (int c = from; c < Math.min(n, row.length); c++) if (!row[c].isEmpty()) raw[c] = Math.max(raw[c], text.measureText(shown(row[c])) + 2 * pad);
        }
        float[] nw = new float[cols];
        for (int c = 0; c < cols; c++) nw[c] = Math.min(maxW, sample == 0 && c < w.length ? w[c] : sample == 0 ? defW : raw[c]);
        w = nw; measured = sample;
        cx = new double[cols + 1];
        for (int c = 0; c < cols; c++) cx[c + 1] = cx[c] + w[c];
    }
    // asked for every cell (and column) drawn, in every frame: kept, as the same values stay on the screen
    private final HashMap<String, Boolean> nums = new HashMap<>(); private String[] names = new String[0];
    boolean numeric(String s) { Boolean b = nums.get(s); if (b == null) { if (nums.size() > 4096) nums.clear(); nums.put(s, b = Sheets.numeric(s)); } return b; }
    String colName(int c) { if (c >= names.length) names = Arrays.copyOf(names, Math.max(c + 1, names.length * 2)); String n = names[c]; return n != null ? n : (names[c] = Sheets.colName(c)); }
    /** A cell's text as one line: its first line (at most 600 characters: no cell is so wide, and this is measured in every frame), with "…" when there is more. */
    static String shown(String v) {
        int n = v.indexOf('\n');
        if (n < 0 && v.length() <= 600) return v;
        return n >= 0 && n <= 600 ? v.substring(0, n).replace("\r", "") + " …" : SheetActivity.cut(v, 600) + "…";
    }
    /** The column whose span holds x (both at zoom 1); edges: the nearest column. */
    static int colAt(double[] cx, double x) {
        int lo = 0, hi = cx.length - 2;
        if (hi < 0) return 0;
        while (lo < hi) { int m = (lo + hi + 1) >>> 1; if (cx[m] <= x) lo = m; else hi = m - 1; }
        return lo;
    }

    float rh() { return rh0 * zoom; }
    float hh() { return rh(); } // the letters' row
    /** Rows shown: the sheet's, those changes reach, and when it can be changed (and is all counted), one more. */
    int rows() {
        if (t == null) return 0;
        int n = ed.isEmpty() ? t.rows() : Math.max(t.rows(), SheetSave.row(ed.lastKey()) + 1);
        return editable && t.done && n < Sheets.MAX_ROWS ? n + 1 : n;
    }
    /** Columns shown: the same way. */
    int cols() { int n = Math.max(t == null ? 0 : t.cols(), edCols); return Math.max(1, editable && n < Sheets.MAX_COLS ? n + 1 : n); }
    /** Row r's cells, with its changes. */
    String[] row(int r) { return Sheets.overlay(t.row(r), ed, r); }
    String cell(int r, int c) { String[] x = row(r); return c >= 0 && c < x.length ? x[c] : ""; }
    float hw() { return (head.measureText(String.valueOf(Math.max(1, rows()))) + 2 * pad) * zoom + 4; } // the row numbers' column
    int first() { return freezeTop && t != null && rows() > 1 ? 1 : 0; } // rows from here scroll
    float top() { return hh() + (first() == 1 ? rh() : 0); }
    double maxX() { return Math.max(0, cx[cx.length - 1] * zoom - (getWidth() - hw())); }
    double maxY() { return t == null ? 0 : Math.max(0, (double) (rows() - first()) * rh() - (getHeight() - top())); }
    void clamp() { sx = Math.max(0, Math.min(sx, maxX())); sy = Math.max(0, Math.min(sy, maxY())); }
    /** The cell at a point of the view, or null in the headers. */
    int[] hit(float x, float y) {
        if (t == null || rows() == 0 || x < hw() || y < hh()) return null;
        int r = y < top() ? 0 : first() + (int) ((y - top() + sy) / rh()), c = colAt(cx, (x - hw() + sx) / zoom);
        return r < rows() ? new int[]{r, Math.min(c, cx.length - 2)} : null;
    }
    void choose(int r, int c, boolean show) {
        selR = Math.max(0, Math.min(r, Math.max(0, rows() - 1))); selC = Math.max(0, Math.min(c, cx.length - 2));
        if (show) show(selR, selC);
        if (host != null) host.chosen(selR, selC);
        invalidate();
    }
    /** Scrolls so a cell is on the screen (a cell far away: near the top left). */
    void show(int r, int c) {
        if (t == null) return;
        double x = cx[Math.min(c, cx.length - 2)] * zoom, x2 = cx[Math.min(c + 1, cx.length - 1)] * zoom, vw = getWidth() - hw();
        if (x < sx || x2 > sx + vw) sx = x2 - x > vw ? x : x - Math.max(0, (vw - (x2 - x)) / 3);
        if (r >= first()) {
            double y = (double) (r - first()) * rh(), vh = getHeight() - top();
            if (y < sy || y + rh() > sy + vh) sy = y - Math.max(0, (vh - rh()) / 3);
        }
        clamp(); invalidate();
    }
    void zoomAt(float f, float fx, float fy) {
        if (t == null) return;
        float nz = Math.max(.3f, Math.min(4f, zoom * f));
        double ux = (fx - hw() + sx) / zoom, uy = (fy - top() + sy) / zoom;
        zoom = nz;
        sx = ux * zoom - (fx - hw()); sy = uy * zoom - (fy - top());
        clamp(); invalidate();
    }
    @Override protected void onSizeChanged(int w, int h, int ow, int oh) { clamp(); } // turned, or a window resized: stay inside the sheet
    @Override public void computeScroll() { if (fling.computeScrollOffset()) { sx = fling.getCurrX(); sy = fling.getCurrY(); clamp(); postInvalidateOnAnimation(); } }

    /** The scroll bar on the right edge: {top, length} on its track, or null when the sheet fits. */
    float[] thumb() {
        double range = maxY();
        if (range <= 0) return null;
        float track = getHeight() - top(), view = track;
        return Core.thumb(track, view, (float) Math.min(range, Float.MAX_VALUE), (float) sy, Ui.dp(getContext(), 36));
    }
    @Override public boolean onTouchEvent(MotionEvent e) {
        if (t == null) return false;
        float[] th0 = thumb();
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
            dragging = th0 != null && e.getX() > getWidth() - Ui.dp(getContext(), 28) && e.getY() >= top() + th0[0] - Ui.dp(getContext(), 12) && e.getY() <= top() + th0[0] + th0[1] + Ui.dp(getContext(), 12);
            if (dragging) { grab = e.getY() - top() - th0[0]; fling.forceFinished(true); getParent().requestDisallowInterceptTouchEvent(true); invalidate(); return true; }
        }
        if (dragging) {
            if (th0 != null && e.getActionMasked() == MotionEvent.ACTION_MOVE) { sy = Core.thumbPos(getHeight() - top(), th0[1], (float) maxY(), e.getY() - top() - grab); clamp(); invalidate(); }
            if (e.getActionMasked() == MotionEvent.ACTION_UP || e.getActionMasked() == MotionEvent.ACTION_CANCEL) { dragging = false; invalidate(); }
            return true;
        }
        sg.onTouchEvent(e);
        gd.onTouchEvent(e);
        if (tapped) { tapped = false; performClick(); }
        return true;
    }
    @Override public boolean performClick() { return super.performClick(); }
    @Override public boolean onKeyDown(int k, KeyEvent e) {
        if (t == null) return super.onKeyDown(k, e);
        int page = Math.max(1, (int) ((getHeight() - top()) / rh()) - 1), r = selR, c = selC;
        switch (k) {
            case KeyEvent.KEYCODE_DPAD_UP: r--; break;
            case KeyEvent.KEYCODE_DPAD_DOWN: case KeyEvent.KEYCODE_ENTER: r++; break;
            case KeyEvent.KEYCODE_DPAD_LEFT: c--; break;
            case KeyEvent.KEYCODE_DPAD_RIGHT: case KeyEvent.KEYCODE_TAB: c++; break;
            case KeyEvent.KEYCODE_PAGE_UP: r -= page; break;
            case KeyEvent.KEYCODE_PAGE_DOWN: r += page; break;
            case KeyEvent.KEYCODE_MOVE_HOME: if (e.isCtrlPressed()) r = 0; c = 0; break;
            case KeyEvent.KEYCODE_MOVE_END: if (e.isCtrlPressed()) r = rows() - 1; c = cx.length - 2; break;
            default: return super.onKeyDown(k, e);
        }
        choose(r, c, true);
        return true;
    }

    @Override protected void onDraw(Canvas cv) {
        cv.drawColor(th[1]);
        if (t == null) return;
        int rows = rows(), cols = cx.length - 1, W = getWidth(), H = getHeight();
        float z = zoom, rh = rh(), hh = hh(), hw = hw(), top = top();
        tp.setTextSize(text.getTextSize() * z); hp.setTextSize(head.getTextSize() * z);
        int ink = th[2], faint = ink & 0xFFFFFF | 0x26000000, tint = ink & 0xFFFFFF | 0x12000000, strong = ink & 0xFFFFFF | 0x66000000, accent = th[3];
        line.setColor(faint); box.setColor(accent);
        Paint.FontMetrics fm = tp.getFontMetrics(); float base = rh / 2 - (fm.ascent + fm.descent) / 2;
        Paint.FontMetrics hm = hp.getFontMetrics(); float hb = rh / 2 - (hm.ascent + hm.descent) / 2;
        int c0 = colAt(cx, sx / z), c1 = colAt(cx, (sx + W - hw) / z);
        int f = first(), r0 = f + (int) (sy / rh), r1 = Math.min(rows - 1, f + (int) ((sy + H - top) / rh));
        String q = query == null || query.isEmpty() ? null : query;
        // the cells that scroll, then the first row when it is kept on screen
        cv.save(); cv.clipRect(hw, top, W, H);
        for (int r = r0; r <= r1; r++) drawRow(cv, r, (float) (top + (r - f) * (double) rh - sy), c0, c1, hw, rh, base, q, accent);
        cv.restore();
        if (f == 1) {
            cv.save(); cv.clipRect(hw, hh, W, top);
            fill.setColor(th[1]); cv.drawRect(hw, hh, W, top, fill);
            drawRow(cv, 0, hh, c0, c1, hw, rh, base, q, accent);
            line.setColor(strong); cv.drawLine(hw, top - 1, W, top - 1, line); line.setColor(faint);
            cv.restore();
        }
        // the column letters
        fill.setColor(th[1]); cv.drawRect(0, 0, W, hh, fill); fill.setColor(tint); cv.drawRect(0, 0, W, hh, fill);
        cv.save(); cv.clipRect(hw, 0, W, hh);
        for (int c = c0; c <= c1 && c < cols; c++) {
            float x = (float) (hw + cx[c] * z - sx), x2 = (float) (hw + cx[c + 1] * z - sx);
            if (c == selC) { fill.setColor(accent & 0xFFFFFF | 0x40000000); cv.drawRect(x, 0, x2, hh, fill); }
            hp.setColor(c == selC ? ink : ink & 0xFFFFFF | 0xB0000000);
            cv.drawText(colName(c), (x + x2) / 2, hb, hp);
            cv.drawLine(x2, 0, x2, hh, line);
        }
        cv.restore();
        // the row numbers: those that scroll, then the first row's when it is kept on screen
        fill.setColor(th[1]); cv.drawRect(0, hh, hw, H, fill); fill.setColor(tint); cv.drawRect(0, hh, hw, H, fill);
        cv.save(); cv.clipRect(0, top, hw, H);
        for (int r = r0; r <= r1; r++) rowNumber(cv, r, (float) (top + (r - f) * (double) rh - sy), hw, rh, hb, accent);
        cv.restore();
        if (f == 1) rowNumber(cv, 0, hh, hw, rh, hb, accent);
        fill.setColor(th[1]); cv.drawRect(0, 0, hw, hh, fill); fill.setColor(tint); cv.drawRect(0, 0, hw, hh, fill); // the corner
        line.setColor(strong); cv.drawLine(hw, 0, hw, H, line); cv.drawLine(0, hh, W, hh, line); line.setColor(faint);
        // the scroll bars: the one on the right can be dragged
        float[] tb = thumb();
        if (tb != null) {
            float bw = dragging ? thumbW * 2 : thumbW;
            fill.setColor(accent & 0xFFFFFF | (dragging ? 0xDD000000 : 0x88000000));
            rect.set(W - bw - 2, top + tb[0], W - 2, top + tb[0] + tb[1]); cv.drawRoundRect(rect, bw / 2, bw / 2, fill);
        }
        double mx = maxX();
        if (mx > 0) {
            float track = W - hw, len = Math.max(Ui.dp(getContext(), 36), track * track / (float) (track + mx)), x = (float) (hw + (track - len) * (sx / mx));
            fill.setColor(accent & 0xFFFFFF | 0x66000000);
            rect.set(x, H - thumbW - 2, x + len, H - 2); cv.drawRoundRect(rect, thumbW / 2, thumbW / 2, fill);
        }
    }
    private void rowNumber(Canvas cv, int r, float y, float hw, float rh, float hb, int accent) {
        int ink = th[2];
        if (r == selR) { fill.setColor(accent & 0xFFFFFF | 0x40000000); cv.drawRect(0, y, hw, y + rh, fill); }
        hp.setColor(r == selR ? ink : ink & 0xFFFFFF | 0xB0000000);
        cv.drawText(Integer.toString(r + 1), hw / 2, y + hb, hp);
        cv.drawLine(0, y + rh, hw, y + rh, line);
    }
    private void drawRow(Canvas cv, int r, float y, int c0, int c1, float hw, float rh, float base, String q, int accent) {
        String[] row = row(r);
        float z = zoom;
        boolean changed = !ed.isEmpty() && !SheetSave.inRow(ed, r).isEmpty();
        tp.setColor(th[2]);
        for (int c = c0; c <= c1 && c < cx.length - 1; c++) {
            float x = (float) (hw + cx[c] * z - sx), x2 = (float) (hw + cx[c + 1] * z - sx);
            String v = c < row.length ? row[c] : "";
            if (!v.isEmpty() && q != null && Core.scan(v, q, 0, 1) >= 0) { fill.setColor(accent & 0xFFFFFF | (r == selR && c == selC ? 0x70000000 : 0x38000000)); cv.drawRect(x, y, x2, y + rh, fill); }
            if (!v.isEmpty()) {
                String s = shown(v); float room = x2 - x - 2 * pad * z;
                boolean num = numeric(s);
                if (tp.measureText(s) > room) {
                    if (num) s = "#".repeat(Math.max(1, (int) (room / Math.max(1, tp.measureText("#"))))); // too wide for its column, as spreadsheets show it
                    else { int n = tp.breakText(s, true, Math.max(0, room - tp.measureText("…")), null); s = n <= 0 ? "" : s.substring(0, n) + "…"; }
                }
                cv.drawText(s, num ? x2 - pad * z - tp.measureText(s) : x + pad * z, y + base, tp);
            }
            cv.drawLine(x2, y, x2, y + rh, line);
            if (changed && ed.containsKey(SheetSave.key(r, c))) { float m = Math.min(rh, x2 - x) / 4; fill.setColor(accent); cv.drawRect(x2 - m, y + 1, x2 - 1, y + m, fill); } // changed, not yet saved
        }
        cv.drawLine(hw, y + rh, getWidth(), y + rh, line);
        if (r == selR && selC >= c0 && selC <= c1 && selC < cx.length - 1)
            cv.drawRect((float) (hw + cx[selC] * z - sx) + 1, y + 1, (float) (hw + cx[selC + 1] * z - sx) - 1, y + rh - 1, box);
    }
}
