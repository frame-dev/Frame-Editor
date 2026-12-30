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
    public String recoveryOrigin;
    public String virtualUri, virtualTitle;
    public boolean readOnly() { return virtualUri != null; }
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
    private byte[] savedDigest;

    private static byte[] digest(String text) {
        try {
            return java.security.MessageDigest.getInstance("SHA-256")
                    .digest(text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }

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
        path = file == null ? null : file.toRealPath();
        if (file != null) {
            file = path;
            if (!Files.isRegularFile(file)) throw new IOException("Not a regular file: " + file);
            String text = Files.readString(file);
            if (text.indexOf(0) >= 0) throw new IOException("Binary file cannot be opened as text: " + file);
            stamp = Files.getLastModifiedTime(file).toMillis();
            savedDigest = digest(text);
            bom = text.startsWith("\uFEFF");
            newline = text.contains("\r\n") ? "\r\n" : text.contains("\r") ? "\r" : "\n";
            area.setText(text.substring(bom ? 1 : 0).replace("\r\n", "\n").replace('\r', '\n'));
            area.setCaretPosition(0);
            area.discardAllEdits();
        }
        area.setAutoIndentEnabled(true);
    }

    public String title() {
        if (readOnly()) return virtualTitle + " [Read-only]";
        return (path == null ? (recoveryOrigin == null ? "Untitled" : "Recovered draft") : path.getFileName().toString()) + (dirty ? " •" : "");
    }

    /** Fingerprint of the exact bytes last loaded or saved, used during session recovery. */
    public String savedFingerprint() {
        return savedDigest == null ? null : HexFormat.of().formatHex(savedDigest);
    }

    public boolean externallyModified() throws IOException {
        return path != null && externallyModified(TextFileIO.version(path));
    }

    public boolean externallyModified(TextFileIO.Version current) {
        return path != null && (!current.exists() || !path.equals(current.target())
                || current.modified().toMillis() != stamp
                || !Objects.equals(savedFingerprint(), current.sha256()));
    }

    public void save(Path target) throws IOException {
        save(target, TextFileIO.version(target));
    }

    public void save(Path target, TextFileIO.Version expected) throws IOException {
        if (readOnly()) throw new IOException("Library source is read-only");
        String text = (bom ? "\uFEFF" : "") + area.getText().replace("\n", newline);
        TextFileIO.write(target, text, expected);
        savedDigest = digest(text);
        path = target.toRealPath();
        stamp = Files.getLastModifiedTime(target).toMillis();
        dirty = false;
        recoveryOrigin = null;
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
