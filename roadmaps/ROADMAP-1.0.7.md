# Frame Editor 1.0.7 - extensions and public API expansion

Status: planned (2027-01-01). Start after 1.0.6 quality, testing and existing API compatibility checks are complete. Keep 1.0.5 and 1.0.6 release gates independent; no publication without separate approval.

## 1. Public extension API: new capabilities

- [ ] Inventory the public API and 1.0.6 compatibility findings. Publish an additive versioned capability contract and a clear compatibility policy; preserve working existing API 1 JARs unless an explicit migration is unavoidable.
- [ ] Add safe, lifecycle-owned workspace/document events and cancellable async tasks with bounded immutable context; expose revision-checked workspace edits and review before applying multi-file changes.
- [ ] Extend contribution points for custom snippets, templates, project tasks and context-aware actions, including discoverable commands, shortcuts and menus. Respect project/profile isolation and existing editor workflows.
- [ ] Expand the main editor Command Palette comprehensively: inventory and expose meaningful existing editor/workbench, file/workspace, navigation, Git/search, terminal, run/debug/test, settings/profile, preview and extension-management actions. Use searchable titles, categories, descriptions, aliases, displayed shortcuts, active-context availability, recent actions and keyboard-only navigation; do not duplicate commands or offer unavailable actions as working.
- [ ] Extend the existing public command contribution API so official and third-party extensions can register discoverable namespaced commands in the same palette, with stable IDs, metadata, optional aliases/categories/context/shortcuts, lifecycle-owned registration/unregistration and explicit collision handling. Preserve existing registerCommand compatibility; hide disabled/uninstalled contributions, re-check identity and eligibility at invocation, isolate failures, respect permission/review boundaries and keep execution opt-in. Verify real contributed commands and unload/profile changes in the UI on all three platforms.
- [ ] Evaluate and implement needed hooks for custom explorer/tree nodes, status elements and views, editor markers/decorations and diagnostics, only where public stable interfaces are preferable to private internals.
- [ ] Extend language integration with capability-advertised completion, definition/reference, symbols, diagnostics, formatting/code actions and test/runner/debug contributions where supported; avoid invented or hard-coded capabilities.
- [ ] Add typed configuration/storage schemas, versioned migration, explicit platform/runtime prerequisites and capability metadata; keep data private by default and never transfer consent, trust or account credentials between extensions.

## 2. Extension developer mode and SDK

- [ ] Add an opt-in extension developer mode with discoverable local test installs, scoped logs, build status and safe reload/unload. Preserve dirty documents and other extensions; never auto-trust changed code or silently bypass a security review.
- [ ] Provide a standalone starter Maven project/template and maintained examples for commands, tool windows, settings, language integration, formatter, runner and workspace events.
- [ ] Provide a local JAR/manifest validator for API range, extension ID/version, entry points, declared capabilities, dependencies and packaging; report actionable errors before installation without executing untrusted code.
- [ ] Provide a lightweight extension development/test harness with synthetic project fixtures, deterministic lifecycle checks and compatibility tests for earlier supported APIs.
- [ ] Expand and maintain the public API documentation in DE/EN: complete JavaDoc for public types/methods, capability and compatibility table, lifecycle/threading and async cancellation contracts, resource ownership, permission boundaries, actionable errors, step-by-step extension authoring guide and runnable Maven examples covering each supported contribution. Validate links, sample compilation, compatibility and versioned migration; clearly distinguish unsupported/internal limitations.

## 3. Extension browser and compatibility

- [ ] Improve catalog search, categories, author/version, platform/architecture and prerequisites. Clearly distinguish installed, enabled, available update, missing dependency, incompatible and needs-review conditions.
- [ ] Show declared extension dependencies and compatibility ranges; plan installation/update of required items explicitly and safely, including dependency cycles, conflicting versions and optional dependencies.
- [ ] Add clear per-extension version history/changelog and reviewed update/rollback controls. Preserve offline cached inventory and custom manually installed extensions; no silent publication or forced update.
- [ ] Verify checksums and exact JAR fingerprints, compatibility and activation isolation; fail safely on interrupted install, invalid catalog or stale profile. Do not claim a Java sandbox that does not exist.

## 4. Official language extensions

- [ ] Audit all official modules against actual language-server/toolchain capabilities and runtime availability. Add useful missing features and document language/platform support instead of claiming full parity.
- [ ] Improve Java/Kotlin, C/C++, C# and other compiled-language integrations with project-aware dependency/navigation/build/test/debug tooling where the real provider supports it; expose genuine data and actionable limitations.
- [ ] Improve Python, JavaScript/TypeScript, HTML/CSS and PHP workflows: environment selection, formatting/code actions, project-aware completion, diagnostics and preview/dev-server integration using supported external tools and explicit actions.
- [ ] Improve Go, Rust, Dart, Swift, Ruby, Lua, Shell, TOML, Markdown and Zig modules with verified language/runtime-specific features, formatting or project tasks where supported; preserve offline use of installed tools.
- [ ] Extend official extension settings and language-specific commands with safe managed tool versions, prerequisites, retries and user overrides; test real projects, not just registered descriptors.

## 5. Assistant and extension feature growth

- [ ] Improve Codex/Copilot where supported by the real APIs: discoverable provider capabilities, reliable conversation/session controls, reviewed project/context changes and clear account/runtime errors. Preserve explicit approval, staged edits, privacy and cancellation.
- [ ] Improve shared extension interaction patterns, including responsive themed panels, keyboard accessibility, status and logs; allow extensions to contribute richer specialized views without accessing private editor internals.
- [ ] Evaluate new official extensions only for justified gaps; document proposed language/tool, maintenance burden, cross-platform runtime, licensing, trust and test coverage before implementation.
- [ ] Add an optional official Vim integration extension for modal editing: Normal, Insert and Visual modes (character, line and block selections), Escape, motions (h/j/k/l, w/b/e, 0/$, gg/G), count prefixes, operators and combinations (d/c/y, dd/yy, p/P), undo/redo, repeat and forward/backward search. Document supported commands and unsupported Vim features instead of claiming complete Vim emulation.
- [ ] Provide a visible mode indicator, profile-specific enable/disable and configurable Vim keybindings; resolve conflicts with default editor shortcuts, completion, inline suggestions, menus, accessibility and extension ownership. Preserve dirty buffers, selection, multi-tab state, existing workflows and normal editing when disabled. Verify real keyboard sequences and mode transitions on Windows, macOS and Linux in light/dark themes.

## 6. Optional cross-stack extensions

Designed for developers across languages and workflows. Keep these independently installable, discoverable and disabled until explicitly installed/enabled. Reuse existing lexers, language servers and workbench capabilities rather than duplicating features. No global runtime installation, connections, credential transfer, automatic external execution or unnecessary background processes.

- [ ] SQL and database tooling: SQL-aware completion, formatting, diagnostics and schema/object browser for common relational systems (SQLite, PostgreSQL, MySQL/MariaDB and SQL Server as supported). Optional explicitly configured connections; credentials stay in user-controlled secure storage, no credential content in logs. Preview queries, distinguish read-only and destructive statements, require explicit execution/confirmation for writes, support cancellation and bounded result display. Do not claim unsupported dialects.
- [ ] HTTP/REST client: saved .http/.rest request files, method/header/body editing, environment variables and secrets references with redacted logs, explicit send/cancel, status, timing, formatted JSON/XML and response history. Never send a request as a side effect of opening a file or typing; expose TLS errors without silently bypassing verification.
- [ ] Docker/Compose tooling: Dockerfile and Compose completion, diagnostics and validation, build/container status using the installed local CLI, explicit build/start/stop actions and bounded log viewing. Never enable a daemon, pull images or change containers automatically; work offline where possible.
- [ ] Infrastructure-as-code tooling: evaluate a maintained Terraform/OpenTofu HCL language server and appropriate CI/Kubernetes manifest schema support, without duplicating existing YAML/JSON/XML support. Offer validation, navigation and formatting where providers support it; explicit plan/apply and no automatic/cloud credential discovery or execution.
- [ ] PowerShell tooling: optional language-server integration for .ps1/.psm1/.psd1 when compatible pwsh/PowerShell is present; completion, diagnostics, formatting, navigation and explicitly approved runner/debug capability. Preserve current shell and Bash support; document OS/runtime limitations.
- [ ] EditorConfig and editor tooling: respect project .editorconfig inheritance and explicit overrides for indentation, line endings, final newline and charset; preview any bulk changes, preserve dirty files, and offer configured linter/formatter integrations only where existing providers lack functionality. No automatic formatting of entire workspaces.
- [ ] Assess additional ecosystem gaps (for example Scala, Groovy and R language tooling) against maintained provider availability, licensing, resource use and actual developer workflows. Stage candidates separately; implement only when useful and verifiable, preserving existing syntax highlighting and runners.
- [ ] Add an optional **PHP Server** extension with feature parity to [brapifra.phpserver](https://marketplace.visualstudio.com/items?itemName=brapifra.phpserver) ([upstream documentation and manifest](https://github.com/brapifra/vscode-phpserver), reviewed 2027-01-01). Provide actions to serve a PHP workspace or selected subfolder, stop only its own server, restart it with updated settings, and open the current PHP/HTML page at the correct server URL (clear error if no server is running). All actions discoverable through Command Palette, context menus on PHP/HTML files and an editor-local action near the upper-right preview controls.
- [ ] Support the complete upstream settings set with Frame-native profile/project configuration: automatic browser opening on restart (default on), selectable installed browser/default browser, hostname (default localhost), PHP configuration-file path, PHP executable or PATH detection, port (default 3000), relative document root (default current workspace), and optional PHP router script. Apply configuration changes without restarting the editor. Require an installed compatible PHP runtime or actionable guidance; never install or execute scripts implicitly. Development server only, bind to loopback by default, require explicit approval for a wider interface, validate resolved roots and port, show actionable conflicts/runtime failures and a themed server-output panel, including Windows custom-router logging limitations.
- [ ] Verify genuine PHP execution and PHP/HTML browser URL mapping, custom document roots and routers, alternative port/PHP executable/php.ini/browser settings, stop/restart and process cleanup, no automatic public network exposure, offline use, and integration with Frame's existing split web preview where safe. Test Windows, macOS and Linux; document any upstream or native limitations. Implement with Frame's extension API, not as a VS Code VSIX import; respect upstream licensing/attribution if reusing code.

- [ ] Validate each adopted extension's optional installation, activation/deactivation, compatibility, profile separation, offline/error behavior, permissions, light/dark themes and native Windows/macOS/Linux operation. Keep the default editor lightweight; no requirement that users install unrelated extensions.

## 7. Verification and release

- [ ] Verify old and new public API binary/source compatibility with representative official and third-party JARs, including failed activation and clean removal, on Windows, macOS and Linux.
- [ ] Run the optimized 1.0.6 validation paths plus required real native and package/update gates, with coverage receipts and documented conditional skips or unsupported capabilities.
- [ ] Prepare a local preview with developer-mode and official-extension samples. Confirm roadmap acceptance and obtain explicit release approval before publishing.
