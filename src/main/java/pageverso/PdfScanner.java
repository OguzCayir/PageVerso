package pageverso;

import java.awt.Rectangle;
import java.awt.geom.AffineTransform;
import java.awt.geom.GeneralPath;
import java.awt.geom.Point2D;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSString;
import org.apache.pdfbox.contentstream.PDFGraphicsStreamEngine;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDDocumentInformation;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType3Font;
import org.apache.pdfbox.pdmodel.graphics.color.PDPattern;
import org.apache.pdfbox.pdmodel.graphics.image.PDImage;
import org.apache.pdfbox.pdmodel.graphics.state.PDGraphicsState;
import org.apache.pdfbox.pdmodel.graphics.state.RenderingMode;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotation;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.rendering.PageDrawer;
import org.apache.pdfbox.rendering.PageDrawerParameters;
import org.apache.pdfbox.util.Matrix;
import org.apache.pdfbox.util.Vector;

/**
 * The main idea: draw every page twice, once normally and once with all the text left out. If a word is in the
 * file but makes no difference to the picture, nobody can see it. That works without knowing which trick
 * was used, and it doesn't complain about white text on a dark banner like a plain colour check would.
 */
public class PdfScanner {

    static final int MAX_PAGES = 300;
    static final int MAX_GLYPHS = 200_000;
    static final double MAX_PIXELS = 5_000_000;
    static final float TINY = 2f;

    static class Glyph {
        String text;
        Rectangle2D.Double box; // 0..1 on the page as displayed
        double size, x, y, width;
        int colour;
        RenderingMode mode;
        double alpha;
        boolean type3;
    }

    static class Word {
        final List<Glyph> glyphs = new ArrayList<>();
        Rectangle2D.Double box;
        String text = "";
        boolean newLine;
        String problem; // null = visible
        boolean overInk;
        boolean changed;
    }

    private final boolean ocr;

    public PdfScanner(boolean ocr) {
        this.ocr = ocr;
    }

    public void scan(byte[] data, ScanResult result) throws IOException {
        try (PDDocument doc = Loader.loadPDF(data)) {
            int pages = doc.getNumberOfPages();
            if (pages == 0) result.notChecked.add("The PDF has no pages");
            if (pages > MAX_PAGES) result.notChecked.add("Only the first " + MAX_PAGES + " of " + pages + " pages were checked");
            for (int i = 0; i < Math.min(pages, MAX_PAGES); i++) {
                if (Thread.currentThread().isInterrupted()) throw new IOException("Scan was stopped");
                try {
                    scanPage(doc, i, result);
                } catch (IOException | RuntimeException e) {
                    result.notChecked.add("Page " + (i + 1) + " couldn't be read properly");
                }
            }
            checkExtras(doc, result);
        }
    }

    private void scanPage(PDDocument doc, int index, ScanResult result) throws IOException {
        PDPage page = doc.getPage(index);
        String place = "Page " + (index + 1);
        ScanResult.Section section = new ScanResult.Section(place);
        result.sections.add(section);

        GlyphReader reader = new GlyphReader(page);
        reader.processPage(page);
        if (reader.tooMany) result.notChecked.add(place + " has too much text to check all of it");
        List<Word> words = makeWords(reader.glyphs);

        float scale = scaleFor(page);
        BufferedImage normal = new PDFRenderer(doc).renderImage(index, scale, ImageType.RGB);
        BufferedImage noText = new NoTextRenderer(doc).renderImage(index, scale, ImageType.RGB);
        for (Word w : words) judge(w, normal, noText);
        forgiveShadows(words);
        // a comma between two hidden words is hidden too
        for (int k = 1; k < words.size(); k++) {
            Word w = words.get(k), before = words.get(k - 1);
            if (w.problem == null && kind(before.problem) == 1 && letters(w.text) == 0 && !w.changed) w.problem = before.problem;
        }

        // join neighbouring words with the same problem into one finding
        int i = 0;
        int strayLetters = 0;
        List<Finding> found = new ArrayList<>();
        while (i < words.size()) {
            Word first = words.get(i);
            int j = i + 1;
            while (j < words.size() && kind(first.problem) == kind(words.get(j).problem)) j++;
            String text = join(words.subList(i, j));
            Finding f = null;
            if (first.problem != null) {
                int letters = letters(text);
                f = makeFinding(words.subList(i, j), text, place);
                if (letters < 4 && f.signals.isEmpty()) {
                    // single dots and odd glyphs, lots of normal PDFs have these
                    strayLetters += letters;
                    f = null;
                } else {
                    f.page = index;
                    for (Word w : words.subList(i, j)) f.boxes.add(w.box);
                    found.add(f);
                }
            }
            section.add(text, f);
            i = j;
        }
        result.findings.addAll(mergeMany(found, section));
        if (strayLetters > 30) {
            Finding f = new Finding(Finding.Severity.LOW, "Scattered invisible letters", place, "",
                    strayLetters + " letters that don't show up, in pieces too short to read.",
                    "Usually decoration or font problems, but text can be hidden a letter at a time.");
            f.page = index;
            result.add(f);
        }

        StringBuilder all = new StringBuilder();
        for (ScanResult.Piece p : section.pieces) all.append(p.text());
        for (Finding f : UnicodeCheck.check(all.toString(), place)) {
            f.page = index;
            result.add(f);
        }
        visibleInstructions(section, index, words, result);
        for (String[] a : reader.actualText) {
            // only complain when the replacement says clearly more than what is drawn
            if (a[0].length() > 12 && a[0].length() > a[1].length() * 2 + 8) {
                Finding f = new Finding(Finding.Severity.MEDIUM, "Replacement text doesn't match the page", place, a[0],
                        "The PDF tells programs to read this instead of what is drawn (\"" + shorten(a[1], 60) + "\").",
                        "Accessibility text for an image, ligatures or maths.");
                f.page = index;
                result.add(f);
            }
        }
        if (ocr) {
            String note = OcrCheck.compare(words, normal, index, place, result);
            if (note != null && !result.notChecked.contains(note)) result.notChecked.add(note);
        }
    }

    static float scaleFor(PDPage page) {
        PDRectangle r = page.getCropBox();
        double area = Math.max(1, (double) r.getWidth() * r.getHeight());
        return (float) Math.min(2.0, Math.sqrt(MAX_PIXELS / area));
    }

    // ---- is this word visible? ----

    private void judge(Word w, BufferedImage normal, BufferedImage noText) {
        Glyph g = w.glyphs.get(0);
        double cx = w.box.getCenterX(), cy = w.box.getCenterY();
        if (cx < 0 || cy < 0 || cx > 1 || cy > 1) {
            w.problem = "off-page";
            return;
        }
        Rectangle r = pixels(w.box, normal);
        boolean changed = changes(r, normal, noText);
        w.changed = changed;
        w.overInk = hasInk(r, noText);

        if (g.mode == RenderingMode.NEITHER || (g.mode == RenderingMode.NEITHER_CLIP && !changed)) {
            w.problem = w.overInk ? "ocr-layer" : "invisible-mode";
        } else if (g.alpha < 0.06) {
            w.problem = "transparent";
        } else if (g.size < TINY && !g.type3) {
            w.problem = "tiny";
        } else if (!w.text.codePoints().anyMatch(Character::isLetterOrDigit)) {
            w.problem = null; // dashes, bullets etc aren't worth the false alarms
        } else {
            int bg = background(r, noText);
            boolean filled = g.mode == RenderingMode.FILL || g.mode == RenderingMode.FILL_CLIP;
            int seen = g.alpha < 1 ? Colours.blend(g.colour, bg, g.alpha) : g.colour;
            if (filled && Colours.tooClose(seen, bg, Colours.INVISIBLE) && !w.overInk) {
                w.problem = "same-colour";
            } else if (!changed) {
                // some programs draw the letters as shapes and keep the real text underneath
                w.problem = w.overInk ? "drawn-over" : Colours.tooClose(seen, bg, Colours.INVISIBLE) ? "same-colour" : "covered";
            } else if (filled && Colours.tooClose(seen, bg, Colours.FAINT) && !w.overInk && g.size < 30) {
                w.problem = "faint";
            }
        }
    }

    private static Rectangle pixels(Rectangle2D.Double b, BufferedImage img) {
        int x = (int) Math.floor(b.x * img.getWidth()), y = (int) Math.floor(b.y * img.getHeight());
        int x2 = (int) Math.ceil((b.x + b.width) * img.getWidth()), y2 = (int) Math.ceil((b.y + b.height) * img.getHeight());
        return new Rectangle(x, y, Math.max(1, x2 - x), Math.max(1, y2 - y))
                .intersection(new Rectangle(0, 0, img.getWidth(), img.getHeight()));
    }

    private static boolean changes(Rectangle r, BufferedImage a, BufferedImage b) {
        int count = 0;
        for (int y = r.y; y < r.y + r.height; y++) {
            for (int x = r.x; x < r.x + r.width; x++) {
                int p = a.getRGB(x, y), q = b.getRGB(x, y);
                int d = Math.max(Math.abs((p >> 16 & 255) - (q >> 16 & 255)),
                        Math.max(Math.abs((p >> 8 & 255) - (q >> 8 & 255)), Math.abs((p & 255) - (q & 255))));
                if (d > 12 && ++count >= 2) return true;
            }
        }
        return false;
    }

    /** Is there something drawn here that isn't text, like a scanned page? */
    private static boolean hasInk(Rectangle r, BufferedImage img) {
        double min = 2, max = -1;
        for (int y = r.y; y < r.y + r.height; y++) {
            for (int x = r.x; x < r.x + r.width; x++) {
                double l = Colours.luminance(img.getRGB(x, y) & 0xFFFFFF);
                min = Math.min(min, l);
                max = Math.max(max, l);
            }
        }
        return max - min > 0.25;
    }

    private static int background(Rectangle r, BufferedImage img) {
        if (r.isEmpty()) return Colours.UNKNOWN;
        int[] px = new int[Math.min(4000, r.width * r.height)];
        int step = Math.max(1, r.width * r.height / px.length);
        for (int i = 0; i < px.length; i++) {
            int n = Math.min(i * step, r.width * r.height - 1);
            px[i] = img.getRGB(r.x + n % r.width, r.y + n / r.width) & 0xFFFFFF;
        }
        Integer[] sorted = new Integer[px.length];
        for (int i = 0; i < px.length; i++) sorted[i] = px[i];
        Arrays.sort(sorted, (a, b) -> Double.compare(Colours.luminance(a), Colours.luminance(b)));
        return sorted[sorted.length / 2];
    }

    /** White text with a dark copy behind it is just a shadow effect. */
    private void forgiveShadows(List<Word> words) {
        for (Word w : words) {
            if (w.problem == null || w.problem.equals("off-page") || w.problem.equals("tiny")) continue;
            for (Word v : words) {
                if (v.problem == null && v.text.equals(w.text)
                        && Math.abs(v.box.x - w.box.x) < 0.01 && Math.abs(v.box.y - w.box.y) < 0.01) {
                    w.problem = null;
                    break;
                }
            }
        }
    }

    private Finding makeFinding(List<Word> words, String text, String place) {
        // most common problem gives the title
        Word main = words.get(0);
        int best = 0;
        for (Word w : words) {
            int n = 0;
            for (Word v : words) if (v.problem.equals(w.problem)) n += v.text.length();
            if (n > best) {
                best = n;
                main = w;
            }
            if (words.size() > 2000) break;
        }
        Glyph g = main.glyphs.get(0);
        switch (main.problem) {
            case "off-page":
                return new Finding(Finding.Severity.MEDIUM, "Text outside the page", place, text,
                        "It's placed outside the visible area, so it never shows.",
                        "Print marks, or leftovers after a page was cropped.");
            case "ocr-layer":
                return unsure(new Finding(Finding.Severity.INFO, "Invisible text over an image", place, text,
                        "Drawn in invisible mode, but there is a picture underneath. Turn on the OCR check to compare them.",
                        "Most likely the text layer of a scan, so you can search and copy it.", false));
            case "drawn-over":
                return unsure(new Finding(Finding.Severity.INFO, "Text that is also drawn another way", place, text,
                        "Leaving this text out doesn't change the page, but something is drawn in the same place. It's probably the same words.",
                        "Some programs draw letters as shapes and keep the real text underneath.", false));
            case "invisible-mode":
                return new Finding(Finding.Severity.MEDIUM, "Invisible text mode", place, text,
                        "The PDF asks for this text not to be drawn, and nothing is under it.",
                        "A scan's text layer that doesn't line up.");
            case "transparent":
                return new Finding(Finding.Severity.MEDIUM, "Transparent text", place, text,
                        String.format(Locale.ROOT, "Opacity is %.0f%%.", g.alpha * 100), "Rarely needed on purpose.");
            case "tiny":
                return new Finding(Finding.Severity.MEDIUM, "Text too small to read", place, text,
                        String.format(Locale.ROOT, "The size is %.2f pt.", g.size), "Labels inside a shrunk chart or map.");
            case "same-colour":
                return new Finding(letters(text) < 12 ? Finding.Severity.LOW : Finding.Severity.MEDIUM, "Text same colour as background", place, text,
                        "Text colour " + Colours.name(g.colour) + " can't be told apart from what's behind it.",
                        "Spacing tricks or a template leftover.");
            case "faint":
                return new Finding(Finding.Severity.LOW, "Very faint text", place, text,
                        "Text colour " + Colours.name(g.colour) + " is only just different from the background.",
                        "A light design, watermark or placeholder.", false);
            default:
                return new Finding(letters(text) < 25 ? Finding.Severity.LOW : Finding.Severity.MEDIUM, "Text that doesn't show up", place, text,
                        "It's in the file but leaving it out doesn't change the page. Something covers it, it's cut off, or its layer is off.",
                        "A bad redaction, a layer that's off, or a form field on top.");
        }
    }

    private static Finding unsure(Finding f) {
        if (f.aimedAtAi()) f.severity = Finding.Severity.MEDIUM;
        return f;
    }

    private void visibleInstructions(ScanResult.Section section, int index, List<Word> words, ScanResult result) {
        List<String> signals = InstructionCheck.check(section.visibleText());
        if (signals.isEmpty()) return;
        Finding f = new Finding(Finding.Severity.LOW, "Visible text that talks to an AI", section.name,
                InstructionFinder.excerpt(section.visibleText()),
                "You can see this one, but an AI might still follow it.",
                "Documents about AI often quote text like this.", false);
        f.page = index;
        result.add(f);
    }

    // ---- words ----

    static List<Word> makeWords(List<Glyph> glyphs) {
        List<Word> words = new ArrayList<>();
        Word cur = null;
        Glyph last = null;
        for (Glyph g : glyphs) {
            boolean blank = g.text.isBlank();
            boolean sameLine = last != null && Math.abs(g.y - last.y) < Math.max(last.size, g.size) * 0.5
                    && g.x > last.x - Math.max(last.size, 1);
            boolean gap = last != null && g.x - (last.x + last.width) > Math.max(last.size, 0.1) * 0.2;
            boolean style = last != null && (g.mode != last.mode || g.colour != last.colour || g.alpha != last.alpha
                    || Math.abs(g.size - last.size) > 0.5);
            if (blank) {
                cur = null;
            } else {
                if (cur == null || !sameLine || gap || style) {
                    cur = new Word();
                    cur.newLine = last != null && !sameLine;
                    words.add(cur);
                }
                cur.glyphs.add(g);
                cur.text += g.text;
                if (cur.box == null) cur.box = new Rectangle2D.Double(g.box.x, g.box.y, g.box.width, g.box.height);
                else cur.box.setRect(cur.box.createUnion(g.box));
            }
            last = g;
        }
        return words;
    }

    static String join(List<Word> words) {
        StringBuilder sb = new StringBuilder();
        for (Word w : words) sb.append(w.newLine ? "\n" : "").append(w.text).append(' ');
        return sb.toString();
    }

    /** 0 visible, 1 hidden, 2 not sure, 3 faint. Hidden words next to each other belong together whatever the trick is. */
    private static int kind(String problem) {
        if (problem == null) return 0;
        return switch (problem) {
            case "ocr-layer", "drawn-over" -> 2;
            case "faint" -> 3;
            default -> 1;
        };
    }

    /** A page with 50 tiny labels should be one finding and not 50. Anything aimed at an AI stays separate. */
    private static List<Finding> mergeMany(List<Finding> found, ScanResult.Section section) {
        List<Finding> out = new ArrayList<>();
        java.util.Map<String, List<Finding>> byTitle = new java.util.LinkedHashMap<>();
        for (Finding f : found) {
            if (f.aimedAtAi()) out.add(f);
            else byTitle.computeIfAbsent(f.title, k -> new ArrayList<>()).add(f);
        }
        for (List<Finding> l : byTitle.values()) {
            if (l.size() < 4) {
                out.addAll(l);
                continue;
            }
            StringBuilder sb = new StringBuilder();
            Finding.Severity s = Finding.Severity.INFO;
            for (Finding f : l) {
                sb.append(f.text).append('\n');
                if (f.severity.compareTo(s) > 0) s = f.severity;
            }
            Finding a = l.get(0);
            if (letters(sb.toString()) >= 25 && a.severity == Finding.Severity.LOW && a.title.startsWith("Text that")) s = Finding.Severity.MEDIUM;
            // checked again all together, an instruction can be spread out over pieces
            Finding all = new Finding(s, a.title + " (" + l.size() + " places)", a.place, sb.toString(), a.why, a.innocent,
                    !a.title.contains("over an image") && !a.title.contains("another way") && !a.title.startsWith("Very faint"));
            all.page = a.page;
            for (Finding f : l) all.boxes.addAll(f.boxes);
            for (int i = 0; i < section.pieces.size(); i++) {
                ScanResult.Piece p = section.pieces.get(i);
                if (l.contains(p.finding())) section.pieces.set(i, new ScanResult.Piece(p.text(), all));
            }
            out.add(all);
        }
        return out;
    }

    static int letters(String s) {
        return (int) s.codePoints().filter(Character::isLetterOrDigit).count();
    }

    static String shorten(String s, int n) {
        s = s.replaceAll("\\s+", " ").strip();
        return s.length() <= n ? s : s.substring(0, n) + "...";
    }

    // ---- things that aren't on the page ----

    private void checkExtras(PDDocument doc, ScanResult result) {
        try {
            PDDocumentInformation info = doc.getDocumentInformation();
            for (String key : info.getMetadataKeys()) {
                String v = info.getCustomMetadataValue(key);
                if (v != null) hiddenField(v, "Metadata: " + key, result);
            }
            if (doc.getDocumentCatalog().getMetadata() != null) {
                byte[] xmp = doc.getDocumentCatalog().getMetadata().toByteArray();
                hiddenField(new String(xmp, java.nio.charset.StandardCharsets.UTF_8).replaceAll("<[^>]{0,500}>", " "),
                        "Metadata: XMP", result);
            }
        } catch (IOException | RuntimeException e) {
            result.notChecked.add("Metadata couldn't be read");
        }

        int n = 0;
        for (PDPage page : doc.getPages()) {
            if (n >= MAX_PAGES) break;
            String place = "Page " + (++n);
            try {
                for (PDAnnotation a : page.getAnnotations()) {
                    String v = a.getContents();
                    if (v == null || v.isBlank()) v = a.getCOSObject().getString(COSName.V);
                    if (v == null || v.isBlank()) continue;
                    if (a.isHidden() || a.isNoView()) {
                        Finding f = result.add(new Finding(Finding.Severity.MEDIUM, "Hidden annotation or form field", place, v,
                                "It's marked as hidden but still has text in it.", "Form fields that only show up when needed."));
                        f.page = n - 1;
                        UnicodeCheck.check(v, place).forEach(result::add);
                    } else {
                        hiddenField(v, place + ", note", result);
                    }
                }
            } catch (IOException | RuntimeException e) {
                result.notChecked.add(place + " has notes that couldn't be read");
            }
        }

        // one walk over the whole catalog for alt text, scripts, attachments and links that open by themselves
        Walker w = new Walker(result);
        try {
            w.walk(doc.getDocumentCatalog().getCOSObject());
        } catch (RuntimeException e) {
            result.notChecked.add("Some of the file's structure couldn't be read");
        }
        if (w.full) result.notChecked.add("The file's structure is too big to check all of it");
    }

    private static void hiddenField(String v, String place, ScanResult result) {
        Finding f = new Finding(Finding.Severity.INFO, "Instruction outside the page text", place, shorten(v, 1000),
                "This isn't part of the page but programs can read it.", "A document about AI.");
        if (f.aimedAtAi()) result.add(f);
        UnicodeCheck.check(v, place).forEach(result::add);
    }

    private static class Walker {
        final ScanResult result;
        final Set<COSBase> seen = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
        final Set<String> said = new HashSet<>();
        boolean full;

        Walker(ScanResult result) {
            this.result = result;
        }

        void walk(COSBase start) {
            java.util.ArrayDeque<COSBase> todo = new java.util.ArrayDeque<>();
            todo.add(start);
            while (!todo.isEmpty()) {
                COSBase b = todo.poll();
                if (b instanceof org.apache.pdfbox.cos.COSObject o) b = o.getObject();
                if (b == null || !seen.add(b)) continue;
                if (seen.size() > 400_000) {
                    full = true;
                    return;
                }
                if (b instanceof COSArray arr) {
                    for (COSBase x : arr) if (x != null) todo.add(x);
                } else if (b instanceof COSDictionary d) {
                    look(d);
                    for (COSBase x : d.getValues()) if (x != null) todo.add(x);
                }
            }
        }

        private void look(COSDictionary d) {
            for (String key : new String[]{"Alt", "ActualText", "E", "TU", "Title"}) {
                if (d.getDictionaryObject(COSName.getPDFName(key)) instanceof COSString s && !s.getString().isBlank()
                        && said.add(key + s.getString()))
                    hiddenField(s.getString(), "Document structure (" + key + ")", result);
            }
            String type = d.getNameAsString(COSName.S);
            if ("JavaScript".equals(type) && said.add("js"))
                result.add(new Finding(Finding.Severity.LOW, "Contains JavaScript", "Document", "",
                        "The PDF has a script in it. PageVerso never runs it.", "Forms that calculate totals."));
            if ("Launch".equals(type) && said.add("launch"))
                result.add(new Finding(Finding.Severity.HIGH, "Tries to start a program", "Document", "",
                        "The PDF has a launch action.", "Very rare in normal documents."));
            if (d.containsKey(COSName.EF) && said.add("ef"))
                result.add(new Finding(Finding.Severity.LOW, "Has files attached", "Document", "",
                        "Attached files are not checked.", "Invoices and archives often attach data."));
        }
    }

    // ---- PDFBox parts ----

    /** Draws the page without any text. */
    static class NoTextRenderer extends PDFRenderer {
        NoTextRenderer(PDDocument doc) {
            super(doc);
        }

        @Override
        protected PageDrawer createPageDrawer(PageDrawerParameters p) throws IOException {
            return new PageDrawer(p) {
                @Override
                protected void showGlyph(Matrix m, PDFont font, int code, Vector d) {
                    // leave it out
                }
            };
        }
    }

    /** Collects every glyph with its position, size and colour. */
    static class GlyphReader extends PDFGraphicsStreamEngine {
        final List<Glyph> glyphs = new ArrayList<>();
        /** pairs of replacement text and what was really drawn */
        final List<String[]> actualText = new ArrayList<>();
        boolean tooMany;
        private final PDRectangle crop;
        private final int rotation;
        private final java.util.ArrayDeque<Object[]> marks = new java.util.ArrayDeque<>();
        private final GeneralPath path = new GeneralPath();

        GlyphReader(PDPage page) {
            super(page);
            crop = page.getCropBox();
            rotation = ((page.getRotation() % 360) + 360) % 360;
        }

        @Override
        protected void showGlyph(Matrix m, PDFont font, int code, Vector displacement) throws IOException {
            if (glyphs.size() >= MAX_GLYPHS) {
                tooMany = true;
                return;
            }
            PDGraphicsState state = getGraphicsState();
            Glyph g = new Glyph();
            g.text = font.toUnicode(code);
            if (g.text == null || g.text.isEmpty()) return; // no text for programs to read either
            g.mode = state.getTextState().getRenderingMode();
            g.alpha = g.mode == RenderingMode.STROKE ? state.getAlphaConstant() : state.getNonStrokeAlphaConstant();
            g.colour = Colours.UNKNOWN;
            try {
                if (!(state.getNonStrokingColorSpace() instanceof PDPattern))
                    g.colour = state.getNonStrokingColor().toRGB() & 0xFFFFFF;
            } catch (IOException | RuntimeException e) {
                // strange colour space, the picture check still works
            }
            double em = 1;
            if (font instanceof PDType3Font t3) {
                g.type3 = true;
                PDRectangle bb = t3.getFontBBox();
                double h = bb == null ? 0 : bb.getHeight() * Math.abs(t3.getFontMatrix().getScalingFactorY());
                if (h > 0.01 && h < 1000) em = h;
            }
            AffineTransform at = m.createAffineTransform();
            double w = displacement.getX() != 0 ? displacement.getX() : 0.5;
            // the middle of the letters is enough, taller boxes would catch the next line
            Rectangle2D user = at.createTransformedShape(new Rectangle2D.Double(0, 0, Math.max(0.05, Math.abs(w)), 0.7 * em)).getBounds2D();
            g.box = toPage(user);
            Point2D origin = at.transform(new Point2D.Double(0, 0), null);
            // work along the writing direction so that rotated text makes words too
            double angle = Math.atan2(at.getShearY(), at.getScaleX());
            g.x = origin.getX() * Math.cos(angle) + origin.getY() * Math.sin(angle);
            g.y = -origin.getX() * Math.sin(angle) + origin.getY() * Math.cos(angle);
            g.size = Math.hypot(at.getShearX(), at.getScaleY()) * em * getUserUnit();
            double wide = Math.hypot(at.getScaleX(), at.getShearY());
            g.width = Math.abs(w) * wide;
            if (!g.type3) g.size = Math.min(g.size, wide * getUserUnit() * 4); // squashed sideways counts as small too
            glyphs.add(g);
            for (Object[] mark : marks) ((StringBuilder) mark[1]).append(g.text);
        }

        private float getUserUnit() {
            return getPage().getUserUnit();
        }

        private Rectangle2D.Double toPage(Rectangle2D r) {
            double x = r.getX() - crop.getLowerLeftX(), y = r.getY() - crop.getLowerLeftY();
            double w = r.getWidth(), h = r.getHeight(), pw = crop.getWidth(), ph = crop.getHeight();
            switch (rotation) {
                case 90: return new Rectangle2D.Double(y / ph, x / pw, h / ph, w / pw);
                case 180: return new Rectangle2D.Double((pw - x - w) / pw, y / ph, w / pw, h / ph);
                case 270: return new Rectangle2D.Double((ph - y - h) / ph, (pw - x - w) / pw, h / ph, w / pw);
                default: return new Rectangle2D.Double(x / pw, (ph - y - h) / ph, w / pw, h / ph);
            }
        }

        @Override
        public void beginMarkedContentSequence(COSName tag, COSDictionary properties) {
            String actual = properties == null ? null : properties.getString("ActualText");
            marks.push(new Object[]{actual, new StringBuilder()});
        }

        @Override
        public void endMarkedContentSequence() {
            if (marks.isEmpty()) return;
            Object[] m = marks.pop();
            if (m[0] != null) actualText.add(new String[]{(String) m[0], m[1].toString()});
        }

        @Override
        protected void showType3Glyph(Matrix m, PDType3Font font, int code, Vector d) throws IOException {
            // the drawing inside a Type 3 glyph isn't text
        }

        // the rest is needed by the class but I only care about text
        @Override public void appendRectangle(Point2D a, Point2D b, Point2D c, Point2D d) { }
        @Override public void drawImage(PDImage image) { }
        @Override public void clip(int rule) { }
        @Override public void moveTo(float x, float y) { path.moveTo(x, y); }
        @Override public void lineTo(float x, float y) { if (path.getCurrentPoint() != null) path.lineTo(x, y); }
        @Override public void curveTo(float a, float b, float c, float d, float x, float y) { if (path.getCurrentPoint() != null) path.lineTo(x, y); }
        @Override public Point2D getCurrentPoint() { return path.getCurrentPoint() == null ? new Point2D.Float() : path.getCurrentPoint(); }
        @Override public void closePath() { }
        @Override public void endPath() { path.reset(); }
        @Override public void strokePath() { path.reset(); }
        @Override public void fillPath(int rule) { path.reset(); }
        @Override public void fillAndStrokePath(int rule) { path.reset(); }
        @Override public void shadingFill(COSName name) { }
    }
}
