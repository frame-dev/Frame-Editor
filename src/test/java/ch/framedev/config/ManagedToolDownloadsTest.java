package ch.framedev.config;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import static org.junit.jupiter.api.Assertions.*;

class ManagedToolDownloadsTest {
    @TempDir static Path home;

    @BeforeAll static void isolated() throws Exception {
        String original = System.getProperty("user.home");
        try { System.setProperty("user.home", home.toString()); Yaml.install(); }
        finally { System.setProperty("user.home", original); }
    }

    @Test void compactWindowsPackageNameRetainsFullDigestVerification() throws Exception {
        String digest="a".repeat(64), executable="bin/codex-app-server.exe";
        // Make the synthetic Windows path exceed the policy threshold on every host.
        // A fixed depth accidentally depends on the length of the JUnit temp directory.
        int depth = Math.max(1, 231 - home.resolve("nested-").resolve("package-" + digest)
                .resolve(executable).toAbsolutePath().toString().length());
        Path base = home.resolve("nested-" + "v".repeat(depth));
        assertTrue(base.resolve("package-" + digest).resolve(executable)
                .toAbsolutePath().toString().length() > 230);
        Path shortBase = home.toAbsolutePath().getRoot().resolve("FrameTools");
        String compact=ManagedToolDownloads.packageName("windows","SHA-256",digest,base,executable);
        assertEquals("p-"+digest.substring(0,24),compact);
        assertEquals("package-"+digest,ManagedToolDownloads.packageName("linux","SHA-256",digest,base,executable));
        assertEquals("package-"+digest,ManagedToolDownloads.packageName("windows","SHA-256",digest,shortBase,executable));
        assertEquals("p-"+digest.substring(0,24), ManagedToolDownloads.packageName("windows","SHA-256",digest,shortBase,"rubyinstaller-3.4.13-1-x64/bin/ruby.exe"));
        if (ManagedToolDownloads.os().equals("windows")) {
            var artifact=new ch.framedev.extensions.ExtensionContext.ManagedArtifact("windows",ManagedToolDownloads.arch(),"https://example.invalid/runtime.zip",digest,executable);
            Path exe=base.resolve(compact).resolve(executable);
            Files.createDirectories(exe.getParent());Files.write(exe,new byte[]{1});exe.toFile().setExecutable(true);
            Path marker=base.resolve(compact).resolve(".frame-verified");
            Files.writeString(marker,digest.substring(0,24)+"b".repeat(40));
            assertNull(ManagedToolDownloads.available(artifact,base));
            Files.writeString(marker,digest);
            assertEquals(exe,ManagedToolDownloads.available(artifact,base));
        }
    }

    @Test void prefersExactArchitectureOverUniversalArtifact() {
        var universal = new ch.framedev.extensions.ExtensionContext.ManagedArtifact(ManagedToolDownloads.os(), "any",
                "https://example.invalid/universal.zip", "a".repeat(64), "server");
        var exact = new ch.framedev.extensions.ExtensionContext.ManagedArtifact(ManagedToolDownloads.os(), ManagedToolDownloads.arch(),
                "https://example.invalid/exact.zip", "b".repeat(64), "server");
        assertEquals(exact, ManagedToolDownloads.select(List.of(universal, exact)).orElseThrow());
        assertEquals(universal, ManagedToolDownloads.select(List.of(universal)).orElseThrow());
    }

    @Test void refusesUnsafeArchivePaths() throws Exception {
        Path root = home.resolve("sandbox");
        assertEquals(root.resolve("bin/server"), ManagedToolDownloads.safe(root, "bin/server"));
        assertThrows(IOException.class, () -> ManagedToolDownloads.safe(root, "../outside"));
        assertThrows(IOException.class, () -> ManagedToolDownloads.safe(root, "..\\outside"));
        assertThrows(IOException.class, () -> ManagedToolDownloads.safe(root, "/absolute"));
        assertThrows(IOException.class, () -> ManagedToolDownloads.safe(root, "C:/absolute"));
    }

    @Test void extractsPortableSevenZButRejectsTraversal() throws Exception {
        Path archive = home.resolve("portable.7z"), destination = Files.createDirectory(home.resolve("portable"));
        try (var seven = new org.apache.commons.compress.archivers.sevenz.SevenZOutputFile(archive.toFile())) {
            var entry = new org.apache.commons.compress.archivers.sevenz.SevenZArchiveEntry();
            entry.setName("bin/ruby.exe");
            seven.putArchiveEntry(entry); seven.write(new byte[]{1,2,3}); seven.closeArchiveEntry();
            var empty = new org.apache.commons.compress.archivers.sevenz.SevenZArchiveEntry();
            empty.setName("lib/empty"); seven.putArchiveEntry(empty); seven.closeArchiveEntry();
        }
        ManagedToolDownloads.extractSevenZ(archive, destination);
        assertArrayEquals(new byte[]{1,2,3}, Files.readAllBytes(destination.resolve("bin/ruby.exe")));
        assertEquals(0, Files.size(destination.resolve("lib/empty")));
        Path malicious = home.resolve("malicious.7z");
        try (var seven = new org.apache.commons.compress.archivers.sevenz.SevenZOutputFile(malicious.toFile())) {
            var entry = new org.apache.commons.compress.archivers.sevenz.SevenZArchiveEntry();
            entry.setName("../escaped-from-archive"); seven.putArchiveEntry(entry);
            seven.write(1); seven.closeArchiveEntry();
        }
        assertThrows(IOException.class, () -> ManagedToolDownloads.extractSevenZ(malicious, destination));
        assertFalse(Files.exists(home.resolve("escaped-from-archive")));
    }
    @Test void sha512AdapterRejectsWrongDigestAndInsecureURLs() {
        String os = ManagedToolDownloads.os(), arch = ManagedToolDownloads.arch();
        Path base = ManagedToolDownloads.toolsRoot().resolve("sha512-test");
        assertThrows(IOException.class, () -> ManagedToolDownloads.installSha512(os, arch,
                "https://example.invalid/sdk.zip", "0".repeat(64), "sdk", base));
        assertThrows(IOException.class, () -> ManagedToolDownloads.installSha512(os, arch,
                "http://example.invalid/sdk.zip", "0".repeat(128), "sdk", base));
        assertNull(ManagedToolDownloads.availableSha512(os, arch,
                "https://example.invalid/sdk.zip", "0".repeat(128), "sdk", base));
    }
    @Test void realIsolatedNodeNpmAndMarksman() throws Exception {
        Assumptions.assumeTrue(Boolean.getBoolean("frame.live.managed.tools"));
        var npm = ManagedToolDownloads.managedNpmCommand();
        assertTrue(Path.of(npm.getFirst()).startsWith(ManagedToolDownloads.toolsRoot()));
        assertFalse(run(List.of(npm.getFirst(), "--version")).isBlank());
        var command = new ArrayList<>(npm); command.add("--version");
        assertFalse(run(command).isBlank());
        Path localNpm = ManagedToolDownloads.nodeBin().resolve(ManagedToolDownloads.os().equals("windows") ? "npm.cmd" : "npm");
        assertTrue(Files.isRegularFile(localNpm));
        assertFalse(run(List.of(localNpm.toString(), "--version")).isBlank());
        var markdown = ManagedToolDownloads.select(NativeServerCatalog.artifacts("markdown")).orElseThrow();
        Path marksman = ManagedToolDownloads.install(markdown, ManagedToolDownloads.toolsRoot().resolve("native-smoke"));
        assertTrue(marksman.startsWith(ManagedToolDownloads.toolsRoot()));
        assertFalse(run(List.of(marksman.toString(), "--version")).isBlank());
        assertEquals(marksman, ManagedToolDownloads.install(markdown, ManagedToolDownloads.toolsRoot().resolve("native-smoke")));
        System.out.println("REAL ISOLATED NODE, NPM AND MARKSMAN VERIFIED");
    }

    private static String run(List<String> command) throws Exception {
        Path output = Files.createTempFile(home, "managed-test", ".log");
        Process process = Platform.process(command).redirectErrorStream(true).redirectOutput(output.toFile()).start();
        try {
            assertTrue(process.waitFor(45, TimeUnit.SECONDS), command.toString());
            String text = Files.readString(output);
            assertEquals(0, process.exitValue(), text);
            return text.strip();
        } finally { if (process.isAlive()) process.destroyForcibly(); Files.deleteIfExists(output); }
    }
}