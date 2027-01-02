package ch.framedev.config;

import static ch.framedev.config.Yaml.HOME;

import ch.framedev.syntax.Language;
import ch.framedev.theme.Theme;

import java.io.*;
import java.nio.file.*;
import java.util.*;

import javax.swing.KeyStroke;

public class Config {
    public final Map<String, Theme> themes = new LinkedHashMap<>();
    public final Map<String, Language> languages = new HashMap<>();
    public final Yaml settings, layout, keys;
    public final Runners runners;
    public final Map<String, String> icons = new HashMap<>();
    public final Completions completions;
    public final Map<String, List<String>> servers = new HashMap<>();
    public Theme theme;

    private static final Path BACKUP = HOME.resolve("last-good.yml");
    private final Yaml source;

    public static Config recover(Set<String> actions) throws IOException {
        try {
            return new Config(actions, false, Yaml.read(BACKUP));
        } catch (Exception invalid) {
            return new Config(actions, true, null);
        }
    }

    public Config(Set<String> actions, boolean defaults) throws IOException {
        this(actions, defaults, null);
    }

    private Config(Set<String> actions, boolean defaults, Yaml cached) throws IOException {
        source = cached == null ? new Yaml(new LinkedHashMap<>()) : cached;
        if (cached != null) defaults = false;

        settings = read("settings", defaults);
        layout = read("layout", defaults);
        keys = read("keybindings", defaults);
        runners = new Runners(readOptional("runners", defaults, cached));
        var fileIcons = readOptional("icons", defaults, cached);
        for (var key : fileIcons.data().keySet())
            icons.put(key.toLowerCase(Locale.ROOT), fileIcons.str(key));
        completions = new Completions(readOptional("completions", defaults, cached));
        var serverConfig = readOptional("servers", defaults, cached);
        includeNewEditorActions();
        for (var id :
                List.of(
                        "autoComplete",
                        "restoreSession",
                        "autosave",
                        "minimap",
                        "rainbow",
                        "guides",
                        "breadcrumbs")) settings.flag(id);
        if (settings.flag("languageServers")) {
            for (String id : serverConfig.data().keySet()) {
                var command = serverConfig.list(id);
                if (command.isEmpty())
                    throw new IllegalArgumentException("Missing server command for " + id);
                servers.put(id, command);
            }
        }
        // Existing profiles predate built-in XML; preserve explicit commands but add the new default.
        if(settings.flag("languageServers"))servers.putIfAbsent("xml",LanguagePacks.forLanguage("xml").orElseThrow().command());
        settings.data().putIfAbsent(InterfaceScale.KEY,100);
        if(!InterfaceScale.valid(settings.data().get(InterfaceScale.KEY)))throw new IllegalArgumentException("Choose a supported interface scale");
        settings.number("terminalFontSize", 8, 72);
        settings.flag("terminalUseFileDirectory");
        settings.flag("zoomWithCtrl");
        if (!(settings.data().get("shell") instanceof String))
            throw new IllegalArgumentException("Expected shell path or empty string");
        settings.number("width", 500, 10000);
        settings.number("height", 350, 10000);
        settings.number("tabSize", 1, 16);
        settings.number("javaTabSize", 1, 16);
        settings.number("yamlTabSize", 1, 9);
        settings.number("xmlTabSize", 1, 16);
        settings.flag("xmlSpaces");
        settings.flag("spaces");
        settings.flag("javaSpaces");
        for (String k : List.of("wordWrap", "lineNumbers", "folding")) settings.flag(k);
        layout.flag("status");
        layout.flag("explorer");
        layout.number("explorerWidth", 80, 2000);
        if (!List.of("left", "right").contains(layout.str("explorerSide")))
            throw new IllegalArgumentException("explorerSide must be left or right");
        if (layout.data().get("activityBar") == null)
            layout.data().put("activityBar", read("layout", true).list("activityBar"));
        var ids = new ArrayList<>(layout.list("toolbar"));
        ids.addAll(layout.list("activityBar"));
        var menus = layout.group("menus");
        for (String m : menus.data().keySet()) ids.addAll(menus.list(m));
        Set<KeyStroke> used = new HashSet<>();
        for (String k : keys.data().keySet()) {
            var key = Platform.shortcut(keys.str(k));
            if (key == null || !used.add(key))
                throw new IllegalArgumentException("Invalid or duplicate shortcut for " + k);
            ids.add(k);
        }
        for (String id : ids)
            if (!actions.contains(id)) throw new IllegalArgumentException("Unknown action " + id);
        if (defaults) {
            for (String s : Yaml.THEMES) add(new Theme(read("themes/" + s, true)));
            for (String s : List.of("example", "toml", "generic"))
                add(Language.from(read("languages/" + s, true)));
        } else {
            if (cached == null) {
                for (String dir : List.of("themes", "languages"))
                    for (Path p : Yaml.files(dir))
                        source.data().put(dir + "/" + p.getFileName(), Yaml.read(p).data());
            }
            for (String key : source.data().keySet()) {
                if (key.startsWith("themes/")) add(new Theme(source.group(key)));
                if (key.startsWith("languages/")) add(Language.from(source.group(key)));
            }
        }
        theme = themes.get(settings.str("theme"));
        if (theme == null)
            throw new IllegalArgumentException("Unknown theme " + settings.str("theme"));
    }

    /**
     * Apply profile overrides to a separate effective configuration. Never save or backup
     * this overlay as global YAML; the shared Config remains unchanged.
     */
    public Config withProfilePreferences(Set<String> actions, ProfilePreferences preferences) throws IOException {
        if(preferences==null||preferences.isEmpty())return this;
        var effective=new Config(actions,false,Yaml.parse(source.dump()));
        preferences.settings().forEach(effective.settings.data()::put);
        effective.theme=effective.themes.get(effective.settings.str("theme"));
        if(effective.theme==null)throw new IllegalArgumentException("Unknown profile theme "+effective.settings.str("theme"));
        if(preferences.shortcuts()!=null){
            // A full explicit map distinguishes unassigned commands from inherited shortcuts.
            // Obsolete commands are retained on disk but not installed in the current workbench.
            var selected=new LinkedHashMap<String,Object>();
            Set<KeyStroke> used=new HashSet<>();
            for(var entry:preferences.shortcuts().entrySet()){
                if(!actions.contains(entry.getKey())||entry.getKey().startsWith("extension."))continue;
                KeyStroke stroke=Platform.shortcut(entry.getValue());
                if(stroke==null||!used.add(stroke))throw new IllegalArgumentException("Invalid or duplicate profile shortcut for "+entry.getKey());
                selected.put(entry.getKey(),entry.getValue());
            }
            effective.keys.data().clear();
            effective.keys.data().putAll(selected);
        }
        var accessible=new HashSet<>(effective.keys.data().keySet());
        accessible.addAll(effective.layout.list("toolbar"));accessible.addAll(effective.layout.list("activityBar"));
        var menus=effective.layout.group("menus");
        for(String menu:menus.data().keySet())accessible.addAll(menus.list(menu));
        if(Collections.disjoint(accessible,List.of("settings","palette","quickOpen","everywhere")))
            throw new IllegalArgumentException("Keep Settings or Command Palette accessible in this profile.");
        return effective;
    }

    // Upgrade the original defaults in memory, preserving custom menus and key assignments on disk.
    private void includeNewEditorActions() throws IOException {
        var migratedSettings = List.of(
                        "javaTabSize",
                        "yamlTabSize",
                        "xmlTabSize",
                        "xmlSpaces",
                        "javaSpaces",
                        "spaces",
                        "restoreSession",
                        "autosave",
                        "minimap",
                        "rainbow",
                        "guides",
                        "breadcrumbs",
                        "languageServers",
                        "autoUpdateLanguageServers",
                        "autoComplete",
                        "zoomWithCtrl",
                        "terminalUseFileDirectory",
                        "shell",
                        "terminalFontSize");
        if (migratedSettings.stream().anyMatch(id -> settings.data().get(id) == null)) {
            var defaults = read("settings", true);
            for (String id : migratedSettings) settings.data().putIfAbsent(id, defaults.data().get(id));
        }
        // Existing profiles predate this opt-in source-editing preference.
        // A missing, null, or non-Boolean value must never enable automatic
        // import edits or make Save / Settings throw. Preserve valid Boolean
        // choices, and migrate only the effective configuration, not user YAML.
        if (!(settings.data().get("javaOrganizeImportsOnSave") instanceof Boolean))
            settings.data().put("javaOrganizeImportsOnSave", read("settings", true).flag("javaOrganizeImportsOnSave"));
        // Help commands must remain reachable after upgrading older layouts. Respect a renamed
        // or custom Help menu and only append commands not already present anywhere in the menus.
        var configuredMenus=layout.group("menus");
        var missingHelp=new LinkedHashSet<>(List.of("checkUpdates","whatsNew"));
        String helpTitle=configuredMenus.data().keySet().stream().filter(title->title.equalsIgnoreCase("Help")).findFirst().orElse(null);
        for(String title:configuredMenus.data().keySet()){
            var items=configuredMenus.list(title);
            if(helpTitle==null&&(items.contains("checkUpdates")||items.contains("whatsNew")))helpTitle=title;
            missingHelp.removeAll(items);
        }
        if(!missingHelp.isEmpty()){
            if(helpTitle==null)helpTitle="Help";
            var items=new ArrayList<String>();
            if(configuredMenus.data().containsKey(helpTitle))items.addAll(configuredMenus.list(helpTitle));
            items.addAll(missingHelp);
            configuredMenus.data().put(helpTitle,items);
        }
        if (Boolean.TRUE.equals(layout.data().get("workbenchCustomized"))) return;
        var menus = layout.group("menus");
        var bundled = read("layout", true);
        var defaultMenus = bundled.group("menus");
        if (List.of("new", "open", "folder", "save", "saveAs", "close", "exit")
                        .equals(menus.data().get("File"))
                || List.of("new", "open", "folder", "save", "saveAs", "close", "settings", "exit")
                        .equals(menus.data().get("File")))
            menus.data().put("File", defaultMenus.list("File"));
        if (List.of("undo", "redo", "cut", "copy", "paste", "selectAll", "find")
                .equals(menus.data().get("Edit")))
            menus.data().put("Edit", defaultMenus.list("Edit"));
        if (List.of("explorer", "wrap", "syntax", "themes", "config", "reload")
                .equals(menus.data().get("View")))
            menus.data().put("View", defaultMenus.list("View"));
        var toolbar = layout.list("toolbar");
        if (toolbar.contains("run")) {
            var expanded = new ArrayList<>(toolbar);
            for (String action : List.of("runProject", "runConfig", "debug"))
                if (!expanded.contains(action)) expanded.add(Math.min(expanded.size(), expanded.indexOf("run") + 1), action);
            layout.data().put("toolbar", expanded);
        }
        if (toolbar.equals(
                        List.of("new", "open", "folder", "save", "undo", "redo", "find", "themes"))
                || toolbar.equals(
                        List.of(
                                "new",
                                "open",
                                "folder",
                                "save",
                                "undo",
                                "redo",
                                "find",
                                "terminal",
                                "themes",
                                "settings"))) layout.data().put("toolbar", bundled.list("toolbar"));

        var fileItems = new ArrayList<>(menus.list("File"));
        if (!fileItems.contains("closeProject")) {
            int position = fileItems.indexOf("exit");
            fileItems.add(position < 0 ? fileItems.size() : position, "closeProject");
            menus.data().put("File", fileItems);
        }
        var viewItems = new ArrayList<>(menus.list("View"));
        if (!viewItems.contains("notifications")) viewItems.add("notifications");
        if (!viewItems.contains("searchProject")) viewItems.add(Math.min(1,viewItems.size()),"searchProject");
        if(menus.data().containsKey("Window")){
            var windowItems=new ArrayList<>(menus.list("Window"));
            if(!windowItems.contains("searchProject")){windowItems.add(0,"searchProject");menus.data().put("Window",windowItems);}
        }
        menus.data().put("View", viewItems);
        if (!viewItems.contains("extensions")) {
            viewItems.add("extensions");
            menus.data().put("View", viewItems);
        }
        if(!viewItems.contains("backToProject")){
            int position=viewItems.indexOf("config");
            viewItems.add(position<0?viewItems.size():position+1,"backToProject");
            menus.data().put("View",viewItems);
        }
        if (menus.data().containsKey("Code")) {
            var codeItems = new ArrayList<>(menus.list("Code"));
            if (!codeItems.contains("formatWith")) codeItems.add("formatWith");
            menus.data().put("Code", codeItems);
        }
        var shortcuts = read("keybindings", true);
        if (menus.data().containsKey("Project")) {
            var projectItems = new ArrayList<>(menus.list("Project"));
            if (!projectItems.contains("runProject")) {
                projectItems.add("runProject");
            }
            if (!projectItems.contains("stopRun")) projectItems.add("stopRun");
            if (!projectItems.contains("refreshDependencies")) projectItems.add("refreshDependencies");
            if (!projectItems.contains("forceRefreshDependencies")) projectItems.add("forceRefreshDependencies");
            if (!projectItems.contains("cleanWorkspace")) projectItems.add("cleanWorkspace");
            if (!projectItems.contains("stepOut")) projectItems.add("stepOut");
            if (!projectItems.contains("testExplorer")) projectItems.add("testExplorer");
            if (!projectItems.contains("clearBreakpoints")) projectItems.add("clearBreakpoints");
            menus.data().put("Project", projectItems);
        }
        if (!keys.data().containsKey("runProject") &&
                !keys.data().containsValue("ctrl shift F5"))
            keys.data().put("runProject", "ctrl shift F5");
        var previous = new HashSet<>(shortcuts.data().keySet());
        var additions = new ArrayList<String>();
        additions.add("stepOut");
        if (!layout.data().containsKey("workbenchVersion")) {
            if(Integer.valueOf(5).equals(layout.data().get("workbenchVersion"))){
            for(var entry:Map.of("Edit","pasteOrganizeImports","Help","diagnostics").entrySet()){
                var standard=defaultMenus.list(entry.getKey());
                if(menus.data().containsKey(entry.getKey())&&menus.list(entry.getKey()).equals(standard.stream().filter(id->!id.equals(entry.getValue())).toList()))
                    menus.data().put(entry.getKey(),standard);
            }
            additions.add("pasteOrganizeImports");
            layout.data().put("workbenchVersion",6);
        }
        for (String title : List.of("Navigate", "Code", "Project", "Window")) {
                var menu = defaultMenus.list(title);
                menus.data().putIfAbsent(title, menu);
                additions.addAll(menu);
            }
            layout.data().put("workbenchVersion", 1);
        }
        if (Integer.valueOf(1).equals(layout.data().get("workbenchVersion"))) {
            for (String title : List.of("Navigate", "Code")) {
                var items = new ArrayList<>(menus.list(title));
                for (var id : defaultMenus.list(title))
                    if (!items.contains(id)) {
                        items.add(id);
                        additions.add(id);
                    }
                menus.data().put(title, items);
            }
            if (toolbar.equals(
                    List.of(
                            "new",
                            "open",
                            "folder",
                            "save",
                            "undo",
                            "redo",
                            "find",
                            "run",
                            "terminal",
                            "themes",
                            "settings"))) layout.data().put("toolbar", bundled.list("toolbar"));
            layout.data().put("workbenchVersion", 2);
        }
        if (Integer.valueOf(2).equals(layout.data().get("workbenchVersion"))) {
            for (String title : List.of("File", "Project")) {
                if (!menus.data().containsKey(title)) continue;
                var ids = new ArrayList<>(menus.list(title));
                for (var id : defaultMenus.list(title)) {
                    if (List.of("newJava", "addJars", "gradle").contains(id) && !ids.contains(id))
                        ids.add(Math.min(defaultMenus.list(title).indexOf(id), ids.size()), id);
                }
                menus.data().put(title, ids);
            }
            layout.data().put("workbenchVersion", 3);
        }
        if(Integer.valueOf(3).equals(layout.data().get("workbenchVersion"))){
            // Upgrade the previous standard menus only. Preserve hand-edited/nonstandard order.
            var navigation=List.of("workspaceSymbols","recentLocations","focusBreadcrumbs");
            var windows=List.of("pinTab","nextTab","previousTab","moveTabLeft","moveTabRight","focusOtherGroup","moveOtherGroup");
            for(var entry:Map.of("Navigate",navigation,"Window",windows).entrySet()){
                String title=entry.getKey();var standard=defaultMenus.list(title);
                if(!menus.data().containsKey(title))continue;
                var oldStandard=standard.stream().filter(id->!entry.getValue().contains(id)).toList();
                if(menus.list(title).equals(oldStandard))menus.data().put(title,standard);
                // Only missing, non-colliding default shortcuts are added by the existing validator below.
                additions.addAll(entry.getValue());
            }
            layout.data().put("workbenchVersion",4);
        }
        if(Integer.valueOf(4).equals(layout.data().get("workbenchVersion"))){
            // Add Java commands to the stock Code menu only; preserve customized menus
            // and let the normal shortcut collision check protect existing bindings.
            var javaCommands=List.of("parameterInfo","javaSymbolDocumentation","organizeJavaImports","inspectJavaProject");
            var standard=defaultMenus.list("Code");
            if(menus.data().containsKey("Code") &&
                    menus.list("Code").equals(standard.stream().filter(id->!javaCommands.contains(id)).toList()))
                menus.data().put("Code",standard);
            additions.addAll(javaCommands);
            layout.data().put("workbenchVersion",5);
        }
        for (String title : List.of("Navigate", "Code", "Project", "Window"))
            previous.removeAll(defaultMenus.list(title));
        previous.removeAll(List.of("run", "complete"));
        var original = new HashSet<>(previous);
        original.removeAll(List.of("terminal", "resetZoom", "settings"));
        if (keys.data().keySet().equals(previous) || keys.data().keySet().equals(original))
            additions.addAll(List.of("terminal", "resetZoom", "settings", "run", "complete"));
        for (String id : additions) {
            if (!shortcuts.data().containsKey(id)) continue;
            String binding = shortcuts.str(id);
            if (!keys.data().containsKey(id)
                    && keys.data().keySet().stream()
                            .noneMatch(
                                    key ->
                                            Platform.shortcut(binding)
                                                    .equals(Platform.shortcut(keys.str(key))))) {
                keys.data().put(id, binding);
            }
        }
    }

    public void savePreferences(Set<String> actions, Map<Path, String> originals)
            throws IOException {
        savePreferences(actions, originals, Map.of());
    }

    /**
     * Validate and save the complete preferences draft as one transaction. Advanced YAML
     * files retain their user-authored text and comments; unchanged files are not rewritten.
     */
    public void savePreferences(Set<String> actions, Map<Path, String> originals,
                                Map<Path, String> advanced) throws IOException {
        var candidate = Yaml.parse(source.dump());
        var disk = new Config(actions, false);
        var files = new LinkedHashMap<Path, String>();
        for (var original : originals.entrySet()) {
            var path = preferencePath(original.getKey());
            if (!Files.readString(path).equals(original.getValue()))
                throw new IOException(path.getFileName() + " changed on disk. Reopen Settings to load the changes.");
        }
        for (var entry : advanced.entrySet()) {
            Path path = preferencePath(entry.getKey());
            if (!originals.containsKey(path))
                throw new IOException("Missing original settings snapshot for " + path.getFileName());
            String key = HOME.relativize(path).toString().replace(File.separatorChar, '/');
            if (List.of("settings.yml", "layout.yml", "keybindings.yml").contains(key))
                throw new IOException("Use the settings controls to edit " + key);
            if (entry.getValue().equals(originals.get(path))) continue;
            try {
                var edited = Yaml.parse(entry.getValue());
                String group = key.contains("/") ? key : key.substring(0, key.length() - 4);
                if (group.equals("executables")) {
                    for (String executable : edited.data().keySet()) {
                        if (!executable.matches("[a-zA-Z0-9_.-]+"))
                            throw new IllegalArgumentException("Invalid executable name " + executable);
                        if (!Path.of(Platform.expandEnvironment(edited.str(executable))).isAbsolute())
                            throw new IllegalArgumentException("Use an absolute path for " + executable);
                    }
                } else if (group.equals("servers")) {
                    for (String server : edited.data().keySet())
                        if (edited.list(server).isEmpty())
                            throw new IllegalArgumentException("Missing command for " + server);
                }
                // Associate schema errors with the edited file before cross-file validation.
                if (group.equals("runners")) new Runners(edited);
                if (group.equals("completions")) new Completions(edited);
                if (group.equals("icons"))
                    for (String extension : edited.data().keySet()) edited.str(extension);
                if (group.startsWith("themes/")) new Theme(edited);
                if (group.startsWith("languages/")) Language.from(edited);
                candidate.data().put(group, edited.data());
                files.put(path, entry.getValue());
            } catch (RuntimeException ex) {
                throw new IllegalArgumentException(key + ": " + ex.getMessage(), ex);
            }
        }
        // Run the same validation as reload, including language rules and theme colors,
        // duplicate theme names/extensions, runners, menus and keybindings.
        var validated = new Config(actions, false, candidate);
        for (String key : List.of("settings", "layout", "keybindings")) {
            Path path = HOME.resolve(key + ".yml");
            if (!originals.containsKey(path))
                throw new IOException("Missing original settings snapshot for " + key);
            var updated = validated.source.group(key);
            if (!updated.dump().equals(disk.source.group(key).dump())) files.put(path, updated.dump());
        }
        if (files.containsKey(HOME.resolve("keybindings.yml"))
                && !Yaml.read(HOME.resolve("layout.yml")).data().containsKey("workbenchVersion"))
            files.put(HOME.resolve("layout.yml"), validated.layout.dump());

        var saved = new ArrayList<Path>();
        try {
            for (var entry : files.entrySet()) {
                // Recheck immediately before replacing each file, in case an external
                // editor changed it while validation or earlier writes were running.
                if (!Files.readString(entry.getKey()).equals(originals.get(entry.getKey())))
                    throw new IOException(entry.getKey().getFileName() + " changed on disk. Reopen Settings.");
                replace(entry.getKey(), entry.getValue());
                saved.add(entry.getKey());
            }
        } catch (IOException ex) {
            for (var path : saved) {
                try {
                    // Avoid overwriting an independent edit made after our write.
                    if (Files.readString(path).equals(files.get(path))) replace(path, originals.get(path));
                    else ex.addSuppressed(new IOException("Cannot roll back externally modified " + path.getFileName()));
                }
                catch (IOException rollback) { ex.addSuppressed(rollback); }
            }
            throw ex;
        }
    }

    private static Path preferencePath(Path requested) throws IOException {
        Path root = HOME.toAbsolutePath().normalize();
        Path path = requested.toAbsolutePath().normalize();
        if (!path.startsWith(root)) throw new IOException("Configuration path outside Frame Editor");
        String key = root.relativize(path).toString().replace(File.separatorChar, '/');
        if (!List.of("settings.yml", "layout.yml", "keybindings.yml", "runners.yml",
                "servers.yml", "completions.yml", "icons.yml", "executables.yml").contains(key)
                && !key.matches("(themes|languages)/[^/]+\\.yml"))
            throw new IOException("Unsupported configuration file " + key);
        if (!Files.isRegularFile(path) || !path.toRealPath().startsWith(root.toRealPath()))
            throw new IOException("Invalid configuration file " + key);
        return path;
    }

    private static void replace(Path path, String text) throws IOException {
        Path file = path.toRealPath();
        Path temp = Files.createTempFile(file.getParent(), ".preferences-", ".tmp");
        try {
            Files.writeString(temp, text);
            try {
                Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException ex) {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    public void backup() throws IOException {
        if (!source.data().isEmpty()) source.save(BACKUP);
    }

    private void add(Theme t) {
        if (themes.put(t.name(), t) != null)
            throw new IllegalArgumentException("Duplicate theme " + t.name());
    }

    private void add(Language l) {
        for (String ext : l.extensions())
            if (languages.put(ext.toLowerCase(Locale.ROOT), l) != null)
                throw new IllegalArgumentException("Duplicate extension " + ext);
    }

    private Yaml readOptional(String key, boolean defaults, Yaml cached) throws IOException {
        return read(key, defaults || (cached != null && !cached.data().containsKey(key)));
    }

    private Yaml read(String key, boolean defaults) throws IOException {
        if (!defaults) {
            if (!source.data().containsKey(key))
                source.data().put(key, Yaml.read(HOME.resolve(key + ".yml")).data());
            return source.group(key);
        }
        try (var in = Yaml.openResource(key + ".yml")) {
            return Yaml.parse(
                    new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
        }
    }

    public void select(Theme t) throws IOException {
        var local = Yaml.read(HOME.resolve("settings.yml"));
        local.data().put("theme", t.name());
        local.save(HOME.resolve("settings.yml"));
        theme = t;
        themes.put(t.name(), t);
        if (!source.data().isEmpty()) {
            settings.data().put("theme", t.name());
            source.data().keySet().removeIf(k -> k.startsWith("themes/"));
            for (Theme item : themes.values())
                source.data().put("themes/" + item.name(), item.yaml().data());
            backup();
        }
    }
}
