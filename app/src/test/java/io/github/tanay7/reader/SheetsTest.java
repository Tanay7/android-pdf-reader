package io.github.tanay7.reader;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/** The spreadsheet grid's data: every cell where it is, number formats, CSV/TSV read in place, addresses. */
public class SheetsTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    static Sheets.Table table(Sheets.Sheet s) throws IOException { Sheets.Table t = Sheets.Table.open(s); t.index(null); assertTrue(t.done); return t; }
    /** The table as "row: cell|cell" lines, rows numbered from 1 as a spreadsheet shows them. */
    static String grid(Sheets.Table t) {
        StringBuilder b = new StringBuilder();
        for (int r = 0; r < t.rows(); r++) { String[] x = t.row(r); if (x.length > 0) b.append(r + 1).append(": ").append(String.join("|", x)).append('\n'); }
        return b.toString();
    }
    File file(String name, byte[] b) throws IOException { File f = tmp.newFile(name); Files.write(f.toPath(), b); return f; }
    static byte[] zip(String... nameText) throws IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        try (ZipOutputStream z = new ZipOutputStream(o)) { for (int i = 0; i < nameText.length; i += 2) { z.putNextEntry(new ZipEntry(nameText[i])); z.write(nameText[i + 1].getBytes(StandardCharsets.UTF_8)); } }
        return o.toByteArray();
    }

    @Test public void cellFilesKeepEveryCellWhereItIs() throws IOException {
        File f = tmp.newFile("a.cells");
        try (Sheets.CellWriter w = new Sheets.CellWriter(f)) {
            w.add(0, "a"); w.add(2, "tab\there"); w.row(0);
            w.add(1, "two\nlines\\ and \r"); w.row(4); // rows 2-4 empty
            w.row(5); // nothing: no line
            w.add(3, "x"); w.add(3, "y"); w.row(7); // the same column twice: the second goes after it
        }
        Sheets.Table t = table(new Sheets.Sheet("s", f, false, '\t'));
        assertEquals(8, t.rows()); assertEquals(5, t.cols());
        assertArrayEquals(new String[]{"a", "", "tab\there"}, t.row(0));
        assertEquals(0, t.row(1).length);
        assertEquals("two\nlines\\ and \r", t.cell(4, 1));
        assertArrayEquals(new String[]{"", "", "", "x", "y"}, t.row(7));
        assertEquals(0, t.row(99).length);
        assertEquals("tab\\there", Sheets.esc("tab\there"));
        assertEquals("a\\\\b\\n", Sheets.esc("a\\b\n"));
        assertEquals("a\\b\n", Sheets.unesc(Sheets.esc("a\\b\n")));
    }

    @Test public void excelCellsWhereTheyAreWithTheirFormats() throws IOException {
        byte[] x = zip("xl/workbook.xml", "<workbook><workbookPr date1904=\"1\"/><sheets><sheet name=\"Hidden\" sheetId=\"3\" state=\"hidden\" r:id=\"rId3\"/>"
                        + "<sheet name=\"Data &amp; more\" sheetId=\"1\" r:id=\"rId1\"/><sheet name=\"Second\" sheetId=\"2\" r:id=\"rId2\"/></sheets></workbook>",
                "xl/_rels/workbook.xml.rels", "<Relationships><Relationship Id=\"rId1\" Target=\"worksheets/a.xml\"/><Relationship Id=\"rId2\" Target=\"/xl/worksheets/b.xml\"/>"
                        + "<Relationship Id=\"rId3\" Target=\"worksheets/c.xml\"/></Relationships>",
                "xl/sharedStrings.xml", "<sst><si><t>plain</t></si><si><r><t xml:space=\"preserve\">rich </t></r><r><t>text</t></r></si><si><t>line_x000D_\nbreak</t></si></sst>",
                "xl/styles.xml", "<styleSheet><numFmts><numFmt numFmtId=\"164\" formatCode=\"dd/mm/yyyy\"/><numFmt numFmtId=\"165\" formatCode=\"#,##0.00&quot; €&quot;\"/></numFmts>"
                        + "<cellXfs count=\"5\"><xf numFmtId=\"0\"/><xf numFmtId=\"164\"/><xf numFmtId=\"165\"/><xf numFmtId=\"10\"/><xf numFmtId=\"3\"/></cellXfs></styleSheet>",
                "xl/worksheets/a.xml", "<worksheet><sheetData><row r=\"1\"><c r=\"A1\" t=\"s\"><v>0</v></c><c r=\"C1\" t=\"s\"><v>1</v></c></row>"
                        + "<row r=\"2\"><c r=\"B2\" t=\"s\"><v>2</v></c><c r=\"D2\" t=\"b\"><v>1</v></c><c r=\"E2\" t=\"e\"><v>#DIV/0!</v></c></row>"
                        + "<row r=\"6\"><c r=\"A6\" s=\"1\"><v>45000</v></c><c r=\"B6\" s=\"2\"><v>1234.5</v></c><c r=\"C6\" s=\"3\"><v>0.0725</v></c>"
                        + "<c r=\"D6\" s=\"4\"><v>-1234567</v></c><c r=\"AA6\"><v>7</v></c></row></sheetData></worksheet>",
                "xl/worksheets/b.xml", "<x:worksheet><x:sheetData><x:row><x:c><x:v>1</x:v></x:c><x:c><x:v>2</x:v></x:c></x:row><x:row><x:c r=\"B2\"><x:v>3</x:v></x:c></x:row></x:sheetData></x:worksheet>",
                "xl/worksheets/c.xml", "<worksheet><sheetData><row r=\"1\"><c r=\"A1\"><v>secret</v></c></row></sheetData></worksheet>");
        File f = file("book.xlsx", x);
        for (int chunk : new int[]{7, 61, 1 << 20}) { // pieces cut anywhere
            File dir = tmp.newFolder();
            List<Sheets.Sheet> sh;
            try (ZipFile z = new ZipFile(f)) { sh = Sheets.xlsx(z, dir, null, chunk); }
            assertEquals(2, sh.size()); // the hidden sheet is left out
            assertEquals("Data & more", sh.get(0).name); assertEquals("Second", sh.get(1).name);
            Sheets.Table t = table(sh.get(0));
            assertEquals("1: plain||rich text\n2: |line\r\nbreak||TRUE|#DIV/0!\n6: 2027-03-16|1,234.50 €|7.25%|-1,234,567|"
                    + "||||||||||||||||||||||7\n", grid(t));
            assertEquals(6, t.rows()); assertEquals(27, t.cols()); // column AA
            assertEquals("1: 1|2\n2: |3\n", grid(table(sh.get(1)))); // rows and cells without numbers follow on
        }
    }

    @Test public void oldExcelAndOpenDocumentSheets() throws IOException {
        File dir = tmp.newFolder();
        List<Sheets.Sheet> sh = Sheets.xls(Docs.cfb(MoreDocsTest.res("book.xls.gz")), dir);
        assertEquals("Prices", sh.get(0).name);
        assertTrue(grid(table(sh.get(0))).startsWith("1: Item|Price|Bought|Paid\n2: Tea|3.50|2024-03-15|TRUE||0.3|1.5E+20\n3: Coffee ☕ café|12|2023-12-31 18:30|FALSE\n6: Total|15.5|#DIV/0!|xy\n"));
        // OpenDocument made by LibreOffice: the values LibreOffice itself shows
        String want = "1: Item|Price|Bought|Note\n2: Tea|3.5|2024-03-15|green, loose\n3: Coffee|12|2023-12-31\n5: Total|15.5||Err:509\n";
        try (ZipFile z = new ZipFile(file("sheet.ods", MoreDocsTest.res("sheet.ods")))) {
            for (int chunk : new int[]{5, 64, 1 << 20}) {
                List<Sheets.Sheet> o = Sheets.ods(new InputStreamReader(z.getInputStream(z.getEntry("content.xml")), StandardCharsets.UTF_8), tmp.newFolder(), null, chunk);
                assertEquals(want, grid(table(o.get(0))));
            }
        }
        // repeats, spaces, line breaks, comments, covered cells, a sheet with nothing in it
        String content = "<office:document-content><office:body><office:spreadsheet><table:table table:name=\"R\">"
                + "<table:table-row table:number-rows-repeated=\"2\"><table:table-cell/></table:table-row>"
                + "<table:table-row><table:table-cell table:number-columns-repeated=\"2\"/><table:table-cell><text:p>a<text:s text:c=\"2\"/>b</text:p><text:p>c<text:line-break/>d</text:p></table:table-cell>"
                + "<table:table-cell office:value-type=\"float\" office:value=\"42\"/><table:table-cell><office:annotation><text:p>a note</text:p></office:annotation><text:p>x &amp; y</text:p></table:table-cell></table:table-row>"
                + "<table:table-row table:number-rows-repeated=\"3\"><table:table-cell table:number-columns-repeated=\"2\"><text:p>z</text:p></table:table-cell><table:covered-table-cell/></table:table-row>"
                + "<table:table-row table:number-rows-repeated=\"1048570\"><table:table-cell table:number-columns-repeated=\"1024\"/></table:table-row>"
                + "</table:table><table:table table:name=\"Empty\"/></office:spreadsheet></office:body></office:document-content>";
        for (int chunk : new int[]{3, 17, 1 << 20}) {
            List<Sheets.Sheet> o = Sheets.ods(new StringReader(content), tmp.newFolder(), null, chunk);
            assertEquals(2, o.size()); assertEquals("Empty", o.get(1).name);
            Sheets.Table t = table(o.get(0));
            assertEquals("3: ||a  b\nc\nd|42|x & y\n4: z|z\n5: z|z\n6: z|z\n", grid(t));
            assertEquals(6, t.rows()); // the trailing empty rows are not lines
            assertEquals(0, table(o.get(1)).rows());
        }
    }

    @Test public void csvQuotesSeparatorsAndBlocks() throws IOException {
        String csv = "name,note,n\r\n\"Smith, J\",\"said \"\"hi\"\"\",1\r\n\"two\nlines\",5\"7 inch,2\r\n\r\nlast,,3";
        Sheets.Table t = table(new Sheets.Sheet("c", file("a.csv", csv.getBytes(StandardCharsets.UTF_8)), true, ','));
        assertEquals("1: name|note|n\n2: Smith, J|said \"hi\"|1\n3: two\nlines|5\"7 inch|2\n5: last||3\n", grid(t));
        assertEquals(5, t.rows()); assertEquals(3, t.cols());
        assertEquals(';', Sheets.separator("a;b;c\n1;2,5;3\n4;5;6\n".getBytes(StandardCharsets.US_ASCII), 18));
        assertEquals(',', Sheets.separator("a,b\n\"x;y\",2\n".getBytes(StandardCharsets.US_ASCII), 12));
        assertEquals('\t', Sheets.separator("a\tb\tc\n1\t2\t3\n".getBytes(StandardCharsets.US_ASCII), 12));
        // a byte-order mark and windows-1252
        byte[] bom = {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF, 'a', ',', (byte) 0xC3, (byte) 0xA9, '\n'};
        assertArrayEquals(new String[]{"a", "é"}, table(new Sheets.Sheet("b", file("b.csv", bom), true, ',')).row(0));
        assertArrayEquals(new String[]{"café", "x"}, table(new Sheets.Sheet("w", file("w.csv", new byte[]{'c', 'a', 'f', (byte) 0xE9, ',', 'x'}), true, ',')).row(0));
        // many blocks: every row where it is, however it is reached
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < 1000; i++) b.append(i).append(",\"q").append(i % 7 == 0 ? "\n" : "").append(i).append("\"\n");
        Sheets.Table m = table(new Sheets.Sheet("m", file("m.csv", b.toString().getBytes(StandardCharsets.UTF_8)), true, ','));
        assertEquals(1000, m.rows());
        for (int r : new int[]{999, 0, 63, 64, 65, 500, 128, 7}) assertArrayEquals(new String[]{String.valueOf(r), "q" + (r % 7 == 0 ? "\n" : "") + r}, m.row(r));
    }

    @Test(timeout = 60000) public void bigCsvIsReadInPlace() throws IOException {
        File f = tmp.newFile("big.tsv");
        try (java.io.Writer w = Files.newBufferedWriter(f.toPath())) { for (int i = 0; i < 300_000; i++) w.write("row " + i + "\t" + (i * 3) + "\tsome text in the third column\n"); }
        Sheets.Table t = Sheets.Table.open(new Sheets.Sheet("big", f, true, '\t'));
        int[] ticks = {0};
        t.index(() -> ticks[0]++);
        assertEquals(300_000, t.rows()); assertEquals(3, t.cols()); assertTrue(ticks[0] >= 2);
        assertArrayEquals(new String[]{"row 299999", "899997", "some text in the third column"}, t.row(299_999));
        assertEquals("row 123456", t.cell(123_456, 0));
        t.close();
        assertEquals(0, t.row(5).length); // closed: nothing is read
    }

    @Test(timeout = 60000) public void findGoesRoundTheSheetEitherWay() throws Exception {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < 500; i++) b.append(i == 3 ? "Apple" : "x").append(',').append(i == 200 ? "pineAPPLE pie" : "y").append(',').append(i == 450 ? "apple" : "z").append('\n');
        Sheets.Table t = Sheets.Table.open(new Sheets.Sheet("f", file("f.csv", b.toString().getBytes(StandardCharsets.UTF_8)), true, ','));
        Thread counting = new Thread(() -> t.index(null)); counting.start(); // found while the rows are still being counted
        BooleanSupplier go = () -> false;
        assertArrayEquals(new int[]{3, 0}, Sheets.find(t, null, "apple", 0, 0, 1, go, null));
        assertArrayEquals(new int[]{200, 1}, Sheets.find(t, null, "apple", 3, 0, 1, go, null));
        assertArrayEquals(new int[]{450, 2}, Sheets.find(t, null, "APPLE", 200, 1, 1, go, null));
        assertArrayEquals(new int[]{3, 0}, Sheets.find(t, null, "apple", 450, 2, 1, go, null));   // round to the top
        assertArrayEquals(new int[]{3, 0}, Sheets.find(t, null, "apple", 450, 5, 1, go, null));   // after the row's last cell: not back in that row
        assertArrayEquals(new int[]{200, 1}, Sheets.find(t, null, "apple", 450, 2, -1, go, null));
        assertArrayEquals(new int[]{450, 2}, Sheets.find(t, null, "apple", 3, 0, -1, go, null));  // round to the end
        assertArrayEquals(new int[]{450, 2}, Sheets.find(t, null, "apple", 450, 9, -1, go, null)); // before a place past the row's end: its last cell
        assertArrayEquals(new int[]{200, 1}, Sheets.find(t, null, "pine", 200, 1, 1, go, null));  // the only match is where it starts
        assertArrayEquals(new int[]{200, 1}, Sheets.find(t, null, "pine", 200, 1, -1, go, null));
        assertArrayEquals(new int[]{200, 1}, Sheets.find(t, null, "pie", 200, 0, 1, go, null));   // later in the same row
        assertNull(Sheets.find(t, null, "banana", 10, 1, 1, go, null));
        assertNull(Sheets.find(t, null, "banana", 10, 1, -1, go, null));
        assertNull(Sheets.find(t, null, "apple", 0, 0, 1, () -> true, null)); // told to stop
        counting.join();
        List<String> v = new ArrayList<>();
        List<int[]> all = Sheets.findAll(t, null, "apple", 500, v, go, null);
        assertEquals(3, all.size()); assertArrayEquals(new int[]{200, 1}, all.get(1)); assertEquals("pineAPPLE pie", v.get(1));
        assertEquals(2, Sheets.findAll(t, null, "apple", 2, new ArrayList<>(), go, null).size());
        assertEquals(-1, Sheets.cellIn(new String[]{"apple", "b"}, "apple", 2, Integer.MAX_VALUE, 1));
        assertEquals(0, Sheets.cellIn(new String[]{"apple", "b"}, "apple", Integer.MAX_VALUE, 0, -1));
        t.close();
    }

    /** A search skips blocks whose text can't hold the query: it finds every match a cell-by-cell look finds, in CSV and cell files. */
    @Test(timeout = 120000) public void searchFindsWhatEveryCellHolds() throws IOException {
        java.util.Random rnd = new java.util.Random(5);
        String[] bits = {"a", "B", "é", ",", "\"", "\\", "\t", "x y", "q\"q", "1,2", "\n", "ab"};
        for (int round = 0; round < 60; round++) {
            boolean csv = rnd.nextBoolean();
            File f = tmp.newFile("s" + round + (csv ? ".csv" : ".cells"));
            List<String[]> rows = new ArrayList<>();
            for (int r = 0; r < 200 + rnd.nextInt(200); r++) {
                String[] row = new String[1 + rnd.nextInt(4)];
                for (int c = 0; c < row.length; c++) { StringBuilder v = new StringBuilder(); for (int k = rnd.nextInt(4); k > 0; k--) v.append(bits[rnd.nextInt(bits.length)]); row[c] = v.toString(); }
                rows.add(row);
            }
            if (csv) {
                StringBuilder b = new StringBuilder();
                for (String[] row : rows) { for (int c = 0; c < row.length; c++) b.append(c > 0 ? "," : "").append('"').append(row[c].replace("\"", "\"\"")).append('"'); b.append("\r\n"); }
                Files.write(f.toPath(), b.toString().getBytes(StandardCharsets.UTF_8));
            } else try (Sheets.CellWriter w = new Sheets.CellWriter(f)) { for (int r = 0; r < rows.size(); r++) { for (int c = 0; c < rows.get(r).length; c++) w.add(c, rows.get(r)[c]); w.row(r); } }
            Sheets.Table t = table(new Sheets.Sheet("s", f, csv, ','));
            for (String q : new String[]{"a", "ab", "\"", "q\"q", ",", "1,2", "\\", "\t", "\n", "x y", "é", "zz", "B"}) {
                List<String> want = new ArrayList<>();
                for (int r = 0; r < t.rows(); r++) { String[] row = t.row(r); for (int c = 0; c < row.length; c++) if (!row[c].isEmpty() && Core.scan(row[c], q, 0, 1) >= 0) want.add(r + ":" + c); }
                List<String> got = new ArrayList<>();
                for (int[] h : Sheets.findAll(t, null, q, Integer.MAX_VALUE, new ArrayList<>(), () -> false, null)) got.add(h[0] + ":" + h[1]);
                assertEquals((csv ? "csv " : "cells ") + "query " + q, want, got);
            }
            t.close();
        }
    }

    @Test(timeout = 60000) public void longRowsAreReadAgainWhenTheyNoLongerFit() throws IOException {
        File f = tmp.newFile("wide.tsv"); String fill = "w".repeat(150_000); // 64 rows of this: more than the cache keeps
        try (java.io.Writer w = Files.newBufferedWriter(f.toPath())) { for (int i = 0; i < 200; i++) w.write(i + "\t" + fill + "\n"); }
        Sheets.Table t = table(new Sheets.Sheet("w", f, true, '\t'));
        assertEquals(200, t.rows());
        for (int r : new int[]{0, 70, 199, 1, 130, 64, 0}) { assertEquals(String.valueOf(r), t.cell(r, 0)); assertEquals(150_000, t.cell(r, 1).length()); }
        t.close();
    }

    @Test public void passwordProtectedWorkbooksSaySo() throws IOException {
        File dir = tmp.newFolder();
        try { Sheets.xls(Map.of("EncryptedPackage", new byte[8]), dir); fail(); } catch (IOException e) { assertEquals("this file is password-protected", e.getMessage()); } // an encrypted .xlsx
        String manifest = "<manifest:manifest><manifest:file-entry manifest:full-path=\"content.xml\"><manifest:encryption-data/></manifest:file-entry></manifest:manifest>";
        try (ZipFile z = new ZipFile(file("enc.ods", zip("META-INF/manifest.xml", manifest, "content.xml", "\u0001\u0002 not XML")))) { Sheets.ods(z, dir, null); fail(); }
        catch (IOException e) { assertEquals("this file is password-protected", e.getMessage()); }
        String content = "<office:document-content><office:body><office:spreadsheet><table:table table:name=\"S\"><table:table-row><table:table-cell><text:p>ok</text:p></table:table-cell></table:table-row></table:table></office:spreadsheet></office:body></office:document-content>";
        try (ZipFile z = new ZipFile(file("plain.ods", zip("META-INF/manifest.xml", manifest.replace("content.xml", "Thumbnails/a.png"), "content.xml", "\uFEFF" + content)))) {
            assertEquals("1: ok\n", grid(table(Sheets.ods(z, tmp.newFolder(), null).get(0)))); // only another part is encrypted
        }
        try (ZipFile z = new ZipFile(file("none.ods", zip("mimetype", "x")))) { Sheets.ods(z, dir, null); fail(); }
        catch (IOException e) { assertEquals("not a valid OpenDocument file", e.getMessage()); }
    }

    @Test public void spreadsheetsOpenInTheGrid() {
        for (String n : new String[]{"a.xlsx", "B.XLS", "c.ods", "d.csv", "e.tsv", "f.fods", "g.xlsm", "h.xltx", "i.xltm", "j.xlt", "k.ots", "l.sxc"}) {
            assertSame(n, SheetActivity.class, MainActivity.viewerClass(n));
            assertTrue(n, MainActivity.listed(n)); // shown in the file browser
        }
        for (String n : new String[]{"a.docx", "csv", ".csv", "a.csv.txt", "a.pdf"}) assertSame(n, ViewerActivity.class, MainActivity.viewerClass(n));
        for (String e : SheetActivity.TYPES) assertTrue(e, ViewerActivity.CONVERT.contains(e) || e.equals("csv") || e.equals("tsv")); // "View as text" reads them as before
        assertEquals("a …", SheetView.shown("a\r\nb")); assertEquals("a", SheetView.shown("a"));
        assertEquals("x".repeat(600), SheetView.shown("x".repeat(600))); assertEquals("x".repeat(600) + "…", SheetView.shown("x".repeat(601))); assertEquals("x".repeat(600) + "…", SheetView.shown("x".repeat(700) + "\nb"));
        assertEquals("x".repeat(599) + "…", SheetView.shown("x".repeat(599) + "\uD83D\uDE00" + "x")); // never half of an emoji
        double[] cx = {0, 10, 30, 35};
        assertEquals(0, SheetView.colAt(cx, -5)); assertEquals(0, SheetView.colAt(cx, 9.9)); assertEquals(1, SheetView.colAt(cx, 10)); assertEquals(2, SheetView.colAt(cx, 99));
    }

    @Test public void theOnDeviceTestsCsvFile() throws IOException {
        File f = new File("../testdata/prices.csv"); if (!f.exists()) f = new File("testdata/prices.csv");
        byte[] b = Files.readAllBytes(f.toPath());
        assertEquals(',', Sheets.separator(b, b.length));
        assertEquals("1: Item|Price|Bought|Note\n2: Tea|3.50|2024-03-15|green, loose\n3: Coffee|12.00|2023-12-31|said \"great\"\n4: Cocoa|4.25|2024-01-02|two\r\nlines\n5: Total|19.75||\n",
                grid(table(new Sheets.Sheet("p", f, true, ','))));
    }

    @Test public void addressesAndAlignment() {
        assertEquals("A", Sheets.colName(0)); assertEquals("Z", Sheets.colName(25)); assertEquals("AA", Sheets.colName(26)); assertEquals("XFD", Sheets.colName(16383));
        assertArrayEquals(new int[]{11, 1}, Sheets.address("B12"));
        assertArrayEquals(new int[]{11, 1}, Sheets.address(" $b$12 "));
        assertArrayEquals(new int[]{11, -1}, Sheets.address("12"));
        assertArrayEquals(new int[]{-1, 27}, Sheets.address("AB"));
        assertArrayEquals(new int[]{1048575, 16383}, Sheets.address("XFD1048576"));
        for (String s : new String[]{"hello", "", "B-2", "1.5"}) assertNull(s, Sheets.address(s));
        for (String s : new String[]{"1,234.50", "-7.25%", "(5)", "$1,234.50", "1,234.50 €", "1.5E+20", "2024-03-15", "2023-12-31 18:30", "18:00", "TRUE", "#DIV/0!", "#N/A", "1.50days"})
            assertTrue(s, Sheets.numeric(s));
        for (String s : new String[]{"Tea", "green, loose", "12 apples", "", "x1"}) assertFalse(s, Sheets.numeric(s));
    }
}
