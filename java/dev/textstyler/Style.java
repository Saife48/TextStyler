package dev.textstyler;

import java.util.List;

/** An alphabet (one at a time) plus combining marks (any number). Styles nest by adding up. */
final class Style {
    static final Style NONE = new Style("", false, false, 0);
    static final String SUP_FROM = "0123456789+-=()abcdefghijklmnoprstuvwxyzABDEGHIJKLMNOPRTUVW";
    static final String SUP_TO = "⁰¹²³⁴⁵⁶⁷⁸⁹⁺⁻⁼⁽⁾ᵃᵇᶜᵈᵉᶠᵍʰⁱʲᵏˡᵐⁿᵒᵖʳˢᵗᵘᵛʷˣʸᶻᴬᴮᴰᴱᴳᴴᴵᴶᴷᴸᴹᴺᴼᴾᴿᵀᵁⱽᵂ";
    static final String SUB_FROM = "0123456789+-=()aehijklmnoprstuvx";
    static final String SUB_TO = "₀₁₂₃₄₅₆₇₈₉₊₋₌₍₎ₐₑₕᵢⱼₖₗₘₙₒₚᵣₛₜᵤᵥₓ";
    static final String SMALL_CAPS = "ᴀʙᴄᴅᴇꜰɢʜɪᴊᴋʟᴍɴᴏᴘǫʀꜱᴛᴜᴠᴡxʏᴢ";

    private final String face;
    private final boolean bold, italic;
    private final int marks;

    private Style(String face, boolean bold, boolean italic, int marks) {
        this.face = face;
        this.bold = bold;
        this.italic = italic;
        this.marks = marks;
    }

    Style plus(List<String> names) {
        String f = face;
        boolean b = bold, i = italic;
        int m = marks;
        for (String name : names) {
            switch (name) {
                case "bold": b = true; break;
                case "italic": i = true; break;
                case "bold_italic": b = i = true; break;
                case "underline": m |= 1; break;
                case "double_underline": m |= 2; break;
                case "strikethrough": m |= 4; break;
                case "overline": m |= 8; break;
                case "sans": f = "sans"; break;
                case "sans_bold": f = "sans"; b = true; break;
                case "sans_italic": f = "sans"; i = true; break;
                case "bold_script": f = "script"; b = true; break;
                case "script": case "fraktur": case "monospace": case "double_struck":
                case "small_caps": case "circled": case "superscript": case "subscript": f = name; break;
                default: break;
            }
        }
        return new Style(f, b, i, m);
    }

    /** Super/subscript must cover every letter and digit, or the result is unreadable. */
    boolean canStyleAll(String text) {
        String from = face.equals("superscript") ? SUP_FROM : face.equals("subscript") ? SUB_FROM : null;
        if (from == null) return true;
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            if (Character.isLetterOrDigit(cp) && from.indexOf(cp) < 0) return false;
            i += Character.charCount(cp);
        }
        return true;
    }

    String apply(String text, boolean markComplex) {
        if (this == NONE) return text;
        StringBuilder out = new StringBuilder();
        int i = 0;
        while (i < text.length()) {
            int cp = text.codePointAt(i);
            int end = clusterEnd(text, i);
            out.appendCodePoint(glyph(cp)).append(text, i + Character.charCount(cp), end);
            boolean complex = (cp >= 0x0590 && cp <= 0x109F) || (cp >= 0x1780 && cp <= 0x17FF);
            boolean emoji = cp >= 0x1F000 && !(cp >= 0x1D400 && cp <= 0x1D7FF) || cp >= 0x2600 && cp <= 0x27BF;
            if (marks != 0 && !Character.isWhitespace(cp) && !emoji && (markComplex || !complex)) {
                if ((marks & 1) != 0) out.append('\u0332');
                if ((marks & 2) != 0) out.append('\u0333');
                if ((marks & 4) != 0) out.append('\u0336');
                if ((marks & 8) != 0) out.append('\u0305');
            }
            i = end;
        }
        return out.toString();
    }

    static boolean isMark(int cp) {
        int t = Character.getType(cp);
        return t == Character.NON_SPACING_MARK || t == Character.COMBINING_SPACING_MARK || t == Character.ENCLOSING_MARK;
    }

    private static boolean isVirama(int cp) {
        return cp == 0x094D || cp == 0x09CD || cp == 0x0A4D || cp == 0x0ACD || cp == 0x0B4D
                || cp == 0x0BCD || cp == 0x0C4D || cp == 0x0CCD || cp == 0x0D4D || cp == 0x0DCA;
    }

    /** End of one visible character: conjuncts, vowel signs, emoji sequences and flags stay whole. */
    static int clusterEnd(String s, int i) {
        int last = s.codePointAt(i);
        int j = i + Character.charCount(last);
        if (last >= 0x1F1E6 && last <= 0x1F1FF && j < s.length()) {
            int next = s.codePointAt(j);
            if (next >= 0x1F1E6 && next <= 0x1F1FF) return j + Character.charCount(next);
        }
        while (j < s.length()) {
            int next = s.codePointAt(j);
            if (next == 0x200D) {
                j++;
                if (j < s.length()) { last = s.codePointAt(j); j += Character.charCount(last); }
                continue;
            }
            boolean joins = isMark(next) || next == 0x200C || (next >= 0x1F3FB && next <= 0x1F3FF)
                    || (next >= 0xE0020 && next <= 0xE007F) || (isVirama(last) && Character.isLetter(next));
            if (!joins) break;
            last = next;
            j += Character.charCount(next);
        }
        return j;
    }

    private int glyph(int cp) {
        if (face.equals("superscript")) return swap(SUP_FROM, SUP_TO, cp);
        if (face.equals("subscript")) return swap(SUB_FROM, SUB_TO, cp);
        boolean upper = cp >= 'A' && cp <= 'Z', lower = cp >= 'a' && cp <= 'z', digit = cp >= '0' && cp <= '9';
        if (!upper && !lower && !digit) return cp;
        int n = upper ? cp - 'A' : lower ? cp - 'a' : cp - '0';
        switch (face) {
            case "small_caps":
                return lower ? SMALL_CAPS.charAt(n) : cp;
            case "circled":
                return upper ? 0x24B6 + n : lower ? 0x24D0 + n : n == 0 ? 0x24EA : 0x2460 + n - 1;
            case "monospace":
                return pick(n, upper, lower, 0x1D670, 0x1D68A, 0x1D7F6);
            case "sans":
                if (digit) return (bold ? 0x1D7EC : 0x1D7E2) + n;
                if (bold) return italic ? pick(n, upper, lower, 0x1D63C, 0x1D656, 0) : pick(n, upper, lower, 0x1D5D4, 0x1D5EE, 0);
                return italic ? pick(n, upper, lower, 0x1D608, 0x1D622, 0) : pick(n, upper, lower, 0x1D5A0, 0x1D5BA, 0);
            case "script":
                if (digit) return bold ? 0x1D7CE + n : cp;
                if (bold) return pick(n, upper, lower, 0x1D4D0, 0x1D4EA, 0);
                switch (cp) {
                    case 'B': return 0x212C; case 'E': return 0x2130; case 'F': return 0x2131; case 'H': return 0x210B;
                    case 'I': return 0x2110; case 'L': return 0x2112; case 'M': return 0x2133; case 'R': return 0x211B;
                    case 'e': return 0x212F; case 'g': return 0x210A; case 'o': return 0x2134;
                    default: return pick(n, upper, lower, 0x1D49C, 0x1D4B6, 0);
                }
            case "double_struck":
                switch (cp) {
                    case 'C': return 0x2102; case 'H': return 0x210D; case 'N': return 0x2115; case 'P': return 0x2119;
                    case 'Q': return 0x211A; case 'R': return 0x211D; case 'Z': return 0x2124;
                    default: return pick(n, upper, lower, 0x1D538, 0x1D552, 0x1D7D8);
                }
            case "fraktur":
                if (digit) return cp;
                if (bold) return pick(n, upper, lower, 0x1D56C, 0x1D586, 0);
                switch (cp) {
                    case 'C': return 0x212D; case 'H': return 0x210C; case 'I': return 0x2111;
                    case 'R': return 0x211C; case 'Z': return 0x2128;
                    default: return pick(n, upper, lower, 0x1D504, 0x1D51E, 0);
                }
            default:
                if (digit) return bold ? 0x1D7CE + n : cp;
                if (bold && italic) return pick(n, upper, lower, 0x1D468, 0x1D482, 0);
                if (bold) return pick(n, upper, lower, 0x1D400, 0x1D41A, 0);
                if (italic) return cp == 'h' ? 0x210E : pick(n, upper, lower, 0x1D434, 0x1D44E, 0);
                return cp;
        }
    }

    private static int pick(int n, boolean upper, boolean lower, int upperStart, int lowerStart, int digitStart) {
        return (upper ? upperStart : lower ? lowerStart : digitStart) + n;
    }

    private static int swap(String from, String to, int cp) {
        int at = from.indexOf(cp);
        return at < 0 ? cp : to.charAt(at);
    }
}
