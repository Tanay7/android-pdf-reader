package io.github.tanay7.reader;

import java.util.Locale;

/**
 * The signs of the symbol fonts Office writes with: Symbol, Wingdings (1 to 3) and Webdings. Android has none of these
 * fonts: without this a tick is "\u00FC", a Greek alpha "a" and a box to tick an empty frame. Each sign is given as the
 * Unicode character that shows it, or, where Android's own fonts lack that one, as the nearest they have.
 *
 * Which character each sign is comes from dingbat-to-unicode (BSD 2-Clause, Copyright (c) 2021 Michael Williamson).
 */
final class Symbols {
    private Symbols() { }
    /** Each font's signs 0x20 to 0xFF (a space: there is none). */
    private static final String[] SIGNS = {
            // Symbol
            " !∀#∃%&∋()*+,−./0123456789:;<=>?≅ΑΒΧΔΕΦΓΗΙϑΚΛΜΝΟΠΘΡΣΤΥςΩ"
            + "ΞΨΖ[∴]⊥_‾αβχδεφγηιϕκλμνοπθρστυϖωξψζ{|}~                 "
            + "                €ϒ′≤⁄∞ƒ♣♦♥♠↔←↑→↓°±″≥×∝∂•÷≠≡≈…|—↵ℵℑℜ℘⊗⊕∅∩"
            + "∪⊃⊇⊄⊂⊆∈∉∠∇®©™∏√⋅¬∧∨⇔⇐⇑⇒⇓◊⟨®©™∑⎛⎜⎝⎡⎢⎣⎧⎨⎩⎪ ⟩∫⌠⎮⌡⎞⎟⎠⎤⎥⎦⎫⎬⎭ ",
            // Wingdings
            " ✏✂✁👓🔔📖🕯☎✆✉✉📪📫📬📭📁📂📄📃📑🗄⌛⌨🖱🖲💻💾💾💾✇✍✍✌👌👍👎☜☞☝☟🖐☺😐☹💣☠🏳⚐✈☼💧❄✝✞✞"
            + "✠✡☪☯🕉☸♈♉♊♋♌♍♎♏♐♑♒♓&&●❍■□□❏❒◆◆◆❖◆☒▣⌘✿❀❝❞▯⓪➀➁➂➃➄➅➆➇➈➉⓿➊➋➌➍"
            + "➎➏➐➑➒➓❧❧❧❧❧❧❧❧·•▪○○○◉◎❍▪◻▲✦★✶✸✹✵⌖⌖✧✧⍰✪✰🕐🕑🕒🕓🕔🕕🕖🕗🕘🕙🕚🕛↙↘↖↗↰"
            + "↱↲↳❖❖❧❧❧❧❧❧❧❧⌫⌦◀➢▲▼⇦⇨⇧⇩←➔↑↓↖↗↙↘←➔↑↓↖↗↙↘⇦⇨⇧⇩⬄⇳⬁⬀⬃⬂▭▫✗✔☒☑ ",
            // Wingdings 2
            " 🖊🖋🖌🖍✄✂☏📞📝📝📝📝📝📝📄📄📄📋🗑▭🖥🖨📠💿📼🖱🖱👍👎☜☞☜☞👈👉☚☛☝☟☝☟👆👇☝☟✋✗✓☒☑☒☒⊗⊗⊘"
            + "⦸&&&&‽‽‽‽❧❧❧❧❧❧❧❧⓪①②③④⑤⑥⑦⑧⑨⑩⓿❶❷❸❹❺❻❼❽❾❿ ☉🌕☽☾⸿✝✝🕜🕝🕞🕟🕠🕡🕢🕣🕤"
            + "🕥🕦🕧❖❖⋅•⦁●○○○○⊙⦿▪▪◾■□□□□▣▣▣▣◆◆⬩⬥◇◈◈◈◈◆◆⬪⬧◊◈◖◗◓◒■◆⬟⬟⬣⬢⬢⬢✚✚"
            + "✚✚✚✚✚✕✕✕✖✖✖✖✱✱✱✱✱✱✱✱✱✱✱✱✳✳✳✳✳▲▲✦✦★★✶✶✸✸✹✹▲✦✯✶✹✦✦※⁂      ",
            // Wingdings 3
            " ←→↑↓↖↗↙↘←→↑↓↖↘↑↓↔↕←→↑↓↓←→←→←→←→↵↳↵↳←←⇥↧⇇⇉⇈⇊↶↶↶↶↻↺⎋⌤⌃⌥␣⍽"
            + "⇪⇧⇦⇨⇦⇨⇦⇨⇦⇨⇦⇨⇦⇨←→↑↓↖↗↙↘↔↕▲▼△▽◀▶◁▷◣◢◤◥◀▶▲ ▼▲▼◀▶◀▶▲▼←→↑↓←→↑"
            + "↓←→↑↓←→↑↓←→↑↓←→↑↓←→↑↓←→←→←→←▬▬▬▬→←→←→←→↑↓←→↑↓←→↑↓←→↑↓←→↑"
            + "↓←→←→←→←→←→↑↓↖↗↙↘←→↑↓↖↗↙↘←→↑↓↖↗↙↘◀▶▲▼⇦⇨⇧⇩               ",
            // Webdings
            " 🕷🕸⊘🕶🏆🎖🖇🗨💬💭⚡🌶🎗▒╱▁□❐◀▶▲▼⏪⏩⏮⏭⏸⏹⏺A🗳🛠🏗🏘🏙🏚🏜🏭🏛🏠🏖🏝🛣🔍🏔👁👂🏞🏕🛤🏟🛳📣📢🔊"
            + "🔈❥💐💭╲💭💬💬↺✔🚲⬜🛡📦🚒⬛🚑ℹ🛩🛰✦🕴⬤🛥🚔↻✖❓🚆🚇🚍⛳⦸⊖🚭💭⏐🗯⚡ 🚹🚺🚹🚺🚼👽🏋⛷🏂🏌🏊🏄🏍🏎🚘📈"
            + "🛢💰🏷💳👪🗡👄🗣✯📧📧✉✉📄📄📄🕵🕰▦☒📋🗒🗓📖📚🗞📃🗃🗂🖼🎭♫🎹🎙🎧💿🎞📷🎟🎬📽📹📻📻🎚🎛📺💻🖥⌨💻🕹🎮📞📞📟"
            + "📱☎🖨🔢📁💾🗜🔒🔓🗝📥📤🕳☀🌤🌥🌦☁🌨🌧🌩🌪🌬🌫🌜🌡🛋🛏🍽🍸🛎🛍Ⓟ♿△📌🎓✳✳✳✳✈🐿🐦🐟🐕🐈🚀🚀🚀🚀🗺🌍🌏🌎🕊"};
    private static final int[][] CODES = new int[SIGNS.length][];

    /** Which of the fonts a typeface is, or -1: an ordinary one. */
    private static int font(String face) {
        if (face == null || face.isEmpty()) return -1;
        switch (face.trim().toLowerCase(Locale.ROOT)) {
            case "symbol": case "symbolmt": case "symbol mt": return 0;
            case "wingdings": case "wingdings-regular": return 1;
            case "wingdings 2": case "wingdings2": return 2;
            case "wingdings 3": case "wingdings3": return 3;
            case "webdings": return 4;
            default: return -1;
        }
    }
    static boolean is(String face) { return font(face) >= 0; }
    /** What character c looks like in a typeface, or null if it is an ordinary typeface or has no such sign. Office also writes c as 0xF000 + c. */
    static String of(String face, int c) {
        int f = font(face);
        if (f < 0) return null;
        if (c >= 0xF000 && c <= 0xF0FF) c -= 0xF000;
        if (c < 0x20 || c > 0xFF) return null;
        int[] t = CODES[f]; if (t == null) CODES[f] = t = SIGNS[f].codePoints().toArray();
        int u = t[c - 0x20];
        return u != ' ' ? new String(Character.toChars(u)) : c == ' ' ? " " : null;
    }
    /** Whether c is a symbol font's character as Office writes it: 0xF000 + its code there. */
    static boolean coded(char c) { return c >= '\uF020' && c <= '\uF0FF'; }
    /** Some text in a typeface, as it shows: the text itself in an ordinary one. */
    static String text(String face, String s) { return text(face, null, s); }
    /** As text(face, s); signs: the symbol font for the characters that need one (coded) in ordinary text, or null. */
    static String text(String face, String signs, String s) {
        boolean all = is(face); StringBuilder b = null;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i); String u = all ? of(face, c) : coded(c) ? of(signs, c) : null;
            if (u != null && b == null) b = new StringBuilder(s.length() + 8).append(s, 0, i);
            if (u != null) b.append(u); else if (b != null) b.append(c);
        }
        return b == null ? s : b.toString();
    }
    /** The sign w:sym's attributes name (w:font, w:char: hexadecimal); a frame if it isn't known; "" if it names none. */
    static String sym(String a) {
        String v = Docs.attr(a, "w:char"); int c;
        try { c = Integer.parseInt(String.valueOf(v).trim(), 16); } catch (NumberFormatException e) { return ""; }
        String u = of(Docs.attr(a, "w:font"), c);
        if (u != null) return u;
        return c >= 0xE000 && c <= 0xF8FF || c < 0x20 || c > 0xFFFF || Character.isSurrogate((char) c) ? "\u25AF" : String.valueOf((char) c);
    }
    /** The typeface w:rFonts' attributes give plain text, or null (the theme's fonts are ordinary ones). */
    static String face(String a) {
        if (Docs.attr(a, "w:asciiTheme") != null) return null;
        String f = Docs.attr(a, "w:ascii"); return f != null ? f : Docs.attr(a, "w:hAnsi");
    }
}
