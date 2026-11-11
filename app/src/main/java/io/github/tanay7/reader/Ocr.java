package io.github.tanay7.reader;

import android.content.Context;
import android.graphics.Bitmap;
import com.googlecode.tesseract.android.TessBaseAPI;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;

/** Offline OCR: bundled Tesseract engine + English model from assets/tessdata. Never touches the network. */
final class Ocr {
    /** Copies the model out of the APK once; returns the folder Tesseract reads, or null. */
    static synchronized File model(Context c) {
        try {
            File dir = new File(c.getFilesDir(), "ocr"), f = new File(dir, "tessdata/eng.traineddata");
            if (!f.exists()) {
                File tmp = new File(f.getPath() + ".tmp");
                f.getParentFile().mkdirs();
                try (InputStream in = c.getAssets().open("tessdata/eng.traineddata"); OutputStream o = new FileOutputStream(tmp)) { in.transferTo(o); }
                if (!tmp.renameTo(f)) return null;
            }
            return dir;
        } catch (Throwable e) { return null; }
    }
    /** Text in the picture. Thread-safe: each call has its own engine, so pages can be recognized on several cores at once. */
    static String run(Context c, Bitmap b) {
        File dir = model(c);
        if (dir == null) return null;
        TessBaseAPI t = new TessBaseAPI();
        try {
            if (!t.init(dir.getAbsolutePath(), "eng")) return null;
            t.setImage(b);
            return t.getUTF8Text();
        } catch (Throwable e) { return null; }
        finally { t.recycle(); }
    }
}
