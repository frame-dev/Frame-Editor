package ch.framedev.theme;

import static org.fife.ui.rsyntaxtextarea.TokenTypes.*;

import ch.framedev.config.Yaml;
import ch.framedev.editor.DocumentTab;

import com.formdev.flatlaf.*;

import org.fife.ui.rsyntaxtextarea.*;

import java.awt.*;
import java.util.List;

import javax.swing.*;

public record Theme(Yaml yaml) {
    public static final List<String> COLORS =
            List.of("background", "foreground", "sidebar", "accent", "selection", "caret");
    public static final List<String> SYNTAX =
            List.of(
                    "keyword",
                    "string",
                    "comment",
                    "function",
                    "number",
                    "type",
                    "constant",
                    "property",
                    "annotation",
                    "operator",
                    "punctuation",
                    "tag",
                    "error");

    public Theme {
        yaml.str("name");
        if (!List.of("light", "dark").contains(yaml.str("base")))
            throw new IllegalArgumentException("Expected light or dark base");
        yaml.group("font").str("family");
        yaml.group("font").number("size", 8, 72);
        yaml.group("components").number("padding", 0, 40);
        yaml.group("components").number("cornerRadius", 0, 60);
        var syntax = yaml.group("syntax");
        // Older themes have just the first five syntax colors. Extend only the in-memory palette.
        if (!syntax.data().keySet().containsAll(SYNTAX)) {
            var fallback = yaml.str("base").equals("light") ? "Light" : "Midnight";
            if (yaml.str("base").equals("dark")
                    && List.of("Dark", "Nord").contains(yaml.str("name")))
                fallback = yaml.str("name");
            try (var stream = Yaml.openResource("themes/" + fallback + ".yml")) {
                var bundled =
                        Yaml.parse(
                                        new String(
                                                stream.readAllBytes(),
                                                java.nio.charset.StandardCharsets.UTF_8))
                                .group("syntax");
                for (String key : SYNTAX.subList(5, SYNTAX.size()))
                    syntax.data().putIfAbsent(key, bundled.str(key));
            } catch (java.io.IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        }
        for (String group : List.of("colors", "syntax"))
            for (String key : group.equals("colors") ? COLORS : SYNTAX)
                if (!yaml.group(group).str(key).matches("#[a-fA-F0-9]{6}"))
                    throw new IllegalArgumentException(key + " needs a quoted #RRGGBB value");
    }

    public String name() {
        return yaml.str("name");
    }

    public Color color(String key) {
        return Color.decode(yaml.group(COLORS.contains(key) ? "colors" : "syntax").str(key));
    }

    public int padding() {
        return yaml.group("components").number("padding", 0, 40);
    }

    public void install() {
        var savedBindings=new java.util.ArrayList<LocalBindings>();
        for(Window window:Window.getWindows())if(window.isDisplayable())captureBindings(window,savedBindings);
        int radius = yaml.group("components").number("cornerRadius", 0, 60);
        FlatLaf.setGlobalExtraDefaults(
                java.util.Map.of(
                        "@background",
                        yaml.group("colors").str("sidebar"),
                        "@foreground",
                        yaml.group("colors").str("foreground"),
                        "@accentColor",
                        yaml.group("colors").str("accent"),
                        "Button.arc",
                        "" + radius,
                        "Component.arc",
                        "" + radius,
                        "TextComponent.arc",
                        "" + radius,
                        "TabbedPane.tabArc",
                        "" + Math.min(radius + 4, 16),
                        "TabbedPane.contentSeparatorHeight",
                        "1",
                        "TabbedPane.showTabSeparators",
                        "false",
                        "TabbedPane.tabInsets",
                        "8,14,8,10"));
        if (yaml.str("base").equals("light")) FlatLightLaf.setup();
        else FlatDarkLaf.setup();
        UIManager.put(
                "Component.accentColor", new javax.swing.plaf.ColorUIResource(color("accent")));
        UIManager.put("Frame.canvas", new javax.swing.plaf.ColorUIResource(color("background")));
        UIManager.put("Frame.secondary", new javax.swing.plaf.ColorUIResource(color("keyword")));
        UIManager.put("Frame.number", new javax.swing.plaf.ColorUIResource(color("number")));
        Color sidebar=color("sidebar"),canvas=color("background"),accent=color("accent");
        Color text=ThemePalette.readable(color("foreground"),sidebar);
        Color selection=color("selection"),selectedText=ThemePalette.readable(color("foreground"),selection);
        Color muted=ThemePalette.readable(color("comment"),sidebar);
        Color button=ThemePalette.mix(sidebar,text,.055), hover=ThemePalette.mix(sidebar,accent,.12);
        Color border=ThemePalette.mix(sidebar,text,.21);
        ThemePalette.put("Frame.muted",muted);
        ThemePalette.put("Frame.accentText",ThemePalette.readable(accent,sidebar));
        ThemePalette.put("Frame.border",border);
        ThemePalette.put("Frame.inputSurface",canvas);
        ThemePalette.put("Frame.raisedSurface",button);
        ThemePalette.put("Component.borderColor",border);
        ThemePalette.put("Component.focusColor",ThemePalette.contrasting(accent,sidebar,3.0));
        ThemePalette.put("Component.focusedBorderColor",ThemePalette.contrasting(accent,canvas,3.0));
        ThemePalette.put("Separator.foreground",border);
        // Keep all standard, detached extension tool surfaces in one semantic palette.
        // Accent/source syntax are never changed in the theme itself.
        for(String kind:List.of("Panel","ScrollPane","Viewport","List","Table","Tree","TextArea","TextPane","EditorPane",
                "Label","MenuBar","Menu","MenuItem","CheckBoxMenuItem","RadioButtonMenuItem","PopupMenu",
                "CheckBox","RadioButton","OptionPane","ToolTip","TableHeader","TabbedPane")){
            ThemePalette.put(kind+".background",sidebar);
            ThemePalette.put(kind+".foreground",text);
        }
        for(String kind:List.of("Button","ToggleButton")){
            ThemePalette.put(kind+".background",button);
            ThemePalette.put(kind+".foreground",ThemePalette.readable(text,button));
            ThemePalette.put(kind+".hoverBackground",hover);
            ThemePalette.put(kind+".pressedBackground",selection);
            ThemePalette.put(kind+".selectedBackground",selection);
            ThemePalette.put(kind+".selectedForeground",selectedText);
            ThemePalette.put(kind+".disabledText",ThemePalette.mix(text,sidebar,.44));
            ThemePalette.put(kind+".toolbar.hoverBackground",hover);
            ThemePalette.put(kind+".toolbar.pressedBackground",selection);
            ThemePalette.put(kind+".toolbar.selectedBackground",selection);
        }
        Color primaryText=ThemePalette.contrast(Color.WHITE,accent)>=ThemePalette.contrast(Color.BLACK,accent)?Color.WHITE:Color.BLACK;
        Color primaryAway=primaryText.equals(Color.WHITE)?Color.BLACK:Color.WHITE;
        ThemePalette.put("Button.default.background",accent);
        ThemePalette.put("Button.default.foreground",primaryText);
        ThemePalette.put("Button.default.hoverBackground",ThemePalette.mix(accent,primaryAway,.07));
        ThemePalette.put("Button.default.pressedBackground",ThemePalette.mix(accent,primaryAway,.15));
        ThemePalette.put("Button.default.focusedBackground",accent);
        ThemePalette.put("Button.default.borderColor",ThemePalette.contrasting(accent,sidebar,3.0));
        ThemePalette.put("Button.default.focusColor",ThemePalette.contrasting(accent,sidebar,3.0));
        for(String kind:List.of("TextField","PasswordField","FormattedTextField","ComboBox","Spinner")){
            ThemePalette.put(kind+".background",canvas);
            ThemePalette.put(kind+".foreground",ThemePalette.readable(color("foreground"),canvas));
            ThemePalette.put(kind+".inactiveBackground",sidebar);
        }
        for(String kind:List.of("List","Table","Tree","ComboBox","TextField","TextArea","TextPane","EditorPane","PasswordField","FormattedTextField",
                "Menu","MenuItem","CheckBoxMenuItem","RadioButtonMenuItem")){
            ThemePalette.put(kind+".selectionBackground",selection);
            ThemePalette.put(kind+".selectionForeground",selectedText);
            ThemePalette.put(kind+".selectionInactiveBackground",selection);
            ThemePalette.put(kind+".selectionInactiveForeground",selectedText);
        }
        ThemePalette.put("TextField.placeholderForeground",ThemePalette.readable(color("comment"),canvas));
        ThemePalette.put("TextArea.placeholderForeground",muted);
        ThemePalette.put("MenuItem.acceleratorForeground",muted);
        ThemePalette.put("MenuItem.acceleratorSelectionForeground",selectedText);
        UIManager.put("MenuItem.minimumWidth", 112);
        UIManager.put("MenuItem.minimumHeight", 26);
        UIManager.put("Button.minimumWidth", 36);
        UIManager.put("ComboBox.minimumWidth", 76);
        UIManager.put("List.cellMargins",new javax.swing.plaf.InsetsUIResource(3,7,3,7));
        UIManager.put("List.selectionArc",Math.min(radius,8));
        UIManager.put("List.selectionInsets",new javax.swing.plaf.InsetsUIResource(1,3,1,3));
        UIManager.put("Table.rowHeight",27);
        UIManager.put("Component.focusWidth",2);
        UIManager.put("Component.innerFocusWidth",0.5f);
        UIManager.put("Button.margin",new javax.swing.plaf.InsetsUIResource(5,12,5,12));
        UIManager.put("TextField.margin",new javax.swing.plaf.InsetsUIResource(5,8,5,8));
        UIManager.put("Tree.rowHeight", 28);
        UIManager.put("Tree.background", new javax.swing.plaf.ColorUIResource(color("sidebar")));
        UIManager.put(
                "Tree.selectionBackground",
                new javax.swing.plaf.ColorUIResource(color("selection")));
        UIManager.put(
                "Tree.selectionForeground",
                new javax.swing.plaf.ColorUIResource(selectedText));
        UIManager.put("Tree.selectionArc", 8);
        UIManager.put("Tree.selectionInsets", new javax.swing.plaf.InsetsUIResource(2,6,2,6));
        UIManager.put("TabbedPane.tabHeight", 42);
        UIManager.put("TabbedPane.minimumTabWidth", 92);
        UIManager.put("TabbedPane.maximumTabWidth", 260);
        UIManager.put("TabbedPane.tabAreaInsets", new javax.swing.plaf.InsetsUIResource(6,8,0,8));
        UIManager.put("TabbedPane.contentAreaInsets", new javax.swing.plaf.InsetsUIResource(0,0,0,0));
        UIManager.put(
                "TabbedPane.background", new javax.swing.plaf.ColorUIResource(color("sidebar")));
        UIManager.put(
                "TabbedPane.hoverColor",
                new javax.swing.plaf.ColorUIResource(alpha(color("accent"), 18)));
        UIManager.put(
                "TabbedPane.selectedBackground",
                new javax.swing.plaf.ColorUIResource(color("background")));
        UIManager.put(
                "TabbedPane.underlineColor", new javax.swing.plaf.ColorUIResource(color("accent")));
        UIManager.put("TabbedPane.tabSelectionHeight", 3);
        UIManager.put("TabbedPane.closeArc", radius);
        ThemePalette.put("TabbedPane.closeCrossColor", muted);
        UIManager.put("TabbedPane.closeHoverBackground", alpha(color("accent"), 22));
        ThemePalette.put("TabbedPane.closeHoverForeground", text);
        UIManager.put("SplitPane.dividerSize", 3);
        UIManager.put("ScrollBar.width", 12);
        UIManager.put("ScrollBar.showButtons", false);
        UIManager.put("ScrollBar.track", new javax.swing.plaf.ColorUIResource(color("sidebar")));
        UIManager.put("ScrollBar.thumb", new javax.swing.plaf.ColorUIResource(blend(blend(color("sidebar"), color("foreground"), .42), color("accent"), .22)));
        UIManager.put("ScrollBar.hoverThumbColor", new javax.swing.plaf.ColorUIResource(blend(color("sidebar"), color("foreground"), .58)));
        UIManager.put("ScrollBar.pressedThumbColor", new javax.swing.plaf.ColorUIResource(color("accent")));
        UIManager.put("ScrollBar.hoverTrackColor", new javax.swing.plaf.ColorUIResource(color("sidebar")));
        UIManager.put("ScrollBar.pressedTrackColor", new javax.swing.plaf.ColorUIResource(color("sidebar")));
        UIManager.put("ScrollBar.thumbInsets", new javax.swing.plaf.InsetsUIResource(2, 2, 2, 2));
        UIManager.put("ScrollBar.trackInsets", new javax.swing.plaf.InsetsUIResource(0, 0, 0, 0));
        UIManager.put("ScrollBar.thumbArc", 10);
        UIManager.put(
                "defaultFont",
                new javax.swing.plaf.FontUIResource(Font.SANS_SERIF, Font.PLAIN, ch.framedev.config.InterfaceScale.px(13)));
        FlatLaf.updateUI();
        savedBindings.forEach(LocalBindings::restore);
        scrollbarGeneration++;
        for (Window window : Window.getWindows()) if (window.isDisplayable()) refreshScrollbars(window);
    }

    /** LAF delegates may replace local InputMap/ActionMap on some platforms
     * (notably a list's first Aqua-to-FlatLaf refresh). Preserve application
     * bindings only, never copy inherited UI-resource actions from the old LAF. */
    private record LocalBindings(JComponent component,java.util.Map<Object,Action> actions,
                                 java.util.Map<Integer,java.util.Map<KeyStroke,Object>> inputs){
        static LocalBindings capture(JComponent c){
            var actions=new java.util.LinkedHashMap<Object,Action>();
            var map=c.getActionMap();
            if(!(map instanceof javax.swing.plaf.UIResource)&&map.keys()!=null)
                for(Object key:map.keys()){Action value=map.get(key);if(value!=null)actions.put(key,value);}
            var inputs=new java.util.LinkedHashMap<Integer,java.util.Map<KeyStroke,Object>>();
            for(int condition:new int[]{JComponent.WHEN_FOCUSED,JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT,JComponent.WHEN_IN_FOCUSED_WINDOW}){
                InputMap keys=c.getInputMap(condition);
                if(keys instanceof javax.swing.plaf.UIResource||keys.keys()==null)continue;
                var local=new java.util.LinkedHashMap<KeyStroke,Object>();
                for(KeyStroke key:keys.keys()){Object value=keys.get(key);if(value!=null)local.put(key,value);}
                if(!local.isEmpty())inputs.put(condition,local);
            }
            return new LocalBindings(c,actions,inputs);
        }
        void restore(){
            var map=component.getActionMap();
            actions.forEach(map::put);
            inputs.forEach((condition,keys)->keys.forEach(component.getInputMap(condition)::put));
        }
    }
    private static void captureBindings(Component component,java.util.List<LocalBindings> saved){
        if(component instanceof JComponent c){
            var local=LocalBindings.capture(c);
            if(!local.actions().isEmpty()||!local.inputs().isEmpty())saved.add(local);
        }
        if(component instanceof Container parent)for(Component child:parent.getComponents())captureBindings(child,saved);
    }
    /** Refresh a whole reattached tool tree without dropping application keyboard actions. */
    public static void refreshToolTree(Component root){
        var saved=new java.util.ArrayList<LocalBindings>();captureBindings(root,saved);
        SwingUtilities.updateComponentTreeUI(root);
        saved.forEach(LocalBindings::restore);
    }

    /** Apply the current palette to detached or reattached workbench tool components. */
    public void paintToolPanel(Component component) {
        // Tools created before startup's FlatLaf installation may be detached
        // from every window when FlatLaf.updateUI runs. Refresh those delegates
        // once per theme generation, before interpreting their LAF-owned colors.
        // Preserve custom code editors and explicitly styled tool components.
        if(component instanceof JComponent swing && !component.isDisplayable()
                && !(component instanceof RSyntaxTextArea)
                && !java.util.Objects.equals(swing.getClientProperty("frame.toolPaletteGeneration"),scrollbarGeneration)){
            var bindings=LocalBindings.capture(swing);
            swing.updateUI();
            bindings.restore();
            swing.putClientProperty("frame.toolPaletteGeneration",scrollbarGeneration);
        }
        var background=new javax.swing.plaf.ColorUIResource(color("sidebar"));
        var foreground=new javax.swing.plaf.ColorUIResource(ThemePalette.readable(color("foreground"),background));
        var selected=new javax.swing.plaf.ColorUIResource(color("selection"));
        var selectedForeground=new javax.swing.plaf.ColorUIResource(ThemePalette.readable(color("foreground"),selected));
        if(component instanceof JPanel || component instanceof JScrollPane || component instanceof JViewport
                || component instanceof JList<?> || component instanceof JTable || component instanceof JTree
                || component instanceof JTextArea || component instanceof JTextPane) {
            // Respect explicit custom colors (e.g. a diff preview or branded
            // extension panel). Generic LAF-owned colors remain theme-aware.
            if(!(component instanceof RSyntaxTextArea)){
                if(component.getBackground()==null||component.getBackground() instanceof javax.swing.plaf.UIResource)component.setBackground(background);
                if(component.getForeground()==null||component.getForeground() instanceof javax.swing.plaf.UIResource)component.setForeground(foreground);
            }
        }
        if(component instanceof JList<?> list){list.setSelectionBackground(selected);list.setSelectionForeground(selectedForeground);}
        if(component instanceof JTable table){table.setSelectionBackground(selected);table.setSelectionForeground(selectedForeground);}
        if(component instanceof javax.swing.text.JTextComponent text && !(component instanceof RSyntaxTextArea)){
            text.setCaretColor(color("caret"));text.setSelectionColor(selected);text.setSelectedTextColor(selectedForeground);
        }
        if (component instanceof JScrollBar bar) styleScrollbar(bar);
        if(component instanceof Container container)for(Component child:container.getComponents())paintToolPanel(child);
        component.repaint();
    }

    private static long scrollbarGeneration;

    /** Refresh delegates on each palette change, including detached tool panes. Never replace the model. */
    public void refreshScrollbars(Component component) {
        if (component instanceof JScrollBar bar) styleScrollbar(bar);
        else if (component instanceof Container container)
            for (Component child : container.getComponents()) refreshScrollbars(child);
    }

    private static void styleScrollbar(JScrollBar bar) {
        bar.putClientProperty("JScrollBar.showButtons", false);
        if (!(bar.getUI() instanceof com.formdev.flatlaf.ui.FlatScrollBarUI)
                || !java.util.Objects.equals(bar.getClientProperty("frame.scrollbarGeneration"), scrollbarGeneration)) {
            bar.updateUI();
            bar.putClientProperty("frame.scrollbarGeneration", scrollbarGeneration);
            bar.revalidate();
            bar.repaint();
        }
    }
    private static Color blend(Color from, Color to, double weight) {
        return new Color((int)Math.round(from.getRed()*(1-weight)+to.getRed()*weight),
                (int)Math.round(from.getGreen()*(1-weight)+to.getGreen()*weight),
                (int)Math.round(from.getBlue()*(1-weight)+to.getBlue()*weight));
    }

    private static Color alpha(Color color, int alpha) {
        return new Color(color.getRed(), color.getGreen(), color.getBlue(), alpha);
    }

    public int fontSize() {
        return yaml.group("font").number("size", 8, 72);
    }

    public void paint(DocumentTab tab, int size) {
        refreshScrollbars(tab.pane);
        tab.pane.setBorder(BorderFactory.createEmptyBorder());
        var a = tab.area;
        var font = yaml.group("font");
        a.setFont(new Font(font.str("family"), Font.PLAIN, ch.framedev.config.InterfaceScale.px(size)));
        a.setBackground(color("background"));
        // RSyntaxTextArea highlights embedded languages (PHP, JSP, JavaScript/CSS in HTML)
        // with pastel backgrounds unless explicitly overridden. These clash with dark syntax colors.
        a.setHighlightSecondaryLanguages(false);
        for (int i = 0; i < a.getSecondaryLanguageCount(); i++)
            a.setSecondaryLanguageBackground(i + 1, color("background"));
        a.setForeground(color("foreground"));
        a.setCaretColor(color("caret"));
        a.setSelectionColor(color("selection"));
        a.setUseSelectedTextColor(false);
        a.setCurrentLineHighlightColor(color("sidebar"));
        a.setMatchedBracketBGColor(color("selection"));
        int p = padding();
        a.setMargin(new Insets(p, p, p, p));
        var gutter = tab.pane.getGutter();
        gutter.setLineNumberFont(a.getFont().deriveFont(ch.framedev.config.InterfaceScale.px((float)Math.max(8, size - 2))));
        gutter.setBackground(color("background"));
        gutter.setLineNumberColor(color("comment"));
        gutter.setBorderColor(color("sidebar"));
        a.setHyperlinkForeground(color("function"));
        a.setMatchedBracketBorderColor(color("accent"));
        a.setAnimateBracketMatching(false);
        var scheme = new SyntaxScheme(a.getFont(), false);
        for (int i = 0; i < scheme.getStyleCount(); i++) {
            var style = scheme.getStyle(i);
            if (style == null) continue;
            style.foreground = color(syntaxColor(i));
            if (i == COMMENT_EOL
                    || i == COMMENT_MULTILINE
                    || i == COMMENT_DOCUMENTATION
                    || i == MARKUP_COMMENT || i == COMMENT_MARKUP) style.font = a.getFont().deriveFont(Font.ITALIC);
            if (i == RESERVED_WORD_2) style.font = a.getFont().deriveFont(Font.BOLD);
        }
        if (SyntaxConstants.SYNTAX_STYLE_MARKDOWN.equals(a.getSyntaxEditingStyle())) {
            scheme.getStyle(RESERVED_WORD).foreground = color("function");
            scheme.getStyle(RESERVED_WORD).font = a.getFont().deriveFont(Font.BOLD);
            scheme.getStyle(RESERVED_WORD_2).foreground = color("foreground");
            scheme.getStyle(DATA_TYPE).font = a.getFont().deriveFont(Font.ITALIC);
            scheme.getStyle(DATA_TYPE).foreground = color("foreground");
            scheme.getStyle(PREPROCESSOR).foreground = color("string");
            scheme.getStyle(REGEX).foreground = color("property");
            scheme.getStyle(ANNOTATION).foreground = color("function");
            scheme.getStyle(ANNOTATION).underline = true;
        }
        a.setSyntaxScheme(scheme);
    }

    private static String syntaxColor(int token) {
        return switch (token) {
            case COMMENT_EOL,
                    COMMENT_MULTILINE,
                    COMMENT_DOCUMENTATION,
                    COMMENT_MARKUP,
                    MARKUP_COMMENT ->
                    "comment";
            case RESERVED_WORD, RESERVED_WORD_2 -> "keyword";
            case DATA_TYPE -> "type";
            case LITERAL_BOOLEAN, MARKUP_ENTITY_REFERENCE -> "constant";
            case ANNOTATION,
                    PREPROCESSOR,
                    COMMENT_KEYWORD,
                    MARKUP_DTD,
                    MARKUP_PROCESSING_INSTRUCTION ->
                    "annotation";
            case LITERAL_STRING_DOUBLE_QUOTE,
                    LITERAL_CHAR,
                    LITERAL_BACKQUOTE,
                    MARKUP_TAG_ATTRIBUTE_VALUE,
                    MARKUP_CDATA,
                    REGEX ->
                    "string";
            case FUNCTION -> "function";
            case MARKUP_TAG_ATTRIBUTE, VARIABLE -> "property";
            case LITERAL_NUMBER_DECIMAL_INT, LITERAL_NUMBER_FLOAT, LITERAL_NUMBER_HEXADECIMAL ->
                    "number";
            case OPERATOR -> "operator";
            case SEPARATOR, MARKUP_TAG_DELIMITER, MARKUP_CDATA_DELIMITER -> "punctuation";
            case MARKUP_TAG_NAME -> "tag";
            case ERROR_IDENTIFIER, ERROR_STRING_DOUBLE, ERROR_CHAR, ERROR_NUMBER_FORMAT -> "error";
            default -> "foreground";
        };
    }
}
