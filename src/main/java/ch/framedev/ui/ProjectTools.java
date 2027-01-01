package ch.framedev.ui;

import static ch.framedev.config.InterfaceScale.px;

import ch.framedev.config.Yaml;
import ch.framedev.config.Platform;

import com.google.gson.Gson;

import java.awt.*;
import java.awt.event.*;
import java.io.*;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.function.*;

import javax.swing.*;
import javax.swing.event.*;

final class ProjectTools {
    private final Editor e;
    private final CommandPalette palette;
    private final Deque<Path> quickRecent=new ArrayDeque<>();

    ProjectTools(Editor editor) {
        e = editor;
        palette = new CommandPalette(editor);
    }

    void register() {
        new JavaProjects(e).register();
        var a = e.actions;
        a.register("palette", "Command palette…", palette::show);
        a.register("quickOpen", "Go to file…", () -> picker(true));
        a.register("searchProject", "Find in project…", this::search);
        a.register("git", "Git changes…", () -> new Git(e).show());
        a.register("runConfig", "Run configurations…", this::configurations);
        a.register("build", "Maven / Gradle tasks…", this::build);
        a.register("refreshDependencies", "Refresh Maven / Gradle dependencies", this::refreshDependencies);
        a.register("forceRefreshDependencies", "Force Refresh Dependencies", () -> refreshDependencies(true));
        a.register("cleanWorkspace", "Clean Workspace & Reindex", e::cleanWorkspace);
        a.register("runProject", "Run Project", this::runProject);
        a.register("servers", "Language server manager…", () -> ServerManager.show(e));
    }

    static JButton button(String label, Runnable action) {
        var b = new JButton(label);
        b.addActionListener(event -> action.run());
        return b;
    }

    static <T> void background(Editor e, Callable<T> task, Consumer<T> done) {
        Thread.startVirtualThread(
                () -> {
                    try {
                        var value = task.call();
                        SwingUtilities.invokeLater(
                                () -> {
                                    if (e.isDisplayable()) done.accept(value);
                                });
                    } catch (Exception ex) {
                        SwingUtilities.invokeLater(
                                () -> {
                                    if (e.isDisplayable()) e.error(ex);
                                });
                    }
                });
    }

    record Item(String label, Runnable action) {
        public String toString() {
            return label;
        }
    }

    static JList<Item> list() {
        var list = new JList<Item>();
        list.setFixedCellHeight(px(28));
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.setCellRenderer(
                new DefaultListCellRenderer() {
                    public Component getListCellRendererComponent(
                            JList<?> list, Object v, int i, boolean selected, boolean focus) {
                        putClientProperty("html.disable", true);
                        super.getListCellRendererComponent(list, v, i, selected, focus);
                        setBorder(BorderFactory.createEmptyBorder(px(2), px(10), px(2), px(10)));
                        return this;
                    }
                });
        list.addMouseListener(
                new MouseAdapter() {
                    public void mouseClicked(MouseEvent a) {
                        if (a.getClickCount() == 2) activate(list);
                    }
                });
        list.getInputMap().put(KeyStroke.getKeyStroke("ENTER"), "choose");
        list.getActionMap()
                .put(
                        "choose",
                        new AbstractAction() {
                            public void actionPerformed(ActionEvent a) {
                                activate(list);
                            }
                        });
        return list;
    }

    static void activate(JList<Item> list) {
        var item = list.getSelectedValue();
        if (item != null) item.action.run();
    }

    static void results(Editor e, String title, List<Item> items) {
        var list = list();
        list.setListData(
                items.isEmpty()
                        ? new Item[] {new Item("No results", () -> {})}
                        : items.toArray(Item[]::new));
        list.setSelectedIndex(0);
        e.terminals.panel(title, new JScrollPane(list));
    }

    void picker(boolean files) {
        var dialog=new JDialog(e,files?"Search everywhere":"Command palette",true);
        dialog.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        var panel=new JPanel(new BorderLayout(0,8));panel.setBorder(BorderFactory.createEmptyBorder(px(12),px(12),px(12),px(12)));
        var field=new JTextField();field.setName("quick-open-query");
        field.putClientProperty("JTextField.placeholderText",files?"Files, commands; > actions, file: files only":"Search commands");
        field.getAccessibleContext().setAccessibleName("Search files and commands");
        var list=list();list.setName("quick-open-results");
        var information=new JLabel(files?"Indexing project files...":"Search commands");information.setName("quick-open-status");
        Path root=e.selectedProjectDirectory();
        // Recent and active tabs are scoped to the selected project. No global path history is sent or saved.
        var recentPaths=new LinkedHashSet<Path>();
        var current=e.current();if(current!=null&&current.path!=null&&(root==null||current.path.startsWith(root)))recentPaths.add(current.path);
        for(var path:quickRecent)if(root!=null&&path.startsWith(root))recentPaths.add(path);
        for(var tab:e.documents.values())if(tab.path!=null&&(root==null||tab.path.startsWith(root)))recentPaths.add(tab.path);
        var recentFiles=List.copyOf(recentPaths);
        var indexed=new java.util.concurrent.atomic.AtomicReference<List<QuickOpen.FileChoice>>(files?recentFiles.stream().map(path->QuickOpen.FileChoice.create(root,path)).toList():List.of());
        var indexStatus=new java.util.concurrent.atomic.AtomicReference<String>(files?(root==null?"Open tabs only; open a project to search files":"Indexing project files..."):"");
        var closed=new java.util.concurrent.atomic.AtomicBoolean();
        var epoch=new java.util.concurrent.atomic.AtomicLong();
        var task=new java.util.concurrent.atomic.AtomicReference<Thread>();
        Runnable filter=()->{
            String q=field.getText();
            long sequence=epoch.incrementAndGet();
            var old=task.getAndSet(null);if(old!=null)old.interrupt();
            list.setListData(new Item[0]); // Enter never accepts stale results.
            var snapshot=indexed.get();
            var commands=palette.commands().stream().filter(c->!c.id().equals("quickOpen")&&!c.id().equals("everywhere")).toList();
            var recentCommands=palette.recent();
            var worker=Thread.startVirtualThread(()->{
                var matches=QuickOpen.top(snapshot,commands,files?q:">"+q,recentFiles,recentCommands,300,
                        ()->closed.get()||Thread.currentThread().isInterrupted()||epoch.get()!=sequence);
                SwingUtilities.invokeLater(()->{
                    if(closed.get()||epoch.get()!=sequence||!dialog.isDisplayable())return;
                    list.setListData(matches.stream().map(match->new Item(match.label(),()->{
                        if(closed.get()||epoch.get()!=sequence||!Objects.equals(root,e.selectedProjectDirectory()))return;
                        if(match.file()!=null){
                            Path selected=match.file().path();
                            if((root!=null&&!selected.startsWith(root))||!Files.isRegularFile(selected,LinkOption.NOFOLLOW_LINKS)){information.setText("File moved or removed; search again.");return;}
                            quickRecent.remove(selected);quickRecent.addFirst(selected);while(quickRecent.size()>30)quickRecent.removeLast();
                            dialog.dispose();e.open(selected);
                        }else if(palette.invoke(match.command()))dialog.dispose();
                        else information.setText("Command unavailable; search again.");
                    })).toArray(Item[]::new));
                    if(!matches.isEmpty())list.setSelectedIndex(0);
                    information.setText((matches.isEmpty()?"No matches":matches.size()+(matches.size()==300?" top matches":" matches"))+
                            (indexStatus.get().isEmpty()?"":" | "+indexStatus.get()));
                });
            });task.set(worker);
        };
        var debounce=new javax.swing.Timer(70,a->filter.run());debounce.setRepeats(false);
        dialog.addWindowListener(new WindowAdapter(){
            @Override public void windowClosed(WindowEvent event){closed.set(true);epoch.incrementAndGet();debounce.stop();var worker=task.getAndSet(null);if(worker!=null)worker.interrupt();}
        });
        if(files&&root!=null){
            var indexWorker=Thread.startVirtualThread(()->{
                try{
                    var choices=new ArrayList<QuickOpen.FileChoice>();var seen=new HashSet<Path>();
                    for(var path:recentFiles){choices.add(QuickOpen.FileChoice.create(root,path));seen.add(path);}
                    var scan=ProjectFiles.walk(root,()->closed.get()||Thread.currentThread().isInterrupted(),(path,attrs)->{
                        if(seen.add(path))choices.add(QuickOpen.FileChoice.create(root,path));return true;
                    });
                    if(closed.get()||Thread.currentThread().isInterrupted())return;
                    indexed.set(List.copyOf(choices));
                    indexStatus.set(scan.visited()+" files indexed"+(scan.limited()?" (scan limit reached)":""));
                    SwingUtilities.invokeLater(()->{if(!closed.get()&&dialog.isDisplayable())filter.run();});
                }catch(Exception ex){
                    SwingUtilities.invokeLater(()->{if(!closed.get()&&dialog.isDisplayable())information.setText("Could not index project: "+ex.getMessage());});
                }
            });
            dialog.addWindowListener(new WindowAdapter(){@Override public void windowClosed(WindowEvent event){indexWorker.interrupt();}});
        }
        field.getDocument().addDocumentListener(new DocumentListener(){
            private void changed(){epoch.incrementAndGet();var old=task.getAndSet(null);if(old!=null)old.interrupt();list.setListData(new Item[0]);debounce.restart();}
            public void insertUpdate(DocumentEvent event){changed();}
            public void removeUpdate(DocumentEvent event){changed();}
            public void changedUpdate(DocumentEvent event){}
        });
        for(String key:List.of("UP","DOWN","PAGE_UP","PAGE_DOWN")){
            field.getInputMap().put(KeyStroke.getKeyStroke(key),key);
            field.getActionMap().put(key,new AbstractAction(){public void actionPerformed(ActionEvent event){
                if(list.getModel().getSize()==0)return;
                int delta=switch(key){case "UP"->-1;case "DOWN"->1;case "PAGE_UP"->-Math.max(1,list.getVisibleRowCount());default->Math.max(1,list.getVisibleRowCount());};
                int i=Math.clamp(list.getSelectedIndex()+delta,0,list.getModel().getSize()-1);
                list.setSelectedIndex(i);list.ensureIndexIsVisible(i);
            }});
        }
        field.addActionListener(a->activate(list));
        panel.add(field,BorderLayout.NORTH);panel.add(new JScrollPane(list));panel.add(information,BorderLayout.SOUTH);
        dialog.setContentPane(panel);dialog.setSize(Math.max(240,Math.min(660,e.getWidth())),Math.max(180,Math.min(420,e.getHeight())));
        dialog.getRootPane().registerKeyboardAction(a->dialog.dispose(),KeyStroke.getKeyStroke("ESCAPE"),JComponent.WHEN_IN_FOCUSED_WINDOW);
        dialog.setLocationRelativeTo(e);filter.run();SwingUtilities.invokeLater(field::requestFocusInWindow);dialog.setVisible(true);
    }

    static List<Path> files(Path root) throws IOException {
        var paths = new ArrayList<Path>();
        ProjectFiles.walk(root, () -> Thread.currentThread().isInterrupted(),
                (path, attrs) -> { paths.add(path); return true; });
        paths.sort(Comparator.naturalOrder());
        return paths;
    }


    void go(Path path, int line, int column) {
        if (e.current() != null && path.equals(e.current().path)) e.navigation.mark();
        e.open(path);
        var d = e.current();
        if (d == null || !path.equals(d.path)) return;
        var lines = d.area.getDocument().getDefaultRootElement();
        var row = lines.getElement(Math.clamp(line, 0, lines.getElementCount() - 1));
        d.area.setCaretPosition(Math.min(row.getStartOffset() + column, row.getEndOffset() - 1));
        d.area.requestFocusInWindow();
    }

    Item hit(Path root, Path p, int line, int col, String text) {
        return new Item(
                root.relativize(p) + "  ·  " + (line + 1) + ":" + (col + 1) + "    " + text,
                () -> go(p, line, col));
    }

    private WorkspaceSearchDialog searchDialog;
    void searchProjectChanged(Path root){
        if(searchDialog!=null&&!searchDialog.visibleFor(root))closeSearch();
    }
    void closeSearch(){
        if(searchDialog!=null){searchDialog.close();searchDialog=null;}
    }
    void search() {
        Path root=e.selectedProjectDirectory();
        if(root==null){e.status.setText("Open a project folder before searching.");return;}
        if(searchDialog!=null&&searchDialog.visibleFor(root)){searchDialog.show();return;}
        if(searchDialog!=null)searchDialog.close();
        searchDialog=new WorkspaceSearchDialog(e,root);searchDialog.show();
    }

    record Profile(String name, String command, String arguments, String env, String directory) {
        List<String> args(Path root, Path file) {
            var args = new ArrayList<String>();
            args.add(command);
            for (String arg : arguments.lines().toList()) {
                if (file == null && arg.contains("{file}"))
                    throw new IllegalArgumentException("Open a saved file first");
                args.add(
                        arg.replace("{project}", root.toString())
                                .replace("{file}", file == null ? "" : file.toString()));
            }
            return args;
        }

        Map<String, String> environment() {
            var vars = new HashMap<String, String>();
            for (String line : env.lines().filter(s -> !s.isBlank()).toList()) {
                int index = line.indexOf('=');
                if (index <= 0 || !line.substring(0,index).matches("[A-Za-z_][A-Za-z0-9_]*"))
                    throw new IllegalArgumentException("Expected NAME=value with a valid variable name");
                String key=line.substring(0,index);
                if(java.io.File.separatorChar=='\\'&&key.equalsIgnoreCase("PATH"))key="PATH";
                if(vars.putIfAbsent(key, line.substring(index + 1))!=null)
                    throw new IllegalArgumentException("Duplicate environment variable: "+key);
            }
            return vars;
        }
    }

    private void configurations() { if(!e.projectRunners.configure(e.current())) RunConfigurations.show(e); }

    static List<String> buildCommand(Path root, boolean gradle, String task) {
        return buildCommand(root, gradle, List.of(task.strip().split("\\s+")));
    }
    static List<String> buildCommand(Path root, boolean gradle, List<String> tasks) {
        boolean windows = java.io.File.separatorChar == '\\';
        var wrapper = root.resolve(gradle ? (windows ? "gradlew.bat" : "gradlew") : (windows ? "mvnw.cmd" : "mvnw"));
        var args = new ArrayList<String>();
        if (Files.isRegularFile(wrapper)) {
            if (!windows && !Files.isExecutable(wrapper)) args.add("sh");
            args.add(wrapper.toString());
        } else if (gradle && Files.isRegularFile(root.resolve("gradle/wrapper/gradle-wrapper.jar"))) {
            // Also support older projects generated by Frame without the Windows wrapper script.
            args.addAll(List.of("java", "-classpath", root.resolve("gradle/wrapper/gradle-wrapper.jar").toString(),
                    "org.gradle.wrapper.GradleWrapperMain"));
        } else args.add(gradle ? "gradle" : "mvn");
        args.addAll(tasks);
        return args;
    }

    static Path buildRoot(Path workspace, Path file) {
        Path start = file != null && file.startsWith(workspace) ? file.getParent() : workspace;
        for (Path dir = start; dir != null && dir.startsWith(workspace); dir = dir.getParent())
            if (Files.isRegularFile(dir.resolve("pom.xml")) || JavaProjects.gradle(dir)) return dir;
        for (Path dir = workspace; dir != null; dir = dir.getParent())
            if (Files.isRegularFile(dir.resolve("pom.xml")) || JavaProjects.gradle(dir)) return dir;
        return workspace;
    }

    static String suggestedMain(Path file, String text) {
        if (file == null || !file.getFileName().toString().endsWith(".java")
                || !java.util.regex.Pattern.compile("\\bvoid\\s+main\\s*\\(").matcher(text).find())
            return "";
        var pkg = java.util.regex.Pattern.compile("(?m)^\\s*package\\s+([\\w.$]+)\\s*;").matcher(text);
        String name = file.getFileName().toString().replaceFirst("\\.java$", "");
        return pkg.find() ? pkg.group(1) + "." + name : name;
    }

    /** Called by the ordinary toolbar Run before falling back to single-source Java.
     * Returns true when this is a managed project, even if launch was cancelled. */
    boolean runManagedJava(ch.framedev.editor.DocumentTab current) {
        if (current == null || current.readOnly()) return false;
        Path file = current.path;
        var managed = ManagedJavaRun.detect(file);
        if (managed == null) return false;
        boolean gradle = !managed.maven();
        if (managed.maven() && managed.gradle()) {
            Object choice = JOptionPane.showInputDialog(e, "Choose build system", "Run Java",
                    JOptionPane.QUESTION_MESSAGE, null, new String[]{"Maven", "Gradle"}, "Maven");
            if (choice == null) return true;
            gradle = choice.equals("Gradle");
        }
        boolean test = ManagedJavaRun.testSource(managed.module(), file);
        String main = test ? ManagedJavaRun.qualifiedClass(file, current.area.getText())
                : suggestedMain(file, current.area.getText());
        if (main.isBlank() && !gradle && !test) {
            main = JOptionPane.showInputDialog(e, "Main class (empty = configured Maven exec.mainClass)", "");
            if (main == null) return true;
            main = main.strip();
        }
        if (!main.isBlank() && !ManagedJavaRun.validMain(main)) {
            e.error(new IOException("Enter a fully qualified Java main class."));
            return true;
        }
        Path owner = gradle ? ManagedJavaRun.gradleRoot(managed.module())
                : ManagedJavaRun.mavenWrapperRoot(managed.module());
        for (var document : e.documents.values())
            if (document.path != null && document.path.startsWith(owner) && document.dirty
                    && !e.save(document, false)) return true;
        if (!main.isBlank() && !test) {
            e.terminals.execute(managed.module(), "Run · " + main,
                    ManagedJavaRun.runnerCommand(file, main, gradle), Map.of());
            return true;
        }
        // Without an active main, honor the explicitly configured application entry point.
        var tasks = test ? ManagedJavaRun.testTasks(managed.module(), gradle, main)
                : gradle ? List.of("--project-dir", managed.module().toString(), "run")
                : List.of("-f", managed.module().resolve("pom.xml").toString(), "compile",
                        "org.codehaus.mojo:exec-maven-plugin:3.6.3:java");
        var command = new ArrayList<>(buildCommand(owner, gradle, tasks));
        var env = new HashMap<String,String>();
        try {
            if (gradle) {
                Path java = ch.framedev.config.JdkHomes.choose(8,
                        ch.framedev.config.JdkHomes.gradleMaxJava(owner), "FRAME_GRADLE_JAVA_HOME");
                env.put("JAVA_HOME", java.toString());
                if (command.getFirst().equals("java"))
                    command.set(0, ch.framedev.config.JdkHomes.javaExecutable(java).toString());
            } else if (Platform.environment("JAVA_HOME") == null)
                env.put("JAVA_HOME", System.getProperty("java.home"));
            e.terminals.execute(managed.module(), (gradle ? "Gradle" : "Maven") + (test ? " · Test " + main : " · configured run"), command, env);
        } catch (IOException ex) { e.error(ex); }
        return true;
    }


    void runProject() {
        var current = e.current();
        if (e.projectRunners.startProject(ch.framedev.extensions.ProjectRunner.Mode.RUN,current)) return;
        if (runManagedJava(current)) return;
        Path file = current == null ? null : current.path;
        Path root = buildRoot(e.projectDirectory(), file);
        boolean maven = Files.isRegularFile(root.resolve("pom.xml"));
        boolean gradle = JavaProjects.gradle(root);
        if (!maven && !gradle) {
            e.error(new IOException("No Maven or Gradle build found. Open a project folder, or use Run for a single file."));
            return;
        }
        if (maven && gradle) {
            Object selected = JOptionPane.showInputDialog(e, "Choose build system", "Run project",
                    JOptionPane.QUESTION_MESSAGE, null, new String[]{"Maven", "Gradle"}, "Maven");
            if (selected == null) return;
            gradle = selected.equals("Gradle");
        } else gradle = !maven;
        if (gradle) {
            launchBuild(root, true, "build run");
        } else {
            String detected = current == null ? "" : suggestedMain(file, current.area.getText());
            String main = detected.isEmpty() ? JOptionPane.showInputDialog(e,
                    "Main class (empty = Maven configured exec.mainClass)", "") : detected;
            if (main == null) return;
            main = main.strip();
            if (!main.isEmpty() && !main.matches("[\\p{L}_$][\\p{L}\\p{N}_.$]*")) {
                e.error(new IOException("Enter a fully qualified Java main class."));
                return;
            }
            launchBuild(root, false, "package exec:java" + (main.isEmpty() ? "" : " -Dexec.mainClass=" + main));
        }
    }

    void build() {
        var current = e.current();
        if(e.projectRunners.startProject(ch.framedev.extensions.ProjectRunner.Mode.BUILD,current))return;
        var root = buildRoot(e.projectDirectory(), current == null ? null : current.path);
        var tool = new JComboBox<>(new String[] {"Maven", "Gradle"});
        var task = new JComboBox<String>();
        task.setEditable(true);
        Runnable updateTasks = () -> task.setModel(
                                new DefaultComboBoxModel<>(
                                        tool.getSelectedIndex() == 0
                                                ? new String[] {
                                                    "test",
                                                    "package",
                                                    "verify",
                                                    "clean package",
                                                    "compile"
                                                }
                                                : new String[] {
                                                    "build",
                                                    "test",
                                                    "run",
                                                    "tasks",
                                                    "assemble",
                                                    "clean build"
                                                }));
        tool.addActionListener(a -> updateTasks.run());
        tool.setSelectedIndex(JavaProjects.gradle(root) ? 1 : 0);
        updateTasks.run();
        if (JOptionPane.showConfirmDialog(
                        e,
                        new Object[] {
                            root.toString(),
                            tool,
                            "Tasks or goals",
                            task,
                            "Uses the project's wrapper when present."
                        },
                        "Run build",
                        JOptionPane.OK_CANCEL_OPTION)
                != 0) return;
        Object chosen = task.getEditor().getItem();
        if (chosen != null) launchBuild(root, tool.getSelectedIndex() == 1, chosen.toString());
    }

    static String refreshTask(boolean gradle) {
        return gradle ? "--refresh-dependencies dependencies" : "-U dependency:resolve";
    }

    /** An explicit file-context reload always uses the selected saved build descriptor. */
    record ReloadTarget(Path root, Path toolingRoot, boolean gradle, String label) {
        List<String> tasks(Path initScript) {
            // Normal resolver settings/caches, no force-refresh or cache purge.
            return gradle ? List.of("-p", ".", "--no-configuration-cache", "--init-script", Objects.requireNonNull(initScript).toString(), "frameReloadProjectDependencies") : List.of("-f", "pom.xml", "dependency:resolve");
        }
    }

    static ReloadTarget reloadTarget(Path descriptor, Path workspace) {
        if (descriptor == null || descriptor.getFileName() == null || !Files.isRegularFile(descriptor)) return null;
        String name = descriptor.getFileName().toString();
        boolean gradle;
        Path root = descriptor.toAbsolutePath().normalize().getParent();
        if ("pom.xml".equals(name)) gradle = false;
        else if (Set.of("build.gradle", "build.gradle.kts", "settings.gradle", "settings.gradle.kts",
                "gradle.properties", "libs.versions.toml").contains(name)) {
            gradle = true;
            if ("libs.versions.toml".equals(name)) {
                if (root.getFileName() == null || !"gradle".equals(root.getFileName().toString())) return null;
                root = root.getParent();
                if (root == null || !JavaProjects.gradle(root)) return null;
            } else if ("gradle.properties".equals(name) && !JavaProjects.gradle(root)) {
                // A standalone properties file outside a Gradle project is not a reload target.
                return null;
            }
        } else return null;
        // Use canonical project directories for nested wrappers and LSP workspace aliases.
        try { root = root.toRealPath(); }
        catch (IOException unavailable) { return null; }
        Path boundary = root;
        if (workspace != null) try { boundary = workspace.toRealPath(); } catch (IOException ignored) { }
        if (!root.startsWith(boundary)) boundary = root;
        Path toolingRoot = root;
        // Nested Maven/Gradle modules can share their workspace's existing wrapper.
        for (Path dir = root; dir != null && dir.startsWith(boundary); dir = dir.getParent()) {
            Path wrapper = dir.resolve(gradle
                    ? (java.io.File.separatorChar == '\\' ? "gradlew.bat" : "gradlew")
                    : (java.io.File.separatorChar == '\\' ? "mvnw.cmd" : "mvnw"));
            if (Files.isRegularFile(wrapper) || gradle && Files.isRegularFile(dir.resolve("gradle/wrapper/gradle-wrapper.jar"))) {
                toolingRoot = dir;
                break;
            }
        }
        return new ReloadTarget(root, toolingRoot, gradle, gradle ? "Reload Gradle Project" : "Reload Maven Project");
    }

    JMenuItem reloadItem(Supplier<Path> descriptor) {
        var item = new JMenuItem();
        item.setName("reloadBuildProject");
        item.setIcon(new Glyph("refresh", 16));
        item.addActionListener(event -> reloadProject(descriptor.get()));
        updateReloadItem(item, descriptor.get());
        return item;
    }

    void updateReloadItem(JMenuItem item, Path descriptor) {
        ReloadTarget target = reloadTarget(descriptor, e.selectedProjectDirectory());
        item.setVisible(target != null);
        item.setEnabled(target != null);
        if (target != null) item.setText(target.label());
    }

    void reloadProject(Path descriptor) {
        ReloadTarget target = reloadTarget(descriptor, e.selectedProjectDirectory());
        if (target == null) {
            e.projectStatus("No supported saved build file found to reload.", true);
            return;
        }
        Path root = target.root();
        boolean dirty = e.documents.values().stream().anyMatch(d -> d.dirty && d.path != null
                && (d.path.startsWith(root) || d.path.getParent() != null && root.startsWith(d.path.getParent())));
        if (dirty) e.notifyUser(target.label(),
                "Reload uses saved build files. Unsaved editor changes are preserved; save them explicitly to include them in a later reload.", false);
        Path script = null;
        if (target.gradle()) {
            try {
                Path scripts = Yaml.HOME.resolveSibling("tools").resolve("scripts");
                Files.createDirectories(scripts);
                script = scripts.resolve("reload-project.gradle");
                try (var source = Yaml.openResource("reload-project.gradle")) {
                    Files.copy(source, script, StandardCopyOption.REPLACE_EXISTING);
                }
            } catch (IOException unavailable) {
                e.projectStatus("Reload could not prepare Gradle dependency resolver; see error.", true);
                e.error(unavailable);
                return;
            }
        }
        launchBuild(root, target.toolingRoot(), target.gradle(), target.tasks(script), target.label(),
                () -> e.refreshJavaProject(root), false,
                dirty ? "Reloading saved project; unsaved changes kept..." : "Reloading project dependencies...");
    }

    void refreshDependencies() { refreshDependencies(false); }

    static String mavenForceRefreshTask() {
        return "-U org.apache.maven.plugins:maven-dependency-plugin:3.8.1:purge-local-repository -DreResolve=false -DactTransitively=true -DresolutionFuzziness=version";
    }

    static List<String> gradleRepairArgs(Path script, boolean purge) {
        return List.of("--no-daemon", "--no-configuration-cache", "--init-script",script.toString(),
                "--refresh-dependencies", purge ? "framePurgeDependencies" : "frameResolveDependencies");
    }
    void refreshDependencies(boolean force) {
        var current = e.current();
        var root = buildRoot(e.projectDirectory(), current == null ? null : current.path);
        boolean maven = Files.isRegularFile(root.resolve("pom.xml"));
        boolean gradle = JavaProjects.gradle(root);
        if (!maven && !gradle) {
            e.status.setText("No Maven or Gradle project found.");
            return;
        }
        if (maven && gradle) {
            int choice = JOptionPane.showOptionDialog(e, "Which build tool should refresh dependencies?",
                    "Refresh dependencies", JOptionPane.DEFAULT_OPTION, JOptionPane.QUESTION_MESSAGE,
                    null, new String[]{"Maven", "Gradle", "Cancel"}, "Maven");
            if (choice != 0 && choice != 1) return;
            gradle = choice == 1;
        }
        if (!force) {
            launchBuild(root, gradle, refreshTask(gradle), () -> e.refreshJavaProject(root));
            return;
        }
        if (JOptionPane.showConfirmDialog(e,
                "Force refresh removes cached dependencies used by this project and downloads them again.\n"
                        + "The shared cache may also be used by other projects. Local-only artifacts may not be downloadable.\n"
                        + "Continue only if all build scripts and repositories are trusted.",
                "Force Refresh Dependencies", JOptionPane.OK_CANCEL_OPTION, JOptionPane.WARNING_MESSAGE) != JOptionPane.OK_OPTION)
            return;
        if (!gradle) {
            launchBuild(root, false, mavenForceRefreshTask(), () -> launchBuild(root, false,
                    "-U org.apache.maven.plugins:maven-dependency-plugin:3.8.1:resolve", () -> e.refreshJavaProject(root)));
            return;
        }
        try {
            Path scripts = Yaml.HOME.resolveSibling("tools").resolve("scripts");
            Files.createDirectories(scripts);
            Path script = scripts.resolve("force-refresh.gradle");
            try (var in = Yaml.openResource("force-refresh.gradle")) {
                Files.copy(in, script, StandardCopyOption.REPLACE_EXISTING);
            }
            launchBuild(root, true, gradleRepairArgs(script, true), "Force purge cached artifacts",
                    () -> launchBuild(root, true, gradleRepairArgs(script, false), "Force resolve dependencies",
                            () -> e.refreshJavaProject(root)));
        } catch (IOException ex) { e.error(ex); }
    }

    void launchBuild(Path root, boolean gradle, String task) {
        launchBuild(root, gradle, task, null);
    }

    void launchBuild(Path root, boolean gradle, String task, Runnable onSuccess) {
        if (task.isBlank()) return;
        launchBuild(root, gradle, List.of(task.strip().split("\\s+")), task, onSuccess);
    }

    void launchBuild(Path root, boolean gradle, List<String> tasks, String label, Runnable onSuccess) {
        launchBuild(root, root, gradle, tasks, label, onSuccess, true, "Refreshing dependencies...");
    }

    private void launchBuild(Path root, Path toolingRoot, boolean gradle, List<String> tasks, String label,
                             Runnable onSuccess, boolean saveDirty, String progress) {
        if (tasks.isEmpty()) return;
        if (saveDirty) for (var d : e.documents.values())
            if (d.path != null && d.path.startsWith(root) && d.dirty && !e.save(d, false)) return;
        var env = new HashMap<String, String>();
        var command = new ArrayList<>(buildCommand(toolingRoot, gradle, tasks));
        try {
            if (gradle) {
                Path java = ch.framedev.config.JdkHomes.choose(8,
                        ch.framedev.config.JdkHomes.gradleMaxJava(toolingRoot), "FRAME_GRADLE_JAVA_HOME");
                env.put("JAVA_HOME", java.toString());
                if (command.getFirst().equals("java"))
                    command.set(0, ch.framedev.config.JdkHomes.javaExecutable(java).toString());
            } else if (Platform.environment("JAVA_HOME") == null)
                env.put("JAVA_HOME", System.getProperty("java.home"));
        } catch (IOException ex) {
            if (onSuccess != null) e.projectStatus("Dependency refresh could not start; see error.", true);
            e.error(ex);
            return;
        }
        if (onSuccess != null) e.projectStatus(progress, false);
        e.terminals.execute(
                root,
                (gradle ? "Gradle" : "Maven") + " · " + label,
                command,
                env, onSuccess);
    }
}
