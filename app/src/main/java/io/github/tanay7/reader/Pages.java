package io.github.tanay7.reader;

import android.app.AlertDialog;
import android.app.Dialog;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.pdf.PdfRenderer;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.util.LruCache;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.widget.AbsListView;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.TreeSet;

/**
 * Page grid: thumbnails to jump to a page, and page tools (rotate, delete, reorder, blank pages, add other PDFs) whose
 * result is saved as a new PDF, all pages or only the selected ones (extract). Nothing changes in the open file.
 */
final class Pages {
    final ViewerActivity a; final PdfView pv; final int[] th;
    final ArrayList<int[]> spec = new ArrayList<>();    // {source, page (-1 = blank), extra rotation}
    final ArrayList<Object[]> srcs = new ArrayList<>(); // {name, PdfRenderer, ParcelFileDescriptor, page count}; 0 = this document
    final TreeSet<Integer> picked = new TreeSet<>();
    final HashSet<String> loading = new HashSet<>();
    final LruCache<String, Bitmap> thumbs = new LruCache<String, Bitmap>(32 << 20) { @Override protected int sizeOf(String k, Bitmap b) { return b.getAllocationByteCount(); } };
    final int cellW, cellH;
    volatile int lo, hi = 40;
    boolean changed, extract;
    int saving; final ArrayList<Object[]> held = new ArrayList<>(); // saves in progress keep the added PDFs open until they finish
    Dialog d; GridView grid; BaseAdapter ad; TextView title;

    Pages(ViewerActivity a, PdfView pv) {
        this.a = a; this.pv = pv; th = Ui.colors(a);
        cellW = Ui.dp(a, 112); cellH = Ui.dp(a, 150);
        srcs.add(new Object[]{a.name, null, null, pv.n});
        for (int i = 0; i < pv.n; i++) spec.add(new int[]{0, i, 0});
    }

    void show() {
        d = new Dialog(a, android.R.style.Theme_DeviceDefault_DayNight);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        int p = Ui.dp(a, 12);
        LinearLayout root = new LinearLayout(a); root.setOrientation(LinearLayout.VERTICAL); root.setBackgroundColor(th[0]);
        LinearLayout top = new LinearLayout(a); top.setGravity(Gravity.CENTER_VERTICAL); top.setPadding(p, p / 2, p / 2, p / 2); top.setBackgroundColor(th[1]);
        title = new TextView(a); title.setTextColor(th[2]); title.setTextSize(15);
        top.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        top.addView(button("✕  Close", v -> leave()));
        root.addView(top);
        grid = new GridView(a);
        grid.setNumColumns(GridView.AUTO_FIT); grid.setColumnWidth(cellW); grid.setStretchMode(GridView.STRETCH_SPACING_UNIFORM);
        grid.setVerticalSpacing(p); grid.setHorizontalSpacing(p / 2); grid.setPadding(p, p, p, p); grid.setClipToPadding(false);
        grid.setAdapter(ad = new BaseAdapter() {
            @Override public int getCount() { return spec.size(); }
            @Override public Object getItem(int i) { return spec.get(i); }
            @Override public long getItemId(int i) { return i; }
            @Override public View getView(int i, View v, ViewGroup g) { return cell(i, v); }
        });
        grid.setOnScrollListener(new AbsListView.OnScrollListener() {
            @Override public void onScrollStateChanged(AbsListView v, int s) { }
            @Override public void onScroll(AbsListView v, int first, int count, int total) { lo = first; hi = first + count; }
        });
        grid.setOnItemClickListener((x, v, i, id) -> {
            int[] e = spec.get(i);
            if (picked.isEmpty() && !changed && e[0] == 0 && e[1] >= 0) { d.dismiss(); pv.jump(e[1]); return; } // plain grid: a tap opens the page
            if (!picked.remove(i)) picked.add(i);
            refresh();
        });
        grid.setOnItemLongClickListener((x, v, i, id) -> { if (!picked.remove(i)) picked.add(i); refresh(); return true; });
        root.addView(grid, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout tools = new LinearLayout(a); tools.setPadding(p / 2, p / 2, p / 2, p / 2);
        tools.addView(button("Select all", v -> { if (picked.size() == spec.size()) picked.clear(); else for (int i = 0; i < spec.size(); i++) picked.add(i); refresh(); }));
        tools.addView(button("↻ Rotate", v -> rotate(90)));
        tools.addView(button("↺ Rotate", v -> rotate(270)));
        tools.addView(button("Delete", v -> delete()));
        tools.addView(button("◀ Earlier", v -> move(-1)));
        tools.addView(button("Later ▶", v -> move(1)));
        tools.addView(button("+ Blank page", v -> blank()));
        tools.addView(button("+ Add PDF…", v -> a.startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("application/pdf").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true), ViewerActivity.RQ_MERGE)));
        tools.addView(button("Save as new PDF…", v -> askSave()));
        HorizontalScrollView hs = new HorizontalScrollView(a); hs.addView(tools); hs.setBackgroundColor(th[1]);
        root.addView(hs);
        root.setOnApplyWindowInsetsListener((v, in) -> {
            Insets i = in.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            v.setPadding(i.left, i.top, i.right, i.bottom);
            return WindowInsets.CONSUMED;
        });
        d.setContentView(root);
        d.setOnDismissListener(x -> close());
        d.getOnBackInvokedDispatcher().registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::leave);
        refresh();
        d.show();
        grid.setSelection(Math.max(0, pv.curPage() - 2));
    }
    /** Closes the grid; unsaved page changes are only dropped after asking. */
    void leave() {
        if (!changed) { d.dismiss(); return; }
        new AlertDialog.Builder(a).setMessage("Your page changes are not saved yet.").setPositiveButton("Save as new PDF…", (x, w) -> askSave())
                .setNegativeButton("Discard", (x, w) -> d.dismiss()).setNeutralButton(android.R.string.cancel, null).show();
    }
    Button button(String label, View.OnClickListener l) {
        Button b = new Button(a); b.setAllCaps(false); b.setText(label); b.setTextSize(14); b.setTextColor(th[2]);
        b.setBackground(Ui.round(th[0], Ui.dp(a, 18))); b.setMinHeight(0); b.setMinimumHeight(0);
        int p = Ui.dp(a, 14); b.setPadding(p, 0, p, 0); b.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, Ui.dp(a, 40)); lp.setMargins(Ui.dp(a, 4), 0, Ui.dp(a, 4), 0); b.setLayoutParams(lp);
        return b;
    }
    static String count(int n) { return n + (n == 1 ? " page" : " pages"); }
    void refresh() {
        title.setText(count(spec.size()) + (picked.isEmpty() ? (changed ? " · changed, not saved yet" : " · tap to open · long-press to select") : " · " + picked.size() + " selected"));
        ad.notifyDataSetChanged();
    }
    View cell(int i, View v) {
        FrameLayout f; ImageView iv; TextView t;
        if (v == null) {
            f = new FrameLayout(a); f.setLayoutParams(new AbsListView.LayoutParams(cellW, cellH));
            iv = new ImageView(a); iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-1, -1); int m = Ui.dp(a, 6); lp.setMargins(m, m, m, Ui.dp(a, 24)); f.addView(iv, lp);
            t = new TextView(a); t.setTextSize(12); t.setGravity(Gravity.CENTER); t.setSingleLine();
            f.addView(t, new FrameLayout.LayoutParams(-1, Ui.dp(a, 22), Gravity.BOTTOM));
        } else { f = (FrameLayout) v; iv = (ImageView) f.getChildAt(0); t = (TextView) f.getChildAt(1); }
        int[] e = spec.get(i); boolean on = picked.contains(i);
        f.setBackground(Ui.round(on ? th[3] : th[1], Ui.dp(a, 10)));
        t.setTextColor(on ? (Ui.dark(th[3]) ? Color.WHITE : Color.BLACK) : th[2]);
        t.setText(e[1] < 0 ? "blank" : (e[1] + 1) + (e[0] == 0 ? "" : " · " + srcs.get(e[0])[0]) + (e[2] != 0 ? "  ↻" + e[2] + "°" : ""));
        iv.setRotation(e[2]);
        float s = e[2] % 180 == 0 ? 1 : (cellW - Ui.dp(a, 12)) / (float) (cellH - Ui.dp(a, 30)); // a turned thumbnail still fits its cell
        iv.setScaleX(s); iv.setScaleY(s);
        if (e[1] < 0) { iv.setImageBitmap(null); iv.setBackgroundColor(Color.WHITE); return f; }
        iv.setBackgroundColor(Color.TRANSPARENT);
        String key = e[0] + ":" + e[1];
        Bitmap b = thumbs.get(key);
        iv.setImageBitmap(b);
        if (b == null) load(i, e[0], e[1], key);
        return f;
    }
    /** Renderer thread: one thumbnail, skipped if its cell has scrolled far away meanwhile. */
    void load(int pos, int src, int page, String key) {
        if (!loading.add(key)) return;
        PdfRenderer r = src == 0 ? pv.pdf : (PdfRenderer) srcs.get(src)[1];
        int w = cellW - Ui.dp(a, 12);
        if (!pv.bg(() -> {
            Bitmap b = null;
            if (pos >= lo - 12 && pos <= hi + 12 && r != null) try (PdfRenderer.Page p = r.openPage(page)) {
                int h = Math.max(1, Math.round(w * p.getHeight() / Math.max(1f, p.getWidth())));
                b = Bitmap.createBitmap(w, Math.min(h, w * 4), Bitmap.Config.ARGB_8888); b.eraseColor(Color.WHITE);
                p.render(b, null, null, PdfView.PARAMS);
            } catch (Exception | OutOfMemoryError ignored) { b = null; }
            Bitmap res = b;
            pv.ui.post(() -> { loading.remove(key); if (res != null) { thumbs.put(key, res); if (d != null && d.isShowing()) ad.notifyDataSetChanged(); } });
        })) loading.remove(key);
    }
    boolean need() { if (picked.isEmpty()) { Ui.toast(a, "Long-press pages to select them first"); return false; } return true; }
    void rotate(int deg) { if (!need()) return; for (int i : picked) spec.get(i)[2] = (spec.get(i)[2] + deg) % 360; changed = true; refresh(); }
    void delete() {
        if (!need()) return;
        for (int i : picked.descendingSet()) spec.remove(i);
        picked.clear(); changed = true; refresh();
    }
    /** Moves the selected pages one place earlier (-1) or later (1), keeping them selected. */
    void move(int dir) {
        if (!need()) return;
        ArrayList<Integer> order = new ArrayList<>(dir < 0 ? picked : picked.descendingSet());
        TreeSet<Integer> now = new TreeSet<>();
        for (int i : order) {
            int j = i + dir;
            if (j < 0 || j >= spec.size() || now.contains(j)) { now.add(i); continue; }
            int[] x = spec.get(i); spec.set(i, spec.get(j)); spec.set(j, x); now.add(j);
        }
        picked.clear(); picked.addAll(now); changed = true; refresh();
    }
    void blank() {
        int at = picked.isEmpty() ? spec.size() : picked.last() + 1;
        spec.add(at, new int[]{-1, -1, 0});
        TreeSet<Integer> now = new TreeSet<>(); for (int i : picked) now.add(i >= at ? i + 1 : i);
        picked.clear(); picked.addAll(now); changed = true; refresh();
        grid.smoothScrollToPosition(at);
    }
    /** Adds other PDFs' pages at the end (renderer thread opens them; password-protected ones are skipped). */
    void add(List<Uri> uris) {
        for (Uri u : uris) {
            String name = Ui.name(a, u);
            pv.bg(() -> {
                ParcelFileDescriptor f = null; PdfRenderer r = null; String err = null;
                try {
                    f = a.getContentResolver().openFileDescriptor(u, "r");
                    if (f != null && f.getStatSize() < 0) { // an app that only streams it: Android's renderer needs a file it can read at any place
                        f.close(); File t = File.createTempFile("add", ".pdf", a.getCacheDir());
                        try {
                            try (InputStream in = a.getContentResolver().openInputStream(u); OutputStream o = new FileOutputStream(t)) { if (in == null) throw new IOException("unreadable"); in.transferTo(o); }
                            f = ParcelFileDescriptor.open(t, ParcelFileDescriptor.MODE_READ_ONLY);
                        } finally { t.delete(); } // still readable through f until that is closed
                    }
                    r = new PdfRenderer(f);
                }
                catch (SecurityException e) { err = name + " is password-protected: open it, then save a copy without a password first"; }
                catch (Exception e) { err = "Can't open " + name; }
                if (err != null) try { if (f != null) f.close(); } catch (IOException ignored) { }
                PdfRenderer rr = r; ParcelFileDescriptor ff = f; String m = err;
                pv.end.post(() -> {
                    if (m != null) { Ui.toast(a, m); return; }
                    if (d == null || !d.isShowing()) { closeLater(rr, ff); return; }
                    int k = srcs.size(), c = rr.getPageCount();
                    srcs.add(new Object[]{name, rr, ff, c});
                    for (int i = 0; i < c; i++) spec.add(new int[]{k, i, 0});
                    changed = true; refresh(); grid.smoothScrollToPosition(spec.size() - 1);
                });
            });
        }
    }
    void askSave() {
        if (spec.isEmpty()) { Ui.toast(a, "No pages left to save"); return; }
        if (picked.isEmpty()) { extract = false; a.create(ViewerActivity.RQ_PAGES, "application/pdf", a.base() + (changed ? "-edited" : "-copy") + ".pdf"); return; }
        new AlertDialog.Builder(a).setTitle("Save as new PDF")
                .setItems(new CharSequence[]{"The whole document (" + count(spec.size()) + ")", "Only the selection (" + count(picked.size()) + ")"}, (x, w) -> {
                    extract = w == 1;
                    a.create(ViewerActivity.RQ_PAGES, "application/pdf", a.base() + (extract ? "-extract" : "-edited") + ".pdf");
                }).show();
    }
    /**
     * Writes the new PDF: this document comes with its form entries, text edits and annotations (as page content) and
     * without password protection; added PDFs are first rewritten by Android's own engine, also without password.
     */
    void save(Uri dest) {
        for (Object[] s : srcs) if (s[2] != null && Ui.sameFile(a, null, (ParcelFileDescriptor) s[2], dest)) { // (its pages are shown here from that file)
            Ui.toast(a, "That is one of the PDFs added here: save under another name"); return;
        }
        ArrayList<int[]> list = new ArrayList<>(); ArrayList<Object[]> ss = new ArrayList<>(srcs); // closing the grid meanwhile must not change these
        if (extract) for (int i : picked) list.add(spec.get(i).clone()); else for (int[] e : spec) list.add(e.clone());
        Ui.toast(a, "Saving " + count(list.size()) + "…");
        saving++;
        pv.saveTo(true, true, (base, msg) -> {
            if (base == null) { saved(); fail(dest, msg); return; }
            ArrayList<File> tmp = new ArrayList<>(); tmp.add(base);
            if (!pv.bg(() -> { // renderer thread: copies of the added PDFs without password protection
                String err = null; File[] copies = new File[ss.size()];
                try {
                    for (int k = 1; k < ss.size(); k++) {
                        boolean used = false; for (int[] e : list) used |= e[0] == k;
                        if (!used) continue;
                        File f = File.createTempFile("merge", ".pdf", a.getCacheDir()); tmp.add(f); copies[k] = f;
                        try (ParcelFileDescriptor o = ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_WRITE | ParcelFileDescriptor.MODE_TRUNCATE)) { ((PdfRenderer) ss.get(k)[1]).write(o, true); }
                    }
                } catch (Exception e) { err = e.getMessage(); }
                String e0 = err;
                new Thread(() -> { // parsing and copying can take a while on a big file: off the renderer thread
                    String e1 = e0; int pages = 0;
                    try {
                        if (e1 != null) throw new IOException(e1);
                        ArrayList<PdfLite> docs = new ArrayList<>();
                        for (int k = 0; k < ss.size(); k++) {
                            File f = k == 0 ? base : copies[k];
                            PdfLite L = f == null ? null : new PdfLite(PdfView.read(f));
                            if (L != null && L.pages.size() != (Integer) ss.get(k)[3]) throw new IOException("the page list of " + ss.get(k)[0] + " could not be read");
                            docs.add(L);
                        }
                        ArrayList<Object[]> sp = new ArrayList<>(); float w = 595, h = 842;
                        for (int[] e : list) {
                            if (e[1] < 0) { sp.add(new Object[]{null, w, h}); continue; } // a blank page takes the size of the page before it
                            PdfLite L = docs.get(e[0]); float[] g = L.geom(e[1]);
                            boolean turned = ((int) g[4] + e[2]) % 180 != 0;
                            w = turned ? g[3] - g[1] : g[2] - g[0]; h = turned ? g[2] - g[0] : g[3] - g[1];
                            sp.add(new Object[]{L, e[1], e[2]});
                        }
                        try (Ui.Out raw = Ui.saveAs(a.getContentResolver(), dest); OutputStream os = new BufferedOutputStream(raw, 1 << 16)) { pages = PdfLite.assemble(sp, os); os.flush(); raw.done(); }
                    } catch (Throwable t) { e1 = t.getMessage() == null ? t.toString() : t.getMessage(); }
                    for (File f : tmp) f.delete();
                    String fe = e1; int np = pages;
                    pv.end.post(() -> {
                        saved();
                        if (fe != null) { fail(dest, "Save failed: " + fe); return; }
                        if (Ui.gone(a)) return;
                        changed = false; if (d != null && d.isShowing()) refresh();
                        new AlertDialog.Builder(a).setMessage("Saved a new PDF with " + count(np) + "." + (msg == null ? "" : "\n\n" + msg)).setNegativeButton("Close", null)
                                .setPositiveButton("Open it", (x, y) -> a.startActivity(new Intent(a, ViewerActivity.class).setData(dest)
                                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION))).show();
                    });
                }, "pages-save").start();
            })) { saved(); for (File f : tmp) f.delete(); fail(dest, null); } // the document was closed meanwhile
        });
    }
    void fail(Uri dest, String msg) {
        Ui.dropEmpty(a.getContentResolver(), dest); // no empty file left behind (what a save that began left is gone already; a file that was there before stays)
        Ui.toast(a, msg == null ? "Save failed" : msg);
    }
    /** A save has finished: the added PDFs of a grid closed meanwhile can be closed now. */
    void saved() {
        if (--saving > 0) return;
        for (Object[] x : held) closeLater((PdfRenderer) x[1], (ParcelFileDescriptor) x[2]);
        held.clear();
    }
    void close() {
        for (int k = 1; k < srcs.size(); k++) if (saving > 0) held.add(srcs.get(k)); else closeLater((PdfRenderer) srcs.get(k)[1], (ParcelFileDescriptor) srcs.get(k)[2]);
        while (srcs.size() > 1) srcs.remove(srcs.size() - 1);
        thumbs.evictAll();
        if (a.pages == this) a.pages = null;
    }
    void closeLater(PdfRenderer r, ParcelFileDescriptor f) {
        Runnable c = () -> { try { r.close(); f.close(); } catch (Exception ignored) { } };
        if (!pv.bg(c)) c.run(); // the document was closed: nothing draws any more
    }
}
