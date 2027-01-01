package io.github.tanay7.reader;

import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.text.Layout;
import android.text.SpannableStringBuilder;
import android.text.Spannable;
import android.text.Spanned;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.style.AlignmentSpan;
import android.text.style.CharacterStyle;
import android.text.style.LeadingMarginSpan;
import android.text.style.LineBackgroundSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.ReplacementSpan;
import android.text.style.StrikethroughSpan;
import android.text.style.StyleSpan;
import android.text.style.SubscriptSpan;
import android.text.style.SuperscriptSpan;
import android.text.style.UnderlineSpan;
import android.text.style.UpdateAppearance;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * A Word document's look in the reading view: the marks Docs reads with its text (Docs.docx) as Android spans. Bold,
 * italic, underline, strike-through, colours, highlighting and shading, sizes (as a share of the document's own text
 * size, so the view's text size still sets them), raised and lowered text, centred and right-aligned paragraphs,
 * indents; pictures and charts where they are; table rows drawn as rows of cells with their borders and shading (the
 * cells' text stays in the view's text, for search and copying). In a dark theme, a colour too close to the page's is
 * left out, and text on shading takes a colour that can be read on it.
 */
final class Rich {
    private Rich() {}

    /** What the spans of one document share: the view that shows it (its text size and width), the document's own text size in points. */
    static final class Doc {
        final float base; TextView tv; int avail;
        Doc(float base) { this.base = base; }
        float em() { return tv != null ? tv.getTextSize() : 16 * Resources.getSystem().getDisplayMetrics().scaledDensity; }
        /** The width text has in the view, in pixels. */
        int width() { return avail > 0 ? avail : Math.max(100, Resources.getSystem().getDisplayMetrics().widthPixels - 48); }
        /** A length in the document, in points, as pixels in the view: its text is as large as the view's. */
        float px(float pt) { return pt / base * em(); }
    }
    interface Bound { Doc doc(); }

    /** The view showing text (with spans from apply): their sizes follow its text size and width from now on. */
    static Doc bind(CharSequence t, TextView tv) {
        if (!(t instanceof Spanned)) return null;
        Bound[] b = ((Spanned) t).getSpans(0, t.length(), Bound.class);
        if (b.length == 0) return null;
        b[0].doc().tv = tv;
        return b[0].doc();
    }

    /** Spans for r's marks on b (its text); pictures and charts decoded at most the screen's width. */
    static void apply(SpannableStringBuilder b, Docs.Out r) {
        Doc doc = new Doc(r.base / 2f);
        int screen = Math.min(2048, Math.max(320, Resources.getSystem().getDisplayMetrics().widthPixels));
        List<Docs.Mark> rows = new ArrayList<>();
        for (Docs.Mark m : r.marks) if (m.kind == Docs.ROW) rows.add(m);
        rows.sort(Comparator.comparingInt(m -> m.start));
        int[] starts = new int[rows.size()]; for (int i = 0; i < starts.length; i++) starts[i] = rows.get(i).start;
        List<List<Docs.Mark>> inner = new ArrayList<>(); for (int i = 0; i < starts.length; i++) inner.add(new ArrayList<>());
        long[] budget = {96L << 20};
        // backgrounds first: a colour is then chosen against the background it is drawn on
        for (int pass = 0; pass < 2; pass++) for (Docs.Mark m : r.marks) {
            if (m.kind == Docs.ROW || (m.kind == Docs.BACK) != (pass == 0)) continue;
            int i = Arrays.binarySearch(starts, m.start); if (i < 0) i = -i - 2;
            if (i >= 0 && m.start < rows.get(i).end) { inner.get(i).add(m); continue; } // in a table row: drawn with its cell
            Object s = span(m, doc, r, screen, budget);
            if (s != null) b.setSpan(s, m.start, m.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        for (int i = 0; i < rows.size(); i++) {
            Docs.Mark m = rows.get(i); List<Object[]> in = new ArrayList<>();
            for (Docs.Mark k : inner.get(i)) { Object s = span(k, doc, r, screen, budget); if (s != null) in.add(new Object[]{s, k.start - m.start, Math.min(k.end, m.end) - m.start}); }
            b.setSpan(new Row(doc, (Docs.Row) m.data, m.start, in), m.start, m.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
    }

    static Object span(Docs.Mark m, Doc doc, Docs.Out r, int screen, long[] budget) {
        switch (m.kind) {
            case Docs.BOLD: return new StyleSpan(Typeface.BOLD);
            case Docs.ITALIC: return new StyleSpan(Typeface.ITALIC);
            case Docs.UNDER: return new UnderlineSpan();
            case Docs.STRIKE: return new StrikethroughSpan();
            case Docs.COLOR: return new Ink(m.value);
            case Docs.BACK: return new Back(m.value);
            case Docs.SIZE: return new RelativeSizeSpan(Math.max(.5f, Math.min(3f, m.value / (float) r.base)));
            case Docs.SUPER: return new SuperscriptSpan();
            case Docs.SUB: return new SubscriptSpan();
            case Docs.ALIGN: return new AlignmentSpan.Standard(m.value == 1 ? Layout.Alignment.ALIGN_CENTER : Layout.Alignment.ALIGN_OPPOSITE);
            case Docs.INDENT: { int[] v = (int[]) m.data; return new Indent(doc, v[0] / 20f, v[1] / 20f); }
            case Docs.PICTURE: {
                Docs.Pic p = (Docs.Pic) m.data; byte[] d = r.parts.get(p.part);
                Bitmap bm = d == null || budget[0] <= 0 ? null : picture(p, d, r.parts.get("theme"), screen);
                if (bm == null) return new Gone(); // its U+FFFC stays, unseen: the text after it keeps its place
                budget[0] -= bm.getAllocationByteCount();
                Pic s = new Pic(doc, bm, p.w, p.h); s.src = d; s.info = p; s.theme = r.parts.get("theme");
                return s;
            }
            default: return null;
        }
    }
    /** A picture decoded at most px wide (a metafile played, a chart drawn), or null if it can't be. */
    static Bitmap picture(Docs.Pic p, byte[] d, byte[] theme, int px) {
        try {
            if (p.chart) return p.w > 0 && p.h > 0 ? Slides.chart(d, theme, p.w, p.h, px) : Slides.chart(d, theme, 432, 252, px);
            if (Metafile.is(d)) return Metafile.bitmap(d, px);
            BitmapFactory.Options o = new BitmapFactory.Options(); o.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(d, 0, d.length, o);
            if (o.outWidth <= 0 || o.outHeight <= 0) return null;
            int sample = 1; while (o.outWidth / (sample * 2) >= px || (long) o.outWidth * o.outHeight / ((long) sample * sample) > 16L << 20) sample *= 2;
            o = new BitmapFactory.Options(); o.inSampleSize = sample;
            return BitmapFactory.decodeByteArray(d, 0, d.length, o);
        } catch (RuntimeException | OutOfMemoryError e) { return null; }
    }

    // ---- colours that can be read
    static double lum(int c) {
        double[] v = {(c >> 16 & 255) / 255.0, (c >> 8 & 255) / 255.0, (c & 255) / 255.0};
        for (int i = 0; i < 3; i++) v[i] = v[i] <= .03928 ? v[i] / 12.92 : Math.pow((v[i] + .055) / 1.055, 2.4);
        return .2126 * v[0] + .7152 * v[1] + .0722 * v[2];
    }
    static double contrast(int a, int b) { double x = lum(a), y = lum(b); return (Math.max(x, y) + .05) / (Math.min(x, y) + .05); }
    /** Black or white, whichever reads better on bg. */
    static int on(int bg) { return contrast(0xFF000000, bg) >= contrast(0xFFFFFFFF, bg) ? 0xFF000000 : 0xFFFFFFFF; }

    /** The colour of the page documents are shown on (the theme's); 0 before one was. */
    static volatile int page;
    /** What text in the view's colour text is drawn on, when nothing is shaded under it. */
    static int under(int text) { int p = page; return p != 0 && contrast(text, p) >= 3 ? p : lum(text) > .4 ? 0xFF121212 : 0xFFFFFFFF; }
    /**
     * A document's text colour c as it can be read on under: itself when its contrast is least or more, else mixed
     * with white or black until it is easy to read (4.5, as the web's accessibility rules ask for text). So a dark
     * grey or blue, chosen for white paper, stays a grey or a blue on a dark page.
     */
    static int readable(int c, int under, double least) {
        if (contrast(c, under) >= least) return c;
        int to = on(under);
        for (int k = 1; k < 20; k++) {
            int m = 0xFF000000;
            for (int s = 0; s <= 16; s += 8) m |= Math.round(((c >> s & 255) * (20 - k) + (to >> s & 255) * k) / 20f) << s;
            if (contrast(m, under) >= 4.5) return m;
        }
        return to;
    }

    /** A text colour, changed only as far as it can't be read on what it is drawn on: the shading under it, or the page. (The document keeps it as it is.) */
    static final class Ink extends CharacterStyle implements UpdateAppearance {
        final int color; private int on, shown; private boolean dark, known; // the last answer: it is asked for at every drawing
        Ink(int color) { this.color = color; }
        @Override public void updateDrawState(TextPaint tp) {
            int u = tp.bgColor != 0 ? tp.bgColor : under(tp.getColor());
            boolean d = tp.bgColor == 0 && lum(u) < .18; // colours are chosen for white paper, or for the shading under them
            if (!known || on != u || dark != d) { shown = readable(color, u, d ? 4.5 : 2.2); on = u; dark = d; known = true; }
            tp.setColor(shown);
        }
    }
    /** Shading or highlighting; text on it in a colour that can be read there (as Word's automatic colour does). */
    static final class Back extends CharacterStyle implements UpdateAppearance {
        final int color;
        Back(int color) { this.color = color; }
        @Override public void updateDrawState(TextPaint tp) {
            tp.bgColor = color;
            if (contrast(tp.getColor(), color) < 3) tp.setColor(on(color));
        }
    }
    /** A paragraph's indents, in points. */
    static final class Indent implements LeadingMarginSpan, Bound {
        final Doc doc; final float left, first;
        Indent(Doc doc, float left, float first) { this.doc = doc; this.left = left; this.first = first; }
        @Override public Doc doc() { return doc; }
        @Override public int getLeadingMargin(boolean firstLine) {
            float v = doc.px(Math.max(0, left + (firstLine ? first : 0)));
            return Math.round(Math.min(v, doc.width() * .4f));
        }
        @Override public void drawLeadingMargin(Canvas c, Paint p, int x, int dir, int top, int baseline, int bottom, CharSequence text, int start, int end, boolean first, Layout l) { }
    }
    /** A picture that can't be shown: nothing, in place of its U+FFFC. */
    static final class Gone extends ReplacementSpan {
        @Override public int getSize(Paint p, CharSequence text, int start, int end, Paint.FontMetricsInt fm) { return 0; }
        @Override public void draw(Canvas c, CharSequence text, int start, int end, float x, int top, int y, int bottom, Paint p) { }
    }
    /** A picture or chart on its U+FFFC: its size in the document, at most the view's width (or its table cell's). */
    /** What is drawn for a character of a document being edited; id: which of its pictures it is, counted from 0 (-1: none). */
    abstract static class Drawn extends ReplacementSpan { int id = -1; }
    static final class Pic extends Drawn implements Bound {
        final Doc doc; final Bitmap bm; final float w, h; final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG); int max;
        byte[] src, theme; Docs.Pic info; // where it came from: for a closer look (file)
        Pic(Doc doc, Bitmap bm, float w, float h) {
            this.doc = doc; this.bm = bm;
            if (!(w > 0 && h > 0)) { w = bm.getWidth() * .75f; h = bm.getHeight() * .75f; } // as at 96 dots an inch
            this.w = w; this.h = h;
        }
        @Override public Doc doc() { return doc; }
        float[] size() {
            float pw = Math.max(1, doc.px(w)), ph = Math.max(1, doc.px(h)), max = this.max > 0 ? Math.min(this.max, doc.width()) : doc.width();
            if (pw > max) { ph *= max / pw; pw = max; }
            return new float[]{pw, ph};
        }
        @Override public int getSize(Paint p, CharSequence text, int start, int end, Paint.FontMetricsInt fm) {
            float[] s = size();
            if (fm != null) { fm.ascent = fm.top = -Math.round(s[1]); fm.descent = fm.bottom = 0; }
            return Math.round(s[0]);
        }
        @Override public void draw(Canvas c, CharSequence text, int start, int end, float x, int top, int y, int bottom, Paint p) {
            float[] s = size();
            c.drawBitmap(bm, null, new RectF(x, y - s[1], x + s[0], y), paint);
        }
        /**
         * The picture as a file in dir, for the picture viewer: its own bytes when it is a kind Android reads (as sharp as
         * the file has it), else drawn large (a chart, an EMF or WMF picture: 2400 pixels on its longer side) as a PNG.
         */
        java.io.File file(java.io.File dir) throws java.io.IOException {
            if (!dir.isDirectory() && !dir.mkdirs()) throw new java.io.IOException("no space for the picture");
            java.io.File[] old = dir.listFiles(); if (old != null) for (java.io.File o : old) o.delete();
            String kind = src == null || info != null && info.chart ? null : kind(src), name = "picture-" + Long.toHexString(System.currentTimeMillis());
            if (kind != null) {
                java.io.File f = new java.io.File(dir, name + "." + kind);
                try (java.io.OutputStream o = new java.io.FileOutputStream(f)) { o.write(src); }
                return f;
            }
            Bitmap b = null;
            if (src != null && info != null && info.chart) b = info.w > 0 && info.h > 0 ? Slides.chart(src, theme, info.w, info.h, 2400) : Slides.chart(src, theme, 432, 252, 2400);
            else if (src != null && Metafile.is(src)) b = Metafile.bitmap(src, 2400);
            if (b == null) b = bm;
            java.io.File f = new java.io.File(dir, name + ".png");
            try (java.io.OutputStream o = new java.io.FileOutputStream(f)) { b.compress(Bitmap.CompressFormat.PNG, 100, o); }
            return f;
        }
    }
    /** The file name extension of a picture Android decodes, from its first bytes, or null. */
    static String kind(byte[] d) {
        if (d.length >= 8 && (d[0] & 255) == 0x89 && d[1] == 'P' && d[2] == 'N' && d[3] == 'G') return "png";
        if (d.length >= 3 && (d[0] & 255) == 0xFF && (d[1] & 255) == 0xD8 && (d[2] & 255) == 0xFF) return "jpg";
        if (d.length >= 6 && d[0] == 'G' && d[1] == 'I' && d[2] == 'F' && d[3] == '8') return "gif";
        if (d.length >= 12 && d[0] == 'R' && d[1] == 'I' && d[2] == 'F' && d[3] == 'F' && d[8] == 'W' && d[9] == 'E' && d[10] == 'B' && d[11] == 'P') return "webp";
        if (d.length >= 2 && d[0] == 'B' && d[1] == 'M') return "bmp";
        return null;
    }
    /** The picture of tv's text at x, y (tv's own coordinates), or null. */
    static Pic picAt(TextView tv, float x, float y) {
        Layout l = tv.getLayout(); CharSequence cs = tv.getText();
        if (l == null || !(cs instanceof Spanned)) return null;
        float lx = x - tv.getTotalPaddingLeft(), ly = y - tv.getTotalPaddingTop();
        if (ly < 0 || ly > l.getHeight()) return null;
        int line = l.getLineForVertical(Math.round(ly)), off = l.getOffsetForHorizontal(line, lx); Spanned t = (Spanned) cs;
        for (Pic p : t.getSpans(Math.max(0, off - 1), Math.min(t.length(), off + 1), Pic.class)) {
            int st = t.getSpanStart(p); if (l.getLineForOffset(st) != line) continue;
            float left = l.getPrimaryHorizontal(st), w = p.size()[0];
            if (lx >= left - 8 && lx <= left + w + 8) return p;
        }
        return null;
    }
    /**
     * A table row, drawn over its line of text: its cells side by side, as wide as the table's columns (the table made
     * as wide as the view when it is wider), each cell's text laid out in it with its own spans.
     */
    static final class Row extends ReplacementSpan implements Bound {
        final Doc doc; final Docs.Row row; final int at; final List<Object[]> spans; // spans: {span, start, end} from the row's start
        StaticLayout[] lay; float[] x, w; float width, pad; int height; String key;
        Row(Doc doc, Docs.Row row, int at, List<Object[]> spans) { this.doc = doc; this.row = row; this.at = at; this.spans = spans; }
        @Override public Doc doc() { return doc; }
        /** The cells laid out, for the row's text starting at from (where the span is now). */
        void layout(CharSequence text, int from0, Paint paint) {
            int n = row.cells.size(), cols = 0; for (Docs.Cell c : row.cells) cols += c.span;
            int[] g = row.grid.length >= cols ? row.grid : new int[0];
            float total = 0; for (int i = 0; i < cols && i < g.length; i++) total += Math.max(0, g[i]);
            float avail = doc.width(); width = total > 0 ? Math.min(avail, doc.px(total / 20f)) : avail;
            pad = paint.getTextSize() * .3f;
            lay = new StaticLayout[n]; x = new float[n]; w = new float[n];
            float cx = 0; int col = 0; height = 0;
            for (int i = 0; i < n; i++) {
                Docs.Cell c = row.cells.get(i);
                float cw = 0;
                if (total > 0) { for (int k = col; k < col + c.span && k < g.length; k++) cw += Math.max(0, g[k]); cw = cw / total * width; }
                else cw = width * c.span / Math.max(1, cols);
                col += c.span; x[i] = cx; w[i] = cw; cx += cw;
                int cs = Math.min(from0 + c.start - at, text.length()), ce = Math.min(from0 + c.end - at, text.length());
                SpannableStringBuilder t = new SpannableStringBuilder(text, cs, Math.max(cs, ce));
                for (Row o : t.getSpans(0, t.length(), Row.class)) t.removeSpan(o); // this row's own span, copied with the text
                int from = c.start - at;
                for (Object[] s : spans) {
                    int a = Math.max((int) s[1], from) - from, e = Math.min((int) s[2], c.end - at) - from;
                    if (e > a && a < t.length()) t.setSpan(s[0], a, Math.min(e, t.length()), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                }
                for (int b : c.breaks) { int k = b - c.start; if (k >= 0 && k < t.length()) t.replace(k, k + 1, "\n"); }
                TextPaint tp = new TextPaint(paint);
                if (c.fill != 0) { tp.bgColor = c.fill; if (contrast(tp.getColor(), c.fill) < 3) tp.setColor(on(c.fill)); }
                int lw = Math.max(1, Math.round(cw - 2 * pad));
                for (Pic q : t.getSpans(0, t.length(), Pic.class)) q.max = lw;
                lay[i] = StaticLayout.Builder.obtain(t, 0, t.length(), tp, lw).setIncludePad(false).build();
                if (!c.merged) height = Math.max(height, lay[i].getHeight());
            }
            height += Math.round(2 * pad);
            key = key(paint);
        }
        String key(Paint p) { return doc.width() + "/" + p.getTextSize() + "/" + p.getColor(); }
        @Override public int getSize(Paint p, CharSequence text, int start, int end, Paint.FontMetricsInt fm) {
            layout(text, start, p);
            if (fm != null) { Paint.FontMetricsInt f = p.getFontMetricsInt(); fm.descent = fm.bottom = f.descent; fm.ascent = fm.top = -(height - f.descent); }
            return Math.round(width);
        }
        @Override public void draw(Canvas c, CharSequence text, int start, int end, float x0, int top, int y, int bottom, Paint p) {
            if (lay == null || !key(p).equals(key)) layout(text, start, p); // the view's text colour is set only for drawing
            Paint f = new Paint(); Paint line = new Paint(); line.setStyle(Paint.Style.STROKE); line.setStrokeWidth(Math.max(1, p.getTextSize() / 24));
            line.setColor(row.border != 0 ? row.border : 0);
            for (int i = 0; i < lay.length; i++) {
                Docs.Cell cell = row.cells.get(i);
                float l = x0 + x[i], r = l + w[i];
                if (cell.fill != 0) { f.setColor(cell.fill); c.drawRect(l, top, r, bottom, f); }
                if (!cell.merged) { c.save(); c.clipRect(l, top, r, bottom); c.translate(l + pad, top + pad); lay[i].draw(c); c.restore(); }
                if (row.border != 0) {
                    c.drawLine(l, top, l, bottom, line); c.drawLine(r, top, r, bottom, line);
                    if (!cell.merged) c.drawLine(l, top, r, top, line);
                    if (row.last) c.drawLine(l, bottom, r, bottom, line);
                }
            }
        }
    }

    // ---- editing a Word document (Word): its lines with their look, changed and read back here
    static final int EI = Spanned.SPAN_EXCLUSIVE_INCLUSIVE; // typed at the end of a run: takes its look, as in Word
    static final class Bold extends StyleSpan { Bold() { super(Typeface.BOLD); } }
    static final class Italic extends StyleSpan { Italic() { super(Typeface.ITALIC); } }
    static final class Under extends UnderlineSpan { }
    /** A size in half-points, shown as a share of the document's own size. */
    static final class Size extends RelativeSizeSpan { final int sz; Size(int sz, int base) { super(Math.max(.5f, Math.min(3f, sz / (float) base))); this.sz = sz; } }
    /** A paragraph style the editor set ("": the default). */
    static final class Para implements android.text.style.ParagraphStyle { final String id; Para(String id) { this.id = id; } }
    /** A picture that can't be shown, in the editor: a small framed box, so it can be seen, moved and deleted. */
    static final class Box extends Drawn {
        @Override public int getSize(Paint p, CharSequence text, int start, int end, Paint.FontMetricsInt fm) { return Math.round(p.getTextSize()); }
        @Override public void draw(Canvas c, CharSequence text, int start, int end, float x, int top, int y, int bottom, Paint p) {
            Paint b = new Paint(p); b.setStyle(Paint.Style.STROKE); b.setStrokeWidth(Math.max(1, p.getTextSize() / 16)); float s = p.getTextSize() * .8f;
            c.drawRect(x + s * .1f, y - s, x + s * .9f, y, b);
        }
    }
    /** A character of a symbol font, in the editor: drawn as the sign it shows (the file keeps the character as it is). */
    static final class Sign extends Drawn {
        final String sign; Sign(String sign) { this.sign = sign; }
        @Override public int getSize(Paint p, CharSequence text, int start, int end, Paint.FontMetricsInt fm) { return Math.round(p.measureText(sign)); }
        @Override public void draw(Canvas c, CharSequence text, int start, int end, float x, int top, int y, int bottom, Paint p) { c.drawText(sign, x, y, p); }
    }
    /** A paragraph of a table cell, in the editor: framed as its cell, shaded lightly (its own shading would hide text in a dark theme). */
    static final class CellLine implements LineBackgroundSpan, LeadingMarginSpan, Bound {
        final Doc doc; final int flags, fill;
        CellLine(Doc doc, int flags, int fill) { this.doc = doc; this.flags = flags; this.fill = fill; }
        @Override public Doc doc() { return doc; }
        @Override public int getLeadingMargin(boolean first) { return Math.round(doc.em() * .5f); }
        @Override public void drawLeadingMargin(Canvas c, Paint p, int x, int dir, int top, int baseline, int bottom, CharSequence text, int start, int end, boolean first, Layout l) { }
        @Override public void drawBackground(Canvas c, Paint p, int left, int right, int top, int baseline, int bottom, CharSequence text, int start, int end, int n) {
            Spanned t = (Spanned) text; boolean first = start <= t.getSpanStart(this), last = end >= t.getSpanEnd(this);
            int color = p.getColor(); Paint.Style st = p.getStyle(); float w = p.getStrokeWidth();
            if (fill != 0) { p.setStyle(Paint.Style.FILL); p.setColor(fill & 0xFFFFFF | 0x50000000); c.drawRect(left, top, right, bottom, p); }
            p.setStyle(Paint.Style.STROKE); p.setColor(color & 0xFFFFFF | 0x66000000); float k = Math.max(1, doc.em() / 24); p.setStrokeWidth(k);
            c.drawLine(left + k / 2, top, left + k / 2, bottom, p); c.drawLine(right - k / 2, top, right - k / 2, bottom, p);
            if (first && (flags & 2) != 0) { p.setStrokeWidth((flags & 8) != 0 ? 3 * k : k); c.drawLine(left, top, right, top, p); p.setStrokeWidth(k); }
            if (last && (flags & 4) != 0) c.drawLine(left, bottom - k / 2, right, bottom - k / 2, p);
            p.setColor(color); p.setStyle(st); p.setStrokeWidth(w);
        }
    }
    static Object look(int kind, int v, int base) {
        switch (kind) {
            case Word.B: return v == 1 ? new Bold() : null;
            case Word.I: return v == 1 ? new Italic() : null;
            case Word.U: return v == 1 ? new Under() : null;
            case Word.COLOR: return v != 0 ? new Ink(v) : null;
            default: return v != base && v > 0 ? new Size(v, base) : null;
        }
    }
    static byte[] read(ZipFile z, String part) {
        try { ZipEntry e = part == null ? null : Docs.find(z, part); if (e == null || e.getSize() > 64L << 20) return null; try (java.io.InputStream in = z.getInputStream(e)) { return in.readAllBytes(); } }
        catch (java.io.IOException | OutOfMemoryError e) { return null; }
    }
    /** A Word document's lines for editing (w.lines()), looking as they do: its runs' and paragraphs' look, pictures and charts from z, table cells framed. */
    static SpannableStringBuilder word(Word w, ZipFile z, int screen) {
        Doc doc = new Doc(w.look.base / 2f); int base = w.look.base;
        SpannableStringBuilder t = new SpannableStringBuilder(w.lines());
        int[][] cells = w.cells(); long budget = 96L << 20; byte[] theme = null;
        Matcher th = Pattern.compile("<Relationship\\b[^>]*Type=\"[^\"]*/theme\"[^>]*>").matcher(w.rels);
        if (th.find()) theme = read(z, Docs.Look.part(String.valueOf(Docs.attr(th.group(), "Target"))));
        int at = 0, id = 0;
        for (int i = 0; i < w.text.length; i++) {
            String p = w.xml.substring(w.ps[i], w.pe[i]), line = w.text[i]; int n = line.length();
            int[][] f = w.looks(p);
            for (int j = 0; j < Word.KINDS; j++) for (int k = 0; k < n; ) {
                int e = k + 1; while (e < n && f[j][e] == f[j][k]) e++;
                Object s = look(j, f[j][k], base); if (s != null) t.setSpan(s, at + k, at + e, EI);
                k = e;
            }
            int end = Math.min(t.length(), at + n + 1); int[] pl = w.paraLook(p);
            if (end > at) {
                if (pl[0] != 0) t.setSpan(new AlignmentSpan.Standard(pl[0] == 1 ? Layout.Alignment.ALIGN_CENTER : Layout.Alignment.ALIGN_OPPOSITE), at, end, Spanned.SPAN_PARAGRAPH);
                if ((cells[0][i] & 1) != 0) t.setSpan(new CellLine(doc, cells[0][i], cells[1][i]), at, end, Spanned.SPAN_PARAGRAPH);
                else if (pl[1] > 0 || pl[2] != 0) t.setSpan(new Indent(doc, pl[1] / 20f, pl[2] / 20f), at, end, Spanned.SPAN_PARAGRAPH);
            }
            List<String> d = n > 0 && line.indexOf(Word.PIC) >= 0 ? w.drawings(i) : List.of(); int q = 0;
            String[] signs = w.signs(i);
            for (int k = 0; k < n; k++) if (signs != null && signs[k] != null) { Sign s = new Sign(signs[k]); if (line.charAt(k) == Word.PIC) { s.id = id++; q++; } t.setSpan(s, at + k, at + k + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE); }
            else if (line.charAt(k) == Word.PIC) {
                Docs.Pic pic = q < d.size() ? w.look.pic(d.get(q)) : null; q++;
                byte[] b = pic == null || budget <= 0 ? null : read(z, pic.part);
                Bitmap bm = b == null ? null : picture(pic, b, theme, screen);
                if (bm != null) budget -= bm.getAllocationByteCount();
                Drawn s = bm != null ? new Pic(doc, bm, pic.w, pic.h) : new Box(); s.id = id++;
                t.setSpan(s, at + k, at + k + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            at += n + 1;
        }
        return t;
    }
    /** What the editor's text t wants of each line of w's document, for Word.apply: each character's look, and the styles set here. */
    static Word.Fmt fmt(Spanned t, Word w) {
        String[] lines = t.toString().split("\n", -1); int base = w.look.base;
        int[][][] want = new int[lines.length][][]; String[] style = new String[lines.length];
        int at = 0;
        for (int i = 0; i < lines.length; i++) {
            int n = lines[i].length(); int[][] f = new int[Word.KINDS][n];
            Arrays.fill(f[Word.SIZE], base);
            for (Bold x : t.getSpans(at, at + n, Bold.class)) fill(f[Word.B], t, x, at, n, 1);
            for (Italic x : t.getSpans(at, at + n, Italic.class)) fill(f[Word.I], t, x, at, n, 1);
            for (Under x : t.getSpans(at, at + n, Under.class)) fill(f[Word.U], t, x, at, n, 1);
            for (Ink x : t.getSpans(at, at + n, Ink.class)) fill(f[Word.COLOR], t, x, at, n, x.color);
            for (Size x : t.getSpans(at, at + n, Size.class)) fill(f[Word.SIZE], t, x, at, n, x.sz);
            int keep = 0; for (int k = 0; k < n; k++) if (Word.kept(lines[i], k)) keep++;
            if (keep < n) { // characters the file can't hold are left out when it is saved (Word.clean): so are their looks
                int[][] g = new int[Word.KINDS][keep];
                for (int j = 0; j < Word.KINDS; j++) for (int k = 0, q = 0; k < n; k++) if (Word.kept(lines[i], k)) g[j][q++] = f[j][k];
                f = g;
            }
            want[i] = f;
            for (Para x : t.getSpans(at, at + n, Para.class)) if (t.getSpanStart(x) <= at && (t.getSpanEnd(x) > at || n == 0)) style[i] = x.id;
            at += n + 1;
        }
        Drawn[] drawn = drawn(t); int[] pics = new int[drawn.length];
        for (int k = 0; k < pics.length; k++) pics[k] = drawn[k] == null ? -1 : drawn[k].id;
        return new Word.Fmt() {
            @Override public int[] pics() { return pics; }
            @Override public int[][] want(int line) { return line < want.length ? want[line] : null; }
            @Override public String style(int line) { return line < style.length ? style[line] : null; }
        };
    }
    /** What is drawn for each picture (Word.PIC) of the editor's text, in order (null: nothing, as for one that came back with Undo). */
    static Drawn[] drawn(Spanned t) {
        ArrayList<Drawn> o = new ArrayList<>();
        for (int k = 0; k < t.length(); k++) if (t.charAt(k) == Word.PIC) { Drawn[] d = t.getSpans(k, k + 1, Drawn.class); o.add(d.length > 0 ? d[0] : null); }
        return o.toArray(new Drawn[0]);
    }
    /** The document was saved with these pictures (see drawn), and is now w: which of its pictures each is, for the next save. all: those of the editor's text now. */
    static void saved(Drawn[] these, Drawn[] all, Word w) {
        int n = 0; for (String s : w.text) for (int k = 0; k < s.length(); k++) if (s.charAt(k) == Word.PIC) n++;
        for (Drawn d : all) if (d != null) d.id = -1;
        if (n == these.length) for (int k = 0; k < n; k++) if (these[k] != null) these[k].id = k;
    }
    static void fill(int[] a, Spanned t, Object x, int at, int n, int v) {
        int s = Math.max(0, t.getSpanStart(x) - at), e = Math.min(n, t.getSpanEnd(x) - at);
        for (int k = s; k < e; k++) a[k] = v;
    }
    /** Spans of a kind on s..e of t taken off there (the parts outside stay). */
    static void cut(Spannable t, int s, int e, Class<?> kind, int base) {
        for (Object x : t.getSpans(s, e, kind)) {
            int a = t.getSpanStart(x), b = t.getSpanEnd(x), f = t.getSpanFlags(x);
            if (b <= s || a >= e) continue;
            t.removeSpan(x);
            if (a < s) t.setSpan(copy(x, base), a, s, f);
            if (b > e) t.setSpan(copy(x, base), e, b, f);
        }
    }
    static Object copy(Object x, int base) {
        if (x instanceof Bold) return new Bold();
        if (x instanceof Italic) return new Italic();
        if (x instanceof Under) return new Under();
        if (x instanceof Ink) return new Ink(((Ink) x).color);
        return new Size(((Size) x).sz, base);
    }
    /** Text a..b typed at the start of a line: the looks of the character after it start at a (they stop at the character's end else). */
    static void leading(Spannable t, int a, int b) {
        if (b >= t.length() || t.charAt(b) == '\n') return;
        for (Class<?> c : new Class<?>[]{Bold.class, Italic.class, Under.class, Ink.class, Size.class})
            for (Object x : t.getSpans(b, b + 1, c)) if (t.getSpanStart(x) == b) t.setSpan(x, a, t.getSpanEnd(x), t.getSpanFlags(x));
    }
    /** Bold, italic or underline (Word.B, I, U) on s..e of t: taken off if every character there has it, else put on. */
    static void toggle(Spannable t, int s, int e, int kind, int base) {
        if (e <= s) return;
        Class<?> c = kind == Word.B ? Bold.class : kind == Word.I ? Italic.class : Under.class;
        boolean[] on = new boolean[e - s];
        for (Object x : t.getSpans(s, e, c)) for (int k = Math.max(s, t.getSpanStart(x)); k < Math.min(e, t.getSpanEnd(x)); k++) on[k - s] = true;
        boolean all = true; for (int k = s; k < e; k++) if (!on[k - s] && t.charAt(k) != '\n') all = false;
        cut(t, s, e, c, base);
        if (!all) t.setSpan(look(kind, 1, base), s, e, EI);
    }
    /** A colour (0: automatic) on s..e of t. */
    static void color(Spannable t, int s, int e, int color, int base) { if (e <= s) return; cut(t, s, e, Ink.class, base); if (color != 0) t.setSpan(new Ink(color), s, e, EI); }
    /** A size (half-points) on s..e of t. */
    static void size(Spannable t, int s, int e, int sz, int base) { if (e <= s) return; cut(t, s, e, Size.class, base); if (sz != base) t.setSpan(new Size(sz, base), s, e, EI); }
    /**
     * The paragraph style named name (as Word.STYLES names it; null: the default) for the lines s..e touch. As in Word,
     * what a character had from the old style becomes what the new style gives, and what was set on it directly (an
     * italic word in a plain paragraph) stays. False if the document has no styles part to hold the style.
     */
    static boolean style(Spannable t, int s, int e, Word w, String name) {
        String id = name == null ? "" : w.styleId(name);
        if (id == null) return false;
        int base = w.look.base; int[] now = look(w.look.styled(2, id.isEmpty() ? null : id, null), base);
        String x = t.toString(); String[] lines = x.split("\n", -1);
        int first = 0, at = 0; while (first < lines.length - 1 && at + lines[first].length() < s) { at += lines[first].length() + 1; first++; }
        for (int i = first; i < lines.length; i++) {
            int a = at, b = at + lines[i].length(), n = b - a;
            if (i > first && (e > s ? a >= e : a > s)) break; // a selection ending where a line starts (its line break selected) leaves that line, as in Word
            String was = null; for (Para p : t.getSpans(a, b, Para.class)) { if (t.getSpanStart(p) <= a) was = p.id; t.removeSpan(p); }
            if (was == null) was = lines.length == w.text.length ? Word.styleOf(w.xml.substring(w.ps[i], w.pe[i])) : null; // its style in the file (the lines are the paragraphs while none was added or deleted)
            int[] old = look(w.look.styled(2, was == null || was.isEmpty() ? null : was, null), base);
            int end = Math.min(x.length(), b + 1);
            t.setSpan(new Para(id), a, end, end > a ? Spanned.SPAN_PARAGRAPH : Spanned.SPAN_INCLUSIVE_INCLUSIVE);
            if (n > 0) {
                int[][] f = new int[Word.KINDS][n]; java.util.Arrays.fill(f[Word.SIZE], base); // what each character looks like now
                for (Bold y : t.getSpans(a, b, Bold.class)) fill(f[Word.B], t, y, a, n, 1);
                for (Italic y : t.getSpans(a, b, Italic.class)) fill(f[Word.I], t, y, a, n, 1);
                for (Under y : t.getSpans(a, b, Under.class)) fill(f[Word.U], t, y, a, n, 1);
                for (Ink y : t.getSpans(a, b, Ink.class)) fill(f[Word.COLOR], t, y, a, n, y.color);
                for (Size y : t.getSpans(a, b, Size.class)) fill(f[Word.SIZE], t, y, a, n, y.sz);
                for (int j = 0; j < Word.KINDS; j++) for (int k = 0; k < n; k++) if (f[j][k] == old[j]) f[j][k] = now[j];
                for (Class<?> c : new Class<?>[]{Bold.class, Italic.class, Under.class, Ink.class, Size.class}) cut(t, a, b, c, base);
                for (int j = 0; j < Word.KINDS; j++) for (int k = 0; k < n; ) {
                    int q = k + 1; while (q < n && f[j][q] == f[j][k]) q++;
                    Object o = look(j, f[j][k], base); if (o != null) t.setSpan(o, a + k, a + q, EI);
                    k = q;
                }
            }
            at = b + 1;
        }
        return true;
    }
    /** A style's run properties as the editor's looks (Word.B...SIZE). */
    static int[] look(Map<String, String> m, int base) {
        return new int[]{"1".equals(m.get("b")) ? 1 : 0, "1".equals(m.get("i")) ? 1 : 0, "1".equals(m.get("u")) ? 1 : 0, Docs.Look.rgb(m.get("color")), Docs.toInt(m.get("sz"), base)};
    }
}
