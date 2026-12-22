package io.github.tanay7.reader;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.Reader;
import java.io.Writer;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.Iterator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Set;
import java.util.function.LongConsumer;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/**
 * Saving a spreadsheet with changed cells. Only the cells changed are written anew, keeping their style; the rest of
 * the file is copied as it is: an .xlsx workbook's other parts and rows, an OpenDocument file's other cells, a CSV
 * file's other rows byte for byte. A value typed is stored as what it looks like: =formula, a number, TRUE or FALSE,
 * a percentage, a date or a time (in an .xlsx file only where the cell is formatted for one), else text. Formulas are
 * not calculated here; Excel and LibreOffice calculate them when they open the file. Pure Java (unit-tested).
 */
final class SheetSave {
    private SheetSave() { }
    /** A cell's place as one number: its row, then its column (14 bits, as Sheets.MAX_COLS is 16,384). */
    static long key(int r, int c) { return (long) r << 14 | c; }
    static int row(long k) { return (int) (k >>> 14); }
    static int col(long k) { return (int) (k & 16383); }
    /** The changes in row r. */
    static NavigableMap<Long, String> inRow(NavigableMap<Long, String> ed, int r) { return ed.subMap(key(r, 0), true, key(r + 1, 0), false); }

    // ---------- what a typed value is ----------
    static final Pattern NUM = Pattern.compile("[-+]?(?:\\d{1,3}(?:,\\d{3})+|\\d+)(?:\\.\\d*)?(?:[eE][-+]?\\d{1,3})?|[-+]?\\.\\d+(?:[eE][-+]?\\d{1,3})?"),
            PCT = Pattern.compile("([-+]?(?:\\d+(?:\\.\\d*)?|\\.\\d+))\\s?%"),
            DATE = Pattern.compile("(\\d{4})-(\\d{1,2})-(\\d{1,2})(?:[ T](\\d{1,2}):(\\d{2})(?::(\\d{2}))?)?"),
            TIME = Pattern.compile("(\\d{1,4}):(\\d{2})(?::(\\d{2}))?"); // (a length of time too: 36:00, up to Excel's 9999 hours)
    /**
     * What was typed into the editor, as it is taken: line breaks as \n and none at either end (a slip of the Enter
     * key); in a workbook, no spaces around a number, percentage, date, time or TRUE/FALSE, which a space typed after
     * it would turn into text (Excel and LibreOffice take them so too). Text keeps its spaces, and in CSV and TSV files
     * every value stays exactly as typed.
     */
    static String typed(String v, boolean csv) {
        v = v.replace("\r\n", "\n").replace('\r', '\n').replaceAll("^\n+|\n+$", "");
        if (!csv && kind(v) == 's') { String t = v.trim(); if ("npdtb".indexOf(kind(t)) >= 0) v = t; }
        return v;
    }
    /**
     * What v looks like: 'f' a formula, 'n' a number, 'b' TRUE or FALSE, 'p' a percentage, 'd' a date (and time),
     * 't' a time, 's' text, 'e' nothing. An apostrophe first makes it text whatever follows ('007), as in Excel; so
     * is a number too large or too small for a spreadsheet to hold (1e999).
     */
    static char kind(String v) {
        if (v.isEmpty()) return 'e';
        if (v.length() > 1 && v.charAt(0) == '=') return 'f';
        if (v.length() > 1 && v.charAt(0) == '\'') return 's';
        if (NUM.matcher(v).matches()) return held(v.replace(",", "")) ? 'n' : 's';
        if (v.equalsIgnoreCase("TRUE") || v.equalsIgnoreCase("FALSE")) return 'b';
        Matcher pm = PCT.matcher(v);
        if (pm.matches()) return held(pm.group(1)) ? 'p' : 's';
        Matcher d = DATE.matcher(v);
        if (d.matches()) return date(d) != null && (d.group(4) == null || secs(d, 4) >= 0) ? 'd' : 's';
        Matcher t = TIME.matcher(v);
        return t.matches() && secs(t, 1) >= 0 ? 't' : 's';
    }
    /** Whether a spreadsheet's numbers (64-bit floating point) can hold the number n: not beyond their range, nor too small to tell from 0. */
    static boolean held(String n) {
        try { double x = Double.parseDouble(n); return !Double.isInfinite(x) && !Double.isNaN(x) && (x != 0 || new BigDecimal(n.replace("+", "")).signum() == 0); }
        catch (NumberFormatException e) { return false; }
    }
    /** The text a typed value stands for: what follows its first apostrophe, if it starts with one. */
    static String text(String v) { return v.length() > 1 && v.charAt(0) == '\'' ? v.substring(1) : v; }
    /**
     * What is wrong with a formula typed, or null: Excel asks to repair a workbook that holds a formula it can't
     * read, so brackets and quotes left open, operators with nothing on one side, arguments parted by ";" (which
     * Excel shows in some languages, but never writes into a file) and formulas longer than Excel takes are not
     * saved. (Whether its functions exist and its cells make sense, Excel and LibreOffice say when they calculate it.)
     */
    static String formulaProblem(String v) {
        if (v.length() > 8193) return "it is longer than 8,192 characters"; // (v: with its =)
        int depth = 0, braces = 0; char last = 0;
        for (int i = 1; i < v.length(); i++) {
            char c = v.charAt(i);
            if (c == '"' || c == '\'') { // text, or a sheet's name: to its closing quote (a doubled quote is a quote)
                int e = i + 1;
                while (true) { e = v.indexOf(c, e); if (e < 0) return c == '"' ? "a quote (\") is not closed" : "a quote (') is not closed"; if (e + 1 < v.length() && v.charAt(e + 1) == c) e += 2; else break; }
                i = e; last = c; continue;
            }
            if (c == '[') { // a table's column or another workbook: a name of any characters, to its closing bracket
                i = bracket(v, i); last = ']';
                if (i < 0) return "a bracket is not closed";
                continue;
            }
            if (Character.isWhitespace(c)) continue;
            if (c == '(' || c == '{') depth++;
            else if ((c == ')' || c == '}') && --depth < 0) return "a bracket is closed that was not opened";
            if (c == '{') braces++; else if (c == '}') braces--;
            if (c == ';' && braces <= 0) return "put a comma between the parts, not “;”";
            boolean op = "+-*/^&=<>:".indexOf(last) >= 0, pair = last == '<' && (c == '=' || c == '>') || last == '>' && c == '='; // <=, <> and >= are one operator
            if ("*/^&=<>:".indexOf(c) >= 0 && !pair && (last == 0 || op || "(,{;".indexOf(last) >= 0)) return "there is nothing before “" + c + "”";
            if ((c == ')' || c == ',' || c == '}') && op) return "there is nothing after “" + last + "”";
            last = c;
        }
        if (depth > 0) return "a bracket is not closed";
        if (last == 0) return "it is empty";
        if ("+-*/^&=<>:,;(".indexOf(last) >= 0) return "it ends in “" + last + "”";
        return null;
    }
    /** Where the [ at i closes: brackets in it nest, and ' keeps the character after it (as in Table1[It''s]). -1: nowhere. */
    static int bracket(String v, int i) {
        for (int b = 0; i < v.length(); i++) {
            char c = v.charAt(i);
            if (c == '\'') i++; else if (c == '[') b++; else if (c == ']' && --b == 0) return i;
        }
        return -1;
    }
    /**
     * The functions Excel got after 2007 which a file holds under another name (with "_xlfn." before it): under their
     * own, Excel and LibreOffice show #NAME?. (LET and LAMBDA aren't here: their variables have such names too.)
     */
    static final Set<String> NEWER = Set.of(("ACOT ACOTH AGGREGATE ARABIC BASE BETA.DIST BETA.INV BINOM.DIST BINOM.DIST.RANGE BINOM.INV BITAND BITLSHIFT BITOR BITRSHIFT BITXOR "
            + "CEILING.MATH CEILING.PRECISE CHISQ.DIST CHISQ.DIST.RT CHISQ.INV CHISQ.INV.RT CHISQ.TEST CHOOSECOLS CHOOSEROWS COMBINA CONCAT CONFIDENCE.NORM CONFIDENCE.T COT COTH COVARIANCE.P COVARIANCE.S CSC CSCH "
            + "DAYS DECIMAL DROP ERF.PRECISE ERFC.PRECISE EXPAND EXPON.DIST F.DIST F.DIST.RT F.INV F.INV.RT F.TEST FILTER FLOOR.MATH FLOOR.PRECISE FORECAST.ETS FORECAST.ETS.CONFINT FORECAST.ETS.SEASONALITY FORECAST.ETS.STAT FORECAST.LINEAR FORMULATEXT "
            + "GAMMA GAMMA.DIST GAMMA.INV GAMMALN.PRECISE GAUSS HSTACK HYPGEOM.DIST IFNA IFS IMCOSH IMCOT IMCSC IMCSCH IMSEC IMSECH IMSINH IMTAN ISFORMULA ISOWEEKNUM LOGNORM.DIST LOGNORM.INV "
            + "MAXIFS MINIFS MODE.MULT MODE.SNGL MUNIT NEGBINOM.DIST NORM.DIST NORM.INV NORM.S.DIST NORM.S.INV NUMBERVALUE PDURATION PERCENTILE.EXC PERCENTILE.INC PERCENTRANK.EXC PERCENTRANK.INC PERMUTATIONA PHI POISSON.DIST "
            + "QUARTILE.EXC QUARTILE.INC RANDARRAY RANK.AVG RANK.EQ RRI SEC SECH SEQUENCE SHEET SHEETS SKEW.P SORT SORTBY STDEV.P STDEV.S SWITCH T.DIST T.DIST.2T T.DIST.RT T.INV T.INV.2T T.TEST TAKE TEXTAFTER TEXTBEFORE TEXTJOIN TEXTSPLIT TOCOL TOROW "
            + "UNICHAR UNICODE UNIQUE VAR.P VAR.S VSTACK WEIBULL.DIST WRAPCOLS WRAPROWS XLOOKUP XMATCH XOR Z.TEST").split(" "));
    /** A formula (with or without its =) with the newer functions under the names a file holds them by; or, with shown, one from a file with them as they are typed. */
    static String functions(String f, boolean shown) {
        if (shown && f.indexOf("_xlfn.") < 0) return f;
        StringBuilder o = new StringBuilder(f.length() + 16);
        for (int i = 0, n = f.length(); i < n; ) {
            char c = f.charAt(i); int e = i + 1;
            if (c == '"' || c == '\'') { while (e < n && f.charAt(e) != c) e++; e = Math.min(n, e + 1); } // text or a sheet's name, as it is (a doubled quote: two in a row)
            else if (c == '[') { int b = bracket(f, i); e = b < 0 ? n : b + 1; }
            else if (Character.isLetterOrDigit(c) || c == '_' || c == '.') {
                while (e < n && (Character.isLetterOrDigit(f.charAt(e)) || f.charAt(e) == '_' || f.charAt(e) == '.')) e++;
                String name = f.substring(i, e), bare = shown ? name.replaceFirst("^_xlfn\\.(_xlws\\.)?", "") : name, up = bare.toUpperCase(Locale.ROOT);
                if (e < n && f.charAt(e) == '(' && NEWER.contains(up)) name = shown ? bare : "_xlfn." + (up.equals("FILTER") || up.equals("SORT") ? "_xlws." : "") + up;
                o.append(name); i = e; continue;
            }
            o.append(f, i, e); i = e;
        }
        return o.toString();
    }
    /** A number typed (1,234.5 or +1e3) as XML numbers are written: no grouping, no plus sign, no trailing zeros after the point. */
    static String number(String v) { return plain(new BigDecimal(v.replace(",", "").replace("+", ""))); }
    static String plain(BigDecimal d) {
        if (d.scale() > 0) d = d.stripTrailingZeros();
        String s = d.toPlainString();
        return s.length() <= 24 ? s : d.toString();
    }
    static String percent(String v) { Matcher m = PCT.matcher(v); if (!m.matches()) throw new IllegalArgumentException(v); return plain(new BigDecimal(m.group(1).replace("+", "")).movePointLeft(2)); }
    static LocalDate date(Matcher d) {
        try { return LocalDate.of(Integer.parseInt(d.group(1)), Integer.parseInt(d.group(2)), Integer.parseInt(d.group(3))); }
        catch (DateTimeException | NumberFormatException e) { return null; }
    }
    /** The seconds of hours, minutes and (maybe) seconds in groups g, g+1, g+2; -1 if not a time (with a date, g > 1: of day). */
    static int secs(Matcher t, int g) {
        int h = Integer.parseInt(t.group(g)), m = Integer.parseInt(t.group(g + 1)), s = t.group(g + 2) == null ? 0 : Integer.parseInt(t.group(g + 2));
        return h > 23 && g > 1 || m > 59 || s > 59 ? -1 : h * 3600 + m * 60 + s;
    }
    /** A date or time typed as an Excel serial number (days since the end of 1899, or 1904); null before 1900 (or 1904). */
    static String serial(String v, boolean d1904) {
        long days = 0; int secs;
        Matcher d = DATE.matcher(v);
        if (d.matches()) {
            LocalDate x = date(d);
            if (x == null) return null;
            days = ChronoUnit.DAYS.between(d1904 ? LocalDate.of(1904, 1, 1) : LocalDate.of(1899, 12, 30), x);
            if (!d1904 && x.isBefore(LocalDate.of(1900, 3, 1))) days--; // the 1900 system counts a 29 February 1900 that never was
            if (days < (d1904 ? 0 : 1)) return null;
            secs = d.group(4) == null ? 0 : secs(d, 4);
        } else {
            Matcher t = TIME.matcher(v);
            if (!t.matches()) return null;
            secs = secs(t, 1);
        }
        if (secs < 0) return null;
        return plain(BigDecimal.valueOf(days).add(BigDecimal.valueOf(secs).divide(BigDecimal.valueOf(86400), 15, RoundingMode.HALF_UP)));
    }

    // ---------- XML ----------
    /** Text for XML: &, < and > (and " in an attribute) as entities; characters XML 1.0 doesn't allow left out. */
    static String xml(String s, boolean attr) {
        StringBuilder b = new StringBuilder(s.length() + 16);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '&') b.append("&amp;"); else if (c == '<') b.append("&lt;"); else if (c == '>') b.append("&gt;");
            else if (attr && c == '"') b.append("&quot;");
            else if (attr && (c == '\t' || c == '\n' || c == '\r')) b.append("&#").append((int) c).append(';');
            else if (c < 0x20 && c != '\t' && c != '\n' && c != '\r' || c == 0xFFFE || c == 0xFFFF) continue;
            else b.append(c);
        }
        return b.toString();
    }
    static final Pattern XESC = Pattern.compile("_x[0-9A-Fa-f]{4}_");
    /** Text for an Office Open XML file: what looks like an _xHHHH_ escape kept as it is, other control characters escaped so. */
    static String ooxml(String s) {
        StringBuilder b = new StringBuilder(s.length() + 8);
        Matcher m = XESC.matcher(s); int last = 0;
        while (m.find()) { b.append(s, last, m.start()).append("_x005F").append(m.group()); last = m.end(); }
        b.append(s, last, s.length());
        for (int i = b.length() - 1; i >= 0; i--) {
            char c = b.charAt(i);
            if (c < 0x20 && c != '\t' && c != '\n') b.replace(i, i + 1, String.format(Locale.ROOT, "_x%04X_", (int) c));
        }
        return xml(b.toString(), false);
    }
    /** The attribute text a without the attributes named. */
    static String drop(String a, String... names) {
        for (String n : names) a = a.replaceAll("\\s+" + Pattern.quote(n) + "\\s*=\\s*(\"[^\"]*\"|'[^']*')", "");
        return a;
    }
    /** An output stream whose close() only flushes: a writer over one ZIP entry. */
    static final class Keep extends FilterOutputStream {
        Keep(OutputStream o) { super(o); }
        @Override public void write(byte[] b, int off, int len) throws IOException { out.write(b, off, len); }
        @Override public void close() throws IOException { flush(); }
    }
    /** XML read in pieces: b holds the text from at on that is not yet written out. */
    static final class Src {
        final Reader in; final LongConsumer progress; final StringBuilder b = new StringBuilder(); final char[] buf = new char[1 << 16]; int at; boolean eof; long seen;
        Src(Reader in, LongConsumer progress) { this.in = in; this.progress = progress; }
        boolean more() throws IOException {
            if (eof) return false;
            int k = in.read(buf);
            if (k < 0) { eof = true; return false; }
            b.append(buf, 0, k); seen += k;
            if (b.length() - at > Docs.CAP) throw new IOException("the file is too large to save here"); // one row this long
            if (progress != null) progress.accept(seen);
            return true;
        }
        /** Where s is next, from i on, reading as needed; -1 if it isn't there. */
        int find(String s, int i) throws IOException {
            for (int from = i; ; ) {
                int k = b.indexOf(s, from);
                if (k >= 0) return k;
                from = Math.max(i, b.length() - s.length() + 1);
                if (!more()) return -1;
            }
        }
        /** Whether s comes next (compared in place: a search would read on to the end of what is read). */
        boolean at(String s) throws IOException {
            while (b.length() - at < s.length()) if (!more()) return false;
            for (int i = 0; i < s.length(); i++) if (b.charAt(at + i) != s.charAt(i)) return false;
            return true;
        }
        /** Drops what has been written out (indices before at). */
        void compact() { if (at > 1 << 20) { b.delete(0, at); at = 0; } }
        void rest(Writer w) throws IOException { w.append(b, at, b.length()); b.setLength(0); at = 0; while (more()) { w.append(b); b.setLength(0); } }
    }

    // ---------- Excel (.xlsx, .xlsm, .xltx, .xltm) ----------
    /**
     * An .xlsx workbook with the changes in edits (by the sheet's part, named as in the file: "xl/worksheets/sheet1.xml"). The changed sheets
     * are rewritten a row at a time; every other part is copied. The calculation chain is left out (Excel rebuilds it)
     * and the workbook asks to be calculated when opened, so formulas that use the changed cells show new results.
     * What is typed into the heading of a table is changed in edits to what a heading can hold (see headings).
     */
    static void xlsx(ZipFile z, OutputStream out, Map<String, NavigableMap<Long, String>> edits, LongConsumer progress) throws IOException {
        String wb = Docs.utf8(Docs.entry(z, "xl/workbook.xml"));
        if (wb.isEmpty()) throw new IOException("not a valid Excel file");
        boolean d1904 = Pattern.compile("date1904\\s*=\\s*[\"'](1|true)[\"']").matcher(wb).find();
        Docs.Styles st = Docs.styles(Docs.utf8(Docs.entry(z, "xl/styles.xml")));
        String rels = Docs.utf8(Docs.entry(z, "xl/_rels/workbook.xml.rels")), calc = null, calcRel = null;
        Matcher r = Pattern.compile("<(?:\\w+:)?Relationship\\b[^>]*>").matcher(rels);
        while (r.find()) if (String.valueOf(Docs.attr(r.group(), "Type")).endsWith("/calcChain")) { calcRel = r.group(); calc = Docs.rels(r.group(), "xl/").values().stream().findFirst().orElse(null); }
        Map<String, String> tables = headings(z, edits);
        ZipOutputStream zo = new ZipOutputStream(out);
        for (Enumeration<? extends ZipEntry> en = z.entries(); en.hasMoreElements(); ) {
            ZipEntry e = en.nextElement(); String n = e.getName(), usual = Docs.usual(n), table = tables.get(usual.toLowerCase(Locale.ROOT));
            if (usual.equalsIgnoreCase(calc)) continue;
            ZipEntry o = new ZipEntry(n);
            if (e.getTime() != -1) o.setTime(e.getTime());
            zo.putNextEntry(o);
            NavigableMap<Long, String> ed = edits.get(n);
            if (ed != null && !ed.isEmpty()) {
                Writer w = new OutputStreamWriter(new Keep(zo), StandardCharsets.UTF_8);
                try (Reader in = new InputStreamReader(z.getInputStream(e), StandardCharsets.UTF_8)) { sheet(in, w, ed, st, d1904, progress); }
                w.close();
            }
            else if (table != null) zo.write(table.getBytes(StandardCharsets.UTF_8));
            else if (usual.equals("xl/workbook.xml")) zo.write(fullCalc(wb).getBytes(StandardCharsets.UTF_8));
            else if (calc != null && n.equalsIgnoreCase("[Content_Types].xml"))
                zo.write(Docs.utf8(Docs.entry(z, n)).replaceAll("(?i)<(?:\\w+:)?Override\\b[^>]*PartName\\s*=\\s*[\"']/" + Pattern.quote(calc) + "[\"'][^>]*>", "").getBytes(StandardCharsets.UTF_8));
            else if (calcRel != null && usual.equals("xl/_rels/workbook.xml.rels")) zo.write(rels.replace(calcRel, "").getBytes(StandardCharsets.UTF_8));
            else try (InputStream in = z.getInputStream(e)) { in.transferTo(zo); }
            zo.closeEntry();
        }
        zo.finish();
    }
    static final Pattern TABLE = Pattern.compile("<(?:\\w+:)?(table|tableColumn)\\b((?:[^>\"']|\"[^\"]*\"|'[^']*')*+)>"), NAME = Pattern.compile("(\\sname\\s*=\\s*)(?:\"[^\"]*\"|'[^']*')");
    /**
     * The parts of the tables whose headings are changed in edits, with the new names (by part, in small letters).
     * A table's part names its columns as its headings do: where the two differ, Excel calls the file damaged. A
     * heading is text, has something in it and is there once, so edits gets a number or formula as text, "Column3" for
     * nothing, and "Name2" for a second "Name", as in Excel. A heading that formulas use by name isn't changed.
     */
    static Map<String, String> headings(ZipFile z, Map<String, NavigableMap<Long, String>> edits) throws IOException {
        HashMap<String, String> out = new HashMap<>();
        for (Map.Entry<String, NavigableMap<Long, String>> e : edits.entrySet()) {
            int s = e.getKey().lastIndexOf('/') + 1; String dir = e.getKey().substring(0, s);
            Matcher rel = Pattern.compile("<(?:\\w+:)?Relationship\\b[^>]*>").matcher(Docs.utf8(Docs.entry(z, dir + "_rels/" + e.getKey().substring(s) + ".rels")));
            while (rel.find()) {
                if (!String.valueOf(Docs.attr(rel.group(), "Type")).endsWith("/table")) continue;
                String part = Docs.rels(rel.group(), dir).values().stream().findFirst().orElse(null), x = part == null ? "" : Docs.utf8(Docs.entry(z, part));
                int[] at = null; List<String> names = new ArrayList<>();
                for (Matcher m = TABLE.matcher(x); m.find(); )
                    if (m.group(1).equals("tableColumn")) names.add(String.valueOf(Docs.attr(m.group(2), "name")));
                    else if (!"0".equals(Docs.attr(m.group(2), "headerRowCount"))) at = Sheets.range(Docs.attr(m.group(2), "ref"));
                if (at == null) continue;
                TreeMap<Integer, String> now = new TreeMap<>();
                for (Map.Entry<Long, String> c : inRow(e.getValue(), at[0]).entrySet()) { int i = col(c.getKey()) - at[1]; if (i >= 0 && i < names.size()) now.put(i, c.getValue()); }
                if (now.isEmpty()) continue;
                List<String> all = new ArrayList<>(names);
                for (int i : now.keySet()) all.set(i, null);
                for (Map.Entry<Integer, String> c : now.entrySet()) {
                    int i = c.getKey(); String t = text(c.getValue()), old = names.get(i);
                    if (t.isBlank()) t = "Column" + (i + 1);
                    if (t.length() > 255) t = t.substring(0, Character.isHighSurrogate(t.charAt(254)) ? 254 : 255); // as long as Excel lets a name be
                    String first = t;
                    for (int k = 2; taken(all, t); k++) t = first + k;
                    if (!t.equals(old) && used(z, old)) throw new IOException("formulas use the table heading \"" + old + "\" (" + Sheets.colName(at[1] + i) + (at[0] + 1) + ") by its name, so it can't be changed here");
                    all.set(i, t); e.getValue().put(key(at[0], at[1] + i), kind(t) == 's' && !t.startsWith("'") ? t : "'" + t);
                }
                StringBuilder b = new StringBuilder(); int last = 0, i = 0;
                for (Matcher m = TABLE.matcher(x); m.find(); ) {
                    if (!m.group(1).equals("tableColumn")) continue;
                    if (now.containsKey(i)) {
                        String to = ooxml(all.get(i)).replace("\"", "&quot;").replace("\n", "_x000a_").replace("\t", "&#9;");
                        b.append(x, last, m.start()).append(NAME.matcher(m.group()).replaceFirst("$1" + Matcher.quoteReplacement("\"" + to + "\""))); last = m.end();
                    }
                    i++;
                }
                out.put(part.toLowerCase(Locale.ROOT), b.append(x, last, x.length()).toString());
            }
        }
        return out;
    }
    private static boolean taken(List<String> names, String t) { for (String n : names) if (t.equalsIgnoreCase(n)) return true; return false; }
    /** Whether a formula of the workbook's sheets, tables or names has the table column's name in it ("Sales[Price]"). */
    private static boolean used(ZipFile z, String name) throws IOException {
        String find = "[" + xml(name.replace("_x000a_", "\n").replaceAll("(['\\[\\]#@])", "'$1"), false) + "]"; char[] buf = new char[1 << 16];
        for (Enumeration<? extends ZipEntry> en = z.entries(); en.hasMoreElements(); ) {
            ZipEntry e = en.nextElement(); String n = Docs.usual(e.getName());
            if (!n.equals("xl/workbook.xml") && !n.startsWith("xl/worksheets/sheet") && !n.startsWith("xl/tables/")) continue;
            StringBuilder b = new StringBuilder();
            try (Reader r = new InputStreamReader(z.getInputStream(e), StandardCharsets.UTF_8)) {
                for (int k; (k = r.read(buf)) > 0; ) { b.append(buf, 0, k); if (b.indexOf(find) >= 0) return true; b.delete(0, Math.max(0, b.length() - find.length())); }
            }
        }
        return false;
    }
    /** The workbook asks Excel to calculate everything when it opens. */
    static String fullCalc(String wb) {
        Matcher m = Pattern.compile("<((?:[\\w.-]+:)?)calcPr\\b([^>]*?)(/?)>").matcher(wb);
        if (m.find()) return wb.substring(0, m.start()) + "<" + m.group(1) + "calcPr" + drop(m.group(2), "fullCalcOnLoad") + " fullCalcOnLoad=\"1\"" + m.group(3) + ">" + wb.substring(m.end());
        int at = -1; String pre = "";
        Matcher e = Pattern.compile("</((?:[\\w.-]+:)?)(?:sheets|functionGroups|externalReferences|definedNames)>|<((?:[\\w.-]+:)?)(?:functionGroups|externalReferences|definedNames)\\b[^>]*/>").matcher(wb);
        while (e.find()) { at = e.end(); pre = e.group(1) != null ? e.group(1) : e.group(2); } // calcPr comes after these
        return at < 0 ? wb : wb.substring(0, at) + "<" + pre + "calcPr fullCalcOnLoad=\"1\"/>" + wb.substring(at);
    }
    /** A sheet's XML from in to w with the rows in ed changed or added; the other rows, and everything around them, as they are. */
    static void sheet(Reader in, Writer w, NavigableMap<Long, String> ed, Docs.Styles st, boolean d1904, LongConsumer progress) throws IOException {
        Src s = new Src(in, progress);
        int i = s.find("sheetData", 0), lt = i < 0 ? -1 : s.b.lastIndexOf("<", i), gt = i < 0 ? -1 : s.find(">", i);
        if (i < 0 || lt < 0 || gt < 0) throw new IOException("not a valid Excel sheet");
        String pre = s.b.substring(lt + 1, i);
        if (!pre.isEmpty() && !pre.matches("[\\w.-]+:")) throw new IOException("not a valid Excel sheet");
        boolean empty = s.b.charAt(gt - 1) == '/';
        ArrayList<int[]> cols = new ArrayList<>(); // {first, last column, style}: a new cell takes its column's format, as in Excel
        Matcher cm = Pattern.compile("<(?:[\\w.-]+:)?col\\b([^>]*)>").matcher(s.b.substring(0, lt));
        while (cm.find()) { int st0 = Docs.toInt(Docs.attr(cm.group(1), "style"), 0); if (st0 > 0) cols.add(new int[]{Docs.toInt(Docs.attr(cm.group(1), "min"), 1) - 1, Docs.toInt(Docs.attr(cm.group(1), "max"), 1) - 1, st0}); }
        w.append(s.b, 0, empty ? gt - 1 : gt).append('>'); // <sheetData/> opens: rows go in it
        s.at = gt + 1;
        int prev = -1;
        if (!empty) while (true) {
            int lt2 = s.find("<", s.at);
            if (lt2 < 0) throw new IOException("not a valid Excel sheet");
            w.append(s.b, s.at, lt2); s.at = lt2; // white space between rows
            if (s.at("</")) break;
            if (s.at("<!--")) { int e = s.find("-->", lt2); if (e < 0) throw new IOException("not a valid Excel sheet"); w.append(s.b, lt2, e + 3); s.at = e + 3; continue; }
            String open = "<" + pre + "row";
            if (!s.at(open) || s.b.length() <= lt2 + open.length() && !s.more() || "> \t\r\n/".indexOf(s.b.charAt(lt2 + open.length())) < 0) throw new IOException("unexpected content in a sheet");
            int tagEnd = s.find(">", lt2);
            if (tagEnd < 0) throw new IOException("not a valid Excel sheet");
            boolean self = s.b.charAt(tagEnd - 1) == '/';
            String close = "</" + pre + "row>";
            int end = self ? tagEnd + 1 : s.find(close, tagEnd);
            if (end < 0) throw new IOException("not a valid Excel sheet");
            if (!self) end += close.length();
            String attrs = s.b.substring(lt2 + open.length(), self ? tagEnd - 1 : tagEnd);
            int r = Docs.toInt(Docs.attr(attrs, "r"), prev + 2) - 1;
            if (r <= prev || r >= Sheets.MAX_ROWS) throw new IOException("the rows of this sheet are out of order");
            prev = newRows(w, pre, ed, prev, r, st, d1904, cols);
            NavigableMap<Long, String> mine = inRow(ed, r);
            if (!mine.isEmpty()) w.append(row(pre, r, attrs, self ? null : s.b.substring(tagEnd + 1, end - close.length()), mine, st, d1904, cols));
            else if (Docs.attr(attrs, "r") == null) w.append(open).append(" r=\"").append(String.valueOf(r + 1)).append('"').append(s.b, lt2 + open.length(), end); // rows added before it: say where it is
            else w.append(s.b, lt2, end);
            prev = r; s.at = end; s.compact();
        }
        newRows(w, pre, ed, prev, Integer.MAX_VALUE, st, d1904, cols);
        if (empty) w.append("</").append(pre).append("sheetData>");
        s.rest(w);
    }
    /** Writes the changed rows after row prev and before row r that the sheet doesn't have; the last row written. */
    static int newRows(Writer w, String pre, NavigableMap<Long, String> ed, int prev, int r, Docs.Styles st, boolean d1904, List<int[]> cols) throws IOException {
        for (Long k; (k = ed.ceilingKey(key(prev + 1, 0))) != null && row(k) < r; ) {
            int n = row(k);
            String body = row(pre, n, "", null, inRow(ed, n), st, d1904, cols);
            if (body.indexOf("<" + pre + "c ") >= 0) w.append(body); // only cleared cells: no row
            prev = n;
        }
        return prev;
    }
    /**
     * Row r with its cells changed as ed says: cells in column order, each with its address; the rest of the row kept.
     * A new cell takes the row's format if the row has one, else its column's (cols), as Excel gives a cell typed into.
     */
    static String row(String pre, int r, String attrs, String body, NavigableMap<Long, String> ed, Docs.Styles st, boolean d1904, List<int[]> cols) throws IOException {
        String rs = String.valueOf(Docs.attr(attrs, "customFormat")).matches("1|true") ? Docs.attr(attrs, "s") : null;
        StringBuilder o = new StringBuilder("<").append(pre).append("row r=\"").append(r + 1).append('"').append(drop(attrs, "r", "spans")).append('>');
        Iterator<Map.Entry<Long, String>> it = ed.entrySet().iterator();
        Map.Entry<Long, String> e = it.hasNext() ? it.next() : null;
        int last = -1, pos = 0;
        if (body != null) {
            for (int[] c = Docs.element(body, 0, body.length(), "c"); c != null; c = Docs.element(body, c[5], body.length(), "c")) { // as Sheets.xlsxRows reads them
                String ca = body.substring(c[1], c[2]), ref = Docs.attr(ca, "r");
                int col = ref != null ? Docs.column(ref) - 1 : last + 1;
                if (col <= last || col >= Sheets.MAX_COLS) throw new IOException("the cells of this sheet are out of order");
                o.append(body, pos, c[0]);
                for (; e != null && col(e.getKey()) < col; e = it.hasNext() ? it.next() : null) if (!e.getValue().isEmpty()) o.append(cell(pre, r, col(e.getKey()), fresh(rs, cols, col(e.getKey())), e.getValue(), st, d1904));
                int nameEnd = c[1];
                String cpre = body.substring(c[0] + 1, nameEnd - 1); // this cell's own prefix
                if (e != null && col(e.getKey()) == col) { o.append(cell(cpre, r, col, ca, e.getValue(), st, d1904)); e = it.hasNext() ? it.next() : null; }
                else if (ref == null) o.append('<').append(cpre).append("c r=\"").append(Sheets.colName(col)).append(r + 1).append('"').append(body, nameEnd, c[5]);
                else o.append(body, c[0], c[5]);
                last = col; pos = c[5];
            }
        }
        for (; e != null; e = it.hasNext() ? it.next() : null) if (!e.getValue().isEmpty()) o.append(cell(pre, r, col(e.getKey()), fresh(rs, cols, col(e.getKey())), e.getValue(), st, d1904)); // after the row's cells, before what else it holds; a new cell cleared: none
        if (body != null) o.append(body, pos, body.length());
        return o.append("</").append(pre).append("row>").toString();
    }
    /** The attributes of a new cell in column c: the row's style (rs), else its column's; null for none. */
    static String fresh(String rs, List<int[]> cols, int c) {
        if (rs != null && !rs.equals("0")) return " s=\"" + rs + "\"";
        for (int[] x : cols) if (c >= x[0] && c <= x[1]) return " s=\"" + x[2] + "\"";
        return null;
    }
    /** A cell holding v, keeping old's attributes (its style) but its type; "" for a cleared cell without a style. */
    static String cell(String pre, int r, int c, String old, String v, Docs.Styles st, boolean d1904) {
        String sa = old == null ? null : Docs.attr(old, "s"), code = st.code(Docs.toInt(sa, 0));
        int fk = st.kind(Docs.toInt(sa, 0));
        StringBuilder o = new StringBuilder("<").append(pre).append("c r=\"").append(Sheets.colName(c)).append(r + 1).append('"').append(old == null ? "" : drop(old, "r", "t", "cm", "vm"));
        char k = "@".equals(code) && kind(v) != 'f' && kind(v) != 'e' ? 's' : kind(v); // a cell formatted as text keeps what is typed as text
        String num = null;
        if (k == 'n') num = number(v);
        else if (k == 'p' && NumFmt.percent(code)) num = percent(v);
        else if ((k == 'd' || k == 't') && fk > 0) num = serial(v, d1904);
        String end = "</" + pre + "c>";
        switch (k) {
            case 'e': return sa == null || sa.equals("0") ? "" : o.append("/>").toString(); // its style stays
            case 'f': return o.append("><").append(pre).append("f>").append(ooxml(functions(v.substring(1), false))).append("</").append(pre).append("f>").append(end).toString();
            case 'b': return o.append(" t=\"b\"><").append(pre).append("v>").append(v.equalsIgnoreCase("TRUE") ? 1 : 0).append("</").append(pre).append("v>").append(end).toString();
            default:
                if (num != null) return o.append("><").append(pre).append("v>").append(num).append("</").append(pre).append("v>").append(end).toString();
                return o.append(" t=\"inlineStr\"><").append(pre).append("is><").append(pre).append("t xml:space=\"preserve\">").append(ooxml(text(v)))
                        .append("</").append(pre).append("t></").append(pre).append("is>").append(end).toString();
        }
    }

    // ---------- OpenDocument (.ods, .ots; flat .fods) ----------
    static final String MSOXL = "http://schemas.microsoft.com/office/excel/formula";
    /** An OpenDocument spreadsheet with the changes in edits (by the table's place among the file's tables). */
    static void ods(ZipFile z, OutputStream out, Map<Integer, NavigableMap<Long, String>> edits, LongConsumer progress) throws IOException {
        if (z.getEntry("content.xml") == null) throw new IOException("not a valid OpenDocument file");
        ZipOutputStream zo = new ZipOutputStream(out);
        ZipEntry mt = z.getEntry("mimetype");
        if (mt != null) { // first, and stored as it is, as OpenDocument requires
            byte[] b; try (InputStream in = z.getInputStream(mt)) { b = in.readNBytes(1 << 16); }
            ZipEntry o = new ZipEntry("mimetype"); CRC32 crc = new CRC32(); crc.update(b);
            o.setMethod(ZipEntry.STORED); o.setSize(b.length); o.setCompressedSize(b.length); o.setCrc(crc.getValue());
            zo.putNextEntry(o); zo.write(b); zo.closeEntry();
        }
        for (Enumeration<? extends ZipEntry> en = z.entries(); en.hasMoreElements(); ) {
            ZipEntry e = en.nextElement(); String n = e.getName();
            if (n.equals("mimetype")) continue;
            ZipEntry o = new ZipEntry(n);
            if (e.getTime() != -1) o.setTime(e.getTime());
            zo.putNextEntry(o);
            if (n.equals("content.xml")) {
                Writer w = new OutputStreamWriter(new Keep(zo), StandardCharsets.UTF_8);
                try (Reader in = new InputStreamReader(z.getInputStream(e), StandardCharsets.UTF_8)) { ods(in, w, edits, progress); }
                w.close();
            } else try (InputStream in = z.getInputStream(e)) { in.transferTo(zo); }
            zo.closeEntry();
        }
        zo.finish();
    }
    /** An OpenDocument spreadsheet's XML (content.xml, or a whole .fods file) from in to w, with the changes in edits. */
    static void ods(Reader in, Writer w, Map<Integer, NavigableMap<Long, String>> edits, LongConsumer progress) throws IOException {
        OdsOut o = new OdsOut(w, edits);
        char[] buf = new char[1 << 16]; StringBuilder pend = new StringBuilder(); long seen = 0;
        for (int k; (k = in.read(buf)) > 0; ) {
            pend.append(buf, 0, k); seen += k;
            int cut = pend.lastIndexOf(">") + 1; // whole tags only; the text after the last one waits for the rest
            if (cut > 0) { o.feed(pend, cut); pend.delete(0, cut); }
            else if (pend.length() > Docs.CAP) throw new IOException("the file is too large to save here");
            if (progress != null) progress.accept(seen);
        }
        o.feed(pend, pend.length());
        if (o.row != null) throw new IOException("the file ended early");
        if (o.left > 0) throw new IOException("some changed cells have no place in the file");
    }
    /** The OpenDocument writer's state: which table and row it is in, and a row being collected to be changed. */
    static final class OdsOut {
        final Writer w; final Map<Integer, NavigableMap<Long, String>> edits; final boolean formulas;
        boolean root = true, sheets; int tables, ordinal = -1, next; // next: the number of the table's next row
        NavigableMap<Long, String> ed; StringBuilder row; int rowAt, rowRep, depth; // a row with changes, its number and repeat count, rows open in it
        int left; // changes not written (left over at the end: an error)
        OdsOut(Writer w, Map<Integer, NavigableMap<Long, String>> edits) {
            this.w = w; this.edits = edits;
            boolean f = false; for (NavigableMap<Long, String> m : edits.values()) for (String v : m.values()) f |= kind(v) == 'f';
            formulas = f;
            for (NavigableMap<Long, String> m : edits.values()) left += m.size();
        }
        void feed(CharSequence x, int end) throws IOException {
            Docs.Tags m = new Docs.Tags(x, 0, end);
            int last = 0;
            while (m.find()) {
                if (m.start() > last) out(x.subSequence(last, m.start())); // what no token matched: the "<" of "<?xml" or "<!--"
                last = m.end();
                String raw = m.group();
                if (row != null) {
                    row.append(raw);
                    if (m.group(5) == null && m.group(2).equals("table:table-row")) {
                        if (m.group(1).isEmpty() && m.group(4).isEmpty()) depth++;
                        else if (!m.group(1).isEmpty() && --depth == 0) { w.append(rows(row.toString(), rowAt, rowRep, ed)); row = null; }
                    }
                    continue;
                }
                if (m.group(5) != null) { w.append(raw); continue; }
                boolean close = !m.group(1).isEmpty(), empty = !m.group(4).isEmpty(); String tag = m.group(2), a = m.group(3);
                if (root && !close) { // the root element: the namespace of formulas typed the Excel way
                    root = false;
                    if (formulas && !a.contains("xmlns:msoxl=")) raw = "<" + tag + a + " xmlns:msoxl=\"" + MSOXL + "\"" + (empty ? "/>" : ">");
                }
                switch (tag) {
                    case "office:spreadsheet": sheets = !close; break;
                    case "table:table":
                        if (!sheets) break;
                        if (!close && tables == 0) { // a sheet starts
                            ordinal++; next = 0; ed = edits.get(ordinal);
                            if (ed != null && ed.isEmpty()) ed = null;
                            if (empty && ed != null) { w.append(raw, 0, raw.length() - 2).append('>'); tail(); w.append("</table:table>"); ed = null; continue; }
                        }
                        if (!close && !empty) tables++;
                        else if (close && tables == 1) { tail(); tables--; ed = null; }
                        else if (close) tables--;
                        break;
                    case "table:named-expressions": case "calcext:conditional-formats": case "calcext:sparkline-groups": if (!close && tables == 1) tail(); break; // after the rows: new rows go before it
                    case "table:table-row":
                        if (tables != 1 || ed == null || close) break;
                        int rep = Math.max(1, Docs.toInt(Docs.attr(a, "table:number-rows-repeated"), 1));
                        Long k = ed.ceilingKey(key(next, 0));
                        if (k != null && row(k) < (long) next + rep) { // a changed row is in these
                            if (empty) { w.append(rows(raw, next, rep, ed)); next += rep; continue; }
                            row = new StringBuilder(raw); rowAt = next; rowRep = rep; depth = 1; next += rep; continue;
                        }
                        next = (int) Math.min((long) next + rep, Integer.MAX_VALUE);
                        break;
                    default:
                }
                w.append(raw);
            }
            if (end > last) out(x.subSequence(last, end));
        }
        void out(CharSequence s) throws IOException { if (row != null) row.append(s); else w.append(s); }
        /** The changed rows past the table's last row, as new rows. */
        void tail() throws IOException {
            if (ed == null) return;
            for (Long k; (k = ed.ceilingKey(key(next, 0))) != null; ) {
                int r = row(k);
                if (r > next) w.append("<table:table-row").append(r - next > 1 ? " table:number-rows-repeated=\"" + (r - next) + "\"" : "").append("><table:table-cell/></table:table-row>");
                w.append("<table:table-row>").append(cells(new ArrayList<>(), inRow(ed, r))).append("</table:table-row>");
                left -= inRow(ed, r).size(); next = r + 1;
            }
            ed = null;
        }
        /** A row element repeated rep times from row at, split so that each changed row stands alone with its cells changed. */
        String rows(String el, int at, int rep, NavigableMap<Long, String> ed) throws IOException {
            int gt = el.indexOf('>'); boolean self = el.charAt(gt - 1) == '/';
            String attrs = el.substring("<table:table-row".length(), self ? gt - 1 : gt), body = self ? "" : el.substring(gt + 1, el.lastIndexOf("</table:table-row>")), plain = drop(attrs, "table:number-rows-repeated");
            List<String[]> cells = cells(body);
            StringBuilder o = new StringBuilder();
            int r = at;
            for (Long k; (k = ed.ceilingKey(key(r, 0))) != null && row(k) < (long) at + rep; ) {
                int e = row(k);
                if (e > r) o.append(copy(plain, e - r, self, body));
                o.append("<table:table-row").append(plain).append('>').append(cells(cells, inRow(ed, e))).append("</table:table-row>");
                left -= inRow(ed, e).size(); r = e + 1;
            }
            if (r < (long) at + rep) o.append(copy(plain, (int) ((long) at + rep - r), self, body));
            return o.toString();
        }
        static String copy(String attrs, int n, boolean self, String body) {
            String a = attrs + (n > 1 ? " table:number-rows-repeated=\"" + n + "\"" : "");
            return self ? "<table:table-row" + a + "/>" : "<table:table-row" + a + ">" + body + "</table:table-row>";
        }
    }
    /** A row's cells: {element, name, attributes, content (null if empty)}, in order. */
    static List<String[]> cells(String body) throws IOException {
        ArrayList<String[]> out = new ArrayList<>();
        Docs.Tags m = new Docs.Tags(body, 0, body.length());
        int start = -1, depth = 0; String name = null, attrs = null; int contentAt = 0;
        while (m.find()) {
            if (m.group(5) != null) continue;
            String tag = m.group(2); boolean close = !m.group(1).isEmpty(), empty = !m.group(4).isEmpty();
            if (!tag.equals("table:table-cell") && !tag.equals("table:covered-table-cell")) continue;
            if (depth == 0 && !close) {
                if (empty) { out.add(new String[]{m.group(), tag, m.group(3), null}); continue; }
                start = m.start(); name = tag; attrs = m.group(3); contentAt = m.end(); depth = 1;
            } else if (!close && !empty) depth++;
            else if (close && --depth == 0) out.add(new String[]{body.substring(start, m.end()), name, attrs, body.substring(contentAt, m.start())});
            else if (close && depth < 0) throw new IOException("not a valid OpenDocument file");
        }
        if (depth != 0) throw new IOException("not a valid OpenDocument file");
        return out;
    }
    /** A row's cells with the changes in ed (all in one row): repeated cells split where a changed cell is; new cells after the last. */
    static String cells(List<String[]> cells, NavigableMap<Long, String> ed) throws IOException {
        StringBuilder o = new StringBuilder();
        long base = ed.isEmpty() ? 0 : (long) row(ed.firstKey()) << 14, c = 0; // the row's first key; the next cell's column
        for (String[] x : cells) {
            long end = c + Math.max(1, Docs.toInt(Docs.attr(x[2], "table:number-columns-repeated"), 1));
            NavigableMap<Long, String> here = c >= 16384 ? Collections.emptyNavigableMap() : ed.subMap(base + c, true, base + Math.min(end, 16384), false);
            if (here.isEmpty()) { o.append(x[0]); c = end; continue; }
            if (x[1].equals("table:covered-table-cell")) throw new IOException("a changed cell is hidden under a merged cell");
            String plain = drop(x[2], "table:number-columns-repeated");
            long at = c;
            for (Map.Entry<Long, String> e : here.entrySet()) {
                int k = col(e.getKey());
                if (k > at) o.append(repeat(x, plain, k - at));
                o.append(odsCell(plain, x[3], e.getValue()));
                at = k + 1;
            }
            if (end > at) o.append(repeat(x, plain, end - at));
            c = end;
        }
        if (c < 16384) for (Map.Entry<Long, String> e : ed.tailMap(base + c, true).entrySet()) { // past the row's last cell
            int k = col(e.getKey());
            if (k > c) o.append("<table:table-cell").append(k - c > 1 ? " table:number-columns-repeated=\"" + (k - c) + "\"" : "").append("/>");
            o.append(odsCell("", null, e.getValue()));
            c = k + 1;
        }
        return o.toString();
    }
    static String repeat(String[] x, String plain, long n) {
        String a = plain + (n > 1 ? " table:number-columns-repeated=\"" + n + "\"" : "");
        return x[3] == null ? "<" + x[1] + a + "/>" : "<" + x[1] + a + ">" + x[3] + "</" + x[1] + ">";
    }
    /** A cell holding v, keeping its style, notes and pictures (attrs and content of the cell it replaces). */
    static String odsCell(String attrs, String content, String v) {
        String a = drop(attrs, "table:number-columns-repeated", "office:value-type", "office:value", "office:date-value", "office:time-value", "office:boolean-value",
                "office:string-value", "office:currency", "table:formula", "calcext:value-type", "table:number-matrix-columns-spanned", "table:number-matrix-rows-spanned");
        StringBuilder o = new StringBuilder("<table:table-cell").append(a);
        String keep = keep(content), p, cur = "currency".equals(Docs.attr(attrs, "office:value-type")) ? Docs.attr(attrs, "office:currency") : null;
        char k = kind(v);
        switch (k) {
            case 'e': return keep.isEmpty() ? o.append("/>").toString() : o.append('>').append(keep).append("</table:table-cell>").toString();
            case 'f': return o.append(" table:formula=\"").append(xml("msoxl:" + functions(v, false), true)).append("\">").append(keep).append("</table:table-cell>").toString();
            case 'n': // an amount of money stays one
                if ("currency".equals(Docs.attr(attrs, "office:value-type"))) o.append(" office:value-type=\"currency\"").append(cur == null ? "" : " office:currency=\"" + xml(cur, true) + "\"");
                else o.append(" office:value-type=\"float\"");
                o.append(" office:value=\"").append(number(v)).append('"'); p = v; break;
            case 'p': o.append(" office:value-type=\"percentage\" office:value=\"").append(percent(v)).append('"'); p = v; break;
            case 'b': o.append(" office:value-type=\"boolean\" office:boolean-value=\"").append(v.equalsIgnoreCase("TRUE")).append('"'); p = v.toUpperCase(Locale.ROOT); break;
            case 'd': {
                Matcher d = DATE.matcher(v); d.matches(); LocalDate x = date(d);
                o.append(" office:value-type=\"date\" office:date-value=\"").append(x);
                if (d.group(4) != null) { int s = secs(d, 4); o.append(String.format(Locale.ROOT, "T%02d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)); }
                o.append('"'); p = v; break;
            }
            case 't': {
                Matcher t = TIME.matcher(v); t.matches(); int s = secs(t, 1);
                o.append(String.format(Locale.ROOT, " office:value-type=\"time\" office:time-value=\"PT%02dH%02dM%02dS\"", s / 3600, s / 60 % 60, s % 60)); p = v; break;
            }
            default: o.append(" office:value-type=\"string\""); p = text(v);
        }
        return o.append('>').append(keep).append(paragraphs(p)).append("</table:table-cell>").toString();
    }
    /** A cell's content without its text (its paragraphs): what else it holds, such as a note or a picture. */
    static String keep(String content) {
        if (content == null || content.isEmpty()) return "";
        StringBuilder o = new StringBuilder(); Docs.Tags m = new Docs.Tags(content, 0, content.length());
        int depth = 0, skip = 0, last = 0; // skip: inside a paragraph being left out
        while (m.find()) {
            if (skip == 0) o.append(content, last, m.start()); // what no token matched
            last = m.end();
            boolean tag = m.group(5) == null, close = tag && !m.group(1).isEmpty(), empty = tag && !m.group(4).isEmpty();
            boolean para = tag && (m.group(2).equals("text:p") || m.group(2).equals("text:h") || m.group(2).equals("text:list"));
            if (skip > 0) { if (tag && !empty) skip += close ? -1 : 1; continue; }
            if (para && depth == 0 && !close) { if (!empty) skip = 1; continue; }
            if (tag && !empty) depth += close ? -1 : 1;
            o.append(m.group());
        }
        if (skip == 0) o.append(content, last, content.length());
        return o.toString();
    }
    /** Text as OpenDocument paragraphs: one per line, runs of spaces and tabs kept. */
    static String paragraphs(String v) {
        StringBuilder o = new StringBuilder();
        for (String line : v.replace("\r", "").split("\n", -1)) {
            o.append("<text:p>");
            for (int i = 0; i < line.length(); ) {
                char c = line.charAt(i);
                if (c == '\t') { o.append("<text:tab/>"); i++; continue; }
                if (c == ' ' && (i == 0 || line.charAt(i - 1) == ' ' || i + 1 == line.length() || line.charAt(i + 1) == ' ')) {
                    int j = i; while (j < line.length() && line.charAt(j) == ' ') j++;
                    if (j - i == 1 && i > 0 && j < line.length()) o.append(' '); else o.append("<text:s").append(j - i > 1 ? " text:c=\"" + (j - i) + "\"" : "").append("/>");
                    i = j; continue;
                }
                int j = i; while (j < line.length() && line.charAt(j) != '\t' && line.charAt(j) != ' ') j++;
                if (j == i) j++; // a single space between words
                o.append(xml(line.substring(i, j), false)); i = j;
            }
            o.append("</text:p>");
        }
        return o.toString();
    }

    // ---------- checking what was saved ----------
    /**
     * Whether got, read back from a saved .xlsx sheet with no formats applied (see verifyXlsx), is what was typed (v):
     * the same text or formula, or the number, percentage, date or time it stands for (to the 15 digits a number
     * shows). Text is exact; a number typed into a cell formatted as text reads back as its text.
     */
    static boolean same(String v, String got, boolean d1904) {
        char k = kind(v);
        if (k == 'e') return got.isEmpty();
        if (k == 'f') return got.equals(functions(functions(v, false), true)); // (a newer function's name: in capitals)
        if (got.equals(text(v))) return true; // text, or what a cell kept as text
        if (k == 'b') return got.equalsIgnoreCase(v);
        String want = k == 'n' ? number(v) : k == 'p' ? percent(v) : k == 'd' || k == 't' ? serial(v, d1904) : null;
        if (want == null) return false;
        try { return new BigDecimal(got).compareTo(new BigDecimal(want).round(new java.math.MathContext(15))) == 0; }
        catch (NumberFormatException e) { return false; }
    }
    /**
     * Reads a saved workbook's changed sheets again, without their formats, and checks every change holds what was
     * typed, where it was typed: throws with the first cell that doesn't. tmp: a folder for the cells read.
     */
    static void verifyXlsx(ZipFile z, Map<String, NavigableMap<Long, String>> edits, File tmp) throws IOException {
        boolean d1904 = Pattern.compile("date1904\\s*=\\s*[\"'](1|true)[\"']").matcher(Docs.utf8(Docs.entry(z, "xl/workbook.xml"))).find();
        int n = 0;
        for (Map.Entry<String, NavigableMap<Long, String>> e : edits.entrySet()) {
            ZipEntry part = z.getEntry(e.getKey());
            if (part == null) throw new IOException("the saved file has no sheet " + e.getKey());
            File cells = new File(tmp, "check" + (n++) + ".cells");
            try (Sheets.CellWriter w = new Sheets.CellWriter(cells); Reader r = new InputStreamReader(z.getInputStream(part), StandardCharsets.UTF_8)) {
                char[] buf = new char[1 << 20]; StringBuilder pend = new StringBuilder(); int[] prev = {-1};
                for (int k; (k = r.read(buf)) > 0; ) {
                    pend.append(buf, 0, k);
                    int cut = Docs.rowsEnd(pend);
                    if (cut > 0) { Sheets.xlsxRows(pend.substring(0, cut), w, prev, List.of(), Docs.Styles.NONE, false, null); pend.delete(0, cut); }
                    else if (pend.length() > Docs.CAP) throw new IOException("the file is too large to check here");
                }
                Sheets.xlsxRows(pend.toString(), w, prev, List.of(), Docs.Styles.NONE, false, null);
            }
            Sheets.Table t = Sheets.Table.open(new Sheets.Sheet("", cells, false, '\t'));
            try {
                t.index(null);
                for (Map.Entry<Long, String> c : e.getValue().entrySet()) {
                    String got = t.cell(row(c.getKey()), col(c.getKey()));
                    if (!same(c.getValue(), got, d1904)) throw new IOException("the saved file doesn't hold " + Sheets.colName(col(c.getKey())) + (row(c.getKey()) + 1) + " as typed");
                }
            } finally { t.close(); cells.delete(); }
        }
    }
    /**
     * Checks a saved OpenDocument sheet or CSV file, read back as the grid shows it: every change is there as typed
     * (in a sheet: TRUE, FALSE and newer functions' names in capitals, text without the apostrophe that made it text).
     */
    static void verifyShown(Sheets.Table back, NavigableMap<Long, String> ed, boolean csv) throws IOException {
        for (Map.Entry<Long, String> e : ed.entrySet()) {
            String v = e.getValue(), got = back.cell(row(e.getKey()), col(e.getKey()));
            String want = csv ? v : kind(v) == 'b' ? v.toUpperCase(Locale.ROOT) : kind(v) == 'f' ? functions(functions(v, false), true) : text(v);
            if (!got.equals(want)) throw new IOException("the saved file doesn't hold " + Sheets.colName(col(e.getKey())) + (row(e.getKey()) + 1) + " as typed");
        }
    }

    // ---------- CSV and TSV ----------
    /**
     * A CSV or TSV file (read from base on, in cs) with the changed rows rewritten and the others copied byte for byte;
     * new rows at the end. A value its encoding can't hold makes the whole file UTF-8 (with a byte-order mark).
     */
    static void csv(File f, long base, Charset cs, char sep, NavigableMap<Long, String> ed, OutputStream out, LongConsumer progress) throws IOException {
        boolean utf8 = false;
        if (!cs.name().startsWith("UTF-8")) for (String v : ed.values()) if (!cs.newEncoder().canEncode(v)) { utf8 = true; break; }
        Charset oc = utf8 ? StandardCharsets.UTF_8 : cs;
        try (InputStream in = new FileInputStream(f)) {
            byte[] head = in.readNBytes((int) base);
            if (utf8) out.write(new byte[]{(byte) 0xEF, (byte) 0xBB, (byte) 0xBF}); else out.write(head);
            Sheets.Scan sc = new Sheets.Scan(true, sep, base);
            ByteArrayOutputStream cur = new ByteArrayOutputStream(); // the row being read, when it changes (or all rows, when the file becomes UTF-8)
            byte[] buf = new byte[1 << 20]; long pos = base, rowStart = base; int r = 0, before = -1; String nl = null; boolean ended = true; // before: the byte before the buffer
            boolean mine = !inRow(ed, 0).isEmpty() || utf8;
            for (int k; (k = in.read(buf)) > 0; ) {
                int from = 0;
                for (int i = 0; i < k; i++) {
                    if (sc.step(buf[i] & 255, pos + i) != 2) continue;
                    if (nl == null) nl = (i > 0 ? buf[i - 1] : before) == '\r' ? "\r\n" : "\n"; // the file's line breaks, for rows added
                    if (mine) { cur.write(buf, from, i + 1 - from); out.write(line(cur.toByteArray(), cs, oc, sep, inRow(ed, r))); cur.reset(); }
                    else out.write(buf, from, i + 1 - from);
                    from = i + 1; r++; rowStart = pos + i + 1; mine = utf8 || !inRow(ed, r).isEmpty();
                }
                if (mine) cur.write(buf, from, k - from); else out.write(buf, from, k - from);
                pos += k; before = buf[k - 1];
                if (progress != null) progress.accept(pos);
            }
            if (pos > rowStart) { // the last row, without a line break
                if (mine) out.write(line(cur.toByteArray(), cs, oc, sep, inRow(ed, r)));
                r++; ended = false;
            }
            if (nl == null) nl = "\r\n";
            Long k = ed.ceilingKey(key(r, 0));
            if (k != null) { // rows past the end
                if (!ended) out.write((before == '\r' ? "\n" : nl).getBytes(oc)); // a last line ending in a lone CR: its line break completed
                for (; k != null; k = ed.ceilingKey(key(r, 0))) {
                    int n = row(k);
                    for (; r < n; r++) out.write(nl.getBytes(oc));
                    boolean any = false; for (String v : inRow(ed, n).values()) any |= !v.isEmpty();
                    out.write(((any ? join(new ArrayList<>(), inRow(ed, n), sep) : "") + nl).getBytes(oc)); // only cleared cells: an empty line
                    r = n + 1;
                }
            }
        }
    }
    /** One row's bytes (with its line break) with its changes, in the output's encoding; its line break kept. */
    static byte[] line(byte[] b, Charset cs, Charset oc, char sep, NavigableMap<Long, String> ed) {
        int n = b.length;
        String brk = n > 0 && b[n - 1] == '\n' ? n > 1 && b[n - 2] == '\r' ? "\r\n" : "\n" : "";
        String text = new String(b, 0, n - brk.length(), cs);
        if (ed.isEmpty()) return (text + brk).getBytes(oc); // only its encoding changes
        String[][] rows = Sheets.csvRows(text, sep, 1);
        ArrayList<String> f = new ArrayList<>(rows.length == 0 ? List.of() : List.of(rows[0]));
        return (join(f, ed, sep) + brk).getBytes(oc);
    }
    /** Fields with the changes in ed, as a CSV line: quoted where they hold the separator, a quote or a line break. */
    static String join(List<String> f, NavigableMap<Long, String> ed, char sep) {
        for (Map.Entry<Long, String> e : ed.entrySet()) {
            int c = col(e.getKey());
            while (f.size() <= c) f.add("");
            f.set(c, e.getValue());
        }
        StringBuilder o = new StringBuilder();
        for (int i = 0; i < f.size(); i++) {
            String v = f.get(i);
            if (i > 0) o.append(sep);
            if (v.indexOf(sep) >= 0 || v.indexOf('"') >= 0 || v.indexOf('\n') >= 0 || v.indexOf('\r') >= 0) o.append('"').append(v.replace("\"", "\"\"")).append('"');
            else o.append(v);
        }
        return o.toString();
    }
}
