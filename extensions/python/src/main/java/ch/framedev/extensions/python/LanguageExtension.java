package ch.framedev.extensions.python;
import ch.framedev.extensions.*;
import java.util.List;
public final class LanguageExtension implements FrameExtension {
    public String id(){return "frame.python";}
    public String name(){return "Python Language Support";}
    public void activate(ExtensionContext context) {
        context.registerProjectRunner("python","Python",java.util.EnumSet.allOf(ProjectRunner.Mode.class),new PythonRunner());
        context.registerNpmLanguageServer("python",List.of("pyright-langserver","--stdio"),List.of("pyright@1.1.414"));
        // Optional 1.0.7 metadata support; retain the original command on older API-1 hosts.
        try {
            if(context.capabilities().supports("commands.metadata",1)){
                Metadata.register(context);return;
            }
        }catch(NoSuchMethodError|NoClassDefFoundError|UnsupportedOperationException unavailable){/* older host */}
        context.registerCommand("install-python","Install or configure python server",()->context.openLanguageExtensions("python"));
    }
    private static final class Metadata {
        static void register(ExtensionContext context){
            context.registerCommand(new ExtensionContext.CommandContribution("install-python",
                    "Install or configure Python server","Open the language server manager for Pyright and Python runtime configuration",
                    "Language Support",List.of("Pyright","Python LSP","Python language server"),
                    ExtensionContext.ActionContext.any(),java.util.Set.of(),null),
                    ()->context.openLanguageExtensions("python"));
        }
    }
}
