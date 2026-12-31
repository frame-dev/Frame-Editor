package ch.framedev.ui;

import static ch.framedev.config.InterfaceScale.px;

import static ch.framedev.ui.TestDiscovery.*;
import ch.framedev.config.Platform;
import ch.framedev.config.JdkHomes;
import ch.framedev.theme.Theme;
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
    private final JPanel panel = new JPanel(new BorderLayout());
    private final JPanel header = new JPanel(new BorderLayout(8, 0));
    private final JLabel title = DockStyle.label("TEST EXPLORER", "testExplorer");
    private final JLabel testTitle = DockStyle.label("TEST CASES", "structure");
    private final JLabel outputTitle = DockStyle.label("RUN OUTPUT", "terminal");
    private final JTextArea log = new JTextArea();
    private final BufferedConsole console = new BufferedConsole(log);
    private final JLabel status = new JLabel("Open a project to discover tests.");
    private final DefaultMutableTreeNode rootNode = new DefaultMutableTreeNode("Tests");
    private final DefaultTreeModel model = new DefaultTreeModel(rootNode);
    private final JTree tree = new JTree(model);
    private final JScrollPane testScroll = new JScrollPane(tree), outputScroll = new JScrollPane(log);
    private final JSplitPane split = new ResponsiveDockSplit(.36, .55);
    private Theme theme;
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
        status.setIconTextGap(px(7));
        log.setName("testExplorerOutput");
        refresh = DockStyle.tool("Refresh", "refresh", false, this::refresh);
        run = DockStyle.tool("Run selected", "run", true, () -> start(selected()));
        runAll = DockStyle.tool("Run all", "run", true, () -> start(discovered));
        runAll.setIcon(new RunAllIcon());
        stop = DockStyle.tool("Stop", "stopRun", false, this::stop);
        source = DockStyle.tool("Open source", "page", false, this::openSource);
        DockStyle.tree(tree);
        tree.getSelectionModel().setSelectionMode(TreeSelectionModel.DISCONTIGUOUS_TREE_SELECTION);
        rootNode.add(new DefaultMutableTreeNode("Discover tests in a project"));
        var rowRenderer = new DockStyle.Row();
        tree.setCellRenderer((t, value, selected, expanded, leaf, row, focus) -> {
            var node = (DefaultMutableTreeNode) value;
            if (node.getUserObject() instanceof Case c) {
                Result result = results.getOrDefault(c, new Result(State.READY, ""));
                String state = switch (result.state()) {
                    case READY -> "Not run";
                    case RUNNING -> "Running";
                    case PASSED -> "Passed";
                    case FAILED -> "Failed";
                    case SKIPPED -> "Skipped";
                    case UNREPORTED -> "Unreported";
                    case CANCELLED -> "Cancelled";
                };
                rowRenderer.detail.setPreferredSize(new Dimension(t.getFontMetrics(t.getFont()).stringWidth("Unreported") + 6, 18));
                return rowRenderer.render(t, c.method(), new ResultIcon(result.state()), state,
                        resultColor(result.state()), selected, false,
                        c.file() + ":" + c.line() + (result.detail().isBlank() ? "" : " | " + result.detail()));
            }
            rowRenderer.detail.setPreferredSize(null);
            String text = Objects.toString(node.getUserObject());
            Icon icon = node.getChildCount() == 0 ? null : new Glyph(node.getLevel() == 1 ? "folder" : "code", 15);
            return rowRenderer.render(t, text, icon, "", null, selected, node.getLevel() == 1, text);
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
        log.setLineWrap(false);
        log.setMargin(new Insets(px(8), px(10), px(8), px(10)));
        console.reset(generation, "Run a test or group to see its output here.");
        log.setFont(new Font(Font.MONOSPACED, Font.PLAIN, px(13)));
        var controls = new JPanel(new FlowLayout(FlowLayout.RIGHT, 2, 0));
        for (var b : List.of(refresh, runAll, run, stop, source)) controls.add(b);
        header.setName("testExplorerHeader");
        header.add(title, BorderLayout.WEST);
        header.add(controls, BorderLayout.EAST);

        var casesPane = section(testTitle, testScroll);
        var outputPane = section(outputTitle, outputScroll);
        casesPane.setMinimumSize(new Dimension(px(90), px(30)));
        outputPane.setMinimumSize(new Dimension(px(90), px(30)));
        split.setName("testExplorerSplit");
        split.setLeftComponent(casesPane);
        split.setRightComponent(outputPane);
        split.setResizeWeight(.34);
        split.setContinuousLayout(true);
        split.setDividerSize(px(4));
        split.setBorder(BorderFactory.createEmptyBorder());
        panel.setMinimumSize(new Dimension(px(0), px(105)));
        panel.add(header, BorderLayout.NORTH);
        panel.add(split);
        panel.add(status, BorderLayout.SOUTH);
        status.addPropertyChangeListener("text", event -> status.setToolTipText(status.getText()));
        panel.addComponentListener(new ComponentAdapter() {
            @Override public void componentResized(ComponentEvent event) { adaptToolbar(panel.getWidth()); }
        });
        buttons();
    }

    private static JPanel section(JLabel heading, JScrollPane content) {
        var panel = new JPanel(new BorderLayout());
        content.setBorder(BorderFactory.createEmptyBorder());
        panel.add(heading, BorderLayout.NORTH);
        panel.add(content);
        return panel;
    }

    private void adaptToolbar(int width) {
        if (width <= 0) return;
        title.setVisible(width >= 350);
        boolean captions = width >= 480;
        runAll.setText(captions ? "Run all" : "");
        run.setText(captions ? "Run selected" : "");
        header.revalidate();
    }

    void applyTheme(Theme value) {
        var viewport = outputScroll.getViewport();
        Point previous = viewport.getViewPosition();
        var scrollBar = outputScroll.getVerticalScrollBar();
        boolean follow = scrollBar.getValue() + scrollBar.getVisibleAmount() >= scrollBar.getMaximum() - 4;
        theme = value;
        SwingUtilities.updateComponentTreeUI(panel);
        value.paintToolPanel(panel);
        DockStyle.tree(tree);
        split.setDividerSize(px(4));
        split.setBorder(BorderFactory.createEmptyBorder());
        title.setForeground(DockStyle.readable(value.color("accent"), value.color("sidebar")));
        header.setBorder(BorderFactory.createCompoundBorder(DockStyle.divider(0, 0, 1, 0),
                BorderFactory.createEmptyBorder(px(4), px(10), px(4), px(7))));
        for (JLabel label : List.of(testTitle, outputTitle)) {
            label.setForeground(DockStyle.muted(value.color("sidebar")));
            label.setBorder(BorderFactory.createCompoundBorder(DockStyle.divider(0, 0, 1, 0),
                    BorderFactory.createEmptyBorder(px(6), px(9), px(6), px(8))));
        }
        testScroll.setBorder(BorderFactory.createEmptyBorder());
        outputScroll.setBorder(BorderFactory.createEmptyBorder());
        log.setBackground(value.color("background"));
        outputScroll.getViewport().setBackground(value.color("background"));
        log.setForeground(value.color("foreground"));
        log.setCaretColor(value.color("caret"));
        log.setFont(new Font(value.yaml().group("font").str("family"), Font.PLAIN, px(13)));
        status.setForeground(DockStyle.muted(value.color("sidebar")));
        status.setFont(status.getFont().deriveFont(Font.PLAIN, px(11f)));
        status.setBorder(BorderFactory.createCompoundBorder(DockStyle.divider(1, 0, 0, 0),
                BorderFactory.createEmptyBorder(px(5), px(10), px(5), px(10))));
        for (JButton button : List.of(refresh, run, runAll, stop, source)) DockStyle.tool(button);
        tree.repaint();
        SwingUtilities.invokeLater(() -> {
            if (theme != value) return;
            if (follow) scrollBar.setValue(scrollBar.getMaximum());
            else viewport.setViewPosition(previous);
        });
    }

    private Color resultColor(State state) {
        if (theme == null) return DockStyle.color("Label.foreground", Color.GRAY);
        return switch (state) {
            case PASSED -> theme.color("string");
            case FAILED -> theme.color("error");
            case RUNNING -> theme.color("accent");
            case SKIPPED -> theme.color("constant");
            default -> theme.color("comment");
        };
    }

    private final class RunAllIcon implements Icon {
        public int getIconWidth() { return 15; }
        public int getIconHeight() { return 15; }
        public void paintIcon(Component c, Graphics graphics, int x, int y) {
            var g = (Graphics2D) graphics.create();
            g.translate(x, y);
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setColor(c.isEnabled() ? DockStyle.readable(resultColor(State.PASSED), c.getBackground()) : c.getForeground());
            g.fillPolygon(new int[]{1, 8, 1}, new int[]{3, 7, 12}, 3);
            g.fillPolygon(new int[]{7, 14, 7}, new int[]{3, 7, 12}, 3);
            g.dispose();
        }
    }
    /** Shape and text both distinguish states, even for monochrome/colorblind users. */
    private final class ResultIcon implements Icon {
        private final State state;
        ResultIcon(State state) { this.state = state; }
        public int getIconWidth() { return 16; }
        public int getIconHeight() { return 16; }
        public void paintIcon(Component c, Graphics graphics, int x, int y) {
            var g = (Graphics2D) graphics.create();
            g.translate(x, y);
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setStroke(new BasicStroke(1.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g.setColor(DockStyle.readable(resultColor(state), c.getBackground()));
            g.drawOval(2, 2, 12, 12);
            switch (state) {
                case PASSED -> { g.drawLine(5, 8, 7, 10); g.drawLine(7, 10, 11, 6); }
                case FAILED -> { g.drawLine(5, 5, 11, 11); g.drawLine(5, 11, 11, 5); }
                case RUNNING -> g.fillPolygon(new int[] {6, 11, 6}, new int[] {5, 8, 11}, 3);
                case SKIPPED, CANCELLED -> g.drawLine(5, 8, 11, 8);
                case UNREPORTED -> g.fillOval(7, 7, 2, 2);
                case READY -> { }
            }
            g.dispose();
        }
    }
    void register() { e.actions.register("testExplorer", "Test Explorer", this::show); }

    void show() {
        e.terminals.panel("Tests", panel);
        applyTheme(e.config.theme);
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
        rootNode.add(new DefaultMutableTreeNode("Discover tests in a project"));
        model.reload();
        results.clear();
        console.reset(generation, "Run a test or group to see its output here.");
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
        if (rootNode.getChildCount() == 0) rootNode.add(new DefaultMutableTreeNode("No tests found"));
        model.reload();
        for (int row = 0; row < tree.getRowCount(); row++) {
            TreePath path = tree.getPathForRow(row);
            if (path != null && path.getPathCount() <= (discovered.size() <= 100 ? 3 : 2)) tree.expandRow(row);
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
        State state = running || scanning ? State.RUNNING
                : results.values().stream().anyMatch(r -> r.state() == State.FAILED) ? State.FAILED
                : !results.isEmpty() && results.values().stream().allMatch(r -> r.state() == State.PASSED) ? State.PASSED : State.READY;
        status.setIcon(new ResultIcon(state));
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
        console.reset(id, "");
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

    private void append(long id, String text) { console.append(id, text); }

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
