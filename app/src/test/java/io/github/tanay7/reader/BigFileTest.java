package io.github.tanay7.reader;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.channels.FileChannel;
import java.nio.charset.Charset;
import java.nio.charset.CharsetEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.Random;
import org.junit.Test;

/** Text files read in place whatever their size: chunk index, decoding at every cut, search, counts, lines, past 2 GB. */
public class BigFileTest {
    static File temp(byte[] b) throws IOException { File f = File.createTempFile("bigfile", ".txt"); f.deleteOnExit(); Files.write(f.toPath(), b); return f; }
    static BigFile open(File f, String cs) throws IOException { BigFile b = BigFile.open(FileChannel.open(f.toPath(), StandardOpenOption.READ), null, cs); b.index(null); return b; }
    static String all(BigFile b) { StringBuilder s = new StringBuilder(); for (int i = 0; i < b.count(); i++) s.append(b.chunk(i)); return s.toString(); }
    static long newlines(String s) { return s.chars().filter(c -> c == '\n').count(); }

    /** Short and long lines, and a line far longer than a chunk, from the characters (code points) of a script. */
    static String text(String words, Random r) {
        int[] w = words.codePoints().toArray();
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < 3000; i++) { for (int k = r.nextInt(12); k > 0; k--) s.appendCodePoint(w[r.nextInt(w.length)]); s.append('\n'); }
        for (int i = 0; i < 12_000; i++) s.appendCodePoint(w[r.nextInt(w.length)]); // a line longer than TARGET
        s.append('\n');
        for (int i = 0; i < 90_000; i++) s.appendCodePoint(i % 37 == 0 ? ' ' : w[r.nextInt(w.length)]); // a line of many chunks
        for (int i = 0; i < 500; i++) s.append("line ").append(i).append('\n');
        return s.toString();
    }

    @Test(timeout = 60000) public void everyCutKeepsCharactersWhole() throws IOException {
        String[][] cases = {
                {"UTF-8", "abc é 😀 日本 Grüße"}, {"UTF-16LE", "abc é 😀 日本"}, {"UTF-16BE", "😀😀 x"}, {"windows-1252", "abc café ñ €"}, {"ISO-8859-1", "abc ÿé"},
                {"windows-1251", "Привет мир abc"}, {"KOI8-R", "Привет abc"}, {"Shift_JIS", "日本語のテキスト abc ｶﾀｶﾅ"}, {"EUC-JP", "日本語 abc"},
                {"GB18030", "中文文本 abc 😀"}, {"Big5", "繁體中文 abc"}, {"EUC-KR", "한국어 텍스트 abc"}};
        Random r = new Random(7);
        for (String[] c : cases) {
            CharsetEncoder enc = Charset.forName(c[0]).newEncoder();
            String words = c[1].codePoints().filter(cp -> enc.canEncode(new String(Character.toChars(cp)))).collect(StringBuilder::new, StringBuilder::appendCodePoint, StringBuilder::append).toString();
            assertTrue(c[0], words.codePointCount(0, words.length()) >= 4);
            String t = text(words, r);
            BigFile b = open(temp(t.getBytes(Charset.forName(c[0]))), c[0]);
            assertTrue(c[0], b.done && !b.failed);
            assertEquals(c[0], t, all(b)); // no character was cut in two
            for (int i = 0; i < b.count(); i++) {
                assertTrue(c[0] + " chunk " + i, b.start(i + 1) - b.start(i) <= BigFile.MAX);
                assertEquals(c[0] + " line of chunk " + i, newlines(all(b, i)), b.lineOf(i));
            }
            assertEquals(c[0], newlines(t) + (t.endsWith("\n") ? 0 : 1), b.lines);
            b.close();
        }
        // byte-order marks are recognised and left out; emoji only, so a cut lands inside a pair half the time
        String emoji = "x" + "😀".repeat(40_000) + "\nend"; // after one x, cuts every 16 KB fall inside a character
        for (Object[] bom : new Object[][]{{new byte[]{(byte) 0xEF, (byte) 0xBB, (byte) 0xBF}, StandardCharsets.UTF_8}, {new byte[]{(byte) 0xFF, (byte) 0xFE}, StandardCharsets.UTF_16LE}, {new byte[]{(byte) 0xFE, (byte) 0xFF}, StandardCharsets.UTF_16BE}}) {
            byte[] head = (byte[]) bom[0], body = emoji.getBytes((Charset) bom[1]), all = new byte[head.length + body.length];
            System.arraycopy(head, 0, all, 0, head.length); System.arraycopy(body, 0, all, head.length, body.length);
            BigFile b = open(temp(all), null);
            assertEquals(((Charset) bom[1]).name(), b.cs.name());
            assertEquals(emoji, all(b));
            b.close();
        }
    }
    static String all(BigFile b, int upTo) { StringBuilder s = new StringBuilder(); for (int i = 0; i < upTo; i++) s.append(b.chunk(i)); return s.toString(); }

    @Test(timeout = 60000) public void findsEverywhereAlsoOverACut() throws IOException {
        String t = text("abcdefgh", new Random(3));
        File f = temp(t.getBytes(StandardCharsets.UTF_8));
        BigFile b = open(f, null);
        int k = -1; // a cut inside the long line: put "Needle" over it
        for (int i = 1; i < b.count(); i++) if (!b.chunk(i - 1).endsWith("\n")) { k = i - 1; break; }
        assertTrue(k >= 0);
        long at = b.start(k + 1) - 3; b.close();
        try (RandomAccessFile w = new RandomAccessFile(f, "rw")) { w.seek(at); w.write("Needle".getBytes(StandardCharsets.US_ASCII)); }
        b = open(f, null);
        BooleanHolder never = new BooleanHolder();
        int[] hit = b.find("NEEDLE", 0, 0, 1, never::get, null);
        assertArrayEquals(new int[]{k, b.chunk(k).length() - 3}, hit);
        assertArrayEquals(hit, b.find("needle", b.count() - 1, Integer.MAX_VALUE, -1, never::get, null)); // backwards from the end
        assertArrayEquals(hit, b.find("needle", k + 1, 0, 1, never::get, null));                       // forwards, round the end
        assertArrayEquals(hit, b.find("needle", k - 1, 0, -1, never::get, null));                      // backwards, round the top
        assertArrayEquals(hit, b.find("needle", k, hit[1], 1, never::get, null));                      // the only one: found again
        assertNull(b.find("nothing like this", 0, 0, 1, never::get, null));
        int[] l7 = b.lineStart(7);
        assertEquals(0, l7[0]); assertTrue(b.chunk(0).substring(0, l7[1]).chars().filter(c -> c == '\n').count() == 6);
        List<Object[]> res = b.results("line 4", 500, never::get, null); // "line 4", "line 40"... "line 499"
        assertEquals(111, res.size());
        Object[] first = res.get(0);
        assertEquals(newlines(t.substring(0, t.indexOf("line 4\n"))), first[2]);
        assertEquals("line 4", ((String) first[3]).trim());
        List<Object[]> over = b.results("\nline 7", 3, never::get, null); // what is looked for may begin with a line break (a paste)
        assertEquals(3, over.size()); assertEquals("line 7", every0(b, over.get(0)).trim());
        String every = all(b); long[] old = {0, 5, every.length() - 1, b.chunk(0).length(), b.chunk(0).length() - 1}; // char offsets earlier versions saved
        long[] conv = b.chunksOfChars(old);
        assertArrayEquals(new long[]{0, 0, b.start(b.count() - 1), b.start(1), 0}, conv);
        long[] c = b.counts(never::get, null); int[] whole = Core.counts(every);
        for (int i = 0; i < 4; i++) assertEquals("count " + i, whole[i], c[i]);
        b.close();
        assertEquals("", b.chunk(0)); // closed: nothing is read any more
    }
    /** The seven characters at a match. */
    static String every0(BigFile b, Object[] m) { return b.chunk((Integer) m[0]).substring((Integer) m[1], (Integer) m[1] + 7); }
    static final class BooleanHolder { volatile boolean v; boolean get() { return v; } }

    @Test public void fastScanFindsWhatCoreScanFinds() {
        String al = "aAbBkKsSiIıİſKσΣςßẞéÉ😀 \n.";
        Random r = new Random(9);
        for (int it = 0; it < 20000; it++) {
            StringBuilder s = new StringBuilder(), q = new StringBuilder();
            for (int k = r.nextInt(40); k > 0; k--) s.append(al.charAt(r.nextInt(al.length())));
            for (int k = r.nextInt(3) + 1; k > 0; k--) q.append(al.charAt(r.nextInt(al.length())));
            int from = r.nextInt(50) - 5, d = r.nextBoolean() ? 1 : -1;
            assertEquals(s + " / " + q, Core.scan(s.toString(), q.toString(), from, d), BigFile.scan(s.toString(), q.toString(), from, d));
        }
    }

    @Test(timeout = 120000) public void filesPastTwoGigabytes() throws IOException {
        File f = File.createTempFile("bigfile", ".log"); f.deleteOnExit();
        long size = 2_300_000_000L, needle = 2_200_000_000L;
        try (RandomAccessFile w = new RandomAccessFile(f, "rw")) { // sparse: takes almost no disk space
            w.setLength(size);
            w.seek(0); w.write("first line\n".getBytes(StandardCharsets.US_ASCII));
            w.seek(needle); w.write("needle here\n".getBytes(StandardCharsets.US_ASCII));
            w.seek(size - 9); w.write("last line".getBytes(StandardCharsets.US_ASCII));
        }
        BigFile b = BigFile.open(FileChannel.open(f.toPath(), StandardOpenOption.READ), null, null);
        int[] ticks = {0};
        b.index(() -> ticks[0]++);
        assertTrue(b.done && !b.failed && ticks[0] >= 2);
        assertEquals(size, b.start(b.count()));
        assertEquals(3, b.lines);
        int k = b.chunkAt(needle);
        assertTrue(b.start(k) <= needle && needle < b.start(k + 1));
        int[] hit = b.find("NEEDLE", b.chunkAt(needle - 50_000_000), 0, 1, () -> false, null);
        assertNotNull(hit);
        assertEquals(needle, b.start(hit[0]) + hit[1]); // NULs are one byte each in UTF-8
        assertEquals(2, b.lineOf(b.count() - 1));
        assertTrue(b.chunk(b.count() - 1).endsWith("last line"));
        assertArrayEquals(new int[]{0, 11}, b.lineStart(2));
        b.close();
    }

    @Test(timeout = 60000) public void closingStopsTheIndexAndSearches() throws Exception {
        File f = File.createTempFile("bigfile", ".log"); f.deleteOnExit();
        try (RandomAccessFile w = new RandomAccessFile(f, "rw")) { w.setLength(1L << 30); }
        BigFile b = BigFile.open(FileChannel.open(f.toPath(), StandardOpenOption.READ), null, null);
        Thread t = new Thread(() -> b.index(null)); t.start();
        while (b.count() < 10) Thread.sleep(1);
        int[][] found = {{1}};
        Thread s = new Thread(() -> found[0] = b.find("x", 0, 0, 1, () -> false, null)); s.start();
        b.close();
        t.join(10000); s.join(10000);
        assertTrue(!t.isAlive() && !s.isAlive());
        assertNull(found[0]);
        assertTrue(b.start(b.count()) < 1L << 30); // stopped part way
    }
}
