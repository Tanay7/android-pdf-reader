package io.github.tanay7.reader;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Map;
import java.util.Random;

import org.junit.Test;

/** Changing streams of a compound file in place (the .ppt save): every other byte stays, and the file reads back. */
public class CfbTest {
    static final int END = -2, FREE = -1, FATSECT = -3;

    /** Version 3 file: sector 0 the allocation table, 1 the directory, then streams A and B in the sectors their chains name. */
    static byte[] build(byte[] a, int[] aChain, byte[] b, int[] bChain, int sectors) {
        byte[] f = new byte[512 * (sectors + 1)];
        ByteBuffer h = ByteBuffer.wrap(f).order(ByteOrder.LITTLE_ENDIAN);
        h.putLong(0, Docs.OLE); h.putShort(0x18, (short) 0x3E); h.putShort(0x1A, (short) 3); h.putShort(0x1C, (short) 0xFFFE);
        h.putShort(0x1E, (short) 9); h.putShort(0x20, (short) 6);
        h.putInt(0x2C, 1); h.putInt(0x30, 1); h.putInt(0x38, 4096); h.putInt(0x3C, END); h.putInt(0x44, END);
        for (int i = 0; i < 109; i++) h.putInt(0x4C + 4 * i, i == 0 ? 0 : FREE);
        int[] fat = new int[128]; Arrays.fill(fat, FREE); fat[0] = FATSECT; fat[1] = END;
        link(fat, aChain); link(fat, bChain);
        for (int i = 0; i < 128; i++) h.putInt(512 + 4 * i, fat[i]);
        entry(h, 1024, "Root Entry", 5, FREE, 1, END, 0);
        entry(h, 1024 + 128, "A", 2, 2, FREE, aChain[0], a.length);
        entry(h, 1024 + 256, "B", 2, FREE, FREE, bChain[0], b.length);
        entry(h, 1024 + 384, "", 0, FREE, FREE, 0, 0);
        put(f, a, aChain); put(f, b, bChain);
        return f;
    }
    static void link(int[] fat, int[] c) { for (int i = 0; i < c.length; i++) fat[c[i]] = i + 1 < c.length ? c[i + 1] : END; }
    static void entry(ByteBuffer h, int o, String name, int type, int right, int child, int start, int size) {
        byte[] n = name.getBytes(StandardCharsets.UTF_16LE);
        h.position(o); h.put(n); h.putShort(o + 0x40, (short) (name.isEmpty() ? 0 : n.length + 2)); h.put(o + 0x42, (byte) type);
        h.putInt(o + 0x44, FREE); h.putInt(o + 0x48, right); h.putInt(o + 0x4C, child); h.putInt(o + 0x74, start); h.putInt(o + 0x78, size);
    }
    static void put(byte[] f, byte[] data, int[] c) {
        for (int i = 0, off = 0; off < data.length; i++, off += 512) System.arraycopy(data, off, f, 512 * (c[i] + 1), Math.min(512, data.length - off));
    }
    static int[] run(int from, int n) { int[] c = new int[n]; for (int i = 0; i < n; i++) c[i] = from + i; return c; }
    static byte[] bytes(int n, long seed) { byte[] b = new byte[n]; new Random(seed).nextBytes(b); return b; }
    static File temp(byte[] f) throws IOException { File t = File.createTempFile("cfb", ".ppt"); t.deleteOnExit(); Files.write(t.toPath(), f); return t; }
    static Map<String, byte[]> read(File t) throws IOException { return Docs.cfb(Files.readAllBytes(t.toPath())); }

    @Test public void longerStreamOnlyAddsItsNewBytes() throws IOException {
        byte[] a = bytes(5000, 1), b = bytes(4096, 2);
        File t = temp(build(a, run(2, 10), b, run(12, 8), 20));
        long before = t.length();
        byte[] a2 = Arrays.copyOf(a, 8000); System.arraycopy(bytes(3000, 3), 0, a2, 5000, 3000);
        Cfb.replace(t, Map.of("A", a2));
        Map<String, byte[]> s = read(t);
        assertArrayEquals(a2, s.get("A")); assertArrayEquals(b, s.get("B"));
        assertEquals(6 * 512, t.length() - before); // 120 bytes into A's last sector, the other 2880 in 6 new ones
    }

    @Test public void chainLongerThanItsStreamIsNotWrittenOver() throws IOException {
        // A's 5000 bytes need 10 sectors, but its chain has an 11th, after B: writing "after A's end" must not land in B
        int[] ac = Arrays.copyOf(run(2, 10), 11); ac[10] = 20;
        byte[] a = bytes(5000, 4), b = bytes(4096, 5);
        File t = temp(build(a, ac, b, run(12, 8), 21));
        byte[] a2 = Arrays.copyOf(a, 6000); System.arraycopy(bytes(1000, 6), 0, a2, 5000, 1000);
        Cfb.replace(t, Map.of("A", a2));
        Map<String, byte[]> s = read(t);
        assertArrayEquals(b, s.get("B")); assertArrayEquals(a2, s.get("A"));
    }

    @Test public void sameLengthIsWrittenOverAndNothingElseChanges() throws IOException {
        byte[] a = bytes(5000, 7), b = bytes(4096, 8), f = build(a, run(2, 10), b, run(12, 8), 20);
        File t = temp(f);
        byte[] b2 = bytes(4096, 9);
        Cfb.replace(t, Map.of("B", b2));
        byte[] g = Files.readAllBytes(t.toPath());
        assertEquals(f.length, g.length);
        for (int i = 0; i < f.length; i++) if (i < 512 * 13 || i >= 512 * 21) assertEquals("byte " + i, f[i], g[i]); // only B's sectors differ
        Map<String, byte[]> s = read(t);
        assertArrayEquals(a, s.get("A")); assertArrayEquals(b2, s.get("B"));
    }

    @Test public void bigStreamGrowsTheTableAndItsListPast109Sectors() throws IOException {
        byte[] a = bytes(5000, 10), b = bytes(4096, 11);
        File t = temp(build(a, run(2, 10), b, run(12, 8), 20));
        byte[] a2 = bytes(7_500_000, 12); // not A with more after it: 14,649 new sectors, 116 table sectors, so a DIFAT sector too
        Cfb.replace(t, Map.of("A", a2));
        byte[] g = Files.readAllBytes(t.toPath());
        ByteBuffer h = ByteBuffer.wrap(g).order(ByteOrder.LITTLE_ENDIAN);
        assertEquals(116, h.getInt(0x2C));
        assertEquals(1, h.getInt(0x48));
        Map<String, byte[]> s = read(t);
        assertArrayEquals(a2, s.get("A")); assertArrayEquals(b, s.get("B"));
        // and a second save after it, appended to the grown file
        byte[] a3 = Arrays.copyOf(a2, a2.length + 100_000);
        Cfb.replace(t, Map.of("A", a3));
        s = read(t);
        assertArrayEquals(a3, s.get("A")); assertArrayEquals(b, s.get("B"));
    }

    @Test public void shortStreamOfAnotherLengthIsRefused() throws IOException {
        byte[] a = bytes(5000, 13), b = bytes(4096, 14), f = build(a, run(2, 10), b, run(12, 8), 20);
        File t = temp(f);
        try { Cfb.replace(t, Map.of("A", new byte[100])); fail(); } catch (IOException e) { assertTrue(e.getMessage(), e.getMessage().contains("4096")); }
        try { Cfb.replace(t, Map.of("C", new byte[100])); fail(); } catch (IOException e) { assertTrue(e.getMessage(), e.getMessage().contains("no C stream")); }
        assertArrayEquals(f, Files.readAllBytes(t.toPath())); // a refused save changes nothing
    }
}
