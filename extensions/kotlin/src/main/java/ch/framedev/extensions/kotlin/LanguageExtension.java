package ch.framedev.extensions.kotlin;
import ch.framedev.extensions.*;
import java.util.List;
public final class LanguageExtension implements FrameExtension {
    public String id(){return "frame.kotlin";}
    public String name(){return "Kotlin Language Support";}
    public void activate(ExtensionContext context) {
        context.registerLanguageServer("kotlin",List.of("kotlin-language-server"));
        context.registerCommand("install-kotlin","Install or configure kotlin server",()->context.openLanguageExtensions("kotlin"));
    }
}
