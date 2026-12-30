package ch.framedev.extensions.lua;
import ch.framedev.extensions.*;
import java.util.List;
public final class LanguageExtension implements FrameExtension {
    public String id(){return "frame.lua";}
    public String name(){return "Lua Language Support";}
    public void activate(ExtensionContext context) {
        context.registerLanguageServer("lua",List.of("lua-language-server"));
        context.registerCommand("install-lua","Install or configure lua server",()->context.openLanguageExtensions("lua"));
    }
}
