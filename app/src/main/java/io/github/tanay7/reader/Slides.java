package io.github.tanay7.reader;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.LinearGradient;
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
 * Not drawn: animations, video and audio (their poster picture is drawn), EMF/WMF pictures.
 */
final class Slides {
    static final Set<String> TYPES = Set.of("pptx", "pptm", "ppsx", "ppsm", "potx", "potm");
    static final String R = "http://schemas.openxmlformats.org/officeDocument/2006/relationships";
    static final float EMU = 12700f; // per point

    /** Where the parts are read from: a .pptx file, or parts made from an old .ppt file. size: -1 if there is no such part. */
    interface Src { long size(String part); InputStream open(String part) throws IOException; }
    static Src zip(ZipFile z) {
        return new Src() {
            public long size(String part) { ZipEntry e = z.getEntry(part); return e == null ? -1 : e.getSize(); }
            public InputStream open(String part) throws IOException { ZipEntry e = z.getEntry(part); if (e == null) throw new IOException("no " + part); return z.getInputStream(e); }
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
    private long picBytes;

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

    // ---------- drawing ----------
    int count() { return slides.size(); }

    /** Slide i on c, in points (c is scaled for anything else). */
    synchronized void draw(int i, Canvas c) {
        Part s = part(slides.get(i)), l = s == null ? null : s.up, m = l == null ? null : l.up;
        if (s == null) return;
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
        Element geo = kid(pr, "prstGeom") != null || kid(pr, "custGeom") != null ? pr : null;
        for (int i = 0; geo == null && i < inh.size(); i++) { Element q = kid(inh.get(i), "spPr"); if (kid(q, "prstGeom") != null || kid(q, "custGeom") != null) geo = q; }
        Path path = geometry(geo, r);
        Element f = fillOf(pr);
        for (int i = 0; f == null && i < inh.size(); i++) f = fillOf(kid(inh.get(i), "spPr"));
        int phc = 0;
        if (f == null && style != null) { Element ref = kid(style, "fillRef"); phc = color(ref, p, 0, 0); int idx = (int) num(at(ref, "idx"), 0); if (idx > 0) f = nth(kid(p.master().fmt, idx >= 1001 ? "bgFillStyleLst" : "fillStyleLst"), idx >= 1001 ? idx - 1001 : idx - 1); }
        if (f != null) fill(c, path, r, f, p, phc);
        Element ln = kid(pr, "ln");
        for (int i = 0; ln == null && i < inh.size(); i++) ln = path(inh.get(i), "spPr", "ln");
        int lc = 0;
        if (style != null) {
            Element ref = kid(style, "lnRef"); lc = color(ref, p, 0, 0); int idx = (int) num(at(ref, "idx"), 0);
            Element th = idx > 0 ? nth(kid(p.master().fmt, "lnStyleLst"), idx - 1) : null;
            if (ln == null) ln = th; else if (th != null && fillOf(ln) == null) { line(c, path, ln, th, p, lc, r, geo); ln = null; }
        }
        if (ln != null) line(c, path, ln, null, p, lc, r, geo);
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
        RectF tr = tx2 != null ? rect(tx2) : textRect(geo, r);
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
                c.save(); c.clipPath(path);
                Paint bp = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG); bp.setAlpha(alpha(kid(f, "blip")));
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
    /** Outlines path with line properties ln (theme line th for what ln leaves out). */
    void line(Canvas c, Path path, Element ln, Element th, Part p, int ph, RectF r, Element geo) {
        Element f = fillOf(ln); if (f == null && th != null) f = fillOf(th);
        if (f == null || f.getLocalName().equals("noFill")) return;
        Paint pt = new Paint(Paint.ANTI_ALIAS_FLAG); pt.setStyle(Paint.Style.STROKE);
        pt.setColor(f.getLocalName().equals("solidFill") ? color(f, p, ph, 0xFF000000) : f.getLocalName().equals("gradFill") ? color(first(kid(f, "gsLst")), p, ph, 0xFF000000) : ph);
        float wd = num(at(ln, "w"), th != null ? num(at(th, "w"), 9525) : 9525) / EMU;
        pt.setStrokeWidth(Math.max(.25f, wd));
        String dash = at(kid(ln, "prstDash"), "val");
        if (dash != null && !dash.equals("solid")) {
            float u = Math.max(1, wd);
            float[] d = dash.contains("dot") || dash.equals("sysDot") ? new float[]{u, 2 * u} : dash.contains("lg") ? new float[]{8 * u, 3 * u} : new float[]{4 * u, 3 * u};
            pt.setPathEffect(new DashPathEffect(d, 0));
        }
        c.drawPath(path, pt);
        String g = geo == null ? "rect" : String.valueOf(at(kid(geo, "prstGeom"), "prst"));
        if (g.equals("line") || g.startsWith("straightConnector") || g.startsWith("bentConnector") || g.startsWith("curvedConnector")) { // arrowheads
            Paint fp = new Paint(pt); fp.setStyle(Paint.Style.FILL); fp.setPathEffect(null);
            if (arrow(kid(ln, "headEnd"))) head(c, r.right, r.bottom, r.left, r.top, wd, fp);
            if (arrow(kid(ln, "tailEnd"))) head(c, r.left, r.top, r.right, r.bottom, wd, fp);
        }
    }
    static boolean arrow(Element e) { String t = at(e, "type"); return t != null && !t.equals("none"); }
    static void head(Canvas c, float x0, float y0, float x1, float y1, float wd, Paint p) {
        double a = Math.atan2(y1 - y0, x1 - x0); float s = Math.max(4, wd * 3);
        Path t = new Path(); t.moveTo(x1, y1);
        t.lineTo((float) (x1 - s * Math.cos(a - .45)), (float) (y1 - s * Math.sin(a - .45)));
        t.lineTo((float) (x1 - s * Math.cos(a + .45)), (float) (y1 - s * Math.sin(a + .45))); t.close();
        c.drawPath(t, p);
    }

    /** A shape's outline: preset shapes (the common ones; others as rectangles) or its own path. */
    static Path geometry(Element pr, RectF r) {
        Path p = new Path();
        Element cust = kid(pr, "custGeom");
        if (cust != null) { custom(cust, r, p); return p; }
        Element pg = kid(pr, "prstGeom");
        String g = pg == null ? "rect" : String.valueOf(at(pg, "prst"));
        Map<String, Float> av = new HashMap<>();
        for (Element gd : kids(kid(pg, "avLst"))) { String f = at(gd, "fmla"); if (f != null && f.startsWith("val ")) av.put(at(gd, "name"), num(f.substring(4), 0)); }
        float l = r.left, t = r.top, wd = r.width(), ht = r.height(), ss = Math.min(wd, ht);
        java.util.function.BiFunction<String, Float, Float> a = (k, d) -> (av.containsKey(k) ? av.get(k) : d) / 100000f;
        switch (g) {
            case "ellipse": case "flowChartConnector": case "cloud": p.addOval(r, Path.Direction.CW); break;
            case "roundRect": case "flowChartAlternateProcess": { float q = ss * a.apply("adj", 16667f); p.addRoundRect(r, q, q, Path.Direction.CW); break; }
            case "flowChartTerminator": p.addRoundRect(r, ss / 2, ss / 2, Path.Direction.CW); break;
            case "triangle": case "flowChartExtract": poly(p, l + wd * a.apply("adj", 50000f), t, r.right, r.bottom, l, r.bottom); break;
            case "rtTriangle": poly(p, l, t, r.right, r.bottom, l, r.bottom); break;
            case "diamond": case "flowChartDecision": poly(p, r.centerX(), t, r.right, r.centerY(), r.centerX(), r.bottom, l, r.centerY()); break;
            case "parallelogram": case "flowChartInputOutput": { float d = ss * a.apply("adj", 25000f); poly(p, l + d, t, r.right, t, r.right - d, r.bottom, l, r.bottom); break; }
            case "trapezoid": { float d = ss * a.apply("adj", 25000f); poly(p, l + d, t, r.right - d, t, r.right, r.bottom, l, r.bottom); break; }
            case "pentagon": poly(p, r.centerX(), t, r.right, t + ht * .38f, l + wd * .81f, r.bottom, l + wd * .19f, r.bottom, l, t + ht * .38f); break;
            case "hexagon": { float d = ss * a.apply("adj", 25000f); poly(p, l + d, t, r.right - d, t, r.right, r.centerY(), r.right - d, r.bottom, l + d, r.bottom, l, r.centerY()); break; }
            case "octagon": { float d = ss * a.apply("adj", 29289f); poly(p, l + d, t, r.right - d, t, r.right, t + d, r.right, r.bottom - d, r.right - d, r.bottom, l + d, r.bottom, l, r.bottom - d, l, t + d); break; }
            case "homePlate": { float d = ss * a.apply("adj", 50000f); poly(p, l, t, r.right - d, t, r.right, r.centerY(), r.right - d, r.bottom, l, r.bottom); break; }
            case "chevron": { float d = ss * a.apply("adj", 50000f); poly(p, l, t, r.right - d, t, r.right, r.centerY(), r.right - d, r.bottom, l, r.bottom, l + d, r.centerY()); break; }
            case "rightArrow": case "leftArrow": {
                float sh = ht * a.apply("adj1", 50000f) / 2, hd = ss * a.apply("adj2", 50000f), cy = r.centerY();
                if (g.equals("rightArrow")) poly(p, l, cy - sh, r.right - hd, cy - sh, r.right - hd, t, r.right, cy, r.right - hd, r.bottom, r.right - hd, cy + sh, l, cy + sh);
                else poly(p, r.right, cy - sh, l + hd, cy - sh, l + hd, t, l, cy, l + hd, r.bottom, l + hd, cy + sh, r.right, cy + sh);
                break;
            }
            case "upArrow": case "downArrow": {
                float sh = wd * a.apply("adj1", 50000f) / 2, hd = ss * a.apply("adj2", 50000f), cx = r.centerX();
                if (g.equals("downArrow")) poly(p, cx - sh, t, cx + sh, t, cx + sh, r.bottom - hd, r.right, r.bottom - hd, cx, r.bottom, l, r.bottom - hd, cx - sh, r.bottom - hd);
                else poly(p, cx - sh, r.bottom, cx + sh, r.bottom, cx + sh, t + hd, r.right, t + hd, cx, t, l, t + hd, cx - sh, t + hd);
                break;
            }
            case "plus": case "mathPlus": { float d = ss * a.apply("adj", 25000f);
                poly(p, l + d, t, r.right - d, t, r.right - d, t + d, r.right, t + d, r.right, r.bottom - d, r.right - d, r.bottom - d, r.right - d, r.bottom, l + d, r.bottom, l + d, r.bottom - d, l, r.bottom - d, l, t + d, l + d, t + d); break; }
            case "star5": {
                float[] pts = new float[20];
                for (int i = 0; i < 10; i++) { double an = Math.toRadians(-90 + i * 36); float rr = i % 2 == 0 ? 1 : .382f; pts[2 * i] = r.centerX() + (float) Math.cos(an) * wd / 2 * rr; pts[2 * i + 1] = r.centerY() + (float) Math.sin(an) * ht / 2 * rr; }
                poly(p, pts); break;
            }
            case "snip1Rect": { float d = ss * a.apply("adj", 16667f); poly(p, l, t, r.right - d, t, r.right, t + d, r.right, r.bottom, l, r.bottom); break; }
            case "round2SameRect": { float d = ss * a.apply("adj1", 16667f); p.addRoundRect(r, new float[]{d, d, d, d, 0, 0, 0, 0}, Path.Direction.CW); break; }
            case "round1Rect": { float d = ss * a.apply("adj", 16667f); p.addRoundRect(r, new float[]{0, 0, d, d, 0, 0, 0, 0}, Path.Direction.CW); break; }
            case "line": case "straightConnector1": case "bentConnector2": case "bentConnector3": case "bentConnector4": case "curvedConnector2": case "curvedConnector3":
                p.moveTo(l, t); p.lineTo(r.right, r.bottom); break;
            default: p.addRect(r, Path.Direction.CW);
        }
        return p;
    }
    /** Where a shape's text goes: inside the shape for ellipses, rounded rectangles, diamonds and triangles (as PowerPoint's shape definitions say); else its whole box. */
    static RectF textRect(Element pr, RectF r) {
        Element pg = kid(pr, "prstGeom");
        String g = pg == null ? "rect" : String.valueOf(at(pg, "prst"));
        float w = r.width(), h = r.height(), a = -1;
        for (Element gd : kids(kid(pg, "avLst"))) { String fm = at(gd, "fmla"); if (fm != null && fm.startsWith("val ")) a = num(fm.substring(4), -1); }
        switch (g) {
            case "ellipse": case "flowChartConnector": { float dx = w * .14645f, dy = h * .14645f; return new RectF(r.left + dx, r.top + dy, r.right - dx, r.bottom - dy); }
            case "roundRect": { float d = Math.min(w, h) * (a < 0 ? 16667 : a) / 100000f * .29289f; return new RectF(r.left + d, r.top + d, r.right - d, r.bottom - d); }
            case "diamond": case "flowChartDecision": return new RectF(r.left + w / 4, r.top + h / 4, r.right - w / 4, r.bottom - h / 4);
            case "triangle": { float x1 = w * (a < 0 ? 50000 : a) / 200000f; return new RectF(r.left + x1, r.top + h / 2, r.left + x1 + w / 2, r.bottom); }
            default: return r;
        }
    }
    static void poly(Path p, float... xy) { p.moveTo(xy[0], xy[1]); for (int i = 2; i + 1 < xy.length; i += 2) p.lineTo(xy[i], xy[i + 1]); p.close(); }
    /** A custom shape's paths, each scaled from its own size to r; points that are not numbers count as 0. */
    static void custom(Element cust, RectF r, Path out) {
        for (Element pa : kids(kid(cust, "pathLst"))) {
            float sx = r.width() / Math.max(1, num(at(pa, "w"), r.width() * EMU)), sy = r.height() / Math.max(1, num(at(pa, "h"), r.height() * EMU));
            float cx = r.left, cy = r.top;
            for (Element cmd : kids(pa)) {
                List<Element> pts = kids(cmd); float[] q = new float[pts.size() * 2];
                for (int i = 0; i < pts.size(); i++) { q[2 * i] = r.left + num(at(pts.get(i), "x"), 0) * sx; q[2 * i + 1] = r.top + num(at(pts.get(i), "y"), 0) * sy; }
                switch (cmd.getLocalName()) {
                    case "moveTo": if (q.length >= 2) { out.moveTo(q[0], q[1]); cx = q[0]; cy = q[1]; } break;
                    case "lnTo": if (q.length >= 2) { out.lineTo(q[0], q[1]); cx = q[0]; cy = q[1]; } break;
                    case "cubicBezTo": if (q.length >= 6) { out.cubicTo(q[0], q[1], q[2], q[3], q[4], q[5]); cx = q[4]; cy = q[5]; } break;
                    case "quadBezTo": if (q.length >= 4) { out.quadTo(q[0], q[1], q[2], q[3]); cx = q[2]; cy = q[3]; } break;
                    case "arcTo": {
                        float wr = num(at(cmd, "wR"), 0) * sx, hr = num(at(cmd, "hR"), 0) * sy, st = num(at(cmd, "stAng"), 0) / 60000f, sw = num(at(cmd, "swAng"), 0) / 60000f;
                        double s0 = Math.toRadians(st);
                        float ox = cx - wr * (float) Math.cos(s0), oy = cy - hr * (float) Math.sin(s0);
                        out.arcTo(new RectF(ox - wr, oy - hr, ox + wr, oy + hr), st, sw);
                        double e = Math.toRadians(st + sw); cx = ox + wr * (float) Math.cos(e); cy = oy + hr * (float) Math.sin(e);
                        break;
                    }
                    case "close": out.close(); break;
                    default:
                }
            }
        }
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
        if (b != null) {
            Element pg = kid(pr, "prstGeom");
            if (pg != null && !"rect".equals(at(pg, "prst"))) c.clipPath(geometry(pr, r));
            Paint bp = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG); bp.setAlpha(alpha(kid(bf, "blip")));
            c.drawBitmap(b, crop(kid(bf, "srcRect"), b), r, bp);
        }
        Element ln = kid(pr, "ln");
        if (ln != null) line(c, geometry(pr, r), ln, null, p, 0, r, pr);
        c.restore();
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
            BitmapFactory.Options o = new BitmapFactory.Options(); o.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(data, 0, data.length, o);
            if (o.outWidth <= 0 || o.outHeight <= 0) return null;
            int want = Math.max(64, Math.min(2400, Math.round(Math.max(r.width(), r.height()) * 2.5f)));
            int sample = 1; while (Math.max(o.outWidth, o.outHeight) / (sample * 2) >= want) sample *= 2;
            String key = part + "@" + sample;
            Bitmap b = pics.get(key);
            if (b != null) return b;
            o = new BitmapFactory.Options(); o.inSampleSize = sample;
            b = BitmapFactory.decodeByteArray(data, 0, data.length, o);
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
        return l == null ? 0 : l.getHeight();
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
        Element fit = kid(bp, "normAutofit");
        float scale = fit == null ? 1 : num(at(fit, "fontScale"), 100000) / 100000f, less = fit == null ? 0 : num(at(fit, "lnSpcReduction"), 0) / 100000f;
        RectF box = new RectF(r);
        c.save();
        boolean side = vert != null && (vert.equals("vert") || vert.equals("eaVert") || vert.equals("vert270") || vert.equals("wordArtVert"));
        if (side) { c.rotate(vert.equals("vert270") ? -90 : 90, r.centerX(), r.centerY()); box.set(r.centerX() - r.height() / 2, r.centerY() - r.width() / 2, r.centerX() + r.height() / 2, r.centerY() + r.width() / 2); }
        float wd = box.width() - (lI + rI) / EMU;
        boolean wrap = !"none".equals(bodyAttr(bodies, "wrap"));
        StaticLayout l = layout(tx, wrap ? Math.max(1, wd) : 100000, p, slide, lists, color, scale, less, cell != null && "b".equals(cell[1]));
        if (l != null) {
            float avail = box.height() - (tI + bI) / EMU, y = box.top + tI / EMU, x = box.left + lI / EMU;
            if ("ctr".equals(anchor)) y += (avail - l.getHeight()) / 2; else if ("b".equals(anchor)) y += avail - l.getHeight();
            if (!wrap) { // as wide as the text, placed by its alignment
                float lw = 0; for (int i = 0; i < l.getLineCount(); i++) lw = Math.max(lw, l.getLineWidth(i));
                Layout.Alignment al = l.getParagraphAlignment(0);
                x += al == Layout.Alignment.ALIGN_CENTER ? (wd - lw) / 2 - (100000 - lw) / 2 : al == Layout.Alignment.ALIGN_OPPOSITE ? wd - 100000 : 0;
            }
            c.translate(x, y); l.draw(c);
        }
        c.restore();
    }
    static float body(List<Element> bodies, String k, float def) { String v = bodyAttr(bodies, k); return v == null ? def : num(v, def); }
    static String bodyAttr(List<Element> bodies, String k) { for (Element b : bodies) { String v = at(b, k); if (v != null) return v; } return null; }

    /** The text as one layout: its paragraphs with their levels' looks. */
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
                float sz = num(attr(runs, "sz"), 1800) / 100f * scale;
                String base = attr(runs, "baseline");
                if (base != null && num(base, 0) != 0) { sz *= .65f; b.setSpan(num(base, 0) > 0 ? new android.text.style.SuperscriptSpan() : new android.text.style.SubscriptSpan(), s0, s1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE); }
                b.setSpan(new AbsoluteSizeSpan(Math.max(1, Math.round(sz))), s0, s1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                Element fill = null;
                for (int q = 0; q < runs.size() && fill == null; q++) { if (q == 2 && color != 0) break; fill = fillOf(runs.get(q)); } // a style's colour comes before the defaults
                int col = fill != null && fill.getLocalName().equals("solidFill") ? color(fill, p, color != 0 ? color : 0xFF000000, 0xFF000000) : color != 0 ? color : scheme("tx1", p, 0);
                b.setSpan(new ForegroundColorSpan(col), s0, s1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                String font = font(runs, p, lists);
                int st = (on(attr(runs, "b")) || bold ? Typeface.BOLD : 0) | (on(attr(runs, "i")) ? Typeface.ITALIC : 0);
                Typeface face = Typeface.create(family(font), st);
                b.setSpan(new TypefaceSpan(face), s0, s1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                if (narrow(font)) b.setSpan(new ScaleXSpan(.9f), s0, s1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                String u = attr(runs, "u"); if (u != null && !u.equals("none")) b.setSpan(new UnderlineSpan(), s0, s1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                String sk = attr(runs, "strike"); if (sk != null && !sk.equals("noStrike")) b.setSpan(new StrikethroughSpan(), s0, s1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                if (firstSize == 0) { firstSize = sz; firstColor = col; firstFace = face; }
            }
            boolean empty = b.length() == start;
            ArrayList<Element> endRun = new ArrayList<>(runs); endRun.set(0, kid(para, "endParaRPr"));
            float endSize = num(attr(endRun, "sz"), 1800) / 100f * scale;
            if (pi < ps.size() - 1 || empty) b.append(pi < ps.size() - 1 ? "\n" : "\u200B");
            int end = b.length();
            if (empty) b.setSpan(new AbsoluteSizeSpan(Math.max(1, Math.round(endSize))), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            if (end == start) continue;
            any |= !empty;
            String al = pattr(chain, "algn");
            Layout.Alignment a = "ctr".equals(al) ? Layout.Alignment.ALIGN_CENTER : "r".equals(al) ? Layout.Alignment.ALIGN_OPPOSITE : Layout.Alignment.ALIGN_NORMAL;
            paraSpans.add(new Object[]{new AlignmentSpan.Standard(a), start, end});
            Para ps2 = new Para();
            float marL = num(pattr(chain, "marL"), 0) / EMU, ind = num(pattr(chain, "indent"), 0) / EMU;
            float size = firstSize > 0 ? firstSize : endSize;
            // bullets
            Element bu = null; for (Element q : chain) { if (q == null) continue; for (String k : new String[]{"buNone", "buChar", "buAutoNum", "buBlip"}) if (bu == null) bu = kid(q, k); if (bu != null) break; }
            if (lvl != lastLvl) { if (lvl > lastLvl) for (int i = lvl; i < 9; i++) auto[i] = 0; lastLvl = lvl; }
            if (bu != null && !empty && !bu.getLocalName().equals("buNone")) {
                String sym = null;
                if (bu.getLocalName().equals("buChar")) sym = symbol(at(bu, "char"), pattrEl(chain, "buFont", "typeface"));
                else if (bu.getLocalName().equals("buAutoNum")) { int n = (int) num(at(bu, "startAt"), 1) + auto[lvl]++; sym = autonum(at(bu, "type"), n); }
                else sym = "\u2022";
                if (sym != null) {
                    TextPaint tp = new TextPaint(Paint.ANTI_ALIAS_FLAG);
                    Element bc = null; for (Element q : chain) { if (kid(q, "buClrTx") != null) break; if ((bc = kid(q, "buClr")) != null) break; } // buClrTx: as the text
                    tp.setColor(bc != null ? color(bc, p, 0, firstColor) : firstColor);
                    float bsz = size;
                    for (Element q : chain) {
                        if (kid(q, "buSzTx") != null) break;
                        if (kid(q, "buSzPct") != null) { bsz = size * num(at(kid(q, "buSzPct"), "val"), 100000) / 100000f; break; }
                        if (kid(q, "buSzPts") != null) { bsz = num(at(kid(q, "buSzPts"), "val"), 1800) / 100f * scale; break; }
                    }
                    tp.setTextSize(bsz);
                    tp.setTypeface(bu.getLocalName().equals("buAutoNum") && firstFace != null ? firstFace : Typeface.DEFAULT);
                    ps2.bullet = sym; ps2.paint = tp; ps2.at = Math.max(0, marL + ind);
                    ps2.first = Math.max(marL, ps2.at + tp.measureText(sym) + size * .25f); ps2.rest = marL;
                }
            } else { ps2.first = Math.max(0, marL + ind); ps2.rest = marL; }
            // spacing
            Element ln = null; for (Element q : chain) if ((ln = kid(q, "lnSpc")) != null) break;
            ps2.line = ln == null ? 1 : kid(ln, "spcPct") != null ? num(at(kid(ln, "spcPct"), "val"), 100000) / 100000f : 0;
            if (ln != null && kid(ln, "spcPts") != null) ps2.pts = num(at(kid(ln, "spcPts"), "val"), 0) / 100f;
            if (ps2.line > 0) ps2.line = Math.max(.5f, ps2.line - less);
            ps2.before = spacing(chain, "spcBef", size); ps2.after = spacing(chain, "spcAft", size);
            paraSpans.add(new Object[]{ps2, start, end});
        }
        if (!any) return null;
        for (Object[] o : paraSpans) b.setSpan(o[0], (int) o[1], (int) o[2], Spanned.SPAN_PARAGRAPH);
        TextPaint tp = new TextPaint(Paint.ANTI_ALIAS_FLAG); tp.setTextSize(18 * scale); tp.setColor(color != 0 ? color : scheme("tx1", p, 0));
        return StaticLayout.Builder.obtain(b, 0, b.length(), tp, Math.max(1, Math.round(width))).setIncludePad(false).build();
    }
    static String text(Element t) { return t == null ? null : t.getTextContent(); }
    /** The first value of a run attribute along the chain (the run's own properties, then its levels' defaults). */
    static String attr(List<Element> runs, String k) { for (Element e : runs) { String v = at(e, k); if (v != null) return v; } return null; }
    static String pattr(List<Element> chain, String k) { return attr(chain, k); }
    static String pattrEl(List<Element> chain, String el, String k) { for (Element e : chain) { Element x = kid(e, el); if (x != null) return at(x, k); } return null; }
    static float spacing(List<Element> chain, String k, float size) {
        for (Element q : chain) {
            Element s = kid(q, k); if (s == null) continue;
            if (kid(s, "spcPts") != null) return num(at(kid(s, "spcPts"), "val"), 0) / 100f;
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
        String bullet; TextPaint paint; float at, first, rest, line = 1, pts, before, after;
        @Override public int getLeadingMargin(boolean f) { return Math.round(f ? first : rest); }
        @Override public void drawLeadingMargin(Canvas c, Paint p, int x, int dir, int top, int baseline, int bottom, CharSequence text, int start, int end, boolean f, Layout l) {
            if (bullet == null || !f || !(text instanceof Spanned) || ((Spanned) text).getSpanStart(this) != start) return;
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
