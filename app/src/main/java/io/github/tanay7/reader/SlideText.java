package io.github.tanay7.reader;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Text editing of a PowerPoint text box or table cell (a DrawingML txBody, as XML text). Its paragraphs are lines;
 * a line that changed is written back into its own paragraph, and only the characters that changed are touched, so
 * the runs' formatting, fields and the paragraph's properties stay. A line added gets the formatting of the line
 * before it; a deleted line's paragraph goes (a text box keeps one, empty). A line break inside a paragraph (a:br)
 * shows as Word.BREAK.
 */
final class SlideText {
    private SlideText() {}
    static final char BREAK = Word.BREAK;
    private static final Pattern P = Pattern.compile("<([\\w.-]+:)?p(?=[\\s/>])"), CHILD = Pattern.compile("<([\\w.-]+:)?([\\w.-]+)(?=[\\s/>])");

    /** A piece of a paragraph: a run (text with its rPr), a break, a field (its text replaceable), or anything else (kept, no text). */
    static final class Item {
        final int kind; String xml, rpr, text; // kind: 0 run, 1 break, 2 field, 3 other
        Item(int kind, String xml, String rpr, String text) { this.kind = kind; this.xml = xml; this.rpr = rpr; this.text = text; }
        int length() { return kind == 1 ? 1 : kind == 3 ? 0 : text.length(); }
    }
    /** A paragraph: its open tag, prefix ("a:"), properties, pieces, end properties. */
    static final class Para {
        String open, pre, ppr = "", end = ""; final List<Item> items = new ArrayList<>();
        String text() { StringBuilder b = new StringBuilder(); for (Item i : items) b.append(i.kind == 1 ? String.valueOf(BREAK) : i.kind == 3 ? "" : i.text); return b.toString(); }
        String xml() {
            StringBuilder b = new StringBuilder(open).append(ppr);
            for (Item i : items) {
                if (i.kind == 0) b.append('<').append(pre).append("r>").append(i.rpr).append('<').append(pre).append("t>").append(SheetSave.xml(i.text, false)).append("</").append(pre).append("t></").append(pre).append("r>");
                else if (i.kind == 2) b.append(i.xml.replaceFirst("(?s)(<" + Pattern.quote(pre) + "t(?:\\s[^>]*)?>).*?(</" + Pattern.quote(pre) + "t>)", "$1" + Matcher.quoteReplacement(SheetSave.xml(i.text, false)) + "$2"));
                else b.append(i.xml);
            }
            return b.append(end).append("</").append(pre).append("p>").toString();
        }
    }

    /** Where a txBody's paragraphs are: {start, end} of each. */
    static List<int[]> paras(String tx) {
        ArrayList<int[]> out = new ArrayList<>();
        Matcher m = P.matcher(tx);
        for (int at = 0; m.find(at); ) {
            String name = (m.group(1) == null ? "" : m.group(1)) + "p"; int e = Word.end(tx, m.start(), name);
            out.add(new int[]{m.start(), e}); at = e;
        }
        return out;
    }
    static Para parse(String p) {
        Para q = new Para(); Matcher h = P.matcher(p); h.find();
        q.pre = h.group(1) == null ? "" : h.group(1);
        int gt = p.indexOf('>'); boolean empty = p.charAt(gt - 1) == '/';
        q.open = empty ? p.substring(0, gt - 1).stripTrailing() + ">" : p.substring(0, gt + 1);
        if (empty) return q;
        int close = p.lastIndexOf("</"); Matcher m = CHILD.matcher(p);
        for (int at = gt + 1; at < close; ) {
            int lt = p.indexOf('<', at); if (lt < 0 || lt >= close) break;
            if (!m.find(lt) || m.start() != lt) { at = p.indexOf('>', lt) + 1; if (at <= 0) break; continue; } // a comment or the like
            String name = (m.group(1) == null ? "" : m.group(1)) + m.group(2), local = m.group(2); int e = Word.end(p, lt, name);
            String x = p.substring(lt, e);
            switch (local) {
                case "pPr": q.ppr = x; break;
                case "endParaRPr": q.end = x; break;
                case "r": q.items.add(new Item(0, x, Word.child(x, (m.group(1) == null ? "" : m.group(1)) + "rPr"), text(x, q.pre))); break;
                case "br": q.items.add(new Item(1, x, Word.child(x, (m.group(1) == null ? "" : m.group(1)) + "rPr"), null)); break;
                case "fld": q.items.add(new Item(2, x, null, text(x, q.pre))); break;
                default: q.items.add(new Item(3, x, null, null));
            }
            at = e;
        }
        for (Item i : q.items) if (i.kind == 0 && i.rpr == null) i.rpr = "";
        return q;
    }
    /** The text of a run or field: its a:t, unescaped. */
    static String text(String x, String pre) {
        Matcher t = Pattern.compile("(?s)<" + Pattern.quote(pre) + "t(?:\\s[^>]*)?>(.*?)</" + Pattern.quote(pre) + "t>").matcher(x);
        return t.find() ? Docs.unescape(t.group(1)) : "";
    }
    /** A run's properties made from a paragraph's end properties (a:endParaRPr becomes a:rPr). */
    static String endToRun(String end, String pre) {
        if (end.isEmpty()) return "";
        return end.replaceFirst("^<" + Pattern.quote(pre) + "endParaRPr", "<" + Matcher.quoteReplacement(pre) + "rPr").replaceFirst("</" + Pattern.quote(pre) + "endParaRPr>$", "</" + Matcher.quoteReplacement(pre) + "rPr>");
    }

    /** A text body's paragraphs as lines. */
    static String lines(String tx) {
        StringBuilder b = new StringBuilder(); boolean first = true;
        for (int[] a : paras(tx)) { if (!first) b.append('\n'); first = false; b.append(parse(tx.substring(a[0], a[1])).text()); }
        return b.toString();
    }

    /** The text body with its lines changed to edited (see the class). */
    static String apply(String tx, String edited) {
        List<int[]> at = paras(tx);
        if (at.isEmpty()) { // no paragraph to take a look from: plain ones of its own
            Matcher h = CHILD.matcher(tx); if (!h.find()) return tx;
            String pre = h.group(1) != null && !h.group(1).equals("p:") ? h.group(1) : "a:", name = (h.group(1) == null ? "" : h.group(1)) + h.group(2);
            StringBuilder body = new StringBuilder();
            for (String l : Word.clean(edited).split("\n", -1)) {
                body.append('<').append(pre).append("p>");
                if (!l.isEmpty()) body.append('<').append(pre).append("r><").append(pre).append("t>").append(SheetSave.xml(l.replace(BREAK, ' '), false)).append("</").append(pre).append("t></").append(pre).append("r>");
                body.append("</").append(pre).append("p>");
            }
            if (tx.endsWith("/>")) return tx.substring(0, tx.length() - 2).stripTrailing() + ">" + body + "</" + name + ">";
            int c = tx.lastIndexOf("</");
            return tx.substring(0, c) + body + tx.substring(c);
        }
        int n = at.size(); String[] px = new String[n], old = new String[n];
        for (int i = 0; i < n; i++) { px[i] = tx.substring(at.get(i)[0], at.get(i)[1]); old[i] = parse(px[i]).text(); }
        String[] nw = Word.clean(edited).split("\n", -1);
        int m = nw.length;
        String[] put = new String[n]; boolean[] del = new boolean[n];
        @SuppressWarnings({"unchecked", "rawtypes"}) ArrayList<String>[] after = new ArrayList[n + 1];
        int a = 0; while (a < n && a < m && old[a].equals(nw[a])) a++;
        int b = 0; while (b < n - a && b < m - a && old[n - 1 - b].equals(nw[m - 1 - b])) b++;
        int i0 = a, j0 = a;
        for (int[] q : Word.same(old, a, n - b, nw, a, m - b)) {
            int k = Math.min(q[0] - i0, q[1] - j0);
            for (int t = 0; t < k; t++) put[i0 + t] = nw[j0 + t];
            int to = k > 0 ? i0 + k : i0;
            for (int j = j0 + k; j < q[1]; j++) (after[to] != null ? after[to] : (after[to] = new ArrayList<>())).add(nw[j]);
            for (int i = i0 + k; i < q[0]; i++) del[i] = true;
            i0 = q[0] + 1; j0 = q[1] + 1;
        }
        StringBuilder o = new StringBuilder(); int kept = 0;
        for (int i = 0; i < n; i++) {
            if (i == 0 && after[0] != null) for (String s : after[0]) { o.append(fresh(px[0], s)); kept++; }
            if (!del[i]) { o.append(put[i] != null ? edit(px[i], put[i]) : px[i]); kept++; }
            if (after[i + 1] != null) for (String s : after[i + 1]) { o.append(fresh(px[i], s)); kept++; }
        }
        if (kept == 0) o.append(fresh(px[0], "")); // a text body holds at least one paragraph
        return tx.substring(0, at.get(0)[0]) + o + tx.substring(at.get(n - 1)[1]);
    }
    /** A new paragraph holding s, formatted as paragraph ref and its first run. */
    static String fresh(String ref, String s) {
        Para r = parse(ref), q = new Para(); q.open = r.open; q.pre = r.pre; q.ppr = r.ppr; q.end = r.end;
        String rpr = endToRun(r.end, r.pre); for (Item i : r.items) if (i.kind == 0) { rpr = i.rpr; break; }
        put(q, 0, s, rpr);
        return q.xml();
    }
    /** Paragraph p with its text changed to now: the characters between what both share at the start and end. */
    static String edit(String p, String now) {
        Para q = parse(p); String old = q.text();
        if (old.equals(now)) return p;
        if ((long) old.length() * now.length() <= 4_000_000) return align(q, old, now).xml();
        int[] d = Word.changed(old, now); int d0 = d[0], d1 = d[1]; String ins = now.substring(d0, now.length() - (old.length() - d1));
        // what is deleted; replaced text goes where the old text started (into that run)
        int off = 0; ArrayList<Item> keep = new ArrayList<>(); Item rep = null; int repAt = 0;
        for (Item i : q.items) {
            int len = i.length(), s = off, e = off + len; off = e;
            if (rep == null && d1 > d0 && i.kind == 0 && s <= d0 && d0 < e) { rep = i; repAt = d0 - s; }
            if (len == 0 || e <= d0 || s >= d1) { keep.add(i); continue; }
            if (i.kind == 1) continue; // a break deleted
            i.text = i.text.substring(0, Math.max(0, d0 - s)) + i.text.substring(Math.min(len, d1 - s));
            if (!i.text.isEmpty() || (ins.length() > 0 && i.kind == 0)) keep.add(i);
        }
        q.items.clear(); q.items.addAll(keep);
        if (!ins.isEmpty()) {
            String rpr = endToRun(q.end, q.pre);
            for (Item i : q.items) if (i.kind == 0) { rpr = i.rpr; break; }
            if (rep != null && q.items.contains(rep)) put(q, q.items.indexOf(rep), repAt, ins); else put(q, d0, ins, rpr);
        }
        q.items.removeIf(i -> i.kind == 0 && i.text.isEmpty());
        return q.xml();
    }
    /**
     * Paragraph q with its text changed from old to now character by character (the longest run of characters both
     * share stays in its own runs): typed text joins the run of the character before it (else after it), a typed break
     * becomes an a:br, pieces without text stay where they were.
     */
    static Para align(Para q, String old, String now) {
        int n = old.length(), m = now.length();
        int[] L = new int[(n + 1) * (m + 1)];
        for (int i = n - 1; i >= 0; i--) for (int j = m - 1; j >= 0; j--)
            L[i * (m + 1) + j] = old.charAt(i) == now.charAt(j) ? L[(i + 1) * (m + 1) + j + 1] + 1 : Math.max(L[(i + 1) * (m + 1) + j], L[i * (m + 1) + j + 1]);
        Item[] owner = new Item[n]; int off = 0;
        for (Item it : q.items) { for (int k = 0; k < it.length(); k++) owner[off + k] = it; off += it.length(); }
        ArrayList<int[]> ops = new ArrayList<>(); // {0 kept, old index, new index} {1 deleted, old index} {2 typed, new index}
        for (int i = 0, j = 0; i < n || j < m; ) {
            if (i < n && j < m && old.charAt(i) == now.charAt(j)) ops.add(new int[]{0, i++, j++});
            else if (j < m && (i >= n || L[i * (m + 1) + j + 1] >= L[(i + 1) * (m + 1) + j])) ops.add(new int[]{2, -1, j++});
            else ops.add(new int[]{1, i++, -1});
        }
        // a short match inside a change is part of the change (a word replaced keeps no stray letters of the old one)
        for (int k = 0; k < ops.size(); ) {
            if (ops.get(k)[0] != 0) { k++; continue; }
            int e = k; while (e < ops.size() && ops.get(e)[0] == 0) e++;
            if (e - k < 3 && k > 0 && e < ops.size()) {
                ArrayList<int[]> rep = new ArrayList<>();
                for (int t = k; t < e; t++) rep.add(new int[]{1, ops.get(t)[1], -1});
                for (int t = k; t < e; t++) rep.add(new int[]{2, -1, ops.get(t)[2]});
                for (int t = k; t < e; t++) ops.remove(k);
                ops.addAll(k, rep); k += rep.size();
            } else k = e;
        }
        // what each output character is: {owner item, char} kept, {rPr, char} typed; and the pieces without text, where they were
        String fallback = endToRun(q.end, q.pre); for (Item it : q.items) if (it.kind == 0) { fallback = it.rpr; break; }
        ArrayList<Object[]> out = new ArrayList<>();
        ArrayList<Item> zero = new ArrayList<>(); ArrayList<Integer> zeroAt = new ArrayList<>(); off = 0;
        for (Item it : q.items) { if (it.length() == 0) { zero.add(it); zeroAt.add(off); } off += it.length(); }
        int zi = 0, oldAt = 0;
        for (int k = 0; k < ops.size(); ) {
            int[] o = ops.get(k);
            if (o[0] == 0) {
                while (zi < zero.size() && zeroAt.get(zi) <= o[1]) out.add(new Object[]{zero.get(zi++)});
                out.add(new Object[]{owner[o[1]], now.charAt(o[2])}); oldAt = o[1] + 1; k++; continue;
            }
            int e = k; while (e < ops.size() && ops.get(e)[0] != 0) e++; // a change: what it deletes and types
            String r = null;
            for (int t = k; t < e && r == null; t++) { // replaced: the old text's look (a break's own, if it has one)
                Item w = ops.get(t)[0] == 1 ? owner[ops.get(t)[1]] : null;
                if (w != null && (w.kind == 0 || w.kind == 1 && w.rpr != null && !w.rpr.isEmpty())) r = w.kind == 1 ? w.rpr.replace("<" + q.pre + "rPr", "<" + q.pre + "rPr") : w.rpr;
            }
            for (int t = out.size() - 1; t >= 0 && r == null; t--) { Object[] x = out.get(t); if (x.length == 2 && x[0] instanceof Item && ((Item) x[0]).kind == 0) r = ((Item) x[0]).rpr; }
            for (int t = e; t < ops.size() && r == null; t++) if (ops.get(t)[0] == 0 && owner[ops.get(t)[1]].kind == 0) r = owner[ops.get(t)[1]].rpr;
            if (r == null) r = fallback;
            for (int t = k; t < e; t++) {
                int[] x = ops.get(t);
                if (x[0] == 1) { while (zi < zero.size() && zeroAt.get(zi) <= x[1]) out.add(new Object[]{zero.get(zi++)}); oldAt = x[1] + 1; }
                else out.add(new Object[]{r, now.charAt(x[2])});
            }
            k = e;
        }
        while (zi < zero.size()) out.add(new Object[]{zero.get(zi++)});
        Para p = new Para(); p.open = q.open; p.pre = q.pre; p.ppr = q.ppr; p.end = q.end;
        java.util.Set<Item> fields = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        Item cur = null, curField = null;
        for (Object[] o : out) {
            if (o.length == 1) { p.items.add((Item) o[0]); cur = null; continue; }
            char c = (char) o[1];
            if (c == BREAK) { // a break kept, or typed
                if (o[0] instanceof Item && ((Item) o[0]).kind == 1) p.items.add((Item) o[0]);
                else { String r = o[0] instanceof String ? (String) o[0] : ((Item) o[0]).kind == 0 ? ((Item) o[0]).rpr : ""; p.items.add(new Item(1, "<" + q.pre + "br>" + r + "</" + q.pre + "br>", null, null)); }
                cur = null; continue;
            }
            Item from = o[0] instanceof Item ? (Item) o[0] : null; boolean field = from != null && from.kind == 2;
            String rpr = from == null ? (String) o[0] : field ? Word.child(from.xml, q.pre + "rPr") : from.rpr;
            if (cur != null && (field ? curField == from : curField == null && rpr.equals(cur.rpr))) { cur.text += c; continue; }
            if (field && fields.add(from)) { cur = new Item(2, from.xml, null, String.valueOf(c)); curField = from; } // a field's text, kept in it
            else { cur = new Item(0, null, rpr == null ? "" : rpr, String.valueOf(c)); curField = null; }          // a run (a field's text after it was split: a run of its look)
            p.items.add(cur);
        }
        return p;
    }

    /**
     * How now is made from old, character by character, as align does it: {for each character of now (and one past its
     * end), the character of old it takes its look from; for each character of old (and one past its end), where it
     * is in now (a deleted one: where the text after it is)}.
     */
    static int[][] map(String old, String now) {
        int n = old.length(), m = now.length();
        if ((long) n * m > 16_000_000) throw new IllegalArgumentException("too much text to compare");
        int[] L = new int[(n + 1) * (m + 1)];
        for (int i = n - 1; i >= 0; i--) for (int j = m - 1; j >= 0; j--)
            L[i * (m + 1) + j] = old.charAt(i) == now.charAt(j) ? L[(i + 1) * (m + 1) + j + 1] + 1 : Math.max(L[(i + 1) * (m + 1) + j], L[i * (m + 1) + j + 1]);
        ArrayList<int[]> ops = new ArrayList<>();
        for (int i = 0, j = 0; i < n || j < m; ) {
            if (i < n && j < m && old.charAt(i) == now.charAt(j)) ops.add(new int[]{0, i++, j++});
            else if (j < m && (i >= n || L[i * (m + 1) + j + 1] >= L[(i + 1) * (m + 1) + j])) ops.add(new int[]{2, -1, j++});
            else ops.add(new int[]{1, i++, -1});
        }
        for (int k = 0; k < ops.size(); ) { // a short match inside a change is part of the change
            if (ops.get(k)[0] != 0) { k++; continue; }
            int e = k; while (e < ops.size() && ops.get(e)[0] == 0) e++;
            if (e - k < 3 && k > 0 && e < ops.size()) {
                ArrayList<int[]> rep = new ArrayList<>();
                for (int t = k; t < e; t++) rep.add(new int[]{1, ops.get(t)[1], -1});
                for (int t = k; t < e; t++) rep.add(new int[]{2, -1, ops.get(t)[2]});
                for (int t = k; t < e; t++) ops.remove(k);
                ops.addAll(k, rep); k += rep.size();
            } else k = e;
        }
        int[] src = new int[m + 1], at = new int[n + 1]; src[m] = n;
        int prev = -1;
        for (int k = 0; k < ops.size(); ) {
            int[] o = ops.get(k);
            if (o[0] == 0) { src[o[2]] = o[1]; at[o[1]] = o[2]; prev = o[1]; k++; continue; }
            int e = k; while (e < ops.size() && ops.get(e)[0] != 0) e++;
            int from = -1; for (int t = k; t < e && from < 0; t++) if (ops.get(t)[0] == 1) from = ops.get(t)[1]; // replaced: the old text's look
            if (from < 0) from = prev >= 0 ? prev : e < ops.size() ? ops.get(e)[1] : n > 0 ? n - 1 : 0;
            int next = e < ops.size() ? ops.get(e)[2] : m;
            for (int t = k; t < e; t++) { int[] x = ops.get(t); if (x[0] == 2) src[x[2]] = from; else at[x[1]] = next; }
            k = e;
        }
        at[n] = m;
        return new int[][]{src, at};
    }

    /** Text s put into paragraph q at character at: into the run there (the one before it, else after it), else a run of its own with rpr; breaks as a:br. */
    static void put(Para q, int at, String s, String rpr) { put(q, -1, 0, at, s, rpr); }
    /** s put into run target of q at character where of its text. */
    static void put(Para q, int target, int where, String s) { put(q, target, where, 0, s, ""); }
    static void put(Para q, int target, int where, int at, String s, String rpr) {
        int off = 0;
        for (int k = 0; k < q.items.size() && target < 0; k++) { Item i = q.items.get(k); int len = i.length(); if (i.kind == 0 && off < at && at <= off + len) { target = k; where = at - off; } off += len; }
        off = 0;
        for (int k = 0; k < q.items.size() && target < 0; k++) { Item i = q.items.get(k); if (i.kind == 0 && off == at) { target = k; where = 0; } off += i.length(); }
        int pos = 0; // where a run of its own goes: after the pieces before at
        if (target < 0) { off = 0; for (Item i : q.items) { if (off >= at) break; off += i.length(); pos++; } }
        Item t = target >= 0 ? q.items.get(target) : null;
        String r = t != null ? t.rpr : rpr, before = t != null ? t.text.substring(0, where) : "", after = t != null ? t.text.substring(where) : "";
        String[] parts = (before + s + after).split(String.valueOf(BREAK), -1);
        ArrayList<Item> made = new ArrayList<>();
        for (int k = 0; k < parts.length; k++) {
            if (k > 0) made.add(new Item(1, "<" + q.pre + "br>" + r.replaceFirst("^<" + Pattern.quote(q.pre) + "rPr(?=[\\s/>])", "<" + Matcher.quoteReplacement(q.pre) + "rPr") + "</" + q.pre + "br>", null, null));
            if (!parts[k].isEmpty() || k == 0 && parts.length == 1) made.add(new Item(0, null, r, parts[k]));
        }
        if (t != null) { q.items.remove(target); q.items.addAll(target, made); } else q.items.addAll(Math.min(pos, q.items.size()), made);
    }
}
