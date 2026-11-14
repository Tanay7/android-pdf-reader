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

    /** A sheet: its name, and the file of its cells (a cell file; or a CSV/TSV file read as it is, cells split at sep). */
    static final class Sheet {
        final String name; final File file; final boolean csv; final char sep;
        Sheet(String name, File file, boolean csv, char sep) { this.name = name; this.file = file; this.csv = csv; this.sep = sep; }
    }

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
            if (r < next) r = next;
            for (; next < r; next++) w.write('\n');
            for (int i = 0, c = 0; i < n; i++) { for (; c < cols[i]; c++) w.write('\t'); w.write(esc(vals[i])); }
            w.write('\n'); next = r + 1; n = 0;
        }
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
            String a = sh.group(1), state = Docs.attr(a, "state"), path = rel.get(Docs.attr(a, "r:id"));
            ZipEntry e = path == null ? null : z.getEntry(path);
            if (e == null || state != null && !state.equals("visible")) continue;
            File f = new File(dir, "sheet" + out.size() + ".cells");
            try (CellWriter w = new CellWriter(f); Reader r = new InputStreamReader(z.getInputStream(e), StandardCharsets.UTF_8)) {
                char[] buf = new char[chunk]; StringBuilder pend = new StringBuilder(); int[] prev = {-1};
                for (int k; (k = r.read(buf)) > 0; ) {
                    pend.append(buf, 0, k); seen += k;
                    int cut = Docs.rowsEnd(pend);
                    if (cut > 0) { xlsxRows(pend.substring(0, cut), w, prev, ss, st, d1904); pend.delete(0, cut); }
                    else if (pend.length() > Docs.CAP) throw new IOException("the file is too large to open here"); // a single row this long
                    if (progress != null) progress.accept(seen);
                }
                xlsxRows(pend.toString(), w, prev, ss, st, d1904);
            }
            String name = Docs.attr(a, "name");
            out.add(new Sheet(name == null ? "Sheet " + (out.size() + 1) : name, f, false, '\t'));
        }
        if (out.isEmpty()) throw new IOException("there are no sheets in this file");
        return out;
    }
    /** The cells of whole rows of sheet XML, where they are; prev[0]: the last row seen (rows may leave out their number). */
    static void xlsxRows(String x, CellWriter w, int[] prev, List<String> ss, Docs.Styles st, boolean d1904) throws IOException {
        Matcher r = Docs.ROW.matcher(x);
        while (r.find()) {
            int row = Docs.toInt(Docs.attr(r.group(1), "r"), prev[0] + 2) - 1;
            if (row <= prev[0] || row >= MAX_ROWS) row = Math.min(prev[0] + 1, MAX_ROWS - 1);
            prev[0] = row;
            if (r.group(2) == null) continue;
            Matcher c = Docs.CELL.matcher(r.group(2));
            int last = -1;
            while (c.find()) {
                String ref = Docs.attr(c.group(1), "r");
                int col = ref != null ? Docs.column(ref) - 1 : last + 1;
                if (col < 0) col = last + 1;
                last = col;
                w.add(col, Docs.value(c.group(1), c.group(2), ss, st, d1904));
            }
            w.row(row);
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
        if (out.isEmpty()) throw new IOException("there are no sheets in this file");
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
        } finally { if (s.w != null) s.w.close(); }
        if (s.out.isEmpty()) throw new IOException("there are no sheets in this file");
        return s.out;
    }
    /** The OpenDocument reader's state between pieces of the XML. */
    static final class Ods {
        final File dir; final ArrayList<Sheet> out = new ArrayList<>();
        CellWriter w; String name; boolean sheets, inCell; int tables, note, row, col, rowRep = 1, colRep = 1; StringBuilder text = new StringBuilder(); String value;
        Ods(File dir) { this.dir = dir; }
        void feed(CharSequence x, int end) throws IOException {
            Matcher m = Docs.TAG.matcher(x).region(0, end);
            while (m.find()) {
                if (m.group(5) != null) { if (inCell && note == 0) text.append(Docs.unescape(m.group(5))); continue; }
                boolean close = !m.group(1).isEmpty(), empty = !m.group(4).isEmpty(); String tag = m.group(2), a = m.group(3);
                switch (tag) {
                    case "office:spreadsheet": sheets = !close; break;
                    case "table:table":
                        if (!sheets) break;
                        if (!close) { if (tables == 0) start(Docs.attr(a, "table:name")); if (!empty) tables++; else if (tables == 0) finish(); }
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
            w = new CellWriter(new File(dir, "sheet" + out.size() + ".cells"));
        }
        void finish() throws IOException { if (w == null) return; w.close(); out.add(new Sheet(name, new File(dir, "sheet" + out.size() + ".cells"), false, '\t')); w = null; }
        void endCell() {
            String v = text.length() > 0 ? text.toString() : value == null ? "" : value;
            if (!v.isEmpty()) for (int k = 0; k < Math.min(colRep, 1024) && col + k < MAX_COLS; k++) w.add(col + k, v); // a value repeated across cells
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
        String[][] block(int k) {
            long start = marks[k];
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
            } catch (IOException e) { return new String[0][]; }
            String text = new String(o.toByteArray(), cs);
            return csv ? csvRows(text, sep, BLOCK) : cellRows(text);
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
    static int[] find(Table t, String q, int r, int c, int d, BooleanSupplier stop, IntConsumer at) {
        Cursor cu = new Cursor(t);
        int x = cellIn(cu.row(r), q, d > 0 ? c + 1 : c - 1, d > 0 ? Integer.MAX_VALUE : 0, d);
        if (x >= 0) return new int[]{r, x};
        if (d > 0) {
            for (int i = r + 1; waitFor(t, i, stop); i++) if ((x = cellIn(cu.row(i), q, 0, Integer.MAX_VALUE, 1)) >= 0) return new int[]{i, x}; else if (at != null && (i & 4095) == 0) at.accept(i);
            for (int i = 0; i < r && !stop.getAsBoolean(); i++) if ((x = cellIn(cu.row(i), q, 0, Integer.MAX_VALUE, 1)) >= 0) return new int[]{i, x}; else if (at != null && (i & 4095) == 0) at.accept(i);
        } else {
            for (int i = r - 1; i >= 0 && !stop.getAsBoolean(); i--) if ((x = cellIn(cu.row(i), q, Integer.MAX_VALUE, 0, -1)) >= 0) return new int[]{i, x}; else if (at != null && (i & 4095) == 0) at.accept(i);
            if (!waitFor(t, Integer.MAX_VALUE, stop) && !t.done) return null; // the last rows: once all are counted
            for (int i = t.rows() - 1; i > r && !stop.getAsBoolean(); i--) if ((x = cellIn(cu.row(i), q, Integer.MAX_VALUE, 0, -1)) >= 0) return new int[]{i, x}; else if (at != null && (i & 4095) == 0) at.accept(i);
        }
        if (stop.getAsBoolean()) return null;
        x = cellIn(cu.row(r), q, d > 0 ? 0 : Integer.MAX_VALUE, c, d); // round to where it started
        return x >= 0 ? new int[]{r, x} : null;
    }
    /** The first max cells, row by row, whose values hold q, ignoring case (their values go to values); fewer when stop says to give up. */
    static List<int[]> findAll(Table t, String q, int max, List<String> values, BooleanSupplier stop, IntConsumer at) {
        ArrayList<int[]> out = new ArrayList<>(); Cursor cu = new Cursor(t);
        for (int i = 0; out.size() < max && waitFor(t, i, stop); i++) {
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
    /** Whether row i is in the table, waiting while rows are still being counted; false also when stop says to give up. */
    static boolean waitFor(Table t, int i, BooleanSupplier stop) {
        while (i >= t.rows()) {
            if (t.done) return i < t.rows();
            if (stop.getAsBoolean()) return false;
            try { Thread.sleep(50); } catch (InterruptedException e) { Thread.currentThread().interrupt(); return false; }
        }
        return !stop.getAsBoolean();
    }
    /** Rows read in order, a block at a time. */
    private static final class Cursor {
        final Table t; String[][] b; int k = -1;
        Cursor(Table t) { this.t = t; }
        String[] row(int i) {
            if (i < 0 || i >= t.rows()) return new String[0];
            if (i / Table.BLOCK != k) { k = i / Table.BLOCK; b = t.block(k); }
            return i % Table.BLOCK < b.length ? b[i % Table.BLOCK] : new String[0];
        }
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
