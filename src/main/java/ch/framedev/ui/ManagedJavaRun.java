package ch.framedev.ui;

import ch.framedev.config.*;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.function.*;
import javax.lang.model.SourceVersion;

/** Shared Maven/Gradle preparation used by Run and Debug. Never guesses dependency jars. */
public final class ManagedJavaRun {
    record Project(Path module, Path toolRoot, boolean maven, boolean gradle) {}
    public record Launch(Path directory, Path javaExecutable, String mainClass, String classpath, List<Path> sourceRoots) {
        public List<String> command() {
            return List.of(javaExecutable.toString(), "-classpath", classpath, mainClass);
        }
    }
    private ManagedJavaRun() {}

    static Project detect(Path file) {
        if (file == null || !file.getFileName().toString().endsWith(".java")) return null;
        for (Path dir = file.toAbsolutePath().normalize().getParent(); dir != null; dir = dir.getParent()) {
            boolean maven = Files.isRegularFile(dir.resolve("pom.xml"));
            boolean gradle = Files.isRegularFile(dir.resolve("build.gradle"))
                    || Files.isRegularFile(dir.resolve("build.gradle.kts"))
                    || Files.isRegularFile(dir.resolve("settings.gradle"))
                    || Files.isRegularFile(dir.resolve("settings.gradle.kts"));
            if (!maven && !gradle) continue;
            return new Project(dir, maven ? mavenWrapperRoot(dir) : gradleRoot(dir), maven, gradle);
        }
        return null;
    }

    static Path mavenWrapperRoot(Path module) {
        Path cursor = module;
        while (cursor != null && Files.isRegularFile(cursor.resolve("pom.xml"))) {
            if (hasWrapper(cursor, false)) return cursor;
            cursor = cursor.getParent();
        }
        return module;
    }

    static Path gradleRoot(Path module) {
        for (Path cursor = module; cursor != null; cursor = cursor.getParent()) {
            if (hasWrapper(cursor, true)
                    || Files.isRegularFile(cursor.resolve("settings.gradle"))
                    || Files.isRegularFile(cursor.resolve("settings.gradle.kts"))) return cursor;
        }
        return module;
    }

    static boolean hasWrapper(Path root, boolean gradle) {
        boolean win = File.separatorChar == '\\';
        return Files.isRegularFile(root.resolve(gradle ? (win ? "gradlew.bat" : "gradlew")
                : (win ? "mvnw.cmd" : "mvnw")))
                || gradle && Files.isRegularFile(root.resolve("gradle/wrapper/gradle-wrapper.jar"));
    }

    static boolean testSource(Path module, Path file) {
        return file != null && file.startsWith(module.resolve("src/test/java"));
    }

    static boolean validMain(String name) {
        return !name.isBlank() && SourceVersion.isName(name);
    }

    static String qualifiedClass(Path file, String text) {
        if (file == null || !file.getFileName().toString().endsWith(".java")) return "";
        var pkg = java.util.regex.Pattern.compile("(?m)^\\s*package\\s+([\\w.$]+)\\s*;").matcher(text);
        String name = file.getFileName().toString().replaceFirst("\\.java$", "");
        return pkg.find() ? pkg.group(1) + "." + name : name;
    }

    static List<String> testTasks(Path module, boolean gradle, String className) {
        if (!validMain(className)) throw new IllegalArgumentException("Invalid Java test class");
        return gradle ? List.of("--project-dir", module.toString(), "test", "--tests", className)
                : List.of("-B", "-f", module.resolve("pom.xml").toString(), "-Dtest=" + className, "test");
    }

    public static Launch prepare(Path source, String mainClass, Consumer<String> output,
                                 BooleanSupplier cancelled) throws Exception {
        var project = detect(source);
        if (project == null) throw new IOException("No Maven or Gradle project contains " + source);
        return prepare(source, mainClass, !project.maven(), output, cancelled);
    }

    /** Blocking build preparation, intended for a background thread. Cancellation kills only
     * this invocation and its descendants; no user project files are modified by Frame. */
    public static Launch prepare(Path source, String mainClass, boolean gradle, Consumer<String> output,
                                 BooleanSupplier cancelled) throws Exception {
        if (!validMain(mainClass)) throw new IOException("Enter a fully qualified Java main class.");
        var project = detect(source);
        if (project == null || (gradle ? !project.gradle() : !project.maven()))
            throw new IOException("No " + (gradle ? "Gradle" : "Maven") + " project contains " + source);
        Path module = project.module();
        Path owner = gradle ? gradleRoot(module) : mavenWrapperRoot(module);
        boolean test = testSource(module, source);
        Path temp = Files.createTempDirectory("frame-editor-java-launch-");
        Path cp = temp.resolve("classpath.txt"), classes = temp.resolve("classes.txt"),
                testClasses = temp.resolve("test-classes.txt"), java = temp.resolve("java.txt"),
                roots = temp.resolve("sources.txt"), init = temp.resolve("frame-run-java.gradle");
        try {
            if (cancelled.getAsBoolean()) throw new InterruptedException("Java build cancelled");
            var args = new ArrayList<String>();
            var environment = new HashMap<String,String>();
            Path javaHome;
            if (gradle) {
                javaHome = JdkHomes.choose(8, JdkHomes.gradleMaxJava(owner), "FRAME_GRADLE_JAVA_HOME");
                try (var stream = Yaml.openResource("frame-run-java.gradle")) {
                    Files.copy(stream, init);
                }
                args.addAll(List.of("--no-daemon", "--project-dir", module.toString(),
                        "--init-script", init.toString(), "frameEditorPrepareJava",
                        "-PframeEditorRunDirectory=" + module,
                        "-PframeEditorRunSourceSet=" + (test ? "test" : "main"),
                        "-PframeEditorRunOutput=" + temp));
            } else {
                String inherited = Platform.environment("JAVA_HOME");
                javaHome = inherited == null || inherited.isBlank()
                        ? Path.of(System.getProperty("java.home")) : Path.of(inherited);
                args.addAll(List.of("-B", "-f", module.resolve("pom.xml").toString(),
                        test ? "test-compile" : "compile",
                        "org.apache.maven.plugins:maven-dependency-plugin:3.8.1:build-classpath",
                        "-DincludeScope=" + (test ? "test" : "runtime"),
                        "-Dmdep.outputFile=" + cp, "-DoutputEncoding=UTF-8",
                        "org.apache.maven.plugins:maven-help-plugin:3.5.2:evaluate",
                        "-Dexpression=project.build.outputDirectory", "-Doutput=" + classes));
            }
            environment.put("JAVA_HOME", javaHome.toString());
            var command = new ArrayList<>(ProjectTools.buildCommand(owner, gradle, args));
            if (command.getFirst().equals("java"))
                command.set(0, JdkHomes.javaExecutable(javaHome).toString());
            execute(module, command, environment, output, cancelled);
            var sourceRoots = new ArrayList<Path>();
            Path executable = JdkHomes.javaExecutable(javaHome);
            String classpath;
            if (gradle) {
                classpath = Files.readString(cp, StandardCharsets.UTF_8).strip();
                if (Files.isRegularFile(java)) executable = Path.of(Files.readString(java, StandardCharsets.UTF_8).strip());
                if (Files.isRegularFile(roots)) for(String item : Files.readAllLines(roots, StandardCharsets.UTF_8))
                    if(!item.isBlank()) sourceRoots.add(Path.of(item));
            } else {
                String outputDirectory = Files.readString(classes, StandardCharsets.UTF_8).strip();
                if (outputDirectory.isEmpty()) throw new IOException("Maven did not report its compiled output directory");
                var entries = new ArrayList<String>();
                if (test) {
                    // Effective Maven project configuration can override both output directories.
                    var testCommand = new ArrayList<>(ProjectTools.buildCommand(owner, false, List.of("-B", "-f",
                            module.resolve("pom.xml").toString(),
                            "org.apache.maven.plugins:maven-help-plugin:3.5.2:evaluate",
                            "-Dexpression=project.build.testOutputDirectory", "-Doutput=" + testClasses)));
                    execute(module, testCommand, environment, output, cancelled);
                    entries.add(Files.readString(testClasses, StandardCharsets.UTF_8).strip());
                    sourceRoots.add(module.resolve("src/test/java"));
                }
                entries.add(outputDirectory);
                String deps = Files.isRegularFile(cp) ? Files.readString(cp, StandardCharsets.UTF_8).strip() : "";
                if (!deps.isEmpty()) entries.add(deps);
                classpath = String.join(File.pathSeparator, entries);
                sourceRoots.add(module.resolve("src/main/java"));
            }
            if (classpath.isBlank() || !Files.isRegularFile(executable))
                throw new IOException("Build did not produce a usable Java runtime classpath or executable");
            if (cancelled.getAsBoolean()) throw new InterruptedException("Java build cancelled");
            return new Launch(module, executable, mainClass, classpath, List.copyOf(sourceRoots));
        } finally {
            for (var file : List.of(cp, classes, testClasses, java, roots, init))
                try { Files.deleteIfExists(file); } catch (IOException ignored) { file.toFile().deleteOnExit(); }
            try { Files.deleteIfExists(temp); } catch (IOException ignored) { temp.toFile().deleteOnExit(); }
        }
    }

    private static void execute(Path directory, List<String> command, Map<String,String> environment,
                                Consumer<String> output, BooleanSupplier cancelled) throws Exception {
        if (cancelled.getAsBoolean()) throw new InterruptedException("Java build cancelled");
        var builder = Platform.process(command).directory(directory.toFile()).redirectErrorStream(true);
        builder.environment().putAll(environment);
        Process process = builder.start();
        process.getOutputStream().close();
        var reader = Thread.startVirtualThread(() -> {
            try (var stream = process.inputReader(StandardCharsets.UTF_8)) {
                for (String line; (line = stream.readLine()) != null;) output.accept(line);
            } catch (IOException ignored) {}
        });
        try {
            while (!process.waitFor(100, TimeUnit.MILLISECONDS))
                if (cancelled.getAsBoolean()) throw new InterruptedException("Java build cancelled");
            reader.join(2000);
            if (cancelled.getAsBoolean()) throw new InterruptedException("Java build cancelled");
            if (process.exitValue() != 0) throw new IOException("Project build failed (exit " + process.exitValue() + ")");
        } finally {
            if (process.isAlive()) stop(process);
            reader.interrupt();
        }
    }

    private static void stop(Process process) {
        var descendants = process.descendants().toList();
        process.destroy();
        for (var child : descendants) if (child.isAlive()) child.destroy();
        try {
            if (!process.waitFor(2, TimeUnit.SECONDS)) process.destroyForcibly();
        } catch (InterruptedException ex) { process.destroyForcibly(); Thread.currentThread().interrupt(); }
        for (var child : descendants) if (child.isAlive()) child.destroyForcibly();
    }

    static List<String> runnerCommand(Path source, String mainClass, boolean gradle) {
        return List.of(JdkHomes.javaExecutable(Path.of(System.getProperty("java.home"))).toString(),
                "-Duser.home=" + System.getProperty("user.home"),
                "-classpath", editorClasspath(), ManagedJavaRun.class.getName(),
                source.toString(), mainClass, Boolean.toString(gradle));
    }

    private static String editorClasspath() {
        return Arrays.stream(System.getProperty("java.class.path").split(java.util.regex.Pattern.quote(File.pathSeparator), -1))
                .map(entry -> Path.of(entry).toAbsolutePath().normalize().toString())
                .collect(java.util.stream.Collectors.joining(File.pathSeparator));
    }

    /** Terminal entry point: build and run are one owned process tree, so Stop Run
     * terminates either stage. The child uses exactly the same Launch as the debugger. */
    public static void main(String[] args) {
        if (args.length != 3) {
            System.err.println("Frame Editor managed Java launch expects source, main class and build tool");
            System.exit(2);
        }
        try {
            var launch = prepare(Path.of(args[0]), args[1], Boolean.parseBoolean(args[2]),
                    System.out::println, () -> Thread.currentThread().isInterrupted());
            System.out.println("Running " + launch.mainClass());
            var process = new ProcessBuilder(launch.command()).directory(launch.directory().toFile()).inheritIO().start();
            var hook = new Thread(() -> stop(process));
            Runtime.getRuntime().addShutdownHook(hook);
            int result;
            try { result = process.waitFor(); }
            finally {
                if (process.isAlive()) stop(process);
                try { Runtime.getRuntime().removeShutdownHook(hook); } catch (IllegalStateException ignored) {}
            }
            System.exit(result);
        } catch (Exception ex) {
            System.err.println("Frame Editor: " + ex.getMessage());
            System.exit(1);
        }
    }
}
