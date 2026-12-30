package ch.framedev.extensions.toml;
import ch.framedev.extensions.*;
import java.util.List;
public final class LanguageExtension implements FrameExtension {
    public String id(){return "frame.toml";}
    public String name(){return "Toml Language Support";}
    public void activate(ExtensionContext context) {
        context.registerLanguageServer("toml",List.of("taplo","lsp","stdio"));
        context.registerCommand("install-toml","Install or configure toml server",()->context.openLanguageExtensions("toml"));
    }
}
