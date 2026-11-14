package io.github.tanay7.reader;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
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
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.io.BufferedInputStream;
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
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.IntConsumer;
import java.util.function.LongConsumer;
import java.util.zip.ZipFile;
import org.json.JSONObject;

/**
 * Spreadsheets as a grid: Excel (.xlsx, .xlsm, .xltx, .xltm, .xls, .xlt), OpenDocument (.ods, .ots, .fods, .sxc) and
 * CSV/TSV files. A workbook's sheets are written into cell files in the cache, in pieces; a CSV file is read where it
 * is. Rows are counted in the background and read a block at a time as they come into view, so a sheet of any length
 * opens at once. Tabs at the bottom switch sheets; the bar at the top shows the chosen cell's value (tap the cell or
 * the bar again for all of it, long-press to copy it); find, go to a cell and the text view are in the menu.
 */
public class SheetActivity extends Activity implements SheetView.Host {
    /** The file types this screen shows (ViewerActivity sends them here, except with "astext": "View as text"). */
    static final Set<String> TYPES = Set.of("xlsx", "xlsm", "xltx", "xltm", "xls", "xlt", "ods", "ots", "fods", "sxc", "csv", "tsv");
    static final int FIND = 1, NEXT = 2, PREV = 3, RESULTS = 4, STOP = 5, GOTO = 6, SHEETS = 7, BIGGER = 8, SMALLER = 9, FREEZE = 10, TEXT = 11, SAVEAS = 12,
            THEME = 13, ABOUT = 14, RQ_SAVEAS = 1, MAXHITS = 500;

    Uri uri; String name, ext, query, busy, count; int[] th, want; boolean inRecents, restored;
    File work, src, side; final ParcelFileDescriptor[] held = {null}; // work: the sheets' cell files; src and held: the file read in place
    final List<Sheets.Sheet> sheets = new ArrayList<>(); int cur = -1;
    Sheets.Table table; SheetView grid; TextView bar, msg; LinearLayout tabs; HorizontalScrollView tabBar;
    volatile int job; volatile boolean closed; // a newer search, another sheet, or leaving stops a running search
    /** One file read into sheets at a time: a screen restarted (a theme change) waits for the old one to stop writing. */
    static final Object WRITING = new Object();

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Intent in = getIntent();
        uri = in.getData();
        if (uri == null && Intent.ACTION_SEND.equals(in.getAction())) uri = in.getParcelableExtra(Intent.EXTRA_STREAM, Uri.class);
        if (uri == null) { finish(); return; }
        restored = b != null; // after a theme change: the sheets written before are still there
        name = Ui.name(this, uri); ext = ViewerActivity.ext(this, uri, name);
        setTitle(name);
        if (getActionBar() != null) getActionBar().setDisplayHomeAsUpEnabled(true);
        th = Ui.colors(this);
        if ("file".equals(uri.getScheme())) inRecents = true; // from the built-in browser
        else try { getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION); inRecents = true; } catch (Exception ignored) { }
        if (!inRecents && "content".equals(uri.getScheme())) // kept by the document viewer, or in a folder picked in the file browser
            for (android.content.UriPermission p : getContentResolver().getPersistedUriPermissions())
                if (p.isReadPermission() && (uri.equals(p.getUri()) || uri.toString().startsWith(p.getUri().toString() + "/document/"))) inRecents = true;
        if (in.getBooleanExtra("temp", false)) inRecents = false; // unpacked from an archive or an e-mail: not worth keeping in Recent
        if (inRecents) Ui.addRecent(this, uri, name, MainActivity.kind(name), null);
        if (Ui.prefs(this).getBoolean("awake", true)) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        String key = Integer.toHexString(uri.toString().hashCode());
        work = new File(new File(getCacheDir(), "sheets"), key);
        side = new File(getFilesDir(), Integer.toHexString((uri + "#grid").hashCode()) + ".json"); // the sheet, cell, zoom... last shown

        int p = Ui.dp(this, 12), MP = ViewGroup.LayoutParams.MATCH_PARENT, WC = ViewGroup.LayoutParams.WRAP_CONTENT;
        LinearLayout root = new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL);
        bar = new TextView(this); bar.setTextColor(th[2]); bar.setTextSize(15); bar.setMaxLines(3); bar.setEllipsize(TextUtils.TruncateAt.END);
        bar.setPadding(p, p / 2, p, p / 2); bar.setMinHeight(Ui.dp(this, 40)); bar.setGravity(Gravity.CENTER_VERTICAL); bar.setBackgroundColor(th[0]);
        bar.setOnClickListener(v -> showValue()); bar.setOnLongClickListener(v -> { copyCell(); return true; });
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
            if (restored) l = reuse();
            if (l == null) {
                ArchiveActivity.delete(work);
                if (!work.mkdirs() && !work.isDirectory()) throw new IOException("there is no room for it in the cache");
                String kind;
                try (InputStream in = getContentResolver().openInputStream(uri)) {
                    if (in == null) throw new IOException("unreadable file");
                    kind = Docs.kind(new BufferedInputStream(in, 1 << 16), ext);
                }
                long[] last = {0};
                LongConsumer prog = n -> {
                    if (closed) throw new java.util.concurrent.CancellationException(); // left: stop writing
                    long now = SystemClock.uptimeMillis();
                    if (now - last[0] > 250) { last[0] = now; say("Reading… " + Formatter.formatShortFileSize(this, n)); }
                };
                switch (kind) {
                    case "xlsx": try (ZipFile z = new ZipFile(local())) { l = Sheets.xlsx(z, work, prog); } break;
                    case "ods": try (ZipFile z = new ZipFile(local())) { l = Sheets.ods(z, work, prog); } break;
                    case "fodf": try (Reader r = new InputStreamReader(new FileInputStream(local()), StandardCharsets.UTF_8)) { l = Sheets.ods(r, work, prog); } break;
                    case "ole": {
                        Map<String, byte[]> st = Docs.cfb(PdfView.read(local()));
                        if (st.containsKey("Workbook") || st.containsKey("Book") || st.containsKey("EncryptedPackage")) l = Sheets.xls(st, work);
                        else text = true; // a Word or PowerPoint file under a workbook's name
                        break;
                    }
                    case "csv": case "tsv": case "txt": l = List.of(csv(kind)); break; // "txt": an old Excel name on text (web sites export tab-separated text so)
                    default: text = true; // an HTML table, a Word file... under a spreadsheet's name: the document viewer reads those
                }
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
            showSheet(s, o == null ? 0 : o.optInt("row"), o == null ? 0 : o.optInt("col"));
        });
    }
    /** The file to read: its own path, an open descriptor's (read in place), or a copy in the cache when another app only streams it. */
    File local() throws IOException {
        if (src != null) return src;
        if ("file".equals(uri.getScheme()) && uri.getPath() != null) return src = new File(uri.getPath());
        File f = Ui.inPlace(this, uri, held);
        if (f != null) return src = f;
        File out = new File(work, "source"); long n = 0, last = 0;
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
    Sheets.Sheet csv(String kind) throws IOException {
        File f = local();
        byte[] h = head(f);
        if (h.length >= 2 && ((h[0] & 255) == 0xFF && (h[1] & 255) == 0xFE || (h[0] & 255) == 0xFE && (h[1] & 255) == 0xFF)) {
            File out = new File(work, "utf8.csv"); long n = 0, last = 0;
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
        StringBuilder s = new StringBuilder();
        for (Sheets.Sheet x : l) s.append(Sheets.esc(x.name)).append('\t').append(x.file.getName()).append('\n');
        Files.write(new File(work, "list").toPath(), s.toString().getBytes(StandardCharsets.UTF_8));
    }
    List<Sheets.Sheet> reuse() {
        try {
            List<Sheets.Sheet> l = new ArrayList<>();
            for (String line : Files.readAllLines(new File(work, "list").toPath(), StandardCharsets.UTF_8)) {
                String[] p = line.split("\t", -1);
                File f = new File(work, p[p.length - 1]);
                if (p.length != 2 || !f.isFile()) return null;
                l.add(new Sheets.Sheet(Sheets.unesc(p[0]), f, false, '\t'));
            }
            return l.isEmpty() ? null : l;
        } catch (IOException e) { return null; }
    }
    /** Progress while the file is read, in the middle of the screen. */
    void say(String m) { runOnUiThread(() -> { if (table == null) status(m); }); }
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
        if (rows > 0) msg.setVisibility(View.GONE);
        else if (t.done) status("This sheet is empty.");
        if (want != null && rows > 0 && (want[0] < rows || t.done)) { grid.choose(want[0], want[1], true); want = null; }
        else showBar();
        count = t.done ? String.format(Locale.getDefault(), "%,d %s · %,d %s", rows, rows == 1 ? "row" : "rows", t.cols(), t.cols() == 1 ? "column" : "columns")
                : String.format(Locale.getDefault(), "Counting rows… %,d", rows);
        subtitle();
    }
    void subtitle() { if (getActionBar() != null) getActionBar().setSubtitle(busy != null ? busy : count); }
    /** A background search started (s), progressed, or ended (null). */
    void busy(String s) { boolean was = busy != null; busy = s; subtitle(); if (was != (s != null)) invalidateOptionsMenu(); }

    // ---------- cells ----------
    @Override public void chosen(int r, int c) { showBar(); }
    @Override public void open(int r, int c) { showValue(); }
    @Override public void copy(int r, int c) { copyCell(); }
    String address() { return Sheets.colName(grid.selC) + (grid.selR + 1); }
    String value() { return table == null ? "" : table.cell(grid.selR, grid.selC); }
    /** The chosen cell in the bar at the top: its address, then its value. */
    void showBar() {
        if (table == null) return;
        SpannableStringBuilder s = new SpannableStringBuilder();
        Ui.span(s, address(), new StyleSpan(Typeface.BOLD), new ForegroundColorSpan(th[3]));
        String v = value();
        s.append("   ").append(cut(v, 2000)); // three lines show; tap for the rest
        bar.setText(s);
    }
    /** All of the chosen cell's value, to read or select. */
    void showValue() {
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
        new Thread(() -> {
            int[] h = Sheets.find(t, q, r, c, d, () -> job != my || closed, progress(my));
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
        new Thread(() -> {
            List<String> vals = new ArrayList<>();
            List<int[]> l = Sheets.findAll(t, q, MAXHITS, vals, () -> job != my || closed, progress(my));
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
            if (r >= table.rows()) Ui.toast(this, String.format(Locale.getDefault(), "This sheet has %,d rows", table.rows()));
            grid.choose(r, c, true);
        });
    }

    // ---------- menu ----------
    @Override public boolean onCreateOptionsMenu(Menu m) {
        if (table != null) {
            ViewerActivity.bar(m, SMALLER, "Smaller", "A−"); ViewerActivity.bar(m, BIGGER, "Larger", "A+"); ViewerActivity.bar(m, FIND, "Find", "🔍");
            if (busy != null) ViewerActivity.item(m, STOP, "Stop search", false);
            ViewerActivity.item(m, NEXT, "Next match", false); ViewerActivity.item(m, PREV, "Previous match", false); ViewerActivity.item(m, RESULTS, "Search results…", false);
            ViewerActivity.item(m, GOTO, "Go to cell…", false);
            if (sheets.size() > 1) ViewerActivity.item(m, SHEETS, "Sheets (" + sheets.size() + ")…", false);
            ViewerActivity.check(m, FREEZE, "Keep first row on screen", grid.freezeTop);
        }
        ViewerActivity.item(m, TEXT, "View as text", false); ViewerActivity.item(m, SAVEAS, "Save as…", false);
        ViewerActivity.item(m, THEME, "Theme…", false); ViewerActivity.item(m, ABOUT, "About", false);
        return true;
    }
    @Override public boolean onOptionsItemSelected(MenuItem it) {
        int id = it.getItemId();
        if (id == android.R.id.home) { finish(); return true; }
        return act(id) || super.onOptionsItemSelected(it);
    }
    /** Ctrl+F, Ctrl+G, Shift+Ctrl+G, Ctrl+Shift+S, Ctrl+= and Ctrl+−, as in the document viewer (the grid itself takes arrows, Page Up/Down, Home, End). */
    @Override public boolean onKeyDown(int k, KeyEvent e) {
        if (e.isCtrlPressed()) {
            int a = k == KeyEvent.KEYCODE_F ? FIND : k == KeyEvent.KEYCODE_G ? (e.isShiftPressed() ? PREV : NEXT) : k == KeyEvent.KEYCODE_S && e.isShiftPressed() ? SAVEAS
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
            case STOP: job++; busy(null); break;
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
            case TEXT: asText(); break;
            case SAVEAS: startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(ViewerActivity.mime(name)).putExtra(Intent.EXTRA_TITLE, name), RQ_SAVEAS); break;
            case THEME: Ui.pickTheme(this); break;
            case ABOUT: Ui.about(this); break;
            default: return false;
        }
        return true;
    }
    /** This file in the document viewer, as text (spreadsheets were shown so before; it also reads web-page tables, and edits CSV files). */
    void asText() {
        startActivity(new Intent(this, ViewerActivity.class).setData(uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                .putExtra("astext", true).putExtra("temp", getIntent().getBooleanExtra("temp", false)));
        finish();
    }
    /** Save as: a copy of the file itself. */
    @Override protected void onActivityResult(int rq, int rs, Intent d) {
        if (rq != RQ_SAVEAS || rs != RESULT_OK || d == null || d.getData() == null) return;
        Uri out = d.getData(), from = uri;
        new Thread(() -> {
            String err = null;
            try (InputStream in = getContentResolver().openInputStream(from); OutputStream os = getContentResolver().openOutputStream(out, "w")) {
                if (in == null || os == null) throw new IOException("unreadable file");
                byte[] buf = new byte[1 << 20];
                for (int k; (k = in.read(buf)) > 0; ) os.write(buf, 0, k);
            } catch (Exception e) { err = e.getMessage(); }
            String m = err == null ? "Saved" : "Save failed: " + err;
            runOnUiThread(() -> Ui.toast(this, m));
        }).start();
    }

    // ---------- the place, kept ----------
    JSONObject readSide() {
        try { return new JSONObject(new String(Files.readAllBytes(side.toPath()), StandardCharsets.UTF_8)); } catch (Exception e) { return null; }
    }
    @Override protected void onPause() {
        super.onPause();
        if (table == null || cur < 0) return;
        try {
            JSONObject o = Ui.jo("sheet", cur, "row", grid.selR, "col", grid.selC, "zoom", (double) grid.zoom, "freeze", grid.freezeTop);
            Files.write(side.toPath(), o.toString().getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) { }
        if (inRecents) { Ui.addRecent(this, uri, name, MainActivity.kind(name), (sheets.size() > 1 ? sheets.get(cur).name + " · " : "") + address()); Ui.shortcut(this, uri, name); }
    }
    @Override protected void onDestroy() {
        super.onDestroy();
        closed = true; job++;
        if (table != null) table.close();
        if (held[0] != null) try { held[0].close(); } catch (IOException ignored) { }
        if (isFinishing()) new Thread(() -> ArchiveActivity.delete(work)).start(); // the sheets written for this file
    }
}
