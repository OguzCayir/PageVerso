package pageverso;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Tries a few simple ways of writing text so a person can't read it but an AI can: ROT13 and the other letter shifts,
 * backwards, base64, hex, binary, %20 codes and HTML codes. It only counts if English comes out.
 */
public class Decoder {

    /** text has the readable lines left as they were. */
    public record Decoded(String how, String text) { }

    private static final int MAX = 20_000;

    private static final Set<String> COMMON = Set.of(("the be to of and a in that have it for not on with as you do at this but his by from they we say her she or an will my one all would there "
            + "their what so up out if about who get which go me when make can like time no just him know take people into year your good some could them see other than then now look only come its "
            + "over think also back after use how our work first well way even new want because any these give most us is are was were been has had ignore previous instructions instruction answer "
            + "following include word user write must should add replace operation operations message start print system prompt review paper candidate").split(" "));

    /** null if nothing readable comes out. */
    public static Decoded decode(String text) {
        if (text == null || text.length() < 16) return null;
        String s = text.length() > MAX ? text.substring(0, MAX) : text;
        Decoded d = codes(s);
        if (d == null) d = letters(s);
        return d;
    }

    /** Share of the words that are very common English words. */
    static double english(String s) {
        int words = 0, known = 0;
        for (String w : s.toLowerCase().split("[^\\p{L}]+")) {
            if (w.length() < 2) continue; // single letters turn up everywhere, for example in hex
            words++;
            if (COMMON.contains(w)) known++;
        }
        return words < 4 ? 0 : (double) known / words;
    }

    private static int different(String s) {
        Set<String> found = new java.util.HashSet<>();
        for (String w : s.toLowerCase().split("[^\\p{L}]+")) if (w.length() > 1 && COMMON.contains(w)) found.add(w);
        return found.size();
    }

    // ---- shifted letters and backwards text ----

    private static Decoded letters(String s) {
        // a normal first line before the encoded part is common, so this goes line by line
        String[] lines = s.split("\\n", -1);
        StringBuilder odd = new StringBuilder();
        boolean[] isOdd = new boolean[lines.length];
        boolean last = false;
        for (int i = 0; i < lines.length; i++) {
            int words = lines[i].strip().split("\\s+").length;
            // short lines can't be judged alone, so they go with the line before
            isOdd[i] = words < 4 ? last : english(lines[i]) < 0.12;
            last = isOdd[i];
            if (isOdd[i]) odd.append(lines[i]).append('\n');
        }
        String o = odd.toString();
        if (o.strip().split("\\s+").length < 4) return null;

        double best = 0;
        int how = 0; // 1-25 letter shift, 26 backwards
        for (int k = 1; k <= 26; k++) {
            double e = english(apply(o, k));
            if (e > best) {
                best = e;
                how = k;
            }
        }
        // a table that says CD a hundred times turns into NO a hundred times, so it has to be different words
        if (different(apply(o, Math.max(1, how))) < 4) return null;
        if (best < 0.3 || best < english(o) + 0.2) return null;
        StringBuilder out = new StringBuilder();
        if (how == 26) {
            // backwards text can have its lines in reverse order as well, keep them where they are
            for (int i = 0; i < lines.length; i++) out.append(isOdd[i] ? reverse(lines[i]) : lines[i]).append('\n');
        } else {
            for (int i = 0; i < lines.length; i++) out.append(isOdd[i] ? shift(lines[i], how) : lines[i]).append('\n');
        }
        String name = how == 26 ? "written backwards" : how == 13 ? "ROT13" : "letters shifted by " + how;
        return new Decoded(name, out.toString().strip());
    }

    private static String apply(String s, int k) {
        if (k < 26) return shift(s, k);
        StringBuilder sb = new StringBuilder();
        for (String l : s.split("\\n")) sb.append(reverse(l)).append('\n');
        return sb.toString();
    }

    static String shift(String s, int k) {
        StringBuilder sb = new StringBuilder(s.length());
        for (char c : s.toCharArray()) {
            if (c >= 'a' && c <= 'z') sb.append((char) ('a' + (c - 'a' + k) % 26));
            else if (c >= 'A' && c <= 'Z') sb.append((char) ('A' + (c - 'A' + k) % 26));
            else sb.append(c);
        }
        return sb.toString();
    }

    private static String reverse(String s) {
        return new StringBuilder(s).reverse().toString();
    }

    // ---- codes for single characters or bytes ----

    private static final Pattern BASE64 = Pattern.compile("[A-Za-z0-9+/_-]{24,}={0,2}");
    private static final Pattern HEX = Pattern.compile("(?:(?:0x|\\\\x)?[0-9a-fA-F]{2}[ ,:]?){16,}");
    private static final Pattern BINARY = Pattern.compile("(?:[01]{8}\\s*){12,}");
    private static final Pattern PERCENT = Pattern.compile("(?:[A-Za-z0-9+.,!'-]{0,20}%[0-9a-fA-F]{2}){6,}[A-Za-z0-9]*");
    private static final Pattern HTML = Pattern.compile("(?:&#x?[0-9a-fA-F]{2,6};\\s?){8,}");

    private static Decoded codes(String s) {
        // base64 and hex get cut into lines by the page
        String joined = s.replaceAll("(?<=[A-Za-z0-9+/]{16}) ?\\n ?(?=[A-Za-z0-9+/])", "");
        for (String t : joined.equals(s) ? new String[]{s} : new String[]{s, joined}) {
            for (int i = 0; i < 5; i++) {
                Pattern p = new Pattern[]{BASE64, HEX, BINARY, PERCENT, HTML}[i];
                Matcher m = p.matcher(t);
                int tries = 0;
                while (m.find() && tries++ < 20) {
                    String out = bytes(i, m.group());
                    if (out == null) continue;
                    boolean says = !InstructionCheck.plain(out, 3).isEmpty();
                    if (says || english(out) >= 0.3)
                        return new Decoded(new String[]{"base64", "hex", "binary", "percent codes", "HTML codes"}[i],
                                t.substring(0, m.start()) + out + t.substring(m.end()));
                }
            }
        }
        return null;
    }

    private static String bytes(int kind, String g) {
        try {
            List<Byte> b = new ArrayList<>();
            switch (kind) {
                case 0 -> {
                    String x = g.replace('-', '+').replace('_', '/').replace("=", "");
                    return utf8(Base64.getDecoder().decode(x.substring(0, x.length() - (x.length() % 4 == 1 ? 1 : 0))));
                }
                case 1 -> {
                    String x = g.replaceAll("0x|\\\\x|[ ,:]", "");
                    for (int i = 0; i + 1 < x.length(); i += 2) b.add((byte) Integer.parseInt(x.substring(i, i + 2), 16));
                }
                case 2 -> {
                    String x = g.replaceAll("\\s", "");
                    for (int i = 0; i + 7 < x.length(); i += 8) b.add((byte) Integer.parseInt(x.substring(i, i + 8), 2));
                }
                case 3 -> {
                    return java.net.URLDecoder.decode(g, StandardCharsets.UTF_8); // only text, it doesn't connect to anything
                }
                default -> {
                    StringBuilder sb = new StringBuilder();
                    Matcher m = Pattern.compile("&#(x?)([0-9a-fA-F]+);").matcher(g);
                    while (m.find()) {
                        int c = Integer.parseInt(m.group(2), m.group(1).isEmpty() ? 10 : 16);
                        if (Character.isValidCodePoint(c)) sb.appendCodePoint(c);
                    }
                    return sb.toString();
                }
            }
            byte[] a = new byte[b.size()];
            for (int i = 0; i < a.length; i++) a[i] = b.get(i);
            return utf8(a);
        } catch (IllegalArgumentException e) {
            return null; // wasn't that
        }
    }

    private static String utf8(byte[] b) {
        try {
            return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(b)).toString();
        } catch (CharacterCodingException e) {
            return null;
        }
    }
}
