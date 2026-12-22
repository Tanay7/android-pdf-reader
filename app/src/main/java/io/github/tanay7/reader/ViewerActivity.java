package io.github.tanay7.reader;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Path;
import android.graphics.drawable.GradientDrawable;
import android.media.ExifInterface;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.pdf.PdfDocument;
import android.graphics.pdf.models.FormEditRecord;
import android.webkit.MimeTypeMap;
import android.net.Uri;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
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
import android.util.SparseArray;
import android.util.TypedValue;
import android.view.ActionMode;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.Menu;
import android.view.MenuItem;
import android.view.SubMenu;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.view.textclassifier.TextClassifier;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ScrollView;
import android.widget.AbsListView;
import android.widget.BaseAdapter;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.ListView;
import android.widget.TextView;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;
import java.util.zip.ZipFile;

import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.BufferedOutputStream;
import java.io.FileInputStream;
import java.nio.channels.FileChannel;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.DateFormat;
import java.util.Date;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.IntConsumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Reader/annotator for PDFs (PdfView) and text files (selectable/editable text with highlights, notes, Markdown). */
public class ViewerActivity extends Activity implements PdfView.Host {
    static final int UNDO = 1, REDO = 2, FIND = 3, NEXT = 4, PREV = 5, RESULTS = 6, GOTO = 7, TOC = 8, BMARK = 9, BMARKS = 10, SPEAK = 11,
            OCR = 12, COPY = 13, PAGED = 14, SPREAD = 15, TINT = 16, FOCUS = 17, AWAKE = 18, COLOR = 19, NOTES = 20, SHARE = 21, SAVE = 22,
            FLAT = 23, PRINT = 24, THEME = 25, BIGGER = 26, SMALLER = 27, EDIT = 28, SAVEAS = 29, WRAP = 30, LINES = 31, MD = 32, FONT = 33,
            ENC = 34, ABOUT = 35, BACK = 36, PAGES = 37, TURN = 38, VOL = 39, AUTO = 40, REFLOW = 41, TRIM = 42, SIG = 43, PIC = 44, STAMP = 45,
            NOTESFILE = 46, PNG = 47, REPLACE = 48, COUNT = 49, OCRALL = 50, STOPFIND = 51, ATTACH = 52, WEBVIEW = 53, SLIDES = 54, WSTYLE = 55, INSERT = 97, VIEW = 98, TOOL = 99,
            RQ_SAVE = 7, RQ_FLAT = 8, RQ_SAVEAS = 9, RQ_MERGE = 10, RQ_PAGES = 11, RQ_PIC = 12, RQ_PNG = 13, RQ_NOTES = 14, RQ_OCR = 15, RQ_ATTACH = 16, MAXB = 4_000_000, LARGE = 250_000;
    static final String[] TOOLS = {"Pan / select text", "Pen", "Highlighter", "Eraser", "Sticky note", "Text box", "Line", "Arrow", "Rectangle", "Oval", "Select · move · resize", "Edit PDF text"},
            SYM = {"✋", "✎", "🖍", "⌫", "📝", "T", "╱", "➚", "▭", "◯", "⬚", "Aa"},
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
        Rich.Doc rich; // a Word document's look: its pictures and table rows are as wide as the text may be
        @Override protected void onMeasure(int ws, int hs) {
            if (rich != null && MeasureSpec.getMode(ws) != MeasureSpec.UNSPECIFIED) rich.avail = MeasureSpec.getSize(ws) - getCompoundPaddingLeft() - getCompoundPaddingRight();
            super.onMeasure(ws, hs);
        }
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

    /** Holds the PDF view turned by 0, 90, 180 or 270 degrees ("Rotate view"); touches are turned with it. */
    static final class Turn extends FrameLayout {
        int deg;
        Turn(Context c) { super(c); }
        @Override protected void onMeasure(int ws, int hs) {
            int W = MeasureSpec.getSize(ws), H = MeasureSpec.getSize(hs);
            setMeasuredDimension(W, H);
            int iw = Math.max(0, W - getPaddingLeft() - getPaddingRight()), ih = Math.max(0, H - getPaddingTop() - getPaddingBottom());
            boolean side = deg % 180 != 0;
            for (int i = 0; i < getChildCount(); i++)
                getChildAt(i).measure(MeasureSpec.makeMeasureSpec(side ? ih : iw, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(side ? iw : ih, MeasureSpec.EXACTLY));
        }
        @Override protected void onLayout(boolean ch, int l, int t, int r, int b) {
            int iw = r - l - getPaddingLeft() - getPaddingRight(), ih = b - t - getPaddingTop() - getPaddingBottom();
            for (int i = 0; i < getChildCount(); i++) {
                View v = getChildAt(i);
                v.layout(getPaddingLeft(), getPaddingTop(), getPaddingLeft() + v.getMeasuredWidth(), getPaddingTop() + v.getMeasuredHeight());
                v.setPivotX(0); v.setPivotY(0); v.setRotation(deg); // turned about its top-left corner, then moved back into place
                v.setTranslationX(deg == 90 || deg == 180 ? iw : 0); v.setTranslationY(deg == 180 || deg == 270 ? ih : 0);
            }
        }
    }
    /** Signature pad: strokes in pixels, NaN between strokes. */
    static final class Pad extends View {
        final Path path = new Path(); final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG); float[] a = new float[256]; int len;
        Pad(Context c) { super(c); p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(3 * c.getResources().getDisplayMetrics().density); p.setStrokeCap(Paint.Cap.ROUND); p.setStrokeJoin(Paint.Join.ROUND); setBackgroundColor(0xFFFFFFFF); }
        void put(float x, float y) { if (len + 2 > a.length) a = Arrays.copyOf(a, len * 2); a[len++] = x; a[len++] = y; }
        @Override public boolean onTouchEvent(MotionEvent e) {
            float x = e.getX(), y = e.getY();
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN) { if (len > 0) put(Float.NaN, Float.NaN); path.moveTo(x, y); path.lineTo(x + .01f, y); put(x, y); getParent().requestDisallowInterceptTouchEvent(true); }
            else if (e.getActionMasked() == MotionEvent.ACTION_MOVE) { for (int h = 0; h < e.getHistorySize(); h++) { path.lineTo(e.getHistoricalX(h), e.getHistoricalY(h)); put(e.getHistoricalX(h), e.getHistoricalY(h)); } path.lineTo(x, y); put(x, y); }
            else if (e.getActionMasked() == MotionEvent.ACTION_UP) performClick();
            invalidate(); return true;
        }
        @Override public boolean performClick() { return super.performClick(); }
        @Override protected void onDraw(Canvas c) { p.setColor(0xFF1E3A8A); c.drawPath(path, p); }
        void clear() { path.reset(); len = 0; invalidate(); }
        /** Strokes scaled to 1000 units across the signature's width, top-left at 0,0; null if nothing was drawn. */
        String norm() {
            float x0 = Float.MAX_VALUE, y0 = Float.MAX_VALUE, x1 = -Float.MAX_VALUE;
            for (int j = 0; j + 1 < len; j += 2) if (!Float.isNaN(a[j])) { x0 = Math.min(x0, a[j]); x1 = Math.max(x1, a[j]); y0 = Math.min(y0, a[j + 1]); }
            if (x1 - x0 < 4) return null;
            float[] o = new float[len]; float k = 1000 / (x1 - x0);
            for (int j = 0; j + 1 < len; j += 2) { o[j] = Float.isNaN(a[j]) ? Float.NaN : (a[j] - x0) * k; o[j + 1] = Float.isNaN(a[j + 1]) ? Float.NaN : (a[j + 1] - y0) * k; }
            return Core.pts(o, len);
        }
    }

    Uri uri; String name, query, sharedText, charset; File side; int[] th; int savedOff, ttsPage = -1, rev; Bundle state;
    // saving: one at a time, whichever window; the change the file holds; leaving: the screen closes once saved. A result that came back
    // from the system's screens while the document was being read again (Android had stopped the app): it waits (pend).
    // Changes that can't be saved in the file are kept by the app while it is away (draft); base: the file as it was read (Ui.stamp)
    static final Object WRITING = new Object(); int savedRev = -1; boolean leaving, opening; Object[] pend; volatile String base = ""; Uri first; // first: the file this screen was opened with
    boolean focus, speaking, ttsOk, ttsInit, editing, dirty, loaded, truncated, bom, inRecents, writable, editableSave, reflow, backOn, editNew, converted, asText;
    boolean replacing; // many places are being replaced: the lines are counted once, after the last
    int insAt, insN; // text just typed: in a Word document, at a line's start it takes the look of what follows (as in Word)
    final List<Object[]> attach = new ArrayList<>(); Object[] saving; // an e-mail's attachments {name, bytes}; the one being saved
    PdfView pv; TextPane tv; ScrollView sv; FrameLayout tbox; TextToSpeech tts; ArrayList<Object[]> toc; Turn frame; Pages pages; ListView rv; String ocrText;
    int pngPage; float textAuto, textAcc; long textLast;
    final SparseArray<String> rtext = new SparseArray<>();
    final Runnable textScroll = this::textStep;
    final OnBackInvokedCallback backJump = () -> { if (pv != null) pv.goBack(); }, exitReflow = () -> setReflow(false);
    String big; int[] cs = {}; ListView lv; JSONArray keepMarks; int bigHit = -1; // large-file view
    // a text file over MAXB bytes, read where it is whatever its size: the file, the current match {chunk, offset}, bookmarks
    // (byte offsets of chunk starts), the saved state it came with, the place to go once read that far, what it is doing
    Word word; File wordSrc; JSONObject wordState; // a Word file being edited: its paragraphs, a copy of the file, the reading view's state
    BigFile huge; int[] hHit; final TreeSet<Long> hbm = new TreeSet<>(); JSONObject hugeState; long hugeWant = -1; String hugeRead, hugeBusy;
    long[] hugeOld; boolean hugeMoved, hugeShown; long hugeT0;
    int hugeN; // the huge file's chunks its list shows: changed only on this thread, with the list told (the index grows on another)
    // a file another app could only stream to us, copied into the cache to be read at any place; a huge workbook's sheets as text
    volatile File streamCopy, sheetText; // places earlier versions saved as char offsets {place, bookmarks...}, to convert; the reader has scrolled
    volatile int hugeJob; // a newer search, count or close stops the running one
    final java.util.concurrent.ExecutorService hugeTasks = java.util.concurrent.Executors.newSingleThreadExecutor();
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
        first = uri;
        if (b != null) {
            Uri u = b.getParcelable("doc", Uri.class); if (u != null) { uri = u; sharedText = null; } // saved under another name since (become)
            pngPage = b.getInt("png"); editableSave = b.getBoolean("editable"); ocrText = b.getString("ocr");
        }
        if (uri == null && sharedText == null) { finish(); return; }
        getOnBackInvokedDispatcher().registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::leave);
        th = Ui.colors(this);
        String sub = in.getStringExtra(Intent.EXTRA_SUBJECT);
        name = uri != null ? Ui.name(this, uri) : sub != null ? sub : "Shared text";
        setTitle(name);
        boolean pdf = uri != null && ("application/pdf".equals(getContentResolver().getType(uri)) || name.toLowerCase(Locale.ROOT).endsWith(".pdf") || "pdf".equals(in.getStringExtra("as")));
        if (uri != null) {
            int may = Ui.access(this, in, uri); inRecents = (may & Ui.LASTING) != 0; writable = (may & Ui.WRITE) != 0;
            if (inRecents) Ui.addRecent(this, uri, name, pdf ? "PDF" : MainActivity.kind(name), null);
            if (!pdf && !in.getBooleanExtra("astext", false) && SheetActivity.TYPES.contains(ext())) { // a spreadsheet: the grid (its "View as text" comes back here)
                startActivity(new Intent(this, SheetActivity.class).setData(uri).putExtra("temp", in.getBooleanExtra("temp", false)).addFlags(Ui.grants(uri, writable))); // it can save changes where this could
                finish();
                return;
            }
            if (!pdf && !in.getBooleanExtra("astext", false) && SlidesActivity.TYPES.contains(ext())) { // a presentation: its slides (their "View as text" comes back here)
                startActivity(new Intent(this, SlidesActivity.class).setData(uri).putExtra("temp", in.getBooleanExtra("temp", false)).addFlags(Ui.grants(uri, writable)));
                finish();
                return;
            }
        }
        editNew = in.getBooleanExtra("edit", false); // a new, empty text file: start in editing mode
        // highlights, bookmarks and the place are text offsets: a document shown converted (a formatted web page, an e-mail
        // earlier versions showed as source...) keeps them apart from its source view. Types converted since v3.1 keep theirs.
        side = new File(getFilesDir(), sideName(uri != null ? uri.toString() : sharedText, uri != null && !pdf && converts(ext()), ext()));
        if (getActionBar() != null) getActionBar().setDisplayHomeAsUpEnabled(true);
        if (Ui.prefs(this).getBoolean("awake", true)) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (pdf) openPdf(null); else openText();
    }

    void fail(Exception e) { Ui.toast(this, "Can't open: " + Ui.why(e)); finish(); }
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

    /** A presentation shown as its text: its slides again (the slides screen). */
    void asSlides() {
        startActivity(new Intent(this, SlidesActivity.class).setData(uri).addFlags(Ui.grants(uri, writable)).putExtra("temp", getIntent().getBooleanExtra("temp", false)));
        finish();
    }

    // ---------- PDF ----------
    void openPdf(String pass) {
        if (pv == null) {
            pv = new PdfView(this);
            pv.host = this; pv.src = uri;
            ArrayList<FormEditRecord> fe = state == null ? null : state.getParcelableArrayList("forms", FormEditRecord.class);
            if (fe != null) { pv.edits.addAll(fe); pv.formsDirty = state.getBoolean("formsDirty"); }
            String oe = state == null ? null : state.getString("objEdits");
            if (oe != null) try {
                JSONArray a = new JSONArray(oe);
                for (int i = 0; i < a.length(); i++) pv.objEdits.add(new Object[]{a.getJSONArray(i).getInt(0), a.getJSONArray(i).getInt(1), a.getJSONArray(i).getString(2)});
                pv.formsDirty = state.getBoolean("formsDirty");
            } catch (Exception ignored) { }
            pv.pen = Ui.prefs(this).getInt("pen", pv.pen); pv.hl = Ui.prefs(this).getInt("hl", pv.hl);
            pv.penW = Ui.prefs(this).getFloat("penW", pv.penW); pv.hlW = Ui.prefs(this).getFloat("hlW", pv.hlW);
            pv.paged = Ui.prefs(this).getBoolean("paged", false); pv.spread = Ui.prefs(this).getBoolean("spread", false);
            pv.setColors(th, Ui.prefs(this).getBoolean("tint", true));
            JSONObject o = readSide();
            if (o != null) pv.load(o);
            frame = new Turn(this); frame.deg = pv.turn;
            frame.addView(pv);
            Ui.content(this, frame);
        }
        ParcelFileDescriptor fd;
        try { fd = streamCopy != null ? ParcelFileDescriptor.open(streamCopy, ParcelFileDescriptor.MODE_READ_ONLY) : getContentResolver().openFileDescriptor(uri, "r"); } catch (Exception e) { fail(e); return; }
        if (fd != null && streamCopy == null && fd.getStatSize() < 0) { // an app that only streams it: Android's renderer needs a file it can read at any place
            try { fd.close(); } catch (IOException ignored) { }
            new Thread(() -> {
                File f = null;
                try (InputStream in = getContentResolver().openInputStream(uri)) { if (in != null) f = copyStream(null, in); } catch (Exception ignored) { }
                File ff = f;
                runOnUiThread(() -> {
                    if (Ui.gone(this)) { if (ff != null) ff.delete(); return; }
                    if (ff == null) { fail(new IOException("this file could not be read")); return; }
                    streamCopy = ff; pv.src = Uri.fromFile(ff); openPdf(pass);
                });
            }, "copy").start();
            return;
        }
        pv.open(fd, pass, e -> {
            if (Ui.gone(this)) return;
            if (e == null) { invalidateOptionsMenu(); pended(); return; }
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
        list("Contents", items, i -> { int p = (Integer) toc.get(i)[1]; if (p >= 0) pv.jump(p); });
    }
    void showText(String title, String s) {
        if (Ui.gone(this)) return; // OCR can finish after the document was closed
        if (s == null || s.trim().isEmpty()) { Ui.toast(this, "No text recognized"); return; }
        ocrText = s;
        TextView t = new TextView(this);
        t.setText(s.length() > 200_000 ? s.substring(0, 200_000) + "\n\n… (use Save to keep all of it)" : s); t.setTextClassifier(TextClassifier.NO_OP); t.setTextIsSelectable(true);
        int p = Ui.dp(this, 22); t.setPadding(p, p / 2, p, 0);
        ScrollView w = new ScrollView(this); w.addView(t);
        new AlertDialog.Builder(this).setTitle(title).setView(w).setPositiveButton("Copy", (d, i) -> copy(s))
                .setNeutralButton("Save…", (d, i) -> create(RQ_OCR, "text/plain", base() + "-text.txt")).setNegativeButton("Close", null).show();
    }
    @Override public void toggleFocus() { setFocusMode(!focus); }
    /** PdfView changed something the menu or the back gesture depends on (history, search, auto-scroll, tool). */
    @Override public void state() {
        boolean want = pv != null && !pv.back.isEmpty() && !reflow;
        if (want != backOn) { // back first returns to where a link, the contents or a search jumped from
            backOn = want;
            if (want) getOnBackInvokedDispatcher().registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, backJump);
            else getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(backJump);
        }
        invalidateOptionsMenu();
    }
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
        if (huge != null) { // from the top of the screen, up to ~300,000 characters
            StringBuilder t = new StringBuilder();
            for (int k = hugeTop(); k < huge.count() && t.length() < 300_000; k++) t.append(huge.chunk(k));
            ttsPage = -1; queue(t.toString()); tts.playSilentUtterance(1, TextToSpeech.QUEUE_ADD, "done");
            return;
        }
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

    // ---------- zoom ----------
    /** The text size range (sp) of the reading text: A− and A+ step through it, two fingers zoom through it. */
    static final float MINTS = 8, MAXTS = 64;
    /** The reading text at size z (sp), here and from now on. */
    void textSize(float z) {
        Ui.prefs(this).edit().putFloat("ts", z).apply();
        if (tv != null) { tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, z); fitText(); refreshBig(); }
        if (rv != null) ((BaseAdapter) rv.getAdapter()).notifyDataSetChanged();
    }
    /**
     * Two fingers on the reading text (a document, a long file's list, a PDF's text): the text and its pictures zoom,
     * shown at once by scaling what is on screen, then set as the text size when the fingers lift, with the place under
     * them kept where it was shown. On a document's text, a tap on a picture or chart opens it in the picture viewer.
     */
    final class Zoom extends ScaleGestureDetector.SimpleOnScaleGestureListener {
        final ScaleGestureDetector sd = new ScaleGestureDetector(ViewerActivity.this, this); GestureDetector taps; ViewGroup v;
        boolean on; float f = 1, ts0, fx, fy; int anchor = -1, anchorY, first = -1, firstTop;
        Zoom() { sd.setQuickScaleEnabled(false); }
        /** Whether e (sent to v, in its own coordinates) is the zoom's: then v must not act on it. */
        boolean touch(MotionEvent e) {
            MotionEvent g = MotionEvent.obtain(e); g.transform(v.getMatrix()); sd.onTouchEvent(g); g.recycle(); // as if v were not scaled
            if (!on && taps != null) taps.onTouchEvent(e);
            boolean mine = on;
            int a = e.getActionMasked(); if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) on = false;
            return mine;
        }
        @Override public boolean onScaleBegin(ScaleGestureDetector d) {
            on = true; f = 1; ts0 = Ui.prefs(ViewerActivity.this).getFloat("ts", 17); fx = d.getFocusX(); fy = d.getFocusY(); anchor = -1; first = -1;
            v.setPivotX(fx); v.setPivotY(fy);
            if (v == sv && tv != null && tv.getLayout() != null) { // the line under the fingers
                Layout l = tv.getLayout(); int line = l.getLineForVertical(Math.max(0, Math.round(fy + sv.getScrollY()) - tv.getTotalPaddingTop()));
                anchor = l.getLineStart(line); anchorY = l.getLineTop(line) + tv.getTotalPaddingTop() - sv.getScrollY();
            } else if (v instanceof ListView) { ListView w = (ListView) v; first = w.getFirstVisiblePosition(); View c = w.getChildAt(0); firstTop = c == null ? 0 : c.getTop(); }
            return true;
        }
        @Override public boolean onScale(ScaleGestureDetector d) {
            f = Math.max(MINTS / ts0, Math.min(MAXTS / ts0, f * d.getScaleFactor()));
            v.setScaleX(f); v.setScaleY(f);
            return true;
        }
        @Override public void onScaleEnd(ScaleGestureDetector d) {
            float z = Math.max(MINTS, Math.min(MAXTS, Math.round(ts0 * f * 2) / 2f)), k = f;
            if (Math.abs(z - ts0) < .25f) { v.setScaleX(1); v.setScaleY(1); return; }
            textSize(z);
            v.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() { // laid out again: shown at the new size, where it was shown
                @Override public boolean onPreDraw() {
                    v.getViewTreeObserver().removeOnPreDrawListener(this);
                    v.setScaleX(1); v.setScaleY(1);
                    if (v == sv && anchor >= 0 && tv.getLayout() != null) {
                        Layout l = tv.getLayout(); int top = l.getLineTop(l.getLineForOffset(Math.min(anchor, tv.length()))) + tv.getTotalPaddingTop();
                        sv.scrollTo(sv.getScrollX(), Math.max(0, Math.round(top - (fy + (anchorY - fy) * k))));
                    } else if (first >= 0 && v instanceof ListView) ((ListView) v).setSelectionFromTop(first, Math.round(fy + (firstTop - fy) * k));
                    return false;
                }
            });
        }
    }
    /** A scroller of the reading text that zooms with two fingers, and opens a picture tapped. */
    ScrollView zoomingScroll() {
        Zoom z = new Zoom();
        ScrollView s = new ScrollView(this) {
            @Override public boolean dispatchTouchEvent(MotionEvent e) {
                boolean was = z.on;
                if (z.touch(e)) { if (!was) { MotionEvent c = MotionEvent.obtain(e); c.setAction(MotionEvent.ACTION_CANCEL); super.dispatchTouchEvent(c); c.recycle(); } return true; } // not a scroll or a selection
                return super.dispatchTouchEvent(e);
            }
        };
        z.v = s;
        z.taps = new GestureDetector(this, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onSingleTapConfirmed(MotionEvent e) { return picture(e.getX(), e.getY()); }
        });
        return s;
    }
    /** A list of reading text that zooms with two fingers. */
    ListView zoomingList() {
        Zoom z = new Zoom();
        ListView l = new ListView(this) {
            @Override public boolean dispatchTouchEvent(MotionEvent e) {
                boolean was = z.on;
                if (z.touch(e)) { if (!was) { MotionEvent c = MotionEvent.obtain(e); c.setAction(MotionEvent.ACTION_CANCEL); super.dispatchTouchEvent(c); c.recycle(); } return true; }
                return super.dispatchTouchEvent(e);
            }
        };
        z.v = l;
        return l;
    }
    /** A tap at x, y of the reading text's scroller: on a picture or chart of a Word document, it opens in the picture viewer, to zoom into. */
    boolean picture(float x, float y) {
        if (editing || tv == null || sv == null) return false;
        View hs = (View) tv.getParent();
        Rich.Pic p = Rich.picAt(tv, x + hs.getScrollX() - tv.getLeft(), y + sv.getScrollY() - hs.getTop() - tv.getTop());
        if (p == null) return false;
        File dir = new File(getCacheDir(), "pictures");
        new Thread(() -> {
            File f = null; String err = null;
            try { f = p.file(dir); } catch (Exception | OutOfMemoryError e) { err = Ui.why(e); }
            File f0 = f; String m = err;
            runOnUiThread(() -> {
                if (Ui.gone(this)) return;
                if (f0 == null) { Ui.toast(this, "Can't show this picture: " + m); return; }
                startActivity(MainActivity.viewer(this, Uri.fromFile(f0), f0.getName()).putExtra("temp", true));
            });
        }).start();
        return true;
    }

    // ---------- text ----------
    void openText() {
        tv = new TextPane(this); sv = zoomingScroll(); HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.addView(tv); sv.addView(hs); sv.setFillViewport(true); sv.setBackgroundColor(th[1]); tv.sv = sv;
        tbox = new FrameLayout(this); tbox.addView(sv); tbox.addView(new Ui.Bar(this, sv, th[3]), new FrameLayout.LayoutParams(Ui.dp(this, 28), -1, Gravity.END));
        tv.setTextColor(th[2]); tv.setHighlightColor((th[3] & 0xFFFFFF) | 0x55000000); tv.setLineSpacing(0, 1.3f);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, Ui.prefs(this).getFloat("ts", 17));
        tv.setTypeface(FONTS[Ui.prefs(this).getInt("font", 0) % 3]);
        tv.numbers = Ui.prefs(this).getBoolean("lines", false);
        tv.setKeyListener(null); tv.setTextIsSelectable(true);
        sv.addOnLayoutChangeListener((v, l, t, r, bt, ol, ot, or, ob) -> fitText());
        sv.setOnScrollChangeListener((v, x, y, ox, oy) -> { if (tv.numbers) tv.invalidate(); });
        tv.setCustomSelectionActionModeCallback(new ActionMode.Callback() {
            @Override public boolean onCreateActionMode(ActionMode a, Menu m) {
                if (word != null && editing) { // a Word document being edited: its look
                    m.add(0, 10, 0, "Bold"); m.add(0, 11, 0, "Italic"); m.add(0, 12, 0, "Underline"); m.add(0, 13, 0, "Colour"); m.add(0, 14, 0, "Size"); m.add(0, 15, 0, "Style");
                    return true;
                }
                m.add(0, 1, 0, "Highlight"); m.add(0, 2, 0, "Note"); m.add(0, 3, 0, "Unmark"); m.add(0, 4, 0, "Read aloud"); return true;
            }
            @Override public boolean onPrepareActionMode(ActionMode a, Menu m) { return false; }
            @Override public void onDestroyActionMode(ActionMode a) { }
            @Override public boolean onActionItemClicked(ActionMode a, MenuItem it) {
                int s = Math.min(tv.getSelectionStart(), tv.getSelectionEnd()), e = Math.max(tv.getSelectionStart(), tv.getSelectionEnd()), id = it.getItemId();
                if (id >= 10 && id <= 15) { wordFormat(id, s, e); a.finish(); return true; }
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
                if (word != null && editing && count > 0) { insAt = at; insN = count; }
                if (!editing || before == count || tbm.isEmpty()) return;
                TreeSet<Integer> moved = new TreeSet<>();
                for (int b : tbm) moved.add(b >= at + before ? b + count - before : Math.min(b, at));
                tbm.clear(); tbm.addAll(moved);
            }
            @Override public void afterTextChanged(Editable s) {
                if (insN > 0) { int a = insAt, n = insN; insN = 0; if (word != null && (a == 0 || s.charAt(a - 1) == '\n')) Rich.leading(s, a, a + n); } // typed at a line's start: the look of what follows, as in Word
                if (editing) { dirty = true; rev++; if (!replacing) tv.index(); }
            }
        });
        Ui.content(this, tbox);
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
    /** The first MAXB bytes of a stream (up to 64 KB more when the last read crosses it); cut[0]: more bytes follow. */
    static byte[] readUpTo(InputStream in, boolean[] cut) throws IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream(); byte[] buf = new byte[65536]; int k;
        while (o.size() < MAXB && (k = in.read(buf)) > 0) o.write(buf, 0, k);
        cut[0] = o.size() >= MAXB && in.read() >= 0; // a file of exactly MAXB bytes is complete
        return o.toByteArray();
    }
    void loadText(String cs0, JSONObject o) {
        loaded = false;
        String ext = ext();
        new Thread(() -> {
            byte[] b = null; CharSequence doc = null; String err = null, kind = null; ArrayList<Object[]> files = new ArrayList<>();
            String was = Ui.stamp(this, uri); // before it is read: a file changed meanwhile is told apart later
            if (uri != null && !asText && !converts(ext) && !MainActivity.known(name)) // a file of a type its name doesn't tell: what its first bytes say
                try (InputStream in = getContentResolver().openInputStream(uri)) {
                    byte[] h = in.readNBytes(1 << 16); kind = Docs.sniff(h, Math.min(h.length, 2048));
                    if (kind.equals("zip") && Docs.zipKind(h, h.length) != null) kind = "document"; // a Word, OpenDocument... file, not an archive
                } catch (Exception ignored) { }
            if (kind != null && !kind.matches("text|ole|rtf|mobi|document")) { String k = kind; runOnUiThread(() -> reroute(k, cs0, o)); return; }
            BigFile hf = null;
            boolean sheets = false;
            if (uri != null && (converts(ext) || kind != null && !kind.equals("text"))) {
                try (InputStream in = getContentResolver().openInputStream(uri)) { doc = convert(ext, in, files, this::mapped, true); } catch (Exception | OutOfMemoryError e) { err = e.getMessage(); }
                if (doc == null && String.valueOf(err).contains("too large")) {
                    if ((hf = hugeSheets(ext)) != null) { err = null; sheets = true; } // a workbook too large to convert in memory: its sheets as text, a piece at a time
                    else if (textLike() && (hf = openHuge(cs0)) != null) err = null; // a web page, e-mail... too large to convert: its text, read in place
                }
            }
            else if (uri != null && (hf = openHuge(cs0)) != null) { } // over MAXB: read where it is, whatever its size
            else if (uri != null) try (InputStream in = getContentResolver().openInputStream(uri)) {
                boolean[] cut = {false}; b = readUpTo(in, cut); truncated = cut[0];
                if (truncated) { // over MAXB from an app that only streams it: keep a copy, then read that in place
                    File f = copyStream(b, in);
                    if (f != null) { streamCopy = f; if ((hf = openHugeFile(f, cs0)) != null) { b = null; truncated = false; } }
                }
            } catch (Exception ignored) { }
            String[] cs = {cs0}; boolean[] bm = {false};
            String s = doc != null || err != null ? null : b != null ? Core.decode(b, truncated, cs, bm) : sharedText;
            byte[] mine = null; // changes not saved last time, if the file is as it was then: a text, or a whole Word file
            if (o != null && o.has("draft") && !truncated && hf == null && err == null) try { if (o.optString("draft").equals(was)) mine = java.nio.file.Files.readAllBytes(draft().toPath()); } catch (Exception | OutOfMemoryError ignored) { }
            if (mine != null && doc == null) s = new String(mine, StandardCharsets.UTF_16BE);
            byte[] kept = mine; CharSequence text = doc != null ? doc : s; String e0 = err; boolean conv = doc != null; BigFile hf0 = hf; boolean sh = sheets;
            runOnUiThread(() -> {
                if (isDestroyed()) { if (hf0 != null) hf0.close(); return; }
                base = was;
                if (hf0 != null) { converted = sh; truncated = false; attach.clear(); charset = hf0.cs.name(); bom = false; tbm.clear(); loaded = true; showHuge(hf0, o); pended(); return; }
                if (text == null) { fail(new IOException(e0 != null ? e0 : "unreadable file")); return; }
                converted = conv;
                attach.clear(); attach.addAll(files);
                charset = cs[0] == null ? "UTF-8" : cs[0]; bom = bm[0];
                tbm.clear(); loaded = true;
                if (text.length() > LARGE && (kept == null || conv)) { showBig(text.toString(), o); pended(); return; }
                if (big != null || huge != null) { closeHuge(); big = null; lv = null; Ui.content(this, tbox); } // back from a list view (encoding change)
                tv.rich = Rich.bind(text, tv); // before the text is laid out: its pictures and tables take the view's sizes
                if (tv.rich != null && tv.getWidth() > 0) tv.rich.avail = tv.getWidth() - tv.getCompoundPaddingLeft() - tv.getCompoundPaddingRight();
                tv.setText(text); tv.index(); dirty = false; md.clear();
                if (o != null) restoreText(o);
                applyMd();
                if (truncated) Ui.toast(this, "Large file: showing the first 4 MB (read-only)");
                if (editNew && !editing) { editNew = false; setEditing(true); }
                if (kept != null) {
                    Ui.toast(this, "Your changes not saved last time are back");
                    if (conv) startWord(kept); else { if (!editing) setEditing(true); dirty = true; rev++; }
                }
                invalidateOptionsMenu();
                pended();
            });
        }).start();
    }
    /**
     * Files over LARGE characters open in a virtualised, read-only list of ~4 KB chunks: one text view holding
     * everything measured every line on the main thread (an ANR the monkey test found with long.log).
     */
    void showBig(String s, JSONObject o) {
        closeHuge();
        big = s; bigHit = -1;
        cs = Core.chunks(s, 4000, 8000);
        lv = zoomingList(); lv.setDivider(null); lv.setFastScrollEnabled(true); lv.setBackgroundColor(th[1]);
        lv.setAdapter(new BaseAdapter() {
            @Override public int getCount() { return cs.length; }
            @Override public Object getItem(int i) { return null; }
            @Override public long getItemId(int i) { return i; }
            @Override public View getView(int i, View v, ViewGroup g) {
                TextView t = chunkRow(v, g, i == 0, i == cs.length - 1);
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
        Ui.toast(this, truncated ? "Very large file: showing the first 4 MB, read-only" : converted ? "Long document: fast read-only view" : "Large file: fast read-only view (highlights and editing work for files under 250 KB)");
        invalidateOptionsMenu();
    }
    /** A row of a list view of text: selectable, in the reader's size, font and colours, padded to the reading width. */
    TextView chunkRow(View v, ViewGroup g, boolean first, boolean last) {
        TextView t = v != null ? (TextView) v : new TextView(this);
        if (v == null) { t.setTextClassifier(TextClassifier.NO_OP); t.setTextIsSelectable(true); t.setLineSpacing(0, 1.3f); t.setTextColor(th[2]); t.setHighlightColor((th[3] & 0xFFFFFF) | 0x55000000); }
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, Ui.prefs(this).getFloat("ts", 17));
        t.setTypeface(FONTS[Ui.prefs(this).getInt("font", 0) % 3]);
        int pad = Ui.dp(this, 18), p = Math.max(pad, (g.getWidth() - Ui.dp(this, 760)) / 2);
        t.setPadding(p, first ? pad : 0, p, last ? pad * 3 : 0);
        return t;
    }
    int chunkOf(int off) { int k = Arrays.binarySearch(cs, off); return Math.max(0, k >= 0 ? k : -k - 2); }

    // ---------- text files over MAXB bytes, read where they are (any size, also many GB) ----------
    /** Whether the file starts like text (a web page, e-mail, RTF...), so it can be shown as it is when it is too large to convert. */
    boolean textLike() {
        try (InputStream in = getContentResolver().openInputStream(uri)) { byte[] h = in.readNBytes(2048); String k = Docs.sniff(h, h.length); return k.equals("text") || k.equals("rtf"); }
        catch (Exception e) { return false; }
    }
    /** The file as a BigFile when it is over MAXB bytes and can be read at any place (not a pipe); else null: read it whole as before. */
    BigFile openHuge(String cs0) {
        if (streamCopy != null && streamCopy.isFile()) return openHugeFile(streamCopy, cs0); // copied before (an encoding change)
        ParcelFileDescriptor p = null;
        try {
            p = getContentResolver().openFileDescriptor(uri, "r");
            if (p == null) return null;
            FileChannel ch = new FileInputStream(p.getFileDescriptor()).getChannel();
            if (ch.size() <= MAXB) { p.close(); return null; }
            ch.position(ch.size() - 1); // throws for a pipe
            return BigFile.open(ch, p, cs0);
        } catch (Exception | OutOfMemoryError e) {
            if (p != null) try { p.close(); } catch (IOException ignored) { }
            return null;
        }
    }
    /** A file in the cache (a streamed copy, sheets as text) read in place as a BigFile; null if it can't be. */
    BigFile openHugeFile(File f, String cs0) {
        FileInputStream in = null;
        try { in = new FileInputStream(f); return BigFile.open(in.getChannel(), in, cs0); }
        catch (Exception | OutOfMemoryError e) { if (in != null) try { in.close(); } catch (IOException ignored) { } return null; }
    }
    /**
     * Copies the rest of a stream (after head, already read from it) into the cache, telling how far it has got;
     * null if that fails (no space left...).
     */
    File copyStream(byte[] head, InputStream in) {
        long n = 0, last = 0; File f = null;
        try {
            f = streamed("." + ext());
            try (OutputStream o = new FileOutputStream(f)) {
                if (head != null) { o.write(head); n = head.length; }
                byte[] buf = new byte[1 << 20];
                for (int r; (r = in.read(buf)) > 0; ) {
                    o.write(buf, 0, r); n += r;
                    long now = SystemClock.uptimeMillis();
                    if (now - last > 250) { last = now; String m = "Copying… " + android.text.format.Formatter.formatShortFileSize(this, n); runOnUiThread(() -> { hugeRead = m; hugeSubtitle(); }); }
                }
            }
            return f;
        } catch (Exception | OutOfMemoryError e) { if (f != null) f.delete(); return null; }
        finally { runOnUiThread(() -> { if (huge == null) { hugeRead = null; hugeSubtitle(); } }); }
    }
    /** A new file in the cache for a copy of this document (each window its own); those left when the app was stopped go after a day. */
    File streamed(String end) throws IOException {
        File dir = new File(getCacheDir(), "streamed");
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("no space left");
        File[] old = dir.listFiles(); if (old != null) for (File x : old) if (x.lastModified() < System.currentTimeMillis() - 86_400_000L) x.delete();
        return File.createTempFile("copy", end, dir);
    }
    /** The file read where it is (memory-mapped), for readers that need only parts of it; an app that only streams it: a copy in the cache. Null if neither works. */
    PdfLite.Buf mapped() {
        try {
            if (streamCopy == null) try (ParcelFileDescriptor p = getContentResolver().openFileDescriptor(uri, "r")) {
                if (p != null && p.getStatSize() >= 0) return PdfLite.Buf.map(new FileInputStream(p.getFileDescriptor()).getChannel());
            }
            if (streamCopy == null) try (InputStream in = getContentResolver().openInputStream(uri)) { if (in != null) streamCopy = copyStream(null, in); }
            return streamCopy == null ? null : PdfView.read(streamCopy);
        } catch (Exception | OutOfMemoryError e) { return null; }
    }
    /** A workbook (.xlsx) too large to convert in memory: its sheets written as text into the cache, a piece at a time, then read in place. */
    BigFile hugeSheets(String ext) {
        try (InputStream in = getContentResolver().openInputStream(uri)) { if (!Docs.kind(new java.io.BufferedInputStream(in, 1 << 16), ext).equals("xlsx")) return null; }
        catch (Exception e) { return null; }
        android.os.ParcelFileDescriptor[] keep = {null};
        File src = "file".equals(uri.getScheme()) && uri.getPath() != null ? new File(uri.getPath()) : streamCopy != null ? streamCopy : Ui.inPlace(this, uri, keep);
        if (src == null) try (InputStream in = getContentResolver().openInputStream(uri)) { if (in != null) src = streamCopy = copyStream(null, in); } catch (Exception ignored) { }
        if (src == null) return null;
        File out;
        try { out = streamed(".txt"); } catch (IOException e) { return null; }
        try (java.util.zip.ZipFile z = new java.util.zip.ZipFile(src);
             java.io.Writer w = new java.io.BufferedWriter(new java.io.OutputStreamWriter(new FileOutputStream(out), StandardCharsets.UTF_8), 1 << 16)) {
            long[] last = {0};
            Docs.xlsx(z, w, n -> {
                long now = SystemClock.uptimeMillis();
                if (now - last[0] > 250) { last[0] = now; String m = "Converting… " + android.text.format.Formatter.formatShortFileSize(this, n); runOnUiThread(() -> { hugeRead = m; hugeSubtitle(); }); }
            });
        } catch (Exception | OutOfMemoryError e) { out.delete(); return null; }
        finally { if (keep[0] != null) try { keep[0].close(); } catch (IOException ignored) { } }
        sheetText = out;
        return openHugeFile(out, "UTF-8");
    }
    /** A list of the file's chunks, each read from the file as it comes into view, while the index grows in the background. */
    void showHuge(BigFile f, JSONObject o) {
        closeHuge(); big = null;
        huge = f; hHit = null; hbm.clear(); hugeState = o != null ? o : new JSONObject();
        JSONArray bm = hugeState.optJSONArray("bbm");
        for (int i = 0; bm != null && i < bm.length(); i++) hbm.add(bm.optLong(i));
        hugeWant = hugeState.optLong("bpos", -1); hugeMoved = false; hugeOld = null; hugeShown = false; hugeT0 = SystemClock.uptimeMillis();
        if (!hugeState.has("bpos") && (hugeState.has("pos") || hugeState.has("bm"))) { // saved by an earlier version (first 4 MB only), as char offsets
            JSONArray ob = hugeState.optJSONArray("bm");
            hugeOld = new long[1 + (ob == null ? 0 : ob.length())];
            hugeOld[0] = hugeState.optLong("pos", 0);
            for (int i = 0; ob != null && i < ob.length(); i++) hugeOld[i + 1] = ob.optLong(i);
        }
        lv = zoomingList(); lv.setDivider(null); lv.setFastScrollEnabled(true); lv.setBackgroundColor(th[1]);
        hugeN = f.count();
        lv.setAdapter(new BaseAdapter() {
            @Override public int getCount() { return hugeN; }
            @Override public Object getItem(int i) { return null; }
            @Override public long getItemId(int i) { return i; }
            @Override public View getView(int i, View v, ViewGroup g) {
                TextView t = chunkRow(v, g, i == 0, f.done && i == hugeN - 1);
                if (Integer.valueOf(i).equals(t.getTag())) return t; // the list refreshes as the index grows: keep a selection being made
                String c = f.chunk(i);
                t.setText(c.endsWith("\n") ? c.substring(0, c.length() - 1) : c, TextView.BufferType.SPANNABLE); t.setTag(i);
                return t;
            }
        });
        lv.setOnScrollListener(new AbsListView.OnScrollListener() { // reading elsewhere: don't jump to the saved place later
            @Override public void onScrollStateChanged(AbsListView v, int st) { if (st != SCROLL_STATE_IDLE) { hugeWant = -1; hugeMoved = true; } }
            @Override public void onScroll(AbsListView v, int first, int visible, int total) { }
        });
        FrameLayout box = new FrameLayout(this);
        box.addView(lv);
        Ui.content(this, box);
        new Thread(() -> f.index(() -> runOnUiThread(() -> hugeTick(f))), "index").start();
        Ui.toast(this, "Very large file: read straight from the file, read-only");
        invalidateOptionsMenu();
    }
    /** The index has grown: show the new chunks, go to the saved place once it is there, tell how far reading has got. */
    void hugeTick(BigFile f) {
        if (huge != f || lv == null) return;
        hugeSync();
        long ms = SystemClock.uptimeMillis() - hugeT0; // for the on-device test
        if (!hugeShown && f.count() > 0) { hugeShown = true; android.util.Log.i(PdfView.TAG, "big text: first part shown " + ms + " ms after opening " + f.size + " bytes"); }
        if (f.done) android.util.Log.i(PdfView.TAG, "big text: read " + f.size + " bytes, " + f.lines + " lines in " + ms + " ms" + (f.failed ? " (failed)" : ""));
        if (hugeOld != null && (f.done || f.covers(f.base + MAXB + (1 << 16)))) { // read past what earlier versions showed: convert their places
            long[] b = f.chunksOfChars(hugeOld); hugeOld = null;
            for (int i = 1; i < b.length; i++) hbm.add(b[i]);
            if (!hugeMoved) hugeWant = b[0];
        }
        if (hugeWant >= 0 && f.covers(hugeWant)) { int k = f.chunkAt(hugeWant); if (k >= 0) lv.setSelection(k); hugeWant = -1; }
        hugeRead = f.done ? null : "Reading… " + (int) ((f.start(f.count()) - f.base) * 100 / Math.max(1, f.size - f.base)) + "%";
        hugeSubtitle();
        if (f.done && f.failed) Ui.toast(this, "Part of this file could not be read");
    }
    /** The list shows every chunk read so far (a count that changed without the list being told crashes it at its next layout). */
    void hugeSync() { if (huge == null || lv == null) return; hugeN = huge.count(); ((BaseAdapter) lv.getAdapter()).notifyDataSetChanged(); }
    void hugeSubtitle() { if (getActionBar() != null) getActionBar().setSubtitle(hugeBusy != null ? hugeBusy : hugeRead); }
    /** A background search or count started (s), progressed, or ended (null). */
    void hugeBusy(String s) { boolean was = hugeBusy != null; hugeBusy = s; hugeSubtitle(); if (was != (s != null)) invalidateOptionsMenu(); }
    void closeHuge() {
        if (huge == null) return;
        hugeJob++; BigFile f = huge; huge = null; hugeBusy = null; hugeRead = null; hugeSubtitle();
        f.close();
    }
    int hugeTop() { return lv == null ? 0 : Math.max(0, Math.min(huge.count() - 1, lv.getFirstVisiblePosition())); }
    long hugePos() { return huge.start(hugeTop()); }
    int hugePercent() { return (int) (((hugeWant >= 0 ? hugeWant : hugePos()) - huge.base) * 100 / Math.max(1, huge.size - huge.base)); }
    TextView hugeRow(int k) { View c = lv == null ? null : lv.getChildAt(k - lv.getFirstVisiblePosition()); return c instanceof TextView ? (TextView) c : null; }
    /** Shows chars a..b of chunk k: their line near the top of the screen, selected. */
    void hugeJump(int k, int a, int b) {
        int top = Ui.dp(this, 48);
        hugeSync(); lv.setSelectionFromTop(k, top);
        lv.post(() -> {
            TextView t = hugeRow(k);
            if (t == null) return;
            int x = Math.max(0, Math.min(a, t.length())), y = Math.max(x, Math.min(b, t.length()));
            Layout L = t.getLayout();
            if (L != null) lv.setSelectionFromTop(k, top - L.getLineTop(L.getLineForOffset(x)) - t.getPaddingTop());
            lv.post(() -> { TextView u = hugeRow(k); if (u == null) return; u.requestFocus(); Selection.setSelection((Spannable) u.getText(), Math.min(x, u.length()), Math.min(y, u.length())); });
        });
    }
    /** Runs a search or count in the background with its progress in the bar; a newer one (or closing) stops it. */
    <T> void hugeTask(String what, java.util.function.BiFunction<BooleanSupplier, IntConsumer, T> work, java.util.function.Consumer<T> done) {
        BigFile f = huge; int job = ++hugeJob;
        if (f == null) return; // the view has closed meanwhile
        hugeBusy(what + "…");
        hugeTasks.execute(() -> {
            T r = work.apply(() -> job != hugeJob, p -> runOnUiThread(() -> { if (job == hugeJob && huge == f) hugeBusy(what + "… " + p + "%"); }));
            runOnUiThread(() -> { if (job != hugeJob || huge != f) return; hugeBusy(null); done.accept(r); });
        });
    }
    void hugeNext(int d) {
        BigFile f = huge; String q = query;
        int k = hHit != null ? hHit[0] : hugeTop(), o = hHit != null ? hHit[1] + d : d > 0 ? 0 : Integer.MAX_VALUE;
        hugeTask("Searching", (stop, pct) -> f.find(q, k, o, d, stop, pct), r -> {
            if (r == null) Ui.toast(this, "Not found"); else { hHit = r; hugeJump(r[0], r[1], r[1] + q.length()); }
        });
    }
    void hugeResults() {
        BigFile f = huge; String q = query;
        hugeTask("Searching", (stop, pct) -> f.results(q, 500, stop, pct), r -> {
            ArrayList<CharSequence> items = new ArrayList<>();
            for (Object[] x : r) items.add(String.format(Locale.getDefault(), "%,d   %s", (Long) x[2] + 1, x[3]));
            list("Results for “" + q + "”" + (r.size() >= 500 ? " (first 500)" : ""), items, i -> { Object[] x = r.get(i); hHit = new int[]{(Integer) x[0], (Integer) x[1]}; hugeJump(hHit[0], hHit[1], hHit[1] + q.length()); });
        });
    }
    void hugeCount() {
        BigFile f = huge;
        hugeTask("Counting", f::counts, c -> {
            if (c == null) return;
            new AlertDialog.Builder(this).setTitle("Word count").setMessage(String.format(Locale.getDefault(), "Words: %,d\nCharacters: %,d\nCharacters without spaces: %,d\nLines: %,d", c[0], c[1], c[2], c[3]))
                    .setPositiveButton(android.R.string.ok, null).show();
        });
    }
    /** Go to a line, or to a percentage of the file; waits in the background until the index gets there. */
    void hugeGoto() {
        BigFile f = huge;
        Ui.prompt(this, f.done ? String.format(Locale.getDefault(), "Go to line (1–%,d) or a percentage like 50%%", f.lines) : "Go to line, or a percentage like 50%", "", null, s -> {
            String x = s == null ? "" : s.trim().replace(",", "").replace(" ", "");
            long ln = -1, at = -1;
            try {
                if (x.endsWith("%")) at = f.base + (long) ((f.size - f.base) * Math.max(0, Math.min(100, Double.parseDouble(x.substring(0, x.length() - 1)))) / 100);
                else ln = Math.max(1, Long.parseLong(x));
            } catch (NumberFormatException e) { Ui.toast(this, "Type a line number, or a percentage like 50%"); return; }
            long fl = ln, fa = Math.min(at, f.size - 1);
            hugeTask("Finding the place", (stop, pct) -> {
                while (!stop.getAsBoolean()) {
                    if (fa >= 0 ? f.covers(fa) : f.done || f.lineStart(fl) != null) break;
                    try { Thread.sleep(50); } catch (InterruptedException e) { return null; }
                }
                if (stop.getAsBoolean() || f.count() == 0) return null;
                return fa >= 0 ? new int[]{Math.max(0, f.chunkAt(fa)), 0} : f.lineStart(fl);
            }, r -> { if (r == null) return; hHit = null; if (r[1] > 0) hugeJump(r[0], r[1], r[1]); else { hugeSync(); lv.setSelection(r[0]); } });
        });
    }
    void hugeBookmarks() {
        ArrayList<CharSequence> items = new ArrayList<>(); ArrayList<Long> at = new ArrayList<>();
        for (long b : hbm) {
            int k = huge.chunkAt(b);
            if (k < 0) { items.add(String.format(Locale.getDefault(), "%d%% into the file (still being read)", (int) ((b - huge.base) * 100 / Math.max(1, huge.size - huge.base)))); at.add(b); continue; }
            String c = huge.chunk(k).trim();
            items.add(String.format(Locale.getDefault(), "Line %,d   %s", huge.lineOf(k) + 1, c.substring(0, Math.min(70, c.length())).replace('\n', ' '))); at.add(b);
        }
        list("Bookmarks", items, i -> { int k = huge.chunkAt(at.get(i)); if (k >= 0) { hHit = null; hugeSync(); lv.setSelection(k); } else Ui.toast(this, "Not read that far yet"); });
    }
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
        if (word != null && wordState != null) return wordState; // editing a Word file: the reading view's highlights and place
        if (huge != null) { // the place and bookmarks as byte offsets; what other views saved is kept
            JSONObject s; try { s = new JSONObject(hugeState.toString()); } catch (Exception e) { s = new JSONObject(); }
            JSONArray b = new JSONArray(); for (long x : hbm) b.put(x);
            try { s.put("bpos", hugeWant >= 0 ? hugeWant : hugePos()).put("bbm", b).put("cs", charset); } catch (Exception ignored) { }
            return s;
        }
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
        if (on && converted && word == null) {
            if (WORDX.contains(ext()) && big == null && uri != null) startWord(null);
            else Ui.toast(this, "This document opens read-only (its text is shown, the file is not changed)");
            return;
        }
        if (on && (truncated || huge != null)) { Ui.toast(this, "This file is too large to edit"); return; }
        InputMethodManager im = getSystemService(InputMethodManager.class);
        if (on) {
            tv.setTextIsSelectable(false);
            tv.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
            tv.setHorizontallyScrolling(!Ui.prefs(this).getBoolean("wrap", true));
            tv.setMovementMethod(android.text.method.ArrowKeyMovementMethod.getInstance()); // setTextIsSelectable(false) took it away: without it there is no cursor, and arrow keys, Home and Ctrl+A do nothing
            tv.setFocusable(true); tv.setFocusableInTouchMode(true); tv.setCursorVisible(true); tv.requestFocus();
            editing = true; // only after the resets above, which re-set the text but are not user edits
            if (!canSave()) Ui.toast(this, "This file can't be saved in place; use Save as… to keep your changes");
            im.showSoftInput(tv, 0);
        } else {
            editing = false;
            im.hideSoftInputFromWindow(tv.getWindowToken(), 0);
            tv.setKeyListener(null); tv.setTextIsSelectable(true); tv.setCursorVisible(false);
            if (word != null) { // back to the reading view once saved
                if (dirty && canSave()) saveWord(uri, false, true); else if (dirty) Ui.toast(this, "Not saved yet: use Save as… to keep your changes"); else endWord();
                invalidateOptionsMenu(); return;
            }
            applyMd();
            if (dirty && canSave()) saveText(uri, false);
            else if (dirty) Ui.toast(this, "Not saved yet: use Save as… to keep your changes");
        }
        invalidateOptionsMenu();
    }
    boolean canSave() { return writable && !truncated && uri != null; }
    /** Word files edited as text: .doc and other formats stay read-only. */
    static final Set<String> WORDX = Set.of("docx", "docm", "dotx", "dotm");
    /**
     * Opens a Word file's paragraphs for editing, from a copy of the file (it is also where the parts not edited come
     * from). kept: the file with changes not saved last time (keepDraft), to go on with; null: the file itself.
     */
    void startWord(byte[] kept) {
        if (opening) return;
        opening = true;
        Uri src = uri; int screen = screenPx();
        if (kept == null) Ui.toast(this, "Opening for editing…");
        new Thread(() -> {
            String err = null; Word w = null; CharSequence t = null; File f = null;
            try {
                File[] old = getCacheDir().listFiles((d, n) -> n.startsWith("edit") && n.endsWith(".docx")); // copies left when the app was stopped
                if (old != null) for (File x : old) if (x.lastModified() < System.currentTimeMillis() - 86_400_000L) x.delete();
                f = File.createTempFile("edit", ".docx", getCacheDir());
                try (InputStream in = kept != null ? new java.io.ByteArrayInputStream(kept) : getContentResolver().openInputStream(src); OutputStream o = new FileOutputStream(f)) {
                    if (in == null) throw new IOException("unreadable file");
                    in.transferTo(o);
                }
                try (ZipFile z = new ZipFile(f)) {
                    w = Word.open(z);
                    if (w.text.length == 0) err = "it has no paragraphs"; else if (w.lines().length() > LARGE) err = "it is too long to edit here";
                    else t = Rich.word(w, z, screen);
                }
            } catch (Exception | OutOfMemoryError e) { err = Ui.why(e); }
            String m = err; Word w0 = w; CharSequence t0 = t; File f0 = f;
            runOnUiThread(() -> {
                opening = false;
                if (m != null || isDestroyed() || editing) {
                    if (f0 != null) f0.delete();
                    if (m != null && !isDestroyed()) Ui.toast(this, "Can't edit this document: " + m);
                    pended(); return;
                }
                wordState = textState(); word = w0; wordSrc = f0;
                showWord(t0); dirty = false;
                setEditing(true);
                if (kept != null) { dirty = true; rev++; invalidateOptionsMenu(); }
                else Ui.toast(this, "Select text to make it bold, italic, underlined, coloured or another size, or to set its paragraph's style (also in ⋮). Each paragraph is a line; " + Word.BREAK + " is a line break inside one");
                pended();
            });
        }).start();
    }
    /** Pictures in a Word document are decoded at most this wide. */
    int screenPx() { return Math.min(2048, Math.max(320, getResources().getDisplayMetrics().widthPixels)); }
    /** A Word document's lines with their look (Rich.word) in the editor. */
    void showWord(CharSequence t) {
        tv.rich = Rich.bind(t, tv);
        if (tv.rich != null && tv.getWidth() > 0) tv.rich.avail = tv.getWidth() - tv.getCompoundPaddingLeft() - tv.getCompoundPaddingRight();
        tv.setText(t); tv.index();
    }
    /** Bold, italic, underline (10-12), colour (13), size (14) or paragraph style (15) for s..e of the Word document being edited. */
    void wordFormat(int id, int s, int e) {
        if (word == null || !editing) return;
        int base = word.look.base;
        if (id <= 12) { if (e > s) { Rich.toggle(tv.getEditableText(), s, e, id - 10, base); formatted(); } return; }
        if (id == 13) {
            String[] n = {"Automatic", "Black", "Dark grey", "Red", "Orange", "Gold", "Green", "Teal", "Blue", "Dark blue", "Purple", "Pink"};
            int[] c = {0, 0xFF000000, 0xFF595959, 0xFFC00000, 0xFFED7D31, 0xFFBF9000, 0xFF00B050, 0xFF00808C, 0xFF0070C0, 0xFF002060, 0xFF7030A0, 0xFFE83E8C};
            new AlertDialog.Builder(this).setTitle("Colour").setItems(n, (d, i) -> { if (word != null) { Rich.color(tv.getEditableText(), s, e, c[i], base); formatted(); } }).show();
        } else if (id == 14) {
            int[] pt = {8, 9, 10, 11, 12, 14, 16, 18, 20, 24, 28, 32, 36, 48, 72}; String[] n = new String[pt.length];
            for (int i = 0; i < pt.length; i++) n[i] = pt[i] + " pt";
            new AlertDialog.Builder(this).setTitle("Size").setItems(n, (d, i) -> { if (word != null) { Rich.size(tv.getEditableText(), s, e, pt[i] * 2, base); formatted(); } }).show();
        } else {
            String[] n = {"Normal", "Title", "Heading 1", "Heading 2", "Heading 3"}, names = {null, "Title", "heading 1", "heading 2", "heading 3"};
            new AlertDialog.Builder(this).setTitle("Paragraph style").setItems(n, (d, i) -> {
                if (word == null) return;
                if (Rich.style(tv.getEditableText(), s, e, word, names[i])) formatted(); else Ui.toast(this, "This document has no styles part to hold a style");
            }).show();
        }
    }
    /** The look of the text changed (not the text): it has to be saved. */
    void formatted() { dirty = true; rev++; invalidateOptionsMenu(); }
    /** Back from editing a Word file to its reading view, read again from the file. */
    void endWord() {
        JSONObject o = wordState; word = null; wordState = null;
        if (wordSrc != null) wordSrc.delete();
        wordSrc = null; dirty = false;
        loadText(o != null && o.has("cs") ? o.optString("cs") : null, o);
    }
    /** The Word file with the edited lines, to dest: the open file (Save) or one picked in the save screen (Save as), which is then the one open. */
    void saveWord(Uri dest, boolean sync, boolean finish) {
        if (word == null || wordSrc == null) return;
        boolean own = dest.equals(uri);
        if (!own && Ui.sameFile(this, uri, null, dest)) { leaving = false; Ui.toast(this, "That is the file that is open here: use Save"); return; }
        Word w = word; File src = wordSrc; String s = all(); int r = rev, screen = screenPx();
        Word.Fmt fmt = Rich.fmt(tv.getText(), w); String styles = w.stylesChanged ? w.styles : null; // what the editor shows, read now
        int bold = 0, ital = 0; for (int i = 0; fmt.want(i) != null; i++) { for (int x : fmt.want(i)[Word.B]) bold += x; for (int x : fmt.want(i)[Word.I]) ital += x; }
        android.util.Log.i(PdfView.TAG, "word: saving; characters bold " + bold + ", italic " + ital);
        Runnable job = () -> {
            String err = null; Word now = null; CharSequence fresh = null; File made = null; boolean old = false;
            synchronized (WRITING) { try {
                old = own && r < savedRev; // a later change is in the file already
                if (!old) {
                    String x = w.apply(s, fmt); now = w.again(x);
                    made = File.createTempFile("edit", ".docx", getCacheDir()); // whole and read back before the file itself is touched
                    try (ZipFile z = new ZipFile(src); OutputStream o = new BufferedOutputStream(new FileOutputStream(made), 1 << 16)) { Word.write(z, o, x, styles); }
                    try (ZipFile z = new ZipFile(made)) { if (!Word.read(z).equals(x)) throw new IOException("the saved file doesn't read back as it should"); }
                    try (InputStream in = new FileInputStream(made)) { Ui.put(this, in, dest, own); }
                    if (own) { savedRev = r; base = Ui.stamp(this, dest); }
                    if (!now.lines().equals(s)) try (ZipFile z = new ZipFile(src)) { fresh = Rich.word(now, z, screen); } // what was written differs: show that
                }
            } catch (Exception | OutOfMemoryError e) { err = Ui.why(e); if (own) base = Ui.stamp(this, dest); } }
            if (made != null) made.delete();
            if (err != null && !own) Ui.dropEmpty(getContentResolver(), dest);
            String m = err; Word w1 = now; CharSequence t1 = fresh; boolean late = old;
            runOnUiThread(() -> {
                if (m != null && own) writable = false; // offer "Save as…" from now on
                if (!late) Ui.toast(this, m != null ? "Save failed: " + m : "Saved");
                if (m == null && !late && word == w) {
                    word = w1;
                    if (r == rev) { dirty = false; if (t1 != null && !w1.lines().equals(all())) { int c = tv.getSelectionStart(); showWord(t1); tv.setSelection(Math.max(0, Math.min(c, tv.length()))); dirty = false; } }
                    if (!own) become(dest);
                    if ((finish || !own) && !editing && !dirty) endWord();
                }
                left(m == null);
            });
        };
        if (sync) job.run(); else new Thread(job, "save").start();
    }
    /** After a save: closes the screen if it is being left (and everything is in the file); a save that failed keeps it open. */
    void left(boolean saved) {
        invalidateOptionsMenu();
        if (!leaving || Ui.gone(this)) return;
        leaving = false;
        if (saved && !dirty) finish(); else leave(); // failed: Save as is offered; typed meanwhile: saved again
    }
    /** The document was saved under another name (Save as): from now on that file is the one open here, as in other editors. */
    void become(Uri out) {
        draft().delete();
        uri = out; name = Ui.name(this, out); setTitle(name);
        writable = true; inRecents = false;
        try { getContentResolver().takePersistableUriPermission(out, Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION); inRecents = true; } catch (Exception ignored) { }
        savedRev = -1;
        side = new File(getFilesDir(), sideName(out.toString(), converts(ext()), ext()));
        setIntent(new Intent(getIntent()).setAction(Intent.ACTION_VIEW).setData(out).putExtra("temp", false).putExtra("edit", false));
        new Thread(() -> { String b = Ui.stamp(this, out); runOnUiThread(() -> { if (out.equals(uri)) base = b; }); }).start();
    }
    /** Where changes that could not be saved in the file are kept (keepDraft). */
    File draft() { return new File(getFilesDir(), side.getName().replace(".json", ".draft")); }
    /**
     * Changes that are not in the file (it is read-only, or saving failed) are kept while the app is away, as Android
     * may stop it: they are back when the file is opened again, if it is as it was. A text as UTF-16, a Word document as
     * the whole file with its changes. True if they are kept.
     */
    boolean keepDraft() {
        File f = draft(), t = new File(f.getPath() + ".new");
        if (!dirty) { f.delete(); return false; }
        try {
            if (word != null) {
                String x = word.apply(all(), Rich.fmt(tv.getText(), word));
                try (ZipFile z = new ZipFile(wordSrc); OutputStream o = new BufferedOutputStream(new FileOutputStream(t), 1 << 16)) { Word.write(z, o, x, word.stylesChanged ? word.styles : null); }
            } else java.nio.file.Files.write(t.toPath(), all().getBytes(StandardCharsets.UTF_16BE));
            if (t.renameTo(f)) return true;
        } catch (Exception | OutOfMemoryError e) { android.util.Log.w(PdfView.TAG, "changes not kept: " + e); }
        t.delete(); return false;
    }
    void saveAs() { if (loaded && !truncated) create(RQ_SAVEAS, mime(name), name); }
    /**
     * PDF to a place picked in the system's save screen. Nothing to add: an exact copy (form entries and text edits are
     * always kept). With annotations it first asks how to store them.
     */
    void pdfSave(String title, String fileName) { pdfSave(title, fileName, false); }
    void pdfSave(String title, String fileName, boolean noPass) {
        if (pv.items.isEmpty()) { editableSave = false; create(RQ_SAVE, "application/pdf", fileName); return; }
        if (pv.locked && !noPass) { // annotations can't be written into an encrypted file
            new AlertDialog.Builder(this).setTitle(title).setMessage("This PDF is protected with a password. A copy with your annotations can only be saved without the password: anyone could open that copy.")
                    .setPositiveButton("Save without password", (d, w) -> pdfSave(title, fileName, true)).setNegativeButton(android.R.string.cancel, null).show();
            return;
        }
        new AlertDialog.Builder(this).setTitle(title)
                .setItems(new CharSequence[]{"Part of the page\nShows in every app and when printed", "Editable annotations\nFor desktop PDF editors"},
                        (d, i) -> { editableSave = i == 1; create(RQ_SAVE, "application/pdf", fileName); }).show();
    }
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
        boolean own = dest.equals(uri); // the file that is open; else one picked in the system's save screen
        Runnable job = () -> {
            String err = null; boolean old = false;
            synchronized (WRITING) { try {
                old = own && r < savedRev; // a later change is in the file already
                if (!old) {
                    Ui.put(this, new java.io.ByteArrayInputStream(((b ? "\uFEFF" : "") + s).getBytes(Charset.forName(cs))), dest, own); // (b: with the byte order mark it had)
                    if (own) { savedRev = r; base = Ui.stamp(this, dest); }
                }
            } catch (Exception | OutOfMemoryError e) { err = Ui.why(e); if (own) base = Ui.stamp(this, dest); } }
            if (err != null && !own) Ui.dropEmpty(getContentResolver(), dest);
            String m = err; boolean late = old;
            runOnUiThread(() -> {
                if (m == null && r == rev) dirty = false; // nothing was typed while saving
                if (m != null && own) writable = false;   // offer "Save as…" from now on
                if (!late) Ui.toast(this, m != null ? "Save failed: " + m : fits ? "Saved" : "Saved as UTF-8 (the old encoding can't store some characters)");
                if (m == null && !own) become(dest);
                left(m == null);
            });
        };
        if (sync) job.run(); else new Thread(job, "save").start();
    }
    /** Leaves the document: changed text is saved first; asks when edits would be lost (text that can't be saved in place, form entries). */
    void leave() {
        boolean text = tv != null && dirty, forms = pv != null && pv.formsDirty;
        if (!text && !forms) { finish(); return; }
        if (text && canSave()) { leaving = true; if (word != null) saveWord(uri, false, false); else saveText(uri, false); return; }
        new AlertDialog.Builder(this).setMessage(text ? "Your changes to this file are not saved." : "Your form entries or text edits are not saved.")
                .setPositiveButton(text ? "Save as…" : "Save copy…", (d, w) -> { if (text) { leaving = true; saveAs(); } else act(SAVE); })
                .setNegativeButton("Discard", (d, w) -> { dirty = false; if (pv != null) pv.formsDirty = false; finish(); }).setNeutralButton(android.R.string.cancel, null).show();
    }
    void toggleTextBookmark() {
        if (huge != null) { long off = hugePos(); boolean had = hbm.remove(off); if (!had) hbm.add(off); Ui.toast(this, had ? "Bookmark removed" : "Bookmarked"); return; }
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
        query = q.trim(); bigHit = -1; hHit = null;
        if (pv != null) pv.find(query, k -> Ui.toast(this, k == 0 ? "No matches" : k + " matches"));
        else next(1);
    }
    void next(int d) {
        if (query == null) { act(FIND); return; }
        if (pv != null) { pv.nextHit(d); return; }
        if (huge != null) { hugeNext(d); return; }
        String s = all(); int L = query.length();
        int from = big != null ? (bigHit < 0 ? topOffset() : bigHit + d) : d > 0 ? Math.max(0, tv.getSelectionEnd()) : tv.getSelectionStart() - 1;
        int i = Core.scan(s, query, from, d);
        if (i < 0) i = Core.scan(s, query, d > 0 ? 0 : s.length() - L, d);
        if (i < 0) Ui.toast(this, "Not found"); else { bigHit = i; jump(i, i + L); }
    }
    void results() {
        if (query == null) { act(FIND); return; }
        if (pv != null) { list("Results for “" + query + "”", new ArrayList<>(pv.hitText), pv::showHit); return; }
        if (huge != null) { hugeResults(); return; }
        String s = all(); ArrayList<CharSequence> items = new ArrayList<>(); ArrayList<Integer> at = new ArrayList<>();
        for (int i = Core.scan(s, query, 0, 1); i >= 0 && items.size() < 500; i = Core.scan(s, query, i + 1, 1)) {
            int ls = s.lastIndexOf('\n', i - 1) + 1, le = s.indexOf('\n', i);
            if (le < 0) le = s.length();
            items.add(s.substring(Math.max(ls, i - 40), Math.min(le, i + query.length() + 60))); at.add(i);
        }
        list("Results for “" + query + "”", items, k -> jump(at.get(k), at.get(k) + query.length()));
    }
    void bookmarks() {
        if (huge != null) { hugeBookmarks(); return; }
        ArrayList<CharSequence> items = new ArrayList<>(); ArrayList<Integer> at = new ArrayList<>();
        if (pv != null) for (int p : pv.marks) { items.add("Page " + (p + 1)); at.add(p); }
        else for (int b : tbm) { items.add(snip(b, b + 70)); at.add(b); }
        list("Bookmarks", items, i -> { if (pv != null) pv.jump(at.get(i)); else jump(at.get(i), at.get(i)); });
    }
    void notesList() {
        ArrayList<CharSequence> items = new ArrayList<>(); ArrayList<int[]> at = new ArrayList<>();
        if (pv != null) for (Object[] e : pv.listing()) { items.add("p." + ((Integer) e[0] + 1) + "   " + e[1]); at.add(new int[]{(Integer) e[0]}); }
        else { Editable t = tv.getText(); for (Mark m : marks()) { int s = t.getSpanStart(m), e = t.getSpanEnd(m); items.add(snip(s, e) + (m.note.isEmpty() ? "" : "\n📝 " + m.note)); at.add(new int[]{s, e}); } }
        list("Notes & highlights", items, i -> { int[] a = at.get(i); if (pv != null) pv.jump(a[0]); else jump(a[0], a[1]); });
    }
    void share() {
        startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, name).putExtra(Intent.EXTRA_TEXT, summary()), "Share notes"));
    }
    /** Colours and line thickness: pen (also shapes, text, underline, strike-out) and highlighter; text files use the highlight colour. */
    void pickColor() {
        LinearLayout box = new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL);
        int p = Ui.dp(this, 22); box.setPadding(p, Ui.dp(this, 8), p, 0);
        if (pv != null) pens(box, "Pen, shapes, text boxes, underline", "pen", "penW", pv.pen, pv.penW, .5f, 12, c -> pv.pen = c, w -> pv.penW = w);
        pens(box, pv != null ? "Highlighter" : "Highlight colour", "hl", pv != null ? "hlW" : null, pv != null ? pv.hl : Ui.prefs(this).getInt("hl", COLORS[0]), pv != null ? pv.hlW : 0, 4, 40,
                c -> { if (pv != null) pv.hl = c; }, w -> { if (pv != null) pv.hlW = w; });
        ScrollView sc = new ScrollView(this); sc.addView(box);
        new AlertDialog.Builder(this).setTitle(pv != null ? "Pen & highlighter" : "Highlight colour").setView(sc).setPositiveButton(android.R.string.ok, null).show();
    }
    /** One section: label, colour dots, and (when wKey is set) a thickness slider from lo to hi points in half-point steps. */
    void pens(LinearLayout box, String label, String cKey, String wKey, int color, float width, float lo, float hi, java.util.function.IntConsumer setC, java.util.function.Consumer<Float> setW) {
        TextView t = new TextView(this); t.setText(label); t.setTextSize(15); t.setPadding(0, Ui.dp(this, 10), 0, Ui.dp(this, 6)); box.addView(t);
        LinearLayout row = new LinearLayout(this); box.addView(row);
        ArrayList<View> dots = new ArrayList<>();
        int[] cur = {color};
        for (int i = 0; i < COLORS.length; i++) {
            View v = new View(this); int c = COLORS[i];
            v.setContentDescription(CNAMES[i]);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, Ui.dp(this, 34), 1); lp.setMargins(Ui.dp(this, 3), 0, Ui.dp(this, 3), 0);
            row.addView(v, lp); dots.add(v);
            v.setOnClickListener(x -> { cur[0] = c; Ui.prefs(this).edit().putInt(cKey, c).apply(); setC.accept(c); for (int j = 0; j < dots.size(); j++) dot(dots.get(j), COLORS[j], COLORS[j] == c); });
            dot(v, c, c == color);
        }
        if (wKey == null) return;
        TextView wl = new TextView(this); wl.setTextSize(13); wl.setPadding(0, Ui.dp(this, 8), 0, 0); box.addView(wl);
        SeekBar sb = new SeekBar(this); sb.setMax(Math.round((hi - lo) * 2));
        sb.setProgress(Math.round((Math.max(lo, Math.min(hi, width)) - lo) * 2));
        wl.setText(String.format(Locale.ROOT, "Thickness: %.1f pt", lo + sb.getProgress() / 2f));
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar b, int v, boolean user) { float w = lo + v / 2f; wl.setText(String.format(Locale.ROOT, "Thickness: %.1f pt", w)); Ui.prefs(ViewerActivity.this).edit().putFloat(wKey, w).apply(); setW.accept(w); }
            @Override public void onStartTrackingTouch(SeekBar b) { }
            @Override public void onStopTrackingTouch(SeekBar b) { }
        });
        box.addView(sb);
    }
    void dot(View v, int c, boolean on) {
        GradientDrawable g = new GradientDrawable(); g.setShape(GradientDrawable.OVAL); g.setColor(c);
        if (on) g.setStroke(Ui.dp(this, 3), Ui.dark(th[1]) ? 0xFFFFFFFF : 0xFF000000);
        v.setBackground(g);
    }

    // ---------- signature, picture, stamp ----------
    void signature() {
        String saved = Ui.prefs(this).getString("sig", null);
        if (saved == null) { drawSignature(); return; }
        new AlertDialog.Builder(this).setTitle("Signature").setItems(new CharSequence[]{"Place my signature", "Draw a new signature"}, (d, i) -> {
            if (i == 0) placeSignature(saved); else drawSignature();
        }).show();
    }
    void placeSignature(String pts) {
        float[] f = Core.parse(pts);
        for (int j = 0; j < f.length; j++) if (!Float.isNaN(f[j])) f[j] /= 1000;
        pv.placeSignature(f, pv.pen);
        Ui.toast(this, "Drag it into place · blue dot resizes · red dot deletes");
    }
    void drawSignature() {
        Pad pad = new Pad(this);
        FrameLayout f = new FrameLayout(this); int p = Ui.dp(this, 16); f.setPadding(p, p / 2, p, 0);
        f.addView(pad, new FrameLayout.LayoutParams(-1, Ui.dp(this, 200)));
        AlertDialog d = new AlertDialog.Builder(this).setTitle("Draw your signature").setView(f)
                .setPositiveButton("Save & place", null).setNeutralButton("Clear", null).setNegativeButton(android.R.string.cancel, null).create();
        d.setOnShowListener(x -> {
            d.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> pad.clear());
            d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
                String n = pad.norm();
                if (n == null) { Ui.toast(this, "Draw your signature in the white box first"); return; }
                Ui.prefs(this).edit().putString("sig", n).apply(); d.dismiss(); placeSignature(n);
            });
        });
        d.show();
    }
    /** Picked picture: upright (EXIF), at most 2048 px, stored privately as JPEG (or PNG when it has transparency), then placed. */
    void addPicture(Uri u) {
        Ui.toast(this, "Adding picture…");
        new Thread(() -> {
            String err = null, file = null; int w = 0, h = 0;
            try {
                BitmapFactory.Options o = new BitmapFactory.Options(); o.inJustDecodeBounds = true;
                try (InputStream in = getContentResolver().openInputStream(u)) { BitmapFactory.decodeStream(in, null, o); }
                int ss = 1; while (Math.max(o.outWidth, o.outHeight) / ss > 2048) ss *= 2;
                BitmapFactory.Options o2 = new BitmapFactory.Options(); o2.inSampleSize = ss;
                Bitmap b;
                try (InputStream in = getContentResolver().openInputStream(u)) { b = BitmapFactory.decodeStream(in, null, o2); }
                if (b == null) throw new IOException("not a picture this device can read");
                int deg = 0;
                try (InputStream in = getContentResolver().openInputStream(u)) { int o3 = new ExifInterface(in).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL); deg = o3 == ExifInterface.ORIENTATION_ROTATE_90 ? 90 : o3 == ExifInterface.ORIENTATION_ROTATE_180 ? 180 : o3 == ExifInterface.ORIENTATION_ROTATE_270 ? 270 : 0; } catch (Exception ignored) { }
                if (deg != 0) { Matrix m = new Matrix(); m.postRotate(deg); Bitmap r = Bitmap.createBitmap(b, 0, 0, b.getWidth(), b.getHeight(), m, true); if (r != b) b.recycle(); b = r; }
                boolean png = b.hasAlpha();
                file = UUID.randomUUID() + (png ? ".png" : ".jpg");
                try (OutputStream os = new FileOutputStream(new File(PdfView.imgDir(this), file))) { b.compress(png ? Bitmap.CompressFormat.PNG : Bitmap.CompressFormat.JPEG, png ? 100 : 90, os); }
                w = b.getWidth(); h = b.getHeight(); b.recycle();
            } catch (Throwable e) { err = e.getMessage(); }
            String fe = err, ff = file; int fw = w, fh = h;
            runOnUiThread(() -> {
                if (pv == null || Ui.gone(this)) return;
                if (fe != null) { Ui.toast(this, "Can't add the picture: " + fe); return; }
                pv.placeImage(ff, fw, fh); Ui.toast(this, "Drag it into place · blue dot resizes · red dot deletes");
            });
        }).start();
    }
    void stamp() {
        String date = DateFormat.getDateInstance(DateFormat.MEDIUM).format(new Date());
        String[] t = {"APPROVED", "REJECTED", "DRAFT", "CONFIDENTIAL", "PAID", "FINAL", "RECEIVED", date, "Custom text…"};
        int[] c = {0xFF2E7D32, 0xFFC62828, 0xFF1565C0, 0xFFC62828, 0xFF2E7D32, 0xFF1565C0, 0xFF1565C0, 0xFF1565C0, pv.pen};
        new AlertDialog.Builder(this).setTitle("Stamp").setItems(t, (d, i) -> {
            if (i < t.length - 1) { pv.placeStamp(t[i], c[i]); Ui.toast(this, "Drag it into place · blue dot resizes · red dot deletes"); }
            else Ui.prompt(this, "Stamp text", "", null, v -> { if (v != null && !v.trim().isEmpty()) pv.placeStamp(v.trim(), pv.pen); });
        }).show();
    }

    // ---------- text-only view of a PDF (reflow) ----------
    void setReflow(boolean on) {
        if (on == reflow || pv == null || pv.n == 0) return;
        stopAuto(); // each view has its own auto-scroll
        reflow = on;
        if (on) {
            int start = pv.curPage();
            rv = zoomingList(); rv.setDivider(null); rv.setFastScrollEnabled(true); rv.setBackgroundColor(th[1]);
            rv.setAdapter(new BaseAdapter() {
                @Override public int getCount() { return pv.n; }
                @Override public Object getItem(int i) { return null; }
                @Override public long getItemId(int i) { return i; }
                @Override public View getView(int i, View v, ViewGroup g) {
                    TextView t = v != null ? (TextView) v : new TextView(ViewerActivity.this);
                    if (v == null) { t.setTextClassifier(TextClassifier.NO_OP); t.setTextIsSelectable(true); t.setLineSpacing(0, 1.3f); t.setTextColor(th[2]); t.setHighlightColor((th[3] & 0xFFFFFF) | 0x55000000); }
                    t.setTextSize(TypedValue.COMPLEX_UNIT_SP, Ui.prefs(ViewerActivity.this).getFloat("ts", 17));
                    t.setTypeface(FONTS[Ui.prefs(ViewerActivity.this).getInt("font", 0) % 3]);
                    int pad = Ui.dp(ViewerActivity.this, 18), p = Math.max(pad, (g.getWidth() - Ui.dp(ViewerActivity.this, 760)) / 2);
                    t.setPadding(p, pad, p, pad);
                    String body = rtext.get(i);
                    SpannableStringBuilder b = new SpannableStringBuilder();
                    Ui.span(b, "Page " + (i + 1) + "\n", new android.text.style.StyleSpan(Typeface.BOLD), new ForegroundColorSpan(th[3]));
                    b.append(body == null ? "…" : body.isEmpty() ? "(No text on this page: it is probably a scanned picture. Use Recognize text (OCR).)" : body);
                    t.setText(b);
                    if (body == null) pv.pageText(i, s -> { rtext.put(i, s); if (rv != null) ((BaseAdapter) rv.getAdapter()).notifyDataSetChanged(); });
                    return t;
                }
            });
            FrameLayout box = new FrameLayout(this); box.addView(rv);
            Ui.content(this, box);
            rv.setSelection(start);
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, exitReflow);
        } else {
            int p = rv.getFirstVisiblePosition();
            rv = null; rtext.clear();
            Ui.content(this, frame);
            pv.go(p);
            getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(exitReflow);
        }
        state();
    }

    // ---------- auto-scroll, page keys ----------
    void autoScroll() {
        boolean pages = pv != null && !reflow, on = pages ? pv.auto > 0 : textAuto > 0; // the text-only view scrolls like a text file
        if (on) { stopAuto(); return; }
        LinearLayout box = new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL); int p = Ui.dp(this, 22); box.setPadding(p, Ui.dp(this, 12), p, 0);
        TextView l = new TextView(this); l.setTextSize(15); box.addView(l);
        SeekBar sb = new SeekBar(this); sb.setMax(19); sb.setProgress(Math.max(0, Math.min(19, Ui.prefs(this).getInt("autoLvl", 5) - 1))); box.addView(sb);
        boolean turns = pages && pv.paged;
        Runnable show = () -> l.setText("Speed " + (sb.getProgress() + 1) + (turns ? " · a page every " + Math.max(3, 63 - 3 * (sb.getProgress() + 1)) + " s" : "") + "\nTouch the page to stop.");
        show.run();
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar b, int v, boolean u) { show.run(); }
            @Override public void onStartTrackingTouch(SeekBar b) { }
            @Override public void onStopTrackingTouch(SeekBar b) { }
        });
        new AlertDialog.Builder(this).setTitle("Auto-scroll").setView(box).setNegativeButton(android.R.string.cancel, null).setPositiveButton("Start", (d, w) -> {
            int lvl = sb.getProgress() + 1; Ui.prefs(this).edit().putInt("autoLvl", lvl).apply();
            if (pages) pv.setAuto(8 * lvl);
            else { textAuto = 8 * lvl; textLast = 0; textAcc = 0; scroller().postOnAnimation(textScroll); invalidateOptionsMenu(); }
        }).show();
    }
    void stopAuto() { if (pv != null) pv.setAuto(0); textAuto = 0; invalidateOptionsMenu(); }
    View scroller() { return rv != null ? rv : lv != null ? lv : sv; }
    void textStep() {
        if (textAuto <= 0 || Ui.gone(this)) return;
        long now = SystemClock.uptimeMillis();
        float dt = textLast == 0 ? 0 : Math.min(.1f, (now - textLast) / 1000f); textLast = now;
        textAcc += textAuto * getResources().getDisplayMetrics().density * dt;
        int px = (int) textAcc; textAcc -= px;
        View v = scroller();
        if (v == null) { textAuto = 0; return; }
        if (px > 0) { if (v instanceof ListView) ((ListView) v).scrollListBy(px); else v.scrollBy(0, px); }
        if (dt > 0 && !v.canScrollVertically(1)) { stopAuto(); return; }
        v.postOnAnimation(textScroll);
    }
    @Override public boolean dispatchTouchEvent(MotionEvent e) {
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN && textAuto > 0) stopAuto(); // touching the text stops auto-scroll (PdfView stops its own)
        return super.dispatchTouchEvent(e);
    }
    /** One screen forward (1) or back (-1) in the text, reflow or large-file view. */
    void textPage(int d) {
        View v = scroller();
        if (v instanceof ListView) ((ListView) v).smoothScrollBy(d * v.getHeight() * 9 / 10, 200); else ((ScrollView) v).smoothScrollBy(0, d * v.getHeight() * 9 / 10);
    }

    // ---------- text tools: replace, word count ----------
    void replace() {
        if (big != null || huge != null || truncated) { Ui.toast(this, "This file is too large to edit"); return; }
        LinearLayout box = new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL); int p = Ui.dp(this, 22); box.setPadding(p, Ui.dp(this, 8), p, 0);
        EditText f = new EditText(this), r = new EditText(this);
        for (EditText e : new EditText[]{f, r}) { e.setTextClassifier(TextClassifier.NO_OP); e.setSingleLine(true); box.addView(e); }
        f.setHint("Find"); r.setHint("Replace with"); f.setText(query == null ? "" : query);
        AlertDialog d = new AlertDialog.Builder(this).setTitle("Find and replace").setView(box)
                .setPositiveButton("Replace all", null).setNeutralButton("Replace next", null).setNegativeButton("Close", null).create();
        d.setOnShowListener(x -> {
            d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
                String q = f.getText().toString(); if (q.isEmpty()) return;
                if (!editing) setEditing(true);
                if (!editing) return;
                Editable t = tv.getText(); int[] at = Core.all(t.toString(), q);
                replacing = true; tv.beginBatchEdit();
                try { for (int k = at.length - 1; k >= 0; k--) t.replace(at[k], at[k] + q.length(), r.getText()); } finally { tv.endBatchEdit(); replacing = false; tv.index(); }
                query = q; Ui.toast(this, at.length == 0 ? "Not found" : "Replaced " + at.length + (at.length == 1 ? " time" : " times"));
                if (at.length > 0) d.dismiss();
            });
            d.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> {
                String q = f.getText().toString(); if (q.isEmpty()) return;
                if (!editing) setEditing(true);
                if (!editing) return;
                Editable t = tv.getText(); String all = t.toString();
                int i = Core.scan(all, q, Math.max(0, tv.getSelectionEnd() == tv.getSelectionStart() ? tv.getSelectionStart() : tv.getSelectionEnd()), 1);
                if (i < 0) i = Core.scan(all, q, 0, 1);
                if (i < 0) { Ui.toast(this, "Not found"); return; }
                t.replace(i, i + q.length(), r.getText()); query = q;
                jump(i, i + r.getText().length());
            });
        });
        d.show();
    }
    void count() {
        if (huge != null) { hugeCount(); return; }
        String all = all(); int a = 0, b = 0;
        if (big == null && tv != null) { a = Math.min(tv.getSelectionStart(), tv.getSelectionEnd()); b = Math.max(tv.getSelectionStart(), tv.getSelectionEnd()); }
        int[] c = Core.counts(all);
        StringBuilder m = new StringBuilder(String.format(Locale.getDefault(), "Words: %,d\nCharacters: %,d\nCharacters without spaces: %,d\nLines: %,d", c[0], c[1], c[2], c[3]));
        if (b > a && a >= 0 && b <= all.length()) { int[] x = Core.counts(all.substring(a, b)); m.append(String.format(Locale.getDefault(), "\n\nSelection: %,d words, %,d characters", x[0], x[1])); }
        if (truncated) m.append("\n\n(Only the first 4 MB of the file are loaded.)");
        new AlertDialog.Builder(this).setTitle("Word count").setMessage(m).setPositiveButton(android.R.string.ok, null).show();
    }

    // ---------- OCR of many pages on every core ----------
    void ocrAll() {
        int n = pv.n, cur = pv.curPage();
        Ui.prompt(this, "Recognize text on pages (e.g. 1-5, 8)", n <= 30 ? "1-" + n : (cur + 1) + "-" + Math.min(n, cur + 20), null, sp -> {
            int[] pages = Core.ranges(sp == null ? "" : sp, n);
            if (pages.length == 0) { Ui.toast(this, "No valid page numbers"); return; }
            ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo(); getSystemService(ActivityManager.class).getMemoryInfo(mi);
            int cores = Runtime.getRuntime().availableProcessors(), threads = Math.min(pages.length, Core.threads(cores, mi.availMem - mi.threshold, 160L << 20));
            long t0 = SystemClock.uptimeMillis();
            AlertDialog d = new AlertDialog.Builder(this).setTitle("Recognizing text").setCancelable(false)
                    .setMessage("0 of " + pages.length + " pages · " + threads + " in parallel (" + cores + " cores)").setNegativeButton("Stop", null).create();
            AtomicBoolean stop = pv.ocrPages(pages, threads, (k, t) -> { if (!Ui.gone(this) && d.isShowing()) d.setMessage(k + " of " + t + " pages · " + threads + " in parallel (" + cores + " cores)"); }, res -> {
                if (Ui.gone(this)) return;
                if (d.isShowing()) d.dismiss();
                if (res == null) { Ui.toast(this, "Stopped"); return; }
                showText("Text of " + pages.length + " pages · " + (SystemClock.uptimeMillis() - t0) / 1000 + " s", res);
            });
            d.setOnShowListener(x -> d.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener(v -> { stop.set(true); d.setMessage("Stopping after the pages in progress…"); }));
            d.show();
        });
    }

    /** Markdown summary of every note, highlight, text box and mark, grouped by page (PDF) or in text order. */
    String summary() {
        StringBuilder b = new StringBuilder("# Notes · ").append(name).append("\n");
        if (pv != null) {
            int last = -1;
            for (Object[] e : pv.listing()) {
                int p = (Integer) e[0];
                if (p != last) { b.append("\n## Page ").append(p + 1).append("\n\n"); last = p; }
                b.append("- ").append(String.valueOf(e[1]).replace('\n', ' ')).append('\n');
            }
            if (last < 0) b.append("\nNo notes or highlights yet.\n");
        } else {
            Editable t = tv.getText(); Mark[] ms = marks();
            for (Mark m : ms) { b.append("\n> ").append(snip(t.getSpanStart(m), t.getSpanEnd(m))).append('\n'); if (!m.note.isEmpty()) b.append("\n").append(m.note).append('\n'); }
            if (ms.length == 0) b.append("\nNo notes or highlights yet.\n");
        }
        return b.toString();
    }
    void print() {
        if (huge != null) { Ui.toast(this, "This file is too large to print"); return; }
        SpannableStringBuilder sb = big == null && tv != null ? new SpannableStringBuilder(tv.getText()) : null;
        if (sb != null) for (Object o : sb.getSpans(0, sb.length(), ForegroundColorSpan.class)) sb.removeSpan(o); // theme colours don't belong on white paper
        CharSequence snap = big != null ? big : sb;
        Typeface tf = tv != null ? tv.getTypeface() : null;
        getSystemService(PrintManager.class).print(name, new PrintDocumentAdapter() {
            @Override public void onLayout(PrintAttributes o, PrintAttributes nw, CancellationSignal c, LayoutResultCallback cb, Bundle x) {
                cb.onLayoutFinished(new PrintDocumentInfo.Builder(base() + ".pdf").setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT).build(), true);
            }
            @Override public void onWrite(PageRange[] r, ParcelFileDescriptor fd, CancellationSignal c, WriteResultCallback cb) {
                if (pv != null) pv.saveTo(true, pv.locked, (f, m) -> { // without a password, which the print preview could not ask for; drawings as page content: the preview and every printer show them
                    if (f != null && !pv.lossy) { write(f, null, fd, cb); return; }
                    if (f != null) f.delete();
                    try { // encrypted or unusual PDF, or non-Latin text: print the rendered pages instead
                        pv.export(new ParcelFileDescriptor.AutoCloseOutputStream(fd.dup()), err -> { if (err == null) cb.onWriteFinished(new PageRange[]{PageRange.ALL_PAGES}); else cb.onWriteFailed(err); });
                    } catch (IOException e) { cb.onWriteFailed(e.getMessage()); }
                });
                else write(null, snap, fd, cb);
            }
            void write(File b, CharSequence t, ParcelFileDescriptor fd, WriteResultCallback cb) {
                new Thread(() -> {
                    try {
                        FileOutputStream o = new FileOutputStream(fd.getFileDescriptor());
                        if (b != null) { try (FileInputStream in = new FileInputStream(b)) { in.transferTo(o); } b.delete(); } else textPdf(t, tf, o);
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
        if (pdf && reflow) { // text-only view: back to the pages, text size, read aloud
            bar(m, REFLOW, "Page view", "▤"); bar(m, SMALLER, "Smaller text", "A−"); bar(m, BIGGER, "Larger text", "A+");
            item(m, AUTO, textAuto > 0 ? "Stop auto-scroll" : "Auto-scroll…", false); item(m, THEME, "Theme…", false);
            return true;
        }
        if (pdf) {
            SubMenu t = m.addSubMenu(0, TOOL, 0, "Tool: " + TOOLS[pv.tool]);
            t.getItem().setTitleCondensed(SYM[pv.tool]).setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS);
            for (int i = 0; i < TOOLS.length; i++) t.add(1, 100 + i, i, SYM[i] + "   " + TOOLS[i]).setCheckable(true).setChecked(i == pv.tool);
            t.setGroupCheckable(1, true, true);
        } else { bar(m, SMALLER, "Smaller text", "A−"); bar(m, BIGGER, "Larger text", "A+"); }
        if (pdf || editing) { bar(m, UNDO, "Undo", "↶"); bar(m, REDO, "Redo", "↷"); }
        bar(m, FIND, "Find", "🔍");
        if (pdf && pv.searching || huge != null && hugeBusy != null) item(m, STOPFIND, huge != null && hugeBusy.startsWith("Counting") ? "Stop counting" : "Stop search", false);
        item(m, NEXT, "Next match", false); item(m, PREV, "Previous match", false); item(m, RESULTS, "Search results…", false);
        if (pdf) {
            if (!pv.back.isEmpty()) item(m, BACK, "Back to page " + ((int) (float) pv.back.peek() + 1), false);
            item(m, PAGES, "Pages (thumbnails, rotate, delete, merge…)", false); item(m, TOC, "Contents…", false); item(m, GOTO, "Go to page…", false);
        } else if (huge != null) { item(m, GOTO, "Go to line…", false); item(m, SAVEAS, "Save as…", false); }
        else if (converted) { // e-books, office files, e-mail: Save as copies the file itself (a Word file being edited: with the changes)
            if (big == null && WORDX.contains(ext())) { item(m, EDIT, editing ? "Done editing" : "Edit text", false); if (word != null) item(m, SAVE, "Save", false); if (word != null && editing) item(m, WSTYLE, "Paragraph style…", false); }
            item(m, SAVEAS, "Save as…", false);
            if (!attach.isEmpty()) item(m, ATTACH, "Attachments (" + attach.size() + ")…", false);
            if (SlidesActivity.TYPES.contains(ext())) item(m, SLIDES, "View as slides", false);
        }
        else if (big == null) { item(m, EDIT, editing ? "Done editing" : "Edit text", false); item(m, SAVE, "Save", false); item(m, SAVEAS, "Save as…", false); item(m, REPLACE, "Find and replace…", false); }
        else if (!truncated) item(m, SAVEAS, "Save as…", false);
        if (!pdf) item(m, COUNT, "Word count", false);
        check(m, BMARK, pdf ? "Bookmark this page" : "Bookmark this spot", pdf && pv.n > 0 && pv.marks.contains(pv.curPage()));
        item(m, BMARKS, "Bookmarks…", false);
        item(m, SPEAK, speaking ? "Stop reading aloud" : "Read aloud", false);
        if (pdf) {
            item(m, REFLOW, "Text-only view", false);
            item(m, OCR, "Recognize text (OCR)…", false); item(m, OCRALL, "Recognize text on many pages…", false); item(m, COPY, "Copy page text", false);
            SubMenu ins = m.addSubMenu(0, INSERT, 0, "Insert");
            item(ins, SIG, "Signature…", false); item(ins, PIC, "Picture…", false); item(ins, STAMP, "Stamp…", false);
        }
        SubMenu v = m.addSubMenu(0, VIEW, 0, "View");
        if (pdf) {
            check(v, PAGED, "Page by page", pref("paged", false)); check(v, SPREAD, "Two-page spread", pref("spread", false)); check(v, TINT, "Tint pages with theme", pref("tint", true));
            check(v, TRIM, "Trim white margins", pv.trimmed()); item(v, TURN, "Rotate view ↻ (now " + pv.turn + "°)", false);
        } else {
            if (big == null && huge == null) { check(v, WRAP, "Word wrap", pref("wrap", true)); check(v, LINES, "Line numbers", pref("lines", false)); check(v, MD, "Markdown formatting (.md)", pref("md", true)); }
            item(v, FONT, "Font: " + FNAMES[Ui.prefs(this).getInt("font", 0) % 3], false); if (!converted) item(v, ENC, "Encoding: " + (charset == null ? "auto" : charset) + "…", false);
            if (WEB.contains(ext())) check(v, WEBVIEW, "Web page formatted (off: its HTML)", pref("web", true));
        }
        item(v, AUTO, (pdf ? pv.auto > 0 : textAuto > 0) ? "Stop auto-scroll" : "Auto-scroll…", false); check(v, VOL, "Volume keys turn pages", pref("vol", false));
        item(v, FOCUS, "Focus mode", false); check(v, AWAKE, "Keep screen on", pref("awake", true));
        item(m, COLOR, pdf ? "Pen & highlighter…" : "Highlight colour…", false); item(m, NOTES, "Notes & highlights…", false);
        item(m, SHARE, "Share notes (Markdown)", false); item(m, NOTESFILE, "Save notes as a file…", false);
        if (pdf) { item(m, SAVEAS, "Save as…", false); item(m, SAVE, "Save copy with annotations…", false); item(m, FLAT, "Export flattened PDF…", false); item(m, PNG, "Save page as picture (PNG)…", false); }
        item(m, PRINT, "Print…", false); item(m, THEME, "Theme…", false); item(m, ABOUT, "About", false);
        return true;
    }
    @Override public boolean onOptionsItemSelected(MenuItem it) {
        int id = it.getItemId();
        if (id == android.R.id.home) { leave(); return true; }
        if (id == TOOL || id == VIEW || id == INSERT) return super.onOptionsItemSelected(it);
        if (id >= 100 && id < 100 + TOOLS.length) {
            pv.tool = id - 100; pv.sel = null; pv.invalidate(); invalidateOptionsMenu();
            int t = pv.tool;
            Ui.toast(this, t == PdfView.SELECT ? "Tap an annotation to choose it · drag to move · blue dot resizes · red dot deletes"
                    : t == PdfView.EDIT ? (PdfView.OBJ ? "Tap a word to change it, or long-press and drag to choose more" : "Tap a word to cover and replace it, or long-press and drag to choose more")
                    : t == PdfView.NOTE || t == PdfView.TEXT ? "Tap the page to place it" : t == PdfView.PAN ? "Long-press text to select it" : TOOLS[t] + " · two fingers to scroll and zoom");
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
            case GOTO: if (huge != null) { hugeGoto(); break; }
                Ui.prompt(this, "Go to page (1–" + pv.n + ")", "", null, s -> {
                    try { pv.jump(Integer.parseInt(s.trim()) - 1); } catch (Exception ignored) { }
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
            case SAVE: if (pv != null) pdfSave("Save copy with annotations", base() + "-annotated.pdf");
                else if (big != null || !dirty) Ui.toast(this, "No changes to save");
                else if (canSave()) { if (word != null) saveWord(uri, false, false); else saveText(uri, false); } else saveAs();
                break;
            case SAVEAS: if (pv != null) pdfSave("Save as", name.toLowerCase(Locale.ROOT).endsWith(".pdf") ? name : base() + ".pdf"); else saveAs(); break;
            case FLAT: create(RQ_FLAT, "application/pdf", base() + "-flattened.pdf"); break;
            case PRINT: print(); break;
            case THEME: Ui.pickTheme(this); break; // (it restarts this screen: changes not saved are kept, see keepDraft)
            case ABOUT: Ui.about(this); break;
            case BACK: if (pv != null) pv.goBack(); break;
            case STOPFIND: if (pv != null) pv.stopSearch(); else if (huge != null) { hugeJob++; hugeBusy(null); } break;
            case PAGES: if (pv != null && pv.n > 0) { pages = new Pages(this, pv); pages.show(); } break;
            case REFLOW: setReflow(!reflow); break;
            case TRIM: if (pv != null) { boolean on = !pv.trimmed(); if (on) Ui.toast(this, "Finding the margins…"); pv.trimMargins(on, this::invalidateOptionsMenu); } break;
            case TURN: if (pv != null) { pv.turn = (pv.turn + 90) % 360; frame.deg = pv.turn; frame.requestLayout(); invalidateOptionsMenu(); } break;
            case VOL: toggle("vol", false); break;
            case AUTO: autoScroll(); break;
            case SIG: signature(); break;
            case PIC: startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*"), RQ_PIC); break;
            case STAMP: stamp(); break;
            case NOTESFILE: create(RQ_NOTES, "text/markdown", base() + "-notes.md"); break;
            case PNG: pngPage = pv.curPage(); create(RQ_PNG, "image/png", base() + "-page" + (pngPage + 1) + ".png"); break;
            case REPLACE: replace(); break;
            case COUNT: count(); break;
            case ATTACH: attachments(); break;
            case SLIDES: asSlides(); break;
            case WEBVIEW:
                if (dirty) { Ui.toast(this, "Save your changes first"); break; }
                Ui.prefs(this).edit().putBoolean("web", !pref("web", true)).apply(); recreate(); break;
            case OCRALL: ocrAll(); break;
            case BIGGER: case SMALLER: textSize(Math.max(MINTS, Math.min(MAXTS, Ui.prefs(this).getFloat("ts", 17) + (id == BIGGER ? 1 : -1)))); break;
            case EDIT: setEditing(!editing); break;
            case WSTYLE: { int a = Math.max(0, tv.getSelectionStart()), b = Math.max(0, tv.getSelectionEnd()); wordFormat(15, Math.min(a, b), Math.max(a, b)); break; }
            case WRAP: case LINES: case MD: {
                toggle(id == WRAP ? "wrap" : id == LINES ? "lines" : "md", id != LINES);
                tv.numbers = pref("lines", false);
                if (id == MD) applyMd();
                fitText(); tv.invalidate();
            } break;
            case FONT: { int f = (Ui.prefs(this).getInt("font", 0) + 1) % 3; Ui.prefs(this).edit().putInt("font", f).apply(); tv.setTypeface(FONTS[f]); refreshBig(); invalidateOptionsMenu(); } break;
            case ENC: if (dirty) { Ui.toast(this, "Save your changes first"); break; } // the file is read again
                new AlertDialog.Builder(this).setTitle("Text encoding").setItems(ENCS, (d, i) -> loadText(ENCS[i], textState())).show(); break;
        }
    }
    @Override public boolean onKeyDown(int k, KeyEvent e) {
        if (e.isCtrlPressed() && word != null && editing && tv != null && (k == KeyEvent.KEYCODE_B || k == KeyEvent.KEYCODE_I || k == KeyEvent.KEYCODE_U)) { // as in Word
            int a = Math.min(tv.getSelectionStart(), tv.getSelectionEnd()), b = Math.max(tv.getSelectionStart(), tv.getSelectionEnd());
            android.util.Log.i(PdfView.TAG, "word: ctrl+" + KeyEvent.keyCodeToString(k) + " on characters " + a + "-" + b);
            if (b > a) wordFormat(k == KeyEvent.KEYCODE_B ? 10 : k == KeyEvent.KEYCODE_I ? 11 : 12, a, b); else Ui.toast(this, "Select some text first");
            return true;
        }
        if (e.isCtrlPressed()) {
            int a = k == KeyEvent.KEYCODE_F ? FIND : k == KeyEvent.KEYCODE_G ? (e.isShiftPressed() ? PREV : NEXT) : k == KeyEvent.KEYCODE_Z ? (e.isShiftPressed() ? REDO : UNDO)
                    : k == KeyEvent.KEYCODE_Y ? REDO : k == KeyEvent.KEYCODE_S ? (e.isShiftPressed() ? SAVEAS : SAVE) : k == KeyEvent.KEYCODE_P ? PRINT : k == KeyEvent.KEYCODE_B ? BMARK : 0;
            if (a != 0) { act(a); return true; }
            if (pv != null && (k == KeyEvent.KEYCODE_EQUALS || k == KeyEvent.KEYCODE_PLUS)) { pv.zoomBy(1.25f); return true; }
            if (pv != null && k == KeyEvent.KEYCODE_MINUS) { pv.zoomBy(.8f); return true; }
        }
        if ((k == KeyEvent.KEYCODE_VOLUME_DOWN || k == KeyEvent.KEYCODE_VOLUME_UP) && pref("vol", false)) {
            int d = k == KeyEvent.KEYCODE_VOLUME_DOWN ? 1 : -1;
            if (pv != null && !reflow) pv.step(d); else textPage(d);
            return true;
        }
        if (pv != null && !reflow) {
            float line = 80 * getResources().getDisplayMetrics().density;
            if (k == KeyEvent.KEYCODE_PAGE_DOWN || k == KeyEvent.KEYCODE_SPACE) { pv.step(e.isShiftPressed() ? -1 : 1); return true; }
            if (k == KeyEvent.KEYCODE_PAGE_UP) { pv.step(-1); return true; }
            if (pv.paged && (k == KeyEvent.KEYCODE_DPAD_RIGHT || k == KeyEvent.KEYCODE_DPAD_LEFT)) { pv.step(k == KeyEvent.KEYCODE_DPAD_RIGHT ? 1 : -1); return true; }
            if (k == KeyEvent.KEYCODE_DPAD_DOWN || k == KeyEvent.KEYCODE_DPAD_UP) { pv.scrollBy2(0, k == KeyEvent.KEYCODE_DPAD_DOWN ? line : -line); return true; }
        }
        return super.onKeyDown(k, e);
    }

    @Override public boolean onKeyUp(int k, KeyEvent e) {
        if ((k == KeyEvent.KEYCODE_VOLUME_DOWN || k == KeyEvent.KEYCODE_VOLUME_UP) && pref("vol", false)) return true; // no volume change either
        return super.onKeyUp(k, e);
    }

    @Override protected void onActivityResult(int rq, int rs, Intent d) {
        if (rs != RESULT_OK || d == null || d.getData() == null) { if (rq == RQ_SAVEAS) leaving = false; return; }
        pend = new Object[]{rq, d};
        pended();
    }
    /** The result of a system screen, once the document is open: at once, or (Android had stopped the app meanwhile) when it has been read again. */
    void pended() {
        Object[] p = pend;
        if (p == null || Ui.gone(this) || (pv != null ? pv.n == 0 : !loaded || opening)) return;
        pend = null;
        result((Integer) p[0], (Intent) p[1]);
    }
    static boolean writes(int rq) { return rq == RQ_ATTACH || rq == RQ_NOTES || rq == RQ_OCR || rq == RQ_PAGES || rq == RQ_PNG || rq == RQ_FLAT || rq == RQ_SAVE; }
    void result(int rq, Intent d) {
        Uri out = d.getData();
        if (writes(rq) && pv != null && Ui.sameFile(this, uri, pv.fd, out)) { // its pages are read from that file while it is shown; and its notes would be in it twice
            Ui.toast(this, "That is the PDF that is open here: save under another name");
            return;
        }
        if (rq == RQ_ATTACH) {
            int k = state == null ? -1 : state.getInt("attach", -1);
            Object[] a = saving != null ? saving : k >= 0 && k < attach.size() ? attach.get(k) : null;
            if (a != null) writeBytes(out, (byte[]) a[1]); else lost(out);
            return;
        }
        if (rq == RQ_SAVEAS && tv != null) { if (word != null) saveWord(out, false, false); else if (converted || huge != null) copyOriginal(out); else saveText(out, false); return; }
        if (rq == RQ_NOTES || rq == RQ_OCR) { String txt = rq == RQ_NOTES ? summary() : ocrText; if (txt != null) writeBytes(out, txt.getBytes(StandardCharsets.UTF_8)); else lost(out); return; }
        if (pv == null) return;
        if (rq == RQ_PIC) { addPicture(out); return; }
        if (rq == RQ_MERGE) {
            if (pages == null) { pages = new Pages(this, pv); pages.show(); }
            ArrayList<Uri> us = new ArrayList<>();
            if (d.getClipData() != null) for (int i = 0; i < d.getClipData().getItemCount(); i++) us.add(d.getClipData().getItemAt(i).getUri()); else us.add(out);
            pages.add(us); return;
        }
        if (rq == RQ_PAGES) { if (pages != null) pages.save(out); else lost(out); return; }
        if (rq == RQ_PNG) try {
            OutputStream os = Ui.saveAs(getContentResolver(), out);
            Ui.toast(this, "Saving picture…");
            pv.savePng(pngPage, os, err -> Ui.toast(this, err == null ? "Saved page " + (pngPage + 1) + " as a picture" : "Save failed: " + err));
            return;
        } catch (Exception e) { Ui.dropEmpty(getContentResolver(), out); Ui.toast(this, "Save failed"); return; }
        if (rq == RQ_FLAT) try {
            OutputStream os = Ui.saveAs(getContentResolver(), out);
            Ui.toast(this, "Exporting…");
            pv.export(os, err -> Ui.toast(this, err == null ? "Saved flattened PDF" : "Export failed: " + err));
            return;
        } catch (Exception e) { Ui.dropEmpty(getContentResolver(), out); Ui.toast(this, "Export failed"); return; }
        if (rq == RQ_SAVE) {
            Ui.toast(this, "Saving…");
            int had = pv.edits.size() + pv.objEdits.size();
            pv.saveTo(!editableSave, pv.locked && !pv.items.isEmpty(), (file, msg) -> {
                if (file == null) { // don't leave the empty file the picker created (a file that was there before stays)
                    Ui.dropEmpty(getContentResolver(), out);
                    Ui.toast(this, msg); return;
                }
                new Thread(() -> {
                    String err = null;
                    try (FileInputStream in = new FileInputStream(file); Ui.Out os = Ui.saveAs(getContentResolver(), out)) { in.transferTo(os); os.done(); } catch (Exception e) { err = Ui.why(e); }
                    if (err != null) Ui.dropEmpty(getContentResolver(), out);
                    file.delete();
                    String m = err != null ? "Save failed: " + err : msg != null ? msg : "Saved copy";
                    boolean ok = err == null;
                    runOnUiThread(() -> { if (ok && pv.edits.size() + pv.objEdits.size() == had) pv.formsDirty = false; /* none made while saving */ Ui.toast(this, m); });
                }).start();
            });
        }
    }

    /** What was to be saved is gone (Android stopped the app while the save screen was open): the empty file made for it goes too, and the person is told. */
    void lost(Uri out) {
        new Thread(() -> Ui.dropEmpty(getContentResolver(), out)).start();
        Ui.toast(this, "Nothing was saved: Android had closed the app meanwhile. Please try again");
    }
    /** Save as for a converted document (e-book, office file, RTF): a byte-for-byte copy of the original file. */
    void copyOriginal(Uri out) {
        Uri src = uri;
        if (huge != null) Ui.toast(this, "Saving…");
        new Thread(() -> {
            String err = null;
            if (Ui.sameFile(this, src, null, out)) { runOnUiThread(() -> Ui.toast(this, "That is this very file: there is nothing to copy")); return; }
            try (InputStream in = getContentResolver().openInputStream(src); Ui.Out os = Ui.saveAs(getContentResolver(), out)) {
                byte[] buf = new byte[1 << 20]; // MB at a time: a copy of a GB file is many writes either way
                for (int r; (r = in.read(buf)) > 0; ) os.write(buf, 0, r);
                os.done();
            } catch (Exception e) { err = Ui.why(e); }
            if (err != null) Ui.dropEmpty(getContentResolver(), out);
            String m = err == null ? "Saved" : "Save failed: " + err;
            runOnUiThread(() -> Ui.toast(this, m));
        }).start();
    }
    /** The file's extension, or one taken from its type when the name has none. */
    String ext() { return ext(this, uri, name); }
    static String ext(android.content.Context c, Uri uri, String name) {
        String n = name.toLowerCase(Locale.ROOT); int d = n.lastIndexOf('.');
        if (n.endsWith(".fb2.zip")) return "fbz";
        if (d >= 0 && d < n.length() - 1) return n.substring(d + 1);
        String t = uri == null ? null : c.getContentResolver().getType(uri);
        if (t == null) return "";
        for (String[] k : MIMES) if (t.contains(k[0])) return k[1];
        return "";
    }
    /** Parts of MIME types and the file types they mean, for files shared without a name. */
    static final String[][] MIMES = {{"epub", "epub"}, {"wordprocessingml", "docx"}, {"msword", "doc"}, {"spreadsheetml", "xlsx"}, {"ms-excel", "xls"}, {"presentationml", "pptx"},
            {"ms-powerpoint", "ppt"}, {"ms-outlook", "msg"}, {"rfc822", "eml"}, {"mimearchive", "mht"}, {"multipart/related", "mht"}, {"fictionbook", "fb2"}, {"mobipocket", "mobi"},
            {"amazon.ebook", "azw"}, {"opendocument.text", "odt"}, {"opendocument.spreadsheet", "ods"}, {"opendocument.presentation", "odp"}, {"rtf", "rtf"}, {"text/html", "html"}, {"xhtml", "xhtml"},
            {"text/csv", "csv"}, {"comma-separated", "csv"}, {"tab-separated", "tsv"}};
    /** File types shown as read-only text converted from the file (Save as copies the file itself). */
    static final Set<String> CONVERT = Set.of("epub", "fb2", "fbz", "mobi", "azw", "azw3", "prc", "pdb", "doc", "dot", "docx", "docm", "dotx", "dotm", "rtf",
            "odt", "ott", "fodt", "sxw", "odg", "otg", "fodg", "xls", "xlt", "xlsx", "xlsm", "xltx", "xltm", "ods", "ots", "fods", "sxc",
            "ppt", "pps", "pot", "pptx", "pptm", "ppsx", "ppsm", "potx", "potm", "odp", "otp", "fodp", "sxi", "eml", "mim", "msg", "mht", "mhtml"),
            WEB = Set.of("html", "htm", "xhtml", "xht", "shtml"),
            SINCE31 = Set.of("epub", "doc", "docx", "docm", "dotx", "odt", "rtf", "xlsx", "xlsm", "ods", "pptx", "pptm", "ppsx", "odp"); // converted the same way since v3.1
    /** The sidecar file name of a document's notes, bookmarks and place: its address, plus "#converted" for a converted view new since v3.1. */
    static String sideName(String key, boolean converted, String ext) { return Integer.toHexString((converted && !SINCE31.contains(ext) ? key + "#converted" : key).hashCode()) + ".json"; }
    /** Whether a file type is converted; web pages unless View ▸ "Web page formatted" is off. */
    boolean converts(String ext) { return CONVERT.contains(ext) || WEB.contains(ext) && pref("web", true); }
    /** A document as the reader shows it: its text, then its HTML pages (headings, bold, lists...); its attached files go to files. */
    static CharSequence convert(String ext, InputStream in, List<Object[]> files) throws IOException { return convert(ext, in, files, null, false); }
    /**
     * whole: the file read in place when it can be (old Office files and Kindle books then read only what they need);
     * look: a Word document with its look (formatting, tables, pictures, charts: see Rich), unless it is too long for the view to hold.
     */
    static CharSequence convert(String ext, InputStream in, List<Object[]> files, java.util.function.Supplier<PdfLite.Buf> whole, boolean look) throws IOException {
        java.io.BufferedInputStream bin = new java.io.BufferedInputStream(in, 1 << 16);
        Docs.Out r = Docs.read(Docs.kind(bin, ext), bin, whole, look);
        files.addAll(r.files);
        SpannableStringBuilder b = new SpannableStringBuilder(r.text);
        if (!r.marks.isEmpty() && r.text.length() <= LARGE) Rich.apply(b, r);
        for (String x : r.html) {
            CharSequence c = android.text.Html.fromHtml(Docs.html(x), android.text.Html.FROM_HTML_MODE_COMPACT);
            if (b.length() > 0) b.append("\n\n");
            b.append(c);
        }
        for (int i = b.length() - 1; i >= 0; i--) // pictures are not shown: but a Word document's (Rich)
            if (b.charAt(i) == '\uFFFC' && b.getSpans(i, i + 1, android.text.style.ReplacementSpan.class).length == 0) b.delete(i, i + 1);
        return b;
    }
    /** A file whose first bytes say it belongs in another viewer; binary files get a question instead. */
    void reroute(String kind, String cs, JSONObject o) {
        if (Ui.gone(this)) return;
        Class<?> c = kind.equals("pdf") ? ViewerActivity.class : MainActivity.viewerFor(kind);
        if (c == null) {
            new AlertDialog.Builder(this).setTitle(name).setMessage("This isn't a text file, and its type isn't one this app can show.")
                    .setPositiveButton("Show as text anyway", (d, i) -> { asText = true; loadText(cs, o); })
                    .setNegativeButton("Close", (d, i) -> finish()).setOnCancelListener(d -> finish()).show();
            return;
        }
        Intent i = new Intent(this, c).setData(uri).addFlags(Ui.grants(uri, writable)).putExtra("temp", getIntent().getBooleanExtra("temp", false));
        if (kind.equals("pdf")) i.putExtra("as", "pdf");
        startActivity(i);
        finish();
    }
    /** An e-mail's attachments: open one with the right viewer, or save it anywhere. */
    void attachments() {
        CharSequence[] l = new CharSequence[attach.size()];
        for (int i = 0; i < l.length; i++) l[i] = attach.get(i)[0] + "  ·  " + android.text.format.Formatter.formatShortFileSize(this, ((byte[]) attach.get(i)[1]).length);
        new AlertDialog.Builder(this).setTitle("Attachments").setItems(l, (d, i) -> {
            Object[] a = attach.get(i);
            new AlertDialog.Builder(this).setTitle((String) a[0]).setPositiveButton("Open", (d2, w) -> openAttachment(a))
                    .setNeutralButton("Save as…", (d2, w) -> { saving = a; create(RQ_ATTACH, mime((String) a[0]), Archives.safeName((String) a[0])); })
                    .setNegativeButton(android.R.string.cancel, null).show();
        }).show();
    }
    void openAttachment(Object[] a) {
        new Thread(() -> {
            try {
                File dir = new File(getCacheDir(), "attachments"); dir.mkdirs();
                File f = new File(dir, Archives.safeName((String) a[0]));
                try (OutputStream os = new FileOutputStream(f)) { os.write((byte[]) a[1]); }
                runOnUiThread(() -> startActivity(MainActivity.viewer(this, Uri.fromFile(f), f.getName()).putExtra("temp", true)));
            } catch (Exception e) { String m = e.getMessage(); runOnUiThread(() -> Ui.toast(this, "Can't open: " + m)); }
        }).start();
    }
    void writeBytes(Uri out, byte[] data) {
        new Thread(() -> {
            String err = null;
            try (Ui.Out os = Ui.saveAs(getContentResolver(), out)) { os.write(data); os.done(); } catch (Exception e) { err = Ui.why(e); }
            if (err != null) Ui.dropEmpty(getContentResolver(), out);
            String m = err == null ? "Saved" : "Save failed: " + err;
            runOnUiThread(() -> Ui.toast(this, m));
        }).start();
    }

    // ---------- persistence: annotations, bookmarks and position in a per-document JSON sidecar ----------
    @Override protected void onPause() {
        super.onPause();
        JSONObject o = null; String prog = null;
        if (pv != null && pv.n > 0) { o = pv.save(); prog = "p. " + (pv.curPage() + 1) + "/" + pv.n; }
        else if (tv != null && loaded) { // not while loading: the empty view would overwrite the saved state
            if (dirty && canSave()) { if (word != null) saveWord(uri, true, false); else saveText(uri, true); } // synchronous: must be on disk before this screen can restart
            boolean kept = keepDraft();
            if (kept || big != null || huge != null || tv.getLayout() != null) o = textState(); // (before it is laid out the place isn't known)
            if (kept) try { o = new JSONObject(o.toString()).put("draft", base); } catch (Exception ignored) { }
            prog = (huge != null ? hugePercent() : big != null ? lv.getFirstVisiblePosition() * 100 / Math.max(1, cs.length - 1) : Math.min(100, sv.getScrollY() * 100 / Math.max(1, tv.getHeight() - sv.getHeight()))) + "%";
        }
        if (o != null) Ui.write(side, o.toString().getBytes(StandardCharsets.UTF_8));
        if (inRecents && prog != null) { Ui.addRecent(this, uri, name, pv != null ? "PDF" : MainActivity.kind(name), prog); Ui.shortcut(this, uri, name); }
    }
    @Override protected void onSaveInstanceState(Bundle o) { // form entries live only in the renderer: replay them after a restart
        super.onSaveInstanceState(o);
        if (uri != null && !uri.equals(first)) o.putParcelable("doc", uri);
        o.putInt("png", pngPage); o.putBoolean("editable", editableSave); o.putInt("attach", saving == null ? -1 : attach.indexOf(saving));
        if (ocrText != null && ocrText.length() < 100_000) o.putString("ocr", ocrText); // (what is kept here has to be small)
        if (pv != null && !pv.edits.isEmpty()) { o.putParcelableArrayList("forms", pv.edits); o.putBoolean("formsDirty", pv.formsDirty); }
        if (pv != null && !pv.objEdits.isEmpty()) { // text changed in the PDF itself lives in the renderer too
            JSONArray a = new JSONArray();
            for (Object[] e : pv.objEdits) a.put(new JSONArray().put(e[0]).put(e[1]).put(e[2]));
            o.putString("objEdits", a.toString()); o.putBoolean("formsDirty", pv.formsDirty);
        }
    }
    JSONObject readSide() {
        try (FileInputStream f = new FileInputStream(side)) { return new JSONObject(new String(f.readAllBytes(), StandardCharsets.UTF_8)); }
        catch (Exception e) { return null; }
    }
    @Override protected void onDestroy() {
        super.onDestroy();
        if (tts != null) tts.shutdown();
        if (pages != null && pages.d != null) pages.d.dismiss();
        if (pv != null) pv.close();
        closeHuge(); hugeTasks.shutdown();
        if (pend != null && isFinishing() && (writes((Integer) pend[0]) || (Integer) pend[0] == RQ_SAVEAS)) { Uri to = ((Intent) pend[1]).getData(); android.content.ContentResolver r = getContentResolver(); new Thread(() -> Ui.dropEmpty(r, to)).start(); } // the document could not be read: nothing to save there
        for (File f : new File[]{streamCopy, sheetText, wordSrc}) if (f != null) f.delete(); // copies made for this file (started again, the screen makes its own)
    }
}
