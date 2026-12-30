package demo;

import ch.framedev.extensions.*;
import java.nio.file.Path;
import java.util.*;
import java.util.regex.Pattern;

public final class LuaRunnerExtension implements FrameExtension {
    private static final Pattern ERROR = Pattern.compile("(?:^|\\n)(?:[^\\r\\n]*?[/\\\\])?luac(?:\\.exe)?:\\s*(.+?):(\\d+):\\s*([^\\r\\n]+)");
    public String id(){return "demo.lua-runner";}
    public String name(){return "Sample Lua Runner";}
    public void activate(ExtensionContext context){
        context.registerProjectRunner("lua","Sample Lua Runner",EnumSet.of(ProjectRunner.Mode.RUN,ProjectRunner.Mode.BUILD),
                new ProjectRunner() {
            @Override public Descriptor descriptor(){
                return new Descriptor(List.of(new ProjectType("lua-project","Lua script project",List.of("*.lua","*.rockspec"))),
                        List.of(new ConfigTemplate("script","Lua script with an argument","",List.of("hello"),Map.of(),".")));
            }
            @Override public Plan prepare(Request request,Tools tools)throws Exception{
                if(tools.cancelled())throw new InterruptedException();
                var args=new ArrayList<String>();
                boolean build=request.mode()==Mode.BUILD;
                args.add(tools.executable(build?"luac":"lua").toString());
                if(build)args.add("-p");
                args.add(request.source().toString());
                if(!build)args.addAll(request.arguments());
                return new Plan(List.of(new Command(request.runDirectory(request.source().getParent()),args,request.environment())));
            }
            @Override public List<Diagnostic> onEvent(Event event){
                // The terminal remains the authoritative output. Parse only recognizable compiler errors.
                if(event.phase()!=Phase.OUTPUT||event.request().mode()!=Mode.BUILD)return List.of();
                var result=new ArrayList<Diagnostic>();
                var matches=ERROR.matcher(event.text());
                while(matches.find())try {
                    Path file=Path.of(matches.group(1).strip());
                    result.add(new Diagnostic(file,Integer.parseInt(matches.group(2)),1,Severity.ERROR,matches.group(3).strip()));
                } catch(IllegalArgumentException invalid) { /* Ignore malformed output. */ }
                return result;
            }
        });
    }
    // No unmanaged processes or long-lived resources: the host owns the registered runner.
}
