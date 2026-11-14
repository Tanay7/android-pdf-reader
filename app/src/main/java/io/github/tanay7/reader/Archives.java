package io.github.tanay7.reader;

import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Archive helpers for the archive viewer and comic books (pure Java, unit-tested): tar listings, natural name order, safe names. */
final class Archives {
    private Archives() { }

    /**
     * The files in a tar archive: {name, size, offset of the data}. Folders and links are left out; GNU long names and
     * POSIX extended headers give long paths. Stops at the end marker, or at a damaged header.
     */
    static List<Object[]> tar(RandomAccessFile r) throws IOException {
        ArrayList<Object[]> out = new ArrayList<>();
        byte[] h = new byte[512];
        long pos = 0, len = r.length();
        String longName = null;
        for (int guard = 0; pos + 512 <= len && guard < 2_000_000; guard++) {
            r.seek(pos);
            r.readFully(h);
            boolean zero = true;
            for (byte x : h) if (x != 0) { zero = false; break; }
            if (zero) break; // the end
            long size = octal(h, 124, 12), data = pos + 512;
            if (size < 0 || data + size > len) break;
            pos = data + (size + 511) / 512 * 512;
            char type = (char) h[156];
            if (type == 'L') { longName = cstr(read(r, data, (int) Math.min(size, 1 << 16))); continue; } // the next entry's GNU long name
            if (type == 'x') { String p = pax(read(r, data, (int) Math.min(size, 1 << 20)), "path"); if (p != null) longName = p; continue; }
            if (type == 'g' || type == 'K') continue;
            String name = longName != null ? longName : (Docs.at(h, 512, 257, "ustar") && h[345] != 0 ? cstr(h, 345, 155) + "/" : "") + cstr(h, 0, 100);
            longName = null;
            if (type == '0' || type == 0 || type == '7') out.add(new Object[]{name, size, data});
        }
        return out;
    }
    static byte[] read(RandomAccessFile r, long at, int n) throws IOException { byte[] b = new byte[n]; r.seek(at); r.readFully(b); return b; }
    /** A size field: octal digits, or base-256 when the top bit is set. */
    static long octal(byte[] h, int off, int n) {
        long v = 0;
        if ((h[off] & 0x80) != 0) { for (int i = off + 1; i < off + n; i++) v = v << 8 | h[i] & 0xff; return v; }
        int i = off;
        while (i < off + n && (h[i] == ' ' || h[i] == 0)) i++;
        for (; i < off + n && h[i] >= '0' && h[i] <= '7'; i++) v = v * 8 + h[i] - '0';
        return v;
    }
    static String cstr(byte[] b) { return cstr(b, 0, b.length); }
    static String cstr(byte[] b, int off, int n) { int e = off; while (e < off + n && b[e] != 0) e++; return new String(b, off, e - off, StandardCharsets.UTF_8); }
    /** A value of a POSIX extended header: records of "length key=value\n". */
    static String pax(byte[] b, String key) {
        for (int i = 0; i < b.length; ) {
            int sp = i; while (sp < b.length && b[sp] != ' ') sp++;
            int n;
            try { n = Integer.parseInt(new String(b, i, sp - i, StandardCharsets.US_ASCII)); } catch (NumberFormatException e) { return null; }
            if (n <= 0 || i + n > b.length || sp + 1 >= i + n) return null;
            String rec = new String(b, sp + 1, i + n - sp - 2, StandardCharsets.UTF_8); // without the newline
            if (rec.startsWith(key + "=")) return rec.substring(key.length() + 1);
            i += n;
        }
        return null;
    }
    /** An entry's bytes from a tar file, as a stream. */
    static InputStream part(RandomAccessFile r, long at, long size) {
        return new InputStream() {
            long p = at, left = size;
            @Override public int read() throws IOException { byte[] one = new byte[1]; return read(one, 0, 1) < 0 ? -1 : one[0] & 0xff; }
            @Override public int read(byte[] b, int o, int n) throws IOException {
                if (left <= 0) return -1;
                synchronized (r) { r.seek(p); n = r.read(b, o, (int) Math.min(n, left)); }
                if (n > 0) { p += n; left -= n; }
                return n;
            }
        };
    }

    /** Names in the order people expect: numbers by value ("page 2" before "page 10"), letters regardless of case. */
    static int natural(String a, String b) {
        int i = 0, j = 0;
        while (i < a.length() && j < b.length()) {
            char x = a.charAt(i), y = b.charAt(j);
            if (Character.isDigit(x) && Character.isDigit(y)) {
                int si = i, sj = j;
                while (i < a.length() && Character.isDigit(a.charAt(i))) i++;
                while (j < b.length() && Character.isDigit(b.charAt(j))) j++;
                String p = a.substring(si, i).replaceFirst("^0+(?=.)", ""), q = b.substring(sj, j).replaceFirst("^0+(?=.)", "");
                int c = p.length() != q.length() ? Integer.compare(p.length(), q.length()) : p.compareTo(q);
                if (c != 0) return c;
            } else {
                int c = Character.compare(Character.toLowerCase(x), Character.toLowerCase(y));
                if (c != 0) return c;
                i++; j++;
            }
        }
        return Integer.compare(a.length() - i, b.length() - j);
    }
    /** A name an extracted file can safely have: the entry's last part, without characters file names can't hold. */
    static String safeName(String entry) {
        List<String> p = safePath(entry);
        String n = p.isEmpty() ? "file" : p.get(p.size() - 1);
        if (n.length() > 120) { int d = n.lastIndexOf('.'); String ext = d > 0 && n.length() - d <= 12 ? n.substring(d) : ""; n = n.substring(0, 120 - ext.length()) + ext; }
        return n;
    }
    /** The parts of an entry's path that can be made into folders and a file: never "..", "." or empty, so nothing lands outside the target. */
    static List<String> safePath(String entry) {
        ArrayList<String> out = new ArrayList<>();
        for (String s : entry.split("[/\\\\]+")) {
            s = s.replaceAll("[\\x00-\\x1f:*?\"<>|]", "_").trim();
            if (!s.isEmpty() && !s.equals(".") && !s.equals("..")) out.add(s);
        }
        return out;
    }
    /** Pictures a comic book holds. */
    static boolean picture(String n) { return n.toLowerCase(Locale.ROOT).matches(".+\\.(jpe?g|png|gif|webp|bmp|avif|heic|heif)$"); }
    /** Archive clutter left by macOS and Windows. */
    static boolean clutter(String n) { return n.startsWith("__MACOSX/") || n.contains("/._") || n.startsWith("._") || n.endsWith("Thumbs.db") || n.endsWith(".DS_Store"); }
}
