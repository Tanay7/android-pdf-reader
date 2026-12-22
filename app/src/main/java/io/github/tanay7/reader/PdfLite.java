package io.github.tanay7.reader;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.IntFunction;
import java.util.zip.Deflater;
import java.util.zip.Inflater;

/**
 * Self-contained mini PDF engine (no libraries). Finds objects by scanning the file (incl. compressed object
 * streams), reads the outline (table of contents), appends real, editable annotations as an incremental update
 * (the original bytes stay untouched), rewrites chosen pages of one or more documents into a new file, and writes
 * picture-only PDFs. The file is read where it is: a memory-mapped file is never copied whole onto the Java heap.
 */
final class PdfLite {
    static final class Ref { final int n, g; Ref(int n, int g) { this.n = n; this.g = g; } }
    static final class Stream {
        final Map<String, Object> d; final Buf a; final long off; final int len;
        Stream(Map<String, Object> d, Buf a, long off, long len) { this.d = d; this.a = a; this.off = off; this.len = (int) Math.max(0, Math.min(Math.min(len, a.n - off), Integer.MAX_VALUE - 8)); }
        Stream(Map<String, Object> d, ByteBuffer a, int off, int len) { this(d, new Buf(a), off, len); }
        byte[] raw() { byte[] r = new byte[len]; a.get(off, r, 0, len); return r; }
    }
    /**
     * The bytes of a file, with positions as longs: one buffer, or past 2 GB several memory-mapped windows (1 GB each;
     * tests use small ones). Reading never copies the file onto the heap.
     */
    static final class Buf {
        final ByteBuffer[] w; final long n; final int shift; final long mask;
        Buf(ByteBuffer b) { this(new ByteBuffer[]{b}, b.limit(), 31); }
        Buf(ByteBuffer[] w, long n, int shift) { this.w = w; this.n = n; this.shift = shift; mask = (1L << shift) - 1; }
        /** A file read where it is: one mapping, or 1 GB windows when it is over 2 GB. */
        static Buf map(java.nio.channels.FileChannel ch) throws IOException {
            long n = ch.size();
            if (n < Integer.MAX_VALUE) return new Buf(ch.map(java.nio.channels.FileChannel.MapMode.READ_ONLY, 0, n));
            ByteBuffer[] w = new ByteBuffer[(int) ((n + (1L << 30) - 1) >>> 30)];
            for (int i = 0; i < w.length; i++) { long at = (long) i << 30; w[i] = ch.map(java.nio.channels.FileChannel.MapMode.READ_ONLY, at, Math.min(1L << 30, n - at)); }
            return new Buf(w, n, 30);
        }
        /** The same bytes in windows of 1 << shift bytes (for tests of the windowed path). */
        static Buf split(byte[] a, int shift) {
            ByteBuffer[] w = new ByteBuffer[Math.max(1, (int) ((a.length + (1L << shift) - 1) >>> shift))];
            for (int i = 0; i < w.length; i++) { int at = i << shift; w[i] = ByteBuffer.wrap(Arrays.copyOfRange(a, at, Math.min(a.length, at + (1 << shift)))); }
            return new Buf(w, a.length, shift);
        }
        int get(long i) { return (w.length == 1 ? w[0].get((int) i) : w[(int) (i >>> shift)].get((int) (i & mask))) & 255; }
        /** Copies len bytes starting at at into d at off. */
        void get(long at, byte[] d, int off, int len) {
            while (len > 0) {
                ByteBuffer x = w.length == 1 ? w[0] : w[(int) (at >>> shift)];
                int p = (int) (w.length == 1 ? at : at & mask), k = Math.min(len, x.limit() - p);
                ByteBuffer c = x.duplicate(); c.position(p); c.get(d, off, k);
                at += k; off += k; len -= k;
            }
        }
        /** All the bytes, a block at a time. */
        void writeTo(OutputStream os) throws IOException {
            byte[] buf = new byte[1 << 16];
            for (long at = 0; at < n; ) { int k = (int) Math.min(buf.length, n - at); get(at, buf, 0, k); os.write(buf, 0, k); at += k; }
        }
    }
    static final Charset L1 = StandardCharsets.ISO_8859_1;
    static final byte[] OBJ = "obj".getBytes(L1), TRAILER = "trailer".getBytes(L1), STARTXREF = "startxref".getBytes(L1);

    final Buf b; final long size;
    final HashMap<Integer, Object> obj = new HashMap<>();
    final HashMap<Integer, Integer> gen = new HashMap<>(), pageIndex = new HashMap<>();
    final HashMap<Integer, Long> at = new HashMap<>(); // where each object was found
    final HashMap<String, Object> trailer = new HashMap<>();
    final ArrayList<Integer> pages = new ArrayList<>();
    final TreeMap<Integer, Object[]> added = new TreeMap<>(); // obj number -> {gen, body}
    final TreeMap<Integer, ArrayList<Integer>> annots = new TreeMap<>(); // page -> new annotation obj numbers
    final TreeMap<Integer, ArrayList<Integer>> xobjs = new TreeMap<>();  // page -> drawings that become page content
    /** true: drawings become part of the page, so every renderer and printer shows them; false: editable annotations. */
    boolean flat;
    int next; long startxref = -1;

    PdfLite(byte[] a) { this(ByteBuffer.wrap(a)); }
    PdfLite(ByteBuffer buf) { this(new Buf(buf)); }
    @SuppressWarnings("unchecked")
    PdfLite(Buf buf) {
        b = buf; size = buf.n;
        Win w = new Win(b, size);
        TreeMap<Long, Map<String, Object>> trailers = new TreeMap<>();
        long from = 0;
        for (long k = w.find(OBJ, 0); k >= 0; k = w.find(OBJ, from)) { // every "num gen obj", skipping over parsed bodies
            long[] h = head(k, from);
            if (h == null) { from = k + 3; continue; }
            P p = new P(b, k + 3);
            Object o = p.obj();
            from = Math.max(p.i, k + 3);
            if (o instanceof Stream) {
                Object t = ((Stream) o).d.get("/Type");
                if ("/ObjStm".equals(t)) objStm((Stream) o, h[0]);
                else if ("/XRef".equals(t)) trailers.put(h[0], ((Stream) o).d);
            }
            put((int) h[1], (int) h[2], o, h[0]);
        }
        for (long k = w.find(TRAILER, 0); k >= 0; k = w.find(TRAILER, k + 7)) {
            P p = new P(b, k + 7);
            while (p.i < size && rx(p.c(p.i))) p.i++;
            if (!p.at("<<")) continue;
            Object d = p.val();
            if (d instanceof Map) trailers.put(k, (Map<String, Object>) d);
        }
        for (Map<String, Object> d : trailers.values()) trailer.putAll(d);
        long k = w.last(STARTXREF);
        if (k >= 0) { Object v = new P(b, k + 9).val(); if (v instanceof Double) startxref = (long) (double) (Double) v; }
        for (int x : obj.keySet()) next = Math.max(next, x + 1);
        next = Math.max(next, (int) num(trailer.get("/Size")));
        Map<String, Object> cat = dict(trailer.get("/Root"));
        if (cat != null) walk(cat.get("/Pages"), 0, new HashSet<>());
        for (int i = 0; i < pages.size(); i++) pageIndex.put(pages.get(i), i);
    }
    /** Regex \s (the old scanner's definition of white space). */
    static boolean rx(int c) { return c == 32 || c == 9 || c == 10 || c == 11 || c == 12 || c == 13; }
    static boolean dig(int c) { return c >= '0' && c <= '9'; }
    /** For the "obj" at k: {start, number, generation} if it ends a "number generation obj" header starting at or after from, else null. */
    long[] head(long k, long from) {
        if (k + 3 < size) { int c = b.get(k + 3); if (dig(c) || c == '_' || (c | 32) >= 'a' && (c | 32) <= 'z') return null; } // "obj" must end a word
        long i = k - 1;
        if (i < 0 || !rx(b.get(i))) return null;
        while (i >= 0 && rx(b.get(i))) i--;
        long e = i;
        while (i >= 0 && e - i < 6 && dig(b.get(i))) i--;
        if (e - i < 1 || e - i > 5 || i < 0 || !rx(b.get(i))) return null; // generation: 1-5 digits after white space
        int g = Integer.parseInt(new P(b, 0).str(i + 1, e + 1));
        while (i >= 0 && rx(b.get(i))) i--;
        long e2 = i;
        while (i >= 0 && e2 - i < 9 && dig(b.get(i))) i--;
        if (e2 - i < 1 || i + 1 < from) return null;
        return new long[]{i + 1, Integer.parseInt(new P(b, 0).str(i + 1, e2 + 1)), g};
    }
    /** Byte search through a 1 MB window, so a mapped file is copied block by block, never byte by byte or whole. */
    static final class Win {
        final Buf b; final long n; final byte[] w = new byte[1 << 20]; long ws = -1; int wl;
        Win(Buf b, long n) { this.b = b; this.n = n; }
        void load(long at) { ws = at; wl = (int) Math.min(w.length, n - at); b.get(at, w, 0, wl); }
        boolean match(int o, byte[] k) { for (int j = 0; j < k.length; j++) if (w[o + j] != k[j]) return false; return true; }
        long find(byte[] k, long from) {
            for (long i = Math.max(0, from); i + k.length <= n; ) {
                if (ws < 0 || i < ws || i + k.length > ws + wl) load(i);
                for (long end = ws + wl - k.length; i <= end; i++) if (w[(int) (i - ws)] == k[0] && match((int) (i - ws), k)) return i;
            }
            return -1;
        }
        long last(byte[] k) {
            for (long s = Math.max(0, n - w.length); ; s = Math.max(0, s - w.length + k.length - 1)) {
                load(s);
                for (int i = wl - k.length; i >= 0; i--) if (match(i, k)) return s + i;
                if (s == 0) return -1;
            }
        }
    }

    void put(int n, int g, Object o, long pos) { Long old = at.get(n); if (old == null || pos >= old) { obj.put(n, o); gen.put(n, g); at.put(n, pos); } }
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

    void objStm(Stream st, long pos) {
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
        if (f == null) return st.raw();
        Object dp = st.d.get("/DecodeParms"); if (dp instanceof List) dp = ((List<?>) dp).size() == 1 ? ((List<?>) dp).get(0) : null;
        int pred = 1, row = 1, px = 1;
        if (dp instanceof Map) {
            Map<?, ?> m = (Map<?, ?>) dp; int[] v = new int[4]; String[] k = {"/Predictor", "/Columns", "/Colors", "/BitsPerComponent"};
            for (int i = 0; i < 4; i++) v[i] = m.get(k[i]) instanceof Double ? ((Double) m.get(k[i])).intValue() : i == 3 ? 8 : 1;
            pred = v[0]; row = (int) Math.max(1, Math.min(1 << 24, ((long) v[1] * v[2] * v[3] + 7) / 8)); px = Math.max(1, v[2] * v[3] / 8);
        } else if (dp != null) return null;
        if (!"/FlateDecode".equals(f) || pred != 1 && pred < 10) return null;
        Inflater inf = new Inflater(); inf.setInput(st.raw());
        ByteArrayOutputStream o = new ByteArrayOutputStream(); byte[] buf = new byte[65536];
        try { // at most 64 MB: object streams are small, a hostile "flate bomb" is not
            while (!inf.finished() && o.size() < 64 << 20) { int k = inf.inflate(buf); if (k == 0 && (inf.needsInput() || inf.needsDictionary())) break; o.write(buf, 0, k); }
        } catch (Exception ignored) { }
        inf.end();
        return pred == 1 ? o.toByteArray() : unpredict(o.toByteArray(), row, px);
    }
    /** PNG prediction undone: each row of so many bytes follows a byte telling its filter; px: a pixel's bytes. */
    static byte[] unpredict(byte[] a, int row, int px) {
        int rows = (a.length + row) / (row + 1); byte[] o = new byte[Math.max(0, a.length - rows)];
        for (int r = 0; r < rows; r++) {
            int in = r * (row + 1), at = r * row, t = a[in];
            for (int i = 0; i < row && in + 1 + i < a.length; i++) {
                int l = i >= px ? o[at + i - px] & 255 : 0, u = r > 0 ? o[at + i - row] & 255 : 0, c = i >= px && r > 0 ? o[at + i - row - px] & 255 : 0, p = l + u - c;
                int pa = Math.abs(p - l), pb = Math.abs(p - u), pc = Math.abs(p - c);
                o[at + i] = (byte) (a[in + 1 + i] + (t == 1 ? l : t == 2 ? u : t == 3 ? (l + u) / 2 : t == 4 ? (pa <= pb && pa <= pc ? l : pb <= pc ? u : c) : 0));
            }
        }
        return o;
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
        return a == e || c == g ? def : new float[]{Math.min(a, e), Math.min(c, g), Math.max(a, e), Math.max(c, g)}; // an empty box counts as none, as in Android's engine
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
    /** Lossless number for copied values, never in exponent form (PDF has none). */
    static String exact(double v) { return v == Math.rint(v) && Math.abs(v) < 1e15 ? Long.toString((long) v) : new BigDecimal(Double.toString(v)).stripTrailingZeros().toPlainString(); }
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
    void freeText(int page, float u, float v, float size, int color, String text) { box(page, u, v, size, color, text, false, 0, null); }
    /**
     * Text box with its top-left corner at (u,v) in displayed page coordinates (Helvetica, windows-1252). stamp: framed,
     * bold-looking text. covers: rectangles painted in fill first ("cover and replace"), the text drawn over them.
     */
    void box(int page, float u, float v, float size, int color, String text, boolean stamp, int fill, float[] covers) {
        float[] g = geom(page), bb = bbox();
        String[] ls = text.split("\n", -1);
        float mw = 1; for (String l : ls) mw = Math.max(mw, helv(l));
        float pad = stamp ? size * .35f : 0, w = mw * size + 4 + 2 * pad, h = ls.length * size * 1.25f + 2 + 2 * pad, base = v + pad + size * .9f;
        for (float[] q : new float[][]{user(g, u, v), user(g, u + w, v), user(g, u, v + h), user(g, u + w, v + h)}) grow(bb, q, stamp ? size * .1f : 0);
        StringBuilder ap = new StringBuilder();
        if (covers != null) {
            ap.append(rgb(fill)).append(" rg\n");
            for (int j = 0; j + 3 < covers.length; j += 4) {
                ap.append(poly(g, covers[j], covers[j + 1], covers[j + 2], covers[j + 3])).append(" f\n");
                grow(bb, user(g, covers[j], covers[j + 1]), 0); grow(bb, user(g, covers[j + 2], covers[j + 3]), 0);
            }
        }
        if (stamp) ap.append(f(size * .1f)).append(" w ").append(rgb(color)).append(" RG ").append(poly(g, u, v, u + w, v + h)).append(" S\n");
        float[] o = user(g, u + pad, base), ax = user(g, u + pad + 1, base), ay = user(g, u + pad, base - 1);
        ap.append("BT /Helv ").append(f(size)).append(" Tf ").append(rgb(color)).append(" rg ");
        if (stamp) ap.append(rgb(color)).append(" RG ").append(f(size * .04f)).append(" w 2 Tr ");
        ap.append(f(ax[0] - o[0])).append(' ').append(f(ax[1] - o[1])).append(' ').append(f(ay[0] - o[0])).append(' ').append(f(ay[1] - o[1]))
                .append(' ').append(f(o[0])).append(' ').append(f(o[1])).append(" Tm\n");
        Charset win = Charset.forName("windows-1252");
        for (int k = 0; k < ls.length; k++) ap.append(k == 0 ? "" : "0 " + f(-size * 1.25f) + " Td ").append('<').append(hex(ls[k].getBytes(win))).append("> Tj\n");
        annot(page, bb, "/Subtype /FreeText /Contents " + utf16(text) + " /DA (/Helv " + f(size) + " Tf " + rgb(color) + " rg) /Border [0 0 " + (stamp ? f(size * .1f) : "0") + "]",
                ap.append("ET").toString(), "<< /Font << /Helv << /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >> >> >>");
    }
    /** A displayed-coordinates rectangle as a closed path in PDF user space (any page rotation). */
    static String poly(float[] g, float l, float t, float r, float b) {
        float[][] c = {user(g, l, t), user(g, r, t), user(g, r, b), user(g, l, b)};
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < 4; i++) s.append(f(c[i][0])).append(' ').append(f(c[i][1])).append(i == 0 ? " m " : " l ");
        return s.append('h').toString();
    }
    /** Underline (kind 1), strike-out (2) or squiggly line (3) along text rectangles r, like {@link #highlight}. */
    void markup(int page, int kind, int color, float[] r, String text) {
        float[] g = geom(page), bb = bbox();
        StringBuilder qp = new StringBuilder(), ap = new StringBuilder(rgb(color) + " RG 1 J 1 j\n");
        for (int j = 0; j + 3 < r.length; j += 4) {
            float l = r[j], t = r[j + 1], rt = r[j + 2], bt = r[j + 3], h = bt - t, lw = Math.max(.5f, h * .07f);
            for (float[] q : new float[][]{user(g, l, t), user(g, rt, t), user(g, l, bt), user(g, rt, bt)}) { grow(bb, q, lw); qp.append(f(q[0])).append(' ').append(f(q[1])).append(' '); }
            ap.append(f(lw)).append(" w ");
            if (kind == 3) {
                float step = Math.max(1, h / 5); boolean up = true;
                for (float x = l; x <= rt + step / 2; x += step, up = !up) {
                    float[] q = user(g, Math.min(x, rt), up ? bt - h * .2f : bt - h * .04f);
                    ap.append(f(q[0])).append(' ').append(f(q[1])).append(x == l ? " m " : " l ");
                }
            } else {
                float y = kind == 2 ? t + h * .55f : bt - h * .1f; float[] p0 = user(g, l, y), p1 = user(g, rt, y);
                ap.append(f(p0[0])).append(' ').append(f(p0[1])).append(" m ").append(f(p1[0])).append(' ').append(f(p1[1])).append(" l ");
            }
            ap.append("S\n");
        }
        if (qp.length() == 0) return;
        annot(page, bb, "/Subtype " + (kind == 2 ? "/StrikeOut" : kind == 3 ? "/Squiggly" : "/Underline") + " /C [" + rgb(color) + "] /Contents " + utf16(text)
                + " /QuadPoints [" + qp + "]", ap.toString(), "<< >>");
    }
    /**
     * Picture with its top-left corner at (u,v), w x h points as displayed. jpeg: data is a JPEG file, embedded as it is;
     * otherwise data is 8-bit RGB pixels and alpha (or null) 8-bit opacity, both deflated here.
     */
    void image(int page, float u, float v, float w, float h, byte[] data, boolean jpeg, int pw, int ph, byte[] alpha) {
        float[] g = geom(page), bb = bbox();
        for (float[] q : new float[][]{user(g, u, v), user(g, u + w, v), user(g, u, v + h), user(g, u + w, v + h)}) grow(bb, q, 0);
        String dims = "/Type /XObject /Subtype /Image /Width " + pw + " /Height " + ph + " /BitsPerComponent 8 ";
        int sm = alpha == null ? 0 : streamBytes(dims + "/ColorSpace /DeviceGray /Filter /FlateDecode", deflate(alpha));
        int im = streamBytes(dims + "/ColorSpace /DeviceRGB /Filter " + (jpeg ? "/DCTDecode" : "/FlateDecode") + (sm > 0 ? " /SMask " + sm + " 0 R" : ""), jpeg ? data : deflate(data));
        float[] o = user(g, u, v + h), ax = user(g, u + 1, v + h), ay = user(g, u, v + h - 1); // the picture's bottom-left corner and its axes
        String ap = "q " + f((ax[0] - o[0]) * w) + " " + f((ax[1] - o[1]) * w) + " " + f((ay[0] - o[0]) * h) + " " + f((ay[1] - o[1]) * h) + " " + f(o[0]) + " " + f(o[1]) + " cm /Im Do Q";
        annot(page, bb, "/Subtype /Stamp /Name /Image", ap, "<< /XObject << /Im " + im + " 0 R >> >>");
    }
    int streamBytes(String dict, byte[] data) {
        byte[] h = ("<< " + dict + " /Length " + data.length + " >>\nstream\n").getBytes(L1), t = "\nendstream".getBytes(L1), body = new byte[h.length + data.length + t.length];
        System.arraycopy(h, 0, body, 0, h.length); System.arraycopy(data, 0, body, h.length, data.length); System.arraycopy(t, 0, body, h.length + data.length, t.length);
        int n = next++; added.put(n, new Object[]{0, body}); return n;
    }
    static byte[] deflate(byte[] d) {
        Deflater z = new Deflater(); z.setInput(d); z.finish();
        ByteArrayOutputStream o = new ByteArrayOutputStream(); byte[] buf = new byte[65536];
        while (!z.finished()) o.write(buf, 0, z.deflate(buf));
        z.end(); return o.toByteArray();
    }

    /** Original bytes + incremental update (new annotations, updated page /Annots, xref, trailer). */
    void write(OutputStream os) throws IOException {
        b.writeTo(os);
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        if (size > 0 && b.get(size - 1) != '\n' && b.get(size - 1) != '\r') o.write('\n');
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
        long base = size;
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
        if (xr >= 10_000_000_000L) throw new IOException("annotations can't be added to a PDF this large (10 GB or more)"); // xref offsets have 10 digits
        x.append(" >>\nstartxref\n").append(xr).append("\n%%EOF\n");
        o.write(x.toString().getBytes(L1));
        o.writeTo(os);
    }
    static void ser(Object o, StringBuilder s) {
        if (o instanceof Map) { s.append("<<"); for (Map.Entry<?, ?> e : ((Map<?, ?>) o).entrySet()) { s.append(e.getKey()).append(' '); ser(e.getValue(), s); s.append(' '); } s.append(">>"); }
        else if (o instanceof List) { s.append('['); for (Object v : (List<?>) o) { ser(v, s); s.append(' '); } s.append(']'); }
        else if (o instanceof Ref) s.append(((Ref) o).n).append(' ').append(((Ref) o).g).append(" R");
        else if (o instanceof byte[]) s.append('<').append(hex((byte[]) o)).append('>');
        else if (o instanceof Double) s.append(exact((Double) o));
        else if (o instanceof String || o instanceof Boolean) s.append(o);
        else s.append("null");
    }

    // ---------- new files: chosen pages of one or more documents; pictures ----------
    /** Sequential writer of a new PDF: objects in any order, classic xref table at the end. */
    static final class Out {
        final OutputStream os; long pos; final ArrayList<Long> offs = new ArrayList<>();
        Out(OutputStream os) throws IOException { this.os = os; w("%PDF-1.7\n%âãÏÓ\n"); }
        int alloc() { offs.add(-1L); return offs.size(); }
        void w(String s) throws IOException { byte[] x = s.getBytes(L1); os.write(x); pos += x.length; }
        void w(byte[] x, int off, int len) throws IOException { os.write(x, off, len); pos += len; }
        void begin(int n) throws IOException { offs.set(n - 1, pos); w(n + " 0 obj\n"); }
        void obj(int n, Object v) throws IOException { begin(n); StringBuilder s = new StringBuilder(); ser(v, s); w(s.append("\nendobj\n").toString()); }
        void stream(int n, Map<String, Object> d, Buf a, long off, int len) throws IOException {
            d.put("/Length", (double) len);
            begin(n); StringBuilder s = new StringBuilder(); ser(d, s); w(s.append("\nstream\n").toString());
            byte[] buf = new byte[1 << 16];
            for (int done = 0; done < len; ) { int k = Math.min(buf.length, len - done); a.get(off + done, buf, 0, k); w(buf, 0, k); done += k; }
            w("\nendstream\nendobj\n");
        }
        void finish(int root, Object info) throws IOException {
            long xr = pos;
            if (xr >= 10_000_000_000L) throw new IOException("the new PDF would be too large (10 GB or more)"); // xref offsets have 10 digits
            StringBuilder x = new StringBuilder("xref\n0 ").append(offs.size() + 1).append("\n0000000000 65535 f\r\n");
            for (long v : offs) x.append(v < 0 ? "0000000000 65535 f\r\n" : String.format(Locale.ROOT, "%010d 00000 n\r\n", v));
            x.append("trailer\n<< /Size ").append(offs.size() + 1).append(" /Root ").append(root).append(" 0 R");
            if (info instanceof Ref) x.append(" /Info ").append(((Ref) info).n).append(" 0 R");
            w(x.append(" >>\nstartxref\n").append(xr).append("\n%%EOF\n").toString());
            os.flush();
        }
    }
    /** Copies objects between files once each, renumbered; references to pages left out (and to the old page tree) become null. */
    static final class Copier {
        final Out o; final ArrayDeque<Object[]> todo = new ArrayDeque<>();
        final IdentityHashMap<PdfLite, HashMap<Integer, Integer>> objs = new IdentityHashMap<>(), pages = new IdentityHashMap<>();
        PdfLite first; HashSet<Integer> gone = new HashSet<>(); // form fields of the first document that are only on pages left out
        Copier(Out o) { this.o = o; }
        Object copy(PdfLite L, Object v) {
            if (v instanceof Ref) {
                int on = ((Ref) v).n;
                Integer pg = pages.get(L).get(on);
                if (pg != null) return new Ref(pg, 0);
                if (L.pageIndex.containsKey(on) || !L.obj.containsKey(on) || L == first && gone.contains(on)) return null;
                Map<String, Object> d = L.dict(v);
                if (d != null && "/Pages".equals(d.get("/Type"))) return null;
                HashMap<Integer, Integer> m = objs.get(L);
                Integer nn = m.get(on);
                if (nn == null) { nn = o.alloc(); m.put(on, nn); todo.add(new Object[]{L, on, nn}); }
                return new Ref(nn, 0);
            }
            if (v instanceof Map) {
                LinkedHashMap<String, Object> m = new LinkedHashMap<>();
                for (Map.Entry<?, ?> e : ((Map<?, ?>) v).entrySet()) {
                    Object x = copy(L, e.getValue());
                    if (x instanceof List && ("/Kids".equals(e.getKey()) || "/Fields".equals(e.getKey()) || "/CO".equals(e.getKey()))) ((List<?>) x).removeIf(java.util.Objects::isNull);
                    if (x != null) m.put((String) e.getKey(), x);
                }
                return m;
            }
            if (v instanceof List) { ArrayList<Object> l = new ArrayList<>(); for (Object x : (List<?>) v) l.add(copy(L, x)); return l; }
            return v;
        }
        void drain() throws IOException {
            for (Object[] t; (t = todo.poll()) != null; ) {
                PdfLite L = (PdfLite) t[0]; Object v = L.obj.get((Integer) t[1]); int nn = (Integer) t[2];
                if (v instanceof Stream) {
                    Stream st = (Stream) v; LinkedHashMap<String, Object> d = new LinkedHashMap<>();
                    for (Map.Entry<String, Object> e : st.d.entrySet()) if (!"/Length".equals(e.getKey())) { Object x = copy(L, e.getValue()); if (x != null) d.put(e.getKey(), x); }
                    o.stream(nn, d, st.a, st.off, st.len);
                } else o.obj(nn, copy(L, v));
            }
        }
    }
    /** Like {@link #inherit} but unresolved, so a shared indirect object stays shared in a copy. */
    Object inheritRaw(Map<String, Object> d, String k) {
        for (int i = 0; d != null && i < 32; i++) { Object v = d.get(k); if (v != null) return v; d = dict(d.get("/Parent")); }
        return null;
    }
    /**
     * Writes a new PDF holding the listed pages in order: {PdfLite doc, Integer page index, Integer extra rotation} or
     * {null, Float width, Float height} for a blank page. Pages keep their content, resources, annotations and links;
     * links to pages left out are dropped. Outline, named destinations and form fields come from the first document
     * (the fields that are on a page listed; an XFA form, which describes all pages in a way of its own, is dropped).
     * Every object is copied once and renumbered, so pages left out are really gone from the file. Returns the page count.
     */
    static int assemble(List<Object[]> spec, OutputStream os) throws IOException {
        Out o = new Out(os); Copier c = new Copier(o);
        int cat = o.alloc(), root = o.alloc(), blank = 0;
        int[] num = new int[spec.size()];
        PdfLite first = null;
        for (int s = 0; s < spec.size(); s++) {
            num[s] = o.alloc();
            PdfLite L = (PdfLite) spec.get(s)[0];
            if (L == null) continue;
            if (L.encrypted()) throw new IOException("encrypted PDF");
            int pi = (Integer) spec.get(s)[1];
            if (pi < 0 || pi >= L.pages.size()) throw new IOException("no page " + (pi + 1));
            if (first == null) first = L;
            c.objs.computeIfAbsent(L, x -> new HashMap<>());
            c.pages.computeIfAbsent(L, x -> new HashMap<>()).putIfAbsent(L.pages.get(pi), num[s]);
        }
        Map<String, Object> fc = first == null ? null : first.dict(first.trailer.get("/Root")), form = fc == null ? null : first.dict(fc.get("/AcroForm"));
        c.first = first;
        if (form != null) {
            HashSet<Integer> here = new HashSet<>();
            for (int pg : first.pages) {
                List<?> an = first.list(first.dict(new Ref(pg, 0)).get("/Annots")); boolean in = c.pages.get(first).containsKey(pg);
                if (an != null) for (Object x : an) if (x instanceof Ref) (in ? here : c.gone).add(((Ref) x).n);
            }
            c.gone.removeAll(here);
            List<?> fs = first.list(form.get("/Fields")); if (fs != null) for (Object x : fs) first.unused(x, c.gone, 0);
        }
        ArrayList<Object> kids = new ArrayList<>();
        for (int s = 0; s < spec.size(); s++) {
            Object[] e = spec.get(s); PdfLite L = (PdfLite) e[0];
            LinkedHashMap<String, Object> d = new LinkedHashMap<>();
            d.put("/Type", "/Page");
            if (L == null) {
                if (blank == 0) { blank = o.alloc(); o.begin(blank); o.w("<< /Length 0 >>\nstream\n\nendstream\nendobj\n"); }
                d.put("/MediaBox", new ArrayList<>(Arrays.asList(0d, 0d, (double) (Float) e[1], (double) (Float) e[2])));
                d.put("/Resources", new LinkedHashMap<String, Object>()); d.put("/Contents", new Ref(blank, 0));
            } else {
                Map<String, Object> src = L.dict(new Ref(L.pages.get((Integer) e[1]), 0));
                for (Map.Entry<String, Object> x : src.entrySet()) {
                    String k = x.getKey();
                    if (k.equals("/Type") || k.equals("/Parent") || k.equals("/Thumb") || k.equals("/B") || k.equals("/StructParents") || k.equals("/Rotate")) continue;
                    Object v = c.copy(L, x.getValue());
                    if (v != null) d.put(k, v);
                }
                for (String k : new String[]{"/Resources", "/MediaBox", "/CropBox"})
                    if (!d.containsKey(k)) { Object v = c.copy(L, L.inheritRaw(src, k)); if (v != null) d.put(k, v); }
                if (!d.containsKey("/Resources")) d.put("/Resources", new LinkedHashMap<String, Object>());
                int rot = (((int) num(L.inherit(src, "/Rotate")) + (Integer) e[2]) % 360 + 360) % 360;
                if (rot != 0) d.put("/Rotate", (double) rot);
            }
            d.put("/Parent", new Ref(root, 0));
            o.obj(num[s], d);
            kids.add(new Ref(num[s], 0));
        }
        LinkedHashMap<String, Object> cd = new LinkedHashMap<>();
        cd.put("/Type", "/Catalog"); cd.put("/Pages", new Ref(root, 0));
        if (form != null) { LinkedHashMap<String, Object> f = new LinkedHashMap<>(form); f.remove("/XFA"); Object v = c.copy(first, f); if (v != null) cd.put("/AcroForm", v); }
        if (fc != null) for (String k : new String[]{"/Outlines", "/Names", "/Dests", "/OCProperties", "/PageMode", "/PageLayout", "/ViewerPreferences", "/Lang"}) {
            Object v = c.copy(first, fc.get(k));
            if (v != null) cd.put(k, v);
        }
        Object info = first == null ? null : c.copy(first, first.trailer.get("/Info"));
        o.obj(cat, cd);
        LinkedHashMap<String, Object> pd = new LinkedHashMap<>();
        pd.put("/Type", "/Pages"); pd.put("/Kids", kids); pd.put("/Count", (double) kids.size());
        o.obj(root, pd);
        c.drain();
        o.finish(cat, info);
        return kids.size();
    }
    /** Whether form field x is not on any page kept: gone has the fields shown only on pages left out, and gets the fields that hold nothing but such ones. */
    boolean unused(Object x, HashSet<Integer> gone, int depth) {
        if (!(x instanceof Ref) || depth > 32) return false;
        if (gone.contains(((Ref) x).n)) return true;
        Map<String, Object> d = dict(x); List<?> k = d == null ? null : list(d.get("/Kids"));
        if (k == null || k.isEmpty()) return false;
        boolean all = true; for (Object y : k) all &= unused(y, gone, depth + 1);
        if (all) gone.add(((Ref) x).n);
        return all;
    }
    /** A new PDF with one page per picture {byte[] JPEG, Integer width, Integer height} (null = skip), each page the picture's shape, long side 842 pt. */
    static int imagesPdf(int count, IntFunction<Object[]> img, OutputStream os) throws IOException {
        Out o = new Out(os);
        int cat = o.alloc(), root = o.alloc();
        StringBuilder kids = new StringBuilder();
        int pages = 0;
        for (int i = 0; i < count; i++) {
            Object[] m = img.apply(i);
            if (m == null) continue;
            byte[] jpg = (byte[]) m[0]; int w = (Integer) m[1], h = (Integer) m[2];
            float s = 842f / Math.max(1, Math.max(w, h)), W = w * s, H = h * s;
            int im = o.alloc(), cs = o.alloc(), pg = o.alloc();
            o.begin(im); o.w("<< /Type /XObject /Subtype /Image /Width " + w + " /Height " + h + " /ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter /DCTDecode /Length " + jpg.length + " >>\nstream\n");
            o.w(jpg, 0, jpg.length); o.w("\nendstream\nendobj\n");
            String c = "q " + f(W) + " 0 0 " + f(H) + " 0 0 cm /Im Do Q";
            o.begin(cs); o.w("<< /Length " + c.length() + " >>\nstream\n" + c + "\nendstream\nendobj\n");
            o.begin(pg); o.w("<< /Type /Page /Parent " + root + " 0 R /MediaBox [0 0 " + f(W) + " " + f(H) + "] /Resources << /XObject << /Im " + im + " 0 R >> >> /Contents " + cs + " 0 R >>\nendobj\n");
            kids.append(pg).append(" 0 R "); pages++;
        }
        o.begin(root); o.w("<< /Type /Pages /Kids [" + kids + "] /Count " + pages + " >>\nendobj\n");
        o.begin(cat); o.w("<< /Type /Catalog /Pages " + root + " 0 R >>\nendobj\n");
        o.finish(cat, null);
        return pages;
    }

    /** Minimal PDF syntax parser: names are "/Name" strings, strings are byte[], numbers Double. */
    static final class P {
        final Buf a; final long n; long i; int depth; // depth: arrays and dictionaries open, so deep nesting can't exhaust the stack
        P(Buf a, long i) { this.a = a; n = a.n; this.i = i; }
        P(ByteBuffer a, int i) { this(new Buf(a), i); }
        P(byte[] a, int i) { this(ByteBuffer.wrap(a), i); }
        int c(long k) { return a.get(k); }
        String str(long s, long e) { byte[] t = new byte[(int) (e - s)]; a.get(s, t, 0, t.length); return new String(t, L1); }
        long find(String k, long from) {
            outer:
            for (long x = Math.max(0, from); x <= n - k.length(); x++) {
                for (int j = 0; j < k.length(); j++) if (c(x + j) != k.charAt(j)) continue outer;
                return x;
            }
            return -1;
        }
        static boolean ws(int c) { return c == 32 || c == 10 || c == 13 || c == 9 || c == 12 || c == 0; }
        static boolean delim(int c) { return ws(c) || c == '(' || c == ')' || c == '<' || c == '>' || c == '[' || c == ']' || c == '{' || c == '}' || c == '/' || c == '%'; }
        void skip() { while (i < n) { int x = c(i); if (x == '%') { while (i < n && c(i) != 10 && c(i) != 13) i++; } else if (ws(x)) i++; else return; } }
        boolean at(String k) { if (i + k.length() > n) return false; for (int j = 0; j < k.length(); j++) if (c(i + j) != k.charAt(j)) return false; return true; }
        @SuppressWarnings("unchecked")
        Object obj() {
            Object v = val(); skip();
            if (!(v instanceof Map) || !at("stream")) return v;
            i += 6;
            if (i < n && c(i) == 13) i++;
            if (i < n && c(i) == 10) i++;
            Map<String, Object> d = (Map<String, Object>) v;
            long len = -1;
            if (d.get("/Length") instanceof Double) {
                len = (long) (double) (Double) d.get("/Length");
                P q = new P(a, Math.min(n, Math.max(i, i + len))); q.skip();
                if (len < 0 || i + len > n || !q.at("endstream")) len = -1;
            }
            if (len < 0) { long e = find("endstream", i); len = (e < 0 ? n : e) - i; }
            Stream s = new Stream(d, a, i, len); i += len;
            return s;
        }
        Object val() {
            skip();
            if (i >= n) return null;
            int c = c(i);
            if (c == '<' && i + 1 < n && c(i + 1) == '<') {
                i += 2; LinkedHashMap<String, Object> d = new LinkedHashMap<>();
                if (depth >= 256) return d; // too deep to be a real document: the rest is read flat
                depth++;
                try {
                    while (true) {
                        skip();
                        if (i >= n) return d;
                        if (c(i) == '>') { i = Math.min(n, i + 2); return d; }
                        long s0 = i; Object k = val();
                        if (i == s0) i++;
                        if (k instanceof String && ((String) k).startsWith("/")) d.put((String) k, val());
                    }
                } finally { depth--; }
            }
            if (c == '[') {
                i++; ArrayList<Object> l = new ArrayList<>();
                if (depth >= 256) return l;
                depth++;
                try {
                    while (true) {
                        skip();
                        if (i >= n) return l;
                        if (c(i) == ']') { i++; return l; }
                        long s0 = i; Object v = val();
                        if (i == s0) i++; else l.add(v);
                    }
                } finally { depth--; }
            }
            if (c == '(') {
                i++; ByteArrayOutputStream o = new ByteArrayOutputStream(); int depth = 1;
                while (i < n) {
                    int x = c(i++);
                    if (x == '\\' && i < n) {
                        int y = c(i++);
                        if (y >= '0' && y <= '7') { int v = y - '0'; for (int k = 0; k < 2 && i < n && c(i) >= '0' && c(i) <= '7'; k++) v = v * 8 + c(i++) - '0'; o.write(v); }
                        else if (y == 13) { if (i < n && c(i) == 10) i++; }
                        else if (y != 10) o.write(y == 'n' ? 10 : y == 'r' ? 13 : y == 't' ? 9 : y == 'b' ? 8 : y == 'f' ? 12 : y);
                    } else if (x == '(') { depth++; o.write(x); }
                    else if (x == ')') { if (--depth == 0) break; o.write(x); }
                    else o.write(x);
                }
                return o.toByteArray();
            }
            if (c == '<') {
                i++; ByteArrayOutputStream o = new ByteArrayOutputStream(); int hi = -1;
                while (i < n && c(i) != '>') {
                    int h = Character.digit((char) c(i++), 16);
                    if (h < 0) continue;
                    if (hi < 0) hi = h; else { o.write(hi * 16 + h); hi = -1; }
                }
                if (hi >= 0) o.write(hi * 16);
                i++;
                return o.toByteArray();
            }
            if (c == '/') { long s0 = i++; while (i < n && !delim(c(i))) i++; return str(s0, i); }
            if (delim(c)) { i++; return null; }
            long s0 = i;
            while (i < n && !delim(c(i))) i++;
            String t = str(s0, i);
            char f = t.charAt(0);
            if ((f >= '0' && f <= '9') || f == '-' || f == '+' || f == '.') {
                double d;
                try { d = Double.parseDouble(t); } catch (NumberFormatException e) { return 0d; }
                if (f >= '0' && f <= '9' && t.indexOf('.') < 0) { // maybe "num gen R"
                    long save = i; skip(); long g0 = i;
                    while (i < n && c(i) >= '0' && c(i) <= '9') i++;
                    if (i > g0 && i - g0 < 7) {
                        int g = Integer.parseInt(str(g0, i)); skip();
                        if (i < n && c(i) == 'R' && (i + 1 >= n || delim(c(i + 1)))) { i++; return new Ref((int) d, g); }
                    }
                    i = save;
                }
                return d;
            }
            return "true".equals(t) ? Boolean.TRUE : "false".equals(t) ? Boolean.FALSE : null;
        }
    }
}
