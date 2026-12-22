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
     * POSIX extended headers give long paths, and the sizes of files over 8 GB. Stops at the end marker, or at a header
     * whose size can't be right.
     */
    static List<Object[]> tar(RandomAccessFile r) throws IOException {
        ArrayList<Object[]> out = new ArrayList<>();
        byte[] h = new byte[512];
        long pos = 0, len = r.length();
        String longName = null; long bigSize = -1;
        for (int guard = 0; pos + 512 <= len && guard < 2_000_000; guard++) {
            r.seek(pos);
            r.readFully(h);
            boolean zero = true;
            for (byte x : h) if (x != 0) { zero = false; break; }
            if (zero) break; // the end
            char type = (char) h[156];
            boolean about = type == 'L' || type == 'K' || type == 'x' || type == 'g'; // says something about the next entry
            long size = bigSize >= 0 && !about ? bigSize : octal(h, 124, 12), data = pos + 512;
            if (size < 0 || size > len - data) break;
            pos = data + (size + 511) / 512 * 512;
            if (!about) bigSize = -1;
            if (type == 'L') { longName = cstr(read(r, data, (int) Math.min(size, 1 << 16))); continue; } // the next entry's GNU long name
            if (type == 'x') {
                byte[] x = read(r, data, (int) Math.min(size, 1 << 20)); String p = pax(x, "path"), z = pax(x, "size");
                if (p != null) longName = p;
                if (z != null) try { bigSize = Long.parseLong(z.trim()); } catch (NumberFormatException ignored) { }
                continue;
            }
            if (type == 'g' || type == 'K') continue;
            String name = longName != null ? longName : (Docs.at(h, 512, 257, "ustar") && h[345] != 0 ? cstr(h, 345, 155) + "/" : "") + cstr(h, 0, 100);
            longName = null;
            if ((type == '0' || type == 0 || type == '7') && !name.endsWith("/")) out.add(new Object[]{name, size, data});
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
            boolean dx = Character.isDigit(x), dy = Character.isDigit(y);
            if (dx && dy) {
                int ei = i, ej = j;
                while (ei < a.length() && Character.isDigit(a.charAt(ei))) ei++;
                while (ej < b.length() && Character.isDigit(b.charAt(ej))) ej++;
                while (i < ei - 1 && Character.digit(a.charAt(i), 10) == 0) i++; // leading zeros
                while (j < ej - 1 && Character.digit(b.charAt(j), 10) == 0) j++;
                if (ei - i != ej - j) return Integer.compare(ei - i, ej - j);
                for (; i < ei; i++, j++) { int c = Character.digit(a.charAt(i), 10) - Character.digit(b.charAt(j), 10); if (c != 0) return c; }
            } else { // (every number has the place of '0' among other characters, also one in another script's digits: one order for all names)
                int c = Character.compare(dx ? '0' : Character.toLowerCase(x), dy ? '0' : Character.toLowerCase(y));
                if (c != 0) return c;
                i++; j++;
            }
        }
        return Integer.compare(a.length() - i, b.length() - j);
    }
    /** A name an extracted file can safely have: the entry's last part, without characters file names can't hold, at most 120 characters and 240 bytes (a file name can have 255). */
    static String safeName(String entry) {
        List<String> p = safePath(entry);
        String n = p.isEmpty() ? "file" : p.get(p.size() - 1);
        if (n.length() <= 80) return n; // (240 bytes at most)
        int d = n.lastIndexOf('.'); String ext = d > 0 && n.length() - d <= 12 ? n.substring(d) : "";
        int k = Math.min(n.length(), 120) - ext.length(), max = 240 - ext.getBytes(StandardCharsets.UTF_8).length;
        String s = n.substring(0, k);
        while (s.getBytes(StandardCharsets.UTF_8).length > max || Character.isHighSurrogate(s.charAt(s.length() - 1))) s = s.substring(0, s.length() - 1);
        return s + ext;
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
