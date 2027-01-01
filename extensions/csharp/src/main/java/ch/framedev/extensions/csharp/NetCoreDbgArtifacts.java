package ch.framedev.extensions.csharp;

import ch.framedev.extensions.ExtensionContext;
import java.nio.file.Path;
import java.util.List;

/** Official checksum-pinned Samsung NetCoreDbg packages, installed on first Debug if absent. */
final class NetCoreDbgArtifacts {
    private static final String RELEASE = "https://github.com/Samsung/netcoredbg/releases/download/";
    private static ExtensionContext.ManagedArtifact artifact(String os,String arch,String tag,String archive,String hash,String executable){
        return new ExtensionContext.ManagedArtifact(os,arch,RELEASE+tag+"/"+archive,hash,executable);
    }
    static final List<ExtensionContext.ManagedArtifact> ALL = List.of(
        // Windows CLI 3.1.3/3.2.0 can fail on run (upstream #217); 3.1.2 was
        // verified with .NET 10 and 11 through Frame's actual Windows ConPTY.
        artifact("windows","x64","3.1.2-1054","netcoredbg-win64.zip","09b4385fd556014a8a96df7a368d4937f4fc9e06f031365d41a288aabd2d78f9","netcoredbg/netcoredbg.exe"),
        artifact("linux","x64","3.1.3-1062","netcoredbg-linux-amd64.tar.gz","3814341c028c81ff7eea03ac316ad92e9ad7d705d2a00e3e3df269cdc241c763","netcoredbg/netcoredbg"),
        artifact("linux","arm64","3.1.3-1062","netcoredbg-linux-arm64.tar.gz","fc9efb691a53932a7fac4b9f67af68ad0c2a4cbe59cb2c1a3c44c64959df2ba4","netcoredbg/netcoredbg"),
        artifact("macos","arm64","3.2.0-1092","netcoredbg-osx-arm64.zip","f4fa33b3ff874910cc184b4bb3b9c56d0abdf5c6521cee0b144d7c6e4a6e59ea","netcoredbg/netcoredbg"));
    static Path install(ExtensionContext context)throws Exception{
        try{return context.installManagedTool("netcoredbg",ALL);}
        catch(Exception error){throw new java.io.IOException("Could not prepare NetCoreDbg automatically: "+error.getMessage()+". Install NetCoreDbg on PATH or configure its full path in Frame.",error);}
    }
}