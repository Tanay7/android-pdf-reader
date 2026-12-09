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
import android.text.Spanned;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.style.AlignmentSpan;
import android.text.style.CharacterStyle;
import android.text.style.LeadingMarginSpan;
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
                return new Pic(doc, bm, p.w, p.h);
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
        double[] v = {Color.red(c) / 255.0, Color.green(c) / 255.0, Color.blue(c) / 255.0};
        for (int i = 0; i < 3; i++) v[i] = v[i] <= .03928 ? v[i] / 12.92 : Math.pow((v[i] + .055) / 1.055, 2.4);
        return .2126 * v[0] + .7152 * v[1] + .0722 * v[2];
    }
    static double contrast(int a, int b) { double x = lum(a), y = lum(b); return (Math.max(x, y) + .05) / (Math.min(x, y) + .05); }
    /** Black or white, whichever reads better on bg. */
    static int on(int bg) { return contrast(0xFF000000, bg) >= contrast(0xFFFFFFFF, bg) ? 0xFF000000 : 0xFFFFFFFF; }

    /** A text colour, unless it can't be read on what it is drawn on (the shading under it, or the page: dark when the view's text is light). */
    static final class Ink extends CharacterStyle implements UpdateAppearance {
        final int color;
        Ink(int color) { this.color = color; }
        @Override public void updateDrawState(TextPaint tp) {
            int under = tp.bgColor != 0 ? tp.bgColor : lum(tp.getColor()) > .4 ? 0xFF121212 : 0xFFFFFFFF;
            if (contrast(color, under) >= 2.2) tp.setColor(color);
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
    static final class Pic extends ReplacementSpan implements Bound {
        final Doc doc; final Bitmap bm; final float w, h; final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG); int max;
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
                if (c.fill != 0 && contrast(tp.getColor(), c.fill) < 3) tp.setColor(on(c.fill));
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
}
