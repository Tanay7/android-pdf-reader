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
    static synchronized String run(Context c, Bitmap b) {
        try {
            File dir = new File(c.getFilesDir(), "ocr"), f = new File(dir, "tessdata/eng.traineddata");
            if (!f.exists()) {
                File tmp = new File(f.getPath() + ".tmp");
                f.getParentFile().mkdirs();
                try (InputStream in = c.getAssets().open("tessdata/eng.traineddata"); OutputStream o = new FileOutputStream(tmp)) { in.transferTo(o); }
                if (!tmp.renameTo(f)) return null;
            }
            TessBaseAPI t = new TessBaseAPI();
            if (!t.init(dir.getAbsolutePath(), "eng")) { t.recycle(); return null; }
            t.setImage(b);
            String s = t.getUTF8Text();
            t.recycle();
            return s;
        } catch (Throwable e) { return null; }
    }
}
