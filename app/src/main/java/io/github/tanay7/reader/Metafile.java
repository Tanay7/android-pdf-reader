package io.github.tanay7.reader;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;

/**
 * Windows metafiles (EMF and WMF): the vector pictures Office keeps as the picture of an embedded object (a chart, an
 * equation), and uses for clip art and pasted drawings, played onto Android's canvas. Drawn: lines, curves, shapes,
 * paths, text, clipping, pictures. Not drawn: EMF+ records (the plain EMF records saved with them are drawn instead,
 * so a file of EMF+ records alone draws nothing), text saved as glyph numbers, and raster operations other than
 * copying (a masked picture is drawn as a copy).
 */
final class Metafile {
    private Metafile() {}

    static int i32(byte[] d, int o) { return d[o] & 255 | (d[o + 1] & 255) << 8 | (d[o + 2] & 255) << 16 | d[o + 3] << 24; }
    static int u16(byte[] d, int o) { return d[o] & 255 | (d[o + 1] & 255) << 8; }
    static int s16(byte[] d, int o) { return (short) u16(d, o); }

    static boolean emf(byte[] d) { return d != null && d.length >= 88 && i32(d, 0) == 1 && i32(d, 40) == 0x464D4520; } // " EMF"
    static boolean wmf(byte[] d) { return d != null && d.length >= 18 && (i32(d, 0) == 0x9AC6CDD7 || (u16(d, 0) == 1 || u16(d, 0) == 2) && u16(d, 2) == 9); }
    /** Whether d is an EMF or a WMF file. */
    static boolean is(byte[] d) { return emf(d) || wmf(d); }

    /** The picture's size at 96 dots an inch, {width, height}, or null if it can't be read. */
    static float[] size(byte[] d) {
        float w, h;
        if (emf(d)) {
            w = (i32(d, 32) - i32(d, 24)) * 96 / 2540f; h = (i32(d, 36) - i32(d, 28)) * 96 / 2540f; // the frame, in 0.01 mm
            if (!(w > 0 && h > 0)) { w = i32(d, 16) - i32(d, 8) + 1; h = i32(d, 20) - i32(d, 12) + 1; } // what it draws on, in pixels
        } else if (!wmf(d)) return null;
        else if (i32(d, 0) == 0x9AC6CDD7) { // a placeable header: its box and units an inch
            int inch = u16(d, 14); if (inch == 0) inch = 1440;
            w = Math.abs(s16(d, 10) - s16(d, 6)) * 96f / inch; h = Math.abs(s16(d, 12) - s16(d, 8)) * 96f / inch;
        } else { // only its window, in units of its own: at most 1000 pixels
            int[] e = window(d, 0);
            if (e == null) return null;
            w = Math.abs(e[2]); h = Math.abs(e[3]);
            float k = Math.min(1, 1000 / Math.max(w, h)); w *= k; h *= k;
        }
        return w > 0 && h > 0 && w < 1e6f && h < 1e6f ? new float[]{w, h} : null;
    }
    /** A WMF file's first window {x, y, width, height} (from the header at at), or null if it sets none. */
    static int[] window(byte[] d, int at) {
        int q = at + u16(d, at + 2) * 2, ox = 0, oy = 0;
        while (q + 6 <= d.length) {
            long sz = (i32(d, q) & 0xffffffffL) * 2; int fn = u16(d, q + 4);
            if (fn == 0 || sz < 6 || q + sz > d.length) break;
            if (fn == 0x020B && sz >= 10) { oy = s16(d, q + 6); ox = s16(d, q + 8); }
            if (fn == 0x020C && sz >= 10) return new int[]{ox, oy, s16(d, q + 8), s16(d, q + 6)};
            q += (int) sz;
        }
        return null;
    }

    /** The picture drawn on a transparent bitmap at most max pixels on its longer side, or null if it can't be read or draws nothing. */
    static Bitmap bitmap(byte[] d, int max) {
        float[] s = size(d);
        if (s == null) return null;
        float k = max / Math.max(s[0], s[1]);
        int w = Math.max(1, Math.round(s[0] * k)), h = Math.max(1, Math.round(s[1] * k));
        Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        if (draw(d, new Canvas(b), new RectF(0, 0, w, h))) return b;
        b.recycle();
        return null;
    }
    /** Plays the metafile into r on c: false if it can't be read or draws nothing (a damaged file keeps what was drawn before the damage). */
    static boolean draw(byte[] d, Canvas c, RectF r) {
        Player p = new Player(d, c, r);
        int n = c.save();
        try { c.clipRect(r); if (emf(d)) p.emf(); else if (wmf(d)) p.wmf(); }
        catch (RuntimeException e) { /* damaged */ }
        finally { c.restoreToCount(n); }
        return p.drew;
    }

    /** A pen (1), brush (2), font (3) or an object only holding its place (0). */
    private static final class Obj {
        final int kind; int style, color, hatch, weight, esc; float width, height; boolean italic, under, strike; String face; Charset cs; Bitmap pattern;
        Obj(int kind) { this.kind = kind; }
    }
    /** What the drawing commands use: GDI's device context. */
    private static final class Dc implements Cloneable {
        int map = 1, text = 0xFF000000, bk = 0xFFFFFFFF, bkMode = 2, align, fill = 1, arcDir = 1;
        float wox, woy, wex = 1, wey = 1, vox, voy, vex = 1, vey = 1, x, y;
        Matrix world = new Matrix();
        Obj pen, brush, font;
        Path clip; // in our pixels; null: none
        Dc copy() {
            try { Dc o = (Dc) clone(); o.world = new Matrix(world); o.clip = clip == null ? null : new Path(clip); return o; }
            catch (CloneNotSupportedException e) { throw new AssertionError(e); }
        }
    }

    private static final class Player {
        final byte[] d; final Canvas c; final RectF r;
        Dc dc = new Dc(); final ArrayDeque<Dc> saved = new ArrayDeque<>();
        final HashMap<Integer, Obj> handles = new HashMap<>(); final ArrayList<Obj> table = new ArrayList<>();
        final Matrix base = new Matrix(); final HashMap<String, Typeface> faces = new HashMap<>();
        boolean isEmf, drew, inPath; Path path; float ppmx = 96 / 25.4f, ppmy = 96 / 25.4f, px = 1;
        Player(byte[] d, Canvas c, RectF r) { this.d = d; this.c = c; this.r = r; }

        // ---- EMF
        void emf() {
            isEmf = true;
            int dw = i32(d, 72), dh = i32(d, 76), mw = i32(d, 80), mh = i32(d, 84);
            if (dw > 0 && dh > 0 && mw > 0 && mh > 0) { ppmx = dw / (float) mw; ppmy = dh / (float) mh; }
            float fl = i32(d, 24) * ppmx / 100, ft = i32(d, 28) * ppmy / 100, fr = i32(d, 32) * ppmx / 100, fb = i32(d, 36) * ppmy / 100;
            if (!(fr > fl && fb > ft)) { fl = i32(d, 8); ft = i32(d, 12); fr = i32(d, 16) + 1; fb = i32(d, 20) + 1; }
            if (!(fr > fl && fb > ft)) return;
            base.setRectToRect(new RectF(fl, ft, fr, fb), r, Matrix.ScaleToFit.FILL);
            px = Math.max(1, r.width() / (fr - fl));
            int q = 0;
            while (q + 8 <= d.length) {
                int ty = i32(d, q); long sz = i32(d, q + 4) & 0xffffffffL;
                if (sz < 8 || q + sz > d.length || ty == 14) break; // EOF
                record(ty, q, (int) sz);
                q += (int) sz;
            }
        }
        void record(int ty, int q, int sz) {
            int a = q + 8;
            switch (ty) {
                case 2: case 3: case 4: case 5: case 6: case 85: case 86: case 87: case 88: case 89: { // polybezier, polygon, polyline, ...to
                    boolean small = ty >= 85; int k = small ? ty - 83 : ty, n = i32(d, a + 16);
                    float[] p = pts(a + 20, n, small, q + sz);
                    if (k == 5 || k == 6) { to(p, n, k == 5); break; }
                    Path s = new Path();
                    if (k == 2) bezier(s, p, n, true); else poly(s, p, 0, n, k == 3);
                    s.transform(m()); draw(s, k == 3, true);
                    break;
                }
                case 7: case 8: case 90: case 91: { // polypolyline, polypolygon
                    boolean small = ty >= 90, closed = ty == 8 || ty == 91; int polys = i32(d, a + 16), total = i32(d, a + 20);
                    if (polys < 0 || polys > (q + sz - a - 24) / 4) break;
                    float[] p = pts(a + 24 + polys * 4, total, small, q + sz);
                    Path s = new Path(); int at = 0;
                    for (int i = 0; i < polys; i++) { int n = i32(d, a + 24 + i * 4); if (n < 0 || at + n > total) break; poly(s, p, at, n, closed); at += n; }
                    s.transform(m()); draw(s, closed, true);
                    break;
                }
                case 9: dc.wex = i32(d, a); dc.wey = i32(d, a + 4); break;
                case 10: dc.wox = i32(d, a); dc.woy = i32(d, a + 4); break;
                case 11: dc.vex = i32(d, a); dc.vey = i32(d, a + 4); break;
                case 12: dc.vox = i32(d, a); dc.voy = i32(d, a + 4); break;
                case 17: dc.map = i32(d, a); break;
                case 18: dc.bkMode = i32(d, a); break;
                case 19: dc.fill = i32(d, a); break;
                case 22: dc.align = i32(d, a); break;
                case 24: dc.text = rgb(i32(d, a)); break;
                case 25: dc.bk = rgb(i32(d, a)); break;
                case 27: moveTo(i32(d, a), i32(d, a + 4)); break;
                case 29: case 30: clipRect(i32(d, a), i32(d, a + 4), i32(d, a + 8), i32(d, a + 12), ty == 30); break;
                case 31: case 32: { // scale the viewport's or window's extents
                    int xn = i32(d, a), xd = i32(d, a + 4), yn = i32(d, a + 8), yd = i32(d, a + 12);
                    if (xd == 0 || yd == 0) break;
                    if (ty == 31) { dc.vex = dc.vex * xn / xd; dc.vey = dc.vey * yn / yd; } else { dc.wex = dc.wex * xn / xd; dc.wey = dc.wey * yn / yd; }
                    break;
                }
                case 33: save(); break;
                case 34: restore(i32(d, a)); break;
                case 35: dc.world = xform(a); break;
                case 36: {
                    int mode = i32(d, a + 24);
                    if (mode == 1) dc.world.reset();
                    else if (mode == 2) dc.world.preConcat(xform(a));
                    else if (mode == 3) dc.world.postConcat(xform(a));
                    else if (mode == 4) dc.world = xform(a);
                    break;
                }
                case 37: { int i = i32(d, a); select(i < 0 ? stock(i & 0x7FFFFFFF) : handles.get(i)); break; }
                case 38: { Obj o = new Obj(1); o.style = i32(d, a + 4); o.width = i32(d, a + 8); o.color = rgb(i32(d, a + 16)); handles.put(i32(d, a), o); break; }
                case 95: { Obj o = new Obj(1); o.style = i32(d, a + 20); o.width = i32(d, a + 24); o.color = i32(d, a + 28) == 1 ? 0 : rgb(i32(d, a + 32)); if (i32(d, a + 28) == 1) o.style = 5; handles.put(i32(d, a), o); break; }
                case 39: { Obj o = new Obj(2); o.style = i32(d, a + 4); o.color = rgb(i32(d, a + 8)); o.hatch = i32(d, a + 12); handles.put(i32(d, a), o); break; }
                case 93: case 94: { // a brush of a picture
                    Obj o = new Obj(2); o.style = 5;
                    o.pattern = dib(q + i32(d, a + 8), i32(d, a + 12), q + i32(d, a + 16), i32(d, a + 20));
                    handles.put(i32(d, a), o); break;
                }
                case 40: handles.remove(i32(d, a)); break;
                case 42: case 43: { Path s = new Path(); RectF o = box(i32(d, a), i32(d, a + 4), i32(d, a + 8), i32(d, a + 12)); if (ty == 42) s.addOval(o, Path.Direction.CW); else s.addRect(o, Path.Direction.CW); s.transform(m()); draw(s, true, true); break; }
                case 44: { Path s = new Path(); s.addRoundRect(box(i32(d, a), i32(d, a + 4), i32(d, a + 8), i32(d, a + 12)), i32(d, a + 16) / 2f, i32(d, a + 20) / 2f, Path.Direction.CW); s.transform(m()); draw(s, true, true); break; }
                case 45: case 46: case 47: case 55: { // arc, chord, pie, arc to
                    Path s = arc(i32(d, a), i32(d, a + 4), i32(d, a + 8), i32(d, a + 12), i32(d, a + 16), i32(d, a + 20), i32(d, a + 24), i32(d, a + 28), ty == 46 ? 1 : ty == 47 ? 2 : 0);
                    if (ty == 55) { lineTo(s); break; }
                    s.transform(m()); draw(s, ty != 45, true);
                    break;
                }
                case 54: lineTo(i32(d, a), i32(d, a + 4)); break;
                case 57: dc.arcDir = i32(d, a); break;
                case 59: inPath = true; path = new Path(); break;
                case 60: inPath = false; break;
                case 61: if (path != null) path.close(); break;
                case 62: case 63: case 64: if (path != null && !inPath) { paint(path, ty != 64, ty != 62); path = null; } break;
                case 67: if (path != null && !inPath) { dc.clip = combine(dc.clip, path, i32(d, a)); path = null; } break;
                case 68: inPath = false; path = null; break;
                case 71: case 74: { // fill a region: with a brush of its own, or the selected one
                    int cb = i32(d, a + 16), at = ty == 71 ? a + 24 : a + 20;
                    Path s = region(at, cb); if (s == null) break;
                    s.transform(m());
                    Obj keep = dc.brush; if (ty == 71) { Obj b = handles.get(i32(d, a + 20)); if (b != null) dc.brush = b; }
                    draw(s, true, false); dc.brush = keep;
                    break;
                }
                case 75: { // a clipping region, in device units
                    int cb = i32(d, a), mode = i32(d, a + 4);
                    if (mode == 5 && cb == 0) { dc.clip = null; break; }
                    Path s = region(a + 8, cb); if (s == null) break;
                    s.transform(base); dc.clip = combine(dc.clip, s, mode);
                    break;
                }
                case 76: case 77: case 114: case 116: { // bitblt, stretchblt, alphablend, transparentblt
                    int x = i32(d, a + 16), y = i32(d, a + 20), cx = i32(d, a + 24), cy = i32(d, a + 28), rop = i32(d, a + 32), xs = i32(d, a + 36), ys = i32(d, a + 40);
                    int cbBmi = i32(d, a + 80), off = i32(d, a + 76);
                    if (cbBmi == 0 || ty == 76 && off == 0) { fill(x, y, cx, cy, rop); break; }
                    Bitmap b = dib(q + off, cbBmi, q + i32(d, a + 84), i32(d, a + 88));
                    int cxs = ty == 76 ? cx : i32(d, a + 92), cys = ty == 76 ? cy : i32(d, a + 96);
                    blit(b, xs, ys, cxs, cys, x, y, cx, cy, false);
                    break;
                }
                case 80: case 81: { // setdibitstodevice, stretchdibits
                    int x = i32(d, a + 16), y = i32(d, a + 20), xs = i32(d, a + 24), ys = i32(d, a + 28), cxs = i32(d, a + 32), cys = i32(d, a + 36);
                    Bitmap b = dib(q + i32(d, a + 40), i32(d, a + 44), q + i32(d, a + 48), i32(d, a + 52));
                    if (ty == 81 && i32(d, a + 60) == 0x00AA0029) break; // NOP
                    blit(b, xs, ys, cxs, cys, x, y, ty == 81 ? i32(d, a + 64) : cxs, ty == 81 ? i32(d, a + 68) : cys, true);
                    break;
                }
                case 82: { // a font: LOGFONTW
                    int f = a + 4; Obj o = new Obj(3);
                    o.height = i32(d, f); o.esc = i32(d, f + 8); o.weight = i32(d, f + 16); o.italic = d[f + 20] != 0; o.under = d[f + 21] != 0; o.strike = d[f + 22] != 0;
                    o.cs = charset(d[f + 23] & 255);
                    StringBuilder n = new StringBuilder();
                    for (int i = 0; i < 32 && f + 28 + i * 2 + 1 < q + sz; i++) { char ch = (char) u16(d, f + 28 + i * 2); if (ch == 0) break; n.append(ch); }
                    o.face = n.toString(); handles.put(i32(d, a), o);
                    break;
                }
                case 83: case 84: { // text: EMRTEXT
                    int t = a + 28, n = i32(d, t + 8), os = i32(d, t + 12), opts = i32(d, t + 16), odx = i32(d, t + 36);
                    if (n <= 0 || os <= 0 || q + os + (long) n * (ty == 84 ? 2 : 1) > q + sz || (opts & 0x10) != 0) { if (n == 0) opaque(t + 20, opts); break; } // glyph numbers: not drawn
                    String s = ty == 84 ? new String(d, q + os, n * 2, StandardCharsets.UTF_16LE) : new String(d, q + os, n, cs());
                    float adv = 0;
                    if (odx > 0 && q + odx + (long) n * 4 <= q + sz) for (int i = 0; i < n; i++) adv += i32(d, q + odx + i * ((opts & 0x2000) != 0 ? 8 : 4));
                    text(i32(d, t), i32(d, t + 4), s, opts, t + 20, adv);
                    break;
                }
                case 108: { // small text
                    int x = i32(d, a), y = i32(d, a + 4), n = i32(d, a + 8), opts = i32(d, a + 12), at = a + 28 + ((opts & 0x100) != 0 ? 0 : 16);
                    boolean bytes = (opts & 0x200) != 0;
                    if (n <= 0 || at + (long) n * (bytes ? 1 : 2) > q + sz || (opts & 0x10) != 0) break;
                    text(x, y, bytes ? new String(d, at, n, cs()) : new String(d, at, n * 2, StandardCharsets.UTF_16LE), opts & ~6, -1, 0);
                    break;
                }
                default: // the rest changes nothing drawn here
            }
        }
        Matrix xform(int a) {
            Matrix x = new Matrix();
            x.setValues(new float[]{f32(a), f32(a + 8), f32(a + 16), f32(a + 4), f32(a + 12), f32(a + 20), 0, 0, 1});
            return x;
        }
        float f32(int o) { return Float.intBitsToFloat(i32(d, o)); }

        // ---- WMF
        void wmf() {
            int h = i32(d, 0) == 0x9AC6CDD7 ? 22 : 0;
            if (h == 22) { dc.wox = s16(d, 6); dc.woy = s16(d, 8); dc.wex = s16(d, 10) - s16(d, 6); dc.wey = s16(d, 12) - s16(d, 8); }
            else { int[] w = window(d, 0); if (w == null) return; dc.wox = w[0]; dc.woy = w[1]; dc.wex = w[2]; dc.wey = w[3]; }
            float[] s = size(d);
            if (s != null) px = Math.max(1, r.width() / s[0]);
            int q = h + u16(d, h + 2) * 2;
            while (q + 6 <= d.length) {
                long sz = (i32(d, q) & 0xffffffffL) * 2; int fn = u16(d, q + 4);
                if (fn == 0 || sz < 6 || q + sz > d.length) break;
                wmfRecord(fn, q, (int) sz);
                q += (int) sz;
            }
        }
        void wmfRecord(int fn, int q, int sz) {
            int a = q + 6, end = q + sz;
            switch (fn) {
                case 0x0103: dc.map = u16(d, a); break;
                case 0x020B: dc.woy = s16(d, a); dc.wox = s16(d, a + 2); break;
                case 0x020C: dc.wey = s16(d, a); dc.wex = s16(d, a + 2); break;
                case 0x020F: dc.woy += s16(d, a); dc.wox += s16(d, a + 2); break;
                case 0x0410: { int yd = s16(d, a), yn = s16(d, a + 2), xd = s16(d, a + 4), xn = s16(d, a + 6); if (xd != 0 && yd != 0) { dc.wex = dc.wex * xn / xd; dc.wey = dc.wey * yn / yd; } break; }
                case 0x0201: dc.bk = rgb(i32(d, a)); break;
                case 0x0102: dc.bkMode = u16(d, a); break;
                case 0x0106: dc.fill = u16(d, a); break;
                case 0x0209: dc.text = rgb(i32(d, a)); break;
                case 0x012E: dc.align = u16(d, a); break;
                case 0x001E: save(); break;
                case 0x0127: restore(s16(d, a)); break;
                case 0x012D: { int i = u16(d, a); if (i < table.size()) select(table.get(i)); break; }
                case 0x01F0: { int i = u16(d, a); if (i < table.size()) table.set(i, null); break; }
                case 0x02FA: { Obj o = new Obj(1); o.style = u16(d, a); o.width = s16(d, a + 2); o.color = rgb(i32(d, a + 6)); add(o); break; }
                case 0x02FC: { Obj o = new Obj(2); o.style = u16(d, a); o.color = rgb(i32(d, a + 2)); o.hatch = u16(d, a + 6); add(o); break; }
                case 0x0142: { Obj o = new Obj(2); o.style = 5; o.pattern = packed(a + 4, end); add(o); break; }
                case 0x01F9: { Obj o = new Obj(2); o.color = 0xFF808080; add(o); break; } // a pattern of an old kind of bitmap: grey
                case 0x02FB: {
                    Obj o = new Obj(3);
                    o.height = s16(d, a); o.esc = s16(d, a + 4); o.weight = s16(d, a + 8); o.italic = d[a + 10] != 0; o.under = d[a + 11] != 0; o.strike = d[a + 12] != 0;
                    o.cs = charset(d[a + 13] & 255);
                    int n = 0; while (n < 32 && a + 18 + n < end && d[a + 18 + n] != 0) n++;
                    o.face = new String(d, a + 18, n, o.cs); add(o);
                    break;
                }
                case 0x00F7: case 0x06FF: add(new Obj(0)); break; // a palette or a region: holds its place in the table
                case 0x0324: case 0x0325: { int n = s16(d, a); Path s = new Path(); poly(s, pts(a + 2, n, true, end), 0, n, fn == 0x0324); s.transform(m()); draw(s, fn == 0x0324, true); break; }
                case 0x0538: {
                    int polys = u16(d, a), at = a + 2 + polys * 2, total = 0;
                    for (int i = 0; i < polys; i++) total += u16(d, a + 2 + i * 2);
                    float[] p = pts(at, total, true, end); Path s = new Path(); int k = 0;
                    for (int i = 0; i < polys; i++) { int n = u16(d, a + 2 + i * 2); poly(s, p, k, n, true); k += n; }
                    s.transform(m()); draw(s, true, true);
                    break;
                }
                case 0x0418: case 0x041B: { Path s = new Path(); RectF o = box(s16(d, a + 6), s16(d, a + 4), s16(d, a + 2), s16(d, a)); if (fn == 0x0418) s.addOval(o, Path.Direction.CW); else s.addRect(o, Path.Direction.CW); s.transform(m()); draw(s, true, true); break; }
                case 0x061C: { Path s = new Path(); s.addRoundRect(box(s16(d, a + 10), s16(d, a + 8), s16(d, a + 6), s16(d, a + 4)), s16(d, a + 2) / 2f, s16(d, a) / 2f, Path.Direction.CW); s.transform(m()); draw(s, true, true); break; }
                case 0x0817: case 0x081A: case 0x0830: {
                    Path s = arc(s16(d, a + 14), s16(d, a + 12), s16(d, a + 10), s16(d, a + 8), s16(d, a + 6), s16(d, a + 4), s16(d, a + 2), s16(d, a), fn == 0x0830 ? 1 : fn == 0x081A ? 2 : 0);
                    s.transform(m()); draw(s, fn != 0x0817, true);
                    break;
                }
                case 0x0214: moveTo(s16(d, a + 2), s16(d, a)); break;
                case 0x0213: lineTo(s16(d, a + 2), s16(d, a)); break;
                case 0x0521: { int n = s16(d, a), at = a + 2 + ((n + 1) & ~1); if (n > 0 && at + 4 <= end) text(s16(d, at + 2), s16(d, at), new String(d, a + 2, n, cs()), 0, -1, 0); break; }
                case 0x0A32: {
                    int y = s16(d, a), x = s16(d, a + 2), n = s16(d, a + 4), opts = u16(d, a + 6), at = a + 8;
                    int rect = (opts & 6) != 0 ? at : -1; if (rect >= 0) at += 8;
                    if (n <= 0 || at + n > end) { if (rect >= 0) opaque16(rect, opts); break; }
                    float adv = 0; int dx = at + ((n + 1) & ~1);
                    if (dx + n * 2 <= end) for (int i = 0; i < n; i++) adv += s16(d, dx + i * 2);
                    text16(x, y, new String(d, at, n, cs()), opts, rect, adv);
                    break;
                }
                case 0x0415: case 0x0416: clipRect(s16(d, a + 6), s16(d, a + 4), s16(d, a + 2), s16(d, a), fn == 0x0416); break;
                case 0x0940: case 0x0B41: { // dibbitblt, dibstretchblt
                    boolean stretch = fn == 0x0B41, pic = sz > ((fn >> 8) + 3) * 2; int rop = i32(d, a), k = a + 4;
                    int ch = stretch ? s16(d, k) : 0, cw = stretch ? s16(d, k + 2) : 0; if (stretch) k += 4;
                    int ys = s16(d, k), xs = s16(d, k + 2); k += pic ? 4 : 6;
                    int h = s16(d, k), w = s16(d, k + 2), y = s16(d, k + 4), x = s16(d, k + 6);
                    if (!stretch) { ch = h; cw = w; }
                    if (!pic) { fill(x, y, w, h, rop); break; }
                    blit(packed(k + 8, end), xs, ys, cw, ch, x, y, w, h, false);
                    break;
                }
                case 0x0F43: { // stretchdib
                    int ch = s16(d, a + 6), cw = s16(d, a + 8), ys = s16(d, a + 10), xs = s16(d, a + 12), h = s16(d, a + 14), w = s16(d, a + 16), y = s16(d, a + 18), x = s16(d, a + 20);
                    blit(packed(a + 22, end), xs, ys, cw, ch, x, y, w, h, true);
                    break;
                }
                case 0x0D33: { // setdibtodev
                    int ys = s16(d, a + 6), xs = s16(d, a + 8), h = s16(d, a + 10), w = s16(d, a + 12), y = s16(d, a + 14), x = s16(d, a + 16);
                    blit(packed(a + 18, end), xs, ys, w, h, x, y, w, h, true);
                    break;
                }
                default:
            }
        }
        void add(Obj o) { int i = table.indexOf(null); if (i < 0) table.add(o); else table.set(i, o); }

        // ---- the state
        Matrix m() {
            Matrix m = new Matrix(dc.world);
            float wex = dc.wex == 0 ? 1 : dc.wex, wey = dc.wey == 0 ? 1 : dc.wey;
            if (!isEmf) { // a WMF's window is the picture
                m.postTranslate(-dc.wox, -dc.woy); m.postScale(r.width() / wex, r.height() / wey); m.postTranslate(r.left, r.top);
                return m;
            }
            float sx, sy;
            switch (dc.map) {
                case 7: case 8: {
                    sx = dc.vex / wex; sy = dc.vey / wey;
                    if (dc.map == 7) { float k = Math.min(Math.abs(sx), Math.abs(sy)); sx = Math.copySign(k, sx); sy = Math.copySign(k, sy); }
                    break;
                }
                case 2: sx = ppmx * .1f; sy = -ppmy * .1f; break;
                case 3: sx = ppmx * .01f; sy = -ppmy * .01f; break;
                case 4: sx = ppmx * .254f; sy = -ppmy * .254f; break;
                case 5: sx = ppmx * .0254f; sy = -ppmy * .0254f; break;
                case 6: sx = ppmx * 25.4f / 1440; sy = -ppmy * 25.4f / 1440; break;
                default: sx = 1; sy = 1;
            }
            m.postTranslate(-dc.wox, -dc.woy); m.postScale(sx, sy); m.postTranslate(dc.vox, dc.voy);
            m.postConcat(base);
            return m;
        }
        void save() { saved.push(dc.copy()); }
        void restore(int n) {
            if (n >= 0) return; // only steps back are used
            for (int i = 0; i < -n - 1 && saved.size() > 1; i++) saved.pop();
            if (!saved.isEmpty()) dc = saved.pop();
        }
        void select(Obj o) { if (o == null) return; if (o.kind == 1) dc.pen = o; else if (o.kind == 2) dc.brush = o; else if (o.kind == 3) dc.font = o; }
        static Obj stock(int i) {
            if (i <= 5) { Obj o = new Obj(2); o.style = i == 5 ? 1 : 0; o.color = new int[]{0xFFFFFFFF, 0xFFC0C0C0, 0xFF808080, 0xFF404040, 0xFF000000, 0}[i]; return o; }
            if (i <= 8) { Obj o = new Obj(1); o.style = i == 8 ? 5 : 0; o.color = i == 6 ? 0xFFFFFFFF : 0xFF000000; return o; }
            if (i >= 10 && i <= 17 && i != 15) { Obj o = new Obj(3); o.face = i == 10 || i == 11 || i == 16 ? "monospace" : "sans-serif"; o.cs = StandardCharsets.ISO_8859_1; return o; }
            return null;
        }
        static int rgb(int c) { return 0xFF000000 | (c & 0xFF) << 16 | c & 0xFF00 | c >> 16 & 0xFF; }
        Charset cs() { return dc.font != null && dc.font.cs != null ? dc.font.cs : charset(0); }
        static Charset charset(int k) {
            String n;
            switch (k) {
                case 2: return StandardCharsets.ISO_8859_1; // a symbol font: its codes, as they are
                case 128: n = "Shift_JIS"; break; case 129: n = "x-windows-949"; break; case 134: n = "GBK"; break; case 136: n = "Big5"; break;
                case 161: n = "windows-1253"; break; case 162: n = "windows-1254"; break; case 177: n = "windows-1255"; break; case 178: n = "windows-1256"; break;
                case 186: n = "windows-1257"; break; case 204: n = "windows-1251"; break; case 238: n = "windows-1250"; break; case 222: n = "x-windows-874"; break;
                default: n = "windows-1252";
            }
            try { return Charset.forName(n); } catch (RuntimeException e) { return StandardCharsets.ISO_8859_1; }
        }

        // ---- shapes
        float[] pts(int at, int n, boolean small, int end) {
            if (n < 0 || n > (end - at) / (small ? 4 : 8)) throw new IllegalStateException("damaged");
            float[] p = new float[n * 2];
            for (int i = 0; i < n * 2; i++) p[i] = small ? s16(d, at + i * 2) : i32(d, at + i * 4);
            return p;
        }
        static void poly(Path s, float[] p, int from, int n, boolean close) {
            for (int i = 0; i < n; i++) { float x = p[(from + i) * 2], y = p[(from + i) * 2 + 1]; if (i == 0) s.moveTo(x, y); else s.lineTo(x, y); }
            if (close && n > 1) s.close();
        }
        static void bezier(Path s, float[] p, int n, boolean move) {
            int i = 0;
            if (move && n > 0) { s.moveTo(p[0], p[1]); i = 1; }
            for (; i + 2 < n; i += 3) s.cubicTo(p[i * 2], p[i * 2 + 1], p[i * 2 + 2], p[i * 2 + 3], p[i * 2 + 4], p[i * 2 + 5]);
        }
        /** Lines or curves on from the current position (polylineto, polybezierto). */
        void to(float[] p, int n, boolean curve) {
            if (n == 0) return;
            Matrix m = m(); float[] from = {dc.x, dc.y}, t = p.clone(); m.mapPoints(from); m.mapPoints(t);
            dc.x = p[n * 2 - 2]; dc.y = p[n * 2 - 1];
            boolean into = inPath && path != null; Path s = into ? path : new Path();
            if (!into || s.isEmpty()) s.moveTo(from[0], from[1]);
            if (curve) bezier(s, t, n, false); else for (int i = 0; i < n; i++) s.lineTo(t[i * 2], t[i * 2 + 1]);
            if (!into) paint(s, false, true);
        }
        void moveTo(float x, float y) {
            dc.x = x; dc.y = y;
            if (inPath && path != null) { float[] p = {x, y}; m().mapPoints(p); path.moveTo(p[0], p[1]); }
        }
        void lineTo(float x, float y) {
            float[] p = {dc.x, dc.y, x, y}; m().mapPoints(p);
            dc.x = x; dc.y = y;
            if (inPath && path != null) { path.lineTo(p[2], p[3]); return; }
            Path s = new Path(); s.moveTo(p[0], p[1]); s.lineTo(p[2], p[3]);
            draw(s, false, true);
        }
        /** An arc to: a line to the arc's start, then the arc (the current position moves to its end). */
        void lineTo(Path arc) {
            float[] e = new float[2]; android.graphics.PathMeasure pm = new android.graphics.PathMeasure(arc, false);
            float[] st = new float[2]; pm.getPosTan(0, st, null); pm.getPosTan(pm.getLength(), e, null);
            Path s = new Path(); s.moveTo(dc.x, dc.y); s.lineTo(st[0], st[1]); s.addPath(arc);
            dc.x = e[0]; dc.y = e[1];
            s.transform(m());
            if (inPath && path != null) path.addPath(s); else draw(s, false, true);
        }
        static RectF box(float l, float t, float r, float b) { return new RectF(Math.min(l, r), Math.min(t, b), Math.max(l, r), Math.max(t, b)); }
        /** An arc of the ellipse in a box, from the ray through one point to the ray through another; a chord (1) or pie (2) closes it. */
        Path arc(float l, float t, float rr, float b, float xs, float ys, float xe, float ye, int kind) {
            RectF o = box(l, t, rr, b); Path s = new Path();
            float cx = o.centerX(), cy = o.centerY(), rx = Math.max(o.width() / 2, 1e-3f), ry = Math.max(o.height() / 2, 1e-3f);
            float a1 = (float) Math.toDegrees(Math.atan2((ys - cy) / ry, (xs - cx) / rx)), a2 = (float) Math.toDegrees(Math.atan2((ye - cy) / ry, (xe - cx) / rx));
            float sweep = a2 - a1;
            if (dc.arcDir == 2) { while (sweep <= 0) sweep += 360; } else { while (sweep >= 0) sweep -= 360; }
            if (kind == 2) s.moveTo(cx, cy);
            if (Math.abs(sweep) >= 359.99f) s.addOval(o, Path.Direction.CW); else s.arcTo(o, a1, sweep, kind != 2);
            if (kind != 0) s.close();
            return s;
        }
        Path region(int at, int cb) {
            if (cb < 32 || at + cb > d.length) return null;
            int n = i32(d, at + 8);
            if (n < 0 || n > (cb - 32) / 16) return null;
            Path s = new Path();
            for (int i = 0; i < n; i++) { int k = at + 32 + i * 16; s.addRect(box(i32(d, k), i32(d, k + 4), i32(d, k + 8), i32(d, k + 12)), Path.Direction.CW); }
            return s;
        }
        void clipRect(float l, float t, float rr, float b, boolean intersect) {
            Path s = new Path(); s.addRect(box(l, t, rr, b), Path.Direction.CW); s.transform(m());
            dc.clip = combine(dc.clip, s, intersect ? 1 : 4);
        }
        /** Clip regions combined as GDI's modes say: 1 and, 2 or, 3 xor, 4 difference, 5 copy. */
        Path combine(Path old, Path p, int mode) {
            if (mode == 5) return new Path(p);
            Path all = old;
            if (all == null) { all = new Path(); RectF k = new RectF(r); k.inset(-r.width(), -r.height()); all.addRect(k, Path.Direction.CW); }
            Path out = new Path();
            out.op(all, p, mode == 1 ? Path.Op.INTERSECT : mode == 2 ? Path.Op.UNION : mode == 3 ? Path.Op.XOR : Path.Op.DIFFERENCE);
            return out;
        }

        // ---- drawing
        void draw(Path p, boolean fill, boolean stroke) {
            if (inPath && path != null) { path.addPath(p); return; }
            paint(p, fill, stroke);
        }
        void paint(Path p, boolean fill, boolean stroke) {
            Paint f = fill ? brush() : null, s = stroke ? pen() : null;
            if (f == null && s == null) return;
            int n = clip();
            if (f != null) { p.setFillType(dc.fill == 2 ? Path.FillType.WINDING : Path.FillType.EVEN_ODD); c.drawPath(p, f); }
            if (s != null) c.drawPath(p, s);
            c.restoreToCount(n); drew = true;
        }
        int clip() { int n = c.save(); if (dc.clip != null) c.clipPath(dc.clip); return n; }
        Paint pen() {
            Obj o = dc.pen; int st = o == null ? 0 : o.style;
            if ((st & 15) == 5) return null; // a null pen
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG); p.setStyle(Paint.Style.STROKE);
            p.setColor(o == null ? 0xFF000000 : o.color);
            float w = o == null || o.width <= 0 ? 0 : m().mapRadius(o.width), u = Math.max(w, px);
            p.setStrokeWidth(u);
            int cap = st & 0xF00, join = st & 0xF000;
            p.setStrokeCap(cap == 0x100 ? Paint.Cap.SQUARE : cap == 0x200 ? Paint.Cap.BUTT : Paint.Cap.ROUND);
            p.setStrokeJoin(join == 0x1000 ? Paint.Join.BEVEL : join == 0x2000 ? Paint.Join.MITER : Paint.Join.ROUND);
            boolean thin = w <= px * 1.5f; float k = thin ? px : u;
            float[] dash;
            switch (st & 15) {
                case 1: dash = thin ? new float[]{18, 6} : new float[]{3, 1}; break;
                case 2: dash = thin ? new float[]{3, 3} : new float[]{1, 1}; break;
                case 3: dash = thin ? new float[]{9, 6, 3, 6} : new float[]{3, 1, 1, 1}; break;
                case 4: dash = thin ? new float[]{9, 3, 3, 3, 3, 3} : new float[]{3, 1, 1, 1, 1, 1}; break;
                default: dash = null;
            }
            if (dash != null) { for (int i = 0; i < dash.length; i++) dash[i] *= k; p.setPathEffect(new DashPathEffect(dash, 0)); p.setStrokeCap(Paint.Cap.BUTT); }
            return p;
        }
        Paint brush() {
            Obj o = dc.brush;
            if (o == null) return solid(0xFFFFFFFF);
            switch (o.style) {
                case 1: return null; // a null brush
                case 2: { // hatched
                    int[] a = new int[64]; int bg = dc.bkMode == 2 ? dc.bk : 0;
                    for (int y = 0; y < 8; y++) for (int x = 0; x < 8; x++) {
                        int h = o.hatch; boolean on = h == 0 ? y == 4 : h == 1 ? x == 4 : h == 2 ? x == y : h == 3 ? x == 7 - y : h == 4 ? x == 4 || y == 4 : x == y || x == 7 - y;
                        a[y * 8 + x] = on ? o.color : bg;
                    }
                    return shader(Bitmap.createBitmap(a, 8, 8, Bitmap.Config.ARGB_8888));
                }
                case 3: case 5: case 6: return o.pattern != null ? shader(o.pattern) : solid(0xFF808080);
                default: return solid(o.color);
            }
        }
        Paint shader(Bitmap b) {
            Paint p = new Paint(); BitmapShader s = new BitmapShader(b, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT);
            Matrix lm = new Matrix(); lm.setScale(px, px); s.setLocalMatrix(lm); p.setShader(s);
            return p;
        }
        static Paint solid(int color) { Paint p = new Paint(Paint.ANTI_ALIAS_FLAG); p.setColor(color); return p; }
        /** A box filled without a picture: with the brush (PATCOPY), black or white. */
        void fill(int x, int y, int cx, int cy, int rop) {
            Path s = new Path(); s.addRect(box(x, y, x + cx, y + cy), Path.Direction.CW); s.transform(m());
            if (rop == 0x00000042 || rop == 0x00FF0062) { int n = clip(); c.drawPath(s, solid(rop == 0x42 ? 0xFF000000 : 0xFFFFFFFF)); c.restoreToCount(n); drew = true; }
            else if (rop == 0x00F00021) paint(s, true, false);
        }

        // ---- pictures
        /** A DIB: its BITMAPINFO and bits, decoded with a .bmp file's header put before them. */
        Bitmap dib(int bmi, int cbBmi, int bits, int cbBits) {
            if (cbBmi < 12 || cbBits <= 0 || bmi < 0 || bits < 0 || bmi + (long) cbBmi > d.length || bits + (long) cbBits > d.length) return null;
            byte[] f = new byte[14 + cbBmi + cbBits];
            f[0] = 'B'; f[1] = 'M'; put32(f, 2, f.length); put32(f, 10, 14 + cbBmi);
            System.arraycopy(d, bmi, f, 14, cbBmi); System.arraycopy(d, bits, f, 14 + cbBmi, cbBits);
            BitmapFactory.Options o = new BitmapFactory.Options(); o.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(f, 0, f.length, o);
            if (o.outWidth <= 0 || o.outHeight <= 0) return null;
            int sample = 1; while (Math.max(o.outWidth, o.outHeight) / sample > 4096) sample *= 2;
            o = new BitmapFactory.Options(); o.inSampleSize = sample;
            try { return BitmapFactory.decodeByteArray(f, 0, f.length, o); } catch (OutOfMemoryError e) { return null; }
        }
        /** A DIB stored whole (WMF): its header and colours, then its bits. */
        Bitmap packed(int at, int end) {
            if (at + 40 > end) return null;
            int hs = i32(d, at); if (hs < 12 || at + hs > end) return null;
            int bits = hs == 12 ? u16(d, at + 10) : u16(d, at + 14), comp = hs >= 20 ? i32(d, at + 16) : 0, used = hs >= 36 ? i32(d, at + 32) : 0;
            int colours = used > 0 && used <= 256 ? used : bits > 0 && bits <= 8 ? 1 << bits : 0;
            int bmi = hs + colours * (hs == 12 ? 3 : 4) + (comp == 3 && hs == 40 ? 12 : 0);
            return at + bmi < end ? dib(at, bmi, at + bmi, end - at - bmi) : null;
        }
        static void put32(byte[] b, int o, int v) { b[o] = (byte) v; b[o + 1] = (byte) (v >> 8); b[o + 2] = (byte) (v >> 16); b[o + 3] = (byte) (v >> 24); }
        /** Part (xs, ys, cxs, cys) of a picture drawn into a box; up: the source's rows are counted from its bottom (a DIB's own). */
        void blit(Bitmap b, int xs, int ys, int cxs, int cys, int x, int y, int cx, int cy, boolean up) {
            if (b == null || cxs == 0 || cys == 0 || cx == 0 || cy == 0) return;
            if (up && b.getHeight() > 0) ys = Math.max(0, b.getHeight() - ys - Math.abs(cys));
            Matrix t = new Matrix(); t.setTranslate(-xs, -ys); t.postScale(cx / (float) cxs, cy / (float) cys); t.postTranslate(x, y); t.postConcat(m());
            Path s = new Path(); s.addRect(box(x, y, x + cx, y + cy), Path.Direction.CW); s.transform(m());
            int n = clip(); c.clipPath(s);
            c.drawBitmap(b, t, new Paint(Paint.FILTER_BITMAP_FLAG));
            c.restoreToCount(n); drew = true;
        }

        // ---- text
        Typeface face(Obj f) {
            boolean bold = f.weight >= 600;
            int style = bold ? (f.italic ? Typeface.BOLD_ITALIC : Typeface.BOLD) : f.italic ? Typeface.ITALIC : Typeface.NORMAL;
            String k = f.face + "/" + style; Typeface t = faces.get(k);
            if (t == null) { t = Typeface.create(f.face == null || f.face.isEmpty() ? "sans-serif" : f.face, style); faces.put(k, t); }
            return t;
        }
        void opaque(int rect, int opts) {
            if ((opts & 2) == 0) return;
            Path s = new Path(); s.addRect(box(i32(d, rect), i32(d, rect + 4), i32(d, rect + 8), i32(d, rect + 12)), Path.Direction.CW); s.transform(m());
            int n = clip(); c.drawPath(s, solid(dc.bk)); c.restoreToCount(n); drew = true;
        }
        void opaque16(int rect, int opts) {
            if ((opts & 2) == 0) return;
            Path s = new Path(); s.addRect(box(s16(d, rect), s16(d, rect + 2), s16(d, rect + 4), s16(d, rect + 6)), Path.Direction.CW); s.transform(m());
            int n = clip(); c.drawPath(s, solid(dc.bk)); c.restoreToCount(n); drew = true;
        }
        void text16(int x, int y, String s, int opts, int rect, float adv) {
            if (rect >= 0) opaque16(rect, opts);
            RectF cl = rect >= 0 && (opts & 4) != 0 ? box(s16(d, rect), s16(d, rect + 2), s16(d, rect + 4), s16(d, rect + 6)) : null;
            show(x, y, s, cl, adv);
        }
        void text(int x, int y, String s, int opts, int rect, float adv) {
            if (rect >= 0) opaque(rect, opts);
            RectF cl = rect >= 0 && (opts & 4) != 0 ? box(i32(d, rect), i32(d, rect + 4), i32(d, rect + 8), i32(d, rect + 12)) : null;
            show(x, y, s, cl, adv);
        }
        /** Text at a point (logical units), as the text alignment says; adv: its width as saved, to keep it from running long in another font. */
        void show(float x, float y, String s, RectF cl, float adv) {
            s = s.replace("\u0000", ""); if (dc.font != null) s = Symbols.text(dc.font.face, s);
            if (s.trim().isEmpty()) return;
            if ((dc.align & 1) != 0) { x = dc.x; y = dc.y; } // from the current position
            Matrix m = m(); Obj f = dc.font;
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG); p.setColor(dc.text);
            float size = 16 * px;
            if (f != null && f.height != 0) { float[] v = {0, f.height}; m.mapVectors(v); size = (float) Math.hypot(v[0], v[1]) * (f.height > 0 ? .85f : 1); }
            if (!(size > .5f) || size > 4 * Math.max(r.width(), r.height())) return;
            p.setTextSize(size);
            if (f != null) { p.setTypeface(face(f)); p.setUnderlineText(f.under); p.setStrikeThruText(f.strike); }
            int ha = dc.align & 6; p.setTextAlign(ha == 6 ? Paint.Align.CENTER : ha == 2 ? Paint.Align.RIGHT : Paint.Align.LEFT);
            float w = p.measureText(s);
            if (adv > 0) { float[] v = {adv, 0}; m.mapVectors(v); float want = (float) Math.hypot(v[0], v[1]); if (w > want * 1.02f && want > 0) { p.setTextScaleX(want / w); w = want; } }
            Paint.FontMetrics fm = p.getFontMetrics();
            int va = dc.align & 24; float dy = va == 24 ? 0 : va == 8 ? -fm.descent : -fm.ascent;
            float[] pt = {x, y}; m.mapPoints(pt);
            int n = clip();
            if (cl != null) { Path k = new Path(); k.addRect(cl, Path.Direction.CW); k.transform(m); c.clipPath(k); }
            c.translate(pt[0], pt[1]);
            if (f != null && f.esc != 0) c.rotate(-f.esc / 10f);
            c.drawText(s, 0, dy, p);
            c.restoreToCount(n); drew = true;
            if ((dc.align & 1) != 0) { Matrix inv = new Matrix(); if (m.invert(inv)) { float[] v = {ha == 2 ? -w : ha == 6 ? 0 : w, 0}; inv.mapVectors(v); dc.x += v[0]; dc.y += v[1]; } }
        }
    }
}
