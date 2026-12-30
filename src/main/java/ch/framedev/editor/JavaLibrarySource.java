package ch.framedev.editor;

import java.io.*;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.spi.ToolProvider;
import java.util.zip.ZipFile;

/** Local library navigation fallback when JDT has no attached source. */
final class JavaLibrarySource {
    private JavaLibrarySource() {}

    static String read(String uri, Path workspace) throws IOException {
        String path = URI.create(uri).getPath();
        if (path == null || !(path.endsWith(".class") || path.endsWith(".java"))) return "";
        String[] segments = path.substring(1).split("/");
        if (segments.length < 2) return "";
        String archive = segments[0];
        String qualified = String.join(".", Arrays.copyOfRange(segments,1,segments.length))
                .replaceFirst("\\.(class|java)$","");
        if (!qualified.matches("[A-Za-z0-9_$.]+")) return "";
        String sourcePath = qualified.split("\\$")[0].replace('.','/')+".java";
        List<Path> jdks = new ArrayList<>();
        try { jdks.add(ch.framedev.config.JdkHomes.choose(25,27,"FRAME_LSP_JAVA_HOME")); } catch(IOException ignored) {}
        jdks.add(Path.of(System.getProperty("java.home")));
        for (Path jdk : jdks) {
            String source = readZip(jdk.resolve("lib/src.zip"),sourcePath);
            if (source != null) return source;
        }
        Path jar = null;
        if (archive.endsWith(".jar") && !archive.contains("..") && archive.matches("[a-zA-Z0-9_.+-]+")) {
            Path home = Path.of(System.getProperty("user.home"));
            List<Path> libraries = List.of(workspace.resolve("libs"),home.resolve(".m2/repository"),
                    home.resolve(".gradle/caches/modules-2/files-2.1"));
            for (Path library : libraries) {
                jar = find(library,archive);
                if (jar != null) break;
            }
            if (jar != null) {
                String sources = archive.substring(0,archive.length()-4)+"-sources.jar";
                Path companion = jar.resolveSibling(sources);
                String contents = readZip(companion,sourcePath);
                if (contents != null) return contents;
                // Gradle stores source artifacts under a different checksum directory.
                Path parent = jar.getParent();
                if (parent != null && parent.getParent() != null) {
                    companion = find(parent.getParent(),sources);
                    if (companion != null) {
                        contents = readZip(companion,sourcePath);
                        if (contents != null) return contents;
                    }
                }
            }
        }
        var javap = ToolProvider.findFirst("javap");
        if (javap.isEmpty()) return "";
        var text = new StringWriter();
        var writer = new PrintWriter(text);
        var arguments = new ArrayList<>(List.of("-p"));
        if (jar != null) arguments.addAll(List.of("-classpath",jar.toString()));
        arguments.add(qualified);
        int result = javap.get().run(writer,writer,arguments.toArray(String[]::new));
        writer.flush();
        return result == 0 ? "// Read-only class signatures (source not attached)\n" + text : "";
    }

    private static Path find(Path root,String name) throws IOException {
        if (!Files.isDirectory(root)) return null;
        try (var walk = Files.find(root,12,(path,attributes)->attributes.isRegularFile() && path.getFileName().toString().equals(name))) {
            return walk.findFirst().orElse(null);
        } catch (UncheckedIOException ex) { return null; }
    }

    private static String readZip(Path archive,String suffix) {
        if (!Files.isRegularFile(archive)) return null;
        try (var zip = new ZipFile(archive.toFile())) {
            var entry = zip.stream().filter(e->!e.isDirectory() && (e.getName().equals(suffix) || e.getName().endsWith("/"+suffix))).findFirst().orElse(null);
            if (entry==null || entry.getSize()>4_000_000) return null;
            try (var stream=zip.getInputStream(entry)) { return new String(stream.readNBytes(4_000_001),StandardCharsets.UTF_8); }
        } catch(IOException ex) { return null; }
    }
}
