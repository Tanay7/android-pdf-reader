package io.github.tanay7.reader;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.zip.GZIPInputStream;
import org.junit.Test;

/**
 * Old Office files, e-mail and saved web pages, FictionBook, Kindle and Palm books, and telling file types apart.
 * The .xls and .ppt files were made by LibreOffice from openpyxl and python-pptx files; the e-mails and the saved page
 * by Python's email package; the Kindle, Palm and FictionBook books by calibre (book.* from sample.epub). Outlook
 * messages are built here, in a Compound File written as Office does (small streams in the mini stream).
 */
public class MoreDocsTest {
    static byte[] res(String n) throws IOException {
        try (InputStream in = MoreDocsTest.class.getResourceAsStream("/docs/" + n)) {
            byte[] b = in.readAllBytes();
            return n.endsWith(".gz") ? new GZIPInputStream(new ByteArrayInputStream(b)).readAllBytes() : b;
        }
    }
    /** As the viewer reads a file: the kind from the name and the first bytes, then the content. */
    static Docs.Out read(String name, byte[] b) throws IOException {
        BufferedInputStream in = new BufferedInputStream(new ByteArrayInputStream(b));
        String n = name.replaceAll("\\.gz$", "");
        return Docs.read(Docs.kind(in, n.substring(n.lastIndexOf('.') + 1)), in);
    }
    static Docs.Out read(String name) throws IOException { return read(name, res(name)); }
    static String kind(String name, String content) throws IOException { return Docs.kind(new BufferedInputStream(new ByteArrayInputStream(content.getBytes(StandardCharsets.ISO_8859_1))), name.substring(name.lastIndexOf('.') + 1)); }
    static int count(String s, String part) { int n = 0; for (int i = s.indexOf(part); i >= 0; i = s.indexOf(part, i + part.length())) n++; return n; }
    static byte[] zip(String name, byte[] data) throws IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        try (java.util.zip.ZipOutputStream z = new java.util.zip.ZipOutputStream(o)) { z.putNextEntry(new java.util.zip.ZipEntry(name)); z.write(data); z.closeEntry(); }
        return o.toByteArray();
    }
    static byte[] u16(String s) { return (s + "\0").getBytes(StandardCharsets.UTF_16LE); }

    @Test public void oldExcelWorkbook() throws IOException {
        String t = read("book.xls.gz").text;
        assertTrue(t, t.startsWith("— Prices —\nItem\tPrice\tBought\tPaid\nTea\t3.50\t2024-03-15\tTRUE\t\t0.3\t1.5E+20\nCoffee ☕ café\t12\t2023-12-31 18:30\tFALSE\n\n\n"
                + "Total\t15.5\t#DIV/0!\txy\n\n— Long text —\n")); // dates, TRUE/FALSE, formula results (number, error, text)
        String longText = t.substring(t.indexOf("— Long text —"), t.indexOf("— Empty —"));
        assertEquals(3000, count(longText, "word "));    // 15,000 characters: the string runs on through CONTINUE records
        assertEquals(1200, count(longText, "Ελληνικά")); // 16-bit characters across record boundaries
        assertTrue(longText.contains("\nafter"));
        assertFalse(t.contains("hidden value"));         // a hidden sheet stays hidden
        assertTrue(t.endsWith("— Empty —"));
    }

    @Test public void streamNamesInCapitals() throws IOException { // Crystal Reports writes WORKBOOK
        Map<String, byte[]> st = Docs.cfb(res("book.xls.gz")), up = new java.util.LinkedHashMap<>(); up.put("WORKBOOK", st.get("Workbook"));
        assertEquals(read("book.xls.gz").text, read("book.xls", cfbFile(up)).text);
        byte[] w = new byte[0x200]; w[0] = (byte) 0xDC; w[1] = (byte) 0xA5; w[2] = 0x68;
        try { read("a.doc", cfbFile(Map.of("WordDocument", w))); fail(); } catch (IOException e) { assertTrue(e.getMessage(), e.getMessage().contains("too old")); }
    }

    @Test public void oldPowerPointDeck() throws IOException {
        // placeholders from the slide list, then a free text box from the slide's drawing; a table's cells; no speaker notes
        assertEquals("— Slide 1 —\nQuarterly plan\nFirst point\nSecond point\nA free text box\n\n— Slide 2 —\nNumbers\nA\nB\n1\n2", read("deck.ppt.gz").text);
    }

    @Test public void emailsAndSavedPages() throws IOException {
        Docs.Out o = read("letter.eml");
        assertEquals("From: José Pérez <jose@example.com>\nTo: team@example.com\nCc: Zoë <zoe@example.org>\nDate: Tue, 03 Nov 2026 09:30:00 +0000\nSubject: Résumé and plan ✓\n\n"
                + "Hello team,\n\nThe plan is attached — café at 10.\n" + "Long line ".repeat(20).trim(), o.text); // quoted-printable lines joined
        assertTrue(o.html.isEmpty()); // of the two versions, the plain text is shown
        assertEquals(2, o.files.size());
        assertEquals("plan.pdf", o.files.get(0)[0]);
        byte[] pdf = (byte[]) o.files.get(0)[1];
        assertEquals(3382, pdf.length);
        assertEquals("%PDF-", new String(pdf, 0, 5, StandardCharsets.ISO_8859_1));
        assertEquals("naïve résumé.txt", o.files.get(1)[0]);
        assertEquals("Notes in a file\n", new String((byte[]) o.files.get(1)[1], StandardCharsets.UTF_8));
        o = read("receipt.eml"); // HTML only, base64, a subject in ISO-8859-1 quoted-printable
        assertEquals("From: shop@example.com\nTo: me@example.com\nDate: Tue, 03 Nov 2026 10:00:00 +0000\nSubject: Your receipt £ 12", o.text);
        assertTrue(o.html.get(0), o.html.size() == 1 && o.html.get(0).contains("<h1>Receipt</h1>") && o.html.get(0).contains("£3.50"));
        o = read("forward.eml"); // a forwarded message opens as its own .eml
        assertEquals("message.eml", o.files.get(0)[0]);
        assertTrue(read("x.eml", (byte[]) o.files.get(0)[1]).text.contains("Subject: Your receipt £ 12"));
        o = read("page.mhtml"); // a saved web page: its title and address, the page itself, none of its pictures
        assertEquals("An article\nSaved from https://example.com/article", o.text);
        assertTrue(o.html.get(0), o.html.get(0).contains("<h1>Article title</h1>") && o.html.get(0).contains("<i>text</i> — here"));
        assertTrue(o.files.isEmpty());
    }

    @Test public void mimeDetails() throws IOException {
        ByteArrayOutputStream m = new ByteArrayOutputStream();
        m.writeBytes(("From: =?utf-8?q?A?= =?utf-8?q?B?= <ab@example.com>\r\nSubject: Grüße\r\nContent-Type: multipart/related; boundary=\"b 1\"\r\n\r\npreamble\r\n--b 1\r\n"
                + "Content-Type: text/html; charset=windows-1252\r\n\r\n").getBytes(StandardCharsets.UTF_8)); // raw UTF-8 in a header
        m.writeBytes("<p>Café <img src=\"cid:x\"></p>".getBytes(Docs.WIN));
        m.writeBytes(("\r\n--b 1\r\nContent-Type: image/png\r\nContent-ID: <x>\r\nContent-Transfer-Encoding: base64\r\n\r\niVBORw0K\r\nGgo=\r\n"
                + "--b 1\r\nContent-Type: application/octet-stream\r\nContent-Disposition: attachment;\r\n filename*=UTF-8''%E2%82%AC%20list.csv\r\n\r\na,b\r\n--b 1--\r\nepilogue").getBytes(StandardCharsets.US_ASCII));
        Docs.Out o = new Docs.Out();
        Docs.mime(m.toByteArray(), o, true);
        assertEquals("From: AB <ab@example.com>\nSubject: Grüße", o.text); // the space between encoded words doesn't show
        assertEquals(List.of("<p>Café <img src=\"cid:x\"></p>"), o.html);
        assertEquals(1, o.files.size()); // the picture shown inside the message is not an attachment
        assertEquals("€ list.csv", o.files.get(0)[0]);
        assertEquals("a,b", new String((byte[]) o.files.get(0)[1], StandardCharsets.US_ASCII));
        assertEquals("tab\"quoted", Docs.param("x; name=\"tab\\\"quoted\"; other=1", "name"));
        assertEquals("résumé with a long name.pdf", Docs.param("attachment; filename*0*=UTF-8''r%C3%A9sum%C3%A9%20with; filename*1*=%20a%20long%20name; filename*2=.pdf", "filename")); // in pieces
        assertEquals("100% done.pdf", Docs.param("attachment; filename*0=\"100% \"; filename*1=\"done.pdf\"", "filename"));
        o = new Docs.Out(); Docs.mime("Subject: x\r\nContent-Type: multipart/alternative; boundary=b\r\n\r\n--b\r\nContent-Type: text/plain\r\n\r\n \r\n--b\r\nContent-Type: text/html\r\n\r\n<p>Hi</p>\r\n--b--".getBytes(StandardCharsets.US_ASCII), o, true);
        assertEquals(List.of("<p>Hi</p>"), o.html); // an empty plain text: the page
        assertEquals("a".repeat(100000), Docs.param("x; name=\"" + "a".repeat(100000) + "\"", "name")); // long values don't exhaust the stack
    }

    /** A Compound File holding streams by path ("storage/name"): small streams in the mini stream, the rest in sectors, as Office writes them. */
    static byte[] cfbFile(Map<String, byte[]> streams) {
        ArrayList<Object[]> dir = new ArrayList<>(); // {name, type, child, right sibling, start, size}
        dir.add(new Object[]{"Root Entry", 5, -1, -1, -2, 0L});
        HashMap<String, Integer> storages = new HashMap<>();
        ByteArrayOutputStream mini = new ByteArrayOutputStream(); ArrayList<Integer> mfat = new ArrayList<>();
        LinkedHashMap<Integer, byte[]> big = new LinkedHashMap<>();
        for (Map.Entry<String, byte[]> e : streams.entrySet()) {
            String[] p = e.getKey().split("/"); int parent = 0; StringBuilder path = new StringBuilder();
            for (int i = 0; i + 1 < p.length; i++) {
                path.append(p[i]).append('/');
                Integer id = storages.get(path.toString());
                if (id == null) { id = dir.size(); dir.add(new Object[]{p[i], 1, -1, -1, 0, 0L}); link(dir, parent, id); storages.put(path.toString(), id); }
                parent = id;
            }
            byte[] d = e.getValue(); int id = dir.size();
            dir.add(new Object[]{p[p.length - 1], 2, -1, -1, -2, (long) d.length});
            link(dir, parent, id);
            if (d.length >= 4096) { big.put(id, d); continue; }
            if (d.length == 0) continue;
            int first = mini.size() / 64, n = (d.length + 63) / 64;
            dir.get(id)[4] = first;
            for (int k = 0; k < n; k++) mfat.add(k + 1 < n ? first + k + 1 : -2);
            mini.writeBytes(d); mini.writeBytes(new byte[n * 64 - d.length]);
        }
        int dirSecs = (dir.size() * 128 + 511) / 512, mfatSecs = (mfat.size() * 4 + 511) / 512, miniSecs = (mini.size() + 511) / 512, bigSecs = 0;
        for (byte[] d : big.values()) bigSecs += (d.length + 511) / 512;
        int nFat = 1;
        while (nFat * 128 < dirSecs + mfatSecs + miniSecs + bigSecs + nFat) nFat++;
        int[] fat = new int[nFat * 128];
        Arrays.fill(fat, -1);
        int s = 0;
        for (int k = 0; k < nFat; k++) fat[s++] = -3;
        int dir0 = s; s = chain(fat, s, dirSecs);
        int mfat0 = mfatSecs > 0 ? s : -2; s = chain(fat, s, mfatSecs);
        int mini0 = miniSecs > 0 ? s : -2; s = chain(fat, s, miniSecs);
        dir.get(0)[4] = mini0; dir.get(0)[5] = (long) mini.size();
        for (Map.Entry<Integer, byte[]> e : big.entrySet()) { dir.get(e.getKey())[4] = s; s = chain(fat, s, (e.getValue().length + 511) / 512); }
        ByteBuffer out = ByteBuffer.allocate(512 * (1 + s)).order(ByteOrder.LITTLE_ENDIAN);
        out.putLong(0, 0xE11AB1A1E011CFD0L).putShort(0x18, (short) 0x3E).putShort(0x1A, (short) 3).putShort(0x1C, (short) 0xFFFE).putShort(0x1E, (short) 9).putShort(0x20, (short) 6);
        out.putInt(0x2C, nFat).putInt(0x30, dir0).putInt(0x38, 4096).putInt(0x3C, mfat0).putInt(0x40, mfatSecs).putInt(0x44, -2).putInt(0x48, 0);
        for (int k = 0; k < 109; k++) out.putInt(0x4C + 4 * k, k < nFat ? k : -1);
        for (int k = 0; k < fat.length; k++) out.putInt(512 + 4 * k, fat[k]);
        for (int i = 0; i < dirSecs * 4; i++) {
            int o = 512 * (1 + dir0) + 128 * i;
            out.putInt(o + 0x44, -1).putInt(o + 0x48, -1).putInt(o + 0x4C, -1);
            if (i >= dir.size()) continue;
            Object[] e = dir.get(i); byte[] nb = ((String) e[0]).getBytes(StandardCharsets.UTF_16LE);
            out.position(o); out.put(nb);
            out.putShort(o + 0x40, (short) (nb.length + 2)).put(o + 0x42, (byte) (int) (Integer) e[1]).put(o + 0x43, (byte) 1);
            out.putInt(o + 0x48, (Integer) e[3]).putInt(o + 0x4C, (Integer) e[2]).putInt(o + 0x74, (Integer) e[4]).putLong(o + 0x78, (Long) e[5]);
        }
        for (int k = 0; k < mfatSecs * 128; k++) out.putInt(512 * (1 + mfat0) + 4 * k, k < mfat.size() ? mfat.get(k) : -1);
        if (mini.size() > 0) { out.position(512 * (1 + mini0)); out.put(mini.toByteArray()); }
        for (Map.Entry<Integer, byte[]> e : big.entrySet()) { out.position(512 * (1 + (Integer) dir.get(e.getKey())[4])); out.put(e.getValue()); }
        return out.array();
    }
    static int chain(int[] fat, int s, int n) { for (int k = 0; k < n; k++) fat[s + k] = k + 1 < n ? s + k + 1 : -2; return s + n; }
    static void link(List<Object[]> dir, int parent, int child) {
        Object[] p = dir.get(parent);
        if ((Integer) p[2] < 0) { p[2] = child; return; }
        int c = (Integer) p[2];
        while ((Integer) dir.get(c)[3] >= 0) c = (Integer) dir.get(c)[3];
        dir.get(c)[3] = child;
    }
    /** A message's fixed-size property table (32-byte header) holding one time property. */
    static byte[] props(int tag, int y, int mo, int d, int h, int mi) {
        long secs = java.time.LocalDateTime.of(y, mo, d, h, mi).toEpochSecond(java.time.ZoneOffset.UTC);
        return ByteBuffer.allocate(48).order(ByteOrder.LITTLE_ENDIAN).putInt(32, tag).putInt(36, 6).putLong(40, (secs + 11_644_473_600L) * 10_000_000L).array();
    }
    /** The compressed RTF example of the format's specification (MS-OXRTFCP). */
    static final byte[] LZFU_EXAMPLE = hex("2d0000002b0000004c5a4675f1c5c7a7" + "03000a007263706731323542320af320" + "68656c090020627705b06c647d0a800f" + "a0");
    static byte[] hex(String h) { byte[] b = new byte[h.length() / 2]; for (int i = 0; i < b.length; i++) b[i] = (byte) Integer.parseInt(h.substring(2 * i, 2 * i + 2), 16); return b; }

    @Test public void outlookCompressedRtf() throws IOException {
        assertEquals(207, Docs.LZFU.length);
        assertEquals(49, LZFU_EXAMPLE.length);
        assertEquals("{\\rtf1\\ansi\\ansicpg1252\\pard hello world}\r\n", new String(Docs.lzfu(LZFU_EXAMPLE), StandardCharsets.US_ASCII));
    }

    @Test public void outlookMessages() throws IOException {
        LinkedHashMap<String, byte[]> s = new LinkedHashMap<>();
        s.put("__properties_version1.0", props(0x0E060040, 2026, 11, 4, 7, 15));
        s.put("__substg1.0_0037001F", u16("Quarterly report"));
        s.put("__substg1.0_0C1A001F", u16("Ana Silva"));
        s.put("__substg1.0_5D01001F", u16("ana@example.com"));
        s.put("__substg1.0_0E04001F", u16("Team; Boss"));
        s.put("__substg1.0_007D001F", u16("Received: by mail\r\nDate: Wed, 4 Nov 2026 08:15:00 +0100\r\nMIME-Version: 1.0\r\n"));
        s.put("__substg1.0_1000001F", u16("Hi all,\r\nThe report is attached.\r\n"));
        byte[] big = new byte[6000];
        new Random(1).nextBytes(big);
        s.put("__attach_version1.0_#00000000/__substg1.0_3707001F", u16("report.pdf"));
        s.put("__attach_version1.0_#00000000/__substg1.0_37010102", big); // a stream in sectors of its own
        s.put("__attach_version1.0_#00000001/__substg1.0_3704001E", "NOTE.TXT\0".getBytes(StandardCharsets.US_ASCII));
        s.put("__attach_version1.0_#00000001/__substg1.0_37010102", "short".getBytes(StandardCharsets.US_ASCII)); // in the mini stream
        s.put("__recip_version1.0_#00000000/__substg1.0_3001001F", u16("Team"));
        Docs.Out o = read("mail.msg", cfbFile(s));
        assertEquals("From: Ana Silva <ana@example.com>\nTo: Team; Boss\nDate: Wed, 4 Nov 2026 08:15:00 +0100\nSubject: Quarterly report\n\nHi all,\nThe report is attached.", o.text);
        assertEquals(2, o.files.size());
        assertEquals("report.pdf", o.files.get(0)[0]);
        assertArrayEquals(big, (byte[]) o.files.get(0)[1]);
        assertEquals("NOTE.TXT", o.files.get(1)[0]);
        assertEquals("short", new String((byte[]) o.files.get(1)[1], StandardCharsets.US_ASCII));
        // no transport headers: the delivery time from the property table; no plain text: the HTML body
        s.remove("__substg1.0_007D001F"); s.remove("__substg1.0_1000001F");
        s.put("__substg1.0_10130102", "<html><head><meta charset=\"utf-8\"></head><body><p>Grüße</p></body></html>".getBytes(StandardCharsets.UTF_8));
        o = read("mail.msg", cfbFile(s));
        assertTrue(o.text, o.text.contains("\nDate: 2026-11-04 07:15 UTC\n"));
        assertTrue(o.html.get(0).contains("<p>Grüße</p>"));
        // only the compressed RTF body
        s.remove("__substg1.0_10130102"); s.put("__substg1.0_10090102", LZFU_EXAMPLE);
        o = read("mail.msg", cfbFile(s));
        assertTrue(o.text, o.text.endsWith("Subject: Quarterly report\n\nhello world"));
        // 8-bit text: in the message's own code page, else windows-1252
        s.remove("__substg1.0_0037001F"); s.put("__substg1.0_0037001E", "Отчёт".getBytes("windows-1251"));
        assertTrue(read("mail.msg", cfbFile(s)).text.contains("Subject: Îò÷¸ò\n"));
        s.put("__properties_version1.0", ByteBuffer.allocate(64).order(ByteOrder.LITTLE_ENDIAN).putInt(48, 0x3FFD0003).putInt(56, 1251).array());
        assertTrue(read("mail.msg", cfbFile(s)).text.contains("Subject: Отчёт\n"));
    }
    /** Files from before compound ones say so, instead of being shown as text made of their bytes. */
    @Test public void olderThanCompoundFiles() throws IOException {
        for (Object[] x : new Object[][]{{"a.xls", "090206000000100000000000", "Excel 4"}, {"a.xls", "090406000000100000000000", "Excel 4"}, {"a.xls", "0900040002001000", "Excel 4"}, {"a.doc", "dba52d000000090400000000", "Word 95"}})
            try { kind((String) x[0], new String(hex((String) x[1] + "0000"), StandardCharsets.ISO_8859_1)); fail((String) x[1]); } catch (IOException e) { assertTrue(e.getMessage(), e.getMessage().contains((String) x[2])); }
        assertEquals("txt", kind("a.xls", "\ta\tb\n1\t2\t3\n")); // tab-separated text that starts with an empty cell
    }

    @Test public void kindlePalmAndFictionBooks() throws IOException {
        for (String n : new String[]{"book.mobi", "book.azw3"}) {
            Docs.Out o = read(n);
            assertEquals(n, 1, o.html.size());
            String h = Docs.unescape(Docs.html(o.html.get(0)));
            assertTrue(n, h.contains("Heading One") && h.contains("Café — “quotes” € 日本語 😀") && h.contains("second point one") && h.contains("Second note."));
            assertFalse(n, h.contains("@page") || h.contains(".calibre")); // style sheets are not text
        }
        assertEquals("Palm text line one.\n\n\n\nSecond paragraph with café.", read("palm.pdb").text);
        String h = read("war.fb2").html.get(0); // windows-1251: an epigraph, a poem, a note, a picture
        assertTrue(h, h.startsWith("<h1>Война и мир</h1><p><i>Лев Толстой</i></p>"));
        assertTrue(h, h.contains("<h2><p>Глава 1</p></h2>") && h.contains("<blockquote><p>Эпиграф</p><p><i>Автор</i></p></blockquote>")
                && h.contains("Первый <i>абзац</i> со сноской<sup>[1]</sup>.") && h.contains("Строка один<br>Строка два<br>") && h.contains("Текст сноски."));
        assertFalse(h.contains("iVBORw0KGgo")); // pictures are left out
        assertEquals(h, read("war.fbz", zip("war.fb2", res("war.fb2"))).html.get(0)); // zipped
        assertTrue(read("book.fb2").html.get(0).contains("Heading One")); // calibre's FictionBook
    }

    /** A Kindle book header: one text record, the given compression and encryption. */
    static byte[] mobiHeader(int compression, int crypt) {
        ByteBuffer b = ByteBuffer.allocate(200);
        b.position(60); b.put("BOOKMOBI".getBytes(StandardCharsets.US_ASCII));
        b.putShort(76, (short) 2).putInt(78, 94).putInt(86, 150);
        b.putShort(94, (short) compression).putInt(98, 10).putShort(102, (short) 1).putShort(106, (short) crypt);
        b.position(110); b.put("MOBI".getBytes(StandardCharsets.US_ASCII));
        b.putInt(114, 0xE8).putInt(122, 65001);
        b.position(150); b.put("<p>Hi</p>!".getBytes(StandardCharsets.US_ASCII));
        return b.array();
    }

    @Test public void kindleBookOfLettersThatGrowInSmallCaps() throws IOException { // a dotted capital I is two characters in small letters
        byte[] h = mobiHeader(1, 0), t = ("<html>" + "\u0130".repeat(20) + "</HTML>style").getBytes(StandardCharsets.UTF_8), b = Arrays.copyOf(h, 150 + t.length);
        System.arraycopy(t, 0, b, 150, t.length); ByteBuffer.wrap(b).putInt(98, t.length);
        assertEquals("<html>" + "\u0130".repeat(20) + "</HTML>", read("a.mobi", b).html.get(0));
    }

    @Test public void lockedOrUnreadableKindleBooks() throws IOException {
        assertEquals("<p>Hi</p>!", read("a.mobi", mobiHeader(1, 0)).html.get(0).substring(0, 10));
        try { read("a.azw", mobiHeader(2, 2)); fail(); } catch (IOException e) { assertTrue(e.getMessage(), e.getMessage().contains("DRM")); }
        try { read("a.mobi", mobiHeader(17480, 0)); fail(); } catch (IOException e) { assertTrue(e.getMessage(), e.getMessage().contains("convert it to EPUB")); }
        try { read("a.mobi", "not a book at all".getBytes(StandardCharsets.US_ASCII)); fail(); } catch (IOException e) { assertTrue(e.getMessage(), e.getMessage().contains("not a Kindle")); }
    }

    static String sniff(byte[] b) { return Docs.sniff(b, b.length); }
    static String sniff(String s) { return sniff(s.getBytes(StandardCharsets.ISO_8859_1)); }
    static String kindOf(byte[] b, String ext) throws IOException { return Docs.kind(new BufferedInputStream(new ByteArrayInputStream(b)), ext); }
    static byte[] zip(String... nameText) throws IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        try (java.util.zip.ZipOutputStream z = new java.util.zip.ZipOutputStream(o)) {
            for (int i = 0; i < nameText.length; i += 2) { z.putNextEntry(new java.util.zip.ZipEntry(nameText[i])); z.write(nameText[i + 1].getBytes(StandardCharsets.UTF_8)); }
        }
        return o.toByteArray();
    }

    @Test public void documentsInZipsAreKnownByTheirContent() throws IOException {
        String[][] files = {{"sample.docx", "docx"}, {"sheet.xlsx", "xlsx"}, {"slides.pptx", "pptx"}, {"sample.odt", "odt"}, {"sample-lo.odt", "odt"},
                {"sheet.ods", "ods"}, {"slides.odp", "odp"}, {"sample.epub", "epub"}, {"locked.odt", "odt"}};
        for (String[] f : files) {
            byte[] b = res(f[0]);
            assertEquals(f[0], f[1], Docs.zipKind(b, Math.min(b.length, 1 << 16)));
            assertEquals(f[0], f[1], kindOf(b, ""));     // no extension
            assertEquals(f[0], f[1], kindOf(b, "bin"));  // an extension that says nothing
        }
        assertEquals("odt", kindOf(res("sample.odt"), "docx")); // the wrong one
        assertEquals("Sample", DocsTest.open("misnamed.xlsx", DocsTest.res("sample.docx")).split("\n")[0]);
        byte[] plain = zip("notes.txt", "hello", "word/document.xml", "not first, but a plain archive would rarely have it");
        assertEquals("docx", Docs.zipKind(plain, plain.length)); // the main part's name decides, wherever it is
        byte[] other = zip("photos/a.jpg", "x", "readme.txt", "y");
        assertEquals(null, Docs.zipKind(other, other.length));
        assertEquals("", kindOf(other, ""));
        byte[] book = zip("war.fb2", "<FictionBook/>");
        assertEquals("fbz", Docs.zipKind(book, book.length));
        assertEquals(null, Docs.zipKind(new byte[0], 0));
        try { Docs.read("odt", new ByteArrayInputStream(res("locked.odt"))); fail(); }
        catch (IOException e) { assertEquals("this file is password-protected", e.getMessage()); }
        byte[] bad = zip("word/document.xml", "<w:document/>");
        bad[30] = (byte) 0xFF; // the first entry's name is no longer UTF-8: Java's ZIP stream throws IllegalArgumentException
        try { Docs.read("docx", new ByteArrayInputStream(bad)); fail(); } catch (IOException e) { assertEquals("the file is damaged", e.getMessage()); }
    }

    static String streamed(byte[] xlsx) throws IOException {
        java.io.File f = java.io.File.createTempFile("sheets", ".xlsx"); f.deleteOnExit(); java.nio.file.Files.write(f.toPath(), xlsx);
        java.io.StringWriter w = new java.io.StringWriter(); long[] seen = {0};
        try (java.util.zip.ZipFile z = new java.util.zip.ZipFile(f)) { Docs.xlsx(z, w, n -> seen[0] = n); }
        assertTrue(seen[0] > 0);
        return w.toString().trim();
    }

    @Test(timeout = 120000) public void hugeSheetsAreConvertedPieceByPiece() throws IOException {
        byte[] real = res("sheet.xlsx");
        assertEquals(Docs.text("xlsx", new ByteArrayInputStream(real)), streamed(real));
        ByteArrayOutputStream zip = new ByteArrayOutputStream();
        try (java.util.zip.ZipOutputStream z = new java.util.zip.ZipOutputStream(zip)) {
            z.putNextEntry(new java.util.zip.ZipEntry("xl/workbook.xml"));
            z.write("<workbook xmlns:r=\"r\"><sheets><sheet name=\"Big\" sheetId=\"1\" r:id=\"rId1\"/><sheet name=\"Hidden\" state=\"hidden\" sheetId=\"2\" r:id=\"rId1\"/></sheets></workbook>".getBytes(StandardCharsets.UTF_8));
            z.putNextEntry(new java.util.zip.ZipEntry("xl/_rels/workbook.xml.rels"));
            z.write("<Relationships><Relationship Id=\"rId1\" Target=\"worksheets/sheet1.xml\"/></Relationships>".getBytes(StandardCharsets.UTF_8));
            z.putNextEntry(new java.util.zip.ZipEntry("xl/sharedStrings.xml"));
            z.write("<sst><si><t>shared é</t></si><si><r><t>rich</t></r><r><t> text</t></r></si></sst>".getBytes(StandardCharsets.UTF_8));
            z.putNextEntry(new java.util.zip.ZipEntry("xl/worksheets/sheet1.xml"));
            StringBuilder x = new StringBuilder("<?xml version=\"1.0\"?><x:worksheet xmlns:x=\"m\"><x:sheetData>");
            for (int r = 1; r <= 300_000; r++) {
                if (r % 997 == 0) continue; // a missing row: an empty line
                x.append("<x:row r=\"").append(r).append("\"><x:c r=\"A").append(r).append("\" t=\"s\"><x:v>").append(r % 2).append("</x:v></x:c>")
                        .append("<x:c r=\"C").append(r).append("\"><x:v>").append(r * 1.5).append("</x:v></x:c>")
                        .append("<x:c r=\"D").append(r).append("\" t=\"inlineStr\"><x:is><x:t>row ").append(r).append("</x:t></x:is></x:c></x:row>");
                if (r % 5000 == 0) x.append("<x:row r=\"").append(r + 1).append("\" spans=\"1:4\"/>"); // an empty self-closed row
                if (x.length() > 1 << 20) { z.write(x.toString().getBytes(StandardCharsets.UTF_8)); x.setLength(0); }
            }
            z.write(x.append("</x:sheetData></x:worksheet>").toString().getBytes(StandardCharsets.UTF_8));
        }
        byte[] big = zip.toByteArray();
        String mem = Docs.text("xlsx", new ByteArrayInputStream(big)), str = streamed(big);
        assertEquals(mem, str);
        String head = "— Big —\nrich text\t\t1.5\trow 1\nshared é\t\t3\trow 2\n", tail = "shared é\t\t450000\trow 300000"; // odd rows: shared string 1
        assertEquals(head, str.substring(0, Math.min(str.length(), head.length())));
        assertEquals(tail, str.substring(Math.max(0, str.length() - tail.length())));
        assertEquals(2, str.split("— ", -1).length); // the hidden sheet is left out
        for (String[] v : new String[][]{{"3.0", "3"}, {"2.50", "2.5"}, {".5", "0.5"}, {"5.", "5"}, {"007", "7"}, {"0.25", "0.25"}, {"-12", "-12"}, {"0", "0"}})
            assertEquals(v[0], v[1], Docs.value("", "<v>" + v[0] + "</v>", List.of(), Docs.Styles.NONE, false)); // as Excel's General format shows them
        StringBuilder piece = new StringBuilder("<row r=\"1\"><c><v>1</v></c></row><x:row r=\"2\"></x:row><row r=\"3\">");
        assertEquals(piece.indexOf("<row r=\"3\">"), Docs.rowsEnd(piece));
        assertEquals(0, Docs.rowsEnd(new StringBuilder("<row r=\"9\"><c><v>1</v>")));
    }

    @Test public void oldOfficeAndKindleFilesAreReadInPlace() throws IOException {
        String[][] files = {{"sample.doc", "WordDocument|[01]Table"}, {"book.xls.gz", "Workbook|Book"}, {"deck.ppt.gz", "PowerPoint Document|Current User"}};
        for (String[] f : files) {
            byte[] b = res(f[0]);
            String whole = Docs.ole(Docs.cfb(b));
            for (int shift : new int[]{9, 12, 16}) { // the file read where it is, through windows of 512 bytes to 64 KB
                Docs.Streams st = (Docs.Streams) Docs.cfb(PdfLite.Buf.split(b, shift));
                assertTrue(f[0], st.got.isEmpty()); // nothing read yet but the directory
                assertEquals(f[0], whole, Docs.ole(st));
                for (String k : st.got.keySet()) assertTrue(f[0] + " read " + k, k.matches(f[1])); // only what the reader needs
            }
            Docs.Out o = Docs.read("ole", new ByteArrayInputStream(new byte[0]), () -> PdfLite.Buf.split(b, 10)); // in place: the stream is not used
            assertEquals(f[0], whole, o.text);
        }
        for (String k : new String[]{"book.mobi", "book.azw3", "palm.pdb"}) {
            byte[] b = res(k);
            Docs.Out a = new Docs.Out(), c = new Docs.Out();
            Docs.mobi(b, a); Docs.mobi(PdfLite.Buf.split(b, 8), c);
            assertEquals(k, a.text + a.html, c.text + c.html);
        }
        assertArrayEquals(Docs.mobiCover(res("covered.mobi")), Docs.mobiCover(PdfLite.Buf.split(res("covered.mobi"), 8)));
    }

    @Test public void bookCoversForThumbnails() throws IOException {
        Map<String, byte[]> z = new HashMap<>();
        try (java.util.zip.ZipInputStream in = new java.util.zip.ZipInputStream(new ByteArrayInputStream(res("covered.epub")))) { // made by pandoc --epub-cover-image
            for (java.util.zip.ZipEntry e; (e = in.getNextEntry()) != null; ) z.put(e.getName(), in.readAllBytes());
        }
        String opf = Docs.epubOpf(Docs.utf8(z.get("META-INF/container.xml")));
        assertEquals("EPUB/content.opf", opf);
        String cover = Docs.epubCover(Docs.utf8(z.get(opf)), opf);
        assertEquals("EPUB/media/cover.jpg", cover);
        assertTrue((z.get(cover)[0] & 0xff) == 0xFF && (z.get(cover)[1] & 0xff) == 0xD8);
        // EPUB 2: <meta name="cover" content="id">, the href relative to the package and percent-encoded
        assertEquals("OPS/images/my cover.png", Docs.epubCover("<package><metadata><meta content=\"c1\" name=\"cover\"/></metadata><manifest>"
                + "<item id=\"x\" href=\"text/a.xhtml\" media-type=\"application/xhtml+xml\"/><item href=\"images/my%20cover.png\" id=\"c1\" media-type=\"image/png\"/></manifest></package>", "OPS/content.opf"));
        assertEquals(null, Docs.epubCover("<package><manifest><item id=\"p\" href=\"pic.jpg\" media-type=\"image/jpeg\"/></manifest></package>", "content.opf"));
        for (String k : new String[]{"covered.mobi", "covered.azw3"}) { // converted from it by calibre
            byte[] c = Docs.mobiCover(res(k));
            assertTrue(k, c != null && c.length > 1000 && (c[0] & 0xff) == 0xFF && (c[1] & 0xff) == 0xD8);
        }
        assertEquals(null, Docs.mobiCover(res("palm.pdb")));
        Random r = new Random(4); byte[] m = res("covered.mobi");
        for (int i = 0; i < 300; i++) { byte[] d = m.clone(); for (int k = 0; k < 8; k++) d[r.nextInt(d.length)] = (byte) r.nextInt(256); Docs.mobiCover(d); } // damaged copies: no exception
        String fb2 = "<FictionBook><description><title-info><coverpage><image l:href=\"#cover.jpg\"/></coverpage></title-info></description><body/>"
                + "<binary id=\"other.png\" content-type=\"image/png\">AAAA</binary><binary id=\"cover.jpg\" content-type=\"image/jpeg\">\n/9j/4AAQ\nSkZJRg==\n</binary></FictionBook>";
        assertArrayEquals(new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0, 0x10, 'J', 'F', 'I', 'F'}, Docs.fb2Cover(fb2));
        assertEquals(null, Docs.fb2Cover("<FictionBook><body/></FictionBook>"));
    }

    @Test public void fileKindsFromTheirFirstBytes() throws IOException {
        assertEquals("pdf", sniff("%PDF-1.7\n"));
        for (String p : new String[]{"ÿØÿà\0\u0010JFIF", "\u0089PNG\r\n\u001a\n", "GIF89a", "RIFF\0\0\0\0WEBPVP8 ", "\0\0\0\u0018ftypheic", "\0\0\0\u001cftypavif"})
            assertEquals(p, "picture", sniff(p));
        assertEquals("picture", sniff(ByteBuffer.allocate(30).order(ByteOrder.LITTLE_ENDIAN).put((byte) 'B').put((byte) 'M').putInt(14, 40).array())); // BMP
        for (String m : new String[]{"\0\0\0 ftypisom", "\0\0\0\u001cftypM4A ", "ID3\u0004", "OggS\0", "RIFF\0\0\0\0WAVEfmt ", "fLaC", "\u001aEß£", "#!AMR\n"})
            assertEquals(m, "media", sniff(m));
        assertEquals("zip", sniff("PK\u0003\u0004"));
        assertEquals("gzip", sniff("\u001f\u008b\u0008"));
        assertEquals("ole", sniff(res("sample.doc")));
        assertEquals("rtf", sniff("{\\rtf1 x}"));
        assertEquals("mobi", sniff(res("book.mobi")));
        assertEquals("text", sniff("hello\nworld\ttabs\r\n"));
        assertEquals("text", sniff("café â\u0080\u0094 UTF-8 bytes"));
        assertEquals("text", sniff("ÿþa\0b\0")); // UTF-16 with a byte-order mark
        assertEquals("binary", sniff("abc\0def"));
        assertEquals("binary", sniff("\u0001\u0002\u0003\u0004\u0005\u0006abc"));
        // web pages and tab-separated text saved under Office names, an e-mail saved as .msg, templates, flat OpenDocument
        assertEquals("html", kind("a.xls", "<html><body><table><tr><td>1</td></tr></table></body></html>"));
        assertEquals("html", kind("a.doc", "ï»¿<!DOCTYPE html><html><p>x</p></html>"));
        assertEquals("txt", kind("a.xls", "a\tb\n1\t2\n"));
        assertEquals("eml", kind("a.msg", "Received: x\r\nFrom: a@b.c\r\nSubject: x\r\n\r\nhi"));
        assertEquals("docx", kind("a.dotm", "PK\u0003\u0004"));
        assertEquals("pptx", kind("a.ppsx", "PK\u0003\u0004"));
        assertEquals("xlsx", kind("a.xls", "PK\u0003\u0004"));
        assertEquals("mht", kind("a.mhtml", "From: x"));
        assertEquals("ole", kind("a.xlsx", new String(res("sample.doc"), StandardCharsets.ISO_8859_1))); // told apart by its streams when read
        assertEquals("a\tb\n1\t2", read("a.xls", "a\tb\n1\t2\n".getBytes(StandardCharsets.US_ASCII)).text.trim());
        assertTrue(read("misnamed.xlsx", res("sample.doc")).text.startsWith("Sample\nHeading One"));
        String flat = "<office:document><office:automatic-styles><text:list-style style:name=\"L1\"><text:list-level-style-bullet text:level=\"1\" text:bullet-char=\"*\"/>"
                + "</text:list-style></office:automatic-styles><office:body><office:text><text:list text:style-name=\"L1\"><text:list-item><text:p>flat</text:p></text:list-item></text:list></office:text></office:body></office:document>";
        assertEquals("* flat", read("a.fodt", flat.getBytes(StandardCharsets.UTF_8)).text);
    }

    @Test(timeout = 120000) public void damagedFilesFailCleanly() throws IOException {
        Random r = new Random(11);
        LinkedHashMap<String, byte[]> m = new LinkedHashMap<>();
        m.put("__properties_version1.0", props(0x0E060040, 2026, 1, 2, 3, 4));
        m.put("__substg1.0_0037001F", u16("subject"));
        m.put("__substg1.0_10090102", LZFU_EXAMPLE);
        m.put("__attach_version1.0_#00000000/__substg1.0_37010102", new byte[5000]);
        HashMap<String, byte[]> files = new HashMap<>();
        for (String n : new String[]{"book.xls.gz", "deck.ppt.gz", "book.mobi", "book.azw3", "palm.pdb", "letter.eml", "page.mhtml", "war.fb2"}) files.put(n, res(n));
        files.put("mail.msg", cfbFile(m));
        for (Map.Entry<String, byte[]> f : files.entrySet()) // random bytes changed, or the file cut short: content or an IOException, nothing else
            for (int k = 0; k < 120; k++) {
                byte[] b = f.getValue().clone();
                for (int j = r.nextInt(24) + 1; j > 0; j--) b[r.nextInt(j % 2 == 0 ? Math.min(b.length, 2048) : b.length)] = (byte) r.nextInt(256);
                if (k % 4 == 0) b = Arrays.copyOf(b, r.nextInt(b.length));
                try { read(f.getKey(), b); } catch (IOException expected) { }
            }
        for (int k = 0; k < 300; k++) { // e-mail made of random pieces
            StringBuilder s = new StringBuilder();
            String[] bits = {"Content-Type: multipart/mixed; boundary=b\r\n", "\r\n", "--b\r\n", "--b--", "Content-Transfer-Encoding: base64\r\n", "=?utf-8?B?w6k=?=", "=?x?Q?=ZZ?=",
                    "Content-Type: text/html; charset=nonsense\r\n", "Content-Disposition: attachment; filename*=x''%ZZ\r\n", "=\r\n", "=4", "AAAA", "message/rfc822"};
            for (int j = r.nextInt(30); j > 0; j--) s.append(bits[r.nextInt(bits.length)]);
            Docs.mime(s.toString().getBytes(StandardCharsets.ISO_8859_1), new Docs.Out(), true);
        }
    }
    /** f with the parts readers look for by name numbered, and other prefixes for relationship ids, as some programs write them. */
    static java.io.File numbered(java.io.File f) throws IOException {
        java.io.File out = java.io.File.createTempFile("numbered", f.getName().substring(f.getName().lastIndexOf('.'))); out.deleteOnExit();
        try (java.util.zip.ZipFile z = new java.util.zip.ZipFile(f); java.util.zip.ZipOutputStream o = new java.util.zip.ZipOutputStream(new java.io.FileOutputStream(out))) {
            for (java.util.Enumeration<? extends java.util.zip.ZipEntry> e = z.entries(); e.hasMoreElements(); ) {
                java.util.zip.ZipEntry x = e.nextElement(); byte[] b = z.getInputStream(x).readAllBytes(); String n = x.getName(), num = "(document|styles|numbering|workbook|sharedStrings|presentation|tableStyles)\\.xml";
                if (n.endsWith(".xml") || n.endsWith(".rels")) {
                    String t = new String(b, StandardCharsets.UTF_8).replaceAll("(?<=[/\"])" + num + "(?=\")", "$122.xml");
                    if (n.equals("xl/workbook.xml")) t = t.replace(" r:id=", " d3p1:id=").replace("xmlns:r=", "xmlns:d3p1=");
                    b = t.getBytes(StandardCharsets.UTF_8);
                }
                o.putNextEntry(new java.util.zip.ZipEntry(n.matches("(word|xl|ppt)/(_rels/)?" + num + "(\\.rels)?") ? n.replace(".xml", "22.xml") : n)); o.write(b); o.closeEntry();
            }
        }
        return out;
    }
    /** Office on the web writes word/document2.xml, word/styles2.xml...: such files open, are edited and saved as the others. */
    @Test public void numberedParts() throws IOException { otherNames(false); }
    /** Part names in other capitals, or with backslashes (some old .NET programs on Windows), are the same names to Office. */
    @Test public void partNamesInOtherCapitals() throws IOException {
        assertEquals("xl/sharedStrings.xml", Docs.usual("XL\\sharedstrings.xml")); assertEquals("ppt/tableStyles.xml", Docs.usual("ppt/TableStyles.xml")); assertEquals("a/b", Docs.usual("a\\b"));
        otherNames(true);
    }
    private static java.io.File renamed(java.io.File f, boolean caps) throws IOException {
        if (!caps) return numbered(f);
        java.io.File out = java.io.File.createTempFile("caps", f.getName().substring(f.getName().lastIndexOf('.'))); out.deleteOnExit();
        try (java.util.zip.ZipFile z = new java.util.zip.ZipFile(f); java.util.zip.ZipOutputStream o = new java.util.zip.ZipOutputStream(new java.io.FileOutputStream(out)))  {
            for (java.util.Enumeration<? extends java.util.zip.ZipEntry> e = z.entries(); e.hasMoreElements(); ) {
                java.util.zip.ZipEntry x = e.nextElement();
                o.putNextEntry(new java.util.zip.ZipEntry(x.getName().toLowerCase(java.util.Locale.ROOT).replace("sheet", "Sheet").replace('/', '\\'))); o.write(z.getInputStream(x).readAllBytes()); o.closeEntry();
            }
        }
        return out;
    }
    private static void otherNames(boolean caps) throws IOException {
        assertEquals("word/document.xml", Docs.usual("word/document2.xml")); assertEquals("xl/_rels/workbook.xml.rels", Docs.usual("xl/_rels/workbook10.xml.rels"));
        for (String n : new String[]{"word/glossary/document2.xml", "xl/worksheets/sheet2.xml", "word/header2.xml", "word/document.xml", "x", "", "word/document2.xml.bak"}) assertEquals(n, Docs.usual(n));
        java.io.File w = SlidesTest.testdata("sample.docx"), w2 = renamed(w, caps);
        for (java.io.File f : new java.io.File[]{w, SlidesTest.testdata("sheet.xlsx"), SlidesTest.testdata("slides.pptx")}) {
            java.io.File g = renamed(f, caps); byte[] a = java.nio.file.Files.readAllBytes(f.toPath()), b = java.nio.file.Files.readAllBytes(g.toPath());
            if (!caps || !f.getName().endsWith("x") || f.getName().startsWith("sample")) assertEquals(read(f.getName(), a).text, read(f.getName(), b).text);
            assertEquals(kind("x.bin", new String(a, StandardCharsets.ISO_8859_1)), kind("x.bin", new String(b, StandardCharsets.ISO_8859_1)));
        }
        java.io.File out = java.io.File.createTempFile("saved", ".x"); out.deleteOnExit();
        try (java.util.zip.ZipFile z = new java.util.zip.ZipFile(w2); java.io.FileOutputStream o = new java.io.FileOutputStream(out)) {
            Word d = Word.open(z); assertTrue(d.styles != null && !d.rels.isEmpty());
            Word.write(z, o, d.apply("First\n" + d.lines()), d.styles.replace("</w:styles>", "<!-- changed --></w:styles>"));
        }
        try (java.util.zip.ZipFile z = new java.util.zip.ZipFile(out)) {
            assertTrue(Word.open(z).lines().startsWith("First\n")); assertTrue(Word.open(z).styles.contains("<!-- changed -->"));
            assertTrue(z.getEntry(caps ? "word\\document.xml" : "word/document22.xml") != null && z.getEntry("word/document.xml") == null);
        }
        java.io.File dir = java.nio.file.Files.createTempDirectory("numbered").toFile();
        try (java.util.zip.ZipFile z = new java.util.zip.ZipFile(renamed(SlidesTest.testdata("sheet.xlsx"), caps))) {
            List<Sheets.Sheet> sh = Sheets.xlsx(z, dir, null); java.util.TreeMap<Long, String> ed = new java.util.TreeMap<>(); ed.put(0L, "typed");
            try (java.io.FileOutputStream o = new java.io.FileOutputStream(out)) { SheetSave.xlsx(z, o, Map.of(sh.get(0).part, ed), null); }
        }
        try (java.util.zip.ZipFile z = new java.util.zip.ZipFile(out)) {
            List<Sheets.Sheet> sh = Sheets.xlsx(z, dir, null); SheetSave.verifyXlsx(z, Map.of(sh.get(0).part, new java.util.TreeMap<>(Map.of(0L, "typed"))), dir);
            assertTrue(Docs.utf8(Docs.entry(z, "xl/workbook.xml")).contains("fullCalcOnLoad=\"1\""));
        } finally { ArchiveActivity.delete(dir); }
        java.io.File p = renamed(SlidesTest.testdata("slides.pptx"), caps);
        try (java.util.zip.ZipFile z = new java.util.zip.ZipFile(p)) {
            Slides s = Slides.open(z); assertEquals(2, s.count()); String part = s.slides.get(0), x = s.raw(part), tx = Ppt.txBodies(x).get(0);
            s.edits.put(part, x.replace(tx, SlideText.apply(tx, "typed")).getBytes(StandardCharsets.UTF_8));
            s.save(z, p, out); // (reads it back itself)
        }
    }
}
