package io.github.tanay7.reader;

import android.graphics.Bitmap;
import android.graphics.Canvas;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.zip.ZipFile;

/**
 * SLIDES_IN (a .pptx or .ppt; several: separated by ':') drawn slide by slide to SLIDES_OUT/slideN.png (several:
 * SLIDES_OUT/name/slideN.png), 1280 pixels wide. Run with -PslideShots.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 36)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class SlideShots {
    @Test public void draw() throws Exception {
        String in = System.getenv("SLIDES_IN"), out = System.getenv("SLIDES_OUT");
        if (in == null || out == null) return;
        Slides.assets = org.robolectric.RuntimeEnvironment.getApplication().getAssets();
        String[] files = in.split(":");
        for (String f : files) {
            File dir = files.length == 1 ? new File(out) : new File(out, new File(f).getName().replaceAll("\\.[^.]*$", ""));
            dir.mkdirs();
            try { draw(f, dir); } catch (Exception e) { System.out.println(f + ": " + e); }
        }
    }
    static void draw(String in, File out) throws Exception {
        boolean ole = SlidesActivity.ole(new File(in));
        try (ZipFile z = ole ? null : new ZipFile(in); FileInputStream fi = new FileInputStream(in)) {
            Slides s = ole ? Slides.open(Ppt.open(Docs.cfb(PdfLite.Buf.map(fi.getChannel())))) : Slides.open(z);
            float k = 1280 / s.w;
            for (int i = 0; i < s.count(); i++) {
                Bitmap b = Bitmap.createBitmap(1280, Math.round(s.h * k), Bitmap.Config.ARGB_8888);
                Canvas c = new Canvas(b); c.drawColor(0xFFFFFFFF); c.scale(k, k);
                s.draw(i, c);
                try (FileOutputStream o = new FileOutputStream(new File(out, "slide" + (i + 1) + ".png"))) { b.compress(Bitmap.CompressFormat.PNG, 100, o); }
            }
        }
    }
}
