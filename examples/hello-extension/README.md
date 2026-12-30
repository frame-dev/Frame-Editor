# Hello Extension

This standalone Maven example targets **Frame Editor 1.0.2**, JDK 25, and extension API version 1. Its Frame dependency is `provided`: the editor supplies the API at runtime, so do not bundle another copy of Frame into your extension.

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

The developer tests use JUnit and an in-memory `TestContext`, without launching Frame or requiring a display. They check service discovery, version metadata, the greeting command, theme registration, and the right dock panel's load/save settings callbacks.

The installable extension is `target/hello-extension-1.1.0.jar`. Choose View > Extensions > Install JAR, select that file, review trust and click Enable. Open a file or create a new one, then use Ctrl+Shift+P and run Hello Extension: Insert greeting.

The sample also imports Hello Purple. ExtensionContext.registerTheme accepts a complete Frame YAML theme. Imported themes remain available independently of the extension's activation; choose them from Themes. Run Hello Extension: Show greeting panel to open the right dock and save a greeting using the extension settings API. Disable the extension to remove its owned panel.

## Versioning and updates

The POM and `src/main/resources/META-INF/frame-editor/extension.properties` declare version 1.1.0, compatible with Frame 1.0.2 through (but not including) 2.0.0. Increase both version values for a new release; keep `id=demo.hello` stable. Change the expected version in the metadata test as well. Rebuild with `mvn clean test package` and explicitly install the replacement in Extensions. Extension settings remain associated with the stable ID. Custom extensions are never silently replaced by official updates.

See the [extension API](../../docs/EXTENSION-API.md) and [Lua runner example](../runner-extension/README.md).
