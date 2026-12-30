import java.nio.file.*;
import java.util.*;
class PackageDesktop {
    public static void main(String[] args) throws Exception {
        Path root=Path.of("").toAbsolutePath();
        String os=System.getProperty("os.name");
        List<String> cmd=os.startsWith("Windows")
                ? List.of("powershell.exe","-NoProfile","-File",root.resolve("scripts/package-desktop.ps1").toString())
                : List.of("bash",root.resolve("scripts/package-desktop").toString());
        var process=new ProcessBuilder(cmd).directory(root.toFile()).inheritIO();
        process.environment().put("SKIP_BUILD","1");
        process.environment().put("JAVA_HOME",System.getProperty("java.home"));
        System.exit(process.start().waitFor());
    }
}
