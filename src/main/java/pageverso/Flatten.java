package pageverso;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.graphics.image.JPEGFactory;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;

/** Makes a copy of a PDF where every page is just a picture. Nothing hidden survives except what's really drawn. */
public class Flatten {

    public static void flatten(byte[] data, Path out) throws IOException {
        Path tmp = Files.createTempFile(out.toAbsolutePath().getParent(), ".pageverso", ".tmp");
        try (PDDocument in = Loader.loadPDF(data); PDDocument made = new PDDocument()) {
            if (in.getNumberOfPages() > PdfScanner.MAX_PAGES) throw new IOException("More than " + PdfScanner.MAX_PAGES + " pages");
            PDFRenderer renderer = new PDFRenderer(in);
            for (int i = 0; i < in.getNumberOfPages(); i++) {
                PDPage p = in.getPage(i);
                BufferedImage img = renderer.renderImage(i, PdfScanner.scaleFor(p), ImageType.RGB);
                float s = PdfScanner.scaleFor(p);
                PDPage page = new PDPage(new PDRectangle(img.getWidth() / s, img.getHeight() / s));
                made.addPage(page);
                try (PDPageContentStream c = new PDPageContentStream(made, page)) {
                    c.drawImage(JPEGFactory.createFromImage(made, img, 0.88f), 0, 0, page.getMediaBox().getWidth(), page.getMediaBox().getHeight());
                }
            }
            made.save(tmp.toFile());
            Files.move(tmp, out, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(tmp);
        }
    }
}
