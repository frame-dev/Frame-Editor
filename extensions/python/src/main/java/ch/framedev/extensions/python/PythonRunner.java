package ch.framedev.extensions.python;

import ch.framedev.extensions.ProjectRunner;
import java.nio.file.*;
import java.util.*;

final class PythonRunner implements ProjectRunner {
    @Override public Plan prepare(Request request,Tools tools)throws Exception{
        Path interpreter=tools.pythonInterpreter(request.projectDirectory(),request.source());
        Path source=request.source();
        Path root=source.getParent();
        for(Path p=root;p!=null&&p.startsWith(request.projectDirectory());p=p.getParent()){
            if(Files.isRegularFile(p.resolve("pyproject.toml"))||Files.isRegularFile(p.resolve("setup.py"))
                    ||Files.isRegularFile(p.resolve("requirements.txt"))){root=p;break;}
        }
        var args=new ArrayList<String>();args.add(interpreter.toString());
        if(request.mode()==Mode.BUILD)args.addAll(List.of("-m","py_compile"));
        if(request.mode()==Mode.DEBUG)args.addAll(List.of("-m","pdb"));
        args.add(source.toString());
        if(request.mode()!=Mode.BUILD)args.addAll(request.arguments());
        return new Plan(List.of(new Command(request.runDirectory(root),args,request.environment())));
    }
}
