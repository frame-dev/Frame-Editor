package ch.framedev.ui;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;

/** Session-only developer artifact state; does not build, install or trust ordinary extensions. */
final class ExtensionDeveloperMode {
    private static final long MAX_ARTIFACT=64L*1024*1024;
    record Review(Path source,String digest,ExtensionMetadata metadata,long size,
                  java.time.Instant builtAt,String profile,UUID session) {}
    private UUID session;
    private String profile;
    private Path snapshot;
    private Review active;
    private final Deque<String> log=new ArrayDeque<>();
    record BuildReview(Path pom,String digest,List<String> command,String profile,UUID session) {
        BuildReview{command=List.copyOf(command);}
    }
    private static final class BuildRun {
        volatile boolean cancelled;
        volatile Process process;
        void cancel(){cancelled=true;var p=process;if(p!=null)stop(p);}
    }
    private BuildRun building;
    private String buildStatus="No build requested";
    String buildStatus(){return buildStatus;}
    boolean building(){return building!=null;}
    BuildReview inspectBuild(Path pom,boolean offline)throws IOException{
        if(!enabled())throw new IOException("Enable developer mode first");
        Path file=pom.toAbsolutePath().normalize();
        if(!"pom.xml".equals(file.getFileName().toString())||!Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS)||Files.size(file)>1024*1024)
            throw new IOException("Select an ordinary Maven pom.xml (up to 1 MiB)");
        var args=new ArrayList<String>();args.add(ch.framedev.config.Runners.executable("mvn").toString());
        args.add("-B");if(offline)args.add("-o");args.addAll(List.of("-DskipTests","package"));
        return new BuildReview(file,ExtensionHost.digest(file),args,profile,session);
    }
    void build(BuildReview review)throws IOException{
        if(!enabled()||!session.equals(review.session())||!profile.equals(review.profile())||building!=null)
            throw new IOException("Developer session changed or a build is already running");
        var current=inspectBuild(review.pom(),review.command().contains("-o"));
        if(!current.equals(review))throw new IOException("Build selection changed; review again");
        var launch=ch.framedev.config.Runners.launchCommand(review.command());
        var run=new BuildRun();building=run;buildStatus="Build running";record("Explicit Maven package started.");
        Thread.ofVirtual().name("extension-developer-build").start(()->{
            String status;
            try{
                if(run.cancelled)return;
                var p=new ProcessBuilder(launch).directory(review.pom().getParent().toFile())
                        .redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start();
                run.process=p;
                try{
                    if(run.cancelled){stop(p);return;}
                    if(!p.waitFor(10,java.util.concurrent.TimeUnit.MINUTES)){stop(p);status="Build timed out (10 minutes)";}
                    else status=p.exitValue()==0?"Build succeeded (exit 0); inspect the output JAR":"Build failed (exit "+p.exitValue()+"); run Maven externally for detailed output";
                }finally{if(p.isAlive())stop(p);}
            }catch(Exception failure){status="Build could not start ("+failure.getClass().getSimpleName()+")";}
            String result=status;
            javax.swing.SwingUtilities.invokeLater(()->{
                if(building!=run||run.cancelled)return;
                building=null;buildStatus=result;record(result+". No JAR loaded automatically.");
            });
        });
    }
    void cancelBuild(){
        var run=building;if(run==null)return;
        building=null;run.cancel();buildStatus="Build cancelled";record("Build cancelled.");
    }
    private static void stop(Process process){
        process.descendants().forEach(ProcessHandle::destroyForcibly);
        process.destroyForcibly();
    }
    boolean enabled(){return session!=null;}
    String profile(){return profile;}
    String activeName(){return snapshot==null?null:snapshot.getFileName().toString();}
    Review active(){return active;}
    String logs(){return String.join("\n",log);}
    void record(String event){
        if(log.size()==60)log.removeFirst();
        log.addLast(java.time.LocalTime.now().withNano(0)+"  "+event);
    }
    void begin(String profile){
        if(enabled())throw new IllegalStateException("Developer mode already enabled");
        session=UUID.randomUUID();this.profile=Objects.requireNonNull(profile);
        log.clear();buildStatus="No build requested";record("Developer mode enabled; no code is trusted.");
    }
    static Review inspect(Path source,String profile,UUID session)throws IOException{
        Path path=source.toAbsolutePath().normalize();
        if(!ExtensionProfiles.safeJar(path.getFileName().toString())||!Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS))
            throw new IOException("Select an ordinary locally built JAR file");
        long size=Files.size(path);
        if(size<1||size>MAX_ARTIFACT)throw new IOException("Developer JAR must be at most 64 MiB");
        String hash=ExtensionHost.digest(path);
        ExtensionHost.checkJar(path);
        var metadata=ExtensionMetadata.read(path);
        if(metadata==null)throw new IOException("Developer JAR requires extension identity and version metadata");
        ExtensionMetadata.requireCompatible(path);
        if(!hash.equals(ExtensionHost.digest(path)))throw new IOException("Artifact changed during inspection; refresh and review again");
        return new Review(path,hash,metadata,size,Files.getLastModifiedTime(path,LinkOption.NOFOLLOW_LINKS).toInstant(),profile,session);
    }
    Review inspect(Path source)throws IOException{
        if(!enabled())throw new IOException("Enable developer mode first");
        return inspect(source,profile,session);
    }
    String status(Path source){
        if(!enabled())return "Developer mode disabled";
        if(source==null)return "Choose a locally built extension JAR";
        try{
            Review current=inspect(source);
            return (active==null?"Artifact ready for review":active.digest().equals(current.digest())&&active.source().equals(current.source())?"Reviewed artifact active":"New build differs; fresh review required")
                    +" | "+current.size()+" bytes | file modified "+current.builtAt();
        }catch(IOException ex){return "Artifact unavailable or incompatible: "+ex.getMessage();}
    }
    Path stage(Review reviewed,String currentProfile)throws IOException{
        if(!enabled()||!session.equals(reviewed.session())||!profile.equals(currentProfile)||!profile.equals(reviewed.profile()))
            throw new IOException("Developer session or profile changed; review again");
        Review now=inspect(reviewed.source());
        if(!now.digest().equals(reviewed.digest())||!now.metadata().equals(reviewed.metadata()))
            throw new IOException("Artifact changed after review; inspect again");
        Path temp=Files.createTempDirectory("frame-extension-dev-");
        Path jar=temp.resolve("developer-test-"+session+".jar");
        try{
            try(var in=Files.newInputStream(now.source(),LinkOption.NOFOLLOW_LINKS);var out=Files.newOutputStream(jar,StandardOpenOption.CREATE_NEW)){
                byte[] bytes=new byte[8192];long total=0;
                for(int n;(n=in.read(bytes))>=0;){total+=n;if(total>MAX_ARTIFACT)throw new IOException("Developer artifact exceeds limit");out.write(bytes,0,n);}
            }
            if(!ExtensionHost.digest(jar).equals(reviewed.digest()))throw new IOException("Artifact changed while creating snapshot; review again");
            ExtensionHost.checkJar(jar);ExtensionMetadata.requireCompatible(jar);
            return jar;
        }catch(IOException|RuntimeException failure){cleanup(jar);throw failure;}
    }
    void activated(Path jar,Review reviewed){snapshot=jar;active=reviewed;record("Activated "+reviewed.metadata().id()+" "+reviewed.metadata().version()+" ("+reviewed.digest().substring(0,12)+").");}
    void unloaded(){
        if(snapshot!=null){cleanup(snapshot);record("Unloaded test extension.");}
        snapshot=null;active=null;
    }
    void end(){cancelBuild();unloaded();session=null;profile=null;record("Developer mode disabled.");}
    static void cleanup(Path jar){
        try{Files.deleteIfExists(jar);Files.deleteIfExists(jar.getParent());}
        catch(IOException ignored){/* Temporary snapshot is never discovered or trusted on startup. */}
    }
}