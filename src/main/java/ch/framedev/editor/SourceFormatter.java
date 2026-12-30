package ch.framedev.editor;

import ch.framedev.config.Platform;
import ch.framedev.config.Runners;
import ch.framedev.config.Yaml;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

public final class SourceFormatter {
    private SourceFormatter() {}

    private static final Map<String, String> parsers =
            Map.of(
                    "JAVASCRIPT",
                    "babel",
                    "TYPESCRIPT",
                    "typescript",
                    "JSON",
                    "json",
                    "HTML",
                    "html",
                    "CSS",
                    "css",
                    "MARKDOWN",
                    "markdown",
                    "YAML",
                    "yaml",
                    "XML",
                    "xml");

    public static String format(String language, String source, int width) throws Exception {
        if (language.equals("JAVA")) {
            try (var resource =
                    SourceFormatter.class.getResourceAsStream("/tools/java-format.jar")) {
                if (resource == null) {
                    Path cached =
                            Path.of(
                                    System.getProperty("user.home"),
                                    ".m2",
                                    "repository",
                                    "com",
                                    "google",
                                    "googlejavaformat",
                                    "google-java-format",
                                    "1.28.0",
                                    "google-java-format-1.28.0-all-deps.jar");
                    if (!Files.isRegularFile(cached)) return null;
                    return javaFormat(cached, source);
                }
                Path jar = Files.createTempFile("frame-java-format-", ".jar");
                try {
                    Files.copy(resource, jar, StandardCopyOption.REPLACE_EXISTING);
                    return javaFormat(jar, source);
                } finally {
                    Files.deleteIfExists(jar);
                }
            }
        }
        if (language.equalsIgnoreCase("toml")) {
            Path tool = Yaml.HOME.resolveSibling("tools/taplo/bin/taplo");
            if (!Files.isExecutable(tool)) tool = Runners.executable("taplo");
            return run(List.of(tool.toString(), "format", "--no-auto-config", "-"), source);
        }
        if (language.equals("PYTHON")) {
            Path tool = Yaml.HOME.resolveSibling("tools/python/bin/ruff");
            if (!Files.isExecutable(tool)) tool = Runners.executable("ruff");
            return run(
                    List.of(
                            tool.toString(),
                            "format",
                            "--isolated",
                            "--stdin-filename",
                            "file.py",
                            "-"),
                    source);
        }
        var parser = parsers.get(language);
        if (parser == null) return null;
        var command =
                new ArrayList<>(
                        List.of(
                                Runners.executable("prettier").toString(),
                                "--no-config",
                                "--no-editorconfig",
                                "--parser",
                                parser,
                                "--tab-width",
                                Integer.toString(width)));
        if (parser.equals("xml")) {
            var plugin = Runners.NODE_BIN.resolveSibling("@prettier/plugin-xml/src/plugin.js");
            if (!Files.isRegularFile(plugin)) return null;
            command.addAll(List.of("--plugin", plugin.toString()));
        }
        return run(command, source);
    }

    private static String javaFormat(Path jar, String source) throws Exception {
        return run(
                List.of(
                        ch.framedev.config.JdkHomes.javaExecutable(ch.framedev.config.JdkHomes.choose(21, 25, "FRAME_FORMAT_JAVA_HOME")).toString(),
                        "-jar",
                        jar.toString(),
                        "--aosp",
                        "--skip-removing-unused-imports",
                        "-"),
                source);
    }

    private static String run(List<String> args, String source) throws Exception {
        var builder = Platform.process(args);
        builder.environment().put("PATH", Runners.NODE_BIN + File.pathSeparator + Platform.path());
        var process = builder.start();
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var out = executor.submit(() -> process.getInputStream().readAllBytes());
            var err = executor.submit(() -> process.getErrorStream().readAllBytes());
            var input =
                    executor.submit(
                            () -> {
                                try (var stream = process.getOutputStream()) {
                                    stream.write(source.getBytes(StandardCharsets.UTF_8));
                                }
                                return null;
                            });
            try {
                if (!process.waitFor(30, TimeUnit.SECONDS))
                    throw new IOException("Formatting timed out");
                if (process.exitValue() != 0) {
                    String message = new String(err.get(), StandardCharsets.UTF_8);
                    throw new IOException(message.substring(0, Math.min(message.length(), 600)));
                }
                input.get();
                String result = new String(out.get(), StandardCharsets.UTF_8).replace("\r\n", "\n");
                if (result.isBlank() && !source.isBlank())
                    throw new IOException("Formatter returned no code");
                return result;
            } finally {
                if (process.isAlive()) process.destroyForcibly();
            }
        }
    }
}
