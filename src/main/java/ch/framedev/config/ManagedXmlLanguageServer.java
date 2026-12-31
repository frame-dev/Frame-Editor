package ch.framedev.config;

import ch.framedev.extensions.ExtensionContext.ManagedArtifact;
import java.nio.file.*;
import java.util.List;
import java.io.IOException;

/** Official Eclipse LemMinX uber JAR runs with Frame's packaged Java runtime on every platform. */
final class ManagedXmlLanguageServer {
    private ManagedXmlLanguageServer(){}
    static final String VERSION="0.31.2";
    static final String SHA256="f4fde164e785c635e5f86361dbf4b993bfe2c5f83fdb52891d058b7dfc9bcfc8";
    // The official release directory serves the byte-identical pinned artifact; the old Maven repository returns 403.
    static final String URL="https://download.eclipse.org/lemminx/releases/"+VERSION+"/org.eclipse.lemminx-uber.jar";
    private static ManagedArtifact artifact(){
        return new ManagedArtifact(ManagedToolDownloads.os(),"any",URL,SHA256,"lemminx-"+VERSION+".jar");
    }
    static boolean defaultCommand(String id,List<String> command){return id.equals("xml")&&command.equals(List.of("lemminx"));}
    static boolean ensure(Path base)throws Exception{
        // Respect user-defined external executable if present.
        if(ManagedToolDownloads.available(artifact(),base)!=null)return false;
        try { Runners.executable("lemminx"); return false; } catch(IOException missing){}
        var exe=JdkHomes.javaExecutable(Path.of(System.getProperty("java.home")));
        if(!Files.isRegularFile(exe))throw new IOException("Frame Java runtime launcher is missing");
        ManagedToolDownloads.install(artifact(),base);
        return true;
    }
    static List<String> command(Path base){
        Path jar=ManagedToolDownloads.available(artifact(),base);
        if(jar==null)return List.of();
        var java=JdkHomes.javaExecutable(Path.of(System.getProperty("java.home")));
        if(!Files.isRegularFile(java))return List.of();
        // Cache and server-specific home stay beneath Frame's tools, never the actual user's ~/.lemminx.
        return List.of(java.toString(),"-Duser.home="+base.toAbsolutePath(),"-Djavax.xml.accessExternalDTD=","-jar",jar.toString());
    }
}
