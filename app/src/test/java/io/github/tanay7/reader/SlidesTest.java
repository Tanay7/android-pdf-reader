package io.github.tanay7.reader;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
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
        assertEquals("•", Slides.symbol("·", "Symbol"));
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

    @Test public void theDrawingIsNamedByTheFilesContent() throws IOException {
        File a = File.createTempFile("deck", ".pptx"), b = File.createTempFile("deck", ".pptx"); a.deleteOnExit(); b.deleteOnExit();
        zip(a, "slide one"); zip(b, "slide one");
        String ka, kb;
        try (ZipFile z = new ZipFile(a)) { ka = Slides.key(z); }
        try (ZipFile z = new ZipFile(b)) { kb = Slides.key(z); }
        assertEquals(ka, kb); assertEquals(32, ka.length());
        zip(b, "slide 1");
        try (ZipFile z = new ZipFile(b)) { assertNotEquals(ka, Slides.key(z)); }
    }
    static void zip(File f, String text) throws IOException {
        try (ZipOutputStream z = new ZipOutputStream(new FileOutputStream(f))) {
            z.putNextEntry(new ZipEntry("ppt/slides/slide1.xml")); z.write(text.getBytes(StandardCharsets.UTF_8)); z.closeEntry();
        }
    }

    @Test public void notAPresentation() throws IOException {
        File f = File.createTempFile("deck", ".pptx"); f.deleteOnExit();
        zip(f, "x");
        try (ZipFile z = new ZipFile(f)) { Slides.open(z); fail(); } catch (IOException e) { assertTrue(e.getMessage(), e.getMessage().contains("not a valid PowerPoint file")); }
    }
}
