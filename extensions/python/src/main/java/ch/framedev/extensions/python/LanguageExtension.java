package ch.framedev.extensions.python;
import ch.framedev.extensions.*;
import java.util.List;
public final class LanguageExtension implements FrameExtension {
    public String id(){return "frame.python";}
    public String name(){return "Python Language Support";}
    public void activate(ExtensionContext context) {
        context.registerProjectRunner("python","Python",java.util.EnumSet.allOf(ProjectRunner.Mode.class),new PythonRunner());
        context.registerNpmLanguageServer("python",List.of("pyright-langserver","--stdio"),List.of("pyright@1.1.414"));
        context.registerCommand("install-python","Install or configure python server",()->context.openLanguageExtensions("python"));
    }
}
