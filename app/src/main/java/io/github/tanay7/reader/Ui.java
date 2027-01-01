package io.github.tanay7.reader;

import android.app.ActionBar;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.UiModeManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.Icon;
import android.net.Uri;
import android.provider.OpenableColumns;
import android.graphics.Typeface;
import android.text.SpannableString;
import android.text.SpannableStringBuilder;
import android.text.style.RelativeSizeSpan;
import android.text.style.StyleSpan;
import android.text.style.ForegroundColorSpan;
import android.view.MotionEvent;
import android.view.View;
import android.view.textclassifier.TextClassifier;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.ScrollView;
import android.widget.FrameLayout;
import android.widget.Toast;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.Collections;
import java.util.function.Consumer;

/** Themes, dialogs, recents and small helpers. */
final class Ui {
    /**
     * A scroll bar to drag, on the right edge of a ScrollView (placed over it): shown while its content is taller than
     * it. Touches away from the bar go through to the text.
     */
    static final class Bar extends View {
        private final ScrollView sv; private final android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.RectF r = new android.graphics.RectF(); private boolean drag; private float grab;
        Bar(Context c, ScrollView sv, int color) {
            super(c); this.sv = sv; p.setColor(color); sv.setVerticalScrollBarEnabled(false);
            sv.getViewTreeObserver().addOnScrollChangedListener(this::invalidate);
            sv.addOnLayoutChangeListener((v, l, t, rt, b, ol, ot, or, ob) -> invalidate());
            setContentDescription("Scroll bar");
        }
        private int range() { View ch = sv.getChildAt(0); return ch == null ? 0 : Math.max(0, ch.getHeight() - sv.getHeight() + sv.getPaddingTop() + sv.getPaddingBottom()); }
        private void thumb(int range) {
            float h = getHeight(), th = Math.min(h, Math.max(dp(getContext(), 56), h * h / (h + range))), top = (h - th) * sv.getScrollY() / Math.max(1, range);
            r.set(getWidth() - dp(getContext(), drag ? 12 : 7) - dp(getContext(), 3), top, getWidth() - dp(getContext(), 3), top + th);
        }
        @Override protected void onDraw(android.graphics.Canvas c) {
            int range = range(); if (range <= 0) return;
            thumb(range); p.setAlpha(drag ? 230 : 130);
            c.drawRoundRect(r, r.width() / 2, r.width() / 2, p);
        }
        @Override public boolean onTouchEvent(MotionEvent e) {
            int range = range(); if (range <= 0) return false;
            thumb(range); float slop = dp(getContext(), 20);
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    if (e.getY() < r.top - slop || e.getY() > r.bottom + slop) return false; // not on the bar: for the text below
                    drag = true; grab = Math.max(0, Math.min(r.height(), e.getY() - r.top));
                    getParent().requestDisallowInterceptTouchEvent(true); invalidate(); return true;
                case MotionEvent.ACTION_MOVE:
                    if (!drag) return false;
                    float free = Math.max(1, getHeight() - r.height());
                    sv.scrollTo(sv.getScrollX(), Math.round(range * Math.max(0, Math.min(1, (e.getY() - grab) / free))));
                    return true;
                case MotionEvent.ACTION_UP: case MotionEvent.ACTION_CANCEL:
                    if (!drag) return false;
                    drag = false; invalidate(); if (e.getActionMasked() == MotionEvent.ACTION_UP) performClick(); return true;
                default: return drag;
            }
        }
        @Override public boolean performClick() { return super.performClick(); }
    }
    /** name, background, paper/surface, ink, accent. DSP-1 sheet (first 16) + budget_book themes. */
    static final String[] THEMES = {
            "Mission control,0b1017,111821,e3e9f1,6da7ec", "Deep space,05070b,0a0d14,e2e5f2,a395ff",
            "Nebula,130a15,1b0f1f,f3e8f4,ff7ccb", "Daylight,eef1f5,ffffff,0f1b2d,1d5fc2",
            "High contrast,000000,000000,ffffff,5cc8ff", "Parchment,dfcfad,e6dcc7,332e25,933e1a",
            "Olive leaf,d1d4b3,dddfcb,2f2f27,6b2f55", "Sage,c3d7c2,d4e1d4,2b302a,933e1a",
            "Jade,b8d9d0,cee2dd,28312e,5a2e2e", "Sea mist,b6d8de,cde1e5,273132,623c26",
            "Delft,bed3e8,d2dfec,293035,362e94", "Lavender,cdcee8,dbdbec,2d2e35,511f59",
            "Heather,dbcae1,e3d9e7,312d33,7c2a52", "Rose,e5c7d3,ead7df,342c30,6a2448",
            "Clay,e8c8c5,ecd8d6,352c2c,2c3770", "Apricot,e4cbba,e9dacf,342d29,233a6b",
            "Light,f4f6fa,ffffff,111827,7c3aed", "Sepia,f5efe4,fffbf3,2b2118,c2410c",
            "Off-white,f6f4ef,fffefa,1d1b18,5e58a6", "Old paper,e7dbc1,f2e9d6,2a2016,9e3a24",
            "Kraft paper,cebd96,ddd0b4,2a2016,8a2710", "Blush,f8eaea,fcf6f6,281515,b63d2b",
            "Peach,fcede2,fef7f3,281d15,b63d2b", "Butter,f9f1d0,fcf9eb,282415,925c0c",
            "Mint,e4f4ea,f4faf6,15281c,31773a", "Glacier,d5edf3,eff7f9,16282d,6453b9",
            "Periwinkle,dbdef8,f5f6fc,181a31,5e4db6", "Wisteria,ead7f1,f6f0f9,26152c,5d4bb5",
            "Fog,d7dce2,f3f4f6,121b26,5c4ab5", "Stone,e6e6e3,f4f4f3,23231b,5c51a4",
            "Dark,0e1014,171a20,f3f4f6,a78bfa", "AMOLED black,000000,0b0b0d,f5f5f5,a78bfa",
            "Midnight,0a1120,111a2e,e8eefc,b79cff", "Walnut,1b1814,25211b,f1e8d6,e3b457",
            "Forest,111a14,18251c,e0f0e5,75ca72", "Deep sea,0d191c,132428,e0edf0,e6b24c",
            "Plum,1a1220,23182b,e9e0f0,afa0ee", "Burgundy,1e1114,29171c,f0e0e4,ef826c",
            "Graphite,1c1d20,24262a,e0e4f0,afa0ee", "Twilight,15112f,1c173b,e9e8f2,b2a3f0",
            "Pine,0d1f1b,122b26,e8f2f0,7cc879", "Ember,221511,2e1c17,f2eae8,ee7f72",
            "Storm,141c2a,1a2535,e8ecf2,b2a3f0", "Navy,0f1933,142040,e8ebf2,e5b452",
    };

    static SharedPreferences prefs(Context c) { return c.getSharedPreferences("p", 0); }
    static int dp(Context c, float v) { return Math.round(v * c.getResources().getDisplayMetrics().density); }
    static boolean dark(int c) { return Color.luminance(c) < .4f; }
    static int hex(String s) { return 0xFF000000 | Integer.parseInt(s, 16); }

    /** {background, paper, ink, accent} for the chosen theme; index 0 = Material You (wallpaper colours). */
    static int[] colors(Context c) {
        int i = prefs(c).getInt("theme", 0);
        if (i > 0 && i <= THEMES.length) {
            String[] p = THEMES[i - 1].split(",");
            return new int[]{hex(p[1]), hex(p[2]), hex(p[3]), hex(p[4])};
        }
        boolean night = (c.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        int[] r = night
                ? new int[]{android.R.color.system_neutral1_900, android.R.color.system_neutral1_800, android.R.color.system_neutral1_50, android.R.color.system_accent1_200}
                : new int[]{android.R.color.system_neutral1_50, android.R.color.system_neutral1_10, android.R.color.system_neutral1_900, android.R.color.system_accent1_600};
        for (int k = 0; k < 4; k++) r[k] = c.getColor(r[k]);
        return r;
    }

    static void apply(Activity a) {
        int[] t = colors(a);
        a.getWindow().setBackgroundDrawable(new ColorDrawable(t[0]));
        ActionBar ab = a.getActionBar();
        if (ab != null) { ab.setBackgroundDrawable(new ColorDrawable(t[1])); ab.setElevation(0); }
        SpannableString s = new SpannableString(a.getTitle().toString());
        s.setSpan(new ForegroundColorSpan(t[2]), 0, s.length(), 0);
        a.setTitle(s);
        int m = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
        WindowInsetsController w = a.getWindow().getInsetsController();
        if (w != null) w.setSystemBarsAppearance(dark(t[1]) ? 0 : m, m);
    }

    /** Edge-to-edge (enforced on Android 15+): pad content for nav bar and cutouts; the action bar handles the top. */
    static void content(Activity a, View v) {
        a.setContentView(v);
        // With enforced edge-to-edge the content starts at the top of the window, under the status bar and the action
        // bar. Pad it by exactly what they cover (measured, so it stays right if a release positions the bar differently).
        View bar = a.getWindow().getDecorView().findViewById(Resources.getSystem().getIdentifier("action_bar_container", "id", "android"));
        Runnable fit = () -> {
            WindowInsets in = v.getRootWindowInsets();
            if (in == null) return;
            Insets i = in.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime()); // ime: keep typed text above the keyboard
            int top = i.top;
            ActionBar ab = a.getActionBar();
            if (ab != null && ab.isShowing()) {
                int[] p = new int[2], q = new int[2];
                v.getLocationInWindow(q);
                if (bar != null && bar.getHeight() > 0) { ((View) bar.getParent()).getLocationInWindow(p); top = Math.max(0, p[1] + bar.getBottom() - q[1]); }
                else top = i.top + ab.getHeight();
            }
            if (v.getPaddingLeft() != i.left || v.getPaddingTop() != top || v.getPaddingRight() != i.right || v.getPaddingBottom() != i.bottom)
                v.setPadding(i.left, top, i.right, i.bottom);
        };
        v.setOnApplyWindowInsetsListener((x, in) -> { x.post(fit); return in; });
        v.addOnLayoutChangeListener((x, l, t, r, b, ol, ot, or, ob) -> x.post(fit));
        if (bar != null) bar.addOnLayoutChangeListener((x, l, t, r, b, ol, ot, or, ob) -> v.post(fit)); // the bar hides in focus mode
        apply(a);
    }

    static void pickTheme(Activity a) {
        CharSequence[] items = new CharSequence[THEMES.length + 1];
        items[0] = "System · Material You";
        for (int i = 0; i < THEMES.length; i++) {
            String[] p = THEMES[i].split(",");
            SpannableString s = new SpannableString("■■  " + p[0]);
            s.setSpan(new ForegroundColorSpan(hex(p[2])), 0, 1, 0);
            s.setSpan(new ForegroundColorSpan(hex(p[4])), 1, 2, 0);
            items[i + 1] = s;
        }
        new AlertDialog.Builder(a).setTitle("Theme").setSingleChoiceItems(items, prefs(a).getInt("theme", 0), (d, i) -> {
            prefs(a).edit().putInt("theme", i).apply();
            d.dismiss();
            int mode = i == 0 ? UiModeManager.MODE_NIGHT_AUTO
                    : dark(hex(THEMES[i - 1].split(",")[1])) ? UiModeManager.MODE_NIGHT_YES : UiModeManager.MODE_NIGHT_NO;
            a.getSystemService(UiModeManager.class).setApplicationNightMode(mode); // menus & dialogs follow
            a.recreate();
        }).show();
    }

    /** Text prompt. ok receives the text, or null when the neutral button (e.g. "Delete") is pressed. */
    static EditText prompt(Context c, String title, String init, String neutral, Consumer<String> ok) {
        EditText e = new EditText(c);
        e.setTextClassifier(TextClassifier.NO_OP); // see ViewerActivity.TextPane
        if (gone(c)) return e; // asked for by a background result after the screen was left
        e.setText(init == null ? "" : init); e.setSelectAllOnFocus(true);
        FrameLayout f = new FrameLayout(c);
        int p = dp(c, 22); f.setPadding(p, dp(c, 8), p, 0); f.addView(e);
        AlertDialog.Builder b = new AlertDialog.Builder(c).setTitle(title).setView(f)
                .setPositiveButton(android.R.string.ok, (d, w) -> ok.accept(e.getText().toString()))
                .setNegativeButton(android.R.string.cancel, null);
        if (neutral != null) b.setNeutralButton(neutral, (d, w) -> ok.accept(null));
        AlertDialog d = b.create();
        d.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
        d.show(); e.requestFocus();
        return e;
    }

    /** About dialog: version, developer credit, offline promise, open-source notice. */
    static void about(Activity a) {
        String v = "";
        try { // the build is the CI run that made it (see app/build.gradle.kts): builds of one version can be told apart
            android.content.pm.PackageInfo p = a.getPackageManager().getPackageInfo(a.getPackageName(), 0);
            v = p.versionName + " (build " + p.getLongVersionCode() % 10000 + ")";
        } catch (Exception ignored) { }
        int[] t = colors(a);
        SpannableStringBuilder s = new SpannableStringBuilder();
        span(s, "Lean Reader", new StyleSpan(Typeface.BOLD), new RelativeSizeSpan(1.4f));
        s.append("\nVersion ").append(v).append("\n\n");
        span(s, "Developed by Tanay C", new StyleSpan(Typeface.BOLD), new ForegroundColorSpan(t[3]));
        s.append("\n\nA lightweight reader, viewer and annotator for PDFs, office documents, e-books, e-mail, web pages, pictures, comics, audio, video, archives and text files, for Android 16 and 17.\n\n")
                .append("• Works fully offline: no internet permission, so your files never leave this device.\n")
                .append("• Annotations, bookmarks and reading positions are stored privately on the device.\n")
                .append("• Text recognition (OCR): Tesseract (Apache License 2.0) and Leptonica (BSD 2-Clause), with libpng and libjpeg, bundled with the English model. This software is based in part on the work of the Independent JPEG Group.\n")
                .append("• PowerPoint slides: the fonts Carlito, Caladea, Liberation Sans and Liberation Serif (SIL Open Font License 1.1), and the preset shape definitions of ECMA-376 (Ecma International) as Apache POI ships them (Apache License 2.0).\n")
                .append("• Themes include the DSP-1 and Budget Book palettes.");
        new AlertDialog.Builder(a).setTitle("About").setMessage(s).setPositiveButton(android.R.string.ok, null).show();
    }
    static void span(SpannableStringBuilder s, String text, Object... spans) {
        int st = s.length(); s.append(text);
        for (Object o : spans) s.setSpan(o, st, s.length(), 0);
    }

    /** True when c is an activity that is finishing or destroyed: no dialog or popup may be shown on it any more. */
    static boolean gone(Context c) { return c instanceof Activity && (((Activity) c).isFinishing() || ((Activity) c).isDestroyed()); }
    static void toast(Context c, String s) { Toast.makeText(c, s, Toast.LENGTH_SHORT).show(); }
    static GradientDrawable round(int color, float radius) { GradientDrawable g = new GradientDrawable(); g.setColor(color); g.setCornerRadius(radius); return g; }
    static CharSequence dot(int color, String label) { SpannableString s = new SpannableString("●  " + label); s.setSpan(new ForegroundColorSpan(color), 0, 1, 0); return s; }

    static JSONObject jo(Object... kv) {
        JSONObject o = new JSONObject();
        try { for (int i = 0; i + 1 < kv.length; i += 2) o.put((String) kv[i], kv[i + 1]); } catch (Exception ignored) { }
        return o;
    }

    /**
     * A path for a content address that reads the file where it is, with no copy (a multi-GB archive or comic book):
     * /proc/self/fd/N of an open descriptor, when the file can be opened again by that path and read at any place.
     * keep[0] gets the descriptor, to close once done; null when that isn't possible (then copy the file).
     */
    static java.io.File inPlace(Context c, Uri u, android.os.ParcelFileDescriptor[] keep) {
        android.os.ParcelFileDescriptor p = null;
        try {
            p = c.getContentResolver().openFileDescriptor(u, "r");
            if (p == null || p.getStatSize() <= 0) throw new java.io.IOException("not a file"); // a pipe or a stream
            java.io.File f = new java.io.File("/proc/self/fd/" + p.getFd());
            try (java.io.RandomAccessFile r = new java.io.RandomAccessFile(f, "r")) { r.seek(r.length() - 1); r.read(); }
            keep[0] = p;
            return f;
        } catch (Exception e) {
            if (p != null) try { p.close(); } catch (java.io.IOException ignored) { }
            return null;
        }
    }
    /**
     * A stream that writes a document from its start. Once done() has told that everything was written, closing cuts
     * the document off where the writing ended: what a longer file held before doesn't stay behind the new contents
     * (a document opened with "w" "may or may not" be emptied first, Android's documentation says).
     * chosen: the document was picked in the system's save screen for this (saveAs; else it is the document that is
     * open: out). If writing a chosen document fails after it began, it is removed (it is incomplete); if nothing was
     * written, only if it is empty (the file that screen made): a file that was there before is left as it was.
     */
    static class Out extends java.io.OutputStream {
        private final java.io.OutputStream o; private final android.content.ContentResolver r; private final Uri u; private final boolean chosen;
        private long n; private boolean begun, ok, closed;
        Out(java.io.OutputStream o, android.content.ContentResolver r, Uri u, boolean chosen) { this.o = o; this.r = r; this.u = u; this.chosen = chosen; }
        @Override public void write(int b) throws java.io.IOException { begun = true; o.write(b); n++; }
        @Override public void write(byte[] b, int off, int len) throws java.io.IOException { if (len > 0) begun = true; o.write(b, off, len); n += len; }
        @Override public void flush() throws java.io.IOException { o.flush(); }
        /** Everything was written. */
        void done() { ok = true; }
        @Override public void close() throws java.io.IOException {
            if (closed) return;
            closed = true;
            java.io.IOException bad = null;
            try { o.flush(); if (ok) cut(); } catch (java.io.IOException e) { bad = e; }
            try { o.close(); } catch (java.io.IOException e) { if (bad == null) bad = e; }
            if ((bad != null || !ok) && chosen) remove(begun);
            if (bad != null) throw bad;
        }
        /**
         * The file ends where the writing did. (A pipe has no length to look at: it holds what was written and no more.)
         * A file that is longer and can't be shortened still has its old end: the save has failed, and says so.
         */
        private void cut() throws java.io.IOException {
            if (!(o instanceof java.io.FileOutputStream)) return;
            java.nio.channels.FileChannel c; long size;
            try { c = ((java.io.FileOutputStream) o).getChannel(); if (c.position() != n) return; size = c.size(); }
            catch (java.io.IOException | RuntimeException e) { return; }
            if (size > n) try { c.truncate(n); } catch (java.io.IOException | RuntimeException e) { throw new java.io.IOException("the file's old end could not be removed"); }
        }
        /** After a failed save: a document that holds part of the new contents goes; one not written to, only if it is empty. */
        void remove(boolean partly) {
            if (!partly) { dropEmpty(r, u); return; }
            try { android.provider.DocumentsContract.deleteDocument(r, u); } catch (Exception ignored) { }
        }
    }
    /** Why something failed, in words: an error's message, or its name when it has none. */
    static String why(Throwable e) { return e.getMessage() != null ? e.getMessage() : e.toString(); }
    /**
     * A stream that replaces the contents of the document that is open with what the app holds ready (a text, a
     * finished file): opened to be emptied first ("wt"; an app that doesn't know that mode gets "w"), and cut off where
     * the writing ended (see Out). Nothing reads the document meanwhile.
     */
    static Out out(android.content.ContentResolver r, Uri u) throws java.io.IOException {
        java.io.OutputStream o = null;
        try { o = r.openOutputStream(u, "wt"); } catch (java.io.FileNotFoundException | RuntimeException e) { /* tried below */ }
        if (o == null) o = r.openOutputStream(u, "w");
        if (o == null) throw new java.io.IOException("the file could not be written");
        return new Out(o, r, u, false);
    }
    /**
     * A stream that writes a document the person picked in the system's save screen (see Out). Not emptied first
     * (plain "w"): it may be the very file this save reads from, which would be lost; and a save that fails before it
     * writes anything leaves a file that was there before as it was. What a save that failed later leaves is removed.
     */
    static Out saveAs(android.content.ContentResolver r, Uri u) throws java.io.IOException {
        java.io.OutputStream o = r.openOutputStream(u, "w");
        if (o == null) throw new java.io.IOException("the file could not be written");
        return new Out(o, r, u, true);
    }
    /**
     * After a save that failed before anything was written into the document picked for it: the empty file the
     * system's save screen made is removed. A file that was there before (picked to be replaced) stays, whole.
     */
    static void dropEmpty(android.content.ContentResolver r, Uri u) {
        try { if (empty(r, u)) android.provider.DocumentsContract.deleteDocument(r, u); } catch (Exception ignored) { }
    }
    /** Whether the document holds nothing. (One that can't be read is not taken for empty.) */
    static boolean empty(android.content.ContentResolver r, Uri u) {
        try (java.io.InputStream in = r.openInputStream(u)) { return in != null && in.read() < 0; } catch (Exception e) { return false; }
    }
    /**
     * Whether the document at out is the very file at a, as far as can be told: the same address, or a file of the
     * same number, size and time (src: that file, open; without it, a is opened to look). A file that is read while
     * a save writes over it would be read wrong, and a PDF would change under the pages shown; a file copied onto
     * itself has nothing to gain and, with an app that empties a file before it is written, everything to lose.
     */
    static boolean sameFile(Context c, Uri a, android.os.ParcelFileDescriptor src, Uri out) {
        if (out.equals(a)) return true;
        if (a == null && src == null) return false;
        android.os.ParcelFileDescriptor mine = null;
        try (android.os.ParcelFileDescriptor p = c.getContentResolver().openFileDescriptor(out, "r")) {
            if (p == null) return false;
            if (src == null) src = mine = c.getContentResolver().openFileDescriptor(a, "r");
            if (src == null) return false;
            android.system.StructStat x = android.system.Os.fstat(src.getFileDescriptor()), y = android.system.Os.fstat(p.getFileDescriptor());
            return x.st_size > 0 && x.st_ino == y.st_ino && x.st_size == y.st_size && x.st_mtime == y.st_mtime;
        } catch (Exception e) { return false; }
        finally { if (mine != null) try { mine.close(); } catch (java.io.IOException ignored) { } }
    }
    /** What access tells of a file: it can be opened again later (it goes into Recent); it can be saved in place. */
    static final int LASTING = 1, WRITE = 2;
    /**
     * What this app may do with the file at u, which the intent in opened: a file of the built-in browser as its folder
     * allows; one from another app as that app allows (kept for later when it can be), or as the folder picked in the
     * file browser it is in does. A file unpacked from an archive or an e-mail (temp) is a copy that goes: neither.
     */
    static int access(Activity a, android.content.Intent in, Uri u) {
        final int rd = android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION, wr = android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
        if (in.getBooleanExtra("temp", false)) return 0;
        if ("file".equals(u.getScheme())) return LASTING | (u.getPath() != null && new java.io.File(u.getPath()).canWrite() ? WRITE : 0);
        int r = (in.getFlags() & wr) != 0 ? WRITE : 0;
        for (int f : new int[]{rd | wr, rd}) try { a.getContentResolver().takePersistableUriPermission(u, f); return r | LASTING | (f != rd ? WRITE : 0); } catch (Exception ignored) { }
        for (android.content.UriPermission p : a.getContentResolver().getPersistedUriPermissions())
            if (p.isReadPermission() && (u.equals(p.getUri()) || u.toString().startsWith(p.getUri() + "/document/"))) r |= LASTING | (p.isWritePermission() ? WRITE : 0);
        return r;
    }
    /** The flags that hand the file at u on to another screen of this app, with the right to save it if this one has it. */
    static int grants(Uri u, boolean writable) {
        return android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION | (writable && "content".equals(u.getScheme()) ? android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION : 0);
    }
    /**
     * The file's size and date, as its app tells them ("" when there is no file): what was read from it, and changes
     * typed but not saved, belong to the file as it was then. (An app that doesn't tell a date: the size alone.)
     */
    static String stamp(Context c, Uri u) {
        if (u == null) return "";
        if ("file".equals(u.getScheme())) { java.io.File f = new java.io.File(String.valueOf(u.getPath())); return f.length() + ":" + f.lastModified(); }
        String date = android.provider.DocumentsContract.Document.COLUMN_LAST_MODIFIED;
        for (String[] want : new String[][]{{OpenableColumns.SIZE, date}, {OpenableColumns.SIZE}}) // an app may not know the date
            try (Cursor q = c.getContentResolver().query(u, want, null, null, null)) {
                if (q == null || !q.moveToFirst()) continue;
                int si = q.getColumnIndex(OpenableColumns.SIZE), di = q.getColumnIndex(date);
                return (si >= 0 && !q.isNull(si) ? q.getLong(si) : -1) + ":" + (di >= 0 && !q.isNull(di) ? q.getLong(di) : 0);
            } catch (Exception ignored) { }
        return "-1:0";
    }
    /**
     * in's bytes into the document at u: the one that is open (own), or one picked in the system's save screen. The
     * open file on storage is written beside itself, then takes its own place, so it is whole at every moment; one of
     * another app is written over (see out).
     */
    static void put(Context c, java.io.InputStream in, Uri u, boolean own) throws java.io.IOException {
        if (own && "file".equals(u.getScheme()) && u.getPath() != null) {
            java.io.File dst = new java.io.File(u.getPath()), next = new java.io.File(dst.getParentFile(), "." + dst.getName() + ".saving");
            java.io.FileOutputStream o = null;
            try { o = new java.io.FileOutputStream(next); } catch (java.io.IOException e) { /* no new file may be made in that folder: written over, below */ }
            if (o != null) {
                try { try { in.transferTo(o); o.getFD().sync(); } finally { o.close(); } } // on the storage itself before it takes the original's place
                catch (java.io.IOException | RuntimeException e) { next.delete(); throw e; }
                if (!next.renameTo(dst)) { next.delete(); throw new java.io.IOException("the file could not be replaced"); }
                return;
            }
        }
        try (Out o = own ? out(c.getContentResolver(), u) : saveAs(c.getContentResolver(), u)) { in.transferTo(o); o.done(); }
    }
    /** A file of the app's own (notes, places...) with new contents: whole at every moment, also if the app is stopped while it is written. */
    static boolean write(java.io.File f, byte[] data) {
        java.io.File t = new java.io.File(f.getPath() + ".new");
        try (java.io.FileOutputStream o = new java.io.FileOutputStream(t)) { o.write(data); } catch (java.io.IOException e) { t.delete(); return false; }
        if (t.renameTo(f)) return true;
        t.delete(); return false;
    }
    /** The picture at u, upright (as its EXIF data says, mirrored ones too), its longer side at most most pixels; a damaged one as far as it can be read. */
    static android.graphics.Bitmap picture(Context c, Uri u, int most) throws java.io.IOException {
        android.graphics.Bitmap b = android.graphics.ImageDecoder.decodeBitmap(android.graphics.ImageDecoder.createSource(c.getContentResolver(), u), (d, info, x) -> {
            d.setAllocator(android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE); d.setOnPartialImageListener(e -> true);
            int w = info.getSize().getWidth(), h = info.getSize().getHeight(), l = Math.max(w, h);
            if (l > most) d.setTargetSize(Math.max(1, (int) ((long) w * most / l)), Math.max(1, (int) ((long) h * most / l)));
        });
        if (b.getConfig() == android.graphics.Bitmap.Config.ARGB_8888) return b;
        android.graphics.Bitmap r = b.copy(android.graphics.Bitmap.Config.ARGB_8888, false); b.recycle(); // (more than 8 bits a colour: no file made here keeps them)
        return r;
    }
    private static final java.util.Set<String> TEMPS = new java.util.HashSet<>();
    /**
     * A new file in the cache for something the app works on (a copy of a document another app only streams, a save
     * being made): each use its own. Those left behind when the app was stopped go when the next one is made.
     */
    static java.io.File temp(Context c, String end) throws java.io.IOException { return temp(c.getCacheDir(), end); }
    static java.io.File temp(java.io.File cache, String end) throws java.io.IOException {
        synchronized (TEMPS) {
            java.io.File dir = new java.io.File(cache, "work");
            if (!dir.isDirectory()) { // the first time: what earlier versions left in places of their own goes too
                for (String n : new String[]{"streamed", "slides"}) ArchiveActivity.delete(new java.io.File(cache, n));
                java.io.File[] l = cache.listFiles((d, n) -> n.matches("(base|save|merge|edit).*\\.(pdf|docx)|save-[0-9a-f]+"));
                if (l != null) for (java.io.File f : l) f.delete();
                if (!dir.mkdirs() && !dir.isDirectory()) throw new java.io.IOException("no space left");
            }
            java.io.File[] old = dir.listFiles(); if (old != null) for (java.io.File f : old) if (!TEMPS.contains(f.getName())) f.delete();
            java.io.File f = java.io.File.createTempFile("work", end, dir); // (Java wants 3 letters or more)
            TEMPS.add(f.getName());
            return f;
        }
    }
    /** A file of temp's that a screen started again goes on with. */
    static void keep(java.io.File f) { synchronized (TEMPS) { TEMPS.add(f.getName()); } }
    static String name(Context c, Uri u) {
        try (Cursor q = c.getContentResolver().query(u, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (q != null && q.moveToFirst() && q.getString(0) != null) return q.getString(0);
        } catch (Exception ignored) { }
        String s = u.getLastPathSegment();
        return s == null ? "Document" : s;
    }

    static JSONArray recents(Context c) {
        try { return new JSONArray(prefs(c).getString("rec", "[]")); } catch (Exception e) { return new JSONArray(); }
    }
    static void saveRecents(Context c, JSONArray a) { prefs(c).edit().putString("rec", a.toString()).apply(); }
    static void addRecent(Context c, Uri u, String name, String kind, String progress) {
        JSONArray old = recents(c), now = new JSONArray(); String key = u.toString(), prev = "";
        for (int i = 0; i < old.length(); i++) { JSONArray e = old.optJSONArray(i); if (e != null && key.equals(e.optString(0))) prev = e.optString(3, ""); }
        now.put(new JSONArray().put(key).put(name).put(kind).put(progress != null ? progress : prev).put(System.currentTimeMillis()));
        for (int i = 0; i < old.length() && now.length() < 40; i++) {
            JSONArray e = old.optJSONArray(i);
            if (e != null && !key.equals(e.optString(0))) now.put(e);
        }
        saveRecents(c, now);
    }
    /** Launcher long-press shortcut: "Continue: <last document>". */
    static void shortcut(Context c, Uri u, String name) {
        try {
            c.getSystemService(ShortcutManager.class).setDynamicShortcuts(Collections.singletonList(new ShortcutInfo.Builder(c, "continue")
                    .setShortLabel(name.length() > 24 ? name.substring(0, 23) + "…" : name).setLongLabel("Continue: " + name)
                    .setIcon(Icon.createWithResource(c, R.mipmap.ic_launcher)).setIntent(new Intent(Intent.ACTION_VIEW, u, c, ViewerActivity.class)).build()));
        } catch (Exception ignored) { }
    }
}
