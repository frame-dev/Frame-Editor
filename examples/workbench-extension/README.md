# SDK Notes: independent workbench extension

A maintained third-party example that uses the 1.0.7 **public SDK only**. Requires JDK 25, Maven and the locally installed [SDK](../../sdk/README.md). Copy this entire project outside Frame and run:

```sh
mvn clean test package
```

The test JAR is `target/frame-workbench-extension-1.0.0.jar` (not the intermediate `original-…` JAR). It bundles LSP4J and its dependencies for the separate offline language-server process; Frame API remains provided, never bundled. No editor binaries or private classes are required. The extension keeps a bounded, digest-verified copy of its own shaded runtime in its extension-private data directory for the child JVMs, so unloading/uninstalling the ordinary JAR is not blocked by Windows file handles. These content-addressed copies are not new installed extensions; prior version copies may be removed manually when the editor is closed. LSP4J is distributed under EPL-2.0; its dependency notices are retained in JAR resources.

Load it using the reviewed local [developer mode](../../docs/EXTENSION-DEVELOPER-MODE-1.0.7.md) test workflow. To try it:

1. Open the included **samples** directory as a workspace and open `demo.sdknotes`.
2. **SDK Notes: Open panel** opens an owned tool window showing a count of workspace lifecycle events. Switching/opening/saving files updates that count when enabled. Closing/unloading removes the contribution; source text and paths are not logged.
3. **SDK Notes: Show preferences** reads the private typed setting. In an ordinary reviewed installed extension use **Extension settings** to change these typed Boolean/integer values. Developer-mode data is separate.
4. The custom note syntax highlights three directives. The stdio LSP implements genuine prefix completion for four note directives; type `re` at the beginning of a line and try Ctrl+Space to see `review`. **SDK Notes: Language capabilities** reports what the ready server actually advertises. It does not claim definition, reference, formatting or diagnostics from the server.
5. The distinct contributed formatter trims horizontal trailing spaces, preserves existing line endings and edits the unsaved buffer. Choose Format on the note file, then save explicitly if desired.
6. **SDK Notes checker** is an explicitly selected Run adapter. It uses the current JDK and a read-only checker process on the selected saved file inside the project. It prints a count of recognized directives and exits nonzero on invalid input. No Debug or Build adapter is claimed.
7. **SDK Notes: Count open project notes** demonstrates cancellable worker tasks and bounded immutable snapshots. It returns a local count rather than reading files or executing commands.

The server only retains bounded open documents and returns actual prefix-matching CompletionItems; no network calls, downloads, project scans or external interpreter are necessary. The runner starts only through an explicit host Run command. Build/test fixture dependencies must be available to Maven. Unload with developer mode after testing. For an independent command-only template, use the [starter](../extension-starter).