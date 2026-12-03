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
    static final String LINES = "Title here\nHello big world & you\nPicture:\nA1\nB1\nTab\tstop" + Word.BREAK + "next\nBox:\n\nitem one\nLast";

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
        out = Word.parse(DOC).apply("Top\n" + LINES.replace("Box:\n\n", "Box:\nfilled\n"));
        assertEquals("Top\n" + LINES.replace("Box:\n\n", "Box:\nfilled\n"), Word.parse(out).lines());
        assertTrue(out, out.contains("<w:p><w:r><w:t xml:space=\"preserve\">filled</w:t></w:r></w:p>"));
        assertTrue(out, out.startsWith(HEAD + "<w:p><w:pPr></w:pPr><w:r><w:t xml:space=\"preserve\">Top</w:t></w:r></w:p>"));
    }

    @Test public void deletedLinesKeepWhatIsNotText() throws IOException {
        // a plain paragraph goes; one with a picture keeps it; one with a text box keeps the box; the last of a cell stays
        String edited = LINES.replace("Hello big world & you\nPicture:\nA1\n", "").replace("Box:\n", "");
        String out = Word.parse(DOC).apply(edited);
        assertEquals("Title here\n\n\nB1\nTab\tstop" + Word.BREAK + "next\n\n\nitem one\nLast", Word.parse(out).lines());
        assertFalse(out.contains("Hello"));
        assertTrue(out.contains("<w:drawing><wp:inline/></w:drawing>") && out.contains("<w:t>inside</w:t>") && out.contains("<w:delText>gone</w:delText>"));
        assertTrue(out, out.contains("<w:tc><w:p><w:r><w:t xml:space=\"preserve\"></w:t></w:r></w:p></w:tc>"));
        // everything deleted: the section break and the paragraphs that must stay are kept
        out = Word.parse(DOC).apply("");
        assertTrue(out.contains("<w:sectPr>") && out.contains("<w:drawing>") && out.contains("<w:tc><w:p>"));
        Word.wellFormed(out);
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
}
