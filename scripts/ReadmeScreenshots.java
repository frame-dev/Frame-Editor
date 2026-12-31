package ch.framedev.ui;

import ch.framedev.config.Yaml;
import ch.framedev.editor.DocumentTab;
import java.awt.Component;
import java.awt.Container;
import java.awt.GraphicsEnvironment;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import javax.imageio.ImageIO;
import javax.swing.JList;
import javax.swing.JTree;
import javax.swing.SwingUtilities;
import javax.swing.tree.TreePath;

/**
 * Real Frame Editor UI screenshots for the README, with synthetic source files and
 * a fresh home. No desktop pixels, user projects, accounts, external tools or
 * language-server downloads are captured. Run in a graphical session (Xvfb is OK).
 *
 * Compile against the candidate's packaged FrameEditor.jar, then run the compiled
 * class with the same JAR on the classpath. Arguments: empty fixture directory,
 * screenshot output directory. The three PNG filenames must not exist yet.
 */
public final class ReadmeScreenshots {
    private static final List<String> OUTPUTS = List.of(
            "editor-java.png", "editor-structure.png", "editor-completion.png");

    private ReadmeScreenshots() {}

    public static void main(String[] args) {
        try {
            capture(args);
            System.exit(0);
        } catch (Throwable failure) {
            failure.printStackTrace();
            System.exit(1);
        }
    }

    private static void capture(String[] args) throws Exception {
        if (args.length != 2)
            throw new IllegalArgumentException("Pass an empty fixture directory and an output directory");
        Path fixture = Path.of(args[0]).toAbsolutePath().normalize();
        Path output = Path.of(args[1]).toAbsolutePath().normalize();
        Files.createDirectories(fixture);
        try (var files = Files.list(fixture)) {
            if (files.findAny().isPresent())
                throw new IllegalArgumentException("Fixture directory is not empty");
        }
        if (output.startsWith(fixture))
            throw new IllegalArgumentException("Use a separate screenshot output directory");
        Files.createDirectories(output);
        for (String name : OUTPUTS)
            if (Files.exists(output.resolve(name), java.nio.file.LinkOption.NOFOLLOW_LINKS))
                throw new IllegalArgumentException("Screenshot output already exists: " + name);

        Path home = Files.createDirectory(fixture.resolve("home"));
        // Set before the first use of Yaml.HOME or any application/UI object.
        System.setProperty("user.home", home.toString());
        System.setProperty("java.util.prefs.userRoot", home.resolve("preferences").toString());
        if (GraphicsEnvironment.isHeadless())
            throw new IllegalStateException("A graphical display is required for actual completion");
        Yaml.install();
        if (!Yaml.HOME.toAbsolutePath().normalize().startsWith(home))
            throw new IllegalStateException("Frame's configuration must be inside the fixture");
        Path preferences = Yaml.HOME.resolve("settings.yml");
        var settings = Yaml.read(preferences);
        settings.data().put("theme", "Shades of Purple");
        settings.data().put("width", 1400);
        settings.data().put("height", 860);
        settings.data().put("uiScalePercent", 100);
        // Core editor features only: never load a real account or request downloads.
        settings.data().put("languageServers", false);
        settings.data().put("autoUpdateLanguageServers", false);
        settings.data().put("autoUpdateExtensions", false);
        settings.data().put("restoreSession", false);
        settings.data().put("autosave", false);
        settings.data().put("autoComplete", true);
        settings.data().put("minimap", true);
        settings.save(preferences);

        Path project = Files.createDirectory(fixture.resolve("PriceDemo")).toRealPath();
        Path sourceRoot = Files.createDirectories(project.resolve("src/main/java/demo"));
        Path pom = Files.writeString(project.resolve("pom.xml"), """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <modelVersion>4.0.0</modelVersion>
                    <groupId>demo</groupId>
                    <artifactId>price-demo</artifactId>
                    <version>1.0.0</version>
                    <properties>
                        <maven.compiler.release>25</maven.compiler.release>
                    </properties>
                </project>
                """).toRealPath();
        Files.writeString(project.resolve("README.md"), """
                # Price Demo
                A small sample project using the Java standard library.
                """);
        Path main = Files.writeString(sourceRoot.resolve("Main.java"), """
                package demo;

                import java.util.List;

                public class Main {
                    public static void main(String[] args) {
                        var calculator = new PriceCalculator(0.15);
                        var prices = List.of(25.0, 18.5, 12.0);
                        double total = calculator.calculateTotal(prices);
                        System.out.printf("Total: %.2f%n", total);
                    }
                }
                """).toRealPath();
        Path source = Files.writeString(sourceRoot.resolve("PriceCalculator.java"), """
                package demo;

                import java.util.List;

                /** Calculates totals after applying a percentage discount. */
                public final class PriceCalculator {

                    private final double discountRate;

                    public PriceCalculator(double discountRate) {
                        this.discountRate = discountRate;
                    }

                    public double calculateTotal(List<Double> prices) {
                        return calculateSubtotal(prices) - calculateDiscount(prices);
                    }

                    public double calculateSubtotal(List<Double> prices) {
                        return prices.stream()
                                .mapToDouble(Double::doubleValue)
                                .sum();
                    }

                    public double calculateDiscount(List<Double> prices) {
                        return calculateSubtotal(prices) * discountRate;
                    }
                }
                """).toRealPath();

        Editor editor = edt(() -> {
            var frame = new Editor(new String[0]);
            frame.setSize(1400, 860);
            frame.setLocation(20, 20);
            frame.folder(project);
            frame.open(main);
            frame.open(pom);
            frame.open(source);
            frame.setVisible(true); // Normal application UI; needed for actual completion focus.
            frame.validate();
            frame.toFront();
            return frame;
        });
        try {
            await("project explorer and Java document", () -> editor.current() != null
                    && source.equals(editor.current().path)
                    && editor.explorer.getViewport().getView() instanceof JTree tree
                    && reveal(tree, source));
            DocumentTab document = edt(editor::current);
            edt(() -> {
                document.area.setCaretPosition(0);
                document.area.requestFocusInWindow();
                editor.validate();
                return null;
            });
            BufferedImage java = snapshot(editor);

            edt(() -> {
                editor.actions.get("structure").actionPerformed(null);
                editor.validate();
                return null;
            });
            await("real Java structure symbols", () -> {
                JTree symbols = named(editor.getRootPane(), JTree.class, "structureTree");
                return symbols != null && symbols.isShowing() && symbols.getRowCount() >= 4;
            });
            BufferedImage structure = snapshot(editor);

            edt(() -> {
                // Place the caret inside an existing method name, leaving all files unchanged.
                String text = document.area.getText();
                int offset = text.indexOf("return calculateSubtotal(prices)");
                if (offset < 0) throw new IllegalStateException("Completion fixture is missing");
                document.area.setCaretPosition(offset + "return calculate".length());
                document.area.requestFocusInWindow();
                editor.toFront();
                return null;
            });
            await("editor keyboard focus", document.area::isFocusOwner);
            edt(() -> {
                editor.actions.get("complete").actionPerformed(null); // Same action as Ctrl+Space.
                return null;
            });
            await("actual local autocomplete overlay", () -> {
                JList<?> choices = named(editor.getRootPane(), JList.class, "completionChoices");
                if (choices == null || !choices.isShowing() || !document.completion.isPopupVisible())
                    return false;
                boolean subtotal = false, discount = false;
                for (int i = 0; i < choices.getModel().getSize(); i++) {
                    String choice = choices.getModel().getElementAt(i).toString();
                    subtotal |= choice.contains("calculateSubtotal");
                    discount |= choice.contains("calculateDiscount");
                }
                return subtotal && discount;
            });
            BufferedImage completion = snapshot(editor);

            // Save only verified captures of the actual components.
            write(output.resolve(OUTPUTS.get(0)), java);
            write(output.resolve(OUTPUTS.get(1)), structure);
            write(output.resolve(OUTPUTS.get(2)), completion);
            System.out.println("Captured actual Frame Editor Java, Structure and local completion PNGs.");
        } finally {
            edt(() -> { editor.dispose(); return null; });
        }
    }

    /** Expand the normal explorer tree as its lazy branches become ready. */
    private static boolean reveal(JTree tree, Path file) {
        if (!(tree.getModel().getRoot() instanceof Explorer.Entry current)
                || !file.startsWith(current.path)) return false;
        TreePath path = new TreePath(current);
        tree.expandPath(path);
        for (Path part : current.path.relativize(file)) {
            Explorer.Entry child = current.child(part);
            if (child == null) return false;
            path = path.pathByAddingChild(child);
            current = child;
            if (current.directory) tree.expandPath(path);
        }
        tree.setSelectionPath(path);
        tree.scrollPathToVisible(path);
        return true;
    }

    private static <T extends Component> T named(Component component, Class<T> type, String name) {
        if (type.isInstance(component) && name.equals(component.getName())) return type.cast(component);
        if (component instanceof Container container)
            for (Component child : container.getComponents()) {
                T match = named(child, type, name);
                if (match != null) return match;
            }
        return null;
    }

    private static BufferedImage snapshot(Editor editor) throws Exception {
        return edt(() -> {
            editor.validate();
            var root = editor.getRootPane();
            int width = root.getWidth(), height = root.getHeight();
            if (width < 800 || height < 600)
                throw new IllegalStateException("Editor was not laid out at screenshot size");
            // Print the live component tree, not the desktop. Native title bar and unrelated
            // windows are deliberately excluded; the actual Swing overlays are included.
            var image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
            var graphics = image.createGraphics();
            try { root.printAll(graphics); }
            finally { graphics.dispose(); }
            return image;
        });
    }

    private static void write(Path file, BufferedImage image) throws Exception {
        try (var stream = Files.newOutputStream(file, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
            if (!ImageIO.write(image, "png", stream)) throw new IllegalStateException("PNG writer unavailable");
        }
        System.out.println(file.getFileName() + ": " + image.getWidth() + "x" + image.getHeight());
    }

    private static void await(String description, Callable<Boolean> condition) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
        while (!edt(condition)) {
            if (System.nanoTime() >= deadline) throw new IllegalStateException("Timed out waiting for " + description);
            Thread.sleep(35);
        }
    }

    private static <T> T edt(Callable<T> action) throws Exception {
        var task = new FutureTask<>(action);
        SwingUtilities.invokeAndWait(task);
        return task.get();
    }
}