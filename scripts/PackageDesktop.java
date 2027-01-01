import java.io.IOException;
import java.io.BufferedOutputStream;
import java.nio.file.*;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

class PackageDesktop {
    public static void main(String[] args) throws Exception {
        Path root = Path.of("").toAbsolutePath().normalize();
        Path build = args.length == 0 ? root.resolve("target") : root.resolve(args[0]).toAbsolutePath().normalize();
        String version = args.length < 2 ? "1.0.0" : args[1];
        if (!version.matches("[0-9]+\\.[0-9]+\\.[0-9]+"))
            throw new IOException("Invalid desktop version: " + version);
        if (System.getProperty("os.name").startsWith("Windows")) {
            packageWindows(root, build, version);
        } else {
            var process = new ProcessBuilder("bash", root.resolve("scripts/package-desktop").toString())
                    .directory(root.toFile()).inheritIO();
            process.environment().put("SKIP_BUILD", "1");
            process.environment().put("FRAME_BUILD_DIR", build.toString());
            process.environment().put("FRAME_RELEASE_VERSION", version);
            process.environment().put("JAVA_HOME", System.getProperty("java.home"));
            int exit = process.start().waitFor();
            if (exit != 0) throw new IOException("Native desktop packaging failed: " + exit);
        }
    }

    private static void verifyMemoryLaunch(Path javaExecutable, Path jar, Path home) throws Exception {
        Path config = Files.createDirectories(home.resolve(".framedev").resolve("editor"));
        Files.writeString(config.resolve("max-heap-mib.txt"), "512");
        for (boolean override : List.of(false, true)) {
            var args = new ArrayList<>(List.of(javaExecutable.toString(), "-Djava.awt.headless=true",
                    "-Duser.home=" + home));
            if (override) args.add("-Xmx384m");
            args.addAll(List.of("-jar", jar.toString(), "--memory-info"));
            Process child = new ProcessBuilder(args).redirectErrorStream(true).start();
            String output;
            try (var in = child.getInputStream()) {
                output = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            }
            int exit = child.waitFor();
            String expected = override ? "heap maximum MiB: 384; managed=false"
                    : "heap maximum MiB: 512; managed=true";
            if (exit != 0 || !output.contains(expected))
                throw new IOException("Packaged memory self-test failed: " + output);
            System.out.print(output);
        }
    }

    private static void packageWindows(Path root, Path build, String version) throws Exception {
        Path jar = build.resolve("FrameEditor.jar");
        if (!Files.isRegularFile(jar)) throw new IOException("Build "+jar+" first.");
        Path jpackage = Path.of(System.getProperty("java.home"), "bin", "jpackage.exe");
        if (!Files.isRegularFile(jpackage)) {
            String configured = System.getenv("JAVA_HOME");
            if (configured != null && !configured.isBlank())
                jpackage = Path.of(configured, "bin", "jpackage.exe");
        }
        if (!Files.isRegularFile(jpackage))
            throw new IOException("Use a full JDK 25 or newer containing jpackage and jlink.");

        Path out = build.resolve("desktop");
        Files.createDirectories(out);
        Path temp = Path.of(System.getProperty("java.io.tmpdir")).toRealPath();
        Path stage = Files.createTempDirectory(temp, "frame-desktop-").toRealPath();
        if (!stage.getParent().equals(temp) || !stage.getFileName().toString().startsWith("frame-desktop-"))
            throw new IOException("Unexpected temporary packaging path: " + stage);
        String architecture = System.getProperty("os.arch").toLowerCase(Locale.ROOT);
        String arch = architecture.equals("aarch64") || architecture.equals("arm64") ? "arm64" : "x64";
        Path destination = out.resolve("FrameEditor-Windows-" + arch + ".zip");
        Path localZip = stage.resolve("FrameEditor.zip");
        Path pending = null;
        try {
            Path input = Files.createDirectory(stage.resolve("input"));
            Path images = Files.createDirectory(stage.resolve("image"));
            Files.copy(jar, input.resolve("FrameEditor.jar"));
            Path ico = stage.resolve("FrameEditor.ico");
            Path bin = jpackage.getParent();
            if (new ProcessBuilder(bin.resolve("javac.exe").toString(), "-cp", jar.toString(), "-d", stage.toString(), root.resolve("scripts/FrameIcon.java").toString()).inheritIO().start().waitFor() != 0) throw new IOException("Icon compiler failed");
            if (new ProcessBuilder(bin.resolve("java.exe").toString(), "-Djava.awt.headless=true", "-cp", stage + java.io.File.pathSeparator + jar, "ch.framedev.ui.FrameIcon", "256", ico.toString()).inheritIO().start().waitFor() != 0) throw new IOException("Icon generation failed");
            var command = new ArrayList<>(List.of(jpackage.toString(), "--type", "app-image", "--name", "FrameEditor",
                    "--vendor", "FrameDev", "--app-version", version, "--input", input.toString(),
                    "--main-jar", "FrameEditor.jar", "--main-class", "ch.framedev.FrameLauncher", "--dest", images.toString(),
                    "--java-options", "--enable-native-access=ALL-UNNAMED", "--icon", ico.toString()));
            String configuredRuntime = System.getenv("FRAME_PACKAGE_RUNTIME");
            if (configuredRuntime != null && !configuredRuntime.isBlank()) {
                Path runtime = Path.of(configuredRuntime).toRealPath();
                if (!Files.isRegularFile(runtime.resolve("bin/java.exe"))
                        || !Files.isRegularFile(runtime.resolve("bin/javac.exe")))
                    throw new IOException("FRAME_PACKAGE_RUNTIME must include java.exe and javac.exe.");
                command.addAll(List.of("--runtime-image", runtime.toString()));
            } else {
                String modules = "java.se,jdk.unsupported,jdk.jdi,jdk.compiler,jdk.zipfs,jdk.crypto.ec,jdk.charsets,jdk.localedata,jdk.jartool,jdk.management,jdk.jdeps,jdk.httpserver,jdk.xml.dom,jdk.unsupported.desktop";
                if (Files.isRegularFile(bin.getParent().resolve("jmods/jdk.jsobject.jmod"))) modules += ",jdk.jsobject";
                command.addAll(List.of("--add-modules", modules,
                        "--jlink-options", "--strip-debug --no-man-pages --no-header-files"));
            }
            int exit = new ProcessBuilder(command).directory(root.toFile()).inheritIO().start().waitFor();
            if (exit != 0) throw new IOException("jpackage failed with exit code " + exit);
            Path image = images.resolve("FrameEditor");
            if (!Files.isRegularFile(image.resolve("FrameEditor.exe"))
                    || !Files.isRegularFile(image.resolve("runtime/bin/java.exe"))
                    || !Files.isRegularFile(image.resolve("runtime/bin/javac.exe")))
                throw new IOException("Incomplete native application image: executable, Java or javac missing.");
            Files.copy(root.resolve("THIRD-PARTY-NOTICES.txt"), image.resolve("THIRD-PARTY-NOTICES.txt"));
            Files.copy(root.resolve("LICENSE.txt"), image.resolve("LICENSE.txt"));
            var bundledJava = image.resolve("runtime/bin/java.exe");
            var packagedJar = image.resolve("app/FrameEditor.jar");
            int smoke = new ProcessBuilder(bundledJava.toString(), "-Djava.awt.headless=true", "-jar",
                    packagedJar.toString(), "--self-test").inheritIO().start().waitFor();
            if (smoke != 0) throw new IOException("Packaged Java self-test failed: " + smoke);
            verifyMemoryLaunch(bundledJava, packagedJar, stage.resolve("memory-test-home"));
            try (var zip = new ZipOutputStream(new BufferedOutputStream(Files.newOutputStream(localZip), 1024 * 1024));
                 var files = Files.walk(image)) {
                for (Path path : files.sorted().toList()) {
                    if (Files.isSymbolicLink(path))
                        throw new IOException("Unexpected symbolic link in Windows application image: " + path);
                    String entry = images.relativize(path).toString().replace(java.io.File.separatorChar, '/');
                    boolean directory = Files.isDirectory(path);
                    ZipEntry item = new ZipEntry(entry + (directory ? "/" : ""));
                    item.setLastModifiedTime(Files.getLastModifiedTime(path));
                    zip.putNextEntry(item);
                    if (!directory) Files.copy(path, zip);
                    zip.closeEntry();
                }
            }
            // Compress locally, then copy the complete ZIP to the target drive. Avoid many tiny SMB writes.
            System.out.println("Copying Windows archive to " + out);
            pending = Files.createTempFile(out, "FrameEditor-Windows-", ".partial");
            Files.copy(localZip, pending, StandardCopyOption.REPLACE_EXISTING);
            if (Files.size(localZip) != Files.size(pending)) throw new IOException("Incomplete ZIP copy.");
            Files.move(pending, destination, StandardCopyOption.REPLACE_EXISTING);
            System.out.println("Portable Windows bundle: " + destination);
        } finally {
            // Cleanup must not turn an already published ZIP into a failed build,
            // nor obscure the original packaging exception. Windows may briefly lock
            // a freshly created executable while another process examines it.
            if (pending != null) deleteTemporaryPath(pending);
            cleanupStage(stage);
        }
    }

    private static void cleanupStage(Path stage) {
        // stage is a newly created, verified directory under java.io.tmpdir.
        try (var files = Files.walk(stage)) {
            for (Path path : files.sorted(Comparator.reverseOrder()).toList())
                deleteTemporaryPath(path);
        } catch (IOException | java.io.UncheckedIOException failure) {
            System.err.println("Warning: could not finish temporary packaging cleanup: " + failure);
        }
    }

    private static void deleteTemporaryPath(Path path) {
        IOException last = null;
        for (int attempt = 0; attempt < 4; attempt++) {
            try {
                Files.deleteIfExists(path);
                return;
            } catch (IOException failure) {
                last = failure;
                // jpackage may leave read-only files; only change attributes of
                // non-link entries inside our own validated temporary output.
                if (failure instanceof AccessDeniedException && !Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)
                        && !Files.isSymbolicLink(path)) {
                    try {
                        var attributes = Files.getFileAttributeView(path,
                                java.nio.file.attribute.DosFileAttributeView.class, LinkOption.NOFOLLOW_LINKS);
                        if (attributes != null && attributes.readAttributes().isReadOnly())
                            attributes.setReadOnly(false);
                    } catch (IOException | UnsupportedOperationException ignored) {
                        // A lock or inaccessible entry will be retried below.
                    }
                }
                if (attempt < 3) {
                    try {
                        Thread.sleep(200L * (attempt + 1));
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
            }
        }
        System.err.println("Warning: could not remove temporary packaging path " + path + ": " + last);
    }

}
