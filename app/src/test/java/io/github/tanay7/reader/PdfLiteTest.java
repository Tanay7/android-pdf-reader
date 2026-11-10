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
        assertEquals("q", new String(q.a, q.off, q.len, StandardCharsets.ISO_8859_1).trim());
        String o = new String(ops.a, ops.off, ops.len, StandardCharsets.ISO_8859_1);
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
}
