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
        return candidates().stream().filter(p -> valid(p, min, max))
                .max(Comparator.comparingInt(JdkHomes::version))
                .orElseThrow(() -> new IOException("No compatible JDK " + min + "–" + max + " found. Install one or set " + override + "."));
    }
    private static Set<Path> candidates(){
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
        return paths;
    }
    /** Discover actual installed project JDKs separately from tooling selection. */
    public static List<Map<String,Object>> projectRuntimes(){
        var paths=new LinkedHashSet<Path>();
        String explicit=System.getenv("FRAME_JAVA_PROJECT_JDKS");
        if(explicit!=null&&!explicit.isBlank())for(String entry:explicit.split(Pattern.quote(java.io.File.pathSeparator)))
            if(!entry.isBlank())try{paths.add(Path.of(entry));}catch(InvalidPathException ignored){}
        paths.addAll(candidates());
        return projectRuntimes(paths);
    }
    static List<Map<String,Object>> projectRuntimes(Collection<Path> candidates){
        var versions=new TreeMap<Integer,Path>();
        for(Path path:candidates)try{
            if(valid(path,8,27))versions.putIfAbsent(version(path),path.toRealPath());
        }catch(IOException|RuntimeException ignored){}
        return versions.entrySet().stream().map(entry->Map.<String,Object>of(
                "name",entry.getKey()==8?"JavaSE-1.8":"JavaSE-"+entry.getKey(),"path",entry.getValue().toString())).toList();
    }
    private static boolean valid(Path home, int min, int max) {
        int v = version(home);
        String compiler = java.io.File.separatorChar == '\\' ? "javac.exe" : "javac";
        return v >= min && v <= max && Files.isRegularFile(javaExecutable(home)) && Files.isRegularFile(home.resolve("bin").resolve(compiler));
    }
    private record GradleVersion(int major, int minor) {}
    private static final Pattern GRADLE_VERSION = Pattern.compile("gradle-(?:launcher-)?(\\d+)\\.(\\d+)");

    private static GradleVersion gradleVersion(String text) {
        var matcher = GRADLE_VERSION.matcher(text);
        if (!matcher.find()) return null;
        try { return new GradleVersion(Integer.parseInt(matcher.group(1)), Integer.parseInt(matcher.group(2))); }
        catch (NumberFormatException ex) { return null; }
    }

    private static GradleVersion wrapperVersion(Path root) throws IOException {
        Path props = root.resolve("gradle/wrapper/gradle-wrapper.properties");
        return Files.isRegularFile(props) ? gradleVersion(Files.readString(props)) : null;
    }

    /** A Gradle distribution's launcher JAR records its version. Read its name
     * rather than invoking gradle --version with a possibly incompatible JDK.
     * Also works with symlinked launchers and distributions renamed by the user. */
    private static GradleVersion distributionVersion(Path home) {
        if (home == null) return null;
        Path lib = home.resolve("lib");
        if (!Files.isDirectory(lib)) return null;
        try (var jars = Files.list(lib)) {
            var versions = jars.filter(Files::isRegularFile)
                    .map(p -> p.getFileName().toString())
                    .filter(name -> name.startsWith("gradle-launcher-") && name.endsWith(".jar"))
                    .map(JdkHomes::gradleVersion).filter(Objects::nonNull)
                    .sorted(Comparator.comparingInt(GradleVersion::major).thenComparingInt(GradleVersion::minor))
                    .findFirst();
            if (versions.isPresent()) return versions.get();
        } catch (IOException ignored) {}
        return home.getFileName() == null ? null : gradleVersion(home.getFileName().toString());
    }

    private static GradleVersion executableVersion(Path executable) {
        if (executable == null) return null;
        Path actual;
        try { actual = executable.toRealPath(); }
        catch (IOException ex) { actual = executable.toAbsolutePath().normalize(); }
        for (Path candidate : List.of(actual, executable.toAbsolutePath().normalize())) {
            Path bin = candidate.getParent();
            if (bin == null) continue;
            GradleVersion version = distributionVersion(bin.getParent());
            if (version != null) return version;
        }
        return null;
    }

    public static int gradleMaxJava(Path root) throws IOException {
        GradleVersion wrapper = wrapperVersion(root);
        if (wrapper != null) return maxJava(wrapper);
        Path executable = null;
        try { executable = Runners.executable("gradle"); } catch (IOException ignored) {}
        Path configuredHome = null;
        String home = Platform.environment("GRADLE_HOME");
        if (home != null && !home.isBlank()) {
            try { configuredHome = Path.of(home); } catch (InvalidPathException ignored) {}
        }
        return gradleMaxJava(root, executable, configuredHome);
    }

    // Package-private inputs make the precedence and no-execution detection testable.
    static int gradleMaxJava(Path root, Path executable, Path configuredHome) throws IOException {
        GradleVersion version = wrapperVersion(root);
        if (version == null) version = executableVersion(executable);
        if (version == null) version = distributionVersion(configuredHome);
        return version == null ? 27 : maxJava(version);
    }

    private static int maxJava(GradleVersion version) {
        int major = version.major(), minor = version.minor();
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
