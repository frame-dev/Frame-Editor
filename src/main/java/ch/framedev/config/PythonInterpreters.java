package ch.framedev.config;

import ch.framedev.editor.TextFileIO;
import com.google.gson.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;

/** Per-project interpreter choice, stored in Frame's own configuration. Probes execute off EDT. */
public final class PythonInterpreters {
    private PythonInterpreters() {}
    private static final Path FILE = Yaml.HOME.resolve("python-interpreters.yml");
    public record Selection(Path project, Path executable, String source, String problem) {
        public boolean usable() { return executable != null && problem == null; }
    }

    public static Path workspace(Path project, Path file) {
        Path dir = file == null ? project : file.toAbsolutePath().normalize().getParent();
        Path root = project == null ? dir : project.toAbsolutePath().normalize();
        if (dir == null) return root;
        if (root != null && dir.startsWith(root) && marker(root)) return root;
        for (Path p = dir; p != null; p = p.getParent()) {
            if (marker(p)) return p;
            if (p.equals(root)) break;
        }
        return root != null && dir.startsWith(root) ? root : dir;
    }
    private static boolean marker(Path dir) {
        return List.of(".venv", "venv", "pyrightconfig.json", "pyproject.toml", "requirements.txt")
                .stream().anyMatch(name -> Files.exists(dir.resolve(name)));
    }

    private static Yaml choices() throws IOException {
        return Files.exists(FILE) ? Yaml.read(FILE) : new Yaml(new LinkedHashMap<>());
    }
    public static synchronized Path configured(Path root) throws IOException {
        var settings = choices();
        Object value = settings.data().get(root.toAbsolutePath().normalize().toString());
        return value instanceof String path ? Path.of(path) : null;
    }
    public static synchronized void select(Path root, Path executable) throws IOException {
        var settings = choices();
        String key = root.toAbsolutePath().normalize().toString();
        if (executable == null) settings.data().remove(key);
        else settings.data().put(key, executable.toAbsolutePath().normalize().toString());
        Files.createDirectories(FILE.getParent());
        TextFileIO.write(FILE, settings.dump(), TextFileIO.version(FILE));
    }

    public static Path environmentExecutable(Path environment) {
        return environment.resolve(java.io.File.separatorChar == '\\' ? "Scripts/python.exe" : "bin/python");
    }

    private record ConfiguredEnvironment(String path, String name) {}
    private static ConfiguredEnvironment configuredEnvironment(Path root) throws IOException {
        Path json = root.resolve("pyrightconfig.json");
        if (Files.isRegularFile(json)) {
            JsonObject data = JsonParser.parseString(Files.readString(json)).getAsJsonObject();
            var venv = data.get("venv");
            var path = data.get("venvPath");
            if (venv != null && venv.isJsonPrimitive())
                return new ConfiguredEnvironment(path != null && path.isJsonPrimitive() ? path.getAsString() : ".", venv.getAsString());
            return null;
        }
        Path toml = root.resolve("pyproject.toml");
        if (!Files.isRegularFile(toml)) return null;
        boolean pyright = false;
        String name = null, path = ".";
        // Pyright's regular quoted [tool.pyright] values. Other settings remain with Pyright.
        var field = java.util.regex.Pattern.compile("^\\s*(venvPath|venv)\\s*=\\s*(['\"])(.*?)\\2\\s*(?:#.*)?$");
        for (String line : Files.readAllLines(toml)) {
            var trimmed = line.strip();
            if (trimmed.startsWith("[")) { pyright = trimmed.matches("\\[tool\\.pyright]\\s*(?:#.*)?"); continue; }
            if (!pyright) continue;
            var match = field.matcher(line);
            if (match.matches()) {
                if (match.group(1).equals("venv")) name = match.group(3); else path = match.group(3);
            }
        }
        return name == null ? null : new ConfiguredEnvironment(path,name);
    }

    public static Selection resolve(Path project, Path file) {
        if (javax.swing.SwingUtilities.isEventDispatchThread())
            throw new IllegalStateException("Interpreter validation requires a background thread");
        Path root = workspace(project, file);
        if (root == null) return new Selection(null,null,"None","Open a Python project first.");
        try {
            Path explicit = configured(root);
            var config = configuredEnvironment(root);
            Path projectEnv = config == null ? null : environmentExecutable(root.resolve(config.path()).resolve(config.name()).normalize());
            if (explicit != null) {
                if (projectEnv != null && !explicit.equals(projectEnv))
                    return new Selection(root, explicit, "Selected", "Pyright project configuration specifies " + projectEnv + ". Clear or align its venv/venvPath before selecting another interpreter.");
                return validate(root,explicit,"Selected");
            }
            if (projectEnv != null) return validate(root,projectEnv,"Pyright project configuration");
            for (String name : List.of(".venv","venv")) {
                Path environment = root.resolve(name);
                if (Files.isDirectory(environment)) return validate(root, environmentExecutable(environment),name);
            }
            Selection invalidSystem = null;
            for (String command : Platform.MAC || Platform.LINUX ? List.of("python3","python") : List.of("python","python3")) {
                try {
                    Path executable = Runners.executable(command);
                    if (executable.toString().toLowerCase(Locale.ROOT).contains("microsoft\\windowsapps")) continue;
                    var candidate = validate(root, executable, "System");
                    if (candidate.usable()) return candidate;
                    invalidSystem = candidate;
                } catch (IOException missing) {}
            }
            Path managed = ManagedPython.available();
            if (managed != null) return validate(root,managed,"Frame-managed Python");
            if (invalidSystem != null) return invalidSystem;
            return new Selection(root,null,"None","Python interpreter not found. Install Python or select its executable in Language Extensions.");
        } catch (Exception failure) {
            return new Selection(root,null,"Configuration","Check Python project settings: " + Objects.toString(failure.getMessage(), failure.toString()));
        }
    }
    public static Selection validate(Path root, Path executable, String source) {
        if (javax.swing.SwingUtilities.isEventDispatchThread())
            throw new IllegalStateException("Interpreter validation requires a background thread");
        Path path = executable.toAbsolutePath().normalize();
        if (!Files.isRegularFile(path))
            return new Selection(root,path,source,"Interpreter is missing: " + path + ". Recreate its environment or select a working interpreter.");
        Process process = null;
        try {
            process = new ProcessBuilder(path.toString(), "-I", "-c", "import sys, encodings; print(sys.executable)")
                    .redirectErrorStream(true).start();
            Process child = process;
            var output = new java.util.concurrent.FutureTask<String>(() -> new String(child.getInputStream().readNBytes(4096), java.nio.charset.StandardCharsets.UTF_8));
            Thread.startVirtualThread(output);
            if (!process.waitFor(8, TimeUnit.SECONDS)) throw new IOException("Interpreter validation timed out");
            if (process.exitValue() != 0) throw new IOException(output.get(1,TimeUnit.SECONDS).strip());
            return new Selection(root,path,source,null);
        } catch (Exception failure) {
            if (failure instanceof InterruptedException) Thread.currentThread().interrupt();
            return new Selection(root,path,source,"Python interpreter cannot start: " + path
                    + ". Repair/recreate the environment or select another interpreter. " + Objects.toString(failure.getMessage(),failure.toString()));
        } finally {
            if (process != null && process.isAlive()) process.destroyForcibly();
        }
    }

    public static Map<String,Object> pythonSettings(Selection selection) {
        return selection != null && selection.executable() != null
                ? Map.of("pythonPath",selection.executable().toString()) : Map.of();
    }
}
