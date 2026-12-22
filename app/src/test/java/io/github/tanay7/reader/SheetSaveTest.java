package io.github.tanay7.reader;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.io.StringReader;
import java.io.StringWriter;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.TreeMap;
import java.util.zip.ZipFile;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/** Saving changed cells: what a typed value becomes, and .xlsx, OpenDocument and CSV files written back and read again. */
public class SheetSaveTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    static NavigableMap<Long, String> ed(Object... rcv) {
        TreeMap<Long, String> m = new TreeMap<>();
        for (int i = 0; i < rcv.length; i += 3) m.put(SheetSave.key((Integer) rcv[i], (Integer) rcv[i + 1]), (String) rcv[i + 2]);
        return m;
    }
    /** A reader that gives at most 3 characters at a time: every piece boundary. */
    static Reader slow(String s) {
        return new StringReader(s) { @Override public int read(char[] b, int off, int len) throws IOException { return super.read(b, off, Math.min(len, 3)); } };
    }
    /** Saved files go here too when SHEETSAVE_OUT is set, to be checked with LibreOffice and openpyxl. */
    static void keep(String name, byte[] b) throws IOException {
        String d = System.getenv("SHEETSAVE_OUT");
        if (d != null) try (FileOutputStream o = new FileOutputStream(new File(d, name))) { o.write(b); }
    }

    @Test public void typedValues() {
        assertEquals('e', SheetSave.kind("")); assertEquals('f', SheetSave.kind("=A1+1")); assertEquals('s', SheetSave.kind("="));
        for (String n : new String[]{"0", "-12", "+3.5", "1,234.50", ".5", "1e3", "-2.5E-7", "007"}) assertEquals(n, 'n', SheetSave.kind(n));
        for (String s : new String[]{"12,34", "1.2.3", "abc", "1 234", "$5", "2024-02-30", "2024-02-28 25:00", "10000:00", "12:61", "TRUEX"}) assertEquals(s, 's', SheetSave.kind(s));
        assertEquals('b', SheetSave.kind("true")); assertEquals('p', SheetSave.kind("12.5%")); assertEquals('p', SheetSave.kind("-3 %"));
        assertEquals('d', SheetSave.kind("2024-03-15")); assertEquals('d', SheetSave.kind("2024-3-5 18:30")); assertEquals('t', SheetSave.kind("18:30:05")); assertEquals('t', SheetSave.kind("36:00")); // a length of time
        assertEquals("1234.5", SheetSave.number("1,234.50")); assertEquals("1000", SheetSave.number("+1e3")); assertEquals("0.5", SheetSave.number(".5"));
        assertEquals("7", SheetSave.number("007")); assertEquals("0", SheetSave.number("-0.000")); assertEquals("-0.00000025", SheetSave.number("-2.5E-7"));
        assertEquals("0.125", SheetSave.percent("12.5%")); assertEquals("-0.03", SheetSave.percent("-3 %"));
        // Excel serial numbers, the 1900 system's 29 February 1900 included, as Docs.serial reads them back
        assertEquals("1", SheetSave.serial("1900-01-01", false)); assertEquals("59", SheetSave.serial("1900-02-28", false));
        assertEquals("61", SheetSave.serial("1900-03-01", false)); assertEquals("45366", SheetSave.serial("2024-03-15", false));
        assertEquals("45366.770833333333333", SheetSave.serial("2024-03-15 18:30", false)); assertEquals("0.770833333333333", SheetSave.serial("18:30", false)); assertEquals("1.5", SheetSave.serial("36:00", false)); assertEquals("416.624988425925926", SheetSave.serial("9998:59:59", false));
        assertEquals("1", SheetSave.serial("1904-01-02", true)); assertNull(SheetSave.serial("1899-12-31", false)); assertNull(SheetSave.serial("1903-12-31", true));
        for (String d : new String[]{"1900-01-01", "1900-02-28", "1900-03-01", "2024-02-29", "2099-12-31"}) assertEquals(d, Docs.serial(Double.parseDouble(SheetSave.serial(d, false)), 1, false));
        assertEquals("2024-03-15 18:30", Docs.serial(Double.parseDouble(SheetSave.serial("2024-03-15 18:30", false)), 3, false));
        // text in XML
        assertEquals("a&lt;b&gt;&amp;c", SheetSave.xml("a<b>&c\u0001", false)); assertEquals("&quot;x&#10;", SheetSave.xml("\"x\n", true));
        assertEquals("a_x005F_x0041_b_x0001__x000D_\nc", SheetSave.ooxml("a_x0041_b\u0001\r\nc"));
        assertEquals("<text:p>a<text:s text:c=\"2\"/>b c</text:p><text:p><text:s/>c<text:tab/>d<text:s/></text:p><text:p>&lt;&amp;</text:p>", SheetSave.paragraphs("a  b c\n c\td \n<&"));
        assertEquals(" s=\"1\"", SheetSave.drop(" r=\"A1\" s=\"1\" t='s' cm=\"1\"", "r", "t", "cm"));
        assertEquals("=SUM(A1:B2,Sheet2!C3,'My.sheet'!$A$1:$B$2,\"x;[y]\")", Sheets.excel("of:=SUM([.A1:.B2];[$Sheet2.C3];[$'My.sheet'.$A$1:.$B$2];\"x;[y]\")"));
        assertEquals("=A1*2", Sheets.excel("msoxl:=A1*2"));
    }

    static final String SHEET = "<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\"><dimension ref=\"A1:D6\"/>"
            + "<cols><col min=\"3\" max=\"3\" width=\"12\" style=\"2\" customWidth=\"1\"/></cols><sheetData>" // column C: dates
            + "<row r=\"1\" spans=\"1:4\"><c r=\"A1\" t=\"s\"><v>0</v></c><c r=\"C1\"><f>A2*2</f><v>7</v></c><c r=\"D1\" s=\"1\"><v>0.5</v></c></row>"
            + "<row r=\"2\"><c t=\"s\"><v>1</v></c><c><v>3.5</v></c></row>" // cells without addresses: A2, B2
            + "<row r=\"4\"><c r=\"A4\" s=\"2\"><v>45000</v></c><c r=\"B4\" s=\"3\" t=\"s\"><v>1</v></c></row>"
            + "<row r=\"5\"><c r=\"A5\"><f t=\"shared\" ref=\"A5:A6\" si=\"0\">B5+1</f><v>1</v></c><c r=\"B5\"><f t=\"array\" ref=\"B5:B6\">A5:A6*2</f><v>2</v></c></row>"
            + "<!-- a comment --><row r=\"6\"><c r=\"A6\"><f t=\"shared\" si=\"0\"/><v>1</v></c><c r=\"B6\"><v>2</v></c></row>"
            + "</sheetData><mergeCells count=\"1\"><mergeCell ref=\"C3:D3\"/></mergeCells><tableParts count=\"1\"><tablePart r:id=\"rId1\"/></tableParts></worksheet>";
    static byte[] book() throws IOException {
        return SheetsTest.zip("[Content_Types].xml", "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\"><Default Extension=\"xml\" ContentType=\"application/xml\"/>"
                        + "<Override PartName=\"/xl/workbook.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml\"/>"
                        + "<Override PartName=\"/xl/calcChain.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.calcChain+xml\"/></Types>",
                "xl/workbook.xml", "<workbook xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\"><sheets><sheet name=\"S\" sheetId=\"1\" r:id=\"rId1\"/></sheets>"
                        + "<definedNames><definedName name=\"x\">S!$A$1</definedName></definedNames><calcPr calcId=\"191029\"/></workbook>",
                "xl/_rels/workbook.xml.rels", "<Relationships><Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" Target=\"worksheets/sheet1.xml\"/>"
                        + "<Relationship Id=\"rId9\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/calcChain\" Target=\"calcChain.xml\"/></Relationships>",
                "xl/calcChain.xml", "<calcChain><c r=\"C1\" i=\"1\"/></calcChain>",
                "xl/sharedStrings.xml", "<sst><si><t>Item</t></si><si><t>Tea</t></si></sst>",
                "xl/styles.xml", "<styleSheet><cellXfs count=\"4\"><xf numFmtId=\"0\"/><xf numFmtId=\"10\"/><xf numFmtId=\"14\"/><xf numFmtId=\"49\"/></cellXfs></styleSheet>",
                "xl/worksheets/sheet1.xml", SHEET,
                "xl/worksheets/_rels/sheet1.xml.rels", "<Relationships><Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/table\" Target=\"../tables/table1.xml\"/></Relationships>",
                "xl/tables/table1.xml", "<table id=\"1\" name=\"T\" ref=\"A9:B12\" totalsRowCount=\"1\"><tableColumns count=\"2\"/></table>");
    }

    @Test public void excelCellsChangedAndEverythingElseKept() throws IOException {
        File f = tmp.newFile("book.xlsx");
        Files.write(f.toPath(), book());
        File dir = tmp.newFolder();
        List<Sheets.Sheet> sh;
        try (ZipFile z = new ZipFile(f)) { sh = Sheets.xlsx(z, dir, null); }
        assertEquals("xl/worksheets/sheet1.xml", sh.get(0).part);
        // what the sheet holds besides values: formulas, and the cells a change would break
        assertEquals("=A2*2", Sheets.formula(sh.get(0).file, 0, 2)); assertEquals("=B5+1", Sheets.formula(sh.get(0).file, 4, 0));
        assertEquals("", Sheets.formula(sh.get(0).file, 5, 0)); assertEquals("=A5:A6*2", Sheets.formula(sh.get(0).file, 4, 1)); assertNull(Sheets.formula(sh.get(0).file, 0, 0));
        List<String> why = new ArrayList<>(); List<int[]> locks = Sheets.locks(sh.get(0).file, why);
        assertEquals(List.of("shared", "array", "merged", "table", "table"), why);
        assertArrayEquals(new int[]{4, 0, 4, 0}, locks.get(0)); assertArrayEquals(new int[]{4, 1, 5, 1}, locks.get(1)); assertArrayEquals(new int[]{2, 3, 2, 3}, locks.get(2));
        assertArrayEquals(new int[]{8, 0, 8, 1}, locks.get(3)); assertArrayEquals(new int[]{11, 0, 11, 1}, locks.get(4));

        NavigableMap<Long, String> ed = ed(0, 0, "Name", 0, 1, "42", 0, 2, "5", 0, 3, "12.5%", 1, 0, "  <&> _x0041_ \u0001", 1, 1, "", 1, 3, "50%",
                2, 0, "new row", 2, 2, "2024-05-01", 2, 3, "", 3, 0, "2024-03-15", 3, 1, "007", 3, 2, "TRUE", 9, 2, "=SUM(A1:A4)");
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        try (ZipFile z = new ZipFile(f)) { SheetSave.xlsx(z, o, Map.of("xl/worksheets/sheet1.xml", ed), null); }
        keep("edited.xlsx", o.toByteArray());
        File g = tmp.newFile("saved.xlsx"); Files.write(g.toPath(), o.toByteArray());
        try (ZipFile z = new ZipFile(g)) {
            sh = Sheets.xlsx(z, tmp.newFolder(), null);
            assertNull(z.getEntry("xl/calcChain.xml"));
            assertFalse(Docs.utf8(Docs.entry(z, "[Content_Types].xml")).contains("calcChain"));
            assertFalse(Docs.utf8(Docs.entry(z, "xl/_rels/workbook.xml.rels")).contains("calcChain"));
            assertTrue(Docs.utf8(Docs.entry(z, "xl/_rels/workbook.xml.rels")).contains("worksheets/sheet1.xml"));
            String wb = Docs.utf8(Docs.entry(z, "xl/workbook.xml"));
            assertTrue(wb, wb.contains("<calcPr calcId=\"191029\" fullCalcOnLoad=\"1\"/>") && wb.contains("<definedName name=\"x\">S!$A$1</definedName>"));
            String x = Docs.utf8(Docs.entry(z, "xl/worksheets/sheet1.xml"));
            assertTrue(x, x.contains("<row r=\"1\"><c r=\"A1\" t=\"inlineStr\"><is><t xml:space=\"preserve\">Name</t></is></c><c r=\"B1\"><v>42</v></c><c r=\"C1\"><v>5</v></c><c r=\"D1\" s=\"1\"><v>0.125</v></c></row>"));
            assertTrue(x, x.contains("<row r=\"3\"><c r=\"A3\" t=\"inlineStr\"><is><t xml:space=\"preserve\">new row</t></is></c><c r=\"C3\" s=\"2\"><v>45413</v></c></row>")); // the column's format; D3 cleared: no cell
            assertTrue(x, x.contains("<c r=\"A4\" s=\"2\"><v>45366</v></c>") && x.contains("<c r=\"C4\" s=\"2\" t=\"b\"><v>1</v></c>") && x.contains("<row r=\"10\"><c r=\"C10\" s=\"2\"><f>SUM(A1:A4)</f></c></row>"));
            assertTrue(x, x.contains("<!-- a comment --><row r=\"6\"><c r=\"A6\"><f t=\"shared\" si=\"0\"/><v>1</v></c>")); // rows not changed: as they were
            assertTrue(x, x.startsWith("<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\"><dimension ref=\"A1:D6\"/><cols>") && x.endsWith("</worksheet>"));
            assertEquals("<table id=\"1\" name=\"T\" ref=\"A9:B12\" totalsRowCount=\"1\"><tableColumns count=\"2\"/></table>", Docs.utf8(Docs.entry(z, "xl/tables/table1.xml")));
        }
        assertEquals("1: Name|42|5|12.50%\n2:   <&> _x0041_ \u0001|||50%\n3: new row||2024-05-01\n4: 2024-03-15|007|TRUE\n5: 1|2\n6: 1|2\n10: ||=SUM(A1:A4)\n", SheetsTest.grid(SheetsTest.table(sh.get(0))));
        // read in pieces of 3 characters: the same
        StringWriter a = new StringWriter(), b = new StringWriter();
        Docs.Styles st = Docs.styles("<styleSheet><cellXfs><xf numFmtId=\"0\"/><xf numFmtId=\"10\"/><xf numFmtId=\"14\"/><xf numFmtId=\"49\"/></cellXfs></styleSheet>");
        SheetSave.sheet(new StringReader(SHEET), a, ed, st, false, null);
        SheetSave.sheet(slow(SHEET), b, ed, st, false, null);
        assertEquals(a.toString(), b.toString());
        // an empty sheet, a sheet with prefixes, rows out of order
        StringWriter c = new StringWriter();
        SheetSave.sheet(slow("<worksheet><sheetData/><pageMargins/></worksheet>"), c, ed(1, 0, "x"), st, false, null);
        assertEquals("<worksheet><sheetData><row r=\"2\"><c r=\"A2\" t=\"inlineStr\"><is><t xml:space=\"preserve\">x</t></is></c></row></sheetData><pageMargins/></worksheet>", c.toString());
        StringWriter d = new StringWriter();
        SheetSave.sheet(slow("<x:worksheet><x:sheetData><x:row><x:c><x:v>1</x:v></x:c></x:row></x:sheetData></x:worksheet>"), d, ed(0, 1, "2"), st, false, null);
        assertEquals("<x:worksheet><x:sheetData><x:row r=\"1\"><x:c r=\"A1\"><x:v>1</x:v></x:c><x:c r=\"B1\"><x:v>2</x:v></x:c></x:row></x:sheetData></x:worksheet>", d.toString());
        try { SheetSave.sheet(slow("<worksheet><sheetData><row r=\"3\"/><row r=\"2\"/></sheetData></worksheet>"), new StringWriter(), ed(0, 0, "x"), st, false, null); fail(); }
        catch (IOException e) { assertEquals("the rows of this sheet are out of order", e.getMessage()); }
        try { SheetSave.sheet(slow("<worksheet><sheetData><row r=\"1\"><c r=\"B1\"/><c r=\"A1\"/></row></sheetData></worksheet>"), new StringWriter(), ed(0, 0, "x"), st, false, null); fail(); }
        catch (IOException e) { assertEquals("the cells of this sheet are out of order", e.getMessage()); }
    }

    @Test public void savedFilesAreCheckedBeforeTheyReplaceTheOriginal() throws IOException {
        File f = tmp.newFile("c.csv"); Files.write(f.toPath(), "a,b\n1,TRUE\n".getBytes(StandardCharsets.UTF_8));
        Sheets.Table t = SheetsTest.table(new Sheets.Sheet("c", f, true, ','));
        SheetSave.verifyShown(t, ed(0, 1, "b", 1, 0, "1", 3, 3, ""), true); // a CSV file: as typed
        try { SheetSave.verifyShown(t, ed(1, 0, "1.0"), true); fail(); } catch (IOException e) { assertEquals("the saved file doesn't hold A2 as typed", e.getMessage()); }
        SheetSave.verifyShown(t, ed(1, 1, "true", 0, 0, "'a"), false); // a sheet read back: TRUE in capitals, text without its apostrophe
        try { SheetSave.verifyShown(t, ed(1, 1, "true"), true); fail(); } catch (IOException e) { assertTrue(e.getMessage().endsWith("B2 as typed")); }
        try { SheetSave.verifyShown(t, ed(5, 5, "7"), false); fail(); } catch (IOException e) { assertTrue(e.getMessage().endsWith("F6 as typed")); } // missing
        t.close();
        // an .xlsx cell read back without its format: the text, formula, or the number the typed value stands for
        String[][] ok = {{"abc", "abc"}, {"", ""}, {"1,234.50", "1234.5"}, {"007", "7"}, {"007", "007"}, {"12.5%", "0.125"}, {"12.5%", "12.5%"}, {"2024-03-15", "45366"}, {"2024-03-15", "2024-03-15"},
                {"18:30", "0.770833333333333"}, {"true", "TRUE"}, {"=A1+1", "=A1+1"}, {"'007", "007"}, {"0.1234567890123456789", "0.123456789012346"}, {"1e20", "1E+20"}, {"-0.000", "0"}};
        for (String[] x : ok) assertTrue(x[0] + " / " + x[1], SheetSave.same(x[0], x[1], false));
        String[][] bad = {{"abc", "abd"}, {"", "x"}, {"x", ""}, {"5", "6"}, {"5", ""}, {"'007", "7"}, {"12.5%", "12.5"}, {"2024-03-15", "45367"}, {"true", "1"}, {"=A1+1", "=A1+2"}, {"1.5", "1.50001"}};
        for (String[] x : bad) assertFalse(x[0] + " / " + x[1], SheetSave.same(x[0], x[1], false));
        assertTrue(SheetSave.same("1904-01-02", "1", true)); assertFalse(SheetSave.same("1904-01-02", "1", false));
        // a whole workbook: saved, then every change checked; a change that isn't in it is told
        File b = tmp.newFile("v.xlsx"); Files.write(b.toPath(), book());
        NavigableMap<Long, String> ed = ed(0, 0, "Name", 0, 1, "42", 0, 3, "12.5%", 1, 1, "", 3, 0, "2024-03-15", 3, 1, "007", 3, 2, "TRUE", 9, 2, "=SUM(A1:A4)", 2, 0, "'42", 7, 7, "1,000.5");
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        try (ZipFile z = new ZipFile(b)) { SheetSave.xlsx(z, o, Map.of("xl/worksheets/sheet1.xml", ed), null); }
        File g = tmp.newFile("w.xlsx"); Files.write(g.toPath(), o.toByteArray());
        File dir = tmp.newFolder();
        try (ZipFile z = new ZipFile(g)) {
            SheetSave.verifyXlsx(z, Map.of("xl/worksheets/sheet1.xml", ed), dir);
            assertEquals(0, dir.list().length); // nothing left behind
            for (Object[] wrong : new Object[][]{{0, 1, "43"}, {0, 0, "name"}, {5, 5, "x"}, {1, 1, "y"}, {9, 2, "=SUM(A1:A5)"}, {2, 0, "43"}}) { // (the check compares values: text "42" and the number 42 read back alike, so the writer's choice between them is tested on its own)
                NavigableMap<Long, String> other = new TreeMap<>(ed); other.put(SheetSave.key((Integer) wrong[0], (Integer) wrong[1]), (String) wrong[2]);
                try { SheetSave.verifyXlsx(z, Map.of("xl/worksheets/sheet1.xml", other), dir); fail(String.valueOf(wrong[2])); }
                catch (IOException e) { assertEquals("the saved file doesn't hold " + Sheets.colName((Integer) wrong[1]) + ((Integer) wrong[0] + 1) + " as typed", e.getMessage()); }
            }
            try { SheetSave.verifyXlsx(z, Map.of("xl/worksheets/none.xml", ed), dir); fail(); } catch (IOException e) { assertEquals("the saved file has no sheet xl/worksheets/none.xml", e.getMessage()); }
        }
        // a UTF-16 CSV file is saved as UTF-16 again, with its byte order mark
        File u = tmp.newFile("u.csv"); Files.write(u.toPath(), "é,1\n".getBytes(StandardCharsets.UTF_8));
        File le = tmp.newFile("le.csv"), be = tmp.newFile("be.csv");
        SheetActivity.transcode(u, le, StandardCharsets.UTF_16LE); SheetActivity.transcode(u, be, StandardCharsets.UTF_16BE);
        assertArrayEquals(new byte[]{(byte) 0xFF, (byte) 0xFE, (byte) 0xE9, 0, ',', 0, '1', 0, '\n', 0}, Files.readAllBytes(le.toPath()));
        assertArrayEquals(new byte[]{(byte) 0xFE, (byte) 0xFF, 0, (byte) 0xE9, 0, ',', 0, '1', 0, '\n'}, Files.readAllBytes(be.toPath()));
    }

    @Test public void typedValuesTheEditorAndTheSaverAgreeOn() throws IOException {
        // text that looks like a number; numbers a spreadsheet can't hold
        assertEquals('s', SheetSave.kind("'007")); assertEquals("007", SheetSave.text("'007")); assertEquals('s', SheetSave.kind("'")); assertEquals("'", SheetSave.text("'")); assertEquals("a'b", SheetSave.text("a'b"));
        assertEquals('n', SheetSave.kind("1e308")); assertEquals('s', SheetSave.kind("1e999")); assertEquals('s', SheetSave.kind("1e-999")); assertEquals('n', SheetSave.kind("0e999"));
        assertEquals('s', SheetSave.kind("1" + "0".repeat(400))); assertEquals('s', SheetSave.kind("1" + "0".repeat(400) + "%")); assertEquals('p', SheetSave.kind("150%"));
        // a space or a line break typed after a value doesn't make text of it; text keeps its spaces, and a CSV value all it has
        assertEquals("42", SheetSave.typed(" 42 ", false)); assertEquals("12.5%", SheetSave.typed("12.5% ", false)); assertEquals("2024-03-15", SheetSave.typed("2024-03-15\n", false)); assertEquals("TRUE", SheetSave.typed("TRUE ", false));
        assertEquals(" 42 ", SheetSave.typed(" 42 ", true)); assertEquals("abc ", SheetSave.typed("abc \r\n", false)); assertEquals("'007 ", SheetSave.typed("'007 ", false)); assertEquals(" =A1", SheetSave.typed(" =A1", false));
        assertEquals("a\nb", SheetSave.typed("\na\r\nb\r", false)); assertEquals("   ", SheetSave.typed("   ", false)); assertEquals("", SheetSave.typed("\n", false));
        // which spellings are numbers, dates and times (the decimal sign is a dot; other spellings stay text)
        for (String n : new String[]{"1234.5", "1,234.5", "-7", "1e3", ".5", "5.", "+3", "007"}) assertEquals(n, 'n', SheetSave.kind(n));
        for (String t : new String[]{"1,5", "1.234,5", "$5", "5 €", "1 000", "(5)", "15/03/2024", "3/15/24", "6:30 PM", "10000:00", "12,5%", "NaN", "Infinity", "0x10"}) assertEquals(t, 's', SheetSave.kind(t));
        assertEquals('d', SheetSave.kind("2024-03-15")); assertEquals('d', SheetSave.kind("2024-03-15 18:30")); assertEquals('t', SheetSave.kind("18:30")); assertEquals('t', SheetSave.kind("18:30:05")); assertEquals('t', SheetSave.kind("36:00")); assertEquals('b', SheetSave.kind("true"));
        // formulas Excel would ask to repair are not saved
        for (String f : new String[]{"=SUM(A1:A3)", "=1", "=\"a\"\"b\"&A1", "='My sheet'!A1", "={1,2;3,4}", "=IF(A1>0,\"(\",\")\")", "=A1%", "=-A1", "='It''s'!B2*2"}) assertNull(f, SheetSave.formulaProblem(f));
        assertEquals("a bracket is not closed", SheetSave.formulaProblem("=SUM(A1:A3")); assertEquals("a bracket is closed that was not opened", SheetSave.formulaProblem("=A1)"));
        assertEquals("a quote (\") is not closed", SheetSave.formulaProblem("=\"abc")); assertEquals("a quote (') is not closed", SheetSave.formulaProblem("='My sheet!A1"));
        assertEquals("it ends in “+”", SheetSave.formulaProblem("=A1+ ")); assertEquals("it is empty", SheetSave.formulaProblem("= ")); assertEquals("a bracket is not closed", SheetSave.formulaProblem("=SUM(")); assertEquals("it ends in “,”", SheetSave.formulaProblem("=A1,"));
        // what to type to get a formatted number again: as a spreadsheet's entry line shows it
        assertEquals("1234.5", Docs.rawNumber("1234.5", NumFmt.percent("#,##0.00 \"€\""))); assertEquals("7.25%", Docs.rawNumber("0.0725", NumFmt.percent("0.00%"))); assertEquals("12.5", Docs.rawNumber("12.5", NumFmt.percent("0.0\"%\"")));
        assertEquals("1E+20", Docs.rawNumber("1E+20", false)); assertEquals("0.3", Docs.rawNumber("0.30000000000000004", false)); assertNull(Docs.rawNumber("abc", false)); assertNull(Docs.rawNumber(null, false));
        assertEquals("1E+298", Docs.rawNumber("1E+298", true)); // (a percentage of 300 digits: the number itself)
        assertTrue(NumFmt.percent("0%") && NumFmt.percent("0.00%") && NumFmt.percent("0%;[Red]-0%"));
        assertFalse(NumFmt.percent("0.0\"%\"") || NumFmt.percent("General") || NumFmt.percent("#,##0.00") || NumFmt.percent(null) || NumFmt.percent("\"%\"") || NumFmt.percent("m/d/yyyy"));
        // each of them, typed back, is the number it was
        for (String[] x : new String[][]{{"1234.5", "#,##0.00 \"€\""}, {"0.0725", "0.00%"}, {"-0.5", "0%"}, {"1E+20", "#,##0"}, {"12.5", "0.0\"%\""}}) {
            String raw = Docs.rawNumber(x[0], NumFmt.percent(x[1]));
            String back = SheetSave.kind(raw) == 'p' && NumFmt.percent(x[1]) ? SheetSave.percent(raw) : SheetSave.number(raw);
            assertEquals(x[0] + " in " + x[1], 0, new java.math.BigDecimal(back).compareTo(new java.math.BigDecimal(x[0])));
        }
        // an .xlsx sheet: the numbers its formats show another way are kept to type again; a percentage typed is one only where the format is
        File f = tmp.newFile("r.xlsx"); Files.write(f.toPath(), book());
        List<Sheets.Sheet> sh; try (ZipFile z = new ZipFile(f)) { sh = Sheets.xlsx(z, tmp.newFolder(), null); }
        assertEquals("50%", Sheets.raw(sh.get(0).file, 0, 3)); assertNull(Sheets.raw(sh.get(0).file, 0, 2)); assertNull(Sheets.raw(sh.get(0).file, 3, 0)); assertNull(Sheets.raw(sh.get(0).file, 3, 1));
        Docs.Styles st = Docs.styles("<styleSheet><numFmts><numFmt numFmtId=\"164\" formatCode=\"0.0&quot;%&quot;\"/></numFmts><cellXfs><xf numFmtId=\"0\"/><xf numFmtId=\"10\"/><xf numFmtId=\"164\"/></cellXfs></styleSheet>");
        assertEquals("<c r=\"A1\" s=\"1\"><v>0.125</v></c>", SheetSave.cell("", 0, 0, " r=\"A1\" s=\"1\"", "12.5%", st, false));
        assertEquals("<c r=\"A1\" s=\"2\" t=\"inlineStr\"><is><t xml:space=\"preserve\">12.5%</t></is></c>", SheetSave.cell("", 0, 0, " r=\"A1\" s=\"2\"", "12.5%", st, false)); // "%" in quotes is only text
        assertEquals("<c r=\"A1\" t=\"inlineStr\"><is><t xml:space=\"preserve\">007</t></is></c>", SheetSave.cell("", 0, 0, null, "'007", st, false));
        assertEquals("<c r=\"A1\" t=\"inlineStr\"><is><t xml:space=\"preserve\">1e999</t></is></c>", SheetSave.cell("", 0, 0, null, "1e999", st, false));
    }

    @Test public void formulasExcelCouldNotReadAreNotSaved() {
        for (String f : new String[]{"=A1<=B1", "=A1>=B1", "=A1<>\"x\"", "=-A1*-2", "=2^-1", "=IF(A1=1,,2)", "=IF(A1=1,)", "=SUM(A1:A3,B1:INDEX(B:B,3))", "={1,2;3,4}*2", "=SUM({1;2})", "=A1%*2", "=1--1", "=@A1", "=A1#",
                "=Table1[[#This Row],[It's; (a]]", "=SUM(Table1[Price ($)])", "=[1]Sheet1!A1+1", "=Table1['#a'[b]", "=#REF!+1", "=IFERROR(1/0,\"a;b\")", "='a;b'!A1", "=Sheet1:Sheet3!A1"}) assertNull(f, SheetSave.formulaProblem(f));
        assertEquals("put a comma between the parts, not “;”", SheetSave.formulaProblem("=SUM(A1;A2)")); // as typed where a comma is the decimal sign
        for (String f : new String[]{"=1+*2", "=*2", "==A1", "=A1==B1", "=A1=>B1", "=SUM(*2)", "=SUM(1,/2)", "=(1+=2)"}) assertTrue(f, SheetSave.formulaProblem(f).startsWith("there is nothing before"));
        for (String f : new String[]{"=(1+)", "=SUM(1*,2)", "=IF(A1=,1,2)"}) assertTrue(f, SheetSave.formulaProblem(f).startsWith("there is nothing after"));
        assertEquals("it ends in “:”", SheetSave.formulaProblem("=A1:")); assertEquals("a bracket is not closed", SheetSave.formulaProblem("=Table1[a"));
        assertNull(SheetSave.formulaProblem("=" + "1+".repeat(4095) + "1")); assertEquals("it is longer than 8,192 characters", SheetSave.formulaProblem("=" + "1+".repeat(4096) + "1"));
    }
    @Test public void newerFunctionsAreStoredUnderTheNamesExcelReads() throws IOException {
        String[][] f = {{"IFS(A1>2,\"IFS(\",TRUE,'IFS('!A1)", "_xlfn.IFS(A1>2,\"IFS(\",TRUE,'IFS('!A1)"}, {"SUM(FILTER(A1:A3,A1:A3>1),STDEV.S(A1:A3))", "SUM(_xlfn._xlws.FILTER(A1:A3,A1:A3>1),_xlfn.STDEV.S(A1:A3))"},
                {"SORT(T1[IFS(])", "_xlfn._xlws.SORT(T1[IFS(])"}, {"MYIFS(1)+IFS+A.IFS(1)+IFERROR(1,2)+SUM(A1:B2)", "MYIFS(1)+IFS+A.IFS(1)+IFERROR(1,2)+SUM(A1:B2)"},
                {"_xlfn.LET(_xlpm.x,1,_xlpm.x)", "_xlfn.LET(_xlpm.x,1,_xlpm.x)"}, {"\"open", "\"open"}, {"T1[open", "T1[open"}, {"", ""}};
        for (String[] x : f) { assertEquals(x[1], SheetSave.functions(x[0], false)); assertEquals(x[0], SheetSave.functions(x[1], true)); assertEquals(x[1], SheetSave.functions(x[1], false)); }
        assertEquals("_xlfn.TEXTJOIN(\"-\",TRUE,a)", SheetSave.functions("textjoin(\"-\",TRUE,a)", false));
        // an OpenDocument file: shown by Excel's names, saved the Excel way
        String[][] of = {{"of:=COM.MICROSOFT.IFS([.A1]>2;\"a;b\";TRUE();0)", "=IFS(A1>2,\"a;b\",TRUE(),0)"}, {"of:=FDIST(1;2;3;1)+LEGACY.FDIST(1;2;3)", "=F.DIST(1,2,3,1)+FDIST(1,2,3)"}, {"of:=CEILING([.A1];5)+COM.MICROSOFT.CEILING(1;2)", "=CEILING.MATH(A1,5)+CEILING(1,2)"},
                {"of:=SKEWP([.A1:.A3])*1.5E+3+total", "=SKEW.P(A1:A3)*1.5E+3+total"}, {"msoxl:=_xlfn.STDEV.S(A1:A3)", "=STDEV.S(A1:A3)"}, {"of:=ORG.LIBREOFFICE.REGEX([.A1];\"a\")", null}, {"of:=B(1;2;3)", null}, {"of:=IMTAN(1)", null}, {"of:=IMSUM(1;2)", "=IMSUM(1,2)"}, {"of:=COM.MICROSOFT.SOMETHING(1)", null}, {"of:=SUM([.B1];2)", "=SUM(B1,2)"}};
        for (String[] x : of) assertEquals(x[0], x[1], Sheets.excel(x[0]));
        String flat = "<office:document xmlns:office=\"o\"><office:body><office:spreadsheet><table:table table:name=\"S\"><table:table-row><table:table-cell/></table:table-row><calcext:conditional-formats/></table:table></office:spreadsheet></office:body></office:document>";
        NavigableMap<Long, String> of1 = ed(0, 0, "=ifs(1>2,1,TRUE,2)", 3, 1, "=SUM(1,\"2\")"); StringWriter sw = new StringWriter();
        SheetSave.ods(new StringReader(flat), sw, Map.of(0, of1), null);
        assertTrue(sw.toString(), sw.toString().contains("\"msoxl:=_xlfn.IFS(1&gt;2,1,TRUE,2)\"") && sw.toString().contains("\"msoxl:=SUM(1,&quot;2&quot;)\"") && sw.toString().contains("</table:table-row><calcext:conditional-formats/></table:table>"));
        try (Sheets.Table t = Sheets.Table.open(Sheets.ods(new StringReader(sw.toString()), tmp.newFolder(), null).get(0))) { t.index(null); assertEquals("=IFS(1>2,1,TRUE,2)", t.cell(0, 0)); SheetSave.verifyShown(t, of1, false); }
        // typed, saved, read back and checked; and shown again as it was typed
        File src = tmp.newFile("src.xlsx"), out = tmp.newFile("fx.xlsx"); Files.write(src.toPath(), book());
        NavigableMap<Long, String> ed = ed(0, 0, "=ifs(1>2,\"a\",TRUE,\"b\")", 1, 1, "=CONCAT(A1:A3)&\"CONCAT(\"", 9, 0, "=_xlfn.MAXIFS(A1:A3,A1:A3,1)", 9, 1, "=SUM(1,2)");
        try (ZipFile z = new ZipFile(src); FileOutputStream o = new FileOutputStream(out)) { SheetSave.xlsx(z, o, Map.of("xl/worksheets/sheet1.xml", ed), null); }
        try (ZipFile z = new ZipFile(out)) {
            String x = Docs.utf8(Docs.entry(z, "xl/worksheets/sheet1.xml"));
            assertTrue(x, x.contains("<f>_xlfn.IFS(1&gt;2,\"a\",TRUE,\"b\")</f>") && x.contains("<f>_xlfn.CONCAT(A1:A3)&amp;\"CONCAT(\"</f>") && x.contains("<f>_xlfn.MAXIFS(") && x.contains("<f>SUM(1,2)</f>"));
            SheetSave.verifyXlsx(z, Map.of("xl/worksheets/sheet1.xml", ed), tmp.newFolder());
            List<Sheets.Sheet> l = Sheets.xlsx(z, tmp.newFolder(), null);
            keep("fx.xlsx", Files.readAllBytes(out.toPath()));
            assertEquals("=IFS(1>2,\"a\",TRUE,\"b\")", Sheets.formula(l.get(0).file, 0, 0)); assertEquals("=MAXIFS(A1:A3,A1:A3,1)", Sheets.formula(l.get(0).file, 9, 0));
        }
    }

    @Test public void openDocumentValuesToTypeAgainAndFormulasThatCantBeShown() throws IOException {
        String cells = "<table:table-cell office:value-type=\"currency\" office:currency=\"EUR\" office:value=\"3.5\"><text:p>3.50 €</text:p></table:table-cell>"
                + "<table:table-cell office:value-type=\"percentage\" office:value=\"0.125\"><text:p>12.50%</text:p></table:table-cell>"
                + "<table:table-cell office:value-type=\"date\" office:date-value=\"2024-03-15\"><text:p>03/15/24</text:p></table:table-cell>"
                + "<table:table-cell office:value-type=\"date\" office:date-value=\"2024-03-15T18:30:00\"><text:p>03/15/24 06:30 PM</text:p></table:table-cell>"
                + "<table:table-cell office:value-type=\"time\" office:time-value=\"PT18H30M05S\"><text:p>06:30:05 PM</text:p></table:table-cell>"
                + "<table:table-cell office:value-type=\"boolean\" office:boolean-value=\"true\"><text:p>WAHR</text:p></table:table-cell>"
                + "<table:table-cell office:value-type=\"float\" office:value=\"42\"><text:p>42</text:p></table:table-cell>"
                + "<table:table-cell office:value-type=\"string\"><text:p>5 days</text:p></table:table-cell>"
                + "<table:table-cell office:value-type=\"time\" office:time-value=\"PT36H00M00S\"><text:p>36:00:00</text:p></table:table-cell>"
                + "<table:table-cell table:formula=\"of:={1;2|3;4}\" office:value-type=\"float\" office:value=\"1\"><text:p>1</text:p></table:table-cell>"
                + "<table:table-cell table:formula=\"of:=COM.MICROSOFT.CONCAT([.A1];[.B1])\" office:value-type=\"string\"><text:p>x</text:p></table:table-cell>"
                + "<table:table-cell table:formula=\"of:=[.A1]*2\" office:value-type=\"float\" office:value=\"7\"><text:p>7.00</text:p></table:table-cell>";
        String content = "<office:document-content><office:body><office:spreadsheet><table:table table:name=\"T\"><table:table-row>" + cells + "</table:table-row></table:table></office:spreadsheet></office:body></office:document-content>";
        Sheets.Sheet s = Sheets.ods(new StringReader(content), tmp.newFolder(), null).get(0);
        assertEquals("1: 3.50 €|12.50%|03/15/24|03/15/24 06:30 PM|06:30:05 PM|WAHR|42|5 days|36:00:00|1|x|7.00\n", SheetsTest.grid(SheetsTest.table(s))); // shown as the file shows them
        String[] raw = {"3.5", "12.5%", "2024-03-15", "2024-03-15 18:30", "18:30:05", "TRUE", null, null, "36:00", null, null, "7"};
        for (int c = 0; c < raw.length; c++) assertEquals("column " + c, raw[c], Sheets.raw(s.file, 0, c));
        assertEquals(Sheets.UNSHOWN, Sheets.formula(s.file, 0, 9)); assertEquals("=CONCAT(A1,B1)", Sheets.formula(s.file, 0, 10)); assertEquals("=A1*2", Sheets.formula(s.file, 0, 11)); assertNull(Sheets.formula(s.file, 0, 0));
        for (int c = 0; c < raw.length; c++) if (raw[c] != null) assertTrue(raw[c], SheetSave.kind(raw[c]) != 's'); // each is typed back as what it is
        for (String f : new String[]{"of:=[.A1]![.B1]", "of:=[.A1]~[.B1]", "of:=['file:///x.ods'#$Sheet1.A1]", "of:=SUM([.A1", "of:=ORG.OPENOFFICE.EASTERSUNDAY(2024)", "of:=#REF!", "plain text"}) assertNull(f, Sheets.excel(f));
        assertEquals("=IF(A1>0,\"{~!#}\",B2)", Sheets.excel("of:=IF([.A1]>0;\"{~!#}\";[.B2])")); // inside text they are text
        // a row the file holds once and repeats: each of its rows has the value to type and the formula; the rows after it their own
        String rep = "<table:table-row><table:table-cell office:value-type=\"float\" office:value=\"1\"><text:p>1</text:p></table:table-cell></table:table-row>"
                + "<table:table-row table:number-rows-repeated=\"3\"><table:table-cell office:value-type=\"currency\" office:currency=\"EUR\" office:value=\"0\"><text:p>0.00 €</text:p></table:table-cell>"
                + "<table:table-cell table:formula=\"of:=[.$A$1]*2\" office:value-type=\"float\" office:value=\"2\"><text:p>2.00</text:p></table:table-cell></table:table-row>"
                + "<table:table-row><table:table-cell office:value-type=\"float\" office:value=\"2.5\"><text:p>2.50</text:p></table:table-cell><table:table-cell office:value-type=\"string\"><text:p>x</text:p></table:table-cell></table:table-row>";
        Sheets.Sheet t = Sheets.ods(new StringReader(content.replace("<table:table-row>" + cells + "</table:table-row>", rep)), tmp.newFolder(), null).get(0);
        assertEquals("1: 1\n2: 0.00 €|2.00\n3: 0.00 €|2.00\n4: 0.00 €|2.00\n5: 2.50|x\n", SheetsTest.grid(SheetsTest.table(t)));
        for (int r = 1; r <= 3; r++) { assertEquals("row " + r, "0", Sheets.raw(t.file, r, 0)); assertEquals("2", Sheets.raw(t.file, r, 1)); assertEquals("=$A$1*2", Sheets.formula(t.file, r, 1)); assertNull(Sheets.formula(t.file, r, 0)); }
        assertNull(Sheets.raw(t.file, 0, 0)); assertNull(Sheets.formula(t.file, 0, 1)); assertEquals("2.5", Sheets.raw(t.file, 4, 0)); assertNull(Sheets.raw(t.file, 4, 1)); assertNull(Sheets.formula(t.file, 4, 1)); assertNull(Sheets.raw(t.file, 5, 0));
        // an amount of money stays one when a plain number is typed; the rest of the cell as before
        assertEquals("<table:table-cell table:style-name=\"ce1\" office:value-type=\"currency\" office:currency=\"EUR\" office:value=\"4\"><text:p>4.00</text:p></table:table-cell>",
                SheetSave.odsCell(" table:style-name=\"ce1\" office:value-type=\"currency\" office:currency=\"EUR\" office:value=\"3.5\"", "<text:p>3.50 €</text:p>", "4.00"));
        assertEquals("<table:table-cell office:value-type=\"string\"><text:p>007</text:p></table:table-cell>", SheetSave.odsCell("", null, "'007"));
    }

    /** Random sheets and random changes: what is saved reads back as the sheet with the changes, for every format. */
    @Test(timeout = 120000) public void randomSheetsSaveExactly() throws IOException {
        java.util.Random rnd = new java.util.Random(42);
        Docs.Styles st = Docs.styles("<styleSheet><cellXfs><xf numFmtId=\"0\"/><xf numFmtId=\"0\"/></cellXfs></styleSheet>");
        for (int round = 0; round < 300; round++) {
            // an .xlsx sheet: rows and cells with and without addresses, gaps, styled empty cells
            StringBuilder x = new StringBuilder("<worksheet><sheetData>");
            int r = -1;
            for (int i = rnd.nextInt(6); i > 0; i--) {
                r += 1 + rnd.nextInt(3); boolean addr = rnd.nextBoolean() || r > 0 && rnd.nextInt(3) == 0;
                x.append("<row").append(addr || i == 0 ? " r=\"" + (r + 1) + "\"" : "").append(">");
                int c = -1;
                for (int j = rnd.nextInt(5); j > 0; j--) {
                    c += 1 + rnd.nextInt(2);
                    x.append("<c r=\"").append(Sheets.colName(c)).append(r + 1).append('"').append(rnd.nextInt(4) == 0 ? " s=\"1\"" : "");
                    x.append(rnd.nextInt(5) == 0 ? "/>" : " t=\"inlineStr\"><is><t>v" + rnd.nextInt(100) + "</t></is></c>");
                }
                x.append("</row>");
            }
            String sheet = x.append("</sheetData></worksheet>").toString();
            NavigableMap<Long, String> ed = new TreeMap<>();
            for (int k = rnd.nextInt(6); k >= 0; k--) ed.put(SheetSave.key(rnd.nextInt(12), rnd.nextInt(8)), rnd.nextInt(4) == 0 ? "" : "w" + rnd.nextInt(1000) + (rnd.nextBoolean() ? " x  y" : ""));
            StringWriter w = new StringWriter();
            SheetSave.sheet(slow(sheet), w, ed, st, false, null);
            assertEquals(sheet, grid(sheet, null, ed), grid(w.toString(), null, null));
            // an OpenDocument table: repeated rows and cells split anywhere
            StringBuilder o = new StringBuilder("<office:document-content><office:body><office:spreadsheet><table:table table:name=\"T\">");
            for (int i = rnd.nextInt(5); i > 0; i--) {
                o.append("<table:table-row").append(rnd.nextBoolean() ? " table:number-rows-repeated=\"" + (1 + rnd.nextInt(4)) + "\"" : "").append(">");
                for (int j = 1 + rnd.nextInt(4); j > 0; j--) {
                    String rep = rnd.nextBoolean() ? " table:number-columns-repeated=\"" + (1 + rnd.nextInt(4)) + "\"" : "";
                    o.append(rnd.nextInt(3) == 0 ? "<table:table-cell" + rep + "/>" : "<table:table-cell" + rep + " office:value-type=\"string\"><text:p>o" + rnd.nextInt(100) + "</text:p></table:table-cell>");
                }
                o.append("</table:table-row>");
            }
            String ods = o.append("</table:table></office:spreadsheet></office:body></office:document-content>").toString();
            StringWriter ow = new StringWriter();
            SheetSave.ods(slow(ods), ow, Map.of(0, ed), null);
            assertEquals(ods, grid(null, ods, ed), grid(null, ow.toString(), null));
            // a CSV file: quotes, separators and line breaks in the values
            StringBuilder csv = new StringBuilder();
            for (int i = rnd.nextInt(5); i > 0; i--) { for (int j = rnd.nextInt(4); j > 0; j--) csv.append(j < 3 ? "," : "").append(rnd.nextBoolean() ? "\"q,\"\"" + i + "\n\"" : "p" + j); csv.append(rnd.nextBoolean() ? "\r\n" : "\n"); }
            if (rnd.nextBoolean() && csv.length() > 0) csv.setLength(csv.length() - 1); // no line break at the end
            NavigableMap<Long, String> ced = new TreeMap<>();
            for (Map.Entry<Long, String> e : ed.entrySet()) ced.put(e.getKey(), e.getValue().isEmpty() ? "" : e.getValue() + (rnd.nextBoolean() ? ",\"\n" : ""));
            File f = tmp.newFile("r" + round + ".csv"); Files.write(f.toPath(), csv.toString().getBytes(StandardCharsets.UTF_8));
            ByteArrayOutputStream co = new ByteArrayOutputStream();
            SheetSave.csv(f, 0, StandardCharsets.UTF_8, ',', ced, co, null);
            File g = tmp.newFile("s" + round + ".csv"); Files.write(g.toPath(), co.toByteArray());
            assertEquals(csv.toString(), csvGrid(SheetsTest.table(new Sheets.Sheet("a", f, true, ',')), ced), csvGrid(SheetsTest.table(new Sheets.Sheet("b", g, true, ',')), null));
        }
    }
    /** A sheet (xlsx XML, or OpenDocument XML) read, with ed's changes over it: its cells, row by row, as "row:col=value" (empty cells left out). */
    String grid(String xlsx, String ods, NavigableMap<Long, String> ed) throws IOException {
        File dir = tmp.newFolder();
        Sheets.Table t;
        if (xlsx != null) {
            File cells = new File(dir, "s.cells");
            try (Sheets.CellWriter w = new Sheets.CellWriter(cells)) { Sheets.xlsxRows(xlsx, w, new int[]{-1}, List.of(), Docs.Styles.NONE, false, null); }
            t = SheetsTest.table(new Sheets.Sheet("s", cells, false, '\t'));
        } else t = SheetsTest.table(Sheets.ods(new StringReader(ods), dir, null).get(0));
        return csvGrid(t, ed);
    }
    static String csvGrid(Sheets.Table t, NavigableMap<Long, String> ed) {
        TreeMap<Long, String> all = new TreeMap<>();
        for (int r = 0; r < t.rows(); r++) { String[] row = t.row(r); for (int c = 0; c < row.length; c++) if (!row[c].isEmpty()) all.put(SheetSave.key(r, c), row[c]); }
        if (ed != null) for (Map.Entry<Long, String> e : ed.entrySet()) if (e.getValue().isEmpty()) all.remove(e.getKey()); else all.put(e.getKey(), e.getValue());
        StringBuilder b = new StringBuilder();
        for (Map.Entry<Long, String> e : all.entrySet()) b.append(SheetSave.row(e.getKey())).append(':').append(SheetSave.col(e.getKey())).append('=').append(e.getValue()).append('\n');
        return b.toString();
    }

    /** Changed headings of a table are its columns' new names too (else Excel calls the file damaged): always text, never empty or twice. */
    @Test public void tableHeadings() throws IOException {
        String ns = "xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\"", cols = "";
        String[] old = {"Name", "Price", "Used", "Left", "Tax", "Sum"};
        StringBuilder row = new StringBuilder();
        for (int i = 0; i < old.length; i++) {
            cols += "<tableColumn id=\"" + (i + 1) + "\" uniqueName=\"u" + i + "\" name=\"" + old[i] + "\"/>";
            row.append("<c r=\"").append((char) ('B' + i)).append("3\" t=\"inlineStr\"><is><t>").append(old[i]).append("</t></is></c>");
        }
        File f = tmp.newFile(), b = tmp.newFile();
        try (java.util.zip.ZipOutputStream o = new java.util.zip.ZipOutputStream(new FileOutputStream(f))) {
            String[][] parts = {{"xl/workbook.xml", "<workbook " + ns + "><sheets><sheet name=\"S\" sheetId=\"1\"/></sheets></workbook>"},
                {"xl/worksheets/sheet1.xml", "<worksheet " + ns + "><sheetData><row r=\"3\">" + row + "</row><row r=\"4\"><c r=\"H4\"><f>SUM(T[Used])</f></c></row></sheetData></worksheet>"},
                {"xl/worksheets/_rels/sheet1.xml.rels", "<Relationships><Relationship Id=\"r1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/table\" Target=\"../tables/table1.xml\"/></Relationships>"},
                {"xl/tables/table1.xml", "<table " + ns + " id=\"1\" name=\"T\" displayName=\"T\" ref=\"B3:G9\"><tableColumns count=\"6\">" + cols + "</tableColumns></table>"}};
            for (String[] p : parts) { o.putNextEntry(new java.util.zip.ZipEntry(p[0])); o.write(p[1].getBytes(StandardCharsets.UTF_8)); }
        }
        // swapped names, a number, nothing, one there already, a line break and signs; and a cell outside of the headings
        NavigableMap<Long, String> ed = ed(2, 1, "Price", 2, 2, "Name", 2, 4, "12", 2, 5, "", 2, 6, "price", 4, 1, "7", 2, 0, "9");
        Map<String, NavigableMap<Long, String>> all = Map.of("xl/worksheets/sheet1.xml", ed);
        try (ZipFile z = new ZipFile(f); FileOutputStream o = new FileOutputStream(b)) { SheetSave.xlsx(z, o, all, null); }
        try (ZipFile z = new ZipFile(b)) {
            SheetSave.verifyXlsx(z, all, tmp.newFolder());
            assertEquals("<table " + ns + " id=\"1\" name=\"T\" displayName=\"T\" ref=\"B3:G9\"><tableColumns count=\"6\"><tableColumn id=\"1\" uniqueName=\"u0\" name=\"Price\"/><tableColumn id=\"2\" uniqueName=\"u1\" name=\"Name\"/>"
                + "<tableColumn id=\"3\" uniqueName=\"u2\" name=\"Used\"/><tableColumn id=\"4\" uniqueName=\"u3\" name=\"12\"/><tableColumn id=\"5\" uniqueName=\"u4\" name=\"Column5\"/><tableColumn id=\"6\" uniqueName=\"u5\" name=\"price2\"/></tableColumns></table>",
                Docs.utf8(Docs.entry(z, "xl/tables/table1.xml")));
        }
        assertEquals("'12", ed.get(SheetSave.key(2, 4))); assertEquals("Column5", ed.get(SheetSave.key(2, 5))); assertEquals("price2", ed.get(SheetSave.key(2, 6)));
        assertEquals("7", ed.get(SheetSave.key(4, 1))); assertEquals("9", ed.get(SheetSave.key(2, 0)));
        try (ZipFile z = new ZipFile(f)) {
            Map<String, NavigableMap<Long, String>> signs = Map.of("xl/worksheets/sheet1.xml", ed(2, 1, "a \"$1\"\n<b>"));
            assertTrue(SheetSave.headings(z, signs).get("xl/tables/table1.xml").contains(" name=\"a &quot;$1&quot;_x000a_&lt;b&gt;\"/>"));
            try { SheetSave.headings(z, Map.of("xl/worksheets/sheet1.xml", ed(2, 3, "Taken"))); fail("a heading a formula uses was renamed"); }
            catch (IOException e) { assertEquals("formulas use the table heading \"Used\" (D3) by its name, so it can't be changed here", e.getMessage()); }
        }
    }

    /** Files made by other programs (in SHEETSAVE_IN, when set) saved with the same changes into SHEETSAVE_OUT, to be checked with LibreOffice and openpyxl. */
    @Test public void externalFiles() throws IOException {
        String in = System.getenv("SHEETSAVE_IN"), out = System.getenv("SHEETSAVE_OUT");
        if (in == null || out == null) return;
        File[] files = new File(in).listFiles();
        for (File f : files == null ? new File[0] : files) {
            NavigableMap<Long, String> ed = ed(0, 0, "Changed <&>", 1, 1, "123.25", 2, 5, "new cell", 40, 0, "past the end", 41, 2, "=1+2", 3, 3, "");
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            String n = f.getName();
            if (n.endsWith(".xlsx")) try (ZipFile z = new ZipFile(f)) { List<Sheets.Sheet> sh = Sheets.xlsx(z, tmp.newFolder(), null); SheetSave.xlsx(z, o, Map.of(sh.get(0).part, ed), null); }
            else if (n.endsWith(".ods")) try (ZipFile z = new ZipFile(f)) { SheetSave.ods(z, o, Map.of(0, ed), null); }
            else if (n.endsWith(".csv")) SheetSave.csv(f, 0, StandardCharsets.UTF_8, ',', ed, o, null);
            else continue;
            try (FileOutputStream w = new FileOutputStream(new File(out, n))) { w.write(o.toByteArray()); }
        }
    }

    static final String CONTENT = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<office:document-content xmlns:office=\"urn:oasis:names:tc:opendocument:xmlns:office:1.0\" "
            + "xmlns:table=\"urn:oasis:names:tc:opendocument:xmlns:table:1.0\" xmlns:text=\"urn:oasis:names:tc:opendocument:xmlns:text:1.0\" office:version=\"1.2\"><office:body><office:spreadsheet>"
            + "<table:table table:name=\"A\"><table:table-column table:number-columns-repeated=\"6\"/>"
            + "<table:table-row table:number-rows-repeated=\"2\"><table:table-cell table:number-columns-repeated=\"3\" office:value-type=\"string\"><text:p>x</text:p></table:table-cell></table:table-row>"
            + "<table:table-row><table:table-cell table:style-name=\"ce1\" office:value-type=\"float\" office:value=\"1\" table:number-columns-spanned=\"2\"><text:p>1</text:p><office:annotation><text:p>note</text:p></office:annotation></table:table-cell>"
            + "<table:covered-table-cell/><table:table-cell table:number-columns-repeated=\"1022\"/></table:table-row>"
            + "<table:table-row table:number-rows-repeated=\"1048573\"><table:table-cell table:number-columns-repeated=\"1024\"/></table:table-row></table:table>"
            + "<table:table table:name=\"B\" table:protected=\"true\"><table:table-row><table:table-cell office:value-type=\"string\"><text:p>locked</text:p></table:table-cell></table:table-row></table:table>"
            + "<table:table table:name=\"C\"><table:table-row><table:table-cell table:formula=\"of:=SUM([.A1:.A3];[$A.B2])\" office:value-type=\"float\" office:value=\"6\"><text:p>6</text:p></table:table-cell></table:table-row>"
            + "<table:named-expressions/></table:table></office:spreadsheet></office:body></office:document-content>";

    @Test public void openDocumentCellsChangedAndRepeatsSplit() throws IOException {
        List<Sheets.Sheet> sh = Sheets.ods(new StringReader(CONTENT), tmp.newFolder(), null);
        assertEquals("0", sh.get(0).part); assertEquals("2", sh.get(2).part);
        List<String> why = new ArrayList<>();
        assertArrayEquals(new int[]{2, 1, 2, 1}, Sheets.locks(sh.get(0).file, why).get(0)); assertEquals("merged", why.get(0));
        why.clear(); assertArrayEquals(new int[]{0, 0, Sheets.ALL, Sheets.ALL}, Sheets.locks(sh.get(1).file, why).get(0)); assertEquals("protected", why.get(0));
        assertEquals("=SUM(A1:A3,A!B2)", Sheets.formula(sh.get(2).file, 0, 0));
        Map<Integer, NavigableMap<Long, String>> ed = Map.of(0, ed(1, 1, "y", 2, 0, "2", 5, 4, "hello  world", 2, 5, "=A3*2"), 2, ed(0, 1, "TRUE", 3, 0, "12.5%"));
        StringWriter a = new StringWriter(), b = new StringWriter();
        SheetSave.ods(new StringReader(CONTENT), a, ed, null);
        SheetSave.ods(slow(CONTENT), b, ed, null);
        assertEquals(a.toString(), b.toString());
        String x = a.toString();
        assertTrue(x, x.startsWith("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<office:document-content ") && x.contains(" xmlns:msoxl=\"" + SheetSave.MSOXL + "\">"));
        assertTrue(x, x.contains("<table:table-row><table:table-cell table:number-columns-repeated=\"3\" office:value-type=\"string\"><text:p>x</text:p></table:table-cell></table:table-row>"
                + "<table:table-row><table:table-cell office:value-type=\"string\"><text:p>x</text:p></table:table-cell><table:table-cell office:value-type=\"string\"><text:p>y</text:p></table:table-cell>"
                + "<table:table-cell office:value-type=\"string\"><text:p>x</text:p></table:table-cell></table:table-row>"));
        assertTrue(x, x.contains("<table:table-cell table:style-name=\"ce1\" table:number-columns-spanned=\"2\" office:value-type=\"float\" office:value=\"2\"><office:annotation><text:p>note</text:p></office:annotation><text:p>2</text:p></table:table-cell>"));
        assertTrue(x, x.contains("<table:table-cell table:formula=\"msoxl:=A3*2\"></table:table-cell>"));
        assertTrue(x, x.contains("<table:table-row table:number-rows-repeated=\"2\"><table:table-cell table:number-columns-repeated=\"1024\"/></table:table-row><table:table-row>"
                + "<table:table-cell table:number-columns-repeated=\"4\"/><table:table-cell office:value-type=\"string\"><text:p>hello<text:s text:c=\"2\"/>world</text:p></table:table-cell>"
                + "<table:table-cell table:number-columns-repeated=\"1019\"/></table:table-row><table:table-row table:number-rows-repeated=\"1048570\">"));
        assertTrue(x, x.contains("<table:table-cell office:value-type=\"boolean\" office:boolean-value=\"true\"><text:p>TRUE</text:p></table:table-cell></table:table-row>"
                + "<table:table-row table:number-rows-repeated=\"2\"><table:table-cell/></table:table-row><table:table-row><table:table-cell office:value-type=\"percentage\" office:value=\"0.125\">"
                + "<text:p>12.5%</text:p></table:table-cell></table:table-row><table:named-expressions/></table:table>")); // new rows before the names, which follow the rows
        List<Sheets.Sheet> back = Sheets.ods(new StringReader(x), tmp.newFolder(), null);
        assertEquals("1: x|x|x\n2: x|y|x\n3: 2|||||=A3*2\n6: ||||hello  world\n", SheetsTest.grid(SheetsTest.table(back.get(0))));
        assertEquals("1: 6|TRUE\n4: 12.5%\n", SheetsTest.grid(SheetsTest.table(back.get(2))));
        try { SheetSave.ods(new StringReader(CONTENT), new StringWriter(), Map.of(0, ed(2, 1, "x")), null); fail(); } // under a merged cell
        catch (IOException e) { assertEquals("a changed cell is hidden under a merged cell", e.getMessage()); }
        try { SheetSave.ods(new StringReader(CONTENT), new StringWriter(), Map.of(7, ed(0, 0, "x")), null); fail(); } // no such table
        catch (IOException e) { assertEquals("some changed cells have no place in the file", e.getMessage()); }
        // a whole .ods file from LibreOffice: saved, the other parts kept, the mimetype first and stored
        File f = tmp.newFile("sheet.ods"); Files.write(f.toPath(), MoreDocsTest.res("sheet.ods"));
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        try (ZipFile z = new ZipFile(f)) { SheetSave.ods(z, o, Map.of(0, ed(1, 1, "4.25", 5, 0, "added")), null); }
        keep("edited.ods", o.toByteArray());
        byte[] saved = o.toByteArray();
        assertEquals("mimetype", new String(saved, 30, 8, StandardCharsets.US_ASCII)); // the first entry's name
        assertEquals(0, saved[8]); // stored
        File g = tmp.newFile("saved.ods"); Files.write(g.toPath(), saved);
        try (ZipFile z = new ZipFile(g); ZipFile z0 = new ZipFile(f)) {
            assertEquals(z0.size(), z.size());
            assertArrayEquals(Docs.entry(z0, "styles.xml"), Docs.entry(z, "styles.xml"));
            List<Sheets.Sheet> s2 = Sheets.ods(new InputStreamReader(z.getInputStream(z.getEntry("content.xml")), StandardCharsets.UTF_8), tmp.newFolder(), null);
            assertEquals("1: Item|Price|Bought|Note\n2: Tea|4.25|2024-03-15|green, loose\n3: Coffee|12|2023-12-31\n5: Total|15.5||Err:509\n6: added\n", SheetsTest.grid(SheetsTest.table(s2.get(0))));
        }
    }

    @Test public void csvRowsChangedOthersByteForByte() throws IOException {
        byte[] bom = {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF};
        String body = "a,b,c\r\n\"q,1\",2,3\r\n\"multi\r\nline\",x,y\r\nlast,z,w";
        File f = tmp.newFile("a.csv");
        ByteArrayOutputStream in = new ByteArrayOutputStream(); in.write(bom); in.write(body.getBytes(StandardCharsets.UTF_8));
        Files.write(f.toPath(), in.toByteArray());
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        SheetSave.csv(f, 3, StandardCharsets.UTF_8, ',', ed(1, 1, "two \"2\"", 2, 2, "", 5, 1, "new"), o, null);
        assertEquals("\uFEFFa,b,c\r\n\"q,1\",\"two \"\"2\"\"\",3\r\n\"multi\r\nline\",x,\r\nlast,z,w\r\n\r\n,new\r\n", new String(o.toByteArray(), StandardCharsets.UTF_8));
        ByteArrayOutputStream o1 = new ByteArrayOutputStream(); // rows past the end with only cleared cells: empty lines
        SheetSave.csv(f, 3, StandardCharsets.UTF_8, ',', ed(4, 2, "", 6, 0, "z"), o1, null);
        assertEquals("\uFEFF" + body + "\r\n\r\n\r\nz\r\n", new String(o1.toByteArray(), StandardCharsets.UTF_8));
        File g = tmp.newFile("b.csv"); Files.write(g.toPath(), o.toByteArray());
        Sheets.Table t = SheetsTest.table(new Sheets.Sheet("b", g, true, ','));
        assertArrayEquals(new String[]{"q,1", "two \"2\"", "3"}, t.row(1)); assertArrayEquals(new String[]{"multi\r\nline", "x", ""}, t.row(2)); assertArrayEquals(new String[]{"", "new"}, t.row(5));
        // windows-1252 stays so; a character it can't hold makes the file UTF-8
        File w = tmp.newFile("w.csv"); Files.write(w.toPath(), new byte[]{'c', 'a', 'f', (byte) 0xE9, ';', '1', '\n', 'x', ';', '2', '\n'});
        Charset cp = Charset.forName("windows-1252");
        ByteArrayOutputStream o2 = new ByteArrayOutputStream();
        SheetSave.csv(w, 0, cp, ';', ed(1, 1, "€5"), o2, null);
        assertArrayEquals(new byte[]{'c', 'a', 'f', (byte) 0xE9, ';', '1', '\n', 'x', ';', (byte) 0x80, '5', '\n'}, o2.toByteArray());
        ByteArrayOutputStream o3 = new ByteArrayOutputStream();
        SheetSave.csv(w, 0, cp, ';', ed(0, 1, "日本"), o3, null);
        assertEquals("\uFEFFcafé;日本\nx;2\n", new String(o3.toByteArray(), StandardCharsets.UTF_8));
        // a big file: only the changed row differs
        File big = tmp.newFile("big.tsv");
        StringBuilder sb = new StringBuilder(); for (int i = 0; i < 200_000; i++) sb.append(i).append('\t').append("v").append(i).append('\n');
        Files.write(big.toPath(), sb.toString().getBytes(StandardCharsets.UTF_8));
        ByteArrayOutputStream o4 = new ByteArrayOutputStream();
        SheetSave.csv(big, 0, StandardCharsets.UTF_8, '\t', ed(123_456, 1, "changed\tvalue"), o4, null);
        assertEquals(sb.toString().replace("123456\tv123456\n", "123456\t\"changed\tvalue\"\n"), new String(o4.toByteArray(), StandardCharsets.UTF_8));
    }
}
