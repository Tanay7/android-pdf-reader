package io.github.tanay7.reader;

import java.io.BufferedWriter;
import java.io.Closeable;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Reader;
import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.NavigableMap;
import java.util.TreeMap;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.function.BooleanSupplier;
import java.util.function.IntConsumer;
import java.util.function.LongConsumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Spreadsheets for the grid. Each sheet's cells are written where they are (row and column) into a cell file: UTF-8,
 * a line per row, cells separated by tabs, with tab, line breaks and backslash escaped. A Table then reads a cell
 * file, or a CSV/TSV file as it is, a block of rows at a time and whatever its size, while a background pass counts
 * its rows. Pure Java (unit-tested).
 */
final class Sheets {
    private Sheets() { }
    static final int MAX_COLS = 16384, MAX_ROWS = 1 << 24; // Excel's own limits are 16,384 columns and 1,048,576 rows

    /**
     * A sheet: its name, and the file of its cells (a cell file; or a CSV/TSV file read as it is, cells split at sep);
     * part: where it is in its workbook (an .xlsx sheet's part name; an OpenDocument table's place, from 0), to save it.
     */
    static final class Sheet {
        final String name, part; final File file; final boolean csv; final char sep;
        Sheet(String name, File file, boolean csv, char sep) { this(name, file, csv, sep, null); }
        Sheet(String name, File file, boolean csv, char sep, String part) { this.name = name; this.file = file; this.csv = csv; this.sep = sep; this.part = part; }
    }
    /**
     * What a sheet's cell file doesn't hold, in files beside it: its formulas ("sheetN.f": row, column, formula, by row),
     * the values the file holds for cells that show them another way ("sheetN.v": the number 1234.5 shown as
     * "1,234.50 €", a date shown the way its country writes it; raw() makes of them what to type to get the value
     * again), and the cells that can't be changed here ("sheetN.locks": first row and column, last row and column, why).
     * A row is written "7", or "7+3" for what rows 7, 8 and 9 each hold (a row the file holds once and repeats).
     */
    static final class Extras implements Closeable {
        final java.io.Writer f, v; final File locks; final StringBuilder lk = new StringBuilder();
        Extras(File cells) throws IOException {
            f = new BufferedWriter(new OutputStreamWriter(new FileOutputStream(side(cells, ".f")), StandardCharsets.UTF_8), 1 << 16);
            v = new BufferedWriter(new OutputStreamWriter(new FileOutputStream(side(cells, ".v")), StandardCharsets.UTF_8), 1 << 16);
            locks = side(cells, ".locks");
        }
        /** text: the formula; "" for one shared from another cell; UNSHOWN for one that can't be shown the way it is typed. */
        void formula(int r, int c, String text) throws IOException { formula(r, 1, c, text); }
        void formula(int r, int n, int c, String text) throws IOException { f.write(rows(r, n) + "\t" + c + "\t" + esc(text) + "\n"); }
        /** kind and value: as raw() reads them (n, %: an Excel number and one shown as a percentage; f, c, p, d, t, b: an OpenDocument value of that type). */
        void raw(int r, int n, int c, char kind, String value) throws IOException { v.write(rows(r, n) + "\t" + c + "\t" + kind + esc(value) + "\n"); }
        static String rows(int r, int n) { return n > 1 ? r + "+" + n : String.valueOf(r); }
        void lock(int r1, int c1, int r2, int c2, String why) { lk.append(r1).append('\t').append(c1).append('\t').append(r2).append('\t').append(c2).append('\t').append(why).append('\n'); }
        void lock(String ref, String why) { int[] q = range(ref); if (q != null) lock(q[0], q[1], q[2], q[3], why); }
        @Override public void close() throws IOException { try { f.close(); } finally { v.close(); } java.nio.file.Files.write(locks.toPath(), lk.toString().getBytes(StandardCharsets.UTF_8)); }
    }
    /** A formula kept as this can't be shown as it would be typed (see excel): the cell's value can be replaced, the formula not changed. */
    static final String UNSHOWN = "?";
    static File side(File cells, String ext) { return new File(cells.getPath().replaceAll("\\.cells$", "") + ext); }
    /** "A1:C3" or "B2" as {first row, first column, last row, last column} (from 0); null if it isn't a range of cells. */
    static int[] range(String ref) {
        if (ref == null) return null;
        String[] p = ref.split(":", -1);
        int[] a = address(p[0]), b = p.length == 2 ? address(p[1]) : a;
        if (p.length > 2 || a == null || b == null || a[0] < 0 || a[1] < 0 || b[0] < 0 || b[1] < 0) return null;
        return new int[]{Math.min(a[0], b[0]), Math.min(a[1], b[1]), Math.max(a[0], b[0]), Math.max(a[1], b[1])};
    }
    /** Locks file lines as {r1, c1, r2, c2} and their reasons. */
    static List<int[]> locks(File cells, List<String> why) {
        ArrayList<int[]> out = new ArrayList<>();
        try {
            for (String line : java.nio.file.Files.readAllLines(side(cells, ".locks").toPath(), StandardCharsets.UTF_8)) {
                String[] p = line.split("\t", 5);
                if (p.length == 5) { out.add(new int[]{Integer.parseInt(p[0]), Integer.parseInt(p[1]), Integer.parseInt(p[2]), Integer.parseInt(p[3])}); why.add(p[4]); }
            }
        } catch (IOException | NumberFormatException e) { /* none */ }
        return out;
    }
    /** A cell's formula as kept by Extras ("" for a formula shared from another cell, UNSHOWN for one that can't be shown); null if it has none. */
    static String formula(File cells, int r, int c) { return kept(side(cells, ".f"), r, c); }
    /**
     * What to type to get the cell's value again, where the cell shows it another way ("1234.5" for "1,234.50 €");
     * null where nothing was kept for it (it shows what is typed), and for a value that can't be typed.
     */
    static String raw(File cells, int r, int c) {
        String k = kept(side(cells, ".v"), r, c);
        if (k == null || k.isEmpty()) return null;
        char kind = k.charAt(0);
        return kind == 'n' || kind == '%' ? Docs.rawNumber(k.substring(1), kind == '%') : odsRaw(kind, k.substring(1));
    }
    /** The text kept for row r, column c in a file of Extras (its lines are in the order of their rows); null if none. */
    static String kept(File f, int r, int c) {
        try (java.io.BufferedReader in = new java.io.BufferedReader(new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8), 1 << 16)) {
            for (String line; (line = in.readLine()) != null; ) {
                int a = line.indexOf('\t'), b = line.indexOf('\t', a + 1);
                if (a < 0 || b < 0) continue;
                int p = line.lastIndexOf('+', a), lr = Integer.parseInt(line.substring(0, p < 0 ? a : p)), n = p < 0 ? 1 : Integer.parseInt(line.substring(p + 1, a));
                if (lr > r) break;
                if (r - lr < n && Integer.parseInt(line.substring(a + 1, b)) == c) return unesc(line.substring(b + 1));
            }
        } catch (IOException | NumberFormatException e) { /* none */ }
        return null;
    }
    static final int ALL = Integer.MAX_VALUE; // a lock's last row or column: to the end

    // ---------- cell files ----------
    static String esc(String v) {
        if (v.indexOf('\\') < 0 && v.indexOf('\t') < 0 && v.indexOf('\n') < 0 && v.indexOf('\r') < 0) return v;
        StringBuilder b = new StringBuilder(v.length() + 8);
        for (int i = 0; i < v.length(); i++) {
            char c = v.charAt(i);
            if (c == '\\') b.append("\\\\"); else if (c == '\t') b.append("\\t"); else if (c == '\n') b.append("\\n"); else if (c == '\r') b.append("\\r"); else b.append(c);
        }
        return b.toString();
    }
    static String unesc(String v) {
        if (v.indexOf('\\') < 0) return v;
        StringBuilder b = new StringBuilder(v.length());
        for (int i = 0; i < v.length(); i++) {
            char c = v.charAt(i);
            if (c != '\\' || i + 1 == v.length()) { b.append(c); continue; }
            char d = v.charAt(++i);
            b.append(d == 't' ? '\t' : d == 'n' ? '\n' : d == 'r' ? '\r' : d);
        }
        return b.toString();
    }
    /** Writes rows into a cell file, in order: a row skipped becomes an empty line, so line n is row n. */
    static final class CellWriter implements Closeable {
        final java.io.Writer w; int next; // the row the next line is
        int[] cols = new int[16]; String[] vals = new String[16]; int n; // the row being collected
        CellWriter(File f) throws IOException { w = new BufferedWriter(new OutputStreamWriter(new FileOutputStream(f), StandardCharsets.UTF_8), 1 << 16); }
        void add(int col, String v) {
            if (v.isEmpty() || col < 0 || col >= MAX_COLS) return;
            if (n > 0 && col <= cols[n - 1]) col = cols[n - 1] + 1; // out of order: after the last one
            if (col >= MAX_COLS) return;
            if (n == cols.length) { cols = Arrays.copyOf(cols, n * 2); vals = Arrays.copyOf(vals, n * 2); }
            cols[n] = col; vals[n++] = v;
        }
        /** Writes the collected cells as row r (0-based), and starts the next row. */
        void row(int r) throws IOException {
            if (n == 0) return;
            if (written > 1L << 30) throw new IOException("the file is too large to open here"); // (a small file can stand for terabytes: one long text in every cell)
            if (r < next) r = next;
            line.setLength(0);
            for (; next < r; next++) line.append('\n');
            for (int i = 0, c = 0; i < n; i++) { for (; c < cols[i]; c++) line.append('\t'); line.append(esc(vals[i])); }
            line.append('\n'); next = r + 1; n = 0;
            written += line.length();
            w.append(line); // one write a row: each write of the stream takes a lock
        }
        private final StringBuilder line = new StringBuilder(256); private long written;
        @Override public void close() throws IOException { w.close(); }
    }

    // ---------- workbooks ----------
    /** An .xlsx workbook: each visible sheet into a cell file in dir, its XML read in pieces of whole rows. */
    static List<Sheet> xlsx(ZipFile z, File dir, LongConsumer progress) throws IOException { return xlsx(z, dir, progress, 1 << 20); }
    static List<Sheet> xlsx(ZipFile z, File dir, LongConsumer progress, int chunk) throws IOException {
        String wb = Docs.utf8(Docs.entry(z, "xl/workbook.xml"));
        if (wb.isEmpty()) throw new IOException("not a valid Excel file");
        Map<String, String> rel = Docs.rels(Docs.utf8(Docs.entry(z, "xl/_rels/workbook.xml.rels")), "xl/");
        ArrayList<String> ss = new ArrayList<>();
        Matcher si = Docs.SI.matcher(Docs.utf8(Docs.entry(z, "xl/sharedStrings.xml")));
        while (si.find()) ss.add(si.group(1) == null ? "" : Docs.runs(si.group(1)));
        Docs.Styles st = Docs.styles(Docs.utf8(Docs.entry(z, "xl/styles.xml")));
        boolean d1904 = Pattern.compile("date1904\\s*=\\s*[\"'](1|true)[\"']").matcher(wb).find();
        ArrayList<Sheet> out = new ArrayList<>(); long seen = 0;
        Matcher sh = Pattern.compile("<(?:\\w+:)?sheet\\b([^>]*)>").matcher(wb);
        while (sh.find()) {
            String a = sh.group(1), state = Docs.attr(a, "state"), path = rel.get(Docs.rel(a, "id"));
            ZipEntry e = path == null ? null : Docs.find(z, path);
            if (e == null || state != null && !state.equals("visible")) continue;
            File f = new File(dir, "sheet" + out.size() + ".cells");
            try (CellWriter w = new CellWriter(f); Extras x = new Extras(f); Reader r = new InputStreamReader(z.getInputStream(e), StandardCharsets.UTF_8)) {
                char[] buf = new char[chunk]; StringBuilder pend = new StringBuilder(); int[] prev = {-1};
                for (int k; (k = r.read(buf)) > 0; ) {
                    pend.append(buf, 0, k); seen += k;
                    int cut = Docs.rowsEnd(pend);
                    if (cut > 0) { xlsxRows(pend.substring(0, cut), w, prev, ss, st, d1904, x); pend.delete(0, cut); }
                    else if (pend.length() > Docs.CAP) throw new IOException("the file is too large to open here"); // a single row this long
                    if (progress != null) progress.accept(seen);
                }
                xlsxRows(pend.toString(), w, prev, ss, st, d1904, x);
                xlsxTail(z, path, pend.toString(), x);
            }
            String name = Docs.attr(a, "name");
            out.add(new Sheet(name == null ? "Sheet " + (out.size() + 1) : name, f, false, '\t', e.getName()));
        }
        if (out.isEmpty()) throw new IOException("there are no sheets in this file");
        return out;
    }
    /**
     * The cells of whole rows of sheet XML, where they are; prev[0]: the last row seen (rows may leave out their number).
     * x (if any) gets the formulas, and the cells a change would break: the first cell of a formula filled into others
     * (they share its text), array formulas and data tables; rows or cells out of order lock the whole sheet.
     */
    static void xlsxRows(String s, CellWriter w, int[] prev, List<String> ss, Docs.Styles st, boolean d1904, Extras x) throws IOException {
        int n = s.length();
        for (int[] r = Docs.element(s, 0, n, "row"); r != null; r = Docs.element(s, r[5], n, "row")) {
            int row = Docs.toInt(Docs.attr(s.substring(r[1], r[2]), "r"), prev[0] + 2) - 1;
            if (row <= prev[0] || row >= MAX_ROWS) { row = Math.min(prev[0] + 1, MAX_ROWS - 1); if (x != null) x.lock(0, 0, ALL, ALL, "order"); }
            prev[0] = row;
            if (r[3] < 0) continue;
            int last = -1;
            for (int[] c = Docs.element(s, r[3], r[4], "c"); c != null; c = Docs.element(s, c[5], r[4], "c")) {
                String a = s.substring(c[1], c[2]), body = c[3] < 0 ? null : s.substring(c[3], c[4]), ref = Docs.attr(a, "r");
                int col = ref != null ? Docs.column(ref) - 1 : last + 1;
                if (col < 0) col = last + 1;
                if (col <= last || col >= MAX_COLS) { if (x != null) x.lock(0, 0, ALL, ALL, "order"); col = Math.max(col, last + 1); }
                last = col;
                String shown = Docs.value(a, body, ss, st, d1904);
                w.add(col, shown);
                if (x == null || body == null) continue;
                String t0 = Docs.attr(a, "t");
                if (t0 == null || t0.equals("n")) { // a number its format shows another way (not a date: those show as they are typed)
                    int si = Docs.toInt(Docs.attr(a, "s"), 0);
                    String code = st.code(si);
                    if (st.kind(si) == 0 && !NumFmt.general(code)) {
                        String v = Docs.inner(body, "v");
                        if (v != null && !(v.equals(shown) && Docs.plain(v))) x.raw(row, 1, col, NumFmt.percent(code) ? '%' : 'n', v); // (what to type is made of it when it is asked for)
                    }
                }
                if (body.indexOf('f') >= 0) {
                    int[] f = Docs.element(body, 0, body.length(), "f");
                    if (f == null) continue;
                    String fa = body.substring(f[1], f[2]), t = Docs.attr(fa, "t"), fref = Docs.attr(fa, "ref"), text = f[3] < 0 ? "" : Docs.xdec(Docs.unescape(body.substring(f[3], f[4])));
                    x.formula(row, col, text.isEmpty() ? "" : "=" + SheetSave.functions(text, true));
                    if ("shared".equals(t) && fref != null) x.lock(row, col, row, col, "shared");
                    else if (("array".equals(t) || "dataTable".equals(t)) && fref != null) { int[] q = range(fref); if (q != null && (q[0] != q[2] || q[1] != q[3])) x.lock(q[0], q[1], q[2], q[3], "array"); }
                }
            }
            w.row(row);
        }
    }
    /**
     * What follows a sheet's rows: protection (the whole sheet is locked), merged cells (all but the first), and from
     * the parts it points to, its tables' header and totals rows (their names belong to the table) and pivot tables.
     */
    static void xlsxTail(ZipFile z, String path, String tail, Extras x) throws IOException {
        int at = tail.lastIndexOf("sheetData>");
        String t = at < 0 ? tail : tail.substring(at);
        Matcher p = Pattern.compile("<(?:\\w+:)?sheetProtection\\b([^>]*)>").matcher(t);
        if (p.find() && String.valueOf(Docs.attr(p.group(1), "sheet")).matches("1|true")) x.lock(0, 0, ALL, ALL, "protected");
        Matcher m = Pattern.compile("<(?:\\w+:)?mergeCell\\b([^>]*)>").matcher(t);
        while (m.find()) {
            int[] q = range(Docs.attr(m.group(1), "ref"));
            if (q == null) continue;
            if (q[3] > q[1]) x.lock(q[0], q[1] + 1, q[0], q[3], "merged");
            if (q[2] > q[0]) x.lock(q[0] + 1, q[1], q[2], q[3], "merged");
        }
        int slash = path.lastIndexOf('/');
        String dir = path.substring(0, slash + 1);
        Map<String, String> rels = Docs.rels(Docs.utf8(Docs.entry(z, dir + "_rels/" + path.substring(slash + 1) + ".rels")), dir);
        for (String part : rels.values()) {
            if (part.contains("/tables/")) {
                Matcher a = Pattern.compile("<(?:\\w+:)?table\\b([^>]*)>").matcher(Docs.utf8(Docs.entry(z, part)));
                if (!a.find()) continue;
                int[] q = range(Docs.attr(a.group(1), "ref"));
                if (q == null) continue;
                int head = Docs.toInt(Docs.attr(a.group(1), "headerRowCount"), 1), tot = Docs.toInt(Docs.attr(a.group(1), "totalsRowCount"), 0);
                if (head > 0) x.lock(q[0], q[1], Math.min(q[2], q[0] + head - 1), q[3], "table");
                if (tot > 0) x.lock(Math.max(q[0], q[2] - tot + 1), q[1], q[2], q[3], "table");
            } else if (part.contains("/pivotTables/")) {
                Matcher a = Pattern.compile("<(?:\\w+:)?location\\b([^>]*)>").matcher(Docs.utf8(Docs.entry(z, part)));
                if (a.find()) x.lock(Docs.attr(a.group(1), "ref"), "pivot");
            }
        }
    }
    /** An old Excel workbook (.xls): each visible worksheet into a cell file in dir. */
    static List<Sheet> xls(Map<String, byte[]> streams, File dir) throws IOException {
        if (!streams.containsKey("Workbook") && !streams.containsKey("Book") && streams.containsKey("EncryptedPackage")) throw new IOException("this file is password-protected"); // an encrypted .xlsx
        Docs.Xls x = Docs.xlsBook(streams);
        ArrayList<Sheet> out = new ArrayList<>();
        for (Object[] sh : x.sheets) {
            if ((Integer) sh[1] != 0 || (Integer) sh[2] != 0) continue; // hidden, or a chart or macro sheet
            TreeMap<Integer, TreeMap<Integer, String>> rows = Docs.xlsSheet(x.w, (Integer) sh[0], x.biff8, x.cs, x.sst, x.styles, x.d1904);
            File f = new File(dir, "sheet" + out.size() + ".cells");
            try (CellWriter w = new CellWriter(f)) {
                for (Map.Entry<Integer, TreeMap<Integer, String>> e : rows.entrySet()) {
                    for (Map.Entry<Integer, String> c : e.getValue().entrySet()) w.add(c.getKey(), c.getValue());
                    w.row(e.getKey());
                }
            }
            out.add(new Sheet(String.valueOf(sh[3]), f, false, '\t'));
        }
        if (out.isEmpty()) throw new IOException(x.sheets.isEmpty() ? "there are no sheets in this file" : "there are only charts, macros or hidden sheets in this file");
        return out;
    }
    /** An OpenDocument spreadsheet (.ods): its content.xml, read in pieces, each sheet into a cell file in dir. */
    static List<Sheet> ods(ZipFile z, File dir, LongConsumer progress) throws IOException {
        ZipEntry e = z.getEntry("content.xml");
        if (e == null) throw new IOException("not a valid OpenDocument file");
        if (Docs.utf8(Docs.entry(z, "META-INF/manifest.xml")).contains("encryption-data")) // its parts may be encrypted: then they don't start with '<'
            try (java.io.InputStream in = z.getInputStream(e)) {
                if (!Docs.utf8(in.readNBytes(64)).replace("\uFEFF", "").trim().startsWith("<")) throw new IOException("this file is password-protected");
            } catch (java.util.zip.ZipException x) { throw new IOException("this file is password-protected"); }
        try (Reader r = new InputStreamReader(z.getInputStream(e), StandardCharsets.UTF_8)) { return ods(r, dir, progress); }
    }
    /** An OpenDocument spreadsheet's content.xml (or a flat .fods file): each sheet into a cell file in dir, read in pieces. */
    static List<Sheet> ods(Reader in, File dir, LongConsumer progress) throws IOException { return ods(in, dir, progress, 1 << 20); }
    static List<Sheet> ods(Reader in, File dir, LongConsumer progress, int chunk) throws IOException {
        Ods s = new Ods(dir);
        char[] buf = new char[chunk]; StringBuilder pend = new StringBuilder(); long seen = 0;
        try {
            for (int k; (k = in.read(buf)) > 0; ) {
                pend.append(buf, 0, k); seen += k;
                int cut = pend.lastIndexOf(">") + 1; // whole tags only; the text after the last one waits for the rest
                if (cut > 0) { s.feed(pend, cut); pend.delete(0, cut); }
                else if (pend.length() > Docs.CAP) throw new IOException("the file is too large to open here");
                if (progress != null) progress.accept(seen);
            }
            s.feed(pend, pend.length());
        } finally { s.close(); }
        if (s.out.isEmpty()) throw new IOException("there are no sheets in this file");
        return s.out;
    }
    /** The OpenDocument reader's state between pieces of the XML. */
    static final class Ods {
        final File dir; final ArrayList<Sheet> out = new ArrayList<>();
        CellWriter w; Extras ex; String name, value, formula, vtype; boolean sheets, inCell, covered; int tables, note, row, col, rowRep = 1, colRep = 1, mCols, mRows; StringBuilder text = new StringBuilder();
        Ods(File dir) { this.dir = dir; }
        void feed(CharSequence x, int end) throws IOException {
            Docs.Tags m = new Docs.Tags(x, 0, end);
            while (m.find()) {
                if (m.group(5) != null) { if (inCell && note == 0) text.append(Docs.unescape(m.group(5))); continue; }
                boolean close = !m.group(1).isEmpty(), empty = !m.group(4).isEmpty(); String tag = m.group(2), a = m.group(3);
                switch (tag) {
                    case "office:spreadsheet": sheets = !close; break;
                    case "table:table":
                        if (!sheets) break;
                        if (!close) {
                            if (tables == 0) { start(Docs.attr(a, "table:name")); if ("true".equals(Docs.attr(a, "table:protected"))) ex.lock(0, 0, ALL, ALL, "protected"); }
                            if (!empty) tables++; else if (tables == 0) finish();
                        }
                        else if (--tables == 0) finish();
                        break;
                    case "table:table-row":
                        if (tables != 1) break;
                        if (!close) { rowRep = Math.max(1, Math.min(Docs.toInt(Docs.attr(a, "table:number-rows-repeated"), 1), MAX_ROWS)); col = 0; }
                        if (close || empty) endRow();
                        break;
                    case "table:table-cell": case "table:covered-table-cell":
                        if (tables != 1) break;
                        if (!close) {
                            colRep = Math.max(1, Math.min(Docs.toInt(Docs.attr(a, "table:number-columns-repeated"), 1), MAX_COLS));
                            text.setLength(0); inCell = !empty;
                            value = first(Docs.attr(a, "office:string-value"), Docs.attr(a, "office:date-value"), Docs.attr(a, "office:time-value"), Docs.attr(a, "office:boolean-value"), Docs.attr(a, "office:value"));
                            formula = Docs.attr(a, "table:formula"); covered = tag.equals("table:covered-table-cell"); vtype = Docs.attr(a, "office:value-type");
                            mCols = Docs.toInt(Docs.attr(a, "table:number-matrix-columns-spanned"), 1); mRows = Docs.toInt(Docs.attr(a, "table:number-matrix-rows-spanned"), 1);
                        }
                        if (close || empty) { endCell(); inCell = false; }
                        break;
                    case "text:p": case "text:h": if (inCell && note == 0 && !close && text.length() > 0) text.append('\n'); break; // paragraphs: lines
                    case "text:s": if (inCell && note == 0) text.append(" ".repeat(Math.max(1, Math.min(Docs.toInt(Docs.attr(a, "text:c"), 1), 1000)))); break;
                    case "text:tab": if (inCell && note == 0) text.append('\t'); break;
                    case "text:line-break": if (inCell && note == 0) text.append('\n'); break;
                    case "office:annotation": if (!empty) note = Math.max(0, note + (close ? -1 : 1)); break; // comments: not the cell's text
                    default:
                }
            }
        }
        static String first(String... v) { for (String s : v) if (s != null && !s.isEmpty()) return s; return null; }
        void start(String n) throws IOException {
            if (w != null) finish();
            name = n == null ? "Sheet " + (out.size() + 1) : n; row = 0;
            File f = new File(dir, "sheet" + out.size() + ".cells");
            w = new CellWriter(f); ex = new Extras(f);
        }
        void finish() throws IOException {
            if (w == null) return;
            w.close(); ex.close(); w = null; ex = null;
            out.add(new Sheet(name, new File(dir, "sheet" + out.size() + ".cells"), false, '\t', String.valueOf(out.size()))); // part: its place among the tables
        }
        void close() throws IOException { if (w != null) w.close(); if (ex != null) ex.close(); }
        void endCell() throws IOException {
            String fx = formula == null ? null : excel(formula); // as it would be typed, if it can be shown so
            String v = text.length() > 0 ? text.toString() : value != null ? value : formula != null ? (fx != null ? fx : formula) : ""; // a formula not yet calculated: itself
            if (!v.isEmpty()) for (int k = 0; k < Math.min(colRep, 1024) && col + k < MAX_COLS; k++) w.add(col + k, v); // a value repeated across cells
            int c2 = (int) Math.min((long) col + colRep - 1, MAX_COLS - 1), r2 = (int) Math.min((long) row + rowRep - 1, MAX_ROWS - 1);
            if (covered) ex.lock(row, col, r2, c2, "merged"); // hidden under a merged cell
            if ((long) mCols * mRows > 1) ex.lock(row, col, row + mRows - 1, col + mCols - 1, "array");
            int rows = r2 - row + 1; // (a repeated row: each of its rows holds this)
            if (formula != null) for (int k = 0; k < Math.min(colRep, 1024) && col + k < MAX_COLS; k++) ex.formula(row, rows, col + k, fx != null ? fx : UNSHOWN);
            char kind = text.length() > 0 && value != null && !value.contentEquals(text) ? odsKind(vtype) : 0; // a number, date... shown another way than it is typed
            if (kind == 'b' && v.equalsIgnoreCase(value)) kind = 0; // (TRUE for true: typed as it shows)
            if (kind != 0) for (int k = 0; k < Math.min(colRep, 1024) && col + k < MAX_COLS; k++) ex.raw(row, rows, col + k, kind, value);
            col = (int) Math.min((long) col + colRep, MAX_COLS);
        }
        void endRow() throws IOException {
            if (w == null) return;
            if (w.n == 0) { row = (int) Math.min((long) row + rowRep, MAX_ROWS); return; } // empty rows: lines only if more follow
            int[] cols = Arrays.copyOf(w.cols, w.n); String[] vals = Arrays.copyOf(w.vals, w.n);
            for (int k = 0; k < rowRep && row < MAX_ROWS; k++, row++) { // a row repeated
                if (k > 0) for (int i = 0; i < cols.length; i++) w.add(cols[i], vals[i]);
                w.row(row);
            }
        }
    }

    /** The letter kept for an OpenDocument value type whose values are typed another way than they are shown; 0 for text and the rest. */
    static char odsKind(String type) {
        if (type == null) return 0;
        switch (type) { case "float": return 'f'; case "currency": return 'c'; case "percentage": return 'p'; case "date": return 'd'; case "time": return 't'; case "boolean": return 'b'; default: return 0; }
    }
    /**
     * What to type to get an OpenDocument cell's value (v, of the type odsKind names) again: a number as it is, a
     * percentage with its sign, a date as 2024-03-15 (and its time), a time as 18:30, TRUE or FALSE; null for what
     * can't be typed so.
     */
    static String odsRaw(char kind, String v) {
        try {
            switch (kind) {
                case 'f': case 'c': { String n = SheetSave.plain(new BigDecimal(v.trim())); return SheetSave.kind(n) == 'n' ? n : null; }
                case 'p': { String p = Docs.decimal(new BigDecimal(v.trim()).movePointRight(2)) + "%"; return SheetSave.kind(p) == 'p' ? p : null; }
                case 'd': { String d = v.trim().replace('T', ' ').replaceAll(":00$", ""); return SheetSave.kind(d) == 'd' ? d : null; }
                case 't': {
                    Matcher m = Pattern.compile("PT(\\d+)H(\\d+)M(\\d+)S").matcher(v.trim());
                    if (!m.matches()) return null;
                    String t = String.format(Locale.ROOT, "%02d:%02d", Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2))) + (Integer.parseInt(m.group(3)) == 0 ? "" : String.format(Locale.ROOT, ":%02d", Integer.parseInt(m.group(3))));
                    return SheetSave.kind(t) == 't' ? t : null;
                }
                case 'b': return v.trim().equals("true") ? "TRUE" : v.trim().equals("false") ? "FALSE" : null;
                default: return null;
            }
        } catch (NumberFormatException e) { return null; }
    }
    /**
     * An OpenDocument formula as Excel writes it: "of:=SUM([.A1:.B2];[$Sheet2.C3])" becomes "=SUM(A1:B2,Sheet2!C3)".
     * Functions OpenDocument names its own way get Excel's names for them (FDIST there is F.DIST in Excel, whose FDIST
     * is another function), as LibreOffice gives them when it saves an .xlsx file. Null for one this can't turn
     * exactly: with braces, the ! and ~ operators, another file's cells, or functions Excel doesn't have (a formula
     * changed here is written the way Excel writes it, so what is shown must mean the same there).
     */
    static String excel(String f) {
        int c = f.indexOf(':');
        if (c > 0 && c < 8 && f.length() > c + 1 && f.charAt(c + 1) == '=') { boolean xl = f.startsWith("msoxl:"); f = f.substring(c + 1); if (xl) return SheetSave.functions(f, true); } // of:, ooow:, msoxl:
        else if (!f.startsWith("=")) return null;
        StringBuilder o = new StringBuilder(f.length());
        for (int i = 0; i < f.length(); i++) {
            char ch = f.charAt(i);
            if (ch == '{' || ch == '}' || ch == '!' || ch == '~' || ch == '#' || ch == '\'') return null; // (a quote here is outside text and outside a reference)
            if (ch == '"') { // text, as it is ("" is a quote)
                int e = i + 1;
                while (e < f.length()) { if (f.charAt(e) == '"') { if (e + 1 < f.length() && f.charAt(e + 1) == '"') { e += 2; continue; } break; } e++; }
                o.append(f, i, Math.min(e + 1, f.length())); i = e;
            } else if (ch == '[') { // a reference: [.A1], [.A1:.B2], [$Sheet2.A1], ['My sheet'.A1]
                int e = i + 1; boolean q = false;
                while (e < f.length() && (q || f.charAt(e) != ']')) { if (f.charAt(e) == '\'') q = !q; e++; }
                if (e >= f.length()) return null;
                if (f.indexOf('#', i) >= 0 && f.indexOf('#', i) < e) return null; // a cell of another file
                StringBuilder r = new StringBuilder(); String sheet = null; int from = i + 1; boolean firstPart = true;
                for (int j = i + 1; j <= e; j++) {
                    if (j < e && f.charAt(j) == '\'') { q = !q; continue; }
                    if (j < e && (q || f.charAt(j) != ':')) continue;
                    String part = f.substring(from, j); from = j + 1;
                    if (part.startsWith("$")) part = part.substring(1);
                    int dot = -1; boolean qq = false;
                    for (int k = 0; k < part.length(); k++) { if (part.charAt(k) == '\'') qq = !qq; else if (part.charAt(k) == '.' && !qq) dot = k; }
                    String sh = dot < 0 ? null : part.substring(0, dot), cell = part.substring(dot + 1);
                    if (sh != null && sh.startsWith("$")) sh = sh.substring(1);
                    if (!firstPart) r.append(':');
                    if (sh != null && !sh.isEmpty() && (firstPart || !sh.equals(sheet))) r.append(sh).append('!');
                    if (firstPart) sheet = sh;
                    r.append(cell); firstPart = false;
                }
                o.append(r); i = e;
            } else if (Character.isLetter(ch)) { // a function (before a bracket), or a name
                int e = i + 1; while (e < f.length() && (Character.isLetterOrDigit(f.charAt(e)) || f.charAt(e) == '_' || f.charAt(e) == '.')) e++;
                String n = f.substring(i, e);
                if (e < f.length() && f.charAt(e) == '(' && (n = function(n)) == null) return null;
                o.append(n); i = e - 1;
            } else o.append(ch == ';' ? ',' : ch);
        }
        return o.toString();
    }
    /** Excel's name for an OpenDocument function; null for one Excel doesn't have, or that is another function there. */
    static String function(String n) {
        String x = n.startsWith("COM.MICROSOFT.") ? n.substring(14) : n.startsWith("LEGACY.") ? n.substring(7) : null;
        if (x != null) return (n.charAt(0) == 'C' ? SheetSave.NEWER.contains(x) || x.matches("CEILING|FLOOR|ISO\\.CEILING|(NETWORKDAYS|WORKDAY)\\.INTL")
                : x.matches("CHIDIST|CHIINV|CHITEST|FDIST|FINV|NORMSDIST|NORMSINV|TDIST")) ? x : null;
        if (n.startsWith("ORG.") || n.startsWith("IM") && SheetSave.NEWER.contains(n)) return null; // (IMTAN and the like: LibreOffice reads those only by their OpenDocument names)
        switch (n) {
            case "CEILING": return "CEILING.MATH"; case "FLOOR": return "FLOOR.MATH"; case "FDIST": return "F.DIST"; case "FINV": return "F.INV";
            case "FORMULA": return "FORMULATEXT"; case "SKEWP": return "SKEW.P"; case "B": case "MULTIPLE.OPERATIONS": return null;
            default: return n;
        }
    }

    // ---------- CSV and TSV ----------
    /** The separator of a CSV file from its first lines: the one that splits most lines the same way (",", ";", tab or "|"). */
    static char separator(byte[] h, int n) {
        char best = ','; int bestScore = -1;
        for (char sep : new char[]{',', ';', '\t', '|'}) {
            Map<Integer, Integer> counts = new LinkedHashMap<>(); int c = 0, lines = 0; boolean q = false;
            for (int i = 0; i < n && lines < 50; i++) {
                int b = h[i] & 255;
                if (b == '"') q = !q;
                else if (!q && b == sep) c++;
                else if (!q && b == '\n') { if (c > 0) counts.merge(c, 1, Integer::sum); c = 0; lines++; }
            }
            int score = 0; for (int v : counts.values()) score = Math.max(score, v); // lines split into the same number of cells
            if (score > bestScore) { bestScore = score; best = sep; }
        }
        return best;
    }

    /**
     * Where rows and cells end, byte by byte, the way csvRows reads them: a quote counts only at the start of a field,
     * "" inside quotes is a quote, line breaks inside quotes don't end the row, and a quote left open past 1 MB of a
     * row (a damaged file) ends at the next line break. Cell files have no quotes.
     */
    static final class Scan {
        final boolean csv; final int sep; boolean q, pend, start = true; long rowStart;
        Scan(boolean csv, char sep, long at) { this.csv = csv; this.sep = sep; rowStart = at; }
        /** 1: a separator; 2: a row ends after this byte; 0: anything else. */
        int step(int c, long at) {
            if (pend) { pend = false; if (c == '"') return 0; q = false; } // "" in quotes is a quote; else the field's quotes closed
            if (q) {
                if (c == '"') { pend = true; return 0; }
                if (c != '\n' || at - rowStart <= 1 << 20) return 0;
                q = false;
            }
            if (csv && c == '"' && start) { q = true; start = false; return 0; }
            if (c == sep) { start = true; return 1; }
            if (c == '\n') { start = true; rowStart = at + 1; return 2; }
            if (c != '\r') start = false;
            return 0;
        }
    }

    // ---------- rows read in place ----------
    /**
     * A cell file, or a CSV/TSV file as it is, read where it is: index() finds where every 64th row starts (quoted line
     * breaks don't end a CSV row), and row(r) reads that block of rows. Any number of rows and any file size.
     */
    static final class Table implements Closeable {
        static final int BLOCK = 64;
        final FileChannel ch; final Closeable owner; final long size, base; final Charset cs; final boolean csv; final char sep;
        private volatile long[] marks = new long[256]; // marks[b]: where row b * BLOCK starts
        private volatile int rows, cols;
        volatile boolean done; private volatile boolean closed;
        private final ReentrantReadWriteLock lock = new ReentrantReadWriteLock();
        private final LinkedHashMap<Integer, String[][]> cache = new LinkedHashMap<>(16, .75f, true); // the blocks read last
        private long held; // characters in the cache: at most 24 blocks and about 8 million characters (long rows)

        Table(FileChannel ch, Closeable owner, Charset cs, long base, boolean csv, char sep) throws IOException {
            this.ch = ch; this.owner = owner; this.cs = cs; this.csv = csv; this.sep = sep; size = ch.size(); this.base = Math.min(base, size);
            marks[0] = this.base;
        }
        /** A sheet's file: a cell file is UTF-8; a CSV file's encoding comes from its first bytes (UTF-8 or windows-1252). */
        static Table open(Sheet s) throws IOException {
            FileInputStream in = new FileInputStream(s.file);
            try {
                FileChannel ch = in.getChannel();
                ByteBuffer h = ByteBuffer.allocate((int) Math.min(ch.size(), 1 << 16));
                while (h.hasRemaining() && ch.read(h, h.position()) > 0) { }
                byte[] b = Arrays.copyOf(h.array(), h.position());
                long base = b.length >= 3 && (b[0] & 255) == 0xEF && (b[1] & 255) == 0xBB && (b[2] & 255) == 0xBF ? 3 : 0;
                Charset cs = StandardCharsets.UTF_8;
                if (s.csv && base == 0) { String[] c = {null}; boolean[] bom = {false}; Core.decode(b, b.length < ch.size(), c, bom); try { cs = Charset.forName(c[0]); } catch (RuntimeException e) { cs = StandardCharsets.UTF_8; } }
                if (cs.name().startsWith("UTF-16")) throw new IOException("UTF-16 text: make a UTF-8 copy first");
                return new Table(ch, in, cs, base, s.csv, s.sep);
            } catch (IOException | RuntimeException e) { in.close(); throw e; }
        }
        int rows() { return rows; }
        int cols() { return cols; }
        private int read(ByteBuffer w, long pos) throws IOException {
            lock.readLock().lock();
            try {
                if (closed) return -1;
                int got = 0;
                while (w.hasRemaining()) { int r = ch.read(w, pos + got); if (r <= 0) break; got += r; }
                return got;
            } finally { lock.readLock().unlock(); }
        }
        /** Counts the rows (on a background thread); tick runs after the first block of the file and then every 200 ms. */
        void index(Runnable tick) {
            ByteBuffer buf = ByteBuffer.allocate(1 << 20); byte[] b = buf.array();
            long pos = base, rowStart = base, last = 0; int n = 0, seps = 0, maxc = 0; Scan sc = new Scan(csv, sep, base);
            try {
                while (pos < size && !closed) {
                    buf.clear(); buf.limit((int) Math.min(buf.capacity(), size - pos));
                    int got = read(buf, pos);
                    if (got <= 0) break;
                    for (int i = 0; i < got; i++) {
                        int t = sc.step(b[i] & 255, pos + i);
                        if (t == 1) seps++;
                        else if (t == 2) {
                            n++; maxc = Math.max(maxc, seps + 1); seps = 0; rowStart = pos + i + 1;
                            if (n % BLOCK == 0) mark(n / BLOCK, rowStart);
                            if ((n & 4095) == 0) { cols = Math.min(maxc, MAX_COLS); rows = n; }
                        }
                    }
                    pos += got;
                    cols = Math.min(maxc, MAX_COLS); rows = n;
                    long now = System.nanoTime();
                    if (tick != null && (last == 0 || now - last > 200_000_000L)) { last = now; tick.run(); }
                }
                if (closed) return;
                if (pos > rowStart) { n++; maxc = Math.max(maxc, seps + 1); } // the last row, without a line break
                cols = Math.min(maxc, MAX_COLS); rows = n;
            } catch (IOException | RuntimeException e) { /* what was found so far stays */ }
            finally { done = true; if (tick != null && !closed) tick.run(); }
        }
        private void mark(int k, long at) {
            long[] m = marks;
            if (k >= m.length) { m = Arrays.copyOf(m, m.length * 2); marks = m; }
            m[k] = at;
        }
        /** Row r's cells (an empty array for an empty row, or one not found yet). */
        String[] row(int r) {
            if (r < 0 || r >= rows) return new String[0];
            int k = r / BLOCK;
            String[][] b;
            synchronized (cache) { b = cache.get(k); }
            if (b == null) {
                b = block(k);
                synchronized (cache) {
                    String[][] old = cache.put(k, b);
                    held += chars(b) - (old == null ? 0 : chars(old));
                    for (Iterator<Map.Entry<Integer, String[][]>> it = cache.entrySet().iterator(); it.hasNext() && cache.size() > 1 && (cache.size() > 24 || held > 8 << 20); ) {
                        Map.Entry<Integer, String[][]> e = it.next(); // the eldest first; block k is the newest
                        held -= chars(e.getValue()); it.remove();
                    }
                }
            }
            int i = r % BLOCK;
            return i < b.length ? b[i] : new String[0];
        }
        private static long chars(String[][] b) { long n = 0; for (String[] r : b) { n += 4; for (String c : r) n += c.length() + 4; } return n; }
        String cell(int r, int c) { String[] x = row(r); return c >= 0 && c < x.length ? x[c] : ""; }
        /** Block k (rows k * BLOCK on), read from the file (not kept): up to BLOCK rows from its mark, read until that many rows have ended. */
        String[][] block(int k) { return block(k, null); }
        /**
         * Block k, or none (no rows) when q is given and the block's text doesn't hold it, ignoring case: then none of
         * its cells does, as long as q has no character the file writes another way (see plainSearch).
         */
        String[][] block(int k, String q) {
            String text = blockText(k);
            if (text == null) return new String[0][];
            if (q != null && Core.scan(text, q, 0, 1) < 0) return new String[0][];
            return csv ? csvRows(text, sep, BLOCK) : cellRows(text);
        }
        /** Whether q reads the same in a block's text as in its cells: no quote, separator, backslash, tab or line break. */
        boolean plainSearch(String q) {
            for (int i = 0; i < q.length(); i++) { char c = q.charAt(i); if (c == '"' || c == sep || c == '\\' || c == '\t' || c == '\n' || c == '\r') return false; }
            return !q.isEmpty();
        }
        private String blockText(int k) {
            long start = marks[k];
            if ((long) (k + 1) * BLOCK <= rows) { // where the next block starts is known: read just this one
                long stop = marks[k + 1];
                if (stop > start && stop - start <= 16 << 20) {
                    ByteBuffer buf = ByteBuffer.allocate((int) (stop - start));
                    try { if (read(buf, start) != buf.capacity()) return null; } catch (IOException e) { return null; }
                    return new String(buf.array(), cs);
                }
            }
            java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
            ByteBuffer buf = ByteBuffer.allocate(1 << 16); byte[] b = buf.array();
            int ended = 0; long pos = start; Scan sc = new Scan(csv, sep, start);
            try {
                outer:
                while (pos < size) {
                    buf.clear(); buf.limit((int) Math.min(buf.capacity(), size - pos));
                    int got = read(buf, pos);
                    if (got <= 0) break;
                    for (int i = 0; i < got; i++)
                        if (sc.step(b[i] & 255, pos + i) == 2 && ++ended == BLOCK) { o.write(b, 0, i + 1); break outer; }
                    o.write(b, 0, got); pos += got;
                    if (o.size() > 16 << 20) break; // rows this long: show what fits (all of it would not fit in memory)
                }
            } catch (IOException e) { return null; }
            return new String(o.toByteArray(), cs);
        }
        @Override public void close() {
            closed = true;
            lock.writeLock().lock();
            try { if (owner != null) owner.close(); else ch.close(); } catch (IOException ignored) { }
            finally { lock.writeLock().unlock(); }
            synchronized (cache) { cache.clear(); held = 0; }
        }
    }
    // ---------- search ----------
    /**
     * The next cell after (r, c) whose value holds q, ignoring case (d < 0: the one before it), going round the sheet
     * once and ending at (r, c) itself; null if there is none, or stop says to give up. Rows still being counted are
     * waited for. Reads the file a block at a time, past the table's cache; at hears the row reached now and then.
     */
    static int[] find(Table t, NavigableMap<Long, String> ed, String q, int r, int c, int d, BooleanSupplier stop, IntConsumer at) {
        Cursor cu = new Cursor(t, ed, q);
        int x = cellIn(cu.row(r), q, d > 0 ? c + 1 : c - 1, d > 0 ? Integer.MAX_VALUE : 0, d);
        if (x >= 0) return new int[]{r, x};
        if (d > 0) {
            for (int i = r + 1; waitFor(t, cu.extra, i, stop); i++) if ((x = cellIn(cu.row(i), q, 0, Integer.MAX_VALUE, 1)) >= 0) return new int[]{i, x}; else if (at != null && (i & 4095) == 0) at.accept(i);
            for (int i = 0; i < r && !stop.getAsBoolean(); i++) if ((x = cellIn(cu.row(i), q, 0, Integer.MAX_VALUE, 1)) >= 0) return new int[]{i, x}; else if (at != null && (i & 4095) == 0) at.accept(i);
        } else {
            for (int i = r - 1; i >= 0 && !stop.getAsBoolean(); i--) if ((x = cellIn(cu.row(i), q, Integer.MAX_VALUE, 0, -1)) >= 0) return new int[]{i, x}; else if (at != null && (i & 4095) == 0) at.accept(i);
            if (!waitFor(t, 0, Integer.MAX_VALUE, stop) && !t.done) return null; // the last rows: once all are counted
            for (int i = Math.max(t.rows(), cu.extra) - 1; i > r && !stop.getAsBoolean(); i--) if ((x = cellIn(cu.row(i), q, Integer.MAX_VALUE, 0, -1)) >= 0) return new int[]{i, x}; else if (at != null && (i & 4095) == 0) at.accept(i);
        }
        if (stop.getAsBoolean()) return null;
        x = cellIn(cu.row(r), q, d > 0 ? 0 : Integer.MAX_VALUE, c, d); // round to where it started
        return x >= 0 ? new int[]{r, x} : null;
    }
    /** The first max cells, row by row, whose values hold q, ignoring case (their values go to values); fewer when stop says to give up. */
    static List<int[]> findAll(Table t, NavigableMap<Long, String> ed, String q, int max, List<String> values, BooleanSupplier stop, IntConsumer at) {
        ArrayList<int[]> out = new ArrayList<>(); Cursor cu = new Cursor(t, ed, q);
        for (int i = 0; out.size() < max && waitFor(t, cu.extra, i, stop); i++) {
            String[] row = cu.row(i);
            for (int j = 0; j < row.length && out.size() < max; j++) if (!row[j].isEmpty() && Core.scan(row[j], q, 0, 1) >= 0) { out.add(new int[]{i, j}); values.add(row[j]); }
            if (at != null && (i & 4095) == 0) at.accept(i);
        }
        return out;
    }
    /** The first cell from column from to column to (either way, as d says) whose value holds q; -1 if none. */
    static int cellIn(String[] row, String q, int from, int to, int d) {
        if (d > 0) to = Math.min(to, row.length - 1); else from = Math.min(from, row.length - 1);
        for (int j = from; j >= 0 && (d > 0 ? j <= to : j >= to); j += d) if (!row[j].isEmpty() && Core.scan(row[j], q, 0, 1) >= 0) return j;
        return -1;
    }
    /** Whether row i is in the table (or in rows changed past it, up to extra), waiting while rows are still being counted; false also when stop says to give up. */
    static boolean waitFor(Table t, int extra, int i, BooleanSupplier stop) {
        while (i >= t.rows()) {
            if (t.done) return i < Math.max(t.rows(), extra) && !stop.getAsBoolean();
            if (stop.getAsBoolean()) return false;
            try { Thread.sleep(50); } catch (InterruptedException e) { Thread.currentThread().interrupt(); return false; }
        }
        return !stop.getAsBoolean();
    }
    /**
     * Rows read in order, a block at a time, with the changes not yet saved (ed, may be null); extra: the rows those
     * reach. q (if any): only rows of blocks whose text holds it are read into cells, the others are empty (a search).
     */
    private static final class Cursor {
        final Table t; final NavigableMap<Long, String> ed; final int extra; final String q; String[][] b; int k = -1;
        Cursor(Table t, NavigableMap<Long, String> ed, String q) { this.t = t; this.ed = ed; this.q = q != null && t.plainSearch(q) ? q : null; extra = ed == null || ed.isEmpty() ? 0 : SheetSave.row(ed.lastKey()) + 1; }
        String[] row(int i) {
            String[] base = new String[0];
            if (i >= 0 && i < t.rows()) {
                if (i / Table.BLOCK != k) { k = i / Table.BLOCK; b = t.block(k, q); }
                if (i % Table.BLOCK < b.length) base = b[i % Table.BLOCK];
            }
            return i < 0 ? base : overlay(base, ed, i);
        }
    }
    /** A row's cells with the changes in ed (null: none) for row i. */
    static String[] overlay(String[] base, NavigableMap<Long, String> ed, int i) {
        if (ed == null || ed.isEmpty()) return base;
        NavigableMap<Long, String> m = SheetSave.inRow(ed, i);
        if (m.isEmpty()) return base;
        String[] o = Arrays.copyOf(base, Math.max(base.length, SheetSave.col(m.lastKey()) + 1));
        for (int j = base.length; j < o.length; j++) o[j] = "";
        for (Map.Entry<Long, String> e : m.entrySet()) o[SheetSave.col(e.getKey())] = e.getValue();
        return o;
    }

    static String[][] cellRows(String text) {
        ArrayList<String[]> out = new ArrayList<>();
        for (int s = 0; s < text.length(); ) {
            int e = text.indexOf('\n', s); if (e < 0) e = text.length();
            String line = text.substring(s, e);
            if (line.isEmpty()) out.add(new String[0]);
            else { String[] f = line.split("\t", -1); for (int i = 0; i < f.length; i++) f[i] = unesc(f[i]); out.add(f); }
            s = e + 1;
        }
        return out.toArray(new String[0][]);
    }
    /**
     * CSV rows (at most max), read as Scan finds them: fields split at sep; a field starting with a quote may hold sep,
     * line breaks and "" for a quote; CRLF ends a row like LF.
     */
    static String[][] csvRows(String text, char sep, int max) {
        ArrayList<String[]> out = new ArrayList<>(); ArrayList<String> f = new ArrayList<>(); StringBuilder c = new StringBuilder();
        boolean q = false, start = true; int n = text.length(), rowStart = 0;
        for (int i = 0; i < n && out.size() < max; i++) {
            char x = text.charAt(i);
            if (q) {
                if (x == '"') { if (i + 1 < n && text.charAt(i + 1) == '"') { c.append('"'); i++; } else q = false; continue; }
                if (x != '\n' || i - rowStart <= 1 << 20) { c.append(x); continue; }
                q = false; // a quote left open past 1 MB: the row ends here
            }
            if (x == '"' && start) { q = true; start = false; }
            else if (x == sep) { f.add(c.toString()); c.setLength(0); start = true; }
            else if (x == '\n') {
                int e = c.length(); if (e > 0 && c.charAt(e - 1) == '\r') c.setLength(e - 1);
                f.add(c.toString()); c.setLength(0); start = true; rowStart = i + 1;
                out.add(f.size() == 1 && f.get(0).isEmpty() ? new String[0] : f.toArray(new String[0])); f.clear();
            } else { c.append(x); if (x != '\r') start = false; }
        }
        if (!q && c.length() > 0 && c.charAt(c.length() - 1) == '\r') c.setLength(c.length() - 1); // a last line ending in a lone CR: a line break
        if (out.size() < max && (c.length() > 0 || !f.isEmpty())) { f.add(c.toString()); out.add(f.toArray(new String[0])); }
        return out.toArray(new String[0][]);
    }

    // ---------- addresses and values ----------
    /** A column's letters: 0 -> A, 25 -> Z, 26 -> AA. */
    static String colName(int c) { StringBuilder s = new StringBuilder(); for (c++; c > 0; c = (c - 1) / 26) s.insert(0, (char) ('A' + (c - 1) % 26)); return s.toString(); }
    /** "B12" -> {11, 1}, "12" -> {11, -1}, "b" -> {-1, 1} (0-based row and column; -1: not given); null if it isn't an address. */
    static int[] address(String s) {
        Matcher m = Pattern.compile("\\s*\\$?([A-Za-z]{0,3})\\$?([0-9]{0,9})\\s*").matcher(s);
        if (!m.matches() || m.group(1).isEmpty() && m.group(2).isEmpty()) return null;
        int c = m.group(1).isEmpty() ? -1 : Docs.column(m.group(1).toUpperCase(Locale.ROOT)) - 1;
        long r = m.group(2).isEmpty() ? -1 : Long.parseLong(m.group(2)) - 1;
        if (r < -1 || r >= Integer.MAX_VALUE || c >= MAX_COLS) return null;
        return new int[]{(int) r, c};
    }
    private static final Pattern NUMERIC = Pattern.compile("[-+(]?[$€£¥₹]?\\s?[0-9][0-9.,\\s]*(?:[eE][-+]?[0-9]+)?\\s?%?\\)?(?:\\s?[$€£¥₹]|\\s?[A-Za-z]{1,4})?|\\d{4}-\\d{2}-\\d{2}(?: \\d{1,2}:\\d{2}(?::\\d{2})?)?|\\d{1,2}:\\d{2}(?::\\d{2})?|TRUE|FALSE|#[A-Z/0!?]+[!?]?");
    /** Whether a shown value is a number, date, time or the like (shown on the right of its cell, as spreadsheets do). */
    static boolean numeric(String v) { return v.length() <= 40 && !v.isEmpty() && NUMERIC.matcher(v).matches(); }
}
