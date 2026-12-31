package ch.framedev.extensions.codex;

import ch.framedev.extensions.ExtensionContext;
import com.google.gson.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import javax.swing.*;
import java.awt.Component;
import java.awt.Container;
import java.io.*;
import java.lang.reflect.Proxy;
import java.nio.file.*;
import java.util.*;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import static org.junit.jupiter.api.Assertions.*;

class CodexInlineTest {
    static ExtensionContext.InlineSuggestionRequest request(Path file,String text,int caret){
        var document=new ExtensionContext.DocumentSnapshot("fixture-doc",Optional.ofNullable(file),"Java",text,1,false);
        return new ExtensionContext.InlineSuggestionRequest(document,caret,"fixture-inline");
    }
    @Test void boundedContextAndStrictInsertionResponse(@TempDir Path root)throws Exception{
        String text="DO NOT SHARE "+ "x".repeat(6001)+"before"+"after"+"y".repeat(1501)+"DO NOT SHARE";
        int caret=text.indexOf("after");var context=CodexInline.context(request(root.resolve("Example.java"),text,caret));
        assertEquals(6000,context.before().length());assertEquals(1500,context.after().length());assertFalse(context.prompt().contains("DO NOT SHARE"));
        assertFalse(context.prompt().contains(root.toString()));assertTrue(context.consent().contains("Before caret"));
        assertThrows(IOException.class,()->CodexInline.context(request(root.resolve(".env"),"SECRETS",3)));
        assertEquals("  int x = 1;\n",CodexInline.parseInsertion("{\"insertion\":\"  int x = 1;\\n\"}"));
        assertEquals("",CodexInline.parseInsertion("{\"insertion\":\"\"}"));
        for(String wrong:List.of("not JSON","{\"insertion\":34}","{\"insertion\":\"x\",\"extra\":true}","{\"insertion\":\"x\\u0000\"}","{\"insertion\":\""+"x".repeat(1201)+"\"}"))
            assertThrows(IOException.class,()->CodexInline.parseInsertion(wrong),wrong);
        var params=CodexInline.turnParams("thread",context,"low");
        assertEquals(Set.of("threadId","input","effort","outputSchema"),params.keySet());
        assertFalse(params.containsKey("cwd"));assertFalse(params.containsKey("permissions"));assertFalse(params.containsKey("sandboxPolicy"));
        var fastChoice=new CodexModels.Choice("model","Model",List.of(new CodexModels.Effort("high",""),new CodexModels.Effort("low","")),"high");
        assertEquals("low",CodexInline.fastEffort(fastChoice,"high"));
        assertEquals("",CodexInline.fastEffort(CodexModels.AUTO,"low"));
        assertEquals("high",CodexInline.fastEffort(new CodexModels.Choice("model","Model",List.of(new CodexModels.Effort("high","")),"high"),"high"));
    }
    @Test void automaticContextIsSmallAndBlocksSensitiveOrUnknownFiles(@TempDir Path root)throws Exception{
        var longText="x".repeat(1500)+"y".repeat(800);
        var context=CodexInline.context(request(root.resolve("Example.java"),longText,1500),true);
        assertEquals(1200,context.before().length());assertEquals(400,context.after().length());
        assertThrows(IOException.class,()->CodexInline.context(request(root.resolve("Example.java"),"String api_key = \"abcdefghijk\";",20),true));
        assertThrows(IOException.class,()->CodexInline.context(request(root.resolve("secrets.js"),"abc",2),true));
        assertThrows(IOException.class,()->CodexInline.context(request(root.resolve("notes.txt"),"abc",2),true));
        assertThrows(IOException.class,()->CodexInline.context(request(null,"abc",2),true));
        assertTrue(CodexInline.sensitive("String password = \"test1234\";"));
        assertTrue(CodexInline.sensitive("sk-ABCDEFGHIJKLMNO"));
        assertFalse(CodexInline.sensitive("int answer = 42;"));
    }
    @Test void explicitUiConsentUsesToolFreeThreadEvenWhenFullAccessSelected(@TempDir Path root)throws Exception{
        Assumptions.assumeFalse(java.awt.GraphicsEnvironment.isHeadless());
        var extension=new CodexExtension();Path calls=root.resolve("calls.jsonl");
        var exact=request(root.resolve("Fixture.java"),"int answer = ;",13);
        var show=new AtomicReference<String>();var cancel=new AtomicReference<Runnable>();
        var reasonCancel=new AtomicReference<java.util.function.Consumer<ExtensionContext.InlineSuggestionCancelReason>>();
        var preferences=new ConcurrentHashMap<String,String>();
        // Existing profile had explicitly disabled the legacy manual feature.
        preferences.put("inlineSuggestions","false");
        ExtensionContext context=(ExtensionContext)Proxy.newProxyInstance(ExtensionContext.class.getClassLoader(),new Class<?>[]{ExtensionContext.class},(p,m,args)->switch(m.getName()){
            case "runOnUiThread"->{SwingUtilities.invokeLater((Runnable)args[0]);yield null;}
            case "projectFolder","dataDirectory"->root;
            case "activeProfileName"->Optional.empty();
            case "readSetting"->Optional.ofNullable(preferences.get((String)args[0]));
            case "writeSetting"->{preferences.put((String)args[0],(String)args[1]);yield null;}
            case "showRightToolPanel"->null;
            case "beginInlineSuggestion"->{
                if(args[0] instanceof java.util.function.Consumer<?> raw){
                    @SuppressWarnings("unchecked") var callback=(java.util.function.Consumer<ExtensionContext.InlineSuggestionCancelReason>)raw;
                    reasonCancel.set(callback);cancel.set(()->callback.accept(ExtensionContext.InlineSuggestionCancelReason.PROVIDER_CANCELLED));
                }else cancel.set((Runnable)args[0]);
                yield Optional.of(exact);
            }
            case "showInlineSuggestion"->{assertSame(exact,args[0]);show.set((String)args[1]);yield true;}
            case "cancelInlineSuggestion"->{var callback=cancel.getAndSet(null);if(callback!=null)callback.run();yield null;}
            default->throw new UnsupportedOperationException(m.getName());
        });
        var event=CodexExtension.class.getDeclaredMethod("event",CodexProcess.class,JsonObject.class);event.setAccessible(true);
        var owner=new AtomicReference<CodexProcess>();
        String java=Path.of(System.getProperty("java.home"),"bin",CodexProcess.windows(System.getProperty("os.name"))?"java.exe":"java").toString();
        try(var server=new CodexProcess(List.of(java,"-cp",System.getProperty("java.class.path"),Fixture.class.getName(),calls.toString()),root.resolve("server"),message->{
            try{event.invoke(extension,owner.get(),message);}catch(Exception failure){throw new RuntimeException(failure);}
        })){
            owner.set(server);
            CodexCancellationTest.edt(()->{
                CodexCancellationTest.set(extension,"context",context);CodexCancellationTest.invoke(extension,"build");
                CodexCancellationTest.set(extension,"client",server);CodexCancellationTest.set(extension,"authenticated",true);CodexCancellationTest.invoke(extension,"updateButtons");
                CodexCancellationTest.invoke(extension,"requestInlineSuggestion");
                assertNull(cancel.get(),"disabled inline feature doesn't capture or send anything");
                CodexCancellationTest.invoke(extension,"showSettings");
                var dialog=(CodexSettingsDialog)CodexCancellationTest.field(extension,"settings");
                ((JCheckBox)find(dialog,"codexSettingsInlineSuggestions")).doClick(0);assertEquals("true",preferences.get("inlineSuggestions"));dialog.dispose();
                ((JComboBox<?>)CodexCancellationTest.field(extension,"access")).setSelectedIndex(1);return null;
            });
            assertFalse(Files.exists(calls));
            // Legacy on-demand opt-in does not silently enable background source sharing.
            CodexCancellationTest.edt(()->{invokeAutomatic(extension);return null;});
            assertFalse(Files.exists(calls));assertNull(cancel.get());
            try{
                SwingUtilities.invokeLater(()->invoke(extension,"requestInlineSuggestion"));
                CodexCancellationTest.await(()->CodexCancellationTest.field(extension,"approvalDialog") instanceof JDialog d&&d.isShowing());
                CodexCancellationTest.edt(()->{
                    JDialog d=(JDialog)CodexCancellationTest.field(extension,"approvalDialog");
                    ((JButton)find(d,"codexDialogDeny")).doClick(0);return null;
                });
                CodexCancellationTest.await(()->!Boolean.TRUE.equals(CodexCancellationTest.field(extension,"busy")));
                assertFalse(Files.exists(calls),"cancelled consent did not contact model");
                SwingUtilities.invokeLater(()->invoke(extension,"requestInlineSuggestion"));
                CodexCancellationTest.await(()->CodexCancellationTest.field(extension,"approvalDialog") instanceof JDialog d&&d.isShowing());
                CodexCancellationTest.edt(()->{
                    JDialog d=(JDialog)CodexCancellationTest.field(extension,"approvalDialog");
                    assertTrue(((JTextArea)find(d,"codexDialogDetails")).getText().contains("int answer = "));
                    ((JButton)find(d,"codexDialogAllow")).doClick(0);return null;
                });
                CodexCancellationTest.await(()->"42".equals(show.get()));
                var requests=Files.readAllLines(calls).stream().map(line->JsonParser.parseString(line).getAsJsonObject()).toList();
                var thread=requests.get(0);assertEquals("thread/start",thread.get("method").getAsString());
                var permissions=thread.getAsJsonObject("params");
                assertEquals(CodexProcess.CHAT_PROFILE,permissions.get("permissions").getAsString());
                assertEquals("never",permissions.get("approvalPolicy").getAsString());assertTrue(permissions.get("isolatedDynamicTools").getAsBoolean());
                assertFalse(permissions.get("cwd").getAsString().equals(root.toString()));
                var turn=requests.get(1).getAsJsonObject("params");assertTrue(turn.has("outputSchema"));assertFalse(turn.has("cwd"));assertFalse(turn.has("sandboxPolicy"));
                assertFalse((Boolean)CodexCancellationTest.field(extension,"fullAccessRunning"));
                show.set(null);
                SwingUtilities.invokeLater(()->{
                    invoke(extension,"showSettings");
                    var settings=(CodexSettingsDialog)uncheckedField(extension,"settings");
                    ((JCheckBox)find(settings,"codexSettingsAutomaticInlineSuggestions")).doClick(0);
                });
                CodexCancellationTest.await(()->automaticConsent()!=null);
                CodexCancellationTest.edt(()->{
                    assertNull(preferences.get("automaticInlineSuggestions"),"not persisted before consent");
                    automaticConsent().setValue(JOptionPane.YES_OPTION);
                    return null;
                });
                CodexCancellationTest.await(()->"true".equals(preferences.get("automaticInlineSuggestions")));
                CodexCancellationTest.edt(()->{
                    ((CodexSettingsDialog)CodexCancellationTest.field(extension,"settings")).dispose();
                    var install=CodexExtension.class.getDeclaredMethod("installModels",List.class);install.setAccessible(true);
                    install.invoke(extension,List.of(new CodexModels.Choice("fixture-default","Default",
                            List.of(new CodexModels.Effort("high",""),new CodexModels.Effort("low","")),"high",true)));
                    CodexCancellationTest.set(extension,"modelCatalogStatus","");
                    invokeAutomatic(extension);return null;
                });
                CodexCancellationTest.await(()->CodexCancellationTest.field(extension,"inlineWork")!=null);
                CodexCancellationTest.edt(()->{
                    var work=(CodexInline.Run)CodexCancellationTest.field(extension,"inlineWork");
                    assertFalse(work.cancelled());
                    // Repeated no-op combo/action refresh while response is pending must not cancel it.
                    var access=(JComboBox<?>)CodexCancellationTest.field(extension,"access");
                    var mode=(JComboBox<?>)CodexCancellationTest.field(extension,"mode");
                    access.setSelectedIndex(access.getSelectedIndex());mode.setSelectedIndex(mode.getSelectedIndex());
                    CodexCancellationTest.invoke(extension,"updateButtons");
                    assertFalse(work.cancelled());
                    return null;
                });
                CodexCancellationTest.await(()->"42".equals(show.get()));
                CodexCancellationTest.edt(()->{assertNull(CodexCancellationTest.field(extension,"approvalDialog"));CodexCancellationTest.set(extension,"lastAutomaticInlineStart",System.nanoTime());invokeAutomatic(extension);return null;});
                assertEquals(2,Files.readAllLines(calls).stream().filter(line->line.contains("\"method\":\"turn/start\"")).count());
                var autoCalls=Files.readAllLines(calls).stream().map(line->JsonParser.parseString(line).getAsJsonObject()).toList();
                var autoStart=autoCalls.stream().filter(call->"thread/start".equals(call.get("method").getAsString())).skip(1).findFirst().orElseThrow();
                var autoTurn=autoCalls.stream().filter(call->"turn/start".equals(call.get("method").getAsString())).skip(1).findFirst().orElseThrow();
                assertEquals("fixture-default",autoStart.getAsJsonObject("params").get("model").getAsString());
                assertEquals("low",autoTurn.getAsJsonObject("params").get("effort").getAsString());
                assertEquals("",CodexCancellationTest.field(extension,"selectedModel"),"chat model remains Automatic");
                assertEquals("",CodexCancellationTest.field(extension,"selectedEffort"));
                assertFalse((Boolean)CodexCancellationTest.field(extension,"fullAccessRunning"));
                assertFalse(CodexCancellationTest.edt(()->retryAutomatic(extension)),"cooldown must request source-free retry, not drop this typing anchor");
                // Start a new fixture request, then simulate typing while a delayed response is outstanding.
                show.set(null);
                String priorStatus=CodexCancellationTest.edt(()->((JTextArea)CodexCancellationTest.field(extension,"state")).getText());
                CodexCancellationTest.edt(()->{CodexCancellationTest.set(extension,"lastAutomaticInlineStart",0L);assertTrue(retryAutomatic(extension));return null;});
                CodexCancellationTest.await(()->CodexCancellationTest.field(extension,"inlineWork")!=null&&Files.readAllLines(calls).stream().filter(line->line.contains("\"method\":\"turn/start\"")).count()==3);
                CodexCancellationTest.edt(()->{
                    reasonCancel.get().accept(ExtensionContext.InlineSuggestionCancelReason.DOCUMENT_EDITED);
                    assertFalse(retryAutomatic(extension),"latest stable typing anchor must wait for cancelled worker cleanup");
                    return null;
                });
                CodexCancellationTest.await(()->!Boolean.TRUE.equals(CodexCancellationTest.field(extension,"busy")));
                assertNull(show.get(),"cancelled response cannot show ghost");
                assertEquals(priorStatus,CodexCancellationTest.edt(()->((JTextArea)CodexCancellationTest.field(extension,"state")).getText()),"normal auto typing cancellation must not overwrite useful status");
                // Poll the host's source-free retry decision for the unchanged newest caret until cooldown expires.
                CodexCancellationTest.await(()->retryAutomatic(extension));
                CodexCancellationTest.await(()->"42".equals(show.get()));
                assertEquals(4,Files.readAllLines(calls).stream().filter(line->line.contains("\"method\":\"turn/start\"")).count());
                // Real upstream rejection is still a useful, redacted status, unlike ordinary typing cancellation.
                show.set(null);
                CodexCancellationTest.edt(()->{CodexCancellationTest.set(extension,"lastAutomaticInlineStart",0L);assertTrue(retryAutomatic(extension));return null;});
                CodexCancellationTest.await(()->!Boolean.TRUE.equals(CodexCancellationTest.field(extension,"busy")));
                String failureStatus=CodexCancellationTest.edt(()->((JTextArea)CodexCancellationTest.field(extension,"state")).getText());
                assertTrue(failureStatus.contains("invalid request"));assertFalse(failureStatus.contains("SECRET"));
                assertNull(show.get());assertEquals(5,Files.readAllLines(calls).stream().filter(line->line.contains("\"method\":\"turn/start\"")).count());
                // Cancel while the isolated thread is being prepared, before turn/start can expose any code.
                CodexCancellationTest.edt(()->{CodexCancellationTest.set(extension,"lastAutomaticInlineStart",0L);assertTrue(retryAutomatic(extension));return null;});
                CodexCancellationTest.await(()->Files.readAllLines(calls).stream().filter(line->line.contains("\"method\":\"thread/start\"")).count()==6);
                CodexCancellationTest.edt(()->{
                    var work=(CodexInline.Run)CodexCancellationTest.field(extension,"inlineWork");
                    assertNotNull(work);assertFalse(work.modelRequestDispatched());
                    reasonCancel.get().accept(ExtensionContext.InlineSuggestionCancelReason.DOCUMENT_EDITED);return null;
                });
                CodexCancellationTest.await(()->!Boolean.TRUE.equals(CodexCancellationTest.field(extension,"busy")));
                assertEquals(0L,CodexCancellationTest.field(extension,"lastAutomaticInlineStart"));
                assertEquals(5,Files.readAllLines(calls).stream().filter(line->line.contains("\"method\":\"turn/start\"")).count());
                CodexCancellationTest.edt(()->{assertTrue(retryAutomatic(extension),"pre-dispatch cancellation incurs no artificial cooldown");return null;});
                CodexCancellationTest.await(()->"42".equals(show.get()));
            }finally{CodexCancellationTest.edt(()->{extension.close();return null;});}
        }
    }
    @Test void freshDefaultRequiresFirstUseConsentAndDeclinePersists(@TempDir Path root)throws Exception{
        Assumptions.assumeFalse(java.awt.GraphicsEnvironment.isHeadless());
        var preferences=new ConcurrentHashMap<String,String>();var captures=new AtomicInteger();var connections=new AtomicInteger();
        var extension=new CodexExtension((path,home,event)->{connections.incrementAndGet();throw new IOException("No fixture connection expected");});
        ExtensionContext context=(ExtensionContext)Proxy.newProxyInstance(ExtensionContext.class.getClassLoader(),new Class<?>[]{ExtensionContext.class},(p,m,args)->switch(m.getName()){
            case "runOnUiThread"->{SwingUtilities.invokeLater((Runnable)args[0]);yield null;}
            case "projectFolder","dataDirectory"->root;
            case "activeProfileName"->Optional.empty();
            case "readSetting"->Optional.ofNullable(preferences.get((String)args[0]));
            case "writeSetting"->{preferences.put((String)args[0],(String)args[1]);yield null;}
            case "beginInlineSuggestion"->{captures.incrementAndGet();yield Optional.empty();}
            default->throw new UnsupportedOperationException(m.getName());
        });
        try{
            CodexCancellationTest.edt(()->{CodexCancellationTest.set(extension,"context",context);CodexCancellationTest.invoke(extension,"build");return null;});
            assertTrue((Boolean)CodexCancellationTest.field(extension,"autoInlineEnabled"));
            assertFalse((Boolean)CodexCancellationTest.field(extension,"autoInlineConsented"));
            SwingUtilities.invokeLater(()->invokeAutomatic(extension));
            CodexCancellationTest.await(()->automaticConsent()!=null);
            assertEquals(0,captures.get());assertEquals(0,connections.get());
            CodexCancellationTest.edt(()->{automaticConsent().setValue(JOptionPane.NO_OPTION);return null;});
            CodexCancellationTest.await(()->"false".equals(preferences.get("automaticInlineSuggestions")));
            CodexCancellationTest.edt(()->{invokeAutomatic(extension);return null;});
            assertEquals(0,captures.get());assertEquals(0,connections.get());
            assertFalse((Boolean)CodexCancellationTest.field(extension,"autoInlineEnabled"));
            assertFalse((Boolean)CodexCancellationTest.field(extension,"autoInlineConsented"));
        }finally{CodexCancellationTest.edt(()->{extension.close();return null;});}
    }
    @Test void failureStatusDoesNotExposeRawServerMessage(){
        var error=new JsonObject();error.addProperty("code",-32602);error.addProperty("message","invalid SECRET private path");
        String result=CodexInline.failureStatus(new ExecutionException(new CodexProcess.RequestFailure("turn/start",error)));
        assertTrue(result.contains("-32602"));assertTrue(result.contains("invalid request"));assertFalse(result.contains("SECRET"));
        assertTrue(CodexInline.failureStatus(new IOException("Codex did not confirm tool-free chat.")).contains("restricted tool-free"));
    }
    private static Object uncheckedField(CodexExtension extension,String name){try{return CodexCancellationTest.field(extension,name);}catch(Exception e){throw new RuntimeException(e);}}
    private static JOptionPane automaticConsent(){
        for(var window:java.awt.Window.getWindows())if(window instanceof JDialog dialog&&dialog.isShowing()&&dialog.getTitle().equals("Enable automatic Codex suggestions?"))
            for(Component component:dialog.getContentPane().getComponents())if(component instanceof JOptionPane pane)return pane;
        return null;
    }
    private static boolean retryAutomatic(CodexExtension extension){try{
        var method=CodexExtension.class.getDeclaredMethod("automaticTypingTrigger");method.setAccessible(true);return (Boolean)method.invoke(extension);
    }catch(Exception failure){throw new RuntimeException(failure);}}
    private static void invokeAutomatic(CodexExtension extension){try{
        var method=CodexExtension.class.getDeclaredMethod("requestInlineSuggestion",boolean.class);method.setAccessible(true);method.invoke(extension,true);
    }catch(Exception failure){throw new RuntimeException(failure);}}
    private static void invoke(CodexExtension extension,String method){try{CodexCancellationTest.invoke(extension,method);}catch(Exception failure){throw new RuntimeException(failure);}}
    private static Component find(Container parent,String name){
        for(Component c:parent.getComponents()){
            if(name.equals(c.getName()))return c;
            if(c instanceof Container child){var result=find(child,name);if(result!=null)return result;}
        }return null;
    }
    public static final class Fixture{
        public static void main(String[] args)throws Exception{
            Path log=Path.of(args[0]);var json=new Gson();int turns=0,threads=0;
            try(var in=new BufferedReader(new InputStreamReader(System.in));var out=new PrintWriter(System.out,true)){
                for(String line;(line=in.readLine())!=null;){
                    var request=JsonParser.parseString(line).getAsJsonObject();String method=request.get("method").getAsString();Object result;
                    Files.writeString(log,line+System.lineSeparator(),StandardOpenOption.CREATE,StandardOpenOption.APPEND);
                    if(method.equals("thread/start")){
                        if(++threads==6)Thread.sleep(350);
                        var params=request.getAsJsonObject("params");String cwd=params.get("cwd").getAsString();
                        result=Map.of("activePermissionProfile",Map.of("id",CodexProcess.CHAT_PROFILE),"approvalPolicy","never","approvalsReviewer","user",
                                "cwd",cwd,"sandbox",Map.of("type","readOnly","networkAccess",false),"instructionSources",List.of(),"runtimeWorkspaceRoots",List.of(),
                                "isolatedDynamicTools",true,"model",params.has("model")?params.get("model").getAsString():"fixture-server-default","thread",Map.of("id","inline","environments",List.of()));
                    }else if(method.equals("turn/start")){
                        if(++turns==5){
                            out.println(json.toJson(Map.of("id",request.get("id"),"error",Map.of("code",-32602,"message","invalid request SECRET fixture"))));
                            continue;
                        }
                        result=Map.of("turn",Map.of("id","turn","status","inProgress"));
                    }
                    else if(method.equals("thread/unsubscribe")||method.equals("turn/interrupt"))result=Map.of();
                    else throw new IllegalStateException("Unexpected protocol request: "+method);
                    out.println(json.toJson(Map.of("id",request.get("id"),"result",result)));
                    if(method.equals("turn/start")){
                        Thread.sleep(700); // Synthetic slow response: allow live EDT activity while caret is unchanged.
                        out.println(json.toJson(Map.of("method","item/agentMessage/delta","params",Map.of("threadId","inline","turnId","turn","itemId","progress","delta","Working on suggestion..."))));
                        out.println(json.toJson(Map.of("method","item/completed","params",Map.of("threadId","inline","turnId","turn","item",Map.of("id","progress","type","agentMessage","phase","commentary","text","Working on suggestion...")))));
                        out.println(json.toJson(Map.of("method","item/agentMessage/delta","params",Map.of("threadId","inline","turnId","turn","itemId","final","delta","{\"insertion\":\"42\"}"))));
                        out.println(json.toJson(Map.of("method","item/completed","params",Map.of("threadId","inline","turnId","turn","item",Map.of("id","final","type","agentMessage","phase","final_answer","text","{\"insertion\":\"42\"}")))));
                        out.println(json.toJson(Map.of("method","turn/completed","params",Map.of("threadId","inline","turn",Map.of("id","turn","status","completed")))));
                    }
                }
            }
        }
    }
}
