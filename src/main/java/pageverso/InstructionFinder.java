package pageverso;

/** Finds the part of a longer text that set off InstructionCheck, so the report doesn't show a whole page. */
public class InstructionFinder {

    public static String excerpt(String text) {
        String[] lines = text.split("(?<=[.!?\\n])\\s+");
        for (int size = 1; size <= 4; size++) {
            for (int i = 0; i + size <= lines.length; i++) {
                String part = String.join(" ", java.util.Arrays.copyOfRange(lines, i, i + size));
                if (part.length() < 800 && !InstructionCheck.check(part).isEmpty()) return part;
            }
        }
        return PdfScanner.shorten(text, 400);
    }
}
