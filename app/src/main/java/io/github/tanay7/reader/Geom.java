package io.github.tanay7.reader;

import android.graphics.Path;
import android.graphics.RectF;

import org.w3c.dom.Element;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static io.github.tanay7.reader.Slides.at;
import static io.github.tanay7.reader.Slides.kid;
import static io.github.tanay7.reader.Slides.kids;

/**
 * A DrawingML shape's outline, worked out as PowerPoint does: the preset shapes from their definitions in ECMA-376
 * (presets.txt: adjust values, guides, text rectangle, paths) or a shape's own (custom) geometry, with its guide
 * formulas, arcs and curves. Lengths are worked out in EMU, then placed in the shape's box in points.
 */
final class Geom {
    /** One path of the outline: filled (fill: 0 not, 1 as the shape is, 2/3 lighter, 4/5 darker) and/or stroked. */
    static final class Part { final Path path = new Path(); int fill = 1; boolean stroke = true; }
    final List<Part> parts = new ArrayList<>();
    /** Where the text goes, in points. */
    RectF text;
    /** The line's ends, for arrowheads: {x, y, the point the line comes from x, y}, in points. */
    float[] head, tail;
    /** Whether a stroked path is closed (a closed outline takes no arrowheads). */
    boolean closed;

    private static Map<String, String> presets;
    private static final Map<String, Element> defs = new HashMap<>();
    /** A preset shape's definition (null for a name the definitions don't have). */
    static synchronized Element preset(String name) {
        if (presets == null) {
            presets = new HashMap<>();
            try (InputStream in = Geom.class.getResourceAsStream("presets.txt")) {
                if (in != null) {
                    BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
                    for (String l; (l = r.readLine()) != null; ) { int t = l.indexOf('\t'); if (t > 0 && !l.startsWith("#")) presets.put(l.substring(0, t), l.substring(t + 1)); }
                }
            } catch (Exception ignored) { }
        }
        if (defs.containsKey(name)) return defs.get(name);
        String x = presets.get(name);
        Element e = x == null ? null : Slides.parse("<g>" + x + "</g>");
        defs.put(name, e);
        return e;
    }

    /** The outline of shape properties pr (prstGeom or custGeom; neither: a rectangle) in box r (points). */
    static Geom of(Element pr, RectF r) {
        Element cust = kid(pr, "custGeom"), pg = kid(pr, "prstGeom");
        Element def = cust != null ? cust : preset(pg == null ? "rect" : String.valueOf(at(pg, "prst")));
        if (def == null) def = preset("rect");
        Geom g = new Geom();
        if (def == null) { Part p = new Part(); p.path.addRect(r, Path.Direction.CW); g.parts.add(p); g.text = new RectF(r); return g; } // (no definitions at all)
        g.build(def, cust != null ? null : pg, r);
        return g;
    }

    // ---------- guides ----------
    /** The value of a guide name, a built-in name (w, h, ss, hc, cd4, wd2...) or a number. */
    static double value(String s, Map<String, Double> v, double w, double h) {
        if (s == null) return 0;
        Double d = v.get(s);
        if (d != null) return d;
        switch (s) {
            case "l": case "t": return 0;
            case "r": case "w": return w;
            case "b": case "h": return h;
            case "hc": return w / 2;
            case "vc": return h / 2;
            case "ss": return Math.min(w, h);
            case "ls": return Math.max(w, h);
            case "cd2": return 10800000; case "cd4": return 5400000; case "cd8": return 2700000;
            case "3cd4": return 16200000; case "3cd8": return 8100000; case "5cd8": return 13500000; case "7cd8": return 18900000;
            default:
        }
        try {
            if (s.startsWith("ssd")) return Math.min(w, h) / Double.parseDouble(s.substring(3));
            if (s.startsWith("wd")) return w / Double.parseDouble(s.substring(2));
            if (s.startsWith("hd")) return h / Double.parseDouble(s.substring(2));
            return Double.parseDouble(s);
        } catch (NumberFormatException e) { return 0; }
    }
    /** A guide formula; angles are in 60,000ths of a degree. */
    static double eval(String f, Map<String, Double> v, double w, double h) {
        if (f == null) return 0;
        String[] t = f.trim().split("\\s+");
        double x = t.length > 1 ? value(t[1], v, w, h) : 0, y = t.length > 2 ? value(t[2], v, w, h) : 0, z = t.length > 3 ? value(t[3], v, w, h) : 0;
        switch (t[0]) {
            case "*/": return z == 0 ? 0 : x * y / z;
            case "+-": return x + y - z;
            case "+/": return z == 0 ? 0 : (x + y) / z;
            case "?:": return x > 0 ? y : z;
            case "abs": return Math.abs(x);
            case "at2": return Math.toDegrees(Math.atan2(y, x)) * 60000;
            case "cat2": return x * Math.cos(Math.atan2(z, y));
            case "cos": return x * Math.cos(Math.toRadians(y / 60000));
            case "max": return Math.max(x, y);
            case "min": return Math.min(x, y);
            case "mod": return Math.sqrt(x * x + y * y + z * z);
            case "pin": return y < x ? x : y > z ? z : y;
            case "sat2": return x * Math.sin(Math.atan2(z, y));
            case "sin": return x * Math.sin(Math.toRadians(y / 60000));
            case "sqrt": return Math.sqrt(Math.max(0, x));
            case "tan": return x * Math.tan(Math.toRadians(y / 60000));
            case "val": return x;
            default: return 0;
        }
    }
    /** All guides: the definition's adjust values (the shape's own over them), then its guides, in order. */
    static Map<String, Double> guides(Element def, Element own, double w, double h) {
        HashMap<String, Double> v = new HashMap<>();
        for (Element gd : kids(kid(def, "avLst"))) v.put(at(gd, "name"), eval(at(gd, "fmla"), v, w, h));
        for (Element gd : kids(kid(own, "avLst"))) if (at(gd, "name") != null) v.put(at(gd, "name"), eval(at(gd, "fmla"), v, w, h));
        for (Element gd : kids(kid(def, "gdLst"))) v.put(at(gd, "name"), eval(at(gd, "fmla"), v, w, h));
        return v;
    }

    // ---------- paths ----------
    private void build(Element def, Element own, RectF r) {
        final double E = Slides.EMU, w = r.width() * E, h = r.height() * E;
        Map<String, Double> v = guides(def, own, w, h);
        Element tr = kid(def, "rect");
        text = tr == null ? new RectF(r) : new RectF(r.left + (float) (value(at(tr, "l"), v, w, h) / E), r.top + (float) (value(at(tr, "t"), v, w, h) / E),
                r.left + (float) (value(at(tr, "r"), v, w, h) / E), r.top + (float) (value(at(tr, "b"), v, w, h) / E));
        if (text.width() < 0 || text.height() < 0 || Float.isNaN(text.left + text.top + text.right + text.bottom)) text = new RectF(r);
        for (Element pa : kids(kid(def, "pathLst"))) {
            Part part = new Part();
            String fill = at(pa, "fill"), stroke = at(pa, "stroke");
            part.fill = fill == null || fill.equals("norm") ? 1 : fill.equals("none") ? 0 : fill.equals("lighten") ? 2 : fill.equals("lightenLess") ? 3 : fill.equals("darken") ? 4 : fill.equals("darkenLess") ? 5 : 1;
            part.stroke = !"0".equals(stroke) && !"false".equals(stroke);
            double pw = Slides.num(at(pa, "w"), 0), ph = Slides.num(at(pa, "h"), 0);
            double sx = pw > 0 ? w / pw : 1, sy = ph > 0 ? h / ph : 1; // a path's own size: scaled to the shape
            double[] cur = {0, 0}; // in the path's units
            Path p = part.path;
            for (Element cmd : kids(pa)) {
                List<Element> pts = kids(cmd);
                double[] q = new double[pts.size() * 2];
                for (int i = 0; i < pts.size(); i++) { q[2 * i] = value(at(pts.get(i), "x"), v, w, h) * sx; q[2 * i + 1] = value(at(pts.get(i), "y"), v, w, h) * sy; }
                float cx = x(r, cur[0] * sx), cy = y(r, cur[1] * sy);
                switch (cmd.getLocalName()) {
                    case "moveTo":
                        if (q.length < 2) break;
                        p.moveTo(x(r, q[0]), y(r, q[1]));
                        if (part.stroke && head == null) head = new float[]{x(r, q[0]), y(r, q[1]), Float.NaN, Float.NaN};
                        cur[0] = q[0] / sx; cur[1] = q[1] / sy;
                        break;
                    case "lnTo":
                        if (q.length < 2) break;
                        p.lineTo(x(r, q[0]), y(r, q[1]));
                        ends(part, x(r, q[0]), y(r, q[1]), x(r, q[0]), y(r, q[1]), cx, cy);
                        cur[0] = q[0] / sx; cur[1] = q[1] / sy;
                        break;
                    case "quadBezTo":
                        if (q.length < 4) break;
                        p.quadTo(x(r, q[0]), y(r, q[1]), x(r, q[2]), y(r, q[3]));
                        ends(part, x(r, q[0]), y(r, q[1]), x(r, q[2]), y(r, q[3]), x(r, q[0]), y(r, q[1]));
                        cur[0] = q[2] / sx; cur[1] = q[3] / sy;
                        break;
                    case "cubicBezTo":
                        if (q.length < 6) break;
                        p.cubicTo(x(r, q[0]), y(r, q[1]), x(r, q[2]), y(r, q[3]), x(r, q[4]), y(r, q[5]));
                        ends(part, x(r, q[0]), y(r, q[1]), x(r, q[4]), y(r, q[5]), x(r, q[2]), y(r, q[3]));
                        cur[0] = q[4] / sx; cur[1] = q[5] / sy;
                        break;
                    case "arcTo": {
                        double wr = value(at(cmd, "wR"), v, w, h), hr = value(at(cmd, "hR"), v, w, h);
                        double st = value(at(cmd, "stAng"), v, w, h) / 60000, sw = value(at(cmd, "swAng"), v, w, h) / 60000;
                        arc(p, r, cur, wr, hr, st, sw, sx, sy, part);
                        break;
                    }
                    case "close": p.close(); if (part.stroke) closed = true; break;
                    default:
                }
            }
            parts.add(part);
        }
    }
    static float x(RectF r, double emu) { return r.left + (float) (emu / Slides.EMU); }
    static float y(RectF r, double emu) { return r.top + (float) (emu / Slides.EMU); }
    /** For arrowheads: the first point the line heads for from its start (once), and where it ends and the point it comes from there. */
    private void ends(Part part, float hx, float hy, float ex, float ey, float fx, float fy) {
        if (!part.stroke) return;
        if (head != null && Float.isNaN(head[2])) { head[2] = hx; head[3] = hy; }
        tail = new float[]{ex, ey, fx, fy};
    }
    /**
     * An arc from the current point: radii wr, hr; start and sweep angles in degrees, as seen on the ellipse drawn
     * (DrawingML's, not a circle's: turned into the angles on the circle the ellipse is stretched from).
     */
    private void arc(Path p, RectF r, double[] cur, double wr, double hr, double st, double sw, double sx, double sy, Part part) {
        st = Double.isFinite(st) ? st % 360 : 0; sw = Double.isNaN(sw) ? 0 : Math.max(-360, Math.min(360, sw)); // (a damaged file's: an arc is one turn at most)
        double ts = param(st, wr, hr), te = param(st + sw, wr, hr), d = te - ts, swr = Math.toRadians(sw), turn = 2 * Math.PI;
        if (Math.abs(d) < 1e-9) d = 0;
        if (swr >= 0) { while (d < -1e-9) d += turn; } else { while (d > 1e-9) d -= turn; }
        if (Math.abs(swr) > turn - 1e-9) d += Math.signum(swr) * turn; // a whole turn
        double ox = cur[0] - wr * Math.cos(ts), oy = cur[1] - hr * Math.sin(ts); // the ellipse's centre, in path units
        double ex = ox + wr * Math.cos(ts + d), ey = oy + hr * Math.sin(ts + d);
        if (wr * sx < 1e-6 || hr * sy < 1e-6 || d == 0) p.lineTo(x(r, ex * sx), y(r, ey * sy));
        else {
            RectF oval = new RectF(x(r, (ox - wr) * sx), y(r, (oy - hr) * sy), x(r, (ox + wr) * sx), y(r, (oy + hr) * sy));
            int n = (int) Math.ceil(Math.abs(d) / (Math.PI / 2) - 1e-9); // Android takes sweeps modulo 360 degrees: in quarter turns
            double step = d / Math.max(1, n);
            for (int k = 0; k < Math.max(1, n); k++) p.arcTo(oval, (float) Math.toDegrees(ts + k * step), (float) Math.toDegrees(step), false);
        }
        double a = ts + Math.signum(d) * .05, b = ts + d - Math.signum(d) * .05; // just after the start, just before the end
        ends(part, x(r, (ox + wr * Math.cos(a)) * sx), y(r, (oy + hr * Math.sin(a)) * sy), x(r, ex * sx), y(r, ey * sy), x(r, (ox + wr * Math.cos(b)) * sx), y(r, (oy + hr * Math.sin(b)) * sy));
        cur[0] = ex; cur[1] = ey;
    }
    /** A DrawingML arc angle (degrees, as seen on the ellipse) as the angle on the circle it is stretched from (radians). */
    static double param(double deg, double wr, double hr) {
        double a = Math.toRadians(deg);
        if (Math.abs(wr - hr) < 1e-9) return a;
        double t = Math.atan2(wr * Math.sin(a), hr * Math.cos(a));
        // the same turn as a: atan2 gives (-pi, pi]
        double k = Math.round((a - t) / (2 * Math.PI));
        return t + k * 2 * Math.PI;
    }
}
