package ch.framedev.extensions.shell;
import ch.framedev.extensions.*;
import java.util.List;
public final class LanguageExtension implements FrameExtension {
    public String id(){return "frame.shell";}
    public String name(){return "Shell Language Support";}
    public void activate(ExtensionContext context) {
        context.registerNpmLanguageServer("shellscript",List.of("bash-language-server","start"),List.of("bash-language-server@5.8.1"));
        context.registerCommand("install-shellscript","Install or configure shellscript server",()->context.openLanguageExtensions("shellscript"));
    }
}
