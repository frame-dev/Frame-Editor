package ch.framedev.extensions.codex;

import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import java.util.concurrent.TimeUnit;

/** Conservative metadata-only check for the exact recursive read scope shown to the user. */
final class CodexReadScope {
    private static final int MAX_ENTRIES=10_000;
    private static final long MAX_NANOS=TimeUnit.SECONDS.toNanos(2);
    private static final Set<String> SENSITIVE=Set.of(
            ".ssh",".gnupg",".codex",".git",".aws",".azure",".kube",".docker",".password-store",
            ".config",".m2",".gradle",".npm",".netrc",".pypirc",".npmrc","auth.json","credentials",
            "credential","secrets","token.json","id_rsa","id_ed25519","keyrings","keychains","vault","protect","user data");
    private CodexReadScope(){}
    private static boolean sensitiveName(String name){
        String n=name.toLowerCase(Locale.ROOT);
        return SENSITIVE.contains(n)||n.startsWith("credentials.")||n.startsWith("secrets.")||n.startsWith(".env")||n.endsWith(".pem")||n.endsWith(".key")
                ||n.endsWith(".pfx")||n.endsWith(".p12")||n.endsWith(".kdbx")||n.endsWith(".jks")
                ||n.indexOf(':')>=0||n.codePoints().anyMatch(c->Character.isISOControl(c)||Character.getType(c)==Character.FORMAT);
    }
    /** Reject remote/device paths, noncanonical aliases, and linked/reparse path components. */
    static boolean canonicalLocalPath(Path path){
        try{
            if(!path.isAbsolute()||!path.equals(path.normalize())||path.toString().startsWith("\\\\")||path.toString().startsWith("//")||!path.equals(path.toRealPath()))return false;
            FileStore store=Files.getFileStore(path);
            String type=store.type().toLowerCase(Locale.ROOT),name=store.name();
            if(name.startsWith("\\\\")||name.startsWith("//")||type.matches(".*(?:nfs|cifs|smb|sshfs|9p|webdav|afp).*"))return false;
            Path prefix=path.getRoot();
            for(Path part:path){
                if(sensitiveName(part.toString()))return false;
                prefix=prefix.resolve(part);
                BasicFileAttributes attrs=Files.readAttributes(prefix,BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
                if(attrs.isSymbolicLink()||attrs.isOther()||!prefix.equals(prefix.toRealPath()))return false;
            }
            return true;
        }catch(Exception ignored){return false;}
    }
    private static boolean tooBroad(Path root,Path stage){
        if(root.getParent()==null||stage.startsWith(root)||root.startsWith(stage))return true;
        try{if(!Files.getFileStore(root).equals(Files.getFileStore(root.getParent())))return true;}catch(IOException failure){return true;}
        for(String base:Arrays.asList(System.getProperty("user.home"),System.getenv("HOME"),System.getenv("USERPROFILE"),
                System.getenv("APPDATA"),System.getenv("LOCALAPPDATA"),System.getenv("PROGRAMDATA"),System.getenv("SystemRoot"),
                System.getenv("ProgramFiles"),System.getenv("ProgramFiles(x86)"))){
            if(base==null||base.isBlank())continue;
            try{if(Path.of(base).toRealPath().startsWith(root))return true;}catch(Exception ignored){}
        }
        // Whole operating system directories are not ordinary user-selected folders.
        if(root.getNameCount()==1&&Set.of("etc","proc","sys","dev","run","var","usr","bin","sbin","lib","lib64","windows","users","program files","program files (x86)","programdata").contains(root.getFileName().toString().toLowerCase(Locale.ROOT)))return true;
        return false;
    }
    static boolean safeFolder(Path root,Path stage){
        if(!canonicalLocalPath(root)||tooBroad(root,stage)||!Files.isDirectory(root,LinkOption.NOFOLLOW_LINKS))return false;
        try{
            final int[] count={0};
            final long start=System.nanoTime();
            final boolean[] rejected={false};
            Files.walkFileTree(root,new SimpleFileVisitor<>(){
                private FileVisitResult check(Path entry,BasicFileAttributes attrs)throws IOException{
                    if(++count[0]>MAX_ENTRIES||System.nanoTime()-start>MAX_NANOS||Thread.currentThread().isInterrupted()
                            ||attrs.isSymbolicLink()||attrs.isOther()||!entry.equals(entry.toRealPath())
                            ||!entry.startsWith(root)||sensitiveName(entry.getFileName().toString())){
                        rejected[0]=true;return FileVisitResult.TERMINATE;
                    }
                    if(!attrs.isDirectory()&&!attrs.isRegularFile()){
                        rejected[0]=true;return FileVisitResult.TERMINATE;
                    }
                    return FileVisitResult.CONTINUE;
                }
                @Override public FileVisitResult preVisitDirectory(Path dir,BasicFileAttributes attrs)throws IOException{return check(dir,attrs);}
                @Override public FileVisitResult visitFile(Path file,BasicFileAttributes attrs)throws IOException{return check(file,attrs);}
                @Override public FileVisitResult visitFileFailed(Path file,IOException exc){rejected[0]=true;return FileVisitResult.TERMINATE;}
                @Override public FileVisitResult postVisitDirectory(Path dir,IOException exc){if(exc!=null||System.nanoTime()-start>MAX_NANOS){rejected[0]=true;return FileVisitResult.TERMINATE;}return FileVisitResult.CONTINUE;}
            });
            return !rejected[0];
        }catch(Exception ignored){return false;}
    }
}
