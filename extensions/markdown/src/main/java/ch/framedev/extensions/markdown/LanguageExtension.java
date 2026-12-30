package ch.framedev.extensions.markdown;
import ch.framedev.extensions.*;
import java.util.List;
public final class LanguageExtension implements FrameExtension {
    public String id(){return "frame.markdown";}
    public String name(){return "Markdown Language Support";}
    public void activate(ExtensionContext context) {
        context.registerLanguageServer("markdown",List.of("marksman","server"));
        context.registerCommand("install-markdown","Install or configure markdown server",()->context.openLanguageExtensions("markdown"));
    }
}
