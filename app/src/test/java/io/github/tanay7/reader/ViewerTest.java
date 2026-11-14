package io.github.tanay7.reader;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import org.junit.Test;

/** ViewerActivity's pure parts: how much of a text file is read, and where a document's notes are kept. */
public class ViewerTest {
    @Test public void readsUpToTheLimitAndTellsWhetherMoreFollows() throws IOException {
        int max = ViewerActivity.MAXB;
        for (int n : new int[]{0, 1, 65536, max - 1, max, max + 1, max + 70_000}) {
            boolean[] cut = {true};
            byte[] b = ViewerActivity.readUpTo(new ByteArrayInputStream(new byte[n]), cut);
            assertEquals(n + " bytes", n > b.length, cut[0]); // cut exactly when bytes were left out (a file of exactly MAXB bytes is whole)
            assertTrue(n + " bytes", b.length >= Math.min(n, max) && b.length <= Math.min(n, max + 65535));
        }
    }

    @Test public void notesOfAConvertedViewAreKeptApartFromItsSource() {
        String u = "content://x/page.html", hex = Integer.toHexString(u.hashCode()) + ".json";
        assertEquals(hex, ViewerActivity.sideName(u, false, "html"));                                           // the HTML itself
        assertEquals(Integer.toHexString((u + "#converted").hashCode()) + ".json", ViewerActivity.sideName(u, true, "html")); // the formatted page
        assertEquals(Integer.toHexString("content://x/a.docx".hashCode()) + ".json", ViewerActivity.sideName("content://x/a.docx", true, "docx")); // converted since v3.1: kept
        assertNotEquals(ViewerActivity.sideName("file:///m.eml", false, "eml"), ViewerActivity.sideName("file:///m.eml", true, "eml"));      // v3.1 showed .eml as text
        for (String e : ViewerActivity.SINCE31) assertTrue(e, ViewerActivity.CONVERT.contains(e));
    }
}
