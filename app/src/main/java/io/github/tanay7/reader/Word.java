package io.github.tanay7.reader;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

import javax.xml.parsers.SAXParserFactory;

import org.xml.sax.InputSource;
import org.xml.sax.helpers.DefaultHandler;

/**
 * Text editing of a Word (.docx) document. The body's paragraphs are lines; a line that changed is written back into
 * its own paragraph, and only the characters that changed are touched, so the paragraph's formatting, pictures,
 * fields and everything else in the file stay as they were. Lines added get the formatting of the paragraph before
 * them; a deleted line's paragraph is removed when it held only text, else only its text goes.
 */
final class Word {
    static final String PART = "word/document.xml";
    /** How a line break inside a paragraph (Shift+Enter in Word, a page or column break) shows in a line. */
    static final char BREAK = '\u21B5';
    private static final int TEXT = 0, TAB = 1, BR = 2;
    private static final Pattern P = Pattern.compile("<(/?)w:p(?=[\\s/>])[^>]*?(/?)>"),
            ATOM = Pattern.compile("<(/?)(w:t|w:tab|w:br|w:cr|w:p|w:txbxContent|mc:Fallback|w:moveFrom|w:del)(?=[\\s/>])([^>]*?)(/?)>"),
            TAG = Pattern.compile("<([\\w.-]+:)?([\\w.-]+)(?=[\\s/>])"),
            HEADING = Pattern.compile("<w:pStyle\\b[^>]*w:val\\s*=\\s*\"(?i:heading|title|subtitle)[^\"]*\"[^>]*>");
    private static final Map<String, Pattern> NAMED = new HashMap<>();

    final String xml; final int[] ps, pe; final String[] text;
    private Word(String xml, int[] ps, int[] pe, String[] text) { this.xml = xml; this.ps = ps; this.pe = pe; this.text = text; }

    /** The document's paragraphs (those of the body and its tables; not those in text boxes, notes, headers or footers). */
    static Word parse(String xml) {
        ArrayList<int[]> at = new ArrayList<>(); int depth = 0, start = -1;
        Matcher m = P.matcher(xml);
        while (m.find()) {
            boolean close = !m.group(1).isEmpty(), empty = !m.group(2).isEmpty();
            if (close) { if (depth > 0 && --depth == 0) at.add(new int[]{start, m.end()}); }
            else if (empty) { if (depth == 0) at.add(new int[]{m.start(), m.end()}); }
            else if (depth++ == 0) start = m.start();
        }
        int n = at.size(); int[] ps = new int[n], pe = new int[n]; String[] text = new String[n];
        for (int i = 0; i < n; i++) { ps[i] = at.get(i)[0]; pe[i] = at.get(i)[1]; text[i] = line(xml.substring(ps[i], pe[i])); }
        return new Word(xml, ps, pe, text);
    }
    /** All the lines, one per paragraph. */
    String lines() { return String.join("\n", text); }

    /** The pieces of a paragraph's text: {kind, tag start, content start, content end, offset in the line, length}. */
    static ArrayList<int[]> atoms(String p) {
        ArrayList<int[]> out = new ArrayList<>(); int skip = 0, depth = 0, off = 0;
        Matcher m = ATOM.matcher(p);
        while (m.find()) {
            String tag = m.group(2); boolean close = !m.group(1).isEmpty(), empty = !m.group(4).isEmpty();
            if (tag.equals("w:p")) { if (!empty) depth += close ? -1 : 1; continue; }
            if (!tag.equals("w:t") && !tag.equals("w:tab") && !tag.equals("w:br") && !tag.equals("w:cr")) { if (!empty) skip += close ? -1 : 1; continue; }
            if (skip > 0 || depth > 1 || close) continue; // text boxes, second copies, deleted or moved text: not this paragraph's
            if (tag.equals("w:t")) {
                if (empty) continue;
                int e = p.indexOf("</w:t>", m.end()); if (e < 0) break;
                int len = Docs.unescape(p.substring(m.end(), e)).length();
                out.add(new int[]{TEXT, m.start(), m.end(), e, off, len}); off += len;
            } else if (!tag.equals("w:tab") || m.group(3).isBlank()) { // a tab with attributes is a tab stop, not a tab
                int e = m.end(); if (!empty) { int c = p.indexOf("</" + tag + ">", e); if (c >= 0) e = c + tag.length() + 3; }
                out.add(new int[]{tag.equals("w:tab") ? TAB : BR, m.start(), e, e, off, 1}); off++;
            }
        }
        return out;
    }
    /** A paragraph's text as a line: tabs as tabs, breaks as BREAK. */
    static String line(String p) {
        StringBuilder b = new StringBuilder();
        for (int[] a : atoms(p)) {
            if (a[0] == TAB) b.append('\t');
            else if (a[0] == BR) b.append(BREAK);
            else for (char c : Docs.unescape(p.substring(a[2], a[3])).toCharArray()) b.append(c == '\n' || c == '\r' ? ' ' : c);
        }
        return b.toString();
    }

    /**
     * The document's XML with the lines changed to edited, checked to be well-formed and to read back as edited (with an
     * empty line where a deleted line's paragraph had to stay: parse the result for the lines it holds).
     */
    String apply(String edited) throws IOException {
        if (text.length == 0) throw new IOException("this document has no paragraphs to edit");
        edited = clean(edited);
        String[] nw = edited.split("\n", -1);
        int n = text.length, m = nw.length;
        String[] put = new String[n]; boolean[] del = new boolean[n];
        @SuppressWarnings("unchecked") ArrayList<String>[] after = new ArrayList[n + 1]; // after[i + 1]: lines added after paragraph i
        int a = 0; while (a < n && a < m && text[a].equals(nw[a])) a++;
        int b = 0; while (b < n - a && b < m - a && text[n - 1 - b].equals(nw[m - 1 - b])) b++;
        int i0 = a, j0 = a;
        for (int[] q : same(text, a, n - b, nw, a, m - b)) {
            int k = Math.min(q[0] - i0, q[1] - j0);
            for (int t = 0; t < k; t++) put[i0 + t] = nw[j0 + t];
            int at = k > 0 ? i0 + k : i0; // after[at] holds the lines that go after paragraph at - 1
            for (int j = j0 + k; j < q[1]; j++) (after[at] != null ? after[at] : (after[at] = new ArrayList<>())).add(nw[j]);
            for (int i = i0 + k; i < q[0]; i++) del[i] = true;
            i0 = q[0] + 1; j0 = q[1] + 1;
        }
        StringBuilder o = new StringBuilder(xml.length() + 256); int last = 0;
        ArrayList<String> want = new ArrayList<>(); // the lines the result must read back as
        for (int i = 0; i < n; i++) {
            o.append(xml, last, ps[i]);
            if (i == 0 && after[0] != null) for (String s : after[0]) { o.append(fresh(0, s)); want.add(s); }
            String p = xml.substring(ps[i], pe[i]);
            if (!del[i]) { o.append(put[i] != null ? edit(p, text[i], put[i]) : p); want.add(put[i] != null ? put[i] : text[i]); }
            else if (!removable(i, p)) { o.append(edit(p, text[i], "")); want.add(""); } // its pictures, fields... stay: an empty line
            if (after[i + 1] != null) for (String s : after[i + 1]) { o.append(fresh(i, s)); want.add(s); }
            last = pe[i];
        }
        String out = o.append(xml, last, xml.length()).toString();
        if (!parse(out).lines().equals(String.join("\n", want))) throw new IOException("the changes could not be written exactly");
        wellFormed(out);
        return out;
    }
    /** Without characters a Word file can't hold. */
    static String clean(String s) {
        StringBuilder b = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) { char c = s.charAt(i); if ((c >= 0x20 || c == '\t' || c == '\n') && c != 0xFFFE && c != 0xFFFF) b.append(c); }
        return b.toString();
    }
    /**
     * Lines that stay, as {old index, new index} pairs in order (the longest such run when it is small enough to find,
     * else none), ending with {end of old, end of new}.
     */
    static ArrayList<int[]> same(String[] x, int x0, int x1, String[] y, int y0, int y1) {
        ArrayList<int[]> out = new ArrayList<>(); int n = x1 - x0, m = y1 - y0;
        if (n > 0 && m > 0 && (long) n * m <= 2_000_000) {
            int[] L = new int[(n + 1) * (m + 1)]; // L[i][j]: longest common run of x[i..] and y[j..]
            for (int i = n - 1; i >= 0; i--) for (int j = m - 1; j >= 0; j--)
                L[i * (m + 1) + j] = x[x0 + i].equals(y[y0 + j]) ? L[(i + 1) * (m + 1) + j + 1] + 1 : Math.max(L[(i + 1) * (m + 1) + j], L[i * (m + 1) + j + 1]);
            for (int i = 0, j = 0; i < n && j < m; ) {
                if (x[x0 + i].equals(y[y0 + j])) { out.add(new int[]{x0 + i, y0 + j}); i++; j++; }
                else if (L[(i + 1) * (m + 1) + j] >= L[i * (m + 1) + j + 1]) i++; else j++;
            }
        }
        out.add(new int[]{x1, y1});
        return out;
    }

    /** A paragraph with its text changed from old to now: the characters between what both share at the start and end. */
    static String edit(String p, String old, String now) {
        if (old.equals(now)) return p;
        if (p.endsWith("/>") && p.indexOf('>') == p.length() - 1) p = p.substring(0, p.length() - 2) + "></w:p>"; // <w:p/>
        ArrayList<int[]> at = atoms(p);
        int pre = 0, max = Math.min(old.length(), now.length());
        while (pre < max && old.charAt(pre) == now.charAt(pre)) pre++;
        int suf = 0; while (suf < max - pre && old.charAt(old.length() - 1 - suf) == now.charAt(now.length() - 1 - suf)) suf++;
        int d0 = pre, d1 = old.length() - suf; String ins = now.substring(pre, now.length() - suf);
        int target = -1;
        if (!ins.isEmpty()) { // replaced text: where the old text started; typed text: after the text before it, else before the text after it
            for (int k = 0; k < at.size() && target < 0 && d1 > d0; k++) { int[] a = at.get(k); if (a[0] == TEXT && a[4] <= d0 && d0 < a[4] + a[5]) target = k; }
            for (int k = 0; k < at.size() && target < 0; k++) { int[] a = at.get(k); if (a[0] == TEXT && a[4] < d0 && d0 <= a[4] + a[5]) target = k; }
            for (int k = 0; k < at.size() && target < 0; k++) { int[] a = at.get(k); if (a[0] == TEXT && a[4] == d0) target = k; }
        }
        ArrayList<Object[]> ops = new ArrayList<>(); // {start, end, replacement}
        for (int k = 0; k < at.size(); k++) {
            int[] a = at.get(k);
            if (a[0] != TEXT) { if (d0 <= a[4] && a[4] < d1) ops.add(new Object[]{a[1], a[3], ""}); continue; }
            if (k != target && !(a[4] < d1 && a[4] + a[5] > d0)) continue;
            String raw = Docs.unescape(p.substring(a[2], a[3]));
            int lo = Math.max(0, Math.min(a[5], d0 - a[4])), hi = Math.max(lo, Math.min(a[5], d1 - a[4]));
            ops.add(new Object[]{a[1], a[3], "<w:t xml:space=\"preserve\">" + SheetSave.xml(raw.substring(0, lo), false) + (k == target ? runs(ins) : "") + SheetSave.xml(raw.substring(hi), false)});
        }
        if (!ins.isEmpty() && target < 0) { // no text to join: a run of its own, after the run before it or at the start
            int x = -1; String rpr = "";
            for (int[] a : at) if (a[4] + a[5] == d0 && a[5] > 0) { int r = p.indexOf("</w:r>", a[3]); x = r < 0 ? -1 : r + 6; rpr = runProps(p, a[1]); }
            if (x < 0) { x = afterProps(p); rpr = cleanProps(child(child(p, "w:pPr"), "w:rPr")); }
            ops.add(new Object[]{x, x, "<w:r>" + rpr + "<w:t xml:space=\"preserve\">" + runs(ins) + "</w:t></w:r>"});
        }
        ops.sort((u, v) -> Integer.compare((int) u[0], (int) v[0]));
        StringBuilder o = new StringBuilder(p.length() + ins.length() * 2 + 64); int last = 0;
        for (Object[] op : ops) { o.append(p, last, (int) op[0]).append((String) op[2]); last = (int) op[1]; }
        return o.append(p, last, p.length()).toString();
    }
    /** Text for inside a w:t, with tabs and breaks as their own elements. */
    static String runs(String s) {
        StringBuilder b = new StringBuilder(); int last = 0;
        for (int i = 0; i <= s.length(); i++) {
            char c = i < s.length() ? s.charAt(i) : 0;
            if (i < s.length() && c != '\t' && c != BREAK) continue;
            b.append(SheetSave.xml(s.substring(last, i), false)); last = i + 1;
            if (c == '\t') b.append("</w:t><w:tab/><w:t xml:space=\"preserve\">");
            else if (c == BREAK) b.append("</w:t><w:br/><w:t xml:space=\"preserve\">");
        }
        return b.toString();
    }
    /** A new paragraph holding s, formatted as paragraph ref (a heading's next one is plain text, as in Word). */
    String fresh(int ref, String s) {
        String p = xml.substring(ps[ref], pe[ref]), ppr = cleanProps(child(p, "w:pPr")), rpr = "";
        for (int[] a : atoms(p)) if (a[0] == TEXT) { rpr = runProps(p, a[1]); break; }
        if (HEADING.matcher(ppr).find()) { ppr = ppr.replaceAll("<w:pStyle\\b[^>]*/>", ""); rpr = ""; }
        return "<w:p>" + ppr + (s.isEmpty() ? "" : "<w:r>" + rpr + "<w:t xml:space=\"preserve\">" + runs(s) + "</w:t></w:r>") + "</w:p>";
    }
    /** The formatting (w:rPr) of the run around position i, cleaned of tracked changes; "" if none. */
    static String runProps(String p, int i) {
        Matcher m = Pattern.compile("<w:r(?=[\\s>])").matcher(p); int r = -1;
        while (m.find() && m.start() < i) r = m.start();
        if (r < 0) return "";
        int gt = p.indexOf('>', r) + 1; String x = p.substring(gt).stripLeading();
        return x.startsWith("<w:rPr") ? cleanProps(x.substring(0, end(x, 0, "w:rPr"))) : "";
    }
    /** Formatting copied to a new place: without section breaks and tracked changes (their ids must stay unique). */
    static String cleanProps(String x) {
        for (String n : new String[]{"w:sectPr", "w:pPrChange", "w:rPrChange", "w:ins", "w:del", "w:moveFrom", "w:moveTo"}) x = drop(x, n);
        return x;
    }
    /** The first child element named n of the element x ("" if none). */
    static String child(String x, String n) {
        Matcher m = named(n).matcher(x); int gt = x.indexOf('>');
        if (gt < 0 || x.charAt(gt - 1) == '/' || !m.find(gt + 1) || !m.group(1).isEmpty()) return "";
        return x.substring(m.start(), end(x, m.start(), n));
    }
    /** Where a paragraph's content starts: after its properties. */
    static int afterProps(String p) {
        int gt = p.indexOf('>') + 1; String pp = child(p, "w:pPr");
        return pp.isEmpty() ? gt : p.indexOf(pp, gt) + pp.length();
    }
    /** x without the elements named n. */
    static String drop(String x, String n) {
        for (Matcher m = named(n).matcher(x); m.find(); m = named(n).matcher(x)) {
            if (!m.group(1).isEmpty()) break;
            x = x.substring(0, m.start()) + x.substring(end(x, m.start(), n));
        }
        return x;
    }
    private static synchronized Pattern named(String n) { return NAMED.computeIfAbsent(n, k -> Pattern.compile("<(/?)" + Pattern.quote(k) + "(?=[\\s/>])[^>]*?(/?)>")); }
    /** The end of the element named n that starts at i, counting elements of the same name inside it. */
    static int end(String x, int i, String n) {
        int gt = x.indexOf('>', i); if (gt < 0) return x.length();
        if (x.charAt(gt - 1) == '/') return gt + 1;
        Matcher m = named(n).matcher(x); m.region(gt + 1, x.length()); int d = 1;
        while (m.find()) { if (!m.group(1).isEmpty()) { if (--d == 0) return m.end(); } else if (m.group(2).isEmpty()) d++; }
        return x.length();
    }
    /**
     * Whether a deleted line's paragraph can go: it holds only text (no pictures, fields, bookmarks, section break...)
     * and another paragraph follows it (a table cell and the body must end with one).
     */
    boolean removable(int i, String p) {
        if (p.contains("<w:sectPr")) return false;
        Matcher nx = P.matcher(xml); int j = pe[i]; while (j < xml.length() && Character.isWhitespace(xml.charAt(j))) j++;
        if (!nx.find(j) || nx.start() != j || !nx.group(1).isEmpty()) return false;
        String bare = drop(drop(p, "w:pPr"), "w:rPr");
        for (Matcher m = TAG.matcher(bare); m.find(); )
            if (!"w:".equals(m.group(1)) || !m.group(2).matches("p|r|t|tab|br|cr|lastRenderedPageBreak|proofErr|softHyphen|noBreakHyphen")) return false;
        return true;
    }
    /** Throws if x is not well-formed XML. */
    static void wellFormed(String x) throws IOException {
        try {
            SAXParserFactory f = SAXParserFactory.newInstance(); f.setNamespaceAware(true);
            try { f.setFeature("http://xml.org/sax/features/external-general-entities", false); } catch (Exception ignored) { }
            f.newSAXParser().parse(new InputSource(new StringReader(x)), new DefaultHandler());
        } catch (Exception e) { throw new IOException("the changed document would not be valid (" + Ui.why(e) + ")"); }
    }

    /** The document part of the Word file z. */
    static String read(ZipFile z) throws IOException {
        ZipEntry e = z.getEntry(PART); if (e == null) throw new IOException("not a valid Word file");
        try (InputStream in = z.getInputStream(e)) { return new String(in.readAllBytes(), StandardCharsets.UTF_8); }
    }
    /** The Word file z to out with its document part replaced by doc; every other part copied as it is. */
    static void write(ZipFile z, OutputStream out, String doc) throws IOException {
        ZipOutputStream zo = new ZipOutputStream(out);
        for (Enumeration<? extends ZipEntry> en = z.entries(); en.hasMoreElements(); ) {
            ZipEntry e = en.nextElement(); ZipEntry o = new ZipEntry(e.getName());
            if (e.getTime() != -1) o.setTime(e.getTime());
            zo.putNextEntry(o);
            if (e.getName().equals(PART)) zo.write(doc.getBytes(StandardCharsets.UTF_8));
            else try (InputStream in = z.getInputStream(e)) { in.transferTo(zo); }
            zo.closeEntry();
        }
        zo.finish();
    }
}
