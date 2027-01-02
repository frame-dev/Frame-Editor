package ch.framedev.config;

import org.snakeyaml.engine.v2.api.*;
import org.snakeyaml.engine.v2.common.FlowStyle;

import java.io.*;
import java.nio.file.*;
import java.util.*;

public record Yaml(Map<String, Object> data) {
    public static final Path HOME = Path.of(System.getProperty("user.home"), ".framedev", "editor");

    public static Yaml read(Path file) throws IOException {
        try {
            return parse(Files.readString(file));
        } catch (RuntimeException e) {
            throw new IllegalArgumentException(file + ": " + e.getMessage(), e);
        }
    }

    public static Yaml parse(String text) {
        return map(new Load(LoadSettings.builder().build()).loadFromString(text), "root");
    }

    @SuppressWarnings("unchecked")
    private static Yaml map(Object v, String key) {
        if (v instanceof Map<?, ?> m && m.keySet().stream().allMatch(String.class::isInstance))
            return new Yaml((Map<String, Object>) m);
        throw new IllegalArgumentException("Expected mapping for " + key);
    }

    public static List<Path> files(String dir) throws IOException {
        try (var files = Files.list(HOME.resolve(dir))) {
            return files.filter(p -> p.toString().endsWith(".yml")).sorted().toList();
        }
    }

    static final List<String> THEMES =
            List.of(
                    "Midnight",
                    "ShadesOfPurple",
                    "Light",
                    "Dark",
                    "Nord",
                    "Aurora",
                    "Ember",
                    "Orchid",
                    "Abyss",
                    "Cobalt",
                    "Parchment",
                    "Glacier",
                    "Rosewater");

    public static void install() throws IOException {
        for (String name :
                List.of(
                        "layout",
                        "settings",
                        "keybindings",
                        "runners",
                        "completions",
                        "servers",
                        "executables",
                        "icons",
                        "languages/example",
                        "languages/toml",
                        "languages/generic")) installResource(name);
        installPropertiesServerDefault(HOME);
        var directory = HOME.resolve("themes");
        Files.createDirectories(directory);
        // Imported themes may use a generated filename instead of their display name.
        var missing =
                THEMES.stream()
                        .filter(name -> !Files.exists(directory.resolve(name + ".yml")))
                        .toList();
        if (missing.isEmpty()) return;
        var existing = new HashSet<String>();
        for (Path path : files("themes")) existing.add(read(path).str("name"));
        for (String name : missing) if (!existing.contains(name)) installResource("themes/" + name);
    }

    /**
     * Introduce the built-in Properties server once in an existing profile, without
     * rewriting comments or overriding a custom command. Subsequent removal stays removed.
     */
    @SuppressWarnings("try") // The lock must remain held for the whole migration, not referenced in its body.
    static synchronized void installPropertiesServerDefault(Path home) throws IOException {
        Path marker=home.resolve(".properties-server-v1");
        if(Files.exists(marker))return;
        Path file=home.resolve("servers.yml");
        try(var channel=java.nio.channels.FileChannel.open(home.resolve(".properties-server-migration.lock"),
                StandardOpenOption.CREATE,StandardOpenOption.WRITE);var lock=channel.lock()){
            if(Files.exists(marker))return;
            Yaml existing;
            try{existing=read(file);}catch(IllegalArgumentException invalid){return;}
            if(!existing.data().containsKey("properties")){
                // Append a mapping entry only to a normal block mapping. Rewrite
                // neither flow-style YAML nor documents with explicit terminators.
                String old=Files.readString(file);
                if(old.stripLeading().startsWith("{")||old.stripTrailing().endsWith("..."))
                    return;
                String updated=old+(old.endsWith("\n")?"":"\n")+"properties: [frame-properties-lsp]\n";
                Yaml parsed;
                try{parsed=parse(updated);}catch(IllegalArgumentException invalid){return;}
                if(!parsed.list("properties").equals(List.of("frame-properties-lsp")))return;
                Path stage=Files.createTempFile(home,"servers-properties-", ".tmp");
                try{
                    Files.writeString(stage,updated);
                    if(!Files.readString(file).equals(old))return;
                    try{Files.move(stage,file,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);}
                    catch(AtomicMoveNotSupportedException ex){Files.move(stage,file,StandardCopyOption.REPLACE_EXISTING);}
                }finally{Files.deleteIfExists(stage);}
            }
            Files.createFile(marker);
        }
    }

    /** Classpath resources are authoritative; source-tree fallback is for IDE development launches. */
    public static InputStream openResource(String resource) throws IOException {
        String name = resource.startsWith("/") ? resource.substring(1) : resource;
        InputStream bundled = Yaml.class.getResourceAsStream("/" + name);
        if (bundled != null) return bundled;
        try {
            Path classes = Path.of(Yaml.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            if (Files.isDirectory(classes)) {
                var candidates = new LinkedHashSet<Path>();
                for (Path dir = classes; dir != null; dir = dir.getParent()) candidates.add(dir);
                candidates.add(Path.of(System.getProperty("user.dir")));
                for (Path project : candidates) {
                    if (!Files.isRegularFile(project.resolve("pom.xml"))
                            || !Files.isRegularFile(project.resolve("src/main/java/ch/framedev/Main.java"))) continue;
                    Path resources = project.resolve("src/main/resources").toAbsolutePath().normalize();
                    Path requested = resources.resolve(name).normalize();
                    if (requested.startsWith(resources) && Files.isRegularFile(requested))
                        return Files.newInputStream(requested);
                }
            }
        } catch (java.net.URISyntaxException | IllegalArgumentException ignored) {
            // Report missing resource with actionable context below.
        }
        throw new IOException("Missing Frame Editor resource: " + name
                + ". Run Maven process-resources or package, then refresh the IDE project.");
    }

    private static void installResource(String name) throws IOException {
        Path p = HOME.resolve(name + ".yml");
        Files.createDirectories(p.getParent());
        if (!Files.exists(p))
            try (var in = openResource(name + ".yml")) {
                Files.copy(in, p);
            }
    }

    public Yaml group(String k) {
        return map(data.get(k), k);
    }

    public String str(String k) {
        if (data.get(k) instanceof String s && !s.isBlank()) return s;
        throw new IllegalArgumentException("Expected text for " + k);
    }

    public boolean flag(String k) {
        if (data.get(k) instanceof Boolean b) return b;
        throw new IllegalArgumentException("Expected boolean for " + k);
    }

    public int number(String k, int min, int max) {
        if (data.get(k) instanceof Integer i && i >= min && i <= max) return i;
        throw new IllegalArgumentException(k + " must be " + min + " to " + max);
    }

    public List<String> list(String k) {
        if (data.get(k) instanceof List<?> l
                && l.stream().allMatch(o -> o instanceof String s && !s.isBlank()))
            return l.stream().map(String.class::cast).toList();
        throw new IllegalArgumentException("Expected list of strings for " + k);
    }

    public String dump() {
        return new Dump(DumpSettings.builder().setDefaultFlowStyle(FlowStyle.BLOCK).build())
                .dumpToString(data);
    }

    public void save(Path file) throws IOException {
        Files.writeString(file, dump());
    }
}
