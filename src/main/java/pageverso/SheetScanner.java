package pageverso;

import static pageverso.OfficeFile.all;
import static pageverso.OfficeFile.attr;
import static pageverso.OfficeFile.kid;
import static pageverso.OfficeFile.kids;
import static pageverso.OfficeFile.num;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.w3c.dom.Element;

public class SheetScanner {

    private record Style(int font, double size, int fill, boolean unsure, String format) { }

    private static final String[] THEME_ORDER = {"lt1", "dk1", "lt2", "dk2", "accent1", "accent2", "accent3", "accent4", "accent5", "accent6", "hlink", "folHlink"};
    private static final int[] INDEXED = {0x000000, 0xFFFFFF, 0xFF0000, 0x00FF00, 0x0000FF, 0xFFFF00, 0xFF00FF, 0x00FFFF};

    private final OfficeFile file;
    private final ScanResult result;
    private final List<Element> strings = new ArrayList<>();
    private final List<Style> styles = new ArrayList<>();
    private Map<String, Integer> theme = new HashMap<>();

    public SheetScanner(OfficeFile file) {
        this.file = file;
        this.result = file.result;
    }

    public void scan() {
        String main = file.mainPart();
        Element book = file.xml(main);
        if (book == null) {
            result.notChecked.add("The workbook couldn't be read");
            return;
        }
        Map<String, OfficeFile.Rel> rels = file.rels(main);
        for (OfficeFile.Rel r : rels.values()) if (r.type().equals("theme")) theme = file.theme(r.target());
        for (OfficeFile.Rel r : rels.values()) {
            if (r.type().equals("sharedStrings")) strings.addAll(kids(file.xml(r.target()), "si"));
            if (r.type().equals("styles")) loadStyles(file.xml(r.target()));
        }
        for (Element s : kids(kid(book, "sheets"), "sheet")) {
            OfficeFile.Rel r = rels.get(relId(s));
            if (r == null) {
                result.notChecked.add("A sheet is missing from the file");
                continue;
            }
            sheet(r.target(), attr(s, "name"), attr(s, "state"));
        }
        for (Element n : kids(kid(book, "definedNames"), "definedName")) {
            file.outsideText(n.getTextContent() + " " + attr(n, "comment"), "Defined name");
        }
    }

    static String relId(Element e) {
        // plain "id" also exists, I need the one with the relationships namespace
        var m = e.getAttributes();
        for (int i = 0; i < m.getLength(); i++)
            if ("id".equals(m.item(i).getLocalName()) && m.item(i).getNamespaceURI() != null) return m.item(i).getNodeValue();
        return "";
    }

    private int colour(Element c, int def) {
        if (c == null) return def;
        double tint = num(attr(c, "tint"), 0);
        if (!attr(c, "rgb").isEmpty()) return Colours.tint(Colours.parse(attr(c, "rgb")), tint);
        if (!attr(c, "theme").isEmpty()) {
            int i = (int) num(attr(c, "theme"), -1);
            if (i < 0 || i >= THEME_ORDER.length) return Colours.UNKNOWN;
            return Colours.tint(theme.getOrDefault(THEME_ORDER[i], Colours.UNKNOWN), tint);
        }
        if (!attr(c, "indexed").isEmpty()) {
            int i = (int) num(attr(c, "indexed"), -1);
            if (i == 64) return 0x000000;
            if (i == 65) return 0xFFFFFF;
            if (i >= 8 && i < 16) i -= 8;
            return i >= 0 && i < 8 ? INDEXED[i] : Colours.UNKNOWN;
        }
        return def;
    }

    private void loadStyles(Element root) {
        Map<String, String> formats = new HashMap<>();
        for (Element f : kids(kid(root, "numFmts"), "numFmt")) formats.put(attr(f, "numFmtId"), attr(f, "formatCode"));
        List<Element> fonts = kids(kid(root, "fonts"), "font"), fills = kids(kid(root, "fills"), "fill");
        for (Element xf : kids(kid(root, "cellXfs"), "xf")) {
            int fi = (int) num(attr(xf, "fontId"), 0), li = (int) num(attr(xf, "fillId"), 0);
            Element font = fi >= 0 && fi < fonts.size() ? fonts.get(fi) : null;
            Element fill = li >= 0 && li < fills.size() ? fills.get(li) : null;
            int bg = 0xFFFFFF;
            boolean unsure = false;
            if (fill != null) {
                Element pat = kid(fill, "patternFill");
                String type = attr(pat, "patternType");
                if (pat == null) unsure = true; // gradient
                else if (type.equals("solid")) bg = colour(kid(pat, "fgColor"), 0xFFFFFF);
                else if (!type.equals("none") && !type.isEmpty() && li > 1) unsure = true;
            }
            styles.add(new Style(colour(kid(font, "color"), 0x000000), num(attr(kid(font, "sz"), "val"), 11), bg, unsure,
                    formats.getOrDefault(attr(xf, "numFmtId"), "")));
        }
    }

    private void sheet(String part, String name, String state) {
        Element root = file.xml(part);
        String place = "Sheet " + name;
        ScanResult.Section section = new ScanResult.Section(place);
        result.sections.add(section);
        if (root == null) {
            result.notChecked.add(place + " couldn't be read");
            return;
        }
        boolean hiddenSheet = state.equals("hidden") || state.equals("veryHidden");
        if (state.equals("veryHidden"))
            result.add(new Finding(Finding.Severity.MEDIUM, "Sheet hidden from the unhide menu", place, "",
                    "It's \"very hidden\", so Excel doesn't offer to show it.", "Lists for dropdowns in company templates."));
        boolean conditional = kid(root, "conditionalFormatting") != null;

        List<int[]> tables = new ArrayList<>();
        Map<String, OfficeFile.Rel> rels = file.rels(part);
        for (OfficeFile.Rel r : rels.values())
            if (r.type().equals("table")) tables.add(range(attr(file.xml(r.target()), "ref")));
        List<double[]> hiddenCols = new ArrayList<>();
        for (Element c : kids(kid(root, "cols"), "col"))
            if (flag(c, "hidden") || (!attr(c, "width").isEmpty() && num(attr(c, "width"), 9) < 0.2))
                hiddenCols.add(new double[]{num(attr(c, "min"), 0), num(attr(c, "max"), 0)});
        boolean zeroRows = flag(kid(root, "sheetFormatPr"), "zeroHeight");

        String current = null, why = null;
        StringBuilder buf = new StringBuilder();
        int lastRow = 0, lastFilled = 0;
        for (Element row : kids(kid(root, "sheetData"), "row")) {
            int rowNo = (int) num(attr(row, "r"), lastRow + 1);
            boolean rowHidden = flag(row, "hidden") || (zeroRows && attr(row, "ht").isEmpty())
                    || (flag(row, "customHeight") && num(attr(row, "ht"), 15) < 1.5);
            int colNo = 0;
            boolean any = false;
            for (Element c : kids(row, "c")) {
                int[] at = cell(attr(c, "r"));
                colNo = at == null ? colNo + 1 : at[0];
                String text = value(c);
                if (text.isBlank()) continue;
                any = true;
                String[] p = judge(c, text, colNo, rowNo, hiddenSheet, rowHidden, hiddenCols, conditional, tables);
                boolean words = PdfScanner.letters(text) > 0;
                if (p == null && lastFilled > 0 && rowNo - lastFilled > 500 && words)
                    p = new String[]{"Text far away from the rest", "It's in row " + rowNo + " but the rest ends at row " + lastFilled + "."};
                String prob = p == null ? null : p[0];
                if (!Objects.equals(prob, current)) {
                    flush(section, buf, current, why, place);
                    current = prob;
                    why = p == null ? null : p[1] + " First cell: " + attr(c, "r") + ".";
                }
                buf.append(text).append('\t');
            }
            if (any) {
                buf.append('\n');
                lastFilled = rowNo;
            }
            lastRow = rowNo;
        }
        flush(section, buf, current, why, place);

        StringBuilder all = new StringBuilder();
        for (ScanResult.Piece p : section.pieces) all.append(p.text());
        result.findings.addAll(UnicodeCheck.check(all.toString(), place));
        file.visibleInstructions(section);

        for (Element dv : all(root, "dataValidation"))
            for (String a : new String[]{"prompt", "promptTitle", "error", "errorTitle"}) file.outsideText(attr(dv, a), place + ", input message");
        for (Element f : all(root, "f")) if (f.getTextContent().contains("\"")) file.outsideText(f.getTextContent(), place + ", formula");
        Element hf = kid(root, "headerFooter");
        if (hf != null) file.outsideText(hf.getTextContent(), place + ", header or footer");
        for (OfficeFile.Rel r : rels.values()) {
            if (r.external()) continue;
            if (r.type().equals("comments") || r.type().equals("threadedComment")) {
                Element com = file.xml(r.target());
                for (Element t : all(com)) if (t.getLocalName().equals("comment") || t.getLocalName().equals("threadedComment"))
                    file.outsideText(t.getTextContent(), place + ", comment");
            }
            if (r.type().equals("drawing")) drawing(file.xml(r.target()), place);
        }
    }

    private String[] judge(Element c, String text, int col, int row, boolean hiddenSheet, boolean rowHidden, List<double[]> cols,
                           boolean conditional, List<int[]> tables) {
        if (hiddenSheet) return new String[]{"Hidden sheet", "The whole sheet is hidden."};
        if (rowHidden) return new String[]{"Hidden row", "The row is hidden or has no height."};
        for (double[] h : cols) if (col >= h[0] && col <= h[1]) return new String[]{"Hidden column", "The column is hidden or has no width."};
        int si = (int) num(attr(c, "s"), 0);
        if (si < 0 || si >= styles.size()) return null;
        Style s = styles.get(si);
        if (s.size < 2) return new String[]{"Text too small to read", "The font size is " + s.size + " pt."};
        // three semicolons hide the value, whatever it is
        String code = s.format.replaceAll("\\[[^\\]]*\\]|\\s", "");
        if (code.equals(";;;") || code.equals(";;;\"\"")) return new String[]{"Hidden by number format", "The cell format is ;;; which shows nothing."};
        int colour = s.font;
        int colourParts = 0;
        Element rich = richText(c);
        for (Element r : kids(rich, "r")) {
            Element k = kid(r, "rPr", "color");
            if (k == null) colourParts++;
            else if (Colours.tooClose(colour(k, s.font), s.fill, Colours.INVISIBLE) && PdfScanner.letters(r.getTextContent()) > 3 && !s.unsure)
                return new String[]{"Text same colour as background", "Part of the cell is " + Colours.name(colour(k, s.font)) + " on " + Colours.name(s.fill) + "."};
            else colourParts--;
        }
        if (rich != null && kid(rich, "r") != null && colourParts < 0) return null;
        if (Colours.tooClose(colour, s.fill, Colours.INVISIBLE)) {
            boolean inTable = false;
            for (int[] t : tables) if (t != null && col >= t[0] && col <= t[2] && row >= t[1] && row <= t[3]) inTable = true;
            String why = "Font " + Colours.name(colour) + " on " + Colours.name(s.fill) + ".";
            if (conditional || inTable || s.unsure)
                return new String[]{"Maybe same colour as background", why + " A table style or conditional format might change that."};
            return new String[]{"Text same colour as background", why};
        }
        return null;
    }

    private void flush(ScanResult.Section section, StringBuilder buf, String problem, String why, String place) {
        if (buf.isEmpty()) return;
        String t = buf.toString();
        Finding f = null;
        // numbers alone in a hidden column are just helper values
        boolean words = t.codePoints().filter(Character::isLetter).count() >= 4;
        if (problem != null) {
            boolean maybe = problem.startsWith("Maybe") || problem.startsWith("Text far");
            Finding.Severity sev = maybe || problem.startsWith("Hidden sheet") || problem.startsWith("Hidden row") || problem.startsWith("Hidden column")
                    ? Finding.Severity.LOW : Finding.Severity.MEDIUM;
            if (!words) sev = Finding.Severity.INFO;
            f = new Finding(sev, problem, place, t, why, "Helper rows, dropdown lists and templates often hide cells.", !problem.startsWith("Maybe"));
            if (problem.startsWith("Maybe") && f.aimedAtAi()) f.severity = Finding.Severity.MEDIUM;
            result.add(f);
        }
        section.add(t, f);
        buf.setLength(0);
    }

    private void drawing(Element d, String place) {
        for (Element e : all(d)) {
            if (e.getLocalName().equals("cNvPr")) {
                file.outsideText(attr(e, "descr") + " " + attr(e, "title"), place + ", alt text");
            }
            if (e.getLocalName().equals("sp")) {
                StringBuilder sb = new StringBuilder();
                for (Element t : all(kid(e, "txBody"), "t")) sb.append(t.getTextContent());
                if (sb.isEmpty()) continue;
                Element nv = kid(e, "nvSpPr", "cNvPr");
                if (attr(nv, "hidden").equals("1") || attr(nv, "hidden").equals("true"))
                    result.add(new Finding(Finding.Severity.MEDIUM, "Hidden text box", place, sb.toString(), "The shape is marked as hidden.", "Templates and buttons."));
                else file.outsideText(sb.toString(), place + ", text box");
            }
        }
    }

    private Element richText(Element c) {
        if (attr(c, "t").equals("s")) {
            Element v = kid(c, "v");
            int i = v == null ? -1 : (int) num(v.getTextContent().strip(), -1);
            return i >= 0 && i < strings.size() ? strings.get(i) : null;
        }
        return kid(c, "is");
    }

    private String value(Element c) {
        Element rich = richText(c);
        if (rich != null) {
            StringBuilder sb = new StringBuilder();
            // phonetic text (rPh) is left out on purpose, it isn't the value
            for (Element e : kids(rich, null)) {
                if (e.getLocalName().equals("t")) sb.append(e.getTextContent());
                if (e.getLocalName().equals("r")) for (Element t : kids(e, "t")) sb.append(t.getTextContent());
            }
            return sb.toString();
        }
        Element v = kid(c, "v");
        return v == null ? "" : v.getTextContent();
    }

    private static boolean flag(Element e, String a) {
        return attr(e, a).equals("1") || attr(e, a).equals("true");
    }

    /** B3 to {2, 3} */
    static int[] cell(String ref) {
        int col = 0, i = 0;
        while (i < ref.length() && i < 4 && Character.isLetter(ref.charAt(i))) col = col * 26 + Character.toUpperCase(ref.charAt(i++)) - 'A' + 1;
        double row = num(ref.substring(i), -1);
        return i == 0 || row < 1 ? null : new int[]{col, (int) row};
    }

    private static int[] range(String ref) {
        String[] p = ref.split(":");
        if (p.length != 2) return null;
        int[] a = cell(p[0]), b = cell(p[1]);
        return a == null || b == null ? null : new int[]{a[0], a[1], b[0], b[1]};
    }
}
