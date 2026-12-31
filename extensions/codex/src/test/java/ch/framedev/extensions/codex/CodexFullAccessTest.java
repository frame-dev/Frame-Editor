package ch.framedev.extensions.codex;

import ch.framedev.extensions.ExtensionContext;
import com.google.gson.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import javax.swing.*;
import java.awt.*;
import java.io.*;
import java.lang.reflect.*;
import java.nio.file.*;
import java.util.*;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.jupiter.api.Assertions.*;

/** No real Codex process, account, model turn, or unrestricted command is used. */
class CodexFullAccessTest {
    private static final Gson JSON=new Gson();
    static JsonObject response(Path project) {
        return JSON.toJsonTree(Map.of("activePermissionProfile",Map.of("id",CodexProcess.FULL_ACCESS_PROFILE),
                "sandbox",Map.of("type","dangerFullAccess"),"approvalPolicy","never","approvalsReviewer","user",
                "cwd",project.toString(),"runtimeWorkspaceRoots",List.of(project.toString()),
                "thread",Map.of("id","full-fixture","ephemeral",true,
                        "environments",List.of(Map.of("environmentId","local","cwd",project.toString(),"runtimeWorkspaceRoots",List.of(project.toString())))))).getAsJsonObject();
    }
    @Test void explicitNamedProfileIsSeparateAndStrictlyVerified(@TempDir Path project)throws Exception {
        project=project.toRealPath();final Path root=project;
        var params=CodexProcess.fullAccessParams(root,"fixture-model");
        assertEquals(":danger-full-access",params.get("permissions"));
        assertEquals("never",params.get("approvalPolicy"));
        assertEquals("user",params.get("approvalsReviewer"));
        assertEquals(true,params.get("ephemeral"));
        assertEquals(root.toString(),params.get("cwd"));
        assertEquals(List.of(root.toString()),params.get("runtimeWorkspaceRoots"));
        assertEquals("fixture-model",params.get("model"));
        assertFalse(params.containsKey("sandbox"));assertFalse(params.containsKey("config"));
        assertFalse(CodexProcess.fullAccessParams(root,"").containsKey("model"));
        assertDoesNotThrow(()->CodexProcess.verifyFullAccessThread(response(root),root));
        var wrong=response(root);wrong.getAsJsonObject("sandbox").addProperty("type","workspaceWrite");
        assertThrows(IOException.class,()->CodexProcess.verifyFullAccessThread(wrong,root));
        wrong.getAsJsonObject("sandbox").addProperty("type","dangerFullAccess");
        wrong.getAsJsonObject("activePermissionProfile").addProperty("id",CodexProcess.EDIT_PROFILE);
        assertThrows(IOException.class,()->CodexProcess.verifyFullAccessThread(wrong,root));
        wrong.getAsJsonObject("activePermissionProfile").addProperty("id",CodexProcess.FULL_ACCESS_PROFILE);
        wrong.getAsJsonObject("thread").addProperty("ephemeral",false);
        assertThrows(IOException.class,()->CodexProcess.verifyFullAccessThread(wrong,root));
        var badRoot=response(root);badRoot.addProperty("cwd",root.getParent().toString());
        assertThrows(IOException.class,()->CodexProcess.verifyFullAccessThread(badRoot,root));
        assertEquals(CodexProcess.EDIT_PROFILE,CodexProcess.threadParams(root,true).get("permissions"));
        assertEquals("on-request",CodexProcess.threadParams(root,true).get("approvalPolicy"));
        assertEquals(CodexProcess.CHAT_PROFILE,CodexProcess.threadParams(root,false).get("permissions"));
        assertTrue(CodexProcess.command(Path.of("codex")).contains("default_permissions=\":read-only\""));
        String warning=CodexExtension.fullAccessWarning(root);
        for(String term:List.of(root.toString(),"ANY file","network","without individual approval","no proposal review","Cancel cannot undo","administrator elevation"))assertTrue(warning.contains(term),term);
    }
    @Test void realPickerAndCancelGrantNothingThenConfirmedFixtureUsesLiveRootAndResets(@TempDir Path temp)throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        Path project=Files.createDirectory(temp.resolve("project")).toRealPath();
        Path source=Files.writeString(project.resolve("fixture.txt"),"unchanged");
        Path calls=temp.resolve("calls.jsonl");var extension=new CodexExtension();
        var dirty=new AtomicReference<Set<Path>>(Set.of());
        ExtensionContext context=(ExtensionContext)Proxy.newProxyInstance(ExtensionContext.class.getClassLoader(),new Class<?>[]{ExtensionContext.class},(p,m,args)->switch(m.getName()){
            case "runOnUiThread"->{SwingUtilities.invokeLater((Runnable)args[0]);yield null;}
            case "projectFolder"->project;
            case "dirtyDocumentPaths"->dirty.get();
            default->throw new UnsupportedOperationException(m.getName());
        });
        var event=CodexExtension.class.getDeclaredMethod("event",CodexProcess.class,JsonObject.class);event.setAccessible(true);
        var owner=new AtomicReference<CodexProcess>();
        String java=Path.of(System.getProperty("java.home"),"bin",System.getProperty("os.name").startsWith("Windows")?"java.exe":"java").toString();
        try(var transport=new CodexProcess(List.of(java,"-cp",System.getProperty("java.class.path"),Fixture.class.getName(),calls.toString()),temp.resolve("server"),message->{
            try{event.invoke(extension,owner.get(),message);}catch(Exception error){throw new RuntimeException(error);}
        })){
            owner.set(transport);
            CodexCancellationTest.edt(()->{
                CodexCancellationTest.set(extension,"context",context);CodexCancellationTest.invoke(extension,"build");
                CodexCancellationTest.set(extension,"client",transport);CodexCancellationTest.set(extension,"authenticated",true);CodexCancellationTest.invoke(extension,"updateButtons");
                return null;
            });
            var mode=(JComboBox<?>)CodexCancellationTest.field(extension,"mode");
            var access=(JComboBox<?>)CodexCancellationTest.field(extension,"access");
            var state=(JTextArea)CodexCancellationTest.field(extension,"state");
            var prompt=(JTextArea)CodexCancellationTest.field(extension,"prompt");
            var send=(JButton)CodexCancellationTest.field(extension,"send");
            try{
                CodexCancellationTest.edt(()->{
                    assertEquals(CodexExtension.DIRECTORY_ACCESS,access.getSelectedItem());
                    assertTrue(access.isEnabled(),"access can be selected before any prompt");
                    access.setSelectedIndex(1);assertEquals(CodexExtension.FULL_ACCESS,access.getSelectedItem());
                    assertEquals(1,mode.getSelectedIndex(),"Full access automatically selects Edit; it still needs confirmation");
                    mode.setSelectedIndex(0);assertEquals(CodexExtension.DIRECTORY_ACCESS,access.getSelectedItem());
                    mode.setSelectedIndex(1);access.setSelectedIndex(1);prompt.setText("fixture only (no commands)");
                    dirty.set(Set.of(source));send.doClick(0);
                    assertEquals(CodexExtension.DIRECTORY_ACCESS,access.getSelectedItem());assertTrue(state.getText().contains("Save all"));
                    dirty.set(Set.of());access.setSelectedIndex(1);return null;
                });
                assertFalse(Files.exists(calls),"selecting Full access did not send a request");
                SwingUtilities.invokeLater(()->send.doClick(0));
                CodexCancellationTest.await(()->CodexCancellationTest.field(extension,"approvalDialog") instanceof JDialog d&&d.isShowing());
                CodexCancellationTest.edt(()->{
                    JDialog d=(JDialog)CodexCancellationTest.field(extension,"approvalDialog");
                    assertEquals("codexDialogDeny",d.getRootPane().getDefaultButton().getName());
                    ((JButton)find(d,"codexDialogDeny")).doClick(0);return null;
                });
                CodexCancellationTest.await(()->!Boolean.TRUE.equals(CodexCancellationTest.field(extension,"busy")));
                assertFalse(Files.exists(calls),"cancel denied all protocol traffic");
                CodexCancellationTest.edt(()->{assertEquals(CodexExtension.DIRECTORY_ACCESS,access.getSelectedItem());access.setSelectedIndex(1);return null;});
                SwingUtilities.invokeLater(()->send.doClick(0));
                CodexCancellationTest.await(()->CodexCancellationTest.field(extension,"approvalDialog") instanceof JDialog d&&d.isShowing());
                CodexCancellationTest.edt(()->{
                    JDialog d=(JDialog)CodexCancellationTest.field(extension,"approvalDialog");
                    assertTrue(((JTextArea)find(d,"codexDialogDetails")).getText().contains(project.toString()));
                    ((JButton)find(d,"codexDialogAllow")).doClick(0);return null;
                });
                CodexCancellationTest.await(()->!Boolean.TRUE.equals(CodexCancellationTest.field(extension,"busy")));
                var requests=Files.readAllLines(calls).stream().map(line->JsonParser.parseString(line).getAsJsonObject()).toList();
                assertEquals(List.of("thread/start","turn/start"),requests.stream().map(req->req.get("method").getAsString()).toList());
                assertEquals(JSON.toJsonTree(CodexProcess.fullAccessParams(project,"")),requests.get(0).get("params"));
                assertEquals(Set.of("threadId","input"),requests.get(1).getAsJsonObject("params").keySet());
                assertEquals("unchanged",Files.readString(source));assertNull(CodexCancellationTest.field(extension,"session"));
                assertNull(CodexCancellationTest.field(extension,"pendingReview"));assertFalse(transport.connected());
                CodexCancellationTest.edt(()->{
                    assertEquals(CodexExtension.DIRECTORY_ACCESS,access.getSelectedItem());
                    assertTrue(state.getText().contains("Full access turn completed"),state.getText());
                    assertEquals("Completed",((JLabel)CodexCancellationTest.field(extension,"turnBadge")).getText());
                    var changes=(CodexChangeCard)CodexCancellationTest.field(extension,"changeCard");
                    assertTrue(changes.isVisible());assertEquals("1 file reported",((JLabel)find(changes,"codexEditedFilesTitle")).getText());
                    assertEquals("+2",((JLabel)find(changes,"codexEditedFilesAdded")).getText());
                    assertEquals("-1",((JLabel)find(changes,"codexEditedFilesDeleted")).getText());
                    assertTrue(((JLabel)find(changes,"codexEditedFilesStatus")).getText().contains("Live patch reports only"));
                    var chat=(ch.framedev.assistant.AssistantTranscript)CodexCancellationTest.field(extension,"transcript");
                    chat.flush();
                    assertTrue(chat.getText().contains("fixture command (not executed)"));
                    assertFalse(chat.getText().contains("fixture command output"),"Output should start collapsed");
                    assertTrue(chat.getText().contains("exit 0"));
                    int at=chat.getText().indexOf("fixture command (not executed)");
                    chat.setCaretPosition(at);
                    chat.getActionMap().get("frame.toggleActivity").actionPerformed(new java.awt.event.ActionEvent(chat,0,"expand"));
                    chat.flush();
                    assertTrue(chat.getText().contains("fixture command output"));
                    assertFalse(chat.getText().contains("unrelated output"));
                    return null;
                });
            }finally{CodexCancellationTest.edt(()->{extension.close();return null;});}
        }
    }
    private static Component find(Container parent,String name){
        for(Component c:parent.getComponents()){
            if(name.equals(c.getName()))return c;
            if(c instanceof Container child){var result=find(child,name);if(result!=null)return result;}
        }
        return null;
    }
    public static final class Fixture{
        public static void main(String[] args)throws Exception{
            var calls=Path.of(args[0]);
            try(var in=new BufferedReader(new InputStreamReader(System.in));var out=new PrintWriter(System.out,true)){
                for(String line;(line=in.readLine())!=null;){
                    var request=JsonParser.parseString(line).getAsJsonObject();
                    Files.writeString(calls,line+System.lineSeparator(),StandardOpenOption.CREATE,StandardOpenOption.APPEND);
                    String method=request.get("method").getAsString();Object result;
                    if(method.equals("thread/start"))result=response(Path.of(request.getAsJsonObject("params").get("cwd").getAsString()));
                    else if(method.equals("turn/start"))result=Map.of("turn",Map.of("id","turn","status","inProgress"));
                    else result=Map.of();
                    out.println(JSON.toJson(Map.of("id",request.get("id"),"result",result)));
                    if(method.equals("turn/start")){
                        out.println(JSON.toJson(Map.of("method","item/started","params",Map.of("threadId","full-fixture","turnId","turn","item",Map.of("id","command","type","commandExecution","command","fixture command (not executed)")))));
                        out.println(JSON.toJson(Map.of("method","item/commandExecution/outputDelta","params",Map.of("threadId","full-fixture","turnId","turn","itemId","command","delta","fixture command output"))));
                        out.println(JSON.toJson(Map.of("method","item/commandExecution/outputDelta","params",Map.of("threadId","full-fixture","turnId","wrong-turn","itemId","command","delta","unrelated output"))));
                        out.println(JSON.toJson(Map.of("method","item/completed","params",Map.of("threadId","full-fixture","turnId","turn","item",Map.of("id","command","type","commandExecution","status","completed","exitCode",0,"aggregatedOutput","fixture command output")))));
                        // Fixture reports a patch; it never writes the original project file.
                        out.println(JSON.toJson(Map.of("method","item/completed","params",Map.of("threadId","full-fixture","turnId","turn","item",Map.of(
                                "id","fixture-patch","type","fileChange","status","completed","changes",List.of(Map.of(
                                "path","fixture.txt","kind",Map.of("type","update"),"diff","@@ -1 +1,2 @@\n-unchanged\n+one\n+two\n")))))));
                        out.println(JSON.toJson(Map.of("method","item/agentMessage/delta","params",Map.of("threadId","full-fixture","delta","Fixture answer."))));
                        out.println(JSON.toJson(Map.of("method","turn/completed","params",Map.of("threadId","full-fixture","turn",Map.of("id","turn","status","completed")))));
                    }
                }
            }
        }
    }
}
