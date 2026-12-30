package ch.framedev.extensions.zig;
import ch.framedev.extensions.*;
import java.util.List;
public final class LanguageExtension implements FrameExtension {
    public String id(){return "frame.zig";}
    public String name(){return "Zig Language Support";}
    public void activate(ExtensionContext context) {
        context.registerLanguageServer("zig",List.of("zls"));
        context.registerCommand("install-zig","Install or configure zig server",()->context.openLanguageExtensions("zig"));
    }
}
