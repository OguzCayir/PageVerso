package pageverso;

import java.util.ArrayList;
import java.util.List;

public class ScanResult {

    /** A bit of text. finding is null when a person can see it. */
    public record Piece(String text, Finding finding) { }

    /** A page, slide, sheet or part of the document. */
    public static class Section {
        public final String name;
        public final List<Piece> pieces = new ArrayList<>();

        public Section(String name) {
            this.name = name;
        }

        public void add(String text, Finding finding) {
            pieces.add(new Piece(text, finding));
        }

        public String visibleText() {
            StringBuilder sb = new StringBuilder();
            for (Piece p : pieces) if (p.finding == null) sb.append(p.text);
            return sb.toString();
        }
    }

    public String fileName = "";
    public String type = "";
    public final List<Finding> findings = new ArrayList<>();
    public final List<Section> sections = new ArrayList<>();
    /** Anything that couldn't be checked. If this isn't empty the result is never shown as clean. */
    public final List<String> notChecked = new ArrayList<>();

    public Finding add(Finding f) {
        findings.add(f);
        return f;
    }

    public int count(Finding.Severity s) {
        int n = 0;
        for (Finding f : findings) if (f.severity == s) n++;
        return n;
    }

    public Finding.Severity worst() {
        Finding.Severity worst = null;
        for (Finding f : findings) if (worst == null || f.severity.compareTo(worst) > 0) worst = f.severity;
        return worst;
    }

    public String headline() {
        Finding.Severity w = worst();
        if (w == Finding.Severity.HIGH) return "Hidden text or instructions that need a look";
        if (w == Finding.Severity.MEDIUM) return "Hidden or suspicious content found";
        if (!notChecked.isEmpty()) return "Not fully checked";
        if (w == Finding.Severity.LOW) return "Small things, probably harmless";
        return "Nothing suspicious found";
    }

    public String visibleText() {
        StringBuilder sb = new StringBuilder();
        for (Section s : sections) {
            String t = s.visibleText().strip();
            if (!t.isEmpty()) sb.append(t).append("\n\n");
        }
        return UnicodeCheck.strip(sb.toString());
    }
}
