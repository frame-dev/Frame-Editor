package ch.framedev.ui;

import static ch.framedev.config.InterfaceScale.px;

import static ch.framedev.ui.TestDiscovery.*;
import ch.framedev.config.Platform;
import ch.framedev.config.JdkHomes;
import ch.framedev.editor.WorkspaceChanges;
import java.util.concurrent.atomic.AtomicBoolean;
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
    private final JTextArea detail = new JTextArea();
    private final JTextField filter = new JTextField();
    private final JComboBox<String> stateFilter = new JComboBox<>(new String[]{"All states","Failed / errors","Passed","Not run","Skipped","Unreported","Cancelled","Stale"});
    private final JTabbedPane outputTabs = new JTabbedPane();
    private final JProgressBar progress = new JProgressBar();
    private final JTextField outputSearch = new JTextField();
    private final javax.swing.Timer filterDelay = new javax.swing.Timer(150, event -> rebuild());
    private final BufferedConsole console = new BufferedConsole(log);
    private final JLabel status = new JLabel("Open a project to discover tests.");
    private final DefaultMutableTreeNode rootNode = new DefaultMutableTreeNode("Tests");
    private final DefaultTreeModel model = new DefaultTreeModel(rootNode);
    private final JTree tree = new JTree(model);
    private final JScrollPane testScroll = new JScrollPane(tree), outputScroll = new JScrollPane(log);
    private final JSplitPane split = new ResponsiveDockSplit(.36, .55);
    private Theme theme;
    private final JButton refresh, run, runAll, runFailed, rerunLast, stop, source;
    private List<Case> lastRun = List.of();
    private boolean discoveryFailed;
    String diagnosticState(){
        long failures=results.values().stream().filter(result->result.state()==State.FAILED||result.state()==State.ERROR).count();
        if(running)return "Running; "+failures+" failed/error results";
        if(discoveryFailed)return "Discovery failed; refresh in Test Explorer";
        return discovered.size()+" discovered; "+failures+" failed/error results";
    }
    private final Map<Case, Result> results = new HashMap<>();
    private Path root;
    private List<Case> discovered = List.of();
    private long generation;
    private volatile boolean running;
    private volatile RunJob activeRun;
    private static final class RunJob {
        final long generation;
        final long started = System.nanoTime();
        volatile boolean cancelled;
        volatile boolean sourceChanged;
        volatile Process process;
        volatile OwnedProcessTree tree;
        volatile boolean stopIncomplete;
        RunJob(long generation) { this.generation=generation; }
    }
    private boolean scanning;
    private WatchLease observation;
    private boolean watchIncomplete;
    private static final class WatchLease {
        final Path root;
        final AtomicBoolean queued=new AtomicBoolean();
        volatile boolean closed,uncertain;
        WorkspaceChanges subscription;
        WatchLease(Path root){this.root=root;}
    }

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
        runAll.setToolTipText("Run all discovered tests (including hidden tests)");
        runFailed = DockStyle.tool("Rerun failed / errors", "refresh", false, () -> start(failed()));
        runFailed.setName("testExplorerRunFailed");
        rerunLast = DockStyle.tool("Rerun last selection", "run", false, () -> start(lastRun.stream().filter(discovered::contains).toList()));
        rerunLast.setName("testExplorerRerunLast");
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
                String state = stateLabel(result.state()) + (result.hasDuration() ? " | " + duration(result.durationMillis()) : "");
                rowRenderer.detail.setPreferredSize(new Dimension(t.getFontMetrics(t.getFont()).stringWidth("Unreported | 12.3 s") + px(6), px(18)));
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
        tree.addTreeSelectionListener(event -> { buttons(); updateDetails(); });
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
        detail.setName("testExplorerDetails");
        detail.setEditable(false);
        detail.setLineWrap(false);
        detail.setMargin(new Insets(px(8), px(10), px(8), px(10)));
        detail.setText("Select a test to inspect its reported outcome.");
        filter.setName("testExplorerFilter");
        filter.putClientProperty("JTextField.placeholderText", "Filter tests by name or path");
        filter.getAccessibleContext().setAccessibleName("Filter tests by name or path");
        stateFilter.setName("testExplorerStateFilter");
        stateFilter.getAccessibleContext().setAccessibleName("Filter tests by result");
        filterDelay.setRepeats(false);
        filter.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
            public void insertUpdate(javax.swing.event.DocumentEvent event) { filterDelay.restart(); }
            public void removeUpdate(javax.swing.event.DocumentEvent event) { filterDelay.restart(); }
            public void changedUpdate(javax.swing.event.DocumentEvent event) { filterDelay.restart(); }
        });
        stateFilter.addActionListener(event -> { filterDelay.stop(); rebuild(); });
        outputSearch.setName("testExplorerOutputSearch");
        outputSearch.putClientProperty("JTextField.placeholderText", "Find in output / details");
        outputSearch.getAccessibleContext().setAccessibleName("Find in test output or details");
        outputSearch.addActionListener(event -> findOutput());
        installCopyMenu(log);
        installCopyMenu(detail);
        log.setMargin(new Insets(px(8), px(10), px(8), px(10)));
        console.reset(generation, "Run a test or group to see its output here.");
        log.setFont(new Font(Font.MONOSPACED, Font.PLAIN, px(13)));
        var controls = new JPanel(new FlowLayout(FlowLayout.RIGHT, 2, 0));
        for (var b : List.of(refresh, runAll, run, runFailed, rerunLast, stop, source)) controls.add(b);
        header.setName("testExplorerHeader");
        header.add(title, BorderLayout.WEST);
        header.add(controls, BorderLayout.EAST);

        var filterRow = new JPanel(new BorderLayout(px(4),0));
        filterRow.setBorder(BorderFactory.createEmptyBorder(px(4),px(6),px(4),px(6)));
        filterRow.add(filter, BorderLayout.CENTER);
        stateFilter.setPreferredSize(new Dimension(px(112),px(26)));
        filterRow.add(stateFilter, BorderLayout.EAST);
        var casesHeader = new JPanel(new BorderLayout());
        casesHeader.add(testTitle,BorderLayout.NORTH);
        casesHeader.add(filterRow);
        var casesPane = new JPanel(new BorderLayout());
        casesPane.add(casesHeader,BorderLayout.NORTH);
        casesPane.add(testScroll);
        var detailsScroll = new JScrollPane(detail);
        detailsScroll.setBorder(BorderFactory.createEmptyBorder());
        outputTabs.setName("testExplorerOutputTabs");
        outputTabs.addTab("Run output",outputScroll);
        outputTabs.addTab("Details",detailsScroll);
        var outputHeader = new JPanel(new BorderLayout(px(4),0));
        outputHeader.add(outputTitle,BorderLayout.WEST);
        outputHeader.add(outputSearch,BorderLayout.CENTER);
        var findNext = DockStyle.tool("Find next", "search", false, this::findOutput);
        outputHeader.add(findNext,BorderLayout.EAST);
        var outputPane = new JPanel(new BorderLayout());
        outputPane.add(outputHeader,BorderLayout.NORTH);
        outputPane.add(outputTabs);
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
        var footer = new JPanel(new BorderLayout(px(6),0));
        footer.add(status);
        progress.setName("testExplorerProgress");
        progress.setPreferredSize(new Dimension(px(115),px(17)));
        progress.setStringPainted(true);
        progress.setVisible(false);
        footer.add(progress,BorderLayout.EAST);
        panel.add(footer, BorderLayout.SOUTH);
        status.addPropertyChangeListener("text", event -> status.setToolTipText(status.getText()));
        panel.addComponentListener(new ComponentAdapter() {
            @Override public void componentResized(ComponentEvent event) { adaptToolbar(panel.getWidth()); }
        });
        buttons();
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
        detail.setBackground(value.color("background"));
        detail.setForeground(value.color("foreground"));
        detail.setCaretColor(value.color("caret"));
        detail.setFont(log.getFont());
        for (JButton button : List.of(refresh, run, runAll, runFailed, rerunLast, stop, source)) DockStyle.tool(button);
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
            case FAILED, ERROR -> theme.color("error");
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
                case FAILED, ERROR -> { g.drawLine(5, 5, 11, 11); g.drawLine(5, 11, 11, 5); }
                case RUNNING -> g.fillPolygon(new int[] {6, 11, 6}, new int[] {5, 8, 11}, 3);
                case SKIPPED, CANCELLED -> g.drawLine(5, 8, 11, 8);
                case UNREPORTED, STALE -> g.fillOval(7, 7, 2, 2);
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
        filterDelay.stop();
        closeWatch();
        stop();
        root = null;
        discovered = List.of();
        lastRun = List.of();
        discoveryFailed = false;
        progress.setVisible(false);
        detail.setText("Select a test to inspect its reported outcome.");
        rootNode.removeAllChildren();
        rootNode.add(new DefaultMutableTreeNode("Discover tests in a project"));
        model.reload();
        results.clear();
        console.reset(generation, "Run a test or group to see its output here.");
        status.setText("Open a project to discover tests.");
        buttons();
    }

    /** Invalidate visible results after actual project edits/saves/refreshes. EDT only model changes. */
    void sourceChanged(Path path) {
        if(path==null)return;
        if(!SwingUtilities.isEventDispatchThread()){
            SwingUtilities.invokeLater(()->sourceChanged(path));return;
        }
        Path project=root;
        Path absolute=path.toAbsolutePath().normalize();
        if(project==null)return;
        if(!absolute.startsWith(project)){
            try{absolute=absolute.toRealPath();}catch(IOException unavailable){return;}
            if(!absolute.startsWith(project))return;
        }
        for(Path part:project.relativize(absolute))
            if(Set.of("target","build","out",".git","node_modules","__pycache__").contains(part.toString()))return;
        RunJob job=activeRun;
        if(job!=null)job.sourceChanged=true;
        boolean changed=false;
        for(var entry:results.entrySet()){
            Result current=entry.getValue();
            if(current.state()==State.PASSED||current.state()==State.FAILED||current.state()==State.SKIPPED){
                entry.setValue(stale(current));changed=true;
            }
        }
        if(changed){
            rebuild();
            if(!running)status.setText("Project changed; rerun tests to refresh results.");
        }
    }

    private static Result stale(Result prior){
        return new Result(State.STALE,"Previous result: "+stateLabel(prior.state())+"; project changed, run again");
    }
    private static Result ifChanged(Result result,RunJob job){
        return job.sourceChanged&&(result.state()==State.PASSED||result.state()==State.FAILED||result.state()==State.SKIPPED)
                ?stale(result):result;
    }

    private String watchNote(){return watchIncomplete?" | external change monitoring incomplete; refresh before relying on results":"";}

    private void ensureWatch(Path directory){
        if(observation!=null&&observation.root.equals(directory)&&!observation.closed)return;
        closeWatch();
        watchIncomplete=false;
        var lease=new WatchLease(directory);
        observation=lease;
        Thread.startVirtualThread(()->{
            try{
                var subscription=WorkspaceChanges.subscribe(directory,change->externalChange(lease,change));
                synchronized(lease){
                    if(lease.closed)subscription.close();else lease.subscription=subscription;
                }
            }catch(IOException|RuntimeException unavailable){externalChange(lease,new WorkspaceChanges.Change(directory,true));}
        });
    }

    private void closeWatch(){
        var lease=observation;observation=null;watchIncomplete=false;
        if(lease==null)return;
        WorkspaceChanges subscription;
        synchronized(lease){lease.closed=true;subscription=lease.subscription;lease.subscription=null;}
        if(subscription!=null)Thread.startVirtualThread(subscription::close);
    }

    private void externalChange(WatchLease lease,WorkspaceChanges.Change change){
        if(lease.closed)return;
        if(change.uncertain())lease.uncertain=true;
        else if(!relevantExternal(lease.root,change.path()))return;
        // One EDT notification per burst, not one per file or per LSP session.
        if(!lease.queued.compareAndSet(false,true))return;
        SwingUtilities.invokeLater(()->{
            lease.queued.set(false);
            if(lease.closed||observation!=lease||!Objects.equals(root,lease.root))return;
            boolean newlyIncomplete=lease.uncertain&&!watchIncomplete;
            watchIncomplete|=lease.uncertain;
            sourceChanged(lease.root);
            if(newlyIncomplete&&!running&&!scanning)
                status.setText("External change monitoring incomplete; refresh test results after changes.");
        });
    }

    static boolean relevantExternal(Path root,Path path){
        Path absolute=path.toAbsolutePath().normalize();
        if(!absolute.startsWith(root))return false;
        Path relative=root.relativize(absolute);
        if(relative.toString().isEmpty())return true;
        for(Path part:relative){
            String name=part.toString().toLowerCase(Locale.ROOT);
            if(Set.of("target","build","out","dist","vendor","node_modules","__pycache__",".git",".gradle",".venv",".idea",".cache",".framedev").contains(name))return false;
        }
        String name=absolute.getFileName().toString().toLowerCase(Locale.ROOT);
        if(name.startsWith("test-")&&name.endsWith(".xml")||name.endsWith(".class")||name.endsWith(".log")||name.endsWith(".tmp"))return false;
        String unix=relative.toString().replace('\\','/').toLowerCase(Locale.ROOT);
        if(unix.matches("(^|.*/)(src/(main|test)/(resources|java|kotlin|scala|groovy)|tests|test|spec)/.*"))return true;
        if(Set.of("makefile","cmakelists.txt","pom.xml","gradle.properties","settings.gradle","settings.gradle.kts",
                "build.gradle","build.gradle.kts","pyproject.toml","pytest.ini","tox.ini","setup.cfg","setup.py",
                "package.json","package-lock.json","composer.json","composer.lock","cargo.toml","cargo.lock","go.mod","go.sum").contains(name)
                ||name.startsWith("requirements")&&name.endsWith(".txt"))return true;
        int dot=name.lastIndexOf('.');
        return dot>=0&&Set.of("java","kt","kts","groovy","scala","py","js","jsx","ts","tsx","cs","csproj",
                "cpp","c","cc","cxx","h","hpp","rs","go","swift","php","rb","lua","xml","json","yaml","yml","toml",
                "ini","cfg","properties","gradle","feature").contains(name.substring(dot+1));
    }

    private Path projectRoot() {
        Path p = e.selectedProjectDirectory();
        if(p==null)return null;
        try{return p.toRealPath();}catch(IOException unavailable){return p.toAbsolutePath().normalize();}
    }

    private void refresh() {
        if (running || scanning) return;
        Path directory = projectRoot();
        if (directory == null || !Files.isDirectory(directory)) {
            status.setText("Open a project folder first.");
            return;
        }
        boolean sameProject=Objects.equals(root,directory);
        Map<Case,Result> previous=sameProject?Map.copyOf(results):Map.of();
        if(!sameProject){lastRun=List.of();console.reset(generation+1,"Run a test or group to see its output here.");}
        root = directory;
        ensureWatch(directory);
        discovered=List.of();
        results.clear();
        discoveryFailed=false;
        Path scanRoot = root;
        long id = ++generation;
        scanning = true;
        rebuild();
        status.setText("Discovering JUnit and pytest tests...");
        buttons();
        Thread.startVirtualThread(() -> {
            try {
                var found = TestDiscovery.discover(scanRoot);
                SwingUtilities.invokeLater(() -> {
                    if (generation != id) return;
                    discovered = found;
                    // Discovery is a new source snapshot. Prior results are historical,
                    // never proof that an unchanged-looking selector still passes.
                    for(Case c:found)if(previous.containsKey(c))
                        results.put(c,new Result(State.STALE,"Previous result: "+stateLabel(previous.get(c).state())+"; run again"));
                    scanning = false;
                    rebuild();
                    status.setText(found.size() + " tests discovered" +
                            (found.isEmpty() ? " | supported: Maven/Gradle JUnit and pytest" : "")+watchNote());
                    buttons();
                });
            } catch (Exception ex) {
                SwingUtilities.invokeLater(() -> {
                    if (generation != id) return;
                    scanning = false;
                    discoveryFailed=true;
                    discovered=List.of();
                    results.clear();
                    rebuild();
                    status.setText("Discovery failed: " + Objects.toString(ex.getMessage(),ex.getClass().getSimpleName()));
                    buttons();
                });
            }
        });
    }

    private void rebuild() {
        var prior = Set.copyOf(selected());
        rootNode.removeAllChildren();
        var selectedPaths=new ArrayList<TreePath>();
        int visible=0;
        var groups = new LinkedHashMap<Group, DefaultMutableTreeNode>();
        var classes = new HashMap<DefaultMutableTreeNode, Map<String, DefaultMutableTreeNode>>();
        for (Case c : discovered) {
            if(!matchesFilter(c))continue;
            visible++;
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
            var child=new DefaultMutableTreeNode(c,false);
            owner.add(child);
            if(prior.contains(c))selectedPaths.add(new TreePath(child.getPath()));
        }
        if (rootNode.getChildCount() == 0) rootNode.add(new DefaultMutableTreeNode(scanning ? "Discovering tests..." :
                discoveryFailed ? "Discovery failed; refresh to retry" : discovered.isEmpty() ? "No tests found" : "No matching tests"));
        testTitle.setText(visible==discovered.size()?"TEST CASES":"TEST CASES  "+visible+"/"+discovered.size());
        model.reload();
        for (int row = 0; row < tree.getRowCount(); row++) {
            TreePath path = tree.getPathForRow(row);
            if (path != null && path.getPathCount() <= (visible <= 100 ? 3 : 2)) tree.expandRow(row);
        }
        if(!selectedPaths.isEmpty())tree.setSelectionPaths(selectedPaths.toArray(TreePath[]::new));
        buttons();
        updateDetails();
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
        runFailed.setEnabled(!running && !scanning && !failed().isEmpty());
        rerunLast.setEnabled(!running && !scanning && lastRun.stream().anyMatch(discovered::contains));
        stop.setEnabled(running && activeRun != null && !activeRun.cancelled);
        source.setEnabled(selected().size() == 1);
        State state = running || scanning ? State.RUNNING
                : results.values().stream().anyMatch(r -> r.state() == State.FAILED || r.state() == State.ERROR) ? State.FAILED
                : !discovered.isEmpty() && results.size()==discovered.size() && results.values().stream().allMatch(r -> r.state() == State.PASSED) ? State.PASSED : State.READY;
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
        var job=new RunJob(id);
        activeRun=job;
        lastRun=List.copyOf(tests);
        progress.setMinimum(0);
        progress.setMaximum(tests.size());
        progress.setValue(0);
        progress.setString("0/"+tests.size());
        progress.setVisible(true);
        outputTabs.setSelectedIndex(0);
        console.reset(id, "");
        for (Case c : tests) results.put(c, new Result(State.RUNNING, ""));
        rebuild();
        status.setText("Running 0/" + tests.size() + " selected tests...");
        e.projectStatus("Running tests", false);
        buttons();
        Thread.startVirtualThread(() -> {
            var outcome = new LinkedHashMap<Case, Result>();
            Path reportDir = null;
            try {
                reportDir = Files.createTempDirectory("frame-tests-");
                for (Invocation invocation : TestDiscovery.plan(runRoot, tests, reportDir)) {
                    if (job.cancelled) break;
                    Map<Case, Result> group;
                    try { group = execute(invocation, job); }
                    catch (Exception ex) {
                        append(id, "\nCould not run tests: " + ex.getMessage() + "\n");
                        group = new LinkedHashMap<>();
                        for (Case c : invocation.tests()) group.put(c, new Result(job.cancelled ? State.CANCELLED : State.ERROR,
                                Objects.toString(ex.getMessage(), ex.getClass().getSimpleName())));
                    }
                    outcome.putAll(group);
                    Map<Case, Result> batchResults = Map.copyOf(group);
                    int completed=outcome.size();
                    SwingUtilities.invokeLater(() -> {
                        if (generation != id || activeRun != job) return;
                        batchResults.forEach((c,r)->results.put(c,ifChanged(r,job)));
                        progress.setValue(completed);
                        progress.setString(completed+"/"+tests.size());
                        if(!job.cancelled)status.setText("Running "+completed+"/"+tests.size()+" selected tests...");
                        rebuild();
                    });
                }
            } catch (IOException ex) {
                append(id, "\n" + ex.getMessage() + "\n");
            } finally {
                if (reportDir != null) {
                    // Only delete this run's independently created temporary report root.
                    try (var files = Files.walk(reportDir)) {
                        for(Path file:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(file);
                    } catch (IOException ignored) {}
                }
                for (Case c : tests) outcome.putIfAbsent(c, new Result(job.cancelled ? State.CANCELLED : State.UNREPORTED,
                        job.cancelled ? "Cancelled" : "No test result"));
                SwingUtilities.invokeLater(() -> {
                    if(activeRun!=job)return;
                    activeRun=null;
                    running = false;
                    progress.setVisible(false);
                    if (generation == id) {
                        outcome.replaceAll((c,r)->ifChanged(r,job));
                        results.putAll(outcome);
                        rebuild();
                        String summary = summarize(outcome.values())+" | "+duration(TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-job.started))+watchNote()
                                +(job.stopIncomplete?" | owned process stop incomplete":"");
                        status.setText(summary);
                        e.projectStatus(summary, true);
                    }
                    buttons();
                    if(generation!=id&&panel.isShowing()&&projectRoot()!=null)refresh();
                });
            }
        });
    }

    private static String summarize(Collection<Result> results) {
        var counts = results.stream().collect(Collectors.groupingBy(Result::state, Collectors.counting()));
        return counts.getOrDefault(State.PASSED, 0L) + " passed | " + counts.getOrDefault(State.FAILED, 0L)
                + " failed | " + counts.getOrDefault(State.SKIPPED, 0L) + " skipped | "
                + counts.getOrDefault(State.UNREPORTED, 0L) + " unreported | "
                + counts.getOrDefault(State.CANCELLED, 0L) + " cancelled | "
                + counts.getOrDefault(State.ERROR, 0L) + " runner errors | "
                + counts.getOrDefault(State.STALE, 0L) + " stale";
    }

    /** Maven may return 1 even when its Surefire JVM died with a native signal.
     * This is only an actionable hint: reports/exit status remain authoritative. */
    static boolean possibleMavenJvmAbort(String line){
        if(line==null)return false;
        return line.contains("A fatal error has been detected by the Java Runtime Environment")
                ||line.matches("(?is).*Process exit code:\\s*(134|139)\\b.*")
                ||line.matches("(?is).*#\\s+SIGSEGV\\s+\\(0x[0-9a-f]+\\).*");
    }
    private Map<Case, Result> execute(Invocation invocation, RunJob job) throws Exception {
        long id=job.generation;
        var before = TestReports.snapshot(invocation);
        append(id, "\n" + invocation.group().module() + "\n> " + String.join(" ", invocation.arguments()) + "\n");
        var args = new ArrayList<>(invocation.arguments());
        Path java = invocation.group().kind() == Kind.GRADLE
                ? JdkHomes.choose(8, JdkHomes.gradleMaxJava(invocation.buildRoot()), "FRAME_GRADLE_JAVA_HOME")
                : invocation.group().kind()==Kind.MAVEN?JdkHomes.mavenJavaHome():null;
        if (java != null && args.getFirst().equals("java")) args.set(0, JdkHomes.javaExecutable(java).toString());
        var builder = Platform.process(args).directory(invocation.group().module().toFile()).redirectErrorStream(true);
        if (java != null) {
            builder.environment().put("JAVA_HOME", java.toString());
            if(invocation.group().kind()==Kind.MAVEN)append(id,"Maven Java runtime: "+JdkHomes.runtimeDescription(java)+"\n");
        }
        Process process = builder.start();
        var tree=new OwnedProcessTree(process);
        job.tree=tree;
        job.process = process;
        if (job.cancelled) stopTree(job,tree);
        try (var reader = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            var batch = new StringBuilder();
            long last = System.nanoTime();
            boolean jvmAbort=false;
            while ((line = reader.readLine()) != null) {
                if(invocation.group().kind()==Kind.MAVEN&&possibleMavenJvmAbort(line))jvmAbort=true;
                batch.append(line).append('\n');
                if (batch.length() > 4096 || System.nanoTime() - last > 100_000_000L) {
                    append(id, batch.toString()); batch.setLength(0); last = System.nanoTime();
                }
            }
            if (!batch.isEmpty()) append(id, batch.toString());
            int exit = process.waitFor();
            if (job.cancelled) return invocation.tests().stream().collect(Collectors.toMap(c -> c,
                    c -> new Result(State.CANCELLED, "Cancelled")));
            append(id, "Process exited " + exit + "\n");
            if(invocation.group().kind()==Kind.MAVEN&&(exit==134||exit==139||jvmAbort))
                append(id,"Maven JVM may have aborted (Maven exit "+exit+"). Inspect the JVM crash report (hs_err_pid*.log) in the project and, if appropriate, explicitly select a compatible installed JDK with FRAME_MAVEN_JAVA_HOME. No automatic retry.\n");
            var after = TestReports.snapshot(invocation);
            var changed = after.entrySet().stream().filter(entry -> !Objects.equals(before.get(entry.getKey()), entry.getValue()))
                    .map(Map.Entry::getKey).toList();
            var outcome=TestReports.parseReports(invocation.tests(), changed, exit,
                    invocation.group().kind()==Kind.MAVEN?invocation.suffix():"");
            if(job.cancelled)return invocation.tests().stream().collect(Collectors.toMap(c->c,c->new Result(State.CANCELLED,"Cancelled")));
            return outcome;
        } finally {
            if (process.isAlive()||job.cancelled)stopTree(job,tree);
            tree.close();
            job.process = null;
            job.tree=null;
        }
    }

    private void append(long id, String text) { console.append(id, text); }

    private void stop() {
        RunJob job=activeRun;
        if (!running || job==null) return;
        job.cancelled = true;
        buttons();
        status.setText("Stopping test run...");
        var tree=job.tree;
        if(tree!=null)Thread.startVirtualThread(()->stopTree(job,tree));
    }

    private static String stateLabel(State state) {
        return switch(state) {
            case READY -> "Not run";
            case RUNNING -> "Running";
            case PASSED -> "Passed";
            case FAILED -> "Failed";
            case SKIPPED -> "Skipped";
            case UNREPORTED -> "Unreported";
            case CANCELLED -> "Cancelled";
            case ERROR -> "Runner error";
            case STALE -> "Stale";
        };
    }

    static String duration(long millis) {
        if(millis<0)return "Unknown";
        if(millis<1000)return millis+" ms";
        return String.format(Locale.ROOT,"%.1f s", millis/1000.0);
    }

    private List<Case> failed() {
        return discovered.stream().filter(c -> {
            State state=results.getOrDefault(c,new Result(State.READY,"")).state();
            return state==State.FAILED||state==State.ERROR;
        }).toList();
    }

    private boolean matchesFilter(Case c) {
        String text=filter.getText().strip().toLowerCase(Locale.ROOT);
        String fields=(c.method()+" "+c.owner()+" "+c.file()+" "+c.kind()).toLowerCase(Locale.ROOT);
        if(!text.isEmpty()&&!Arrays.stream(text.split("\\s+")).allMatch(fields::contains))return false;
        State state=results.getOrDefault(c,new Result(State.READY,"")).state();
        return switch(stateFilter.getSelectedIndex()) {
            case 1 -> state==State.FAILED||state==State.ERROR;
            case 2 -> state==State.PASSED;
            case 3 -> state==State.READY;
            case 4 -> state==State.SKIPPED;
            case 5 -> state==State.UNREPORTED;
            case 6 -> state==State.CANCELLED;
            case 7 -> state==State.STALE;
            default -> true;
        };
    }

    private void updateDetails() {
        var cases=selected();
        if(cases.size()!=1) {
            detail.setText(cases.isEmpty()?"Select a test to inspect its reported outcome.":cases.size()+" tests selected.");
            return;
        }
        Case c=cases.getFirst();
        Result result=results.getOrDefault(c,new Result(State.READY,""));
        String text=c.owner()+" :: "+c.method()+"\n"+c.file()+":"+c.line()+"\n"+stateLabel(result.state())+
                (result.hasDuration()?" | "+duration(result.durationMillis()):"")+
                (result.executions()>1?" | "+result.executions()+" executions":"")+"\n\n"+result.detail();
        if(!result.trace().isBlank())text+="\n\nFailure details / stack trace\n"+result.trace();
        if(!detail.getText().equals(text)){detail.setText(text);detail.setCaretPosition(0);}
    }

    private void findOutput() {
        JTextArea target=outputTabs.getSelectedIndex()==1?detail:log;
        String query=outputSearch.getText();
        if(query.isEmpty())return;
        String contents=target.getText();
        // Use original UTF-16 offsets; case folding can otherwise change the length.
        int start=findIgnoreCase(contents,query,Math.min(target.getSelectionEnd(),contents.length()));
        if(start<0)start=findIgnoreCase(contents,query,0);
        if(start>=0&&start+query.length()<=target.getDocument().getLength()){
            target.requestFocusInWindow();target.select(start,start+query.length());
        } else Toolkit.getDefaultToolkit().beep();
    }

    private static int findIgnoreCase(String text,String query,int start){
        for(int i=start;i<=text.length()-query.length();i++)if(text.regionMatches(true,i,query,0,query.length()))return i;
        return -1;
    }

    private static void installCopyMenu(JTextArea area) {
        JPopupMenu menu=new JPopupMenu();
        JMenuItem copy=new JMenuItem("Copy selected text");copy.addActionListener(event->area.copy());
        JMenuItem all=new JMenuItem("Select all");all.addActionListener(event->area.selectAll());
        menu.add(copy);menu.add(all);area.setComponentPopupMenu(menu);
    }

    private void stopTree(RunJob job,OwnedProcessTree tree){
        var result=tree.stop();
        if(!result.complete()){
            job.stopIncomplete=true;
            append(job.generation,"\nOwned subprocess stop incomplete; cancellation was requested.\n");
            Process p=job.process;
            if(p!=null)try{p.getInputStream().close();}catch(IOException ignored){}
        }
    }
}
