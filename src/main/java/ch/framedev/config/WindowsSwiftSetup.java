package ch.framedev.config;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/** Windows Swift's official installer is a system toolchain, not an embeddable server archive. */
public final class WindowsSwiftSetup {
    private WindowsSwiftSetup() {}
    public static final String NOTICE = "\nSwift requires the official Windows Swift SDK (potentially a large download). "
            + "Install & Enable also authorizes WinGet to install Swift.Toolchain and its declared dependencies. "
            + "Windows may request installer approval. Existing toolchains are reused.";
    public static boolean supported() { return File.separatorChar == 92; }
    private static Path external(String name) {
        try { return Runners.executable(name); } catch (IOException absent) { return null; }
    }
    static Path wingetAlias(String local) {
        if(local==null||local.isBlank())return null;
        Path alias=Path.of(local,"Microsoft","WindowsApps","winget.exe");
        // App execution aliases can be executable even though Files.exists/isRegularFile are false.
        return Files.isExecutable(alias)?alias:null;
    }
    public static final class SetupFailure extends IOException {
        private SetupFailure(String message){super(message);}
    }
    public static boolean needsInstall() {
        return supported() && findServer() == null && !explicitServer();
    }
    private static boolean explicitServer() {
        try { return Yaml.read(Yaml.HOME.resolve("executables.yml")).data().containsKey("sourcekit-lsp"); }
        catch (Exception absent) { return false; }
    }
    public static Path findServer() {
        if (!supported()) return null;
        Path server = external("sourcekit-lsp");
        if (server != null) return server;
        Path swift = external("swift");
        if (swift != null) {
            Path candidate = swift.getParent().resolve("sourcekit-lsp.exe");
            if (Files.isRegularFile(candidate)) return candidate;
        }
        var roots = new LinkedHashSet<Path>();
        for (String key : List.of("LOCALAPPDATA", "ProgramFiles", "ProgramW6432", "SystemDrive")) {
            String value = System.getenv(key);
            if (value == null || value.isBlank()) continue;
            if (key.equals("LOCALAPPDATA")) roots.add(Path.of(value, "Programs", "Swift"));
            else if (key.equals("SystemDrive")) roots.add(Path.of(value + "\\", "Library", "Developer"));
            else roots.add(Path.of(value, "Swift"));
        }
        return locate(roots);
    }
    static Path locate(Collection<Path> roots) {
        var candidates = new ArrayList<Path>();
        for (Path root : roots) {
            Path toolchains = root.resolve("Toolchains");
            if (!Files.isDirectory(toolchains)) continue;
            try (var entries = Files.list(toolchains)) {
                entries.limit(128).filter(Files::isDirectory)
                        .map(p -> p.resolve("usr/bin/sourcekit-lsp.exe"))
                        .filter(p -> Files.isRegularFile(p) && Files.isRegularFile(p.resolveSibling("swift.exe")))
                        .forEach(candidates::add);
            } catch (IOException ignored) {}
        }
        return candidates.stream().sorted(Comparator.reverseOrder()).findFirst().orElse(null);
    }
    static ProcessBuilder process(List<String> command) { var builder=new ProcessBuilder(command).redirectErrorStream(true); Platform.applyEnvironment(builder.environment()); return builder; }
    static List<String> installCommand(Path winget) {
        return List.of(winget.toString(),"install","--id","Swift.Toolchain","--exact","--source","winget",
                "--interactive","--disable-interactivity");
    }
    private static final Pattern SIZE = Pattern.compile("(?i)\\d+(?:[.,]\\d+)?\\s*[KMGT]?i?B\\s*/\\s*\\d+(?:[.,]\\d+)?\\s*[KMGT]?i?B");
    private static final Pattern PERCENT = Pattern.compile("(?<!\\d)(?:100|[0-9]{1,2})%");
    static String progressText(String line) {
        var size=SIZE.matcher(line); var percent=PERCENT.matcher(line);
        boolean hasSize=size.find(), hasPercent=percent.find();
        if(!hasSize&&!hasPercent)return null;
        return "Swift SDK: "+(hasPercent?percent.group():"")+(hasPercent&&hasSize?" | ":"")+(hasSize?size.group():"");
    }
    /** Called only from an explicitly approved install/enable action; never from auto-update. */
    public static synchronized void installApproved() throws Exception {
        if (!needsInstall()) return;
        Path winget=external("winget");
        if(winget==null)winget=wingetAlias(System.getenv("LOCALAPPDATA"));
        if(winget==null)throw new SetupFailure("WinGet unavailable. Install or repair App Installer, then retry Swift setup.");
        DownloadProgress.phase("Installing Swift SDK via WinGet (waiting for download size)...");
        Process process=process(installCommand(winget)).start();
        try {
            process.getOutputStream().close();
            var listener=DownloadProgress.listener();
            var reader=Thread.startVirtualThread(()->{
                try(var scope=DownloadProgress.observe(listener)){
                try(var input=new BufferedReader(new InputStreamReader(process.getInputStream(),java.nio.charset.Charset.defaultCharset()))){
                    String line;long last=0;
                    while((line=input.readLine())!=null){
                        String progress=progressText(line);long now=System.nanoTime();
                        if(progress!=null&&now-last>150_000_000L){DownloadProgress.phase(progress);last=now;}
                    }
                }catch(IOException ignored){}
                }
            });
            if(!process.waitFor(30,TimeUnit.MINUTES))throw new SetupFailure("Swift installer did not finish within 30 minutes; check the Windows installer.");
            reader.join(3000);
            if(process.exitValue()!=0)throw new SetupFailure("Swift installer failed (WinGet exit "+process.exitValue()+"). Check the Windows installer, SDK and C++ build tools.");
            Platform.refreshToolEnvironment();
            if(findServer()==null)throw new SetupFailure("Swift installation finished but SourceKit-LSP was not found. Check the SDK and restart Frame Editor.");
            DownloadProgress.phase("Verifying Swift toolchain...");
        } finally {
            if(process.isAlive()) process.destroy();
        }
    }
}
