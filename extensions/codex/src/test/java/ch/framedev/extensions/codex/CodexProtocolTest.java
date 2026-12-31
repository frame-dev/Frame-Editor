package ch.framedev.extensions.codex;
import com.google.gson.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

class CodexProtocolTest {
    @Test void editDefaultsToEntireEligibleProjectScopeAndExplainsConflict(@TempDir Path root){
        var files=List.of(Path.of("README.md"),Path.of("review-test.txt"));
        assertArrayEquals(new int[]{0,1},CodexExtension.initialScope(files,root,root.resolve("README.md"),true));
        assertArrayEquals(new int[]{0},CodexExtension.initialScope(files,root,root.resolve("README.md"),false));
        assertTrue(CodexExtension.reviewApplyFailure(new java.io.IOException("Assistant cannot overwrite unselected file: review-test.txt")).contains("include that existing file"));
    }
    @Test void catalogAndSandboxBoundaries(@TempDir Path staging) {
        assertEquals(6,CodexArtifacts.ALL.size());
        assertEquals(6,CodexArtifacts.ALL.stream().map(a->a.os()+a.arch()).distinct().count());
        assertTrue(CodexArtifacts.ALL.stream().allMatch(a->a.sha256().matches("[a-f0-9]{64}")&&a.url().startsWith("https://github.com/openai/codex/")));
        var chat=CodexProcess.threadParams(staging,false);
        assertEquals(CodexProcess.CHAT_PROFILE,chat.get("permissions"));
        assertEquals(true,chat.get("isolatedDynamicTools"));
        assertEquals(List.of(),chat.get("environments"));
        var edit=CodexProcess.threadParams(staging,true);
        assertEquals(List.of(staging.toString()),edit.get("runtimeWorkspaceRoots"));
        assertEquals("on-request",edit.get("approvalPolicy"));assertEquals("user",edit.get("approvalsReviewer"));
        assertEquals(Map.of("request_permissions_tool",true),((Map<?,?>)edit.get("config")).get("features"));
        assertEquals(Map.of("request_permissions_tool",false),((Map<?,?>)chat.get("config")).get("features"));
        assertFalse(edit.containsKey("sandbox"));
        var response=new Gson().toJsonTree(Map.of("activePermissionProfile",Map.of("id",CodexProcess.EDIT_PROFILE),"approvalPolicy","on-request","approvalsReviewer","user","cwd",staging.toString(),"sandbox",Map.of("type","workspaceWrite","networkAccess",false,"excludeTmpdirEnvVar",true,"excludeSlashTmp",true,"writableRoots",List.of()),"instructionSources",List.of(),"runtimeWorkspaceRoots",List.of(staging.toString()),"thread",Map.of("id","test","environments",List.of(Map.of("cwd",staging.toString(),"environmentId","local","runtimeWorkspaceRoots",List.of(staging.toString())))))).getAsJsonObject();
        assertDoesNotThrow(()->CodexProcess.verifyThread(response,staging,true));
        response.add("runtimeWorkspaceRoots",new Gson().toJsonTree(List.of(staging.getParent().toString())));
        assertThrows(java.io.IOException.class,()->CodexProcess.verifyThread(response,staging,true));
        response.remove("activePermissionProfile");
        assertThrows(java.io.IOException.class,()->CodexProcess.verifyThread(response,staging,true));
        var chatResponse=new Gson().toJsonTree(Map.of("activePermissionProfile",Map.of("id",CodexProcess.CHAT_PROFILE),"approvalPolicy","never","approvalsReviewer","user","cwd",staging.toString(),"sandbox",Map.of("type","readOnly","networkAccess",false),"instructionSources",List.of(),"runtimeWorkspaceRoots",List.of(),"isolatedDynamicTools",true,"thread",Map.of("id","chat","environments",List.of()))).getAsJsonObject();
        assertDoesNotThrow(()->CodexProcess.verifyThread(chatResponse,staging,false));
        chatResponse.remove("isolatedDynamicTools");
        assertThrows(java.io.IOException.class,()->CodexProcess.verifyThread(chatResponse,staging,false));
        assertDoesNotThrow(()->assertTrue(CodexExtension.chatContext(Map.of(Path.of("a.py"),"print(42)")).contains("print(42)")));
        assertThrows(java.io.IOException.class,()->CodexExtension.chatContext(Map.of(Path.of("large.txt"),"x".repeat(300001))));
        assertEquals("app-server",CodexProcess.command(Path.of("codex")).get(1));
        assertEquals("--listen",CodexProcess.command(Path.of("codex-app-server")).get(1));
    }
    @Test void windowsMxcReadinessGuidanceAndNoLegacySetup(){
        if(System.getProperty("os.name","").startsWith("Windows")){
            var command=CodexProcess.command(Path.of("codex-app-server.exe"));
            assertTrue(command.contains("windows.sandbox=\"mxc\""));
            assertFalse(command.contains("windows.sandbox=\"elevated\""));
        }
        assertTrue(CodexExtension.sandboxReadinessMessage("ready").contains("no elevated setup required"));
        assertTrue(CodexExtension.sandboxReadinessMessage("updateRequired").contains("update is required"));
        assertTrue(CodexExtension.sandboxReadinessMessage("notConfigured").contains("not configured"));
        assertTrue(CodexExtension.sandboxReadinessMessage("arbitrary private value").contains("unknown"));
        assertFalse(CodexExtension.sandboxReadinessMessage("arbitrary private value").contains("private"));
    }
    @Test void protocolDeniesUnsolicitedApprovalAndReadsAccount(@TempDir Path home)throws Exception{
        String java=Path.of(System.getProperty("java.home"),"bin",System.getProperty("os.name").startsWith("Windows")?"java.exe":"java").toString();
        var notifications=new LinkedBlockingQueue<JsonObject>();
        try(var client=new CodexProcess(List.of(java,"-cp",System.getProperty("java.class.path"),Fixture.class.getName()),home,notifications::add)){
            client.initialize();
            var account=client.request("account/read",Map.of("refreshToken",false)).get(10,TimeUnit.SECONDS);
            assertEquals("chatgpt",account.getAsJsonObject("account").get("type").getAsString());
            var login=client.request("account/login/start",Map.of("type","chatgpt")).get(10,TimeUnit.SECONDS);
            assertEquals("https://auth.openai.com/test",login.get("authUrl").getAsString());
            assertTrue(client.request("account/logout",Map.of()).get(10,TimeUnit.SECONDS).get("denied").getAsBoolean());
            var notice=notifications.poll(10,TimeUnit.SECONDS);
            assertNotNull(notice);assertEquals("account/login/completed",notice.get("method").getAsString());
        }
    }
    @Test void additionalApprovalOnlyExactReadsAndManagedHosts(@TempDir Path root)throws Exception{
        Path stage=Files.createDirectory(root.resolve("stage")).toRealPath();
        Path file=Files.writeString(root.resolve("outside.txt"),"fixture").toRealPath();
        Path inside=Files.writeString(stage.resolve("inside.txt"),"fixture");
        Gson json=new Gson();
        var base=new LinkedHashMap<String,Object>(Map.of("threadId","thread","turnId","turn","environmentId","local","cwd",stage.toString()));
        java.util.function.Function<Map<String,Object>,JsonObject> req=p->json.toJsonTree(Map.of("method","item/permissions/requestApproval","params",p)).getAsJsonObject();
        base.put("permissions",Map.of("fileSystem",Map.of("read",List.of(file.toString()))));
        var allowed=CodexApprovals.offer(req.apply(base),stage,"thread","turn");
        assertNotNull(allowed);assertTrue(allowed.prompt().contains(file.toString()));assertEquals("turn",allowed.allowed().get("scope").getAsString());
        assertEquals("read",allowed.allowed().getAsJsonObject("permissions").getAsJsonObject("fileSystem").getAsJsonArray("entries").get(0).getAsJsonObject().get("access").getAsString());
        assertNull(CodexApprovals.offer(req.apply(base),stage,"thread","other"));
        for(var rejected:List.of(Map.of("fileSystem",Map.of("write",List.of(file.toString()))),
                Map.of("fileSystem",Map.of("read",List.of(root.toString()))),
                Map.of("fileSystem",Map.of("read",List.of(inside.toString()))),
                Map.of("network",Map.of("enabled",true)),
                Map.of("fileSystem",Map.of("entries",List.of(Map.of("path",Map.of("type","glob_pattern","pattern","*"),"access","read")))))){
            base.put("permissions",rejected);assertNull(CodexApprovals.offer(req.apply(base),stage,"thread","turn"));
        }
        var net=new LinkedHashMap<String,Object>(Map.of("threadId","thread","turnId","turn","environmentId","local","kind","command",
                "networkApprovalContext",Map.of("host","example.com","protocol","https"),"availableDecisions",List.of("accept","acceptForSession","decline")));
        java.util.function.Function<Map<String,Object>,JsonObject> cmd=p->json.toJsonTree(Map.of("method","item/commandExecution/requestApproval","params",p)).getAsJsonObject();
        var host=CodexApprovals.offer(cmd.apply(net),stage,"thread","turn");
        assertNotNull(host);assertTrue(host.prompt().contains("https://example.com"));assertEquals("accept",host.allowed().get("decision").getAsString());
        net.put("command","powershell arbitrary");assertNull(CodexApprovals.offer(cmd.apply(net),stage,"thread","turn"));
        net.remove("command");net.put("networkApprovalContext",Map.of("host","127.0.0.1","protocol","http"));assertNull(CodexApprovals.offer(cmd.apply(net),stage,"thread","turn"));
        assertEquals("decline",CodexApprovals.deny("item/commandExecution/requestApproval").get("decision").getAsString());
        assertTrue(CodexApprovals.deny("item/permissions/requestApproval").getAsJsonObject("permissions").isEmpty());
    }
    @Test void exactCommandApprovalIsOneTimeAndExplicitlyWarnsOfOutsideEffects(@TempDir Path root)throws Exception{
        Path stage=Files.createDirectory(root.resolve("stage")).toRealPath();
        var gson=new Gson();var params=new LinkedHashMap<String,Object>();
        params.putAll(Map.of("threadId","thread","turnId","turn","itemId","item","environmentId","local","kind","command",
                "command","mvn dependency:resolve", "cwd",stage.toString(),"availableDecisions",List.of("accept","acceptForSession","decline")));
        params.put("additionalPermissions",Map.of("network",Map.of("enabled",true),"fileSystem",Map.of("read",List.of(root.toString()))));
        java.util.function.Function<Map<String,Object>,JsonObject> req=p->gson.toJsonTree(Map.of("method","item/commandExecution/requestApproval","params",p)).getAsJsonObject();
        var offer=CodexApprovals.offer(req.apply(params),stage,"thread","turn");
        assertNotNull(offer);assertEquals(Set.of("decision"),offer.allowed().keySet());assertEquals("accept",offer.allowed().get("decision").getAsString());
        assertTrue(offer.prompt().contains("mvn dependency:resolve"));assertTrue(offer.prompt().contains(stage.toString()));
        assertTrue(offer.prompt().contains("outside the sandbox"));assertTrue(offer.prompt().contains("before the staged-file review"));
        assertTrue(offer.prompt().contains("network"));assertTrue(offer.prompt().contains("enabled"));
        assertNull(CodexApprovals.offer(req.apply(params),stage,"thread","stale"));
        params.put("cwd",root.toRealPath().toString());assertTrue(CodexApprovals.offer(req.apply(params),stage,"thread","turn").prompt().contains("Outside the staged project"));
        params.put("availableDecisions",List.of("acceptForSession","decline"));assertNull(CodexApprovals.offer(req.apply(params),stage,"thread","turn"));
        params.put("availableDecisions",List.of("accept"));params.put("command","x".repeat(12001));assertNull(CodexApprovals.offer(req.apply(params),stage,"thread","turn"));
        params.put("command","hidden\u202ecommand");assertNull(CodexApprovals.offer(req.apply(params),stage,"thread","turn"));
        params.put("command","git --version");params.put("cwd","");assertNull(CodexApprovals.offer(req.apply(params),stage,"thread","turn"));
        params.put("cwd",stage.toString());params.put("kind","stdin");assertNull(CodexApprovals.offer(req.apply(params),stage,"thread","turn"));
        assertNull(CodexApprovals.offer(gson.toJsonTree(Map.of("method","item/fileChange/requestApproval","params",params)).getAsJsonObject(),stage,"thread","turn"));
        assertTrue(CodexProcess.command(Path.of("codex")).stream().anyMatch(a->a.startsWith("shell_environment_policy.include_only=")&&a.contains("PATH")&&!a.contains("API_KEY")));
    }
    @Test void buildHintDistinguishesRestrictedVisibilityFromMissingMaven(@TempDir Path root)throws Exception{
        Path stage=Files.createDirectory(root.resolve("stage"));
        Path bin=Files.createDirectory(root.resolve("Maven tool bin"));
        boolean windows=System.getProperty("os.name").startsWith("Windows");
        Path launcher=Files.writeString(bin.resolve(windows?"mvn.cmd":"mvn"),"fixture, never executed");
        if(!windows)assertTrue(launcher.toFile().setExecutable(true));
        String path=bin.toString()+java.io.File.pathSeparator+root.resolve("unrelated-private-path");
        assertEquals(launcher.toRealPath(),CodexBuildHints.findMaven(path,windows).orElseThrow());
        String hint=CodexBuildHints.editInstructions(stage,"run mvn clean package",path,System.getProperty("os.name"));
        assertTrue(hint.contains(new Gson().toJson(launcher.toRealPath().toString())));
        assertTrue(hint.contains("sandbox_permissions=require_escalated"));
        assertTrue(hint.contains("staged workspace as its working directory"));
        assertTrue(hint.contains("does not prove that the tool is missing"));
        assertFalse(hint.contains("unrelated-private-path"));
        String unrelated=CodexBuildHints.editInstructions(stage,"explain this file",path,System.getProperty("os.name"));
        assertFalse(unrelated.contains(new Gson().toJson(launcher.toRealPath().toString())));
        Files.writeString(stage.resolve("pom.xml"),"<project/>");
        assertTrue(CodexBuildHints.editInstructions(stage,"build the project",path,System.getProperty("os.name")).contains("Frame resolved"));
        assertFalse(CodexBuildHints.editInstructions(stage,"run mvn clean package",root.resolve("missing").toString(),System.getProperty("os.name")).contains("Frame resolved"));
        assertTrue(CodexBuildHints.findMaven("relative-folder",windows).isEmpty());
    }
    @Test void verifiedMavenDistributionDirectoryCanStillBeOfferedForRead(@TempDir Path root)throws Exception{
        Path stage=Files.createDirectory(root.resolve("stage")).toRealPath();
        Path distro=Files.createDirectory(root.resolve("apache-maven")).toRealPath();
        Path bin=Files.createDirectory(distro.resolve("bin"));
        Files.createDirectory(distro.resolve("lib"));Files.createDirectory(distro.resolve("boot"));
        boolean windows=System.getProperty("os.name").startsWith("Windows");
        Path launcher=Files.writeString(bin.resolve(windows?"mvn.cmd":"mvn"),"fixture, never executed");
        if(!windows)assertTrue(launcher.toFile().setExecutable(true));
        assertEquals(distro,CodexBuildHints.mavenReadRoot(stage,"run mvn clean package",bin.toString(),System.getProperty("os.name")).orElseThrow());
        assertTrue(CodexBuildHints.mavenReadRoot(stage,"unrelated task",bin.toString(),System.getProperty("os.name")).isEmpty());
        assertTrue(CodexBuildHints.editInstructions(stage,"run mvn clean package",bin.toString(),System.getProperty("os.name")).contains("read-only access for the current turn"));
        var gson=new Gson();
        var base=new LinkedHashMap<String,Object>(Map.of("threadId","t","turnId","turn","environmentId","local","cwd",stage.toString()));
        java.util.function.Function<Map<String,Object>,JsonObject> req=p->gson.toJsonTree(Map.of("method","item/permissions/requestApproval","params",p)).getAsJsonObject();
        base.put("permissions",Map.of("fileSystem",Map.of("read",List.of(distro.toString()))));
        assertNotNull(CodexApprovals.offer(req.apply(base),stage,"t","turn"));
        var offered=CodexApprovals.offer(req.apply(base),stage,"t","turn",distro);
        assertNotNull(offered);
        assertTrue(offered.prompt().contains("entire verified Maven installation directory"));
        assertTrue(offered.prompt().contains(distro.toString()));
        assertEquals("turn",offered.allowed().get("scope").getAsString());
        var granted=offered.allowed().getAsJsonObject("permissions");
        assertFalse(granted.has("network"));
        assertEquals("read",granted.getAsJsonObject("fileSystem").getAsJsonArray("entries").get(0).getAsJsonObject().get("access").getAsString());
        base.put("permissions",Map.of("fileSystem",Map.of("read",List.of(root.toRealPath().toString()))));
        assertNull(CodexApprovals.offer(req.apply(base),stage,"t","turn",distro));
        base.put("permissions",Map.of("fileSystem",Map.of("write",List.of(distro.toString()))));
        assertNull(CodexApprovals.offer(req.apply(base),stage,"t","turn",distro));
        base.put("permissions",Map.of("network",Map.of("enabled",true),"fileSystem",Map.of("read",List.of(distro.toString()))));
        assertNull(CodexApprovals.offer(req.apply(base),stage,"t","turn",distro));
    }
    @Test void exactOrdinaryFolderReadIsScopedToCurrentTurnAndFailsClosed(@TempDir Path root)throws Exception{
        Path stage=Files.createDirectory(root.resolve("stage")).toRealPath();
        Path folder=Files.createDirectory(root.resolve("ordinary-project")).toRealPath();
        Path sub=Files.createDirectory(folder.resolve("src"));
        Files.writeString(sub.resolve("Example.java"),"class Example {}");
        var gson=new Gson();
        var base=new LinkedHashMap<String,Object>(Map.of("threadId","t","turnId","turn","environmentId","local","cwd",stage.toString()));
        java.util.function.Function<Map<String,Object>,JsonObject> req=p->gson.toJsonTree(Map.of("method","item/permissions/requestApproval","params",p)).getAsJsonObject();
        base.put("permissions",Map.of("fileSystem",Map.of("read",List.of(folder.toString()))));
        var offer=CodexApprovals.offer(req.apply(base),stage,"t","turn");
        assertNotNull(offer);assertTrue(offer.prompt().contains("recursive READ-ONLY"));assertTrue(offer.prompt().contains("sensitive information"));
        assertTrue(offer.prompt().contains("Folder (recursive): "+folder));
        assertEquals("turn",offer.allowed().get("scope").getAsString());
        var grant=offer.allowed().getAsJsonObject("permissions");
        assertEquals(Set.of("fileSystem"),grant.keySet());
        var fs=grant.getAsJsonObject("fileSystem");assertTrue(fs.get("write").isJsonNull());
        var exact=fs.getAsJsonArray("entries").get(0).getAsJsonObject();
        assertEquals("read",exact.get("access").getAsString());assertEquals("path",exact.getAsJsonObject("path").get("type").getAsString());assertEquals(folder.toString(),exact.getAsJsonObject("path").get("path").getAsString());
        assertNull(CodexApprovals.offer(req.apply(base),stage,"t","obsolete"));
        assertNull(CodexApprovals.offer(req.apply(base),stage,"another","turn"));
        assertTrue(CodexApprovals.deny("item/permissions/requestApproval").getAsJsonObject("permissions").isEmpty(),"Dismiss/cancel response grants nothing");
        base.put("permissions",Map.of("fileSystem",Map.of("entries",List.of(Map.of("path",Map.of("type","path","path",folder.toString()),"access","read")))));
        assertEquals(offer.allowed(),CodexApprovals.offer(req.apply(base),stage,"t","turn").allowed());
        for(Path denied:List.of(root.toRealPath(),folder.getRoot(),Path.of(System.getProperty("user.home")).toRealPath(),stage)){
            base.put("permissions",Map.of("fileSystem",Map.of("read",List.of(denied.toString()))));
            assertNull(CodexApprovals.offer(req.apply(base),stage,"t","turn"),"No broad root or staged root grant");
        }
        base.put("permissions",Map.of("fileSystem",Map.of("read",List.of(folder.toString()),"write",List.of(folder.toString()))));
        assertNull(CodexApprovals.offer(req.apply(base),stage,"t","turn"));
        base.put("permissions",Map.of("network",Map.of("enabled",true),"fileSystem",Map.of("read",List.of(folder.toString()))));
        assertNull(CodexApprovals.offer(req.apply(base),stage,"t","turn"));
        base.put("permissions",Map.of("fileSystem",Map.of("read",List.of(folder.toString()))));
        Path secret=Files.createDirectory(sub.resolve(".ssh"));
        assertNull(CodexApprovals.offer(req.apply(base),stage,"t","turn"),"Post-offer revalidation detects new sensitive directory");
        Files.delete(secret);
        Path env=Files.writeString(sub.resolve(".env.local"),"dummy fixture");
        assertNull(CodexApprovals.offer(req.apply(base),stage,"t","turn"));Files.delete(env);
        Path link=sub.resolve("redirect");boolean linkCreated=false;
        try{Files.createSymbolicLink(link,stage);linkCreated=true;}catch(java.io.IOException|UnsupportedOperationException|SecurityException unavailable){}
        if(linkCreated){
            assertNull(CodexApprovals.offer(req.apply(base),stage,"t","turn"),"A folder containing a link is rejected");
            Files.delete(link);
        }
        assertNotNull(CodexApprovals.offer(req.apply(base),stage,"t","turn"));
    }
    @Test void officialRuntimeNegotiatesWithoutAccountOrInference(@TempDir Path fixture)throws Exception{
        org.junit.jupiter.api.Assumptions.assumeTrue("true".equalsIgnoreCase(System.getenv("FRAME_TEST_CODEX_NATIVE")),"Explicit official runtime smoke");
        Path isolatedHome=Files.createDirectory(fixture.resolve("isolated-home")).toRealPath();
        String java=Path.of(System.getProperty("java.home"),"bin",System.getProperty("os.name").startsWith("Windows")?"java.exe":"java").toString();
        Path log=fixture.resolve("native-smoke.log");
        Process nativeTest=new ProcessBuilder(java,"-Duser.home="+isolatedHome,"-cp",System.getProperty("java.class.path"),NativeFixture.class.getName(),fixture.toRealPath().toString()).redirectErrorStream(true).redirectOutput(log.toFile()).start();
        try {
            assertTrue(nativeTest.waitFor(8,TimeUnit.MINUTES),"Official runtime smoke timed out");
            assertEquals(0,nativeTest.exitValue(),()->"Isolated official runtime smoke failed: "+readSmokeLog(log));
            assertTrue(Files.readString(log).contains("no turn/start sent."),"Native permission negotiation completion missing");
        } finally { if(nativeTest.isAlive()){nativeTest.descendants().forEach(ProcessHandle::destroyForcibly);nativeTest.destroyForcibly();} }
    }
    private static String readSmokeLog(Path log){try{return Files.readString(log);}catch(Exception failure){return failure.toString();}}
    public static final class NativeFixture {
      public static void main(String[] args)throws Exception{
        Path fixture=Path.of(args[0]).toRealPath();
        Path isolatedHome=fixture.resolve("isolated-home");
        Path tools=ch.framedev.config.ManagedToolDownloads.toolsRoot();
        assertEquals(isolatedHome.resolve(".framedev/tools").normalize(),tools);
        var artifact=ch.framedev.config.ManagedToolDownloads.select(CodexArtifacts.ALL).orElseThrow();
        Path executable=ch.framedev.config.ManagedToolDownloads.install(artifact,tools.resolve("codex-native-fixture"));
        assertTrue(executable.startsWith(tools));
        Path home=Files.createDirectory(fixture.resolve("empty-account"));
        Path staging=Files.createDirectory(fixture.resolve("staging"));
        var nativeMxcUnavailable=new java.util.concurrent.atomic.AtomicBoolean();
        try(var process=new CodexProcess(CodexProcess.command(executable),home,ignored->{},error->{
            // This process has an empty account home and never sends a model turn.
            // Keep diagnostic output bounded and redact obvious sensitive value patterns.
            String raw=CodexApprovals.string(error,"message");
            if(raw.toLowerCase(Locale.ROOT).contains("native mxc is unavailable on this executor"))nativeMxcUnavailable.set(true);
            String message=raw.replaceAll("[\\r\\n\\p{Cntrl}]"," ")
                    .replaceAll("(?i)(bearer\\s+|(?:token|secret|password|api[_-]?key)\\s*[:=]\\s*)[^\\s,;]+","$1[redacted]");
            System.out.println("Isolated native error: "+message.substring(0,Math.min(1000,message.length())));
        })){
            process.initialize();
            var account=process.request("account/read",Map.of("refreshToken",false)).get(35,TimeUnit.SECONDS);
            assertTrue(account.has("account")&&account.get("account").isJsonNull(),"Never reuse a personal Codex account");
            var chat=process.request("thread/start",CodexProcess.threadParams(staging,false)).get(35,TimeUnit.SECONDS);
            CodexProcess.verifyThread(chat,staging,false);
            if(artifact.os().equals("windows")){
                // MXC is an official backend; no elevation or legacy setup in automated tests.
                var status=process.request("windowsSandbox/readiness",Map.of()).get(35,TimeUnit.SECONDS);
                assertEquals("ready",status.get("status").getAsString(),"Official Windows MXC readiness");
            }
            try {
                var edit=process.request("thread/start",CodexProcess.threadParams(staging,true)).get(35,TimeUnit.SECONDS);
                CodexProcess.verifyThread(edit,staging,true);
            } catch (ExecutionException rejected) {
                // Hosted Windows VMs can lack native MXC even after readiness reports ready.
                // Only the explicit hosted CI capability exercise may accept this exact
                // upstream refusal; real Windows machines must pass strict negotiation.
                boolean hostedCapabilityCheck=artifact.os().equals("windows")
                    && "true".equalsIgnoreCase(System.getenv("GITHUB_ACTIONS"))
                    && "true".equalsIgnoreCase(System.getenv("FRAME_TEST_CODEX_HOSTED_MXC_UNAVAILABLE"));
                if(!hostedCapabilityCheck || !nativeMxcUnavailable.get()
                    || !(rejected.getCause() instanceof CodexProcess.RequestFailure failure)
                    || failure.code!=-32603 || !"native Windows MXC unavailable on this executor".equals(failure.category))throw rejected;
                assertTrue(process.connected(),"An unavailable sandbox must reject edit without silently selecting a fallback");
                System.out.println("Hosted Windows has no native MXC: actual edit negotiation rejected safely; no unsupported sandbox fallback; no turn/start sent.");
                return;
            }
            // Also negotiate the explicitly selected built-in Full access profile in this empty
            // synthetic project. Do not start a turn, run any command, or use a real account.
            var full=process.request("thread/start",CodexProcess.fullAccessParams(staging,"")).get(35,TimeUnit.SECONDS);
            CodexProcess.verifyFullAccessThread(full,staging);
            System.out.println("Official Codex "+artifact.os()+" "+artifact.arch()+" no-account Chat, restricted Edit and Full access profile negotiation verified; no turn/start sent.");
        }
    }
    }
    @Test void toolFreeTurnUsesVerifiedThreadAndRetainsConnectionAfterRejection(@TempDir Path home)throws Exception{
        var params=CodexProcess.turnParams("test-thread","fixture prompt");
        assertEquals(Set.of("threadId","input"),params.keySet());
        assertFalse(params.containsKey("cwd"));assertFalse(params.containsKey("approvalPolicy"));
        String java=Path.of(System.getProperty("java.home"),"bin",System.getProperty("os.name").startsWith("Windows")?"java.exe":"java").toString();
        var events=new LinkedBlockingQueue<JsonObject>();
        try(var client=new CodexProcess(List.of(java,"-cp",System.getProperty("java.class.path"),TurnFixture.class.getName()),home,events::add)){
            client.initialize();
            var rejected=assertThrows(ExecutionException.class,()->client.request("turn/start",CodexProcess.turnParams("test-thread","reject")).get(10,TimeUnit.SECONDS));
            assertInstanceOf(CodexProcess.RequestFailure.class,rejected.getCause());
            assertTrue(CodexExtension.turnFailure("Starting Codex turn",rejected).contains("restricted environment"));
            assertTrue(client.connected(),"Request rejection must not disconnect transport");
            var result=client.request("turn/start",params).get(10,TimeUnit.SECONDS);
            assertEquals("turn-1",result.getAsJsonObject("turn").get("id").getAsString());
            var delta=events.poll(10,TimeUnit.SECONDS);assertNotNull(delta);assertEquals("item/agentMessage/delta",delta.get("method").getAsString());
            assertEquals("fixture reply",delta.getAsJsonObject("params").get("delta").getAsString());
            var completed=events.poll(10,TimeUnit.SECONDS);assertNotNull(completed);assertEquals("turn/completed",completed.get("method").getAsString());
            assertTrue(client.connected());
        }
    }
    public static final class TurnFixture {
        public static void main(String[] args){
            var scanner=new Scanner(System.in,java.nio.charset.StandardCharsets.UTF_8);var gson=new Gson();
            while(scanner.hasNextLine()){
                var msg=JsonParser.parseString(scanner.nextLine()).getAsJsonObject();if(!msg.has("id"))continue;
                long id=msg.get("id").getAsLong();String method=msg.get("method").getAsString();
                if(!method.equals("turn/start")){System.out.println(gson.toJson(Map.of("id",id,"result",Map.of())));System.out.flush();continue;}
                var p=msg.getAsJsonObject("params");
                if(!p.keySet().equals(Set.of("threadId","input")))throw new AssertionError("Unexpected override");
                String input=p.getAsJsonArray("input").get(0).getAsJsonObject().get("text").getAsString();
                if(input.equals("reject")){System.out.println(gson.toJson(Map.of("id",id,"error",Map.of("code",-32600,"message","invalid environment override"))));System.out.flush();continue;}
                System.out.println(gson.toJson(Map.of("id",id,"result",Map.of("turn",Map.of("id","turn-1","status","inProgress")))));
                System.out.println(gson.toJson(Map.of("method","item/agentMessage/delta","params",Map.of("threadId","test-thread","delta","fixture reply"))));
                System.out.println(gson.toJson(Map.of("method","turn/completed","params",Map.of("threadId","test-thread","turn",Map.of("id","turn-1","status","completed")))));System.out.flush();
            }
        }
    }
    public static final class Fixture {
        public static void main(String[] args) throws Exception {
            var scanner=new Scanner(System.in,java.nio.charset.StandardCharsets.UTF_8);
            var gson=new Gson();boolean denied=false;
            while(scanner.hasNextLine()){
                var msg=JsonParser.parseString(scanner.nextLine()).getAsJsonObject();
                if(msg.has("error")){denied=msg.get("id").getAsInt()==777;continue;}
                if(!msg.has("id"))continue;
                long id=msg.get("id").getAsLong();
                Map<String,?> result=switch(msg.get("method").getAsString()){
                    case "initialize"->Map.of();
                    case "account/read"->Map.of("account",Map.of("type","chatgpt","planType","mock"));
                    case "account/login/start"->Map.of("type","chatgpt","authUrl","https://auth.openai.com/test","loginId","fixture");
                    case "account/logout"->Map.of("denied",denied);
                    default->Map.of();
                };
                if(msg.get("method").getAsString().equals("account/login/start")){
                    System.out.println(gson.toJson(Map.of("id",777,"method","item/commandExecution/requestApproval","params",Map.of())));
                    var reply=JsonParser.parseString(scanner.nextLine()).getAsJsonObject();
                    denied=(reply.has("error")||reply.has("result")&&"decline".equals(reply.getAsJsonObject("result").get("decision").getAsString()))&&reply.get("id").getAsInt()==777;
                    System.out.println(gson.toJson(Map.of("method","account/login/completed","params",Map.of("loginId","fixture","success",true))));
                }
                System.out.println(gson.toJson(Map.of("id",id,"result",result)));System.out.flush();
            }
        }
    }
}
