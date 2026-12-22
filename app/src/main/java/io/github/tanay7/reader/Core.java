package io.github.tanay7.reader;

import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;

/** Pure-Java helpers (no Android types), shared by the UI and covered by JVM unit tests. */
final class Core {
    private Core() { }

    /**
     * Page placement in PDF points. Vertical mode stacks rows top to bottom; paged mode puts one slot per screen
     * left to right. A slot holds one page, or two side by side when {@code spread}. Returns
     * {px[], py[], {docW, docH, slotW, maxPageHeight}}.
     */
    static float[][] layout(float[] pw, float[] ph, boolean paged, boolean spread, float g) {
        int n = pw.length, per = spread ? 2 : 1;
        float mw = 1, mh = 1;
        for (int i = 0; i < n; i++) { mw = Math.max(mw, pw[i]); mh = Math.max(mh, ph[i]); }
        float[] px = new float[n], py = new float[n];
        float slotW = per * mw + (per - 1) * g, pos = g;
        for (int i = 0; i < n; i += per) {
            float rh = 0;
            for (int j = i; j < Math.min(n, i + per); j++) rh = Math.max(rh, ph[j]);
            float left = paged ? pos : g;
            for (int j = i; j < Math.min(n, i + per); j++) {
                px[j] = per == 1 ? left + (slotW - pw[j]) / 2 : j == i ? left + slotW / 2 - g / 2 - pw[j] : left + slotW / 2 + g / 2;
                py[j] = paged ? g + (mh - ph[j]) / 2 : pos + (rh - ph[j]) / 2;
            }
            pos += (paged ? slotW : rh) + g;
        }
        return new float[][]{px, py, {paged ? pos : slotW + 2 * g, paged ? mh + 2 * g : pos, slotW, mh}};
    }

    /** Centre x of the slot holding page p in paged mode (same arithmetic as {@link #layout}). */
    static float slotCenter(int p, boolean spread, float slotW, float g) { return g + (p / (spread ? 2 : 1)) * (slotW + g) + slotW / 2; }

    /** 4x5 colour matrix that maps white to {@code paper} and black to {@code ink}, channel by channel. */
    static float[] tint(int paper, int ink) {
        float[] m = new float[20];
        for (int c = 0; c < 3; c++) {
            int sh = 16 - 8 * c;
            float s = (paper >> sh) & 255, k = (ink >> sh) & 255;
            m[c * 6] = (s - k) / 255f; m[c * 5 + 4] = k;
        }
        m[18] = 1;
        return m;
    }

    /**
     * Decodes text: BOM, else validated UTF-8, else windows-1252; a non-null cs[0] forces that charset.
     * {@code cut} = the bytes are a truncated read, so an incomplete UTF-8 sequence at the very end is tolerated.
     */
    static String decode(byte[] b, boolean cut, String[] cs, boolean[] bom) {
        int n = b.length;
        if (cs[0] == null) {
            if (n >= 3 && (b[0] & 255) == 0xEF && (b[1] & 255) == 0xBB && (b[2] & 255) == 0xBF) { cs[0] = "UTF-8"; bom[0] = true; return new String(b, 3, n - 3, StandardCharsets.UTF_8); }
            if (n >= 2 && (b[0] & 255) == 0xFF && (b[1] & 255) == 0xFE) { cs[0] = "UTF-16LE"; bom[0] = true; return new String(b, 2, n - 2, StandardCharsets.UTF_16LE); }
            if (n >= 2 && (b[0] & 255) == 0xFE && (b[1] & 255) == 0xFF) { cs[0] = "UTF-16BE"; bom[0] = true; return new String(b, 2, n - 2, StandardCharsets.UTF_16BE); }
            ByteBuffer in = ByteBuffer.wrap(b);
            boolean bad = StandardCharsets.UTF_8.newDecoder().decode(in, CharBuffer.allocate(n), !cut).isError() || in.remaining() > 3;
            cs[0] = bad ? "windows-1252" : "UTF-8";
        }
        try { return new String(b, Charset.forName(cs[0])); } catch (Exception e) { cs[0] = "UTF-8"; return new String(b, StandardCharsets.UTF_8); }
    }

    /** Case-insensitive search for q in s from index {@code from}, stepping d (+1 forward, -1 back); -1 if none. A start past either end is clamped. */
    static int scan(String s, String q, int from, int d) {
        for (int i = d > 0 ? Math.max(0, from) : Math.min(from, s.length() - q.length()); i >= 0 && i <= s.length() - q.length(); i += d) if (s.regionMatches(true, i, q, 0, q.length())) return i;
        return -1;
    }

    /**
     * Start offsets of display chunks for the large-file view: each chunk ends after a newline once it reaches
     * {@code target} chars, or is cut at {@code max} chars when a line is longer than that.
     */
    static int[] chunks(String s, int target, int max) {
        int[] out = new int[16]; int n = 0;
        for (int i = 0; i < s.length(); ) {
            if (n == out.length) out = Arrays.copyOf(out, n * 2);
            out[n++] = i;
            int e = Math.min(s.length(), i + target), nl = s.indexOf('\n', e);
            int cut = Math.min(s.length(), i + max);
            if (cut < s.length() && cut > i + 1 && Character.isLowSurrogate(s.charAt(cut))) cut--; // never between the two halves of an emoji
            i = nl >= 0 && nl - i < max ? nl + 1 : cut;
        }
        return n == 0 ? new int[]{0} : Arrays.copyOf(out, n);
    }

    /** Scroll thumb on a track of length {@code track}: {top, length}, from the visible length, scroll range and position. */
    static float[] thumb(float track, float view, float range, float pos, float min) {
        float h = view + range <= 0 ? track : Math.min(track, Math.max(min, track * view / (view + range)));
        return new float[]{range <= 0 ? 0 : (track - h) * Math.max(0, Math.min(1, pos / range)), h};
    }

    /** Inverse of {@link #thumb}: the scroll position when a thumb of length h has been dragged so its top is at {@code top}. */
    static float thumbPos(float track, float h, float range, float top) {
        return track <= h ? 0 : Math.max(0, Math.min(1, top / (track - h))) * range;
    }

    /** Distance from the point (px,py) to the segment (ax,ay)-(bx,by). */
    static float segDist(float px, float py, float ax, float ay, float bx, float by) {
        float dx = bx - ax, dy = by - ay, l2 = dx * dx + dy * dy;
        float t = l2 == 0 ? 0 : Math.max(0, Math.min(1, ((px - ax) * dx + (py - ay) * dy) / l2));
        return (float) Math.hypot(px - ax - t * dx, py - ay - t * dy);
    }

    /** Space-separated coordinates rounded to 0.1, "NaN" marking pen-up. */
    static String pts(float[] a, int len) {
        StringBuilder s = new StringBuilder();
        for (int j = 0; j < len; j++) s.append(Float.isNaN(a[j]) ? "NaN" : String.valueOf(Math.round(a[j] * 10) / 10f)).append(' ');
        return s.toString().trim();
    }

    /** Inverse of {@link #pts}; tokens that are not numbers are skipped. */
    static float[] parse(String s) {
        String[] v = s.trim().split(" ");
        float[] f = new float[v.length];
        int k = 0;
        for (String x : v) try { f[k] = Float.parseFloat(x); k++; } catch (NumberFormatException ignored) { }
        return Arrays.copyOf(f, k);
    }

    /** {words, characters, characters other than white space, lines}; characters are code points, so an emoji counts once. */
    static int[] counts(String s) {
        int w = 0, ns = 0, lines = s.isEmpty() ? 0 : 1; boolean in = false;
        for (int i = 0; i < s.length(); ) {
            int c = s.codePointAt(i); i += Character.charCount(c);
            if (c == '\n') lines++;
            if (Character.isWhitespace(c) || Character.isSpaceChar(c)) in = false;
            else { ns++; if (!in) { w++; in = true; } }
        }
        return new int[]{w, s.codePointCount(0, s.length()), ns, lines};
    }

    /**
     * Pages from text like "1-5, 8, 12-" (1-based, inclusive, an open end runs to the last page): 0-based, first-seen
     * order, no repeats; empty if invalid. Pages the document doesn't have are left out: "12-" of 10 pages is none.
     */
    static int[] ranges(String spec, int n) {
        LinkedHashSet<Integer> out = new LinkedHashSet<>();
        for (String part : spec.split(",")) {
            part = part.trim();
            if (part.isEmpty()) continue;
            int a, b, d = part.indexOf('-');
            try {
                if (d < 0) a = b = Integer.parseInt(part);
                else { String x = part.substring(0, d).trim(), y = part.substring(d + 1).trim(); a = x.isEmpty() ? 1 : Integer.parseInt(x); b = y.isEmpty() ? Math.max(a, n) : Integer.parseInt(y); }
            } catch (NumberFormatException e) { return new int[0]; }
            if (a > b) { int t = a; a = b; b = t; }
            for (int p = Math.max(1, a); p <= Math.min(n, b); p++) out.add(p - 1);
        }
        int[] r = new int[out.size()]; int k = 0;
        for (int p : out) r[k++] = p;
        return r;
    }

    /** Bounds {left, top, right, bottom} (right/bottom exclusive) of pixels with any channel below thr; null on a blank image. */
    static int[] ink(int[] px, int w, int h, int thr) {
        int l = w, t = h, r = -1, b = -1;
        for (int y = 0; y < h; y++)
            for (int x = 0; x < w; x++) {
                int c = px[y * w + x];
                if (((c >> 16) & 255) < thr || ((c >> 8) & 255) < thr || (c & 255) < thr) { l = Math.min(l, x); r = Math.max(r, x); t = Math.min(t, y); b = Math.max(b, y); }
            }
        return r < 0 ? null : new int[]{l, t, r + 1, b + 1};
    }

    /**
     * One crop for every page, {left, top, right, bottom} as fractions of the page: the union of the sample pages' ink
     * bounds ({l, t, r, b, width, height}, null = blank page) plus a margin, never narrower or shorter than 30 %.
     */
    static float[] trim(List<int[]> boxes, float margin) {
        float l = 1, t = 1, r = 0, b = 0;
        for (int[] x : boxes) {
            if (x == null) continue;
            l = Math.min(l, x[0] / (float) x[4]); t = Math.min(t, x[1] / (float) x[5]); r = Math.max(r, x[2] / (float) x[4]); b = Math.max(b, x[3] / (float) x[5]);
        }
        if (r <= l || b <= t) return new float[]{0, 0, 1, 1};
        float[] h = span(l - margin, r + margin), v = span(t - margin, b + margin);
        return new float[]{h[0], v[0], h[1], v[1]};
    }
    static float[] span(float a, float b) {
        a = Math.max(0, a); b = Math.min(1, b);
        if (b - a < .3f) { a = Math.max(0, Math.min(.7f, (a + b) / 2 - .15f)); b = a + .3f; }
        return new float[]{a, b};
    }

    /** Worker threads for a parallel job: one per core, no more than free memory allows at perThread bytes each, at least one. */
    static int threads(int cores, long freeMem, long perThread) { return (int) Math.max(1, Math.min(cores, freeMem / Math.max(1, perThread))); }

    /** Start offsets of q in s (case-insensitive, non-overlapping, left to right). */
    static int[] all(String s, String q) {
        int[] r = new int[16]; int k = 0;
        if (q.isEmpty()) return new int[0];
        for (int i = scan(s, q, 0, 1); i >= 0; i = scan(s, q, i + q.length(), 1)) { if (k == r.length) r = Arrays.copyOf(r, k * 2); r[k++] = i; }
        return Arrays.copyOf(r, k);
    }
}
