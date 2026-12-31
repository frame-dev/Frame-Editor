package ch.framedev.ui;

import static ch.framedev.config.InterfaceScale.px;

import ch.framedev.config.Yaml;
import ch.framedev.editor.DocumentTab;
import ch.framedev.syntax.CodeArea;

import org.commonmark.parser.Parser;
import org.commonmark.renderer.html.HtmlRenderer;
import org.jsoup.Jsoup;
import org.jsoup.safety.Safelist;

import java.awt.*;
import java.awt.event.*;
import java.nio.file.*;
import java.util.*;
import java.util.List;

import javax.swing.*;
import javax.swing.Timer;

final class Views {
    private final Editor e;
    final JTabbedPane other = new JTabbedPane();
    JTabbedPane active;
    final JPanel container = new JPanel(new BorderLayout());
    final JSplitPane split = new JSplitPane();
    private final JPanel crumbs = new JPanel(new FlowLayout(FlowLayout.LEFT, 2, 2));
    private final MiniMap map = new MiniMap();
    private final JEditorPane html = new JEditorPane("text/html", "");
    private final JSplitPane preview = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT);
    private final JPanel stages = new JPanel(new BorderLayout());
    private final Timer refresh = new Timer(240, a -> render());
    private boolean showing;
    private boolean rendering, disposed;
    private final Timer minimapRefresh = new Timer(90, e -> map.repaint());
    private DocumentTab visible;
    private Path path;
    private Component dragging;
    private Point pressed;
    private long epoch;

    Views(Editor e) {
        this.e = e;
        active = e.tabs;
        refresh.setRepeats(false);
        minimapRefresh.setRepeats(false);
        split.setResizeWeight(.5);
        preview.setResizeWeight(.55);
        html.setEditable(false);
        html.putClientProperty(JEditorPane.HONOR_DISPLAY_PROPERTIES, true);
        container.addComponentListener(
                new ComponentAdapter() {
                    public void componentResized(ComponentEvent ev) {
                        fit();
                    }
                });
        crumbs.setBorder(BorderFactory.createEmptyBorder(px(3), px(8), px(3), px(8)));
        preview.setRightComponent(new JScrollPane(html));
        stages.add(e.tabs);
        container.add(crumbs, BorderLayout.NORTH);
        container.add(stages);
        container.add(map, BorderLayout.EAST);
    }

    void register() {
        var a = e.actions;
        a.register("splitRight", "Split right", () -> split(JSplitPane.HORIZONTAL_SPLIT, true));
        a.register("splitDown", "Split below", () -> split(JSplitPane.VERTICAL_SPLIT, true));
        a.register("unsplit", "Merge editor groups", this::merge);
        a.register(
                "preview",
                "Toggle live preview",
                () -> {
                    showing = !showing;
                    epoch++;
                    if (!showing) refresh.stop();
                    if (showing) {
                        preview.setLeftComponent(stages);
                        container.add(preview);
                        SwingUtilities.invokeLater(() -> preview.setDividerLocation(.55));
                        render();
                    } else {
                        preview.setLeftComponent(null);
                        container.remove(preview);
                        container.add(stages);
                    }
                    fit();
                    container.revalidate();
                    container.repaint();
                });
        a.register("icons", "File icons…", this::icons);
        a.register(
                "clearCarets",
                "Clear extra cursors",
                () -> ((CodeArea) e.current().area).clearCarets());
        toggle("rainbow", "Rainbow brackets");
        toggle("guides", "Indent guides");
        toggle("minimap", "Minimap");
        toggle("breadcrumbs", "Breadcrumbs");
    }

    private void toggle(String id, String name) {
        e.actions.register(
                id,
                name,
                () -> {
                    var prefs = e.config.settings;
                    prefs.data().put(id, !prefs.flag(id));
                    settings();
                    e.documents.values().forEach(this::style);
                    refresh();
                });
    }

    void theme() {
        map.invalidateImage();
        SwingUtilities.updateComponentTreeUI(container);
        if (preview.getParent() == null) SwingUtilities.updateComponentTreeUI(preview);
        if (other.getParent() == null) SwingUtilities.updateComponentTreeUI(other);
        var bg = UIManager.getColor("Frame.canvas");
        crumbs.setBackground(bg);
        html.setBackground(bg);
        html.setForeground(UIManager.getColor("Label.foreground"));
        html.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, px(15)));
    }

    private void fit() {
        if (e.config == null) return;
        map.setVisible(
                e.config.settings.flag("minimap") && container.getWidth() >= 560 && !showing);
    }

    void settings() {
        var prefs = e.config.settings;
        for (String key : List.of("minimap", "breadcrumbs", "guides", "rainbow"))
            e.actions.get(key).putValue(Action.SELECTED_KEY, prefs.flag(key));
        fit();
        crumbs.setVisible(prefs.flag("breadcrumbs"));
        Glyph.custom = e.config.icons;
        for (var d : e.documents.values())
            group(d).setIconAt(
                            group(d).indexOfComponent(d.pane),
                            Glyph.file(d.title().replace(" •", "")));
        if (e.explorer.directory() != null) e.explorer.refresh(null);
        visible = null;
    }

    private void icons() {
        var ext = new JTextField(12);
        var icon = new JComboBox<>(Glyph.choices.toArray(String[]::new));
        if (JOptionPane.showConfirmDialog(
                        e,
                        new Object[] {"File extension", ext, "Icon", icon},
                        "File icons",
                        JOptionPane.OK_CANCEL_OPTION)
                != 0) return;
        try {
            String key = ext.getText().strip().replaceFirst("^\\.", "").toLowerCase(Locale.ROOT);
            if (key.isBlank()) return;
            var file = Yaml.HOME.resolve("icons.yml");
            var data = Yaml.read(file);
            if (icon.getSelectedIndex() == 0) data.data().remove(key);
            else data.data().put(key, icon.getSelectedItem());
            Sessions.write(file, data.dump());
            e.reload();
        } catch (Exception ex) {
            e.error(ex);
        }
    }

    void style(DocumentTab d) {
        if (e.current() == d) map.invalidateImage();
        d.area.setPaintTabLines(e.config.settings.flag("guides"));
        ((CodeArea) d.area).rainbow(e.config.settings.flag("rainbow"));
    }

    JTabbedPane group(DocumentTab d) {
        return other.indexOfComponent(d.pane) >= 0 ? other : e.tabs;
    }

    void init(JTabbedPane group) {
        group.setMinimumSize(new Dimension(px(80), px(60)));
        group.setTabLayoutPolicy(JTabbedPane.SCROLL_TAB_LAYOUT);
        group.putClientProperty("JTabbedPane.tabType", "card");
        group.putClientProperty("JTabbedPane.tabClosable", true);
        group.putClientProperty("JTabbedPane.showTabSeparators", false);
        group.putClientProperty("JTabbedPane.tabHeight", 42);
        group.putClientProperty(
                "JTabbedPane.tabCloseCallback",
                (java.util.function.IntConsumer)
                        i -> {
                            active = group;
                            group.setSelectedIndex(i);
                            e.actions.get("close").actionPerformed(null);
                        });
        group.addChangeListener(
                a -> {
                    if (e.backgroundInteractiveOpen()) return;
                    if (group.getSelectedIndex() >= 0) active = group;
                    e.status();
                });
        var drag =
                new MouseAdapter() {
                    public void mousePressed(MouseEvent a) {
                        int i = group.indexAtLocation(a.getX(), a.getY());
                        if (i < 0) return;
                        e.interactiveSelectionIntent();
                        active = group;
                        e.status();
                        if (SwingUtilities.isLeftMouseButton(a)) {
                            pressed = a.getPoint();
                            dragging = group.getComponentAt(i);
                        }
                    }

                    public void mouseDragged(MouseEvent a) {
                        if (dragging != null && pressed.distance(a.getPoint()) > 6)
                            group.setCursor(Cursor.getPredefinedCursor(Cursor.MOVE_CURSOR));
                    }

                    public void mouseReleased(MouseEvent a) {
                        group.setCursor(Cursor.getDefaultCursor());
                        var c = dragging;
                        dragging = null;
                        if (c == null
                                || !e.documents.containsKey(c)
                                || pressed.distance(a.getPoint()) < 6) return;
                        for (var target : List.of(e.tabs, other)) {
                            var p = SwingUtilities.convertPoint(group, a.getPoint(), target);
                            if (!target.isShowing() || !target.contains(p)) continue;
                            int i = target.indexAtLocation(p.x, p.y);
                            move(e.documents.get(c), target, i);
                            collapse();
                            break;
                        }
                    }
                };
        group.addMouseListener(drag);
        group.addMouseMotionListener(drag);
    }

    void install(DocumentTab d) {
        d.area.addFocusListener(
                new FocusAdapter() {
                    public void focusGained(FocusEvent event) {
                        if (e.documents.containsKey(d.pane)) {
                            active = group(d);
                            e.status();
                        }
                    }
                });
        d.pane.getViewport().addChangeListener(a -> { if (map.isShowing() && e.current() == d) map.repaint(); });
    }

    void move(DocumentTab d, JTabbedPane dest, int index) {
        var from = group(d);
        int old = from.indexOfComponent(d.pane);
        var icon = from.getIconAt(old);
        var tip = from.getToolTipTextAt(old);
        from.remove(d.pane);
        dest.insertTab(
                d.title(),
                icon,
                d.pane,
                tip,
                index < 0 ? dest.getTabCount() : Math.min(index, dest.getTabCount()));
        e.select(d);
        d.area.requestFocusInWindow();
    }

    void split(int orientation, boolean relocate) {
        split.setOrientation(orientation);
        if (split.getParent() == null) {
            stages.removeAll();
            split.setLeftComponent(e.tabs);
            split.setRightComponent(other);
            stages.add(split);
        }
        stages.revalidate();
        stages.repaint();
        SwingUtilities.invokeLater(() -> split.setDividerLocation(.5));
        if (!relocate) {
            active = other;
            return;
        }
        var target = active == e.tabs ? other : e.tabs;
        if (active.getTabCount() > 1) move(e.current(), target, -1);
        else if (target.getTabCount() == 0) {
            active = target;
            e.open(null);
        }
    }

    void collapse() {
        if (e.tabs.getTabCount() == 0 || other.getTabCount() == 0) merge();
    }

    void merge() {
        var current = e.current();
        while (other.getTabCount() > 0) move(e.documents.get(other.getComponentAt(0)), e.tabs, -1);
        if (split.getParent() != null) {
            split.setLeftComponent(null);
            split.setRightComponent(null);
            stages.removeAll();
            stages.add(e.tabs);
            stages.revalidate();
            stages.repaint();
        }
        active = e.tabs;
        if (current != null) e.select(current);
    }

    void refresh() {
        var d = e.current();
        if (d == null) {
            visible = null;
            return;
        }
        if (visible == d && Objects.equals(path, d.path)) return;
        visible = d;
        path = d.path;
        crumbs.removeAll();
        if (path != null) {
            Path root = e.explorer.directory();
            if (!path.startsWith(root)) root = path.getParent();
            Path cursor = root;
            crumb(root);
            for (Path part : root.relativize(path)) {
                cursor = cursor.resolve(part);
                crumbs.add(new JLabel("›"));
                crumb(cursor);
            }
        }
        crumbs.revalidate();
        crumbs.repaint();
        changed(d);
    }

    private void crumb(Path p) {
        var button =
                new JButton(p.getFileName() == null ? p.toString() : p.getFileName().toString());
        button.putClientProperty("JButton.buttonType", "toolBarButton");
        button.setMargin(new Insets(px(2), px(5), px(2), px(5)));
        button.setToolTipText(p.toString());
        button.addActionListener(
                a -> {
                    if (!e.visible) e.actions.get("explorer").actionPerformed(null);
                    e.explorer.refresh(p);
                });
        crumbs.add(button);
    }

    void changed(DocumentTab d) {
        if (e.current() == d) {
            epoch++;
            if (showing) refresh.restart();
            if (map.isShowing() && !minimapRefresh.isRunning()) minimapRefresh.start();
        }
    }

    static String markup(String source, boolean markdown) {
        if (markdown)
            source = HtmlRenderer.builder().build().render(Parser.builder().build().parse(source));
        return Jsoup.clean(
                source,
                Safelist.basic()
                        .removeTags("a")
                        .addTags(
                                "h1", "h2", "h3", "h4", "h5", "h6", "hr", "table", "thead", "tbody",
                                "tr", "td", "th", "div"));
    }

    private void render() {
        if (disposed || rendering || !showing || e.current() == null) return;
        long id = ++epoch;
        var d = e.current();
        if (d.area.getDocument().getLength() > 1_000_000) {
            html.setText("<html><body>Live preview paused for this large document.</body></html>");
            return;
        }
        rendering = true;
        String source = d.area.getText();
        boolean markdown = !"HTML".equals(d.language);
        Thread.startVirtualThread(() -> {
            String result;
            try { result = markup(source, markdown); }
            catch (RuntimeException ex) { result = null; }
            final String rendered = result;
            SwingUtilities.invokeLater(() -> {
                rendering = false;
                if (disposed || !showing) return;
                if (epoch != id || e.current() != d) {
                    refresh.restart();
                    return;
                }
                if (rendered == null) {
                    html.setText("<html><body>Could not render the live preview.</body></html>");
                    return;
                }
                int pos = html.getCaretPosition();
                html.setText("<html><body style='margin:12px'>" + rendered + "</body></html>");
                html.setCaretPosition(Math.min(pos, html.getDocument().getLength()));
            });
        });
    }

    void close() {
        disposed = true;
        refresh.stop();
        minimapRefresh.stop();
        map.invalidateImage();
        epoch++;
    }

    private final class MiniMap extends JComponent {
        private java.awt.image.BufferedImage image;
        private DocumentTab imageTab;
        private long imageRevision = -1;
        private String imageSyntax;
        private void invalidateImage() { image = null; imageTab = null; }
        MiniMap() {
            setPreferredSize(new Dimension(px(76), px(1)));
            var mouse =
                    new MouseAdapter() {
                        public void mousePressed(MouseEvent a) {
                            mouseDragged(a);
                        }

                        public void mouseDragged(MouseEvent a) {
                            var d = e.current();
                            if (d == null) return;
                            var v = d.pane.getViewport();
                            int top =
                                    (int)
                                                    (a.getY()
                                                            * (double) d.area.getHeight()
                                                            / Math.max(
                                                                    1,
                                                                    Math.min(
                                                                            getHeight(),
                                                                            d.area.getLineCount()
                                                                                    * 4)))
                                            - v.getHeight() / 2;
                            v.setViewPosition(
                                    new Point(
                                            0,
                                            Math.max(
                                                    0,
                                                    Math.min(
                                                            top,
                                                            d.area.getHeight() - v.getHeight()))));
                        }
                    };
            addMouseListener(mouse);
            addMouseMotionListener(mouse);
        }

        protected void paintComponent(Graphics g) {
            var d = e.current();
            if (d == null) return;
            var a = d.area;
            int h = getHeight(), n = a.getLineCount();
            int width = getWidth(), height = h;
            if (width <= 0 || height <= 0) return;
            h = Math.min(height, Math.max(1, n * 4));
            String syntax = a.getSyntaxEditingStyle();
            if (image == null || imageTab != d || imageRevision != d.revision ||
                    !Objects.equals(imageSyntax, syntax) || image.getWidth() != width || image.getHeight() != height) {
                image = new java.awt.image.BufferedImage(width, height, java.awt.image.BufferedImage.TYPE_INT_RGB);
                imageTab = d;
                imageRevision = d.revision;
                imageSyntax = syntax;
                Graphics2D raster = image.createGraphics();
                try {
                    raster.setColor(a.getBackground());
                    raster.fillRect(0, 0, width, height);
                    int limit = Math.min(72, width);
                    for (int i = 0; i < Math.min(h, n); i++) {
                        int row = n > h ? (int)((long)i * n / h) : i;
                        int x = 5;
                        for (var token = a.getTokenListForLine(row);
                             token != null && token.isPaintable() && x < limit; token = token.getNextToken()) {
                            int length = token.length();
                            if (!token.isWhitespace()) {
                                raster.setColor(a.getForegroundForToken(token));
                                raster.fillRect(x, (int)((long)row * h / n),
                                        Math.min(limit - x, Math.max(1, length - 1)), h / n > 2 ? 2 : 1);
                            }
                            x += length;
                        }
                    }
                } finally { raster.dispose(); }
            }
            g.drawImage(image, 0, 0, null);
            var rect = a.getVisibleRect();
            var c = Glyph.accent();
            g.setColor(new Color(c.getRed(), c.getGreen(), c.getBlue(), 60));
            int total = Math.max(1, a.getHeight());
            if (rect.height < total)
                g.fillRect(0, rect.y * h / total, getWidth(), Math.max(4, rect.height * h / total));
        }
    }
}
