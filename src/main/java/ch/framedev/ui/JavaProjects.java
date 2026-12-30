package ch.framedev.ui;

import java.awt.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.List;
import java.util.jar.JarFile;

import javax.lang.model.SourceVersion;
import javax.swing.*;

final class JavaProjects {
    enum Type {
        APPLICATION("Gradle application"),
        LIBRARY("Gradle library"),
        MAVEN("Maven application"),
        MAVEN_LIBRARY("Maven library"),
        PLAIN("Java without a build tool");
        private final String label;

        Type(String label) {
            this.label = label;
        }

        public String toString() {
            return label;
        }
    }

    private final Editor editor;

    JavaProjects(Editor editor) {
        this.editor = editor;
    }

    void register() {
        editor.actions.register("newJava", "New Java project…", this::wizard);
        editor.actions.register("addJars", "Add JARs from folder…", this::libraries);
        editor.actions.register("gradle", "Gradle tasks…", this::tasks);
    }

    static boolean gradle(Path root) {
        return List.of(
                        "gradlew",
                        "gradlew.bat",
                        "build.gradle",
                        "build.gradle.kts",
                        "settings.gradle",
                        "settings.gradle.kts")
                .stream()
                .anyMatch(name -> Files.isRegularFile(root.resolve(name)));
    }

    record Coordinates(String group, String artifact, String version, int release) {
        void validate() throws IOException {
            for (String value : List.of(group, artifact, version))
                if (!value.matches("[A-Za-z0-9_][A-Za-z0-9_.-]*"))
                    throw new IOException(
                            "Use letters, digits, underscores, dots or hyphens in build"
                                + " coordinates.");
            if (!List.of(17, 21, 25).contains(release))
                throw new IOException("Choose Java 17, 21 or 25");
        }
    }

    private static String pom(Coordinates c, String pkg, boolean library) {
        String launcher =
                library
                        ? ""
                        : """
                                <plugin>
                                    <groupId>org.apache.maven.plugins</groupId>
                                    <artifactId>maven-jar-plugin</artifactId>
                                    <version>3.5.0</version>
                                    <configuration>
                                        <archive>
                                            <manifest>
                                                <mainClass>%s.Main</mainClass>
                                            </manifest>
                                        </archive>
                                    </configuration>
                                </plugin>
                        """
                                .formatted(pkg)
                                .indent(4);
        return """
        <?xml version="1.0" encoding="UTF-8"?>
        <project xmlns="http://maven.apache.org/POM/4.0.0"
                 xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
                 xsi:schemaLocation="http://maven.apache.org/POM/4.0.0 https://maven.apache.org/xsd/maven-4.0.0.xsd">
            <modelVersion>4.0.0</modelVersion>
            <groupId>%s</groupId>
            <artifactId>%s</artifactId>
            <version>%s</version>

            <properties>
                <maven.compiler.release>%d</maven.compiler.release>
                <project.build.sourceEncoding>UTF-8</project.build.sourceEncoding>
            </properties>

            <dependencies>
            </dependencies>

            <build>
                <plugins>
                    <plugin>
                        <groupId>org.apache.maven.plugins</groupId>
                        <artifactId>maven-compiler-plugin</artifactId>
                        <version>3.13.0</version>
                    </plugin>
        %s        </plugins>
            </build>
        </project>
        """
                .formatted(c.group, c.artifact, c.version, c.release, launcher);
    }

    static Path create(Path parent, String name, String pkg, Type type, Coordinates coordinates)
            throws IOException {
        coordinates.validate();
        if (!name.matches("[a-zA-Z0-9][a-zA-Z0-9 _.~-]*"))
            throw new IOException("Use a project name beginning with a letter or number.");
        if (!SourceVersion.isName(pkg))
            throw new IOException("Enter a Java package such as com.example.app");
        Path root = ExplorerFiles.child(parent, name);
        Files.createDirectory(root);
        String packagePath = pkg.replace('.', '/');
        Path main = Files.createDirectories(root.resolve("src/main/java").resolve(packagePath));
        Files.createDirectories(root.resolve("src/test/java").resolve(packagePath));
        Files.createDirectory(root.resolve("src/main/resources"));
        Files.createDirectory(root.resolve("libs"));
        Files.writeString(root.resolve(".gitignore"), ".gradle/\nbuild/\ntarget/\nout/\n*.class\n");
        boolean library = type == Type.LIBRARY || type == Type.MAVEN_LIBRARY;
        if (type == Type.MAVEN || type == Type.MAVEN_LIBRARY) {
            Files.writeString(root.resolve("pom.xml"), pom(coordinates, pkg, library));
        } else if (type != Type.PLAIN) {
            Files.writeString(
                    root.resolve("settings.gradle"),
                    "rootProject.name = '" + coordinates.artifact + "'\n");
            String build =
                    """
                    plugins {
                        id '%s'
                    }

                    group = '%s'
                    version = '%s'

                    repositories {
                        mavenCentral()
                    }

                    dependencies {
                        implementation fileTree(dir: 'libs', include: ['*.jar'])
                    }

                    tasks.withType(JavaCompile).configureEach {
                        options.encoding = 'UTF-8'
                        options.release = %d
                    }
                    """
                            .formatted(
                                    library ? "java-library" : "application",
                                    coordinates.group,
                                    coordinates.version,
                                    coordinates.release);
            if (!library) build += "\napplication {\n    mainClass = '" + pkg + ".Main'\n}\n";
            Files.writeString(root.resolve("build.gradle"), build);
            Files.createDirectories(root.resolve("gradle/wrapper"));
            for (String file :
                    List.of(
                            "gradlew",
                            "gradlew.bat",
                            "gradle/wrapper/gradle-wrapper.jar",
                            "gradle/wrapper/gradle-wrapper.properties",
                            "gradle/wrapper/LICENSE",
                            "gradle/wrapper/NOTICE")) {
                try (var resource =
                        ch.framedev.config.Yaml.openResource("java-project/" + file)) {
                    if (resource == null) throw new IOException("Missing project template " + file);
                    Files.copy(resource, root.resolve(file));
                }
            }
            root.resolve("gradlew").toFile().setExecutable(true, true);
        }
        String body =
                library
                        ? """
                        public class Library {
                            public String greeting() {
                                return "Hello from %s!";
                            }
                        }
                        """
                        : """
                        public class Main {
                            public static void main(String[] args) {
                                System.out.println("Hello from %s!");
                            }
                        }
                        """;
        return Files.writeString(
                main.resolve(library ? "Library.java" : "Main.java"),
                "package " + pkg + ";\n\n" + body.formatted(name));
    }

    private void wizard() {
        var parent = new JTextField(editor.projectDirectory().toString(), 32);
        var directory = new JPanel(new BorderLayout(6, 0));
        directory.add(parent);
        directory.add(
                ProjectTools.button(
                        "Browse…",
                        () -> {
                            Path chosen = chooseFolder("Choose parent folder");
                            if (chosen != null) parent.setText(chosen.toString());
                        }),
                BorderLayout.EAST);
        var name = new JTextField("HelloWorld");
        var pkg = new JTextField("com.example");
        var type = new JComboBox<>(Type.values());
        var group = new JTextField("com.example");
        var artifact = new JTextField();
        artifact.putClientProperty("JTextField.placeholderText", "Defaults to the folder name");
        var version = new JTextField("1.0.0-SNAPSHOT");
        var release = new JComboBox<>(new Integer[] {25, 21, 17});
        var fields = new JPanel(new GridLayout(0, 2, 12, 8));
        fields.add(new JLabel("Group ID"));
        fields.add(group);
        fields.add(new JLabel("Artifact ID"));
        fields.add(artifact);
        fields.add(new JLabel("Version"));
        fields.add(version);
        fields.add(new JLabel("Java release"));
        fields.add(release);
        var note = new JLabel();
        type.addActionListener(
                a -> {
                    var choice = (Type) type.getSelectedItem();
                    for (var component : fields.getComponents())
                        component.setEnabled(choice != Type.PLAIN);
                    note.setText(
                            switch (choice) {
                                case APPLICATION, LIBRARY ->
                                        "Gradle 9.2.1 wrapper · downloads Gradle on first use";
                                case MAVEN, MAVEN_LIBRARY -> "Maven · run package to build the JAR";
                                case PLAIN -> "Uses Frame’s Java runtime and the libs folder";
                            });
                });
        type.setSelectedIndex(0);
        var form =
                new Object[] {
                    "Project type",
                    type,
                    "Project folder name",
                    name,
                    "Parent directory",
                    directory,
                    "Base package",
                    pkg,
                    Box.createVerticalStrut(8),
                    fields,
                    Box.createVerticalStrut(8),
                    note
                };
        while (JOptionPane.showConfirmDialog(
                        editor,
                        form,
                        "New Java project",
                        JOptionPane.OK_CANCEL_OPTION,
                        JOptionPane.PLAIN_MESSAGE)
                == 0) {
            try {
                Path base = Path.of(parent.getText()).toRealPath();
                String project = name.getText().strip();
                var kind = (Type) type.getSelectedItem();
                String id = artifact.getText().strip();
                if (id.isEmpty()) id = project.replaceAll("[^a-zA-Z0-9_.-]+", "-");
                var coordinates =
                        kind == Type.PLAIN
                                ? new Coordinates("local", "app", "1", 25)
                                : new Coordinates(
                                        group.getText().strip(),
                                        id,
                                        version.getText().strip(),
                                        (Integer) release.getSelectedItem());
                var source = create(base, project, pkg.getText().strip(), kind, coordinates);
                editor.folder(base.resolve(project));
                editor.open(source);
                editor.explorer.refresh(source);
                return;
            } catch (FileAlreadyExistsException ex) {
                editor.error(
                        new IOException("Project folder already exists. Choose another name."));
            } catch (Exception ex) {
                editor.error(ex);
            }
        }
    }

    private Path chooseFolder(String title) {
        var chooser = new JFileChooser(editor.projectDirectory().toFile());
        chooser.setDialogTitle(title);
        chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        return chooser.showOpenDialog(editor) == 0 ? chooser.getSelectedFile().toPath() : null;
    }

    static List<Path> jars(Path folder) throws IOException {
        if (!Files.isDirectory(folder)) return List.of();
        try (var files = Files.list(folder)) {
            return files.filter(
                            p ->
                                    Files.isRegularFile(p)
                                            && p.getFileName().toString().endsWith(".jar"))
                    .sorted()
                    .toList();
        }
    }

    static void importJars(Path root, List<Path> sources) throws IOException {
        Path libs = root.resolve("libs");
        if (Files.isSymbolicLink(libs))
            throw new IOException("Choose a project with a local libs folder");
        for (var jar : sources) {
            if (Files.exists(libs.resolve(jar.getFileName()), LinkOption.NOFOLLOW_LINKS))
                throw new FileAlreadyExistsException(jar.getFileName() + " already exists in libs");
            try (var archive = new JarFile(jar.toFile())) {
                archive.size();
            }
        }
        Files.createDirectories(libs);
        for (var jar : sources) Files.copy(jar, libs.resolve(jar.getFileName()));
    }

    static String classpath(Path root, Path source) throws IOException {
        var paths = new ArrayList<String>();
        paths.add(source.getParent().toString());
        if (source.startsWith(root)) {
            for (String path :
                    List.of(
                            "src/main/java",
                            "src/main/resources",
                            "build/classes/java/main",
                            "target/classes")) {
                Path folder = root.resolve(path);
                if (Files.isDirectory(folder)) paths.add(folder.toString());
            }
            for (var jar : jars(root.resolve("libs"))) paths.add(jar.toString());
        }
        return String.join(File.pathSeparator, paths);
    }

    private void libraries() {
        Path root = editor.projectDirectory();
        Path source = chooseFolder("Select folder containing Java libraries");
        if (source == null) return;
        try {
            var files = jars(source);
            if (files.isEmpty())
                throw new IOException("No .jar files found directly in this folder.");
            var names =
                    new JList<>(
                            files.stream()
                                    .map(p -> p.getFileName().toString())
                                    .toArray(String[]::new));
            names.setVisibleRowCount(Math.min(files.size(), 8));
            names.setSelectionInterval(0, files.size() - 1);
            if (JOptionPane.showConfirmDialog(
                            editor,
                            new Object[] {
                                "Copy selected libraries to " + root.resolve("libs"),
                                new JScrollPane(names)
                            },
                            "Java libraries",
                            JOptionPane.OK_CANCEL_OPTION)
                    != 0) return;
            var selected = Arrays.stream(names.getSelectedIndices()).mapToObj(files::get).toList();
            if (selected.isEmpty()) return;
            ProjectTools.background(
                    editor,
                    () -> {
                        importJars(root, selected);
                        return selected.size();
                    },
                    count -> {
                        if (root.equals(editor.projectDirectory())) {
                            editor.folder(root);
                            editor.explorer.refresh(root.resolve("libs"));
                            editor.status.setText(count + " libraries added");
                            if (Files.isRegularFile(root.resolve("pom.xml")))
                                offerMavenDependencies(root, selected);
                            else offerGradleDependency(root);
                        }
                    });
        } catch (Exception ex) {
            editor.error(ex);
        }
    }

    private void offerMavenDependencies(Path root, List<Path> selected) {
        if (JOptionPane.showConfirmDialog(
                        editor,
                        "Add local system-scope entries to pom.xml for review?\n"
                            + "Use repository dependencies for published libraries.",
                        "Maven libraries",
                        JOptionPane.OK_CANCEL_OPTION)
                != 0) return;
        var pom = root.resolve("pom.xml");
        editor.open(pom);
        var d = editor.current();
        if (d == null || !pom.equals(d.path)) return;
        var block = new StringBuilder();
        for (var file : selected) {
            String name = file.getFileName().toString();
            if (!name.matches("[a-zA-Z0-9_. -]+")) {
                editor.error(new IOException("Use simple JAR names for Maven entries."));
                return;
            }
            block.append(
                    """
                            <dependency>
                                <groupId>local</groupId>
                                <artifactId>%s</artifactId>
                                <version>1</version>
                                <scope>system</scope>
                                <systemPath>${project.basedir}/libs/%s</systemPath>
                            </dependency>
                    """
                            .formatted(
                                    name.substring(0, name.length() - 4).replace(' ', '-'), name));
        }
        String text = d.area.getText();
        if (!text.contains("</project>")
                || text.contains("<dependencies/>")
                || text.contains("<dependencies />")) {
            editor.error(new IOException("Add the libraries manually to this POM."));
            return;
        }
        if (text.contains("</dependencies>")) {
            if (text.contains("<dependencyManagement")
                    || text.contains("<profiles")
                    || text.indexOf("</dependencies>") != text.lastIndexOf("</dependencies>")) {
                editor.error(
                        new IOException("Add the libraries manually to this multi-section POM."));
                return;
            }
            int end = text.indexOf("</dependencies>");
            int start = text.lastIndexOf('\n', end) + 1;
            d.area.insert(
                    text.substring(start, end).isBlank() ? block.toString() : "\n" + block + "    ",
                    text.substring(start, end).isBlank() ? start : end);
        } else
            d.area.insert(
                    "\n    <dependencies>\n" + block + "    </dependencies>\n",
                    text.lastIndexOf("</project>"));
    }

    private void offerGradleDependency(Path root) {
        boolean kotlin = Files.isRegularFile(root.resolve("build.gradle.kts"));
        Path file = root.resolve(kotlin ? "build.gradle.kts" : "build.gradle");
        if (!Files.isRegularFile(file)) return;
        try {
            String text = Files.readString(file);
            if (text.contains("fileTree") && text.contains("libs")) return;
            String block =
                    "\n"
                        + "dependencies {\n"
                        + "    implementation(fileTree(\"libs\") { include(\"*.jar\") })\n"
                        + "}\n";
            if (JOptionPane.showConfirmDialog(
                            editor,
                            "Add this dependency block to "
                                    + file.getFileName()
                                    + " for review?\n"
                                    + block,
                            "Gradle",
                            JOptionPane.OK_CANCEL_OPTION)
                    == 0) {
                editor.open(file);
                if (file.toRealPath().equals(editor.current().path))
                    editor.current().area.append(block);
            }
        } catch (IOException ex) {
            editor.error(ex);
        }
    }

    void tasks() {
        var root = editor.projectDirectory();
        if (!gradle(root)) {
            editor.error(
                    new IOException(
                            "Open a Gradle project or create one with File → New Java project."));
            return;
        }
        var panel = new JPanel(new BorderLayout(8, 8));
        panel.setBorder(BorderFactory.createEmptyBorder(10, 14, 10, 14));
        var choices =
                new JComboBox<>(
                        new String[] {
                            "build",
                            "run",
                            "test",
                            "classes",
                            "jar",
                            "clean build",
                            "dependencies",
                            "tasks --all",
                            "projects"
                        });
        choices.setEditable(true);
        var bar = new JPanel(new BorderLayout(10, 0));
        bar.add(
                new JLabel(
                        root.getFileName()
                                + "  /  "
                                + (Files.exists(root.resolve("gradlew"))
                                        ? "Gradle wrapper"
                                        : "System Gradle")),
                BorderLayout.WEST);
        bar.add(choices);
        bar.add(
                ProjectTools.button(
                        "Run task",
                        () -> {
                            String task = choices.getEditor().getItem().toString().strip();
                            if (task.isEmpty() || !editor.projectDirectory().equals(root)) return;
                            editor.project.launchBuild(root, true, task);
                        }),
                BorderLayout.EAST);
        panel.add(bar, BorderLayout.NORTH);
        panel.add(
                new JLabel(
                        "Enter any task, including :module:test. Choose tasks --all to list"
                            + " available tasks."),
                BorderLayout.SOUTH);
        editor.terminals.panel("Gradle", panel);
    }
}
