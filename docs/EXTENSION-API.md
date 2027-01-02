# Frame Editor Extension API v1

**Current 1.0.7 development reference:** [English authoring handbook](EXTENSION-HANDBOOK-1.0.7-EN.md) / [Deutsch](EXTENSION-HANDBOOK-1.0.7-DE.md) and the strict generated JavaDoc from the actual public source. The historical sections below retain earlier API introduction labels and build coordinates; for new extensions follow the independent 1.0.7 SDK instructions.

**Public Java package:** `ch.framedev.extensions`  
**API version:** 1  
**Required build runtime:** JDK 25 or compatible later JDK; compile with release 25.  
**Artifact:** `ch.framedev:frame-editor:1.0.5` (provided dependency installed locally from the upcoming 1.0.5 source tree; not published yet).
**Compatibility:** Frame's own Java API, not the VS Code extension API or IntelliJ Platform SDK.

This is the normative reference for the current **1.0.5 development source tree**, not a claim that the published 1.0.4 Build 27 contains the methods labelled 1.0.5. The numeric API remains 1: all additions since Build 27 are default interface methods and new nested types; existing API-1 providers keep their original activation and linkage contract. See [Language extension developer guide](../extensions/README.md) for a full Maven project and examples of language-server adapters.

**1.0.7 development:** the additive [versioned capability contract and API-1 compatibility policy](EXTENSION-CAPABILITY-CONTRACT.md) takes precedence for capability discovery. The 1.0.7 branch begins from the 1.0.6 candidate; the historical 1.0.5 method labels below describe when they first appeared, not the version of the current development checkout.

## 1. Extension lifecycle

An extension is a trusted Java JAR containing one or more public `FrameExtension` implementations and a Java ServiceLoader provider file:

```text
META-INF/services/ch.framedev.extensions.FrameExtension
```

Each line is the fully qualified name of a public class with an accessible no-argument constructor. Frame loads providers from the JAR's class loader. Install via **View > Extensions > Install JAR**, review the code, and explicitly enable it. On later starts Frame verifies the stored SHA-256 digest. Modified JARs require reapproval. Plugins execute with the user's normal JVM/account permissions: **there is no sandbox**.

| Method | Contract |
| --- | --- |
| `String id()` | Stable unique ID matching `[a-zA-Z0-9_.-]+`. Use a namespace such as `com.example.myextension`. |
| `String name()` | Human-readable extension name, used in the command palette. |
| `int apiVersion()` | Defaults to 1. Frame rejects unsupported API versions. |
| `void activate(ExtensionContext context) throws Exception` | Called once when a JAR is enabled or loaded at startup; register contributions here. Throw an exception to fail activation with an actionable error. |
| `void close() throws Exception` | Optional; called on disable or editor shutdown. Release listeners, timers and resources owned by the extension. Do not shut down services owned by Frame. |

All extension commands and UI activation run on the Swing event dispatch thread. Keep them responsive; use background work for expensive tasks, then return to the EDT for context calls that affect the UI. Do not retain an editor reference from reflection or access private implementation classes. The public context is the supported contract.

## 2. ExtensionContext: method reference (additional workbench APIs below)

| Signature | Behavior and constraints |
| --- | --- |
| `Path projectFolder()` | Explicitly opened project root, or `null` when no project is open. The temporary configuration-folder explorer view does not replace it. |
| `Optional<Path> activeFile()` | Path of the selected saved document, or empty for an untitled file/no active document. Do not assume a document exists. |
| `Optional<String> activeText()` | Current document buffer, including unsaved edits; empty when there is no active document. |
| `void replaceSelection(String text)` | Replaces the current editor selection, or inserts at the caret. No-op if no document is selected. It changes the user's editor buffer, not the on-disk file directly. |
| `void open(Path path)` | Opens a file or folder in Frame; provide an existing path. |
| `void status(String message)` | Sets the status-bar message. Keep messages short and never include secrets. |
| `void registerCommand(String id, String title, Runnable action)` | Adds a command under `extension.<extension-id>.<id>`. ID must match `[a-zA-Z0-9_.-]+`, title must be nonblank; duplicate IDs are rejected. The action executes on the EDT; exceptions are reported. |
| `void registerTheme(String yaml) throws IOException` | Validates a complete theme YAML payload and imports it into the user's Frame themes folder. An identical existing theme is accepted; a conflicting same-name theme is rejected. |
| `void registerSyntax(String yaml)` | Registers an in-memory custom language definition using Frame's language YAML schema. Activation on the EDT only; removed on disable/profile switch/uninstall. User YAML wins; no file is created or overwritten. Available in the 1.0.5 development host. |
| `void registerLanguageServer(String language, List<String> command)` | Registers a stdio LSP command for one lowercase ID matching `[a-z][a-z0-9-]*`. The command is an executable and individual nonblank arguments, never an arbitrary shell string. The server must already be installed or separately configured. |
| `void registerNpmLanguageServer(String language, List<String> command, List<String> packages)` | Registers a language server plus npm package installation metadata. Package names may be scoped, and may include a pinned version; shell flags, URLs and arbitrary scripts are rejected. Frame installs packages locally after explicit user confirmation. |
| `void registerFormatter(String language, String title, ExtensionContext.Formatter formatter)` | Adds a background source formatter for a language. See section 7. |
| `void openLanguageExtensions(String language)` | Opens Frame's language-extension manager with the requested language selected. It does not install software without confirmation. |
| `Optional<DocumentSelection> activeSelection()` | 1.0.5: immutable active document plus nonempty UTF-16 selection; empty on no selection. |
| `Optional<String> activeProfileName()` | 1.0.5: current extension profile on EDT; empty when unavailable. Storage remains shared unless the extension scopes its own records. |
| `Optional<InlineSuggestionRequest> beginInlineSuggestion(Runnable onCancel)` / `beginInlineSuggestion(Consumer<InlineSuggestionCancelReason> onCancel)` | 1.0.5: capture one eligible editor caret and immutable snapshot. Consumer receives a source-free invalidation reason. |
| `boolean showInlineSuggestion(InlineSuggestionRequest request,String insertion)` / `void cancelInlineSuggestion(InlineSuggestionRequest request)` | 1.0.5: show or invalidate a bounded, revision-checked preview. No automatic edits. |
| `void onInlineSuggestionTrigger(Runnable callback)` / `void onInlineSuggestionTriggerRetry(BooleanSupplier callback)` | 1.0.5: register an automatic typing-pause callback at activation. True consumes/skips; false requests a bounded retry of the unchanged caret. No source copied by the trigger itself. |
| `void registerConfiguration(String id,String title,ConfigurationFactory factory)` / `void showConfiguration(String id)` | 1.0.5: register a custom configuration during activation; open/reveal on EDT after activation. |

Registered command IDs are scoped by plugin ID. A registered server becomes usable only while its optional extension is enabled and language servers are enabled in settings. Explicit user-configured server commands take priority over contributed defaults. Avoid shipping multiple extensions that compete for the same language ID; Frame's current map-based registry is not a prioritised multi-server system.

### Custom extension configuration windows

In the 1.0.5 host, an extension can register one or more custom Swing configuration pages in addition to its declarative `registerSetting` schema. Register them during `activate()` on the EDT; the component factory is called only when the user opens the page. From **View > Extensions**, select the enabled JAR and click **Extension settings**. If multiple declarative/custom pages exist, Frame presents a selector. A registered command can also call `showConfiguration(id)` after activation.

```java
context.registerConfiguration("advanced", "Advanced settings", () -> {
    var panel = new javax.swing.JPanel();
    var field = new javax.swing.JTextField(context.readSetting("server").orElse("localhost"), 20);
    var save = new javax.swing.JButton("Save");
    save.addActionListener(event -> {
        try {
            if (field.getText().isBlank()) throw new IllegalArgumentException("Enter a server");
            context.writeSetting("server", field.getText().strip());
            context.status("Settings saved");
        } catch (java.io.IOException | IllegalArgumentException ex) {
            context.status(ex.getMessage());
        }
    });
    panel.add(new javax.swing.JLabel("Server"));
    panel.add(field);
    panel.add(save);
    return new ExtensionContext.ConfigurationPage(panel);
});
context.registerCommand("configure", "Configure extension", () -> context.showConfiguration("advanced"));
```

Return a **new, unparented** `JComponent` from every factory invocation. Frame supplies a themed modeless window, scroll area and Close button; opening a currently displayed page reveals it instead of creating a duplicate. An optional cleanup callback can be supplied with `new ConfigurationPage(component, onClose)` to stop timers, listeners and local workers. Frame invokes it once when the page is closed, disabled, uninstalled, unloaded during a profile change, or when the editor closes. The factory and cleanup run on the EDT; keep them quick and do not access the host after the extension is disabled.

The extension controls validation and explicit saving via its own public settings/data APIs. Closing the window does not save automatically. This API does not grant access to internal editor components or allow replacing Frame's settings dialog. IDs are scoped to the extension, max 64 custom pages per JAR, and duplicate IDs are rejected during activation. On older hosts these additive methods are unavailable; use `registerSetting` or a registered panel command as a fallback when supporting earlier Frame versions.

### Inline code suggestions (explicit or consented automatic)

The upcoming 1.0.5 host offers `beginInlineSuggestion(Runnable onCancel)`, its reason-aware overload `beginInlineSuggestion(Consumer<InlineSuggestionCancelReason> onCancel)`, `showInlineSuggestion(InlineSuggestionRequest request, String insertion)`, and `cancelInlineSuggestion(request)`. These are EDT-only, scoped to the calling extension and token, and do not send source code anywhere. A request contains an immutable `DocumentSnapshot`, UTF-16 `caretOffset`, and opaque request ID; it is available only for a writable active document with a single unselected caret (source length at most 1,000,000 characters).

```java
context.registerCommand("suggest", "Suggest code", () ->
    context.beginInlineSuggestion(reason -> {
        // Cancel your local worker without blocking; reasons contain no source text.
    }).ifPresent(request -> context.showInlineSuggestion(request, " // example insertion")));
```

For an asynchronous provider, keep the returned token and cancellation handle, compute off the EDT, and call `context.runOnUiThread(() -> context.showInlineSuggestion(request, insertion))`. Cancellation reasons cover caret/selection change, document edit, focus loss, workspace/tab change, Escape, completion interaction, provider replacement or cancellation, extension closure, stale context, and unavailable preview. Cancellation cannot undo accepted text; normal edits use editor Undo. Do not keep source or a request after it is invalidated.

Automatic providers register `onInlineSuggestionTrigger(Runnable)` or the retry-capable `onInlineSuggestionTriggerRetry(BooleanSupplier)` **during activation**. These callbacks run on the EDT after ordinary typing settles and receive no source. Return true after handling/skipping (including disabled/unconsented state); return false only to retry briefly at the same still-valid caret while an old worker cancels or a rate limit expires. Always check your provider's independent enable/consent before calling begin. The current host uses a 250 ms typing idle delay, 100 ms retries limited to 10 s from the edit; these are implementation parameters, not promised timing or a remote model latency guarantee. A new edit, lost focus, tab/project change or disabled provider invalidates the old anchor. Only one active suggestion owns the caret.

```java
// A local example; a network provider must not send until informed opt-in.
context.onInlineSuggestionTriggerRetry(() -> {
    if (!localSuggestionsEnabled()) return true;
    if (localWorkerBusy()) return false;
    context.beginInlineSuggestion(reason -> cancelLocalWorker())
        .ifPresent(request -> startLocalWorker(request));
    return true;
});
```

The named helpers in this snippet belong to your extension. Remote providers must disclose the bounded excerpt, file/language metadata, destination/account and usage implications, obtain explicit consent (one-time informed automatic opt-in or per-request manual confirmation), filter sensitive content, and allow revocation at any time. Disabling must cancel in-flight work. Do not automatically send all document text simply because the snapshot contains it. The host is not a network proxy, authentication provider, or security sandbox.

The host accepts at most 1,200 characters and 12 lines, normalizes LF and rejects misleading controls/formatting characters. The ghost/compact preview must show the complete insertion safely; it never changes the buffer until accepted. **Tab** (or **Ctrl+Alt+Enter**) accepts a visible valid suggestion in one undoable edit; **Escape** dismisses. An explicit/navigated normal LSP popup or snippet has priority, and normal Tab/indent/completion remains unchanged when no ghost can be accepted. A passive automatic completion may yield to a ready ghost. Late or stale results cannot modify the document.

On pre-1.0.5 binaries, the new methods/classes may be absent. Catch `LinkageError` as well as `UnsupportedOperationException` around optional feature registration/use, or require `minFrameVersion=1.0.5` in the eventual release metadata. The reason-aware and retry overloads have defaults for older implementations of the new contract; do not use `apiVersion()` alone to detect feature availability.
## 3. Command extension example

```java
package org.example.frame;

import ch.framedev.extensions.ExtensionContext;
import ch.framedev.extensions.FrameExtension;

public final class CommentExtension implements FrameExtension {
    public String id() { return "org.example.comment"; }
    public String name() { return "Comment tools"; }

    public void activate(ExtensionContext context) {
        context.registerCommand("add-note", "Insert note",
            () -> {
                if (context.activeText().isEmpty()) {
                    context.status("Open a document first");
                    return;
                }
                context.replaceSelection("// NOTE: ");
                context.status("Note inserted");
            });
    }
}
```

Register the provider in the service file, build with Maven, install the JAR, enable it, and find **Comment tools: Insert note** in the command palette.

## 4. Language-server extensions

### Concepts and capabilities

LSP servers run as separate processes using JSON-RPC over stdio. Frame manages opening/closing documents, edits and project context. The user must enable optional language adapters; syntax highlighting remains usable without them.

The current client supports:

- **Completion:** Ctrl+Space and automatic suggestions, project/library members, overloaded labels, text edits and additional imports. Numbered snippet placeholders and Tab/Shift+Tab are supported; not every VS Code snippet transformation is implemented.
- **Document symbols:** hierarchical LSP document symbols in the Structure/Outline sidebar when the server supplies them, with a conservative local parser fallback; filter and jump to declarations.
- **Diagnostics:** reported problems and editor markers.
- **Navigation/refactoring:** definition, references, rename and supported quick fixes/code actions, subject to the server's capabilities.
- **Formatting:** editor formatter integration; supported server/client behavior and separately configured formatter tools vary by language.

Not every LSP server implements every capability. Debugging is a separate integration (Java JDI), not part of LSP. Frame does not implement the VS Code extension host, Debug Adapter Protocol, arbitrary Language Server Protocol middleware or a marketplace backend.

### Managed npm server example

```java
public void activate(ExtensionContext context) {
    context.registerNpmLanguageServer(
        "python",
        java.util.List.of("pyright-langserver", "--stdio"),
        java.util.List.of("pyright@1.1.414"));
    context.registerCommand("setup", "Install or configure Python",
        () -> context.openLanguageExtensions("python"));
}
```

The npm package is installed into Frame's per-user tools location after confirmation, not globally. Node.js/npm is required. For other ecosystems declare the executable:

```java
context.registerLanguageServer("rust", java.util.List.of("rust-analyzer"));
```

### Automatic custom syntax registration

Extensions can bundle a language YAML resource and register it when activated; no manual configuration reload is required. Example `src/main/resources/languages/HelloScript.yml`:

```yaml
name: HelloScript
extensions: [hello, hscript]
keywords: [greet, repeat, print]
comments:
  line: '#'
strings: ['"', "'"]
rules:
  number: '\b\d+\b'
  annotation: '@\w+'
```

```java
public void activate(ExtensionContext context) throws Exception {
    try (var in = getClass().getResourceAsStream("/languages/HelloScript.yml")) {
        if (in == null) throw new java.io.IOException("Missing syntax resource");
        context.registerSyntax(new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
    }
}
```

The 1.0.5 host validates the declaration and compiles regexes before accepting it. Declare 1–64 unique case-insensitive concrete bare file-extension/filename keys (no leading dot, wildcard or path). Definitions are bounded to 65,536 characters and 64 regex rules; a single JAR can claim up to 256 extensions. The same syntax categories and ordered line-based regex semantics as local Frame language YAML apply. Use efficient patterns: arbitrary TextMate or multiline parser injection is not supported. Optional language-server registration is independent.

Priority is explicit user/local YAML for the exact extension, then definitions contributed by enabled JARs (lexicographic filename order, not activation order), then built-in syntax and the local generic fallback. Duplicate claims inside one JAR fail activation; competing JAR claims are resolved by that priority. An extension never writes, replaces or deletes a configuration YAML file. The host refreshes already-open tabs when enabled/disabled, on configuration reload and profile changes, without replacing unsaved content. Uninstall removes only the extension-owned syntax.

### Language IDs and runtime selection

The ID is the editor's detected language name normalized to lowercase. Examples: `java`, `yaml`, `json`, `python`, `javascript`, `typescript`, `html`, `css`, `php`, `go`, `rust`, `cpp`, `shellscript`, `csharp`. Built-in aliases normalize `golang`, `unix` and `cs`. Custom syntax YAML can assign a compatible language name and file extensions. Keep syntax detection consistent with the registration.

If the executable is not found, Frame reports it and allows the user to configure the full path. The user's local `executables.yml` can override program discovery. Core Java uses the bundled Eclipse JDT LS distribution, extracted with checksum verification. YAML and JSON are core language integrations; Python, JS/TS, HTML/CSS, PHP and the other modules are optional.

Known verified servers in this repository: Eclipse JDT LS, Pyright, TypeScript language server (JavaScript completion), VS Code HTML/CSS language servers, Intelephense PHP, Go gopls, Dart analysis server, Roslyn C# and Ruby LSP. Availability depends on OS/CPU and runtime prerequisites; test other integrations against the actual upstream executable before claiming runtime support.

## 5. Theme extension API

Themes are validated YAML. They affect the workbench, editor, code tokens, sidebar, selection, caret, tool panels (Problems, Structure, Debug), and standard dialog components. System-native file dialogs deliberately use the OS appearance.

Complete schema:

| Section/key | Meaning |
| --- | --- |
| `name` | Unique display name; nonblank |
| `base` | `dark` or `light` (FlatLaf base) |
| `colors.background` | Editor canvas |
| `colors.foreground` | Normal text |
| `colors.sidebar` | Workbench panels and tool-pane surface |
| `colors.accent` | Active controls, selected tab underline, focus |
| `colors.selection` | Selected text/items and bracket matching |
| `colors.caret` | Insertion cursor |
| `font.family` | Editor font family |
| `font.size` | Integer 8–72 |
| `syntax.keyword` | Reserved words |
| `syntax.string` | Strings, character literals and attribute values |
| `syntax.comment` | Comments and secondary text |
| `syntax.number` | Numeric literals |
| `syntax.function` | Function/method names |
| `syntax.type` | Types and capitalized identifiers |
| `syntax.constant` | Constants/booleans |
| `syntax.property` | Attributes, variables, keys |
| `syntax.annotation` | Annotations and directives |
| `syntax.operator` | Operators |
| `syntax.punctuation` | Delimiters and separators |
| `syntax.tag` | Markup tags |
| `syntax.error` | Invalid tokens |
| `components.cornerRadius` | Integer 0–60, FlatLaf component rounding |
| `components.padding` | Integer 0–40, editor/control spacing |

Use quoted six-digit hex colors, e.g. `'#B362FF'`. See [Shades of Purple](../src/main/resources/themes/ShadesOfPurple.yml) for the complete working theme. Older themes missing newer syntax categories are filled using a base palette; new themes should declare every field. The extension API does not expose an arbitrary CSS engine or arbitrary component replacements.

Put your `theme.yml` under `src/main/resources`, then:

```java
@Override
public void activate(ExtensionContext context) throws Exception {
    try (var input = getClass().getResourceAsStream("/theme.yml")) {
        if (input == null) throw new java.io.IOException("Missing theme.yml");
        context.registerTheme(new String(input.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
    }
}
```

After enabling, choose it under **View > Themes**. The theme is imported into Frame's settings and remains selectable when its extension is disabled. To publish a changed theme, use a new unique name or manage the existing theme in the settings folder; it is not silently overwritten.

## 6. Building, publishing and troubleshooting

1. `mvn install` at the root makes the API available to Maven.
2. Build your extension using `mvn package`; for all modules use `mvn -f extensions/pom.xml package`.
3. Install and explicitly enable the JAR from the Extensions manager. Test activation, command palette, missing runtimes, disabling/re-enabling, and real LSP responses.
4. Distribute the standalone provider JAR, its license, requirements, and documentation. Dependencies should not shade Frame itself into the JAR. Optional runtimes may have their own licenses.
5. Start with the test suite: `LanguageServersTest`, `RunnerResolutionTest`, `LspEditsTest`, `SyntaxFormatsTest` and `EditorTest`. The editor's GUI tests use isolated test configuration folders.

**Extension API stability:** v1 is the current contract, not a promise of VS Code compatibility. Adding optional contributions is backwards compatible with adapters that only register a command; updated adapters need the current Frame version. API-breaking changes should use a new version and migration documentation. Report errors with the Frame build version, extension ID, server command and a minimal reproduction.

**Security:** never include private keys or personal tokens in a JAR or run profile. Do not run commands as administrator. User approval is required for optional server installation. Plugin code has full user-level Java permissions; review any downloaded custom extensions before enabling them.


## 7. Formatter contributions

### What a formatter extension can do

An enabled extension may register one or more formatting engines for any language ID. Frame passes the current unsaved source buffer and the user's tab width to the formatter, then applies the returned text as an undoable edit if the buffer has not changed meanwhile. A formatter does not need a language server, and a server is not automatically a formatter. This lets an extension provide Rust, Lua, Python, or a custom language's formatting without modifying Frame core.

| API member | Contract |
| --- | --- |
| `void registerFormatter(String language, String title, ExtensionContext.Formatter formatter)` | Register during `activate`. Language IDs such as `rust`, `lua`, `python` are case-insensitive when selected. Use a human-readable, distinct title. |
| `String format(String source, int tabWidth) throws Exception` | Return the complete formatted document. Throw an actionable exception if the input is invalid, a tool is missing, or formatting fails. Do not write the source file. |
| `Code > Format document` | Uses the only registered formatter for the active language; if multiple are registered, offers a choice. |
| `Code > Format document with...` | Lets the user choose between installed formatter extensions and built-in/LSP formatting. |

The callback runs on a background thread, not the Swing EDT. Do not touch Swing components or modify the user's buffer from inside it. Frame rejects stale results when the user edits while formatting runs. Disabling the extension removes the formatter from the available options. A JAR that uses this method requires a Frame build containing the formatter API.

### Recipe A: a minimal custom formatter (no external program)

```java
package example.formatting;
import ch.framedev.extensions.*;

public final class TrimFormatter implements FrameExtension {
    public String id() { return "example.trim-formatter"; }
    public String name() { return "Example Formatter"; }

    @Override
    public void activate(ExtensionContext context) {
        context.registerFormatter("text", "Trim lines", (source, width) ->
            source.lines().map(String::stripTrailing)
                .collect(java.util.stream.Collectors.joining("\n", "", "\n")));
    }
}
```

This example is for plain text only. Never blindly trim or rewrite whitespace in indentation-sensitive languages, strings, XML mixed content, or YAML block scalars. A real language formatter should understand the grammar.

### Recipe B: run a language-specific formatter on stdin

For Rust, use rustfmt; for Lua, use StyLua. The following helper passes individual arguments (not a shell string), sends the unsaved source to stdin, reads stdout/stderr separately, and applies a timeout. Install and verify the appropriate formatter from its official distribution before using it.

```java
package example.formatting;
import ch.framedev.extensions.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.*;

public final class NativeFormatters implements FrameExtension {
    public String id() { return "example.native-formatters"; }
    public String name() { return "Rust and Lua Formatting"; }

    @Override
    public void activate(ExtensionContext context) {
        context.registerFormatter("rust", "Rustfmt",
                (source, width) -> run(List.of("rustfmt", "--emit", "stdout", "--edition", "2021"), source));
        context.registerFormatter("lua", "StyLua",
                (source, width) -> run(List.of("stylua", "-"), source));
    }

    static String run(List<String> command, String source) throws Exception {
        Process p = new ProcessBuilder(command).start();
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var output = pool.submit(() -> p.getInputStream().readAllBytes());
            var errors = pool.submit(() -> p.getErrorStream().readAllBytes());
            var input = pool.submit(() -> {
                try (var stdin = p.getOutputStream()) {
                    stdin.write(source.getBytes(StandardCharsets.UTF_8));
                }
                return null;
            });
            if (!p.waitFor(30, TimeUnit.SECONDS)) {
                p.destroyForcibly();
                throw new IOException("Formatter timed out");
            }
            if (p.exitValue() != 0) {
                throw new IOException(new String(errors.get(), StandardCharsets.UTF_8));
            }
            input.get();
            String formatted = new String(output.get(), StandardCharsets.UTF_8);
            if (formatted.isBlank() && !source.isBlank())
                throw new IOException("Formatter returned empty source");
            return formatted;
        } finally {
            if (p.isAlive()) p.destroyForcibly();
        }
    }
}
```

For real projects with unusual edition/settings, expose a configuration option in your extension or configure the formatter explicitly. Use a full executable path for custom installations; executable lookup depends on the OS and its PATH. This recipe deliberately does not install tools globally and does not concatenate user-controlled text into shell commands.

### Recipe C: Python Formatting in Frame's own extensions

```java
context.registerFormatter("python", "Python Formatting (Ruff)",
    (source, width) -> ch.framedev.editor.SourceFormatter.pythonFormat(source, true));
```

The official Frame example is in [extensions/python-formatting](../extensions/python-formatting/). It uses an installed Ruff binary or installs the pinned Ruff wheel into Frame's local tool directory if missing. Python and pip must be installed. The formatting JAR is separate from the Python Language Support JAR: the former supplies formatting, the latter supplies Pyright completion/indexing.

### Build and try your own formatter

1. Create a Maven Java 25 project with `ch.framedev:frame-editor:1.0.5` as a **provided** dependency. Build Frame first with `mvn install`.
2. Put the provider class in `src/main/java/example/formatting/`.
3. Put its fully-qualified name, e.g. `example.formatting.NativeFormatters`, in `src/main/resources/META-INF/services/ch.framedev.extensions.FrameExtension`.
4. Run `mvn package` and install the JAR via View > Extensions > Install JAR. Review and enable it.
5. Open a source file and choose Code > Format document with...; select Rustfmt or StyLua.
6. Test empty files, invalid syntax, long input, Unicode, comments, missing executables, timeout, undo, concurrent editing, disabling and re-enabling the JAR.

### Formatting rules and extension limitations

- A formatter receives an in-memory snapshot, not an on-disk filename. Avoid directly changing project files or unrelated configurations.
- Return the entire formatted buffer. Throw exceptions, rather than returning an error message as if it were code.
- Frame core provides Java, XML, YAML and JSON formatting. XML formatting uses secure parsing and leaves mixed-content documents unchanged to avoid changing their semantics. YAML formatting retains parsed comments.
- The extension's JAR may contain your own Java formatter, delegate to a trusted native executable, or use another library permitted by its license. A formatter extension is not limited to npm or Python.
- Do not claim compatibility with the VS Code extension API. The public Frame extension context is the supported API. Review third-party JARs before enabling them; they run with normal user permissions.

### Managed native language servers

An enabled, trusted extension can register an HTTPS distribution for each supported OS and CPU architecture,
using a pinned SHA-256 checksum and an executable path relative to the unpacked package (or the filename of a raw binary).

```java
context.registerManagedLanguageServer("example", List.of("example-lsp", "--stdio"),
    List.of(new ExtensionContext.ManagedArtifact(
        "linux", "x64", "https://example.invalid/example-lsp.tar.gz",
        "<replace-with-real-64-character-SHA-256>", "bin/example-lsp")));
```

Use a real verified distribution and checksum; the example URL is intentionally not downloadable. Supported OS names are `windows`, `linux`, `macos`; architecture names are `x64`, `arm64`, or `any` for architecture-neutral packages. Supported archive forms are ZIP, tar.gz, tar.xz, gzip and raw executable.
With automatic language server updates enabled, activating a trusted extension queues its registered
servers immediately, even with no document open. Frame keeps managed tools in its own installation directory.
Disabled extensions do not contribute artifacts or queue installations. Existing explicit executable configuration
takes precedence. Only enable extension JARs and artifacts you trust.
### General extension dependency preparation

During activation, a trusted extension may register an idempotent background provisioner:

```java
context.registerProvisioner("formatter", "Example formatter", () -> {
    // Verify or install your dependency in a Frame-local directory; do not change global PATH/packages.
});
```

Provisioners run outside the Swing event thread after successful extension activation when automatic language-server updates are enabled. They must not access editor UI, be safe to repeat, and throw on failure. Frame reports a failed preparation with a Retry action. Disabling the extension prevents new preparations and stale result notifications; an already-running trusted callback may finish. The Python Formatting extension uses this API to prepare Ruff immediately, even without an open file.

### General workbench and tool APIs

These are additive default methods on `ExtensionContext`, so existing API v1 extensions keep working. A new extension can register a command which opens its own dockable Swing panel and can use the exact same trusted background installer lifecycle as a bundled extension:

```java
context.registerProvisioner("my-tool", "My tool", () -> {
    context.installManagedTool("binary", List.of(new ExtensionContext.ManagedArtifact(
        "linux", "x64", "https://example.invalid/tool.zip",
        "<real-64-character-SHA-256>", "bin/tool")));
});
context.registerCommand("install", "Install my tool", () -> context.requestProvisioning("my-tool"));
context.registerCommand("panel", "My panel", () -> {
    var panel = new javax.swing.JPanel();
    panel.add(new javax.swing.JLabel("My extension"));
    context.showToolPanel("main", "My panel", panel);
    context.activeDocument().ifPresent(doc ->
        context.editDocument(doc.id(), doc.revision(), 0, 0, "// comment\\n"));
});
```

The example URL/checksum are placeholders: use verified HTTPS release artifacts with real SHA-256 values. Platform identifiers are `windows`, `linux`, `macos`; architectures are `x64`, `arm64` (or `any` for platform-independent artifacts). `installManagedTool` and `availableManagedTool` are worker-only and install inside Frame's extension-specific tool directory. They never change system PATH or package state. `requestProvisioning` is an explicit user command retry, independent of the automatic setting. `registerProvisioner` must be invoked during activation; the provisioner itself must not touch Swing. Use `runOnUiThread` for short callbacks and `notifyUser` for status/errors with an optional action. The UI callbacks and panels are tied to the active extension lifetime, and owned tool panels disappear on disable.

`activeDocument` and `openDocuments` return immutable snapshots, including an opaque per-lifetime document ID, revision, language, text and optional path. Document edits are EDT-only and revision-checked; closed, changed or read-only documents reject edits rather than silently overwriting work. UTF-16 offsets correspond to Java string offsets. `dataDirectory`, `readSetting` and `writeSetting` provide persistent extension-specific storage outside project files (shared between profiles; null removes a setting). Background work must use its own synchronization and not block the EDT.

Frame deliberately does not expose unstable internal Editor classes or unrestricted Swing internals as a supported API. Extensions are trusted JVM code running with the user's permissions, not a security sandbox. Only install extensions and download declarations you trust. Extensions should remain responsive, make provisioning idempotent, and release owned resources in `close()`.

### Independent extension versions and compatibility

New extensions should package `META-INF/frame-editor/extension.properties`:

```properties
id=example-rust-formatter
version=1.1.0
author=Example Author
minFrameVersion=1.0.2
maxFrameVersion=2.0.0
minApiVersion=1
maxApiVersion=2
```

Use a stable unique ID and a three-component numeric semantic version. Both minimums are inclusive, both maximums exclusive. Frame validates the metadata before loading extension classes. Out-of-range or malformed extensions stay installed but inactive; profile trust and extension settings are retained. Previously installed JARs without metadata continue under the legacy API-1 contract, subject to existing per-profile checksum trust. Official release adapters are updated only after matching a published official artifact's hash and identity; custom JARs require manual installation/review.

### Versioned examples and right-side panels

`showRightToolPanel` places a panel on the right on first registration, preserving the user's chosen dock layout. `dirtyDocumentPaths` exposes the paths of unsaved documents; avoid overwriting them from external workflows. See the [Hello example](../examples/hello-extension/README.md) and [custom runner example](../examples/runner-extension/README.md). Publish an independently versioned JAR using the same stable extension ID. Custom extensions are installed and updated explicitly via Extensions, and compatibility is checked before activation.

Frame's official release index, `FrameEditor-Extensions.json`, is checked against the GitHub release asset SHA-256 before selecting an update. Frame considers only installed, uniquely identified official adapters with a matching historic published digest. Releases are considered newest first; incompatible versions are skipped, and the downloaded JAR must match both the asset SHA-256 and indexed metadata. Background checks notify only. In Versions / changelog, review a compatible strictly different indexed version and its exact digest before updating or rolling back; unchanged-version rebuilds and ambiguous duplicate installations are not replaced. Older manifestless official SNAPSHOT adapters can migrate without losing profile settings. Custom update sites are outside this reviewed official mechanism: download a new trusted JAR yourself and use the extension installation/review workflow.

## Frame 1.0.3: official extension discovery and trust

Open **View > Extensions > Browse official extensions** to open the **Official Extension Browser**. Search by
extension ID/author/version and filter All extensions, Installed, Available or
Compatible. The details show installed and available versions, compatibility
ranges, and the active profile. **Install** downloads a compatible official JAR
from the verified release index; it is initially disabled. **Enable in profile**
is a separate trust decision. **Uninstall** requires confirmation and removes the
selected installed extension. Browsing alone does not install, enable or run
code. Use **Install JAR** for independently distributed third-party extensions.

Official release artifacts are verified against the published index and asset
hash. This establishes artifact integrity, not a sandbox or a guarantee that
arbitrary Java code is harmless. Trusted enabled extensions can read/write
files and launch processes with the same account permissions as Frame. Never
store secrets in source code, extension metadata, settings, or output. Review
third-party JARs before enabling them.

Compatibility ranges are half-open: minimum inclusive, maximum exclusive. Old
1.0.2/API-1 extensions remain usable in 1.0.3 within their declared range; default
methods permit additive API growth. A new method that first exists in Frame
1.0.3 requires `minFrameVersion=1.0.3` even when using the same numeric API level.
Do not inflate an existing 1.0.2 extension's minimum version merely because Frame
was updated. Keep the stable ID, independently increase your extension version
when releasing a changed artifact, and review compatibility before installing.


## Frame 1.0.3: extension-owned text consoles

`ExtensionContext.openConsole(String id,String title)` opens or reveals an
extension-owned console after activation, normally from a registered command on
the EDT. The default dock is bottom. `ExtensionConsole` is a text console, not
an interactive PTY or a replacement for the editor's normal terminal.

| Method | Behavior |
| --- | --- |
| `append(String text)`, `status(String message)` | Thread-safe bounded output and status. |
| `progress(int percent,String message)` | `-1` for indeterminate progress, `0..100` for percentages. |
| `AutoCloseable onInput(Consumer<String> listener)` | Registers an EDT callback for a user-submitted line without newline; close the returned registration to remove it. |
| `CompletableFuture<Integer> launch(ProcessSpec spec)` | Explicit launch of one owned process; command is a literal argument vector, working directory and environment. The future reports the exit status. |
| `boolean sendInput(String text)` | Offers UTF-8 input without blocking; false if unavailable or queue is full. |
| `stop()`, `running()`, `close()` | Stop/query the owned process; close releases the console and its process. |

`ProcessSpec(List<String> command,Path directory,Map<String,String> environment)`
does not implicitly invoke a shell. Launch only when the user chooses an action.
Do not put credentials into process arguments or output. Never call
`future.get()` on the EDT. Console input listeners run on the EDT; use
background operations for expensive work. Disabling/profile switching closes
the contribution and stops its process; close any extension-owned input
registrations or background tasks in `FrameExtension.close()` as well.

See [Hello Extension](../examples/hello-extension/) for tested input/echo and
cleanup. A custom build/run/debug workflow should use `ProjectRunner` instead of
launching its own unmanaged subprocess.


## Frame 1.0.3: workbench contributions and workspace events

The supported workbench API is additive; it operates through the public extension
context, not private editor classes.

| Signature | Contract |
| --- | --- |
| `showToolPanel(String id,String title,JComponent panel,DockPosition position)` | Show an extension-owned tool panel after activation with LEFT, RIGHT or BOTTOM as the initial placement. A saved user choice wins. |
| `openConsole(String id,String title,DockPosition position)` | Open/reveal a managed console with an initial preferred dock. |
| `hideToolPanel(String id)` | Remove the named panel (and stop an owned console), without touching other tools. |
| `registerWorkbenchAction(String id,String title,Set<ActionPlacement> placements,String shortcut,Runnable action)` | Register during activation, with MENU, TOOLBAR, ACTIVITY, EDITOR_CONTEXT placements. It also registers the command; optional desktop shortcut must not override an existing binding. |
| `onWorkspaceEvent(Consumer<WorkspaceEvent> listener)` | Register during activation; PROJECT_CHANGED, ACTIVE_FILE_CHANGED, FILE_OPENED, FILE_SAVED and FILE_CLOSED callbacks on the EDT. Listener removed when disabled/profile changes. |

`WorkspaceEvent(type, project, activeFile, file)` supplies paths; `project` is null
when no project is open, and an untitled or absent active file may also be null. Use the document snapshot API when you need a revision,
text or read-only state. The callbacks execute on the EDT: read the event and
schedule lengthy work on a worker thread. A panel may be moved, floated,
redocked, collapsed and restored using Frame's docking controls. These are
user-owned placement preferences, not a way for extensions to override layout
settings. Multiple panels/console instances need distinct stable IDs; keep them
unique within the extension. Registering a workbench action is not an arbitrary
menu-group injection API: the placements above are the supported locations.

The full [Hello example](../examples/hello-extension/) demonstrates a command
with three placements, an initially left-docked settings panel, a bottom
console, workspace events and explicit subscription/console cleanup.

### Lifecycle checklist

- Register commands, runners, workbench actions and workspace listeners within
  `activate()`. Show panels/consoles from commands after activation.
- Keep each contribution ID stable across versions and unique within its scope.
- Preserve user-selected docking, toolbar and shortcut preferences.
- Use `activeDocument()` for a revision-checked snapshot; pass UTF-16 indices
  and expected revision to `editDocument(...)`, and handle false without
  overwriting the user's newer edits.
- Worker tasks may use `runOnUiThread` for short UI callbacks. Disabled
  extensions cannot continue through the host callbacks.
- Stop custom tasks and close process/input registrations in `close()`; the host
  removes its owned contributions and stops its owned consoles. Do not close
  another extension's panels or the user's terminal.

### Structured extension settings (1.0.3)

Register each `ExtensionSetting<T>` once during activation. The Extension Manager
renders a generated form under **Extension settings** for an enabled extension.
Changes are validated and written only on **Save**; **Cancel** keeps persisted
values. The schema ID is extension-local; duplicate IDs or more than 64 fields
are rejected. Use stable IDs and keep defaults valid when evolving the schema.

| Factory | Result |
| --- | --- |
| `ExtensionSetting.string(id,label,defaultValue)` | Single-line text, `ExtensionSetting<String>`. |
| `ExtensionSetting.bool(id,label,booleanDefault)` | Checkbox, `ExtensionSetting<Boolean>`. |
| `ExtensionSetting.integer(id,label,defaultValue,min,max)` | Range-validated integer, `ExtensionSetting<Integer>`. |
| `ExtensionSetting.choice(id,label,defaultValue,List<ExtensionSetting.Choice>)` | Select one of the declared string values; each choice carries a value and display label. |

```java
private static final ExtensionSetting<Boolean> LOG =
    ExtensionSetting.bool("logFileEvents", "Log file events", true);

// Within activate(context):
context.registerSetting(LOG);

// From a later command or workspace event:
boolean enabled = context.settingValue(LOG);
```

`registerSetting(ExtensionSetting<?> setting)` must run during activation;
`<T> T settingValue(ExtensionSetting<T> setting) throws IOException` reads
the registered schema object (reuse that exact object). An absent or invalid
old persisted value falls back to its declared default. Read when performing
the action rather than caching the value across user changes. Structured values
are stored per extension owner independently from legacy `readSetting` /
`writeSetting` values and survive deactivate/reactivate/profile switching.
They are not intended for secrets. The host does not expose a programmatic
write method for typed settings; the generated settings UI owns user changes.

### Action grouping, icons and file lifecycle events

The additional overload
`registerWorkbenchAction(id,title,placements,shortcut,group,icon,action)`
supports an extension-local menu group and optional small Swing `Icon`.
The group label is limited to 80 characters; null/blank remains ungrouped.
Icons must be 1–24 pixels in each dimension. Draw using the component's colors
to respect themes. Group identity is scoped by the extension, so similarly
named groups from unrelated extensions do not merge. The same registered
action can still be discovered in the command palette and any enabled placement.

`WorkspaceEvent` now contains `type()`, `project()`, `activeFile()` and
`file()`. FILE_OPENED, FILE_SAVED and FILE_CLOSED identify the specific
affected file via `file()`; `activeFile()` is the active tab at dispatch time
and may differ. Null paths are possible for untitled or missing tabs. The
three-argument constructor remains available for older code. Existing
PROJECT_CHANGED and ACTIVE_FILE_CHANGED behavior remains. All listeners run on
the EDT and are removed by the host when their extension is disabled.
The Hello sample demonstrates all three lifecycle events, grouped actions,
a theme-friendly icon and a typed boolean controlling event output.

## Frame 1.0.3: panel on explicit enable

"onExplicitEnable(Runnable action)" registers a callback during activation. It is invoked on the EDT only after a successful explicit user Enable, after contribution registration is complete. Open an optional owned panel there; do not start authentication, send project data, or make model requests merely because a panel opens. It does not run on normal editor startup, profile switching or extension update. Usual user docking preferences and lifecycle ownership apply.

### Rich notifications

Existing `notifyUser(title, message, error, actionLabel, action)` continues to display
literal plain text. To explicitly opt in to safe rich content, use:

```java
import ch.framedev.extensions.NotificationContent;

context.notifyRich("Build results",
    NotificationContent.markdown("**Failed:** one test.\n\n- Check the logs\n- Retry the build"),
    true, "Retry", this::retry);

context.notifyRich("Index ready",
    NotificationContent.html("<style>.ok { color:#278640; font-weight:bold; }</style>"
        + "<p class='ok'>Index complete</p><p>All symbols are available.</p>"),
    false, null, null);
```

The same theme-aware native text view is used in the notification toast and
notification history. Markdown supports emphasis, headings, code, lists, and
non-activating link labels. HTML supports structural text elements and a strict
CSS subset: `color`, `background-color`, `font-weight`, `font-style`,
`text-decoration`, `font-size` (10–24 px), and generic `font-family`.
Use inline styles or simple tag/class rules in local `<style>` blocks.
No script, external stylesheet, image retrieval, browser navigation, CSS URLs,
imports, or active hyperlinks are supported; an explicit notification action
is the supported way to perform an operation. Copy message retains the original
notification source. Rich content is bounded to the same 16,000-character
limit as plain notifications. Actions and posted notices remain scoped to the
enabled extension lifetime. On hosts without rich support, the default API
falls back to literal source text.
## Refreshing accepted external edits

After a reviewed atomic disk transaction, trusted extensions can call `refreshAppliedFiles(Path originalProject, Map<Path,String> expectedContents)` on the UI thread. Only the verified selected post-apply contents refresh existing clean tabs; dirty or independently modified files are returned as skipped. This does not write files. Keep the live project review and approval separate from refresh.


`ExtensionContext.activeSelection()` (1.0.5) returns an immutable `DocumentSelection(document, start, end)` on the EDT, or an empty Optional when there is no selection. Offsets are UTF-16 and refer to the included document revision; `selectedText()` returns exactly that selection. It is a snapshot only and does not grant filesystem or network permissions.
