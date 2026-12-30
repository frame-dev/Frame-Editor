package ch.framedev.extensions.rust;
import ch.framedev.extensions.*;
import java.util.List;
public final class LanguageExtension implements FrameExtension {
    public String id(){return "frame.rust";}
    public String name(){return "Rust Language Support";}
    public void activate(ExtensionContext context) {
        context.registerLanguageServer("rust",List.of("rust-analyzer"));
        context.registerCommand("install-rust","Install or configure rust server",()->context.openLanguageExtensions("rust"));
    }
}
