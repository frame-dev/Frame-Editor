# Frame Editor language extensions — developer guide

## Architecture

Frame Editor separates **syntax highlighting**, **language-server integration**, and **server runtimes**.

| Layer | Responsibility |
| --- | --- |
| Core | Editor, project explorer, document lifecycle, themes, Ctrl+Space, LSP client, process handling, and Maven/Gradle |
| Core language support | Java (bundled Eclipse JDT LS), YAML and JSON |
| Optional language extension | A small, independently built Java JAR that declares a language ID, server command and optional installation metadata |
| Server runtime | The actual language server executable or Node package; installed locally only with the user's consent |

This separation is deliberate: adding a language does not require shipping every compiler or server with Frame. Syntax coloring works even when a language extension is not installed. Optional LSPs are not connected simply because a server happens to be on PATH: the corresponding trusted extension must be enabled. A language server is a separate process, **not** a Java class inside the adapter JAR. This also avoids redistributing a server under a license that does not permit it.

### Runtime flow

1. The user opens a source file. Frame determines its language ID from the file extension / syntax mode.
2. The core checks whether the language is built in or an enabled extension has registered it.
3. If an optional extension is missing, Frame offers to open the Extensions manager. If the extension is enabled and trusted, automatic provisioning is queued when configured; missing or failed tools are reported with a retry/configuration action.
4. Once allowed, the core starts the configured command in the project root, connects using LSP JSON-RPC over standard input/output, sends initialize/didOpen/didChange and the cursor position.
5. Ctrl+Space requests completion; the server returns candidate labels and edits. Frame applies matching text edits, imports and numbered placeholders against the current document snapshot. Local snippets are available as fallback.
6. Disabling an extension stops its optional language integration on reload; the locally installed runtime remains available for future activation.

The main Java server is the bundled Eclipse JDT LS distribution. It is checksum-verified, extracted locally, and given a per-project workspace/configuration. It does not require VS Code to be installed.

## Build and install the existing extensions

From the root of Frame Editor:

```sh
mvn install
mvn -f extensions/pom.xml package
```

Each module creates a separate JAR, for example a language-server adapter or a formatting extension such as `frame-python-formatting-1.0-SNAPSHOT.jar`. For example, Python is `extensions/python/target/frame-python-lsp-1.0-SNAPSHOT.jar`.

In Frame, choose **View > Extensions > Install JAR**, select the JAR, and click **Enable** after reviewing trust. When automatic updates are enabled, Frame queues the runtime installation immediately. You can also choose **Language Extensions**, select the language and click **Install** to retry a missing executable or configure a custom path. Open a source file and press Ctrl+Space at a relevant expression.

With automatic language-server updates enabled, enabling a trusted extension provisions its declared dependencies immediately, even before opening a source file. The Language Extensions manager also provides a manual install/retry path. Frame installs into its per-user `tools` directory, never the global npm installation or operating-system PATH. The bundled Java server is separate.

- npm-backed servers (Python, JS/TS, HTML/CSS, PHP, Shell and other declared npm packages) use a working existing Node/npm or a checksum-pinned Frame-local Node distribution.
- Native Marksman, LuaLS, rust-analyzer, clangd, Taplo, Kotlin and Zig servers use verified, platform-specific downloads where upstream publishes a compatible artifact.
- Go and Dart can provision a portable SDK; C# can use an installed compatible SDK or a verified portable .NET SDK. Ruby LSP requires a working Ruby/RubyGems toolchain (including native build prerequisites where needed); its gems install in Frame's tools directory. Swift needs an installed Swift toolchain or Xcode developer tools containing SourceKit-LSP.
- On platforms where upstream has no compatible binary or a prerequisite is missing, Frame reports the problem and accepts an explicit executable path. It does not silently install system SDKs or pretend an incompatible architecture is supported.

Custom extensions can describe their own native distributions with `registerManagedLanguageServer` or register pinned npm packages. See [the extension API](../docs/EXTENSION-API.md#managed-native-language-servers).

## Write your own extension

Create a module alongside the others, for example `extensions/my-language`:

```text
my-language/
  pom.xml
  src/main/java/com/example/frame/MyLanguage.java
  src/main/resources/META-INF/services/ch.framedev.extensions.FrameExtension
```

Add the module name to `extensions/pom.xml` if you want it built with the full reactor. The following standalone Maven POM can also be used outside this repository after installing the Frame API from the main project:

```xml
<project xmlns="http://maven.apache.org/POM/4.0.0">
  <modelVersion>4.0.0</modelVersion>
  <groupId>com.example.frame</groupId>
  <artifactId>my-language-extension</artifactId>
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

Implement `FrameExtension`. This is a practical example using Python's actual pinned Pyright server:

```java
package com.example.frame;

import ch.framedev.extensions.ExtensionContext;
import ch.framedev.extensions.FrameExtension;
import java.util.List;

public final class MyLanguage implements FrameExtension {
    @Override public String id() { return "example.python"; }
    @Override public String name() { return "Example Python LSP"; }

    @Override
    public void activate(ExtensionContext context) {
        context.registerNpmLanguageServer(
            "python",
            List.of("pyright-langserver", "--stdio"),
            List.of("pyright@1.1.414")
        );
        context.registerCommand(
            "setup", "Install or configure Python LSP",
            () -> context.openLanguageExtensions("python")
        );
    }
}
```

For a server installed through a system package manager, register its command instead:

```java
context.registerLanguageServer("rust", List.of("rust-analyzer"));
```

Use the actual language ID the editor detects (e.g. `python`, `php`, `html`, `css`, `typescript`). Server commands are argument arrays, not shell command strings. Use stdio where required. New language syntax can be registered separately via YAML definitions in the editor configuration; see the root README's Custom syntax section.

Declare the provider by placing this one line in the service file:

```text
com.example.frame.MyLanguage
```

Build with `mvn package`, install the resulting JAR, enable it, and test against a disposable project. Your JAR contains the adapter; optional dependencies are fetched by the prompted installer. Do not shade Frame Editor into the extension. Prefer pinned server versions and honor server license terms.

### Other API entry points

- `registerCommand(id,title,action)`: command palette actions.
- `registerTheme(yaml)`: import a validated theme (see `examples/hello-extension`).
- `projectFolder()` (null with no explicit project open), `activeFile()`, `activeText()`, `replaceSelection(text)`, `open(path)`, `status(message)`: editor integration.
- `close()`: release extension-owned resources. Do not block the Swing event thread.

Extensions are trusted local Java code, not sandboxed and not VS Code-compatible. Frame verifies enabled JAR hashes on subsequent launches; changed JARs need review. Do not enable untrusted JARs. Confirm downloads; server packages are not silently installed or executed through arbitrary shell strings.

## Verified language examples

| Extension | Server | Tested suggestion |
| --- | --- | --- |
| Python | Pyright | `Helper().custom_frame_m` → `custom_frame_method` from another file |
| HTML/CSS | VS Code HTML/CSS language servers | `<bu` → `button`; `body { displ` → `display` |
| PHP | Intelephense | `customFrameM` → custom PHP function `customFrameMethod` |
| JavaScript/TypeScript | TypeScript language server | JavaScript string `subs` → `substring` |
| Java (core) | Eclipse JDT LS | Cross-file, same-class and JDK library methods |

The PHP server is fetched separately under its own license; no premium license or key is bundled. The other optional extension JARs compile, but each runtime has distinct requirements and requires real testing with its installed server.

## Test & debug

```sh
mvn test
mvn -Dtest=LanguageServersTest test
mvn -Dtest=RunnerResolutionTest test
mvn -Dtest=SyntaxFormatsTest test
```

Tests for specific external servers skip if the required executables are missing. Install the runtime to reproduce the actual protocol tests. For optional LSPs, test both before enabling (no server should connect) and after enabling. Test again with missing tooling, invalid configuration, multiple files, and after disabling. Check the editor status, server command and working directory instead of assuming a compiled adapter proves completion.

## Distribution

Build Frame's native package on each target system using a full JDK 25:

```sh
mvn -Pdesktop install
mvn -f extensions/pom.xml package
```

Windows ZIP includes an EXE and Java runtime; macOS ZIP includes an app bundle; Linux creates a runnable tar.gz and ZIP. The resulting packages are placed in `target/desktop`. Independently publish the individual JARs or ZIP containing them; the provided CI workflow builds artifacts for download on its native runner, not automatic public releases. The project ships third-party notices; consult the upstream licenses before redistributing runtimes.



For custom formatters and examples for Rustfmt, StyLua and Ruff, see [Formatter contributions](../docs/EXTENSION-API.md#7-formatter-contributions).

### Reviewed extension updates and rollback

Frame checks the official repository's stable releases on startup and provides a **Check updates** command in Extensions. An installed official adapter must have its exact published artifact filename and a SHA-256 matching a known earlier stable release. A newer or older compatible indexed release can replace the old one only after an explicit review of its exact SHA-256. Startup checks only notify. Existing trusted hashes are advanced only in profiles that trusted those same old bytes; disabled and independently changed profiles are not enabled or trusted automatically. Failed activation rolls back to the prior JAR and trust manifest. Unrecognized, renamed, custom and locally built JARs are left alone. The `autoUpdateExtensions` setting controls automatic availability checks independently of managed language-server updates; manual review remains available. Rollback does not trigger a forced update.

### Official Extension Browser

Open Extensions ÔåÆ Browse official extensions to search by extension ID, version or author. Filter all, installed, available or compatible entries. The browser selects the newest compatible stable release's indexed adapter; when none is compatible it displays the newest incompatible entry without an Install action. The published index and downloaded JAR are separately SHA-256 checked, with exact metadata and official identity verification. Installing never enables executable Java code: use Enable in profile and confirm the trust prompt. Uninstall removes that JAR and its enabled trust records from all profiles, preserving profile names, other extensions, and extension-private settings. No missing optional extension is reinstalled automatically. Existing legacy or custom JARs are not silently overwritten; use the explicit official replacement workflow for eligible legacy artifacts.

### Built-in XML language support

XML (including Maven's pom.xml) is a core language, not an optional extension. With automatic language-server setup enabled, Frame downloads the official Eclipse LemMinX 0.31.2 uber JAR from the [Eclipse releases repository](https://repo.eclipse.org/content/repositories/lemminx-releases/), verifies its pinned SHA-256, and launches it with Frame's Java runtime. The JAR and schema cache stay in Frame's tools directory; no global install is needed on Windows, Linux or macOS. A configured external lemminx command remains supported. Local and remote XML schemas provide completion and diagnostics; Maven POM XML schema support does not imply Maven artifact-coordinate or dependency search.
