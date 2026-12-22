package io.github.tanay7.reader;

import java.io.Closeable;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.function.BooleanSupplier;
import java.util.function.IntConsumer;

/**
 * A text file too large to hold in memory (any size, also many GB), read where it is. One background pass indexes
 * where its chunks start: after a line break once a chunk has TARGET bytes, or, inside a longer line, at MAX bytes on a
 * character boundary. Chunks are decoded only when shown or searched. A place in the text is {chunk, char offset in
 * the chunk}; a place kept across sessions is the chunk's byte offset. Pure Java (unit-tested).
 */
final class BigFile implements Closeable {
    static final int TARGET = 8 << 10, MAX = 16 << 10;
    final FileChannel ch; final Charset cs; final long size, base; // base: where the text starts (after a byte-order mark)
    private final Closeable owner; // the file descriptor the channel reads, closed with this
    private final int unit; // bytes per code unit: 2 for UTF-16, else 1
    private final boolean le, utf8, single;
    private volatile long[] at = new long[1 << 10], line = new long[1 << 10]; // chunk i: bytes at[i]..at[i + 1], its first line line[i] (0-based)
    private volatile int n; // complete chunks
    /** The index is complete (or failed: then {@link #failed}); lines: the number of lines, once complete. */
    volatile boolean done, failed; volatile long lines;
    private volatile boolean closed;
    private final ReentrantReadWriteLock lock = new ReentrantReadWriteLock(); // reads hold it shared; close waits for them
    private final Map<Integer, String> cache = new LinkedHashMap<Integer, String>(64, .75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<Integer, String> e) { return size() > 48; }
    };

    BigFile(FileChannel ch, Closeable owner, Charset cs, long size, long base) {
        this.ch = ch; this.owner = owner; this.cs = cs; this.size = size; this.base = Math.min(base, size);
        String nm = cs.name();
        unit = nm.startsWith("UTF-16") ? 2 : 1; le = nm.equals("UTF-16LE"); utf8 = cs.equals(StandardCharsets.UTF_8);
        boolean one; try { one = cs.canEncode() && cs.newEncoder().maxBytesPerChar() <= 1; } catch (RuntimeException e) { one = false; }
        single = one;
        at[0] = this.base;
    }

    /** Opens a channel: the encoding from its first 64 KB (byte-order mark, valid UTF-8, else windows-1252) unless forced. */
    static BigFile open(FileChannel ch, Closeable owner, String forced) throws IOException {
        long size = ch.size();
        ByteBuffer h = ByteBuffer.allocate((int) Math.min(size, 1 << 16));
        while (h.hasRemaining() && ch.read(h, h.position()) > 0) { }
        byte[] b = Arrays.copyOf(h.array(), h.position());
        String[] cs = {forced}; boolean[] bom = {false};
        Core.decode(b, b.length < size, cs, bom);
        Charset c;
        try { c = Charset.forName(cs[0]); } catch (RuntimeException e) { c = StandardCharsets.UTF_8; }
        return new BigFile(ch, owner, c, size, !bom[0] ? 0 : c.equals(StandardCharsets.UTF_8) ? 3 : 2);
    }

    /** Positional read of up to w.remaining() bytes; -1 once closed. Safe from any thread. */
    private int read(ByteBuffer w, long pos) throws IOException {
        lock.readLock().lock();
        try {
            if (closed) return -1;
            int got = 0;
            while (w.hasRemaining()) { int r = ch.read(w, pos + got); if (r <= 0) break; got += r; }
            return got;
        } finally { lock.readLock().unlock(); }
    }

    /** Complete chunks so far (all of them once {@link #done}). */
    int count() { return n; }
    /** Byte offset where chunk i starts (i up to {@link #count()}: the end of the last complete chunk). */
    long start(int i) { int k = n; return at[Math.max(0, Math.min(i, k))]; }
    /** The 0-based line chunk i starts on. */
    long lineOf(int i) { int k = n; return line[Math.max(0, Math.min(i, k))]; }
    /** The chunk holding byte offset p, or -1 if the index hasn't got there yet. */
    int chunkAt(long p) {
        int k = n; long[] a = at;
        if (k == 0 || p >= a[k] && !done) return -1;
        int i = Arrays.binarySearch(a, 0, k + 1, p);
        return Math.max(0, Math.min(k - 1, i >= 0 ? i : -i - 2));
    }
    /** Whether the index has passed byte p (or is complete). */
    boolean covers(long p) { int k = n; return done || k > 0 && at[k] > p; }

    /**
     * Builds the index (call once, on a background thread). tick runs after the first block and then every 200 ms, so
     * the list can grow while the file is read.
     */
    void index(Runnable tick) {
        ByteBuffer buf = ByteBuffer.allocate(1 << 20); byte[] b = buf.array();
        long pos = base, start = base, ln = 0, last = 0; boolean nl = false;
        try {
            while (pos < size && !closed) {
                buf.clear(); buf.limit((int) Math.min(buf.capacity(), size - pos));
                int r = read(buf, pos);
                if (r <= 0) break; // closed, or the file got shorter
                if (unit == 2 && (r &= ~1) == 0) break; // an odd last byte stays out of the text
                for (int j = 0; j < r; ) {
                    int k = j;
                    if (unit == 1) while (k < r && b[k] != '\n') k++;
                    else while (k < r && !(le ? b[k] == '\n' && b[k + 1] == 0 : b[k] == 0 && b[k + 1] == '\n')) k += 2;
                    long end = k < r ? pos + k + unit : pos + r; // bytes scanned after this line break (or block)
                    while (end - start > MAX) { long c = cut(start, start + MAX); add(c, ln); start = c; } // a very long line
                    if (k > j) nl = false;
                    if (k < r) { ln++; nl = true; if (end - start >= TARGET) { add(end, ln); start = end; } j = k + unit; }
                    else j = r;
                }
                pos += r;
                long now = System.nanoTime();
                if (tick != null && (last == 0 || now - last > 200_000_000L)) { last = now; tick.run(); }
            }
            if (closed) return;
            if (pos > start) add(pos, ln);
            lines = ln + (pos > base && !nl ? 1 : 0);
        } catch (IOException | RuntimeException e) { failed = true; }
        finally { done = true; if (tick != null && !closed) tick.run(); }
    }
    private void add(long e, long l) {
        int k = n + 1;
        if (k >= at.length) { at = Arrays.copyOf(at, at.length * 2); line = Arrays.copyOf(line, line.length * 2); }
        at[k] = e; line[k] = l; n = k; // n last: a reader that sees it sees the entries
    }
    /** Where to cut a line near e (e - from = MAX) so no character is split: never before from + MAX - 256. */
    private long cut(long from, long e) throws IOException {
        if (single) return e;
        long lo = Math.max(from, e - 256);
        ByteBuffer w = ByteBuffer.allocate((int) (e - lo) + 4);
        int got = Math.max(0, read(w, lo));
        byte[] x = w.array(); int i = (int) (e - lo); // x[i] is the first byte of the next chunk
        if (utf8) { for (int s = 0; s < 3 && i > 0 && i < got && (x[i] & 0xC0) == 0x80; s++) i--; } // not inside a sequence
        else if (unit == 2) { // not between the two halves of a surrogate pair
            if (i + 1 < got) { int u = le ? (x[i] & 255) | (x[i + 1] & 255) << 8 : (x[i] & 255) << 8 | (x[i + 1] & 255); if (u >= 0xDC00 && u <= 0xDFFF) i -= 2; }
        } else { int k = i - 1; while (k >= 0 && (x[k] & 255) >= 0x30) k--; if (k >= 0) i = k + 1; } // Shift_JIS, GB18030, Big5, EUC: after a byte no character continues with
        long c = lo + i;
        return c > from ? c : e;
    }

    /** Chunk i's text (i below {@link #count()}); "" once closed or unreadable. */
    String chunk(int i) {
        synchronized (cache) { String s = cache.get(i); if (s != null) return s; }
        int k = n;
        if (i < 0 || i >= k) return "";
        long a = at[i], e = at[i + 1];
        ByteBuffer w = ByteBuffer.allocate((int) (e - a));
        int got;
        try { got = read(w, a); } catch (IOException ex) { return ""; }
        if (got < 0) return "";
        String s = new String(w.array(), 0, got, cs);
        synchronized (cache) { cache.put(i, s); }
        return s;
    }
    /** The first chars of chunk i + 1, for matches that run over a cut inside a long line. */
    private String tail(int i, int len) { if (len <= 0 || i + 1 >= n) return ""; String t = chunk(i + 1); return t.substring(0, Math.min(len, t.length())); }
    /** Waits until chunk k is complete (and the one after, for matches over a cut); false if stopped or past the end. */
    private boolean ready(int k, BooleanSupplier stop) {
        while (!done && n <= k + 1) {
            if (stop.getAsBoolean() || closed) return false;
            try { Thread.sleep(20); } catch (InterruptedException e) { Thread.currentThread().interrupt(); return false; }
        }
        return !stop.getAsBoolean() && !closed && k < n;
    }
    /**
     * Core.scan, faster on long text: a position is tried only when its first char could match q's first char the way
     * String.regionMatches(ignoreCase) compares chars (ASCII text then needs two comparisons per char). Same results.
     */
    static int scan(String s, String q, int from, int d) {
        int L = q.length();
        if (L == 0 || Character.isSurrogate(q.charAt(0))) return Core.scan(s, q, from, d);
        char q0 = q.charAt(0), up = Character.toUpperCase(q0), lo = Character.toLowerCase(up), a = Character.toLowerCase(q0), b = Character.toUpperCase(q0);
        boolean ascii = q0 < 128;
        for (int i = d > 0 ? Math.max(0, from) : Math.min(from, s.length() - L); i >= 0 && i <= s.length() - L; i += d) {
            char c = s.charAt(i);
            if (ascii && c < 128) { if (c != a && c != b) continue; }
            else if (c != q0 && Character.toUpperCase(c) != up && Character.toLowerCase(Character.toUpperCase(c)) != lo) continue;
            if (s.regionMatches(true, i, q, 0, L)) return i;
        }
        return -1;
    }
    /** Every 64 chunks, how far chunk k is into the file, in percent. */
    private void progress(IntConsumer pct, int steps, int k) { if (pct != null && (steps & 63) == 0) pct.accept((int) ((start(k) - base) * 100 / Math.max(1, size - base))); }

    /**
     * The next case-insensitive match of q from chunk k, char offset o, forward (d = 1) or back (d = -1), going round
     * the end once: {chunk, offset}, or null if there is none or stop says so.
     */
    int[] find(String q, int k, int o, int d, BooleanSupplier stop, IntConsumer pct) {
        if (q.isEmpty()) return null;
        int L = q.length(), k0 = k; boolean round = false;
        for (int steps = 0; ; steps++) {
            if (d > 0 ? !ready(k, stop) : k >= 0 && !ready(k, stop)) {
                if (stop.getAsBoolean() || closed) return null;
                if (d > 0) { if (round) return null; round = true; k = 0; o = 0; continue; } // past the end: from the top
            }
            if (k < 0) { // past the top: from the end
                if (round) return null;
                round = true;
                while (!done) { if (stop.getAsBoolean() || closed) return null; try { Thread.sleep(20); } catch (InterruptedException e) { return null; } }
                k = n - 1; o = Integer.MAX_VALUE;
                if (k < 0) return null;
                continue;
            }
            if (round && (d > 0 ? k > k0 : k < k0)) return null; // been everywhere
            progress(pct, steps, k);
            String t = chunk(k), x = t + tail(k, L - 1);
            int i = d > 0 ? (o < t.length() ? scan(x, q, Math.max(0, o), 1) : -1) : (o >= 0 ? scan(x, q, Math.min(o, t.length() - 1), -1) : -1);
            if (i >= 0 && i < t.length()) return new int[]{k, i};
            k += d; o = d > 0 ? 0 : Integer.MAX_VALUE;
        }
    }

    /** Up to max matches of q from the top: {chunk, offset, 0-based line, text around it}. */
    List<Object[]> results(String q, int max, BooleanSupplier stop, IntConsumer pct) {
        ArrayList<Object[]> out = new ArrayList<>();
        if (q.isEmpty()) return out;
        for (int k = 0; out.size() < max && ready(k, stop); k++) {
            progress(pct, k, k);
            String t = chunk(k), x = t + tail(k, q.length() - 1);
            long ln = lineOf(k); int seen = 0;
            for (int i = scan(x, q, 0, 1); i >= 0 && i < t.length() && out.size() < max; i = scan(x, q, i + 1, 1)) {
                for (; seen < i; seen++) if (t.charAt(seen) == '\n') ln++;
                int ls = Math.min(i, t.lastIndexOf('\n', i) + 1), le = x.indexOf('\n', i); // (q itself may begin with a line break)
                if (le < 0) le = x.length();
                out.add(new Object[]{k, i, ln, x.substring(Math.max(ls, i - 40), Math.min(le, i + q.length() + 60))});
            }
        }
        return out;
    }

    /** {words, characters, characters without spaces, lines} as Core.counts gives them for the whole text; null if stopped. */
    long[] counts(BooleanSupplier stop, IntConsumer pct) {
        long[] c = new long[4]; boolean prevWord = false, any = false;
        for (int k = 0; ready(k, stop); k++) {
            progress(pct, k, k);
            String t = chunk(k);
            if (t.isEmpty()) continue;
            int[] x = Core.counts(t);
            int first = t.codePointAt(0), lastCp = t.codePointBefore(t.length());
            boolean startsWord = !(Character.isWhitespace(first) || Character.isSpaceChar(first));
            c[0] += x[0] - (prevWord && startsWord ? 1 : 0); // a word cut in two by a chunk boundary counts once
            c[1] += x[1]; c[2] += x[2]; c[3] += x[3] - 1; any = true;
            prevWord = !(Character.isWhitespace(lastCp) || Character.isSpaceChar(lastCp));
        }
        if (stop.getAsBoolean() || closed) return null;
        if (any) c[3]++;
        return c;
    }

    /** The place where a 1-based line starts: {chunk, offset}; the end for a line past the last; null if the index hasn't got there yet. */
    int[] lineStart(long target) {
        long z = Math.max(0, target - 1); // line z starts after line break number z
        int k = n;
        if (k == 0) return null;
        if (z == 0) return new int[]{0, 0};
        long[] l = line;
        if (l[k] < z) return done ? new int[]{k - 1, chunk(k - 1).length()} : null;
        int lo = 0, hi = k - 1; // the first chunk holding line break number z
        while (lo < hi) { int mid = (lo + hi) >>> 1; if (l[mid + 1] >= z) hi = mid; else lo = mid + 1; }
        String t = chunk(lo); int off = 0;
        for (long need = z - l[lo]; need > 0 && off < t.length(); off++) if (t.charAt(off) == '\n') need--;
        return off >= t.length() && lo + 1 < k ? new int[]{lo + 1, 0} : new int[]{lo, off};
    }

    /** For char offsets from the start of the text (places earlier versions kept): the byte offset of the chunk holding each. */
    long[] chunksOfChars(long[] chars) {
        Integer[] o = new Integer[chars.length];
        for (int i = 0; i < o.length; i++) o[i] = i;
        Arrays.sort(o, (x, y) -> Long.compare(chars[x], chars[y]));
        long[] out = new long[chars.length]; long sum = 0; int k = 0, m = n;
        for (int j : o) { // one pass in order
            while (k + 1 < m) { int len = chunk(k).length(); if (sum + len > chars[j]) break; sum += len; k++; }
            out[j] = start(k);
        }
        return out;
    }

    @Override public void close() {
        closed = true;
        lock.writeLock().lock();
        try { if (owner != null) owner.close(); else ch.close(); } catch (IOException ignored) { }
        finally { lock.writeLock().unlock(); }
        synchronized (cache) { cache.clear(); }
    }
}
