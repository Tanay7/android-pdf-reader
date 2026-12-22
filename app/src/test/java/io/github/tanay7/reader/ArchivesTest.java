package io.github.tanay7.reader;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.zip.GZIPInputStream;
import org.junit.Test;

/** Tar listings (files made by Python's tarfile in GNU, POSIX and ustar formats), natural order, safe names, and which viewer opens what. */
public class ArchivesTest {
    static File unpack(String res) throws IOException {
        File f = File.createTempFile("tarlist", ".tar");
        f.deleteOnExit();
        try (InputStream in = new GZIPInputStream(ArchivesTest.class.getResourceAsStream("/docs/" + res))) { Files.write(f.toPath(), in.readAllBytes()); }
        return f;
    }
    static String names(List<Object[]> l) { StringBuilder b = new StringBuilder(); for (Object[] e : l) b.append(e[0]).append(" (").append(e[1]).append(")\n"); return b.toString(); }

    @Test public void tarListings() throws IOException {
        String longName = "folder/" + "very-long-folder-name-".repeat(6) + "/file.txt";
        for (String fmt : new String[]{"gnu", "pax", "ustar"}) {
            try (RandomAccessFile r = new RandomAccessFile(unpack(fmt + ".tar.gz"), "r")) {
                List<Object[]> l = Archives.tar(r); // the folder and the link are left out
                String want = "folder/page 10.txt (4)\nfolder/page 2.txt (4)\n" + (fmt.equals("ustar") ? "prefix-part/".repeat(9) + "name.txt" : longName) + " (1000)\n"
                        + (fmt.equals("pax") ? "Grüße/日本.txt (10)\n" : "");
                assertEquals(fmt, want, names(l));
                Object[] two = l.get(1);
                try (InputStream in = Archives.part(r, (Long) two[2], (Long) two[1])) { assertEquals("two\n", new String(in.readAllBytes(), StandardCharsets.US_ASCII)); }
                try (InputStream in = Archives.part(r, (Long) l.get(2)[2], (Long) l.get(2)[1])) { assertEquals("x".repeat(1000), new String(in.readAllBytes(), StandardCharsets.US_ASCII)); }
            }
        }
    }

    @Test(timeout = 30000) public void damagedTarsStopCleanly() throws IOException {
        byte[] good = Files.readAllBytes(unpack("pax.tar.gz").toPath());
        Random rnd = new Random(5);
        File f = File.createTempFile("damaged", ".tar");
        f.deleteOnExit();
        for (int k = 0; k < 300; k++) {
            byte[] b = good.clone();
            for (int j = rnd.nextInt(16) + 1; j > 0; j--) b[rnd.nextInt(2048)] = (byte) rnd.nextInt(256);
            if (k % 3 == 0) b = Arrays.copyOf(b, rnd.nextInt(b.length));
            Files.write(f.toPath(), b);
            try (RandomAccessFile r = new RandomAccessFile(f, "r")) { for (Object[] e : Archives.tar(r)) assertTrue((Long) e[1] >= 0 && (Long) e[2] + (Long) e[1] <= b.length); }
            catch (IOException expected) { }
        }
    }

    @Test public void naturalOrder() {
        List<String> l = new ArrayList<>(List.of("page 10.jpg", "page 2.jpg", "page 1.jpg", "cover.jpg", "page 02a.jpg", "Page 3.jpg", "img 100000000000000000000", "img 99999999999999999999"));
        l.sort(Archives::natural);
        assertEquals(List.of("cover.jpg", "img 99999999999999999999", "img 100000000000000000000", "page 1.jpg", "page 2.jpg", "page 02a.jpg", "Page 3.jpg", "page 10.jpg"), l);
    }

    @Test public void naturalOrderIsOneOrderWhateverTheDigits() {
        String[] parts = {"", "1", "2", "10", "010", "\u0661\u0660", "\u0663", "a", "Z", "/", ":", "-", "\u0e53", "\u7b2c"}; // digits of other scripts too
        List<String> all = new ArrayList<>();
        for (String a : parts) for (String b : parts) for (String c : new String[]{"", "x", "5"}) all.add(a + b + c);
        for (String a : all) for (String b : all) {
            int ab = Archives.natural(a, b);
            assertEquals(a + " " + b, Integer.signum(ab), -Integer.signum(Archives.natural(b, a)));
            for (int i = 0; i < all.size(); i += 7) if (ab <= 0 && Archives.natural(b, all.get(i)) <= 0) assertTrue(a + " " + b + " " + all.get(i), Archives.natural(a, all.get(i)) <= 0);
        }
        assertTrue(Archives.natural("page \u0662", "page \u0661\u0660") < 0); // 2 before 10 there too
        assertEquals(0, Archives.natural("a01", "a1"));
    }

    /** One tar header: name, type and size (in octal digits, or as a binary number), with the ustar mark. */
    static byte[] head(String name, char type, long size, boolean octal) {
        byte[] h = new byte[512], n = name.getBytes(StandardCharsets.UTF_8);
        System.arraycopy(n, 0, h, 0, n.length); h[156] = (byte) type;
        if (octal) System.arraycopy(String.format("%011o", size).getBytes(StandardCharsets.US_ASCII), 0, h, 124, 11);
        else { h[124] = (byte) 0x80; for (int i = 0; i < 8; i++) h[135 - i] = (byte) (size >>> 8 * i); }
        System.arraycopy("ustar".getBytes(StandardCharsets.US_ASCII), 0, h, 257, 5);
        return h;
    }
    static byte[] pad(String s) { byte[] b = s.getBytes(StandardCharsets.UTF_8); return Arrays.copyOf(b, (b.length + 511) / 512 * 512); }
    static List<Object[]> tar(byte[]... parts) throws IOException {
        java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream(); for (byte[] p : parts) o.write(p);
        File f = File.createTempFile("made", ".tar"); f.deleteOnExit(); Files.write(f.toPath(), o.toByteArray());
        try (RandomAccessFile r = new RandomAccessFile(f, "r")) { return Archives.tar(r); }
    }
    @Test public void tarSizesFromExtendedHeadersAndOnesThatCantBe() throws IOException {
        // a file whose size its own header can't hold (over 8 GB: 0 there) has it in the extended header before it
        List<Object[]> l = tar(head("x", 'x', 13, true), pad("13 size=700\n"), head("big.bin", '0', 0, true), new byte[1024], head("after.txt", '0', 3, true), pad("abc"), new byte[1024]);
        assertEquals("big.bin (700)\nafter.txt (3)\n", names(l));
        assertEquals("a.txt (1)\n", names(tar(head("a.txt", '0', 1, true), pad("a"), head("bad", '0', Long.MAX_VALUE, false), new byte[1024]))); // past the end (and past what adding to it holds)
        assertEquals("a.txt (1)\n", names(tar(head("old folder/", (char) 0, 0, true), head("a.txt", (char) 0, 1, true), pad("a"), new byte[1024]))); // folders as old tar marked them
    }

    @Test public void safeNamesStayInside() {
        assertEquals(List.of("etc", "passwd"), Archives.safePath("../../etc/passwd"));
        assertEquals("passwd", Archives.safeName("../../etc/passwd"));
        assertEquals(List.of("a", "b", "c.txt"), Archives.safePath("a/./b/../c.txt"));
        assertEquals(List.of("C_", "dir", "x.txt"), Archives.safePath("C:\\dir\\x.txt"));
        assertEquals("a_b_c.txt", Archives.safeName("a\u0001b|c.txt"));
        assertEquals("file", Archives.safeName("/../"));
        String n = Archives.safeName("n".repeat(300) + ".jpeg");
        assertEquals(120, n.length());
        assertTrue(n.endsWith("n.jpeg"));
        for (String c : new String[]{"\u0939", "\u65e5", "\uD83D\uDE00", "\u00e9"}) for (int k : new int[]{79, 80, 81, 100, 121, 300}) { // 2 to 4 bytes a character: a file name holds 255 bytes
            String m = Archives.safeName(c.repeat(k) + ".docx");
            assertTrue(m, m.endsWith(".docx") && m.length() <= 120 && m.getBytes(StandardCharsets.UTF_8).length <= 240 && m.indexOf('?') < 0);
            assertEquals(m, new String(m.getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8)); // no half of an emoji
        }
        assertEquals("\u65e5".repeat(75) + ".docx", Archives.safeName("\u65e5".repeat(75) + ".docx")); // short enough: whole
        assertTrue(Archives.picture("Pages/001.JPG") && Archives.picture("x.webp") && !Archives.picture("notes.txt"));
        assertTrue(Archives.clutter("__MACOSX/a/._b.jpg") && Archives.clutter("comic/._001.jpg") && Archives.clutter("x/Thumbs.db") && !Archives.clutter("comic/001.jpg"));
    }

    @Test public void folderListingReadsEachFileOnceAndSortsAsBefore() throws Exception {
        java.io.File dir = java.nio.file.Files.createTempDirectory("list").toFile();
        try {
            java.util.Random rnd = new java.util.Random(3);
            java.util.List<java.io.File> plain = new java.util.ArrayList<>();
            for (int i = 0; i < 300; i++) {
                java.io.File f = new java.io.File(dir, (rnd.nextBoolean() ? "B" : "a") + i + (i % 7 == 0 ? "" : ".pdf"));
                if (i % 7 == 0) assertTrue(f.mkdir()); else java.nio.file.Files.write(f.toPath(), new byte[rnd.nextInt(5000)]);
                assertTrue(f.setLastModified(1_600_000_000_000L + rnd.nextInt(1_000_000) * 1000L));
                plain.add(f);
            }
            for (int by = 0; by < 3; by++) {
                java.util.List<java.io.File> a = new java.util.ArrayList<>(plain), b = new java.util.ArrayList<>();
                for (java.io.File f : plain) {
                    java.io.File e = MainActivity.Entry.of(f);
                    assertTrue(e instanceof MainActivity.Entry); assertEquals(f, e);
                    assertEquals(f.isDirectory(), e.isDirectory()); assertEquals(f.isFile(), e.isFile()); assertEquals(f.lastModified(), e.lastModified());
                    if (f.isFile()) assertEquals(f.length(), e.length());
                    b.add(e);
                }
                a.sort(MainActivity.order(java.io.File::isDirectory, java.io.File::getName, java.io.File::lastModified, java.io.File::length, by));
                b.sort(MainActivity.order(java.io.File::isDirectory, java.io.File::getName, java.io.File::lastModified, java.io.File::length, by));
                assertEquals(a, b); // the same order as asking the files themselves
            }
            java.io.File gone = new java.io.File(dir, "missing.pdf");
            assertSame(gone, MainActivity.Entry.of(gone)); // can't be read: the file itself
            assertEquals(dir, MainActivity.parentOf(new java.io.File(dir, "sub"), java.util.List.of()));
            assertNull(MainActivity.parentOf(new java.io.File(dir, "sub"), java.util.List.of(new java.io.File(dir, "sub").getPath()))); // a storage root: no further up
            assertNull(MainActivity.parentOf(new java.io.File(gone, "x"), java.util.List.of())); // a folder that can't be opened
        } finally { for (java.io.File f : dir.listFiles()) f.delete(); dir.delete(); }
    }

    @Test public void eachTypeOpensInItsViewer() {
        for (String n : new String[]{"a.jpg", "b.HEIC", "c.dng", "d.cr2", "e.cbz", "f.wbmp"}) assertSame(n, ImageActivity.class, MainActivity.viewerClass(n));
        for (String n : new String[]{"a.mp3", "b.m4a", "c.opus", "d.flac", "e.mp4", "f.MKV", "g.webm", "h.3gp", "i.mid"}) assertSame(n, MediaActivity.class, MainActivity.viewerClass(n));
        for (String n : new String[]{"a.zip", "b.tar", "c.tgz", "d.tar.gz", "e.gz"}) assertSame(n, ArchiveActivity.class, MainActivity.viewerClass(n));
        for (String n : new String[]{"a.pdf", "b.docx", "e.eml", "f.msg", "g.mhtml", "h.fb2", "i.fb2.zip", "j.mobi", "k.azw3", "README", "notes.txt", "x.unknown", ""})
            assertSame(n, ViewerActivity.class, MainActivity.viewerClass(n));
        for (String n : new String[]{"c.xls", "c.xlsx", "c.ods", "c.csv"}) assertSame(n, SheetActivity.class, MainActivity.viewerClass(n)); // spreadsheets: the grid (since v3.7)
        for (String n : new String[]{"d.pptx", "d.PPSX", "d.potm", "d.ppt", "d.pps", "d.pot"}) assertSame(n, SlidesActivity.class, MainActivity.viewerClass(n)); // presentations: the slides (old .ppt since v3.13)
        assertSame(MediaActivity.class, MainActivity.viewerFor("media"));
        assertSame(ArchiveActivity.class, MainActivity.viewerFor("gzip"));
        assertSame(null, MainActivity.viewerFor("binary"));
        assertTrue(MainActivity.listed("README") && MainActivity.listed("Makefile") && MainActivity.listed("song.flac") && MainActivity.listed("book.azw3") && MainActivity.listed("mail.msg"));
        assertFalse(MainActivity.listed(".hidden") || MainActivity.listed("setup.exe") || MainActivity.listed("app.apk"));
        assertEquals("E-BOOK", MainActivity.kind("war.fb2.zip"));
        assertEquals("E-MAIL", MainActivity.kind("x.msg"));
        assertTrue(MainActivity.listed("x.mim") && MainActivity.kind("x.mim").equals("E-MAIL"));
        assertEquals("this archive is password-protected", ArchiveActivity.msg(new java.util.zip.ZipException("invalid CEN header (encrypted entry)")));
        assertEquals("disk full", ArchiveActivity.msg(new IOException("disk full")));
        assertEquals("VIDEO", MainActivity.kind("clip.mov"));
        assertEquals("AUDIO", MainActivity.kind("voice.opus"));
        assertEquals("ARCHIVE", MainActivity.kind("photos.zip"));
        assertEquals("SPREADSHEET", MainActivity.kind("old.xls"));
        assertEquals("SLIDES", MainActivity.kind("old.pps"));
        assertEquals("WEB PAGE", MainActivity.kind("page.mhtml"));
        assertEquals("FILE", MainActivity.kind("LICENSE"));
    }
    /** Renaming in the browser: the notes go along (what was left of an earlier file of the new name goes), and those of the files in a renamed folder. */
    @Test public void renamedFilesKeepWhatIsKeptAboutThem() throws java.io.IOException {
        java.io.File dir = java.nio.file.Files.createTempDirectory("kept").toFile();
        try {
            String a = "file:///sdcard/a.pptx", b = "file:///sdcard/b.pptx";
            java.io.File[] ka = MainActivity.kept(dir, a), kb = MainActivity.kept(dir, b);
            assertEquals(8, new java.util.HashSet<>(java.util.Arrays.asList(ka)).size());
            assertEquals(Integer.toHexString((a + "#slides").hashCode()) + ".draft", ka[7].getName());
            for (int i = 0; i < 8; i += 3) java.nio.file.Files.writeString(ka[i].toPath(), "a" + i);
            for (int i = 0; i < 8; i++) java.nio.file.Files.writeString(kb[i].toPath(), "old");
            assertTrue(MainActivity.carry(dir, a, b));
            for (int i = 0; i < 8; i++) { assertTrue(!ka[i].exists()); assertEquals(i % 3 == 0, kb[i].exists()); if (i % 3 == 0) assertEquals("a" + i, java.nio.file.Files.readString(kb[i].toPath())); }
            assertTrue(MainActivity.carry(dir, b, b)); assertTrue(kb[0].exists()); // the same name: nothing goes
        } finally { ArchiveActivity.delete(dir); }
        assertEquals("file:///s/new/x/y.pdf", MainActivity.follow("file:///s/old/x/y.pdf", "file:///s/old", "file:///s/new"));
        assertEquals("file:///s/new", MainActivity.follow("file:///s/old", "file:///s/old", "file:///s/new"));
        assertNull(MainActivity.follow("file:///s/older/y.pdf", "file:///s/old", "file:///s/new"));
        assertEquals("content://a/tree/p%3A/document/p%3Anew%2Fy.pdf", MainActivity.follow("content://a/tree/p%3A/document/p%3Aold%2Fy.pdf", "content://a/tree/p%3A/document/p%3Aold", "content://a/tree/p%3A/document/p%3Anew"));
    }
    @Test public void renaming() throws java.io.IOException {
        java.io.File dir = java.nio.file.Files.createTempDirectory("ren").toFile();
        try {
            java.io.File a = new java.io.File(dir, "a.txt"), up = new java.io.File(dir, "A.txt"), c = new java.io.File(dir, "c.txt");
            java.nio.file.Files.writeString(a.toPath(), "a"); java.nio.file.Files.writeString(c.toPath(), "c");
            assertEquals("There is already a file called c.txt", MainActivity.renamed(a, c)); assertEquals("c", java.nio.file.Files.readString(c.toPath()));
            assertNull(MainActivity.renamed(a, up)); assertTrue(up.exists());
            java.nio.file.Files.writeString(a.toPath(), "another"); // where a and A are two files
            assertEquals("There is already a file called a.txt", MainActivity.renamed(up, a));
            // storage that takes them for one says "A.txt" is there, but lists only "a.txt"
            assertTrue(MainActivity.sameFile("a.txt", "A.txt", new String[]{"z", "a.txt"}));
            assertTrue(!MainActivity.sameFile("a.txt", "A.txt", new String[]{"a.txt", "A.txt"})); assertTrue(!MainActivity.sameFile("a.txt", "z", new String[]{"a.txt", "z"}));
            assertTrue(!MainActivity.sameFile("a.txt", "A.txt", null)); // a folder that can't be listed
        } finally { ArchiveActivity.delete(dir); }
    }
    @Test public void addressesForAnotherScreen() {
        java.util.List<String> l = new java.util.ArrayList<>(); for (int i = 0; i < 5000; i++) l.add("x");
        assertArrayEquals(new int[]{0, 1000}, MainActivity.around(l, 0)); assertArrayEquals(new int[]{4000, 5000}, MainActivity.around(l, 4999));
        int[] r = MainActivity.around(l, 2500); assertEquals(1000, r[1] - r[0]); assertTrue(r[0] <= 2500 && r[1] > 2500 && r[0] > 1900);
        java.util.List<String> big = java.util.Collections.nCopies(900, "y".repeat(1000)); r = MainActivity.around(big, 450);
        assertTrue(r[1] - r[0] + "", r[1] - r[0] >= 298 && r[1] - r[0] <= 300); assertTrue(r[0] <= 450 && r[1] > 450);
        assertArrayEquals(new int[]{0, 3}, MainActivity.around(java.util.List.of("a", "b", "c"), 1)); assertArrayEquals(new int[]{0, 0}, MainActivity.around(java.util.List.of(), 0));
    }
}
