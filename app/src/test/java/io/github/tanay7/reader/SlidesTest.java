package io.github.tanay7.reader;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

import org.junit.Test;
import org.w3c.dom.Element;

/** PowerPoint slides: the parts each slide takes its look from, colours as PowerPoint works them out, numbering, bullets. */
public class SlidesTest {
    static File testdata(String n) { File f = new File("../testdata/" + n); return f.exists() ? f : new File("testdata/" + n); }

    @Test public void slidesInShowOrderWithTheirLayoutMasterAndTheme() throws IOException {
        try (ZipFile z = new ZipFile(testdata("slides.pptx"))) {
            Slides s = Slides.open(z);
            assertEquals(List.of("ppt/slides/slide1.xml", "ppt/slides/slide2.xml"), s.slides);
            assertEquals(720f, s.w, 0); assertEquals(405f, s.h, 0); // 9144000 x 5143500 EMU: 16:9 in points
            Slides.Part p = s.part(s.slides.get(0));
            assertEquals("ppt/slideLayouts/slideLayout2.xml", p.up.name);
            assertEquals("ppt/slideMasters/slideMaster1.xml", p.up.up.name);
            assertEquals(p.up.up, p.master());
            assertEquals(0xFF4F81BD, s.scheme("accent1", p, 0));
            assertEquals("Calibri", p.master().minor);
            assertEquals(0xFF000000, s.scheme("tx1", p, 0)); // tx1 → dk1 through the master's colour map
            // the title placeholder takes its place from the layout or master
            Element title = (Element) p.root.getElementsByTagNameNS("*", "sp").item(0);
            Element ph = Slides.path(Slides.first(title), "nvPr", "ph");
            List<Element> inh = s.inherited(p, ph);
            assertTrue(inh.size() >= 1);
            boolean placed = false;
            for (Element q : inh) placed |= Slides.path(q, "spPr", "xfrm") != null;
            assertTrue(placed);
            assertEquals("titleStyle", s.txStyle(p, "title").getLocalName());
            assertEquals("bodyStyle", s.txStyle(p, "subTitle").getLocalName());
            assertEquals("otherStyle", s.txStyle(p, "sldNum").getLocalName());
        }
    }

    @Test public void partNamesResolve() {
        assertEquals("ppt/slideLayouts/slideLayout2.xml", Slides.resolve("ppt/slides/slide1.xml", "../slideLayouts/slideLayout2.xml"));
        assertEquals("ppt/media/image1.png", Slides.resolve("ppt/slides/slide1.xml", "/ppt/media/image1.png"));
        assertEquals("ppt/slides/media/a.png", Slides.resolve("ppt/slides/slide1.xml", "./media/a.png"));
        assertEquals("ppt/media/a picture.png", Slides.resolve("ppt/slides/slide1.xml", "../media/a%20picture.png"));
        assertEquals("ppt/slides/_rels/slide1.xml.rels", Slides.rp("ppt/slides/slide1.xml"));
    }

    static Element color(String xml) throws Exception {
        return Slides.parse(new java.io.ByteArrayInputStream(("<a:x xmlns:a=\"a\">" + xml + "</a:x>").getBytes(StandardCharsets.UTF_8)));
    }

    @Test public void coloursAsPowerPointWorksThemOut() throws Exception {
        Slides.Part none = null;
        // Office theme accent 1 (4472C4): "Darker 25%" is lumMod 75%, "Lighter 40%" lumMod 60% + lumOff 40%: PowerPoint shows 2F5597 and 8FAADC
        assertEquals(0xFF2F5597, Slides.mods(0xFF4472C4, color("<a:lumMod val=\"75000\"/>")));
        assertEquals(0xFF8FAADC, Slides.mods(0xFF4472C4, color("<a:lumMod val=\"60000\"/><a:lumOff val=\"40000\"/>")));
        // tints, worked out in linear light: the banded rows of PowerPoint's default table style are CFD5EA and E9EBF5
        assertEquals(0xFFCFD5EA, Slides.mods(0xFF4472C4, color("<a:tint val=\"40000\"/>")));
        assertEquals(0xFFE9EBF5, Slides.mods(0xFF4472C4, color("<a:tint val=\"20000\"/>")));
        assertEquals(0xFF000000, Slides.mods(0xFF4472C4, color("<a:shade val=\"0\"/>")));
        assertEquals(0x804472C4, Slides.mods(0xFF4472C4, color("<a:alpha val=\"50000\"/>")));
        assertEquals(0xFF4472C4, Slides.mods(0xFF4472C4, color("")));
        // the colour kinds
        Element x = color("<a:srgbClr val=\"FF8000\"/><a:sysClr val=\"windowText\" lastClr=\"000000\"/><a:prstClr val=\"white\"/>"
                + "<a:scrgbClr r=\"100000\" g=\"0\" b=\"50000\"/><a:hslClr hue=\"0\" sat=\"100000\" lum=\"50000\"/><a:schemeClr val=\"phClr\"/>");
        List<Element> k = Slides.kids(x);
        try (ZipFile z = new ZipFile(testdata("slides.pptx"))) {
        Slides t = new Slides(z);
        assertEquals(0xFFFF8000, t.base(k.get(0), none, 0, 0));
        assertEquals(0xFF000000, t.base(k.get(1), none, 0, 0));
        assertEquals(0xFFFFFFFF, t.base(k.get(2), none, 0, 0));
        assertEquals(0xFFFF00BC, t.base(k.get(3), none, 0, 0)); // linear 50% blue is BC in sRGB
        assertEquals(0xFFFF0000, t.base(k.get(4), none, 0, 0));
        assertEquals(0xFF123456, t.base(k.get(5), none, 0xFF123456, 0)); // phClr: the colour the theme style is used with
        }
    }

    @Test public void numbersAndBullets() {
        assertEquals("1.", Slides.autonum(null, 1));
        assertEquals("b)", Slides.autonum("alphaLcParenR", 2));
        assertEquals("(C)", Slides.autonum("alphaUcParenBoth", 3));
        assertEquals("IV.", Slides.autonum("romanUcPeriod", 4));
        assertEquals("ix.", Slides.autonum("romanLcPeriod", 9));
        assertEquals("7", Slides.autonum("arabicPlain", 7));
        assertEquals("▪", Slides.symbol("§", "Wingdings"));
        assertEquals("✔", Slides.symbol("ü", "Wingdings"));
        assertEquals("\u25C6", Slides.symbol("w", "Wingdings")); assertEquals("\u25C6", Slides.symbol("u", "Wingdings")); assertEquals("\u2605", Slides.symbol("\u00AB", "Wingdings"));
        assertEquals("•", Slides.symbol("·", "Symbol")); assertEquals("•", Slides.symbol("\uF0B7", "Symbol")); assertEquals("✔", Slides.symbol("\uF0FC", "Wingdings"));
        assertEquals("◈", Slides.symbol("²", "Wingdings 2")); assertEquals("•", Slides.symbol("\uF0FC", "Arial")); // (each of the fonts its own signs)
        assertEquals("–", Slides.symbol("–", "Arial"));
        assertEquals("•", Slides.symbol(null, null));
        assertTrue(Slides.narrow("Calibri Light")); assertTrue(!Slides.narrow("Arial"));
    }

    @Test public void placeholderKindsMatchAsPowerPointMatchesThem() {
        assertEquals("title", Slides.kind("ctrTitle", false));
        assertEquals("obj", Slides.kind(null, false));
        assertEquals("body", Slides.kind(null, true));
        assertEquals("body", Slides.kind("subTitle", true));
        assertEquals("subTitle", Slides.kind("subTitle", false));
        assertEquals("sldNum", Slides.kind("sldNum", true));
    }

    @Test public void tableStylesFromTheFileOrBuiltIn() throws Exception {
        try (ZipFile z = new ZipFile(testdata("slides.pptx"))) {
            Slides s = Slides.open(z);
            Element pr = color("<a:tableStyleId>{5C22544A-7EE6-4342-B048-85BDC9FD1C3A}</a:tableStyleId>");
            pr.setAttribute("firstRow", "1"); pr.setAttribute("bandRow", "1");
            Element st = s.tableStyle(pr);
            assertNotNull(st);
            assertEquals("{5C22544A-7EE6-4342-B048-85BDC9FD1C3A}", st.getAttribute("styleId")); // the file has no tableStyles.xml entry: the built-in one
            // header row: whole table, band, then the first row's look over them
            List<Element> head = Slides.cellParts(st, pr, 0, 0, 4, 3), body = Slides.cellParts(st, pr, 1, 0, 4, 3), body2 = Slides.cellParts(st, pr, 2, 0, 4, 3);
            assertEquals("firstRow", head.get(head.size() - 1).getLocalName());
            assertEquals("band1H", body.get(body.size() - 1).getLocalName());
            assertEquals("wholeTbl", body2.get(body2.size() - 1).getLocalName()); // band2H holds nothing in this style
            Element grid = color("<a:tableStyleId>{5940675A-B579-460E-94D1-54222C63F5DA}</a:tableStyleId>");
            assertEquals("{5940675A-B579-460E-94D1-54222C63F5DA}", s.tableStyle(grid).getAttribute("styleId"));
        }
    }

    @Test public void titlesNotesTextHiddenSlidesAndTransitions() throws IOException {
        try (ZipFile z = new ZipFile(testdata("show.pptx"))) {
            Slides s = Slides.open(z);
            assertEquals(4, s.count());
            assertEquals("Welcome", s.title(0)); assertEquals("Hidden slide", s.title(1)); assertEquals("Fruit table", s.title(2)); assertEquals(null, s.title(3));
            assertEquals("Say hello to everyone.\nSecond line of notes.", s.notes(0));
            assertEquals("", s.notes(2)); assertEquals("Thank the audience.", s.notes(3));
            assertEquals("Welcome\nA slide show test", s.text(0));
            assertEquals("Fruit table\nFruit\nCount\nApples\n12", s.text(2)); // a table's cells
            assertEquals("Closing thoughts\ngrouped text", s.text(3)); // in a group
            assertTrue(s.hidden(1)); assertTrue(!s.hidden(0)); assertTrue(!s.hidden(2));
            Slides.Move m = s.move(0); // PowerPoint 2010's own transition (in a choice), with its duration
            assertEquals("fade", m.kind); assertEquals("r", m.dir); assertEquals(1200, m.ms); assertEquals(-1, m.after);
            m = s.move(2);
            assertEquals("push", m.kind); assertEquals("u", m.dir); assertEquals(750, m.ms); assertEquals(3000, m.after);
            m = s.move(1);
            assertEquals("none", m.kind); assertEquals(0, m.ms);
        }
    }
    /** An old PowerPoint file's slides, made into the parts of a .pptx. */
    static Slides.Src ppt(String n) throws IOException {
        try (java.io.FileInputStream in = new java.io.FileInputStream(testdata(n))) { return Ppt.open(Docs.cfb(PdfLite.Buf.map(in.getChannel()))); }
    }
    static String part(Slides.Src s, String name) throws IOException { try (java.io.InputStream in = s.open(name)) { return new String(in.readAllBytes(), StandardCharsets.UTF_8); } }
    @Test public void oldPowerPointSlidesNotesHiddenSlidesAndTransitions() throws IOException {
        assertTrue(SlidesActivity.ole(testdata("show.ppt"))); assertTrue(!SlidesActivity.ole(testdata("show.pptx")));
        Slides s = Slides.open(ppt("show.ppt")); // show.pptx as LibreOffice saves it in the PowerPoint 97-2003 format
        assertEquals(4, s.count());
        assertEquals(720f, s.w, 0); assertEquals(540f, s.h, 0);
        assertEquals("Welcome", s.title(0)); assertEquals("Hidden slide", s.title(1)); assertEquals("Fruit table", s.title(2)); assertEquals(null, s.title(3));
        assertEquals("Say hello to everyone.\nSecond line of notes.", s.notes(0));
        assertEquals("", s.notes(2)); assertEquals("Thank the audience.", s.notes(3));
        assertEquals("Welcome\nA slide show test", s.text(0));
        assertEquals("Fruit table\nFruit\nCount\nApples\n12", s.text(2)); // a table's cells
        assertEquals("Closing thoughts\ngrouped text", s.text(3)); // in a group
        assertTrue(s.hidden(1)); assertTrue(!s.hidden(0)); assertTrue(!s.hidden(2));
        Slides.Move m = s.move(2);
        assertEquals("push", m.kind); assertEquals("u", m.dir); assertEquals(750, m.ms);
        assertEquals(3072, m.after); // what the file says: LibreOffice writes its 3 seconds as 3 x 1024 ms
        assertEquals("none", s.move(0).kind); // the first slide's vortex has no PowerPoint 97 kind, and LibreOffice wrote none
    }
    @Test public void oldPowerPointNumberedListsPicturesAndTextStyles() throws IOException {
        Slides.Src p = ppt("shapes.ppt"); // shapes.pptx as LibreOffice saves it in the PowerPoint 97-2003 format
        Slides s = Slides.open(p);
        assertEquals(6, s.count()); assertEquals(960f, s.w, 0); assertEquals(540f, s.h, 0);
        assertEquals("Bullets and levels", s.title(1)); assertEquals("Numbered list", s.title(5));
        String list = part(p, "ppt/slides/slide6.xml"); // numbered by the PowerPoint 2000 records (StyleTextProp9Atom)
        assertEquals(4, list.split("<a:buAutoNum type=\"arabicPeriod\" startAt=\"1\"/>", -1).length - 1);
        assertTrue(part(p, "ppt/slides/_rels/slide4.xml.rels").contains("Target=\"../media/image1.png\""));
        byte[] png; try (java.io.InputStream in = p.open("ppt/media/image1.png")) { png = in.readAllBytes(); }
        assertEquals(p.size("ppt/media/image1.png"), png.length);
        assertEquals("\u0089PNG", new String(png, 0, 4, StandardCharsets.ISO_8859_1));
        try { Ppt.open(java.util.Map.of("Current User", new byte[4])); fail(); } catch (IOException e) { assertEquals("not a PowerPoint 97-2003 file", e.getMessage()); }
        try { Ppt.open(java.util.Map.of("PowerPoint Document", new byte[64], "Current User", new byte[15])); fail(); } catch (IOException e) { assertEquals("a PowerPoint 95 or older file", e.getMessage()); }
    }
    @Test public void oldPowerPointPictureBullets() throws IOException {
        Slides.Src p = ppt("bullets.ppt"); // our own deck with picture bullets, as LibreOffice saves it in the PowerPoint 97-2003 format
        assertEquals("Picture bullets", Slides.open(p).title(0));
        String x = part(p, "ppt/slides/slide1.xml"), rels = part(p, "ppt/slides/_rels/slide1.xml.rels");
        assertEquals(2, x.split("<a:buBlip><a:blip r:embed=\"", -1).length - 1); // the pictures the shape's StyleTextProp9Atom names
        assertEquals(1, x.split("<a:buChar ", -1).length - 1);
        String id = x.substring(x.indexOf("<a:buBlip><a:blip r:embed=\"") + 27, x.indexOf("\"/></a:buBlip>"));
        assertTrue(rels.contains("Id=\"" + id + "\"") && rels.contains("Target=\"../media/bullet0.png\""));
        byte[] png; try (java.io.InputStream in = p.open("ppt/media/bullet0.png")) { png = in.readAllBytes(); } // from the document's BlipCollection9
        assertEquals(p.size("ppt/media/bullet0.png"), png.length);
        assertEquals("\u0089PNG", new String(png, 0, 4, StandardCharsets.ISO_8859_1));
    }
    @Test public void oldPowerPointObjectsShowTheirMetafilePictures() throws IOException {
        Slides.Src p = ppt("charts.ppt"); // our charts.pptx as LibreOffice saves it in the PowerPoint 97-2003 format: each chart an embedded object
        String x = part(p, "ppt/slides/slide1.xml"), rels = part(p, "ppt/slides/_rels/slide1.xml.rels");
        assertEquals(4, x.split("<p:pic>", -1).length - 1); // the object's picture, not a box saying it can't be shown
        assertTrue(!x.contains("not shown"));
        for (int i = 1; i <= 4; i++) {
            assertTrue(rels.contains("Target=\"../media/image" + i + ".emf\""));
            byte[] emf; try (java.io.InputStream in = p.open("ppt/media/image" + i + ".emf")) { emf = in.readAllBytes(); } // kept compressed in the file
            assertEquals(p.size("ppt/media/image" + i + ".emf"), emf.length);
            assertTrue(Metafile.emf(emf));
            float[] sz = Metafile.size(emf);
            assertTrue(sz != null && sz[0] > 100 && sz[1] > 50);
        }
    }
    @Test public void metafileSizes() {
        byte[] w = new byte[40]; // a placeable WMF header: box 0,0-2880,1440 at 1440 units an inch, then a standard header
        int[] v = {0xD7, 0xCD, 0xC6, 0x9A, 0, 0, 0, 0, 0, 0, 0x40, 0x0B, 0xA0, 0x05, 0xA0, 0x05};
        for (int i = 0; i < v.length; i++) w[i] = (byte) v[i];
        w[22] = 1; w[24] = 9; w[26] = 0; w[27] = 3;
        assertTrue(Metafile.wmf(w) && !Metafile.emf(w));
        float[] s = Metafile.size(w);
        assertEquals(192, s[0], 0.01); assertEquals(96, s[1], 0.01); // two inches by one, at 96 dots an inch
        byte[] n = new byte[18 + 10 + 6]; n[0] = 1; n[2] = 9; // no placeable header: the window it sets, in its own units
        n[18] = 5; n[22] = 0x0C; n[23] = 0x02; n[24] = (byte) 200; n[26] = (byte) 144; n[27] = 1; // SETWINDOWEXT y=200, x=400
        s = Metafile.size(n);
        assertEquals(400, s[0], 0.01); assertEquals(200, s[1], 0.01);
        assertEquals(null, Metafile.size(new byte[64]));
    }
    @Test public void oldPowerPointSlideNumbersInTheMastersPlace() throws IOException {
        java.util.Map<String, byte[]> st;
        try (java.io.FileInputStream in = new java.io.FileInputStream(testdata("show.ppt"))) { st = new java.util.HashMap<>(Docs.cfb(PdfLite.Buf.map(in.getChannel()))); }
        byte[] d = st.get("PowerPoint Document").clone();
        assertEquals(0, part(Ppt.open(st), "ppt/slides/slide1.xml").split("type=\"slidenum\"", -1).length - 1); // LibreOffice saved it with no slide numbers
        int n = 0; // every HeadersFootersAtom (the document's, and each slide's own, which come first): fHasSlideNumber only
        for (int i = 0; i + 12 <= d.length; i++) if (d[i] == 0 && d[i + 1] == 0 && (d[i + 2] & 255) == 0xDA && d[i + 3] == 0x0F && d[i + 4] == 4 && d[i + 5] == 0 && d[i + 6] == 0 && d[i + 7] == 0) { d[i + 10] = 8; d[i + 11] = 0; n++; }
        assertTrue(n >= 2);
        st.put("PowerPoint Document", d);
        Slides.Src p = Ppt.open(st);
        String s3 = part(p, "ppt/slides/slide3.xml");
        assertEquals(1, s3.split("type=\"slidenum\"", -1).length - 1); // in the master's slide number place, with its looks
        assertTrue(s3.contains("type=\"slidenum\">") && s3.contains("<a:t>3</a:t></a:fld>"));
    }
    @Test public void partsMadeInMemory() throws IOException {
        java.util.HashMap<String, byte[]> parts = new java.util.HashMap<>();
        try (ZipFile z = new ZipFile(testdata("show.pptx"))) {
            for (java.util.Enumeration<? extends ZipEntry> en = z.entries(); en.hasMoreElements(); ) {
                ZipEntry e = en.nextElement();
                try (java.io.InputStream in = z.getInputStream(e)) { parts.put(e.getName(), in.readAllBytes()); }
            }
        }
        Slides s = Slides.open(Slides.parts(parts));
        assertEquals(4, s.count()); assertEquals("Welcome", s.title(0)); assertEquals("Thank the audience.", s.notes(3));
    }
    @Test public void shapeGuideFormulas() throws Exception {
        java.util.Map<String, Double> v = new java.util.HashMap<>();
        double w = 200, h = 100;
        assertEquals(50, Geom.eval("*/ w 1 4", v, w, h), 1e-9);
        assertEquals(250, Geom.eval("+- w h hc", v, w, h) + 50, 1e-9); // 200 + 100 - 100
        assertEquals(150, Geom.eval("+/ w h 2", v, w, h), 1e-9);
        assertEquals(7, Geom.eval("?: 0 3 7", v, w, h), 0); assertEquals(3, Geom.eval("?: 1 3 7", v, w, h), 0);
        assertEquals(5400000, Geom.eval("at2 0 5", v, w, h), 1e-3); // straight down: 90 degrees
        assertEquals(50, Geom.eval("cos 100 3600000", v, w, h), 1e-9); // 100 cos 60 degrees
        assertEquals(50, Geom.eval("sin 100 1800000", v, w, h), 1e-9);
        assertEquals(13, Geom.eval("mod 3 4 12", v, w, h), 1e-9);
        assertEquals(10, Geom.eval("pin 10 5 20", v, w, h), 0); assertEquals(20, Geom.eval("pin 10 25 20", v, w, h), 0); assertEquals(15, Geom.eval("pin 10 15 20", v, w, h), 0);
        assertEquals(Math.sqrt(2) * 50, Geom.eval("cat2 100 1 1", v, w, h), 1e-9);
        assertEquals(25, Geom.value("wd8", v, w, h), 0); assertEquals(100.0 / 3, Geom.value("hd3", v, w, h), 1e-9); assertEquals(50, Geom.value("ssd2", v, w, h), 0);
        assertEquals(16200000, Geom.value("3cd4", v, w, h), 0); assertEquals(100, Geom.value("vc", v, w, h) * 2, 0);
        // a preset's adjust values, the shape's own over them, then its guides
        Element def = Geom.preset("roundRect");
        assertNotNull(def);
        java.util.Map<String, Double> g = Geom.guides(def, null, 2000, 1000);
        assertEquals(16667, g.get("adj"), 0); assertEquals(1000 * 16667 / 100000.0, g.get("x1"), 1e-6);
        Element own = color("<a:avLst><a:gd name=\"adj\" fmla=\"val 50000\"/></a:avLst>");
        assertEquals(500, Geom.guides(def, own, 2000, 1000).get("x1"), 1e-9);
        for (String n : new String[]{"rect", "ellipse", "cloud", "wedgeRoundRectCallout", "curvedRightArrow", "flowChartMagneticDisk", "gear9", "leftRightRibbon"}) assertNotNull(n, Geom.preset(n));
        assertEquals(null, Geom.preset("noSuchShape"));
        // DrawingML arc angles are as seen on the ellipse: 45 degrees on a 2:1 ellipse is atan(2) on its circle
        assertEquals(Math.atan(2), Geom.param(45, 200, 100), 1e-9);
        assertEquals(Math.toRadians(270), Geom.param(270, 200, 100), 1e-9);
        assertEquals(Math.toRadians(-90), Geom.param(-90, 200, 100), 1e-9);
    }
    static void zip(File f, String text) throws IOException {
        try (ZipOutputStream z = new ZipOutputStream(new FileOutputStream(f))) {
            z.putNextEntry(new ZipEntry("ppt/slides/slide1.xml")); z.write(text.getBytes(StandardCharsets.UTF_8)); z.closeEntry();
        }
    }

    @Test public void chartAxesNumbersAndPoints() throws Exception {
        // bounds as Excel picks them: from zero, a twentieth of the span past the data, a unit of 1, 2 or 5 times a power of ten
        double[] r = Charts.auto(2.5, 4.5); assertEquals(0, r[0], 1e-9); assertEquals(5, r[1], 1e-9); assertEquals(1, r[2], 1e-9);
        r = Charts.auto(980, 1540); assertEquals(0, r[0], 1e-9); assertEquals(1800, r[1], 1e-9); assertEquals(200, r[2], 1e-9);
        r = Charts.auto(-2, 11); assertEquals(-4, r[0], 1e-9); assertEquals(12, r[1], 1e-9); assertEquals(2, r[2], 1e-9);
        r = Charts.auto(95, 100); assertTrue("bunched data doesn't start at zero", r[0] > 0);
        assertEquals(1, Charts.nice(.945), 1e-12); assertEquals(200, Charts.nice(323.4), 1e-9); assertEquals(2, Charts.nice(2.52), 1e-12);
        assertEquals(2, Charts.next(1), 1e-12); assertEquals(5, Charts.next(2), 1e-12); assertEquals(10, Charts.next(5), 1e-12); assertEquals(.5, Charts.next(.2), 1e-12);
        // labels: number formats, General without float noise, dates
        assertEquals("1,200", Charts.number(1200, "#,##0"));
        assertEquals("40%", Charts.number(.4, "0%"));
        assertEquals("0.3", Charts.number(.1 + .2, "General"));
        assertEquals("-350", Charts.number(-350, null));
        String jan = java.time.Month.JANUARY.getDisplayName(java.time.format.TextStyle.SHORT, java.util.Locale.getDefault());
        assertEquals(jan + "-26", Charts.number(46023, "mmm-yy"));
        assertEquals("1/1/2026", Charts.number(46023, "m/d/yyyy"));
        assertEquals(jan, Charts.number(46023, "[$-409]mmm"));
        assertEquals("1 de " + java.time.Month.JANUARY.getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.getDefault()), Charts.number(46023, "d\" de \"mmmm;@")); // quoted text has no codes
        assertEquals("1 d 2026", Charts.number(46023, "d \\d yyyy")); assertEquals("1/1/2026 18:00", Charts.number(46023.75, "m/d/yyyy h:mm")); assertEquals("1/1/2026", Charts.number(46023, "[Red]m/d/yyyy_)"));
        assertEquals("06:00", Charts.number(.25, "h:mm")); assertEquals("30:30", Charts.number(30.5 / 24, "[h]:mm")); assertEquals("0.25 h", Charts.number(.25, "0.00\" h\""));
        assertEquals("2/1/2030", Charts.number(46023, "d/m/yyyy", true)); // counted from 1904: 1,462 days later
        // points cached with a chart: by index, missing ones null, as many as ptCount says
        Element c = Slides.parse("<c:numCache xmlns:c='http://schemas.openxmlformats.org/drawingml/2006/chart'><c:formatCode>General</c:formatCode>"
                + "<c:ptCount val='4'/><c:pt idx='0'><c:v>1.5</c:v></c:pt><c:pt idx='2'><c:v>-3</c:v></c:pt></c:numCache>");
        String[] t = Charts.texts(c);
        assertEquals(4, t.length); assertEquals("1.5", t[0]); assertEquals(null, t[1]); assertEquals("-3", t[2]); assertEquals(null, t[3]);
        double[] v = Charts.numbers(t); assertEquals(1.5, v[0], 0); assertTrue(Double.isNaN(v[1])); assertEquals(-3, v[2], 0);
        Element ref = Slides.parse("<c:cat xmlns:c='http://schemas.openxmlformats.org/drawingml/2006/chart'><c:multiLvlStrRef><c:multiLvlStrCache><c:ptCount val='2'/>"
                + "<c:lvl><c:pt idx='0'><c:v>Jan</c:v></c:pt><c:pt idx='1'><c:v>Feb</c:v></c:pt></c:lvl><c:lvl><c:pt idx='0'><c:v>2026</c:v></c:pt></c:lvl></c:multiLvlStrCache></c:multiLvlStrRef></c:cat>");
        t = Charts.texts(Charts.cache(ref));
        assertEquals(2, t.length); assertEquals("Jan", t[0]); assertEquals("Feb", t[1]);
    }

    @Test public void notAPresentation() throws IOException {
        File f = File.createTempFile("deck", ".pptx"); f.deleteOnExit();
        zip(f, "x");
        try (ZipFile z = new ZipFile(f)) { Slides.open(z); fail(); } catch (IOException e) { assertTrue(e.getMessage(), e.getMessage().contains("not a valid PowerPoint file")); }
    }

    static final String TX = "<p:txBody><a:bodyPr/><a:lstStyle/><a:p><a:pPr algn=\"ctr\"/><a:r><a:rPr lang=\"en-US\" b=\"1\"/><a:t>Hello </a:t></a:r><a:r><a:rPr lang=\"en-US\" i=\"1\"/><a:t>big</a:t></a:r>"
            + "<a:br><a:rPr lang=\"en-US\"/></a:br><a:r><a:rPr lang=\"en-US\"/><a:t>world &amp; you</a:t></a:r><a:endParaRPr lang=\"en-US\"/></a:p>"
            + "<a:p><a:fld id=\"{1}\" type=\"slidenum\"><a:rPr lang=\"en-US\"/><a:t>3</a:t></a:fld><a:r><a:rPr sz=\"1200\"/><a:t> of 9</a:t></a:r></a:p>"
            + "<a:p><a:pPr lvl=\"1\"/><a:endParaRPr lang=\"en-US\" sz=\"2000\"/></a:p></p:txBody>";
    static final char BR = Word.BREAK;

    @Test public void slideTextAsLines() {
        assertEquals("Hello big" + BR + "world & you\n3 of 9\n", SlideText.lines(TX));
        assertEquals(TX, SlideText.apply(TX, SlideText.lines(TX))); // nothing changed: the same XML
    }
    @Test public void slideTextEditsKeepTheRunsLook() {
        String l = SlideText.lines(TX);
        // a word changed: its run takes the change, the others stay
        String out = SlideText.apply(TX, l.replace("big", "small <b>"));
        assertTrue(out, out.contains("<a:r><a:rPr lang=\"en-US\" b=\"1\"/><a:t>Hello </a:t></a:r><a:r><a:rPr lang=\"en-US\" i=\"1\"/><a:t>small &lt;b&gt;</a:t></a:r><a:br><a:rPr lang=\"en-US\"/></a:br>"));
        assertEquals(l.replace("big", "small <b>"), SlideText.lines(out));
        // text typed into the empty paragraph: a run with its end properties
        out = SlideText.apply(TX, l + "New");
        assertTrue(out, out.contains("<a:p><a:pPr lvl=\"1\"/><a:r><a:rPr lang=\"en-US\" sz=\"2000\"/><a:t>New</a:t></a:r><a:endParaRPr lang=\"en-US\" sz=\"2000\"/></a:p>"));
        // a break typed, a break deleted; the field keeps its place
        out = SlideText.apply(TX, l.replace("Hello big" + BR + "world", "Hello" + BR + "big world"));
        assertEquals(l.replace("Hello big" + BR + "world", "Hello" + BR + "big world"), SlideText.lines(out));
        assertTrue(out, out.contains("<a:t>Hello</a:t></a:r><a:br><a:rPr lang=\"en-US\" b=\"1\"/></a:br><a:r><a:rPr lang=\"en-US\" i=\"1\"/><a:t>big</a:t></a:r><a:r><a:rPr lang=\"en-US\"/><a:t> world &amp; you</a:t>")); // big stays italic
        out = SlideText.apply(TX, l.replace("3 of 9", "3 of 10"));
        assertTrue(out, out.contains("<a:fld id=\"{1}\" type=\"slidenum\"><a:rPr lang=\"en-US\"/><a:t>3</a:t></a:fld><a:r><a:rPr sz=\"1200\"/><a:t> of 10</a:t></a:r>"));
    }
    @Test public void slideTextLinesAddedAndDeleted() {
        String l = SlideText.lines(TX);
        // a line added after the first: its paragraph's properties and first run's look
        String out = SlideText.apply(TX, l.replace("you\n", "you\nAdded\n"));
        assertTrue(out, out.contains("</a:p><a:p><a:pPr algn=\"ctr\"/><a:r><a:rPr lang=\"en-US\" b=\"1\"/><a:t>Added</a:t></a:r><a:endParaRPr lang=\"en-US\"/></a:p><a:p><a:fld"));
        assertEquals(l.replace("you\n", "you\nAdded\n"), SlideText.lines(out));
        // a line deleted: its paragraph goes; all deleted: one empty paragraph stays
        out = SlideText.apply(TX, l.replace("3 of 9\n", ""));
        assertFalse(out.contains("slidenum")); assertEquals(l.replace("3 of 9\n", ""), SlideText.lines(out));
        out = SlideText.apply(TX, "");
        assertEquals("<p:txBody><a:bodyPr/><a:lstStyle/><a:p><a:pPr lvl=\"1\"/><a:endParaRPr lang=\"en-US\" sz=\"2000\"/></a:p></p:txBody>", out); // the empty one stays
        // a body without paragraphs gets plain ones
        assertEquals("<p:txBody><a:bodyPr/><a:p><a:r><a:t>x</a:t></a:r></a:p></p:txBody>", SlideText.apply("<p:txBody><a:bodyPr/></p:txBody>", "x"));
        for (String e : new String[]{"", "a\nb", "Hello big world & you", BR + "\n\n" + BR}) Word.wellFormedOrThrow(SlideText.apply(TX, e).replace("<p:txBody>", "<p:txBody xmlns:p=\"p\" xmlns:a=\"a\">"));
    }

    static Ppt pptOf(File f) throws IOException { try (java.io.FileInputStream in = new java.io.FileInputStream(f)) { return (Ppt) Ppt.open(Docs.cfb(PdfLite.Buf.map(in.getChannel()))); } }
    /** Text box k of slide part in f changed to text, saved into f as the app saves it. */
    static void pptEdit(File f, String part, int k, String text) throws IOException {
        Ppt p = pptOf(f); String x = part(p, part), tx = Ppt.txBodies(x).get(k);
        byte[][] st = p.save(java.util.Map.of(part, x.replace(tx, SlideText.apply(tx, text)).getBytes(StandardCharsets.UTF_8)));
        Cfb.replace(f, java.util.Map.of("PowerPoint Document", st[0], "Current User", st[1]));
    }
    @Test public void oldPowerPointTextSavedInPlace() throws IOException {
        File f = File.createTempFile("edit", ".ppt"); f.deleteOnExit();
        java.nio.file.Files.copy(testdata("show.ppt").toPath(), f.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        long before = f.length();
        pptEdit(f, "ppt/slides/slide1.xml", 0, "Welcome back");                    // the title: text of the slide list
        pptEdit(f, "ppt/slides/slide1.xml", 1, "A slide show test, saved twice"); // a second save, after the first
        pptEdit(f, "ppt/slides/slide3.xml", 3, "Pears");                           // a table cell: a shape's own text
        Ppt p = pptOf(f);
        List<String> b = Ppt.txBodies(part(p, "ppt/slides/slide1.xml")), c = Ppt.txBodies(part(p, "ppt/slides/slide3.xml"));
        assertEquals("Welcome back", SlideText.lines(b.get(0))); assertEquals("A slide show test, saved twice", SlideText.lines(b.get(1)));
        assertEquals("Fruit table", SlideText.lines(c.get(0))); assertEquals("Pears", SlideText.lines(c.get(3))); assertEquals("12", SlideText.lines(c.get(4)));
        assertTrue(f.length() - before + " bytes added", f.length() - before < 16384); // only the changes were added
        assertEquals(4, p.count());
    }
    /** As the Save button does it: the whole file made anew, checked by reading it back; every part not edited byte for byte as it was. */
    @Test public void savedPresentationsReadBackAsEdited() throws IOException {
        for (String n : new String[]{"show.pptx", "show.ppt"}) {
            boolean old = n.endsWith(".ppt"); String part = "ppt/slides/slide1.xml";
            File out = File.createTempFile("saved", old ? ".ppt" : ".pptx"); out.deleteOnExit();
            try (ZipFile z = old ? null : new ZipFile(testdata(n))) {
                Slides s = old ? Slides.open(ppt(n)) : Slides.open(z);
                s.save(z, testdata(n), out); // nothing edited: a copy
                if (old) assertArrayEquals(java.nio.file.Files.readAllBytes(testdata(n).toPath()), java.nio.file.Files.readAllBytes(out.toPath()));
                String x = s.raw(part), tx = Ppt.txBodies(x).get(0), typed = "Bon<jour> & “hi” \uD83D\uDE00\nsecond" + Word.BREAK + "line";
                s.edits.put(part, x.replace(tx, SlideText.apply(tx, typed)).getBytes(StandardCharsets.UTF_8));
                s.save(z, testdata(n), out);
                try (ZipFile b = old ? null : new ZipFile(out)) {
                    Slides t = old ? Slides.open(pptOf(out)) : Slides.open(b);
                    assertEquals(typed, Slides.texts(t.raw(part)).get(0)); assertEquals(s.slides, t.slides);
                    for (String p : s.slides) if (!p.equals(part)) assertEquals(Slides.texts(s.raw(p)), Slides.texts(t.raw(p)));
                    if (b != null) for (java.util.Enumeration<? extends ZipEntry> e = z.entries(); e.hasMoreElements(); ) {
                        String p = e.nextElement().getName(); if (p.equals(part)) continue;
                        assertArrayEquals(p, z.getInputStream(z.getEntry(p)).readAllBytes(), b.getInputStream(b.getEntry(p)).readAllBytes());
                    }
                }
                s.edits.put(part, "<broken".getBytes(StandardCharsets.UTF_8)); // a slide that doesn't read back is refused
                if (!old) s.edits.put("ppt/presentation.xml", "<broken".getBytes(StandardCharsets.UTF_8));
                try { s.save(z, testdata(n), out); fail(); } catch (IOException e) { /* so the file itself is not touched */ }
            }
        }
    }
    @Test public void oldPowerPointTextKeepsItsLooks() throws IOException {
        File f = File.createTempFile("edit", ".ppt"); f.deleteOnExit();
        java.nio.file.Files.copy(testdata("shapes.ppt").toPath(), f.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        Ppt p0 = pptOf(f); String was = Ppt.txBodies(part(p0, "ppt/slides/slide2.xml")).get(1);
        String l = SlideText.lines(was);
        pptEdit(f, "ppt/slides/slide2.xml", 1, l.replace("Second level detail", "Second level detail, changed").replace("Back to the first level\n", "Back to the first level\nA new line here\n"));
        String now = Ppt.txBodies(part(pptOf(f), "ppt/slides/slide2.xml")).get(1);
        assertEquals(l.replace("Second level detail", "Second level detail, changed").replace("Back to the first level\n", "Back to the first level\nA new line here\n"), SlideText.lines(now));
        // each paragraph as it was: the changed one still at the second level, the run after the new line still bold and red
        List<int[]> ps = SlideText.paras(now), qs = SlideText.paras(was);
        assertEquals(qs.size() + 1, ps.size());
        assertEquals(pPr(was, qs.get(1)), pPr(now, ps.get(1)));
        assertEquals(pPr(was, qs.get(qs.size() - 1)), pPr(now, ps.get(ps.size() - 1)));
        assertEquals(was.substring(qs.get(qs.size() - 1)[0], qs.get(qs.size() - 1)[1]), now.substring(ps.get(ps.size() - 1)[0], ps.get(ps.size() - 1)[1]));
    }
    @Test public void oldPowerPointEditThatCantBeSavedIsRefusedAtOnce() throws IOException {
        // show.pptx with its table's "12" cell emptied, made a .ppt by LibreOffice: an empty cell has no text records to write
        File f = File.createTempFile("cell", ".ppt"); f.deleteOnExit();
        try (java.io.InputStream in = new java.util.zip.GZIPInputStream(SlidesTest.class.getResourceAsStream("/docs/emptycell.ppt.gz"))) { java.nio.file.Files.write(f.toPath(), in.readAllBytes()); }
        Ppt p = pptOf(f); String name = "ppt/slides/slide3.xml", x = part(p, name); List<String> tb = Ppt.txBodies(x);
        assertEquals("", SlideText.lines(tb.get(4))); assertEquals("Apples", SlideText.lines(tb.get(3)));
        java.util.Map<String, byte[]> cell = java.util.Map.of(name, x.replace(tb.get(4), SlideText.apply(tb.get(4), "12")).getBytes(StandardCharsets.UTF_8));
        try { p.check(cell); fail(); } catch (IOException e) { assertTrue(e.getMessage(), e.getMessage().contains("empty in a .ppt file")); }
        try { p.save(cell); fail(); } catch (IOException e) { assertTrue(e.getMessage(), e.getMessage().contains("empty in a .ppt file")); }
        p.check(java.util.Map.of(name, x.replace(tb.get(3), SlideText.apply(tb.get(3), "Pears")).getBytes(StandardCharsets.UTF_8))); // the cell next to it can
        pptEdit(f, name, 3, "Pears");
        assertEquals("Pears", SlideText.lines(Ppt.txBodies(part(pptOf(f), name)).get(3)));
    }
    static String pPr(String tx, int[] para) { return SlideText.parse(tx.substring(para[0], para[1])).ppr; }
}
