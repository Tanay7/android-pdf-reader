package io.github.tanay7.reader;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Canvas;
import android.graphics.ImageDecoder;
import android.graphics.drawable.AnimatedImageDrawable;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.text.format.Formatter;
import android.view.GestureDetector;
import android.view.KeyEvent;
import android.view.Menu;
import android.view.MenuItem;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.widget.FrameLayout;
import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Locale;
import java.util.function.IntConsumer;

/**
 * Picture viewer: whatever Android's own decoder reads (JPEG, PNG, GIF and WebP including animation, BMP, HEIF/HEIC,
 * AVIF, ICO, camera RAW...). Pinch or double-tap to zoom, swipe to the next picture of the folder, quarter turns, Save as,
 * Save as PDF. Comic books (.cbz) open as books: their pictures in order, read straight from the ZIP.
 */
public class ImageActivity extends Activity {
    static final int RQ_SAVE = 1, RQ_PDF = 2, PREV = 1, NEXT = 2, TURN = 3, INFO = 4, SAVEAS = 5, PDF = 6, SHARE = 7, EDIT = 8, STUDIO = 9, GALLERY = 10;
    final ArrayList<Uri> list = new ArrayList<>();
    volatile int at; int w0, h0; volatile Uri uri; String name = ""; Pic pv; boolean focus;
    java.util.zip.ZipFile comic; final ArrayList<String> pages = new ArrayList<>(); File comicCopy; // a comic book and its pages
    final android.os.ParcelFileDescriptor[] comicFd = {null}; // a comic book read in place

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Intent in = getIntent();
        Uri u = in.getData();
        if (u == null && Intent.ACTION_SEND.equals(in.getAction())) u = in.getParcelableExtra(Intent.EXTRA_STREAM, Uri.class);
        ArrayList<Uri> l = in.getParcelableArrayListExtra("pics", Uri.class); // the folder's pictures, from the built-in browser
        if (l != null && !l.isEmpty()) { list.addAll(l); at = Math.max(0, Math.min(l.size() - 1, in.getIntExtra("at", 0))); }
        else if (u != null) list.add(u);
        if (list.isEmpty()) { finish(); return; }
        if (b != null) at = Math.max(0, b.getInt("at")); // the screen was started again: the picture (or page) that was shown, which Save as may be waiting for
        boolean book = list.size() == 1 && (Ui.name(this, list.get(0)).toLowerCase(Locale.ROOT).endsWith(".cbz") || String.valueOf(in.getType()).matches("application/(vnd\\.comicbook\\+zip|x-cbz)"));
        if (getActionBar() != null) getActionBar().setDisplayHomeAsUpEnabled(true);
        pv = new Pic(this);
        pv.setBackgroundColor(Ui.colors(this)[0]);
        pv.tap = () -> setFocus(!focus);
        pv.swipe = d -> show(at + d);
        FrameLayout f = new FrameLayout(this); f.addView(pv);
        Ui.content(this, f);
        if (book) openComic(list.get(0)); else { at = Math.min(at, list.size() - 1); show(at); }
    }
    @Override protected void onSaveInstanceState(Bundle o) { super.onSaveInstanceState(o); o.putInt("at", at); }
    int count() { return comic != null ? pages.size() : list.size(); }
    /** A comic book: a local copy for random access (unless it is a local file), then its pictures in natural order. */
    void openComic(Uri u) {
        uri = u; name = Ui.name(this, u); setTitle(name); Ui.apply(this);
        new Thread(() -> {
            String err = null; java.util.zip.ZipFile z = null; ArrayList<String> ps = new ArrayList<>();
            try {
                File f;
                if ("file".equals(u.getScheme())) f = new File(u.getPath());
                else if ((f = Ui.inPlace(this, u, comicFd)) == null) {
                    f = comicCopy = new File(getCacheDir(), "comic-" + Integer.toHexString(u.toString().hashCode()) + ".cbz");
                    try (InputStream in = getContentResolver().openInputStream(u); OutputStream os = new java.io.FileOutputStream(f)) { in.transferTo(os); }
                }
                for (java.nio.charset.Charset cs : new java.nio.charset.Charset[]{java.nio.charset.StandardCharsets.UTF_8, java.nio.charset.Charset.forName("IBM437")}) // names in UTF-8, or an older code page
                    try {
                        z = new java.util.zip.ZipFile(f, cs);
                        for (java.util.Enumeration<? extends java.util.zip.ZipEntry> en = z.entries(); en.hasMoreElements(); ) {
                            java.util.zip.ZipEntry e = en.nextElement();
                            if (!e.isDirectory() && Archives.picture(e.getName()) && !Archives.clutter(e.getName())) ps.add(e.getName());
                        }
                        break;
                    } catch (IllegalArgumentException | java.util.zip.ZipException e) { if (z != null) z.close(); z = null; ps.clear(); if (cs != java.nio.charset.StandardCharsets.UTF_8) throw e; }
                ps.sort(Archives::natural);
                if (ps.isEmpty()) err = "there are no pictures in it";
            } catch (Exception | OutOfMemoryError e) { err = Ui.why(e); }
            String fe = err; java.util.zip.ZipFile fz = z;
            runOnUiThread(() -> {
                if (isDestroyed()) { try { if (fz != null) fz.close(); if (comicFd[0] != null) comicFd[0].close(); } catch (Exception ignored) { } return; }
                if (fe != null) { if (fz != null) try { fz.close(); } catch (java.io.IOException ignored) { } Ui.toast(this, "Can't open this comic book: " + fe); finish(); return; }
                comic = fz; pages.addAll(ps);
                show(Math.min(at, ps.size() - 1));
            });
        }, "comic").start();
    }
    /**
     * Decodes picture i off the main thread, one at a time (a picture passed by quickly isn't decoded at all); very
     * large photos are read at a reduced size (see decode).
     */
    void show(int i) {
        if (i < 0 || i >= count()) return;
        at = i;
        if (comic == null) { uri = list.get(i); name = Ui.name(this, uri); }
        setTitle(count() > 1 ? name + "  ·  " + (i + 1) + "/" + count() : name); Ui.apply(this);
        invalidateOptionsMenu();
        Uri u = uri; java.util.zip.ZipFile z = comic; String page = z != null ? pages.get(i) : null;
        new Thread(() -> {
            Drawable d = null; String err = null; int[] wh = {0, 0};
            synchronized (list) {
                if (isDestroyed() || u != uri || at != i) return; // another picture was asked for meanwhile
                try {
                    ImageDecoder.Source s;
                    if (z == null) s = ImageDecoder.createSource(getContentResolver(), u);
                    else try (InputStream in = z.getInputStream(z.getEntry(page))) { s = ImageDecoder.createSource(java.nio.ByteBuffer.wrap(in.readAllBytes())); } // a page of the comic book
                    d = decode(s, wh, 24_000_000L);
                    if (d instanceof BitmapDrawable && ((BitmapDrawable) d).getBitmap().getByteCount() > 100 << 20) d = decode(s, wh, 12_000_000L); // 16 bits a colour: twice the memory, more than Android draws
                } catch (Exception | OutOfMemoryError e) { err = Ui.why(e); }
            }
            Drawable fd = d; String fe = err;
            runOnUiThread(() -> {
                if (isDestroyed() || u != uri || at != i) return;
                w0 = wh[0]; h0 = wh[1];
                pv.set(fd);
                if (fd == null) Ui.toast(this, "Can't show this picture: " + fe);
            });
        }, "picture").start();
    }
    /** A picture in at most max pixels (halved in size until it fits); wh gets its full size. */
    static Drawable decode(ImageDecoder.Source s, int[] wh, long max) throws java.io.IOException {
        return ImageDecoder.decodeDrawable(s, (dec, info, src) -> {
            wh[0] = info.getSize().getWidth(); wh[1] = info.getSize().getHeight();
            int ss = 1; while ((long) wh[0] * wh[1] / ((long) ss * ss) > max) ss *= 2;
            dec.setTargetSampleSize(ss);
            dec.setOnPartialImageListener(e -> true); // a damaged file shows what could be read
        });
    }
    void setFocus(boolean on) {
        focus = on;
        WindowInsetsController c = getWindow().getInsetsController();
        if (getActionBar() != null) { if (on) getActionBar().hide(); else getActionBar().show(); }
        if (c != null) { if (on) { c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE); c.hide(WindowInsets.Type.systemBars()); } else c.show(WindowInsets.Type.systemBars()); }
    }
    String type() { String t = getContentResolver().getType(uri); return t != null ? t : ViewerActivity.mime(name); }

    @Override public boolean onCreateOptionsMenu(Menu m) {
        String unit = comic != null ? "page" : "picture";
        if (count() > 1) { ViewerActivity.bar(m, PREV, "Previous " + unit, "‹"); ViewerActivity.bar(m, NEXT, "Next " + unit, "›"); }
        ViewerActivity.bar(m, TURN, "Rotate ↻", "↻");
        if (comic == null && uri != null) { ViewerActivity.bar(m, EDIT, "Edit (Photo Studio)", "✎"); ViewerActivity.item(m, STUDIO, "Open in Photo Studio (details, wallpaper…)", false); }
        ViewerActivity.item(m, GALLERY, "Photo gallery", false);
        ViewerActivity.item(m, INFO, comic != null ? "Comic book info" : "Picture info", false); ViewerActivity.item(m, SAVEAS, "Save as…", false);
        if (comic == null) ViewerActivity.item(m, PDF, "Save as PDF…", false);
        if (uri != null && "content".equals(uri.getScheme())) ViewerActivity.item(m, SHARE, "Share…", false); // a file:// address can't be handed to other apps
        return true;
    }
    @Override public boolean onOptionsItemSelected(MenuItem it) {
        int id = it.getItemId();
        if (id == android.R.id.home) finish();
        else if (id == PREV) show(at - 1);
        else if (id == NEXT) show(at + 1);
        else if (id == TURN) pv.turn();
        else if (id == INFO) info();
        else if (id == SAVEAS) create(RQ_SAVE, type(), name);
        else if (id == PDF) create(RQ_PDF, "application/pdf", name.replaceAll("\\.[A-Za-z0-9]{1,5}$", "") + ".pdf");
        else if (id == EDIT || id == STUDIO || id == GALLERY) studio(id);
        else if (id == SHARE) startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType(type()).putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Share picture"));
        else return super.onOptionsItemSelected(it);
        return true;
    }
    /**
     * Photo Studio, in this app: the editor (crop, filters, adjust, curves, retouch, text, layers... saved as a copy unless
     * Replace original is chosen) or its viewer for this picture, or its gallery of the phone's photos.
     */
    void studio(int id) {
        Intent i = new Intent(id == EDIT ? Intent.ACTION_EDIT : id == STUDIO ? Intent.ACTION_VIEW : Intent.ACTION_MAIN).setClassName(this, "io.github.tanay7.photostudio.MainActivity");
        if (id != GALLERY) i.setDataAndType(uri, type()).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            try { startActivity(new Intent(i).addFlags(id == GALLERY ? 0 : Intent.FLAG_GRANT_WRITE_URI_PERMISSION)); }
            catch (SecurityException e) { startActivity(i); } // (a picture this app may read but not replace)
        } catch (Exception e) { Ui.toast(this, "Photo Studio could not open: " + Ui.why(e)); }
    }
    void create(int rq, String type, String title) {
        startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(type).putExtra(Intent.EXTRA_TITLE, title), rq);
    }
    void info() {
        long size = -1; String where = null;
        if ("file".equals(uri.getScheme())) { File f = new File(uri.getPath()); size = f.length(); where = f.getParent(); }
        else try (Cursor c = getContentResolver().query(uri, new String[]{OpenableColumns.SIZE}, null, null, null)) { if (c != null && c.moveToFirst() && !c.isNull(0)) size = c.getLong(0); } catch (Exception ignored) { }
        StringBuilder s = new StringBuilder(name).append("\n\n").append(type());
        if (comic != null) s.append("\n").append(pages.size()).append(" pages; this one is ").append(pages.get(at));
        if (w0 > 0) s.append("\n").append(w0).append(" × ").append(h0).append(" pixels (").append(String.format(Locale.ROOT, "%.1f", w0 * (double) h0 / 1e6)).append(" MP)");
        if (size >= 0) s.append("\n").append(Formatter.formatShortFileSize(this, size));
        if (where != null) s.append("\n").append(where);
        new AlertDialog.Builder(this).setTitle(comic != null ? "Comic book info" : "Picture info").setMessage(s).setPositiveButton(android.R.string.ok, null).show();
    }
    @Override protected void onActivityResult(int rq, int rs, Intent d) {
        if (rs != RESULT_OK || d == null || d.getData() == null) return;
        Uri out = d.getData(), src = uri;
        Ui.toast(this, "Saving…");
        new Thread(() -> {
            String err = null;
            if (Ui.sameFile(this, src, null, out)) { runOnUiThread(() -> Ui.toast(this, "That is the file that is open here: save under another name")); return; } // (read while it is written)
            try (Ui.Out os = Ui.saveAs(getContentResolver(), out)) {
                if (rq == RQ_SAVE) try (InputStream in = getContentResolver().openInputStream(src)) { in.transferTo(os); } // byte-for-byte copy
                else if (PdfLite.imagesPdf(1, i -> MainActivity.jpeg(this, src), os) == 0) err = "the picture could not be read";
                if (err == null) os.done();
            } catch (Exception | OutOfMemoryError e) { err = Ui.why(e); }
            if (err != null) Ui.dropEmpty(getContentResolver(), out); // no empty file left behind (one that was there before, and was not written to, stays)
            String m = err == null ? "Saved" : "Save failed: " + err;
            runOnUiThread(() -> Ui.toast(this, m));
        }).start();
    }
    @Override public boolean onKeyDown(int k, KeyEvent e) {
        if (k == KeyEvent.KEYCODE_DPAD_RIGHT || k == KeyEvent.KEYCODE_PAGE_DOWN || k == KeyEvent.KEYCODE_SPACE) { show(at + 1); return true; }
        if (k == KeyEvent.KEYCODE_DPAD_LEFT || k == KeyEvent.KEYCODE_PAGE_UP) { show(at - 1); return true; }
        if (e.isCtrlPressed() && k == KeyEvent.KEYCODE_S) { create(RQ_SAVE, type(), name); return true; }
        return super.onKeyDown(k, e);
    }
    @Override protected void onDestroy() {
        super.onDestroy();
        if (pv != null) pv.set(null);
        try { if (comic != null) comic.close(); if (comicFd[0] != null) comicFd[0].close(); } catch (Exception ignored) { }
        if (comicCopy != null && isFinishing()) comicCopy.delete();
    }

    /** The picture, fitted to the view: pinch or double-tap to zoom (up to 12x), drag to pan; at normal size a sideways swipe moves on. */
    static final class Pic extends View {
        Drawable d; float zoom = 1, tx, ty; int rot; Runnable tap; IntConsumer swipe;
        final ScaleGestureDetector sd; final GestureDetector gd;
        Pic(Context c) {
            super(c);
            sd = new ScaleGestureDetector(c, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                @Override public boolean onScale(ScaleGestureDetector g) { zoomBy(g.getScaleFactor(), g.getFocusX(), g.getFocusY()); return true; }
            });
            gd = new GestureDetector(c, new GestureDetector.SimpleOnGestureListener() {
                @Override public boolean onDown(MotionEvent e) { return true; }
                @Override public boolean onScroll(MotionEvent a, MotionEvent e, float dx, float dy) { if (zoom > 1.01f) { tx -= dx; ty -= dy; clamp(); invalidate(); } return true; }
                @Override public boolean onFling(MotionEvent a, MotionEvent e, float vx, float vy) {
                    if (zoom <= 1.01f && swipe != null && Math.abs(vx) > 2 * Math.abs(vy) && Math.abs(vx) > 600) swipe.accept(vx < 0 ? 1 : -1);
                    return true;
                }
                @Override public boolean onDoubleTap(MotionEvent e) { zoomBy(zoom > 1.01f ? 1 / zoom : 2.5f, e.getX(), e.getY()); return true; }
                @Override public boolean onSingleTapConfirmed(MotionEvent e) { performClick(); if (tap != null) tap.run(); return true; }
            });
        }
        void set(Drawable n) {
            if (d instanceof AnimatedImageDrawable) ((AnimatedImageDrawable) d).stop();
            if (d != null) d.setCallback(null);
            d = n; zoom = 1; tx = ty = 0; rot = 0;
            if (d != null) { d.setCallback(this); if (d instanceof AnimatedImageDrawable) ((AnimatedImageDrawable) d).start(); } // animated GIF / WebP
            invalidate();
        }
        @Override protected boolean verifyDrawable(Drawable who) { return who == d || super.verifyDrawable(who); }
        void turn() { rot = (rot + 90) % 360; zoom = 1; tx = ty = 0; invalidate(); }
        /** Scale at which the (turned) picture just fits the view. */
        float fit() {
            if (d == null) return 1;
            float w = Math.max(1, d.getIntrinsicWidth()), h = Math.max(1, d.getIntrinsicHeight()); boolean side = rot % 180 != 0;
            return Math.min(getWidth() / (side ? h : w), getHeight() / (side ? w : h));
        }
        /** Zoom by f keeping the picture point under (fx, fy) in place. */
        void zoomBy(float f, float fx, float fy) {
            float z = Math.max(1, Math.min(12, zoom * f)); f = z / zoom; zoom = z;
            float cx = getWidth() / 2f, cy = getHeight() / 2f;
            tx = fx - cx - (fx - cx - tx) * f; ty = fy - cy - (fy - cy - ty) * f;
            clamp(); invalidate();
        }
        /** No panning past the picture's edges; a picture smaller than the view stays centred. */
        void clamp() {
            if (d == null) return;
            float s = fit() * zoom, w = Math.max(1, d.getIntrinsicWidth()) * s, h = Math.max(1, d.getIntrinsicHeight()) * s; boolean side = rot % 180 != 0;
            float mx = Math.max(0, ((side ? h : w) - getWidth()) / 2), my = Math.max(0, ((side ? w : h) - getHeight()) / 2);
            tx = Math.max(-mx, Math.min(mx, tx)); ty = Math.max(-my, Math.min(my, ty));
        }
        @Override protected void onDraw(Canvas c) {
            if (d == null) return;
            int w = Math.max(1, d.getIntrinsicWidth()), h = Math.max(1, d.getIntrinsicHeight()); float s = fit() * zoom;
            c.save(); c.translate(getWidth() / 2f + tx, getHeight() / 2f + ty); c.rotate(rot); c.scale(s, s); c.translate(-w / 2f, -h / 2f);
            d.setBounds(0, 0, w, h); d.setFilterBitmap(true); d.draw(c);
            c.restore();
        }
        @Override protected void onSizeChanged(int w, int h, int ow, int oh) { clamp(); }
        @SuppressLint("ClickableViewAccessibility") // taps reach performClick() through the gesture detector (onSingleTapConfirmed)
        @Override public boolean onTouchEvent(MotionEvent e) { sd.onTouchEvent(e); if (!sd.isInProgress()) gd.onTouchEvent(e); return true; }
        @Override public boolean performClick() { return super.performClick(); }
    }
}
