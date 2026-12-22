package io.github.tanay7.reader;

import android.app.ActionBar;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.print.PageRange;
import android.print.PrintAttributes;
import android.print.PrintDocumentAdapter;
import android.print.PrintDocumentInfo;
import android.print.PrintManager;
import android.text.InputType;
import android.text.SpannableString;
import android.text.SpannableStringBuilder;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import android.util.Log;
import android.util.LruCache;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.Menu;
import android.view.MenuItem;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.OverScroller;
import android.widget.ScrollView;
import android.widget.TextView;
import android.window.OnBackInvokedDispatcher;

import androidx.core.content.FileProvider;

import org.json.JSONObject;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.IntConsumer;
import java.util.function.Predicate;
import java.util.zip.ZipFile;

/**
 * Presentations as an office suite shows them: the slides one under another in their own colours, drawn as they come
 * into view (sharper again when zoomed in); a slide show (Play) with the slides' transitions; all slides as a grid;
 * speaker notes; the slides' titles; find in slides and notes; go to a slide; save as PDF, print, share, view as text.
 * The slides are drawn by Slides, on one thread of their own (Worker): what is on screen first.
 */
public class SlidesActivity extends Activity {
    /** The file types this screen shows (ViewerActivity sends them here, except with "astext": "View as text"). */
    static final Set<String> TYPES = Slides.TYPES;
    static final int PLAY = 1, PLAYSTART = 2, GRID = 3, NOTES = 4, TITLES = 5, FIND = 6, GOTO = 7, PDF = 8, PRINT = 9, SHARE = 10, TEXT = 11, AWAKE = 12, ABOUT = 13,
            EDIT = 14, SAVE = 15, SAVEAS = 16, RQ_PDF = 1, RQ_SAVEAS = 2, MP = ViewGroup.LayoutParams.MATCH_PARENT, WC = ViewGroup.LayoutParams.WRAP_CONTENT;
    static final String TAG = PdfView.TAG;

    Uri uri; String name, ext, query; int[] th; File side, copy, file; ZipFile zip;
    final ParcelFileDescriptor[] held = {null}; // the file read in place
    volatile Slides deck; volatile boolean closed; int n; float ar = 9 / 16f; // ar: a slide's height over its width
    String[] titles = {}, notes = {}, texts = {}; boolean[] hidden = {}; int indexed; // what each slide says (read in the background, a slide at a time)
    final ArrayList<Runnable> afterIndex = new ArrayList<>();
    Pages pages; Show show; TextView msg, noteHead, noteText; ScrollView notePane;
    boolean notesOn; int start; long t0;
    boolean editing, dirty, writable, saving, recent; // editing slide text: a tap on a text box opens its text
    // the slides edited and not saved (parts of the file), also kept by the app while it is away (draft); the whole changed file, when saving it over the
    // original failed part-way; the file's size and date as it was read (Ui.stamp); a result that waits until the slides are read; what follows a save
    volatile Map<String, byte[]> unsaved; File rescue; volatile String base = ""; Uri pend, first; int pendRq; Runnable after;
    int reading; // a PDF or a print being made from the slides: not saved meanwhile
    static final Object WRITING = new Object(); // one save at a time, and no reading meanwhile
    final Worker work = new Worker();
    final LruCache<Integer, Bitmap> thumbs = new LruCache<>(16 << 20) { @Override protected int sizeOf(Integer k, Bitmap b) { return b.getAllocationByteCount(); } };

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        t0 = SystemClock.uptimeMillis();
        Intent in = getIntent();
        uri = in.getData();
        if (uri == null && Intent.ACTION_SEND.equals(in.getAction())) uri = in.getParcelableExtra(Intent.EXTRA_STREAM, Uri.class);
        first = uri;
        if (b != null) {
            Uri u = b.getParcelable("doc", Uri.class); if (u != null) uri = u; // saved under another name since
            String r = b.getString("rescue"); if (r != null && new File(r).isFile()) { rescue = new File(r); Ui.keep(rescue); dirty = true; }
        }
        if (uri == null) { finish(); return; }
        name = Ui.name(this, uri); ext = ViewerActivity.ext(this, uri, name);
        setTitle(name);
        if (getActionBar() != null) getActionBar().setDisplayHomeAsUpEnabled(true);
        getOnBackInvokedDispatcher().registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::back);
        th = Ui.colors(this);
        Slides.assets = getApplicationContext().getAssets(); // the fonts slides are drawn with
        int may = Ui.access(this, in, uri); recent = (may & Ui.LASTING) != 0; writable = (may & Ui.WRITE) != 0 && rescue == null;
        if (recent) Ui.addRecent(this, uri, name, MainActivity.kind(name), null);
        if (Ui.prefs(this).getBoolean("awake", true)) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        side = new File(getFilesDir(), Integer.toHexString((uri + "#slides").hashCode()) + ".json"); // the slide shown last; notes shown or not
        JSONObject o = read(side);
        start = o.optInt("slide", 0); notesOn = o.optBoolean("notes", false);

        LinearLayout root = new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL);
        FrameLayout box = new FrameLayout(this);
        pages = new Pages(); box.addView(pages, new FrameLayout.LayoutParams(MP, MP));
        msg = new TextView(this); msg.setGravity(Gravity.CENTER); msg.setTextColor(th[2]); msg.setTextSize(17); msg.setText("Opening…");
        box.addView(msg, new FrameLayout.LayoutParams(MP, MP));
        root.addView(box, new LinearLayout.LayoutParams(MP, 0, 1));
        LinearLayout nb = new LinearLayout(this); nb.setOrientation(LinearLayout.VERTICAL);
        int p = Ui.dp(this, 14);
        nb.setPadding(p, p / 2, p, p);
        noteHead = new TextView(this); noteHead.setTextColor(th[3]); noteHead.setTextSize(13); noteHead.setTypeface(Typeface.DEFAULT_BOLD);
        noteText = new TextView(this); noteText.setTextColor(th[2]); noteText.setTextSize(16); noteText.setTextIsSelectable(true); noteText.setLineSpacing(0, 1.15f);
        nb.addView(noteHead); nb.addView(noteText);
        notePane = new ScrollView(this); notePane.setBackgroundColor(th[1]); notePane.addView(nb);
        notePane.setVisibility(View.GONE);
        root.addView(notePane, new LinearLayout.LayoutParams(MP, 0, .45f));
        Ui.content(this, root);
        work.start();
        work.add(0, "open", this::open);
    }

    static JSONObject read(File f) {
        try { return new JSONObject(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8)); } catch (Exception e) { return new JSONObject(); }
    }
    @Override protected void onPause() {
        super.onPause();
        if (n == 0) return;
        JSONObject o = Ui.jo("slide", pages.cur, "notes", notesOn);
        if (keepDraft()) try { o.put("draft", base); } catch (Exception ignored) { }
        Ui.write(side, o.toString().getBytes(StandardCharsets.UTF_8));
    }
    @Override protected void onSaveInstanceState(Bundle o) {
        super.onSaveInstanceState(o);
        if (uri != null && !uri.equals(first)) o.putParcelable("doc", uri);
        if (rescue != null) o.putString("rescue", rescue.getPath());
    }
    File draft() { return new File(getFilesDir(), side.getName().replace(".json", ".draft")); }
    /** The slides edited and not saved, kept while the app is away, as Android may stop it: they are back when the file is opened again, if it is as it was. */
    boolean keepDraft() {
        Map<String, byte[]> u = unsaved; File f = draft();
        if (!dirty || u == null || u.isEmpty()) { f.delete(); return false; }
        java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
        try (java.util.zip.ZipOutputStream z = new java.util.zip.ZipOutputStream(o)) {
            for (Map.Entry<String, byte[]> e : u.entrySet()) { z.putNextEntry(new java.util.zip.ZipEntry(e.getKey())); z.write(e.getValue()); z.closeEntry(); }
        } catch (IOException e) { return false; }
        return Ui.write(f, o.toByteArray());
    }
    /** The slides kept by keepDraft, by part; null if there are none. */
    Map<String, byte[]> kept() {
        try (java.util.zip.ZipInputStream z = new java.util.zip.ZipInputStream(new java.io.FileInputStream(draft()))) {
            Map<String, byte[]> m = new java.util.LinkedHashMap<>();
            for (java.util.zip.ZipEntry e; (e = z.getNextEntry()) != null; ) m.put(e.getName(), z.readAllBytes());
            return m.isEmpty() ? null : m;
        } catch (IOException e) { return null; }
    }
    @Override protected void onDestroy() {
        super.onDestroy();
        closed = true;
        work.quit(() -> { // after the slide being drawn
            Slides s = deck; if (s != null) s.release();
            try { if (zip != null) zip.close(); } catch (IOException ignored) { }
            try { if (held[0] != null) held[0].close(); } catch (IOException ignored) { }
            if (copy != null) copy.delete();
            if (rescue != null && isFinishing()) rescue.delete();
        });
        if (pend != null && isFinishing()) { Uri to = pend; android.content.ContentResolver r = getContentResolver(); new Thread(() -> Ui.dropEmpty(r, to)).start(); } // the slides could not be read: nothing to save there
    }
    @Override public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level >= TRIM_MEMORY_BACKGROUND && pages != null) { pages.cache.trimToSize(pages.cache.maxSize() / 3); thumbs.evictAll(); }
    }

    // ---------- editing text ----------
    /** Whether this presentation's text can be edited here: a .pptx kind of file (a zip), or an old .ppt read by Ppt. */
    boolean canEdit() { return deck != null && (zip != null || deck.src() instanceof Ppt); }
    boolean oldPpt() { return zip == null && deck != null && deck.src() instanceof Ppt; }
    /** A tap at x, y while editing: the topmost text box or table cell there, its text in a dialog to change. */
    void tapped(float x, float y) {
        Slides s = deck; if (s == null || n == 0 || saving) return;
        int i = pages.at(y); float left = pages.ox() + pages.m * pages.zoom - pages.sx, top = pages.top(i), w = pages.fitW * pages.zoom, h = pages.fitH * pages.zoom;
        if (x < left || x > left + w || y < top || y > top + h) return;
        float px = (x - left) / w * s.w, py = (y - top) / h * s.h;
        work.add(0, "box", () -> {
            org.w3c.dom.Element hit = null;
            List<Object[]> b = s.boxes(i);
            for (int k = b.size() - 1; k >= 0 && hit == null; k--) if (((RectF) b.get(k)[1]).contains(px, py)) hit = (org.w3c.dom.Element) b.get(k)[0];
            String t = null, err = null;
            if (hit != null) try { t = s.text(i, hit); } catch (IOException e) { err = Ui.why(e); }
            org.w3c.dom.Element tx = hit; String text = t, m = err;
            runOnUiThread(() -> {
                if (Ui.gone(this) || deck != s || saving) return;
                if (tx == null || text == null) { Ui.toast(this, m != null ? "Can't edit this text: " + m : "Tap a text box or a table cell"); return; }
                editText(s, i, tx, text, text);
            });
        });
    }
    int edited;
    void editText(Slides s, int i, org.w3c.dom.Element tx, String text, String typed) {
        android.widget.EditText e = new android.widget.EditText(this);
        e.setText(typed); e.setSelection(typed.length()); e.setMinLines(2); e.setMaxLines(12);
        e.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE | android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        int pad = Ui.dp(this, 20); FrameLayout box = new FrameLayout(this); box.setPadding(pad, Ui.dp(this, 8), pad, 0); box.addView(e);
        AlertDialog dlg = new AlertDialog.Builder(this).setTitle("Slide " + (i + 1) + " text").setMessage("Each paragraph is a line (" + Word.BREAK + " is a line break inside one). Its formatting is kept.").setView(box)
                .setPositiveButton(android.R.string.ok, (d, w) -> {
                    String now = e.getText().toString();
                    if (now.equals(text)) return;
                    work.add(0, "edit" + ++edited, () -> { // (each a job of its own: one with the key of a waiting one would be left out)
                        String err = null;
                        try { s.edit(i, tx, now); unsaved = new java.util.LinkedHashMap<>(s.edits); } catch (IOException | RuntimeException | OutOfMemoryError ex) { err = Ui.why(ex); }
                        String m = err, t = m == null ? s.title(i) : null, x = m == null ? s.text(i) : null;
                        runOnUiThread(() -> {
                            if (Ui.gone(this) || deck != s) return;
                            if (m != null) { Ui.toast(this, "Can't change this text: " + m); editText(s, i, tx, text, now); return; } // what was typed stays
                            dirty = true; titles[i] = t; texts[i] = x;
                            pages.cache.remove(i); thumbs.remove(i); pages.detail = null; pages.invalidate();
                            invalidateOptionsMenu();
                        });
                    });
                }).setNegativeButton(android.R.string.cancel, null).show();
        dlg.setCanceledOnTouchOutside(false); // a touch beside it doesn't throw away what was typed
        e.requestFocus();
    }
    /** Changes not saved: save them, drop them, or stay (then nothing happens). then: what follows; null: the slides as the file has them. */
    void askSave(Runnable then) {
        if (saving) { Ui.toast(this, "Saving… a moment"); return; }
        new AlertDialog.Builder(this).setTitle("Save the changes to this presentation?")
                .setPositiveButton(writable ? "Save" : "Save as…", (d, w) -> { if (writable) save(uri, then); else { after = then; act(SAVEAS); } })
                .setNegativeButton("Don't save", (d, w) -> { dirty = false; unsaved = null; draft().delete(); if (rescue != null) { rescue.delete(); rescue = null; } invalidateOptionsMenu(); if (then != null) then.run(); else reopen(); })
                .setNeutralButton(android.R.string.cancel, null).show();
    }
    /**
     * The presentation with its edited slides, to dest: the open file (Save), or one picked in the system's save screen
     * (Save as), which is then the one open. It is made whole in the cache and read back first (Slides.save). If writing
     * over the open file fails part-way, that whole file is kept (rescue), shown, and Save as can put it somewhere.
     */
    void save(Uri dest, Runnable then) {
        Slides s = deck; ZipFile z = zip; File src = file;
        boolean own = dest.equals(uri);
        if (s == null || !canEdit()) return;
        if (saving || reading > 0) { Ui.toast(this, saving ? "Saving… a moment" : "The slides are being printed or saved as PDF: try again in a moment"); if (!own) new Thread(() -> Ui.dropEmpty(getContentResolver(), dest)).start(); return; }
        if (own && !writable) { Ui.toast(this, "This file can't be saved in place: use Save as…"); return; }
        saving = true; Ui.toast(this, "Saving…");
        work.add(0, "write", () -> { // (not a key with s, t or p first: jobs of the show, the grid and the list are dropped by that letter)
            String err = null; boolean harmed = false, closed = false; File tmp = null;
            synchronized (WRITING) { try {
                tmp = Ui.temp(this, ".tmp");
                s.save(z, src, tmp);
                if (own) { closed = true; deck = null; s.release(); if (z != null) z.close(); zip = null; } // nothing reads the file while it is written
                harmed = own && !"file".equals(dest.getScheme()); // written into the file itself: if that fails part-way, it is incomplete
                try (InputStream in = new java.io.FileInputStream(tmp)) { Ui.put(this, in, dest, own); }
                harmed = false;
            } catch (Exception | OutOfMemoryError e) { err = Ui.why(e); if (!own) Ui.dropEmpty(getContentResolver(), dest); } }
            File keep = harmed ? tmp : null; if (tmp != null && keep == null) tmp.delete();
            String m = err; boolean again = closed;
            runOnUiThread(() -> {
                saving = false;
                if (Ui.gone(this)) return;
                if (m != null) {
                    if (own) writable = false; // Save as is offered from now on
                    if (keep != null) { rescue = keep; unsaved = null; dirty = true; }
                    Ui.toast(this, "Save failed: " + m + (keep != null ? ". The file may be incomplete. Your changes are kept here: use Save as…" : own ? ". The file was not changed: use Save as…" : ""));
                    if (again) reopen(); // from the file kept, or from the file with the changes put in again
                    invalidateOptionsMenu(); return;
                }
                Ui.toast(this, "Saved");
                dirty = false; unsaved = null; draft().delete(); if (rescue != null) { rescue.delete(); rescue = null; }
                if (!own) become(dest);
                invalidateOptionsMenu();
                if (then != null) then.run(); else reopen(); // what is in the file now
            });
        });
    }
    /** The presentation was saved under another name: from now on that file is the one open here, as in other editors. */
    void become(Uri out) {
        draft().delete();
        uri = out; name = Ui.name(this, out); ext = ViewerActivity.ext(this, out, name); setTitle(name);
        writable = true; recent = false;
        try { getContentResolver().takePersistableUriPermission(out, Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION); recent = true; } catch (Exception ignored) { }
        if (recent) Ui.addRecent(this, uri, name, MainActivity.kind(name), null);
        side = new File(getFilesDir(), Integer.toHexString((uri + "#slides").hashCode()) + ".json");
        setIntent(new Intent(getIntent()).setAction(Intent.ACTION_VIEW).setData(out).putExtra("temp", false));
    }
    /** The presentation read again from its file (after it was saved), at the same slide. */
    void reopen() {
        start = pages.cur; Slides old = deck; deck = null; n = 0;
        pages.cache.evictAll(); thumbs.evictAll(); pages.detail = null; pages.invalidate();
        work.add(0, "open", () -> {
            if (old != null) old.release();
            try { if (zip != null) zip.close(); } catch (IOException ignored) { }
            try { if (held[0] != null) held[0].close(); } catch (IOException ignored) { }
            zip = null; held[0] = null; if (copy != null) copy.delete(); copy = null;
            open();
        });
    }

    // ---------- reading ----------
    /** On the worker: reads the presentation (in place where it can), then shows it, with the changes not saved. */
    void open() {
        synchronized (WRITING) { try {
            String was = Ui.stamp(this, uri); // before it is read: a file changed meanwhile is told apart later
            File f = rescue != null ? rescue : "file".equals(uri.getScheme()) && uri.getPath() != null ? new File(uri.getPath()) : Ui.inPlace(this, uri, held);
            if (f == null) { // an app that can only stream it: a copy in the cache
                copy = f = Ui.temp(this, "." + ext);
                try (InputStream in = getContentResolver().openInputStream(uri)) {
                    if (in == null) throw new IOException("this file could not be read");
                    Files.copy(in, copy.toPath(), StandardCopyOption.REPLACE_EXISTING);
                }
            }
            Slides s; file = f;
            if (ole(f)) { // an old PowerPoint file (.ppt): its slides made into the parts of a .pptx
                try (java.io.FileInputStream in = new java.io.FileInputStream(f)) { s = Slides.open(Ppt.open(Docs.cfb(PdfLite.Buf.map(in.getChannel())))); }
            } else { zip = new ZipFile(f); s = Slides.open(zip); }
            Map<String, byte[]> u = unsaved; boolean back = false;
            if (u == null && rescue == null && read(side).optString("draft", "-").equals(was)) { u = kept(); back = u != null; }
            if (u != null) { for (Map.Entry<String, byte[]> e : u.entrySet()) if (s.slides.contains(e.getKey())) s.edits.put(e.getKey(), e.getValue()); u = s.edits.isEmpty() ? null : new java.util.LinkedHashMap<>(s.edits); }
            unsaved = u; base = was; boolean told = back && u != null;
            Log.i(TAG, "slides: " + s.count() + " slides opened in " + (SystemClock.uptimeMillis() - t0) + " ms");
            runOnUiThread(() -> { if (told) { dirty = editing = true; Ui.toast(this, "Your changes not saved last time are back"); } opened(s); });
        } catch (Exception | OutOfMemoryError e) {
            String m = Ui.why(e);
            runOnUiThread(() -> failed(m));
        } }
    }
    /** Whether f is an old Office file (a compound file) rather than a zip. */
    static boolean ole(File f) throws IOException {
        byte[] h = new byte[8];
        try (java.io.FileInputStream in = new java.io.FileInputStream(f)) { return in.read(h) == 8 && java.nio.ByteBuffer.wrap(h).order(java.nio.ByteOrder.LITTLE_ENDIAN).getLong() == Docs.OLE; }
    }
    void opened(Slides s) {
        if (Ui.gone(this)) return;
        deck = s; n = s.count(); ar = s.h / s.w;
        titles = new String[n]; notes = new String[n]; texts = new String[n]; hidden = new boolean[n];
        msg.setVisibility(View.GONE);
        pages.ready(Math.max(0, Math.min(n - 1, start)));
        work.add(9, "index", () -> index(0));
        setNotes(notesOn);
        invalidateOptionsMenu();
        Uri to = pend; pend = null; if (to != null) result(pendRq, to);
    }
    void failed(String m) {
        if (Ui.gone(this)) return;
        Ui.toast(this, "Can't show the slides (" + m + "): showing the text");
        asText();
    }
    /** On the worker, a slide at a time (slides to draw come first): titles, notes and text, for the titles list, the notes and find. */
    void index(int i) {
        Slides s = deck;
        if (s == null || closed || i >= n) return;
        String t = s.title(i), no = s.notes(i), x = s.text(i); boolean h = s.hidden(i);
        runOnUiThread(() -> {
            titles[i] = t; notes[i] = no; texts[i] = x; hidden[i] = h; indexed = i + 1;
            if (h) pages.invalidate();
            if (i == pages.cur) showNotes();
            if (indexed == n && !afterIndex.isEmpty()) { ArrayList<Runnable> r = new ArrayList<>(afterIndex); afterIndex.clear(); for (Runnable q : r) q.run(); }
        });
        if (i + 1 < n) work.add(9, "index", () -> index(i + 1));
    }
    /** r once every slide has been read (a find, the titles); the one asked for last. */
    void whenIndexed(Runnable r) {
        if (indexed >= n) { r.run(); return; }
        afterIndex.clear(); afterIndex.add(r);
        Ui.toast(this, "Reading the slides… (" + indexed + " of " + n + ")");
    }
    /** On the worker: slide i drawn w by h pixels (null when there is no memory for it). */
    Bitmap render(int i, int w, int h) {
        Slides s = deck;
        if (s == null || closed || i < 0 || i >= n) return null;
        Bitmap b;
        try { b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); }
        catch (OutOfMemoryError e) { runOnUiThread(() -> { pages.cache.trimToSize(pages.cache.maxSize() / 3); thumbs.evictAll(); }); return null; }
        Canvas c = new Canvas(b);
        c.drawColor(0xFFFFFFFF);
        c.scale(w / s.w, h / s.h);
        long a = SystemClock.uptimeMillis();
        try { s.draw(i, c); } catch (RuntimeException | OutOfMemoryError e) { Log.w(TAG, "slide " + (i + 1) + ": " + e); }
        if (!drawnOne) { drawnOne = true; Log.i(TAG, "slides: slide " + (i + 1) + " drawn in " + (SystemClock.uptimeMillis() - a) + " ms, " + (SystemClock.uptimeMillis() - t0) + " ms after opening"); }
        return b;
    }
    boolean drawnOne;

    // ---------- the worker ----------
    /** A job for the worker: lower kinds first (the show, slides in view, zoomed detail, the grid, slides near, reading); the same kind in turn. */
    static final class Job { int kind; final String key; final Runnable r; long seq; Job(int kind, String key, Runnable r, long seq) { this.kind = kind; this.key = key; this.r = r; this.seq = seq; } }
    /** The one thread that reads the presentation and draws its slides. */
    static final class Worker extends Thread {
        final ArrayList<Job> jobs = new ArrayList<>(); long seq; boolean stop; Runnable last;
        Worker() { super("slides"); }
        /** Adds a job, unless one with this key waits already (that one is then done as soon as this would be). */
        synchronized void add(int kind, String key, Runnable r) {
            if (stop) return;
            for (Job j : jobs) if (j.key.equals(key)) { j.kind = Math.min(j.kind, kind); return; }
            jobs.add(new Job(kind, key, r, ++seq)); notifyAll();
        }
        synchronized void drop(Predicate<Job> p) { jobs.removeIf(p); }
        /** Stops after the job being done; then last. */
        synchronized void quit(Runnable last) { stop = true; jobs.clear(); this.last = last; notifyAll(); }
        @Override public void run() {
            while (true) {
                Job j;
                synchronized (this) {
                    while (jobs.isEmpty() && !stop) try { wait(); } catch (InterruptedException e) { return; }
                    if (stop) break;
                    j = jobs.get(0);
                    for (Job k : jobs) if (k.kind < j.kind || k.kind == j.kind && k.seq < j.seq) j = k;
                    jobs.remove(j);
                }
                try { j.r.run(); } catch (RuntimeException | OutOfMemoryError | StackOverflowError e) { Log.w(TAG, "slides: " + e); }
            }
            Runnable r; synchronized (this) { r = last; }
            if (r != null) r.run();
        }
    }

    // ---------- the slides, one under another ----------
    /** The slides one under another, as large as the screen allows; pinch or double-tap to zoom; a tap hides the bar. */
    final class Pages extends View {
        final RectF dr = new RectF(); // onDraw's slide box, reused (no allocation while drawing)
        final OverScroller fling;
        final GestureDetector gd; final ScaleGestureDetector sg;
        final Paint bmp = new Paint(Paint.FILTER_BITMAP_FLAG), white = new Paint(), edge = new Paint(), veil = new Paint(), pill = new Paint(Paint.ANTI_ALIAS_FLAG), label = new Paint(Paint.ANTI_ALIAS_FLAG);
        final LruCache<Integer, Bitmap> cache;
        final int bg;
        float zoom = 1, sx, sy, fitW, fitH, m, gap; int vw, vh, pw, ph, cur; // pw × ph: the size slides are drawn at, at zoom 1
        boolean flinging, scaling, told; long counter; // the slide number shows until then; told: the slide's number and notes are shown
        Bitmap detail; float dz, dx, dy; volatile int dseq; // the slides in view drawn again at the zoom (dz) and place (dx, dy) they were shown at

        Pages() {
            super(SlidesActivity.this);
            fling = new OverScroller(getContext());
            long mem = Runtime.getRuntime().maxMemory();
            cache = new LruCache<>((int) Math.min(256L << 20, Math.max(24L << 20, mem / 6))) { @Override protected int sizeOf(Integer k, Bitmap b) { return b.getAllocationByteCount(); } };
            boolean dark = Ui.dark(th[0]);
            bg = dark ? th[0] : 0xFF000000 | Math.round((th[0] >> 16 & 255) * .92f) << 16 | Math.round((th[0] >> 8 & 255) * .92f) << 8 | Math.round((th[0] & 255) * .92f);
            white.setColor(0xFFFFFFFF);
            edge.setColor(dark ? 0x30FFFFFF : 0x28000000); edge.setStyle(Paint.Style.STROKE); edge.setStrokeWidth(Math.max(1, Ui.dp(getContext(), .75f)));
            veil.setColor(bg & 0x00FFFFFF | 0xA0000000);
            pill.setColor(0xD0303030);
            label.setColor(0xFFFFFFFF); label.setTextSize(Ui.dp(getContext(), 14)); label.setTextAlign(Paint.Align.CENTER);
            gd = new GestureDetector(getContext(), new GestureDetector.SimpleOnGestureListener() {
                @Override public boolean onDown(MotionEvent e) { fling.forceFinished(true); flinging = false; return true; }
                @Override public boolean onScroll(MotionEvent a, MotionEvent e, float x, float y) { if (!scaling) { sx += x; sy += y; moved(); } return true; }
                @Override public boolean onFling(MotionEvent a, MotionEvent e, float x, float y) {
                    if (scaling) return true;
                    fling.fling(Math.round(sx), Math.round(sy), Math.round(-x), Math.round(-y), 0, Math.round(Math.max(0, docW() - vw)), 0, Math.round(Math.max(0, docH() - vh)));
                    flinging = true; postInvalidateOnAnimation(); return true;
                }
                @Override public boolean onDoubleTap(MotionEvent e) { zoomAt(zoom > 1.2f ? 1 : 2.5f, e.getX(), e.getY()); settle(); return true; }
                @Override public boolean onSingleTapConfirmed(MotionEvent e) {
                    if (editing) { tapped(e.getX(), e.getY()); return true; }
                    ActionBar b = getActionBar(); if (b != null) { if (b.isShowing()) b.hide(); else b.show(); } return true;
                }
            });
            sg = new ScaleGestureDetector(getContext(), new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                @Override public boolean onScaleBegin(ScaleGestureDetector d) { scaling = true; return true; }
                @Override public boolean onScale(ScaleGestureDetector d) { zoomAt(zoom * d.getScaleFactor(), d.getFocusX(), d.getFocusY()); return true; }
            });
            setFocusable(true);
        }
        void ready(int first) { cur = first; fit(); if (fitW > 0) goTo(first); }
        @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
            vw = w; vh = h;
            if (n == 0) return;
            int keep = cur; fit(); goTo(keep); // turned: the slide shown stays
        }
        void fit() {
            if (vw <= 0 || vh <= 0) return;
            m = Ui.dp(getContext(), 10); gap = Ui.dp(getContext(), 10);
            fitW = Math.max(1, Math.min(vw - 2 * m, (vh - 2 * m) / ar)); fitH = fitW * ar;
            pw = Math.max(1, Math.round(Math.min(fitW, 2560))); ph = Math.max(1, Math.round(pw * ar));
            detail = null;
        }
        float docW() { return (fitW + 2 * m) * zoom; }
        float docH() { return (2 * m + n * fitH + Math.max(0, n - 1) * gap) * zoom; }
        float ox() { return Math.max(0, (vw - docW()) / 2); }
        float oy() { return Math.max(0, (vh - docH()) / 2); }
        float top(int i) { return oy() + (m + i * (fitH + gap)) * zoom - sy; }
        int at(float y) { return Math.max(0, Math.min(n - 1, (int) Math.floor(((y + sy - oy()) / zoom - m + gap / 2) / (fitH + gap)))); }
        void clamp() { sx = Math.max(0, Math.min(sx, docW() - vw)); sy = Math.max(0, Math.min(sy, docH() - vh)); }
        /** Slide i at the top (with a margin above it). */
        void goTo(int i) { if (n == 0) return; sy = oy() + i * (fitH + gap) * zoom; fling.forceFinished(true); flinging = false; moved(); settle(); }
        void by(float dy) { sy += dy; moved(); settle(); }
        void zoomAt(float z, float fx, float fy) {
            z = Math.max(1, Math.min(5, z));
            float X = (fx + sx - ox()) / zoom, Y = (fy + sy - oy()) / zoom;
            zoom = z;
            sx = X * zoom + ox() - fx; sy = Y * zoom + oy() - fy;
            moved();
        }
        void moved() {
            clamp();
            counter = SystemClock.uptimeMillis() + 1500;
            int a = at(0) - 3, b = at(vh) + 3;
            work.drop(j -> { if (!j.key.startsWith("p")) return false; int k = Integer.parseInt(j.key.substring(1)); return k < a || k > b; });
            invalidate();
        }
        /** The view has stopped moving: zoomed in, the slides in view are drawn again, sharp. */
        void settle() {
            if (n == 0 || zoom <= 1.02f) { detail = null; return; }
            int seq = ++dseq; float z = zoom, x0 = sx, y0 = sy; int w = vw, h = vh;
            ArrayList<float[]> in = new ArrayList<>(); // {slide, left, top, width, height}
            for (int i = at(0); i <= at(vh); i++) in.add(new float[]{i, ox() + m * zoom - sx, top(i), fitW * zoom, fitH * zoom});
            work.drop(j -> j.key.equals("detail"));
            work.add(3, "detail", () -> {
                Slides s = deck;
                if (seq != dseq || s == null || closed) return;
                Bitmap bm;
                try { bm = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); } catch (OutOfMemoryError e) { return; }
                Canvas c = new Canvas(bm);
                for (float[] q : in) {
                    if (seq != dseq) return;
                    c.save(); c.clipRect(q[1], q[2], q[1] + q[3], q[2] + q[4]); c.drawColor(0xFFFFFFFF);
                    c.translate(q[1], q[2]); c.scale(q[3] / s.w, q[4] / s.h);
                    try { s.draw((int) q[0], c); } catch (RuntimeException | OutOfMemoryError e) { Log.w(TAG, "slide " + ((int) q[0] + 1) + ": " + e); }
                    c.restore();
                }
                runOnUiThread(() -> { if (seq == dseq && zoom == z) { detail = bm; dz = z; dx = x0; dy = y0; invalidate(); } });
            });
        }
        void want(int i, int kind) {
            if (i < 0 || i >= n) return;
            Bitmap have = cache.get(i);
            if (have != null && have.getWidth() == pw) return;
            int w = pw, h = ph;
            work.add(kind, "p" + i, () -> { Bitmap bm = render(i, w, h); if (bm != null) runOnUiThread(() -> { if (bm.getWidth() == pw || cache.get(i) == null) cache.put(i, bm); invalidate(); }); });
        }
        @Override protected void onDraw(Canvas c) {
            c.drawColor(bg);
            if (n == 0 || fitW <= 0) return;
            float left = ox() + m * zoom - sx, w = fitW * zoom, h = fitH * zoom;
            int a = at(0), b = at(vh);
            for (int i = a; i <= b; i++) {
                float t = top(i);
                if (t > vh || t + h < 0) continue;
                RectF r = dr; r.set(left, t, left + w, t + h);
                float e = edge.getStrokeWidth() / 2;
                c.drawRect(r.left - e, r.top - e, r.right + e, r.bottom + e, edge);
                Bitmap bm = cache.get(i);
                if (bm != null) c.drawBitmap(bm, null, r, bmp); else c.drawRect(r, white);
                if (bm == null || bm.getWidth() != pw) want(i, 2);
            }
            if (detail != null && dz == zoom) c.drawBitmap(detail, dx - sx, dy - sy, null);
            for (int i = a; i <= b; i++) if (i < hidden.length && hidden[i]) { // left out of a slide show
                RectF r = dr; r.set(left, top(i), left + w, top(i) + h);
                c.drawRect(r, veil);
                tag(c, "Hidden slide", r.centerX(), r.centerY());
            }
            if (a > 0) want(a - 1, 5);
            if (b + 1 < n) want(b + 1, 5);
            if (b + 2 < n) want(b + 2, 5);
            int now = at(Math.min(vh / 2f, (m + fitH / 2) * zoom)); // the slide at the top, once half of it is in view
            if (now != cur || !told) { cur = now; told = true; turned(); }
            long left2 = counter - SystemClock.uptimeMillis();
            if (left2 > 0 && n > 1) {
                int al = (int) Math.min(255, left2 * 255 / 300);
                pill.setAlpha(Math.round(al * .82f)); label.setAlpha(al);
                tag(c, (cur + 1) + " / " + n, vw / 2f, vh - Ui.dp(getContext(), 36));
                pill.setAlpha(208); label.setAlpha(255);
                postInvalidateDelayed(Math.min(left2, 50));
            }
        }
        void tag(Canvas c, String s, float x, float y) {
            float tw = label.measureText(s) / 2 + Ui.dp(getContext(), 12), th2 = label.getTextSize() * .9f + Ui.dp(getContext(), 4);
            c.drawRoundRect(x - tw, y - th2, x + tw, y + th2, th2, th2, pill);
            c.drawText(s, x, y + label.getTextSize() * .35f, label);
        }
        @Override public boolean onTouchEvent(MotionEvent e) {
            sg.onTouchEvent(e);
            gd.onTouchEvent(e);
            int k = e.getActionMasked();
            if (k == MotionEvent.ACTION_UP || k == MotionEvent.ACTION_CANCEL) { scaling = false; if (!flinging) settle(); }
            return true;
        }
        @Override public void computeScroll() {
            if (!flinging) return;
            if (fling.computeScrollOffset()) { sx = fling.getCurrX(); sy = fling.getCurrY(); moved(); postInvalidateOnAnimation(); }
            else { flinging = false; settle(); }
        }
    }
    /** Another slide is the one in the middle of the screen. */
    void turned() {
        if (getActionBar() != null) {
            SpannableString s = new SpannableString("Slide " + (pages.cur + 1) + " of " + n);
            s.setSpan(new ForegroundColorSpan(th[2]), 0, s.length(), 0);
            getActionBar().setSubtitle(s);
        }
        showNotes();
    }

    // ---------- notes ----------
    void setNotes(boolean on) {
        notesOn = on;
        notePane.setVisibility(on && n > 0 ? View.VISIBLE : View.GONE);
        showNotes();
        invalidateOptionsMenu();
    }
    void showNotes() {
        if (!notesOn || n == 0) return;
        int i = pages.cur;
        noteHead.setText("Notes · slide " + (i + 1));
        String t = notes[i];
        if (t != null) { noteText.setText(t.isEmpty() ? "No notes on this slide." : t); return; }
        noteText.setText("…");
        work.add(1, "note" + i, () -> { Slides s = deck; if (s == null || closed) return; String x = s.notes(i); runOnUiThread(() -> { notes[i] = x; if (pages.cur == i) showNotes(); }); });
    }

    // ---------- the slide show ----------
    /** The show from a slide on; start: from the first one a show doesn't leave out. */
    void play(int from, boolean start) {
        if (deck == null || show != null || n == 0) return;
        show = new Show(Math.max(0, Math.min(n - 1, from)), start);
        ((ViewGroup) getWindow().getDecorView()).addView(show, new ViewGroup.LayoutParams(MP, MP));
        WindowInsetsController c = getWindow().getInsetsController();
        if (c != null) { c.hide(WindowInsets.Type.systemBars()); c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE); }
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setRequestedOrientation(deck.w >= deck.h ? ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE : ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT);
        show.requestFocus();
        Log.i(TAG, "slides: show from slide " + (from + 1));
    }
    void endShow() {
        Show s = show;
        if (s == null) return;
        show = null;
        s.removeCallbacks(s.auto);
        ((ViewGroup) getWindow().getDecorView()).removeView(s);
        WindowInsetsController c = getWindow().getInsetsController();
        if (c != null) c.show(WindowInsets.Type.systemBars());
        if (!Ui.prefs(this).getBoolean("awake", true)) getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
        work.drop(j -> j.key.startsWith("s"));
        pages.goTo(Math.min(n - 1, s.at));
    }
    /** The slide show: a slide at a time on black, as large as the screen allows; tap, swipe or press a key to go on. */
    final class Show extends View {
        final RectF sr = new RectF(); // onDraw's slide box, reused
        int at, sw = 1, sh = 1; boolean forward, blank; // at: the slide shown (n: the end); forward: hidden slides are left out; sw × sh: the size slides are drawn at
        Bitmap now, was; Slides.Move move; long t0, hint;
        final HashMap<Integer, Bitmap> got = new HashMap<>(); final HashMap<Integer, Slides.Move> moves = new HashMap<>(); final HashSet<Integer> hid = new HashSet<>();
        final Paint p = new Paint(Paint.FILTER_BITMAP_FLAG), text = new Paint(Paint.ANTI_ALIAS_FLAG);
        final GestureDetector gd;
        final Runnable auto = this::next;

        Show(int first, boolean start) {
            super(SlidesActivity.this);
            at = first; forward = start; // (a hidden slide is shown when the show is started from it)
            setBackgroundColor(0xFF000000); setFocusable(true); setFocusableInTouchMode(true);
            text.setColor(0xFFBBBBBB); text.setTextAlign(Paint.Align.CENTER); text.setTextSize(Ui.dp(getContext(), 16));
            hint = SystemClock.uptimeMillis() + 3500;
            gd = new GestureDetector(getContext(), new GestureDetector.SimpleOnGestureListener() {
                @Override public boolean onDown(MotionEvent e) { return true; }
                @Override public boolean onSingleTapUp(MotionEvent e) { if (e.getX() < getWidth() * .25f) prev(); else next(); return true; }
                @Override public boolean onFling(MotionEvent a, MotionEvent e, float vx, float vy) { if (Math.abs(vx) <= Math.abs(vy)) return false; if (vx < 0) next(); else prev(); return true; }
                @Override public void onLongPress(MotionEvent e) { options(); }
            });
            gd.setOnDoubleTapListener(null); // taps in quick succession each go on
            postDelayed(this::invalidate, 3600);
        }
        @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
            float a = ar; int W = Math.max(1, Math.round(Math.min(w, h / a))), H = Math.max(1, Math.round(W * a));
            W = Math.min(W, 3840); H = Math.max(1, Math.round(W * a));
            if (W != sw) { sw = W; sh = H; got.clear(); now = null; }
            want(at, 0); want(at + 1, 1);
        }
        void want(int i, int kind) {
            if (i < 0 || i >= n || sw <= 1) return;
            Bitmap b = got.get(i);
            if (b != null && b.getWidth() == sw && moves.containsKey(i)) return;
            int w = sw, h = sh;
            work.add(kind, "s" + i, () -> {
                Slides s = deck; if (s == null || closed) return;
                boolean hide = s.hidden(i); Slides.Move mv = s.move(i);
                Bitmap bm = render(i, w, h);
                runOnUiThread(() -> arrived(i, bm, hide, mv));
            });
        }
        void arrived(int i, Bitmap bm, boolean hide, Slides.Move mv) {
            if (show != this) return;
            moves.put(i, mv); if (hide) hid.add(i);
            if (bm != null && bm.getWidth() == sw) got.put(i, bm);
            got.keySet().removeIf(k -> k < at - 1 || k > at + 1);
            if (i == at && hide && forward) { next(); return; } // hidden: a show leaves it out
            if (i == at && now == null && got.get(i) != null) { now = got.get(i); begin(); }
            invalidate();
        }
        void next() {
            removeCallbacks(auto);
            if (blank) { blank = false; invalidate(); return; }
            if (at >= n) { endShow(); return; }
            int j = at + 1;
            while (j < n && hid.contains(j)) j++;
            go(j, true);
        }
        void prev() {
            removeCallbacks(auto);
            if (blank) { blank = false; invalidate(); return; }
            int j = at - 1;
            while (j >= 0 && hid.contains(j)) j--;
            if (j >= 0) go(j, false);
        }
        void go(int j, boolean fwd) {
            removeCallbacks(auto);
            if (now != null) was = now;
            at = Math.max(0, Math.min(n, j)); forward = fwd; move = null;
            now = at < n ? got.get(at) : null;
            if (at < n) { if (now != null && moves.containsKey(at)) begin(); else { now = null; want(at, 0); } }
            want(at + 1, 1); want(at - 1, 1);
            invalidate();
        }
        /** The slide is ready: its transition (going forward), then on by itself if the slide says so. */
        void begin() {
            Slides.Move mv = moves.get(at);
            move = forward && was != null && mv != null && !"none".equals(mv.kind) && mv.ms > 0 ? mv : null;
            t0 = SystemClock.uptimeMillis();
            if (mv != null && mv.after >= 0) postDelayed(auto, (move != null ? move.ms : 0) + mv.after);
        }
        @Override protected void onDraw(Canvas c) {
            if (blank) return;
            int w = getWidth(), h = getHeight();
            float a = ar, W = Math.min(w, h / a), H = W * a;
            RectF r = sr; r.set((w - W) / 2, (h - H) / 2, (w + W) / 2, (h + H) / 2);
            if (at >= n) { c.drawText("End of slide show. Tap to leave.", w / 2f, h / 2f, text); return; }
            if (now == null) {
                Bitmap s = pages.cache.get(at);
                if (s != null) c.drawBitmap(s, null, r, p); else if (was != null) c.drawBitmap(was, null, r, p);
            } else {
                float t = move == null ? 1 : Math.min(1, (SystemClock.uptimeMillis() - t0) / (float) move.ms);
                if (t < 1 && was != null) { transition(c, r, was, now, t); postInvalidateOnAnimation(); }
                else c.drawBitmap(now, null, r, p);
            }
            if (SystemClock.uptimeMillis() < hint) {
                text.setColor(0xFFDDDDDD);
                c.drawText("Tap or swipe for the next slide · tap the left edge to go back · long-press for more", w / 2f, h - Ui.dp(getContext(), 24), text);
                text.setColor(0xFFBBBBBB);
            }
        }
        /** A from-slide giving way to b, t of the way through: fade, push, cover, uncover or wipe, in the slide's direction. */
        void transition(Canvas c, RectF r, Bitmap a, Bitmap b, float t) {
            float W = r.width(), H = r.height(), e = 1 - (1 - t) * (1 - t); // eased
            String d = move.dir;
            float dx = d.contains("l") ? -1 : d.contains("r") ? 1 : 0, dy = d.contains("u") ? -1 : d.contains("d") ? 1 : 0;
            if (dx == 0 && dy == 0) dx = -1;
            switch (move.kind) {
                case "push": put(c, a, r, dx * W * e, dy * H * e, 255); put(c, b, r, -dx * W * (1 - e), -dy * H * (1 - e), 255); break;
                case "cover": put(c, a, r, 0, 0, 255); put(c, b, r, -dx * W * (1 - e), -dy * H * (1 - e), 255); break;
                case "uncover": put(c, b, r, 0, 0, 255); put(c, a, r, dx * W * e, dy * H * e, 255); break;
                case "wipe": {
                    put(c, a, r, 0, 0, 255);
                    c.save();
                    if (dx < 0) c.clipRect(r.right - W * t, r.top, r.right, r.bottom); else if (dx > 0) c.clipRect(r.left, r.top, r.left + W * t, r.bottom);
                    else if (dy < 0) c.clipRect(r.left, r.bottom - H * t, r.right, r.bottom); else c.clipRect(r.left, r.top, r.right, r.top + H * t);
                    put(c, b, r, 0, 0, 255);
                    c.restore(); break;
                }
                default: put(c, a, r, 0, 0, 255); put(c, b, r, 0, 0, Math.round(255 * t));
            }
        }
        void put(Canvas c, Bitmap b, RectF r, float x, float y, int alpha) {
            c.save(); c.translate(x, y); p.setAlpha(alpha); c.drawBitmap(b, null, r, p); p.setAlpha(255); c.restore();
        }
        @Override public boolean onTouchEvent(MotionEvent e) { gd.onTouchEvent(e); return true; }
        boolean key(int k) {
            switch (k) {
                case KeyEvent.KEYCODE_DPAD_RIGHT: case KeyEvent.KEYCODE_DPAD_DOWN: case KeyEvent.KEYCODE_PAGE_DOWN: case KeyEvent.KEYCODE_SPACE: case KeyEvent.KEYCODE_ENTER:
                case KeyEvent.KEYCODE_NUMPAD_ENTER: case KeyEvent.KEYCODE_N: case KeyEvent.KEYCODE_VOLUME_DOWN: case KeyEvent.KEYCODE_MEDIA_NEXT: case KeyEvent.KEYCODE_DPAD_CENTER:
                    next(); return true;
                case KeyEvent.KEYCODE_DPAD_LEFT: case KeyEvent.KEYCODE_DPAD_UP: case KeyEvent.KEYCODE_PAGE_UP: case KeyEvent.KEYCODE_DEL: case KeyEvent.KEYCODE_P:
                case KeyEvent.KEYCODE_VOLUME_UP: case KeyEvent.KEYCODE_MEDIA_PREVIOUS:
                    prev(); return true;
                case KeyEvent.KEYCODE_MOVE_HOME: go(0, false); return true;
                case KeyEvent.KEYCODE_MOVE_END: go(n - 1, false); return true;
                case KeyEvent.KEYCODE_B: case KeyEvent.KEYCODE_PERIOD: blank = !blank; invalidate(); return true;
                case KeyEvent.KEYCODE_ESCAPE: endShow(); return true;
                default: return false;
            }
        }
        void options() {
            String[] items = {"Next slide", "Previous slide", "Go to slide…", "All slides…", blank ? "Show the slide" : "Black screen", "End show"};
            new AlertDialog.Builder(SlidesActivity.this).setTitle("Slide " + Math.min(n, at + 1) + " of " + n).setItems(items, (d, k) -> {
                switch (k) {
                    case 0: next(); break;
                    case 1: prev(); break;
                    case 2: askSlide(i -> go(i, false)); break;
                    case 3: grid(i -> go(i, false)); break;
                    case 4: blank = !blank; invalidate(); break;
                    default: endShow();
                }
            }).show();
        }
    }

    // ---------- all slides, titles, find, go to ----------
    /** The slide shown: in the show, or in the list. */
    int here() { return show != null ? Math.min(n - 1, show.at) : pages.cur; }
    /** All slides, small, in a grid: tap one to go there. */
    void grid(IntConsumer go) {
        if (n == 0) return;
        GridView g = new GridView(this);
        int sw = getResources().getDisplayMetrics().widthPixels, cols = Math.max(2, sw / Ui.dp(this, 170)), sp = Ui.dp(this, 10);
        g.setNumColumns(cols); g.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
        g.setHorizontalSpacing(sp); g.setVerticalSpacing(sp); g.setPadding(sp, sp, sp, sp); g.setClipToPadding(false);
        int tw = Math.max(64, Math.min(640, sw / cols));
        g.setAdapter(new BaseAdapter() {
            @Override public int getCount() { return n; }
            @Override public Object getItem(int i) { return i; }
            @Override public long getItemId(int i) { return i; }
            @Override public View getView(int i, View v, ViewGroup parent) { Cell c = v instanceof Cell ? (Cell) v : new Cell(); c.bind(i, tw); return c; }
        });
        AlertDialog d = new AlertDialog.Builder(this).setTitle("All slides").setView(g).setNegativeButton(android.R.string.cancel, null).create();
        g.setOnItemClickListener((p, v, i, id) -> { d.dismiss(); go.accept(i); });
        g.setSelection(Math.max(0, here() - cols));
        d.setOnDismissListener(x -> work.drop(j -> j.key.startsWith("t")));
        d.show();
        if (d.getWindow() != null) d.getWindow().setLayout(MP, MP);
    }
    /** A slide in the grid: the slide, small, and its number and title. */
    final class Cell extends LinearLayout {
        final ImageView img; final TextView label; int slide = -1;
        Cell() {
            super(SlidesActivity.this);
            setOrientation(VERTICAL);
            int p = Ui.dp(getContext(), 3); setPadding(p, p, p, p);
            img = new ImageView(getContext()) { @Override protected void onMeasure(int ws, int hs) { int w = MeasureSpec.getSize(ws); setMeasuredDimension(w, Math.max(1, Math.round(w * ar))); } };
            img.setScaleType(ImageView.ScaleType.FIT_XY); img.setBackgroundColor(0xFFFFFFFF);
            label = new TextView(getContext()); label.setGravity(Gravity.CENTER); label.setTextColor(th[2]); label.setTextSize(13); label.setSingleLine(); label.setEllipsize(TextUtils.TruncateAt.END);
            addView(img, new LayoutParams(MP, WC)); addView(label, new LayoutParams(MP, WC));
        }
        void bind(int i, int tw) {
            int was = slide;
            if (was >= 0 && was != i) work.drop(j -> j.key.equals("t" + was));
            slide = i;
            label.setText((i + 1) + (hidden[i] ? " · hidden" : "") + (titles[i] != null ? "  " + titles[i] : ""));
            setBackground(i == here() ? Ui.round(th[3] & 0x00FFFFFF | 0x60000000, Ui.dp(getContext(), 6)) : null);
            img.setAlpha(hidden[i] ? .45f : 1);
            Bitmap b = thumbs.get(i);
            int h = Math.max(1, Math.round(tw * ar));
            if (b == null) { Bitmap pg = pages.cache.get(i); if (pg != null) { b = Bitmap.createScaledBitmap(pg, tw, h, true); thumbs.put(i, b); } }
            img.setImageBitmap(b);
            if (b == null) work.add(4, "t" + i, () -> { Bitmap bm = render(i, tw, h); if (bm != null) runOnUiThread(() -> { thumbs.put(i, bm); if (slide == i) img.setImageBitmap(bm); }); });
        }
    }
    void titles() {
        whenIndexed(() -> {
            CharSequence[] items = new CharSequence[n];
            for (int i = 0; i < n; i++) {
                String t = titles[i];
                if (t == null && texts[i] != null && !texts[i].isEmpty()) t = texts[i].split("\n", 2)[0];
                items[i] = (i + 1) + ".  " + (t == null ? "(no title)" : t) + (hidden[i] ? "  (hidden)" : "");
            }
            new AlertDialog.Builder(this).setTitle("Slide titles").setItems(items, (d, i) -> pages.goTo(i)).show();
        });
    }
    void find() {
        Ui.prompt(this, "Find in the slides and notes", query, null, q -> {
            if (q == null || q.trim().isEmpty()) return;
            query = q.trim();
            whenIndexed(() -> found(query));
        });
    }
    static int indexOf(String t, String q, int from) {
        for (int i = Math.max(0, from); i + q.length() <= t.length(); i++) if (t.regionMatches(true, i, q, 0, q.length())) return i;
        return -1;
    }
    void found(String q) {
        ArrayList<CharSequence> items = new ArrayList<>(); ArrayList<int[]> where = new ArrayList<>(); // {slide, 1: in its notes}
        for (int i = 0; i < n && items.size() < 500; i++)
            for (int k = 0; k < 2; k++) {
                String t = k == 0 ? texts[i] : notes[i];
                if (t == null) continue;
                int hits = 0;
                for (int at = indexOf(t, q, 0); at >= 0 && hits < 3; at = indexOf(t, q, at + q.length()), hits++) {
                    SpannableStringBuilder s = new SpannableStringBuilder();
                    Ui.span(s, "Slide " + (i + 1) + (k == 1 ? " · notes" : "") + "\n", new StyleSpan(Typeface.BOLD));
                    int a = Math.max(0, at - 40), b = Math.min(t.length(), at + q.length() + 60);
                    s.append(a > 0 ? "…" : "").append(t.substring(a, at).replace('\n', ' '));
                    Ui.span(s, t.substring(at, at + q.length()), new StyleSpan(Typeface.BOLD), new ForegroundColorSpan(th[3]));
                    s.append(t.substring(at + q.length(), b).replace('\n', ' ')).append(b < t.length() ? "…" : "");
                    items.add(s); where.add(new int[]{i, k});
                }
            }
        if (items.isEmpty()) { Ui.toast(this, "Not found: " + q); return; }
        new AlertDialog.Builder(this).setTitle(items.size() + (items.size() == 1 ? " match" : " matches") + " for “" + q + "”")
                .setItems(items.toArray(new CharSequence[0]), (d, k) -> { int[] w = where.get(k); pages.goTo(w[0]); if (w[1] == 1 && !notesOn) setNotes(true); }).show();
    }
    void askSlide(IntConsumer go) {
        Ui.prompt(this, "Go to slide (1–" + n + ")", String.valueOf(here() + 1), null, s -> {
            try { go.accept(Math.max(1, Math.min(n, Integer.parseInt(s.trim()))) - 1); } catch (NumberFormatException e) { Ui.toast(this, "Type a slide number"); }
        }).setInputType(InputType.TYPE_CLASS_NUMBER);
    }

    // ---------- PDF, print, share, text ----------
    String base() { return name.replaceAll("\\.[A-Za-z0-9]{1,8}$", ""); }
    void exportPdf(Uri out) {
        Slides s = deck;
        if (s == null) return;
        AtomicBoolean stop = new AtomicBoolean();
        AlertDialog dlg = new AlertDialog.Builder(this).setTitle("Saving as PDF").setMessage("Slide 1 of " + n).setCancelable(false)
                .setNegativeButton(android.R.string.cancel, (x, y) -> stop.set(true)).show();
        reading++;
        new Thread(() -> {
            String err = null;
            try (Ui.Out o = Ui.saveAs(getContentResolver(), out)) {
                OutputStream b = new BufferedOutputStream(o, 1 << 16);
                s.pdf(b, i -> runOnUiThread(() -> dlg.setMessage("Slide " + Math.min(n, i + 1) + " of " + n)), () -> stop.get() || closed);
                b.flush(); o.done();
            } catch (Exception | OutOfMemoryError e) { err = Ui.why(e); }
            String m = err;
            runOnUiThread(() -> {
                reading--;
                if (Ui.gone(this)) return;
                dlg.dismiss();
                Ui.toast(this, m == null ? "Saved as PDF" : stop.get() ? "Stopped: nothing saved" : "Can't save: " + m);
            });
        }, "pdf").start();
    }
    void print() {
        Slides s = deck;
        if (s == null) return;
        getSystemService(PrintManager.class).print(base(), new PrintDocumentAdapter() {
            @Override public void onLayout(PrintAttributes o, PrintAttributes nw, CancellationSignal c, LayoutResultCallback cb, Bundle x) {
                cb.onLayoutFinished(new PrintDocumentInfo.Builder(base() + ".pdf").setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT).setPageCount(n).build(), true);
            }
            @Override public void onWrite(PageRange[] r, ParcelFileDescriptor fd, CancellationSignal c, WriteResultCallback cb) {
                reading++;
                new Thread(() -> {
                    try {
                        OutputStream o = new BufferedOutputStream(new FileOutputStream(fd.getFileDescriptor()), 1 << 16); // fd is the printing system's to close
                        s.pdf(o, i -> { }, () -> c.isCanceled() || closed);
                        o.flush();
                        runOnUiThread(() -> cb.onWriteFinished(new PageRange[]{PageRange.ALL_PAGES}));
                    } catch (Exception | OutOfMemoryError e) { runOnUiThread(() -> { if (c.isCanceled()) cb.onWriteCancelled(); else cb.onWriteFailed(Ui.why(e)); }); }
                    finally { runOnUiThread(() -> reading--); }
                }, "print").start();
            }
        }, null);
    }
    String mime() {
        String t = "file".equals(uri.getScheme()) ? null : getContentResolver().getType(uri);
        if (t != null && !t.equals("application/octet-stream")) return t;
        return ViewerActivity.mime("x." + ext);
    }
    void share() {
        if (!"file".equals(uri.getScheme())) { send(uri); return; }
        new Thread(() -> { // a file from the built-in browser: shared from a copy (other apps can't read the app's file paths)
            try {
                File d = new File(getCacheDir(), "shared");
                if (!d.isDirectory() && !d.mkdirs()) throw new IOException("no space left");
                File f = new File(d, name);
                Files.copy(new File(uri.getPath()).toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING);
                Uri u = FileProvider.getUriForFile(this, getPackageName() + ".files", f);
                runOnUiThread(() -> { if (!Ui.gone(this)) send(u); });
            } catch (Exception e) { runOnUiThread(() -> Ui.toast(this, "Can't share: " + Ui.why(e))); }
        }, "share").start();
    }
    void send(Uri u) {
        startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType(mime()).putExtra(Intent.EXTRA_STREAM, u).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Share presentation"));
    }
    void asText() {
        startActivity(new Intent(this, ViewerActivity.class).setData(uri).addFlags(Ui.grants(uri, writable))
                .putExtra("astext", true).putExtra("temp", getIntent().getBooleanExtra("temp", false)));
        finish();
    }

    // ---------- menu, keys ----------
    @Override public boolean onCreateOptionsMenu(Menu m) {
        if (deck == null) { ViewerActivity.item(m, TEXT, "View as text", false); return true; }
        ViewerActivity.bar(m, PLAY, "Play from this slide", "▶");
        ViewerActivity.bar(m, GRID, "All slides", "▦");
        ViewerActivity.bar(m, FIND, "Find", "🔍");
        ViewerActivity.item(m, PLAYSTART, "Play from the start", false);
        ViewerActivity.check(m, NOTES, "Speaker notes", notesOn);
        ViewerActivity.item(m, TITLES, "Slide titles…", false);
        ViewerActivity.item(m, GOTO, "Go to slide…", false);
        if (canEdit()) {
            ViewerActivity.item(m, EDIT, editing ? "Done editing" : "Edit text", false);
            if (dirty && writable) ViewerActivity.item(m, SAVE, "Save", false);
            ViewerActivity.item(m, SAVEAS, "Save as…", false);
        }
        ViewerActivity.item(m, PDF, "Save as PDF…", false);
        ViewerActivity.item(m, PRINT, "Print…", false);
        ViewerActivity.item(m, SHARE, "Share…", false);
        ViewerActivity.item(m, TEXT, "View as text", false);
        ViewerActivity.check(m, AWAKE, "Keep screen on", Ui.prefs(this).getBoolean("awake", true));
        ViewerActivity.item(m, ABOUT, "About", false);
        return true;
    }
    @Override public boolean onOptionsItemSelected(MenuItem i) {
        if (i.getItemId() == android.R.id.home) { leave(this::finish); return true; }
        act(i.getItemId());
        return true;
    }
    void act(int id) {
        if (id == TEXT) { leave(this::asText); return; }
        if (deck == null) return;
        switch (id) {
            case PLAY: play(pages.cur, false); break;
            case PLAYSTART: play(0, true); break;
            case GRID: grid(pages::goTo); break;
            case NOTES: setNotes(!notesOn); break;
            case TITLES: titles(); break;
            case FIND: find(); break;
            case GOTO: askSlide(pages::goTo); break;
            case PDF: startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/pdf").putExtra(Intent.EXTRA_TITLE, base() + ".pdf"), RQ_PDF); break;
            case PRINT: print(); break;
            case SHARE: share(); break;
            case AWAKE: {
                boolean on = !Ui.prefs(this).getBoolean("awake", true);
                Ui.prefs(this).edit().putBoolean("awake", on).apply();
                if (on) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                invalidateOptionsMenu(); break;
            }
            case ABOUT: Ui.about(this); break;
            case EDIT: editing = !editing; if (editing) Ui.toast(this, "Tap a text box or a table cell to change its text"); else if (dirty) askSave(null); invalidateOptionsMenu(); break;
            case SAVE: save(uri, null); break;
            case SAVEAS: { // of the kind it is (a .pptm file named .pptx would not open in PowerPoint)
                String n = base() + "." + (TYPES.contains(ext) && ext.length() == (oldPpt() ? 3 : 4) ? ext : oldPpt() ? "ppt" : "pptx");
                startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(ViewerActivity.mime(n)).putExtra(Intent.EXTRA_TITLE, n), RQ_SAVEAS); break;
            }
            default:
        }
    }
    @Override protected void onActivityResult(int rq, int rs, Intent d) {
        if (rs != RESULT_OK || d == null || d.getData() == null) { after = null; return; }
        if (deck == null) { pend = d.getData(); pendRq = rq; return; } // started again after the app was stopped: once the slides are read, with the changes kept
        result(rq, d.getData());
    }
    void result(int rq, Uri out) {
        if (rq == RQ_SAVEAS) {
            Runnable then = after; after = null;
            if (Ui.sameFile(this, uri, held[0], out)) { Ui.toast(this, "That is the presentation itself: use Save"); return; }
            save(out, then); return;
        }
        if (rq != RQ_PDF) return;
        if (Ui.sameFile(this, uri, held[0], out)) { Ui.toast(this, "That is the presentation itself: pick another file"); return; }
        exportPdf(out);
    }
    void back() { if (show != null) endShow(); else leave(this::finish); }
    /** then (which closes this screen), once changes not saved are saved or dropped. */
    void leave(Runnable then) { if (saving) Ui.toast(this, "Saving… a moment"); else if (dirty) askSave(then); else then.run(); }
    @Override public boolean onKeyDown(int k, KeyEvent e) {
        if (show != null) return show.key(k) || super.onKeyDown(k, e);
        if (deck != null) {
            if (e.isCtrlPressed() && k == KeyEvent.KEYCODE_F) { find(); return true; }
            if (e.isCtrlPressed() && k == KeyEvent.KEYCODE_P) { print(); return true; }
            if (e.isCtrlPressed() && k == KeyEvent.KEYCODE_S && canEdit()) { act(dirty && writable ? SAVE : SAVEAS); return true; }
            switch (k) {
                case KeyEvent.KEYCODE_F5: play(e.isShiftPressed() ? pages.cur : 0, !e.isShiftPressed()); return true; // as PowerPoint: from the start; with Shift, from this slide
                case KeyEvent.KEYCODE_PAGE_DOWN: case KeyEvent.KEYCODE_SPACE: pages.by(pages.vh - pages.m * 2); return true;
                case KeyEvent.KEYCODE_PAGE_UP: pages.by(-(pages.vh - pages.m * 2)); return true;
                case KeyEvent.KEYCODE_DPAD_DOWN: pages.by(Ui.dp(this, 64)); return true;
                case KeyEvent.KEYCODE_DPAD_UP: pages.by(-Ui.dp(this, 64)); return true;
                case KeyEvent.KEYCODE_MOVE_HOME: pages.goTo(0); return true;
                case KeyEvent.KEYCODE_MOVE_END: pages.goTo(n - 1); return true;
                default:
            }
        }
        return super.onKeyDown(k, e);
    }
}
