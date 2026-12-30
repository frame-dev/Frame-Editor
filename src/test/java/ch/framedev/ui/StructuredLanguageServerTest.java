package ch.framedev.ui;

import ch.framedev.config.*;
import ch.framedev.editor.*;
import org.eclipse.lsp4j.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import java.awt.GraphicsEnvironment;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import javax.swing.*;
import static org.junit.jupiter.api.Assertions.*;

class StructuredLanguageServerTest {
    @TempDir static Path home;
    static <T> T edt(Callable<T> action)throws Exception{var t=new FutureTask<T>(action);SwingUtilities.invokeAndWait(t);return t.get();}
    static void waitFor(Callable<Boolean> condition,int seconds,String message)throws Exception{
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(seconds);
        while(System.nanoTime()<deadline){if(condition.call())return;Thread.sleep(100);}fail(message);
    }
    @Test @org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named="FRAME_REQUIRE_LSP_TESTS",matches="(?i)true")
    void freshEditorProvisioningAndSeparateSchemaServers(@TempDir Path root)throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        Path canonicalHome=home.toRealPath(), project=root.toRealPath();
        System.setProperty("user.home",canonicalHome.toString());
        assertTrue(Yaml.HOME.startsWith(canonicalHome));
        Yaml.install();
        var settings=Yaml.read(Yaml.HOME.resolve("settings.yml"));
        settings.data().put("autoUpdateLanguageServers",true);
        settings.data().put("autoUpdateExtensions",false);
        Files.writeString(Yaml.HOME.resolve("settings.yml"),settings.dump());
        Path schema=Files.writeString(project.resolve("schema.json"),"""
            {"$schema":"http://json-schema.org/draft-07/schema#","type":"object","properties":{
              "mode":{"type":"string","enum":["frameChoiceAlpha","frameChoiceBeta"]},
              "count":{"type":"integer"}}, "required":["mode","count"]}
            """);
        String json="{\"$schema\":\""+schema.toUri()+"\",\"mode\":\"frame\",\"count\":\"wrong\"}";
        String yaml="# yaml-language-server: $schema="+schema.toUri()+"\nmode: frame\ncount: wrong\n";
        Path jf=Files.writeString(project.resolve("sample.json"),json).toRealPath(),yf=Files.writeString(project.resolve("sample.yml"),yaml).toRealPath();
        boolean systemNode;try{Runners.executable("node");systemNode=true;}catch(java.io.IOException missing){systemNode=false;}
        // Preserve the actual auto-install path if no external executable is on PATH. On
        // developer/CI machines with external wrappers, exercise managed installation via a
        // stale isolated active directory (repair scenario) rather than using the global tool.
        provisionIfExternal(canonicalHome,"json","vscode-json-language-server","vscode-langservers-extracted@4.10.0");
        provisionIfExternal(canonicalHome,"yaml","yaml-language-server","yaml-language-server@2.0.0");
        Editor editor=edt(()->{var e=new Editor(new String[0]);e.folder(project);e.open(jf);e.open(yf);e.setVisible(true);return e;});
        try {
            waitFor(()->edt(()->editor.documents.values().stream().anyMatch(d->jf.equals(d.path)&&d.server!=null) && editor.documents.values().stream().anyMatch(d->yf.equals(d.path)&&d.server!=null)),180,"Separate structured server provisioning did not attach");
            var jsonTab=edt(()->editor.documents.values().stream().filter(d->jf.equals(d.path)).findFirst().orElseThrow());
            var yamlTab=edt(()->editor.documents.values().stream().filter(d->yf.equals(d.path)).findFirst().orElseThrow());
            assertTrue(jsonTab.server.serverName().contains("vscode-json-language-server"),jsonTab.server.serverName());
            assertTrue(yamlTab.server.serverName().contains("yaml-language-server"),yamlTab.server.serverName());
            assertNotEquals(jsonTab.server.serverName(),yamlTab.server.serverName());
            if(!systemNode){assertTrue(Runners.executable("node").toRealPath().startsWith(canonicalHome));System.out.println("FRAME-LOCAL NODE VERIFIED");}
            String[] ids={"json","yaml"};String[] programs={"vscode-json-language-server","yaml-language-server"};
            String[] contents={json,yaml};
            var tabs=List.of(jsonTab,yamlTab);
            for(int i=0;i<tabs.size();i++){
                var doc=tabs.get(i).server;
                var diagnostics=new AtomicReference<List<Diagnostic>>(List.of());
                doc.listen(diagnostics::set);
                String content=contents[i]+"\n";
                Position position=i==0?new Position(0,content.indexOf("\"mode\":\"frame\"")+"\"mode\":\"frame".length()):new Position(1,"mode: frame".length());
                long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(45);
                List<CompletionItem> items=List.of();
                do {
                    try{
                        var result=doc.query(content,(service,id)->service.completion(new CompletionParams(id,position))).get(20,TimeUnit.SECONDS);
                        if(result!=null)items=result.isLeft()?result.getLeft():result.getRight().getItems();
                    }catch(ExecutionException ex){System.out.println(ids[i]+" startup/query: "+ex.getCause());}
                    if(items.stream().anyMatch(item->item.getLabel().contains("frameChoiceAlpha")))break;
                    Thread.sleep(250);
                }while(System.nanoTime()<deadline);
                assertTrue(items.stream().anyMatch(item->item.getLabel().contains("frameChoiceAlpha")),ids[i]+" completion "+items.stream().map(CompletionItem::getLabel).toList()+" status="+doc.progress());
                waitFor(()->diagnostics.get().stream().anyMatch(d->d.getMessage().toLowerCase(Locale.ROOT).contains("integer")||d.getMessage().toLowerCase(Locale.ROOT).contains("type")),15,ids[i]+" actual schema diagnostics missing: "+diagnostics.get());
                assertTrue(doc.connectionGeneration()>0);
                var cmd=ManagedLanguageServers.command(ids[i],List.of(programs[i],"--stdio"));
                assertTrue(Path.of(cmd.getFirst()).toRealPath().startsWith(canonicalHome),cmd.toString());
                // Verify the same explicit action bound to Ctrl+Space retrieves the schema item in the Editor.
                var tab=tabs.get(i);
                int caret=i==0?content.indexOf("\"mode\":\"frame\"")+"\"mode\":\"frame".length():content.indexOf("mode: frame")+"mode: frame".length();
                edt(()->{editor.select(tab);tab.area.setText(content);tab.area.setCaretPosition(caret);tab.area.requestFocusInWindow();return null;});
                Thread.sleep(300);
                edt(()->{var action=editor.actions.get("complete");assertNotNull(action.getValue(Action.ACCELERATOR_KEY));action.actionPerformed(null);return null;});
                waitFor(()->edt(()->tab.completion.getCompletionProvider().getCompletions(tab.area).stream().anyMatch(c->c.getInputText().contains("frameChoiceAlpha"))),15,ids[i]+" editor Ctrl+Space action did not present schema suggestions");
                edt(()->{tab.completion.hideChildWindows();return null;});
                System.out.println(ids[i]+" verified schema completion, schema diagnostics, Ctrl+Space action, "+doc.serverName()+" generation="+doc.connectionGeneration());
            }
        } finally {edt(()->{editor.dispose();return null;});LanguageServers.awaitShutdowns();}
    }

    private static void provisionIfExternal(Path home,String id,String program,String pkg)throws Exception {
        Path external;
        try{external=Runners.executable(program);}
        catch(java.io.IOException missing){return;}
        if(external.toRealPath().startsWith(home))return;
        Path base=ManagedToolDownloads.toolsRoot().resolve("managed-lsp").resolve(id);
        Files.createDirectories(base.resolve("server-repair-fixture"));
        Files.writeString(base.resolve("active"),"server-repair-fixture");
        var declared=List.of(program,"--stdio");
        // This fixture explicitly runs the same due/update pair as Editor, so editor
        // activation must not schedule a duplicate background npm check during test cleanup.
        assertTrue(ManagedLanguageServers.due(id,declared,List.of(pkg)));
        assertTrue(ManagedLanguageServers.update(id,declared,List.of(pkg)),"Expected repair of incomplete Frame-local server "+id);
        var resolved=ManagedLanguageServers.command(id,declared);
        assertTrue(Path.of(resolved.getFirst()).toRealPath().startsWith(home),resolved.toString());
        System.out.println("ISOLATED MANAGED "+id+" REPAIR VERIFIED WITH EXTERNAL PATH");
    }
}
