package ch.framedev.ui;

import java.awt.*;
import java.awt.geom.*;
import ch.framedev.theme.ThemePalette;

import javax.swing.*;

record Glyph(String id, int size) implements Icon {
    static java.util.Map<String, String> custom = java.util.Map.of();
    static final java.util.List<String> choices =
            java.util.List.of(
                    "Automatic",
                    "code",
                    "page",
                    "braces",
                    "markdown",
                    "terminal",
                    "settings",
                    "run",
                    "brand");

    public int getIconWidth() {
        return ch.framedev.config.InterfaceScale.px(size);
    }

    public int getIconHeight() {
        return ch.framedev.config.InterfaceScale.px(size);
    }

    static Color accent() {
        return ThemePalette.ui("Component.accentColor",new Color(95,85,200));
    }

    static Glyph file(String name) {
        return file(name, 16);
    }

    static Glyph file(String name, int size) {
        var ext = name.substring(name.lastIndexOf('.') + 1).toLowerCase();
        if (custom.containsKey(ext)) return new Glyph(custom.get(ext), size);
        return new Glyph(
                switch (ext) {
                    case "json", "yaml", "yml", "toml", "properties", "xml" -> "braces";
                    case "java", "ts", "js", "py", "css", "html", "rs", "go", "kt", "cpp", "c" ->
                            "code";
                    case "md", "markdown" -> "markdown";
                    default -> "page";
                },
                size);
    }

    public void paintIcon(Component c, Graphics graphics, int x, int y) {
        var g = (Graphics2D) graphics.create();
        g.translate(x, y);
        g.scale(getIconWidth() / 24., getIconHeight() / 24.);
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        Color background=c.getBackground()==null?ThemePalette.surface():c.getBackground();
        g.setColor(ThemePalette.contrasting(c.getForeground(),background,3.0));
        g.setStroke(new BasicStroke(1.8f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        switch (id) {
            case "cut" -> {
                g.drawOval(3, 3, 6, 6);
                g.drawOval(3, 15, 6, 6);
                line(g, 8, 8, 20, 20);
                line(g, 8, 16, 20, 4);
            }
            case "copy" -> {
                g.drawRoundRect(8, 8, 13, 13, 3, 3);
                line(g, 5, 16, 3, 16, 3, 3, 16, 3, 16, 5);
            }
            case "paste" -> {
                g.drawRoundRect(8, 2, 8, 5, 2, 2);
                line(g, 8, 5, 4, 5, 4, 21, 20, 21, 20, 5, 16, 5);
                line(g, 8, 11, 16, 11);
                line(g, 8, 15, 14, 15);
            }
            case "rename" -> {
                line(g, 3, 21, 4, 16, 17, 3, 21, 7, 8, 20, 3, 21);
                line(g, 14, 6, 18, 10);
                line(g, 14, 21, 21, 21);
            }
            case "delete" -> {
                line(g, 3, 6, 21, 6);
                line(g, 9, 6, 9, 3, 15, 3, 15, 6);
                line(g, 5, 6, 6, 21, 18, 21, 19, 6);
                line(g, 10, 10, 10, 17);
                line(g, 14, 10, 14, 17);
            }
            case "chevronDown" -> line(g,5,9,12,16,19,9);
            case "goTo" -> {line(g,3,12,20,12);line(g,14,5,21,12,14,19);}
            case "quickFix" -> {g.drawOval(6,3,12,12);line(g,9,15,9,18,15,18,15,15);line(g,10,21,14,21);}
            case "collapse" -> {line(g,5,8,12,3,19,8);line(g,5,17,12,12,19,17);}
            case "refresh" -> {
                g.drawArc(4, 4, 16, 16, 50, 280);
                line(g, 12, 6, 18, 6, 18, 0);
            }
            case "settings" -> {
                g.drawOval(5, 5, 14, 14);
                g.drawOval(9, 9, 6, 6);
                for (int i = 0; i < 8; i++) {
                    line(g, 12, 2, 12, 5);
                    g.rotate(Math.PI / 4, 12, 12);
                }
            }
            case "exit", "closeProject" -> {
                g.drawRoundRect(4, 4, 12, 16, 2, 2);
                line(g, 12, 12, 21, 12);
                line(g, 18, 8, 22, 12);
                line(g, 18, 16, 22, 12);
            }
            case "stopRun", "stopDebug" -> {
                if (c.isEnabled()) g.setColor(ThemePalette.contrasting(new Color(0xFF628C),background,3.0));
                g.fillRoundRect(5, 5, 14, 14, 3, 3);
            }
            case "run" -> {
                if (c.isEnabled())
                    g.setColor(
                            com.formdev.flatlaf.FlatLaf.isLafDark()
                                    ? new Color(0x57D99B)
                                    : new Color(0x13834B));
                g.fillPolygon(new int[] {5, 21, 5}, new int[] {3, 12, 21}, 3);
            }
            case "terminal" -> {
                g.drawRoundRect(2, 4, 20, 16, 3, 3);
                line(g, 6, 9, 9, 12, 6, 15);
                line(g, 12, 15, 17, 15);
            }
            case "newTerminal" -> {
                line(g, 5, 12, 19, 12);
                line(g, 12, 5, 12, 19);
            }
            case "brand" -> {
                g.setPaint(
                        new GradientPaint(
                                2, 0, accent(), 22, 24, UIManager.getColor("Frame.secondary")));
                g.fillRoundRect(1, 1, 22, 22, 6, 6);
                g.setColor(UIManager.getColor("Frame.canvas"));
                g.setStroke(new BasicStroke(2.3f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                line(g, 7, 16, 7, 7, 17, 7);
                line(g, 11, 17, 11, 11, 16, 11);
            }
            case "explorer" -> {
                g.drawRoundRect(2, 4, 20, 16, 3, 3);
                line(g, 9, 4, 9, 20);
            }
            case "folder" -> {
                g.setColor(ThemePalette.contrasting(accent(),background,3.0));
                line(g, 2, 19, 2, 5, 9, 5, 12, 8, 22, 8, 22, 19, 2, 19);
            }
            case "open" -> {
                line(g, 3, 19, 3, 5, 9, 5, 12, 8, 19, 8, 19, 11);
                line(g, 3, 19, 7, 11, 22, 11, 18, 19, 3, 19);
            }
            case "save" -> {
                line(g, 4, 20, 4, 4, 16, 4, 20, 8, 20, 20, 4, 20);
                line(g, 8, 4, 8, 10, 15, 10, 15, 4);
                line(g, 8, 20, 8, 14, 16, 14, 16, 20);
            }
            case "new", "page" -> {
                line(g, 5, 21, 5, 3, 14, 3, 19, 8, 19, 21, 5, 21);
                line(g, 13, 3, 13, 9, 19, 9);
                line(g, 9, 14, 15, 14);
                if (id.equals("new")) line(g, 12, 11, 12, 17);
            }
            case "structure" -> {
                for (int i = 5; i <= 19; i += 7) {
                    g.fillOval(3, i - 1, 3, 3);
                    line(g, 9, i, 21, i);
                }
            }
            case "git" -> {
                g.drawOval(3, 2, 5, 5);
                g.drawOval(16, 4, 5, 5);
                g.drawOval(3, 17, 5, 5);
                line(g, 5, 7, 5, 17);
                g.draw(new QuadCurve2D.Double(18, 9, 18, 14, 5, 14));
            }
            case "problems" -> {
                g.drawOval(2, 2, 20, 20);
                line(g, 12, 7, 12, 13);
                g.fillOval(11, 16, 2, 2);
            }
            case "build" -> {
                line(g, 2, 9, 9, 2, 16, 9, 9, 16, 2, 9);
                line(g, 12, 13, 20, 21, 22, 19, 14, 11);
            }
            case "testExplorer" -> {
                line(g, 8, 3, 16, 3);
                line(g, 10, 3, 10, 10, 4, 19, 5, 21, 19, 21, 20, 19, 14, 10, 14, 3);
                line(g, 7, 15, 17, 15);
                g.drawOval(10, 17, 2, 2);
            }
            case "debug" -> {
                g.setColor(ThemePalette.contrasting(new Color(0x43bc82),background,3.0));
                g.drawRoundRect(6, 6, 12, 15, 10, 10);
                line(g, 9, 6, 7, 3);
                line(g, 15, 6, 17, 3);
                for (int i = 9; i <= 17; i += 4) {
                    line(g, 3, i, 6, i);
                    line(g, 18, i, 21, i);
                }
                line(g, 12, 13, 12, 20);
            }
            case "find", "searchProject" -> {
                g.drawOval(3, 3, 13, 13);
                line(g, 15, 15, 21, 21);
            }
            case "undo", "redo" -> {
                if (id.equals("redo")) {
                    g.translate(24, 0);
                    g.scale(-1, 1);
                }
                line(g, 8, 5, 3, 10, 8, 15);
                g.draw(new CubicCurve2D.Float(3, 10, 14, 10, 20, 8, 20, 18));
            }
            case "themes" -> {
                g.drawOval(3, 3, 18, 18);
                g.fillArc(3, 3, 18, 18, 90, 180);
            }
            case "braces" -> {
                g.setColor(ThemePalette.contrasting(ThemePalette.ui("Frame.number",ThemePalette.foreground()),background,3.0));
                line(g, 9, 3, 6, 4, 6, 10, 3, 12, 6, 14, 6, 20, 9, 21);
                line(g, 15, 3, 18, 4, 18, 10, 21, 12, 18, 14, 18, 20, 15, 21);
            }
            case "markdown" -> {
                g.setColor(ThemePalette.contrasting(accent(),background,3.0));
                line(g, 3, 17, 3, 7, 8, 13, 13, 7, 13, 17);
                line(g, 19, 7, 19, 17);
                line(g, 16, 14, 19, 17, 22, 14);
            }
            default -> {
                g.setColor(ThemePalette.contrasting(ThemePalette.ui("Frame.secondary",ThemePalette.foreground()),background,3.0));
                line(g, 7, 6, 2, 12, 7, 18);
                line(g, 17, 6, 22, 12, 17, 18);
                line(g, 14, 4, 10, 20);
            }
        }
        g.dispose();
    }

    static void line(Graphics2D g, int... points) {
        var p = new Path2D.Float();
        p.moveTo(points[0], points[1]);
        for (int i = 2; i < points.length; i += 2) p.lineTo(points[i], points[i + 1]);
        g.draw(p);
    }
}
