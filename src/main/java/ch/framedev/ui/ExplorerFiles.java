package ch.framedev.ui;

import java.awt.Desktop;
import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;

import javax.lang.model.SourceVersion;

final class ExplorerFiles {
    enum Kind {
        FILE,
        DIRECTORY,
        JAVA_CLASS
    }

    static Path child(Path parent, String name) throws IOException {
        Path part = Path.of(name);
        if (name.isBlank()
                || part.getRoot() != null
                || part.getNameCount() != 1
                || !part.toString().equals(name)
                || name.equals(".")
                || name.equals("..")) throw new IOException("Enter a single file or folder name.");
        return parent.resolve(part);
    }

    static Path create(Path parent, String name, Kind kind) throws IOException {
        if (kind == Kind.JAVA_CLASS) {
            if (name.endsWith(".java")) name = name.substring(0, name.length() - 5);
            if (!SourceVersion.isIdentifier(name)
                    || SourceVersion.isKeyword(name)
                    || java.util.Set.of("var", "yield", "record", "sealed", "permits")
                            .contains(name))
                throw new IOException("Enter a valid Java class name.");
            String declaration = "";
            for (Path folder = parent; folder != null; folder = folder.getParent()) {
                if (folder.endsWith("src/main/java") || folder.endsWith("src/test/java")) {
                    String pkg =
                            folder.relativize(parent)
                                    .toString()
                                    .replace(java.io.File.separatorChar, '.');
                    if (SourceVersion.isName(pkg)) declaration = "package " + pkg + ";\n\n";
                    break;
                }
            }
            return Files.writeString(
                    child(parent, name + ".java"),
                    declaration + "public class " + name + " {\n    \n}\n",
                    StandardOpenOption.CREATE_NEW);
        }
        Path path = child(parent, name);
        return kind == Kind.DIRECTORY ? Files.createDirectory(path) : Files.createFile(path);
    }

    // Resolve the parent only. A selected symbolic link is a file in its own right.
    static Path physical(Path path) throws IOException {
        return path.getParent().toRealPath().resolve(path.getFileName());
    }

    static void transfer(Path source, Path destination, boolean move) throws IOException {
        if (Files.exists(destination, LinkOption.NOFOLLOW_LINKS))
            throw new FileAlreadyExistsException(destination.toString());
        if (Files.isDirectory(source, LinkOption.NOFOLLOW_LINKS)
                && physical(destination).startsWith(source.toRealPath()))
            throw new IOException("Choose a destination outside the source folder.");
        if (move) {
            Files.move(source, destination);
            return;
        }
        Files.walkFileTree(
                source,
                new SimpleFileVisitor<>() {
                    @Override
                    public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs)
                            throws IOException {
                        Files.createDirectory(destination.resolve(source.relativize(dir)));
                        return FileVisitResult.CONTINUE;
                    }

                    @Override
                    public FileVisitResult visitFile(Path file, BasicFileAttributes attrs)
                            throws IOException {
                        if (!attrs.isRegularFile() && !attrs.isSymbolicLink())
                            throw new IOException("Cannot copy special file " + file);
                        Files.copy(
                                file,
                                destination.resolve(source.relativize(file)),
                                LinkOption.NOFOLLOW_LINKS);
                        return FileVisitResult.CONTINUE;
                    }
                });
    }

    private static final Path GIO = Path.of("/usr/bin/gio");

    static boolean hasTrash() {
        return Files.isExecutable(GIO)
                || (Desktop.isDesktopSupported()
                        && Desktop.getDesktop().isSupported(Desktop.Action.MOVE_TO_TRASH));
    }

    static void delete(Path path, boolean trash) throws IOException, InterruptedException {
        if (!trash) {
            Files.delete(path);
        } else if (Files.isExecutable(GIO)) {
            var process =
                    new ProcessBuilder(GIO.toString(), "trash", "--", path.toString())
                            .redirectErrorStream(true)
                            .start();
            String message =
                    new String(
                            process.getInputStream().readAllBytes(),
                            java.nio.charset.StandardCharsets.UTF_8);
            if (process.waitFor() != 0)
                throw new IOException("Could not move to Trash. " + message);
        } else if (!Desktop.getDesktop().moveToTrash(path.toFile())) {
            throw new IOException("Could not move " + path + " to Trash.");
        }
    }

    static void reveal(Path path) throws IOException {
        if (Desktop.isDesktopSupported()) {
            var desktop = Desktop.getDesktop();
            if (desktop.isSupported(Desktop.Action.BROWSE_FILE_DIR)) {
                desktop.browseFileDirectory(path.toFile());
                return;
            }
            if (desktop.isSupported(Desktop.Action.OPEN)) {
                desktop.open((Files.isDirectory(path) ? path : path.getParent()).toFile());
                return;
            }
        }
        throw new IOException("No system file manager is available.");
    }
}
