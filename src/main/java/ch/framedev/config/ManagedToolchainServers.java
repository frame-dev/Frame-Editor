package ch.framedev.config;

import ch.framedev.extensions.ExtensionContext.ManagedArtifact;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/** Frame-local language servers distributed by their native toolchain/package managers. */
public final class ManagedToolchainServers {
    private ManagedToolchainServers() {}
    static final String GO_VERSION = "1.27.5";
    static final String GOPLS = "v0.25.0";
    static final String DART = "3.14.5";
    static final String DOTNET = "11.0.101";
    static final String RUBY_INSTALLER = "3.4.13-1";
    static final String RUBY_LSP = "0.26.11";
    static final String RUBY_PROTOCOL = "3.17.0.6";
    static final String RUBY_PROTOCOL_SHA = "5ef2c0c138f8267e1bc631d3328347d354f96724b0af22f2c79516120443b7f0";
    static final String RUBY_LSP_SHA = "4cc8f1587237ff8c9031680b5491df901a82559eeaa1ae96863ffe700b32583d";
    private static final boolean WINDOWS = File.separatorChar == '\\';
    private static final Map<String,String> COMMANDS = Map.of(
            "go", "gopls", "ruby", "ruby-lsp", "csharp", "csharp-ls", "dart", "dart", "swift", "sourcekit-lsp");
    private static final Map<String,Object> LOCKS = new ConcurrentHashMap<>();

    public static boolean supports(String id) { return id != null && COMMANDS.containsKey(id); }
    private static boolean matches(String id, String declared) {
        return supports(id) && COMMANDS.get(id).equals(declared);
    }
    private static Path base(String id) { return ManagedToolDownloads.toolsRoot().resolve("toolchain-lsp").resolve(id); }
    private static Path sdkBase(String id) { return ManagedToolDownloads.toolsRoot().resolve("sdks").resolve(id); }
    private static Path script(Path stage, String name) { return stage.resolve(name + (WINDOWS ? ".cmd" : "")); }

    private static Path active(String id) {
        try {
            Path base = base(id);
            String name = Files.readString(base.resolve("active")).strip();
            if (!name.matches("server-[a-zA-Z0-9-]+")) return null;
            Path stage = base.resolve(name);
            if (!Files.isDirectory(stage, LinkOption.NOFOLLOW_LINKS)) return null;
            Path exe = script(stage, COMMANDS.get(id));
            if (!Files.isRegularFile(exe, LinkOption.NOFOLLOW_LINKS) || !Files.isExecutable(exe)) return null;
            List<String> targets = Files.readAllLines(stage.resolve("targets"));
            if (targets.isEmpty() || targets.size() > 8) return null;
            for (String target : targets) if (!Path.of(target).isAbsolute() || !Files.isRegularFile(Path.of(target))) return null;
            return stage;
        } catch (Exception ex) { return null; }
    }

    /** Resolve only a completed Frame-local installation. Explicit/global tools are left to Runners. */
    public static Path executable(String id, String declared) {
        if (!matches(id, declared)) return null;
        Path stage = active(id);
        return stage == null ? null : script(stage, declared);
    }

    /** Resolve only the already published managed .NET SDK target; no provisioning or global change. */
    public static Path existingDotnetSdk(){
        Path stage=active("csharp");if(stage==null)return null;
        try{
            Path root=sdkBase("dotnet").toRealPath();
            for(String target:Files.readAllLines(stage.resolve("targets"))){
                Path path=Path.of(target).toRealPath();
                if(path.startsWith(root)&&path.getFileName().toString().equalsIgnoreCase(WINDOWS?"dotnet.exe":"dotnet")
                        &&Files.isExecutable(path)&&Files.isDirectory(path.getParent().resolve("sdk")))return path;
            }
        }catch(IOException|RuntimeException unavailable){}
        return null;
    }
    /** Package pins and launcher validation happen before atomically publishing the new version. */
    public static boolean ensure(String id, String declared) throws Exception {
        if (!matches(id, declared)) return false;
        synchronized (LOCKS.computeIfAbsent(id, k -> new Object())) {
            // Do not replace a user-selected executable or an existing global server.
            Path previous = active(id);
            try {
                if (Yaml.read(Yaml.HOME.resolve("executables.yml")).data().containsKey(declared)) return false;
            } catch (Exception ignored) {}
            if (previous == null && external(declared) != null) return false;
            Path base = base(id);
            Files.createDirectories(base);
            Path stage = createStage(base, id);
            String pin;
            try {
                pin = switch (id) {
                    case "go" -> installGo(stage, previous);
                    case "dart" -> installDart(stage, previous);
                    case "ruby" -> installRuby(stage, previous);
                    case "csharp" -> installCsharp(stage, previous);
                    case "swift" -> installSwift(stage, previous);
                    default -> throw new IOException("Unsupported managed language: " + id);
                };
                if (pin == null) { discard(stage); return false; }
                Path launcher = script(stage, declared);
                if (!Files.isRegularFile(launcher) || !Files.isExecutable(launcher))
                    throw new IOException("Managed " + declared + " launcher missing");
                Files.writeString(stage.resolve("version"), pin, StandardCharsets.UTF_8);
                Path pointer = Files.createTempFile(base, "active-", ".tmp");
                try {
                    Files.writeString(pointer, stage.getFileName().toString(), StandardCharsets.UTF_8);
                    try { Files.move(pointer, base.resolve("active"), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING); }
                    catch (AtomicMoveNotSupportedException ex) { Files.move(pointer, base.resolve("active"), StandardCopyOption.REPLACE_EXISTING); }
                } finally { Files.deleteIfExists(pointer); }
                return true;
            } catch (Exception failure) {
                // The old active server remains untouched on a failed install.
                try { discard(stage); } catch (IOException cleanup) { failure.addSuppressed(cleanup); }
                throw failure;
            }
        }
    }

    /** RubyGems on Windows still uses APIs with a 260-character path limit.
     * Allocate a compact, atomically created stage, preserving existing active pointers. */
    static Path createStage(Path base, String id) throws IOException {
        if (!WINDOWS || !id.equals("ruby")) return Files.createTempDirectory(base, "server-");
        for (int attempt = 0; attempt < 32; attempt++) {
            String token = UUID.randomUUID().toString().substring(0, 8);
            try { return Files.createDirectory(base.resolve("server-" + token)); }
            catch (FileAlreadyExistsException collision) { /* retry without replacing existing data */ }
        }
        throw new IOException("Could not allocate an isolated Ruby server directory");
    }
    private static boolean same(Path previous, String pin) {
        try { return previous != null && Files.readString(previous.resolve("version")).strip().equals(pin); }
        catch (IOException ignored) { return false; }
    }

    private static Path external(String executable) {
        try { return Runners.executable(executable).toAbsolutePath().normalize(); }
        catch (IOException ex) { return null; }
    }
    private static Path require(String executable, String hint) throws IOException {
        Path path = external(executable);
        if (path == null) throw new IOException(hint);
        return path;
    }

    static ManagedArtifact goArtifact(String os, String arch) {
        String hash = switch (os + "/" + arch) {
            case "windows/x64" -> "d32fac0b088b92c35df5c230fd5e8a71f3b68c5196c5c53dd349cbcb989e1847";
            case "windows/arm64" -> "b7e41817ec8dac63a69df507c489b0ea4d958e7fd14fd16e2cf3656b14abf2ef";
            case "linux/x64" -> "174b28eaedab04ef98bf14ee72d24122d14f66fcde618c76028b61d9f88fff91";
            case "linux/arm64" -> "6646f0fca41f88090aef3ebbfc2b93a80b33c329f16f8a140302809eea0ebbdb";
            case "macos/x64" -> "830cfc7aa9cac957f03908131bee2a0e0e5d5b22f1596e2b5dcdd8740e1ee597";
            case "macos/arm64" -> "fc3e42ad253316ca380b8c79650e5949a2070035240bcba14020400eef19d2b0";
            default -> null;
        };
        if (hash == null) return null;
        String filename = "go" + GO_VERSION + "." + (os.equals("macos") ? "darwin" : os) + "-" +
                (arch.equals("x64") ? "amd64" : arch) + (os.equals("windows") ? ".zip" : ".tar.gz");
        return new ManagedArtifact(os, arch, "https://go.dev/dl/" + filename, hash,
                "go/bin/go" + (os.equals("windows") ? ".exe" : ""));
    }

    static ManagedArtifact dartArtifact(String os, String arch) {
        String hash = switch (os + "/" + arch) {
            case "windows/x64" -> "179396a62dfd606ee357569587fd7a19fdb37a97470394fde0c2130059ad1449";
            case "windows/arm64" -> "f687fe7bba5c25c4e41fc3ed27579143e21a58ce11b6e6b2acc2e5963851cc79";
            case "linux/x64" -> "a3adc63537fd9b84a3cc53bd3efff002f9360afb73ca9da6c43e1295e1b1051c";
            case "linux/arm64" -> "7558b59d3e4c1155a18227a57cbeef7d03169037cb56c08a7e09dca0b80bf8f5";
            case "macos/x64" -> "3a5bac17aa214cbfa33a0a8ece6152c81a17c39ecb92e1c783c852f6f66fde3c";
            case "macos/arm64" -> "d2d889b38065b497a713ec766c88c73e2f057a3f47b0217b003e3aadcecbb57f";
            default -> null;
        };
        if (hash == null) return null;
        return new ManagedArtifact(os, arch,
                "https://storage.googleapis.com/dart-archive/channels/stable/release/" + DART +
                        "/sdk/dartsdk-" + os + "-" + arch + "-release.zip", hash,
                "dart-sdk/bin/dart" + (os.equals("windows") ? ".exe" : ""));
    }

    private static String installGo(Path stage, Path previous) throws Exception {
        String pin = "gopls-" + GOPLS + "-go-" + GO_VERSION;
        if (same(previous, pin)) return null;
        Path go = external("go");
        if (go != null) {
            try {
                String version = run(stage, List.of(go.toString(), "version"), Map.of(), 15);
                var match = Pattern.compile("\\bgo(\\d+)\\.(\\d+)").matcher(version);
                if (!match.find() || Integer.parseInt(match.group(1)) != 1 || Integer.parseInt(match.group(2)) < 27) go = null;
            } catch (Exception invalid) { go = null; }
        }
        if (go == null) {
            ManagedArtifact artifact = goArtifact(ManagedToolDownloads.os(), ManagedToolDownloads.arch());
            if (artifact == null) throw new IOException("Install Go 1.27+ from https://go.dev/dl/ for this platform.");
            go = ManagedToolDownloads.install(artifact, sdkBase("go"));
        }
        Path goDir = go.toRealPath().getParent();
        var env = new LinkedHashMap<String,String>();
        env.put("GOBIN", stage.resolve("bin").toString());
        env.put("GOPATH", base("go").resolve("build-gopath").toString());
        env.put("GOMODCACHE", base("go").resolve("module-cache").toString());
        env.put("GOCACHE", base("go").resolve("build-cache").toString());
        env.put("GOTOOLCHAIN", "local");
        env.put("GOPROXY", "https://proxy.golang.org");
        env.put("GOSUMDB", "sum.golang.org");
        env.put("GOPRIVATE", "");
        env.put("GONOSUMDB", "");
        env.put("GONOPROXY", "");
        env.put("GOENV", "off");
        env.put("GOFLAGS", "-p=" + Math.max(1, Math.min(4, Runtime.getRuntime().availableProcessors())));
        env.put("GOMAXPROCS", Integer.toString(Math.max(1, Math.min(4, Runtime.getRuntime().availableProcessors()))));
        env.put("GOWORK", "off");
        env.put("GOROOT", "");
        Files.createDirectories(stage.resolve("bin"));
        run(stage, List.of(go.toString(), "install", "golang.org/x/tools/gopls@" + GOPLS), env, 360);
        Path server = stage.resolve("bin/gopls" + (WINDOWS ? ".exe" : ""));
        launcher(stage, "gopls", List.of(server.toString()), Map.of(), goDir, List.of(server, go));
        requireVersion(run(stage, List.of(script(stage, "gopls").toString(), "version"), Map.of(), 30), GOPLS);
        return pin;
    }

    private static String installDart(Path stage, Path previous) throws Exception {
        String pin = "dart-sdk-" + DART;
        if (same(previous, pin)) return null;
        Path dart = external("dart");
        if (dart != null) return null; // installed SDK already provides its language server
        ManagedArtifact artifact = dartArtifact(ManagedToolDownloads.os(), ManagedToolDownloads.arch());
        if (artifact == null) throw new IOException("Install the Dart SDK from https://dart.dev/get-dart for this platform.");
        dart = ManagedToolDownloads.install(artifact, sdkBase("dart"));
        // ZIP archives lose Unix executable bits; these are the SDK's published native tools.
        if (!WINDOWS) for (String name : List.of("dartvm","dartaotruntime","utils/gen_snapshot","utils/wasm-opt")) {
            Path tool = dart.getParent().resolve(name);
            if (Files.isRegularFile(tool, LinkOption.NOFOLLOW_LINKS)
                    && tool.toRealPath().startsWith(dart.getParent().toRealPath())) tool.toFile().setExecutable(true);
        }
        requireVersion(run(stage, List.of(dart.toString(), "--version"), Map.of(), 30), DART);
        launcher(stage, "dart", List.of(dart.toString()), Map.of(), dart.getParent(), List.of(dart));
        return pin;
    }

    record SdkArchive(String os, String arch, String url, String sha512, String executable) {}

    /** SHA-512 values from Microsoft's official 11.0 release-metadata JSON. */
    static SdkArchive dotnetArtifact(String os, String arch) {
        String hash = switch (os + "/" + arch) {
            case "windows/x64" -> "990af75124d50732a6a9455cef83ed6bdccb47e46a0aec558cddebcc7767efb7e2d84e1464dbf14f9343d00fbbee24ab43d3a82be0752e0736103a6be73d788f";
            case "windows/arm64" -> "96d4f5033fc831f31e65d4cf8440f420419a905b9e493c6deb474e9011b8a7a80ed67a171a655c1ab5529f62f700c870937938609ca1e8ca7c9fa44b0980e9d4";
            case "linux/x64" -> "295c0ef8402bc44557afca3ec502aae5cff0fd3b0311e3aa617b15b04d5346bec039012c109fc27f116ab4db2b96f3af0846d72b38dfc5fd7d1aa2c0fc2d6c06";
            case "linux/arm64" -> "cb8d2352cd729ecfdbf77df0f4fcd35304913bf4a6ad446c07a83b88190a51ec95a643372deca51e5d5ae24a7e539f347daefb7f8b3a20daf7c84d7d6847de7e";
            case "macos/x64" -> "0cc2ad04e1f67b17f280c9cb5b7bb37baf310f92246ee4f1937804973f2c2b880a4198a5777331c83cd565223023d9f82c440bfd94db599cec9d7506f61263e8";
            case "macos/arm64" -> "17157f56307df0688f6c9fc0d1ef7904288b7c61b61a05c7cd046056aa22ba6421ab4b2f8dd9ad5baba7a4292e80f4a92e0f028c6c57b62d6853d285b5fdfbd1";
            default -> null;
        };
        if (hash == null) return null;
        String rid = (os.equals("windows") ? "win" : os.equals("macos") ? "osx" : os) + "-" + arch;
        String file = "dotnet-sdk-" + DOTNET + "-" + rid + (os.equals("windows") ? ".zip" : ".tar.gz");
        return new SdkArchive(os, arch, "https://builds.dotnet.microsoft.com/dotnet/Sdk/" + DOTNET + "/" + file,
                hash, "dotnet" + (os.equals("windows") ? ".exe" : ""));
    }

    static int usableDotnet(String sdks, String runtimes) {
        var available = new HashSet<Integer>();
        var runtime = Pattern.compile("(?m)^Microsoft\\.NETCore\\.App\\s+(\\d+)\\.").matcher(runtimes);
        while (runtime.find()) available.add(Integer.parseInt(runtime.group(1)));
        int result = 0;
        var sdk = Pattern.compile("(?m)^(\\d+)\\.\\d+\\.\\d+").matcher(sdks);
        while (sdk.find()) {
            int major = Math.min(11, Integer.parseInt(sdk.group(1)));
            if (major >= 8 && available.contains(major)) result = Math.max(result, major);
        }
        return result;
    }
    static String csharpPin(int sdk) {
        // Upstream 0.29+ targets .NET 11, 0.21+ targets .NET 10.
        if (sdk >= 11) return "0.30.0";
        if (sdk == 10) return "0.28.0";
        if (sdk == 9) return "0.20.0";
        if (sdk == 8) return "0.16.0";
        return null;
    }

    private static String installCsharp(Path stage, Path previous) throws Exception {
        Path dotnet = external("dotnet");
        int major = 0;
        if (dotnet != null) try {
            major = usableDotnet(run(stage, List.of(dotnet.toString(), "--list-sdks"), Map.of(), 30),
                    run(stage, List.of(dotnet.toString(), "--list-runtimes"), Map.of(), 30));
        } catch (Exception incompatible) { major = 0; }
        if (csharpPin(major) == null) {
            var artifact = dotnetArtifact(ManagedToolDownloads.os(), ManagedToolDownloads.arch());
            if (artifact == null) throw new IOException("Install the .NET SDK 8 or newer from https://dotnet.microsoft.com/download for this platform.");
            dotnet = ManagedToolDownloads.installSha512(artifact.os(), artifact.arch(), artifact.url(), artifact.sha512(),
                    artifact.executable(), sdkBase("dotnet"));
            String installed = run(stage, List.of(dotnet.toString(), "--list-sdks"), Map.of(), 30);
            requireVersion(installed, DOTNET);
            major = usableDotnet(installed, run(stage, List.of(dotnet.toString(), "--list-runtimes"), Map.of(), 30));
        }
        String version = csharpPin(major);
        if (version == null) throw new IOException("The .NET SDK is installed but its matching runtime or required system libraries are unavailable.");
        String pin = "csharp-ls-" + version;
        if (same(previous, pin)) return null;
        Path config = stage.resolve("NuGet.Config");
        Files.writeString(config, """
                <?xml version="1.0" encoding="utf-8"?>
                <configuration><packageSources><clear/><add key="nuget.org" value="https://api.nuget.org/v3/index.json"/></packageSources></configuration>
                """);
        Path dotnetRoot = dotnet.toRealPath().getParent();
        var env = new LinkedHashMap<String,String>();
        env.put("DOTNET_ROOT", dotnetRoot.toString());
        env.put("DOTNET_ROOT_" + ManagedToolDownloads.arch().toUpperCase(Locale.ROOT), dotnetRoot.toString());
        env.put("DOTNET_CLI_HOME", stage.resolve("cli-home").toString());
        env.put("NUGET_PACKAGES", stage.resolve("nuget").toString());
        env.put("NUGET_HTTP_CACHE_PATH", stage.resolve("http-cache").toString());
        env.put("DOTNET_SKIP_FIRST_TIME_EXPERIENCE", "1");
        env.put("DOTNET_CLI_TELEMETRY_OPTOUT", "1");
        env.put("DOTNET_NOLOGO", "1");
        run(stage, List.of(dotnet.toString(), "tool", "install", "csharp-ls", "--tool-path", stage.resolve("bin").toString(),
                "--version", version, "--configfile", config.toString()), env, 300);
        Path server = stage.resolve("bin/csharp-ls" + (WINDOWS ? ".exe" : ""));
        launcher(stage, "csharp-ls", List.of(server.toString()), Map.of("DOTNET_ROOT", dotnetRoot.toString(), "DOTNET_ROOT_" + ManagedToolDownloads.arch().toUpperCase(Locale.ROOT), dotnetRoot.toString()),
                dotnetRoot, List.of(server, dotnet));
        requireVersion(run(stage, List.of(script(stage, "csharp-ls").toString(), "--version"), Map.of(), 30), version);
        return pin;
    }

    /** Digests from the upstream RubyInstaller-3.4.13-1 GitHub release asset metadata. */
    static ManagedArtifact rubyArtifact(String os, String arch) {
        if (!"windows".equals(os)) return null;
        String hash = switch (arch) {
            case "x64" -> "228d698c2311dee6207017634faac64a07b7208cdc7a6a50972c4b19d9153a42";
            case "arm64" -> "1eadf2d39e17d2b3d3d7e6ee59da7f97220f96b1fe9eda8938e1c1f4dcdc8fdb";
            default -> null;
        };
        if (hash == null) return null;
        String prefix = "rubyinstaller-" + RUBY_INSTALLER + "-" + (arch.equals("arm64") ? "arm" : arch);
        return new ManagedArtifact(os, arch,
                "https://github.com/oneclick/rubyinstaller2/releases/download/RubyInstaller-" + RUBY_INSTALLER + "/" + prefix + ".7z",
                hash, prefix + "/bin/ruby.exe");
    }

    static Path rubyRuntime(Path preferred) throws Exception {
        if (preferred != null) return preferred;
        var artifact = rubyArtifact(ManagedToolDownloads.os(), ManagedToolDownloads.arch());
        if (artifact == null) throw new IOException("No verified portable Ruby runtime for this operating system/architecture. Install Ruby 3.0+ with RubyGems from https://www.ruby-lang.org/en/downloads/, then retry.");
        // Ruby loads deeply nested stdlib/gem files through legacy Windows path APIs.
        return ManagedToolDownloads.install(artifact, ManagedToolDownloads.toolsRoot().resolve("ruby"));
    }

    private static String installRuby(Path stage, Path previous) throws Exception {
        Path ruby;
        try { ruby = Runners.executable("ruby"); }
        catch (NoSuchFileException missing) { ruby = rubyRuntime(null); }
        // Explicit configured executable errors propagate; never silently ignore them.
        return installRuby(stage, previous, ruby);
    }

    static String installRuby(Path stage, Path previous, Path ruby) throws Exception {
        String version = run(stage, List.of(ruby.toString(), "-e", "print RUBY_VERSION"), Map.of(), 15).strip();
        if (!version.matches("[0-9]+\\.[0-9]+\\.[0-9]+.*") || Integer.parseInt(version.split("\\.")[0]) < 3)
            throw new IOException("Ruby LSP requires Ruby 3.0 or later. Found " + version);
        String pin = "ruby-lsp-" + RUBY_LSP + "-ruby-" + version + "-launcher3";
        if (same(previous, pin)) return null;
        Path gems = stage.resolve(WINDOWS ? "g" : "gems"), bin = stage.resolve("bin");
        Files.createDirectories(gems); Files.createDirectories(bin);
        var portableArtifact = rubyArtifact(ManagedToolDownloads.os(), ManagedToolDownloads.arch());
        Path verifiedPortable = portableArtifact == null ? null : ManagedToolDownloads.available(portableArtifact, ManagedToolDownloads.toolsRoot().resolve("ruby"));
        boolean portable = verifiedPortable != null && ruby.toRealPath().equals(verifiedPortable.toRealPath());
        // RubyInstaller includes verified compatible native gems (Prism and RBS). Reuse
        // those rather than fetching newer source gems that require an external DevKit.
        // For a managed runtime never include the host user's gem paths.
        String defaults = run(stage, List.of(ruby.toString(), "-rrubygems", "-e",
                portable ? "puts Gem.default_dir" : "puts Gem.path"), Map.of("RUBYOPT", "", "RUBYLIB", ""), 15);
        String paths = gems + File.pathSeparator + String.join(File.pathSeparator, defaults.lines().filter(s -> !s.isBlank()).toList());
        var gemCommand = List.of(ruby.toString(), "-rrubygems/gem_runner", "-e", "Gem::GemRunner.new.run(ARGV)", "--");
        var gemEnv = Map.of("GEM_HOME", gems.toString(), "GEM_PATH", portable ? paths : gems.toString(),
                "GEM_SPEC_CACHE", stage.resolve("spec-cache").toString(), "RUBYOPT", "", "RUBYLIB", "");
        // Download verified packages directly; no install hooks execute before the digest check.
        Path packageFile = stage.resolve("ruby-lsp-" + RUBY_LSP + ".gem");
        ManagedToolDownloads.fetchPinned("https://rubygems.org/downloads/" + packageFile.getFileName(), RUBY_LSP_SHA, packageFile);
        if (portable) {
            // The pinned RubyInstaller archive supplies native Prism/RBS and their dependencies.
            // Explicitly check compatibility and loading first: RubyGems otherwise chooses a
            // newer native source gem requiring an unavailable MSYS2 compiler on a fresh PC.
            run(stage, List.of(ruby.toString(), "-rrubygems", "-e",
                    "gem 'prism', '>= 1.2', '< 2.0'; require 'prism'; gem 'rbs', '>= 3', '< 5'; require 'rbs'"), gemEnv, 30);
            Path protocol = stage.resolve("language_server-protocol-" + RUBY_PROTOCOL + ".gem");
            ManagedToolDownloads.fetchPinned("https://rubygems.org/downloads/" + protocol.getFileName(), RUBY_PROTOCOL_SHA, protocol);
            // Protocol gem has no runtime dependencies; other requirements are verified above.
            for (Path local : List.of(protocol, packageFile)) {
                DownloadProgress.phase("Installing Ruby gems (total size unknown)...");
            var install = new ArrayList<>(gemCommand);
                install.addAll(List.of("install", local.toString(), "--norc", "--local", "--ignore-dependencies",
                        "--install-dir", gems.toString(), "--bindir", bin.toString(), "--no-document"));
                run(stage, install, gemEnv, 60);
            }
            // RubyGems activation independently resolves/checks all declared dependencies.
            run(stage, List.of(ruby.toString(), "-rrubygems", "-e",
                    "gem 'ruby-lsp', '" + RUBY_LSP + "'; require 'language_server/protocol'"), gemEnv, 30);
        } else {
            DownloadProgress.phase("Installing Ruby gems (total size unknown)...");
            var install = new ArrayList<>(gemCommand);
            install.addAll(List.of("install", packageFile.toString(), "--norc", "--install-dir", gems.toString(),
                    "--bindir", bin.toString(), "--no-document", "--minimal-deps", "--clear-sources", "--source", "https://rubygems.org"));
            run(stage, install, gemEnv, 300);
        }
        Path server = bin.resolve("ruby-lsp");
        var launcherEnv = new LinkedHashMap<String,String>(Map.of("GEM_HOME", gems.toString(), "GEM_PATH", paths));
        var launchCommand = new ArrayList<>(List.of(ruby.toString()));
        if (portable) {
            // Ruby LSP normally creates a project .ruby-lsp bundle and may fetch or compile
            // newer native gems on startup. Use an isolated locked server bundle instead.
            // It still analyzes project source, but project-specific gem analysis needs a
            // compatible explicitly configured Ruby/toolchain and its project bundle.
            Path gemfile = stage.resolve("Gemfile");
            String bundle = "source 'https://rubygems.org'\n" +
                    "gem 'ruby-lsp', '" + RUBY_LSP + "'\n" +
                    "gem 'language_server-protocol', '" + RUBY_PROTOCOL + "'\n" +
                    "gem 'prism', '1.5.3'\ngem 'rbs', '3.8.0'\n";
            Files.writeString(gemfile, bundle);
            launcherEnv.put("BUNDLE_GEMFILE", gemfile.toString());
            launcherEnv.put("BUNDLE_APP_CONFIG", stage.resolve("bundle-config").toString());
            launcherEnv.put("RUBYOPT", ""); launcherEnv.put("RUBYLIB", "");
            var lockEnv = new LinkedHashMap<>(launcherEnv);
            lockEnv.put("BUNDLE_FROZEN", "false");
            run(stage, List.of(ruby.toString(), ruby.getParent().resolve("bundle").toString(), "lock", "--local"), lockEnv, 45);
            launcherEnv.put("BUNDLE_FROZEN", "true");
            launchCommand.add("-rbundler/setup");
        }
        launchCommand.add(server.toString());
        launcherPaths(stage, "ruby-lsp", launchCommand, launcherEnv, List.of(bin, ruby.getParent()), List.of(server, ruby));
        requireVersion(run(stage, List.of(script(stage, "ruby-lsp").toString(), "--version"), Map.of(), 30), RUBY_LSP);
        return pin;
    }

    private static String installSwift(Path stage, Path previous) throws Exception {
        Path swift = external("swift"), server = null;
        if (swift != null) {
            Path sibling = swift.toRealPath().getParent().resolve("sourcekit-lsp" + (WINDOWS ? ".exe" : ""));
            if (Files.isExecutable(sibling)) server = sibling;
        }
        if (server == null && WINDOWS) server = WindowsSwiftSetup.findServer();
        if (server == null && Platform.MAC && external("xcrun") != null && external("xcode-select") != null) {
            try {
                // xcode-select -p is read-only; do not invoke the xcrun shim if no developer tools are installed.
                Path developer = Path.of(run(stage, List.of("xcode-select", "-p"), Map.of(), 10).strip());
                if (!Files.isDirectory(developer)) throw new IOException("Xcode developer tools unavailable");
                Path located = Path.of(run(stage, List.of("xcrun", "--find", "sourcekit-lsp"), Map.of(), 30).strip());
                if (located.isAbsolute() && Files.isExecutable(located)) server = located;
            } catch (Exception ignored) {}
        }
        if (server == null) throw new IOException("SourceKit-LSP comes with the Swift toolchain. Install Swift from https://www.swift.org/install/ (macOS: Xcode command line tools), then retry. On Windows use Install in the Language Server Manager to provision the SDK through WinGet.");
        String pin = "sourcekit-" + server + "-" + Files.getLastModifiedTime(server).toMillis();
        if (same(previous, pin)) return null;
        launcher(stage, "sourcekit-lsp", List.of(server.toString()), Map.of(), server.getParent(), List.of(server));
        if(WINDOWS)run(stage,List.of(script(stage,"sourcekit-lsp").toString(),"--help"),Map.of(),30);
        return pin;
    }

    private static void requireVersion(String output, String expected) throws IOException {
        if (!output.contains(expected)) throw new IOException("Expected version " + expected + ", received: " + output);
    }

    /** Build a small launcher containing only known commands and literal paths, never project text. */
    static void launcher(Path stage, String tool, List<String> command, Map<String,String> environment,
                         Path pathPrefix, List<Path> targets) throws IOException {
        launcherPaths(stage, tool, command, environment, pathPrefix == null ? List.of() : List.of(pathPrefix), targets);
    }

    static void launcherPaths(Path stage, String tool, List<String> command, Map<String,String> environment,
                              List<Path> pathPrefixes, List<Path> targets) throws IOException {
        for (Path target : targets) if (!Files.isRegularFile(target)) throw new IOException("Managed tool missing: " + target);
        StringBuilder content = new StringBuilder(WINDOWS ? "@echo off\r\nsetlocal DisableDelayedExpansion\r\n" : "#!/bin/sh\n");
        for (var entry : environment.entrySet()) {
            if (!entry.getKey().matches("[A-Z_][A-Z0-9_]*")) throw new IOException("Invalid environment name");
            if (WINDOWS) content.append("set \"").append(entry.getKey()).append('=').append(batch(entry.getValue())).append("\"\r\n");
            else content.append("export ").append(entry.getKey()).append('=').append(shell(entry.getValue())).append('\n');
        }
        if (!pathPrefixes.isEmpty()) {
            String prefix = String.join(File.pathSeparator, pathPrefixes.stream().map(Path::toString).toList());
            if (WINDOWS) content.append("set \"PATH=").append(batch(prefix)).append(";%PATH%\"\r\n");
            else content.append("export PATH=").append(shell(prefix)).append(":\"$PATH\"\n");
        }
        if (!WINDOWS) content.append("exec ");
        for (String argument : command) content.append(WINDOWS ? "\"" + batch(argument) + "\"" : shell(argument)).append(' ');
        content.append(WINDOWS ? "%*\r\nexit /b %ERRORLEVEL%\r\n" : "\"$@\"\n");
        Path script = script(stage, tool);
        Files.writeString(script, content.toString(), StandardCharsets.UTF_8);
        if (!WINDOWS && !script.toFile().setExecutable(true)) throw new IOException("Cannot make launcher executable: " + script);
        Files.write(stage.resolve("targets"), targets.stream().map(p -> p.toAbsolutePath().normalize().toString()).toList());
    }

    static String shell(String text) throws IOException {
        if (text.indexOf('\0') >= 0 || text.contains("\n") || text.contains("\r")) throw new IOException("Unsupported launcher path");
        return "'" + text.replace("'", "'\"'\"'") + "'";
    }
    static String batch(String text) throws IOException {
        if (text.indexOf('\0') >= 0 || text.contains("\n") || text.contains("\r") || text.contains("\""))
            throw new IOException("Unsupported Windows launcher path");
        return text.replace("%", "%%");
    }

    private static String run(Path directory, List<String> command, Map<String,String> env, long seconds) throws Exception {
        Path log = Files.createTempFile(directory, "install-", ".log");
        try {
            ProcessBuilder builder = Platform.process(command).directory(directory.toFile())
                    .redirectErrorStream(true).redirectOutput(log.toFile());
            builder.environment().putAll(env);
            Process process = builder.start();
            try {
                if (!process.waitFor(seconds, TimeUnit.SECONDS)) {
                    stop(process);
                    throw new IOException(command.getFirst() + " timed out while installing or verifying language support.");
                }
            } catch (InterruptedException interrupted) {
                stop(process);
                Thread.currentThread().interrupt();
                throw interrupted;
            }
            String output = new String(Files.readAllBytes(log), StandardCharsets.UTF_8).strip();
            if (process.exitValue() != 0)
                throw new IOException(command.getFirst() + " failed: " + (output.length() <= 3000 ? output :
                        output.substring(0, 1200) + "\n...\n" + output.substring(output.length() - 1800)));
            return output;
        } finally { Files.deleteIfExists(log); }
    }

    private static void stop(Process process) {
        var children = process.descendants().toList();
        for (var child : children.reversed()) child.destroyForcibly();
        process.destroyForcibly();
    }
    private static void discard(Path stage) throws IOException {
        Path root = ManagedToolDownloads.toolsRoot().resolve("toolchain-lsp");
        if (!stage.getFileName().toString().matches("server-[a-zA-Z0-9-]+")
                || !stage.toAbsolutePath().normalize().startsWith(root.toAbsolutePath().normalize())
                || !stage.toRealPath(LinkOption.NOFOLLOW_LINKS).startsWith(root.toRealPath()))
            throw new IOException("Invalid temporary toolchain stage");
        try (var paths = Files.walk(stage)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
        }
    }
}
