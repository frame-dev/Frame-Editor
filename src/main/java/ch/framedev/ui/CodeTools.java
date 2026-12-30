package ch.framedev.ui;

import ch.framedev.config.Platform;
import ch.framedev.editor.DocumentTab;
import ch.framedev.editor.SourceFormatter;

import com.google.gson.*;

import org.eclipse.lsp4j.*;
import org.eclipse.lsp4j.services.TextDocumentService;
import org.fife.ui.rsyntaxtextarea.RSyntaxDocument;
import org.fife.ui.rsyntaxtextarea.parser.*;

import java.awt.event.*;
import java.net.URI;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.function.*;

import javax.swing.*;
import javax.swing.Timer;

final class CodeTools {
    private final Editor e;
    private final Map<DocumentTab, Feedback> feedback = new LinkedHashMap<>();
    private final JList<ProjectTools.Item> problems = ProjectTools.list();
    private final JScrollPane panel = new JScrollPane(problems);

    CodeTools(Editor e) {
        this.e = e;
    }

    void applyTheme(ch.framedev.theme.Theme theme){theme.paintToolPanel(panel);}
    JScrollPane problemsPanel(){return panel;}
    void register() {
        var a = e.actions;
        a.register("definition", "Go to definition", this::definition);
        a.register("references", "Find usages", this::references);
        a.register("renameSymbol", "Rename symbol…", this::rename);
        a.register("format", "Format document", this::format);
        a.register("quickFix", "Quick fixes and imports…", this::fix);
        a.register(
                "problems",
                "Problems",
                () -> {
                    update();
                    e.terminals.panel("Problems", panel);
                });
    }

    private static Position position(DocumentTab d) {
        return new Position(
                d.area.getCaretLineNumber(),
                d.area.getCaretPosition() - d.area.getLineStartOffsetOfCurrentLine());
    }

    static int offset(DocumentTab d, Position p) {
        var root = d.area.getDocument().getDefaultRootElement();
        var line = root.getElement(p.getLine());
        int length = d.area.getDocument().getLength();
        if (line == null && p.getLine() == root.getElementCount() && p.getCharacter() == 0)
            return length;
        if (line == null
                || p.getCharacter() < 0
                || p.getCharacter() > line.getEndOffset() - line.getStartOffset())
            throw new IllegalArgumentException("Stale edit position");
        return Math.min(length, line.getStartOffset() + p.getCharacter());
    }

    private final class Feedback extends AbstractParser {
        final DocumentTab d;
        final Timer timer;
        List<Diagnostic> issues = List.of();

        Feedback(DocumentTab d) {
            this.d = d;
            timer =
                    new Timer(
                            450,
                            a -> {
                                if (d.server != null
                                        && d.area.getDocument().getLength() <= 1_000_000)
                                    d.server.sync(d.area.getText());
                            });
            timer.setRepeats(false);
        }

        void publish(List<Diagnostic> values) {
            if (timer.isRunning() || feedback.get(d) != this) return;
            issues = values;
            d.area.forceReparsing(this);
            update();
        }

        @Override
        public ParseResult parse(RSyntaxDocument doc, String style) {
            var result = new DefaultParseResult(this);
            result.setParsedLines(0, d.area.getLineCount() - 1);
            for (var issue : issues) {
                try {
                    int start = offset(d, issue.getRange().getStart()),
                            end = offset(d, issue.getRange().getEnd());
                    if (start >= doc.getLength()) continue;
                    var notice =
                            new DefaultParserNotice(
                                    this,
                                    issue.getMessage(),
                                    issue.getRange().getStart().getLine(),
                                    start,
                                    Math.max(1, end - start));
                    notice.setLevel(
                            issue.getSeverity() == DiagnosticSeverity.Error
                                    ? ParserNotice.Level.ERROR
                                    : issue.getSeverity() == DiagnosticSeverity.Warning
                                            ? ParserNotice.Level.WARNING
                                            : ParserNotice.Level.INFO);
                    result.addNotice(notice);
                } catch (IllegalArgumentException ignored) {
                }
            }
            return result;
        }
    }

    void attach(DocumentTab d) {
        boolean first = !Boolean.TRUE.equals(d.area.getClientProperty("navigation"));
        if (first) {
            d.area.putClientProperty("navigation", true);
            d.area.addMouseListener(
                    new MouseAdapter() {
                        public void mouseClicked(MouseEvent event) {
                            if ((Platform.MAC ? event.isMetaDown() : event.isControlDown())
                                    && SwingUtilities.isLeftMouseButton(event)) {
                                e.select(d);
                                d.area.setCaretPosition(
                                        Math.max(0, d.area.viewToModel2D(event.getPoint())));
                                definition();
                            }
                        }
                    });
        }
        detach(d);
        var f = new Feedback(d);
        feedback.put(d, f);
        if (d.server != null) {
            d.area.addParser(f);
            d.server.listen(f::publish);
            f.timer.restart();
            d.completion.accepted = item -> imports(d, item);
        }
    }

    void detach(DocumentTab d) {
        var f = feedback.remove(d);
        if (f != null) {
            f.timer.stop();
            d.area.removeParser(f);
            update();
        }
        d.completion.accepted = null;
    }

    void changed(DocumentTab d) {
        var f = feedback.get(d);
        if (f != null && d.server != null) {
            if (!f.issues.isEmpty()) {
                f.issues = List.of();
                update();
            }
            f.timer.restart();
        }
    }

    void update() {
        var hits = new ArrayList<ProjectTools.Item>();
        feedback.forEach(
                (d, f) -> {
                    for (var issue : f.issues) {
                        var p = issue.getRange().getStart();
                        hits.add(
                                e.project.hit(
                                        e.projectDirectory(),
                                        d.path,
                                        p.getLine(),
                                        p.getCharacter(),
                                        issue.getSeverity()
                                                + " · "
                                                + issue.getMessage().replace('\n', ' ')));
                    }
                });
        if (hits.isEmpty())
            hits.add(new ProjectTools.Item("No reported problems in open files", () -> {}));
        problems.setListData(hits.toArray(ProjectTools.Item[]::new));
    }

    private <T> void request(
            DocumentTab d,
            BiFunction<TextDocumentService, TextDocumentIdentifier, CompletableFuture<T>> op,
            Consumer<T> display) {
        if (d.server == null) {
            e.status.setText("No server configured for " + d.language);
            return;
        }
        var server = d.server;
        int rev = d.revision;
        e.status.setText("Waiting for " + d.language + " server…");
        server.query(d.area.getText(), op)
                .whenCompleteAsync(
                        (value, error) -> {
                            if (d.server != server || !feedback.containsKey(d)) return;
                            if (rev != d.revision) {
                                e.status.setText("Document changed · retry command");
                                return;
                            }
                            if (error != null) {
                                e.status.setText("Server unavailable or command unsupported");
                                e.status.setToolTipText(error.toString());
                                return;
                            }
                            e.status();
                            if (value == null) {
                                e.status.setText("No result");
                                return;
                            }
                            try {
                                display.accept(value);
                            } catch (Exception ex) {
                                e.error(ex);
                            }
                        },
                        SwingUtilities::invokeLater);
    }

    void definition() {
        var d = e.current();
        var p = position(d);
        request(
                d,
                (s, id) -> s.definition(new DefinitionParams(id, p)),
                value -> {
                    if (value.isLeft()) locations("Definitions", value.getLeft(), true);
                    else
                        locations(
                                "Definitions",
                                value.getRight().stream()
                                        .map(
                                                l ->
                                                        new Location(
                                                                l.getTargetUri(),
                                                                l.getTargetSelectionRange()))
                                        .toList(),
                                true);
                });
    }

    void references() {
        var d = e.current();
        var p = position(d);
        request(
                d,
                (s, id) -> s.references(new ReferenceParams(id, p, new ReferenceContext(true))),
                values -> locations("Usages", values, false));
    }

    private void locations(String title, List<? extends Location> values, boolean jump) {
        var hits = new ArrayList<ProjectTools.Item>();
        for (var loc : values) {
            var uri = URI.create(loc.getUri());
            if (!"file".equals(uri.getScheme())) continue;
            var pos = loc.getRange().getStart();
            hits.add(
                    e.project.hit(
                            e.projectDirectory(),
                            Path.of(uri),
                            pos.getLine(),
                            pos.getCharacter(),
                            ""));
        }
        if (jump && hits.size() == 1) hits.getFirst().action().run();
        else ProjectTools.results(e, title, hits);
    }

    void rename() {
        var d = e.current();
        var p = position(d);
        String name = JOptionPane.showInputDialog(e, "New symbol name");
        if (name == null || name.isBlank()) return;
        request(d, (s, id) -> s.rename(new RenameParams(id, p, name)), edit -> workspace(d, edit));
    }

    void format() {
        var d = e.current();
        var source = d.area.getText();
        int revision = d.revision;
        String language = d.language;
        int width = d.area.getTabSize();
        e.status.setText("Formatting " + language + "…");
        ProjectTools.background(
                e,
                () -> {
                    try {
                        return SourceFormatter.format(language, source, width);
                    } catch (NoSuchFileException missing) {
                        return null;
                    }
                },
                result -> {
                    if (!feedback.containsKey(d)
                            || d.revision != revision
                            || !language.equals(d.language)) {
                        e.status.setText("Formatting skipped · document changed");
                        return;
                    }
                    if (result == null) {
                        fallback(d);
                        return;
                    }
                    if (source.equals(result)) {
                        e.status.setText("Already formatted");
                        return;
                    }
                    int line = d.area.getCaretLineNumber(),
                            col =
                                    d.area.getCaretPosition()
                                            - d.area.getLineStartOffsetOfCurrentLine();
                    d.area.beginAtomicEdit();
                    try {
                        d.area.replaceRange(result, 0, source.length());
                        var lines = d.area.getDocument().getDefaultRootElement();
                        var row = lines.getElement(Math.min(lines.getElementCount() - 1, line));
                        d.area.setCaretPosition(
                                Math.min(row.getStartOffset() + col, row.getEndOffset() - 1));
                    } finally {
                        d.area.endAtomicEdit();
                    }
                    e.status.setText("Formatted · " + d.title());
                });
    }

    private void fallback(DocumentTab d) {
        if (d.language.equalsIgnoreCase("json")) {
            try {
                String text =
                        new GsonBuilder()
                                .setPrettyPrinting()
                                .disableHtmlEscaping()
                                .serializeNulls()
                                .create()
                                .toJson(JsonParser.parseString(d.area.getText()));
                int caret = d.area.getCaretPosition();
                d.area.replaceRange(text, 0, d.area.getDocument().getLength());
                d.area.setCaretPosition(Math.min(caret, text.length()));
            } catch (JsonParseException ex) {
                e.error(ex);
            }
            return;
        }
        int size = d.area.getTabSize();
        request(
                d,
                (s, id) ->
                        s.formatting(
                                new DocumentFormattingParams(
                                        id, new FormattingOptions(size, true))),
                edits -> apply(d, edits));
    }

    private void imports(DocumentTab d, CompletionItem item) {
        if (item.getAdditionalTextEdits() != null && !item.getAdditionalTextEdits().isEmpty()) {
            apply(d, item.getAdditionalTextEdits());
            return;
        }
        if (item.getData() == null || d.server == null) return;
        var server = d.server;
        int rev = d.revision;
        server.query(d.area.getText(), (s, id) -> s.resolveCompletionItem(item))
                .thenAcceptAsync(
                        resolved -> {
                            if (rev != d.revision
                                    || server != d.server
                                    || !feedback.containsKey(d)
                                    || resolved == null) return;
                            if (resolved.getAdditionalTextEdits() != null)
                                apply(d, resolved.getAdditionalTextEdits());
                        },
                        SwingUtilities::invokeLater);
    }

    void fix() {
        var d = e.current();
        var p = position(d);
        var diagnostics =
                feedback.get(d).issues.stream()
                        .filter(
                                i ->
                                        i.getRange().getStart().getLine() <= p.getLine()
                                                && i.getRange().getEnd().getLine() >= p.getLine())
                        .toList();
        var range = diagnostics.isEmpty() ? new Range(p, p) : diagnostics.getFirst().getRange();
        request(
                d,
                (s, id) ->
                        s.codeAction(
                                new CodeActionParams(
                                        id, range, new CodeActionContext(diagnostics))),
                values -> {
                    var actions = new LinkedHashMap<String, WorkspaceEdit>();
                    for (var entry : values) {
                        var action = entry.getRight();
                        var command = entry.isLeft() ? entry.getLeft() : action.getCommand();
                        if (action != null && action.getEdit() != null)
                            actions.put(action.getTitle(), action.getEdit());
                        else if (command != null
                                && "java.apply.workspaceEdit".equals(command.getCommand())
                                && !command.getArguments().isEmpty()) {
                            var gson = new Gson();
                            actions.put(
                                    command.getTitle(),
                                    gson.fromJson(
                                            gson.toJsonTree(command.getArguments().getFirst()),
                                            WorkspaceEdit.class));
                        }
                    }
                    if (actions.isEmpty()) {
                        e.status.setText("No applicable text fixes");
                        return;
                    }
                    var pick =
                            JOptionPane.showInputDialog(
                                    e,
                                    "Apply a fix",
                                    "Quick fixes",
                                    JOptionPane.PLAIN_MESSAGE,
                                    null,
                                    actions.keySet().toArray(),
                                    actions.keySet().iterator().next());
                    if (pick != null) workspace(d, actions.get(pick));
                });
    }

    void workspace(DocumentTab original, WorkspaceEdit edit) {
        var files = new LinkedHashMap<String, List<TextEdit>>();
        if (edit.getChanges() != null) files.putAll(edit.getChanges());
        if (edit.getDocumentChanges() != null)
            for (var change : edit.getDocumentChanges()) {
                if (change.isRight())
                    throw new IllegalArgumentException("This edit requires filesystem changes");
                var doc = change.getLeft();
                files.put(doc.getTextDocument().getUri(), doc.getEdits());
            }
        if (files.isEmpty()) {
            e.status.setText("No changes");
            return;
        }
        var changes = new LinkedHashMap<DocumentTab, List<Replacement>>();
        if (files.size() > 1
                && JOptionPane.showConfirmDialog(
                                e,
                                "Apply edits in " + files.size() + " tabs? Review before saving.",
                                "Project edits",
                                JOptionPane.OK_CANCEL_OPTION)
                        != 0) return;
        for (var entry : files.entrySet()) {
            var path = Path.of(URI.create(entry.getKey()));
            try {
                path = path.toRealPath();
            } catch (Exception ex) {
                e.error(ex);
                return;
            }
            if (!path.equals(original.path) && !path.startsWith(e.projectDirectory()))
                throw new IllegalArgumentException("Edit outside project: " + path);
            e.open(path);
            var d = e.current();
            if (!path.equals(d.path)) return;
            changes.put(d, prepare(d, entry.getValue()));
        }
        changes.forEach(CodeTools::replace);
        e.select(original);
    }

    record Replacement(int start, int end, String text) {}

    static List<Replacement> prepare(DocumentTab d, List<? extends TextEdit> edits) {
        var plan = new ArrayList<Replacement>();
        for (var edit : edits)
            plan.add(
                    new Replacement(
                            offset(d, edit.getRange().getStart()),
                            offset(d, edit.getRange().getEnd()),
                            edit.getNewText().replace("\r\n", "\n")));
        plan.sort(
                Comparator.comparingInt(Replacement::start)
                        .thenComparingInt(Replacement::end)
                        .reversed());
        int limit = d.area.getDocument().getLength();
        for (var item : plan) {
            if (item.end > limit || item.end < item.start)
                throw new IllegalArgumentException("Overlapping edits");
            limit = item.start;
        }
        return plan;
    }

    static void replace(DocumentTab d, List<Replacement> plan) {
        d.area.beginAtomicEdit();
        try {
            for (var item : plan) d.area.replaceRange(item.text, item.start, item.end);
        } finally {
            d.area.endAtomicEdit();
        }
    }

    static void apply(DocumentTab d, List<? extends TextEdit> edits) {
        replace(d, prepare(d, edits));
    }
}
