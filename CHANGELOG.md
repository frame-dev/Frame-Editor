# Changelog

## Frame Editor 1.0.6 (Build 53)

Published January 2, 2027. [Release notes and downloads](https://github.com/frame-dev/Frame-Editor/releases/tag/v1.0.6-build.53). Windows, macOS and Ubuntu release jobs passed; 1,540 passed, 40 conditional skips, zero failures/errors; all 27 assets published and checksums verified.

### Quality and performance
- Add targeted development validation and measured, bounded test scheduling while retaining complete release coverage and conditional skips.
- Improve project indexing, editor responsiveness, outline reuse and idle resource behavior; document measured results and limitations.
- Remove unnecessary source and imports, preserving behavior and explicitly justified warning suppressions.

### Language tools and workbench
- Provision the official Windows Swift SDK on explicit Swift extension or language-server installation, with WinGet progress and actionable failures; resolve nested C# and Swift projects for semantic language support.
- Shorten isolated RubyGems installation paths on Windows to avoid legacy path-length failures; add runnable C# and Ruby acceptance projects.
- Show actual per-download progress and transferred/total size for official extension and language-tool downloads, with explicit verification, extraction and unknown-size package-manager phases.
- Improve managed language-server lifecycle, retry/recovery, Java semantic completion, Quick Fix and diagnostics; organize imports manually and optionally on save or paste.
- Discover installed Java project runtimes separately from the tooling runtime, with verified Java 8/27 endpoints and automatic explicitly configured Maven/Gradle annotation processing.
- Improve Codex multiline inline suggestions and theme-aware presentation. Add unified diagnostics, actionable recovery messages, and safer local preview handling.
- Add portable workbench profile export/import, preview, compatible opt-in extension preference transfer and guarded rollback without changing the active profile or unsaved files.

- Keep Extension Manager close/enable/disable controls reachable in narrow native windows, including Arch Hyprland; support Escape and window close.
- Preserve valid legacy organize-import preferences and safely default missing/invalid optional settings without breaking Save; verify repository-coordinate Maven/Gradle changes and real JDT completion across platforms.

### Accessibility and release
- Improve keyboard focus, accessible names, visible selection, compact controls, live theme contrast and application scaling; validate native GUI behavior on Windows, macOS and Arch Hyprland.
- Document screen-reader and physical mixed-DPI limitations; generate structured release notes and verified package checksums.

## Frame Editor 1.0.5 (Build 31)

Published January 1, 2027. [Release notes and downloads](https://github.com/frame-dev/Frame-Editor/releases/tag/v1.0.5-build.31). Windows, macOS and Ubuntu release jobs passed; all uploaded asset checksums verified.

### Editor and workbench
- Add project-wide text search/replace with reviewed matches, before/after previews and revision-checked safe application; keep unsaved documents and independent changes protected.
- Improve Quick Open, command discovery, workspace symbols, breadcrumbs, navigation history, grouped Problems filters and reviewed quick fixes.
- Extend Git diff/hunk navigation and review, Run/Debug/Test Explorer workflows, profile-specific settings/shortcuts, and extension-browser search, compatibility status and rollback.
- Add structured local snippets with tab stops, language-aware indentation and missing Help-menu action recovery. Preserve established shortcuts and user-configured layouts.
- Modernize menus, controls, settings, profile preferences and tool windows across the bundled light and dark themes. Support stacked, pinned groups alongside tab groups on either side, with persisted layout.
- Dock Find and Replace in Project alongside other tools. Add contextual Code, Preview and Side by side controls to Markdown and web documents; render CommonMark/GFM tables, fenced code, task lists and footnotes.
- Add an explicit embedded website session for HTML, linked CSS and JavaScript. Keep the existing preview open across HTML/CSS/JS/TS editor tabs, preserve page state, follow local links and reload only on relevant changes. Local execution requires consent; external resources are restricted. TypeScript requires transpilation.
- Add Reload Maven Project and Reload Gradle Project to build-file context menus. Refresh real JDT dependencies and preserve unsaved buffers.
- Defer unused hidden preview construction on Windows/macOS to reduce measured start time; Linux keeps eager preparation to avoid first-preview delay.

### Extensions and assistants
- Keep public extension API 1 compatible while adding optional syntax registration, selection/profile snapshots, custom configuration pages and revision-checked inline insertion previews, including consent-gated automatic typing callbacks, bounded stable-caret retries and Tab/Escape.
- Codex 1.4.0 and Copilot 1.3.0 require Frame 1.0.5. Add local conversation history, clearer model and context selection, improved Markdown/table/code rendering, review navigation and actual change summaries. Codex Full Access remains a deliberately confirmed per-turn option, not a default sandbox fallback.
- Codex automatic inline suggestions use bounded approved context, isolated read-only model turns, short typing debounce, quiet routine editor invalidation, supported low reasoning effort when available, and stale-result rejection. Provider response latency depends on the connected service.
- Add a bundled offline Java Properties server for completion, symbols and duplicate/escape diagnostics.
- Install & Enable official language extensions with one explicit trust review and background provisioning of every supported managed language descriptor. Existing verified packages are reused; failures are retryable and missing external SDK prerequisites are reported.
- C# 1.2.1 selects the verified Windows-specific NetCoreDbg 3.1.2 compatibility pin; real .NET 10 and 11 debugging verified. Preserve explicit executable overrides and the macOS/Linux pins; native macOS debugger limits remain documented.
- Linux portable packages include a branded Frame desktop entry/icon installer.

### Development verification
- Preserve published 1.0.4 Build 27; measured performance results and known native/account-dependent limitations are recorded in the 1.0.5 roadmap.

## Frame Editor 1.0.4 (Build 27)

### Performance and stability
- Read and decode interactively opened files off the Swing event thread using a bounded worker; reject stale project-switch/close results, duplicate opens and dirty-buffer replacement. Swing document materialization remains on the event thread.
- Honor explicit saved run-profile PATH overrides safely, and interrupt cooperative runner-event callbacks when disabled.
- Allow retrying cleanup of an irrevocably closed isolated assistant stage after a transient deletion failure; preserve original files and refuse replaced staging paths.
- Show a compact modern startup splash using the existing Frame brand and completed startup phases. No artificial loading delay or separate launcher process.
- Move large Structure symbol parsing and tree-model filtering off the Swing event thread; retain immediate small-file behavior and current LSP precedence. In a Windows 8,000-symbol synthetic probe, editor-thread population dropped from 39.32 ms to 0.44 ms and symbols-ready time from 41.11 ms to 14.72 ms. Filtering yields sooner to input, although the complete filtered result takes about 5 ms longer.
- Cancel obsolete language-server outline and completion-documentation requests when the document, selection, or visible panel changes. Ignore invalid or stale diagnostics while accepting current and unversioned diagnostics.
- Protect the newest unsaved drafts with independent emergency recovery snapshots when the normal session write fails; never overwrite externally modified recovery files.
- Track the explicitly selected project separately from the explorer's fallback directory, including across session restore and temporary configuration browsing. No-project extension actions receive no project root.
- Allow Stop during pending terminal launches, preserve ownership of surviving subprocesses for retry, and clean up exactly the staged runner plans instead of retaining every previous file path until JVM exit.
- Reject stale or competing extension profile writes rather than silently overwriting newer trust decisions.
- Add short isolated performance probes (editor construction, project readiness, actual edits, memory, CPU and profile disk size) and sanitized CI failure summaries. These measurements are recorded in the 1.0.4 roadmap; no unmeasured speedup is claimed.
- Add a validation-only mode for all desktop platforms, without uploading or publishing release artifacts.

- Add a compact, theme-aware Codex chat and consistent approval, scope and review dialogs. Preserve exact requested access, explicit Deny / Allow once and staged file selection; dismissal grants nothing.
- Add genuine editor preview screenshots of a synthetic Java project, Structure panel and local completion.

- Fix deeply nested Windows managed-runtime launch paths while retaining full checksum verification.
- Select available Codex models from the connected app-server; zoom chat text independently with Ctrl+wheel, Ctrl+plus/minus and Ctrl+0.

- Use the official Eclipse LemMinX 0.31.2 release download after the former repository began returning HTTP 403; identical pinned SHA-256 verification remains mandatory.

- Retry transient Windows session-file sharing failures without overriding externally modified files; preserve emergency recovery for lasting failures.
- Cross-platform benchmarks confirm a substantially more responsive Structure panel on all three platforms; other timings are mixed, particularly warm macOS startup and large-file editing. See the 1.0.4 roadmap for the measurements and limitations.

## Frame Editor 1.0.3 (Build 25)

### Extension discovery and workbench
- Add a verified official Extension Browser with searching, compatibility and installation status filters, separate Install / Enable in profile actions, and confirmed uninstall.
- Let trusted extensions contribute left/right/bottom tool panels and consoles with persisted dock preferences, floating/redocking, extension-local action groups and small themed icons, menu/toolbar/activity/context placements and non-conflicting optional shortcuts.
- Provide bounded extension-owned text consoles with progress, input, explicit process launch and Stop; release owned resources on disable/profile switching.
- Expose immutable workspace events including project/active tab changes and specific file open/save/close events, revision-checked document access, and typed string, boolean, integer and choice settings with validated persistent forms.

- Reveal Codex and GitHub Copilot chat panels in the right dock after explicit enable; add quick-access actions without automatic sign-in or model requests.
- Fix Codex tool-free chat turn requests by retaining the already verified thread settings rather than applying incompatible per-turn overrides. Keep healthy connections after ordinary rejected requests, show safe error categories, and report empty model answers.

- Use the official Codex MXC Windows sandbox for confined Edit sessions, verify the selected staged project root and permissions before every turn, and report readiness without requiring the legacy elevated sandbox setup.

- In Codex Edit, normal isolated project operations use the verified restricted sandbox; supported exact additional regular-file reads are confirmed by the user for the current turn, and official managed-host network requests require one-time approval. A separate high-risk, exact command approval can permit a one-time execution outside the sandbox, with explicit warning about immediate filesystem and network effects. Broad or persistent grants and ambiguous file-change approvals remain denied.
- Keep Codex and Copilot actions in the Extension Actions menu and left activity rail without duplicate top-toolbar buttons. Review multi-file proposals with a file selection list, before/after panes, explicit Apply selected and Discard, and keep proposals pending when the review window closes.

- Codex Edit initially selects all eligible project files, preserving explicit scope confirmation and secret exclusions. Explain omitted-file conflicts rather than overriding existing files. Render chat Markdown, code and diffs in a compact theme-aware transcript, show the model reported by the server and group setup into contextual controls.

- Add shared plain-text, Markdown and safe HTML notification content for core and custom extensions. Render local text and constrained CSS styles in both toast and history without executing markup or loading external resources.

- Render fenced code blocks as full-width, padded themed cards with reported language labels and colored diffs. Refresh open clean editor tabs immediately after accepted assistant changes, protecting dirty or independently modified buffers and synchronizing the language server.

- Dock the notification center on the right by default with a vertical, scrollable card history, per-notice removal, copy/action controls and Clear all. Transient toasts remain in the bottom-right corner.

- Make notification colors follow light/dark themes and keep startup/hidden-center toasts visible; suppress duplicates only when the Notification Center is actually visible. Search Everywhere recognizes two short Shift press/release taps without responding to held-key autorepeat.

- Add a persistent application interface zoom setting from 50% to 200%, including toolbar, docks, menus, fonts, completion, icons and notification/card metrics. Restart Frame to apply; 100% resets the default without changing OS display scaling.

- Render What's New release notes with the safe theme-aware Markdown view, including headings, lists and fenced code blocks, while preserving the once-per-release display and manual reopen.

- Discover installed Maven from the host PATH, distinguish sandbox-hidden tools from missing installations, and request an exact scoped directory read or one-time command approval when needed. Cancel a stuck Codex operation without blocking the editor, reject pending permission prompts, and clean the isolated stage only after owned process termination is confirmed.

### Language tooling and indentation
- Improve completion rows with themed symbol-kind badges and language-server-provided signatures, parameter types, return/detail text and full tooltips. Preserve original completion insertion and keyboard navigation.
- Fix JSON and YAML managed Node startup on Debian and schema completion matching for quoted values. Verify real separate LSPs, schema diagnostics and Ctrl+Space actions.
- Add built-in, checksum-verified Eclipse LemMinX XML language server, including Maven POM schema completion and validation, with no global install required.
- Show a clickable indentation selector in the editor status bar for one to four spaces; XML/YAML default to two, with persisted language preferences, matching tab updates and formatting.

### Project runners, formatting and samples
- Extend ProjectRunner with advisory project detection markers, user-selectable configuration templates, managed tool provisioning during launch, bounded lifecycle/output callbacks and source diagnostics. Keep the existing 1.0.2 functional runner contract compatible.
- Update official language runner descriptors, action contributions and formatter integrations. Preserve XML mixed content and JSON/YAML scalar semantics during formatting.
- Expand the extension API reference, quick start and recipes; independently version the tested standalone Hello 1.2.0 and Lua Runner 1.1.0 examples against Frame 1.0.3. They demonstrate docked consoles, typed settings, file events, grouped actions, runner templates and diagnostics.


## Frame Editor 1.0.2 (Build 20)

### Application updates
- Check stable GitHub releases on startup and report available native packages. Choose manual download or opt-in verified installation on restart. Portable installations keep the previous working app and recover when the updated app cannot start. Unsupported or protected installations use manual download.
- Show the What's New changelog once for a newly installed published build, including offline startup, with manual access afterwards. Align embedded application/build versions and release tags with Maven.

### Extensions and project runners
- C# extension 1.1.1: prepare the official checksum-verified NetCoreDbg debugger automatically on first Debug when it is absent; honor a configured executable or PATH and retain the manually installed fallback.
- Provide a confirmed Replace with official release action for legacy locally built official-named JARs, using the verified compatible release index and preserving profile/settings. Unknown custom JARs never update automatically.
- List registered runners in project Run Configurations, persist the selected runner and source, and run even with a README active; report a disabled configured runner rather than falling back silently.
- Version official extension JARs independently; publish the compatibility index and SHA-256 checksums. Installed extensions are checked against Frame/API compatibility ranges. Incompatible extensions remain installed but inactive; custom extensions are updated manually.
- Add an extension-owned Build, Run, Debug and Stop API, with official Python, C#/.NET and C/C++ runners. Debugging uses genuine interactive language debuggers; Java retains its existing graphical debugger. Document required runtimes and include versioned Hello and custom Lua runner examples with their own Maven/JUnit tests. .NET build/run and Debian NetCoreDbg breakpoint execution are verified; the external Windows NetCoreDbg runtime can be unstable, and is not claimed as fully verified.
- Add the separate Codex and GitHub Copilot assistant extensions with provider account authentication, right-docked panels and staged, reviewable multi-file changes. No manually entered API key is required for supported account sign-in. Provider access and usage are subject to account entitlements. Native no-account protocol checks do not exercise live sign-in or model turns; Windows Codex Edit requires explicit official restricted-sandbox setup.

### Release and validation
- Stage stable extension asset names from independently versioned Maven artifacts and publish a verified index. Run independent managed language-server smoke checks with bounded parallelism while retaining live completion, reindex, version switch and formatting checks. A local Windows comparison on the same packaged runtime completed in 59.7 seconds versus 72.3 seconds sequentially (single paired measurement; CI timings may differ).

## Frame Editor 1.0.1 (Build 17)

### Language tooling and extension activation
- Add Python import diagnostic actions for confirmed installation of matching pinned project dependencies, the complete requirements.txt, or an explicitly selected distribution. Install only into the selected virtual environment, refresh Pyright, and record newly installed dependencies without overwriting existing requirements.
- Expand the public extension API with dockable tool panels, revision-checked document snapshots and edits, extension-specific settings, actionable notifications, explicit provisioning and checksum-pinned managed tool installation; preserve existing extension API compatibility.
- Add explicit Install Python and Create Virtual Environment actions: verified portable CPython in Frame-managed tools, new project-local environments with pip, and no overwriting of existing environments or global PATH changes.
- Detect project-local Python environments and allow a project-specific interpreter in Language Extensions. Share the validated interpreter with Pyright and Python Run; show an actionable warning for broken environments.
- Automatically update already-installed official extensions from verified stable release assets, preserving profiles, settings and managed tools; never install optional extensions or overwrite custom JARs automatically. Restore the prior JAR if activation fails.
- Provision trusted enabled extensions automatically in Frame-managed tool directories, including pinned npm dependencies and verified native downloads.
- Provide a documented custom managed language-server API; retain direct custom executables, and use platform-specific runtime prerequisites where necessary.
- Refresh theme-native scrollbars across visible, hidden and reattached dock panels without losing their models.
- Generate canonical release download links for the final tag rather than the temporary draft tag; mark only the successful release as latest, remove failed build drafts, and link the workflow badge and latest release from the README.
- Cache downloaded npm tarballs per runner OS/architecture and avoid redundant Linux package-manager setup when required native tools already exist. All real language-server installations, completion tests and native packaging checks still run.
- Prepare formatter dependencies such as Ruff through the general trusted extension provisioning API; failed preparation is reported with a retry action.
- Show the enabled extension name, pending tool preparations in the status bar, and the actual active language-server executable next to its startup/indexing state.
- When a file opens during its first language-server installation, wait for the executable before connecting and reconnect automatically once provisioning completes; avoid premature missing-executable recovery failures.

### Stability and performance
- Correct the Windows native Shell item interface identifier so Open Folder/Open File return actual filesystem paths; provide copyable picker errors and a manual alternative instead of a non-selectable status message.
- Retire the shared language server on the last attached tab's close and wait for prior workspace shutdown before reopening. In a repeated four-workspace lifecycle test, retained server processes fell from four to zero across eight starts; real GUI project closes retired all three test children.
- Coalesce filesystem notification bursts, discover existing files in imported directories, remove stale watches and recover from native event overflow. In a 300-write Maven manifest burst, listener notifications fell from 583–597 to 17–18 (about 97% fewer); initial delivery was delayed to about 66–68 ms by batching.
- Keep rainbow-bracket scanning in bounded UI-thread chunks with a compact byte-per-offset cache; on an 851k-character file, median first UI scan slice fell from 8.38 ms to 5.14 ms. Custom tokenization of 40,000 lines measured 85.81 ms versus 45.68 ms with the same token checksum; select the custom syntax before reading the file.
- Defer the hidden Structure panel until first use and avoid repeated bundled-default configuration parsing. Six paired cold-start measurements yielded medians of 1086 ms before versus 1080 ms after; the difference is small and variable.

## Frame Editor 1.0.0 (Build 15)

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
