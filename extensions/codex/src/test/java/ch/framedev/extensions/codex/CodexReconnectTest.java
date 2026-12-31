package ch.framedev.extensions.codex;

import ch.framedev.extensions.ExtensionContext;
import com.google.gson.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import javax.swing.*;
import java.awt.Component;
import java.awt.Container;
import java.awt.Window;
import java.io.*;
import java.lang.reflect.Proxy;
import java.nio.file.*;
import java.util.*;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

class CodexReconnectTest {
    private static final Gson JSON=new Gson();
    private record Harness(CodexExtension extension,Path calls,AtomicInteger connections,List<CodexProcess> transports) {}
    private static Harness create(Path root,boolean authenticated,CountDownLatch start,CountDownLatch release)throws Exception{
        Path calls=root.resolve("calls.log");Path executable=Files.writeString(root.resolve("not-an-executable"),"fixture marker, not executed");
        var connections=new AtomicInteger();var transports=new CopyOnWriteArrayList<CodexProcess>();
        String java=Path.of(System.getProperty("java.home"),"bin",CodexProcess.windows(System.getProperty("os.name"))?"java.exe":"java").toString();
        var extension=new CodexExtension((path,home,events)->{
            assertEquals(executable.toAbsolutePath(),path);connections.incrementAndGet();
            if(start!=null){start.countDown();if(!release.await(8,TimeUnit.SECONDS))throw new IOException("fixture connection gate");}
            var transport=new CodexProcess(List.of(java,"-cp",System.getProperty("java.class.path"),Fixture.class.getName(),calls.toString(),Boolean.toString(authenticated)),home,events);
            transports.add(transport);return transport;
        });
        ExtensionContext context=(ExtensionContext)Proxy.newProxyInstance(ExtensionContext.class.getClassLoader(),new Class<?>[]{ExtensionContext.class},(p,m,args)->switch(m.getName()){
            case "runOnUiThread"->{SwingUtilities.invokeLater((Runnable)args[0]);yield null;}
            case "dataDirectory"->root;
            case "projectFolder"->null;
            case "activeProfileName"->Optional.empty();
            case "readSetting"->"executable".equals(args[0])?Optional.of(executable.toString()):Optional.empty();
            case "writeSetting"->null;
            default->throw new UnsupportedOperationException(m.getName());
        });
        CodexCancellationTest.edt(()->{CodexCancellationTest.set(extension,"context",context);CodexCancellationTest.invoke(extension,"build");return null;});
        return new Harness(extension,calls,connections,transports);
    }
    private static void close(Harness harness)throws Exception{
        var extension=harness.extension();
        CodexProcess transport=CodexCancellationTest.edt(()->(CodexProcess)CodexCancellationTest.field(extension,"client"));
        CodexCancellationTest.edt(()->{extension.close();return null;});
        // Extension shutdown correctly returns promptly on EDT; wait for the owned fixture
        // process separately so JUnit can remove its working directory on Windows.
        if(transport!=null)assertTrue(transport.stopAndWait(),"fixture process fully stopped");
        for(var fixture:harness.transports())assertTrue(fixture.stopAndWait(),"owned fixture fully stopped");
    }
    private static JDialog toolFreeDialog(){
        for(var w:Window.getWindows())if(w instanceof JDialog d&&d.isShowing()&&d.getTitle().equals("Tool-free Chat"))return d;
        return null;
    }
    private static Component find(Container parent,String name){
        for(Component c:parent.getComponents()){if(name.equals(c.getName()))return c;if(c instanceof Container child){var found=find(child,name);if(found!=null)return found;}}return null;
    }
    private static void send(CodexExtension extension,String prompt)throws Exception{
        CodexCancellationTest.edt(()->{
            ((JTextArea)CodexCancellationTest.field(extension,"prompt")).setText(prompt);
            var button=(JButton)CodexCancellationTest.field(extension,"send");assertTrue(button.isEnabled());button.doClick(0);return null;
        });
    }
    private static void accept()throws Exception{
        CodexCancellationTest.await(()->toolFreeDialog()!=null);
        CodexCancellationTest.edt(()->{((JButton)find(toolFreeDialog(),"codexDialogAllow")).doClick(0);return null;});
    }
    private static List<String> methods(Path calls)throws IOException{return Files.exists(calls)?Files.readAllLines(calls):List.of();}
    @Test void freshAutomaticConsentWarmsExistingAccountOnly(@TempDir Path root)throws Exception{
        Assumptions.assumeFalse(java.awt.GraphicsEnvironment.isHeadless());
        var h=create(root,true,null,null);var extension=h.extension();
        var auto=CodexExtension.class.getDeclaredMethod("requestInlineSuggestion",boolean.class);auto.setAccessible(true);
        try{
            SwingUtilities.invokeLater(()->{try{auto.invoke(extension,true);}catch(Exception error){throw new RuntimeException(error);}});
            CodexCancellationTest.await(()->inlineConsent()!=null);
            assertEquals(0,h.connections().get(),"no connection or code before first-use consent");
            CodexCancellationTest.edt(()->{inlineConsent().setValue(JOptionPane.YES_OPTION);return null;});
            CodexCancellationTest.await(()->Boolean.TRUE.equals(CodexCancellationTest.field(extension,"authenticated"))&&!Boolean.TRUE.equals(CodexCancellationTest.field(extension,"busy"))&&!Boolean.TRUE.equals(CodexCancellationTest.field(extension,"modelsLoading")));
            assertEquals(1,h.connections().get());
            assertTrue(methods(h.calls()).contains("account/read"));assertTrue(methods(h.calls()).contains("model/list"));
            assertFalse(methods(h.calls()).contains("turn/start"));assertFalse(methods(h.calls()).contains("account/login/start"));
        }finally{close(h);}
    }
    private static JOptionPane inlineConsent(){
        for(var w:Window.getWindows())if(w instanceof JDialog dialog&&dialog.isShowing()&&dialog.getTitle().equals("Enable automatic Codex suggestions?"))
            for(Component c:dialog.getContentPane().getComponents())if(c instanceof JOptionPane pane)return pane;
        return null;
    }
    @Test void automaticInlineInitialConnectionDoesNotLoginOrTransmitSource(@TempDir Path root)throws Exception{
        var h=create(root,true,null,null);var extension=h.extension();
        var auto=CodexExtension.class.getDeclaredMethod("requestInlineSuggestion",boolean.class);auto.setAccessible(true);
        try{
            CodexCancellationTest.edt(()->{
                CodexCancellationTest.set(extension,"autoInlineEnabled",true);CodexCancellationTest.set(extension,"autoInlineConsented",true);
                auto.invoke(extension,true);return null;
            });
            CodexCancellationTest.await(()->Boolean.TRUE.equals(CodexCancellationTest.field(extension,"authenticated"))&&!Boolean.TRUE.equals(CodexCancellationTest.field(extension,"busy"))&&!Boolean.TRUE.equals(CodexCancellationTest.field(extension,"modelsLoading")));
            assertEquals(1,h.connections().get());assertTrue(methods(h.calls()).contains("account/read"));assertTrue(methods(h.calls()).contains("model/list"));
            assertFalse(methods(h.calls()).contains("turn/start"));assertFalse(methods(h.calls()).contains("account/login/start"));
            assertTrue(CodexCancellationTest.edt(()->((JTextArea)CodexCancellationTest.field(extension,"state")).getText().contains("Connected.")));
            var disconnect=CodexExtension.class.getDeclaredMethod("disconnectFromSettings",boolean.class);disconnect.setAccessible(true);
            CodexCancellationTest.edt(()->{disconnect.invoke(extension,false);return null;});
            CodexCancellationTest.await(()->!Boolean.TRUE.equals(CodexCancellationTest.field(extension,"busy")));
            CodexCancellationTest.edt(()->{auto.invoke(extension,true);return null;});
            assertEquals(1,h.connections().get(),"explicit disconnect is respected");
        }finally{close(h);}
    }
    @Test void automaticInlineRecoversKnownConnectionLossOnceWithoutLoginLoop(@TempDir Path root)throws Exception{
        var h=create(root,true,null,null);var extension=h.extension();
        var auto=CodexExtension.class.getDeclaredMethod("requestInlineSuggestion",boolean.class);auto.setAccessible(true);
        var detach=CodexExtension.class.getDeclaredMethod("detachClient");detach.setAccessible(true);
        try{
            CodexCancellationTest.edt(()->{
                CodexCancellationTest.set(extension,"autoInlineEnabled",true);CodexCancellationTest.set(extension,"autoInlineConsented",true);
                auto.invoke(extension,true);return null;
            });
            CodexCancellationTest.await(()->Boolean.TRUE.equals(CodexCancellationTest.field(extension,"authenticated"))&&!Boolean.TRUE.equals(CodexCancellationTest.field(extension,"busy"))&&!Boolean.TRUE.equals(CodexCancellationTest.field(extension,"modelsLoading")));
            var first=CodexCancellationTest.edt(()->(CodexProcess)detach.invoke(extension));
            assertTrue(first.stopAndWait());assertFalse((Boolean)CodexCancellationTest.field(extension,"automaticInlineConnectAttempted"));
            CodexCancellationTest.edt(()->{auto.invoke(extension,true);return null;});
            CodexCancellationTest.await(()->Boolean.TRUE.equals(CodexCancellationTest.field(extension,"authenticated"))&&!Boolean.TRUE.equals(CodexCancellationTest.field(extension,"busy"))&&!Boolean.TRUE.equals(CodexCancellationTest.field(extension,"modelsLoading")));
            assertEquals(2,h.connections().get());
            var second=CodexCancellationTest.edt(()->(CodexProcess)detach.invoke(extension));assertTrue(second.stopAndWait());
            CodexCancellationTest.edt(()->{auto.invoke(extension,true);return null;});
            assertEquals(2,h.connections().get(),"second loss before a successful turn cannot cause a reconnect loop");
            assertFalse(methods(h.calls()).contains("turn/start"));assertFalse(methods(h.calls()).contains("account/login/start"));
        }finally{close(h);}
    }
    @Test void explicitSendReconnectsOnlyOnceThenNormalChatRetainsConnection(@TempDir Path root)throws Exception{
        Assumptions.assumeFalse(java.awt.GraphicsEnvironment.isHeadless());
        var h=create(root,true,null,null);var extension=h.extension();
        try{
            send(extension,"first fixture");
            CodexCancellationTest.await(()->toolFreeDialog()!=null);
            assertEquals(1,h.connections().get());assertFalse(methods(h.calls()).contains("turn/start"));
            assertTrue(methods(h.calls()).contains("account/read"));assertTrue(methods(h.calls()).contains("model/list"));
            accept();
            CodexCancellationTest.await(()->!Boolean.TRUE.equals(CodexCancellationTest.field(extension,"busy")));
            assertEquals(1,Collections.frequency(methods(h.calls()),"turn/start"));
            assertNotNull(CodexCancellationTest.field(extension,"client"));
            assertNull(CodexCancellationTest.field(extension,"queuedSend"));
            var disconnect=CodexExtension.class.getDeclaredMethod("disconnectFromSettings",boolean.class);disconnect.setAccessible(true);
            CodexCancellationTest.edt(()->{disconnect.invoke(extension,false);return null;});
            CodexCancellationTest.await(()->!Boolean.TRUE.equals(CodexCancellationTest.field(extension,"busy")));
            assertNull(CodexCancellationTest.field(extension,"client"));
            send(extension,"second fixture");accept();
            CodexCancellationTest.await(()->!Boolean.TRUE.equals(CodexCancellationTest.field(extension,"busy")));
            assertEquals(2,h.connections().get());assertEquals(2,Collections.frequency(methods(h.calls()),"turn/start"));
            assertFalse(methods(h.calls()).contains("account/login/start"));
        }finally{close(h);}
    }
    @Test void noAccountOrChangedDraftDoesNotSendOrLogin(@TempDir Path root)throws Exception{
        var absent=create(Files.createDirectory(root.resolve("absent")),false,null,null);
        try{
            send(absent.extension(),"keep me");
            CodexCancellationTest.await(()->CodexCancellationTest.field(absent.extension(),"queuedSend")==null);
            assertEquals("keep me",CodexCancellationTest.edt(()->((JTextArea)CodexCancellationTest.field(absent.extension(),"prompt")).getText()));
            assertTrue(CodexCancellationTest.edt(()->((JTextArea)CodexCancellationTest.field(absent.extension(),"state")).getText().contains("Sign in")));
            assertFalse(methods(absent.calls()).contains("turn/start"));assertFalse(methods(absent.calls()).contains("account/login/start"));
        }finally{close(absent);}
        var started=new CountDownLatch(1);var release=new CountDownLatch(1);
        var changed=create(Files.createDirectory(root.resolve("changed")),true,started,release);
        try{
            send(changed.extension(),"original draft");
            assertTrue(started.await(5,TimeUnit.SECONDS));
            CodexCancellationTest.edt(()->{((JTextArea)CodexCancellationTest.field(changed.extension(),"prompt")).setText("new draft");return null;});
            release.countDown();
            CodexCancellationTest.await(()->CodexCancellationTest.field(changed.extension(),"queuedSend")==null);
            assertEquals("new draft",CodexCancellationTest.edt(()->((JTextArea)CodexCancellationTest.field(changed.extension(),"prompt")).getText()));
            assertTrue(CodexCancellationTest.edt(()->((JTextArea)CodexCancellationTest.field(changed.extension(),"state")).getText().contains("changed")));
            assertFalse(methods(changed.calls()).contains("turn/start"));assertNull(CodexCancellationTest.edt(CodexReconnectTest::toolFreeDialog));
        }finally{release.countDown();close(changed);}
    }
    @Test void cancellingQueuedConnectionNeverSendsDraft(@TempDir Path root)throws Exception{
        var started=new CountDownLatch(1);var release=new CountDownLatch(1);var h=create(root,true,started,release);
        try{
            send(h.extension(),"pending draft");assertTrue(started.await(5,TimeUnit.SECONDS));
            CodexCancellationTest.edt(()->{((JButton)CodexCancellationTest.field(h.extension(),"cancel")).doClick(0);return null;});
            assertNull(CodexCancellationTest.field(h.extension(),"queuedSend"));
            release.countDown();
            CodexCancellationTest.await(()->!h.transports().isEmpty());
            assertTrue(h.transports().getFirst().stopAndWait());
            assertFalse(methods(h.calls()).contains("turn/start"));assertFalse(methods(h.calls()).contains("account/login/start"));
            assertEquals("pending draft",CodexCancellationTest.edt(()->((JTextArea)CodexCancellationTest.field(h.extension(),"prompt")).getText()));
        }finally{release.countDown();close(h);}
    }
    public static final class Fixture{
        public static void main(String[] args)throws Exception{
            Path log=Path.of(args[0]);boolean auth=Boolean.parseBoolean(args[1]);
            try(var in=new BufferedReader(new InputStreamReader(System.in));var out=new PrintWriter(System.out,true)){
                for(String line;(line=in.readLine())!=null;){
                    var request=JsonParser.parseString(line).getAsJsonObject();String method=request.get("method").getAsString();Object result;
                    Files.writeString(log,method+System.lineSeparator(),StandardOpenOption.CREATE,StandardOpenOption.APPEND);
                    if(!request.has("id"))continue;
                    switch(method){
                        case "initialize" -> result=Map.of();
                        case "account/read" -> {var account=new JsonObject();account.add("account",auth?JSON.toJsonTree(Map.of("type","chatgpt","planType","fixture")):JsonNull.INSTANCE);result=account;}
                        case "model/list" -> result=Map.of("data",List.of(Map.of("model","fixture-model","displayName","Fixture")));
                        case "thread/start" -> {
                            String cwd=request.getAsJsonObject("params").get("cwd").getAsString();
                            result=Map.of("activePermissionProfile",Map.of("id",CodexProcess.CHAT_PROFILE),"approvalPolicy","never","approvalsReviewer","user","cwd",cwd,
                                    "sandbox",Map.of("type","readOnly","networkAccess",false),"instructionSources",List.of(),"runtimeWorkspaceRoots",List.of(),
                                    "isolatedDynamicTools",true,"thread",Map.of("id","fixture","environments",List.of()));
                        }
                        case "turn/start" -> result=Map.of("turn",Map.of("id","turn","status","inProgress"));
                        default -> throw new IllegalStateException("Unexpected fixture method: "+method);
                    }
                    out.println(JSON.toJson(Map.of("id",request.get("id"),"result",result)));
                    if(method.equals("turn/start")){
                        out.println(JSON.toJson(Map.of("method","item/agentMessage/delta","params",Map.of("threadId","fixture","turnId","turn","delta","Fixture answer"))));
                        out.println(JSON.toJson(Map.of("method","turn/completed","params",Map.of("threadId","fixture","turn",Map.of("id","turn","status","completed")))));
                    }
                }
            }
        }
    }
}
