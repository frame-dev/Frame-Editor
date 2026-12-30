package ch.framedev.extensions.codex;
import ch.framedev.extensions.ExtensionContext;
import java.nio.file.Path;
import java.util.*;
final class CodexArtifacts {
    static final String RELEASE="rust-v0.180.0";
    static ExtensionContext.ManagedArtifact artifact(String os,String arch,String triple,String sha) {
        return new ExtensionContext.ManagedArtifact(os,arch,"https://github.com/openai/codex/releases/download/"+RELEASE+"/codex-app-server-package-"+triple+".tar.gz",sha,"bin/codex-app-server"+(os.equals("windows")?".exe":""));
    }
    static final List<ExtensionContext.ManagedArtifact> ALL=List.of(
        artifact("windows","x64","x86_64-pc-windows-msvc","08bea6b41148358cae01a29158ad0019dc5423080c972c6ec5a83a259276a9f4"),
        artifact("windows","arm64","aarch64-pc-windows-msvc","7e1503dc5f50ec1d139ecb082b866bb35b2fe5a685d687ecda8e005782ce761e"),
        artifact("macos","x64","x86_64-apple-darwin","cc067ea3b7eb44755eb0f1bdfd7181189f2f9982aa189924bd3eca27cf958fff"),
        artifact("macos","arm64","aarch64-apple-darwin","7ccbc8fe7dee6e607b6c112327a1462c794f4a494eb3ce5f8d8a2b3764c43588"),
        artifact("linux","x64","x86_64-unknown-linux-musl","16c2e25259ffa3d225efabef97df62222e121c37f0c14e25e08d98d0c1ef6351"),
        artifact("linux","arm64","aarch64-unknown-linux-musl","0b32b8f991453c5fd558e357eead3db600e8933c17d62c206a40e3c7cdcfae88"));
    static Path install(ExtensionContext c)throws Exception{return c.installManagedTool("codex-app-server",ALL);}
    static Optional<Path> available(ExtensionContext c)throws java.io.IOException{return c.availableManagedTool("codex-app-server",ALL);}
}
