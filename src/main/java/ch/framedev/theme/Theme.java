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
        UIManager.put("Frame.muted", color("comment"));
        // Tool panes may be constructed before FlatLaf is installed. Set explicit palette defaults.
        for(String kind:List.of("Panel","ScrollPane","Viewport","List","Table","Tree","TextArea","TextPane","EditorPane")){
            UIManager.put(kind+".background",new javax.swing.plaf.ColorUIResource(color("sidebar")));
            UIManager.put(kind+".foreground",new javax.swing.plaf.ColorUIResource(color("foreground")));
        }
        for(String kind:List.of("List","Table","Tree")){
            UIManager.put(kind+".selectionBackground",new javax.swing.plaf.ColorUIResource(color("selection")));
            UIManager.put(kind+".selectionForeground",new javax.swing.plaf.ColorUIResource(color("foreground")));
        }
        UIManager.put("Tree.rowHeight", 28);
        UIManager.put("Tree.background", new javax.swing.plaf.ColorUIResource(color("sidebar")));
        UIManager.put(
                "Tree.selectionBackground",
                new javax.swing.plaf.ColorUIResource(color("selection")));
        UIManager.put(
                "Tree.selectionForeground",
                new javax.swing.plaf.ColorUIResource(color("foreground")));
        UIManager.put("Tree.selectionArc", 8);
        UIManager.put("Tree.selectionInsets", "2,6,2,6");
        UIManager.put("TabbedPane.tabHeight", 42);
        UIManager.put("TabbedPane.minimumTabWidth", 92);
        UIManager.put("TabbedPane.maximumTabWidth", 260);
        UIManager.put("TabbedPane.tabAreaInsets", "6,8,0,8");
        UIManager.put("TabbedPane.contentAreaInsets", "0,0,0,0");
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
        UIManager.put("TabbedPane.closeCrossColor", color("comment"));
        UIManager.put("TabbedPane.closeHoverBackground", alpha(color("accent"), 22));
        UIManager.put("TabbedPane.closeHoverForeground", color("foreground"));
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
        scrollbarGeneration++;
        for (Window window : Window.getWindows()) if (window.isDisplayable()) refreshScrollbars(window);
    }

    /** Apply the current palette to detached or reattached workbench tool components. */
    public void paintToolPanel(Component component) {
        var background=new javax.swing.plaf.ColorUIResource(color("sidebar"));
        var foreground=new javax.swing.plaf.ColorUIResource(color("foreground"));
        var selected=new javax.swing.plaf.ColorUIResource(color("selection"));
        if(component instanceof JPanel || component instanceof JScrollPane || component instanceof JViewport
                || component instanceof JList<?> || component instanceof JTable || component instanceof JTree
                || component instanceof JTextArea || component instanceof JTextPane) {
            component.setBackground(background);
            component.setForeground(foreground);
        }
        if(component instanceof JList<?> list){list.setSelectionBackground(selected);list.setSelectionForeground(foreground);}
        if(component instanceof JTable table){table.setSelectionBackground(selected);table.setSelectionForeground(foreground);}
        if(component instanceof javax.swing.text.JTextComponent text && !(component instanceof RSyntaxTextArea)){
            text.setCaretColor(color("caret"));text.setSelectionColor(selected);text.setSelectedTextColor(foreground);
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
