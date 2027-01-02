package ch.framedev.config;

import com.google.gson.JsonParser;
import ch.framedev.extensions.ExtensionContext.ManagedArtifact;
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
    private static final Map<String, Object> INSTALL_LOCKS = new java.util.concurrent.ConcurrentHashMap<>();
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

    private static Path nativeExecutable(String id, String declared) {
        try {
            Path base = directory(id);
            var record = Files.readAllLines(base.resolve("native-active"));
            if (record.size() != 2 || !record.getFirst().equals(declared)) return null;
            Path path = ManagedToolDownloads.safe(base, record.get(1));
            if (Files.isRegularFile(path) && Files.isExecutable(path)
                    && path.toRealPath().startsWith(base.toRealPath())) return path;
        } catch (IOException | RuntimeException ignored) {}
        return null;
    }

    private static boolean override(List<String> command) {
        try { return Yaml.read(Yaml.HOME.resolve("executables.yml")).data().containsKey(command.getFirst()); }
        catch (Exception ignored) { return false; }
    }

    private static List<ManagedArtifact> artifacts(String id, List<ManagedArtifact> contributed) {
        return contributed.isEmpty() ? NativeServerCatalog.artifacts(id) : contributed;
    }

    private static boolean updateNative(String id, List<String> declared, List<ManagedArtifact> contributed) throws Exception {
        if (override(declared)) return false;
        if(ManagedXmlLanguageServer.defaultCommand(id,declared))return ManagedXmlLanguageServer.ensure(directory(id));
        String program = declared.getFirst();
        Path previous = nativeExecutable(id, program);
        if (previous == null) {
            try { Runners.executable(program); return false; }
            catch (IOException missing) { /* local install */ }
        }
        var selected = selectNative(id, artifacts(id, contributed));
        if (selected.isEmpty()) {
            if (ManagedToolchainServers.supports(id)) return ManagedToolchainServers.ensure(id, program);
            return false;
        }
        Path base = directory(id);
        Path exe = ManagedToolDownloads.install(selected.get(), base);
        if (exe.equals(previous)) return false;
        Path pointer = Files.createTempFile(base, "native-active-", ".tmp");
        Files.writeString(pointer, program + "\n" + base.relativize(exe) + "\n", StandardCharsets.UTF_8);
        try { Files.move(pointer, base.resolve("native-active"), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING); }
        catch (AtomicMoveNotSupportedException ex) { Files.move(pointer, base.resolve("native-active"), StandardCopyOption.REPLACE_EXISTING); }
        return true;
    }
    static Optional<ManagedArtifact> selectNative(String id, List<ManagedArtifact> candidates) throws IOException {
        var selected = ManagedToolDownloads.select(candidates);
        if (selected.isEmpty() && !candidates.isEmpty())
            throw new IOException("No verified managed " + id + " language server package for " +
                    ManagedToolDownloads.os() + "/" + ManagedToolDownloads.arch() +
                    ". Install a compatible executable and configure it in the Language server manager.");
        return selected;
    }

    public static List<String> command(String id, List<String> declared) {
        if (declared == null || declared.isEmpty()) return declared;
        try {
            var explicit = Yaml.read(Yaml.HOME.resolve("executables.yml"));
            if (explicit.data().containsKey(declared.getFirst())) return declared;
        } catch (Exception ignored) {}
        if(ch.framedev.editor.PropertiesLanguageServer.defaultCommand(id,declared))
            return ch.framedev.editor.PropertiesLanguageServer.command();
        if(ManagedXmlLanguageServer.defaultCommand(id,declared)){
            var managed=ManagedXmlLanguageServer.command(directory(id));if(!managed.isEmpty())return managed;
        }
        Path exe = nativeExecutable(id, declared.getFirst());
        if (exe == null) exe = ManagedToolchainServers.executable(id, declared.getFirst());
        if (exe == null) exe = executable(active(id), declared.getFirst());
        if (exe == null) return declared;
        var command = new ArrayList<>(declared);
        command.set(0, exe.toString());
        return List.copyOf(command);
    }

    // Prefer user-defined/global installations. Only install missing managed servers, or update
    // servers whose executable is inside Frame's own tools directory.
    public static synchronized boolean due(String id, List<String> declared, List<String> packages) {
        return due(id, declared, packages, List.of());
    }

    public static synchronized boolean due(String id, List<String> declared, List<String> packages,
                                            List<ManagedArtifact> contributed) {
        if (declared == null || declared.isEmpty() || !declared.getFirst().matches("[a-zA-Z0-9_.-]+")) return false;
        if (packages.isEmpty() && artifacts(id, contributed).isEmpty() && !ManagedToolchainServers.supports(id) && !ManagedXmlLanguageServer.defaultCommand(id,declared)) return false;
        try { packages.forEach(ManagedLanguageServers::spec); }
        catch (IllegalArgumentException ex) { return false; }
        String key = directory(id) + "|" + declared + "|" + packages + "|" + contributed;
        long now = System.currentTimeMillis();
        CHECKS.entrySet().removeIf(entry -> now - entry.getValue() >= DAY);
        if (now - CHECKS.getOrDefault(key, 0L) < DAY) return false;
        CHECKS.put(key, now);
        return true;
    }
    public static boolean update(String id, List<String> declared, List<String> packages) throws Exception {
        return update(id, declared, packages, List.of());
    }

    public static boolean update(String id, List<String> declared, List<String> packages, List<ManagedArtifact> contributed) throws Exception {
        Object lock = INSTALL_LOCKS.computeIfAbsent(directory(id).toString(), ignored -> new Object());
        synchronized (lock) {
            try { return updateInstalled(id, declared, packages, contributed); }
            catch (Exception failure) {
                String key = directory(id) + "|" + declared + "|" + packages + "|" + contributed;
                synchronized (ManagedLanguageServers.class) {
                    CHECKS.put(key, System.currentTimeMillis() - DAY + TimeUnit.MINUTES.toMillis(1));
                }
                throw failure;
            }
        }
    }

    private static boolean updateInstalled(String id, List<String> declared, List<String> packages, List<ManagedArtifact> contributed) throws Exception {
        if (declared == null || declared.isEmpty()) return false;
        if (packages.isEmpty()) return updateNative(id, declared, contributed);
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
                if (current == null) throw new IOException("Install the pinned version first");
                String output = npm(root, List.of("view", parts[0] + "@" + "~" + target, "version", "--json"));
                var json = JsonParser.parseString(output);
                String latest = json.isJsonArray() && !json.getAsJsonArray().isEmpty()
                        ? json.getAsJsonArray().get(json.getAsJsonArray().size()-1).getAsString()
                        : json.getAsString();
                if (latest.matches("[0-9]+\\.[0-9]+\\.[0-9]+")) target = latest;
            } catch (Exception unavailable) {
                // Preserve a newer compatible patch when metadata is unavailable, never ignore a new extension pin.
                if (compatiblePatch(current, target)) target = current;
            }
            desired.add(parts[0] + "@" + target);
            changed |= !Objects.equals(target, current);
        }
        if (!changed && executable(previous, declared.getFirst()) != null) {
            try {
                npm(root, List.of("ls", "--prefix", previous.toString(), "--all", "--omit=dev", "--json"));
                return false;
            } catch (Exception incomplete) { /* repair missing transitive packages in a new stage */ }
        }
        Path stage = Files.createTempDirectory(root, "server-");
        var args = new ArrayList<>(List.of("install", "--prefix", stage.toString(), "--ignore-scripts",
                "--no-audit", "--no-fund", "--save-exact"));
        args.addAll(desired);
        boolean activated = false;
        try {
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
        activated = true;
        return true;
        } finally {
            if (!activated) try (var paths = Files.walk(stage)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
            } catch (IOException cleanup) { /* keep the original install failure */ }
        }
    }

    static boolean compatiblePatch(String current, String pin) {
        if (current == null || !current.matches("[0-9]+\\.[0-9]+\\.[0-9]+")) return false;
        String[] a = current.split("\\."), b = pin.split("\\.");
        return b.length == 3 && a[0].equals(b[0]) && a[1].equals(b[1])
                && new java.math.BigInteger(a[2]).compareTo(new java.math.BigInteger(b[2])) >= 0;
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
        Process process = null;
        try {
            var command = new ArrayList<>(ManagedToolDownloads.npmCommand());
            command.addAll(args);
            DownloadProgress.phase("npm " + args.getFirst() + " (total size unknown)...");
            process = Platform.process(command).directory(root.toFile())
                    .redirectErrorStream(true).redirectOutput(log.toFile()).start();
            long limit = args.getFirst().equals("install") ? 300 : 90; // Cold package extraction on Windows can be slow.
            if (!process.waitFor(limit, TimeUnit.SECONDS)) {
                process.descendants().forEach(ProcessHandle::destroyForcibly);
                process.destroyForcibly();
                String tail = Files.size(log) <= 16 * 1024 * 1024 ? Files.readString(log) : "";
                throw new IOException("npm "+args.getFirst()+" timed out after "+limit+" seconds. "+tail.substring(Math.max(0,tail.length()-500)));
            }
            if (Files.size(log) > 16 * 1024 * 1024) throw new IOException("npm output exceeds safety limit");
            String output = Files.readString(log);
            if (process.exitValue() != 0) throw new IOException(output.substring(0, Math.min(500, output.length())));
            return output.strip();
        } finally {
            if (process != null && process.isAlive()) {
                process.descendants().forEach(ProcessHandle::destroyForcibly);
                process.destroyForcibly();
            }
            Files.deleteIfExists(log);
        }
    }
}
