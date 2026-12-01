package pageverso;

/** Colour maths. Colours are 0xRRGGBB ints, -1 means I don't know. */
public class Colours {

    public static final int UNKNOWN = -1;
    /** Below this you can't really see it. Black on white is 21, identical is 1. */
    public static final double INVISIBLE = 1.12;
    public static final double FAINT = 1.25;

    static double luminance(int rgb) {
        double r = linear((rgb >> 16) & 255), g = linear((rgb >> 8) & 255), b = linear(rgb & 255);
        return 0.2126 * r + 0.7152 * g + 0.0722 * b;
    }

    private static double linear(int v) {
        double c = v / 255.0;
        return c <= 0.03928 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4);
    }

    /** WCAG contrast ratio. */
    public static double contrast(int a, int b) {
        double x = luminance(a), y = luminance(b);
        return (Math.max(x, y) + 0.05) / (Math.min(x, y) + 0.05);
    }

    /** Contrast alone says red on green can look the same, so the colours have to be close too. */
    public static boolean tooClose(int text, int background, double limit) {
        if (text == UNKNOWN || background == UNKNOWN) return false;
        if (contrast(text, background) >= limit) return false;
        int d = 0;
        for (int shift = 0; shift <= 16; shift += 8)
            d = Math.max(d, Math.abs(((text >> shift) & 255) - ((background >> shift) & 255)));
        return d < 60;
    }

    public static int parse(String hex) {
        if (hex == null) return UNKNOWN;
        if (hex.length() == 8) hex = hex.substring(2); // Excel has alpha first
        if (hex.length() != 6) return UNKNOWN;
        try {
            return Integer.parseInt(hex, 16);
        } catch (NumberFormatException e) {
            return UNKNOWN;
        }
    }

    /** Excel and PowerPoint tints: positive goes to white, negative to black. */
    public static int tint(int rgb, double t) {
        if (rgb == UNKNOWN || t == 0) return rgb;
        int out = 0;
        for (int shift = 16; shift >= 0; shift -= 8) {
            double v = (rgb >> shift) & 255;
            v = t < 0 ? v * (1 + t) : v + (255 - v) * t;
            out |= (int) Math.max(0, Math.min(255, Math.round(v))) << shift;
        }
        return out;
    }

    public static int blend(int top, int under, double alpha) {
        if (top == UNKNOWN || under == UNKNOWN) return UNKNOWN;
        int out = 0;
        for (int s = 16; s >= 0; s -= 8)
            out |= (int) Math.round(((top >> s) & 255) * alpha + ((under >> s) & 255) * (1 - alpha)) << s;
        return out;
    }

    public static String name(int rgb) {
        return rgb == UNKNOWN ? "unknown" : String.format("#%06X", rgb);
    }
}
