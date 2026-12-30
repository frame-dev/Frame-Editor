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
import javax.swing.event.*;

/** Small Java debugger built on the JDI implementation supplied with the running JDK. */
final class Debugger {
    private final Editor e;
    private final Map<Breakpoint, Gutter> breakpoints =
            new java.util.concurrent.ConcurrentHashMap<>();
    private final JTextArea output = new JTextArea();
    private final JPanel panel = new JPanel(new BorderLayout());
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

    record Breakpoint(Path file, int line) {}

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
        e.actions.register("stopDebug", "Stop debugger", this::stop);
        var controls = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 3));
        for (String id : java.util.List.of("resume", "step", "stepInto", "stopDebug"))
            controls.add(new JButton(e.actions.get(id)));
        panel.add(controls, BorderLayout.NORTH);
        panel.add(new JScrollPane(output));
        updateControls();
    }

    void detach(DocumentTab d) {
        breakpoints.entrySet().removeIf(entry -> entry.getValue().tab == d);
    }

    private void toggleBreakpoint() {
        var d = e.current();
        if (d == null) return;
        if (d.path == null) {
            e.error(new IOException("Save the file before adding a breakpoint"));
            return;
        }
        var key = new Breakpoint(d.path, d.area.getCaretLineNumber() + 1);
        var old = breakpoints.remove(key);
        if (old != null) {
            old.tab.pane.getGutter().removeTrackingIcon(old.mark);
            e.status.setText("Breakpoint removed at line " + key.line);
            removeBreakpointRequests(key);
            return;
        }
        try {
            d.pane.setIconRowHeaderEnabled(true);
            breakpoints.put(
                    key,
                    new Gutter(
                            d,
                            d.pane.getGutter()
                                    .addLineTrackingIcon(key.line - 1, DOT, "Breakpoint")));
        } catch (javax.swing.text.BadLocationException ex) {
            e.error(ex);
            return;
        }
        e.status.setText("Breakpoint at " + d.path.getFileName() + ":" + key.line);
        installPending(key);
    }

    private void removeBreakpointRequests(Breakpoint point) {
        var current = vm;
        if (current == null) return;
        var manager = current.eventRequestManager();
        for (var request : new ArrayList<>(manager.breakpointRequests()))
            if (point.equals(request.getProperty("source"))) {
                request.disable();
                manager.deleteEventRequest(request);
            }
    }

    private void installPending(Breakpoint point) {
        var current = vm;
        if (current == null || current.eventRequestManager() == null) return;
        for (var type : current.classesByName(mainClass)) installLocations(type);
    }

    void stop() {
        if (worker == null && (debugProcess == null || !debugProcess.isAlive())) return;
        stopping.set(true);
        suspended = null;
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
        addClassPrepare(launched, new Breakpoint(sourceFile, 1));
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
                boolean resume = true;
                for (var event : set) {
                    if (event instanceof VMStartEvent) log("Started");
                    else if (event instanceof ClassPrepareEvent prepared) {
                        installLocations(prepared.referenceType());
                    } else if (event instanceof BreakpointEvent hit) {

                        resume = false;
                        showFrame(hit.thread(), hit.location());
                    } else if (event instanceof StepEvent step) {
                        machine.eventRequestManager().deleteEventRequest(step.request());

                        resume = false;
                        showFrame(step.thread(), step.location());
                    } else if (event instanceof VMDeathEvent
                            || event instanceof VMDisconnectEvent) {
                        log("Debug session ended");
                        return;
                    } else if (event instanceof ExceptionEvent failure) {
                        suspended = failure.thread();
                        resume = false;
                        log("Exception: " + failure.exception().referenceType().name());
                    }
                }
                if (resume) set.resume();
                SwingUtilities.invokeLater(this::updateControls);
            }
        } catch (VMDisconnectedException ignored) {
            if (!stopping.get()) log("Debug session ended");
        }
    }

    private void addClassPrepare(VirtualMachine machine, Breakpoint point) {
        if (!Files.isRegularFile(point.file)) return;
        var manager = machine.eventRequestManager();
        var request = manager.createClassPrepareRequest();
        request.addClassFilter(mainClass + "*");
        request.setSuspendPolicy(EventRequest.SUSPEND_EVENT_THREAD);
        request.enable();
    }

    private void installLocations(ReferenceType type) throws VMDisconnectedException {
        String base = simpleClass(type.name());
        for (var entry : breakpoints.entrySet()) {
            var point = entry.getKey();
            String expected = point.file.getFileName().toString().replaceFirst("\\.java$", "");
            if (!base.equals(expected) || !point.file.equals(sourceFile)) continue;
            if (type.virtualMachine().eventRequestManager().breakpointRequests().stream()
                    .anyMatch(r -> point.equals(r.getProperty("source")))) continue;
            try {
                var locations = type.locationsOfLine(point.line);
                if (!locations.isEmpty()) {
                    var request =
                            vm.eventRequestManager().createBreakpointRequest(locations.getFirst());
                    request.setSuspendPolicy(EventRequest.SUSPEND_EVENT_THREAD);
                    request.putProperty("source", point);
                    request.enable();
                } else log("No executable code at " + point.file.getFileName() + ":" + point.line);
            } catch (AbsentInformationException ex) {
                log("No line information for " + point.file.getFileName());
            }
        }
    }

    private void showFrame(ThreadReference thread, Location location)
            throws IncompatibleThreadStateException {
        var buffer = new StringBuilder();
        buffer.append("Stopped at ")
                .append(location.declaringType().name())
                .append(':')
                .append(location.lineNumber())
                .append('\n');
        StackFrame frame = thread.frame(0);
        try {
            for (LocalVariable variable : frame.visibleVariables()) {
                Value value = frame.getValue(variable);
                buffer.append("  ")
                        .append(variable.name())
                        .append(" = ")
                        .append(value == null ? "null" : value)
                        .append('\n');
            }
        } catch (AbsentInformationException ex) {
            buffer.append("  Local variables are unavailable\n");
        }
        log(buffer.toString());
        SwingUtilities.invokeLater(
                () -> {
                    if (vm != null) suspended = thread;
                });
        if (simpleClass(location.declaringType().name()).equals(command(sourceFile))) {
            int line = location.lineNumber();
            SwingUtilities.invokeLater(() -> e.project.go(sourceFile, line - 1, 0));
        }
    }

    private static String simpleClass(String name) {
        int dot = name.lastIndexOf('.');
        int nested = name.indexOf('$');
        return name.substring(dot + 1, nested < 0 ? name.length() : nested);
    }

    private void resume() {
        var machine = vm;
        if (machine == null) return;
        try {
            suspended = null;
            machine.resume();
            updateControls();
        } catch (VMDisconnectedException ex) {
            stop();
        }
    }

    private void step(int depth) {
        var machine = vm;
        var thread = suspended;
        if (machine == null || thread == null) return;
        try {
            var requests = machine.eventRequestManager();
            for (var old : new ArrayList<>(requests.stepRequests()))
                requests.deleteEventRequest(old);
            var request = requests.createStepRequest(thread, StepRequest.STEP_LINE, depth);
            request.addClassExclusionFilter("java.*");
            request.addClassExclusionFilter("javax.*");
            request.addClassExclusionFilter("jdk.*");
            request.addClassExclusionFilter("sun.*");
            request.enable();
            suspended = null;
            machine.resume();
            updateControls();
        } catch (Exception ex) {
            e.error(ex);
        }
    }

    void updateControls() {
        boolean alive = worker != null && !worker.isDone();
        e.actions.get("resume").setEnabled(alive && suspended != null);
        e.actions.get("step").setEnabled(alive && suspended != null);
        e.actions.get("stepInto").setEnabled(alive && suspended != null);
        e.actions.get("stopDebug").setEnabled((alive && !stopping.get()) || (debugProcess != null && debugProcess.isAlive()));
        boolean java =
                e.current() != null && "text/java".equals(e.current().area.getSyntaxEditingStyle());
        e.actions.get("debug").setEnabled(java && !alive && (debugProcess == null || !debugProcess.isAlive()));
        e.actions.get("breakpoint").setEnabled(java);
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
