package ch.framedev.ui;

import ch.framedev.config.*;
import ch.framedev.extensions.ProjectRunner;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;

/** Disposable fixture probe. Compile with core and official runner artifacts on the classpath. */
public final class RunnerSmoke {
    static final ProjectRunner.Tools TOOLS=new ProjectRunner.Tools(){
        public Path executable(String name)throws java.io.IOException{
            String explicit=System.getProperty("frame.runner.smoke."+name);
            return Runners.executable(explicit==null?name:explicit);
        }
        public Path pythonInterpreter(Path project,Path source)throws java.io.IOException{return executable("python3");}
        public boolean cancelled(){return false;}
    };
    static ProjectRunner runner(String type)throws Exception{
        var ctor=Class.forName(type).getDeclaredConstructor();ctor.setAccessible(true);
        return (ProjectRunner)ctor.newInstance();
    }
    static ProjectRunner.Plan plan(ProjectRunner runner,ProjectRunner.Mode mode,Path root,Path source,String language,String target)throws Exception{
        return runner.prepare(new ProjectRunner.Request(mode,root,source,language,target,List.of(),Map.of("FRAME_RUNNER_PROBE","verified"),null),TOOLS);
    }
    static boolean available(String name){try{TOOLS.executable(name);return true;}catch(Exception ex){return false;}}
    static void missing(String feature,String message){
        if(Arrays.asList(System.getProperty("frame.runner.smoke.require","").split(",")).contains(feature))
            throw new AssertionError("Required runner fixture unavailable: "+feature);
        System.out.println(message);
    }
    static void require(boolean value,String message){if(!value)throw new AssertionError(message);}
    static void run(ProjectRunner.Plan plan)throws Exception{require(RunnerProcess.execute(plan)==0,"Runner process failed");}
    static void debug(ProjectRunner.Plan plan,String commands)throws Exception{
        var steps=plan.commands();
        if(steps.size()>1)run(new ProjectRunner.Plan(steps.subList(0,steps.size()-1)));
        var step=steps.getLast();
        var builder=Platform.process(step.arguments()).directory(step.directory().toFile()).redirectErrorStream(true);
        builder.environment().putAll(step.environment());
        Process process=builder.start();
        process.getOutputStream().write(commands.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        process.getOutputStream().close();
        var output=new java.io.ByteArrayOutputStream();
        Thread reader=Thread.startVirtualThread(()->{try{process.getInputStream().transferTo(output);}catch(Exception ignored){}});
        if(!process.waitFor(30,TimeUnit.SECONDS)){process.destroyForcibly();throw new AssertionError("Debugger fixture timed out");}
        reader.join(2000);
        System.out.println(output);
        require(process.exitValue()==0,"Debugger returned "+process.exitValue());
    }
    /** NetCoreDbg's CLI run is asynchronous; closing stdin immediately aborts the debuggee. */
    static void debugNetCore(ProjectRunner.Plan plan,Path marker)throws Exception{
        var steps=plan.commands();
        if(steps.size()>1)run(new ProjectRunner.Plan(steps.subList(0,steps.size()-1)));
        var step=steps.getLast();
        var builder=Platform.process(step.arguments()).directory(step.directory().toFile()).redirectErrorStream(true);
        builder.environment().putAll(step.environment());
        Process process=builder.start();
        var output = new StringBuffer();
        Thread reader=Thread.startVirtualThread(()->{
            try(var stream=new java.io.InputStreamReader(process.getInputStream(),java.nio.charset.StandardCharsets.UTF_8)){
                char[] chunk=new char[4096];
                for(int n;(n=stream.read(chunk))!=-1;){synchronized(output){output.append(chunk,0,n);if(output.length()>128*1024)output.delete(0,output.length()-128*1024);}}
            }catch(Exception ignored){}
        });
        try{
            var stdin=process.getOutputStream();
            stdin.write("run\n".getBytes(java.nio.charset.StandardCharsets.UTF_8));stdin.flush();
            long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(25);
            while(process.isAlive()&&System.nanoTime()<deadline){
                // Require the actual fixture artifact AND the debugger's successful debuggee exit.
                if(Files.isRegularFile(marker)&&output.toString().contains("stopped, reason: exited, exit-code: 0"))break;
                Thread.sleep(20);
            }
            require(Files.isRegularFile(marker),"NetCoreDbg did not execute fixture: "+output);
            require(output.toString().contains("stopped, reason: exited, exit-code: 0"),"NetCoreDbg did not report a successful debuggee exit: "+output);
            if(process.isAlive()){
                stdin.write("quit\n".getBytes(java.nio.charset.StandardCharsets.UTF_8));stdin.flush();
                stdin.close();
                require(process.waitFor(5,TimeUnit.SECONDS),"NetCoreDbg CLI did not exit");
            }
            require(process.exitValue()==0,"Debugger returned "+process.exitValue());
        }finally{
            if(process.isAlive()){process.descendants().forEach(ProcessHandle::destroyForcibly);process.destroyForcibly();process.waitFor(5,TimeUnit.SECONDS);}
            reader.join(2000);
            System.out.println(output);
        }
    }
    public static void main(String[] args)throws Exception{
        Path root=Files.createTempDirectory("frame-runner-smoke-");
        System.out.println("Disposable runner fixture: "+root);
        if(available("python3")){
            Path dir=Files.createDirectory(root.resolve("python"));
            Path source=Files.writeString(dir.resolve("probe.py"),"from pathlib import Path\nimport os\nPath('marker.txt').write_text(os.environ['FRAME_RUNNER_PROBE'])\n");
            var runner=runner("ch.framedev.extensions.python.PythonRunner");
            run(plan(runner,ProjectRunner.Mode.BUILD,dir,source,"python",""));
            run(plan(runner,ProjectRunner.Mode.RUN,dir,source,"python",""));
            require(Files.readString(dir.resolve("marker.txt")).equals("verified"),"Python output/cwd/env");
            Files.delete(dir.resolve("marker.txt"));
            debug(plan(runner,ProjectRunner.Mode.DEBUG,dir,source,"python",""),"continue\nquit\n");
            require(Files.isRegularFile(dir.resolve("marker.txt")),"Python debugger did not execute script");
            System.out.println("PYTHON BUILD, RUN AND PDB DEBUG VERIFIED");
        }else missing("python","Python not installed: skipped");
        if(available("g++")||available("clang++")){
            Path dir=Files.createDirectory(root.resolve("cpp"));
            Path source=Files.writeString(dir.resolve("probe.cpp"),"#include <fstream>\n#include <cstdlib>\nint main(){std::ofstream(\"marker.txt\") << std::getenv(\"FRAME_RUNNER_PROBE\");}\n");
            var runner=runner("ch.framedev.extensions.cpp.NativeRunner");
            run(plan(runner,ProjectRunner.Mode.RUN,dir,source,"cpp",""));
            require(Files.readString(dir.resolve("marker.txt")).equals("verified"),"C++ marker");
            if(available("gdb")){
                Files.delete(dir.resolve("marker.txt"));
                debug(plan(runner,ProjectRunner.Mode.DEBUG,dir,source,"cpp",""),"set pagination off\nrun\nquit\n");
                require(Files.isRegularFile(dir.resolve("marker.txt")),"GDB did not execute C++ fixture");
                System.out.println("C++ GDB DEBUG VERIFIED");
            }else missing("gdb","GDB not installed: debug integration not exercised");
            if(available("cmake")){
                Files.writeString(dir.resolve("CMakeLists.txt"),"cmake_minimum_required(VERSION 3.20)\nproject(probe LANGUAGES CXX)\nadd_executable(probe probe.cpp)\n");
                Files.deleteIfExists(dir.resolve("marker.txt"));
                run(plan(runner,ProjectRunner.Mode.RUN,dir,source,"cpp","probe"));
                require(Files.isRegularFile(dir.resolve("marker.txt")),"CMake executable did not run");
                System.out.println("CMAKE BUILD AND RUN VERIFIED");
            }else missing("cmake","CMake not installed: integration not exercised");
            System.out.println("C++ STANDALONE BUILD AND RUN VERIFIED");
        }else missing("cpp","Native compiler not installed: skipped");
        if(available("dotnet")){
            var sdk=Platform.process(List.of("dotnet","--version")).redirectErrorStream(true).start();
            String version=new String(sdk.getInputStream().readAllBytes()).strip();
            require(sdk.waitFor()==0,"dotnet version");
            String major=version.split("\\.")[0];
            Path dir=Files.createDirectory(root.resolve("dotnet"));
            Files.writeString(dir.resolve("Probe.csproj"),"<Project Sdk=\"Microsoft.NET.Sdk\"><PropertyGroup><OutputType>Exe</OutputType><TargetFramework>net"+major+".0</TargetFramework></PropertyGroup></Project>");
            Path source=Files.writeString(dir.resolve("Program.cs"),"System.IO.File.WriteAllText(\"marker.txt\",System.Environment.GetEnvironmentVariable(\"FRAME_RUNNER_PROBE\") ?? \"missing\");");
            var runner=runner("ch.framedev.extensions.csharp.DotnetRunner");
            run(plan(runner,ProjectRunner.Mode.BUILD,dir,source,"csharp",""));
            run(plan(runner,ProjectRunner.Mode.RUN,dir,source,"csharp",""));
            require(Files.readString(dir.resolve("marker.txt")).equals("verified"),".NET marker");
            if(available("netcoredbg")){
                Files.delete(dir.resolve("marker.txt"));
                debugNetCore(plan(runner,ProjectRunner.Mode.DEBUG,dir,source,"csharp",""),dir.resolve("marker.txt"));
                require(Files.isRegularFile(dir.resolve("marker.txt")),"NetCoreDbg did not execute fixture");
                System.out.println(".NET CLI DEBUG VERIFIED");
            }else missing("netcoredbg","NetCoreDbg not installed: debug integration not exercised");
            System.out.println(".NET BUILD AND RUN VERIFIED");
        }else missing("dotnet",".NET SDK not installed: skipped");
    }
}
