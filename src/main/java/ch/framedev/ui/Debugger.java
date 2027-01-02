package ch.framedev.ui;

import static ch.framedev.config.InterfaceScale.px;

import ch.framedev.editor.DocumentTab;
import ch.framedev.theme.Theme;

import com.sun.jdi.*;
import com.sun.jdi.connect.IllegalConnectorArgumentsException;
import com.sun.jdi.connect.TransportTimeoutException;
import com.sun.jdi.event.*;
import com.sun.jdi.request.EventRequest;
import com.sun.jdi.request.StepRequest;

import java.awt.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

import javax.swing.*;
import javax.swing.table.DefaultTableModel;
import javax.swing.table.DefaultTableCellRenderer;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;

/** Java debugger built on JDI. The paused view contains immutable snapshots, never live debuggee objects. */
final class Debugger {
    private final Editor e;
    private final Map<Breakpoint, Gutter> breakpoints =
            new java.util.concurrent.ConcurrentHashMap<>();
    private final Set<Breakpoint> boundBreakpoints=java.util.concurrent.ConcurrentHashMap.newKeySet();
    private final JTextArea output = new JTextArea();
    private final JTextField outputSearch=new JTextField();
    private final BufferedConsole console = new BufferedConsole(output);
    private volatile long outputGeneration;
    private final JPanel panel = new JPanel(new BorderLayout());
    private final DefaultListModel<FrameView> stackModel = new DefaultListModel<>();
    private final JList<FrameView> stack = new JList<>(stackModel);
    private final DefaultListModel<Breakpoint> pointModel = new DefaultListModel<>();
    private final JList<Breakpoint> points = new JList<>(pointModel);
    private final DefaultTableModel variablesModel = new DefaultTableModel(
            new Object[] {"Name", "Type", "Value"}, 0) {
        @Override public boolean isCellEditable(int r, int c) { return false; }
    };
    private final JTable variables = new JTable(variablesModel);
    private final JTextField variableFilter=new JTextField();
    private final JTextField watchExpression=new JTextField();
    private final LinkedHashSet<String> watches=new LinkedHashSet<>();
    private final DefaultTableModel watchModel=new DefaultTableModel(new Object[]{"Expression","Type","Value"},0) {
        @Override public boolean isCellEditable(int row,int column){return false;}
    };
    private final JTable watchTable=new JTable(watchModel);
    private final JTabbedPane variableTabs=new JTabbedPane();
    private final JLabel watchInfo=new JLabel("Read-only snapshot watches; no method calls or arbitrary evaluation.");
    private JButton removeWatch;
    private final JLabel sessionStatus = new JLabel("Ready to debug");
    private final JPanel header = new JPanel(new BorderLayout(5, 0));
    private final JLabel heading = DockStyle.label("DEBUGGER", "debug");
    private final JLabel stackTitle = DockStyle.label("CALL STACK", "structure");
    private final JLabel variablesTitle = DockStyle.label("VARIABLES", "code");
    private final JLabel pointsTitle = DockStyle.label("BREAKPOINTS", null);
    private final JLabel outputTitle = DockStyle.label("DEBUG CONSOLE", "terminal");
    private final JPanel body = new JPanel(new BorderLayout());
    private final JPanel stackPane = new JPanel(new BorderLayout());
    private final JPanel pointsPane = new JPanel(new BorderLayout());
    private final JPanel variablesPane = new JPanel(new BorderLayout());
    private final JPanel outputPane = new JPanel(new BorderLayout());
    private final JScrollPane stackScroll = new JScrollPane(stack);
    private final JScrollPane pointsScroll = new JScrollPane(points);
    private final JScrollPane variablesScroll = new JScrollPane(variables);
    private final JScrollPane outputScroll = new JScrollPane(output);
    private final JTabbedPane compactTabs = new JTabbedPane(JTabbedPane.TOP, JTabbedPane.SCROLL_TAB_LAYOUT);
    private final JTabbedPane navigatorTabs = new JTabbedPane();
    private final JSplitPane inspectorSplit = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT);
    private final JSplitPane mainSplit = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT);
    private final java.util.List<JButton> commands = new ArrayList<>();
    private final java.util.List<String> captions = new ArrayList<>();
    private final JLabel stackEmpty = placeholder("Pause at a breakpoint to inspect the call stack.");
    private final JLabel pointsEmpty = placeholder("Toggle a breakpoint in a Java source file.");
    private final JLabel variablesEmpty = placeholder("Pause execution to inspect variables.");
    private final JPanel stackContent = new JPanel(new CardLayout());
    private final JPanel pointsContent = new JPanel(new CardLayout());
    private final JPanel variablesContent = new JPanel(new CardLayout());
    private JButton removePointButton;
    private Boolean wideLayout;
    private Theme theme;
    private final Map<DocumentTab, GutterClick> gutterClicks = new IdentityHashMap<>();
    private final Object requestLock = new Object();
    private volatile EventSet pausedEvents;
    private java.util.List<Path> sourceRoots = java.util.List.of();
    private Path sourceFile;
    private String classpath;
    private String mainClass;
    private static final Icon DOT =
            new Icon() {
                public int getIconWidth() {
                    return 14;
                }

                public int getIconHeight() {
                    return 14;
                }

                public void paintIcon(Component c, Graphics g, int x, int y) {
                    g.setColor(new Color(0xee5966));
                    g.fillOval(x + 1, y + 1, 12, 12);
                }
            };
    private volatile VirtualMachine vm;
    private volatile Process debugProcess;
    private volatile OwnedProcessTree debugTree;
    private volatile boolean debugStopIncomplete;
    private volatile ThreadReference suspended;
    private final AtomicBoolean stopping = new AtomicBoolean();
    private SwingWorker<Void, String> worker;

    record Breakpoint(Path file, int line) {
        @Override public String toString() { return file.getFileName() + ":" + line; }
    }
    record VariableView(String name, String type, String value) {}
    record FrameView(String method, String source, Path path, int line,
                     java.util.List<VariableView> variables) {
        @Override public String toString() { return method + "  (" + source + ":" + line + ")"; }
    }

    private record Gutter(DocumentTab tab, org.fife.ui.rtextarea.GutterIconInfo mark) {}
    private record GutterClick(org.fife.ui.rtextarea.IconRowHeader header, java.awt.event.MouseListener listener) {}

    Debugger(Editor editor) {
        e = editor;
        output.setEditable(false);
        output.setFont(new Font(Font.MONOSPACED, Font.PLAIN, px(12)));
        output.setMargin(new Insets(px(8), px(10), px(8), px(10)));
        console.reset(outputGeneration, "Run a Java debug session to see its console output.");
        output.setName("Debug console");
        output.getAccessibleContext().setAccessibleName("Debug console output");
        panel.setName("debuggerPanel");
        panel.setMinimumSize(new Dimension(px(0), px(110)));
        panel.setPreferredSize(new Dimension(px(900), px(220)));
    }

    void applyTheme(Theme value) {
        theme = value;
        SwingUtilities.updateComponentTreeUI(panel);
        value.paintToolPanel(panel);
        heading.setForeground(DockStyle.readable(value.color("accent"), value.color("sidebar")));
        header.setBorder(BorderFactory.createCompoundBorder(DockStyle.divider(0, 0, 1, 0),
                BorderFactory.createEmptyBorder(px(4), px(10), px(4), px(7))));
        for (JLabel label : java.util.List.of(stackTitle, variablesTitle, pointsTitle, outputTitle)) {
            label.setForeground(DockStyle.muted(value.color("sidebar")));
            label.setBorder(BorderFactory.createCompoundBorder(DockStyle.divider(0, 0, 1, 0),
                    BorderFactory.createEmptyBorder(px(5), px(9), px(5), px(7))));
        }
        for (JLabel label : java.util.List.of(stackEmpty, pointsEmpty, variablesEmpty))
            label.setForeground(DockStyle.muted(value.color("sidebar")));
        sessionStatus.setForeground(DockStyle.muted(value.color("sidebar")));
        sessionStatus.setFont(sessionStatus.getFont().deriveFont(Font.PLAIN, px(11f)));
        sessionStatus.setBorder(BorderFactory.createCompoundBorder(DockStyle.divider(1, 0, 0, 0),
                BorderFactory.createEmptyBorder(px(4), px(10), px(4), px(8))));
        for (JScrollPane pane : java.util.List.of(stackScroll, pointsScroll, variablesScroll, outputScroll)) {
            pane.setBorder(BorderFactory.createEmptyBorder());
            pane.getViewport().setBackground(value.color("sidebar"));
        }
        output.setFont(new Font(value.yaml().group("font").str("family"), Font.PLAIN, px(12)));
        output.setBackground(value.color("sidebar"));
        output.setForeground(DockStyle.readable(value.color("foreground"), value.color("sidebar")));
        output.setCaretColor(value.color("caret"));
        variables.getTableHeader().setBackground(value.color("sidebar"));
        variables.getTableHeader().setForeground(DockStyle.muted(value.color("sidebar")));
        variables.setGridColor(DockStyle.color("Component.borderColor", value.color("selection")));
        variables.setSelectionForeground(DockStyle.readable(value.color("foreground"), value.color("selection")));
        watchTable.setBackground(value.color("sidebar"));
        watchTable.setForeground(DockStyle.readable(value.color("foreground"),value.color("sidebar")));
        watchTable.setSelectionForeground(DockStyle.readable(value.color("foreground"),value.color("selection")));
        watchTable.setSelectionBackground(value.color("selection"));
        watchTable.getTableHeader().setBackground(value.color("sidebar"));
        watchTable.getTableHeader().setForeground(DockStyle.muted(value.color("sidebar")));
        watchInfo.setForeground(DockStyle.muted(value.color("sidebar")));
        stack.setSelectionForeground(DockStyle.readable(value.color("foreground"), value.color("selection")));
        points.setSelectionForeground(DockStyle.readable(value.color("foreground"), value.color("selection")));
        compactTabs(compactTabs);
        compactTabs(navigatorTabs);
        configureSplit(mainSplit, .69);
        configureSplit(inspectorSplit, .37);
        commands.forEach(DockStyle::tool);
        if (removePointButton != null) DockStyle.tool(removePointButton);
        panel.revalidate();
        panel.repaint();
    }

    JPanel debugPanel(){return panel;}
    String diagnosticState(){
        if(debugStopIncomplete)return "Stop incomplete";
        if(stopping.get())return "Stopping";
        if(pausedEvents!=null||suspended!=null)return "Paused";
        if(vm!=null||debugProcess!=null||e.terminals.externalDebugActive())return "Active session";
        String current=sessionStatus.getText();
        if(current.startsWith("Preparing")||current.startsWith("Launching"))return "Preparing";
        return "No active debug session";
    }
    void register() {
        e.actions.register("breakpoint", "Toggle breakpoint", this::toggleBreakpoint);
        e.actions.register("debug", "Debug current file or project", this::start);
        e.actions.register("resume", "Resume debugger", this::resume);
        e.actions.register("step", "Step over", () -> step(StepRequest.STEP_OVER));
        e.actions.register("stepInto", "Step into", () -> step(StepRequest.STEP_INTO));
        e.actions.register("stepOut", "Step out", () -> step(StepRequest.STEP_OUT));
        e.actions.register("stopDebug", "Stop debugger", this::stop);
        e.actions.register("clearBreakpoints", "Remove all breakpoints", this::clearBreakpoints);
        var controls = new JPanel(new FlowLayout(FlowLayout.RIGHT, 2, 0));
        controls.add(command("resume", "Continue", new Glyph("run", 15)));
        controls.add(command("step", "Step over", new StepIcon(StepRequest.STEP_OVER)));
        controls.add(command("stepInto", "Step into", new StepIcon(StepRequest.STEP_INTO)));
        controls.add(command("stepOut", "Step out", new StepIcon(StepRequest.STEP_OUT)));
        controls.add(command("stopDebug", "Stop", new Glyph("stopDebug", 15)));
        header.setName("debuggerHeader");
        header.add(heading, BorderLayout.WEST);
        header.add(controls, BorderLayout.EAST);
        panel.add(header, BorderLayout.NORTH);

        stack.setName("Debug call stack");
        points.setName("Debug breakpoints");
        variables.setName("Debug variables");
        stack.getAccessibleContext().setAccessibleName("Call stack");
        points.getAccessibleContext().setAccessibleName("Breakpoints");
        variables.getAccessibleContext().setAccessibleName("Frame local variables");
        stack.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        points.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        stack.setFixedCellHeight(px(26));
        points.setFixedCellHeight(px(26));
        stack.setBorder(BorderFactory.createEmptyBorder(px(2), px(3), px(3), px(3)));
        points.setBorder(BorderFactory.createEmptyBorder(px(2), px(3), px(3), px(3)));
        stack.setCellRenderer(new DefaultListCellRenderer() {
            @Override public Component getListCellRendererComponent(JList<?> list, Object value, int index,
                    boolean selected, boolean focus) {
                super.getListCellRendererComponent(list, value, index, selected, focus);
                if (value instanceof FrameView frame) {
                    int dot = frame.method.lastIndexOf('.');
                    int owner = dot <= 0 ? -1 : frame.method.lastIndexOf('.', dot - 1);
                    setText((index==0?"#0  ":"#"+index+"  ")+frame.method.substring(owner + 1) + "   " + frame.source + ":" + frame.line);
                    if(frame.path==null)setText(getText()+" (source unavailable)");
                    setIcon(new Glyph("code", 14));
                    setToolTipText(frame.method + "  (" + (frame.path == null ? frame.source : frame.path) + ":" + frame.line + ")");
                }
                configureListRow(this, list, selected);
                return this;
            }
        });
        points.setCellRenderer(new DefaultListCellRenderer() {
            @Override public Component getListCellRendererComponent(JList<?> list, Object value, int index,
                    boolean selected, boolean focus) {
                super.getListCellRendererComponent(list, value, index, selected, focus);
                if (value instanceof Breakpoint point) {
                    String state=vm==null?"Saved":boundBreakpoints.contains(point)?"Bound":"Pending (no matching executable location yet)";
                    setText(point.toString()+"  |  "+(vm==null?"Saved":boundBreakpoints.contains(point)?"Bound":"Pending"));
                    setIcon(DOT);
                    setToolTipText("Breakpoint: " + point.file + ":" + point.line+" | "+state);
                }
                configureListRow(this, list, selected);
                return this;
            }
        });
        ToolTipManager.sharedInstance().registerComponent(stack);
        ToolTipManager.sharedInstance().registerComponent(points);
        configTable();
        stack.addListSelectionListener(ev -> {
            if (ev.getValueIsAdjusting()) return;
            FrameView selected = stack.getSelectedValue();
            refreshVariables();
            if (selected != null && selected.path != null && selected.line > 0)
                e.project.go(selected.path, selected.line - 1, 0);
        });
        points.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override public void mouseClicked(java.awt.event.MouseEvent ev) {
                if (ev.getClickCount() == 2 && SwingUtilities.isLeftMouseButton(ev)) openPoint();
            }
        });
        points.getInputMap().put(KeyStroke.getKeyStroke("ENTER"), "openBreakpoint");
        points.getActionMap().put("openBreakpoint", new AbstractAction() {
            @Override public void actionPerformed(java.awt.event.ActionEvent event) { openPoint(); }
        });
        points.addListSelectionListener(ev -> {
            if (!ev.getValueIsAdjusting() && removePointButton != null)
                removePointButton.setEnabled(points.getSelectedValue() != null);
        });

        var pointButtons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 2, 0));
        removePointButton = DockStyle.tool("Remove selected breakpoint", "delete", false,
                () -> { if (points.getSelectedValue() != null) removePoint(points.getSelectedValue()); });
        removePointButton.setEnabled(false);
        pointButtons.add(removePointButton);
        var clear = new JButton(e.actions.get("clearBreakpoints"));
        clear.setIcon(new Glyph("delete", 15));
        clear.setText("Clear all");
        clear.setToolTipText("Remove all breakpoints");
        clear.getAccessibleContext().setAccessibleName("Remove all breakpoints");
        DockStyle.tool(clear);
        pointButtons.add(clear);
        var pointsHeader = new JPanel(new BorderLayout());
        pointsHeader.add(pointsTitle, BorderLayout.WEST);
        pointsHeader.add(pointButtons, BorderLayout.EAST);

        cards(stackContent, stackScroll, stackEmpty);
        cards(pointsContent, pointsScroll, pointsEmpty);
        cards(variablesContent, variablesScroll, variablesEmpty);
        stackPane.add(stackTitle, BorderLayout.NORTH);
        stackPane.add(stackContent);
        pointsPane.add(pointsHeader, BorderLayout.NORTH);
        pointsPane.add(pointsContent);
        variablesPane.add(variablesTitle, BorderLayout.NORTH);
        buildVariableTabs();
        variablesPane.add(variableTabs);
        var outputHeader=new JPanel(new BorderLayout(px(4),0));
        outputHeader.add(outputTitle,BorderLayout.WEST);
        outputSearch.setName("debuggerOutputSearch");outputSearch.putClientProperty("JTextField.placeholderText","Find in console");
        outputSearch.getAccessibleContext().setAccessibleName("Search debug console");
        outputSearch.addActionListener(event->findOutput());
        outputHeader.add(outputSearch,BorderLayout.CENTER);
        var outputButtons=new JPanel(new FlowLayout(FlowLayout.RIGHT,px(2),0));
        outputButtons.add(DockStyle.tool("Find next","search",false,this::findOutput));
        outputButtons.add(DockStyle.tool("Follow latest output","arrowDown",false,()->output.setCaretPosition(output.getDocument().getLength())));
        outputHeader.add(outputButtons,BorderLayout.EAST);
        outputPane.add(outputHeader, BorderLayout.NORTH);
        outputPane.add(outputScroll);
        var consoleMenu=new JPopupMenu();
        JMenuItem copy=new JMenuItem("Copy selected output");copy.addActionListener(event->output.copy());
        JMenuItem all=new JMenuItem("Select all");all.addActionListener(event->output.selectAll());
        consoleMenu.add(copy);consoleMenu.add(all);output.setComponentPopupMenu(consoleMenu);
        for (JPanel section : java.util.List.of(stackPane, pointsPane, variablesPane, outputPane))
            section.setMinimumSize(new Dimension(px(100), px(30)));

        compactTabs.setName("debuggerCompactTabs");
        navigatorTabs.setName("debuggerNavigatorTabs");
        mainSplit.setName("debuggerMainSplit");
        inspectorSplit.setName("debuggerInspectorSplit");
        compactTabs(compactTabs);
        compactTabs(navigatorTabs);
        configureSplit(mainSplit, .69);
        configureSplit(inspectorSplit, .37);
        panel.add(body);
        sessionStatus.setName("debuggerSessionStatus");
        sessionStatus.addPropertyChangeListener("text", ev -> sessionStatus.setToolTipText(sessionStatus.getText()));
        panel.add(sessionStatus, BorderLayout.SOUTH);
        panel.addComponentListener(new ComponentAdapter() {
            @Override public void componentResized(ComponentEvent ev) { adaptLayout(panel.getWidth()); }
        });
        adaptLayout(panel.getWidth());
        updateInspectionCards();
        updateControls();
    }

    private static JLabel placeholder(String text) {
        var label = new JLabel(text, SwingConstants.CENTER);
        label.setFont(label.getFont().deriveFont(Font.PLAIN, px(12f)));
        label.setBorder(BorderFactory.createEmptyBorder(px(8), px(8), px(8), px(8)));
        label.setToolTipText(text);
        return label;
    }

    private static void cards(JPanel pane, JScrollPane content, JLabel empty) {
        content.setBorder(BorderFactory.createEmptyBorder());
        pane.add(content, "content");
        pane.add(empty, "empty");
    }

    private void updateInspectionCards() {
        ((CardLayout) stackContent.getLayout()).show(stackContent, stackModel.isEmpty() ? "empty" : "content");
        ((CardLayout) pointsContent.getLayout()).show(pointsContent, pointModel.isEmpty() ? "empty" : "content");
        variablesEmpty.setText(stackModel.isEmpty() ? "Pause execution to inspect variables." :
                variableFilter.getText().isBlank()?"No local variables in this frame.":"No matching variables.");
        ((CardLayout) variablesContent.getLayout()).show(variablesContent,
                variablesModel.getRowCount() == 0 ? "empty" : "content");
    }

    private JButton command(String id, String caption, Icon icon) {
        var button = new JButton(e.actions.get(id));
        button.setIcon(icon);
        button.setName(id);
        button.setToolTipText(caption + (Workspace.shortcut(e.actions.get(id)).isBlank()
                ? "" : " (" + Workspace.shortcut(e.actions.get(id)) + ")"));
        button.getAccessibleContext().setAccessibleName(caption);
        DockStyle.tool(button);
        commands.add(button);
        captions.add(caption);
        return button;
    }

    private record StepIcon(int depth) implements Icon {
        public int getIconWidth() { return 16; }
        public int getIconHeight() { return 16; }
        public void paintIcon(Component c, Graphics graphics, int x, int y) {
            var g = (Graphics2D) graphics.create();
            try {
                g.translate(x, y);
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g.setColor(c.isEnabled() ? c.getForeground() : DockStyle.muted(c.getBackground()));
                g.setStroke(new BasicStroke(1.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                g.drawLine(3, 12, 13, 12);
                if (depth == StepRequest.STEP_OVER) {
                    g.drawArc(2, 2, 11, 11, 0, 180);
                    g.drawLine(13, 7, 10, 4);
                    g.drawLine(13, 7, 15, 4);
                } else if (depth == StepRequest.STEP_INTO) {
                    g.drawLine(8, 1, 8, 10);
                    g.drawLine(4, 6, 8, 10);
                    g.drawLine(12, 6, 8, 10);
                } else {
                    g.drawLine(8, 10, 8, 1);
                    g.drawLine(4, 5, 8, 1);
                    g.drawLine(12, 5, 8, 1);
                }
            } finally { g.dispose(); }
        }
    }

    private static void configureListRow(JLabel label, JList<?> list, boolean selected) {
        label.setBorder(BorderFactory.createEmptyBorder(px(2), px(6), px(2), px(5)));
        label.putClientProperty("html.disable", true);
        Color background = selected ? list.getSelectionBackground() : list.getBackground();
        Color foreground = selected ? list.getSelectionForeground() : list.getForeground();
        label.setForeground(DockStyle.readable(foreground, background));
        label.setBackground(background);
    }

    private void configTable() {
        variables.setFillsViewportHeight(true);
        variables.setRowHeight(px(25));
        variables.setShowVerticalLines(false);
        variables.setShowHorizontalLines(true);
        variables.setIntercellSpacing(new Dimension(px(0), px(1)));
        variables.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        variables.setAutoResizeMode(JTable.AUTO_RESIZE_LAST_COLUMN);
        var columns = variables.getColumnModel();
        columns.getColumn(0).setPreferredWidth(px(104));
        columns.getColumn(0).setMinWidth(px(55));
        columns.getColumn(1).setPreferredWidth(px(100));
        columns.getColumn(1).setMinWidth(px(55));
        columns.getColumn(2).setPreferredWidth(px(155));
        columns.getColumn(2).setMinWidth(px(60));
        variables.getTableHeader().setReorderingAllowed(false);
        variables.getTableHeader().setPreferredSize(new Dimension(px(0), px(24)));
        variables.getTableHeader().getAccessibleContext().setAccessibleName("Variable name, type and value");
        var renderer = new DefaultTableCellRenderer() {
            @Override public Component getTableCellRendererComponent(JTable table, Object value,
                    boolean selected, boolean focus, int row, int column) {
                super.getTableCellRendererComponent(table, value, selected, focus, row, column);
                putClientProperty("html.disable", true);
                setBorder(BorderFactory.createEmptyBorder(px(0), px(7), px(0), px(5)));
                Color background = selected ? table.getSelectionBackground() : table.getBackground();
                Color foreground = selected ? table.getSelectionForeground() : table.getForeground();
                setBackground(background);
                setForeground(DockStyle.readable(foreground, background));
                setFont(column == 2 && theme != null
                        ? new Font(theme.yaml().group("font").str("family"), Font.PLAIN, px(12))
                        : table.getFont());
                setToolTipText("Value: " + Objects.toString(value, ""));
                return this;
            }
        };
        variables.setDefaultRenderer(Object.class, renderer);
        watchTable.setDefaultRenderer(Object.class,renderer);
        watchTable.setRowHeight(px(25));
        watchTable.setFillsViewportHeight(true);
        watchTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        watchTable.getTableHeader().setReorderingAllowed(false);
    }

    private void buildVariableTabs() {
        variableFilter.setName("debuggerVariableFilter");
        variableFilter.putClientProperty("JTextField.placeholderText","Filter variable name or type");
        variableFilter.getAccessibleContext().setAccessibleName("Filter variables in selected stack frame");
        variableFilter.getDocument().addDocumentListener(new javax.swing.event.DocumentListener(){
            public void insertUpdate(javax.swing.event.DocumentEvent e){refreshVariables();}
            public void removeUpdate(javax.swing.event.DocumentEvent e){refreshVariables();}
            public void changedUpdate(javax.swing.event.DocumentEvent e){refreshVariables();}
        });
        var locals=new JPanel(new BorderLayout());
        locals.add(variableFilter,BorderLayout.NORTH);
        locals.add(variablesContent);
        var watchPanel=new JPanel(new BorderLayout());
        watchTable.setName("debuggerWatches");
        watchTable.getAccessibleContext().setAccessibleName("Read-only snapshot watch expressions");
        watchExpression.setName("debuggerWatchExpression");
        watchExpression.putClientProperty("JTextField.placeholderText","Local, field or array item");
        watchExpression.setToolTipText("Exact name from the selected frame's captured variables, e.g. counter or items[0]. No code execution.");
        watchExpression.getAccessibleContext().setAccessibleName("Snapshot watch expression");
        var add=DockStyle.tool("Add watch","add",false,this::addWatch);
        add.setName("debuggerAddWatch");
        watchExpression.addActionListener(event->addWatch());
        removeWatch=DockStyle.tool("Remove watch","delete",false,()->{
            int row=watchTable.getSelectedRow();
            if(row>=0){watches.remove(Objects.toString(watchModel.getValueAt(row,0)));refreshWatches();}
        });
        removeWatch.setEnabled(false);
        watchTable.getSelectionModel().addListSelectionListener(event->removeWatch.setEnabled(watchTable.getSelectedRow()>=0));
        var entry=new JPanel(new BorderLayout(px(3),0));
        var controls=new JPanel(new FlowLayout(FlowLayout.RIGHT,px(2),0));
        controls.add(add);controls.add(removeWatch);
        entry.add(watchExpression);entry.add(controls,BorderLayout.EAST);
        watchPanel.add(entry,BorderLayout.NORTH);
        watchPanel.add(new JScrollPane(watchTable));
        watchInfo.setToolTipText(watchInfo.getText());
        watchPanel.add(watchInfo,BorderLayout.SOUTH);
        var menu=new JPopupMenu();
        JMenuItem watch=new JMenuItem("Watch selected variable");
        watch.addActionListener(event->{
            int row=variables.getSelectedRow();
            if(row>=0){watchExpression.setText(Objects.toString(variablesModel.getValueAt(row,0)));addWatch();variableTabs.setSelectedIndex(1);}
        });
        menu.add(watch);
        variables.setComponentPopupMenu(menu);
        variableTabs.setName("debuggerVariableTabs");
        compactTabs(variableTabs);
        variableTabs.addTab("Locals",locals);
        variableTabs.addTab("Watches",watchPanel);
        refreshWatches();
    }

    private void addWatch(){
        String expression=watchExpression.getText().strip();
        if(expression.isEmpty())return;
        // Only look up paths that can exist in the immutable paused snapshot.
        // Never execute debuggee expressions or invoke methods to obtain a value.
        if(expression.length()>200||!expression.matches("[\\p{javaJavaIdentifierStart}][\\p{javaJavaIdentifierPart}]*(?:(?:\\.[\\p{javaJavaIdentifierStart}][\\p{javaJavaIdentifierPart}]*)|(?:\\[\\d+\\]))*")){
            watchInfo.setText("Unsupported expression: use a captured local, field or array item.");
            return;
        }
        if(watches.size()>=100&&!watches.contains(expression)){watchInfo.setText("Watch limit reached (100).");return;}
        watches.add(expression);
        watchExpression.setText("");
        watchInfo.setText("Read-only snapshot watches; no method calls or arbitrary evaluation.");
        refreshWatches();
    }

    private void refreshVariables() {
        variablesModel.setRowCount(0);
        FrameView selected=stack.getSelectedValue();
        String filter=variableFilter.getText().strip().toLowerCase(Locale.ROOT);
        if(selected!=null)for(VariableView value:selected.variables)
            if(filter.isEmpty()||(value.name+" "+value.type).toLowerCase(Locale.ROOT).contains(filter))
                variablesModel.addRow(new Object[]{value.name,value.type,value.value});
        refreshWatches();
        updateInspectionCards();
    }

    static VariableView capturedWatch(FrameView frame,String expression){
        if(frame==null)return new VariableView(expression,"","Not paused");
        return frame.variables.stream().filter(v->v.name.equals(expression)).findFirst()
                .orElse(new VariableView(expression,"","Not captured in this frame"));
    }

    private void refreshWatches(){
        watchModel.setRowCount(0);
        FrameView frame=stack.getSelectedValue();
        for(String name:watches){
            VariableView value=capturedWatch(frame,name);
            watchModel.addRow(new Object[]{name,value.type,value.value});
        }
    }

    private void findOutput(){
        String needle=outputSearch.getText(),text=output.getText();
        if(needle.isEmpty())return;
        int selected=output.getSelectionEnd(),found=-1;
        for(int pass=0;pass<2&&found<0;pass++){
            int start=pass==0?Math.min(selected,text.length()):0;
            for(int i=start;i<=text.length()-needle.length();i++)
                if(text.regionMatches(true,i,needle,0,needle.length())){found=i;break;}
        }
        if(found>=0){output.requestFocusInWindow();output.select(found,found+needle.length());}
        else Toolkit.getDefaultToolkit().beep();
    }

    private void openPoint() {
        Breakpoint selected = points.getSelectedValue();
        if (selected != null) e.project.go(selected.file, selected.line - 1, 0);
    }

    private static void compactTabs(JTabbedPane tabs) {
        tabs.setTabLayoutPolicy(JTabbedPane.SCROLL_TAB_LAYOUT);
        tabs.putClientProperty("JTabbedPane.tabHeight", 26);
        tabs.putClientProperty("JTabbedPane.minimumTabWidth", 54);
        tabs.putClientProperty("JTabbedPane.tabInsets", new Insets(px(3), px(8), px(3), px(8)));
        tabs.putClientProperty("JTabbedPane.tabAreaInsets", new Insets(px(0), px(2), px(0), px(2)));
        tabs.setBorder(BorderFactory.createEmptyBorder());
    }

    private static void configureSplit(JSplitPane split, double weight) {
        split.setBorder(BorderFactory.createEmptyBorder());
        split.setDividerSize(px(4));
        split.setResizeWeight(weight);
        split.setContinuousLayout(true);
        split.setMinimumSize(new Dimension(px(0), px(30)));
    }

    // All views and models are reused across width changes. Narrow docks need
    // tabs, whereas a wide dock has space to see the call stack, variables and
    // console together.
    private void adaptLayout(int width) {
        boolean wide = !ResponsiveDockSplit.sidebar(panel) && (width >= 950 || Boolean.TRUE.equals(wideLayout) && width >= 900);
        boolean showCaptions = width >= 680;
        heading.setVisible(width == 0 || width >= 300);
        for (int i = 0; i < commands.size(); i++)
            commands.get(i).setText(showCaptions ? captions.get(i) : "");
        if (wideLayout != null && wideLayout == wide) {
            header.revalidate();
            return;
        }
        wideLayout = wide;
        body.removeAll();
        compactTabs.removeAll();
        navigatorTabs.removeAll();
        mainSplit.setLeftComponent(null);
        mainSplit.setRightComponent(null);
        inspectorSplit.setLeftComponent(null);
        inspectorSplit.setRightComponent(null);
        if (wide) {
            navigatorTabs.addTab("Call stack", stackPane);
            navigatorTabs.addTab("Breakpoints", pointsPane);
            inspectorSplit.setLeftComponent(navigatorTabs);
            inspectorSplit.setRightComponent(variablesPane);
            mainSplit.setLeftComponent(inspectorSplit);
            mainSplit.setRightComponent(outputPane);
            body.add(mainSplit);
            SwingUtilities.invokeLater(() -> {
                if (Boolean.TRUE.equals(wideLayout) && mainSplit.getWidth() > 0) {
                    mainSplit.setDividerLocation(.69);
                    inspectorSplit.setDividerLocation(.37);
                }
            });
        } else {
            compactTabs.addTab("Variables", variablesPane);
            compactTabs.addTab("Call stack", stackPane);
            compactTabs.addTab("Breakpoints", pointsPane);
            compactTabs.addTab("Console", outputPane);
            body.add(compactTabs);
            if (sessionStatus.getText().startsWith("Preparing") || sessionStatus.getText().startsWith("Launching")
                    || sessionStatus.getText().startsWith("Running") || sessionStatus.getText().endsWith("ended"))
                revealConsole();
        }
        if (theme != null) applyTheme(theme);
        body.revalidate();
        body.repaint();
    }

    private void revealConsole() {
        if (Boolean.FALSE.equals(wideLayout) && compactTabs.indexOfComponent(outputPane) >= 0)
            compactTabs.setSelectedComponent(outputPane);
    }

    void attach(DocumentTab d) {
        if (d.path == null || d.readOnly() || !"text/java".equals(d.area.getSyntaxEditingStyle())) {
            detachClick(d);
            return;
        }
        attachGutterClick(d);
        Path path = d.path.toAbsolutePath().normalize();
        for (var entry : breakpoints.entrySet()) {
            Breakpoint point = entry.getKey();
            if (point.file.equals(path) && entry.getValue().tab == null) {
                try { breakpoints.put(point, marker(d, point)); }
                catch (javax.swing.text.BadLocationException ignored) {}
            }
        }
    }

    void detach(DocumentTab d) {
        if (vm == null) reconcilePoints(d);
        detachClick(d);
        breakpoints.replaceAll((point, gutter) ->
                gutter.tab == d ? new Gutter(null, null) : gutter);
    }

    private void attachGutterClick(DocumentTab d) {
        d.pane.setIconRowHeaderEnabled(true);
        var header = Arrays.stream(d.pane.getGutter().getComponents())
                .filter(org.fife.ui.rtextarea.IconRowHeader.class::isInstance)
                .map(org.fife.ui.rtextarea.IconRowHeader.class::cast).findFirst().orElse(null);
        if (header == null) return;
        var existing = gutterClicks.get(d);
        if (existing != null && existing.header == header) return;
        detachClick(d);
        var listener = new java.awt.event.MouseAdapter() {
            @Override public void mousePressed(java.awt.event.MouseEvent event) {
                if (!SwingUtilities.isLeftMouseButton(event) || event.getClickCount() != 1) return;
                try {
                    Point position = SwingUtilities.convertPoint(header, event.getPoint(), d.area);
                    position.x = d.area.getInsets().left + 1;
                    int offset = d.area.viewToModel2D(position);
                    if (offset < 0) return;
                    int line = d.area.getLineOfOffset(offset);
                    // Ignore clicks below actual text rather than toggling the final line.
                    int first = d.area.getLineStartOffset(line);
                    int last = Math.max(first, Math.min(d.area.getDocument().getLength(),
                            d.area.getLineEndOffset(line) - 1));
                    var top = d.area.modelToView2D(first);
                    var bottom = d.area.modelToView2D(last);
                    if (top == null || bottom == null || position.y < top.getY()
                            || position.y >= bottom.getY() + bottom.getHeight()) return;
                    toggleBreakpoint(d, line + 1);
                    event.consume();
                } catch (javax.swing.text.BadLocationException ex) { e.error(ex); }
            }
        };
        header.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        header.setToolTipText("Click to toggle breakpoint");
        header.addMouseListener(listener);
        gutterClicks.put(d, new GutterClick(header, listener));
    }

    private void detachClick(DocumentTab d) {
        var click = gutterClicks.remove(d);
        if (click != null) {
            click.header.removeMouseListener(click.listener);
            click.header.setCursor(Cursor.getDefaultCursor());
            click.header.setToolTipText(null);
        }
    }

    // Tracking icons move with inserted/deleted lines. Reconcile their source
    // coordinates before a new compile (do not rebase a running VM's bytecode).
    private void reconcilePoints(DocumentTab d) {
        if (d.path == null) return;
        record Move(Breakpoint oldPoint, Breakpoint newPoint, Gutter gutter) {}
        var moves = new ArrayList<Move>();
        for (var entry : java.util.List.copyOf(breakpoints.entrySet())) {
            var point = entry.getKey();
            var gutter = entry.getValue();
            if (gutter.tab != d || gutter.mark == null) continue;
            try {
                var next = new Breakpoint(d.path.toAbsolutePath().normalize(),
                        d.area.getLineOfOffset(gutter.mark.getMarkedOffset()) + 1);
                if (!point.equals(next)) moves.add(new Move(point, next, gutter));
            } catch (javax.swing.text.BadLocationException ignored) {}
        }
        // Remove the old coordinates first so two adjacent points can both shift.
        moves.forEach(move -> breakpoints.remove(move.oldPoint, move.gutter));
        for (Move move : moves)
            if (breakpoints.putIfAbsent(move.newPoint, move.gutter) != null)
                d.pane.getGutter().removeTrackingIcon(move.gutter.mark);
        if (!moves.isEmpty()) refreshPoints();
    }

    private static Gutter marker(DocumentTab tab, Breakpoint point) throws javax.swing.text.BadLocationException {
        tab.pane.setIconRowHeaderEnabled(true);
        return new Gutter(tab, tab.pane.getGutter()
                .addLineTrackingIcon(point.line - 1, DOT, "Breakpoint"));
    }

    private void refreshPoints() {
        pointModel.clear();
        breakpoints.keySet().stream().sorted(Comparator.comparing((Breakpoint b) -> b.file.toString())
                .thenComparingInt(Breakpoint::line)).forEach(pointModel::addElement);
        e.actions.get("clearBreakpoints").setEnabled(!breakpoints.isEmpty());
        updateInspectionCards();
    }

    private void clearBreakpoints() { java.util.List.copyOf(breakpoints.keySet()).forEach(this::removePoint); }

    private void removePoint(Breakpoint point) {
        var old = breakpoints.remove(point);
        if (old == null) return;
        if (old.tab != null) old.tab.pane.getGutter().removeTrackingIcon(old.mark);
        boundBreakpoints.remove(point);
        removeBreakpointRequests(point);
        refreshPoints();
        e.status.setText("Breakpoint removed at line " + point.line);
    }

    private void toggleBreakpoint() {
        var d = e.current();
        if (d == null || d.readOnly()) return;
        if (d.path == null) {
            e.error(new IOException("Save the file before adding a breakpoint"));
            return;
        }
        toggleBreakpoint(d, d.area.getCaretLineNumber() + 1);
    }

    private void toggleBreakpoint(DocumentTab d, int oneBasedLine) {
        if (d.path == null || d.readOnly() || !"text/java".equals(d.area.getSyntaxEditingStyle())) return;
        if (vm == null) reconcilePoints(d);
        var key = new Breakpoint(d.path.toAbsolutePath().normalize(), oneBasedLine);
        if (breakpoints.containsKey(key)) {
            removePoint(key);
            return;
        }
        try { breakpoints.put(key, marker(d, key)); }
        catch (javax.swing.text.BadLocationException ex) {
            e.error(ex);
            return;
        }
        refreshPoints();
        e.status.setText("Breakpoint at " + d.path.getFileName() + ":" + key.line);
        installPending();
    }

    private void removeBreakpointRequests(Breakpoint point) {
        var current = vm;
        if (current == null) return;
        synchronized (requestLock) {
            try {
                var manager = current.eventRequestManager();
                for (var request : new ArrayList<>(manager.breakpointRequests()))
                    if (point.equals(request.getProperty("source"))) manager.deleteEventRequest(request);
            } catch (VMDisconnectedException ignored) {}
        }
    }

    private void installPending() {
        var current = vm;
        if (current == null) return;
        Thread.startVirtualThread(() -> {
            try {
                for (var type : current.allClasses())
                    if (vm == current && type.isPrepared()) installLocations(type);
            } catch (VMDisconnectedException ignored) {}
        });
    }

    void stop() {
        if(worker==null && e.projectRunners.stopDebug())return;
        if (worker == null && !debugProcessesAlive()) return;
        stopping.set(true);
        suspended = null;
        pausedEvents = null;
        clearInspection("Stopping...");
        var current = vm;
        var process = debugProcess;
        var tree=debugTree;
        updateControls();
        e.status.setText("Debugger stopping...");
        log("Stop requested.");
        Thread.startVirtualThread(() -> {
            // Stop exact owned process handles first. A disconnected/unresponsive JDI
            // transport cannot prevent the bounded process cleanup.
            if(tree!=null){if(!tree.stop().complete())debugStopIncomplete=true;}
            else if(process!=null&&process.isAlive()){
                try(var temporary=new OwnedProcessTree(process)){if(!temporary.stop().complete())debugStopIncomplete=true;}
            }else if(current!=null)try{current.exit(0);}catch(VMDisconnectedException ignored){}
            SwingUtilities.invokeLater(() -> {
                if (worker == null) {
                    boolean ended = !debugProcessesAlive()&&!debugStopIncomplete;
                    e.status.setText(ended ? "Debugger stopped" : "Debugger stop incomplete");
                    log(ended ? "Debugger stopped." : "Debugger still running.");
                    updateControls();
                }
            });
        });
    }

    private void start() {
        var d = e.current();
        if (d == null) return;
        if (!"text/java".equals(d.area.getSyntaxEditingStyle()) && e.projectRunners.start(ch.framedev.extensions.ProjectRunner.Mode.DEBUG,d))return;
        if (d.path == null || !"text/java".equals(d.area.getSyntaxEditingStyle())) {
            e.error(new IOException("Open a saved Java source file to debug"));
            return;
        }
        if (worker != null && !worker.isDone() || debugProcessesAlive()) return;
        if (d.dirty && !e.save(d, false)) return;
        var source = d.path.toAbsolutePath().normalize();
        var projectRoot = e.projectDirectory();
        var project = ManagedJavaRun.detect(source);
        boolean gradle = project != null && !project.maven();
        String chosenMain = null;
        if (project != null) {
            if (project.maven() && project.gradle()) {
                Object tool = JOptionPane.showInputDialog(e, "Choose build system", "Debug Java project",
                        JOptionPane.QUESTION_MESSAGE, null, new String[] {"Maven", "Gradle"}, "Maven");
                if (tool == null) return;
                gradle = tool.equals("Gradle");
            }
            chosenMain = ProjectTools.suggestedMain(source, d.area.getText());
            if (chosenMain.isBlank()) {
                chosenMain = JOptionPane.showInputDialog(e,
                        "Enter the application's fully qualified Java main class. Run JUnit tests using the Test Explorer.",
                        "");
                if (chosenMain == null) return;
                chosenMain = chosenMain.strip();
            }
            if (!ManagedJavaRun.validMain(chosenMain)) {
                e.error(new IOException("Enter a fully qualified Java main class."));
                return;
            }
            Path owner = gradle ? ManagedJavaRun.gradleRoot(project.module())
                    : ManagedJavaRun.mavenWrapperRoot(project.module());
            for (var document : java.util.List.copyOf(e.documents.values()))
                if (document.path != null && document.path.startsWith(owner)
                        && document.dirty && !e.save(document, false)) return;
        }
        final boolean useGradle = gradle;
        final String projectMain = chosenMain;
        e.documents.values().forEach(this::reconcilePoints);
        stopping.set(false);
        debugProcess = null;
        debugTree=null;
        debugStopIncomplete=false;
        long runEpoch = ++outputGeneration;
        console.reset(runEpoch, "");
        clearInspection(project == null ? "Launching..."
                : "Preparing " + (useGradle ? "Gradle" : "Maven") + " project...");
        revealConsole();
        e.terminals.panel("Debug", panel);
        worker =
                new SwingWorker<>() {
                    @Override
                    protected Void doInBackground() throws Exception {
                        Path temp = null;
                        try {
                            if (project != null) {
                                publish("Building and resolving " + (useGradle ? "Gradle" : "Maven") + " project...\n");
                                var plan = ManagedJavaRun.prepare(source, projectMain, useGradle,
                                        line -> publish(line + "\n"), stopping::get);
                                sourceFile = source;
                                mainClass = plan.mainClass();
                                classpath = plan.classpath();
                                var roots = new LinkedHashSet<Path>(plan.sourceRoots());
                                roots.addAll(sourceRoots(plan.directory(), source));
                                for (Breakpoint point : breakpoints.keySet())
                                    if (Files.isRegularFile(point.file) && point.file.startsWith(project.toolRoot()))
                                        roots.addAll(sourceRoots(project.toolRoot(), point.file));
                                sourceRoots = java.util.List.copyOf(roots);
                                if (!stopping.get()) launchManaged(plan);
                                return null;
                            }
                            temp = Files.createTempDirectory("frame-debug-");
                            sourceRoots = sourceRoots(projectRoot, source);
                            classpath = JavaProjects.classpath(projectRoot, source);
                            var compiler = javax.tools.ToolProvider.getSystemJavaCompiler();
                            if (compiler == null)
                                throw new IOException("Use a full JDK to debug Java");
                            var diagnostics = new java.io.ByteArrayOutputStream();
                            int code =
                                    compiler.run(
                                            null,
                                            diagnostics,
                                            diagnostics,
                                            "-g",
                                            "-proc:none",
                                            "-classpath",
                                            classpath,
                                            "-sourcepath",
                                            String.join(java.io.File.pathSeparator, sourceRoots.stream().map(Path::toString).toList()),
                                            "-d",
                                            temp.toString(),
                                            source.toString());
                            if (code != 0) {
                                publish(diagnostics.toString(StandardCharsets.UTF_8));
                                return null;
                            }
                            sourceFile = source;
                            try (var classes = Files.walk(temp)) {
                                var file =
                                        classes.filter(
                                                        p ->
                                                                p.getFileName()
                                                                        .toString()
                                                                        .equals(
                                                                                command(source)
                                                                                        + ".class"))
                                                .findFirst()
                                                .orElseThrow(
                                                        () ->
                                                                new IOException(
                                                                        "Name the file after the"
                                                                                + " main class"));
                                mainClass =
                                        temp.relativize(file)
                                                .toString()
                                                .replace(java.io.File.separatorChar, '.')
                                                .replaceFirst("[.]class$", "");
                            }
                            if (!stopping.get()) launch(temp);
                        } catch (Exception ex) {
                            if (!stopping.get()) publish("Debugger: " + message(ex) + "\n");
                        } finally {
                            if (vm != null)
                                try {
                                    vm.exit(0);
                                } catch (VMDisconnectedException ignored) {
                                }
                            Process process = debugProcess;
                            var tree=debugTree;
                            if(tree!=null){
                                if(process!=null&&process.isAlive()||stopping.get()&&tree.hasLiveProcesses())
                                    if(!tree.stop().complete())debugStopIncomplete=true;
                                tree.close();
                            }
                            if (temp != null && (process == null || !process.isAlive()))
                                try (var paths = Files.walk(temp)) {
                                    for (var p : paths.sorted(Comparator.reverseOrder()).toList())
                                        Files.deleteIfExists(p);
                                }
                        }
                        return null;
                    }

                    @Override
                    protected void process(java.util.List<String> chunks) {
                        console.append(runEpoch, String.join("", chunks));
                    }

                    @Override
                    protected void done() {
                        worker = null;
                        vm = null;
                        suspended = null;
                        pausedEvents = null;
                        boundBreakpoints.clear();
                        points.repaint();
                        clearInspection("Debug session ended");
                        revealConsole();
                        Process process = debugProcess;
                        boolean ended = !debugProcessesAlive()&&!debugStopIncomplete;
                        if (stopping.get()) {
                            e.status.setText(ended ? "Debugger stopped" : "Debugger stop incomplete");
                            log(ended ? "Debugger stopped." : "Debugger still running.");
                        } else if (process != null && ended) {
                            e.status.setText("Debug exited (" + process.exitValue() + ")");
                        }
                        Debugger.this.updateControls();
                    }
                };
        worker.execute();
        updateControls();
    }

    private void launch(Path source) throws Exception {
        var bootstrap = Bootstrap.virtualMachineManager();
        var connector =
                bootstrap.launchingConnectors().stream()
                        .filter(c -> "com.sun.jdi.CommandLineLaunch".equals(c.name()))
                        .findFirst()
                        .orElseThrow(
                                () -> new IOException("The JDK launch connector is unavailable"));
        var arguments = connector.defaultArguments();
        setArgument(arguments, "main", mainClass);
        setArgument(
                arguments,
                "options",
                "-cp \"" + source + java.io.File.pathSeparator + classpath + "\"");
        VirtualMachine launched;
        try {
            launched = connector.launch(arguments);
        } catch (IllegalConnectorArgumentsException ex) {
            throw new IOException(ex.getMessage(), ex);
        }
        vm = launched;
        Process launchedProcess=launched.process();
        debugTree=new OwnedProcessTree(launchedProcess);
        debugProcess = launchedProcess;
        if (stopping.get()) {
            launched.exit(0);
            return;
        }
        streamOutput(debugProcess);
        addClassPrepare(launched);
        log("Debugging " + sourceFile.getFileName());
        consumeEvents(launched);
    }

    /** Build-tool preparation has already resolved actual dependency jars and class output.
     * Use a loopback-only JDI listener so the exact selected Java executable and
     * module working directory are preserved without a shell or a fixed port. */
    private void launchManaged(ManagedJavaRun.Launch plan) throws Exception {
        var connector = Bootstrap.virtualMachineManager().listeningConnectors().stream()
                .filter(c -> "com.sun.jdi.SocketListen".equals(c.name())).findFirst()
                .orElseThrow(() -> new IOException("The JDK socket listening connector is unavailable"));
        var arguments = connector.defaultArguments();
        setArgument(arguments, "localAddress", "127.0.0.1");
        setArgument(arguments, "port", "0");
        setArgument(arguments, "timeout", "1000");
        String bound = connector.startListening(arguments);
        VirtualMachine launched = null;
        try {
            int colon = bound.lastIndexOf(':');
            int port = Integer.parseInt(colon < 0 ? bound : bound.substring(colon + 1));
            if (port < 1 || port > 65535) throw new IOException("Invalid local JDI listener port");
            var command = new ArrayList<>(plan.command());
            command.add(1, "-agentlib:jdwp=transport=dt_socket,server=n,suspend=y,address=127.0.0.1:" + port);
            if (stopping.get()) return;
            var process = new ProcessBuilder(command).directory(plan.directory().toFile()).start();
            debugTree=new OwnedProcessTree(process);
            debugProcess = process;
            streamOutput(process);
            // Listener timeouts let Stop work even when a JVM exits before connecting.
            long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(30);
            while (!stopping.get() && process.isAlive() && System.nanoTime() < deadline) {
                try {
                    launched = connector.accept(arguments);
                    break;
                } catch (TransportTimeoutException ignored) {}
            }
            if (stopping.get()) {
                if (launched != null) launched.exit(0);
                return;
            }
            if (launched == null)
                throw new IOException(process.isAlive() ? "Timed out waiting for the project JVM to connect"
                        : "The project JVM exited before debugging could start (exit " + process.exitValue() + ")");
        } finally {
            try { connector.stopListening(arguments); }
            catch (IOException ex) { if (launched == null && !stopping.get()) throw ex; }
        }
        vm = launched;
        if (stopping.get()) {
            launched.exit(0);
            return;
        }
        addClassPrepare(launched);
        log("Debugging " + plan.mainClass() + " using the project's resolved runtime classpath");
        consumeEvents(launched);
    }

    private void streamOutput(Process process) {
        long epoch = outputGeneration;
        for (var stream : java.util.List.of(process.getInputStream(), process.getErrorStream()))
            Thread.startVirtualThread(() -> {
                try (var reader = new java.io.InputStreamReader(stream, StandardCharsets.UTF_8)) {
                    char[] chars = new char[2048];
                    int n;
                    while ((n = reader.read(chars)) != -1) {
                        String value = new String(chars, 0, n);
                        console.append(epoch, value);
                    }
                } catch (IOException ignored) {}
            });
    }

    private static String command(Path source) {
        String name = source.getFileName().toString();
        return name.substring(0, name.length() - 5);
    }

    private static void setArgument(
            Map<String, com.sun.jdi.connect.Connector.Argument> args, String name, String value)
            throws IOException {
        var arg = args.get(name);
        if (arg == null) throw new IOException("Missing JDI argument: " + name);
        arg.setValue(value);
    }

    private void consumeEvents(VirtualMachine machine)
            throws InterruptedException, IncompatibleThreadStateException {
        try {
            while (!stopping.get() && vm == machine) {
                var set = machine.eventQueue().remove();
                ThreadReference hitThread = null;
                Location hitLocation = null;
                for (var event : set) {
                    if (event instanceof VMStartEvent) {
                        log("Started");
                        SwingUtilities.invokeLater(() -> sessionStatus.setText("Running"));
                    } else if (event instanceof ClassPrepareEvent prepared) {
                        installLocations(prepared.referenceType());
                    } else if (event instanceof BreakpointEvent hit) {
                        hitThread = hit.thread();
                        hitLocation = hit.location();
                    } else if (event instanceof StepEvent step) {
                        machine.eventRequestManager().deleteEventRequest(step.request());
                        if (hitThread == null) {
                            hitThread = step.thread();
                            hitLocation = step.location();
                        }
                    } else if (event instanceof VMDeathEvent || event instanceof VMDisconnectEvent) {
                        log("Debug session ended");
                        return;
                    }
                }
                if (hitThread == null || stopping.get()) set.resume();
                else {
                    var manager = machine.eventRequestManager();
                    for (var request : new ArrayList<>(manager.stepRequests()))
                        manager.deleteEventRequest(request);
                    showFrame(machine, set, hitThread, hitLocation);
                }
                SwingUtilities.invokeLater(this::updateControls);
            }
        } catch (VMDisconnectedException ignored) {
            if (!stopping.get()) log("Debug session ended");
        }
    }

    private void addClassPrepare(VirtualMachine machine) {
        var request = machine.eventRequestManager().createClassPrepareRequest();
        for (String excluded : java.util.List.of("java.*", "javax.*", "jdk.*", "sun.*", "com.sun.*"))
            request.addClassExclusionFilter(excluded);
        request.setSuspendPolicy(EventRequest.SUSPEND_EVENT_THREAD);
        request.enable();
    }

    static java.util.List<Path> sourceRoots(Path root, Path source) throws IOException {
        var roots = new LinkedHashSet<Path>();
        var match = java.util.regex.Pattern.compile("(?m)^\\s*package\\s+([\\w.]+)\\s*;")
                .matcher(Files.readString(source));
        Path inferred = source.getParent();
        if (match.find()) {
            Path packagePath = Path.of(match.group(1).replace('.', java.io.File.separatorChar));
            if (inferred.endsWith(packagePath))
                for (int i = 0; i < packagePath.getNameCount(); i++) inferred = inferred.getParent();
        }
        roots.add(inferred);
        if (source.startsWith(root)) {
            for (String folder : java.util.List.of("src/main/java", "src/test/java", "src", "."))
                if (Files.isDirectory(root.resolve(folder))) roots.add(root.resolve(folder).normalize());
        }
        return java.util.List.copyOf(roots);
    }

    private Path sourceFor(String relative) {
        Path path;
        try { path = Path.of(relative.replace('\\', '/')); }
        catch (InvalidPathException ignored) { return null; }
        if (path.isAbsolute() || path.normalize().startsWith("..")) return null;
        // The actual entry source can have an unconventional path (single-file Java).
        if (sourceFile != null && sourceFile.getFileName().equals(path.getFileName())
                && relative.replace('\\', '/').equals(mainClass.replace('.', '/') + ".java")) return sourceFile;
        for (Path root : sourceRoots) {
            Path candidate = root.resolve(path).normalize();
            if (candidate.startsWith(root) && Files.isRegularFile(candidate))
                try { return candidate.toRealPath(); } catch (IOException ignored) { return candidate; }
        }
        return null;
    }

    private void installLocations(ReferenceType type) {
        if (!type.isPrepared() || breakpoints.isEmpty()) return;
        java.util.Set<Path> sources = new HashSet<>();
        try {
            for (String path : type.sourcePaths(null)) {
                Path file = sourceFor(path);
                if (file != null) sources.add(file);
            }
        } catch (AbsentInformationException ignored) { return; }
        synchronized (requestLock) {
            var manager = type.virtualMachine().eventRequestManager();
            for (Breakpoint point : breakpoints.keySet()) {
                if (!sources.contains(point.file)) continue;
                try {
                    for (Location location : type.locationsOfLine(point.line)) {
                        if (manager.breakpointRequests().stream().anyMatch(r ->
                                point.equals(r.getProperty("source")) && location.equals(r.location()))) {
                            if(boundBreakpoints.add(point))SwingUtilities.invokeLater(points::repaint);
                            continue;
                        }
                        var request = manager.createBreakpointRequest(location);
                        request.setSuspendPolicy(EventRequest.SUSPEND_ALL);
                        request.putProperty("source", point);
                        request.enable();
                        if(boundBreakpoints.add(point))SwingUtilities.invokeLater(points::repaint);
                    }
                } catch (AbsentInformationException ignored) {
                    log("No line information for " + point.file.getFileName());
                }
            }
        }
    }

    private FrameView snapshot(StackFrame frame) {
        Location location = frame.location();
        String source;
        Path file = null;
        try {
            source = location.sourceName();
            file = sourceFor(location.sourcePath());
        } catch (AbsentInformationException ignored) { source = "Unknown source"; }
        var rows = new ArrayList<VariableView>();
        try {
            var locals = frame.visibleVariables();
            for (LocalVariable variable : locals.stream().limit(100).toList())
                describe(rows, variable.name(), variable.typeName(), frame.getValue(variable));
        } catch (AbsentInformationException ignored) {
            rows.add(new VariableView("Local variables", "", "Debug information unavailable"));
        }
        ObjectReference receiver = frame.thisObject();
        if (receiver != null) describe(rows, "this", receiver.referenceType().name(), receiver);
        return new FrameView(location.declaringType().name() + "." + location.method().name(),
                source, file, location.lineNumber(), java.util.List.copyOf(rows));
    }

    private static void describe(java.util.List<VariableView> rows, String name, String type, Value value) {
        rows.add(new VariableView(name, type, display(value)));
        if (value instanceof ArrayReference array) {
            int size = Math.min(10, array.length());
            for (int i = 0; i < size; i++)
                rows.add(new VariableView(name + "[" + i + "]", ((ArrayType) array.referenceType()).componentTypeName(), display(array.getValue(i))));
        } else if (value instanceof ObjectReference reference && !(value instanceof StringReference)) {
            var fields = reference.referenceType().allFields().stream().filter(f -> !f.isStatic()).limit(12).toList();
            try {
                var values = reference.getValues(fields);
                for (Field field : fields)
                    rows.add(new VariableView(name + "." + field.name(), field.typeName(), display(values.get(field))));
            } catch (ObjectCollectedException ignored) {}
        }
    }

    private static String display(Value value) {
        if (value == null) return "null";
        if (value instanceof StringReference string) {
            String text = string.value();
            return "\"" + (text.length() > 250 ? text.substring(0, 250) + "..." : text) + "\"";
        }
        if (value instanceof ArrayReference array) return array.referenceType().name() + " (" + array.length() + " elements)";
        if (value instanceof ObjectReference object) return object.referenceType().name() + " @" + object.uniqueID();
        return value.toString();
    }

    private void showFrame(VirtualMachine machine, EventSet set, ThreadReference thread, Location location)
            throws IncompatibleThreadStateException {
        var frames = new ArrayList<FrameView>();
        for (StackFrame frame : thread.frames(0, Math.min(40, thread.frameCount()))) frames.add(snapshot(frame));
        log("Stopped at " + location.declaringType().name() + ":" + location.lineNumber());
        String pausedThreadName=threadName(thread);
        SwingUtilities.invokeLater(() -> {
            if (vm != machine || stopping.get()) return;
            pausedEvents = set;
            suspended = thread;
            stackModel.clear();
            frames.forEach(stackModel::addElement);
            sessionStatus.setText("Paused - " + pausedThreadName);
            if (!stackModel.isEmpty()) stack.setSelectedIndex(0);
            if (Boolean.FALSE.equals(wideLayout) && compactTabs.getSelectedComponent() == outputPane)
                compactTabs.setSelectedComponent(variablesPane);
            updateInspectionCards();
            updateControls();
        });
    }

    private static String threadName(ThreadReference thread) {
        try { return thread.name(); }
        catch (VMDisconnectedException ignored) { return "Thread"; }
    }

    private void clearInspection(String text) {
        stackModel.clear();
        variablesModel.setRowCount(0);
        refreshWatches();
        sessionStatus.setText(text);
        updateInspectionCards();
    }

    private void resume() {
        var events = pausedEvents;
        if (events == null || vm == null) return;
        try {
            pausedEvents = null;
            suspended = null;
            clearInspection("Running");
            events.resume();
            updateControls();
        } catch (VMDisconnectedException ex) {
            stop();
        }
    }

    private void step(int depth) {
        var machine = vm;
        var thread = suspended;
        if (machine == null || thread == null || pausedEvents == null) return;
        try {
            var requests = machine.eventRequestManager();
            for (var old : new ArrayList<>(requests.stepRequests()))
                requests.deleteEventRequest(old);
            var request = requests.createStepRequest(thread, StepRequest.STEP_LINE, depth);
            for (String excluded : java.util.List.of("java.*", "javax.*", "jdk.*", "sun.*"))
                request.addClassExclusionFilter(excluded);
            request.addCountFilter(1);
            request.setSuspendPolicy(EventRequest.SUSPEND_ALL);
            request.enable();
            resume();
        } catch (Exception ex) {
            e.error(ex);
        }
    }

    private boolean debugProcessesAlive(){
        var tree=debugTree;
        return tree!=null?tree.hasLiveProcesses():debugProcess!=null&&debugProcess.isAlive();
    }

    void updateControls() {
        boolean alive = worker != null && !worker.isDone();
        for (String action : java.util.List.of("resume", "step", "stepInto", "stepOut"))
            e.actions.get(action).setEnabled(alive && suspended != null && pausedEvents != null);
        e.actions.get("stopDebug").setEnabled(e.projectRunners.debugActive() || (alive && !stopping.get()) || debugProcessesAlive());
        boolean java = e.current() != null && !e.current().readOnly()
                && "text/java".equals(e.current().area.getSyntaxEditingStyle());
        e.actions.get("debug").setEnabled((java || e.projectRunners.supports(ch.framedev.extensions.ProjectRunner.Mode.DEBUG,e.current())) && !e.projectRunners.debugActive() && !alive && !debugProcessesAlive());
        e.actions.get("breakpoint").setEnabled(java);
        e.actions.get("clearBreakpoints").setEnabled(!breakpoints.isEmpty());
    }

    private void log(String text) { console.append(outputGeneration, text + "\n"); }

    private static String message(Exception ex) {
        for (Throwable value = ex; value != null; value = value.getCause())
            if (value.getMessage() != null && !value.getMessage().isBlank())
                return value.getMessage();
        return ex.toString();
    }
}
