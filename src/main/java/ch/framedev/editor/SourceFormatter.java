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
        language = language.toUpperCase(Locale.ROOT);
        if (language.equals("JSON")) return new com.google.gson.GsonBuilder().setPrettyPrinting().disableHtmlEscaping().serializeNulls().create().toJson(com.google.gson.JsonParser.parseString(source)) + "\n";
        if (language.equals("YAML")) return yamlFormat(source, width);
        if (language.equals("XML")) return xmlFormat(source, width);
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
        if (language.equals("PYTHON")) return pythonFormat(source, false);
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

    static String yamlFormat(String source, int width) {
        var load = org.snakeyaml.engine.v2.api.LoadSettings.builder().setParseComments(true).build();
        var dump = org.snakeyaml.engine.v2.api.DumpSettings.builder().setDumpComments(true)
                .setIndent(Math.clamp(width,2,9)).build();
        var nodes = new ArrayList<org.snakeyaml.engine.v2.nodes.Node>();
        new org.snakeyaml.engine.v2.api.lowlevel.Compose(load).composeAllFromString(source).forEach(nodes::add);
        if (nodes.isEmpty()) return source;
        var events = new org.snakeyaml.engine.v2.api.lowlevel.Serialize(dump).serializeAll(nodes);
        return new org.snakeyaml.engine.v2.api.lowlevel.Present(dump).emitToString(events.iterator());
    }

    static String xmlFormat(String source, int width) throws Exception {
        var factory = javax.xml.parsers.DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        factory.setAttribute(javax.xml.XMLConstants.ACCESS_EXTERNAL_DTD, "");
        factory.setAttribute(javax.xml.XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
        var document = factory.newDocumentBuilder().parse(new org.xml.sax.InputSource(new StringReader(source)));
        if (hasMixedContent(document.getDocumentElement())) return source;
        removeLayoutWhitespace(document.getDocumentElement());
        var transformerFactory = javax.xml.transform.TransformerFactory.newInstance();
        transformerFactory.setAttribute(javax.xml.XMLConstants.ACCESS_EXTERNAL_DTD, "");
        transformerFactory.setAttribute(javax.xml.XMLConstants.ACCESS_EXTERNAL_STYLESHEET, "");
        var transformer = transformerFactory.newTransformer();
        transformer.setOutputProperty(javax.xml.transform.OutputKeys.INDENT, "yes");
        transformer.setOutputProperty(javax.xml.transform.OutputKeys.OMIT_XML_DECLARATION,
                source.stripLeading().startsWith("<?xml") ? "no" : "yes");
        transformer.setOutputProperty("{http://xml.apache.org/xslt}indent-amount", Integer.toString(Math.clamp(width,2,8)));
        var result = new StringWriter();
        transformer.transform(new javax.xml.transform.dom.DOMSource(document), new javax.xml.transform.stream.StreamResult(result));
        return result.toString();
    }

    private static boolean hasMixedContent(org.w3c.dom.Element element) {
        if ("preserve".equals(element.getAttribute("xml:space"))) return true;
        boolean children=false, text=false;
        for (var node=element.getFirstChild(); node!=null; node=node.getNextSibling()) {
            if (node instanceof org.w3c.dom.Element child) {
                children=true;
                if (hasMixedContent(child)) return true;
            } else if (node instanceof org.w3c.dom.Text value && !value.getData().isBlank()) text=true;
        }
        return children && text;
    }

    private static void removeLayoutWhitespace(org.w3c.dom.Element element) {
        boolean children=false;
        for (var n=element.getFirstChild();n!=null;n=n.getNextSibling()) if(n instanceof org.w3c.dom.Element)children=true;
        for (var n=element.getFirstChild();n!=null;) {
            var next=n.getNextSibling();
            if (n instanceof org.w3c.dom.Element child) removeLayoutWhitespace(child);
            else if (children && n instanceof org.w3c.dom.Text t && t.getData().isBlank()) element.removeChild(n);
            n=next;
        }
    }

    /** Formatter extension entry point; use an existing Ruff or prepare a Frame-local pinned wheel. */
    public static String pythonFormat(String source, boolean installIfMissing) throws Exception {
        Path tool=pythonFormatter(installIfMissing);
        return run(List.of(tool.toString(), "format", "--isolated", "--stdin-filename", "file.py", "-"), source);
    }
    public static Path preparePythonFormatter() throws Exception { return pythonFormatter(true); }
    private static Path pythonFormatter(boolean installIfMissing) throws Exception {
        Path tool;
        try { tool = Runners.executable("ruff"); }
        catch (IOException missing) {
            Path dir = Yaml.HOME.resolveSibling("tools").resolve("formatters").resolve("ruff-0.14.14");
            tool = ruffExecutable(dir);
            if (tool == null && installIfMissing) synchronized (SourceFormatter.class) {
                tool = ruffExecutable(dir);
                if (tool == null) {
                    Files.createDirectories(dir);
                    var command = List.of(Runners.executable("python3").toString(), "-m", "pip", "install",
                            "--disable-pip-version-check", "--only-binary=:all:", "--no-deps", "--target", dir.toString(), "ruff==0.14.14");
                    var process = Platform.process(command).redirectErrorStream(true).start();
                    try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
                        var output = executor.submit(() -> process.getInputStream().readAllBytes());
                        if (!process.waitFor(120, TimeUnit.SECONDS)) { process.destroyForcibly(); throw new IOException("Ruff installation timed out"); }
                        if (process.exitValue()!=0) throw new IOException(new String(output.get(),StandardCharsets.UTF_8));
                    }
                    tool=ruffExecutable(dir);
                }
            }
            if (tool == null) throw new IOException("Ruff is missing; install or enable the Python Formatting extension.");
        }
        return tool;
    }

    private static Path ruffExecutable(Path dir) throws IOException {
        if (!Files.isDirectory(dir)) return null;
        try (var paths=Files.walk(dir,4)) {
            String name = java.io.File.separatorChar == 92 ? "ruff.exe" : "ruff";
            return paths.filter(Files::isRegularFile).filter(p->p.getFileName().toString().equals(name))
                    .filter(Files::isExecutable).findFirst().orElse(null);
        }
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
