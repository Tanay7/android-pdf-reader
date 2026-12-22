package io.github.tanay7.reader;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;

/**
 * Excel number formats for numbers that aren't dates or times: zeros and optional digits, decimals, thousands
 * separators and scaling, percentages, scientific notation, currency and other text around the number, and separate
 * formats for negative numbers and zero (an empty one shows nothing: "0;-0;;@" hides zeros). Rounds half away from
 * zero, as Excel does. Returns null for what it doesn't handle (dates, fractions, conditions), so the caller shows the
 * number as General. Pure Java (unit-tested).
 */
final class NumFmt {
    private NumFmt() { }

    /** The code of a built-in number format (Excel doesn't write these into the file), or null. */
    static String builtin(int id) {
        switch (id) {
            case 0: return "General"; case 1: return "0"; case 2: return "0.00"; case 3: return "#,##0"; case 4: return "#,##0.00";
            case 5: return "\"$\"#,##0_);(\"$\"#,##0)"; case 6: return "\"$\"#,##0_);[Red](\"$\"#,##0)";
            case 7: return "\"$\"#,##0.00_);(\"$\"#,##0.00)"; case 8: return "\"$\"#,##0.00_);[Red](\"$\"#,##0.00)";
            case 9: return "0%"; case 10: return "0.00%"; case 11: return "0.00E+00"; case 12: return "# ?/?"; case 13: return "# ??/??";
            case 14: return "m/d/yyyy"; case 15: return "d-mmm-yy"; case 16: return "d-mmm"; case 17: return "mmm-yy"; case 18: return "h:mm AM/PM";
            case 19: return "h:mm:ss AM/PM"; case 20: return "h:mm"; case 21: return "h:mm:ss"; case 22: return "m/d/yyyy h:mm";
            case 37: return "#,##0 ;(#,##0)"; case 38: return "#,##0 ;[Red](#,##0)"; case 39: return "#,##0.00;(#,##0.00)"; case 40: return "#,##0.00;[Red](#,##0.00)";
            case 41: return "_(* #,##0_);_(* (#,##0);_(* \"-\"_);_(@_)"; case 42: return "_(\"$\"* #,##0_);_(\"$\"* (#,##0);_(\"$\"* \"-\"_);_(@_)";
            case 43: return "_(* #,##0.00_);_(* (#,##0.00);_(* \"-\"??_);_(@_)"; case 44: return "_(\"$\"* #,##0.00_);_(\"$\"* (#,##0.00);_(\"$\"* \"-\"??_);_(@_)";
            case 45: return "mm:ss"; case 46: return "[h]:mm:ss"; case 47: return "mm:ss.0"; case 48: return "##0.0E+0"; case 49: return "@";
            default: return null;
        }
    }
    /** Whether a code shows numbers as General does (it has no number format of its own). */
    static boolean general(String code) { return code == null || code.isEmpty() || code.equalsIgnoreCase("General") || code.equals("@"); }

    /** The sections of a code (positive; negative; zero; text), split at ';' outside quotes, escapes and brackets. */
    static List<String> sections(String code) {
        ArrayList<String> out = new ArrayList<>(); StringBuilder s = new StringBuilder(); boolean q = false; int br = 0;
        for (int i = 0; i < code.length(); i++) {
            char c = code.charAt(i);
            if (q) { s.append(c); if (c == '"') q = false; continue; }
            if (c == '\\' && i + 1 < code.length()) { s.append(c).append(code.charAt(++i)); continue; }
            if (c == '"') q = true; else if (c == '[') br++; else if (c == ']') br = Math.max(0, br - 1);
            else if (c == ';' && br == 0) { out.add(s.toString()); s.setLength(0); continue; }
            s.append(c);
        }
        out.add(s.toString());
        return out;
    }

    /** v as the code shows it, or null when the code is General, a date or time, or something this doesn't handle. */
    static String format(double v, String code) {
        if (general(code) || !Double.isFinite(v)) return null;
        Fmt[] f = read(code);
        boolean neg = v < 0;
        Fmt s = neg && f.length > 1 ? f[1] : v == 0 && f.length > 2 ? f[2] : f[0];
        String r = s == null ? null : s.apply(Math.abs(v));
        if (r == null) return null;
        r = r.trim();
        return neg && f.length == 1 && s != NOTHING ? "-" + r : r; // one section: negative numbers get a minus sign before everything
    }
    /** The sections of a code (not General), read; kept, as a workbook's cells share a few codes. */
    private static Fmt[] read(String code) {
        Fmt[] f = CACHE.get(code);
        if (f == null) {
            List<String> sec = sections(code);
            int n = sec.size();
            f = new Fmt[n > 1 && n <= 4 && sec.get(n - 1).indexOf('@') >= 0 ? n - 1 : n]; // the last one, with an @, is for text: "0.00;@" has one for numbers
            for (int i = 0; i < f.length; i++) { String x = sec.get(i).trim(); f[i] = x.isEmpty() ? NOTHING : general(x) ? null : compile(sec.get(i)); }
            if (CACHE.size() > 256) CACHE.clear(); // a workbook has few codes; many files, more
            CACHE.put(code, f);
        }
        return f;
    }
    /** Whether a code shows numbers as percentages: 0.125 as 12.5% (a % of its own, not one in quotes, which is only text). */
    static boolean percent(String code) {
        if (general(code)) return false;
        Fmt f = read(code)[0];
        return f != null && !f.none && f.fixed == null && f.pct > 0;
    }
    /** Codes read before: each section's Fmt (null: General). Read once per code, as a workbook's cells share a few. */
    private static final java.util.concurrent.ConcurrentHashMap<String, Fmt[]> CACHE = new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.regex.Pattern COLOR = java.util.regex.Pattern.compile("(?i)red|black|blue|cyan|green|magenta|white|yellow|colou?r\\s*\\d+");

    /** A section of a code, read: its tokens and where the digits go. kind: L text, D digit placeholder (0 # ?), P decimal point, C comma, % percent, E exponent (text: its sign). */
    private static final class Fmt {
        boolean none; String fixed; char[] k; String[] t, out; int pct, exp, scale, intZeros; int[] ip, fp, ep; boolean group;
        /** a (not negative) as this section shows it; null if the section is one this doesn't handle. */
        String apply(double a) {
            if (none) return null;
            if (fixed != null) return fixed;
            String[] out = this.out.clone();
            BigDecimal x = new BigDecimal(Double.toString(a)).movePointRight(2 * pct).movePointLeft(3 * scale);
            int fracMax = fp.length;
            String ints, frac;
            if (exp >= 0) {
                int intPh = Math.max(1, ip.length), e = x.signum() == 0 ? 0 : x.precision() - x.scale() - 1;
                if (intPh > 1) e = Math.floorDiv(e, intPh) * intPh; // "##0.0E+0": exponents in steps of three
                BigDecimal m = x.movePointLeft(e).setScale(fracMax, RoundingMode.HALF_UP);
                if (x.signum() != 0 && m.compareTo(BigDecimal.TEN.pow(intPh)) >= 0) { e += intPh; m = x.movePointLeft(e).setScale(fracMax, RoundingMode.HALF_UP); }
                String p = m.toPlainString(); int dot = p.indexOf('.');
                ints = dot < 0 ? p : p.substring(0, dot); frac = dot < 0 ? "" : p.substring(dot + 1);
                int expZeros = 0; for (int i : ep) if (t[i].equals("0")) expZeros++;
                String ed = String.valueOf(Math.abs(e));
                while (ed.length() < expZeros) ed = "0" + ed;
                out[exp] = "E" + (e < 0 ? "-" : t[exp].equals("+") ? "+" : "") + ed;
                for (int i : ep) out[i] = "";
            } else {
                String p = x.setScale(fracMax, RoundingMode.HALF_UP).toPlainString(); int dot = p.indexOf('.');
                ints = dot < 0 ? p : p.substring(0, dot); frac = dot < 0 ? "" : p.substring(dot + 1);
            }
            if (ints.equals("0") && intZeros == 0) ints = ""; // "#.##": no leading zero
            if (group) {
                StringBuilder g = new StringBuilder(ints);
                while (g.length() < intZeros) g.insert(0, '0');
                for (int i = g.length() - 3; i > 0; i -= 3) g.insert(i, ',');
                for (int j = 0; j < ip.length; j++) out[ip[j]] = j == 0 ? g.toString() : "";
            } else { // right to left: "000-000-0000" puts each digit in its place; the first placeholder takes what is left
                int di = ints.length();
                for (int j = ip.length - 1; j >= 0; j--) {
                    char ph = t[ip[j]].charAt(0);
                    if (di > 0) { out[ip[j]] = j == 0 ? ints.substring(0, di) : String.valueOf(ints.charAt(di - 1)); di = j == 0 ? 0 : di - 1; }
                    else out[ip[j]] = ph == '0' ? "0" : ph == '?' ? " " : "";
                }
            }
            boolean trailing = true; // optional decimals: trailing zeros go ("#"), or become spaces ("?")
            for (int j = fp.length - 1; j >= 0; j--) {
                char ph = t[fp[j]].charAt(0), d = j < frac.length() ? frac.charAt(j) : '0';
                if (trailing && d == '0' && ph != '0') out[fp[j]] = ph == '?' ? " " : "";
                else { out[fp[j]] = String.valueOf(d); trailing = false; }
            }
            return String.join("", out);
        }
    }
    /** An empty section: such numbers aren't shown. */
    private static final Fmt NOTHING = new Fmt();
    static { NOTHING.fixed = ""; }
    /** A section read into its tokens; Fmt.none for what this doesn't handle (text, fractions, dates and times, conditions). */
    private static Fmt compile(String s) {
        Fmt f = new Fmt();
        ArrayList<Character> k = new ArrayList<>(); ArrayList<String> t = new ArrayList<>();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '"') { int e = s.indexOf('"', i + 1); if (e < 0) e = s.length(); k.add('L'); t.add(s.substring(i + 1, e)); i = e; }
            else if (c == '\\' && i + 1 < s.length()) { k.add('L'); t.add(String.valueOf(s.charAt(++i))); }
            else if (c == '_' && i + 1 < s.length()) { k.add('L'); t.add(" "); i++; } // the width of the next character
            else if (c == '*' && i + 1 < s.length()) i++; // fill the cell with the next character: nothing here
            else if (c == '[') {
                int e = s.indexOf(']', i);
                if (e < 0) { f.none = true; return f; }
                String b = s.substring(i + 1, e); i = e;
                if (b.startsWith("$")) { int dash = b.indexOf('-'); k.add('L'); t.add(b.substring(1, dash < 0 ? b.length() : dash)); } // [$€-407]: the currency
                else if (!COLOR.matcher(b).matches()) { f.none = true; return f; } // conditions, elapsed time
            }
            else if (c == '0' || c == '#' || c == '?') { k.add('D'); t.add(String.valueOf(c)); }
            else if (c == '.') { k.add('P'); t.add("."); }
            else if (c == ',') { k.add('C'); t.add(","); }
            else if (c == '%') { k.add('%'); t.add("%"); }
            else if ((c == 'E' || c == 'e') && i + 1 < s.length() && (s.charAt(i + 1) == '+' || s.charAt(i + 1) == '-')) { k.add('E'); t.add(String.valueOf(s.charAt(++i))); }
            else if (c == '@' || c == '/' || "dmyhsDMYHSgGbBnN".indexOf(c) >= 0) { f.none = true; return f; } // text, fractions, dates and times, General
            else { k.add('L'); t.add(String.valueOf(c)); }
        }
        int n = k.size(), first = k.indexOf('D'), last = k.lastIndexOf('D');
        String[] out = new String[n];
        for (int i = 0; i < n; i++) out[i] = k.get(i) == 'L' || k.get(i) == '%' ? t.get(i) : k.get(i) == 'C' ? "," : k.get(i) == 'P' ? "." : "";
        int pct = 0; for (char x : k) if (x == '%') pct++;
        if (first < 0) { f.fixed = String.join("", out); return f; } // no digits: only its text (a zero shown as "-")
        int point = -1, exp = -1;
        for (int i = first; i < n && (i <= last || i == last + 1); i++) {
            if (k.get(i) == 'E' && exp < 0) exp = i;
            if (k.get(i) == 'P' && point < 0 && exp < 0) point = i;
        }
        int intEnd = point >= 0 ? point : exp >= 0 ? exp : last + 1, fracEnd = exp >= 0 ? exp : last + 1;
        ArrayList<Integer> ip = new ArrayList<>(), fp = new ArrayList<>(), ep = new ArrayList<>();
        for (int i = first; i <= last; i++) if (k.get(i) == 'D') (i < intEnd ? ip : i < fracEnd ? fp : ep).add(i);
        boolean group = false; int scale = 0;
        for (int i = first; i < intEnd; i++) {
            if (k.get(i) != 'C') continue;
            boolean digitAfter = false;
            for (int j = i + 1; j < intEnd; j++) if (k.get(j) == 'D') { digitAfter = true; break; }
            if (digitAfter) group = true; else scale++; // "#,##0" groups; "0," divides by a thousand
            out[i] = "";
        }
        for (int i = last + 1; i < n && k.get(i) != 'L' && k.get(i) != '%'; i++) if (k.get(i) == 'C') { scale++; out[i] = ""; } // "0.0,," divides by a million
        if (point >= 0 && point > last) out[point] = "."; // "0." keeps its point
        int intZeros = 0; for (int i : ip) if (t.get(i).equals("0")) intZeros++;
        f.k = new char[n]; for (int i = 0; i < n; i++) f.k[i] = k.get(i);
        f.t = t.toArray(new String[0]); f.out = out; f.pct = pct; f.exp = exp; f.scale = scale; f.intZeros = intZeros; f.group = group;
        f.ip = ip.stream().mapToInt(Integer::intValue).toArray(); f.fp = fp.stream().mapToInt(Integer::intValue).toArray(); f.ep = ep.stream().mapToInt(Integer::intValue).toArray();
        return f;
    }
}
