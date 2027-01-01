package io.github.tanay7.reader;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.junit.Test;

/** Formula and data-flow tests for the pure helpers in {@link Core}. */
public class CoreTest {
    static final float G = 12, E = 1e-3f;

    @Test public void verticalLayoutMatchesHandComputedValues() {
        float[][] l = Core.layout(new float[]{612, 792, 300}, new float[]{792, 612, 400}, false, false, G);
        assertArrayEquals(new float[]{102, 12, 258}, l[0], E);           // centred in the 792-wide column
        assertArrayEquals(new float[]{12, 816, 1440}, l[1], E);          // stacked with 12-point gaps
        assertArrayEquals(new float[]{816, 1852, 792, 792}, l[2], E);    // docW, docH, slotW, max height
    }

    @Test public void pagedLayoutAndSlotCentre() {
        float[][] l = Core.layout(new float[]{612, 792}, new float[]{792, 612}, true, false, G);
        assertArrayEquals(new float[]{102, 816}, l[0], E);
        assertArrayEquals(new float[]{12, 102}, l[1], E);
        assertEquals(816 + 396, Core.slotCenter(1, false, l[2][2], G), E);
        assertEquals(12 + 396, Core.slotCenter(0, false, l[2][2], G), E);
    }

    @Test public void spreadLayoutPutsPairsAroundTheCentreGap() {
        float[][] l = Core.layout(new float[]{612, 612, 300}, new float[]{792, 612, 400}, false, true, G);
        assertEquals(12, l[0][0], E); assertEquals(636, l[0][1], E);    // widest page 612: 12 + 612 + gap 12 = 636
        assertEquals(102, l[1][1], E);                                   // shorter page centred in its row
        assertEquals(324, l[0][2], E); assertEquals(816, l[1][2], E);    // odd last page sits left of centre
        assertEquals(1260, l[2][0], E);                                  // docW = 2 * 612 + 3 * 12
    }

    /** Permutations of random page sizes, all four modes: pages never overlap and stay inside the document. */
    @Test public void layoutInvariantsHoldForRandomDocuments() {
        Random r = new Random(7);
        for (int it = 0; it < 400; it++) {
            int n = 1 + r.nextInt(9);
            float[] w = new float[n], h = new float[n];
            for (int i = 0; i < n; i++) { w[i] = 50 + r.nextInt(900); h[i] = 50 + r.nextInt(900); }
            for (int mode = 0; mode < 4; mode++) {
                boolean paged = (mode & 1) != 0, spread = (mode & 2) != 0;
                float[][] l = Core.layout(w, h, paged, spread, G);
                for (int i = 0; i < n; i++) {
                    assertTrue(l[0][i] >= G - E && l[1][i] >= G - E);
                    assertTrue(l[0][i] + w[i] <= l[2][0] - G + E && l[1][i] + h[i] <= l[2][1] - G + E);
                    for (int j = i + 1; j < n; j++) {
                        boolean apart = l[0][i] + w[i] <= l[0][j] + E || l[0][j] + w[j] <= l[0][i] + E
                                || l[1][i] + h[i] <= l[1][j] + E || l[1][j] + h[j] <= l[1][i] + E;
                        assertTrue("overlap " + i + "/" + j + " mode " + mode, apart);
                    }
                    if (paged) { // the page lies inside its slot, whose centre slotCenter() reports
                        float c = Core.slotCenter(i, spread, l[2][2], G);
                        assertTrue(l[0][i] >= c - l[2][2] / 2 - E && l[0][i] + w[i] <= c + l[2][2] / 2 + E);
                    }
                }
            }
        }
    }

    static int apply(float[] m, int rgb) {
        int out = 0;
        for (int c = 0; c < 3; c++) {
            float v = m[c * 5] * ((rgb >> 16) & 255) + m[c * 5 + 1] * ((rgb >> 8) & 255) + m[c * 5 + 2] * (rgb & 255) + m[c * 5 + 4];
            out = out << 8 | Math.round(Math.max(0, Math.min(255, v)));
        }
        return out;
    }

    @Test public void tintMapsWhiteToPaperAndBlackToInk() {
        Random r = new Random(3);
        for (int it = 0; it < 200; it++) {
            int paper = r.nextInt(0xFFFFFF + 1), ink = r.nextInt(0xFFFFFF + 1);
            float[] m = Core.tint(paper, ink);
            assertEquals(paper, apply(m, 0xFFFFFF));
            assertEquals(ink, apply(m, 0x000000));
            assertEquals(1f, m[18], 0); // alpha unchanged
        }
        assertEquals(0x808080, apply(Core.tint(0xFFFFFF, 0x000000), 0x808080)); // identity for white/black
    }

    static String dec(byte[] b, String forced, String expectCs, boolean expectBom) { return dec(b, false, forced, expectCs, expectBom); }
    static String dec(byte[] b, boolean cut, String forced, String expectCs, boolean expectBom) {
        String[] cs = {forced}; boolean[] bom = {false};
        String s = Core.decode(b, cut, cs, bom);
        assertEquals(expectCs, cs[0]); assertEquals(expectBom, bom[0]);
        return s;
    }

    @Test public void decodeDetectsBomUtf8AndFallsBack() {
        assertEquals("héllo", dec(new byte[]{(byte) 0xEF, (byte) 0xBB, (byte) 0xBF, 'h', (byte) 0xC3, (byte) 0xA9, 'l', 'l', 'o'}, null, "UTF-8", true));
        assertEquals("hi", dec(new byte[]{(byte) 0xFF, (byte) 0xFE, 'h', 0, 'i', 0}, null, "UTF-16LE", true));
        assertEquals("hi", dec(new byte[]{(byte) 0xFE, (byte) 0xFF, 0, 'h', 0, 'i'}, null, "UTF-16BE", true));
        assertEquals("naïve €", dec("naïve €".getBytes(StandardCharsets.UTF_8), null, "UTF-8", false));
        assertEquals("café", dec("café".getBytes(Charset.forName("windows-1252")), null, "windows-1252", false));
        assertEquals("", dec(new byte[0], null, "UTF-8", false));
        // a read cut in the middle of a multi-byte character must not flip the whole file to windows-1252
        byte[] full = "abc€".getBytes(StandardCharsets.UTF_8), cut = java.util.Arrays.copyOf(full, full.length - 1);
        dec(cut, true, null, "UTF-8", false);
        dec(cut, false, null, "windows-1252", false);                    // the same bytes as a complete file are not UTF-8
        assertEquals("caf\u00e9 ok", dec("caf\u00e9 ok".getBytes(Charset.forName("windows-1252")), true, null, "windows-1252", false));
        assertEquals("café", dec("café".getBytes(StandardCharsets.ISO_8859_1), "ISO-8859-1", "ISO-8859-1", false));
        assertEquals("x", dec(new byte[]{'x'}, "no-such-charset", "UTF-8", false)); // unknown charset falls back safely
    }

    @Test public void scanFindsForwardBackwardAndIgnoresCase() {
        String s = "Alpha beta ALPHA gamma alpha";
        assertEquals(0, Core.scan(s, "alpha", 0, 1));
        assertEquals(11, Core.scan(s, "alpha", 1, 1));
        assertEquals(23, Core.scan(s, "alpha", 12, 1));
        assertEquals(-1, Core.scan(s, "alpha", 24, 1));
        assertEquals(11, Core.scan(s, "alpha", 22, -1));
        assertEquals(-1, Core.scan(s, "alpha", -2, -1));
        assertEquals(-1, Core.scan(s, "delta", 0, 1));
        assertEquals(-1, Core.scan("ab", "abc", 0, 1));
        assertEquals(23, Core.scan(s, "alpha", s.length() - 5, -1));
    }

    /** Chunks cover the text exactly once, in order, end after a newline when possible and never exceed max. */
    @Test public void chunksPartitionTextAtLineBreaks() {
        assertArrayEquals(new int[]{0}, Core.chunks("", 40, 80));
        Random r = new Random(5);
        for (int it = 0; it < 300; it++) {
            StringBuilder b = new StringBuilder();
            for (int n = r.nextInt(400); n > 0; n--) b.append(r.nextInt(12) == 0 ? '\n' : (char) ('a' + r.nextInt(26)));
            if (r.nextBoolean()) for (int n = r.nextInt(300); n > 0; n--) b.append('x');   // a very long line
            String s = b.toString();
            int[] c = Core.chunks(s, 40, 80);
            assertEquals(0, c[0]);
            for (int k = 0; k < c.length; k++) {
                int end = k + 1 < c.length ? c[k + 1] : s.length();
                assertTrue(end > c[k] || s.isEmpty());
                assertTrue("chunk too long", end - c[k] <= 80);
                if (end < s.length() && end - c[k] < 80) assertEquals('\n', s.charAt(end - 1)); // cut at a line break
            }
        }
    }

    @Test public void scrollThumbGeometryAndDragRoundTrip() {
        assertArrayEquals(new float[]{0, 100}, Core.thumb(400, 400, 1200, 0, 48), E);       // a quarter of the document is visible
        assertArrayEquals(new float[]{300, 100}, Core.thumb(400, 400, 1200, 1200, 48), E);  // at the end the thumb touches the bottom
        assertArrayEquals(new float[]{176, 48}, Core.thumb(400, 400, 99600, 49800, 48), E); // huge document: minimum length, halfway
        assertEquals(400f, Core.thumb(400, 400, 1, 0, 600)[1], E);                           // never longer than the track
        Random r = new Random(9);
        for (int i = 0; i < 200; i++) {
            float track = 200 + r.nextInt(2000), range = 1 + r.nextInt(100000), pos = r.nextFloat() * range;
            float[] t = Core.thumb(track, track, range, pos, 48);
            assertTrue(t[0] >= -E && t[0] + t[1] <= track + E);
            assertEquals(pos, Core.thumbPos(track, t[1], range, t[0]), range * 1e-3f + E); // dragging to where it is drawn changes nothing
        }
        assertEquals(0f, Core.thumbPos(400, 100, 1200, -50), E);   // dragged above the track
        assertEquals(1200f, Core.thumbPos(400, 100, 1200, 900), E); // dragged below it
    }

    @Test public void edgeCasesFromTheAudit() {
        String s = "alpha beta alpha";
        assertEquals(11, Core.scan(s, "alpha", 99, -1));  // a start past the end, searching back
        assertEquals(0, Core.scan(s, "alpha", -5, 1));    // a start before the beginning, searching forward
        assertEquals(-1, Core.scan(s, "alpha", 99, 1));
        assertEquals(-1, Core.scan("", "a", 0, -1));
        String e = "\uD83D\uDE00".repeat(30); // emoji only: no line breaks to cut at
        for (int i : Core.chunks(e, 7, 9)) assertFalse(Character.isLowSurrogate(e.charAt(i)));
        assertEquals(60, Core.chunks(e, 1, 1).length); // max 1 can't keep pairs whole, but still ends
        assertArrayEquals(new float[]{0, 100}, Core.thumb(100, 50, 0, 0, 8), 0f); // nothing to scroll: no NaN
        assertArrayEquals(new float[]{0, 100}, Core.thumb(100, 0, 0, 0, 8), 0f); // a view not laid out yet
    }

    @Test public void segmentDistance() {
        assertEquals(1f, Core.segDist(0, 1, -1, 0, 1, 0), E);     // above the middle of the segment
        assertEquals(2f, Core.segDist(3, 0, -1, 0, 1, 0), E);     // beyond the end: distance to the end point
        assertEquals(5f, Core.segDist(3, 4, 0, 0, 0, 0), E);      // zero-length segment
        assertEquals(0f, Core.segDist(.5f, .5f, 0, 0, 1, 1), E);  // on the segment
    }

    @Test public void pointsRoundTripWithPenUp() {
        float[] a = {1.04f, 2.96f, Float.NaN, Float.NaN, -3.5f, 100f};
        String t = Core.pts(a, a.length);
        assertEquals("1.0 3.0 NaN NaN -3.5 100.0", t);
        float[] b = Core.parse(t);
        assertEquals(6, b.length);
        assertTrue(Float.isNaN(b[2]) && Float.isNaN(b[3]));
        assertEquals(-3.5f, b[4], 0);
        assertArrayEquals(new float[]{1, 2}, Core.parse(" 1 x 2 "), 0); // junk tokens skipped
        assertEquals(0, Core.parse("").length);
        assertFalse(Core.pts(new float[]{5}, 0).contains("5"));
    }

    @Test public void wordCharacterAndLineCounts() {
        assertArrayEquals(new int[]{0, 0, 0, 0}, Core.counts(""));
        assertArrayEquals(new int[]{4, 21, 17, 2}, Core.counts("Hello  world\nnew line"));      // runs of spaces split once
        assertArrayEquals(new int[]{2, 5, 3, 3}, Core.counts("a😀\n\nb"));                     // an emoji is one character
        assertArrayEquals(new int[]{1, 4, 3, 2}, Core.counts("tab\n"));                          // a final newline starts a line
        assertArrayEquals(new int[]{2, 3, 2, 1}, Core.counts("x y"));                       // no-break space separates words
    }

    @Test public void pageRanges() {
        assertArrayEquals(new int[]{0, 1, 2, 4, 8, 9}, Core.ranges("1-3, 5, 9-", 10));
        assertArrayEquals(new int[]{0, 1, 2}, Core.ranges("3-1", 10));                           // reversed range
        assertArrayEquals(new int[]{1, 0}, Core.ranges("2, 2, 1-2", 10));                        // first-seen order, no repeats
        assertArrayEquals(new int[]{0, 1}, Core.ranges("-2", 10));                               // open start
        assertArrayEquals(new int[0], Core.ranges("0, 12", 10));                                 // nothing inside the document
        assertArrayEquals(new int[0], Core.ranges("x", 10));
        assertArrayEquals(new int[]{9}, Core.ranges(" 10 ,, ", 10));
        assertArrayEquals(new int[0], Core.ranges("12-", 10));                                   // from past the end: none (not the last page)
        assertArrayEquals(new int[]{9}, Core.ranges("10-", 10));
    }

    @Test public void inkBoundsAndUniformTrim() {
        int W = 0xFFFFFFFF, K = 0xFF000000;
        int[] px = {W, W, W, W,  W, K, W, W,  W, W, 0xFFF0F0C0, W}; // 4 x 3; (2,2) is light yellow: blue 0xC0 < 235 counts as ink
        assertArrayEquals(new int[]{1, 1, 3, 3}, Core.ink(px, 4, 3, 235));
        assertEquals(null, Core.ink(new int[]{W, W, W, W}, 2, 2, 235));
        List<int[]> boxes = new ArrayList<>();
        boxes.add(new int[]{20, 10, 80, 90, 100, 100}); boxes.add(null); boxes.add(new int[]{30, 5, 90, 95, 100, 100});
        assertArrayEquals(new float[]{.18f, .03f, .92f, .97f}, Core.trim(boxes, .02f), 1e-5f);   // union plus margin
        List<int[]> narrow = new ArrayList<>(); narrow.add(new int[]{45, 40, 50, 60, 100, 100});
        float[] t = Core.trim(narrow, 0);
        assertEquals(.3f, t[2] - t[0], 1e-5f); assertEquals(.3f, t[3] - t[1], 1e-5f);             // never narrower than 30 %
        assertTrue(t[0] <= .45f && t[2] >= .5f);                                                  // and still holds the ink
        assertArrayEquals(new float[]{0, 0, 1, 1}, Core.trim(new ArrayList<>(), .02f), 0);        // blank pages: no crop
        assertArrayEquals(new float[]{0, .3f}, Core.span(-.1f, .05f), 1e-5f);                    // pushed inside the page
        assertArrayEquals(new float[]{.7f, 1}, Core.span(.95f, 1.2f), 1e-5f);
    }

    @Test public void threadCountFollowsCoresAndMemory() {
        long mb = 1 << 20;
        assertEquals(8, Core.threads(8, 4096 * mb, 160 * mb));
        assertEquals(6, Core.threads(8, 1000 * mb, 160 * mb));
        assertEquals(1, Core.threads(8, 0, 160 * mb));
        assertEquals(1, Core.threads(1, 9999 * mb, 160 * mb));
        assertEquals(2, Core.threads(2, -5, 0) + 1);                                              // nonsense input still gives 1
    }

    @Test public void findAllForReplace() {
        assertArrayEquals(new int[]{0, 2, 5, 7}, Core.all("aXa xa A", "a"));
        assertArrayEquals(new int[]{0, 2}, Core.all("aaaa", "aa"));                               // non-overlapping
        assertArrayEquals(new int[0], Core.all("abc", ""));
        assertArrayEquals(new int[0], Core.all("abc", "abcd"));
        String big = "ab".repeat(40);
        assertEquals(40, Core.all(big, "B").length);                                               // grows past its first buffer
    }

    /** A document's text colours on the theme's page: what reads well stays, what doesn't keeps its tint. */
    @Test public void textColoursCanBeRead() {
        int page = 0xFF2D3132, grey = 0xFF475569, blue = 0xFF2563EB; // a dark grey theme with a document made for white paper
        assertTrue(Rich.contrast(grey, page) < 2);
        try {
            Rich.page = page;
            assertEquals(page, Rich.under(0xFFEFF1F0)); assertEquals(0xFFFFFFFF, Rich.under(0xFF000000)); // (text that isn't the view's own)
            Rich.page = 0; assertEquals(0xFF121212, Rich.under(0xFFEFF1F0));
        } finally { Rich.page = 0; }
        for (String t : Ui.THEMES) {
            int bg = Ui.hex(t.split(",")[2]);
            for (int c : new int[]{grey, blue, 0xFF000000, 0xFFFFFFFF, 0xFFFF0000, 0xFF00FF00, 0xFFFFFF00, 0xFF808080, bg}) {
                int r = Rich.readable(c, bg, 4.5);
                assertTrue(t + " " + Integer.toHexString(c) + " as " + Integer.toHexString(r), Rich.contrast(r, bg) >= 4.5 && r >>> 24 == 255);
                if (Rich.contrast(c, bg) >= 4.5) assertEquals(c, r);
            }
        }
        int g = Rich.readable(grey, page, 4.5), b = Rich.readable(blue, page, 4.5);
        assertTrue("still a grey, not white", Rich.contrast(g, page) < 6 && (g & 255) > (g >> 16 & 255));
        assertTrue("still blue", (b & 255) > (b >> 16 & 255) + 60);
        assertEquals(0xFFFF0000, Rich.readable(0xFFFF0000, 0xFFFFFFFF, 2.2)); // on paper the document's own colours
    }
}
