# Language-server provisioning on a fresh installation

Frame Editor separates a language **server** (completion, diagnostics, navigation) from the **language runtime/build toolchain** needed to run or compile the user's project. Installing a server does not guarantee the project's SDK, dependencies, compiler, build tool, or debugger are installed.

When language servers and automatic language-server updates are enabled in Settings, Frame prepares missing core servers and enabled trusted language extensions in the background, including when the extension is activated. Optional extension installation/enablement remains a user decision. Frame uses checksummed, platform-specific archives or its isolated package-manager directories, and preserves explicit executable overrides and existing external servers. It does not silently install anything as administrator, update system PATH, accept SDK licenses, or run arbitrary project setup scripts. Progress appears in the editor status bar; errors identify the affected integration and offer the Language server manager for retry or configuration.

The official Extension Browser offers **Install & Enable** with one explicit trust confirmation showing the exact official SHA-256 and selected profile. Once the verified JAR is installed and enabled, Frame queues every managed language server registered by that extension, even before a document is opened (for example both HTML and CSS, or both JavaScript and TypeScript). **Install only (disabled)** deliberately does not activate code or provision its servers. A profile change while downloading never silently enables the extension in a different profile.

## Runtime/OS matrix

| Language(s) | Language server setup | Windows | Linux | macOS | Additional project/runtime requirements |
| --- | --- | --- | --- | --- | --- |
| Java | Bundled Eclipse JDT LS | Bundled | Bundled | Bundled | Maven/Gradle and project JDK/version requirements are separate |
| JSON, YAML | Managed npm packages | x64/ARM64 | x64/ARM64 | x64/ARM64 | Frame provisions local Node/npm if absent |
| XML | Pinned Eclipse LemMinX JAR | Managed | Managed | Managed | Uses Frame Java runtime |
| Java Properties | Frame-bundled offline LSP | Bundled | Bundled | Bundled | Uses Frame Java runtime; no SDK or package-manager install needed for editing |
| Python | Pyright (npm) | x64/ARM64 | x64/ARM64 | x64/ARM64 | Frame can provision portable CPython separately; project interpreter/venv and dependencies still matter |
| JavaScript, TypeScript, HTML, CSS, PHP, Shell | Managed npm packages | x64/ARM64 | x64/ARM64 | x64/ARM64 | Frame provisions local Node/npm if absent; running projects may require PHP or shell runtime and project dependencies |
| Rust | rust-analyzer binary | x64/ARM64 | x64/ARM64 | x64/ARM64 | rustc/Cargo/target SDK for build and full project analysis |
| C, C++ | clangd binary | x64 | x64 | upstream universal asset | Compiler, system headers and compilation database for accurate project analysis; no pinned Win/Linux ARM64 server asset in current catalog |
| Lua | LuaLS binary | x64 | x64/ARM64 | x64/ARM64 | Lua runtime/rocks for running project; Windows ARM64 needs an external compatible server |
| TOML | Taplo binary | x64/ARM64 | x64/ARM64 | x64/ARM64 | No extra project SDK needed for basic TOML analysis |
| Kotlin | JVM-based Kotlin LSP archive | Managed | Managed | Managed | JVM and compatible Gradle/Maven tools as required by the project |
| Zig | zls binary | x64/ARM64 | x64/ARM64 | x64/ARM64 | Compatible Zig compiler for complete analysis and execution |
| Markdown | Marksman binary | x64 | x64/ARM64 | upstream universal asset | Windows ARM64 needs an external compatible server |
| Go | Frame-local Go SDK and pinned gopls module | x64/ARM64 | x64/ARM64 | x64/ARM64 | Project modules, platform libraries and build target requirements |
| Dart | Frame-local pinned Dart SDK (includes language server) | x64/ARM64 | x64/ARM64 | x64/ARM64 | Flutter and project dependencies are separate |
| C# | Local .NET SDK fallback and version-compatible csharp-ls | x64/ARM64 | x64/ARM64 | x64/ARM64 | Platform system libraries and requested target framework/runtime; debugger is separate |
| Ruby | Pinned ruby-lsp gem; local portable RubyInstaller fallback | x64/ARM64 portable fallback | Requires Ruby 3.0+ and RubyGems | Requires Ruby 3.0+ and RubyGems | Project-specific Ruby gems, Bundler, native extensions/DevKit where relevant. Primary gem digest verified before installation. Portable fallback uses a verified locked server-only bundle (including packaged native Prism/RBS), so it does not run project Bundler setup automatically; choose an external Ruby with the project bundle for richer gem analysis |
| Swift | SourceKit-LSP from installed Swift SDK/Xcode developer tools | Requires compatible SDK | Requires compatible SDK | Requires Swift SDK/Xcode developer tools | Swift distributions are OS/version/SDK-specific. On Windows, explicit Swift Install/Install & Enable approval permits WinGet SDK setup and may request user confirmation. No silent SDK installation, automatic administrator approval, Apple license acceptance, or platform crossover. |

The matrix describes implementation paths and current pinned catalog availability, not a claim that every OS/architecture has been live-tested. An already-installed compatible external server can also be used where a managed asset is unavailable. Do not conflate installation of an LSP executable with verified project-level semantics.

### Java Properties (.properties)

Frame automatically recognizes ordinary Java Properties files and uses the bundled stdio server for duplicate-key warnings, malformed Unicode-escape errors, outline symbols and key completions drawn from currently open Properties documents. Parsing follows [Java SE 25 Properties.load(Reader)](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/Properties.html), including escaped separators and continued lines. No property values are used in completion labels or diagnostic messages, no project classes are loaded, and no network or account is required. This is generic Properties editing, not Spring Boot metadata validation (the official [Spring Tools language server](https://github.com/spring-projects/spring-tools/blob/main/vscode-extensions/vscode-spring-boot/README.md) specializes in Spring configuration).

New profiles include `properties: [frame-properties-lsp]` in servers.yml. Existing block-mapping configurations receive the missing default once without rewriting other commands or comments, and deliberate later removal remains removed. Existing custom Properties commands are preserved. For unusual custom flow-style or explicit-end-marker YAML that cannot be safely appended, add the mapping manually using the Language Server Manager. The global language-server toggle remains authoritative; no optional extension trust or download setting changes.

## Validation

Deterministic tests (JDK 25):

```sh
mvn -Dtest=ManagedToolDownloadsTest,ManagedLanguageServersTest,ManagedToolchainServersTest,NativeServerCatalogTest test
```

The portable Ruby fallback smoke deliberately bypasses the existing host Ruby resolver and uses a fresh Frame home, testing the official runtime archive, pinned gem verification, locked local dependency bundle, actual local launcher and JSON-RPC initialize response. It does not edit system Ruby, PATH, or a user's project. The Windows x64 smoke passed on 2026-12-31 in an isolated Frame home with the host Ruby resolver bypassed; the resulting fixture contained only the source and test log, not a generated project bundle. ARM64 and other clean OS deployments remain unverified. In a Maven test build, use the test and main class directories plus dependency classpath to run:

```text
java -cp <test-classes-and-dependencies> ch.framedev.config.ManagedToolchainServersTest <new-isolated-home> ruby-portable
```

Other real toolchain smoke IDs are `ruby`, `go`, `dart`, and `csharp`. Use a separate fresh home on each supported native platform; a real server must answer initialize successfully before reporting success. Optional live managed Node/Marksman tests use `-Dframe.live.managed.tools=true`. A complete platform validation should additionally open source files and verify real completion/diagnostics, especially where the project SDK matters.

Official RubyInstaller portable assets: https://github.com/oneclick/rubyinstaller2/releases/tag/RubyInstaller-3.4.13-1 . Ruby and dependencies retain their upstream licenses. SourceKit-LSP is distributed with Swift: https://www.swift.org/install/ .

See the [1.0.7 official language and runtime capability audit](LANGUAGE-RUNTIME-AUDIT-1.0.7.md) for actual native initialization receipts, runtime availability and the read-only Language Extensions report. A detected executable is never treated as evidence of a successful protocol handshake. Rustup proxy binaries with a missing selected rust-analyzer component do not suppress the verified managed Rust fallback.
