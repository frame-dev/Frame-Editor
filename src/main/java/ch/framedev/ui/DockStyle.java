package ch.framedev.ui;

import static ch.framedev.config.InterfaceScale.px;

import javax.swing.*;
import javax.swing.border.Border;
import java.awt.*;

/** Shared visual vocabulary for the compact Frame Structure and Tests tool panes. */
final class DockStyle {
    private DockStyle() {}

    /** Flow toolbar whose preferred height follows the available dock width. */
    static final class WrapFlow extends FlowLayout {
        WrapFlow(int hgap, int vgap) { super(LEFT, hgap, vgap); }

        @Override public Dimension preferredLayoutSize(Container target) {
            int width = target.getWidth();
            if (target.getParent() != null && target.getParent().getWidth() > 0)
                width = target.getParent().getWidth();
            if (width <= 0) return super.preferredLayoutSize(target);
            Insets insets = target.getInsets();
            int available = Math.max(1, width - insets.left - insets.right - 2 * getHgap());
            int x = 0, row = 0, height = 0;
            for (Component child : target.getComponents()) {
                if (!child.isVisible()) continue;
                Dimension size = child.getPreferredSize();
                if (x > 0 && x + getHgap() + size.width > available) {
                    height += row + getVgap();
                    x = 0; row = 0;
                }
                x += (x == 0 ? 0 : getHgap()) + size.width;
                row = Math.max(row, size.height);
            }
            return new Dimension(width, height + row + insets.top + insets.bottom + 2 * getVgap());
        }
    }
    /** Full-width fields in side docks, a single row in the wider bottom dock. */
    static JPanel responsiveFields(JComponent... fields) {
        var result = new JPanel(new LayoutManager() {
            private boolean stacked(Container parent) {
                int width = parent.getParent() == null ? parent.getWidth() : parent.getParent().getWidth();
                return ResponsiveDockSplit.sidebar(parent) || width > 0 && width < 440;
            }
            @Override public void addLayoutComponent(String name, Component component) {}
            @Override public void removeLayoutComponent(Component component) {}
            @Override public Dimension preferredLayoutSize(Container parent) {
                boolean stacked = stacked(parent);
                int w = 0, h = 0;
                Insets insets = parent.getInsets();
                for (Component field : parent.getComponents()) {
                    Dimension size = field.getPreferredSize();
                    w = stacked ? Math.max(w, size.width) : w + size.width + 6;
                    h = stacked ? h + size.height + 4 : Math.max(h, size.height);
                }
                return new Dimension(w + insets.left + insets.right, h + insets.top + insets.bottom);
            }
            @Override public Dimension minimumLayoutSize(Container parent) { return new Dimension(px(80), px(26)); }
            @Override public void layoutContainer(Container parent) {
                Insets insets = parent.getInsets();
                int w = Math.max(0, parent.getWidth() - insets.left - insets.right);
                int h = Math.max(0, parent.getHeight() - insets.top - insets.bottom);
                int x = insets.left, y = insets.top;
                boolean stacked = stacked(parent);
                int flex = fields.length > 1 ? 1 : 0;
                int fixed = 0;
                for (int i = 0; i < fields.length; i++)
                    if (i != flex) fixed += fields[i].getPreferredSize().width + 6;
                for (int i = 0; i < fields.length; i++) {
                    var field = fields[i];
                    int width = stacked ? w : Math.min(Math.max(0, insets.left + w - x),
                            i == flex ? Math.max(0, w - fixed) : field.getPreferredSize().width);
                    int height = stacked ? field.getPreferredSize().height : h;
                    field.setBounds(x, y, width, height);
                    if (stacked) y += height + 4;
                    else x += width + 6;
                }
            }
        });
        for (JComponent field : fields) result.add(field);
        return result;
    }
    static Color color(String key, Color fallback) {
        Color value = UIManager.getColor(key);
        return value == null ? fallback : value;
    }

    static Color muted(Color background) {
        return readable(color("Frame.muted", color("Label.foreground", Color.GRAY)), background);
    }

    static Color readable(Color preferred, Color background) {
        if (preferred == null) preferred = Color.GRAY;
        if (background == null || contrast(preferred, background) >= 4.5) return preferred;
        Color target = contrast(Color.WHITE, background) >= contrast(Color.BLACK, background)
                ? Color.WHITE : Color.BLACK;
        for (int step = 1; step <= 10; step++) {
            double amount = step / 10.0;
            Color candidate = new Color(
                    (int) Math.round(preferred.getRed() * (1 - amount) + target.getRed() * amount),
                    (int) Math.round(preferred.getGreen() * (1 - amount) + target.getGreen() * amount),
                    (int) Math.round(preferred.getBlue() * (1 - amount) + target.getBlue() * amount));
            if (contrast(candidate, background) >= 4.5) return candidate;
        }
        return target;
    }

    static double contrast(Color a, Color b) {
        double l1 = luminance(a), l2 = luminance(b);
        return (Math.max(l1, l2) + .05) / (Math.min(l1, l2) + .05);
    }

    private static double luminance(Color c) {
        return .2126 * channel(c.getRed()) + .7152 * channel(c.getGreen()) + .0722 * channel(c.getBlue());
    }

    private static double channel(int value) {
        double s = value / 255.0;
        return s <= .04045 ? s / 12.92 : Math.pow((s + .055) / 1.055, 2.4);
    }

    static JLabel label(String name, String icon) {
        var label = new JLabel(name, icon == null ? null : new Glyph(icon, 14), SwingConstants.LEADING);
        label.setFont(label.getFont().deriveFont(Font.BOLD, px(11f)));
        label.setIconTextGap(px(6));
        label.putClientProperty("html.disable", true);
        return label;
    }

    static JButton tool(String name, String icon, boolean text, Runnable run) {
        var button = new JButton(text ? name : "", icon == null ? null : new Glyph(icon, 15));
        button.setName(name);
        button.getAccessibleContext().setAccessibleName(name);
        button.setToolTipText(name);
        button.setActionCommand(name);
        button.putClientProperty("JButton.buttonType", "toolBarButton");
        button.setMargin(new Insets(px(3), px(6), px(3), px(6)));
        button.setIconTextGap(px(5));
        button.addActionListener(e -> run.run());
        return button;
    }

    static void tool(JButton button) {
        button.putClientProperty("JButton.buttonType", "toolBarButton");
        button.setMargin(new Insets(px(3), px(6), px(3), px(6)));
        button.setIconTextGap(px(5));
    }

    static Border divider(int top, int left, int bottom, int right) {
        return BorderFactory.createMatteBorder(top, left, bottom, right,
                color("Component.borderColor", color("Tree.background", Color.GRAY)));
    }

    static void tree(JTree tree) {
        tree.setRowHeight(px(27));
        tree.setBorder(BorderFactory.createEmptyBorder(px(3), px(3), px(4), px(5)));
        tree.setRootVisible(false);
        tree.setShowsRootHandles(true);
        tree.setToggleClickCount(2);
    }

    /** Reusable renderer with readable details; never uses default platform file icons. */
    static final class Row extends JPanel {
        final JLabel name = new JLabel();
        final JLabel detail = new JLabel();

        Row() {
            super(new BorderLayout(9, 0));
            setOpaque(true);
            setBorder(BorderFactory.createEmptyBorder(px(2), px(3), px(2), px(7)));
            name.setName("dockRowName");
            detail.setName("dockRowDetail");
            name.putClientProperty("html.disable", true);
            detail.putClientProperty("html.disable", true);
            name.setIconTextGap(px(7));
            detail.setHorizontalAlignment(SwingConstants.TRAILING);
            add(name, BorderLayout.CENTER);
            add(detail, BorderLayout.EAST);
        }

        // Swing paints renderer containers without validating their child layout.
        @Override protected void paintComponent(Graphics graphics) {
            doLayout();
            super.paintComponent(graphics);
        }

        Component render(JTree tree, String text, Icon icon, String secondary,
                Color secondaryColor, boolean selected, boolean bold, String tooltip) {
            Color background = selected ? color("Tree.selectionBackground", tree.getBackground()) : tree.getBackground();
            Color foreground = selected ? color("Tree.selectionForeground", tree.getForeground()) : tree.getForeground();
            setBackground(background);
            name.setBackground(background);
            detail.setBackground(background);
            name.setForeground(readable(foreground, background));
            name.setText(text);
            name.setIcon(icon);
            name.setFont(tree.getFont().deriveFont(bold ? Font.BOLD : Font.PLAIN));
            detail.setText(secondary);
            detail.setVisible(secondary != null && !secondary.isBlank());
            detail.setFont(tree.getFont().deriveFont(Font.PLAIN, Math.max(10f, tree.getFont().getSize2D() - 1f)));
            detail.setForeground(readable(secondaryColor == null ? muted(background) : secondaryColor, background));
            setToolTipText(tooltip);
            return this;
        }
    }
}
