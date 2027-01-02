package ch.framedev.ui;

import static org.junit.jupiter.api.Assertions.*;

import ch.framedev.ui.JavaProjects.*;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.*;
import java.util.jar.JarOutputStream;

import javax.xml.parsers.DocumentBuilderFactory;

class JavaProjectsTest {
    @TempDir Path parent;
    private final Coordinates coords = new Coordinates("org.demo", "sample", "1.2.3", 21);

    @Test
    void templates() throws Exception {
        for (Type type : Type.values()) {
            String name = "Sample " + type.name();
            Path source = JavaProjects.create(parent, name, "org.demo.app", type, coords);
            Path root = parent.resolve(name);
            boolean library = type == Type.MAVEN_LIBRARY || type == Type.LIBRARY;
            assertEquals(
                    root.resolve("src/main/java/org/demo/app")
                            .resolve(library ? "Library.java" : "Main.java"),
                    source);
            assertTrue(Files.readString(source).startsWith("package org.demo.app;"));
            assertTrue(Files.isDirectory(root.resolve("src/test/java/org/demo/app")));
            switch (type) {
                case MAVEN, MAVEN_LIBRARY -> {
                    var xml =
                            DocumentBuilderFactory.newInstance()
                                    .newDocumentBuilder()
                                    .parse(root.resolve("pom.xml").toFile());
                    assertEquals(
                            "sample",
                            xml.getElementsByTagName("artifactId").item(0).getTextContent());
                    assertEquals(
                            "21",
                            xml.getElementsByTagName("maven.compiler.release")
                                    .item(0)
                                    .getTextContent());
                    var mains = xml.getElementsByTagName("mainClass");
                    assertEquals(library ? 0 : 1, mains.getLength());
                    if (!library) assertEquals("org.demo.app.Main", mains.item(0).getTextContent());
                }
                case APPLICATION, LIBRARY -> {
                    assertTrue(JavaProjects.gradle(root));
                    assertTrue(Files.isExecutable(root.resolve("gradlew")));
                    assertTrue(Files.size(root.resolve("gradle/wrapper/gradle-wrapper.jar")) > 0);
                    String build = Files.readString(root.resolve("build.gradle"));
                    assertTrue(build.contains(library ? "java-library" : "org.demo.app.Main"));
                    assertTrue(build.contains("options.release = 21"));
                }
                case PLAIN -> assertFalse(JavaProjects.gradle(root));
            }
            assertThrows(
                    FileAlreadyExistsException.class,
                    () -> JavaProjects.create(parent, name, "org.demo", type, coords));
        }
    }

    @Test
    void validateBeforeCreating() throws Exception {
        assertThrows(
                IOException.class,
                () -> JavaProjects.create(parent, "../escape", "org.demo", Type.MAVEN, coords));
        assertThrows(
                IOException.class,
                () -> JavaProjects.create(parent, "demo", "org.class", Type.MAVEN, coords));
        assertThrows(
                IOException.class,
                () ->
                        JavaProjects.create(
                                parent,
                                "demo",
                                "org.demo",
                                Type.MAVEN,
                                new Coordinates("group", "<bad>", "1", 21)));
        assertFalse(Files.exists(parent.resolve("demo")));
    }

    @Test
    @SuppressWarnings("try") // Closing the new archive intentionally creates a valid empty fixture JAR.
    void localLibraries() throws Exception {
        Path source = JavaProjects.create(parent, "demo", "org.demo", Type.PLAIN, coords);
        Path root = parent.resolve("demo");
        Path jar = parent.resolve("library.jar");
        try (var archive = new JarOutputStream(Files.newOutputStream(jar))) {}
        var files = JavaProjects.jars(parent);
        JavaProjects.importJars(root, files);
        assertTrue(
                JavaProjects.classpath(root, source)
                        .contains(root.resolve("libs/library.jar").toString()));
        assertThrows(FileAlreadyExistsException.class, () -> JavaProjects.importJars(root, files));
    }
}
