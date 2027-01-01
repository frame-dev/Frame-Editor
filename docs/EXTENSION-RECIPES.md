# Extension recipes

Every snippet below belongs inside `activate(ExtensionContext context)` unless shown otherwise. Begin with the [beginner guide](EXTENSION-QUICKSTART.md). The examples use the real public v1 interface. They are intended for a disposable test project.

## A. Commands and document operations

### Show the project folder

```java
context.registerCommand("project-path", "Show project folder", () -> {
    var root = context.projectFolder();
    context.status(root == null ? "Open a project first" : "Project: " + root);
});
```

Try this after opening a project and again after switching to the configuration-folder explorer view. Both should report the actual project; the welcome screen reports no project.

### Show the active file name

```java
context.registerCommand("file-info", "Show file information", () -> {
    context.activeFile().ifPresentOrElse(
        file -> context.status("File: " + file.getFileName()),
        () -> context.status("No saved file is active")
    );
});
```

Never call `Optional.get()` without checking whether a value is present.

### Count characters and lines

```java
context.registerCommand("stats", "Count document lines", () -> {
    context.activeText().ifPresentOrElse(
        text -> context.status(text.lines().count()
            + " lines / " + text.length() + " UTF-16 characters"),
        () -> context.status("Open a document first")
    );
});
```

The value is the live editor buffer, not a re-read of the saved file.

### Insert a comment and a code snippet

```java
context.registerCommand("todo", "Insert TODO", () -> {
    if (context.activeText().isPresent()) {
        context.replaceSelection("// TODO: ");
    } else {
        context.status("Open a document first");
    }
});
```

```java
context.registerCommand("main-method", "Insert Java main method", () ->
    context.replaceSelection(
        "public static void main(String[] args) {\n    \n}")
);
```

This is plain insertion; it is not a compiler-aware refactoring. The user can undo the insertion normally.

### Open a known project file

```java
context.registerCommand("readme", "Open project README", () -> {
    var root = context.projectFolder();
    if (root == null) {
        context.status("Open a project first");
        return;
    }
    java.nio.file.Path readme = root.resolve("README.md");
    if (java.nio.file.Files.isRegularFile(readme)) {
        context.open(readme);
    } else {
        context.status("No README.md in this project");
    }
});
```

Keep path resolution meaningful and check existence. Do not silently create, change or delete user files with the command.

### Register multiple actions

A single JAR can contain as many legitimate scoped commands as needed. Use stable command IDs so people can find them consistently:

```java
context.registerCommand("version", "Extension version",
    () -> context.status("My extension 1.0.0"));
context.registerCommand("project", "Current project", () -> {
    var root = context.projectFolder();
    context.status(root == null ? "Open a project first" : root.toString());
});
context.registerCommand("text", "Insert separator",
    () -> context.replaceSelection("// ----------------\n"));
```

## B. Create and distribute a theme

1. Copy the complete theme from [Shades of Purple](../src/main/resources/themes/ShadesOfPurple.yml).
2. Change `name` to a unique value.
3. Change the palette, keeping every value quoted with #RRGGBB.
4. Add the file as `src/main/resources/theme.yml`.
5. Register it:

```java
try (var stream = getClass().getResourceAsStream("/theme.yml")) {
    if (stream == null) throw new java.io.IOException("Missing theme.yml");
    context.registerTheme(new String(stream.readAllBytes(),
        java.nio.charset.StandardCharsets.UTF_8));
}
```

The code above is inside an `activate` method that declares `throws Exception`. Theme registration imports the YAML into local settings. It does not automatically switch the user's current theme. The user selects it via **View > Themes**. If you also provide commands, the same extension can register both commands and themes. Refer to [Theme Reference](THEME-REFERENCE.md) for a complete commented palette.

## C. Register real LSP integrations

### Python

```java
context.registerNpmLanguageServer(
    "python",
    java.util.List.of("pyright-langserver", "--stdio"),
    java.util.List.of("pyright@1.1.414"));
context.registerCommand("install-python", "Install Python LSP",
    () -> context.openLanguageExtensions("python"));
```

Test a Python class and a method in another file. The user can enable the JAR, install Pyright in Frame, then request Ctrl+Space and view the Outline. Pyright is the actual server.

### JavaScript and TypeScript

Register two language IDs pointing at the same server, so both file types use the active extension.

```java
var command = java.util.List.of("typescript-language-server", "--stdio");
var packages = java.util.List.of("typescript@5.9.3", "typescript-language-server@6.1.0");
context.registerNpmLanguageServer("javascript", command, packages);
context.registerNpmLanguageServer("typescript", command, packages);
```

Use `const value = "hello"; value.subs` in a test JavaScript file. Completion should contain `substring`.

### HTML and CSS

```java
var packages = java.util.List.of("vscode-langservers-extracted@4.10.0");
context.registerNpmLanguageServer("html",
    java.util.List.of("vscode-html-language-server", "--stdio"), packages);
context.registerNpmLanguageServer("css",
    java.util.List.of("vscode-css-language-server", "--stdio"), packages);
```

Test HTML `<bu` for `button`, and CSS `body { displ` for `display`.

### PHP

```java
context.registerNpmLanguageServer("php",
    java.util.List.of("intelephense", "--stdio"),
    java.util.List.of("intelephense@1.18.5"));
context.registerCommand("install-php", "Install PHP LSP",
    () -> context.openLanguageExtensions("php"));
```

Intelephense is separately installed and governed by its own license. No paid/premium key is supplied. Test a user-defined PHP function and request completion at its partial name.

### A non-Node server (Rust)

```java
context.registerLanguageServer("rust",
    java.util.List.of("rust-analyzer"));
```

The user installs Rust Analyzer using the official upstream toolchain, enables the adapter, and sets the executable path if Frame cannot discover it. An adapter does not magically install the compiler.

### Other examples in the project

```java
context.registerLanguageServer("go", java.util.List.of("gopls"));
context.registerLanguageServer("cpp", java.util.List.of("clangd"));
context.registerLanguageServer("toml", java.util.List.of("taplo", "lsp", "stdio"));
context.registerLanguageServer("shellscript", java.util.List.of("bash-language-server", "start"));
```

See the 18 source modules in the [extensions directory](../extensions/) for Kotlin, Lua, Ruby, Markdown, Dart, C#, Swift, Zig and more. Compilation alone does not prove the server works; install the actual executable and test. Use upstream documentation to check server arguments and licenses.

### Why use a list instead of a command string?

Correct:

```java
java.util.List.of("my-server", "--stdio", "--some-option", "value with spaces")
```

Incorrect:

```java
java.util.List.of("my-server --stdio --some-option value with spaces")
```

Frame passes argument boundaries directly to the process. This improves portability, safety and handling of spaces.

## D. Combining contributions

One extension can register several languages, a theme and commands together. This is useful for a language pack or developer toolkit. Keep the unique extension ID stable. Put large or system-specific servers outside the JAR and explain setup requirements.

The API does not expose unrestricted injection into Frame internals, replacement of the LSP client, a Debug Adapter Protocol host, or an open marketplace publishing backend. In 1.0.3 use registered workbench contributions and extension-owned console panels; use trusted, documented APIs.

## E. Release checklist

- [ ] Unique plugin ID, meaningful extension name, correct provider file.
- [ ] Maven dependency uses `ch.framedev:frame-editor:1.0.5` and scope `provided`.
- [ ] Build succeeds on a supported JDK.
- [ ] Enable the JAR and run every registered command.
- [ ] Verify deactivation and reactivation.
- [ ] Confirm optional installations prompt before fetching.
- [ ] Check missing dependencies and invalid server paths.
- [ ] Include license and runtime requirements.
- [ ] If providing a theme, verify dark/light contrast, Problems, Outline, Debug and syntax token readability.
- [ ] Do not include generated data, local IDE settings or credentials when publishing.


## F. 1.0.3: a custom console with progress, input and cleanup

Use an extension-owned console rather than accessing the internal terminal
implementation. Register a command at activation and open the console when the
user executes it:

```java
context.registerCommand("report", "Show report console", () -> {
    ExtensionConsole output = context.openConsole("report", "Report");
    output.status("Ready");
    output.progress(100, "Ready");
    output.append("Hello from my extension!\\n");
});
```

The full [Hello sample](../examples/hello-extension/) stores its console/input
subscription in the extension instance and closes both when disabled.
Users can move or float the panel through Frame's normal dock controls; do not
construct a second independent frame/window yourself. To launch a tool from a
console, use a user-triggered action:

```java
// Resolve and validate the trusted executable and directory before launching.
ExtensionConsole.ProcessSpec spec =
    new ExtensionConsole.ProcessSpec(
        java.util.List.of(executable.toString(), "--version"),
        workingDirectory, java.util.Map.of());
output.launch(spec).whenComplete((exit, error) ->
    output.status(error == null ? "Exit " + exit : error.getMessage()));
```

The host owns output and Stop. Keep console tasks separate from runner tasks;
use [ProjectRunner](RUNNER-API.md) for project-aware builds, run/debug and
diagnostics. For long-lived tasks, close subscriptions and stop owned consoles
on disable rather than expecting garbage collection to terminate them.


## G. Workbench action and workspace subscription (1.0.3)

Register actions during activation with `registerWorkbenchAction`, enum placements `MENU`, `TOOLBAR`, `ACTIVITY`, and `EDITOR_CONTEXT`, and a nullable optional shortcut string. Each action is also reachable through the command palette. Show custom `JComponent` panels with the `DockPosition.LEFT`, `RIGHT` or `BOTTOM` argument from the action callback, not from activation. Let Frame manage floating/redocking and remember the user's preference. Use `onWorkspaceEvent` during activation to respond to `PROJECT_CHANGED` / `ACTIVE_FILE_CHANGED`; treat project and activeFile as nullable. The event listener disappears when its owning extension is disabled. See tested code in `examples/hello-extension`.

## H. Structured settings and lifecycle output (1.0.3)

Declare an `ExtensionSetting<Boolean>` using `ExtensionSetting.bool("logFileEvents", "Log file events", true)` and register that exact object in `activate`. Read its current value using `context.settingValue(schema)` in a later workspace listener. For FILE_OPENED, FILE_SAVED and FILE_CLOSED, use `event.file()` rather than `event.activeFile()`; the two may be different. Display only a basename if printing paths is unnecessary. Handle null paths. The generated form is in **View > Extensions > Extension settings**; values are applied only after Save. The legacy string settings API is independent. See the complete [Hello example](../examples/hello-extension/) for a boolean schema, grouped 16-pixel action icon and file lifecycle test.
