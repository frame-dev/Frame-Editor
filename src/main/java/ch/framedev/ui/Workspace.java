package ch.framedev.ui;

import static ch.framedev.config.InterfaceScale.px;

import ch.framedev.actions.Actions;
import ch.framedev.config.Yaml;

import java.awt.*;
import java.awt.event.*;
import java.util.List;

import javax.swing.*;

final class Workspace {
    static final String EXTENSION_MENU="frame.extension.menu", EXTENSION_TOOLBAR="frame.extension.toolbar", EXTENSION_ACTIVITY="frame.extension.activity", EXTENSION_CONTEXT="frame.extension.context", EXTENSION_SHORTCUT="frame.extension.shortcut", EXTENSION_GROUP_KEY="frame.extension.group.key", EXTENSION_GROUP_TITLE="frame.extension.group.title";
    static JLabel label(String text, int size, int weight) {
        var label = new JLabel(text);
        label.setFont(new Font(Font.SANS_SERIF, weight, px(size)));
        return label;
    }

    static JButton tool(Actions actions, String id) {
        var action = actions.get(id);
        var b = new JButton(action);
        if (List.of(
                        "new",
                        "open",
                        "folder",
                        "save",
                        "find",
                        "themes",
                        "undo",
                        "redo",
                        "explorer",
                        "debug",
                        "run",
                        "runProject",
                        "runConfig",
                        "stopRun",
                        "stopDebug",
                        "terminal",
                        "newTerminal",
                        "settings")
                .contains(id)) {
            b.setIcon(new Glyph(id.equals("runProject") ? "run" : id.equals("runConfig") ? "settings" : id, 18));
            b.setHideActionText(!List.of("run", "runProject", "runConfig", "debug", "stopRun").contains(id));
        }
        if (id.equals("stopRun")) b.setText("Stop");
        if (id.equals("runConfig")) b.setText("Run Config");
        b.setToolTipText(action.getValue(Action.NAME) + "  " + shortcut(action));
        b.putClientProperty("JButton.buttonType", "toolBarButton");
        b.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        b.setMargin(new Insets(px(6), px(9), px(6), px(9)));
        b.setFocusable(false);
        return b;
    }

    static String shortcut(Action action) {
        return shortcut((KeyStroke) action.getValue(Action.ACCELERATOR_KEY));
    }

    static String shortcut(KeyStroke key) {
        if (key == null) return "";
        var mods = InputEvent.getModifiersExText(key.getModifiers());
        return (mods.isEmpty() ? "" : mods + "+") + KeyEvent.getKeyText(key.getKeyCode());
    }

    static JMenuBar header(Actions actions, Yaml layout, Editor editor) {
        var ids = new java.util.ArrayList<>(layout.list("toolbar"));
        var extensionIds=new java.util.ArrayList<String>();
        actions.forEach((id,action)->{
            if(Boolean.TRUE.equals(action.getValue(EXTENSION_MENU)))extensionIds.add(id);
            if(Boolean.TRUE.equals(action.getValue(EXTENSION_TOOLBAR)))if(!ids.contains(id))ids.add(id);
        });
        var tools = Box.createHorizontalBox();
        var compact = new JMenu("Tools");
        var more = new JMenu("More");
        var extras = new java.util.ArrayList<JMenu>();
        var bar =
                new JMenuBar() {
                    @Override
                    public void doLayout() {
                        int width = getInsets().left + getInsets().right;
                        for (var item : getComponents()) {
                            if (item != compact && item != more && item != tools)
                                width += item.getPreferredSize().width;
                        }
                        boolean narrow =
                                width + compact.getPreferredSize().width > getWidth()
                                        && !extras.isEmpty();
                        for (var m : extras) m.setVisible(!narrow);
                        more.setVisible(narrow);
                        width += tools.getPreferredSize().width;
                        boolean overflow = !ids.isEmpty() && (narrow || width > getWidth());
                        tools.setVisible(!overflow);
                        compact.setVisible(overflow);
                        super.doLayout();
                        int right = getWidth() - getInsets().right;
                        for (var item : getComponents())
                            if (item.isVisible() && item.getX() + item.getWidth() > right)
                                item.setSize(Math.max(0, right - item.getX()), item.getHeight());
                    }
                };
        bar.setBorder(
                BorderFactory.createCompoundBorder(
                        BorderFactory.createMatteBorder(
                                0, 0, 1, 0, UIManager.getColor("Component.borderColor")),
                        BorderFactory.createEmptyBorder(px(7), px(14), px(7), px(14))));
        var brand = label("Frame", 16, Font.BOLD);
        brand.setIcon(new Glyph("brand", 26));
        brand.setIconTextGap(px(8));
        brand.setBorder(BorderFactory.createEmptyBorder(px(0), px(0), px(0), px(20)));
        bar.add(brand);
        var menus = layout.group("menus");
        for (String title : menus.data().keySet()) {
            var menu = bar.add(new JMenu(title));
            if (bar.getMenuCount() > 4) {
                extras.add(menu);
                var copy = new JMenu(title);
                for (String id : menus.list(title)) copy.add(actions.get(id));
                more.add(copy);
            }
            for (String id : menus.list(title)) {
                var action = actions.get(id);
                if (action.getValue(Action.SELECTED_KEY) != null)
                    menu.add(new JCheckBoxMenuItem(action));
                else menu.add(action);
            }
        }
        if(!extensionIds.isEmpty()){
            var menu=new JMenu("Extension Actions");var copy=new JMenu("Extension Actions");
            var contributions=extensionIds.stream().map(actions::get).toList();
            addExtensionActions(menu,contributions,JMenuItem::new);addExtensionActions(copy,contributions,JMenuItem::new);
            bar.add(menu);extras.add(menu);more.add(copy);
        }
        bar.add(more);
        bar.add(Box.createHorizontalGlue());
        var runActions = List.of("run", "runProject", "runConfig", "debug", "stopRun", "stopDebug");
        boolean grouped = ids.contains("run");
        for (String id : ids) {
            if (id.equals("undo") || id.equals("find") || id.equals("run"))
                tools.add(Box.createHorizontalStrut(px(12)));
            compact.add(actions.get(id));
            if (grouped && runActions.contains(id)) {
                if (id.equals("run")) tools.add(runGroup(actions, ids, editor));
            } else tools.add(tool(actions, id));
        }
        if (grouped) compact.add(RunConfigurations.savedMenu(editor));
        compact.setVisible(false);
        bar.add(tools);
        bar.add(compact);
        return bar;
    }

    static void addExtensionActions(JMenu target,List<Action> actions,java.util.function.Function<Action,JMenuItem> item){
        var groups=new java.util.LinkedHashMap<String,JMenu>();
        for(Action action:actions){
            Object key=action.getValue(EXTENSION_GROUP_KEY);
            if(key==null){target.add(item.apply(action));continue;}
            var group=groups.computeIfAbsent(key.toString(),ignored->{
                var submenu=new JMenu(String.valueOf(action.getValue(EXTENSION_GROUP_TITLE)));
                submenu.putClientProperty("html.disable",true);target.add(submenu);return submenu;
            });
            group.add(item.apply(action));
        }
    }

    private static JComponent runGroup(Actions actions, List<String> ids, Editor editor) {
        var group = Box.createHorizontalBox();
        group.setName("frameRunGroup");
        group.add(tool(actions, "run"));
        var dropdown = new JButton("▾");
        dropdown.setName("frameRunDropdown");
        dropdown.getAccessibleContext().setAccessibleName("Run options");
        dropdown.setToolTipText("Run project, configurations, debug and stop");
        dropdown.putClientProperty("JButton.buttonType", "toolBarButton");
        dropdown.setMargin(new Insets(px(5), px(9), px(5), px(9)));
        dropdown.setFont(dropdown.getFont().deriveFont(Font.BOLD, px(18f)));
        dropdown.setPreferredSize(new Dimension(px(34), Math.max(px(30), dropdown.getPreferredSize().height)));
        dropdown.setFocusable(false);
        dropdown.addActionListener(event -> {
            var popup = new JPopupMenu("Run options");
            if (ids.contains("runProject")) popup.add(actions.get("runProject"));
            if (ids.contains("runConfig")) {
                popup.add(actions.get("runConfig"));
                popup.add(RunConfigurations.savedMenu(editor));
            }
            if (ids.contains("debug")) popup.add(actions.get("debug"));
            if (ids.contains("stopRun") || ids.contains("stopDebug")) popup.addSeparator();
            if (ids.contains("stopRun")) popup.add(actions.get("stopRun"));
            if (ids.contains("stopDebug")) popup.add(actions.get("stopDebug"));
            popup.show(dropdown, 0, dropdown.getHeight());
        });
        group.add(dropdown);
        return group;
    }

    static JPanel sidebar(Explorer explorer, Actions actions) {
        var panel = new JPanel(new BorderLayout());
        var header = new JPanel(new BorderLayout());
        header.setBorder(
                BorderFactory.createCompoundBorder(
                        BorderFactory.createMatteBorder(
                                0, 0, 1, 0, UIManager.getColor("Component.borderColor")),
                        BorderFactory.createEmptyBorder(px(7), px(16), px(7), px(7))));
        var names = new JPanel();
        names.setLayout(new BoxLayout(names, BoxLayout.Y_AXIS));
        var heading = label("EXPLORER", 11, Font.BOLD);
        heading.setForeground(UIManager.getColor("Frame.muted"));
        var path = explorer.directory();
        var projectName = label(path == null ? "Project" : path.getFileName() == null ? path.toString() : path.getFileName().toString(), 14, Font.BOLD);
        projectName.setToolTipText(path == null ? "" : path.toString());
        names.add(heading);
        names.add(Box.createVerticalStrut(px(4)));
        names.add(projectName);
        header.add(names, BorderLayout.CENTER);
        var buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 2, 0));
        buttons.add(tool(actions, "new"));
        buttons.add(tool(actions, "folder"));
        header.add(buttons, BorderLayout.EAST);
        var top = new JPanel(new BorderLayout());
        top.add(header, BorderLayout.NORTH);
        if(actions.get("backToProject").isEnabled()){
            var back=new JButton(actions.get("backToProject"));
            back.setText("Back to Project");
            back.setToolTipText("Return to the previous project folder");
            var returnPanel=new JPanel(new BorderLayout());
            returnPanel.setBorder(BorderFactory.createEmptyBorder(px(2), px(12), px(4), px(12)));
            returnPanel.add(back);
            top.add(returnPanel,BorderLayout.CENTER);
        }
        var controls = new JPanel(new GridLayout(1, 3, 5, 0));
        controls.setBorder(BorderFactory.createEmptyBorder(px(3), px(12), px(10), px(12)));
        var search = new JButton("Find");
        search.setToolTipText("Search files and actions (Ctrl+P)");
        search.addActionListener(event -> actions.get("quickOpen").actionPerformed(null));
        var refresh = new JButton("Reload");
        refresh.setToolTipText("Refresh project files");
        refresh.addActionListener(event -> explorer.refresh(null));
        var collapse = new JButton("Fold");
        collapse.setToolTipText("Collapse all project folders");
        collapse.addActionListener(event -> explorer.collapseAll());
        for (JButton button : List.of(search, refresh, collapse)) button.setMargin(new Insets(px(4), px(3), px(4), px(3)));
        controls.add(search);
        controls.add(refresh);
        controls.add(collapse);
        top.add(controls, BorderLayout.SOUTH);
        panel.add(top, BorderLayout.NORTH);
        panel.add(explorer);
        return panel;
    }

    static JPanel welcome(Actions actions, Sessions sessions) {
        var title = label("Frame", 40, Font.BOLD);
        title.setIcon(new Glyph("brand", 54));
        title.setIconTextGap(px(14));
        var recent = sessions.buttons();
        var cards = new GridLayout(0, 2, 12, 12);
        var grid = new JPanel(cards);
        grid.setOpaque(false);
        var scroll = new JScrollPane(grid);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        scroll.setOpaque(false);
        scroll.getViewport().setOpaque(false);
        scroll.getVerticalScrollBar().setUnitIncrement(28);
        scroll.getHorizontalScrollBar().setUnitIncrement(28);
        var panel =
                new JPanel(null) {
                    @Override
                    public void doLayout() {
                        int width = getWidth(), height = getHeight();
                        boolean compact = width < 245;
                        for(var component:grid.getComponents()) if(component instanceof JButton card) {
                            if(!java.util.Objects.equals(card.getClientProperty("Frame.compactCard"),compact)){
                                card.putClientProperty("Frame.compactCard",compact);
                                card.setBorder(BorderFactory.createEmptyBorder(px(4),px(compact?8:18),px(4),px(compact?8:18)));
                                if(card.getLayout() instanceof BorderLayout layout) layout.setHgap(compact?6:12);
                            }
                        }
                        int minimumCardWidth = java.util.Arrays.stream(grid.getComponents())
                                  .mapToInt(component -> component.getMinimumSize().width).max().orElse(0);
                          cards.setColumns(width >= Math.max(456, minimumCardWidth * 2 + 24) ? 2 : 1);
                        cards.setVgap(height < 300 ? 5 : 12);
                        var size = cards.preferredLayoutSize(grid);
                        var minimum = cards.minimumLayoutSize(grid);
                        int w = Math.min(size.width, Math.max(0, width - 12));
                        int h = Math.min(size.height, Math.max(0, height - 12));
                        var logo = title.getPreferredSize();
                        int gap = Math.min(36, height - h - logo.height - 12);
                        title.setVisible(gap >= 12 && width >= logo.width);
                        int header = title.isVisible() ? logo.height + gap : 0;
                        int footer =
                                height - h - header > 106 && recent.getComponentCount() > 0
                                        ? 96
                                        : 0;
                        recent.setVisible(footer > 0);
                        int y = (height - h - header - footer) / 2;
                        recent.setBounds((width - w) / 2, y + header + h + 12, w, footer);
                        title.setBounds((width - logo.width) / 2, y, logo.width, logo.height);
                        // A narrow workbench may not fit all four cards vertically.
                        // Keep their actual minimum sizes and scroll instead of squeezing them.
                        int contentWidth = Math.max(minimum.width,
                                w - (minimum.height > h ? scroll.getVerticalScrollBar().getPreferredSize().width : 0));
                        int contentHeight = Math.max(minimum.height, h);
                        Dimension content = new Dimension(contentWidth, contentHeight);
                        if (!content.equals(grid.getPreferredSize())) grid.setPreferredSize(content);
                        scroll.setBounds((width - w) / 2, y + header, w, h);
                    }

                    @Override
                    protected void paintComponent(Graphics graphics) {
                        var g = (Graphics2D) graphics.create();
                        Color bg = UIManager.getColor("Frame.canvas"), a = Glyph.accent();
                        int w = getWidth(), h = getHeight();
                        if (w <= 0 || h <= 0) { g.dispose(); return; }
                        g.setColor(bg);
                        g.fillRect(0, 0, w, h);
                        g.setPaint(
                                new RadialGradientPaint(
                                        w / 2f,
                                        h * .32f,
                                        Math.max(w, h) * .52f,
                                        new float[] {0, 1},
                                        new Color[] {
                                            new Color(a.getRed(), a.getGreen(), a.getBlue(), 32),
                                            new Color(a.getRed(), a.getGreen(), a.getBlue(), 0)
                                        }));
                        g.fillRect(0, 0, w, h);
                        g.setColor(new Color(a.getRed(), a.getGreen(), a.getBlue(), 35));
                        for (int x = w / 2 % 22; x < w; x += 22)
                            for (int y = 0; y < h; y += 22) g.fillOval(x, y, 2, 2);
                        g.dispose();
                    }
                };
        for (String id : List.of("new", "open", "folder", "exit")) {
            var action = actions.get(id);
            var button =
                    new JButton(action) {
                        @Override
                        protected void paintComponent(Graphics graphics) {
                            var g = (Graphics2D) graphics.create();
                            g.setRenderingHint(
                                    RenderingHints.KEY_ANTIALIASING,
                                    RenderingHints.VALUE_ANTIALIAS_ON);
                            boolean active = getModel().isRollover() || hasFocus();
                            g.setColor(UIManager.getColor("Panel.background"));
                            g.fillRoundRect(1, 1, getWidth() - 3, getHeight() - 3, 18, 18);
                            var a = Glyph.accent();
                            g.setColor(
                                    new Color(
                                            a.getRed(),
                                            a.getGreen(),
                                            a.getBlue(),
                                            active ? 255 : 50));
                            g.setStroke(new BasicStroke(active ? 1.8f : 1f));
                            g.drawRoundRect(1, 1, getWidth() - 3, getHeight() - 3, 18, 18);
                            g.dispose();
                        }
                    };
            button.setText(null);
            button.setLayout(new BorderLayout(12, 0));
            button.setPreferredSize(new Dimension(px(242), px(86)));
            button.setMargin(new Insets(px(12), px(16), px(12), px(16)));
            button.setOpaque(false);
            button.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            button.setBorder(BorderFactory.createEmptyBorder(px(4), px(18), px(4), px(18)));
            var icon = new JLabel(new Glyph(id, 23));
            button.add(icon, BorderLayout.WEST);
            var copy = new JPanel(new GridLayout(2, 1, 0, 2));
            copy.setOpaque(false);
            var name =
                    label(
                            switch (id) {
                                case "new" -> "New file";
                                case "open" -> "Open file";
                                case "folder" -> "Open folder";
                                default -> "Close Frame Editor";
                            },
                            14,
                            Font.BOLD);
            var binding =
                    new JLabel(shortcut(action)) {
                        @Override
                        public Color getForeground() {
                            return UIManager.getColor("Frame.muted");
                        }
                    };
            binding.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, px(12)));
            copy.add(name);
            copy.add(binding);
            button.add(copy);
            button.getAccessibleContext().setAccessibleName(name.getText());
            grid.add(button);
        }
        panel.add(title);
        panel.add(scroll);
        panel.add(recent);
        return panel;
    }
}
