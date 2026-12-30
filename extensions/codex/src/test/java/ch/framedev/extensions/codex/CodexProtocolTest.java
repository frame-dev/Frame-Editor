package ch.framedev.extensions.codex;
import com.google.gson.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

class CodexProtocolTest {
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
        assertEquals("never",edit.get("approvalPolicy"));
        assertFalse(edit.containsKey("sandbox"));
        var response=new Gson().toJsonTree(Map.of("activePermissionProfile",Map.of("id",CodexProcess.EDIT_PROFILE),"approvalPolicy","never","cwd",staging.toString(),"sandbox",Map.of("type","workspaceWrite","networkAccess",false,"excludeTmpdirEnvVar",true,"excludeSlashTmp",true,"writableRoots",List.of()),"instructionSources",List.of(),"runtimeWorkspaceRoots",List.of(staging.toString()),"thread",Map.of("id","test","environments",List.of(Map.of("cwd",staging.toString(),"environmentId","local","runtimeWorkspaceRoots",List.of(staging.toString())))))).getAsJsonObject();
        assertDoesNotThrow(()->CodexProcess.verifyThread(response,staging,true));
        response.add("runtimeWorkspaceRoots",new Gson().toJsonTree(List.of(staging.getParent().toString())));
        assertThrows(java.io.IOException.class,()->CodexProcess.verifyThread(response,staging,true));
        response.remove("activePermissionProfile");
        assertThrows(java.io.IOException.class,()->CodexProcess.verifyThread(response,staging,true));
        var chatResponse=new Gson().toJsonTree(Map.of("activePermissionProfile",Map.of("id",CodexProcess.CHAT_PROFILE),"approvalPolicy","never","cwd",staging.toString(),"sandbox",Map.of("type","readOnly","networkAccess",false),"instructionSources",List.of(),"runtimeWorkspaceRoots",List.of(),"isolatedDynamicTools",true,"thread",Map.of("id","chat","environments",List.of()))).getAsJsonObject();
        assertDoesNotThrow(()->CodexProcess.verifyThread(chatResponse,staging,false));
        chatResponse.remove("isolatedDynamicTools");
        assertThrows(java.io.IOException.class,()->CodexProcess.verifyThread(chatResponse,staging,false));
        assertDoesNotThrow(()->assertTrue(CodexExtension.chatContext(Map.of(Path.of("a.py"),"print(42)")).contains("print(42)")));
        assertThrows(java.io.IOException.class,()->CodexExtension.chatContext(Map.of(Path.of("large.txt"),"x".repeat(300001))));
        assertEquals("app-server",CodexProcess.command(Path.of("codex")).get(1));
        assertEquals("--listen",CodexProcess.command(Path.of("codex-app-server")).get(1));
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
        try(var process=new CodexProcess(CodexProcess.command(executable),home,ignored->{})){
            process.initialize();
            var account=process.request("account/read",Map.of("refreshToken",false)).get(35,TimeUnit.SECONDS);
            assertTrue(account.has("account")&&account.get("account").isJsonNull(),"Never reuse a personal Codex account");
            var chat=process.request("thread/start",CodexProcess.threadParams(staging,false)).get(35,TimeUnit.SECONDS);
            CodexProcess.verifyThread(chat,staging,false);
            if(!artifact.os().equals("windows")){
                var edit=process.request("thread/start",CodexProcess.threadParams(staging,true)).get(35,TimeUnit.SECONDS);
                CodexProcess.verifyThread(edit,staging,true);
            } else {
                // Readiness only: do not trigger elevation or provision sandbox accounts in automated tests.
                var status=process.request("windowsSandbox/readiness",Map.of()).get(35,TimeUnit.SECONDS);
                assertTrue(Set.of("ready","notConfigured","updateRequired").contains(status.get("status").getAsString()));
            }
            System.out.println("Official Codex "+artifact.os()+" "+artifact.arch()+" no-account permission negotiation verified; no turn/start sent.");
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
                    denied=reply.has("error")&&reply.get("id").getAsInt()==777;
                    System.out.println(gson.toJson(Map.of("method","account/login/completed","params",Map.of("loginId","fixture","success",true))));
                }
                System.out.println(gson.toJson(Map.of("id",id,"result",result)));System.out.flush();
            }
        }
    }
}
