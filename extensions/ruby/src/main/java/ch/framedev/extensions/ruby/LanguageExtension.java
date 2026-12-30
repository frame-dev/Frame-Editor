package ch.framedev.extensions.ruby;
import ch.framedev.extensions.*;
import java.util.List;
public final class LanguageExtension implements FrameExtension {
    public String id(){return "frame.ruby";}
    public String name(){return "Ruby Language Support";}
    public void activate(ExtensionContext context) {
        context.registerLanguageServer("ruby",List.of("ruby-lsp"));
        context.registerCommand("install-ruby","Install or configure ruby server",()->context.openLanguageExtensions("ruby"));
    }
}
