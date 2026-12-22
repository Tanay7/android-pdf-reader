package io.github.tanay7.reader;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

import org.junit.Test;

/** Word (.docx) text editing: lines out of paragraphs, and only the changed characters written back. */
public class WordTest {
    static final String HEAD = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\" "
            + "xmlns:wp=\"http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing\" xmlns:mc=\"http://schemas.openxmlformats.org/markup-compatibility/2006\"><w:body>";
    static final String DOC = HEAD
            + "<w:p><w:pPr><w:pStyle w:val=\"Heading1\"/></w:pPr><w:r><w:rPr><w:b/></w:rPr><w:t>Title here</w:t></w:r></w:p>"
            + "<w:p w14:paraId=\"1\" xmlns:w14=\"x\"><w:r><w:t xml:space=\"preserve\">Hello </w:t></w:r><w:r><w:rPr><w:i/></w:rPr><w:t>big</w:t></w:r><w:r><w:t xml:space=\"preserve\"> world &amp; you</w:t></w:r></w:p>"
            + "<w:p><w:r><w:t>Picture:</w:t></w:r><w:r><w:drawing><wp:inline/></w:drawing></w:r></w:p>"
            + "<w:tbl><w:tr><w:tc><w:p><w:r><w:t>A1</w:t></w:r></w:p></w:tc><w:tc><w:p><w:r><w:t>B1</w:t></w:r></w:p></w:tc></w:tr></w:tbl>"
            + "<w:p><w:r><w:t>Tab</w:t><w:tab/><w:t>stop</w:t><w:br/><w:t>next</w:t></w:r></w:p>"
            + "<w:p><w:r><w:t>Box:</w:t></w:r><w:r><mc:AlternateContent><mc:Choice><w:drawing><w:txbxContent><w:p><w:r><w:t>inside</w:t></w:r></w:p></w:txbxContent></w:drawing></mc:Choice>"
            + "<mc:Fallback><w:pict><w:txbxContent><w:p><w:r><w:t>inside</w:t></w:r></w:p></w:txbxContent></w:pict></mc:Fallback></mc:AlternateContent></w:r><w:del w:id=\"5\"><w:r><w:delText>gone</w:delText></w:r></w:del></w:p>"
            + "<w:p/>"
            + "<w:p><w:pPr><w:pStyle w:val=\"ListParagraph\"/><w:numPr><w:ilvl w:val=\"0\"/><w:numId w:val=\"1\"/></w:numPr></w:pPr><w:r><w:t>item one</w:t></w:r></w:p>"
            + "<w:p><w:r><w:t>Last</w:t></w:r></w:p>"
            + "<w:sectPr><w:pgSz w:w=\"12240\"/></w:sectPr></w:body></w:document>";
    static final char P = Word.PIC;
    static final String LINES = "Title here\nHello big world & you\nPicture:" + P + "\nA1\nB1\nTab\tstop" + Word.BREAK + "next\nBox:" + P + "\n\nitem one\nLast";

    @Test public void paragraphsAreLines() {
        Word w = Word.parse(DOC);
        assertEquals(LINES, w.lines());
    }

    @Test public void nothingChangedIsTheSameFile() throws IOException {
        assertEquals(DOC, Word.parse(DOC).apply(LINES));
    }

    @Test public void onlyTheChangedCharactersAreTouched() throws IOException {
        String out = Word.parse(DOC).apply(LINES.replace("big world", "small world"));
        // the italic run takes the change; the runs around it are as they were
        assertTrue(out, out.contains("<w:r><w:t xml:space=\"preserve\">Hello </w:t></w:r><w:r><w:rPr><w:i/></w:rPr><w:t xml:space=\"preserve\">small</w:t></w:r><w:r><w:t xml:space=\"preserve\"> world &amp; you</w:t></w:r>"));
        assertEquals(DOC.length() + 2 + "<w:t xml:space=\"preserve\">".length() - "<w:t>".length(), out.length());
        // an edit across runs: the first run takes the new text, the others lose what was deleted
        out = Word.parse(DOC).apply(LINES.replace("Hello big world", "Hi planet"));
        assertTrue(out, out.contains("<w:t xml:space=\"preserve\">Hi planet</w:t></w:r><w:r><w:rPr><w:i/></w:rPr><w:t xml:space=\"preserve\"></w:t></w:r><w:r><w:t xml:space=\"preserve\"> &amp; you</w:t>"));
        assertEquals(LINES.replace("Hello big world", "Hi planet"), Word.parse(out).lines());
        // typed text joins the text before it
        out = Word.parse(DOC).apply(LINES.replace("Hello big", "Hello really big"));
        assertTrue(out, out.contains("<w:t xml:space=\"preserve\">Hello really </w:t></w:r><w:r><w:rPr><w:i/></w:rPr><w:t>big</w:t>"));
    }

    @Test public void escapesTabsAndBreaksAreWritten() throws IOException {
        String edited = LINES.replace("Last", "Last <b> & \"q\"\tcol" + Word.BREAK + "line");
        String out = Word.parse(DOC).apply(edited);
        assertTrue(out, out.contains("Last &lt;b&gt; &amp; \"q\"</w:t><w:tab/><w:t xml:space=\"preserve\">col</w:t><w:br/><w:t xml:space=\"preserve\">line</w:t>"));
        assertEquals(edited, Word.parse(out).lines());
        // a tab and a break deleted
        out = Word.parse(DOC).apply(LINES.replace("Tab\tstop" + Word.BREAK + "next", "Tabstopnext"));
        assertFalse(out, out.contains("<w:tab/>") || out.contains("<w:br/>"));
        assertEquals(LINES.replace("Tab\tstop" + Word.BREAK + "next", "Tabstopnext"), Word.parse(out).lines());
    }

    @Test public void charactersAFileCantHoldAreLeftOut() throws IOException {
        // half of a surrogate pair (an emoji cut in two), control characters, U+FFFF: left out, so a save never fails on them
        assertEquals("a\uD83D\uDE00b", Word.clean("a\uD83D\uDE00b"));
        assertEquals("ab|ab|a|b|ab|a\tb\nc", Word.clean("a\uD83Db|a\uDE00b|a\uD83D|\uDE00b|a\u0001\uFFFFb|a\tb\rc".replace("\r", "\n")));
        assertEquals("xy", Word.clean("x\uDE00\uD83Dy")); // a low half before a high one: not a pair
        String edited = LINES.replace("Last", "La\uD83Dst \uD83D\uDE00");
        String out = Word.parse(DOC).apply(edited);
        Word.wellFormed(out);
        assertEquals(LINES.replace("Last", "Last \uD83D\uDE00"), Word.parse(out).lines());
    }

    @Test public void addedLinesFollowTheParagraphBefore() throws IOException {
        // after a heading: a plain paragraph, as Word does
        String out = Word.parse(DOC).apply(LINES.replace("Title here\n", "Title here\nIntro\n"));
        assertTrue(out, out.contains("</w:p><w:p><w:pPr></w:pPr><w:r><w:t xml:space=\"preserve\">Intro</w:t></w:r></w:p><w:p w14:paraId"));
        // after a list item: another item of the list
        out = Word.parse(DOC).apply(LINES.replace("item one\n", "item one\nitem two\n"));
        assertTrue(out, out.contains("<w:p><w:pPr><w:pStyle w:val=\"ListParagraph\"/><w:numPr><w:ilvl w:val=\"0\"/><w:numId w:val=\"1\"/></w:numPr></w:pPr><w:r><w:t xml:space=\"preserve\">item two</w:t></w:r></w:p>"));
        // a paragraph split in two: both halves keep its formatting
        out = Word.parse(DOC).apply(LINES.replace("Hello big world & you", "Hello big\n world & you"));
        assertEquals(LINES.replace("Hello big world & you", "Hello big\n world & you"), Word.parse(out).lines());
        assertTrue(out, out.contains("<w:p><w:r><w:rPr><w:i/></w:rPr><w:t xml:space=\"preserve\"> world &amp; you</w:t></w:r></w:p>") == false); // takes the first run's
        // before the first line, and text typed into an empty paragraph
        out = Word.parse(DOC).apply("Top\n" + LINES.replace("Box:" + P + "\n\n", "Box:" + P + "\nfilled\n"));
        assertEquals("Top\n" + LINES.replace("Box:" + P + "\n\n", "Box:" + P + "\nfilled\n"), Word.parse(out).lines());
        assertTrue(out, out.contains("<w:p><w:r><w:t xml:space=\"preserve\">filled</w:t></w:r></w:p>"));
        assertTrue(out, out.startsWith(HEAD + "<w:p><w:pPr></w:pPr><w:r><w:t xml:space=\"preserve\">Top</w:t></w:r></w:p>"));
    }

    /** Text typed into some of many empty table cells is in those cells, in one save as in many (the saver gets only the lines). */
    @Test public void formsFilledIn() throws IOException {
        java.util.Random r = new java.util.Random(5);
        for (int it = 0; it < 600; it++) {
            int n = 2 + r.nextInt(12); java.util.List<String> want = new java.util.ArrayList<>(); StringBuilder x = new StringBuilder("<w:document xmlns:w=\"w\"><w:body><w:p><w:r><w:t>Form</w:t></w:r></w:p><w:tbl><w:tr>");
            for (int i = 0; i < n; i++) { String t = r.nextInt(3) == 0 ? "Name" + (r.nextBoolean() ? i : 0) : ""; want.add(t); x.append("<w:tc><w:p>").append(t.isEmpty() ? "" : "<w:r><w:t>" + t + "</w:t></w:r>").append("</w:p></w:tc>"); }
            Word w = Word.parse(x + "</w:tr></w:tbl><w:p/><w:p><w:r><w:t>End</w:t></w:r></w:p></w:body></w:document>"); String[] l = w.lines().split("\n", -1);
            for (int k = 1 + r.nextInt(4); k > 0; k--) { int i = r.nextInt(n); want.set(i, want.get(i) + "v" + r.nextInt(3)); l[i + 1] = want.get(i); }
            String typed = String.join("\n", l) + (r.nextBoolean() ? "\nmore" : ""), out = w.apply(typed);
            assertEquals(typed, Word.parse(out).lines());
            java.util.regex.Matcher c = java.util.regex.Pattern.compile("(?s)<w:tc>(.*?)</w:tc>").matcher(out);
            for (int i = 0; i < n; i++) { assertTrue(c.find()); assertEquals(typed, want.get(i), c.group(1).replaceAll("<[^>]*>", "")); assertEquals(1, c.group(1).split("<w:p[ >/]", -1).length - 1); }
        }
    }
    /** Each paragraph keeps its own style whatever is added, changed and deleted around it, in long documents too. */
    @Test(timeout = 60000) public void stylesStayWithTheirParagraphs() throws IOException {
        for (int n : new int[]{30, 4000}) {
            StringBuilder x = new StringBuilder("<w:document xmlns:w=\"w\"><w:body>");
            for (int i = 0; i < n; i++) x.append("<w:p><w:pPr><w:pStyle w:val=\"S").append(i).append("\"/></w:pPr>").append(i % 5 == 0 ? "" : "<w:r><w:t>" + i + " is a line</w:t></w:r>").append("</w:p>");
            Word w = Word.parse(x + "<w:sectPr/></w:body></w:document>"); java.util.List<String> l = new java.util.ArrayList<>(java.util.List.of(w.lines().split("\n", -1)));
            l.set(n - 1, l.get(n - 1) + " at the end"); l.set(n / 2 + 1, "changed to something else"); l.remove(n / 3); l.add(2, "added"); l.set(1, l.get(1) + " too");
            String typed = String.join("\n", l); Word g = Word.parse(w.apply(typed)); assertEquals(typed, g.lines());
            for (int i = 0; i < g.ps.length; i++) { String p = g.xml.substring(g.ps[i], g.pe[i]), t = g.text[i]; if (t.contains(" is a line")) assertTrue(p, p.contains("\"S" + t.substring(0, t.indexOf(' ')) + "\"")); if (t.startsWith("changed")) assertTrue(p, p.contains("\"S" + (n / 2 + 1) + "\"")); }
        }
        Word w = Word.parse("<w:document xmlns:w=\"w\"><w:body><w:p><w:r><w:t>a</w:t></w:r></w:p><w:p/><w:p/><w:sectPr/></w:body></w:document>");
        assertEquals("a\n", Word.parse(w.apply("a\n")).lines()); // one of two empty lines at the end deleted: the one that can go
    }
    /** A line that has to stay (a cell's only one) is no reason for the lines after it to get each other's look. */
    @Test public void looksAfterALineThatStays() throws IOException {
        Word w = Word.parse("<w:document xmlns:w=\"w\"><w:body><w:tbl><w:tr><w:tc><w:p><w:r><w:t>cell</w:t></w:r></w:p></w:tc></w:tr></w:tbl><w:p><w:r><w:t>one</w:t></w:r></w:p><w:p><w:r><w:t>two</w:t></w:r></w:p></w:body></w:document>");
        Word g = Word.parse(w.apply("one\ntwo", new Word.Fmt() {
            @Override public int[][] want(int line) { int[][] f = new int[Word.KINDS][3]; java.util.Arrays.fill(f[Word.SIZE], 20); if (line == 0) java.util.Arrays.fill(f[Word.B], 1); return f; }
            @Override public String style(int line) { return null; }
        }));
        assertEquals("\none\ntwo", g.lines()); assertEquals(1, looks(g, 1)[Word.B][0]); assertEquals(0, looks(g, 2)[Word.B][0]);
    }

    @Test public void deletedLinesKeepWhatIsNotText() throws IOException {
        // a plain paragraph goes; one that held a picture or a text box stays, empty (the picture, a character of its line, goes with it); the last of a cell stays
        String edited = LINES.replace("Hello big world & you\nPicture:" + P + "\nA1\n", "").replace("Box:" + P + "\n", "");
        String out = Word.parse(DOC).apply(edited);
        assertEquals("Title here\n\n\nB1\nTab\tstop" + Word.BREAK + "next\n\n\nitem one\nLast", Word.parse(out).lines());
        assertFalse(out.contains("Hello") || out.contains("<w:drawing>") || out.contains("<w:t>inside</w:t>") || out.contains("mc:AlternateContent"));
        assertTrue(out.contains("<w:delText>gone</w:delText>"));
        assertTrue(out, out.contains("<w:tc><w:p><w:r><w:t xml:space=\"preserve\"></w:t></w:r></w:p></w:tc>"));
        // only the text deleted: the pictures stay
        out = Word.parse(DOC).apply(LINES.replace("Picture:" + P, "" + P).replace("Box:" + P, "" + P));
        assertTrue(out.contains("<w:drawing><wp:inline/></w:drawing>") && out.contains("<w:t>inside</w:t>"));
        // everything deleted: the section break and the paragraphs that must stay are kept
        out = Word.parse(DOC).apply("");
        assertTrue(out.contains("<w:sectPr>") && out.contains("<w:tc><w:p>") && !out.contains("<w:drawing>"));
        Word.wellFormed(out);
    }

    @Test public void picturesMoveWithTheirCharacter() throws IOException {
        // the picture cut from its line and put at the end of the last: the same drawing, now there
        String edited = LINES.replace("Picture:" + P, "Picture:").replace("\nLast", "\nLast " + P);
        String out = Word.parse(DOC).apply(edited);
        assertEquals(edited, Word.parse(out).lines());
        assertTrue(out, out.contains("Last </w:t><w:drawing><wp:inline/></w:drawing><w:t xml:space=\"preserve\"></w:t>"));
        assertEquals(1, out.split("<w:drawing><wp:inline/>", -1).length - 1);
        // a paragraph split before its picture: the picture goes to the new paragraph
        edited = LINES.replace("Picture:" + P, "Picture:\n" + P);
        out = Word.parse(DOC).apply(edited);
        assertEquals(edited, Word.parse(out).lines());
        // pictures can't be made: a pasted copy is left out
        edited = LINES.replace("\nLast", "\nLast" + P + P);
        out = Word.parse(DOC).apply(edited);
        assertEquals(LINES, Word.parse(out).lines());
    }

    /** The looks of a line as they are, for a Fmt that changes some. */
    static int[][] looks(Word w, int line) { return w.looks(w.xml.substring(w.ps[line], w.pe[line])); }

    @Test public void formattingIsWrittenWhereItChanged() throws IOException {
        Word w = Word.parse(DOC);
        int[][] f = looks(w, 1); // "Hello big world & you": Hello is plain, big italic
        assertEquals(1, f[Word.I][6]); assertEquals(0, f[Word.I][5]); assertEquals(20, f[Word.SIZE][0]); // no styles part: Word's 10 points
        for (int k = 0; k < 5; k++) f[Word.B][k] = 1;                               // Hello bold
        for (int k = 6; k < 9; k++) { f[Word.I][k] = 0; f[Word.COLOR][k] = 0xFFFF0000; } // big not italic, red
        for (int k = 18; k < 21; k++) f[Word.SIZE][k] = 28;                          // you 14 points
        int[][] want = f;
        String out = w.apply(LINES, new Word.Fmt() {
            @Override public int[][] want(int line) { return line == 1 ? want : null; }
            @Override public String style(int line) { return line == 0 ? "Heading1" : null; }
        });
        assertEquals(LINES, Word.parse(out).lines());
        assertTrue(out, out.contains("<w:r><w:rPr><w:b/><w:bCs/></w:rPr><w:t xml:space=\"preserve\">Hello</w:t></w:r><w:r><w:t xml:space=\"preserve\"> </w:t></w:r>"));
        assertTrue(out, out.contains("<w:r><w:rPr><w:i w:val=\"0\"/><w:iCs w:val=\"0\"/><w:color w:val=\"FF0000\"/></w:rPr><w:t>big</w:t></w:r>"));
        assertTrue(out, out.contains("<w:t xml:space=\"preserve\"> world &amp; </w:t></w:r><w:r><w:rPr><w:sz w:val=\"28\"/><w:szCs w:val=\"28\"/></w:rPr><w:t xml:space=\"preserve\">you</w:t></w:r>"));
        assertTrue(out, out.contains("<w:pStyle w:val=\"Heading1\"/>"));
        Word back = Word.parse(out); int[][] g = looks(back, 1);
        for (int j = 0; j < Word.KINDS; j++) assertTrue("kind " + j, java.util.Arrays.equals(want[j], g[j])); // read back as wanted
        // the same looks again: nothing to change
        assertEquals(out, back.apply(back.lines(), new Word.Fmt() {
            @Override public int[][] want(int line) { return looks(back, line); }
            @Override public String style(int line) { return null; }
        }));
    }

    @Test public void stylesTheDocumentLacksAreAdded() {
        Word w = Word.parse(DOC);
        w.styles = "<w:styles xmlns:w=\"x\"><w:style w:type=\"paragraph\" w:default=\"1\" w:styleId=\"Normal\"><w:name w:val=\"Normal\"/></w:style><w:style w:type=\"paragraph\" w:styleId=\"Kop1\"><w:name w:val=\"heading 1\"/></w:style></w:styles>";
        w.look = new Docs.Look(w.styles, "");
        assertEquals("Kop1", w.styleId("heading 1")); // a translated Word's own id
        assertFalse(w.stylesChanged);
        assertEquals("Heading2", w.styleId("heading 2"));
        assertTrue(w.stylesChanged && w.styles.contains("<w:style w:type=\"paragraph\" w:styleId=\"Heading2\"><w:name w:val=\"heading 2\"/><w:basedOn w:val=\"Normal\"/>"));
        assertEquals(30, Docs.toInt(w.look.styled(2, "Heading2", null).get("sz"), 0));
        assertEquals("<w:p><w:pPr><w:pStyle w:val=\"Heading2\"/><w:jc w:val=\"center\"/></w:pPr></w:p>", Word.style("<w:p><w:pPr><w:pStyle w:val=\"Title\"/><w:jc w:val=\"center\"/></w:pPr></w:p>", "Heading2"));
        assertEquals("<w:p><w:pPr></w:pPr></w:p>", Word.style("<w:p><w:pPr><w:pStyle w:val=\"Title\"/></w:pPr></w:p>", null));
        assertEquals("<w:p><w:pPr><w:pStyle w:val=\"Title\"/></w:pPr><w:r/></w:p>", Word.style("<w:p><w:r/></w:p>", "Title"));
    }

    @Test public void documentsWithoutParagraphsOrBadResultsAreRefused() {
        try { Word.parse(HEAD + "</w:body></w:document>").apply("x"); fail(); } catch (IOException e) { assertTrue(e.getMessage().contains("no paragraphs")); }
        try { Word.wellFormed("<a><b></a>"); fail(); } catch (IOException e) { assertTrue(e.getMessage().contains("not be valid")); }
    }

    @Test public void theFileKeepsEveryOtherPart() throws IOException {
        File f = File.createTempFile("word", ".docx"); f.deleteOnExit();
        try (ZipOutputStream z = new ZipOutputStream(new FileOutputStream(f))) {
            for (String[] e : new String[][]{{"[Content_Types].xml", "<Types/>"}, {Word.PART, DOC}, {"word/media/image1.png", "PNGDATA"}}) {
                z.putNextEntry(new ZipEntry(e[0])); z.write(e[1].getBytes(StandardCharsets.UTF_8)); z.closeEntry();
            }
        }
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        try (ZipFile z = new ZipFile(f)) { String d = Word.read(z); assertEquals(DOC, d); Word.write(z, o, Word.parse(d).apply(LINES + "\nmore")); }
        Files.write(f.toPath(), o.toByteArray());
        try (ZipFile z = new ZipFile(f)) {
            assertEquals("[Content_Types].xml", z.entries().nextElement().getName());
            assertEquals(LINES + "\nmore", Word.parse(Word.read(z)).lines());
            assertEquals("PNGDATA", new String(z.getInputStream(z.getEntry("word/media/image1.png")).readAllBytes(), StandardCharsets.UTF_8));
        }
    }

    /** With WORD_IN set (a .docx): its lines, edited by WORD_EDIT's rule, saved to WORD_OUT, for checking in Word or LibreOffice. */
    @Test public void externalFile() throws IOException {
        String in = System.getenv("WORD_IN"), out = System.getenv("WORD_OUT");
        if (in == null || out == null) return;
        try (ZipFile z = new ZipFile(in); FileOutputStream o = new FileOutputStream(out)) {
            Word w = Word.parse(Word.read(z));
            String t = w.lines(), e = t.replaceFirst("(?m)^(.*)$", "EDITED $1") + "\nAdded at the end";
            Word.write(z, o, w.apply(e));
            Files.writeString(new File(out + ".lines.txt").toPath(), e);
        }
    }
    static Word.Fmt pics(int... ids) {
        return new Word.Fmt() {
            @Override public int[][] want(int line) { return null; }
            @Override public String style(int line) { return null; }
            @Override public int[] pics() { return ids; }
        };
    }
    static String art(String n) { return "<w:r><w:drawing><wp:inline><wp:docPr id=\"" + n + "\"/></wp:inline></w:drawing></w:r>"; }
    static String order(String x) { StringBuilder b = new StringBuilder(); for (java.util.regex.Matcher m = java.util.regex.Pattern.compile("docPr id=\"(\\w)|(</w:p>)").matcher(x); m.find(); ) b.append(m.group(1) != null ? m.group(1) : "/"); return b.toString(); }
    /** Two pictures next to each other look the same in a line's text: the one deleted has to go, and one moved has to be the one that moves. */
    @Test public void eachPictureStaysItself() throws IOException {
        Word w = Word.parse(HEAD + "<w:p>" + art("a") + art("b") + "<w:r><w:t>x</w:t></w:r>" + art("c") + "</w:p><w:p><w:r><w:t>y</w:t></w:r></w:p></w:body></w:document>");
        assertEquals("\uFFFC\uFFFCx\uFFFC\ny", w.lines());
        assertEquals("bc//", order(w.apply("\uFFFCx\uFFFC\ny", pics(1, 2))));          // the first deleted
        assertEquals("ac//", order(w.apply("\uFFFCx\uFFFC\ny", pics(0, 2))));          // the second
        assertEquals("ca/b/", order(w.apply("\uFFFC\uFFFCx\ny\uFFFC", pics(2, 0, 1)))); // moved about
        assertEquals("ab/c/", order(w.apply("\uFFFC\uFFFC\n\uFFFCy", pics(0, 1, 2))));
        assertEquals("ac/b/", order(w.apply("\uFFFC\uFFFCx\ny\uFFFC", pics(0, 2, -1)))); // one that came back with Undo: the one that is missing
        assertEquals("a//", order(w.apply("\uFFFCx\ny", pics(0))));
        assertEquals("abc//", order(w.apply("\uFFFC\uFFFCx\uFFFC\ny\uFFFC", pics(0, 1, 2, 1)))); // none can be made
        String emoji = HEAD + "<w:p><w:r><w:t>\uD83D\uDE00\uE000</w:t></w:r>" + art("a") + art("b") + "</w:p></w:body></w:document>"; // text beyond the first plane, and of the private-use area
        assertEquals("b/", order(Word.parse(emoji).apply("\uD83D\uDE01\uE000\uFFFC", pics(1))));
        assertEquals("\uD83D\uDE01\uE000\uFFFC", Word.parse(Word.parse(emoji).apply("\uD83D\uDE01\uE000\uFFFC", pics(1))).lines());
    }
    /** Signs of symbol fonts: kept as they are in the file, shown as what they look like, and what is typed beside them stays plain text. */
    @Test public void symbolsWhileEditing() throws IOException {
        String wing = "<w:rPr><w:rFonts w:ascii=\"Wingdings\" w:hAnsi=\"Wingdings\"/><w:b/></w:rPr>", tick = "<w:sym w:font=\"Wingdings\" w:char=\"F0FC\"/>";
        Word w = Word.parse(HEAD + "<w:p><w:r>" + tick + "</w:r><w:r><w:t>done</w:t></w:r></w:p><w:p><w:r>" + wing + "<w:t>\uF0FE\uF0A8</w:t></w:r></w:p><w:p><w:r><w:t>end</w:t></w:r></w:p></w:body></w:document>");
        assertEquals("\uFFFCdone\n\uF0FE\uF0A8\nend", w.lines());
        assertEquals("[✔, null, null, null, null]", java.util.Arrays.toString(w.signs(0))); assertEquals("[☑, ◻]", java.util.Arrays.toString(w.signs(1))); assertEquals(null, w.signs(2));
        assertTrue(w.apply("\uFFFCdone\n\uF0FE\uF0A8\nend!").contains(tick));
        for (String e : new String[]{"\uFFFCdone\n\uF0FE to do\uF0A8\nend", "\uFFFCdone\nto do\uF0FE\uF0A8\nend", "\uFFFCdone\n\uF0FE\uF0A8to do\nend", "\uFFFCdone\nto do\nend", "\uFFFCdone\n\uF0FE\nto do\uF0A8\nend", "\uFFFCto dodone\n\uF0FE\uF0A8\nend"}) {
            Word n = Word.parse(w.apply(e)); assertEquals(e, n.lines());
            for (int i = 0; i < n.text.length; i++) {
                String[] s = n.signs(i); String t = n.text[i];
                for (int k = 0; k < t.length(); k++) assertEquals(e + " " + i + ":" + k, t.charAt(k) == '\uF0FE' ? "☑" : t.charAt(k) == '\uF0A8' ? "◻" : t.charAt(k) == Word.PIC ? "✔" : null, s == null ? null : s[k]);
            }
        }
        assertFalse(w.apply("\n\uF0FE\uF0A8\nend").contains(tick)); // deleted, and its line can go
        assertEquals("\uF0FE\uF0A8\nend", Word.parse(w.apply("\uF0FE\uF0A8\nend")).lines());
    }
    /** Typing at the start of a paragraph without properties of its own that holds a text box: the box's paragraph has some, inside it. */
    @Test public void propertiesOfATextBoxAreNotTheParagraphs() throws IOException {
        String box = "<w:r><w:pict><w:txbxContent><w:p><w:pPr><w:jc w:val=\"center\"/></w:pPr><w:r><w:rPr><w:b/></w:rPr><w:t>in</w:t></w:r></w:p></w:txbxContent></w:pict></w:r>";
        Word w = Word.parse(HEAD + "<w:p>" + box + "</w:p></w:body></w:document>");
        assertEquals("\uFFFC", w.lines()); assertEquals(0, w.paraLook(w.xml.substring(w.ps[0], w.pe[0]))[0]);
        String x = w.apply("typed\uFFFC"); assertEquals("typed\uFFFC", Word.parse(x).lines()); assertTrue(x, x.contains("<w:p><w:r><w:t xml:space=\"preserve\">typed</w:t></w:r>" + box));
    }
    /** Typing between two tabs, breaks or pictures of one run goes there, not after the run. */
    @Test public void typingInsideARunWithoutText() throws IOException {
        Word w = Word.parse(HEAD + "<w:p><w:r><w:tab/><w:tab/><w:br/></w:r></w:p></w:body></w:document>");
        for (String e : new String[]{"\tx\t\u21B5", "\t\tx\u21B5", "x\t\t\u21B5", "\t\t\u21B5x"}) assertEquals(e, Word.parse(w.apply(e)).lines());
    }
    /** Some programs write a byte order mark at the start of the document part: it is read, edited and saved all the same. */
    @Test public void byteOrderMark() throws IOException {
        Word w = Word.parse("\uFEFF<?xml version=\"1.0\" encoding=\"UTF-8\"?><w:document xmlns:w=\"w\"><w:body><w:p><w:r><w:t>one</w:t></w:r></w:p></w:body></w:document>");
        assertEquals("two", Word.parse(w.apply("two")).lines());
    }
}
