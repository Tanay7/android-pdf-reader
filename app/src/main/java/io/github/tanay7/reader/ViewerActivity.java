package io.github.tanay7.reader;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.pdf.PdfDocument;
import android.graphics.pdf.models.FormEditRecord;
import android.provider.DocumentsContract;
import android.webkit.MimeTypeMap;
import android.net.Uri;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.ParcelFileDescriptor;
import android.print.PageRange;
import android.print.PrintAttributes;
import android.print.PrintDocumentAdapter;
import android.print.PrintDocumentInfo;
import android.print.PrintManager;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.speech.tts.Voice;
import android.text.Editable;
import android.text.InputType;
import android.text.Layout;
import android.text.Selection;
import android.text.SpannableStringBuilder;
import android.text.Spannable;
import android.text.Spanned;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextWatcher;
import android.text.style.BackgroundColorSpan;
import android.text.style.CharacterStyle;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.StyleSpan;
import android.text.style.TypefaceSpan;
import android.text.style.UnderlineSpan;
import android.text.style.UpdateAppearance;
import android.util.TypedValue;
import android.view.ActionMode;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.Menu;
import android.view.MenuItem;
import android.view.SubMenu;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.view.textclassifier.TextClassifier;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ScrollView;
import android.widget.BaseAdapter;
import android.widget.ListView;
import android.widget.TextView;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.function.IntConsumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Reader/annotator for PDFs (PdfView) and text files (selectable/editable text with highlights, notes, Markdown). */
public class ViewerActivity extends Activity implements PdfView.Host {
    static final int UNDO = 1, REDO = 2, FIND = 3, NEXT = 4, PREV = 5, RESULTS = 6, GOTO = 7, TOC = 8, BMARK = 9, BMARKS = 10, SPEAK = 11,
            OCR = 12, COPY = 13, PAGED = 14, SPREAD = 15, TINT = 16, FOCUS = 17, AWAKE = 18, COLOR = 19, NOTES = 20, SHARE = 21, SAVE = 22,
            FLAT = 23, PRINT = 24, THEME = 25, BIGGER = 26, SMALLER = 27, EDIT = 28, SAVEAS = 29, WRAP = 30, LINES = 31, MD = 32, FONT = 33,
            ENC = 34, ABOUT = 35, VIEW = 98, TOOL = 99, RQ_SAVE = 7, RQ_FLAT = 8, RQ_SAVEAS = 9, MAXB = 4_000_000, LARGE = 250_000;
    static final String[] TOOLS = {"Pan / select text", "Pen", "Highlighter", "Eraser", "Sticky note", "Text box", "Line", "Arrow", "Rectangle", "Oval"},
            SYM = {"✋", "✎", "🖍", "⌫", "📝", "T", "╱", "➚", "▭", "◯"},
            CNAMES = {"Yellow", "Green", "Blue", "Pink", "Orange", "Red", "Ink blue", "Black"}, FNAMES = {"Sans", "Serif", "Mono"},
            ENCS = {"UTF-8", "UTF-16LE", "UTF-16BE", "windows-1252", "ISO-8859-1", "windows-1251", "KOI8-R", "Shift_JIS", "EUC-JP", "GB18030", "Big5", "EUC-KR"};
    static final int[] COLORS = {0xFFFFD600, 0xFF66BB6A, 0xFF42A5F5, 0xFFEC407A, 0xFFFFA726, 0xFFE53935, 0xFF1E88E5, 0xFF212121};
    static final Typeface[] FONTS = {Typeface.SANS_SERIF, Typeface.SERIF, Typeface.MONOSPACE};

    /** Text highlight (+ optional note) kept as a span, so it moves with the text while editing. */
    static final class Mark extends CharacterStyle implements UpdateAppearance {
        final int c; final String note;
        Mark(int c, String note) { this.c = c; this.note = note; }
        @Override public void updateDrawState(TextPaint p) { p.bgColor = (c & 0xFFFFFF) | 0x66000000; if (!note.isEmpty()) p.setUnderlineText(true); }
    }
    /** Text pane: read-only selectable or editable, with optional line numbers in the left gutter. */
    static final class TextPane extends EditText {
        boolean numbers; int[] nl = {}; ScrollView sv; final Paint np = new Paint(Paint.ANTI_ALIAS_FLAG);
        TextPane(Context c) {
            super(c); setBackground(null); setGravity(Gravity.TOP | Gravity.START);
            // No "smart selection": its lookup is asynchronous, and Android crashes (BadTokenException) if the view has left
            // the window when it returns. It also keeps selected text away from the system's text classifier.
            setTextClassifier(TextClassifier.NO_OP);
        }
        void index() {
            CharSequence t = getText(); int[] a = new int[1024]; int k = 0;
            for (int i = 0; i < t.length(); i++) if (t.charAt(i) == '\n') { if (k == a.length) a = Arrays.copyOf(a, k * 2); a[k++] = i; }
            nl = Arrays.copyOf(a, k);
        }
        @Override protected void onDraw(Canvas c) {
            super.onDraw(c);
            Layout l = getLayout();
            if (!numbers || l == null || sv == null) return;
            int top = getTotalPaddingTop(), y0 = sv.getScrollY() - top;
            int first = l.getLineForVertical(Math.max(0, y0)), last = l.getLineForVertical(Math.max(0, y0 + sv.getHeight()));
            CharSequence t = getText();
            np.setTextSize(getTextSize() * .8f); np.setColor((getCurrentTextColor() & 0xFFFFFF) | 0x80000000); np.setTextAlign(Paint.Align.RIGHT);
            float x = getPaddingLeft() - getTextSize() * .6f;
            for (int i = first; i <= last; i++) {
                int st = l.getLineStart(i);
                if (st > 0 && st <= t.length() && t.charAt(st - 1) != '\n') continue;
                int k = Arrays.binarySearch(nl, st); if (k < 0) k = -k - 1;
                c.drawText(String.valueOf(k + 1), x, top + l.getLineBaseline(i), np);
            }
        }
    }

    Uri uri; String name, query, sharedText, charset; File side; int[] th; int savedOff, ttsPage = -1, rev; Bundle state;
    boolean focus, speaking, ttsOk, ttsInit, editing, dirty, loaded, truncated, bom, inRecents, writable, editableSave;
    PdfView pv; TextPane tv; ScrollView sv; TextToSpeech tts; ArrayList<Object[]> toc;
    String big; int[] cs = {}; ListView lv; JSONArray keepMarks; int bigHit = -1; // large-file view
    final TreeSet<Integer> tbm = new TreeSet<>();
    final ArrayList<Object> md = new ArrayList<>();
    final OnBackInvokedCallback exitFocus = () -> setFocusMode(false);

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        state = b;
        Intent in = getIntent();
        uri = in.getData();
        if (uri == null && Intent.ACTION_SEND.equals(in.getAction())) { // "Share → Lean Reader"
            uri = in.getParcelableExtra(Intent.EXTRA_STREAM, Uri.class);
            CharSequence t = in.getCharSequenceExtra(Intent.EXTRA_TEXT);
            if (uri == null && t != null) sharedText = t.toString();
        }
        if (uri == null && sharedText == null) { finish(); return; }
        getOnBackInvokedDispatcher().registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::leave);
        th = Ui.colors(this);
        String sub = in.getStringExtra(Intent.EXTRA_SUBJECT);
        name = uri != null ? Ui.name(this, uri) : sub != null ? sub : "Shared text";
        setTitle(name);
        boolean pdf = uri != null && ("application/pdf".equals(getContentResolver().getType(uri)) || name.toLowerCase(Locale.ROOT).endsWith(".pdf"));
        if (uri != null) {
            writable = (in.getFlags() & Intent.FLAG_GRANT_WRITE_URI_PERMISSION) != 0;
            if ("file".equals(uri.getScheme())) { inRecents = true; writable = new File(uri.getPath()).canWrite(); } // from the built-in browser
            else for (int f : new int[]{Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION, Intent.FLAG_GRANT_READ_URI_PERMISSION})
                try { getContentResolver().takePersistableUriPermission(uri, f); inRecents = true; writable |= f != Intent.FLAG_GRANT_READ_URI_PERMISSION; break; } catch (Exception ignored) { }
            if (inRecents) Ui.addRecent(this, uri, name, pdf ? "PDF" : "TEXT", null);
        }
        side = new File(getFilesDir(), Integer.toHexString((uri != null ? uri.toString() : sharedText).hashCode()) + ".json");
        if (getActionBar() != null) getActionBar().setDisplayHomeAsUpEnabled(true);
        if (Ui.prefs(this).getBoolean("awake", true)) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (pdf) openPdf(null); else openText();
    }

    void fail(Exception e) { Ui.toast(this, "Can't open: " + e.getMessage()); finish(); }
    String base() { return name.replaceAll("\\.[A-Za-z0-9]{1,8}$", ""); }
    void copy(String s) { getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText(name, s)); }
    void list(String title, List<? extends CharSequence> items, IntConsumer click) {
        if (Ui.gone(this)) return; // e.g. the contents arrive after the document was closed
        if (items.isEmpty()) { Ui.toast(this, "Nothing here yet"); return; }
        new AlertDialog.Builder(this).setTitle(title).setItems(items.toArray(new CharSequence[0]), (d, i) -> click.accept(i)).show();
    }
    void create(int rq, String type, String title) {
        startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(type).putExtra(Intent.EXTRA_TITLE, title), rq);
    }

    // ---------- PDF ----------
    void openPdf(String pass) {
        if (pv == null) {
            pv = new PdfView(this);
            pv.host = this; pv.src = uri;
            ArrayList<FormEditRecord> fe = state == null ? null : state.getParcelableArrayList("forms", FormEditRecord.class);
            if (fe != null) { pv.edits.addAll(fe); pv.formsDirty = state.getBoolean("formsDirty"); }
            pv.pen = Ui.prefs(this).getInt("pen", pv.pen); pv.hl = Ui.prefs(this).getInt("hl", pv.hl);
            pv.paged = Ui.prefs(this).getBoolean("paged", false); pv.spread = Ui.prefs(this).getBoolean("spread", false);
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
            if (Ui.gone(this)) return;
            if (e == null) { invalidateOptionsMenu(); return; }
            if (e instanceof SecurityException)
                Ui.prompt(this, pass == null ? "Password required" : "Wrong password, try again", "", null, this::openPdf)
                        .setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
            else fail(e);
        });
    }
    void showToc() {
        ArrayList<CharSequence> items = new ArrayList<>();
        for (Object[] e : toc) items.add(new String(new char[3 * (Integer) e[2]]).replace('\0', ' ') + e[0] + ((Integer) e[1] >= 0 ? "   · " + ((Integer) e[1] + 1) : ""));
        if (items.isEmpty()) { Ui.toast(this, "This PDF has no table of contents"); return; }
        list("Contents", items, i -> { int p = (Integer) toc.get(i)[1]; if (p >= 0) pv.go(p); });
    }
    void showText(String title, String s) {
        if (Ui.gone(this)) return; // OCR can finish after the document was closed
        if (s == null || s.trim().isEmpty()) { Ui.toast(this, "No text recognized"); return; }
        TextView t = new TextView(this);
        t.setText(s); t.setTextClassifier(TextClassifier.NO_OP); t.setTextIsSelectable(true);
        int p = Ui.dp(this, 22); t.setPadding(p, p / 2, p, 0);
        ScrollView w = new ScrollView(this); w.addView(t);
        new AlertDialog.Builder(this).setTitle(title).setView(w).setPositiveButton("Copy", (d, i) -> copy(s))
                .setNeutralButton("Read aloud", (d, i) -> speak(s)).setNegativeButton("Close", null).show();
    }
    @Override public void toggleFocus() { setFocusMode(!focus); }
    void setFocusMode(boolean on) {
        if (focus == on) return;
        focus = on;
        WindowInsetsController c = getWindow().getInsetsController();
        if (on) {
            if (getActionBar() != null) getActionBar().hide();
            if (c != null) { c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE); c.hide(WindowInsets.Type.systemBars()); }
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, exitFocus);
            Ui.toast(this, pv != null ? "Focus mode · tap the page or press back to exit" : "Focus mode · press back to exit");
        } else {
            if (getActionBar() != null) getActionBar().show();
            if (c != null) c.show(WindowInsets.Type.systemBars());
            getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(exitFocus);
        }
    }

    // ---------- read aloud (offline system voices only) ----------
    boolean ttsReady(Runnable then) {
        if (ttsOk) return true;
        if (ttsInit) return false; // the engine is still starting; the first call's "then" will run
        ttsInit = true;
        if (tts != null) tts.shutdown();
        tts = new TextToSpeech(this, st -> runOnUiThread(() -> {
            ttsInit = false; ttsOk = st == TextToSpeech.SUCCESS;
            if (!ttsOk) { Ui.toast(this, "No text-to-speech engine available"); return; }
            Voice best = null; Set<Voice> vs = tts.getVoices();
            if (vs != null) for (Voice v : vs)
                if (!v.isNetworkConnectionRequired() && v.getLocale().getLanguage().equals(Locale.getDefault().getLanguage()) && (best == null || v.getQuality() > best.getQuality())) best = v;
            if (best != null) tts.setVoice(best);
            tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                @Override public void onStart(String id) { }
                @Override public void onDone(String id) { runOnUiThread(() -> spoken(id)); }
                @Override public void onError(String id) { runOnUiThread(() -> stopSpeech()); } // still abstract, so required
                @Override public void onError(String id, int code) { runOnUiThread(() -> stopSpeech()); }
            });
            then.run();
        }));
        return false;
    }
    void queue(String s) {
        int max = Math.min(3500, TextToSpeech.getMaxSpeechInputLength() - 1);
        for (int i = 0, k = 0; i < s.length(); k++) {
            int e = Math.min(s.length(), i + max);
            if (e < s.length()) { int c = Math.max(s.lastIndexOf(". ", e), s.lastIndexOf('\n', e)); if (c > i + max / 2) e = c + 1; }
            tts.speak(s.substring(i, e), k == 0 ? TextToSpeech.QUEUE_FLUSH : TextToSpeech.QUEUE_ADD, null, "c" + k);
            i = e;
        }
    }
    @Override public void speak(String s) {
        if (!ttsReady(() -> speak(s))) return;
        speaking = true; ttsPage = -1; queue(s);
        tts.playSilentUtterance(1, TextToSpeech.QUEUE_ADD, "done");
        invalidateOptionsMenu();
    }
    void readAloud() {
        if (!ttsReady(this::readAloud)) return;
        speaking = true; invalidateOptionsMenu();
        if (pv != null) { speakPage(pv.curPage()); return; }
        String s = all(); int off = Math.min(topOffset(), s.length());
        ttsPage = -1; queue(s.substring(off, Math.min(s.length(), off + 300_000)));
        tts.playSilentUtterance(1, TextToSpeech.QUEUE_ADD, "done");
    }
    void speakPage(int p) {
        ttsPage = p; pv.go(p);
        pv.pageText(p, s -> {
            if (!speaking || ttsPage != p) return;
            if (!s.isEmpty()) { queue(s); tts.playSilentUtterance(300, TextToSpeech.QUEUE_ADD, "end"); }
            else pv.ocr(p, o -> { if (speaking && ttsPage == p) { queue(o == null ? "" : o); tts.playSilentUtterance(300, TextToSpeech.QUEUE_ADD, "end"); } });
        });
    }
    void spoken(String id) {
        if (!speaking) return;
        if ("end".equals(id) && pv != null && ttsPage >= 0 && ttsPage + 1 < pv.n) speakPage(ttsPage + 1);
        else if ("end".equals(id) || "done".equals(id)) stopSpeech();
    }
    void stopSpeech() { speaking = false; ttsPage = -1; if (tts != null) tts.stop(); invalidateOptionsMenu(); }

    // ---------- text ----------
    void openText() {
        tv = new TextPane(this); sv = new ScrollView(this); HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.addView(tv); sv.addView(hs); sv.setFillViewport(true); sv.setBackgroundColor(th[1]); tv.sv = sv;
        tv.setTextColor(th[2]); tv.setHighlightColor((th[3] & 0xFFFFFF) | 0x55000000); tv.setLineSpacing(0, 1.3f);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, Ui.prefs(this).getFloat("ts", 17));
        tv.setTypeface(FONTS[Ui.prefs(this).getInt("font", 0) % 3]);
        tv.numbers = Ui.prefs(this).getBoolean("lines", false);
        tv.setKeyListener(null); tv.setTextIsSelectable(true);
        sv.addOnLayoutChangeListener((v, l, t, r, bt, ol, ot, or, ob) -> fitText());
        sv.setOnScrollChangeListener((v, x, y, ox, oy) -> { if (tv.numbers) tv.invalidate(); });
        tv.setCustomSelectionActionModeCallback(new ActionMode.Callback() {
            @Override public boolean onCreateActionMode(ActionMode a, Menu m) {
                m.add(0, 1, 0, "Highlight"); m.add(0, 2, 0, "Note"); m.add(0, 3, 0, "Unmark"); m.add(0, 4, 0, "Read aloud"); return true;
            }
            @Override public boolean onPrepareActionMode(ActionMode a, Menu m) { return false; }
            @Override public void onDestroyActionMode(ActionMode a) { }
            @Override public boolean onActionItemClicked(ActionMode a, MenuItem it) {
                int s = Math.min(tv.getSelectionStart(), tv.getSelectionEnd()), e = Math.max(tv.getSelectionStart(), tv.getSelectionEnd()), id = it.getItemId();
                if (id == 1) mark(s, e, "");
                else if (id == 2) Ui.prompt(ViewerActivity.this, "Note", "", null, n -> mark(s, e, n == null ? "" : n));
                else if (id == 3) unmark(s, e);
                else if (id == 4 && e > s) speak(tv.getText().subSequence(s, e).toString());
                else return false;
                a.finish();
                return true;
            }
        });
        tv.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int at, int before, int count) { // keep bookmarks on their text
                if (!editing || before == count || tbm.isEmpty()) return;
                TreeSet<Integer> moved = new TreeSet<>();
                for (int b : tbm) moved.add(b >= at + before ? b + count - before : Math.min(b, at));
                tbm.clear(); tbm.addAll(moved);
            }
            @Override public void afterTextChanged(Editable s) { if (editing) { dirty = true; rev++; tv.index(); } }
        });
        Ui.content(this, sv);
        JSONObject o = readSide();
        loadText(o != null && o.has("cs") ? o.optString("cs") : null, o);
    }
    void fitText() {
        int w = sv.getWidth() - sv.getPaddingLeft() - sv.getPaddingRight();
        if (w <= 0) return;
        boolean wrap = Ui.prefs(this).getBoolean("wrap", true);
        int pad = Ui.dp(this, 18), p = wrap ? Math.max(pad, (w - Ui.dp(this, 760)) / 2) : pad,
                g = tv.numbers ? Math.round(tv.getPaint().measureText("000000")) : 0, mx = wrap ? w : Integer.MAX_VALUE;
        tv.setHorizontallyScrolling(!wrap);
        // the horizontal scroller measures its child unconstrained, so the wrap width has to come from min/max width
        if (tv.getPaddingLeft() != p + g || tv.getMinWidth() != w || tv.getMaxWidth() != mx) tv.post(() -> {
            tv.setPadding(p + g, pad, p, pad * 3); tv.setMinWidth(w); tv.setMaxWidth(mx);
        });
    }
    byte[] readUpTo(InputStream in) throws IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream(); byte[] buf = new byte[65536]; int k;
        while (o.size() < MAXB && (k = in.read(buf)) > 0) o.write(buf, 0, k);
        truncated = o.size() >= MAXB;
        return o.toByteArray();
    }
    void loadText(String cs0, JSONObject o) {
        loaded = false;
        new Thread(() -> {
            byte[] b = null;
            if (uri != null) try (InputStream in = getContentResolver().openInputStream(uri)) { b = readUpTo(in); } catch (Exception ignored) { }
            String[] cs = {cs0}; boolean[] bm = {false};
            String s = b != null ? Core.decode(b, truncated, cs, bm) : sharedText;
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                if (s == null) { fail(new IOException("unreadable file")); return; }
                charset = cs[0] == null ? "UTF-8" : cs[0]; bom = bm[0];
                tbm.clear(); loaded = true;
                if (s.length() > LARGE) { showBig(s, o); return; }
                if (big != null) { big = null; lv = null; Ui.content(this, sv); } // back from the large-file view (encoding change)
                tv.setText(s); tv.index(); dirty = false; md.clear();
                if (o != null) restoreText(o);
                applyMd();
                if (truncated) Ui.toast(this, "Large file: showing the first 4 MB (read-only)");
                invalidateOptionsMenu();
            });
        }).start();
    }
    /**
     * Files over LARGE characters open in a virtualised, read-only list of ~4 KB chunks: one text view holding
     * everything measured every line on the main thread (an ANR the monkey test found with long.log).
     */
    void showBig(String s, JSONObject o) {
        big = s; bigHit = -1;
        cs = Core.chunks(s, 4000, 8000);
        lv = new ListView(this); lv.setDivider(null); lv.setFastScrollEnabled(true); lv.setBackgroundColor(th[1]);
        lv.setAdapter(new BaseAdapter() {
            @Override public int getCount() { return cs.length; }
            @Override public Object getItem(int i) { return null; }
            @Override public long getItemId(int i) { return i; }
            @Override public View getView(int i, View v, ViewGroup g) {
                TextView t = v != null ? (TextView) v : new TextView(ViewerActivity.this);
                if (v == null) { t.setTextClassifier(TextClassifier.NO_OP); t.setTextIsSelectable(true); t.setLineSpacing(0, 1.3f); t.setTextColor(th[2]); t.setHighlightColor((th[3] & 0xFFFFFF) | 0x55000000); }
                t.setTextSize(TypedValue.COMPLEX_UNIT_SP, Ui.prefs(ViewerActivity.this).getFloat("ts", 17));
                t.setTypeface(FONTS[Ui.prefs(ViewerActivity.this).getInt("font", 0) % 3]);
                int pad = Ui.dp(ViewerActivity.this, 18), p = Math.max(pad, (g.getWidth() - Ui.dp(ViewerActivity.this, 760)) / 2);
                t.setPadding(p, i == 0 ? pad : 0, p, i == cs.length - 1 ? pad * 3 : 0);
                int a = cs[i], b = i + 1 < cs.length ? cs[i + 1] : big.length();
                if (b > a && big.charAt(b - 1) == '\n') b--;
                t.setText(big.substring(a, b), TextView.BufferType.SPANNABLE);
                return t;
            }
        });
        FrameLayout box = new FrameLayout(this); // insets pad this container; padding the list itself would leave its first rows scrolled under the bar
        box.addView(lv);
        Ui.content(this, box);
        if (o != null) {
            keepMarks = o.optJSONArray("marks"); // kept as they are; highlights are not shown in this view
            JSONArray bm = o.optJSONArray("bm");
            for (int i = 0; bm != null && i < bm.length(); i++) tbm.add(bm.optInt(i));
            lv.setSelection(chunkOf(o.optInt("pos")));
        }
        Ui.toast(this, truncated ? "Very large file: showing the first 4 MB, read-only" : "Large file: fast read-only view (highlights and editing work for files under 250 KB)");
        invalidateOptionsMenu();
    }
    int chunkOf(int off) { int k = Arrays.binarySearch(cs, off); return Math.max(0, k >= 0 ? k : -k - 2); }
    String all() { return big != null ? big : tv.getText().toString(); }
    void refreshBig() { if (lv != null) ((BaseAdapter) lv.getAdapter()).notifyDataSetChanged(); }
    void restoreText(JSONObject o) {
        Editable t = tv.getText(); int len = t.length();
        JSONArray a = o.optJSONArray("marks"), bm = o.optJSONArray("bm");
        for (int i = 0; a != null && i < a.length(); i++) {
            JSONObject m = a.optJSONObject(i);
            if (m == null) continue;
            int s = Math.min(m.optInt("s"), len), e = Math.min(m.optInt("e"), len);
            if (e > s) t.setSpan(new Mark(m.optInt("c"), m.optString("t")), s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        for (int i = 0; bm != null && i < bm.length(); i++) tbm.add(bm.optInt(i));
        savedOff = o.optInt("pos");
        tv.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override public void onLayoutChange(View v, int l, int t2, int r, int b, int ol, int ot, int or, int ob) {
                Layout L = tv.getLayout();
                if (L == null || tv.getMinWidth() != sv.getWidth() - sv.getPaddingLeft() - sv.getPaddingRight()) return; // not the final wrap width yet
                v.removeOnLayoutChangeListener(this);
                int y = L.getLineTop(L.getLineForOffset(Math.min(savedOff, tv.length()))) + tv.getTotalPaddingTop();
                if (savedOff > 0) sv.post(() -> sv.scrollTo(0, y));
            }
        });
    }
    JSONObject textState() {
        JSONArray a = big != null && keepMarks != null ? keepMarks : new JSONArray(), b = new JSONArray(); Editable t = tv.getText();
        if (big == null) for (Mark m : marks()) a.put(Ui.jo("s", t.getSpanStart(m), "e", t.getSpanEnd(m), "c", m.c, "t", m.note));
        for (int x : tbm) b.put(x);
        return Ui.jo("marks", a, "bm", b, "pos", topOffset(), "cs", charset);
    }
    int topOffset() {
        if (big != null) return cs[Math.max(0, Math.min(cs.length - 1, lv.getFirstVisiblePosition()))];
        Layout l = tv.getLayout();
        return l == null ? 0 : l.getLineStart(l.getLineForVertical(Math.max(0, sv.getScrollY() - tv.getTotalPaddingTop())));
    }
    Mark[] marks() {
        Editable t = tv.getText(); Mark[] a = t.getSpans(0, t.length(), Mark.class);
        Arrays.sort(a, (x, y) -> t.getSpanStart(x) - t.getSpanStart(y));
        return a;
    }
    void mark(int s, int e, String note) { if (e > s) { tv.getText().setSpan(new Mark(Ui.prefs(this).getInt("hl", COLORS[0]), note), s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE); } }
    void unmark(int s, int e) { Editable t = tv.getText(); for (Mark m : t.getSpans(s, Math.max(e, s + 1), Mark.class)) t.removeSpan(m); }
    String snip(int s, int e) { String t = all(); s = Math.min(s, t.length()); return t.substring(s, Math.min(Math.min(Math.max(e, s), t.length()), s + 80)).replace('\n', ' '); }
    void jump(int s, int e) {
        if (big != null) { // scroll to the chunk, then select inside its row once it is laid out
            int k = chunkOf(s), ss = s, ee = Math.max(e, s);
            lv.setSelectionFromTop(k, Ui.dp(this, 48));
            lv.post(() -> {
                View c = lv.getChildAt(k - lv.getFirstVisiblePosition());
                if (!(c instanceof TextView)) return;
                TextView t = (TextView) c;
                int a = Math.max(0, Math.min(ss - cs[k], t.length())), b = Math.max(a, Math.min(ee - cs[k], t.length()));
                t.requestFocus(); Selection.setSelection((Spannable) t.getText(), a, b);
            });
            return;
        }
        int len = tv.length(); s = Math.min(s, len); e = Math.min(e, len);
        tv.requestFocus(); Selection.setSelection(tv.getText(), s, e);
        Layout l = tv.getLayout();
        if (l != null) sv.smoothScrollTo(0, Math.max(0, l.getLineTop(l.getLineForOffset(s)) + tv.getTotalPaddingTop() - sv.getHeight() / 3));
    }
    void rule(Editable t, String s, String re, Function<Matcher, Object[]> f) {
        Matcher m = Pattern.compile(re).matcher(s);
        while (m.find() && md.size() < 30000) for (Object o : f.apply(m)) { t.setSpan(o, m.start(), m.end(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE); md.add(o); }
    }
    /** Basic Markdown styling for .md files; the markup stays visible so offsets/editing are unaffected. */
    void applyMd() {
        Editable t = tv.getText();
        for (Object o : md) t.removeSpan(o);
        md.clear();
        if (!Ui.prefs(this).getBoolean("md", true) || !name.toLowerCase(Locale.ROOT).matches(".*\\.(md|markdown|mdown|mkd)$")) return;
        String s = t.toString(); int ink = th[2] & 0xFFFFFF;
        rule(t, s, "(?m)^(#{1,6})\\s.*$", m -> new Object[]{new StyleSpan(Typeface.BOLD), new RelativeSizeSpan(1.6f - .1f * m.group(1).length()), new ForegroundColorSpan(th[3])});
        rule(t, s, "\\*\\*[^*\\n]+\\*\\*|__[^_\\n]+__", m -> new Object[]{new StyleSpan(Typeface.BOLD)});
        rule(t, s, "(?<![*\\w])\\*[^*\\n]+\\*(?!\\*)|(?<![_\\w])_[^_\\n]+_(?!_)", m -> new Object[]{new StyleSpan(Typeface.ITALIC)});
        rule(t, s, "(?s)```.*?```|`[^`\\n]+`", m -> new Object[]{new TypefaceSpan("monospace"), new BackgroundColorSpan(ink | 0x14000000)});
        rule(t, s, "(?m)^>.*$", m -> new Object[]{new StyleSpan(Typeface.ITALIC), new ForegroundColorSpan(ink | 0xAA000000)});
        rule(t, s, "\\[[^\\]\\n]+\\]\\([^)\\s]+\\)", m -> new Object[]{new ForegroundColorSpan(th[3]), new UnderlineSpan()});
        rule(t, s, "(?m)^\\s*(?:[-*+]|\\d+\\.)\\s", m -> new Object[]{new StyleSpan(Typeface.BOLD), new ForegroundColorSpan(th[3])});
    }
    void setEditing(boolean on) {
        if (on && truncated) { Ui.toast(this, "This file is too large to edit"); return; }
        InputMethodManager im = getSystemService(InputMethodManager.class);
        if (on) {
            tv.setTextIsSelectable(false);
            tv.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
            tv.setHorizontallyScrolling(!Ui.prefs(this).getBoolean("wrap", true));
            tv.setFocusable(true); tv.setFocusableInTouchMode(true); tv.setCursorVisible(true); tv.requestFocus();
            editing = true; // only after the resets above, which re-set the text but are not user edits
            if (!canSave()) Ui.toast(this, "This file can't be saved in place; use Save as… to keep your changes");
            im.showSoftInput(tv, 0);
        } else {
            editing = false;
            im.hideSoftInputFromWindow(tv.getWindowToken(), 0);
            tv.setKeyListener(null); tv.setTextIsSelectable(true); tv.setCursorVisible(false);
            applyMd();
            if (dirty && canSave()) saveText(uri, false);
            else if (dirty) Ui.toast(this, "Not saved yet: use Save as… to keep your changes");
        }
        invalidateOptionsMenu();
    }
    boolean canSave() { return writable && !truncated && uri != null; }
    void saveAs() { if (loaded && !truncated) create(RQ_SAVEAS, mime(name), name); }
    /** MIME type from the file extension, so the system picker keeps the name instead of appending ".txt". */
    static String mime(String name) {
        int dot = name.lastIndexOf('.');
        String m = dot < 0 ? "text/plain" : MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substring(dot + 1).toLowerCase(Locale.ROOT));
        return m == null ? "application/octet-stream" : m;
    }
    /** Writes the text in its encoding, or in UTF-8 when that encoding can't store every character (never "?"). */
    void saveText(Uri dest, boolean sync) {
        if (!loaded) return; // never write an empty buffer over a file that is still loading
        String s = all();
        final boolean fits = charset != null && Charset.forName(charset).newEncoder().canEncode(s);
        if (!fits) { charset = "UTF-8"; bom = false; }
        String cs = charset; boolean b = bom; int r = rev;
        Runnable job = () -> {
            String err = null;
            try (OutputStream o = getContentResolver().openOutputStream(dest, "wt")) {
                if (b) o.write(cs.equals("UTF-8") ? new byte[]{(byte) 0xEF, (byte) 0xBB, (byte) 0xBF} : cs.equals("UTF-16LE") ? new byte[]{(byte) 0xFF, (byte) 0xFE} : new byte[]{(byte) 0xFE, (byte) 0xFF});
                o.write(s.getBytes(Charset.forName(cs)));
            } catch (Exception e) { err = String.valueOf(e.getMessage()); }
            String m = err;
            runOnUiThread(() -> {
                if (m == null && r == rev) dirty = false;              // nothing was typed while saving
                if (m != null && dest.equals(uri)) writable = false;   // offer "Save as…" from now on
                Ui.toast(this, m != null ? "Save failed: " + m : fits ? "Saved" : "Saved as UTF-8 (the old encoding can't store some characters)");
                invalidateOptionsMenu();
            });
        };
        if (sync) job.run(); else new Thread(job).start();
    }
    /** Leaves the document; asks first when edits would be lost (text that can't be saved in place, form entries). */
    void leave() {
        boolean text = tv != null && dirty && !canSave(), forms = pv != null && pv.formsDirty;
        if (!text && !forms) { finish(); return; }
        new AlertDialog.Builder(this).setMessage(text ? "Your changes to this file are not saved." : "Your form entries are not saved.")
                .setPositiveButton(text ? "Save as…" : "Save copy…", (d, w) -> { if (text) saveAs(); else act(SAVE); })
                .setNegativeButton("Discard", (d, w) -> finish()).setNeutralButton(android.R.string.cancel, null).show();
    }
    void toggleTextBookmark() {
        if (big != null) { int off = topOffset(); boolean had = tbm.remove(off); if (!had) tbm.add(off); Ui.toast(this, had ? "Bookmark removed" : "Bookmarked"); return; }
        Layout l = tv.getLayout();
        if (l == null) return;
        int off = topOffset(), line = l.getLineForOffset(off); Integer found = null;
        for (int b : tbm) if (l.getLineForOffset(Math.min(b, tv.length())) == line) found = b;
        if (found != null) tbm.remove(found); else tbm.add(off);
        Ui.toast(this, found != null ? "Bookmark removed" : "Bookmarked");
    }
    static void textPdf(CharSequence t, Typeface tf, OutputStream os) throws IOException {
        PdfDocument d = new PdfDocument(); TextPaint p = new TextPaint(Paint.ANTI_ALIAS_FLAG); p.setTextSize(10.5f); p.setTypeface(tf);
        int W = 595, H = 842, M = 48, line = 0, pg = 1;
        StaticLayout l = StaticLayout.Builder.obtain(t, 0, t.length(), p, W - 2 * M).build();
        while (line < l.getLineCount()) {
            int top = l.getLineTop(line), last = l.getLineForVertical(top + H - 2 * M);
            if (l.getLineBottom(last) > top + H - 2 * M && last > line) last--;
            PdfDocument.Page page = d.startPage(new PdfDocument.PageInfo.Builder(W, H, pg++).create());
            Canvas c = page.getCanvas();
            c.translate(M, M - top); c.clipRect(0, top, W - 2 * M, l.getLineBottom(last)); l.draw(c);
            d.finishPage(page); line = last + 1;
        }
        d.writeTo(os); d.close();
    }

    // ---------- shared: find, lists, print ----------
    void find(String q) {
        if (q == null || q.trim().isEmpty()) return;
        query = q.trim(); bigHit = -1;
        if (pv != null) pv.find(query, k -> Ui.toast(this, k == 0 ? "No matches" : k + " matches"));
        else next(1);
    }
    void next(int d) {
        if (query == null) { act(FIND); return; }
        if (pv != null) { pv.nextHit(d); return; }
        String s = all(); int L = query.length();
        int from = big != null ? (bigHit < 0 ? topOffset() : bigHit + d) : d > 0 ? Math.max(0, tv.getSelectionEnd()) : tv.getSelectionStart() - 1;
        int i = Core.scan(s, query, from, d);
        if (i < 0) i = Core.scan(s, query, d > 0 ? 0 : s.length() - L, d);
        if (i < 0) Ui.toast(this, "Not found"); else { bigHit = i; jump(i, i + L); }
    }
    void results() {
        if (query == null) { act(FIND); return; }
        if (pv != null) { list("Results for “" + query + "”", new ArrayList<>(pv.hitText), pv::showHit); return; }
        String s = all(); ArrayList<CharSequence> items = new ArrayList<>(); ArrayList<Integer> at = new ArrayList<>();
        for (int i = Core.scan(s, query, 0, 1); i >= 0 && items.size() < 500; i = Core.scan(s, query, i + 1, 1)) {
            int ls = s.lastIndexOf('\n', i) + 1, le = s.indexOf('\n', i);
            if (le < 0) le = s.length();
            items.add(s.substring(Math.max(ls, i - 40), Math.min(le, i + query.length() + 60))); at.add(i);
        }
        list("Results for “" + query + "”", items, k -> jump(at.get(k), at.get(k) + query.length()));
    }
    void bookmarks() {
        ArrayList<CharSequence> items = new ArrayList<>(); ArrayList<Integer> at = new ArrayList<>();
        if (pv != null) for (int p : pv.marks) { items.add("Page " + (p + 1)); at.add(p); }
        else for (int b : tbm) { items.add(snip(b, b + 70)); at.add(b); }
        list("Bookmarks", items, i -> { if (pv != null) pv.go(at.get(i)); else jump(at.get(i), at.get(i)); });
    }
    void notesList() {
        ArrayList<CharSequence> items = new ArrayList<>(); ArrayList<int[]> at = new ArrayList<>();
        if (pv != null) for (Object[] e : pv.listing()) { items.add("p." + ((Integer) e[0] + 1) + "   " + e[1]); at.add(new int[]{(Integer) e[0]}); }
        else { Editable t = tv.getText(); for (Mark m : marks()) { int s = t.getSpanStart(m), e = t.getSpanEnd(m); items.add(snip(s, e) + (m.note.isEmpty() ? "" : "\n📝 " + m.note)); at.add(new int[]{s, e}); } }
        list("Notes & highlights", items, i -> { int[] a = at.get(i); if (pv != null) pv.go(a[0]); else jump(a[0], a[1]); });
    }
    void share() {
        StringBuilder b = new StringBuilder("# ").append(name).append("\n\n");
        if (pv != null) for (Object[] e : pv.listing()) b.append("- **p.").append((Integer) e[0] + 1).append("** ").append(String.valueOf(e[1]).replace('\n', ' ')).append('\n');
        else { Editable t = tv.getText(); for (Mark m : marks()) { b.append("> ").append(snip(t.getSpanStart(m), t.getSpanEnd(m))).append("\n\n"); if (!m.note.isEmpty()) b.append(m.note).append("\n\n"); } }
        startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, name).putExtra(Intent.EXTRA_TEXT, b.toString()), "Share notes"));
    }
    void pickColor() {
        boolean penTool = pv != null && (pv.tool == PdfView.PEN || pv.tool >= PdfView.TEXT);
        CharSequence[] items = new CharSequence[COLORS.length];
        for (int i = 0; i < COLORS.length; i++) items[i] = Ui.dot(COLORS[i], CNAMES[i]);
        new AlertDialog.Builder(this).setTitle(penTool ? "Pen, shape & text colour" : "Highlight colour").setItems(items, (d, i) -> {
            Ui.prefs(this).edit().putInt(penTool ? "pen" : "hl", COLORS[i]).apply();
            if (pv != null) { if (penTool) pv.pen = COLORS[i]; else pv.hl = COLORS[i]; }
        }).show();
    }
    void print() {
        SpannableStringBuilder sb = big == null && tv != null ? new SpannableStringBuilder(tv.getText()) : null;
        if (sb != null) for (Object o : sb.getSpans(0, sb.length(), ForegroundColorSpan.class)) sb.removeSpan(o); // theme colours don't belong on white paper
        CharSequence snap = big != null ? big : sb;
        Typeface tf = tv != null ? tv.getTypeface() : null;
        getSystemService(PrintManager.class).print(name, new PrintDocumentAdapter() {
            @Override public void onLayout(PrintAttributes o, PrintAttributes nw, CancellationSignal c, LayoutResultCallback cb, Bundle x) {
                cb.onLayoutFinished(new PrintDocumentInfo.Builder(base() + ".pdf").setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT).build(), true);
            }
            @Override public void onWrite(PageRange[] r, ParcelFileDescriptor fd, CancellationSignal c, WriteResultCallback cb) {
                if (pv != null) pv.saveBytes(true, (b, m) -> { // drawings as page content: the preview and every printer show them
                    if (b != null && !pv.lossy) { write(b, null, fd, cb); return; }
                    try { // encrypted or unusual PDF, or non-Latin text boxes: print the rendered pages instead
                        pv.export(new ParcelFileDescriptor.AutoCloseOutputStream(fd.dup()), err -> { if (err == null) cb.onWriteFinished(new PageRange[]{PageRange.ALL_PAGES}); else cb.onWriteFailed(err); });
                    } catch (IOException e) { cb.onWriteFailed(e.getMessage()); }
                });
                else write(null, snap, fd, cb);
            }
            void write(byte[] b, CharSequence t, ParcelFileDescriptor fd, WriteResultCallback cb) {
                new Thread(() -> {
                    try {
                        FileOutputStream o = new FileOutputStream(fd.getFileDescriptor());
                        if (b != null) o.write(b); else textPdf(t, tf, o);
                        o.flush();
                        runOnUiThread(() -> cb.onWriteFinished(new PageRange[]{PageRange.ALL_PAGES}));
                    } catch (Exception e) { runOnUiThread(() -> cb.onWriteFailed(e.getMessage())); }
                }).start();
            }
        }, null);
    }

    // ---------- menu ----------
    static void item(Menu m, int id, String title, boolean bar) { m.add(0, id, 0, title).setShowAsAction(bar ? MenuItem.SHOW_AS_ACTION_IF_ROOM : MenuItem.SHOW_AS_ACTION_NEVER); }
    /** Action-bar item: the symbol shows in the bar, the full title in the overflow menu on narrow screens. */
    static void bar(Menu m, int id, String title, String symbol) { m.add(0, id, 0, title).setTitleCondensed(symbol).setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM); }
    static void check(Menu m, int id, String title, boolean on) { m.add(0, id, 0, title).setCheckable(true).setChecked(on); }
    boolean pref(String k, boolean def) { return Ui.prefs(this).getBoolean(k, def); }
    @Override public boolean onCreateOptionsMenu(Menu m) {
        boolean pdf = pv != null;
        if (pdf) {
            SubMenu t = m.addSubMenu(0, TOOL, 0, "Tool: " + TOOLS[pv.tool]);
            t.getItem().setTitleCondensed(SYM[pv.tool]).setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS);
            for (int i = 0; i < TOOLS.length; i++) t.add(1, 100 + i, i, SYM[i] + "   " + TOOLS[i]).setCheckable(true).setChecked(i == pv.tool);
            t.setGroupCheckable(1, true, true);
        } else { bar(m, SMALLER, "Smaller text", "A−"); bar(m, BIGGER, "Larger text", "A+"); }
        if (pdf || editing) { bar(m, UNDO, "Undo", "↶"); bar(m, REDO, "Redo", "↷"); }
        bar(m, FIND, "Find", "🔍"); item(m, NEXT, "Next match", false); item(m, PREV, "Previous match", false); item(m, RESULTS, "Search results…", false);
        if (pdf) { item(m, TOC, "Contents…", false); item(m, GOTO, "Go to page…", false); }
        else if (big == null) { item(m, EDIT, editing ? "Done editing" : "Edit text", false); item(m, SAVE, "Save", false); item(m, SAVEAS, "Save as…", false); }
        else if (!truncated) item(m, SAVEAS, "Save as…", false);
        check(m, BMARK, pdf ? "Bookmark this page" : "Bookmark this spot", pdf && pv.n > 0 && pv.marks.contains(pv.curPage()));
        item(m, BMARKS, "Bookmarks…", false);
        item(m, SPEAK, speaking ? "Stop reading aloud" : "Read aloud", false);
        if (pdf) { item(m, OCR, "Recognize text (OCR)…", false); item(m, COPY, "Copy page text", false); }
        SubMenu v = m.addSubMenu(0, VIEW, 0, "View");
        if (pdf) { check(v, PAGED, "Page by page", pref("paged", false)); check(v, SPREAD, "Two-page spread", pref("spread", false)); check(v, TINT, "Tint pages with theme", pref("tint", true)); }
        else {
            if (big == null) { check(v, WRAP, "Word wrap", pref("wrap", true)); check(v, LINES, "Line numbers", pref("lines", false)); check(v, MD, "Markdown formatting (.md)", pref("md", true)); }
            item(v, FONT, "Font: " + FNAMES[Ui.prefs(this).getInt("font", 0) % 3], false); item(v, ENC, "Encoding: " + (charset == null ? "auto" : charset) + "…", false);
        }
        item(v, FOCUS, "Focus mode", false); check(v, AWAKE, "Keep screen on", pref("awake", true));
        item(m, COLOR, "Colour…", false); item(m, NOTES, "Notes & highlights…", false); item(m, SHARE, "Share notes (Markdown)", false);
        if (pdf) { item(m, SAVE, "Save copy with annotations…", false); item(m, FLAT, "Export flattened PDF…", false); }
        item(m, PRINT, "Print…", false); item(m, THEME, "Theme…", false); item(m, ABOUT, "About", false);
        return true;
    }
    @Override public boolean onOptionsItemSelected(MenuItem it) {
        int id = it.getItemId();
        if (id == android.R.id.home) { leave(); return true; }
        if (id == TOOL || id == VIEW) return super.onOptionsItemSelected(it);
        if (id >= 100 && id < 100 + TOOLS.length) {
            pv.tool = id - 100; invalidateOptionsMenu();
            if (pv.tool != PdfView.PAN && pv.tool != PdfView.NOTE && pv.tool != PdfView.TEXT) Ui.toast(this, TOOLS[pv.tool] + " · two fingers to scroll and zoom");
            else if (pv.tool != PdfView.PAN) Ui.toast(this, "Tap the page to place it");
            return true;
        }
        act(id);
        return true;
    }
    void toggle(String k, boolean def) { Ui.prefs(this).edit().putBoolean(k, !pref(k, def)).apply(); invalidateOptionsMenu(); }
    void act(int id) {
        switch (id) {
            case UNDO: if (pv != null) pv.undo(); else if (editing) tv.onTextContextMenuItem(android.R.id.undo); break;
            case REDO: if (pv != null) pv.redo(); else if (editing) tv.onTextContextMenuItem(android.R.id.redo); break;
            case FIND: Ui.prompt(this, "Find", query, null, this::find).setSingleLine(true); break;
            case NEXT: next(1); break;
            case PREV: next(-1); break;
            case RESULTS: results(); break;
            case GOTO: Ui.prompt(this, "Go to page (1–" + pv.n + ")", "", null, s -> {
                    try { pv.go(Integer.parseInt(s.trim()) - 1); } catch (Exception ignored) { }
                }).setInputType(InputType.TYPE_CLASS_NUMBER); break;
            case TOC: if (toc != null) showToc(); else pv.contents(r -> { toc = r; showToc(); }); break;
            case BMARK: if (pv != null) pv.toggleBookmark(); else toggleTextBookmark(); invalidateOptionsMenu(); break;
            case BMARKS: bookmarks(); break;
            case SPEAK: if (speaking) stopSpeech(); else readAloud(); break;
            case OCR: { int p = pv.curPage(); Ui.toast(this, "Recognizing text…"); pv.ocr(p, s -> showText("Text on page " + (p + 1), s)); } break;
            case COPY: pv.pageText(pv.curPage(), s -> { if (s.isEmpty()) Ui.toast(this, "No text layer here, try Recognize text (OCR)"); else copy(s); }); break;
            case PAGED: case SPREAD: toggle(id == PAGED ? "paged" : "spread", false); pv.setMode(pref("paged", false), pref("spread", false)); break;
            case TINT: toggle("tint", true); pv.setColors(th, pref("tint", true)); break;
            case FOCUS: setFocusMode(!focus); break;
            case AWAKE: toggle("awake", true);
                if (pref("awake", true)) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                break;
            case COLOR: pickColor(); break;
            case NOTES: notesList(); break;
            case SHARE: share(); break;
            case SAVE: if (pv != null) new AlertDialog.Builder(this).setTitle("Save copy with annotations")
                        .setItems(new CharSequence[]{"Part of the page\nShows in every app and when printed", "Editable annotations\nFor desktop PDF editors"},
                                (d, i) -> { editableSave = i == 1; create(RQ_SAVE, "application/pdf", base() + "-annotated.pdf"); }).show();
                else if (big != null || !dirty) Ui.toast(this, "No changes to save");
                else if (canSave()) saveText(uri, false); else saveAs();
                break;
            case SAVEAS: saveAs(); break;
            case FLAT: create(RQ_FLAT, "application/pdf", base() + "-flattened.pdf"); break;
            case PRINT: print(); break;
            case THEME: if (tv != null && dirty && !canSave()) Ui.toast(this, "Save your changes first (Save as…)"); // the theme change restarts this screen
                else Ui.pickTheme(this);
                break;
            case ABOUT: Ui.about(this); break;
            case BIGGER: case SMALLER: {
                float z = Math.max(10, Math.min(40, Ui.prefs(this).getFloat("ts", 17) + (id == BIGGER ? 1 : -1)));
                Ui.prefs(this).edit().putFloat("ts", z).apply(); tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, z); fitText(); refreshBig();
            } break;
            case EDIT: setEditing(!editing); break;
            case WRAP: case LINES: case MD: {
                toggle(id == WRAP ? "wrap" : id == LINES ? "lines" : "md", id != LINES);
                tv.numbers = pref("lines", false);
                if (id == MD) applyMd();
                fitText(); tv.invalidate();
            } break;
            case FONT: { int f = (Ui.prefs(this).getInt("font", 0) + 1) % 3; Ui.prefs(this).edit().putInt("font", f).apply(); tv.setTypeface(FONTS[f]); refreshBig(); invalidateOptionsMenu(); } break;
            case ENC: new AlertDialog.Builder(this).setTitle("Text encoding").setItems(ENCS, (d, i) -> loadText(ENCS[i], textState())).show(); break;
        }
    }
    @Override public boolean onKeyDown(int k, KeyEvent e) {
        if (e.isCtrlPressed()) {
            int a = k == KeyEvent.KEYCODE_F ? FIND : k == KeyEvent.KEYCODE_G ? (e.isShiftPressed() ? PREV : NEXT) : k == KeyEvent.KEYCODE_Z ? (e.isShiftPressed() ? REDO : UNDO)
                    : k == KeyEvent.KEYCODE_Y ? REDO : k == KeyEvent.KEYCODE_S ? SAVE : k == KeyEvent.KEYCODE_P ? PRINT : k == KeyEvent.KEYCODE_B ? BMARK : 0;
            if (a != 0) { act(a); return true; }
            if (pv != null && (k == KeyEvent.KEYCODE_EQUALS || k == KeyEvent.KEYCODE_PLUS)) { pv.zoomBy(1.25f); return true; }
            if (pv != null && k == KeyEvent.KEYCODE_MINUS) { pv.zoomBy(.8f); return true; }
        }
        if (pv != null) {
            float line = 80 * getResources().getDisplayMetrics().density;
            if (k == KeyEvent.KEYCODE_PAGE_DOWN || k == KeyEvent.KEYCODE_SPACE) { pv.step(e.isShiftPressed() ? -1 : 1); return true; }
            if (k == KeyEvent.KEYCODE_PAGE_UP) { pv.step(-1); return true; }
            if (pv.paged && (k == KeyEvent.KEYCODE_DPAD_RIGHT || k == KeyEvent.KEYCODE_DPAD_LEFT)) { pv.step(k == KeyEvent.KEYCODE_DPAD_RIGHT ? 1 : -1); return true; }
            if (k == KeyEvent.KEYCODE_DPAD_DOWN || k == KeyEvent.KEYCODE_DPAD_UP) { pv.scrollBy2(0, k == KeyEvent.KEYCODE_DPAD_DOWN ? line : -line); return true; }
        }
        return super.onKeyDown(k, e);
    }

    @Override protected void onActivityResult(int rq, int rs, Intent d) {
        if (rs != RESULT_OK || d == null || d.getData() == null) return;
        Uri out = d.getData();
        if (rq == RQ_SAVEAS && tv != null) { saveText(out, false); return; }
        if (pv == null) return;
        if (rq == RQ_FLAT) try {
            OutputStream os = getContentResolver().openOutputStream(out, "w");
            Ui.toast(this, "Exporting…");
            pv.export(os, err -> Ui.toast(this, err == null ? "Saved flattened PDF" : "Export failed: " + err));
        } catch (Exception e) { Ui.toast(this, "Export failed"); }
        if (rq == RQ_SAVE) {
            Ui.toast(this, "Saving…");
            pv.saveBytes(!editableSave, (bytes, msg) -> {
                if (bytes == null) { // don't leave the empty file the picker created
                    try { DocumentsContract.deleteDocument(getContentResolver(), out); } catch (Exception ignored) { }
                    Ui.toast(this, msg); return;
                }
                new Thread(() -> {
                    String err = null;
                    try (OutputStream os = getContentResolver().openOutputStream(out, "w")) { os.write(bytes); } catch (Exception e) { err = e.getMessage(); }
                    String m = err != null ? "Save failed: " + err : msg != null ? msg : "Saved copy";
                    boolean ok = err == null;
                    runOnUiThread(() -> { if (ok && pv != null) pv.formsDirty = false; Ui.toast(this, m); });
                }).start();
            });
        }
    }

    // ---------- persistence: annotations, bookmarks and position in a per-document JSON sidecar ----------
    @Override protected void onPause() {
        super.onPause();
        JSONObject o = null; String prog = null;
        if (pv != null && pv.n > 0) { o = pv.save(); prog = "p. " + (pv.curPage() + 1) + "/" + pv.n; }
        else if (tv != null && (big != null || tv.getLayout() != null)) {
            o = textState();
            prog = (big != null ? lv.getFirstVisiblePosition() * 100 / Math.max(1, cs.length - 1) : Math.min(100, sv.getScrollY() * 100 / Math.max(1, tv.getHeight() - sv.getHeight()))) + "%";
            if (dirty && canSave()) saveText(uri, true); // synchronous: must be on disk before this screen can restart
        }
        if (o != null) try (FileOutputStream f = new FileOutputStream(side)) { f.write(o.toString().getBytes(StandardCharsets.UTF_8)); } catch (Exception ignored) { }
        if (inRecents && prog != null) { Ui.addRecent(this, uri, name, pv != null ? "PDF" : "TEXT", prog); Ui.shortcut(this, uri, name); }
    }
    @Override protected void onSaveInstanceState(Bundle o) { // form entries live only in the renderer: replay them after a restart
        super.onSaveInstanceState(o);
        if (pv != null && !pv.edits.isEmpty()) { o.putParcelableArrayList("forms", pv.edits); o.putBoolean("formsDirty", pv.formsDirty); }
    }
    JSONObject readSide() {
        try (FileInputStream f = new FileInputStream(side)) { return new JSONObject(new String(f.readAllBytes(), StandardCharsets.UTF_8)); }
        catch (Exception e) { return null; }
    }
    @Override protected void onDestroy() {
        super.onDestroy();
        if (tts != null) tts.shutdown();
        if (pv != null) pv.close();
    }
}
