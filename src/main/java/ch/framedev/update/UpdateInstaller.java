package ch.framedev.update;

import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.concurrent.TimeUnit;

/** Standalone restart helper: copied outside both images before launching. */
public final class UpdateInstaller {
    private UpdateInstaller() {}

    public static void main(String[] args) throws Exception {
        if (args.length != 5) throw new IllegalArgumentException("Invalid update transaction");
        Path installed=canonicalLeaf(Path.of(args[0]));
        Path stage=canonicalLeaf(Path.of(args[1]));
        long pid=Long.parseLong(args[2]), parent=Long.parseLong(args[3]);
        String launcher=args[4];
        if (!stage.getParent().equals(installed.getParent()) || !stage.getFileName().toString().startsWith(".frame-update-")
                || !(launcher.equals("FrameEditor.exe") || launcher.equals("bin/FrameEditor") || launcher.equals("Contents/MacOS/Frame Editor")))
            throw new IOException("Unsafe update transaction");
        Path owner=stage.resolve("frame-update-owner");
        if(!Files.isDirectory(stage,LinkOption.NOFOLLOW_LINKS)||!Files.isRegularFile(owner,LinkOption.NOFOLLOW_LINKS)
                ||!canonicalLeaf(Path.of(Files.readString(owner))).equals(installed))throw new IOException("Stage owner does not match installation");
        Path ready=stage.resolve("proceed"), healthy=stage.resolve("healthy");
        long until=System.nanoTime()+TimeUnit.MINUTES.toNanos(3);
        while(!Files.exists(ready) && !Files.exists(stage.resolve("cancel")) && System.nanoTime()<until) Thread.sleep(100);
        if(Files.exists(stage.resolve("cancel"),LinkOption.NOFOLLOW_LINKS)||!Files.isRegularFile(ready,LinkOption.NOFOLLOW_LINKS)){
            Files.writeString(stage.resolve("complete"),"cancelled");return;
        }
        for(long process : new long[]{pid,parent}) {
            if(process<=0) continue;
            var handle=ProcessHandle.of(process);
            if(handle.isPresent()) try { handle.get().onExit().get(90,TimeUnit.SECONDS); }
            catch(java.util.concurrent.TimeoutException ex){Files.writeString(stage.resolve("complete"),"restart timed out");return;}
        }
        Path lockPath=installed.resolveSibling(installed.getFileName()+".frame-update-lock");
        try(var channel=java.nio.channels.FileChannel.open(lockPath,StandardOpenOption.CREATE,StandardOpenOption.WRITE);
            var lock=channel.tryLock()){
            if(lock==null){Files.writeString(stage.resolve("complete"),"another updater is running");return;}
            boolean active=ProcessHandle.allProcesses().anyMatch(p->p.info().command().map(c->{try{return Path.of(c).startsWith(installed);}catch(InvalidPathException ex){return false;}}).orElse(false));
            if(active){Files.writeString(stage.resolve("complete"),"another instance is still running; update cancelled");return;}
            install(installed, stage, launcher, 60);
        }
    }

    static boolean install(Path installed, Path stage, String launcher, int seconds) throws Exception {
        installed=canonicalLeaf(installed);stage=canonicalLeaf(stage);
        Path incoming=stage.resolve(launcher.startsWith("Contents/")?"Frame Editor.app":"FrameEditor");
        Path backup=installed.resolveSibling(installed.getFileName()+".frame-backup");
        Path older=stage.resolve("older-backup"), failed=stage.resolve("failed-image");
        Path healthy=stage.resolve("healthy");
        validate(installed,launcher);validate(incoming,launcher);
        if(launcher.startsWith("Contents/")){
            var check=new ProcessBuilder("/usr/bin/codesign","--verify","--deep","--strict",incoming.toString()).redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start();
            try{if(!check.waitFor(60,TimeUnit.SECONDS)||check.exitValue()!=0)throw new IOException("Staged macOS signature is invalid");}finally{if(check.isAlive())check.destroyForcibly();}
        }
        if(Files.exists(backup,LinkOption.NOFOLLOW_LINKS)) validate(backup,launcher);
        Files.deleteIfExists(healthy);
        boolean rotated=false, saved=false, replaced=false;
        Process child=null;
        try {
            if(Files.exists(backup)){move(backup,older);rotated=true;}
            move(installed,backup);saved=true;
            move(incoming,installed);replaced=true;
            child=launch(installed,launcher,healthy);
            long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(seconds);
            while(System.nanoTime()<until && child.isAlive() && !Files.isRegularFile(healthy,LinkOption.NOFOLLOW_LINKS))
                Thread.sleep(100);
            if(!Files.isRegularFile(healthy,LinkOption.NOFOLLOW_LINKS)||(!child.isAlive()&&child.exitValue()!=0))
                throw new IOException("New version did not confirm successful startup");
            // Commit before cleanup: a failure deleting the obsolete backup cannot turn a successful
            // transaction into rollback after that backup has already been removed.
            Files.writeString(stage.resolve("complete"),"success");
            if(rotated) try { removeTree(older,stage); } catch(IOException ignored) {}
            return true;
        } catch(Exception ex) {
            if(child!=null) stop(child);
            if(replaced) move(installed,failed);
            if(saved) move(backup,installed);
            if(rotated) move(older,backup);
            Files.writeString(stage.resolve("complete"),"rolled back: "+ex.getMessage());
            if(saved) launch(installed,launcher,null);
            return false;
        }
    }

    private static Process launch(Path installed,String launcher,Path healthy)throws IOException{
        var builder=new ProcessBuilder(installed.resolve(launcher).toString()).directory(installed.getParent().toFile());
        if(healthy!=null) builder.environment().put("FRAME_UPDATE_HEALTH",healthy.toString());
        else builder.environment().remove("FRAME_UPDATE_HEALTH");
        builder.redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD);
        return builder.start();
    }
    private static void validate(Path image,String launcher)throws IOException{
        if(!Files.isDirectory(image,LinkOption.NOFOLLOW_LINKS)||!Files.isRegularFile(image.resolve(launcher),LinkOption.NOFOLLOW_LINKS)
                ||!Files.isRegularFile(image.resolve(launcher.endsWith(".exe")?"app/FrameEditor.jar":launcher.startsWith("Contents/")?"Contents/app/FrameEditor.jar":"lib/app/FrameEditor.jar"),LinkOption.NOFOLLOW_LINKS))
            throw new IOException("Not a portable Frame Editor image: "+image);
        if(!image.toRealPath().equals(canonicalLeaf(image))) throw new IOException("Symbolic installation path is not supported");
    }
    // Resolve legitimate ancestor aliases (e.g. macOS /var -> /private/var),
    // never follow a symlink in the installation/staging directory itself.
    static Path canonicalLeaf(Path path)throws IOException{
        Path absolute=path.toAbsolutePath().normalize();
        if(absolute.getParent()==null||Files.isSymbolicLink(absolute))throw new IOException("Symbolic installation path is not supported");
        return absolute.getParent().toRealPath().resolve(absolute.getFileName());
    }
    private static void move(Path a,Path b)throws IOException,InterruptedException{
        for(int i=0;;i++) try{Files.move(a,b);return;}catch(IOException ex){if(i>=20)throw ex;Thread.sleep(150);}
    }
    private static void stop(Process child)throws InterruptedException{
        var descendants=child.descendants().toList();
        for(var handle:descendants)handle.destroy();
        child.destroy();
        if(!child.waitFor(3,TimeUnit.SECONDS))child.destroyForcibly();
        for(var handle:descendants)if(handle.isAlive())handle.destroyForcibly();
        child.waitFor(3,TimeUnit.SECONDS);
    }
    private static void removeTree(Path path,Path stage)throws IOException{
        if(!path.normalize().startsWith(stage)||path.equals(stage))throw new IOException("Unsafe removal");
        Files.walkFileTree(path,new SimpleFileVisitor<>(){
            @Override public FileVisitResult visitFile(Path file,BasicFileAttributes attrs)throws IOException{Files.delete(file);return FileVisitResult.CONTINUE;}
            @Override public FileVisitResult postVisitDirectory(Path dir,IOException error)throws IOException{if(error!=null)throw error;Files.delete(dir);return FileVisitResult.CONTINUE;}
        });
    }
}
