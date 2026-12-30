package ch.framedev.config;

import ch.framedev.extensions.ExtensionContext.ManagedArtifact;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

/** Pinned CPython portable builds from the upstream Astral python-build-standalone release. */
public final class ManagedPython {
    private ManagedPython() {}
    public static final String VERSION = "3.13.18";
    public static final String RELEASE = "20261215";
    private static final String UPSTREAM = "https://github.com/astral-sh/python-build-standalone/releases/download/" + RELEASE + "/";
    private static ManagedArtifact artifact(String os,String arch,String triple,String digest) {
        return new ManagedArtifact(os,arch,UPSTREAM+"cpython-"+VERSION+"%2B"+RELEASE+"-"+triple+"-install_only.tar.gz",
                digest,os.equals("windows")?"python/python.exe":"python/bin/python3.13");
    }
    // SHA-256 values published on the official upstream GitHub release asset objects.
    public static final List<ManagedArtifact> ARTIFACTS = List.of(
            artifact("windows","x64","x86_64-pc-windows-msvc","92289fa6f7d1a60d0f2d16518af4e18061a6a2f9408876ff8b74a7c7e87c212b"),
            artifact("windows","arm64","aarch64-pc-windows-msvc","e36888ad39fc06a8ef6f4b1920aae0efd90a75ce189c8e4b60c7d9c90d78c0a9"),
            artifact("macos","x64","x86_64-apple-darwin","7acd7e68e2acfc14a3ef90b9b542083a098cd2a34372827cc3169482b7516391"),
            artifact("macos","arm64","aarch64-apple-darwin","181427362c2020b901e316118aecf7f1c8960a5cba34981c597e2dde35b01793"),
            artifact("linux","x64","x86_64-unknown-linux-gnu","f047c0214cc4e037b2189b0d48be9e499bb51d8342fe981d4584b2e1414f9740"),
            artifact("linux","arm64","aarch64-unknown-linux-gnu","afa942232391bfac4d2be350fc27cb5d9cff324ec3f1e6c512d7d3d9d59d8737"));
    private static Path location() { return ManagedToolDownloads.toolsRoot().resolve("managed-python"); }
    public static Path available() {
        return ManagedToolDownloads.select(ARTIFACTS).map(a->ManagedToolDownloads.available(a,location())).orElse(null);
    }
    public static Path install() throws Exception {
        if(javax.swing.SwingUtilities.isEventDispatchThread())throw new IllegalStateException("Install Python in background");
        var a=ManagedToolDownloads.select(ARTIFACTS).orElseThrow(()->new IOException("No managed Python for this platform"));
        Path interpreter=ManagedToolDownloads.install(a,location());
        var validated=PythonInterpreters.validate(location(),interpreter,"Frame-managed Python "+VERSION);
        if(!validated.usable())throw new IOException(validated.problem());
        return interpreter;
    }

    /** Explicitly create a new project-local environment, preserving all existing files. */
    public static Path createEnvironment(Path project,String name,Path basePython) throws Exception {
        if(javax.swing.SwingUtilities.isEventDispatchThread())throw new IllegalStateException("Create Python environment in background");
        if(project==null||!Files.isDirectory(project))throw new IOException("Open a project folder first");
        if(name==null||!name.matches("[A-Za-z0-9._-]+")||name.equals(".")||name.equals(".."))
            throw new IOException("Choose a simple new environment folder name, for example .venv-frame");
        Path root=project.toRealPath();
        Path folder=root.resolve(name);
        if(Files.exists(folder,LinkOption.NOFOLLOW_LINKS))
            throw new IOException("Environment folder already exists: "+folder+". Choose a different name; existing environments are never replaced.");
        var base=PythonInterpreters.validate(root,basePython,"Base interpreter");
        if(!base.usable())throw new IOException(base.problem());
        // Create the new directory atomically, so another process cannot race the preflight.
        Files.createDirectory(folder);
        Process p=null;
        try {
            p=new ProcessBuilder(base.executable().toString(),"-I","-m","venv","--copies",folder.toString())
                    .directory(root.toFile()).redirectErrorStream(true).start();
            Process running=p;
            var output=new FutureTask<String>(()->{
                var capture=new java.io.ByteArrayOutputStream();
                byte[] buffer=new byte[4096];
                try(var in=running.getInputStream()){
                    for(int n;(n=in.read(buffer))>=0;) if(capture.size()<8192)
                        capture.write(buffer,0,Math.min(n,8192-capture.size()));
                }
                return capture.toString(java.nio.charset.StandardCharsets.UTF_8);
            });
            Thread.startVirtualThread(output);
            if(!p.waitFor(120,TimeUnit.SECONDS))throw new IOException("Virtual environment creation timed out");
            if(p.exitValue()!=0)throw new IOException(output.get(3,TimeUnit.SECONDS).strip());
            var interpreter=PythonInterpreters.environmentExecutable(folder);
            var check=PythonInterpreters.validate(root,interpreter,name);
            if(!check.usable())throw new IOException(check.problem());
            return interpreter;
        }catch(Exception error){
            throw new IOException("Could not create "+folder+". Its new files were preserved; choose another folder or inspect this one. "+error.getMessage(),error);
        }finally{
            if(p!=null&&p.isAlive()){
                p.descendants().forEach(ProcessHandle::destroyForcibly);
                p.destroyForcibly();
            }
        }
    }
}
