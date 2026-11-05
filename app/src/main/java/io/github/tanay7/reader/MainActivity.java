package io.github.tanay7.reader;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.os.storage.StorageManager;
import android.os.storage.StorageVolume;
import android.provider.Settings;
import android.text.SpannableStringBuilder;
import android.text.TextUtils;
import android.text.format.DateUtils;
import android.text.format.Formatter;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.GridView;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;
import org.json.JSONArray;
import java.io.File;
import java.util.ArrayList;
import java.util.Locale;
import java.util.regex.Pattern;

/** Home: built-in file browser (Downloads, Documents, every storage volume) plus recent files, as an adaptive grid. */
public class MainActivity extends Activity {
    static final Pattern DOCS = Pattern.compile("(?i).+\\.(pdf|txt|text|md|markdown|mdown|log|json|xml|csv|tsv|ini|cfg|conf|yaml|yml|toml|html?|srt|vtt|tex|rst|org|adoc"
            + "|java|kts?|py|js|ts|c|cc|cpp|h|hpp|cs|go|rs|rb|php|swift|sh|bat|gradle|properties|sql|lua)$");
    static final String UP = "UP";
    GridView grid; LinearLayout chips; TextView path, empty; Button grant; int[] t;
    File dir; // null = recent files
    boolean asked, backOn;
    final ArrayList<Object> rows = new ArrayList<>();
    final ArrayList<String> roots = new ArrayList<>(); // storage volume roots: "Up" stops there
    final OnBackInvokedCallback back = this::up;

    final BaseAdapter adapter = new BaseAdapter() {
        @Override public int getCount() { return rows.size(); }
        @Override public Object getItem(int i) { return rows.get(i); }
        @Override public long getItemId(int i) { return i; }
        @Override public View getView(int i, View v, ViewGroup g) {
            TextView tv = v != null ? (TextView) v : new TextView(MainActivity.this);
            Object o = rows.get(i);
            String meta, title;
            if (o == UP) { meta = "⬆  Up one level"; title = label(dir.getParentFile()); }
            else if (o instanceof File) {
                File f = (File) o;
                title = f.getName();
                meta = f.isDirectory() ? "📁  Folder" : (title.toLowerCase(Locale.ROOT).endsWith(".pdf") ? "PDF" : "TEXT") + "  ·  "
                        + Formatter.formatShortFileSize(MainActivity.this, f.length()) + "  ·  " + DateUtils.getRelativeTimeSpanString(f.lastModified());
            } else {
                JSONArray r = (JSONArray) o; String prog = r.optString(3, ""); long when = r.optLong(4, 0);
                title = r.optString(1);
                meta = r.optString(2, "PDF") + (prog.isEmpty() ? "" : "  ·  " + prog) + (when > 0 ? "  ·  " + DateUtils.getRelativeTimeSpanString(when) : "");
            }
            SpannableStringBuilder s = new SpannableStringBuilder(meta);
            s.setSpan(new ForegroundColorSpan(t[3]), 0, s.length(), 0);
            s.setSpan(new StyleSpan(Typeface.BOLD), 0, s.length(), 0);
            s.append('\n').append(title);
            int p = Ui.dp(MainActivity.this, 16);
            tv.setText(s); tv.setTextColor(t[2]); tv.setTextSize(16); tv.setPadding(p, p, p, p);
            tv.setMaxLines(3); tv.setEllipsize(TextUtils.TruncateAt.END);
            tv.setBackground(Ui.round(t[1], p));
            return tv;
        }
    };

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        int p = Ui.dp(this, 16);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        chips = new LinearLayout(this); chips.setPadding(p, p / 2, p, 0);
        HorizontalScrollView hs = new HorizontalScrollView(this); hs.setHorizontalScrollBarEnabled(false); hs.addView(chips);
        root.addView(hs);
        grant = new Button(this); grant.setAllCaps(false); grant.setTextSize(15);
        grant.setText("Allow file access to browse your PDFs and text files here\nLean Reader has no internet access, so your files never leave this device");
        grant.setOnClickListener(v -> askAccess());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2); lp.setMargins(p, p / 2, p, 0);
        root.addView(grant, lp);
        path = new TextView(this); path.setPadding(p + p / 2, p / 2, p, 0); path.setTextSize(14); path.setSingleLine(); path.setEllipsize(TextUtils.TruncateAt.START);
        root.addView(path);
        empty = new TextView(this); empty.setGravity(Gravity.CENTER); empty.setPadding(p * 2, p * 2, p * 2, p * 2); empty.setTextSize(15);
        root.addView(empty, new LinearLayout.LayoutParams(-1, -2));
        grid = new GridView(this);
        grid.setNumColumns(GridView.AUTO_FIT); grid.setColumnWidth(Ui.dp(this, 280)); grid.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
        grid.setHorizontalSpacing(p / 2); grid.setVerticalSpacing(p / 2); grid.setPadding(p, p / 2, p, p);
        grid.setClipToPadding(false); grid.setDrawSelectorOnTop(true); grid.setEmptyView(empty); grid.setAdapter(adapter);
        grid.setOnItemClickListener((a, v, i, id) -> click(rows.get(i)));
        grid.setOnItemLongClickListener((a, v, i, id) -> {
            if (!(rows.get(i) instanceof JSONArray)) return false;
            String key = ((JSONArray) rows.get(i)).optString(0); JSONArray rec = Ui.recents(this), keep = new JSONArray();
            for (int k = 0; k < rec.length(); k++) if (rec.optJSONArray(k) != null && !key.equals(rec.optJSONArray(k).optString(0))) keep.put(rec.optJSONArray(k));
            Ui.saveRecents(this, keep); refresh(); Ui.toast(this, "Removed from recent files");
            return true;
        });
        root.addView(grid, new LinearLayout.LayoutParams(-1, 0, 1));
        Ui.content(this, root);
        if (Environment.isExternalStorageManager()) { // land straight in the file browser
            String last = Ui.prefs(this).getString("dir", null);
            dir = last != null && new File(last).isDirectory() ? new File(last) : downloads();
        }
    }

    @Override protected void onResume() {
        super.onResume();
        if (asked && dir == null && Environment.isExternalStorageManager()) { asked = false; dir = downloads(); }
        Ui.apply(this); refresh();
    }
    static File downloads() { return Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS); }
    void askAccess() {
        asked = true;
        try { startActivity(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:" + getPackageName()))); }
        catch (Exception e) { startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)); }
    }
    File parent() {
        if (dir == null || roots.contains(dir.getPath())) return null;
        File p = dir.getParentFile();
        return p != null && p.listFiles() != null ? p : null;
    }
    static String label(File d) {
        return d.getPath().replace(Environment.getExternalStorageDirectory().getPath(), "Internal storage").replaceAll("^/+", "").replace("/", "  ›  ");
    }
    void up() { go(parent()); } // above a storage root: back to recent files
    void go(File d) {
        dir = d;
        if (d != null) Ui.prefs(this).edit().putString("dir", d.getPath()).apply();
        refresh(); grid.setSelection(0);
    }
    void click(Object o) {
        if (o == UP) up();
        else if (o instanceof File) { File f = (File) o; if (f.isDirectory()) go(f); else open(Uri.fromFile(f)); }
        else if (o instanceof JSONArray) open(Uri.parse(((JSONArray) o).optString(0)));
    }

    void refresh() {
        t = Ui.colors(this);
        boolean ok = Environment.isExternalStorageManager();
        if (!ok) dir = null;
        // places: Recent, Downloads, Documents, every storage volume; the most specific match is highlighted
        ArrayList<Object[]> places = new ArrayList<>();
        places.add(new Object[]{"★ Recent", null});
        if (ok) {
            places.add(new Object[]{"Downloads", downloads()});
            places.add(new Object[]{"Documents", Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS)});
            roots.clear();
            for (StorageVolume v : getSystemService(StorageManager.class).getStorageVolumes())
                if (v.getDirectory() != null) { places.add(new Object[]{v.getDescription(this), v.getDirectory()}); roots.add(v.getDirectory().getPath()); }
        }
        int sel = 0, best = -1;
        for (int i = 1; i < places.size() && dir != null; i++) {
            String root = ((File) places.get(i)[1]).getPath();
            if ((dir.getPath() + "/").startsWith(root + "/") && root.length() > best) { best = root.length(); sel = i; }
        }
        chips.removeAllViews();
        for (int i = 0; i < places.size(); i++) { File d = (File) places.get(i)[1]; chip((CharSequence) places.get(i)[0], i == sel, () -> go(d)); }
        chip("Open with system picker…", false, this::pick);
        grant.setVisibility(ok ? View.GONE : View.VISIBLE);
        grant.setBackground(Ui.round(t[3], Ui.dp(this, 16))); grant.setTextColor(Ui.dark(t[3]) ? 0xFFFFFFFF : 0xFF000000);
        path.setTextColor(t[2]); empty.setTextColor(t[2]);
        rows.clear();
        if (dir == null) {
            path.setText("Recent files · long-press to remove");
            JSONArray r = Ui.recents(this);
            for (int i = 0; i < r.length(); i++) if (r.optJSONArray(i) != null) rows.add(r.optJSONArray(i));
            empty.setText(ok ? "No recent files yet.\nPick a place above to browse your files." : "No recent files yet.\nAllow file access above to browse, or use “Open with system picker…”.");
        } else {
            path.setText(label(dir));
            File[] fs = dir.listFiles(); ArrayList<File> l = new ArrayList<>();
            if (fs != null) for (File f : fs) if (!f.getName().startsWith(".") && (f.isDirectory() || DOCS.matcher(f.getName()).matches())) l.add(f);
            boolean byDate = Ui.prefs(this).getBoolean("byDate", false);
            l.sort((x, y) -> x.isDirectory() != y.isDirectory() ? (x.isDirectory() ? -1 : 1)
                    : byDate ? Long.compare(y.lastModified(), x.lastModified()) : x.getName().compareToIgnoreCase(y.getName()));
            if (parent() != null) rows.add(UP);
            rows.addAll(l);
            empty.setText("No folders, PDFs or text files here.");
        }
        adapter.notifyDataSetChanged();
        boolean want = dir != null; // back gesture goes up a folder while browsing
        if (want != backOn) {
            backOn = want;
            if (want) getOnBackInvokedDispatcher().registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, back);
            else getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(back);
        }
    }
    void chip(CharSequence label, boolean on, Runnable r) {
        Button c = new Button(this);
        c.setAllCaps(false); c.setText(label); c.setTextSize(14); c.setMinHeight(0); c.setMinimumHeight(0);
        int p = Ui.dp(this, 14); c.setPadding(p, 0, p, 0);
        c.setBackground(Ui.round(on ? t[3] : t[1], Ui.dp(this, 20)));
        c.setTextColor(on ? (Ui.dark(t[3]) ? 0xFFFFFFFF : 0xFF000000) : t[2]);
        c.setOnClickListener(v -> r.run());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, Ui.dp(this, 40)); lp.setMargins(0, 0, Ui.dp(this, 8), 0);
        chips.addView(c, lp);
    }

    @Override public boolean onCreateOptionsMenu(Menu m) {
        m.add(0, 2, 0, "Sort by date").setCheckable(true).setChecked(Ui.prefs(this).getBoolean("byDate", false));
        m.add(0, 1, 0, "Theme").setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM);
        m.add(0, 3, 0, "About");
        return true;
    }
    @Override public boolean onOptionsItemSelected(MenuItem it) {
        if (it.getItemId() == 1) Ui.pickTheme(this);
        else if (it.getItemId() == 3) Ui.about(this);
        else if (it.getItemId() == 2) { Ui.prefs(this).edit().putBoolean("byDate", !Ui.prefs(this).getBoolean("byDate", false)).apply(); invalidateOptionsMenu(); refresh(); }
        else return super.onOptionsItemSelected(it);
        return true;
    }
    @Override public boolean onKeyDown(int k, KeyEvent e) {
        if (e.isCtrlPressed() && k == KeyEvent.KEYCODE_O) { pick(); return true; }
        return super.onKeyDown(k, e);
    }

    void pick() {
        startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
                .putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"application/pdf", "text/*", "application/json", "application/xml"}), 1);
    }
    @Override protected void onActivityResult(int rq, int rs, Intent d) {
        if (rs != RESULT_OK || d == null || d.getData() == null) return;
        try { getContentResolver().takePersistableUriPermission(d.getData(), Intent.FLAG_GRANT_READ_URI_PERMISSION); } catch (Exception ignored) { }
        open(d.getData());
    }
    void open(Uri u) {
        startActivity(new Intent(this, ViewerActivity.class).setData(u).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
    }
}
