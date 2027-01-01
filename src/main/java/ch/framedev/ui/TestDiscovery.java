package ch.framedev.ui;




import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** Static discovery and test runner adapters. Discovery never executes project code. */
final class TestDiscovery {
    enum Kind { MAVEN, GRADLE, PYTEST }
    enum State { READY, RUNNING, PASSED, FAILED, SKIPPED, UNREPORTED, CANCELLED, ERROR, STALE }
    record Case(Kind kind, Path module, Path file, int line, String owner, String method, String selector) {}
    record Group(Kind kind, Path module) {}
    record Result(State state, String detail, long durationMillis, String trace, int executions) {
        Result(State state, String detail) { this(state, detail, -1, "", 0); }
        boolean hasDuration() { return durationMillis >= 0; }
    }
    record Invocation(Group group, Path buildRoot, List<Case> tests, List<String> arguments, Path report, String suffix) {}
    private static final Set<String> IGNORED = Set.of("venv", "node_modules", "target", "build", "out",
            "__pycache__", "dist", "vendor", "site-packages");
    private static final Pattern PACKAGE = Pattern.compile("\\bpackage\\s+([\\p{javaJavaIdentifierStart}][\\p{javaJavaIdentifierPart}.]*)\\s*;");
    private static final Pattern JAVA_CLASS = Pattern.compile("\\b(?:class|record|interface|enum)\\s+([\\p{javaJavaIdentifierStart}][\\p{javaJavaIdentifierPart}]*)");
    private static final Pattern JUNIT = Pattern.compile("@(?:(?:org\\.junit\\.jupiter\\.api\\.|org\\.junit\\.jupiter\\.params\\.|org\\.junit\\.)?)(?:Test|ParameterizedTest|RepeatedTest|TestFactory|TestTemplate)\\b");
    private static final Pattern JAVA_METHOD = Pattern.compile("\\b([\\p{javaJavaIdentifierStart}][\\p{javaJavaIdentifierPart}]*)\\s*\\(");
    private static final Pattern PY_CLASS = Pattern.compile("^(\\s*)class\\s+(Test\\w*)\\b");
    private static final Pattern PY_METHOD = Pattern.compile("^(\\s*)(?:async\\s+)?def\\s+(test_\\w+)\\s*\\(");

    static List<Case> discover(Path root) throws IOException {
        Path project = root.toAbsolutePath().normalize();
        var out = new ArrayList<Case>();
        int[] visited = {0};
        boolean[] truncated = {false};
        int[] unreadable = {0};
        Files.walkFileTree(project, EnumSet.noneOf(FileVisitOption.class), 24, new SimpleFileVisitor<>() {
            @Override public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                if (++visited[0] > 20_000 || out.size() >= 10_000) { truncated[0] = true; return FileVisitResult.TERMINATE; }
                if (!dir.equals(project) && (IGNORED.contains(dir.getFileName().toString())
                        || dir.getFileName().toString().startsWith("."))) return FileVisitResult.SKIP_SUBTREE;
                return FileVisitResult.CONTINUE;
            }
            @Override public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                if (++visited[0] > 20_000 || out.size() >= 10_000) { truncated[0] = true; return FileVisitResult.TERMINATE; }
                if (attrs.isDirectory() && !IGNORED.contains(file.getFileName().toString()) && !file.getFileName().toString().startsWith(".")) {
                    truncated[0] = true; return FileVisitResult.TERMINATE;
                }
                if (!attrs.isRegularFile() || attrs.size() > 2_000_000) return FileVisitResult.CONTINUE;
                String name = file.getFileName().toString();
                try {
                    if (name.endsWith(".java")) {
                        Group group = javaGroup(project, file);
                        if (group != null) out.addAll(javaTests(group, file, Files.readString(file)));
                    } else if ((name.startsWith("test_") || name.endsWith("_test.py")) && name.endsWith(".py"))
                        out.addAll(pythonTests(project, file, Files.readString(file)));
                } catch (IOException ignored) { unreadable[0]++; }
                return FileVisitResult.CONTINUE;
            }
            @Override public FileVisitResult visitFileFailed(Path file, IOException exc) { unreadable[0]++; return FileVisitResult.CONTINUE; }
        });
        if (truncated[0]) throw new IOException("Test discovery exceeded its 20,000-entry or 10,000-test limit; open a smaller project folder.");
        if (unreadable[0] > 0) throw new IOException("Test discovery could not read " + unreadable[0] + " project entries; results unavailable until refreshed.");
        out.sort(Comparator.comparing(Case::kind).thenComparing(Case::module)
                .thenComparing(Case::owner).thenComparingInt(Case::line));
        return List.copyOf(new LinkedHashSet<>(out));
    }

    private static Group javaGroup(Path root, Path file) {
        for (Path dir = file.getParent(); dir != null && dir.startsWith(root); dir = dir.getParent()) {
            Path rel = dir.relativize(file);
            if (rel.getNameCount() < 3 || !rel.getName(0).toString().equals("src")
                    || !rel.getName(1).toString().equals("test")) continue;
            if (Files.isRegularFile(dir.resolve("pom.xml"))) return new Group(Kind.MAVEN, dir);
            if (JavaProjects.gradle(dir)) return new Group(Kind.GRADLE, dir);
        }
        return null;
    }

    /** Mask comments and literals, retaining offsets and lines. */
    static String maskJava(String source) {
        return mask(source, Pattern.compile("(?s)/\\*.*?\\*/|//[^\\r\\n]*|\"\"\".*?\"\"\"|\"(?:\\\\.|[^\"\\\\])*\"|'(?:\\\\.|[^'\\\\])*'"));
    }
    private static String mask(String text, Pattern pattern) {
        var result = new StringBuilder(text);
        var m = pattern.matcher(text);
        while (m.find()) for (int i = m.start(); i < m.end(); i++)
            if (text.charAt(i) != '\n' && text.charAt(i) != '\r') result.setCharAt(i, ' ');
        return result.toString();
    }

    static List<Case> javaTests(Group group, Path file, String source) {
        String text = maskJava(source);
        var pkg = PACKAGE.matcher(text);
        String prefix = pkg.find() ? pkg.group(1) + "." : "";
        var classes = JAVA_CLASS.matcher(text);
        var out = new ArrayList<Case>();
        // Discover top-level classes, including package-private JUnit 5 classes.
        while (classes.find()) {
            int start = text.indexOf('{', classes.end());
            if (start < 0) break;
            int end = matching(text, start, '{', '}');
            if (end < 0) break;
            String owner = prefix + classes.group(1);
            var annotations = JUNIT.matcher(text);
            annotations.region(start + 1, end);
            while (annotations.find()) {
                int i = annotations.end();
                while (i < end) {
                    while (i < end && Character.isWhitespace(text.charAt(i))) i++;
                    if (i < end && text.charAt(i) == '(') {
                        int close = matching(text, i, '(', ')');
                        if (close < 0 || close >= end) break;
                        i = close + 1;
                        continue;
                    }
                    if (i < end && text.charAt(i) == '@') {
                        i++;
                        while (i < end && (Character.isJavaIdentifierPart(text.charAt(i)) || text.charAt(i) == '.')) i++;
                        continue;
                    }
                    break;
                }
                var method = JAVA_METHOD.matcher(text);
                method.region(i, end);
                if (method.find()) {
                    String declaration = text.substring(i, method.start());
                    if (!declaration.matches("(?s).*?[{};=].*") && !declaration.isBlank()
                            && depth(text, start, annotations.start()) == 1) {
                        String name = method.group(1);
                        out.add(new Case(group.kind(), group.module(), file, line(text, method.start()),
                                owner, name, owner + "#" + name));
                    }
                }
            }
            classes.region(end + 1, text.length());
        }
        return out;
    }

    private static int depth(String text, int from, int to) {
        int n = 0;
        for (int i = from; i < to; i++) {
            if (text.charAt(i) == '{') n++;
            else if (text.charAt(i) == '}') n--;
        }
        return n;
    }

    private static int matching(String text, int start, char open, char close) {
        int n = 0;
        for (int i = start; i < text.length(); i++) {
            if (text.charAt(i) == open) n++;
            else if (text.charAt(i) == close && --n == 0) return i;
        }
        return -1;
    }
    private static int line(String text, int offset) {
        return 1 + (int) text.substring(0, offset).chars().filter(c -> c == '\n').count();
    }

    static List<Case> pythonTests(Path root, Path file, String source) {
        Path module = root;
        for (Path dir = file.getParent(); dir != null && dir.startsWith(root); dir = dir.getParent()) {
            Path candidate = dir;
            if (List.of("pytest.ini", "pyproject.toml", "setup.cfg", "tox.ini").stream()
                    .anyMatch(name -> Files.isRegularFile(candidate.resolve(name)))) { module = dir; break; }
        }
        String relative = module.relativize(file).toString().replace('\\', '/');
        String stripped = mask(source, Pattern.compile("(?s)\"\"\".*?\"\"\"|'''.*?'''|\"(?:\\\\.|[^\"\\\\\\r\\n])*\"|'(?:\\\\.|[^'\\\\\\r\\n])*'|#[^\\r\\n]*"));
        var out = new ArrayList<Case>();
        String owner = null;
        int classIndent = -1, memberIndent = -1, n = 0;
        for (String row : stripped.split("\\R", -1)) {
            n++;
            if (row.isBlank()) continue;
            int indent = row.length() - row.stripLeading().length();
            if (owner != null && indent <= classIndent && !row.stripLeading().startsWith("@")) {
                owner = null; memberIndent = -1;
            }
            var cls = PY_CLASS.matcher(row);
            if (cls.find() && indent == 0) {
                owner = cls.group(2); classIndent = indent; memberIndent = -1; continue;
            }
            if (owner != null && memberIndent < 0 && indent > classIndent) memberIndent = indent;
            var method = PY_METHOD.matcher(row);
            if (method.find() && (indent == 0 || owner != null && indent == memberIndent)) {
                String name = method.group(2);
                String path = relative + (owner == null ? "" : "::" + owner);
                out.add(new Case(Kind.PYTEST, module, file, n, path, name, path + "::" + name));
            }
        }
        return out;
    }

    static List<Invocation> plan(Path root, List<Case> selection, Path reportDir) throws IOException {
        Files.createDirectories(reportDir);
        var groups = new LinkedHashMap<Group, List<Case>>();
        for (Case c : new LinkedHashSet<>(selection))
            groups.computeIfAbsent(new Group(c.kind(), c.module()), key -> new ArrayList<>()).add(c);
        var invocations = new ArrayList<Invocation>();
        for (var entry : groups.entrySet()) {
            var group = entry.getKey();
            List<Case> cases = entry.getValue();
            // Bound command size on Windows, including paths and wrappers.
            for (int i = 0; i < cases.size();) {
                int j = i, size = 0;
                while (j < cases.size() && j - i < 50 && (j == i || size + cases.get(j).selector().length() < 3500))
                    size += cases.get(j++).selector().length() + 12;
                List<Case> current = List.copyOf(cases.subList(i, j));
                String suffix = "frame-" + UUID.randomUUID().toString().replace("-", "");
                Path report = switch (group.kind()) {
                    case PYTEST -> reportDir.resolve("pytest-" + suffix + ".xml");
                    case GRADLE -> reportDir.resolve("gradle-" + suffix);
                    case MAVEN -> null;
                };
                var args = new ArrayList<String>();
                Path buildRoot = group.kind() == Kind.PYTEST ? group.module() : wrapperRoot(root, group.module(), group.kind() == Kind.GRADLE);
                switch (group.kind()) {
                    case MAVEN -> {
                        args.addAll(ProjectTools.buildCommand(buildRoot, false, List.of()));
                        args.addAll(List.of("-B", "-f", group.module().resolve("pom.xml").toString(), "test", "-Dtest=" + current.stream().map(Case::selector)
                                .collect(Collectors.joining(",")), "-Dsurefire.failIfNoSpecifiedTests=true", "-Dsurefire.reportNameSuffix=" + suffix));
                    }
                    case GRADLE -> {
                        args.addAll(ProjectTools.buildCommand(buildRoot, true, List.of()));
                        // Use a per-invocation report root, not the project's shared build/test-results.
                        // Configure only standard Gradle Test tasks; never modify the user's build file.
                        Path init = reportDir.resolve("gradle-" + suffix + ".gradle");
                        String escaped = report.toAbsolutePath().toString().replace("\\", "\\\\").replace("'", "\\'");
                        Files.writeString(init, """
                                gradle.projectsEvaluated {
                                    gradle.rootProject.allprojects { p ->
                                        p.tasks.withType(org.gradle.api.tasks.testing.Test).configureEach { t ->
                                            t.reports.junitXml.required.set(true)
                                            t.reports.junitXml.outputLocation.set(new File('%s', t.path.replace(':','_')))
                                        }
                                    }
                                }
                                """.formatted(escaped));
                        args.addAll(List.of("--console=plain", "--init-script", init.toString(), "-p", group.module().toString(), "test", "--rerun-tasks", "--no-build-cache"));
                        for (Case c : current) args.addAll(List.of("--tests", c.owner() + "." + c.method()));
                    }
                    case PYTEST -> {
                        args.add(python(group.module()));
                        args.addAll(List.of("-m", "pytest", "-q", "--junitxml=" + report));
                        current.forEach(c -> args.add(c.selector()));
                    }
                }
                invocations.add(new Invocation(group, buildRoot, current, List.copyOf(args), report, suffix));
                i = j;
            }
        }
        return invocations;
    }

    static Path wrapperRoot(Path root, Path module, boolean gradle) {
        boolean windows = java.io.File.separatorChar == 92;
        String wrapper = gradle ? (windows ? "gradlew.bat" : "gradlew") : (windows ? "mvnw.cmd" : "mvnw");
        for (Path dir = module; dir != null && dir.startsWith(root); dir = dir.getParent()) {
            if (Files.isRegularFile(dir.resolve(wrapper))
                    || gradle && Files.isRegularFile(dir.resolve("gradle/wrapper/gradle-wrapper.jar"))) return dir;
        }
        return module;
    }

    private static String python(Path module) {
        for (String dir : List.of(".venv", "venv")) {
            Path path = module.resolve(dir).resolve((java.io.File.separatorChar == 92) ? "Scripts/python.exe" : "bin/python");
            if (Files.isRegularFile(path)) return path.toString();
        }
        return (java.io.File.separatorChar == 92) ? "python" : "python3";
    }
}
