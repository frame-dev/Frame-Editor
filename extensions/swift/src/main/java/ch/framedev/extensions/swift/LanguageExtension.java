package ch.framedev.extensions.swift;
import ch.framedev.extensions.*;
import java.util.List;
public final class LanguageExtension implements FrameExtension {
    public String id(){return "frame.swift";}
    public String name(){return "Swift Language Support";}
    public void activate(ExtensionContext context) {
        context.registerLanguageServer("swift",List.of("sourcekit-lsp"));
        context.registerCommand("install-swift","Install or configure swift server",()->context.openLanguageExtensions("swift"));
    }
}
