package io.github.tanay7.reader;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Old PowerPoint files (PowerPoint 97 to 2003: .ppt, .pps, .pot) as the parts of a .pptx, for Slides to draw. The
 * records (MS-PPT) and drawings (MS-ODRAW) become PresentationML: each slide's shapes, pictures and text, with the
 * looks its text takes from the master's text styles worked out in full and the colours of the slide's colour
 * scheme; the masters' shapes and backgrounds (a title master as a layout); notes, hidden slides and transitions.
 * A slide is made when it is first read, and a picture is read from the file only when it is drawn.
 */
final class Ppt implements Slides.Src {
    /** EMU in a master unit (576 to the inch). */
    static final double MU = 1587.5;
    static final String XML = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>";
    static final String NS = "xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" xmlns:r=\"" + Slides.R + "\" xmlns:p=\"http://schemas.openxmlformats.org/presentationml/2006/main\"";
    static final String REL = "http://schemas.openxmlformats.org/officeDocument/2006/relationships/";
    static final String TREE = "<p:nvGrpSpPr><p:cNvPr id=\"1\" name=\"\"/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr><p:grpSpPr/>";
    /** OfficeArt shape types (MS-ODRAW MSOSPT) by number, as DrawingML presets (paired as Apache POI's ShapeType pairs them). */
    static final String[] PRESET = (""
        + "rect,rect,roundRect,ellipse,diamond,triangle,rtTriangle,parallelogram,trapezoid,hexagon,octagon,plus,star5,rightArrow,rightArrow,homePlate,cube,"
        + "wedgeRoundRectCallout,star16,arc,line,plaque,can,donut,rect,rect,rect,rect,rect,rect,rect,rect,straightConnector1,bentConnector2,bentConnector3,"
        + "bentConnector4,bentConnector5,curvedConnector2,curvedConnector3,curvedConnector4,curvedConnector5,callout1,callout2,callout3,accentCallout1,"
        + "accentCallout2,accentCallout3,borderCallout1,borderCallout2,borderCallout3,accentBorderCallout1,accentBorderCallout2,accentBorderCallout3,ribbon,"
        + "ribbon2,chevron,pentagon,noSmoking,star8,star16,star32,wedgeRectCallout,wedgeRoundRectCallout,wedgeEllipseCallout,wave,foldedCorner,leftArrow,"
        + "downArrow,upArrow,leftRightArrow,upDownArrow,irregularSeal1,irregularSeal2,lightningBolt,heart,rect,quadArrow,leftArrowCallout,rightArrowCallout,"
        + "upArrowCallout,downArrowCallout,leftRightArrowCallout,upDownArrowCallout,quadArrowCallout,bevel,leftBracket,rightBracket,leftBrace,rightBrace,"
        + "leftUpArrow,bentUpArrow,bentArrow,star24,stripedRightArrow,notchedRightArrow,blockArc,smileyFace,verticalScroll,horizontalScroll,circularArrow,"
        + "circularArrow,uturnArrow,curvedRightArrow,curvedLeftArrow,curvedUpArrow,curvedDownArrow,cloudCallout,ellipseRibbon,ellipseRibbon2,flowChartProcess,"
        + "flowChartDecision,flowChartInputOutput,flowChartPredefinedProcess,flowChartInternalStorage,flowChartDocument,flowChartMultidocument,"
        + "flowChartTerminator,flowChartPreparation,flowChartManualInput,flowChartManualOperation,flowChartConnector,flowChartPunchedCard,flowChartPunchedTape,"
        + "flowChartSummingJunction,flowChartOr,flowChartCollate,flowChartSort,flowChartExtract,flowChartMerge,flowChartOfflineStorage,flowChartOnlineStorage,"
        + "flowChartMagneticTape,flowChartMagneticDisk,flowChartMagneticDrum,flowChartDisplay,flowChartDelay,rect,rect,rect,rect,rect,rect,rect,rect,rect,rect,"
        + "rect,rect,rect,rect,rect,rect,rect,rect,rect,rect,rect,rect,rect,rect,rect,rect,rect,rect,rect,rect,rect,rect,rect,rect,rect,rect,rect,rect,rect,rect,"
        + "flowChartAlternateProcess,flowChartOffpageConnector,callout1,accentCallout1,borderCallout1,accentBorderCallout1,leftRightUpArrow,sun,moon,bracketPair,"
        + "bracePair,star4,doubleWave,actionButtonBlank,actionButtonHome,actionButtonHelp,actionButtonInformation,actionButtonForwardNext,"
        + "actionButtonBackPrevious,actionButtonEnd,actionButtonBeginning,actionButtonReturn,actionButtonDocument,actionButtonSound,actionButtonMovie,rect,rect"
        ).split(",");
    static final String[] DASH = {"solid", "sysDash", "sysDot", "sysDashDot", "sysDashDotDot", "dot", "dash", "lgDash", "dashDot", "lgDashDot", "lgDashDotDot"};
    static final String[] HEAD = {"none", "triangle", "stealth", "diamond", "oval", "arrow", "arrow", "arrow"}, SIZE = {"sm", "med", "lg"};
    /** Automatic numbers (TextAutoNumberSchemeEnum), the first sixteen: the ones drawn with Latin letters, digits and Roman numerals. */
    static final String[] ANM = {"alphaLcPeriod", "alphaUcPeriod", "arabicParenR", "arabicPeriod", "romanLcParenBoth", "romanLcParenR", "romanLcPeriod", "romanUcPeriod",
        "alphaLcParenBoth", "alphaLcParenR", "alphaUcParenBoth", "alphaUcParenR", "arabicParenBoth", "arabicPlain", "romanUcParenBoth", "romanUcParenR"};
    static final String[] ALIGN = {"l", "ctr", "r", "just", "dist", "thaiDist", "justLow"};
    /** The colours of a file that has no colour scheme: PowerPoint's default (background, text, shadows, title, fills, accents). */
    static final int[] SCHEME = {0xFFFFFF, 0x000000, 0x808080, 0x000000, 0xBBE0E3, 0x333399, 0x009999, 0x99CC00};
    /** OfficeArt's system colours (button face, window text, menu...), as Windows' classic ones. */
    static final int[] SYS = {0xC0C0C0, 0x000000, 0xC0C0C0, 0x000080, 0xFFFFFF, 0xFFFFFF, 0x000080, 0xFFFFFF, 0x808080, 0x000000, 0x808080, 0x808080,
            0xC0C0C0, 0xFFFFE1, 0x000000, 0x000000, 0xC0C0C0, 0xFFFFFF, 0x000000, 0xE0E0E0};
    /** Shape properties that hold arrays (their stated length may leave out the array's 6-byte header). */
    static final Set<Integer> ARRAYS = Set.of(0x145, 0x146, 0x151, 0x152, 0x153, 0x156, 0x157, 0x197, 0x1CF, 0x383);
    static final int NONE = Integer.MIN_VALUE;

    private final Map<String, byte[]> st;
    private final byte[] p;
    private final ByteBuffer b;
    private final HashMap<Integer, Integer> persist = new HashMap<>();
    private int docHf = -1; // the document's headers and footers for slides
    private final ArrayList<String> bulletPics = new ArrayList<>(); // the document's picture bullets ("___PPT9" tag), as parts, by the number paragraphs name them with
    private final HashMap<String, int[][]> outline9 = new HashMap<>(); // the slides' outline texts' picture bullets and numbering, by slide id and text kind
    private final HashMap<String, byte[]> parts = new HashMap<>();
    private final HashMap<String, int[]> later = new HashMap<>(); // slides and notes, made when read: {0 a slide / 1 its notes, index}
    private final LinkedHashMap<String, byte[]> made = new LinkedHashMap<>(16, .75f, true); // those made last
    private final HashMap<String, List<Txt>> bodies = new HashMap<>(); // a slide part's texts, as its Ctx.bodies
    private int docAt = -1, lastEdit = -1; // the document record; the newest edit (UserEditAtom), -1 if the edit history is damaged
    private final HashMap<String, long[]> media = new HashMap<>(); // {1: in the Pictures stream / 0: in this one, offset, length, 1: a DIB}
    private final HashMap<Integer, String> pics = new HashMap<>(); // a picture's number: its part (null: none Android can draw)
    private final ArrayList<Integer> bstore = new ArrayList<>();
    private final HashMap<Integer, String> fonts = new HashMap<>();
    private final ArrayList<Master> masters = new ArrayList<>();
    private final ArrayList<Sl> slides = new ArrayList<>();
    private final HashMap<Integer, Integer> spids = new HashMap<>(); // the masters' shapes by id
    private boolean indexed;
    private final Opt defaults = new Opt();
    private final Pf envPf = new Pf();
    private final Cf envCf = new Cf();
    private Lv[] envOther;
    private long w = 5760, h = 4320; // slide size in master units (10 by 7.5 inches unless the file says)

    /** A shape's properties (OfficeArtFOPT): plain values, and where complex ones are ({offset, length}); up: the ones under them. */
    static final class Opt {
        final HashMap<Integer, Integer> v = new HashMap<>(); final HashMap<Integer, int[]> cx = new HashMap<>(); Opt up;
        Integer get(int id) { for (Opt o = this; o != null; o = o.up) { Integer x = o.v.get(id); if (x != null) return x; } return null; }
        int get(int id, int def) { Integer x = get(id); return x == null ? def : x; }
        int[] complex(int id) { for (Opt o = this; o != null; o = o.up) { int[] x = o.cx.get(id); if (x != null) return x; } return null; }
        /** Bit of the boolean property group id: from the first properties whose "use" bit for it is set, else def. */
        boolean bit(int id, int bit, boolean def) {
            for (Opt o = this; o != null; o = o.up) { Integer x = o.v.get(id); if (x != null && (x >>> (16 + bit) & 1) != 0) return (x >>> bit & 1) != 0; }
            return def;
        }
    }
    /** Paragraph looks (TextPFException), by mask bit: 0 has a bullet, 1-3 the bullet's own font, colour, size; 4 bullet font, 5 colour, 6 size, 7 character; 8 left margin, 10 bullet indent, 11 alignment, 12 line spacing, 13 space before, 14 after. */
    static final class Pf {
        int set; final int[] v = new int[16];
        boolean has(int k) { return (set >>> k & 1) != 0; }
        int get(int k, int def) { return has(k) ? v[k] : def; }
        void put(int k, int x) { v[k] = x; set |= 1 << k; }
        void under(Pf o) { if (o != null) for (int k = 0; k < 16; k++) if (o.has(k) && !has(k)) put(k, o.v[k]); }
    }
    /** Character looks (TextCFException), by mask bit: 0 bold, 1 italic, 2 underline (0-15: style bits), 16 font, 17 size, 18 colour, 19 raised or lowered. */
    static final class Cf {
        int set; final int[] v = new int[21];
        boolean has(int k) { return (set >>> k & 1) != 0; }
        int get(int k, int def) { return has(k) ? v[k] : def; }
        void put(int k, int x) { v[k] = x; set |= 1 << k; }
        void under(Cf o) { if (o != null) for (int k = 0; k < 21; k++) if (o.has(k) && !has(k)) put(k, o.v[k]); }
    }
    /** A level of a master's text style. */
    static final class Lv { final Pf pf = new Pf(); final Cf cf = new Cf(); }
    /** A text: its kind (0 title, 1 body, 2 notes, 4 other, 5 subtitle, 6 centred title, 7 half body, 8 quarter body), characters, style and ruler records, slide number fields. */
    static final class Txt {
        int type = 4, style = -1, ruler = -1, len = -1; String s = ""; final HashSet<Integer> fields = new HashSet<>(); int[][] pp9;
        int head = -1, chars = -1, owner = -1; final ArrayList<Integer> recs = new ArrayList<>(); // its records, and the slide or document record holding them (for saving)
    } // len: the text its style records were written for, when s replaced it; pp9: an outline text's picture bullets and numbering
    /** An entry of a slide list (SlideListWithText): the record it names, its id, and the texts after it. */
    static final class Entry { int ref, id; final ArrayList<Txt> texts = new ArrayList<>(); }
    /** A master: a main one, or a title master (shown as a layout over its main master). */
    static final class Master {
        int at = -1, id, flags, ref; boolean title; Master main; int[] scheme; final Lv[][] styles = new Lv[9][]; List<Txt> texts = new ArrayList<>(); String part, layout;
        int[][][] ext = new int[9][][]; // its picture bullets and numbering by text kind and level (pf9)
        Master main() { return title && main != null ? main : this; }
        int[] colors() { return title && main != null && ((flags & 2) != 0 || scheme == null) ? main.colors() : scheme != null ? scheme : SCHEME; }
    }
    /** A slide: its record, flags (1 the master's shapes, 2 its colours, 4 its background), master, own colours, notes. */
    static final class Sl { int at, flags, notes = -1; Master m; int[] scheme; List<Txt> texts = new ArrayList<>(), notesTexts = new ArrayList<>(); }
    /** What a part is made with: its relationships, shape ids, colours, master text styles, the texts its shapes point to. */
    final class Ctx {
        final StringBuilder rels = new StringBuilder(); final HashMap<String, String> ids = new HashMap<>();
        int id = 2, slide; boolean master; int[] scheme = SCHEME; Master m; List<Txt> texts = new ArrayList<>();
        int[][] num; // the numbered lists of the shape being written (pp9)
        final ArrayList<Txt> bodies = new ArrayList<>(); // the text each text body written shows, in order (null: none that can be saved back)
        String[] hf; // writing a master's date, slide number and footer onto a slide: what it shows in them
        String rel(String type, String target) {
            String k = type + " " + target, r = ids.get(k);
            if (r == null) { r = "rId" + (ids.size() + 1); ids.put(k, r); rels.append("<Relationship Id=\"").append(r).append("\" Type=\"").append(REL).append(type).append("\" Target=\"").append(target).append("\"/>"); }
            return r;
        }
    }

    /** The parts of an old PowerPoint file's slides, from its streams (Docs.cfb). */
    static Slides.Src open(Map<String, byte[]> st) throws IOException {
        try { return new Ppt(st); } catch (UncheckedIOException e) { throw e.getCause(); }
    }
    Ppt(Map<String, byte[]> st) throws IOException {
        this.st = st;
        byte[] doc = st.get("PowerPoint Document"), cu = st.get("Current User");
        if (doc == null) throw new IOException("not a PowerPoint 97-2003 file");
        p = doc; b = ByteBuffer.wrap(p).order(ByteOrder.LITTLE_ENDIAN);
        int docRef = -1; boolean whole = cu != null && cu.length >= 20;
        if (whole) { // Current User -> the newest edit -> the persist directory (newer entries win)
            ByteBuffer c = ByteBuffer.wrap(cu).order(ByteOrder.LITTLE_ENDIAN);
            if (c.getInt(12) == 0xF3D1C4DF) throw new IOException("this file is password-protected");
            lastEdit = c.getInt(16);
            for (int e = c.getInt(16), guard = 0; e != 0; guard++) {
                if (e < 0 || e > p.length - 28 || type(e) != 0x0FF5 || guard >= 1000) { whole = false; break; }
                if (docRef < 0) docRef = b.getInt(e + 24);
                int q = b.getInt(e + 20);
                if (q >= 0 && q <= p.length - 8 && type(q) == 0x1772) dir(q, persist, false);
                int prev = b.getInt(e + 16);
                if (prev == e) { whole = false; break; } // an edit that names itself as the one before it
                e = prev;
            }
        }
        if (!whole) lastEdit = -1;
        if (!whole) { // a damaged edit history: every persist directory in the file, in order, for what the history does not give
            HashMap<Integer, Integer> all = new HashMap<>(); int last = -1;
            for (int q = 0; q + 8 <= p.length; ) {
                long l = b.getInt(q + 4) & 0xffffffffL;
                if (q + 8 + l > p.length) break;
                if (type(q) == 0x1772) dir(q, all, true); else if (type(q) == 0x0FF5 && l >= 20) last = b.getInt(q + 24);
                q += 8 + (int) l;
            }
            for (Map.Entry<Integer, Integer> en : all.entrySet()) persist.putIfAbsent(en.getKey(), en.getValue());
            if (docRef < 0) docRef = last;
        }
        Integer d = persist.get(docRef);
        if (d != null && (!ok(d) || type(d) != 0x03E8)) d = null;
        for (int q = 0; d == null && q + 8 <= p.length; ) { // no usable edit history: the first document record
            if (type(q) == 0x03E8) d = q;
            long l = b.getInt(q + 4) & 0xffffffffL;
            if (q + 8 + l > p.length) break;
            q += 8 + (int) l;
        }
        if (d == null) throw new IOException(cu != null && cu.length < 28 ? "a PowerPoint 95 or older file" : "not a valid PowerPoint file"); // as Apache POI tells them apart
        docAt = d;
        read(d);
        if (slides.isEmpty()) throw new IOException("this presentation has no slides");
    }

    /** A persist directory's entries into m: over the ones there (a later directory), or under them (an older one). */
    private void dir(int q, Map<Integer, Integer> m, boolean over) {
        int end = end(q);
        for (int r = q + 8; r + 4 <= end; ) {
            int hd = b.getInt(r), id = hd & 0xFFFFF, k = hd >>> 20;
            r += 4;
            for (int i = 0; i < k && r + 4 <= end; i++, r += 4) if (over) m.put(id + i, b.getInt(r)); else m.putIfAbsent(id + i, b.getInt(r));
        }
    }

    // ---------- records ----------
    private int u16(int i) { return (p[i] & 0xff) | (p[i + 1] & 0xff) << 8; }
    private int u16(int q, int e) { if (q + 2 > e) throw new IndexOutOfBoundsException(); return u16(q); }
    private int i32(int q, int e) { if (q + 4 > e) throw new IndexOutOfBoundsException(); return b.getInt(q); }
    private boolean ok(int at) { return at >= 0 && at <= p.length - 8; }
    private int type(int at) { return u16(at + 2); }
    private int inst(int at) { return u16(at) >>> 4; }
    private int end(int at) { return (int) Math.min(p.length, at + 8L + (b.getInt(at + 4) & 0xffffffffL)); }
    /** The records inside the container at "at". */
    private List<Integer> kids(int at) {
        ArrayList<Integer> out = new ArrayList<>();
        if (!ok(at) || (u16(at) & 0xF) != 0xF) return out;
        int e = end(at);
        for (int q = at + 8; q + 8 <= e; ) {
            out.add(q);
            long l = b.getInt(q + 4) & 0xffffffffL;
            if (q + 8 + l > e) break;
            q += 8 + (int) l;
        }
        return out;
    }
    private int kid(int at, int type) { for (int k : kids(at)) if (type(k) == type) return k; return -1; }
    private int kid(int at, int type, int inst) { for (int k : kids(at)) if (type(k) == type && inst(k) == inst) return k; return -1; }
    private String str16(int at, int len, boolean cut) {
        if (at < 0 || len <= 0 || at >= p.length) return "";
        String s = new String(p, at, Math.min(len, p.length - at) & ~1, StandardCharsets.UTF_16LE);
        int z = s.indexOf(0);
        return z < 0 ? s : cut ? s.substring(0, z) : s.replace("\u0000", "");
    }

    // ---------- the document ----------
    private void read(int d) {
        docHf = kid(d, 0x0FD9, 3);
        for (int c : recs(ppt9(kid(kid(d, 0x07D0), 0x1388)))) if (type(c) == 0x0FAE) { // OutlineTextProps9: for a slide and text kind (OutlineTextPropsHeaderExAtom), its StyleTextProp9Atom
            int head = -1;
            for (int e : kids(c)) if (type(e) == 0x0FAF) head = end(e) - e >= 16 ? e : -1; else if (type(e) == 0x0FAC && head >= 0) { outline9.putIfAbsent(b.getInt(head + 8) + "/" + b.getInt(head + 12), entries9(e)); head = -1; }
        } else if (type(c) == 0x07F8) for (int e : kids(c)) if (type(e) == 0x07F9) { // BlipCollection9: BlipEntity9Atoms
            String n = null;
            try {
                long[] w = end(e) - e >= 18 ? blip(p, e + 10, 0) : null; // past the two picture kinds, a picture record
                if (w != null) { n = "ppt/media/bullet" + bulletPics.size() + ext(w); media.put(n, w); }
            } catch (RuntimeException ex) { n = null; }
            bulletPics.add(n);
        }
        int da = kid(d, 0x03E9);
        if (da >= 0 && end(da) - da >= 16) { long x = b.getInt(da + 8), y = b.getInt(da + 12); if (x > 0 && y > 0 && x < 1 << 20 && y < 1 << 20) { w = x; h = y; } }
        int env = kid(d, 0x03F2), k = 0;
        for (int f : kids(kid(env, 0x07D5))) if (type(f) == 0x0FB7) { String n = str16(f + 8, Math.min(64, end(f) - f - 8), true).trim(); fonts.putIfAbsent(inst(f), n); fonts.putIfAbsent(k++, n); }
        for (int r : kids(env)) {
            try {
                if (type(r) == 0x0FA3 && inst(r) == 4) envOther = levels(r);
                else if (type(r) == 0x0FA5) pf(r + 10, end(r), envPf);
                else if (type(r) == 0x0FA4) cf(r + 8, end(r), envCf);
            } catch (IndexOutOfBoundsException ignored) { }
        }
        int dgg = kid(kid(d, 0x040B), 0xF000);
        props(defaults, kid(dgg, 0xF00B)); props(defaults, kid(dgg, 0xF122));
        for (int f : kids(kid(dgg, 0xF001))) bstore.add(type(f) == 0xF007 ? f : -1);
        HashMap<Integer, Entry> notes = new HashMap<>();
        List<Entry> slideList = null, masterList = null;
        for (int r : kids(d)) {
            if (type(r) != 0x0FF0) continue;
            List<Entry> l = list(r);
            if (inst(r) == 0 && slideList == null) slideList = l;
            else if (inst(r) == 1 && masterList == null) masterList = l;
            else if (inst(r) == 2) for (Entry e : l) notes.putIfAbsent(e.id, e);
        }
        if (masterList != null) for (Entry e : masterList) {
            Integer o = persist.get(e.ref);
            if (o == null || !ok(o) || type(o) != 0x03F8 && type(o) != 0x03EE) continue;
            Master m = new Master(); m.at = o; m.id = e.id; m.title = type(o) == 0x03EE; m.texts = e.texts;
            int sa = kid(o, 0x03EF);
            if (sa >= 0 && end(sa) - sa >= 30) { m.ref = b.getInt(sa + 20); m.flags = u16(sa + 28); }
            m.scheme = scheme(o);
            for (int r : kids(o)) if (type(r) == 0x0FA3 && inst(r) < 9) m.styles[inst(r)] = levels(r);
            m.ext = ext9(ppt9(kid(o, 0x1388)));
            masters.add(m);
        }
        Master first = null;
        for (Master m : masters) if (!m.title) { first = m; break; }
        if (first == null) { first = new Master(); masters.add(0, first); }
        for (Master m : masters) if (m.title) { m.main = first; for (Master q : masters) if (!q.title && q.at >= 0 && q.id == m.ref) { m.main = q; break; } }
        if (slideList != null) for (Entry e : slideList) {
            Integer o = persist.get(e.ref);
            if (o == null || !ok(o) || type(o) != 0x03EE) continue;
            Sl s = new Sl(); s.at = o; s.texts = e.texts; s.m = first; s.flags = 7;
            HashSet<Integer> kinds = new HashSet<>();
            for (Txt t : e.texts) if (kinds.add(t.type)) t.pp9 = outline9.get(e.id + "/" + t.type);
            int sa = kid(o, 0x03EF);
            if (sa >= 0 && end(sa) - sa >= 30) {
                int mr = b.getInt(sa + 20), nr = b.getInt(sa + 24);
                s.flags = u16(sa + 28);
                for (Master m : masters) if (m.at >= 0 && m.id == mr) { s.m = m; break; }
                Entry n = nr != 0 ? notes.get(nr) : null;
                Integer no = n == null ? null : persist.get(n.ref);
                if (no != null && ok(no) && type(no) == 0x03F0) { s.notes = no; s.notesTexts = n.texts; }
            }
            s.scheme = (s.flags & 2) != 0 ? null : scheme(o);
            slides.add(s);
        }
        // the parts made now: the presentation, masters and layouts, themes
        StringBuilder pr = new StringBuilder(XML).append("<p:presentation ").append(NS).append("><p:sldMasterIdLst>"), rels = new StringBuilder();
        int mk = 0;
        for (Master m : masters) if (!m.title) {
            mk++; m.part = "ppt/slideMasters/slideMaster" + mk + ".xml"; m.layout = "ppt/slideLayouts/slideLayout" + mk + ".xml";
            pr.append("<p:sldMasterId id=\"").append(2147483647L + mk).append("\" r:id=\"rIdm").append(mk).append("\"/>");
            rel(rels, "rIdm" + mk, "slideMaster", "slideMasters/slideMaster" + mk + ".xml");
        }
        int lk = mk;
        for (Master m : masters) if (m.title) { lk++; m.layout = "ppt/slideLayouts/slideLayout" + lk + ".xml"; }
        pr.append("</p:sldMasterIdLst><p:sldIdLst>");
        for (int i = 1; i <= slides.size(); i++) {
            pr.append("<p:sldId id=\"").append(255 + i).append("\" r:id=\"rId").append(i).append("\"/>");
            rel(rels, "rId" + i, "slide", "slides/slide" + i + ".xml");
            later.put("ppt/slides/slide" + i + ".xml", new int[]{0, i - 1}); later.put("ppt/slides/_rels/slide" + i + ".xml.rels", new int[]{0, i - 1});
            later.put("ppt/notesSlides/notesSlide" + i + ".xml", new int[]{1, i - 1}); later.put("ppt/notesSlides/_rels/notesSlide" + i + ".xml.rels", new int[]{1, i - 1});
        }
        pr.append("</p:sldIdLst><p:sldSz cx=\"").append(Math.round(w * MU)).append("\" cy=\"").append(Math.round(h * MU)).append("\"/><p:notesSz cx=\"6858000\" cy=\"9144000\"/></p:presentation>");
        put(parts, "ppt/presentation.xml", pr); put(parts, "ppt/_rels/presentation.xml.rels", rels(rels));
        mk = 0;
        for (Master m : masters) master(m, m.title ? 0 : ++mk);
    }
    /** A slide list (SlideListWithText): each entry's SlidePersistAtom and the texts after it. */
    private List<Entry> list(int slwt) {
        ArrayList<Entry> out = new ArrayList<>(); Entry cur = null; Txt t = null;
        for (int r : kids(slwt)) {
            int ty = type(r);
            if (ty == 0x03F3 && end(r) - r >= 28) { cur = new Entry(); cur.ref = b.getInt(r + 8); cur.id = b.getInt(r + 20); out.add(cur); t = null; }
            else if (cur != null) t = text(r, cur.texts, t);
        }
        return out;
    }
    /** A record of a text: a header starts a new text in list, the rest belong to the text being read (returned). */
    private Txt text(int r, List<Txt> list, Txt t) {
        int ty = type(r), n = end(r) - r - 8;
        if (ty == 0x0F9F) { t = new Txt(); t.head = r; t.recs.add(r); if (n >= 4) t.type = b.getInt(r + 8); list.add(t); return t; }
        if (t == null) return null;
        t.recs.add(r);
        switch (ty) {
            case 0x0FA0: t.s = str16(r + 8, n, false); t.chars = r; break;
            case 0x0FA8: t.s = new String(p, r + 8, Math.max(0, n), StandardCharsets.ISO_8859_1).replace("\u0000", ""); t.chars = r; break;
            case 0x0FA1: t.style = r; break;
            case 0x0FA6: t.ruler = r; break;
            case 0x0FD8: if (n >= 4) t.fields.add(b.getInt(r + 8)); break; // a slide number
            default:
        }
        return t;
    }
    /** A slide's or master's own colour scheme (ColorSchemeAtom, the slide's own one first), or null. */
    private int[] scheme(int rec) {
        int c = kid(rec, 0x07F0, 1);
        if (c < 0) c = kid(rec, 0x07F0);
        if (c < 0 || end(c) - c < 40) return null;
        int[] s = new int[8];
        for (int i = 0; i < 8; i++) { int q = c + 8 + 4 * i; s[i] = (p[q] & 255) << 16 | (p[q + 1] & 255) << 8 | p[q + 2] & 255; }
        return s;
    }
    /** A master text style (TxMasterStyleAtom): its levels. */
    private Lv[] levels(int at) {
        int e = end(at), q = at + 8;
        if (q + 2 > e) return null;
        int n = Math.min(5, u16(q)); q += 2;
        Lv[] out = new Lv[n]; int k = 0;
        try {
            for (; k < n; k++) { if (inst(at) >= 5) q += 2; Lv l = new Lv(); q = pf(q, e, l.pf); q = cf(q, e, l.cf); out[k] = l; }
        } catch (IndexOutOfBoundsException ex) { return Arrays.copyOf(out, k); }
        return out;
    }
    private int pf(int q, int e, Pf f) {
        int m = i32(q, e); q += 4;
        if ((m & 0xF) != 0) { int fl = u16(q, e); q += 2; for (int k = 0; k < 4; k++) if ((m >> k & 1) != 0) f.put(k, fl >> k & 1); }
        if ((m & 0x80) != 0) { f.put(7, u16(q, e)); q += 2; }
        if ((m & 0x10) != 0) { f.put(4, u16(q, e)); q += 2; }
        if ((m & 0x40) != 0) { f.put(6, (short) u16(q, e)); q += 2; }
        if ((m & 0x20) != 0) { f.put(5, i32(q, e)); q += 4; }
        if ((m & 0x800) != 0) { f.put(11, u16(q, e)); q += 2; }
        if ((m & 0x1000) != 0) { f.put(12, (short) u16(q, e)); q += 2; }
        if ((m & 0x2000) != 0) { f.put(13, (short) u16(q, e)); q += 2; }
        if ((m & 0x4000) != 0) { f.put(14, (short) u16(q, e)); q += 2; }
        if ((m & 0x100) != 0) { f.put(8, (short) u16(q, e)); q += 2; }
        if ((m & 0x400) != 0) { f.put(10, (short) u16(q, e)); q += 2; }
        if ((m & 0x8000) != 0) q += 2;
        if ((m & 0x100000) != 0) q += 2 + 4 * u16(q, e);
        if ((m & 0x10000) != 0) q += 2;
        if ((m & 0xE0000) != 0) q += 2;
        if ((m & 0x200000) != 0) q += 2;
        if (q > e) throw new IndexOutOfBoundsException();
        return q;
    }
    private int cf(int q, int e, Cf f) {
        int m = i32(q, e); q += 4;
        if ((m & 0xFFFF) != 0) { int fl = u16(q, e); q += 2; for (int k = 0; k < 16; k++) if ((m >> k & 1) != 0) f.put(k, fl >> k & 1); }
        if ((m & 0x10000) != 0) { f.put(16, u16(q, e)); q += 2; }
        if ((m & 0x200000) != 0) q += 2;
        if ((m & 0x400000) != 0) q += 2;
        if ((m & 0x800000) != 0) { f.put(20, u16(q, e)); q += 2; } // the font of its symbols
        if ((m & 0x20000) != 0) { f.put(17, u16(q, e)); q += 2; }
        if ((m & 0x40000) != 0) { f.put(18, i32(q, e)); q += 4; }
        if ((m & 0x80000) != 0) { f.put(19, (short) u16(q, e)); q += 2; }
        if (q > e) throw new IndexOutOfBoundsException();
        return q;
    }
    /** Shape properties (OfficeArtFOPT, and the tertiary ones) into o. */
    private void props(Opt o, int at) {
        if (at < 0) return;
        int e = end(at), n = inst(at), q = at + 8, c = q + 6 * n;
        for (int i = 0; i < n && q + 6 <= e; i++, q += 6) {
            int id = u16(q), v = b.getInt(q + 2), pid = id & 0x3FFF;
            if ((id & 0x8000) == 0) {
                Integer was = o.v.get(pid);
                if (was != null && (pid & 0x3F) == 0x3F) { int use = v >>> 16, mask = use << 16 | use; v = was & ~mask | v & mask; } // booleans: only those it says it sets
                o.v.put(pid, v); continue;
            }
            int len = v;
            if (ARRAYS.contains(pid) && len >= 0 && c + 6 <= e) { int ne = u16(c), es = u16(c + 4) == 0xFFF0 ? 4 : u16(c + 4); if (len == ne * es) len += 6; }
            if (len < 0 || c + (long) len > e) len = Math.max(0, e - c);
            o.cx.put(pid, new int[]{c, len});
            c += len;
        }
    }
    /** A shape's properties over those of the master shape it follows (a placeholder), over the file's defaults. */
    private Opt opt(int sp) {
        Opt o = new Opt(); o.up = defaults;
        props(o, kid(sp, 0xF00B)); props(o, kid(sp, 0xF122));
        Integer ms = o.v.get(0x301);
        if (ms != null) {
            if (!indexed) { indexed = true; for (Master m : masters) if (m.at >= 0) index(kid(kid(kid(m.at, 0x040C), 0xF002), 0xF003), 0); }
            Integer m = spids.get(ms);
            if (m != null && m != sp) { Opt mo = new Opt(); mo.up = defaults; props(mo, kid(m, 0xF00B)); props(mo, kid(m, 0xF122)); o.up = mo; }
        }
        return o;
    }
    private void index(int spgr, int depth) {
        if (depth > 40) return;
        for (int k : kids(spgr)) {
            if (type(k) == 0xF003) index(k, depth + 1);
            else if (type(k) == 0xF004) { int f = kid(k, 0xF00A); if (f >= 0 && end(f) - f >= 16) spids.putIfAbsent(b.getInt(f + 8), k); }
        }
    }

    // ---------- parts ----------
    private static void put(Map<String, byte[]> m, String name, CharSequence s) { m.put(name, s.toString().getBytes(StandardCharsets.UTF_8)); }
    private void keep(String name, CharSequence s) {
        put(made, name, s);
        while (made.size() > 24) made.remove(made.keySet().iterator().next());
    }
    private static void rel(StringBuilder o, String id, String type, String target) { o.append("<Relationship Id=\"").append(id).append("\" Type=\"").append(REL).append(type).append("\" Target=\"").append(target).append("\"/>"); }
    private static String rels(CharSequence body) { return XML + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" + body + "</Relationships>"; }
    private static String name(String part) { return part.substring(part.lastIndexOf('/') + 1); }
    private static String rp(String part) { int s = part.lastIndexOf('/'); return part.substring(0, s + 1) + "_rels/" + part.substring(s + 1) + ".rels"; }

    /** A master's parts: a main master with its theme and plain layout, or a title master as a layout. */
    private void master(Master m, int k) {
        Ctx cx = new Ctx(); cx.master = true; cx.scheme = m.colors(); cx.m = m.main(); cx.texts = m.texts;
        StringBuilder o = new StringBuilder(4096).append(XML);
        if (m.title) {
            o.append("<p:sldLayout ").append(NS).append((m.flags & 1) == 0 ? " showMasterSp=\"0\"" : "").append("><p:cSld>");
            if ((m.flags & 4) == 0) o.append(bg(m.at, cx));
            o.append("<p:spTree>").append(TREE); shapes(o, m.at, cx);
            o.append("</p:spTree></p:cSld><p:clrMapOvr><a:masterClrMapping/></p:clrMapOvr></p:sldLayout>");
            cx.rel("slideMaster", "../slideMasters/" + name(m.main().part));
            put(parts, m.layout, o); put(parts, rp(m.layout), rels(cx.rels));
            return;
        }
        o.append("<p:sldMaster ").append(NS).append("><p:cSld>").append(bg(m.at, cx)).append("<p:spTree>").append(TREE);
        shapes(o, m.at, cx);
        o.append("</p:spTree></p:cSld><p:clrMap bg1=\"lt1\" tx1=\"dk1\" bg2=\"lt2\" tx2=\"dk2\" accent1=\"accent1\" accent2=\"accent2\" accent3=\"accent3\" accent4=\"accent4\" accent5=\"accent5\" accent6=\"accent6\" hlink=\"hlink\" folHlink=\"folHlink\"/>")
                .append("<p:sldLayoutIdLst><p:sldLayoutId id=\"").append(2147483647L + 1000 + k).append("\" r:id=\"").append(cx.rel("slideLayout", "../slideLayouts/" + name(m.layout))).append("\"/></p:sldLayoutIdLst></p:sldMaster>");
        cx.rel("theme", "../theme/theme" + k + ".xml");
        put(parts, m.part, o); put(parts, rp(m.part), rels(cx.rels));
        // its theme: the colour scheme, and the title and body fonts
        int[] s = cx.scheme;
        StringBuilder t = new StringBuilder(XML).append("<a:theme xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" name=\"PowerPoint 97-2003\"><a:themeElements><a:clrScheme name=\"PowerPoint 97-2003\">");
        String[] names = {"dk1", "lt1", "dk2", "lt2", "accent1", "accent2", "accent3", "accent4", "accent5", "accent6", "hlink", "folHlink"};
        int[] from = {1, 0, 2, 4, 5, 6, 7, 3, 5, 6, 6, 7};
        for (int i = 0; i < names.length; i++) { t.append("<a:").append(names[i]).append('>'); clr(t, s[from[i]], -1); t.append("</a:").append(names[i]).append('>'); }
        t.append("</a:clrScheme><a:fontScheme name=\"PowerPoint 97-2003\"><a:majorFont><a:latin typeface=\"");
        esc(t, font(cf(null, chain(m, 0, 0)).get(16, 0)));
        t.append("\"/></a:majorFont><a:minorFont><a:latin typeface=\"");
        esc(t, font(cf(null, chain(m, 1, 0)).get(16, 0)));
        t.append("\"/></a:minorFont></a:fontScheme><a:fmtScheme name=\"PowerPoint 97-2003\"><a:fillStyleLst/><a:lnStyleLst/><a:effectStyleLst/><a:bgFillStyleLst/></a:fmtScheme></a:themeElements></a:theme>");
        put(parts, "ppt/theme/theme" + k + ".xml", t);
        StringBuilder l = new StringBuilder(XML).append("<p:sldLayout ").append(NS).append("><p:cSld><p:spTree>").append(TREE).append("</p:spTree></p:cSld><p:clrMapOvr><a:masterClrMapping/></p:clrMapOvr></p:sldLayout>"), lr = new StringBuilder();
        rel(lr, "rId1", "slideMaster", "../slideMasters/" + name(m.part));
        put(parts, m.layout, l); put(parts, rp(m.layout), rels(lr));
    }

    /** Slide i's part and its relationships. */
    private void slide(int i) {
        Sl s = slides.get(i);
        Master m = s.m;
        Ctx cx = new Ctx(); cx.slide = i; cx.m = m.main(); cx.scheme = s.scheme != null ? s.scheme : m.colors(); cx.texts = s.texts;
        cx.rel("slideLayout", "../slideLayouts/" + name(m.layout));
        boolean own = s.scheme != null && !Arrays.equals(s.scheme, m.colors()); // colours of its own: the master's shapes and background are drawn here, in them
        int ssi = kid(s.at, 0x03F9), fl = ssi >= 0 && end(ssi) - ssi >= 24 ? u16(ssi + 18) : 0;
        StringBuilder o = new StringBuilder(8192).append(XML).append("<p:sld ").append(NS);
        if ((fl & 4) != 0) o.append(" show=\"0\"");
        if ((s.flags & 1) == 0 || own) o.append(" showMasterSp=\"0\"");
        o.append("><p:cSld>");
        if ((s.flags & 4) == 0) o.append(bg(s.at, cx));
        else if (own) { Master q = m.title && (m.flags & 4) == 0 ? m : m.main(); if (q.at >= 0) o.append(bg(q.at, cx)); }
        o.append("<p:spTree>").append(TREE);
        if (own && (s.flags & 1) != 0) {
            cx.master = true;
            Master mm = m.main();
            if ((!m.title || (m.flags & 1) != 0) && mm.at >= 0) { cx.texts = mm.texts; shapes(o, mm.at, cx); }
            if (m.title) { cx.texts = m.texts; shapes(o, m.at, cx); }
            cx.master = false; cx.texts = s.texts;
        }
        String[] hf = (s.flags & 1) != 0 ? footers(s) : null; // with the master's other shapes, as LibreOffice shows them
        if (hf != null) { // the date, slide number and footer, in the master's places for them
            Master q = m.title && m.at >= 0 ? m : m.main();
            if (q.at >= 0) { cx.hf = hf; cx.texts = q.texts; shapes(o, q.at, cx); cx.hf = null; cx.texts = s.texts; }
        }
        shapes(o, s.at, cx);
        o.append("</p:spTree></p:cSld><p:clrMapOvr><a:masterClrMapping/></p:clrMapOvr>").append(ssi >= 0 && end(ssi) - ssi >= 24 ? transition(ssi) : "").append("</p:sld>");
        if (s.notes >= 0) cx.rel("notesSlide", "../notesSlides/notesSlide" + (i + 1) + ".xml");
        keep("ppt/slides/slide" + (i + 1) + ".xml", o); keep("ppt/slides/_rels/slide" + (i + 1) + ".xml.rels", rels(cx.rels));
        bodies.put("ppt/slides/slide" + (i + 1) + ".xml", cx.bodies);
    }
    /** How a slide comes on in a show (SSSlideInfoAtom): the effect, its speed, after how long the show goes on. */
    private String transition(int a) {
        int time = b.getInt(a + 8), dir = p[a + 16] & 255, fx = p[a + 17] & 255, fl = u16(a + 18), speed = p[a + 20] & 255;
        if (fx == 0 && (fl & 0x400) == 0) return "";
        StringBuilder o = new StringBuilder("<p:transition spd=\"").append(speed == 0 ? "slow" : speed == 1 ? "med" : "fast").append('"');
        if ((fl & 0x400) != 0) o.append(" advTm=\"").append(Math.max(0, time)).append('"');
        o.append('>');
        String d = dir == 1 ? "u" : dir == 2 ? "r" : dir == 3 ? "d" : "l";
        switch (fx) {
            case 0: o.append("<p:cut/>"); break;
            case 4: o.append("<p:cover dir=\"").append(d).append("\"/>"); break;
            case 7: o.append("<p:pull dir=\"").append(d).append("\"/>"); break;
            case 10: o.append("<p:wipe dir=\"").append(d).append("\"/>"); break;
            case 20: o.append("<p:push dir=\"").append(d).append("\"/>"); break;
            default: o.append("<p:fade/>");
        }
        return o.append("</p:transition>").toString();
    }
    /** Slide i's notes: the text of its notes page's body. */
    private void notes(int i) {
        Sl s = slides.get(i);
        StringBuilder t = new StringBuilder();
        if (s.notes >= 0) {
            ArrayList<Txt> found = new ArrayList<>();
            collect(kid(kid(kid(s.notes, 0x040C), 0xF002), 0xF003), s.notesTexts, found, 0);
            if (found.isEmpty()) found.addAll(s.notesTexts);
            for (Txt x : found) if (x.type == 2 && !x.s.trim().isEmpty()) t.append(t.length() > 0 ? "\r" : "").append(x.s);
        }
        StringBuilder o = new StringBuilder(XML).append("<p:notes ").append(NS).append("><p:cSld><p:spTree>").append(TREE)
                .append("<p:sp><p:nvSpPr><p:cNvPr id=\"2\" name=\"Notes\"/><p:cNvSpPr/><p:nvPr><p:ph type=\"body\" idx=\"1\"/></p:nvPr></p:nvSpPr><p:spPr/><p:txBody><a:bodyPr/><a:lstStyle/>");
        for (String line : t.toString().split("[\\r\\n\\x0B]", -1)) { o.append("<a:p><a:r><a:rPr lang=\"en-US\"/><a:t>"); esc(o, line); o.append("</a:t></a:r></a:p>"); }
        o.append("</p:txBody></p:sp></p:spTree></p:cSld></p:notes>");
        keep("ppt/notesSlides/notesSlide" + (i + 1) + ".xml", o); keep("ppt/notesSlides/_rels/notesSlide" + (i + 1) + ".xml.rels", rels(""));
    }
    /** The texts of a shape tree's shapes (groups looked into). */
    private void collect(int spgr, List<Txt> texts, List<Txt> out, int depth) {
        if (depth > 40) return;
        for (int k : kids(spgr)) {
            if (type(k) == 0xF003) collect(k, texts, out, depth + 1);
            else if (type(k) == 0xF004) { Txt t = text(k, texts); if (t != null) out.add(t); }
        }
    }

    // ---------- shapes ----------
    /** A slide's or master's background (its background shape's fill), as p:bg. */
    private String bg(int rec, Ctx cx) {
        int sp = kid(kid(kid(rec, 0x040C), 0xF002), 0xF004);
        Opt op = new Opt(); op.up = new Opt(); op.up.v.put(0x181, 0x08000000); // unless it says: the scheme's background colour
        if (sp >= 0) { props(op, kid(sp, 0xF00B)); props(op, kid(sp, 0xF122)); }
        StringBuilder f = new StringBuilder();
        fill(f, op, cx);
        if (f.indexOf("<a:noFill/>") == 0) { f.setLength(0); solid(f, cx.scheme[0], -1); }
        return "<p:bg><p:bgPr>" + f + "<a:effectLst/></p:bgPr></p:bg>";
    }
    /** The shapes of a slide's or master's drawing. */
    private void shapes(StringBuilder o, int rec, Ctx cx) {
        int t = kid(kid(kid(rec, 0x040C), 0xF002), 0xF003);
        if (t >= 0) tree(o, t, new double[]{0, 0, MU, MU}, cx, 0);
    }
    /** The shapes of a group (spgr), placed by tf {x, y offsets in EMU, x, y scales from the group's units}. */
    private void tree(StringBuilder o, int spgr, double[] tf, Ctx cx, int depth) {
        if (depth > 40) return;
        for (int k : kids(spgr)) {
            int len = o.length(), id = cx.id;
            try {
                if (type(k) == 0xF003) group(o, k, tf, cx, depth + 1);
                else if (type(k) == 0xF004) shape(o, k, tf, cx, depth > 0);
            } catch (RuntimeException e) { o.setLength(len); cx.id = id; } // a damaged shape: left out
        }
    }
    private void group(StringBuilder o, int spgr, double[] tf, Ctx cx, int depth) {
        List<Integer> ks = kids(spgr);
        if (ks.isEmpty() || type(ks.get(0)) != 0xF004) { tree(o, spgr, tf, cx, depth); return; }
        int gs = ks.get(0), fspgr = kid(gs, 0xF009), fsp = kid(gs, 0xF00A);
        Opt op = opt(gs);
        if (op.bit(0x3BF, 1, false)) return; // hidden
        double[] r = anchor(gs, tf, depth > 1);
        if (r == null || fspgr < 0 || end(fspgr) - fspgr < 24) { tree(o, spgr, tf, cx, depth); return; }
        double rot = rot(op);
        r = turned(r, rot);
        int flags = fsp >= 0 && end(fsp) - fsp >= 16 ? b.getInt(fsp + 12) : 0;
        double cl = b.getInt(fspgr + 8), ct = b.getInt(fspgr + 12), cr = b.getInt(fspgr + 16), cb = b.getInt(fspgr + 20);
        double sx = cr != cl ? (r[2] - r[0]) / (cr - cl) : tf[2], sy = cb != ct ? (r[3] - r[1]) / (cb - ct) : tf[3];
        o.append("<p:grpSp><p:nvGrpSpPr><p:cNvPr id=\"").append(cx.id++).append("\" name=\"Group\"/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr><p:grpSpPr>");
        xfrm(o, r, rot, (flags & 0x40) != 0, (flags & 0x80) != 0, true);
        o.append("</p:grpSpPr>");
        tree(o, spgr, new double[]{r[0] - cl * sx, r[1] - ct * sy, sx, sy}, cx, depth);
        o.append("</p:grpSp>");
    }
    /** Where a shape is, in EMU {left, top, right, bottom}: its anchor in its group's units (child) or the slide's. */
    private double[] anchor(int sp, double[] tf, boolean child) {
        int a = kid(sp, child ? 0xF00F : 0xF010);
        if (a < 0) a = kid(sp, child ? 0xF010 : 0xF00F);
        if (a < 0) return null;
        int n = end(a) - a - 8; double l, t, r, bt;
        if (type(a) == 0xF00F) { if (n < 16) return null; l = b.getInt(a + 8); t = b.getInt(a + 12); r = b.getInt(a + 16); bt = b.getInt(a + 20); }
        else if (n >= 16) { t = b.getInt(a + 8); l = b.getInt(a + 12); r = b.getInt(a + 16); bt = b.getInt(a + 20); }
        else if (n >= 8) { t = (short) u16(a + 8); l = (short) u16(a + 10); r = (short) u16(a + 12); bt = (short) u16(a + 14); }
        else return null;
        double x0 = tf[0] + l * tf[2], y0 = tf[1] + t * tf[3], x1 = tf[0] + r * tf[2], y1 = tf[1] + bt * tf[3];
        return new double[]{Math.min(x0, x1), Math.min(y0, y1), Math.max(x0, x1), Math.max(y0, y1)};
    }
    private static double rot(Opt op) { double r = op.get(4, 0) / 65536.0 % 360; return r < 0 ? r + 360 : r; }
    /** A shape turned by about a quarter keeps its box turned: its unturned box, about the same centre. */
    private static double[] turned(double[] r, double rot) {
        if (!(rot > 45 && rot <= 135 || rot > 225 && rot <= 315)) return r;
        double cx = (r[0] + r[2]) / 2, cy = (r[1] + r[3]) / 2, hw = (r[3] - r[1]) / 2, hh = (r[2] - r[0]) / 2;
        return new double[]{cx - hw, cy - hh, cx + hw, cy + hh};
    }
    private void shape(StringBuilder o, int sp, double[] tf, Ctx cx, boolean child) {
        int fsp = kid(sp, 0xF00A);
        if (fsp < 0 || end(fsp) - fsp < 16) return;
        int flags = b.getInt(fsp + 12), kind = inst(fsp);
        if ((flags & 0x40D) != 0) return; // a group's own shape, the drawing's, a deleted one, the background
        Opt op = opt(sp);
        if (op.bit(0x3BF, 1, false)) return; // hidden
        double[] r = anchor(sp, tf, child);
        if (r == null) return;
        String ph = placeholder(sp), put = null;
        if (cx.hf != null) { // only the master's date, slide number and footer, for a slide that shows them
            put = "dt".equals(ph) ? cx.hf[0] : "sldNum".equals(ph) ? cx.hf[1] : "ftr".equals(ph) ? cx.hf[2] : null;
            if (put == null) return;
            ph = null;
        } else if (ph != null && cx.master) return; // a master's placeholders are prompts
        double rot = rot(op);
        r = turned(r, rot);
        boolean fh = (flags & 0x40) != 0, fv = (flags & 0x80) != 0;
        int pib = op.get(0x104, 0);
        if (pib > 0) { picture(o, op, pib, r, rot, fh, fv, cx, (flags & 0x10) != 0); return; }
        Txt t = text(sp, cx.texts);
        if (put != null) t = swap(t, put);
        String word = kind >= 24 && kind <= 31 || kind >= 136 && kind <= 175 ? gtext(op) : null; // WordArt: its text, in its fill colour
        o.append("<p:sp><p:nvSpPr><p:cNvPr id=\"").append(cx.id++).append("\" name=\"Shape\"/><p:cNvSpPr/><p:nvPr>");
        if (ph != null) o.append(ph.equals("obj") ? "<p:ph/>" : "<p:ph type=\"" + ph + "\"/>");
        o.append("</p:nvPr></p:nvSpPr><p:spPr>");
        xfrm(o, r, rot, fh, fv, false);
        geometry(o, kind, op);
        if (word != null) o.append("<a:noFill/><a:ln><a:noFill/></a:ln>");
        else { fill(o, op, cx); line(o, op, cx, op.bit(0x1FF, 3, true)); shadow(o, op, cx); }
        o.append("</p:spPr>");
        if (word != null) wordArt(o, op, word, cx);
        else if (t != null) { cx.num = pp9(sp); if (cx.num == null) cx.num = t.pp9; body(o, t, op, cx); cx.num = null; }
        o.append("</p:sp>");
    }
    /** A shape's picture bullets and numbered lists (the StyleTextProp9Atom of the "___PPT9" tag in its client data), by the number its text runs name (pf9), or null for none. */
    private int[][] pp9(int sp) {
        for (int tags : kids(kid(sp, 0xF011))) if (type(tags) == 0x1388) for (int q : recs(ppt9(tags))) if (type(q) == 0x0FAC) return entries9(q);
        return null;
    }
    /** A StyleTextProp9Atom's entries (pf9), by the number text runs name them with. */
    private int[][] entries9(int a) {
        ArrayList<int[]> l = new ArrayList<>();
        int q = a + 8, e = end(a);
        try {
            while (q + 12 <= e) {
                int[] x = pf9(q, e); q = x[5];
                int c = i32(q, e); q += 4; // TextCFException9
                if ((c & ~0x100000) != 0) break;
                if (c != 0) q += 4;
                int si = i32(q, e); q += 4; // TextSIException
                if ((si & ~0x267) != 0) break;
                for (int k : new int[]{1, 2, 4, 0x40}) if ((si & k) != 0) q += 2;
                if ((si & 0x20) != 0) q += 4;
                if ((si & 0x200) != 0) q += 4 + 4 * Math.max(0, i32(q, e));
                if (q > e) break;
                l.add(x);
            }
        } catch (IndexOutOfBoundsException ex) { }
        return l.toArray(new int[0][]);
    }
    /** A master's picture bullets and numbering (its TextMasterStyle9Atoms): by text kind, the levels' pf9, as LibreOffice reads them. */
    private int[][][] ext9(int data) {
        int[][][] out = new int[9][][];
        for (int r : recs(data)) if (type(r) == 0x0FAD && inst(r) < 9) {
            int q = r + 8, e = end(r);
            int[][] lv = new int[5][];
            try {
                int n = Math.min(5, u16(q, e)); q += 2;
                for (int i = 0; i < n; i++) {
                    int[] x = pf9(q, e); q = x[5];
                    if ((x[0] & ~0x3800000) != 0) break; // not one this reads
                    int c = i32(q, e); q += 4; // TextCFException9
                    if ((c & ~0x100000) != 0) break;
                    if (c != 0) q += 4;
                    if (q > e) break;
                    lv[i] = x;
                }
            } catch (IndexOutOfBoundsException ex) { }
            out[inst(r)] = lv;
        }
        return out;
    }
    /** A TextPFException9 at q, as Apache POI and LibreOffice read it: {mask, picture bullet (-1: none), numbered, scheme, first number, where it ends}. */
    private int[] pf9(int q, int e) {
        int m = i32(q, e), pic = -1, auto = 0, scheme = 3, start = 1; q += 4;
        if ((m & 0x800000) != 0) { pic = (short) u16(q, e); q += 2; }
        if ((m & 0x2000000) != 0) { auto = u16(q, e); q += 2; }
        if ((m & 0x1000000) != 0) { scheme = u16(q, e); start = (short) u16(q + 2, e); q += 4; }
        return new int[]{m, pic, auto, scheme, start, q};
    }
    /** The data of a ProgTags container's "___PPT9" tag (what PowerPoint 2000 added), or -1. */
    private int ppt9(int tags) {
        for (int tag : kids(tags)) {
            int name = kid(tag, 0x0FBA), data = kid(tag, 0x138B);
            if (type(tag) == 0x138A && name >= 0 && data >= 0 && "___PPT9".equals(str16(name + 8, end(name) - name - 8, true))) return data;
        }
        return -1;
    }
    /** The records in a tag's data, which holds records but is no container. */
    private List<Integer> recs(int data) {
        ArrayList<Integer> out = new ArrayList<>();
        if (data >= 0) for (int q = data + 8, e = end(data); q + 8 <= e; q = end(q)) out.add(q);
        return out;
    }
    /** What a slide shows in its master's date, slide number and footer places (its own HeadersFooters, else the document's): {date, "" for the number, footer}, null where it shows none. */
    private String[] footers(Sl s) {
        int hf = kid(s.at, 0x0FD9);
        if (hf < 0) hf = docHf;
        int a = kid(hf, 0x0FDA);
        if (a < 0 || end(a) - a < 12) return null;
        int fmt = (short) u16(a + 8), fl = u16(a + 10);
        String date = (fl & 1) == 0 ? null : (fl & 4) != 0 ? cstr(hf, 0) : (fl & 2) != 0 ? today(fmt) : null, foot = (fl & 0x20) != 0 ? cstr(hf, 2) : null, num = (fl & 8) != 0 ? "" : null;
        if (date != null && date.trim().isEmpty()) date = null;
        if (foot != null && foot.trim().isEmpty()) foot = null;
        return date == null && num == null && foot == null ? null : new String[]{date, num, foot};
    }
    private String cstr(int c, int inst) { int r = kid(c, 0x0FBA, inst); return r < 0 ? null : str16(r + 8, end(r) - r - 8, true); }
    /** Today, for a date that is always the day's: as the format number asks, roughly (date, date and time, time), in the phone's language. */
    private static String today(int fmt) {
        java.text.DateFormat f = fmt >= 10 ? java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT)
            : fmt >= 8 ? java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT)
            : java.text.DateFormat.getDateInstance(fmt <= 0 ? java.text.DateFormat.SHORT : java.text.DateFormat.LONG);
        return f.format(new java.util.Date());
    }
    /** A master placeholder's text replaced by s (for the slide number, "": its own number field, or one), keeping its looks. */
    private static Txt swap(Txt t, String s) {
        Txt u = new Txt();
        if (t != null) { u.type = t.type; u.style = t.style; u.ruler = t.ruler; u.len = t.s.length(); }
        if (!s.isEmpty()) u.s = s;
        else if (t != null && !t.fields.isEmpty()) { u.s = t.s; u.fields.addAll(t.fields); }
        else { u.s = "*"; u.fields.add(0); }
        return u;
    }
    /** A placeholder's type (OEPlaceholderAtom in its client data), or null. */
    private String placeholder(int sp) {
        int a = kid(kid(sp, 0xF011), 0x0BC3);
        if (a < 0 || end(a) - a < 14) return null;
        switch (p[a + 12] & 255) {
            case 0: return null;
            case 1: case 13: case 17: return "title";
            case 3: case 15: return "ctrTitle";
            case 2: case 6: case 12: case 14: case 18: return "body";
            case 4: case 16: return "subTitle";
            case 5: case 11: return "sldImg";
            case 7: return "dt";
            case 8: return "sldNum";
            case 9: return "ftr";
            case 10: return "hdr";
            default: return "obj";
        }
    }
    /** A shape's text: in its text box, or in the slide list (texts) where the box points. */
    private Txt text(int sp, List<Txt> texts) {
        int tb = kid(sp, 0xF00D);
        if (tb < 0) return null;
        int ref = kid(tb, 0x0F9E);
        if (ref >= 0) { int i = end(ref) - ref >= 12 ? b.getInt(ref + 8) : -1; return texts != null && i >= 0 && i < texts.size() ? texts.get(i) : null; }
        ArrayList<Txt> l = new ArrayList<>(); Txt t = null;
        for (int r : kids(tb)) t = text(r, l, t);
        return l.isEmpty() ? null : l.get(0);
    }
    private static void xfrm(StringBuilder o, double[] r, double rot, boolean fh, boolean fv, boolean group) {
        long x = Math.round(r[0]), y = Math.round(r[1]), cx = Math.max(0, Math.round(r[2] - r[0])), cy = Math.max(0, Math.round(r[3] - r[1])), rr = Math.round(rot * 60000) % 21600000;
        o.append("<a:xfrm");
        if (rr != 0) o.append(" rot=\"").append(rr).append('"');
        if (fh) o.append(" flipH=\"1\"");
        if (fv) o.append(" flipV=\"1\"");
        o.append("><a:off x=\"").append(x).append("\" y=\"").append(y).append("\"/><a:ext cx=\"").append(cx).append("\" cy=\"").append(cy).append("\"/>");
        if (group) o.append("<a:chOff x=\"").append(x).append("\" y=\"").append(y).append("\"/><a:chExt cx=\"").append(cx).append("\" cy=\"").append(cy).append("\"/>");
        o.append("</a:xfrm>");
    }
    private void picture(StringBuilder o, Opt op, int pib, double[] r, double rot, boolean fh, boolean fv, Ctx cx, boolean ole) {
        String m = media(pib);
        if (m == null) { if (ole) object(o, r, cx); return; }
        o.append("<p:pic><p:nvPicPr><p:cNvPr id=\"").append(cx.id++).append("\" name=\"Picture\"/><p:cNvPicPr/><p:nvPr/></p:nvPicPr><p:blipFill><a:blip r:embed=\"").append(cx.rel("image", "../media/" + name(m))).append("\">");
        if (op.bit(0x13F, 2, false)) o.append("<a:grayscl/>");
        int ct = op.get(0x108, 0x10000), br = op.get(0x109, 0);
        if (ct != 0x10000 || br != 0) {
            double k = Math.max(0, ct / 65536.0), c = k >= 1 ? 1 - 1 / k : k - 1;
            o.append("<a:lum bright=\"").append(Math.round(Math.max(-1, Math.min(1, br / 32768.0)) * 100000)).append("\" contrast=\"").append(Math.round(c * 100000)).append("\"/>");
        }
        o.append("</a:blip>");
        int t = op.get(0x100, 0), bt = op.get(0x101, 0), l = op.get(0x102, 0), rt = op.get(0x103, 0);
        if ((t | bt | l | rt) != 0) o.append("<a:srcRect l=\"").append(pct(l)).append("\" t=\"").append(pct(t)).append("\" r=\"").append(pct(rt)).append("\" b=\"").append(pct(bt)).append("\"/>");
        o.append("<a:stretch><a:fillRect/></a:stretch></p:blipFill><p:spPr>");
        xfrm(o, r, rot, fh, fv, false);
        o.append("<a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom>");
        Integer ln = op.v.get(0x1FF); // a border only where the picture's own properties ask for one
        if (ln != null && (ln >>> 19 & 1) != 0 && (ln >>> 3 & 1) != 0) line(o, op, cx, true);
        o.append("</p:spPr></p:pic>");
    }
    private static long pct(int v) { return Math.round(v * 100000.0 / 65536); }
    /** An embedded object whose picture can't be drawn here: a box that says so. */
    private static void object(StringBuilder o, double[] r, Ctx cx) {
        cx.bodies.add(null);
        o.append("<p:sp><p:nvSpPr><p:cNvPr id=\"").append(cx.id++).append("\" name=\"Object\"/><p:cNvSpPr/><p:nvPr/></p:nvSpPr><p:spPr>");
        xfrm(o, r, 0, false, false, false);
        o.append("<a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom><a:noFill/><a:ln w=\"9525\"><a:solidFill><a:srgbClr val=\"BBBBBB\"/></a:solidFill></a:ln></p:spPr>")
                .append("<p:txBody><a:bodyPr anchor=\"ctr\"/><a:lstStyle/><a:p><a:pPr algn=\"ctr\"><a:buNone/></a:pPr><a:r><a:rPr lang=\"en-US\" sz=\"1200\"><a:solidFill><a:srgbClr val=\"888888\"/></a:solidFill></a:rPr><a:t>Object (not shown here)</a:t></a:r></a:p></p:txBody></p:sp>");
    }
    /** A shape's outline: its preset (with the adjust values that mean the same in DrawingML), or a freeform's own path. */
    private void geometry(StringBuilder o, int kind, Opt op) {
        if (kind == 0 && op.complex(0x145) != null && custom(o, op)) return;
        o.append("<a:prstGeom prst=\"").append(kind >= 0 && kind < PRESET.length ? PRESET[kind] : "rect").append("\"><a:avLst>");
        Integer a = op.v.get(0x147), a2 = op.v.get(0x148);
        switch (kind) {
            case 2: case 10: case 16: case 21: case 22: case 23: case 84: // a share of the shorter side, out of 21600
                if (a != null) gd(o, "adj", a * 100000L / 21600);
                break;
            case 17: case 61: case 62: case 63: case 106: // a callout's tip, from the middle
                gd(o, "adj1", ((a != null ? a : 1350) - 10800) * 100000L / 21600); gd(o, "adj2", ((a2 != null ? a2 : 25920) - 10800) * 100000L / 21600);
                break;
            default:
        }
        o.append("</a:avLst></a:prstGeom>");
    }
    private static void gd(StringBuilder o, String n, long v) { o.append("<a:gd name=\"").append(n).append("\" fmla=\"val ").append(v).append("\"/>"); }
    /** An array property's elements: pairs of x, y (points) or one value each. */
    private int[] array(int[] at, boolean points) {
        if (at == null || at[1] < 6) return null;
        int q = at[0], n = u16(q), es = u16(q + 4) == 0xFFF0 ? 4 : u16(q + 4), e = Math.min(p.length, at[0] + at[1]);
        if (es <= 0 || n <= 0) return null;
        int[] out = new int[points ? 2 * n : n]; int k = 0;
        for (int i = 0, d = q + 6; i < n && d + es <= e; i++, d += es) {
            if (!points) out[k++] = u16(d);
            else if (es >= 8) { out[k++] = b.getInt(d); out[k++] = b.getInt(d + 4); }
            else { out[k++] = (short) u16(d); out[k++] = (short) u16(d + 2); }
        }
        return Arrays.copyOf(out, k);
    }
    /** A freeform's outline (pVertices and pSegmentInfo in its geometry's units) as custGeom; false if it has none. */
    private boolean custom(StringBuilder o, Opt op) {
        int[] pt = array(op.complex(0x145), true), sg = array(op.complex(0x146), false);
        if (pt == null || pt.length < 4) return false;
        int gl = op.get(0x140, 0), gt = op.get(0x141, 0);
        long pw = Math.max(1, (long) op.get(0x142, 21600) - gl), ph = Math.max(1, (long) op.get(0x143, 21600) - gt);
        StringBuilder all = new StringBuilder(), cur = new StringBuilder();
        boolean noFill = false, noLine = false, open = false, xFirst = true;
        int vi = 0, np = pt.length / 2;
        double[] at = {0, 0};
        if (sg == null) { // no segments: a line through every point
            sg = new int[np + 1]; sg[0] = 0x4000; for (int i = 1; i < np; i++) sg[i] = 1; sg[np] = 0x8000;
        }
        for (int s : sg) {
            int ty = s >>> 13, cnt = s & 0x1FFF;
            switch (ty) {
                case 0: for (int k = 0; k < Math.max(1, cnt) && vi < np; k++, vi++) { pt(cur, open ? "lnTo" : "moveTo", pt, vi, gl, gt); open = true; at[0] = pt[2 * vi]; at[1] = pt[2 * vi + 1]; } break;
                case 1: for (int k = 0; k < Math.max(1, cnt) && vi + 2 < np; k++, vi += 3) { cur.append("<a:cubicBezTo>"); for (int j = 0; j < 3; j++) xy(cur, pt, vi + j, gl, gt); cur.append("</a:cubicBezTo>"); open = true; at[0] = pt[2 * vi + 4]; at[1] = pt[2 * vi + 5]; } break;
                case 2: if (vi < np) { pt(cur, "moveTo", pt, vi, gl, gt); at[0] = pt[2 * vi]; at[1] = pt[2 * vi + 1]; vi++; open = true; xFirst = true; } break;
                case 3: cur.append("<a:close/>"); break;
                case 4: flush(all, cur, pw, ph, noFill, noLine); noFill = noLine = open = false; break;
                case 5: {
                    int code = s >> 8 & 0x1F, m = s & 0xFF;
                    if (code == 0xA) noFill = true;
                    else if (code == 0xB) noLine = true;
                    else if (code == 7 || code == 8) { // quarters of ellipses, starting across (7) or down (8), turn about
                        if (code == 8) xFirst = false;
                        for (int k = 0; k < Math.max(1, m) && vi < np; k++, vi++) {
                            double x = pt[2 * vi], y = pt[2 * vi + 1], c = .5523;
                            double c1x = xFirst ? at[0] + (x - at[0]) * c : at[0], c1y = xFirst ? at[1] : at[1] + (y - at[1]) * c;
                            double c2x = xFirst ? x : x - (x - at[0]) * c, c2y = xFirst ? y - (y - at[1]) * c : y;
                            cur.append("<a:cubicBezTo>"); xy(cur, c1x - gl, c1y - gt); xy(cur, c2x - gl, c2y - gt); xy(cur, x - gl, y - gt); cur.append("</a:cubicBezTo>");
                            at[0] = x; at[1] = y; xFirst = !xFirst;
                        }
                    } else if (code == 9) { for (int k = 0; k < Math.max(1, m / 2) && vi + 1 < np; k++, vi += 2) { cur.append("<a:quadBezTo>"); xy(cur, pt, vi, gl, gt); xy(cur, pt, vi + 1, gl, gt); cur.append("</a:quadBezTo>"); at[0] = pt[2 * vi + 2]; at[1] = pt[2 * vi + 3]; } }
                    else vi += m; // arcs and the like: their points passed over
                    break;
                }
                case 6: vi += cnt; break;
                default:
            }
        }
        flush(all, cur, pw, ph, noFill, noLine);
        if (all.length() == 0) return false;
        o.append("<a:custGeom><a:avLst/><a:gdLst/><a:ahLst/><a:cxnLst/><a:rect l=\"l\" t=\"t\" r=\"r\" b=\"b\"/><a:pathLst>").append(all).append("</a:pathLst></a:custGeom>");
        return true;
    }
    private static void flush(StringBuilder all, StringBuilder cur, long pw, long ph, boolean noFill, boolean noLine) {
        if (cur.length() == 0) return;
        all.append("<a:path w=\"").append(pw).append("\" h=\"").append(ph).append('"').append(noFill ? " fill=\"none\"" : "").append(noLine ? " stroke=\"0\"" : "").append('>').append(cur).append("</a:path>");
        cur.setLength(0);
    }
    private static void pt(StringBuilder o, String cmd, int[] pt, int i, int gl, int gt) { o.append("<a:").append(cmd).append('>'); xy(o, pt, i, gl, gt); o.append("</a:").append(cmd).append('>'); }
    private static void xy(StringBuilder o, int[] pt, int i, int gl, int gt) { xy(o, (double) pt[2 * i] - gl, (double) pt[2 * i + 1] - gt); }
    private static void xy(StringBuilder o, double x, double y) { o.append("<a:pt x=\"").append(Math.round(x)).append("\" y=\"").append(Math.round(y)).append("\"/>"); }

    // ---------- fills, lines, shadows, colours ----------
    private void fill(StringBuilder o, Opt op, Ctx cx) {
        if (!op.bit(0x1BF, 4, true)) { o.append("<a:noFill/>"); return; }
        int ft = op.get(0x180, 0);
        int c1 = color(op.get(0x181, 0xFFFFFF), op, cx, 0), a1 = op.get(0x182, 0x10000), c2 = color(op.get(0x183, 0xFFFFFF), op, cx, 0), a2 = op.get(0x184, 0x10000);
        switch (ft) {
            case 1: solid(o, mix(c1, c2), a1); return; // a pattern: its two colours mixed, as it looks from afar
            case 2: case 3: {
                String m = media(op.get(0x186, 0));
                if (m != null) { o.append("<a:blipFill><a:blip r:embed=\"").append(cx.rel("image", "../media/" + name(m))).append(ft == 2 ? "\"/><a:tile tx=\"0\" ty=\"0\" sx=\"100000\" sy=\"100000\" flip=\"none\" algn=\"tl\"/></a:blipFill>" : "\"/><a:stretch><a:fillRect/></a:stretch></a:blipFill>"); return; } // a texture is tiled
                solid(o, c1, a1); return;
            }
            case 4: case 5: case 6: case 7: case 8: gradient(o, op, ft, c1, a1, c2, a2); return;
            case 9: o.append("<a:noFill/>"); return;
            default: solid(o, c1, a1);
        }
    }
    /** A shaded fill, its two colours placed as LibreOffice places them (by the fill's angle and focus). */
    private static void gradient(StringBuilder o, Opt op, int ft, int c1, int a1, int c2, int a2) {
        int fix = op.get(0x18B, 0), focus = op.get(0x18C, 0);
        boolean swap = fix >= 0;
        if (focus == 0) swap = !swap; else if (focus < 0) { focus = -focus; swap = !swap; }
        boolean axial = focus > 40 && focus < 60, around = ft == 5 || ft == 6;
        if (axial) swap = !swap;
        if (around) swap = !swap;
        int ca = swap ? c2 : c1, cb = swap ? c1 : c2, aa = swap ? a2 : a1, ab = swap ? a1 : a2;
        o.append("<a:gradFill rotWithShape=\"1\"><a:gsLst>");
        if (around) { gs(o, 0, cb, ab); gs(o, 100000, ca, aa); }
        else if (axial) { gs(o, 0, ca, aa); gs(o, 50000, cb, ab); gs(o, 100000, ca, aa); }
        else { gs(o, 0, ca, aa); gs(o, 100000, cb, ab); }
        o.append("</a:gsLst>");
        if (around) o.append("<a:path path=\"rect\"><a:fillToRect l=\"50000\" t=\"50000\" r=\"50000\" b=\"50000\"/></a:path>");
        else { double d = ((fix / 65536.0 + 90) % 360 + 360) % 360; o.append("<a:lin ang=\"").append(Math.round(d * 60000) % 21600000).append("\" scaled=\"0\"/>"); }
        o.append("</a:gradFill>");
    }
    private static void gs(StringBuilder o, int pos, int c, int a) { o.append("<a:gs pos=\"").append(pos).append("\">"); clr(o, c, a); o.append("</a:gs>"); }
    private static int mix(int a, int c) { return ((a >> 16 & 255) + (c >> 16 & 255)) / 2 << 16 | ((a >> 8 & 255) + (c >> 8 & 255)) / 2 << 8 | ((a & 255) + (c & 255)) / 2; }
    static void solid(StringBuilder o, int rgb, int alpha) { o.append("<a:solidFill>"); clr(o, rgb, alpha); o.append("</a:solidFill>"); }
    /** A colour (alpha: 0-65536 opacity; -1 or 65536 and over: opaque). */
    static void clr(StringBuilder o, int rgb, int alpha) {
        o.append("<a:srgbClr val=\"").append(String.format(Locale.ROOT, "%06X", rgb & 0xFFFFFF)).append('"');
        if (alpha >= 0 && alpha < 0x10000) o.append("><a:alpha val=\"").append(Math.round(alpha * 100000.0 / 65536)).append("\"/></a:srgbClr>"); else o.append("/>");
    }
    private void line(StringBuilder o, Opt op, Ctx cx, boolean on) {
        if (!on) { o.append("<a:ln><a:noFill/></a:ln>"); return; }
        int wd = Math.max(0, op.get(0x1CB, 9525)), cap = op.get(0x1D7, 2), join = op.get(0x1D6, 2), dash = op.get(0x1CE, 0);
        o.append("<a:ln w=\"").append(wd).append('"').append(cap == 0 ? " cap=\"rnd\"" : cap == 1 ? " cap=\"sq\"" : "").append('>');
        solid(o, color(op.get(0x1C0, 0), op, cx, 0), op.get(0x1C1, 0x10000));
        if (dash > 0 && dash < DASH.length) o.append("<a:prstDash val=\"").append(DASH[dash]).append("\"/>");
        o.append(join == 0 ? "<a:bevel/>" : join == 1 ? "<a:miter lim=\"800000\"/>" : "<a:round/>");
        arrow(o, "headEnd", op.get(0x1D0, 0), op.get(0x1D2, 1), op.get(0x1D3, 1));
        arrow(o, "tailEnd", op.get(0x1D1, 0), op.get(0x1D4, 1), op.get(0x1D5, 1));
        o.append("</a:ln>");
    }
    private static void arrow(StringBuilder o, String tag, int type, int wd, int len) {
        if (type <= 0 || type >= HEAD.length) return;
        o.append("<a:").append(tag).append(" type=\"").append(HEAD[type]).append("\" w=\"").append(SIZE[Math.max(0, Math.min(2, wd))]).append("\" len=\"").append(SIZE[Math.max(0, Math.min(2, len))]).append("\"/>");
    }
    private void shadow(StringBuilder o, Opt op, Ctx cx) {
        if (!op.bit(0x23F, 1, false)) return;
        double dx = op.get(0x205, 25400), dy = op.get(0x206, 25400), dir = Math.toDegrees(Math.atan2(dy, dx));
        if (dir < 0) dir += 360;
        o.append("<a:effectLst><a:outerShdw dist=\"").append(Math.round(Math.hypot(dx, dy))).append("\" dir=\"").append(Math.round(dir * 60000) % 21600000).append("\" rotWithShape=\"0\">");
        clr(o, color(op.get(0x201, 0x808080), op, cx, 0), op.get(0x204, 0x10000));
        o.append("</a:outerShdw></a:effectLst>");
    }
    /** An OfficeArt colour (OfficeArtCOLORREF) as RGB: its own, one of the colour scheme's, or a system colour (the shape's own colours among them) changed as it says. */
    private int color(int v, Opt op, Ctx cx, int depth) {
        int fl = v >>> 24;
        if ((fl & 0x08) != 0) { int i = v & 0xFFFF; return i < 8 ? cx.scheme[i] : 0; }
        if ((fl & 0x10) == 0) return (v & 0xFF) << 16 | v & 0xFF00 | v >>> 16 & 0xFF;
        int c, i = v & 0xFF;
        if (depth > 2) c = 0;
        else switch (i) {
            case 0xF0: c = color(op.get(0x181, 0xFFFFFF), op, cx, depth + 1); break;
            case 0xF1: c = op.bit(0x1FF, 3, true) ? color(op.get(0x1C0, 0), op, cx, depth + 1) : color(op.get(0x181, 0xFFFFFF), op, cx, depth + 1); break;
            case 0xF2: c = color(op.get(0x1C0, 0), op, cx, depth + 1); break;
            case 0xF3: c = color(op.get(0x201, 0x808080), op, cx, depth + 1); break;
            case 0xF5: c = color(op.get(0x183, 0xFFFFFF), op, cx, depth + 1); break;
            case 0xF6: c = color(op.get(0x1C3, 0xFFFFFF), op, cx, depth + 1); break;
            case 0xF7: c = op.bit(0x1BF, 4, true) ? color(op.get(0x181, 0xFFFFFF), op, cx, depth + 1) : color(op.get(0x1C0, 0), op, cx, depth + 1); break;
            default: c = i < SYS.length ? SYS[i] : 0x808080;
        }
        int r = c >> 16 & 255, g = c >> 8 & 255, bl = c & 255, fn = v >> 8 & 0xF, ex = v >> 8 & 0xF0, k = v >> 16 & 0xFF;
        if ((ex & 0x80) != 0) r = g = bl = (r * 76 + g * 151 + bl * 29) >> 8;
        switch (fn) {
            case 1: r = k * r >> 8; g = k * g >> 8; bl = k * bl >> 8; break; // darker
            case 2: { int u = (255 - k) * 255; r = (u + k * r) >> 8; g = (u + k * g) >> 8; bl = (u + k * bl) >> 8; break; } // lighter
            case 3: r += k; g += k; bl += k; break;
            case 4: r -= k; g -= k; bl -= k; break;
            case 5: r = k - r; g = k - g; bl = k - bl; break;
            case 6: r = r < k ? 0 : 255; g = g < k ? 0 : 255; bl = bl < k ? 0 : 255; break;
            default:
        }
        r = Math.max(0, Math.min(255, r)); g = Math.max(0, Math.min(255, g)); bl = Math.max(0, Math.min(255, bl));
        if ((ex & 0x40) != 0) { r ^= 0x80; g ^= 0x80; bl ^= 0x80; }
        if ((ex & 0x20) != 0) { r = 255 - r; g = 255 - g; bl = 255 - bl; }
        return r << 16 | g << 8 | bl;
    }
    /** A text colour (ColorIndexStruct): its own, or one of the scheme's. */
    private static int tcolor(int v, int[] scheme) { int i = v >>> 24; return i == 0xFE ? (v & 0xFF) << 16 | v & 0xFF00 | v >>> 16 & 0xFF : i < 8 ? scheme[i] : scheme[1]; }

    // ---------- text ----------
    private void body(StringBuilder o, Txt t, Opt op, Ctx cx) {
        boolean own = t != null && t.head >= 0 && t.chars >= 0 && !cx.master && cx.hf == null && cx.slide >= 0 && cx.slide < slides.size();
        if (own && t.owner < 0) t.owner = slides.get(cx.slide).texts.contains(t) ? docAt : slides.get(cx.slide).at; // the slide list's text, or the shape's own
        cx.bodies.add(own ? t : null);
        o.append("<p:txBody><a:bodyPr lIns=\"").append(op.get(0x81, 91440)).append("\" tIns=\"").append(op.get(0x82, 45720)).append("\" rIns=\"").append(op.get(0x83, 91440)).append("\" bIns=\"").append(op.get(0x84, 45720)).append('"');
        int an = op.get(0x87, 0), flow = op.get(0x88, 0);
        o.append(" anchor=\"").append(an == 1 || an == 4 ? "ctr" : an == 2 || an == 5 || an == 7 || an == 9 ? "b" : "t").append('"');
        if (an >= 3 && an <= 5 || an == 8 || an == 9) o.append(" anchorCtr=\"1\"");
        o.append(op.get(0x85, 0) == 2 ? " wrap=\"none\"" : " wrap=\"square\"");
        if (flow == 1 || flow == 3 || flow == 5) o.append(" vert=\"vert\""); else if (flow == 2) o.append(" vert=\"vert270\"");
        o.append("/><a:lstStyle/>");
        paras(o, t, cx);
        o.append("</p:txBody>");
    }
    /** A text's paragraphs and runs, each with all its looks: its own, the ruler's margins, then its master style's levels. */
    private void paras(StringBuilder o, Txt t, Ctx cx) {
        String s = t.s; int n = s.length();
        ArrayList<int[]> pr = new ArrayList<>(), cr = new ArrayList<>(); ArrayList<Pf> pfs = new ArrayList<>(); ArrayList<Cf> cfs = new ArrayList<>();
        if (t.style >= 0) runs(t.style, t.len >= 0 ? t.len : n, pr, pfs, cr, cfs);
        int[][] ru = t.ruler >= 0 ? ruler(t.ruler) : null;
        for (int ps = 0; ; ) {
            int pe = s.indexOf('\r', ps);
            if (pe < 0) pe = n;
            int ri = run(pr, ps), lvl = ri >= 0 ? Math.max(0, Math.min(4, pr.get(ri)[2])) : 0;
            Pf f = new Pf();
            if (ri >= 0) f.under(pfs.get(ri));
            if (ru != null) { if (!f.has(8) && ru[0][lvl] != NONE) f.put(8, ru[0][lvl]); if (!f.has(10) && ru[1][lvl] != NONE) f.put(10, ru[1][lvl]); }
            List<Lv> chain = chain(cx.m, t.type, lvl);
            for (Lv l : chain) f.under(l.pf);
            f.under(envPf);
            o.append("<a:p>");
            int fi = run(cr, ps), rt = 0;
            if (fi >= 0) for (int k = 10; k < 14; k++) rt |= cfs.get(fi).get(k, 0) << k - 10;
            Master em = cx.m == null ? null : cx.m.ext[t.type >= 0 && t.type < 9 ? t.type : 4] != null ? cx.m : cx.m.main();
            int[][] ml = em == null || t.type < 0 || t.type >= 9 ? null : em.ext[t.type];
            ppr(o, f, lvl, cx, cx.num != null && rt < cx.num.length ? cx.num[rt] : null, ml != null && lvl < ml.length ? ml[lvl] : null);
            for (int i = ps; i < pe; ) {
                int ci = run(cr, i), ce = ci >= 0 && ci < cr.size() - 1 ? cr.get(ci)[1] : n + 1; // the last run goes on to the end
                Cf c = cf(ci >= 0 ? cfs.get(ci) : null, chain);
                char ch = s.charAt(i);
                if (ch == 11) { o.append("<a:br>"); rpr(o, "a:rPr", c, cx); o.append("</a:br>"); i++; continue; } // a line break
                if (t.fields.contains(i)) { o.append("<a:fld id=\"{5C1D2D4E-0B7D-4A5E-9C55-0C7B2F3A6E01}\" type=\"slidenum\">"); rpr(o, "a:rPr", c, cx); o.append("<a:t>").append(cx.slide + 1).append("</a:t></a:fld>"); i++; continue; }
                int j = i + 1;
                while (j < pe && j < ce && s.charAt(j) != 11 && !t.fields.contains(j)) j++;
                o.append("<a:r>"); rpr(o, "a:rPr", c, cx); o.append("<a:t>"); esc(o, s.substring(i, j)); o.append("</a:t></a:r>");
                i = j;
            }
            int ci = run(cr, pe);
            rpr(o, "a:endParaRPr", cf(ci >= 0 ? cfs.get(ci) : null, chain), cx);
            o.append("</a:p>");
            if (pe >= n) break;
            ps = pe + 1;
        }
    }
    /** The run (of a list of {start, end...}) at pos; past the last one, the last one. */
    private static int run(List<int[]> rs, int pos) {
        for (int i = 0; i < rs.size(); i++) if (pos < rs.get(i)[1]) return pos >= rs.get(i)[0] ? i : -1;
        return rs.size() - 1;
    }
    private Cf cf(Cf own, List<Lv> chain) { Cf c = new Cf(); c.under(own); for (Lv l : chain) c.under(l.cf); c.under(envCf); return c; }
    /** The master style levels a text of this kind at this level takes its looks from, nearest first. */
    private List<Lv> chain(Master m, int type, int lvl) {
        ArrayList<Lv> out = new ArrayList<>();
        int[] types = type == 5 || type == 7 || type == 8 ? new int[]{type, 1, 4} : type == 6 ? new int[]{6, 0, 4} : type == 4 ? new int[]{4} : new int[]{type, 4};
        for (int ty : types) {
            // text that is no placeholder takes the document's own style for it first, as LibreOffice and pptx text boxes do
            Lv[] ls = ty == 4 && envOther != null ? envOther : m != null && ty >= 0 && ty < 9 ? m.styles[ty] : null;
            if (ls == null) continue;
            for (int l = Math.min(lvl, ls.length - 1); l >= 0; l--) if (ls[l] != null) out.add(ls[l]);
        }
        return out;
    }
    /** A text's paragraph and character runs (StyleTextPropAtom): {start, end, level} and {start, end}. */
    private void runs(int at, int n, List<int[]> pr, List<Pf> pfs, List<int[]> cr, List<Cf> cfs) {
        int q = at + 8, e = end(at);
        try {
            for (int pos = 0; pos <= n && q + 6 <= e; ) {
                int c = b.getInt(q), lvl = u16(q + 4); q += 6;
                if (c <= 0) break;
                Pf f = new Pf(); q = pf(q, e, f);
                pr.add(new int[]{pos, (int) Math.min((long) pos + c, 1 << 30), lvl}); pfs.add(f); pos = pr.get(pr.size() - 1)[1];
            }
            for (int pos = 0; pos <= n && q + 4 <= e; ) {
                int c = b.getInt(q); q += 4;
                if (c <= 0) break;
                Cf f = new Cf(); q = cf(q, e, f);
                cr.add(new int[]{pos, (int) Math.min((long) pos + c, 1 << 30)}); cfs.add(f); pos = cr.get(cr.size() - 1)[1];
            }
        } catch (IndexOutOfBoundsException ex) { } // a damaged style: the text with what could be read
    }
    /** A text ruler's margins (TextRulerAtom): {left margins, bullet indents} by level, NONE where it sets none. */
    private int[][] ruler(int at) {
        int q = at + 8, e = end(at);
        int[][] r = new int[2][5]; for (int[] x : r) Arrays.fill(x, NONE);
        try {
            int m = i32(q, e); q += 4;
            if ((m & 2) != 0) q += 2;
            if ((m & 1) != 0) q += 2;
            if ((m & 4) != 0) q += 2 + 4 * u16(q, e);
            for (int i = 0; i < 5; i++) {
                if ((m & 8 << i) != 0) { r[0][i] = (short) u16(q, e); q += 2; }
                if ((m & 256 << i) != 0) { r[1][i] = (short) u16(q, e); q += 2; }
            }
        } catch (IndexOutOfBoundsException ex) { }
        return r;
    }
    /** A paragraph's looks; x and y: its own and its master level's picture bullet and numbering (pf9), either null. */
    private void ppr(StringBuilder o, Pf f, int lvl, Ctx cx, int[] x, int[] y) {
        int marL = Math.max(0, f.get(8, 0)), bu = Math.max(0, f.get(10, 0)), al = f.get(11, 0);
        o.append("<a:pPr marL=\"").append(Math.round(marL * MU)).append("\" indent=\"").append(Math.round((bu - marL) * MU)).append('"');
        if (lvl > 0) o.append(" lvl=\"").append(lvl).append('"');
        o.append(" algn=\"").append(ALIGN[al >= 0 && al < ALIGN.length ? al : 0]).append("\">");
        spc(o, "a:lnSpc", f.get(12, 100)); spc(o, "a:spcBef", f.get(13, 0)); spc(o, "a:spcAft", f.get(14, 0));
        if (f.get(0, 0) != 0) {
            if (f.get(2, 0) != 0 && f.has(5)) { o.append("<a:buClr>"); clr(o, tcolor(f.v[5], cx.scheme), -1); o.append("</a:buClr>"); }
            int sz = f.get(3, 0) != 0 ? f.get(6, 0) : 0;
            if (sz > 0) o.append("<a:buSzPct val=\"").append(Math.max(25, Math.min(400, sz)) * 1000).append("\"/>");
            else if (sz < 0) o.append("<a:buSzPts val=\"").append(Math.min(4000, -sz) * 100).append("\"/>");
            // as LibreOffice merges them: the paragraph's own, else its master level's (but no master picture once the paragraph says whether it is numbered)
            int xm = x != null ? x[0] : 0, pic = (xm & 0x800000) != 0 ? x[1] : -1, auto = (xm & 0x2000000) != 0 ? x[2] : 0, scheme = (xm & 0x1000000) != 0 ? x[3] : 3, start = (xm & 0x1000000) != 0 ? x[4] : 1;
            if (y != null) {
                if ((xm & 0x2800000) == 0 && (y[0] & 0x800000) != 0) pic = y[1];
                if ((xm & 0x2000000) == 0 && (y[0] & 0x2000000) != 0) auto = y[2];
                if ((xm & 0x1000000) == 0 && (y[0] & 0x1000000) != 0) { scheme = y[3]; start = y[4]; }
            }
            String pp = pic >= 0 && pic < bulletPics.size() ? bulletPics.get(pic) : null;
            if (pp != null) { o.append("<a:buBlip><a:blip r:embed=\"").append(cx.rel("image", "../media/" + name(pp))).append("\"/></a:buBlip></a:pPr>"); return; }
            if (auto != 0) { o.append("<a:buAutoNum type=\"").append(scheme >= 0 && scheme < ANM.length ? ANM[scheme] : "arabicPeriod").append("\" startAt=\"").append(Math.max(1, start)).append("\"/></a:pPr>"); return; }
            String font = f.get(1, 0) != 0 && f.has(4) ? fonts.get(f.v[4]) : null;
            if (font != null && !font.isEmpty()) { o.append("<a:buFont typeface=\""); esc(o, font); o.append("\"/>"); }
            int ch = f.get(7, 0x2022);
            if (ch == 0) ch = 0x2022;
            if (ch >= 0xF000 && ch <= 0xF0FF) ch -= 0xF000; // a symbol font's character, as the font numbers it
            o.append("<a:buChar char=\""); esc(o, String.valueOf((char) ch)); o.append("\"/>");
        } else o.append("<a:buNone/>");
        o.append("</a:pPr>");
    }
    /** Spacing: a share of a line (0 and over: percent), or master units (under 0). */
    private static void spc(StringBuilder o, String tag, int v) {
        o.append('<').append(tag).append('>');
        if (v >= 0) o.append("<a:spcPct val=\"").append(Math.min(v, 13200) * 1000).append("\"/>"); else o.append("<a:spcPts val=\"").append(Math.round(Math.min(-v, 12800) * 12.5)).append("\"/>");
        o.append("</").append(tag).append('>');
    }
    private void rpr(StringBuilder o, String tag, Cf c, Ctx cx) {
        o.append('<').append(tag).append(" lang=\"en-US\" sz=\"").append(Math.max(1, Math.min(4000, c.get(17, 18))) * 100).append('"');
        if (c.get(0, 0) != 0) o.append(" b=\"1\"");
        if (c.get(1, 0) != 0) o.append(" i=\"1\"");
        if (c.get(2, 0) != 0) o.append(" u=\"sng\"");
        int pos = c.get(19, 0);
        if (pos != 0) o.append(" baseline=\"").append(Math.max(-100, Math.min(100, pos)) * 1000).append('"');
        o.append('>');
        solid(o, tcolor(c.get(18, 0x01000000), cx.scheme), -1);
        o.append("<a:latin typeface=\""); esc(o, font(c.get(16, 0))); o.append("\"/>");
        String signs = c.has(20) ? fonts.get(c.v[20]) : null;
        if (Symbols.is(signs)) { o.append("<a:sym typeface=\""); esc(o, signs); o.append("\"/>"); }
        o.append("</").append(tag).append('>');
    }
    private String font(int i) { String f = fonts.get(i); return f == null || f.isEmpty() ? "Arial" : f; }
    /** WordArt's text (gtextUNICODE), or null. */
    private String gtext(Opt op) { int[] c = op.complex(0xC0); String s = c == null ? "" : str16(c[0], c[1], true); return s.trim().isEmpty() ? null : s; }
    private void wordArt(StringBuilder o, Opt op, String s, Ctx cx) {
        int[] fc = op.complex(0xC5);
        String font = fc == null ? "" : str16(fc[0], fc[1], true);
        int sz = Math.max(1, Math.min(4000, op.get(0xC3, 36 << 16) >> 16));
        int col = op.bit(0x1BF, 4, true) ? color(op.get(0x181, 0xFFFFFF), op, cx, 0) : color(op.get(0x1C0, 0), op, cx, 0);
        cx.bodies.add(null);
        o.append("<p:txBody><a:bodyPr lIns=\"0\" tIns=\"0\" rIns=\"0\" bIns=\"0\" anchor=\"ctr\" wrap=\"square\"><a:normAutofit/></a:bodyPr><a:lstStyle/>");
        for (String line : s.split("\\r\\n|[\\r\\n\\x0B]", -1)) {
            o.append("<a:p><a:pPr algn=\"ctr\"><a:buNone/></a:pPr><a:r><a:rPr lang=\"en-US\" sz=\"").append(sz * 100).append('"').append(op.bit(0xFF, 5, false) ? " b=\"1\"" : "").append(op.bit(0xFF, 4, false) ? " i=\"1\"" : "").append('>');
            solid(o, col, -1);
            o.append("<a:latin typeface=\""); esc(o, font.isEmpty() ? "Arial" : font); o.append("\"/></a:rPr><a:t>"); esc(o, line); o.append("</a:t></a:r></a:p>");
        }
        o.append("</p:txBody>");
    }
    /** Text for XML: the five escapes; control characters and lone halves of surrogate pairs left out. */
    static void esc(StringBuilder o, String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '&': o.append("&amp;"); break;
                case '<': o.append("&lt;"); break;
                case '>': o.append("&gt;"); break;
                case '"': o.append("&quot;"); break;
                default:
                    if (Character.isHighSurrogate(c) && i + 1 < s.length() && Character.isLowSurrogate(s.charAt(i + 1))) o.append(c).append(s.charAt(++i));
                    else if (c >= 0x20 && !Character.isSurrogate(c) && c != 0xFFFE && c != 0xFFFF || c == '\t') o.append(c);
            }
        }
    }

    // ---------- pictures ----------
    /** The part for picture pib (its number in the file's picture store), or null if there is none Android can draw (TIFF, Mac PICT). */
    private String media(int pib) {
        if (pics.containsKey(pib)) return pics.get(pib);
        String name = null;
        try {
            int f = pib >= 1 && pib <= bstore.size() ? bstore.get(pib - 1) : -1;
            if (f >= 0 && end(f) - f >= 44) {
                int d = f + 8, cbName = p[d + 33] & 255, emb = d + 36 + cbName;
                long[] where = null;
                if (emb + 8 <= end(f)) where = blip(p, emb, 0); // the picture in the store entry
                else {
                    int fo = b.getInt(d + 28);
                    byte[] pic = st.get("Pictures");
                    if (pic != null && fo >= 0 && fo <= pic.length - 8) where = blip(pic, fo, 1);
                }
                if (where != null) { name = "ppt/media/image" + pib + ext(where); media.put(name, where); }
            }
        } catch (RuntimeException e) { name = null; }
        pics.put(pib, name);
        return name;
    }
    /** A picture part's file name extension, for a picture record as blip gives it. */
    private static String ext(long[] w) { return w[3] == 1 ? ".bmp" : w[4] == 0xF01E ? ".png" : w[4] == 0xF01A ? ".emf" : w[4] == 0xF01B ? ".wmf" : ".jpeg"; }
    /**
     * A picture record at q: {stream, offset, length of the picture's own bytes, how it is kept (0 as it is, 1 a DIB,
     * 2 a metafile compressed with deflate, 3 a metafile as it is), record type, and for a metafile: the offset of its
     * header, its own length, 1 if it is a WMF that needs a placeable header}, or null for a kind Android can't draw.
     */
    private static long[] blip(byte[] src, int q, int stream) {
        ByteBuffer bb = ByteBuffer.wrap(src).order(ByteOrder.LITTLE_ENDIAN);
        int ty = bb.getShort(q + 2) & 0xFFFF, in = (bb.getShort(q) & 0xFFFF) >>> 4;
        long len = bb.getInt(q + 4) & 0xffffffffL;
        if (ty == 0xF01A || ty == 0xF01B) { // EMF, WMF: one or two ids, a header of 34 bytes, the file
            long h = q + 8L + 16 + ((in & 1) != 0 ? 16 : 0), end = q + 8L + len;
            if (end > src.length || h + 34 > end) return null;
            long save = bb.getInt((int) h + 28) & 0xffffffffL, size = bb.getInt((int) h) & 0xffffffffL; int comp = src[(int) h + 32] & 255;
            if (save <= 0 || h + 34 + save > end || comp != 0 && comp != 0xFE || size > 256L << 20) return null;
            long place = ty == 0xF01B && placeable(bb, (int) h) != null ? 1 : 0;
            return new long[]{stream, h + 34, save, comp == 0 ? 2 : 3, ty, h, comp == 0 ? size : save, place};
        }
        if (ty != 0xF01D && ty != 0xF02A && ty != 0xF01E && ty != 0xF01F) return null; // JPEG, PNG, DIB
        int head = 17 + ((in & 1) != 0 ? 16 : 0); // one or two ids, a tag
        long dl = len - head;
        if (dl <= 0 || q + 8L + len > src.length) return null;
        return new long[]{stream, q + 8 + head, dl, ty == 0xF01F ? 1 : 0, ty};
    }
    /**
     * The placeable header a WMF picture is stored without, from the box and size in its record's header at h (the box
     * in its own units, the size in EMU: so many units an inch), or null if they can't make one.
     */
    private static byte[] placeable(ByteBuffer bb, int h) {
        int l = bb.getInt(h + 4), t = bb.getInt(h + 8), r = bb.getInt(h + 12), b = bb.getInt(h + 16), cx = bb.getInt(h + 20);
        if (r <= l || b <= t || cx <= 0 || Math.max(Math.max(Math.abs(l), Math.abs(t)), Math.max(Math.abs(r), Math.abs(b))) > Short.MAX_VALUE) return null;
        long inch = Math.round((r - l) * 914400.0 / cx);
        if (inch < 1 || inch > 0xFFFF) return null;
        ByteBuffer o = ByteBuffer.allocate(22).order(ByteOrder.LITTLE_ENDIAN);
        o.putInt(0x9AC6CDD7).putShort((short) 0).putShort((short) l).putShort((short) t).putShort((short) r).putShort((short) b).putShort((short) inch).putInt(0);
        int sum = 0; for (int i = 0; i < 20; i += 2) sum ^= o.getShort(i) & 0xFFFF;
        o.putShort(20, (short) sum);
        return o.array();
    }
    private byte[] picture(long[] m) throws IOException {
        byte[] src = p;
        if (m[0] == 1) { try { src = st.get("Pictures"); } catch (UncheckedIOException e) { throw e.getCause(); } }
        if (src == null) throw new IOException("no pictures");
        int off = (int) m[1], len = (int) m[2];
        if (off < 0 || len < 0 || off + (long) len > src.length) throw new IOException("a damaged picture");
        if (m[3] == 0) return Arrays.copyOfRange(src, off, off + len);
        if (m[3] >= 2) { // a metafile
            byte[] f;
            if (m[3] == 3) f = Arrays.copyOfRange(src, off, off + len);
            else {
                java.util.zip.Inflater z = new java.util.zip.Inflater(); z.setInput(src, off, len);
                f = new byte[(int) Math.min(m[6], len * 1040L + 64)]; int n = 0; // (deflate makes nothing smaller than a 1,032nd)
                try { while (n < f.length && !z.finished()) { int k = z.inflate(f, n, f.length - n); if (k == 0 && (z.needsInput() || z.needsDictionary())) break; n += k; } }
                catch (java.util.zip.DataFormatException e) { throw new IOException("a damaged picture"); }
                finally { z.end(); }
                if (n < f.length) f = Arrays.copyOf(f, n);
            }
            byte[] h = m[7] == 1 ? placeable(ByteBuffer.wrap(src).order(ByteOrder.LITTLE_ENDIAN), (int) m[5]) : null;
            if (h == null) return f;
            byte[] out = Arrays.copyOf(h, h.length + f.length); System.arraycopy(f, 0, out, h.length, f.length);
            return out;
        }
        // a DIB: with a .bmp file's header, which says where its pixels start
        ByteBuffer d = ByteBuffer.wrap(src).order(ByteOrder.LITTLE_ENDIAN);
        if (len < 16) throw new IOException("a damaged picture");
        int hs = d.getInt(off), bits = hs == 12 ? d.getShort(off + 10) : d.getShort(off + 14), comp = hs >= 20 && len >= 20 ? d.getInt(off + 16) : 0, used = hs >= 36 && len >= 36 ? d.getInt(off + 32) : 0;
        int colours = used > 0 && used <= 1 << 16 ? used : bits > 0 && bits <= 8 ? 1 << bits : 0;
        int pix = 14 + hs + colours * (hs == 12 ? 3 : 4) + (comp == 3 && hs == 40 ? 12 : 0);
        byte[] out = new byte[14 + len];
        ByteBuffer o = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN);
        o.put(0, (byte) 'B').put(1, (byte) 'M').putInt(2, out.length).putInt(10, pix);
        System.arraycopy(src, off, out, 14, len);
        return out;
    }

    // ---------- saving edited text ----------
    /**
     * The file's "PowerPoint Document" and "Current User" streams with the slides' text changed to what edits holds (a
     * slide part's XML now, as Slides.edits keeps it), or null if no text changed. Each changed text's records are
     * written again (its characters, and its paragraph and character runs, so each character keeps the look of the one
     * it came from); the slide or document records holding them are written after the rest of the stream, followed
     * by a persist directory and an edit (UserEditAtom) pointing to them, as PowerPoint's quick save writes a change.
     */
    synchronized byte[][] save(Map<String, byte[]> edits) throws IOException {
        java.util.TreeMap<Integer, Object[]> repl = new java.util.TreeMap<>(); java.util.LinkedHashSet<Integer> owners = new java.util.LinkedHashSet<>();
        changes(edits, repl, owners);
        if (repl.isEmpty()) return null;
        java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream(p.length + 8192); o.write(p, 0, p.length);
        java.util.TreeMap<Integer, Integer> moved = new java.util.TreeMap<>();
        for (int own : owners) {
            Integer id = null; for (Map.Entry<Integer, Integer> en : persist.entrySet()) if (en.getValue() == own) { id = en.getKey(); break; }
            if (id == null) throw new IOException("a slide's place in the file's history could not be found");
            moved.put(id, o.size()); o.write(rebuild(own, repl));
        }
        int dir = o.size();
        ByteBuffer d = ByteBuffer.allocate(8 + moved.size() * 8).order(ByteOrder.LITTLE_ENDIAN);
        d.putShort((short) 0).putShort((short) 0x1772).putInt(moved.size() * 8);
        for (Map.Entry<Integer, Integer> en : moved.entrySet()) d.putInt(en.getKey() | 1 << 20).putInt(en.getValue());
        o.write(d.array());
        int ue = o.size(); byte[] u = Arrays.copyOfRange(p, lastEdit, end(lastEdit));
        ByteBuffer ub = ByteBuffer.wrap(u).order(ByteOrder.LITTLE_ENDIAN); ub.putInt(16, lastEdit); ub.putInt(20, dir);
        o.write(u);
        byte[] cu = st.get("Current User");
        if (cu == null || cu.length < 20) throw new IOException("its Current User stream is missing");
        cu = cu.clone(); ByteBuffer.wrap(cu).order(ByteOrder.LITTLE_ENDIAN).putInt(16, ue);
        return new byte[][]{o.toByteArray(), cu};
    }
    /** Whether save could write these edits: throws IOException saying why not (a text from the master, a slide number field...). */
    synchronized void check(Map<String, byte[]> edits) throws IOException { changes(edits, new java.util.TreeMap<>(), new java.util.LinkedHashSet<>()); }
    /** The changed texts of edits: their new records by where their old ones start ({end, bytes}), and the records (slides, the document) holding them. */
    private void changes(Map<String, byte[]> edits, java.util.TreeMap<Integer, Object[]> repl, java.util.Set<Integer> owners) throws IOException {
        if (lastEdit < 0 || !ok(lastEdit) || type(lastEdit) != 0x0FF5) throw new IOException("its edit history is damaged, so changes can't be added to it");
        for (Map.Entry<String, byte[]> e : edits.entrySet()) {
            int[] k = later.get(e.getKey());
            if (k == null || k[0] != 0) continue;
            slide(k[1]); // made again: the text bodies as the file has them, and the texts they show
            List<Txt> bs = bodies.get(e.getKey());
            List<String> was = txBodies(new String(made.get(e.getKey()), StandardCharsets.UTF_8)), now = txBodies(new String(e.getValue(), StandardCharsets.UTF_8));
            if (bs == null || was.size() != now.size()) throw new IOException("slide " + (k[1] + 1) + " could not be matched with the file");
            for (int i = 0; i < was.size(); i++) {
                String l0 = SlideText.lines(was.get(i)), l1 = SlideText.lines(now.get(i));
                if (l0.equals(l1)) continue;
                Txt t = i < bs.size() ? bs.get(i) : null;
                if (t == null || t.owner < 0) throw new IOException("slide " + (k[1] + 1) + (l0.isEmpty() ? ": text can't be added to a text box or table cell that is empty in a .ppt file" : ": a text there comes from its master or is not text of the file's own, so it can't be saved into a .ppt file"));
                String raw = raw(t);
                if (!t.fields.isEmpty() || !shown(raw).equals(l0)) throw new IOException("slide " + (k[1] + 1) + ": a text there holds a field or characters that can't be written back into a .ppt file");
                String stored = Word.clean(l1).replace('\n', '\r').replace(SlideText.BREAK, (char) 11);
                int last = t.recs.get(t.recs.size() - 1);
                repl.put(t.head, new Object[]{end(last), group(t, raw, stored)});
                owners.add(t.owner);
            }
        }
    }
    /** The text bodies (p:txBody elements) of a part's XML, in order. */
    static List<String> txBodies(String x) {
        ArrayList<String> out = new ArrayList<>(); java.util.regex.Matcher m = java.util.regex.Pattern.compile("<p:txBody(?=[\\s/>])").matcher(x);
        for (int at = 0; m.find(at); ) { int e = Word.end(x, m.start(), "p:txBody"); out.add(x.substring(m.start(), e)); at = e; }
        return out;
    }
    /** A text's characters as stored (paragraphs end with \r, line breaks are character 11). */
    private String raw(Txt t) {
        int n = end(t.chars) - t.chars - 8;
        return type(t.chars) == 0x0FA0 ? new String(p, t.chars + 8, Math.max(0, n) & ~1, StandardCharsets.UTF_16LE) : new String(p, t.chars + 8, Math.max(0, n), StandardCharsets.ISO_8859_1);
    }
    /** Stored text as the slide shows it (SlideText.lines): paragraphs as lines, breaks as Word.BREAK, other control characters gone. */
    static String shown(String raw) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c == '\r') b.append('\n'); else if (c == 11) b.append(SlideText.BREAK); else if (c >= 0x20 && c != 0xFFFE && c != 0xFFFF || c == '\t') b.append(c); else return "\u0000" + raw; // can't be shown as it is
        }
        return b.toString();
    }
    private static void header(java.io.ByteArrayOutputStream o, int verInst, int type, int len) {
        o.write(verInst); o.write(verInst >> 8); o.write(type); o.write(type >> 8); o.write(len); o.write(len >> 8); o.write(len >> 16); o.write(len >>> 24);
    }
    /** A text's records written again for its new characters now (old: as stored). */
    private byte[] group(Txt t, String old, String now) throws IOException {
        int[][] mp = SlideText.map(old, now); int[] src = mp[0], at = mp[1];
        java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
        for (int r : t.recs) {
            int ty = type(r), e = end(r);
            switch (ty) {
                case 0x0FA0: case 0x0FA8: { byte[] s = now.getBytes(StandardCharsets.UTF_16LE); header(o, 0, 0x0FA0, s.length); o.write(s, 0, s.length); break; }
                case 0x0FA1: o.write(style(r, old.length(), now, src)); break;
                case 0x0FAA: case 0x0FA2: break; // spelling and language runs, master text levels: left out; PowerPoint works them out again
                case 0x0FA7: case 0x0FDF: { // a bookmark's or hyperlink's range: moved with the text
                    byte[] x = Arrays.copyOfRange(p, r, e); ByteBuffer xb = ByteBuffer.wrap(x).order(ByteOrder.LITTLE_ENDIAN);
                    if (x.length >= 16) { xb.putInt(8, at[Math.max(0, Math.min(old.length(), xb.getInt(8)))]); xb.putInt(12, at[Math.max(0, Math.min(old.length(), xb.getInt(12)))]); }
                    o.write(x, 0, x.length); break;
                }
                case 0x0FD8: case 0x0FF7: case 0x0FF8: case 0x0FF9: case 0x0FFA: case 0x1015: { // a field's place
                    byte[] x = Arrays.copyOfRange(p, r, e); ByteBuffer xb = ByteBuffer.wrap(x).order(ByteOrder.LITTLE_ENDIAN);
                    if (x.length >= 12) xb.putInt(8, at[Math.max(0, Math.min(old.length(), xb.getInt(8)))]);
                    o.write(x, 0, x.length); break;
                }
                default: o.write(p, r, e - r);
            }
        }
        return o.toByteArray();
    }
    /** A StyleTextPropAtom for text now: each paragraph with the paragraph look of the one it came from, each character with the character look of the one it came from. */
    private byte[] style(int r, int n, String now, int[] src) throws IOException {
        int q = r + 8, e = end(r), m = now.length();
        ArrayList<int[]> pr = new ArrayList<>(), cr = new ArrayList<>(); // {start, end, first byte of its look, end of it}
        try {
            for (int pos = 0; pos <= n && q + 6 <= e; ) { int c = b.getInt(q); if (c <= 0) break; int bs = q + 4; q = pf(q + 6, e, new Pf()); pr.add(new int[]{pos, pos + c, bs, q}); pos += c; }
            for (int pos = 0; pos <= n && q + 4 <= e; ) { int c = b.getInt(q); if (c <= 0) break; int bs = q + 4; q = cf(q + 4, e, new Cf()); cr.add(new int[]{pos, pos + c, bs, q}); pos += c; }
        } catch (IndexOutOfBoundsException ex) { throw new IOException("a text's formatting could not be read"); }
        if (pr.isEmpty() || cr.isEmpty()) throw new IOException("a text's formatting could not be read");
        java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
        // paragraphs: the look of the paragraph its end came from (or its first character)
        ArrayList<int[]> np = new ArrayList<>(); // {run, count}
        for (int ps = 0; ; ) {
            int pe = now.indexOf('\r', ps); boolean last = pe < 0; if (last) pe = m;
            int from = !last ? src[pe] : pe > ps ? src[ps] : src[m];
            int run = runAt(pr, from), cnt = pe - ps + 1;
            if (!np.isEmpty() && np.get(np.size() - 1)[0] == run) np.get(np.size() - 1)[1] += cnt; else np.add(new int[]{run, cnt});
            if (last) break;
            ps = pe + 1;
        }
        for (int[] x : np) { int[] run = pr.get(x[0]); ByteBuffer c = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(x[1]); o.write(c.array(), 0, 4); o.write(p, run[2], run[3] - run[2]); }
        // characters (and the one past the end): the look of the character each came from
        ArrayList<int[]> nc = new ArrayList<>();
        for (int j = 0; j <= m; j++) { int run = runAt(cr, src[j]); if (!nc.isEmpty() && nc.get(nc.size() - 1)[0] == run) nc.get(nc.size() - 1)[1]++; else nc.add(new int[]{run, 1}); }
        for (int[] x : nc) { int[] run = cr.get(x[0]); ByteBuffer c = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(x[1]); o.write(c.array(), 0, 4); o.write(p, run[2], run[3] - run[2]); }
        byte[] body = o.toByteArray();
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream(); header(out, u16(r), 0x0FA1, body.length); out.write(body, 0, body.length);
        return out.toByteArray();
    }
    private static int runAt(List<int[]> rs, int pos) { for (int i = 0; i < rs.size(); i++) if (pos >= rs.get(i)[0] && pos < rs.get(i)[1]) return i; return rs.size() - 1; }
    /** The record at "at" written again with the replacements inside it (start: {end, bytes}), every container around them with its new length. */
    private byte[] rebuild(int at, java.util.TreeMap<Integer, Object[]> repl) throws IOException {
        int e = end(at);
        if (repl.subMap(at, e).isEmpty()) return Arrays.copyOfRange(p, at, e);
        if ((u16(at) & 0xF) != 0xF) throw new IOException("a changed text is inside a record that isn't a container");
        java.io.ByteArrayOutputStream body = new java.io.ByteArrayOutputStream(e - at);
        int skip = -1;
        for (int k : kids(at)) {
            if (k < skip) continue;
            Object[] r = repl.get(k);
            if (r != null) { byte[] x = (byte[]) r[1]; body.write(x, 0, x.length); skip = (int) r[0]; continue; }
            byte[] x = rebuild(k, repl); body.write(x, 0, x.length);
        }
        byte[] x = body.toByteArray();
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream(x.length + 8); header(out, u16(at), type(at), x.length); out.write(x, 0, x.length);
        return out.toByteArray();
    }

    // ---------- the parts, as Slides reads them ----------
    @Override public synchronized long size(String part) {
        byte[] x = parts.get(part);
        if (x == null) x = made.get(part);
        if (x != null) return x.length;
        if (later.containsKey(part)) return 0;
        long[] m = media.get(part);
        return m == null ? -1 : m[3] >= 2 ? m[6] + m[7] * 22 : m[2] + (m[3] != 0 ? 14 : 0);
    }
    @Override public synchronized InputStream open(String part) throws IOException {
        byte[] x = parts.get(part);
        if (x == null) x = made.get(part);
        if (x == null && later.containsKey(part)) {
            int[] k = later.get(part);
            try { if (k[0] == 0) slide(k[1]); else notes(k[1]); }
            catch (RuntimeException e) { throw new IOException("slide " + (k[1] + 1) + " could not be read", e); }
            x = made.get(part);
        }
        if (x == null && media.containsKey(part)) x = picture(media.get(part));
        if (x == null) throw new IOException("no " + part);
        return new ByteArrayInputStream(x);
    }
    /** The number of slides (for tests). */
    int count() { return slides.size(); }
}
