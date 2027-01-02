package ch.framedev.extensions.csharp;
import ch.framedev.extensions.*;
import java.util.List;
public final class LanguageExtension implements FrameExtension {
    public String id(){return "frame.csharp";}
    public String name(){return "Csharp Language Support";}
    public void activate(ExtensionContext context) {
        context.registerProjectRunner("csharp",".NET",java.util.EnumSet.allOf(ProjectRunner.Mode.class),new DotnetRunner(context));
        context.registerProjectTestRunner("dotnet-test","csharp",".NET project tests (dotnet test)",DotnetRunner::tests);
        context.registerLanguageServer("csharp",List.of("csharp-ls"));
        try{if(context.capabilities().supports("languages.project-packages",1))
            context.registerCommand("nuget-packages","C#: NuGet packages and restore…",()->context.openProjectPackages("csharp"));
        }catch(NoSuchMethodError olderApi){ /* Keep the legacy language provider active. */ }
        context.registerCommand("install-csharp","Install or configure csharp server",()->context.openLanguageExtensions("csharp"));
    }
}
