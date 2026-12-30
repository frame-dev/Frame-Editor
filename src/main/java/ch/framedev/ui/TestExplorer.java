package ch.framedev.ui;

import static ch.framedev.ui.TestDiscovery.*;
import ch.framedev.config.Platform;
import ch.framedev.config.JdkHomes;
import javax.swing.*;
import javax.swing.tree.*;
import java.awt.*;
import java.awt.event.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

/** Themed Test Explorer panel with asynchronous discovery, running and cancellation. */
final class TestExplorer {
    private final Editor e;
    private final JPanel panel = new JPanel(new BorderLayout(8, 6));
    private final JTextArea log = new JTextArea();
    private final JLabel status = new JLabel("Open a project to discover tests.");
    private final DefaultMutableTreeNode rootNode = new DefaultMutableTreeNode("Tests");
    private final DefaultTreeModel model = new DefaultTreeModel(rootNode);
    private final JTree tree = new JTree(model);
    private final JButton refresh, run, runAll, stop, source;
    private final Map<Case, Result> results = new HashMap<>();
    private Path root;
    private List<Case> discovered = List.of();
    private long generation;
    private volatile Process active;
    private volatile boolean running;
    private volatile boolean cancel;
    private boolean scanning;

    TestExplorer(Editor editor) {
        e = editor;
        panel.setName("testExplorer");
        tree.setName("testExplorerTree");
        status.setName("testExplorerStatus");
        log.setName("testExplorerOutput");
        refresh = ProjectTools.button("Refresh", this::refresh);
        run = ProjectTools.button("Run selected", () -> start(selected()));
        runAll = ProjectTools.button("Run all", () -> start(discovered));
        stop = ProjectTools.button("Stop", this::stop);
        source = ProjectTools.button("Open source", this::openSource);
        tree.setRootVisible(false);
        tree.setShowsRootHandles(true);
        tree.getSelectionModel().setSelectionMode(TreeSelectionModel.DISCONTIGUOUS_TREE_SELECTION);
        tree.setCellRenderer(new DefaultTreeCellRenderer() {
            @Override public Component getTreeCellRendererComponent(JTree t, Object value, boolean selected,
                    boolean expanded, boolean leaf, int row, boolean focus) {
                super.getTreeCellRendererComponent(t, value, selected, expanded, leaf, row, focus);
                putClientProperty("html.disable", true);
                if (value instanceof DefaultMutableTreeNode node && node.getUserObject() instanceof Case c) {
                    Result result = results.getOrDefault(c, new Result(State.READY, ""));
                    setText(c.method() + "  [" + result.state().name().toLowerCase(Locale.ROOT) + "]");
                    setToolTipText(c.file() + ":" + c.line() + (result.detail().isBlank() ? "" : " | " + result.detail()));
                    if (!selected) {
                        Color color = switch (result.state()) {
                            case PASSED -> UIManager.getColor("Actions.Green");
                            case FAILED -> UIManager.getColor("Actions.Red");
                            case RUNNING -> Glyph.accent();
                            default -> null;
                        };
                        if (color != null) setForeground(color);
                    }
                } else setToolTipText(null);
                return this;
            }
        });
        ToolTipManager.sharedInstance().registerComponent(tree);
        tree.addTreeSelectionListener(event -> buttons());
        tree.addMouseListener(new MouseAdapter() {
            @Override public void mouseClicked(MouseEvent event) {
                if (event.getClickCount() == 2 && SwingUtilities.isLeftMouseButton(event)) openSource();
            }
        });
        tree.getInputMap().put(KeyStroke.getKeyStroke("ENTER"), "openTestSource");
        tree.getActionMap().put("openTestSource", new AbstractAction() {
            @Override public void actionPerformed(ActionEvent event) { openSource(); }
        });
        log.setEditable(false);
        log.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        var controls = new JPanel(new FlowLayout(FlowLayout.LEFT, 5, 0));
        controls.add(Workspace.label("TESTS", 11, Font.BOLD));
        for (var b : List.of(refresh, run, runAll, stop, source)) {
            b.putClientProperty("JButton.buttonType", "toolBarButton");
            controls.add(b);
        }
        var split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, new JScrollPane(tree), new JScrollPane(log));
        split.setResizeWeight(.34);
        split.setContinuousLayout(true);
        split.setDividerLocation(310);
        panel.setBorder(BorderFactory.createEmptyBorder(7, 10, 6, 10));
        panel.add(controls, BorderLayout.NORTH);
        panel.add(split);
        panel.add(status, BorderLayout.SOUTH);
        buttons();
    }

    void register() { e.actions.register("testExplorer", "Test Explorer", this::show); }

    void show() {
        e.terminals.panel("Tests", panel);
        if (!Objects.equals(root, projectRoot()) || discovered.isEmpty()) refresh();
    }

    boolean hasActiveRun() { return running; }

    void close() {
        generation++;
        scanning = false;
        cancel = true;
        stop();
        root = null;
        discovered = List.of();
        rootNode.removeAllChildren();
        model.reload();
        results.clear();
        status.setText("Open a project to discover tests.");
        buttons();
    }

    private Path projectRoot() {
        Path p = e.projectDirectory();
        return p == null ? null : p.toAbsolutePath().normalize();
    }

    private void refresh() {
        if (running || scanning) return;
        Path directory = projectRoot();
        if (directory == null || !Files.isDirectory(directory)) {
            status.setText("Open a project folder first.");
            return;
        }
        root = directory;
        Path scanRoot = root;
        long id = ++generation;
        scanning = true;
        status.setText("Discovering JUnit and pytest tests...");
        buttons();
        Thread.startVirtualThread(() -> {
            try {
                var found = TestDiscovery.discover(scanRoot);
                SwingUtilities.invokeLater(() -> {
                    if (generation != id) return;
                    discovered = found;
                    results.keySet().retainAll(found);
                    rebuild();
                    scanning = false;
                    status.setText(found.size() + " tests discovered" +
                            (found.isEmpty() ? " | supported: Maven/Gradle JUnit and pytest" : ""));
                    buttons();
                });
            } catch (Exception ex) {
                SwingUtilities.invokeLater(() -> {
                    if (generation != id) return;
                    scanning = false;
                    status.setText("Discovery failed: " + ex.getMessage());
                    buttons();
                });
            }
        });
    }

    private void rebuild() {
        rootNode.removeAllChildren();
        var groups = new LinkedHashMap<Group, DefaultMutableTreeNode>();
        var classes = new HashMap<DefaultMutableTreeNode, Map<String, DefaultMutableTreeNode>>();
        for (Case c : discovered) {
            Group group = new Group(c.kind(), c.module());
            var groupNode = groups.computeIfAbsent(group, key -> {
                String label = c.kind() + " | " + (root.equals(c.module()) ? root.getFileName() : root.relativize(c.module()));
                var node = new DefaultMutableTreeNode(label);
                rootNode.add(node);
                return node;
            });
            var owners = classes.computeIfAbsent(groupNode, ignored -> new LinkedHashMap<>());
            var owner = owners.computeIfAbsent(c.owner(), key -> {
                var node = new DefaultMutableTreeNode(key);
                groupNode.add(node);
                return node;
            });
            owner.add(new DefaultMutableTreeNode(c, false));
        }
        model.reload();
        for (int row = 0; row < tree.getRowCount(); row++) {
            TreePath path = tree.getPathForRow(row);
            if (path != null && path.getPathCount() <= 2) tree.expandRow(row);
        }
    }

    private List<Case> selected() {
        var cases = new LinkedHashSet<Case>();
        TreePath[] selection = tree.getSelectionPaths();
        if (selection != null) for (TreePath path : selection) {
            var node = (DefaultMutableTreeNode) path.getLastPathComponent();
            var children = node.depthFirstEnumeration();
            while (children.hasMoreElements())
                if (((DefaultMutableTreeNode) children.nextElement()).getUserObject() instanceof Case c) cases.add(c);
        }
        return List.copyOf(cases);
    }

    private void buttons() {
        refresh.setEnabled(!running && !scanning);
        runAll.setEnabled(!running && !scanning && !discovered.isEmpty());
        run.setEnabled(!running && !scanning && !selected().isEmpty());
        stop.setEnabled(running && !cancel);
        source.setEnabled(selected().size() == 1);
    }

    private void openSource() {
        var cases = selected();
        if (cases.size() != 1) return;
        Case c = cases.getFirst();
        e.open(c.file());
        var tab = e.current();
        if (tab == null || !Objects.equals(tab.path, c.file().toAbsolutePath().normalize())) return;
        try { tab.area.setCaretPosition(tab.area.getLineStartOffset(Math.max(0, c.line() - 1))); }
        catch (javax.swing.text.BadLocationException ignored) {}
        tab.area.requestFocusInWindow();
    }

    private void start(List<Case> tests) {
        if (running || scanning || tests.isEmpty()) return;
        if (!Objects.equals(root, projectRoot())) { refresh(); return; }
        // Test methods execute files from disk, not unsaved editor buffers.
        var dirty = e.documents.values().stream().filter(d -> d.dirty && d.path != null &&
                d.path.toAbsolutePath().normalize().startsWith(root)).toList();
        if (!dirty.isEmpty()) {
            if (JOptionPane.showConfirmDialog(e, "Save modified project files before running tests?",
                    "Test Explorer", JOptionPane.YES_NO_OPTION) != JOptionPane.YES_OPTION) return;
            for (var d : dirty) if (!e.save(d, false)) return;
        }
        Path runRoot = root;
        long id = ++generation;
        running = true;
        cancel = false;
        log.setText("");
        for (Case c : tests) results.put(c, new Result(State.RUNNING, ""));
        tree.repaint();
        status.setText("Running " + tests.size() + " selected tests...");
        e.projectStatus("Running tests", false);
        buttons();
        Thread.startVirtualThread(() -> {
            var outcome = new LinkedHashMap<Case, Result>();
            Path reportDir = null;
            try {
                reportDir = Files.createTempDirectory("frame-tests-");
                for (Invocation invocation : TestDiscovery.plan(runRoot, tests, reportDir)) {
                    if (cancel) break;
                    Map<Case, Result> group;
                    try { group = execute(invocation, id); }
                    catch (Exception ex) {
                        append(id, "\nCould not run tests: " + ex.getMessage() + "\n");
                        group = new LinkedHashMap<>();
                        for (Case c : invocation.tests()) group.put(c, new Result(State.FAILED,
                                Objects.toString(ex.getMessage(), ex.toString())));
                    }
                    outcome.putAll(group);
                    Map<Case, Result> progress = Map.copyOf(group);
                    SwingUtilities.invokeLater(() -> {
                        if (generation != id) return;
                        results.putAll(progress);
                        tree.repaint();
                    });
                }
            } catch (IOException ex) {
                append(id, "\n" + ex.getMessage() + "\n");
            } finally {
                if (reportDir != null) {
                    try (var files = Files.list(reportDir)) {
                        for (Path file : files.toList()) if (Files.isRegularFile(file)) Files.deleteIfExists(file);
                    } catch (IOException ignored) {}
                    try { Files.deleteIfExists(reportDir); } catch (IOException ignored) {}
                }
                for (Case c : tests) outcome.putIfAbsent(c, new Result(cancel ? State.CANCELLED : State.UNREPORTED,
                        cancel ? "Cancelled" : "No test result"));
                SwingUtilities.invokeLater(() -> {
                    running = false;
                    if (generation == id) {
                        results.putAll(outcome);
                        tree.repaint();
                        String summary = summarize(outcome.values());
                        status.setText(summary);
                        e.projectStatus(summary, true);
                    }
                    buttons();
                });
            }
        });
    }

    private static String summarize(Collection<Result> results) {
        var counts = results.stream().collect(Collectors.groupingBy(Result::state, Collectors.counting()));
        return counts.getOrDefault(State.PASSED, 0L) + " passed | " + counts.getOrDefault(State.FAILED, 0L)
                + " failed | " + counts.getOrDefault(State.SKIPPED, 0L) + " skipped | "
                + counts.getOrDefault(State.UNREPORTED, 0L) + " unreported | "
                + counts.getOrDefault(State.CANCELLED, 0L) + " cancelled";
    }

    private Map<Case, Result> execute(Invocation invocation, long id) throws Exception {
        var before = TestReports.snapshot(invocation);
        append(id, "\n" + invocation.group().module() + "\n> " + String.join(" ", invocation.arguments()) + "\n");
        var args = new ArrayList<>(invocation.arguments());
        Path java = invocation.group().kind() == Kind.GRADLE
                ? JdkHomes.choose(8, JdkHomes.gradleMaxJava(invocation.buildRoot()), "FRAME_GRADLE_JAVA_HOME") : null;
        if (java != null && args.getFirst().equals("java")) args.set(0, JdkHomes.javaExecutable(java).toString());
        var builder = Platform.process(args).directory(invocation.group().module().toFile()).redirectErrorStream(true);
        if (java != null) builder.environment().put("JAVA_HOME", java.toString());
        else if (invocation.group().kind() == Kind.MAVEN && Platform.environment("JAVA_HOME") == null)
            builder.environment().put("JAVA_HOME", System.getProperty("java.home"));
        Process process = builder.start();
        active = process;
        if (cancel) terminate(process);
        try (var reader = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            var batch = new StringBuilder();
            long last = System.nanoTime();
            while ((line = reader.readLine()) != null) {
                batch.append(line).append('\n');
                if (batch.length() > 4096 || System.nanoTime() - last > 100_000_000L) {
                    append(id, batch.toString()); batch.setLength(0); last = System.nanoTime();
                }
            }
            if (!batch.isEmpty()) append(id, batch.toString());
            int exit = process.waitFor();
            if (cancel) return invocation.tests().stream().collect(Collectors.toMap(c -> c,
                    c -> new Result(State.CANCELLED, "Cancelled")));
            append(id, "Process exited " + exit + "\n");
            var after = TestReports.snapshot(invocation);
            var changed = after.entrySet().stream().filter(entry -> !Objects.equals(before.get(entry.getKey()), entry.getValue()))
                    .map(Map.Entry::getKey).toList();
            return TestReports.parseReports(invocation.tests(), changed, exit);
        } finally {
            if (process.isAlive()) terminate(process);
            active = null;
        }
    }

    private void append(long id, String text) {
        SwingUtilities.invokeLater(() -> {
            if (generation != id) return;
            log.append(text);
            if (log.getDocument().getLength() > 400_000)
                try { log.getDocument().remove(0, log.getDocument().getLength() - 300_000); }
                catch (javax.swing.text.BadLocationException ignored) {}
            log.setCaretPosition(log.getDocument().getLength());
        });
    }

    private void stop() {
        if (!running) return;
        cancel = true;
        buttons();
        status.setText("Stopping test run...");
        Process process = active;
        if (process != null) Thread.startVirtualThread(() -> terminate(process));
    }

    private static void terminate(Process process) {
        var children = process.descendants().toList();
        for (var child : children.reversed()) child.destroy();
        process.destroy();
        try {
            if (!process.waitFor(2, TimeUnit.SECONDS)) process.destroyForcibly();
            for (var child : children.reversed()) if (child.isAlive()) child.destroyForcibly();
        } catch (InterruptedException ex) { Thread.currentThread().interrupt(); }
    }
}
