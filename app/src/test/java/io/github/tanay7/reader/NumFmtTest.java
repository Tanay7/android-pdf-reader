package io.github.tanay7.reader;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

/** Excel number formats, as Excel shows each value. */
public class NumFmtTest {
    static void is(String want, double v, String code) { assertEquals(code + " with " + v, want, NumFmt.format(v, code)); }

    @Test public void decimalsGroupingAndPercent() {
        is("1235", 1234.5, "0");
        is("3.14", 3.14159, "0.00");
        is("2.68", 2.675, "0.00"); // half away from zero, on the decimal value
        is("1,234,568", 1234567.891, "#,##0");
        is("-1,234.50", -1234.5, "#,##0.00");
        is("0", 0, "#,##0");
        is("", 0, "#,###");
        is("13%", 0.125, "0%");
        is("12.5%", 0.125, "0.0%");
        is("-7.25%", -0.0725, "0.00%");
        is(".5", 0.5, "#.##");
        is("5.", 5, "#.##");
        is("1.2", 1.2, "0.0#");
        is("1.23", 1.234, "0.0#");
        is("00042", 42, "00000");
        is("555-123-4567", 5551234567d, "000-000-0000");
        is("1,235", 1234567, "#,##0,");
        is("1.2M", 1234567, "0.0,,\"M\"");
        is("100000000000000000000.00", 1e20, "0.00");
    }

    @Test public void textCurrencySectionsAndScientific() {
        is("$1,234.50", 1234.5, "$#,##0.00");
        is("1.50days", 1.5, "[Red]0.00\"days\"");
        is("€ 1,234.50", 1234.5, "[$€-407] #,##0.00");
        is("$1,234.50", 1234.5, NumFmt.builtin(7));
        is("($1,234.50)", -1234.5, NumFmt.builtin(7)); // the negative section: brackets, no minus
        is("(5)", -5, "#,##0;(#,##0)");
        is("zero", 0, "#,##0;(#,##0);\"zero\"");
        is("$-", 0, NumFmt.builtin(44)); // accounting: a dash for zero
        is("$ 1,234.56", 1234.56, "\"$\" #,##0.00");
        is("1 234", 1234, "#\\ ##0"); // an escaped space between digits
        is("1.23E+04", 12345, "0.00E+00");
        is("1.23E-04", 0.000123, "0.00E+00");
        is("0.00E+00", 0, "0.00E+00");
        is("12.3E+3", 12345, "##0.0E+0");
        is("1E5", 100000, "0E-0");
        is("-0", -0.001, "0");
    }

    @Test public void emptySectionsShowNothing() {
        is("", 0, "0;-0;;@"); is("5", 5, "0;-0;;@"); is("-5", -5, "0;-0;;@"); // the format Excel's help gives to hide zeros
        for (double v : new double[]{1.5, -1.5, 0}) is("", v, ";;;");
        is("1.50", 1.5, "0.00;"); is("", -1.5, "0.00;"); is("0.00", 0, "0.00;");
        is("", 3, ";-0"); is("-3", -3, ";-0");
    }
    @Test public void theLastSectionWithAnAtSignIsForText() {
        is("-1.50", -1.5, "0.00;@"); is("0.00", 0, "0.00;(0.00);@"); is("(1.50)", -1.5, "0.00;(0.00);@"); is("-", 0, "0.00;(0.00);\"-\";@");
    }

    @Test public void leftToGeneral() {
        for (String c : new String[]{"General", "@", "", "# ?/?", "m/d/yyyy", "h:mm", "[h]:mm:ss", "[>=100]0;0.00", "yyyy-mm-dd", "General;[Red]-General"})
            assertNull(c, NumFmt.format(3.5, c));
        assertNull(NumFmt.format(Double.NaN, "0.00"));
        assertNull(NumFmt.format(1, null));
        assertEquals(4, NumFmt.sections("#,##0;[Red](#,##0);\"zero;\";@").size()); // a ';' in quotes doesn't split
        assertEquals("0.00%", NumFmt.builtin(10));
        assertNull(NumFmt.builtin(100));
    }
}
