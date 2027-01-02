package ch.framedev.config;

import java.awt.event.InputEvent;
import java.io.File;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;

import javax.swing.KeyStroke;

public final class Platform {
    public static final boolean MAC = System.getProperty("os.name", "").startsWith("Mac");
    public static final boolean LINUX = System.getProperty("os.name", "").startsWith("Linux");

    private Platform() {}

    public static boolean zoom(InputEvent event) {
        return event.isControlDown() || (MAC && event.isMetaDown());
    }

    public static KeyStroke shortcut(String binding) {
        return shortcut(binding, MAC);
    }

    // Swing records explicitly assigned keyboard shortcuts as "ctrl pressed ...".
    // Keep those literal and leave Control+Space available for completion.
    static KeyStroke shortcut(String binding, boolean mac) {
        if (mac
                && binding.startsWith("ctrl ")
                && !binding.contains("pressed ")
                && !binding.equals("ctrl SPACE")
                && !binding.matches("ctrl (F[0-9]+|BACK_QUOTE)")) {
            if (binding.equals("ctrl Y")) return KeyStroke.getKeyStroke("meta shift Z");
            return KeyStroke.getKeyStroke("meta " + binding.substring(5));
        }
        return KeyStroke.getKeyStroke(binding);
    }

    private static final boolean WINDOWS = File.separatorChar == 92;
    private static final Set<String> TOOL_ENV = Set.of("JAVA_HOME","MAVEN_HOME","M2_HOME","GRADLE_HOME","GIT_HOME",
        "NODE_HOME","NODEJS_HOME","NVM_SYMLINK","VOLTA_HOME","PYTHON_HOME","PYTHONHOME","PHP_HOME",
        "GOPATH","GOROOT","CARGO_HOME","RUSTUP_HOME","ANDROID_HOME","ANDROID_SDK_ROOT",
        "FRAME_JDTLS_HOME","FRAME_LSP_JAVA_HOME","FRAME_GRADLE_JAVA_HOME","FRAME_MAVEN_JAVA_HOME","FRAME_FORMAT_JAVA_HOME");
    private static final Map<String,Optional<String>> envCache=new java.util.concurrent.ConcurrentHashMap<>();
    private static volatile long pathChecked;
    private static volatile String currentPath;
    /** Current persisted Windows PATH supplements the launcher's inherited environment. */
    public static String path() {
        var now=System.nanoTime();
        var cached=currentPath;
        if(cached!=null && now-pathChecked<10_000_000_000L)return cached;
        synchronized(Platform.class) {
            if(currentPath!=null && now-pathChecked<10_000_000_000L)return currentPath;
            String inherited=Objects.requireNonNullElse(System.getenv("PATH"),"");
            if(WINDOWS) {
                String machine=registryValue("HKLM/SYSTEM/CurrentControlSet/Control/Session Manager/Environment","Path");
                String user=registryValue("HKCU/Environment","Path");
                inherited=String.join(File.pathSeparator,inherited,machine==null?"":machine,user==null?"":user);
            }
            currentPath=searchPath(inherited,System.getProperty("user.home"),MAC);
            pathChecked=now;
            return currentPath;
        }
    }
    static synchronized void refreshToolEnvironment() { currentPath=null; pathChecked=0; envCache.clear(); }
    public static String environment(String key) {
        String value=System.getenv(key);
        if(value!=null && !value.isBlank())return value;
        if(!WINDOWS || !TOOL_ENV.contains(key))return value;
        return envCache.computeIfAbsent(key,k->{
            String user=registryValue("HKCU/Environment",k);
            return Optional.ofNullable(user!=null?user:registryValue("HKLM/SYSTEM/CurrentControlSet/Control/Session Manager/Environment",k));
        }).orElse(null);
    }
    // Read only the named tool setting, not the entire registry environment.
    private static String registryValue(String location,String name) {
        try {
            Path reg=Path.of(System.getenv().getOrDefault("SystemRoot","C:/Windows"),"System32","reg.exe");
            var proc=new ProcessBuilder(reg.toString(),"query",location.replace('/',(char)92),"/v",name).redirectErrorStream(true).start();
            if(!proc.waitFor(3,java.util.concurrent.TimeUnit.SECONDS)){proc.destroyForcibly();return null;}
            if(proc.exitValue()!=0)return null;
            var pattern=java.util.regex.Pattern.compile("(?im)^"+java.util.regex.Pattern.quote(name)+"[ \t]+REG_(?:EXPAND_)?SZ[ \t]+(.+)$");
            for(String line:new String(proc.getInputStream().readAllBytes(),java.nio.charset.Charset.defaultCharset()).lines().toList()){
                var match=pattern.matcher(line.strip());
                if(match.matches())return expandEnvironment(match.group(1).strip());
            }
        }catch(IOException|InterruptedException|RuntimeException ex){if(ex instanceof InterruptedException)Thread.currentThread().interrupt();}
        return null;
    }
    public static String expandEnvironment(String value) {
        var pattern=java.util.regex.Pattern.compile("%([A-Za-z0-9_()]+)%|[$][{]([A-Za-z0-9_]+)[}]");
        var matcher=pattern.matcher(value);
        var result=new StringBuffer();
        while(matcher.find()){
            String key=matcher.group(1)!=null?matcher.group(1):matcher.group(2);
            String replacement=System.getenv(key);
            matcher.appendReplacement(result,java.util.regex.Matcher.quoteReplacement(replacement==null?matcher.group():replacement));
        }
        return matcher.appendTail(result).toString();
    }
    public static void applyEnvironment(Map<String,String> env) {
        if(WINDOWS)env.keySet().removeIf(k->k.equalsIgnoreCase("PATH")&&!k.equals("PATH"));
        Path managedNode = ManagedToolDownloads.nodeBin();
        env.put("PATH", managedNode == null ? path() : managedNode + File.pathSeparator + path());
        for(String name:TOOL_ENV) {
            if(env.containsKey(name) || (WINDOWS && env.keySet().stream().anyMatch(k->k.equalsIgnoreCase(name))))continue;
            String value=environment(name);
            if(value!=null&&!value.isBlank())env.put(name,value);
        }
    }

    static String searchPath(String inherited, String home, boolean mac) {
        var paths = new LinkedHashSet<String>();
        String separator = mac ? ":" : File.pathSeparator;
        for (String entry : inherited.split(java.util.regex.Pattern.quote(separator)))
            if (!entry.isBlank()) paths.add(expandEnvironment(entry));
        if (mac || File.separatorChar == '/') {
            paths.add(home + "/.local/bin");
            paths.add(home + "/.cargo/bin");
            paths.add(home + "/.sdkman/candidates/maven/current/bin");
            paths.add(home + "/.sdkman/candidates/gradle/current/bin");
            if (mac) paths.add("/opt/homebrew/bin");
            paths.addAll(List.of("/usr/local/bin", "/usr/bin", "/bin"));
        } else {
            // GUI launchers may inherit a stale PATH after Node has been installed.
            for (String key : List.of("ProgramFiles", "ProgramFiles(x86)", "ProgramW6432")) {
                String directory = System.getenv(key);
                if (directory != null && !directory.isBlank()) {
                    for(String sub:List.of("nodejs","Git/cmd","Git/bin","GitHub CLI","Python311","Python312","Python313","Python314","ComposerSetup/bin"))
                        paths.add(Path.of(directory,sub).toString());
                }
            }
            String local = System.getenv("LOCALAPPDATA");
            if (local != null && !local.isBlank()) {
                paths.add(Path.of(local, "Programs", "nodejs").toString());
                paths.add(Path.of(local, "Volta", "bin").toString());
                paths.add(Path.of(local, "Programs", "Git", "cmd").toString());
                paths.add(Path.of(local, "Microsoft", "WinGet", "Links").toString());
                paths.add(Path.of(local, "Microsoft", "WindowsApps").toString());
                for (String version : List.of("Python310","Python311","Python312","Python313","Python314")) {
                    paths.add(Path.of(local,"Programs","Python",version).toString());
                    paths.add(Path.of(local,"Programs","Python",version,"Scripts").toString());
                }
            }
            String appData = System.getenv("APPDATA");
            if (appData != null && !appData.isBlank()) paths.add(Path.of(appData, "npm").toString());
            String nvm = System.getenv("NVM_SYMLINK");
            if (nvm != null && !nvm.isBlank()) paths.add(nvm);
            String volta = System.getenv("VOLTA_HOME");
            if (volta != null && !volta.isBlank()) paths.add(Path.of(volta, "bin").toString());
            paths.add(Path.of(home, "scoop", "shims").toString());
            paths.add(Path.of(home, ".cargo", "bin").toString());
            paths.add(Path.of(home, "go", "bin").toString());
            String data=System.getenv("ProgramData");
            if(data!=null&&!data.isBlank()) {paths.add(Path.of(data,"chocolatey","bin").toString());paths.add(Path.of(data,"ComposerSetup","bin").toString());}
        }
        return String.join(separator, paths);
    }

    public static String shell() {
        String value = System.getenv("SHELL");
        if (value != null && !value.isBlank()) {
            Path path = Path.of(value);
            if (path.isAbsolute() && Files.isRegularFile(path) && Files.isExecutable(path))
                return value;
        }
        if (MAC && Files.isExecutable(Path.of("/bin/zsh"))) return "/bin/zsh";
        return "/bin/sh";
    }

    public static ProcessBuilder process(List<String> args) throws IOException {
        var builder = new ProcessBuilder(Runners.launchCommand(args));
        applyEnvironment(builder.environment());
        return builder;
    }
}
