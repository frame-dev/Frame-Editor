package ch.framedev.ui;

import ch.framedev.config.*;
import ch.framedev.editor.LanguageServers;
import java.io.IOException;
import java.nio.file.Path;
import java.util.*;

/** Separates configured server availability from initialized protocol support and project runtime tools.
 * No server starts, package installation, project commands, or account requests are made by this report. */
final class LanguageSupportAudit {
    record Entry(String module,String server,String requirement,List<String> runtimeTools){
        Entry{runtimeTools=List.copyOf(runtimeTools);}
    }
    private static Entry entry(String module,String server,String requirement,String... tools){return new Entry(module,server,requirement,List.of(tools));}
    static final Map<String,Entry> LANGUAGES=Map.ofEntries(
        Map.entry("java",entry("core","Eclipse JDT LS","Project JDK and Maven/Gradle model; Java debugger/test tools are separate.","java","mvn","gradle")),
        Map.entry("yaml",entry("core","yaml-language-server","Node/npm for managed server; schema availability is project-dependent.","node")),
        Map.entry("json",entry("core","vscode-json-language-server","Node/npm for managed server; schema availability is project-dependent.","node")),
        Map.entry("xml",entry("core","Eclipse LemMinX","Frame Java runtime; schema and catalog resolution depend on the project.","java")),
        Map.entry("properties",entry("core","Frame offline properties server","Generic Java Properties editing; not Spring Boot metadata analysis.","java")),
        Map.entry("python",entry("python","Pyright","Selected project interpreter / venv and dependencies; Python Formatting (Ruff) is a separate extension.","python","python3")),
        Map.entry("javascript",entry("javascript-typescript","typescript-language-server","Node/npm and project JS/TS dependencies; preview/build tooling is separate.","node","npm")),
        Map.entry("typescript",entry("javascript-typescript","typescript-language-server","Node/npm and project tsconfig/dependencies; preview/build tooling is separate.","node","npm")),
        Map.entry("html",entry("html-css","vscode-html-language-server","Node/npm for managed server; no full browser/framework runtime parity.","node")),
        Map.entry("css",entry("html-css","vscode-css-language-server","Node/npm for managed server; build/preprocessor tools are separate.","node")),
        Map.entry("php",entry("php","Intelephense","PHP runtime, Composer/project dependencies; provider edition can limit features.","php","composer")),
        Map.entry("toml",entry("toml","Taplo","TOML analysis does not require a project SDK; schema selection may affect results.")),
        Map.entry("shellscript",entry("shell","bash-language-server","Node/npm, shell runtime; ShellCheck/shfmt are separate optional tools.","node","bash","shellcheck","shfmt")),
        Map.entry("rust",entry("rust","rust-analyzer","Rust compiler/Cargo, target SDK, toolchain and project dependencies.","rustc","cargo")),
        Map.entry("go",entry("go","gopls","Go SDK/modules; the managed server can use a Frame-local SDK.","go")),
        Map.entry("c",entry("cpp","clangd","Compiler, system headers and compilation database; CMake build exports database on supported generators. Reconnect clangd after first build. CTest requires registered tests; debugger/build tools separate.","clang","gcc","cl","cmake","gdb","lldb")),
        Map.entry("cpp",entry("cpp","clangd","Compiler, system headers and compilation database; CMake build exports database on supported generators. Reconnect clangd after first build. CTest requires registered tests; debugger/build tools separate.","clang++","g++","cl","cmake","gdb","lldb")),
        Map.entry("csharp",entry("csharp","csharp-ls","Project .NET SDK/target framework/NuGet dependencies; dotnet test requires an explicit test SDK/project; debugger adapter separate.","dotnet")),
        Map.entry("dart",entry("dart","Dart SDK language server","Dart SDK includes server; Flutter SDK/project dependencies are separate.","dart","flutter")),
        Map.entry("kotlin",entry("kotlin","Kotlin language server","Compatible JVM, project Gradle/Maven model; no Kotlin-specific debugger inferred.","java","gradle","mvn")),
        Map.entry("lua",entry("lua","LuaLS","Lua interpreter/LuaRocks for execution; server settings determine library analysis.","lua","luarocks")),
        Map.entry("markdown",entry("markdown","Marksman","Workspace links/headings; no project runtime required for editing.")),
        Map.entry("ruby",entry("ruby","ruby-lsp","Ruby 3+ and project gems/Bundler; managed server-only bundle is not project setup.","ruby","gem","bundle")),
        Map.entry("swift",entry("swift","SourceKit-LSP","Matching Swift SDK, project Package.swift/build tools; Apple-only SDK features are not portable.","swift")),
        Map.entry("zig",entry("zig","zls","Matching Zig compiler version and project build.zig/SDK.","zig"))
    );
    static final Set<String> NON_LSP_MODULES=Set.of("python-formatting","codex","copilot");
    record Detection(boolean executableFound,String executableLabel,List<String> tools){
        Detection{tools=List.copyOf(tools);}
    }
    static Detection detect(String language,List<String> declared){
        List<String> resolved;try{resolved=ManagedLanguageServers.command(language,declared);}catch(RuntimeException invalid){resolved=List.of();}
        boolean available=LanguagePacks.installed(resolved);
        String label="No configured command";
        if(resolved!=null&&!resolved.isEmpty()){
            try{label=Path.of(resolved.getFirst()).getFileName().toString();}catch(RuntimeException ignored){label="Configured command";}
        }
        var tools=new ArrayList<String>();
        var entry=LANGUAGES.get(language);
        if(entry!=null)for(String tool:entry.runtimeTools()){
            boolean found;try{Runners.executable(tool);found=true;}catch(IOException|RuntimeException ex){found=false;}
            if(!found&&tool.equals("swift")&&WindowsSwiftSetup.findServer()!=null)tools.add("swift: SDK/SourceKit location found; compiler not probed");
            else tools.add(tool+": "+(found?"executable found":"not resolved"));
        }
        return new Detection(available,label,tools);
    }
    static String provisioning(String id,List<String> packages,List<ch.framedev.extensions.ExtensionContext.ManagedArtifact> contributed){
        if(Set.of("java","properties").contains(id))return "Host-bundled integration";
        if(id.equals("xml"))return "Frame-managed JVM server";
        if(!packages.isEmpty())return "Managed pinned npm: "+String.join(", ",packages);
        var artifacts=contributed.isEmpty()?NativeServerCatalog.artifacts(id):contributed;
        if(!artifacts.isEmpty())return "Pinned native/JVM artifact: "+(ManagedToolDownloads.select(artifacts).isPresent()?"catalog entry for this OS/architecture":"no catalog entry for this OS/architecture; external server required");
        if(id.equals("swift"))return "Existing Swift SDK / approved Windows SDK setup; no other SDK installed automatically";
        if(Set.of("go","dart","ruby","csharp").contains(id))return "Frame-managed toolchain/server fallback; host platform and SDK prerequisites apply";
        return "No verified managed package declared; configure an external server";
    }
    static String report(Editor editor,String id,Detection detection){
        var out=new StringBuilder();
        var entry=LANGUAGES.get(id);
        if(entry!=null){out.append(entry.server()).append(" | ").append(entry.module().equals("core")?"Core":entry.module()+" extension").append('\n');
            out.append(entry.requirement()).append('\n');}
        else out.append("Custom language server; no official runtime matrix entry.\n");
        out.append("Platform: ").append(ManagedToolDownloads.os()).append('/').append(ManagedToolDownloads.arch()).append('\n');
        if(!editor.languageExtensionEnabled(id))out.append("Extension: not enabled in this profile.\n");
        else if(!editor.config.settings.flag("languageServers"))out.append("Language servers: disabled in Settings.\n");
        else out.append("Provisioning: ").append(provisioning(id,editor.languageServerPackages(id),editor.languageServerArtifacts(id))).append('\n');
        if(detection==null)out.append("Executable: checking availability (not a protocol probe).\n");
        else {out.append("Executable: ").append(detection.executableFound()?"found":"not resolved").append(" (").append(detection.executableLabel()).append("); this is not an LSP handshake.\n");
            if(!detection.tools().isEmpty())out.append("Project tools (lookup only, no version/project validation): ").append(String.join("; ",detection.tools())).append(". Frame-local SDKs and project-specific paths may differ.\n");
        }
        var doc=editor.current();if(doc==null||!LanguagePacks.id(doc.language).equals(id))doc=editor.documents.values().stream().filter(d->LanguagePacks.id(d.language).equals(id)&&d.server!=null&&d.server.connectionGeneration()>0).findFirst().orElseGet(()->editor.documents.values().stream().filter(d->LanguagePacks.id(d.language).equals(id)).findFirst().orElse(null));
        if(!editor.languageExtensionEnabled(id)||!editor.config.settings.flag("languageServers")||doc==null||doc.server==null||!doc.server.available()||doc.server.connectionGeneration()<0){
            out.append("Protocol: not initialized for an open document in this editor; capabilities unknown. Open a matching source file and wait for connection.\n");
        }else{
            var operations=doc.server.advertisedOperations();out.append("Protocol: initialized (").append(doc.server.serverName()).append("). Advertised operations: ");
            out.append(operations.isEmpty()?"none of the tracked operations":String.join(", ",operations.stream().sorted().map(LanguageSupportAudit::label).toList())).append(".\n");
            var missing=Arrays.stream(LanguageServers.SemanticOperation.values()).filter(op->!operations.contains(op)).map(LanguageSupportAudit::label).toList();out.append("Tracked operations not advertised: ").append(missing.isEmpty()?"none":String.join(", ",missing)).append(".\n");
            var additional=doc.server.additionalAdvertisedCapabilities();if(!additional.isEmpty())out.append("Additional protocol advertisements: ").append(String.join(", ",new TreeSet<>(additional))).append(".\n");
            if(additional.contains("pull diagnostics"))out.append("Pull diagnostics advertised; Frame currently observes push diagnostics, not a pull-diagnostic feature claim.\n");
            out.append("Push diagnostics: ").append(doc.area.getDocument().getLength()>262144?"current-version receipt not checked for large documents.":doc.server.diagnosticsObserved(doc.area.getText())?"notification observed for current document version (may be empty).":"not yet observed for current document version; absence is not proof of no diagnostics.").append('\n');
        }
        if(doc!=null&&doc.server!=null)out.append("Selected language workspace: ").append(doc.server.workspaceRoot().getFileName()).append(". Project indexing success is not implied.\n");
        var runners=editor.extensionRunners(id);var formatters=editor.formatters(id);
        var testRunners=editor.extensionTestRunners(id);
        out.append("Extension test runners: ").append(testRunners.isEmpty()?"none registered":String.join(", ",testRunners.stream().map(ExtensionHost.RunnerEntry::title).toList())).append(".\n");
        out.append("Extension runners: ").append(runners.isEmpty()?"none registered":String.join("; ",runners.stream().map(r->r.title()+" "+new TreeSet<>(r.modes())).toList())).append(".\n");
        out.append("Extension formatters: ").append(formatters.isEmpty()?"none registered":String.join(", ",formatters.stream().map(ExtensionHost.FormatterEntry::title).toList())).append(".\n");
        out.append("Registered and advertised capabilities are not proof of project dependencies, successful requests, debugger availability, or full IDE parity. Core editor/runner fallbacks are separate.");
        return out.toString();
    }
    private static String label(LanguageServers.SemanticOperation op){return op.name().toLowerCase(Locale.ROOT).replace('_',' ');}
}
