package ch.framedev.extensions.copilot;

import ch.framedev.extensions.ExtensionContext;
import com.microsoft.copilot.CopilotClient;
import com.microsoft.copilot.SystemMessageMode;
import com.microsoft.copilot.rpc.*;
import com.microsoft.copilot.generated.AssistantMessageDeltaEvent;
import com.microsoft.copilot.generated.rpc.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;
import java.util.regex.Pattern;

final class CopilotBackend implements CopilotProvider {
    private static final String RELEASE = "https://github.com/github/copilot-cli/releases/download/v1.0.129/";
    private static final Pattern TOKEN = Pattern.compile("(?i)(gh[pousr]_[A-Za-z0-9_]+|github_pat_[A-Za-z0-9_]+|Bearer +[A-Za-z0-9_.-]+)");
    private final ExtensionContext context;
    private volatile Path cli, home, work;
    private volatile Process loginProcess;
    private volatile CopilotClient client;
    private volatile boolean cancelled, closed;
    private volatile String expectedAccount;

    CopilotBackend(ExtensionContext context) { this.context = context; }

    static List<ExtensionContext.ManagedArtifact> artifacts() {
        return List.of(
            artifact("windows","x64","copilot-win32-x64.zip","28efe3638a107a8046ac2ca6ee93d05f1e9fa65051748d2fc0b2d62df94b3eae","copilot.exe"),
            artifact("windows","arm64","copilot-win32-arm64.zip","38eafa7874dab54bb5558056cce5fb1c1247f7197f7aeef54d9f633ce874c8a0","copilot.exe"),
            artifact("macos","x64","copilot-darwin-x64.tar.gz","43244295147a8cd36826374d5869d2b81bbf54feab27632fc54ac0dc0c6dc4db","copilot"),
            artifact("macos","arm64","copilot-darwin-arm64.tar.gz","27bfe735803d9b3aabfe1d56a56467e25b651314219c57f7c4657742d6cf1397","copilot"),
            artifact("linux","x64","copilot-linux-x64.tar.gz","b505a3226876543e5f24a20fe00916b80ece8d349a78e7ab6d37dcb368bddf87","copilot"),
            artifact("linux","arm64","copilot-linux-arm64.tar.gz","cf54443fc1a324fa72eb1a5a94f22f622252b54bf43af7c9d8e892f155ea6701","copilot"));
    }
    private static ExtensionContext.ManagedArtifact artifact(String os,String arch,String file,String hash,String exe) {
        return new ExtensionContext.ManagedArtifact(os,arch,RELEASE+file,hash,exe);
    }
    static Map<String,String> safeEnvironment(Map<String,String> inherited, Path home) {
        Set<String> allowed=Set.of("path","systemroot","windir","comspec","pathext","appdata","localappdata","userprofile","home","temp","tmp","tmpdir","lang","lc_all","xdg_runtime_dir","display","wayland_display","dbus_session_bus_address","http_proxy","https_proxy","no_proxy");
        Map<String,String> env=new HashMap<>();
        inherited.forEach((k,v)->{if(allowed.contains(k.toLowerCase(Locale.ROOT)))env.put(k,v);});
        env.put("COPILOT_HOME",home.toString());
        env.entrySet().removeIf(e->e.getKey().toLowerCase(Locale.ROOT).endsWith("_proxy") && e.getValue().contains("@"));
        env.put("COPILOT_CACHE_HOME",home.resolve("cache").toString());
        env.put("GH_CONFIG_DIR",home.resolve("gh-config").toString());
        return env;
    }
    private void begin() throws Exception {
        if(closed) throw new IOException("Copilot is closed");
        cancelled=false;
        prepare();
        checkCancelled();
    }
    private void checkCancelled() throws IOException { if(cancelled||closed) throw new IOException("Cancelled"); }
    @Override public synchronized void prepare() throws Exception {
        if (closed) throw new IOException("Copilot is closed");
        if (cli!=null) return;
        Path base=context.dataDirectory().toAbsolutePath().normalize();
        home=Files.createDirectories(base.resolve("copilot-home"));
        work=Files.createDirectories(base.resolve("provider-work"));
        Files.createDirectories(home.resolve("gh-config"));
        // Only use verified portable CLI, or an already installed official CLI of compatible version.
        String path=System.getenv("PATH");
        if(path!=null) for(String part:path.split(Pattern.quote(File.pathSeparator))) {
            if(part.isBlank()) continue;
            Path candidate=Path.of(part,"copilot"+(System.getProperty("os.name").toLowerCase(Locale.ROOT).contains("win")?".exe":""));
            if(Files.isRegularFile(candidate)&&Files.isExecutable(candidate)&&compatible(candidate)) {cli=candidate.toAbsolutePath();break;}
        }
        if(cli==null) cli=context.installManagedTool("copilot-cli",artifacts());
        if(!compatible(cli)) {cli=null;throw new IOException("GitHub Copilot CLI 1.0.124 or newer is required.");}
    }
    private boolean compatible(Path candidate) {
        try {
            ProcessBuilder pb=new ProcessBuilder(candidate.toString(),"--version").directory(work.toFile()).redirectErrorStream(true);
            pb.environment().clear();pb.environment().putAll(safeEnvironment(System.getenv(),home));
            Process p=pb.start();
            if(!p.waitFor(10,TimeUnit.SECONDS)){p.destroyForcibly();return false;}
            var match=Pattern.compile("(\\d+)\\.(\\d+)\\.(\\d+)").matcher(new String(p.getInputStream().readNBytes(2048),StandardCharsets.UTF_8));
            if(!match.find()||p.exitValue()!=0)return false;
            return Integer.parseInt(match.group(1))>1 || Integer.parseInt(match.group(1))==1 &&
                    (Integer.parseInt(match.group(2))>0 || Integer.parseInt(match.group(3))>=124);
        } catch(Exception ignored){return false;}
    }
    private boolean consent() throws IOException {return context.readSetting("loginApproved").orElse("false").equals("true");}
    CopilotClient connect(boolean loggedIn) throws Exception {
        checkCancelled();
        CopilotClientOptions opts=new CopilotClientOptions()
            .setMode(CopilotClientMode.EMPTY)
            .setGitHub(new ClientGitHubOptions().setUseLoggedInUser(loggedIn))
            .setRuntime(RuntimeConnection.forSpawnedStdio(cli.toString())
                .setBaseDirectory(home.toString()).setWorkingDirectory(work.toString())
                .setEnvironment(safeEnvironment(System.getenv(),home))
                .setArgs(List.of("--disable-builtin-mcps","--no-custom-instructions","--disallow-temp-dir","--disable-client-telemetry")));
        CopilotClient created=new CopilotClient(opts);
        client=created;
        checkCancelled();
        created.start().get(35,TimeUnit.SECONDS);
        return created;
    }
    static CreateSessionOptions sessionConfig(Path work) {
        return new CreateSessionOptions()
            .setWorkingDirectory(work.toString()).setEnableConfigDiscovery(false)
            .setTools(new SessionToolOptions().setAvailableTools(List.of()).setDefinitions(List.of()))
            .setPermissions(new SessionPermissionOptions().setMode(PermissionMode.MANUAL)
                .setOnRequest((req,inv)->CompletableFuture.completedFuture(PermissionRequestResult.reject("Frame Copilot does not grant execution or filesystem permissions."))))
            .setInstructions(new CreateSessionInstructionOptions().setSkipCustomInstructions(true).setOnDemandDiscovery(false))
            .setFilesystem(new CreateSessionFilesystemOptions().setTrackFileChanges(false).setAdditionalDirectories(List.of()))
            .setHooks(new SessionHookOptions().setEnableRepositoryHooks(false))
            .setGit(new SessionGitOptions().setEnableHostGitOperations(false))
            .setSkills(new SessionSkillOptions().setEnabled(false))
            .setMcp(new SessionMcpOptions().setServers(Map.of()).setEnableApps(false))
            .setState(new SessionStateOptions().setEnableCrossSessionStore(false).setSkipEmbeddingRetrieval(true))
            .setEvents(new SessionEventOptions().setStreaming(true))
            .setSystemMessage(new SystemMessageConfig().setMode(SystemMessageMode.APPEND)
                .setContent("Frame Editor supplies selected context only. Never use tools, commands, or access local files. Return text or proposed replacement contents only."));
    }
    void expectedAccount(String login){expectedAccount=login;}
    private Auth auth(CopilotClient c) throws Exception {
        var a=c.getAuthStatus().get(20,TimeUnit.SECONDS);
        return new Auth(a.isAuthenticated(),a.getLogin(),a.isAuthenticated()?"Signed in via GitHub Copilot":"Sign in to GitHub Copilot");
    }
    @Override public Auth status() throws Exception {
        if(closed)throw new IOException("Copilot is closed");
        // No CLI preparation, account directory or account probe without recorded login consent.
        if(!consent())return new Auth(false,null,"Sign in with GitHub");
        begin();
        try(var c=connect(true)){return auth(c);}finally{client=null;}
    }
    @Override public Auth login(Consumer<String> output) throws Exception {
        begin();
        ProcessBuilder pb=new ProcessBuilder(cli.toString(),"login","--device-code").directory(work.toFile()).redirectErrorStream(true);
        pb.environment().clear();pb.environment().putAll(safeEnvironment(System.getenv(),home));
        Process p=pb.start();loginProcess=p;
        Thread reader=Thread.startVirtualThread(()->{
            try(var r=p.inputReader(StandardCharsets.UTF_8)){
                String line;int total=0;
                while((line=r.readLine())!=null && (total+=line.length())<32_000) output.accept(redact(line)+"\n");
            }catch(IOException ignored){}
        });
        try {
            if(!p.waitFor(10,TimeUnit.MINUTES)){p.destroyForcibly();throw new IOException("GitHub device sign-in timed out");}
            reader.join(2000);checkCancelled();
            if(p.exitValue()!=0)throw new IOException("GitHub sign-in did not complete");
            try(var c=connect(true)) {
                Auth a=auth(c);
                if(a.authenticated())context.writeSetting("loginApproved","true");
                return a;
            }finally{client=null;}
        }finally{loginProcess=null;if(p.isAlive())p.destroyForcibly();}
    }
    @Override public Auth logout() throws Exception {
        begin();
        if(!consent())return new Auth(false,null,"Disconnected");
        try(var c=connect(true)){
            var a=c.getAuthStatus().get(20,TimeUnit.SECONDS);
            if(a.isAuthenticated()){
                c.getRpc().account.logout(AccountLogoutParams.builder().authInfo(UserAuthInfo.builder().host(a.getHost()).login(a.getLogin()).build()).build()).get(20,TimeUnit.SECONDS);
            }
            Auth result=auth(c);
            if(result.authenticated())throw new IOException("Copilot CLI is still signed in; use its /logout command to remove the account.");
            context.writeSetting("loginApproved","false");
            return result;
        }finally{client=null;}
    }
    @Override public List<CopilotProvider.Model> models() throws Exception {
        begin();if(!consent())throw new IOException("Sign in with GitHub first");
        try(var c=connect(true)){
            var current=auth(c);
            if(!current.authenticated())throw new IOException("GitHub Copilot sign-in is required.");
            if(expectedAccount!=null&&!Objects.equals(expectedAccount,current.login()))throw new IOException("GitHub account changed. Check connection before sending.");
            return c.listModels().get(30,TimeUnit.SECONDS).stream()
                .filter(m->m.id()!=null&&!m.id().isBlank())
                .map(m->new CopilotProvider.Model(m.id(),Objects.requireNonNullElse(m.name(),m.id()),
                    Objects.requireNonNullElse(m.supportedReasoningEfforts(),List.<String>of()))).toList();
        }finally{client=null;}
    }
    @Override public String request(String prompt,Consumer<String> delta) throws Exception {return request(prompt,"","",delta);}
    @Override public String request(String prompt,String model,String effort,Consumer<String> delta) throws Exception {
        begin();
        if(!consent())throw new IOException("Sign in with GitHub first");
        try(var c=connect(true)) {
            var current=auth(c);
            if(!current.authenticated())throw new IOException("GitHub Copilot sign-in is required.");
            if(expectedAccount!=null&&!Objects.equals(expectedAccount,current.login()))throw new IOException("GitHub account changed. Check connection before sending.");
            var options=sessionConfig(work);
            if(!model.isBlank())options.setModel(model);
            if(!effort.isBlank()){
                var selected=c.listModels().get(30,TimeUnit.SECONDS).stream().filter(m->model.equals(m.id())).findFirst()
                    .orElseThrow(()->new IOException("Selected model is not available."));
                if(selected.supportedReasoningEfforts()==null||!selected.supportedReasoningEfforts().contains(effort))
                    throw new IOException("Selected reasoning effort is not available for this model.");
                options.setInference(new SessionInferenceOptions().setReasoningEffort(effort));
            }
            try(var session=c.createSession(options).get(35,TimeUnit.SECONDS);
                var subscription=session.on(AssistantMessageDeltaEvent.class,e->delta.accept(e.getData().deltaContent()))) {
                var result=session.sendAndWait(new MessageOptions().setPrompt(prompt),120000L).get(125,TimeUnit.SECONDS);
                checkCancelled();
                if(result==null)throw new IOException("Copilot returned no response");
                return result.getData().content();
            }
        }finally{client=null;}
    }
    static String redact(String value){return TOKEN.matcher(value==null?"":value).replaceAll("[redacted]");}
    @Override public void cancel() {
        cancelled=true;
        var p=loginProcess;if(p!=null){p.descendants().forEach(ProcessHandle::destroyForcibly);p.destroyForcibly();}
        var c=client;if(c!=null)Thread.startVirtualThread(()->{try{c.forceStop();}catch(Exception ignored){}});
    }
    @Override public void close(){closed=true;cancel();}
}
