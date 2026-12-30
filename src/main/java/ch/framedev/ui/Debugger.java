package ch.framedev.ui;

import ch.framedev.editor.DocumentTab;

import com.sun.jdi.*;
import com.sun.jdi.connect.IllegalConnectorArgumentsException;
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

/** Java debugger built on JDI. The paused view contains immutable snapshots, never live debuggee objects. */
final class Debugger {
    private final Editor e;
    private final Map<Breakpoint, Gutter> breakpoints =
            new java.util.concurrent.ConcurrentHashMap<>();
    private final JTextArea output = new JTextArea();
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
    private final JLabel sessionStatus = new JLabel("Ready to debug");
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

    Debugger(Editor editor) {
        e = editor;
        output.setEditable(false);
        output.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 13));
    }

    void applyTheme(ch.framedev.theme.Theme theme){theme.paintToolPanel(panel);}
    JPanel debugPanel(){return panel;}
    void register() {
        e.actions.register("breakpoint", "Toggle breakpoint", this::toggleBreakpoint);
        e.actions.register("debug", "Debug Java file", this::start);
        e.actions.register("resume", "Resume debugger", this::resume);
        e.actions.register("step", "Step over", () -> step(StepRequest.STEP_OVER));
        e.actions.register("stepInto", "Step into", () -> step(StepRequest.STEP_INTO));
        e.actions.register("stepOut", "Step out", () -> step(StepRequest.STEP_OUT));
        e.actions.register("stopDebug", "Stop debugger", this::stop);
        e.actions.register("clearBreakpoints", "Remove all breakpoints", this::clearBreakpoints);
        var controls = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 3));
        for (String id : java.util.List.of("resume", "step", "stepInto", "stepOut", "stopDebug"))
            controls.add(new JButton(e.actions.get(id)));
        sessionStatus.setBorder(BorderFactory.createEmptyBorder(3, 8, 3, 8));
        controls.add(sessionStatus);
        panel.add(controls, BorderLayout.NORTH);
        stack.setName("Debug call stack");
        points.setName("Debug breakpoints");
        variables.setName("Debug variables");
        stack.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        points.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        variables.setFillsViewportHeight(true);
        stack.addListSelectionListener(ev -> {
            if (ev.getValueIsAdjusting()) return;
            FrameView selected = stack.getSelectedValue();
            variablesModel.setRowCount(0);
            if (selected == null) return;
            for (VariableView value : selected.variables)
                variablesModel.addRow(new Object[] {value.name, value.type, value.value});
            if (selected.path != null && selected.line > 0)
                e.project.go(selected.path, selected.line - 1, 0);
        });
        points.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override public void mouseClicked(java.awt.event.MouseEvent ev) {
                Breakpoint selected = points.getSelectedValue();
                if (ev.getClickCount() == 2 && selected != null)
                    e.project.go(selected.file, selected.line - 1, 0);
            }
        });
        var pointPanel = new JPanel(new BorderLayout(3, 3));
        var pointButtons = new JPanel(new FlowLayout(FlowLayout.LEFT, 3, 0));
        var remove = new JButton("Remove selected");
        remove.addActionListener(ev -> { if (points.getSelectedValue() != null) removePoint(points.getSelectedValue()); });
        pointButtons.add(remove);
        pointButtons.add(new JButton(e.actions.get("clearBreakpoints")));
        pointPanel.add(pointButtons, BorderLayout.NORTH);
        pointPanel.add(new JScrollPane(points));
        var inspections = new JTabbedPane();
        inspections.addTab("Variables", new JScrollPane(variables));
        inspections.addTab("Call stack", new JScrollPane(stack));
        inspections.addTab("Breakpoints", pointPanel);
        var split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, inspections, new JScrollPane(output));
        split.setResizeWeight(0.65);
        split.setDividerLocation(440);
        panel.add(split);
        updateControls();
    }

    void attach(DocumentTab d) {
        if (d.path == null || d.readOnly()) return;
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
        breakpoints.replaceAll((point, gutter) ->
                gutter.tab == d ? new Gutter(null, null) : gutter);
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
    }

    private void clearBreakpoints() { java.util.List.copyOf(breakpoints.keySet()).forEach(this::removePoint); }

    private void removePoint(Breakpoint point) {
        var old = breakpoints.remove(point);
        if (old == null) return;
        if (old.tab != null) old.tab.pane.getGutter().removeTrackingIcon(old.mark);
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
        var key = new Breakpoint(d.path.toAbsolutePath().normalize(), d.area.getCaretLineNumber() + 1);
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
        if (worker == null && (debugProcess == null || !debugProcess.isAlive())) return;
        stopping.set(true);
        suspended = null;
        pausedEvents = null;
        clearInspection("Stopping...");
        var current = vm;
        var process = debugProcess;
        updateControls();
        e.status.setText("Debugger stopping...");
        log("Stop requested.");
        Thread.startVirtualThread(() -> {
            if (current != null) try { current.exit(0); }
            catch (VMDisconnectedException ignored) {}
            if (process != null && process.isAlive()) {
                process.destroy();
                try {
                    if (!process.waitFor(2, java.util.concurrent.TimeUnit.SECONDS)) {
                        process.destroyForcibly();
                        process.waitFor(3, java.util.concurrent.TimeUnit.SECONDS);
                    }
                } catch (InterruptedException ex) { Thread.currentThread().interrupt(); }
            }
            SwingUtilities.invokeLater(() -> {
                if (worker == null) {
                    boolean ended = process == null || !process.isAlive();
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
        if (d.path == null || !"text/java".equals(d.area.getSyntaxEditingStyle())) {
            e.error(new IOException("Open a saved Java source file to debug"));
            return;
        }
        if (d.dirty && !e.save(d, false)) return;
        if (worker != null && !worker.isDone()) return;
        stopping.set(false);
        debugProcess = null;
        output.setText("");
        clearInspection("Launching...");
        e.terminals.panel("Debug", panel);
        var source = d.path.toAbsolutePath().normalize();
        var projectRoot = e.projectDirectory();
        worker =
                new SwingWorker<>() {
                    @Override
                    protected Void doInBackground() throws Exception {
                        Path temp = null;
                        try {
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
                            if (process != null && process.isAlive()) {
                                if (!process.waitFor(2, java.util.concurrent.TimeUnit.SECONDS)) {
                                    process.destroyForcibly();
                                    process.waitFor(3, java.util.concurrent.TimeUnit.SECONDS);
                                }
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
                        for (String chunk : chunks) output.append(chunk);
                        output.setCaretPosition(output.getDocument().getLength());
                    }

                    @Override
                    protected void done() {
                        worker = null;
                        vm = null;
                        suspended = null;
                        pausedEvents = null;
                        clearInspection("Debug session ended");
                        Process process = debugProcess;
                        boolean ended = process == null || !process.isAlive();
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
        debugProcess = launched.process();
        if (stopping.get()) {
            launched.exit(0);
            return;
        }
        var process = launched.process();
        for (var stream : java.util.List.of(process.getInputStream(), process.getErrorStream()))
            Thread.startVirtualThread(
                    () -> {
                        try (var reader =
                                new java.io.InputStreamReader(stream, StandardCharsets.UTF_8)) {
                            char[] chars = new char[2048];
                            int n;
                            while ((n = reader.read(chars)) != -1) {
                                String value = new String(chars, 0, n);
                                SwingUtilities.invokeLater(() -> output.append(value));
                            }
                        } catch (IOException ignored) {
                        }
                    });
        addClassPrepare(launched);
        log("Debugging " + sourceFile.getFileName());
        consumeEvents(launched);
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
        if (sourceFile != null && relative.replace('\\', '/')
                .equals(mainClass.replace('.', '/') + ".java")) return sourceFile;
        for (Path root : sourceRoots) {
            Path candidate = root.resolve(path).normalize();
            if (candidate.startsWith(root) && Files.isRegularFile(candidate)) return candidate;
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
                                point.equals(r.getProperty("source")) && location.equals(r.location()))) continue;
                        var request = manager.createBreakpointRequest(location);
                        request.setSuspendPolicy(EventRequest.SUSPEND_ALL);
                        request.putProperty("source", point);
                        request.enable();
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
        SwingUtilities.invokeLater(() -> {
            if (vm != machine || stopping.get()) return;
            pausedEvents = set;
            suspended = thread;
            stackModel.clear();
            frames.forEach(stackModel::addElement);
            sessionStatus.setText("Paused - " + threadName(thread));
            if (!stackModel.isEmpty()) stack.setSelectedIndex(0);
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
        sessionStatus.setText(text);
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

    void updateControls() {
        boolean alive = worker != null && !worker.isDone();
        for (String action : java.util.List.of("resume", "step", "stepInto", "stepOut"))
            e.actions.get(action).setEnabled(alive && suspended != null && pausedEvents != null);
        e.actions.get("stopDebug").setEnabled((alive && !stopping.get()) || (debugProcess != null && debugProcess.isAlive()));
        boolean java = e.current() != null && !e.current().readOnly()
                && "text/java".equals(e.current().area.getSyntaxEditingStyle());
        e.actions.get("debug").setEnabled(java && !alive && (debugProcess == null || !debugProcess.isAlive()));
        e.actions.get("breakpoint").setEnabled(java);
        e.actions.get("clearBreakpoints").setEnabled(!breakpoints.isEmpty());
    }

    private void log(String text) {
        SwingUtilities.invokeLater(
                () -> {
                    output.append(text + "\n");
                    output.setCaretPosition(output.getDocument().getLength());
                });
    }

    private static String message(Exception ex) {
        for (Throwable value = ex; value != null; value = value.getCause())
            if (value.getMessage() != null && !value.getMessage().isBlank())
                return value.getMessage();
        return ex.toString();
    }
}
