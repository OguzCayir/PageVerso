package pageverso;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** With files: command line. Without: the window. */
public class Main {

    public static void main(String[] args) throws IOException {
        System.setProperty("java.awt.headless", "true"); // JavaFX does the windows, AWT is only for drawing
        // PDFBox would put its font list in the home folder
        System.setProperty("pdfbox.fontcache", System.getProperty("java.io.tmpdir"));
        java.util.logging.Logger.getLogger("org.apache").setLevel(java.util.logging.Level.OFF);
        if (args.length == 0) {
            javafx.application.Application.launch(App.class);
            return;
        }
        System.exit(cli(args, new PrintStream(System.out, true, StandardCharsets.UTF_8)));
    }

    static int cli(String[] args, PrintStream out) throws IOException {
        boolean json = false, ocr = false, visible = false;
        Path report = null, flat = null;
        List<Path> files = new ArrayList<>();
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--json" -> json = true;
                case "--ocr" -> ocr = true;
                case "--visible-text" -> visible = true;
                case "--report", "--flatten" -> {
                    if (i + 1 >= args.length) return usage(out);
                    Path p = Path.of(args[i + 1]);
                    if (args[i].equals("--report")) report = p;
                    else flat = p;
                    i++;
                }
                case "-h", "--help" -> {
                    return usage(out);
                }
                default -> {
                    if (args[i].startsWith("--")) return usage(out);
                    files.add(Path.of(args[i]));
                }
            }
        }
        if (files.isEmpty() || ((report != null || flat != null) && files.size() > 1)) return usage(out);

        List<ScanResult> results = new ArrayList<>();
        int code = 0;
        for (Path p : files) {
            ScanResult r = Scanner.scan(p, ocr);
            results.add(r);
            if (visible) out.println(r.visibleText());
            else if (!json) out.println(Report.text(r));
            if (!r.notChecked.isEmpty()) code = 2;
            Finding.Severity w = r.worst();
            if (code == 0 && w != null && w.compareTo(Finding.Severity.MEDIUM) >= 0) code = 1;
            if (report != null) Files.writeString(refuseSame(report, p), Report.html(r));
            if (flat != null) {
                if (!r.type.equals("PDF")) {
                    out.println("Only PDFs can be flattened");
                    code = 2;
                } else Flatten.flatten(Scanner.read(p), refuseSame(flat, p));
            }
        }
        if (json) out.print(Report.json(results));
        return code;
    }

    private static Path refuseSame(Path out, Path in) throws IOException {
        if (Files.exists(out) && Files.isSameFile(out, in)) throw new IOException("That would overwrite the original");
        return out;
    }

    private static int usage(PrintStream out) {
        out.println("""
                pageverso FILE...            check files
                  --json                    print JSON
                  --ocr                     also compare with Tesseract (PDF, slow)
                  --visible-text            print only the text a person can see
                  --report out.html         save a report (one file)
                  --flatten out.pdf         save a pictures-only copy (one PDF)
                Exit code: 0 nothing worse than low, 1 something found, 2 not fully checked""");
        return 2;
    }
}
