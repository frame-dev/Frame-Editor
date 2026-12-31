package ch.framedev.ui;

import static ch.framedev.config.InterfaceScale.px;

import ch.framedev.editor.DocumentTab;
import org.eclipse.lsp4j.*;

import javax.swing.*;
import java.awt.*;
import java.io.IOException;
import java.net.URI;
import java.nio.file.*;
import java.util.*;
import java.util.List;

/** Validates a complete server-provided workspace edit before any changes are made. */
final class WorkspaceRefactor {
    record Snapshot(DocumentTab tab, int revision, String text) {}
    record Target(Path path, Snapshot snapshot, String before, String after, int count) {}
    record Move(Path from, Path to) {}
    record Plan(List<Target> targets, List<Move> moves) {
        int edits() { return targets.stream().mapToInt(Target::count).sum(); }
    }

    private WorkspaceRefactor() {}

    static Map<Path, Snapshot> snapshots(Editor e, DocumentTab source) {
        var result = new LinkedHashMap<Path, Snapshot>();
        for (var tab : e.documents.values()) {
            if (tab.path == null || tab.readOnly()) continue;
            result.put(tab.path, new Snapshot(tab, tab.revision, tab.area.getText()));
            // Queue open buffers before querying the server, not just the source file.
            if (tab != source && tab.server != null) tab.server.sync(tab.area.getText());
        }
        return result;
    }

    static Path scope(Editor editor, DocumentTab original) throws IOException {
        var root = editor.projectDirectory();
        return root == null ? original.path.toRealPath().getParent() : root.toRealPath();
    }

    static Path checkedPath(Path scope, String raw, boolean existing) throws IOException {
        URI uri = URI.create(raw);
        if (!"file".equalsIgnoreCase(uri.getScheme()))
            throw new IOException("Cannot edit a non-file resource: " + uri);
        Path path = Path.of(uri).toAbsolutePath().normalize();
        if (path.getParent() == null) throw new IOException("Invalid edit path: " + path);
        // Resolve ancestors to prevent exiting the workspace via a symlink or path alias.
        Path real = existing ? path.toRealPath() : path.getParent().toRealPath().resolve(path.getFileName());
        if (!real.startsWith(scope) || real.equals(scope))
            throw new IOException("Refactoring cannot edit outside this project: " + path);
        if (existing && (!Files.isRegularFile(real) || !Files.isWritable(real) || Files.isSymbolicLink(path)))
            throw new IOException("Refactoring requires a writable regular file: " + path);
        return real;
    }

    static Plan plan(Path scope, WorkspaceEdit edit, Map<Path, Snapshot> snapshots, long requestedAt) throws IOException {
        var all = new LinkedHashMap<Path, List<TextEdit>>();
        var versions = new HashMap<Path, Integer>();
        var moves = new ArrayList<Move>();
        var destinations = new HashMap<Path, Path>();
        var sources = new HashSet<Path>();
        // documentChanges is the more expressive LSP format. Never apply both formats twice.
        if (edit.getDocumentChanges() != null && !edit.getDocumentChanges().isEmpty()) {
            for (var change : edit.getDocumentChanges()) {
                if (change.isRight()) {
                    if (!(change.getRight() instanceof RenameFile rename))
                        throw new IOException("This refactoring asks to create or delete a file; not supported safely.");
                    Path from = checkedPath(scope, rename.getOldUri(), true);
                    Path to = checkedPath(scope, rename.getNewUri(), false);
                    if (from.equals(to) || Files.exists(to, LinkOption.NOFOLLOW_LINKS))
                        throw new IOException("Cannot rename to an existing file: " + to);
                    if (!sources.add(from) || destinations.containsKey(from) || !Files.isWritable(to.getParent())
                            || destinations.putIfAbsent(to, from) != null)
                        throw new IOException("Conflicting file moves in language server result");
                    moves.add(new Move(from, to));
                } else {
                    var doc = change.getLeft();
                    Path next = checkedPath(scope, doc.getTextDocument().getUri(), false);
                    Path file = destinations.get(next);
                    if (file == null) file = checkedPath(scope, doc.getTextDocument().getUri(), true);
                    if (all.containsKey(file))
                        throw new IOException("Multiple dependent edit batches for " + file + "; retry a simpler refactoring.");
                    all.put(file, doc.getEdits());
                    versions.put(file, doc.getTextDocument().getVersion());
                }
            }
        } else if (edit.getChanges() != null) {
            for (var change : edit.getChanges().entrySet()) {
                Path file = checkedPath(scope, change.getKey(), true);
                if (all.putIfAbsent(file, change.getValue()) != null)
                    throw new IOException("Duplicate edited resource: " + file);
            }
        }
        for (var move : moves) all.putIfAbsent(move.from(), List.of());

        var targets = new ArrayList<Target>();
        for (var entry : all.entrySet()) {
            Path path = entry.getKey();
            Snapshot snapshot = snapshots.get(path);
            Integer version = versions.get(path);
            String before;
            if (snapshot != null) {
                checkSnapshot(snapshot, path);
                // A nonzero LSP version identifies the exact open-buffer version.
                if (version != null && version > 0 && (snapshot.tab.server == null
                        || snapshot.tab.server.documentVersion() != version))
                    throw new IOException("Language server edits refer to an older version of " + path);
                before = snapshot.text();
            } else {
                if (version != null && version > 0)
                    throw new IOException("Versioned file is not open: " + path);
                if (Files.getLastModifiedTime(path).toMillis() > requestedAt)
                    throw new IOException("File changed while language server was working: " + path);
                before = readSource(path);
            }
            var edits = entry.getValue();
            String after = applyText(before, edits);
            targets.add(new Target(path, snapshot, before, after, edits.size()));
        }
        return new Plan(List.copyOf(targets), List.copyOf(moves));
    }


    /**
     * Some Java servers omit the RenameFile resource operation for an unmanaged
     * source root. Never invent symbol edits: only complete the filename move
     * when the actual server edit renames the public top-level declaration
     * that owns this filename. A parsed declaration, not a textual match,
     * distinguishes a type from comments, methods and nested classes.
     */
    static Plan completeJavaTypeMove(Path scope, Plan plan, String originalName, String newName) throws IOException {
        if (!plan.moves().isEmpty() || originalName.equals(newName)
                || !javax.lang.model.SourceVersion.isIdentifier(originalName)
                || !javax.lang.model.SourceVersion.isIdentifier(newName)
                || javax.lang.model.SourceVersion.isKeyword(newName)) return plan;
        var moves = new ArrayList<Move>();
        for (Target target : plan.targets()) {
            if (!target.path().getFileName().toString().equals(originalName + ".java")
                    || target.before().equals(target.after())) continue;
            var before = publicType(target.before());
            var after = publicType(target.after());
            if (before == null || after == null || !before.name().equals(originalName)
                    || !after.name().equals(newName) || !before.kind().equals(after.kind())
                    || !Objects.equals(before.packageName(), after.packageName())) continue;
            Path from = checkedPath(scope, target.path().toUri().toString(), true);
            Path destination = from.resolveSibling(newName + ".java");
            Path to = checkedPath(scope, destination.toUri().toString(), false);
            if (from.equals(to) || Files.exists(to, LinkOption.NOFOLLOW_LINKS) || !Files.isWritable(to.getParent()))
                throw new IOException("Cannot rename to an existing or unwritable Java source file: " + to);
            moves.add(new Move(from, to));
        }
        if (moves.size() > 1) throw new IOException("Ambiguous Java type rename; multiple source files require a move");
        return moves.isEmpty() ? plan : new Plan(plan.targets(),List.copyOf(moves));
    }

    private record PublicType(String name, com.sun.source.tree.Tree.Kind kind, String packageName) {}

    private static PublicType publicType(String source) throws IOException {
        var compiler = javax.tools.ToolProvider.getSystemJavaCompiler();
        if (compiler == null) throw new IOException("Java compiler unavailable; cannot validate a missing class file rename");
        var diagnostics = new javax.tools.DiagnosticCollector<javax.tools.JavaFileObject>();
        try (var manager = compiler.getStandardFileManager(diagnostics, Locale.ROOT, java.nio.charset.StandardCharsets.UTF_8)) {
            var input = new javax.tools.SimpleJavaFileObject(URI.create("string:///FrameRenamePreview.java"),
                    javax.tools.JavaFileObject.Kind.SOURCE) {
                @Override public CharSequence getCharContent(boolean ignored) { return source; }
            };
            var task = (com.sun.source.util.JavacTask) compiler.getTask(null,manager,diagnostics,
                    List.of("-proc:none"),null,List.of(input));
            var unit = task.parse().iterator().next();
            if (diagnostics.getDiagnostics().stream().anyMatch(d -> d.getKind() == javax.tools.Diagnostic.Kind.ERROR)) return null;
            var declarations = unit.getTypeDecls().stream()
                    .filter(t -> t instanceof com.sun.source.tree.ClassTree)
                    .map(t -> (com.sun.source.tree.ClassTree)t)
                    .filter(t -> t.getModifiers().getFlags().contains(javax.lang.model.element.Modifier.PUBLIC))
                    .toList();
            if (declarations.size() != 1) return null;
            var declaration = declarations.getFirst();
            return new PublicType(declaration.getSimpleName().toString(),declaration.getKind(),
                    unit.getPackageName() == null ? "" : unit.getPackageName().toString());
        }
    }


    static String readSource(Path path) throws IOException {
        if (Files.size(path) > 10_000_000) throw new IOException("File too large for a safe preview: " + path);
        String text = Files.readString(path);
        if (text.indexOf(0) >= 0) throw new IOException("Binary file cannot be refactored: " + path);
        if (text.startsWith("\uFEFF")) text = text.substring(1);
        return text.replace("\r\n", "\n").replace('\r', '\n');
    }

    static String applyText(String before, List<? extends TextEdit> edits) {
        record Replacement(int start, int end, String text) {}
        var sorted = new ArrayList<Replacement>();
        for (var edit : edits) {
            int start = offset(before, edit.getRange().getStart()), end = offset(before, edit.getRange().getEnd());
            if (end < start) throw new IllegalArgumentException("Invalid edit range");
            sorted.add(new Replacement(start, end, edit.getNewText().replace("\r\n", "\n").replace('\r','\n')));
        }
        // Reverse range order. Equal insertion positions retain the server's ordering in the final result.
        Collections.reverse(sorted);
        sorted.sort(Comparator.comparingInt(Replacement::start).thenComparingInt(Replacement::end).reversed());
        int limit = before.length();
        var result = new StringBuilder(before);
        for (var edit : sorted) {
            if (edit.end() > limit) throw new IllegalArgumentException("Overlapping refactoring edits");
            result.replace(edit.start(), edit.end(), edit.text());
            limit = edit.start();
        }
        return result.toString();
    }

    static int offset(String text, Position position) {
        if (position == null || position.getLine() < 0 || position.getCharacter() < 0)
            throw new IllegalArgumentException("Invalid edit position");
        int start = 0;
        for (int line = 0; line < position.getLine(); line++) {
            int end = text.indexOf('\n', start);
            if (end < 0) throw new IllegalArgumentException("Stale edit position");
            start = end + 1;
        }
        int end = text.indexOf('\n', start);
        if (end < 0) end = text.length();
        if (position.getCharacter() > end - start) throw new IllegalArgumentException("Stale edit position");
        return start + position.getCharacter();
    }

    private static void checkSnapshot(Snapshot snapshot, Path path) throws IOException {
        if (snapshot.tab.readOnly() || !path.equals(snapshot.tab.path) || snapshot.revision != snapshot.tab.revision
                || !snapshot.text.equals(snapshot.tab.area.getText()) || snapshot.tab.externallyModified())
            throw new IOException("File or editor buffer changed; request refactoring again: " + path);
    }

    static void checkCurrent(Plan plan, Editor editor, DocumentTab original) throws IOException {
        Path root = scope(editor, original);
        for (var target : plan.targets()) {
            if (!target.path().equals(checkedPath(root, target.path().toUri().toString(), true)))
                throw new IOException("File path changed since preview: " + target.path());
            var open = editor.documents.values().stream().filter(d -> target.path().equals(d.path)).findFirst();
            if (target.snapshot() != null) {
                if (open.isEmpty() || open.get() != target.snapshot().tab())
                    throw new IOException("Tab was closed since request: " + target.path());
                checkSnapshot(target.snapshot(), target.path());
            } else if (open.isPresent() && (!target.before().equals(open.get().area.getText()) || open.get().externallyModified())
                    || !target.before().equals(readSource(target.path())))
                throw new IOException("File changed since preview: " + target.path());
        }
        for (Move move : plan.moves()) {
            if (!move.to().equals(checkedPath(root, move.to().toUri().toString(), false)))
                throw new IOException("Destination path changed since preview: " + move.to());
            if (Files.exists(move.to(), LinkOption.NOFOLLOW_LINKS))
                throw new IOException("Destination already exists: " + move.to());
        }
    }

    static boolean preview(Editor editor, Path scope, Plan plan, String title) {
        var files = new JList<String>(plan.targets().stream().map(t ->
                scope.relativize(t.path()).toString() + " (" + t.count() + " edits)"
                + plan.moves().stream().filter(m -> m.from().equals(t.path()))
                    .map(m -> " → " + scope.relativize(m.to())).findFirst().orElse("")).toArray(String[]::new));
        files.setName("refactoringFiles");
        files.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        var before = textArea("refactoringBefore");
        var after = textArea("refactoringAfter");
        var compare = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, column("Before", before), column("After", after));
        compare.setResizeWeight(0.5);
        var panel = new JPanel(new BorderLayout(8, 8));
        panel.setName("refactoringPreview");
        String notice = plan.targets().size() + " files · " + plan.edits() + " text edits"
                + (plan.moves().isEmpty() ? "" : " · " + plan.moves().size() + " file renames on disk")
                + ". Text edits stay unsaved until you save the tabs.";
        panel.add(new JLabel(notice), BorderLayout.NORTH);
        var split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, new JScrollPane(files), compare);
        split.setResizeWeight(0.25);
        panel.add(split, BorderLayout.CENTER);
        panel.setPreferredSize(new Dimension(px(850), px(420)));
        files.addListSelectionListener(event -> {
            int selected = files.getSelectedIndex();
            if (selected < 0) return;
            Target target = plan.targets().get(selected);
            before.setText(target.before()); after.setText(target.after());
            int first = 0;
            while (first < Math.min(target.before().length(), target.after().length())
                    && target.before().charAt(first) == target.after().charAt(first)) first++;
            before.setCaretPosition(Math.min(first, before.getDocument().getLength()));
            after.setCaretPosition(Math.min(first, after.getDocument().getLength()));
        });
        files.setSelectedIndex(0);
        editor.config.theme.paintToolPanel(panel);
        return JOptionPane.showOptionDialog(editor, panel, title, JOptionPane.OK_CANCEL_OPTION,
                JOptionPane.PLAIN_MESSAGE, null, new Object[]{"Apply", "Cancel"}, "Cancel") == 0;
    }

    private static JTextArea textArea(String name) {
        var area = new JTextArea();
        area.setName(name);
        area.setEditable(false);
        area.setFont(new Font(Font.MONOSPACED, Font.PLAIN, px(13)));
        return area;
    }

    private static JPanel column(String label, JTextArea area) {
        var panel = new JPanel(new BorderLayout());
        panel.add(new JLabel(label), BorderLayout.NORTH);
        panel.add(new JScrollPane(area), BorderLayout.CENTER);
        return panel;
    }

    static void apply(Editor editor, Plan plan, DocumentTab original) throws IOException {
        checkCurrent(plan, editor, original);
        var tabs = new LinkedHashMap<Target, DocumentTab>();
        for (Target target : plan.targets()) {
            editor.open(target.path());
            DocumentTab doc = editor.current();
            if (doc == null || !target.path().equals(doc.path) || doc.readOnly()
                    || !target.before().equals(doc.area.getText()))
                throw new IOException("Unable to open matching edit buffer: " + target.path());
            tabs.put(target, doc);
        }
        checkCurrent(plan, editor, original);
        // No content edits are made until all non-overwriting file moves succeed.
        var moved = new ArrayList<Move>();
        try {
            for (Move move : plan.moves()) {
                Files.move(move.from(), move.to());
                moved.add(move);
            }
        } catch (IOException failure) {
            Collections.reverse(moved);
            for (Move move : moved)
                try { Files.move(move.to(), move.from()); }
                catch (IOException rollback) { failure.addSuppressed(rollback); }
            throw failure;
        }
        for (Move move : moved) {
            editor.relocateTabs(move.from(), move.to());
            editor.explorer.refresh(move.from(), move.to());
        }
        tabs.forEach((target, doc) -> {
            if (target.before().equals(target.after())) return;
            doc.area.beginAtomicEdit();
            try { doc.area.replaceRange(target.after(), 0, doc.area.getDocument().getLength()); }
            finally { doc.area.endAtomicEdit(); }
        });
        if (editor.documents.containsValue(original)) editor.select(original);
        editor.status.setText(plan.edits() + " edits applied in " + plan.targets().size() + " files. Save modified tabs.");
    }
}
