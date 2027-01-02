package ch.framedev.ui;

import static org.junit.jupiter.api.Assertions.*;

import ch.framedev.config.*;
import ch.framedev.editor.DocumentTab;
import ch.framedev.syntax.Language;
import ch.framedev.theme.Theme;

import com.jediterm.terminal.ProcessTtyConnector;
import com.jediterm.terminal.ui.JediTermWidget;

import org.fife.ui.rsyntaxtextarea.TokenTypes;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

import java.awt.*;
import java.awt.event.*;
import java.awt.image.BufferedImage;
import java.nio.file.*;
import java.util.concurrent.*;

import javax.swing.*;

class EditorTest {
    @TempDir static Path home;

    @BeforeAll
    static void setup() throws Exception {
        String original = System.getProperty("user.home");
        try {
            System.setProperty("user.home", home.toString());
            Yaml.install();
        } finally {
            System.setProperty("user.home", original);
        }
    }

    @AfterEach
    void awaitServerShutdown() throws Exception {
        ch.framedev.editor.LanguageServers.awaitShutdowns();
    }

    @BeforeEach
    void resetFixturePreferences() throws Exception {
        Files.deleteIfExists(Yaml.HOME.resolve("window-state.json"));
        // Each test owns its configuration. Never let a shortcut/palette edit leak
        // into the next Editor instance (especially the native keyboard test).
        for (String name : java.util.List.of("settings", "layout", "keybindings")) {
            try (var in = Yaml.openResource(name + ".yml")) {
                Path target = Yaml.HOME.resolve(name + ".yml");
                Files.copy(in, target, StandardCopyOption.REPLACE_EXISTING);
                // UI regression fixtures must not initiate downloads in the background.
                if (name.equals("settings")) Files.writeString(target,
                        Files.readString(target).replace("autoUpdateLanguageServers: true", "autoUpdateLanguageServers: false"));
            }
        }
    }

    @Test
    void explorerFileOperations(@TempDir Path project) throws Exception {
        var folder = ExplorerFiles.create(project, "src", ExplorerFiles.Kind.DIRECTORY);
        var file = ExplorerFiles.create(folder, "Example", ExplorerFiles.Kind.JAVA_CLASS);
        assertEquals("public class Example {\n    \n}\n", Files.readString(file));
        assertThrows(
                FileAlreadyExistsException.class,
                () -> ExplorerFiles.create(folder, "Example.java", ExplorerFiles.Kind.FILE));
        assertThrows(java.io.IOException.class, () -> ExplorerFiles.child(project, "../other"));
        assertThrows(
                java.io.IOException.class,
                () -> ExplorerFiles.transfer(folder, folder.resolve("child"), false));
        Path copy = project.resolve("copy");
        ExplorerFiles.transfer(folder, copy, false);
        assertEquals(Files.readString(file), Files.readString(copy.resolve("Example.java")));
        assertThrows(
                FileAlreadyExistsException.class, () -> ExplorerFiles.transfer(folder, copy, true));
        assertTrue(Files.exists(file));
    }

    @Test
    void explorerContextMenu(@TempDir Path project) throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        Path source = Files.createDirectory(project.resolve("src"));
        Path javaFile = ExplorerFiles.create(source, "Example", ExplorerFiles.Kind.JAVA_CLASS);
        var editor = onEdt(
                () -> {
                    var frame = new Editor(new String[0]);
                    try {
                        var explorer = frame.explorer;
                        explorer.showFolder(project, frame::openInteractive);
                        frame.visible = true;
                        frame.layoutPanels();
                        frame.setVisible(true);
                        var tree = (JTree) explorer.getViewport().getView();
                        tree.setSelectionRow(0);
                        var rootMenu = explorer.menu.popup(tree);
                        assertTrue(rootMenu.getComponent(0) instanceof JMenu);
                        assertFalse(
                                java.util.Arrays.stream(rootMenu.getComponents())
                                        .anyMatch(
                                                c ->
                                                        c instanceof JMenuItem item
                                                                && "Delete…"
                                                                        .equals(item.getText())));
                        tree.expandRow(1);
                        tree.setSelectionRow(2);
                        var fileMenu = explorer.menu.popup(tree);
                        assertEquals("Open", ((JMenuItem) fileMenu.getComponent(1)).getText());
                        ((JMenuItem) fileMenu.getComponent(1)).doClick(0);
                        return frame;
                    } catch (Exception | AssertionError failure) {
                        frame.dispose();
                        throw failure;
                    }
                });
        try {
            await(() -> editor.current() != null && javaFile.toRealPath().equals(editor.current().path));
            onEdt(() -> {
                        var explorer = editor.explorer;
                        var tree = (JTree) explorer.getViewport().getView();
                        var tab = editor.current();
                        assertEquals(javaFile.toRealPath(), tab.path);
                        assertTrue(tab.area.getTabsEmulated());
                        assertEquals(4, tab.area.getTabSize());
                        tab.area.setCaretPosition(tab.area.getText().length());
                        Object key = tab.area.getInputMap().get(KeyStroke.getKeyStroke("TAB"));
                        tab.area
                                .getActionMap()
                                .get(key)
                                .actionPerformed(
                                        new ActionEvent(
                                                tab.area, ActionEvent.ACTION_PERFORMED, ""));
                        assertTrue(tab.area.getText().endsWith("\n    "));
                        Path renamed = project.resolve("renamed");
                        explorer.menu.move(source, renamed);
                        assertEquals(renamed.resolve("Example.java").toRealPath(), tab.path);
                        assertTrue(tree.isExpanded(1));
                        assertTrue(tab.dirty);
                        Path text = renamed.resolve("Example.json");
                        explorer.menu.move(tab.path, text);
                        assertEquals("JSON", tab.language);
                        assertTrue(editor.tabs.getTitleAt(0).startsWith("Example.json"));
                        assertTrue(tab.area.getText().endsWith("\n    "));
                        assertEquals(3, tree.getRowCount());
                        var clipboard = new java.awt.datatransfer.Clipboard("test");
                        var commands = new ExplorerMenu(editor, clipboard);
                        commands.install(tree);
                        tree.getActionMap().get("ctrl X").actionPerformed(null);
                        tree.setSelectionRow(0);
                        tree.getActionMap().get("ctrl V").actionPerformed(null);
                        text = project.resolve("Example.json");
                        assertEquals(text.toRealPath(), tab.path);
                        tree.getActionMap().get("ctrl shift C").actionPerformed(null);
                        assertEquals(
                                text.toString(),
                                clipboard.getData(java.awt.datatransfer.DataFlavor.stringFlavor));
                        ExplorerFiles.delete(text, false);
                        editor.relocateTabs(text, null);
                        assertNull(tab.path);
                        assertTrue(tab.dirty);
                        assertSame(tab, editor.current());
                        return null;
                    });
        } finally { onEdt(() -> { editor.dispose(); return null; }); }
    }

    @Test
    void validation() throws Exception {
        var y = Yaml.read(Yaml.HOME.resolve("themes/Light.yml"));
        assertEquals(y, Yaml.parse(y.dump()));
        y.group("colors").data().put("background", "invalid");
        assertThrows(IllegalArgumentException.class, () -> new Theme(y));
        var l = Yaml.read(Yaml.HOME.resolve("languages/example.yml"));
        l.group("rules").data().put("number", "[");
        assertThrows(IllegalArgumentException.class, () -> Language.from(l));
    }

    @Test
    void generic() throws Exception {
        var language = Language.from(Yaml.read(Yaml.HOME.resolve("languages/generic.yml")));
        char[] line = "key = 42 // comment".toCharArray();
        var token =
                language.maker()
                        .getTokenList(new javax.swing.text.Segment(line, 0, line.length), 0, 0);
        assertEquals(TokenTypes.MARKUP_TAG_ATTRIBUTE, token.getType());
        while (token.getType() != TokenTypes.LITERAL_NUMBER_DECIMAL_INT)
            token = token.getNextToken();
        assertEquals("42", token.getLexeme());
        assertEquals(TokenTypes.COMMENT_EOL, token.getNextToken().getNextToken().getType());
        // Initialize the built-in token mappings before taking a snapshot of the registry.
        assertEquals("text/java", ch.framedev.syntax.Formats.style("java"));
        for (String style :
                java.util.List.copyOf(org.fife.ui.rsyntaxtextarea.TokenMakerFactory.getDefaultInstance().keySet()))
            assertEquals(style, ch.framedev.syntax.Formats.style(style.substring(5)));
    }

    @Test
    void legacyAndBundledThemes() throws Exception {
        var themes = Yaml.files("themes");
        assertTrue(themes.size() >= 13);
        assertEquals("Shades of Purple", new Theme(Yaml.read(Yaml.HOME.resolve("themes/ShadesOfPurple.yml"))).name());
        for (Path path : themes) {
            var y = Yaml.read(path);
            assertTrue(y.group("syntax").data().keySet().containsAll(Theme.SYNTAX));
            var theme = new Theme(y);
            assertEquals(theme, new Theme(Yaml.parse(y.dump())));
        }
        var legacy = Yaml.read(Yaml.HOME.resolve("themes/Midnight.yml"));
        legacy.group("syntax")
                .data()
                .keySet()
                .retainAll(java.util.List.of("keyword", "comment", "string", "function", "number"));
        legacy.group("syntax").data().put("keyword", "#ABCD12");
        var upgraded = new Theme(legacy);
        assertEquals(Color.decode("#ABCD12"), upgraded.color("keyword"));
        assertNotNull(upgraded.color("type"));
        assertNotNull(upgraded.color("property"));
    }

    @Test
    void syntaxColors() throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        onEdt(
                () -> {
                    var editor = new Editor(new String[0]);
                    var config = editor.config;
                    editor.dispose();
                    var tab = new DocumentTab(null);
                    for (String name : java.util.List.of("Aurora", "Parchment")) {
                        var palette = config.themes.get(name);
                        sample(
                                tab,
                                config,
                                palette,
                                "java",
                                "@Override public User find(String id) { return"
                                        + " users.get(MAX_COUNT); } // find",
                                "User",
                                "type",
                                "String",
                                "type",
                                "find",
                                "function",
                                "get",
                                "function",
                                "MAX_COUNT",
                                "constant",
                                "@Override",
                                "annotation",
                                "// find",
                                "comment");
                        sample(
                                tab,
                                config,
                                palette,
                                "yaml",
                                "server:\n"
                                        + "  use-cache: true\n"
                                        + "  options: [null, -2.5, active] # config\n",
                                "use",
                                "property",
                                "cache",
                                "property",
                                "true",
                                "constant",
                                "null",
                                "constant",
                                "2",
                                "number",
                                "active",
                                "string",
                                "# config",
                                "comment");
                        sample(
                                tab,
                                config,
                                palette,
                                "toml",
                                "[tools]\nactive = true\nname = \"demo\"",
                                "active",
                                "property",
                                "true",
                                "constant",
                                "\"demo\"",
                                "string");
                        sample(
                                tab,
                                config,
                                palette,
                                "json",
                                "{\"theme\": \"Aurora\", \"size\": 42}",
                                "\"theme\"",
                                "property",
                                "\"Aurora\"",
                                "string",
                                "42",
                                "number");
                        sample(
                                tab,
                                config,
                                palette,
                                "xml",
                                "<tag id=\"item\">hello</tag>",
                                "tag",
                                "tag",
                                "id",
                                "property",
                                "\"item\"",
                                "string");
                        sample(
                                tab,
                                config,
                                palette,
                                "md",
                                "# Title\n**bold** and *italic* with `code`",
                                "# Title",
                                "function",
                                "`code`",
                                "string");
                        assertTrue(
                                tab.area.getFontForToken(tab.area.getTokenListForLine(0)).isBold());
                        sample(
                                tab,
                                config,
                                palette,
                                "js",
                                "let obj = { count: 20 }; log(obj);",
                                "count",
                                "property",
                                "log",
                                "function");
                        sample(
                                tab,
                                config,
                                palette,
                                "py",
                                "def load(user: User): return find(user)",
                                "load",
                                "function",
                                "User",
                                "type",
                                "find",
                                "function");
                    }
                    return null;
                });
    }

    private static void sample(
            DocumentTab tab,
            Config config,
            Theme palette,
            String ext,
            String text,
            String... expected) {
        tab.override = ext;
        tab.syntax(config.languages);
        tab.area.setText(text);
        palette.paint(tab, 15);
        var colors = new java.util.HashMap<String, Color>();
        for (int line = 0; line < tab.area.getLineCount(); line++) {
            for (var token = tab.area.getTokenListForLine(line);
                    token != null && token.isPaintable();
                    token = token.getNextToken()) {
                colors.put(token.getLexeme(), tab.area.getForegroundForToken(token));
            }
        }
        for (int i = 0; i < expected.length; i += 2)
            assertEquals(
                    palette.color(expected[i + 1]),
                    colors.get(expected[i]),
                    ext + " " + expected[i]);
        assertEquals(text, tab.area.getText());
    }

    private static void checkExplorer(Editor editor) {
        var tree = (JTree) editor.explorer.getViewport().getView();
        assertTrue(tree.getRowCount() > 0);
        for (int row = 0; row < tree.getRowCount(); row++) {
            var value = tree.getPathForRow(row).getLastPathComponent();
            var renderer =
                    tree.getCellRenderer()
                            .getTreeCellRendererComponent(
                                    tree,
                                    value,
                                    tree.isRowSelected(row),
                                    tree.isExpanded(row),
                                    tree.getModel().isLeaf(value),
                                    row,
                                    false);
            assertTrue(
                    tree.getRowBounds(row).width >= renderer.getPreferredSize().width,
                    "Explorer clipped " + value);
        }
    }

    private static void checkWelcome(Editor editor, int width, int height) {
        editor.setSize(width, height);
        editor.validate();
        checkExplorer(editor);
        var welcome = (JPanel) editor.center.getComponent(0);
        var scroll = (JScrollPane) welcome.getComponent(1);
        assertTrue(welcome.getVisibleRect().contains(scroll.getBounds()));
        scroll.doLayout();
        var grid = (JPanel) scroll.getViewport().getView();
        scroll.getViewport().doLayout();
        grid.doLayout();
        // Overflow must be reachable by scrolling, never clipped to undersized cards.
        if (grid.getHeight() > scroll.getViewport().getExtentSize().height) {
            assertTrue(scroll.getVerticalScrollBar().isVisible());
            scroll.getVerticalScrollBar().setValue(scroll.getVerticalScrollBar().getMaximum());
            assertTrue(scroll.getViewport().getViewRect().intersects(grid.getComponent(3).getBounds()));
            scroll.getVerticalScrollBar().setValue(0);
        }
        assertEquals(4, grid.getComponentCount());
        for (var card : grid.getComponents()) {
            assertTrue(card.isShowing());
            assertTrue(
                    card.getHeight() >= card.getMinimumSize().height,
                    card.getSize()
                            + " minimum "
                            + card.getMinimumSize()
                            + " welcome "
                            + welcome.getSize());
            assertTrue(card.getWidth() >= card.getMinimumSize().width,card.getSize()+" minimum "+card.getMinimumSize()+" welcome "+welcome.getSize());
        }
        var bar = editor.getJMenuBar();
        for (var item : bar.getComponents()) {
            if (item.isVisible()) assertTrue(item.getX() + item.getWidth() <= bar.getWidth());
        }
    }

    private static <T> T onEdt(Callable<T> task) throws Exception {
        var result = new FutureTask<>(task);
        SwingUtilities.invokeAndWait(result);
        return result.get();
    }

    private static void await(Callable<Boolean> condition) throws Exception {
        await(condition,20,"Timed out waiting for editor condition");
    }

    private static void await(Callable<Boolean> condition,long seconds,String failure) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds);
        while (!onEdt(condition)) {
            if (System.nanoTime() >= deadline) fail(failure);
            Thread.sleep(35);
        }
    }

    private static void wheel(Component component, int steps) {
        wheel(component, steps, InputEvent.CTRL_DOWN_MASK);
    }

    private static void wheel(Component component, int steps, int modifiers) {
        component.dispatchEvent(
                new MouseWheelEvent(
                        component,
                        MouseEvent.MOUSE_WHEEL,
                        System.currentTimeMillis(),
                        modifiers,
                        40,
                        40 + (component instanceof JComponent view ? view.getVisibleRect().y : 0),
                        0,
                        false,
                        MouseWheelEvent.WHEEL_UNIT_SCROLL,
                        3,
                        steps));
    }

    @Test
    void explorerZoom() throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        var folder = Files.createDirectory(home.resolve("zoom"));
        for (int i = 0; i < 70; i++) Files.createFile(folder.resolve("sample-" + i + ".java"));
        onEdt(
                () -> {
                    var editor = new Editor(new String[0]);
                    try {
                        editor.visible = true;
                        editor.layoutPanels();
                        editor.explorer.showFolder(folder, editor::open);
                        editor.open(null);
                        editor.setVisible(true);
                        var viewport = editor.explorer.getViewport();
                        var tree = (JTree) viewport.getView();
                        int base = tree.getFont().getSize();
                        int height = tree.getRowHeight();
                        int editorSize = editor.current().area.getFont().getSize();
                        viewport.setViewPosition(new Point(0, 12 * height));
                        int row =
                                tree.getClosestRowForLocation(
                                        40, viewport.getViewPosition().y + 40);
                        wheel(tree, -3);
                        editor.validate();
                        assertEquals(base + 3, tree.getFont().getSize());
                        assertTrue(tree.getRowHeight() > height);
                        assertEquals(editorSize, editor.current().area.getFont().getSize());
                        assertEquals(
                                row,
                                tree.getClosestRowForLocation(
                                        40, viewport.getViewPosition().y + 40));
                        checkExplorer(editor);
                        editor.apply(editor.config.themes.get("Light"));
                        assertEquals(base + 3, tree.getFont().getSize());
                        checkExplorer(editor);
                        editor.explorer.showFolder(folder, editor::open);
                        tree = (JTree) viewport.getView();
                        assertEquals(base + 3, tree.getFont().getSize());
                        wheel(tree, 1);
                        assertEquals(base + 2, tree.getFont().getSize());
                        wheel(tree, 1, 0);
                        assertEquals(base + 2, tree.getFont().getSize());
                        editor.explorer.resetZoom();
                        assertEquals(base, tree.getFont().getSize());
                        assertEquals(height, tree.getRowHeight());
                        editor.config.settings.data().put("zoomWithCtrl", false);
                        wheel(tree, -1);
                        assertEquals(base, tree.getFont().getSize());
                    } finally {
                        editor.dispose();
                    }
                    return null;
                });
    }

    private static Component control(Container parent, String label) {
        for (Component c : parent.getComponents()) {
            if (c instanceof JLabel l && label.equals(l.getText())) return l.getLabelFor();
            if (c instanceof Container child) {
                var match = control(child, label);
                if (match != null) return match;
            }
        }
        return null;
    }

    @Test
    void runActiveFile(@TempDir Path project) throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        Assumptions.assumeTrue(Files.isExecutable(Path.of("/bin/sh")));
        var script = Files.createFile(project.resolve("hello ' ; $.sh"));
        Files.writeString(project.resolve("message"), "Ran from working directory\n");
        Editor editor = onEdt(() -> new Editor(new String[0]));
        try {
            onEdt(
                    () -> {
                        editor.setVisible(true);
                        var run = editor.actions.get("run");
                        assertFalse(run.isEnabled());
                        editor.open(project.resolve("message"));
                        assertFalse(run.isEnabled());
                        editor.open(script);
                        assertTrue(run.isEnabled());
                        editor.current().area.append("cat message\nexit 7\n");
                        run.actionPerformed(null);
                        assertFalse(editor.current().dirty);
                        return null;
                    });
            await(
                    () ->
                            editor.terminals.getSelectedComponent() instanceof JediTermWidget widget
                                    && widget.getTerminalTextBuffer()
                                            .getScreenLines()
                                            .contains("Ran from working directory")
                                    && editor.terminals.getTitleAt(0).endsWith("exit 7"));
            assertEquals("cat message\nexit 7\n", Files.readString(script));
        } finally {
            onEdt(
                    () -> {
                        editor.dispose();
                        return null;
                    });
        }
    }

    private static void press(DocumentTab d, String stroke) {
        Object key = d.area.getInputMap().get(KeyStroke.getKeyStroke(stroke));
        d.area.getActionMap()
                .get(key)
                .actionPerformed(new ActionEvent(d.area, ActionEvent.ACTION_PERFORMED, stroke));
    }

    @Test
    void suggestions(@TempDir Path project) throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        var file = Files.createFile(project.resolve("Main.java"));
        Editor editor = onEdt(() -> {
            Editor e = new Editor(new String[0]);
            e.config.servers.clear();
            e.open(file);
            e.setVisible(true);
            e.toFront();
            e.current().area.requestFocusInWindow();
            return e;
        });
        try {
            // Window activation is asynchronous on WSLg and other compositors.
            // Exercise the real focused editor; never show a popup on an inactive window.
            await(() -> editor.current().area.isFocusOwner(), 20, "Completion editor did not gain keyboard focus");
            onEdt(() -> {
            var d = editor.current();
            d.area.replaceSelection("    sout");
            press(d, "ctrl SPACE");
            assertTrue(d.completion.isPopupVisible());
            press(d, "ENTER");
            assertEquals("    System.out.println();", d.area.getText());
            assertEquals(d.area.getText().indexOf(')'), d.area.getCaretPosition());
            d.area.undoLastAction();
            assertEquals("    sout", d.area.getText());
            d.area.setText("");
            d.area.replaceSelection("System.out.printl");
            press(d, "ctrl SPACE");
            press(d, "TAB");
            assertEquals("System.out.println()", d.area.getText());
            for (String[] test :
                    new String[][] {
                        {"py", "pri", "print"},
                        {"js", "console.lo", "console.log()"},
                        {"exm", "def", "define"},
                        {
                            "txt",
                            "myLocalName = 0\nmyLoc",
                            "myLocalName = 0\nmyLocalName"
                        }
                    }) {
                d.override = test[0];
                editor.configure(d);
                d.area.setText("");
                d.area.replaceSelection(test[1]);
                press(d, "ctrl SPACE");
                assertTrue(d.completion.isPopupVisible(), test[0]);
                press(d, "ENTER");
                assertEquals(test[2], d.area.getText());
            }
            return null;
            });
        } finally {
            onEdt(() -> { editor.dispose(); return null; });
        }
    }

    @Test
    void terminalAndSettings() throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        Assumptions.assumeTrue(Files.isExecutable(Path.of("/bin/sh")));
        Path folder = Files.createDirectories(home.resolve("project with spaces"));
        var file = Yaml.HOME.resolve("settings.yml");
        String original = Files.readString(file);
        Editor editor = onEdt(() -> new Editor(new String[0]));
        try {
            onEdt(
                    () -> {
                        editor.setVisible(true);
                        editor.open(null);
                        var area = editor.current().area;
                        area.append("unsaved");
                        int size = area.getFont().getSize();
                        wheel(area, -2);
                        assertEquals(size + 2, area.getFont().getSize());
                        wheel(area, 1);
                        assertEquals(size + 1, area.getFont().getSize());
                        editor.actions.get("resetZoom").actionPerformed(null);
                        assertEquals(size, area.getFont().getSize());
                        editor.explorer.showFolder(folder, editor::open);
                        editor.config.settings.data().put("shell", "/bin/sh");
                        editor.actions.get("terminal").actionPerformed(null);
                        return null;
                    });
            await(() -> editor.terminals.getSelectedComponent() instanceof JediTermWidget);
            var widget = onEdt(() -> (JediTermWidget) editor.terminals.getSelectedComponent());
            var connector = (ProcessTtyConnector) widget.getTtyConnector();
            connector.write("test -t 0 && pwd\r");
            await(
                    () ->
                            widget.getTerminalTextBuffer()
                                    .getScreenLines()
                                    .contains(folder.toString()));
            onEdt(
                    () -> {
                        editor.showTerminal(false);
                        assertTrue(connector.isConnected());
                        editor.showTerminal(true);
                        var dialog = new SettingsDialog(editor);
                        try {
                            ((JSpinner) control(dialog.getContentPane(), "Tab size")).setValue(7);
                            ((JCheckBox) control(dialog.getContentPane(), "Ctrl + wheel zoom"))
                                    .doClick();
                            dialog.save();
                        } finally {
                            dialog.dispose();
                        }
                        assertEquals(7, editor.current().area.getTabSize());
                        assertEquals(7, Yaml.read(file).number("tabSize", 1, 16));
                        assertEquals("unsaved", editor.current().area.getText());
                        int before = editor.current().area.getFont().getSize();
                        wheel(editor.current().area, -1);
                        assertEquals(before, editor.current().area.getFont().getSize());
                        assertSame(widget, editor.terminals.getSelectedComponent());
                        assertTrue(connector.isConnected());
                        return null;
                    });
            connector.write("exit\r");
            await(() -> editor.terminals.getTabCount() == 0);
            assertFalse(connector.isConnected());
        } finally {
            onEdt(
                    () -> {
                        editor.dispose();
                        return null;
                    });
            Files.writeString(file, original);
        }
    }

    @Test
    void gui() throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        SwingUtilities.invokeAndWait(
                () -> {
                    try {
                        var editor = new Editor(new String[0]);
                        try {
                            editor.setVisible(true);
                            checkWelcome(editor, 1116, 731);
                            checkWelcome(editor, 500, 350);
                            checkWelcome(editor, 1120, 740);
                            assertNull(editor.current());
                            editor.actions.get("new").actionPerformed(null);
                            assertTrue(editor.actions.get("save").isEnabled());
                            editor.actions.get("close").actionPerformed(null);
                            assertNull(editor.current());

                            var file = Yaml.HOME.resolve("settings.yml");
                            var original = Files.readString(file);
                            try {
                                editor.config.select(editor.config.themes.get("Nord"));
                                Files.writeString(file, "invalid: [");
                                assertThrows(
                                        RuntimeException.class,
                                        () -> new Config(editor.actions.keySet(), false));
                                assertEquals(
                                        "Nord",
                                        Config.recover(editor.actions.keySet()).theme.name());
                            } finally {
                                Files.writeString(file, original);
                                editor.reload();
                            }

                            for (String ext :
                                    java.util.List.of(
                                            "java", "yaml", "md", "xml", "json", "toml", "exm",
                                            "unknown")) {
                                var p = home.resolve("sample." + ext);
                                var text =
                                        switch (ext) {
                                            case "xml" -> "<document/>";
                                            case "toml" -> "[test]";
                                            case "json" -> "{\"test\":1}";
                                            case "java" -> "class Test {}";
                                            case "md" -> "# Test";
                                            case "yaml" -> "test: true";
                                            default -> "define x 12";
                                        };
                                Files.writeString(p, text + "\r\n");
                                editor.open(p);
                                var d = editor.current();
                                assertEquals(ext.equals("unknown"), d.language.equals("Generic"));
                                if (ext.equals("exm") || ext.equals("toml"))
                                    assertEquals(
                                            TokenTypes.RESERVED_WORD,
                                            d.area.getTokenListForLine(0).getType());
                                d.area.append("test");
                                assertTrue(d.dirty);
                                d.save(p);
                                assertFalse(d.dirty);
                                assertEquals(text + "\r\ntest", Files.readString(p));
                            }
                            var dialog = new ThemeEditor(editor);
                            for (var t : editor.config.themes.values()) {
                                dialog.load(t);
                                checkExplorer(editor);
                                assertEquals(
                                        t.color("sidebar"),
                                        editor.explorer.getViewport().getView().getBackground());
                                assertEquals(
                                        t.color("background"),
                                        editor.current().area.getBackground());
                                var img =
                                        new BufferedImage(
                                                editor.getWidth(),
                                                editor.getHeight(),
                                                BufferedImage.TYPE_INT_RGB);
                                var g = img.createGraphics();
                                editor.paint(g);
                                g.dispose();
                            }
                            dialog.dispose();
                            var layout = Yaml.HOME.resolve("layout.yml");
                            var keys = Yaml.HOME.resolve("keybindings.yml");
                            Files.writeString(
                                    layout,
                                    Files.readString(layout)
                                            .replace("explorer: true", "explorer: false"));
                            Files.writeString(
                                    keys, Files.readString(keys).replace("save: ctrl S", "save: ctrl alt S"));
                            editor.current().area.append("unsaved");
                            editor.reload();
                            assertTrue(editor.current().dirty);
                            assertFalse(editor.visible);
                            assertEquals(
                                    "editor.save",
                                    editor.current()
                                            .area
                                            .getInputMap()
                                            .get(Platform.shortcut("ctrl alt S")));
                            var dirty = editor.current();
                            SwingUtilities.invokeLater(
                                    () -> {
                                        for (Window w : editor.getOwnedWindows())
                                            if (w instanceof JDialog prompt
                                                    && prompt.isVisible()
                                                    && prompt.getTitle().equals("Unsaved changes"))
                                                prompt.dispose();
                                    });
                            editor.actions.get("close").actionPerformed(null);
                            assertSame(dirty, editor.current());
                            assertTrue(editor.current().area.getText().endsWith("unsaved"));
                            editor.actions.get("explorer").actionPerformed(null);
                            editor.actions.get("wrap").actionPerformed(null);
                            assertTrue(editor.current().area.getLineWrap());
                        } finally {
                            editor.dispose();
                        }
                    } catch (Exception e) {
                        throw new RuntimeException(e);
                    }
                });
    }

    @Test
    void workbench(@TempDir Path project) throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        var first = Files.writeString(project.resolve("test.txt"), "ab\ncd");
        var second = Files.writeString(project.resolve("other.md"), "# Test");
        onEdt(
                () -> {
                    var editor = new Editor(new String[0]);
                    try {
                        editor.folder(project);
                        editor.setVisible(true);
                        editor.open(first);
                        var area = (ch.framedev.syntax.CodeArea) editor.current().area;
                        area.setCaretPosition(1);
                        area.toggleCaret(4);
                        area.typeAtCarets("X", 0);
                        assertEquals("aXb\ncXd", area.getText());
                        area.undoLastAction();
                        assertEquals("ab\ncd", area.getText());
                        editor.open(second);
                        editor.views.split(JSplitPane.HORIZONTAL_SPLIT, true);
                        assertEquals(1, editor.views.other.getTabCount());
                        assertEquals(second.toRealPath(), editor.current().path);
                        editor.current().area.append(" draft");
                        var state = editor.sessions.capture(false);
                        editor.views.merge();
                        assertEquals(2, editor.tabs.getTabCount());
                        editor.actions.get("preview").actionPerformed(null);
                        editor.actions.get("minimap").actionPerformed(null);
                        var restored = new Editor(new String[0]);
                        try {
                            restored.folder(project);
                            restored.sessions.restore(state, true);
                            assertEquals("# Test draft", restored.current().area.getText());
                            assertTrue(restored.current().dirty);
                            assertEquals("# Test", Files.readString(second));
                        } finally {
                            restored.dispose();
                        }
                        assertTrue(Views.markup("# Hello", true).contains("<h1>"));
                        assertFalse(
                                Views.markup(
                                                "<script>alert(1)</script><img"
                                                        + " src='http://example.com'>",
                                                false)
                                        .contains("script"));
                        return null;
                    } finally {
                        editor.dispose();
                    }
                });
    }

    @Test
    void javaDebug(@TempDir Path root) throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        var file =
                Files.writeString(
                        root.resolve("Example.java"),
                        "package demo;\n"
                                + "public class Example { public static void main(String[] args){\n"
                                + "int x=1;\n"
                                + "x++;\n"
                                + "System.out.println(x);\n"
                                + "}}");
        var editor =
                onEdt(
                        () -> {
                            var e = new Editor(new String[0]);
                            e.config.servers.clear();
                            e.setVisible(true);
                            e.open(file);
                            e.current()
                                    .area
                                    .setCaretPosition(e.current().area.getLineStartOffset(3));
                            e.actions.get("breakpoint").actionPerformed(null);
                            e.actions.get("debug").actionPerformed(null);
                            return e;
                        });
        try {
            await(() -> editor.actions.get("resume").isEnabled());
            onEdt(
                    () -> {
                        editor.actions.get("step").actionPerformed(null);
                        return null;
                    });
            await(
                    () ->
                            editor.actions.get("resume").isEnabled()
                                    && editor.current().area.getCaretLineNumber() == 4);
            onEdt(
                    () -> {
                        editor.actions.get("resume").actionPerformed(null);
                        return null;
                    });
            await(() -> !editor.actions.get("stopDebug").isEnabled());
            assertFalse(Files.exists(root.resolve("Example.class")));
        } finally {
            onEdt(
                    () -> {
                        editor.dispose();
                        return null;
                    });
        }
    }

    @Test
    void extensionRegistersCommandAndTheme(@TempDir Path root) throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        var source = Files.writeString(root.resolve("TestExtension.java"), """
                package sample;
                import ch.framedev.extensions.*;
                public class TestExtension implements FrameExtension {
                    public String id() { return "test"; }
                    public String name() { return "Test"; }
                    public void activate(ExtensionContext context) throws Exception {
                        context.registerCommand("hello", "Hello", () -> context.replaceSelection("extension works"));
                        context.registerFormatter("python","Test Python Formatter",(text,width)->text.strip()+Character.toString(10));
                        context.registerNpmLanguageServer("python", java.util.List.of("pyright-langserver", "--stdio"), java.util.List.of("pyright@1.1.414"));
                        try (var in = getClass().getResourceAsStream("/test-theme.yml")) {
                            context.registerTheme(new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
                        }
                    }
                }
                """);
        var compiled = Files.createDirectory(root.resolve("classes"));
        var compiler = javax.tools.ToolProvider.getSystemJavaCompiler();
        Assumptions.assumeTrue(compiler != null);
        assertEquals(0, compiler.run(null, null, null, "--release", "25", "-cp",
                System.getProperty("java.class.path"), "-d", compiled.toString(), source.toString()));
        var jar = root.resolve("test-extension.jar");
        try (var archive = new java.util.jar.JarOutputStream(Files.newOutputStream(jar))) {
            archive.putNextEntry(new java.util.jar.JarEntry("sample/TestExtension.class"));
            Files.copy(compiled.resolve("sample/TestExtension.class"), archive); archive.closeEntry();
            archive.putNextEntry(new java.util.jar.JarEntry("META-INF/services/ch.framedev.extensions.FrameExtension"));
            archive.write("sample.TestExtension".getBytes(java.nio.charset.StandardCharsets.UTF_8)); archive.closeEntry();
            archive.putNextEntry(new java.util.jar.JarEntry("test-theme.yml"));
            try (var in = Yaml.openResource("themes/ShadesOfPurple.yml")) {
                archive.write(new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8)
                        .replace("name: Shades of Purple", "name: Test Extension Purple").getBytes(java.nio.charset.StandardCharsets.UTF_8));
            }
            archive.closeEntry();
        }
        onEdt(() -> {
            var editor = new Editor(new String[0]);
            try (var host = new ExtensionHost(editor)) {
                assertTrue(host.languageEnabled("java"));
                assertTrue(host.languageEnabled("yaml"));
                assertTrue(host.languageEnabled("json"));
                assertFalse(host.languageEnabled("python"));
                host.activate(jar);
                assertTrue(host.languageEnabled("python"));
                assertEquals(java.util.List.of("pyright@1.1.414"),host.languageServerPackages("python"));
                assertFalse(host.languageEnabled("php"));
                editor.open(null);
                editor.actions.get("extension.test.hello").actionPerformed(null);
                assertEquals("extension works", editor.current().area.getText());
                assertEquals("Test Python Formatter", host.formatters("PYTHON").getFirst().title());
                assertEquals("def x(): pass\n", host.formatters("PYTHON").getFirst().formatter().format("def x(): pass  ",4));
                assertTrue(editor.config.themes.containsKey("Test Extension Purple"));
            } finally { editor.dispose(); }
            return null;
        });
    }

    @Test
    void stopsOwnedRunAndConfirmsExit(@TempDir Path root) throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        Path marker = root.resolve("pid.txt");
        Path program = Files.writeString(root.resolve("Wait.java"),
                "class Wait { public static void main(String[] args) throws Exception { java.nio.file.Files.writeString(java.nio.file.Path.of(\"pid.txt\"),Long.toString(ProcessHandle.current().pid())); Thread.sleep(60000); } }");
        Editor editor = onEdt(() -> {
            var e = new Editor(new String[0]);
            e.setVisible(true);
            e.terminals.execute(root, "Stop test", java.util.List.of("java", program.toString()), java.util.Map.of());
            return e;
        });
        ProcessHandle owned = null;
        try {
            try { await(() -> editor.actions.get("stopRun").isEnabled()
                    && editor.terminals.getSelectedComponent() instanceof com.jediterm.terminal.ui.JediTermWidget
                    && Files.isRegularFile(marker) && !Files.readString(marker).isBlank()); }
            catch (AssertionError error) { fail("Run did not start: "+onEdt(()->editor.status.getText()),error); }
            owned=ProcessHandle.of(Long.parseLong(Files.readString(marker))).orElseThrow();
            assertTrue(owned.isAlive());
            onEdt(() -> { editor.actions.get("stopRun").actionPerformed(null); return null; });
            await(() -> editor.terminals.getTabCount() > 0 && editor.terminals.getTitleAt(0).contains("stopped (exit"));
            assertFalse(onEdt(() -> editor.actions.get("stopRun").isEnabled()));
            assertFalse(owned.isAlive(),"Owned process must actually exit");
        } finally {
            onEdt(() -> { editor.dispose(); return null; });
            if(owned!=null&&owned.isAlive())owned.destroyForcibly();
        }
    }


    private static java.util.stream.Stream<Component> runConfigComponents(Component component) {
        return java.util.stream.Stream.concat(java.util.stream.Stream.of(component),
            component instanceof Container container ? java.util.Arrays.stream(container.getComponents()).flatMap(EditorTest::runConfigComponents) : java.util.stream.Stream.empty());
    }

    @Test void runConfigurationManagerSavesTemplate(@TempDir Path root) throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        onEdt(()->{
            var editor=new Editor(new String[0]);
            try {
                editor.folder(root);editor.setVisible(true);
                var failure=new java.util.concurrent.atomic.AtomicReference<Throwable>();
                var timer=new javax.swing.Timer(600,event->{
                    JDialog dialog=null;
                    try {
                        dialog=java.util.Arrays.stream(editor.getOwnedWindows()).filter(w->w instanceof JDialog j&&j.isVisible()&&j.getTitle().equals("Run configurations")).map(w->(JDialog)w).findFirst().orElseThrow();
                        var items=runConfigComponents(dialog).toList();
                        var templates=(JComboBox<?>)items.stream().filter(c->c instanceof JComboBox<?>).findFirst().orElseThrow();
                        templates.setSelectedItem("Python • Current file");
                        java.util.function.Function<String,JButton> button=text->(JButton)items.stream().filter(c->c instanceof JButton b&&text.equals(b.getText())).findFirst().orElseThrow();
                        button.apply("Use template").doClick(0);
                        button.apply("Save").doClick(0);
                        var list=(JList<?>)items.stream().filter(c->c instanceof JList<?>).findFirst().orElseThrow();
                        assertEquals(1,list.getModel().getSize());
                        assertEquals("Python • Current file",list.getModel().getElementAt(0));
                        String output=System.getProperty("frame.test.preview","");
                        if(!output.isBlank()){
                            var image=new BufferedImage(dialog.getWidth(),dialog.getHeight(),BufferedImage.TYPE_INT_RGB);
                            var graphics=image.createGraphics();dialog.printAll(graphics);graphics.dispose();
                            javax.imageio.ImageIO.write(image,"png",Path.of(output).toFile());
                        }
                        button.apply("Close").doClick(0);
                    }catch(Throwable ex){failure.set(ex);}
                    finally {if(dialog!=null&&dialog.isDisplayable())dialog.dispose();}
                });timer.setRepeats(false);timer.start();
                editor.actions.get("runConfig").actionPerformed(null);
                if(failure.get()!=null)throw new AssertionError(failure.get());
            }finally{editor.dispose();}
            return null;
        });
    }



    @Test void themedProblemsStructureAndDebugPanels(@TempDir Path root) throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        onEdt(()->{
            var editor=new Editor(new String[0]);
            try{
                var file=Files.writeString(root.resolve("Example.java"),"class Example {}");
                editor.folder(root);editor.open(file);editor.setVisible(true);
                var theme=editor.config.theme;
                editor.actions.get("structure").actionPerformed(null);
                assertTrue(editor.navigation.structureVisible());
                assertTrue(editor.navigation.structurePanel().isShowing());
                assertEquals(theme.color("sidebar"),editor.navigation.structurePanel().getBackground());
                assertEquals(0,editor.terminals.getTabCount());
                editor.actions.get("problems").actionPerformed(null);
                assertEquals(theme.color("sidebar"),editor.code.problemsPanel().getViewport().getView().getBackground());
                editor.terminals.panel("Debug",editor.debugger.debugPanel());
                var output=runConfigComponents(editor.debugger.debugPanel()).filter(c->c instanceof JTextArea).findFirst().orElseThrow();
                assertEquals(theme.color("sidebar"),output.getBackground());
                var light=editor.config.themes.get("Light");
                editor.apply(light);
                assertEquals(light.color("sidebar"),editor.code.problemsPanel().getViewport().getView().getBackground());
                assertEquals(light.color("sidebar"),output.getBackground());
                editor.apply(theme);
                editor.actions.get("structure").actionPerformed(null);
                assertFalse(editor.navigation.structureVisible());
                assertFalse(editor.navigation.structurePanel().isShowing());
            } finally {editor.dispose();}
            return null;
        });
    }

    @Test void configurationExplorerReturnsToProject(@TempDir Path root) throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        onEdt(()->{
            var editor=new Editor(new String[0]);
            try {
                editor.folder(root);
                editor.actions.get("config").actionPerformed(null);
                assertEquals(Yaml.HOME,editor.explorer.directory());
                assertEquals(root,editor.projectDirectory());
                assertEquals(root.toString(),editor.sessions.capture(false).folder());
                assertTrue(editor.actions.get("backToProject").isEnabled());
                editor.actions.get("config").actionPerformed(null);
                editor.actions.get("backToProject").actionPerformed(null);
                assertEquals(root,editor.explorer.directory());
                assertEquals(root,editor.projectDirectory());
                assertFalse(editor.actions.get("backToProject").isEnabled());
            }finally{editor.dispose();}
            return null;
        });
    }

    @Test
    void closeProjectReturnsToWelcome(@TempDir Path root) throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        Path source = Files.writeString(root.resolve("file.txt"), "test");
        var closed = onEdt(() -> {
            var editor = new Editor(new String[0]);
            try {
                assertNull(editor.sessions.capture(false).folder(), "Fallback home is not an opened project");
                editor.folder(root);
                assertEquals(root.toString(), editor.sessions.capture(false).folder());
                editor.open(source);
                assertEquals(1, editor.documents.size());
                editor.closeProject();
                assertTrue(editor.documents.isEmpty());
                assertEquals(Path.of(System.getProperty("user.home")).toAbsolutePath().normalize(), editor.explorer.directory());
                assertEquals("Frame Editor", editor.getTitle());
                var state = editor.sessions.capture(false);
                assertNull(state.folder(), "Closing the project must not persist the fallback home");
                assertEquals(java.util.List.of(root.toString()), state.recent());
                return state;
            } finally { editor.dispose(); }
        });
        new Sessions.RecoveryStore(Yaml.HOME.resolve("session.json")).persist(closed);
        onEdt(() -> {
            var editor = new Editor(new String[0]);
            try {
                editor.startSession(true);
                assertNull(editor.selectedProjectDirectory());
                assertTrue(editor.documents.isEmpty());
                assertEquals("Frame Editor", editor.getTitle());
                assertEquals(closed.recent(),editor.sessions.capture(false).recent(),
                        "Session restore must not add the explorer fallback to recent projects");
            } finally { editor.dispose(); }
            return null;
        });
    }

    @Test
    void formattingShortcut(@TempDir Path root) throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        String original = "class Test{public void run(){int a=1;}}";
        var file = Files.writeString(root.resolve("Test.java"), original);
        var editor =
                onEdt(
                        () -> {
                            var e = new Editor(new String[0]);
                            e.config.servers.clear();
                            e.setVisible(true);
                            e.open(file);
                            press(e.current(), Platform.MAC ? "meta alt L" : "ctrl alt L");
                            return e;
                        });
        try {
            await(() -> editor.current().dirty);
            onEdt(
                    () -> {
                        var d = editor.current();
                        assertTrue(
                                d.area.getText()
                                        .contains("\n    public void run() {\n        int a = 1;"));
                        assertEquals(original, Files.readString(file));
                        d.area.undoLastAction();
                        assertEquals(original, d.area.getText());
                        return null;
                    });
        } finally {
            onEdt(
                    () -> {
                        editor.dispose();
                        return null;
                    });
        }
    }

    @Test
    void changesView(@TempDir Path project) throws Exception {
        Assumptions.assumeTrue(Files.isExecutable(Path.of("/usr/bin/git")));
        Git.git(project, "init");
        Files.writeString(project.resolve("new file.txt"), "text\n");
        assertTrue(Git.git(project, "status", "--short").contains("new file.txt"));
        Git.git(project, "add", "--", "new file.txt");
        assertTrue(Git.git(project, "diff", "--cached").contains("+text"));
        assertEquals(
                java.util.List.of("mvn", "clean", "package"),
                ProjectTools.buildCommand(project, false, "clean package"));
        Files.createFile(project.resolve("gradlew"));
        assertEquals(
                java.util.List.of("sh", project.resolve("gradlew").toString(), "test"),
                ProjectTools.buildCommand(project, true, "test"));
    }
    private static <T extends Component> T findComponent(Component root, Class<T> type, String name) {
        if (type.isInstance(root) && (name == null || name.equals(root.getName()))) return type.cast(root);
        if (root instanceof Container container) for (Component child : container.getComponents()) {
            T found = findComponent(child, type, name);
            if (found != null) return found;
        }
        return null;
    }

    @Test
    void libraryDefinitionOpensReadOnlyMethod(@TempDir Path project) throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        String source = "class Main { void run() { javax.swing.JOptionPane.showMessageDialog(null, \"hello\"); } }";
        Path file = Files.writeString(project.resolve("Main.java"),source);
        Editor editor=onEdt(()->{
            var e=new Editor(new String[0]); e.folder(project); e.open(file); e.setVisible(true); return e;
        });
        try {
            var tab=onEdt(editor::current);
            assertFalse(onEdt(editor::getIconImages).isEmpty());
            onEdt(()->{
                var menu=tab.area.getPopupMenu();
                assertTrue(java.util.Arrays.stream(menu.getComponents()).anyMatch(c->c instanceof JMenu m && "Navigate".equals(m.getText())));
                return null;
            });
            int position=source.indexOf("showMessageDialog")+3;
            var definition=tab.server.query(source,(service,id)->service.definition(new org.eclipse.lsp4j.DefinitionParams(id,
                    new org.eclipse.lsp4j.Position(0,position)))).get(48,TimeUnit.SECONDS);
            assertNotNull(definition);
            onEdt(()->{
                var r=tab.area.modelToView2D(position);
                int modifier=Platform.MAC?InputEvent.META_DOWN_MASK:InputEvent.CTRL_DOWN_MASK;
                tab.area.dispatchEvent(new MouseEvent(tab.area,MouseEvent.MOUSE_CLICKED,System.currentTimeMillis(),modifier,
                        (int)r.getX()+1,(int)(r.getY()+r.getHeight()/2),1,false,MouseEvent.BUTTON1));
                return null;
            });
            await(()->{
                var target=editor.current();
                if(target!=null && target.readOnly()){
                    assertNull(target.path);
                    assertFalse(target.area.isEditable());
                    assertTrue(target.area.getText().contains("showMessageDialog"));
                    assertNotNull(target.area.getSelectedText());
                    assertTrue(target.area.getSelectedText().contains("showMessageDialog"),target.area.getSelectedText());
                    return true;
                }
                return false;
            });
            System.out.println("CTRL-CLICK LIBRARY METHOD TAB VERIFIED");
        } finally { onEdt(()->{for(Window window:editor.getOwnedWindows()) window.dispose(); editor.dispose();return null;}); }
    }
    @Test
    void javaProjectProblemsIncludeUnopenedFiles(@TempDir Path project) throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        Files.writeString(project.resolve("pom.xml"),"""
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                <modelVersion>4.0.0</modelVersion><groupId>demo</groupId><artifactId>inspect</artifactId><version>1</version>
                <properties><maven.compiler.release>17</maven.compiler.release></properties>
                </project>
                """);
        var src=Files.createDirectories(project.resolve("src/main/java/demo"));
        Path main=Files.writeString(src.resolve("Main.java"),"package demo; class Main {}");
        Path broken=Files.writeString(src.resolve("Broken.java"),"package demo; class Broken { int value = \"text\"; }");
        Editor editor=onEdt(()->{var e=new Editor(new String[0]);e.folder(project);e.open(main);e.setVisible(true);return e;});
        try{
            var tab=onEdt(editor::current);
            assertNotNull(tab.server);
            onEdt(()->{editor.status();assertTrue(editor.actions.get("inspectJavaProject").isEnabled());return null;});
            SwingUtilities.invokeLater(()->editor.actions.get("inspectJavaProject").actionPerformed(null));
            var list=onEdt(()->findComponent(editor.code.problemsPanel(),JList.class,"problemsList"));
            assertNotNull(list);
            await(()->{
                boolean header=false;
                for(int i=0;i<list.getModel().getSize();i++){
                    String row=list.getModel().getElementAt(i).toString();
                    if(row.contains("Broken.java"))header=true;
                    else if(header && row.toLowerCase(java.util.Locale.ROOT).contains("type mismatch")){
                        list.setSelectedIndex(i);return true;
                    }
                }
                return false;
            },100,"JDT closed-file diagnostic did not reach Problems panel");
            assertEquals(main.toRealPath(),onEdt(editor::current).path,"Verification must not open the failing file");
            onEdt(()->{var go=findComponent(editor.code.problemsPanel(),JButton.class,"problemsGoTo");
                var fix=findComponent(editor.code.problemsPanel(),JButton.class,"problemsQuickFix");
                assertTrue(go.isEnabled());assertFalse(fix.isEnabled(),"Closed-file Quick Fix must first open current source");go.doClick();return null;});
            assertEquals(broken.toRealPath(),onEdt(editor::current).path);
            await(()->editor.current().area.getParserNotices().stream().anyMatch(n->n.getMessage().contains("Type mismatch")),45,"Opened file did not receive its own live diagnostic");
        }finally{onEdt(()->{for(Window w:editor.getOwnedWindows())w.dispose();editor.dispose();return null;});}
    }

    @Test
    void javaParameterInformationAndOrganizeImports(@TempDir Path project) throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        String source="package demo;\nimport java.util.Set;\nimport java.util.List;\nclass Main { void run() { List<String> list = List.of(); list.get(0); } }";
        Path file=Files.writeString(Files.createDirectories(project.resolve("src/demo")).resolve("Main.java"),source);
        Editor editor=onEdt(()->{var e=new Editor(new String[0]);e.folder(project);e.open(file);e.setVisible(true);return e;});
        try {
            var tab=onEdt(editor::current);
            int offset=source.indexOf("get(")+4;
            var pos=new org.eclipse.lsp4j.Position(3, offset-source.lastIndexOf('\n',offset)-1);
            assertNotNull(tab.server);
            var help=tab.server.query(source,(s,id)->s.signatureHelp(new org.eclipse.lsp4j.SignatureHelpParams(id,pos)),45).get(80,TimeUnit.SECONDS);
            assertNotNull(help);
            assertFalse(help.getSignatures().isEmpty());
            onEdt(()->{tab.area.setCaretPosition(offset);editor.status();return null;});
            SwingUtilities.invokeLater(()->editor.actions.get("parameterInfo").actionPerformed(null));
            await(()->{
                for(Window w:editor.getOwnedWindows())if(w instanceof JDialog dialog && dialog.isShowing()
                        && "Java parameter information".equals(dialog.getTitle())){
                    var area=findComponent(dialog,JTextArea.class,"javaSignatureInformation");
                    if(area==null)continue;
                    assertTrue(area.getText().contains("get(") && area.getText().contains("int"),area.getText());
                    dialog.dispose();return true;
                }
                return false;
            },45,"Real JDT parameter information did not appear");
            onEdt(()->{tab.area.setCaretPosition(source.indexOf("get(")+1);return null;});
            SwingUtilities.invokeLater(()->editor.actions.get("javaSymbolDocumentation").actionPerformed(null));
            await(()->{
                for(Window w:editor.getOwnedWindows())if(w instanceof JDialog dialog && dialog.isShowing()
                        && "Java symbol documentation".equals(dialog.getTitle())){
                    var area=findComponent(dialog,JTextArea.class,"javaSymbolDocumentation");
                    if(area==null)continue;
                    assertTrue(area.getText().contains("get(") && area.getText().contains("int"),area.getText());
                    dialog.dispose();return true;
                }
                return false;
            },45,"Real JDT symbol documentation did not appear");
            SwingUtilities.invokeLater(()->editor.actions.get("organizeJavaImports").actionPerformed(null));
            await(()->{
                for(Window w:editor.getOwnedWindows())if(w instanceof JDialog dialog && dialog.isShowing() && "Quick fixes".equals(dialog.getTitle())){
                    var pane=findComponent(dialog,JOptionPane.class,null);
                    if(pane==null)continue;
                    for(Object choice:pane.getSelectionValues())if(choice.toString().toLowerCase(java.util.Locale.ROOT).contains("organize imports")){
                        pane.setInputValue(choice);pane.setValue(JOptionPane.OK_OPTION);return true;
                    }
                    fail("Organize imports action not offered");
                }
                return false;
            },45,"Real JDT organize imports choice did not appear");
            await(()->{
                for(Window w:editor.getOwnedWindows())if(w instanceof JDialog dialog && dialog.isShowing() && dialog.getTitle().startsWith("Quick Fix:")){
                    var after=findComponent(dialog,JTextArea.class,"refactoringAfter");
                    if(after==null)continue;
                    assertFalse(after.getText().contains("import java.util.Set;"));
                    assertTrue(after.getText().contains("import java.util.List;"));
                    findComponent(dialog,JOptionPane.class,null).setValue("Apply");return true;
                }
                return false;
            },30,"Organize imports preview did not appear");
            await(()->!tab.area.getText().contains("import java.util.Set;"));
            assertEquals(source,Files.readString(file),"Unsaved change must stay in editor");
        }finally{onEdt(()->{for(Window w:editor.getOwnedWindows())w.dispose();editor.dispose();return null;});}
    }

    @Test
    void javaOrganizeImportsOnExplicitSaveAndPaste(@TempDir Path project)throws Exception{
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        String source="package demo;\nimport java.util.Set;\nimport java.util.List;\nclass Main { List<String> list; }\n";
        Path file=Files.writeString(project.resolve("Main.java"),source);
        Editor editor=onEdt(()->{var e=new Editor(new String[0]);e.folder(project);e.open(file);e.setVisible(true);return e;});
        try{
            var tab=onEdt(editor::current);
            await(()->tab.server!=null&&tab.server.connectionGeneration()>=0,90,"Actual JDT connection");
            // Explicit Save defaults to unchanged imports.
            onEdt(()->{editor.config.settings.data().put("javaOrganizeImportsOnSave",false);tab.area.append(" ");editor.actions.get("save").actionPerformed(null);return null;});
            assertTrue(Files.readString(file).contains("import java.util.Set;"));
            onEdt(()->{editor.config.settings.data().put("javaOrganizeImportsOnSave",true);editor.actions.get("save").actionPerformed(null);return null;});
            await(()->!Files.readString(file).contains("import java.util.Set;"),30,"Actual JDT import after explicit save");
            assertTrue(Files.readString(file).contains("import java.util.List;"));
            // Use the same paste entry point with a synthetic local input, not the user's system clipboard.
            onEdt(()->{editor.pasteAndOrganize(tab,()->tab.area.setText(source));return null;});
            await(()->!tab.area.getText().contains("import java.util.Set;"),30,"Actual JDT import after paste");
            assertTrue(tab.area.getText().contains("import java.util.List;"));
            assertFalse(Files.readString(file).equals(source),"Paste remains unsaved");
        }finally{onEdt(()->{for(Window w:editor.getOwnedWindows())w.dispose();editor.dispose();return null;});}
    }

    @Test
    void javaQuickFixTargetsCaretWhenTwoErrorsShareLine(@TempDir Path project)throws Exception{
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        String source="class Main { void run() { ArrayList<String> list; Date date; } }";
        Path file=Files.writeString(project.resolve("Main.java"),source);
        Editor editor=onEdt(()->{var e=new Editor(new String[0]);e.folder(project);e.open(file);e.setVisible(true);return e;});
        try{
            var tab=onEdt(editor::current);
            await(()->tab.area.getParserNotices().stream().anyMatch(n->n.getMessage().contains("ArrayList"))
                    && tab.area.getParserNotices().stream().anyMatch(n->n.getMessage().contains("Date")),90,"Both real JDT diagnostics must arrive");
            onEdt(()->{tab.area.setCaretPosition(source.indexOf("Date")+2);return null;});
            SwingUtilities.invokeLater(()->editor.actions.get("quickFix").actionPerformed(null));
            await(()->{
                for(Window w:editor.getOwnedWindows())if(w instanceof JDialog dialog && dialog.isShowing() && "Quick fixes".equals(dialog.getTitle())){
                    var options=findComponent(dialog,JOptionPane.class,null);if(options==null)continue;
                    var choices=java.util.Arrays.stream(options.getSelectionValues()).map(Object::toString).toList();
                    assertTrue(choices.stream().anyMatch(v->v.contains("Import 'Date' (java.util)")),choices.toString());
                    assertTrue(choices.stream().anyMatch(v->v.contains("Import 'Date' (java.sql)")),choices.toString());
                    assertFalse(choices.stream().anyMatch(v->v.contains("Import")&&v.contains("ArrayList")),choices.toString());
                    String pick=choices.stream().filter(v->v.contains("Import 'Date' (java.util)")).findFirst().orElseThrow();
                    options.setInputValue(pick);options.setValue(JOptionPane.OK_OPTION);return true;
                }
                return false;
            },45,"Quick Fix chooser did not target Date at the caret");
            await(()->{
                for(Window w:editor.getOwnedWindows())if(w instanceof JDialog dialog && dialog.isShowing() && dialog.getTitle().startsWith("Quick Fix:")){
                    var after=findComponent(dialog,JTextArea.class,"refactoringAfter");if(after==null)continue;
                    assertTrue(after.getText().contains("import java.util.Date;"));
                    assertFalse(after.getText().contains("import java.util.ArrayList;"));
                    findComponent(dialog,JOptionPane.class,null).setValue("Apply");return true;
                }
                return false;
            },45,"Selected Date fix must expose its actual edit preview");
            await(()->tab.area.getText().contains("import java.util.Date;"));
            assertEquals(source,Files.readString(file));
        }finally{onEdt(()->{for(Window w:editor.getOwnedWindows())w.dispose();editor.dispose();return null;});}
    }

    @Test
    void javaCheckedExceptionOffersAddThrowsQuickFix(@TempDir Path project) throws Exception {
        diagnosticFix(project,"import java.io.IOException; import java.nio.file.*; class Main { void run() { Files.readString(Path.of(\"x\")); } }",
                "readString","Add throws",null,"throws IOException","IOException");
    }

    @Test
    void diagnosticHoverOffersRealJavaQuickFix(@TempDir Path project) throws Exception {
        diagnosticFix(project, "class Main { void run() { Exception e = new Exception(); e.toStrinsg(); } }",
                "toStrinsg", "toString", null, "e.toString()");
    }

    @Test
    void quickFixOffersMultipleImports(@TempDir Path project) throws Exception {
        diagnosticFix(project, "class Main { Date value; }", "Date", "java.util", "java.sql", "import java.util.Date;");
    }

    private static void diagnosticFix(Path project, String source, String symbol, String wanted, String alternative, String result) throws Exception {
        diagnosticFix(project,source,symbol,wanted,alternative,result,symbol);
    }

    private static void diagnosticFix(Path project, String source, String symbol, String wanted, String alternative, String result,String diagnosticMessage) throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        assertTrue(LanguagePacks.installed(java.util.List.of("jdtls")), "Real JDT LS is required; configure FRAME_JDTLS_HOME or install the bundled server");
        Path file = Files.writeString(project.resolve("Main.java"), source);
        Editor editor = onEdt(() -> {
            var e = new Editor(new String[0]);
            e.folder(project);
            e.open(file);
            e.setVisible(true);
            e.toFront();
            return e;
        });
        try {
            var tab = onEdt(editor::current);
            // Separate cold extraction/import and transport startup from the actual
            // diagnostic check. A green result still requires a real diagnostic,
            // the matching Quick Fix, and its reviewed edit below.
            long startup=System.nanoTime()+TimeUnit.SECONDS.toNanos(120);
            while(!onEdt(()->tab.server!=null&&tab.server.connectionGeneration()>=0)){
                if(System.nanoTime()>=startup)fail("JDT did not become ready: "+onEdt(()->tab.server==null?"not connected":tab.server.progress()));
                Thread.sleep(150);
            }
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(90);
            while (!onEdt(() -> tab.area.getParserNotices().stream().anyMatch(n -> n.getMessage().contains(diagnosticMessage)))) {
                if (System.nanoTime() >= deadline) fail("Ready JDT did not publish expected diagnostic: "+diagnosticMessage+"; "+onEdt(()->tab.server==null?"disconnected":tab.server.progress())+"; observed: "+onEdt(()->tab.area.getParserNotices().stream().map(n->n.getMessage()).toList()));
                Thread.sleep(200);
            }
            onEdt(() -> {
                var rect = tab.area.modelToView2D(source.indexOf(symbol) + 1);
                tab.area.dispatchEvent(new MouseEvent(tab.area, MouseEvent.MOUSE_MOVED, System.currentTimeMillis(),
                        0, (int) rect.getX() + 1, (int) (rect.getY() + rect.getHeight() / 2), 0, false));
                return null;
            });
            await(() -> findComponent(editor.getLayeredPane(), JPanel.class, "diagnosticHover") != null);
            var fix = onEdt(() -> findComponent(editor.getLayeredPane(), JButton.class, "diagnosticQuickFix"));
            assertNotNull(fix);
            SwingUtilities.invokeLater(fix::doClick);
            await(() -> {
                for (Window window : editor.getOwnedWindows()) {
                    if (window instanceof JDialog dialog && dialog.isShowing() && "Quick fixes".equals(dialog.getTitle())) {
                        var options = findComponent(dialog, JOptionPane.class, null);
                        if (options == null) continue;
                        if (alternative != null) assertTrue(java.util.Arrays.stream(options.getSelectionValues()).anyMatch(v -> v.toString().contains(alternative)), "Expected the other import option");
                        for (Object choice : options.getSelectionValues()) {
                            if (choice.toString().contains(wanted)) {
                                options.setInputValue(choice);
                                options.setValue(JOptionPane.OK_OPTION);
                                return true;
                            }
                        }
                        options.setValue(JOptionPane.CANCEL_OPTION);
                        fail("Expected JDT quick fix: " + wanted);
                    }
                }
                return false;
            },75,"Timed out waiting for actual JDT Quick Fix choices");
            await(() -> {
                for(Window window:editor.getOwnedWindows()) if(window instanceof JDialog dialog && dialog.isShowing()
                        && dialog.getTitle().startsWith("Quick Fix:")) {
                    var preview = findComponent(dialog,JPanel.class,"refactoringPreview");
                    if(preview==null)continue;
                    var before=findComponent(dialog,JTextArea.class,"refactoringBefore");
                    var after=findComponent(dialog,JTextArea.class,"refactoringAfter");
                    assertEquals(source,before.getText());
                    assertTrue(after.getText().contains(result));
                    var options=findComponent(dialog,JOptionPane.class,null);
                    options.setValue("Apply");return true;
                }
                return false;
            },30,"Timed out waiting for reviewed Quick Fix preview");
            await(() -> tab.area.getText().contains(result));
            System.out.println("DIAGNOSTIC HOVER QUICK FIX VERIFIED: " + wanted);
        } finally {
            onEdt(() -> { for (Window window : editor.getOwnedWindows()) window.dispose(); editor.dispose(); return null; });
        }
    }
    @Test
    void nativeLinuxCompletionAndTyping(@TempDir Path project) throws Exception {
        Assumptions.assumeTrue(Platform.LINUX && "true".equals(System.getenv("FRAME_REQUIRE_NATIVE_KEYS")));
        assertFalse(GraphicsEnvironment.isHeadless(), "Linux keyboard test requires Xvfb");
        Path sourceFolder = Files.createDirectories(project.resolve("src/demo"));
        Files.writeString(sourceFolder.resolve("Helper.java"),
                "package demo; public class Helper { public int frameUniqueField=1; /** Returns the Frame documentation test value. */ public String frameUniqueMethod() { return \"ok\"; } }");
        String source = "package demo; class Main { void run() { new Helper().frameUniqueM; } }";
        Path file = Files.writeString(sourceFolder.resolve("Main.java"), source);
        Editor editor = onEdt(() -> {
            var e = new Editor(new String[0]);
            e.folder(project);
            e.config.settings.data().put("autoComplete", false);
            e.open(file);
            e.setVisible(true);
            e.toFront();
            e.current().area.requestFocusInWindow();
            return e;
        });
        try {
            var tab = onEdt(editor::current);
            var completionStatus = new java.util.concurrent.atomic.AtomicReference<String>("");
            onEdt(() -> {
                tab.completion.status = msg -> {
                    completionStatus.set(msg);
                    editor.status.setText(msg);
                };
                return null;
            });
            Robot robot = new Robot();
            robot.setAutoDelay(35);
            await(() -> tab.area.isFocusOwner());
            onEdt(() -> {
                assertNotNull(tab.server, "Bundled Java language server");
                tab.area.setCaretPosition(source.indexOf("frameUniqueM") + "frameUniqueM".length());
                return null;
            });
            tap(robot, KeyEvent.VK_E);
            robot.waitForIdle();
            assertEquals(source.replace("frameUniqueM", "frameUniqueMe"), onEdt(tab.area::getText));
            Thread.sleep(400);
            assertFalse(onEdt(tab.completion::isPopupVisible));
            chord(robot, false);
            long keyDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (!completionStatus.get().startsWith("Language server:")) {
                if (System.nanoTime() >= keyDeadline)
                    fail("Ctrl+Space did not request LSP completion; status=" + completionStatus.get());
                Thread.sleep(50);
            }
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(90);
            while (!onEdt(() -> tab.completion.isPopupVisible() &&
                    tab.completion.getCompletionProvider().getCompletions(tab.area).stream()
                            .anyMatch(c -> c.getInputText().contains("frameUniqueMethod")))) {
                if (System.nanoTime() >= deadline) fail("JDT completion did not appear: " + completionStatus.get());
                Thread.sleep(500);
                if (completionStatus.get().equals("Language server: no matching suggestions")
                        || completionStatus.get().startsWith("Language server not ready:")) chord(robot, false);
            }
            onEdt(() -> {
                assertTrue(tab.area.isFocusOwner(), "Popup must retain editor focus");
                assertTrue(editor.getLayeredPane().getComponentsInLayer(JLayeredPane.POPUP_LAYER).length > 0,
                           "Completion must be an inline overlay");
                return null;
            });
            tap(robot, KeyEvent.VK_RIGHT);
            await(() -> {
                var docs = findComponent(editor.getLayeredPane(), JTextArea.class, "completionDocumentationText");
                return docs != null && docs.getText().contains("Frame documentation test value");
            });
            tap(robot, KeyEvent.VK_LEFT);
            await(() -> findComponent(editor.getLayeredPane(), JScrollPane.class, "completionDocumentation") == null);
            tap(robot, KeyEvent.VK_T);
            robot.waitForIdle();
            assertEquals(source.replace("frameUniqueM", "frameUniqueMet"), onEdt(tab.area::getText));
            tap(robot, KeyEvent.VK_ESCAPE);
            robot.waitForIdle();
            assertFalse(onEdt(tab.completion::isPopupVisible));
            chord(robot, true);
            await(() -> tab.completion.isPopupVisible() &&
                    tab.completion.getCompletionProvider().getCompletions(tab.area).stream()
                            .anyMatch(c -> c.getInputText().contains("frameUniqueMethod")));
            tap(robot, KeyEvent.VK_ENTER);
            robot.waitForIdle();
            String completed = onEdt(tab.area::getText);
            assertTrue(completed.contains("frameUniqueMethod("), completed);
            assertTrue(onEdt(tab.area::isFocusOwner));
            // IntelliJ-style explicit completion at the bare member dot.
            String bareMember = "package demo; class Main { void run() { new Helper().; } }";
            int bareCaret = bareMember.indexOf("new Helper().") + "new Helper().".length();
            onEdt(() -> {
                tab.completion.hideChildWindows();
                tab.area.setText(bareMember);
                tab.area.setCaretPosition(bareCaret);
                return null;
            });
            chord(robot, false);
            await(() -> {
                if (!tab.completion.isPopupVisible()) return false;
                var choices = tab.completion.getCompletionProvider().getCompletions(tab.area);
                return choices.stream().anyMatch(c -> c.getInputText().contains("frameUniqueField")) &&
                        choices.stream().anyMatch(c -> c.getInputText().contains("frameUniqueMethod"));
            }, 45, "Ctrl+Space after an empty member prefix must show actual Java field and method");
            assertEquals(bareMember, onEdt(tab.area::getText));
            assertEquals(bareCaret, onEdt(tab.area::getCaretPosition));
            assertTrue(onEdt(tab.area::isFocusOwner));
            tap(robot, KeyEvent.VK_ESCAPE);
            robot.waitForIdle();
            // Exact reported user case: nested List<String> field followed by a dot.
            String listChain="package demo; import java.util.*; class Main { static class Test { List<String> strings=new ArrayList<>(); } void run(){ var test=new Test(); test.strings.; } }";
            int chainCaret=listChain.indexOf("test.strings.")+"test.strings.".length();
            onEdt(()->{tab.completion.hideChildWindows();tab.area.setText(listChain);tab.area.setCaretPosition(chainCaret);return null;});
            chord(robot,false);
            await(()->{
                if(!tab.completion.isPopupVisible())return false;
                var choices=tab.completion.getCompletionProvider().getCompletions(tab.area);
                return java.util.List.of("add","get","size").stream().allMatch(method->choices.stream()
                        .anyMatch(c->c.getInputText().startsWith(method)));
            },45,"Nested List<String> field must suggest methods after the dot");
            tap(robot, KeyEvent.VK_ESCAPE);
            robot.waitForIdle();
            // Automatic popup: character input still belongs to the editor.
            onEdt(() -> {
                tab.completion.hideChildWindows();
                tab.completion.setAutoActivationEnabled(true);
                tab.area.setText("System.out.print");
                tab.area.setCaretPosition(tab.area.getDocument().getLength());
                return null;
            });
            tap(robot, KeyEvent.VK_L);
            await(() -> tab.completion.isPopupVisible());
            tap(robot, KeyEvent.VK_N);
            robot.waitForIdle();
            assertEquals("System.out.println", onEdt(tab.area::getText));
            System.out.println("NATIVE LINUX KEYS VERIFIED: normal typing, automatic popup, Ctrl+Space, Ctrl+Shift+Space, LSP insertion");
        } finally { onEdt(() -> { editor.dispose(); return null; }); }
    }

    private static void tap(Robot robot, int key) {
        robot.keyPress(key);
        robot.keyRelease(key);
    }

    private static void chord(Robot robot, boolean shift) {
        robot.keyPress(KeyEvent.VK_CONTROL);
        if (shift) robot.keyPress(KeyEvent.VK_SHIFT);
        tap(robot, KeyEvent.VK_SPACE);
        if (shift) robot.keyRelease(KeyEvent.VK_SHIFT);
        robot.keyRelease(KeyEvent.VK_CONTROL);
        robot.waitForIdle();
    }

    @Test
    void semanticRenamePreviewAndReferences(@TempDir Path project) throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        Path folder = Files.createDirectories(project.resolve("src/demo"));
        String declaration = "package demo; public class Original {}";
        String usage = "package demo; class Use { Original value; }";
        Path first = Files.writeString(folder.resolve("Original.java"), declaration).toRealPath();
        Path second = Files.writeString(folder.resolve("Use.java"), usage).toRealPath();
        Path renamed = first.resolveSibling("Renamed.java");
        Editor editor = onEdt(() -> {
            var e = new Editor(new String[0]);
            e.folder(project);
            e.open(second); e.open(first); e.setVisible(true);
            return e;
        });
        try {
            var tab = onEdt(editor::current);
            var pos = new org.eclipse.lsp4j.Position(0, declaration.indexOf("Original")+2);
            assertNotNull(tab.server, "Java language server");
            // Wait for actual cross-file semantic indexing, not an arbitrary delay.
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(120);
            boolean ready = false;
            while (!ready && System.nanoTime() < deadline) {
                try {
                    var result = tab.server.query(declaration, (s,id) -> s.references(
                            new org.eclipse.lsp4j.ReferenceParams(id,pos,new org.eclipse.lsp4j.ReferenceContext(true))),45)
                            .get(80,TimeUnit.SECONDS);
                    ready = result != null && result.stream().anyMatch(loc -> loc.getUri().equals(second.toUri().toString()));
                } catch (java.util.concurrent.ExecutionException ex) {
                    if (!(ex.getCause() instanceof java.util.concurrent.TimeoutException)) throw ex;
                }
                if(!ready) Thread.sleep(200);
            }
            assertTrue(ready, "JDT must resolve the cross-file class reference");
            onEdt(() -> {
                tab.area.setCaretPosition(pos.getCharacter());
                editor.actions.get("references").actionPerformed(null);
                return null;
            });
            await(() -> findComponent(editor, JTree.class, "referencesTree") != null,75,"Reference results did not open");
            onEdt(() -> {
                var tree=findComponent(editor,JTree.class,"referencesTree");
                var root=(javax.swing.tree.DefaultMutableTreeNode)tree.getModel().getRoot();
                assertEquals(2, root.getChildCount(), "Reference entries grouped by both source files");
                var filter=findComponent(editor,JTextField.class,"referenceFilter");
                filter.setText("Use.java");
                root=(javax.swing.tree.DefaultMutableTreeNode)tree.getModel().getRoot();
                assertEquals(1,root.getChildCount(), "Reference file filter");
                tree.setSelectionRow(1);
                tree.getActionMap().get("navigateReference").actionPerformed(null);
                assertEquals(second, editor.current().path);
                assertEquals("Original",editor.current().area.getSelectedText());
                editor.select(tab);
                tab.area.setCaretPosition(pos.getCharacter());
                return null;
            });
            for (boolean apply : new boolean[]{false,true}) {
                SwingUtilities.invokeLater(() -> editor.actions.get("renameSymbol").actionPerformed(null));
                await(() -> {
                    for (Window w : editor.getOwnedWindows())
                        if (w instanceof JDialog dialog && dialog.isShowing() && "Rename Symbol".equals(dialog.getTitle())) {
                            var options=findComponent(dialog,JOptionPane.class,null);
                            options.setInputValue("Renamed"); options.setValue(JOptionPane.OK_OPTION);
                            return true;
                        }
                    return false;
                });
                await(() -> {
                    for (Window w : editor.getOwnedWindows())
                        if (w instanceof JDialog dialog && dialog.isShowing() && "Rename Symbol: Renamed".equals(dialog.getTitle())) {
                            var options=findComponent(dialog,JOptionPane.class,null);
                            var files=findComponent(dialog,JList.class,"refactoringFiles");
                            assertEquals(2,files.getModel().getSize());
                            assertTrue(java.util.stream.IntStream.range(0,files.getModel().getSize())
                                    .mapToObj(i -> files.getModel().getElementAt(i).toString())
                                    .anyMatch(label -> label.contains("Original.java") && label.contains("Renamed.java")),
                                    "JDT class rename must include a file move: " + files.getModel());
                            var before=findComponent(dialog,JTextArea.class,"refactoringBefore");
                            var after=findComponent(dialog,JTextArea.class,"refactoringAfter");
                            assertTrue(before.getText().contains("Original"));
                            assertTrue(after.getText().contains("Renamed"));
                            assertTrue(Files.exists(first)); assertFalse(Files.exists(renamed));
                            var button = renameButton(dialog, apply ? "Apply" : "Cancel");
                            assertNotNull(button, "Expected actual preview action button");
                            button.doClick(0);
                            return true;
                        }
                    return false;
                },75,"Semantic rename preview did not appear");
                if(!apply) {
                    await(() -> editor.status.getText().contains("cancelled"));
                    assertEquals(declaration,Files.readString(first));
                    assertEquals(usage,Files.readString(second));
                    assertEquals(declaration,onEdt(tab.area::getText));
                }
            }
            await(() -> {
                var errors = editor.notifications.history().stream()
                        .filter(Notifications.Notice::error)
                        .map(Notifications.Notice::text).toList();
                if (!errors.isEmpty()) fail("Rename failed after preview: " + errors
                        + "; source=" + Files.exists(first) + "; destination=" + Files.exists(renamed)
                        + "; tab=" + tab.path + "; status=" + editor.status.getText());
                return Files.exists(renamed) && tab.area.getText().contains("class Renamed");
            },20,"Rename action did not finish after Apply: "
                    + onEdt(() -> "source=" + Files.exists(first) + ", destination=" + Files.exists(renamed)
                    + ", tab=" + tab.path + ", buffer=" + tab.area.getText() + ", status=" + editor.status.getText()
                    + ", notices=" + editor.notifications.history()));
            onEdt(() -> {
                assertFalse(Files.exists(first));
                assertEquals(renamed, tab.path);
                var other=editor.documents.values().stream().filter(d->second.equals(d.path)).findFirst().orElseThrow();
                assertTrue(other.area.getText().contains("Renamed value"));
                assertTrue(tab.dirty && other.dirty);
                assertTrue(editor.save(tab,false)); assertTrue(editor.save(other,false));
                return null;
            });
            assertTrue(Files.readString(renamed).contains("class Renamed"));
            assertTrue(Files.readString(second).contains("Renamed value"));
            System.out.println("NATIVE EDITOR REFERENCES AND RENAME PREVIEW APPLY/CANCEL VERIFIED");
        } finally {
            onEdt(() -> { for(Window w:editor.getOwnedWindows()) w.dispose(); editor.dispose(); return null; });
        }
    }


    private static JButton renameButton(Component component, String label) {
        if (component instanceof JButton button && label.equals(button.getText())) return button;
        if (component instanceof Container container) for (Component child : container.getComponents()) {
            JButton button = renameButton(child, label);
            if (button != null) return button;
        }
        return null;
    }

}
