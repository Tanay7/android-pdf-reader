package io.github.tanay7.reader;

import static org.junit.Assert.*;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/** The stream every save goes through: what it leaves of a file when a save ends well, and when it doesn't. */
public class UiTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    /** A file holding old, and a stream that writes it from its start without emptying it first (as Android's "w" opens a document). */
    private File file(String old) throws IOException { File f = tmp.newFile(); Files.write(f.toPath(), old.getBytes(StandardCharsets.UTF_8)); return f; }
    private static FileOutputStream over(File f) throws IOException { return new FileOutputStream(new RandomAccessFile(f, "rw").getFD()); }
    private static String text(File f) throws IOException { return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8); }
    /** An Out that notes what it would remove instead of asking Android to. */
    private static Ui.Out out(OutputStream o, boolean chosen, List<String> removed) {
        return new Ui.Out(o, null, null, chosen) { @Override void remove(boolean partly) { removed.add(partly ? "partly written" : "not written"); } };
    }

    @Test public void aSavedFileEndsWhereTheWritingDid() throws IOException {
        List<String> removed = new ArrayList<>();
        File f = file("a longer file that was there before");
        try (Ui.Out o = out(over(f), true, removed)) { o.write("short".getBytes(StandardCharsets.UTF_8)); o.done(); }
        assertEquals("short", text(f)); assertTrue(removed.isEmpty()); // (with plain "w" and nothing more: "shortger file that was there before")
        try (Ui.Out o = out(over(f), false, removed)) { o.write("longer than it was".getBytes(StandardCharsets.UTF_8)); o.write('!'); o.done(); }
        assertEquals("longer than it was!", text(f));
        try (Ui.Out o = out(over(f), false, removed)) { o.done(); } // everything deleted, then saved: an empty file
        assertEquals("", text(f)); assertTrue(removed.isEmpty());
    }

    @Test public void aFailedSaveLosesNoMoreThanItWrote() throws IOException {
        List<String> removed = new ArrayList<>();
        // nothing written (the save failed before it began): the file is as it was; one picked in the save screen is removed only if empty
        File f = file("was there before");
        try (Ui.Out o = out(over(f), true, removed)) { assertNotNull(o); }
        assertEquals("was there before", text(f)); assertEquals(List.of("not written"), removed);
        // failed part-way: not cut (the rest of the old file is no worse than none), and a picked file is removed as incomplete
        removed.clear();
        try (Ui.Out o = out(over(f), true, removed)) { o.write("new".getBytes(StandardCharsets.UTF_8)); }
        assertEquals("new there before", text(f)); assertEquals(List.of("partly written"), removed);
        // the file that is open (not one picked for this save) is never removed
        removed.clear();
        try (Ui.Out o = out(over(f), false, removed)) { o.write("x".getBytes(StandardCharsets.UTF_8)); }
        try (Ui.Out o = out(over(f), false, removed)) { assertNotNull(o); }
        assertTrue(removed.isEmpty());
        // an error on closing is a failed save, even after done()
        OutputStream bad = new ByteArrayOutputStream() { @Override public void close() throws IOException { throw new IOException("no space left"); } };
        Ui.Out o = out(bad, true, removed); o.write(1); o.done();
        try { o.close(); fail("the error is passed on"); } catch (IOException e) { assertEquals("no space left", e.getMessage()); }
        assertEquals(List.of("partly written"), removed);
        o.close(); assertEquals(1, removed.size()); // closed once
    }

    @Test public void streamsThatAreNotFilesAreWrittenAsTheyAre() throws IOException {
        List<String> removed = new ArrayList<>();
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        try (Ui.Out o = out(b, true, removed)) { o.write("pipe".getBytes(StandardCharsets.UTF_8), 1, 3); o.flush(); o.done(); }
        assertEquals("ipe", b.toString("UTF-8")); assertTrue(removed.isEmpty());
        assertEquals("java.lang.IllegalStateException", Ui.why(new IllegalStateException())); assertEquals("why", Ui.why(new IOException("why")));
    }

    /** The files every save and page tool works in: each its own; those of a stopped app, and earlier versions' ones, go. */
    @Test public void workingFiles() throws java.io.IOException {
        java.io.File cache = java.nio.file.Files.createTempDirectory("cache").toFile();
        java.io.File old = new java.io.File(cache, "slides/x.pptx"), save = new java.io.File(cache, "save123.pdf"), other = new java.io.File(cache, "thumbs.bin");
        assertTrue(old.getParentFile().mkdir() && old.createNewFile() && save.createNewFile() && other.createNewFile());
        java.io.File a = Ui.temp(cache, ".pdf"), b = Ui.temp(cache, ".docx");
        assertTrue(a.isFile() && b.isFile() && !a.equals(b) && a.getName().endsWith(".pdf") && b.getName().endsWith(".docx"));
        assertTrue(!old.exists() && !save.exists() && other.exists());
        java.io.File left = new java.io.File(a.getParentFile(), "work0.pdf"); assertTrue(left.createNewFile());
        java.io.File d = Ui.temp(cache, ".txt");
        assertTrue(!left.exists() && a.exists() && b.exists() && d.exists()); // what is in use stays
        for (java.io.File f : new java.io.File[]{a, b, d, a.getParentFile(), other, cache}) assertTrue(f.delete());
    }
}
