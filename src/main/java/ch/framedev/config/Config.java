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
        settings.number("terminalFontSize", 8, 72);
        settings.flag("terminalUseFileDirectory");
        settings.flag("zoomWithCtrl");
        if (!(settings.data().get("shell") instanceof String))
            throw new IllegalArgumentException("Expected shell path or empty string");
        settings.number("width", 500, 10000);
        settings.number("height", 350, 10000);
        settings.number("tabSize", 1, 16);
        for (String k : List.of("wordWrap", "lineNumbers", "folding")) settings.flag(k);
        layout.flag("status");
        layout.flag("explorer");
        layout.number("explorerWidth", 80, 2000);
        if (!List.of("left", "right").contains(layout.str("explorerSide")))
            throw new IllegalArgumentException("explorerSide must be left or right");
        var ids = new ArrayList<>(layout.list("toolbar"));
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

    // Upgrade the original defaults in memory, preserving custom menus and key assignments on disk.
    private void includeNewEditorActions() throws IOException {
        var defaults = read("settings", true);
        for (String id :
                List.of(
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
                        "terminalFontSize"))
            settings.data().putIfAbsent(id, defaults.data().get(id));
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
            menus.data().put("Project", projectItems);
        }
        if (!keys.data().containsKey("runProject") &&
                !keys.data().containsValue("ctrl shift F5"))
            keys.data().put("runProject", "ctrl shift F5");
        var previous = new HashSet<>(shortcuts.data().keySet());
        var additions = new ArrayList<String>();
        if (!layout.data().containsKey("workbenchVersion")) {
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
        // Run exactly the same validation as a reload before replacing any files.
        new Config(actions, false, source);
        var disk = new Config(actions, false);
        var files = new LinkedHashMap<Path, String>();
        for (String key : List.of("settings", "layout", "keybindings")) {
            var path = HOME.resolve(key + ".yml");
            if (!Files.readString(path).equals(originals.get(path)))
                throw new IOException(
                        path.getFileName()
                                + " changed on disk. Reopen Settings to load the changes.");
            var updated = source.group(key);
            if (!updated.equals(disk.source.group(key))) files.put(path, updated.dump());
        }
        if (files.containsKey(HOME.resolve("keybindings.yml"))
                && !Yaml.read(HOME.resolve("layout.yml")).data().containsKey("workbenchVersion"))
            files.put(HOME.resolve("layout.yml"), layout.dump());
        var saved = new ArrayList<Path>();
        try {
            for (var entry : files.entrySet()) {
                replace(entry.getKey(), entry.getValue());
                saved.add(entry.getKey());
            }
        } catch (IOException ex) {
            for (var path : saved) {
                try {
                    replace(path, originals.get(path));
                } catch (IOException rollback) {
                    ex.addSuppressed(rollback);
                }
            }
            throw ex;
        }
    }

    private static void replace(Path path, String text) throws IOException {
        Path file = path.toRealPath();
        Path temp = Files.createTempFile(file.getParent(), ".preferences-", ".tmp");
        try {
            Files.writeString(temp, text);
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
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
