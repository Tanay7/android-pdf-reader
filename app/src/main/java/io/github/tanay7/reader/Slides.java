package io.github.tanay7.reader;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapShader;
import android.graphics.BlurMaskFilter;
import android.graphics.ColorFilter;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.pdf.PdfDocument;
import android.text.Layout;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.style.AbsoluteSizeSpan;
import android.text.style.AlignmentSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.LeadingMarginSpan;
import android.text.style.LineHeightSpan;
import android.text.style.ScaleXSpan;
import android.text.style.StrikethroughSpan;
import android.text.style.TypefaceSpan;
import android.text.style.UnderlineSpan;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.IntConsumer;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import javax.xml.parsers.DocumentBuilderFactory;

/**
 * PowerPoint (.pptx) slides drawn as they look: backgrounds, pictures, shapes, lines, text with its sizes, colours,
 * alignment and bullets, tables and SmartArt, with what each slide's layout and master give it; and what a slide
 * show and a search need: titles, speaker notes, text, hidden slides, how each slide comes on. The parts are read
 * from a .pptx file (a zip) or from parts made from an old .ppt file (Src). One thread at a time (synchronized).
 * Shapes take their outlines from the preset definitions of ECMA-376 (Geom); Calibri, Cambria, Arial and Times New
 * Roman are drawn with fonts of the same widths bundled with the app (Carlito, Caladea, Liberation).
 * Not drawn: animations, video and audio (their poster picture is drawn), 3-D effects, glow. EMF and WMF pictures are
 * played by Metafile.
 */
final class Slides {
    static final Set<String> TYPES = Set.of("pptx", "pptm", "ppsx", "ppsm", "potx", "potm", "ppt", "pps", "pot");
    static final String R = "http://schemas.openxmlformats.org/officeDocument/2006/relationships";
    static final float EMU = 12700f; // per point

    /** Where the parts are read from: a .pptx file, or parts made from an old .ppt file. size: -1 if there is no such part. */
    interface Src { long size(String part); InputStream open(String part) throws IOException; }
    static Src zip(ZipFile z) {
        return new Src() {
            public long size(String part) { ZipEntry e = Docs.find(z, part); return e == null ? -1 : e.getSize(); }
            public InputStream open(String part) throws IOException { ZipEntry e = Docs.find(z, part); if (e == null) throw new IOException("no " + part); return z.getInputStream(e); }
        };
    }
    static Src parts(Map<String, byte[]> m) {
        return new Src() {
            public long size(String part) { byte[] b = m.get(part); return b == null ? -1 : b.length; }
            public InputStream open(String part) throws IOException { byte[] b = m.get(part); if (b == null) throw new IOException("no " + part); return new ByteArrayInputStream(b); }
        };
    }
    private final Src z;
    /** Slide size in points. */
    final float w, h;
    /** The slides' parts, in show order. */
    final List<String> slides = new ArrayList<>();
    private final Element defStyle;
    private final Map<String, Part> parts = new HashMap<>(); // layouts and masters, kept
    private final Map<String, Part> recent = new LinkedHashMap<>(16, .75f, true); // slides: the few drawn last
    private final Map<String, Bitmap> pics = new LinkedHashMap<>(16, .75f, true);
    private final Map<String, int[]> dims = new HashMap<>(); // a picture's own size in pixels
    private long picBytes;
    /** Parts whose text was edited here, as they are now (read before the file's own). */
    final Map<String, byte[]> edits = new LinkedHashMap<>();
    /** Where the text boxes and table cells of each slide drawn were: {txBody, box in points}, in the order drawn (topmost last). */
    private final Map<Integer, List<Object[]>> boxes = new HashMap<>();
    private ArrayList<Object[]> rec; private android.graphics.Matrix recBase; private String recPart;

    Slides(ZipFile z) throws IOException { this(zip(z)); }
    Slides(Src z) throws IOException {
        this.z = z;
        Element p = xml("ppt/presentation.xml");
        if (p == null) throw new IOException("not a valid PowerPoint file");
        Element sz = kid(p, "sldSz");
        w = num(at(sz, "cx"), 9144000) / EMU; h = num(at(sz, "cy"), 6858000) / EMU;
        Map<String, String> rels = rels("ppt/presentation.xml");
        for (Element id : kids(kid(p, "sldIdLst"))) { String t = rels.get(id.getAttributeNS(R, "id")); if (t != null && z.size(t) >= 0) slides.add(t); }
        defStyle = kid(p, "defaultTextStyle");
    }

    // ---------- parts ----------
    /** A slide, layout or master: its XML, relationships, and the part above it (slide → layout → master). */
    final class Part {
        final String name; final Element root; final Map<String, String> rels; Part up;
        Map<String, Integer> colors = new HashMap<>(); String major = "", minor = ""; Element fmt; // the master's theme
        final Map<String, String> map = new HashMap<>(); // colour map: bg1 → lt1...
        Part(String name, Element root) { this.name = name; this.root = root; rels = rels(name); }
        Part master() { Part p = this; while (p.up != null) p = p.up; return p; }
    }
    Part part(String name) {
        if (name == null) return null;
        boolean slide = slides.contains(name);
        Part p = slide ? recent.get(name) : parts.get(name);
        if (p != null) return p;
        Element root = xml(name);
        if (root == null) return null;
        p = new Part(name, root);
        if (!slide) parts.put(name, p);
        else { recent.put(name, p); if (recent.size() > 8) recent.remove(recent.keySet().iterator().next()); }
        // up: a slide's layout, a layout's master (a master links to its layouts too: those are not followed)
        String up = name.contains("/slideMasters/") ? null : rel(p, name.contains("/slideLayouts/") ? "/slideMaster" : "/slideLayout");
        if (up != null && !up.equals(name)) p.up = part(up);
        for (Part q = p.up; q != null; q = q.up) if (q == p) { p.up = null; break; } // a damaged file's loop
        Part m = p.master();
        if (m == p) { // a master: its theme and colour map
            Element t = xml(rel(p, "/theme"));
            Element cs = path(t, "themeElements", "clrScheme");
            for (Element c : kids(cs)) p.colors.put(c.getLocalName(), base(first(c), p, 0, 0xFF000000));
            p.major = String.valueOf(at(path(t, "themeElements", "fontScheme", "majorFont", "latin"), "typeface"));
            p.minor = String.valueOf(at(path(t, "themeElements", "fontScheme", "minorFont", "latin"), "typeface"));
            p.fmt = path(t, "themeElements", "fmtScheme");
        }
        Element cm = kid(root, "clrMap"); if (cm == null) cm = path(root, "clrMapOvr", "overrideClrMapping");
        if (cm != null) for (String k : new String[]{"bg1", "tx1", "bg2", "tx2"}) { String v = at(cm, k); if (v != null) p.map.put(k, v); }
        return p;
    }
    /** The first relationship of p whose type ends with one of these. */
    String rel(Part p, String... types) { return rel(p.name, types); }
    String rel(String part, String... types) {
        Element x = xml(rp(part));
        for (Element r : kids(x)) for (String t : types) if (String.valueOf(at(r, "Type")).endsWith(t) && !"External".equals(at(r, "TargetMode")) && at(r, "Target") != null) return resolve(part, at(r, "Target"));
        return null;
    }
    static String rp(String part) { int s = part.lastIndexOf('/'); return part.substring(0, s + 1) + "_rels/" + part.substring(s + 1) + ".rels"; }
    Map<String, String> rels(String part) {
        HashMap<String, String> out = new HashMap<>();
        for (Element r : kids(xml(rp(part)))) if (!"External".equals(at(r, "TargetMode")) && at(r, "Target") != null) out.put(at(r, "Id"), resolve(part, at(r, "Target")));
        return out;
    }
    /** A relationship's target as a part name: relative to the part's folder, or from the root. */
    static String resolve(String part, String target) {
        if (target.startsWith("/")) return target.substring(1);
        ArrayList<String> p = new ArrayList<>(List.of(part.split("/"))); p.remove(p.size() - 1);
        for (String s : target.split("/")) { if (s.equals("..")) { if (!p.isEmpty()) p.remove(p.size() - 1); } else if (!s.equals(".") && !s.isEmpty()) p.add(s); }
        return String.join("/", p);
    }
    Element xml(String part) {
        if (part == null) return null;
        byte[] e = edits.get(part);
        if (e != null) try { return parse(new ByteArrayInputStream(e)); } catch (Exception ex) { return null; }
        long n = z.size(part);
        if (n < 0 || n > 64L << 20) return null;
        try (InputStream in = z.open(part)) { return parse(in); } catch (Exception ex) { return null; }
    }
    static Element parse(InputStream in) throws Exception {
        DocumentBuilderFactory f = DocumentBuilderFactory.newInstance(); f.setNamespaceAware(true);
        try { f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true); } catch (Exception ignored) { }
        f.setExpandEntityReferences(false);
        Document d = f.newDocumentBuilder().parse(in);
        return d.getDocumentElement();
    }

    // ---------- XML helpers ----------
    static Element kid(Element e, String n) {
        if (e == null) return null;
        for (Node c = e.getFirstChild(); c != null; c = c.getNextSibling()) if (c instanceof Element && n.equals(c.getLocalName())) return (Element) c;
        return null;
    }
    static Element path(Element e, String... names) { for (String n : names) e = kid(e, n); return e; }
    static List<Element> kids(Element e) {
        if (e == null) return Collections.emptyList();
        ArrayList<Element> out = new ArrayList<>();
        for (Node c = e.getFirstChild(); c != null; c = c.getNextSibling()) if (c instanceof Element) out.add((Element) c);
        return out;
    }
    static Element first(Element e) { List<Element> k = kids(e); return k.isEmpty() ? null : k.get(0); }
    static String at(Element e, String n) { return e == null || !e.hasAttribute(n) ? null : e.getAttribute(n); }
    static float num(String s, float def) { try { return s == null ? def : Float.parseFloat(s.trim()); } catch (NumberFormatException e) { return def; } }
    static boolean on(String s) { return "1".equals(s) || "true".equals(s); }
    /** Any descendant named n. */
    static Element find(Element e, String n) {
        for (Element k : kids(e)) { if (n.equals(k.getLocalName())) return k; Element f = find(k, n); if (f != null) return f; }
        return null;
    }

    // ---------- colours ----------
    /** The colour an element such as a:solidFill holds (its first child), ARGB; def if it holds none. */
    int color(Element holder, Part p, int ph, int def) { Element c = first(holder); return c == null ? def : base(c, p, ph, def); }
    int base(Element c, Part p, int ph, int def) {
        if (c == null) return def;
        int v;
        switch (c.getLocalName()) {
            case "srgbClr": v = 0xFF000000 | hex(at(c, "val")); break;
            case "sysClr": v = 0xFF000000 | hex(at(c, "lastClr") != null ? at(c, "lastClr") : "window".equals(at(c, "val")) ? "FFFFFF" : "000000"); break;
            case "schemeClr": v = scheme(at(c, "val"), p, ph); break;
            case "prstClr": v = preset(at(c, "val")); break;
            case "scrgbClr": v = 0xFF000000 | lin(at(c, "r")) << 16 | lin(at(c, "g")) << 8 | lin(at(c, "b")); break;
            case "hslClr": v = hsl(num(at(c, "hue"), 0) / 60000f / 360f, num(at(c, "sat"), 0) / 100000f, num(at(c, "lum"), 0) / 100000f, 255); break;
            default: return def;
        }
        return mods(v, c);
    }
    int scheme(String k, Part p, int ph) {
        if (k == null || k.equals("phClr")) return ph;
        Part m = p == null ? null : p.master();
        if (m == null) return 0xFF000000;
        String d = k.equals("bg1") ? "lt1" : k.equals("tx1") ? "dk1" : k.equals("bg2") ? "lt2" : k.equals("tx2") ? "dk2" : null;
        if (d != null) { for (Part q = p; q != null; q = q.up) if (q.map.containsKey(k)) { d = q.map.get(k); break; } }
        else d = k;
        Integer v = m.colors.get(d);
        return v != null ? v : 0xFF000000;
    }
    static int hex(String s) { try { return Integer.parseInt(s, 16) & 0xFFFFFF; } catch (Exception e) { return 0; } }
    static int lin(String s) { return srgb(num(s, 0) / 100000f); }
    /** A colour channel 0-255 in linear light 0-1, and back. */
    static float linear(int c) { float v = c / 255f; return v <= .04045f ? v / 12.92f : (float) Math.pow((v + .055) / 1.055, 2.4); }
    static int srgb(float l) { l = Math.max(0, Math.min(1, l)); return clamp(Math.round(255 * (l <= .0031308f ? 12.92f * l : (float) (1.055 * Math.pow(l, 1 / 2.4) - .055)))); }
    static int preset(String s) {
        switch (String.valueOf(s)) {
            case "white": return 0xFFFFFFFF; case "red": return 0xFFFF0000; case "green": return 0xFF008000; case "blue": return 0xFF0000FF;
            case "yellow": return 0xFFFFFF00; case "gray": case "grey": return 0xFF808080; case "orange": return 0xFFFFA500; default: return 0xFF000000;
        }
    }
    /** Colour modifiers: alpha, luminance and saturation changes, tint (toward white) and shade (toward black). */
    static int mods(int v, Element c) {
        int a = v >>> 24; float[] hl = null;
        for (Element m : kids(c)) {
            float x = num(at(m, "val"), 100000) / 100000f;
            switch (m.getLocalName()) {
                case "alpha": a = Math.round(255 * x); break;
                case "alphaMod": a = Math.round(a * x); break;
                case "lumMod": case "lumOff": case "satMod": {
                    if (hl == null) hl = hsl(v);
                    if (m.getLocalName().equals("lumMod")) hl[2] *= x; else if (m.getLocalName().equals("lumOff")) hl[2] += x; else hl[1] *= x;
                    hl[1] = Math.max(0, Math.min(1, hl[1])); hl[2] = Math.max(0, Math.min(1, hl[2]));
                    v = hsl(hl[0], hl[1], hl[2], 255); break;
                }
                case "tint": hl = null; v = each(v, ch -> srgb(linear(ch) * x + 1 - x)); break; // as PowerPoint: in linear light
                case "shade": hl = null; v = each(v, ch -> srgb(linear(ch) * x)); break;
                default:
            }
        }
        return a << 24 | v & 0xFFFFFF;
    }
    interface Ch { int f(int c); }
    static int each(int v, Ch f) { return 0xFF000000 | clamp(f.f(v >> 16 & 255)) << 16 | clamp(f.f(v >> 8 & 255)) << 8 | clamp(f.f(v & 255)); }
    static int clamp(int c) { return Math.max(0, Math.min(255, c)); }
    static float[] hsl(int v) {
        float r = (v >> 16 & 255) / 255f, g = (v >> 8 & 255) / 255f, b = (v & 255) / 255f;
        float mx = Math.max(r, Math.max(g, b)), mn = Math.min(r, Math.min(g, b)), l = (mx + mn) / 2, d = mx - mn, hh = 0, s = 0;
        if (d > 0) {
            s = l > .5f ? d / (2 - mx - mn) : d / (mx + mn);
            hh = mx == r ? (g - b) / d + (g < b ? 6 : 0) : mx == g ? (b - r) / d + 2 : (r - g) / d + 4; hh /= 6;
        }
        return new float[]{hh, s, l};
    }
    static int hsl(float hh, float s, float l, int a) {
        float q = l < .5f ? l * (1 + s) : l + s - l * s, p = 2 * l - q;
        return a << 24 | clamp(Math.round(hue(p, q, hh + 1 / 3f) * 255)) << 16 | clamp(Math.round(hue(p, q, hh) * 255)) << 8 | clamp(Math.round(hue(p, q, hh - 1 / 3f) * 255));
    }
    static float hue(float p, float q, float t) {
        if (t < 0) t += 1; if (t > 1) t -= 1;
        return t < 1 / 6f ? p + (q - p) * 6 * t : t < .5f ? q : t < 2 / 3f ? p + (q - p) * (2 / 3f - t) * 6 : p;
    }

    // ---------- editing text ----------
    /** A text box (txBody) of the slide being drawn, at r on c: where it is on the slide, kept for editing. */
    void record(Canvas c, Element tx, RectF r, Part p) {
        if (rec == null || tx == null || p == null || !p.name.equals(recPart)) return;
        try { android.graphics.Matrix k = c.getMatrix(); k.postConcat(recBase); RectF b = new RectF(r); k.mapRect(b); rec.add(new Object[]{tx, b}); }
        catch (RuntimeException ignored) { } // a canvas that keeps no matrix
    }
    /** Where the parts come from: a .pptx file, or an old .ppt file read by Ppt. */
    Src src() { return z; }
    /** The text boxes of slide i as last drawn, {txBody, box in points}: the topmost last. */
    synchronized List<Object[]> boxes(int i) { List<Object[]> b = boxes.get(i); return b == null ? Collections.emptyList() : new ArrayList<>(b); }
    /** A part's XML as it is now. */
    String raw(String part) throws IOException {
        byte[] e = edits.get(part);
        if (e != null) return new String(e, java.nio.charset.StandardCharsets.UTF_8);
        try (InputStream in = z.open(part)) { return new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8); }
    }
    /** Where text box tx (an element of part's XML as read) is in its XML x: {start, end}, or null. */
    static int[] locate(String x, Element tx) {
        org.w3c.dom.NodeList all = tx.getOwnerDocument().getElementsByTagNameNS("*", "txBody"); int n = -1;
        for (int k = 0; k < all.getLength(); k++) if (all.item(k) == tx) { n = k; break; }
        if (n < 0) return null;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("<([\\w.-]+:)?txBody(?=[\\s/>])").matcher(x);
        for (int k = 0; m.find(); k++) if (k == n) return new int[]{m.start(), Word.end(x, m.start(), (m.group(1) == null ? "" : m.group(1)) + "txBody")};
        return null;
    }
    /** The text of text box tx of slide i, as lines (SlideText), or null if it can't be found. */
    synchronized String text(int i, Element tx) throws IOException {
        String x = raw(slides.get(i)); int[] at = locate(x, tx);
        return at == null ? null : SlideText.lines(x.substring(at[0], at[1]));
    }
    /** Text box tx of slide i with its text changed to edited (lines): the slide's XML rewritten, in edits. */
    synchronized void edit(int i, Element tx, String edited) throws IOException {
        String name = slides.get(i), x = raw(name); int[] at = locate(x, tx);
        if (at == null) throw new IOException("this text box could not be found");
        String now = x.substring(0, at[0]) + SlideText.apply(x.substring(at[0], at[1]), edited) + x.substring(at[1]);
        Word.wellFormed(now);
        byte[] x2 = now.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        if (z instanceof Ppt) ((Ppt) z).check(Map.of(name, x2)); // an old .ppt: refused now if it couldn't be saved (text of the master...), not when saving
        edits.put(name, x2);
        recent.remove(name); boxes.remove(i);
    }

    /**
     * The presentation at src (zf: open as a zip; null: an old .ppt) with the texts edited here, whole, into out; then
     * read again: every edited slide must show what it shows here. A .pptx file is written again with the changed slide
     * parts, every other part copied; an old .ppt gets the changes added after its other records (Ppt.save, Cfb), as
     * PowerPoint's quick save adds them.
     */
    synchronized void save(ZipFile zf, java.io.File src, java.io.File out) throws IOException {
        if (zf != null) {
            HashMap<String, byte[]> made = new HashMap<>(); // the changed parts, by their names in this file
            for (Map.Entry<String, byte[]> e : edits.entrySet()) { ZipEntry p = Docs.find(zf, e.getKey()); if (p != null) made.put(p.getName(), e.getValue()); }
            try (java.util.zip.ZipOutputStream o = new java.util.zip.ZipOutputStream(new java.io.BufferedOutputStream(new java.io.FileOutputStream(out), 1 << 16))) {
                for (java.util.Enumeration<? extends java.util.zip.ZipEntry> en = zf.entries(); en.hasMoreElements(); ) {
                    java.util.zip.ZipEntry e = en.nextElement(), n = new java.util.zip.ZipEntry(e.getName());
                    if (e.getTime() != -1) n.setTime(e.getTime());
                    o.putNextEntry(n);
                    byte[] b = made.get(e.getName());
                    if (b != null) o.write(b); else try (InputStream in = zf.getInputStream(e)) { in.transferTo(o); }
                    o.closeEntry();
                }
            }
            try (ZipFile b = new ZipFile(out)) { check(open(b)); }
        } else {
            java.nio.file.Files.copy(src.toPath(), out.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            byte[][] st = ((Ppt) z).save(edits);
            if (st != null) Cfb.replace(out, Map.of("PowerPoint Document", st[0], "Current User", st[1]));
            try (java.io.FileInputStream in = new java.io.FileInputStream(out)) { check(open(Ppt.open(Docs.cfb(PdfLite.Buf.map(in.getChannel()))))); }
        }
    }
    private void check(Slides saved) throws IOException {
        if (!saved.slides.equals(slides)) throw new IOException("the saved file doesn't read back as it should");
        for (String p : edits.keySet()) if (!texts(raw(p)).equals(texts(saved.raw(p)))) throw new IOException("the changed text doesn't read back as it should");
    }
    /** The texts of a part's XML: of each text box and table cell, as lines. */
    static List<String> texts(String x) {
        ArrayList<String> out = new ArrayList<>(); java.util.regex.Matcher m = java.util.regex.Pattern.compile("<([\\w.-]+:)?txBody(?=[\\s/>])").matcher(x);
        for (int at = 0; m.find(at); ) { int e = Word.end(x, m.start(), (m.group(1) == null ? "" : m.group(1)) + "txBody"); out.add(SlideText.lines(x.substring(m.start(), e))); at = e; }
        return out;
    }

    // ---------- drawing ----------
    int count() { return slides.size(); }

    /** Slide i on c, in points (c is scaled for anything else). */
    synchronized void draw(int i, Canvas c) {
        Part s = part(slides.get(i)), l = s == null ? null : s.up, m = l == null ? null : l.up;
        if (s == null) return;
        rec = new ArrayList<>(); recPart = s.name; recBase = new android.graphics.Matrix();
        if (!c.getMatrix().invert(recBase)) rec = null;
        try { drawParts(i, c, s, l, m); } finally { if (rec != null) boxes.put(i, rec); rec = null; }
    }
    private void drawParts(int i, Canvas c, Part s, Part l, Part m) {
        c.save(); c.clipRect(0, 0, w, h);
        background(c, s);
        boolean show = !"0".equals(at(s.root, "showMasterSp"));
        if (m != null && show && (l == null || !"0".equals(at(l.root, "showMasterSp")))) tree(c, path(m.root, "cSld", "spTree"), m, i, false);
        if (l != null && l != m && show) tree(c, path(l.root, "cSld", "spTree"), l, i, false);
        tree(c, path(s.root, "cSld", "spTree"), s, i, true);
        c.restore();
    }
    void background(Canvas c, Part s) {
        for (Part p = s; p != null; p = p.up) {
            Element bg = path(p.root, "cSld", "bg");
            if (bg == null) continue;
            Element pr = kid(bg, "bgPr"), ref = kid(bg, "bgRef");
            RectF r = new RectF(0, 0, w, h); Path all = new Path(); all.addRect(r, Path.Direction.CW);
            if (pr != null) fill(c, all, r, fillOf(pr), p, 0);
            else if (ref != null) {
                int col = color(ref, p, 0, 0xFFFFFFFF), idx = (int) num(at(ref, "idx"), 0);
                Element f = idx >= 1001 ? nth(kid(p.master().fmt, "bgFillStyleLst"), idx - 1001) : idx > 0 ? nth(kid(p.master().fmt, "fillStyleLst"), idx - 1) : null;
                fill(c, all, r, f, p, col); // no theme fill: the colour itself
            }
            return;
        }
        c.drawColor(0xFFFFFFFF);
    }
    static Element nth(Element list, int i) { List<Element> k = kids(list); return i >= 0 && i < k.size() ? k.get(i) : null; }

    /** The shapes of a shape tree; placeholders only from a slide (on layouts and masters they are prompts). */
    void tree(Canvas c, Element t, Part p, int slide, boolean ph) {
        for (Element e : kids(t)) {
            try { shape(c, e, p, slide, ph); } catch (RuntimeException ignored) { } // one bad shape doesn't lose the slide
        }
    }
    void shape(Canvas c, Element e, Part p, int slide, boolean ph) {
        String n = e.getLocalName();
        if (n.equals("AlternateContent")) { Element f = kid(e, "Fallback"); if (f == null || kids(f).isEmpty()) f = kid(e, "Choice"); tree(c, f, p, slide, ph); return; }
        Element nv = first(e), cnv = kid(nv, "cNvPr"), place = path(nv, "nvPr", "ph");
        if (cnv != null && on(at(cnv, "hidden"))) return;
        if (place != null && !ph) return;
        switch (n) {
            case "sp": case "cxnSp": sp(c, e, p, slide, place); break;
            case "pic": pic(c, e, p, place); break;
            case "grpSp": {
                Element x = path(e, "grpSpPr", "xfrm");
                c.save();
                if (x != null) {
                    RectF r = rect(x), ch = new RectF(num(at(kid(x, "chOff"), "x"), 0) / EMU, num(at(kid(x, "chOff"), "y"), 0) / EMU, 0, 0);
                    ch.right = ch.left + num(at(kid(x, "chExt"), "cx"), r.width() * EMU) / EMU; ch.bottom = ch.top + num(at(kid(x, "chExt"), "cy"), r.height() * EMU) / EMU;
                    turn(c, x, r);
                    c.translate(r.left, r.top);
                    c.scale(ch.width() > 0 ? r.width() / ch.width() : 1, ch.height() > 0 ? r.height() / ch.height() : 1);
                    c.translate(-ch.left, -ch.top);
                }
                tree(c, e, p, slide, ph);
                c.restore(); break;
            }
            case "graphicFrame": frame(c, e, p, slide); break;
            default:
        }
    }
    static RectF rect(Element x) {
        float l = num(at(kid(x, "off"), "x"), 0) / EMU, t = num(at(kid(x, "off"), "y"), 0) / EMU;
        return new RectF(l, t, l + num(at(kid(x, "ext"), "cx"), 0) / EMU, t + num(at(kid(x, "ext"), "cy"), 0) / EMU);
    }
    /** Rotation and flips of a shape's xfrm around its centre. */
    static void turn(Canvas c, Element x, RectF r) {
        float rot = num(at(x, "rot"), 0) / 60000f;
        if (rot != 0) c.rotate(rot, r.centerX(), r.centerY());
        if (on(at(x, "flipH")) || on(at(x, "flipV"))) c.scale(on(at(x, "flipH")) ? -1 : 1, on(at(x, "flipV")) ? -1 : 1, r.centerX(), r.centerY());
    }

    /** The placeholders a slide's (or layout's) placeholder takes its place, look and text styles from: layout, then master. */
    List<Element> inherited(Part p, Element ph) {
        ArrayList<Element> out = new ArrayList<>();
        String type = at(ph, "type"), idx = at(ph, "idx");
        for (Part q = p.up; q != null; q = q.up) {
            boolean master = q.up == null;
            Element hit = null, byType = null;
            for (Element s : kids(path(q.root, "cSld", "spTree"))) {
                Element h2 = path(first(s), "nvPr", "ph");
                if (h2 == null) continue;
                String t2 = at(h2, "type");
                if (!master && idx != null && idx.equals(at(h2, "idx"))) { hit = s; break; }
                if (byType == null && kind(type, master).equals(kind(t2, master))) byType = s;
            }
            if (hit == null) hit = byType;
            if (hit != null) { out.add(hit); Element h2 = path(first(hit), "nvPr", "ph"); type = at(h2, "type"); idx = at(h2, "idx"); }
        }
        return out;
    }
    /** A placeholder type as matched: on a master, every kind of body text is "body". */
    static String kind(String t, boolean master) {
        if (t == null) t = "obj";
        if (t.equals("ctrTitle")) return "title";
        if (master && (t.equals("obj") || t.equals("subTitle") || t.equals("body"))) return "body";
        return t;
    }
    /** The master's text style for a placeholder type. */
    Element txStyle(Part p, String type) {
        Element st = path(p.master().root, "txStyles");
        if (type == null) return null;
        switch (type) {
            case "title": case "ctrTitle": return kid(st, "titleStyle");
            case "body": case "subTitle": case "obj": return kid(st, "bodyStyle");
            default: return kid(st, "otherStyle");
        }
    }

    void sp(Canvas c, Element sp, Part p, int slide, Element ph) {
        List<Element> inh = ph == null ? Collections.emptyList() : inherited(p, ph);
        Element pr = kid(sp, "spPr"), x = kid(pr, "xfrm");
        for (int i = 0; x == null && i < inh.size(); i++) x = path(inh.get(i), "spPr", "xfrm");
        if (x == null) return;
        RectF r = rect(x);
        Element style = kid(sp, "style");
        c.save(); turn(c, x, r);
        record(c, kid(sp, "txBody"), r, p);
        Element geo = kid(pr, "prstGeom") != null || kid(pr, "custGeom") != null ? pr : null;
        for (int i = 0; geo == null && i < inh.size(); i++) { Element q = kid(inh.get(i), "spPr"); if (kid(q, "prstGeom") != null || kid(q, "custGeom") != null) geo = q; }
        Geom g = Geom.of(geo, r);
        Path outline = new Path(), filled = new Path();
        for (Geom.Part q : g.parts) { if (q.stroke) outline.addPath(q.path); if (q.fill > 0) filled.addPath(q.path); }
        Element f = fillOf(pr);
        for (int i = 0; f == null && i < inh.size(); i++) f = fillOf(kid(inh.get(i), "spPr"));
        int phc = 0;
        if (f == null && style != null) { Element ref = kid(style, "fillRef"); phc = color(ref, p, 0, 0); int idx = (int) num(at(ref, "idx"), 0); if (idx > 0) f = nth(kid(p.master().fmt, idx >= 1001 ? "bgFillStyleLst" : "fillStyleLst"), idx >= 1001 ? idx - 1001 : idx - 1); }
        Element ln = kid(pr, "ln");
        for (int i = 0; ln == null && i < inh.size(); i++) ln = path(inh.get(i), "spPr", "ln");
        int lc = 0; Element th = null;
        if (style != null) {
            Element ref = kid(style, "lnRef"); lc = color(ref, p, 0, 0); int idx = (int) num(at(ref, "idx"), 0);
            th = idx > 0 ? nth(kid(p.master().fmt, "lnStyleLst"), idx - 1) : null;
        }
        Element lf = fillOf(ln) != null ? fillOf(ln) : th != null ? fillOf(th) : null;
        boolean fills = f != null && !f.getLocalName().equals("noFill"), lines = lf != null && !lf.getLocalName().equals("noFill");
        Element sh = kid(effects(pr, inh, style, p), "outerShdw");
        if (sh != null && (fills || lines)) shadow(c, fills ? filled : null, outline, lineWidth(ln, th), sh, p, x);
        if (f != null) for (Geom.Part q : g.parts) if (q.fill > 0) { fill(c, q.path, r, f, p, phc); if (q.fill > 1 && fills) shade(c, q.path, q.fill); }
        if (ln == null) ln = th; else if (th != null && fillOf(ln) == null) { line(c, outline, ln, th, p, lc, g); ln = null; }
        if (ln != null) line(c, outline, ln, null, p, lc, g);
        c.restore();
        Element tx = kid(sp, "txBody");
        if (tx == null) return;
        int fc = style != null && kid(style, "fontRef") != null ? color(kid(style, "fontRef"), p, 0, 0) : 0;
        ArrayList<Element> lists = new ArrayList<>(), bodies = new ArrayList<>();
        lists.add(kid(tx, "lstStyle")); bodies.add(kid(tx, "bodyPr"));
        for (Element q : inh) { lists.add(path(q, "txBody", "lstStyle")); bodies.add(path(q, "txBody", "bodyPr")); }
        if (ph != null) { String t = at(ph, "type"); for (Element q : inh) if (at(path(first(q), "nvPr", "ph"), "type") != null) t = at(path(first(q), "nvPr", "ph"), "type"); lists.add(txStyle(p, t == null ? "obj" : t)); }
        else { lists.add(defStyle); lists.add(txStyle(p, "other")); }
        Element tx2 = kid(sp, "txXfrm"); // a SmartArt shape's text box
        RectF tr = tx2 != null ? rect(tx2) : g.text;
        c.save(); float rot = num(at(tx2 != null ? tx2 : x, "rot"), 0) / 60000f; RectF pv = tx2 != null ? tr : r; if (rot != 0) c.rotate(rot, pv.centerX(), pv.centerY()); // round the shape's centre
        if (tx2 == null && on(at(x, "flipV"))) c.rotate(180, r.centerX(), r.centerY());
        text(c, tx, tr, p, slide, lists, bodies, fc, null);
        c.restore();
    }

    /** The fill element of shape properties (solidFill, gradFill, blipFill, pattFill, noFill), or null to inherit. */
    static Element fillOf(Element pr) {
        for (Element k : kids(pr)) switch (k.getLocalName()) { case "solidFill": case "gradFill": case "blipFill": case "pattFill": case "noFill": case "grpFill": return k; default: }
        return null;
    }
    /** Fills path with f (a plain colour def when f is null). */
    void fill(Canvas c, Path path, RectF r, Element f, Part p, int def) {
        Paint pt = new Paint(Paint.ANTI_ALIAS_FLAG); pt.setStyle(Paint.Style.FILL);
        String k = f == null ? "solid" : f.getLocalName();
        switch (k) {
            case "noFill": case "grpFill": return;
            case "solid": pt.setColor(def); break;
            case "solidFill": pt.setColor(color(f, p, def, 0xFF000000)); break;
            case "pattFill": pt.setColor(color(kid(f, "fgClr"), p, def, 0xFF000000)); break;
            case "gradFill": {
                List<Element> gs = kids(kid(f, "gsLst"));
                if (gs.isEmpty()) return;
                int[] cols = new int[Math.max(2, gs.size())]; float[] pos = new float[cols.length];
                for (int i = 0; i < gs.size(); i++) { cols[i] = color(gs.get(i), p, def, 0xFF000000); pos[i] = num(at(gs.get(i), "pos"), 0) / 100000f; }
                if (gs.size() == 1) { cols[1] = cols[0]; pos[1] = 1; }
                sortStops(cols, pos);
                Element lin = kid(f, "lin"), pa = kid(f, "path");
                if (pa != null) pt.setShader(new RadialGradient(r.centerX(), r.centerY(), Math.max(1, (float) Math.hypot(r.width(), r.height()) / 2), cols, pos, Shader.TileMode.CLAMP));
                else {
                    double a = Math.toRadians(lin != null ? num(at(lin, "ang"), 0) / 60000f : 90);
                    float dx = (float) Math.cos(a) * r.width() / 2, dy = (float) Math.sin(a) * r.height() / 2;
                    pt.setShader(new LinearGradient(r.centerX() - dx, r.centerY() - dy, r.centerX() + dx, r.centerY() + dy, cols, pos, Shader.TileMode.CLAMP));
                }
                break;
            }
            case "blipFill": {
                Bitmap b = picture(p, kid(f, "blip"), r);
                if (b == null) return;
                Paint bp = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG); bp.setAlpha(alpha(kid(f, "blip"))); bp.setColorFilter(tone(kid(f, "blip")));
                Element tile = kid(f, "tile");
                int[] d = tile == null ? null : dims.get(p.rels.get(kid(f, "blip").getAttributeNS(R, "embed")));
                if (d != null) { // a texture: the picture at its own size (96 dots an inch), scaled as it says, over and over from the shape's corner
                    Matrix mx = new Matrix();
                    mx.setScale(d[0] * .75f * num(at(tile, "sx"), 100000) / 100000f / b.getWidth(), d[1] * .75f * num(at(tile, "sy"), 100000) / 100000f / b.getHeight());
                    mx.postTranslate(r.left + num(at(tile, "tx"), 0) / EMU, r.top + num(at(tile, "ty"), 0) / EMU);
                    BitmapShader sh = new BitmapShader(b, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT); sh.setLocalMatrix(mx);
                    bp.setShader(sh); c.drawPath(path, bp); return;
                }
                c.save(); c.clipPath(path);
                c.drawBitmap(b, crop(kid(f, "srcRect"), b), r, bp);
                c.restore(); return;
            }
            default: return;
        }
        c.drawPath(path, pt);
    }
    static void sortStops(int[] cols, float[] pos) {
        for (int i = 1; i < pos.length; i++) for (int j = i; j > 0 && pos[j] < pos[j - 1]; j--) {
            float t = pos[j]; pos[j] = pos[j - 1]; pos[j - 1] = t; int u = cols[j]; cols[j] = cols[j - 1]; cols[j - 1] = u;
        }
    }
    /** Outlines path with line properties ln (theme line th for what ln leaves out); arrowheads at an open line's ends (g). */
    void line(Canvas c, Path path, Element ln, Element th, Part p, int ph, Geom g) {
        Element f = fillOf(ln); if (f == null && th != null) f = fillOf(th);
        if (f == null || f.getLocalName().equals("noFill")) return;
        Paint pt = new Paint(Paint.ANTI_ALIAS_FLAG); pt.setStyle(Paint.Style.STROKE);
        pt.setColor(f.getLocalName().equals("solidFill") ? color(f, p, ph, 0xFF000000) : f.getLocalName().equals("gradFill") ? color(first(kid(f, "gsLst")), p, ph, 0xFF000000) : ph);
        float wd = lineWidth(ln, th);
        pt.setStrokeWidth(wd);
        String cap = at(ln, "cap") != null ? at(ln, "cap") : at(th, "cap");
        pt.setStrokeCap("rnd".equals(cap) ? Paint.Cap.ROUND : "sq".equals(cap) ? Paint.Cap.SQUARE : Paint.Cap.BUTT);
        Element join = null; for (Element e : new Element[]{ln, th}) for (String k : new String[]{"round", "bevel", "miter"}) if (join == null) join = kid(e, k);
        pt.setStrokeJoin(join == null || join.getLocalName().equals("round") ? Paint.Join.ROUND : join.getLocalName().equals("bevel") ? Paint.Join.BEVEL : Paint.Join.MITER);
        String dash = at(kid(ln, "prstDash"), "val"); if (dash == null) dash = at(kid(th, "prstDash"), "val");
        float[] d = dash(dash);
        if (d != null) {
            float u = Math.max(.5f, wd);
            for (int i = 0; i < d.length; i++) d[i] *= u;
            if (pt.getStrokeCap() != Paint.Cap.BUTT) for (int i = 0; i < d.length; i += 2) { d[i] = Math.max(.01f, d[i] - u); d[i + 1] += u; } // round and square ends reach past each dash
            pt.setPathEffect(new DashPathEffect(d, 0));
        }
        c.drawPath(path, pt);
        if (g == null || g.closed) return;
        Paint fp = new Paint(Paint.ANTI_ALIAS_FLAG); fp.setColor(pt.getColor()); fp.setStyle(Paint.Style.FILL);
        Element he = kid(ln, "headEnd") != null ? kid(ln, "headEnd") : kid(th, "headEnd"), te = kid(ln, "tailEnd") != null ? kid(ln, "tailEnd") : kid(th, "tailEnd");
        if (g.head != null) head(c, he, g.head, wd, fp, pt);
        if (g.tail != null) head(c, te, g.tail, wd, fp, pt);
    }
    static float lineWidth(Element ln, Element th) { return Math.max(.25f, num(at(ln, "w"), th != null ? num(at(th, "w"), 9525) : 9525) / EMU); }
    /** A preset dash pattern, in line widths (dash, gap...); null: solid. */
    static float[] dash(String d) {
        if (d == null) return null;
        switch (d) {
            case "dot": return new float[]{1, 3};
            case "dash": return new float[]{4, 3};
            case "lgDash": return new float[]{8, 3};
            case "dashDot": return new float[]{4, 3, 1, 3};
            case "lgDashDot": return new float[]{8, 3, 1, 3};
            case "lgDashDotDot": return new float[]{8, 3, 1, 3, 1, 3};
            case "sysDash": return new float[]{3, 1};
            case "sysDot": return new float[]{1, 1};
            case "sysDashDot": return new float[]{3, 1, 1, 1};
            case "sysDashDotDot": return new float[]{3, 1, 1, 1, 1, 1};
            default: return null;
        }
    }
    /** An arrowhead (triangle, stealth, diamond, oval or open arrow) at end {x, y, from x, from y}, sized by the line's width as PowerPoint sizes them. */
    static void head(Canvas c, Element e, float[] end, float wd, Paint fill, Paint stroke) {
        String type = at(e, "type");
        if (type == null || type.equals("none") || Float.isNaN(end[2])) return;
        float x = end[0], y = end[1], dx = x - end[2], dy = y - end[3], n = (float) Math.hypot(dx, dy);
        if (n < 1e-4f) return;
        float ux = dx / n, uy = dy / n, lw = Math.max(wd, 2); // a thin line's arrowhead is sized as a 2 pt line's
        float len = lw * size(at(e, "len")), half = lw * size(at(e, "w")) / 2;
        Path t = new Path();
        switch (type) {
            case "oval": c.save(); c.rotate((float) Math.toDegrees(Math.atan2(uy, ux)), x, y); c.drawOval(x - len / 2, y - half, x + len / 2, y + half, fill); c.restore(); return;
            case "diamond": t.moveTo(x + ux * len / 2, y + uy * len / 2); t.lineTo(x - uy * half, y + ux * half); t.lineTo(x - ux * len / 2, y - uy * len / 2); t.lineTo(x + uy * half, y - ux * half); t.close(); break;
            case "arrow": {
                Paint o = new Paint(stroke); o.setPathEffect(null); o.setStrokeJoin(Paint.Join.MITER);
                t.moveTo(x - ux * len - uy * half, y - uy * len + ux * half); t.lineTo(x, y); t.lineTo(x - ux * len + uy * half, y - uy * len - ux * half);
                c.drawPath(t, o); return;
            }
            case "stealth": t.moveTo(x, y); t.lineTo(x - ux * len - uy * half, y - uy * len + ux * half); t.lineTo(x - ux * len * .6f, y - uy * len * .6f); t.lineTo(x - ux * len + uy * half, y - uy * len - ux * half); t.close(); break;
            default: t.moveTo(x, y); t.lineTo(x - ux * len - uy * half, y - uy * len + ux * half); t.lineTo(x - ux * len + uy * half, y - uy * len - ux * half); t.close(); // triangle
        }
        c.drawPath(t, fill);
    }
    static float size(String s) { return "sm".equals(s) ? 2 : "lg".equals(s) ? 5 : 3; }
    /** A lighter or darker part of a shape (a cube's sides, a folded corner): the shape's fill, with white or black over it. */
    static void shade(Canvas c, Path path, int mode) {
        Paint pt = new Paint(Paint.ANTI_ALIAS_FLAG);
        pt.setColor(mode == 2 ? 0x66FFFFFF : mode == 3 ? 0x33FFFFFF : mode == 4 ? 0x66000000 : 0x33000000);
        c.drawPath(path, pt);
    }
    /** A shape's effects: its own (an empty list: none), else what it inherits, else the theme's effect style its style names. */
    Element effects(Element pr, List<Element> inh, Element style, Part p) {
        Element e = kid(pr, "effectLst");
        for (int i = 0; e == null && i < inh.size(); i++) e = path(inh.get(i), "spPr", "effectLst");
        if (e != null || kid(pr, "effectDag") != null) return e;
        int idx = (int) num(at(kid(style, "effectRef"), "idx"), 0);
        return idx > 0 ? kid(nth(kid(p.master().fmt, "effectStyleLst"), idx - 1), "effectLst") : null;
    }
    /**
     * An outer shadow under a shape: its filled part (or else its outline), moved dist along dir and blurred. Unless
     * it turns with the shape, the shadow keeps its direction on the slide (x: the shape's xfrm, which c is turned by).
     */
    void shadow(Canvas c, Path fill, Path outline, float lineW, Element sh, Part p, Element x) {
        int col = color(sh, p, 0, 0x80000000);
        if (col >>> 24 == 0) return;
        float dist = num(at(sh, "dist"), 0) / EMU, blur = num(at(sh, "blurRad"), 0) / EMU;
        double dir = Math.toRadians(num(at(sh, "dir"), 0) / 60000f);
        if (!on(at(sh, "rotWithShape")) && x != null) dir -= Math.toRadians(num(at(x, "rot"), 0) / 60000f);
        float dx = (float) (dist * Math.cos(dir)), dy = (float) (dist * Math.sin(dir));
        if (x != null && !on(at(sh, "rotWithShape"))) { if (on(at(x, "flipH"))) dx = -dx; if (on(at(x, "flipV"))) dy = -dy; }
        Paint pt = new Paint(Paint.ANTI_ALIAS_FLAG); pt.setColor(col);
        if (blur > .1f) pt.setMaskFilter(new BlurMaskFilter(blur * .8f, BlurMaskFilter.Blur.NORMAL));
        c.save(); c.translate(dx, dy);
        if (fill != null) c.drawPath(fill, pt); else { pt.setStyle(Paint.Style.STROKE); pt.setStrokeWidth(lineW); c.drawPath(outline, pt); }
        c.restore();
    }

    // ---------- pictures ----------
    void pic(Canvas c, Element e, Part p, Element ph) {
        Element pr = kid(e, "spPr"), x = kid(pr, "xfrm");
        if (x == null && ph != null) for (Element q : inherited(p, ph)) if ((x = path(q, "spPr", "xfrm")) != null) break;
        if (x == null) return;
        RectF r = rect(x);
        Element bf = kid(e, "blipFill");
        Bitmap b = picture(p, kid(bf, "blip"), r);
        c.save(); turn(c, x, r);
        Geom g = Geom.of(pr, r);
        Path outline = new Path(); for (Geom.Part q : g.parts) outline.addPath(q.path);
        Element ln = kid(pr, "ln");
        Element sh = kid(effects(pr, Collections.emptyList(), kid(e, "style"), p), "outerShdw");
        if (sh != null && b != null) shadow(c, outline, outline, 0, sh, p, x);
        if (b != null) {
            c.save();
            Element pg = kid(pr, "prstGeom");
            if (kid(pr, "custGeom") != null || pg != null && !"rect".equals(at(pg, "prst"))) c.clipPath(outline);
            Paint bp = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG); bp.setAlpha(alpha(kid(bf, "blip"))); bp.setColorFilter(tone(kid(bf, "blip")));
            c.drawBitmap(b, crop(kid(bf, "srcRect"), b), r, bp);
            c.restore();
        }
        if (ln != null) line(c, outline, ln, null, p, 0, g);
        c.restore();
    }
    /** A picture's colour effects: greyscale, brightness and contrast. */
    static ColorFilter tone(Element blip) {
        ColorMatrix m = null;
        if (kid(blip, "grayscl") != null) { m = new ColorMatrix(); m.setSaturation(0); }
        Element lum = kid(blip, "lum");
        if (lum != null) {
            float br = num(at(lum, "bright"), 0) / 100000f, ct = num(at(lum, "contrast"), 0) / 100000f;
            float k = ct >= 0 ? 1 / Math.max(.01f, 1 - ct) : 1 + ct, t = 127.5f * (1 - k) + br * 255;
            ColorMatrix l = new ColorMatrix(new float[]{k, 0, 0, 0, t, 0, k, 0, 0, t, 0, 0, k, 0, t, 0, 0, 0, 1, 0});
            if (m == null) m = l; else m.postConcat(l);
        }
        return m == null ? null : new ColorMatrixColorFilter(m);
    }
    static int alpha(Element blip) { Element a = kid(blip, "alphaModFix"); return a == null ? 255 : Math.round(255 * num(at(a, "amt"), 100000) / 100000f); }
    static Rect crop(Element s, Bitmap b) {
        float l = num(at(s, "l"), 0) / 100000f, t = num(at(s, "t"), 0) / 100000f, rr = num(at(s, "r"), 0) / 100000f, bb = num(at(s, "b"), 0) / 100000f;
        int W = b.getWidth(), H = b.getHeight();
        Rect out = new Rect(Math.round(W * l), Math.round(H * t), Math.round(W * (1 - rr)), Math.round(H * (1 - bb)));
        if (out.width() <= 0 || out.height() <= 0) out.set(0, 0, W, H);
        return out;
    }
    /** The picture a blip refers to, decoded about twice as large as it is drawn (pictures Android can't decode: null). */
    Bitmap picture(Part p, Element blip, RectF r) {
        String part = blip == null ? null : p.rels.get(blip.getAttributeNS(R, "embed"));
        if (part == null) return null;
        long size = z.size(part);
        if (size < 0 || size > 256L << 20) return null;
        try {
            byte[] data; try (InputStream in = z.open(part)) { data = in.readAllBytes(); }
            int want = Math.max(64, Math.min(2400, Math.round(Math.max(r.width(), r.height()) * 2.5f)));
            String key; Bitmap b;
            if (Metafile.is(data)) { // a Windows metafile (EMF, WMF): played at about the size a photo is decoded at
                float[] ms = Metafile.size(data);
                if (ms == null) return null;
                dims.put(part, new int[]{Math.max(1, Math.round(ms[0])), Math.max(1, Math.round(ms[1]))});
                key = part + "@m" + want;
                if ((b = pics.get(key)) != null) return b;
                b = Metafile.bitmap(data, want);
            } else {
                BitmapFactory.Options o = new BitmapFactory.Options(); o.inJustDecodeBounds = true;
                BitmapFactory.decodeByteArray(data, 0, data.length, o);
                if (o.outWidth <= 0 || o.outHeight <= 0) return null;
                dims.put(part, new int[]{o.outWidth, o.outHeight});
                int sample = 1; while (Math.max(o.outWidth, o.outHeight) / (sample * 2) >= want) sample *= 2;
                key = part + "@" + sample;
                if ((b = pics.get(key)) != null) return b;
                o = new BitmapFactory.Options(); o.inSampleSize = sample;
                b = BitmapFactory.decodeByteArray(data, 0, data.length, o);
            }
            if (b == null) return null;
            pics.put(key, b); picBytes += b.getAllocationByteCount();
            while (picBytes > 48L << 20 && pics.size() > 1) { // the pictures used most recently are kept (logos on every slide)
                Map.Entry<String, Bitmap> old = pics.entrySet().iterator().next();
                picBytes -= old.getValue().getAllocationByteCount(); pics.remove(old.getKey());
            }
            return b;
        } catch (IOException | OutOfMemoryError ex) { return null; }
    }

    // ---------- tables, SmartArt, charts ----------
    void frame(Canvas c, Element e, Part p, int slide) {
        Element x = kid(e, "xfrm"), gd = path(e, "graphic", "graphicData");
        if (x == null || gd == null) return;
        RectF r = rect(x);
        Element tbl = kid(gd, "tbl");
        if (tbl != null) { table(c, tbl, r, p, slide); return; }
        String uri = String.valueOf(at(gd, "uri"));
        if (uri.endsWith("/diagram")) { // SmartArt: the drawing PowerPoint saved with it
            String dr = diagram(gd, p.rels);
            Element d = xml(dr);
            if (d != null) {
                Part dp = new Part(dr, d); dp.up = p;
                c.save(); c.translate(r.left, r.top); tree(c, kid(d, "spTree"), dp, slide, true); c.restore();
                return;
            }
        }
        Element pic = find(gd, "pic"); // an embedded object's picture
        if (pic != null) { pic(c, pic, p, null); return; }
        if (uri.endsWith("/chart")) { // drawn from the values saved with it
            Element ch = kid(gd, "chart");
            Element space = ch == null ? null : xml(p.rels.get(ch.getAttributeNS(R, "id")));
            if (space != null) try { c.save(); Charts.draw(this, c, r, space, p); c.restore(); return; }
            catch (RuntimeException ex) { c.restore(); android.util.Log.w(PdfView.TAG, "chart: " + ex); }
        }
        if (uri.endsWith("/chart") || uri.endsWith("/chartex")) {
            Paint b = new Paint(Paint.ANTI_ALIAS_FLAG); b.setStyle(Paint.Style.STROKE); b.setColor(0xFFBBBBBB); b.setStrokeWidth(.75f);
            c.drawRect(r, b);
            TextPaint t = new TextPaint(Paint.ANTI_ALIAS_FLAG); t.setColor(0xFF888888); t.setTextSize(Math.max(8, Math.min(14, r.height() / 8)));
            c.drawText("Chart (not shown here)", r.left + 6, r.top + t.getTextSize() + 4, t);
        }
    }
    /** A SmartArt graphic's drawing part (PowerPoint saves one with it), from its data part. */
    String diagram(Element gd, Map<String, String> rels) {
        Element ids = kid(gd, "relIds"), data = xml(ids == null ? null : rels.get(ids.getAttributeNS(R, "dm")));
        Element ext = find(data, "dataModelExt");
        return ext == null ? null : rels.get(at(ext, "relId"));
    }
    /** PowerPoint's built-in table styles a file may name without including them (Medium Style 2 is its default). */
    static final String A = "<a:tblStyle xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" styleId=\"",
            LT1 = "<a:solidFill><a:schemeClr val=\"lt1\"/></a:solidFill>", TX1 = "<a:solidFill><a:schemeClr val=\"tx1\"/></a:solidFill>",
            MEDIUM2 = A + "{5C22544A-7EE6-4342-B048-85BDC9FD1C3A}\"><a:wholeTbl><a:tcTxStyle><a:schemeClr val=\"dk1\"/></a:tcTxStyle><a:tcStyle><a:tcBdr>"
                    + sides("left right top bottom insideH insideV", 12700, LT1) + "</a:tcBdr><a:fill><a:solidFill><a:schemeClr val=\"accent1\"><a:tint val=\"20000\"/></a:schemeClr></a:solidFill></a:fill></a:tcStyle></a:wholeTbl>"
                    + "<a:band1H><a:tcStyle><a:fill><a:solidFill><a:schemeClr val=\"accent1\"><a:tint val=\"40000\"/></a:schemeClr></a:solidFill></a:fill></a:tcStyle></a:band1H>"
                    + "<a:band1V><a:tcStyle><a:fill><a:solidFill><a:schemeClr val=\"accent1\"><a:tint val=\"40000\"/></a:schemeClr></a:solidFill></a:fill></a:tcStyle></a:band1V>"
                    + edge("lastCol", null) + edge("firstCol", null) + edge("lastRow", "top") + edge("firstRow", "bottom") + "</a:tblStyle>",
            GRID = A + "{5940675A-B579-460E-94D1-54222C63F5DA}\"><a:wholeTbl><a:tcTxStyle><a:schemeClr val=\"tx1\"/></a:tcTxStyle><a:tcStyle><a:tcBdr>"
                    + sides("left right top bottom insideH insideV", 12700, TX1) + "</a:tcBdr><a:fill><a:noFill/></a:fill></a:tcStyle></a:wholeTbl></a:tblStyle>",
            PLAIN = A + "{2D5ABB26-0587-4C30-8999-92F81FD0307C}\"><a:wholeTbl><a:tcTxStyle><a:schemeClr val=\"tx1\"/></a:tcTxStyle><a:tcStyle><a:fill><a:noFill/></a:fill></a:tcStyle></a:wholeTbl></a:tblStyle>";
    static String sides(String names, int w, String fill) {
        StringBuilder b = new StringBuilder();
        for (String n : names.split(" ")) b.append("<a:").append(n).append("><a:ln w=\"").append(w).append("\">").append(fill).append("</a:ln></a:").append(n).append('>');
        return b.toString();
    }
    static String edge(String part, String line) {
        return "<a:" + part + "><a:tcTxStyle b=\"on\"><a:schemeClr val=\"lt1\"/></a:tcTxStyle><a:tcStyle><a:tcBdr>" + (line == null ? "" : sides(line, 38100, LT1))
                + "</a:tcBdr><a:fill><a:solidFill><a:schemeClr val=\"accent1\"/></a:solidFill></a:fill></a:tcStyle></a:" + part + ">";
    }
    private Element tableStyles;
    /** A table's style: from the file's ppt/tableStyles.xml, else the built-in one of that id (unknown ids: the default). */
    Element tableStyle(Element tblPr) {
        if (tableStyles == null) { tableStyles = xml("ppt/tableStyles.xml"); if (tableStyles == null) tableStyles = parse(A.substring(0, A.indexOf(" styleId")).replace("tblStyle", "tblStyleLst") + "/>"); }
        Element sid = kid(tblPr, "tableStyleId");
        String id = sid != null ? sid.getTextContent().trim() : at(tableStyles, "def");
        if (id == null) return null;
        for (Element s : kids(tableStyles)) if (id.equals(at(s, "styleId"))) return s;
        return parse(id.equalsIgnoreCase("{5940675A-B579-460E-94D1-54222C63F5DA}") ? GRID : id.equalsIgnoreCase("{2D5ABB26-0587-4C30-8999-92F81FD0307C}") ? PLAIN : MEDIUM2);
    }
    static Element parse(String s) { try { return parse(new ByteArrayInputStream(s.getBytes(java.nio.charset.StandardCharsets.UTF_8))); } catch (Exception e) { return null; } }
    /** The parts of a table style that apply to cell (i, j), the later ones over the earlier. */
    static List<Element> cellParts(Element style, Element tblPr, int i, int j, int rows, int cols) {
        ArrayList<Element> out = new ArrayList<>();
        if (style == null) return out;
        boolean fr = on(at(tblPr, "firstRow")), lr = on(at(tblPr, "lastRow")), fc = on(at(tblPr, "firstCol")), lc = on(at(tblPr, "lastCol"));
        out.add(kid(style, "wholeTbl"));
        if (on(at(tblPr, "bandCol"))) out.add(kid(style, (j - (fc ? 1 : 0)) % 2 == 0 ? "band1V" : "band2V"));
        if (on(at(tblPr, "bandRow"))) out.add(kid(style, (i - (fr ? 1 : 0)) % 2 == 0 ? "band1H" : "band2H"));
        if (fc && j == 0) out.add(kid(style, "firstCol"));
        if (lc && j == cols - 1) out.add(kid(style, "lastCol"));
        if (lr && i == rows - 1) out.add(kid(style, "lastRow"));
        if (fr && i == 0) out.add(kid(style, "firstRow"));
        out.removeIf(e -> e == null);
        return out;
    }
    @SuppressWarnings("unchecked")
    void table(Canvas c, Element tbl, RectF r, Part p, int slide) {
        List<Element> cols = kids(kid(tbl, "tblGrid")), rows = new ArrayList<>();
        for (Element k : kids(tbl)) if (k.getLocalName().equals("tr")) rows.add(k);
        if (cols.isEmpty() || rows.isEmpty()) return;
        int nc = cols.size(), nr = rows.size();
        float[] cx = new float[nc + 1];
        for (int i = 0; i < nc; i++) cx[i + 1] = cx[i] + num(at(cols.get(i), "w"), 0) / EMU;
        Element tp = kid(tbl, "tblPr"), style = tableStyle(tp);
        float[] ry = new float[nr + 1];
        for (int i = 0; i < nr; i++) { // a row is as tall as its text needs, at least its set height
            float hh = num(at(rows.get(i), "h"), 0) / EMU; int j = 0;
            for (Element tc : kids(rows.get(i))) {
                if (!tc.getLocalName().equals("tc")) continue;
                int span = Math.max(1, (int) num(at(tc, "gridSpan"), 1));
                if (!on(at(tc, "hMerge")) && !on(at(tc, "vMerge")) && num(at(tc, "rowSpan"), 1) <= 1 && j < nc) {
                    Element pr = kid(tc, "tcPr");
                    float wd = cx[Math.min(nc, j + span)] - cx[j] - (num(at(pr, "marL"), 91440) + num(at(pr, "marR"), 91440)) / EMU;
                    hh = Math.max(hh, textHeight(kid(tc, "txBody"), wd, p, slide) + (num(at(pr, "marT"), 45720) + num(at(pr, "marB"), 45720)) / EMU);
                }
                j += span;
            }
            ry[i + 1] = ry[i] + hh;
        }
        // fills first, then borders over them, then the text
        ArrayList<Object[]> cells = new ArrayList<>(); // {cell rect, tc, style parts, i, j, last row, last column}
        for (int i = 0; i < nr; i++) {
            int j = 0;
            for (Element tc : kids(rows.get(i))) {
                if (!tc.getLocalName().equals("tc")) continue;
                int span = Math.max(1, (int) num(at(tc, "gridSpan"), 1)), rs = Math.max(1, (int) num(at(tc, "rowSpan"), 1));
                if (j >= nc) break;
                if (!on(at(tc, "hMerge")) && !on(at(tc, "vMerge"))) {
                    int j2 = Math.min(nc, j + span), i2 = Math.min(nr, i + rs);
                    RectF cell = new RectF(r.left + cx[j], r.top + ry[i], r.left + cx[j2], r.top + ry[i2]);
                    cells.add(new Object[]{cell, tc, cellParts(style, tp, i, j, nr, nc), i, j, i2 == nr, j2 == nc});
                }
                j += span;
            }
        }
        for (Object[] o : cells) record(c, kid((Element) o[1], "txBody"), (RectF) o[0], p);
        for (Object[] o : cells) {
            RectF cell = (RectF) o[0]; Element pr = kid((Element) o[1], "tcPr"), f = fillOf(pr); int ph = 0;
            if (f == null) for (Element part : (List<Element>) o[2]) {
                Element ts = kid(part, "tcStyle"), sf = fillOf(kid(ts, "fill")), ref = kid(ts, "fillRef");
                if (sf != null) { f = sf; ph = 0; }
                else if (ref != null) { ph = color(ref, p, 0, 0); int idx = (int) num(at(ref, "idx"), 0); f = idx > 0 ? nth(kid(p.master().fmt, "fillStyleLst"), idx - 1) : null; }
            }
            if (f != null) { Path pa = new Path(); pa.addRect(cell, Path.Direction.CW); fill(c, pa, cell, f, p, ph); }
        }
        Paint lp = new Paint(Paint.ANTI_ALIAS_FLAG); lp.setStyle(Paint.Style.STROKE);
        String[] own = {"lnL", "lnR", "lnT", "lnB"};
        for (Object[] o : cells) {
            RectF cell = (RectF) o[0]; Element pr = kid((Element) o[1], "tcPr");
            int i = (int) o[3], j = (int) o[4]; boolean lastR = (boolean) o[5], lastC = (boolean) o[6];
            String[] sty = {j == 0 ? "left" : "insideV", lastC ? "right" : "insideV", i == 0 ? "top" : "insideH", lastR ? "bottom" : "insideH"};
            for (int s = 0; s < 4; s++) {
                Element ln = kid(pr, own[s]);
                if (ln == null) for (Element part : (List<Element>) o[2]) { Element b = path(part, "tcStyle", "tcBdr", sty[s], "ln"); if (b != null) ln = b; }
                Element lf = fillOf(ln);
                if (lf == null || !lf.getLocalName().equals("solidFill")) continue;
                lp.setColor(color(lf, p, 0, 0xFF000000)); lp.setStrokeWidth(Math.max(.25f, num(at(ln, "w"), 9525) / EMU));
                if (s == 0) c.drawLine(cell.left, cell.top, cell.left, cell.bottom, lp);
                else if (s == 1) c.drawLine(cell.right, cell.top, cell.right, cell.bottom, lp);
                else if (s == 2) c.drawLine(cell.left, cell.top, cell.right, cell.top, lp);
                else c.drawLine(cell.left, cell.bottom, cell.right, cell.bottom, lp);
            }
        }
        for (Object[] o : cells) {
            RectF cell = (RectF) o[0]; Element pr = kid((Element) o[1], "tcPr"), tx = kid((Element) o[1], "txBody");
            if (tx == null) continue;
            int col = 0; boolean bold = false;
            for (Element part : (List<Element>) o[2]) {
                Element t = kid(part, "tcTxStyle");
                if (t == null) continue;
                if (at(t, "b") != null) bold = "on".equals(at(t, "b"));
                for (Element k : kids(t)) if (k.getLocalName().endsWith("Clr")) col = base(k, p, 0, col);
                if (col == 0 && kid(t, "fontRef") != null) col = color(kid(t, "fontRef"), p, 0, 0);
            }
            RectF in = new RectF(cell.left + num(at(pr, "marL"), 91440) / EMU, cell.top + num(at(pr, "marT"), 45720) / EMU, cell.right - num(at(pr, "marR"), 91440) / EMU, cell.bottom - num(at(pr, "marB"), 45720) / EMU);
            ArrayList<Element> lists = new ArrayList<>(); lists.add(kid(tx, "lstStyle")); lists.add(defStyle); lists.add(txStyle(p, "other"));
            text(c, tx, in, p, slide, lists, List.of(), col, new String[]{at(pr, "anchor"), bold ? "b" : null});
        }
    }
    float textHeight(Element tx, float wd, Part p, int slide) {
        if (tx == null || wd <= 0) return 0;
        ArrayList<Element> lists = new ArrayList<>(); lists.add(kid(tx, "lstStyle")); lists.add(defStyle); lists.add(txStyle(p, "other"));
        StaticLayout l = layout(tx, wd, p, slide, lists, 0, 1, 0, false);
        return l == null ? 0 : l.getHeight() / K;
    }

    // ---------- text ----------
    /**
     * A text body in r: insets, anchoring, autofit and vertical text from the body properties (bodies: the shape's,
     * then those it inherits); paragraph and run looks from the shape, the lists of levels it inherits, and lists.
     * cell: for a table cell {anchor, bold "b" for a header row}.
     */
    void text(Canvas c, Element tx, RectF r, Part p, int slide, List<Element> lists, List<Element> bodies, int color, String[] cell) {
        Element bp = bodies.isEmpty() ? null : bodies.get(0);
        float lI = body(bodies, "lIns", 91440), rI = body(bodies, "rIns", 91440), tI = body(bodies, "tIns", 45720), bI = body(bodies, "bIns", 45720);
        if (cell != null) lI = rI = tI = bI = 0;
        String anchor = cell != null ? cell[0] : bodyAttr(bodies, "anchor"), vert = bodyAttr(bodies, "vert");
        Element fit = null; // shrink text on overflow: the shape's own setting, else the one it inherits
        for (Element q : bodies) { if (q == null) continue; if ((fit = kid(q, "normAutofit")) != null || kid(q, "noAutofit") != null || kid(q, "spAutoFit") != null) break; }
        boolean own = fit != null && fit.getParentNode() == bp;
        float scale = own ? num(at(fit, "fontScale"), 100000) / 100000f : 1, less = own ? num(at(fit, "lnSpcReduction"), 0) / 100000f : 0;
        RectF box = new RectF(r);
        c.save();
        boolean side = vert != null && (vert.equals("vert") || vert.equals("eaVert") || vert.equals("vert270") || vert.equals("wordArtVert"));
        if (side) { c.rotate(vert.equals("vert270") ? -90 : 90, r.centerX(), r.centerY()); box.set(r.centerX() - r.height() / 2, r.centerY() - r.width() / 2, r.centerX() + r.height() / 2, r.centerY() + r.width() / 2); }
        float wd = box.width() - (lI + rI) / EMU;
        boolean wrap = !"none".equals(bodyAttr(bodies, "wrap"));
        StaticLayout l = layout(tx, wrap ? Math.max(1, wd) : 100000, p, slide, lists, color, scale, less, cell != null && "b".equals(cell[1]));
        float avail = box.height() - (tI + bI) / EMU;
        // as PowerPoint shrinks text that doesn't fit: lines closer (by 10%, then 20%), then the text smaller in steps of 7.5% (to 25%)
        for (int k = 0; fit != null && wrap && l != null && l.getHeight() / K > avail + .5f && scale > .25f && k < 16; k++) {
            if (less < .2f) less = Math.min(.2f, less + .1f); else scale = Math.max(.25f, scale - .075f);
            l = layout(tx, Math.max(1, wd), p, slide, lists, color, scale, less, cell != null && "b".equals(cell[1]));
        }
        if (l != null) {
            float y = box.top + tI / EMU, x = box.left + lI / EMU;
            float lh = l.getHeight() / K;
            if ("ctr".equals(anchor)) y += (avail - lh) / 2; else if ("b".equals(anchor)) y += avail - lh;
            if (!wrap) { // as wide as the text, placed by its alignment
                float lw = 0; for (int i = 0; i < l.getLineCount(); i++) lw = Math.max(lw, l.getLineWidth(i) / K);
                Layout.Alignment al = l.getParagraphAlignment(0);
                x += al == Layout.Alignment.ALIGN_CENTER ? (wd - lw) / 2 - (100000 - lw) / 2 : al == Layout.Alignment.ALIGN_OPPOSITE ? wd - 100000 : 0;
            }
            c.translate(x, y); c.scale(1 / K, 1 / K); l.draw(c);
        }
        c.restore();
    }
    static float body(List<Element> bodies, String k, float def) { String v = bodyAttr(bodies, k); return v == null ? def : num(v, def); }
    static String bodyAttr(List<Element> bodies, String k) { for (Element b : bodies) { String v = at(b, k); if (v != null) return v; } return null; }

    /** Layout units to a point: text is laid out this much bigger, so whole-unit sizes and line heights stay within a quarter point. */
    static final float K = 4;
    /** Text paint for laying out: glyph widths unrounded, as PowerPoint measures them. */
    static TextPaint textPaint() { return new TextPaint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG | Paint.LINEAR_TEXT_FLAG); }
    /** A text size in fractions of a unit (AbsoluteSizeSpan takes whole ones). */
    static final class Size extends android.text.style.MetricAffectingSpan {
        final float px; Size(float px) { this.px = px; }
        @Override public void updateMeasureState(TextPaint t) { t.setTextSize(px); }
        @Override public void updateDrawState(TextPaint t) { t.setTextSize(px); }
    }
    /** The text as one layout, in layout units (K to a point): its paragraphs with their levels' looks. */
    StaticLayout layout(Element tx, float width, Part p, int slide, List<Element> lists, int color, float scale, float less, boolean bold) {
        SpannableStringBuilder b = new SpannableStringBuilder();
        // paragraph looks are set once all the text is in: a paragraph span ending where text is appended would grow over it
        ArrayList<Object[]> paraSpans = new ArrayList<>();
        int[] auto = new int[9]; int lastLvl = -1; boolean any = false;
        List<Element> ps = new ArrayList<>(); for (Element k : kids(tx)) if (k.getLocalName().equals("p")) ps.add(k);
        for (int pi = 0; pi < ps.size(); pi++) {
            Element para = ps.get(pi), pPr = kid(para, "pPr");
            int lvl = Math.max(0, Math.min(8, (int) num(at(pPr, "lvl"), 0)));
            ArrayList<Element> chain = new ArrayList<>(); chain.add(pPr);
            for (Element ls : lists) chain.add(kid(ls, "lvl" + (lvl + 1) + "pPr"));
            ArrayList<Element> runs = new ArrayList<>(); runs.add(null); // the run's own rPr goes first
            for (Element q : chain.subList(1, chain.size())) runs.add(kid(q, "defRPr"));
            int start = b.length(); float firstSize = 0; int firstColor = 0; Typeface firstFace = null;
            for (Element k : kids(para)) {
                String n = k.getLocalName();
                if (!n.equals("r") && !n.equals("fld") && !n.equals("br")) continue;
                String t = n.equals("br") ? "\n" : Objects.toString(text(kid(k, "t")), "");
                if (n.equals("fld") && "slidenum".equals(at(k, "type"))) t = String.valueOf(slide + 1);
                runs.set(0, kid(k, "rPr"));
                if ("all".equals(attr(runs, "cap"))) t = t.toUpperCase(Locale.getDefault());
                if (t.isEmpty()) continue;
                int s0 = b.length(); b.append(t); int s1 = b.length();
                float sz = num(attr(runs, "sz"), 1800) / 100f * scale * K;
                String base = attr(runs, "baseline");
                if (base != null && num(base, 0) != 0) { sz *= .65f; b.setSpan(num(base, 0) > 0 ? new android.text.style.SuperscriptSpan() : new android.text.style.SubscriptSpan(), s0, s1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE); }
                b.setSpan(new Size(sz), s0, s1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                Element fill = null;
                for (int q = 0; q < runs.size() && fill == null; q++) { if (q == 2 && color != 0) break; fill = fillOf(runs.get(q)); } // a style's colour comes before the defaults
                int col = fill != null && fill.getLocalName().equals("solidFill") ? color(fill, p, color != 0 ? color : 0xFF000000, 0xFF000000) : color != 0 ? color : scheme("tx1", p, 0);
                b.setSpan(new ForegroundColorSpan(col), s0, s1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                String font = font(runs, p, lists);
                int st = (on(attr(runs, "b")) || bold ? Typeface.BOLD : 0) | (on(attr(runs, "i")) ? Typeface.ITALIC : 0);
                Typeface face = face(font, st);
                b.setSpan(new TypefaceSpan(face), s0, s1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                if (narrow(font) && !bundled(font)) b.setSpan(new ScaleXSpan(.9f), s0, s1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                String u = attr(runs, "u"); if (u != null && !u.equals("none")) b.setSpan(new UnderlineSpan(), s0, s1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                String sk = attr(runs, "strike"); if (sk != null && !sk.equals("noStrike")) b.setSpan(new StrikethroughSpan(), s0, s1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                if (firstSize == 0) { firstSize = sz; firstColor = col; firstFace = face; }
            }
            boolean empty = b.length() == start;
            ArrayList<Element> endRun = new ArrayList<>(runs); endRun.set(0, kid(para, "endParaRPr"));
            float endSize = num(attr(endRun, "sz"), 1800) / 100f * scale * K;
            if (pi < ps.size() - 1 || empty) b.append(pi < ps.size() - 1 ? "\n" : "\u200B");
            int end = b.length();
            if (empty) b.setSpan(new Size(endSize), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            if (end == start) continue;
            any |= !empty;
            String al = pattr(chain, "algn");
            Layout.Alignment a = "ctr".equals(al) ? Layout.Alignment.ALIGN_CENTER : "r".equals(al) ? Layout.Alignment.ALIGN_OPPOSITE : Layout.Alignment.ALIGN_NORMAL;
            paraSpans.add(new Object[]{new AlignmentSpan.Standard(a), start, end});
            Para ps2 = new Para();
            float marL = num(pattr(chain, "marL"), 0) / EMU * K, ind = num(pattr(chain, "indent"), 0) / EMU * K;
            float size = firstSize > 0 ? firstSize : endSize;
            // bullets
            Element bu = null; for (Element q : chain) { if (q == null) continue; for (String k : new String[]{"buNone", "buChar", "buAutoNum", "buBlip"}) if (bu == null) bu = kid(q, k); if (bu != null) break; }
            if (lvl != lastLvl) { if (lvl > lastLvl) for (int i = lvl; i < 9; i++) auto[i] = 0; lastLvl = lvl; }
            if (bu != null && !empty && !bu.getLocalName().equals("buNone")) {
                String sym = null; Bitmap pic = null;
                if (bu.getLocalName().equals("buChar")) sym = symbol(at(bu, "char"), pattrEl(chain, "buFont", "typeface"));
                else if (bu.getLocalName().equals("buAutoNum")) { int n = (int) num(at(bu, "startAt"), 1) + auto[lvl]++; sym = autonum(at(bu, "type"), n); }
                else if (bu.getLocalName().equals("buBlip") && (pic = picture(p, kid(bu, "blip"), new RectF(0, 0, size, size))) != null) sym = "";
                else sym = "\u2022";
                if (sym != null) {
                    TextPaint tp = textPaint();
                    Element bc = null; for (Element q : chain) { if (kid(q, "buClrTx") != null) break; if ((bc = kid(q, "buClr")) != null) break; } // buClrTx: as the text
                    tp.setColor(bc != null ? color(bc, p, 0, firstColor) : firstColor);
                    float bsz = size;
                    for (Element q : chain) {
                        if (kid(q, "buSzTx") != null) break;
                        if (kid(q, "buSzPct") != null) { bsz = size * num(at(kid(q, "buSzPct"), "val"), 100000) / 100000f; break; }
                        if (kid(q, "buSzPts") != null) { bsz = num(at(kid(q, "buSzPts"), "val"), 1800) / 100f * scale * K; break; }
                    }
                    tp.setTextSize(bsz);
                    tp.setTypeface(bu.getLocalName().equals("buAutoNum") && firstFace != null ? firstFace : Typeface.DEFAULT);
                    ps2.bullet = sym; ps2.paint = tp; ps2.at = Math.max(0, marL + ind);
                    if (pic != null) { // a picture bullet: as high as LibreOffice draws them (0.72 of the bullet size), centred on the capitals
                        ps2.pic = pic; ps2.ph = bsz * .72f; ps2.pw = ps2.ph * pic.getWidth() / Math.max(1, pic.getHeight()); ps2.mid = size * .35f; tp.setFilterBitmap(true);
                    }
                    ps2.first = Math.max(marL, ps2.at + (pic != null ? ps2.pw : tp.measureText(sym)) + size * .25f); ps2.rest = marL;
                }
            } else { ps2.first = Math.max(0, marL + ind); ps2.rest = marL; }
            // spacing
            Element ln = null; for (Element q : chain) if ((ln = kid(q, "lnSpc")) != null) break;
            ps2.line = ln == null ? 1 : kid(ln, "spcPct") != null ? num(at(kid(ln, "spcPct"), "val"), 100000) / 100000f : 0;
            if (ln != null && kid(ln, "spcPts") != null) ps2.pts = num(at(kid(ln, "spcPts"), "val"), 0) / 100f * K;
            if (ps2.line > 0) ps2.line = Math.max(.5f, ps2.line - less);
            ps2.before = spacing(chain, "spcBef", size); ps2.after = spacing(chain, "spcAft", size);
            paraSpans.add(new Object[]{ps2, start, end});
        }
        if (!any) return null;
        for (Object[] o : paraSpans) b.setSpan(o[0], (int) o[1], (int) o[2], Spanned.SPAN_PARAGRAPH);
        TextPaint tp = textPaint(); tp.setTextSize(18 * scale * K); tp.setColor(color != 0 ? color : scheme("tx1", p, 0));
        return StaticLayout.Builder.obtain(b, 0, b.length(), tp, Math.max(1, Math.round(width * K))).setIncludePad(false).build();
    }
    static String text(Element t) { return t == null ? null : t.getTextContent(); }
    /** The first value of a run attribute along the chain (the run's own properties, then its levels' defaults). */
    static String attr(List<Element> runs, String k) { for (Element e : runs) { String v = at(e, k); if (v != null) return v; } return null; }
    static String pattr(List<Element> chain, String k) { return attr(chain, k); }
    static String pattrEl(List<Element> chain, String el, String k) { for (Element e : chain) { Element x = kid(e, el); if (x != null) return at(x, k); } return null; }
    static float spacing(List<Element> chain, String k, float size) {
        for (Element q : chain) {
            Element s = kid(q, k); if (s == null) continue;
            if (kid(s, "spcPts") != null) return num(at(kid(s, "spcPts"), "val"), 0) / 100f * K;
            if (kid(s, "spcPct") != null) return num(at(kid(s, "spcPct"), "val"), 0) / 100000f * size * 1.2f;
        }
        return 0;
    }
    /** A run's font: its latin typeface, the theme's heading or body font for +mj-lt / +mn-lt. */
    String font(List<Element> runs, Part p, List<Element> lists) {
        String f = null;
        for (Element e : runs) { Element l = kid(e, "latin"); if (l != null && at(l, "typeface") != null) { f = at(l, "typeface"); break; } }
        Part m = p.master();
        if (f == null || f.startsWith("+mn")) return f == null ? m.minor : m.minor;
        if (f.startsWith("+mj")) return m.major;
        return f;
    }
    /** The app's assets (set by the slides screen): the fonts are read from them when first needed. */
    static volatile android.content.res.AssetManager assets;
    private static final Map<String, Typeface[]> FONTS = new HashMap<>();
    /** The bundled font with an Office font's widths: Calibri: Carlito; Cambria: Caladea; Arial, Helvetica: Liberation Sans; Times New Roman: Liberation Serif. */
    static String metric(String font) {
        String s = String.valueOf(font).toLowerCase(Locale.ROOT).trim();
        if (s.startsWith("calibri") || s.equals("carlito")) return "Carlito";
        if (s.startsWith("cambria") || s.equals("caladea")) return "Caladea";
        if (s.equals("arial") || s.equals("arial mt") || s.equals("helvetica") || s.equals("liberation sans") || s.equals("arimo")) return "LiberationSans";
        if (s.equals("times new roman") || s.equals("times") || s.equals("liberation serif") || s.equals("tinos")) return "LiberationSerif";
        return null;
    }
    /** The bundled font's four styles (regular, bold, italic, bold italic: as Typeface numbers them; null where there is none), or null. */
    static synchronized Typeface[] bundle(String name) {
        if (name == null || assets == null) return null;
        Typeface[] t = FONTS.get(name);
        if (t == null) {
            t = new Typeface[4];
            String[] st = {"Regular", "Bold", "Italic", "BoldItalic"};
            for (int i = 0; i < 4; i++) try { t[i] = Typeface.createFromAsset(assets, "fonts/" + name + "-" + st[i] + ".ttf"); } catch (RuntimeException e) { t[i] = null; }
            FONTS.put(name, t);
        }
        return t[0] != null ? t : null;
    }
    static boolean bundled(String font) { return bundle(metric(font)) != null; }
    /** The face to draw a font in: the bundled one of the same widths, else Android's nearest (style: Typeface.BOLD, ITALIC...). */
    static Typeface face(String font, int style) {
        Typeface[] t = bundle(metric(font));
        if (t == null) return Typeface.create(family(font), style);
        if (t[style] != null) return t[style];
        Typeface b = t[style & Typeface.BOLD]; // no italic: the upright one slanted (the bold file asked for bold again would be made bolder still)
        return b != null ? Typeface.create(b, style == Typeface.ITALIC || style == Typeface.BOLD_ITALIC ? Typeface.ITALIC : Typeface.NORMAL) : Typeface.create(t[0], style);
    }
    /** Android's nearest family to a font name. */
    static Typeface family(String f) {
        String s = String.valueOf(f).toLowerCase(Locale.ROOT);
        if (s.matches(".*(courier|consolas|mono|lucida console|menlo|code).*")) return Typeface.MONOSPACE;
        if (s.matches(".*(times|georgia|cambria|garamond|book|serif|palatino|baskerville|century|constantia|bodoni|didot|rockwell|minion).*") && !s.contains("sans")) return Typeface.SERIF;
        return Typeface.SANS_SERIF;
    }
    /** Fonts narrower than Android's sans-serif, drawn a little narrower so lines break about where they did. */
    static boolean narrow(String f) { String s = String.valueOf(f).toLowerCase(Locale.ROOT); return s.startsWith("calibri") || s.startsWith("candara") || s.startsWith("corbel") || s.contains("narrow") || s.contains("condensed"); }
    /** A bullet character; Wingdings and Symbol characters as the Unicode signs they show. */
    static String symbol(String ch, String font) {
        if (ch == null || ch.isEmpty()) return "\u2022";
        String f = String.valueOf(font).toLowerCase(Locale.ROOT);
        char c = ch.charAt(0);
        if (f.startsWith("wingdings")) switch (c) {
            case '\u00A7': return "\u25AA"; case 'l': return "\u25CF"; case 'n': return "\u25A0"; case 'q': return "\u274F"; case 'v': return "\u2756";
            case '\u00D8': return "\u27A2"; case '\u00FC': return "\u2714"; case 'o': return "\u25A1"; case '\u00E0': return "\u2794"; case '\u00A8': return "\u25FB";
            case 'u': case 'w': case 's': case 't': return "\u25C6"; // the diamond, and the medium diamond and lozenges drawn as it
            case 'm': return "\u274D"; case 'r': return "\u2752"; case '\u00AA': return "\u2726"; case '\u00AB': return "\u2605";
            case '\u00F0': return "\u21E8"; case '\u00FD': return "\u2612"; case '\u00FE': return "\u2611";
            default: return "\u25AA";
        }
        if (f.startsWith("symbol") && c == '\u00B7') return "\u2022";
        if (c >= '\uF000' && c <= '\uF0FF') return "\u2022";
        return ch;
    }
    /** An automatic number as PowerPoint writes it: 1. a) (iv) A ... */
    static String autonum(String type, int n) {
        String t = type == null ? "arabicPeriod" : type, s;
        if (t.startsWith("alphaLc")) s = Docs.num(n, "lowerLetter"); else if (t.startsWith("alphaUc")) s = Docs.num(n, "upperLetter");
        else if (t.startsWith("romanLc")) s = Docs.num(n, "lowerRoman"); else if (t.startsWith("romanUc")) s = Docs.num(n, "upperRoman");
        else s = String.valueOf(n);
        return t.endsWith("ParenBoth") ? "(" + s + ")" : t.endsWith("ParenR") ? s + ")" : t.endsWith("Period") ? s + "." : t.endsWith("Minus") ? s + " -" : s;
    }
    /** A paragraph's margins, bullet and spacing. */
    static final class Para implements LeadingMarginSpan, LineHeightSpan {
        String bullet; TextPaint paint; Bitmap pic; float at, first, rest, line = 1, pts, before, after, pw, ph, mid; // pic: a picture bullet, pw by ph, its middle mid above the baseline
        @Override public int getLeadingMargin(boolean f) { return Math.round(f ? first : rest); }
        @Override public void drawLeadingMargin(Canvas c, Paint p, int x, int dir, int top, int baseline, int bottom, CharSequence text, int start, int end, boolean f, Layout l) {
            if (bullet == null || !f || !(text instanceof Spanned) || ((Spanned) text).getSpanStart(this) != start) return;
            if (pic != null) { float px = x + dir * at - (dir < 0 ? pw : 0), py = baseline - mid - ph / 2; c.drawBitmap(pic, null, new RectF(px, py, px + pw, py + ph), paint); return; }
            c.drawText(bullet, x + dir * at, baseline, paint);
        }
        @Override public void chooseHeight(CharSequence text, int start, int end, int spanstartv, int lh, Paint.FontMetricsInt fm) {
            int h = fm.descent - fm.ascent;
            int extra = pts > 0 ? Math.round(pts - h) : Math.round(h * (line - 1) * 1.0f);
            if (extra != 0) { fm.descent += extra; fm.bottom += extra; }
            Spanned s = (Spanned) text;
            if (start == s.getSpanStart(this) && before > 0) { fm.ascent -= Math.round(before); fm.top -= Math.round(before); }
            if (end == s.getSpanEnd(this) && after > 0) { fm.descent += Math.round(after); fm.bottom += Math.round(after); }
        }
    }

    // ---------- PDF ----------
    /** Every slide as a page of a PDF to out; progress gets the number of slides drawn. */
    void pdf(OutputStream out, IntConsumer progress, BooleanSupplier stop) throws IOException {
        PdfDocument d = new PdfDocument();
        try {
            int pw = Math.max(1, Math.round(w)), ph = Math.max(1, Math.round(h));
            for (int i = 0; i < count(); i++) {
                if (stop.getAsBoolean()) throw new InterruptedIOException("stopped");
                PdfDocument.Page pg = d.startPage(new PdfDocument.PageInfo.Builder(pw, ph, i + 1).create());
                Canvas c = pg.getCanvas();
                try { draw(i, c); } catch (RuntimeException | OutOfMemoryError e) { android.util.Log.w(PdfView.TAG, "slide " + (i + 1) + ": " + e); }
                d.finishPage(pg);
                progress.accept(i + 1);
            }
            d.writeTo(out);
        } finally { d.close(); }
    }
    /** Lets go of the pictures kept for drawing. */
    synchronized void release() { pics.clear(); picBytes = 0; recent.clear(); }
    /**
     * A chart of a Word document (a chart part's bytes) drawn on a white bitmap px pixels wide, w × h points, with the
     * colours of the document's theme (a theme part's bytes; null: Office's own), or null if it can't be drawn.
     */
    static Bitmap chart(byte[] chart, byte[] theme, float w, float h, int px) {
        String rel = "http://schemas.openxmlformats.org/package/2006/relationships", pml = "http://schemas.openxmlformats.org/presentationml/2006/main";
        Map<String, byte[]> m = new HashMap<>();
        m.put("ppt/presentation.xml", ("<p:presentation xmlns:p=\"" + pml + "\"/>").getBytes(java.nio.charset.StandardCharsets.UTF_8));
        m.put("ppt/slideMasters/slideMaster1.xml", ("<p:sldMaster xmlns:p=\"" + pml + "\"><p:clrMap bg1=\"lt1\" tx1=\"dk1\" bg2=\"lt2\" tx2=\"dk2\"/></p:sldMaster>").getBytes(java.nio.charset.StandardCharsets.UTF_8));
        m.put("ppt/slideMasters/_rels/slideMaster1.xml.rels", ("<Relationships xmlns=\"" + rel + "\"><Relationship Id=\"rId1\" Type=\"" + R + "/theme\" Target=\"../theme/theme1.xml\"/></Relationships>").getBytes(java.nio.charset.StandardCharsets.UTF_8));
        m.put("ppt/theme/theme1.xml", theme != null ? theme : OFFICE.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        m.put("ppt/charts/chart1.xml", chart);
        Src z = new Src() {
            @Override public long size(String part) { byte[] b = m.get(part); return b == null ? -1 : b.length; }
            @Override public InputStream open(String part) throws IOException { byte[] b = m.get(part); if (b == null) throw new IOException("no " + part); return new java.io.ByteArrayInputStream(b); }
        };
        try {
            Slides s = new Slides(z);
            Part p = s.part("ppt/slideMasters/slideMaster1.xml");
            Element space = s.xml("ppt/charts/chart1.xml");
            if (p == null || space == null || !(w > 0 && h > 0)) return null;
            int ph = Math.max(1, Math.round(px * h / w));
            if ((long) px * ph > 16L << 20) return null;
            Bitmap b = Bitmap.createBitmap(px, ph, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(b); c.drawColor(0xFFFFFFFF); c.scale(px / w, px / w);
            Charts.draw(s, c, new RectF(0, 0, w, h), space, p);
            return b;
        } catch (IOException | RuntimeException e) { return null; }
    }
    /** Office's own theme colours and fonts, for a chart whose document has no theme. */
    static final String OFFICE = "<a:theme xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" name=\"Office\"><a:themeElements><a:clrScheme name=\"Office\">"
            + "<a:dk1><a:sysClr val=\"windowText\" lastClr=\"000000\"/></a:dk1><a:lt1><a:sysClr val=\"window\" lastClr=\"FFFFFF\"/></a:lt1><a:dk2><a:srgbClr val=\"44546A\"/></a:dk2><a:lt2><a:srgbClr val=\"E7E6E6\"/></a:lt2>"
            + "<a:accent1><a:srgbClr val=\"4472C4\"/></a:accent1><a:accent2><a:srgbClr val=\"ED7D31\"/></a:accent2><a:accent3><a:srgbClr val=\"A5A5A5\"/></a:accent3><a:accent4><a:srgbClr val=\"FFC000\"/></a:accent4>"
            + "<a:accent5><a:srgbClr val=\"5B9BD5\"/></a:accent5><a:accent6><a:srgbClr val=\"70AD47\"/></a:accent6><a:hlink><a:srgbClr val=\"0563C1\"/></a:hlink><a:folHlink><a:srgbClr val=\"954F72\"/></a:folHlink></a:clrScheme>"
            + "<a:fontScheme name=\"Office\"><a:majorFont><a:latin typeface=\"Calibri Light\"/></a:majorFont><a:minorFont><a:latin typeface=\"Calibri\"/></a:minorFont></a:fontScheme></a:themeElements></a:theme>";
    static Slides open(ZipFile z) throws IOException { return open(zip(z)); }
    static Slides open(Src z) throws IOException { Slides s = new Slides(z); if (s.slides.isEmpty()) throw new IOException("this presentation has no slides"); return s; }

    // ---------- what a slide says: titles, notes, text; hidden slides; how a slide comes on in a show ----------
    /** A text body's text, a line per paragraph. */
    static String paras(Element tx) {
        StringBuilder b = new StringBuilder();
        for (Element p : kids(tx)) {
            if (!p.getLocalName().equals("p")) continue;
            if (b.length() > 0) b.append('\n');
            for (Element r : kids(p)) {
                String n = r.getLocalName();
                if (n.equals("r") || n.equals("fld")) b.append(Objects.toString(text(kid(r, "t")), "")); else if (n.equals("br")) b.append(' ');
            }
        }
        return b.toString();
    }
    /** The first shape (groups looked into) that is a placeholder of one of these types (no type: "obj"). */
    static Element placeholder(Element tree, String... types) {
        for (Element k : kids(tree)) {
            if (k.getLocalName().equals("grpSp")) { Element f = placeholder(k, types); if (f != null) return f; continue; }
            Element ph = path(first(k), "nvPr", "ph");
            if (ph != null) for (String t : types) if (t.equals(at(ph, "type") == null ? "obj" : at(ph, "type"))) return k;
        }
        return null;
    }
    /** Slide i's title (its title placeholder's text on one line), or null. */
    synchronized String title(int i) {
        Element t = placeholder(path(xml(slides.get(i)), "cSld", "spTree"), "title", "ctrTitle");
        String s = t == null ? "" : paras(kid(t, "txBody")).replaceAll("\\s+", " ").trim();
        return s.isEmpty() ? null : s;
    }
    /** The text of slide i's shapes, tables and SmartArt, in the order they are drawn. */
    synchronized String text(int i) {
        String name = slides.get(i);
        StringBuilder b = new StringBuilder();
        texts(path(xml(name), "cSld", "spTree"), rels(name), b);
        return b.toString().trim();
    }
    void texts(Element e, Map<String, String> rels, StringBuilder b) {
        for (Element k : kids(e)) {
            String n = k.getLocalName();
            if (n.equals("txBody")) { String t = paras(k).trim(); if (!t.isEmpty()) b.append(t).append('\n'); }
            else if (n.equals("graphicData") && String.valueOf(at(k, "uri")).endsWith("/diagram")) { Element d = xml(diagram(k, rels)); if (d != null) texts(d, rels, b); }
            else texts(k, rels, b);
        }
    }
    /** Slide i's speaker notes ("" if it has none). */
    synchronized String notes(int i) {
        Element body = placeholder(path(xml(rel(slides.get(i), "/notesSlide")), "cSld", "spTree"), "body");
        return body == null ? "" : paras(kid(body, "txBody")).trim();
    }
    /** Whether slide i is hidden: a slide show leaves it out. */
    synchronized boolean hidden(int i) { Part p = part(slides.get(i)); String v = p == null ? null : at(p.root, "show"); return "0".equals(v) || "false".equals(v); }
    /** How a slide comes on in a slide show: kind none, fade, push, cover, uncover or wipe (others shown as fade), its direction, how long it takes, and after how long the show goes on by itself (-1: on a tap). */
    static final class Move { String kind = "none", dir = "l"; int ms, after = -1; }
    synchronized Move move(int i) {
        Move m = new Move();
        Part p = part(slides.get(i));
        Element t = p == null ? null : kid(p.root, "transition");
        if (p != null && t == null) for (Element ac : kids(p.root)) { // PowerPoint 2010 and later: in a choice of their own, with an older one as the fallback
            if (!ac.getLocalName().equals("AlternateContent")) continue;
            for (Element ch : kids(ac)) if ((t = kid(ch, "transition")) != null) break;
            if (t != null) break;
        }
        if (t == null) return m;
        String dur = null, spd = at(t, "spd");
        org.w3c.dom.NamedNodeMap as = t.getAttributes();
        for (int k = 0; k < as.getLength(); k++) if ("dur".equals(as.item(k).getLocalName())) dur = as.item(k).getNodeValue();
        m.ms = dur != null ? (int) Math.max(0, Math.min(10000, num(dur, 500))) : "slow".equals(spd) ? 1000 : "med".equals(spd) ? 750 : 500;
        if (at(t, "advTm") != null) m.after = (int) Math.max(0, num(at(t, "advTm"), 0));
        Element fx = null;
        for (Element e : kids(t)) { String n = e.getLocalName(); if (!n.equals("sndAc") && !n.equals("extLst")) { fx = e; break; } }
        if (fx == null) return m;
        switch (fx.getLocalName()) {
            case "cut": m.kind = "none"; break;
            case "push": case "pan": case "conveyor": case "gallery": case "ferris": m.kind = "push"; break;
            case "cover": m.kind = "cover"; break;
            case "pull": m.kind = "uncover"; break;
            case "wipe": m.kind = "wipe"; break;
            default: m.kind = "fade";
        }
        if (at(fx, "dir") != null) m.dir = at(fx, "dir");
        return m;
    }
}
