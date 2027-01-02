package ch.framedev.config;

import java.io.File;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;

public final class Runners {
    private static final Path TOOLS = Yaml.HOME.resolveSibling("tools");
    public static final Path NODE_BIN = TOOLS.resolve("node_modules/.bin");
    private final Map<String, List<String>> commands = new HashMap<>();

    public Runners(Yaml yaml) {
        for (String extension : yaml.data().keySet()) {
            var command = yaml.list(extension);
            if (extension.isBlank()
                    || extension.contains(".")
                    || command.isEmpty()
                    || commands.putIfAbsent(extension.toLowerCase(Locale.ROOT), command) != null)
                throw new IllegalArgumentException("Invalid or duplicate runner for " + extension);
        }
    }

    public List<String> forFile(Path path) {
        String name = path.getFileName().toString();
        int dot = name.lastIndexOf('.');
        if (dot < 0) return List.of();
        return commands.getOrDefault(name.substring(dot + 1).toLowerCase(Locale.ROOT), List.of());
    }

    public static List<String> command(List<String> runner, Path file) throws IOException {
        if (!Files.isRegularFile(file)) throw new IOException("Missing file: " + file);
        var command = new ArrayList<>(runner);
        command.set(0, executable(runner.getFirst()).toString());
        command.add(file.toAbsolutePath().toString());
        return launchCommand(command);
    }

    /** Resolve native programs and Windows command wrappers, including local tool installations. */
    public static Path executable(String program) throws IOException {
        boolean windows = File.separatorChar == '\\';
        Path path = Path.of(Platform.expandEnvironment(program));
        if (path.getParent()==null && program.matches("[a-zA-Z0-9_.-]+")) {
            Path config=Yaml.HOME.resolve("executables.yml");
            if(Files.isRegularFile(config)){
                var yaml=Yaml.read(config);
                if(yaml.data().containsKey(program)){
                    Path explicit=Path.of(Platform.expandEnvironment(yaml.str(program)));
                    if(explicit.isAbsolute()&&available(explicit)&&RustAnalyzerExecutable.usable(explicit))return explicit.normalize();
                    throw new IOException("Invalid configured executable for "+program+": "+explicit);
                }
            }
        }
        if (path.isAbsolute() && available(path)&&RustAnalyzerExecutable.usable(path)) return path;
        if (path.getParent() == null) {
            if (program.equals("java")) {
                Path java = Path.of(System.getProperty("java.home"), "bin", windows ? "java.exe" : "java");
                if (available(java)) return java;
            }
            var directories = new LinkedHashSet<Path>();
            for (String entry : Platform.path().split(java.util.regex.Pattern.quote(File.pathSeparator))) {
                if (entry.isBlank()) continue;
                try { Path dir = Path.of(entry.replace("\"", ""));
                    if (dir.isAbsolute()) directories.add(dir);
                } catch(InvalidPathException ignored) {}
            }
            if (Set.of("node", "npm", "npx").contains(program)) {
                Path managed = ManagedToolDownloads.nodeBin();
                if (managed != null) directories.add(managed);
            }
            List<String> homes = switch (program) {
                case "mvn" -> List.of("MAVEN_HOME", "M2_HOME");
                case "gradle" -> List.of("GRADLE_HOME");
                case "git" -> List.of("GIT_HOME");
                case "node", "npm", "npx" -> List.of("NODE_HOME","NODEJS_HOME","NVM_SYMLINK");
                case "python", "python3", "pip" -> List.of("PYTHON_HOME","PYTHONHOME");
                case "php" -> List.of("PHP_HOME");
                case "go" -> List.of("GOROOT");
                case "rust-analyzer", "cargo", "rustc" -> List.of("CARGO_HOME");
                default -> List.of();
            };
            for (String home : homes) {
                String value = Platform.environment(home);
                if (value != null && !value.isBlank()) { directories.add(Path.of(value, "bin")); directories.add(Path.of(value)); directories.add(Path.of(value,"cmd")); }
            }
            if (!windows && (program.equals("mvn") || program.equals("gradle"))) {
                String sdk = program.equals("mvn") ? "maven" : "gradle";
                directories.add(Path.of(System.getProperty("user.home"), ".sdkman", "candidates", sdk, "current", "bin"));
            }
            directories.add(NODE_BIN);
            if (program.equals("jdtls")) directories.add(TOOLS.resolve("jdtls/bin"));
            var names = program.equals("python3") ? List.of("python3", "python") : List.of(program);
            for (Path dir : directories)
                for (String name : names)
                    for (String candidate : executableNames(name, windows)) {
                        Path file = dir.resolve(candidate);
                        if (available(file)&&RustAnalyzerExecutable.usable(file)) return file.toAbsolutePath().normalize();
                    }
        }
        String hint = program.equals("npm") || program.equals("node")
                ? "Node.js/npm not found. Install Node.js from https://nodejs.org, then restart Frame."
                : "Executable missing. Install it on PATH or configure its full path.";
        throw new NoSuchFileException(program, null, hint);
    }

    /** Resolve a bare executable using an explicitly selected run-profile PATH.
     * Do not search the project working directory, shell expansions or the host
     * PATH when the profile deliberately replaces it. Explicit paths and profiles
     * without a PATH override keep the ordinary validated resolver. */
    public static Path executable(String program,Map<String,String> profileEnvironment)throws IOException {
        boolean windows=File.separatorChar=='\\';
        String profilePath=null;
        for(var entry:profileEnvironment.entrySet()){
            boolean isPath=windows?entry.getKey().equalsIgnoreCase("PATH"):entry.getKey().equals("PATH");
            if(isPath){
                if(profilePath!=null)throw new IOException("Duplicate PATH in run configuration");
                profilePath=entry.getValue();
            }
        }
        Path requested=Path.of(Platform.expandEnvironment(program));
        if(profilePath==null||requested.isAbsolute()||requested.getParent()!=null)return executable(program);
        var names=program.equals("python3")?List.of("python3","python"):List.of(requested.toString());
        for(String entry:profilePath.split(java.util.regex.Pattern.quote(File.pathSeparator),-1)){
            if(entry.isBlank())continue;
            try{
                // Windows PATH commonly encloses a directory containing spaces in quotes.
                if(windows&&entry.length()>=2&&entry.startsWith("\"")&&entry.endsWith("\""))entry=entry.substring(1,entry.length()-1);
                Path directory=Path.of(entry);
                if(!directory.isAbsolute())continue;
                for(String name:names)for(String candidate:executableNames(name,windows)){
                    Path file=directory.resolve(candidate);
                    if(available(file)&&RustAnalyzerExecutable.usable(file))return file.toAbsolutePath().normalize();
                }
            }catch(InvalidPathException ignored){}
        }
        throw new NoSuchFileException(program,null,"Executable missing from the run profile's PATH. Use an absolute executable or add its absolute directory to the profile.");
    }

    static List<String> executableNames(String name, boolean windows) {
        if (!windows || name.toLowerCase(Locale.ROOT).matches(".*\\.(exe|cmd|bat|com)$"))
            return List.of(name);
        return List.of(name + ".exe", name + ".cmd", name + ".bat", name + ".com", name);
    }

    /** Windows batch files require a command interpreter; native programs remain argument lists. */
    public static List<String> launchCommand(List<String> arguments) throws IOException {
        if (arguments.isEmpty()) throw new IOException("No command provided");
        var cmd = new ArrayList<>(arguments);
        Path executable = executable(cmd.getFirst());
        cmd.set(0, executable.toString());
        String name = executable.getFileName().toString().toLowerCase(Locale.ROOT);
        if (File.separatorChar != '\\' || !(name.endsWith(".cmd") || name.endsWith(".bat"))) return cmd;
        // Avoid cmd metacharacter expansion. Normal paths, spaces, build goals and -D options work.
        for (String argument : cmd)
            if (argument.matches("(?s).*[\\r\\n%!\"&|<>^].*"))
                throw new IOException("Unsupported shell metacharacter in Windows batch command. Use a native executable or terminal.");
        var wrapped = new ArrayList<String>();
        wrapped.add(System.getenv().getOrDefault("ComSpec", "cmd.exe"));
        wrapped.addAll(List.of("/d", "/v:off", "/c", "call"));
        wrapped.addAll(cmd);
        return wrapped;
    }

    private static boolean available(Path path) {
        return Files.isRegularFile(path) && Files.isExecutable(path);
    }
}
