package ch.framedev.ui;

import ch.framedev.config.Yaml;
import javax.swing.*;
import java.awt.*;
import java.nio.file.*;
import java.util.Locale;
import java.util.concurrent.*;

/** Times a native Swing frame paint containing the opened fixture, not physical monitor scanout. */
public final class FirstViewPerformanceProbe {
    private static final class MeasuredEditor extends Editor {
        private CountDownLatch painted;
        private long paintTime;
        MeasuredEditor() throws java.io.IOException { super(new String[0]); }
        @Override public void paint(Graphics graphics) {
            super.paint(graphics);
            if (painted == null || painted.getCount() == 0 || !isShowing()) return;
            var tab = current();
            if (tab == null || !tab.area.isShowing() || tab.area.getWidth() <= 0 || tab.area.getHeight() <= 0
                    || tab.area.getDocument().getLength() == 0) return;
            Rectangle clip = graphics.getClipBounds();
            Rectangle area = SwingUtilities.convertRectangle(tab.area, tab.area.getVisibleRect(), this);
            if (clip != null && !clip.contains(area)) return;
            paintTime = System.nanoTime();
            painted.countDown();
        }
    }
    public static void main(String[] args) throws Exception {
        if (args.length != 1) throw new IllegalArgumentException("Pass an isolated fixture directory");
        Path root = Files.createDirectories(Path.of(args[0]).toAbsolutePath().normalize());
        System.setProperty("user.home", Files.createDirectories(root.resolve("home")).toString());
        Yaml.install();
        Path prefs = Yaml.HOME.resolve("settings.yml");
        var config = Yaml.read(prefs);
        config.data().put("languageServers", false);
        config.data().put("autoUpdateLanguageServers", false);
        config.data().put("restoreSession", false);
        config.save(prefs);
        Path project = Files.createDirectories(root.resolve("project"));
        String source = "def function():\n    return 42\n\n".repeat(1200);
        Path file = Files.writeString(project.resolve("probe.py"), source);
        long started = System.nanoTime();
        var editorRef = new java.util.concurrent.atomic.AtomicReference<MeasuredEditor>();
        try {
            SwingUtilities.invokeAndWait(() -> {
                try {
                    var editor = new MeasuredEditor();
                    editorRef.set(editor);
                    editor.painted = new CountDownLatch(1);
                    editor.setSize(900, 650);
                    editor.folder(project);
                    editor.open(file);
                    editor.setVisible(true);
                } catch (Exception e) { throw new RuntimeException(e); }
            });
            var editor = editorRef.get();
            if (!editor.painted.await(15, TimeUnit.SECONDS)) throw new IllegalStateException("Native full document paint not observed");
            var valid = new java.util.concurrent.atomic.AtomicBoolean();
            SwingUtilities.invokeAndWait(() -> valid.set(editor.current().area.getText().equals(source)));
            if (!valid.get()) throw new IllegalStateException("Unexpected fixture text");
            System.out.printf(Locale.ROOT, "FIRST_VIEW_PERF first_document_paint_ms=%.2f chars=%d%n",
                    (editor.paintTime - started)/1_000_000.0, source.length());
        } finally {
            if (editorRef.get()!=null) SwingUtilities.invokeAndWait(editorRef.get()::dispose);
        }
    }
}
