package ch.framedev.extensions.codex;
import ch.framedev.extensions.ExtensionContext;
import ch.framedev.assistant.ProjectEditSession;
import com.google.gson.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.lang.reflect.*;
import javax.swing.*;
import static org.junit.jupiter.api.Assertions.*;

class CodexCancellationTest {
    static <T>T edt(Callable<T> c)throws Exception{var task=new FutureTask<>(c);SwingUtilities.invokeAndWait(task);return task.get(10,TimeUnit.SECONDS);}
    static Object field(Object o,String name)throws Exception{var f=o.getClass().getDeclaredField(name);f.setAccessible(true);return f.get(o);}
    static void set(Object o,String name,Object value)throws Exception{var f=o.getClass().getDeclaredField(name);f.setAccessible(true);f.set(o,value);}
    static void invoke(Object o,String name)throws Exception{var m=o.getClass().getDeclaredMethod(name);m.setAccessible(true);m.invoke(o);}
    static void await(Callable<Boolean> condition)throws Exception{long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(9);while(!edt(condition)){if(System.nanoTime()>deadline)fail("Timed out waiting for cancellation");Thread.sleep(25);}}
    static CodexProcess server(Path home)throws Exception{
        String java=Path.of(System.getProperty("java.home"),"bin",System.getProperty("os.name").startsWith("Windows")?"java.exe":"java").toString();
        return new CodexProcess(List.of(java,"-cp",System.getProperty("java.class.path"),Fixture.class.getName()),home,ignored->{});
    }
    @Test void cancelWhileTurnPendingReleasesStageWithoutBlockingEdtAndRetryAvailable(@TempDir Path root)throws Exception{
        Path project=Files.createDirectory(root.resolve("live"));Path source=Files.writeString(project.resolve("Readme.md"),"unchanged");
        var extension=new CodexExtension();
        ExtensionContext context=(ExtensionContext)Proxy.newProxyInstance(ExtensionContext.class.getClassLoader(),new Class<?>[]{ExtensionContext.class},(p,m,args)->switch(m.getName()){
            case "runOnUiThread" -> {SwingUtilities.invokeLater((Runnable)args[0]);yield null;}
            default -> throw new UnsupportedOperationException(m.getName());
        });
        var transport=server(root.resolve("server"));
        try{
            edt(()->{set(extension,"context",context);invoke(extension,"build");set(extension,"client",transport);set(extension,"authenticated",true);set(extension,"busy",true);set(extension,"runningStage",true);invoke(extension,"updateButtons");return null;});
            var run=CodexExtension.class.getDeclaredMethod("runTurn",Path.class,List.class,String.class,boolean.class);run.setAccessible(true);
            var worker=Thread.startVirtualThread(()->{try{run.invoke(extension,project,List.of(source),"fixture",false);}catch(Exception ex){throw new RuntimeException(ex);}});
            await(()->Boolean.TRUE.equals(field(extension,"turnAccepted")));
            assertEquals("Working",edt(()->((JLabel)field(extension,"turnBadge")).getText()));
            Path stage=((ProjectEditSession)field(extension,"session")).stagingRoot();assertTrue(Files.isDirectory(stage));
            Path outside=Files.writeString(root.resolve("fixture.txt"),"fixture only");
            var request=new Gson().toJsonTree(Map.of("method","item/permissions/requestApproval","params",Map.of(
                    "threadId","fixture","turnId","turn","environmentId","local","cwd",stage.toString(),
                    "permissions",Map.of("fileSystem",Map.of("read",List.of(outside.toRealPath().toString())))))).getAsJsonObject();
            var approve=CodexExtension.class.getDeclaredMethod("approveExtra",CodexProcess.class,Path.class,JsonObject.class,Path.class);approve.setAccessible(true);
            @SuppressWarnings("unchecked") var decision=(CompletableFuture<JsonObject>)approve.invoke(extension,transport,stage,request,null);
            await(()->field(extension,"approvalDialog") instanceof JDialog dialog&&dialog.isShowing());
            var button=(JButton)field(extension,"cancel");
            long millis=edt(()->{long start=System.nanoTime();button.doClick(0);return TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-start);});
            assertTrue(millis<300,"Cancel blocked EDT for "+millis+" ms");
            assertEquals(CodexApprovals.deny("item/permissions/requestApproval"),decision.get(3,TimeUnit.SECONDS));
            assertNull(edt(()->field(extension,"approvalDialog")));
            await(()->!Boolean.TRUE.equals(field(extension,"busy"))&&!Boolean.TRUE.equals(field(extension,"runningStage")));
            assertFalse(transport.connected());assertFalse(Files.exists(stage));assertEquals("unchanged",Files.readString(source));
            assertTrue(edt(()->((JButton)field(extension,"connect")).isEnabled()));assertTrue(edt(()->((JTextArea)field(extension,"state")).getText().contains("Cancelled")));
            assertEquals("Cancelled",edt(()->((JLabel)field(extension,"turnBadge")).getText()));
            worker.join(1000);assertFalse(worker.isAlive());
            // A replacement connection can now send a fresh request, and the old
            // worker cannot reset the new busy/connection globals.
            try(var replacement=server(root.resolve("replacement"))){
                edt(()->{set(extension,"client",replacement);set(extension,"authenticated",true);set(extension,"cancelled",false);invoke(extension,"updateButtons");return null;});
                assertTrue(edt(()->((JButton)field(extension,"send")).isEnabled()));
                assertSame(replacement,field(extension,"client"));
                edt(()->{set(extension,"client",null);return null;});
            }
        }finally{transport.close();edt(()->{extension.close();return null;});}
    }
    @Test void pendingRequestCompletesOnCloseWithoutWaitingForReaderEof(@TempDir Path root)throws Exception{
        try(var transport=server(root)){
            var pending=transport.request("never-reply",Map.of());
            var stopping=CompletableFuture.supplyAsync(transport::stopAndWait);
            assertThrows(ExecutionException.class,()->pending.get(2,TimeUnit.SECONDS));
            assertTrue(stopping.get(7,TimeUnit.SECONDS));assertFalse(transport.connected());
            assertTrue(transport.stopAndWait());
        }
    }
    public static final class Fixture{
        public static void main(String[] args)throws Exception{
            var in=new BufferedReader(new InputStreamReader(System.in));var out=new PrintWriter(System.out,true);var gson=new Gson();
            for(String line;(line=in.readLine())!=null;){
                var req=JsonParser.parseString(line).getAsJsonObject();String method=req.get("method").getAsString();
                if(!req.has("id")||method.equals("never-reply"))continue;
                Object result;
                if(method.equals("thread/start")){
                    String cwd=req.getAsJsonObject("params").get("cwd").getAsString();
                    result=Map.of("activePermissionProfile",Map.of("id",CodexProcess.CHAT_PROFILE),"approvalPolicy","never","approvalsReviewer","user","cwd",cwd,"sandbox",Map.of("type","readOnly","networkAccess",false),"instructionSources",List.of(),"runtimeWorkspaceRoots",List.of(),"isolatedDynamicTools",true,"thread",Map.of("id","fixture","environments",List.of()));
                }else if(method.equals("turn/start"))result=Map.of("turn",Map.of("id","turn","status","inProgress"));
                else result=Map.of();
                out.println(gson.toJson(Map.of("id",req.get("id"),"result",result)));
            }
        }
    }
}