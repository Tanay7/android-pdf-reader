package io.github.tanay7.reader;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.Test;

/**
 * Text out of office files, RTF and e-books. The files in resources/docs were made from sample.md by pandoc and
 * LibreOffice (Word, old Word, OpenDocument, RTF, EPUB) and from a CSV file (Excel, OpenDocument sheet); the rest are
 * hand-made edge cases.
 */
public class DocsTest {
    /** Rows and cells found by hand are those the regular expressions they replaced found: the same attributes and contents, on random sheets. */
    @Test public void rowAndCellScannerMatchesTheRegularExpressions() {
        java.util.regex.Pattern row = java.util.regex.Pattern.compile("(?s)<(?:\\w+:)?row\\b([^>]*?)(?:/>|>(.*?)</(?:\\w+:)?row>)"),
                cell = java.util.regex.Pattern.compile("(?s)<(?:\\w+:)?c\\b([^>]*?)(?:/>|>(.*?)</(?:\\w+:)?c>)");
        Random rnd = new Random(21);
        String[] junk = {"", "\n", " ", "<!-- note -->", "<cols/>", "<x:col w=\"1\"/>", "<rowBreaks/>", "<cx/>", "text"};
        for (int round = 0; round < 5000; round++) {
            String pre = rnd.nextInt(3) == 0 ? "x:" : "";
            StringBuilder b = new StringBuilder("<" + pre + "sheetData>");
            for (int i = rnd.nextInt(6); i > 0; i--) {
                b.append(junk[rnd.nextInt(junk.length)]).append('<').append(pre).append("row");
                if (rnd.nextBoolean()) b.append(" r=\"").append(1 + rnd.nextInt(50)).append('"');
                if (rnd.nextInt(4) == 0) b.append(" spans=\"1:4\" ht=\"15\"");
                if (rnd.nextInt(5) == 0) { b.append(rnd.nextBoolean() ? "/>" : " />"); continue; }
                b.append('>');
                for (int j = rnd.nextInt(5); j > 0; j--) {
                    b.append(rnd.nextInt(4) == 0 ? "\n  " : "").append('<').append(pre).append('c');
                    if (rnd.nextBoolean()) b.append(" r=\"").append((char) ('A' + rnd.nextInt(26))).append(1 + rnd.nextInt(50)).append('"');
                    if (rnd.nextInt(3) == 0) b.append(" s=\"").append(rnd.nextInt(9)).append('"');
                    switch (rnd.nextInt(5)) {
                        case 0: b.append("/>"); break;
                        case 1: b.append(" t=\"s\"><").append(pre).append("v>").append(rnd.nextInt(99)).append("</").append(pre).append("v></").append(pre).append("c>"); break;
                        case 2: b.append("><").append(pre).append("f>A1&amp;\"&lt;c&gt;\"</").append(pre).append("f><").append(pre).append("v>x</").append(pre).append("v></").append(pre).append("c>"); break;
                        case 3: b.append(" t=\"inlineStr\"><").append(pre).append("is><").append(pre).append("t>row c</").append(pre).append("t></").append(pre).append("is></").append(pre).append("c>"); break;
                        default: b.append("><").append(pre).append("v/></").append(pre).append("c>");
                    }
                }
                b.append("</").append(pre).append("row>");
            }
            String x = b.append("</").append(pre).append("sheetData><mergeCells/>").toString();
            StringBuilder want = new StringBuilder(), got = new StringBuilder();
            java.util.regex.Matcher r = row.matcher(x);
            while (r.find()) {
                want.append("row[").append(r.group(1)).append("]");
                if (r.group(2) == null) { want.append("empty;"); continue; }
                java.util.regex.Matcher c = cell.matcher(r.group(2));
                while (c.find()) want.append("c[").append(c.group(1)).append("|").append(c.group(2)).append("]");
                want.append(';');
            }
            for (int[] e = Docs.element(x, 0, x.length(), "row"); e != null; e = Docs.element(x, e[5], x.length(), "row")) {
                got.append("row[").append(x, e[1], e[2]).append("]");
                if (e[3] < 0) { got.append("empty;"); continue; }
                for (int[] c = Docs.element(x, e[3], e[4], "c"); c != null; c = Docs.element(x, c[5], e[4], "c")) got.append("c[").append(x, c[1], c[2]).append("|").append(c[3] < 0 ? null : x.substring(c[3], c[4])).append("]");
                got.append(';');
            }
            assertEquals(x, want.toString(), got.toString());
        }
    }

    /** The hand-scanned tags give exactly what the regular expression they replaced gave, on random XML-like text. */
    @Test public void tagScannerMatchesTheRegularExpression() {
        java.util.regex.Pattern tag = java.util.regex.Pattern.compile("<(/?)([\\w:.-]+)([^>]*?)(/?)>|([^<]+)");
        String[] parts = {"<", ">", "/", "</", "/>", "<a", "<b:c", "<x.y-z_1", " k='v'", " k=\"v/\"", "<?xml ?>", "<!--", "-->", "text", " ", "\n", ":", "<", "é", "&amp;"};
        Random rnd = new Random(7);
        for (int round = 0; round < 20000; round++) {
            StringBuilder b = new StringBuilder();
            for (int i = rnd.nextInt(24); i > 0; i--) b.append(parts[rnd.nextInt(parts.length)]);
            String s = b.toString();
            int from = s.isEmpty() ? 0 : rnd.nextInt(s.length() + 1), to = from + rnd.nextInt(s.length() - from + 1);
            java.util.regex.Matcher m = tag.matcher(s).region(from, to); Docs.Tags t = new Docs.Tags(s, from, to);
            while (true) {
                boolean a = m.find();
                assertEquals(s, a, t.find());
                if (!a) break;
                assertEquals(s, m.start(), t.start()); assertEquals(s, m.end(), t.end()); assertEquals(s, m.group(), t.group());
                for (int g = 1; g <= 5; g++) assertEquals(s + " group " + g, m.group(g), t.group(g));
            }
        }
        // elements: names with and without a prefix, empty ones, end tags with the same name, others passed over
        String x = "<rowBreaks/><x:row r=\"1\"><x:c r=\"A1\"><x:v>1</x:v></x:c><col/><cx/><c/></x:row><!-- <row> --><row><c>2</c></row>";
        int[] r = Docs.element(x, 0, x.length(), "row");
        assertEquals("<x:row r=\"1\">", x.substring(r[0], r[3])); assertEquals(" r=\"1\"", x.substring(r[1], r[2])); assertEquals("</x:row>", x.substring(r[4], r[5]));
        int[] c = Docs.element(x, r[3], r[4], "c");
        assertEquals("<x:v>1</x:v>", x.substring(c[3], c[4]));
        int[] c2 = Docs.element(x, c[5], r[4], "c");
        assertEquals("<c/>", x.substring(c2[0], c2[5])); assertEquals(-1, c2[3]); // col and cx are other elements
        assertNull(Docs.element(x, c2[5], r[4], "c"));
        int[] r2 = Docs.element(x, r[5], x.length(), "row"); // the one in the comment is found, as the old expression found it
        assertEquals("<row> --><row><c>2</c></row>", x.substring(r2[0], r2[5]));
        assertEquals("1", Docs.inner("<v/><v>1</v>", "v")); assertNull(Docs.inner("<v/>", "v"));
        assertNull(Docs.element("<row r=\"1\"><c>", 0, 14, "row")); // not whole
    }

    static byte[] zip(String... nameThenContent) throws IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        try (ZipOutputStream z = new ZipOutputStream(o)) {
            for (int i = 0; i + 1 < nameThenContent.length; i += 2) {
                z.putNextEntry(new ZipEntry(nameThenContent[i])); z.write(nameThenContent[i + 1].getBytes(StandardCharsets.UTF_8)); z.closeEntry();
            }
        }
        return o.toByteArray();
    }
    static Map<String, byte[]> unzip(byte[] z) throws IOException { return Docs.unzip(new ByteArrayInputStream(z), Docs::markup, 1 << 20); }
    static byte[] res(String n) throws IOException { try (InputStream in = DocsTest.class.getResourceAsStream("/docs/" + n)) { return in.readAllBytes(); } }
    static String kind(String name, byte[] b) throws IOException { return Docs.kind(new BufferedInputStream(new ByteArrayInputStream(b)), name.substring(name.lastIndexOf('.') + 1)); }
    /** As the viewer opens a file: the kind from the name and the first bytes, then the text. */
    static String open(String name, byte[] b) throws IOException {
        BufferedInputStream in = new BufferedInputStream(new ByteArrayInputStream(b));
        return Docs.text(Docs.kind(in, name.substring(name.lastIndexOf('.') + 1)), in);
    }
    static String open(String name) throws IOException { return open(name, res(name)); }

    static final String BODY = "Sample\nHeading One\nPlain bold and italic text with a link.\nCafé — “quotes” € 日本語 😀 & more.\n",
            TABLE_NOTES = "Name\tPrice\nTea\t3.50\nCited here.[1: First note.] And here.[2: Second note.]";

    @Test public void realWordProcessorFiles() throws IOException {
        String lists = "• bullet one\n  • nested bullet\n• bullet two\n1. first\n2. second\n  1. second point one\n";
        assertEquals(BODY + lists.replace("• nested", "– nested") + TABLE_NOTES, open("sample.docx"));    // bullets as numbering.xml has them
        assertEquals(BODY + lists.replace("• nested", "◦ nested") + TABLE_NOTES, open("sample.odt"));     // list styles in content.xml
        assertEquals(BODY + lists.replace("• nested", "– nested") + TABLE_NOTES, open("sample-lo.odt"));  // ...and in styles.xml
        assertEquals(BODY + " •\tbullet one\n –\tnested bullet\n •\tbullet two\n 1.\tfirst\n 2.\tsecond\n 1.\tsecond point one\n" + TABLE_NOTES, open("sample.rtf"));
        // old Word keeps list numbers in property tables this reader doesn't parse: the items show without them
        assertEquals(BODY + "bullet one\nnested bullet\nbullet two\nfirst\nsecond\nsecond point one\n" + TABLE_NOTES, open("sample.doc"));
    }

    @Test public void realSpreadsheetsAndSlides() throws IOException {
        String sheet = "— sheet —\nItem\tPrice\tBought\tNote\nTea\t3.5\t2024-03-15\tgreen, loose\nCoffee\t12\t2023-12-31\n\nTotal\t15.5\t\t";
        assertEquals(sheet + "#VALUE!", open("sheet.xlsx")); // dates stay dates, a formula's error shows as in Excel
        assertEquals(sheet + "Err:509", open("sheet.ods"));  // OpenDocument stores each cell's shown text
        String slides = "— Slide 1 —\nFirst slide\n%1$spoint one\n%1$spoint two\n\n— Slide 2 —\nSecond slide\nA\tB\n1\t2";
        assertEquals(String.format(slides, ""), open("slides.pptx")); // PowerPoint bullets come from the slide master
        assertEquals(String.format(slides, "• "), open("slides.odp"));
    }

    @Test public void realEbook() throws IOException {
        List<String> ch = Docs.epub(Docs.unzip(new ByteArrayInputStream(res("sample.epub")), Docs::markup, Docs.CAP));
        assertEquals(2, ch.size()); // title page, then the chapter
        String h = Docs.html(ch.get(1));
        assertFalse(h, h.contains("<head") || h.contains("stylesheet"));
        assertTrue(h, h.contains("<li>bullet one") && h.contains("<p>1. first</p>") && h.contains("<p>2. second") && h.contains("<p>1. second point one</p>"));
        assertTrue(h, h.contains("Name\t</th>") && h.contains("Tea\t</td>") && h.contains("<br/>"));
    }

    @Test public void fileTypeComesFromTheBytes() throws IOException {
        assertEquals("ole", kind("a.docx", res("sample.doc")));   // an old Word file named .docx: old Office files are told apart by their streams
        assertEquals("docx", kind("a.doc", res("sample.docx")));  // and the other way round
        assertEquals("rtf", kind("a.doc", "{\\rtf1 hi}".getBytes(StandardCharsets.US_ASCII)));
        assertEquals("txt", kind("a.doc", "plain".getBytes(StandardCharsets.US_ASCII))); // plain text saved under a Word name
        assertEquals("pptx", kind("a.ppsx", res("slides.pptx")));
        assertEquals("xlsx", kind("a.xlsm", res("sheet.xlsx")));
        assertEquals("odt", kind("a.odt", res("sample.odt")));
        assertEquals("Sample", open("misnamed.docx", res("sample.doc")).split("\n")[0]);
        assertEquals("plain", open("x.doc", "plain".getBytes(StandardCharsets.US_ASCII)));
        try { open("x.docx", "plain".getBytes(StandardCharsets.US_ASCII)); fail(); } catch (IOException e) { assertTrue(e.getMessage().contains("not a valid")); }
    }

    @Test public void wordParagraphsTabsBreaksAndEntities() {
        String x = "<?xml version=\"1.0\"?><w:document><w:body><w:p><w:pPr><w:pStyle w:val=\"Title\"/></w:pPr><w:r><w:t>Hello</w:t></w:r>"
                + "<w:r><w:t xml:space=\"preserve\"> world &amp; &lt;friends&gt;</w:t></w:r></w:p>"
                + "<w:p><w:r><w:t>a</w:t><w:tab/><w:t>b</w:t><w:br/><w:t>c&#233;&#x20AC;</w:t></w:r></w:p>"
                + "<w:tbl><w:tr><w:tc><w:p><w:r><w:t>cell</w:t></w:r></w:p></w:tc></w:tr></w:tbl><w:p/><w:sectPr/></w:body></w:document>";
        assertEquals("Hello world & <friends>\na\tb\ncé€\ncell", Docs.docx(x));
    }

    @Test public void wordTabStopsTablesMovesAndSecondCopies() {
        String x = "<w:body><w:p><w:pPr><w:tabs><w:tab w:val=\"left\" w:pos=\"720\"/></w:tabs></w:pPr><w:r><w:t>a</w:t><w:tab/><w:t>b</w:t></w:r></w:p>"
                + "<w:tbl><w:tr><w:tc><w:p><w:r><w:t>x</w:t></w:r></w:p><w:p><w:r><w:t>y</w:t></w:r></w:p></w:tc><w:tc><w:p/></w:tc><w:tc><w:p><w:r><w:t>z</w:t></w:r></w:p></w:tc></w:tr></w:tbl>"
                + "<w:p><w:moveFrom><w:r><w:t>old</w:t></w:r></w:moveFrom><w:moveTo><w:r><w:t>new</w:t></w:r></w:moveTo>"
                + "<w:r><mc:AlternateContent><mc:Choice Requires=\"wps\"><w:t>box</w:t></mc:Choice><mc:Fallback><w:t>box</w:t></mc:Fallback></mc:AlternateContent></w:r>"
                + "<w:del><w:r><w:delText>gone</w:delText></w:r></w:del><w:r><w:instrText> PAGE </w:instrText><w:t>7</w:t><w:noBreakHyphen/><w:t>8</w:t></w:r></w:p></w:body>";
        assertEquals("a\tb\nx y\t\tz\nnewbox7-8", Docs.docx(x));
    }

    static String p(int id, int lvl, String t) { return "<w:p><w:pPr><w:numPr><w:ilvl w:val=\"" + lvl + "\"/><w:numId w:val=\"" + id + "\"/></w:numPr></w:pPr><w:r><w:t>" + t + "</w:t></w:r></w:p>"; }
    @Test public void wordListNumbersLevelsRestartsAndNotes() {
        String num = "<w:numbering><w:abstractNum w:abstractNumId=\"7\"><w:lvl w:ilvl=\"0\"><w:start w:val=\"1\"/><w:numFmt w:val=\"decimal\"/><w:lvlText w:val=\"%1.\"/></w:lvl>"
                + "<w:lvl w:ilvl=\"1\"><w:start w:val=\"1\"/><w:numFmt w:val=\"lowerLetter\"/><w:lvlText w:val=\"%1.%2)\"/></w:lvl></w:abstractNum>"
                + "<w:abstractNum w:abstractNumId=\"8\"><w:lvl w:ilvl=\"0\"><w:numFmt w:val=\"bullet\"/><w:lvlText w:val=\"&#xF0B7;\"/></w:lvl></w:abstractNum>"
                + "<w:num w:numId=\"1\"><w:abstractNumId w:val=\"7\"/></w:num><w:num w:numId=\"2\"><w:abstractNumId w:val=\"7\"/><w:lvlOverride w:ilvl=\"0\"><w:startOverride w:val=\"4\"/></w:lvlOverride></w:num>"
                + "<w:num w:numId=\"3\"><w:abstractNumId w:val=\"8\"/></w:num></w:numbering>";
        String doc = p(1, 0, "one") + p(1, 1, "sub") + p(1, 1, "sub2") + "<w:p><w:r><w:t>plain</w:t></w:r></w:p>" + p(1, 0, "two") + p(1, 1, "again") + p(2, 0, "four") + p(3, 0, "dot")
                + "<w:p><w:pPr><w:numPr><w:ilvl w:val=\"0\"/><w:numId w:val=\"1\"/></w:numPr><w:pPrChange><w:pPr><w:numPr><w:numId w:val=\"3\"/></w:numPr></w:pPr></w:pPrChange></w:pPr><w:r><w:t>three</w:t></w:r></w:p>"
                + "<w:p><w:r><w:t>See</w:t></w:r><w:r><w:footnoteReference w:id=\"2\"/></w:r><w:r><w:t xml:space=\"preserve\"> and</w:t></w:r><w:r><w:endnoteReference w:id=\"5\"/></w:r></w:p>";
        String foot = "<w:footnotes><w:footnote w:type=\"separator\" w:id=\"-1\"><w:p><w:r><w:separator/></w:r></w:p></w:footnote><w:footnote w:id=\"2\"><w:p><w:r><w:footnoteRef/></w:r>"
                + "<w:r><w:t xml:space=\"preserve\"> A note</w:t></w:r></w:p><w:p><w:r><w:t>on two lines.</w:t></w:r></w:p></w:footnote></w:footnotes>";
        String end = "<w:endnotes><w:endnote w:id=\"5\"><w:p><w:r><w:t>End.</w:t></w:r></w:p></w:endnote></w:endnotes>";
        assertEquals("1. one\n  1.a) sub\n  1.b) sub2\nplain\n2. two\n  2.a) again\n4. four\n• dot\n3. three\nSee[1: A note on two lines.] and[i: End.]",
                Docs.ooxml(doc, Docs.numbering(num), Docs.notes(foot, "footnote"), Docs.notes(end, "endnote")));
    }

    static final String W = "<w:p><w:r>", E = "</w:r></w:p>";
    static String faced(String font, String t) { return "<w:rPr><w:rFonts w:ascii=\"" + font + "\" w:hAnsi=\"" + font + "\"/></w:rPr><w:t>" + t + "</w:t>"; }
    /** Signs of Symbol, Wingdings and Webdings, which Android has no fonts for: the characters that show them. */
    @Test public void symbolFonts() throws IOException {
        for (String f : new String[]{"Symbol", "Wingdings", "Wingdings 2", "Wingdings 3", "Webdings"}) {
            int n = 0; for (int c = 0x21; c <= 0xFF; c++) if (Symbols.of(f, c) != null) n++;
            assertTrue(f + " " + n, n > 180 && Symbols.is(f)); assertEquals(" ", Symbols.of(f, ' ')); assertNull(Symbols.of(f, 0x1F)); assertNull(Symbols.of(f, 0x100));
        }
        assertEquals("★", Symbols.of("Wingdings", 0xAB)); assertEquals("🕊", Symbols.of("Webdings", 0xFF)); assertEquals("⇩", Symbols.of("Wingdings 3", 0xF0)); assertEquals("⁂", Symbols.of("Wingdings 2", 0xF9)); // each table's last ones: nothing is shifted
        assertEquals("Ω", Symbols.of("symbol", 'W')); assertEquals("⎭", Symbols.of("Symbol", 0xF0FE)); assertNull(Symbols.of("Arial", 'W')); assertNull(Symbols.of(null, 'W'));
        assertEquals("a✔b", Symbols.text("Arial", "Wingdings", "a\uF0FCb")); assertEquals("a\uF0FC", Symbols.text("Arial", null, "a\uF0FC"));

        String sym = "<w:sym w:font=\"Wingdings\" w:char=\"F0FE\"/>";
        assertEquals("x ☑ y\nα°\n✔ no\nplain", Docs.docx(W + "<w:t xml:space=\"preserve\">x </w:t>" + sym + "<w:t xml:space=\"preserve\"> y</w:t>" + E
                + W + "<w:sym w:font=\"Symbol\" w:char=\"F061\"/><w:sym w:font=\"Arial\" w:char=\"00B0\"/>" + E
                + W + faced("Wingdings", "\uF0FC") + "</w:r><w:r><w:t xml:space=\"preserve\"> no</w:t>" + E
                + W + "<w:rPr><w:rPrChange w:id=\"1\"><w:rPr><w:rFonts w:ascii=\"Symbol\"/></w:rPr></w:rPrChange></w:rPr><w:t>plain</w:t>" + E)); // the font it had before a tracked change
        assertEquals("kept", Docs.docx("<w:p><w:r><w:t>kept</w:t></w:r><w:del w:id=\"2\"><w:r>" + sym + "<w:tab/><w:delText>gone</w:delText></w:r></w:del></w:p>")); // deleted with changes tracked
        assertEquals("✔A→", Docs.docx("<a:p><a:r><a:rPr><a:latin typeface=\"Arial\"/><a:sym typeface=\"Wingdings\"/></a:rPr><a:t>\uF0FCA</a:t></a:r><a:r><a:rPr><a:latin typeface=\"Symbol\"/></a:rPr><a:t>®</a:t></a:r></a:p>")); // on a slide

        String[][] bullets = {{"\uF0B7", "Symbol", "•"}, {"\uF0FC", "Wingdings", "✔"}, {"\uF0D8", "Wingdings", "➢"}, {"o", "Courier New", "◦"}, {"\uF0A7", "Wingdings", "▪"}, {"-", "Arial", "-"}, {"\uF0B7", "Arial", "•"}, {" ", "Arial", "•"}, {null, null, "•"}};
        for (String[] b : bullets) assertEquals(b[2], Docs.bullet(b[0], b[1]));

        String body = "Tick ✔ box ☑ cross ☒ end\nGreek α and °C\n✔ by hand\nαβ letters\nFace ☺ phone ☏ arrow →\n◻ to tick\nplain (brackets) stay\n";
        byte[] d; try (InputStream in = new java.util.zip.GZIPInputStream(DocsTest.class.getResourceAsStream("/docs/symbols.doc.gz"))) { d = in.readAllBytes(); }
        assertEquals(body + "round\nticked\narrowed\nhollow\nsquare", open("symbols.doc", d)); // written by LibreOffice

        String rtf = "{\\rtf1\\ansi\\ansicpg1252{\\fonttbl{\\f0\\fswiss\\fcharset0 Arial;}{\\f1\\froman\\fcharset2{\\*\\panose 05050102010706020507}Symbol;}{\\f2\\fnil\\fcharset2 Wingdings;}}"
                + "\\f0 a\\f1 a\\'b0\\f0 C {\\f2\\'fc} {\\f2 J}J\\par{\\listtext\\f2\\'a7\\tab}item\\par{\\listtext\\plain\\u61623\\'3f\\tab}x\\par{\\f1\\u-3999?}\\'e9}";
        assertEquals("aα°C ✔ ☺J\n▪\titem\n•\tx\nαé", Docs.rtf(rtf));

        assertEquals("<p>Hi <span style='font-family:Wingdings'>☺</span> J <font face=\"Symbol\">α&nbsp;&lt;</font></p>",
                Docs.html("<p>Hi <span style='font-family:Wingdings'>J</span> J <font face=\"Symbol\">a&nbsp;&#60;</font></p>")); // an Outlook smiley
    }

    @Test public void openDocumentSpacesTabsBreaksAndHeadings() {
        String x = "<office:document-content><office:body><office:text><text:h text:outline-level=\"1\">Title</text:h>"
                + "<text:p>a<text:s text:c=\"3\"/>b<text:s/>c<text:tab/>d<text:line-break/>e <text:span text:style-name=\"T1\">bold</text:span> &amp; more</text:p>"
                + "<text:p/><office:annotation><text:p>comment</text:p></office:annotation></office:text></office:body></office:document-content>";
        assertEquals("Title\na   b c\td\ne bold & more", Docs.odf(x));
    }

    @Test public void openDocumentListsTablesNotesAndChanges() {
        String styles = "<text:list-style style:name=\"N\"><text:list-level-style-number text:level=\"1\" style:num-suffix=\".\" style:num-format=\"1\"/>"
                + "<text:list-level-style-number text:level=\"2\" style:num-suffix=\")\" style:num-format=\"a\" text:display-levels=\"2\"/></text:list-style>"
                + "<text:list-style style:name=\"B\"><text:list-level-style-bullet text:level=\"1\" text:bullet-char=\"\"/></text:list-style>"
                + "<text:list-style style:name=\"R\"><text:list-level-style-number text:level=\"1\" style:num-prefix=\"(\" style:num-suffix=\")\" style:num-format=\"i\" text:start-value=\"3\"/></text:list-style>";
        String x = "<office:text><text:list xml:id=\"L1\" text:style-name=\"N\"><text:list-item><text:p>one</text:p><text:list><text:list-item><text:p>sub</text:p></text:list-item>"
                + "<text:list-item><text:p>sub2</text:p></text:list-item></text:list></text:list-item><text:list-header><text:p>header</text:p></text:list-header>"
                + "<text:list-item><text:p>two</text:p></text:list-item></text:list><text:p>between</text:p>"
                + "<text:list text:continue-list=\"L1\" text:style-name=\"N\"><text:list-item><text:p>three</text:p></text:list-item></text:list>"
                + "<text:list text:style-name=\"N\"><text:list-item text:start-value=\"9\"><text:p>nine</text:p></text:list-item></text:list>"
                + "<text:list text:style-name=\"B\"><text:list-item><text:p>dot</text:p></text:list-item></text:list>"
                + "<text:list text:style-name=\"R\"><text:list-item><text:p>roman</text:p></text:list-item></text:list>"
                + "<table:table table:name=\"T\"><table:table-row><table:table-cell><text:p>a</text:p><text:p>b</text:p></table:table-cell><table:table-cell table:number-columns-repeated=\"2\"/>"
                + "<table:table-cell office:value=\"4\"/></table:table-row><table:table-row table:number-rows-repeated=\"2\"><table:table-cell><text:p>same</text:p></table:table-cell>"
                + "<table:table-cell table:number-columns-repeated=\"3\"/></table:table-row></table:table>"
                + "<text:p>Cite<text:note text:id=\"n1\" text:note-class=\"footnote\"><text:note-citation>1</text:note-citation><text:note-body><text:p><text:s/>Note</text:p>"
                + "<text:p>text.</text:p></text:note-body></text:note> here.</text:p>"
                + "<text:tracked-changes><text:changed-region><text:deletion><text:p>deleted</text:p></text:deletion></text:changed-region></text:tracked-changes>"
                + "<text:p>kept<office:annotation><text:p>comment</text:p></office:annotation></text:p></office:text>";
        assertEquals("1. one\n  1.a) sub\n  1.b) sub2\nheader\n2. two\nbetween\n3. three\n9. nine\n• dot\n(iii) roman\na b\t\t\t4\nsame\nsame\nCite[1: Note text.] here.\nkept",
                Docs.odf(x, Docs.listStyles(styles)));
    }

    @Test public void openDocumentSheetsAndSlides() {
        String ods = "<office:body><office:spreadsheet><table:table table:name=\"One\"><table:table-row><table:table-cell><text:p>x</text:p></table:table-cell>"
                + "<table:table-cell table:number-columns-repeated=\"3\"><text:p>0</text:p></table:table-cell></table:table-row></table:table>"
                + "<table:table table:name=\"Two\"><table:table-row><table:table-cell office:value-type=\"date\" office:date-value=\"2024-01-02\"/></table:table-row></table:table></office:spreadsheet></office:body>";
        assertEquals("— One —\nx\t0\t0\t0\n\n— Two —\n2024-01-02", Docs.odf(ods));
        String odp = "<office:presentation><draw:page draw:name=\"a\"><draw:frame><draw:text-box><text:p>Title</text:p></draw:text-box></draw:frame>"
                + "<presentation:notes><draw:frame><draw:text-box><text:p>speaker</text:p></draw:text-box></draw:frame></presentation:notes></draw:page>"
                + "<draw:page draw:name=\"b\"><draw:frame><svg:title>pic</svg:title><draw:image/></draw:frame></draw:page></office:presentation>";
        assertEquals("— Slide 1 —\nTitle\n\n— Slide 2 —", Docs.odf(odp));
    }

    @Test public void excelSheetsCellsDatesAndHiddenSheets() throws IOException {
        byte[] x = zip("xl/workbook.xml", "<workbook><workbookPr date1904=\"1\"/><sheets><sheet name=\"Hidden\" sheetId=\"3\" state=\"hidden\" r:id=\"rId3\"/>"
                        + "<sheet name=\"Data &amp; more\" sheetId=\"1\" r:id=\"rId1\"/><sheet name=\"Second\" sheetId=\"2\" r:id=\"rId2\"/></sheets></workbook>",
                "xl/_rels/workbook.xml.rels", "<Relationships><Relationship Id=\"rId1\" Target=\"worksheets/a.xml\"/><Relationship Id=\"rId2\" Target=\"/xl/worksheets/b.xml\"/>"
                        + "<Relationship Id=\"rId3\" Target=\"worksheets/c.xml\"/></Relationships>",
                "xl/sharedStrings.xml", "<sst><si><t>plain</t></si><si><r><t xml:space=\"preserve\">rich </t></r><r><rPr><b/></rPr><t>text</t></r><rPh><t>ruby</t></rPh></si>"
                        + "<si><t>line_x000D_\nbreak</t></si><si/></sst>",
                "xl/styles.xml", "<styleSheet><numFmts><numFmt numFmtId=\"164\" formatCode=\"dd/mm/yyyy\"/><numFmt numFmtId=\"165\" formatCode=\"[Red]0.00&quot;days&quot;\"/></numFmts>"
                        + "<cellXfs count=\"5\"><xf numFmtId=\"0\"/><xf numFmtId=\"164\"/><xf numFmtId=\"165\"/><xf numFmtId=\"20\"/><xf numFmtId=\"22\"/></cellXfs></styleSheet>",
                "xl/worksheets/a.xml", "<worksheet><sheetData><row r=\"1\"><c r=\"A1\" t=\"s\"><v>0</v></c><c r=\"C1\" t=\"s\"><v>1</v></c></row>"
                        + "<row r=\"2\"><c r=\"B2\" t=\"s\"><v>2</v></c><c r=\"C2\" t=\"inlineStr\"><is><t>inline</t></is></c><c r=\"D2\" t=\"b\"><v>1</v></c><c r=\"E2\" t=\"e\"><v>#DIV/0!</v></c>"
                        + "<c r=\"F2\" t=\"str\"><f>A1</f><v>calc</v></c></row><row r=\"6\"><c r=\"A6\" s=\"1\"><v>45000</v></c><c r=\"B6\" s=\"2\"><v>1.5</v></c><c r=\"C6\" s=\"3\"><v>0.75</v></c>"
                        + "<c r=\"D6\" s=\"4\"><v>1.5</v></c><c r=\"E6\"><v>0.30000000000000004</v></c><c r=\"F6\"><v>1.5E+20</v></c><c r=\"G6\"/></row><row r=\"7\" spans=\"1:2\"/></sheetData></worksheet>",
                "xl/worksheets/b.xml", "<x:worksheet><x:sheetData><x:row><x:c><x:v>1</x:v></x:c><x:c><x:v>2</x:v></x:c></x:row></x:sheetData></x:worksheet>",
                "xl/worksheets/c.xml", "<worksheet><sheetData><row r=\"1\"><c r=\"A1\"><v>secret</v></c></row></sheetData></worksheet>");
        assertEquals("— Data & more —\nplain\t\trich text\n\tline break\tinline\tTRUE\t#DIV/0!\tcalc\n\n\n2027-03-16\t1.50days\t18:00\t1904-01-02 12:00\t0.3\t1.5E+20\n\n— Second —\n1\t2", // [Red]0.00"days": as Excel shows it
                open("book.xlsx", x));
    }

    @Test public void slidesFollowThePresentationOrder() throws IOException {
        byte[] p = zip("ppt/presentation.xml", "<p:presentation><p:sldIdLst><p:sldId id=\"257\" r:id=\"rId9\"/><p:sldId id=\"256\" r:id=\"rId2\"/></p:sldIdLst></p:presentation>",
                "ppt/_rels/presentation.xml.rels", "<Relationships><Relationship Id=\"rId2\" Target=\"slides/slide1.xml\"/><Relationship Id=\"rId9\" Target=\"slides/slide2.xml\"/></Relationships>",
                "ppt/slides/slide1.xml", "<p:sld><a:p><a:r><a:t>First made</a:t></a:r><a:br/><a:r><a:t>line</a:t></a:r></a:p></p:sld>",
                "ppt/slides/slide2.xml", "<p:sld><a:p><a:pPr><a:tabLst><a:tab pos=\"1\"/></a:tabLst></a:pPr><a:fld type=\"slidenum\"><a:t>2</a:t></a:fld></a:p></p:sld>");
        assertEquals("— Slide 1 —\n2\n\n— Slide 2 —\nFirst made\nline", open("deck.pptx", p));
    }

    @Test public void rtfTextWithoutTablesStylesOrHiddenGroups() {
        String r = "{\\rtf1\\ansi\\deff0{\\fonttbl{\\f0 Times;}}{\\colortbl;\\red0\\green0\\blue0;}{\\*\\generator Word;}"
                + "\\pard\\b Caf\\'e9\\b0  costs \\u8364? 5\\par\n"
                + "line\\tab two \\{braces\\} \\\\ back\\emdash end\\par}";
        assertEquals("Café costs € 5\nline\ttwo {braces} \\ back—end", Docs.rtf(r));
        assertEquals("ab", Docs.rtf("{\\rtf1 a{\\*\\unknown hidden}b}"));
    }

    /** WordPad writes Russian, Greek... as bytes of the font's own alphabet, whatever the document's code page. */
    @Test public void rtfFontsWithTheirOwnAlphabet() {
        assertEquals("Hi При café и Ω é", Docs.rtf("{\\rtf1\\ansi\\ansicpg1252\\deff0{\\fonttbl{\\f0\\fnil\\fcharset0 Calibri;}{\\f1\\fnil\\fcharset204 Calibri;}{\\f2\\fnil\\fcharset161{\\*\\falt x}Arial;}}"
                + "\\f0 Hi \\f1\\'cf\\'f0\\'e8 {\\f0 caf\\'e9} \\'e8 \\f2\\'d9\\plain  \\'e9\\par}"));
        assertEquals("При", Docs.rtf("{\\rtf1\\ansi\\ansicpg1251{\\fonttbl{\\f0\\fcharset0 A;}}\\f0\\'cf\\'f0\\'e8}")); // (character set 0: the document's code page)
        assertEquals("aéb", Docs.rtf("{\\rtf1\\ansi {\\uc0 a\\u233}b}")); // what a group sets ends with it
    }

    @Test public void rtfTablesCodePagesFootnotesAndBinaryData() {
        assertEquals("Name\tPrice\nTea\t3.50", Docs.rtf("{\\rtf1 \\trowd\\intbl {\\pard Name\\par}\\cell {\\pard Price\\par}\\cell\\row \\trowd\\intbl Tea\\cell 3.50\\cell\\row}"));
        assertEquals("Привет", Docs.rtf("{\\rtf1\\ansi\\ansicpg1251 \\'cf\\'f0\\'e8\\'e2\\'e5\\'f2}"));
        assertEquals("日本", Docs.rtf("{\\rtf1\\ansi\\ansicpg932 \\'93\\'fa\\'96\\'7b}")); // two bytes a character
        assertEquals("a[1: Note here.] b[2: Two.]", Docs.rtf("{\\rtf1 a{\\super\\chftn}{\\footnote\\pard {\\super\\chftn} Note\\par here.} b{\\*\\footnote Two.}}"));
        assertEquals("ab", Docs.rtf("{\\rtf1 a{\\pict\\bin4 }{}}}b}")); // braces inside binary data are data
    }

    @Test(timeout = 30000) public void damagedFilesFailCleanly() throws IOException {
        Random r = new Random(7);
        byte[] good = res("sample.doc");
        for (int k = 0; k < 400; k++) { // old Word files with random bytes changed or cut short: text or an IOException, nothing else
            byte[] b = good.clone();
            for (int j = r.nextInt(24) + 1; j > 0; j--) b[r.nextInt(j % 2 == 0 ? 1024 : b.length)] = (byte) r.nextInt(256);
            if (k % 3 == 0) b = Arrays.copyOf(b, r.nextInt(b.length));
            try { Docs.doc(Docs.cfb(b)); } catch (IOException expected) { }
        }
        String[] bits = {"{", "}", "\\", "\\'", "\\'9", "\\u", "\\u-", "\\bin", "\\*", "\\footnote", "\\cell", "\\row", "\\par", "\\ansicpg", "\\uc", "-", "9", "99999999999", " ", "a", "fe"};
        for (int k = 0; k < 3000; k++) { // RTF made of random pieces
            StringBuilder s = new StringBuilder();
            for (int j = r.nextInt(40); j > 0; j--) s.append(bits[r.nextInt(bits.length)]);
            Docs.rtf(s.toString());
        }
        try { Docs.doc(Docs.cfb("not an office file".getBytes(StandardCharsets.UTF_8))); fail(); } catch (IOException e) { assertTrue(e.getMessage().contains("not a valid")); }
    }

    @Test public void chapterMarkupForTheHtmlReader() {
        String h = Docs.html("<html><head><title>t</title><style>p{}</style></head><body><script>x()</script><p>A<img src=\"a.png\"/></p>"
                + "<ol start=\"3\" type=\"i\"><li>c</li><li value=\"7\"><p>g</p></li></ol><ul><li>dot</li></ul><table><tr><th>H</th> <th>I</th></tr>\n<tr><td>1</td></tr></table></body></html>");
        assertEquals("<html><body><p>A</p><ol start=\"3\" type=\"i\"><p>iii. c</p><p>vii. g</p></ol><ul><li>dot</li></ul>"
                + "<table><tr><th>H\t</th><th>I\t</th><br/>\n<tr><td>1\t</td><br/></table></body></html>", h);
    }

    @Test public void listNumbersAndExcelDates() {
        assertEquals("z aa ab zz", Docs.num(26, "a") + " " + Docs.num(27, "a") + " " + Docs.num(28, "a") + " " + Docs.num(702, "a"));        // ODF, HTML
        assertEquals("aa bb AAA", Docs.num(27, "lowerLetter") + " " + Docs.num(28, "lowerLetter") + " " + Docs.num(53, "upperLetter")); // Word
        assertEquals("MCMXCIV iv 4000 07  5", Docs.num(1994, "upperRoman") + " " + Docs.num(4, "i") + " " + Docs.num(4000, "I") + " "
                + Docs.num(7, "decimalZero") + " " + Docs.num(3, "none") + " " + Docs.num(5, "ordinal"));
        assertEquals("1900-01-01", Docs.serial(1, 1, false));
        assertEquals("1900-02-28", Docs.serial(59, 1, false));
        assertEquals("1900-03-01", Docs.serial(61, 1, false)); // after Excel's 29 February 1900, which never was
        assertEquals("2023-03-15", Docs.serial(45000, 1, false));
        assertEquals("1904-01-01", Docs.serial(0, 1, true));
        assertEquals("12:00", Docs.serial(0.5, 2, false));
        assertEquals("00:00:01", Docs.serial(1 / 86400.0, 2, false));
        assertEquals("2023-03-16 00:00", Docs.serial(45000.9999999, 3, false)); // rounds to the next day
        assertNull(Docs.serial(-1, 1, false));
        assertEquals(1, Docs.dateKind("yyyy-mm-dd"));
        assertEquals(2, Docs.dateKind("h:mm AM/PM"));
        assertEquals(4, Docs.dateKind("[h]:mm:ss")); assertEquals(4, Docs.dateKind("[Red][mm]:ss")); assertEquals(4, Docs.fmtKind(46, null)); assertEquals(2, Docs.dateKind("\"[h]\"h:mm"));
        assertEquals("36:00", Docs.serial(1.5, 4, false)); assertEquals("12:00", Docs.serial(1.5, 2, false)); assertEquals("00:00:05", Docs.serial(5 / 86400.0, 4, false)); // a length of time goes on past 24 hours
        assertEquals(3, Docs.dateKind("[$-409]mmmm d, yyyy h:mm"));
        assertEquals(0, Docs.dateKind("#,##0.00 \"days\""));
        assertEquals(0, Docs.dateKind("[Red]0%"));
        assertEquals(0, Docs.dateKind("General"));
        assertEquals(0, Docs.dateKind("0.0\\d"));
        assertEquals(28, Docs.column("AB12"));
    }

    @Test public void epubChaptersFollowTheSpine() throws IOException {
        byte[] z = zip("mimetype", "application/epub+zip",
                "META-INF/container.xml", "<container><rootfiles><rootfile media-type=\"application/oebps-package+xml\" full-path=\"OEBPS/content.opf\"/></rootfiles></container>",
                "OEBPS/content.opf", "<package><manifest><item href=\"text/ch%202.xhtml\" id=\"c2\" media-type=\"application/xhtml+xml\"/>"
                        + "<item id='c1' media-type='application/xhtml+xml' href='text/ch1.xhtml'/><item id=\"n\" href=\"../nav.xhtml\"/></manifest>"
                        + "<spine><itemref idref=\"c1\"/><itemref idref=\"c2\" linear=\"yes\"/><itemref idref=\"n\"/><itemref idref=\"missing\"/></spine></package>",
                "OEBPS/text/ch1.xhtml", "<html><body>one</body></html>",
                "OEBPS/text/ch 2.xhtml", "<html><body>two</body></html>",
                "nav.xhtml", "<html><body>nav</body></html>");
        List<String> ch = Docs.epub(unzip(z));
        assertEquals(Arrays.asList("<html><body>one</body></html>", "<html><body>two</body></html>", "<html><body>nav</body></html>"), ch);
    }

    @Test public void epubWithoutSpineFallsBackAndDrmIsRefused() throws IOException {
        assertEquals(Arrays.asList("A", "B"), Docs.epub(unzip(zip("b/2.xhtml", "B", "a/1.html", "A", "META-INF/container.xml", "<container/>"))));
        byte[] drm = zip("META-INF/container.xml", "<container/>", "OEBPS/c.xhtml", "x",
                "META-INF/encryption.xml", "<encryption><EncryptedData><CipherData><CipherReference URI=\"OEBPS/c.xhtml\"/></CipherData></EncryptedData></encryption>");
        try { Docs.epub(unzip(drm)); fail("a locked book must be refused"); } catch (IOException e) { assertTrue(e.getMessage().contains("DRM")); }
        byte[] fonts = zip("OEBPS/c.xhtml", "ok", "META-INF/encryption.xml", "<CipherReference URI=\"fonts/f.otf\"/>"); // obfuscated fonts only: still readable
        assertEquals(Arrays.asList("ok"), Docs.epub(unzip(fonts)));
    }

    @Test public void zipLimitsAndHelpers() throws IOException {
        try { Docs.unzip(new ByteArrayInputStream("not a zip".getBytes(StandardCharsets.UTF_8)), n -> true, 100); fail(); } catch (IOException expected) { }
        try { Docs.unzip(new ByteArrayInputStream(zip("a.xml", "x".repeat(500))), n -> true, 100); fail("over the cap"); } catch (IOException e) { assertTrue(e.getMessage().contains("too large")); }
        assertEquals("a b+c/é", Docs.percent("a%20b+c/%C3%A9"));
        assertEquals("a/c/d", Docs.path("a/b/../c/./d"));
        assertEquals("x", Docs.path("../x"));
        assertEquals("v 1", Docs.attr("a='x' b=\"v 1\"", "b"));
        assertEquals(null, Docs.attr("ab=\"x\"", "b"));
        assertEquals("<&>\"'é", Docs.unescape("&lt;&amp;&gt;&quot;&apos;&#xe9;"));
        assertEquals("&bogus;", Docs.unescape("&bogus;"));
        try { open("x.docx", zip("other.xml", "<a/>")); fail(); } catch (IOException e) { assertTrue(e.getMessage().contains("not a valid")); }
    }

    /** A mark of a kind over exactly the text t (the first such), or null. */
    static Docs.Mark mark(Docs.Out o, int kind, String t) {
        for (Docs.Mark m : o.marks) if (m.kind == kind && o.text.substring(m.start, m.end).equals(t)) return m;
        return null;
    }
    @Test public void wordDocumentsLook() throws IOException {
        // our own document (made with Python, checked in LibreOffice): a heading style, run formatting, a centred and an
        // indented paragraph, a picture, a table with shading, two paragraphs in a cell and a cell over two columns, a chart
        byte[] b = java.nio.file.Files.readAllBytes(SlidesTest.testdata("look.docx").toPath());
        Docs.Out o = Docs.read("docx", new ByteArrayInputStream(b), null, true);
        String plain = Docs.text("docx", new ByteArrayInputStream(b));
        assertEquals(plain, o.text.replace("\uFFFC", "")); // the same text, with a U+FFFC for each picture and chart
        assertEquals("Look test\nPlain, bold, red and marked2\nCentred\nIndented\n\uFFFC\nHeader\tValue\nOne Two\tx\nSpanning\n\uFFFC\nBig\nEnd", o.text);
        assertEquals(22, o.base); // the document's own size, in half-points
        assertEquals(0xFF2F5496, mark(o, Docs.COLOR, "Look test").value); // from the heading's style
        assertEquals(32, mark(o, Docs.SIZE, "Look test").value);
        assertTrue(mark(o, Docs.BOLD, "Look test") != null && mark(o, Docs.BOLD, "bold") != null);
        assertEquals(0xFFFF0000, mark(o, Docs.COLOR, "red").value);
        assertEquals(0xFFFFFF00, mark(o, Docs.BACK, "marked").value);
        assertTrue(mark(o, Docs.SUPER, "2") != null && mark(o, Docs.ITALIC, "x") != null);
        assertEquals(1, mark(o, Docs.ALIGN, "Centred").value);
        assertEquals("[720, -360]", Arrays.toString((int[]) mark(o, Docs.INDENT, "Indented").data));
        assertEquals(44, mark(o, Docs.SIZE, "Big").value);
        assertNull(mark(o, Docs.SIZE, "End")); // the document's own size
        int at = o.text.indexOf('\uFFFC');
        Docs.Pic p = (Docs.Pic) mark(o, Docs.PICTURE, "\uFFFC").data;
        assertEquals("word/media/picture.png", p.part); assertEquals(100, p.w, 0); assertEquals(50, p.h, 0); assertFalse(p.chart);
        assertTrue(Arrays.equals(java.nio.file.Files.readAllBytes(SlidesTest.testdata("picture.png").toPath()), o.parts.get(p.part)));
        Docs.Pic c = null; for (Docs.Mark m : o.marks) if (m.kind == Docs.PICTURE && m.start > at) c = (Docs.Pic) m.data;
        assertTrue(c.chart); assertEquals("word/charts/chart1.xml", c.part); assertEquals(432, c.w, 0); assertEquals(252, c.h, 0);
        assertTrue(new String(o.parts.get(c.part), StandardCharsets.UTF_8).contains("chartSpace") && o.parts.containsKey("theme"));
        List<Docs.Row> rows = new java.util.ArrayList<>();
        for (Docs.Mark m : o.marks) if (m.kind == Docs.ROW) { rows.add((Docs.Row) m.data); assertTrue(o.text.substring(m.start, m.end).indexOf('\n') < 0); }
        assertEquals(3, rows.size());
        assertEquals("[3000, 6000]", Arrays.toString(rows.get(0).grid)); assertEquals(0xFF808080, rows.get(0).border);
        Docs.Cell h = rows.get(0).cells.get(0), two = rows.get(1).cells.get(0), span = rows.get(2).cells.get(0);
        assertEquals("Header", o.text.substring(h.start, h.end)); assertEquals(0xFF1F4E79, h.fill);
        assertEquals("One Two", o.text.substring(two.start, two.end)); assertEquals(List.of(two.start + 3), two.breaks); // the cell's paragraphs
        assertEquals(2, span.span); assertEquals("Spanning", o.text.substring(span.start, span.end));
        assertTrue(rows.get(2).last && !rows.get(1).last);
        assertTrue(mark(o, Docs.BOLD, "Header") != null);
        // the plain reading is as it was
        assertEquals(plain, Docs.read("docx", new ByteArrayInputStream(b), null, false).text);
        assertTrue(Docs.read("docx", new ByteArrayInputStream(b), null, false).marks.isEmpty());
    }
    @Test public void wordLookOfAFileWithNoStyles() throws IOException {
        // sample.docx from pandoc: its own styles; the text stays the same, every mark lies inside it
        byte[] b = res("sample.docx");
        Docs.Out o = Docs.read("docx", new ByteArrayInputStream(b), null, true);
        assertEquals(open("sample.docx"), o.text);
        for (Docs.Mark m : o.marks) assertTrue(m + "", m.start >= 0 && m.end <= o.text.length() && m.start < m.end);
        assertEquals(2, o.marks.stream().filter(m -> m.kind == Docs.ROW).count());
    }
}
