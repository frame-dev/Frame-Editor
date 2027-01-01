package ch.framedev.ui;

import static ch.framedev.config.InterfaceScale.px;

import static com.jediterm.terminal.ui.AwtTransformers.fromAwtColor;

import ch.framedev.config.Platform;
import ch.framedev.config.Runners;
import ch.framedev.theme.Theme;

import com.jediterm.core.util.TermSize;
import com.jediterm.terminal.ProcessTtyConnector;
import com.jediterm.terminal.TerminalColor;
import com.jediterm.terminal.TextStyle;
import com.jediterm.terminal.model.StyleState;
import com.jediterm.terminal.model.TerminalTextBuffer;
import com.jediterm.terminal.ui.JediTermWidget;
import com.jediterm.terminal.ui.TerminalPanel;
import com.jediterm.terminal.ui.settings.DefaultSettingsProvider;
import com.jediterm.terminal.ui.settings.SettingsProvider;
import com.pty4j.PtyProcess;
import com.pty4j.PtyProcessBuilder;
import com.pty4j.WinSize;

import java.awt.*;
import java.awt.event.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.HashMap;
import java.util.List;
import java.util.concurrent.ExecutionException;

import javax.swing.*;

// Runtime-only Swing component; Frame persists data, not the live component graph.
@SuppressWarnings("serial")
final class TerminalDock extends JTabbedPane {
    private final Editor editor;
    final DockManager docks;
    private final java.util.Map<Component, Shell> runs = new java.util.IdentityHashMap<>();
    private final java.util.Map<Component, RunnerEvents> runnerEvents = new java.util.IdentityHashMap<>();
    private final java.util.Set<Component> dependencyRefreshes = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
    private final java.util.Map<Component, java.util.concurrent.atomic.AtomicBoolean> pendingStarts = new java.util.IdentityHashMap<>();
    // A failed stop must retain ownership of any known surviving descendants so it can be retried.
    private final java.util.Map<Component, List<ProcessHandle>> incompleteStops = new java.util.IdentityHashMap<>();
    // One automatic Run/Test/Build console per editor. The + button still opens separate shells.
    private final java.util.Set<Component> automaticTabs =
            java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());

    private Component automaticTab() {
        for (int i = 0; i < getTabCount(); i++) {
            Component tab = getComponentAt(i);
            if (automaticTabs.contains(tab)) return tab;
        }
        return null;
    }

    private static boolean isConsole(Component component) {
        return component instanceof Session || component != null && "frameTerminalPending".equals(component.getName());
    }

    void toggleConsole(Path directory) {
        Component selected = getSelectedComponent();
        if (isConsole(selected) && isShowing()) {
            editor.showTerminal(false);
            return;
        }
        if (!isConsole(selected)) {
            selected = automaticTab();
            if (selected == null) {
                for (int i = 0; i < getTabCount(); i++) if (isConsole(getComponentAt(i))) {
                    selected = getComponentAt(i);
                    break;
                }
            }
        }
        if (selected == null) open(directory);
        else {
            editor.showTerminal(true);
            setSelectedComponent(selected);
            focusShell();
        }
    }
    private final java.util.Set<Component> stopping = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());

    TerminalDock(Editor editor) {
        super(TOP, SCROLL_TAB_LAYOUT);
        this.editor = editor;
        docks = new DockManager(editor,this);
        setMinimumSize(new Dimension(px(0), px(98)));
        putClientProperty("JTabbedPane.tabClosable", true);
        putClientProperty(
                "JTabbedPane.tabCloseCallback",
                (java.util.function.IntConsumer) index -> close(getComponentAt(index)));
        var buttons = Box.createHorizontalBox();
        buttons.add(docks.selector(this));
        buttons.add(Workspace.tool(editor.actions, "stopRun"));
        buttons.add(Workspace.tool(editor.actions, "newTerminal"));
        buttons.add(Workspace.tool(editor.actions, "terminal"));
        putClientProperty("JTabbedPane.trailingComponent", buttons);
        addChangeListener(e -> { focusShell(); updateStop(); });
    }

    boolean automaticRunBusy(){Component tab=automaticTab();return tab!=null&&(!(tab instanceof Session)||runs.containsKey(tab)||stopping.contains(tab));}
    boolean externalDebugActive(){Component tab=automaticTab();int i=tab==null?-1:indexOfComponent(tab);return i>=0&&automaticRunBusy()&&getTitleAt(i).startsWith(ProjectRunners.DEBUG_TITLE);}
    void stopRunner(RunnerEvents observer){for(var entry:List.copyOf(runnerEvents.entrySet()))if(entry.getValue()==observer){setSelectedComponent(entry.getKey());stopSelected();return;}}
    void stopAutomatic(){Component tab=automaticTab();if(tab!=null){setSelectedComponent(tab);stopSelected();}}

    boolean hasActiveRuns() { return automaticRunBusy() || !stopping.isEmpty(); }

    private void updateStop() {
        Component tab = getSelectedComponent();
        Shell shell = runs.get(tab);
        editor.actions.get("stopRun").setEnabled(editor.projectRunners.hasPending()
                || tab != null && !stopping.contains(tab) && (shell != null && (shell.process.isAlive() || incompleteStops.containsKey(tab))
                || automaticTabs.contains(tab) && pendingStarts.containsKey(tab)));
        editor.debugger.updateControls();
    }

    void stopSelected() {
        Component tab = getSelectedComponent();
        Shell shell = runs.get(tab);
        if(shell==null&&tab!=null&&automaticTabs.contains(tab)&&pendingStarts.containsKey(tab)){
            if(stopping.add(tab)){
                pendingStarts.get(tab).set(true);
                RunnerEvents observer=runnerEvents.get(tab);if(observer!=null)observer.stopRequested();
                ((JLabel)tab).setText("Cancelling startup...");
                updateStop();
            }
            return;
        }
        if (shell == null || (!shell.process.isAlive() && !incompleteStops.containsKey(tab)) || !stopping.add(tab)) return;
        int index = indexOfComponent(tab);
        if (index < 0) return;
        String title = getTitleAt(index).replaceFirst(" \\| stop incomplete$", "");
        List<ProcessHandle> previous = incompleteStops.getOrDefault(tab, List.of());
        RunnerEvents observer=runnerEvents.get(tab);if(observer!=null)observer.stopRequested();
        setTitleAt(index, title + " | stopping");
        updateStop();
        Thread.startVirtualThread(() -> {
            boolean stopped = false;
            // Request termination only for the process owned by this terminal and its child processes.
            var descendants = new java.util.LinkedHashSet<ProcessHandle>(previous);
            try { if(shell.process.isAlive())ProcessHandle.of(shell.process.pid()).ifPresent(handle -> descendants.addAll(handle.descendants().toList())); }
            catch (UnsupportedOperationException ignored) {}
            try {
                shell.process.destroy();
                if (!shell.process.waitFor(2, java.util.concurrent.TimeUnit.SECONDS)) shell.process.destroyForcibly();
                for (var child : descendants) if (child.isAlive()) child.destroy();
                for (var child : descendants) if (child.isAlive()) child.destroyForcibly();
                stopped = shell.process.waitFor(3, java.util.concurrent.TimeUnit.SECONDS);
                // Apply a common deadline rather than waiting two seconds per child.
                long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(2);
                for (var child : descendants) if (child.isAlive()) {
                    long remaining = deadline - System.nanoTime();
                    if (remaining <= 0) break;
                    try { child.onExit().get(remaining, java.util.concurrent.TimeUnit.NANOSECONDS); }
                    catch (java.util.concurrent.TimeoutException | ExecutionException ignored) {}
                }
                stopped = stopped && descendants.stream().noneMatch(ProcessHandle::isAlive);
            } catch (InterruptedException ex) { Thread.currentThread().interrupt(); }
            catch (RuntimeException ex) { /* Keep the incomplete status visible. */ }
            boolean confirmed = stopped;
            List<ProcessHandle> remaining = descendants.stream().filter(ProcessHandle::isAlive).toList();
            SwingUtilities.invokeLater(() -> {
                stopping.remove(tab);
                int i = indexOfComponent(tab);
                if (i < 0) return;
                setTitleAt(i, title + (confirmed ? " | stopped (exit " + shell.process.exitValue() + ")" : " | stop incomplete"));
                if (confirmed) {
                    runs.remove(tab);
                    if(dependencyRefreshes.remove(tab))editor.projectStatus("Dependency refresh cancelled.", true);
                    incompleteStops.remove(tab);
                    RunnerEvents events=runnerEvents.remove(tab);if(events!=null)events.exited(shell.process.exitValue());
                    if(!(tab instanceof Session))close(tab);
                } else {
                    incompleteStops.put(tab, remaining);
                    if(dependencyRefreshes.contains(tab))editor.projectStatus("Dependency refresh stop incomplete; retry Stop.", false);
                }
                editor.status.setText(confirmed ? "Run stopped (exit " + shell.process.exitValue() + ")" : "Stop incomplete; retry Stop or check the terminal");
                updateStop();
            });
        });
    }

    void focusShell() {
        SwingUtilities.invokeLater(
                () -> {
                    if (isShowing() && getSelectedComponent() instanceof JediTermWidget shell)
                        shell.requestFocusInWindow();
                });
    }

    void open(Path directory) {
        String shell = (String) editor.config.settings.data().get("shell");
        Path path = directory.toAbsolutePath().normalize();
        String title = path.getFileName() == null ? path.toString() : path.getFileName().toString();
        start(path, title, false, () -> Shell.shellCommand(shell));
    }

    void run(Path file, List<String> runner) {
        start(
                file.getParent(),
                "Run · " + file.getFileName(),
                true,
                () -> Runners.command(runner, file));
    }

    void panel(String title, Component component) { docks.show(title,component); }
    void removeTool(String title) { docks.removeTitle(title); }
    boolean hasToolTabs() { return getTabCount()>0 || docks.hasTools(); }

    void execute(
            Path directory, String title, List<String> args, java.util.Map<String, String> env) {
        execute(directory, title, args, env, (Runnable)null);
    }

    void execute(Path directory, String title, List<String> args, java.util.Map<String, String> env,
                 Runnable onSuccess) {
        start(directory, title, true, () -> Runners.launchCommand(args), env, onSuccess);
    }

    /** Accept ownership of this exact stage until the launcher reads it or exits. */
    void executeRunner(Path directory,String title,Path stage,java.util.Map<String,String> env,RunnerEvents events){
        try{
            start(directory,title,true,()->Runners.launchCommand(RunnerProcess.command(stage)),env,null,events,stage);
        }catch(RuntimeException|LinkageError failure){
            RunnerProcess.discardAsync(stage);
            if(events!=null)events.fail("Runner startup failed");
            editor.notifyUser("Runner startup failed","Cannot prepare the terminal launcher.",true);
        }
    }
    private interface Command {
        List<String> resolve() throws IOException;
    }

    private void start(Path path, String title, boolean run, Command command) {
        start(path, title, run, command, java.util.Map.of());
    }

    private void start(
            Path path,
            String title,
            boolean run,
            Command command,
            java.util.Map<String, String> environment) {
        start(path, title, run, command, environment, null);
    }

    private void start(Path path, String title, boolean run, Command command,
                       java.util.Map<String, String> environment, Runnable onSuccess) {
        start(path,title,run,command,environment,onSuccess,null);
    }
    private void start(Path path,String title,boolean run,Command command,java.util.Map<String,String> environment,Runnable onSuccess,RunnerEvents observer) {
        start(path,title,run,command,environment,onSuccess,observer,null);
    }
    private void start(Path path,String title,boolean run,Command command,java.util.Map<String,String> environment,Runnable onSuccess,RunnerEvents observer,Path stage) {
        var pending =
                new JLabel(run ? "Starting program…" : "Starting shell…", SwingConstants.CENTER);
        pending.setName("frameTerminalPending");
        Component previous = run ? automaticTab() : null;
        if (previous != null && (!(previous instanceof Session) || runs.containsKey(previous)
                || stopping.contains(previous))) {
            setSelectedComponent(previous);
            editor.showTerminal(true);
            RunnerProcess.discardAsync(stage);
            if(observer!=null)observer.fail("Another command is running");
            if (onSuccess != null) editor.projectStatus("Dependency refresh not started: another command is running", true);
            editor.notifyUser("A command is already running",
                    "Stop it or wait for it to finish before starting another Run, Test or Build.", false);
            return;
        }
        if (previous == null) {
            addTab(title, new Glyph(run ? "run" : "terminal", 16), pending, path.toString());
        } else {
            int index = indexOfComponent(previous);
            automaticTabs.remove(previous);
            runnerEvents.remove(previous);
            setComponentAt(index, pending);
            setTitleAt(index, title);
            setIconAt(index, new Glyph("run", 16));
            setToolTipTextAt(index, path.toString());
            ((Session) previous).close();
        }
        var cancelled = new java.util.concurrent.atomic.AtomicBoolean();
        pendingStarts.put(pending,cancelled);
        if (run) automaticTabs.add(pending);
        if(observer!=null)runnerEvents.put(pending,observer);
        if(onSuccess!=null)dependencyRefreshes.add(pending);
        setSelectedComponent(pending);
        editor.showTerminal(true);
        updateStop();

        // Native library extraction and shell startup may block on first use.
        new SwingWorker<Shell, Void>() {
            @Override
            protected Shell doInBackground() throws IOException {
                Shell started = null;
                try{
                    if(cancelled.get())return null;
                    var resolved = command.resolve();
                    if(cancelled.get())return null;
                    started=Shell.start(path, resolved, environment,observer);
                    if(stage!=null){
                        // Ownership follows the actual process, not the Swing tab. The
                        // child may not have read its argument until after PTY startup.
                        Process process=started.process;
                        Thread.startVirtualThread(()->{
                            boolean interrupted=false;
                            try{
                                for(;;)try{process.waitFor();break;}catch(InterruptedException ex){interrupted=true;}
                                RunnerProcess.discard(stage);
                            }finally{if(interrupted)Thread.currentThread().interrupt();}
                        });
                    }
                    return started;
                }finally{
                    if(started==null)RunnerProcess.discard(stage);
                }
            }

            @Override
            protected void done() {
                Shell connector = null;
                try {
                    connector = get();
                    int index = indexOfComponent(pending);
                    if (index < 0 || cancelled.get() || connector == null) {
                        // A cancellation can race native PTY startup. Never close its
                        // connector on Swing or release the pending Run until cleanup.
                        Shell abandoned = connector;
                        if(abandoned==null) {
                            if(observer!=null)observer.cancel();
                            close(pending);
                        } else Thread.startVirtualThread(()->{
                            var result = stopAbandoned(abandoned);
                            SwingUtilities.invokeLater(()->{
                                if(indexOfComponent(pending)<0)return;
                                if(result.confirmed()){
                                    if(observer!=null)observer.cancel();
                                    close(pending);
                                }else{
                                    pendingStarts.remove(pending);
                                    stopping.remove(pending);
                                    incompleteStops.put(pending,result.remaining());
                                    runs.put(pending,abandoned);
                                    pending.setText("Stop incomplete; retry Stop");
                                    if(dependencyRefreshes.contains(pending))editor.projectStatus("Dependency refresh stop incomplete; retry Stop.", false);
                                    editor.status.setText("Stop incomplete; retry Stop or check the terminal");
                                    updateStop();
                                }
                            });
                        });
                        return;
                    }
                    pendingStarts.remove(pending);
                    var session = new Session(editor);
                    if(dependencyRefreshes.remove(pending))dependencyRefreshes.add(session);
                    runnerEvents.remove(pending);if(observer!=null){runnerEvents.put(session,observer);observer.started();}
                    session.setTtyConnector(connector);
                    if (run) {
                        runs.put(session, connector);
                        connector
                                .getProcess()
                                .onExit()
                                .thenAcceptAsync(
                                        process -> {
                                            int tab = indexOfComponent(session);
                                            // Stop owns completion until the whole captured tree has terminated.
                                            if (runs.containsKey(session) && !stopping.contains(session) && !incompleteStops.containsKey(session)) {
                                                dependencyRefreshes.remove(session);
                                                runnerEvents.remove(session);if(observer!=null)observer.exited(process.exitValue());
                                                runs.remove(session);
                                                updateStop();
                                                if (tab >= 0)
                                                    setTitleAt(tab, title + " · exit " + process.exitValue());
                                                if (tab >= 0 && process.exitValue() != 0) {
                                                    editor.notifyUser(title + " failed", "Process exited with code " + process.exitValue() + ". See terminal output.", true, "View output", () -> {
                                                        if (indexOfComponent(session) >= 0) { editor.showTerminal(true); setSelectedComponent(session); }
                                                    });
                                                    if (onSuccess != null) editor.projectStatus("Dependency refresh failed (" + process.exitValue() + ")", true);
                                                } else if (tab >= 0 && onSuccess != null) onSuccess.run();
                                            }
                                        },
                                        SwingUtilities::invokeLater);
                    } else {
                        session.addListener(
                                ignored -> SwingUtilities.invokeLater(() -> close(session)));
                    }
                    setComponentAt(index, session);
                    if (automaticTabs.remove(pending)) automaticTabs.add(session);
                    session.start();
                    updateStop();
                    if (getSelectedComponent() == session) focusShell();
                } catch (InterruptedException
                        | ExecutionException
                        | RuntimeException
                        | LinkageError ex) {
                    if (connector != null) {
                        Shell abandoned=connector;
                        Thread.startVirtualThread(()->stopAbandoned(abandoned));
                    }
                    if(observer!=null){runnerEvents.remove(pending);if(cancelled.get())observer.cancel();else observer.fail(java.util.Objects.toString(ex.getMessage(),"Process startup failed"));}
                    if (indexOfComponent(pending) >= 0) {
                        boolean wasCancelled=cancelled.get();
                        close(pending);
                        if(wasCancelled)return;
                        Throwable cause = ex instanceof ExecutionException ? ex.getCause() : ex;
                        if(onSuccess!=null)editor.projectStatus("Dependency refresh could not start; see error.", true);
                        editor.status.setText((run ? "Cannot run: " : "Cannot start terminal: ") + cause.getMessage());
                        editor.error(
                                new IOException(
                                        (run ? "Cannot run in " : "Cannot start terminal in ")
                                                + path
                                                + "\n"
                                                + cause.getMessage(),
                                        cause));
                    }
                }
            }
        }.execute();
    }

    private record StopResult(boolean confirmed,List<ProcessHandle> remaining){}
    private static StopResult stopAbandoned(Shell shell) {
        // The tab may have closed while startup was in progress. Terminate only this
        // launch and its descendants before closing the streams.
        var children = new java.util.ArrayList<ProcessHandle>();
        try { if(shell.process.isAlive())ProcessHandle.of(shell.process.pid()).ifPresent(handle->children.addAll(handle.descendants().toList())); }
        catch(UnsupportedOperationException ignored){}
        try {
            for(var child:children)if(child.isAlive())child.destroyForcibly();
            if(shell.process.isAlive())shell.process.destroyForcibly();
            shell.process.waitFor(3,java.util.concurrent.TimeUnit.SECONDS);
            long deadline=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(2);
            for(var child:children)if(child.isAlive()){
                long remaining=deadline-System.nanoTime();
                if(remaining<=0)break;
                try{child.onExit().get(remaining,java.util.concurrent.TimeUnit.NANOSECONDS);}
                catch(java.util.concurrent.TimeoutException|ExecutionException ignored){}
            }
        }catch(InterruptedException e){Thread.currentThread().interrupt();}
        catch(RuntimeException ignored){}
        var remaining=children.stream().filter(ProcessHandle::isAlive).toList();
        boolean confirmed=!shell.process.isAlive()&&remaining.isEmpty();
        if(confirmed)try{shell.close();}catch(RuntimeException ignored){}
        return new StopResult(confirmed,remaining);
    }

    void apply(Theme theme) {
        docks.apply(theme);
        for (int i = 0; i < getTabCount(); i++)
            if (getComponentAt(i) instanceof Session session) session.apply(theme);
            else theme.paintToolPanel(getComponentAt(i));
    }

    private void close(Component tab) {
        if (indexOfComponent(tab) < 0) return;
        var starting=pendingStarts.remove(tab);if(starting!=null)starting.set(true);
        if(dependencyRefreshes.remove(tab) && editor.isDisplayable()) editor.projectStatus("Dependency refresh cancelled.", true);
        var remaining=incompleteStops.remove(tab);
        var run = runs.remove(tab);
        if(run!=null && !stopping.contains(tab) && (run.process.isAlive() || remaining!=null))
            Thread.startVirtualThread(()->{
                if(remaining!=null)for(var child:remaining)if(child.isAlive())child.destroyForcibly();
                stopAbandoned(run);
            });
        RunnerEvents observer=runnerEvents.remove(tab);if(observer!=null)observer.cancel();
        automaticTabs.remove(tab);
        stopping.remove(tab);
        docks.forget(tab);
        remove(tab);
        updateStop();
        if (tab instanceof Session session) session.close();
        if (getTabCount() == 0) editor.showTerminal(false);
    }

    void closeAll() {
        docks.clearSides();
        while (getTabCount() > 0) close(getComponentAt(0));
    }

    private static final class Shell extends ProcessTtyConnector {
        private final PtyProcess process;
        private final String command;
        private final RunnerEvents observer;

        static List<String> shellCommand(String program) throws IOException {
            boolean windows = System.getProperty("os.name").startsWith("Windows");
            var env = new HashMap<>(System.getenv());
            String shell = windows ? env.getOrDefault("ComSpec", "cmd.exe") : Platform.shell();
            if (!program.isBlank()) {
                if (!Path.of(program).isAbsolute()
                        || !Files.isRegularFile(Path.of(program))
                        || !Files.isExecutable(Path.of(program)))
                    throw new IOException("Invalid shell executable: " + program);
                shell = program;
            }
            if (!windows) {
                if (shell.isBlank()
                        || !Files.isRegularFile(Path.of(shell))
                        || !Files.isExecutable(Path.of(shell))) shell = "/bin/sh";
            }
            return List.of(shell);
        }

        static Shell start(
                Path directory, List<String> command, java.util.Map<String, String> environment,RunnerEvents observer)
                throws IOException {
            if (!Files.isDirectory(directory)) throw new IOException("Directory no longer exists");
            boolean windows = System.getProperty("os.name").startsWith("Windows");
            var env = new HashMap<>(System.getenv());
            Platform.applyEnvironment(env);
            if (!windows) {
                env.put("TERM", "xterm-256color");
                env.put("COLORTERM", "truecolor");
                env.put("PWD", directory.toString());
            }
            env.putAll(environment);
            var process =
                    new PtyProcessBuilder(command.toArray(String[]::new))
                            .setDirectory(directory.toString())
                            .setEnvironment(env)
                            .setInitialColumns(80)
                            .setInitialRows(12)
                            .setUseWinConPty(windows)
                            .start();
            return new Shell(process, command,observer);
        }

        private Shell(PtyProcess process, List<String> command,RunnerEvents observer) {
            super(process, StandardCharsets.UTF_8, command);
            this.process = process;
            this.command = command.getFirst();
            this.observer=observer;
        }

        @Override public int read(char[] buffer,int offset,int length)throws IOException {
            try{int count=super.read(buffer,offset,length);if(observer!=null){if(count>0)observer.output(buffer,offset,count);else if(count<0)observer.readerEnded();}return count;}
            catch(IOException ex){if(observer!=null)observer.readerEnded();throw ex;}
        }
        @Override
        public String getName() {
            return command;
        }

        @Override
        public void resize(TermSize size) {
            if (process.isAlive())
                process.setWinSize(new WinSize(size.getColumns(), size.getRows()));
        }
    }

    private static final class Settings extends DefaultSettingsProvider {
        final Zoom zoom = new Zoom();
        final Editor editor;
        volatile Theme theme;
        private final TerminalColor foreground =
                new TerminalColor(() -> fromAwtColor(theme.color("foreground")));
        private final TerminalColor background =
                new TerminalColor(() -> fromAwtColor(theme.color("background")));

        Settings(Editor editor) {
            this.editor = editor;
            theme = editor.config.theme;
        }

        int fontSize() {
            return editor.config.settings.number("terminalFontSize", 8, 72);
        }

        @Override
        public Font getTerminalFont() {
            return new Font(Font.MONOSPACED, Font.PLAIN, px(zoom.size(fontSize())));
        }

        // JediTerm initializes its text buffer from this style and the panel from the two colors.
        @Override
        @SuppressWarnings("deprecation") // JediTerm still initializes the buffer through this compatibility hook.
        public TextStyle getDefaultStyle() {
            return new TextStyle(foreground, background);
        }

        @Override
        public TerminalColor getDefaultBackground() {
            return background;
        }

        @Override
        public TerminalColor getDefaultForeground() {
            return foreground;
        }
    }

    private static final class Session extends JediTermWidget {
        Session(Editor editor) {
            super(80, 12, new Settings(editor));
        }

        @Override
        protected TerminalPanel createTerminalPanel(
                SettingsProvider settings, StyleState state, TerminalTextBuffer buffer) {
            return new ShellPanel((Settings) settings, buffer, state);
        }

        @Override
        protected JScrollBar createScrollBar() {
            // JediTerm normally installs BasicScrollBarUI, bypassing the Frame theme.
            // Preserve its search-result markers without replacing the scrollback model.
            return new JScrollBar() {
                @Override public void updateUI() {
                    setUI(new com.formdev.flatlaf.ui.FlatScrollBarUI() {
                        @Override protected void paintTrack(Graphics g, JComponent c, Rectangle bounds) {
                            super.paintTrack(g, c, bounds);
                            var panel = Session.this.getTerminalPanel();
                            var result = panel == null ? null : panel.getFindResult();
                            if (result == null) return;
                            var model = getModel();
                            int span = model.getMaximum() - model.getMinimum();
                            if (span <= 0 || bounds.height <= 0) return;
                            g.setColor(DockStyle.color("Component.accentColor", Color.ORANGE));
                            int height = Math.max(2, bounds.height / span);
                            for (var item : result.getItems()) {
                                int y = Math.clamp(bounds.height * item.getStart().y / span, 0,
                                        Math.max(0, bounds.height - height));
                                g.fillRect(bounds.x, bounds.y + y, bounds.width, height);
                            }
                        }
                    });
                }
            };
        }

        void apply(Theme theme) {
            ((ShellPanel) getTerminalPanel()).apply(theme);
            // Refresh the themed delegate after a palette change, without losing terminal state.
            applyScrollbars(this);
        }

        private static void applyScrollbars(Container parent) {
            for (Component component : parent.getComponents()) {
                if (component instanceof JScrollBar bar) {
                    bar.putClientProperty("JScrollBar.showButtons", false);
                    bar.updateUI();
                } else if (component instanceof Container nested) applyScrollbars(nested);
            }
        }
    }

    private static final class ShellPanel extends TerminalPanel {
        private final Settings settings;

        ShellPanel(Settings settings, TerminalTextBuffer buffer, StyleState style) {
            super(settings, buffer, style);
            this.settings = settings;
        }

        void apply(Theme theme) {
            settings.theme = theme;

            reinitFontAndResize();
            repaint();
        }

        @Override
        protected void processMouseWheelEvent(MouseWheelEvent e) {
            if (!Platform.zoom(e) || !settings.editor.config.settings.flag("zoomWithCtrl"))
                super.processMouseWheelEvent(e);
            else if (settings.zoom.adjust(e, settings.fontSize())) reinitFontAndResize();
        }

        @Override
        public void processKeyEvent(KeyEvent e) {
            if (e.getID() == KeyEvent.KEY_PRESSED) {
                var stroke = KeyStroke.getKeyStrokeForEvent(e);
                var actions = settings.editor.actions;
                if (stroke.equals(actions.get("terminal").getValue(Action.ACCELERATOR_KEY))) {
                    e.consume();
                    settings.editor.showTerminal(false);
                    return;
                }
                if (stroke.equals(actions.get("resetZoom").getValue(Action.ACCELERATOR_KEY))) {
                    e.consume();
                    settings.zoom.reset();
                    reinitFontAndResize();
                    return;
                }
            }
            super.processKeyEvent(e);
        }
    }
}
