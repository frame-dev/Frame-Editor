package ch.framedev.config;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.regex.Pattern;

/** Select compatible installed Java toolchains without changing global JAVA_HOME. */
public final class JdkHomes {
    private JdkHomes() {}
    public static Path javaExecutable(Path home) {
        return home.resolve("bin").resolve(java.io.File.separatorChar == '\\' ? "java.exe" : "java");
    }
    static int version(Path home) {
        try {
            var match = Pattern.compile("(?m)^JAVA_VERSION=\"(?:1\\.)?(\\d+)").matcher(Files.readString(home.resolve("release")));
            return match.find() ? Integer.parseInt(match.group(1)) : -1;
        } catch (IOException ex) { return -1; }
    }
    private static void children(Set<Path> paths, Path dir) {
        if (!Files.isDirectory(dir)) return;
        try (var stream = Files.list(dir)) {
            stream.filter(Files::isDirectory).forEach(child -> {
                paths.add(child);
                paths.add(child.resolve("Contents/Home"));
            });
        } catch (IOException ignored) {}
    }
    public static Path choose(int min, int max, String override) throws IOException {
        String configured = Platform.environment(override);
        if (configured != null && !configured.isBlank()) {
            Path path = Path.of(configured);
            if (valid(path, min, max)) return path;
            throw new IOException(override + " must point to JDK " + min + "–" + max);
        }
        var paths = new LinkedHashSet<Path>();
        String inherited = Platform.environment("JAVA_HOME");
        if (inherited != null && !inherited.isBlank()) paths.add(Path.of(inherited));
        paths.add(Path.of(System.getProperty("java.home")));
        Path home = Path.of(System.getProperty("user.home"));
        children(paths, home.resolve(".jdks"));
        children(paths, home.resolve(".sdkman/candidates/java"));
        children(paths, home.resolve(".gradle/jdks"));
        children(paths, Path.of("/usr/lib/jvm"));
        children(paths, Path.of("/Library/Java/JavaVirtualMachines"));
        String programFiles = System.getenv("ProgramFiles");
        if (programFiles != null) for (String vendor : List.of("Java", "Zulu", "Eclipse Adoptium", "Microsoft", "BellSoft"))
            children(paths, Path.of(programFiles, vendor));
        Path extensions = home.resolve(".vscode/extensions");
        if (Files.isDirectory(extensions)) try (var stream = Files.list(extensions)) {
            stream.filter(p -> p.getFileName().toString().startsWith("redhat.java-"))
                    .forEach(p -> children(paths, p.resolve("jre")));
        } catch (IOException ignored) {}
        return paths.stream().filter(p -> valid(p, min, max))
                .max(Comparator.comparingInt(JdkHomes::version))
                .orElseThrow(() -> new IOException("No compatible JDK " + min + "–" + max + " found. Install one or set " + override + "."));
    }
    private static boolean valid(Path home, int min, int max) {
        int v = version(home);
        String compiler = java.io.File.separatorChar == '\\' ? "javac.exe" : "javac";
        return v >= min && v <= max && Files.isRegularFile(javaExecutable(home)) && Files.isRegularFile(home.resolve("bin").resolve(compiler));
    }
    public static int gradleMaxJava(Path root) throws IOException {
        Path props = root.resolve("gradle/wrapper/gradle-wrapper.properties");
        if (!Files.isRegularFile(props)) return 27;
        var matcher = Pattern.compile("gradle-(\\d+)\\.(\\d+)").matcher(Files.readString(props));
        if (!matcher.find()) return 27;
        int major = Integer.parseInt(matcher.group(1)), minor = Integer.parseInt(matcher.group(2));
        if (major > 9 || major == 9 && minor >= 8) return 27;
        if (major == 9 && minor >= 4) return 26;
        if (major == 9 && minor >= 1) return 25;
        if (major == 9 || major == 8 && minor >= 14) return 24;
        if (major == 8 && minor >= 10) return 23;
        if (major == 8 && minor >= 8) return 22;
        if (major == 8 && minor >= 5) return 21;
        if (major == 8 && minor >= 3) return 20;
        if (major >= 8 || major == 7 && minor >= 6) return 19;
        if (major == 7 && minor >= 5) return 18;
        if (major == 7 && minor >= 3) return 17;
        return 16;
    }
}
