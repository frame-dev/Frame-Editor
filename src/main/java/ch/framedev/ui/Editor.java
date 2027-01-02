package ch.framedev.ui;

import static ch.framedev.config.InterfaceScale.px;

import static javax.swing.JOptionPane.*;

import ch.framedev.actions.Actions;
import ch.framedev.config.*;
import ch.framedev.config.Platform;
import ch.framedev.editor.DocumentTab;
import ch.framedev.editor.LanguageServers;
import ch.framedev.editor.TextFileIO;
import ch.framedev.theme.Theme;

import org.fife.ui.rtextarea.*;

import java.awt.*;
import java.awt.event.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;

import javax.swing.*;
import javax.swing.event.*;

// Runtime-only Swing component; Frame persists data, not the live component graph.
@SuppressWarnings("serial")
public class Editor extends JFrame {
    final Actions actions = new Actions();
    final JTabbedPane tabs = new JTabbedPane();
    final Map<Component, DocumentTab> documents = new LinkedHashMap<>();
    final Explorer explorer;
    final JLabel status = new JLabel();
    final JLabel lspStatus = new JLabel();
    final JLabel toolSetupStatus = new JLabel();
    private final Map<Object,String> pendingTools = new LinkedHashMap<>();
    private final Map<Object,String> toolProgress = new LinkedHashMap<>();
    final JLabel projectUpdateStatus = new JLabel();
    private final MemoryIndicator memory = new MemoryIndicator(this);
    private final javax.swing.Timer projectStatusTimer = new javax.swing.Timer(6000, e -> projectUpdateStatus.setVisible(false));
    private final JButton languageSupport = new JButton();
    private final Map<String,Boolean> detectedLanguages=new HashMap<>();
    private final Set<String> checkingLanguages=new HashSet<>();
    private final Set<String> languagePrompts = new HashSet<>();
    private final Set<String> pythonInterpreterWarnings = new HashSet<>();
    final JLabel location = new JLabel();
    final JButton indentation = new JButton();
    final JPanel center = new JPanel(new BorderLayout());
    final Zoom zoom = new Zoom();
    final TerminalDock terminals;
    private final LanguageServers servers = new LanguageServers();
    private boolean cleaningWorkspace;
    private static final int MAX_PENDING_OPENS = 32;
    private final Deque<InteractiveOpen> pendingOpens = new ArrayDeque<>();
    private InteractiveOpen loadingOpen;
    private Thread openWorker;
    private long openGeneration, openIntent;
    private int openPause;
    private Runnable deferredOpenFinish;
    private boolean disposed, installingInteractive, backgroundInteractive;
    private DocumentTab observedSelection;
    private JTabbedPane observedGroup;
    final JSplitPane workspace = new JSplitPane(JSplitPane.VERTICAL_SPLIT, null, null);
    private JFileChooser chooser;
    private JFileChooser chooser() {
        if (chooser == null) chooser = new JFileChooser();
        return chooser;
    }
    Config config;
    WindowPreferences windowPreferences;
    boolean visible, wrap;
    final Navigation navigation = new Navigation(this);
    final Views views = new Views(this);
    final Sessions sessions = new Sessions(this);
    final ProjectTools project = new ProjectTools(this);
    final ProjectRunners projectRunners = new ProjectRunners(this);
    final CodeTools code = new CodeTools(this);
    final Debugger debugger = new Debugger(this);
    final TestExplorer tests = new TestExplorer(this);
    final Notifications notifications = new Notifications(this);
    private final ExtensionHost extensions = new ExtensionHost(this);
    private int terminalHeight = px(250);
    private final KeyEventDispatcher completionKeys = this::dispatchLinuxCompletion;

    // Handle only the editor's configured completion chord at the focus manager.
    // Linux Swing/IME processing can otherwise bypass a focused InputMap for Ctrl+Space.
    private boolean dispatchLinuxCompletion(KeyEvent event) {
        if (!Platform.LINUX || event.getID() != KeyEvent.KEY_PRESSED || event.isConsumed()
                || config == null || !isActive() || !config.keys.data().containsKey("complete"))
            return false;
        Component owner = KeyboardFocusManager.getCurrentKeyboardFocusManager().getFocusOwner();
        if (owner == null || SwingUtilities.getWindowAncestor(owner) != this) return false;
        DocumentTab tab = documents.values().stream().filter(d -> d.area == owner).findFirst().orElse(null);
        if (tab == null) return false;
        KeyStroke stroke = KeyStroke.getKeyStrokeForEvent(event);
        KeyStroke primary = Platform.shortcut(config.keys.str("complete"));
        KeyStroke alternate = KeyStroke.getKeyStroke("ctrl shift SPACE");
        boolean fallback = alternate.equals(stroke) && config.keys.data().keySet().stream()
                .noneMatch(id -> alternate.equals(Platform.shortcut(config.keys.str(id))));
        if (!stroke.equals(primary) && !fallback) return false;
        event.consume();
        tab.completion.showSuggestions();
        return true;
    }

    public Editor(String[] args) throws IOException {
        super("Frame Editor");
        setDefaultCloseOperation(DO_NOTHING_ON_CLOSE);
        addWindowListener(
                new WindowAdapter() {
                    public void windowClosing(WindowEvent e) {
                        exit();
                    }
                });
        register();
        indentation.setName("editorIndentation");
        indentation.getAccessibleContext().setAccessibleName("Editor indentation");
        indentation.setFocusable(true);
        indentation.setToolTipText("Change indentation for this language");
        indentation.addActionListener(event -> indentationMenu());
        servers.listenFailures(f -> notifyUser("Language server: " + f.server(), RecoveryMessage.describe(f.detail()) +
                (f.retrying() ? " – reconnecting automatically" : " – automatic recovery stopped"), !f.retrying(), "Manage servers", () -> ServerManager.show(this)));
        terminals = new TerminalDock(this);
        explorer = new Explorer(this);
        workspace.setResizeWeight(1);
        workspace.setDividerSize(px(0));
        workspace.setBorder(null);
        views.init(tabs);
        views.init(views.other);
        center.setMinimumSize(new Dimension(222, 0));
        extensions.prepareProfiles();
        reload();
        installFrameIcons();
        // Measure the first tree with the configured look and feel already installed.
        explorer.showFolder(Path.of(System.getProperty("user.home")), this::openInteractive);
        setMinimumSize(new Dimension(500, 350));
        setLocationRelativeTo(null);
        windowPreferences = new WindowPreferences(this, Yaml.HOME.resolve("window-state.json"));
        windowPreferences.restore();
        workspace.addPropertyChangeListener(JSplitPane.DIVIDER_LOCATION_PROPERTY, e -> windowPreferences.changed());
        for (String arg : args) openPath(Path.of(arg));
        extensions.start();
        if (Platform.LINUX) KeyboardFocusManager.getCurrentKeyboardFocusManager()
                .addKeyEventDispatcher(completionKeys);
    }

    private void installFrameIcons() {
        var icons = new java.util.ArrayList<Image>();
        for (int size : new int[]{16, 24, 32, 48, 64, 128, 256}) {
            var image = new java.awt.image.BufferedImage(size, size, java.awt.image.BufferedImage.TYPE_INT_ARGB);
            var graphics = image.createGraphics();
            new Glyph("brand",size).paintIcon(new JLabel(),graphics,0,0);
            graphics.dispose();
            icons.add(image);
        }
        setIconImages(icons);
        if (Taskbar.isTaskbarSupported()) try {
            var taskbar = Taskbar.getTaskbar();
            if (taskbar.isSupported(Taskbar.Feature.ICON_IMAGE)) taskbar.setIconImage(icons.getLast());
        } catch (UnsupportedOperationException | SecurityException ignored) {}
    }

    public void openPath(Path path) {
        if (Files.isDirectory(path)) folder(path);
        else open(path);
    }

    public void integrateDesktop() {
        UpdateUi.startup(this);
        if (!Desktop.isDesktopSupported()) return;
        var desktop = Desktop.getDesktop();
        if (desktop.isSupported(Desktop.Action.APP_OPEN_FILE))
            desktop.setOpenFileHandler(
                    event ->
                            SwingUtilities.invokeLater(
                                    () -> {
                                        for (var file : event.getFiles()) openPath(file.toPath());
                                        setVisible(true);
                                        toFront();
                                    }));
        if (desktop.isSupported(Desktop.Action.APP_PREFERENCES))
            desktop.setPreferencesHandler(
                    event ->
                            SwingUtilities.invokeLater(
                                    () -> actions.get("settings").actionPerformed(null)));
        if (desktop.isSupported(Desktop.Action.APP_QUIT_HANDLER))
            desktop.setQuitHandler(
                    (event, response) ->
                            SwingUtilities.invokeLater(
                                    () -> {
                                        exit();
                                        if (isDisplayable()) response.cancelQuit();
                                        else response.performQuit();
                                    }));
    }

    public void startSession(boolean restore) {
        sessions.start(restore);
    }

    private Path configReturnFolder;
    // The explorer can browse a fallback directory without an explicitly opened project.
    private Path selectedProject;
    Path selectedProjectDirectory() { return selectedProject; }
    Path projectDirectory() { return configReturnFolder == null ? explorer.directory() : configReturnFolder; }

    void showConfigurationFolder() {
        if(configReturnFolder==null)configReturnFolder=explorer.directory();
        explorer.showFolder(Yaml.HOME,this::openInteractive);
        actions.get("backToProject").setEnabled(configReturnFolder!=null);
        visible=true;
        layoutPanels();
        status.setText("Configuration • Back to Project returns to your workspace.");
    }

    void backToProject() {
        if(configReturnFolder==null)return;
        Path target=configReturnFolder;
        configReturnFolder=null;
        actions.get("backToProject").setEnabled(false);
        boolean available=Files.isDirectory(target);
        explorer.showFolder(available?target:Path.of(System.getProperty("user.home")),this::openInteractive);
        if(!available){
            cancelInteractiveOpens();
            selectedProject=null;
            navigation.resetOutlineCache();
            project.closeSearch();
            sessions.changed();
            extensions.workspaceChanged();
        }
        visible=true;
        layoutPanels();
        views.refresh();
        status.setText("Back to project");
    }

    void folder(Path path) {
        if (tests.hasActiveRun()) {
            showMessageDialog(this, "Stop the active test run before switching projects.", "Open Project", INFORMATION_MESSAGE);
            return;
        }
        if (!Files.isDirectory(path)) {
            error(new IOException("Missing folder " + path));
            return;
        }
        cancelInteractiveOpens();
        configReturnFolder=null;
        actions.get("backToProject").setEnabled(false);
        explorer.showFolder(path, this::openInteractive);
        selectedProject=explorer.directory();
        navigation.resetOutlineCache();
        project.searchProjectChanged(selectedProject);
        tests.close();
        sessions.remember(selectedProject);
        servers.close();
        documents.values().forEach(this::configure);
        visible = true;
        if (documents.isEmpty()) startScreen();
        layoutPanels();
        views.refresh();
        extensions.workspaceChanged();
    }

    void register() {
        navigation.register();
        views.register();
        project.register();
        code.register();
        debugger.register();
        tests.register();
        notifications.register();
        actions.register("diagnostics", "Diagnostics and status", () -> DiagnosticsView.show(this));
        actions.register("focusEditor","Focus editor",()->{var doc=current();if(doc!=null)doc.area.requestFocusInWindow();});
        actions.register("focusExplorer","Focus project Explorer",()->{
            if(explorer.directory()==null){status.setText("Open a project folder first.");return;}
            if(!visible){visible=true;layoutPanels();}
            explorer.focusTree();
        });
        actions.register("extensions", "Extensions", extensions::show);
        actions.register("switchProfile","Switch extension profile…",extensions::chooseProfile);
        actions.register("browseExtensions","Browse official extensions…",extensions::browseOfficial);
        actions.register("extensionDeveloperMode","Extension developer mode…",extensions::showDeveloperMode);
        actions.register("checkExtensionUpdates","Check extension updates",()->extensions.checkOfficialUpdates(true));
        actions.register("recent", "Recent projects…", sessions::choose);
        actions.register("new", "New", () -> open(null));
        actions.register(
                "open",
                "Open…",
                () -> {
                    long generation = openGeneration;
                    java.util.function.Consumer<Path> selected = file -> {
                        if (!disposed && generation == openGeneration) openInteractive(file);
                    };
                    NativeFolders.chooseFile(this, explorer.directory(), selected, () -> {
                        if (disposed || generation != openGeneration) return;
                        var chooser = chooser();
                        SwingUtilities.updateComponentTreeUI(chooser);
                        chooser.setCurrentDirectory(explorer.directory().toFile());
                        chooser.setFileSelectionMode(JFileChooser.FILES_ONLY);
                        if (chooser.showOpenDialog(this) == 0) selected.accept(chooser.getSelectedFile().toPath());
                    });
                });
        actions.register(
                "folder",
                "Open folder…",
                () -> {
                    NativeFolders.choose(this, explorer.directory(), this::folder, () -> {
                        var chooser = chooser();
                        SwingUtilities.updateComponentTreeUI(chooser);
                        chooser.setCurrentDirectory(explorer.directory().toFile());
                        chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
                        if (chooser.showOpenDialog(this) == 0) folder(chooser.getSelectedFile().toPath());
                    });
                });
        actions.register("checkUpdates", "Check for Updates", () -> UpdateUi.show(this));
        actions.register("whatsNew", "What's New", () -> UpdateUi.whatsNew(this));
        actions.register("memorySettings", "Memory settings", () -> MemoryIndicator.showSettings(this));
        actions.register("run", "Run", this::runFile);
        actions.register("stopRun", "Stop selected run", () -> { if(!projectRunners.stopPending()) terminals.stopSelected(); });
        actions.get("stopRun").setEnabled(false);
        actions.register("save", "Save", () -> {
            var d=current();if(d==null)return;
            if(save(d,false)&&Boolean.TRUE.equals(config.settings.data().get("javaOrganizeImportsOnSave")))
                code.automaticOrganizeImports(d,()->save(d,false));
        });
        actions.register("saveAs", "Save as…", () -> save(current(), true));
        actions.register(
                "close",
                "Close tab",
                () -> {
                    var d = current();
                    if (confirm(d)) {
                        removeTab(d);
                        if (documents.isEmpty()) startScreen();
                    }
                });
        actions.register("closeProject", "Close Project", this::closeProject);
        actions.register("exit", "Close Frame Editor", this::exit);
        actions.register("undo", "Undo", () -> current().area.undoLastAction());
        actions.register("redo", "Redo", () -> current().area.redoLastAction());
        actions.register("cut", "Cut", () -> current().area.cut());
        actions.register("copy", "Copy", () -> current().area.copy());
        actions.register("paste", "Paste", () -> current().area.paste());
        actions.register("pasteOrganizeImports","Java: Paste and organize imports",()->{
            var d=current();if(d==null||d.readOnly())return;
            pasteAndOrganize(d,d.area::paste);
        });
        actions.register("selectAll", "Select all", () -> current().area.selectAll());
        actions.register(
                "complete", "Code completion", () -> current().completion.showSuggestions());
        actions.register("find", "Find / replace", this::find);
        actions.register(
                "syntax",
                "Choose syntax…",
                () -> {
                    var d = current();
                    var options = new ArrayList<String>();
                    options.add("Automatic");
                    options.addAll(ch.framedev.syntax.Formats.options(config.languages));
                    String chosen =
                            (String)
                                    showInputDialog(
                                            this,
                                            "Syntax for this tab (* = generic)",
                                            "Choose syntax",
                                            PLAIN_MESSAGE,
                                            null,
                                            options.toArray(),
                                            d.override == null ? "Automatic" : d.override);
                    if (chosen != null) {
                        d.override = chosen.equals("Automatic") ? null : chosen;
                        configure(d);
                        status();
                    }
                });
        actions.register(
                "settings",
                "Settings…",
                () -> {
                    try {
                        new SettingsDialog(this).setVisible(true);
                    } catch (Exception ex) {
                        error(ex);
                    }
                });
        actions.register("themes", "Themes…", () -> new ThemeEditor(this).setVisible(true));
        actions.register(
                "terminal",
                "Toggle terminal",
                () -> terminals.toggleConsole(terminalDirectory()));
        actions.register("newTerminal", "New terminal", () -> terminals.open(terminalDirectory()));
        actions.register(
                "resetZoom",
                "Reset zoom",
                () -> {
                    if (explorer.getViewport().getView().isFocusOwner()) {
                        explorer.resetZoom();
                        return;
                    }
                    zoom.reset();
                    refreshZoom();
                });
        actions.register(
                "explorer",
                "Toggle explorer",
                () -> {
                    if (terminals.docks.explorerCovered()) {
                        visible = true; terminals.docks.revealExplorer();
                    } else if (visible) {
                        visible = false; terminals.docks.collapseExplorerSide();
                    } else {
                        visible = true; terminals.docks.revealExplorer();
                    }
                    layoutPanels();
                });
        actions.register(
                "wrap",
                "Toggle word wrap",
                () -> {
                    wrap = !wrap;
                    documents.values().forEach(d -> d.area.setLineWrap(wrap));
                });
        actions.register(
                "config",
                "Show configuration folder",
                this::showConfigurationFolder);
        actions.register("backToProject","Back to Project",this::backToProject);
        actions.get("backToProject").setEnabled(false);
        actions.register("reload", "Reload configuration", this::reload);
    }

    void reload() {
        Config previous = config;
        try {
            Yaml.install();
            var candidate = new Config(actions.keySet(), false);
            candidate.backup();
            config = extensions.effectiveConfig(candidate);
        } catch (Exception e) {
            if (config != null) {
                error(e);
                return;
            }
            try {
                config = extensions.effectiveConfig(Config.recover(actions.keySet()));
            } catch (IOException ex) {
                throw new UncheckedIOException(ex);
            }
            SwingUtilities.invokeLater(() -> error(e));
        }
        servers.close();
        navigation.resetOutlineCache();
        extensions.applyLanguages();
        queueEnabledLanguageServers();
        detectedLanguages.clear(); checkingLanguages.clear(); languagePrompts.clear();
        if (previous == null || previous.layout.flag("explorer") != config.layout.flag("explorer")) {
            visible = config.layout.flag("explorer");
            if (previous != null && visible) terminals.docks.revealExplorer();
        }
        if (previous == null || previous.settings.flag("wordWrap") != config.settings.flag("wordWrap"))
            wrap = config.settings.flag("wordWrap");
        int defaultWidth = config.settings.number("width", 500, 10000);
        int defaultHeight = config.settings.number("height", 350, 10000);
        if (previous == null || defaultWidth != previous.settings.number("width", 500, 10000)
                || defaultHeight != previous.settings.number("height", 350, 10000)) {
            setSize(defaultWidth, defaultHeight);
        }
        installConfiguredShortcuts();
        views.settings();
        setJMenuBar(Workspace.header(actions, config.layout, this));
        if (documents.isEmpty()) startScreen();
        layoutPanels();
        apply(config.theme);
        documents.values().forEach(this::configure);
        status();
    }

    void layoutPanels() {
        var l = config.layout;
        var root = new JPanel(new BorderLayout());
        var sidebar = visible ? navigation.sidebar(Workspace.sidebar(explorer, actions)) : null;
        workspace.setTopComponent(terminals.docks.layout(center, sidebar,
                l.str("explorerSide").equals("left") ? DockManager.Position.LEFT : DockManager.Position.RIGHT,
                px(l.number("explorerWidth", 80, 2000))));
        var rail = navigation.rail();
        if (!l.list("activityBar").isEmpty()||actions.values().stream().anyMatch(a->Boolean.TRUE.equals(a.getValue(Workspace.EXTENSION_ACTIVITY)))) root.add(rail, BorderLayout.WEST);
        root.add(workspace);
        root.addComponentListener(
                new ComponentAdapter() {
                    public void componentResized(ComponentEvent event) {
                        rail.setVisible(root.getWidth() >= px(710));
                    }
                });
        if (l.flag("status")) {
            var strip = new JPanel(new BorderLayout());
            strip.setBorder(
                    BorderFactory.createCompoundBorder(
                            DockStyle.divider(1,0,0,0),
                            BorderFactory.createEmptyBorder(px(2), px(5), px(2), px(5))));
            location.setBorder(BorderFactory.createEmptyBorder(px(0), px(14), px(0), px(0)));
            location.setIconTextGap(px(8));
            location.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, px(12)));
            status.setFont(location.getFont());
            strip.add(location);
            var right=Box.createHorizontalBox(); languageSupport.setFocusable(true);languageSupport.setName("languageSupportAction");languageSupport.getAccessibleContext().setAccessibleName("Configure language support");right.add(languageSupport);lspStatus.setFont(location.getFont());projectUpdateStatus.setFont(location.getFont());right.add(projectUpdateStatus);toolSetupStatus.setFont(location.getFont());right.add(toolSetupStatus);right.add(lspStatus);right.add(memory);right.add(status);right.add(indentation);
            var diagnosticButton=new JButton("Diagnostics");diagnosticButton.setName("diagnosticsButton");diagnosticButton.setToolTipText("Open diagnostics and status");diagnosticButton.putClientProperty("JButton.buttonType","toolBarButton");diagnosticButton.addActionListener(event->DiagnosticsView.show(this));right.add(diagnosticButton);right.add(extensions.presentationStatus());right.add(notifications.button());strip.add(right,BorderLayout.EAST);
            root.add(strip, BorderLayout.SOUTH);
        }
        refreshToolSetupStatus();
        setContentPane(root);
        revalidate();
        repaint();
    }

    private Path terminalDirectory() {
        var d = current();
        if (config.settings.flag("terminalUseFileDirectory") && d != null && d.path != null)
            return d.path.getParent();
        return projectDirectory();
    }

    void showTerminal(boolean show) {
        if (show) {
            if (workspace.getBottomComponent() == null) {
                workspace.setDividerSize(px(5));
                workspace.setBottomComponent(terminals);
                int height = workspace.getHeight();
                workspace.setDividerLocation(Math.max(80, height - workspace.getDividerSize() - workspace.getInsets().bottom - terminalHeight));
                if (height <= 0) SwingUtilities.invokeLater(() -> {
                    if (workspace.getBottomComponent() == terminals && workspace.getHeight() > 0)
                        workspace.setDividerLocation(Math.max(80, workspace.getHeight() - workspace.getDividerSize() - workspace.getInsets().bottom - terminalHeight));
                });
            }
            terminals.focusShell();
        } else if (workspace.getBottomComponent() != null) {
            if (terminals.getHeight() > 0) terminalHeight = terminals.getHeight();
            if (windowPreferences != null) windowPreferences.changed();
            workspace.setBottomComponent(null);
            workspace.setDividerSize(px(0));
            if (current() != null) current().area.requestFocusInWindow();
        }
    }

    int terminalHeightPreference() {
        return workspace.getBottomComponent() == terminals && terminals.getHeight() >= px(98) ? ch.framedev.config.InterfaceScale.unscale(terminals.getHeight()) : ch.framedev.config.InterfaceScale.unscale(terminalHeight);
    }
    void restoreTerminalHeight(int height) { terminalHeight = px(Math.clamp(height, 98, 5000)); }

    private void refreshZoom() {
        var theme = config.theme;
        int size = zoom.size(theme.fontSize());
        for (var tab : documents.values()) {
            // Keep the same text in view as the line height changes.
            var viewport = tab.pane.getViewport();
            Point position = viewport.getViewPosition();
            int first = tab.area.viewToModel2D(position);
            theme.paint(tab, size);
            if (first < 0 || position.y == 0) continue;
            try {
                var line = tab.area.modelToView2D(first);
                if (line != null) {
                    position.y = (int) line.getY();
                    viewport.setViewPosition(position);
                }
            } catch (javax.swing.text.BadLocationException ignored) {
                // The view can be temporarily unavailable while a tab is being laid out.
            }
        }
        status();
        if (windowPreferences != null) windowPreferences.changed();
    }

    void apply(Theme t) {
        t.install();
        explorer.applyTheme(t);
        navigation.applyTheme(t);
        code.applyTheme(t);
        debugger.applyTheme(t);
        views.theme(t);
        int p = t.padding();
        status.setBorder(BorderFactory.createEmptyBorder(px(p), px(12), px(p), px(12)));
        documents.values().forEach(d -> {
            t.paint(d, zoom.size(t.fontSize()));
            d.completion.hideChildWindows();
            bindShortcuts(d);
        });
        if (workspace.getBottomComponent() == null) SwingUtilities.updateComponentTreeUI(terminals);
        terminals.apply(t);
        tests.applyTheme(t);
        notifications.applyTheme();
        // Installing a look-and-feel can replace the root pane's input map.
        // Restore configured and extension shortcuts after the theme is installed.
        installConfiguredShortcuts();
    }

    private void installConfiguredShortcuts() {
        var keys = config.keys;
        var input = getRootPane().getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW);
        input.clear();
        actions.forEach(
                (id, action) -> {
                    KeyStroke key =
                            keys.data().containsKey(id) ? Platform.shortcut(keys.str(id)) : null;
                    action.putValue(Action.ACCELERATOR_KEY, key);
                    if (key != null) {
                        input.put(key, id);
                        getRootPane().getActionMap().put(id, action);
                    }
                });
        refreshExtensionShortcuts();
    }

    private void bindShortcuts(DocumentTab d) {
        var bindings = (InputMap) d.area.getClientProperty("editor.shortcuts");
        if (bindings == null || d.area.getInputMap() != bindings) {
            bindings = new InputMap();
            bindings.setParent(d.area.getInputMap());
            d.area.setInputMap(JComponent.WHEN_FOCUSED, bindings);
            d.area.putClientProperty("editor.shortcuts", bindings);
        }
        // The editor owns the trigger shortcut, including when users clear it in Settings.
        bindings.clear();
        for (String id : config.keys.data().keySet()) {
            bindings.put(Platform.shortcut(config.keys.str(id)), "editor." + id);
            d.area.getActionMap().put("editor." + id, actions.get(id));
        }
        // Some Linux input methods reserve Ctrl+Space before Swing can see it.
        // Keep the configured key and offer an unassigned fallback only in editor focus.
        if (Platform.LINUX && config.keys.data().containsKey("complete")) {
            var fallback = KeyStroke.getKeyStroke("ctrl shift SPACE");
            boolean assigned = config.keys.data().keySet().stream()
                    .anyMatch(id -> fallback.equals(Platform.shortcut(config.keys.str(id))));
            if (!assigned) {
                bindings.put(fallback, "editor.complete");
                d.area.getActionMap().put("editor.complete", actions.get("complete"));
            }
        }
        if (Platform.MAC) {
            var clip =
                    Map.of(
                            "meta C",
                            "copy",
                            "meta X",
                            "cut",
                            "meta V",
                            "paste",
                            "meta A",
                            "selectAll");
            for (var entry : clip.entrySet()) {
                String stroke = entry.getKey(), id = entry.getValue();
                var key = KeyStroke.getKeyStroke(stroke);
                if (!config.keys.data().containsKey(id)
                        && !java.util.Arrays.asList(
                                        bindings.keys() == null
                                                ? new KeyStroke[0]
                                                : bindings.keys())
                                .contains(key)) {
                    bindings.put(key, "editor." + id);
                    d.area.getActionMap().put("editor." + id, actions.get(id));
                }
            }
        }
    }

    void configure(DocumentTab d) {
        d.completion.hideChildWindows();
        if (d.completion.getTextComponent() == null) d.completion.install(d.area);
        bindShortcuts(d);
        d.syntax(config.languages);
        var commands = new java.util.HashMap<>(config.servers);
        String id = LanguagePacks.id(d.language);
        boolean supported = d.path != null && !d.readOnly() && !cleaningWorkspace && languageExtensionEnabled(d.language);
        boolean awaitingTools = false;
        if (commands.containsKey(id)) {
            var declared = commands.get(id);
            if (supported) queueLanguageServer(id);
            var resolved = ManagedLanguageServers.command(id, declared);
            commands.put(id, resolved);
            // A newly enabled extension may not yet have an executable. Do not
            // start a missing process while provisioning is in flight. A working
            // managed server remains usable while checking for an update.
            var request = provisionRequest(id);
            awaitingTools = supported && request != null && provisioning.contains(request) && resolved.equals(declared);
        }
        d.server = supported && !awaitingTools ? servers.connect(d.path, projectDirectory(), d.language, commands) : null;
        d.completion.status = status::setText;
        d.completion.configure(
                extensions.snippetVocabulary(d,config.completions.get(d.language)),
                d.keywords,
                !d.readOnly() && config.settings.flag("autoComplete"),
                d.server);
        code.attach(d);
        if (d.server != null) d.server.listenProgress(progress -> {
            if (current() == d) showLspStatus(d.server == null ? "" : d.server.serverName() + ": " + RecoveryMessage.progress(progress));
            if (progress.startsWith("Interpreter needs attention:") && pythonInterpreterWarnings.add(progress))
                notifyUser("Python interpreter", RecoveryMessage.describe(progress), true, "Select interpreter", () -> ServerManager.show(this,"python"));
        });
        views.style(d);
        d.area.setLineWrap(wrap);
        applyIndentation(d);
        d.area.setCodeFoldingEnabled(config.settings.flag("folding"));
        d.pane.setLineNumbersEnabled(config.settings.flag("lineNumbers"));
        config.theme.paint(d, zoom.size(config.theme.fontSize()));
        debugger.attach(d);
        // Syntax and look-and-feel changes can replace the focused input map.
        bindShortcuts(d);
    }

    private String indentationWidthKey(DocumentTab d) {
        return switch(d.language.toUpperCase(Locale.ROOT)) {
            case "JAVA" -> "javaTabSize";
            case "YAML" -> "yamlTabSize";
            case "XML" -> "xmlTabSize";
            default -> "tabSize";
        };
    }

    private String indentationSpacesKey(DocumentTab d) {
        return switch(indentationWidthKey(d)) {
            case "javaTabSize" -> "javaSpaces";
            case "xmlTabSize" -> "xmlSpaces";
            case "yamlTabSize" -> null;
            default -> "spaces";
        };
    }

    private void applyIndentation(DocumentTab d) {
        String width = indentationWidthKey(d), spaces = indentationSpacesKey(d);
        d.area.setTabSize(config.settings.number(width,1,width.equals("yamlTabSize")?9:16));
        d.area.setTabsEmulated(spaces==null || config.settings.flag(spaces));
    }

    private void updateIndentationStatus(DocumentTab d) {
        indentation.setVisible(d != null);
        if (d!=null) indentation.setText((d.area.getTabsEmulated()?"Spaces: ":"Tabs: ")+d.area.getTabSize());
    }

    private void indentationMenu() {
        var d=current(); if(d==null)return;
        var menu=new JPopupMenu();
        menu.getAccessibleContext().setAccessibleName("Indentation width");
        for(int size=1;size<=4;size++) {
            int width=size;
            var item=new JMenuItem(size+" "+(size==1?"space":"spaces"));
            item.addActionListener(event->changeIndentation(d,width,true));
            menu.add(item);
        }
        int max=indentationWidthKey(d).equals("yamlTabSize")?9:16;
        var more=new JMenu("More space widths");
        for(int size=5;size<=max;size++){
            int width=size;var item=new JMenuItem(size+" spaces");
            item.addActionListener(event->changeIndentation(d,width,true));more.add(item);
        }
        menu.add(more);
        if (indentationSpacesKey(d)!=null) {
            menu.addSeparator();
            var tabsItem=new JMenuItem("Use tabs");
            tabsItem.addActionListener(event->changeIndentation(d,d.area.getTabSize(),false));menu.add(tabsItem);
            var tabWidths=new JMenu("Tab width");
            for(int size=1;size<=max;size++){
                int width=size;var item=new JMenuItem(size+(size==1?" column":" columns"));
                item.addActionListener(event->changeIndentation(d,width,false));tabWidths.add(item);
            }
            menu.add(tabWidths);
        }
        var advanced=new JMenuItem("More indentation settings...");
        advanced.addActionListener(event->actions.get("settings").actionPerformed(event));menu.add(advanced);
        menu.show(indentation,0,-menu.getPreferredSize().height);
    }

    private void changeIndentation(DocumentTab d,int width,boolean spaces) {
        if(d!=current())return;
        String widthKey=indentationWidthKey(d), spacesKey=indentationSpacesKey(d);
        try {
            Path file=Yaml.HOME.resolve("settings.yml");
            var persisted=Yaml.read(file);
            persisted.data().put(widthKey,width);
            if(spacesKey!=null)persisted.data().put(spacesKey,spaces);
            Sessions.write(file,persisted.dump());
            config.settings.data().put(widthKey,width);
            if(spacesKey!=null)config.settings.data().put(spacesKey,spaces);
            documents.values().stream().filter(tab->indentationWidthKey(tab).equals(widthKey)).forEach(this::applyIndentation);
            updateIndentationStatus(d);
        } catch(IOException|RuntimeException ex) {error(ex);}
    }

    DocumentTab current() {
        return documents.get(views.active.getSelectedComponent());
    }

    void removeTab(DocumentTab d) {
        debugger.detach(d);
        extensions.detachInlineTyping(d);
        code.detach(d);
        d.completion.uninstall();
        views.group(d).remove(d.pane);
        views.removed(d);
        boolean removed=documents.remove(d.pane)!=null;
        sessions.changed();
        views.collapse();
        status();
        if(removed)extensions.documentEvent(ch.framedev.extensions.ExtensionContext.DocumentEventType.CLOSED,d);
        if(removed)extensions.fileEvent(ch.framedev.extensions.ExtensionContext.WorkspaceEventType.FILE_CLOSED,d.path);
    }

    void select(DocumentTab d) {
        views.active = views.group(d);
        views.active.setSelectedComponent(d.pane);
        status();
    }

    java.util.List<ExtensionHost.RunnerEntry> allExtensionRunners(){return extensions.allRunners();}
    java.util.List<ExtensionHost.RunnerEntry> allExtensionLaunchers(){return extensions.allLaunchers();}
    java.util.List<ExtensionHost.RunnerEntry> extensionTestRunners(String language){return extensions.testRunners(language);}
    java.util.List<ExtensionHost.RunnerEntry> extensionRunners(String language){return extensions.runners(language);}
    private void runFile() {
        var d = current();
        if(projectRunners.hasProjectSelection()&&(d==null||d.readOnly()||
                d.path!=null&&config.runners.forFile(d.path).isEmpty()&&!projectRunners.supports(ch.framedev.extensions.ProjectRunner.Mode.RUN,d))){
            projectRunners.startProject(ch.framedev.extensions.ProjectRunner.Mode.RUN,d);return;
        }
        if (d == null || d.readOnly() || ((d.path == null || d.dirty) && !save(d, false))) return;
        var runner = config.runners.forFile(d.path);
        if (runner.equals(java.util.List.of("java")) && project.runManagedJava(d)) return;
        if (projectRunners.start(ch.framedev.extensions.ProjectRunner.Mode.RUN,d)) return;
        if (d.path.getFileName().toString().toLowerCase(java.util.Locale.ROOT).endsWith(".py")
                && !runner.isEmpty() && java.util.List.of("python", "python3", "py").contains(runner.getFirst())) {
            var source = d.path; var root = projectDirectory(); var arguments = java.util.List.copyOf(runner);
            Thread.startVirtualThread(() -> {
                var interpreter = PythonInterpreters.resolve(root, source);
                SwingUtilities.invokeLater(() -> {
                    if (!isDisplayable() || !documents.containsValue(d) || !source.equals(d.path) || d.dirty || !Objects.equals(root, projectDirectory())) return;
                    if (!interpreter.usable()) {
                        notifyUser("Python interpreter", interpreter.problem(), true, "Select interpreter", () -> ServerManager.show(this,"python"));
                        return;
                    }
                    var resolved = new java.util.ArrayList<>(arguments);
                    resolved.set(0, interpreter.executable().toString());
                    terminals.run(source, resolved);
                });
            });
            return;
        }
        if (runner.isEmpty()) {
            showMessageDialog(
                    this,
                    "Add a command for this extension in runners.yml.",
                    "No runner configured",
                    INFORMATION_MESSAGE);
            return;
        }
        if (runner.equals(java.util.List.of("java"))
                && d.path.getFileName().toString().endsWith(".java")) {
            try {
                var root = projectDirectory();
                if (d.path.startsWith(root))
                    for (var source : documents.values()) {
                        if (source.path != null
                                && source.dirty
                                && source.path.startsWith(root.resolve("src/main/java"))
                                && !save(source, false)) return;
                    }
                runner =
                        java.util.List.of(
                                "java", "--class-path", JavaProjects.classpath(root, d.path));
            } catch (IOException ex) {
                error(ex);
                return;
            }
        }
        terminals.run(d.path, runner);
    }

    boolean paletteProfileAvailable(){return extensions.paletteProfileAvailable();}
    boolean paletteExtensionUpdatesAvailable(){return extensions.paletteUpdatesAvailable();}
    String profileName(){return extensions.activeProfileOrDefault();}
    ch.framedev.config.ProfilePreferences profilePreferences(){return extensions.profilePreferences();}
    void saveProfilePreferences(String profile,ch.framedev.config.ProfilePreferences original,ch.framedev.config.ProfilePreferences edited)throws IOException{
        extensions.saveProfilePreferences(profile,original,edited);
    }

    void refreshExtensionShortcuts(){
        var input=getRootPane().getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW);
        actions.forEach((id,action)->{
            if(action.getValue(Workspace.EXTENSION_SHORTCUT) instanceof KeyStroke requested){
                // Explicit user/profile bindings, including an empty override, beat extension defaults.
                KeyStroke key=config!=null&&config.keys.data().containsKey(id)?Platform.shortcut(config.keys.str(id)):requested;
                if(key==null){
                    action.putValue(Action.ACCELERATOR_KEY,null);
                    action.putValue(Workspace.EXTENSION_SHORTCUT_CONFLICT,"Shortcut disabled by configuration");
                    return;
                }
                Object existing=input.get(key);
                if(existing==null||Objects.equals(existing,id)){
                    input.put(key,id);getRootPane().getActionMap().put(id,action);
                    action.putValue(Action.ACCELERATOR_KEY,key);
                    action.putValue(Workspace.EXTENSION_SHORTCUT_CONFLICT,null);
                }else{
                    action.putValue(Action.ACCELERATOR_KEY,null);
                    action.putValue(Workspace.EXTENSION_SHORTCUT_CONFLICT,"Requested shortcut "+Workspace.shortcut(key)+" is already assigned to "+existing);
                }
            }
        });
    }
    void status() {
        observeOpenSelection();
        extensions.workspaceChanged();
        extensions.refreshContextActions();
        var d = current();
        views.refresh();
        navigation.changed();
        debugger.updateControls();
        actions.get("run")
                .setEnabled(
                        projectRunners.hasProjectSelection() || d != null && !d.readOnly() && (d.path == null || !config.runners.forFile(d.path).isEmpty() || projectRunners.supports(ch.framedev.extensions.ProjectRunner.Mode.RUN,d)));
        if (d != null) for (String action : java.util.List.of("save","saveAs","undo","redo","cut","paste","pasteOrganizeImports","format","formatWith","duplicate","complete","quickFix","renameSymbol","replace"))
            if (actions.containsKey(action)) actions.get(action).setEnabled(!d.readOnly());
        boolean javaServer = d != null && "java".equalsIgnoreCase(d.language) && d.server != null;
        actions.get("parameterInfo").setEnabled(javaServer);
        actions.get("javaSymbolDocumentation").setEnabled(javaServer);
        actions.get("inspectJavaProject").setEnabled(javaServer && selectedProjectDirectory()!=null);
        actions.get("organizeJavaImports").setEnabled(javaServer && !d.readOnly());
        suggestLanguage(d);
        showLspStatus(d == null || d.server == null ? "" : d.server.serverName() + ": " + RecoveryMessage.progress(d.server.progress()));
        updateIndentationStatus(d);
        if (d == null) return;
        String name = d.readOnly() ? d.title() : d.path == null ? "Untitled" : d.path.getFileName().toString();
        if (!name.equals(location.getText())) {
            location.setText(name);
            location.setIcon(Glyph.file(name));
        }
        String title = (d.path == null ? d.title() : d.path.toString()) + " - Frame Editor";
        if (!title.equals(getTitle())) setTitle(title);
        caretStatus(d);
    }

    private void caretStatus(DocumentTab d) {
        if (d != current()) return;
        extensions.refreshContextActions();
        int line = d.area.getCaretLineNumber();
        status.setText(
                "  "
                        + d.language
                        + "     "
                        + d.area.getFont().getSize()
                        + " pt"
                        + "     UTF-8     Ln "
                        + (line + 1)
                        + "    Col "
                        + (d.area.getCaretPosition()
                                - d.area.getLineStartOffsetOfCurrentLine()
                                + 1));
    }

    private void showLspStatus(String value) {
        lspStatus.setName("languageServerStatus");
        lspStatus.setVisible(value != null && !value.isBlank());
        lspStatus.setToolTipText(value);
        String text = value == null ? "" : value.replaceAll("[\\r\\n]+", " ");
        if (text.length() > 48) text = text.substring(0, 45) + "...";
        lspStatus.setText("  LSP: " + text + "  |");
    }

    void toolSetupStarted(Object key, String title) {
        pendingTools.put(key, title);
        refreshToolSetupStatus();
    }
    void toolSetupFinished(Object key) {
        pendingTools.remove(key);
        toolProgress.remove(key);
        refreshToolSetupStatus();
    }
    void toolSetupProgress(Object key, String detail) {
        SwingUtilities.invokeLater(() -> {
            if (!pendingTools.containsKey(key)) return;
            toolProgress.put(key, detail);
            refreshToolSetupStatus();
        });
    }
    private void refreshToolSetupStatus() {
        toolSetupStatus.setName("extensionSetupStatus");
        toolSetupStatus.setVisible(!pendingTools.isEmpty());
        Object firstKey = pendingTools.keySet().stream().filter(toolProgress::containsKey).findFirst()
                .orElseGet(() -> pendingTools.keySet().stream().findFirst().orElse(null));
        String first = pendingTools.getOrDefault(firstKey, "");
        if (first.length() > 35) first = first.substring(0, 32) + "...";
        toolSetupStatus.setText(pendingTools.isEmpty() ? "" : "  Preparing: " + first
                + (toolProgress.containsKey(firstKey) ? " | " + toolProgress.get(firstKey) : "")
                + (pendingTools.size() > 1 ? " +" + (pendingTools.size() - 1) : "") + "  |");
        toolSetupStatus.setToolTipText(pendingTools.isEmpty() ? null : String.join(" | ", pendingTools.entrySet().stream().map(e -> e.getValue() + (toolProgress.containsKey(e.getKey()) ? ": " + toolProgress.get(e.getKey()) : "")).toList()));
    }
    void projectStatus(String value, boolean finished) {
        projectStatusTimer.stop();
        projectUpdateStatus.setName("projectUpdateStatus");
        projectUpdateStatus.setText("  " + value + "  |");
        projectUpdateStatus.setToolTipText(value);
        projectUpdateStatus.setVisible(true);
        if (finished) { projectStatusTimer.setRepeats(false); projectStatusTimer.restart(); }
    }

    java.util.List<ExtensionHost.FormatterEntry> formatters(String language) { return extensions.formatters(language); }
    boolean languageExtensionEnabled(String language) { return extensions.languageEnabled(language); }
    void openExtensions() { extensions.show(); }
    String extensionDiagnosticState(){return extensions.diagnosticState();}
    java.util.List<String> languageServerPackages(String language) { return extensions.languageServerPackages(language); }
    java.util.List<ch.framedev.extensions.ExtensionContext.ManagedArtifact> languageServerArtifacts(String language) { return extensions.languageServerArtifacts(language); }
    void refreshLanguageSupport() {
        detectedLanguages.clear(); checkingLanguages.clear(); languagePrompts.clear();
        if(config==null)return;
        servers.close();
        documents.values().forEach(this::configure);
        queueEnabledLanguageServers();
        status();
    }
    private record ProvisionRequest(String id, java.util.List<String> command,
                                    java.util.List<String> packages,
                                    java.util.List<ch.framedev.extensions.ExtensionContext.ManagedArtifact> artifacts) {}
    private final Set<ProvisionRequest> provisioning = new HashSet<>();

    private ProvisionRequest provisionRequest(String id) {
        if(config==null||!config.settings.flag("languageServers")||!config.settings.flag("autoUpdateLanguageServers")
                ||!languageExtensionEnabled(id)||!config.servers.containsKey(id))return null;
        return new ProvisionRequest(id,java.util.List.copyOf(config.servers.get(id)),languageServerPackages(id),extensions.languageServerArtifacts(id));
    }

    private boolean swiftSetupRunning;
    void setupApprovedSwift() {
        if(swiftSetupRunning||!languageExtensionEnabled("swift")||!config.settings.flag("languageServers")||!java.util.List.of("sourcekit-lsp").equals(config.servers.get("swift")))return;
        if(!ch.framedev.config.WindowsSwiftSetup.needsInstall())return;
        swiftSetupRunning=true;Object key=new Object();toolSetupStarted(key,"Swift SDK");
        Thread.startVirtualThread(()->{
            Exception failure=null;
            try(var progress=ch.framedev.config.DownloadProgress.observe(detail->toolSetupProgress(key,detail))){
                ch.framedev.config.WindowsSwiftSetup.installApproved();
                ManagedLanguageServers.update("swift",java.util.List.of("sourcekit-lsp"),java.util.List.of(),java.util.List.of());
                if(!LanguagePacks.installed(ManagedLanguageServers.command("swift",java.util.List.of("sourcekit-lsp"))))throw new IOException("SourceKit-LSP missing after Swift setup");
            }catch(Exception error){failure=error;}
            var problem=failure;SwingUtilities.invokeLater(()->{
                swiftSetupRunning=false;toolSetupFinished(key);
                if(!isDisplayable())return;
                refreshLanguageSupport();
                if(problem==null)notifyUser("Swift language server executable available","Swift SDK and SourceKit-LSP located. Open Swift source to initialize the server.",false);
                else notifyUser("Swift SDK setup failed",RecoveryMessage.describe(problem),true,"Manage servers",()->ServerManager.show(this,"swift"));
            });
        });
    }
    private void queueEnabledLanguageServers() {
        extensions.provisionEnabled();
        for(String id:extensions.registeredLanguageIds())queueLanguageServer(id);
    }

    private void queueLanguageServer(String id) {
        if(id.equals("swift")&&(swiftSetupRunning||ch.framedev.config.WindowsSwiftSetup.needsInstall())) return;
        var request=provisionRequest(id);
        if(request==null||provisioning.contains(request)
                ||!ManagedLanguageServers.due(id,request.command(),request.packages(),request.artifacts()))return;
        provisioning.add(request);
        toolSetupStarted(request, id + " (" + request.command().getFirst() + ")");
        Thread.startVirtualThread(()->{
            boolean changed=false;Exception failure=null;
            try (var progress = ch.framedev.config.DownloadProgress.observe(detail -> toolSetupProgress(request,detail))) {
                changed=ManagedLanguageServers.update(id,request.command(),request.packages(),request.artifacts());
                if(!LanguagePacks.installed(ManagedLanguageServers.command(id,request.command())))
                    throw new IOException("No compatible language server executable found for " + id);
            }
            catch(Exception ex){failure=ex;}
            boolean updated=changed;Exception problem=failure;
            SwingUtilities.invokeLater(()->{
                provisioning.remove(request);
                toolSetupFinished(request);
                if(!isDisplayable()||!request.equals(provisionRequest(id)))return;
                if(problem!=null) {
                    notifyUser("Language server update failed: "+id,RecoveryMessage.describe(problem),true,"Manage servers",()->ServerManager.show(this,id));
                } else {
                    detectedLanguages.clear();checkingLanguages.clear();languagePrompts.clear();
                    documents.values().stream().filter(doc->LanguagePacks.id(doc.language).equals(id) && (updated || doc.server==null)).forEach(this::configure);
                    status();
                    status.setText("Language server executable available: "+id);
                    if(updated)notifyUser("Language server executable available: "+id,"Open a matching source file to initialize the server and inspect its actual capabilities.",false);
                }
            });
        });
    }

    private void suggestLanguage(DocumentTab d) {
        languageSupport.setVisible(false);
        if(d==null||d.path==null||config==null||!config.settings.flag("languageServers"))return;
        var pack=LanguagePacks.forLanguage(d.language).orElse(null);
        if(pack==null)return;
        if(!languageExtensionEnabled(pack.id())){
            languageSupport.setText("Install "+pack.title()+" extension");
            for(var listener:languageSupport.getActionListeners())languageSupport.removeActionListener(listener);
            languageSupport.addActionListener(event->openExtensions());
            languageSupport.setVisible(true);
            if (languagePrompts.add("extension:" + pack.id()))
                notifyUser(pack.title() + " language support", "Install and enable a trusted extension to use project-aware completion and diagnostics.", false, "Extensions", this::openExtensions);
            return;
        }
        var cmd=config.servers.getOrDefault(pack.id(),pack.command());
        queueLanguageServer(pack.id());
        var resolved = ManagedLanguageServers.command(pack.id(), cmd);
        var request = provisionRequest(pack.id());
        if(request != null && provisioning.contains(request) && resolved.equals(cmd))return;
        String key=pack.id()+resolved;
        Boolean installed=detectedLanguages.get(key);
        if(installed==null){
            if(checkingLanguages.add(key))ProjectTools.background(this,()->LanguagePacks.installed(resolved),found->{
                checkingLanguages.remove(key);detectedLanguages.put(key,found);
                suggestLanguage(current());
            });
            return;
        }
        if(!installed||!config.servers.containsKey(pack.id())){
            languageSupport.setText((installed?"Enable ":"Install ")+pack.title()+" support");
            for(var listener:languageSupport.getActionListeners())languageSupport.removeActionListener(listener);
            languageSupport.addActionListener(event->ServerManager.show(this,pack.id()));
            languageSupport.setVisible(true);
            String keyPrompt = (installed ? "enable:" : "install:") + pack.id();
            if (languagePrompts.add(keyPrompt)) notifyUser(pack.title() + " language server",
                    installed ? "Enable the language server to use project-aware completion and diagnostics." : "The language server is not installed or could not be detected.",
                    false, installed ? "Enable" : "Install", () -> ServerManager.show(this, pack.id()));
        }
    }

    void editing(boolean enabled) {
        for (String id :
                java.util.List.of(
                        "save",
                        "saveAs",
                        "close",
                        "undo",
                        "redo",
                        "cut",
                        "copy",
                        "paste",
                        "selectAll",
                        "find",
                        "complete",
                        "definition",
                        "references",
                        "renameSymbol",
                        "format",
                        "quickFix",
                        "parameterInfo",
                        "javaSymbolDocumentation",
                        "inspectJavaProject",
                        "organizeJavaImports",
                        "breakpoint",
                        "debug",
                        "preview",
                        "clearCarets",
                        "splitRight",
                        "splitDown",
                        "syntax")) actions.get(id).setEnabled(enabled);
    }

    void startScreen() {
        editing(false);
        languageSupport.setVisible(false);
        actions.get("run").setEnabled(false);
        center.removeAll();
        views.active = tabs;
        center.add(Workspace.welcome(actions, sessions));
        center.revalidate();
        center.repaint();
        location.setIcon(new Glyph("brand", 16));
        location.setText("Frame Editor");
        status.setText("Ready");
        setTitle("Frame Editor");
    }

    // Internal callers (navigation, session restore, extensions and runners) rely on
    // immediate current()/caret access. Keep this synchronous contract intact.
    void open(Path file) {
        openIntent++;
        try {
            if (file != null) {
                file = file.toRealPath();
                for (var d : documents.values())
                    if (file.equals(d.path)) {
                        select(d);
                        return;
                    }
            }
            var d =
                    new DocumentTab(
                            file,
                            event -> {
                                if (config.settings.flag("zoomWithCtrl")
                                        && zoom.adjust(event, config.theme.fontSize()))
                                    refreshZoom();
                            }, config.languages);
            installDocument(d);
        } catch (IOException e) {
            error(e);
        }
    }

    /** Materialize worker-preflighted search contents without reading another disk version on the EDT.
     * The caller validates all target editor snapshots before and after opening and leaves edits unsaved. */
    DocumentTab openReviewedSearchBuffer(DocumentTab.LoadedFile loaded) throws IOException {
        if(!SwingUtilities.isEventDispatchThread()||disposed)throw new IOException("Editor unavailable for reviewed replacement");
        if(loaded==null||documents.values().stream().anyMatch(tab->loaded.path().equals(tab.path)))
            throw new IOException("Replacement target opened after review");
        openIntent++;
        var doc=DocumentTab.fromLoaded(loaded,event->{
            if(config.settings.flag("zoomWithCtrl")&&zoom.adjust(event,config.theme.fontSize()))refreshZoom();
        },config.languages);
        installDocument(doc,views.active,false);
        return doc;
    }


    @FunctionalInterface
    interface OpenLoader { DocumentTab.LoadedFile load(Path file) throws IOException; }

    private static final class InteractiveOpen {
        final Path requested;
        final long generation;
        final OpenLoader loader;
        long intent;
        JTabbedPane group;
        InteractiveOpen(Path requested, long generation, long intent, JTabbedPane group, OpenLoader loader) {
            this.requested = requested; this.generation = generation; this.intent = intent;
            this.group = group; this.loader = loader;
        }
    }

    /** Only interactive explorer/chooser opens use the worker path. */
    void openInteractive(Path file) { openInteractive(file, DocumentTab::load); }

    void openInteractive(Path file, OpenLoader loader) {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() -> openInteractive(file, loader));
            return;
        }
        if (disposed) return;
        if (file == null) { open(null); return; }
        Path requested = file.toAbsolutePath().normalize();
        observeOpenSelection();
        long intent = ++openIntent;
        for (var doc : documents.values()) if (requested.equals(doc.path)) {
            select(doc);
            return;
        }
        // Repeated clicks on a pending path are another selection intent, not another read.
        if (loadingOpen != null && loadingOpen.generation == openGeneration && requested.equals(loadingOpen.requested)) {
            loadingOpen.intent = intent; loadingOpen.group = views.active; return;
        }
        for (var request : pendingOpens) if (request.generation == openGeneration && requested.equals(request.requested)) {
            request.intent = intent; request.group = views.active; return;
        }
        if (pendingOpens.size() >= MAX_PENDING_OPENS) {
            notifyUser("Open file", "File-opening queue is full; try again shortly.", false);
            return;
        }
        pendingOpens.addLast(new InteractiveOpen(requested, openGeneration, intent, views.active, loader));
        startNextInteractiveOpen();
    }

    private void startNextInteractiveOpen() {
        if (disposed || openPause > 0 || loadingOpen != null || pendingOpens.isEmpty()) return;
        var request = pendingOpens.removeFirst();
        loadingOpen = request;
        status.setText(openingLabel(request));
        openWorker = Thread.startVirtualThread(() -> {
            DocumentTab.LoadedFile loaded = null;
            Exception failure = null;
            try { loaded = request.loader.load(request.requested); }
            catch (IOException | RuntimeException error) { failure = error; }
            finally {
                var result = loaded;
                var problem = failure;
                SwingUtilities.invokeLater(() -> finishInteractiveOpen(request, result, problem));
            }
        });
    }

    private void finishInteractiveOpen(InteractiveOpen request, DocumentTab.LoadedFile loaded, Exception failure) {
        if (loadingOpen != request) return;
        // A modal save/discard confirmation has a nested EDT loop. Don't let a
        // new tab appear halfway through the close checklist.
        if (openPause > 0) {
            deferredOpenFinish = () -> finishInteractiveOpen(request, loaded, failure);
            return;
        }
        loadingOpen = null;
        openWorker = null;
        try {
            if (disposed || request.generation != openGeneration) return;
            if (failure != null) { openStatus(request, "Open failed"); error(failure); return; }
            if (loaded == null) { openStatus(request, "Open failed"); error(new IOException("File opening did not complete")); return; }
            observeOpenSelection();
            boolean select = request.intent == openIntent;
            // Check canonical identity again: a synchronous open, alias, or earlier
            // queued request may have opened it since this worker began. Never replace it.
            for (var doc : documents.values()) if (loaded.path().equals(doc.path)) {
                if (select) { installingInteractive = true; try { select(doc); } finally { installingInteractive = false; } }
                return;
            }
            var group = request.group == views.other && views.split.getParent() != null ? views.other : tabs;
            installingInteractive = true;
            backgroundInteractive = !select && !documents.isEmpty();
            try {
                var doc = DocumentTab.fromLoaded(loaded, event -> {
                    if (config.settings.flag("zoomWithCtrl") && zoom.adjust(event, config.theme.fontSize())) refreshZoom();
                }, config.languages);
                installDocument(doc, group, !backgroundInteractive);
            } catch (RuntimeException error) { openStatus(request, "Open failed"); error(error); }
            finally { backgroundInteractive = false; installingInteractive = false; }
        } finally {
            if (!disposed && request.generation == openGeneration) openStatus(request, "Ready");
            startNextInteractiveOpen();
        }
    }

    private static String openingLabel(InteractiveOpen request) {
        return "Opening " + request.requested.getFileName() + "...";
    }

    private void openStatus(InteractiveOpen request, String text) {
        if (openingLabel(request).equals(status.getText())) status.setText(text);
    }

    private void observeOpenSelection() {
        DocumentTab doc = current();
        if (doc != observedSelection || views.active != observedGroup) {
            observedSelection = doc;
            observedGroup = views.active;
            if (!installingInteractive) openIntent++;
        }
    }

    void interactiveSelectionIntent() { if (!installingInteractive) openIntent++; }
    boolean backgroundInteractiveOpen() { return backgroundInteractive; }
    boolean hasPendingInteractiveOpen() { return loadingOpen != null || !pendingOpens.isEmpty(); }

    private void cancelInteractiveOpens() {
        openGeneration++;
        openIntent++;
        pendingOpens.clear();
        // Keep a single worker even if its filesystem read cannot be interrupted.
        if (openWorker != null) openWorker.interrupt();
    }

    private void resumeInteractiveOpens() {
        if (--openPause > 0) return;
        var finish = deferredOpenFinish;
        deferredOpenFinish = null;
        if (finish != null) finish.run();
        else startNextInteractiveOpen();
    }

    DocumentTab openReadOnlySource(String title, String uri, String text) throws IOException {
        openIntent++;
        for (var d : documents.values()) if (uri.equals(d.virtualUri)) {
            select(d);
            return d;
        }
        var d = new DocumentTab(null, event -> {
            if (config.settings.flag("zoomWithCtrl") && zoom.adjust(event,config.theme.fontSize())) refreshZoom();
        });
        d.virtualUri = uri;
        d.virtualTitle = title;
        d.override = "java";
        d.area.setName("externalJavaSource");
        d.area.setText(text);
        d.area.setEditable(false);
        d.area.discardAllEdits();
        d.dirty = false;
        installDocument(d);
        return d;
    }

    private void installDocument(DocumentTab d) { installDocument(d, views.active, true); }

    private void installDocument(DocumentTab d, JTabbedPane group, boolean select) {
        configure(d);
        if (documents.isEmpty()) {
            editing(true);
            center.removeAll();
            center.add(views.container);
            SwingUtilities.updateComponentTreeUI(views.container);
            center.revalidate();
            center.repaint();
        }
        documents.put(d.pane, d);
        sessions.changed();
        views.install(d);
        group.addTab(
                views.tabTitle(d),
                Glyph.file(d.title()),
                d.pane,
                d.readOnly() ? d.virtualUri : d.path == null ? null : d.path.toString());
        if (select) select(d);
        d.area.getDocument()
                .addDocumentListener(
                        new DocumentListener() {
                            public void changedUpdate(DocumentEvent e) {}

                            public void insertUpdate(DocumentEvent e) {
                                mark();
                            }

                            public void removeUpdate(DocumentEvent e) {
                                mark();
                            }

                            void mark() {
                                if (d.readOnly()) return;
                                if (!d.dirty) tests.sourceChanged(d.path);
                                d.dirty = true;
                                var currentGroup=views.group(d);
                                if (currentGroup.indexOfComponent(d.pane) >= 0)
                                    currentGroup.setTitleAt(currentGroup.indexOfComponent(d.pane), views.tabTitle(d));
                                d.revision++;
                                extensions.documentEvent(ch.framedev.extensions.ExtensionContext.DocumentEventType.CHANGED,d);
                                sessions.changed();
                                code.changed(d);
                                views.changed(d);
                                navigation.edited(d);
                            }
                        });
        d.area.addCaretListener(e -> caretStatus(d));
        extensions.attachInlineTyping(d);
        bindShortcuts(d);
        if (select) d.area.requestFocusInWindow();
        status();
        extensions.documentEvent(ch.framedev.extensions.ExtensionContext.DocumentEventType.OPENED,d);
        extensions.fileEvent(ch.framedev.extensions.ExtensionContext.WorkspaceEventType.FILE_OPENED,d.path);
    }

    void cleanWorkspace() {
        if (cleaningWorkspace) return;
        Path root = projectDirectory();
        if (root == null) { status.setText("Open a project first."); return; }
        if (showConfirmDialog(this, "Stop language servers and clear Frame's index cache for this project?\n"
                + "Source files, unsaved editor buffers, settings and installed extensions will be preserved.",
                "Clean Workspace & Reindex", YES_NO_OPTION, WARNING_MESSAGE) != YES_OPTION) return;
        cleaningWorkspace = true;
        for (var doc : documents.values()) {
            code.detach(doc);
            doc.completion.hideChildWindows();
            if (doc.server != null) doc.server.close();
            doc.server = null;
            doc.completion.configure(extensions.snippetVocabulary(doc,config.completions.get(doc.language)), doc.keywords, false, null);
        }
        projectStatus("Cleaning workspace index...", false);
        servers.cleanWorkspace(root).whenComplete((ignored, failure) -> SwingUtilities.invokeLater(() -> {
            cleaningWorkspace = false;
            if (!isDisplayable()) return;
            documents.values().forEach(this::configure);
            if (failure != null) {
                projectStatus("Workspace clean failed: " + failure.getMessage(), true);
                return;
            }
            projectStatus("Workspace cache cleared; reindexing...", true);
        }));
    }

    void refreshCsharpProject(Path project){
        if(!languageExtensionEnabled("csharp"))return;
        Path parent=project.getParent();
        var affected=documents.values().stream().filter(d->"csharp".equals(LanguagePacks.id(d.language))&&d.path!=null&&
                (d.server!=null&&project.startsWith(d.server.workspaceRoot())||d.path.startsWith(parent))).toList();
        for(var doc:affected){code.detach(doc);doc.completion.hideChildWindows();if(doc.server!=null)doc.server.close();doc.server=null;}
        for(var doc:affected)configure(doc);
        servers.fileSaved(project);projectStatus("NuGet restore succeeded; C# dependencies reindexing...",true);
    }
    void refreshJavaProject(Path root) {
        servers.refreshProject(root);
        projectStatus("Dependencies resolved; reindexing...", true);
    }

    void pasteAndOrganize(DocumentTab d,Runnable paste){
        if(d==null||d.readOnly())return;
        int revision=d.revision;paste.run();
        if(d.revision!=revision)code.automaticOrganizeImports(d,()->{});
    }

    boolean save(DocumentTab d, boolean as) {
        if (d.readOnly()) { status.setText("Library source is read-only"); return false; }
        try {
            Path target = d.path;
            boolean choosing = as || target == null;
            if (choosing) {
                var chooser = chooser();
                SwingUtilities.updateComponentTreeUI(chooser);
                chooser.setFileSelectionMode(JFileChooser.FILES_ONLY);
                chooser.setSelectedFile(d.path == null ? null : d.path.toFile());
                if (chooser.showSaveDialog(this) != 0) return false;
                target = chooser.getSelectedFile().toPath().toAbsolutePath().normalize();
            }
            TextFileIO.Version expected = TextFileIO.version(target);
            target = expected.target();
            for (var other : documents.values())
                if (other != d && target.equals(other.path)) throw new IOException("Already open in another tab");
            if (choosing && expected.exists() && showConfirmDialog(this,
                    "Overwrite " + target + "?", "Save", YES_NO_OPTION) != YES_OPTION) return false;
            boolean newPath = !target.equals(d.path);
            if (!choosing && d.externallyModified(expected) && showConfirmDialog(this,
                    "This file was changed or deleted outside Frame. Overwrite it with your current buffer?",
                    "External file change", YES_NO_OPTION, WARNING_MESSAGE) != YES_OPTION) return false;
            d.save(target, expected);
            sessions.changed();
            if (newPath) updateTab(d);
            else views.group(d).setTitleAt(views.group(d).indexOfComponent(d.pane), views.tabTitle(d));
            if (newPath) explorer.refresh(target);
            if (d.server != null) d.server.saved(d.area.getText());
            servers.fileSaved(d.path);
            tests.sourceChanged(d.path);
            status();
            extensions.documentEvent(ch.framedev.extensions.ExtensionContext.DocumentEventType.SAVED,d);
            extensions.fileEvent(ch.framedev.extensions.ExtensionContext.WorkspaceEventType.FILE_SAVED,d.path);
            return true;
        } catch (IOException e) {
            error(e);
            return false;
        }
    }

    ch.framedev.extensions.ExtensionContext.AppliedRefresh refreshAppliedFiles(Path project,java.util.Map<Path,String> contents){
        if(!SwingUtilities.isEventDispatchThread())throw new IllegalStateException("Refresh requires EDT");
        var skipped=new java.util.ArrayList<Path>();int refreshed=0;boolean changed=false;
        Path root;
        try{
            root=project.toRealPath();
            if(!root.equals(projectDirectory().toRealPath()))throw new IOException("Project changed");
        }catch(IOException|RuntimeException failure){return new ch.framedev.extensions.ExtensionContext.AppliedRefresh(0,java.util.List.copyOf(contents.keySet()));}
        for(var entry:contents.entrySet()){
            Path relative=entry.getKey();String expected=entry.getValue();
            try{
                if(relative==null||relative.isAbsolute()||!relative.equals(relative.normalize())||relative.startsWith("..")||relative.toString().isBlank()||expected==null)
                    throw new IOException("Invalid applied path");
                Path target=root.resolve(relative).normalize();
                if(!target.startsWith(root)||!Files.isRegularFile(target,LinkOption.NOFOLLOW_LINKS)||!target.equals(target.toRealPath()))
                    throw new IOException("Applied path changed");
                byte[] bytes=expected.getBytes(java.nio.charset.StandardCharsets.UTF_8);
                if(bytes.length>512*1024||Files.size(target)!=bytes.length)throw new IOException("Applied version changed");
                var version=TextFileIO.version(target);
                String fingerprint=java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(bytes));
                if(!version.exists()||!target.equals(version.target())||!fingerprint.equals(version.sha256()))
                    throw new IOException("Applied version changed");
                var open=documents.values().stream().filter(d->target.equals(d.path)).toList();
                if(open.stream().anyMatch(d->d.dirty||d.readOnly()))throw new IOException("Open buffer is dirty or read only");
                for(var d:open){
                    if(!d.reloadAppliedText(expected,version))throw new IOException("Open buffer could not be refreshed");
                    var tabs=views.group(d);int tab=tabs.indexOfComponent(d.pane);
                    if(tab>=0)tabs.setTitleAt(tab,views.tabTitle(d));
                    if(d.server!=null)d.server.saved(d.area.getText());
                    refreshed++;
                }
                servers.fileSaved(target);tests.sourceChanged(target);changed=true;
                extensions.fileEvent(ch.framedev.extensions.ExtensionContext.WorkspaceEventType.FILE_SAVED,target);
            }catch(Exception failure){if(relative!=null)skipped.add(relative);}
        }
        if(changed){sessions.changed();explorer.refresh(null);status();}
        return new ch.framedev.extensions.ExtensionContext.AppliedRefresh(refreshed,skipped);
    }

    private void updateTab(DocumentTab d) {
        var tabs = views.group(d);
        int index = tabs.indexOfComponent(d.pane);
        tabs.setIconAt(index, Glyph.file(d.path == null ? "" : d.path.toString()));
        tabs.setToolTipTextAt(index, d.path == null ? null : d.path.toString());
        configure(d);
        tabs.setTitleAt(index, views.tabTitle(d));
    }

    // Open documents use real paths. Moving a link itself leaves its target unchanged.
    void relocateTabs(Path source, Path destination) {
        // Resolve parent aliases even after a file or folder was deleted or moved.
        // macOS /var vs /private/var and Windows short 8.3 directory names are the same paths.
        try { source = ExplorerFiles.physical(source.toAbsolutePath().normalize()); }
        catch(IOException ex){ source=source.toAbsolutePath().normalize(); }
        if(destination!=null) {
            try { destination=ExplorerFiles.physical(destination.toAbsolutePath().normalize()); }
            catch(IOException ex){destination=destination.toAbsolutePath().normalize();}
        }
        for (var d : new ArrayList<>(documents.values())) {
            if (d.path == null || !d.path.startsWith(source)) continue;
            if (destination == null && !d.dirty) {
                removeTab(d);
            } else {
                d.path =
                        destination == null ? null : destination.resolve(source.relativize(d.path));
                updateTab(d);
            }
        }
        if (documents.isEmpty()) startScreen();
        else status();
    }

    boolean confirm(DocumentTab d) {
        if (!d.dirty) return true;
        select(d);
        return switch (showConfirmDialog(
                this,
                "Save changes to " + d.title() + "?",
                "Unsaved changes",
                YES_NO_CANCEL_OPTION)) {
            case YES_OPTION -> save(d, false);
            case NO_OPTION -> true;
            default -> false;
        };
    }

    void closeProject() {
        if (projectRunners.hasPending() || terminals.hasActiveRuns() || tests.hasActiveRun() || actions.get("stopDebug").isEnabled()) {
            showMessageDialog(this, "Stop the running build, program, test or debugger before closing this project.",
                    "Close Project", INFORMATION_MESSAGE);
            return;
        }
        openPause++;
        try {
            var open = new ArrayList<>(documents.values());
            for (var d : open) if (!confirm(d)) return;
            if (terminals.hasToolTabs() && showConfirmDialog(this, "Close project terminal and tool tabs as well?",
                    "Close Project", YES_NO_OPTION) != YES_OPTION) return;
            cancelInteractiveOpens();
            terminals.closeAll();
            tests.close();
            for (var d : open) removeTab(d);
            servers.close();
            configReturnFolder=null;
            selectedProject=null;
            navigation.resetOutlineCache();
            project.closeSearch();
            actions.get("backToProject").setEnabled(false);
            explorer.showFolder(Path.of(System.getProperty("user.home")), this::openInteractive);
            visible = false;
            startScreen();
            layoutPanels();
            views.refresh();
            sessions.changed();
            extensions.workspaceChanged();
        } finally { resumeInteractiveOpens(); }
    }

    void exit() {
        openPause++;
        try {
            var active = current();
            for (var d : documents.values()) if (!confirm(d)) return;
            if (active != null) select(active);
            sessions.finish();
            dispose();
        } finally { resumeInteractiveOpens(); }
    }

    @Override
    public void dispose() {
        disposed = true;
        project.closeSearch();
        cancelInteractiveOpens();
        if (Platform.LINUX) KeyboardFocusManager.getCurrentKeyboardFocusManager()
                .removeKeyEventDispatcher(completionKeys);
        if (windowPreferences != null) windowPreferences.close();
        projectRunners.stopPending();
        sessions.close();
        extensions.close();
        debugger.stop();
        tests.close();
        notifications.close();
        navigation.dispose();
        views.close();
        documents
                .values()
                .forEach(
                        d -> {
                            code.detach(d);
                            d.completion.uninstall();
                        });
        servers.close();
        terminals.closeAll();
        super.dispose();
    }

    void notifyUser(String title, String message, boolean error) {
        notifications.post(title, message, error, null, null);
    }
    void notifyUser(String title, String message, boolean error, String actionLabel, Runnable action) {
        notifications.post(title, message, error, actionLabel, action);
    }
    void notifyRich(String title,ch.framedev.extensions.NotificationContent content,boolean error,String actionLabel,Runnable action) {
        notifications.postRich(title,content,error,actionLabel,action);
    }
    void error(Exception e) {
        notifyUser("Frame Editor", e.getMessage() == null ? e.toString() : e.getMessage(), true);
    }

    void find() {
        var dialog = new JDialog(this, "Find and replace", false);
        var query = new JTextField(current().area.getSelectedText(), 22);
        var replacement = new JTextField();
        var panel = new JPanel(new GridLayout(0, 2, 6, 6));
        panel.setBorder(BorderFactory.createEmptyBorder(px(12), px(12), px(12), px(12)));
        panel.add(new JLabel("Find"));
        panel.add(query);
        panel.add(new JLabel("Replace with"));
        panel.add(replacement);
        var match = new JCheckBox("Match case");
        panel.add(match);
        for (String s : java.util.List.of("Next", "Replace", "Replace all")) {
            var b = new JButton(s);
            panel.add(b);
            if (s.equals("Next")) dialog.getRootPane().setDefaultButton(b);
            b.addActionListener(
                    e -> {
                        if (current() == null) {
                            dialog.dispose();
                            return;
                        }
                        if (query.getText().isEmpty()) return;
                        var c = new SearchContext(query.getText(), match.isSelected());
                        c.setReplaceWith(replacement.getText());
                        c.setSearchWrap(true);
                        var a = current().area;
                        var result =
                                switch (s) {
                                    case "Next" -> SearchEngine.find(a, c);
                                    case "Replace" -> SearchEngine.replace(a, c);
                                    default -> SearchEngine.replaceAll(a, c);
                                };
                        dialog.setTitle(result.getCount() + " matches");
                    });
        }
        dialog.setContentPane(panel);
        dialog.pack();
        dialog.setLocationRelativeTo(this);
        dialog.setVisible(true);
    }
}
