package ch.framedev.extensions.codex;

import ch.framedev.extensions.ExtensionContext;
import com.google.gson.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import java.awt.*;
import java.io.*;
import java.lang.reflect.Proxy;
import java.nio.file.*;
import java.util.*;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import javax.swing.*;
import static org.junit.jupiter.api.Assertions.*;
import static ch.framedev.extensions.codex.CodexCancellationTest.*;

class CodexContextAttachmentsTest {
    @Test void scopeAndCredentialChecksAndBoundedSnapshot(@TempDir Path root)throws Exception{
        var project=Files.createDirectory(root.resolve("project"));var file=Files.writeString(project.resolve("Main.java"),"disk");
        var scope=new CodexHistory.Scope("One",project);
        var document=new ExtensionContext.DocumentSnapshot("doc",Optional.of(file),"java","outer selection ending",2,false);
        var selected=CodexContextAttachments.capture(scope,Path.of("Main.java"),document,6,15,CodexContextAttachments.Kind.SELECTION);
        String payload=CodexContextAttachments.payload(scope,List.of(selected));
        assertTrue(payload.contains("selection"));assertFalse(payload.contains("outer"));assertFalse(payload.contains("ending"));assertFalse(payload.contains("disk"));
        assertThrows(IOException.class,()->CodexContextAttachments.payload(new CodexHistory.Scope("Other",project),List.of(selected)));
        assertThrows(IllegalArgumentException.class,()->CodexContextAttachments.relative(scope,root.resolve("outside.java")));
        assertThrows(IllegalArgumentException.class,()->CodexContextAttachments.relative(scope,project.resolve(".env")));
        assertThrows(IllegalArgumentException.class,()->CodexContextAttachments.relative(scope,project.resolve("credentials.txt")));
        var secret=new ExtensionContext.DocumentSnapshot("doc",Optional.of(file),"java","password = secretPassword123",1,false);
        assertThrows(IllegalArgumentException.class,()->CodexContextAttachments.capture(scope,Path.of("Main.java"),secret,0,secret.text().length(),CodexContextAttachments.Kind.FILE));
        var oversized=new ExtensionContext.DocumentSnapshot("doc",Optional.of(file),"java","x".repeat(30001),1,false);
        assertThrows(IllegalArgumentException.class,()->CodexContextAttachments.capture(scope,Path.of("Main.java"),oversized,0,oversized.text().length(),CodexContextAttachments.Kind.FILE));
        Files.delete(file);assertThrows(IOException.class,()->CodexContextAttachments.payload(scope,List.of(selected)));
    }
    @Test void actualComposerSharesSelectedCodeOnlyAfterScopeConfirmation(@TempDir Path root)throws Exception{
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        Path project=Files.createDirectory(root.resolve("project")),file=Files.writeString(project.resolve("Main.java"),"diskFileNeverShared");
        var profile=new AtomicReference<>("Default");
        var scope=new CodexHistory.Scope(profile.get(),project);
        String source="beforeNeverShared uniqueSelection afterNeverShared";
        var snapshot=new ExtensionContext.DocumentSnapshot("fixture",Optional.of(file),"java",source,3,false);
        var selection=new ExtensionContext.DocumentSelection(snapshot,18,33);
        assertEquals("uniqueSelection",selection.selectedText());
        var extension=new CodexExtension();
        ExtensionContext context=(ExtensionContext)Proxy.newProxyInstance(ExtensionContext.class.getClassLoader(),new Class<?>[]{ExtensionContext.class},(p,m,args)->switch(m.getName()){
            case "runOnUiThread"->{SwingUtilities.invokeLater((Runnable)args[0]);yield null;}
            case "projectFolder"->project;
            case "activeProfileName"->Optional.of(profile.get());
            case "activeFile"->Optional.of(file);
            case "activeDocument"->Optional.of(snapshot);
            case "activeSelection"->Optional.of(selection);
            case "dirtyDocumentPaths"->Set.of(file);
            case "dataDirectory"->root;
            case "readSetting"->Optional.empty();
            case "writeSetting"->null;
            default->throw new UnsupportedOperationException(m.getName());
        });
        Path calls=root.resolve("fixture-calls.jsonl");
        var event=CodexExtension.class.getDeclaredMethod("event",CodexProcess.class,JsonObject.class);event.setAccessible(true);
        var owner=new AtomicReference<CodexProcess>();
        String java=Path.of(System.getProperty("java.home"),"bin",System.getProperty("os.name").startsWith("Windows")?"java.exe":"java").toString();
        try(var transport=new CodexProcess(List.of(java,"-cp",System.getProperty("java.class.path"),Fixture.class.getName(),calls.toString()),root.resolve("server"),message->{
            try{event.invoke(extension,owner.get(),message);}catch(Exception error){throw new RuntimeException(error);}
        })){
            owner.set(transport);
            JFrame frame=edt(()->{
                set(extension,"context",context);invoke(extension,"build");set(extension,"client",transport);set(extension,"authenticated",true);invoke(extension,"updateButtons");
                var f=new JFrame("Context attachments fixture");f.setContentPane((JPanel)field(extension,"panel"));f.setSize(440,850);f.setVisible(true);return f;
            });
            try{
                await(()->!Boolean.TRUE.equals(field(extension,"historyLoading")));
                var composer=field(extension,"composerContext");
                edt(()->{
                    ((JMenuItem)field(composer,"attachFile")).doClick(0);
                    ((JMenuItem)field(composer,"attachSelection")).doClick(0);
                    var entries=(List<?>)field(composer,"entries");assertEquals(2,entries.size());
                    ((JButton)find(frame,"codexRemoveAttachment")).doClick(0);
                    assertEquals(1,entries.size());
                    assertEquals(CodexContextAttachments.Kind.SELECTION,((CodexContextAttachments.Entry)entries.getFirst()).kind());
                    ((JTextArea)field(extension,"prompt")).setText("Explain my selection");
                    return null;
                });
                assertFalse(Files.exists(calls),"Adding/removing context cannot send a request");
                var send=(JButton)field(extension,"send");
                SwingUtilities.invokeLater(()->send.doClick(0));
                await(()->scopeDialog()!=null);
                edt(()->{
                    var dialog=scopeDialog();assertNotNull(dialog);
                    var list=(JList<?>)find(dialog,"codexScopeFiles");assertEquals(0,list.getSelectedIndices().length,
                            "Selecting a code snapshot cannot implicitly select the entire disk file for Chat.");
                    assertTrue(((JTextArea)find(dialog,"codexAttachmentSummary")).getText().contains("selection"));
                    ((JButton)find(dialog,"codexDialogDeny")).doClick(0);return null;
                });
                await(()->!Boolean.TRUE.equals(field(extension,"busy")));assertFalse(Files.exists(calls));
                assertEquals(1,((List<?>)field(composer,"entries")).size(),"Denied disclosure leaves attachments available for review");
                SwingUtilities.invokeLater(()->send.doClick(0));
                await(()->scopeDialog()!=null);
                edt(()->{((JButton)find(scopeDialog(),"codexDialogAllow")).doClick(0);return null;});
                await(()->!Boolean.TRUE.equals(field(extension,"busy"))&&!Boolean.TRUE.equals(field(extension,"runningStage")));
                var requests=Files.readAllLines(calls).stream().map(line->JsonParser.parseString(line).getAsJsonObject()).toList();
                assertEquals(List.of("thread/start","turn/start"),requests.stream().map(r->r.get("method").getAsString()).toList());
                var params=requests.getFirst().getAsJsonObject("params");assertEquals(CodexProcess.CHAT_PROFILE,params.get("permissions").getAsString());
                String text=requests.getLast().getAsJsonObject("params").getAsJsonArray("input").get(0).getAsJsonObject().get("text").getAsString();
                assertTrue(text.contains("uniqueSelection"));assertFalse(text.contains("beforeNeverShared"));assertFalse(text.contains("afterNeverShared"));assertFalse(text.contains("diskFileNeverShared"));
                var stored=new CodexHistory(root,scope).list().chats().getFirst();
                assertFalse(stored.context().contains("uniqueSelection"),"Raw attachment must not be stored in local chat history");
                assertEquals(0,((List<?>)field(composer,"entries")).size());
                assertEquals("diskFileNeverShared",Files.readString(file));
                edt(()->{((JMenuItem)field(composer,"attachSelection")).doClick(0);assertEquals(1,((List<?>)field(composer,"entries")).size());profile.set("Other");return null;});
                await(()->!Boolean.TRUE.equals(field(extension,"historyLoading"))&&((List<?>)field(composer,"entries")).isEmpty());
            }finally{edt(()->{extension.close();frame.dispose();return null;});}
        }
    }
    @Test void openTabChooserSavedFileAndSnippetAreExplicitAndScopeBound(@TempDir Path root)throws Exception{
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        Path project=Files.createDirectory(root.resolve("project"));
        Path first=Files.writeString(project.resolve("first.txt"),"first disk"),second=Files.writeString(project.resolve("second.txt"),"second disk");
        Path outside=Files.writeString(root.resolve("outside.txt"),"outside private");
        Path secret=Files.writeString(project.resolve("secret.txt"),"secret private");
        var scope=new CodexHistory.Scope("Default",project);
        var documents=List.of(new ExtensionContext.DocumentSnapshot("a",Optional.of(first),"text","first unsaved",3,false),
                new ExtensionContext.DocumentSnapshot("b",Optional.of(second),"text","second unsaved",4,false),
                new ExtensionContext.DocumentSnapshot("x",Optional.of(outside),"text","outside private",1,false),
                new ExtensionContext.DocumentSnapshot("s",Optional.of(secret),"text","secret private",1,false));
        ExtensionContext context=(ExtensionContext)Proxy.newProxyInstance(ExtensionContext.class.getClassLoader(),new Class<?>[]{ExtensionContext.class},(p,m,args)->switch(m.getName()){
            case "openDocuments"->documents;
            default->throw new UnsupportedOperationException(m.getName());
        });
        var activeScope=new AtomicReference<>(scope);var composer=edt(()->new CodexContextAttachments(()->context,activeScope::get,ignored->{}));
        var frame=edt(()->{var f=new JFrame("Additional context fixture");f.add(composer.component());f.setSize(440,400);f.setVisible(true);composer.setEnabled(true);return f;});
        try{
            SwingUtilities.invokeLater(()->menu(composer,"attachOpen").doClick(0));
            await(()->dialog("Attach open editor files")!=null);
            edt(()->{
                var d=dialog("Attach open editor files");var list=(JList<?>)find(d,"codexOpenContextList");
                assertEquals(2,list.getModel().getSize());assertEquals(0,list.getSelectedIndices().length);
                list.setSelectedIndex(1);((JButton)find(d,"codexDialogAllow")).doClick(0);return null;
            });
            await(()->composer.snapshot(scope).size()==1);
            assertTrue(CodexContextAttachments.payload(scope,edt(()->composer.snapshot(scope))).contains("second unsaved"));
            assertFalse(CodexContextAttachments.payload(scope,edt(()->composer.snapshot(scope))).contains("outside private"));
            SwingUtilities.invokeLater(()->menu(composer,"attachProject").doClick(0));
            await(()->dialog("Attach one saved project file (read-only snapshot)")!=null);
            edt(()->{
                var chooser=findType(dialog("Attach one saved project file (read-only snapshot)"),JFileChooser.class);
                assertNotNull(chooser);chooser.setSelectedFile(first.toFile());chooser.approveSelection();return null;
            });
            await(()->{try{return composer.snapshot(scope).size()==2;}catch(IllegalStateException loading){return false;}});
            var entries=edt(()->composer.snapshot(scope));assertEquals(CodexContextAttachments.Kind.PROJECT_FILE,entries.getLast().kind());
            assertEquals("first disk",entries.getLast().text());
            assertFalse(CodexContextAttachments.payload(scope,entries).contains("first unsaved"));
            edt(()->{composer.clear();activeScope.set(new CodexHistory.Scope("Default",null));return null;});
            SwingUtilities.invokeLater(()->menu(composer,"attachSnippet").doClick(0));
            await(()->dialog("Attach pasted snippet")!=null);
            edt(()->{var d=dialog("Attach pasted snippet");((JTextArea)find(d,"codexSnippetInput")).setText("user pasted snippet");((JButton)find(d,"codexDialogAllow")).doClick(0);return null;});
            await(()->composer.snapshot(activeScope.get()).size()==1);
            var snippet=edt(()->composer.snapshot(activeScope.get()));String payload=CodexContextAttachments.payload(activeScope.get(),snippet);
            assertTrue(payload.contains("user pasted snippet"));assertFalse(payload.contains("\"path\""));assertThrows(IOException.class,()->CodexContextAttachments.payload(scope,snippet));
        }finally{edt(()->{for(Window w:Window.getWindows())if(w instanceof JDialog d&&d.isShowing())d.dispose();composer.clear();frame.dispose();return null;});}
    }
    @Test void savedFileAndSnippetDisallowForbiddenPathsAndKnownCredentials(@TempDir Path root)throws Exception{
        Path project=Files.createDirectory(root.resolve("project"));var scope=new CodexHistory.Scope("Default",project);
        Files.writeString(project.resolve("safe.txt"),"saved snapshot");var entry=CodexContextAttachments.snapshotSaved(scope,Path.of("safe.txt"));
        assertEquals("saved snapshot",entry.text());assertEquals(CodexContextAttachments.Kind.PROJECT_FILE,entry.kind());
        assertThrows(IOException.class,()->CodexContextAttachments.snapshotSaved(scope,Path.of("..","outside.txt")));
        Files.writeString(project.resolve(".env"),"private");assertThrows(IOException.class,()->CodexContextAttachments.snapshotSaved(scope,Path.of(".env")));
        assertThrows(IllegalArgumentException.class,()->new CodexContextAttachments.Entry(new CodexHistory.Scope("Default",null),null,CodexContextAttachments.Kind.SNIPPET,"password = secretPassword123",0,28,-1));
        Path bad=Files.write(project.resolve("bad.txt"),new byte[]{(byte)0xC3,(byte)0x28});
        assertThrows(IOException.class,()->CodexContextAttachments.snapshotSaved(scope,project.relativize(bad)));
    }
    @Test void noProjectSnippetUsesToolFreeChatAndRequiresExplicitSharing(@TempDir Path root)throws Exception{
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        var scope=new CodexHistory.Scope("Default",null);var extension=new CodexExtension();
        ExtensionContext context=(ExtensionContext)Proxy.newProxyInstance(ExtensionContext.class.getClassLoader(),new Class<?>[]{ExtensionContext.class},(p,m,args)->switch(m.getName()){
            case "runOnUiThread"->{SwingUtilities.invokeLater((Runnable)args[0]);yield null;}
            case "projectFolder"->null;
            case "activeProfileName"->Optional.of("Default");
            case "dataDirectory"->root;
            case "readSetting"->Optional.empty();
            case "writeSetting"->null;
            default->throw new UnsupportedOperationException(m.getName());
        });
        Path calls=root.resolve("snippet-calls.jsonl");
        var event=CodexExtension.class.getDeclaredMethod("event",CodexProcess.class,JsonObject.class);event.setAccessible(true);
        var owner=new AtomicReference<CodexProcess>();
        String java=Path.of(System.getProperty("java.home"),"bin",System.getProperty("os.name").startsWith("Windows")?"java.exe":"java").toString();
        try(var transport=new CodexProcess(List.of(java,"-cp",System.getProperty("java.class.path"),Fixture.class.getName(),calls.toString()),root.resolve("server"),message->{
            try{event.invoke(extension,owner.get(),message);}catch(Exception error){throw new RuntimeException(error);}
        })){
            owner.set(transport);
            var frame=edt(()->{set(extension,"context",context);invoke(extension,"build");set(extension,"client",transport);set(extension,"authenticated",true);invoke(extension,"updateButtons");
                var f=new JFrame("No-project snippet fixture");f.setContentPane((JPanel)field(extension,"panel"));f.setSize(440,850);f.setVisible(true);return f;});
            try{
                await(()->!Boolean.TRUE.equals(field(extension,"historyLoading")));
                var composer=(CodexContextAttachments)field(extension,"composerContext");
                SwingUtilities.invokeLater(()->menu(composer,"attachSnippet").doClick(0));
                await(()->dialog("Attach pasted snippet")!=null);
                edt(()->{var d=dialog("Attach pasted snippet");((JTextArea)find(d,"codexSnippetInput")).setText("explicitSnippetOnly");((JButton)find(d,"codexDialogAllow")).doClick(0);return null;});
                await(()->composer.snapshot(scope).size()==1);
                assertFalse(Files.exists(calls));
                edt(()->{((JTextArea)field(extension,"prompt")).setText("Explain the snippet");return null;});
                var send=(JButton)field(extension,"send");SwingUtilities.invokeLater(()->send.doClick(0));
                await(()->dialog("Tool-free Chat")!=null);
                edt(()->{var d=dialog("Tool-free Chat");String summary=((JTextArea)find(d,"codexDialogDetails")).getText();
                    assertTrue(summary.contains("No project files will be shared"));assertTrue(summary.contains("Pasted snippet"));
                    ((JButton)find(d,"codexDialogDeny")).doClick(0);return null;});
                await(()->dialog("Tool-free Chat")==null);assertFalse(Files.exists(calls));
                SwingUtilities.invokeLater(()->send.doClick(0));
                await(()->dialog("Tool-free Chat")!=null);
                edt(()->{((JButton)find(dialog("Tool-free Chat"),"codexDialogAllow")).doClick(0);return null;});
                await(()->!Boolean.TRUE.equals(field(extension,"busy"))&&!Boolean.TRUE.equals(field(extension,"runningStage"))&&Files.exists(calls));
                var requests=Files.readAllLines(calls).stream().map(line->JsonParser.parseString(line).getAsJsonObject()).toList();
                assertEquals(List.of("thread/start","turn/start"),requests.stream().map(r->r.get("method").getAsString()).toList());
                assertEquals(CodexProcess.CHAT_PROFILE,requests.getFirst().getAsJsonObject("params").get("permissions").getAsString());
                String text=requests.getLast().getAsJsonObject("params").getAsJsonArray("input").get(0).getAsJsonObject().get("text").getAsString();
                assertTrue(text.contains("explicitSnippetOnly"),text);assertFalse(text.contains("snippet-calls.jsonl"));
                assertFalse(new CodexHistory(root,scope).list().chats().getFirst().context().contains("explicitSnippetOnly"));
            }finally{edt(()->{extension.close();frame.dispose();return null;});}
        }
    }

    private static JMenuItem menu(CodexContextAttachments composer,String name){try{return (JMenuItem)field(composer,name);}catch(Exception failure){throw new AssertionError(failure);}}
    static JDialog dialog(String title){for(Window w:Window.getWindows())if(w instanceof JDialog d&&d.isShowing()&&d.getTitle().equals(title))return d;return null;}
    static <T extends Component>T findType(Container parent,Class<T> type){for(Component child:parent.getComponents()){if(type.isInstance(child))return type.cast(child);if(child instanceof Container c){var got=findType(c,type);if(got!=null)return got;}}return null;}

    static JDialog scopeDialog(){for(Window window:Window.getWindows())if(window instanceof JDialog dialog&&dialog.isShowing()&&dialog.getTitle().equals("Chat scope (read-only copy)"))return dialog;return null;}
    static Component find(Container parent,String name){
        for(Component child:parent.getComponents()){
            if(name.equals(child.getName()))return child;
            if(child instanceof Container container){var result=find(container,name);if(result!=null)return result;}
        }return null;
    }
    public static final class Fixture {
        public static void main(String[] args)throws Exception{
            var path=Path.of(args[0]);var gson=new Gson();
            try(var in=new BufferedReader(new InputStreamReader(System.in));var out=new PrintWriter(System.out,true)){
                for(String line;(line=in.readLine())!=null;){
                    var request=JsonParser.parseString(line).getAsJsonObject();if(!request.has("id"))continue;
                    Files.writeString(path,line+System.lineSeparator(),StandardOpenOption.CREATE,StandardOpenOption.APPEND);
                    String method=request.get("method").getAsString();Object result;
                    if(method.equals("thread/start")){
                        String cwd=request.getAsJsonObject("params").get("cwd").getAsString();
                        result=Map.of("activePermissionProfile",Map.of("id",CodexProcess.CHAT_PROFILE),"approvalPolicy","never","approvalsReviewer","user","cwd",cwd,"sandbox",Map.of("type","readOnly","networkAccess",false),"instructionSources",List.of(),"runtimeWorkspaceRoots",List.of(),"isolatedDynamicTools",true,"thread",Map.of("id","fixture","environments",List.of()));
                    }else if(method.equals("turn/start"))result=Map.of("turn",Map.of("id","turn","status","inProgress"));
                    else result=Map.of();
                    out.println(gson.toJson(Map.of("id",request.get("id"),"result",result)));
                    if(method.equals("turn/start")){
                        out.println(gson.toJson(Map.of("method","item/agentMessage/delta","params",Map.of("threadId","fixture","turnId","turn","delta","Selection explained."))));
                        out.println(gson.toJson(Map.of("method","turn/completed","params",Map.of("threadId","fixture","turn",Map.of("id","turn","status","completed")))));
                    }
                }
            }
        }
    }
}
