# Frame Editor 1.0.3 — Custom Extension Developer Handbook

**Current 1.0.7 development handbook:** [English](EXTENSION-HANDBOOK-1.0.7-EN.md) / [Deutsch](EXTENSION-HANDBOOK-1.0.7-DE.md). Use the new handbook for current SDK coordinates, capability requirements and runnable examples; the older text below records historical introduction.

This handbook describes the public Java extension contract implemented in the upcoming 1.0.5 source tree, independently of native packaging. Methods marked 1.0.5 are not in the published 1.0.4 Build 27. API 1 is preserved; the local development Maven coordinate is now 1.0.5, not a published release. It distinguishes supported extension contributions from editor features and from unsupported internal APIs. The reference implementation, working examples and current API are in [frame-dev/Frame-Editor](https://github.com/frame-dev/Frame-Editor).

For 1.0.7 development, see the [versioned host capability contract and compatibility policy](EXTENSION-CAPABILITY-CONTRACT.md). The historical version references in this handbook describe the earlier API introduction.

## 1. What you can build

| Use case | Supported interface |
|---|---|
| Code-generation command, insert snippets or manipulate an open tab | Commands, document snapshots and revision-checked edits |
| Custom editor workflow accessible from toolbar, menu, activity bar or editor context menu | Workbench actions, optional group, small icon and shortcut |
| Project explorer supplement, assistant chat, database viewer, custom tool window | Extension-owned Swing panel in the workbench |
| Build output viewer, tool console, interactive line input | ExtensionConsole, explicit process launch and Stop |
| Language integration | Standard stdio LSP adapter; local language YAML or activation-owned syntax registration (1.0.5) |
| Formatting engine | Formatter callback, optional independently managed tool |
| Custom project Build/Run/Debug | ProjectRunner and immutable host-executed command plans |
| Settings form and preferences | Typed ExtensionSetting schema, custom configuration page (1.0.5), or private key/value store |
| Respond to file/project changes | Workspace event subscription, document/selection snapshots and active profile (selection/profile: 1.0.5) |
| Local or asynchronous inline insertion | Consent-aware typing callback, revision-checked ghost preview, Tab/Escape (1.0.5) |
| Optional dependency installation | Managed native tools, npm language servers, provisioners |
| Themes | Validated Frame YAML theme registration |
| User guidance | Status-bar messages and actionable notifications |

An extension is trusted Java code, not a VS Code extension, IntelliJ plugin or browser script. It can use Java libraries, networking and file/process APIs as the user's account permits. There is no security sandbox; this power is also a responsibility. Use Frame's public interfaces rather than reflection into private editor classes.

## 2. Build, install and update your first extension

Requirements: JDK 25, Maven, and the matching Frame Maven artifact. From the Frame Editor source root:

```sh
mvn clean install
```

Create a separate Maven project whose name and version belong to your extension. Use Frame's artifact with `provided` scope so the host supplies its API, rather than bundling another copy of the editor.

```xml
<project xmlns="http://maven.apache.org/POM/4.0.0">
  <modelVersion>4.0.0</modelVersion>
  <groupId>com.example</groupId>
  <artifactId>hello-frame</artifactId>
  <version>1.0.0</version>
  <properties>
    <maven.compiler.release>25</maven.compiler.release>
    <project.build.sourceEncoding>UTF-8</project.build.sourceEncoding>
  </properties>
  <dependencies>
    <dependency>
      <groupId>ch.framedev</groupId>
      <artifactId>frame-editor</artifactId>
      <version>1.0.5</version>
      <scope>provided</scope>
    </dependency>
  </dependencies>
</project>
```

Create `src/main/java/com/example/HelloFrame.java`:

```java
package com.example;
import ch.framedev.extensions.*;

public final class HelloFrame implements FrameExtension {
    public String id() { return "com.example.hello"; }
    public String name() { return "Hello Frame"; }
    public void activate(ExtensionContext context) {
        context.registerCommand("hello", "Insert greeting", () -> {
            if (context.activeDocument().isEmpty()) {
                context.status("Open a document first");
                return;
            }
            context.replaceSelection("Hello Frame!");
        });
    }
    public void close() { /* close owned resources here */ }
}
```

Create the ServiceLoader provider file
`src/main/resources/META-INF/services/ch.framedev.extensions.FrameExtension` with the single line:

```text
com.example.HelloFrame
```

The provider must be public and have an accessible no-argument constructor. Add `src/main/resources/META-INF/frame-editor/extension.properties`:

```properties
id=com.example.hello
version=1.0.0
author=Example Developer
minFrameVersion=1.0.3
maxFrameVersion=2.0.0
minApiVersion=1
maxApiVersion=2
```

`apiVersion()` defaults to 1. The ID must remain stable and match the provider; the metadata's own semantic version is independent of Frame's version. Both minimums are inclusive, both maximums exclusive. An extension requiring methods introduced in 1.0.3 must declare minFrameVersion=1.0.3 even if API 1 remains unchanged. For the eventual 1.0.5 release, use minFrameVersion=1.0.5 when a new method is required; optional guarded features need not raise the baseline. The local development coordinates are now 1.0.5; release publication remains separate. See [1.0.5 compatibility plan](../roadmaps/EXTENSION-COMPATIBILITY-1.0.5.md). Compatible existing 1.0.2 extensions and legacy manifestless API-1 JARs are handled by the compatibility/trust mechanism; don't artificially raise a minimum for older code.

Run `mvn clean package`; inspect `jar tf target/hello-frame-1.0.0.jar`. In Frame choose **View > Extensions > Install JAR**, review trust, then explicitly enable it in the desired profile. Find **Hello Frame: Insert greeting** in the Command Palette. Disable it to remove owned contributions; re-enable to activate again. For updates, increment the extension's version in the POM and metadata, rebuild and explicitly install the replacement with the same ID. Incompatible metadata leaves an extension installed but inactive rather than loading unsuitable code.

**Official discovery:** choose **View > Extensions > Browse official extensions**. Search by ID/author/version and filter Installed/Available/Compatible. Install downloads a compatible artifact verified against the official release index and SHA-256; it remains disabled until separately enabled in your profile. Uninstall is confirmed, removes the selected installation from all profiles, and retains extension settings. Official automatic updates apply only to recognized trusted official distributions; custom JARs are not silently replaced. There is no arbitrary external marketplace publishing/search API.

## 3. Lifecycle, threads and trust

- `FrameExtension.id()`, `name()`, `apiVersion()`, `activate(ExtensionContext)`, `close()` are the provider contract.
- Register commands, actions, schema, workspace listeners, formatters, LSPs, provisioners and runners during activation. Keep activation and UI commands fast; they run on Swing's event dispatch thread (EDT).
- Show panels/consoles from a registered action after activation, rather than during activation. Swing updates belong on the EDT. Use `runOnUiThread(Runnable)` to dispatch short callbacks; stale disabled-extension callbacks are ignored.
- Formatter, provisioning, runner preparation and runner event callbacks run off the EDT. Do not manipulate Swing there. Use cooperative cancellation and bounded work; no indefinite waits or blocking process calls on the EDT.
- Disabling, switching profiles or closing the editor tears down host-owned registrations and consoles. Release your own timers, threads, listeners, streams and process resources in `close()`. Do not close services owned by other extensions. Already-running trusted work may not be instantly interruptible; implement cancellation yourself.
- Do not put credentials into settings, JARs, metadata, shell arguments, diagnostic output or Git. Verify downloaded artifacts and use explicit user actions for destructive operations.

## 4. Commands, toolbar, menus, context menus and shortcuts

`registerCommand(id,title,Runnable)` contributes a Command Palette action. IDs are scoped as `extension.<extension-id>.<id>`.

```java
import java.util.EnumSet;

context.registerWorkbenchAction("report", "Show project report",
    EnumSet.of(ExtensionContext.ActionPlacement.MENU,
               ExtensionContext.ActionPlacement.TOOLBAR,
               ExtensionContext.ActionPlacement.ACTIVITY,
               ExtensionContext.ActionPlacement.EDITOR_CONTEXT),
    null, "Reports", null,
    () -> {
        var root = context.projectFolder();
        context.status(root == null ? "Open a project first" : "Project: " + root);
    });
```

There are two overloads: `registerWorkbenchAction(id,title,placements,shortcut,action)` and the longer overload above with `group` and `javax.swing.Icon`. MENU, TOOLBAR, ACTIVITY and EDITOR_CONTEXT are the supported placements. The group is extension-local (max 80 characters; null/blank is ungrouped). Icons are optional and 1–24 pixels in each dimension; use theme-friendly colors. A desktop shortcut string can be supplied (for example a valid Swing key stroke such as `ctrl shift R`), but never replaces an existing binding; prefer null when a shortcut is unnecessary. User customization and saved preferences take priority. This API does not arbitrarily inject menus into private Frame internals.

## 5. Own panels, docks and consoles

Create a Swing component and hand it to the host from a command:

```java
context.registerCommand("panel", "Show tools", () -> {
    var panel = new javax.swing.JPanel(new java.awt.BorderLayout());
    panel.add(new javax.swing.JLabel("Project tools"));
    context.showToolPanel("tools", "My tools", panel,
        ExtensionContext.DockPosition.LEFT);
});
```

Available: `showToolPanel(id,title,JComponent)`, the overload with DockPosition LEFT/RIGHT/BOTTOM, `showRightToolPanel(...)`, and `hideToolPanel(id)`. An extension may own multiple panels with distinct IDs. Users can move, detach/float, redock, collapse and restore them through the workbench controls. Position is an initial preference, not a hard override. Host removes owned panels when disabled.

The text console differs from the integrated PTY terminal:

```java
ExtensionConsole console = context.openConsole(
    "report-console", "Report", ExtensionContext.DockPosition.BOTTOM);
console.status("Ready");
console.progress(100, "Ready");
console.append("Type a line and press Enter.\n");
AutoCloseable input = console.onInput(line ->
    console.append("Received: " + line + "\n"));
```

Open from a command after activation and store both references; close the subscription and console in the extension's close(). There is also `openConsole(id,title)` with initial bottom docking. All console operations are thread-safe; onInput listeners run on EDT and receive a user-submitted line without its newline.

Console methods: append(text), status(message), progress(percent,message) (-1 indeterminate or 0–100), onInput(Consumer), launch(ProcessSpec), sendInput(text), stop(), running(), close(). Use the following only after a user explicitly chooses to launch the trusted executable; `executable` and `project` are validated paths:

```java
var spec = new ExtensionConsole.ProcessSpec(
    java.util.List.of(executable.toString(), "--version"),
    project, java.util.Map.of());
console.launch(spec).whenComplete((exit, error) ->
    console.status(error == null ? "Exit " + exit : error.getMessage()));
```

The host owns at most one process per console, bounded UTF-8 output and stop behavior; sendInput is a nonblocking offer that can return false. No implicit shell. Do not block the EDT on the future. For project-aware Build/Run/Debug use ProjectRunner instead.

## 6. Document access, safe edits and workspace events

Basic context: `projectFolder()` returns the explicitly opened workspace root, or `null` when no project is open (not a temporary configuration-folder view). `WorkspaceEvent.project()` may also be null; `activeFile()` and `activeText()` return Optional values, including unsaved text; `open(Path)` opens an existing file/folder; `replaceSelection(String)` edits the current buffer; `status(String)` writes a status message.

Use revision-checked edits for asynchronous analysis:

```java
context.activeDocument().ifPresent(doc -> {
    if (!doc.readOnly()) {
        boolean changed = context.editDocument(
            doc.id(), doc.revision(), 0, 0, "// reviewed\n");
        if (!changed) context.status("The document changed; retry.");
    }
});
```

`DocumentSnapshot(id, Optional<Path> path, language, text, revision, readOnly)` is immutable. `activeDocument()`/ `openDocuments()` include untitled and read-only tabs, and `dirtyDocumentPaths()` reports saved paths with unsaved edits. Document operations run on EDT; capture a snapshot there, analyze its immutable text on a worker, then use runOnUiThread and editDocument with the same opaque ID/revision. Ranges use UTF-16 Java string offsets, end exclusive. The host rejects closed, changed or read-only documents instead of overwriting newer work. This changes the buffer, not necessarily the disk; let the user save. Do not overwrite files on disk behind unsaved tabs.

```java
context.onWorkspaceEvent(event -> {
    if (event.type() == ExtensionContext.WorkspaceEventType.FILE_SAVED
            && event.file() != null) {
        context.status("Saved: " + event.file().getFileName());
    }
});
```

Register during activation. Types: PROJECT_CHANGED, ACTIVE_FILE_CHANGED, FILE_OPENED, FILE_SAVED, FILE_CLOSED. `WorkspaceEvent(type,project,activeFile,file)` gives the active tab at dispatch time and the affected file for file lifecycle events; these paths may be different or null. Handle null for untitled files. Listeners run on EDT and cease upon disable. This is not a general file-system watcher API or a full editor event stream.

## 7. Settings, persistent data and notifications

Typed settings declared during activation generate a validated host form:

```java
private static final ExtensionSetting<Boolean> SHOW_DETAILS =
    ExtensionSetting.bool("details", "Show details", true);

// activate(context):
context.registerSetting(SHOW_DETAILS);
// Later command:
boolean enabled = context.settingValue(SHOW_DETAILS);
```

Other factories: string(id,label,defaultValue), integer(id,label,defaultValue,min,max), choice(id,label,defaultValue,List<ExtensionSetting.Choice>). A Choice holds value and label. Maximum 64 unique schemas per extension; validated labels/IDs/ranges/choices. Use the same schema object when reading via settingValue. Missing/invalid stored values fall back to the schema default. Users select the enabled extension in Extensions > **Extension settings**, edit and click Save; Cancel leaves stored values untouched. No programmatic write method for typed settings; read the value when handling an action so changes apply immediately.

`dataDirectory()` returns persistent extension-specific storage outside the workspace (shared across profiles). Legacy `readSetting(String)` returns Optional<String>; `writeSetting(key,value)` sets a string (null removes). These are independent from typed settings. Use them for custom panel state, not secrets. Keep identifiers stable and handle IOException.

```java
context.notifyUser("My extension", "Report ready", false,
    "Open", () -> context.open(reportPath));
```

notifyUser(title,message,error,actionLabel,Runnable) optionally supplies an actionable notification; the action runs on EDT while enabled. Use status for short transient feedback. Avoid sensitive paths/tokens in status or logs.

### Custom configuration windows (Frame 1.0.5)

You can provide your own configuration layout using a Swing component factory, registered during activation alongside any typed settings. Select the enabled extension in **View > Extensions > Extension settings**, or register a command to open it:

```java
context.registerConfiguration("custom", "My settings", () -> {
    var panel = new javax.swing.JPanel();
    panel.add(new javax.swing.JLabel("Your custom configuration controls"));
    return new ExtensionContext.ConfigurationPage(panel);
});
context.registerCommand("configure", "Open settings", () -> context.showConfiguration("custom"));
```

The factory runs on the EDT on demand and returns a new unparented component. Frame supplies the themed modeless window, Close button and window ownership; opening the same page again focuses the existing window. If the page owns resources, return `new ConfigurationPage(panel, cleanup)`; cleanup runs once on close, disable, profile unload, uninstall or editor shutdown. Implement your own validation and explicit Save action using the extension's settings/data API; closing never automatically writes your values. No internal editor access is provided. Existing typed setting forms remain available.

### Inline code suggestion preview (Frame 1.0.5)

An extension can provide a local or asynchronous insertion via an explicit command or an independently enabled automatic provider. Capture a current editable caret with `beginInlineSuggestion(onCancel)` on the EDT, compute off the EDT, then display using `showInlineSuggestion(request, insertion)` on the EDT. The invalidation callback may receive a source-free cancellation enum. The host does not transmit any source, nor apply suggestions automatically. **Tab** or **Ctrl+Alt+Enter** accepts only a visible current preview as an undoable edit; **Escape** dismisses it. Explicit normal completion or snippets take precedence; ordinary Tab works when no valid ghost is visible.

```java
context.registerCommand("suggest", "Suggest code", () ->
    context.beginInlineSuggestion(reason -> {}).ifPresent(request ->
        context.showInlineSuggestion(request, " // example insertion")));
```

Register `onInlineSuggestionTrigger(Runnable)` or `onInlineSuggestionTriggerRetry(BooleanSupplier)` during activation for a source-free typing-pause callback. The retry variant returns false when briefly blocked by cancellation or rate limiting, true when consumed or skipped. The host checks the unchanged anchor and stops retrying after its bounded deadline. Only call begin once your provider has explicit informed opt-in to any remote sharing. State the destination/account, bounded context and usage implications, screen sensitive text and provide an independent disable option. Do not treat a document snapshot as permission to upload it. Cancelling/disable/project or caret changes reject stale results; call `runOnUiThread` when ready and `cancelInlineSuggestion` when revoking.

`activeSelection()` and `activeProfileName()` offer immutable selection and current profile context on the EDT. The data directory is still shared across profiles; code that stores histories/profile preferences must scope them deliberately. New methods are additive: guard optional capabilities for older hosts or set the eventual released JAR's minimum Frame version to 1.0.5. See the [API reference](EXTENSION-API.md).
## 8. Language support, custom syntax and themes

Frame 1.0.5 provides an activation-only `registerSyntax(String yaml)` API for automatic custom syntax highlighting. The same schema can also be configured manually using Frame's local language YAML, placed in `languages/` in the configuration folder (View > Show Configuration Folder, then Back to Project). For example `example.yml`:

```yaml
name: Example
extensions: [example, exm]
keywords: [define, import, return]
comments:
  line: "//"
strings: ['"', "'"]
rules:
  number: '\b\d+\b'
  annotation: '@\w+'
```

Bundle that YAML resource in the JAR and register it automatically from `activate()`:

```java
try (var in = getClass().getResourceAsStream("/languages/example.yml")) {
    if (in == null) throw new java.io.IOException("Missing syntax resource");
    context.registerSyntax(new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
}
```

Use concrete bare extensions without wildcards, dots or paths; duplicate claims within a JAR are rejected. Explicit local YAML takes priority, followed by enabled JARs in lexicographic filename order, then built-in syntax and the generic fallback. This registry is in memory only: it refreshes open tabs, preserves their content and removes contributions on disable, profile switch or uninstall without writing user YAML. See the full API reference for limits and the [working Hello Extension sample](../examples/hello-extension/README.md).

Use the editor's detected language name normalized to lowercase as the API ID (here example). YAML defines keywords, line comment and string delimiters, ordered regex token rules; it is not unrestricted TextMate grammars or arbitrary parser injection. Reload the configuration for manual YAML edits; extension registration updates open tabs automatically. Test against real input. Existing syntax highlighting, folding, themes and LSP are editor features; registering an LSP alone does not create syntax highlighting. Built-in aliases include C/C++ etc.; use the actual detected language ID.

A stdio Language Server Protocol adapter can supply real intelligence:

```java
context.registerLanguageServer("example",
    java.util.List.of("example-lsp", "--stdio"));
```

The executable must exist or be configured. Existing user-configured server commands have priority. For npm-packaged servers:

```java
context.registerNpmLanguageServer("python",
    java.util.List.of("pyright-langserver", "--stdio"),
    java.util.List.of("pyright@1.1.414"));
```

Node/npm is required; enabled trusted adapters can prepare Frame-local packages when automatic server updates are enabled. Disable stops contributions; the host handles attached documents, JSON-RPC, workspace change/reindex notifications and lifecycle. `openLanguageExtensions(language)` opens the optional language-server manager. Completion, diagnostics, symbols, navigation, rename, code actions/quick fixes, hover documentation and formatting depend on actual server capabilities. Frame does not provide a public API to replace its LSP client or plug in arbitrary middleware.

A native LSP installer uses platform-specific, checksum-pinned distributions:

```java
// Placeholder only — replace URL and SHA-256 with real verified release data.
var artifacts = java.util.List.of(new ExtensionContext.ManagedArtifact(
    "linux", "x64", "https://example.invalid/example-lsp.tar.gz",
    "<actual 64 hexadecimal SHA-256>", "bin/example-lsp"));
context.registerManagedLanguageServer("example",
    java.util.List.of("example-lsp", "--stdio"), artifacts);
```

Use HTTPS, real digest and package-relative executable path. OS: windows/linux/macos; architecture: x64/arm64/any. ZIP, tar.gz, tar.xz, gzip and raw executable are supported forms. Declare only actual upstream OS/architecture assets. Never silently use the wrong architecture. Unsupported systems or missing prerequisites need a clear manual alternative.

**Themes:** include a complete validated Frame YAML theme as a resource and register it using `registerTheme(String yaml)`, e.g. load `/themes/MyTheme.yml` and read as UTF-8 during activate(). Refer to repository `docs/THEME-REFERENCE.md` and `src/main/resources/themes/ShadesOfPurple.yml` for colors, syntax categories, font and component settings. Use a unique theme name and quoted #RRGGBB RGB strings. The host imports the theme into the configuration folder; imported themes can remain available independently of extension activation. Theme registration is not arbitrary CSS or full component replacement.

## 9. Custom formatter and managed tool provisioning

A Formatter takes immutable source text and tab width and returns formatted text off the EDT (throw on failure). Register with a language ID and display title:

```java
context.registerFormatter("example", "Example formatter", (source, tabWidth) -> {
    // Replace with a real grammar-aware formatting engine.
    return source;
});
```

The stub above deliberately does not change code. A real formatter should preserve semantics, comments, Unicode, line endings as appropriate, and report failures instead of returning partial data. Frame applies the result through the editor's formatting workflow; do not modify the active editor from the formatter callback.

For an external formatter or CLI dependency, use managed artifacts and provisioners:

```java
context.registerProvisioner("prepare-tool", "Prepare Example tool", () -> {
    context.installManagedTool("tool", artifacts);
});
context.registerCommand("prepare", "Prepare Example tool",
    () -> context.requestProvisioning("prepare-tool"));
```

`installManagedTool(id,List<ManagedArtifact>)` is worker-only, returns a verified installed Path. `availableManagedTool` returns an Optional existing verified tool without download. Provisioners are idempotent worker callbacks registered during activation, prepared when automatic server updates are enabled; user-triggered requestProvisioning retries independently, failures surface in Notifications. Keep managed tools in Frame-local extension-owned directories instead of altering PATH, global Maven/npm/pip packages or system settings. Check cooperative cancellation where supported. Do not access Swing from a provisioner.

## 10. Custom Build, Run, Debug and diagnostics

The ProjectRunner contract is a background plan builder, not a direct process executor. Register modes supported by your actual implementation:

```java
import ch.framedev.extensions.ProjectRunner;
import java.util.*;

context.registerProjectRunner("lua", "Lua script",
    EnumSet.of(ProjectRunner.Mode.RUN, ProjectRunner.Mode.BUILD),
    (request, tools) -> {
        if (tools.cancelled()) throw new InterruptedException();
        var args = new ArrayList<String>();
        boolean build = request.mode() == ProjectRunner.Mode.BUILD;
        args.add(tools.executable(build ? "luac" : "lua").toString());
        if (build) args.add("-p");
        args.add(request.source().toString());
        if (!build) args.addAll(request.arguments());
        return new ProjectRunner.Plan(List.of(
            new ProjectRunner.Command(request.runDirectory(request.source().getParent()),
                args, request.environment())));
    });
```

Request carries mode, projectDirectory, saved source, language, configured target, argument list, environment map and optional workingDirectory. The Command(directory, arguments, environment) is an immutable literal argument vector. Plan contains 1–32 ordered commands; a nonzero exit prevents subsequent commands. The host owns process execution, terminal output and Stop. Do not spawn unmanaged processes in prepare(). Tools offers executable(name), pythonInterpreter(project,source), cancelled(), and provision(id,artifacts) for explicit launch-time checksum-pinned provisioning. Use valid working directories, not concatenated shell commands.

Modes: RUN, BUILD, DEBUG. Register DEBUG only when planning a real debugger invocation. Frame's built-in Java graphical JDI debugger is separate; external CLI debugging uses real pdb/GDB/LLDB/NetCoreDbg etc. where present. The public runner API does not implement a general Debug Adapter Protocol host, graphical breakpoint/variable integration or arbitrary debugger UI. Stop cancels pending preparation and stops host-owned process trees; check tools.cancelled regularly.

**Project types and configuration templates:** implement the optional method descriptor() on a concrete ProjectRunner:

```java
@Override public Descriptor descriptor() {
    return new Descriptor(
        List.of(new ProjectType("lua-project", "Lua project", List.of("*.lua", "*.rockspec"))),
        List.of(new ConfigTemplate("run-script", "Run example", "",
            List.of("hello"), Map.of(), ".")));
}
```

ProjectType markers are root-level filenames/simple globs, advisory not recursive scanning. ConfigTemplate(id,title,target,arguments,environment,directory) provides selectable defaults, not automatic execution or overwriting saved settings. User configuration still takes priority. Default descriptor() is empty; the 1.0.2 runner lambda remains compatible.

**Lifecycle and compiler diagnostics:** optional onEvent(Event) runs on a bounded serial worker dispatcher:

```java
@Override public List<Diagnostic> onEvent(Event event) {
    if (event.phase() != Phase.OUTPUT) return List.of();
    // Parse only recognizable compiler error lines; otherwise return empty.
    return List.of();
}
```

Event(request,phase,text,exitCode) phases: PREPARING, STARTED, OUTPUT, STOP_REQUESTED, FINISHED, CANCELLED, FAILED. Exit code is nullable when unavailable. Output can be merged decoded PTY lines/bounded chunks; excess output callbacks may be dropped. The terminal is authoritative. Return Diagnostic(file,line,column,severity,message) with one-based line/column and INFO/WARNING/ERROR. Relative file paths resolve under the project root. Never claim arbitrary output is a diagnostic. The tested Lua example parses actual recognizable luac errors.

## 11. Real examples and testing

In the repository:
- `examples/hello-extension` (1.2.0): command and action placement, theme, legacy greeting panel, console with input and cleanup, typed file-event toggle, menu group/icon and lifecycle events.
- `examples/runner-extension` (1.1.0): Lua Run/Build plans, project detection, configuration template and compiler-output diagnostics.
- `extensions/`: official language adapters, formatter and assistant modules. Use them as examples of how their own capabilities are implemented, not automatic access to private editor internals.
- `docs/EXTENSION-API.md`, `EXTENSION-QUICKSTART.md`, `EXTENSION-RECIPES.md`, `RUNNER-API.md`, `THEME-REFERENCE.md`.

Build each standalone sample with `mvn clean test package` after installing Frame's matching artifact. The Lua sample also has an opt-in real interpreter test: put trusted lua and luac on PATH and run `mvn -Dframe.example.lua.integration=true test`. Tests use a TestContext, not a live sandbox.

Manual acceptance in a disposable project: install/enable, invoke every action, test layout changes and two profiles, test unsaved/untitled/read-only documents, invalid settings, missing tools, cancellation, failure diagnostics, disable/re-enable, incompatible update rejection and settings retention. Test on the supported OS/architecture. Do not use production files for initial tests. Keep the extension's license and third-party notices accurate.

## 12. Supported boundaries

Frame Editor's public API supports the methods described above; it does not guarantee access to private Editor classes, an arbitrary marketplace publishing backend, VS Code compatibility, arbitrary syntax/grammar injection, a custom LSP client replacement, unrestricted private workbench customization, or a new graphical debugger protocol. Built-in editor formatting, refactoring, completion, Java debugging, Git and search do not automatically become extension registration APIs merely because they are present in the editor. Where you need unsupported functionality, contribute a new documented/tested host API rather than depending on internals. Trusted Java code can technically make many system calls, but that is not a supported host API and must never be confused with sandboxed permissions.

## Appendix: custom language-specific formatting style

Yes: each extension can register a named formatting implementation for a specific detected language. Different formatting styles or patterns can be offered as separate formatters; the user chooses **Code > Format document with...**. **Code > Format document** invokes the available formatter (or asks when several are registered). Its two callback inputs are the current source string and configured tabWidth. The function returns a new source string; it does not change the editor or disk directly.

This example defines indentation for a deliberately simple line-oriented toy language whose standalone `begin` and `end` lines form blocks, and whose leading whitespace is not semantic. It validates nesting, respects tabWidth in spaces, preserves the remainder of each line and rejects malformed input. It is not a general Java/XML/Python formatter. A real language needs a syntax-aware parser or a dedicated formatter such as rustfmt or StyLua.

```java
context.registerFormatter("example", "Example block indentation", (source, tabWidth) -> {
    if (tabWidth < 1 || tabWidth > 16) {
        throw new IllegalArgumentException("Invalid tab width");
    }
    if (source.indexOf('\r') >= 0 && !source.contains("\r\n")) {
        throw new IllegalArgumentException("Unsupported line endings");
    }
    String newline = source.contains("\r\n") ? "\r\n" : "\n";
    var result = new java.util.ArrayList<String>();
    int depth = 0;
    for (String line : source.split("\\r?\\n", -1)) {
        String content = line.stripLeading();
        if (content.equals("end")) {
            if (depth == 0) throw new IllegalArgumentException("Unexpected end");
            depth--;
        }
        result.add(content.isEmpty() ? "" : " ".repeat(depth * tabWidth) + content);
        if (content.equals("begin") && ++depth > 100) {
            throw new IllegalArgumentException("Block nesting is too deep");
        }
    }
    if (depth != 0) throw new IllegalArgumentException("Unclosed block");
    return String.join(newline, result);
});
```

Use JUnit to test valid nesting, empty files, invalid balance and repeated formatting (idempotence), then select the formatter in Frame. For real languages, use grammar-aware rules and protect strings, comments, significant indentation and data semantics. On failure throw an exception rather than guessing or returning partially formatted code. Keep callbacks pure and bounded on the worker thread; apply no UI or filesystem side effects. Frame owns applying the returned result to the active buffer.

## Addendum: reveal a panel when explicitly enabled

"context.onExplicitEnable(Runnable action)" registers a callback during activation. It runs on the EDT only after the user explicitly enables the extension successfully. For example, reveal the owned chat panel in the right dock. It does not run on ordinary startup, profile switches or updates. Existing docking preferences still apply; showing a panel must not automatically authenticate or send project data.

## Addendum: reviewing multiple AI file changes

Frame Editor 1.0.3 provides a shared safe transaction for Codex and Copilot: proposals are generated in an isolated project workspace and applied only to explicitly selected files using Apply selected. Per-file before/after comparisons, Select all, Clear selection, Discard proposal and the ability to reopen a pending review keep changes manageable. Invalid, stale or dirty targets are not overwritten. Chat panels default to the right dock, accessed from the activity rail and Extension Actions. User-approved additional Codex permissions remain scoped to a verified one-time request or current turn; there is no unrestricted fallback.

## Rich notifications (1.0.3)

Extensions can use `context.notifyRich(...)` to publish custom titles, error and status messages, Markdown, or locally styled HTML. Toasts and notification history share the native renderer. Example:

```java
context.notifyRich("Build failed",
    NotificationContent.markdown("**Error:** Check the build output."),
    true, "Open output", () -> openOutput());
```

`NotificationContent.html(...)` supports a constrained local HTML/CSS text-styling subset (e.g. color, font weight, background color). Scripts, external resources, and automatically activated links are excluded. The existing plain-text API remains compatible.


The EDT-only `activeSelection()` (1.0.5) also exposes an immutable document and nonempty UTF-16 selection range. Use `selectedText()` for the captured text. This API provides no implicit authorization to transfer or modify the text.
