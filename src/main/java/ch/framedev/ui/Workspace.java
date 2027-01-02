package ch.framedev.ui;

import static ch.framedev.config.InterfaceScale.px;

import ch.framedev.actions.Actions;
import ch.framedev.config.Yaml;
import ch.framedev.theme.ThemePalette;

import java.awt.*;
import java.awt.event.*;
import java.util.List;

import javax.swing.*;

final class Workspace {
    static final String EXTENSION_MENU="frame.extension.menu", EXTENSION_TOOLBAR="frame.extension.toolbar", EXTENSION_ACTIVITY="frame.extension.activity", EXTENSION_CONTEXT="frame.extension.context", EXTENSION_SHORTCUT="frame.extension.shortcut", EXTENSION_GROUP_KEY="frame.extension.group.key", EXTENSION_GROUP_TITLE="frame.extension.group.title";
    static final String EXTENSION_COMMAND_CATEGORY="frame.extension.command.category", EXTENSION_COMMAND_ALIASES="frame.extension.command.aliases",
            EXTENSION_SHORTCUT_CONFLICT="frame.extension.shortcut.conflict";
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
        String name=String.valueOf(action.getValue(Action.NAME));
        String shortcut=shortcut(action);
        b.setToolTipText(shortcut.isBlank()?name:name+"  "+shortcut);
        b.getAccessibleContext().setAccessibleName(name);
        b.putClientProperty("JButton.buttonType", "toolBarButton");
        b.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        b.setMargin(new Insets(px(6), px(9), px(6), px(9)));
        b.setFocusable(true);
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
        var glue=Box.createHorizontalGlue();
        var compact = new JMenu("Tools");
        var more = new JMenu("More");
        var moreTools = new JMenu("Tools");
        more.setName("workbenchMoreMenu");more.setToolTipText("Additional menus and commands");
        more.getAccessibleContext().setAccessibleName("More menus");
        compact.setName("workbenchToolsMenu");
        var copies = new java.util.LinkedHashMap<JMenu,JMenu>();
        var brand = label("Frame", 16, Font.BOLD);
        var bar = new JMenuBar() {
            @Override public void doLayout() {
                int available=Math.max(0,getWidth()-getInsets().left-getInsets().right);
                int brandWidth=brand.getPreferredSize().width;
                brand.setVisible(true);copies.keySet().forEach(menu->menu.setVisible(true));
                more.setVisible(false);moreTools.setVisible(false);
                int menuWidth=copies.keySet().stream().mapToInt(menu->menu.getPreferredSize().width).sum();
                int compactWidth=ids.isEmpty()?0:compact.getPreferredSize().width;
                boolean fullToolbar=brandWidth+menuWidth+tools.getPreferredSize().width<=available;
                tools.setVisible(fullToolbar&&!ids.isEmpty());compact.setVisible(!fullToolbar&&!ids.isEmpty());
                int toolbarWidth=fullToolbar?tools.getPreferredSize().width:compactWidth;
                if(brandWidth+menuWidth+toolbarWidth>available){
                    // First collapse secondary menus, preserving File, Edit, View
                    // and especially Help/Updates. Very narrow frames always retain
                    // a More menu, with hidden primary items and commands inside.
                    var candidates=new java.util.ArrayList<>(copies.keySet());
                    candidates.sort(java.util.Comparator.comparingInt(menu->switch(menu.getText()){
                        case "Help"->3;case "File"->2;case "Edit","View"->1;default->0;
                    }));
                    int moreWidth=more.getPreferredSize().width;
                    for(JMenu menu:candidates){
                        if(brandWidth+menuWidth+toolbarWidth+moreWidth<=available)break;
                        if(menu.getText().equals("Help")&&brand.isVisible()){
                            brand.setVisible(false);brandWidth=0;
                            if(brandWidth+menuWidth+toolbarWidth+moreWidth<=available)break;
                        }
                        menu.setVisible(false);menuWidth-=menu.getPreferredSize().width;
                    }
                    if(brandWidth+menuWidth+toolbarWidth+moreWidth>available){brand.setVisible(false);brandWidth=0;}
                    if(brandWidth+menuWidth+toolbarWidth+moreWidth>available&&!ids.isEmpty()){
                        tools.setVisible(false);compact.setVisible(false);moreTools.setVisible(true);
                    }
                    more.setVisible(copies.keySet().stream().anyMatch(menu->!menu.isVisible())||moreTools.isVisible());
                }
                copies.forEach((menu,copy)->copy.setVisible(!menu.isVisible()));
                // Deterministic menu widths, with a single flexible spacer before
                // the tool cluster. BoxLayout can retain the previous wide layout
                // when visibility changes during doLayout; never clip a More menu.
                Insets insets=getInsets();
                int fixed=0;
                for(Component item:getComponents())if(item!=glue&&item.isVisible())fixed+=item.getPreferredSize().width;
                int space=Math.max(0,available-fixed),x=insets.left,h=Math.max(0,getHeight()-insets.top-insets.bottom);
                for(Component item:getComponents()){
                    if(!item.isVisible()){item.setBounds(x,insets.top,0,0);continue;}
                    int wanted=item==glue?space:item.getPreferredSize().width;
                    int width=Math.max(0,Math.min(wanted,getWidth()-insets.right-x));
                    item.setBounds(x,insets.top,width,h);
                    x+=width;
                }
            }
        };
        bar.setBorder(
                BorderFactory.createCompoundBorder(
                        DockStyle.divider(0,0,1,0),
                        BorderFactory.createEmptyBorder(px(7), px(14), px(7), px(14))));
        brand.setIcon(new Glyph("brand", 26));
        brand.setIconTextGap(px(8));
        brand.setBorder(BorderFactory.createEmptyBorder(px(0), px(0), px(0), px(20)));
        bar.add(brand);
        var menus = layout.group("menus");
        for(String title:menus.data().keySet()){
            var menu=new JMenu(title);var copy=new JMenu(title);
            bar.add(menu);more.add(copy);copies.put(menu,copy);
            for(String id:menus.list(title)){
                var action=actions.get(id);
                if(action.getValue(Action.SELECTED_KEY)!=null){
                    menu.add(new JCheckBoxMenuItem(action));copy.add(new JCheckBoxMenuItem(action));
                }else{menu.add(action);copy.add(action);}
            }
        }
        if(!extensionIds.isEmpty()){
            var menu=new JMenu("Extension Actions");var copy=new JMenu("Extension Actions");
            var contributions=extensionIds.stream().map(actions::get).toList();
            addExtensionActions(menu,contributions,JMenuItem::new);addExtensionActions(copy,contributions,JMenuItem::new);
            bar.add(menu);more.add(copy);copies.put(menu,copy);
        }
        more.add(moreTools);
        bar.add(more);
        bar.add(glue);
        var runActions = List.of("run", "runProject", "runConfig", "debug", "stopRun", "stopDebug");
        boolean grouped = ids.contains("run");
        for (String id : ids) {
            if (id.equals("undo") || id.equals("find") || id.equals("run"))
                tools.add(Box.createHorizontalStrut(px(12)));
            compact.add(actions.get(id));moreTools.add(actions.get(id));
            if (grouped && runActions.contains(id)) {
                if (id.equals("run")) tools.add(runGroup(actions, ids, editor));
            } else tools.add(tool(actions, id));
        }
        if (grouped) {compact.add(RunConfigurations.savedMenu(editor));moreTools.add(RunConfigurations.savedMenu(editor));}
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
        var dropdown = new JButton(new Glyph("chevronDown",14));
        dropdown.setName("frameRunDropdown");
        dropdown.getAccessibleContext().setAccessibleName("Run options");
        dropdown.setToolTipText("Run project, configurations, debug and stop");
        dropdown.putClientProperty("JButton.buttonType", "toolBarButton");
        dropdown.setMargin(new Insets(px(5), px(9), px(5), px(9)));
        dropdown.setFont(dropdown.getFont().deriveFont(Font.BOLD, px(18f)));
        dropdown.setPreferredSize(new Dimension(px(34), Math.max(px(30), dropdown.getPreferredSize().height)));
        dropdown.setFocusable(true);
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
                        DockStyle.divider(0,0,1,0),
                        BorderFactory.createEmptyBorder(px(7), px(16), px(7), px(7))));
        var names = new JPanel();
        names.setLayout(new BoxLayout(names, BoxLayout.Y_AXIS));
        var heading = new JLabel("EXPLORER") { @Override public Color getForeground(){return ThemePalette.muted(ThemePalette.surface());} };
        heading.setFont(heading.getFont().deriveFont(Font.BOLD,px(12f)));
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
        var controls = new JPanel(new GridLayout(1, 3, px(5), 0)){
            @Override public void doLayout(){
                // Compact sidebar controls keep the icon and accessible name;
                // the label returns when the user widens the dock.
                boolean compact=getWidth()<px(245);
                for(Component c:getComponents())if(c instanceof JButton b){
                    String text=(String)b.getClientProperty("frame.controlLabel");
                    if(text!=null)b.setText(compact?"":text);
                }
                super.doLayout();
            }
        };
        controls.setBorder(BorderFactory.createEmptyBorder(px(3), px(12), px(10), px(12)));
        var search = new JButton("Find",new Glyph("find",14));
        search.setToolTipText("Search files and actions (Ctrl+P)");
        search.addActionListener(event -> actions.get("quickOpen").actionPerformed(null));
        var refresh = new JButton("Reload",new Glyph("refresh",14));
        refresh.setToolTipText("Refresh project files");
        refresh.addActionListener(event -> explorer.refresh(null));
        var collapse = new JButton("Fold",new Glyph("collapse",14));
        collapse.setToolTipText("Collapse all project folders");
        collapse.addActionListener(event -> explorer.collapseAll());
        for (JButton button : List.of(search, refresh, collapse)) {
            button.putClientProperty("frame.controlLabel",button.getText());button.getAccessibleContext().setAccessibleName(button.getText());
            button.setMargin(new Insets(px(4), px(3), px(4), px(3)));button.setIconTextGap(px(3));
        }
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
                        g.setColor(new Color(a.getRed(), a.getGreen(), a.getBlue(), 16));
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
                            return ThemePalette.muted(ThemePalette.surface());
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
