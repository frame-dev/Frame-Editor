package ch.framedev.ui;

import javax.swing.*;
import java.awt.*;
import java.awt.event.*;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Objects;

/** In-window, non-modal notifications. Never requests text-editor focus. */
final class Notifications {
    record Notice(String title, String message, boolean error, String actionLabel,
                  Runnable action, Instant time, int repeats) {
        String text() { return title + (repeats > 1 ? " (" + repeats + ")" : "") + " — " + message; }
    }
    private final Editor editor;
    private final ArrayDeque<Notice> history = new ArrayDeque<>();
    private final JButton bell = new JButton("Notifications");
    private final JPanel card = new JPanel(new BorderLayout(8, 8));
    private final DefaultListModel<Notice> model = new DefaultListModel<>();
    private final JList<Notice> list = new JList<>(model);
    private final JPanel center = new JPanel(new BorderLayout(8, 8));
    private final Timer timeout = new Timer(11000, e -> dismiss());
    private int unread;
    private boolean closed;
    private Notice latest;
    private final ComponentAdapter resize = new ComponentAdapter() {
        @Override public void componentResized(ComponentEvent e) { position(); }
    };

    Notifications(Editor editor) {
        this.editor = editor;
        bell.setFocusable(false);
        bell.setMargin(new Insets(1, 6, 1, 6));
        bell.setToolTipText("Open notification center");
        bell.addActionListener(e -> show());
        bell.putClientProperty("JButton.buttonType", "toolBarButton");
        card.setName("frameNotification");
        card.setVisible(false);
        timeout.setRepeats(false);
        var text = new JTextArea();
        text.setEditable(false);
        text.setLineWrap(true);
        text.setWrapStyleWord(true);
        text.setRows(4);
        text.setBorder(BorderFactory.createEmptyBorder(6, 6, 6, 6));
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.setCellRenderer((source, value, index, selected, focus) -> {
            var label = new JLabel((value.error ? "Error · " : "Info · ") + value.title
                    + (value.repeats > 1 ? " (" + value.repeats + ")" : ""));
            label.putClientProperty("html.disable", true);
            label.setOpaque(true);
            label.setBackground(selected ? source.getSelectionBackground() : source.getBackground());
            label.setForeground(selected ? source.getSelectionForeground() : source.getForeground());
            label.setBorder(BorderFactory.createEmptyBorder(5, 8, 5, 8));
            return label;
        });
        var run = new JButton("Open action");
        run.setEnabled(false);
        var copy = new JButton("Copy message");
        copy.setEnabled(false);
        copy.addActionListener(e -> copyNotice(list.getSelectedValue(), copy));
        list.addListSelectionListener(e -> {
            var n = list.getSelectedValue();
            text.setText(n == null ? "" : n.text());
            text.setCaretPosition(0);
            run.setEnabled(n != null && n.action != null);
            copy.setEnabled(n != null); copy.setText("Copy message");
            run.setText(n != null && n.actionLabel != null ? n.actionLabel : "Open action");
        });
        run.addActionListener(e -> perform(list.getSelectedValue()));
        var split = new ResponsiveDockSplit(.45, .50);
        split.setLeftComponent(new JScrollPane(list));
        split.setRightComponent(new JScrollPane(text));
        split.setName("notificationsSplit");
        split.setResizeWeight(.45);
        center.add(split);
        var controls = new JPanel(new FlowLayout(FlowLayout.RIGHT, 5, 2));
        controls.add(copy);
        controls.add(run);
        var clear = new JButton("Clear all");
        clear.addActionListener(e -> { history.clear(); model.clear(); unread = 0; updateBell(); dismiss(); });
        controls.add(clear);
        center.add(controls, BorderLayout.SOUTH);
    }

    void register() { editor.actions.register("notifications", "Notifications", this::show); }
    JButton button() { return bell; }
    List<Notice> history() { return List.copyOf(history); }

    void post(String title, String message, boolean error, String label, Runnable action) {
        if (!SwingUtilities.isEventDispatchThread()) {
            String postedTitle = title, postedMessage = message;
            SwingUtilities.invokeLater(() -> post(postedTitle, postedMessage, error, label, action)); return;
        }
        if (closed) return;
        title = Objects.requireNonNullElse(title, "Frame Editor");
        message = Objects.requireNonNullElse(message, "");
        if (message.length() > 16000) message = message.substring(0, 16000) + "…";
        Instant now = Instant.now();
        Notice previous = history.peekFirst();
        int repeats = 1;
        if (previous != null && previous.title.equals(title) && previous.message.equals(message)
                && previous.error == error && previous.time.plusSeconds(5).isAfter(now)) {
            history.removeFirst();
            repeats = previous.repeats + 1;
        } else unread++;
        latest = new Notice(title, message, error, label, action, now, repeats);
        history.addFirst(latest);
        while (history.size() > 100) history.removeLast();
        updateBell();
        if (center.isShowing()) refreshHistory();
        render(latest);
    }

    private void updateBell() { bell.setText(unread == 0 ? "Notifications" : "Notifications (" + unread + ")"); }

    private void render(Notice n) {
        card.removeAll();
        var background = UIManager.getColor("Panel.background");
        var border = UIManager.getColor("Component.borderColor");
        if (background != null) card.setBackground(background);
        if (border == null) border = Color.GRAY;
        card.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(border),
                BorderFactory.createEmptyBorder(10, 12, 10, 12)));
        var heading = new JLabel((n.error ? "Error · " : "Info · ") + n.title);
        heading.putClientProperty("html.disable", true);
        heading.setFont(heading.getFont().deriveFont(Font.BOLD));
        if (n.error && UIManager.getColor("Actions.Red") != null) heading.setForeground(UIManager.getColor("Actions.Red"));
        var close = new JButton("×");
        close.setFocusable(false);
        close.setMargin(new Insets(0, 4, 0, 4));
        close.setToolTipText("Dismiss notification");
        close.addActionListener(e -> dismiss());
        var top = new JPanel(new BorderLayout(5, 0)); top.setOpaque(false);
        top.add(heading); top.add(close, BorderLayout.EAST);
        card.add(top, BorderLayout.NORTH);
        var body = new JTextArea(n.message);
        body.setEditable(false); body.setFocusable(false); body.setOpaque(false);
        body.setLineWrap(true); body.setWrapStyleWord(true); body.setRows(3);
        body.setToolTipText(n.message);
        var scroll = new JScrollPane(body);
        scroll.setBorder(null); scroll.setOpaque(false); scroll.getViewport().setOpaque(false);
        card.add(scroll);
        if (n.error || n.action != null) {
            var bottom = new JPanel(new FlowLayout(FlowLayout.RIGHT, 4, 0)); bottom.setOpaque(false);
            if (n.error) {
                var copy = new JButton("Copy error"); copy.setFocusable(false);
                copy.addActionListener(e -> copyNotice(n, copy)); bottom.add(copy);
            }
            if (n.action != null) {
                var button = new JButton(Objects.requireNonNullElse(n.actionLabel, "Open"));
                button.setFocusable(false); button.addActionListener(e -> { dismiss(); perform(n); });
                bottom.add(button);
            }
            card.add(bottom, BorderLayout.SOUTH);
        }
        if (card.getParent() == null) {
            editor.getLayeredPane().add(card, JLayeredPane.POPUP_LAYER);
            editor.getLayeredPane().addComponentListener(resize);
        }
        position();
        card.setVisible(true); card.revalidate(); card.repaint();
        timeout.setInitialDelay(n.error ? 16000 : 11000); timeout.restart();
    }

    private static void copyNotice(Notice n, JButton button) {
        if (n == null) return;
        try {
            Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new java.awt.datatransfer.StringSelection(n.text()), null);
            button.setText("Copied");
        } catch (IllegalStateException | SecurityException unavailable) { button.setText("Copy unavailable"); }
    }

    private void perform(Notice n) {
        if (n == null || n.action == null) return;
        try { n.action.run(); }
        catch (RuntimeException ex) { editor.notifyUser("Notification action failed", ex.toString(), true); }
    }

    private void position() {
        int w = editor.getLayeredPane().getWidth(), h = editor.getLayeredPane().getHeight();
        int width = Math.min(420, Math.max(180, w - 24));
        int height = Math.min(latest != null && latest.action != null ? 166 : 132, Math.max(75, h - 35));
        card.setBounds(Math.max(0, w - width - 12), Math.max(0, h - height - 32), width, height);
    }
    private void dismiss() { timeout.stop(); card.setVisible(false); }
    private void refreshHistory() {
        model.clear(); history.forEach(model::addElement); if (!model.isEmpty()) list.setSelectedIndex(0);
    }
    private void show() {
        dismiss(); unread = 0; updateBell(); refreshHistory();
        editor.terminals.panel("Notifications", center);
    }
    void close() {
        closed = true; dismiss();
        editor.getLayeredPane().removeComponentListener(resize);
        if (card.getParent() != null) card.getParent().remove(card);
        history.clear(); model.clear();
    }
}
