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
    private final Path directory;
    private ExtensionProfiles profiles;
    private final Map<String, String> trustedLoaded = new LinkedHashMap<>();
    private final Map<String, String> failedHashes = new LinkedHashMap<>();
    private final Map<String, String> activationFailures = new LinkedHashMap<>();
    private Map<String,List<String>> languageTarget;
    private final Map<String,List<String>> contributedCommands = new LinkedHashMap<>();
    private final Map<String, Loaded> loaded = new LinkedHashMap<>();
    private final Map<String,Map<String,List<String>>> languages = new LinkedHashMap<>();
    private final Map<String,Map<String,List<String>>> npmInstallers = new LinkedHashMap<>();
    record FormatterEntry(String language, String title, ExtensionContext.Formatter formatter) {}
    private final Map<String,List<FormatterEntry>> formatters = new LinkedHashMap<>();
    List<FormatterEntry> formatters(String language) { return formatters.values().stream().flatMap(List::stream).filter(f -> f.language().equalsIgnoreCase(language)).toList(); }
    private record Loaded(URLClassLoader loader, Lifetime lifetime, List<FrameExtension> plugins, List<String> actions) {}
    private record ThemeContribution(Path path, ch.framedev.theme.Theme theme) {}
    private static final class Lifetime {
        private volatile boolean live = true;
        private boolean initializing = true;
        void check() {
            if (!live) throw new IllegalStateException("Extension no longer active");
        }
        void stop() { live = false; }
    }
    private static final java.util.logging.Logger LOG = java.util.logging.Logger.getLogger(ExtensionHost.class.getName());

    // ServiceLoader may wrap a provider's constructor error. Never swallow fatal VM failures.
    @SuppressWarnings("removal")
    private static void rethrowFatal(Throwable error) {
        var seen = Collections.newSetFromMap(new IdentityHashMap<Throwable,Boolean>());
        for (Throwable cause = error; cause != null && seen.add(cause); cause = cause.getCause()) {
            if (cause instanceof VirtualMachineError fatal) throw fatal;
            if (cause instanceof ThreadDeath terminated) throw terminated;

        }
    }

    private static String failureMessage(Throwable error) {
        return error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage();
    }
    private static final String PROVIDERS = "META-INF/services/ch.framedev.extensions.FrameExtension";

    ExtensionHost(Editor editor) { this(editor, Yaml.HOME.resolve("extensions")); }
    ExtensionHost(Editor editor, Path directory) { this.editor = editor; this.directory = directory; }
    void start() {
        try {
            profiles = ExtensionProfiles.open(directory);
            reconcile();
        } catch (IOException ex) {
            editor.notifyUser("Extension profiles unavailable", Objects.toString(ex.getMessage(), ex.toString()), true, "Extensions", this::show);
        }
    }

    private static boolean safeName(String name) { return ExtensionProfiles.safeJar(name); }

    private Map<String, String> enabled() {
        return profiles == null ? Map.of() : profiles.enabled();
    }

    /** Apply only the trust manifest of the selected profile, keeping unchanged extensions live. */
    private void reconcile() {
        var desired = enabled();
        var failures = new ArrayList<String>();
        var newlyFailed = new ArrayList<String>();
        var verified = new LinkedHashMap<String, String>();
        for (var entry : desired.entrySet()) {
            Path jar = directory.resolve(entry.getKey());
            try {
                if (Files.isRegularFile(jar) && digest(jar).equals(entry.getValue()))
                    verified.put(entry.getKey(), entry.getValue());
                else failures.add(entry.getKey());
            } catch (IOException ex) { failures.add(entry.getKey()); }
        }
        boolean changed = false;
        for (String name : List.copyOf(loaded.keySet())) {
            if (!verified.containsKey(name) || !Objects.equals(trustedLoaded.get(name), verified.get(name))) {
                unload(name);
                changed = true;
            }
        }
        for (var entry : verified.entrySet()) {
            String name = entry.getKey();
            if (loaded.containsKey(name)) continue;
            if (Objects.equals(failedHashes.get(name), entry.getValue())) {
                failures.add(name);
                continue;
            }
            try {
                activateInternal(directory.resolve(name));
                trustedLoaded.put(name, entry.getValue());
                failedHashes.remove(name);
                activationFailures.remove(name);
                changed = true;
            } catch (Exception | LinkageError | ServiceConfigurationError | AssertionError ex) {
                rethrowFatal(ex);
                failedHashes.put(name, entry.getValue());
                activationFailures.put(name, failureMessage(ex));
                newlyFailed.add(name + ": " + failureMessage(ex));
                LOG.log(java.util.logging.Level.WARNING, "Extension activation failed: " + name, ex);
                failures.add(name);
            }
        }
        if (changed) {
            applyLanguages();
            editor.refreshLanguageSupport();
        }
        if (!failures.isEmpty()) editor.status.setText("Profile " + profiles.active()
                + ": " + failures.size() + " extension(s) need review (see Extensions)");
        if (!newlyFailed.isEmpty()) editor.notifyUser("Extension activation failed", String.join("\n", newlyFailed), true, "Extensions", this::show);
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
    void activate(Path jar) throws Exception {
        activateInternal(jar);
        applyLanguages();
        editor.refreshLanguageSupport();
    }

    private void activateInternal(Path jar) throws Exception {
        String name = jar.getFileName().toString();
        if (loaded.containsKey(name)) return;
        checkJar(jar);
        var loader = new URLClassLoader(new java.net.URL[]{jar.toUri().toURL()}, FrameExtension.class.getClassLoader());
        var lifetime = new Lifetime();
        var plugins = new ArrayList<FrameExtension>();
        var stagedFormatters = new ArrayList<FormatterEntry>();
        var stagedThemes = new LinkedHashMap<String,ThemeContribution>();
        var installedThemes = new ArrayList<ThemeContribution>();
        var commands = new ArrayList<String>();
        var contributed = new LinkedHashMap<String,List<String>>();
        var npm = new LinkedHashMap<String,List<String>>();
        try {
            for (var provider : ServiceLoader.load(FrameExtension.class, loader).stream().toList()) {
                if (provider.type().getClassLoader() != loader) continue;
                var plugin = provider.get();
                plugins.add(plugin);
                if (plugin.apiVersion() != 1 || !plugin.id().matches("[a-zA-Z0-9_.-]+"))
                    throw new IOException("Unsupported extension API or invalid extension ID");
                plugin.activate(new ExtensionContext() {
                    public Path projectFolder() { lifetime.check(); return editor.projectDirectory(); }
                    public Optional<Path> activeFile() { lifetime.check(); return Optional.ofNullable(editor.current()).map(d -> d.path); }
                    public Optional<String> activeText() { lifetime.check(); return Optional.ofNullable(editor.current()).map(d -> d.area.getText()); }
                    public void replaceSelection(String text) {
                        lifetime.check();
                        if (editor.current() != null) editor.current().area.replaceSelection(text);
                    }
                    public void open(Path path) { lifetime.check(); editor.openPath(path); }
                    public void status(String message) { lifetime.check(); editor.status.setText(message); }
                    public void registerLanguageServer(String language,List<String> command) {
                        lifetime.check();
                        if(!language.matches("[a-z][a-z0-9-]*")||command.isEmpty()||command.stream().anyMatch(String::isBlank))
                            throw new IllegalArgumentException("Invalid language server declaration");
                        contributed.put(language,List.copyOf(command));
                    }
                    public void registerFormatter(String language,String title,ExtensionContext.Formatter formatter) {
                        lifetime.check();
                        if (!language.matches("[a-zA-Z0-9_-]+") || title.isBlank() || formatter == null)
                            throw new IllegalArgumentException("Invalid formatter");
                        stagedFormatters.add(new FormatterEntry(language,title,(source,width) -> {
                            lifetime.check();
                            try {
                                String result = formatter.format(source,width);
                                lifetime.check();
                                return result;
                            } catch (LinkageError | ServiceConfigurationError | AssertionError ex) {
                                rethrowFatal(ex);
                                throw new IOException("Extension formatter failed: " + failureMessage(ex), ex);
                            }
                        }));
                    }
                    public void registerNpmLanguageServer(String language,List<String> command,List<String> packages) {
                        lifetime.check();
                        if(packages.isEmpty() || packages.stream().anyMatch(p -> !p.matches("(@[a-z0-9._-]+/)?[a-z0-9._-]+(@[0-9][a-zA-Z0-9.+-]*)?")))
                            throw new IllegalArgumentException("Expected npm package names and optional pinned versions");
                        registerLanguageServer(language,command);
                        npm.put(language,List.copyOf(packages));
                    }
                    public void openLanguageExtensions(String language) { lifetime.check(); ServerManager.show(editor,language); }
                    public void registerTheme(String yaml) throws IOException {
                        lifetime.check();
                        var theme = new ch.framedev.theme.Theme(Yaml.parse(yaml));
                        var existing = editor.config.themes.get(theme.name());
                        if (existing == null && stagedThemes.containsKey(theme.name())) existing = stagedThemes.get(theme.name()).theme();
                        if (existing != null) {
                            if (existing.equals(theme)) return;
                            throw new IOException("Theme already exists: " + theme.name());
                        }
                        var dir = Yaml.HOME.resolve("themes");
                        Files.createDirectories(dir);
                        String key = UUID.nameUUIDFromBytes((plugin.id() + ":" + theme.name()).getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString();
                        Path installed = dir.resolve("extension-" + key + ".yml");
                        if (Files.exists(installed)) throw new IOException("Extension theme exists: " + theme.name());
                        if (lifetime.initializing) stagedThemes.put(theme.name(), new ThemeContribution(installed, theme));
                        else {
                            Sessions.write(installed, theme.yaml().dump());
                            editor.config.themes.put(theme.name(),theme);
                        }
                    }
                    public void registerCommand(String id, String title, Runnable action) {
                        lifetime.check();
                        if (!id.matches("[a-zA-Z0-9_.-]+") || title.isBlank()) throw new IllegalArgumentException("Invalid command");
                        String key = "extension." + plugin.id() + "." + id;
                        if (editor.actions.containsKey(key)) throw new IllegalArgumentException("Duplicate extension command " + key);
                        editor.actions.register(key, plugin.name() + ": " + title, () -> {
                            if (!lifetime.live) return;
                            try { action.run(); }
                            catch (RuntimeException | LinkageError | ServiceConfigurationError | AssertionError ex) {
                                rethrowFatal(ex);
                                editor.error(new IOException("Extension command failed", ex));
                            }
                        });
                        commands.add(key);
                    }
                });
            }
            if (plugins.isEmpty()) throw new IOException("No extension provider found");
            // Theme imports are staged until all providers in this JAR have activated successfully.
            for (var item : stagedThemes.values()) {
                if (Files.exists(item.path())) throw new IOException("Extension theme exists: " + item.theme().name());
                Sessions.write(item.path(), item.theme().yaml().dump());
                installedThemes.add(item);
                editor.config.themes.put(item.theme().name(),item.theme());
            }
            lifetime.initializing = false;
            loaded.put(name, new Loaded(loader, lifetime, plugins, commands));
            languages.put(name,contributed);
            npmInstallers.put(name,npm);
            formatters.put(name,stagedFormatters);
        } catch (Exception | LinkageError | ServiceConfigurationError | AssertionError ex) {
            rethrowFatal(ex);
            lifetime.stop();
            removeCommands(commands);
            for (var item : installedThemes.reversed()) {
                try {
                    editor.config.themes.remove(item.theme().name(),item.theme());
                    Files.deleteIfExists(item.path());
                } catch (IOException | RuntimeException cleanup) {
                    ex.addSuppressed(cleanup);
                }
            }
            closePluginResources(name,plugins,loader);
            throw new IOException("Extension activation failed: " + failureMessage(ex), ex);
        }
    }

    private void removeCommands(List<String> commands) {
        commands.forEach(id -> {
            var action = editor.actions.remove(id);
            if (action != null) action.setEnabled(false);
            editor.getRootPane().getActionMap().remove(id);
        });
    }

    private static void closePluginResources(String name,List<FrameExtension> plugins,URLClassLoader loader) {
        try {
            for (var plugin : plugins.reversed()) {
                try { plugin.close(); }
                catch (Exception | LinkageError | ServiceConfigurationError | AssertionError ex) {
                    rethrowFatal(ex);
                    LOG.log(java.util.logging.Level.WARNING,"Extension cleanup failed: " + name,ex);
                }
            }
        } finally {
            try { loader.close(); }
            catch (IOException | RuntimeException ex) {
                LOG.log(java.util.logging.Level.WARNING,"Extension loader cleanup failed: " + name,ex);
            }
        }
    }

    private void unload(String name) {
        trustedLoaded.remove(name);
        languages.remove(name);
        npmInstallers.remove(name);
        formatters.remove(name);
        var entry = loaded.remove(name);
        if (entry == null) return;
        entry.lifetime().stop();
        removeCommands(entry.actions());
        closePluginResources(name,entry.plugins(),entry.loader());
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
        if (editor.config == null) return;
        var target = editor.config.servers;
        if (languageTarget != target) {
            contributedCommands.clear();
            languageTarget = target;
        }
        // Remove only entries this host inserted; configured user/core commands stay intact.
        contributedCommands.forEach((id, command) -> target.remove(id, command));
        contributedCommands.clear();
        if (editor.config.settings.flag("languageServers")) {
            languages.values().forEach(map -> map.forEach((id, command) -> {
                if (!target.containsKey(id)) {
                    target.put(id, command);
                    contributedCommands.put(id, command);
                }
            }));
        }
    }

    String activeProfile() { return profiles.active(); }
    void createProfile(String name, boolean copy) throws IOException { profiles.create(name, copy); reconcile(); }
    void renameProfile(String name) throws IOException { profiles.rename(name); }
    void deleteProfile() throws IOException { profiles.deleteActive(); reconcile(); }
    void selectProfile(String name) throws IOException { profiles.select(name); reconcile(); }
    void enableExtension(String name) throws IOException {
        if (!safeName(name)) throw new IOException("Invalid extension filename");
        Path jar = directory.resolve(name);
        checkJar(jar);
        profiles.enable(name, digest(jar));
        // An explicit Enable is a retry; unrelated profile mutations do not repeatedly activate broken code.
        failedHashes.remove(name);
        activationFailures.remove(name);
        reconcile();
    }
    void disableExtension(String name) throws IOException { profiles.disable(name); failedHashes.remove(name); activationFailures.remove(name); reconcile(); }
    @FunctionalInterface
    private interface ProfileChange { void run() throws IOException; }

    void show() {
        if (profiles == null) {
            try { profiles = ExtensionProfiles.open(directory); reconcile(); }
            catch (IOException ex) { editor.error(ex); return; }
        }
        var dialog = new JDialog(editor, "Extensions", true);
        var model = new DefaultListModel<String>();
        var list = new JList<>(model);
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        ToolTipManager.sharedInstance().registerComponent(list);
        list.getAccessibleContext().setAccessibleName("Installed extensions");
        var profile = new JComboBox<String>();
        profile.getAccessibleContext().setAccessibleName("Active extension profile");
        profile.setPrototypeDisplayValue("Default extension profile");
        var note = new JLabel("Installed JARs are shared; enable trusted extensions independently per profile.");
        var refreshing = new boolean[]{false};
        Runnable refresh = () -> {
            refreshing[0] = true;
            try {
                String selected = list.getSelectedValue();
                profile.setModel(new DefaultComboBoxModel<>(profiles.names().toArray(String[]::new)));
                profile.setSelectedItem(profiles.active());
                model.clear();
                var names = new TreeSet<String>();
                names.addAll(enabled().keySet());
                try (var paths = Files.list(directory)) {
                    paths.filter(Files::isRegularFile).filter(p -> safeName(p.getFileName().toString()))
                            .forEach(p -> names.add(p.getFileName().toString()));
                } catch (IOException ex) { editor.error(ex); }
                names.forEach(model::addElement);
                if (selected != null) list.setSelectedValue(selected, true);
                note.setText("Profile: " + profiles.active() + "  •  " + loaded.size() + " enabled  •  JARs are shared");
            } finally { refreshing[0] = false; }
        };
        java.util.function.Consumer<ProfileChange> change = operation -> {
            try { operation.run(); }
            catch (Exception ex) { editor.error(ex); }
            finally { refresh.run(); }
        };
        profile.addActionListener(event -> {
            if (!refreshing[0] && profile.getSelectedItem() instanceof String name && !name.equals(profiles.active()))
                change.accept(() -> selectProfile(name));
        });
        var header = new JPanel(new BorderLayout(0, 7));
        header.setBorder(BorderFactory.createEmptyBorder(12, 12, 8, 12));
        var controls = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        controls.add(new JLabel("Profile"));
        controls.add(profile);
        controls.add(ProjectTools.button("New", () -> {
            var name = new JTextField(20);
            var copy = new JCheckBox("Copy enabled extensions from current profile");
            if (JOptionPane.showConfirmDialog(dialog, new Object[]{"Profile name", name, copy},
                    "Create extension profile", JOptionPane.OK_CANCEL_OPTION) != JOptionPane.OK_OPTION) return;
            change.accept(() -> createProfile(name.getText(), copy.isSelected()));
        }));
        controls.add(ProjectTools.button("Rename", () -> {
            String name = JOptionPane.showInputDialog(dialog, "Profile name", profiles.active());
            if (name != null) change.accept(() -> renameProfile(name));
        }));
        controls.add(ProjectTools.button("Delete profile", () -> {
            if (profiles.names().size() == 1) {
                JOptionPane.showMessageDialog(dialog, "Keep at least one extension profile.", "Extension profiles",
                        JOptionPane.INFORMATION_MESSAGE);
                return;
            }
            if (JOptionPane.showConfirmDialog(dialog, "Delete profile '" + profiles.active()
                    + "'? Installed extensions and other profiles will not be removed.",
                    "Delete profile", JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE) == JOptionPane.YES_OPTION)
                change.accept(this::deleteProfile);
        }));
        header.add(controls, BorderLayout.NORTH);
        header.add(note, BorderLayout.SOUTH);
        list.setCellRenderer(new DefaultListCellRenderer() {
            @Override public java.awt.Component getListCellRendererComponent(JList<?> owner,Object value,int index,boolean selected,boolean focus) {
                String name = value.toString();
                String state = loaded.containsKey(name) ? "Enabled" : enabled().containsKey(name)
                        ? (Files.isRegularFile(directory.resolve(name)) ? "Needs review" : "Missing") : "Disabled";
                var cell = super.getListCellRendererComponent(owner, state + "  |  " + name, index,selected,focus);
                setToolTipText(activationFailures.get(name));
                return cell;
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
            if (JOptionPane.showConfirmDialog(dialog, "Enable " + name + " in '" + profiles.active()
                    + "'? Java plugins run with your normal account permissions. Only enable trusted code.",
                    "Trust extension", JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE) != JOptionPane.YES_OPTION) return;
            try {
                change.accept(() -> enableExtension(name));

            } catch (Exception ex) { editor.error(ex); }
        }));
        buttons.add(ProjectTools.button("Disable", () -> {
            String name = list.getSelectedValue();
            if (name != null) change.accept(() -> disableExtension(name));
        }));
        buttons.add(ProjectTools.button("Close", dialog::dispose));
        dialog.add(header, BorderLayout.NORTH);
        dialog.add(new JScrollPane(list), BorderLayout.CENTER);
        dialog.add(buttons, BorderLayout.SOUTH);
        refresh.run();
        dialog.setSize(760,420);
        dialog.setLocationRelativeTo(editor);
        dialog.setVisible(true);
    }
    @Override public void close() { for (String name : List.copyOf(loaded.keySet())) unload(name); applyLanguages(); }
}
