# Frame Editor Extension API v1

**Public Java package:** `ch.framedev.extensions`  
**API version:** 1  
**Required build runtime:** JDK 25 or compatible later JDK; compile with release 25.  
**Artifact:** `ch.framedev:frame-editor:1.0-SNAPSHOT` (provided dependency).  
**Compatibility:** Frame's own Java API, not the VS Code extension API or IntelliJ Platform SDK.

This is the normative reference for the public interfaces in the current source tree. See [Language extension developer guide](../extensions/README.md) for a full Maven project and examples of language-server adapters.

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

## 2. ExtensionContext: complete method reference

| Signature | Behavior and constraints |
| --- | --- |
| `Path projectFolder()` | Current project root. The temporary configuration-folder explorer view does not replace it. |
| `Optional<Path> activeFile()` | Path of the selected saved document, or empty for an untitled file/no active document. Do not assume a document exists. |
| `Optional<String> activeText()` | Current document buffer, including unsaved edits; empty when there is no active document. |
| `void replaceSelection(String text)` | Replaces the current editor selection, or inserts at the caret. No-op if no document is selected. It changes the user's editor buffer, not the on-disk file directly. |
| `void open(Path path)` | Opens a file or folder in Frame; provide an existing path. |
| `void status(String message)` | Sets the status-bar message. Keep messages short and never include secrets. |
| `void registerCommand(String id, String title, Runnable action)` | Adds a command under `extension.<extension-id>.<id>`. ID must match `[a-zA-Z0-9_.-]+`, title must be nonblank; duplicate IDs are rejected. The action executes on the EDT; exceptions are reported. |
| `void registerTheme(String yaml) throws IOException` | Validates a complete theme YAML payload and imports it into the user's Frame themes folder. An identical existing theme is accepted; a conflicting same-name theme is rejected. |
| `void registerLanguageServer(String language, List<String> command)` | Registers a stdio LSP command for one lowercase ID matching `[a-z][a-z0-9-]*`. The command is an executable and individual nonblank arguments, never an arbitrary shell string. The server must already be installed or separately configured. |
| `void registerNpmLanguageServer(String language, List<String> command, List<String> packages)` | Registers a language server plus npm package installation metadata. Package names may be scoped, and may include a pinned version; shell flags, URLs and arbitrary scripts are rejected. Frame installs packages locally after explicit user confirmation. |
| `void openLanguageExtensions(String language)` | Opens Frame's language-extension manager with the requested language selected. It does not install software without confirmation. |

Registered command IDs are scoped by plugin ID. A registered server becomes usable only while its optional extension is enabled and language servers are enabled in settings. Explicit user-configured server commands take priority over contributed defaults. Avoid shipping multiple extensions that compete for the same language ID; Frame's current map-based registry is not a prioritised multi-server system.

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

### Language IDs and runtime selection

The ID is the editor's detected language name normalized to lowercase. Examples: `java`, `yaml`, `json`, `python`, `javascript`, `typescript`, `html`, `css`, `php`, `go`, `rust`, `cpp`, `shellscript`, `csharp`. Built-in aliases normalize `golang`, `unix` and `cs`. Custom syntax YAML can assign a compatible language name and file extensions. Keep syntax detection consistent with the registration.

If the executable is not found, Frame reports it and allows the user to configure the full path. The user's local `executables.yml` can override program discovery. Core Java uses the bundled Eclipse JDT LS distribution, extracted with checksum verification. YAML and JSON are core language integrations; Python, JS/TS, HTML/CSS, PHP and the other modules are optional.

Known verified servers in this repository: Eclipse JDT LS, Pyright, TypeScript language server (JavaScript completion), VS Code HTML/CSS language servers and Intelephense PHP. Test other integrations against the actual upstream executable before claiming runtime support.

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

**Extension API stability:** v1 is the current contract, not a promise of VS Code compatibility. Adding optional server metadata is backwards compatible with adapters that only register a command; updated adapters need the current Frame version. API-breaking changes should use a new version and migration documentation. Report errors with the Frame build version, extension ID, server command and a minimal reproduction.

**Security:** never include private keys or personal tokens in a JAR or run profile. Do not run commands as administrator. User approval is required for optional server installation. Plugin code has full user-level Java permissions; review any downloaded custom extensions before enabling them.


## Formatter contributions

Register a trusted formatter by language ID and display name. The callback receives the current text and tab width on a background thread, returns formatted text, and must not manipulate Swing or edit project files itself. Frame applies the result only if the document revision still matches. It removes contributions when the extension is disabled.

`java
context.registerFormatter("python", "Python Formatting (Ruff)",
    (source, width) -> ch.framedev.editor.SourceFormatter.pythonFormat(source, true));
``n
Use **Code → Format document with...** to select an installed formatter. The separate Python Formatting JAR installs a pinned Ruff wheel into Frame's local tool directory if necessary. Python and pip are required. No global Python environment is modified.
