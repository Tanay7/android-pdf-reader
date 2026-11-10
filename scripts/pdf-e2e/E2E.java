package io.github.tanay7.reader;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Arrays;
/** Test harness for scripts/pdf-e2e/check.py: parse a PDF with PdfLite, add one of each annotation per page, write. */
public class E2E {
    public static void main(String[] a) throws Exception {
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
}
