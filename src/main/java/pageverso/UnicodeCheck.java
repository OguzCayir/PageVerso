package pageverso;

import java.util.ArrayList;
import java.util.List;

/** Characters that take up no space but are still there when the text is copied. */
public class UnicodeCheck {

    static boolean isTag(int c) {
        return c >= 0xE0000 && c <= 0xE007F;
    }

    static boolean isZeroWidth(int c) {
        return c == 0x200B || c == 0x200C || c == 0x200D || c == 0x2060 || (c >= 0x2061 && c <= 0x2064)
                || c == 0xFEFF || c == 0x180E || c == 0x3164 || c == 0x115F || c == 0x1160 || c == 0xFFA0;
    }

    static boolean isSelector(int c) {
        return (c >= 0xFE00 && c <= 0xFE0F) || (c >= 0xE0100 && c <= 0xE01EF);
    }

    static boolean isOverride(int c) {
        // plain direction marks (200E, 200F) are normal in Arabic and Hebrew, overrides nearly never are
        return c == 0x202D || c == 0x202E;
    }

    public static List<Finding> check(String text, String place) {
        List<Finding> out = new ArrayList<>();
        int[] cp = text.codePoints().toArray();
        StringBuilder tags = new StringBuilder();
        StringBuilder hiddenBytes = new StringBuilder();
        int longestZero = 0, zero = 0, overrides = 0, longestSel = 0, sel = 0, zeroTotal = 0;

        for (int i = 0; i < cp.length; i++) {
            int c = cp[i];
            // flags of England, Scotland and Wales are really made of tag characters
            if (c == 0x1F3F4) {
                int j = i + 1;
                while (j < cp.length && isTag(cp[j]) && cp[j] != 0xE007F) j++;
                if (j < cp.length && cp[j] == 0xE007F && j - i <= 7) {
                    String flag = "";
                    for (int k = i + 1; k < j; k++) flag += (char) (cp[k] - 0xE0000);
                    if (flag.equals("gbeng") || flag.equals("gbsct") || flag.equals("gbwls")) {
                        i = j;
                        continue;
                    }
                }
            }
            if (isTag(c)) {
                int ascii = c - 0xE0000;
                if (ascii >= 32 && ascii < 127) tags.append((char) ascii);
                else if (tags.isEmpty()) tags.append(' ');
            }
            if (isZeroWidth(c)) {
                zero++;
                zeroTotal++;
                longestZero = Math.max(longestZero, zero);
            } else zero = 0;
            if (isSelector(c)) {
                sel++;
                longestSel = Math.max(longestSel, sel);
                int b = c >= 0xE0100 ? c - 0xE0100 + 16 : c - 0xFE00;
                if (sel > 1 && b >= 32 && b < 127) hiddenBytes.append((char) b);
            } else sel = 0;
            if (isOverride(c)) overrides++;
        }

        if (!tags.isEmpty()) {
            out.add(new Finding(Finding.Severity.HIGH, "Invisible Unicode tag characters", place, tags.toString(),
                    "These characters draw nothing but many AI models can read them. This is the decoded text.",
                    "Almost never legitimate outside a few flag emoji, which are already skipped."));
        }
        if (longestSel >= 4) {
            out.add(new Finding(Finding.Severity.HIGH, "Data in variation selectors", place, hiddenBytes.toString(),
                    longestSel + " selectors in a row. One is normal after an emoji, a row of them can carry a message.",
                    "Broken text conversion, but rarely this many in a row."));
        }
        if (longestZero >= 8) {
            out.add(new Finding(Finding.Severity.MEDIUM, "Run of zero-width characters", place, "",
                    longestZero + " in a row (" + zeroTotal + " in total). Long runs can encode a message.",
                    "A bad copy and paste from a web page or chat app."));
        }
        if (overrides > 0) {
            out.add(new Finding(Finding.Severity.LOW, "Text direction override", place, "",
                    overrides + " override character(s), so the order you read may not be the order in the file.",
                    "Sometimes left over in documents that mix English with Arabic or Hebrew."));
        }
        return out;
    }

    /** Replaces tag characters with the letters they stand for. */
    static String decodeTags(String s) {
        StringBuilder sb = new StringBuilder();
        s.codePoints().forEach(c -> {
            if (isTag(c)) {
                int a = c - 0xE0000;
                if (a >= 32 && a < 127) sb.append((char) a);
            } else sb.appendCodePoint(c);
        });
        return sb.toString();
    }

    /** Removes the invisible characters. Keeps the joiners because emoji and some languages need them. */
    public static String strip(String s) {
        StringBuilder sb = new StringBuilder();
        int[] prev = {0};
        s.codePoints().forEach(c -> {
            boolean drop = isTag(c) || isOverride(c) || (isSelector(c) && isSelector(prev[0]))
                    || (isZeroWidth(c) && ((c != 0x200D && c != 0x200C) || prev[0] < 0x300)) || c == 0xAD;
            if (!drop) sb.appendCodePoint(c);
            prev[0] = c;
        });
        return sb.toString();
    }

    /** For printing text from a file in a terminal, so it can't send escape codes or fake extra lines. */
    public static String printable(String s) {
        StringBuilder sb = new StringBuilder();
        strip(decodeTags(s)).codePoints().forEach(c -> {
            if (c == '\n' || c == '\t') sb.append(' ');
            else if (!Character.isISOControl(c) && Character.getType(c) != Character.FORMAT
                    && Character.getType(c) != Character.UNASSIGNED) sb.appendCodePoint(c);
        });
        return sb.toString().replaceAll(" +", " ").strip();
    }
}
