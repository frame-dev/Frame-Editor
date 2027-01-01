# Frame Editor 1.0.7 - extensions and public API expansion

Status: planned (2027-01-01). Start after 1.0.6 quality, testing and API foundations are complete. Keep 1.0.5 and 1.0.6 release gates independent; no publication without separate approval.

## 1. Public extension API: new capabilities

- [ ] Inventory the public API and the 1.0.6 additions. Publish an additive versioned capability contract and a clear compatibility policy; preserve working existing API 1 JARs unless an explicit migration is unavoidable.
- [ ] Add safe, lifecycle-owned workspace/document events and cancellable async tasks with bounded immutable context; expose revision-checked workspace edits and review before applying multi-file changes.
- [ ] Extend contribution points for custom snippets, templates, project tasks and context-aware actions, including discoverable commands, shortcuts and menus. Respect project/profile isolation and existing editor workflows.
- [ ] Evaluate and implement needed hooks for custom explorer/tree nodes, status elements and views, editor markers/decorations and diagnostics, only where public stable interfaces are preferable to private internals.
- [ ] Extend language integration with capability-advertised completion, definition/reference, symbols, diagnostics, formatting/code actions and test/runner/debug contributions where supported; avoid invented or hard-coded capabilities.
- [ ] Add typed configuration/storage schemas, versioned migration, explicit platform/runtime prerequisites and capability metadata; keep data private by default and never transfer consent, trust or account credentials between extensions.

## 2. Extension developer mode and SDK

- [ ] Add an opt-in extension developer mode with discoverable local test installs, scoped logs, build status and safe reload/unload. Preserve dirty documents and other extensions; never auto-trust changed code or silently bypass a security review.
- [ ] Provide a standalone starter Maven project/template and maintained examples for commands, tool windows, settings, language integration, formatter, runner and workspace events.
- [ ] Provide a local JAR/manifest validator for API range, extension ID/version, entry points, declared capabilities, dependencies and packaging; report actionable errors before installation without executing untrusted code.
- [ ] Provide a lightweight extension development/test harness with synthetic project fixtures, deterministic lifecycle checks and compatibility tests for earlier supported APIs.
- [ ] Update bilingual API reference, quickstart, examples and migration documentation; include release notes for added interfaces and clear unsupported/internal limitations.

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

## 6. Verification and release

- [ ] Verify old and new public API binary/source compatibility with representative official and third-party JARs, including failed activation and clean removal, on Windows, macOS and Linux.
- [ ] Run the optimized 1.0.6 validation paths plus required real native and package/update gates, with coverage receipts and documented conditional skips or unsupported capabilities.
- [ ] Prepare a local preview with developer-mode and official-extension samples. Confirm the roadmap and release with the user before publishing.
