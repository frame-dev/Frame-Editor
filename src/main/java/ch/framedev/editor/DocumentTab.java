package ch.framedev.editor;

import static org.fife.ui.rsyntaxtextarea.SyntaxConstants.*;

import ch.framedev.config.Platform;
import ch.framedev.syntax.*;

import org.fife.ui.rsyntaxtextarea.*;
import org.fife.ui.rtextarea.RTextScrollPane;

import java.awt.event.MouseWheelEvent;
import java.awt.event.MouseWheelListener;
import java.io.*;
import java.nio.file.*;
import java.util.*;

public class DocumentTab {
    public final RSyntaxTextArea area = new CodeArea();
    public final RTextScrollPane pane;
    public Path path;
    public boolean dirty;
    public int revision;
    public long stamp;
    public LanguageServers.Document server;
    public String language;
    public final CodeCompletion completion = new CodeCompletion();
    public Set<String> keywords = Set.of();
    public String override;
    private String newline = "\n";
    private boolean bom;

    public DocumentTab(Path file) throws IOException {
        this(file, null);
    }

    public DocumentTab(Path file, MouseWheelListener zoom) throws IOException {
        pane =
                new RTextScrollPane(area) {
                    @Override
                    protected void processMouseWheelEvent(MouseWheelEvent e) {
                        if (zoom != null && Platform.zoom(e)) zoom.mouseWheelMoved(e);
                        if (!e.isConsumed()) super.processMouseWheelEvent(e);
                    }
                };
        path = file;
        if (file != null) {
            if (!Files.isRegularFile(file)) throw new IOException("Not a regular file: " + file);
            String text = Files.readString(file);
            if (text.indexOf(0) >= 0) throw new IOException("Binary file cannot be opened as text: " + file);
            stamp = Files.getLastModifiedTime(file).toMillis();
            bom = text.startsWith("\uFEFF");
            newline = text.contains("\r\n") ? "\r\n" : text.contains("\r") ? "\r" : "\n";
            area.setText(text.substring(bom ? 1 : 0).replace("\r\n", "\n").replace('\r', '\n'));
            area.setCaretPosition(0);
            area.discardAllEdits();
        }
        area.setAutoIndentEnabled(true);
    }

    public String title() {
        return (path == null ? "Untitled" : path.getFileName().toString()) + (dirty ? " •" : "");
    }

    public boolean externallyModified() throws IOException {
        return path != null && (!Files.isRegularFile(path) || Files.getLastModifiedTime(path).toMillis() != stamp);
    }

    public void save(Path target) throws IOException {
        TextFileIO.write(target, (bom ? "\uFEFF" : "") + area.getText().replace("\n", newline));
        path = target;
        stamp = Files.getLastModifiedTime(target).toMillis();
        dirty = false;
    }

    public void syntax(Map<String, Language> custom) {
        String name = path == null ? "" : path.getFileName().toString();
        String ext = Formats.extension(name);
        if (override != null) ext = override;
        var lang = custom.get(ext);
        String style = Formats.style(ext);
        if (lang == null && style == null) lang = custom.get("*");
        keywords = lang == null ? Set.of() : lang.keywords();
        if (lang != null) {
            area.setSyntaxEditingStyle(SYNTAX_STYLE_NONE);
            ((RSyntaxDocument) area.getDocument()).setSyntaxStyle(lang.maker());
            language = lang.name();
        } else {
            area.setSyntaxEditingStyle(style == null ? SYNTAX_STYLE_NONE : style);
            language = switch (style == null ? SYNTAX_STYLE_NONE : style) {
                case "text/gradle" -> "GROOVY";
                case "text/gradle-kts" -> "KOTLIN";
                case SYNTAX_STYLE_NONE -> "Plain text";
                default -> style.substring(5).toUpperCase(Locale.ROOT);
            };
        }
    }
}
