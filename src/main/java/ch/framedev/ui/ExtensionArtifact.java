package ch.framedev.ui;

import java.io.IOException;
import java.nio.file.*;
import java.util.jar.Attributes;
import java.util.jar.JarFile;

/** Private byte-for-byte runtime copies prevent a changed installed JAR from supplying lazy-loaded
 * classes/resources to an existing class loader. This is integrity, not a Java security sandbox. */
final class ExtensionArtifact {
    static final long MAX_BYTES=256L*1024*1024;
    private ExtensionArtifact(){}
    static Path snapshot(Path source,String approvedDigest)throws IOException{
        if(!ExtensionProfiles.safeJar(source.getFileName().toString())||!Files.isRegularFile(source,LinkOption.NOFOLLOW_LINKS)||approvedDigest==null||!approvedDigest.matches("[0-9a-f]{64}"))
            throw new IOException("Select an ordinary reviewed extension JAR");
        Path dir=Files.createTempDirectory("frame-extension-runtime-");Path copy=dir.resolve(source.getFileName().toString());
        try{
            copyVerified(source,copy,approvedDigest);
            ExtensionHost.checkJar(copy);ExtensionMetadata.requireCompatible(copy);
            return copy;
        }catch(IOException|RuntimeException failure){cleanup(copy);throw failure;}
    }
    static void copyVerified(Path source,Path destination,String approvedDigest)throws IOException{
        if(!Files.isRegularFile(source,LinkOption.NOFOLLOW_LINKS)||Files.size(source)>MAX_BYTES)throw new IOException("Extension must be an ordinary JAR no larger than 256 MiB");
        try(var in=Files.newInputStream(source,LinkOption.NOFOLLOW_LINKS);var out=Files.newOutputStream(destination,StandardOpenOption.CREATE_NEW)){
            long total=0;byte[] bytes=new byte[8192];
            for(int n;(n=in.read(bytes))!=-1;){total+=n;if(total>MAX_BYTES)throw new IOException("Extension exceeds size limit");out.write(bytes,0,n);}
        }
        if(!approvedDigest.equals(ExtensionHost.digest(destination)))throw new IOException("Extension bytes changed after review");
    }
    static void requireClosedClasspath(JarFile jar)throws IOException{
        var manifest=jar.getManifest();
        if(manifest!=null){String classPath=manifest.getMainAttributes().getValue(Attributes.Name.CLASS_PATH);
            if(classPath!=null&&!classPath.isBlank())throw new IOException("External Manifest Class-Path is not covered by the reviewed JAR fingerprint; bundle dependencies inside the JAR instead.");}
    }
    static void cleanup(Path copy){
        if(copy==null)return;
        try{Files.deleteIfExists(copy);Files.deleteIfExists(copy.getParent());}catch(IOException ignored){/* An orphan private snapshot cannot be auto-discovered as an installed JAR. */}
    }
}
