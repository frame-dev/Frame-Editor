package ch.framedev.extensions.dart;
import ch.framedev.extensions.*;
import java.util.List;
public final class LanguageExtension implements FrameExtension {
    public String id(){return "frame.dart";}
    public String name(){return "Dart Language Support";}
    public void activate(ExtensionContext context) {
        context.registerLanguageServer("dart",List.of("dart","language-server","--protocol=lsp"));
        context.registerCommand("install-dart","Install or configure dart server",()->context.openLanguageExtensions("dart"));
    }
}
