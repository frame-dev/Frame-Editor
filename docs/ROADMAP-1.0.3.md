# Frame Editor 1.0.3 – planned extension workbench API

**Decision: 2026-12-30.** Darryl requested finishing and publishing 1.0.2 first, then implementing this larger extension-platform expansion in 1.0.3. This document is a roadmap, not a claim that these APIs are already implemented.

## Goal

Make Frame a broadly extensible editor platform, not just a host for language servers. Trusted third-party Java extensions should be able to add editor capabilities using documented, stable public contracts rather than importing unstable internal `Editor` classes. Existing 1.0.2 extensions should continue to run within their declared compatibility ranges.

## Workbench contributions

- Extension-owned tool windows: default left, right or bottom docking; user can move, detach into a floating window, redock, collapse, restore and persist layout. Extension disable/uninstall removes its panels without affecting other tools. Support more than one panel per extension and custom console/output panels.
- Public console/terminal interfaces: append output, progress, status and input, own and stop explicitly launched processes, preserve host lifecycle and don't alter the user's normal terminal settings.
- Register commands, menu groups/items, toolbar and activity-bar buttons, keyboard shortcuts and context-menu actions; respect user workbench customization and collision rules.
- Structured extension settings, UI contributions, notifications, themes/icons and document/editor controls, including revision-checked edits and event hooks. Expose workspace/project/file navigation and lifecycle events through stable interfaces.
- Extend existing Runner API for custom build/run/debug/stop, tool provisioning, project types/config templates, output and diagnostics. Evaluate further public extension points for code intelligence, editor actions, views and workflows; document what is not yet supported rather than promising unrestricted internal implementation replacement.
- Ensure all new contributions are owned by the extension and cleaned up on disable/profile switch. Trusted extensions run with JVM/user privileges; document this clearly and keep stable supported abstractions over implementation details.

## Developer experience and compatibility

- Independent extension version and API compatibility ranges; maintain additive compatibility where possible. If a breaking API revision is required, version it explicitly and provide migration guidance. All official extensions and sample projects must be updated and tested against the new contract.
- Complete API reference, quick start and recipes; standalone Maven/JUnit sample projects showing custom docked/floating console, command/menu contributions, settings and custom runner with lifecycle cleanup; demonstrate update and incompatible-version handling.
- Tests covering public API contracts, third-party JAR build/install/activate/disable/update, left/right/bottom and floating/redock UI behavior, user customization persistence, settings, process cancellation and profile isolation. Run actual Windows/macOS/Linux native and UI tests plus fresh-clone build and GitHub release workflow.

## Language tooling and editor indentation (2026-12-31)

- Provide safe XML, JSON and YAML document formatting, with undo and no destructive changes to invalid documents.
- Provision independent real JSON and YAML language servers automatically; retain the Frame-managed runtime PATH and verify schema completion and diagnostics on Debian 13 and Windows.
- Include a managed XML Language Server in the core editor, including Maven POM files, with genuine completion and diagnostics tests.
- Expose a general clickable indentation control in the bottom-right editor status bar. Offer 1, 2, 3 and 4 spaces; XML and YAML default to two, with user-configurable indentation. Retain existing Java and other language defaults and preferences.

## Assistant editing and review (2026-12-31)

- Codex and Copilot chat panels dock on the right; expose their actions through the left activity rail and Extension Actions menu, not duplicate top toolbar buttons.
- Codex Edit uses the official Windows MXC backend to enforce a staged project workspace, with normal project-scoped commands permitted. Verify approval reviewer is the user; prompt for supported exact additional file reads/current-turn grants and managed-host network requests/one-time grants. Explicit one-time command approval may allow that specific command to run beyond the sandbox after a high-risk warning, including immediate live-file and network effects; ambiguous file changes, blanket permission grants, and persistent approvals remain denied.
- Both assistants offer a clear pending review, before/after comparison, file-selection checkboxes, explicit Apply selected and Discard. Closing the review leaves the proposal pending; unselected files remain unchanged after apply. Shared transaction checks protect dirty, changed or unsafe targets.
- Polish the Codex transcript with themed Markdown/code/diff blocks and a compact header showing the reported model; group setup actions. Default Edit scope to all eligible project files with explicit confirmation; protect omitted existing files and explain application conflicts.
- Improve completion popups with language-server-provided symbol kinds, signatures, parameter types and details, adapting to each language and preserving insertion semantics.

- Support rich notifications across the editor and extension API: plain text, Markdown and a constrained, non-executable local HTML/CSS subset. Keep toast and history consistent and existing notification actions compatible.

## Release sequence

- Official Plugin Discovery and installable and uninstallable browser

1. Complete 1.0.2 as already agreed (App Updater, Codex/Copilot login, language runner API, independent extension versions, examples and release verification). Do not add the broader workbench API to that release.
2. Start 1.0.3 from the verified 1.0.2 release. Implement the roadmap in tested increments; update all official extensions, example tests and docs.
3. Publish 1.0.3 as a regular stable release only after all required checks pass.
