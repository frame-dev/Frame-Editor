package ch.framedev.config;

import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;

/** Isolated, versioned npm language servers. Never changes global npm or a running server. */
public final class ManagedLanguageServers {
    private ManagedLanguageServers() {}
    private static Path root() { return Yaml.HOME.resolveSibling("tools").resolve("managed-lsp"); }
    private static final Map<String, Long> CHECKS = new HashMap<>();
    private static final long DAY = TimeUnit.DAYS.toMillis(1);

    static String[] spec(String value) {
        if (!value.matches("(?:@[a-z0-9_.-]+/)?[a-z0-9_.-]+@[0-9]+\\.[0-9]+\\.[0-9]+"))
            throw new IllegalArgumentException("Expected a pinned npm package: " + value);
        int at = value.lastIndexOf('@');
        return new String[]{value.substring(0, at), value.substring(at + 1)};
    }

    private static Path directory(String id) {
        if (!id.matches("[a-z0-9_-]+")) throw new IllegalArgumentException("Invalid language ID");
        return root().resolve(id);
    }

    private static Path active(String id) {
        Path root = directory(id);
        try {
            String child = Files.readString(root.resolve("active")).strip();
            if (child.matches("server-[a-zA-Z0-9-]+")) {
                Path path = root.resolve(child);
                if (Files.isDirectory(path)) return path;
            }
        } catch (IOException ignored) {}
        return null;
    }

    private static Path executable(Path install, String name) {
        if (install == null || !name.matches("[a-zA-Z0-9_.-]+")) return null;
        Path bin = install.resolve("node_modules/.bin");
        for (String suffix : java.io.File.separatorChar == 92 ? List.of(".cmd", ".exe", ".bat", "") : List.of("")) {
            try { return Runners.executable(bin.resolve(name + suffix).toString()); }
            catch (IOException ignored) {}
        }
        return null;
    }

    public static List<String> command(String id, List<String> declared) {
        if (declared == null || declared.isEmpty()) return declared;
        try {
            var explicit = Yaml.read(Yaml.HOME.resolve("executables.yml"));
            if (explicit.data().containsKey(declared.getFirst())) return declared;
        } catch (Exception ignored) {}
        Path exe = executable(active(id), declared.getFirst());
        if (exe == null) return declared;
        var command = new ArrayList<>(declared);
        command.set(0, exe.toString());
        return List.copyOf(command);
    }

    // Prefer user-defined/global installations. Only install missing managed servers, or update
    // servers whose executable is inside Frame's own tools directory.
    public static synchronized boolean due(String id, List<String> declared, List<String> packages) {
        if (declared == null || declared.isEmpty() || packages.isEmpty() || !declared.getFirst().matches("[a-zA-Z0-9_.-]+")) return false;
        try { packages.forEach(ManagedLanguageServers::spec); }
        catch (IllegalArgumentException ex) { return false; }
        if (System.currentTimeMillis() - CHECKS.getOrDefault(id, 0L) < DAY) return false;
        CHECKS.put(id, System.currentTimeMillis());
        return true;
    }

    public static boolean update(String id, List<String> declared, List<String> packages) throws Exception {
        try {
            if (Yaml.read(Yaml.HOME.resolve("executables.yml")).data().containsKey(declared.getFirst())) return false;
        } catch (Exception ignored) {}
        Path previous = active(id);
        if (previous == null) {
            try {
                Path exe = Runners.executable(declared.getFirst());
                if (!exe.toAbsolutePath().normalize().startsWith(Runners.NODE_BIN.toAbsolutePath().normalize()))
                    return false;
                previous = Runners.NODE_BIN.getParent().getParent();
            } catch (IOException missing) { /* install into a separate Frame-owned directory */ }
        }
        Path root = directory(id);
        Files.createDirectories(root);
        var desired = new ArrayList<String>();
        boolean changed = false;
        for (String pkg : packages) {
            String[] parts = spec(pkg);
            String current = version(previous, parts[0]);
            String target = parts[1];
            // Only automatically update within the tested minor release. A new extension may
            // intentionally change the pin, including a new major version.
            try {
                String output = npm(root, List.of("view", parts[0] + "@" + "~" + target, "version", "--json"));
                var json = JsonParser.parseString(output);
                String latest = json.isJsonArray() && !json.getAsJsonArray().isEmpty()
                        ? json.getAsJsonArray().get(json.getAsJsonArray().size()-1).getAsString()
                        : json.getAsString();
                if (latest.matches("[0-9]+\\.[0-9]+\\.[0-9]+")) target = latest;
            } catch (Exception unavailable) {
                if (current != null) target = current;
            }
            desired.add(parts[0] + "@" + target);
            changed |= !Objects.equals(target, current);
        }
        if (!changed && executable(previous, declared.getFirst()) != null) return false;
        Path stage = Files.createTempDirectory(root, "server-");
        var args = new ArrayList<>(List.of("install", "--prefix", stage.toString(), "--ignore-scripts",
                "--no-audit", "--no-fund", "--save-exact"));
        args.addAll(desired);
        npm(root, args);
        if (executable(stage, declared.getFirst()) == null) throw new IOException("Updated server executable missing");
        for (String expected : desired) {
            var parsed = spec(expected);
            if (!parsed[1].equals(version(stage, parsed[0]))) throw new IOException("Package version mismatch: " + expected);
        }
        Path pointer = Files.createTempFile(root, "active-", ".tmp");
        Files.writeString(pointer, stage.getFileName().toString(), StandardCharsets.UTF_8);
        try { Files.move(pointer, root.resolve("active"), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING); }
        catch (AtomicMoveNotSupportedException ex) { Files.move(pointer, root.resolve("active"), StandardCopyOption.REPLACE_EXISTING); }
        return true;
    }

    private static String version(Path root, String name) {
        if (root == null) return null;
        try {
            return JsonParser.parseString(Files.readString(root.resolve("node_modules").resolve(name).resolve("package.json")))
                    .getAsJsonObject().get("version").getAsString();
        } catch (Exception ex) { return null; }
    }

    private static String npm(Path root, List<String> args) throws Exception {
        Path log = Files.createTempFile(root, "npm-", ".log");
        try {
            var command = new ArrayList<>(List.of("npm"));
            command.addAll(args);
            Process process = Platform.process(command).directory(root.toFile())
                    .redirectErrorStream(true).redirectOutput(log.toFile()).start();
            if (!process.waitFor(90, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                throw new IOException("npm timed out");
            }
            String output = Files.readString(log);
            if (process.exitValue() != 0) throw new IOException(output.substring(0, Math.min(500, output.length())));
            return output.strip();
        } finally { Files.deleteIfExists(log); }
    }
}
