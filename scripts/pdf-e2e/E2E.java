package io.github.tanay7.reader;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Arrays;
/** Test harness for scripts/pdf-e2e/check.py: parse a PDF with PdfLite, add one of each annotation per page, write. */
public class E2E {
    public static void main(String[] a) throws Exception {
        if (a[0].equals("more")) { more(a); return; }
        if (a[0].equals("asm")) { asm(a); return; }
        if (a[0].equals("img")) { // img <out> <jpeg> <width> <height>
            byte[] j = Files.readAllBytes(Paths.get(a[2])); int w = Integer.parseInt(a[3]), h = Integer.parseInt(a[4]);
            try (OutputStream o = new FileOutputStream(a[1])) { System.out.println("pages " + PdfLite.imagesPdf(2, i -> i == 0 ? new Object[]{j, w, h} : null, o)); }
            return;
        }
        PdfLite L = new PdfLite(Files.readAllBytes(Paths.get(a[0])));
        L.flat = a.length > 2 && a[2].equals("flat"); // drawings as page content instead of annotations
        System.out.println("pages " + L.pages.size() + " encrypted " + L.encrypted());
        System.out.println("afm " + Arrays.toString(PdfLite.HELV));
        for (Object[] o : L.outline()) System.out.println("toc|" + o[2] + "|" + o[1] + "|" + o[0]);
        for (int p = 0; p < L.pages.size(); p++) {
            float[] g = L.geom(p); boolean sw = g[4] == 90 || g[4] == 270;
            float W = sw ? g[3] - g[1] : g[2] - g[0], H = sw ? g[2] - g[0] : g[3] - g[1];
            L.ink(p, 0xFFFF0000, false, 6, new float[]{.25f * W, .25f * H, .75f * W, .25f * H}, 4);
            L.highlight(p, 0xFFFFD600, new float[]{.25f * W, .5f * H, .75f * W, .56f * H}, "hl");
            L.freeText(p, .25f * W, .7f * H, 24, 0xFF000000, "XX");
            L.note(p, .9f * W, .9f * H, "note");
        }
        try (OutputStream o = new FileOutputStream(a[1])) { L.write(o); }
    }
    /** more <in> <out> [flat]: underline/strike-out/squiggly, a stamp, a cover box and a 2x2 picture on every page. */
    static void more(String[] a) throws Exception {
        PdfLite L = new PdfLite(Files.readAllBytes(Paths.get(a[1])));
        L.flat = a.length > 3 && a[3].equals("flat");
        byte[] px = {(byte) 255, 0, 0, 0, 0, (byte) 255, 0, (byte) 160, 0, (byte) 255, (byte) 255, 0}; // red blue / green yellow
        for (int p = 0; p < L.pages.size(); p++) {
            float[] g = L.geom(p); boolean sw = g[4] == 90 || g[4] == 270;
            float W = sw ? g[3] - g[1] : g[2] - g[0], H = sw ? g[2] - g[0] : g[3] - g[1];
            L.markup(p, 1 + p % 3, 0xFF1E88E5, new float[]{.25f * W, .8f * H, .75f * W, .86f * H}, "m");
            L.box(p, .05f * W, .9f * H, 14, 0xFFC62828, "PAID", true, 0, null);
            L.box(p, .1f * W, .3f * H, 10, 0xFF000000, "", false, 0xFFFFFFFF, new float[]{.1f * W, .3f * H, .4f * W, .4f * H});
            L.image(p, .6f * W, .1f * H, .2f * W, .1f * H, px, false, 2, 2, new byte[]{(byte) 255, (byte) 255, (byte) 255, (byte) 255});
        }
        try (OutputStream o = new FileOutputStream(a[2])) { L.write(o); }
    }
    /** asm <out> spec...: spec is file:page:rotation or blank:width:height. */
    static void asm(String[] a) throws Exception {
        java.util.HashMap<String, PdfLite> docs = new java.util.HashMap<>(); java.util.ArrayList<Object[]> spec = new java.util.ArrayList<>();
        for (int i = 2; i < a.length; i++) {
            String[] f = a[i].split(":");
            if (f[0].equals("blank")) spec.add(new Object[]{null, Float.parseFloat(f[1]), Float.parseFloat(f[2])});
            else spec.add(new Object[]{docs.computeIfAbsent(f[0], k -> { try { return new PdfLite(Files.readAllBytes(Paths.get(k))); } catch (Exception e) { throw new RuntimeException(e); } }), Integer.parseInt(f[1]), Integer.parseInt(f[2])});
        }
        try (OutputStream o = new FileOutputStream(a[1])) { System.out.println("pages " + PdfLite.assemble(spec, o)); }
    }
}
