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
import android.text.InputType;
import android.text.Layout;
import android.text.Selection;
import android.text.Spannable;
import android.text.Spanned;
import android.text.style.BackgroundColorSpan;
import android.text.style.UnderlineSpan;
import android.util.TypedValue;
import android.view.ActionMode;
import android.view.KeyEvent;
import android.view.Menu;
import android.view.MenuItem;
import android.view.SubMenu;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Locale;

/** Reader/annotator for PDFs (PdfView) and text files (selectable TextView with highlights + notes). */
public class ViewerActivity extends Activity {
    static final int UNDO = 1, FIND = 2, NEXT = 3, PREV = 4, GOTO = 5, COLOR = 6, COPY = 7, TINT = 8, EXPORT = 9,
            NOTES = 10, SHARE = 11, THEME = 12, BIGGER = 13, SMALLER = 14, FONT = 15, TOOL = 99, MAX = 1_000_000;
    static final String[] TOOLS = {"Pan / select", "Pen", "Highlighter", "Eraser", "Sticky note"}, SYM = {"✋", "✎", "🖍", "⌫", "📝"},
            CNAMES = {"Yellow", "Green", "Blue", "Pink", "Orange", "Red", "Ink blue", "Black"}, FNAMES = {"Sans", "Serif", "Mono"};
    static final int[] COLORS = {0xFFFFD600, 0xFF66BB6A, 0xFF42A5F5, 0xFFEC407A, 0xFFFFA726, 0xFFE53935, 0xFF1E88E5, 0xFF212121};
    static final Typeface[] FONTS = {Typeface.SANS_SERIF, Typeface.SERIF, Typeface.MONOSPACE};

    Uri uri; String name, query; File side; int[] th; int savedOff;
    PdfView pv; TextView tv; ScrollView sv; Spannable text; JSONArray marks = new JSONArray();

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        uri = getIntent().getData();
        if (uri == null) { finish(); return; }
        th = Ui.colors(this); name = Ui.name(this, uri); setTitle(name);
        boolean pdf = "application/pdf".equals(getContentResolver().getType(uri)) || name.toLowerCase(Locale.ROOT).endsWith(".pdf");
        try { // only files we can reopen later go into recents
            getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            Ui.addRecent(this, uri, name, pdf ? "PDF" : "TEXT");
        } catch (Exception ignored) { }
        side = new File(getFilesDir(), Integer.toHexString(uri.toString().hashCode()) + ".json");
        if (getActionBar() != null) getActionBar().setDisplayHomeAsUpEnabled(true);
        if (pdf) openPdf(null); else openText();
    }

    void fail(Exception e) { Ui.toast(this, "Can't open: " + e.getMessage()); finish(); }

    // ---------- PDF ----------
    void openPdf(String pass) {
        if (pv == null) {
            pv = new PdfView(this);
            pv.pen = Ui.prefs(this).getInt("pen", pv.pen); pv.hl = Ui.prefs(this).getInt("hl", pv.hl);
            pv.setColors(th, Ui.prefs(this).getBoolean("tint", true));
            JSONObject o = readSide();
            if (o != null) pv.load(o);
            FrameLayout f = new FrameLayout(this);
            f.addView(pv);
            Ui.content(this, f);
        }
        ParcelFileDescriptor fd;
        try { fd = getContentResolver().openFileDescriptor(uri, "r"); } catch (Exception e) { fail(e); return; }
        pv.open(fd, pass, e -> {
            if (e == null) return;
            if (e instanceof SecurityException)
                Ui.prompt(this, pass == null ? "Password required" : "Wrong password, try again", "", null, this::openPdf)
                        .setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
            else fail(e);
        });
    }

    // ---------- Text ----------
    void openText() {
        tv = new TextView(this); sv = new ScrollView(this);
        sv.addView(tv); sv.setFillViewport(true); sv.setBackgroundColor(th[1]);
        tv.setTextIsSelectable(true); tv.setTextColor(th[2]); tv.setHighlightColor((th[3] & 0xFFFFFF) | 0x55000000);
        tv.setLineSpacing(0, 1.3f);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, Ui.prefs(this).getFloat("ts", 17));
        tv.setTypeface(FONTS[Ui.prefs(this).getInt("font", 0) % 3]);
        int pad = Ui.dp(this, 18), col = Ui.dp(this, 760);
        // comfortable reading column on tablets / desktop windows
        sv.addOnLayoutChangeListener((v, l, t, r, bt, ol, ot, or, ob) -> {
            int p = Math.max(pad, (r - l - col) / 2);
            if (p != tv.getPaddingLeft()) tv.post(() -> tv.setPadding(p, pad, p, pad * 3));
        });
        tv.setCustomSelectionActionModeCallback(new ActionMode.Callback() {
            @Override public boolean onCreateActionMode(ActionMode a, Menu m) {
                m.add(0, 1, 0, "Highlight"); m.add(0, 2, 0, "Note"); m.add(0, 3, 0, "Unmark"); return true;
            }
            @Override public boolean onPrepareActionMode(ActionMode a, Menu m) { return false; }
            @Override public void onDestroyActionMode(ActionMode a) { }
            @Override public boolean onActionItemClicked(ActionMode a, MenuItem it) {
                int s = Math.min(tv.getSelectionStart(), tv.getSelectionEnd()), e = Math.max(tv.getSelectionStart(), tv.getSelectionEnd()), id = it.getItemId();
                if (id == 1) mark(s, e, "");
                else if (id == 2) Ui.prompt(ViewerActivity.this, "Note", "", null, n -> mark(s, e, n == null ? "" : n));
                else if (id == 3) unmark(s, e);
                else return false;
                a.finish();
                return true;
            }
        });
        Ui.content(this, sv);
        JSONObject o = readSide();
        if (o != null) { JSONArray a = o.optJSONArray("marks"); if (a != null) marks = a; savedOff = o.optInt("pos"); }
        new Thread(() -> {
            String s = null;
            try (InputStream in = getContentResolver().openInputStream(uri)) { s = read(in); } catch (Exception ignored) { }
            String f = s;
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                if (f == null) { fail(new IOException("unreadable file")); return; }
                tv.setText(f, TextView.BufferType.SPANNABLE);
                text = (Spannable) tv.getText();
                applyMarks();
                if (f.length() >= MAX) Ui.toast(this, "Large file: showing the first million characters");
                tv.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
                    @Override public void onLayoutChange(View v, int l, int t, int r, int bt, int ol, int ot, int or, int ob) {
                        v.removeOnLayoutChangeListener(this);
                        Layout L = tv.getLayout();
                        if (L != null && savedOff > 0) sv.post(() -> sv.scrollTo(0, L.getLineTop(L.getLineForOffset(Math.min(savedOff, text.length())))));
                    }
                });
            });
        }).start();
    }
    static String read(InputStream in) throws IOException {
        Reader r = new InputStreamReader(in, StandardCharsets.UTF_8);
        StringBuilder b = new StringBuilder(); char[] buf = new char[16384]; int k;
        while (b.length() < MAX && (k = r.read(buf)) > 0) b.append(buf, 0, k);
        if (b.length() > MAX) b.setLength(MAX);
        return b.toString();
    }
    void mark(int s, int e, String note) {
        if (text == null || e <= s) return;
        marks.put(Ui.jo("s", s, "e", e, "c", Ui.prefs(this).getInt("hl", COLORS[0]), "t", note));
        applyMarks();
    }
    void unmark(int s, int e) {
        JSONArray keep = new JSONArray();
        for (int i = 0; i < marks.length(); i++) {
            JSONObject o = marks.optJSONObject(i);
            if (o != null && !(o.optInt("s") < Math.max(e, s + 1) && o.optInt("e") > s)) keep.put(o);
        }
        marks = keep; applyMarks();
    }
    void applyMarks() {
        if (text == null) return;
        for (Object o : text.getSpans(0, text.length(), BackgroundColorSpan.class)) text.removeSpan(o);
        for (Object o : text.getSpans(0, text.length(), UnderlineSpan.class)) text.removeSpan(o);
        int len = text.length();
        for (int i = 0; i < marks.length(); i++) {
            JSONObject o = marks.optJSONObject(i);
            if (o == null) continue;
            int s = Math.min(o.optInt("s"), len), e = Math.min(o.optInt("e"), len);
            if (e <= s) continue;
            text.setSpan(new BackgroundColorSpan((o.optInt("c") & 0xFFFFFF) | 0x66000000), s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            if (!o.optString("t").isEmpty()) text.setSpan(new UnderlineSpan(), s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
    }
    String snip(int s, int e) {
        int len = text.length(); s = Math.min(s, len);
        return text.subSequence(s, Math.min(Math.min(e, len), s + 80)).toString().replace('\n', ' ');
    }
    void jump(int s, int e) {
        if (text == null) return;
        int len = text.length(); s = Math.min(s, len); e = Math.min(e, len);
        tv.requestFocus(); Selection.setSelection(text, s, e);
        Layout l = tv.getLayout();
        if (l != null) sv.smoothScrollTo(0, Math.max(0, l.getLineTop(l.getLineForOffset(s)) + tv.getPaddingTop() - sv.getHeight() / 3));
    }

    // ---------- shared: find, notes, menu ----------
    void find(String q) {
        if (q == null || q.trim().isEmpty()) return;
        query = q.trim();
        if (pv != null) pv.find(query, k -> Ui.toast(this, k == 0 ? "No matches" : k + " matches"));
        else next(1);
    }
    void next(int d) {
        if (query == null) { act(FIND); return; }
        if (pv != null) { pv.nextHit(d); return; }
        if (text == null) return;
        String s = text.toString(); int L = query.length();
        int i = scan(s, query, d > 0 ? Math.max(0, tv.getSelectionEnd()) : tv.getSelectionStart() - 1, d);
        if (i < 0) i = scan(s, query, d > 0 ? 0 : s.length() - L, d);
        if (i < 0) Ui.toast(this, "Not found"); else jump(i, i + L);
    }
    static int scan(String s, String q, int from, int d) {
        for (int i = from; i >= 0 && i <= s.length() - q.length(); i += d) if (s.regionMatches(true, i, q, 0, q.length())) return i;
        return -1;
    }
    void notesList() {
        ArrayList<CharSequence> items = new ArrayList<>(); ArrayList<int[]> at = new ArrayList<>();
        if (pv != null) {
            pv.notes.sort((x, y) -> x.p - y.p);
            for (PdfView.Note t : pv.notes) { items.add("p." + (t.p + 1) + "   " + t.t); at.add(new int[]{t.p}); }
        } else if (text != null) for (int i = 0; i < marks.length(); i++) {
            JSONObject o = marks.optJSONObject(i); int s = o.optInt("s"), e = o.optInt("e");
            items.add(snip(s, e) + (o.optString("t").isEmpty() ? "" : "\n📝 " + o.optString("t"))); at.add(new int[]{s, e});
        }
        if (items.isEmpty()) { Ui.toast(this, "No notes or highlights yet"); return; }
        new AlertDialog.Builder(this).setTitle("Notes & highlights").setItems(items.toArray(new CharSequence[0]), (d, i) -> {
            int[] a = at.get(i);
            if (pv != null) pv.go(a[0]); else jump(a[0], a[1]);
        }).show();
    }
    void share() {
        StringBuilder b = new StringBuilder("# ").append(name).append("\n\n");
        if (pv != null) for (PdfView.Note t : pv.notes) b.append("- **p.").append(t.p + 1).append("** ").append(t.t.replace('\n', ' ')).append('\n');
        else if (text != null) for (int i = 0; i < marks.length(); i++) {
            JSONObject o = marks.optJSONObject(i);
            b.append("> ").append(snip(o.optInt("s"), o.optInt("e"))).append("\n\n");
            if (!o.optString("t").isEmpty()) b.append(o.optString("t")).append("\n\n");
        }
        startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_SUBJECT, name).putExtra(Intent.EXTRA_TEXT, b.toString()), "Share notes"));
    }
    void pickColor() {
        boolean penTool = pv != null && pv.tool != PdfView.MARK;
        CharSequence[] items = new CharSequence[COLORS.length];
        for (int i = 0; i < COLORS.length; i++) items[i] = Ui.dot(COLORS[i], CNAMES[i]);
        new AlertDialog.Builder(this).setTitle(penTool ? "Pen colour" : "Highlight colour").setItems(items, (d, i) -> {
            Ui.prefs(this).edit().putInt(penTool ? "pen" : "hl", COLORS[i]).apply();
            if (pv != null) { if (penTool) pv.pen = COLORS[i]; else pv.hl = COLORS[i]; }
        }).show();
    }

    @Override public boolean onCreateOptionsMenu(Menu m) {
        if (pv != null) {
            SubMenu t = m.addSubMenu(0, TOOL, 0, SYM[pv.tool]);
            t.getItem().setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS);
            for (int i = 0; i < TOOLS.length; i++) t.add(1, 100 + i, i, SYM[i] + "   " + TOOLS[i]).setCheckable(true).setChecked(i == pv.tool);
            t.setGroupCheckable(1, true, true);
            item(m, UNDO, "↶", true);
        } else { item(m, SMALLER, "A−", true); item(m, BIGGER, "A+", true); }
        item(m, FIND, "🔍", true); item(m, NEXT, "Next match", false); item(m, PREV, "Previous match", false);
        if (pv != null) {
            item(m, GOTO, "Go to page…", false); item(m, COPY, "Copy page text", false);
            m.add(0, TINT, 0, "Tint pages with theme").setCheckable(true).setChecked(Ui.prefs(this).getBoolean("tint", true));
            item(m, EXPORT, "Export annotated PDF…", false);
        } else item(m, FONT, "Font: " + FNAMES[Ui.prefs(this).getInt("font", 0) % 3], false);
        item(m, COLOR, "Colour…", false); item(m, NOTES, "Notes & highlights", false);
        item(m, SHARE, "Share notes (Markdown)", false); item(m, THEME, "Theme…", false);
        return true;
    }
    static void item(Menu m, int id, String title, boolean bar) {
        m.add(0, id, 0, title).setShowAsAction(bar ? MenuItem.SHOW_AS_ACTION_IF_ROOM : MenuItem.SHOW_AS_ACTION_NEVER);
    }
    @Override public boolean onOptionsItemSelected(MenuItem it) {
        int id = it.getItemId();
        if (id == android.R.id.home) { finish(); return true; }
        if (id == TOOL) return super.onOptionsItemSelected(it);
        if (id >= 100 && id < 100 + TOOLS.length) {
            pv.tool = id - 100; invalidateOptionsMenu();
            if (pv.tool != PdfView.PAN && pv.tool != PdfView.NOTE) Ui.toast(this, TOOLS[pv.tool] + " · two fingers to scroll and zoom");
            return true;
        }
        act(id);
        return true;
    }
    void act(int id) {
        switch (id) {
            case UNDO: if (pv != null) pv.undo(); break;
            case FIND: Ui.prompt(this, "Find", query, null, this::find).setSingleLine(true); break;
            case NEXT: next(1); break;
            case PREV: next(-1); break;
            case GOTO: Ui.prompt(this, "Go to page (1–" + pv.n + ")", "", null, s -> {
                    try { pv.go(Integer.parseInt(s.trim()) - 1); } catch (Exception ignored) { }
                }).setInputType(InputType.TYPE_CLASS_NUMBER); break;
            case COPY: pv.pageText(s -> {
                    if (s.isEmpty()) Ui.toast(this, "No text on this page");
                    else getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText(name, s));
                }); break;
            case TINT: boolean on = !Ui.prefs(this).getBoolean("tint", true);
                Ui.prefs(this).edit().putBoolean("tint", on).apply(); pv.setColors(th, on); invalidateOptionsMenu(); break;
            case EXPORT: startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/pdf")
                    .putExtra(Intent.EXTRA_TITLE, name.replaceAll("(?i)\\.pdf$", "") + "-annotated.pdf"), 7); break;
            case COLOR: pickColor(); break;
            case NOTES: notesList(); break;
            case SHARE: share(); break;
            case THEME: Ui.pickTheme(this); break;
            case BIGGER: case SMALLER: if (tv != null) {
                    float z = Math.max(10, Math.min(40, Ui.prefs(this).getFloat("ts", 17) + (id == BIGGER ? 1 : -1)));
                    Ui.prefs(this).edit().putFloat("ts", z).apply(); tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, z);
                } break;
            case FONT: if (tv != null) {
                    int f = (Ui.prefs(this).getInt("font", 0) + 1) % 3;
                    Ui.prefs(this).edit().putInt("font", f).apply(); tv.setTypeface(FONTS[f]); invalidateOptionsMenu();
                } break;
        }
    }
    @Override public boolean onKeyDown(int k, KeyEvent e) {
        if (e.isCtrlPressed()) {
            if (k == KeyEvent.KEYCODE_F) { act(FIND); return true; }
            if (k == KeyEvent.KEYCODE_G) { next(e.isShiftPressed() ? -1 : 1); return true; }
            if (pv != null && k == KeyEvent.KEYCODE_Z) { pv.undo(); return true; }
            if (pv != null && (k == KeyEvent.KEYCODE_EQUALS || k == KeyEvent.KEYCODE_PLUS)) { pv.zoomBy(1.25f); return true; }
            if (pv != null && k == KeyEvent.KEYCODE_MINUS) { pv.zoomBy(.8f); return true; }
        }
        if (pv != null) {
            float h = pv.getHeight() * .9f, line = 80 * getResources().getDisplayMetrics().density;
            if (k == KeyEvent.KEYCODE_PAGE_DOWN || k == KeyEvent.KEYCODE_SPACE) { pv.scrollBy2(0, e.isShiftPressed() ? -h : h); return true; }
            if (k == KeyEvent.KEYCODE_PAGE_UP) { pv.scrollBy2(0, -h); return true; }
            if (k == KeyEvent.KEYCODE_DPAD_DOWN || k == KeyEvent.KEYCODE_DPAD_UP) { pv.scrollBy2(0, k == KeyEvent.KEYCODE_DPAD_DOWN ? line : -line); return true; }
        }
        return super.onKeyDown(k, e);
    }

    @Override protected void onActivityResult(int rq, int rs, Intent d) {
        if (rq != 7 || rs != RESULT_OK || d == null || d.getData() == null || pv == null) return;
        try {
            OutputStream os = getContentResolver().openOutputStream(d.getData(), "w");
            Ui.toast(this, "Exporting…");
            pv.export(os, err -> Ui.toast(this, err == null ? "Saved annotated PDF" : "Export failed: " + err));
        } catch (Exception e) { Ui.toast(this, "Export failed"); }
    }

    // ---------- persistence: annotations + reading position in a per-document JSON sidecar ----------
    @Override protected void onPause() {
        super.onPause();
        JSONObject o = null;
        if (pv != null && pv.n > 0) o = pv.save();
        else if (text != null) {
            Layout l = tv.getLayout();
            int off = l == null ? 0 : l.getLineStart(l.getLineForVertical(Math.max(0, sv.getScrollY() - tv.getPaddingTop())));
            o = Ui.jo("marks", marks, "pos", off);
        }
        if (o != null) try (FileOutputStream f = new FileOutputStream(side)) { f.write(o.toString().getBytes(StandardCharsets.UTF_8)); } catch (Exception ignored) { }
    }
    JSONObject readSide() {
        try (FileInputStream f = new FileInputStream(side)) { return new JSONObject(new String(f.readAllBytes(), StandardCharsets.UTF_8)); }
        catch (Exception e) { return null; }
    }
    @Override protected void onDestroy() { super.onDestroy(); if (pv != null) pv.close(); }
}
