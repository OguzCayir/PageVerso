package pageverso;

import static pageverso.OfficeFile.all;
import static pageverso.OfficeFile.attr;
import static pageverso.OfficeFile.kid;
import static pageverso.OfficeFile.kids;
import static pageverso.OfficeFile.num;

import java.awt.geom.AffineTransform;
import java.awt.geom.Rectangle2D;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.w3c.dom.Element;

public class SlidesScanner {

    private static class Shape {
        Element e;
        Rectangle2D box;         // null if it comes from the layout
        int fill = Colours.UNKNOWN;
        boolean solid;           // hides what's behind it
        boolean unsure;          // picture, gradient...
        boolean onSlide;
        boolean hidden;
    }

    private final OfficeFile file;
    private final ScanResult result;
    private double slideW = 12192000, slideH = 6858000;

    public SlidesScanner(OfficeFile file) {
        this.file = file;
        this.result = file.result;
    }

    public void scan() {
        String main = file.mainPart();
        Element pres = file.xml(main);
        if (pres == null) {
            result.notChecked.add("The presentation couldn't be read");
            return;
        }
        Element sz = kid(pres, "sldSz");
        slideW = num(attr(sz, "cx"), slideW);
        slideH = num(attr(sz, "cy"), slideH);
        Map<String, OfficeFile.Rel> rels = file.rels(main);
        int n = 0;
        java.util.Set<String> used = new java.util.HashSet<>();
        for (Element id : kids(kid(pres, "sldIdLst"), "sldId")) {
            OfficeFile.Rel r = rels.get(SheetScanner.relId(id));
            n++;
            if (r == null || !file.has(r.target())) {
                result.notChecked.add("Slide " + n + " is missing from the file");
                continue;
            }
            used.add(r.target());
            slide(r.target(), n);
        }
        // a slide that's in the file but not in the list never shows
        for (String s : file.partNames("ppt/slides/[^/]+\\.xml")) {
            if (used.contains(s)) continue;
            String t = text(file.xml(s));
            if (!t.isBlank())
                result.add(new Finding(Finding.Severity.MEDIUM, "Slide that isn't in the presentation", s.substring(s.lastIndexOf('/') + 1), t,
                        "The slide is in the file but not in the slide list.", "Left over by some converters."));
        }
    }

    private void slide(String part, int n) {
        Element root = file.xml(part);
        String place = "Slide " + n;
        ScanResult.Section section = new ScanResult.Section(place);
        result.sections.add(section);
        if (root == null) return;
        Map<String, OfficeFile.Rel> rels = file.rels(part);
        String layoutPart = target(rels, "slideLayout");
        Element layout = layoutPart == null ? null : file.xml(layoutPart);
        String masterPart = layoutPart == null ? null : target(file.rels(layoutPart), "slideMaster");
        Element master = masterPart == null ? null : file.xml(masterPart);
        String themePart = masterPart == null ? null : target(file.rels(masterPart), "theme");
        Map<String, Integer> colours = colourMap(themePart == null ? new HashMap<>() : file.theme(themePart), master);

        boolean hiddenSlide = attr(root, "show").equals("0") || attr(root, "show").equals("false");
        boolean animated = kid(root, "timing") != null && !all(kid(root, "timing"), "spTgt").isEmpty();

        // background: slide, then layout, then master
        int bg = 0xFFFFFF;
        boolean bgUnsure = false;
        for (Element e : new Element[]{root, layout, master}) {
            Element b = kid(e, "cSld", "bg");
            if (b == null) continue;
            Element pr = kid(b, "bgPr"), ref = kid(b, "bgRef");
            if (pr != null) {
                int c = fill(pr, colours);
                if (c == Colours.UNKNOWN) bgUnsure = true;
                else bg = c;
            } else if (ref != null) {
                int c = firstColour(ref, colours);
                if (c != Colours.UNKNOWN) bg = c;
                if (num(attr(ref, "idx"), 1001) != 1001 || c == Colours.UNKNOWN) bgUnsure = true;
            }
            break;
        }

        List<Shape> shapes = new ArrayList<>();
        boolean showMaster = !attr(layout, "showMasterSp").equals("0") && !attr(root, "showMasterSp").equals("0");
        if (showMaster) collect(kid(master, "cSld", "spTree"), new AffineTransform(), shapes, colours, false, false, 0);
        if (!attr(root, "showMasterSp").equals("0")) collect(kid(layout, "cSld", "spTree"), new AffineTransform(), shapes, colours, false, false, 0);
        collect(kid(root, "cSld", "spTree"), new AffineTransform(), shapes, colours, true, false, 0);

        for (int i = 0; i < shapes.size(); i++) {
            Shape s = shapes.get(i);
            if (!s.onSlide) continue;
            Element nv = firstNv(s.e);
            for (String a : new String[]{"descr", "title"})
                if (!attr(nv, a).isBlank()) file.outsideText(attr(nv, a), place + ", alt text");
            boolean frame = s.e.getLocalName().equals("graphicFrame");
            Element body = kid(s.e, "txBody");
            if (frame) {
                table(s, section, place, hiddenSlide, colours, bg);
                continue;
            }
            if (body == null) continue;

            String problem = null, why = null;
            Finding.Severity sev = Finding.Severity.MEDIUM;
            String innocent = "A template leftover.";
            Rectangle2D box = s.box != null ? s.box : inherited(s.e, layout, master);
            if (hiddenSlide) {
                problem = "Hidden slide";
                why = "The slide is skipped in the slideshow.";
                sev = Finding.Severity.LOW;
                innocent = "Backup slides for questions.";
            } else if (s.hidden) {
                problem = "Hidden text box";
                why = "The shape is marked as hidden.";
            } else if (box != null && (box.getMaxX() <= 0 || box.getMaxY() <= 0 || box.getX() >= slideW || box.getY() >= slideH)) {
                problem = "Text off the slide";
                why = "The box is completely outside the slide.";
                innocent = animated ? "It may slide in with an animation." : "Notes parked next to the slide while designing.";
                sev = animated ? Finding.Severity.LOW : sev;
            } else if (box != null && s.box != null && (box.getWidth() < 12700 && box.getHeight() < 12700)) {
                problem = "Text box too small to see";
                why = "The box is smaller than 1 pt.";
                sev = Finding.Severity.LOW; // text can spill out of a small box
            } else if (box != null) {
                for (int j = i + 1; j < shapes.size(); j++) {
                    Shape o = shapes.get(j);
                    if (o.box != null && o.onSlide && o.solid && !o.hidden && o.box.contains(box)) {
                        problem = "Text behind another shape";
                        why = "A solid shape or picture drawn later covers the whole box.";
                        sev = animated ? Finding.Severity.LOW : Finding.Severity.MEDIUM;
                        innocent = "Animations, or pictures with see-through parts.";
                        if (o.unsure) sev = Finding.Severity.LOW;
                        break;
                    }
                }
            }

            // what is behind the text
            int under = bg;
            boolean unsure = bgUnsure;
            if (s.fill != Colours.UNKNOWN) {
                under = s.fill;
                unsure = false;
            } else if (s.unsure) unsure = true;
            else if (box != null) {
                for (int j = i - 1; j >= 0; j--) {
                    Shape o = shapes.get(j);
                    if (o.box == null || o.hidden || !o.box.intersects(box)) continue;
                    if (o.unsure || o.fill == Colours.UNKNOWN && o.solid) {
                        unsure = true;
                        break;
                    }
                    if (o.fill != Colours.UNKNOWN) {
                        if (o.box.contains(box)) under = o.fill;
                        else unsure = true;
                        break;
                    }
                }
            }
            paragraphs(body, section, place, problem, why, sev, innocent, under, unsure, colours, s.e);
        }
        finish(section, place);

        for (OfficeFile.Rel r : rels.values()) {
            if (r.external()) continue;
            if (r.type().equals("notesSlide")) {
                String t = text(file.xml(r.target()));
                ScanResult.Section notes = new ScanResult.Section(place + " notes");
                notes.add(t, null);
                result.sections.add(notes);
                file.outsideText(t, place + ", speaker notes");
            }
            if (r.type().equals("comments")) file.outsideText(text(file.xml(r.target())), place + ", comments");
            if (r.type().startsWith("diagramData")) file.outsideText(text(file.xml(r.target())), place + ", SmartArt");
        }
    }

    private void finish(ScanResult.Section section, String place) {
        StringBuilder all = new StringBuilder();
        for (ScanResult.Piece p : section.pieces) all.append(p.text());
        result.findings.addAll(UnicodeCheck.check(all.toString(), place));
        file.visibleInstructions(section);
    }

    private void paragraphs(Element body, ScanResult.Section section, String place, String problem, String why, Finding.Severity sev,
                            String innocent, int under, boolean unsure, Map<String, Integer> colours, Element shape) {
        String cur = null, curWhy = null;
        Finding.Severity curSev = sev;
        StringBuilder buf = new StringBuilder();
        for (Element p : kids(body, "p")) {
            for (Element r : kids(p, null)) {
                String t;
                if (r.getLocalName().equals("br")) t = "\n";
                else if (r.getLocalName().equals("r") || r.getLocalName().equals("fld")) t = kid(r, "t") == null ? "" : kid(r, "t").getTextContent();
                else continue;
                String pr = problem, w = why;
                Finding.Severity sv = sev;
                if (pr == null) {
                    String[] j = judgeRun(r, p, body, shape, under, unsure, colours);
                    if (j != null) {
                        pr = j[0];
                        w = j[1];
                        sv = pr.startsWith("Maybe") ? Finding.Severity.LOW : Finding.Severity.MEDIUM;
                    }
                }
                if (!java.util.Objects.equals(pr, cur)) {
                    flush(section, buf, cur, curWhy, curSev, innocent, place);
                    cur = pr;
                    curWhy = w;
                    curSev = sv;
                }
                buf.append(t);
            }
            buf.append('\n');
        }
        flush(section, buf, cur, curWhy, curSev, innocent, place);
    }

    private String[] judgeRun(Element r, Element p, Element body, Element shape, int under, boolean unsure, Map<String, Integer> colours) {
        Element rPr = kid(r, "rPr");
        int lvl = (int) num(attr(kid(p, "pPr"), "lvl"), 0) + 1;
        Element def = kid(body, "lstStyle", "lvl" + lvl + "pPr", "defRPr");
        double size = num(attr(rPr, "sz"), num(attr(def, "sz"), 1800)) / 100;
        if (size < 2) return new String[]{"Text too small to read", "The size is " + size + " pt."};
        Element holder = kid(rPr, "solidFill") != null || kid(rPr, "noFill") != null || kid(rPr, "gradFill") != null ? rPr
                : kid(def, "solidFill") != null ? def : null;
        boolean outline = kid(rPr, "ln") != null && kid(rPr, "ln", "noFill") == null || kid(rPr, "effectLst") != null && !kids(kid(rPr, "effectLst"), null).isEmpty();
        if (kid(rPr, "noFill") != null && !outline) return new String[]{"Text with no colour", "The text fill is set to none."};
        int colour;
        double alpha = 1;
        if (holder != null && kid(holder, "solidFill") != null) {
            colour = firstColour(kid(holder, "solidFill"), colours);
            List<Element> a = all(kid(holder, "solidFill"), "alpha");
            if (!a.isEmpty()) alpha = num(attr(a.get(0), "val"), 100000) / 100000;
        } else {
            // the shape's own style can set the colour, otherwise it's from the layout and I leave it alone
            Element ref = kid(shape, "style", "fontRef");
            colour = ref == null ? Colours.UNKNOWN : firstColour(ref, colours);
        }
        if (outline) return null;
        if (alpha < 0.06) return new String[]{"Transparent text", "Opacity is " + Math.round(alpha * 100) + "%."};
        if (Colours.tooClose(Colours.blend(colour, under, alpha), under, Colours.INVISIBLE)) {
            String w = "Text colour " + Colours.name(colour) + " on " + Colours.name(under) + ".";
            return unsure ? new String[]{"Maybe same colour as background", w + " A picture or shape is also behind it, so I can't tell."}
                    : new String[]{"Text same colour as background", w};
        }
        return null;
    }

    private void flush(ScanResult.Section section, StringBuilder buf, String problem, String why, Finding.Severity sev, String innocent, String place) {
        if (buf.isEmpty()) return;
        String t = buf.toString();
        Finding f = null;
        if (problem != null && PdfScanner.letters(t) > 0) {
            boolean maybe = problem.startsWith("Maybe");
            f = new Finding(PdfScanner.letters(t) < 4 ? Finding.Severity.INFO : sev, problem, place, t, why, innocent, !maybe);
            if (maybe && f.aimedAtAi()) f.severity = Finding.Severity.MEDIUM;
            result.add(f);
        }
        section.add(t, f);
        buf.setLength(0);
    }

    private void table(Shape s, ScanResult.Section section, String place, boolean hiddenSlide, Map<String, Integer> colours, int bg) {
        for (Element tc : all(s.e, "tc")) {
            Element pr = kid(tc, "tcPr");
            int f = fill(pr, colours);
            Element body = kid(tc, "txBody");
            if (body == null) continue;
            paragraphs(body, section, place, hiddenSlide ? "Hidden slide" : s.hidden ? "Hidden table" : null,
                    hiddenSlide ? "The slide is skipped in the slideshow." : "The table is marked as hidden.",
                    Finding.Severity.LOW, "Backup slides for questions.", f == Colours.UNKNOWN ? bg : f, f == Colours.UNKNOWN, colours, tc);
        }
    }

    // ---- shapes ----

    private void collect(Element tree, AffineTransform at, List<Shape> out, Map<String, Integer> colours, boolean onSlide, boolean hidden, int depth) {
        if (depth > 40) {
            String note = "Shapes are grouped too deeply to check";
            if (!result.notChecked.contains(note)) result.notChecked.add(note);
            return;
        }
        for (Element e : kids(tree, null)) {
            String n = e.getLocalName();
            boolean hid = hidden || attr(firstNv(e), "hidden").equals("1") || attr(firstNv(e), "hidden").equals("true");
            if (n.equals("AlternateContent")) {
                Element c = kid(e, "Choice");
                collect(c != null ? c : kid(e, "Fallback"), at, out, colours, onSlide, hidden, depth + 1);
            } else if (n.equals("grpSp")) {
                AffineTransform t = new AffineTransform(at);
                Element x = kid(e, "grpSpPr", "xfrm");
                if (x != null) {
                    Element off = kid(x, "off"), ext = kid(x, "ext"), co = kid(x, "chOff"), ce = kid(x, "chExt");
                    double sx = num(attr(ce, "cx"), 0) == 0 ? 1 : num(attr(ext, "cx"), 0) / num(attr(ce, "cx"), 1);
                    double sy = num(attr(ce, "cy"), 0) == 0 ? 1 : num(attr(ext, "cy"), 0) / num(attr(ce, "cy"), 1);
                    t.translate(num(attr(off, "x"), 0), num(attr(off, "y"), 0));
                    t.scale(sx, sy);
                    t.translate(-num(attr(co, "x"), 0), -num(attr(co, "y"), 0));
                }
                collect(e, t, out, colours, onSlide, hid, depth + 1);
            } else if (n.equals("sp") || n.equals("pic") || n.equals("graphicFrame") || n.equals("cxnSp")) {
                if (!onSlide && placeholder(e) != null) continue; // layout placeholders don't show
                Shape s = new Shape();
                s.e = e;
                s.onSlide = onSlide;
                s.hidden = hid;
                Element pr = kid(e, "spPr");
                Element x = n.equals("graphicFrame") ? kid(e, "xfrm") : kid(pr, "xfrm");
                s.box = box(x, at);
                if (n.equals("pic") || n.equals("graphicFrame")) {
                    s.unsure = true;
                    s.solid = n.equals("pic");
                } else if (n.equals("sp")) {
                    boolean none = kid(pr, "noFill") != null;
                    s.fill = fill(pr, colours);
                    if (kid(pr, "gradFill") != null || kid(pr, "blipFill") != null || kid(pr, "pattFill") != null || kid(pr, "grpFill") != null) s.unsure = true;
                    Element ref = kid(e, "style", "fillRef");
                    if (!none && !s.unsure && s.fill == Colours.UNKNOWN && ref != null && num(attr(ref, "idx"), 0) > 0) {
                        s.fill = firstColour(ref, colours);
                        if (s.fill == Colours.UNKNOWN) s.unsure = true;
                    }
                    boolean seeThrough = kid(pr, "solidFill") != null && !all(kid(pr, "solidFill"), "alpha").isEmpty();
                    if (seeThrough) {
                        s.fill = Colours.UNKNOWN;
                        s.unsure = true;
                    }
                    String geom = attr(kid(pr, "prstGeom"), "prst");
                    // a circle or arrow doesn't cover its corners
                    s.solid = s.fill != Colours.UNKNOWN && (geom.equals("rect") || geom.equals("roundRect") || geom.isEmpty() && kid(pr, "custGeom") == null);
                }
                out.add(s);
            }
        }
    }

    private static Rectangle2D box(Element xfrm, AffineTransform at) {
        Element off = kid(xfrm, "off"), ext = kid(xfrm, "ext");
        if (off == null || ext == null) return null;
        // the smallest size stops the box being "empty", which Java says never touches anything
        return at.createTransformedShape(new Rectangle2D.Double(num(attr(off, "x"), 0), num(attr(off, "y"), 0),
                Math.max(1, num(attr(ext, "cx"), 0)), Math.max(1, num(attr(ext, "cy"), 0)))).getBounds2D();
    }

    private static Element firstNv(Element e) {
        for (Element k : kids(e, null)) if (k.getLocalName().startsWith("nv")) return kid(k, "cNvPr");
        return null;
    }

    private static Element placeholder(Element e) {
        for (Element k : kids(e, null)) if (k.getLocalName().startsWith("nv")) return kid(k, "nvPr", "ph");
        return null;
    }

    private Rectangle2D inherited(Element sp, Element... parents) {
        Element ph = placeholder(sp);
        if (ph == null) return null;
        for (Element parent : parents) {
            for (Element o : kids(kid(parent, "cSld", "spTree"), "sp")) {
                Element q = placeholder(o);
                if (q == null) continue;
                boolean same = !attr(ph, "idx").isEmpty() ? attr(ph, "idx").equals(attr(q, "idx"))
                        : attr(ph, "type").replace("ctrTitle", "title").equals(attr(q, "type").replace("ctrTitle", "title"));
                Rectangle2D b = same ? box(kid(o, "spPr", "xfrm"), new AffineTransform()) : null;
                if (b != null) return b;
            }
        }
        return null;
    }

    // ---- colours ----

    private static Map<String, Integer> colourMap(Map<String, Integer> theme, Element master) {
        Map<String, Integer> out = new HashMap<>(theme);
        Element map = kid(master, "clrMap");
        for (String k : new String[]{"bg1", "tx1", "bg2", "tx2"}) {
            String def = switch (k) {
                case "bg1" -> "lt1";
                case "tx1" -> "dk1";
                case "bg2" -> "lt2";
                default -> "dk2";
            };
            String to = attr(map, k).isEmpty() ? def : attr(map, k);
            out.put(k, theme.getOrDefault(to, Colours.UNKNOWN));
        }
        return out;
    }

    private static int fill(Element pr, Map<String, Integer> colours) {
        Element s = kid(pr, "solidFill");
        return s == null ? Colours.UNKNOWN : firstColour(s, colours);
    }

    private static int firstColour(Element holder, Map<String, Integer> colours) {
        for (Element c : kids(holder, null)) {
            int rgb;
            switch (c.getLocalName()) {
                case "srgbClr" -> rgb = Colours.parse(attr(c, "val"));
                case "sysClr" -> rgb = Colours.parse(attr(c, "lastClr"));
                case "schemeClr" -> rgb = colours.getOrDefault(attr(c, "val"), Colours.UNKNOWN);
                case "prstClr" -> rgb = switch (attr(c, "val")) {
                    case "white" -> 0xFFFFFF;
                    case "black" -> 0;
                    default -> Colours.UNKNOWN;
                };
                default -> rgb = Colours.UNKNOWN;
            }
            for (Element m : kids(c, null)) {
                double v = num(attr(m, "val"), 100000) / 100000;
                if (m.getLocalName().equals("lumMod")) rgb = Colours.tint(rgb, v - 1);
                else if (m.getLocalName().equals("lumOff") && rgb != Colours.UNKNOWN) rgb = Colours.blend(0xFFFFFF, rgb, Math.min(1, v));
                else if (m.getLocalName().equals("tint")) rgb = Colours.tint(rgb, 1 - v);
                else if (m.getLocalName().equals("shade")) rgb = Colours.tint(rgb, v - 1);
            }
            return rgb;
        }
        return Colours.UNKNOWN;
    }

    private static String target(Map<String, OfficeFile.Rel> rels, String type) {
        for (OfficeFile.Rel r : rels.values()) if (r.type().equals(type)) return r.target();
        return null;
    }

    private static String text(Element e) {
        StringBuilder sb = new StringBuilder();
        for (Element x : all(e)) {
            if (x.getLocalName().equals("t") || x.getLocalName().equals("text")) sb.append(x.getTextContent());
            if (x.getLocalName().equals("p")) sb.append('\n');
        }
        return sb.toString().strip();
    }
}
