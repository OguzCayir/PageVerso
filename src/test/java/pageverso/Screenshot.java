package pageverso;

import java.awt.image.BufferedImage;
import java.io.File;
import java.util.List;
import javafx.animation.PauseTransition;
import javafx.application.Application;
import javafx.application.Platform;
import javafx.scene.Node;
import javafx.scene.image.WritableImage;
import javafx.stage.Stage;
import javafx.stage.Window;
import javafx.util.Duration;
import javax.imageio.ImageIO;

/** Opens the app with the files given and saves a picture of it, for the readme. First argument is the output. */
public class Screenshot extends App {
    static String[] args;

    @Override
    public void start(Stage stage) {
        super.start(stage);
        java.util.ArrayList<File> l = new java.util.ArrayList<>();
        for (int i = 1; i < args.length; i++) l.add(new File(args[i]));
        if (!l.isEmpty()) open(l);
        PauseTransition p = new PauseTransition(Duration.seconds(6));
        p.setOnFinished(e -> {
            try {
                for (Node n : stage.getScene().getRoot().lookupAll(".card")) {
                    if (n.getOnMouseClicked() != null) {
                        n.getOnMouseClicked().handle(null);
                        break;
                    }
                }
            } catch (RuntimeException x) {
                x.printStackTrace();
            }
            PauseTransition q = new PauseTransition(Duration.seconds(2));
            q.setOnFinished(e2 -> save(stage));
            q.play();
        });
        p.play();
    }

    private void save(Stage stage) {
        javafx.scene.SnapshotParameters sp = new javafx.scene.SnapshotParameters();
        sp.setTransform(javafx.scene.transform.Transform.scale(2, 2));
        WritableImage w = stage.getScene().getRoot().snapshot(sp, null);
        int wd = (int) w.getWidth(), h = (int) w.getHeight();
        BufferedImage b = new BufferedImage(wd, h, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < h; y++) for (int x = 0; x < wd; x++) b.setRGB(x, y, w.getPixelReader().getArgb(x, y));
        try {
            ImageIO.write(b, "png", new File(args[0]));
        } catch (java.io.IOException e) {
            e.printStackTrace();
        }
        Platform.exit();
    }
}

/** Java refuses to start a class that extends Application directly without modules. */
class ScreenshotMain {
    public static void main(String[] a) {
        System.setProperty("java.awt.headless", "true");
        java.util.logging.Logger.getLogger("org.apache").setLevel(java.util.logging.Level.OFF);
        Screenshot.args = a;
        Application.launch(Screenshot.class);
    }
}
