# Frame Editor

[![Latest release](https://img.shields.io/github/v/release/frame-dev/Frame-Editor?display_name=tag)](https://github.com/frame-dev/Frame-Editor/releases/latest)

**[Download the latest stable release](https://github.com/frame-dev/Frame-Editor/releases/latest)** · [All releases](https://github.com/frame-dev/Frame-Editor/releases)

## Latest stable release: 1.0.6 (Build 53)

Published on January 2, 2027. Download the native package for your platform; it includes a Java runtime, compiler and debugger. No separate Java installation is needed to start a native bundle. Language-specific external SDKs may still be required.

| Platform | Download | Start |
| --- | --- | --- |
| Windows x64 | [ZIP](https://github.com/frame-dev/Frame-Editor/releases/download/v1.0.6-build.53/FrameEditor-Windows-x64.zip) | Extract and launch `FrameEditor.exe`. |
| macOS ARM64 | [ZIP](https://github.com/frame-dev/Frame-Editor/releases/download/v1.0.6-build.53/FrameEditor-macOS-arm64.zip) | Extract and open `Frame Editor.app`. Signed, not Apple-notarized. |
| Linux x64 | [TAR.GZ](https://github.com/frame-dev/Frame-Editor/releases/download/v1.0.6-build.53/FrameEditor-Linux-x86_64.tar.gz) / [ZIP](https://github.com/frame-dev/Frame-Editor/releases/download/v1.0.6-build.53/FrameEditor-Linux-x86_64.zip) | Extract and run `FrameEditor/bin/FrameEditor`. |
| Optional extensions | [All 20 official extensions](https://github.com/frame-dev/Frame-Editor/releases/download/v1.0.6-build.53/FrameEditor-Language-Extensions.zip) | Use the Extension Browser, or install individual JARs manually. |

[Release notes and individual assets](https://github.com/frame-dev/Frame-Editor/releases/tag/v1.0.6-build.53) · [SHA-256 checksums](https://github.com/frame-dev/Frame-Editor/releases/download/v1.0.6-build.53/SHA256SUMS.txt) · [Extension compatibility index](https://github.com/frame-dev/Frame-Editor/releases/download/v1.0.6-build.53/FrameEditor-Extensions.json)

## Build from source

Build with JDK 25 and Maven, then open the app or pass one or more file paths.

```sh
mvn clean package
java -jar target/FrameEditor.jar
java -jar target/FrameEditor.jar README.md pom.xml
```

In IntelliJ, run `ch.framedev.Main`. The Swing integration test runs when a graphical display is available.

## Editor preview

Frame Editor **1.0.5 (Build 31)**. These screenshots show the actual Windows workbench with a fictional Java/Maven project, using the bundled Shades of Purple and Light themes. The latest stable release is linked above.

**Modern workbench — dark theme**

![Frame Editor workbench with Java source, project explorer, stacked Structure panel and project search](docs/screenshots/editor-workbench-dark.png)

**Live Markdown preview — light theme**

![Frame Editor workbench showing Markdown source and its rendered preview side by side, including code, a table and task list](docs/screenshots/editor-markdown-light.png)

### New in 1.0.6

- More responsive indexing, managed language-server recovery, precise validation, and safer project workflows.
- Improved JDT LS Java completion, diagnostics, Quick Fixes, organize imports on save or explicit paste, and configured Maven/Gradle annotation processing. Real dependency reloading and legacy settings migration verified on Windows, macOS and Arch Hyprland.
- Visible language-tool download progress, compact RubyGems paths on Windows, Swift SDK provisioning and native C#/Swift project discovery.
- Improved multi-line Codex suggestions, live preview recovery, portable profile import/export and rollback, theme contrast, keyboard accessibility, and reachable Extension Manager controls in narrow windows.
- Native release validation: [Build 53](https://github.com/frame-dev/Frame-Editor/actions/runs/53281948382) passed on Windows, macOS and Ubuntu: 1,580 Maven cases, 1,540 passed, 40 conditional skips, zero failures/errors. All native package checks passed; the 26 published payload digests match the checksum manifest (27 assets including the manifest).

See the [1.0.6 roadmap](roadmaps/ROADMAP-1.0.6.md), [release notes](https://github.com/frame-dev/Frame-Editor/releases/tag/v1.0.6-build.53), and [version roadmap overview](roadmaps/README.md). Performance remains workload-dependent; previous screenshots above are retained as labeled release history.
### New in 1.0.5

- Modern theme-aware tool windows, menus, settings and editor controls; both sides support independent stacked groups and ordinary tabs, with remembered placement and group dimensions.
- Dockable project-wide find and replace, including unsaved named files, result navigation and an explicit before/after replacement review.
- Contextual Code, Preview and Side by side controls for Markdown and HTML; CommonMark/GFM tables, fenced code, task lists and footnotes. An explicit Run website action enables the embedded browser for local HTML, CSS and JavaScript, with persistent page state across HTML/CSS/JS/TS editor tabs, local link navigation and updates on relevant source edits. TypeScript must be transpiled to JavaScript to run. See [live preview documentation](docs/MARKDOWN-PREVIEW.md).
- Bundled, offline Java Properties language server for key completion, outline symbols and diagnostics. See the [language-server provisioning matrix](docs/LANGUAGE-SERVER-PROVISIONING.md).
- Explicit Maven and Gradle project reload from the selected build file, reindexing dependencies for language-server completion without discarding unsaved editor buffers.
- Install & Enable official language extensions with one explicit review; all supported managed language servers for the selected extension are prepared in the background, even without an open document. Local cached servers remain usable offline; external SDK prerequisites and setup failures are shown.
- Updated official extension workspaces, including local assistant history, theme-aware chat panels and optional inline suggestion workflows.

- Expanded Git review, hunk staging/unstaging, diff navigation, history and branch workflows; richer Quick Open, Command Palette, Problems and workspace navigation.
- Improved Run, Debug and Test Explorer, including actual Maven/Gradle test results, stale/cancelled-run safeguards and profile-aware configuration.
- Improved Codex 1.4.0 and Copilot 1.3.0 chat, local history, context/model selection and explicit reviewed edits; updated C# 1.2.1 and public API v1 compatibility.
- Measured platform-specific startup optimizations, resource lifecycle and recovery; preserved existing workflows and safe search/replace behavior.

### 1.0.5 release validation

[Build 31](https://github.com/frame-dev/Frame-Editor/actions/runs/53083458297) completed all Windows, macOS and Ubuntu release jobs successfully. The Maven summaries report 1,349 test cases across the native matrix, reusable unit phase, extension modules and example projects: 1,311 passed, 38 conditional skips, zero failures or errors. Additional managed LSP, native package and checksum checks passed. All 27 release assets are published; the 26 payload digests match the checksum manifest itself.

Local verification additionally covered EndeavourOS, actual Maven and Gradle dependency reload, browser rendering, official extension lifecycle and the 13 bundled themes. Windows C# 1.2.1 uses a verified compatible NetCoreDbg for .NET 10 and 11; native macOS LLDB/NetCoreDbg limitations remain documented. Performance results are workload-dependent rather than a universal speedup. Automated tests do not exercise personal authenticated AI inference. See the completed [1.0.5 roadmap](roadmaps/ROADMAP-1.0.5.md) for details.

## What's new in 1.0.4

- Modern Frame splash screen with actual startup progress, a more responsive Structure panel, and non-blocking interactive file opening.
- Improved project/session recovery, language-server request cancellation, extension profile consistency and runner subprocess cleanup.
- Redesigned Codex chat, approval and review dialogs, account-provided model selection and independent Ctrl+mouse-wheel chat text zoom. Confirmations and staged file review remain explicit.
- Fix the Windows managed Codex runtime launch path and the official LemMinX download URL, retaining full checksum verification.
- Verified on Windows, macOS and Ubuntu; comparative performance results are documented in the [1.0.4 roadmap](roadmaps/ROADMAP-1.0.4.md). Structure responsiveness improves substantially; other measured timings are mixed.

See the [1.0.4 Build 27 release](https://github.com/frame-dev/Frame-Editor/releases/tag/v1.0.4-build.27) and [changelog](CHANGELOG.md).

## What's new in 1.0.3

- Browse, install, enable and uninstall verified official extensions from the integrated Extension Browser. Manage custom JARs and extension profiles separately.
- Use language-server completion with symbol kinds, signatures and parameter/return types when available. JSON, YAML and XML have managed language-server support, including schema diagnostics and Maven POM completion.
- Format JSON, YAML and XML directly in the editor. Click the Spaces indicator in the status bar to choose 1–4 spaces; YAML and XML default to two.
- Open Codex or GitHub Copilot from Extension Actions. Review proposed changes across multiple files, apply only selected files and refresh clean open tabs automatically. Codex Edit uses an isolated workspace; supported additional access requires explicit, one-time approval.
- View plain-text, Markdown and safe HTML notifications as individual cards in the right-hand Notification Center. New notifications appear at the bottom right when the center is not visible. Use Settings to scale the entire interface from 50% to 200% (restart required).
- Develop custom extensions with dockable panels, consoles, workbench actions, workspace events, typed settings, formatters, project runners and rich notifications. See the complete [English handbook](docs/EXTENSION-CAPABILITIES-EN.md) or [German handbook](docs/EXTENSION-CAPABILITIES-DE.md).

See the [changelog](CHANGELOG.md) for the complete version history.

## Updates and extension versions

Frame checks the latest stable GitHub release on startup. Use **Help > Check for Updates** (also in the Command Palette or Settings > Updates) to download the native package manually, or enable installation on restart for supported writable portable installations. Downloads are SHA-256 verified before automatic installation; one previous working image is retained for rollback. Source checkouts and protected system installations are not overwritten. **Help > What's New** reopens the changelog shown once after installing a new build.

Official optional extensions are downloadable separately from the release assets. Already installed official JARs can be updated or rolled back to a compatible indexed release after explicit review; background checks only notify. Uninstalled extensions are never silently installed. A custom extension is manually installed or updated, with its own stable identity and compatible Frame/API version range. See [Extension API](docs/EXTENSION-API.md), [Runner API](docs/RUNNER-API.md), the [Hello example](examples/hello-extension/README.md) and the [custom Lua runner](examples/runner-extension/README.md).

The optional Codex and GitHub Copilot extensions expose right-side chat panels and separate edit mode with review. Sign in using the provider's official account flow; no API key is entered into Frame. AI usage depends on provider account eligibility and limits. See each [Codex](extensions/codex/README.md) and [Copilot](extensions/copilot/README.md) module for setup, privacy boundaries and current limitations.

## Java projects

Open **File → New Java project**. Choose a parent directory, a new folder name and a base package. Maven and Gradle templates also let you set the group ID, artifact ID, version and Java release (17, 21 or 25). Frame opens the project and its starter class.

| Template | Build and run |
| --- | --- |
| Maven application | Install Maven and run `mvn package`. Launch the starter with `java -jar target/<artifactId>-<version>.jar`. |
| Maven library | Run `mvn package` to create a library in `target/`. |
| Gradle application | Use `./gradlew build run`. The wrapper downloads and verifies Gradle 9.2.1 on first use. |
| Gradle library | Use `./gradlew build` to create a library in `build/libs/`. |
| Java without a build tool | Open `Main.java` and use Run. |

Use **Project → Maven / Gradle tasks** to run goals from the editor. **Project → Gradle tasks** also provides a panel for common tasks and custom commands. Both use the project root and show output in the integrated terminal.

**Project → Add JARs from folder** lists JARs directly inside a selected folder and copies your selection into `libs/`. Existing files are preserved. Keep the application and library artifact names distinct to avoid collisions in Gradle distributions. Generated Gradle projects include these JARs automatically. For other builds, review and save any proposed build file changes. Maven system-scope entries are local and do not bundle dependencies into the application JAR. Use repository dependencies for published libraries. Single-file Java Run and Debug include local JARs and existing build output.

## Linux and macOS

For the Linux portable archive, extract the whole folder and run `./bin/FrameEditor`. To get the branded application icon in your Linux application menu, run `./install-desktop-entry` from the extracted directory. For a clickable branded launcher beside the executable in the file manager, run `./install-desktop-entry --here`. These commands do not require sudo, never replace an existing launcher, and use the bundled PNG. Choose a normal extraction directory without unusual shell/desktop-entry control characters; spaces are supported. Some desktop environments require explicitly trusting the generated `.desktop` file before displaying its icon or opening it. A bare ELF executable or downloaded ZIP/tarball may still show a generic system icon; executable thumbnails are controlled by the file manager, not Frame Editor. Debian packages use jpackage's installed menu shortcut instead.

Run `scripts/frame README.md` from a checkout with JDK 25 and Maven. It builds the editor if the JAR is missing. On macOS use Command for common shortcuts, Command+Shift+Z for redo and Command+click for definitions. Completion uses Control+Space. Control+wheel zooms the editor or explorer. Command+wheel also works on macOS.

Build on the target platform with `scripts/package-desktop`. The output in `target/desktop/` includes a Java runtime in a Linux tarball or a macOS app ZIP. Add `--installer` for a Debian package (requires fakeroot and Debian packaging tools) or unsigned macOS DMG. Maven or other build tools may require an installed runtime; trusted enabled language extensions prepare supported language servers automatically.

## Workspace

Use **Ctrl+N** for a new tab, **Ctrl+O** for a file, and **Ctrl+Shift+O** for a folder. Double-click files in the explorer. **Ctrl+B** toggles the explorer, **Alt+Z** toggles wrapping, and **Ctrl+F** opens find and replace. Save with **Ctrl+S** or use **Ctrl+Shift+S** to choose a new path.

Files use UTF-8. Saving preserves an existing UTF-8 BOM and uses a single line-ending style per file. Use this editor for text files only.

## IDE shortcuts

| Task | Shortcut |
| --- | --- |
| Search files and actions | Double Shift or Ctrl+P |
| Command palette | Ctrl+Shift+P |
| Find text across the project | Ctrl+Shift+F |
| File structure | Ctrl+F12 |
| Go to line | Ctrl+G |
| Back or forward | Alt+Left or Alt+Right |
| Go to definition | F12 or Ctrl+click |
| Find usages | Alt+F7 |
| Rename a symbol | Shift+F6 in the editor |
| Quick fixes | Alt+Enter |
| Problems | Ctrl+Shift+M |
| Format document | Ctrl+Alt+L |
| Duplicate line or selection | Ctrl+D |
| Markdown or HTML preview | Ctrl+Alt+V |

Click the tool buttons on the left or use the menus. Small windows group extra menus under **More** and collapse the toolbar into **Tools**. In the results panel, double-click a row or press Enter to jump to it. In Frame Editor 1.0.5, Find and replace in project opens as a dockable tool alongside Explorer by default; its results and filters remain available when moved. Review selected replacements before explicitly applying them to editor tabs. Project search includes unsaved edits to named files. It skips common build and dependency directories and files over 4 MB, and shows up to 1,000 results. File structure uses declaration patterns and Markdown headings.

**Window** splits the tabs into two groups. Drag tabs to reorder them or move them between groups. Splitting a single tab creates a blank second tab. Choose **Merge editor groups** to return to one group. Alt+click adds typing cursors. Type, use Backspace or Delete, and press Esc to clear them. Use **Settings → Display** for the minimap, breadcrumbs, colored brackets and indentation guides. **Window → File icons** maps an extension to an icon in `icons.yml`. Preview renders a sanitized HTML subset without scripts or external resources.

**Settings → Workspace** controls tab restoration and recovery. Frame snapshots unsaved text locally in `~/.framedev/editor/session.json` every five seconds. It restores the folder, open tabs, split direction and caret positions. A changed or missing file can be recovered into an untitled tab. Only the first running window holds the recovery lock. Recovery files and saved run environments can contain sensitive plaintext.

## Formatting

Choose **Code → Format document**. The formatter uses the live buffer. Review the result, undo with Ctrl+Z or save with Ctrl+S. If you edit the file before formatting completes, Frame discards the stale result.

The packaged JAR contains google-java-format with four-space AOSP indentation. Other formatters are local installations. To install the same optional tools on a new machine with Node, npm and pip, run the following commands.

```sh
npm install --prefix "$HOME/.framedev/tools" --ignore-scripts prettier@3.6.2 @prettier/plugin-xml@3.4.2
pip install --target "$HOME/.framedev/tools/python" ruff==0.17.8
pip install --target "$HOME/.framedev/tools/taplo" taplo==0.9.3
```

Prettier handles JavaScript, TypeScript, JSON, HTML, XML, CSS, Markdown and YAML. Ruff handles Python and Taplo handles TOML. When no dedicated formatter is available, Frame uses built-in JSON formatting or requests formatting from the configured language server.

## Code completion

Press **Ctrl+Space** or choose **Edit → Code completion**. Suggestions also appear after two letters or a member access dot. Use the arrow keys and **Enter** or **Tab** to insert a suggestion, or **Esc** to dismiss it. In Java, try `sout` for a print statement or `psvm` for a main method. Undo restores the typed prefix in one step.

**Settings → Editor** lets you switch automatic suggestions and language servers on or off independently. The editor uses the selected syntax, words near the caret, custom language keywords and the entries in `completions.yml`. A snippet can span lines and use `|` to mark the caret position.

For saved files up to one million characters, Frame can also ask a local language server for project-aware suggestions. It starts the configured stdio command on demand, using the explorer root when it contains the file and the file’s directory otherwise. Servers receive the current buffer, including unsaved edits. Enable servers only for projects and executables you trust. Local suggestions remain available while a server starts or if it is missing.

- `servers.yml` maps language IDs to argument lists. For example, `python: [pyright-langserver, --stdio]`. Use an executable on PATH or its full path. Frame also checks `~/.framedev/tools/node_modules/.bin` and `~/.framedev/tools/jdtls/bin/jdtls`.
- The language servers are separate installations from the JAR. For Java, extract Eclipse JDT LS into `~/.framedev/tools/jdtls`. For Python, JavaScript and TypeScript, with Node and npm installed, run `npm install --prefix "$HOME/.framedev/tools" pyright typescript@5.9.3 typescript-language-server`. Reload with **Ctrl+Shift+R**.
- **Code → Language server manager** edits commands and can install supported servers into the Frame tools directory. Java installation uses curl and tar. Node-based servers require npm for installation.
- Live diagnostics, navigation, references, renames, import edits and fixes depend on the server. **Rename Symbol** (Shift+F6) previews project-wide edits before applying them. Frame supports safe, non-overwriting source-file renames returned by the language server and rejects out-of-project or stale changes. **Find All References** groups searchable results by file, with source snippets and navigation. Frame does not execute arbitrary server commands or apply server snippets.

## Run a file

Use the green **Run** button, **File → Run** or **Ctrl+F5**. Frame saves the active file first and asks for a filename for untitled tabs. Each run starts in the file’s directory in a new interactive terminal tab. The tab keeps the output and exit code until closed. Run only code you trust.

The default commands support Java source files, Python, JavaScript, Node-compatible TypeScript, shell scripts, Go, Kotlin scripts, Ruby, Perl, PHP, Lua, Dart, R and PowerShell. Each requires its runtime. Java uses the JDK running Frame. For a Java source inside Maven or Gradle, Run builds the project and launches the selected main class with the resolved runtime classpath. Run on a recognized JUnit test source invokes the corresponding build-tool test target. Other sources keep their single-file runners.

Edit `runners.yml` to set a command per extension, such as `py: [python3, -u]` or `go: [go, run]`. Frame passes the absolute file path as the final argument directly to the program. No shell quoting is required. The Run button is disabled for saved extensions without a command.

## Project tools

- **Project → Run configurations** stores named commands per project. Put each argument on its own line. Use `{project}` and `{file}` in arguments and enter environment variables as `NAME=value`.
- **Project → Maven / Gradle tasks** runs goals in the project folder, preferring a local wrapper. Only run builds for trusted projects.
- **Project → Refresh Maven / Gradle dependencies** resolves dependencies with the project wrapper (Maven -U dependency:resolve or Gradle --refresh-dependencies dependencies) and requests a Java workspace refresh after a successful build. Saving files notifies active language servers, including updated build and package manifests. On Linux the completion overlay stays inside the editor, with keyboard selection and a bottom-right resize grip.
- **Project → Git changes** shows branch status, staged and unstaged colored diffs, and the last 100 commits. Select a conflicted file to compare Base/Ours/Theirs and edit the resolution. Saving a resolution never stages or commits it automatically. Stage selected changes or commit the reviewed staged index explicitly.
- **Ctrl+F8** toggles a line breakpoint. **Shift+F9** compiles the active Java source with debug information in a temporary directory and launches it through JDI, using existing workspace source roots and local JAR/build output. Use **F8** to step over, **F7** to step into, **Shift+F8** to step out, **F9** to resume and **Ctrl+F2** to stop. The Debug panel shows output, navigable Call Stack, locals, arguments and inspectable object/array values. Breakpoints work across project source files and survive tab closure during the session. For Maven/Gradle main classes Debug uses the same resolved build output and runtime dependencies as Run; standalone Java keeps its direct compilation path. Click the gutter beside line numbers to toggle breakpoints. Debug requires a runnable main class; use Test Explorer for ordinary JUnit execution.

### Tool panels and notifications

Use the Run button and its dropdown for Run Project, saved Run Configurations, Debug and Stop. Drag a tool tab toward the left, right or bottom drop zone, or use its Dock menu. In Frame Editor 1.0.5, Dock left/right places a tool in the usual tab group; Stack left/right creates a separate resizable group or adds the tool as a tab in an existing stacked group. Explorer remains in its configured primary sidebar, and ordinary tool tabs remain available on both sides. Frame remembers tool placement, stacked group order, tab order and resized dimensions; collapse a sidebar without discarding its tools. It also stores normal window size/position, maximized state and independent editor/explorer zoom, and clamps restored bounds to an available monitor.

Notifications appear at the bottom right without interrupting typing unless the Notification Center is visible. Open the status bar Notifications button to review the right-docked card history, dismiss individual notifications or clear all. Missing language-server support offers an action to install or enable the appropriate trusted extension/server; unexpected process exits fail pending requests and automatically retry up to three times. An intentionally stopped server is not restarted.

### Test Explorer and commands

Open **Project → Test Explorer** or the flask icon in the activity bar. Discover tests in a trusted Maven/Gradle or Python project, select a class or test method, run selections or all discovered tests, and inspect output and per-test status. Python uses pytest in the project virtual environment when present, or the configured system Python; install pytest in that environment first. Reports are matched to the current run; missing reports are not reported as passing.

Press **Ctrl+Shift+P** to open the Command Palette (Command+Shift+P on macOS). Search registered editor or enabled extension commands by name, category, shortcut, multiple words or acronym. Use Up/Down and Enter; Escape closes the palette. Recent actions appear first for an empty search.

## Explorer actions

Right-click a file, folder or empty space in the explorer. **Shift+F10** opens the same menu for the selected item. Use **New** to create a file, directory or Java class. Java defaults to four spaces per indent, including the generated class body. Configure Java and generic editor indentation independently in Settings. Dedicated formatters and new-file templates may use their own formatting rules.

- **Cut**, **Copy** and **Paste** work on one file or folder at a time. **Ctrl+D** duplicates the saved version. Existing destinations are never overwritten.
- **Copy Path** copies the absolute path, project-relative path or name. **Ctrl+Shift+C** copies the absolute path.
- **Shift+F6** or **F2** renames the selected item. Renaming and moving update open tabs, including files inside moved folders. This changes filesystem names only and does not refactor source references.
- **Delete** asks for confirmation and uses Trash when supported. On systems without Trash, permanent deletion is limited to files and empty directories. Unsaved edits stay open in untitled tabs.
- **F5** refreshes the tree. Use **Show in File Manager** to browse the containing directory.

## Zoom and settings

Use **Ctrl + mouse wheel** over the file explorer to resize filenames, icons and rows together. The explorer, editor and individual terminal tabs zoom independently. All editor tabs share one zoom level. **Ctrl+0** resets the focused area. These individual zoom levels last for the session. For the entire interface, select an interface scale in Settings (50%–200%, default 100%) and restart Frame.

Open **File → Settings** with **Ctrl+,** or the gear icon. Search settings and switch between categorized panels. Customize editor preferences, appearance, terminal, language-server commands, runners, executable paths, snippets, syntax, themes, file icons, and built-in command shortcuts. The Workbench page supports creating/reordering menu groups and adding/removing/reordering toolbar and activity-bar actions. Select a shortcut field and press a new combination, or Backspace to clear it. **Save changes** validates the draft before applying it; advanced YAML edits retain their text and comments. Extension commands remain available in the Command Palette; their global shortcut/menu assignments are not persisted in this version. Use **Extensions & Profiles** to manage extension enablement.

## Integrated terminal

- Right-click a folder in the explorer and choose **Open in Terminal**. On a file, this opens its parent folder.
- Use **View → Toggle terminal** or **Ctrl + backtick** to show or hide the bottom panel. Hiding the panel keeps the shells running.
- Drag the divider to resize the panel. Use **+** for another tab and **×** or the shell's `exit` command to end a session. Closing Frame Editor closes its terminals.
- **Settings → Terminal** controls the terminal font size, shell executable and starting directory for new tabs. The default is the explorer root. You can choose the active file’s folder instead. An explicit right-click always uses the selected directory. Enter the full path to the shell executable without arguments or leave it blank for the system shell.

## Customize

Open **View → Show configuration folder** to browse `~/.framedev/editor/`. Edit a file, save it and press **Ctrl+Shift+R**. Invalid settings leave the current session intact. At startup the app tries `last-good.yml` and then bundled defaults. Missing bundled files are recreated on reload.

- `settings.yml` sets the initial theme, window size, tab size, wrapping, line numbers and folding. Folding depends on the language.
- `layout.yml` controls explorer position and width, visibility, menus and toolbar order. Use the action IDs in the bundled menus. An empty toolbar list hides its controls.
- `keybindings.yml` maps action IDs to Swing keystrokes such as `ctrl shift S`.
- `themes/*.yml` defines palettes, fonts and component settings. Quote hex colors. **Ctrl+Alt+T** opens live editing. Duplicate a preset, change its name and press Apply to save. Reset restores the selected saved theme. Import previews a file before applying it.
- `languages/*.yml` defines custom syntax. Copy `example.yml` and choose distinct lowercase extensions without dots. Custom extensions override the bundled syntax library. The wildcard in `generic.yml` handles unknown text types.

## Themes and highlighting

Choose a palette in **File → Settings → Editor** or open **View → Themes** for a live preview. The dark presets are Abyss, Aurora, Cobalt, Dark, Ember, Midnight, Nord and Orchid. Glacier, Light, Parchment and Rosewater use light backgrounds. New presets are installed at startup without overwriting saved files.

The **Syntax** tab lets you edit keyword, string, comment, function, number, type, constant, property, annotation, operator, punctuation, tag and error colors. Older themes keep their colors and receive defaults for missing categories. Markdown also uses text styling for headings, emphasis and links.

Code highlighting uses lexical rules. For example, calls are recognized by a following parenthesis and type names by capitalization. Some identifiers can be ambiguous without compiler information.

### XML and Gradle highlighting

XML files (including Maven `pom.xml`, XSD, SVG, FXML and IntelliJ `.iml`) use the stateful XML lexer: tag names, attributes, values, comments, CDATA and entities follow your active theme. Maven-style property references such as `${project.version}` receive a distinct property color, including inside attribute values. XML folding remains available.

Gradle Groovy (`build.gradle`, `settings.gradle`, or any `*.gradle`) and Gradle Kotlin DSL (`*.gradle.kts`) use their respective language lexers with extra coloring for Gradle blocks (e.g. `plugins`, `dependencies`), properties, repository functions and dependency configurations. Ordinary `.groovy` and `.kts` files keep their normal syntax. `gradle.properties` and wrapper properties use properties-file highlighting. No language server or extension is needed for syntax coloring.

### Linux keyboard shortcuts

Ctrl+Space invokes completion on Linux, macOS and Windows. Some Linux desktop environments and input methods intercept Ctrl+Space globally before an application receives it. Frame also supports **Ctrl+Shift+Space** in the Linux editor when the completion shortcut is assigned and that alternative is not already assigned to another action. Alternatively use Code > Code completion or change the shortcut in Settings > Shortcuts. Frame does not change desktop or input-method settings.

## Custom syntax

For example, save this as `languages/tasks.yml`.

```yaml
name: Tasks
extensions: [tasks, todo]
keywords: [TODO, DONE, BLOCKED]
comments:
  line: '#'
strings: ['"', "'"]
rules:
  number: '\b\d+\b'
  annotation: '@\w+'
  key: '[\w-]+(?=:)'
```

Custom rules can use the syntax color names above. Use `key` or `attribute` for properties, `boolean` for constants and `section` for keywords. Rules use Java regular expressions and match one line at a time. Comments and strings take priority, followed by rules in file order, then keywords. Use simple expressions from trusted sources since they run during editing. The generic fallback recognizes common constructs and cannot infer every language grammar. Use **View → Choose syntax** to override detection for a tab. Select Automatic to return to extension detection.

## Build & Run Project

Use **Project → Build & Run Project** (Ctrl+Shift+F5). Maven runs `package exec:java` with the chosen main class and stops on build failure; Gradle runs `build run` for applications. For libraries and custom tasks choose Maven / Gradle tasks. Project wrappers (.cmd/.bat on Windows, shell scripts on Linux/macOS) take priority; system tools are resolved through PATH, MAVEN_HOME, M2_HOME, GRADLE_HOME and SDKMAN. Java and other language completions work through the configured, separately installed language servers. Choose **Shades of Purple** via Themes. Saves stage a complete file before replacing the original; external changes prompt a confirmation.

## Python environments

Install and enable the optional Python language extension. In **Language Extensions**, select Python and choose a project interpreter, **Install Python** (a verified portable runtime in Frame tools), or **Create Virtual Environment** (a new project-local environment with pip). Existing environments are never overwritten. Pyright and Python Run use the selected interpreter; confirm installation of existing project requirements after creating the environment. Quick Fix on a missing import can install a matching pinned requirement or all requirements, or let you explicitly choose the package and record it in requirements.txt. **Check updates** in Extensions updates installed official extensions without reinstalling optional extensions or replacing custom JARs.

## Extensions

### Official extensions

Frame currently has **20 official optional extensions**: 17 language-server adapters, one dedicated formatter and two AI assistants. Open **View > Extensions > Browse official extensions**, select the compatible release, install its verified JAR, then explicitly enable it in your active profile. The extension IDs below are the stable identifiers used by the official catalog and updater.

Java (Eclipse JDT LS), JSON, YAML and XML are core language integrations, not additional extension downloads. Basic syntax highlighting is built into the editor and does not require an LSP extension. Optional language-server adapters add project-aware completion, diagnostics, navigation, references, hover information and code actions where their respective server supports them. Core **Run** commands and syntax support are separate from a dedicated extension-provided project runner; installing an LSP does not necessarily install a compiler, debugger or all project dependencies.

#### Languages and project tools (17)

| Official extension | What it adds | Managed server / project requirements |
| --- | --- | --- |
| [Python](extensions/python) (`frame-python-lsp`) | Pyright analysis, type-aware completion and imports; project interpreter/virtual environment integration; Python Build, Run and terminal Debug actions (pdb). | Frame-managed Pyright and compatible portable CPython setup where supported; project interpreter, packages and pytest remain project-specific. |
| [JavaScript & TypeScript](extensions/javascript-typescript) (`frame-javascript-typescript-lsp`) | TypeScript language server for JS and TS: symbol completion, diagnostics, imports and project navigation. | Managed Node/npm and TypeScript server; project npm dependencies and build/run configuration are separate. |
| [HTML & CSS](extensions/html-css) (`frame-html-css-lsp`) | HTML tags, attributes, CSS properties and values, document validation and other server-supported editing assistance. | Managed HTML/CSS language servers using local Node/npm. |
| [PHP](extensions/php) (`frame-php-lsp`) | Intelephense completion, symbols, imports, diagnostics and navigation for PHP projects. | Managed npm server; PHP runtime, Composer dependencies and any premium Intelephense license are separate. |
| [Shell](extensions/shell) (`frame-shell-lsp`) | Bash language server for shell scripts, including command/variable completion and diagnostics. | Managed npm server; executing scripts requires a compatible shell and optional external analysis tools. |
| [C & C++](extensions/cpp) (`frame-cpp-lsp`) | clangd completion, diagnostics and navigation; native standalone/CMake Build, Run and terminal Debug integration. | Managed clangd on supported architectures; compatible compiler, headers, CMake/compilation database and GDB or LLDB as appropriate. |
| [C#](extensions/csharp) (`frame-csharp-lsp`) | csharp-ls project analysis and code assistance; .NET project Build, Run and terminal Debug integration. | Compatible existing or managed .NET SDK and csharp-ls; debug uses NetCoreDbg where available, with supported managed assets. Target runtimes/frameworks may require separate setup. |
| [Go](extensions/go) (`frame-go-lsp`) | gopls completion, import-aware diagnostics, navigation and other server-supported analysis. | Frame can provision a local Go SDK and pinned gopls; project module dependencies and platform libraries still matter. |
| [Rust](extensions/rust) (`frame-rust-lsp`) | rust-analyzer completion, semantic diagnostics, navigation and Rust project analysis. | Verified server binary where available; rustc, Cargo and project target SDKs are separate requirements. |
| [Kotlin](extensions/kotlin) (`frame-kotlin-lsp`) | Kotlin language-server integration for Kotlin symbols, completion and navigation where supported by the server. | Managed JVM-based Kotlin server; compatible Gradle/Maven tools and project dependencies as needed. |
| [Dart](extensions/dart) (`frame-dart-lsp`) | Dart analysis server for completion, diagnostics and navigation. | Frame can provision a compatible local Dart SDK; Flutter and its project dependencies are separate. |
| [Swift](extensions/swift) (`frame-swift-lsp`) | SourceKit-LSP integration for Swift code assistance and project diagnostics. | Requires a compatible installed Swift SDK or, on macOS, Xcode developer tools containing SourceKit-LSP. Frame does not install or accept system SDK licenses automatically. |
| [Zig](extensions/zig) (`frame-zig-lsp`) | ZLS completion, symbol navigation and diagnostics. | Verified server binary where available; compatible Zig compiler and project dependencies for full analysis/builds. |
| [Lua](extensions/lua) (`frame-lua-lsp`) | Lua Language Server (LuaLS) for completion, annotations, diagnostics and navigation. | Managed native server where available; Lua runtime and rocks/modules are separate requirements for execution. |
| [Ruby](extensions/ruby) (`frame-ruby-lsp`) | Ruby LSP completion, navigation and diagnostics for Ruby projects. | Managed Ruby LSP gems; 1.0.5 adds a portable RubyInstaller fallback on Windows. Linux/macOS require a compatible installed Ruby and RubyGems; Bundler, native build requirements and project gems remain separate. |
| [Markdown](extensions/markdown) (`frame-markdown-lsp`) | Marksman document symbols, links, wiki-link completion, references and Markdown diagnostics. | Managed native Marksman where available; basic Markdown highlighting and preview are already in core. |
| [TOML](extensions/toml) (`frame-toml-lsp`) | Taplo LSP for TOML keys, values, validation, schema-aware suggestions and server-supported formatting. | Managed native Taplo where available; no extra project SDK required for basic TOML analysis. |

#### Formatter (1)

| Official extension | What it adds | Managed tools |
| --- | --- | --- |
| [Python Formatting](extensions/python-formatting) (`frame-python-formatting`) | Adds a dedicated Python formatting contribution to Frame's Format document actions using Ruff. Can be installed independently from the Python LSP adapter. | Frame-local Ruff provisioning; formatting operates on the current buffer, not arbitrary files. |

#### AI assistants (2)

| Official extension | What it adds | Account and permissions |
| --- | --- | --- |
| [Codex](extensions/codex/README.md) (`frame-codex`) | Right-docked AI chat through the official Codex CLI App Server, with selected project context, streamed answers, proposed multi-file changes and explicit review. The 1.0.5 adds local conversation history, model/effort options, expandable activity and consent-gated inline suggestions. | Official account sign-in; safe permissions by default. Broader supported per-turn access requires explicit confirmation. No persisted permission grant; account/service limits apply. Live inline preview was accepted manually; authenticated inference is not an automated release test. |
| [GitHub Copilot](extensions/copilot/README.md) (`frame-copilot`) | Right-docked chat through the official Copilot Java SDK and CLI, explicitly selected context and reviewable proposed file changes. The 1.0.5 adds local history, supported model/effort options and consent-gated inline insertion previews. | GitHub device/account sign-in; restricted tool-free SDK session and explicit edit review. Inline previews use chat inference, not the native Copilot IDE completion service; no Codex Full Access parity is claimed. Automated authenticated inline inference is not claimed; account eligibility and service limits apply. |

Managed downloads use the Frame tools directory, verified archives or pinned package versions, not global installs. Actual availability varies by OS, CPU architecture, installed system tools and the server's own capabilities. The [language-server provisioning matrix](docs/LANGUAGE-SERVER-PROVISIONING.md) records platform-specific assets and limitations; the [language extension developer guide](extensions/README.md) explains architecture and testing. Extension descriptions above reflect current source; see the [stable release](https://github.com/frame-dev/Frame-Editor/releases/latest) for what is distributed today.

### Extension profiles

Open **View → Extensions**. Create a profile with any name, either empty or copied from the active profile. Switch, rename, or delete profiles in the same dialog; at least one profile must remain. The installed JARs are shared, but each profile has its own enabled extensions and verified SHA-256 records. Switching only unloads or activates the necessary extensions, refreshing the language support in open documents. Existing enabled extensions migrate into the initial default profile. Uninstalling a JAR affects all profiles; disabling it affects only the active profile.

Use **View → Extensions** to install and explicitly enable trusted extension JARs. Plugins run with the same permissions as Frame (not sandboxed); enabled JARs are SHA-256 checked on launch. Plugins implement ch.framedev.extensions.FrameExtension, declare the implementation in META-INF/services/ch.framedev.extensions.FrameExtension, and use ExtensionContext to register palette commands, inspect the active text, edit the selection and open paths. A complete source example is in examples/hello-extension. This is Frame's own API, not VS Code extension compatibility.

Extensions can register validated themes through ExtensionContext.registerTheme(yaml); these are installed as normal Frame theme files and remain selectable even if the extension is disabled.

## Workbench controls

File > Close Project returns to the welcome screen after checking dirty buffers and active executions. Open File/Folder use native pickers on Windows and macOS, and Zenity/KDialog on Linux when installed; the themed Swing picker remains available as fallback. Stop selected Run reports confirmed exit or incomplete termination. Frame selects compatible installed JDKs for Gradle and the bundled formatter; optionally set FRAME_GRADLE_JAVA_HOME or FRAME_FORMAT_JAVA_HOME. For 1.0.7 managed Maven tasks, Java project preparation and Test Explorer, set FRAME_MAVEN_JAVA_HOME to an installed compatible JDK to override JAVA_HOME explicitly; without it the existing JAVA_HOME/editor-JDK choice remains. Test Explorer reports the selected vendor/version and gives an actionable hint for a native JVM abort, without retrying or reporting failed tests as passing. Optional language extensions must be explicitly installed and enabled; then Frame prepares their supported dependencies automatically.

## Project-aware completions

Ctrl+Space requests real LSP completions. Eclipse JDT LS is bundled for Java; YAML, JSON and XML are core language integrations, with managed language-server setup. Optional language servers such as Python, JavaScript, HTML/CSS and PHP are activated only through trusted extension JARs. Server packages are installed locally after confirmation. See [Language extension developer guide](extensions/README.md) for architecture, setup, API examples, tests, and distribution.

## Building from source and creating native desktop packages

A normal Maven package **only creates the Java JAR**. Native executables and bundled Java runtimes are built by the optional `desktop` profile in Maven's **verify** phase.

### 1. Java JAR only

```sh
mvn clean package
java -jar target/FrameEditor.jar
```

Output: `target/FrameEditor.jar`. This requires Java 25 (or a compatible later Java version) on the destination computer.

### 2. Native desktop package for the current operating system

Use a full JDK 25 with `jpackage`, then run:

```sh
mvn clean verify -Pdesktop
```

Alternatively, to also install the Maven artifact into your local Maven repository for extension development:

```sh
mvn clean install -Pdesktop
```

On Windows, native packaging runs directly from Java using JDK `jpackage` and ZIP support; it does not invoke PowerShell scripts or require changing the execution policy.

**Do not stop at `mvn clean package -Pdesktop`:** `package` finishes before the native `verify` step runs.

| Build host | Output under `target/desktop/` | How to launch |
| --- | --- | --- |
| Windows | Windows ZIP with `FrameEditor.exe` and bundled Java runtime | Extract the entire ZIP, double-click `FrameEditor.exe` |
| macOS | ZIP containing `Frame Editor.app` and bundled Java runtime | Extract and open the app |
| Linux | Runnable `.tar.gz` and ZIP with Java runtime | Extract and execute the included launcher |

**macOS signing:** the packager includes notices before the application is signed, checks the complete app signature, then extracts the ZIP and checks its signature and Java runtime again. The distributed packages are not signed with an Apple Developer ID certificate or notarized by Apple. A production distribution that opens without Gatekeeper developer warnings requires both. If macOS reports a damaged app, do not disable Gatekeeper; download the corrected package and report the exact warning if it persists.

Each native executable is generated on its own target OS and architecture. The Windows command does not cross-build macOS or Linux executables. An optional `FRAME_PACKAGE_RUNTIME` selects an alternative compatible Windows Java runtime. The bundled Eclipse JDT LS is included and verified; see [third-party notices](THIRD-PARTY-NOTICES.txt).

### 3. Build the optional extension JARs

After installing the main Maven artifact in the local repository:

```sh
mvn clean install
mvn -f extensions/pom.xml clean package
```

Each extension module produces a separate JAR in its own `target/` directory. This does not require the native desktop profile.

## Run configuration manager

Project > Run configurations manages named project-specific profiles in a resizable window. Create, duplicate, rename, delete and save profiles. Choose a Maven/Gradle build-and-run template, Java/Python/Node/PHP current-file template, npm start, or a custom command. Browse for the executable and working directory, enter arguments one per line, and configure environment variables independently. Check executable resolves the actual installed tool and validates the working directory without starting the configured application. The preview shows argument boundaries; Save & Run saves the profile, saves the active dirty document, and launches the owned terminal process. Profile environment values are stored locally as plain text; avoid storing secrets. The existing profile JSON format remains compatible.

## Tool discovery and environment

Frame resolves programs such as Git, Maven, Gradle, Node/npm, Python and PHP through the inherited PATH plus the current persisted Windows user/system PATH, known installation locations and tool home variables (JAVA_HOME, MAVEN_HOME, M2_HOME, GRADLE_HOME, GIT_HOME, NODE_HOME, PYTHON_HOME, PHP_HOME, GOROOT and CARGO_HOME). macOS and Linux also search common Homebrew, SDKMAN and user binary folders. Build wrappers retain priority for project tasks. The integrated terminal receives the merged environment. Restart Frame after editing tool-home variables; the persisted Windows PATH is refreshed periodically.

For a tool installed in a non-standard location, edit `~/.framedev/editor/executables.yml` (View > Show configuration folder). Specify only the tools that need an override, using absolute paths:

```yaml
git: 'C:/Program Files/Git/cmd/git.exe'
mvn: 'C:/apache-maven-3.10.1/bin/mvn.cmd'
npm: 'C:/Program Files/nodejs/npm.cmd'
```

On Linux/macOS use paths such as `/usr/bin/git` or `/opt/homebrew/bin/node`. `%USERPROFILE%` and `${HOME}` placeholders in paths expand from the inherited environment. The override is checked before ordinary PATH resolution, and invalid locations return a specific error. Frame does not modify Windows PATH or system environment variables; project execution configurations still override inherited variables for that run.

While browsing View > Show configuration folder, use Back to Project in the explorer header or View menu. Frame remembers the actual project directory separately, so Git, build tasks, run configurations and language-server project context remain associated with the project.

The Structure action toggles an outline beneath the project explorer. Drag the divider to resize it, or click its close button to return all sidebar space to the explorer. Problems, debugger output and other tool panes use the active theme, including when opened after a theme change.

For the complete public API, theme schema, lifecycle, command examples and LSP capabilities, see [Extension API v1](docs/EXTENSION-API.md).

## Extension documentation

- [Beginner-friendly step-by-step guide (Deutsch)](docs/EXTENSION-QUICKSTART.md)
- [Full API reference](docs/EXTENSION-API.md)
- [Versioned capability contract and API-1 compatibility policy (1.0.7 development)](docs/EXTENSION-CAPABILITY-CONTRACT.md)
- [Complete extension capabilities (English)](docs/EXTENSION-CAPABILITIES-EN.md)
- [Complete extension capabilities (Deutsch)](docs/EXTENSION-CAPABILITIES-DE.md)
- [Runner API](docs/RUNNER-API.md)
- [Ready-to-copy extension recipes](docs/EXTENSION-RECIPES.md)
- [Complete theme palette and verification guide](docs/THEME-REFERENCE.md)
- [Language extension developer guide](extensions/README.md)

## Project repair

In Frame Editor 1.0.5, save a Maven `pom.xml` or Gradle `build.gradle` / `build.gradle.kts` and choose **Reload Maven Project** or **Reload Gradle Project** from its context menu. Frame resolves the selected build's dependencies and requests reindexing; unsaved source buffers are preserved. Use this ordinary reload before force-refreshing a corrupt dependency cache.

Use **Project → Force Refresh Dependencies** when cached artifacts are corrupt. Maven purges the project dependency versions and re-resolves them; Gradle removes only resolved artifact files from its dependency cache and runs a second resolution. Both prompt before touching the shared dependency cache. **Project → Clean Workspace & Reindex** restarts active language servers and clears only Frame-owned Java/PHP indexes for the project without removing source files, editor buffers, settings, or extensions.

## Managed language servers

With language servers and automatic updates enabled, core integrations and enabled trusted extensions prepare missing managed servers in the background and check compatible updates. Frame can provision local Node/npm, native server binaries and supported toolchain SDKs without modifying system PATH. npm lifecycle scripts are disabled for managed npm server installation. Explicit executable overrides and external servers are preserved; unsupported platforms or missing system SDKs report a clear error. See the [language-server provisioning matrix](docs/LANGUAGE-SERVER-PROVISIONING.md) for automatic coverage and separate project/runtime prerequisites.

## Editor memory

The status bar displays Java heap usage in MiB (used / maximum); hover for the
committed heap. Click the indicator or open **Settings > Memory** to save a
custom maximum heap for the next startup. Automatic restores the JVM default.
The JVM cannot change its maximum heap while running. Frame validates the limit
against total system memory and launches its bundled Java with the saved
limit only when a custom setting is needed. The setting is local to Frame; it
does not change the OS environment, the signed app bundle, or memory limits for
language servers, builds and other external processes.

For command-line launches, an explicit `java -Xmx2g -jar FrameEditor.jar` takes
precedence. IDE/development launches of `ch.framedev.Main` use their own run
configuration; set `-Xmx` there. The executable JAR supports `--memory-info`
as a headless diagnostic of the actual maximum. With a custom limit, native
desktop packages use a child JVM (the default path remains the native launcher).
On macOS, this can change the Dock/LaunchServices process identity; the app
bundle is not modified. Set Automatic to return to the normal native launch.

## License

Frame Editor is distributed under the [Frame Editor License](LICENSE.txt). Use and unmodified redistribution are permitted; redistribution of modified versions requires prior written permission from FrameDev. Third-party components retain their own licenses (see [notices](THIRD-PARTY-NOTICES.txt)).
