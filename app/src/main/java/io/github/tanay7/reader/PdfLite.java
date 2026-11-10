package io.github.tanay7.reader;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.Inflater;

/**
 * Self-contained mini PDF engine (no libraries). Finds objects by scanning the file (incl. compressed object
 * streams), reads the outline (table of contents) and appends real, editable annotations as an incremental
 * update, so the original bytes stay untouched.
 */
final class PdfLite {
    static final class Ref { final int n, g; Ref(int n, int g) { this.n = n; this.g = g; } }
    static final class Stream {
        final Map<String, Object> d; final byte[] a; final int off, len;
        Stream(Map<String, Object> d, byte[] a, int off, int len) { this.d = d; this.a = a; this.off = off; this.len = Math.max(0, Math.min(len, a.length - off)); }
    }
    static final Charset L1 = StandardCharsets.ISO_8859_1;

    final byte[] b;
    final HashMap<Integer, Object> obj = new HashMap<>();
    final HashMap<Integer, Integer> gen = new HashMap<>(), at = new HashMap<>(), pageIndex = new HashMap<>();
    final HashMap<String, Object> trailer = new HashMap<>();
    final ArrayList<Integer> pages = new ArrayList<>();
    final TreeMap<Integer, Object[]> added = new TreeMap<>(); // obj number -> {gen, body}
    final TreeMap<Integer, ArrayList<Integer>> annots = new TreeMap<>(); // page -> new annotation obj numbers
    final TreeMap<Integer, ArrayList<Integer>> xobjs = new TreeMap<>();  // page -> drawings that become page content
    /** true: drawings become part of the page, so every renderer and printer shows them; false: editable annotations. */
    boolean flat;
    int next, startxref = -1;

    @SuppressWarnings("unchecked")
    PdfLite(byte[] b) {
        this.b = b;
        String s = new String(b, L1);
        TreeMap<Integer, Map<String, Object>> trailers = new TreeMap<>();
        Matcher m = Pattern.compile("(\\d{1,9})\\s+(\\d{1,5})\\s+obj\\b").matcher(s);
        int from = 0;
        while (from < b.length && m.find(from)) {
            P p = new P(b, m.end());
            Object o = p.obj();
            from = Math.max(p.i, m.end());
            if (o instanceof Stream) {
                Object t = ((Stream) o).d.get("/Type");
                if ("/ObjStm".equals(t)) objStm((Stream) o, m.start());
                else if ("/XRef".equals(t)) trailers.put(m.start(), ((Stream) o).d);
            }
            put(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)), o, m.start());
        }
        Matcher t = Pattern.compile("trailer\\s*<<").matcher(s);
        while (t.find()) { Object d = new P(b, t.end() - 2).val(); if (d instanceof Map) trailers.put(t.start(), (Map<String, Object>) d); }
        for (Map<String, Object> d : trailers.values()) trailer.putAll(d);
        int k = s.lastIndexOf("startxref");
        if (k >= 0) { Object v = new P(b, k + 9).val(); if (v instanceof Double) startxref = ((Double) v).intValue(); }
        for (int x : obj.keySet()) next = Math.max(next, x + 1);
        next = Math.max(next, (int) num(trailer.get("/Size")));
        Map<String, Object> cat = dict(trailer.get("/Root"));
        if (cat != null) walk(cat.get("/Pages"), 0, new HashSet<>());
        for (int i = 0; i < pages.size(); i++) pageIndex.put(pages.get(i), i);
    }

    void put(int n, int g, Object o, int pos) { Integer old = at.get(n); if (old == null || pos >= old) { obj.put(n, o); gen.put(n, g); at.put(n, pos); } }
    Object resolve(Object o) { for (int i = 0; o instanceof Ref && i < 32; i++) o = obj.get(((Ref) o).n); return o; }
    @SuppressWarnings("unchecked")
    Map<String, Object> dict(Object o) { o = resolve(o); if (o instanceof Stream) return ((Stream) o).d; return o instanceof Map ? (Map<String, Object>) o : null; }
    List<?> list(Object o) { o = resolve(o); return o instanceof List ? (List<?>) o : null; }
    static double num(Object o) { return o instanceof Double ? (Double) o : 0; }
    boolean encrypted() { return trailer.containsKey("/Encrypt"); }

    void walk(Object node, int depth, HashSet<Integer> seen) {
        if (!(node instanceof Ref) || depth > 64 || !seen.add(((Ref) node).n)) return;
        Map<String, Object> d = dict(node);
        if (d == null) return;
        List<?> kids = list(d.get("/Kids"));
        if (kids != null) for (Object k : kids) walk(k, depth + 1, seen);
        else if (!"/Pages".equals(d.get("/Type"))) pages.add(((Ref) node).n);
    }

    void objStm(Stream st, int pos) {
        byte[] d = decode(st);
        int n = (int) num(st.d.get("/N")), first = (int) num(st.d.get("/First"));
        if (d == null || n <= 0 || n > 200000) return;
        P p = new P(d, 0); int[] nums = new int[n], offs = new int[n];
        for (int k = 0; k < n; k++) {
            Object a = p.val(), o = p.val();
            if (!(a instanceof Double) || !(o instanceof Double)) return;
            nums[k] = ((Double) a).intValue(); offs[k] = ((Double) o).intValue();
        }
        for (int k = 0; k < n; k++) { int s = first + offs[k]; if (s >= 0 && s < d.length) put(nums[k], 0, new P(d, s).val(), pos); }
    }
    static byte[] decode(Stream st) {
        Object f = st.d.get("/Filter");
        if (f instanceof List) f = ((List<?>) f).size() == 1 ? ((List<?>) f).get(0) : "?";
        if (f == null) return Arrays.copyOfRange(st.a, st.off, st.off + st.len);
        if (!"/FlateDecode".equals(f) || st.d.get("/DecodeParms") != null) return null;
        Inflater inf = new Inflater(); inf.setInput(st.a, st.off, st.len);
        ByteArrayOutputStream o = new ByteArrayOutputStream(); byte[] buf = new byte[65536];
        try { while (!inf.finished()) { int k = inf.inflate(buf); if (k == 0 && (inf.needsInput() || inf.needsDictionary())) break; o.write(buf, 0, k); } } catch (Exception ignored) { }
        inf.end();
        return o.toByteArray();
    }

    // ---------- outline ----------
    /** Table of contents as {title, page index or -1, depth}. */
    ArrayList<Object[]> outline() {
        ArrayList<Object[]> out = new ArrayList<>();
        Map<String, Object> cat = dict(trailer.get("/Root")), ol = cat == null ? null : dict(cat.get("/Outlines"));
        if (ol != null && !encrypted()) items(ol.get("/First"), 0, out, new HashSet<>());
        return out;
    }
    void items(Object n, int depth, ArrayList<Object[]> out, HashSet<Integer> seen) {
        while (n instanceof Ref && seen.add(((Ref) n).n) && out.size() < 5000 && depth < 16) {
            Map<String, Object> d = dict(n);
            if (d == null) return;
            Object dest = d.get("/Dest");
            if (dest == null) { Map<String, Object> a = dict(d.get("/A")); if (a != null && "/GoTo".equals(a.get("/S"))) dest = a.get("/D"); }
            out.add(new Object[]{text(resolve(d.get("/Title"))), destPage(dest), depth});
            items(d.get("/First"), depth + 1, out, seen);
            n = d.get("/Next");
        }
    }
    int destPage(Object dest) {
        dest = resolve(dest);
        if (dest instanceof byte[] || dest instanceof String) dest = resolve(named(dest));
        if (dest instanceof Map) dest = resolve(((Map<?, ?>) dest).get("/D"));
        if (dest instanceof List && !((List<?>) dest).isEmpty()) {
            Object p = ((List<?>) dest).get(0);
            if (p instanceof Ref) { Integer k = pageIndex.get(((Ref) p).n); return k == null ? -1 : k; }
            if (p instanceof Double) return ((Double) p).intValue();
        }
        return -1;
    }
    Object named(Object key) {
        Map<String, Object> cat = dict(trailer.get("/Root"));
        if (cat == null) return null;
        if (key instanceof String) { Map<String, Object> d = dict(cat.get("/Dests")); return d == null ? null : d.get(key); }
        Map<String, Object> names = dict(cat.get("/Names"));
        return names == null ? null : tree(dict(names.get("/Dests")), new String((byte[]) key, L1), 0);
    }
    Object tree(Map<String, Object> node, String k, int depth) {
        if (node == null || depth > 32) return null;
        List<?> nm = list(node.get("/Names"));
        if (nm != null) for (int j = 0; j + 1 < nm.size(); j += 2) { Object x = resolve(nm.get(j)); if (x instanceof byte[] && new String((byte[]) x, L1).equals(k)) return nm.get(j + 1); }
        List<?> kids = list(node.get("/Kids"));
        if (kids != null) for (Object c : kids) { Object r = tree(dict(c), k, depth + 1); if (r != null) return r; }
        return null;
    }
    static String text(Object o) {
        if (!(o instanceof byte[])) return "";
        byte[] t = (byte[]) o;
        if (t.length >= 2 && (t[0] & 255) == 0xFE && (t[1] & 255) == 0xFF) return new String(t, 2, t.length - 2, StandardCharsets.UTF_16BE);
        if (t.length >= 2 && (t[0] & 255) == 0xFF && (t[1] & 255) == 0xFE) return new String(t, 2, t.length - 2, StandardCharsets.UTF_16LE);
        if (t.length >= 3 && (t[0] & 255) == 0xEF && (t[1] & 255) == 0xBB && (t[2] & 255) == 0xBF) return new String(t, 3, t.length - 3, StandardCharsets.UTF_8);
        char[] c = new char[t.length]; // PDFDocEncoding: Latin-1 except 0x18-0x1F and 0x80-0xA0 (dashes, quotes, euro...)
        for (int i = 0; i < t.length; i++) {
            int b = t[i] & 255;
            c[i] = b >= 0x18 && b <= 0x1F ? PDFDOC.charAt(b - 0x18) : b >= 0x80 && b <= 0xA0 ? PDFDOC.charAt(b - 0x78) : (char) b;
        }
        return new String(c);
    }

    // ---------- page geometry: displayed (rotated, top-left origin) coords -> PDF user space ----------
    float[] geom(int page) {
        Map<String, Object> d = dict(new Ref(pages.get(page), 0));
        float[] mb = box(inherit(d, "/MediaBox"), new float[]{0, 0, 612, 792}), cb = box(inherit(d, "/CropBox"), mb);
        float x0 = Math.max(cb[0], mb[0]), y0 = Math.max(cb[1], mb[1]), x1 = Math.min(cb[2], mb[2]), y1 = Math.min(cb[3], mb[3]);
        if (x1 <= x0 || y1 <= y0) { x0 = mb[0]; y0 = mb[1]; x1 = mb[2]; y1 = mb[3]; }
        return new float[]{x0, y0, x1, y1, (((int) num(inherit(d, "/Rotate"))) % 360 + 360) % 360};
    }
    Object inherit(Map<String, Object> d, String k) {
        for (int i = 0; d != null && i < 32; i++) { Object v = d.get(k); if (v != null) return resolve(v); d = dict(d.get("/Parent")); }
        return null;
    }
    float[] box(Object o, float[] def) {
        List<?> l = list(o);
        if (l == null || l.size() != 4) return def;
        float a = (float) num(resolve(l.get(0))), c = (float) num(resolve(l.get(1))), e = (float) num(resolve(l.get(2))), g = (float) num(resolve(l.get(3)));
        return new float[]{Math.min(a, e), Math.min(c, g), Math.max(a, e), Math.max(c, g)};
    }
    static float[] user(float[] g, float u, float v) {
        switch ((int) g[4]) {
            case 90: return new float[]{g[0] + v, g[1] + u};
            case 180: return new float[]{g[2] - u, g[1] + v};
            case 270: return new float[]{g[2] - v, g[3] - u};
            default: return new float[]{g[0] + u, g[3] - v};
        }
    }

    // ---------- annotation builders ----------
    static String f(double v) { return Math.abs(v - Math.rint(v)) < 1e-4 ? Long.toString(Math.round(v)) : String.format(Locale.ROOT, "%.3f", v); }
    static String rgb(int c) { return f(((c >> 16) & 255) / 255.0) + " " + f(((c >> 8) & 255) / 255.0) + " " + f((c & 255) / 255.0); }
    static String hex(byte[] a) { StringBuilder s = new StringBuilder(a.length * 2); for (byte x : a) s.append(Character.forDigit((x >> 4) & 15, 16)).append(Character.forDigit(x & 15, 16)); return s.toString(); }
    static String utf16(String t) { return "<feff" + hex(t.getBytes(StandardCharsets.UTF_16BE)) + ">"; }
    static String gs(float a, boolean multiply) { return "<< /ExtGState << /G << /CA " + f(a) + " /ca " + f(a) + (multiply ? " /BM /Multiply" : "") + " >> >> >>"; }
    static float[] bbox() { return new float[]{Float.MAX_VALUE, Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE}; }
    static void grow(float[] bb, float[] q, float pad) { bb[0] = Math.min(bb[0], q[0] - pad); bb[1] = Math.min(bb[1], q[1] - pad); bb[2] = Math.max(bb[2], q[0] + pad); bb[3] = Math.max(bb[3], q[1] + pad); }

    int obj(String body) { int n = next++; added.put(n, new Object[]{0, body.getBytes(L1)}); return n; }
    int stream(String s) { return obj("<< /Length " + s.length() + " >>\nstream\n" + s + "\nendstream"); }
    /** Width of s in Helvetica, in em: AFM widths for ASCII, the widest glyph (1 em) for anything else, so boxes never clip. */
    static float helv(String s) {
        int w = 0;
        for (int i = 0; i < s.length(); i++) { char c = s.charAt(i); w += c >= 32 && c < 127 ? HELV[c - 32] : 1000; }
        return w / 1000f;
    }
    static final int[] HELV = {278, 278, 355, 556, 556, 889, 667, 191, 333, 333, 389, 584, 278, 333, 278, 278, 556, 556, 556, 556, 556, 556, 556, 556,
            556, 556, 278, 278, 584, 584, 584, 556, 1015, 667, 667, 722, 722, 667, 611, 778, 722, 278, 500, 667, 556, 833, 722, 778, 667, 778, 722, 667,
            611, 722, 667, 944, 667, 667, 611, 278, 278, 278, 469, 556, 333, 556, 556, 500, 556, 556, 278, 556, 556, 222, 222, 500, 222, 833, 556, 556,
            556, 556, 333, 500, 278, 556, 500, 722, 500, 500, 500, 334, 260, 334, 584};
    static final String PDFDOC = "\u02D8\u02C7\u02C6\u02D9\u02DD\u02DB\u02DA\u02DC\u2022\u2020\u2021\u2026\u2014\u2013\u0192\u2044\u2039\u203A\u2212\u2030"
            + "\u201E\u201C\u201D\u2018\u2019\u201A\u2122\uFB01\uFB02\u0141\u0152\u0160\u0178\u017D\u0131\u0142\u0153\u0161\u017E\uFFFD\u20AC";
    void annot(int page, float[] bb, String body, String ap, String res) {
        String rect = "[" + f(bb[0]) + " " + f(bb[1]) + " " + f(bb[2]) + " " + f(bb[3]) + "]", apRef = "";
        int form = ap == null ? 0 : obj("<< /Type /XObject /Subtype /Form /BBox " + rect + " /Resources " + res + " /Length " + ap.length() + " >>\nstream\n" + ap + "\nendstream");
        if (flat && ap != null) { xobjs.computeIfAbsent(page, k -> new ArrayList<>()).add(form); return; } // drawn by the page itself
        if (ap != null) apRef = " /AP << /N " + form + " 0 R >>";
        int pn = pages.get(page);
        int n = obj("<< /Type /Annot " + body + " /Rect " + rect + " /P " + pn + " " + gen.getOrDefault(pn, 0) + " R /F 4 /T (Lean Reader)" + apRef + " >>");
        annots.computeIfAbsent(page, k -> new ArrayList<>()).add(n);
    }
    void ink(int page, int color, boolean marker, float w, float[] pts, int len) {
        float[] g = geom(page), bb = bbox();
        StringBuilder il = new StringBuilder(), ap = new StringBuilder("/G gs 1 J 1 j " + f(w) + " w " + rgb(color) + " RG\n");
        boolean up = true;
        for (int j = 0; j + 1 < len; j += 2) {
            if (Float.isNaN(pts[j])) { up = true; continue; }
            float[] q = user(g, pts[j], pts[j + 1]);
            grow(bb, q, w);
            String xy = f(q[0]) + " " + f(q[1]);
            if (up) { if (il.length() > 0) il.append("] "); il.append('['); ap.append(xy).append(" m ").append(xy).append(" l "); up = false; }
            else ap.append(xy).append(" l ");
            il.append(xy).append(' ');
        }
        if (il.length() == 0) return;
        float a = marker ? .4f : 1;
        annot(page, bb, "/Subtype /Ink /C [" + rgb(color) + "] /CA " + f(a) + " /BS << /W " + f(w) + " >> /InkList [" + il + "]]", ap.append("S").toString(), gs(a, marker));
    }
    void highlight(int page, int color, float[] r, String text) {
        float[] g = geom(page), bb = bbox();
        StringBuilder qp = new StringBuilder(), ap = new StringBuilder("/G gs " + rgb(color) + " rg\n");
        for (int j = 0; j + 3 < r.length; j += 4) {
            float[][] c = {user(g, r[j], r[j + 1]), user(g, r[j + 2], r[j + 1]), user(g, r[j], r[j + 3]), user(g, r[j + 2], r[j + 3])};
            for (float[] q : c) { grow(bb, q, 0); qp.append(f(q[0])).append(' ').append(f(q[1])).append(' '); }
            ap.append(f(c[0][0])).append(' ').append(f(c[0][1])).append(" m ").append(f(c[1][0])).append(' ').append(f(c[1][1])).append(" l ")
                    .append(f(c[3][0])).append(' ').append(f(c[3][1])).append(" l ").append(f(c[2][0])).append(' ').append(f(c[2][1])).append(" l h f\n");
        }
        if (qp.length() == 0) return;
        annot(page, bb, "/Subtype /Highlight /C [" + rgb(color) + "] /CA 0.4 /Contents " + utf16(text) + " /QuadPoints [" + qp + "]", ap.toString(), gs(.4f, true));
    }
    void note(int page, float u, float v, String text) {
        float[] q = user(geom(page), u, v);
        annot(page, new float[]{q[0] - 10, q[1] - 10, q[0] + 10, q[1] + 10}, "/Subtype /Text /Name /Comment /Open false /C [1 0.757 0.027] /Contents " + utf16(text), null, null);
    }
    void freeText(int page, float u, float v, float size, int color, String text) {
        float[] g = geom(page), bb = bbox();
        String[] ls = text.split("\n", -1);
        float mw = 1; for (String l : ls) mw = Math.max(mw, helv(l));
        float w = mw * size + 4, h = ls.length * size * 1.25f + 2, base = v + size * .9f;
        for (float[] q : new float[][]{user(g, u, v), user(g, u + w, v), user(g, u, v + h), user(g, u + w, v + h)}) grow(bb, q, 0);
        float[] o = user(g, u, base), ax = user(g, u + 1, base), ay = user(g, u, base - 1);
        StringBuilder ap = new StringBuilder("BT /Helv " + f(size) + " Tf " + rgb(color) + " rg " + f(ax[0] - o[0]) + " " + f(ax[1] - o[1]) + " "
                + f(ay[0] - o[0]) + " " + f(ay[1] - o[1]) + " " + f(o[0]) + " " + f(o[1]) + " Tm\n");
        Charset win = Charset.forName("windows-1252");
        for (int k = 0; k < ls.length; k++) ap.append(k == 0 ? "" : "0 " + f(-size * 1.25f) + " Td ").append('<').append(hex(ls[k].getBytes(win))).append("> Tj\n");
        annot(page, bb, "/Subtype /FreeText /Contents " + utf16(text) + " /DA (/Helv " + f(size) + " Tf " + rgb(color) + " rg) /Border [0 0 0]", ap.append("ET").toString(),
                "<< /Font << /Helv << /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >> >> >>");
    }

    /** Original bytes + incremental update (new annotations, updated page /Annots, xref, trailer). */
    void write(OutputStream os) throws IOException {
        os.write(b);
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        if (b.length > 0 && b[b.length - 1] != '\n' && b[b.length - 1] != '\r') o.write('\n');
        TreeSet<Integer> touched = new TreeSet<>(annots.keySet()); touched.addAll(xobjs.keySet());
        for (int pg : touched) {
            int pn = pages.get(pg);
            Map<String, Object> d = new LinkedHashMap<>(dict(new Ref(pn, 0)));
            if (annots.containsKey(pg)) {
                ArrayList<Object> arr = new ArrayList<>();
                List<?> old = list(d.get("/Annots"));
                if (old != null) arr.addAll(old);
                for (int a : annots.get(pg)) arr.add(new Ref(a, 0));
                d.put("/Annots", arr);
            }
            if (xobjs.containsKey(pg)) { // isolate the old content in q/Q, then draw each form XObject on top of it
                Map<String, Object> res = new LinkedHashMap<>(), xo = new LinkedHashMap<>(), old = dict(inherit(d, "/Resources"));
                if (old != null) res.putAll(old);
                Map<String, Object> oxo = dict(res.get("/XObject"));
                if (oxo != null) xo.putAll(oxo);
                StringBuilder ops = new StringBuilder("Q\n");
                for (int x : xobjs.get(pg)) { xo.put("/LR" + x, new Ref(x, 0)); ops.append("q /LR").append(x).append(" Do Q\n"); }
                res.put("/XObject", xo); d.put("/Resources", res);
                ArrayList<Object> cs = new ArrayList<>();
                cs.add(new Ref(stream("q\n"), 0));
                Object c = d.get("/Contents"); List<?> cl = list(c); // one stream, or an array of streams
                if (cl != null) cs.addAll(cl); else if (c != null) cs.add(c);
                cs.add(new Ref(stream(ops.toString()), 0));
                d.put("/Contents", cs);
            }
            StringBuilder s = new StringBuilder(); ser(d, s);
            added.put(pn, new Object[]{gen.getOrDefault(pn, 0), s.toString().getBytes(L1)});
        }
        long base = b.length;
        StringBuilder x = new StringBuilder("xref\n");
        for (Map.Entry<Integer, Object[]> e : added.entrySet()) {
            int g = (Integer) e.getValue()[0];
            x.append(e.getKey()).append(" 1\n").append(String.format(Locale.ROOT, "%010d %05d n\r\n", base + o.size(), g));
            o.write((e.getKey() + " " + g + " obj\n").getBytes(L1)); o.write((byte[]) e.getValue()[1]); o.write("\nendobj\n".getBytes(L1));
        }
        long xr = base + o.size();
        x.append("trailer\n<< /Size ").append(next);
        for (String k : new String[]{"/Root", "/Info", "/ID"}) if (trailer.get(k) != null) { x.append(' ').append(k).append(' '); ser(trailer.get(k), x); }
        if (startxref >= 0) x.append(" /Prev ").append(startxref);
        x.append(" >>\nstartxref\n").append(xr).append("\n%%EOF\n");
        o.write(x.toString().getBytes(L1));
        o.writeTo(os);
    }
    static void ser(Object o, StringBuilder s) {
        if (o instanceof Map) { s.append("<<"); for (Map.Entry<?, ?> e : ((Map<?, ?>) o).entrySet()) { s.append(e.getKey()).append(' '); ser(e.getValue(), s); s.append(' '); } s.append(">>"); }
        else if (o instanceof List) { s.append('['); for (Object v : (List<?>) o) { ser(v, s); s.append(' '); } s.append(']'); }
        else if (o instanceof Ref) s.append(((Ref) o).n).append(' ').append(((Ref) o).g).append(" R");
        else if (o instanceof byte[]) s.append('<').append(hex((byte[]) o)).append('>');
        else if (o instanceof Double) s.append(f((Double) o));
        else if (o instanceof String || o instanceof Boolean) s.append(o);
        else s.append("null");
    }

    /** Minimal PDF syntax parser: names are "/Name" strings, strings are byte[], numbers Double. */
    static final class P {
        final byte[] a; int i;
        P(byte[] a, int i) { this.a = a; this.i = i; }
        static boolean ws(int c) { return c == 32 || c == 10 || c == 13 || c == 9 || c == 12 || c == 0; }
        static boolean delim(int c) { return ws(c) || c == '(' || c == ')' || c == '<' || c == '>' || c == '[' || c == ']' || c == '{' || c == '}' || c == '/' || c == '%'; }
        void skip() { while (i < a.length) { int c = a[i] & 255; if (c == '%') { while (i < a.length && a[i] != 10 && a[i] != 13) i++; } else if (ws(c)) i++; else return; } }
        boolean at(String k) { if (i + k.length() > a.length) return false; for (int j = 0; j < k.length(); j++) if (a[i + j] != k.charAt(j)) return false; return true; }
        @SuppressWarnings("unchecked")
        Object obj() {
            Object v = val(); skip();
            if (!(v instanceof Map) || !at("stream")) return v;
            i += 6;
            if (i < a.length && a[i] == 13) i++;
            if (i < a.length && a[i] == 10) i++;
            Map<String, Object> d = (Map<String, Object>) v;
            int len = -1;
            if (d.get("/Length") instanceof Double) {
                len = ((Double) d.get("/Length")).intValue();
                P q = new P(a, Math.min(a.length, Math.max(i, i + len))); q.skip();
                if (len < 0 || i + len > a.length || !q.at("endstream")) len = -1;
            }
            if (len < 0) { int e = find(a, "endstream", i); len = (e < 0 ? a.length : e) - i; }
            Stream s = new Stream(d, a, i, len); i += len;
            return s;
        }
        Object val() {
            skip();
            if (i >= a.length) return null;
            int c = a[i] & 255;
            if (c == '<' && i + 1 < a.length && a[i + 1] == '<') {
                i += 2; LinkedHashMap<String, Object> d = new LinkedHashMap<>();
                while (true) {
                    skip();
                    if (i >= a.length) return d;
                    if (a[i] == '>') { i = Math.min(a.length, i + 2); return d; }
                    int s0 = i; Object k = val();
                    if (i == s0) i++;
                    if (k instanceof String && ((String) k).startsWith("/")) d.put((String) k, val());
                }
            }
            if (c == '[') {
                i++; ArrayList<Object> l = new ArrayList<>();
                while (true) {
                    skip();
                    if (i >= a.length) return l;
                    if (a[i] == ']') { i++; return l; }
                    int s0 = i; Object v = val();
                    if (i == s0) i++; else l.add(v);
                }
            }
            if (c == '(') {
                i++; ByteArrayOutputStream o = new ByteArrayOutputStream(); int depth = 1;
                while (i < a.length) {
                    int x = a[i++] & 255;
                    if (x == '\\' && i < a.length) {
                        int y = a[i++] & 255;
                        if (y >= '0' && y <= '7') { int v = y - '0'; for (int k = 0; k < 2 && i < a.length && a[i] >= '0' && a[i] <= '7'; k++) v = v * 8 + a[i++] - '0'; o.write(v); }
                        else if (y == 13) { if (i < a.length && a[i] == 10) i++; }
                        else if (y != 10) o.write(y == 'n' ? 10 : y == 'r' ? 13 : y == 't' ? 9 : y == 'b' ? 8 : y == 'f' ? 12 : y);
                    } else if (x == '(') { depth++; o.write(x); }
                    else if (x == ')') { if (--depth == 0) break; o.write(x); }
                    else o.write(x);
                }
                return o.toByteArray();
            }
            if (c == '<') {
                i++; ByteArrayOutputStream o = new ByteArrayOutputStream(); int hi = -1;
                while (i < a.length && a[i] != '>') {
                    int h = Character.digit((char) (a[i++] & 255), 16);
                    if (h < 0) continue;
                    if (hi < 0) hi = h; else { o.write(hi * 16 + h); hi = -1; }
                }
                if (hi >= 0) o.write(hi * 16);
                i++;
                return o.toByteArray();
            }
            if (c == '/') { int s0 = i++; while (i < a.length && !delim(a[i] & 255)) i++; return new String(a, s0, i - s0, L1); }
            if (delim(c)) { i++; return null; }
            int s0 = i;
            while (i < a.length && !delim(a[i] & 255)) i++;
            String t = new String(a, s0, i - s0, L1);
            char f = t.charAt(0);
            if ((f >= '0' && f <= '9') || f == '-' || f == '+' || f == '.') {
                double d;
                try { d = Double.parseDouble(t); } catch (NumberFormatException e) { return 0d; }
                if (f >= '0' && f <= '9' && t.indexOf('.') < 0) { // maybe "num gen R"
                    int save = i; skip(); int g0 = i;
                    while (i < a.length && a[i] >= '0' && a[i] <= '9') i++;
                    if (i > g0 && i - g0 < 7) {
                        int g = Integer.parseInt(new String(a, g0, i - g0, L1)); skip();
                        if (i < a.length && a[i] == 'R' && (i + 1 >= a.length || delim(a[i + 1] & 255))) { i++; return new Ref((int) d, g); }
                    }
                    i = save;
                }
                return d;
            }
            return "true".equals(t) ? Boolean.TRUE : "false".equals(t) ? Boolean.FALSE : null;
        }
    }
    static int find(byte[] a, String k, int from) {
        outer:
        for (int i = Math.max(0, from); i <= a.length - k.length(); i++) {
            for (int j = 0; j < k.length(); j++) if (a[i + j] != k.charAt(j)) continue outer;
            return i;
        }
        return -1;
    }
}
