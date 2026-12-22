package io.github.tanay7.reader;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * Changing streams of a compound file (an old Office file) where it is: a stream that keeps its length is written
 * over in its own sectors; a longer one (of at least the mini stream's 4096 bytes) is written into new sectors at the
 * end of the file, its old sectors marked free, the allocation table grown as it needs. Everything else in the file
 * stays byte for byte.
 */
final class Cfb {
    private Cfb() {}
    static final int FREE = 0xFFFFFFFF, END = 0xFFFFFFFE, FATSECT = 0xFFFFFFFD, DIFSECT = 0xFFFFFFFC;

    /** The streams (by name, anywhere in the file) of compound file f replaced by these contents. */
    static void replace(File f, Map<String, byte[]> streams) throws IOException {
        try (RandomAccessFile r = new RandomAccessFile(f, "rw")) { new Cfb.Doc(r).replace(streams); }
    }

    private static final class Doc {
        final RandomAccessFile r; final byte[] h = new byte[512]; final int shift, ss, per, cutoff;
        final ArrayList<Integer> fatSecs = new ArrayList<>(), difSecs = new ArrayList<>();
        int[] fat;
        Doc(RandomAccessFile r) throws IOException {
            this.r = r; r.seek(0); r.readFully(h);
            if (ByteBuffer.wrap(h).order(ByteOrder.LITTLE_ENDIAN).getLong(0) != Docs.OLE) throw new IOException("not a compound file");
            shift = u16(h, 0x1E); if (shift != 9 && shift != 12) throw new IOException("a compound file of an unknown sector size");
            ss = 1 << shift; per = ss / 4; cutoff = i32(h, 0x38);
            int nFat = i32(h, 0x2C), difStart = i32(h, 0x44), nDif = i32(h, 0x48);
            for (int i = 0; i < 109 && fatSecs.size() < nFat; i++) fatSecs.add(i32(h, 0x4C + 4 * i));
            for (int s = difStart, k = 0; k < Math.min(nDif, nFat) && s >= 0; k++) {
                difSecs.add(s); byte[] d = sector(s);
                for (int j = 0; j < per - 1 && fatSecs.size() < nFat; j++) fatSecs.add(i32(d, 4 * j));
                s = i32(d, ss - 4);
            }
            if (fatSecs.size() != nFat) throw new IOException("a damaged compound file");
            fat = new int[nFat * per];
            for (int i = 0; i < nFat; i++) { byte[] d = sector(fatSecs.get(i)); for (int j = 0; j < per; j++) fat[i * per + j] = i32(d, 4 * j); }
        }
        long at(int sec) { return (long) (sec + 1) << shift; }
        byte[] sector(int sec) throws IOException { byte[] d = new byte[ss]; r.seek(at(sec)); r.readFully(d); return d; }
        List<Integer> chain(int[] t, int start) throws IOException {
            ArrayList<Integer> out = new ArrayList<>();
            for (int s = start; s >= 0 && s != END; s = t[s]) {
                if (s >= t.length || out.size() > t.length) throw new IOException("a damaged compound file");
                out.add(s);
            }
            return out;
        }
        int sectorsInFile() throws IOException { return (int) Math.max(0, (r.length() - ss + ss - 1) / ss); }

        void replace(Map<String, byte[]> streams) throws IOException {
            List<Integer> dir = chain(fat, i32(h, 0x30));
            int[] root = null; boolean grew = false;
            for (Map.Entry<String, byte[]> want : streams.entrySet()) {
                int[] e = null; // {dir sector, offset in it, start, size}
                for (int ds : dir) {
                    byte[] d = sector(ds);
                    for (int k = 0; k < ss / 128; k++) {
                        int o = k * 128, nl = u16(d, o + 0x40), type = d[o + 0x42];
                        if (type == 5 && root == null) root = new int[]{i32(d, o + 0x74), i32(d, o + 0x78)};
                        if (type != 2 || nl < 2 || nl > 64) continue;
                        if (new String(d, o, nl - 2, StandardCharsets.UTF_16LE).equalsIgnoreCase(want.getKey()) && e == null) e = new int[]{ds, o, i32(d, o + 0x74), i32(d, o + 0x78)};
                    }
                }
                if (e == null) throw new IOException("the file has no " + want.getKey() + " stream");
                byte[] data = want.getValue();
                if (data.length == e[3]) { overwrite(e[2], data, root); continue; }
                if (data.length < cutoff) throw new IOException("a stream under " + cutoff + " bytes can't change its length here");
                if (e[3] >= cutoff && data.length > e[3] && extend(e[2], e[3], data)) { // the old stream with more after it: only what was added is written
                    grew = true;
                    ByteBuffer x = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(data.length);
                    r.seek(at(e[0]) + e[1] + 0x78); r.write(x.array());
                    continue;
                }
                if (e[3] >= cutoff) for (int s : chain(fat, e[2])) fat[s] = FREE; // its old sectors: free (a mini stream's are left as they are)
                int start = append(data); grew = true;
                ByteBuffer x = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putInt(start).putInt(data.length);
                r.seek(at(e[0]) + e[1] + 0x74); r.write(x.array());
                ByteBuffer hi = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(0); r.write(hi.array()); // the size's high half (version 3 files: zero)
            }
            if (grew) writeTables();
        }
        /** Data over a stream's own sectors (it has the same length): in the mini stream or the file's sectors. */
        void overwrite(int start, byte[] data, int[] root) throws IOException {
            if (data.length >= cutoff) {
                List<Integer> c = chain(fat, start); int off = 0;
                for (int s : c) { if (off >= data.length) break; r.seek(at(s)); int n = Math.min(ss, data.length - off); r.write(data, off, n); off += n; }
                if (off < data.length) throw new IOException("a damaged compound file");
                return;
            }
            if (root == null) throw new IOException("a damaged compound file");
            List<Integer> mfs = chain(fat, i32(h, 0x3C)); int[] mfat = new int[mfs.size() * per];
            for (int i = 0; i < mfs.size(); i++) { byte[] d = sector(mfs.get(i)); for (int j = 0; j < per; j++) mfat[i * per + j] = i32(d, 4 * j); }
            List<Integer> mini = chain(mfat, start), rc = chain(fat, root[0]); int off = 0;
            for (int ms : mini) {
                if (off >= data.length) break;
                long pos = (long) ms * 64; int sec = (int) (pos / ss);
                if (sec >= rc.size()) throw new IOException("a damaged compound file");
                r.seek(at(rc.get(sec)) + pos % ss); int n = Math.min(64, data.length - off); r.write(data, off, n); off += n;
            }
            if (off < data.length) throw new IOException("a damaged compound file");
        }
        /** If the stream at start (size bytes) is where data begins: the rest of data written after it (its last sector filled, then new ones); else false. */
        boolean extend(int start, int size, byte[] data) throws IOException {
            List<Integer> c = chain(fat, start);
            if (c.size() != (size + ss - 1) / ss) return false; // a chain that doesn't fit its size: written anew instead
            byte[] d = new byte[ss];
            for (int i = 0, off = 0; off < size; i++, off += ss) { // the same so far?
                int n = Math.min(ss, size - off); r.seek(at(c.get(i))); r.readFully(d, 0, n);
                for (int k = 0; k < n; k++) if (d[k] != data[off + k]) return false;
            }
            int last = c.get(c.size() - 1), used = size - (c.size() - 1) * ss, room = ss - used, fill = Math.min(room, data.length - size);
            if (fill > 0) { r.seek(at(last) + used); r.write(data, size, fill); }
            if (size + fill < data.length) { int more = append(Arrays.copyOfRange(data, size + fill, data.length)); fat[last] = more; } // (append may make a new table)
            return true;
        }
        /** Data in new sectors at the end of the file, chained in the allocation table (grown first if it must be): its first sector. */
        int append(byte[] data) throws IOException {
            int need = Math.max(1, (data.length + ss - 1) / ss), first = sectorsInFile(), next = first + need;
            ArrayList<Integer> newFat = new ArrayList<>(), newDif = new ArrayList<>();
            while ((long) (fatSecs.size() + newFat.size()) * per < next) { // the table must hold every sector, its own too
                newFat.add(next++);
                if (fatSecs.size() + newFat.size() > 109 + (long) (difSecs.size() + newDif.size()) * (per - 1)) newDif.add(next++);
            }
            fatSecs.addAll(newFat); difSecs.addAll(newDif);
            int old = fat.length; fat = Arrays.copyOf(fat, fatSecs.size() * per); Arrays.fill(fat, old, fat.length, FREE);
            for (int i = 0; i < need; i++) fat[first + i] = i + 1 < need ? first + i + 1 : END;
            for (int s : newFat) fat[s] = FATSECT;
            for (int s : newDif) fat[s] = DIFSECT;
            byte[] pad = new byte[ss];
            for (int i = 0; i < need; i++) {
                r.seek(at(first + i)); int n = Math.min(ss, data.length - i * ss);
                r.write(data, i * ss, n); if (n < ss) r.write(pad, 0, ss - n);
            }
            if (r.length() < at(next)) r.setLength(at(next)); // the new table sectors' places
            return first;
        }
        /** The allocation table, its list in the header and DIFAT sectors, and the header written back. */
        void writeTables() throws IOException {
            for (int i = 0; i < fatSecs.size(); i++) {
                ByteBuffer d = ByteBuffer.allocate(ss).order(ByteOrder.LITTLE_ENDIAN);
                for (int j = 0; j < per; j++) d.putInt(fat[i * per + j]);
                r.seek(at(fatSecs.get(i))); r.write(d.array());
            }
            ByteBuffer hb = ByteBuffer.wrap(h).order(ByteOrder.LITTLE_ENDIAN);
            for (int i = 0; i < 109; i++) hb.putInt(0x4C + 4 * i, i < fatSecs.size() ? fatSecs.get(i) : FREE);
            int k = 109;
            for (int di = 0; di < difSecs.size(); di++) {
                ByteBuffer d = ByteBuffer.allocate(ss).order(ByteOrder.LITTLE_ENDIAN);
                for (int j = 0; j < per - 1; j++, k++) d.putInt(k < fatSecs.size() ? fatSecs.get(k) : FREE);
                d.putInt(di + 1 < difSecs.size() ? difSecs.get(di + 1) : END);
                r.seek(at(difSecs.get(di))); r.write(d.array());
            }
            hb.putInt(0x2C, fatSecs.size()); hb.putInt(0x44, difSecs.isEmpty() ? END : difSecs.get(0)); hb.putInt(0x48, difSecs.size());
            r.seek(0); r.write(h);
        }
    }
    static int u16(byte[] b, int o) { return b[o] & 255 | (b[o + 1] & 255) << 8; }
    static int i32(byte[] b, int o) { return b[o] & 255 | (b[o + 1] & 255) << 8 | (b[o + 2] & 255) << 16 | b[o + 3] << 24; }
}
