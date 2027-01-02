package ch.framedev.editor;

import ch.framedev.config.Yaml;
import java.io.*;
import java.nio.file.*;
import java.nio.channels.FileChannel;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.GZIPInputStream;
import org.apache.commons.compress.archivers.tar.*;

/** Versioned, verified, local installation of the official bundled Eclipse language server. */
public final class BundledJdt {
    public static final String VERSION="1.64.0";
    private static final String RESOURCE="tools/jdtls-"+VERSION+".tar.gz";
    private static final String SHA="3621cbc4649c676873676bfde8bcf07bf3ed08da19e04bd98ab8aff5debdf6fd";
    private BundledJdt(){}
    public static boolean available(){try(var in=Yaml.openResource(RESOURCE)){return in!=null;}catch(IOException ex){return false;}}
    public static Path home(){return Yaml.HOME.resolveSibling("tools").resolve("jdtls-"+VERSION);}
    @SuppressWarnings("try") // Hold the installation lock until verification and publication finish.
    public static synchronized Path ensure() throws IOException {
        Path dir=home().getParent();Files.createDirectories(dir);
        Path target=home();
        try(var channel=FileChannel.open(dir.resolve("jdtls-bundle.lock"),StandardOpenOption.CREATE,StandardOpenOption.WRITE);var lock=channel.lock()){
            if(Files.isRegularFile(target.resolve(".frame-verified"))&&Files.isDirectory(target.resolve("plugins")))return target;
            if(Files.exists(target))throw new IOException("Unverified JDT LS directory: "+target);
            Path stage=Files.createTempDirectory(dir,"jdtls-stage-");
            try {
                Path archive=stage.resolve("server.tar.gz"),payload=Files.createDirectory(stage.resolve("payload"));
                try(var in=Yaml.openResource(RESOURCE)){Files.copy(in,archive);}
                try(var in=Files.newInputStream(archive)){
                    var digest=MessageDigest.getInstance("SHA-256");
                    byte[] bytes=new byte[16384];for(int n;(n=in.read(bytes))>=0;)digest.update(bytes,0,n);
                    if(!SHA.equals(HexFormat.of().formatHex(digest.digest())))throw new IOException("JDT LS bundle checksum mismatch");
                }catch(java.security.NoSuchAlgorithmException impossible){throw new AssertionError(impossible);}
                try(var tar=new TarArchiveInputStream(new GZIPInputStream(Files.newInputStream(archive)))){
                    for(TarArchiveEntry entry;(entry=tar.getNextEntry())!=null;){
                        Path out=payload.resolve(entry.getName()).normalize();
                        if(!out.startsWith(payload)||out.equals(payload))throw new IOException("Unsafe JDT LS archive path");
                        if(entry.isDirectory()){Files.createDirectories(out);continue;}
                        if(!entry.isFile()||entry.isSymbolicLink()||entry.isLink())continue;
                        Files.createDirectories(out.getParent());
                        Files.copy(tar,out,StandardCopyOption.REPLACE_EXISTING);
                        if((entry.getMode()&0111)!=0)out.toFile().setExecutable(true);
                    }
                }
                if(!Files.isDirectory(payload.resolve("plugins")))throw new IOException("Bundled language server incomplete");
                Files.writeString(payload.resolve(".frame-verified"),SHA);
                try{Files.move(payload,target,StandardCopyOption.ATOMIC_MOVE);}
                catch(AtomicMoveNotSupportedException ex){Files.move(payload,target);}
                return target;
            }finally{
                try(var paths=Files.walk(stage)){
                    for(Path path:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(path);
                }
            }
        }
    }
}
