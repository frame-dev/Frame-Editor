package ch.framedev.extensions.csharp;

import ch.framedev.extensions.ProjectRunner;
import ch.framedev.extensions.ExtensionContext;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.regex.Pattern;

final class DotnetRunner implements ProjectRunner {
    private final ExtensionContext context;
    DotnetRunner(){this(null);}
    DotnetRunner(ExtensionContext context){this.context=context;}
    private Path debugger(Tools tools)throws Exception{
        try{return tools.executable("netcoredbg");}
        catch(NoSuchFileException missing){
            if(context==null)throw missing;
            if(tools.cancelled())throw new InterruptedException("Debug preparation cancelled");
            return NetCoreDbgArtifacts.install(context);
        }
    }
    static Path project(Request request)throws IOException{
        if(!request.target().isBlank()){
            Path path=request.projectDirectory().resolve(request.target()).normalize();
            if(!Files.isRegularFile(path)||!path.getFileName().toString().endsWith(".csproj"))throw new IOException("Runner target must be a .csproj project file");
            return path;
        }
        for(Path directory=request.source().getParent();directory!=null;directory=directory.getParent()){
            try(var children=Files.list(directory)){
                var matches=children.filter(Files::isRegularFile).filter(p->p.getFileName().toString().endsWith(".csproj")).limit(2).toList();
                if(matches.size()==1)return matches.getFirst();
                if(matches.size()>1)throw new IOException("Multiple .csproj files; choose a project in Run configurations");
            }
            if(directory.equals(request.projectDirectory()))break;
        }
        throw new IOException("No .csproj found; choose a project in Run configurations");
    }
    static Plan tests(Request request,Tools tools)throws Exception{
        Path project=project(request);
        if(!project.toRealPath().startsWith(request.projectDirectory().toRealPath()))throw new IOException("Choose a test project in the open workspace");
        String model=Files.readString(project);
        if(!Pattern.compile("(?i)<IsTestProject>\\s*true\\s*</IsTestProject>|Microsoft.NET.Test.Sdk|MSTest.Sdk").matcher(model).find())throw new IOException("No explicit .NET test SDK or IsTestProject marker found; select a configured test project");
        return new Plan(List.of(new Command(project.getParent(),List.of(tools.executable("dotnet").toString(),"test",project.toString()),request.environment())));
    }
    @Override public Descriptor descriptor(){
        return new Descriptor(List.of(new ProjectType("dotnet-project",".NET project",List.of("*.csproj","*.sln","*.slnx"))),
                List.of(new ConfigTemplate("dotnet-default","Auto-detect .NET project","",List.of(),Map.of(),"")));
    }
    @Override public Plan prepare(Request request,Tools tools)throws Exception{
        String dotnet=tools.executable("dotnet").toString();
        Path project=project(request), root=project.getParent();
        var commands=new ArrayList<Command>();
        var args=new ArrayList<String>();
        switch(request.mode()){
            case BUILD -> args.addAll(List.of(dotnet,"build",project.toString()));
            case RUN -> {
                args.addAll(List.of(dotnet,"run","--project",project.toString()));
                if(!request.arguments().isEmpty()){args.add("--");args.addAll(request.arguments());}
            }
            case DEBUG -> {
                Path debugger=debugger(tools);
                Path output=root.resolve("bin/frame-debug");
                String assembly=project.getFileName().toString().replaceFirst("\\.csproj$","");
                var match=Pattern.compile("<AssemblyName>\\s*([^<]+)\\s*</AssemblyName>").matcher(Files.readString(project));
                if(match.find())assembly=match.group(1).strip();
                if(!assembly.matches("[A-Za-z0-9_.-]+"))throw new IOException("Cannot determine a literal .NET assembly name");
                commands.add(new Command(root,List.of(dotnet,"build",project.toString(),"-c","Debug","-o",output.toString()),request.environment()));
                args.addAll(List.of(debugger.toString(),"--interpreter=cli","--",dotnet,output.resolve(assembly+".dll").toString()));
                args.addAll(request.arguments());
            }
        }
        commands.add(new Command(request.mode()==Mode.BUILD?root:request.runDirectory(root),args,request.environment()));
        return new Plan(commands);
    }
}
