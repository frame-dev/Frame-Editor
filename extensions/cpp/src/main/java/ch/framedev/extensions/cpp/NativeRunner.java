package ch.framedev.extensions.cpp;

import ch.framedev.extensions.ProjectRunner;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.regex.Pattern;

final class NativeRunner implements ProjectRunner {
    private static Path executable(Tools tools,String... names)throws IOException{
        for(String name:names)try{return tools.executable(name);}catch(IOException ignored){}
        throw new IOException("Install or configure one of: "+String.join(", ",names));
    }
    private static Path cmakeRoot(Request request){
        if(request.source().startsWith(request.projectDirectory())&&Files.isRegularFile(request.projectDirectory().resolve("CMakeLists.txt")))return request.projectDirectory();
        for(Path p=request.source().getParent();p!=null;p=p.getParent()){
            if(Files.isRegularFile(p.resolve("CMakeLists.txt")))return p;
            if(p.equals(request.projectDirectory()))break;
        }
        return null;
    }
    private static String target(Request request,Path root)throws IOException{
        if(!request.target().isBlank()){
            if(!request.target().matches("[A-Za-z0-9_.+-]+"))throw new IOException("Invalid CMake target");
            return request.target();
        }
        String cmake=Files.readString(root.resolve("CMakeLists.txt")).replaceAll("(?m)#.*$","");
        var matcher=Pattern.compile("(?i)\\badd_executable\\s*\\(\\s*([A-Za-z0-9_.+-]+)").matcher(cmake);
        var targets=new LinkedHashSet<String>();
        while(matcher.find())targets.add(matcher.group(1));
        if(targets.size()!=1)throw new IOException("Choose the CMake executable target in Run configurations");
        return targets.iterator().next();
    }
    static Plan tests(Request request,Tools tools)throws Exception{
        Path root=cmakeRoot(request);
        if(root==null)throw new IOException("CTest requires a CMake project with registered tests");
        if(!root.toRealPath().startsWith(request.projectDirectory().toRealPath()))throw new IOException("Choose a CMake project in the open workspace");
        var buildRequest=new Request(Mode.BUILD,request.projectDirectory(),request.source(),request.language(),"",List.of(),request.environment(),null);
        var steps=new ArrayList<>(new NativeRunner().prepare(buildRequest,tools).commands());
        steps.add(new Command(root,List.of(tools.executable("ctest").toString(),"--test-dir",root.resolve("build/frame-editor").toString(),"-C","Debug","--output-on-failure","--no-tests=error"),request.environment()));
        return new Plan(steps);
    }
    @Override public Descriptor descriptor(){
        return new Descriptor(List.of(new ProjectType("cmake-project","CMake project",List.of("CMakeLists.txt"))),
                List.of(new ConfigTemplate("native-default","Auto-detect CMake or standalone source","",List.of(),Map.of(),"")));
    }
    @Override public Plan prepare(Request request,Tools tools)throws Exception{
        boolean windows=java.io.File.separatorChar=='\\';
        Path cmake=cmakeRoot(request), root=cmake==null?request.source().getParent():cmake;
        Path build=root.resolve("build/frame-editor");
        Path binary;
        var commands=new ArrayList<Command>();
        if(cmake!=null){
            String cm=tools.executable("cmake").toString();
            Path output=build.resolve("bin");
            var configure=new ArrayList<>(List.of(cm,"-S",root.toString(),"-B",build.toString(),
                    "-DCMAKE_BUILD_TYPE=Debug","-DCMAKE_EXPORT_COMPILE_COMMANDS=ON","-DCMAKE_RUNTIME_OUTPUT_DIRECTORY="+output,
                    "-DCMAKE_RUNTIME_OUTPUT_DIRECTORY_DEBUG="+output));
            if(windows&&!Files.isRegularFile(build.resolve("CMakeCache.txt"))
                    &&!request.environment().containsKey("CMAKE_GENERATOR")&&System.getenv("CMAKE_GENERATOR")==null
                    &&!request.environment().containsKey("CMAKE_TOOLCHAIN_FILE")&&System.getenv("CMAKE_TOOLCHAIN_FILE")==null){
                try{
                    Path make=tools.executable("mingw32-make");
                    configure.addAll(List.of("-G","MinGW Makefiles","-DCMAKE_MAKE_PROGRAM="+make));
                }catch(IOException ignored){ /* Respect the CMake platform default. */ }
            }
            commands.add(new Command(root,configure,request.environment()));
            var buildArgs=new ArrayList<>(List.of(cm,"--build",build.toString(),"--config","Debug"));
            if(request.mode()==Mode.BUILD&&request.target().isBlank()){commands.add(new Command(root,buildArgs,request.environment()));return new Plan(commands);}
            String target=target(request,root);
            buildArgs.addAll(List.of("--target",target));
            commands.add(new Command(root,buildArgs,request.environment()));
            binary=output.resolve(target+(windows?".exe":""));
        }else{
            if(!request.target().isBlank())throw new IOException("Target selection requires a CMake project");
            if(tools.cancelled())throw new InterruptedException("Runner cancelled");
            Files.createDirectories(build);
            String name=request.source().getFileName().toString().replaceFirst("\\.[^.]+$","");
            binary=build.resolve(name+(windows?".exe":""));
            boolean c=request.language().equals("c");
            String compiler=(c?executable(tools,"gcc","clang","cc"):executable(tools,"g++","clang++","c++")).toString();
            commands.add(new Command(root,List.of(compiler,"-g",request.source().toString(),"-o",binary.toString()),request.environment()));
        }
        if(request.mode()!=Mode.BUILD){
            var args=new ArrayList<String>();
            if(request.mode()==Mode.DEBUG){
                Path debugger=executable(tools,"gdb","lldb");
                args.add(debugger.toString());
                args.add(debugger.getFileName().toString().toLowerCase(Locale.ROOT).startsWith("lldb")?"--":"--args");
            }
            args.add(binary.toString());args.addAll(request.arguments());
            commands.add(new Command(request.runDirectory(root),args,request.environment()));
        }
        return new Plan(commands);
    }
}
