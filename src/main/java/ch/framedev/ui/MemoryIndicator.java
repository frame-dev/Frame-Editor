package ch.framedev.ui;

import static ch.framedev.config.InterfaceScale.px;

import ch.framedev.config.MemorySettings;
import javax.swing.*;
import java.awt.*;
import java.awt.event.HierarchyEvent;
import java.awt.event.WindowStateListener;
import java.io.IOException;

/** Compact, non-invasive Frame JVM heap meter. Sampling does not induce garbage collection. */
// Runtime-only Swing component; Frame persists data, not the live component graph.
@SuppressWarnings("serial")
final class MemoryIndicator extends JButton {
    private final Timer timer = new Timer(1500, e -> sample());
    private Frame frame;
    private final WindowStateListener stateListener = event -> updateSampling();

    MemoryIndicator(Editor editor) {
        setName("frameMemoryIndicator");
        putClientProperty("JButton.buttonType", "toolBarButton");
        setMargin(new Insets(px(0), px(6), px(0), px(6)));
        setFont(new Font(Font.SANS_SERIF, Font.PLAIN, px(12)));
        getAccessibleContext().setAccessibleName("Frame Editor heap and memory settings");
        addActionListener(e -> showSettings(editor));
        addHierarchyListener(event -> {
            if ((event.getChangeFlags() & (HierarchyEvent.SHOWING_CHANGED
                    | HierarchyEvent.PARENT_CHANGED | HierarchyEvent.DISPLAYABILITY_CHANGED)) != 0) {
                bindFrame();
                updateSampling();
            }
        });
        refresh();
    }

    private void bindFrame() {
        Window window = isDisplayable() ? SwingUtilities.getWindowAncestor(this) : null;
        Frame next = window instanceof Frame ancestor ? ancestor : null;
        if (frame == next) return;
        if (frame != null) frame.removeWindowStateListener(stateListener);
        frame = next;
        if (frame != null) frame.addWindowStateListener(stateListener);
    }

    private boolean samplingVisible() {
        return isShowing() && (frame == null || (frame.getExtendedState() & Frame.ICONIFIED) == 0);
    }

    private void sample() {
        if (samplingVisible()) refresh();
        else timer.stop();
    }

    private void updateSampling() {
        if (!samplingVisible()) timer.stop();
        else if (!timer.isRunning()) {
            refresh(); // The first visible value is current, not the last hidden sample.
            timer.start();
        }
    }

    @Override public void addNotify() {
        super.addNotify();
        bindFrame();
        updateSampling();
    }

    @Override public void removeNotify() {
        timer.stop();
        if (frame != null) frame.removeWindowStateListener(stateListener);
        frame = null;
        super.removeNotify();
    }

    void refresh() {
        var usage = MemorySettings.usage();
        String warning = System.getProperty(MemorySettings.WARNING_PROPERTY);
        setText("Heap " + usage.usedMib() + "/" + usage.maxMib() + " MiB"
                + (warning == null ? "" : " (!)"));
        setToolTipText("Frame Editor JVM heap: " + usage.usedMib() + " MiB used, "
                + usage.committedMib() + " MiB committed, " + usage.maxMib()
                + " MiB maximum. Excludes separate language servers and other processes."
                + (warning == null ? "" : " Startup warning: " + warning)
                + " Click to change the maximum for next startup.");
    }

    static void showSettings(Editor editor) { showSettings(editor, editor); }

    static void showSettings(Editor editor, Window owner) {
        var usage = MemorySettings.usage();
        int allowed = MemorySettings.maximumAllowedMib();
        var dialog = new JDialog(owner, "Memory settings", Dialog.ModalityType.APPLICATION_MODAL);
        var content = new JPanel(new BorderLayout(10, 10));
        content.setBorder(BorderFactory.createEmptyBorder(px(16), px(18), px(14), px(18)));
        var panel = new JPanel();
        panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
        panel.add(Workspace.label("Frame Editor memory", 20, Font.BOLD));
        panel.add(Box.createVerticalStrut(px(8)));
        panel.add(new JLabel("Current JVM heap (MiB): " + usage.usedMib() + " used / "
                + usage.committedMib() + " committed / " + usage.maxMib() + " maximum"));
        panel.add(Box.createVerticalStrut(px(12)));

        int configured = 0;
        String problem = System.getProperty(MemorySettings.WARNING_PROPERTY);
        try { configured = MemorySettings.configuredHeap().orElse(0); }
        catch (IOException ex) { problem = ex.getMessage(); }
        var automatic = new JCheckBox("Automatic (JVM default)", configured == 0);
        var maximum = new JSpinner(new SpinnerNumberModel(
                Math.max(MemorySettings.MIN_MIB, Math.min(Math.max(allowed, MemorySettings.MIN_MIB),
                        configured == 0 ? 2048 : configured)),
                MemorySettings.MIN_MIB, Math.max(MemorySettings.MIN_MIB, allowed), 128));
        maximum.setName("frameMaximumHeapMib");
        maximum.getAccessibleContext().setAccessibleName("Maximum heap in MiB");
        maximum.setEnabled(!automatic.isSelected() && allowed >= MemorySettings.MIN_MIB);
        automatic.addActionListener(e -> maximum.setEnabled(!automatic.isSelected()
                && allowed >= MemorySettings.MIN_MIB));
        var controls = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        controls.add(automatic);
        controls.add(maximum);
        controls.add(new JLabel("MiB"));
        controls.setAlignmentX(Component.LEFT_ALIGNMENT);
        panel.add(controls);
        panel.add(Box.createVerticalStrut(px(8)));
        var details = new JTextArea("""
                This limit is saved for the next executable JAR or native desktop startup.
                It changes the maximum Java heap, not total process memory. Language servers,
                build tools and other external processes are excluded. Use Automatic to restore
                the JVM default. An explicit startup -Xmx takes precedence.
                """);
        details.setOpaque(false);
        details.setEditable(false);
        details.setLineWrap(true);
        details.setWrapStyleWord(true);
        details.setFont(UIManager.getFont("Label.font"));
        details.setRows(5);
        details.setColumns(48);
        details.setAlignmentX(Component.LEFT_ALIGNMENT);
        panel.add(details);

        if (problem != null) {
            var warning = new JTextArea(problem, 3, 44);
            warning.setEditable(false);
            warning.setLineWrap(true);
            warning.setWrapStyleWord(true);
            var warningPane = new JScrollPane(warning);
            warningPane.setAlignmentX(Component.LEFT_ALIGNMENT);
            panel.add(warningPane);
        }
        var status = new JLabel(problem == null
                ? (MemorySettings.explicitHeap()
                        ? "This launch has an explicit JVM limit. New preference applies next normal launch."
                        : "Custom maximum allowed: " + allowed + " MiB.")
                : "Startup preference could not be applied. See tooltip for details.");
        status.setToolTipText(problem == null ? status.getText() : problem);
        status.setForeground(UIManager.getColor("Frame.muted"));
        var buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        var save = new JButton("Save for next startup");
        var cancel = new JButton("Cancel");
        cancel.addActionListener(e -> dialog.dispose());
        save.addActionListener(e -> {
            try {
                if (!automatic.isSelected()) maximum.commitEdit();
                MemorySettings.saveHeap(automatic.isSelected() ? 0 : (Integer) maximum.getValue());
                editor.status.setText("Memory preference saved. Restart Frame Editor to apply.");
                dialog.dispose();
            } catch (Exception ex) {
                status.setText(ex.getMessage());
                status.setToolTipText(ex.getMessage());
            }
        });
        buttons.add(cancel);
        buttons.add(save);
        var footer = new JPanel(new BorderLayout(0, 4));
        footer.add(status, BorderLayout.CENTER);
        footer.add(buttons, BorderLayout.SOUTH);
        content.add(panel);
        content.add(footer, BorderLayout.SOUTH);
        editor.config.theme.paintToolPanel(content);
        dialog.setContentPane(content);
        dialog.getRootPane().setDefaultButton(save);
        dialog.pack();
        dialog.setMinimumSize(new Dimension(px(430), px(300)));
        dialog.setLocationRelativeTo(owner);
        dialog.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        dialog.setVisible(true);
    }
}
