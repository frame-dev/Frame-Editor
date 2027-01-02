package ch.framedev.config;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import com.google.gson.JsonParser;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

class ManagedToolchainServersTest {
    @Test void rubyStageIsCompactAndDoesNotReplaceExistingStages(@TempDir Path base) throws Exception {
        Path first=ManagedToolchainServers.createStage(base,"ruby");
        Path second=ManagedToolchainServers.createStage(base,"ruby");
        assertNotEquals(first,second);
        assertTrue(Files.isDirectory(first));
        assertTrue(Files.isDirectory(second));
        if (File.separatorChar == '\\') {
            assertEquals(15,first.getFileName().toString().length());
            assertTrue(first.getFileName().toString().matches("server-[a-f0-9]{8}"));
        }
    }
    @TempDir Path root;

    @Test void exactSupportedCommandsAndOfficialArchives() {
        for (String id : List.of("go","ruby","csharp","dart","swift")) assertTrue(ManagedToolchainServers.supports(id));
        assertFalse(ManagedToolchainServers.supports(null));
        assertFalse(ManagedToolchainServers.supports("../go"));
        assertFalse(ManagedToolchainServers.supports("javascript"));
        assertNull(ManagedToolchainServers.executable("go", "unexpected"));
        for (String os : List.of("windows","linux","macos")) for (String arch : List.of("x64","arm64")) {
            var go = ManagedToolchainServers.goArtifact(os, arch);
            var dart = ManagedToolchainServers.dartArtifact(os, arch);
            var dotnet = ManagedToolchainServers.dotnetArtifact(os, arch);
            assertNotNull(dotnet);
            assertEquals(os, dotnet.os());
            assertEquals(arch, dotnet.arch());
            assertTrue(dotnet.url().startsWith("https://builds.dotnet.microsoft.com/dotnet/Sdk/" + ManagedToolchainServers.DOTNET));
            assertTrue(dotnet.sha512().matches("[0-9a-f]{128}"));
            assertEquals("dotnet" + (os.equals("windows") ? ".exe" : ""), dotnet.executable());
            assertNotNull(go);
            assertNotNull(dart);
            assertEquals(os, go.os());
            assertEquals(arch, go.arch());
            assertTrue(go.url().startsWith("https://go.dev/dl/go" + ManagedToolchainServers.GO_VERSION));
            assertTrue(dart.url().startsWith("https://storage.googleapis.com/dart-archive/channels/stable/release/"
                    + ManagedToolchainServers.DART));
            assertTrue(go.sha256().matches("[0-9a-f]{64}"));
            assertTrue(dart.sha256().matches("[0-9a-f]{64}"));
            assertEquals("go/bin/go" + (os.equals("windows") ? ".exe" : ""), go.executable());
            assertEquals("dart-sdk/bin/dart" + (os.equals("windows") ? ".exe" : ""), dart.executable());
        }
        assertNull(ManagedToolchainServers.goArtifact("unsupported","x64"));
        assertNull(ManagedToolchainServers.dartArtifact("linux","unsupported"));
        assertNull(ManagedToolchainServers.dotnetArtifact("unsupported", "x64"));
        assertEquals(11, ManagedToolchainServers.usableDotnet("11.0.101 [sdk]", "Microsoft.NETCore.App 11.0.1 [runtime]"));
        assertEquals(0, ManagedToolchainServers.usableDotnet("11.0.101 [sdk]", "Microsoft.NETCore.App 10.0.1 [runtime]"));
        assertEquals("0.30.0", ManagedToolchainServers.csharpPin(11));
        assertEquals("0.28.0", ManagedToolchainServers.csharpPin(10));
        assertNull(ManagedToolchainServers.csharpPin(7));
    }

    @Test void pinnedPortableRubyAndExplicitRuntimeSelection() throws Exception {
        for (String arch : List.of("x64", "arm64")) {
            var artifact = ManagedToolchainServers.rubyArtifact("windows", arch);
            assertNotNull(artifact);
            String prefix = "rubyinstaller-" + ManagedToolchainServers.RUBY_INSTALLER + "-" + (arch.equals("arm64") ? "arm" : arch);
            assertEquals("windows", artifact.os()); assertEquals(arch, artifact.arch());
            assertEquals("https://github.com/oneclick/rubyinstaller2/releases/download/RubyInstaller-" +
                    ManagedToolchainServers.RUBY_INSTALLER + "/" + prefix + ".7z", artifact.url());
            assertTrue(artifact.sha256().matches("[0-9a-f]{64}"));
            assertEquals(prefix + "/bin/ruby.exe", artifact.executable());
        }
        assertNull(ManagedToolchainServers.rubyArtifact("linux", "x64"));
        assertNull(ManagedToolchainServers.rubyArtifact("windows", "x86"));
        Path selected = root.resolve("custom-ruby");
        assertEquals(selected, ManagedToolchainServers.rubyRuntime(selected)); // never replace an explicit runtime
    }
    @Test void nativeLauncherForwardsArgumentsAndPreservesPaths() throws Exception {
        Path stage = Files.createDirectory(root.resolve("stage with spaces"));
        Path java = Runners.executable("java");
        ManagedToolchainServers.launcher(stage, "server", List.of(java.toString()),
                Map.of("FRAME_TEST_ENV","value with spaces"), java.getParent(), List.of(java));
        Path launcher = stage.resolve("server" + (File.separatorChar == '\\' ? ".cmd" : ""));
        assertTrue(Files.isExecutable(launcher));
        assertEquals(List.of(java.toAbsolutePath().normalize().toString()), Files.readAllLines(stage.resolve("targets")));
        Process child = Platform.process(List.of(launcher.toString(), "-version")).directory(stage.toFile())
                .redirectErrorStream(true).start();
        assertTrue(child.waitFor(20, TimeUnit.SECONDS));
        String text = new String(child.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertEquals(0, child.exitValue(), text);
        assertTrue(text.toLowerCase(Locale.ROOT).contains("version"), text);
        assertThrows(IOException.class, () -> ManagedToolchainServers.launcher(stage, "missing",
                List.of("missing"), Map.of(), null, List.of(stage.resolve("nonexistent"))));
        assertThrows(IOException.class, () -> ManagedToolchainServers.batch("bad\npath"));
        assertThrows(IOException.class, () -> ManagedToolchainServers.shell("bad\npath"));
        assertEquals("'a'\"'\"'b'", ManagedToolchainServers.shell("a'b"));
        assertEquals("100%%", ManagedToolchainServers.batch("100%"));
    }

    /**
     * Optional real package/protocol smoke, not run by ordinary unit tests.
     * java -cp <test classpath> ch.framedev.config.ManagedToolchainServersTest <isolated-home> ruby csharp go dart
     */
    public static void main(String[] args) throws Exception {
        if (args.length < 2) throw new IllegalArgumentException("isolated home and language IDs required");
        Path home = Path.of(args[0]).toAbsolutePath().normalize();
        Files.createDirectories(home);
        System.setProperty("user.home", home.toString());
        var failures = new ArrayList<Exception>();
        for (String id : Arrays.copyOfRange(args, 1, args.length)) {
            if (id.equals("ruby-portable")) {
                // Explicit isolated smoke deliberately bypasses the host Ruby resolver, exercising fresh-OS fallback.
                Path ruby = ManagedToolchainServers.rubyRuntime(null);
                if (!ruby.startsWith(ManagedToolDownloads.toolsRoot())) throw new IOException("Ruby outside Frame tools");
                Path stage = Files.createTempDirectory(Files.createDirectories(ManagedToolDownloads.toolsRoot().resolve("ruby-portable-smoke")), "server-");
                ManagedToolchainServers.installRuby(stage, null, ruby);
                Path project = Files.createTempDirectory(home, "project-portable-ruby-");
                Files.writeString(project.resolve("demo.rb"), "class Demo\n  def value\n    1\n  end\nend\n");
                Path exe = stage.resolve("ruby-lsp" + (File.separatorChar == '\\' ? ".cmd" : ""));
                initialize(List.of(exe.toString()), project);
                System.out.println("MANAGED PORTABLE RUBY + LSP FRESH RUNTIME VERIFIED");
                continue;
            }
            try {
                String command = switch (id) {
                    case "ruby" -> "ruby-lsp";
                    case "csharp" -> "csharp-ls";
                    case "go" -> "gopls";
                    case "dart" -> "dart";
                    default -> throw new IllegalArgumentException(id);
                };
                System.out.println("INSTALL " + id);
                boolean changed = ManagedToolchainServers.ensure(id, command);
                Path exe = ManagedToolchainServers.executable(id, command);
                if (exe == null) throw new IOException("Missing managed executable: " + id);
                if (!changed) System.out.println("Using verified existing isolated installation");
                if (ManagedToolchainServers.ensure(id, command)) throw new IOException("Repeated install unexpectedly replaced active server");
                Path project = Files.createTempDirectory(home, "project-" + id + "-");
                switch (id) {
                    case "go" -> {
                        Files.writeString(project.resolve("go.mod"), "module example.org/frameverify\n\ngo 1.27.0\n");
                        Files.writeString(project.resolve("main.go"), "package main\nfunc main() {}\n");
                    }
                    case "csharp" -> {
                        Files.writeString(project.resolve("Demo.csproj"), "<Project Sdk=\"Microsoft.NET.Sdk\"><PropertyGroup><TargetFramework>net11.0</TargetFramework></PropertyGroup></Project>");
                        Files.writeString(project.resolve("Class1.cs"), "public class Demo { public int Number => 1; }\n");
                    }
                    case "ruby" -> Files.writeString(project.resolve("demo.rb"), "class Demo\n  def value\n    1\n  end\nend\n");
                    case "dart" -> {
                        Files.writeString(project.resolve("pubspec.yaml"), "name: frameverify\nenvironment:\n  sdk: '>=3.0.0 <4.0.0'\n");
                        Files.writeString(project.resolve("main.dart"), "void main() { print('ok'); }\n");
                    }
                }
                var launch = new ArrayList<>(List.of(exe.toString()));
                if (id.equals("dart")) launch.addAll(List.of("language-server", "--protocol=lsp"));
                initialize(launch, project);
                System.out.println("MANAGED " + id + " INSTALL AND LSP INITIALIZE VERIFIED");
            } catch (Exception ex) {
                failures.add(ex);
                System.err.println("FAILED " + id + ": " + ex);
                ex.printStackTrace(System.err);
            }
        }
        if (!failures.isEmpty()) throw new IOException("Toolchain smoke had " + failures.size() + " failure(s)", failures.getFirst());
    }

    private static void initialize(List<String> command, Path project) throws Exception {
        Path log = project.resolve("server.log");
        var builder = Platform.process(command).directory(project.toFile()).redirectError(log.toFile());
        var env = builder.environment();
        env.put("GOPATH", project.resolve("go-path").toString());
        env.put("GOCACHE", project.resolve("go-cache").toString());
        env.put("GOMODCACHE", project.resolve("go-modcache").toString());
        env.put("PUB_CACHE", project.resolve("pub-cache").toString());
        env.put("DOTNET_CLI_HOME", project.resolve("dotnet-home").toString());
        env.put("NUGET_PACKAGES", project.resolve("nuget-cache").toString());
        env.put("XDG_CACHE_HOME", project.resolve("xdg-cache").toString());
        Process child = builder.start();
        var response = new CompletableFuture<String>();
        try {
            String uri = project.toUri().toString();
            String json = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{\"processId\":null,\"rootUri\":\""
                    + uri + "\",\"workspaceFolders\":[{\"uri\":\"" + uri + "\",\"name\":\"demo\"}],\"capabilities\":{}}}";
            send(child.getOutputStream(), json);
            Thread.startVirtualThread(() -> {
                try (var in = new BufferedInputStream(child.getInputStream())) {
                    while (true) {
                        String frame = message(in);
                        var reply = JsonParser.parseString(frame).getAsJsonObject();
                        if (reply.has("id") && reply.get("id").isJsonPrimitive() && "1".equals(reply.get("id").getAsString())) {
                            response.complete(frame);
                            return;
                        }
                        if (reply.has("id") && reply.has("method"))
                            send(child.getOutputStream(), "{\"jsonrpc\":\"2.0\",\"id\":" + reply.get("id") + ",\"result\":null}");
                    }
                } catch (Exception ex) { response.completeExceptionally(ex); }
            });
            String answer = response.get(90, TimeUnit.SECONDS);
            var result = JsonParser.parseString(answer).getAsJsonObject();
            if (!result.has("result") || !result.getAsJsonObject("result").has("capabilities"))
                throw new IOException("No LSP initialize capability response: " + answer);
        } catch (Exception failed) {
            String output = Files.exists(log) ? Files.readString(log) : "";
            throw new IOException("LSP initialize failed: " + output.substring(Math.max(0, output.length() - 3000)), failed);
        } finally {
            for (var process : child.descendants().toList().reversed()) process.destroyForcibly();
            child.destroyForcibly();
            child.waitFor(5, TimeUnit.SECONDS);
        }
    }

    private static void send(OutputStream out, String json) throws IOException {
        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        out.write(("Content-Length: " + body.length + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
        out.write(body);
        out.flush();
    }
    private static String message(InputStream in) throws IOException {
        int length = -1;
        var line = new ByteArrayOutputStream();
        while (true) {
            int b = in.read();
            if (b < 0) throw new EOFException("server closed stdout");
            if (b == '\n') {
                String header = line.toString(StandardCharsets.US_ASCII).strip();
                line.reset();
                if (header.isEmpty() && length >= 0) break;
                if (header.toLowerCase(Locale.ROOT).startsWith("content-length:"))
                    length = Integer.parseInt(header.substring("content-length:".length()).strip());
            } else line.write(b);
        }
        if (length < 0 || length > 8_000_000) throw new IOException("Invalid LSP message length");
        byte[] bytes = in.readNBytes(length);
        if (bytes.length != length) throw new EOFException("truncated LSP response");
        return new String(bytes, StandardCharsets.UTF_8);
    }
}
