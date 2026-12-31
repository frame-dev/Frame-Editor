package ch.framedev.ui;

import static ch.framedev.config.InterfaceScale.px;

import java.awt.*;
import java.awt.image.BufferedImage;
import javax.swing.*;

/** Lightweight, in-process splash; progress is completed startup phases, not elapsed time. */
public final class StartupScreen implements AutoCloseable {
    private static final Color CANVAS = new Color(0x181B27);
    private static final Color BORDER = new Color(0x34384B);
    private static final Color TEXT = new Color(0xF1F3FA);
    private static final Color MUTED = new Color(0xA5ADCB);
    private static final Color BLUE = new Color(0x83AAFF);
    private static final Color PURPLE = new Color(0xD390ED);
    private static final int PHASES = 3;
    private final JWindow window;
    private final JLabel status = new JLabel("Preparing editor and extensions...");
    private final JLabel steps = new JLabel("0 / " + PHASES);
    private final JProgressBar progress = new JProgressBar(0, PHASES) {
        @Override protected void paintComponent(Graphics graphics) {
            var g = (Graphics2D) graphics.create();
            try {
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                int height = getHeight(), width = getWidth();
                if (width <= 0 || height <= 0) return;
                g.setColor(BORDER);
                g.fillRoundRect(0, 0, width, height, height, height);
                int filled = (int)Math.round(width * getPercentComplete());
                if (filled > 0) {
                    g.setPaint(new GradientPaint(0, 0, BLUE, width, 0, PURPLE));
                    g.fillRoundRect(0, 0, filled, height, height, height);
                }
            } finally { g.dispose(); }
        }
    };

    public static StartupScreen open() {
        if (GraphicsEnvironment.isHeadless()) return null;
        if (!SwingUtilities.isEventDispatchThread()) throw new IllegalStateException("Startup screen must be shown on EDT");
        var window = new JWindow();
        try { return new StartupScreen(window); }
        catch (RuntimeException failed) { window.dispose(); throw failed; }
    }

    private StartupScreen(JWindow window) {
        this.window = window;
        window.setName("frameStartupScreen");
        window.setFocusableWindowState(false);
        var content = new JPanel(new BorderLayout(px(12), px(18)));
        content.setBackground(CANVAS);
        content.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(BORDER),
                BorderFactory.createEmptyBorder(px(24), px(26), px(22), px(26))));
        var heading = new JPanel(new BorderLayout(px(16), 0));
        heading.setOpaque(false);
        heading.add(new JLabel(brand()), BorderLayout.WEST);
        var labels = new JPanel();
        labels.setOpaque(false);
        labels.setLayout(new BoxLayout(labels, BoxLayout.Y_AXIS));
        var name = new JLabel("Frame Editor");
        name.setForeground(TEXT);
        name.setFont(name.getFont().deriveFont(Font.BOLD, px(23f)));
        var tagline = new JLabel("Starting your workspace");
        tagline.setForeground(MUTED);
        tagline.setFont(tagline.getFont().deriveFont(px(12f)));
        labels.add(name);
        labels.add(Box.createVerticalStrut(px(5)));
        labels.add(tagline);
        heading.add(labels, BorderLayout.CENTER);
        content.add(heading, BorderLayout.CENTER);

        var loading = new JPanel(new BorderLayout(0, px(9)));
        loading.setOpaque(false);
        var metadata = new JPanel(new BorderLayout(px(10), 0));
        metadata.setOpaque(false);
        status.setName("startupPhase");
        status.setForeground(MUTED);
        status.setFont(status.getFont().deriveFont(px(11f)));
        steps.setName("startupProgressCount");
        steps.setForeground(TEXT);
        steps.setFont(steps.getFont().deriveFont(px(11f)));
        metadata.add(status, BorderLayout.CENTER);
        metadata.add(steps, BorderLayout.EAST);
        loading.add(metadata, BorderLayout.NORTH);
        progress.setName("startupProgress");
        progress.getAccessibleContext().setAccessibleName("Completed startup phases");
        progress.setBorderPainted(false);
        progress.setOpaque(false);
        progress.setPreferredSize(new Dimension(px(330), px(7)));
        loading.add(progress, BorderLayout.SOUTH);
        content.add(loading, BorderLayout.SOUTH);
        window.setContentPane(content);
        window.pack();
        window.setLocationRelativeTo(null);
        window.setVisible(true);
    }

    private static ImageIcon brand() {
        String[] keys = {"Component.accentColor", "Frame.secondary", "Frame.canvas"};
        Color[] colors = {BLUE, PURPLE, CANVAS};
        Object[] original = new Object[keys.length];
        try {
            for (int i=0;i<keys.length;i++) { original[i] = UIManager.get(keys[i]); UIManager.put(keys[i], colors[i]); }
            Glyph glyph = new Glyph("brand", 64);
            var image = new BufferedImage(glyph.getIconWidth(), glyph.getIconHeight(), BufferedImage.TYPE_INT_ARGB);
            var g = image.createGraphics();
            try { glyph.paintIcon(new JLabel(), g, 0, 0); } finally { g.dispose(); }
            return new ImageIcon(image);
        } finally {
            for (int i=0;i<keys.length;i++) UIManager.put(keys[i], original[i]);
        }
    }

    /** Call after the prior phase completed, before starting the next. */
    public void phase(int completed, String description) {
        if (completed < progress.getValue() || completed > PHASES)
            throw new IllegalArgumentException("Startup phases must advance monotonically");
        status.setText(description);
        steps.setText(completed + " / " + PHASES);
        progress.setValue(completed);
        // The next startup phase may construct Swing components on this same EDT.
        // Paint the completed milestone immediately without artificial delays.
        try {
            window.getRootPane().paintImmediately(0, 0, window.getWidth(), window.getHeight());
            Toolkit.getDefaultToolkit().sync();
        } catch (RuntimeException unavailable) { /* Progress painting remains optional. */ }
    }

    JWindow window() { return window; }

    @Override public void close() { window.dispose(); }
}
