package io.github.tanay7.reader;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.os.storage.StorageManager;
import android.os.storage.StorageVolume;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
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
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Comparator;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Home: built-in file browser (Downloads, Documents, every storage volume, and folders chosen with Android's folder
 * picker, which need no "All files access"), recent files, file actions, new text files and pictures-to-PDF.
 */
public class MainActivity extends Activity {
    /** Everything the app opens, by extension (files without one are shown too, and recognised from their bytes). */
    static final Pattern DOCS = Pattern.compile("(?i).+\\.(pdf|epub|fb2|fbz|mobi|azw3?|prc|pdb|cbz"
            + "|docx?|docm|dotx?|dotm|odt|ott|fodt|sxw|odg|otg|fodg|rtf|xlsx?|xlsm|xlt|xltx|xltm|ods|ots|fods|sxc|pptx?|pptm|pps|ppsx|ppsm|pot|potx|potm|odp|otp|fodp|sxi"
            + "|eml|mim|msg|mht|mhtml|zip|tar|tgz|gz"
            + "|txt|text|md|markdown|mdown|log|json|jsonl|ndjson|geojson|ipynb|xml|xsl|xslt|xsd|dtd|svg|csv|tsv|ini|cfg|conf|yaml|yml|toml|html?|xhtml|shtml|css|scss|less"
            + "|srt|vtt|ass|lrc|tex|bib|rst|org|adoc|java|kts?|py|js|mjs|ts|tsx|jsx|vue|svelte|dart|scala|c|cc|cpp|h|hpp|m|mm|cs|vb|fs|go|rs|rb|php|pl|r|jl|swift|hs|clj|ex|exs|erl|elm|nim|zig|sol|asm"
            + "|sh|bash|zsh|bat|cmd|ps1|gradle|cmake|mk|properties|sql|graphql|gql|proto|tf|hcl|nix|lua|diff|patch|ics|vcf|nfo|gpx|kml|rss|opml|env|reg|plist|po|strings|m3u8?|pls|cue"
            + "|mp3|m4a|m4b|aac|ogg|oga|opus|wav|flac|amr|awb|midi?|mka|mp4|m4v|webm|mkv|3gp|3g2|mov|mpe?g"
            + "|jpe?g|png|gif|webp|bmp|heic|heif|avif|ico|cur|wbmp|dng|cr2|nef|nrw|arw|orf|raf|rw2|pef|srw)$");
    /** Pictures Android's own decoder reads, camera RAW included. */
    static final Pattern PICS = Pattern.compile("(?i).+\\.(jpe?g|png|gif|webp|bmp|heic|heif|avif|ico|cur|wbmp|dng|cr2|nef|nrw|arw|orf|raf|rw2|pef|srw)$");
    static final Pattern MEDIA = Pattern.compile("(?i).+\\.(mp3|m4a|m4b|aac|ogg|oga|opus|wav|flac|amr|awb|midi?|mka|mp4|m4v|webm|mkv|3gp|3g2|mov|mpe?g)$");
    /** Whether the browser shows a file: a type the app opens, or no extension at all (README, LICENSE...). Hidden files never. */
    static boolean listed(String n) { return !n.startsWith(".") && (DOCS.matcher(n).matches() || n.indexOf('.') < 0); }
    static boolean known(String n) { return n != null && DOCS.matcher(n).matches(); }
    /** The viewer for a file name: pictures and comic books, audio and video, archives, spreadsheets, presentations, or the document viewer (PDFs, office files, e-books, text and anything else). */
    static Class<?> viewerClass(String name) {
        String n = name == null ? "" : name.toLowerCase(Locale.ROOT);
        if (PICS.matcher(n).matches() || n.endsWith(".cbz")) return ImageActivity.class;
        if (MEDIA.matcher(n).matches()) return MediaActivity.class;
        if (n.matches(".+\\.(zip|tar|tgz|gz)$") && !n.endsWith(".fb2.zip")) return ArchiveActivity.class;
        String e = n.lastIndexOf('.') > 0 ? n.substring(n.lastIndexOf('.') + 1) : "";
        if (SheetActivity.TYPES.contains(e)) return SheetActivity.class;
        if (SlidesActivity.TYPES.contains(e)) return SlidesActivity.class;
        return ViewerActivity.class;
    }
    /** The viewer for what a file's first bytes say it is (see Docs.sniff); null: the document viewer. */
    static Class<?> viewerFor(String sniffed) {
        switch (sniffed) { case "picture": return ImageActivity.class; case "media": return MediaActivity.class; case "zip": case "gzip": return ArchiveActivity.class; default: return null; }
    }
    static Intent viewer(Context c, Uri u, String name) { return new Intent(c, viewerClass(name)).setData(u).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION); }
    static final String UP = "UP";
    static final int RQ_PICK = 1, RQ_TREE = 2, RQ_NEW = 3, RQ_IMGS = 4, RQ_IMGPDF = 5;
    static final String[] SORTS = {"Name", "Date", "Size"};
    /** A file or folder inside a folder chosen with the system folder picker. */
    static final class Doc { final String id, name, mime; final long size, mod; Doc(String id, String name, String mime, long size, long mod) { this.id = id; this.name = name; this.mime = mime; this.size = size; this.mod = mod; } boolean dir() { return Document.MIME_TYPE_DIR.equals(mime); } }

    GridView grid; LinearLayout chips; TextView path, empty; Button grant; int[] t;
    File dir;                                        // a folder on storage (all-files access), or
    Uri tree; final ArrayList<String[]> crumbs = new ArrayList<>(); // a picked folder: {document id, name} from its top to here; neither = recent files
    boolean asked, backOn; int listing; String shown; // listing: the latest folder listing asked for (an older one's result is dropped); shown: the place the rows are of
    ArrayList<Uri> imgs = new ArrayList<>();         // pictures waiting for "Pictures to PDF"'s destination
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
            if (o == UP) {
                meta = "⬆  Up one level";
                File up = tree == null && dir != null ? dir.getParentFile() : null;
                title = tree != null ? (crumbs.size() > 1 ? crumbs.get(crumbs.size() - 2)[1] : "") : up != null ? label(up) : "";
            }
            else if (o instanceof File) {
                File f = (File) o;
                title = f.getName();
                meta = f.isDirectory() ? "📁  Folder" : kind(title) + "  ·  " + Formatter.formatShortFileSize(MainActivity.this, f.length()) + "  ·  " + DateUtils.getRelativeTimeSpanString(f.lastModified());
            } else if (o instanceof Doc) {
                Doc d = (Doc) o;
                title = d.name;
                meta = d.dir() ? "📁  Folder" : kind(title) + "  ·  " + Formatter.formatShortFileSize(MainActivity.this, d.size) + (d.mod > 0 ? "  ·  " + DateUtils.getRelativeTimeSpanString(d.mod) : "");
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
            Thumbs.bind(tv, thumb(o));
            return tv;
        }
    };
    /** What a row shows a thumbnail of: a file, a file in a picked folder, or a recent file; null for "Up". */
    Thumbs.Src thumb(Object o) {
        if (o instanceof File) return Thumbs.Src.of((File) o);
        if (o instanceof Doc) {
            if (tree == null) return null; // (rows are cleared when the place changes: this can't be)
            Doc d = (Doc) o; Uri u = DocumentsContract.buildDocumentUriUsingTree(tree, d.id);
            return new Thumbs.Src("d" + u + ":" + d.size + ":" + d.mod, d.name, null, u, d.size, d.dir());
        }
        if (o instanceof JSONArray) {
            JSONArray r = (JSONArray) o; Uri u = Uri.parse(r.optString(0)); String n = r.optString(1);
            if ("file".equals(u.getScheme()) && u.getPath() != null) { File f = new File(u.getPath()); return new Thumbs.Src(Thumbs.Src.of(f).key, n, f, null, f.length(), false); }
            return new Thumbs.Src("r" + u, n, null, u, -1, false);
        }
        return null;
    }
    static String kind(String name) {
        String n = name.toLowerCase(Locale.ROOT);
        if (n.endsWith(".pdf")) return "PDF";
        if (PICS.matcher(n).matches()) return "PICTURE";
        if (n.endsWith(".cbz")) return "COMIC";
        if (MEDIA.matcher(n).matches()) return n.matches(".+\\.(mp4|m4v|webm|mkv|3gp|3g2|mov|mpe?g)$") ? "VIDEO" : "AUDIO";
        if (n.matches(".+\\.(epub|fb2|fbz|mobi|azw3?|prc|pdb)$") || n.endsWith(".fb2.zip")) return "E-BOOK";
        if (n.matches(".+\\.(zip|tar|tgz|gz)$")) return "ARCHIVE";
        if (n.matches(".+\\.(eml|mim|msg)$")) return "E-MAIL";
        if (n.matches(".+\\.(mht|mhtml|html?|xhtml|shtml)$")) return "WEB PAGE";
        if (n.matches(".+\\.(docx?|docm|dotx?|dotm|odt|ott|fodt|sxw|odg|otg|fodg|rtf)$")) return "DOCUMENT";
        if (n.matches(".+\\.(xlsx?|xlsm|xlt|xltx|xltm|ods|ots|fods|sxc)$")) return "SPREADSHEET";
        if (n.matches(".+\\.(pptx?|pptm|pps|ppsx|ppsm|pot|potx|potm|odp|otp|fodp|sxi)$")) return "SLIDES";
        return n.indexOf('.') < 0 ? "FILE" : "TEXT";
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        int p = Ui.dp(this, 16);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        chips = new LinearLayout(this); chips.setPadding(p, p / 2, p, 0);
        HorizontalScrollView hs = new HorizontalScrollView(this); hs.setHorizontalScrollBarEnabled(false); hs.addView(chips);
        root.addView(hs);
        grant = new Button(this); grant.setAllCaps(false); grant.setTextSize(15);
        grant.setText("Allow file access to browse all your documents, pictures and other files here, or use “+ Add folder” to pick just some folders\nLean Reader has no internet access, so your files never leave this device");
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
        grid.setOnItemLongClickListener((a, v, i, id) -> { actions(rows.get(i)); return true; });
        root.addView(grid, new LinearLayout.LayoutParams(-1, 0, 1));
        Ui.content(this, root);
        if (b != null && b.containsKey("crumbs")) { // started again after Android stopped the app: the same place
            dir = b.getString("dir") == null ? null : new File(b.getString("dir")); tree = b.getParcelable("tree", Uri.class);
            for (String c : b.getStringArray("crumbs")) crumbs.add(c.split("\n", 2));
            ArrayList<Uri> l = b.getParcelableArrayList("imgs", Uri.class); if (l != null) imgs = l;
            asked = b.getBoolean("asked");
        } else if (Environment.isExternalStorageManager()) { // land straight in the file browser
            String last = Ui.prefs(this).getString("dir", null);
            dir = last != null && new File(last).isDirectory() ? new File(last) : downloads();
        }
    }

    @Override protected void onSaveInstanceState(Bundle o) {
        super.onSaveInstanceState(o);
        o.putString("dir", dir == null ? null : dir.getPath()); o.putParcelable("tree", tree); o.putBoolean("asked", asked);
        o.putStringArray("crumbs", crumbs.stream().map(c -> c[0] + "\n" + c[1]).toArray(String[]::new));
        int[] all = around(imgs, 0); if (all[1] == imgs.size()) o.putParcelableArrayList("imgs", imgs); // (thousands: more than Android keeps)
    }
    @Override protected void onPause() { super.onPause(); Thumbs.pause(); }
    @Override protected void onResume() {
        super.onResume();
        if (asked && dir == null && tree == null && Environment.isExternalStorageManager()) { asked = false; dir = downloads(); }
        Ui.apply(this); refresh();
    }
    static File downloads() { return Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS); }
    void askAccess() {
        asked = true;
        try { startActivity(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:" + getPackageName()))); }
        catch (Exception e) { startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)); }
    }
    File parent() { return parentOf(dir, roots); }
    /** The folder above d, if it can be browsed (opened, not listed: a big folder takes a while to list); null at a storage root (one of roots). */
    static File parentOf(File d, List<String> roots) {
        if (d == null || roots.contains(d.getPath())) return null;
        File p = d.getParentFile();
        if (p == null) return null;
        try (java.nio.file.DirectoryStream<java.nio.file.Path> s = java.nio.file.Files.newDirectoryStream(p.toPath())) { return p; }
        catch (Exception e) { return null; }
    }
    static String label(File d) {
        return d.getPath().replace(Environment.getExternalStorageDirectory().getPath(), "Internal storage").replaceAll("^/+", "").replace("/", "  ›  ");
    }
    /** Up one folder; above a storage root or a picked folder's top: back to recent files. */
    void up() {
        if (tree != null) { if (crumbs.size() > 1) { crumbs.remove(crumbs.size() - 1); refresh(); grid.setSelection(0); } else { tree = null; refresh(); } return; }
        go(parent());
    }
    void go(File d) {
        dir = d; tree = null;
        if (d != null) Ui.prefs(this).edit().putString("dir", d.getPath()).apply();
        refresh(); grid.setSelection(0);
    }
    void goTree(Uri u, String name) {
        dir = null; tree = u; crumbs.clear();
        crumbs.add(new String[]{DocumentsContract.getTreeDocumentId(u), name});
        refresh(); grid.setSelection(0);
    }
    Uri docUri(String id) { return DocumentsContract.buildDocumentUriUsingTree(tree, id); }
    void click(Object o) {
        if (o instanceof Doc && tree == null) return;
        if (o == UP) up();
        else if (o instanceof File) { File f = (File) o; if (f.isDirectory()) go(f); else open(Uri.fromFile(f), f.getName(), false); }
        else if (o instanceof Doc) { Doc d = (Doc) o; if (d.dir()) { crumbs.add(new String[]{d.id, d.name}); refresh(); grid.setSelection(0); } else open(docUri(d.id), d.name, false); }
        else if (o instanceof JSONArray) open(Uri.parse(((JSONArray) o).optString(0)), ((JSONArray) o).optString(1), false);
    }
    /** Folders picked with the system picker: {uri, name}, still permitted. */
    ArrayList<String[]> trees() {
        ArrayList<String[]> out = new ArrayList<>();
        JSONArray a; try { a = new JSONArray(Ui.prefs(this).getString("trees", "[]")); } catch (Exception e) { a = new JSONArray(); }
        for (int i = 0; i < a.length(); i++) {
            JSONArray e = a.optJSONArray(i);
            if (e == null) continue;
            String u = e.optString(0);
            for (android.content.UriPermission p : getContentResolver().getPersistedUriPermissions()) if (p.getUri().toString().equals(u)) { out.add(new String[]{u, e.optString(1)}); break; }
        }
        return out;
    }
    void saveTrees(ArrayList<String[]> l) {
        JSONArray a = new JSONArray();
        for (String[] e : l) a.put(new JSONArray().put(e[0]).put(e[1]));
        Ui.prefs(this).edit().putString("trees", a.toString()).apply();
    }

    void refresh() {
        t = Ui.colors(this);
        boolean ok = Environment.isExternalStorageManager();
        if (!ok) dir = null;
        // places: Recent, Downloads, Documents, every storage volume, picked folders; the most specific match is highlighted
        ArrayList<Object[]> places = new ArrayList<>();
        places.add(new Object[]{"★ Recent", null});
        if (ok) {
            places.add(new Object[]{"Downloads", downloads()});
            places.add(new Object[]{"Documents", Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS)});
            roots.clear();
            for (StorageVolume v : getSystemService(StorageManager.class).getStorageVolumes())
                if (v.getDirectory() != null) { places.add(new Object[]{v.getDescription(this), v.getDirectory()}); roots.add(v.getDirectory().getPath()); }
        }
        int sel = tree != null ? -1 : 0, best = -1;
        for (int i = 1; i < places.size() && dir != null; i++) {
            String root = ((File) places.get(i)[1]).getPath();
            if ((dir.getPath() + "/").startsWith(root + "/") && root.length() > best) { best = root.length(); sel = i; }
        }
        chips.removeAllViews();
        for (int i = 0; i < places.size(); i++) { File d = (File) places.get(i)[1]; chip((CharSequence) places.get(i)[0], i == sel, () -> go(d), null); }
        for (String[] tr : trees()) {
            Uri u = Uri.parse(tr[0]);
            chip("📁 " + tr[1], u.equals(tree), () -> goTree(u, tr[1]), () -> new AlertDialog.Builder(this).setMessage("Remove “" + tr[1] + "” from this list? Its files are not touched.")
                    .setPositiveButton("Remove", (x, w) -> {
                        try { getContentResolver().releasePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION); } catch (Exception ignored) { }
                        ArrayList<String[]> l = trees(); l.removeIf(e -> e[0].equals(tr[0])); saveTrees(l);
                        if (u.equals(tree)) tree = null;
                        refresh();
                    }).setNegativeButton(android.R.string.cancel, null).show());
        }
        chip("+ Add folder", false, () -> startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), RQ_TREE), null);
        chip("Open with system picker…", false, this::pick, null);
        grant.setVisibility(ok ? View.GONE : View.VISIBLE);
        grant.setBackground(Ui.round(t[3], Ui.dp(this, 16))); grant.setTextColor(Ui.dark(t[3]) ? 0xFFFFFFFF : 0xFF000000);
        path.setTextColor(t[2]); empty.setTextColor(t[2]);
        int sort = sort(), my = ++listing;
        // Folders are listed in the background, so until the rows arrive the old ones stay. The rows of another place are
        // not shown meanwhile: drawing or tapping them would use this place's folder for another's rows.
        String where = tree != null ? "t" + tree + "\n" + crumbs.get(crumbs.size() - 1)[0] : dir != null ? "d" + dir.getPath() : "r";
        if (!where.equals(shown)) { shown = where; rows.clear(); adapter.notifyDataSetChanged(); empty.setText(""); }
        if (tree != null) { // a picked folder: asked of its app, in the background (a big folder takes a while)
            StringBuilder ps = new StringBuilder();
            for (String[] c : crumbs) ps.append(ps.length() == 0 ? "" : "  ›  ").append(c[1]);
            path.setText(ps + " · long-press for more");
            Uri tr = tree; String id = crumbs.get(crumbs.size() - 1)[0]; boolean up = crumbs.size() > 1;
            new Thread(() -> {
                ArrayList<Object> l = new ArrayList<>(); boolean bad = false;
                try (Cursor c = getContentResolver().query(DocumentsContract.buildChildDocumentsUriUsingTree(tr, id),
                        new String[]{Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED}, null, null, null)) {
                    while (c != null && c.moveToNext()) {
                        Doc d = new Doc(c.getString(0), c.getString(1) == null ? "?" : c.getString(1), c.getString(2), c.isNull(3) ? 0 : c.getLong(3), c.isNull(4) ? 0 : c.getLong(4));
                        if (d.dir() ? !d.name.startsWith(".") : listed(d.name)) l.add(d);
                    }
                } catch (Exception e) { bad = true; }
                l.sort(order(x -> ((Doc) x).dir(), x -> ((Doc) x).name, x -> ((Doc) x).mod, x -> ((Doc) x).size, sort));
                if (up) l.add(0, UP);
                boolean b0 = bad;
                runOnUiThread(() -> { if (b0 && my == listing) Ui.toast(this, "This folder can't be read any more; remove it and add it again"); show(my, l, "No folders or files this app opens here."); });
            }, "list").start();
        } else if (dir == null) {
            path.setText("Recent files · long-press for more");
            ArrayList<Object> l = new ArrayList<>();
            JSONArray r = Ui.recents(this);
            for (int i = 0; i < r.length(); i++) if (r.optJSONArray(i) != null) l.add(r.optJSONArray(i));
            show(my, l, ok ? "No recent files yet.\nPick a place above to browse your files." : "No recent files yet.\nAllow file access above, add a folder, or use “Open with system picker…”.");
        } else { // a folder on storage: listed in the background, each file's details read once
            path.setText(label(dir) + " · long-press for more");
            File d = dir; List<String> rs = new ArrayList<>(roots); // the background's own copy
            new Thread(() -> {
                File[] fs = d.listFiles(); ArrayList<Object> l = new ArrayList<>();
                if (fs != null) for (File f : fs) { File e = Entry.of(f); if (e.isDirectory() ? !e.getName().startsWith(".") : listed(e.getName())) l.add(e); }
                l.sort(order(x -> ((File) x).isDirectory(), x -> ((File) x).getName(), x -> ((File) x).lastModified(), x -> ((File) x).length(), sort));
                if (parentOf(d, rs) != null) l.add(0, UP);
                runOnUiThread(() -> show(my, l, "No folders or files this app opens here."));
            }, "list").start();
        }
        boolean want = dir != null || tree != null; // back gesture goes up a folder while browsing
        if (want != backOn) {
            backOn = want;
            if (want) getOnBackInvokedDispatcher().registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, back);
            else getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(back);
        }
    }
    /** The rows of listing my, if it is still the latest: all at once, so the list keeps its place (it is listed again on coming back). */
    void show(int my, List<Object> l, String none) {
        if (my != listing || Ui.gone(this)) return;
        rows.clear(); rows.addAll(l); adapter.notifyDataSetChanged();
        empty.setText(none);
    }
    /**
     * A file as listed: whether it is a folder, its size and date, read once (two calls to the file system) instead of
     * at every question (each goes through Android's storage layer, and sorting alone asks tens of times per file).
     */
    static final class Entry extends File {
        final boolean dir, file; final long len, mod;
        private Entry(String path, java.nio.file.attribute.BasicFileAttributes a, long mod) { super(path); dir = a.isDirectory(); file = a.isRegularFile(); len = a.size(); this.mod = mod; }
        static File of(File f) {
            // the date as File itself gives it (a second call): thumbnails are kept under the file's path, size and that date,
            // and the other way to read it may count fractions of a second differently
            try { return new Entry(f.getPath(), java.nio.file.Files.readAttributes(f.toPath(), java.nio.file.attribute.BasicFileAttributes.class), f.lastModified()); }
            catch (Exception e) { return f; } // asked of the file itself then
        }
        @Override public boolean isDirectory() { return dir; }
        @Override public boolean isFile() { return file; }
        @Override public long length() { return len; }
        @Override public long lastModified() { return mod; }
    }
    int sort() { return Ui.prefs(this).getInt("sort", Ui.prefs(this).getBoolean("byDate", false) ? 1 : 0) % 3; } // "byDate" was the old setting
    /** Folders first, then by name (A-Z), date (newest first) or size (largest first). */
    static <T> Comparator<T> order(java.util.function.Predicate<T> isDir, java.util.function.Function<T, String> name,
                                   java.util.function.ToLongFunction<T> date, java.util.function.ToLongFunction<T> size, int by) {
        return (x, y) -> isDir.test(x) != isDir.test(y) ? (isDir.test(x) ? -1 : 1)
                : by == 1 ? Long.compare(date.applyAsLong(y), date.applyAsLong(x)) : by == 2 && !isDir.test(x) ? Long.compare(size.applyAsLong(y), size.applyAsLong(x))
                : name.apply(x).compareToIgnoreCase(name.apply(y));
    }
    void chip(CharSequence label, boolean on, Runnable r, Runnable longPress) {
        Button c = new Button(this);
        c.setAllCaps(false); c.setText(label); c.setTextSize(14); c.setMinHeight(0); c.setMinimumHeight(0);
        int p = Ui.dp(this, 14); c.setPadding(p, 0, p, 0);
        c.setBackground(Ui.round(on ? t[3] : t[1], Ui.dp(this, 20)));
        c.setTextColor(on ? (Ui.dark(t[3]) ? 0xFFFFFFFF : 0xFF000000) : t[2]);
        c.setOnClickListener(v -> r.run());
        if (longPress != null) c.setOnLongClickListener(v -> { longPress.run(); return true; });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, Ui.dp(this, 40)); lp.setMargins(0, 0, Ui.dp(this, 8), 0);
        chips.addView(c, lp);
    }

    // ---------- long-press actions ----------
    void actions(Object o) {
        if (o == UP || o instanceof Doc && tree == null) return;
        ArrayList<CharSequence> labels = new ArrayList<>(); ArrayList<Runnable> acts = new ArrayList<>();
        if (o instanceof JSONArray) {
            Uri u = Uri.parse(((JSONArray) o).optString(0));
            labels.add("Open in new window"); acts.add(() -> open(u, ((JSONArray) o).optString(1), true));
            labels.add("Remove from recent files"); acts.add(() -> { forget(u.toString()); refresh(); Ui.toast(this, "Removed from recent files"); });
        } else if (o instanceof File) {
            File f = (File) o;
            if (!f.isDirectory()) { labels.add("Open in new window"); acts.add(() -> open(Uri.fromFile(f), f.getName(), true)); }
            labels.add("Rename…"); acts.add(() -> rename(f.getName(), n -> {
                File to = new File(f.getParentFile(), n);
                String err = renamed(f, to);
                if (err == null) moved(Uri.fromFile(f), Uri.fromFile(to), n, f.isDirectory() ? to : null);
                return err;
            }));
            labels.add("Delete…"); acts.add(() -> delete(f.getName(), f.isDirectory(), () -> {
                String[] in = f.isDirectory() ? f.list() : null;
                if (in != null && in.length > 0) return "Only empty folders can be deleted here";
                if (!f.delete()) return "Can't delete it";
                forget(Uri.fromFile(f).toString()); return null;
            }));
        } else if (o instanceof Doc) {
            Doc d = (Doc) o; Uri u = docUri(d.id);
            if (!d.dir()) { labels.add("Open in new window"); acts.add(() -> open(u, d.name, true)); }
            labels.add("Rename…"); acts.add(() -> rename(d.name, n -> {
                try { Uri to = DocumentsContract.renameDocument(getContentResolver(), u, n); moved(u, to == null ? u : to, n, null); return null; }
                catch (Exception e) { return "Can't rename it here"; }
            }));
            labels.add("Delete…"); acts.add(() -> delete(d.name, d.dir(), () -> {
                if (d.dir()) try (Cursor c = getContentResolver().query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, d.id), new String[]{Document.COLUMN_DOCUMENT_ID}, null, null, null)) {
                    if (c != null && c.getCount() > 0) return "Only empty folders can be deleted here";
                } catch (Exception e) { return "Can't read the folder"; }
                try { if (!DocumentsContract.deleteDocument(getContentResolver(), u)) return "Can't delete it"; } catch (Exception e) { return "Can't delete it here"; }
                forget(u.toString()); return null;
            }));
        }
        if (labels.isEmpty()) return;
        new AlertDialog.Builder(this).setItems(labels.toArray(new CharSequence[0]), (x, i) -> acts.get(i).run()).show();
    }
    /** Asks for a new name; do returns an error to show, or null when done. */
    void rename(String old, java.util.function.Function<String, String> doIt) {
        Ui.prompt(this, "Rename", old, null, v -> {
            String n = v == null ? "" : v.trim();
            if (n.isEmpty() || n.equals(old)) return;
            if (n.contains("/") || n.equals(".") || n.equals("..")) { Ui.toast(this, "A name can't contain “/”"); return; }
            String err = doIt.apply(n);
            Ui.toast(this, err != null ? err : "Renamed"); refresh();
        });
    }
    void delete(String name, boolean folder, java.util.function.Supplier<String> doIt) {
        new AlertDialog.Builder(this).setMessage("Delete " + (folder ? "the folder " : "") + "“" + name + "”? This can't be undone.")
                .setPositiveButton("Delete", (x, w) -> { String err = doIt.get(); Ui.toast(this, err != null ? err : "Deleted"); refresh(); })
                .setNegativeButton(android.R.string.cancel, null).show();
    }
    /** f renamed to to: null, or what went wrong. */
    static String renamed(File f, File to) {
        String a = f.getName(), b = to.getName(), none = f.isDirectory() ? "Can't rename this folder" : "Can't rename this file";
        if (to.exists() && sameFile(a, b, f.getParentFile().list())) {
            File t = new File(f.getParentFile(), b + "." + Long.toHexString(System.nanoTime())); // by way of another name: going straight to it would change nothing
            if (!f.renameTo(t)) return none;
            if (t.renameTo(to)) return null;
            t.renameTo(f); return none;
        }
        return to.exists() ? "There is already a file called " + b : f.renameTo(to) ? null : none;
    }
    /** Whether b is only another way to write a's name: Android's storage takes A and a for the same letter, and lists one of them. */
    static boolean sameFile(String a, String b, String[] listed) { return listed != null && a.equalsIgnoreCase(b) && !java.util.Arrays.asList(listed).contains(b); }
    /** What the app keeps about a document besides its place in the recent files is in files named by its address with one of these added: the document itself, its converted view, a spreadsheet, slides. */
    static final String[] KEPT = {"", "#converted", "#grid", "#slides"};
    /** Those files (.json: notes, bookmarks, position; .draft: changes not saved) of the document at key, there or not: two for each of KEPT. */
    static File[] kept(File dir, String key) {
        File[] out = new File[KEPT.length * 2];
        for (int i = 0; i < out.length; i++) out[i] = new File(dir, Integer.toHexString((key + KEPT[i / 2]).hashCode()) + (i % 2 == 0 ? ".json" : ".draft"));
        return out;
    }
    /** What is kept about the document at from, now for the one at to (what was left of an earlier file there goes): false if something could not be moved. */
    static boolean carry(File dir, String from, String to) {
        File[] a = kept(dir, from), b = kept(dir, to); boolean ok = true;
        if (!from.equals(to)) for (int i = 0; i < a.length; i++) if (a[i].exists() ? !a[i].renameTo(b[i]) : !b[i].delete() && b[i].exists()) ok = false;
        return ok;
    }
    /** Drops a deleted file from the recent files, with its notes, so a new file of the same name starts clean. */
    void forget(String key) {
        boolean ok = true;
        for (File f : kept(getFilesDir(), key)) if (!f.delete() && f.exists()) ok = false;
        if (!ok) Ui.toast(this, "Its notes could not be removed");
        JSONArray rec = Ui.recents(this), keep = new JSONArray();
        for (int k = 0; k < rec.length(); k++) if (rec.optJSONArray(k) != null && !key.equals(rec.optJSONArray(k).optString(0))) keep.put(rec.optJSONArray(k));
        Ui.saveRecents(this, keep);
    }
    /** key, the address of a file, after what is at from (this file, or a folder it is in) went to to; null if it is somewhere else. (A picked folder's app may write the path after it with %2F.) */
    static String follow(String key, String from, String to) {
        if (!key.startsWith(from)) return null;
        String rest = key.substring(from.length());
        return rest.isEmpty() || rest.startsWith("/") || rest.startsWith("%2F") ? to + rest : null;
    }
    /** A renamed file keeps its place in the recent files and its notes; the files in a renamed folder too (in: where that folder is now, if it is on storage). */
    void moved(Uri a, Uri b, String name, File in) {
        String from = a.toString(), to = b.toString(); File dir = getFilesDir(); boolean ok = carry(dir, from, to);
        JSONArray rec = Ui.recents(this);
        for (int k = 0; k < rec.length(); k++) {
            JSONArray e = rec.optJSONArray(k); String was = e == null ? "" : e.optString(0), now = follow(was, from, to);
            if (now == null) continue;
            if (!was.equals(from)) ok &= carry(dir, was, now);
            try { e.put(0, now); if (was.equals(from)) e.put(1, name); } catch (Exception ignored) { }
        }
        Ui.saveRecents(this, rec);
        if (!ok) Ui.toast(this, "Its notes could not be moved to the new name");
        if (in != null) new Thread(() -> { // the notes of the files in the folder that are not among the recent ones
            String[] l = dir.list(); if (l == null) return;
            java.util.Set<String> have = new java.util.HashSet<>(java.util.Arrays.asList(l));
            try (java.util.stream.Stream<java.nio.file.Path> all = java.nio.file.Files.walk(in.toPath())) {
                all.forEach(x -> {
                    String now = Uri.fromFile(x.toFile()).toString(), was = follow(now, to, from);
                    if (was != null) for (File f : kept(dir, was)) if (have.contains(f.getName())) { carry(dir, was, now); break; }
                });
            } catch (Exception ignored) { } // a folder that can't be read
        }, "notes").start();
    }

    // ---------- menu ----------
    @Override public boolean onCreateOptionsMenu(Menu m) {
        m.add(0, 1, 0, "Theme").setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM);
        m.add(0, 4, 0, "New text file…");
        m.add(0, 5, 0, "Pictures to PDF…");
        m.add(0, 2, 0, "Sort by: " + SORTS[sort()]);
        m.add(0, 3, 0, "About");
        return true;
    }
    @Override public boolean onOptionsItemSelected(MenuItem it) {
        int id = it.getItemId();
        if (id == 1) Ui.pickTheme(this);
        else if (id == 3) Ui.about(this);
        else if (id == 2) { Ui.prefs(this).edit().putInt("sort", (sort() + 1) % 3).apply(); invalidateOptionsMenu(); refresh(); Ui.toast(this, "Sorted by " + SORTS[sort()].toLowerCase(Locale.ROOT)); }
        else if (id == 4) newText();
        else if (id == 5) startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true), RQ_IMGS);
        else return super.onOptionsItemSelected(it);
        return true;
    }
    @Override public boolean onKeyDown(int k, KeyEvent e) {
        if (e.isCtrlPressed() && k == KeyEvent.KEYCODE_O) { pick(); return true; }
        if (e.isCtrlPressed() && k == KeyEvent.KEYCODE_N) { newText(); return true; }
        return super.onKeyDown(k, e);
    }
    /** New empty text file: in the folder being browsed, else wherever the system "save" screen puts it; opens ready to type. */
    void newText() {
        if (dir == null && tree == null) {
            startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("text/plain").putExtra(Intent.EXTRA_TITLE, "Notes.txt"), RQ_NEW);
            return;
        }
        Ui.prompt(this, "New text file", "Notes.txt", null, v -> {
            String n = v == null ? "" : v.trim();
            if (n.isEmpty()) return;
            if (n.contains("/")) { Ui.toast(this, "A name can't contain “/”"); return; }
            if (!n.contains(".")) n += ".txt";
            try {
                if (tree != null) {
                    Uri u = DocumentsContract.createDocument(getContentResolver(), docUri(crumbs.get(crumbs.size() - 1)[0]), ViewerActivity.mime(n), n);
                    if (u == null) throw new Exception();
                    refresh(); edit(u);
                } else {
                    File f = new File(dir, n);
                    if (f.exists()) { Ui.toast(this, "There is already a file called " + n); return; }
                    if (!f.createNewFile()) throw new Exception();
                    refresh(); edit(Uri.fromFile(f));
                }
            } catch (Exception e) { Ui.toast(this, "Can't create a file here"); }
        });
    }
    void edit(Uri u) { startActivity(new Intent(this, ViewerActivity.class).setData(u).putExtra("edit", true).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION)); }

    void pick() {
        startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), RQ_PICK); // any file: the viewer works out what it is
    }
    @Override protected void onActivityResult(int rq, int rs, Intent d) {
        if (rs != RESULT_OK || d == null) return;
        Uri u = d.getData();
        if (rq == RQ_IMGS) {
            imgs = new ArrayList<>();
            if (d.getClipData() != null) for (int i = 0; i < d.getClipData().getItemCount(); i++) imgs.add(d.getClipData().getItemAt(i).getUri());
            else if (u != null) imgs.add(u);
            if (!imgs.isEmpty()) startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/pdf").putExtra(Intent.EXTRA_TITLE, "Pictures.pdf"), RQ_IMGPDF);
            return;
        }
        if (u == null) return;
        if (rq == RQ_IMGPDF && imgs.isEmpty()) { new Thread(() -> Ui.dropEmpty(getContentResolver(), u)).start(); Ui.toast(this, "Pick the pictures again, please"); return; } // (the app was stopped meanwhile)
        if (rq == RQ_IMGPDF) { picturesPdf(new ArrayList<>(imgs), u); return; }
        if (rq == RQ_TREE) {
            try { getContentResolver().takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION); }
            catch (Exception e) { try { getContentResolver().takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION); } catch (Exception ignored) { } }
            String name = "Folder";
            try (Cursor c = getContentResolver().query(DocumentsContract.buildDocumentUriUsingTree(u, DocumentsContract.getTreeDocumentId(u)), new String[]{Document.COLUMN_DISPLAY_NAME}, null, null, null)) {
                if (c != null && c.moveToFirst() && c.getString(0) != null) name = c.getString(0);
            } catch (Exception ignored) { }
            ArrayList<String[]> l = trees(); String key = u.toString();
            l.removeIf(e -> e[0].equals(key)); l.add(new String[]{key, name}); saveTrees(l);
            goTree(u, name);
            return;
        }
        if (rq == RQ_NEW) {
            try { getContentResolver().takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION); } catch (Exception ignored) { }
            edit(u);
            return;
        }
        try { getContentResolver().takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION); } catch (Exception ignored) { }
        open(u, Ui.name(this, u), false);
    }
    /** Opens a file with the viewer for its type (see viewerClass). newWindow: its own task and window (a separate window in desktop windowing; beside this one in split screen). */
    void open(Uri u, String name, boolean newWindow) {
        boolean pic = name != null && PICS.matcher(name).matches();
        Intent i = viewer(this, u, name);
        if (pic) { // swipe through the pictures of the folder being browsed, in the order shown (at most 1,000 around this one)
            ArrayList<Uri> l = new ArrayList<>();
            for (Object o : rows)
                if (o instanceof File && PICS.matcher(((File) o).getName()).matches()) l.add(Uri.fromFile((File) o));
                else if (o instanceof Doc && !((Doc) o).dir() && PICS.matcher(((Doc) o).name).matches()) l.add(docUri(((Doc) o).id));
            int k = l.indexOf(u);
            if (k >= 0) { int[] r = around(l, k); i.putParcelableArrayListExtra("pics", new ArrayList<>(l.subList(r[0], r[1]))).putExtra("at", k - r[0]); }
        }
        if (newWindow) { // its own task and window; side by side only when the screen is already split
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_DOCUMENT | Intent.FLAG_ACTIVITY_MULTIPLE_TASK);
            if (isInMultiWindowMode()) i.addFlags(Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT);
        }
        startActivity(i);
    }

    /** {from, to} in l, around the one at k: as many addresses as Android hands to another screen at once (1 MB in all, and some scripts make them long): at most 1,000, of 300,000 characters. */
    static int[] around(List<?> l, int k) {
        int a = k, b = k; long room = 300_000;
        for (boolean on = true; on && b - a < 1000; ) {
            on = false;
            if (b < l.size() && (room -= l.get(b).toString().length()) >= 0) { b++; on = true; }
            if (a > 0 && b - a < 1000 && (room -= l.get(a - 1).toString().length()) >= 0) { a--; on = true; }
        }
        return new int[]{a, b};
    }

    // ---------- pictures to PDF ----------
    /** One page per picture, in the order picked: upright (EXIF), at most 2500 px, transparency on white, JPEG inside. */
    void picturesPdf(ArrayList<Uri> list, Uri dest) {
        Ui.toast(this, "Making a PDF of " + list.size() + (list.size() == 1 ? " picture…" : " pictures…"));
        new Thread(() -> {
            String err = null; int pages = 0;
            for (Uri u : list) if (Ui.sameFile(this, u, null, dest)) { runOnUiThread(() -> Ui.toast(this, "That is one of the pictures: save the PDF under another name")); return; } // (read while it is written)
            try (Ui.Out os = Ui.saveAs(getContentResolver(), dest)) {
                java.io.BufferedOutputStream b = new java.io.BufferedOutputStream(os, 1 << 16);
                pages = PdfLite.imagesPdf(list.size(), i -> jpeg(this, list.get(i)), b);
                b.flush();
                if (pages == 0) err = "none of the pictures could be read"; else os.done();
            } catch (Throwable e) { err = e.getMessage() != null ? e.getMessage() : e.toString(); }
            if (err != null) Ui.dropEmpty(getContentResolver(), dest); // (a file that was there before, and was not written to, stays)
            String m = err; int n = pages;
            runOnUiThread(() -> {
                if (Ui.gone(this)) return;
                if (m != null) { Ui.toast(this, "Can't make the PDF: " + m); return; }
                new AlertDialog.Builder(this).setMessage("Made a PDF with " + n + (n == 1 ? " page." : " pages.")).setNegativeButton("Close", null)
                        .setPositiveButton("Open it", (x, w) -> open(dest, "Pictures.pdf", false)).show();
            });
        }).start();
    }
    /** {JPEG bytes, width, height} of a picture, or null if it can't be read. */
    static Object[] jpeg(android.content.Context cx, Uri u) {
        try {
            Bitmap b = Ui.picture(cx, u, 2500), w = b;
            if (b.hasAlpha()) { w = Bitmap.createBitmap(b.getWidth(), b.getHeight(), Bitmap.Config.ARGB_8888); Canvas c = new Canvas(w); c.drawColor(Color.WHITE); c.drawBitmap(b, 0, 0, null); b.recycle(); }
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            w.compress(Bitmap.CompressFormat.JPEG, 88, bo);
            Object[] r = {bo.toByteArray(), w.getWidth(), w.getHeight()};
            w.recycle();
            return r;
        } catch (Throwable e) { return null; }
    }
}
