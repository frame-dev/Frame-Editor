package ch.framedev.config;

import ch.framedev.extensions.ExtensionContext.ManagedArtifact;
import java.util.List;
import java.util.Locale;

/** Pinned, platform-checked artifacts from upstream releases.
 * SHA-256 values are the official release asset digests, or computed from the
 * upstream download where GitHub did not provide a digest (Taplo, Kotlin).
 */
public final class NativeServerCatalog {
    private NativeServerCatalog() {}

    public static List<ManagedArtifact> artifacts(String language) {
        if (language == null) return List.of();
        return switch (language.toLowerCase(Locale.ROOT)) {
            case "markdown" -> MARKSMAN;
            case "lua" -> LUA;
            case "rust" -> RUST;
            case "c", "cpp", "c++" -> CLANGD;
            case "toml" -> TAPLO;
            case "kotlin" -> KOTLIN;
            case "zig" -> ZIG;
            default -> List.of();
        };
    }

    private static ManagedArtifact asset(String repo, String tag, String os, String arch,
                                         String name, String sha, String exe) {
        return new ManagedArtifact(os, arch, "https://github.com/" + repo + "/releases/download/"
                + tag + "/" + name, sha.toLowerCase(Locale.ROOT), exe);
    }

    private static ManagedArtifact marksman(String os, String arch, String name, String sha) {
        return asset("artempyanykh/marksman", "2026-12-18", os, arch, name, sha, name);
    }
    private static final List<ManagedArtifact> MARKSMAN = List.of(
            marksman("windows", "x64", "marksman.exe", "549108489d30436c98e8a565707d8eea339375ad72b54109209b1d3e19398ae1"),
            marksman("linux", "x64", "marksman-linux-x64", "17fefa47545f798cea8b92fe28a4a1e12c9bde016035c0f040a9cca363ca2f84"),
            marksman("linux", "arm64", "marksman-linux-arm64", "63ee15f8e766cdc1dc9546a15755077af7adf02b46777eb3b579e9ad1b79e7d0"),
            marksman("macos", "any", "marksman-macos", "d4ac666180fa1489ac2a9018e0a767cea07805c0ffcb45890477abb4db66b7ab"));

    private static ManagedArtifact lua(String os, String arch, String suffix, String sha) {
        return asset("LuaLS/lua-language-server", "3.19.4", os, arch,
                "lua-language-server-3.19.4-" + suffix, sha,
                "bin/lua-language-server" + (os.equals("windows") ? ".exe" : ""));
    }
    private static final List<ManagedArtifact> LUA = List.of(
            lua("windows", "x64", "win32-x64.zip", "2e4c5e5bf7c0efc88af194c16e5defe2bda684ed9c26bdcdfeb8408ca889e95c"),
            lua("linux", "x64", "linux-x64.tar.gz", "a43117ea088ff99c5b312e57c2d491d5fe4d31c9014550778d95aee1e356a558"),
            lua("linux", "arm64", "linux-arm64.tar.gz", "daf2d6378fb77f33276918503e2bef365c68f5b53961e0a6a66ae22657340e6d"),
            lua("macos", "x64", "darwin-x64.tar.gz", "3072a274b6b912a3b5c683d908f54d25be24b09df89a2f4eef39376766087bd4"),
            lua("macos", "arm64", "darwin-arm64.tar.gz", "989887857042ee424e0685f2c75cf0081e4e939a56ffcbac4b4a393988066993"));

    private static ManagedArtifact rust(String os, String arch, String name, String sha) {
        String exe = name.endsWith(".zip") ? "rust-analyzer.exe" : name.substring(0, name.length() - 3);
        return asset("rust-lang/rust-analyzer", "2026-12-28", os, arch, name, sha, exe);
    }
    private static final List<ManagedArtifact> RUST = List.of(
            rust("windows", "x64", "rust-analyzer-x86_64-pc-windows-msvc.zip", "905b2203b3160fa88dcac0e10e69d9eb08b5827596bdd15d907f8740769c2849"),
            rust("windows", "arm64", "rust-analyzer-aarch64-pc-windows-msvc.zip", "0fc00ed1e48e3f566133541b0b4a2f98091d7a1b0f16668e2e575683f4e86d03"),
            rust("linux", "x64", "rust-analyzer-x86_64-unknown-linux-gnu.gz", "2611c78a21cddfc3f7e8755783b1d984b81f4cf23f5cfec70a4f3a0378429578"),
            rust("linux", "arm64", "rust-analyzer-aarch64-unknown-linux-gnu.gz", "8c44f363581353a47fe8d8f200548ee98526015c9e0d9e40480ef83a434c4a77"),
            rust("macos", "x64", "rust-analyzer-x86_64-apple-darwin.gz", "5111c8b7c93dffe7e0f6243c8b20ce2991bca8eefd3f2991750be56729fb0444"),
            rust("macos", "arm64", "rust-analyzer-aarch64-apple-darwin.gz", "556215a084e400e6deb987b8709af36ccc06813c48188e417806e617a211eb44"));

    // Linux and Windows artifacts are x64 only; the release workflow sets both
    // x86_64 and arm64 in CMAKE_OSX_ARCHITECTURES for the macOS universal artifact.
    private static ManagedArtifact clangd(String os, String arch, String platform, String sha) {
        return asset("clangd/clangd", "23.1.0", os, arch, "clangd-" + platform + "-23.1.0.zip",
                sha, "clangd_23.1.0/bin/clangd" + (os.equals("windows") ? ".exe" : ""));
    }
    private static final List<ManagedArtifact> CLANGD = List.of(
            clangd("windows", "x64", "windows", "23412a240756a162e7b98a282f36aa2a23a88db5ce16a0cbc4fef7253768c810"),
            clangd("linux", "x64", "linux", "e53b1a96196095faedb7642cf64964f7fb9ad4a0c1f00dd2c172a3d9dcbafdfd"),
            clangd("macos", "any", "mac", "1082e6638223b785ca2daf0939f13afcd0bb95c84ee9a4bbaff4745365159253"));

    private static ManagedArtifact taplo(String os, String arch, String name, String sha) {
        String exe = name.endsWith(".zip") ? "taplo.exe" : name.substring(0, name.length() - 3);
        return asset("tamasfe/taplo", "0.10.0", os, arch, name, sha, exe);
    }
    private static final List<ManagedArtifact> TAPLO = List.of(
            taplo("windows", "x64", "taplo-windows-x86_64.zip", "1615EED140039BD58E7089109883B1C434DE5D6DE8F64A993E6E8C80CA57BDF9"),
            taplo("windows", "arm64", "taplo-windows-aarch64.zip", "65A50C5D3B78F6014E6BC6D64EB6DC1D4992BC236589C9BB29E5609FC3454674"),
            taplo("linux", "x64", "taplo-linux-x86_64.gz", "8FE196B894CCF9072F98D4E1013A180306E17D244830B03986EE5E8EABEB6156"),
            taplo("linux", "arm64", "taplo-linux-aarch64.gz", "033681D01EEC8376C3FD38FA3703C79316F5E14BB013D859943B60A07BCCDCC3"),
            taplo("macos", "x64", "taplo-darwin-x86_64.gz", "898122CDE3A0B1CD1CBC2D52D3624F23338218C91B5DDB71518236A4C2C10EF2"),
            taplo("macos", "arm64", "taplo-darwin-aarch64.gz", "713734314C3E71894B9E77513C5349835EEFBD52908445A0D73B0C7DC469347D"));

    private static ManagedArtifact kotlin(String os) {
        return asset("fwcd/kotlin-language-server", "1.3.13", os, "any", "server.zip",
                "4FE7D71D087B307C7869036171BD9D8C6A4284CD7C25B89098B0A24EB2D9B6D2",
                "server/bin/kotlin-language-server" + (os.equals("windows") ? ".bat" : ""));
    }
    private static final List<ManagedArtifact> KOTLIN = List.of(kotlin("windows"), kotlin("linux"), kotlin("macos"));

    private static ManagedArtifact zig(String os, String arch, String name, String sha) {
        return asset("zigtools/zls", "0.17.1", os, arch, name, sha,
                os.equals("windows") ? "zls.exe" : "zls");
    }
    private static final List<ManagedArtifact> ZIG = List.of(
            zig("windows", "x64", "zls-x86_64-windows.zip", "4944ca5a49d77f9728ed3e30eb052e91e102daab4f70c8a2399e12fabe86533f"),
            zig("windows", "arm64", "zls-aarch64-windows.zip", "771b36aafadad3ce756b7c58e622b8ecbb04700e39f8b9a86a7e65ee2be6d4f5"),
            zig("linux", "x64", "zls-x86_64-linux.tar.xz", "ea33f60cf1dc01bffd8c3894ebbef1979268b4e3377851fa1beb5366d369c183"),
            zig("linux", "arm64", "zls-aarch64-linux.tar.xz", "b3db1b59665c43843dd903c8212c325e140892cb61c474b36745e41129ed5ccc"),
            zig("macos", "x64", "zls-x86_64-macos.tar.xz", "66e6112111b96595c99798560afae25850eaaa0a8537535446c568e6303940ff"),
            zig("macos", "arm64", "zls-aarch64-macos.tar.xz", "0ffc17bb6192f510f44d0b3a9422928fce3845cf9160f9a4030bf1ddcc8fb459"));
}
