package io.github.tanay7.reader;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.List;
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
    /** How a picture, chart, symbol (Insert > Symbol) or other drawing in a paragraph shows in a line (it can be moved or deleted, not made). */
    static final char PIC = '\uFFFC';
    private static final int TEXT = 0, TAB = 1, BR = 2, OBJ = 3;
    private static final Pattern P = Pattern.compile("<(/?)w:p(?=[\\s/>])[^>]*?(/?)>"),
            ATOM = Pattern.compile("<(/?)(w:t|w:tab|w:br|w:cr|w:p|w:txbxContent|mc:Fallback|w:moveFrom|w:del|w:drawing|w:pict|w:object|w:sym|mc:AlternateContent)(?=[\\s/>])([^>]*?)(/?)>"),
            RUN = Pattern.compile("<w:r(?=[\\s>/])"),
            TAG = Pattern.compile("<([\\w.-]+:)?([\\w.-]+)(?=[\\s/>])"),
            HEADING = Pattern.compile("<w:pStyle\\b[^>]*w:val\\s*=\\s*\"(?i:heading|title|subtitle)[^\"]*\"[^>]*>");
    private static final Map<String, Pattern> NAMED = new HashMap<>();

    final String xml; final int[] ps, pe; final String[] text;
    /** The document's styles part (null if it has none; changed when a style is added) and what they and its relationships say. */
    String styles; Docs.Look look; String rels = ""; boolean stylesChanged;
    private Word(String xml, int[] ps, int[] pe, String[] text) { this.xml = xml; this.ps = ps; this.pe = pe; this.text = text; look = new Docs.Look("", ""); }
    /** The Word file z's paragraphs, styles and relationships. */
    static Word open(ZipFile z) throws IOException {
        Word w = parse(read(z));
        w.styles = part(z, "word/styles.xml"); String r = part(z, "word/_rels/document.xml.rels"); w.rels = r == null ? "" : r;
        w.look = new Docs.Look(w.styles == null ? "" : w.styles, w.rels);
        return w;
    }
    /** x (this document's XML after a change) as a Word with this one's styles. */
    Word again(String x) { Word w = parse(x); w.styles = styles; w.rels = rels; w.look = look; w.stylesChanged = stylesChanged; return w; }
    static String part(ZipFile z, String name) throws IOException {
        ZipEntry e = Docs.find(z, name); if (e == null) return null;
        try (InputStream in = z.getInputStream(e)) { return new String(in.readAllBytes(), StandardCharsets.UTF_8); }
    }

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
            if (tag.equals("mc:AlternateContent")) { // a picture with a second copy for older Word: one character, both copies
                if (close || empty) continue;
                int e = end(p, m.start(), tag), c = p.indexOf("<mc:Fallback", m.start()); String choice = p.substring(m.start(), c > m.start() && c < e ? c : e);
                if (!choice.contains("<w:drawing") && !choice.contains("<w:pict") && !choice.contains("<w:object")) continue;
                if (skip == 0 && depth <= 1) { out.add(new int[]{OBJ, m.start(), e, e, off, 1}); off++; }
                m.region(e, p.length());
                continue;
            }
            if (tag.equals("w:drawing") || tag.equals("w:pict") || tag.equals("w:object") || tag.equals("w:sym")) { // a picture, or a symbol (Insert > Symbol): one character, its inside skipped
                if (close) continue;
                int e = empty ? m.end() : end(p, m.start(), tag);
                if (skip == 0 && depth <= 1) { out.add(new int[]{OBJ, m.start(), e, e, off, 1}); off++; }
                m.region(e, p.length());
                continue;
            }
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
            else if (a[0] == OBJ) b.append(PIC);
            else for (char c : Docs.unescape(p.substring(a[2], a[3])).toCharArray()) b.append(c == '\n' || c == '\r' ? ' ' : c);
        }
        return b.toString();
    }

    /**
     * The document's XML with the lines changed to edited, checked to be well-formed and to read back as edited (with an
     * empty line where a deleted line's paragraph had to stay: parse the result for the lines it holds).
     */
    String apply(String edited) throws IOException { return apply(edited, null); }
    /** What the editor wants of each line: its characters' looks (see looks; null: as they are) and its paragraph style (null: as it is; "": the default). */
    interface Fmt {
        int[][] want(int line); String style(int line);
        /** For each picture (PIC) in the edited text, in order: which of the document's pictures it is (counted from 0; -1: not known). Null: none are known. */
        default int[] pics() { return null; }
    }
    /** The pictures taken out of their lines: those whose new place is known, by the character they have there (see name), and the others, in order. */
    static final class Moved { final Map<Character, String> named = new HashMap<>(); final ArrayDeque<String> rest = new ArrayDeque<>(); }
    /**
     * As apply(edited), then each line's paragraph formatted as fmt says: its style, and each character's bold, italic,
     * underline, colour and size (runs split where those change, only the properties that differ written).
     */
    String apply(String edited, Fmt fmt) throws IOException {
        if (text.length == 0) throw new IOException("this document has no paragraphs to edit");
        edited = clean(edited);
        String[] old = text.clone(); BitSet names = new BitSet(); edited = name(old, edited, fmt == null ? null : fmt.pics(), names);
        int had = 0, has = 0; for (String t : text) for (int i = 0; i < t.length(); i++) if (t.charAt(i) == PIC) had++;
        for (int i = 0; i < edited.length(); i++) if (edited.charAt(i) == PIC || names.get(edited.charAt(i))) has++;
        for (int i = edited.length() - 1; i >= 0 && has > had; i--) if (edited.charAt(i) == PIC) { edited = edited.substring(0, i) + edited.substring(i + 1); has--; } // pictures can be moved, not made
        String[] nw = edited.split("\n", -1);
        int n = text.length, m = nw.length;
        String[] put = new String[n]; boolean[] del = new boolean[n];
        @SuppressWarnings({"unchecked", "rawtypes"}) ArrayList<String>[] after = new ArrayList[n + 1]; // after[i + 1]: lines added after paragraph i
        int i0 = 0, j0 = 0;
        for (int[] q : pairs(old, nw, i -> !removable(i, xml.substring(ps[i], pe[i])))) {
            for (int j = j0; j < q[1]; j++) (after[i0] != null ? after[i0] : (after[i0] = new ArrayList<>())).add(nw[j]);
            for (int i = i0; i < q[0]; i++) del[i] = true;
            if (q[0] < n && !old[q[0]].equals(nw[q[1]])) put[q[0]] = nw[q[1]];
            i0 = q[0] + 1; j0 = q[1] + 1;
        }
        Moved moved = new Moved(); // a picture typed elsewhere is one of these
        for (int i = 0; i < n; i++) {
            if (!del[i] && put[i] == null) continue;
            String p = xml.substring(ps[i], pe[i]); int[] d = changed(old[i], del[i] ? "" : put[i]);
            for (int[] t : atoms(p)) if (t[0] == OBJ && d[0] <= t[4] && t[4] < d[1]) {
                char c = old[i].charAt(t[4]);
                if (names.get(c) && edited.indexOf(c) >= 0) moved.named.put(c, p.substring(t[1], t[3])); else moved.rest.add(p.substring(t[1], t[3]));
            }
        }
        StringBuilder o = new StringBuilder(xml.length() + 256); int last = 0;
        ArrayList<String> want = new ArrayList<>(); // the lines the result must read back as
        ArrayList<Integer> from = new ArrayList<>(); int line = 0; // the typed line each of them is (-1: none, a line that had to stay)
        for (int i = 0; i < n; i++) {
            o.append(xml, last, ps[i]);
            if (i == 0 && after[0] != null) for (String s : after[0]) { o.append(fresh(0, s, moved)); want.add(s); from.add(line++); }
            String p = xml.substring(ps[i], pe[i]);
            if (!del[i]) { o.append(put[i] != null ? edit(p, old[i], put[i], moved) : p); want.add(put[i] != null ? put[i] : old[i]); from.add(line++); }
            else if (!removable(i, p)) { o.append(edit(p, old[i], "", moved)); want.add(""); from.add(-1); } // its pictures, fields... stay: an empty line
            if (after[i + 1] != null) for (String s : after[i + 1]) { o.append(fresh(i, s, moved)); want.add(s); from.add(line++); }
            last = pe[i];
        }
        String out = o.append(xml, last, xml.length()).toString(), lines = String.join("\n", want);
        if (!names.isEmpty()) { StringBuilder b = new StringBuilder(lines); for (int i = 0; i < b.length(); i++) if (names.get(b.charAt(i))) b.setCharAt(i, PIC); lines = b.toString(); }
        Word w = again(out);
        if (!w.lines().equals(lines)) throw new IOException("the changes could not be written exactly");
        Map<Character, String> fonts = signFonts();
        if (fmt != null || !fonts.isEmpty()) { // then the look: styles first, as a character's look depends on its paragraph's style
            o.setLength(0); last = 0;
            for (int i = 0; i < w.ps.length; i++) {
                o.append(out, last, w.ps[i]);
                String p = out.substring(w.ps[i], w.pe[i]); int k = fmt == null ? -1 : from.get(i); String st = k < 0 ? null : fmt.style(k);
                if (!fonts.isEmpty() && coded(w.text[i])) p = refont(p, w.text[i], fonts);
                if (st != null) p = style(p, st.isEmpty() ? null : st);
                int[][] f = k < 0 ? null : fmt.want(k);
                o.append(f != null ? format(p, f) : p); last = w.pe[i];
            }
            out = o.append(out, last, out.length()).toString();
            if (!parse(out).lines().equals(lines)) throw new IOException("the formatting could not be written exactly");
        }
        wellFormed(out);
        return out;
    }
    /**
     * Gives every picture of the lines old a character of its own while the document is edited, so that two pictures are
     * never taken for each other, and the pictures of the edited text the character of the picture they are (pics: see
     * Fmt.pics); a picture that isn't known, or is there twice, stays PIC. The characters (of the private-use area, none
     * that the text has) are added to names.
     */
    private static String name(String[] old, String edited, int[] pics, BitSet names) {
        if (pics == null) return edited;
        BitSet used = new BitSet(); for (String s : old) s.chars().forEach(used::set); edited.chars().forEach(used::set);
        char[] ch = new char[1024]; int k = 0, j = 0; char next = ''; // (pictures after so many stay PIC)
        for (int i = 0; i < old.length; i++) if (old[i].indexOf(PIC) >= 0) {
            StringBuilder b = new StringBuilder(old[i]);
            for (int c = 0; c < b.length(); c++) if (b.charAt(c) == PIC && k < ch.length) {
                while (next < '' && used.get(next)) next++;
                if (next == '') break;
                names.set(next); b.setCharAt(c, ch[k++] = next++);
            }
            old[i] = b.toString();
        }
        StringBuilder b = new StringBuilder(edited); boolean[] there = new boolean[k];
        for (int c = 0; c < b.length() && j < pics.length; c++) if (b.charAt(c) == PIC) { int p = pics[j++]; if (p >= 0 && p < k && !there[p]) { there[p] = true; b.setCharAt(c, ch[p]); } }
        return b.toString();
    }
    /** Where old and now differ: {first changed character, end of the changed characters in old}. */
    static int[] changed(String old, String now) {
        int pre = 0, max = Math.min(old.length(), now.length());
        while (pre < max && old.charAt(pre) == now.charAt(pre)) pre++;
        if (pre > 0 && Character.isHighSurrogate(old.charAt(pre - 1))) pre--; // not through a character of two halves (an emoji)
        int suf = 0; while (suf < max - pre && old.charAt(old.length() - 1 - suf) == now.charAt(now.length() - 1 - suf)) suf++;
        if (suf > 0 && Character.isLowSurrogate(old.charAt(old.length() - suf))) suf--;
        return new int[]{pre, old.length() - suf};
    }
    /** Without characters a Word file can't hold (control characters, U+FFFE and U+FFFF, half of a surrogate pair). */
    static String clean(String s) {
        StringBuilder b = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) if (kept(s, i)) b.append(s.charAt(i));
        return b.toString();
    }
    /** Whether clean keeps character i of s. */
    static boolean kept(CharSequence s, int i) {
        char c = s.charAt(i);
        if (Character.isHighSurrogate(c)) return i + 1 < s.length() && Character.isLowSurrogate(s.charAt(i + 1));
        if (Character.isLowSurrogate(c)) return i > 0 && Character.isHighSurrogate(s.charAt(i - 1));
        return (c >= 0x20 || c == '\t' || c == '\n') && c != 0xFFFE && c != 0xFFFF;
    }
    /**
     * Which old line each new one is: {old, new} pairs in order, of lines that are the same or one changed into the
     * other, ending with {number of old lines, number of new ones}. What is between two pairs was deleted or added. The
     * pairs are those that change least: a changed line is one changed, not one deleted and one added, so text typed
     * into some of many empty table cells goes where it was typed. fixed: old lines that can't go (a cell must keep one).
     */
    static ArrayList<int[]> pairs(String[] x, String[] y, java.util.function.IntPredicate fixed) {
        ArrayList<int[]> out = new ArrayList<>(); int n = x.length, m = y.length, a = 0, b = 0;
        while (a < n && a < m && x[a].equals(y[a])) out.add(new int[]{a, a++});
        while (b < n - a && b < m - a && x[n - 1 - b].equals(y[m - 1 - b])) b++;
        gap(x, a, n - b, y, a, m - b, fixed, out);
        for (; b > 0; b--) out.add(new int[]{n - b, m - b});
        int[] to = new int[n]; Arrays.fill(to, -1); for (int[] p : out) to[p[0]] = p[1];
        boolean moved = false;
        for (int i = 0; i < n; i++) { // a line deleted that can't go, next to others with the same text: one of those goes
            if (to[i] >= 0 || !fixed.test(i)) continue;
            for (int way = -1; way <= 1; way += 2) {
                int k = i + way; while (k >= 0 && k < n && to[k] >= 0 && x[k].equals(x[i]) && x[k].equals(y[to[k]]) && fixed.test(k)) k += way;
                if (k < 0 || k >= n || to[k] < 0 || !x[k].equals(x[i]) || !x[k].equals(y[to[k]])) continue;
                for (int t = i; t != k; t += way) to[t] = to[t + way];
                to[k] = -1; moved = true; break;
            }
        }
        if (moved) { out.clear(); for (int i = 0; i < n; i++) if (to[i] >= 0) out.add(new int[]{i, to[i]}); }
        out.add(new int[]{n, m});
        return out;
    }
    private static void gap(String[] x, int x0, int x1, String[] y, int y0, int y1, java.util.function.IntPredicate fixed, ArrayList<int[]> out) {
        int n = x1 - x0, m = y1 - y0;
        if (n == 0 || m == 0) return;
        if ((long) n * m > 2_000_000) { // too many to compare each with each: lines that are there once in both hold the rest in place
            HashMap<String, int[]> at = new HashMap<>(); // text: {times and place in x, times and place in y}
            for (int i = x0; i < x1; i++) { int[] c = at.computeIfAbsent(x[i], k -> new int[4]); c[0]++; c[1] = i; }
            for (int j = y0; j < y1; j++) { int[] c = at.get(y[j]); if (c != null) { c[2]++; c[3] = j; } }
            ArrayList<int[]> once = new ArrayList<>(); // of those, the longest run in order in both
            for (int i = x0; i < x1; i++) { int[] c = at.get(x[i]); if (c[0] == 1 && c[2] == 1) once.add(new int[]{i, c[3], -1}); }
            ArrayList<Integer> ends = new ArrayList<>(); // for each length, the run of it that ends first in y
            for (int k = 0; k < once.size(); k++) {
                int lo = 0, hi = ends.size(); while (lo < hi) { int mid = (lo + hi) / 2; if (once.get(ends.get(mid))[1] < once.get(k)[1]) lo = mid + 1; else hi = mid; }
                if (lo > 0) once.get(k)[2] = ends.get(lo - 1);
                if (lo == ends.size()) ends.add(k); else ends.set(lo, k);
            }
            if (ends.isEmpty()) { for (int k = 0; k < Math.min(n, m); k++) out.add(new int[]{x0 + k, y0 + k}); return; } // nothing in common: line for line
            ArrayDeque<int[]> run = new ArrayDeque<>();
            for (int k = ends.get(ends.size() - 1); k >= 0; k = once.get(k)[2]) run.push(once.get(k));
            for (int[] p : run) { gap(x, x0, p[0], y, y0, p[1], fixed, out); out.add(new int[]{p[0], p[1]}); x0 = p[0] + 1; y0 = p[1] + 1; }
            gap(x, x0, x1, y, y0, y1, fixed, out);
            return;
        }
        int w = m + 1; int[] cost = new int[(n + 1) * w], gone = new int[n]; // cost[i * w + j]: of turning x[i..] into y[j..]
        for (int i = 0; i < n; i++) gone[i] = fixed.test(x0 + i) ? 4 : 2; // (one that can't go stays as an empty line)
        for (int j = m - 1; j >= 0; j--) cost[n * w + j] = 2 * (m - j);
        for (int i = n - 1; i >= 0; i--) {
            cost[i * w + m] = cost[(i + 1) * w + m] + gone[i];
            for (int j = m - 1; j >= 0; j--) cost[i * w + j] = Math.min(turn(x[x0 + i], y[y0 + j]) + cost[(i + 1) * w + j + 1], Math.min(gone[i] + cost[(i + 1) * w + j], 2 + cost[i * w + j + 1]));
        }
        int had = out.size(); boolean stays = false;
        for (int i = 0, j = 0; i < n; ) {
            if (j < m && cost[i * w + j] == turn(x[x0 + i], y[y0 + j]) + cost[(i + 1) * w + j + 1]) out.add(new int[]{x0 + i++, y0 + j++});
            else if (cost[i * w + j] == gone[i] + cost[(i + 1) * w + j]) stays |= gone[i++] > 2;
            else j++;
        }
        if (stays && n == m) { // as many lines as before, so none has to stay empty
            while (out.size() > had) out.remove(out.size() - 1);
            for (int k = 0; k < n; k++) out.add(new int[]{x0 + k, y0 + k});
        }
    }
    /** What changing a line into another costs: nothing if they are the same, less if they share half their text at the ends (adding or deleting one costs 2). */
    private static int turn(String x, String y) {
        if (x.equals(y)) return 0;
        int[] d = changed(x, y); return 2 * (x.length() - (d[1] - d[0])) >= Math.max(x.length(), y.length()) && !x.isEmpty() ? 2 : 3;
    }

        /** A paragraph with its text changed from old to now: the characters between what both share at the start and end. */
    static String edit(String p, String old, String now) { return edit(p, old, now, new Moved()); }
    /** As edit(p, old, now); a picture in the typed text is one of moved. */
    static String edit(String p, String old, String now, Moved moved) {
        if (old.equals(now)) return p;
        if (p.endsWith("/>") && p.indexOf('>') == p.length() - 1) p = p.substring(0, p.length() - 2) + "></w:p>"; // <w:p/>
        ArrayList<int[]> at = atoms(p);
        int[] d = changed(old, now); int d0 = d[0], d1 = d[1]; String ins = now.substring(d0, now.length() - (old.length() - d1));
        int target = -1;
        if (!ins.isEmpty()) { // replaced text: where the old text started; typed text: after the text before it, else before the text after it
            boolean[] ok = new boolean[at.size()]; // not beside text in a symbol font: it would show as signs too
            for (int k = 0; k < ok.length; k++) { int[] a = at.get(k); ok[k] = a[0] == TEXT && (a[4] < d0 && d0 < a[4] + a[5] || symbolFont(p, a[1]) == null); }
            for (int k = 0; k < at.size() && target < 0 && d1 > d0; k++) { int[] a = at.get(k); if (ok[k] && a[4] <= d0 && d0 < a[4] + a[5]) target = k; }
            for (int k = 0; k < at.size() && target < 0; k++) { int[] a = at.get(k); if (ok[k] && a[4] < d0 && d0 <= a[4] + a[5]) target = k; }
            for (int k = 0; k < at.size() && target < 0; k++) { int[] a = at.get(k); if (ok[k] && a[4] == d0) target = k; }
        }
        ArrayList<Object[]> ops = new ArrayList<>(); // {start, end, replacement}
        for (int k = 0; k < at.size(); k++) {
            int[] a = at.get(k);
            if (a[0] != TEXT) { if (d0 <= a[4] && a[4] < d1) ops.add(new Object[]{a[1], a[3], ""}); continue; }
            if (k != target && !(a[4] < d1 && a[4] + a[5] > d0)) continue;
            String raw = Docs.unescape(p.substring(a[2], a[3]));
            int lo = Math.max(0, Math.min(a[5], d0 - a[4])), hi = Math.max(lo, Math.min(a[5], d1 - a[4]));
            ops.add(new Object[]{a[1], a[3], "<w:t xml:space=\"preserve\">" + SheetSave.xml(raw.substring(0, lo), false) + (k == target ? inside(p, a, runs(ins, moved)) : "") + SheetSave.xml(raw.substring(hi), false)});
        }
        if (!ins.isEmpty() && target < 0) { // no text to join: text of its own, right after what is before it or at the start
            int x = -1; String rpr = "", before = "", after = "";
            for (int[] a : at) if (a[4] + a[5] == d0 && a[5] > 0) {
                x = a[0] == TEXT ? a[3] + 6 : a[3]; rpr = runProps(p, a[1]);
                int end = p.startsWith("</w:r>", x) ? x + 6 : -1; // where its run ends there: a run after it
                if (end > 0) { x = end; before = "<w:r>" + plain(rpr); after = "</w:r>"; }
                else if (a[0] == TEXT || symbolFont(p, a[1]) != null) { before = "</w:r><w:r>" + plain(rpr); after = "</w:r><w:r>" + rpr; }
                else { before = after = ""; } // inside that run
            }
            if (x < 0) { x = afterProps(p); before = "<w:r>" + plain(cleanProps(child(child(p, "w:pPr"), "w:rPr"))); after = "</w:r>"; }
            ops.add(new Object[]{x, x, before + "<w:t xml:space=\"preserve\">" + runs(ins, moved) + "</w:t>" + after});
        }
        ops.sort((u, v) -> Integer.compare((int) u[0], (int) v[0]));
        StringBuilder o = new StringBuilder(p.length() + ins.length() * 2 + 64); int last = 0;
        for (Object[] op : ops) { o.append(p, last, (int) op[0]).append((String) op[2]); last = (int) op[1]; }
        return o.append(p, last, p.length()).toString();
    }
    /** Text for inside text piece a of p: in a run of its own if that is in a symbol font. */
    private static String inside(String p, int[] a, String xml) {
        if (symbolFont(p, a[1]) == null) return xml;
        String rpr = runProps(p, a[1]), t = "<w:t xml:space=\"preserve\">";
        return "</w:t></w:r><w:r>" + plain(rpr) + t + xml + "</w:t></w:r><w:r>" + rpr + t;
    }
    /** The symbol font of each sign the document has as text (Symbols.coded), for one that is moved: its font has to move with it. */
    private Map<Character, String> signFonts() {
        HashMap<Character, String> f = new HashMap<>();
        for (int i = 0; i < text.length; i++) if (coded(text[i])) {
            String p = xml.substring(ps[i], pe[i]);
            for (int[] a : atoms(p)) if (a[0] == TEXT) for (int k = a[4]; k < a[4] + a[5]; k++) {
                char c = text[i].charAt(k); if (!Symbols.coded(c) || f.containsKey(c)) continue;
                String s = symbolFont(p, a[1]); if (s != null) f.put(c, s);
            }
        }
        return f;
    }
    private static boolean coded(String s) { for (int i = 0; i < s.length(); i++) if (Symbols.coded(s.charAt(i))) return true; return false; }
    /** Paragraph p (its line: s) with its signs in the fonts they had. */
    private static String refont(String p, String s, Map<Character, String> fonts) {
        for (int k = 0; k < s.length(); k++) {
            String f = Symbols.coded(s.charAt(k)) ? fonts.get(s.charAt(k)) : null; if (f == null) continue;
            for (int[] a : atoms(p)) if (a[0] == TEXT && a[4] <= k && k < a[4] + a[5]) {
                if (symbolFont(p, a[1]) != null) break;
                p = split(split(p, k + 1), k);
                for (int[] b : atoms(p)) if (b[0] == TEXT && b[4] == k && b[5] > 0) {
                    int[] r = run(p, b[1]); String n = SheetSave.xml(f, true);
                    if (r != null) p = p.substring(0, r[0]) + prop(p.substring(r[0], r[1]), "rFonts", "<w:rFonts w:ascii=\"" + n + "\" w:hAnsi=\"" + n + "\"/>") + p.substring(r[1]);
                    break;
                }
                break;
            }
        }
        return p;
    }
    /** A run's properties for text beside it: without its font if that is a symbol font. */
    static String plain(String rpr) { return Symbols.is(Docs.font(rpr)) ? drop(rpr, "w:rFonts") : rpr; }
    /** Text for inside a w:t, with tabs and breaks as their own elements. */
    static String runs(String s) { return runs(s, new Moved()); }
    /** As runs(s); a picture is the one of moved it is known to be, else the next of the others (none left: left out). */
    static String runs(String s, Moved moved) {
        StringBuilder b = new StringBuilder(); int last = 0;
        for (int i = 0; i <= s.length(); i++) {
            char c = i < s.length() ? s.charAt(i) : 0;
            if (i < s.length() && c != '\t' && c != BREAK && c != PIC && !moved.named.containsKey(c)) continue;
            b.append(SheetSave.xml(s.substring(last, i), false)); last = i + 1;
            if (c == '\t') b.append("</w:t><w:tab/><w:t xml:space=\"preserve\">");
            else if (c == BREAK) b.append("</w:t><w:br/><w:t xml:space=\"preserve\">");
            else if (c == PIC ? !moved.rest.isEmpty() : moved.named.containsKey(c)) b.append("</w:t>").append(c == PIC ? moved.rest.poll() : moved.named.get(c)).append("<w:t xml:space=\"preserve\">");
        }
        return b.toString();
    }
    /** A new paragraph holding s, formatted as paragraph ref (a heading's next one is plain text, as in Word). */
    String fresh(int ref, String s) { return fresh(ref, s, new Moved()); }
    String fresh(int ref, String s, Moved moved) {
        String p = xml.substring(ps[ref], pe[ref]), ppr = cleanProps(child(p, "w:pPr")), rpr = "";
        for (int[] a : atoms(p)) if (a[0] == TEXT) { rpr = runProps(p, a[1]); if (symbolFont(p, a[1]) == null) break; rpr = plain(rpr); }
        if (HEADING.matcher(ppr).find()) { ppr = ppr.replaceAll("<w:pStyle\\b[^>]*/>", ""); rpr = ""; }
        return "<w:p>" + ppr + (s.isEmpty() ? "" : "<w:r>" + rpr + "<w:t xml:space=\"preserve\">" + runs(s, moved) + "</w:t></w:r>") + "</w:p>";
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
    /**
     * The properties element n (pPr or rPr) of the element x ("" if none): its first child, or, in a paragraph's
     * properties, any child. Not one deeper inside, as that of a paragraph in a text box is.
     */
    static String child(String x, String n) {
        int i = x.indexOf('>'); if (i < 0 || x.charAt(i - 1) == '/') return "";
        boolean any = x.startsWith("<w:pPr");
        for (i++; ; ) {
            while (i < x.length() && Character.isWhitespace(x.charAt(i))) i++;
            Matcher m = TAG.matcher(x);
            if (i >= x.length() || !m.find(i) || m.start() != i) return "";
            String t = (m.group(1) == null ? "" : m.group(1)) + m.group(2); int e = end(x, i, t);
            if (t.equals(n)) return x.substring(i, e);
            if (!any) return "";
            i = e;
        }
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
    /** The symbol font of the run around position i of paragraph p, or null if its font is an ordinary one. */
    static String symbolFont(String p, int i) { String f = Docs.font(runProps(p, i)); return Symbols.is(f) ? f : null; }
    /** What the characters of paragraph i's line that are signs of a symbol font look like (null: as they are); null if it has none. */
    String[] signs(int i) {
        String p = xml.substring(ps[i], pe[i]);
        if (!p.contains("<w:sym") && !p.contains("ings") && !p.contains("ymbol")) return null;
        String[] o = new String[text[i].length()]; boolean any = false;
        for (int[] a : atoms(p)) {
            if (a[0] == OBJ && p.startsWith("<w:sym", a[1])) { o[a[4]] = Symbols.sym(p.substring(a[1] + 6, a[3])); any = true; }
            String f = a[0] == TEXT ? symbolFont(p, a[1]) : null;
            for (int k = a[4]; f != null && k < a[4] + a[5]; k++) { char c = text[i].charAt(k); o[k] = c == ' ' ? null : Symbols.of(f, c); any |= o[k] != null; }
        }
        return any ? o : null;
    }
    /** The drawings of paragraph i, in the order of the pictures of its line. */
    List<String> drawings(int i) {
        String p = xml.substring(ps[i], pe[i]); ArrayList<String> o = new ArrayList<>();
        for (int[] a : atoms(p)) if (a[0] == OBJ) o.add(p.substring(a[1], a[3]));
        return o;
    }
    // ---- the look of characters and paragraphs
    /** Kinds of look a character has in the editor: bold, italic, underline (1 or 0), colour (0xAARRGGBB, 0: automatic), size (half-points). */
    static final int B = 0, I = 1, U = 2, COLOR = 3, SIZE = 4, KINDS = 5;
    /** The run around position i of paragraph p: {start, end}, or null. */
    static int[] run(String p, int i) {
        Matcher m = RUN.matcher(p); int r = -1;
        while (m.find() && m.start() < i) r = m.start();
        if (r < 0) return null;
        int e = end(p, r, "w:r");
        return e > i ? new int[]{r, e} : null;
    }
    /** The style id of paragraph p (null: the default). */
    static String styleOf(String p) { String pp = child(p, "w:pPr"); int c = pp.indexOf("<w:pPrChange"); if (c >= 0) pp = pp.substring(0, c); return pp.isEmpty() ? null : Docs.val(pp, "w:pStyle"); }
    /** What a paragraph's characters look like, [kind][character of its line]: from its style, its runs' styles and their own formatting. */
    int[][] looks(String p) {
        String line = line(p); int n = line.length(); int[][] v = new int[KINDS][n];
        String ps = styleOf(p);
        for (int k = 0; k < n; k++) v[SIZE][k] = look.base;
        for (int[] a : atoms(p)) {
            int[] r = run(p, a[1]);
            String rpr = r == null ? "" : cleanProps(child(p.substring(r[0], r[1]), "w:rPr"));
            Map<String, String> e = new HashMap<>(look.styled(2, ps, rpr.isEmpty() ? null : Docs.val(rpr, "w:rStyle")));
            Docs.Look.props(rpr, e);
            int[] f = {"1".equals(e.get("b")) ? 1 : 0, "1".equals(e.get("i")) ? 1 : 0, "1".equals(e.get("u")) ? 1 : 0, Docs.Look.rgb(e.get("color")), Docs.toInt(e.get("sz"), look.base)};
            for (int k = a[4]; k < a[4] + a[5] && k < n; k++) for (int j = 0; j < KINDS; j++) v[j][k] = f[j];
        }
        return v;
    }
    /** What paragraph p's own properties and style say of it: {alignment (1 centred, 2 right, 0 other), left indent, first line's own indent} (twentieths of a point). */
    int[] paraLook(String p) {
        Map<String, String> e = new HashMap<>(look.styled(1, styleOf(p), null));
        String pp = child(p, "w:pPr"); int c = pp.indexOf("<w:pPrChange"); if (c >= 0) pp = pp.substring(0, c);
        Docs.Look.props(drop(pp, "w:rPr"), e);
        String jc = String.valueOf(e.get("jc"));
        int left = Docs.toInt(String.valueOf(e.get("ind.left")).replaceAll("\\..*", ""), 0);
        int first = Docs.toInt(String.valueOf(e.get("ind.firstLine")).replaceAll("\\..*", ""), 0) - Docs.toInt(String.valueOf(e.get("ind.hanging")).replaceAll("\\..*", ""), 0);
        return new int[]{jc.equals("center") ? 1 : jc.equals("right") || jc.equals("end") ? 2 : 0, left, first};
    }
    /** Paragraph p with its characters looking as want says ([kind][character], as looks gives): runs split where that changes, the properties that differ set on each. */
    String format(String p, int[][] want) {
        String line = line(p); int n = line.length();
        if (want == null || want.length != KINDS || want[0].length != n || n == 0) return p;
        int[][] have = looks(p); boolean[][] diff = new boolean[KINDS][n]; boolean any = false;
        for (int j = 0; j < KINDS; j++) for (int k = 0; k < n; k++) if (line.charAt(k) != PIC && want[j][k] != have[j][k]) { diff[j][k] = true; any = true; }
        if (!any) return p;
        java.util.TreeSet<Integer> cuts = new java.util.TreeSet<>();
        for (int k = 0; k < n; k++) for (int j = 0; j < KINDS; j++)
            if (diff[j][k] && (k == 0 || !diff[j][k - 1] || want[j][k] != want[j][k - 1]) || !diff[j][k] && k > 0 && diff[j][k - 1]) { cuts.add(k); break; }
        cuts.add(n);
        for (int k : cuts.descendingSet()) p = split(p, k);
        ArrayList<int[]> runs = new ArrayList<>(); int lastRun = -1; // {start, end, its first character}
        for (int[] a : atoms(p)) { int[] r = run(p, a[1]); if (r != null && r[0] != lastRun) { lastRun = r[0]; runs.add(new int[]{r[0], r[1], a[4]}); } }
        for (int x = runs.size() - 1; x >= 0; x--) {
            int[] r = runs.get(x); int k = r[2];
            if (k >= n) continue;
            String run = p.substring(r[0], r[1]), now = run;
            if (diff[B][k]) now = prop(now, "b", want[B][k] == 1 ? "<w:b/><w:bCs/>" : "<w:b w:val=\"0\"/><w:bCs w:val=\"0\"/>");
            if (diff[I][k]) now = prop(now, "i", want[I][k] == 1 ? "<w:i/><w:iCs/>" : "<w:i w:val=\"0\"/><w:iCs w:val=\"0\"/>");
            if (diff[U][k]) now = prop(now, "u", want[U][k] == 1 ? "<w:u w:val=\"single\"/>" : "<w:u w:val=\"none\"/>");
            if (diff[COLOR][k]) now = prop(now, "color", "<w:color w:val=\"" + (want[COLOR][k] == 0 ? "auto" : String.format("%06X", want[COLOR][k] & 0xFFFFFF)) + "\"/>");
            if (diff[SIZE][k] && want[SIZE][k] > 0) now = prop(now, "sz", "<w:sz w:val=\"" + want[SIZE][k] + "\"/><w:szCs w:val=\"" + want[SIZE][k] + "\"/>");
            if (!now.equals(run)) p = p.substring(0, r[0]) + now + p.substring(r[1]);
        }
        return p;
    }
    /** Paragraph p with the run around character k of its line split there (nothing to split at a run's start or past the text). */
    static String split(String p, int k) {
        ArrayList<int[]> at = atoms(p);
        for (int[] a : at) {
            if (k < a[4] || k >= a[4] + a[5]) continue;
            int[] r = run(p, a[1]); if (r == null) return p;
            String rpr = runProps(p, a[1] + 1), open = "<w:t xml:space=\"preserve\">";
            if (k == a[4]) { // before this piece: only if its run has text before it
                for (int[] b : at) if (b[1] >= r[0] && b[1] < a[1]) return p.substring(0, a[1]) + "</w:r><w:r>" + rpr + p.substring(a[1]);
                return p;
            }
            if (a[0] != TEXT) return p;
            int x = a[2] + xmlIndex(p.substring(a[2], a[3]), k - a[4]);
            return p.substring(0, a[1]) + open + p.substring(a[2], x) + "</w:t></w:r><w:r>" + rpr + open + p.substring(x);
        }
        return p;
    }
    /** Where the j-th character of escaped XML text starts. */
    static int xmlIndex(String esc, int j) {
        int i = 0, c = 0;
        while (i < esc.length() && c < j) {
            if (esc.charAt(i) == '&') { int e = esc.indexOf(';', i); if (e < 0) e = i; c += Docs.unescape(esc.substring(i, e + 1)).length(); i = e + 1; }
            else { i++; c++; }
        }
        return i;
    }
    /** The order Word's schema wants a run's properties in. */
    static final List<String> ORDER = List.of("rStyle", "rFonts", "b", "bCs", "i", "iCs", "caps", "smallCaps", "strike", "dstrike", "outline", "shadow", "emboss", "imprint", "noProof",
            "snapToGrid", "vanish", "webHidden", "color", "spacing", "w", "kern", "position", "sz", "szCs", "highlight", "u", "effect", "bdr", "shd", "fitText", "vertAlign", "rtl", "cs", "em", "lang",
            "eastAsianLayout", "specVanish", "oMath");
    /** Run r with its own property name (b, i, u, color or sz, with their complex-script twins) replaced by xml, where the schema wants it. */
    static String prop(String r, String name, String xml) {
        int gt = r.indexOf('>') + 1;
        String rpr = child(r, "w:rPr"); int rs;
        if (rpr.isEmpty()) { r = r.substring(0, gt) + "<w:rPr></w:rPr>" + r.substring(gt); rs = gt; rpr = "<w:rPr></w:rPr>"; }
        else rs = r.indexOf(rpr, gt);
        String inner = rpr.endsWith("/>") ? "" : rpr.substring(rpr.indexOf('>') + 1, rpr.length() - "</w:rPr>".length()), tail = "";
        int ch = inner.indexOf("<w:rPrChange"); if (ch >= 0) { tail = inner.substring(ch); inner = inner.substring(0, ch); } // a tracked change's earlier look: last, untouched
        for (String nm : name.equals("b") ? new String[]{"w:b", "w:bCs"} : name.equals("i") ? new String[]{"w:i", "w:iCs"} : name.equals("sz") ? new String[]{"w:sz", "w:szCs"} : new String[]{"w:" + name}) inner = drop(inner, nm);
        int want = ORDER.indexOf(name), at = inner.length();
        for (int q = 0; q < inner.length(); ) {
            int lt = inner.indexOf('<', q); if (lt < 0) break;
            Matcher t = TAG.matcher(inner); if (!t.find(lt) || t.start() != lt) break;
            if (ORDER.indexOf(t.group(2)) > want) { at = lt; break; }
            q = end(inner, lt, (t.group(1) == null ? "" : t.group(1)) + t.group(2));
        }
        return r.substring(0, rs) + "<w:rPr>" + inner.substring(0, at) + xml + inner.substring(at) + tail + "</w:rPr>" + r.substring(rs + rpr.length());
    }
    /** Paragraph p with style id (null: the default style). */
    static String style(String p, String id) {
        if (p.endsWith("/>") && p.indexOf('>') == p.length() - 1) p = p.substring(0, p.length() - 2) + "></w:p>";
        int gt = p.indexOf('>') + 1; String ppr = child(p, "w:pPr");
        String ps = id == null ? "" : "<w:pStyle w:val=\"" + SheetSave.xml(id, true) + "\"/>";
        if (ppr.isEmpty()) return ps.isEmpty() ? p : p.substring(0, gt) + "<w:pPr>" + ps + "</w:pPr>" + p.substring(gt);
        int at = p.indexOf(ppr, gt); String np;
        if (ppr.endsWith("/>")) np = ps.isEmpty() ? ppr : "<w:pPr>" + ps + "</w:pPr>";
        else {
            int pgt = ppr.indexOf('>') + 1; String inner = ppr.substring(pgt, ppr.length() - "</w:pPr>".length()), tail = "";
            int ch = inner.indexOf("<w:pPrChange"); if (ch >= 0) { tail = inner.substring(ch); inner = inner.substring(0, ch); }
            np = ppr.substring(0, pgt) + ps + drop(inner, "w:pStyle") + tail + "</w:pPr>";
        }
        return p.substring(0, at) + np + p.substring(at + ppr.length());
    }
    /** Styles the editor offers: names as Word's styles part has them, and the look a style added for one gets. */
    static final String[][] STYLES = {{"Title", "<w:rPr><w:sz w:val=\"56\"/><w:szCs w:val=\"56\"/></w:rPr>"},
            {"heading 1", "<w:pPr><w:keepNext/><w:spacing w:before=\"240\" w:after=\"120\"/><w:outlineLvl w:val=\"0\"/></w:pPr><w:rPr><w:b/><w:bCs/><w:sz w:val=\"36\"/><w:szCs w:val=\"36\"/></w:rPr>"},
            {"heading 2", "<w:pPr><w:keepNext/><w:spacing w:before=\"200\" w:after=\"100\"/><w:outlineLvl w:val=\"1\"/></w:pPr><w:rPr><w:b/><w:bCs/><w:sz w:val=\"30\"/><w:szCs w:val=\"30\"/></w:rPr>"},
            {"heading 3", "<w:pPr><w:keepNext/><w:spacing w:before=\"160\" w:after=\"80\"/><w:outlineLvl w:val=\"2\"/></w:pPr><w:rPr><w:b/><w:bCs/><w:sz w:val=\"26\"/><w:szCs w:val=\"26\"/></w:rPr>"}};
    /** The id of the paragraph style named name (as STYLES names it), added to the styles part if the document has none such; null if it has no styles part. */
    String styleId(String name) {
        if (styles == null) return null;
        Matcher m = Pattern.compile("(?s)<w:style\\b([^>]*)>(.*?)</w:style>").matcher(styles);
        while (m.find()) if ("paragraph".equals(Docs.attr(m.group(1), "w:type")) && name.equalsIgnoreCase(String.valueOf(Docs.val(m.group(2), "w:name")))) return Docs.attr(m.group(1), "w:styleId");
        String id = name.replace(" ", ""); id = Character.toUpperCase(id.charAt(0)) + id.substring(1);
        for (int k = 2; look.styles.containsKey(id); k++) id = name.replace(" ", "") + "_" + k;
        String def = null; for (String[] s : STYLES) if (s[0].equals(name)) def = s[1];
        int end = styles.lastIndexOf("</w:styles>"); if (end < 0 || def == null) return null;
        String add = "<w:style w:type=\"paragraph\" w:styleId=\"" + id + "\"><w:name w:val=\"" + name + "\"/>" + (look.normal != null ? "<w:basedOn w:val=\"" + look.normal + "\"/><w:next w:val=\"" + look.normal + "\"/>" : "") + "<w:qFormat/>" + def + "</w:style>";
        styles = styles.substring(0, end) + add + styles.substring(end); stylesChanged = true;
        look = new Docs.Look(styles, rels);
        return id;
    }
    /** How the paragraphs of a table show in the editor: per paragraph, 1 in a cell, 2 a cell's first, 4 its last, 8 a row's first; and its cell's shading. */
    int[][] cells() {
        int n = ps.length; int[] f = new int[n], fill = new int[n];
        Matcher m = Pattern.compile("<(/?)w:(tbl|tr|tc|shd)(?=[\\s/>])([^>]*?)(/?)>").matcher(xml);
        int tbl = 0, k = 0, last = -1, cellFill = 0; boolean first = false, row = false, inTc = false;
        int pos = 0;
        while (true) {
            int next = m.find(pos) ? m.start() : xml.length();
            for (; k < n && ps[k] < next; k++) if (tbl > 0 && inTc) { f[k] = 1 | (first ? 2 : 0) | (row ? 8 : 0); fill[k] = cellFill; first = false; row = false; last = k; }
            if (next >= xml.length()) break;
            String t = m.group(2); boolean close = !m.group(1).isEmpty(), empty = !m.group(4).isEmpty();
            if (t.equals("tbl")) { if (!empty) tbl += close ? -1 : 1; }
            else if (tbl == 1 && t.equals("tr") && !close) row = true;
            else if (tbl == 1 && t.equals("tc")) { if (!close) { inTc = true; first = true; cellFill = 0; } else { if (last >= 0) f[last] |= 4; inTc = false; } }
            else if (tbl == 1 && t.equals("shd") && inTc && first) cellFill = Docs.Look.rgb(Docs.attr(m.group(3), "w:fill"));
            pos = m.end();
        }
        return new int[][]{f, fill};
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
            if (!"w:".equals(m.group(1)) || !m.group(2).matches("p|r|t|tab|br|cr|sym|lastRenderedPageBreak|proofErr|softHyphen|noBreakHyphen")) return false;
        return true;
    }
    /** As wellFormed, as an unchecked exception (for tests). */
    static void wellFormedOrThrow(String x) { try { wellFormed(x); } catch (IOException e) { throw new IllegalStateException(e.getMessage() + ": " + x); } }
    /** Throws if x is not well-formed XML. */
    static void wellFormed(String x) throws IOException {
        try {
            SAXParserFactory f = SAXParserFactory.newInstance(); f.setNamespaceAware(true);
            try { f.setFeature("http://xml.org/sax/features/external-general-entities", false); } catch (Exception ignored) { }
            f.newSAXParser().parse(new InputSource(new StringReader(x.startsWith("\uFEFF") ? x.substring(1) : x)), new DefaultHandler()); // (without a byte order mark: some programs write one)
        } catch (Exception e) { throw new IOException("the changed document would not be valid (" + Ui.why(e) + ")"); }
    }

    /** The document part of the Word file z. */
    static String read(ZipFile z) throws IOException {
        String x = part(z, PART); if (x == null) throw new IOException("not a valid Word file");
        return x;
    }
    /** The Word file z to out with its document part replaced by doc; every other part copied as it is. */
    static void write(ZipFile z, OutputStream out, String doc) throws IOException { write(z, out, doc, null); }
    /** As write(z, out, doc), with the styles part replaced by styles too (unless null). */
    static void write(ZipFile z, OutputStream out, String doc, String styles) throws IOException {
        ZipEntry main = Docs.find(z, PART), look = Docs.find(z, "word/styles.xml"); // (their names in this file)
        ZipOutputStream zo = new ZipOutputStream(out);
        for (Enumeration<? extends ZipEntry> en = z.entries(); en.hasMoreElements(); ) {
            ZipEntry e = en.nextElement(); ZipEntry o = new ZipEntry(e.getName());
            if (e.getTime() != -1) o.setTime(e.getTime());
            zo.putNextEntry(o);
            if (main != null && e.getName().equals(main.getName())) zo.write(doc.getBytes(StandardCharsets.UTF_8));
            else if (styles != null && look != null && e.getName().equals(look.getName())) zo.write(styles.getBytes(StandardCharsets.UTF_8));
            else try (InputStream in = z.getInputStream(e)) { in.transferTo(zo); }
            zo.closeEntry();
        }
        zo.finish();
    }
}
