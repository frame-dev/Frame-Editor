package ch.framedev.config;

import ch.framedev.extensions.ExtensionContext.ManagedArtifact;
import java.io.*;
import java.net.URI;
import java.net.http.*;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.security.*;
import java.time.Duration;
import java.util.*;
import java.util.zip.*;
import org.apache.commons.compress.archivers.tar.*;
import org.apache.commons.compress.archivers.sevenz.*;
import org.tukaani.xz.XZInputStream;

/** Verified, platform-specific tools installed without modifying the system or global PATH. */
public final class ManagedToolDownloads {
    private static final String NODE = "24.13.0";
    private static final long DOWNLOAD_LIMIT = 768L * 1024 * 1024;
    private static final long EXTRACT_LIMIT = 3L * 1024 * 1024 * 1024;
    private ManagedToolDownloads() {}

    public static Path toolsRoot() { return Yaml.HOME.resolveSibling("tools").toAbsolutePath().normalize(); }
    public static String os() {
        return Platform.MAC ? "macos" : Platform.LINUX ? "linux"
                : File.separatorChar == 92 ? "windows" : "unsupported";
    }
    public static String arch() {
        return switch (System.getProperty("os.arch", "").toLowerCase(Locale.ROOT)) {
            case "amd64", "x86_64", "x64" -> "x64";
            case "aarch64", "arm64" -> "arm64";
            default -> "unsupported";
        };
    }

    public static Optional<ManagedArtifact> select(List<ManagedArtifact> artifacts) {
        return artifacts.stream().filter(a -> a.os().equals(os()) && a.arch().equals(arch())).findFirst()
                .or(() -> artifacts.stream().filter(a -> a.os().equals(os()) && a.arch().equals("any")).findFirst());
    }

    private record DownloadSpec(String os, String arch, String url, String digest, String executable, String algorithm) {
        static DownloadSpec sha256(ManagedArtifact artifact) {
            return new DownloadSpec(artifact.os(), artifact.arch(), artifact.url(), artifact.sha256(), artifact.executable(), "SHA-256");
        }
    }

    public static Path available(ManagedArtifact artifact, Path base) {
        return available(DownloadSpec.sha256(artifact), base);
    }

    /** Official Microsoft SDK release metadata supplies SHA-512, not SHA-256. */
    public static Path availableSha512(String os, String arch, String url, String sha512, String executable, Path base) {
        return available(new DownloadSpec(os, arch, url, sha512, executable, "SHA-512"), base);
    }

    private static Path available(DownloadSpec artifact, Path base) {
        try {
            validate(artifact);
            Path folder = base.resolve(packageName(artifact, base));
            Path executable = safe(folder, artifact.executable());
            if (Files.isRegularFile(folder.resolve(".frame-verified"), LinkOption.NOFOLLOW_LINKS)
                    && Files.readString(folder.resolve(".frame-verified")).equalsIgnoreCase(artifact.digest())
                    && Files.isRegularFile(executable, LinkOption.NOFOLLOW_LINKS)
                    && Files.isExecutable(executable) && folder.toRealPath().startsWith(base.toRealPath())
                    && executable.toRealPath().startsWith(folder.toRealPath()))
                return executable;
        } catch (Exception ignored) {}
        return null;
    }

    public static Path install(ManagedArtifact artifact, Path base) throws Exception {
        return install(DownloadSpec.sha256(artifact), base);
    }

    public static Path installSha512(String os, String arch, String url, String sha512, String executable, Path base) throws Exception {
        return install(new DownloadSpec(os, arch, url, sha512, executable, "SHA-512"), base);
    }

    @SuppressWarnings("try") // Holding the inter-process installation lock is the purpose of this resource.
    private static synchronized Path install(DownloadSpec artifact, Path base) throws Exception {
        validate(artifact);
        base = base.toAbsolutePath().normalize();
        Path tools = toolsRoot();
        if (!base.startsWith(tools) || base.equals(tools)) throw new IOException("Tool installation outside Frame tools");
        Files.createDirectories(base);
        if (!base.toRealPath().startsWith(tools.toRealPath())) throw new IOException("Tool path escapes Frame tools");
        try (var channel = FileChannel.open(base.resolve("install.lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
                var lock = channel.lock()) {
            Path existing = available(artifact, base);
            if (existing != null) return existing;
            Path target = base.resolve(packageName(artifact, base));
            if (Files.exists(target)) throw new IOException("Managed tool folder is incomplete: " + target);
            Path stage = Files.createTempDirectory(base, "install-");
            try {
                Path archive = stage.resolve("download");
                Path payload = Files.createDirectory(stage.resolve("payload"));
                download(artifact, archive);
                DownloadProgress.phase("Extracting verified package...");
                String name = URI.create(artifact.url()).getPath().toLowerCase(Locale.ROOT);
                if (name.endsWith(".zip")) {
                    try (var zip = new ZipInputStream(Files.newInputStream(archive))) {
                        long[] total = {0};
                        for (ZipEntry entry; (entry = zip.getNextEntry()) != null;) {
                            Path out = safe(payload, entry.getName());
                            if (entry.isDirectory()) Files.createDirectories(out);
                            else writeEntry(zip, out, total);
                            zip.closeEntry();
                        }
                    }
                } else if (name.endsWith(".7z")) {
                    extractSevenZ(archive, payload);
                } else if (name.endsWith(".tar.gz") || name.endsWith(".tgz") || name.endsWith(".tar.xz")) {
                    try (var raw = Files.newInputStream(archive);
                            var compressed = name.endsWith(".xz") ? new XZInputStream(raw) : new GZIPInputStream(raw);
                            var tar = new TarArchiveInputStream(compressed)) {
                        long[] total = {0};
                        for (TarArchiveEntry entry; (entry = tar.getNextEntry()) != null;) {
                            Path out = safe(payload, entry.getName());
                            if (entry.isDirectory()) { Files.createDirectories(out); continue; }
                            // Do not follow archive links. Official Node's npm CLI is called directly.
                            if (!entry.isFile() || entry.isSymbolicLink() || entry.isLink()) continue;
                            writeEntry(tar, out, total);
                            if ((entry.getMode() & 0111) != 0) out.toFile().setExecutable(true);
                        }
                    }
                } else if (name.endsWith(".gz")) {
                    try (var in = new GZIPInputStream(Files.newInputStream(archive))) {
                        writeEntry(in, safe(payload, artifact.executable()), new long[]{0});
                    }
                } else {
                    Path out = safe(payload, artifact.executable());
                    Files.createDirectories(out.getParent());
                    Files.copy(archive, out);
                }
                Path exe = safe(payload, artifact.executable());
                if (!Files.isRegularFile(exe, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Managed server executable not in archive: " + artifact.executable());
                if (!exe.toFile().setExecutable(true) && !Files.isExecutable(exe))
                    throw new IOException("Cannot make managed server executable: " + exe);
                Files.writeString(payload.resolve(".frame-verified"), artifact.digest());
                try { Files.move(payload, target, StandardCopyOption.ATOMIC_MOVE); }
                catch (AtomicMoveNotSupportedException ex) { Files.move(payload, target); }
                return safe(target, artifact.executable());
            } finally {
                try (var paths = Files.walk(stage)) {
                    for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
                }
            }
        }
    }

    /** Extract portable upstream 7-Zip tool archives without invoking an external extractor. */
    static void extractSevenZ(Path archive, Path payload) throws IOException {
        try (var seven = SevenZFile.builder().setPath(archive).setMaxMemoryLimitKiB(256 * 1024).get()) {
            long[] total = {0};
            int entries = 0;
            for (SevenZArchiveEntry entry; (entry = seven.getNextEntry()) != null;) {
                if (++entries > 100_000 || entry.isAntiItem()) throw new IOException("Invalid managed 7-Zip archive");
                Path out = safe(payload, entry.getName());
                if (entry.isDirectory()) { Files.createDirectories(out); continue; }
                if (entry.getSize() < 0 || entry.getSize() > EXTRACT_LIMIT - total[0])
                    throw new IOException("Managed package exceeds extraction limit");
                // Write only ordinary files, never materialize archive links or metadata.
                writeEntry(new InputStream() {
                    @Override public int read() throws IOException { return seven.read(); }
                    @Override public int read(byte[] data, int offset, int length) throws IOException {
                        return seven.read(data, offset, length);
                    }
                }, out, total);
            }
        }
    }

    static Path safe(Path root, String name) throws IOException {
        if (name == null || name.isBlank() || name.contains(":") || name.contains("\0")) throw new IOException("Invalid archive entry");
        String normalized = name.replace('\\','/');
        Path out = root.resolve(normalized).normalize();
        if (normalized.startsWith("/") || !out.startsWith(root) ||
                (out.equals(root) && !normalized.equals(".") && !normalized.equals("./")))
            throw new IOException("Archive path escapes tools: " + name);
        return out;
    }

    private static String packageName(DownloadSpec artifact, Path base) {
        return packageName(artifact.os(), artifact.algorithm(), artifact.digest(), base, artifact.executable());
    }

    static String packageName(String os, String algorithm, String hash, Path base, String executable) {
        // Preserve normal existing package names. For deeply nested Windows profiles leave
        // headroom for helper executables in adjacent resource directories: Java can read
        // extended-length files that CreateProcess cannot launch. The complete verified
        // digest still lives in the marker; a compact-name collision fails closed.
        String digest = hash.toLowerCase(Locale.ROOT);
        String normal = "package-" + (algorithm.equals("SHA-512") ? digest.substring(0, 48) : digest);
        if (os.equals("windows") && (executable.startsWith("rubyinstaller-") || base.resolve(normal).resolve(executable).toAbsolutePath().toString().length() > 230))
            return "p-" + digest.substring(0, 24);
        return normal;
    }
    private static void validate(DownloadSpec artifact) throws IOException {
        if (!artifact.os().equals(os()) || !(artifact.arch().equals(arch()) || artifact.arch().equals("any")))
            throw new IOException("Managed download is not compatible with this platform");
        URI uri;
        try { uri = URI.create(artifact.url()); }
        catch (IllegalArgumentException e) { throw new IOException("Invalid managed download URL", e); }
        if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null || uri.getUserInfo() != null
                || uri.getFragment() != null || !artifact.digest().matches(artifact.algorithm().equals("SHA-512") ? "(?i)[0-9a-f]{128}" : "(?i)[0-9a-f]{64}"))
            throw new IOException("A managed download requires an HTTPS URL and pinned " + artifact.algorithm());
        Path relative = safe(Path.of("frame-tool-check").toAbsolutePath(), artifact.executable());
        if (relative.getFileName() == null) throw new IOException("Invalid managed executable");
    }

    /** Verify a non-executable upstream package (e.g. a gem) before package-manager installation. */
    static void fetchPinned(String url, String sha256, Path destination) throws Exception {
        Path target = destination.toAbsolutePath().normalize();
        Path tools = toolsRoot().toRealPath();
        if (!target.getParent().toRealPath().startsWith(tools) || Files.exists(target, LinkOption.NOFOLLOW_LINKS))
            throw new IOException("Invalid managed package destination");
        var spec = new DownloadSpec(os(), arch(), url, sha256, target.getFileName().toString(), "SHA-256");
        validate(spec);
        download(spec, target);
    }

    private static void download(DownloadSpec artifact, Path archive) throws Exception {
        var client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(20)).followRedirects(HttpClient.Redirect.NORMAL).build();
        var request = HttpRequest.newBuilder(URI.create(artifact.url())).timeout(Duration.ofMinutes(4))
                .header("User-Agent", "Frame-Editor").GET().build();
        var reply = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
        var deadline = java.util.concurrent.Executors.newSingleThreadScheduledExecutor(task -> {
            Thread thread = new Thread(task, "Frame managed download timeout"); thread.setDaemon(true); return thread;
        });
        var timeout = deadline.schedule(() -> { try { reply.body().close(); } catch (IOException ignored) {} },
                4, java.util.concurrent.TimeUnit.MINUTES);
        try (var in = reply.body()) {
            if (reply.statusCode() != 200) throw new IOException("Managed download returned HTTP " + reply.statusCode());
            var digest = MessageDigest.getInstance(artifact.algorithm());
            long count = 0;
            var meter = DownloadProgress.begin(reply.headers().firstValueAsLong("Content-Length").orElse(-1));
            try (var out = Files.newOutputStream(archive)) {
                byte[] bytes = new byte[65536];
                for (int n; (n = in.read(bytes)) >= 0;) {
                    count += n;
                    if (count > DOWNLOAD_LIMIT) throw new IOException("Managed download exceeds size limit");
                    digest.update(bytes, 0, n);
                    out.write(bytes, 0, n);
                    meter.update(count);
                }
            }
            meter.finish(count);
            DownloadProgress.phase("Verifying checksum...");
            if (!HexFormat.of().formatHex(digest.digest()).equalsIgnoreCase(artifact.digest()))
                throw new IOException("Managed download " + artifact.algorithm() + " verification failed");
        } finally { timeout.cancel(false); deadline.shutdownNow(); }
    }

    private static void writeEntry(InputStream in, Path out, long[] total) throws IOException {
        Files.createDirectories(out.getParent());
        try (var output = Files.newOutputStream(out, StandardOpenOption.CREATE_NEW)) {
            byte[] bytes = new byte[65536];
            for (int n; (n = in.read(bytes)) >= 0;) {
                total[0] += n;
                if (total[0] > EXTRACT_LIMIT) throw new IOException("Managed package exceeds extraction limit");
                output.write(bytes, 0, n);
            }
        }
    }

    static ManagedArtifact nodeArtifact() {
        String arch = arch(), os = os();
        String suffix = switch (os) { case "windows" -> "win-" + arch; case "macos" -> "darwin-" + arch; default -> os + "-" + arch; };
        String digest = switch (suffix) {
            case "win-x64" -> "ca2742695be8de44027d71b3f53a4bdb36009b95575fe1ae6f7f0b5ce091cb88";
            case "win-arm64" -> "92b9f9b0c0c123e11e4afc535f0ec19cd987465eea506427553a49971364158a";
            case "linux-x64" -> "6223aad1a81f9d1e7b682c59d12e2de233f7b4c37475cd40d1c89c42b737ffa8";
            case "linux-arm64" -> "0f6d40b94c6a2eb6b4c240ffc8b9fd3ada7ab044c177dd413c06e1ef9a63f081";
            case "darwin-x64" -> "6f03c1b48ddbe1b129a6f8038be08e0899f05f17185b4d3e4350180ab669a7f3";
            case "darwin-arm64" -> "d595961e563fcae057d4a0fb992f175a54d97fcc4a14dc2d474d92ddeea3b9f8";
            default -> null;
        };
        if (digest == null) return null;
        String prefix = "node-v" + NODE + "-" + suffix;
        boolean windows = os.equals("windows");
        return new ManagedArtifact(os, arch, "https://nodejs.org/dist/v" + NODE + "/" + prefix
                + (windows ? ".zip" : ".tar.gz"), digest, prefix + (windows ? "/node.exe" : "/bin/node"));
    }

    static Path nodeBin() {
        ManagedArtifact artifact = nodeArtifact();
        Path node = artifact == null ? null : available(artifact, toolsRoot().resolve("node-runtime"));
        return node == null ? null : node.getParent();
    }

    static List<String> npmCommand() throws Exception {
        // Keep npm paired with Frame-local Node if it was provisioned already. A stale or
        // inherited host npm (e.g. Windows npm through WSL PATH) is not the managed runtime.
        if (nodeBin() != null) return managedNpmCommand();
        // Otherwise prefer a user's working Node/npm; install the official local runtime if missing.
        try {
            Runners.executable("node");
            return List.of(Runners.executable("npm").toString());
        } catch (IOException missing) {
            return managedNpmCommand();
        }
    }
    static List<String> managedNpmCommand() throws Exception {
        ManagedArtifact artifact = nodeArtifact();
        if (artifact == null) throw new IOException("Node.js not available for this OS/architecture");
        Path node = install(artifact, toolsRoot().resolve("node-runtime"));
        Path cli = node.getParent().resolve(os().equals("windows") ? "node_modules/npm/bin/npm-cli.js"
                : "../lib/node_modules/npm/bin/npm-cli.js").normalize();
        if (!Files.isRegularFile(cli)) throw new IOException("Managed Node runtime has no npm CLI");
        if (!os().equals("windows")) ensureNodeLaunchers(node.getParent());
        return List.of(node.toString(), cli.toString());
    }
    /** Recreate only known Node npm/npx launchers, not arbitrary archive symlinks. */
    static synchronized void ensureNodeLaunchers(Path bin) throws IOException {
        for (String command : List.of("npm", "npx")) {
            Path launcher = bin.resolve(command);
            if (Files.isRegularFile(launcher, LinkOption.NOFOLLOW_LINKS) && Files.isExecutable(launcher)) continue;
            Path cli = bin.resolve("../lib/node_modules/npm/bin/" + command + "-cli.js").normalize();
            if (!Files.isRegularFile(cli, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Managed Node runtime has no " + command + " CLI");
            String script = "#!/bin/sh\nbase=$(CDPATH= cd -- \"$(dirname -- \"$0\")\" && pwd) || exit 1\nexec \"$base/node\" \"$base/../lib/node_modules/npm/bin/" + command + "-cli.js\" \"$@\"\n";
            Path temp = Files.createTempFile(bin, ".frame-node-", ".sh");
            try {
                Files.writeString(temp, script);
                if (!temp.toFile().setExecutable(true)) throw new IOException("Cannot enable local " + command + " launcher");
                Files.move(temp, launcher, StandardCopyOption.REPLACE_EXISTING);
            } finally { Files.deleteIfExists(temp); }
        }
    }
}
