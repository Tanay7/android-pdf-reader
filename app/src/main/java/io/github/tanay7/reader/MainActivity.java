package io.github.tanay7.reader;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.text.SpannableStringBuilder;
import android.text.TextUtils;
import android.text.format.DateUtils;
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
import android.widget.LinearLayout;
import android.widget.TextView;
import org.json.JSONArray;

/** Home: open button + recent files as an adaptive grid (1 column on phones, more on tablets/desktop windows). */
public class MainActivity extends Activity {
    GridView grid; Button open; TextView empty; JSONArray rec = new JSONArray(); int[] t;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        int p = Ui.dp(this, 16);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        open = new Button(this);
        open.setText("Open PDF or text file"); open.setAllCaps(false); open.setTextSize(16);
        open.setOnClickListener(v -> pick());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, Ui.dp(this, 56));
        lp.setMargins(p, p, p, p / 2);
        root.addView(open, lp);
        empty = new TextView(this);
        empty.setGravity(Gravity.CENTER); empty.setPadding(p * 2, p * 2, p * 2, p * 2); empty.setTextSize(15);
        empty.setText("No recent files yet.\n\nOpen a PDF or text file to read, search, highlight, draw and add notes.\nLong-press a recent file to remove it.");
        root.addView(empty, new LinearLayout.LayoutParams(-1, -2));
        grid = new GridView(this);
        grid.setNumColumns(GridView.AUTO_FIT); grid.setColumnWidth(Ui.dp(this, 280)); grid.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
        grid.setHorizontalSpacing(p / 2); grid.setVerticalSpacing(p / 2); grid.setPadding(p, p / 2, p, p);
        grid.setClipToPadding(false); grid.setDrawSelectorOnTop(true); grid.setEmptyView(empty);
        grid.setOnItemClickListener((a, v, i, id) -> open(Uri.parse(rec.optJSONArray(i).optString(0))));
        grid.setOnItemLongClickListener((a, v, i, id) -> { rec.remove(i); Ui.saveRecents(this, rec); refresh(); return true; });
        root.addView(grid, new LinearLayout.LayoutParams(-1, 0, 1));
        Ui.content(this, root);
    }

    @Override protected void onResume() { super.onResume(); Ui.apply(this); refresh(); }

    void refresh() {
        t = Ui.colors(this); rec = Ui.recents(this);
        open.setBackground(Ui.round(t[3], Ui.dp(this, 28)));
        open.setTextColor(Ui.dark(t[3]) ? 0xFFFFFFFF : 0xFF000000);
        empty.setTextColor(t[2]);
        grid.setAdapter(new BaseAdapter() {
            @Override public int getCount() { return rec.length(); }
            @Override public Object getItem(int i) { return rec.opt(i); }
            @Override public long getItemId(int i) { return i; }
            @Override public View getView(int i, View v, ViewGroup g) {
                TextView tv = v != null ? (TextView) v : new TextView(MainActivity.this);
                JSONArray r = rec.optJSONArray(i);
                String kind = r.optString(2, "PDF"), prog = r.optString(3, ""); long when = r.optLong(4, 0);
                SpannableStringBuilder s = new SpannableStringBuilder(kind + (prog.isEmpty() ? "" : "  ·  " + prog) + (when > 0 ? "  ·  " + DateUtils.getRelativeTimeSpanString(when) : ""));
                s.setSpan(new ForegroundColorSpan(t[3]), 0, s.length(), 0);
                s.setSpan(new StyleSpan(Typeface.BOLD), 0, kind.length(), 0);
                s.append('\n').append(r.optString(1));
                int p = Ui.dp(MainActivity.this, 16);
                tv.setText(s); tv.setTextColor(t[2]); tv.setTextSize(16); tv.setPadding(p, p, p, p);
                tv.setMaxLines(3); tv.setEllipsize(TextUtils.TruncateAt.END);
                tv.setBackground(Ui.round(t[1], p));
                return tv;
            }
        });
    }

    @Override public boolean onCreateOptionsMenu(Menu m) {
        m.add(0, 1, 0, "Theme").setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM);
        return true;
    }
    @Override public boolean onOptionsItemSelected(MenuItem it) {
        if (it.getItemId() != 1) return super.onOptionsItemSelected(it);
        Ui.pickTheme(this);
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
