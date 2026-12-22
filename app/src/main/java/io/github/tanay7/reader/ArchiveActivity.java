package io.github.tanay7.reader;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.provider.DocumentsContract;
import android.text.format.Formatter;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.ListView;
import android.widget.TextView;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.List;
import java.util.zip.GZIPInputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Archives (.zip, .tar, .tar.gz / .tgz, .gz): lists the files inside. Tap one to open it with the right viewer,
 * long-press to save it anywhere, or extract everything into a folder. A plain .gz file opens its one file directly.
 */
public class ArchiveActivity extends Activity {
    static final int RQ_SAVE = 1, RQ_ALL = 2, ALL = 1;
    Uri uri; String name = ""; File local, work; boolean copied, keep; final android.os.ParcelFileDescriptor[] held = {null}; // held: the archive read in place
    ZipFile zip; RandomAccessFile tar;
    final List<Object[]> entries = new ArrayList<>(); // {name, size, ZipEntry or tar data offset}
    Object[] saving; boolean opening; ListView lv; TextView empty; int[] t;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Intent in = getIntent();
        uri = in.getData();
        if (uri == null && Intent.ACTION_SEND.equals(in.getAction())) uri = in.getParcelableExtra(Intent.EXTRA_STREAM, Uri.class);
        if (uri == null) { finish(); return; }
        name = Ui.name(this, uri);
        setTitle(name);
        if (getActionBar() != null) getActionBar().setDisplayHomeAsUpEnabled(true);
        t = Ui.colors(this);
        work = new File(getCacheDir(), "archive-" + Integer.toHexString(uri.toString().hashCode()));
        lv = new ListView(this); lv.setBackgroundColor(t[0]);
        empty = new TextView(this); empty.setText("Opening…"); empty.setTextColor(t[2]); empty.setTextSize(16); empty.setPadding(Ui.dp(this, 24), Ui.dp(this, 24), Ui.dp(this, 24), 0);
        lv.setEmptyView(empty);
        android.widget.FrameLayout f = new android.widget.FrameLayout(this); f.addView(lv); f.addView(empty);
        lv.setAdapter(new BaseAdapter() {
            @Override public int getCount() { return entries.size(); }
            @Override public Object getItem(int i) { return entries.get(i); }
            @Override public long getItemId(int i) { return i; }
            @Override public View getView(int i, View v, ViewGroup p) {
                TextView tv = v instanceof TextView ? (TextView) v : new TextView(ArchiveActivity.this);
                int pad = Ui.dp(ArchiveActivity.this, 16);
                tv.setPadding(pad, pad * 3 / 4, pad, pad * 3 / 4); tv.setTextColor(t[2]); tv.setTextSize(16);
                Object[] e = entries.get(i);
                tv.setText(e[0] + "\n" + Formatter.formatShortFileSize(ArchiveActivity.this, (Long) e[1]));
                return tv;
            }
        });
        lv.setOnItemClickListener((p, v, i, id) -> open(entries.get(i)));
        lv.setOnItemLongClickListener((p, v, i, id) -> { saving = entries.get(i); create(RQ_SAVE, ViewerActivity.mime((String) saving[0]), Archives.safeName((String) saving[0])); return true; });
        Ui.content(this, f);
        new Thread(this::load, "archive").start();
    }
    void create(int rq, String type, String title) {
        startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(type).putExtra(Intent.EXTRA_TITLE, title), rq);
    }

    /** Lists the archive: ZIP files in place, tar files after unpacking gzip; a lone gzip-ed file opens at once. */
    void load() {
        try {
            work.mkdirs();
            if ("file".equals(uri.getScheme())) local = new File(uri.getPath());
            else if ((local = Ui.inPlace(this, uri, held)) == null) { local = new File(work, "archive"); copied = true; try (InputStream in = getContentResolver().openInputStream(uri); OutputStream os = new FileOutputStream(local)) { in.transferTo(os); } }
            String kind = sniff(local);
            if (kind.equals("gzip")) {
                File out = new File(work, "unpacked");
                long total = Math.max(1, local.length()); long[] done = {0, 0}; // bytes read, time of the last progress
                InputStream raw = new java.io.FilterInputStream(new java.io.FileInputStream(local)) { // a big file takes a while: say how far it got
                    @Override public int read(byte[] b, int o, int n) throws IOException {
                        int r = super.read(b, o, n);
                        long now = System.nanoTime();
                        if (r > 0 && now - done[1] > 250_000_000L) { done[1] = now; int pct = (int) ((done[0] += r) * 100 / total); runOnUiThread(() -> empty.setText("Unpacking… " + pct + "%")); }
                        else if (r > 0) done[0] += r;
                        return r;
                    }
                };
                try (InputStream in = new GZIPInputStream(raw, 1 << 16); OutputStream os = new FileOutputStream(out)) { in.transferTo(os); }
                if (copied) local.delete();
                local = out; copied = true;
                if (!isTar(local)) { // one file, not a tar archive: open it
                    String inner = name.replaceAll("(?i)\\.(gz|gzip)$", "");
                    if (inner.equals(name)) inner = name + ".out";
                    File f = new File(work, Archives.safeName(inner));
                    if (!local.renameTo(f)) throw new IOException("can't unpack it");
                    keep = true; // the viewer reads it after this screen has closed
                    runOnUiThread(() -> { startActivity(MainActivity.viewer(this, Uri.fromFile(f), f.getName()).putExtra("temp", true)); finish(); });
                    return;
                }
                kind = "tar";
            }
            List<Object[]> l = new ArrayList<>();
            if (kind.equals("zip")) {
                try { zip = new ZipFile(local, StandardCharsets.UTF_8); list(l); }
                catch (IllegalArgumentException | java.util.zip.ZipException e) { // names in an older archive's code page
                    if (zip != null) zip.close();
                    l.clear(); zip = new ZipFile(local, Charset.forName("IBM437")); list(l);
                }
            } else if (kind.equals("tar") || isTar(local)) {
                tar = new RandomAccessFile(local, "r");
                for (Object[] e : Archives.tar(tar)) if (!Archives.clutter((String) e[0])) l.add(e);
            } else throw new IOException("this isn't an archive this app can open (ZIP, tar or gzip)");
            l.sort((a, c) -> Archives.natural((String) a[0], (String) c[0]));
            runOnUiThread(() -> {
                if (isDestroyed()) { closeFiles(); return; } // closed while loading
                entries.addAll(l);
                ((BaseAdapter) lv.getAdapter()).notifyDataSetChanged();
                empty.setText("This archive is empty.");
                setTitle(name + "  ·  " + l.size() + (l.size() == 1 ? " file" : " files"));
                invalidateOptionsMenu();
            });
        } catch (Exception | OutOfMemoryError e) {
            String m = msg(e); // Java refuses an archive with encrypted entries as it opens it
            runOnUiThread(() -> { if (isDestroyed()) { closeFiles(); return; } Ui.toast(this, "Can't open: " + m); finish(); });
        }
    }
    void closeFiles() { try { if (zip != null) zip.close(); if (tar != null) tar.close(); if (held[0] != null) held[0].close(); } catch (IOException ignored) { } }
    void list(List<Object[]> l) {
        for (Enumeration<? extends ZipEntry> en = zip.entries(); en.hasMoreElements(); ) {
            ZipEntry e = en.nextElement();
            if (!e.isDirectory() && !Archives.clutter(e.getName())) l.add(new Object[]{e.getName(), Math.max(0, e.getSize()), e});
        }
    }
    static String sniff(File f) throws IOException {
        byte[] h = new byte[2048]; int n;
        try (InputStream in = new java.io.FileInputStream(f)) { n = in.readNBytes(h, 0, h.length); }
        return Docs.sniff(h, n);
    }
    static boolean isTar(File f) throws IOException {
        byte[] h = new byte[512];
        try (InputStream in = new java.io.FileInputStream(f)) { return in.readNBytes(h, 0, 512) == 512 && Docs.at(h, 512, 257, "ustar"); }
    }
    InputStream stream(Object[] e) throws IOException {
        return zip != null ? zip.getInputStream((ZipEntry) e[2]) : Archives.part(tar, (Long) e[2], (Long) e[1]);
    }
    /** Unpacks one file into the cache and opens it with the viewer for its type; one at a time (a second tap while a large one unpacks: nothing). */
    void open(Object[] e) {
        if (opening) return;
        opening = true;
        if ((Long) e[1] > 20 << 20) Ui.toast(this, "Unpacking…");
        new Thread(() -> {
            try {
                File dir = new File(work, "open"); dir.mkdirs();
                File f = new File(dir, Archives.safeName((String) e[0]));
                try (InputStream in = stream(e); OutputStream os = new FileOutputStream(f)) { in.transferTo(os); }
                runOnUiThread(() -> { opening = false; if (!Ui.gone(this)) startActivity(MainActivity.viewer(this, Uri.fromFile(f), f.getName()).putExtra("temp", true)); });
            } catch (Exception | OutOfMemoryError x) { String m = msg(x); runOnUiThread(() -> { opening = false; if (!Ui.gone(this)) Ui.toast(this, "Can't open: " + m); }); }
        }).start();
    }
    static String msg(Throwable x) { String m = Ui.why(x); return m.toLowerCase(java.util.Locale.ROOT).contains("encrypt") ? "this archive is password-protected" : m; }

    @Override public boolean onCreateOptionsMenu(Menu m) {
        if (!entries.isEmpty()) ViewerActivity.item(m, ALL, "Extract all to a folder…", false);
        return true;
    }
    @Override public boolean onOptionsItemSelected(MenuItem it) {
        if (it.getItemId() == android.R.id.home) { finish(); return true; }
        if (it.getItemId() == ALL) { startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), RQ_ALL); return true; }
        return super.onOptionsItemSelected(it);
    }
    @Override protected void onActivityResult(int rq, int rs, Intent d) {
        if (rs != RESULT_OK || d == null || d.getData() == null) return;
        Uri out = d.getData();
        if (rq == RQ_ALL && entries.isEmpty() || rq == RQ_SAVE && saving == null) { // the app was stopped while the system's screen was open, and has started again
            Ui.toast(this, "Not saved: please try again once the archive shows");
            if (rq == RQ_SAVE) new Thread(() -> Ui.dropEmpty(getContentResolver(), out)).start();
        } else if (rq == RQ_SAVE) {
            Object[] e = saving;
            new Thread(() -> {
                String err = null;
                if (Ui.sameFile(this, uri, null, out)) { runOnUiThread(() -> Ui.toast(this, "That is the archive that is open here: save under another name")); return; } // (read while it is written)
                try (InputStream in = stream(e); Ui.Out os = Ui.saveAs(getContentResolver(), out)) { in.transferTo(os); os.done(); } catch (Exception | OutOfMemoryError x) { err = msg(x); }
                if (err != null) Ui.dropEmpty(getContentResolver(), out); // (a file that was there before, and was not written to, stays)
                String m = err == null ? "Saved" : "Save failed: " + err;
                runOnUiThread(() -> Ui.toast(this, m));
            }).start();
        } else if (rq == RQ_ALL) extractAll(out);
    }
    /** Everything into a new folder (named after the archive) inside the picked one, keeping the archive's folders. */
    void extractAll(Uri tree) {
        Ui.toast(this, "Extracting " + entries.size() + " files…");
        List<Object[]> all = new ArrayList<>(entries);
        new Thread(() -> {
            int done = 0; String err = null;
            try {
                Uri root = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree));
                Uri top = DocumentsContract.createDocument(getContentResolver(), root, DocumentsContract.Document.MIME_TYPE_DIR, name.replaceAll("(?i)(\\.tar)?\\.(zip|tar|tgz|gz)$", ""));
                if (top == null) throw new IOException("can't create a folder there");
                HashMap<String, Uri> dirs = new HashMap<>();
                for (Object[] e : all) {
                    List<String> p = Archives.safePath((String) e[0]);
                    if (p.isEmpty()) continue;
                    Uri parent = top; StringBuilder path = new StringBuilder();
                    for (int i = 0; i + 1 < p.size(); i++) {
                        path.append(p.get(i)).append('/');
                        Uri dd = dirs.get(path.toString());
                        if (dd == null) { dd = DocumentsContract.createDocument(getContentResolver(), parent, DocumentsContract.Document.MIME_TYPE_DIR, p.get(i)); dirs.put(path.toString(), dd); }
                        if (dd == null) throw new IOException("can't create folder " + path);
                        parent = dd;
                    }
                    String fn = p.get(p.size() - 1);
                    Uri f = DocumentsContract.createDocument(getContentResolver(), parent, ViewerActivity.mime(fn), fn);
                    if (f == null) throw new IOException("can't create " + fn);
                    try (InputStream in = stream(e); Ui.Out os = Ui.saveAs(getContentResolver(), f)) { in.transferTo(os); os.done(); }
                    done++;
                }
            } catch (Exception | OutOfMemoryError x) { err = msg(x); }
            String m = err == null ? "Extracted " + done + (done == 1 ? " file" : " files") : "Stopped after " + done + " files: " + err;
            runOnUiThread(() -> Ui.toast(this, m));
        }).start();
    }
    @Override protected void onDestroy() {
        super.onDestroy();
        closeFiles();
        if (isFinishing() && !keep) new Thread(() -> delete(work)).start(); // the unpacked copies (open viewers keep what they already read)
    }
    static void delete(File f) { File[] l = f.listFiles(); if (l != null) for (File c : l) delete(c); f.delete(); }
}
