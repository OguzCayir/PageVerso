package pageverso;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import atlantafx.base.theme.PrimerDark;
import atlantafx.base.theme.PrimerLight;
import atlantafx.base.theme.Styles;
import javafx.animation.PauseTransition;
import javafx.application.Application;
import javafx.application.ColorScheme;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.input.KeyCombination;
import javafx.scene.input.TransferMode;
import javafx.scene.layout.*;
import javafx.scene.shape.Circle;
import javafx.scene.shape.Rectangle;
import javafx.scene.text.Text;
import javafx.scene.text.TextFlow;
import javafx.stage.FileChooser;
import javafx.stage.Stage;
import javafx.util.Duration;

public class App extends Application {

    /** One opened file. The bytes are kept so the page shown is the same as the page scanned. */
    private static class Item {
        Path path;
        byte[] data;
        ScanResult result; // null while scanning
    }

    private static final int MAX_SHOWN = 40_000;

    private Stage stage;
    private final ListView<Item> files = new ListView<>();
    private final BorderPane root = new BorderPane();
    private final StackPane main = new StackPane();
    private final CheckBox ocr = new CheckBox("OCR check");
    private ExecutorService scans = worker("scan");
    private final ExecutorService draws = worker("draw");

    // parts of the result view
    private Item shown;
    private int section;
    private Finding selected;
    private final ImageView pageView = new ImageView();
    private final Pane boxLayer = new Pane();
    private final ScrollPane leftScroll = new ScrollPane(), rightScroll = new ScrollPane();
    private final Label sectionName = new Label();
    private final VBox cards = new VBox(10);
    private int drawNo;

    private static ExecutorService worker(String name) {
        return Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, name);
            t.setDaemon(true);
            return t;
        });
    }

    @Override
    public void start(Stage stage) {
        this.stage = stage;
        theme(Platform.getPreferences().getColorScheme());
        Platform.getPreferences().colorSchemeProperty().addListener((o, a, b) -> theme(b));

        root.getStyleClass().add("app");
        root.setLeft(sidebar());
        root.setCenter(main);
        main.getChildren().setAll(welcome());

        Scene scene = new Scene(root, 1240, 800);
        scene.getStylesheets().add(getClass().getResource("/pageverso/style.css").toExternalForm());
        scene.setOnDragOver(e -> {
            if (e.getDragboard().hasFiles()) e.acceptTransferModes(TransferMode.COPY);
        });
        scene.setOnDragEntered(e -> root.getStyleClass().add("dragging"));
        scene.setOnDragExited(e -> root.getStyleClass().remove("dragging"));
        scene.setOnDragDropped(e -> {
            if (e.getDragboard().hasFiles()) open(e.getDragboard().getFiles());
            e.setDropCompleted(true);
        });
        scene.getAccelerators().put(KeyCombination.keyCombination("Shortcut+O"), this::choose);

        stage.setTitle("PageVerso");
        for (int s : new int[]{32, 128, 512}) stage.getIcons().add(icon(s));
        stage.setMinWidth(900);
        stage.setMinHeight(560);
        stage.setScene(scene);
        stage.show();
    }

    private Image icon(int size) {
        return new Image(getClass().getResourceAsStream("/pageverso/icon.png"), size, size, true, true);
    }

    private void theme(ColorScheme c) {
        boolean dark = c == ColorScheme.DARK;
        setUserAgentStylesheet(dark ? new PrimerDark().getUserAgentStylesheet() : new PrimerLight().getUserAgentStylesheet());
        root.getStyleClass().remove("dark");
        if (dark) root.getStyleClass().add("dark");
    }

    // ---- left side ----

    private Node sidebar() {
        ImageView logo = new ImageView(icon(56));
        logo.setFitWidth(26);
        logo.setFitHeight(26);
        Label name = new Label("PageVerso");
        name.getStyleClass().add("brand");
        HBox top = new HBox(9, logo, name);
        top.setAlignment(Pos.CENTER_LEFT);

        Button add = new Button("Open files");
        add.getStyleClass().add(Styles.ACCENT);
        add.setMaxWidth(Double.MAX_VALUE);
        add.setOnAction(e -> choose());

        files.getStyleClass().addAll("files", Styles.DENSE);
        files.setPlaceholder(new Label(""));
        files.setCellFactory(v -> new FileCell());
        files.getSelectionModel().selectedItemProperty().addListener((o, a, b) -> show(b));
        VBox.setVgrow(files, Priority.ALWAYS);

        boolean hasOcr = OcrCheck.find() != null;
        ocr.setDisable(!hasOcr);
        ocr.setTooltip(new Tooltip("Also reads PDF pages as pictures and compares. Slower."));
        Label ocrNote = new Label(hasOcr ? "Slower. Used for the next PDFs you open." : "Needs Tesseract, see the readme.");
        ocrNote.getStyleClass().add("hint");
        ocrNote.setWrapText(true);
        Label formats = new Label("PDF, Word (.docx), PowerPoint (.pptx) and Excel (.xlsx)");
        formats.getStyleClass().add("hint");
        formats.setWrapText(true);
        formats.setMinHeight(Region.USE_PREF_SIZE);
        Label offline = new Label("Files stay on this computer.");
        offline.getStyleClass().add("hint");

        VBox box = new VBox(14, top, new VBox(6, add, formats), files, new VBox(3, ocr, ocrNote), offline);
        box.getStyleClass().add("sidebar");
        box.setPrefWidth(236);
        return box;
    }

    private class FileCell extends ListCell<Item> {
        @Override
        protected void updateItem(Item it, boolean empty) {
            super.updateItem(it, empty);
            setText(null);
            setGraphic(null);
            if (empty || it == null) return;
            Circle dot = new Circle(5);
            dot.getStyleClass().addAll("dot", level(it.result));
            Label n = new Label(UnicodeCheck.printable(it.path.getFileName().toString()));
            n.setTextOverrun(OverrunStyle.CENTER_ELLIPSIS);
            Label s = new Label(it.result == null ? "Checking..." : shortLine(it.result));
            s.getStyleClass().add("hint");
            VBox v = new VBox(1, n, s);
            HBox h = new HBox(10, dot, v);
            h.setAlignment(Pos.CENTER_LEFT);
            h.setPadding(new Insets(5, 0, 5, 0));
            h.setMaxWidth(190);
            setGraphic(h);
        }
    }

    private static String shortLine(ScanResult r) {
        int n = r.findings.size();
        String s = n == 0 ? "Nothing found" : n + (n == 1 ? " finding" : " findings");
        return r.notChecked.isEmpty() ? s : n == 0 ? "Not fully checked" : s + ", not all checked";
    }

    static String level(ScanResult r) {
        if (r == null) return "level-none";
        Finding.Severity w = r.worst();
        if (w == Finding.Severity.HIGH) return "level-high";
        if (w == Finding.Severity.MEDIUM) return "level-medium";
        if (!r.notChecked.isEmpty()) return "level-unknown";
        if (w == Finding.Severity.LOW) return "level-low";
        return "level-ok";
    }

    private Node welcome() {
        ImageView logo = new ImageView(icon(256));
        logo.setFitWidth(96);
        logo.setFitHeight(96);
        Label t = new Label("Drop a document here");
        t.getStyleClass().add("welcome-title");
        Label s = new Label("See the text that's in the file but not on the page.");
        s.getStyleClass().add("welcome-text");
        HBox types = new HBox(10, format("PDF", ".pdf"), format("Word", ".docx .docm .dotx .dotm"),
                format("PowerPoint", ".pptx .pptm .ppsx .potx"), format("Excel", ".xlsx .xlsm .xltx .xltm"));
        types.setAlignment(Pos.CENTER);
        Label not = new Label("Not supported: old .doc .ppt .xls, .xlsb, Pages, Keynote, Numbers, OpenDocument, pictures and files with a password");
        not.getStyleClass().add("hint");
        not.setWrapText(true);
        not.setTextAlignment(javafx.scene.text.TextAlignment.CENTER);
        Button b = new Button("Choose a file");
        b.setOnAction(e -> choose());
        VBox v = new VBox(14, logo, t, s, b, types, not);
        v.setAlignment(Pos.CENTER);
        v.getStyleClass().add("drop");
        StackPane p = new StackPane(v);
        p.setPadding(new Insets(28));
        return p;
    }

    private Node format(String name, String endings) {
        Label n = new Label(name), e = new Label(endings);
        n.getStyleClass().add("card-title");
        e.getStyleClass().add("hint");
        e.setWrapText(true);
        e.setTextAlignment(javafx.scene.text.TextAlignment.CENTER);
        VBox v = new VBox(3, n, e);
        v.setAlignment(Pos.TOP_CENTER);
        v.setPrefWidth(140);
        v.getStyleClass().add("format");
        return v;
    }

    // ---- opening and scanning ----

    private void choose() {
        FileChooser fc = new FileChooser();
        fc.setTitle("Open documents");
        fc.getExtensionFilters().add(new FileChooser.ExtensionFilter("PDF, Word, PowerPoint, Excel", "*.pdf", "*.docx", "*.docm", "*.dotx",
                "*.dotm", "*.pptx", "*.pptm", "*.ppsx", "*.potx", "*.xlsx", "*.xlsm", "*.xltx", "*.xltm"));
        fc.getExtensionFilters().add(new FileChooser.ExtensionFilter("All files", "*"));
        List<File> l = fc.showOpenMultipleDialog(stage);
        if (l != null) open(l);
    }

    void open(List<File> list) {
        boolean first = true;
        for (File f : list) {
            Item it = new Item();
            it.path = f.toPath();
            files.getItems().add(0, it);
            if (first) files.getSelectionModel().select(it);
            first = false;
            scan(it);
        }
    }

    private void scan(Item it) {
        boolean useOcr = ocr.isSelected();
        ExecutorService ex = scans;
        ex.submit(() -> {
            // the clock starts when its turn comes, not when it was queued
            Platform.runLater(() -> limit(it, ex));
            ScanResult r;
            String name = it.path.getFileName().toString();
            try {
                byte[] d = Scanner.read(it.path);
                r = Scanner.scan(d, name, useOcr);
                it.data = d;
            } catch (IOException e) {
                r = new ScanResult();
                r.fileName = name;
                r.notChecked.add("Couldn't open it");
            }
            ScanResult done = r;
            Platform.runLater(() -> finished(it, done));
        });
    }

    private void limit(Item it, ExecutorService ex) {
        PauseTransition p = new PauseTransition(Duration.minutes(5));
        p.setOnFinished(e -> {
            if (it.result != null) return;
            ScanResult r = new ScanResult();
            r.fileName = it.path.getFileName().toString();
            r.notChecked.add("Took more than 5 minutes, so it was stopped");
            finished(it, r);
            // a stuck thread can't be killed in Java, so leave it and carry on with a new one
            if (ex == scans) {
                List<Runnable> waiting = ex.shutdownNow();
                scans = worker("scan");
                waiting.forEach(scans::submit);
            }
        });
        p.play();
    }

    private void finished(Item it, ScanResult r) {
        if (it.result != null || !files.getItems().contains(it)) return;
        it.result = r;
        files.refresh();
        if (files.getSelectionModel().getSelectedItem() == it) show(it);
    }

    // ---- the result ----

    private void show(Item it) {
        shown = it;
        selected = null;
        section = 0;
        drawNo++;
        if (it == null) {
            main.getChildren().setAll(welcome());
            return;
        }
        if (it.result == null) {
            ProgressIndicator pi = new ProgressIndicator();
            pi.setMaxSize(44, 44);
            VBox v = new VBox(14, pi, new Label("Checking " + UnicodeCheck.printable(it.path.getFileName().toString())));
            v.setAlignment(Pos.CENTER);
            main.getChildren().setAll(v);
            return;
        }
        ScanResult r = it.result;

        Label title = new Label(r.headline());
        title.getStyleClass().addAll("headline", level(r));
        Label file = new Label(UnicodeCheck.printable(r.fileName) + (r.type.isEmpty() ? "" : "   " + r.type));
        file.getStyleClass().add("hint");
        Region space = new Region();
        HBox.setHgrow(space, Priority.ALWAYS);
        HBox head = new HBox(12, new VBox(2, title, file), space, exportMenu(it));
        head.setAlignment(Pos.CENTER_LEFT);
        head.getStyleClass().add("head");

        cards.getChildren().clear();
        if (!r.notChecked.isEmpty()) {
            Label l = new Label("Not checked:\n" + UnicodeCheck.printable(String.join("; ", r.notChecked)));
            l.setWrapText(true);
            l.getStyleClass().addAll("card", "level-unknown");
            l.setMaxWidth(Double.MAX_VALUE);
            cards.getChildren().add(l);
        }
        int shownCards = 0;
        for (Finding f : r.findings) {
            if (shownCards++ == 200) {
                cards.getChildren().add(new Label((r.findings.size() - 200) + " more in the report"));
                break;
            }
            cards.getChildren().add(card(f));
        }
        if (r.findings.isEmpty()) {
            Label l = new Label(r.notChecked.isEmpty() ? "No hidden text or AI instructions were found. That doesn't prove the file is safe, some tricks can get past this."
                    : "Nothing was found, but not everything could be checked, so this says nothing about the file.");
            l.setWrapText(true);
            l.getStyleClass().add("card");
            l.setMaxWidth(Double.MAX_VALUE);
            cards.getChildren().add(l);
        }
        ScrollPane list = new ScrollPane(cards);
        list.setFitToWidth(true);
        list.getStyleClass().add("plain");
        cards.setPadding(new Insets(0, 12, 16, 18));
        list.setMinWidth(290);
        list.setPrefWidth(330);
        list.setMaxWidth(420);
        SplitPane.setResizableWithParent(list, false);

        SplitPane split = new SplitPane(list, viewer());
        split.setDividerPositions(0.34);
        split.getStyleClass().add("plain");
        VBox.setVgrow(split, Priority.ALWAYS);
        main.getChildren().setAll(new VBox(head, split));

        for (Finding f : r.findings) {
            if (sectionOf(f) >= 0) {
                section = sectionOf(f);
                break;
            }
        }
        showSection();
    }

    private Node card(Finding f) {
        Label badge = new Label(f.severity.name());
        badge.getStyleClass().addAll("badge", "level-" + (f.severity == Finding.Severity.INFO ? "none" : f.severity.name().toLowerCase()));
        Label place = new Label(UnicodeCheck.printable(f.place));
        place.getStyleClass().add("hint");
        HBox row = new HBox(8, badge, place);
        row.setAlignment(Pos.CENTER_LEFT);
        Label title = new Label(f.title);
        title.setWrapText(true);
        title.getStyleClass().add("card-title");
        VBox v = new VBox(6, row, title);
        if (f.aimedAtAi()) {
            Label l = new Label("Looks like it's for an AI: " + String.join(", ", f.signals));
            l.setWrapText(true);
            l.getStyleClass().add("for-ai");
            v.getChildren().add(l);
        }
        String quote = PdfScanner.shorten(UnicodeCheck.printable(f.text), 220);
        if (!quote.isEmpty()) {
            Label l = new Label(quote);
            l.setWrapText(true);
            l.getStyleClass().add("quote");
            l.setMaxWidth(Double.MAX_VALUE);
            v.getChildren().add(l);
        }
        if (f.decoded != null) {
            Label how = new Label("Decoded, " + f.decoded.how());
            how.getStyleClass().add("decoded-title");
            Label l = new Label(PdfScanner.shorten(UnicodeCheck.printable(f.decoded.text()), 700));
            l.setWrapText(true);
            l.getStyleClass().addAll("quote", "decoded");
            l.setMaxWidth(Double.MAX_VALUE);
            v.getChildren().addAll(how, l);
        }
        Label why = new Label(UnicodeCheck.printable(f.why));
        Label inn = new Label("Could also be: " + f.innocent);
        for (Label l : new Label[]{why, inn}) {
            l.setWrapText(true);
            l.getStyleClass().add("small");
        }
        inn.getStyleClass().add("hint");
        v.getChildren().addAll(why, inn);
        for (Node n : v.getChildren()) if (n instanceof Label l) l.setMinHeight(Region.USE_PREF_SIZE);
        v.getStyleClass().add("card");
        v.setFocusTraversable(true);
        v.setAccessibleText(f.severity + " " + f.title);
        v.setOnMouseClicked(e -> select(f, v));
        v.setOnKeyPressed(e -> {
            if (e.getCode() == javafx.scene.input.KeyCode.ENTER || e.getCode() == javafx.scene.input.KeyCode.SPACE) {
                select(f, v);
                e.consume();
            }
        });
        return v;
    }

    private void select(Finding f, Node card) {
        for (Node n : cards.getChildren()) n.getStyleClass().remove("chosen");
        card.getStyleClass().add("chosen");
        selected = f;
        int s = sectionOf(f);
        if (s >= 0) section = s;
        showSection();
    }

    private int sectionOf(Finding f) {
        if (shown.result.type.equals("PDF") && f.page >= 0) return Math.min(f.page, shown.result.sections.size() - 1);
        List<ScanResult.Section> l = shown.result.sections;
        for (int i = 0; i < l.size(); i++)
            for (ScanResult.Piece p : l.get(i).pieces) if (p.finding() == f) return i;
        for (int i = 0; i < l.size(); i++) if (f.place.equals(l.get(i).name)) return i;
        return -1;
    }

    private Node viewer() {
        Button back = new Button("‹"), next = new Button("›");
        back.setAccessibleText("Previous page");
        next.setAccessibleText("Next page");
        back.setOnAction(e -> move(-1));
        next.setOnAction(e -> move(1));
        sectionName.setMinWidth(110);
        sectionName.setAlignment(Pos.CENTER);
        HBox nav = new HBox(6, back, sectionName, next);
        nav.setAlignment(Pos.CENTER);

        VBox left = column("What you see", leftScroll), right = column("What an AI reads", rightScroll);
        HBox cols = new HBox(14, left, right);
        HBox.setHgrow(left, Priority.ALWAYS);
        HBox.setHgrow(right, Priority.ALWAYS);
        // a page needs more room than text
        left.setPrefWidth(shown.result.type.equals("PDF") ? 560 : 400);
        right.setPrefWidth(shown.result.type.equals("PDF") ? 320 : 400);
        left.setMinWidth(0);
        right.setMinWidth(0);
        VBox.setVgrow(cols, Priority.ALWAYS);
        VBox v = new VBox(8, cols, nav);
        v.setPadding(new Insets(0, 18, 12, 8));
        return v;
    }

    private VBox column(String name, ScrollPane sp) {
        Label l = new Label(name);
        l.getStyleClass().add("column-title");
        sp.setFitToWidth(true);
        sp.getStyleClass().setAll("scroll-pane", "paper");
        VBox.setVgrow(sp, Priority.ALWAYS);
        return new VBox(6, l, sp);
    }

    private void move(int d) {
        int n = shown.result.sections.size();
        if (section + d < 0 || section + d >= n) return;
        section += d;
        showSection();
    }

    private void showSection() {
        List<ScanResult.Section> l = shown.result.sections;
        if (l.isEmpty()) {
            sectionName.setText("");
            leftScroll.setContent(new Label("Nothing to show"));
            rightScroll.setContent(new Label("Nothing to show"));
            return;
        }
        ScanResult.Section s = l.get(section);
        sectionName.setText(UnicodeCheck.printable(s.name) + (l.size() > 1 ? "  (" + (section + 1) + " of " + l.size() + ")" : ""));
        rightScroll.setContent(text(s, true));
        rightScroll.setVvalue(0);
        leftScroll.setVvalue(0);
        if (shown.result.type.equals("PDF")) page();
        else leftScroll.setContent(text(s, false));
    }

    private Node text(ScanResult.Section s, boolean everything) {
        TextFlow flow = new TextFlow();
        flow.setPadding(new Insets(16));
        flow.setLineSpacing(2);
        int used = 0;
        for (ScanResult.Piece p : s.pieces) {
            if (!everything && p.finding() != null) continue;
            String t = everything ? UnicodeCheck.decodeTags(p.text()) : UnicodeCheck.strip(p.text());
            if (used + t.length() > MAX_SHOWN) {
                flow.getChildren().add(new Text("\n\n(the rest is too long to show here)"));
                break;
            }
            used += t.length();
            Text node = new Text(t);
            node.getStyleClass().add("doc");
            if (p.finding() != null) {
                node.getStyleClass().add(p.finding().severity.compareTo(Finding.Severity.LOW) > 0 ? "hidden-text" : "odd-text");
                if (p.finding() == selected) node.setUnderline(true);
            }
            flow.getChildren().add(node);
        }
        if (used == 0) flow.getChildren().add(new Text(everything ? "No text here." : "No text you can see here."));
        return flow;
    }

    private void page() {
        int wanted = section, no = ++drawNo;
        Item it = shown;
        boxLayer.getChildren().clear();
        pageView.setImage(null);
        pageView.setPreserveRatio(true);
        StackPane stack = new StackPane(pageView, boxLayer);
        stack.setAlignment(Pos.TOP_LEFT);
        pageView.fitWidthProperty().bind(leftScroll.widthProperty().subtract(18));
        leftScroll.setContent(stack);
        draws.submit(() -> {
            if (no != drawNo) return; // already moved on
            try {
                Image img = PdfPicture.page(it.data, wanted);
                Platform.runLater(() -> {
                    if (no != drawNo) return;
                    pageView.setImage(img);
                    boxes(it, wanted, img);
                });
            } catch (IOException | RuntimeException | OutOfMemoryError e) {
                Platform.runLater(() -> {
                    if (no == drawNo) leftScroll.setContent(new Label("This page can't be drawn"));
                });
            }
        });
    }

    private void boxes(Item it, int page, Image img) {
        boxLayer.getChildren().clear();
        boxLayer.setMouseTransparent(true);
        int n = 0;
        for (Finding f : it.result.findings) {
            if (f.page != page) continue;
            boolean strong = f.severity.compareTo(Finding.Severity.LOW) > 0;
            for (java.awt.geom.Rectangle2D.Double b : f.boxes) {
                if (n++ > 3000) return;
                Rectangle r = new Rectangle();
                var w = pageView.fitWidthProperty();
                double ratio = img.getHeight() / img.getWidth();
                // off page boxes get pushed to the edge so there is something to see
                double x = Math.max(0, Math.min(0.985, b.x)), y = Math.max(0, Math.min(0.99, b.y));
                r.xProperty().bind(w.multiply(x).subtract(1));
                r.yProperty().bind(w.multiply(y * ratio).subtract(1));
                r.widthProperty().bind(w.multiply(Math.max(0.006, Math.min(b.width, 1 - x))).add(2));
                r.heightProperty().bind(w.multiply(Math.max(0.006, Math.min(b.height, 1 - y) * ratio)).add(2));
                r.getStyleClass().add(strong ? "box-strong" : "box-weak");
                if (f == selected) r.getStyleClass().add("box-chosen");
                boxLayer.getChildren().add(r);
            }
        }
        if (selected != null && selected.page == page && !selected.boxes.isEmpty())
            Platform.runLater(() -> leftScroll.setVvalue(Math.max(0, Math.min(1, selected.boxes.get(0).y))));
    }

    // ---- saving ----

    private Node exportMenu(Item it) {
        MenuItem copy = new MenuItem("Copy visible text only");
        copy.setOnAction(e -> {
            ClipboardContent c = new ClipboardContent();
            c.putString(it.result.visibleText());
            Clipboard.getSystemClipboard().setContent(c);
        });
        MenuItem html = new MenuItem("Save report (HTML)");
        html.setOnAction(e -> save(it, "report.html", p -> Files.writeString(p, Report.html(it.result))));
        MenuItem json = new MenuItem("Save report (JSON)");
        json.setOnAction(e -> save(it, "report.json", p -> Files.writeString(p, Report.json(List.of(it.result)))));
        MenuItem flat = new MenuItem("Save flattened PDF");
        flat.setDisable(!it.result.type.equals("PDF") || it.data == null);
        flat.setOnAction(e -> save(it, "flat.pdf", p -> Flatten.flatten(it.data, p)));
        MenuItem remove = new MenuItem("Remove from list");
        remove.setOnAction(e -> files.getItems().remove(it));
        MenuButton m = new MenuButton("Export", null, copy, flat, html, json, new SeparatorMenuItem(), remove);
        copy.setDisable(it.result.sections.isEmpty());
        return m;
    }

    private interface Saver {
        void save(Path p) throws IOException;
    }

    private void save(Item it, String suffix, Saver saver) {
        FileChooser fc = new FileChooser();
        String n = it.path.getFileName().toString();
        int dot = n.lastIndexOf('.');
        fc.setInitialFileName((dot > 0 ? n.substring(0, dot) : n) + "-" + suffix);
        File out = fc.showSaveDialog(stage);
        if (out == null) return;
        draws.submit(() -> {
            try {
                if (out.exists() && Files.isSameFile(out.toPath(), it.path)) throw new IOException("That would overwrite the original");
                saver.save(out.toPath());
            } catch (IOException | RuntimeException e) {
                Platform.runLater(() -> new Alert(Alert.AlertType.ERROR, "Couldn't save it. " + e.getMessage()).showAndWait());
            }
        });
    }

}
