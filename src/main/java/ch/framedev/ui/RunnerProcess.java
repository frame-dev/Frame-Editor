package ch.framedev.ui;

import ch.framedev.config.Platform;
import ch.framedev.extensions.ProjectRunner;
import com.google.gson.Gson;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;

/** Runs a prepared, validated sequence in one owned interactive terminal process.
 * Later commands execute only when prior commands exit successfully. */
public final class RunnerProcess {
    record Step(String directory,List<String> arguments,Map<String,String> environment) {}
    private RunnerProcess(){}
    /** Exactly the plans currently owned by this launcher; deleted paths are never
     * retained in the JVM-wide deleteOnExit registry. No directory-wide cleanup. */
    private static final class Stages {
        static final java.util.concurrent.ConcurrentMap<Path,java.util.concurrent.atomic.AtomicBoolean> LIVE =
                new java.util.concurrent.ConcurrentHashMap<>();
        static {
            Runtime.getRuntime().addShutdownHook(new Thread(()->{
                for(Path file:LIVE.keySet())try{Files.deleteIfExists(file);}catch(IOException|RuntimeException ignored){}
            },"Frame runner plan cleanup"));
        }
    }
    static Path stage(ProjectRunner.Plan plan) throws IOException {
        var live=Stages.LIVE; // Install the shared hook before creating an owned file.
        Path file=Files.createTempFile("frame-runner-",".json");
        live.put(file,new java.util.concurrent.atomic.AtomicBoolean());
        try{
            var steps=plan.commands().stream().map(s->new Step(s.directory().toString(),s.arguments(),s.environment())).toList();
            Files.writeString(file,new Gson().toJson(steps));
            return file;
        }catch(IOException|RuntimeException e){discard(file);throw e;}
    }
    static void discardAsync(Path file) {
        if(file!=null)Thread.startVirtualThread(()->discard(file));
    }
    static void discard(Path file) {
        if(file==null)return;
        var deleting=Stages.LIVE.get(file);
        if(deleting==null||!deleting.compareAndSet(false,true))return;
        try{
            for(int attempt=0;attempt<3;attempt++){
                try{Files.deleteIfExists(file);return;}
                catch(IOException|RuntimeException failure){
                    if(attempt<2)try{Thread.sleep(25L*(attempt+1));}
                    catch(InterruptedException ex){Thread.currentThread().interrupt();break;}
                }
            }
            // Do not include the plan, command, environment variables or local path.
            System.err.println("Frame Runner: temporary plan cleanup failed.");
        }finally{Stages.LIVE.remove(file,deleting);}
    }
    static List<String> command(Path file){
        Path javaExec=ch.framedev.config.JdkHomes.javaExecutable(Path.of(System.getProperty("java.home")));
        String cp=Arrays.stream(System.getProperty("java.class.path").split(java.util.regex.Pattern.quote(java.io.File.pathSeparator),-1))
                .map(item->Path.of(item).toAbsolutePath().normalize().toString()).collect(java.util.stream.Collectors.joining(java.io.File.pathSeparator));
        return List.of(javaExec.toString(),"-Duser.home="+System.getProperty("user.home"),"-cp",cp,RunnerProcess.class.getName(),file.toString());
    }
    static int execute(ProjectRunner.Plan plan)throws Exception{
        for(var step:plan.commands()){
            if(!Files.isDirectory(step.directory()))throw new IOException("Runner working directory does not exist: "+step.directory());
            System.out.println("Frame Runner: "+Path.of(step.arguments().getFirst()).getFileName());
            var pb=Platform.process(step.arguments()).directory(step.directory().toFile()).inheritIO();
            pb.environment().putAll(step.environment());
            Process child=pb.start();
            Thread hook=new Thread(()->stop(child));
            Runtime.getRuntime().addShutdownHook(hook);
            int status;
            try{status=child.waitFor();}
            finally{
                if(child.isAlive())stop(child);
                try{Runtime.getRuntime().removeShutdownHook(hook);}catch(IllegalStateException ignored){}
            }
            if(status!=0)return status;
        }
        return 0;
    }
    private static void stop(Process process){
        var descendants=process.descendants().toList();
        for(var child:descendants)if(child.isAlive())child.destroy();
        process.destroy();
        for(var child:descendants)if(child.isAlive())child.destroyForcibly();
        if(process.isAlive())process.destroyForcibly();
    }
    public static void main(String[] args){
        if(args.length!=1){System.err.println("Expected runner plan file");System.exit(2);}
        Path file=Path.of(args[0]);
        try{
            Step[] steps;
            try{steps=new Gson().fromJson(Files.readString(file),Step[].class);}
            finally{Files.deleteIfExists(file);}
            var plan=new ProjectRunner.Plan(Arrays.stream(steps).map(s->new ProjectRunner.Command(Path.of(s.directory()),s.arguments(),s.environment())).toList());
            System.exit(execute(plan));
        }catch(Exception ex){System.err.println("Frame Runner: "+ex.getMessage());System.exit(1);}
    }
}
