package pageverso;

import static pageverso.OfficeFile.all;
import static pageverso.OfficeFile.attr;
import static pageverso.OfficeFile.kid;
import static pageverso.OfficeFile.kids;
import static pageverso.OfficeFile.num;
import static pageverso.OfficeFile.on;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import org.w3c.dom.Element;

public class WordScanner {

    /** Formatting that decides if text can be seen. Copied and changed on the way down. */
    private static class Look implements Cloneable {
        int colour = 0x000000;
        double size = 10;
        boolean hidden;
        double width = 100; // character scaling in percent
        double lineHeight = 999; // only if exact
        int highlight = Colours.UNKNOWN, runFill = Colours.UNKNOWN, paraFill = Colours.UNKNOWN;
        boolean glow;

        Look copy() {
            try {
                return (Look) clone();
            } catch (CloneNotSupportedException e) {
                throw new IllegalStateException(e);
            }
        }
    }

    private final OfficeFile file;
    private final ScanResult result;
    private final Map<String, Element> styles = new HashMap<>();
    private final Map<String, Integer> theme;
    private String defaultPara = "";
    private Element defaults;
    private double pageW = 12240, pageH = 15840;
    private int pageColour = 0xFFFFFF;
    private String currentProblem;
    private StringBuilder buffer;
    private ScanResult.Section section;
    private String bufferWhy;

    public WordScanner(OfficeFile file) {
        this.file = file;
        this.result = file.result;
        String main = file.mainPart();
        String themePart = "word/theme/theme1.xml";
        for (OfficeFile.Rel r : file.rels(main).values()) if (r.type().equals("theme")) themePart = r.target();
        theme = file.theme(themePart);
    }

    public void scan() {
        String main = file.mainPart();
        Map<String, OfficeFile.Rel> rels = file.rels(main);
        for (OfficeFile.Rel r : rels.values()) if (r.type().equals("styles")) loadStyles(file.xml(r.target()));
        Element doc = file.xml(main);
        if (doc == null) {
            result.notChecked.add("The main text couldn't be read");
            return;
        }
        Element bg = kid(doc, "background");
        if (bg != null && Colours.parse(attr(bg, "color")) != Colours.UNKNOWN) pageColour = Colours.parse(attr(bg, "color"));
        for (Element s : all(doc, "pgSz")) {
            pageW = num(attr(s, "w"), pageW);
            pageH = num(attr(s, "h"), pageH);
        }
        part(doc, "Document");
        Set<String> done = new HashSet<>();
        for (OfficeFile.Rel r : rels.values()) {
            if (r.external() || !done.add(r.target())) continue;
            switch (r.type()) {
                case "header" -> part(file.xml(r.target()), "Header");
                case "footer" -> part(file.xml(r.target()), "Footer");
                case "footnotes" -> part(file.xml(r.target()), "Footnotes");
                case "endnotes" -> part(file.xml(r.target()), "Endnotes");
                case "comments" -> outside(file.xml(r.target()), "Comments");
                case "glossaryDocument" -> outside(file.xml(r.target()), "Building blocks");
                default -> { }
            }
        }
    }

    private void outside(Element root, String place) {
        for (Element p : all(root, "p")) file.outsideText(text(p), place);
    }

    private void loadStyles(Element root) {
        defaults = kid(root, "docDefaults");
        for (Element s : kids(root, "style")) {
            styles.put(attr(s, "styleId"), s);
            if (attr(s, "type").equals("paragraph") && attr(s, "default").equals("1")) defaultPara = attr(s, "styleId");
        }
    }

    private void part(Element root, String name) {
        if (root == null) return;
        section = new ScanResult.Section(name);
        walk(root, null, false);
        flush();
        result.sections.add(section);
        StringBuilder all = new StringBuilder();
        for (ScanResult.Piece p : section.pieces) all.append(p.text());
        result.findings.addAll(UnicodeCheck.check(all.toString(), name));
        file.visibleInstructions(section);
    }

    // ctx: background from tables or text boxes. off: something around it already makes it invisible
    private static class Box {
        int fill = Colours.UNKNOWN;
        boolean unsure; // a style or picture I can't work out
        String problem, why;
    }

    private void walk(Element e, Box box, boolean deleted) {
        String problem = box == null ? null : box.problem;
        switch (e.getLocalName()) {
            case "p" -> paragraph(e, box, deleted);
            case "tbl" -> {
                Box b = child(box);
                String style = attr(kid(e, "tblPr", "tblStyle"), "val");
                if (hasShading(style, 0)) b.unsure = true;
                for (Element row : kids(e, null)) walk(row, b, deleted);
            }
            case "tr" -> {
                Box b = child(box);
                Element h = kid(e, "trPr", "trHeight");
                if (problem == null && h != null && attr(h, "hRule").equals("exact") && num(attr(h, "val"), 999) < 60) {
                    b.problem = "Table row too small to see";
                    b.why = "The row height is fixed at " + attr(h, "val") + "/20 pt.";
                }
                if (problem == null && on(kid(e, "trPr", "hidden"))) {
                    b.problem = "Hidden table row";
                    b.why = "The row is marked as hidden.";
                }
                for (Element c : kids(e, null)) walk(c, b, deleted);
            }
            case "tc" -> {
                Box b = child(box);
                Element shd = kid(e, "tcPr", "shd");
                if (shd != null) setFill(b, shd);
                for (Element c : kids(e, null)) walk(c, b, deleted);
            }
            case "AlternateContent" -> {
                Element choice = kid(e, "Choice"), fall = kid(e, "Fallback");
                if (choice != null) walk(choice, box, deleted);
                else if (fall != null) walk(fall, box, deleted);
                if (choice != null && fall != null) {
                    String a = text(choice).replaceAll("\\s", ""), f = text(fall);
                    if (PdfScanner.letters(f) > 3 && !a.contains(f.replaceAll("\\s", "")))
                        report("Different fallback text", f, "Older programs get this text, newer versions of Word show something else.",
                                "A drawing saved by another program.");
                }
            }
            case "del", "moveFrom" -> {
                for (Element c : kids(e, null)) walk(c, box, true);
            }
            case "anchor", "inline" -> {
                Box b = child(box);
                for (Element d : kids(e, "docPr")) {
                    for (String a : new String[]{"descr", "title"})
                        if (!attr(d, a).isBlank()) file.outsideText(attr(d, a), section.name + ", alt text");
                    if (attr(d, "hidden").equals("1") || attr(d, "hidden").equals("true")) {
                        b.problem = "Hidden text box";
                        b.why = "The shape is marked as hidden.";
                    }
                }
                if (b.problem == null && offPage(e)) {
                    b.problem = "Text box off the page";
                    b.why = "It's positioned outside the page.";
                }
                Element ext = kid(e, "extent");
                if (b.problem == null && ext != null && (num(attr(ext, "cx"), 1e6) < 20000 || num(attr(ext, "cy"), 1e6) < 20000)) {
                    b.problem = "Text box too small to see";
                    b.why = "The box is less than 1.6 pt wide or high.";
                }
                for (Element sp : all(e, "spPr")) {
                    if (kid(sp, "gradFill") != null || kid(sp, "blipFill") != null || kid(sp, "pattFill") != null) b.unsure = true;
                    Element solid = kid(sp, "solidFill");
                    if (solid != null) {
                        Element c = kid(solid, "srgbClr");
                        if (c != null) b.fill = Colours.parse(attr(c, "val"));
                        else b.unsure = true;
                    }
                }
                // shapes can also take their fill from a style
                if (!all(e, "fillRef").isEmpty() && b.fill == Colours.UNKNOWN) b.unsure = true;
                for (Element c : kids(e, null)) walk(c, b, deleted);
            }
            case "pict" -> {
                Box b = child(box);
                b.unsure = true;
                for (Element s : all(e)) {
                    String css = attr(s, "style").replace(" ", "").toLowerCase();
                    if (css.contains("visibility:hidden") && !s.getLocalName().equals("shapetype")) {
                        b.problem = "Hidden text box";
                        b.why = "The shape is marked as hidden.";
                    }
                    if (!attr(s, "alt").isBlank()) file.outsideText(attr(s, "alt"), section.name + ", alt text");
                    // WordArt
                    if (s.getLocalName().equals("textpath") && !attr(s, "string").isBlank())
                        section.add(attr(s, "string") + "\n", null);
                }
                for (Element c : kids(e, null)) walk(c, b, deleted);
            }
            default -> {
                for (Element c : kids(e, null)) walk(c, box, deleted);
            }
        }
    }

    private Box child(Box b) {
        Box c = new Box();
        if (b != null) {
            c.fill = b.fill;
            c.unsure = b.unsure;
            c.problem = b.problem;
            c.why = b.why;
        }
        return c;
    }

    private void setFill(Box b, Element shd) {
        String fill = attr(shd, "fill");
        int c = Colours.parse(fill);
        if (c != Colours.UNKNOWN) {
            b.fill = c;
            b.unsure = !attr(shd, "val").matches("clear|nil|");
        }
    }

    private boolean offPage(Element anchor) {
        Element ext = kid(anchor, "extent");
        double w = num(attr(ext, "cx"), 0) / 635, h = num(attr(ext, "cy"), 0) / 635; // EMU to twips
        Element x = kid(anchor, "positionH", "posOffset"), y = kid(anchor, "positionV", "posOffset");
        double dx = x == null ? 0 : num(x.getTextContent().strip(), 0) / 635, dy = y == null ? 0 : num(y.getTextContent().strip(), 0) / 635;
        // offsets can be from the margin or column, so leave an inch and a half of room
        return dx > pageW + 100 || dy > pageH + 100 || dx + w < -2200 || dy + h < -2200;
    }

    private boolean hasShading(String style, int depth) {
        Element s = styles.get(style);
        if (s == null || depth > 20) return false;
        for (Element shd : all(s, "shd")) if (Colours.parse(attr(shd, "fill")) != Colours.UNKNOWN) return true;
        return hasShading(attr(kid(s, "basedOn"), "val"), depth + 1);
    }

    // ---- paragraphs and runs ----

    private void paragraph(Element p, Box box, boolean deleted) {
        Look look = new Look();
        if (defaults != null) {
            paraProps(look, kid(defaults, "pPrDefault", "pPr"));
            runProps(look, kid(defaults, "rPrDefault", "rPr"));
        }
        Element pPr = kid(p, "pPr");
        String style = attr(kid(pPr, "pStyle"), "val");
        applyStyle(look, style.isEmpty() ? defaultPara : style, 0);
        paraProps(look, pPr);
        Element frame = kid(pPr, "framePr");
        Box b = box;
        if (frame != null && (num(attr(frame, "x"), 0) < -3000 || num(attr(frame, "y"), 0) < -3000
                || num(attr(frame, "x"), 0) > pageW + 100 || num(attr(frame, "y"), 0) > pageH + 100)) {
            b = child(box);
            b.problem = "Text frame off the page";
            b.why = "It's positioned outside the page.";
        }
        double ind = num(attr(kid(pPr, "ind"), "left"), 0);
        if (ind == 0) ind = num(attr(kid(pPr, "ind"), "start"), 0);
        if (ind < -pageW || ind > pageW) {
            b = child(box);
            b.problem = "Text off the page";
            b.why = "The indent pushes it outside the page.";
        }
        inside(p, look, b, deleted);
        emit("\n", currentProblem, null);
    }

    private void inside(Element e, Look look, Box box, boolean deleted) {
        for (Element c : kids(e, null)) {
            switch (c.getLocalName()) {
                case "pPr" -> { }
                case "r" -> run(c, look, box, deleted);
                case "del", "moveFrom" -> inside(c, look, box, true);
                case "AlternateContent", "p", "tbl" -> walk(c, box, deleted);
                default -> inside(c, look, box, deleted);
            }
        }
    }

    private void run(Element r, Look para, Box box, boolean deleted) {
        Look look = para.copy();
        Element rPr = kid(r, "rPr");
        applyStyle(look, attr(kid(rPr, "rStyle"), "val"), 0);
        runProps(look, rPr);
        String[] prob = judge(look, box, deleted);
        for (Element c : kids(r, null)) {
            switch (c.getLocalName()) {
                case "t" -> emit(c.getTextContent(), prob == null ? null : prob[0], prob == null ? null : prob[1]);
                case "delText" -> emit(c.getTextContent(), "Deleted text (tracked change)", "It was deleted with track changes on, but it's still in the file.");
                case "tab" -> emit("\t", currentProblem, null);
                case "br", "cr" -> emit("\n", currentProblem, null);
                case "instrText", "delInstrText" -> {
                    String code = c.getTextContent().strip();
                    if (code.matches("(?is)^(DDE|DDEAUTO|INCLUDETEXT|INCLUDEPICTURE)\\b.*"))
                        report("Field that loads something", code, "This field can pull in outside content or start another program.", "Old linked documents.");
                    else file.outsideText(code, section.name + ", field code");
                }
                case "drawing", "pict", "object", "AlternateContent" -> {
                    for (Element d : c.getLocalName().equals("AlternateContent") ? java.util.List.of(c) : kids(c, null))
                        walk(c.getLocalName().equals("pict") ? c : d, box, deleted);
                }
                default -> { }
            }
        }
    }

    /** Title and reason, or null if it can be seen. */
    private String[] judge(Look l, Box box, boolean deleted) {
        if (deleted) return new String[]{"Deleted text (tracked change)", "It was deleted or moved with track changes on, but it's still in the file."};
        if (box != null && box.problem != null) return new String[]{box.problem, box.why};
        if (l.hidden) return new String[]{"Hidden font setting", "Word's Hidden option is on for this text."};
        if (l.size < 2) return new String[]{"Text too small to read", "The size is " + l.size + " pt."};
        if (l.width < 10) return new String[]{"Text squashed flat", "Characters are scaled to " + l.width + "% width."};
        if (l.lineHeight < 2) return new String[]{"Line too small to see", "The line height is fixed at " + l.lineHeight + " pt."};
        int bg = pageColour;
        boolean unsure = false;
        if (l.highlight != Colours.UNKNOWN) bg = l.highlight;
        else if (l.runFill != Colours.UNKNOWN) bg = l.runFill;
        else if (l.paraFill != Colours.UNKNOWN) bg = l.paraFill;
        else if (box != null) {
            if (box.fill != Colours.UNKNOWN) bg = box.fill;
            unsure = box.unsure;
        }
        if (!l.glow && Colours.tooClose(l.colour, bg, Colours.INVISIBLE)) {
            String why = "Text colour " + Colours.name(l.colour) + " on " + Colours.name(bg) + ".";
            if (unsure) return new String[]{"Maybe same colour as background", why + " A style or shape may put another colour behind it, I can't tell."};
            return new String[]{"Text same colour as background", why};
        }
        return null;
    }

    private void applyStyle(Look l, String id, int depth) {
        Element s = styles.get(id);
        if (s == null || depth > 20) return;
        applyStyle(l, attr(kid(s, "basedOn"), "val"), depth + 1);
        paraProps(l, kid(s, "pPr"));
        runProps(l, kid(s, "rPr"));
    }

    private void paraProps(Look l, Element pPr) {
        if (pPr == null) return;
        Element shd = kid(pPr, "shd");
        if (shd != null) l.paraFill = Colours.parse(attr(shd, "fill"));
        Element sp = kid(pPr, "spacing");
        if (sp != null && !attr(sp, "line").isEmpty())
            l.lineHeight = attr(sp, "lineRule").equals("exact") ? num(attr(sp, "line"), 999) / 20 : 999;
    }

    private void runProps(Look l, Element r) {
        if (r == null) return;
        for (Element e : kids(r, null)) {
            switch (e.getLocalName()) {
                case "vanish" -> l.hidden = on(e);
                case "color" -> {
                    int c = Colours.parse(attr(e, "val"));
                    String t = attr(e, "themeColor");
                    if (c == Colours.UNKNOWN && !t.isEmpty()) {
                        String k = switch (t) {
                            case "background1", "bg1", "light1" -> "lt1";
                            case "text1", "tx1", "dark1" -> "dk1";
                            case "background2", "bg2", "light2" -> "lt2";
                            case "text2", "tx2", "dark2" -> "dk2";
                            default -> t;
                        };
                        c = theme.getOrDefault(k, Colours.UNKNOWN);
                    }
                    l.colour = attr(e, "val").equals("auto") && t.isEmpty() ? Colours.UNKNOWN : c;
                }
                case "sz" -> l.size = num(attr(e, "val"), l.size * 2) / 2;
                case "w" -> l.width = num(attr(e, "val").replace("%", ""), 100);
                case "highlight" -> l.highlight = highlight(attr(e, "val"));
                case "shd" -> l.runFill = Colours.parse(attr(e, "fill"));
                case "shadow", "outline", "glow", "textOutline", "emboss", "imprint" -> l.glow = !e.getLocalName().equals("textOutline")
                        ? on(e) : kid(e, "noFill") == null;
                case "textFill" -> {
                    // Word 2010 and later use this instead of color if it's there
                    Element c = kid(e, "solidFill", "srgbClr");
                    if (c != null) {
                        l.colour = Colours.parse(attr(c, "val"));
                        Element a = kid(c, "alpha");
                        // here alpha means how see-through it is, the opposite of PowerPoint
                        if (a != null && num(attr(a, "val"), 0) > 94000) l.colour = pageColour;
                    } else if (kid(e, "noFill") != null) l.colour = pageColour;
                }
                default -> { }
            }
        }
    }

    private static int highlight(String n) {
        return switch (n) {
            case "black" -> 0x000000;
            case "white" -> 0xFFFFFF;
            case "yellow" -> 0xFFFF00;
            case "green" -> 0x00FF00;
            case "cyan" -> 0x00FFFF;
            case "magenta" -> 0xFF00FF;
            case "blue" -> 0x0000FF;
            case "red" -> 0xFF0000;
            case "darkBlue" -> 0x000080;
            case "darkCyan" -> 0x008080;
            case "darkGreen" -> 0x008000;
            case "darkMagenta" -> 0x800080;
            case "darkRed" -> 0x800000;
            case "darkYellow" -> 0x808000;
            case "darkGray" -> 0x808080;
            case "lightGray" -> 0xC0C0C0;
            default -> Colours.UNKNOWN;
        };
    }

    // ---- output: neighbouring text with the same problem becomes one finding ----

    private void emit(String text, String problem, String why) {
        if (buffer == null) buffer = new StringBuilder();
        if (!Objects.equals(problem, currentProblem)) {
            flush();
            currentProblem = problem;
            bufferWhy = why;
        }
        if (bufferWhy == null) bufferWhy = why;
        buffer.append(text);
    }

    private void flush() {
        if (buffer == null || buffer.isEmpty()) return;
        String t = buffer.toString();
        Finding f = null;
        if (currentProblem != null && PdfScanner.letters(t) > 0) {
            Finding.Severity sev = Finding.Severity.MEDIUM;
            String innocent = "Template leftovers or spacing tricks.";
            if (currentProblem.startsWith("Deleted")) {
                sev = Finding.Severity.INFO;
                innocent = "Normal if people edited it together, but it should be accepted before sharing.";
            } else if (currentProblem.startsWith("Maybe")) {
                sev = Finding.Severity.LOW;
                innocent = "White headings in a coloured table.";
            } else if (currentProblem.startsWith("Hidden font")) {
                innocent = "Word hides index entries and some headings this way.";
            }
            // Word's own markers around web forms
            if (t.strip().matches("((Top|Bottom) of Form\\s*)+")) sev = Finding.Severity.INFO;
            if (PdfScanner.letters(t) < 4 && sev == Finding.Severity.MEDIUM) sev = Finding.Severity.INFO;
            // "maybe" can easily be a normal table, so it doesn't jump to high by itself
            f = new Finding(sev, currentProblem, section.name, t, bufferWhy, innocent, !currentProblem.startsWith("Maybe"));
            if (currentProblem.startsWith("Maybe") && f.aimedAtAi()) f.severity = Finding.Severity.MEDIUM;
            result.add(f);
        }
        section.add(t, f);
        buffer.setLength(0);
        bufferWhy = null;
    }

    private void report(String title, String text, String why, String innocent) {
        result.add(new Finding(Finding.Severity.MEDIUM, title, section.name, text, why, innocent));
    }

    private static String text(Element e) {
        StringBuilder sb = new StringBuilder();
        for (Element t : all(e)) if (t.getLocalName().equals("t") || t.getLocalName().equals("delText")) sb.append(t.getTextContent());
        return sb.toString();
    }
}
