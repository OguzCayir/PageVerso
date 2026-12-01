package pageverso;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;

/** Opens a file, works out what it really is and picks the right scanner. */
public class Scanner {

    public static final long MAX_FILE = 100L * 1024 * 1024;

    public static byte[] read(Path p) throws IOException {
        if (!Files.isRegularFile(p)) throw new IOException("Not a file");
        if (Files.size(p) > MAX_FILE) throw new IOException("Bigger than 100 MB");
        return Files.readAllBytes(p);
    }

    public static ScanResult scan(Path p, boolean ocr) {
        ScanResult r = new ScanResult();
        r.fileName = p.getFileName().toString(); // only the name, the full path has your user name in it
        try {
            return scan(read(p), r.fileName, ocr);
        } catch (IOException e) {
            r.notChecked.add("Couldn't open it: " + e.getMessage().replace(p.toString(), r.fileName));
            return r;
        }
    }

    public static ScanResult scan(byte[] data, String name, boolean ocr) {
        ScanResult r = new ScanResult();
        r.fileName = name;
        try {
            if (isPdf(data)) {
                r.type = "PDF";
                new PdfScanner(ocr).scan(data, r);
            } else if (data.length > 4 && data[0] == 'P' && data[1] == 'K') {
                office(data, r);
            } else if (data.length > 8 && (data[0] & 255) == 0xD0 && (data[1] & 255) == 0xCF) {
                r.notChecked.add("This is an old Office file or a password protected one, save it as .docx, .pptx or .xlsx without a password");
            } else {
                r.notChecked.add("This format isn't supported. It works with PDF, Word (.docx), PowerPoint (.pptx) and Excel (.xlsx)");
            }
        } catch (InvalidPasswordException e) {
            r.notChecked.add("It needs a password");
        } catch (IOException e) {
            r.notChecked.add("Couldn't finish: " + e.getMessage());
        } catch (RuntimeException | StackOverflowError | OutOfMemoryError e) {
            // a broken file must never end up looking clean
            r.notChecked.add("Couldn't finish, the file is broken or built in a strange way (" + e.getClass().getSimpleName() + ")");
        }
        String ext = name.contains(".") ? name.substring(name.lastIndexOf('.') + 1).toLowerCase() : "";
        if (!r.type.isEmpty() && !ext.isEmpty()) {
            boolean ok = switch (r.type) {
                case "PDF" -> ext.equals("pdf");
                case "Word" -> ext.matches("do[ct][xm]");
                case "PowerPoint" -> ext.matches("p[op][tps][xm]");
                default -> ext.matches("xl[st][xm]");
            };
            if (!ok) r.add(new Finding(Finding.Severity.LOW, "File name doesn't match", "Document", "",
                    "It's really a " + r.type + " file.", "Somebody renamed it."));
        }
        r.findings.sort((a, b) -> b.severity.compareTo(a.severity));
        return r;
    }

    private static void office(byte[] data, ScanResult r) throws IOException {
        OfficeFile f = new OfficeFile(data, r);
        String main = f.mainPart();
        String root = main == null || f.xml(main) == null ? "" : f.xml(main).getLocalName();
        switch (root) {
            case "document" -> {
                r.type = "Word";
                new WordScanner(f).scan();
            }
            case "presentation" -> {
                r.type = "PowerPoint";
                new SlidesScanner(f).scan();
            }
            case "workbook" -> {
                r.type = "Excel";
                new SheetScanner(f).scan();
            }
            default -> {
                r.notChecked.add("It's a zip but not a Word, PowerPoint or Excel file I can read (.xlsb isn't supported)");
                return;
            }
        }
        f.checkCommon();
    }

    static boolean isPdf(byte[] d) {
        // readers accept junk before the header so I have to as well
        for (int i = 0; i < Math.min(1024, d.length - 5); i++)
            if (d[i] == '%' && d[i + 1] == 'P' && d[i + 2] == 'D' && d[i + 3] == 'F') return true;
        return false;
    }
}
