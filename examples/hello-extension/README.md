# Hello Extension

This standalone Maven example remains compatible with **Frame Editor 1.0.3** on API 1, and demonstrates optional 1.0.5 development syntax registration. Build this current source against the matching development SDK with JDK 25. Its new method is guarded for older binaries; no new required minimum is declared. Its Frame dependency is `provided`: the editor supplies the API at runtime, so do not bundle another copy of Frame into your extension.

## Build and test

First install Frame Editor's Maven artifact into your local Maven repository from the project's root:

```sh
mvn clean install
```

Then from this directory:

```sh
mvn test
mvn package
```

The developer tests use JUnit and an in-memory `TestContext`, without launching Frame or requiring a display. They check service discovery, version metadata, the greeting command, theme registration, and the initial dock position, settings callbacks, console input and lifecycle cleanup.

The installable extension is `target/hello-extension-1.2.0.jar`. Choose View > Extensions > Install JAR, select that file, review trust and click Enable. Open a file or create a new one, then use Ctrl+Shift+P and run Hello Extension: Insert greeting.

The sample also imports Hello Purple. ExtensionContext.registerTheme accepts a complete Frame YAML theme. Imported themes remain available independently of the extension's activation; choose them from Themes. Run Hello Extension: Show greeting panel to open the initially left-docked panel and save a greeting using the extension settings API. Disable the extension to remove its owned panel.

## Versioning and updates

The POM and `src/main/resources/META-INF/frame-editor/extension.properties` declare version 1.2.0, compatible with Frame 1.0.3 through (but not including) 2.0.0. Increase both version values for a new release; keep `id=demo.hello` stable. Change the expected version in the metadata test as well. Rebuild with `mvn clean test package` and explicitly install the replacement in Extensions. Extension settings remain associated with the stable ID. Custom extensions are never silently replaced by official updates.

See the [extension API](../../docs/EXTENSION-API.md) and [Lua runner example](../runner-extension/README.md).


Version 1.2.0 requires Frame 1.0.3: the greeting console accepts user-submitted lines and echoes them. Open it through the command palette; close() removes the input callback and closes the console. Earlier 1.1.0 builds remain on the 1.0.2 contract.

The greeting panel initially docks on the left. The console initially docks at the bottom. The Insert greeting command contributes to the Extensions menu, toolbar and editor context menu. A workspace event listener updates the console status. Use Frame's own docking controls to move, float, redock or hide these contributions; saved user preferences take precedence.

The generated **Extension settings** form includes `Log file events in greeting console`, a typed Boolean schema registered during activation. Toggle and Save to control logging of FILE_OPENED, FILE_SAVED and FILE_CLOSED in the console. `event.file()` identifies the affected file, not necessarily the active tab. The old greeting-panel load/save test remains independent and demonstrates the legacy read/write string setting. The Insert greeting action uses the extension-local Greetings group and a theme-colored 16-pixel icon.


## Automatic syntax highlighting (Frame 1.0.5 host)

Enable the sample and open a file named `demo.hello` or `demo.hscript` with text like:

```text
# HelloScript
greet "Frame"
repeat 3
print "Hello!"
```

The bundled `src/main/resources/languages/HelloScript.yml` is registered by `activate()` using the new `registerSyntax(String yaml)` API. Keywords, comments, numbers and strings use the active editor theme. Already open documents refresh automatically; disabling/uninstalling the sample or selecting a profile without it restores fallback syntax. Existing user YAML wins and is never overwritten. Older compatible Frame hosts still offer the original example features; the registration call falls back safely there. Build this source against the development host containing the new API.
