package pageverso;

import java.awt.image.BufferedImage;
import java.io.IOException;
import javafx.scene.image.Image;
import javafx.scene.image.PixelFormat;
import javafx.scene.image.WritableImage;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;

/** Draws a page for the window. */
public class PdfPicture {

    static Image page(byte[] data, int index) throws IOException {
        if (data == null) throw new IOException("no data");
        try (PDDocument doc = Loader.loadPDF(data)) {
            BufferedImage img = new PDFRenderer(doc).renderImage(index, PdfScanner.scaleFor(doc.getPage(index)), ImageType.RGB);
            int w = img.getWidth(), h = img.getHeight();
            WritableImage out = new WritableImage(w, h);
            int[] px = img.getRGB(0, 0, w, h, null, 0, w);
            for (int i = 0; i < px.length; i++) px[i] |= 0xFF000000;
            out.getPixelWriter().setPixels(0, 0, w, h, PixelFormat.getIntArgbInstance(), px, 0, w);
            return out;
        }
    }
}
