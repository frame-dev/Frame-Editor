package ch.framedev.ui;

import static ch.framedev.config.InterfaceScale.px;

import ch.framedev.config.Config;
import ch.framedev.theme.Theme;

import java.awt.*;

import javax.swing.*;

// Runtime-only Swing component; Frame persists data, not the live component graph.
@SuppressWarnings("serial")
final class ThemePicker extends JComboBox<String> {
    ThemePicker(Config config) {
        super(config.themes.keySet().toArray(String[]::new));
        setSelectedItem(config.theme.name());
        setMaximumRowCount(12);
        setRenderer(
                new DefaultListCellRenderer() {
                    @Override
                    public Component getListCellRendererComponent(
                            JList<?> list,
                            Object value,
                            int index,
                            boolean selected,
                            boolean focus) {
                        super.getListCellRendererComponent(list, value, index, selected, focus);
                        Theme theme = config.themes.get(value);
                        if (theme != null) {
                            setIcon(new Swatch(theme));
                            setIconTextGap(10);
                            if (index >= 0) setBorder(BorderFactory.createEmptyBorder(px(5), px(8), px(5), px(8)));
                        }
                        return this;
                    }
                });
    }

    private record Swatch(Theme theme) implements Icon {
        public int getIconWidth() {
            return 54;
        }

        public int getIconHeight() {
            return 18;
        }

        public void paintIcon(Component c, Graphics graphics, int x, int y) {
            var g = (Graphics2D) graphics.create();
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setColor(theme.color("background"));
            g.fillRoundRect(x, y, 54, 18, 8, 8);
            int dx = 5;
            for (String token : java.util.List.of("keyword", "function", "string", "number")) {
                g.setColor(theme.color(token));
                g.fillOval(x + dx, y + 5, 8, 8);
                dx += 12;
            }
            g.dispose();
        }
    }
}
