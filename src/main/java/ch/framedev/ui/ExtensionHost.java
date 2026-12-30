package ch.framedev.ui;

import ch.framedev.config.Yaml;
import ch.framedev.extensions.*;
import javax.swing.*;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.io.IOException;
import java.net.URLClassLoader;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.jar.JarFile;

/** Explicit opt-in loader. Java extensions are trusted local code, not sandboxed scripts. */
final class ExtensionHost implements AutoCloseable {
    private final Editor editor;
    private final Path directory = Yaml.HOME.resolve("extensions");
    private final Path enabledFile = directory.resolve("enabled.txt");
    private final Map<String, String> enabled = new LinkedHashMap<>();
    private final Map<String, Loaded> loaded = new LinkedHashMap<>();
    private final Map<String,Map<String,List<String>>> languages = new LinkedHashMap<>();
    private final Map<String,Map<String,List<String>>> npmInstallers = new LinkedHashMap<>();
    record FormatterEntry(String language, String title, ExtensionContext.Formatter formatter) {}
    private final Map<String,List<FormatterEntry>> formatters = new LinkedHashMap<>();
    List<FormatterEntry> formatters(String language) { return formatters.values().stream().flatMap(List::stream).filter(f -> f.language().equalsIgnoreCase(language)).toList(); }
    private record Loaded(URLClassLoader loader, List<FrameExtension> plugins, List<String> actions) {}
    private static final String PROVIDERS = "META-INF/services/ch.framedev.extensions.FrameExtension";

    ExtensionHost(Editor editor) { this.editor = editor; }
    void start() {
        try {
            Files.createDirectories(directory);
            if (Files.isRegularFile(enabledFile)) {
                for (String line : Files.readAllLines(enabledFile)) {
                    String[] parts = line.split("\\t", 2);
                    if (parts.length != 2 || !safeName(parts[0]) || !parts[1].matches("[0-9a-f]{64}")) continue;
                    enabled.put(parts[0], parts[1]);
                    Path jar = directory.resolve(parts[0]);
                    try {
                        if (Files.isRegularFile(jar) && digest(jar).equals(parts[1])) activate(jar);
                    } catch (Exception | LinkageError ex) {
                        editor.status.setText("Extension failed: " + parts[0] + " (see Extensions)");
                    }
                }
            }
        } catch (IOException ex) { editor.status.setText("Extension settings unavailable"); }
    }
    private static boolean safeName(String name) {
        return name.matches("[a-zA-Z0-9_.-]+\\.jar") && !name.equals(".jar");
    }
    static String digest(Path path) throws IOException {
        try {
            var md = MessageDigest.getInstance("SHA-256");
            try (var in = Files.newInputStream(path)) {
                byte[] bytes = new byte[8192];
                for (int length; (length = in.read(bytes)) >= 0;) md.update(bytes,0,length);
            }
            return HexFormat.of().formatHex(md.digest());
        } catch (java.security.NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }
    static void checkJar(Path jar) throws IOException {
        try (JarFile file = new JarFile(jar.toFile())) {
            if (file.getJarEntry(PROVIDERS) == null) throw new IOException("Not a Frame extension: missing " + PROVIDERS);
        }
    }
    private void save() throws IOException {
        var text = new StringBuilder();
        enabled.forEach((name, hash) -> text.append(name).append('\t').append(hash).append('\n'));
        Sessions.write(enabledFile, text.toString());
    }
    void activate(Path jar) throws Exception {
        String name = jar.getFileName().toString();
        if (loaded.containsKey(name)) return;
        checkJar(jar);
        var loader = new URLClassLoader(new java.net.URL[]{jar.toUri().toURL()}, FrameExtension.class.getClassLoader());
        var plugins = new ArrayList<FrameExtension>();
        var commands = new ArrayList<String>();
        var contributed = new LinkedHashMap<String,List<String>>();
        var npm = new LinkedHashMap<String,List<String>>();
        try {
            for (var provider : ServiceLoader.load(FrameExtension.class, loader).stream().toList()) {
                if (provider.type().getClassLoader() != loader) continue;
                var plugin = provider.get();
                if (plugin.apiVersion() != 1 || !plugin.id().matches("[a-zA-Z0-9_.-]+"))
                    throw new IOException("Unsupported extension API or invalid extension ID");
                plugins.add(plugin);
                plugin.activate(new ExtensionContext() {
                    public Path projectFolder() { return editor.projectDirectory(); }
                    public Optional<Path> activeFile() { return Optional.ofNullable(editor.current()).map(d -> d.path); }
                    public Optional<String> activeText() { return Optional.ofNullable(editor.current()).map(d -> d.area.getText()); }
                    public void replaceSelection(String text) {
                        if (editor.current() != null) editor.current().area.replaceSelection(text);
                    }
                    public void open(Path path) { editor.openPath(path); }
                    public void status(String message) { editor.status.setText(message); }
                    public void registerLanguageServer(String language,List<String> command) {
                        if(!language.matches("[a-z][a-z0-9-]*")||command.isEmpty()||command.stream().anyMatch(String::isBlank))
                            throw new IllegalArgumentException("Invalid language server declaration");
                        contributed.put(language,List.copyOf(command));
                    }
                    public void registerFormatter(String language,String title,ExtensionContext.Formatter formatter) {
                        if (!language.matches("[a-zA-Z0-9_-]+") || title.isBlank() || formatter == null)
                            throw new IllegalArgumentException("Invalid formatter");
                        formatters.computeIfAbsent(name,k->new ArrayList<>()).add(new FormatterEntry(language,title,formatter));
                    }
                    public void registerNpmLanguageServer(String language,List<String> command,List<String> packages) {
                        if(packages.isEmpty() || packages.stream().anyMatch(p -> !p.matches("(@[a-z0-9._-]+/)?[a-z0-9._-]+(@[0-9][a-zA-Z0-9.+-]*)?")))
                            throw new IllegalArgumentException("Expected npm package names and optional pinned versions");
                        registerLanguageServer(language,command);
                        npm.put(language,List.copyOf(packages));
                    }
                    public void openLanguageExtensions(String language) { ServerManager.show(editor,language); }
                    public void registerTheme(String yaml) throws IOException {
                        var theme = new ch.framedev.theme.Theme(Yaml.parse(yaml));
                        var existing = editor.config.themes.get(theme.name());
                        if (existing != null) {
                            if (existing.equals(theme)) return;
                            throw new IOException("Theme already exists: " + theme.name());
                        }
                        var dir = Yaml.HOME.resolve("themes");
                        Files.createDirectories(dir);
                        String key = UUID.nameUUIDFromBytes((plugin.id() + ":" + theme.name()).getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString();
                        Path installed = dir.resolve("extension-" + key + ".yml");
                        if (Files.exists(installed)) throw new IOException("Extension theme exists: " + theme.name());
                        Sessions.write(installed, theme.yaml().dump());
                        editor.config.themes.put(theme.name(), theme);
                    }
                    public void registerCommand(String id, String title, Runnable action) {
                        if (!id.matches("[a-zA-Z0-9_.-]+") || title.isBlank()) throw new IllegalArgumentException("Invalid command");
                        String key = "extension." + plugin.id() + "." + id;
                        if (editor.actions.containsKey(key)) throw new IllegalArgumentException("Duplicate extension command " + key);
                        editor.actions.register(key, plugin.name() + ": " + title, () -> {
                            try { action.run(); }
                            catch (RuntimeException | LinkageError ex) {
                                editor.error(new IOException("Extension command failed", ex));
                            }
                        });
                        commands.add(key);
                    }
                });
            }
            if (plugins.isEmpty()) throw new IOException("No extension provider found");
            loaded.put(name, new Loaded(loader, plugins, commands));
            languages.put(name,contributed);
            npmInstallers.put(name,npm);
            applyLanguages();
            editor.refreshLanguageSupport();
        } catch (Exception | LinkageError | ServiceConfigurationError ex) {
            formatters.remove(name);
            for (String command : commands) editor.actions.remove(command);
            for (var plugin : plugins) try { plugin.close(); } catch (Exception ignored) {}
            loader.close();
            throw new IOException("Extension activation failed: " + ex.getMessage(), ex);
        }
    }
    private void unload(String name) {
        languages.remove(name);
        npmInstallers.remove(name);
        formatters.remove(name);
        var entry = loaded.remove(name);
        if (entry == null) return;
        entry.actions().forEach(editor.actions::remove);
        for (var plugin : entry.plugins()) try { plugin.close(); } catch (Exception ignored) {}
        try { entry.loader().close(); } catch (IOException ignored) {}
    }
    boolean languageEnabled(String language) {
        String id = ch.framedev.config.LanguagePacks.id(language);
        if (ch.framedev.config.LanguagePacks.forLanguage(id).map(ch.framedev.config.LanguagePacks.Pack::core).orElse(false)) return true;
        return languages.values().stream().anyMatch(map -> map.containsKey(id));
    }
    List<String> languageServerPackages(String language) {
        String id = ch.framedev.config.LanguagePacks.id(language);
        if (id.equals("yaml")) return List.of("yaml-language-server@2.0.0");
        if (id.equals("json")) return List.of("vscode-langservers-extracted@4.10.0");
        return npmInstallers.values().stream().map(map -> map.get(id)).filter(java.util.Objects::nonNull)
                .findFirst().orElse(List.of());
    }
    void applyLanguages() {
        if(editor.config!=null&&editor.config.settings.flag("languageServers"))
            languages.values().forEach(map->map.forEach(editor.config.servers::putIfAbsent));
    }
    void show() {
        var dialog = new JDialog(editor, "Extensions", true);
        var model = new DefaultListModel<String>();
        var list = new JList<>(model);
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        var note = new JLabel("Install and enable trusted Java extension JARs. Commands appear in the command palette.");
        note.setBorder(BorderFactory.createEmptyBorder(12, 12, 12, 12));
        Runnable refresh = () -> {
            model.clear();
            try (var paths = Files.list(directory)) {
                paths.filter(p -> safeName(p.getFileName().toString())).sorted().forEach(p -> model.addElement(p.getFileName().toString()));
            } catch (IOException ex) { editor.error(ex); }
        };
        list.setCellRenderer(new DefaultListCellRenderer() {
            @Override public java.awt.Component getListCellRendererComponent(JList<?> owner,Object value,int index,boolean selected,boolean focus) {
                String name = value.toString();
                return super.getListCellRendererComponent(owner,
                        (loaded.containsKey(name) ? "Enabled  |  " : enabled.containsKey(name) ? "Needs review  |  " : "Disabled  |  ") + name,
                        index,selected,focus);
            }
        });
        var buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        buttons.add(ProjectTools.button("Language Extensions", () -> { dialog.dispose(); ServerManager.show(editor); }));
        buttons.add(ProjectTools.button("Install JAR", () -> {
            var picker = new JFileChooser();
            picker.setFileFilter(new javax.swing.filechooser.FileNameExtensionFilter("Java extension JAR", "jar"));
            if(picker.showOpenDialog(dialog) != JFileChooser.APPROVE_OPTION) return;
            try {
                Path source = picker.getSelectedFile().toPath();
                String name = source.getFileName().toString();
                if (!safeName(name)) throw new IOException("Use a simple .jar filename");
                checkJar(source);
                Files.copy(source,directory.resolve(name));
                refresh.run();
                list.setSelectedValue(name,true);
            } catch (Exception ex) { editor.error(ex); }
        }));
        buttons.add(ProjectTools.button("Enable", () -> {
            String name = list.getSelectedValue();
            if (name == null || loaded.containsKey(name)) return;
            if (JOptionPane.showConfirmDialog(dialog, "Enable " + name + "? Java plugins run with your normal account permissions. Only enable trusted code.",
                    "Trust extension", JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE) != JOptionPane.YES_OPTION) return;
            try {
                Path jar = directory.resolve(name);
                activate(jar);
                enabled.put(name,digest(jar));
                save();
                refresh.run();
            } catch (Exception ex) { editor.error(ex); }
        }));
        buttons.add(ProjectTools.button("Disable", () -> {
            String name = list.getSelectedValue();
            if (name == null) return;
            unload(name);enabled.remove(name);
            try { save(); editor.reload(); refresh.run(); } catch (IOException ex) { editor.error(ex); }
        }));
        buttons.add(ProjectTools.button("Close", dialog::dispose));
        dialog.add(note,BorderLayout.NORTH);dialog.add(new JScrollPane(list),BorderLayout.CENTER);dialog.add(buttons,BorderLayout.SOUTH);
        refresh.run();
        dialog.setSize(680,360);dialog.setLocationRelativeTo(editor);dialog.setVisible(true);
    }
    @Override public void close() { for (String name : List.copyOf(loaded.keySet())) unload(name); }
}
