package pageverso;

import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import javax.imageio.ImageIO;

/**
 * Optional. Reads the picture with Tesseract and compares it with the text in the file. Catches fonts that draw
 * one letter and report another. Slow, so it's off unless you ask for it.
 */
public class OcrCheck {

    /** Only the usual install places, not whatever is first on the PATH. */
    public static String find() {
        for (String p : new String[]{"/opt/homebrew/bin/tesseract", "/usr/local/bin/tesseract", "/usr/bin/tesseract",
                "C:\\Program Files\\Tesseract-OCR\\tesseract.exe"})
            if (new File(p).canExecute()) return p;
        return null;
    }

    /** Returns a note if it couldn't be done. */
    static String compare(List<PdfScanner.Word> words, BufferedImage page, int index, String place, ScanResult result) {
        String exe = find();
        if (exe == null) return "The OCR check needs Tesseract, which isn't installed";
        String read;
        try {
            read = run(exe, page);
        } catch (IOException e) {
            return "The OCR check failed on " + place.toLowerCase();
        }
        Set<String> seen = new HashSet<>();
        for (String s : read.split("\\s+")) seen.add(key(s));

        // small capitals and wide letters make PDFs and OCR split words in different places
        String joined = key(read);

        List<PdfScanner.Word> line = new ArrayList<>();
        int total = 0, totalFound = 0, goodLines = 0;
        List<List<PdfScanner.Word>> bad = new ArrayList<>();
        for (int i = 0; i <= words.size(); i++) {
            PdfScanner.Word w = i < words.size() ? words.get(i) : null;
            if (w == null || w.newLine) {
                int n = 0, found = 0;
                for (PdfScanner.Word x : line) {
                    String k = key(x.text);
                    if (k.length() < 4 || !k.matches("[a-z]+") || x.glyphs.get(0).size < 7) continue;
                    n++;
                    if (near(k, seen) || joined.contains(k)) found++;
                }
                total += n;
                totalFound += found;
                if (n >= 4 && found > n * 0.7) goodLines++;
                if (n >= 4 && found < n * 0.3) bad.add(new ArrayList<>(line));
                line.clear();
            }
            if (w != null && w.problem == null) line.add(w);
        }
        // lines that match well show OCR works on this page (no handwriting or other language). If nothing at all
        // matches but OCR did read a lot, then the whole page is lying
        boolean trust = total > 0 && (totalFound > total * 0.6 || goodLines >= 2 || (totalFound < total * 0.1 && letters(read) > 40));
        if (!trust) return total < 4 ? null : "OCR wasn't reliable on " + place.toLowerCase();
        for (List<PdfScanner.Word> l : bad) {
            Finding f = new Finding(Finding.Severity.MEDIUM, "Text isn't what is drawn", place, PdfScanner.join(l),
                    "OCR couldn't find these words in the picture, the font may draw different letters.",
                    "OCR mistakes, unusual fonts or another language.");
            f.page = index;
            for (PdfScanner.Word w : l) f.boxes.add(w.box);
            result.add(f);
        }
        return null;
    }

    private static int letters(String s) {
        return PdfScanner.letters(s);
    }

    private static String key(String s) {
        return s.toLowerCase().replace("ﬁ", "fi").replace("ﬂ", "fl").replaceAll("[^\\p{L}\\p{N}]", "");
    }

    private static boolean near(String k, Set<String> seen) {
        if (seen.contains(k)) return true;
        for (String s : seen) {
            if (Math.abs(s.length() - k.length()) > 1) continue;
            int diff = 0;
            for (int i = 0; i < Math.min(s.length(), k.length()); i++) if (s.charAt(i) != k.charAt(i)) diff++;
            if (diff <= 1) return true;
        }
        return false;
    }

    private static String run(String exe, BufferedImage img) throws IOException {
        Path dir = Files.createTempDirectory("pageverso");
        Path out = dir.resolve("out.txt");
        Path png = dir.resolve("page.png");
        try {
            try (OutputStream o = Files.newOutputStream(png)) {
                ImageIO.write(img, "png", o);
            }
            Process p = new ProcessBuilder(exe, png.toString(), "stdout").directory(dir.toFile())
                    .redirectOutput(out.toFile()).redirectError(ProcessBuilder.Redirect.DISCARD).start();
            p.getOutputStream().close();
            if (!p.waitFor(60, TimeUnit.SECONDS)) {
                p.destroyForcibly();
                throw new IOException("timeout");
            }
            if (p.exitValue() != 0) throw new IOException("tesseract failed");
            return Files.readString(out, StandardCharsets.UTF_8);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("stopped");
        } finally {
            Files.deleteIfExists(png);
            Files.deleteIfExists(out);
            Files.deleteIfExists(dir);
        }
    }
}
