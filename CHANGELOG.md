# Changelog

## Current development build

### IDE workbench
- Command Palette with category and shortcut labels, acronym and multi-word matching, recent commands, keyboard navigation and live extension commands.
- Java JDI debugger with cross-class breakpoints, local/argument and object/array inspection, navigable Call Stack, Step Out and breakpoint management.
- Test Explorer for Maven/Gradle JUnit and pytest with individual or grouped runs, output, cancellation and reported per-test states.
- Git changes and commit history with colored diffs, explicit staging, and an editable conflict-resolution view; no automatic staging or committing.
- Semantic project-wide rename with a reviewable workspace edit preview, supported safe source-file renames and grouped, searchable Find All References.
- User-created extension profiles with independent trusted enabled JARs and shared installed extensions.
- Searchable Settings, editable menu/toolbar/activity-bar order and keyboard shortcuts, advanced configuration editing with validation before saving.

### Stability, performance and usability
- Prevent duplicate caret notifications from cancelling valid completion requests; retain recovered results without stealing compositor focus.
- Complete missing safe Java public-type filename moves when the language server returns only text edits; preserve collision and workspace-boundary checks.
- Recover normal window geometry on WSLg when restoring a saved maximized window; never override ordinary user moves or resizes.
- Responsive side/bottom tool layouts: stack Tests, Git and Notifications in narrow docks; compact Debugger tabs and adaptive tool controls.
- Theme-native terminal scrollbars including search markers; reuse a single completed automatic Run/Test/Build output tab, with explicit + for separate terminals.
- Coalesce and cap background Test Explorer and Debugger output, discard stale session logs and retain scrollback during theme switches.
- Load large directory trees lazily in the background; bound file search results and discard stale project updates.
- Reduce per-keystroke status work, coalesce preview rendering and cache minimap text pixels independently of scrolling.
- Recover language-server sessions after unexpected process exit with bounded retries; fail pending requests promptly and replay live document buffers. Filter obsolete completion and formatter results.
- Non-blocking in-window notifications with actionable missing LSP/extension prompts, history and duplicate coalescing. Extend language catalog and fix managed-server detection.
- Isolate failed extension activation and cleanup from healthy extensions; avoid copying entire profile manifests for each lookup.
- Check source content fingerprints and reviewed disk versions before atomic saves. Bound asynchronous recovery writes, preserve prior valid checkpoints and independent-window drafts, and validate recovery after a forced editor JVM termination.
- Live heap indicator, editable next-launch heap limit, verified bundled runtime launch and no edits to signed application bundles.
- Unified light/dark Structure, Test and Debug tool panels; rounded palette-aware scrollbars, larger Run dropdown and configurable dock positions.
- Normal Java Run and Debug use Maven/Gradle build output and resolved dependencies instead of single-file compilation; run selected JUnit classes through their build tool and toggle debug breakpoints in the gutter.
- Window geometry, maximized state and zoom preferences restore independently of the theme; relocate safely to an available display.
- Defer the unused file chooser until needed to reduce startup work.
## Frame Editor 1.0.0 (Build 11)

### Linux editor
- Use an in-editor completion overlay on Linux, avoiding native popup focus loss on Wayland/XWayland.
- Adaptive popup sizing, visible keyboard selection, resize grip, mouse selection, Enter/Tab insertion, Ctrl+Space and Ctrl+Shift+Space.
- The welcome screen scrolls in small windows, preserving usable action buttons.
- Wait for language-server shutdown before cleaning up temporary workspaces.

- Completion lists use a single column and concise, one-line symbol labels; Right/Left opens or closes a separate documentation pane.
- Hover over diagnostics to view the problem, copy the error, or choose an actual LSP quick fix, including ambiguous imports.
- Live language-server and project update statuses appear in the status bar.
- Navigate to declarations, types, implementations and references from the editor context menu. Open external Java library source or signatures in a read-only editor tab.
- Frame window/taskbar icons and a native Windows executable icon.

### Language support
- Notify active servers of saved files and external project changes, batching filesystem events and skipping generated/dependency folders.
- Java project dependency refresh on Maven/Gradle descriptor changes and a new manual **Refresh Maven / Gradle dependencies** command.
- Enabled npm-backed extensions can prepare missing servers and check for compatible patch updates in versioned Frame-owned directories. Existing global tools and bundled JDT LS remain separate.
- Configurable automatic installation and updates; separate package and executable validation before switching versions.
- Real Maven and Gradle dependency reindexing, managed Python/PHP/HTML/CSS completion, version-switch and license checks are now release pipeline tests.

- New Force Refresh Dependencies repair action for Maven and Gradle, and Clean Workspace & Reindex for Frame-owned project indexes.

### Formatting and extensions

- Built-in XML, YAML and JSON formatters; custom formatter registration API and separate Python Formatting extension using locally installed Ruff.
- Format Document With lets users select a contributed formatter.

### Distribution and licensing
- Add the Frame Editor License for original application materials: use and unmodified redistribution permitted, modified redistribution requires written permission.
- Include the license in the editor and extension JARs and native Windows, Linux and macOS packages and enforce its presence in release validation; third-party notices remain separate.
