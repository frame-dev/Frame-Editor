# Official language and runtime audit — Frame Editor 1.0.7

## Scope and evidence boundaries

The source inventory enumerates all **20 official modules**: 17 language adapters, Python Formatting (Ruff), Codex and Copilot. The 17 adapters cover the 20 optional language IDs in LanguagePacks.ALL; Java, JSON, YAML, XML and Java Properties are five core integrations. Python Formatting contributes a formatter/provisioner, not a language server. Codex/Copilot are not LSP integrations; provider/account features are handled separately and were not signed in, started or called by this language audit.

The **Language Extensions → Capability and runtime audit** panel distinguishes located executables, configured/enabled extensions, platform catalog availability, actual initialized document capabilities, current-version push diagnostic receipts and registered extension runner/formatter contributions. It does not start a server, download packages, run a project or ask a provider to authenticate. Open a matching source file to obtain an actual LSP connection. The panel updates from the live connection's initialize result and clearly labels unobserved/unknown capabilities. Executable lookup is not a version/SDK/project verification, and registered runners do not prove that a project's build/debug/test tools are installed. Pull diagnostics are reported as a provider advertisement only where present: Frame's current receipt handling is push diagnostics, not a claim that a pull client is implemented.

The audit discovered a concrete Rust failure: an existing rustup hardlink advertised a command even though the chosen toolchain did not contain the rust-analyzer component. Lookup now inspects only the local confirmed rustup proxy's selected/default toolchain. It does not launch rustup, install a component, or overwrite explicit executable configuration. A missing proxy component no longer suppresses the verified Frame-managed native fallback. Project-specific Rust toolchain overrides and SDK compatibility still require their own verification.

## Module/provider inventory

| Module | Language IDs / provider | Existing Frame adapter contributions and boundaries |
| --- | --- | --- |
| Core | Java / Eclipse JDT LS | Bundled Java integration, Java project/navigation/debug/test tooling, project JDK and Maven/Gradle model required; Java-only support is not generalized to Kotlin. |
| Core | YAML / yaml-language-server | Pinned npm server; schema and actual provider capabilities determine completion/diagnostics. |
| Core | JSON / vscode-json-language-server | Pinned vscode-langservers-extracted server; schema and provider capabilities; pull-diagnostics advertisement not a Frame client implementation claim. |
| Core | XML / Eclipse LemMinX | Frame-managed JVM archive; schema/catalog references require project configuration. |
| Core | Java Properties / bundled Frame stdio | Generic offline key completion, document symbols, diagnostics; no Spring Boot metadata inference. |
| cpp | C, C++ / clangd | Explicit LSP configuration and registered C/CMake and C++/CMake project runners; compiler, headers, compilation database and debugger are distinct. Native pin matrix excludes Windows/Linux ARM64. |
| csharp | C# / csharp-ls | .NET runner and configured LSP; SDK/target framework/NuGet dependencies, debugger separate. NuGet feature work remains a later checklist item. |
| dart | Dart / Dart SDK language server | SDK-backed LSP; Flutter/project tools separate, no Flutter debug parity. |
| go | Go / gopls | Managed Go SDK/pinned gopls option; modules/build toolchain required separately. |
| html-css | HTML, CSS / vscode-langservers-extracted | Both server declarations; no browser/framework execution implied by LSP. |
| javascript-typescript | JS, TS / TypeScript language server + TypeScript | Both language IDs, project tsconfig/dependencies and Node build/test tools separate. |
| kotlin | Kotlin / Kotlin JVM LSP | Pinned JVM server; project JVM/Gradle/Maven model and build/debug support not equivalent to JDT LS. |
| lua | Lua / LuaLS | Native server, runtime/rocks separate; current pin lacks Windows ARM64. |
| markdown | Markdown / Marksman | Workspace headings/links, no build runtime required; current pin lacks Windows ARM64. |
| php | PHP / Intelephense | Managed npm server; PHP/Composer/project dependencies and provider edition are separate. |
| python | Python / Pyright | Configured interpreter/venv, registered Python project runner. Pyright is not a formatter; optional Ruff module provides formatting. |
| python-formatting | Python / Ruff formatter | Explicit formatter and provisioner; no LSP or project runner claimed by this module. |
| ruby | Ruby / ruby-lsp | Ruby 3+/RubyGems and project Bundler/native dependencies; managed server-only bundle does not install a project gem bundle. |
| rust | Rust / rust-analyzer | Pinned native fallback; confirmed missing rustup proxy component handled, project Rust/Cargo/target SDK separate. |
| shell | Shell / bash-language-server | Node-managed server; shell, ShellCheck/shfmt or execution environment not inferred. |
| swift | Swift / SourceKit-LSP | Compatible Swift SDK/Xcode; explicit approved Windows WinGet setup, no silent system changes/Apple license acceptance. |
| toml | TOML / Taplo | Pinned native LSP; optional schema, no project compiler required. |
| zig | Zig / zls | Compiler and server version compatibility required for project analysis/execution. |
| codex | AI provider, no LSP | Not part of language server probe; existing provider/account/review boundaries retained. |
| copilot | AI provider, no LSP | Not part of language server probe; existing provider/account/review boundaries retained. |

Official pins/platform availability are in [Language-server provisioning](LANGUAGE-SERVER-PROVISIONING.md) and the actual source manifests, native catalog and managed toolchain catalog. Architecture availability is not a claim that all advertised architectures were executed.

## Reproducible runtime audit

The script [audit_language_runtimes.py](../scripts/audit_language_runtimes.py) derives all language IDs and runtime lookup candidates from source. Without the --probe option it performs only local path/managed receipt inventory. With --probe it runs bounded stdio initialize probes for available direct/PATH/native/npm executables in fresh synthetic temporary workspaces, with isolated cache/home environment and no user project. Existing managed toolchain wrappers are inventoried only because they may intentionally point at shared SDK/cache paths. The Rust proxy is not executed if its component is unresolved. JDT LS and Java Properties use the actual Frame-client tests instead of emulating their host-managed launch. Reports omit absolute paths, source content, credentials and raw process output.

Example:

    python scripts/audit_language_runtimes.py --tools-root /path/to/Frame/tools --probe --output receipt.json

For additional coverage, the official existing npm pins were installed in separate test-only directories using empty npm user/global configuration, disabled lifecycle scripts and isolated cache: vscode-langservers-extracted 4.10.0, yaml-language-server 2.0.0, pyright 1.1.414, TypeScript 5.9.3 + typescript-language-server 6.1.0, intelephense 1.18.5 and bash-language-server 5.8.1. This is explicit test-only provisioning, not an update to the user's normal tools. Use --npm-prefix with that isolated fixture. No account-dependent provider features are probed.

The Java focused suite compiles **all 18 language/formatter modules** from their actual sources, activates their real API-1 JARs in a separate profile, checks every optional declaration against the official LanguagePacks inventory, confirms actual registered runner/formatter modes and profile unload, and tests the real capability report with bundled Properties protocol/diagnostics. An opt-in native npm suite opens nine synthetic source files through the actual Frame editor, attaches the real pinned clients and checks initialized capabilities/document-symbol requests. A separate Rust fallback check verifies the real managed artifact download and initialize when a usable external analyzer is absent.


## Native receipts and limitations (2027-01-02)

Full sanitized per-language availability and initialize advertisements: [Windows x64](language-audit/windows-x64.json), [macOS arm64](language-audit/macos-arm64.json), [Arch Hyprland x64](language-audit/arch-x64.json). The pinned-fixture direct probe records 12 initialized language IDs out of 25 on each platform; other entries identify the actual lookup/source status. This is a snapshot of tested environments, not a platform-support prohibition or a promise that the unprobed managed packages fail.

| Language/runtime group | Windows x64 | macOS arm64 | Arch Hyprland x64 |
| --- | --- | --- | --- |
| YAML, JSON, Python, JS, TS, HTML, CSS, PHP, Shell | All nine direct pinned npm probes initialized; same nine real Frame-client sessions and document-symbol queries passed | Same nine | Same nine, using the existing verified Frame-local Node via temporary PATH instead of a global Node install |
| C, C++ clangd | Not resolved in direct inventory | Both initialized | Both initialized |
| XML / LemMinX | Managed JVM JAR initialized | Not resolved in direct inventory | Managed JVM JAR initialized |
| Markdown / Marksman | Managed native executable initialized | Not resolved in direct inventory | Not resolved in direct inventory |
| Swift / SourceKit-LSP | Existing SDK located and initialized | Existing SDK located and initialized | Not resolved |
| Rust / rust-analyzer | Confirmed rustup proxy missing component; genuine checksum-pinned managed fallback initialized through Frame | Missing proxy component in direct inventory; genuine managed fallback initialized through Frame | Not resolved in direct inventory; genuine managed fallback initialized through Frame |
| Java Properties | Actual bundled Frame stdio capabilities, symbols/completion and diagnostic receipt passed | Same | Same |
| Java / JDT LS | Earlier current 4.1 focused actual JDT library completion and Maven live reindex/cold annotation import tests passed; six optional cases not run | Host-managed JDT separate from direct probe; published 1.0.6 native baseline, no new 4.1 JDT project matrix claimed | Same |
| C# | Existing managed toolchain wrapper inventoried, no shared wrapper executed by this audit | Not resolved in direct inventory | Not resolved in direct inventory |
| Go, Dart, Kotlin, Lua, TOML, Ruby, Zig | Direct server not resolved in this run; toolchain PATH presence is recorded per language | Same | Same |

In the actual Frame tests, all nine npm sessions advertised completion and document symbols; the exact operation sets differ. JSON, HTML and CSS also advertised pull diagnostics; Frame explicitly reports that separately instead of promising pull support. PHP edition, language SDKs, project dependencies and individual semantic operations still need project-specific validation in later roadmap items.

Exact implementation 73255ae74877746d5c1bd3ef245b215d034f690f. Windows final focused 21/21, including nine real npm Frame-client sessions and actual downloaded/checksummed Rust fallback; final affected wording/path guard 7/7. Earlier Windows core/JDT group 26/32 (six pre-existing optional skips). macOS and Arch exact 20/21 each, with the Rust fallback opt-in deliberately run separately 1/1 per native platform; zero failures/errors. The 18 language/formatter JAR activation inventory, native capability UI, 125% visual fixtures and bundled Properties real protocol passed on all three. The audit script's disconnected-pipe cleanup was corrected at 888991f7309919321de6a260162b148803c8dd63; its two Python regressions passed on each native platform, and the actual Arch baseline rerun produced all 25 entries without aborting. No full GitHub matrix or publication launched.
