package io.github.tanay7.reader;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.Deflater;
import org.junit.Test;

/** Parser, outline, geometry and incremental-writer tests for {@link PdfLite}. */
public class PdfLiteTest {
    /** Objects 2..14 of the fixture; object 1 (catalog) is added by the builders. */
    static final String[] BODY = {
            "<< /Type /Pages /Kids [3 0 R 6 0 R 8 0 R] /Count 3 /MediaBox [0 0 600 800] >>",
            "<< /Type /Pages /Kids [4 0 R 5 0 R] /Count 2 /Parent 2 0 R /Rotate 90 >>",
            "<< /Type /Page /Parent 3 0 R /CropBox [10 20 510 720] /Annots [7 0 R] >>",
            "<< /Type /Page /Parent 3 0 R /Rotate 270 >>",
            "<< /Type /Pages /Count 0 /Parent 2 0 R >>",            // empty node without /Kids: not a page
            "<< /Type /Annot /Subtype /Link /Rect [0 0 10 10] >>",
            "<< /Type /Page /Parent 2 0 R /Rotate 180 /MediaBox [0 0 300 400] >>",
            "<< /Type /Outlines /First 10 0 R /Last 11 0 R /Count 2 >>",
            "<< /Title (Chapter \\(1\\)) /Parent 9 0 R /Next 11 0 R /Dest [5 0 R /XYZ 0 0 0] >>",
            "<< /Title <FEFF0042006500EF00740061> /Parent 9 0 R /Prev 10 0 R /First 12 0 R /A << /S /GoTo /D (named2) >> >>",
            "<< /Title (Old style) /Parent 11 0 R /Dest /Old >>",
            "<< /Kids [14 0 R] >>",
            "<< /Limits [(a) (z)] /Names [(named1) [4 0 R /Fit] (named2) << /D [8 0 R /Fit] >>] >>",
    };
    static final String CATALOG = "<< /Type /Catalog /Pages 2 0 R /Outlines 9 0 R /Names << /Dests 13 0 R >> /Dests << /Old [5 0 R /Fit] >> >>";

    static byte[] latin1(String s) { return s.getBytes(StandardCharsets.ISO_8859_1); }

    /** Classic xref-table PDF; objs[i] becomes object i+1. */
    static byte[] classic(String... objs) {
        StringBuilder s = new StringBuilder("%PDF-1.7\n%âãÏÓ\n");
        int[] off = new int[objs.length];
        for (int i = 0; i < objs.length; i++) { off[i] = s.length(); s.append(i + 1).append(" 0 obj\n").append(objs[i]).append("\nendobj\n"); }
        int x = s.length();
        s.append("xref\n0 ").append(objs.length + 1).append("\n0000000000 65535 f\r\n");
        for (int o : off) s.append(String.format("%010d 00000 n\r\n", o));
        s.append("trailer\n<< /Size ").append(objs.length + 1).append(" /Root 1 0 R /ID [<0a0b> <0a0b>] >>\nstartxref\n").append(x).append("\n%%EOF\n");
        return latin1(s.toString());
    }
    static String[] fixture() { String[] o = new String[BODY.length + 1]; o[0] = CATALOG; System.arraycopy(BODY, 0, o, 1, BODY.length); return o; }

    /** PDF 1.5 style: objects 2..14 compressed in an object stream, trailer data in a /Type /XRef stream dict. */
    static byte[] objectStream() {
        StringBuilder head = new StringBuilder(), body = new StringBuilder();
        for (int i = 0; i < BODY.length; i++) { head.append(i + 2).append(' ').append(body.length()).append(' '); body.append(BODY[i]).append('\n'); }
        byte[] raw = latin1(head + body.toString()), z = new byte[raw.length * 2 + 64];
        Deflater d = new Deflater(); d.setInput(raw); d.finish(); int zl = d.deflate(z); d.end();
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.writeBytes(latin1("%PDF-1.7\n1 0 obj\n" + CATALOG + "\nendobj\n15 0 obj\n<< /Type /ObjStm /N " + BODY.length + " /First " + head.length()
                + " /Filter /FlateDecode /Length " + zl + " >>\nstream\n"));
        o.write(z, 0, zl);
        int x = o.size() + 18;
        o.writeBytes(latin1("\nendstream\nendobj\n16 0 obj\n<< /Type /XRef /Root 1 0 R /Size 17 /W [1 2 1] /Length 0 >>\nstream\n\nendstream\nendobj\nstartxref\n" + x + "\n%%EOF\n"));
        return o.toByteArray();
    }

    static void checkStructure(PdfLite L) {
        assertEquals(Arrays.asList(4, 5, 8), L.pages);                   // nested tree, empty /Pages node skipped
        ArrayList<Object[]> ol = L.outline();
        assertEquals(3, ol.size());
        assertArrayEquals(new Object[]{"Chapter (1)", 1, 0}, ol.get(0)); // escaped parens, explicit /Dest
        assertArrayEquals(new Object[]{"Beïta", 2, 0}, ol.get(1));       // UTF-16 title, GoTo action via name tree
        assertArrayEquals(new Object[]{"Old style", 1, 1}, ol.get(2));   // child item, PDF 1.1 /Dests name
        assertFalse(L.encrypted());
    }

    @Test public void classicFileStructureAndOutline() { checkStructure(new PdfLite(classic(fixture()))); }
    @Test public void compressedObjectStreamStructureAndOutline() { checkStructure(new PdfLite(objectStream())); }

    @Test public void parserPrimitives() {
        Object v = new PdfLite.P(latin1("<< /A 12 /B (x\\(y\\)\\101\\n) /C <41 4> /D [1 0 R 2 /N true false null] /E -1.5 % c\n /F 3 0 R >>"), 0).val();
        @SuppressWarnings("unchecked") Map<String, Object> d = (Map<String, Object>) v;
        assertEquals(12.0, d.get("/A"));
        assertEquals("x(y)A\n", new String((byte[]) d.get("/B"), StandardCharsets.ISO_8859_1));
        assertArrayEquals(new byte[]{0x41, 0x40}, (byte[]) d.get("/C"));   // odd hex digit count pads with 0
        List<?> a = (List<?>) d.get("/D");
        assertEquals(6, a.size());
        assertEquals(1, ((PdfLite.Ref) a.get(0)).n);
        assertEquals(2.0, a.get(1)); assertEquals("/N", a.get(2)); assertEquals(Boolean.TRUE, a.get(3)); assertEquals(Boolean.FALSE, a.get(4));
        assertEquals(null, a.get(5));
        assertEquals(-1.5, d.get("/E"));
        assertEquals(3, ((PdfLite.Ref) d.get("/F")).n);                    // comment skipped
    }

    @Test public void displayToUserSpaceForEveryRotation() {
        PdfLite L = new PdfLite(classic(fixture()));
        float[] g0 = L.geom(0);                                             // Rotate 90 inherited, CropBox ∩ MediaBox
        assertArrayEquals(new float[]{10, 20, 510, 720, 90}, g0, 0);
        assertArrayEquals(new float[]{10, 20}, PdfLite.user(g0, 0, 0), 0);  // display top-left = box bottom-left
        assertArrayEquals(new float[]{10, 720}, PdfLite.user(g0, 700, 0), 0);
        assertArrayEquals(new float[]{510, 20}, PdfLite.user(g0, 0, 500), 0);
        float[] g1 = L.geom(1);                                             // own /Rotate 270, inherited MediaBox
        assertArrayEquals(new float[]{0, 0, 600, 800, 270}, g1, 0);
        assertArrayEquals(new float[]{600, 800}, PdfLite.user(g1, 0, 0), 0);
        assertArrayEquals(new float[]{0, 0}, PdfLite.user(g1, 800, 600), 0);
        float[] g2 = L.geom(2);
        assertArrayEquals(new float[]{300, 0}, PdfLite.user(g2, 0, 0), 0);  // 180: top-left = bottom-right
        assertArrayEquals(new float[]{0, 400}, PdfLite.user(g2, 300, 400), 0);
        float[] g = {5, 7, 105, 207, 0};
        assertArrayEquals(new float[]{5, 207}, PdfLite.user(g, 0, 0), 0);   // 0: top-left = top-left
        assertArrayEquals(new float[]{105, 7}, PdfLite.user(g, 100, 200), 0);
    }

    @Test public void incrementalUpdateKeepsOriginalAndAddsValidAnnotations() throws Exception {
        byte[] src = classic(fixture());
        PdfLite L = new PdfLite(src);
        int firstNew = L.next;
        L.ink(0, 0xFF1E88E5, false, 2, new float[]{10, 10, 50, 60, Float.NaN, Float.NaN, 70, 70}, 8);
        L.highlight(1, 0xFFFFD600, new float[]{5, 5, 40, 15}, "hi");
        L.note(2, 20, 30, "nötè");
        L.freeText(0, 72, 72, 12, 0xFF000000, "Hello\nWörld");
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        L.write(bo);
        byte[] out = bo.toByteArray();
        assertArrayEquals(src, Arrays.copyOf(out, src.length));             // original bytes untouched
        String tail = new String(out, src.length, out.length - src.length, StandardCharsets.ISO_8859_1);

        // every xref entry of the new section points exactly at "num gen obj"
        Matcher m = Pattern.compile("(\\d+) 1\n(\\d{10}) (\\d{5}) n\r\n").matcher(tail.substring(tail.indexOf("\nxref\n")));
        int entries = 0;
        while (m.find()) {
            entries++;
            int off = Integer.parseInt(m.group(2));
            String at = new String(out, off, 24, StandardCharsets.ISO_8859_1);
            assertTrue(at, at.startsWith(m.group(1) + " " + Integer.parseInt(m.group(3)) + " obj"));
        }
        assertEquals(L.added.size(), entries);
        assertTrue(tail.contains("/Prev " + L.startxref));
        assertTrue(tail.contains("/Size " + L.next) && tail.contains("/Root 1 0 R") && tail.contains("/ID [<0a0b> <0a0b> ]"));
        Matcher sx = Pattern.compile("startxref\n(\\d+)\n%%EOF\n$").matcher(tail);
        assertTrue(sx.find());
        assertTrue(new String(out, Integer.parseInt(sx.group(1)), 5, StandardCharsets.ISO_8859_1).equals("xref\n"));

        PdfLite R = new PdfLite(out);                                       // re-parse: the update is visible
        assertEquals(L.pages, R.pages);
        List<?> a0 = R.list(R.dict(new PdfLite.Ref(4, 0)).get("/Annots"));
        assertEquals(3, a0.size());                                         // existing link + ink + free text
        assertEquals(7, ((PdfLite.Ref) a0.get(0)).n);
        String[] want = {"/Ink", "/FreeText"};
        for (int i = 0; i < 2; i++) assertEquals(want[i], R.dict(a0.get(i + 1)).get("/Subtype"));
        assertEquals("/Highlight", R.dict(R.list(R.dict(new PdfLite.Ref(5, 0)).get("/Annots")).get(0)).get("/Subtype"));
        Map<String, Object> note = R.dict(R.list(R.dict(new PdfLite.Ref(8, 0)).get("/Annots")).get(0));
        assertEquals("/Text", note.get("/Subtype"));
        assertEquals("nötè", PdfLite.text(note.get("/Contents")));
        Map<String, Object> ink = R.dict(a0.get(1));
        assertEquals(2, R.list(ink.get("/InkList")).size());                // pen-up splits into two strokes
        assertNotNull(R.dict(R.dict(ink.get("/AP")).get("/N")));            // appearance stream present
        assertEquals(8, R.list(R.dict(R.list(R.dict(new PdfLite.Ref(5, 0)).get("/Annots")).get(0)).get("/QuadPoints")).size());
        assertTrue(firstNew > 14);
        new PdfLite(out).outline();                                         // still readable
    }

    @Test public void pdfDocEncodingAndHelveticaWidths() {
        assertEquals("A\u2013B \u201Cq\u201D \u20AC\u00E9", PdfLite.text(new byte[]{'A', (byte) 0x85, 'B', ' ', (byte) 0x8D, 'q', (byte) 0x8E, ' ', (byte) 0xA0, (byte) 0xE9}));
        assertEquals(41, PdfLite.PDFDOC.length());
        assertEquals(95, PdfLite.HELV.length);
        assertEquals(1.334f, PdfLite.helv("XX"), 1e-4f);
        assertEquals(2.944f, PdfLite.helv("W\u20AC\u0939"), 1e-4f);  // non-ASCII counts as the widest glyph, so boxes never clip
    }

    /** "Part of the page" mode: drawings are form XObjects painted by the page content; only the note stays an annotation. */
    @Test public void flatModeDrawsFromPageContent() throws Exception {
        PdfLite L = new PdfLite(classic(fixture()));
        L.flat = true;
        L.ink(0, 0xFF1E88E5, false, 2, new float[]{10, 10, 50, 60}, 4);
        L.highlight(0, 0xFFFFD600, new float[]{5, 5, 40, 15}, "hi");
        L.freeText(0, 72, 72, 12, 0xFF000000, "Hello");
        L.note(0, 20, 30, "n");
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        L.write(bo);
        PdfLite R = new PdfLite(bo.toByteArray());
        Map<String, Object> page = R.dict(new PdfLite.Ref(4, 0));
        assertEquals(2, R.list(page.get("/Annots")).size());                // the existing link + the sticky note
        List<?> cs = R.list(page.get("/Contents"));
        assertEquals(2, cs.size());                                          // "q", then the drawings (this page had no content)
        PdfLite.Stream q = (PdfLite.Stream) R.resolve(cs.get(0)), ops = (PdfLite.Stream) R.resolve(cs.get(1));
        assertEquals("q", new String(q.raw(), StandardCharsets.ISO_8859_1).trim());
        String o = new String(ops.raw(), StandardCharsets.ISO_8859_1);
        assertTrue(o.startsWith("Q\n"));
        Map<String, Object> xo = R.dict(R.dict(page.get("/Resources")).get("/XObject"));
        assertEquals(3, xo.size());
        for (String name : xo.keySet()) assertTrue(o.contains("q " + name + " Do Q"));
        assertEquals(L.pages, R.pages);
    }

    @Test public void encryptionIsDetected() {
        byte[] b = latin1(new String(classic(fixture()), StandardCharsets.ISO_8859_1).replace("/Root 1 0 R", "/Root 1 0 R /Encrypt 20 0 R"));
        PdfLite L = new PdfLite(b);
        assertTrue(L.encrypted());
        assertTrue(L.outline().isEmpty());                                  // encrypted titles are not decoded
    }

    /** Random truncation and byte corruption must never throw or hang. */
    static byte[] testdata(String n) throws java.io.IOException {
        java.io.File f = new java.io.File("../testdata/" + n); if (!f.exists()) f = new java.io.File("testdata/" + n);
        return java.nio.file.Files.readAllBytes(f.toPath());
    }
    static String outlineText(PdfLite L) { StringBuilder s = new StringBuilder(); for (Object[] e : L.outline()) s.append(Arrays.toString(e)).append('\n'); return s.toString(); }

    @Test(timeout = 120000) public void windowedBuffersReadAndWriteLikeOne() throws java.io.IOException {
        List<byte[]> docs = new ArrayList<>(List.of(classic(fixture()), objectStream()));
        for (String n : new String[]{"sample.pdf", "annotated-page.pdf", "annotated-editable.pdf", "locked.pdf"}) docs.add(testdata(n));
        for (byte[] d : docs) for (int shift : new int[]{4, 7, 10, 13}) { // windows of 16 bytes to 8 KB: objects, numbers and keywords cut everywhere
            PdfLite one = new PdfLite(d), win = new PdfLite(PdfLite.Buf.split(d, shift));
            String what = d.length + " bytes in windows of " + (1 << shift);
            assertEquals(what, one.pages, win.pages);
            assertEquals(what, one.trailer.keySet(), win.trailer.keySet());
            assertEquals(what, one.startxref, win.startxref);
            assertEquals(what, one.at, win.at);
            assertEquals(what, outlineText(one), outlineText(win));
            for (int p = 0; p < one.pages.size(); p++) assertArrayEquals(what, one.geom(p), win.geom(p), 0f);
            if (one.pages.isEmpty() || one.encrypted()) continue;
            one.freeText(0, 40, 40, 12, 0xFFCC0000, "same"); win.freeText(0, 40, 40, 12, 0xFFCC0000, "same");
            ByteArrayOutputStream x = new ByteArrayOutputStream(), y = new ByteArrayOutputStream();
            one.write(x); win.write(y);
            assertArrayEquals(what, x.toByteArray(), y.toByteArray());
            x.reset(); y.reset(); // and pages rewritten into a new file
            PdfLite.assemble(List.<Object[]>of(new Object[]{one, 0, 90}), x); PdfLite.assemble(List.<Object[]>of(new Object[]{win, 0, 90}), y);
            assertArrayEquals(what, x.toByteArray(), y.toByteArray());
        }
    }

    @Test(timeout = 300000) public void pdfPastTwoGigabytes() throws java.io.IOException {
        java.io.File f = java.io.File.createTempFile("big", ".pdf"); f.deleteOnExit();
        long gap = 2_200_000_000L, x; long[] off = new long[5];
        try (java.io.RandomAccessFile w = new java.io.RandomAccessFile(f, "rw")) { // a 2.2 GB stream first: a hole in the file, so no disk space
            StringBuilder h = new StringBuilder("%PDF-1.7\n");
            off[1] = h.length(); h.append("1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n");
            off[4] = h.length(); h.append("4 0 obj\n<< /Length ").append(gap).append(" >>\nstream\n");
            w.write(latin1(h.toString()));
            long pos = h.length() + gap;
            StringBuilder t = new StringBuilder("\nendstream\nendobj\n");
            off[2] = pos + t.length(); t.append("2 0 obj\n<< /Type /Pages /Kids [3 0 R] /Count 1 >>\nendobj\n");
            off[3] = pos + t.length(); t.append("3 0 obj\n<< /Type /Page /Parent 2 0 R /MediaBox [0 0 600 800] /Contents 4 0 R >>\nendobj\n");
            x = pos + t.length();
            t.append("xref\n0 5\n0000000000 65535 f\r\n");
            for (int i = 1; i <= 4; i++) t.append(String.format(java.util.Locale.ROOT, "%010d 00000 n\r\n", off[i]));
            t.append("trailer\n<< /Size 5 /Root 1 0 R >>\nstartxref\n").append(x).append("\n%%EOF\n");
            w.seek(pos); w.write(latin1(t.toString()));
        }
        PdfLite L;
        try (java.nio.channels.FileChannel ch = java.nio.channels.FileChannel.open(f.toPath())) { L = new PdfLite(PdfLite.Buf.map(ch)); }
        assertEquals(List.of(3), L.pages);
        assertEquals(x, L.startxref);
        assertEquals(off[3], (long) L.at.get(3));
        assertArrayEquals(new float[]{0, 0, 600, 800}, Arrays.copyOf(L.geom(0), 4), 0f);
        L.freeText(0, 50, 50, 12, 0xFFCC0000, "past 2 GB");
        long size = L.size;
        ByteArrayOutputStream tail = new ByteArrayOutputStream();
        long[] count = {0};
        L.write(new java.io.OutputStream() { // the original bytes are only counted; the update is kept
            @Override public void write(int c) { if (count[0]++ >= size) tail.write(c); }
            @Override public void write(byte[] b, int o, int n) { for (int i = 0; i < n; i++) write(b[o + i]); }
        });
        assertEquals(size + tail.size(), count[0]);
        String u = new String(tail.toByteArray(), StandardCharsets.ISO_8859_1);
        Matcher m = Pattern.compile("(\\d+) 1\\n(\\d{10}) (\\d{5}) n\r\n").matcher(u);
        int entries = 0;
        while (m.find()) { // every new object is where the xref says, past 2 GB
            long at = Long.parseLong(m.group(2));
            assertTrue(at > Integer.MAX_VALUE);
            assertTrue(u.startsWith(m.group(1) + " " + Integer.parseInt(m.group(3)) + " obj", (int) (at - size)));
            entries++;
        }
        assertTrue(entries >= 2); // the annotation and the page that lists it
        Matcher sx = Pattern.compile("startxref\\n(\\d+)\\n%%EOF\\n$").matcher(u);
        assertTrue(sx.find());
        assertTrue(u.startsWith("xref", (int) (Long.parseLong(sx.group(1)) - size)));
        assertTrue(u.contains("/Prev " + x));
    }

    @Test(timeout = 60000) public void deepNestingAndFlateBombsStayBounded() {
        // nesting far deeper than any real file is read flat instead of exhausting the stack
        assertTrue(new PdfLite.P(latin1("[".repeat(200_000) + "]".repeat(200_000)), 0).val() instanceof List);
        assertTrue(new PdfLite.P(latin1("<< /A ".repeat(200_000)), 0).val() instanceof Map);
        assertEquals(0, new PdfLite(classic("<< /Type /Catalog /Pages 2 0 R /X " + "[".repeat(100_000) + " >>")).pages.size());
        // a stream that inflates to 256 MB of zeros: decoding stops at 64 MB
        Deflater def = new Deflater();
        ByteArrayOutputStream z = new ByteArrayOutputStream(); byte[] zeros = new byte[1 << 20], buf = new byte[1 << 16];
        for (int k = 0; k < 256; k++) { def.setInput(zeros); while (!def.needsInput()) z.write(buf, 0, def.deflate(buf)); }
        def.finish(); while (!def.finished()) z.write(buf, 0, def.deflate(buf)); def.end();
        byte[] bomb = z.toByteArray();
        byte[] out = PdfLite.decode(new PdfLite.Stream(Map.of("/Filter", "/FlateDecode"), java.nio.ByteBuffer.wrap(bomb), 0, bomb.length));
        assertEquals(64 << 20, out.length);
    }

    @Test(timeout = 60000) public void survivesCorruptInput() {
        Random r = new Random(11);
        byte[][] seeds = {classic(fixture()), objectStream()};
        for (int it = 0; it < 600; it++) {
            byte[] b = seeds[it % 2].clone();
            if (r.nextBoolean()) b = Arrays.copyOf(b, r.nextInt(b.length + 1));
            for (int k = r.nextInt(12); k > 0 && b.length > 0; k--) b[r.nextInt(b.length)] = (byte) r.nextInt(256);
            PdfLite L = new PdfLite(b);
            L.outline();
            for (int p = 0; p < L.pages.size(); p++) L.geom(p);
        }
        assertEquals(0, new PdfLite(new byte[0]).pages.size());
    }

    // ---------- reading in place, new builders, new files ----------
    @Test(timeout = 20000) public void directAndPaddedBuffersParseLikeArrays() {
        byte[] src = classic(fixture());
        java.nio.ByteBuffer direct = java.nio.ByteBuffer.allocateDirect(src.length); direct.put(src); direct.flip(); // as a mapped file is read
        checkStructure(new PdfLite(direct));
        for (int shift = -12; shift <= 12; shift += 3) {   // objects across the scanner's 1 MB window boundary
            byte[] pad = new byte[(1 << 20) + shift]; Arrays.fill(pad, (byte) 'x'); pad[0] = '%'; pad[pad.length - 1] = '\n';
            byte[] all = new byte[pad.length + src.length];
            System.arraycopy(pad, 0, all, 0, pad.length); System.arraycopy(src, 0, all, pad.length, src.length);
            checkStructure(new PdfLite(all));
        }
    }

    @Test public void numbersAreCopiedExactly() {
        assertEquals("0.00048828125", PdfLite.exact(0.00048828125));
        assertEquals("3", PdfLite.exact(3.0)); assertEquals("-2.5", PdfLite.exact(-2.5)); assertEquals("0.0000001", PdfLite.exact(1e-7));
        StringBuilder sb = new StringBuilder(); PdfLite.ser(Arrays.asList(0.001, 612.0, -0.5), sb);
        assertEquals("[0.001 612 -0.5 ]", sb.toString());
    }

    static String text(byte[] b) { return new String(b, StandardCharsets.ISO_8859_1); }
    static byte[] run(PdfLite L) throws Exception { ByteArrayOutputStream o = new ByteArrayOutputStream(); L.write(o); return o.toByteArray(); }

    @Test public void markupStampCoverAndPictureAnnotations() throws Exception {
        PdfLite L = new PdfLite(classic(fixture()));
        float[] r = {50, 60, 150, 72};
        L.markup(0, 1, 0xFF0000FF, r, "under"); L.markup(1, 2, 0xFFFF0000, r, "strike"); L.markup(2, 3, 0xFF00FF00, r, "squiggle");
        L.box(0, 10, 10, 20, 0xFFC62828, "PAID", true, 0, null);
        L.box(1, 50, 60, 10, 0xFF000000, "new", false, 0xFFFFFFFF, r);
        L.image(2, 5, 5, 40, 30, new byte[]{1, 2, 3, 4, 5, 6}, false, 2, 1, new byte[]{(byte) 255, 0});
        String out = text(run(L));
        for (String k : new String[]{"/Subtype /Underline", "/Subtype /StrikeOut", "/Subtype /Squiggly", "/Subtype /Stamp /Name /Image", "/SMask", "2 Tr", "/Border [0 0 2]"})
            assertTrue(k, out.contains(k));
        assertEquals(3, count(out, "/QuadPoints"));
        PdfLite back = new PdfLite(latin1(out));
        assertEquals(3, back.pages.size());
        for (int p = 0; p < 3; p++) assertNotNull(back.list(back.dict(new PdfLite.Ref(back.pages.get(p), 0)).get("/Annots")));
        PdfLite F = new PdfLite(classic(fixture())); F.flat = true;  // part of the page: no annotations, page content instead
        F.markup(0, 1, 0xFF0000FF, r, "x"); F.image(0, 5, 5, 40, 30, new byte[]{9}, true, 1, 1, null);
        String flat = text(run(F));
        assertFalse(flat.contains("/Subtype /Underline")); assertTrue(flat.contains("/DCTDecode")); assertTrue(flat.contains("/LR"));
    }
    static int count(String s, String k) { int n = 0; for (int i = s.indexOf(k); i >= 0; i = s.indexOf(k, i + 1)) n++; return n; }

    @Test public void assembledPagesKeepGeometryOutlineAndDropLeftOutPages() throws Exception {
        PdfLite L = new PdfLite(classic(fixture()));
        List<Object[]> spec = new ArrayList<>();
        spec.add(new Object[]{L, 2, 90}); spec.add(new Object[]{null, 100f, 200f}); spec.add(new Object[]{L, 0, 0});
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        assertEquals(3, PdfLite.assemble(spec, o));
        byte[] b = o.toByteArray(); String s = text(b);
        PdfLite N = new PdfLite(b);
        assertEquals(3, N.pages.size());
        assertArrayEquals(new float[]{0, 0, 300, 400, 270}, N.geom(0), 0);   // own 180 + 90
        assertArrayEquals(new float[]{0, 0, 100, 200, 0}, N.geom(1), 0);     // blank page
        assertArrayEquals(new float[]{10, 20, 510, 720, 90}, N.geom(2), 0);  // inherited box and rotation now on the page
        ArrayList<Object[]> ol = N.outline();
        assertEquals(3, ol.size());
        assertEquals(-1, ol.get(0)[1]);                                       // pointed at the page that was left out
        assertEquals(0, ol.get(1)[1]);                                        // named destination follows its page
        assertEquals(-1, ol.get(2)[1]);
        int sx = Integer.parseInt(s.substring(s.lastIndexOf("startxref") + 10).trim().split("\\s")[0]);
        assertEquals("xref", s.substring(sx, sx + 4));                       // valid xref offset
        assertEquals(N.next - 1, count(s, " 0 obj\n"));                       // every object written once
        Matcher m = Pattern.compile("(\\d{10}) 00000 n").matcher(s.substring(sx));
        while (m.find()) { int at = Integer.parseInt(m.group(1)); assertTrue(s.startsWith(" 0 obj", s.indexOf(' ', at))); }
        assertFalse(s.contains("/Type /Pages /Kids [3 0 R 6 0 R"));         // the old page tree is gone
        assertEquals(3, count(s, "/Type /Page "));                          // pages left out are not in the file at all, not even linked to
    }

    /** Fields of pages left out go with their values; a field on a kept and a dropped page keeps its place on the kept one; an XFA form goes. */
    @Test public void formFieldsOfPagesLeftOutLeaveTheFile() throws Exception {
        PdfLite L = new PdfLite(classic("<< /Type /Catalog /Pages 2 0 R /AcroForm << /Fields [5 0 R 6 0 R 7 0 R 10 0 R] /CO [7 0 R 5 0 R] /XFA (XFADATA) /DA (keepda) >> >>",
                "<< /Type /Pages /Kids [3 0 R 4 0 R] /Count 2 /MediaBox [0 0 200 300] >>",
                "<< /Type /Page /Parent 2 0 R /Annots [5 0 R 8 0 R] >>", "<< /Type /Page /Parent 2 0 R /Annots [7 0 R 9 0 R 11 0 R] >>",
                "<< /Subtype /Widget /FT /Tx /T (alpha) /V (one) /P 3 0 R >>",
                "<< /FT /Tx /T (both) /V (two) /Kids [8 0 R 9 0 R] >>",
                "<< /Subtype /Widget /FT /Tx /T (secret) /V (SECRETVALUE) /P 4 0 R >>",
                "<< /Subtype /Widget /Parent 6 0 R /P 3 0 R >>", "<< /Subtype /Widget /Parent 6 0 R /P 4 0 R /MK << /CA (ninth) >> >>",
                "<< /T (group) /V (GROUPVALUE) /Kids [11 0 R] >>", "<< /Subtype /Widget /Parent 10 0 R >>"));
        for (int keep = 0; keep < 3; keep++) { // the first page, the second, both
            List<Object[]> spec = new ArrayList<>(); if (keep != 1) spec.add(new Object[]{L, 0, 0}); if (keep != 0) spec.add(new Object[]{L, 1, 0});
            ByteArrayOutputStream o = new ByteArrayOutputStream(); PdfLite.assemble(spec, o); String t = text(o.toByteArray());
            PdfLite N = new PdfLite(o.toByteArray());
            assertEquals(keep != 0, t.contains(PdfLite.hex(latin1("SECRETVALUE"))) || t.contains("SECRETVALUE"));
            assertEquals(keep != 0, t.contains(PdfLite.hex(latin1("GROUPVALUE"))) || t.contains("GROUPVALUE"));
            assertEquals(keep != 0, t.contains(PdfLite.hex(latin1("ninth"))) || t.contains("ninth"));
            assertFalse(t.contains("/XFA")); assertTrue(t.contains("/DA"));
            java.util.Map<String, Object> f = N.dict(N.dict(N.trailer.get("/Root")).get("/AcroForm"));
            assertEquals(new int[]{2, 3, 4}[keep], N.list(f.get("/Fields")).size());
            assertEquals(keep == 2 ? 2 : 1, N.list(f.get("/CO")).size());
            for (Object x : N.list(f.get("/Fields"))) { assertTrue(N.dict(x) != null); List<?> k = N.list(N.dict(x).get("/Kids")); if (k != null) for (Object y : k) assertTrue(N.dict(y) != null); }
        }
    }
    @Test public void emptyBoxesAndPredictedStreams() {
        PdfLite L = new PdfLite(classic("<< /Type /Catalog /Pages 2 0 R >>", "<< /Type /Pages /Kids [3 0 R 4 0 R] /Count 2 >>",
                "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 0 0] >>", "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 300 400] /CropBox [10 10 10 90] >>"));
        assertArrayEquals(new float[]{0, 0, 612, 792, 0}, L.geom(0), 0); assertArrayEquals(new float[]{0, 0, 300, 400, 0}, L.geom(1), 0);
        // every PNG filter, two bytes a pixel: rows filtered as an encoder does, then read back
        byte[] raw = new byte[6 * 10]; new java.util.Random(5).nextBytes(raw); byte[] enc = new byte[6 * 11];
        for (int r = 0; r < 6; r++) {
            int t = r % 5; enc[r * 11] = (byte) t;
            for (int i = 0; i < 10; i++) {
                int l = i >= 2 ? raw[r * 10 + i - 2] & 255 : 0, u = r > 0 ? raw[r * 10 + i - 10] & 255 : 0, c = i >= 2 && r > 0 ? raw[r * 10 + i - 12] & 255 : 0, p = l + u - c;
                int pa = Math.abs(p - l), pb = Math.abs(p - u), pc = Math.abs(p - c), paeth = pa <= pb && pa <= pc ? l : pb <= pc ? u : c;
                enc[r * 11 + 1 + i] = (byte) (raw[r * 10 + i] - (t == 1 ? l : t == 2 ? u : t == 3 ? (l + u) / 2 : t == 4 ? paeth : 0));
            }
        }
        for (String parms : new String[]{"<< /Predictor 15 /Columns 10 /Colors 1 >>", "[<< /Predictor 12 /Columns 5 /Colors 2 >>]", null, "null", "[null]", "<< /Predictor 1 /Columns 9 >>"}) {
            boolean p = parms != null && parms.contains("/Predictor 1") && !parms.contains("/Predictor 1 "); int px = parms != null && parms.contains("/Colors 2") ? 2 : 1;
            byte[] src = p && px == 2 ? enc : raw;
            if (p && px == 1) { src = new byte[66]; for (int r = 0; r < 6; r++) { src[r * 11] = 2; for (int i = 0; i < 10; i++) src[r * 11 + 1 + i] = (byte) (raw[r * 10 + i] - (r > 0 ? raw[r * 10 + i - 10] : 0)); } }
            byte[] z = new byte[400]; Deflater d = new Deflater(); d.setInput(src); d.finish(); int n = d.deflate(z); d.end();
            byte[] head = latin1("<< /Filter /FlateDecode " + (parms == null ? "" : "/DecodeParms " + parms) + " /Length " + n + " >>\nstream\n"), all = Arrays.copyOf(head, head.length + n + 20);
            System.arraycopy(z, 0, all, head.length, n); System.arraycopy(latin1("\nendstream"), 0, all, head.length + n, 10);
            assertArrayEquals(String.valueOf(parms), raw, PdfLite.decode((PdfLite.Stream) new PdfLite.P(all, 0).obj()));
        }
    }

    @Test public void mergedDocumentsAndEncryptedRefusal() throws Exception {
        PdfLite A = new PdfLite(classic(fixture())), B = new PdfLite(objectStream());
        List<Object[]> spec = new ArrayList<>();
        for (int i = 0; i < 3; i++) spec.add(new Object[]{A, i, 0});
        for (int i = 0; i < 3; i++) spec.add(new Object[]{B, i, 0});
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        assertEquals(6, PdfLite.assemble(spec, o));
        PdfLite N = new PdfLite(o.toByteArray());
        assertEquals(6, N.pages.size());
        for (int i = 0; i < 3; i++) assertArrayEquals(N.geom(i), N.geom(i + 3), 0);
        String[] enc = fixture(); enc[0] = CATALOG;
        byte[] e = text(classic(enc)).replace("/ID [<0a0b> <0a0b>]", "/ID [<0a0b> <0a0b>] /Encrypt 2 0 R").getBytes(StandardCharsets.ISO_8859_1);
        List<Object[]> one = new ArrayList<>(); one.add(new Object[]{new PdfLite(e), 0, 0});
        try { PdfLite.assemble(one, new ByteArrayOutputStream()); throw new AssertionError("encrypted input must be refused"); } catch (java.io.IOException ok) { }
    }

    @Test public void picturesBecomePagesOfTheirShape() throws Exception {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        int n = PdfLite.imagesPdf(3, i -> i == 1 ? null : new Object[]{new byte[]{(byte) 0xFF, (byte) 0xD8, 1}, i == 0 ? 400 : 300, i == 0 ? 300 : 600}, o);
        assertEquals(2, n);                                                   // the unreadable one is skipped
        PdfLite N = new PdfLite(o.toByteArray());
        assertEquals(2, N.pages.size());
        assertArrayEquals(new float[]{0, 0, 842, 631.5f, 0}, N.geom(0), .01f);
        assertArrayEquals(new float[]{0, 0, 421, 842, 0}, N.geom(1), .01f);
        assertTrue(text(o.toByteArray()).contains("/Filter /DCTDecode"));
    }
}
