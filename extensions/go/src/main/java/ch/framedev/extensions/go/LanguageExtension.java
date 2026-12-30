package ch.framedev.extensions.go;
import ch.framedev.extensions.*;
import java.util.List;
public final class LanguageExtension implements FrameExtension {
    public String id(){return "frame.go";}
    public String name(){return "Go Language Support";}
    public void activate(ExtensionContext context) {
        context.registerLanguageServer("go",List.of("gopls"));
        context.registerCommand("install-go","Install or configure go server",()->context.openLanguageExtensions("go"));
    }
}
