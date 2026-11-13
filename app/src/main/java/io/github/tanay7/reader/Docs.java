package io.github.tanay7.reader;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.math.MathContext;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Text out of documents for the read-only document view: Word (.docx and old .doc), Excel (.xlsx), PowerPoint (.pptx),
 * OpenDocument (.odt, .ods, .odp), RTF and e-books (EPUB). Pure Java (no Android types), unit-tested on files made by
 * office programs. Lists keep their numbers and bullets, table rows become lines of tab-separated cells, and footnotes
 * show as "[1: text]" where they are cited. ZIP-based files are read in one pass, keeping only the parts needed.
 */
final class Docs {
    private Docs() { }
    /** Most bytes read from one document: a ZIP bomb or a giant file stops there. */
    static final int CAP = 64 << 20;
    static final long OLE = 0xE11AB1A1E011CFD0L; // the first 8 bytes of an old Office file, little-endian
    static final Charset WIN = Charset.forName("windows-1252");

    /** The kind of document these bytes really are (doc, docx, xlsx, pptx, odt, ods, odp, rtf, epub): attachments often carry the wrong extension. */
    static String kind(BufferedInputStream in, String ext) throws IOException {
        in.mark(8); byte[] h = in.readNBytes(8); in.reset();
        if (h.length == 8 && ByteBuffer.wrap(h).order(ByteOrder.LITTLE_ENDIAN).getLong() == OLE) return "doc";
        if (h.length >= 5 && new String(h, 0, 5, StandardCharsets.ISO_8859_1).equals("{\\rtf")) return "rtf";
        boolean zip = h.length >= 2 && h[0] == 'P' && h[1] == 'K';
        switch (ext) {
            case "doc": case "rtf": return zip ? "docx" : ext;
            case "docm": case "dotx": return "docx";
            case "xlsm": return "xlsx";
            case "pptm": case "ppsx": return "pptx";
            default: return ext;
        }
    }
    /** The text of a document of the given kind (see kind); e-books go through epub instead. */
    static String text(String kind, InputStream in) throws IOException {
        switch (kind) {
            case "rtf": return rtf(new String(bytes(in), StandardCharsets.ISO_8859_1));
            case "doc": return doc(bytes(in));
            case "docx": return docx(unzip(in, n -> n.matches("word/(document|numbering|footnotes|endnotes)\\.xml"), CAP));
            case "xlsx": return xlsx(unzip(in, n -> n.matches("xl/(workbook|sharedStrings|styles)\\.xml|xl/_rels/workbook\\.xml\\.rels|xl/worksheets/[^/]+\\.xml"), CAP));
            case "pptx": return pptx(unzip(in, n -> n.matches("ppt/presentation\\.xml|ppt/_rels/presentation\\.xml\\.rels|ppt/slides/[^/]+\\.xml"), CAP));
            case "odt": case "ods": case "odp": return odf(unzip(in, n -> n.equals("content.xml") || n.equals("styles.xml"), CAP));
            default: throw new IOException("this kind of file can't be opened here");
        }
    }
    static byte[] bytes(InputStream in) throws IOException {
        byte[] b = in.readNBytes(CAP + 1);
        if (b.length > CAP) throw new IOException("the file is too large to open here");
        return b;
    }

    /** The ZIP entries whose names pass want, read in one pass; at most cap bytes in all. */
    static Map<String, byte[]> unzip(InputStream in, Predicate<String> want, long cap) throws IOException {
        LinkedHashMap<String, byte[]> out = new LinkedHashMap<>();
        long total = 0; byte[] buf = new byte[1 << 16];
        try (ZipInputStream z = new ZipInputStream(in)) {
            for (ZipEntry e; (e = z.getNextEntry()) != null; ) {
                if (e.isDirectory() || !want.test(e.getName())) continue;
                ByteArrayOutputStream o = new ByteArrayOutputStream();
                for (int k; (k = z.read(buf)) > 0; ) {
                    if ((total += k) > cap) throw new IOException("the file is too large to open here");
                    o.write(buf, 0, k);
                }
                out.put(e.getName(), o.toByteArray());
            }
        }
        if (out.isEmpty() && total == 0) throw new IOException("not a valid file of this type");
        return out;
    }
    static boolean markup(String n) { return n.matches("(?i).+\\.(xml|opf|xhtml|html?|xht|ncx)$"); }
    static String utf8(byte[] b) { return b == null ? "" : new String(b, StandardCharsets.UTF_8); }
    static int toInt(String s, int def) { try { return s == null ? def : Integer.parseInt(s.trim()); } catch (NumberFormatException e) { return def; } }
    static String first(String... v) { for (String s : v) if (s != null) return s; return null; }
    static void trimEnd(StringBuilder o, String chars) { int n = o.length(); while (n > 0 && chars.indexOf(o.charAt(n - 1)) >= 0) n--; o.setLength(n); }

    /** XML character references and the five named entities. */
    static String unescape(String s) {
        if (s.indexOf('&') < 0) return s;
        StringBuilder o = new StringBuilder(s.length());
        Matcher m = ENTITY.matcher(s);
        int last = 0;
        while (m.find()) {
            o.append(s, last, m.start());
            String g = m.group(1);
            try {
                if (g.startsWith("#x")) o.appendCodePoint(Integer.parseInt(g.substring(2), 16));
                else if (g.startsWith("#")) o.appendCodePoint(Integer.parseInt(g.substring(1)));
                else o.append(g.equals("amp") ? '&' : g.equals("lt") ? '<' : g.equals("gt") ? '>' : g.equals("quot") ? '"' : '\'');
            } catch (IllegalArgumentException e) { o.append(m.group()); }
            last = m.end();
        }
        return o.append(s.substring(last)).toString();
    }
    private static final Pattern ENTITY = Pattern.compile("&(#x[0-9a-fA-F]+|#[0-9]+|amp|lt|gt|quot|apos);");
    /** Value of attribute a in a tag's attribute text (name="value" or name='value'), or null. Scanned by hand: it runs for every cell. */
    static String attr(String tag, String a) {
        int n = tag.length();
        for (int i = tag.indexOf(a); i >= 0; i = tag.indexOf(a, i + 1)) {
            if (i > 0 && !Character.isWhitespace(tag.charAt(i - 1))) continue;
            int j = i + a.length();
            while (j < n && Character.isWhitespace(tag.charAt(j))) j++;
            if (j >= n || tag.charAt(j) != '=') continue;
            do j++; while (j < n && Character.isWhitespace(tag.charAt(j)));
            char q = j < n ? tag.charAt(j) : 0;
            int z = q == '"' || q == '\'' ? tag.indexOf(q, j + 1) : -1;
            if (z >= 0) return unescape(tag.substring(j + 1, z));
        }
        return null;
    }
    /** The w:val of the first tag named t in x. */
    static String val(String x, String t) { Matcher m = Pattern.compile("<" + Pattern.quote(t) + "\\b([^>]*)>").matcher(x); return m.find() ? attr(m.group(1), "w:val") : null; }

    /** A list number in a numbering format: Word's names (decimal, lowerLetter, upperRoman...) or the ODF and HTML codes (1, a, A, i, I). */
    static String num(int n, String f) {
        if (f == null) return String.valueOf(n);
        switch (f) {
            case "none": case "": return "";
            case "a": case "A": case "lowerLetter": case "upperLetter": {
                if (n <= 0) return String.valueOf(n);
                StringBuilder b = new StringBuilder();
                if (f.length() > 1) b.append(String.valueOf((char) ('a' + (n - 1) % 26)).repeat((n - 1) / 26 + 1)); // Word: y, z, aa, bb
                else for (int k = n; k > 0; k = (k - 1) / 26) b.insert(0, (char) ('a' + (k - 1) % 26));    // ODF, HTML: y, z, aa, ab
                return f.equals("A") || f.equals("upperLetter") ? b.toString().toUpperCase(Locale.ROOT) : b.toString();
            }
            case "i": case "I": case "lowerRoman": case "upperRoman": {
                if (n <= 0 || n >= 4000) return String.valueOf(n);
                int[] v = {1000, 900, 500, 400, 100, 90, 50, 40, 10, 9, 5, 4, 1};
                String[] r = {"M", "CM", "D", "CD", "C", "XC", "L", "XL", "X", "IX", "V", "IV", "I"};
                StringBuilder b = new StringBuilder();
                for (int i = 0, k = n; i < v.length; i++) for (; k >= v[i]; k -= v[i]) b.append(r[i]);
                return f.equals("i") || f.equals("lowerRoman") ? b.toString().toLowerCase(Locale.ROOT) : b.toString();
            }
            case "decimalZero": return n >= 0 && n < 10 ? "0" + n : String.valueOf(n);
            default: return String.valueOf(n);
        }
    }

    // ---- Word (.docx) and PowerPoint (.pptx): WordprocessingML and DrawingML

    private static final Pattern OOXML = Pattern.compile("<(/?)((?:w|a):(?:t|p|tab|br|cr|tc|tr|pPr|pPrChange|numId|ilvl|footnoteReference|endnoteReference|noBreakHyphen|moveFrom)|mc:Fallback)\\b([^>]*?)(/?)>|([^<]+)|<[^>]*>");

    static String docx(Map<String, byte[]> z) throws IOException {
        byte[] d = z.get("word/document.xml");
        if (d == null) throw new IOException("not a valid Word file");
        return ooxml(utf8(d), numbering(utf8(z.get("word/numbering.xml"))), notes(utf8(z.get("word/footnotes.xml")), "footnote"), notes(utf8(z.get("word/endnotes.xml")), "endnote"));
    }
    static String docx(String x) { return ooxml(x, Map.of(), Map.of(), Map.of()); }
    /**
     * Word or slide XML (w: or a: elements): text runs; paragraphs end lines; tabs and breaks kept; table rows on one
     * line with tab-separated cells; Word list paragraphs get their number or bullet; cited notes are shown in place.
     */
    static String ooxml(String x, Map<String, String[][]> lists, Map<String, String> foot, Map<String, String> end) {
        StringBuilder o = new StringBuilder(); HashMap<String, int[]> count = new HashMap<>();
        boolean in = false, change = false; int cell = 0, skip = 0, fn = 0, en = 0, ilvl = 0; String numId = null;
        Matcher m = OOXML.matcher(x);
        while (m.find()) {
            if (m.group(5) != null) { if (in && skip == 0) o.append(unescape(m.group(5))); continue; }
            String tag = m.group(2), a = m.group(3);
            if (tag == null) continue;
            boolean close = !m.group(1).isEmpty(), empty = !m.group(4).isEmpty();
            if (tag.equals("mc:Fallback") || tag.endsWith(":moveFrom")) { if (!empty) skip += close ? -1 : 1; continue; } // second copies of content
            if (skip > 0) continue;
            switch (tag.substring(2)) {
                case "t": in = !close && !empty; break;
                case "p": if (!close) { numId = null; ilvl = 0; } if (close || empty) o.append(cell > 0 ? ' ' : '\n'); break;
                case "pPrChange": change = !close && !empty; break; // a tracked change's earlier paragraph properties
                case "numId": if (!close && !change) numId = attr(a, "w:val"); break;
                case "ilvl": if (!close && !change) ilvl = toInt(attr(a, "w:val"), 0); break;
                case "pPr": if (close && !change && numId != null) o.append(label(lists.get(numId), count.computeIfAbsent(numId, k -> new int[9]), ilvl)); break;
                case "tab": if (!close && a.isBlank()) o.append('\t'); break; // with attributes it is a tab stop, not a tab
                case "tc": if (close) { trimEnd(o, " "); o.append('\t'); cell--; } else if (empty) o.append('\t'); else cell++; break;
                case "tr": if (close) { trimEnd(o, "\t "); o.append('\n'); } break;
                case "footnoteReference": case "endnoteReference": {
                    boolean f = tag.endsWith("footnoteReference");
                    String t = (f ? foot : end).get(attr(a, "w:id"));
                    if (!close && t != null) o.append('[').append(f ? String.valueOf(++fn) : num(++en, "lowerRoman")).append(": ").append(t).append(']');
                    break;
                }
                case "noBreakHyphen": if (!close) o.append('-'); break;
                default: if (!close) o.append(cell > 0 ? ' ' : '\n'); // br, cr
            }
        }
        return o.toString().replaceAll("[ \\t]+\\n", "\n").trim();
    }
    /** Word footnotes or endnotes by id, each as one line. */
    static Map<String, String> notes(String x, String kind) {
        HashMap<String, String> out = new HashMap<>();
        Matcher m = Pattern.compile("(?s)<w:" + kind + "\\b([^>]*)>(.*?)</w:" + kind + ">").matcher(x);
        while (m.find()) {
            String t = docx(m.group(2)).replaceAll("\\s+", " ").trim();
            if (!t.isEmpty()) out.put(attr(m.group(1), "w:id"), t);
        }
        return out;
    }
    /** Word list definitions (word/numbering.xml): for each list id, per level {format, label text, start}. */
    static Map<String, String[][]> numbering(String x) {
        HashMap<String, String[][]> abs = new HashMap<>(), out = new HashMap<>();
        Matcher a = Pattern.compile("(?s)<w:abstractNum\\b([^>]*)>(.*?)</w:abstractNum>").matcher(x);
        while (a.find()) {
            String[][] lv = new String[9][];
            Matcher l = Pattern.compile("(?s)<w:lvl\\b([^>]*)>(.*?)</w:lvl>").matcher(a.group(2));
            while (l.find()) {
                int i = toInt(attr(l.group(1), "w:ilvl"), -1);
                if (i >= 0 && i < 9) lv[i] = new String[]{val(l.group(2), "w:numFmt"), val(l.group(2), "w:lvlText"), val(l.group(2), "w:start")};
            }
            abs.put(attr(a.group(1), "w:abstractNumId"), lv);
        }
        Matcher n = Pattern.compile("(?s)<w:num\\b([^>]*)>(.*?)</w:num>").matcher(x);
        while (n.find()) {
            String[][] lv = abs.get(val(n.group(2), "w:abstractNumId"));
            if (lv == null) continue;
            lv = lv.clone();
            Matcher s = Pattern.compile("(?s)<w:lvlOverride\\b([^>]*)>(.*?)</w:lvlOverride>").matcher(n.group(2));
            while (s.find()) {
                int i = toInt(attr(s.group(1), "w:ilvl"), -1); String st = val(s.group(2), "w:startOverride");
                if (i >= 0 && i < 9 && st != null && lv[i] != null) { lv[i] = lv[i].clone(); lv[i][2] = st; }
            }
            out.put(attr(n.group(1), "w:numId"), lv);
        }
        return out;
    }
    /** The label of a Word list paragraph at level l ("1.2. ", "• "); counters c advance and deeper levels restart. */
    static String label(String[][] lv, int[] c, int l) {
        if (lv == null || l < 0 || l > 8 || lv[l] == null) return "";
        c[l]++; Arrays.fill(c, l + 1, 9, 0);
        String ind = "  ".repeat(l), t = lv[l][1];
        if ("bullet".equals(lv[l][0])) return ind + "• ";
        if (t == null) return ind;
        StringBuilder b = new StringBuilder(ind);
        for (int i = 0; i < t.length(); i++) {
            char ch = t.charAt(i);
            if (ch == '%' && i + 1 < t.length() && t.charAt(i + 1) >= '1' && t.charAt(i + 1) <= '9') {
                int k = t.charAt(++i) - '1'; String[] s = lv[k];
                if (s != null) b.append(num(toInt(s[2], 0) + Math.max(c[k], 1) - 1, s[0]));
            } else b.append(ch);
        }
        return b.length() > ind.length() ? b.append(' ').toString() : ind;
    }
    /** Relationship ids to part names (targets are relative to dir). */
    static Map<String, String> rels(String x, String dir) {
        HashMap<String, String> out = new HashMap<>();
        Matcher m = Pattern.compile("<(?:\\w+:)?Relationship\\b([^>]*)>").matcher(x);
        while (m.find()) {
            String id = attr(m.group(1), "Id"), t = attr(m.group(1), "Target");
            if (id != null && t != null && !"External".equals(attr(m.group(1), "TargetMode"))) out.put(id, path(t.startsWith("/") ? percent(t) : dir + percent(t)));
        }
        return out;
    }
    /** Slides in presentation order, each headed "— Slide n —". */
    static String pptx(Map<String, byte[]> z) throws IOException {
        String p = utf8(z.get("ppt/presentation.xml"));
        if (p.isEmpty()) throw new IOException("not a valid PowerPoint file");
        Map<String, String> rel = rels(utf8(z.get("ppt/_rels/presentation.xml.rels")), "ppt/");
        StringBuilder o = new StringBuilder(); int n = 0;
        Matcher s = Pattern.compile("<(?:\\w+:)?sldId\\b([^>]*)>").matcher(p);
        while (s.find()) {
            byte[] b = z.get(rel.get(attr(s.group(1), "r:id")));
            if (b != null) o.append(o.length() > 0 ? "\n\n" : "").append("— Slide ").append(++n).append(" —\n").append(ooxml(utf8(b), Map.of(), Map.of(), Map.of()));
        }
        return o.toString().replaceAll("\\n{3,}", "\n\n").trim();
    }

    // ---- Excel (.xlsx)

    private static final Pattern ROW = Pattern.compile("(?s)<(?:\\w+:)?row\\b([^>]*?)(?:/>|>(.*?)</(?:\\w+:)?row>)"),
            CELL = Pattern.compile("(?s)<(?:\\w+:)?c\\b([^>]*?)(?:/>|>(.*?)</(?:\\w+:)?c>)"),
            V = Pattern.compile("(?s)<(?:\\w+:)?v(?:\\s[^>]*[^/>])?>(.*?)</(?:\\w+:)?v>"),
            T = Pattern.compile("(?s)<(?:\\w+:)?t(?:\\s[^>]*[^/>])?>(.*?)</(?:\\w+:)?t>"),
            RPH = Pattern.compile("(?s)<(?:\\w+:)?rPh\\b.*?</(?:\\w+:)?rPh>"), XESC = Pattern.compile("_x([0-9A-Fa-f]{4})_"),
            WS = Pattern.compile("\\s*[\\r\\n\\t]+\\s*"),
            SI = Pattern.compile("(?s)<(?:\\w+:)?si\\b[^>]*?(?:/>|>(.*?)</(?:\\w+:)?si>)");

    /** Visible sheets in workbook order, each headed "— name —", rows as lines of tab-separated cells; dates as dates. */
    static String xlsx(Map<String, byte[]> z) throws IOException {
        String wb = utf8(z.get("xl/workbook.xml"));
        if (wb.isEmpty()) throw new IOException("not a valid Excel file");
        Map<String, String> rel = rels(utf8(z.get("xl/_rels/workbook.xml.rels")), "xl/");
        ArrayList<String> ss = new ArrayList<>();
        Matcher si = SI.matcher(utf8(z.get("xl/sharedStrings.xml")));
        while (si.find()) ss.add(si.group(1) == null ? "" : runs(si.group(1)));
        int[] kinds = dateStyles(utf8(z.get("xl/styles.xml")));
        boolean d1904 = Pattern.compile("date1904\\s*=\\s*[\"'](1|true)[\"']").matcher(wb).find();
        StringBuilder o = new StringBuilder();
        Matcher sh = Pattern.compile("<(?:\\w+:)?sheet\\b([^>]*)>").matcher(wb);
        while (sh.find()) {
            String a = sh.group(1), state = attr(a, "state");
            byte[] b = z.get(rel.get(attr(a, "r:id")));
            if (b == null || state != null && !state.equals("visible")) continue;
            o.append(o.length() > 0 ? "\n" : "").append("— ").append(attr(a, "name")).append(" —\n"); // rows end their lines
            Matcher r = ROW.matcher(utf8(b));
            for (int row = 0; r.find(); ) {
                int n = toInt(attr(r.group(1), "r"), row + 1), col = 0, last = 0;
                if (r.group(2) == null) continue;
                StringBuilder line = new StringBuilder();
                Matcher c = CELL.matcher(r.group(2));
                while (c.find()) {
                    String ref = attr(c.group(1), "r"), v = value(c.group(1), c.group(2), ss, kinds, d1904);
                    int cn = ref != null ? column(ref) : last + 1;
                    last = cn;
                    if (v.isEmpty()) continue;
                    line.append("\t".repeat(Math.max(0, Math.min(256, col == 0 ? cn - 1 : cn - col))))
                            .append(v.indexOf('\n') < 0 && v.indexOf('\r') < 0 && v.indexOf('\t') < 0 ? v : WS.matcher(v).replaceAll(" "));
                    col = cn;
                }
                if (line.length() == 0) continue;
                if (row > 0) o.append("\n".repeat(Math.max(0, Math.min(2, n - row - 1)))); // a gap of empty rows
                o.append(line).append('\n');
                row = n;
            }
        }
        return o.toString().replaceAll("[ \\t]+\\n", "\n").trim();
    }
    /** A cell's shown value: shared or inline text, TRUE/FALSE, errors, numbers (at most 15 significant digits) and dates. */
    static String value(String a, String body, List<String> ss, int[] kinds, boolean d1904) {
        if (body == null) return "";
        String t = attr(a, "t");
        if ("inlineStr".equals(t)) return runs(body);
        Matcher m = V.matcher(body);
        if (!m.find()) return "";
        String v = unescape(m.group(1));
        if ("s".equals(t)) { int i = toInt(v, -1); return i >= 0 && i < ss.size() ? ss.get(i) : ""; }
        if ("b".equals(t)) return v.trim().equals("1") ? "TRUE" : "FALSE";
        if (t != null && !t.equals("n")) return v; // str (a formula's text), e (an error such as #DIV/0!), d (an ISO date)
        int s = toInt(attr(a, "s"), 0), k = s >= 0 && s < kinds.length ? kinds[s] : 0;
        if (k == 0 && plain(v)) return v; // the common case, without BigDecimal
        try {
            BigDecimal d = new BigDecimal(v.trim());
            String w = k > 0 ? serial(d.doubleValue(), k, d1904) : null;
            if (w != null) return w;
            d = d.round(new MathContext(15)).stripTrailingZeros();
            double x = Math.abs(d.doubleValue());
            return x != 0 && (x >= 1e15 || x < 1e-9) ? d.toString() : d.toPlainString();
        } catch (NumberFormatException e) { return v; }
    }
    /** A decimal of at most 15 characters, as Excel writes most numbers: shown as stored. */
    static boolean plain(String v) {
        int n = v.length(), i = v.startsWith("-") ? 1 : 0, dots = 0;
        if (n == i || n - i > 15) return false;
        for (; i < n; i++) { char c = v.charAt(i); if (c == '.' ? ++dots > 1 : c < '0' || c > '9') return false; }
        return true;
    }
    /** The text of an Excel string item: its runs without phonetic guides, with _xHHHH_ escapes decoded. */
    static String runs(String x) {
        StringBuilder b = new StringBuilder();
        Matcher t = T.matcher(x.contains("rPh") ? RPH.matcher(x).replaceAll("") : x);
        while (t.find()) b.append(unescape(t.group(1)));
        if (b.indexOf("_x") < 0) return b.toString();
        Matcher e = XESC.matcher(b);
        StringBuilder o = new StringBuilder(); int last = 0;
        while (e.find()) { o.append(b, last, e.start()).append((char) Integer.parseInt(e.group(1), 16)); last = e.end(); }
        return o.append(b, last, b.length()).toString();
    }
    /** For each cell style (xf) of xl/styles.xml: 0 a number or text, 1 a date, 2 a time, 3 a date and time. */
    static int[] dateStyles(String x) {
        HashMap<Integer, String> custom = new HashMap<>();
        Matcher f = Pattern.compile("<(?:\\w+:)?numFmt\\b([^>]*)>").matcher(x);
        while (f.find()) custom.put(toInt(attr(f.group(1), "numFmtId"), -1), attr(f.group(1), "formatCode"));
        Matcher cx = Pattern.compile("(?s)<(?:\\w+:)?cellXfs\\b[^>]*>(.*?)</(?:\\w+:)?cellXfs>").matcher(x);
        if (!cx.find()) return new int[0];
        ArrayList<Integer> out = new ArrayList<>();
        Matcher xf = Pattern.compile("<(?:\\w+:)?xf\\b([^>]*)>").matcher(cx.group(1));
        while (xf.find()) {
            int id = toInt(attr(xf.group(1), "numFmtId"), 0);
            out.add(id >= 14 && id <= 17 || id >= 27 && id <= 31 || id == 36 || id >= 50 && id <= 58 ? 1
                    : id >= 18 && id <= 21 || id >= 32 && id <= 35 || id >= 45 && id <= 47 ? 2 : id == 22 ? 3 : dateKind(custom.get(id)));
        }
        return out.stream().mapToInt(Integer::intValue).toArray();
    }
    /** Whether a number format code shows a date (1), a time (2) or both (3): quoted text, [colours] and escapes don't count. */
    static int dateKind(String code) {
        if (code == null) return 0;
        String c = code.replaceAll("\"[^\"]*\"|\\[[^\\]]*\\]|\\\\.|[_*].", "").toLowerCase(Locale.ROOT);
        boolean d = c.matches("(?s).*[dy].*"), t = c.matches("(?s).*[hs].*");
        return d && t ? 3 : d ? 1 : t ? 2 : 0;
    }
    /** An Excel date serial as ISO text (kind 1 date, 2 time, 3 both), or null when out of range. */
    static String serial(double v, int kind, boolean d1904) {
        if (!(v >= 0 && v <= 2958466)) return null;
        long secs = Math.round(v * 86400), days = secs / 86400;
        secs %= 86400;
        // the 1900 system counts a 29 February 1900 that never was: serials from 61 on are one day ahead
        LocalDate d = (d1904 ? LocalDate.of(1904, 1, 1) : days < 60 ? LocalDate.of(1899, 12, 31) : LocalDate.of(1899, 12, 30)).plusDays(days);
        String t = two(secs / 3600) + ":" + two(secs / 60 % 60) + (secs % 60 == 0 ? "" : ":" + two(secs % 60));
        return kind == 1 ? d.toString() : kind == 2 ? t : d + " " + t;
    }
    static String two(long n) { return n < 10 ? "0" + n : String.valueOf(n); }
    /** "AB12" -> 28. */
    static int column(String ref) {
        int n = 0;
        for (int i = 0; i < ref.length() && Character.isLetter(ref.charAt(i)); i++) n = Math.min(n * 26 + Character.toUpperCase(ref.charAt(i)) - 'A' + 1, 1 << 20);
        return n;
    }

    // ---- OpenDocument (.odt, .ods, .odp)

    private static final Pattern TAG = Pattern.compile("<(/?)([\\w:.-]+)([^>]*?)(/?)>|([^<]+)");

    static String odf(Map<String, byte[]> z) throws IOException {
        byte[] c = z.get("content.xml");
        if (c == null) throw new IOException("not a valid OpenDocument file");
        HashMap<String, String[][]> st = new HashMap<>(listStyles(utf8(z.get("styles.xml"))));
        st.putAll(listStyles(utf8(c)));
        return odf(utf8(c), st);
    }
    static String odf(String x) { return odf(x, Map.of()); }
    /**
     * OpenDocument content: paragraphs and headings end lines; spaces (text:s), tabs and line breaks kept; list items
     * numbered or bulleted by their list style; table rows as lines of tab-separated cells (sheets headed "— name —",
     * slides "— Slide n —"); notes shown in place as [1: text]. Comments, deleted text and speaker notes are left out.
     */
    static String odf(String x, Map<String, String[][]> styles) {
        StringBuilder o = new StringBuilder();
        int depth = 0, cell = 0, note = 0, skip = 0, noteAt = 0, rowAt = 0, cellAt = 0, slide = 0, tables = 0;
        boolean sheets = false; String pending = null, rowRep = null, cellRep = null, cellVal = null;
        ArrayList<Object[]> lists = new ArrayList<>(); HashMap<String, int[]> ended = new HashMap<>();
        Matcher m = TAG.matcher(x);
        while (m.find()) {
            if (m.group(5) != null) { if (depth > 0 && skip == 0) o.append(unescape(m.group(5))); continue; }
            String tag = m.group(2), a = m.group(3);
            boolean close = !m.group(1).isEmpty(), empty = !m.group(4).isEmpty(), soft = cell > 0 || note > 0;
            switch (tag) {
                case "office:annotation": case "text:tracked-changes": case "presentation:notes": case "svg:desc": case "svg:title":
                    if (!empty) skip += close ? -1 : 1;
                    continue;
                default:
            }
            if (skip > 0) continue;
            switch (tag) {
                case "text:p": case "text:h":
                    if (close) depth--;
                    else { if (pending != null) { o.append(pending); pending = null; } if (!empty) depth++; }
                    if (close || empty) o.append(soft ? ' ' : '\n');
                    break;
                case "text:tab": if (depth > 0 && !close) o.append('\t'); break;
                case "text:line-break": if (depth > 0 && !close) o.append(soft ? ' ' : '\n'); break;
                case "text:s": if (depth > 0 && !close) o.append(" ".repeat(Math.max(0, Math.min(toInt(attr(a, "text:c"), 1), 1000)))); break;
                case "text:list":
                    if (close) {
                        if (lists.isEmpty()) break;
                        Object[] f = lists.remove(lists.size() - 1);
                        ended.put("style " + f[0], (int[]) f[1]);
                        if (f[2] != null) ended.put((String) f[2], (int[]) f[1]);
                    } else if (!empty) { // a list takes its parent's style unless it names one; it may carry on another list's numbering
                        String s = attr(a, "text:style-name"), cont = attr(a, "text:continue-list");
                        if (s == null && !lists.isEmpty()) s = (String) lists.get(lists.size() - 1)[0];
                        int[] prev = cont != null ? ended.get(cont) : "true".equals(attr(a, "text:continue-numbering")) ? ended.get("style " + s) : null;
                        lists.add(new Object[]{s, prev != null ? prev.clone() : new int[2], attr(a, "xml:id")});
                    }
                    break;
                case "text:list-item": case "text:list-header":
                    pending = close || empty ? null : olabel(lists, styles, attr(a, "text:start-value"), tag.equals("text:list-header"));
                    break;
                case "text:note":
                    if (close) { note--; String b = o.substring(Math.min(noteAt, o.length())).strip().replaceAll("\\s+", " "); o.setLength(Math.min(noteAt, o.length())); o.append(b).append(']'); }
                    else if (!empty) { note++; o.append('['); noteAt = o.length(); }
                    break;
                case "text:note-citation": if (close) { o.append(": "); noteAt = o.length(); } break;
                case "office:spreadsheet": sheets = !close; break;
                case "draw:page": if (!close) o.append(o.length() > 0 ? "\n" : "").append("— Slide ").append(++slide).append(" —\n"); break;
                case "table:table":
                    if (close) tables--;
                    else if (!empty) { if (sheets && tables == 0) o.append(o.length() > 0 ? "\n" : "").append("— ").append(attr(a, "table:name")).append(" —\n"); tables++; }
                    break;
                case "table:table-row":
                    if (!close) { rowAt = o.length(); rowRep = attr(a, "table:number-rows-repeated"); }
                    if (close || empty) {
                        trimEnd(o, "\t ");
                        String t = o.substring(Math.min(rowAt, o.length()));
                        o.append('\n');
                        if (!t.isEmpty()) for (int k = Math.min(toInt(rowRep, 1), 1000); k > 1; k--) o.append(t).append('\n');
                    }
                    break;
                case "table:table-cell": case "table:covered-table-cell":
                    if (!close) {
                        cellAt = o.length(); cellRep = attr(a, "table:number-columns-repeated");
                        cellVal = first(attr(a, "office:string-value"), attr(a, "office:date-value"), attr(a, "office:time-value"), attr(a, "office:boolean-value"), attr(a, "office:value"));
                        if (!empty) cell++;
                    }
                    if (close || empty) {
                        if (close) cell--;
                        trimEnd(o, " ");
                        String t = o.substring(Math.min(cellAt, o.length()));
                        if (t.isEmpty() && cellVal != null) { o.append(cellVal); t = cellVal; } // a cell without shown text
                        int r = Math.max(1, Math.min(toInt(cellRep, 1), 1024));
                        if (t.isEmpty()) o.append("\t".repeat(r));
                        else { for (int k = 1; k < Math.min(r, 100); k++) o.append('\t').append(t); o.append('\t'); }
                    }
                    break;
                default:
            }
        }
        return o.toString().replaceAll("[ \\t]+\\n", "\n").replaceAll("\\n{4,}", "\n\n\n").trim();
    }
    /** OpenDocument list styles: for each name, per level {n|b, number format, prefix, suffix, start, levels shown, bullet}. */
    static Map<String, String[][]> listStyles(String x) {
        HashMap<String, String[][]> out = new HashMap<>();
        Matcher m = Pattern.compile("(?s)<text:list-style\\b([^>]*[^/])>(.*?)</text:list-style>").matcher(x);
        while (m.find()) {
            String[][] lv = new String[10][];
            Matcher l = Pattern.compile("<text:list-level-style-(number|bullet|image)\\b([^>]*)>").matcher(m.group(2));
            while (l.find()) {
                String a = l.group(2); int k = toInt(attr(a, "text:level"), 0) - 1;
                if (k >= 0 && k < 10) lv[k] = l.group(1).equals("number")
                        ? new String[]{"n", attr(a, "style:num-format"), attr(a, "style:num-prefix"), attr(a, "style:num-suffix"), attr(a, "text:start-value"), attr(a, "text:display-levels"), null}
                        : new String[]{"b", null, null, null, null, null, attr(a, "text:bullet-char")};
            }
            out.put(attr(m.group(1), "style:name"), lv);
        }
        return out;
    }
    /** The label of the next item of the innermost list ("2. ", "1.3) ", "• "); a header item gets none. */
    static String olabel(List<Object[]> lists, Map<String, String[][]> styles, String startValue, boolean header) {
        int lv = lists.size();
        if (lv == 0) return "";
        String ind = "  ".repeat(lv - 1);
        if (header) return ind;
        Object[] f = lists.get(lv - 1); String[][] st = styles.get((String) f[0]); String[] s = st == null ? null : st[Math.min(lv, 10) - 1];
        int[] c = (int[]) f[1]; // {number, any item yet}
        c[0] = startValue != null ? toInt(startValue, 1) : c[1] == 0 ? toInt(s == null ? null : s[4], 1) : c[0] + 1;
        c[1] = 1;
        if (s == null || s[0].equals("b")) {
            String b = s == null ? null : s[6]; // private-use bullets come from symbol fonts the reader doesn't have
            return ind + (b == null || b.isEmpty() || b.charAt(0) >= '\uE000' && b.charAt(0) <= '\uF8FF' ? "•" : b) + " ";
        }
        StringBuilder b = new StringBuilder(ind).append(s[2] == null ? "" : s[2]);
        int show = Math.max(1, Math.min(lv, toInt(s[5], 1)));
        for (int k = lv - show; k < lv; k++) {
            String[] sk = st[Math.min(k, 9)]; int[] ck = (int[]) lists.get(k)[1];
            if (k > lv - show) b.append('.');
            b.append(num(ck[1] == 0 ? 1 : ck[0], sk == null || sk[0].equals("b") ? "1" : sk[1]));
        }
        return b.append(s[3] == null ? "" : s[3]).append(' ').toString();
    }

    // ---- RTF

    /** RTF: text and paragraph breaks; table rows as lines of tab-separated cells; fonts, styles, pictures and other hidden groups skipped. */
    static String rtf(String s) {
        StringBuilder o = new StringBuilder(); ByteArrayOutputStream hex = new ByteArrayOutputStream();
        Charset cs = WIN;
        int depth = 0, skip = -1, uc = 1, drop = 0, n = s.length(), note = -1, noteAt = 0, fn = 0;
        for (int i = 0; i < n; i++) {
            char c = s.charAt(i);
            if (c == '\r' || c == '\n') continue;
            if (hex.size() > 0 && !(c == '\\' && i + 1 < n && s.charAt(i + 1) == '\'')) { o.append(new String(hex.toByteArray(), cs)); hex.reset(); } // multi-byte code pages
            if (c == '{') { depth++; continue; }
            if (c == '}') {
                if (depth == skip) skip = -1;
                if (depth == note) { String b = o.substring(Math.min(noteAt, o.length())).strip().replaceAll("\\s+", " "); o.setLength(Math.min(noteAt, o.length())); o.append(b).append(']'); note = -1; }
                depth--; drop = 0; continue;
            }
            if (c != '\\') { if (skip < 0) { if (drop > 0) drop--; else o.append(c); } continue; }
            if (i + 1 >= n) break;
            char d = s.charAt(i + 1);
            if (d == '\\' || d == '{' || d == '}') { if (skip < 0) { if (drop > 0) drop--; else o.append(d); } i++; continue; }
            if (d == '\'') { // \'hh: a byte in the document's code page
                if (i + 3 < n && skip < 0) try { int v = Integer.parseInt(s.substring(i + 2, i + 4), 16); if (drop > 0) drop--; else hex.write(v); } catch (NumberFormatException ignored) { }
                i += 3; continue;
            }
            if (d == '*') { if (skip < 0) skip = depth; i++; continue; }
            if (!Character.isLetter(d)) { if (skip < 0 && d == '~') o.append('\u00a0'); else if (skip < 0 && d == '_') o.append('-'); i++; continue; }
            int j = i + 1; while (j < n && Character.isLetter(s.charAt(j))) j++;
            String w = s.substring(i + 1, j); int k = j; if (k < n && s.charAt(k) == '-') k++;
            int ds = k; while (k < n && Character.isDigit(s.charAt(k))) k++;
            Integer p = null; if (k > ds) try { p = Integer.parseInt(s.substring(j, k)); } catch (NumberFormatException ignored) { }
            if (k < n && s.charAt(k) == ' ') k++; // the delimiting space belongs to the control word
            i = k - 1;
            if (w.equals("bin") && p != null && p > 0) i = (int) Math.min(n, (long) k + p) - 1; // raw binary data
            if (w.equals("footnote") && note < 0 && (skip < 0 || skip == depth)) { skip = -1; note = depth; o.append('[').append(++fn).append(": "); noteAt = o.length(); continue; }
            if (skip >= 0) continue;
            switch (w) {
                case "par": case "line": case "sect": case "page": o.append(note >= 0 ? ' ' : '\n'); break;
                case "tab": o.append('\t'); break;
                case "cell": case "nestcell": trimEnd(o, "\n "); o.append('\t'); break;
                case "row": case "nestrow": trimEnd(o, "\t "); o.append('\n'); break;
                case "ansicpg": if (p != null) cs = codePage(p); break;
                case "uc": if (p != null) uc = Math.max(0, p); break;
                case "u": if (p != null) { o.append((char) (p < 0 ? p + 65536 : p)); drop = uc; } break;
                case "emdash": o.append('\u2014'); break;
                case "endash": o.append('\u2013'); break;
                case "bullet": o.append('\u2022'); break;
                case "lquote": o.append('\u2018'); break;
                case "rquote": o.append('\u2019'); break;
                case "ldblquote": o.append('\u201c'); break;
                case "rdblquote": o.append('\u201d'); break;
                case "fonttbl": case "colortbl": case "stylesheet": case "info": case "pict": case "header": case "footer": case "headerl": case "headerr":
                case "footerl": case "footerr": case "listtable": case "listoverridetable": case "rsidtbl": case "generator": case "xmlnstbl": case "themedata":
                case "colorschememapping": case "datastore": case "latentstyles": case "object": case "fldinst":
                    skip = depth; break;
                default: break;
            }
        }
        if (hex.size() > 0) o.append(new String(hex.toByteArray(), cs));
        return o.toString().replaceAll("[ \\t]+\\n", "\n").trim();
    }
    /** The charset of a Windows code page number (\ansicpgN); windows-1252 when unknown. */
    static Charset codePage(int p) {
        for (String nm : new String[]{p == 65001 ? "UTF-8" : "windows-" + p, "x-windows-" + p, "cp" + p,
                p == 932 ? "Shift_JIS" : p == 936 ? "GBK" : p == 949 ? "EUC-KR" : p == 950 ? "Big5" : "windows-1252"})
            try { return Charset.forName(nm); } catch (RuntimeException ignored) { }
        return WIN;
    }

    // ---- old Word (.doc)

    /** Old Word documents (Word 97 to 2003): the main text through the piece table; fields show their results. */
    static String doc(byte[] f) throws IOException {
        Map<String, byte[]> st = cfb(f);
        byte[] w = st.get("WordDocument");
        if (w == null) throw new IOException(st.containsKey("EncryptedPackage") ? "this file is password-protected" : "not a Word document");
        ByteBuffer b = ByteBuffer.wrap(w).order(ByteOrder.LITTLE_ENDIAN);
        if (w.length < 0x1AA || (b.getShort(0) & 0xffff) != 0xA5EC) throw new IOException("not a Word document");
        int flags = b.getShort(0x0A) & 0xffff;
        if ((flags & 0x0100) != 0) throw new IOException("this file is password-protected");
        if ((b.getShort(2) & 0xffff) < 0xC0) throw new IOException("this Word file is too old (Word 95 or earlier)");
        byte[] t = st.get((flags & 0x0200) != 0 ? "1Table" : "0Table");
        int ccp = b.getInt(0x4C), ftn = Math.max(0, b.getInt(0x50)), clx = b.getInt(0x1A2), len = b.getInt(0x1A6);
        IOException bad = new IOException("the file is damaged");
        if (t == null || ccp < 0 || (long) ccp + ftn > w.length || clx < 0 || len <= 0 || (long) clx + len > t.length) throw bad;
        ByteBuffer c = ByteBuffer.wrap(t).order(ByteOrder.LITTLE_ENDIAN);
        int i = clx, end = clx + len;
        while (i + 3 <= end && t[i] == 1) i += 3 + (c.getShort(i + 1) & 0xffff); // property changes before the piece table
        if (i + 5 > end || t[i] != 2) throw bad;
        int lcb = c.getInt(i + 1), p = i + 5, pieces = (lcb - 4) / 12;
        if (pieces <= 0 || (long) p + lcb > t.length) throw bad;
        StringBuilder raw = new StringBuilder();
        for (int k = 0; k < pieces; k++) {
            int cp0 = c.getInt(p + 4 * k), n = Math.min(c.getInt(p + 4 * k + 4), ccp + ftn) - cp0, fc = c.getInt(p + 4 * (pieces + 1) + 8 * k + 2);
            n = Math.min(n, ccp + ftn - raw.length());
            if (n <= 0) continue;
            boolean ansi = (fc & 0x40000000) != 0; // one byte per character (windows-1252) instead of UTF-16
            fc &= 0x3FFFFFFF;
            if (ansi) { fc /= 2; if ((long) fc + n > w.length) throw bad; raw.append(new String(w, fc, n, WIN)); }
            else { if ((long) fc + 2L * n > w.length) throw bad; raw.append(new String(w, fc, 2 * n, StandardCharsets.UTF_16LE)); }
        }
        // footnotes: where each is cited in the main text (PlcffndRef) and where its text lies in the footnote text (PlcffndTxt)
        int[] refs = plc(t, b.getInt(0xAA), b.getInt(0xAE), 2), txt = plc(t, b.getInt(0xB2), b.getInt(0xB6), 0);
        HashMap<Integer, String> notes = new HashMap<>();
        for (int k = 0; k + 1 < refs.length && k + 1 < txt.length; k++) {
            long a = (long) ccp + txt[k], z = Math.min((long) ccp + txt[k + 1], raw.length());
            if (a >= ccp && a < z) notes.put(refs[k], (notes.size() + 1) + ": " + docText(raw.subSequence((int) a, (int) z), (int) (z - a), Map.of()).replaceAll("\\s+", " ").trim());
        }
        return docText(raw, Math.min(ccp, raw.length()), notes);
    }
    /** The characters of Word's text: fields show their results, cells are tab-separated, cited footnotes come in place. */
    static String docText(CharSequence raw, int n, Map<Integer, String> notes) {
        StringBuilder o = new StringBuilder(); ArrayDeque<Boolean> field = new ArrayDeque<>(); // true while in a field's code
        int codes = 0; // fields whose code (not result) is being read
        for (int k = 0; k < n; k++) {
            char ch = raw.charAt(k);
            if (ch == 0x13) { field.push(true); codes++; continue; }
            if (ch == 0x14) { if (!field.isEmpty() && field.peek()) { field.pop(); field.push(false); codes--; } continue; }
            if (ch == 0x15) { if (!field.isEmpty() && field.pop()) codes--; continue; }
            if (codes > 0) continue;
            switch (ch) {
                case '\r': case 0x0B: case 0x0C: case 0x0E: o.append('\n'); break; // paragraph, line, page or section, column
                case 0x07: if (k > 0 && raw.charAt(k - 1) == 0x07) { trimEnd(o, "\t"); o.append('\n'); } else o.append('\t'); break; // a cell ends; a second mark ends the row
                case 0x1E: o.append('-'); break; // non-breaking hyphen
                case 0x02: if (notes.containsKey(k)) o.append('[').append(notes.get(k)).append(']'); break; // a footnote mark
                default: if (ch >= ' ' || ch == '\t') o.append(ch); // pictures, objects and note marks are control characters
            }
        }
        return o.toString().replaceAll("[ \\t]+\\n", "\n").trim();
    }
    /** The CPs of a PLC (count + 1 positions, then count data items of size bytes); empty when absent. */
    static int[] plc(byte[] t, int fc, int lcb, int size) {
        if (fc < 0 || lcb < 8 || (long) fc + lcb > t.length) return new int[0];
        int n = (lcb - 4) / (4 + size); int[] r = new int[n + 1];
        ByteBuffer.wrap(t, fc, lcb).slice().order(ByteOrder.LITTLE_ENDIAN).asIntBuffer().get(r);
        return r;
    }
    /** The streams at the top level of a Compound File (the container of old Office files), by name. */
    static Map<String, byte[]> cfb(byte[] f) throws IOException {
        ByteBuffer b = ByteBuffer.wrap(f).order(ByteOrder.LITTLE_ENDIAN);
        IOException bad = new IOException("the file is damaged");
        if (f.length < 512 || b.getLong(0) != OLE) throw new IOException("not a valid Office file");
        int shift = b.getShort(0x1E), nFat = b.getInt(0x2C), cutoff = b.getInt(0x38), ss = shift == 9 || shift == 12 ? 1 << shift : 0, per = ss / 4;
        if (ss == 0 || nFat < 0 || nFat > f.length / ss + 1) throw bad;
        int[] fatSecs = new int[nFat]; int got = 0;
        for (int k = 0; k < 109 && got < nFat; k++) fatSecs[got++] = b.getInt(0x4C + 4 * k);
        for (int d = b.getInt(0x44), guard = 0; d >= 0 && got < nFat && guard++ <= nFat; ) { // the rest of the sector list
            int off = sector(d, ss, f);
            for (int k = 0; k < per - 1 && got < nFat; k++) fatSecs[got++] = b.getInt(off + 4 * k);
            d = b.getInt(off + ss - 4);
        }
        int[] fat = new int[got * per];
        for (int k = 0; k < got; k++) { int off = sector(fatSecs[k], ss, f); for (int j = 0; j < per; j++) fat[k * per + j] = b.getInt(off + 4 * j); }
        byte[] dir = chain(f, fat, b.getInt(0x30), ss, ss, -1);
        if (dir.length < 128) throw bad;
        ByteBuffer d = ByteBuffer.wrap(dir).order(ByteOrder.LITTLE_ENDIAN);
        byte[] mini = chain(f, fat, d.getInt(0x74), ss, ss, size(d, 0, ss));
        byte[] mf = chain(f, fat, b.getInt(0x3C), ss, ss, -1);
        int[] mfat = new int[mf.length / 4];
        ByteBuffer.wrap(mf).order(ByteOrder.LITTLE_ENDIAN).asIntBuffer().get(mfat);
        HashMap<String, byte[]> out = new HashMap<>();
        ArrayDeque<Integer> todo = new ArrayDeque<>(List.of(d.getInt(0x4C))); // the root's children: a tree of siblings
        for (int guard = 0; !todo.isEmpty() && guard < 100000; guard++) {
            int id = todo.pop(), e = id * 128;
            if (id < 0 || e + 128 > dir.length) continue;
            todo.push(d.getInt(e + 0x44)); todo.push(d.getInt(e + 0x48));
            int nl = d.getShort(e + 0x40);
            if (dir[e + 0x42] != 2 || nl < 2 || nl > 64) continue; // streams only
            long size = size(d, e, ss);
            if (size > CAP) throw new IOException("the file is too large to open here");
            int start = d.getInt(e + 0x74);
            out.put(new String(dir, e, nl - 2, StandardCharsets.UTF_16LE), size < cutoff ? chain(mini, mfat, start, 64, 0, size) : chain(f, fat, start, ss, ss, size));
        }
        return out;
    }
    static int sector(int s, int ss, byte[] f) throws IOException {
        long off = (long) (s + 1) * ss;
        if (s < 0 || off + ss > f.length) throw new IOException("the file is damaged");
        return (int) off;
    }
    static long size(ByteBuffer d, int e, int ss) { return ss == 512 ? d.getInt(e + 0x78) & 0xffffffffL : d.getLong(e + 0x78); }
    /** The bytes of a sector chain: next holds each sector's successor; size < 0 reads to the chain's end. */
    static byte[] chain(byte[] src, int[] next, int start, int unit, int base, long size) throws IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        for (int s = start, k = 0; s >= 0 && s < next.length && (size < 0 || o.size() < size); s = next[s]) {
            if (++k > next.length) throw new IOException("the file is damaged");
            long off = base + (long) s * unit;
            if (off >= src.length) break;
            o.write(src, (int) off, (int) Math.min(unit, src.length - off));
        }
        byte[] r = o.toByteArray();
        return size >= 0 && r.length > size ? Arrays.copyOf(r, (int) size) : r;
    }

    // ---- EPUB

    /**
     * The XHTML of an EPUB's chapters in reading order (container.xml, then the package's spine). Throws for a
     * DRM-protected book. Books without a usable spine fall back to their XHTML files in name order.
     */
    static List<String> epub(Map<String, byte[]> z) throws IOException {
        String enc = utf8(z.get("META-INF/encryption.xml"));
        if (Pattern.compile("(?i)URI\\s*=\\s*[\"'][^\"']+\\.(x?html?|xht)[\"']").matcher(enc).find())
            throw new IOException("this e-book is DRM-protected (locked to another app), so it can't be opened here");
        String c = utf8(z.get("META-INF/container.xml"));
        Matcher r = Pattern.compile("<rootfile\\b([^>]*)>").matcher(c);
        String opf = r.find() ? attr(r.group(1), "full-path") : null;
        ArrayList<String> out = new ArrayList<>();
        if (opf != null && z.containsKey(opf)) {
            String o = utf8(z.get(opf)), dir = opf.contains("/") ? opf.substring(0, opf.lastIndexOf('/') + 1) : "";
            HashMap<String, String> items = new HashMap<>();
            Matcher it = Pattern.compile("<(?:\\w+:)?item\\b([^>]*)>").matcher(o);
            while (it.find()) { String id = attr(it.group(1), "id"), href = attr(it.group(1), "href"); if (id != null && href != null) items.put(id, href); }
            Matcher sp = Pattern.compile("<(?:\\w+:)?itemref\\b([^>]*)>").matcher(o);
            while (sp.find()) {
                String href = items.get(attr(sp.group(1), "idref"));
                if (href == null) continue;
                int h = href.indexOf('#'); if (h >= 0) href = href.substring(0, h);
                byte[] b = z.get(path(dir + percent(href)));
                if (b != null) out.add(utf8(b));
            }
        }
        if (out.isEmpty()) z.keySet().stream().filter(k -> k.matches("(?i).+\\.(x?html?|xht)$")).sorted().forEach(k -> out.add(utf8(z.get(k))));
        if (out.isEmpty()) throw new IOException("no chapters found in this e-book");
        return out;
    }
    private static final Pattern LIST = Pattern.compile("(?i)<(/?)(ol|ul|li)\\b([^>]*)>");
    /**
     * A chapter's XHTML made ready for Android's HTML reader: no head, styles, scripts or pictures; table rows on their
     * own lines with tab-separated cells; numbered-list items numbered (the reader would give them bullets).
     */
    static String html(String x) {
        x = x.replaceAll("(?is)<head\\b.*?</head>|<style\\b.*?</style>|<script\\b.*?</script>|<svg\\b.*?</svg>|<img\\b[^>]*>", "")
                .replaceAll("(?i)(<li\\b[^>]*>)\\s*<p\\b[^>]*>", "$1").replaceAll("(?i)</p>\\s*(</li\\s*>)", "$1")
                .replaceAll("(?i)\\s*(</t[dh]\\s*>)\\s*", "\t$1").replaceAll("(?i)\\s*</tr\\s*>", "<br/>");
        StringBuilder o = new StringBuilder(); ArrayList<Object[]> lists = new ArrayList<>(); ArrayDeque<Boolean> items = new ArrayDeque<>();
        Matcher m = LIST.matcher(x); int last = 0;
        while (m.find()) {
            o.append(x, last, m.start()); last = m.end();
            String t = m.group(2).toLowerCase(Locale.ROOT), a = m.group(3); boolean close = !m.group(1).isEmpty();
            if (!t.equals("li")) {
                if (close) { if (!lists.isEmpty()) lists.remove(lists.size() - 1); }
                else if (!a.endsWith("/")) lists.add(new Object[]{t.equals("ol"), attr(a, "type"), new int[]{toInt(attr(a, "start"), 1) - 1}});
                o.append(m.group());
            } else if (close) o.append(!items.isEmpty() && items.pop() ? "</p>" : m.group());
            else {
                Object[] f = lists.isEmpty() ? null : lists.get(lists.size() - 1);
                if (f == null || !(Boolean) f[0]) { items.push(false); o.append(m.group()); continue; }
                int[] c = (int[]) f[2];
                c[0] = toInt(attr(a, "value"), c[0] + 1);
                items.push(true); o.append("<p>").append(num(c[0], (String) f[1])).append(". ");
            }
        }
        return o.append(x, last, x.length()).toString();
    }
    /** %xx escapes of a URL path (UTF-8); "+" stays a plus. */
    static String percent(String s) {
        if (s.indexOf('%') < 0) return s;
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '%' && i + 2 < s.length()) try { o.write(Integer.parseInt(s.substring(i + 1, i + 3), 16)); i += 2; continue; } catch (NumberFormatException ignored) { }
            o.writeBytes(String.valueOf(c).getBytes(StandardCharsets.UTF_8));
        }
        return o.toString(StandardCharsets.UTF_8);
    }
    /** "a/b/../c/./d" -> "a/c/d". */
    static String path(String p) {
        ArrayList<String> parts = new ArrayList<>();
        for (String x : p.split("/")) { if (x.isEmpty() || x.equals(".")) continue; if (x.equals("..")) { if (!parts.isEmpty()) parts.remove(parts.size() - 1); } else parts.add(x); }
        return String.join("/", parts);
    }
}
