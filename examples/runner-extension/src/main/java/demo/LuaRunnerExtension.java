package demo;
import ch.framedev.extensions.*;
import java.util.*;
public final class LuaRunnerExtension implements FrameExtension {
    public String id(){return "demo.lua-runner";}
    public String name(){return "Sample Lua Runner";}
    public void activate(ExtensionContext context){
        context.registerProjectRunner("lua","Sample Lua Runner",EnumSet.of(ProjectRunner.Mode.RUN,ProjectRunner.Mode.BUILD),(request,tools)->{
            if(tools.cancelled())throw new InterruptedException();
            var args=new ArrayList<String>();
            boolean build=request.mode()==ProjectRunner.Mode.BUILD;
            args.add(tools.executable(build?"luac":"lua").toString());
            if(build)args.add("-p");
            args.add(request.source().toString());
            if(!build)args.addAll(request.arguments());
            return new ProjectRunner.Plan(List.of(new ProjectRunner.Command(request.runDirectory(request.source().getParent()),args,request.environment())));
        });
    }
}
