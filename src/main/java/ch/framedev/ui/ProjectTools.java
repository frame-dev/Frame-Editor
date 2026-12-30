package ch.framedev.ui;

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
        list.setFixedCellHeight(28);
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.setCellRenderer(
                new DefaultListCellRenderer() {
                    public Component getListCellRendererComponent(
                            JList<?> list, Object v, int i, boolean selected, boolean focus) {
                        putClientProperty("html.disable", true);
                        super.getListCellRendererComponent(list, v, i, selected, focus);
                        setBorder(BorderFactory.createEmptyBorder(2, 10, 2, 10));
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
        var dialog = new JDialog(e, files ? "Search everywhere" : "Command palette", true);
        var panel = new JPanel(new BorderLayout(0, 8));
        panel.setBorder(BorderFactory.createEmptyBorder(12, 12, 12, 12));
        var field = new JTextField();
        field.putClientProperty(
                "JTextField.placeholderText",
                files ? "Files and actions · type to search" : "Search commands");
        var list = list();
        var choices = new ArrayList<Item>();
        Runnable filter =
                () -> {
                    String q = field.getText().strip().toLowerCase(Locale.ROOT);
                    list.setListData(
                            choices.stream()
                                    .filter(i -> i.label.toLowerCase(Locale.ROOT).contains(q))
                                    .sorted(
                                            Comparator.comparingInt(
                                                    i ->
                                                            i.label
                                                                    .toLowerCase(Locale.ROOT)
                                                                    .indexOf(q)))
                                    .limit(300)
                                    .toArray(Item[]::new));
                    list.setSelectedIndex(0);
                };
        if (files) {
            var root = e.projectDirectory();
            background(
                    e,
                    () -> files(root),
                    paths -> {
                        for (var path : paths)
                            choices.add(
                                    new Item(
                                            root.relativize(path).toString(),
                                            () -> {
                                                dialog.dispose();
                                                e.open(path);
                                            }));
                        filter.run();
                    });
        }
        {
            e.actions.forEach(
                    (key, action) -> {
                        if (!key.equals("palette")
                                && !key.equals("everywhere")
                                && action.isEnabled())
                            choices.add(
                                    new Item(
                                            action.getValue(Action.NAME)
                                                    + "      "
                                                    + Workspace.shortcut(action),
                                            () -> {
                                                dialog.dispose();
                                                SwingUtilities.invokeLater(
                                                        () -> action.actionPerformed(null));
                                            }));
                    });
            filter.run();
        }
        field.getDocument()
                .addDocumentListener(
                        new DocumentListener() {
                            public void insertUpdate(DocumentEvent event) {
                                filter.run();
                            }

                            public void removeUpdate(DocumentEvent event) {
                                filter.run();
                            }

                            public void changedUpdate(DocumentEvent event) {}
                        });
        field.addKeyListener(
                new KeyAdapter() {
                    public void keyPressed(KeyEvent event) {
                        int k = event.getKeyCode();
                        if (k == KeyEvent.VK_UP || k == KeyEvent.VK_DOWN) {
                            int i =
                                    Math.max(
                                            0,
                                            Math.min(
                                                    list.getModel().getSize() - 1,
                                                    list.getSelectedIndex()
                                                            + (k == KeyEvent.VK_UP ? -1 : 1)));
                            list.setSelectedIndex(i);
                            list.ensureIndexIsVisible(i);
                            event.consume();
                        }
                    }
                });
        field.addActionListener(a -> activate(list));
        panel.add(field, BorderLayout.NORTH);
        panel.add(new JScrollPane(list));
        dialog.setContentPane(panel);
        dialog.setSize(Math.min(600, e.getWidth()), Math.min(420, e.getHeight()));
        dialog.getRootPane()
                .registerKeyboardAction(
                        a -> dialog.dispose(),
                        KeyStroke.getKeyStroke("ESCAPE"),
                        JComponent.WHEN_IN_FOCUSED_WINDOW);
        dialog.setLocationRelativeTo(e);
        dialog.setVisible(true);
    }

    static List<Path> files(Path root) throws IOException {
        var paths = new ArrayList<Path>();
        var skip =
                Set.of(
                        ".git",
                        ".idea",
                        "target",
                        "node_modules",
                        ".gradle",
                        "build",
                        "__pycache__",
                        ".venv");
        Files.walkFileTree(
                root,
                new SimpleFileVisitor<>() {
                    public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                        return !dir.equals(root) && skip.contains(dir.getFileName().toString())
                                ? FileVisitResult.SKIP_SUBTREE
                                : FileVisitResult.CONTINUE;
                    }

                    public FileVisitResult visitFile(Path path, BasicFileAttributes attrs) {
                        if (attrs.isRegularFile()) paths.add(path);
                        return FileVisitResult.CONTINUE;
                    }

                    public FileVisitResult visitFileFailed(Path path, IOException error) {
                        return FileVisitResult.CONTINUE;
                    }
                });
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

    void search() {
        String query =
                JOptionPane.showInputDialog(
                        e,
                        "Find text in project",
                        e.current() == null ? "" : e.current().area.getSelectedText());
        if (query == null || query.isEmpty()) return;
        var root = e.projectDirectory();
        var drafts = new HashMap<Path, String>();
        for (var d : e.documents.values())
            if (d.path != null && d.dirty) drafts.put(d.path, d.area.getText());
        e.status.setText("Searching…");
        background(
                e,
                () -> {
                    var hits = new ArrayList<Item>();
                    for (var p : files(root)) {
                        try {
                            if (Files.size(p) > 4_000_000) continue;
                            String text =
                                    drafts.containsKey(p) ? drafts.get(p) : Files.readString(p);
                            if (text.indexOf(0) >= 0) continue;
                            int line = 0;
                            for (var it = text.lines().iterator(); it.hasNext(); line++) {
                                String s = it.next();
                                for (int i = s.indexOf(query);
                                        i >= 0;
                                        i = s.indexOf(query, i + query.length())) {
                                    hits.add(hit(root, p, line, i, s.strip()));
                                    if (hits.size() >= 1000) return hits;
                                }
                            }
                        } catch (IOException ignored) {
                        }
                    }
                    return hits;
                },
                items -> {
                    e.status.setText(items.size() + " matches");
                    results(e, "Find · " + query, items);
                });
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
                if(vars.putIfAbsent(key, line.substring(index + 1))!=null)
                    throw new IllegalArgumentException("Duplicate environment variable: "+key);
            }
            return vars;
        }
    }

    private void configurations() { RunConfigurations.show(e); }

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

    void runProject() {
        var current = e.current();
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
        if (tasks.isEmpty()) return;
        for (var d : e.documents.values())
            if (d.path != null && d.path.startsWith(root) && d.dirty && !e.save(d, false)) return;
        var env = new HashMap<String, String>();
        var command = new ArrayList<>(buildCommand(root, gradle, tasks));
        try {
            if (gradle) {
                Path java = ch.framedev.config.JdkHomes.choose(8,
                        ch.framedev.config.JdkHomes.gradleMaxJava(root), "FRAME_GRADLE_JAVA_HOME");
                env.put("JAVA_HOME", java.toString());
                if (command.getFirst().equals("java"))
                    command.set(0, ch.framedev.config.JdkHomes.javaExecutable(java).toString());
            } else if (Platform.environment("JAVA_HOME") == null)
                env.put("JAVA_HOME", System.getProperty("java.home"));
        } catch (IOException ex) {
            e.error(ex);
            return;
        }
        if (onSuccess != null) e.projectStatus("Refreshing dependencies...", false);
        e.terminals.execute(
                root,
                (gradle ? "Gradle" : "Maven") + " · " + label,
                command,
                env, onSuccess);
    }
}
