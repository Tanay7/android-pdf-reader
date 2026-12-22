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
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Text out of documents for the read-only document view: Word, Excel and PowerPoint (current and 97-2003 files),
 * OpenDocument, RTF, e-mail (.eml, Outlook .msg), saved web pages (.mht) and web pages, and e-books (EPUB, FictionBook,
 * Kindle and Palm books without DRM). Pure Java (no Android types), unit-tested on files made by office programs.
 * Lists keep their numbers and bullets, table rows become lines of tab-separated cells, and footnotes show as "[1: text]"
 * where they are cited. ZIP-based files are read in one pass, keeping only the parts needed.
 */
final class Docs {
    private Docs() { }
    /** Most bytes read from one document: a ZIP bomb or a giant file stops there. */
    static final int CAP = 64 << 20;
    static final long OLE = 0xE11AB1A1E011CFD0L; // the first 8 bytes of an old Office file, little-endian
    static final Charset WIN = Charset.forName("windows-1252");

    /** What a file is from its first bytes: pdf, picture, media, zip, gzip, ole (old Office or Outlook), rtf, mobi, text or binary. */
    static String sniff(byte[] h, int n) {
        if (n >= 5 && at(h, n, 0, "%PDF-")) return "pdf";
        if (n >= 8 && ByteBuffer.wrap(h, 0, 8).order(ByteOrder.LITTLE_ENDIAN).getLong() == OLE) return "ole";
        if (n >= 4 && h[0] == 'P' && h[1] == 'K' && (h[2] == 3 || h[2] == 5 || h[2] == 7)) return "zip";
        if (n >= 2 && (h[0] & 0xff) == 0x1F && (h[1] & 0xff) == 0x8B) return "gzip";
        if (at(h, n, 0, "{\\rtf")) return "rtf";
        if (at(h, n, 60, "BOOKMOBI") || at(h, n, 60, "TEXtREAd")) return "mobi";
        if (n >= 3 && (h[0] & 0xff) == 0xFF && (h[1] & 0xff) == 0xD8 && (h[2] & 0xff) == 0xFF || at(h, n, 0, "\u0089PNG\r\n") || at(h, n, 0, "GIF8")
                || at(h, n, 0, "RIFF") && at(h, n, 8, "WEBP") || n >= 4 && h[0] == 0 && h[1] == 0 && (h[2] == 1 || h[2] == 2) && h[3] == 0 && n > 6 && h[5] == 0
                || at(h, n, 0, "BM") && n >= 18 && List.of(12, 40, 52, 56, 64, 108, 124).contains(ByteBuffer.wrap(h, 14, 4).order(ByteOrder.LITTLE_ENDIAN).getInt())) return "picture";
        if (at(h, n, 4, "ftyp")) return n >= 12 && new String(h, 8, 4, StandardCharsets.ISO_8859_1).matches("hei[cxms]|hev[cx]|mif1|msf1|avif|avis") ? "picture" : "media";
        if (at(h, n, 0, "RIFF") && (at(h, n, 8, "WAVE") || at(h, n, 8, "AVI ")) || at(h, n, 0, "OggS") || at(h, n, 0, "fLaC") || at(h, n, 0, "ID3") || at(h, n, 0, "#!AMR")
                || at(h, n, 0, "MThd") || n >= 4 && (h[0] & 0xff) == 0x1A && (h[1] & 0xff) == 0x45 && (h[2] & 0xff) == 0xDF && (h[3] & 0xff) == 0xA3) return "media";
        if (n >= 2 && ((h[0] & 0xff) == 0xFE && (h[1] & 0xff) == 0xFF || (h[0] & 0xff) == 0xFF && (h[1] & 0xff) == 0xFE)) return "text"; // UTF-16 with a BOM
        int ctl = 0;
        for (int i = 0; i < n; i++) { int c = h[i] & 0xff; if (c == 0) return "binary"; if (c < 0x20 && c != '\t' && c != '\n' && c != '\r' && c != '\f' && c != 0x1B) ctl++; }
        return ctl * 20 > n ? "binary" : "text"; // text has hardly any control characters
    }
    static boolean at(byte[] h, int n, int i, String s) {
        if (i + s.length() > n) return false;
        for (int k = 0; k < s.length(); k++) if ((h[i + k] & 0xff) != s.charAt(k)) return false;
        return true;
    }
    /**
     * The document a ZIP holds, from the local headers in its first bytes: epub, odt, ods or odp (the "mimetype" entry,
     * which comes first), docx, xlsx or pptx (the main part's usual name), fbz (a book first); null for any other
     * archive, or when these bytes don't say.
     */
    static String zipKind(byte[] h, int n) {
        for (int p = 0; p <= n - 30; p++) {
            if (h[p] != 'P' || h[p + 1] != 'K' || h[p + 2] != 3 || h[p + 3] != 4) continue;
            int len = u16(h, p + 26), d = p + 30 + len + u16(h, p + 28);
            if (p + 30 + len > n) break;
            String name = new String(h, p + 30, len, StandardCharsets.ISO_8859_1);
            if (p == 0 && name.equals("mimetype") && u16(h, 8) == 0) { // stored, so its text follows the header
                String m = d < n ? new String(h, d, Math.min(n - d, 80), StandardCharsets.ISO_8859_1) : "";
                if (m.startsWith("application/epub+zip")) return "epub";
                for (String[] k : new String[][]{{"oasis.opendocument.text", "odt"}, {"oasis.opendocument.graphics", "odt"}, {"sun.xml.writer", "odt"}, {"sun.xml.draw", "odt"},
                        {"oasis.opendocument.spreadsheet", "ods"}, {"sun.xml.calc", "ods"}, {"oasis.opendocument.presentation", "odp"}, {"sun.xml.impress", "odp"}})
                    if (m.startsWith("application/vnd." + k[0])) return k[1];
                return null;
            }
            if (p == 0 && name.toLowerCase(Locale.ROOT).endsWith(".fb2")) return "fbz";
            switch (usual(name)) { case "word/document.xml": return "docx"; case "xl/workbook.xml": return "xlsx"; case "ppt/presentation.xml": return "pptx"; default: }
            p += 29 + len; // on past this header's name
        }
        return null;
    }
    /** Whether the start of a file looks like a web page (Office's "save as web page", spreadsheets exported as HTML tables). */
    static boolean web(byte[] h) { String s = new String(h, StandardCharsets.ISO_8859_1).toLowerCase(Locale.ROOT); return s.contains("<html") || s.contains("<table") || s.contains("<!doctype html"); }

    /**
     * The kind of document these bytes really are, from the first bytes and the extension: ole (old Word, Excel,
     * PowerPoint or Outlook), docx, xlsx, pptx, odt, ods, odp, fodf (flat OpenDocument), rtf, epub, html, mht, eml,
     * fb2, fbz, mobi or txt. Attachments often carry the wrong extension.
     */
    static String kind(BufferedInputStream in, String ext) throws IOException {
        in.mark(4096); byte[] h = in.readNBytes(2048); in.reset();
        String s = sniff(h, h.length);
        if (s.equals("ole") || s.equals("rtf") || s.equals("mobi")) return s;
        boolean zip = s.equals("zip");
        if (zip) { in.mark(1 << 16); byte[] z = in.readNBytes(1 << 16); in.reset(); String k = zipKind(z, z.length); if (k != null) return k; }
        if (List.of("doc", "dot", "xls", "xlt").contains(ext) && h.length > 8) { // from before Office kept its files in compound ones: not text
            int m = u16(h, 0), l = u16(h, 2);
            if (ext.startsWith("d") ? m == 0xA59B || m == 0xA5DB || m == 0xA5DC : (m == 0x0009 || m == 0x0209 || m == 0x0409) && l >= 4 && l <= 16)
                throw new IOException(ext.startsWith("d") ? "this Word file is too old (Word 95 or earlier)" : "this Excel file is too old (Excel 4 or earlier)");
        }
        switch (ext) {
            case "doc": case "dot": case "rtf": return zip ? "docx" : web(h) ? "html" : ext.equals("rtf") ? "rtf" : "txt";
            case "xls": case "xlt": return zip ? "xlsx" : web(h) ? "html" : "txt"; // "Excel" exports from web sites are often HTML or tab-separated text
            case "ppt": case "pps": case "pot": return zip ? "pptx" : web(h) ? "html" : "txt";
            case "msg": return mimeLike(h) ? "eml" : "txt";
            case "docm": case "dotx": case "dotm": return "docx";
            case "xlsm": case "xltx": case "xltm": return "xlsx";
            case "pptm": case "ppsx": case "ppsm": case "potx": case "potm": return "pptx";
            case "ott": case "odg": case "otg": case "sxw": case "stw": case "sxd": return "odt";
            case "ots": case "sxc": case "stc": return "ods";
            case "otp": case "sxi": case "sti": return "odp";
            case "fodt": case "fods": case "fodp": case "fodg": return "fodf";
            case "htm": case "html": case "xhtml": case "xht": case "shtml": return "html";
            case "mht": case "mhtml": case "mhtm": return "mht";
            case "eml": case "mim": return "eml";
            case "fb2": return zip ? "fbz" : "fb2";
            case "fbz": return "fbz";
            case "mobi": case "azw": case "azw3": case "prc": case "pdb": return "mobi";
            default: return ext;
        }
    }
    static boolean mimeLike(byte[] h) { return new String(h, StandardCharsets.ISO_8859_1).matches("(?s)(?i)\\s*(received|return-path|from|to|subject|date|mime-version|message-id|delivered-to|x-[\\w-]+|content-type):.*"); }

    /** A document as the reader shows it: plain text, then HTML pages for Android's HTML reader, and the files it carries (e-mail attachments: name, bytes). */
    static final class Out {
        String text = "";
        final List<String> html = new ArrayList<>();
        final List<Object[]> files = new ArrayList<>();
        /** For a Word document read with its look (read(..., true)): how its text looks, its pictures and charts, its own text size (half-points). */
        final List<Mark> marks = new ArrayList<>(); final Map<String, byte[]> parts = new HashMap<>(); int base = 20;
    }
    /** Any document kind (see kind) as text, HTML pages and attached files. */
    static Out read(String kind, InputStream in) throws IOException { return read(kind, in, null); }
    /**
     * As read(kind, in); whole gives the file read where it is, when it can be (null otherwise), so old Office files
     * and Kindle books of any size load only the parts they need instead of the whole file (at most CAP).
     */
    static Out read(String kind, InputStream in, java.util.function.Supplier<PdfLite.Buf> whole) throws IOException { return read(kind, in, whole, false); }
    /** As read(kind, in, whole); look: a Word document (.docx) with what it looks like too (see docx(Map, Out)). */
    static Out read(String kind, InputStream in, java.util.function.Supplier<PdfLite.Buf> whole, boolean look) throws IOException {
        Out o = new Out();
        if (look && kind.equals("docx")) { docx(docxParts(in), o); return o; }
        switch (kind) {
            case "epub": o.html.addAll(epub(unzip(in, Docs::markup, CAP))); break;
            case "html": o.html.add(webText(bytes(in), null)); break;
            case "eml": case "mht": mime(bytes(in), o, kind.equals("eml")); break;
            case "fb2": o.html.add(fb2(bytes(in))); break;
            case "fbz": {
                Map<String, byte[]> z = unzip(in, n -> n.toLowerCase(Locale.ROOT).endsWith(".fb2"), CAP);
                if (z.isEmpty()) throw new IOException("no book found in this file");
                o.html.add(fb2(z.values().iterator().next()));
                break;
            }
            case "mobi": mobi(buf(in, whole), o); break;
            case "ole": {
                Map<String, byte[]> st = cfb(buf(in, whole));
                try { if (st.containsKey("__properties_version1.0") && !st.containsKey("WordDocument")) msg(st, o); else o.text = ole(st); }
                catch (java.io.UncheckedIOException e) { throw e.getCause(); } // a stream read when asked for
                break;
            }
            default: o.text = text(kind, in);
        }
        return o;
    }
    /** The text of a document of a kind that is plain text when read (see kind). */
    static String text(String kind, InputStream in) throws IOException {
        switch (kind) {
            case "rtf": return rtf(new String(bytes(in), StandardCharsets.ISO_8859_1));
            case "ole": try { return ole(cfb(bytes(in))); } catch (java.io.UncheckedIOException e) { throw e.getCause(); }
            case "docx": return docx(unzip(in, n -> n.matches("word/(document|numbering|footnotes|endnotes)\\.xml"), CAP));
            case "xlsx": return xlsx(unzip(in, n -> n.matches("xl/(workbook|sharedStrings|styles)\\.xml|xl/_rels/workbook\\.xml\\.rels|xl/worksheets/[^/]+\\.xml"), CAP));
            case "pptx": return pptx(unzip(in, n -> n.matches("ppt/presentation\\.xml|ppt/_rels/presentation\\.xml\\.rels|ppt/slides/[^/]+\\.xml"), CAP));
            case "odt": case "ods": case "odp":
                try { return odf(unzip(in, n -> n.equals("content.xml") || n.equals("styles.xml") || n.equals("META-INF/manifest.xml"), CAP)); }
                catch (java.util.zip.ZipException e) { // LibreOffice stores encrypted parts uncompressed with their sizes after the data, which Java's ZIP stream refuses
                    if (String.valueOf(e.getMessage()).contains("EXT descriptor")) throw new IOException("this file is password-protected");
                    throw e;
                }
            case "fodf": { String x = utf8(bytes(in)); return odf(x, listStyles(x)); }
            case "txt": return decodeText(bytes(in), null);
            default: throw new IOException("this kind of file can't be opened here");
        }
    }
    /** The file in place from whole when there is one, else its bytes (at most CAP). */
    static PdfLite.Buf buf(InputStream in, java.util.function.Supplier<PdfLite.Buf> whole) throws IOException {
        PdfLite.Buf b = whole == null ? null : whole.get();
        return b != null ? b : new PdfLite.Buf(ByteBuffer.wrap(bytes(in)));
    }
    static byte[] bytes(InputStream in) throws IOException {
        byte[] b = in.readNBytes(CAP + 1);
        if (b.length > CAP) throw new IOException("the file is too large to open here");
        return b;
    }

    /** The ZIP entries whose names pass want, read in one pass; at most cap bytes in all. */
    static Map<String, byte[]> unzip(InputStream in, Predicate<String> want, long cap) throws IOException { return unzip(in, want, cap, null, 0); }
    /** As unzip(in, want, cap), and the entries extra accepts too while they come to at most extraCap together (those past it are left out). */
    static Map<String, byte[]> unzip(InputStream in, Predicate<String> want, long cap, Predicate<String> extra, long extraCap) throws IOException {
        LinkedHashMap<String, byte[]> out = new LinkedHashMap<>();
        long total = 0, more = 0; byte[] buf = new byte[1 << 16];
        try (ZipInputStream z = new ZipInputStream(in)) {
            for (ZipEntry e; (e = z.getNextEntry()) != null; ) {
                if (e.isDirectory()) continue;
                String name = usual(e.getName());
                boolean w = want.test(name), x = !w && extra != null && extra.test(name);
                if (!w && !x) continue;
                ByteArrayOutputStream o = new ByteArrayOutputStream();
                boolean keep = true;
                for (int k; (k = z.read(buf)) > 0; ) {
                    if (x) { if ((more += k) > extraCap) keep = false; if (keep) o.write(buf, 0, k); continue; }
                    if ((total += k) > cap) throw new IOException("the file is too large to open here");
                    o.write(buf, 0, k);
                }
                if (keep) { if (name.equals(e.getName())) out.put(name, o.toByteArray()); else out.putIfAbsent(name, o.toByteArray()); }
            }
        } catch (IllegalArgumentException e) { // an entry name that isn't valid UTF-8
            throw new IOException("the file is damaged");
        }
        if (out.isEmpty() && total == 0) throw new IOException("not a valid file of this type");
        return out;
    }
    /** The parts of an Office file every reader looks for by name. Office on the web numbers them (word/document2.xml, word/styles2.xml): group 2. */
    private static final Pattern USUAL = Pattern.compile("(word/(?:_rels/)?(?:document|numbering|footnotes|endnotes|styles)|xl/(?:_rels/)?(?:workbook|sharedStrings|styles)|ppt/(?:_rels/)?(?:presentation|tableStyles))(\\d*)(\\.xml(?:\\.rels)?)", Pattern.CASE_INSENSITIVE);
    /** A part's name as the readers look for it: without that number, in the usual capitals, with "/" where some old programs write a backslash. */
    static String usual(String n) {
        if (n.indexOf('\\') >= 0) n = n.replace('\\', '/');
        if (n.isEmpty() || "wxpWXP".indexOf(n.charAt(0)) < 0) return n;
        Matcher m = USUAL.matcher(n);
        return m.matches() ? (m.group(1) + m.group(3)).toLowerCase(Locale.ROOT).replace("sharedstrings", "sharedStrings").replace("tablestyles", "tableStyles") : n;
    }
    /** The part called name in z: by that name, or one that means the same (see usual; capitals don't matter in part names); null if there is none. */
    static ZipEntry find(java.util.zip.ZipFile z, String name) {
        ZipEntry e = z.getEntry(name);
        if (e != null) return e;
        String n = NAMES.computeIfAbsent(z, k -> {
            HashMap<String, String> m = new HashMap<>();
            for (java.util.Enumeration<? extends ZipEntry> en = k.entries(); en.hasMoreElements(); ) { String x = en.nextElement().getName(); m.putIfAbsent(usual(x).toLowerCase(Locale.ROOT), x); }
            return m;
        }).get(name.toLowerCase(Locale.ROOT));
        return n == null ? null : z.getEntry(n);
    }
    /** For find: the parts' own names by their usual ones in small letters, listed once per open file. */
    private static final Map<java.util.zip.ZipFile, Map<String, String>> NAMES = java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());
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
    /**
     * The first element called name (with any prefix) in s from i to end: {its start, where its attributes start and end,
     * where its content starts and ends (both -1 for an empty element, as {@code <c/>}), its end}; null if there is none
     * whole before end. Scanned by hand, as a sheet's rows and cells are many: several times faster than a regular
     * expression doing the same.
     */
    static int[] element(String s, int i, int end, String name) {
        int L = name.length();
        while (i < end && (i = s.indexOf('<', i)) >= 0 && i + 1 < end) {
            int j = i + 1;
            char ch = s.charAt(j);
            if (ch == '/' || ch == '?' || ch == '!') { i = j; continue; }
            int e = j;
            while (e < end && (ch = s.charAt(e)) != '>' && ch != '/' && ch != ' ' && ch != '\t' && ch != '\r' && ch != '\n') e++;
            int local = e - L;
            if (local < j || !s.regionMatches(local, name, 0, L) || local > j && s.charAt(local - 1) != ':') { i = e; continue; }
            int gt = s.indexOf('>', e);
            if (gt < 0 || gt >= end) return null;
            if (s.charAt(gt - 1) == '/') return new int[]{i, e, gt - 1, -1, -1, gt + 1};
            int q = e - j; // its end tag has the same name
            for (int k = s.indexOf("</", gt + 1); k >= 0 && k + 2 + q < end; k = s.indexOf("</", k + 2))
                if (s.regionMatches(k + 2, s, j, q) && s.charAt(k + 2 + q) == '>') return new int[]{i, e, gt, gt + 1, k, k + 3 + q};
            return null;
        }
        return null;
    }
    /** The text inside the first element called name in s that has some ({@code <v/>} has none), or null. */
    static String inner(String s, String name) {
        for (int[] e = element(s, 0, s.length(), name); e != null; e = element(s, e[5], s.length(), name)) if (e[3] >= 0) return s.substring(e[3], e[4]);
        return null;
    }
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
    private static final Pattern OTHER = Pattern.compile("\\s([\\w.-]+):(id|embed)\\s*=");
    /** A tag's relationship id (r:id, r:embed): a name with the prefix r, as nearly every program writes it, or with another one (d3p1:id: some .NET programs). */
    static String rel(String tag, String a) {
        String v = attr(tag, "r:" + a);
        if (v == null && tag.indexOf(':') >= 0) for (Matcher m = OTHER.matcher(tag); v == null && m.find(); ) if (m.group(2).equals(a) && !m.group(1).equals("xmlns")) v = attr(tag, m.group(1) + ":" + a);
        return v;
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

    private static final Pattern OOXML = Pattern.compile("<(/?)((?:w|a):(?:t|p|r|tab|br|cr|tc|tr|pPr|pPrChange|rPrChange|numId|ilvl|footnoteReference|endnoteReference|noBreakHyphen|sym|rFonts|latin|moveFrom|del)|mc:Fallback)\\b([^>]*?)(/?)>|([^<]+)|<[^>]*>");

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
    static String ooxml(String x, Map<String, String[][]> lists, Map<String, String> foot, Map<String, String> end) { return ooxml(x, lists, foot, end, null); }
    /**
     * As ooxml(x, lists, foot, end); with look, what the document looks like is gathered too, as marks on the text (see
     * Look), and each picture or chart is in the text as U+FFFC: the text is otherwise the same.
     */
    static String ooxml(String x, Map<String, String[][]> lists, Map<String, String> foot, Map<String, String> end, Look look) {
        StringBuilder o = new StringBuilder(); HashMap<String, int[]> count = new HashMap<>();
        boolean in = false, change = false; int cell = 0, skip = 0, fn = 0, en = 0, ilvl = 0; String numId = null, face = null, signs = null; // the run's font, and on a slide the one for its symbols
        boolean was = false;
        Matcher m = (look == null ? OOXML : LOOK).matcher(x);
        while (m.find()) {
            if (m.group(5) != null) { if (in && skip == 0) o.append(Symbols.text(face, signs, unescape(m.group(5)))); continue; }
            String tag = m.group(2), a = m.group(3);
            if (tag == null) continue;
            boolean close = !m.group(1).isEmpty(), empty = !m.group(4).isEmpty();
            if (tag.equals("mc:Fallback") || tag.equals("w:moveFrom") || tag.equals("w:del")) { if (!empty) skip += close ? -1 : 1; continue; } // second copies of content, and what a tracked change took out
            if (skip > 0) continue;
            if (look != null) look.tag(tag, a, close, empty, o);
            switch (tag.startsWith("w:") || tag.startsWith("a:") ? tag.substring(2) : tag) {
                case "t": in = !close && !empty; break;
                case "r": if (!close) face = signs = null; break;
                case "rPrChange": was = !close && !empty; break; // a tracked change's earlier look
                case "rFonts": if (!close && !was) face = Symbols.face(a); break;
                case "latin": if (!close) face = attr(a, "typeface"); break;
                case "sym": if (!close) { if (tag.equals("w:sym")) o.append(Symbols.sym(a)); else signs = attr(a, "typeface"); } break;
                case "p":
                    if (!close) { numId = null; ilvl = 0; }
                    if (close || empty) { if (look != null) look.paraEnd(o.length(), cell > 0); o.append(cell > 0 ? ' ' : '\n'); }
                    break;
                case "pPrChange": change = !close && !empty; break; // a tracked change's earlier paragraph properties
                case "numId": if (!close && !change) numId = attr(a, "w:val"); break;
                case "ilvl": if (!close && !change) ilvl = toInt(attr(a, "w:val"), 0); break;
                case "pPr": if (close && !change && numId != null) o.append(label(lists.get(numId), count.computeIfAbsent(numId, k -> new int[9]), ilvl)); break;
                case "tab": if (!close && a.isBlank()) o.append('\t'); break; // with attributes it is a tab stop, not a tab
                case "tc":
                    if (close) { trimEnd(o, " "); if (look != null) look.cellEnd(o.length()); o.append('\t'); cell--; }
                    else if (empty) { if (look != null) look.cellEnd(o.length()); o.append('\t'); }
                    else cell++;
                    break;
                case "tr": if (close) { trimEnd(o, "\t "); if (look != null) look.rowEnd(o); o.append('\n'); } break;
                case "footnoteReference": case "endnoteReference": {
                    boolean f = tag.endsWith("footnoteReference");
                    String t = (f ? foot : end).get(attr(a, "w:id"));
                    if (!close && t != null) o.append('[').append(f ? String.valueOf(++fn) : num(++en, "lowerRoman")).append(": ").append(t).append(']');
                    break;
                }
                case "noBreakHyphen": if (!close) o.append('-'); break;
                case "br": case "cr": if (!close) o.append(cell > 0 ? ' ' : '\n'); break;
                default: // what only look reads
            }
        }
        String s = o.toString().replaceAll("[ \\t]+\\n", "\n").trim();
        if (look != null) look.done(o, s);
        return s;
    }
    private static final Pattern LOOK = Pattern.compile("<(/?)((?:w|a):(?:t|p|tab|br|cr|tc|tr|pPr|pPrChange|rPrChange|tcPrChange|trPrChange|tblPrChange|tblGridChange|sectPrChange|numId|ilvl|footnoteReference|endnoteReference|noBreakHyphen|sym|rFonts|latin|moveFrom|del"
            + "|r|rPr|pStyle|rStyle|b|i|u|strike|dstrike|color|sz|highlight|shd|vertAlign|jc|ind|tbl|tblPr|tblBorders|top|left|bottom|right|insideH|insideV|gridCol|tcPr|gridSpan|vMerge|drawing|pict|object|blip)"
            + "|mc:Fallback|wp:extent|c:chart|v:imagedata|v:shape)\\b([^>]*?)(/?)>|([^<]+)|<[^>]*>");

    /** A part of a document's text and how it looks: one of the kinds below, a value (a colour, a size...) and, for pictures and table rows, their details. */
    static final class Mark {
        int start, end; final int kind, value; final Object data;
        Mark(int start, int end, int kind, int value, Object data) { this.start = start; this.end = end; this.kind = kind; this.value = value; this.data = data; }
        @Override public String toString() { return kind + "@" + start + "-" + end + "=" + value; }
    }
    /**
     * Kinds of Mark. COLOR, BACK: 0xAARRGGBB; SIZE: half-points; ALIGN: 1 centred, 2 to the right; INDENT: twentieths of
     * a point at the left, data {left, first line's own (hanging: less than 0)}; PICTURE: data a Pic, on its U+FFFC; ROW:
     * a table row's line (without its line end), data a Row.
     */
    static final int BOLD = 1, ITALIC = 2, UNDER = 3, STRIKE = 4, COLOR = 5, SIZE = 6, BACK = 7, SUPER = 8, SUB = 9, ALIGN = 10, INDENT = 11, PICTURE = 12, ROW = 13;
    /** A picture or chart: its part, its size in points (0 if not given), whether it is a chart (drawn from its values). */
    static final class Pic { String part; float w, h; boolean chart; }
    /** A table row: its cells; the table's column widths (twentieths of a point); its borders' colour (0: none); whether it is the table's last. */
    static final class Row { final List<Cell> cells = new ArrayList<>(); int[] grid = {}; int border = 0xFFC0C0C0; boolean last; }
    /** A cell: where its text is; the columns it spans; its shading (0: none); merged: it goes on with the cell above; where its paragraphs end (each a space in the text). */
    static final class Cell { int start, end, span = 1, fill; boolean merged; final List<Integer> breaks = new ArrayList<>(); }

    /** What a Word document looks like, read with its text by ooxml: its styles, the formatting of each run and paragraph, tables, pictures. */
    static final class Look {
        final Map<String, String[]> styles = new HashMap<>(); // id → {basedOn, paragraph properties, run properties} (the properties as XML)
        final Map<String, String> rels = new HashMap<>();
        final Map<String, String> defP = new HashMap<>(), defR = new HashMap<>();
        String normal; int base = 20; // the default paragraph style; its size, in half-points
        final List<Mark> marks = new ArrayList<>(); final List<Pic> pics = new ArrayList<>();
        private final HashMap<Integer, Mark> last = new HashMap<>();
        private final Map<String, String> pp = new HashMap<>(), rp = new HashMap<>();
        private int ignore, depth, pStart, rStart, picDepth, rowStart;
        private boolean inPPr, inRPr, inR, inTcPr, inTblPr, inBorders, anyBorder;
        private String pStyle, rStyle; private int borderColor;
        private List<Integer> grid = new ArrayList<>(); private Row row, lastRow; private Cell cell; private Pic pic;

        /** From word/styles.xml and word/_rels/document.xml.rels (either may be empty). */
        Look(String stylesXml, String relsXml) {
            Matcher d = Pattern.compile("(?s)<w:docDefaults>(.*?)</w:docDefaults>").matcher(stylesXml);
            if (d.find()) { props(section(d.group(1), "w:pPr"), defP); props(section(d.group(1), "w:rPr"), defR); }
            Matcher m = Pattern.compile("(?s)<w:style\\b([^>]*)>(.*?)</w:style>").matcher(stylesXml);
            while (m.find()) {
                String id = attr(m.group(1), "w:styleId"), body = m.group(2);
                if (id == null) continue;
                styles.put(id, new String[]{val(body, "w:basedOn"), section(body, "w:pPr"), section(body, "w:rPr")});
                if ("paragraph".equals(attr(m.group(1), "w:type")) && String.valueOf(attr(m.group(1), "w:default")).matches("1|true|on") && normal == null) normal = id;
            }
            HashMap<String, String> r = new HashMap<>(defR); chain(normal, r, 2, 0);
            base = Math.max(2, toInt(r.get("sz"), 20));
            Matcher l = Pattern.compile("<Relationship\\b([^>]*)>").matcher(relsXml);
            while (l.find()) {
                String id = attr(l.group(1), "Id"), t = attr(l.group(1), "Target");
                if (id == null || t == null || "External".equals(attr(l.group(1), "TargetMode"))) continue;
                rels.put(id, part(t));
            }
        }
        /** The picture or chart a drawing holds (w:drawing, w:pict, w:object or mc:AlternateContent XML), as the reading view finds it, or null. */
        Pic pic(String x) {
            Pic p = new Pic();
            Matcher m = Pattern.compile("<(wp:extent|a:blip|c:chart|v:imagedata|v:shape)\\b([^>]*)>").matcher(x);
            while (m.find()) {
                String a = m.group(2);
                switch (m.group(1)) {
                    case "wp:extent": if (p.w == 0) { p.w = toLong(attr(a, "cx")) / 12700f; p.h = toLong(attr(a, "cy")) / 12700f; } break;
                    case "a:blip": if (p.part == null) p.part = rels.get(rel(a, "embed")); break;
                    case "c:chart": if (p.part == null) { p.part = rels.get(rel(a, "id")); p.chart = p.part != null; } break;
                    case "v:imagedata": if (p.part == null) p.part = rels.get(rel(a, "id")); break;
                    default: if (p.w == 0) { String st = String.valueOf(attr(a, "style")); p.w = length(st, "width"); p.h = length(st, "height"); } // v:shape
                }
            }
            return p.part != null ? p : null;
        }
        /** A target of word/document.xml's relationships as a part name. */
        static String part(String t) {
            t = percent(t); ArrayDeque<String> p = new ArrayDeque<>();
            if (!t.startsWith("/")) p.add("word");
            for (String s : t.split("/")) { if (s.isEmpty() || s.equals(".")) continue; if (s.equals("..")) p.pollLast(); else p.add(s); }
            return String.join("/", p);
        }
        /** The inside of the first element named t in x ("" if none). */
        static String section(String x, String t) {
            Matcher m = Pattern.compile("(?s)<" + t + "\\b[^>]*?(/?)>(.*?)</" + t + ">").matcher(x);
            return m.find() && m.group(1).isEmpty() ? m.group(2) : "";
        }
        /** The properties in some pPr or rPr XML. */
        static void props(String x, Map<String, String> into) {
            Matcher m = Pattern.compile("<w:(b|i|u|strike|dstrike|color|sz|highlight|shd|vertAlign|jc|ind)\\b([^>]*?)/?>").matcher(x);
            while (m.find()) prop(m.group(1), m.group(2), into);
        }
        static void prop(String k, String a, Map<String, String> into) {
            String v = attr(a, "w:val");
            switch (k) {
                case "b": case "i": case "strike": case "dstrike": into.put(k.equals("dstrike") ? "strike" : k, v == null || !v.matches("0|false|off") ? "1" : "0"); break;
                case "u": into.put("u", v == null || !v.equals("none") ? "1" : "0"); break;
                case "color": case "sz": case "highlight": case "vertAlign": case "jc": if (v != null) into.put(k, v); break;
                case "shd": { String f = attr(a, "w:fill"); if (f != null) into.put("shd", f); break; }
                case "ind":
                    for (String n : new String[]{"left", "start", "hanging", "firstLine"}) { String w = attr(a, "w:" + n); if (w != null) into.put("ind." + (n.equals("start") ? "left" : n), w); }
                    break;
                default:
            }
        }
        /** A style's properties after those of the styles it is based on: 1 paragraph, 2 run. */
        private final HashMap<String, Map<String, String>> made = new HashMap<>();
        /** The properties a paragraph (1) or run (2) has from the defaults and its styles (paragraph style p, run style r). */
        Map<String, String> styled(int which, String p, String r) {
            return made.computeIfAbsent(which + "/" + p + "/" + r, k -> {
                HashMap<String, String> e = new HashMap<>(which == 1 ? defP : defR);
                chain(p != null ? p : normal, e, which, 0); if (which == 2) chain(r, e, 2, 0);
                return e;
            });
        }
        void chain(String id, Map<String, String> into, int which, int depth) {
            String[] s = id == null ? null : styles.get(id);
            if (s == null || depth > 20) return;
            chain(s[0], into, which, depth + 1);
            props(s[which], into);
        }
        static int rgb(String v) {
            if (v == null || !v.matches("[0-9A-Fa-f]{6}")) return 0;
            return 0xFF000000 | Integer.parseInt(v, 16);
        }
        static int highlight(String v) {
            switch (String.valueOf(v)) {
                case "yellow": return 0xFFFFFF00; case "green": return 0xFF00FF00; case "cyan": return 0xFF00FFFF; case "magenta": return 0xFFFF00FF;
                case "blue": return 0xFF0000FF; case "red": return 0xFFFF0000; case "darkBlue": return 0xFF000080; case "darkCyan": return 0xFF008080;
                case "darkGreen": return 0xFF008000; case "darkMagenta": return 0xFF800080; case "darkRed": return 0xFF800000; case "darkYellow": return 0xFF808000;
                case "darkGray": return 0xFF808080; case "lightGray": return 0xFFC0C0C0; case "black": return 0xFF000000; case "white": return 0xFFFFFFFF;
                default: return 0;
            }
        }
        void mark(int start, int end, int kind, int value, Object data) {
            if (end <= start) return;
            Mark l = data == null ? last.get(kind) : null;
            if (l != null && l.end == start && l.value == value) { l.end = end; return; }
            Mark k = new Mark(start, end, kind, value, data); marks.add(k);
            if (data == null) last.put(kind, k);
        }

        /** Each tag ooxml reads, before it changes the text (o). */
        void tag(String tag, String a, boolean close, boolean empty, StringBuilder o) {
            if (tag.endsWith("PrChange") || tag.endsWith("GridChange")) { if (!empty) ignore += close ? -1 : 1; return; } // what a tracked change replaced
            if (ignore > 0) return;
            switch (tag) {
                case "w:p": if (!close) { pStart = o.length(); pStyle = null; pp.clear(); } return;
                case "w:pPr": inPPr = !close && !empty; return;
                case "w:r": if (!close) { inR = !empty; rStart = o.length(); rStyle = null; rp.clear(); } else { inR = false; runEnd(o.length()); } return;
                case "w:rPr": inRPr = !close && !empty; return;
                case "w:pStyle": if (inPPr && !inRPr && !close) pStyle = attr(a, "w:val"); return;
                case "w:rStyle": if (inR && inRPr && !close) rStyle = attr(a, "w:val"); return;
                case "w:tbl":
                    if (close) { if (depth == 1 && lastRow != null) lastRow.last = true; depth = Math.max(0, depth - 1); }
                    else if (!empty && ++depth == 1) { grid = new ArrayList<>(); borderColor = 0xFFC0C0C0; lastRow = null; }
                    return;
                case "w:tblPr": inTblPr = !close && !empty; return;
                case "w:tblBorders": if (inTblPr && depth == 1) { if (!close && !empty) { inBorders = true; anyBorder = false; } else if (close) { inBorders = false; if (!anyBorder) borderColor = 0; } } return;
                case "w:top": case "w:left": case "w:bottom": case "w:right": case "w:insideH": case "w:insideV":
                    if (inBorders && !close) {
                        String v = attr(a, "w:val");
                        if (v != null && !v.matches("nil|none")) { if (!anyBorder) { int c = rgb(attr(a, "w:color")); borderColor = c != 0 ? c : 0xFF000000; } anyBorder = true; }
                    }
                    return;
                case "w:gridCol": if (depth == 1 && !close) grid.add(toInt(String.valueOf(attr(a, "w:w")).replaceAll("\\..*", ""), 0)); return;
                case "w:tr": if (depth == 1 && !close) { row = new Row(); rowStart = o.length(); } return;
                case "w:tc": if (depth == 1 && !close && row != null) { cell = new Cell(); cell.start = o.length(); row.cells.add(cell); } return;
                case "w:tcPr": inTcPr = !close && !empty; return;
                case "w:gridSpan": if (inTcPr && depth == 1 && cell != null && !close) cell.span = Math.max(1, Math.min(64, toInt(attr(a, "w:val"), 1))); return;
                case "w:vMerge": if (inTcPr && depth == 1 && cell != null && !close) cell.merged = !"restart".equals(attr(a, "w:val")); return;
                case "w:shd": {
                    String f = attr(a, "w:fill");
                    if (inTcPr) { if (depth == 1 && cell != null && !close) cell.fill = rgb(f); }
                    else if (inR && inRPr) prop("shd", a, rp);
                    else if (inPPr && !inRPr) prop("shd", a, pp);
                    return;
                }
                case "w:drawing": case "w:pict": case "w:object":
                    if (!close && !empty) { if (picDepth++ == 0) pic = new Pic(); }
                    else if (close && picDepth > 0 && --picDepth == 0) {
                        if (pic != null && pic.part != null) { o.append('\uFFFC'); mark(o.length() - 1, o.length(), PICTURE, pics.size(), pic); pics.add(pic); }
                        pic = null;
                    }
                    return;
                case "wp:extent": if (pic != null && pic.w == 0 && !close) { pic.w = toLong(attr(a, "cx")) / 12700f; pic.h = toLong(attr(a, "cy")) / 12700f; } return;
                case "a:blip": if (pic != null && pic.part == null && !close) pic.part = rels.get(rel(a, "embed")); return;
                case "c:chart": if (pic != null && pic.part == null && !close) { pic.part = rels.get(rel(a, "id")); pic.chart = pic.part != null; } return;
                case "v:imagedata": if (pic != null && pic.part == null && !close) pic.part = rels.get(rel(a, "id")); return;
                case "v:shape":
                    if (pic != null && pic.w == 0 && !close) {
                        String st = String.valueOf(attr(a, "style"));
                        pic.w = length(st, "width"); pic.h = length(st, "height");
                    }
                    return;
                default:
                    if (tag.startsWith("w:")) {
                        String k = tag.substring(2);
                        if (inR && inRPr) prop(k, a, rp);
                        else if (inPPr && !inRPr && (k.equals("jc") || k.equals("ind"))) prop(k, a, pp);
                    }
            }
        }
        static long toLong(String s) { try { return s == null ? 0 : Long.parseLong(s.trim()); } catch (NumberFormatException e) { return 0; } }
        /** A length in a VML style (width:120pt; height:1.5in...), in points (0 if none). */
        static float length(String style, String k) {
            Matcher m = Pattern.compile("(?:^|;)\\s*" + k + "\\s*:\\s*([0-9.]+)\\s*(pt|in|cm|mm|px)?").matcher(style);
            if (!m.find()) return 0;
            float v; try { v = Float.parseFloat(m.group(1)); } catch (NumberFormatException e) { return 0; }
            String u = String.valueOf(m.group(2));
            return u.equals("in") ? v * 72 : u.equals("cm") ? v * 72 / 2.54f : u.equals("mm") ? v * 72 / 25.4f : u.equals("px") ? v * .75f : v;
        }
        /** A run ended at end: its formatting, from the document's defaults, its paragraph's style, its own style, then its own. */
        void runEnd(int end) {
            if (end <= rStart) return;
            HashMap<String, String> e = new HashMap<>(styled(2, pStyle, rStyle)); e.putAll(rp);
            int s = rStart;
            if ("1".equals(e.get("b"))) mark(s, end, BOLD, 0, null);
            if ("1".equals(e.get("i"))) mark(s, end, ITALIC, 0, null);
            if ("1".equals(e.get("u"))) mark(s, end, UNDER, 0, null);
            if ("1".equals(e.get("strike"))) mark(s, end, STRIKE, 0, null);
            int c = rgb(e.get("color")); if (c != 0) mark(s, end, COLOR, c, null);
            int sz = toInt(e.get("sz"), base); if (sz != base && sz > 0) mark(s, end, SIZE, sz, null);
            int bg = highlight(e.get("highlight")); if (bg == 0) bg = rgb(e.get("shd"));
            if (bg != 0) mark(s, end, BACK, bg, null);
            String va = e.get("vertAlign");
            if ("superscript".equals(va)) mark(s, end, SUPER, 0, null); else if ("subscript".equals(va)) mark(s, end, SUB, 0, null);
        }
        /** A paragraph ended at end (inCell: in a table cell, where it ends with a space). */
        void paraEnd(int end, boolean inCell) {
            if (ignore > 0) return;
            if (inCell && depth == 1 && cell != null) cell.breaks.add(end);
            if (end <= pStart) return;
            HashMap<String, String> e = new HashMap<>(styled(1, pStyle, null)); e.putAll(pp);
            String jc = String.valueOf(e.get("jc"));
            if (jc.equals("center")) mark(pStart, end, ALIGN, 1, null); else if (jc.equals("right") || jc.equals("end")) mark(pStart, end, ALIGN, 2, null);
            int bg = rgb(e.get("shd")); if (bg != 0 && bg != 0xFFFFFFFF) mark(pStart, end, BACK, bg, null);
            if (!inCell) {
                int left = toInt(String.valueOf(e.get("ind.left")).replaceAll("\\..*", ""), 0), first = toInt(String.valueOf(e.get("ind.firstLine")).replaceAll("\\..*", ""), 0) - toInt(String.valueOf(e.get("ind.hanging")).replaceAll("\\..*", ""), 0);
                if (left > 0 || first != 0) mark(pStart, end, INDENT, left, new int[]{left, first});
            }
        }
        void cellEnd(int end) {
            if (ignore > 0 || depth != 1 || cell == null) return;
            cell.end = end; cell.breaks.removeIf(b -> b >= end);
            cell = null;
        }
        void rowEnd(StringBuilder o) {
            if (ignore > 0 || depth != 1 || row == null) return;
            int end = o.length();
            boolean flat = row.cells.size() > 0 && o.indexOf("\n", rowStart) < 0; // a table inside a cell puts lines in the row: then it stays text
            if (flat) {
                row.grid = new int[grid.size()]; for (int i = 0; i < row.grid.length; i++) row.grid[i] = grid.get(i);
                row.border = borderColor;
                for (Cell c : row.cells) { c.start = Math.min(c.start, end); c.end = Math.max(c.start, Math.min(c.end, end)); }
                Mark k = new Mark(rowStart, end, ROW, 0, row); marks.add(k); lastRow = row;
            }
            row = null; cell = null;
        }
        /** The text is final (raw tidied into s): every mark moved to where its text is in s. */
        void done(StringBuilder raw, String s) {
            int n = raw.length(); boolean[] del = new boolean[n];
            for (int i = 0; i < n; i++) if (raw.charAt(i) == '\n') for (int j = i - 1; j >= 0 && (raw.charAt(j) == ' ' || raw.charAt(j) == '\t'); j--) del[j] = true;
            for (int i = 0; i < n && (del[i] || raw.charAt(i) <= ' '); i++) del[i] = true;
            for (int i = n - 1; i >= 0 && (del[i] || raw.charAt(i) <= ' '); i--) del[i] = true;
            int[] at = new int[n + 1]; StringBuilder kept = new StringBuilder(s.length());
            for (int i = 0; i < n; i++) { at[i + 1] = at[i] + (del[i] ? 0 : 1); if (!del[i]) kept.append(raw.charAt(i)); }
            if (!kept.toString().equals(s)) { marks.clear(); return; } // can't happen: no marks rather than wrong ones
            List<Mark> out = new ArrayList<>();
            for (Mark k : marks) {
                k.start = at[Math.min(k.start, n)]; k.end = at[Math.min(k.end, n)];
                if (k.data instanceof Row) for (Cell c : ((Row) k.data).cells) {
                    c.start = at[Math.min(c.start, n)]; c.end = at[Math.min(c.end, n)];
                    for (int i = 0; i < c.breaks.size(); i++) c.breaks.set(i, at[Math.min(c.breaks.get(i), n)]);
                }
                if (k.end > k.start) out.add(k);
            }
            marks.clear(); marks.addAll(out);
        }
    }

    /**
     * A Word document as the reading view shows it: o.text as text("docx") gives it, but with U+FFFC where each picture
     * or chart is; o.marks how it looks; o.parts its pictures' and charts' bytes (those z holds), and its theme as "theme".
     */
    static void docx(Map<String, byte[]> z, Out o) throws IOException {
        byte[] d = z.get("word/document.xml");
        if (d == null) throw new IOException("not a valid Word file");
        Look k = new Look(utf8(z.get("word/styles.xml")), utf8(z.get("word/_rels/document.xml.rels")));
        o.text = ooxml(utf8(d), numbering(utf8(z.get("word/numbering.xml"))), notes(utf8(z.get("word/footnotes.xml")), "footnote"), notes(utf8(z.get("word/endnotes.xml")), "endnote"), k);
        o.marks.addAll(k.marks); o.base = k.base;
        boolean charts = false;
        for (Pic p : k.pics) { byte[] b = z.get(p.part); if (b != null) o.parts.put(p.part, b); charts |= p.chart; }
        if (charts) for (Map.Entry<String, byte[]> e : z.entrySet()) if (e.getKey().matches("word/theme/[^/]+\\.xml")) { o.parts.put("theme", e.getValue()); break; }
    }
    /** The parts of a Word document the reading view uses; pictures in media are kept while they come to at most 128 MB together. */
    static Map<String, byte[]> docxParts(InputStream in) throws IOException {
        return unzip(in, n -> n.matches("word/(document|numbering|footnotes|endnotes|styles)\\.xml|word/_rels/document\\.xml\\.rels|word/theme/[^/]+\\.xml|word/charts/[^/]+\\.xml"), CAP,
                n -> n.startsWith("word/") && n.toLowerCase(Locale.ROOT).matches(".*\\.(png|jpe?g|gif|bmp|webp|emf|wmf|heic|heif|avif)"), 128L << 20);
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
                if (i >= 0 && i < 9) lv[i] = new String[]{val(l.group(2), "w:numFmt"), val(l.group(2), "w:lvlText"), val(l.group(2), "w:start"), font(l.group(2))};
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
    private static final Pattern FONTS = Pattern.compile("<w:rFonts\\b([^>]*)>");
    /** The typeface the first w:rFonts in x gives plain text, or null. */
    static String font(String x) { Matcher m = FONTS.matcher(x); return m.find() ? Symbols.face(m.group(1)) : null; }
    /** A Word list's bullet as it shows: its character in its font (a symbol font's most often); a round one if that isn't known. */
    static String bullet(String t, String font) {
        if (t == null || t.isBlank()) return "•";
        if (t.equals("o") && String.valueOf(font).startsWith("Courier")) return "◦"; // how Word makes its hollow bullet
        String u = Symbols.text(font, t);
        for (int i = 0; i < u.length(); i++) if (u.charAt(i) >= '\uE000' && u.charAt(i) <= '\uF8FF') return "•";
        return u;
    }
    /** The label of a Word list paragraph at level l ("1.2. ", "• "); counters c advance and deeper levels restart. */
    static String label(String[][] lv, int[] c, int l) {
        if (lv == null || l < 0 || l > 8 || lv[l] == null) return "";
        c[l]++; Arrays.fill(c, l + 1, 9, 0);
        String ind = "  ".repeat(l), t = lv[l][1];
        if ("bullet".equals(lv[l][0])) return ind + bullet(t, lv[l][3]) + " ";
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
            byte[] b = z.get(rel.get(rel(s.group(1), "id")));
            if (b != null) o.append(o.length() > 0 ? "\n\n" : "").append("— Slide ").append(++n).append(" —\n").append(ooxml(utf8(b), Map.of(), Map.of(), Map.of()));
        }
        return o.toString().replaceAll("\\n{3,}", "\n\n").trim();
    }

    // ---- Excel (.xlsx)

    static final Pattern T = Pattern.compile("(?s)<(?:\\w+:)?t(?:\\s[^>]*[^/>])?>(.*?)</(?:\\w+:)?t>"),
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
        Styles kinds = styles(utf8(z.get("xl/styles.xml")));
        boolean d1904 = Pattern.compile("date1904\\s*=\\s*[\"'](1|true)[\"']").matcher(wb).find();
        StringBuilder o = new StringBuilder();
        Matcher sh = Pattern.compile("<(?:\\w+:)?sheet\\b([^>]*)>").matcher(wb);
        while (sh.find()) {
            String a = sh.group(1), state = attr(a, "state");
            byte[] b = z.get(rel.get(rel(a, "id")));
            if (b == null || state != null && !state.equals("visible")) continue;
            o.append(o.length() > 0 ? "\n" : "").append("— ").append(attr(a, "name")).append(" —\n"); // rows end their lines
            o.append(rows(utf8(b), new int[1], ss, kinds, d1904));
        }
        return o.toString().trim();
    }
    /**
     * The rows in a piece of a sheet's XML (whole rows) as lines of tab-separated cells. row[0]: the number of the last
     * row written, carried from piece to piece (a gap of empty rows shows as at most two empty lines).
     */
    static String rows(String x, int[] row, List<String> ss, Styles kinds, boolean d1904) {
        StringBuilder o = new StringBuilder();
        for (int[] r = element(x, 0, x.length(), "row"); r != null; r = element(x, r[5], x.length(), "row")) {
            int n = toInt(attr(x.substring(r[1], r[2]), "r"), row[0] + 1), col = 0, last = 0;
            if (r[3] < 0) continue;
            StringBuilder line = new StringBuilder();
            for (int[] c = element(x, r[3], r[4], "c"); c != null; c = element(x, c[5], r[4], "c")) {
                String ca = x.substring(c[1], c[2]), ref = attr(ca, "r"), v = value(ca, c[3] < 0 ? null : x.substring(c[3], c[4]), ss, kinds, d1904);
                int cn = ref != null ? column(ref) : last + 1;
                last = cn;
                if (v.isEmpty()) continue;
                line.append("\t".repeat(Math.max(0, Math.min(256, col == 0 ? cn - 1 : cn - col))))
                        .append(cell(v));
                col = cn;
            }
            if (line.length() == 0) continue;
            if (row[0] > 0) o.append("\n".repeat(Math.max(0, Math.min(2, n - row[0] - 1)))); // a gap of empty rows
            o.append(line).append('\n');
            row[0] = n;
        }
        return o.toString().replaceAll("[ \\t]+\\n", "\n");
    }
    /**
     * A workbook too large to convert in memory, written to out as text a sheet at a time, laid out as xlsx() does: each
     * sheet's XML is read in pieces of whole rows, so its size doesn't matter. Its shared strings (and any one row) must
     * fit in CAP. progress gets the number of the sheet's characters read so far.
     */
    static void xlsx(java.util.zip.ZipFile z, java.io.Writer out, java.util.function.LongConsumer progress) throws IOException {
        String wb = utf8(entry(z, "xl/workbook.xml"));
        if (wb.isEmpty()) throw new IOException("not a valid Excel file");
        Map<String, String> rel = rels(utf8(entry(z, "xl/_rels/workbook.xml.rels")), "xl/");
        ArrayList<String> ss = new ArrayList<>();
        Matcher si = SI.matcher(utf8(entry(z, "xl/sharedStrings.xml")));
        while (si.find()) ss.add(si.group(1) == null ? "" : runs(si.group(1)));
        Styles kinds = styles(utf8(entry(z, "xl/styles.xml")));
        boolean d1904 = Pattern.compile("date1904\\s*=\\s*[\"'](1|true)[\"']").matcher(wb).find(), first = true;
        Matcher sh = Pattern.compile("<(?:\\w+:)?sheet\\b([^>]*)>").matcher(wb);
        long seen = 0;
        while (sh.find()) {
            String a = sh.group(1), state = attr(a, "state"), path = rel.get(rel(a, "id"));
            ZipEntry e = path == null ? null : find(z, path);
            if (e == null || state != null && !state.equals("visible")) continue;
            out.write((first ? "" : "\n") + "— " + attr(a, "name") + " —\n"); first = false;
            try (java.io.Reader r = new java.io.InputStreamReader(z.getInputStream(e), StandardCharsets.UTF_8)) {
                char[] buf = new char[1 << 20]; StringBuilder pend = new StringBuilder(); int[] row = new int[1];
                for (int k; (k = r.read(buf)) > 0; ) {
                    pend.append(buf, 0, k); seen += k;
                    int cut = rowsEnd(pend);
                    if (cut > 0) { out.write(rows(pend.substring(0, cut), row, ss, kinds, d1904)); pend.delete(0, cut); }
                    else if (pend.length() > CAP) throw new IOException("the file is too large to open here"); // a single row this long
                    if (progress != null) progress.accept(seen);
                }
                out.write(rows(pend.toString(), row, ss, kinds, d1904));
            }
        }
        if (first) throw new IOException("not a valid Excel file");
    }
    /** Where the last complete row ends in a piece of sheet XML: just after its "</row>" (any namespace prefix); 0 if none. */
    static int rowsEnd(StringBuilder x) {
        for (int i = x.lastIndexOf("row>"); i > 0; i = x.lastIndexOf("row>", i - 1)) {
            int j = i - 1;
            if (x.charAt(j) == ':') { j--; while (j >= 0 && (Character.isLetterOrDigit(x.charAt(j)) || x.charAt(j) == '_' || x.charAt(j) == '-' || x.charAt(j) == '.')) j--; }
            if (j >= 1 && x.charAt(j) == '/' && x.charAt(j - 1) == '<') return i + 4;
        }
        return 0;
    }
    /** A ZIP entry's bytes (at most CAP); null if it isn't there. */
    static byte[] entry(java.util.zip.ZipFile z, String name) throws IOException {
        ZipEntry e = find(z, name);
        if (e == null) return null;
        try (InputStream in = z.getInputStream(e)) { byte[] b = in.readNBytes(CAP + 1); if (b.length > CAP) throw new IOException("the file is too large to open here"); return b; }
    }
    /** A cell's shown value: shared or inline text, TRUE/FALSE, errors, numbers (at most 15 significant digits) and dates. */
    static String value(String a, String body, List<String> ss, Styles kinds, boolean d1904) {
        if (body == null) return "";
        String t = attr(a, "t");
        if ("inlineStr".equals(t)) return runs(body);
        String raw = inner(body, "v");
        if (raw == null) { String f = inner(body, "f"); return f != null ? "=" + SheetSave.functions(xdec(unescape(f)), true) : ""; } // a formula not yet calculated: itself
        String v = unescape(raw);
        if ("s".equals(t)) { int i = toInt(v, -1); return i >= 0 && i < ss.size() ? ss.get(i) : ""; }
        if ("b".equals(t)) return v.trim().equals("1") ? "TRUE" : "FALSE";
        if (t != null && !t.equals("n")) return v; // str (a formula's text), e (an error such as #DIV/0!), d (an ISO date)
        int s = toInt(attr(a, "s"), 0), k = kinds.kind(s);
        String code = kinds.code(s);
        if (k == 0 && NumFmt.general(code) && plain(v)) return v; // the common case, without BigDecimal
        try {
            BigDecimal d = new BigDecimal(v.trim());
            String w = k > 0 ? serial(d.doubleValue(), k, d1904) : k == 0 ? NumFmt.format(d.doubleValue(), code) : null;
            if (w != null) return w;
            return decimal(d);
        } catch (NumberFormatException e) { return v; }
    }
    /**
     * What to type to get a cell's number again, for a cell whose format shows it another way: the number as General
     * shows it ("1234.5" where the cell shows "1,234.50 €"), or with a percent sign where the format is one of
     * percentages (percent: "12.5%" for 0.125). v: the number as the file holds it. Null if it isn't a number.
     */
    static String rawNumber(String v, boolean percent) {
        if (v == null) return null;
        try {
            BigDecimal d = new BigDecimal(unescape(v).trim());
            String pct = percent ? decimal(d.movePointRight(2)) + "%" : null;
            return pct != null && SheetSave.kind(pct) == 'p' ? pct : decimal(d); // (a percentage too large or small to type so: the number)
        } catch (NumberFormatException e) { return null; }
    }
    /** A number as Excel shows it in General format: at most 15 significant digits, very large or small ones in E notation. */
    static String decimal(BigDecimal d) {
        d = d.round(new MathContext(15)).stripTrailingZeros();
        double x = Math.abs(d.doubleValue());
        return x != 0 && (x >= 1e15 || x < 1e-9) ? d.toString() : d.toPlainString();
    }
    /**
     * A decimal of at most 15 characters written the way Excel shows it in General format, so it can be shown as stored.
     * Not "3.0", "2.50", ".5", "5." or "007" (some programs write those): those go through decimal().
     */
    static boolean plain(String v) {
        int n = v.length(), i = v.startsWith("-") ? 1 : 0, dots = 0;
        if (n == i || n - i > 15 || v.charAt(i) == '.' || v.charAt(n - 1) == '.' || n - i > 1 && v.charAt(i) == '0' && v.charAt(i + 1) != '.') return false;
        for (; i < n; i++) { char c = v.charAt(i); if (c == '.' ? ++dots > 1 : c < '0' || c > '9') return false; }
        return dots == 0 || v.charAt(n - 1) != '0';
    }
    /** The text of an Excel string item: its runs without phonetic guides, with _xHHHH_ escapes decoded. */
    static String runs(String x) {
        StringBuilder b = new StringBuilder();
        Matcher t = T.matcher(x.contains("rPh") ? RPH.matcher(x).replaceAll("") : x);
        while (t.find()) b.append(unescape(t.group(1)));
        return xdec(b);
    }
    /** Office Open XML text with its _xHHHH_ escapes (characters XML can't hold) read. */
    static String xdec(CharSequence b) {
        if (b.toString().indexOf("_x") < 0) return b.toString();
        Matcher e = XESC.matcher(b);
        StringBuilder o = new StringBuilder(); int last = 0;
        while (e.find()) { o.append(b, last, e.start()).append((char) Integer.parseInt(e.group(1), 16)); last = e.end(); }
        return o.append(b, last, b.length()).toString();
    }
    /** A workbook's cell styles, by style index: whether each shows a date or time (see fmtKind), and its number format code. */
    static final class Styles {
        static final Styles NONE = new Styles(new int[0], new String[0]);
        final int[] kinds; final String[] codes;
        Styles(int[] kinds, String[] codes) { this.kinds = kinds; this.codes = codes; }
        int kind(int s) { return s >= 0 && s < kinds.length ? kinds[s] : 0; }
        String code(int s) { return s >= 0 && s < codes.length ? codes[s] : null; }
    }
    /** The cell styles of an .xlsx styles.xml: its own number formats, or Excel's built-in ones. */
    static Styles styles(String x) {
        HashMap<Integer, String> custom = new HashMap<>();
        Matcher f = Pattern.compile("<(?:\\w+:)?numFmt\\b([^>]*)>").matcher(x);
        while (f.find()) custom.put(toInt(attr(f.group(1), "numFmtId"), -1), attr(f.group(1), "formatCode"));
        Matcher cx = Pattern.compile("(?s)<(?:\\w+:)?cellXfs\\b[^>]*>(.*?)</(?:\\w+:)?cellXfs>").matcher(x);
        if (!cx.find()) return Styles.NONE;
        ArrayList<Integer> ids = new ArrayList<>();
        Matcher xf = Pattern.compile("<(?:\\w+:)?xf\\b([^>]*)>").matcher(cx.group(1));
        while (xf.find()) ids.add(toInt(attr(xf.group(1), "numFmtId"), 0));
        int[] kinds = new int[ids.size()]; String[] codes = new String[ids.size()];
        for (int i = 0; i < kinds.length; i++) { int id = ids.get(i); codes[i] = custom.containsKey(id) ? custom.get(id) : NumFmt.builtin(id); kinds[i] = fmtKind(id, custom.get(id)); }
        return new Styles(kinds, codes);
    }
    /** Whether number format id (built in, or custom with code) shows a date (1), a time (2), both (3), a length of time (4: hours past 24 go on) or neither (0). */
    static int fmtKind(int id, String code) {
        return id >= 14 && id <= 17 || id >= 27 && id <= 31 || id == 36 || id >= 50 && id <= 58 ? 1
                : id >= 18 && id <= 21 || id >= 32 && id <= 35 || id == 45 || id == 47 ? 2 : id == 46 ? 4 : id == 22 ? 3 : dateKind(code);
    }
    private static final Pattern ELAPSED = Pattern.compile("(?i)\\[(?:h+|m+|s+)\\]");
    /** Whether a number format code shows a date (1), a time (2), both (3) or a length of time (4: [h]:mm): quoted text, [colours] and escapes don't count. */
    static int dateKind(String code) {
        if (code == null) return 0;
        if (code.indexOf('[') >= 0 && ELAPSED.matcher(code.replaceAll("\"[^\"]*\"|\\\\.|[_*].", "")).find()) return 4;
        String c = code.replaceAll("\"[^\"]*\"|\\[[^\\]]*\\]|\\\\.|[_*].", "").toLowerCase(Locale.ROOT);
        boolean d = c.matches("(?s).*[dy].*"), t = c.matches("(?s).*[hs].*");
        return d && t ? 3 : d ? 1 : t ? 2 : 0;
    }
    /** An Excel date serial as ISO text (kind 1 date, 2 time, 3 both, 4 a length of time: 36:00), or null when out of range. */
    static String serial(double v, int kind, boolean d1904) {
        if (!(v >= 0 && v <= 2958466)) return null;
        long secs = Math.round(v * 86400), days = secs / 86400;
        if (kind == 4) return two(secs / 3600) + ":" + two(secs / 60 % 60) + (secs % 60 == 0 ? "" : ":" + two(secs % 60));
        secs %= 86400;
        // the 1900 system counts a 29 February 1900 that never was: serials from 61 on are one day ahead
        LocalDate d = (d1904 ? LocalDate.of(1904, 1, 1) : days < 60 ? LocalDate.of(1899, 12, 31) : LocalDate.of(1899, 12, 30)).plusDays(days);
        String t = two(secs / 3600) + ":" + two(secs / 60 % 60) + (secs % 60 == 0 ? "" : ":" + two(secs % 60));
        return kind == 1 ? d.toString() : kind == 2 ? t : d + " " + t;
    }
    /** A cell's text on one line. */
    static String cell(String v) { return v.indexOf('\n') < 0 && v.indexOf('\r') < 0 && v.indexOf('\t') < 0 ? v : WS.matcher(v).replaceAll(" "); }
    static String two(long n) { return n < 10 ? "0" + n : String.valueOf(n); }
    /** "AB12" -> 28. */
    static int column(String ref) {
        int n = 0;
        for (int i = 0; i < ref.length() && Character.isLetter(ref.charAt(i)); i++) n = Math.min(n * 26 + Character.toUpperCase(ref.charAt(i)) - 'A' + 1, 1 << 20);
        return n;
    }

    // ---- OpenDocument (.odt, .ods, .odp)

    /**
     * Tags and text, scanned by hand (several times faster than the regular expression
     * {@code <(/?)([\w:.-]+)([^>]*?)(/?)>|([^<]+)} it replaces, whose matches it gives): find() steps to the next tag or
     * run of text in s from i to end; group(1) to group(4) then give "/" if a closing tag, its name, its attributes, and
     * "/" if empty ({@code <x/>}); group(5) the text (null for a tag). A "<" that starts no tag (as in {@code <?xml} or
     * {@code <!--}) is passed over, so start() can jump past it.
     */
    static final class Tags {
        final CharSequence s; final int end; int at, start, stop, nameAt, nameEnd, attrEnd; boolean text, close, empty;
        Tags(CharSequence s, int from, int end) { this.s = s; at = from; this.end = end; }
        boolean find() {
            while (at < end) {
                int i = at;
                if (s.charAt(i) != '<') {
                    int j = i + 1;
                    while (j < end && s.charAt(j) != '<') j++;
                    text = true; start = i; stop = at = j;
                    return true;
                }
                int j = i + 1;
                close = j < end && s.charAt(j) == '/';
                if (close) j++;
                int n = j;
                while (n < end && name(s.charAt(n))) n++;
                int gt = n;
                while (gt < end && s.charAt(gt) != '>') gt++;
                if (n == j || gt >= end) { at = i + 1; continue; } // not a tag: the "<" is passed over
                empty = s.charAt(gt - 1) == '/' && gt - 1 >= n;
                text = false; start = i; nameAt = j; nameEnd = n; attrEnd = empty ? gt - 1 : gt; stop = at = gt + 1;
                return true;
            }
            return false;
        }
        static boolean name(char c) { return c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z' || c >= '0' && c <= '9' || c == '_' || c == ':' || c == '.' || c == '-'; }
        int start() { return start; }
        int end() { return stop; }
        String group() { return s.subSequence(start, stop).toString(); }
        String group(int g) {
            if (g == 5) return text ? group() : null;
            if (text) return null;
            switch (g) {
                case 1: return close ? "/" : "";
                case 2: return s.subSequence(nameAt, nameEnd).toString();
                case 3: return s.subSequence(nameEnd, attrEnd).toString();
                default: return empty ? "/" : "";
            }
        }
    }

    static String odf(Map<String, byte[]> z) throws IOException {
        byte[] c = z.get("content.xml");
        if (utf8(z.get("META-INF/manifest.xml")).contains("encryption-data") && (c == null || !utf8(c).trim().startsWith("<")))
            throw new IOException("this file is password-protected"); // its parts are encrypted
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
        Tags m = new Tags(x, 0, x.length());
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
        Charset cs = WIN, doc = WIN; HashMap<Integer, Charset> fonts = new HashMap<>(); int font = -1, plain = -1; boolean table = false; // a font's text can be in a code page of its own
        HashMap<Integer, String> names = new HashMap<>(); StringBuilder name = new StringBuilder(); String face = null; // the fonts that are symbol fonts; the one in use
        int fontsAt = 0; // the font table's own depth
        ArrayDeque<Object[]> outer = new ArrayDeque<>(); // what a group's end brings back: {code page, characters after a \\u, symbol font}
        int depth = 0, skip = -1, uc = 1, drop = 0, n = s.length(), note = -1, noteAt = 0, fn = 0;
        for (int i = 0; i < n; i++) {
            char c = s.charAt(i);
            if (c == '\r' || c == '\n') continue;
            if (hex.size() > 0 && !(c == '\\' && i + 1 < n && s.charAt(i + 1) == '\'')) { o.append(Symbols.text(face, new String(hex.toByteArray(), cs))); hex.reset(); } // multi-byte code pages
            if (c == '{') { depth++; outer.push(new Object[]{cs, uc, face}); continue; }
            if (c == '}') {
                if (depth == skip) { skip = -1; table = false; }
                if (!outer.isEmpty()) { Object[] u = outer.pop(); cs = (Charset) u[0]; uc = (Integer) u[1]; face = (String) u[2]; }
                if (depth == note) { String b = o.substring(Math.min(noteAt, o.length())).strip().replaceAll("\\s+", " "); o.setLength(Math.min(noteAt, o.length())); o.append(b).append(']'); note = -1; }
                depth--; drop = 0; continue;
            }
            if (c != '\\') {
                if (skip < 0) { if (drop > 0) drop--; else { String u = face == null ? null : Symbols.of(face, c); if (u != null) o.append(u); else o.append(c); } }
                else if (table && depth <= fontsAt + 1) { // a font's name, up to its ";"
                    if (c != ';') name.append(c); else { String f = name.toString().trim(); name.setLength(0); if (Symbols.is(f)) names.put(font, f); }
                }
                continue;
            }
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
            if (table && p != null) { if (w.equals("f")) font = p; else if (w.equals("fcharset") && fontPage(p) != 0) fonts.put(font, codePage(fontPage(p))); } // the font table
            if (w.equals("deff") && p != null) plain = p;
            if (skip >= 0) continue;
            switch (w) {
                case "f": case "plain": {
                    int f = w.equals("plain") ? plain : p != null ? p : font; font = f;
                    face = names.get(f); cs = face != null ? StandardCharsets.ISO_8859_1 : fonts.getOrDefault(f, doc); // a symbol font's codes, as they are
                    break;
                }
                case "par": case "line": case "sect": case "page": o.append(note >= 0 ? ' ' : '\n'); break;
                case "tab": o.append('\t'); break;
                case "cell": case "nestcell": trimEnd(o, "\n "); o.append('\t'); break;
                case "row": case "nestrow": trimEnd(o, "\t "); o.append('\n'); break;
                case "ansicpg": if (p != null) cs = doc = codePage(p); break;
                case "uc": if (p != null) uc = Math.max(0, p); break;
                case "u": if (p != null) { char v = (char) (p < 0 ? p + 65536 : p); o.append(face == null && Symbols.coded(v) ? "•" : Symbols.text(face, String.valueOf(v))); drop = uc; } break; // (without its font, as LibreOffice writes them: a list's bullet)
                case "emdash": o.append('\u2014'); break;
                case "endash": o.append('\u2013'); break;
                case "bullet": o.append('\u2022'); break;
                case "lquote": o.append('\u2018'); break;
                case "rquote": o.append('\u2019'); break;
                case "ldblquote": o.append('\u201c'); break;
                case "rdblquote": o.append('\u201d'); break;
                case "fonttbl": table = true; fontsAt = skip = depth; break;
                case "colortbl": case "stylesheet": case "info": case "pict": case "header": case "footer": case "headerl": case "headerr":
                case "footerl": case "footerr": case "listtable": case "listoverridetable": case "rsidtbl": case "generator": case "xmlnstbl": case "themedata":
                case "colorschememapping": case "datastore": case "latentstyles": case "object": case "fldinst":
                    skip = depth; break;
                default: break;
            }
        }
        if (hex.size() > 0) o.append(Symbols.text(face, new String(hex.toByteArray(), cs)));
        return o.toString().replaceAll("[ \\t]+\\n", "\n").trim();
    }
    /** The code page of an RTF font's character set (\fcharsetN); 0 for those that use the document's. */
    static int fontPage(int n) {
        switch (n) {
            case 128: return 932; case 129: return 949; case 134: return 936; case 136: return 950; case 161: return 1253; case 162: return 1254; case 163: return 1258;
            case 177: return 1255; case 178: return 1256; case 186: return 1257; case 204: return 1251; case 222: return 874; case 238: return 1250; default: return 0;
        }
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
    static String doc(Map<String, byte[]> st) throws IOException {
        byte[] w = st.get("WordDocument");
        if (w == null) throw new IOException(st.containsKey("EncryptedPackage") ? "this file is password-protected" : "not a Word document");
        ByteBuffer b = ByteBuffer.wrap(w).order(ByteOrder.LITTLE_ENDIAN);
        int magic = w.length < 0x1AA ? 0 : b.getShort(0) & 0xffff; // 0xA5DC: Word 6 and 95; 0xA59B...: Word 2
        if (magic != 0xA5EC && magic != 0xA5DC && magic != 0xA59B && magic != 0xA59C) throw new IOException("not a Word document");
        int flags = b.getShort(0x0A) & 0xffff;
        if ((flags & 0x0100) != 0) throw new IOException("this file is password-protected");
        if (magic != 0xA5EC || (b.getShort(2) & 0xffff) < 0xC0) throw new IOException("this Word file is too old (Word 95 or earlier)");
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
        StringBuilder raw = new StringBuilder(); ArrayList<int[]> from = new ArrayList<>(); // {where a piece is in the file, its end there, bytes per character, where its text starts}
        for (int k = 0; k < pieces; k++) {
            int cp0 = c.getInt(p + 4 * k), n = Math.min(c.getInt(p + 4 * k + 4), ccp + ftn) - cp0, fc = c.getInt(p + 4 * (pieces + 1) + 8 * k + 2);
            n = Math.min(n, ccp + ftn - raw.length());
            if (n <= 0) continue;
            boolean ansi = (fc & 0x40000000) != 0; // one byte per character (windows-1252) instead of UTF-16
            fc &= 0x3FFFFFFF;
            if (ansi) { fc /= 2; if ((long) fc + n > w.length) throw bad; from.add(new int[]{fc, fc + n, 1, raw.length()}); raw.append(new String(w, fc, n, WIN)); }
            else { if ((long) fc + 2L * n > w.length) throw bad; from.add(new int[]{fc, fc + 2 * n, 2, raw.length()}); raw.append(new String(w, fc, 2 * n, StandardCharsets.UTF_16LE)); }
        }
        // footnotes: where each is cited in the main text (PlcffndRef) and where its text lies in the footnote text (PlcffndTxt)
        int[] refs = plc(t, b.getInt(0xAA), b.getInt(0xAE), 2), txt = plc(t, b.getInt(0xB2), b.getInt(0xB6), 0);
        HashMap<Integer, String> notes = new HashMap<>(), signs = new HashMap<>();
        try { signs(w, t, b, from, raw, signs); } catch (RuntimeException e) { signs.clear(); } // damaged formatting: the text without them
        for (int k = 0; k + 1 < refs.length && k + 1 < txt.length; k++) {
            long a = (long) ccp + txt[k], z = Math.min((long) ccp + txt[k + 1], raw.length());
            if (a >= ccp && a < z) notes.put(refs[k], (notes.size() + 1) + ": " + docText(raw.subSequence((int) a, (int) z), (int) (z - a), Map.of(), Map.of()).replaceAll("\\s+", " ").trim());
        }
        return docText(raw, Math.min(ccp, raw.length()), notes, signs);
    }
    /**
     * The characters of an old Word file that are signs of a symbol font, by where they are in its text: those put in
     * with Insert > Symbol (the text has a "(" there; sprmCSymbol names the font and the sign), and those in a run in
     * such a font. The formatting is in pages of 512 bytes (PlcfBteChpx), the names of the fonts in SttbfFfn.
     */
    private static void signs(byte[] w, byte[] t, ByteBuffer b, List<int[]> pieces, CharSequence raw, Map<Integer, String> out) {
        int f = b.getInt(0x112), fl = b.getInt(0x116), at = b.getInt(0xFA), al = b.getInt(0xFE);
        if (f < 0 || fl < 4 || (long) f + fl > t.length || at < 0 || al < 8 || (long) at + al > t.length) return;
        ByteBuffer c = ByteBuffer.wrap(t).order(ByteOrder.LITTLE_ENDIAN);
        ArrayList<String> fonts = new ArrayList<>();
        for (int p = f + 4, n = c.getShort(f) & 0xffff; fonts.size() < n && p < f + fl; p += 1 + (t[p] & 255)) {
            StringBuilder s = new StringBuilder();
            for (int q = p + 40; q + 1 < Math.min(f + fl, p + 1 + (t[p] & 255)) && c.getShort(q) != 0; q += 2) s.append((char) c.getShort(q));
            fonts.add(s.toString());
        }
        if (fonts.stream().noneMatch(Symbols::is)) return;
        int pages = (al - 4) / 8;
        for (int k = 0; k < pages; k++) {
            long pg = (c.getInt(at + 4 * (pages + 1) + 4 * k) & 0x3FFFFFL) * 512;
            if (pg + 512 > w.length) continue;
            int o = (int) pg, runs = w[o + 511] & 255;
            for (int r = 0; r < runs && 4 * (runs + 1) + r < 511; r++) {
                int g = (w[o + 4 * (runs + 1) + r] & 255) * 2, end = g + 1 + (w[o + g] & 255); if (g == 0 || end > 511) continue;
                int font = -1, sign = -1;
                for (int q = g + 1; q + 2 < end; ) { // its properties that differ from its style's
                    int op = b.getShort(o + q) & 0xffff, kind = op >> 13; q += 2;
                    int len = kind < 2 ? 1 : kind == 3 ? 4 : kind == 7 ? 3 : kind == 6 ? 1 + (w[o + q] & 255) : 2;
                    if (q + len > end) break;
                    if (op == 0x6A09) { font = b.getShort(o + q) & 0xffff; sign = b.getShort(o + q + 2) & 0xffff; }
                    else if (op == 0x4A4F && sign < 0) font = b.getShort(o + q) & 0xffff;
                    q += len;
                }
                String face = font >= 0 && font < fonts.size() ? fonts.get(font) : null;
                if (sign < 0 && !Symbols.is(face)) continue;
                int a = b.getInt(o + 4 * r), z = b.getInt(o + 4 * r + 4);
                for (int[] pc : pieces) for (int x = Math.max(a, pc[0]); x < Math.min(z, pc[1]); x += pc[2]) {
                    int cp = pc[3] + (x - pc[0]) / pc[2]; char ch = raw.charAt(cp);
                    String u = sign >= 0 ? ch == '(' ? Symbols.of(face, sign) : null : ch >= ' ' ? Symbols.of(face, ch) : null;
                    if (u != null) out.put(cp, u); else if (sign >= 0 && ch == '(') out.put(cp, sign >= 0xE000 && sign <= 0xF8FF || sign < 0x20 ? "\u25AF" : String.valueOf((char) sign));
                }
            }
        }
    }
    /** The characters of Word's text: fields show their results, cells are tab-separated, cited footnotes and symbols come in place. */
    static String docText(CharSequence raw, int n, Map<Integer, String> notes, Map<Integer, String> signs) {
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
                default: if (signs.containsKey(k)) o.append(signs.get(k)); else if (ch >= ' ' || ch == '\t') o.append(ch); // pictures, objects and note marks are control characters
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
    /** The streams of a Compound File (the container of old Office files and Outlook messages): top-level ones by name, others as "storage/name". */
    static Map<String, byte[]> cfb(byte[] f) throws IOException { return cfb(new PdfLite.Buf(ByteBuffer.wrap(f))); }
    /**
     * A compound file's streams by path ("storage/name"). Read where the file is: each stream is read from its sectors
     * only when a reader asks for it, so pictures and videos inside an old Office file never take memory. A stream
     * that is damaged or over CAP throws UncheckedIOException when asked for.
     */
    static Map<String, byte[]> cfb(PdfLite.Buf f) throws IOException {
        IOException bad = new IOException("the file is damaged");
        if (f.n < 512) throw new IOException("not a valid Office file");
        byte[] head = new byte[512]; f.get(0, head, 0, 512);
        ByteBuffer b = ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN);
        if (b.getLong(0) != OLE) throw new IOException("not a valid Office file");
        int shift = b.getShort(0x1E), nFat = b.getInt(0x2C), cutoff = b.getInt(0x38), ss = shift == 9 || shift == 12 ? 1 << shift : 0, per = ss / 4;
        if (ss == 0 || nFat < 0 || nFat > f.n / ss + 1) throw bad;
        int[] fatSecs = new int[nFat]; int got = 0;
        for (int k = 0; k < 109 && got < nFat; k++) fatSecs[got++] = b.getInt(0x4C + 4 * k);
        byte[] sec = new byte[ss]; ByteBuffer sb = ByteBuffer.wrap(sec).order(ByteOrder.LITTLE_ENDIAN);
        for (int d = b.getInt(0x44), guard = 0; d >= 0 && got < nFat && guard++ <= nFat; ) { // the rest of the sector list
            f.get(sector(d, ss, f.n), sec, 0, ss);
            for (int k = 0; k < per - 1 && got < nFat; k++) fatSecs[got++] = sb.getInt(4 * k);
            d = sb.getInt(ss - 4);
        }
        int[] fat = new int[got * per];
        for (int k = 0; k < got; k++) { f.get(sector(fatSecs[k], ss, f.n), sec, 0, ss); for (int j = 0; j < per; j++) fat[k * per + j] = sb.getInt(4 * j); }
        byte[] dir = chain(f, fat, b.getInt(0x30), ss, ss, -1);
        if (dir.length < 128) throw bad;
        ByteBuffer d = ByteBuffer.wrap(dir).order(ByteOrder.LITTLE_ENDIAN);
        PdfLite.Buf mini = new PdfLite.Buf(ByteBuffer.wrap(chain(f, fat, d.getInt(0x74), ss, ss, size(d, 0, ss))));
        byte[] mf = chain(f, fat, b.getInt(0x3C), ss, ss, -1);
        int[] mfat = new int[mf.length / 4];
        ByteBuffer.wrap(mf).order(ByteOrder.LITTLE_ENDIAN).asIntBuffer().get(mfat);
        Streams out = new Streams(w -> {
            if (w[1] > CAP) throw new IOException("the file is too large to open here");
            return w[1] < cutoff ? chain(mini, mfat, (int) w[0], 64, 0, w[1]) : chain(f, fat, (int) w[0], ss, ss, w[1]);
        });
        ArrayDeque<Object[]> todo = new ArrayDeque<>(); // {entry, path}: each storage's children are a tree of siblings
        todo.push(new Object[]{d.getInt(0x4C), ""});
        long total = 0;
        for (int guard = 0; !todo.isEmpty() && guard < 100000; guard++) {
            Object[] t = todo.pop(); int id = (Integer) t[0]; String path = (String) t[1];
            if (id < 0 || id >= dir.length / 128) continue;
            int e = id * 128;
            todo.push(new Object[]{d.getInt(e + 0x44), path}); todo.push(new Object[]{d.getInt(e + 0x48), path});
            int nl = d.getShort(e + 0x40);
            if (nl < 2 || nl > 64) continue;
            String name = path + new String(dir, e, nl - 2, StandardCharsets.UTF_16LE);
            if (dir[e + 0x42] == 1) { if (path.length() < 400) todo.push(new Object[]{d.getInt(e + 0x4C), name + "/"}); continue; } // a storage
            if (dir[e + 0x42] != 2) continue;
            long size = size(d, e, ss);
            if (size < 0 || (total += size) > 2L * f.n + (1 << 20)) throw bad;
            long[] at = {d.getInt(e + 0x74), size};
            String usual = null; if (path.isEmpty()) for (String s : STREAMS) if (s.equalsIgnoreCase(name) && !s.equals(name)) usual = s;
            if (usual != null) out.where.putIfAbsent(usual, at); else out.where.put(name, at);
        }
        return out;
    }
    /** The streams readers look for by name: capitals don't matter in these names (Crystal Reports writes WORKBOOK). */
    private static final List<String> STREAMS = List.of("WordDocument", "0Table", "1Table", "Workbook", "Book", "PowerPoint Document", "Current User", "Pictures", "EncryptedPackage");
    interface Load { byte[] get(long[] w) throws IOException; }
    /** Streams by path, each read when first asked for. */
    static final class Streams extends java.util.AbstractMap<String, byte[]> {
        final LinkedHashMap<String, long[]> where = new LinkedHashMap<>(); final HashMap<String, byte[]> got = new HashMap<>(); final Load load;
        Streams(Load load) { this.load = load; }
        @Override public boolean containsKey(Object k) { return where.containsKey(k); }
        @Override public java.util.Set<String> keySet() { return where.keySet(); }
        @Override public int size() { return where.size(); }
        @Override public byte[] get(Object k) {
            long[] w = where.get(k);
            if (w == null) return null;
            byte[] v = got.get(k);
            if (v == null) { try { v = load.get(w); } catch (IOException e) { throw new java.io.UncheckedIOException(e); } got.put((String) k, v); }
            return v;
        }
        @Override public java.util.Set<Entry<String, byte[]>> entrySet() {
            java.util.LinkedHashSet<Entry<String, byte[]>> s = new java.util.LinkedHashSet<>();
            for (String k : where.keySet()) s.add(new java.util.AbstractMap.SimpleImmutableEntry<String, byte[]>(k, null) { @Override public byte[] getValue() { return Streams.this.get(k); } });
            return s;
        }
    }
    static long sector(int s, int ss, long n) throws IOException {
        long off = (long) (s + 1) * ss;
        if (s < 0 || off + ss > n) throw new IOException("the file is damaged");
        return off;
    }
    static long size(ByteBuffer d, int e, int ss) { return ss == 512 ? d.getInt(e + 0x78) & 0xffffffffL : d.getLong(e + 0x78); }
    /** The bytes of a sector chain: next holds each sector's successor; size < 0 reads to the chain's end. */
    static byte[] chain(PdfLite.Buf src, int[] next, int start, int unit, long base, long size) throws IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream(); byte[] sec = new byte[unit];
        for (int s = start, k = 0; s >= 0 && s < next.length && (size < 0 || o.size() < size); s = next[s]) {
            if (++k > next.length) throw new IOException("the file is damaged");
            long off = base + (long) s * unit;
            if (off >= src.n) break;
            int len = (int) Math.min(unit, src.n - off);
            src.get(off, sec, 0, len); o.write(sec, 0, len);
            if (o.size() > CAP + unit) throw new IOException("the file is too large to open here");
        }
        byte[] r = o.toByteArray();
        return size >= 0 && r.length > size ? Arrays.copyOf(r, (int) size) : r;
    }

    /** Old Office files (Word, Excel, PowerPoint 97-2003), told apart by their streams. */
    static String ole(Map<String, byte[]> st) throws IOException {
        if (st.containsKey("WordDocument")) return doc(st);
        if (st.containsKey("Workbook") || st.containsKey("Book")) return xls(st);
        if (st.containsKey("PowerPoint Document")) return ppt(st);
        if (st.containsKey("EncryptedPackage")) throw new IOException("this file is password-protected");
        throw new IOException("this kind of Office file can't be opened here");
    }

    // ---- old Excel (.xls)

    static int u16(byte[] w, int i) { return (w[i] & 0xff) | (w[i + 1] & 0xff) << 8; }
    /** Old Excel workbooks (Excel 97-2003, and Excel 5/95): visible sheets as for .xlsx, dates as dates, formulas by their last result. */
    /** An old Excel workbook's globals: its sheets {start, hidden, type, name}, shared strings, styles, text encoding, date system. */
    static final class Xls { byte[] w; boolean biff8, d1904; Charset cs; ArrayList<Object[]> sheets; List<String> sst; Styles styles; }
    static String xls(Map<String, byte[]> st) throws IOException {
        Xls x = xlsBook(st);
        StringBuilder o = new StringBuilder();
        for (Object[] sh : x.sheets) {
            if ((Integer) sh[1] != 0 || (Integer) sh[2] != 0) continue; // hidden, or a chart or macro sheet
            o.append(o.length() > 0 ? "\n" : "").append("— ").append(sh[3]).append(" —\n");
            lines(xlsSheet(x.w, (Integer) sh[0], x.biff8, x.cs, x.sst, x.styles, x.d1904), o);
        }
        return o.toString().replaceAll("[ \\t]+\\n", "\n").trim();
    }
    static Xls xlsBook(Map<String, byte[]> st) throws IOException {
        byte[] w = st.containsKey("Workbook") ? st.get("Workbook") : st.get("Book");
        if (w == null) throw new IOException("not an Excel workbook");
        ByteBuffer b = ByteBuffer.wrap(w).order(ByteOrder.LITTLE_ENDIAN);
        boolean biff8 = true, d1904 = false; Charset cs = WIN;
        ArrayList<Object[]> sheets = new ArrayList<>(); ArrayList<Integer> xf = new ArrayList<>(); HashMap<Integer, String> fmt = new HashMap<>(); List<String> sst = List.of();
        for (int p = 0; p + 4 <= w.length; ) { // the workbook globals, up to their EOF record
            int type = u16(w, p), len = u16(w, p + 2), d = p + 4, end = d + len;
            if (end > w.length) break;
            p = end;
            if (type == 0x0809) { if (len >= 2) biff8 = u16(w, d) >= 0x0600; }
            else if (type == 0x000A) break;
            else if (type == 0x002F) throw new IOException("this file is password-protected");
            else if (type == 0x0042 && len >= 2) { int cp = u16(w, d); if (cp != 1200) cs = codePage(cp); }
            else if (type == 0x0022 && len >= 2) d1904 = u16(w, d) != 0;
            else if (type == 0x0085 && len >= 8) { // a sheet: where it starts, hidden or not, its type, its name
                int cch = w[d + 6] & 0xff;
                sheets.add(new Object[]{b.getInt(d), w[d + 4] & 3, w[d + 5] & 0xff, biff8 ? chars(w, d + 8, cch, (w[d + 7] & 1) != 0, end) : bytes(w, d + 7, cch, end, cs)});
            }
            else if (type == 0x041E && len >= 3) fmt.put(u16(w, d), biff8 ? xlString(w, d + 2, end) : bytes(w, d + 3, w[d + 2] & 0xff, end, cs));
            else if (type == 0x00E0 && len >= 4) xf.add(u16(w, d + 2));
            else if (type == 0x00FC && len >= 8) { // shared strings, continued in CONTINUE records
                ByteArrayOutputStream t = new ByteArrayOutputStream(); ArrayList<Integer> cuts = new ArrayList<>();
                t.write(w, d, len);
                while (p + 4 <= w.length && u16(w, p) == 0x003C && p + 4 + u16(w, p + 2) <= w.length) { cuts.add(t.size()); t.write(w, p + 4, u16(w, p + 2)); p += 4 + u16(w, p + 2); }
                sst = sst(t.toByteArray(), cuts.stream().mapToInt(Integer::intValue).toArray());
            }
        }
        int[] ks = new int[xf.size()]; String[] codes = new String[xf.size()];
        for (int i = 0; i < ks.length; i++) { ks[i] = fmtKind(xf.get(i), fmt.get(xf.get(i))); codes[i] = fmt.containsKey(xf.get(i)) ? fmt.get(xf.get(i)) : NumFmt.builtin(xf.get(i)); }
        Xls x = new Xls();
        x.w = w; x.biff8 = biff8; x.d1904 = d1904; x.cs = cs; x.sheets = sheets; x.sst = sst; x.styles = new Styles(ks, codes);
        return x;
    }
    /** A sheet's cells by row and column (from 0), from its BOF record to its EOF record (charts inside are skipped). */
    static TreeMap<Integer, TreeMap<Integer, String>> xlsSheet(byte[] w, int pos, boolean biff8, Charset cs, List<String> sst, Styles kinds, boolean d1904) {
        TreeMap<Integer, TreeMap<Integer, String>> rows = new TreeMap<>();
        ByteBuffer b = ByteBuffer.wrap(w).order(ByteOrder.LITTLE_ENDIAN);
        int depth = 0, fr = -1, fc = -1; // a formula whose text result follows in a STRING record
        for (int p = pos; p >= 0 && p <= w.length - 4; ) {
            int type = u16(w, p), len = u16(w, p + 2), d = p + 4, end = d + len;
            if (end > w.length) break;
            p = end;
            if (type == 0x0809) { depth++; continue; }
            if (type == 0x000A) { if (--depth <= 0) break; continue; }
            if (depth != 1) continue;
            if (type == 0x0207) { if (fr >= 0) put(rows, fr, fc, biff8 ? xlString(w, d, end) : bytes(w, d + 2, len >= 2 ? u16(w, d) : 0, end, cs)); fr = -1; continue; }
            if (len < 6) continue;
            int r = u16(w, d), c = u16(w, d + 2), x = u16(w, d + 4);
            switch (type) {
                case 0x00FD: if (len >= 10) { int i = b.getInt(d + 6); put(rows, r, c, i >= 0 && i < sst.size() ? sst.get(i) : ""); } break; // LABELSST
                case 0x0204: case 0x00D6: put(rows, r, c, biff8 ? xlString(w, d + 6, end) : bytes(w, d + 8, len >= 8 ? u16(w, d + 6) : 0, end, cs)); break; // LABEL, RSTRING
                case 0x0203: if (len >= 14) put(rows, r, c, xnum(b.getDouble(d + 6), x, kinds, d1904)); break; // NUMBER
                case 0x027E: if (len >= 10) put(rows, r, c, xnum(rk(b.getInt(d + 6)), x, kinds, d1904)); break; // RK
                case 0x00BD: for (int k = 0, q = d + 4; q + 6 <= end - 2; k++, q += 6) put(rows, r, c + k, xnum(rk(b.getInt(q + 2)), u16(w, q), kinds, d1904)); break; // MULRK
                case 0x0205: if (len >= 8) put(rows, r, c, w[d + 7] != 0 ? err(w[d + 6] & 0xff) : w[d + 6] != 0 ? "TRUE" : "FALSE"); break; // BOOLERR
                case 0x0006: // FORMULA: its last result
                    if (len < 14) break;
                    if (u16(w, d + 12) != 0xFFFF) put(rows, r, c, xnum(b.getDouble(d + 6), x, kinds, d1904));
                    else if (w[d + 6] == 0) { fr = r; fc = c; }
                    else if (w[d + 6] == 1) put(rows, r, c, w[d + 8] != 0 ? "TRUE" : "FALSE");
                    else if (w[d + 6] == 2) put(rows, r, c, err(w[d + 8] & 0xff));
                    break;
                default: break;
            }
        }
        return rows;
    }
    static void put(TreeMap<Integer, TreeMap<Integer, String>> rows, int r, int c, String v) { if (v != null && !v.isEmpty()) rows.computeIfAbsent(r, k -> new TreeMap<>()).put(c, v); }
    /** Rows as lines of tab-separated cells; at most two blank lines for a gap of empty rows. */
    static void lines(TreeMap<Integer, TreeMap<Integer, String>> rows, StringBuilder o) {
        int prev = -1;
        for (Map.Entry<Integer, TreeMap<Integer, String>> e : rows.entrySet()) {
            StringBuilder line = new StringBuilder(); int col = -1;
            for (Map.Entry<Integer, String> c : e.getValue().entrySet()) {
                line.append("\t".repeat(Math.max(0, Math.min(256, col < 0 ? c.getKey() : c.getKey() - col)))).append(cell(c.getValue()));
                col = c.getKey();
            }
            if (prev >= 0) o.append("\n".repeat(Math.max(0, Math.min(2, e.getKey() - prev - 1))));
            o.append(line).append('\n');
            prev = e.getKey();
        }
    }
    /** An Excel number: as a date or time when its cell style says so, else as in General format. */
    static String xnum(double v, int x, Styles kinds, boolean d1904) {
        int k = kinds.kind(x);
        String s = k > 0 ? serial(v, k, d1904) : k == 0 ? NumFmt.format(v, kinds.code(x)) : null;
        return s != null ? s : Double.isFinite(v) ? decimal(BigDecimal.valueOf(v)) : "#NUM!";
    }
    /** An RK number: 30 bits of an integer or of a double's top bits, maybe divided by 100. */
    static double rk(int v) { double d = (v & 2) != 0 ? v >> 2 : Double.longBitsToDouble((long) (v & 0xFFFFFFFC) << 32); return (v & 1) != 0 ? d / 100 : d; }
    static String err(int e) {
        switch (e) { case 0x00: return "#NULL!"; case 0x07: return "#DIV/0!"; case 0x0F: return "#VALUE!"; case 0x17: return "#REF!"; case 0x1D: return "#NAME?"; case 0x24: return "#NUM!"; case 0x2A: return "#N/A"; default: return "#ERROR"; }
    }
    /** A BIFF8 string with a 16-bit length and an option byte (8- or 16-bit characters). */
    static String xlString(byte[] w, int d, int end) { return d + 3 > end ? "" : chars(w, d + 3, u16(w, d), (w[d + 2] & 1) != 0, end); }
    static String chars(byte[] w, int p, int cch, boolean wide, int end) {
        int n = Math.max(0, Math.min(cch, (end - p) / (wide ? 2 : 1)));
        return n == 0 ? "" : new String(w, p, n * (wide ? 2 : 1), wide ? StandardCharsets.UTF_16LE : StandardCharsets.ISO_8859_1);
    }
    static String bytes(byte[] w, int p, int cch, int end, Charset cs) { int n = Math.max(0, Math.min(cch, end - p)); return n == 0 ? "" : new String(w, p, n, cs); }
    /**
     * The shared strings: d is the SST record with its CONTINUE records appended, cuts where each CONTINUE begins.
     * A string's characters may run on into the next record, which then starts with a new option byte (8- or 16-bit).
     */
    static List<String> sst(byte[] d, int[] cuts) {
        ArrayList<String> out = new ArrayList<>();
        int n = d.length, p = 8, ci = 0, count = n >= 8 ? ByteBuffer.wrap(d).order(ByteOrder.LITTLE_ENDIAN).getInt(4) : 0;
        while (out.size() < count && p + 3 <= n) {
            int cch = u16(d, p), fl = d[p + 2] & 0xff, runs = 0, ext = 0;
            p += 3;
            if ((fl & 8) != 0 && p + 2 <= n) { runs = u16(d, p); p += 2; }
            if ((fl & 4) != 0 && p + 4 <= n) { ext = ByteBuffer.wrap(d, p, 4).order(ByteOrder.LITTLE_ENDIAN).getInt(); p += 4; }
            boolean wide = (fl & 1) != 0;
            StringBuilder s = new StringBuilder(Math.min(cch, 4096));
            while (s.length() < cch && p < n) {
                while (ci < cuts.length && cuts[ci] < p) ci++;
                if (ci < cuts.length && cuts[ci] == p) { wide = (d[p] & 1) != 0; p++; ci++; continue; }
                int lim = ci < cuts.length ? cuts[ci] : n;
                if (!wide) s.append((char) (d[p++] & 0xff));
                else if (p + 2 <= lim) { s.append((char) u16(d, p)); p += 2; }
                else p = lim;
            }
            long next = (long) p + 4L * runs + Math.max(0, ext); // formatting runs and East Asian phonetic data
            if (next > n) { out.add(s.toString()); break; }
            p = (int) next;
            out.add(s.toString());
        }
        return out;
    }

    // ---- old PowerPoint (.ppt)

    /** Old PowerPoint slides (97-2003): each slide's placeholder text, then its other text boxes, in slide order. */
    static String ppt(Map<String, byte[]> st) throws IOException {
        byte[] p = st.get("PowerPoint Document"), cu = st.get("Current User");
        if (p == null) throw new IOException("not a PowerPoint file");
        ByteBuffer b = ByteBuffer.wrap(p).order(ByteOrder.LITTLE_ENDIAN);
        HashMap<Integer, Integer> persist = new HashMap<>(); int doc = -1;
        if (cu != null && cu.length >= 20) { // Current User -> the newest edit -> the persist directory (newer entries win)
            ByteBuffer c = ByteBuffer.wrap(cu).order(ByteOrder.LITTLE_ENDIAN);
            if (c.getInt(12) == 0xF3D1C4DF) throw new IOException("this file is password-protected");
            for (int e = c.getInt(16), guard = 0; e > 0 && e <= p.length - 28 && guard < 1000; guard++) {
                if (u16(p, e + 2) != 0x0FF5) break;
                if (doc < 0) doc = b.getInt(e + 24);
                int q = b.getInt(e + 20);
                if (q >= 0 && q <= p.length - 8 && u16(p, q + 2) == 0x1772) {
                    long end = Math.min(p.length, q + 8L + (b.getInt(q + 4) & 0xffffffffL));
                    for (int r = q + 8; r + 4 <= end; ) {
                        int h = b.getInt(r), id = h & 0xFFFFF, k = h >>> 20;
                        r += 4;
                        for (int i = 0; i < k && r + 4 <= end; i++, r += 4) persist.putIfAbsent(id + i, b.getInt(r));
                    }
                }
                int prev = b.getInt(e + 16);
                if (prev == e) break;
                e = prev;
            }
        }
        ArrayList<Integer> refs = new ArrayList<>(); ArrayList<List<String>> texts = new ArrayList<>();
        Integer d0 = persist.get(doc);
        if (d0 != null && d0 >= 0 && d0 <= p.length - 8 && u16(p, d0 + 2) == 0x03E8) slideList(b, p, d0, refs, texts);
        for (int q = 0; refs.isEmpty() && q + 8 <= p.length; ) { // no usable edit history: the first document record
            long l = b.getInt(q + 4) & 0xffffffffL;
            if (u16(p, q + 2) == 0x03E8) slideList(b, p, q, refs, texts);
            if (q + 8 + l > p.length) break;
            q += 8 + (int) l;
        }
        StringBuilder o = new StringBuilder();
        for (int k = 0; k < refs.size(); k++) {
            List<String> t = texts.get(k);
            Integer so = persist.get(refs.get(k));
            if (so != null && so >= 0 && so <= p.length - 8 && u16(p, so + 2) == 0x03EE) {
                ArrayList<String> box = new ArrayList<>();
                boxes(b, p, so, false, box, 0);
                for (String x : box) if (!t.contains(x)) t.add(x);
            }
            o.append(o.length() > 0 ? "\n\n" : "").append("— Slide ").append(k + 1).append(" —");
            for (String x : t) o.append('\n').append(x);
        }
        return o.toString().replaceAll("[ \\t]+\\n", "\n").trim();
    }
    /** The document's slide list (SlideListWithText, instance 0): each slide's reference and placeholder text. */
    static void slideList(ByteBuffer b, byte[] p, int doc, List<Integer> refs, List<List<String>> texts) {
        long end = Math.min(p.length, doc + 8L + (b.getInt(doc + 4) & 0xffffffffL));
        for (int q = doc + 8; q + 8 <= end; ) {
            long len = b.getInt(q + 4) & 0xffffffffL;
            if (u16(p, q + 2) == 0x0FF0 && u16(p, q) >>> 4 == 0) {
                long e2 = Math.min(end, q + 8 + len);
                for (int r = q + 8; r + 8 <= e2; ) {
                    int t = u16(p, r + 2); long l = b.getInt(r + 4) & 0xffffffffL;
                    if (t == 0x03F3 && r + 12 <= e2) { refs.add(b.getInt(r + 8)); texts.add(new ArrayList<>()); }
                    else if ((t == 0x0FA0 || t == 0x0FA8) && !texts.isEmpty()) { String s = pptText(p, r + 8, (int) Math.min(l, e2 - r - 8), t == 0x0FA0); if (!s.isEmpty()) texts.get(texts.size() - 1).add(s); }
                    if (r + 8 + l > e2) break;
                    r += 8 + (int) l;
                }
            }
            if (q + 8 + len > end) break;
            q += 8 + (int) len;
        }
    }
    /** Text in text boxes (ClientTextbox records) anywhere inside the record at "at". */
    static void boxes(ByteBuffer b, byte[] p, int at, boolean inBox, List<String> out, int depth) {
        int type = u16(p, at + 2);
        long end = Math.min(p.length, at + 8L + (b.getInt(at + 4) & 0xffffffffL));
        if (type == 0x0FA0 || type == 0x0FA8) { if (inBox) { String s = pptText(p, at + 8, (int) (end - at - 8), type == 0x0FA0); if (!s.isEmpty()) out.add(s); } return; }
        if ((u16(p, at) & 0xF) != 0xF || depth > 40) return; // an atom
        for (int q = at + 8; q + 8 <= end; ) {
            long l = b.getInt(q + 4) & 0xffffffffL;
            boxes(b, p, q, inBox || type == 0xF00D, out, depth + 1);
            if (q + 8 + l > end) break;
            q += 8 + (int) l;
        }
    }
    static String pptText(byte[] p, int at, int len, boolean wide) {
        if (len <= 0 || at + len > p.length) return "";
        String s = wide ? new String(p, at, len & ~1, StandardCharsets.UTF_16LE) : new String(p, at, len, StandardCharsets.ISO_8859_1);
        return s.replace('\r', '\n').replace('\u000B', '\n').trim();
    }

    // ---- web pages, e-mail (.eml, Outlook .msg) and saved web pages (.mht)

    private static final Pattern META = Pattern.compile("(?i)<meta[^>]+charset\\s*=\\s*[\"']?([\\w.:-]+)");
    /** A web page's text: the charset from the caller, a byte-order mark or a <meta> tag, else UTF-8 when valid, else windows-1252. */
    static String webText(byte[] b, String cs) {
        if (b.length >= 3 && (b[0] & 0xff) == 0xEF && (b[1] & 0xff) == 0xBB && (b[2] & 0xff) == 0xBF) return new String(b, 3, b.length - 3, StandardCharsets.UTF_8);
        if (b.length >= 2 && (b[0] & 0xff) == 0xFF && (b[1] & 0xff) == 0xFE) return new String(b, 2, b.length - 2, StandardCharsets.UTF_16LE);
        if (b.length >= 2 && (b[0] & 0xff) == 0xFE && (b[1] & 0xff) == 0xFF) return new String(b, 2, b.length - 2, StandardCharsets.UTF_16BE);
        if (cs == null) { Matcher m = META.matcher(new String(b, 0, Math.min(b.length, 4096), StandardCharsets.ISO_8859_1)); if (m.find()) cs = m.group(1); }
        return decodeText(b, cs);
    }
    /** Bytes in the named charset; without one (or an unknown one, or plain ASCII), UTF-8 when valid, else windows-1252. */
    static String decodeText(byte[] b, String cs) {
        if (cs != null) try { Charset c = Charset.forName(cs.trim()); if (!c.equals(StandardCharsets.US_ASCII)) return new String(b, c); } catch (RuntimeException ignored) { }
        try { return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(b)).toString(); } catch (java.nio.charset.CharacterCodingException e) { return new String(b, WIN); }
    }

    /** An e-mail (.eml) or saved web page (.mht): header lines, the readable body (plain text preferred), and for e-mail the attachments. */
    static void mime(byte[] raw, Out o, boolean mail) {
        String m = new String(raw, StandardCharsets.ISO_8859_1); // bytes as chars, one to one
        Map<String, String> h = headers(split(m)[0]);
        StringBuilder t = new StringBuilder();
        if (mail) for (String[] k : new String[][]{{"from", "From"}, {"to", "To"}, {"cc", "Cc"}, {"date", "Date"}, {"subject", "Subject"}})
            if (h.containsKey(k[0])) t.append(k[1]).append(": ").append(words(h.get(k[0]))).append('\n');
        if (!mail) {
            if (h.containsKey("subject")) t.append(words(h.get("subject"))).append('\n');
            String url = h.get("snapshot-content-location");
            if (url != null) t.append("Saved from ").append(url).append('\n');
        }
        StringBuilder body = new StringBuilder();
        walk(m, o, body, new boolean[1], 0, false, mail);
        o.text = (t + (t.length() > 0 && body.length() > 0 ? "\n" : "") + body).trim();
    }
    /** A message or part: {headers, body}. */
    static String[] split(String raw) {
        int a = raw.indexOf("\r\n\r\n"), b = raw.indexOf("\n\n");
        if (a >= 0 && (b < 0 || a < b)) return new String[]{raw.substring(0, a), raw.substring(a + 4)};
        if (b >= 0) return new String[]{raw.substring(0, b), raw.substring(b + 2)};
        return new String[]{raw, ""};
    }
    /** Header fields by lower-case name (the first of each), folded lines joined. */
    static Map<String, String> headers(String h) {
        HashMap<String, String> out = new HashMap<>();
        for (String line : h.replaceAll("\\r?\\n[ \\t]+", " ").split("\\r?\\n")) {
            int c = line.indexOf(':');
            if (c > 0) out.putIfAbsent(line.substring(0, c).trim().toLowerCase(Locale.ROOT), line.substring(c + 1).trim());
        }
        return out;
    }
    private static final Pattern WORD = Pattern.compile("=\\?([^?\\s]+)\\?([bBqQ])\\?([^?\\s]*)\\?=");
    /** A header's text: raw UTF-8 bytes and RFC 2047 encoded words (=?utf-8?B?...?=) decoded. */
    static String words(String s) {
        if (s == null) return null;
        s = decodeText(s.getBytes(StandardCharsets.ISO_8859_1), null).replaceAll("(\\?=)\\s+(=\\?)", "$1$2");
        Matcher m = WORD.matcher(s);
        StringBuilder o = new StringBuilder(); int last = 0;
        while (m.find()) {
            o.append(s, last, m.start());
            last = m.end();
            try {
                Charset cs = Charset.forName(m.group(1).replaceAll("\\*.*", ""));
                byte[] b = m.group(2).equalsIgnoreCase("B") ? java.util.Base64.getMimeDecoder().decode(m.group(3)) : qp(m.group(3).replace('_', ' '));
                o.append(new String(b, cs));
            } catch (RuntimeException e) { o.append(m.group()); }
        }
        return o.append(s.substring(last)).toString();
    }
    /** A parameter of a structured header (Content-Type, Content-Disposition), plain, quoted or RFC 2231 encoded. */
    static String param(String header, String name) {
        Matcher m = Pattern.compile("(?i);\\s*" + Pattern.quote(name) + "(\\*?)\\s*=\\s*(\"([^\"\\\\]*(?:\\\\.[^\"\\\\]*)*)\"|[^;\\s]+)").matcher(header);
        if (!m.find()) { // a long one, in numbered pieces (RFC 2231): filename*0*=UTF-8''a%20; filename*1=b.pdf
            StringBuilder all = new StringBuilder(); boolean coded = false;
            for (int k = 0; k < 100; k++) {
                Matcher p = Pattern.compile("(?i);\\s*" + Pattern.quote(name) + "\\*" + k + "(\\*?)\\s*=\\s*(?:\"([^\"]*)\"|([^;\\s]+))").matcher(header);
                if (!p.find()) break;
                String v = p.group(2) != null ? p.group(2) : p.group(3); boolean c = !p.group(1).isEmpty();
                coded |= c; all.append(c ? v : v.replace("%", "%25"));
            }
            if (all.length() == 0) return null;
            String v = all.toString();
            return coded ? param(";x*=\"" + v + "\"", "x") : words(v.replace("%25", "%"));
        }
        String v = m.group(3) != null ? m.group(3).replaceAll("\\\\(.)", "$1") : m.group(2);
        int a = v.indexOf('\''), b = a < 0 ? -1 : v.indexOf('\'', a + 1);
        if (!m.group(1).isEmpty() && b > a) // charset'language'percent-encoded
            try { return new String(qp(v.substring(b + 1).replace('%', '=')), Charset.forName(a == 0 ? "UTF-8" : v.substring(0, a))); } catch (RuntimeException e) { return v.substring(b + 1); }
        return words(v);
    }
    /** Quoted-printable: =XX bytes, soft line breaks dropped (chars are bytes, one to one). */
    static byte[] qp(String s) {
        ByteArrayOutputStream o = new ByteArrayOutputStream(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '=' && i + 1 < s.length()) {
                char a = s.charAt(i + 1);
                if (a == '\r' || a == '\n') { i += a == '\r' && i + 2 < s.length() && s.charAt(i + 2) == '\n' ? 2 : 1; continue; }
                if (i + 2 < s.length() && Character.digit(a, 16) >= 0 && Character.digit(s.charAt(i + 2), 16) >= 0) { o.write(Character.digit(a, 16) * 16 + Character.digit(s.charAt(i + 2), 16)); i += 2; continue; }
            }
            o.write(c & 0xff);
        }
        return o.toByteArray();
    }
    /** A part's bytes, undoing its transfer encoding. */
    static byte[] content(Map<String, String> h, String body) {
        String te = h.getOrDefault("content-transfer-encoding", "").trim().toLowerCase(Locale.ROOT);
        if (te.equals("base64")) try { return java.util.Base64.getMimeDecoder().decode(body.replaceAll("[^A-Za-z0-9+/=]", "").replaceAll("=+(?=[A-Za-z0-9+/])", "")); } catch (IllegalArgumentException e) { return new byte[0]; }
        if (te.equals("quoted-printable")) return qp(body);
        return body.getBytes(StandardCharsets.ISO_8859_1);
    }
    /** The parts of a multipart body. */
    static List<String> parts(String body, String boundary) {
        ArrayList<String> out = new ArrayList<>();
        String d = "--" + boundary;
        int p = body.startsWith(d) ? 0 : body.indexOf("\n" + d);
        if (p < 0) return out;
        if (p > 0 || !body.startsWith(d)) p++;
        for (int guard = 0; guard < 10000; guard++) {
            int q = p + d.length();
            if (body.startsWith("--", q)) break; // the closing delimiter
            int s = body.indexOf('\n', q);
            if (s < 0) break;
            s++;
            int e = body.indexOf("\n" + d, s - 1);
            if (e < 0) { out.add(body.substring(s)); break; }
            out.add(body.substring(s, Math.max(s, e > s && body.charAt(e - 1) == '\r' ? e - 1 : e)));
            p = e + 1;
        }
        return out;
    }
    /** Walks a MIME entity: the first readable text is the body (in alternatives, plain text first); named or non-text parts are attachments. */
    static void walk(String raw, Out o, StringBuilder text, boolean[] got, int depth, boolean related, boolean mail) {
        if (depth > 30) return;
        String[] hb = split(raw);
        Map<String, String> h = headers(hb[0]);
        String ct = h.getOrDefault("content-type", "text/plain"), type = ct.replaceAll(";.*", "").trim().toLowerCase(Locale.ROOT);
        String disp = h.getOrDefault("content-disposition", ""), name = first(param(disp, "filename"), param(ct, "name"));
        boolean attach = disp.trim().toLowerCase(Locale.ROOT).startsWith("attachment");
        if (type.startsWith("multipart/")) {
            String bnd = param(ct, "boundary");
            if (bnd == null) return;
            List<String> ps = parts(hb[1], bnd);
            if (type.equals("multipart/alternative")) {
                String pick = null;
                for (String x : ps) {
                    String t = headers(split(x)[0]).getOrDefault("content-type", "text/plain").replaceAll(";.*", "").trim().toLowerCase(Locale.ROOT);
                    if (t.equals("text/plain") && !split(x)[1].isBlank()) { pick = x; break; } // (some programs leave the plain text empty)
                    if (t.equals("text/html") || t.startsWith("multipart/")) pick = x;
                }
                if (pick != null) walk(pick, o, text, got, depth + 1, false, mail);
                return;
            }
            for (String x : ps) walk(x, o, text, got, depth + 1, type.equals("multipart/related"), mail);
            return;
        }
        boolean readable = type.equals("text/plain") || type.equals("text/html");
        if (readable && !attach && !got[0] && (name == null || depth == 0)) {
            byte[] b = content(h, hb[1]);
            if (type.equals("text/html")) o.html.add(webText(b, param(ct, "charset")));
            else text.append(decodeText(b, param(ct, "charset")).replace("\r\n", "\n"));
            got[0] = true;
            return;
        }
        if (!mail || related && h.containsKey("content-id") && !attach) return; // a picture or style sheet shown inside the message or page
        if (name == null) name = (type.equals("message/rfc822") ? "message" : "part-" + (o.files.size() + 1)) + extOf(type);
        o.files.add(new Object[]{name, content(h, hb[1])});
    }
    static String extOf(String type) {
        switch (type) {
            case "message/rfc822": return ".eml"; case "text/plain": return ".txt"; case "text/html": return ".html"; case "application/pdf": return ".pdf";
            case "image/jpeg": return ".jpg"; case "image/png": return ".png"; case "image/gif": return ".gif"; default: return "";
        }
    }

    /** An Outlook message (.msg): header lines, the body (plain text, else HTML, else the compressed RTF) and the attachments. */
    static void msg(Map<String, byte[]> st, Out o) {
        StringBuilder t = new StringBuilder();
        String from = mprop(st, "", "0C1A"), addr = first(mprop(st, "", "5D01"), mprop(st, "", "0C1F"));
        line(t, "From", from == null ? addr : addr == null || !addr.contains("@") || from.contains(addr) ? from : from + " <" + addr + ">");
        line(t, "To", mprop(st, "", "0E04"));
        line(t, "Cc", mprop(st, "", "0E03"));
        String hd = mprop(st, "", "007D"), date = null;
        if (hd != null) { Matcher m = Pattern.compile("(?im)^date:[ \\t]*(.+)$").matcher(hd); if (m.find()) date = m.group(1).trim(); }
        if (date == null) date = msgTime(st.get("__properties_version1.0"));
        line(t, "Date", date);
        line(t, "Subject", mprop(st, "", "0037"));
        String body = mprop(st, "", "1000");
        if (body != null && !body.isBlank()) t.append('\n').append(body.replace("\r\n", "\n"));
        else {
            byte[] html = st.get("__substg1.0_10130102"); String hs = mprop(st, "", "1013"); byte[] rtf = st.get("__substg1.0_10090102");
            if (html != null) o.html.add(webText(html, null));
            else if (hs != null) o.html.add(hs);
            else if (rtf != null) try { t.append('\n').append(rtf(new String(lzfu(rtf), StandardCharsets.ISO_8859_1))); } catch (IOException ignored) { }
        }
        o.text = t.toString().trim();
        TreeSet<String> att = new TreeSet<>();
        for (String k : st.keySet()) if (k.startsWith("__attach_version1.0_#") && k.indexOf('/') > 0) att.add(k.substring(0, k.indexOf('/') + 1));
        for (String a : att) {
            byte[] data = st.get(a + "__substg1.0_37010102");
            if (data != null) o.files.add(new Object[]{first(mprop(st, a, "3707"), mprop(st, a, "3704"), mprop(st, a, "3001"), "attachment-" + (o.files.size() + 1)), data});
        }
    }
    static void line(StringBuilder t, String k, String v) { if (v != null && !v.isBlank()) t.append(k).append(": ").append(v).append('\n'); }
    /** A string property of an Outlook message (Unicode or 8-bit), or null. */
    static String mprop(Map<String, byte[]> st, String pre, String id) {
        byte[] u = st.get(pre + "__substg1.0_" + id + "001F"), a = u != null ? null : st.get(pre + "__substg1.0_" + id + "001E");
        if (u == null && a == null) return null;
        String s = u != null ? new String(u, StandardCharsets.UTF_16LE) : new String(a, msgPage(st.get("__properties_version1.0")));
        int z = s.indexOf('\0');
        return (z >= 0 ? s.substring(0, z) : s).trim();
    }
    /** The code page a message's 8-bit text is in: its own (PidTagMessageCodepage), else its internet one, else windows-1252. */
    static Charset msgPage(byte[] p) {
        if (p != null) for (int tag : new int[]{0x3FFD0003, 0x3FDE0003}) for (int i = 32; i + 16 <= p.length; i += 16) {
            ByteBuffer b = ByteBuffer.wrap(p, i, 16).slice().order(ByteOrder.LITTLE_ENDIAN);
            if (b.getInt(0) == tag && b.getInt(8) > 0 && b.getInt(8) != 1200) return codePage(b.getInt(8)); // (1200: UTF-16, which 8-bit text can't be)
        }
        return WIN;
    }
    /** The delivery (else sending) time from a message's fixed-size property table, in UTC. */
    static String msgTime(byte[] p) {
        if (p == null) return null;
        ByteBuffer b = ByteBuffer.wrap(p).order(ByteOrder.LITTLE_ENDIAN);
        for (int tag : new int[]{0x0E060040, 0x00390040})
            for (int i = 32; i + 16 <= p.length; i += 16)
                if (b.getInt(i) == tag) {
                    long ft = b.getLong(i + 8);
                    if (ft <= 0) continue;
                    java.time.LocalDateTime d = java.time.LocalDateTime.ofEpochSecond(ft / 10_000_000L - 11_644_473_600L, 0, java.time.ZoneOffset.UTC);
                    return d.toLocalDate() + " " + two(d.getHour()) + ":" + two(d.getMinute()) + " UTC";
                }
        return null;
    }
    static final byte[] LZFU = ("{\\rtf1\\ansi\\mac\\deff0\\deftab720{\\fonttbl;}{\\f0\\fnil \\froman \\fswiss \\fmodern \\fscript \\fdecor MS Sans SerifSymbolArialTimes New RomanCourier"
            + "{\\colortbl\\red0\\green0\\blue0\r\n\\par \\pard\\plain\\f0\\fs20\\b\\i\\u\\tab\\tx").getBytes(StandardCharsets.US_ASCII);
    /** Outlook's compressed RTF (MS-OXRTFCP): LZ77 over a 4 KB dictionary that starts with LZFU; "MELA" means stored as is. */
    static byte[] lzfu(byte[] c) throws IOException {
        if (c.length < 16) throw new IOException("the message body is damaged");
        ByteBuffer b = ByteBuffer.wrap(c).order(ByteOrder.LITTLE_ENDIAN);
        int raw = b.getInt(4), type = b.getInt(8);
        if (type == 0x414C454D) return Arrays.copyOfRange(c, 16, (int) Math.min(c.length, 16L + Math.max(0, raw)));
        if (type != 0x75465A4C) throw new IOException("the message body is damaged");
        byte[] dict = Arrays.copyOf(LZFU, 4096);
        int w = LZFU.length;
        ByteArrayOutputStream o = new ByteArrayOutputStream(Math.max(16, Math.min(raw, 1 << 20)));
        for (int p = 16; p < c.length; ) {
            int ctl = c[p++] & 0xff;
            for (int bit = 0; bit < 8; bit++) {
                if ((ctl & 1 << bit) == 0) {
                    if (p >= c.length) return o.toByteArray();
                    o.write(c[p]); dict[w] = c[p++]; w = (w + 1) & 0xFFF;
                } else {
                    if (p + 1 >= c.length) return o.toByteArray();
                    int ref = (c[p] & 0xff) << 8 | c[p + 1] & 0xff, off = ref >> 4, len = (ref & 0xF) + 2;
                    p += 2;
                    if (off == w) return o.toByteArray(); // the end marker
                    for (int k = 0; k < len; k++) { byte x = dict[(off + k) & 0xFFF]; o.write(x); dict[w] = x; w = (w + 1) & 0xFFF; }
                }
                if (o.size() > CAP) throw new IOException("the file is too large to open here");
            }
        }
        return o.toByteArray();
    }

    // ---- FictionBook (.fb2) and Kindle / Palm books (.mobi, .azw, .azw3, .prc, .pdb)

    /** XML bytes as text: a byte-order mark, else the encoding of the XML declaration, else UTF-8. */
    static String xmlText(byte[] b) {
        if (b.length >= 2 && ((b[0] & 0xff) == 0xFF && (b[1] & 0xff) == 0xFE || (b[0] & 0xff) == 0xFE && (b[1] & 0xff) == 0xFF)) return webText(b, null);
        int off = b.length >= 3 && (b[0] & 0xff) == 0xEF && (b[1] & 0xff) == 0xBB && (b[2] & 0xff) == 0xBF ? 3 : 0;
        Matcher m = Pattern.compile("^\\s*<\\?xml[^>]*encoding\\s*=\\s*[\"']([\\w.:-]+)[\"']").matcher(new String(b, off, Math.min(b.length - off, 300), StandardCharsets.ISO_8859_1));
        Charset cs = StandardCharsets.UTF_8;
        if (m.find()) try { cs = Charset.forName(m.group(1)); } catch (RuntimeException ignored) { }
        return new String(b, off, b.length - off, cs);
    }
    /** A FictionBook: title and authors, then its bodies (notes come last) as HTML. */
    static String fb2(byte[] raw) throws IOException {
        String x = xmlText(raw);
        if (!x.contains("<FictionBook")) throw new IOException("not a FictionBook file");
        StringBuilder h = new StringBuilder();
        Matcher ti = Pattern.compile("(?s)<title-info>(.*?)</title-info>").matcher(x);
        if (ti.find()) {
            Matcher t = Pattern.compile("(?s)<book-title>(.*?)</book-title>").matcher(ti.group(1));
            if (t.find()) h.append("<h1>").append(t.group(1).replaceAll("<[^>]*>", "").trim()).append("</h1>");
            ArrayList<String> au = new ArrayList<>();
            Matcher a = Pattern.compile("(?s)<author>(.*?)</author>").matcher(ti.group(1));
            while (a.find()) {
                String n = a.group(1).replaceAll("(?s)<(email|home-page|id)>.*?</\\1>", "").replaceAll("<[^>]*>", " ").replaceAll("\\s+", " ").trim();
                if (!n.isEmpty()) au.add(n);
            }
            if (!au.isEmpty()) h.append("<p><i>").append(String.join(", ", au)).append("</i></p>");
        }
        int s = x.indexOf("<body");
        String body = s < 0 ? "" : x.substring(s).replaceAll("(?s)<binary\\b.*?</binary>|<binary\\b[^>]*/>", "");
        Matcher m = Pattern.compile("<(/?)([\\w:.-]+)([^>]*?)(/?)>").matcher(body);
        int last = 0; ArrayDeque<Boolean> notes = new ArrayDeque<>();
        while (m.find()) {
            h.append(body, last, m.start());
            last = m.end();
            String c = m.group(1); boolean empty = !m.group(4).isEmpty();
            switch (m.group(2)) {
                case "section": case "poem": case "annotation": case "body": h.append('<').append(c).append("div>"); break;
                case "title": h.append('<').append(c).append("h2>"); break;
                case "subtitle": h.append('<').append(c).append("h3>"); break;
                case "emphasis": h.append('<').append(c).append("i>"); break;
                case "strong": h.append('<').append(c).append("b>"); break;
                case "strikethrough": h.append('<').append(c).append("strike>"); break;
                case "code": h.append('<').append(c).append("tt>"); break;
                case "epigraph": case "cite": h.append('<').append(c).append("blockquote>"); break;
                case "p": case "sup": case "sub": case "table": case "tr": case "td": case "th": h.append('<').append(c).append(m.group(2)).append(empty ? "/>" : ">"); break;
                case "stanza": h.append(c.isEmpty() ? "<p>" : "</p>"); break;
                case "v": if (!c.isEmpty() || empty) h.append("<br>"); break;
                case "text-author": h.append(c.isEmpty() ? "<p><i>" : "</i></p>"); break;
                case "empty-line": h.append("<br>"); break;
                case "a":
                    if (c.isEmpty() && !empty) { boolean n = "note".equals(attr(m.group(3), "type")); notes.push(n); if (n) h.append("<sup>"); }
                    else if (!c.isEmpty() && !notes.isEmpty() && notes.pop()) h.append("</sup>");
                    break;
                default: break; // pictures and the rest: their text stays
            }
        }
        return h.append(body.substring(last)).toString();
    }
    /** A Kindle or Palm e-book without DRM: MOBI books as HTML, Palm DOC books as text. */
    static void mobi(byte[] f, Out o) throws IOException { mobi(new PdfLite.Buf(ByteBuffer.wrap(f)), o); }
    /** A Kindle or Palm book read where it is: its header, record table and text records only (pictures are never read). */
    static void mobi(PdfLite.Buf f, Out o) throws IOException {
        long fl = f.n;
        byte[] h = new byte[(int) Math.min(fl, 78)]; f.get(0, h, 0, h.length);
        boolean palm = at(h, h.length, 60, "TEXtREAd");
        if (fl < 86 || !palm && !at(h, h.length, 60, "BOOKMOBI")) throw new IOException("not a Kindle or Palm e-book");
        int n = ByteBuffer.wrap(h).getShort(76) & 0xffff;
        if (n == 0 || 78L + 8L * n > fl) throw new IOException("the file is damaged");
        byte[] tab = new byte[8 * n]; f.get(78, tab, 0, tab.length); ByteBuffer tb = ByteBuffer.wrap(tab); // big-endian
        long[] off = new long[n + 1];
        for (int i = 0; i < n; i++) off[i] = tb.getInt(8 * i) & 0xffffffffL;
        off[n] = fl;
        long r0 = off[0];
        if (r0 > fl - 16) throw new IOException("the file is damaged");
        byte[] h0 = new byte[(int) Math.min(fl - r0, 0x100)]; f.get(r0, h0, 0, h0.length); ByteBuffer b = ByteBuffer.wrap(h0);
        int comp = b.getShort(0) & 0xffff, textLen = b.getInt(4), count = b.getShort(8) & 0xffff, crypt = b.getShort(12) & 0xffff;
        boolean mobi = at(h0, h0.length, 16, "MOBI");
        int hlen = mobi && 24 <= h0.length ? b.getInt(20) : 0, enc = mobi && 32 <= h0.length ? b.getInt(28) : 1252;
        if (crypt != 0) throw new IOException("this e-book is DRM-protected (locked to another app), so it can't be opened here");
        if (comp == 17480) throw new IOException("this Kindle book uses a compression this app can't read; convert it to EPUB first");
        if (comp != 1 && comp != 2) throw new IOException("the file is damaged");
        int extra = mobi && hlen >= 0xE4 && 0xF4 <= h0.length ? b.getShort(0xF2) & 0xffff : 0; // which records carry trailing entries
        ByteArrayOutputStream t = new ByteArrayOutputStream();
        for (int i = 1; i <= count && i < n; i++) {
            long s = off[i], e = off[i + 1];
            if (s > e || e > fl || e - s > 1 << 20) throw new IOException("the file is damaged"); // a text record holds about 4 KB
            byte[] r = new byte[(int) (e - s)]; f.get(s, r, 0, r.length);
            int len = Math.max(0, r.length - trailing(r, 0, r.length, extra));
            if (comp == 2) palmdoc(r, 0, len, t); else t.write(r, 0, len);
            if (t.size() > CAP) throw new IOException("the file is too large to open here");
        }
        byte[] x = t.toByteArray();
        if (textLen > 0 && x.length > textLen) x = Arrays.copyOf(x, textLen);
        if (!mobi) { o.text = decodeText(x, null).replace("\r\n", "\n").trim(); return; } // Palm DOC names no encoding
        String s = new String(x, enc == 65001 ? StandardCharsets.UTF_8 : codePage(enc));
        for (int e = s.lastIndexOf("</"); e >= 0; e = s.lastIndexOf("</", e - 1)) if (s.regionMatches(true, e, "</html>", 0, 7)) { s = s.substring(0, e + 7); break; } // newer (KF8) books keep their style sheets in flows after the text
        o.html.add(s.replaceAll("(?i)<mbp:pagebreak\\s*/?>", "<br><br>"));
    }
    /** The size of a text record's trailing entries (MOBI extra data flags), which follow the text and must be cut off. */
    static int trailing(byte[] f, int s, int size, int flags) {
        int num = 0;
        for (int fl = flags >> 1; fl != 0; fl >>= 1)
            if ((fl & 1) != 0) { // each entry ends with its own size, 7 bits a byte, read backwards
                int bits = 0, v = 0;
                for (int k = size - num; k > 0; ) { int c = f[s + --k] & 0xff; v |= (c & 0x7F) << bits; bits += 7; if ((c & 0x80) != 0 || bits >= 28) break; }
                if ((num += v) >= size) return size;
            }
        if ((flags & 1) != 0 && size - num - 1 >= 0) num += (f[s + size - num - 1] & 0x3) + 1; // multibyte character overlap
        return Math.max(0, num);
    }
    /** Palm DOC compression: literals, runs of literals, (distance, length) pairs and space + character bytes, per 4 KB record. */
    static void palmdoc(byte[] f, int s, int len, ByteArrayOutputStream out) {
        byte[] o = new byte[Math.max(4096, len * 2)];
        int n = 0;
        for (int p = s, end = s + len; p < end; ) {
            if (n + 16 > o.length) o = Arrays.copyOf(o, o.length * 2);
            int c = f[p++] & 0xff;
            if (c >= 1 && c <= 8) { for (int k = 0; k < c && p < end; k++) { if (n >= o.length) o = Arrays.copyOf(o, o.length * 2); o[n++] = f[p++]; } }
            else if (c < 0x80) o[n++] = (byte) c;
            else if (c >= 0xC0) { o[n++] = ' '; o[n++] = (byte) (c ^ 0x80); }
            else {
                if (p >= end) break;
                int pair = c << 8 | f[p++] & 0xff, dist = (pair >> 3) & 0x7FF, l = (pair & 7) + 3;
                if (dist == 0 || dist > n) continue; // damaged: nothing to copy from
                for (int k = 0; k < l; k++) { if (n >= o.length) o = Arrays.copyOf(o, o.length * 2); o[n] = o[n - dist]; n++; }
            }
        }
        out.write(o, 0, n);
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
                if (b != null) out.add(xmlText(b));
            }
        }
        if (out.isEmpty()) z.keySet().stream().filter(k -> k.matches("(?i).+\\.(x?html?|xht)$")).sorted().forEach(k -> out.add(xmlText(z.get(k))));
        if (out.isEmpty()) throw new IOException("no chapters found in this e-book");
        return out;
    }
    private static final Pattern LIST = Pattern.compile("(?i)<(/?)(ol|ul|li)\\b([^>]*)>");
    private static final Pattern FACED = Pattern.compile("(?i)(<(?:font|span)\\b[^>]*?(?:\\bface\\s*=|font-family\\s*:)\\s*[\"']?\\s*([^\"';,>]+)[^>]*>(?:\\s*<(?!/)(?![^>]*font)[^>]+>)*)([^<]+)");
    private static final Pattern LETTER = Pattern.compile("&[#\\w]+;|(?s).");
    /** HTML with the text in a symbol font (an e-mail's smiley: a "J" in Wingdings; the bullets of a page saved by Word) as the signs it shows. */
    static String symbols(String x) {
        Matcher m = FACED.matcher(x); StringBuilder o = new StringBuilder(); int last = 0;
        while (m.find()) {
            String face = m.group(2).trim(); if (!Symbols.is(face)) continue;
            o.append(x, last, m.start(3)); last = m.end();
            for (Matcher c = LETTER.matcher(m.group(3)); c.find(); ) {
                String s = unescape(c.group()), u = s.length() == 1 ? Symbols.of(face, s.charAt(0)) : null;
                o.append(u == null ? c.group() : u.equals("<") ? "&lt;" : u.equals("&") ? "&amp;" : u);
            }
        }
        return last == 0 ? x : o.append(x, last, x.length()).toString();
    }
    /**
     * A chapter's XHTML made ready for Android's HTML reader: no head, styles, scripts or pictures; table rows on their
     * own lines with tab-separated cells; numbered-list items numbered (the reader would give them bullets).
     */
    static String html(String x) {
        x = x.replaceAll("(?is)<head\\b.*?</head>|<style\\b.*?</style>|<script\\b.*?</script>|<svg\\b.*?</svg>|<img\\b[^>]*>", "")
                .replaceAll("(?i)(<li\\b[^>]*>)\\s*<p\\b[^>]*>", "$1").replaceAll("(?i)</p>\\s*(</li\\s*>)", "$1")
                .replaceAll("(?i)\\s*(</t[dh]\\s*>)\\s*", "\t$1").replaceAll("(?i)\\s*</tr\\s*>", "<br/>");
        if (x.contains("ings") || x.contains("ymbol")) x = symbols(x);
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

    // ---- book covers, for thumbnails

    /** The package file an EPUB's container.xml names, or null. */
    static String epubOpf(String container) { Matcher r = Pattern.compile("<rootfile\\b([^>]*)>").matcher(container); return r.find() ? attr(r.group(1), "full-path") : null; }
    /**
     * Where an EPUB's cover picture is inside it, from its package file at opf: the EPUB 3 "cover-image" item, the
     * EPUB 2 meta cover, or else a picture named cover; null if none.
     */
    static String epubCover(String o, String opf) {
        String dir = opf.contains("/") ? opf.substring(0, opf.lastIndexOf('/') + 1) : "", metaId = null, byProp = null, byMeta = null, byName = null;
        Matcher m = Pattern.compile("<(?:\\w+:)?meta\\b([^>]*)>").matcher(o);
        while (metaId == null && m.find()) if ("cover".equals(attr(m.group(1), "name"))) metaId = attr(m.group(1), "content");
        Matcher it = Pattern.compile("<(?:\\w+:)?item\\b([^>]*)>").matcher(o);
        while (it.find()) {
            String a = it.group(1), id = String.valueOf(attr(a, "id")), href = attr(a, "href"), type = String.valueOf(attr(a, "media-type"));
            if (href == null) continue;
            if ((" " + attr(a, "properties") + " ").contains(" cover-image ")) byProp = href;
            if (id.equals(metaId) && type.startsWith("image/")) byMeta = href;
            if (byName == null && type.startsWith("image/") && (id + " " + href).toLowerCase(Locale.ROOT).contains("cover")) byName = href;
        }
        String h = byProp != null ? byProp : byMeta != null ? byMeta : byName;
        return h == null ? null : path(dir + percent(h));
    }
    /** The cover picture of a FictionBook: the image its coverpage names, kept in a binary element; null if none. */
    static byte[] fb2Cover(String x) {
        Matcher c = Pattern.compile("(?s)<coverpage>.*?<image\\b([^>]*)>").matcher(x);
        if (!c.find()) return null;
        Matcher h = Pattern.compile("(?:\\w+:)?href\\s*=\\s*[\"']#?([^\"']+)[\"']").matcher(c.group(1));
        if (!h.find()) return null;
        Matcher b = Pattern.compile("(?s)<binary\\b([^>]*)>(.*?)</binary>").matcher(x);
        while (b.find())
            if (h.group(1).equals(attr(b.group(1), "id"))) { try { return java.util.Base64.getMimeDecoder().decode(b.group(2).trim()); } catch (IllegalArgumentException e) { return null; } }
        return null;
    }
    /** The cover picture of a Kindle book: the image record its EXTH 201 entry points to, counted from the first image record; null if none. */
    static byte[] mobiCover(byte[] f) { return mobiCover(new PdfLite.Buf(ByteBuffer.wrap(f))); }
    static byte[] mobiCover(PdfLite.Buf f) {
        try {
            if (f.n < 86) return null;
            byte[] h = new byte[78]; f.get(0, h, 0, 78);
            if (!at(h, 78, 60, "BOOKMOBI")) return null;
            int n = ByteBuffer.wrap(h).getShort(76) & 0xffff;
            if (n == 0 || 78L + 8L * n > f.n) return null;
            byte[] tab = new byte[8 * n]; f.get(78, tab, 0, tab.length); ByteBuffer tb = ByteBuffer.wrap(tab); // big-endian
            long r0 = tb.getInt(0) & 0xffffffffL;
            if (r0 > f.n - 0x84) return null;
            byte[] h0 = new byte[(int) Math.min(f.n - r0, 4096)]; f.get(r0, h0, 0, h0.length); ByteBuffer b = ByteBuffer.wrap(h0);
            if (!at(h0, h0.length, 16, "MOBI")) return null;
            int hl = b.getInt(20), first = b.getInt(0x6C);
            if ((b.getInt(0x80) & 0x40) == 0 || hl < 0 || first <= 0) return null; // no EXTH header
            long e = r0 + 16 + hl;
            if (e > f.n - 12) return null;
            byte[] x = new byte[(int) Math.min(f.n - e, 1 << 16)]; f.get(e, x, 0, x.length); ByteBuffer xb = ByteBuffer.wrap(x);
            if (!at(x, x.length, 0, "EXTH")) return null;
            int count = xb.getInt(8), p = 12, cover = -1;
            for (int i = 0; i < count && p >= 0 && p <= x.length - 8; i++) {
                int type = xb.getInt(p), len = xb.getInt(p + 4);
                if (len < 8) break;
                if (type == 201 && len >= 12 && p <= x.length - 12) cover = xb.getInt(p + 8);
                p += len;
            }
            if (cover < 0 || cover >= n - first) return null;
            int rec = first + cover;
            long s0 = tb.getInt(8 * rec) & 0xffffffffL, s1 = rec + 1 < n ? tb.getInt(8 * (rec + 1)) & 0xffffffffL : f.n;
            if (s0 >= s1 || s1 > f.n || s1 - s0 > 64 << 20) return null;
            byte[] img = new byte[(int) (s1 - s0)]; f.get(s0, img, 0, img.length);
            return img;
        } catch (RuntimeException x) { return null; }
    }
}
