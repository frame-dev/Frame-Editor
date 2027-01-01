# Example: an extension-owned Lua runner

This standalone Maven example requires **Frame Editor 1.0.3** and extension API version 1. It also runs on the 1.0.5 development host without requiring any of the new optional APIs; its minimum stays unchanged. It uses a provided Frame API dependency and requires JDK 25.

## Build and test

First install the Frame Maven artifact from the Frame Editor root:

```sh
mvn clean install
```

From this directory:

```sh
mvn test
mvn package
```

The developer tests use JUnit and an in-memory ExtensionContext to check service discovery, extension metadata, supported Run/Build modes, command argument vectors, environment, working directory and cancellation. They do not need Lua installed.

For an optional real interpreter test, install both `lua` and `luac` (Lua 5.4 recommended) on PATH, or set `FRAME_EXAMPLE_LUA` and `FRAME_EXAMPLE_LUAC` to their absolute executable paths, then run:

```sh
mvn -Dframe.example.lua.integration=true test
```

The opt-in test executes a temporary Lua source through the actual runner plan, verifies a real argument containing spaces, checks valid syntax with `luac -p`, and confirms invalid syntax fails. It runs no files from your live project. If the test is enabled but the tools cannot be found, it fails with an explicit setup message.

## Install and update

Install `target/sample-lua-runner-1.1.0.jar` in Extensions and explicitly enable it in the selected profile. Ensure Lua and luac are installed or configured under Settings (Executables). Open a saved .lua file and choose Run or Build. Run configurations lets you supply arguments and a working directory. This example deliberately does not claim Debug support.

To publish a replacement, increase both the POM version and `src/main/resources/META-INF/frame-editor/extension.properties` version; update the metadata test's expected version. Keep the stable `id=demo.lua-runner` and pin the intended `frame.version`. Run `mvn clean test package`, then explicitly install the new JAR. Custom extensions are not silently replaced by official updates.

See [RUNNER-API.md](../../docs/RUNNER-API.md) for the complete runner API and lifecycle.


Version 1.1.0 demonstrates the 1.0.3 runner descriptor, project markers, selectable configuration template and optional compiler-output diagnostics via onEvent. The terminal owns execution and Stop; the extension never launches a process from prepare(). Earlier 1.0.0 builds use the 1.0.2 runner contract and remain compatible within their ranges.
