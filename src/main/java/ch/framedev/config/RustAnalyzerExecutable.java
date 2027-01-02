package ch.framedev.config;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.regex.Pattern;

/** rustup installs a rust-analyzer proxy even when the selected toolchain component is absent.
 * Detect the proxy's file identity and inspect only local toolchain metadata; never run rustup. */
final class RustAnalyzerExecutable {
    private RustAnalyzerExecutable(){}
    static boolean usable(Path executable){
        String filename=executable.getFileName().toString().toLowerCase(Locale.ROOT);
        if(!filename.equals("rust-analyzer")&&!filename.equals("rust-analyzer.exe"))return true;
        String home=Platform.environment("RUSTUP_HOME");
        Path rustupHome=home==null||home.isBlank()?Path.of(System.getProperty("user.home"),".rustup"):Path.of(home);
        return usable(executable,rustupHome,Platform.environment("RUSTUP_TOOLCHAIN"));
    }
    static boolean usable(Path exe,Path rustupHome,String forced){
        String filename=exe.getFileName().toString();boolean windows=filename.toLowerCase(Locale.ROOT).endsWith(".exe");
        Path proxy=exe.resolveSibling(windows?"rustup.exe":"rustup");
        try{
            if(!Files.isRegularFile(proxy)||!Files.isSameFile(exe,proxy))return true;
            // Only the confirmed rustup hardlink/symlink is treated as a proxy.
            String selected=forced;
            Path settings=rustupHome.resolve("settings.toml");
            String defaultToolchain=null;
            if(Files.isRegularFile(settings,LinkOption.NOFOLLOW_LINKS)&&Files.size(settings)<=65536){
                var match=Pattern.compile("(?m)^\\s*default_toolchain\\s*=\\s*\"([a-zA-Z0-9_.-]+)\"\\s*$").matcher(Files.readString(settings));
                if(match.find())defaultToolchain=match.group(1);
            }
            if(selected==null||selected.isBlank())selected=defaultToolchain;
            if(selected==null||!selected.matches("[a-zA-Z0-9][a-zA-Z0-9_.-]{0,159}"))return false;
            Path toolchains=rustupHome.resolve("toolchains");Path direct=toolchains.resolve(selected);
            if(Files.isDirectory(direct))return installed(direct,filename);
            // A short rustup channel override (e.g. stable) maps to a single installed
            // channel-qualified toolchain or the explicit matching default. Do not choose arbitrarily.
            if(defaultToolchain!=null&&defaultToolchain.startsWith(selected+"-")){
                Path match=toolchains.resolve(defaultToolchain);
                if(Files.isDirectory(match))return installed(match,filename);
            }
            if(!Files.isDirectory(toolchains))return false;
            String prefix=selected+"-";try(var dirs=Files.list(toolchains)){
                var matches=dirs.filter(Files::isDirectory).filter(d->d.getFileName().toString().startsWith(prefix)).limit(2).toList();
                return matches.size()==1&&installed(matches.getFirst(),filename);
            }
        }catch(IOException|RuntimeException unavailable){return false;}
    }
    private static boolean installed(Path toolchain,String filename){return Files.isRegularFile(toolchain.resolve("bin").resolve(filename))&&Files.isExecutable(toolchain.resolve("bin").resolve(filename));}
}
