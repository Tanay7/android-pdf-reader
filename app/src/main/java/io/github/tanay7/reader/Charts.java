package io.github.tanay7.reader;

import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;

import org.w3c.dom.Element;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static io.github.tanay7.reader.Slides.at;
import static io.github.tanay7.reader.Slides.kid;
import static io.github.tanay7.reader.Slides.kids;
import static io.github.tanay7.reader.Slides.num;
import static io.github.tanay7.reader.Slides.path;

/**
 * Charts on slides (DrawingML charts, ECMA-376 Part 1, 21.2), drawn from the values saved with them: column and bar
 * charts (side by side, stacked, stacked to 100%), line, area, pie and doughnut, scatter, bubble and radar charts, as
 * many as share one plot; with the title, legend, axes (labels, titles, gridlines, tick marks), markers and data
 * labels. 3-D charts are drawn flat and stock charts as lines; surface charts are left out.
 */
final class Charts {
    private final Slides s; private final Slides.Part p;
    private final Element chart, plot, txPr, space;
    private final float base; private final int ink; private final boolean d1904; // whether its dates count from 1904 (old Excel for Mac)
    private final List<Group> groups = new ArrayList<>();
    private final Map<String, Axis> axes = new HashMap<>();
    private final List<Mark> marks = new ArrayList<>();

    /** Draws chart space (c:chartSpace) of slide part p into r. */
    static void draw(Slides s, Canvas c, RectF r, Element space, Slides.Part p) {
        if (space == null || kid(space, "chart") == null || !(r.width() >= 1 && r.height() >= 1)) return;
        new Charts(s, space, p).draw(c, r);
    }

    private Charts(Slides s, Element space, Slides.Part p) {
        this.s = s; this.p = p; this.space = space;
        chart = kid(space, "chart"); plot = kid(chart, "plotArea"); txPr = kid(space, "txPr"); d1904 = flag(space, "date1904", false);
        Element d = path(txPr, "p", "pPr", "defRPr");
        base = Math.max(1, num(at(d, "sz"), 1000) / 100f);
        Element f = Slides.fillOf(d);
        ink = f != null && f.getLocalName().equals("solidFill") ? s.color(f, p, 0, 0xFF000000) : s.scheme("tx1", p, 0);
        for (Element k : kids(plot)) if (k.getLocalName().endsWith("Ax")) { Axis a = new Axis(k); axes.put(a.id, a); }
        for (Axis a : axes.values()) a.other = axes.get(a.cross);
        for (Element k : kids(plot)) { String n = k.getLocalName(); if (n.endsWith("Chart") && !n.startsWith("surface")) groups.add(new Group(k)); }
    }

    // ---------- what the chart holds ----------
    /** A group of series drawn alike (c:barChart, c:lineChart...) and the two axes it is drawn against. */
    final class Group {
        final Element el; final String type, grouping; final boolean vary; final List<Ser> sers = new ArrayList<>();
        Axis x, y; // the category axis (a scatter or bubble chart's x value axis) and the value axis
        Group(Element el) {
            this.el = el;
            String n = el.getLocalName().replace("3D", "");
            type = n.equals("ofPieChart") ? "pieChart" : n.equals("stockChart") ? "lineChart" : n;
            grouping = val(el, "grouping", type.equals("barChart") ? "clustered" : "standard");
            for (Element k : kids(el)) if (k.getLocalName().equals("ser")) sers.add(new Ser(k));
            sers.sort((a, b) -> Integer.compare(a.order, b.order));
            vary = flag(el, "varyColors", false) && (round() || sers.size() == 1);
            List<Axis> ids = new ArrayList<>();
            for (Element k : kids(el)) if (k.getLocalName().equals("axId") && axes.get(at(k, "val")) != null) ids.add(axes.get(at(k, "val")));
            if (ids.size() >= 2) { x = ids.get(0); y = ids.get(1); }
        }
        boolean round() { return type.equals("pieChart") || type.equals("doughnutChart"); }
        boolean stacked() { return (grouping.equals("stacked") || grouping.equals("percentStacked")) && !xy(); }
        boolean percent() { return grouping.equals("percentStacked") && !xy(); }
        boolean xy() { return type.equals("scatterChart") || type.equals("bubbleChart"); }
        boolean axial() { return !round() && !type.equals("radarChart") && x != null && y != null; }
        int n() { int n = 0; for (Ser r : sers) n = Math.max(n, r.v.length); return n; }
    }

    /** A data series: name, category labels (x values), values, bubble sizes, point looks (c:dPt). */
    final class Ser {
        final Element el, pr; final int idx, order; String name, fmt, catFmt; boolean catNum; String[] cats; double[] v, x, size;
        final Map<Integer, Element> pts = new HashMap<>();
        Ser(Element e) {
            el = e; pr = kid(e, "spPr");
            idx = (int) num(val(e, "idx", null), 0); order = (int) num(val(e, "order", null), idx);
            Element tx = kid(e, "tx");
            if (tx != null) { Element v0 = kid(tx, "v"); String[] t = texts(cache(tx)); name = v0 != null ? Slides.text(v0) : t != null && t.length > 0 ? t[0] : null; }
            Element cat = kid(e, "cat") != null ? kid(e, "cat") : kid(e, "xVal"), cc = cache(cat);
            cats = texts(cc); catNum = cc != null && (cc.getLocalName().equals("numCache") || cc.getLocalName().equals("numLit")); catFmt = cc == null ? null : Slides.text(kid(cc, "formatCode"));
            Element vc = cache(kid(e, "val") != null ? kid(e, "val") : kid(e, "yVal"));
            String[] t = texts(vc); v = t == null ? new double[0] : numbers(t); fmt = vc == null ? null : Slides.text(kid(vc, "formatCode"));
            if (kid(e, "xVal") != null && cats != null) { x = numbers(cats); boolean any = false; for (double d : x) any |= !Double.isNaN(d); if (!any) x = null; }
            Element bs = kid(e, "bubbleSize"); if (bs != null) { String[] b = texts(cache(bs)); size = b == null ? null : numbers(b); }
            for (Element k : kids(e)) if (k.getLocalName().equals("dPt")) pts.put((int) num(val(k, "idx", null), -1), k);
        }
        String label() { return name != null ? name : "Series" + (idx + 1); }
        double x(int k) { return x != null ? (k < x.length ? x[k] : Double.NaN) : k + 1; }
    }

    /** An axis: where it is, its categories or its bounds and unit, how its labels are written. */
    final class Axis {
        final Element el; final String id, cross, pos; final boolean cat, del, rev, horiz;
        Axis other; boolean used, between = true, log, fixedLo, fixedHi, fixedUnit; double lo = 0, hi = 1, unit = 1, logBase = 10, rawLo, rawHi;
        int n, skip = 1; String[] labels = new String[0]; String code; float band, wrap;
        Axis(Element e) {
            el = e; id = val(e, "axId", ""); cross = val(e, "crossAx", "");
            cat = !e.getLocalName().equals("valAx"); del = flag(e, "delete", false);
            pos = val(e, "axPos", "b"); horiz = pos.equals("b") || pos.equals("t");
            Element sc = kid(e, "scaling");
            rev = "maxMin".equals(val(sc, "orientation", "minMax"));
            Element lb = kid(sc, "logBase");
            if (lb != null && !cat) { log = true; logBase = Math.max(2, Math.min(1000, num(at(lb, "val"), 10))); }
        }
        /** Where value v is along the axis: 0 at its start, 1 at its end. */
        double t(double v) {
            if (log) return v > 0 ? (Math.log(v) - Math.log(lo)) / (Math.log(hi) - Math.log(lo)) : Double.NaN;
            return hi > lo ? (v - lo) / (hi - lo) : .5;
        }
        /** Where category k is along the axis (between tick marks, or on them). */
        double slot(double k) { return between ? (k + .5) / Math.max(1, n) : n > 1 ? k / (n - 1) : .5; }
        /** Point t along this axis in plot r: an x for an axis across, a y for one up the side (which starts at the bottom). */
        float px(RectF r, double t) { if (rev) t = 1 - t; return horiz ? r.left + (float) t * r.width() : r.bottom - (float) t * r.height(); }
        boolean shown() { return used && !del; }
        boolean labelled() { return shown() && !"none".equals(val(el, "tickLblPos", "nextTo")); }
        /** The values (a value axis) or categories (0..n-1) its labels are at. */
        double[] ticks() {
            if (cat) { double[] t = new double[n]; for (int k = 0; k < n; k++) t[k] = k; return t; }
            ArrayList<Double> l = new ArrayList<>();
            if (log) for (double v = lo; v <= hi * 1.0000001 && l.size() < 400; v *= logBase) l.add(v);
            else { long m = Math.min(400, Math.round(Math.floor((hi - lo) / unit + 1e-9))); for (long i = 0; i <= m; i++) l.add(lo + i * unit); }
            double[] t = new double[l.size()]; for (int i = 0; i < t.length; i++) t[i] = l.get(i); return t;
        }
        String text(double v) { return cat ? (v >= 0 && v < labels.length ? labels[(int) v] : "") : number(v, code, d1904); }
        double tickT(double v) { return cat ? slot(v) : t(v); }
    }

    /** A point drawn, for its data label: the bar, or the point (area: its band's middle; pie: angle and radii). */
    static final class Mark { Group g; Ser r; int k; double v, pct; RectF box; float x, y, ang, r0, r1; boolean across; }

    // ---------- drawing ----------
    private void draw(Canvas c, RectF r) {
        c.save(); c.clipRect(r);
        Element sp = kid(space, "spPr");
        Path box = new Path(); box.addRect(r, Path.Direction.CW);
        Element f = Slides.fillOf(sp); if (f != null) s.fill(c, box, r, f, p, 0);
        float pad = Math.min(7, Math.min(r.width(), r.height()) / 10);
        RectF in = new RectF(r.left + pad, r.top + pad, r.right - pad, r.bottom - pad);
        title(c, r, in);
        legend(c, r, in);
        RectF manual = manual(kid(plot, "layout"), r), outer = in;
        if (manual != null && (Float.isNaN(manual.right) || Float.isNaN(manual.bottom) || manual.width() < 4 || manual.height() < 4)) manual = null;
        boolean inner = manual != null && "inner".equals(val(path(plot, "layout", "manualLayout"), "layoutTarget", "outer"));
        if (manual != null && !inner) outer = manual;
        Group first = groups.isEmpty() ? null : groups.get(0);
        if (first != null && first.round()) pie(c, first, manual != null ? manual : outer);
        else if (first != null && first.type.equals("radarChart")) radar(c, first, manual != null ? manual : outer);
        else axial(c, outer, inner ? manual : null);
        Element ln = kid(sp, "ln");
        if (ln != null) s.line(c, box, ln, null, p, 0, null);
        c.restore();
    }

    /** A manual layout's rectangle in chart area r (x and y from its edges, w and h as parts of it), or null. */
    static RectF manual(Element layout, RectF r) {
        Element m = kid(layout, "manualLayout");
        if (m == null || !"edge".equals(val(m, "xMode", "factor")) || !"edge".equals(val(m, "yMode", "factor"))) return null;
        String x = val(m, "x", null), y = val(m, "y", null), w = val(m, "w", null), h = val(m, "h", null);
        if (x == null || y == null) return null;
        float l = r.left + num(x, 0) * r.width(), t = r.top + num(y, 0) * r.height();
        float rr = w == null ? Float.NaN : "edge".equals(val(m, "wMode", "factor")) ? r.left + num(w, 0) * r.width() : l + num(w, 0) * r.width();
        float b = h == null ? Float.NaN : "edge".equals(val(m, "hMode", "factor")) ? r.top + num(h, 0) * r.height() : t + num(h, 0) * r.height();
        return new RectF(l, t, rr, b);
    }

    // ---------- title and legend ----------
    private void title(Canvas c, RectF r, RectF in) {
        Element t = kid(chart, "title");
        String text;
        int count = 0; Ser only = null; for (Group g : groups) for (Ser x : g.sers) { count++; only = x; }
        if (t == null) { if (count != 1 || flag(chart, "autoTitleDeleted", false) || only.name == null) return; text = only.name; }
        else text = titleText(t, count == 1 && only.name != null ? only.name : "Chart Title");
        if (text == null || text.trim().isEmpty()) return;
        Look k = look(base * 1.2f, true, path(t, "tx", "rich"), kid(t, "txPr"));
        Text x = new Text(text, k, in.width(), Layout.Alignment.ALIGN_CENTER);
        RectF m = manual(kid(t, "layout"), r);
        if (m != null) x.draw(c, m.left, m.top);
        else { x.draw(c, in.centerX() - x.bw / 2, in.top); if (!flag(t, "overlay", false)) in.top += x.h + base * .5f; }
    }
    /** A title's text: its own, else the text given (the series' name, "Chart Title", "Axis Title"). */
    static String titleText(Element t, String auto) {
        Element rich = path(t, "tx", "rich");
        if (rich != null) return Slides.paras(rich);
        Element ref = kid(t, "tx");
        String[] v = texts(cache(ref));
        return v != null && v.length > 0 && v[0] != null ? v[0] : auto;
    }

    /** A legend entry: a series, or a point of a chart coloured point by point. */
    static final class Entry { String text; Group g; Ser r; int k = -1; }

    private void legend(Canvas c, RectF r, RectF in) {
        Element lg = kid(chart, "legend");
        if (lg == null || groups.isEmpty()) return;
        List<Entry> es = new ArrayList<>();
        Group g0 = groups.get(0);
        if (groups.size() == 1 && g0.vary && !g0.sers.isEmpty()) {
            Ser r0 = g0.sers.get(0);
            for (int k = 0; k < r0.v.length; k++) { Entry e = new Entry(); e.g = g0; e.r = r0; e.k = k; e.text = r0.cats != null && k < r0.cats.length && r0.cats[k] != null ? catText(r0, k) : String.valueOf(k + 1); es.add(e); }
        } else for (Group g : groups) for (Ser x : g.sers) { Entry e = new Entry(); e.g = g; e.r = x; e.text = x.label(); es.add(e); }
        for (Element le : kids(lg)) if (le.getLocalName().equals("legendEntry") && flag(le, "delete", false)) {
            int i = (int) num(val(le, "idx", null), -1);
            es.removeIf(e -> (e.k >= 0 ? e.k : e.r.idx) == i);
        }
        if (es.isEmpty()) return;
        String pos = val(lg, "legendPos", "r");
        Look k = look(base, false, kid(lg, "txPr"));
        float sz = k.size, key = sz * .7f, gap = sz * .4f, lh = sz * 1.3f;
        List<Text> ts = new ArrayList<>(); float maxW = 0;
        for (Entry e : es) { Text t = new Text(e.text, k, 0, Layout.Alignment.ALIGN_NORMAL); ts.add(t); maxW = Math.max(maxW, t.w); }
        float keyW = line(es.get(0).g) ? sz * 1.6f : key;
        boolean across = pos.equals("t") || pos.equals("b");
        RectF m = manual(kid(lg, "layout"), r);
        // place the entries: in rows across (top, bottom) or one under another (left, right)
        float[] ex = new float[es.size()], ey = new float[es.size()]; float w, h;
        if (across) {
            float avail = (m != null && !Float.isNaN(m.width()) ? m.width() : in.width()), x = 0, y = 0, rowW = 0; w = 0;
            List<Integer> rowStart = new ArrayList<>(); rowStart.add(0); List<Float> rowWidths = new ArrayList<>();
            for (int i = 0; i < es.size(); i++) {
                float ew = keyW + gap + ts.get(i).w;
                if (x > 0 && x + ew > avail) { rowWidths.add(rowW); rowStart.add(i); x = 0; y += lh; }
                ex[i] = x; ey[i] = y; x += ew + sz; rowW = x - sz; w = Math.max(w, rowW);
            }
            rowWidths.add(rowW);
            h = y + lh;
            for (int rI = 0; rI < rowStart.size(); rI++) { // each row centred
                int end = rI + 1 < rowStart.size() ? rowStart.get(rI + 1) : es.size();
                for (int i = rowStart.get(rI); i < end; i++) ex[i] += (w - rowWidths.get(rI)) / 2;
            }
        } else {
            w = keyW + gap + maxW; h = es.size() * lh;
            for (int i = 0; i < es.size(); i++) ey[i] = i * lh;
        }
        float left, top;
        boolean overlay = flag(lg, "overlay", false);
        if (m != null) { left = m.left; top = m.top; if (!Float.isNaN(m.width())) left += Math.max(0, (m.width() - w) / 2); if (!Float.isNaN(m.height())) top += Math.max(0, (m.height() - h) / 2); }
        else switch (pos) {
            case "b": left = in.centerX() - w / 2; top = in.bottom - h; if (!overlay) in.bottom = top - sz * .5f; break;
            case "t": left = in.centerX() - w / 2; top = in.top; if (!overlay) in.top += h + sz * .5f; break;
            case "l": left = in.left; top = in.centerY() - h / 2; if (!overlay) in.left += w + sz; break;
            case "tr": left = in.right - w; top = in.top; if (!overlay) in.right = left - sz; break;
            default: left = in.right - w; top = in.centerY() - h / 2; if (!overlay) in.right = left - sz;
        }
        Element lsp = kid(lg, "spPr");
        RectF frame = new RectF(left - gap, top - gap / 2, left + w + gap, top + h + gap / 2);
        Path fp = new Path(); fp.addRect(frame, Path.Direction.CW);
        Element lf = Slides.fillOf(lsp); if (lf != null) s.fill(c, fp, frame, lf, p, 0);
        if (kid(lsp, "ln") != null) s.line(c, fp, kid(lsp, "ln"), null, p, 0, null);
        for (int i = 0; i < es.size(); i++) {
            Entry e = es.get(i); float x = left + ex[i], y = top + ey[i], cy = y + lh / 2;
            key(c, e, x, cy, keyW, key);
            ts.get(i).draw(c, x + keyW + gap, cy - ts.get(i).h / 2);
        }
    }
    static boolean line(Group g) {
        return g.type.equals("lineChart") || g.type.equals("scatterChart") || g.type.equals("radarChart") && !"filled".equals(val(g.el, "radarStyle", "standard"));
    }
    /** An entry's key: a square of its fill, or a stretch of its line with its marker. */
    private void key(Canvas c, Entry e, float x, float cy, float w, float sq) {
        if (line(e.g) && e.k < 0) {
            Paint pen = pen(e.r, e.k, 2.25f);
            if (pen != null && lineShown(e.g, e.r)) { pen.setStrokeWidth(Math.min(pen.getStrokeWidth(), sq / 2)); c.drawLine(x, cy, x + w, cy, pen); }
            String sym = symbol(e.g, e.r);
            if (sym != null) marker(c, e.g, e.r, -1, sym, x + w / 2, cy, Math.min(markerSize(e.r), sq));
            return;
        }
        RectF b = new RectF(x, cy - sq / 2, x + sq, cy + sq / 2);
        Path q = new Path(); q.addRect(b, Path.Direction.CW);
        paint(c, q, b, e.g, e.r, e.k);
    }

    // ---------- axes ----------
    /** Categories, bounds and units of the axes the groups use, as Excel picks them. */
    private void scales() {
        for (Group g : groups) if (g.axial()) g.x.used = g.y.used = true;
        for (Axis a : axes.values()) if (a.cat && a.other != null) a.between = !"midCat".equals(val(a.other.el, "crossBetween", "between"));
        for (Axis a : axes.values()) if (a.used) { if (a.cat) categories(a); else values(a); }
    }
    private void categories(Axis a) {
        int n = 0; Ser src = null;
        for (Group g : groups) if (g.x == a) { n = Math.max(n, g.n()); for (Ser r : g.sers) if (src == null && r.cats != null) src = r; }
        a.n = n; a.labels = new String[n];
        for (int k = 0; k < n; k++) a.labels[k] = src != null && k < src.cats.length && src.cats[k] != null ? catText(src, k) : String.valueOf(k + 1);
    }
    /** Category k of series r as text: numbers and dates in their format. */
    String catText(Ser r, int k) {
        String t = r.cats[k];
        if (!r.catNum) return t;
        double v = parse(t);
        return Double.isNaN(v) ? t : number(v, r.catFmt, d1904);
    }
    private void values(Axis a) {
        double min = Double.POSITIVE_INFINITY, max = Double.NEGATIVE_INFINITY; boolean pct = false; String code = null;
        for (Group g : groups) {
            if (g.round() || g.x == null || g.y == null) continue;
            if (g.y == a) {
                if (g.stacked()) {
                    for (int k = 0; k < g.n(); k++) {
                        double pos = 0, neg = 0, tot = 0;
                        for (Ser r : g.sers) { double v = k < r.v.length ? r.v[k] : Double.NaN; if (Double.isNaN(v)) continue; if (v > 0) pos += v; else neg += v; tot += Math.abs(v); }
                        if (g.percent() && tot > 0) { pos /= tot; neg /= tot; }
                        min = Math.min(min, neg); max = Math.max(max, pos);
                    }
                    pct |= g.percent();
                } else for (Ser r : g.sers) for (double v : r.v) if (!Double.isNaN(v) && (!a.log || v > 0)) { min = Math.min(min, v); max = Math.max(max, v); }
                for (Ser r : g.sers) if (code == null) code = r.fmt;
            }
            if (g.x == a && g.xy()) for (Ser r : g.sers) {
                for (int k = 0; k < r.v.length; k++) { double v = r.x(k); if (!Double.isNaN(v) && (!a.log || v > 0)) { min = Math.min(min, v); max = Math.max(max, v); } }
                if (code == null && r.x != null) code = r.catFmt;
            }
        }
        if (min > max) { min = 0; max = 1; }
        Element nf = kid(a.el, "numFmt");
        a.code = nf != null && !"1".equals(at(nf, "sourceLinked")) && at(nf, "formatCode") != null ? at(nf, "formatCode") : pct ? "0%" : code;
        Element sc = kid(a.el, "scaling");
        Double fMin = fixed(kid(sc, "min")), fMax = fixed(kid(sc, "max")), fUnit = fixed(kid(a.el, "majorUnit"));
        if (a.log) {
            double b = a.logBase;
            a.lo = fMin != null && fMin > 0 ? fMin : Math.pow(b, Math.floor(Math.log(min > 0 ? min : 1) / Math.log(b) + 1e-9));
            a.hi = fMax != null && fMax > a.lo ? fMax : Math.pow(b, Math.ceil(Math.log(Math.max(max, a.lo)) / Math.log(b) - 1e-9));
            if (a.hi <= a.lo) a.hi = a.lo * b;
            return;
        }
        double[] r = pct ? new double[]{min < 0 ? -1 : 0, max > 0 ? 1 : 0, min < 0 && max > 0 ? .2 : .1, min < 0 ? -1 : 0, max > 0 ? 1 : 0} : auto(min, max);
        a.lo = fMin != null ? fMin : r[0]; a.hi = fMax != null ? fMax : r[1]; a.unit = fUnit != null && fUnit > 0 ? fUnit : r[2];
        a.rawLo = r[3]; a.rawHi = r[4]; a.fixedLo = fMin != null; a.fixedHi = fMax != null; a.fixedUnit = fUnit != null && fUnit > 0;
        if (fMin != null || fMax != null) { // a fixed end: the other and the unit as Excel would pick them for that span
            if (fUnit == null) a.unit = nice((a.hi - a.lo) / 5);
            if (fMin == null) a.lo = Math.min(a.lo, Math.floor(min / a.unit) * a.unit);
            if (fMax == null) a.hi = Math.max(a.hi, Math.ceil(max / a.unit) * a.unit);
        }
        if (!(a.hi > a.lo)) a.hi = a.lo + (a.unit > 0 ? a.unit : 1);
        if (!(a.unit > 0) || (a.hi - a.lo) / a.unit > 400) a.unit = nice((a.hi - a.lo) / 5);
    }
    static Double fixed(Element e) { String v = at(e, "val"); if (v == null) return null; double d = parse(v); return Double.isNaN(d) ? null : d; }
    /**
     * Bounds and major unit for data from min to max, as Excel picks them: from zero when all the data is on one side
     * of it (unless it is bunched far from zero), a twentieth of the span past the data, a unit of 1, 2 or 5 times a
     * power of ten giving about five steps.
     */
    static double[] auto(double min, double max) {
        if (max == min) { if (max == 0) max = 1; else if (max > 0) min = 0; else max = 0; }
        double lo, hi;
        if (min >= 0) lo = (max - min) / max >= 1 / 6.0 ? 0 : min - (max - min) / 2; else lo = min - (max - Math.min(min, 0)) * .05;
        if (max <= 0) hi = (min - max) / min >= 1 / 6.0 ? 0 : max + (max - min) / 2; else hi = max + (max - Math.max(lo, Math.min(min, 0))) * .05;
        if (min < 0 && max > 0) lo = min - (max - min) * .05;
        double unit = nice((hi - lo) / 5);
        return new double[]{Math.floor(lo / unit + 1e-9) * unit, Math.ceil(hi / unit - 1e-9) * unit, unit, lo, hi};
    }
    /** The next unit up: 1, 2, 5, 10 times a power of ten. */
    static double next(double u) { double e = Math.pow(10, Math.floor(Math.log10(u) + 1e-9)), m = u / e; return (m < 1.5 ? 2 : m < 3.5 ? 5 : 10) * e; }
    /** Fewer steps on a short axis, as Excel takes: the unit goes up (1, 2, 5, 10...) until the labels have room. */
    private void fit(Axis a, RectF in) {
        if (a.cat || a.log || a.fixedUnit || !a.used) return;
        Look k = look(base, false, kid(a.el, "txPr"));
        float len = a.horiz ? in.width() : in.height();
        for (int guard = 0; guard < 16; guard++) {
            double[] ts = a.ticks();
            float need = k.size * 1.4f;
            if (a.horiz) { float w = 0; for (double v : ts) w = Math.max(w, new Text(a.text(v), k, 0, Layout.Alignment.ALIGN_NORMAL).w); need = w + k.size * .8f; }
            if (ts.length <= 2 || (ts.length - 1) * need <= len) return;
            a.unit = next(a.unit);
            if (!a.fixedLo) a.lo = Math.floor(a.rawLo / a.unit + 1e-9) * a.unit;
            if (!a.fixedHi) a.hi = Math.ceil(a.rawHi / a.unit - 1e-9) * a.unit;
            if (!(a.hi > a.lo)) a.hi = a.lo + a.unit;
        }
    }
    /** 1, 2 or 5 times a power of ten, the nearest to x. */
    static double nice(double x) {
        if (!(x > 0) || Double.isInfinite(x)) return 1;
        double e = Math.pow(10, Math.floor(Math.log10(x))), best = e;
        for (double m : new double[]{2, 5, 10}) if (Math.abs(m * e - x) < Math.abs(best - x)) best = m * e;
        return best;
    }
    /** Where along its perpendicular axis a's line is, 0 to 1. */
    double crossT(Axis a) {
        Axis o = a.other;
        if (o == null || !o.used) return a.pos.equals("r") || a.pos.equals("t") ? 1 : 0;
        String cr = val(a.el, "crosses", "autoZero"); Element ca = kid(a.el, "crossesAt");
        if (o.cat) {
            if (ca != null) return Math.max(0, Math.min(1, o.slot(num(at(ca, "val"), 1) - 1) - (o.between ? .5 / Math.max(1, o.n) : 0)));
            return cr.equals("max") ? 1 : 0;
        }
        double v = ca != null ? num(at(ca, "val"), 0) : cr.equals("max") ? o.hi : cr.equals("min") ? o.lo : o.log ? o.lo : o.lo <= 0 && 0 <= o.hi ? 0 : o.lo > 0 ? o.lo : o.hi;
        double t = o.t(v);
        return Double.isNaN(t) ? 0 : Math.max(0, Math.min(1, t));
    }

    /** The room an axis's labels and title take beside the plot; sets how its labels are fitted. */
    private float band(Axis a, RectF in) {
        if (!a.shown()) return 0;
        float room = "out".equals(val(a.el, "majorTickMark", "out")) || "cross".equals(val(a.el, "majorTickMark", "out")) ? 3 : 0;
        if (a.labelled()) {
            Look k = look(base, false, kid(a.el, "txPr"));
            double[] ts = a.ticks(); float maxW = 0, lh = k.size * 1.2f;
            if (ts.length > 200) ts = java.util.Arrays.stream(ts).boxed().sorted(java.util.Comparator.comparingInt((Double v) -> -a.text(v).length())).limit(200).mapToDouble(v -> v).toArray(); // the longest are the ones that count
            for (double v : ts) maxW = Math.max(maxW, new Text(a.text(v), k, 0, Layout.Alignment.ALIGN_NORMAL).w);
            if (a.horiz && k.rot != 0) {
                double rad = Math.toRadians(Math.abs(k.rot));
                room += (float) (maxW * Math.sin(rad) + lh * Math.cos(rad)) + 2;
            } else if (a.horiz) {
                float slot = (a.cat ? in.width() / Math.max(1, a.between ? a.n : a.n - 1) : in.width() / Math.max(1, a.ticks().length)) * .95f;
                float h = lh;
                if (a.cat && maxW > slot && a.n > 0) {
                    float tall = 0; for (double v : ts) tall = Math.max(tall, new Text(a.text(v), k, slot, Layout.Alignment.ALIGN_CENTER).h);
                    if (tall <= lh * 3.1f) { a.wrap = slot; h = tall; } else a.skip = (int) Math.ceil(maxW / Math.max(1, slot));
                }
                room += h + 2;
            } else {
                float cap = in.width() * .4f;
                if (maxW > cap) a.wrap = cap;
                room += Math.min(maxW, cap) + 4;
            }
        }
        Element t = kid(a.el, "title");
        if (t != null) room += look(base, true, path(t, "tx", "rich"), kid(t, "txPr")).size * 1.4f + 2;
        return a.band = room;
    }

    private void axial(Canvas c, RectF outer, RectF manual) {
        scales();
        List<Axis> used = new ArrayList<>(); for (Axis a : axes.values()) if (a.used) used.add(a);
        if (used.isEmpty()) return;
        RectF in = manual != null ? new RectF(manual) : new RectF(outer);
        for (Axis a : used) if (!a.horiz) { float w = band(a, in); if (manual == null) { if (a.pos.equals("r")) in.right -= w; else in.left += w; } }
        for (Axis a : used) if (a.horiz) { float h = band(a, in); if (manual == null) { if (a.pos.equals("t")) in.top += h; else in.bottom -= h; } }
        for (Axis a : used) fit(a, in);
        if (manual == null) { // room for the labels at the ends of axes across (and above the top one)
            for (Axis a : used) {
                if (!a.horiz || !a.labelled() || a.cat && a.between || a.n == 0 && a.cat) continue;
                Look k = look(base, false, kid(a.el, "txPr"));
                double[] ts = a.ticks();
                if (ts.length == 0) continue;
                float w0 = new Text(a.text(ts[0]), k, 0, Layout.Alignment.ALIGN_NORMAL).w / 2, w1 = new Text(a.text(ts[ts.length - 1]), k, 0, Layout.Alignment.ALIGN_NORMAL).w / 2;
                if (a.rev) { float t = w0; w0 = w1; w1 = t; }
                in.left = Math.max(in.left, outer.left + w0); in.right = Math.min(in.right, outer.right - w1);
            }
            for (Axis a : used) if (!a.horiz && a.labelled()) { in.top = Math.max(in.top, outer.top + look(base, false, kid(a.el, "txPr")).size * .6f); break; }
        }
        if (in.width() < 4 || in.height() < 4) return;
        Element psp = kid(plot, "spPr");
        Path pb = new Path(); pb.addRect(in, Path.Direction.CW);
        Element pf = Slides.fillOf(psp); if (pf != null) s.fill(c, pb, in, pf, p, 0);
        for (Axis a : used) { grid(c, a, in, "minorGridlines"); grid(c, a, in, "majorGridlines"); }
        for (int layer = 0; layer < 3; layer++) for (Group g : groups) {
            if (!g.axial()) continue;
            String t = g.type;
            int l = t.equals("areaChart") ? 0 : t.equals("barChart") || t.equals("bubbleChart") ? 1 : 2;
            if (l != layer) continue;
            c.save();
            if (layer < 2) c.clipRect(in); else c.clipRect(in.left - 12, in.top - 12, in.right + 12, in.bottom + 12);
            switch (t) {
                case "areaChart": areas(c, g, in); break;
                case "barChart": bars(c, g, in); break;
                case "bubbleChart": bubbles(c, g, in); break;
                case "scatterChart": scatter(c, g, in); break;
                default: lines(c, g, in);
            }
            c.restore();
        }
        if (kid(psp, "ln") != null) s.line(c, pb, kid(psp, "ln"), null, p, 0, null);
        for (Axis a : used) axis(c, a, in);
        labels(c);
    }

    private void grid(Canvas c, Axis a, RectF in, String which) {
        Element gl = kid(a.el, which);
        if (gl == null) return;
        Paint pt = pen(path(gl, "spPr", "ln"), which.startsWith("major") ? 0xFFB3B3B3 : 0xFFD9D9D9, .75f);
        if (pt == null) return;
        List<Double> ts = new ArrayList<>();
        if (a.cat) { int m = a.between ? a.n : a.n - 1; for (int k = 0; k <= m; k++) ts.add(a.between ? (double) k / Math.max(1, a.n) : a.slot(k)); }
        else if (which.startsWith("major")) for (double v : a.ticks()) ts.add(a.t(v));
        else if (!a.log) { Double mu = fixed(kid(a.el, "minorUnit")); double u = mu != null && mu > 0 ? mu : a.unit / 5; long m = Math.min(2000, Math.round((a.hi - a.lo) / u)); for (long i = 0; i <= m; i++) ts.add(a.t(a.lo + i * u)); }
        for (double t : ts) {
            if (Double.isNaN(t)) continue;
            float v = a.px(in, t);
            if (a.horiz) c.drawLine(v, in.top, v, in.bottom, pt); else c.drawLine(in.left, v, in.right, v, pt);
        }
    }

    private void axis(Canvas c, Axis a, RectF in) {
        if (!a.shown()) return;
        Axis o = a.other;
        float at = o != null && o.used ? o.px(in, crossT(a)) : a.horiz ? (a.pos.equals("t") ? in.top : in.bottom) : (a.pos.equals("r") ? in.right : in.left);
        Element sp = kid(a.el, "spPr");
        Paint pt = pen(kid(sp, "ln"), 0xFF868686, .75f);
        if (sp != null && kid(sp, "ln") == null) pt = null;
        if (pt != null) { if (a.horiz) c.drawLine(in.left, at, in.right, at, pt); else c.drawLine(at, in.top, at, in.bottom, pt); }
        // which way is out: below an axis at the bottom, left of one at the left
        String lp = val(a.el, "tickLblPos", "nextTo");
        boolean outHigh = a.pos.equals("t") || a.pos.equals("r");
        float lineAt = at;
        if (lp.equals("low") || lp.equals("high")) {
            boolean high = lp.equals("high") != (o != null && o.rev);
            lineAt = a.horiz ? (high ? in.top : in.bottom) : (high ? in.right : in.left);
            outHigh = lp.equals("high");
        }
        float sign = a.horiz ? (outHigh ? -1 : 1) : (outHigh ? 1 : -1);
        String mt = val(a.el, "majorTickMark", "out");
        double[] ts = a.ticks();
        if (pt != null && !mt.equals("none")) {
            float t0 = mt.equals("in") ? 0 : 3 * sign, t1 = mt.equals("out") ? 0 : -3 * sign;
            List<Double> tk = new ArrayList<>();
            if (a.cat) { int m = a.between ? a.n : a.n - 1; for (int k = 0; k <= m; k++) tk.add(a.between ? (double) k / Math.max(1, a.n) : a.slot(k)); }
            else for (double v : ts) tk.add(a.t(v));
            for (double t : tk) {
                if (Double.isNaN(t)) continue;
                float v = a.px(in, t);
                if (a.horiz) c.drawLine(v, at + t1, v, at + t0, pt); else c.drawLine(at + t1, v, at + t0, v, pt);
            }
        }
        float off = (mt.equals("out") || mt.equals("cross") ? 3 : 0) + 2;
        float edge = lineAt;
        if (a.labelled()) {
            Look k = look(base, false, kid(a.el, "txPr"));
            float rot = k.rot;
            float far = 0;
            for (int i = 0; i < ts.length; i += Math.max(1, a.skip)) {
                double t = a.tickT(ts[i]);
                if (Double.isNaN(t) || t < -1e-6 || t > 1 + 1e-6) continue;
                float v = a.px(in, t);
                String str = a.text(ts[i]);
                if (a.horiz && rot != 0) { // turned: its end at the axis
                    Text x = new Text(str, k, 0, Layout.Alignment.ALIGN_NORMAL);
                    float ay = outHigh ? lineAt - off : lineAt + off;
                    c.save(); c.rotate(rot, v, ay);
                    x.draw(c, (rot < 0) != outHigh ? v - x.bw : v, ay - x.h / 2);
                    c.restore();
                    double rad = Math.toRadians(Math.abs(rot));
                    far = Math.max(far, (float) (x.w * Math.sin(rad) + x.h * Math.cos(rad)));
                } else if (a.horiz) {
                    Text x = new Text(str, k, a.wrap, Layout.Alignment.ALIGN_CENTER);
                    x.draw(c, v - x.bw / 2, outHigh ? lineAt - off - x.h : lineAt + off);
                    far = Math.max(far, x.h);
                } else {
                    Text x = new Text(str, k, a.wrap, outHigh ? Layout.Alignment.ALIGN_NORMAL : Layout.Alignment.ALIGN_OPPOSITE);
                    float xx = outHigh ? lineAt + off : lineAt - off - x.bw;
                    x.draw(c, xx, v - x.h / 2);
                    far = Math.max(far, x.w);
                }
            }
            edge = a.horiz ? (outHigh ? lineAt - off - far : lineAt + off + far) : (outHigh ? lineAt + off + far : lineAt - off - far);
        }
        Element t = kid(a.el, "title");
        if (t == null) return;
        Look k = look(base, true, path(t, "tx", "rich"), kid(t, "txPr"));
        String str = titleText(t, "Axis Title");
        if (a.horiz) {
            Text x = new Text(str, k, in.width(), Layout.Alignment.ALIGN_CENTER);
            x.draw(c, in.centerX() - x.bw / 2, outHigh ? edge - 2 - x.h : edge + 2);
        } else {
            String rr = null;
            for (Element e : new Element[]{path(t, "tx", "rich"), kid(t, "txPr")}) if ((rr = at(kid(e, "bodyPr"), "rot")) != null) break;
            float deg = rr == null ? -90 : Math.max(-90, Math.min(90, num(rr, 0) / 60000f));
            boolean upright = Math.abs(deg) < 45;
            Text x = new Text(str, k, upright ? 0 : in.height(), Layout.Alignment.ALIGN_CENTER);
            if (upright) { x.draw(c, outHigh ? edge + 2 : edge - 2 - x.bw, in.centerY() - x.h / 2); return; }
            float cx = outHigh ? edge + 2 + x.h / 2 : edge - 2 - x.h / 2, cy = in.centerY();
            c.save(); c.rotate(deg, cx, cy); x.draw(c, cx - x.bw / 2, cy - x.h / 2); c.restore();
        }
    }

    // ---------- the series ----------
    /** x and y for t along a (category or x) and u along b (value), whichever way the axes go. */
    static float[] xy(Axis a, double t, Axis b, double u, RectF in) {
        float pa = a.px(in, t), pb = b.px(in, u);
        return a.horiz ? new float[]{pa, pb} : new float[]{pb, pa};
    }
    static double clamp(double t) { return Double.isNaN(t) ? t : Math.max(-.02, Math.min(1.02, t)); }

    private void bars(Canvas c, Group g, RectF in) {
        Axis ca = g.x, va = g.y; int n = ca.n, S = g.sers.size();
        if (n == 0 || S == 0) return;
        boolean st = g.stacked(), pc = g.percent();
        float gap = Math.max(0, Math.min(500, num(val(g.el, "gapWidth", "150"), 150))) / 100f;
        float ov = st ? 1 : Math.max(-1, Math.min(1, num(val(g.el, "overlap", "0"), 0) / 100f));
        double slot = 1.0 / n, w = st ? slot / (1 + gap) : slot / (S - (S - 1) * ov + gap), groupW = st ? w : w * (S - (S - 1) * ov);
        double[] pos = new double[n], neg = new double[n], tot = new double[n];
        if (pc) for (Ser r : g.sers) for (int k = 0; k < Math.min(n, r.v.length); k++) if (!Double.isNaN(r.v[k])) tot[k] += Math.abs(r.v[k]);
        double zero = va.log ? va.lo : 0;
        if (!st) { double ct = crossT(ca); zero = va.log ? Math.exp(Math.log(va.lo) + ct * (Math.log(va.hi) - Math.log(va.lo))) : va.lo + ct * (va.hi - va.lo); }
        for (int j = 0; j < S; j++) {
            Ser r = g.sers.get(j);
            for (int k = 0; k < Math.min(n, r.v.length); k++) {
                double v = r.v[k]; if (Double.isNaN(v)) continue;
                double sv = pc ? (tot[k] > 0 ? v / tot[k] : 0) : v, v0, v1;
                if (st) { if (sv >= 0) { v0 = pos[k]; pos[k] += sv; v1 = pos[k]; } else { v0 = neg[k]; neg[k] += sv; v1 = neg[k]; } }
                else { v0 = zero; v1 = sv; }
                double t0 = va.t(v0), t1 = va.t(v1);
                if (Double.isNaN(t0)) t0 = 0; if (Double.isNaN(t1)) continue;
                double b0 = ca.slot(k) - groupW / 2 + (st ? 0 : j * w * (1 - ov)), b1 = b0 + w;
                float[] p0 = xy(ca, b0, va, clamp(t0), in), p1 = xy(ca, b1, va, clamp(t1), in);
                RectF box = new RectF(Math.min(p0[0], p1[0]), Math.min(p0[1], p1[1]), Math.max(p0[0], p1[0]), Math.max(p0[1], p1[1]));
                Path q = new Path(); q.addRect(box, Path.Direction.CW);
                paint(c, q, box, g, r, k);
                Mark m = new Mark(); m.g = g; m.r = r; m.k = k; m.v = v; m.box = box; m.across = !ca.horiz; m.ang = (float) Math.signum(v1 - v0);
                marks.add(m);
            }
        }
    }

    private void lines(Canvas c, Group g, RectF in) {
        Axis ca = g.x, va = g.y; int n = ca.n;
        if (n == 0) return;
        boolean st = g.stacked(), pc = g.percent();
        String blanks = val(chart, "dispBlanksAs", "gap");
        double[] cum = new double[n], tot = new double[n];
        if (pc) for (Ser r : g.sers) for (int k = 0; k < Math.min(n, r.v.length); k++) if (!Double.isNaN(r.v[k])) tot[k] += Math.abs(r.v[k]);
        for (Ser r : g.sers) {
            float[][] pts = new float[n][];
            for (int k = 0; k < n; k++) {
                double v = k < r.v.length ? r.v[k] : Double.NaN;
                if (Double.isNaN(v)) { if (!blanks.equals("zero")) continue; v = 0; }
                double sv = pc ? (tot[k] > 0 ? v / tot[k] : 0) : v;
                if (st) { cum[k] += sv; sv = cum[k]; }
                double t = va.t(sv); if (Double.isNaN(t)) continue;
                pts[k] = xy(ca, ca.slot(k), va, t, in);
                Mark m = new Mark(); m.g = g; m.r = r; m.k = k; m.v = v; m.x = pts[k][0]; m.y = pts[k][1]; marks.add(m);
            }
            series(c, g, r, pts, blanks.equals("span"), flag(r.el, "smooth", false));
        }
        hiLow(c, g, ca, va, in);
    }
    /** A stock chart's high-low lines: from each category's lowest value to its highest. */
    private void hiLow(Canvas c, Group g, Axis ca, Axis va, RectF in) {
        Element hl = kid(g.el, "hiLowLines");
        if (hl == null) return;
        Paint pt = pen(path(hl, "spPr", "ln"), ink, .75f); if (pt == null) return;
        for (int k = 0; k < ca.n; k++) {
            double lo = Double.POSITIVE_INFINITY, hi = Double.NEGATIVE_INFINITY;
            for (Ser r : g.sers) if (k < r.v.length && !Double.isNaN(r.v[k])) { lo = Math.min(lo, r.v[k]); hi = Math.max(hi, r.v[k]); }
            if (lo > hi) continue;
            float[] a = xy(ca, ca.slot(k), va, va.t(lo), in), b = xy(ca, ca.slot(k), va, va.t(hi), in);
            c.drawLine(a[0], a[1], b[0], b[1], pt);
        }
    }
    /** A series' line through its points (null: none there; a gap unless spanned), smoothed or straight, and its markers. */
    private void series(Canvas c, Group g, Ser r, float[][] pts, boolean span, boolean smooth) {
        Paint pen = lineShown(g, r) ? pen(r, -1, 2.25f) : null;
        if (pen != null) {
            Path path = new Path();
            List<float[]> run = new ArrayList<>();
            for (int k = 0; k <= pts.length; k++) {
                float[] q = k < pts.length ? pts[k] : null;
                if (q != null) { run.add(q); continue; }
                if (k < pts.length && span) continue;
                if (run.size() > 1) poly(path, run, smooth);
                run.clear();
            }
            pen.setStrokeJoin(Paint.Join.ROUND);
            c.drawPath(path, pen);
        }
        String sym = symbol(g, r);
        if (sym != null) for (int k = 0; k < pts.length; k++) if (pts[k] != null) marker(c, g, r, k, sym, pts[k][0], pts[k][1], markerSize(r));
    }
    /** Points joined: straight, or by curves through them as Office smooths lines. */
    static void poly(Path path, List<float[]> q, boolean smooth) {
        path.moveTo(q.get(0)[0], q.get(0)[1]);
        for (int i = 1; i < q.size(); i++) {
            float[] a = q.get(i - 1), b = q.get(i);
            if (!smooth) { path.lineTo(b[0], b[1]); continue; }
            float[] z = q.get(Math.max(0, i - 2)), d = q.get(Math.min(q.size() - 1, i + 1));
            path.cubicTo(a[0] + (b[0] - z[0]) / 6, a[1] + (b[1] - z[1]) / 6, b[0] - (d[0] - a[0]) / 6, b[1] - (d[1] - a[1]) / 6, b[0], b[1]);
        }
    }

    private void areas(Canvas c, Group g, RectF in) {
        Axis ca = g.x, va = g.y; int n = ca.n;
        if (n == 0) return;
        boolean st = g.stacked(), pc = g.percent();
        double[] cum = new double[n], tot = new double[n];
        if (pc) for (Ser r : g.sers) for (int k = 0; k < Math.min(n, r.v.length); k++) if (!Double.isNaN(r.v[k])) tot[k] += Math.abs(r.v[k]);
        double ct = crossT(ca);
        for (Ser r : g.sers) {
            float[][] top = new float[n][], low = new float[n][];
            for (int k = 0; k < n; k++) {
                double v = k < r.v.length && !Double.isNaN(r.v[k]) ? r.v[k] : 0, sv = pc ? (tot[k] > 0 ? v / tot[k] : 0) : v;
                double t0 = st ? va.t(cum[k]) : ct; if (st) cum[k] += sv;
                double t1 = va.t(st ? cum[k] : sv);
                if (Double.isNaN(t0)) t0 = 0; if (Double.isNaN(t1)) t1 = 0;
                top[k] = xy(ca, ca.slot(k), va, clamp(t1), in); low[k] = xy(ca, ca.slot(k), va, clamp(t0), in);
                Mark m = new Mark(); m.g = g; m.r = r; m.k = k; m.v = v; m.x = (top[k][0] + low[k][0]) / 2; m.y = (top[k][1] + low[k][1]) / 2; marks.add(m);
            }
            Path q = new Path(); q.moveTo(top[0][0], top[0][1]);
            for (int k = 1; k < n; k++) q.lineTo(top[k][0], top[k][1]);
            for (int k = n - 1; k >= 0; k--) q.lineTo(low[k][0], low[k][1]);
            q.close();
            paint(c, q, new RectF(in), g, r, -1);
        }
    }

    private void scatter(Canvas c, Group g, RectF in) {
        String style = val(g.el, "scatterStyle", "marker");
        for (Ser r : g.sers) {
            float[][] pts = new float[r.v.length][];
            for (int k = 0; k < r.v.length; k++) {
                double x = r.x(k), y = r.v[k];
                if (Double.isNaN(x) || Double.isNaN(y)) continue;
                double tx = g.x.t(x), ty = g.y.t(y); if (Double.isNaN(tx) || Double.isNaN(ty)) continue;
                pts[k] = new float[]{g.x.horiz ? g.x.px(in, tx) : g.y.px(in, ty), g.x.horiz ? g.y.px(in, ty) : g.x.px(in, tx)};
                Mark m = new Mark(); m.g = g; m.r = r; m.k = k; m.v = y; m.x = pts[k][0]; m.y = pts[k][1]; marks.add(m);
            }
            series(c, g, r, pts, false, style.startsWith("smooth") || flag(r.el, "smooth", false));
        }
    }

    private void bubbles(Canvas c, Group g, RectF in) {
        double max = 0;
        for (Ser r : g.sers) if (r.size != null) for (double v : r.size) if (!Double.isNaN(v)) max = Math.max(max, Math.abs(v));
        if (max <= 0) return;
        boolean area = !"w".equals(val(g.el, "sizeRepresents", "area")), neg = flag(g.el, "showNegBubbles", false);
        float dmax = Math.min(in.width(), in.height()) * .25f * Math.max(0, Math.min(300, num(val(g.el, "bubbleScale", "100"), 100))) / 100f;
        for (Ser r : g.sers) for (int k = 0; k < r.v.length; k++) {
            double x = r.x(k), y = r.v[k], sz = r.size != null && k < r.size.length ? r.size[k] : Double.NaN;
            if (Double.isNaN(x) || Double.isNaN(y) || Double.isNaN(sz) || sz < 0 && !neg || sz == 0) continue;
            double tx = g.x.t(x), ty = g.y.t(y); if (Double.isNaN(tx) || Double.isNaN(ty)) continue;
            float px = g.x.horiz ? g.x.px(in, tx) : g.y.px(in, ty), py = g.x.horiz ? g.y.px(in, ty) : g.x.px(in, tx);
            float d = (float) (area ? dmax * Math.sqrt(Math.abs(sz) / max) : dmax * Math.abs(sz) / max);
            RectF b = new RectF(px - d / 2, py - d / 2, px + d / 2, py + d / 2);
            Path q = new Path(); q.addOval(b, Path.Direction.CW);
            paint(c, q, b, g, r, k);
            Mark m = new Mark(); m.g = g; m.r = r; m.k = k; m.v = y; m.x = px; m.y = py; marks.add(m);
        }
    }

    private void pie(Canvas c, Group g, RectF area) {
        boolean dough = g.type.equals("doughnutChart");
        List<Ser> rings = dough ? g.sers : g.sers.isEmpty() ? g.sers : g.sers.subList(0, 1);
        if (rings.isEmpty()) return;
        float first = num(val(g.el, "firstSliceAng", "0"), 0);
        float hole = dough ? Math.max(10, Math.min(90, num(val(g.el, "holeSize", "50"), 50))) / 100f : 0;
        float ex = 0; boolean outside = false;
        for (Ser r : rings) {
            ex = Math.max(ex, num(val(r.el, "explosion", "0"), 0));
            for (Element d : r.pts.values()) ex = Math.max(ex, num(val(d, "explosion", "0"), 0));
            for (int k = 0; k < r.v.length; k++) { Element d = dlbl(g, r, k); if (d != null && "outEnd".equals(val(d, "dLblPos", "bestFit"))) outside = true; }
        }
        ex = Math.min(ex, 400);
        float R = Math.min(area.width(), area.height()) / 2 / (1 + ex / 100f) * (outside ? .8f : 1);
        if (R <= 0) return;
        float cx = area.centerX(), cy = area.centerY();
        for (int j = 0; j < rings.size(); j++) {
            Ser r = rings.get(j);
            float r1 = dough ? R * (hole + (1 - hole) * (j + 1) / rings.size()) : R, r0 = dough ? R * (hole + (1 - hole) * j / rings.size()) : 0;
            double total = 0; for (double v : r.v) if (!Double.isNaN(v)) total += Math.abs(v);
            if (total <= 0) continue;
            float a = -90 + first;
            for (int k = 0; k < r.v.length; k++) {
                double v = r.v[k]; if (Double.isNaN(v) || v == 0) continue;
                float sweep = (float) (Math.abs(v) / total * 360);
                Element d = r.pts.get(k);
                float e = num(val(d, "explosion", val(r.el, "explosion", "0")), 0) / 100f * R;
                double mid = Math.toRadians(a + sweep / 2);
                float dx = (float) Math.cos(mid) * e, dy = (float) Math.sin(mid) * e;
                RectF o = new RectF(cx + dx - r1, cy + dy - r1, cx + dx + r1, cy + dy + r1), i = new RectF(cx + dx - r0, cy + dy - r0, cx + dx + r0, cy + dy + r0);
                Path q = new Path();
                if (sweep >= 359.99f) { q.addOval(o, Path.Direction.CW); if (r0 > 0) q.addOval(i, Path.Direction.CCW); q.setFillType(Path.FillType.EVEN_ODD); }
                else {
                    q.arcTo(o, a, sweep, true);
                    if (r0 > 0) q.arcTo(i, a + sweep, -sweep); else q.lineTo(cx + dx, cy + dy);
                    q.close();
                }
                paint(c, q, o, g, r, k);
                Mark m = new Mark(); m.g = g; m.r = r; m.k = k; m.v = v; m.pct = Math.abs(v) / total; m.x = cx + dx; m.y = cy + dy; m.ang = (float) mid; m.r0 = r0; m.r1 = r1; marks.add(m);
                a += sweep;
            }
        }
        labels(c);
    }

    private void radar(Canvas c, Group g, RectF area) {
        if (g.x == null || g.y == null) return;
        g.x.used = g.y.used = true; scales();
        Axis ca = g.x, va = g.y; int n = ca.n;
        if (n == 0) return;
        Look k = look(base, false, kid(ca.el, "txPr"));
        float room = ca.labelled() ? k.size * 1.6f : 0;
        float R = Math.min(area.width(), area.height()) / 2 - room;
        if (R <= 4) return;
        float cx = area.centerX(), cy = area.centerY();
        double[] ts = va.ticks();
        Paint grid = kid(va.el, "majorGridlines") != null ? pen(path(va.el, "majorGridlines", "spPr", "ln"), 0xFFB3B3B3, .75f) : null;
        Paint spoke = pen(path(ca.el, "majorGridlines", "spPr", "ln"), 0xFFB3B3B3, .75f);
        if (kid(ca.el, "majorGridlines") == null) spoke = pen(path(ca.el, "spPr", "ln"), 0xFFB3B3B3, .75f);
        for (double v : ts) {
            if (grid == null) break;
            float rr = (float) (va.t(v) * R); Path q = new Path();
            for (int i = 0; i < n; i++) { double an = Math.toRadians(-90 + 360.0 * i / n); float x = cx + (float) Math.cos(an) * rr, y = cy + (float) Math.sin(an) * rr; if (i == 0) q.moveTo(x, y); else q.lineTo(x, y); }
            q.close(); c.drawPath(q, grid);
        }
        for (int i = 0; i < n; i++) {
            double an = Math.toRadians(-90 + 360.0 * i / n);
            float x = cx + (float) Math.cos(an) * R, y = cy + (float) Math.sin(an) * R;
            if (spoke != null) c.drawLine(cx, cy, x, y, spoke);
            if (ca.labelled()) {
                Text t = new Text(ca.text(i), k, 0, Layout.Alignment.ALIGN_CENTER);
                float lx = cx + (float) Math.cos(an) * (R + k.size * .4f), ly = cy + (float) Math.sin(an) * (R + k.size * .4f);
                float ax = (float) Math.cos(an), ay = (float) Math.sin(an);
                t.draw(c, lx - t.bw / 2 + ax * t.bw / 2, ly - t.h / 2 + ay * t.h / 2);
            }
        }
        if (va.labelled()) {
            Look vk = look(base, false, kid(va.el, "txPr"));
            int step = Math.max(1, (int) Math.ceil(vk.size * 1.4f / (R / Math.max(1, ts.length - 1))));
            for (int i = 0; i < ts.length; i += step) { Text t = new Text(va.text(ts[i]), vk, 0, Layout.Alignment.ALIGN_OPPOSITE); float y = cy - (float) (va.t(ts[i]) * R); t.draw(c, cx - t.bw - 3, y - t.h / 2); }
        }
        boolean filled = "filled".equals(val(g.el, "radarStyle", "standard"));
        for (Ser r : g.sers) {
            float[][] pts = new float[n][]; Path q = new Path(); boolean any = false;
            for (int i = 0; i < n; i++) {
                double v = i < r.v.length ? r.v[i] : Double.NaN; if (Double.isNaN(v)) continue;
                double an = Math.toRadians(-90 + 360.0 * i / n); float rr = (float) (Math.max(0, va.t(v)) * R);
                pts[i] = new float[]{cx + (float) Math.cos(an) * rr, cy + (float) Math.sin(an) * rr};
                if (!any) q.moveTo(pts[i][0], pts[i][1]); else q.lineTo(pts[i][0], pts[i][1]); any = true;
                Mark m = new Mark(); m.g = g; m.r = r; m.k = i; m.v = v; m.x = pts[i][0]; m.y = pts[i][1]; marks.add(m);
            }
            if (!any) continue;
            q.close();
            if (filled) { paint(c, q, area, g, r, -1); continue; }
            Paint pen = pen(r, -1, 2.25f);
            if (pen != null && lineShown(g, r)) c.drawPath(q, pen);
            String sym = symbol(g, r);
            if (sym != null) for (int i = 0; i < n; i++) if (pts[i] != null) marker(c, g, r, i, sym, pts[i][0], pts[i][1], markerSize(r));
        }
        labels(c);
    }

    // ---------- looks of series and points ----------
    /** The colour Office gives series or point i when the file gives none: the theme's six accents, then darker, then lighter. */
    int auto(int i) {
        i = Math.max(0, i);
        int v = s.scheme("accent" + (i % 6 + 1), p, 0);
        int round = i / 6 % 4;
        if (round == 0) return v;
        float[] h = Slides.hsl(v);
        h[2] = round == 1 ? h[2] * .6f : round == 2 ? h[2] * .8f + .2f : h[2] * .8f;
        return Slides.hsl(h[0], h[1], Math.max(0, Math.min(1, h[2])), 255);
    }
    /** Series r's (point k's) own shape properties, and the colour it has when they give none. */
    Element props(Ser r, int k) { Element d = k >= 0 ? r.pts.get(k) : null; return d != null && kid(d, "spPr") != null ? kid(d, "spPr") : r.pr; }
    int autoColor(Group g, Ser r, int k) { return g.vary && k >= 0 ? auto(k) : auto(r.idx); }
    /** Fills and outlines a bar, slice, area, bubble or legend key as series r (point k) looks. */
    private void paint(Canvas c, Path q, RectF b, Group g, Ser r, int k) {
        Element pr = props(r, k);
        int def = autoColor(g, r, k);
        Element f = Slides.fillOf(pr);
        if (f == null && pr != r.pr) f = Slides.fillOf(r.pr);
        if (f == null) s.fill(c, q, b, null, p, def);
        else if (!f.getLocalName().equals("noFill")) s.fill(c, q, b, f, p, def);
        Element ln = kid(pr, "ln"); if (ln == null && pr != r.pr) ln = kid(r.pr, "ln");
        Paint pen = ln == null ? null : pen(ln, def, .75f);
        if (pen != null && Slides.fillOf(ln) != null) c.drawPath(q, pen);
    }
    /** The pen series r (point k) draws its line with. */
    Paint pen(Ser r, int k, float defW) { return pen(kid(props(r, k), "ln"), auto(r.idx), defW); }
    Paint pen(Element ln, int def, float defW) {
        Element f = Slides.fillOf(ln);
        if (f != null && f.getLocalName().equals("noFill")) return null;
        Paint pt = new Paint(Paint.ANTI_ALIAS_FLAG); pt.setStyle(Paint.Style.STROKE);
        String fn = f == null ? "" : f.getLocalName();
        pt.setColor(fn.equals("solidFill") ? s.color(f, p, def, def) : fn.equals("gradFill") ? s.color(Slides.first(kid(f, "gsLst")), p, def, def) : def);
        float w = at(ln, "w") != null ? Math.max(.25f, num(at(ln, "w"), 9525) / Slides.EMU) : defW;
        pt.setStrokeWidth(w);
        String cap = at(ln, "cap");
        pt.setStrokeCap("rnd".equals(cap) ? Paint.Cap.ROUND : "sq".equals(cap) ? Paint.Cap.SQUARE : Paint.Cap.BUTT);
        pt.setStrokeJoin(Paint.Join.ROUND);
        float[] d = Slides.dash(at(kid(ln, "prstDash"), "val"));
        if (d != null) { for (int i = 0; i < d.length; i++) d[i] *= Math.max(.5f, w); pt.setPathEffect(new DashPathEffect(d, 0)); }
        return pt;
    }
    /** Whether series r is drawn with a line (scatter charts with only markers are not). */
    static boolean lineShown(Group g, Ser r) {
        Element ln = kid(r.pr, "ln"), f = Slides.fillOf(ln);
        if (f != null) return !f.getLocalName().equals("noFill");
        if (g.type.equals("scatterChart")) return !"marker".equals(val(g.el, "scatterStyle", "marker"));
        return true;
    }
    static final String[] SYMBOLS = {"diamond", "square", "triangle", "x", "star", "circle", "plus"};
    /** Series r's marker symbol, or null for none. */
    static String symbol(Group g, Ser r) {
        Element m = kid(r.el, "marker");
        String sym = val(m, "symbol", null);
        if (sym != null) return sym.equals("none") ? null : sym.equals("auto") ? SYMBOLS[r.idx % SYMBOLS.length] : sym;
        boolean on;
        switch (g.type) {
            case "lineChart": on = flag(g.el, "marker", false); break;
            case "scatterChart": { String st = val(g.el, "scatterStyle", "marker"); on = st.equals("marker") || st.equals("lineMarker") || st.equals("smoothMarker"); break; }
            case "radarChart": on = "marker".equals(val(g.el, "radarStyle", "standard")); break;
            default: on = false;
        }
        return on ? SYMBOLS[r.idx % SYMBOLS.length] : null;
    }
    static float markerSize(Ser r) { return Math.max(2, Math.min(72, num(val(kid(r.el, "marker"), "size", "5"), 5))); }
    /** A marker at x, y in series r's (point k's) look. */
    private void marker(Canvas c, Group g, Ser r, int k, String sym, float x, float y, float size) {
        Element m = kid(r.el, "marker"), d = k >= 0 ? r.pts.get(k) : null;
        Element mp = d != null && path(d, "marker", "spPr") != null ? path(d, "marker", "spPr") : kid(m, "spPr");
        int def = g.vary && k >= 0 ? auto(k) : auto(r.idx);
        Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG); fill.setStyle(Paint.Style.FILL);
        Element f = Slides.fillOf(mp);
        boolean noFill = f != null && f.getLocalName().equals("noFill");
        fill.setColor(f != null && f.getLocalName().equals("solidFill") ? s.color(f, p, def, def) : def);
        Paint line = pen(kid(mp, "ln"), def, .75f);
        float h = size / 2;
        Path q = new Path();
        switch (sym) {
            case "circle": q.addCircle(x, y, h, Path.Direction.CW); break;
            case "dot": q.addCircle(x, y, h / 2, Path.Direction.CW); break;
            case "square": case "picture": q.addRect(x - h, y - h, x + h, y + h, Path.Direction.CW); break;
            case "diamond": q.moveTo(x, y - h); q.lineTo(x + h, y); q.lineTo(x, y + h); q.lineTo(x - h, y); q.close(); break;
            case "triangle": q.moveTo(x, y - h); q.lineTo(x + h, y + h); q.lineTo(x - h, y + h); q.close(); break;
            case "dash": q.addRect(x - h, y - h / 4, x + h, y + h / 4, Path.Direction.CW); break;
            default: { // x, star, plus: strokes only
                Paint st = line != null ? line : new Paint(fill);
                st.setStyle(Paint.Style.STROKE); if (line == null) st.setStrokeWidth(.75f);
                if (!sym.equals("plus")) { c.drawLine(x - h, y - h, x + h, y + h, st); c.drawLine(x - h, y + h, x + h, y - h, st); }
                if (!sym.equals("x")) { c.drawLine(x, y - h, x, y + h, st); if (sym.equals("plus")) c.drawLine(x - h, y, x + h, y, st); }
                return;
            }
        }
        if (!noFill) c.drawPath(q, fill);
        if (line != null) c.drawPath(q, line);
    }

    // ---------- data labels ----------
    /** The data label settings for point k of series r: its own (c:dLbl), the series', the group's; null for none. */
    static Element dlbl(Group g, Ser r, int k) {
        Element ds = kid(r.el, "dLbls");
        for (Element d : kids(ds)) if (d.getLocalName().equals("dLbl") && (int) num(val(d, "idx", null), -1) == k) return flag(d, "delete", false) ? null : d;
        Element b = ds != null ? ds : kid(g.el, "dLbls");
        return b == null || flag(b, "delete", false) ? null : b;
    }
    private void labels(Canvas c) {
        for (Mark m : marks) {
            Element d = dlbl(m.g, m.r, m.k);
            if (d == null) continue;
            String t = labelText(d, m);
            if (t == null || t.isEmpty()) continue;
            Look k = look(base, false, kid(d, "txPr"));
            Text x = new Text(t, k, 0, Layout.Alignment.ALIGN_CENTER);
            float g = 3, cx, cy;
            String type = m.g.type, def = type.equals("barChart") ? (m.g.stacked() ? "ctr" : "outEnd") : m.g.round() ? "bestFit" : type.equals("areaChart") || type.equals("bubbleChart") ? "ctr" : "r";
            String pos = val(d, "dLblPos", def);
            if (m.box != null) { // a bar
                RectF b = m.box; boolean up = m.ang >= 0;
                if (!m.across) {
                    cx = b.centerX();
                    float end = up ? b.top : b.bottom, start = up ? b.bottom : b.top, dir = up ? -1 : 1;
                    cy = pos.equals("inEnd") ? end - dir * (x.h / 2 + g) : pos.equals("inBase") ? start + dir * (x.h / 2 + g) : pos.equals("ctr") ? b.centerY() : end + dir * (x.h / 2 + g);
                } else {
                    cy = b.centerY();
                    float end = up ? b.right : b.left, start = up ? b.left : b.right, dir = up ? 1 : -1;
                    cx = pos.equals("inEnd") ? end - dir * (x.bw / 2 + g) : pos.equals("inBase") ? start + dir * (x.bw / 2 + g) : pos.equals("ctr") ? b.centerX() : end + dir * (x.bw / 2 + g);
                }
            } else if (m.g.round()) {
                float rr = pos.equals("outEnd") ? m.r1 + g + Math.max(x.bw, x.h) / 2 : pos.equals("inEnd") ? m.r1 - Math.max(x.bw, x.h) / 2 - g : m.r0 > 0 ? (m.r0 + m.r1) / 2 : pos.equals("ctr") ? m.r1 / 2 : m.r1 * .65f;
                cx = m.x + (float) Math.cos(m.ang) * rr; cy = m.y + (float) Math.sin(m.ang) * rr;
            } else {
                float sz = m.g.type.equals("bubbleChart") ? 0 : markerSize(m.r) / 2 + g;
                cx = m.x + (pos.equals("r") ? sz + x.bw / 2 : pos.equals("l") ? -sz - x.bw / 2 : 0);
                cy = m.y + (pos.equals("t") ? -sz - x.h / 2 : pos.equals("b") ? sz + x.h / 2 : 0);
            }
            Element sp = kid(d, "spPr");
            if (Slides.fillOf(sp) != null) { RectF b = new RectF(cx - x.bw / 2 - 2, cy - x.h / 2 - 1, cx + x.bw / 2 + 2, cy + x.h / 2 + 1); Path q = new Path(); q.addRect(b, Path.Direction.CW); s.fill(c, q, b, Slides.fillOf(sp), p, 0); }
            x.draw(c, cx - x.bw / 2, cy - x.h / 2);
        }
        marks.clear();
    }
    /** A data label's text: its own, else what it shows of the series name, category, value and percentage. */
    String labelText(Element d, Mark m) {
        Element rich = path(d, "tx", "rich");
        if (rich != null) return Slides.paras(rich);
        List<String> parts = new ArrayList<>();
        if (flag(d, "showSerName", false)) parts.add(m.r.label());
        if (flag(d, "showCatName", false)) {
            Axis ca = m.g.x;
            parts.add(m.g.xy() ? number(m.r.x(m.k), m.r.catFmt, d1904) : m.r.cats != null && m.k < m.r.cats.length && m.r.cats[m.k] != null ? catText(m.r, m.k) : ca != null && m.k < ca.labels.length ? ca.labels[m.k] : String.valueOf(m.k + 1));
        }
        if (flag(d, "showVal", false)) {
            Element nf = kid(d, "numFmt");
            String code = nf != null && !"1".equals(at(nf, "sourceLinked")) ? at(nf, "formatCode") : m.r.fmt;
            parts.add(number(m.v, code, d1904));
        }
        if (flag(d, "showPercent", false) && m.g.round()) {
            Element nf = kid(d, "numFmt");
            parts.add(number(m.pct, nf != null && !"1".equals(at(nf, "sourceLinked")) ? at(nf, "formatCode") : "0%"));
        }
        if (parts.isEmpty()) return null;
        String sep = Slides.text(kid(d, "separator"));
        return String.join(sep != null ? sep : ", ", parts);
    }

    // ---------- text ----------
    /** How some text looks: size in points, bold, italic, colour, typeface, turn in degrees. */
    final class Look {
        float size; boolean bold, italic; int color; String font; float rot;
        TextPaint paint() {
            TextPaint t = Slides.textPaint(); t.setTextSize(size * Slides.K); t.setColor(color);
            t.setTypeface(Slides.face(font, (bold ? Typeface.BOLD : 0) | (italic ? Typeface.ITALIC : 0)));
            return t;
        }
    }
    /** The look of some text: from its own text properties (c:txPr, c:rich, nearest first), else the size and boldness given, then the chart's. */
    Look look(float size, boolean bold, Element... own) {
        ArrayList<Element> rs = new ArrayList<>(), cs = new ArrayList<>();
        for (Element t : own) props(t, rs);
        props(txPr, cs);
        ArrayList<Element> all = new ArrayList<>(rs); all.addAll(cs);
        Look k = new Look();
        String sz = Slides.attr(rs, "sz"), b = Slides.attr(rs, "b"), i = Slides.attr(all, "i");
        k.size = sz != null ? Math.max(1, num(sz, 1000) / 100f) : size;
        k.bold = b != null ? Slides.on(b) : bold;
        k.italic = Slides.on(i);
        Element f = null; for (Element e : all) if ((f = Slides.fillOf(e)) != null) break;
        k.color = f != null && f.getLocalName().equals("solidFill") ? s.color(f, p, ink, ink) : ink;
        String font = null;
        for (Element e : all) { Element l = kid(e, "latin"); if (l != null && at(l, "typeface") != null) { font = at(l, "typeface"); break; } }
        Slides.Part m = p.master();
        k.font = font == null || font.startsWith("+mn") ? m.minor : font.startsWith("+mj") ? m.major : font;
        for (Element t : own) {
            String r = at(kid(t, "bodyPr"), "rot");
            if (r == null) continue;
            float deg = num(r, 0) / 60000f;
            if (Math.abs(deg) <= 90) k.rot = deg;
            break;
        }
        return k;
    }
    /** The run properties of some text properties (c:txPr) or rich text: its first run's, then its first paragraph's defaults. */
    static void props(Element t, List<Element> out) {
        if (t == null) return;
        for (Element para : kids(t)) {
            if (!para.getLocalName().equals("p")) continue;
            Element r = kid(para, "r"); if (r != null && kid(r, "rPr") != null) out.add(kid(r, "rPr"));
            Element d = path(para, "pPr", "defRPr"); if (d != null) out.add(d);
            return;
        }
    }
    /** Some text laid out (K times bigger, as Slides lays out text), to a width or on as few lines as it has. */
    static final class Text {
        final StaticLayout l; final float w, h, bw;
        Text(String t, Look k, float width, Layout.Alignment al) {
            TextPaint tp = k.paint();
            float natural = 0; for (String line : t.split("\n", -1)) natural = Math.max(natural, tp.measureText(line));
            int lw = (int) Math.ceil(width > 0 ? Math.min(natural + 2, width * Slides.K) : natural + 2);
            l = StaticLayout.Builder.obtain(t, 0, t.length(), tp, Math.max(1, lw)).setAlignment(al).setIncludePad(false).build();
            float mw = 0; for (int i = 0; i < l.getLineCount(); i++) mw = Math.max(mw, l.getLineWidth(i));
            w = mw / Slides.K; h = l.getHeight() / Slides.K; bw = l.getWidth() / Slides.K;
        }
        /** Draws it with its box's top left at x, y. */
        void draw(Canvas c, float x, float y) { c.save(); c.translate(x, y); c.scale(1 / Slides.K, 1 / Slides.K); l.draw(c); c.restore(); }
    }

    // ---------- values ----------
    static String val(Element e, String k, String def) { String v = at(kid(e, k), "val"); return v != null ? v : def; }
    /** A true/false element: absent, def; present without a value, true. */
    static boolean flag(Element e, String k, boolean def) { Element x = kid(e, k); if (x == null) return def; String v = at(x, "val"); return v == null || v.equals("1") || v.equals("true"); }
    /** The points cached with a reference or given as literals (c:strRef, c:numRef, c:multiLvlStrRef: its last level; c:strLit, c:numLit). */
    static Element cache(Element holder) {
        if (holder == null) return null;
        for (Element k : kids(holder)) switch (k.getLocalName()) {
            case "strRef": return kid(k, "strCache");
            case "numRef": return kid(k, "numCache");
            case "multiLvlStrRef": return kid(kid(k, "multiLvlStrCache"), "lvl");
            case "strLit": case "numLit": return k;
            default:
        }
        return null;
    }
    /** The points' text by index (null where a point is missing), as many as ptCount says. */
    static String[] texts(Element cache) {
        if (cache == null) return null;
        int n = (int) num(val(cache, "ptCount", "0"), 0);
        List<Element> pts = new ArrayList<>();
        for (Element k : kids(cache)) if (k.getLocalName().equals("pt")) { pts.add(k); n = Math.max(n, (int) num(at(k, "idx"), -1) + 1); }
        Element up = (Element) (cache.getParentNode() instanceof Element ? cache.getParentNode() : null);
        if (up != null && cache.getLocalName().equals("lvl")) n = Math.max(n, (int) num(val(up, "ptCount", "0"), 0));
        n = Math.max(0, Math.min(n, 100000));
        String[] out = new String[n];
        for (Element pt : pts) { int i = (int) num(at(pt, "idx"), -1); if (i >= 0 && i < n) out[i] = Slides.text(kid(pt, "v")); }
        return out;
    }
    static double[] numbers(String[] t) { double[] v = new double[t.length]; for (int i = 0; i < t.length; i++) v[i] = parse(t[i]); return v; }
    static double parse(String s) { try { return s == null ? Double.NaN : Double.parseDouble(s.trim()); } catch (NumberFormatException e) { return Double.NaN; } }

    /** A number in a format code: Excel's number formats, dates and times (counted from 1904 if the chart says so), else as General shows it. */
    static String number(double v, String code) { return number(v, code, false); }
    static String number(double v, String code, boolean d1904) {
        if (Double.isNaN(v)) return "";
        if (code != null && !NumFmt.general(code)) {
            int kind = Docs.dateKind(code);
            if (kind == 0 && code.replaceAll("\"[^\"]*\"|\\[[^\\]]*\\]|\\\\.|[_*].", "").matches("(?s)[^0#?]*[mM][^0#?]*")) kind = 1; // months alone ("mmm")
            String d = kind == 0 ? null : kind == 2 || kind == 4 ? Docs.serial(v, kind, d1904) : date(v, code, d1904);
            if (d != null) return kind == 3 ? d + " " + Docs.serial(v, 2, d1904) : d;
            String t = NumFmt.format(v, code);
            if (t != null) return t;
        }
        return Docs.decimal(BigDecimal.valueOf(v).round(new java.math.MathContext(10)));
    }
    /** An Excel date serial in a date format (years, months, days and their names, and what is between them; not its time). */
    static String date(double v, String code, boolean d1904) {
        String iso = Docs.serial(v, 1, d1904);
        if (iso == null) return null;
        LocalDate d = LocalDate.parse(iso);
        String c = NumFmt.sections(code).get(0);
        StringBuilder o = new StringBuilder();
        Locale loc = Locale.getDefault();
        for (int i = 0; i < c.length(); ) {
            char ch = Character.toLowerCase(c.charAt(i)); int j = i;
            if (ch == '"' || ch == '[') { // quoted text; a colour or a language, not shown
                int e = c.indexOf(ch == '"' ? '"' : ']', i + 1); if (e < 0) e = c.length();
                if (ch == '"') o.append(c, i + 1, e);
                i = e + 1; continue;
            }
            if (ch == '\\' || ch == '_' || ch == '*') { if (ch == '\\' && i + 1 < c.length()) o.append(c.charAt(i + 1)); i += 2; continue; }
            while (j < c.length() && Character.toLowerCase(c.charAt(j)) == ch) j++;
            int n = j - i;
            switch (ch) {
                case 'y': o.append(n <= 2 ? String.format(Locale.ROOT, "%02d", d.getYear() % 100) : String.valueOf(d.getYear())); break;
                case 'm': o.append(n == 1 ? String.valueOf(d.getMonthValue()) : n == 2 ? Docs.two(d.getMonthValue()) : n == 3 ? d.getMonth().getDisplayName(TextStyle.SHORT, loc) : n == 5 ? d.getMonth().getDisplayName(TextStyle.NARROW, loc) : d.getMonth().getDisplayName(TextStyle.FULL, loc)); break;
                case 'd': o.append(n == 1 ? String.valueOf(d.getDayOfMonth()) : n == 2 ? Docs.two(d.getDayOfMonth()) : n == 3 ? d.getDayOfWeek().getDisplayName(TextStyle.SHORT, loc) : d.getDayOfWeek().getDisplayName(TextStyle.FULL, loc)); break;
                case 'h': case 's': i = c.length(); continue; // its time comes after it
                default: o.append(c, i, j);
            }
            i = j;
        }
        String t = o.toString().trim();
        return t.isEmpty() ? iso : t;
    }
}
