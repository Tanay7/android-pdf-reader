package io.github.tanay7.reader;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.provider.DocumentsContract;
import android.provider.OpenableColumns;
import android.text.InputType;
import android.text.SpannableStringBuilder;
import android.text.TextUtils;
import android.text.format.Formatter;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.textclassifier.TextClassifier;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.window.OnBackInvokedDispatcher;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.IntConsumer;
import java.util.function.LongConsumer;
import java.util.zip.ZipFile;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Spreadsheets as a grid: Excel (.xlsx, .xlsm, .xltx, .xltm, .xls, .xlt), OpenDocument (.ods, .ots, .fods, .sxc) and
 * CSV/TSV files. A workbook's sheets are written into cell files in the cache, in pieces; a CSV file is read where it
 * is. Rows are counted in the background and read a block at a time as they come into view, so a sheet of any length
 * opens at once. Tabs at the bottom switch sheets; the bar at the top shows the chosen cell's value. Tap the chosen
 * cell (or the bar) to change it, in all but old .xls and .sxc files: changes show at once, marked, until Save writes
 * them into the file (SheetSave). What is written is read back and checked before it replaces the file.
 */
public class SheetActivity extends Activity implements SheetView.Host {
    /** The file types this screen shows (ViewerActivity sends them here, except with "astext": "View as text"). */
    static final Set<String> TYPES = Set.of("xlsx", "xlsm", "xltx", "xltm", "xls", "xlt", "ods", "ots", "fods", "sxc", "csv", "tsv");
    static final int FIND = 1, NEXT = 2, PREV = 3, RESULTS = 4, STOP = 5, GOTO = 6, SHEETS = 7, BIGGER = 8, SMALLER = 9, FREEZE = 10, TEXT = 11, SAVEAS = 12,
            THEME = 13, ABOUT = 14, EDIT = 15, SAVE = 16, UNDO = 17, REDO = 18, DISCARD = 19, RQ_SAVEAS = 1, MAXHITS = 500;
    /** Why a cell can't be changed here, by the reason Sheets keeps for it. */
    static final Map<String, String> WHY = Map.of(
            "shared", "This cell's formula was filled into other cells, which share it. Change it in Excel or LibreOffice.",
            "array", "This cell is part of an array formula. Change it in Excel or LibreOffice.",
            "table", "This is a table's header or totals row: the table's column names come from it. Change it in Excel or LibreOffice.",
            "pivot", "This cell is part of a pivot table, which Excel or LibreOffice fills in.",
            "merged", "This cell is hidden under a merged cell. Change the merged cell itself (its first cell).",
            "protected", "This sheet is protected.",
            "order", "This sheet's rows or cells are stored out of order, so it can't be changed here.");

    Uri uri; String name, ext, query, busy, count; int[] th, want; boolean inRecents, restored, writable, saving, leaving;
    volatile String kind = "", utf16, base = ""; // what the file is (set while it is read, in the background); a UTF-16 CSV file's byte order; base: the file's size and date when it was read (see stamp)
    Uri saveTo; // where Save as goes, picked in the system's screen, once the file is read (the app had been stopped meanwhile)
    File rescue; // the whole file with its changes, kept when writing it over the original failed part-way
    File work, src, side; int gen; final ParcelFileDescriptor[] held = {null}; // work: the sheets' cell files ("v" + gen); src and held: the file read in place
    final List<Sheets.Sheet> sheets = new ArrayList<>(); int cur = -1;
    Sheets.Table table; SheetView grid; TextView bar, msg; LinearLayout tabs; HorizontalScrollView tabBar;
    final HashMap<Integer, TreeMap<Long, String>> edits = new HashMap<>(); // changes not yet saved, by sheet, by SheetSave.key
    final HashMap<Integer, ArrayDeque<Object[]>> undo = new HashMap<>(), redo = new HashMap<>(); // by sheet: {key, before (null: unchanged), after}
    final List<int[]> locks = new ArrayList<>(); final List<String> why = new ArrayList<>(); // the shown sheet's cells that can't be changed
    volatile int job; volatile boolean closed, left, written; // a newer search, another sheet, or leaving stops a running search; left: the screen is gone for good; written: a save has put the changes in the file (they are no longer kept as not saved)
    /** One file read or written at a time: a screen restarted (a theme change) waits for the old one to stop. */
    static final Object WRITING = new Object();
    /** The folders (in the cache) of the screens that are open: each has its own, so two windows can show one file; any other folder there is left over, and removed. */
    static final Set<String> LIVE = java.util.concurrent.ConcurrentHashMap.newKeySet();

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Intent in = getIntent();
        uri = in.getData();
        if (uri == null && Intent.ACTION_SEND.equals(in.getAction())) uri = in.getParcelableExtra(Intent.EXTRA_STREAM, Uri.class);
        if (uri == null) { finish(); return; }
        File all = new File(getCacheDir(), "sheets");
        String kept = b == null ? null : b.getString("work"); // after a theme change: the folder of the sheets written before
        restored = kept != null && kept.matches("[0-9a-f-]+") && new File(all, kept).isDirectory();
        work = new File(all, restored ? kept : Integer.toHexString(uri.toString().hashCode()) + "-" + Long.toHexString(System.nanoTime()));
        LIVE.add(work.getName());
        name = Ui.name(this, uri); ext = ViewerActivity.ext(this, uri, name);
        setTitle(name);
        if (getActionBar() != null) getActionBar().setDisplayHomeAsUpEnabled(true);
        getOnBackInvokedDispatcher().registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::leave);
        th = Ui.colors(this);
        writable = (in.getFlags() & Intent.FLAG_GRANT_WRITE_URI_PERMISSION) != 0;
        if ("file".equals(uri.getScheme())) { inRecents = true; writable = new File(uri.getPath()).canWrite(); } // from the built-in browser
        else for (int f : new int[]{Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION, Intent.FLAG_GRANT_READ_URI_PERMISSION})
            try { getContentResolver().takePersistableUriPermission(uri, f); inRecents = true; writable |= f != Intent.FLAG_GRANT_READ_URI_PERMISSION; break; } catch (Exception ignored) { }
        if (!inRecents && "content".equals(uri.getScheme())) // kept by the document viewer, or in a folder picked in the file browser
            for (android.content.UriPermission p : getContentResolver().getPersistedUriPermissions())
                if (p.isReadPermission() && (uri.equals(p.getUri()) || uri.toString().startsWith(p.getUri().toString() + "/document/"))) { inRecents = true; writable |= p.isWritePermission(); }
        if (in.getBooleanExtra("temp", false)) { inRecents = false; writable = false; } // unpacked from an archive or an e-mail: Save as only
        if (inRecents) Ui.addRecent(this, uri, name, MainActivity.kind(name), null);
        if (Ui.prefs(this).getBoolean("awake", true)) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        side = new File(getFilesDir(), Integer.toHexString((uri + "#grid").hashCode()) + ".json"); // the sheet, cell, zoom... last shown; changes not saved

        int p = Ui.dp(this, 12), MP = ViewGroup.LayoutParams.MATCH_PARENT, WC = ViewGroup.LayoutParams.WRAP_CONTENT;
        LinearLayout root = new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL);
        bar = new TextView(this); bar.setTextColor(th[2]); bar.setTextSize(15); bar.setMaxLines(3); bar.setEllipsize(TextUtils.TruncateAt.END);
        bar.setPadding(p, p / 2, p, p / 2); bar.setMinHeight(Ui.dp(this, 40)); bar.setGravity(Gravity.CENTER_VERTICAL); bar.setBackgroundColor(th[0]);
        bar.setOnClickListener(v -> edit()); bar.setOnLongClickListener(v -> { copyCell(); return true; });
        root.addView(bar, new LinearLayout.LayoutParams(MP, WC));
        FrameLayout box = new FrameLayout(this);
        grid = new SheetView(this); grid.host = this;
        box.addView(grid, new FrameLayout.LayoutParams(MP, MP));
        msg = new TextView(this); status("Opening…"); msg.setTextColor(th[2]); msg.setTextSize(16); msg.setGravity(Gravity.CENTER); msg.setBackgroundColor(th[1]);
        box.addView(msg, new FrameLayout.LayoutParams(MP, MP));
        root.addView(box, new LinearLayout.LayoutParams(MP, 0, 1));
        tabs = new LinearLayout(this); tabs.setPadding(p / 2, p / 3, p / 2, p / 3);
        tabBar = new HorizontalScrollView(this); tabBar.setHorizontalScrollBarEnabled(false); tabBar.setBackgroundColor(th[0]); tabBar.setVisibility(View.GONE);
        tabBar.addView(tabs);
        root.addView(tabBar, new LinearLayout.LayoutParams(MP, WC));
        Ui.content(this, root);
        grid.requestFocus(); // arrow keys, Page Up/Down, Home and End on a keyboard
        new Thread(this::load, "sheets").start();
    }

    // ---------- reading the file ----------
    /** Reads the file into sheets (in the background), then shows the one last looked at. */
    void load() {
        List<Sheets.Sheet> l = null; String err = null; boolean text = false;
        synchronized (WRITING) { try {
            if (closed) return;
            File[] others = work.getParentFile().listFiles(); // folders of screens that are gone (the app was stopped with one open)
            if (others != null) for (File d : others) if (!LIVE.contains(d.getName())) ArchiveActivity.delete(d);
            base = stamp(); // before it is read: a file changed meanwhile is told apart later
            try (InputStream in = getContentResolver().openInputStream(uri)) {
                if (in == null) throw new IOException("unreadable file");
                kind = Docs.kind(new BufferedInputStream(in, 1 << 16), ext);
            }
            if (restored && !csvKind()) l = reuse();
            if (l == null) {
                ArchiveActivity.delete(work);
                if (!work.mkdirs() && !work.isDirectory()) throw new IOException("there is no room for it in the cache");
                gen = 0;
                if (kind.equals("ole")) {
                    Map<String, byte[]> st = Docs.cfb(PdfView.read(local()));
                    if (st.containsKey("Workbook") || st.containsKey("Book") || st.containsKey("EncryptedPackage")) l = Sheets.xls(st, dir(gen));
                    else text = true; // a Word or PowerPoint file under a workbook's name
                } else if (csvKind()) l = List.of(csv(0));
                else if ((l = read(local(), dir(gen), reading())) == null) text = true; // an HTML table, a Word file... under a spreadsheet's name: the document viewer reads those
                if (l != null && !l.get(0).csv) keepList(l);
            }
        } catch (java.io.UncheckedIOException e) { err = e.getCause().getMessage(); } // a damaged part of an old Office file
        catch (IllegalArgumentException e) { err = "the file is damaged"; } // e.g. a ZIP entry name that isn't valid UTF-8
        catch (Exception | OutOfMemoryError e) { err = e.getMessage(); } }
        List<Sheets.Sheet> got = l; String e0 = err; boolean asText = text;
        runOnUiThread(() -> {
            if (Ui.gone(this)) return;
            if (asText) { asText(); return; }
            if (got == null) { Ui.toast(this, "Can't open: " + (e0 != null ? e0 : "unreadable file")); finish(); return; }
            sheets.addAll(got);
            showTabs();
            JSONObject o = readSide();
            int s = o == null ? 0 : Math.max(0, Math.min(sheets.size() - 1, o.optInt("sheet")));
            if (o != null) { grid.zoom = (float) Math.max(.3, Math.min(4, o.optDouble("zoom", 1))); grid.freezeTop = o.optBoolean("freeze", sheets.get(0).csv); }
            else grid.freezeTop = sheets.get(0).csv; // a CSV file's first row is almost always its column names
            if (o != null) restoreEdits(o);
            showSheet(s, o == null ? 0 : o.optInt("row"), o == null ? 0 : o.optInt("col"));
            Uri to = saveTo; saveTo = null;
            if (to != null && !Ui.gone(this)) saveAs(to);
        });
    }
    boolean csvKind() { return kind.equals("csv") || kind.equals("tsv") || kind.equals("txt"); } // "txt": an old Excel name on text (web sites export tab-separated text so)
    /** Whether this kind of file can be changed here: not old Excel (.xls) nor old OpenOffice (.sxc) files. */
    boolean canEdit() { return kind.equals("xlsx") || kind.equals("ods") && !ext.equals("sxc") || kind.equals("fodf") || csvKind(); }
    File dir(int g) throws IOException { File d = new File(work, "v" + g); if (!d.mkdirs() && !d.isDirectory()) throw new IOException("there is no room for it in the cache"); return d; }
    /** A workbook (of this file's kind) read into sheets in dir; null if it isn't one read so. */
    List<Sheets.Sheet> read(File f, File dir, LongConsumer progress) throws IOException {
        switch (kind) {
            case "xlsx": try (ZipFile z = new ZipFile(f)) { return Sheets.xlsx(z, dir, progress); }
            case "ods": try (ZipFile z = new ZipFile(f)) { return Sheets.ods(z, dir, progress); }
            case "fodf": try (Reader r = new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8)) { return Sheets.ods(r, dir, progress); }
            default: return null;
        }
    }
    /** Progress while the file is read, in the middle of the screen; leaving stops it. */
    LongConsumer reading() {
        long[] last = {0};
        return n -> {
            if (closed) throw new java.util.concurrent.CancellationException(); // left: stop writing
            long now = SystemClock.uptimeMillis();
            if (now - last[0] > 250) { last[0] = now; say("Reading… " + Formatter.formatShortFileSize(this, n)); }
        };
    }
    /** The file to read: its own path, an open descriptor's (read in place), or a copy in the cache when another app only streams it. */
    File local() throws IOException { return local(gen); }
    File local(int g) throws IOException {
        if (src != null) return src;
        if ("file".equals(uri.getScheme()) && uri.getPath() != null) return src = new File(uri.getPath());
        File f = Ui.inPlace(this, uri, held);
        if (f != null) return src = f;
        File out = new File(work, "source-" + g); long n = 0, last = 0; // a new name after each save: the grid may still read the last one
        try (InputStream in = getContentResolver().openInputStream(uri); OutputStream o = new FileOutputStream(out)) {
            if (in == null) throw new IOException("unreadable file");
            byte[] buf = new byte[1 << 20];
            for (int k; (k = in.read(buf)) > 0; ) {
                o.write(buf, 0, k); n += k;
                if (closed) throw new IOException("closed");
                long now = SystemClock.uptimeMillis();
                if (now - last > 250) { last = now; say("Copying… " + Formatter.formatShortFileSize(this, n)); }
            }
        }
        return src = out;
    }
    /** A CSV or TSV file, read where it is (UTF-16 text: a UTF-8 copy first); its separator from its first lines (.tsv: tabs). */
    Sheets.Sheet csv(int g) throws IOException {
        File f = local(g);
        byte[] h = head(f);
        utf16 = null;
        if (h.length >= 2 && ((h[0] & 255) == 0xFF && (h[1] & 255) == 0xFE || (h[0] & 255) == 0xFE && (h[1] & 255) == 0xFF)) {
            utf16 = (h[0] & 255) == 0xFF ? "UTF-16LE" : "UTF-16BE"; // saved back so
            File out = new File(work, "utf8-" + g + ".csv"); long n = 0, last = 0;
            try (Reader r = new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_16); // reads the byte order mark, and drops it
                 Writer w = new BufferedWriter(new OutputStreamWriter(new FileOutputStream(out), StandardCharsets.UTF_8), 1 << 16)) {
                char[] buf = new char[1 << 16];
                for (int k; (k = r.read(buf)) > 0; ) {
                    w.write(buf, 0, k); n += 2L * k;
                    if (closed) throw new IOException("closed");
                    long now = SystemClock.uptimeMillis();
                    if (now - last > 250) { last = now; say("Converting… " + Formatter.formatShortFileSize(this, n)); }
                }
            }
            f = out; h = head(f);
        }
        return new Sheets.Sheet(name, f, true, kind.equals("tsv") ? '\t' : Sheets.separator(h, h.length));
    }
    static byte[] head(File f) throws IOException { try (InputStream in = new FileInputStream(f)) { return in.readNBytes(1 << 16); } }
    /** Remembers the sheets written, so a restart of this screen (a theme change) shows them again without reading the file. */
    void keepList(List<Sheets.Sheet> l) throws IOException {
        StringBuilder s = new StringBuilder(base).append('\n'); // the file they were read from, as it was then
        for (Sheets.Sheet x : l) s.append(Sheets.esc(x.name)).append('\t').append(work.toPath().relativize(x.file.toPath())).append('\t').append(x.part == null ? "" : Sheets.esc(x.part)).append('\n');
        Files.write(new File(work, "list").toPath(), s.toString().getBytes(StandardCharsets.UTF_8));
    }
    List<Sheets.Sheet> reuse() {
        try {
            List<Sheets.Sheet> l = new ArrayList<>();
            List<String> lines = Files.readAllLines(new File(work, "list").toPath(), StandardCharsets.UTF_8);
            if (lines.isEmpty() || !lines.get(0).equals(base)) return null; // the file has changed since: read it again
            for (String line : lines.subList(1, lines.size())) {
                String[] p = line.split("\t", -1);
                if (p.length != 3) return null;
                File f = new File(work, p[1]);
                if (!f.isFile()) return null;
                gen = Math.max(gen, Integer.parseInt(p[1].replaceAll("^v(\\d+)/.*", "$1")));
                l.add(new Sheets.Sheet(Sheets.unesc(p[0]), f, false, '\t', p[2].isEmpty() ? null : Sheets.unesc(p[2])));
            }
            return l.isEmpty() ? null : l;
        } catch (IOException | RuntimeException e) { return null; }
    }
    /** Progress while the file is read (in the middle of the screen) or saved (under the title). */
    void say(String m) { runOnUiThread(() -> { if (table == null) status(m); else if (saving) busy(m); }); }
    /** Progress while the file is saved or checked, at most 4 times a second; leaving for good stops the work. */
    LongConsumer working(String what) {
        long[] last = {0};
        return n -> {
            if (closed) throw new java.util.concurrent.CancellationException();
            long now = SystemClock.uptimeMillis();
            if (now - last[0] > 250) { last[0] = now; say(what + Formatter.formatShortFileSize(this, n)); }
        };
    }
    /** What the middle of the screen says while there is nothing to show. */
    void status(String m) { msg.setText(m); }

    // ---------- sheets ----------
    void showTabs() {
        tabs.removeAllViews();
        int p = Ui.dp(this, 12);
        for (int i = 0; i < sheets.size(); i++) {
            TextView t = new TextView(this); int k = i;
            t.setText(sheets.get(i).name); t.setTextSize(14); t.setSingleLine(); t.setMaxWidth(Ui.dp(this, 220)); t.setEllipsize(TextUtils.TruncateAt.END);
            t.setPadding(p, p / 2, p, p / 2);
            t.setOnClickListener(v -> { if (k != cur) showSheet(k, 0, 0); });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.setMarginEnd(Ui.dp(this, 4));
            tabs.addView(t, lp);
        }
        tabBar.setVisibility(sheets.size() > 1 ? View.VISIBLE : View.GONE);
    }
    void markTab() {
        for (int i = 0; i < tabs.getChildCount(); i++) {
            TextView t = (TextView) tabs.getChildAt(i); boolean on = i == cur;
            t.setTextColor(on ? th[2] : th[2] & 0xFFFFFF | 0xA0000000);
            t.setTypeface(null, on ? Typeface.BOLD : Typeface.NORMAL);
            t.setBackground(on ? Ui.round(th[3] & 0xFFFFFF | 0x33000000, Ui.dp(this, 16)) : null);
        }
        View v = cur >= 0 && cur < tabs.getChildCount() ? tabs.getChildAt(cur) : null;
        if (v != null) tabBar.post(() -> tabBar.smoothScrollTo(Math.max(0, v.getLeft() - Ui.dp(this, 24)), 0));
    }
    /** Shows sheet i, going to row r, column c once that row is counted. */
    void showSheet(int i, int r, int c) {
        Sheets.Sheet s = sheets.get(i);
        Sheets.Table t;
        try { t = Sheets.Table.open(s); }
        catch (IOException | RuntimeException e) { Ui.toast(this, "Can't open " + s.name + ": " + e.getMessage()); if (table == null) finish(); return; }
        job++; busy = null;
        if (table != null) table.close(); // stops counting its rows
        table = t; cur = i; want = r > 0 || c > 0 ? new int[]{r, c} : null;
        locks.clear(); why.clear();
        if (!s.csv) locks.addAll(Sheets.locks(s.file, why));
        grid.ed = edits.computeIfAbsent(i, x -> new TreeMap<>()); grid.edCols = edCols(grid.ed);
        grid.editable = canEdit() && !sheetLocked();
        grid.set(t);
        status("Reading…"); msg.setVisibility(View.VISIBLE);
        count = "Counting rows…"; subtitle();
        markTab(); showBar(); invalidateOptionsMenu();
        new Thread(() -> t.index(() -> runOnUiThread(() -> counted(t))), "rows").start();
    }
    /** More rows are counted (every 200 ms while it reads, and once at the end). */
    void counted(Sheets.Table t) {
        if (t != table || Ui.gone(this)) return;
        grid.refresh();
        int rows = t.rows();
        if (rows > 0 || !grid.ed.isEmpty() || t.done && grid.editable) msg.setVisibility(View.GONE); // an empty sheet that can be changed: its grid
        else if (t.done) status("This sheet is empty.");
        if (want != null && rows > 0 && (want[0] < rows || t.done)) { grid.choose(want[0], want[1], true); want = null; }
        else showBar();
        count = t.done ? String.format(Locale.getDefault(), "%,d %s · %,d %s", rows, rows == 1 ? "row" : "rows", t.cols(), t.cols() == 1 ? "column" : "columns")
                : String.format(Locale.getDefault(), "Counting rows… %,d", rows);
        subtitle();
    }
    void subtitle() {
        if (getActionBar() == null) return;
        int n = changes();
        getActionBar().setSubtitle(busy != null ? busy : n == 0 ? count : count + String.format(Locale.getDefault(), " · %,d %s not saved", n, n == 1 ? "change" : "changes"));
    }
    /** A background search or save started (s), progressed, or ended (null). */
    void busy(String s) { boolean was = busy != null; busy = s; subtitle(); if (was != (s != null)) invalidateOptionsMenu(); }

    // ---------- cells ----------
    @Override public void chosen(int r, int c) { showBar(); }
    @Override public void open(int r, int c) { edit(); }
    @Override public void copy(int r, int c) { copyCell(); }
    String address() { return Sheets.colName(grid.selC) + (grid.selR + 1); }
    String value() { return table == null ? "" : grid.cell(grid.selR, grid.selC); }
    /** The chosen cell in the bar at the top: its address, then its value. */
    void showBar() {
        if (table == null) return;
        SpannableStringBuilder s = new SpannableStringBuilder();
        Ui.span(s, address(), new StyleSpan(Typeface.BOLD), new ForegroundColorSpan(th[3]));
        String v = value();
        s.append("   ").append(cut(v, 2000)); // three lines show; tap for the rest
        bar.setText(s);
    }
    /** All of the chosen cell's value, to read or select; note: why it can't be changed here. */
    void showValue(String note) {
        if (table == null) return;
        String v = value();
        TextView t = new TextView(this);
        t.setTextClassifier(TextClassifier.NO_OP); // see ViewerActivity.TextPane
        int max = 200_000; // more would take long to lay out; Copy copies all of it
        t.setText(v.isEmpty() ? "This cell is empty." : v.length() > max ? cut(v, max) + "…\n\n(the first " + max + " characters of " + v.length() + ")" : v);
        t.setTextIsSelectable(!v.isEmpty()); t.setTextSize(16);
        int p = Ui.dp(this, 22); t.setPadding(p, Ui.dp(this, 8), p, Ui.dp(this, 8));
        ScrollView sv = new ScrollView(this); sv.addView(t);
        AlertDialog.Builder d = new AlertDialog.Builder(this).setTitle(address()).setView(sv).setNegativeButton("Close", null);
        if (note != null) d.setMessage(note);
        if (!v.isEmpty()) d.setPositiveButton("Copy", (x, w) -> clip(v));
        d.show();
    }
    /** At most n characters of v, never half of an emoji. */
    static String cut(String v, int n) { return v.length() <= n ? v : v.substring(0, Character.isHighSurrogate(v.charAt(n - 1)) ? n - 1 : n); }
    void copyCell() { String v = value(); if (!v.isEmpty()) clip(v); }
    void clip(String v) { // the system shows that it was copied
        try { getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText(name, v)); }
        catch (RuntimeException e) { Ui.toast(this, "Too long to copy"); } // over what the clipboard can pass between apps
    }

    // ---------- changing cells ----------
    /** Whether the whole sheet can't be changed (protected, or stored out of order). */
    boolean sheetLocked() { for (int[] q : locks) if (q[0] == 0 && q[1] == 0 && q[2] == Sheets.ALL && q[3] == Sheets.ALL) return true; return false; }
    /** Why the cell at r, c can't be changed here; null if it can. */
    String lockAt(int r, int c) {
        for (int i = 0; i < locks.size(); i++) { int[] q = locks.get(i); if (r >= q[0] && r <= q[2] && c >= q[1] && c <= q[3]) return why.get(i); }
        return null;
    }
    /** The chosen cell's value to change: with its formula, if it has one (read in the background: a sheet's formulas can be many). */
    void edit() {
        if (table == null) return;
        int r = grid.selR, c = grid.selC;
        if (rescue != null) { Ui.toast(this, "The last save did not finish: save your changes first (Save as…)"); return; }
        String lock = sheetLocked() ? lockAt(0, 0) : lockAt(r, c);
        if (sheetLocked()) for (int i = 0; i < locks.size(); i++) { int[] q = locks.get(i); if (q[2] == Sheets.ALL && q[3] == Sheets.ALL) lock = why.get(i); }
        if (!canEdit() || lock != null || saving) {
            showValue(saving ? "Saving…" : lock != null ? WHY.getOrDefault(lock, "This cell can't be changed here.")
                    : kind.equals("ole") ? "Old Excel files (.xls) can't be changed here: open it in Excel or LibreOffice and save it as .xlsx." : "This file can't be changed here.");
            return;
        }
        Sheets.Sheet s = sheets.get(cur); int sheet = cur; long k = SheetSave.key(r, c);
        if (grid.ed.containsKey(k) || s.csv) { editor(sheet, r, c, null, null); return; }
        new Thread(() -> {
            String f = Sheets.formula(s.file, r, c), rw = Sheets.raw(s.file, r, c);
            runOnUiThread(() -> { if (cur == sheet && table != null && !saving && !Ui.gone(this)) editor(sheet, r, c, f, rw); });
        }, "formula").start();
    }
    /**
     * The editor for cell r, c. It starts with what would be typed to get the cell as it is: its formula (f), else its
     * value the way it is typed (raw: 1234.5 where the cell shows "1,234.50 €", as a spreadsheet's own entry line does),
     * else what the cell shows.
     */
    void editor(int sheet, int r, int c, String f, String raw) {
        boolean shown = f != null && !f.isEmpty() && !f.equals(Sheets.UNSHOWN);
        String now = grid.cell(r, c), init = shown ? f : raw != null ? raw : now;
        LinearLayout box = new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL);
        int p = Ui.dp(this, 22); box.setPadding(p, Ui.dp(this, 8), p, 0);
        if (f != null) {
            TextView note = new TextView(this);
            note.setText(f.isEmpty() ? "This cell's formula was filled in from another cell. What you type replaces it here."
                    : !shown ? "This cell holds a formula that can't be shown here. What you type replaces it."
                    : "This cell holds a formula, shown here. The app doesn't calculate formulas: Excel and LibreOffice do when they open the file.");
            note.setTextSize(13); note.setTextColor(th[2] & 0xFFFFFF | 0xB0000000); note.setPadding(0, 0, 0, Ui.dp(this, 8));
            box.addView(note);
        }
        EditText e = new EditText(this);
        e.setTextClassifier(TextClassifier.NO_OP);
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        e.setMaxLines(8); e.setText(init); e.setSelection(init.length());
        box.addView(e);
        AlertDialog d = new AlertDialog.Builder(this).setTitle(Sheets.colName(c) + (r + 1)).setView(box)
                .setPositiveButton(android.R.string.ok, (x, w) -> change(sheet, r, c, e.getText().toString(), init))
                .setNeutralButton("Clear", (x, w) -> change(sheet, r, c, "", init))
                .setNegativeButton(android.R.string.cancel, null).create();
        d.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
        d.show(); e.requestFocus();
    }
    /** Cell r, c of the sheet now holds v (init: what the editor showed; unchanged: nothing to do). */
    void change(int sheet, int r, int c, String v, String init) {
        if (v.equals(init)) return; // (as it was, whatever it holds: a cell's text may itself end in a line break)
        v = SheetSave.typed(v, csvKind());
        if (v.equals(init) || sheet != cur || saving || rescue != null) return;
        if (kind.equals("xlsx") && v.length() > 32767) { Ui.toast(this, "An Excel cell holds at most 32,767 characters"); return; }
        if (!csvKind() && SheetSave.kind(v) == 'f') { // Excel asks to repair a workbook with a formula it can't read
            String bad = SheetSave.formulaProblem(v);
            if (bad != null) { Ui.toast(this, "This formula can't be saved: " + bad); return; }
        }
        long k = SheetSave.key(r, c);
        String before = edits.computeIfAbsent(sheet, x -> new TreeMap<>()).get(k);
        put(sheet, k, v);
        undo.computeIfAbsent(sheet, x -> new ArrayDeque<>()).push(new Object[]{k, before, v});
        ArrayDeque<Object[]> rd = redo.get(sheet); if (rd != null) rd.clear();
        changed();
    }
    void put(int sheet, long k, String v) { TreeMap<Long, String> m = edits.computeIfAbsent(sheet, x -> new TreeMap<>()); if (v == null) m.remove(k); else m.put(k, v); }
    /** Undoes (u) or redoes the shown sheet's last change, and shows its cell. */
    void step(boolean u) {
        ArrayDeque<Object[]> from = (u ? undo : redo).get(cur);
        if (from == null || from.isEmpty() || saving || rescue != null) return;
        Object[] x = from.pop(); long k = (Long) x[0];
        put(cur, k, (String) (u ? x[1] : x[2]));
        (u ? redo : undo).computeIfAbsent(cur, y -> new ArrayDeque<>()).push(x);
        changed();
        grid.choose(SheetSave.row(k), SheetSave.col(k), true);
    }
    void changed() { grid.edCols = edCols(grid.ed); grid.refresh(); if (table != null && table.rows() == 0) msg.setVisibility(View.GONE); showBar(); subtitle(); invalidateOptionsMenu(); }
    static int edCols(NavigableMap<Long, String> m) { int n = 0; for (long k : m.keySet()) n = Math.max(n, SheetSave.col(k) + 1); return n; }
    int changes() { int n = 0; for (TreeMap<Long, String> m : edits.values()) n += m.size(); return n; }
    boolean canUndo(boolean u) { ArrayDeque<Object[]> q = (u ? undo : redo).get(cur); return q != null && !q.isEmpty(); }
    void discard() { edits.clear(); undo.clear(); redo.clear(); rescue = null; grid.ed = edits.computeIfAbsent(cur, x -> new TreeMap<>()); changed(); }
    /** Leaving: changes not saved are saved, or not, as the person says. */
    void leave() {
        if (saving) { Ui.toast(this, "Saving… a moment"); return; }
        int n = changes();
        if (n == 0) { finish(); return; }
        AlertDialog.Builder b = new AlertDialog.Builder(this).setTitle("Save your changes?")
                .setMessage(String.format(Locale.getDefault(), "%,d %s in %s %s not saved.", n, n == 1 ? "change" : "changes", name, n == 1 ? "is" : "are"))
                .setNegativeButton("Don't save", (d, w) -> { edits.clear(); rescue = null; finish(); })
                .setNeutralButton(android.R.string.cancel, null);
        if (writable) b.setPositiveButton("Save", (d, w) -> { leaving = true; save(null); });
        else b.setPositiveButton("Save as…", (d, w) -> { leaving = true; act(SAVEAS); });
        b.show();
    }

    // ---------- saving ----------
    /**
     * Writes the file with its changes into the cache, reads that back and checks every change, then puts it in place:
     * over the file itself, or at out (Save as). If writing over the file fails part-way, the whole new file is kept
     * (rescue) so that Save or Save as can still put it somewhere.
     */
    void save(Uri out) {
        if (saving || table == null) return;
        if (rescue != null) { putRescue(out); return; }
        if (changes() == 0 && out == null) return;
        saving = true; busy("Saving…");
        HashMap<Integer, TreeMap<Long, String>> snap = new HashMap<>();
        for (Map.Entry<Integer, TreeMap<Long, String>> e : edits.entrySet()) if (!e.getValue().isEmpty()) snap.put(e.getKey(), new TreeMap<>(e.getValue()));
        List<Sheets.Sheet> sh = new ArrayList<>(sheets); Sheets.Table t = table; int g = gen + 1;
        new Thread(() -> {
            String err = null; boolean harmed = false; List<Sheets.Sheet> fresh = null;
            File tmp = new File(work, "saved-" + g), utf = new File(work, "utf8-" + g + ".csv");
            synchronized (WRITING) { try {
                LongConsumer prog = working("Saving… ");
                if (csvKind()) {
                    Sheets.Sheet s = sh.get(0); TreeMap<Long, String> ed = snap.getOrDefault(0, new TreeMap<>());
                    File made = utf16 != null ? utf : tmp;
                    try (OutputStream o = new BufferedOutputStream(new FileOutputStream(made), 1 << 16)) { SheetSave.csv(s.file, t.base, t.cs, s.sep, ed, o, prog); }
                    Sheets.Table back = Sheets.Table.open(new Sheets.Sheet(name, made, true, s.sep)); // read back: every change as typed
                    try { back.index(null); SheetSave.verifyShown(back, ed, true); } finally { back.close(); }
                    if (utf16 != null) transcode(utf, tmp, Charset.forName(utf16));
                } else {
                    HashMap<String, NavigableMap<Long, String>> byPart = new HashMap<>(); HashMap<Integer, NavigableMap<Long, String>> byTable = new HashMap<>();
                    for (Map.Entry<Integer, TreeMap<Long, String>> e : snap.entrySet()) {
                        String part = sh.get(e.getKey()).part;
                        if (kind.equals("xlsx")) byPart.put(part, e.getValue()); else byTable.put(Integer.parseInt(part), e.getValue());
                    }
                    try (OutputStream o = new BufferedOutputStream(new FileOutputStream(tmp), 1 << 16)) {
                        if (kind.equals("fodf")) {
                            Writer w = new OutputStreamWriter(o, StandardCharsets.UTF_8);
                            try (Reader in = new InputStreamReader(new FileInputStream(local()), StandardCharsets.UTF_8)) { SheetSave.ods(in, w, byTable, prog); }
                            w.flush();
                        } else try (ZipFile z = new ZipFile(local())) {
                            if (kind.equals("xlsx")) SheetSave.xlsx(z, o, byPart, prog); else SheetSave.ods(z, o, byTable, prog);
                        }
                    }
                    if (kind.equals("xlsx")) try (ZipFile z = new ZipFile(tmp)) { SheetSave.verifyXlsx(z, byPart, dir(g)); } // every change, as the number, text or formula typed
                    fresh = read(tmp, dir(g), working("Checking… ")); // read back as it will open
                    if (fresh == null || fresh.size() != sh.size()) throw new IOException("the saved file doesn't read back as it should");
                    if (!kind.equals("xlsx")) for (Map.Entry<Integer, TreeMap<Long, String>> e : snap.entrySet()) {
                        Sheets.Table back = Sheets.Table.open(fresh.get(e.getKey()));
                        try { back.index(null); SheetSave.verifyShown(back, e.getValue(), false); } finally { back.close(); }
                    }
                }
                if (out != null) copy(tmp, out, true);
                else {
                    harmed = !"file".equals(uri.getScheme()); // written into the file itself: if that fails part-way, the file is incomplete
                    replace(tmp);
                    harmed = false; written = true;
                    dropKeptEdits(); // they are in the file now
                    base = stamp();
                    // The file is read anew from now on: an app may have put the new file in the old one's place
                    if (held[0] != null) try { held[0].close(); } catch (IOException ignored) { }
                    held[0] = null; src = null;
                    try { if (csvKind()) fresh = List.of(csv(g)); else keepList(fresh); } // read where it is again (or copied again)
                    catch (Exception | OutOfMemoryError e) { if (csvKind()) fresh = null; } // saved all the same: saved() says so
                }
            } catch (java.util.concurrent.CancellationException e) { err = "stopped"; }
            catch (java.io.UncheckedIOException e) { err = String.valueOf(e.getCause().getMessage()); }
            catch (Exception | OutOfMemoryError e) { err = e.getMessage() != null ? e.getMessage() : e.toString(); } }
            File keep = err != null && harmed && tmp.isFile() ? tmp : null; // the whole new file: Save as can still put it somewhere
            if (keep == null && !tmp.delete() && tmp.exists()) tmp.deleteOnExit();
            if (out != null || err != null) { if (!csvKind()) ArchiveActivity.delete(new File(work, "v" + g)); utf.delete(); }
            if (out != null && err != null) Ui.dropEmpty(getContentResolver(), out); // (a half-written copy is gone already; a file that was there before, not written to, stays)
            String e0 = err; List<Sheets.Sheet> f0 = fresh;
            runOnUiThread(() -> saved(out, e0, keep, f0, g));
            if (left) { ArchiveActivity.delete(work); LIVE.remove(work.getName()); } // the screen closed meanwhile: its folder goes now
        }, "save").start();
    }
    /** After saving: the error (keep: the new file, when the original may be incomplete); else the file read back, shown. */
    void saved(Uri out, String err, File keep, List<Sheets.Sheet> fresh, int g) {
        saving = false; busy(null);
        if (Ui.gone(this)) return;
        if (err != null) {
            leaving = false; rescue = keep;
            Ui.toast(this, "Save failed: " + err + (out != null ? "" : keep != null ? ". The file may be incomplete. Your changes are kept here: use Save as…" : ". The file was not changed."));
            invalidateOptionsMenu();
            return;
        }
        if (out != null) { reopen(out); return; }
        if (fresh == null) { Ui.toast(this, "Saved, but it could not be read again: close and open it"); edits.clear(); written = false; finish(); return; }
        Ui.toast(this, "Saved");
        int old = gen; gen = g;
        edits.clear(); undo.clear(); redo.clear(); written = false;
        if (leaving) { finish(); return; }
        int r = grid.selR, c = grid.selC, s = cur;
        if (table != null) { table.close(); table = null; }
        sheets.clear(); sheets.addAll(fresh);
        new Thread(() -> { ArchiveActivity.delete(new File(work, "v" + old)); new File(work, "utf8-" + old + ".csv").delete(); new File(work, "source-" + old).delete(); }).start(); // what showed before
        showSheet(Math.min(s, sheets.size() - 1), r, c);
    }
    /** The changes are saved in another file (Save as): that file opens in this one's place, unless the screen was being left. */
    void reopen(Uri out) {
        edits.clear(); rescue = null;
        Ui.toast(this, "Saved");
        if (!leaving) {
            Intent i = new Intent(this, SheetActivity.class).setData(out);
            try { startActivity(new Intent(i).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION)); }
            catch (SecurityException e) { startActivity(i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)); } // (a file this app may read but not write)
        }
        finish();
    }
    /** Puts the file kept after a failed save in place: at out (Save as), or over the original again. */
    void putRescue(Uri out) {
        File f = rescue;
        if (f == null || !f.isFile()) { rescue = null; Ui.toast(this, "The saved copy is gone: change a cell and save again"); return; }
        saving = true; busy("Saving…");
        new Thread(() -> {
            String err = null;
            try { if (out != null) copy(f, out, true); else replace(f); }
            catch (Exception | OutOfMemoryError e) { err = e.getMessage() != null ? e.getMessage() : e.toString(); }
            if (err == null) dropKeptEdits();
            else if (out != null) Ui.dropEmpty(getContentResolver(), out);
            String e0 = err;
            runOnUiThread(() -> {
                saving = false; busy(null);
                if (Ui.gone(this)) return;
                if (e0 != null) { leaving = false; Ui.toast(this, "Save failed: " + e0 + ". Your changes are still kept here."); return; }
                f.delete();
                reopen(out != null ? out : uri); // read again from the file as it now is
            });
            if (left) { ArchiveActivity.delete(work); LIVE.remove(work.getName()); }
        }, "save").start();
    }
    static void transcode(File utf8, File out, Charset cs) throws IOException {
        try (Reader r = new InputStreamReader(new FileInputStream(utf8), StandardCharsets.UTF_8); Writer w = new BufferedWriter(new OutputStreamWriter(new FileOutputStream(out), cs), 1 << 16)) {
            w.write('\uFEFF'); // the byte order mark it had
            char[] buf = new char[1 << 16];
            for (int k; (k = r.read(buf)) > 0; ) w.write(buf, 0, k);
        }
    }
    /** f's bytes into the document at out. chosen: one picked in the system's save screen (else: the file that is open). */
    void copy(File f, Uri out, boolean chosen) throws IOException {
        try (InputStream in = new FileInputStream(f); Ui.Out o = chosen ? Ui.saveAs(getContentResolver(), out) : Ui.out(getContentResolver(), out)) { in.transferTo(o); o.done(); }
    }
    /** The saved file over the original: on storage, written beside it and renamed over it (the original stays whole until then); elsewhere, written into it. */
    void replace(File f) throws IOException {
        if ("file".equals(uri.getScheme())) {
            File dst = new File(uri.getPath()), next = new File(dst.getParentFile(), "." + dst.getName() + ".saving");
            try { try (InputStream in = new FileInputStream(f); FileOutputStream o = new FileOutputStream(next)) { in.transferTo(o); o.getFD().sync(); } } // on the storage itself before it takes the original's place
            catch (IOException | RuntimeException e) { next.delete(); throw e; }
            if (!next.renameTo(dst)) { next.delete(); throw new IOException("the file could not be replaced"); }
        } else copy(f, uri, false);
    }

    // ---------- find, go to ----------
    void askFind() {
        if (table == null) return;
        Ui.prompt(this, "Find in this sheet", query, null, q -> {
            if (q == null || q.isEmpty()) return;
            query = q; grid.query = q; grid.invalidate();
            search(1);
        });
    }
    /** The next match after the chosen cell (d < 0: the one before), round the sheet. */
    void search(int d) {
        if (table == null) return;
        if (query == null || query.isEmpty()) { askFind(); return; }
        Sheets.Table t = table; String q = query; int r = grid.selR, c = grid.selC, my = ++job;
        busy("Searching…");
        NavigableMap<Long, String> ed = new TreeMap<>(grid.ed); // as it is now: changes made while it searches don't count
        new Thread(() -> {
            int[] h = Sheets.find(t, ed, q, r, c, d, () -> job != my || closed, progress(my));
            runOnUiThread(() -> {
                if (job != my || closed) return;
                busy(null);
                if (h == null) Ui.toast(this, "No matches for “" + q + "”"); else grid.choose(h[0], h[1], true);
            });
        }, "find").start();
    }
    /** The first MAXHITS matches in the sheet, to choose one. */
    void results() {
        if (table == null) return;
        if (query == null || query.isEmpty()) { askFind(); return; }
        Sheets.Table t = table; String q = query; int my = ++job;
        busy("Searching…");
        NavigableMap<Long, String> ed = new TreeMap<>(grid.ed);
        new Thread(() -> {
            List<String> vals = new ArrayList<>();
            List<int[]> l = Sheets.findAll(t, ed, q, MAXHITS, vals, () -> job != my || closed, progress(my));
            runOnUiThread(() -> {
                if (job != my || closed) return;
                busy(null);
                if (l.isEmpty()) { Ui.toast(this, "No matches for “" + q + "”"); return; }
                CharSequence[] items = new CharSequence[l.size()];
                for (int i = 0; i < items.length; i++) {
                    String v = SheetView.shown(vals.get(i));
                    items[i] = Sheets.colName(l.get(i)[1]) + (l.get(i)[0] + 1) + "   " + (v.length() > 80 ? v.substring(0, 79) + "…" : v);
                }
                new AlertDialog.Builder(this).setTitle(l.size() >= MAXHITS ? "The first " + MAXHITS + " matches" : l.size() + (l.size() == 1 ? " match" : " matches"))
                        .setItems(items, (x, i) -> grid.choose(l.get(i)[0], l.get(i)[1], true)).show();
            });
        }, "find").start();
    }
    /** How far a search has got, in the subtitle (at most 4 times a second). */
    IntConsumer progress(int my) {
        long[] last = {0};
        return row -> {
            long now = SystemClock.uptimeMillis();
            if (now - last[0] < 250) return;
            last[0] = now;
            String m = String.format(Locale.getDefault(), "Searching… row %,d", row + 1);
            runOnUiThread(() -> { if (job == my) busy(m); });
        };
    }
    void goTo() {
        if (table == null) return;
        Ui.prompt(this, "Go to cell (such as B12, 12 or C)", "", null, s -> {
            int[] a = s == null ? null : Sheets.address(s);
            if (a == null) { Ui.toast(this, "Type a cell such as B12, a row such as 12, or a column such as C"); return; }
            int r = a[0] < 0 ? grid.selR : a[0], c = a[1] < 0 ? grid.selC : a[1];
            if (r >= table.rows() && !table.done) { want = new int[]{r, c}; Ui.toast(this, "Going there once row " + (r + 1) + " is read…"); return; }
            if (r >= grid.rows()) Ui.toast(this, String.format(Locale.getDefault(), "This sheet has %,d rows", table.rows()));
            grid.choose(r, c, true);
        });
    }

    // ---------- menu ----------
    @Override public boolean onCreateOptionsMenu(Menu m) {
        if (table != null) {
            if (canUndo(true)) ViewerActivity.bar(m, UNDO, "Undo", "↶");
            if (canUndo(false)) ViewerActivity.bar(m, REDO, "Redo", "↷");
            ViewerActivity.bar(m, SMALLER, "Smaller", "A−"); ViewerActivity.bar(m, BIGGER, "Larger", "A+"); ViewerActivity.bar(m, FIND, "Find", "🔍");
            if (busy != null && !saving) ViewerActivity.item(m, STOP, "Stop search", false);
            if ((changes() > 0 || rescue != null) && writable && !saving) ViewerActivity.item(m, SAVE, "Save", false);
            if (grid.editable) ViewerActivity.item(m, EDIT, "Change cell…", false);
            if ((changes() > 0 || rescue != null) && !saving) ViewerActivity.item(m, DISCARD, "Discard changes", false);
            ViewerActivity.item(m, NEXT, "Next match", false); ViewerActivity.item(m, PREV, "Previous match", false); ViewerActivity.item(m, RESULTS, "Search results…", false);
            ViewerActivity.item(m, GOTO, "Go to cell…", false);
            if (sheets.size() > 1) ViewerActivity.item(m, SHEETS, "Sheets (" + sheets.size() + ")…", false);
            ViewerActivity.check(m, FREEZE, "Keep first row on screen", grid.freezeTop);
        }
        ViewerActivity.item(m, TEXT, "View as text", false); if (!saving) ViewerActivity.item(m, SAVEAS, "Save as…", false);
        ViewerActivity.item(m, THEME, "Theme…", false); ViewerActivity.item(m, ABOUT, "About", false);
        return true;
    }
    @Override public boolean onOptionsItemSelected(MenuItem it) {
        int id = it.getItemId();
        if (id == android.R.id.home) { leave(); return true; }
        return act(id) || super.onOptionsItemSelected(it);
    }
    /** Ctrl+F, Ctrl+G, Shift+Ctrl+G, Ctrl+S, Ctrl+Shift+S, Ctrl+Z, Ctrl+Y, Ctrl+= and Ctrl+−, as in the document viewer, and F2 to change the cell (the grid itself takes arrows, Page Up/Down, Home, End). */
    @Override public boolean onKeyDown(int k, KeyEvent e) {
        if (k == KeyEvent.KEYCODE_F2 && table != null) { edit(); return true; }
        if (e.isCtrlPressed()) {
            int a = k == KeyEvent.KEYCODE_F ? FIND : k == KeyEvent.KEYCODE_G ? (e.isShiftPressed() ? PREV : NEXT) : k == KeyEvent.KEYCODE_S ? (e.isShiftPressed() || !writable ? SAVEAS : SAVE)
                    : k == KeyEvent.KEYCODE_Z ? (e.isShiftPressed() ? REDO : UNDO) : k == KeyEvent.KEYCODE_Y ? REDO
                    : k == KeyEvent.KEYCODE_EQUALS || k == KeyEvent.KEYCODE_PLUS ? BIGGER : k == KeyEvent.KEYCODE_MINUS ? SMALLER : 0;
            if (a != 0 && (table != null || a == SAVEAS)) return act(a);
        }
        return super.onKeyDown(k, e);
    }
    boolean act(int id) {
        switch (id) {
            case FIND: askFind(); break;
            case NEXT: search(1); break;
            case PREV: search(-1); break;
            case RESULTS: results(); break;
            case STOP: if (!saving) { job++; busy(null); } break;
            case GOTO: goTo(); break;
            case SHEETS: {
                CharSequence[] l = new CharSequence[sheets.size()];
                for (int i = 0; i < l.length; i++) l[i] = sheets.get(i).name;
                new AlertDialog.Builder(this).setTitle("Sheets").setSingleChoiceItems(l, cur, (d, i) -> { d.dismiss(); if (i != cur) showSheet(i, 0, 0); }).show();
                break;
            }
            case BIGGER: grid.zoomAt(1.25f, grid.getWidth() / 2f, grid.getHeight() / 2f); break;
            case SMALLER: grid.zoomAt(.8f, grid.getWidth() / 2f, grid.getHeight() / 2f); break;
            case FREEZE: grid.freezeTop = !grid.freezeTop; grid.clamp(); grid.invalidate(); invalidateOptionsMenu(); break;
            case TEXT:
                if (changes() > 0) new AlertDialog.Builder(this).setMessage("Your changes are not saved. Leave them and view the file as text?")
                        .setPositiveButton("View as text", (d, w) -> { edits.clear(); asText(); }).setNegativeButton(android.R.string.cancel, null).show();
                else asText();
                break;
            case SAVEAS: if (!saving) startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(ViewerActivity.mime(name)).putExtra(Intent.EXTRA_TITLE, name), RQ_SAVEAS); break;
            case SAVE: if (writable) save(null); else act(SAVEAS); break;
            case EDIT: edit(); break;
            case UNDO: step(true); break;
            case REDO: step(false); break;
            case DISCARD:
                new AlertDialog.Builder(this).setMessage("Discard your changes to " + name + "?")
                        .setPositiveButton("Discard", (d, w) -> discard()).setNegativeButton(android.R.string.cancel, null).show();
                break;
            case THEME: Ui.pickTheme(this); break;
            case ABOUT: Ui.about(this); break;
            default: return false;
        }
        return true;
    }
    /** This file in the document viewer, as text (spreadsheets were shown so before; it also reads web-page tables, and edits CSV files). */
    void asText() {
        startActivity(new Intent(this, ViewerActivity.class).setData(uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | (writable && !"file".equals(uri.getScheme()) ? Intent.FLAG_GRANT_WRITE_URI_PERMISSION : 0))
                .putExtra("astext", true).putExtra("temp", getIntent().getBooleanExtra("temp", false)));
        finish();
    }
    /** Save as: the file with its changes, or (none) a copy of the file itself. */
    @Override protected void onActivityResult(int rq, int rs, Intent d) {
        if (rq != RQ_SAVEAS || rs != RESULT_OK || d == null || d.getData() == null) { if (rq == RQ_SAVEAS) leaving = false; return; }
        Uri out = d.getData();
        if (saving) { // (a save started while the system's save screen was open)
            Ui.toast(this, "Still saving: try Save as again in a moment");
            Ui.dropEmpty(getContentResolver(), out);
            return;
        }
        if (table == null) { saveTo = out; return; } // started again after the app was stopped: once the file is read, with the changes kept
        saveAs(out);
    }
    void saveAs(Uri out) {
        if (changes() > 0 || rescue != null) { save(out); return; }
        Uri from = uri;
        new Thread(() -> {
            String err = null;
            if (Ui.sameFile(this, from, null, out)) { runOnUiThread(() -> { Ui.toast(this, "That is this very file: there is nothing to copy"); if (leaving && !Ui.gone(this)) finish(); }); return; }
            try (InputStream in = getContentResolver().openInputStream(from); Ui.Out os = Ui.saveAs(getContentResolver(), out)) {
                if (in == null) throw new IOException("unreadable file");
                byte[] buf = new byte[1 << 20];
                for (int k; (k = in.read(buf)) > 0; ) os.write(buf, 0, k);
                os.done();
            } catch (Exception e) { err = Ui.why(e); }
            if (err != null) Ui.dropEmpty(getContentResolver(), out); // no empty file left behind (one that was there before, not written to, stays)
            String m = err == null ? "Saved" : "Save failed: " + err;
            runOnUiThread(() -> { Ui.toast(this, m); if (leaving && !Ui.gone(this)) finish(); });
        }).start();
    }

    // ---------- the place and the changes not saved, kept ----------
    JSONObject readSide() {
        try { return new JSONObject(new String(Files.readAllBytes(side.toPath()), StandardCharsets.UTF_8)); } catch (Exception e) { return null; }
    }
    /** The file's size as its app tells it (-1 if unknown). */
    long size() {
        if ("file".equals(uri.getScheme())) return new File(uri.getPath()).length();
        try (Cursor q = getContentResolver().query(uri, new String[]{OpenableColumns.SIZE}, null, null, null)) {
            if (q != null && q.moveToFirst() && !q.isNull(0)) return q.getLong(0);
        } catch (Exception ignored) { }
        return -1;
    }
    /**
     * The file's size and date, as its app tells them: the sheets read from it, and changes typed but not saved, belong
     * to the file as it was then. (An app that doesn't tell a date: the size alone.)
     */
    String stamp() {
        if ("file".equals(uri.getScheme())) { File f = new File(uri.getPath()); return f.length() + ":" + f.lastModified(); }
        try (Cursor q = getContentResolver().query(uri, new String[]{OpenableColumns.SIZE, DocumentsContract.Document.COLUMN_LAST_MODIFIED}, null, null, null)) {
            if (q != null && q.moveToFirst()) {
                int si = q.getColumnIndex(OpenableColumns.SIZE), di = q.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED);
                return (si >= 0 && !q.isNull(si) ? q.getLong(si) : -1) + ":" + (di >= 0 && !q.isNull(di) ? q.getLong(di) : 0);
            }
        } catch (Exception ignored) { } // an app that doesn't know one of the two
        return size() + ":0";
    }
    /** Changes not saved when this screen last closed (it was stopped, or the app with it): back, if the file is as it was. */
    void restoreEdits(JSONObject o) {
        JSONArray a = o.optJSONArray("edits");
        if (a == null || a.length() == 0 || !canEdit()) return;
        if (o.has("stamp") ? !o.optString("stamp").equals(base) : o.optLong("len", -2) != size()) return; // ("len": as versions 3.8 and 3.9 kept it)
        for (int i = 0; i < a.length(); i++) {
            JSONArray e = a.optJSONArray(i);
            if (e == null || e.length() != 4) continue;
            int s = e.optInt(0, -1), r = e.optInt(1, -1), c = e.optInt(2, -1);
            if (s >= 0 && s < sheets.size() && r >= 0 && r < Sheets.MAX_ROWS && c >= 0 && c < Sheets.MAX_COLS) put(s, SheetSave.key(r, c), e.optString(3));
        }
        if (changes() > 0) Ui.toast(this, "Your changes not saved last time are back");
    }
    /** The place kept for this file, without changes that have just been saved into it. */
    void dropKeptEdits() {
        JSONObject o = readSide();
        if (o == null || !o.has("edits")) return;
        o.remove("edits"); o.remove("stamp"); o.remove("len");
        try { Files.write(side.toPath(), o.toString().getBytes(StandardCharsets.UTF_8)); } catch (Exception ignored) { }
    }
    @Override protected void onSaveInstanceState(Bundle o) { super.onSaveInstanceState(o); o.putString("work", work.getName()); }
    @Override protected void onPause() {
        super.onPause();
        if (table == null || cur < 0) return;
        try {
            JSONObject o = Ui.jo("sheet", cur, "row", grid.selR, "col", grid.selC, "zoom", (double) grid.zoom, "freeze", grid.freezeTop);
            if (changes() > 0 && !written) {
                JSONArray a = new JSONArray();
                for (Map.Entry<Integer, TreeMap<Long, String>> e : edits.entrySet())
                    for (Map.Entry<Long, String> x : e.getValue().entrySet()) a.put(new JSONArray().put(e.getKey()).put(SheetSave.row(x.getKey())).put(SheetSave.col(x.getKey())).put(x.getValue()));
                o.put("edits", a).put("stamp", base); // they belong to the file as it was read: once saved (or changed elsewhere) it is another
            }
            Files.write(side.toPath(), o.toString().getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) { }
        if (inRecents) { Ui.addRecent(this, uri, name, MainActivity.kind(name), (sheets.size() > 1 ? sheets.get(cur).name + " · " : "") + address()); Ui.shortcut(this, uri, name); }
    }
    @Override protected void onDestroy() {
        super.onDestroy();
        closed = true; job++;
        if (saveTo != null && isFinishing()) { Uri to = saveTo; android.content.ContentResolver r = getContentResolver(); new Thread(() -> Ui.dropEmpty(r, to)).start(); } // the file could not be read: nothing to save there
        if (table != null) table.close();
        if (held[0] != null) try { held[0].close(); } catch (IOException ignored) { }
        if (isFinishing()) { // gone for good: its folder goes (after a save still running; a restarted screen finds it again)
            left = true;
            if (!saving) { LIVE.remove(work.getName()); new Thread(() -> ArchiveActivity.delete(work)).start(); }
        }
    }
}
