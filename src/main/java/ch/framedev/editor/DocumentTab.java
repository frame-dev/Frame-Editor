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
import java.nio.file.attribute.BasicFileAttributes;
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
    private Language activeCustom;

    private static byte[] digest(String text) {
        return digest(text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    private static byte[] digest(byte[] bytes) {
        try {
            return java.security.MessageDigest.getInstance("SHA-256").digest(bytes);
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }

    public DocumentTab(Path file) throws IOException {
        this(file, null);
    }

    public DocumentTab(Path file, MouseWheelListener zoom) throws IOException {
        this(file, zoom, Map.of());
    }

    public DocumentTab(Path file, MouseWheelListener zoom, Map<String, Language> custom) throws IOException {
        this(file == null ? null : load(file), zoom, custom);
    }

    /** Immutable, Swing-free file snapshot prepared on a worker for interactive opens. */
    public record LoadedFile(Path path, String text, long stamp, String fingerprint,
                             String newline, boolean bom) {}

    public static LoadedFile load(Path requested) throws IOException {
        Path file = requested.toRealPath();
        var before = Files.readAttributes(file, BasicFileAttributes.class);
        if (!before.isRegularFile()) throw new IOException("Not a regular file: " + file);
        byte[] bytes = Files.readAllBytes(file);
        var after = Files.readAttributes(file, BasicFileAttributes.class);
        if (!after.isRegularFile() || bytes.length != before.size() || before.size() != after.size()
                || !before.lastModifiedTime().equals(after.lastModifiedTime())
                || !Objects.equals(before.fileKey(), after.fileKey()))
            throw new IOException("File changed while opening: " + file);
        String text = new String(bytes, java.nio.charset.StandardCharsets.UTF_8);
        if (text.indexOf('\uFFFD') >= 0) {
            // Match Files.readString's strict input handling; a genuine replacement character is valid.
            java.nio.charset.StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes));
        }
        if (text.indexOf(0) >= 0) throw new IOException("Binary file cannot be opened as text: " + file);
        boolean bom = text.startsWith("\uFEFF");
        String newline = text.contains("\r\n") ? "\r\n" : text.contains("\r") ? "\r" : "\n";
        String normalized = text.substring(bom ? 1 : 0).replace("\r\n", "\n").replace('\r', '\n');
        return new LoadedFile(file, normalized, after.lastModifiedTime().toMillis(),
                HexFormat.of().formatHex(digest(bytes)), newline, bom);
    }

    /** Swing components and document materialization must still run on the EDT. */
    public static DocumentTab fromLoaded(LoadedFile loaded, MouseWheelListener zoom, Map<String, Language> custom) {
        return new DocumentTab(Objects.requireNonNull(loaded), zoom, custom);
    }

    private DocumentTab(LoadedFile loaded, MouseWheelListener zoom, Map<String, Language> custom) {
        pane =
                new RTextScrollPane(area) {
                    @Override
                    protected void processMouseWheelEvent(MouseWheelEvent e) {
                        if (zoom != null && Platform.zoom(e)) zoom.mouseWheelMoved(e);
                        if (!e.isConsumed()) super.processMouseWheelEvent(e);
                    }
                };
        path = loaded == null ? null : loaded.path();
        if (loaded != null) {
            stamp = loaded.stamp();
            savedDigest = HexFormat.of().parseHex(loaded.fingerprint());
            bom = loaded.bom();
            newline = loaded.newline();
            // Resolve syntax before bulk insertion, not after the document is populated.
            syntax(custom);
            area.setText(loaded.text());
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
    /** Refresh the existing clean tab from an exact approved file version; no disk writes. */
    public boolean reloadAppliedText(String expected,TextFileIO.Version version){
        if(dirty||readOnly()||path==null||expected==null||!version.exists()||!path.equals(version.target())
                ||!HexFormat.of().formatHex(digest(expected)).equals(version.sha256())||expected.indexOf(0)>=0)return false;
        var caret=area.getCaret();
        int[] dot=lineColumn(caret.getDot()),mark=lineColumn(caret.getMark());
        var scroll=pane.getViewport().getViewPosition();
        completion.hideChildWindows();
        if(area instanceof CodeArea code)code.clearCarets();
        bom=expected.startsWith("\uFEFF");
        newline=expected.contains("\r\n")?"\r\n":expected.contains("\r")?"\r":"\n";
        String normalized=expected.substring(bom?1:0).replace("\r\n","\n").replace('\r','\n');
        if(!area.getText().equals(normalized))area.setText(normalized);
        area.discardAllEdits(); // Old undo entries must not silently resurrect the pre-apply disk contents.
        savedDigest=digest(expected);stamp=version.modified().toMillis();dirty=false;recoveryOrigin=null;
        caret.setDot(offset(mark));caret.moveDot(offset(dot));
        var viewport=pane.getViewport();var view=viewport.getViewSize();var extent=viewport.getExtentSize();
        viewport.setViewPosition(new java.awt.Point(Math.clamp(scroll.x,0,Math.max(0,view.width-extent.width)),
                Math.clamp(scroll.y,0,Math.max(0,view.height-extent.height))));
        return true;
    }
    private int[] lineColumn(int at){
        try{int line=area.getLineOfOffset(at);return new int[]{line,at-area.getLineStartOffset(line)};}
        catch(javax.swing.text.BadLocationException ex){return new int[]{0,0};}
    }
    private int offset(int[] position){
        try{
            int line=Math.clamp(position[0],0,Math.max(0,area.getLineCount()-1));
            int start=area.getLineStartOffset(line),end=Math.min(area.getDocument().getLength(),area.getLineEndOffset(line));
            if(end>start&&"\n".equals(area.getText(end-1,1)))end--;
            return Math.clamp(start+position[1],start,end);
        }catch(javax.swing.text.BadLocationException ex){return 0;}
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
            if (activeCustom != lang || !SYNTAX_STYLE_NONE.equals(area.getSyntaxEditingStyle())) {
                area.setSyntaxEditingStyle(SYNTAX_STYLE_NONE);
                ((RSyntaxDocument) area.getDocument()).setSyntaxStyle(lang.maker());
                activeCustom = lang;
            }
            language = lang.name();
        } else {
            String target = style == null ? SYNTAX_STYLE_NONE : style;
            if (activeCustom != null && target.equals(area.getSyntaxEditingStyle()))
                ((RSyntaxDocument) area.getDocument()).setSyntaxStyle(target);
            else area.setSyntaxEditingStyle(target);
            activeCustom = null;
            language = switch (target) {
                case "text/gradle" -> "GROOVY";
                case "text/gradle-kts" -> "KOTLIN";
                case SYNTAX_STYLE_NONE -> "Plain text";
                default -> style.substring(5).toUpperCase(Locale.ROOT);
            };
        }
    }
}
