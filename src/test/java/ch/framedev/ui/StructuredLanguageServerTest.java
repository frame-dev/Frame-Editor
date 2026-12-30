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
        System.setProperty("user.home",home.toString());
        assertTrue(Yaml.HOME.startsWith(home));
        Yaml.install();
        var settings=Yaml.read(Yaml.HOME.resolve("settings.yml"));
        settings.data().put("autoUpdateLanguageServers",true);
        settings.data().put("autoUpdateExtensions",false);
        Files.writeString(Yaml.HOME.resolve("settings.yml"),settings.dump());
        Path schema=Files.writeString(root.resolve("schema.json"),"""
            {"$schema":"http://json-schema.org/draft-07/schema#","type":"object","properties":{
              "mode":{"type":"string","enum":["frameChoiceAlpha","frameChoiceBeta"]},
              "count":{"type":"integer"}}, "required":["mode","count"]}
            """);
        String json="{\"$schema\":\""+schema.toUri()+"\",\"mode\":\"frame\",\"count\":\"wrong\"}";
        String yaml="# yaml-language-server: $schema="+schema.toUri()+"\nmode: frame\ncount: wrong\n";
        Path jf=Files.writeString(root.resolve("sample.json"),json),yf=Files.writeString(root.resolve("sample.yml"),yaml);
        boolean systemNode;try{Runners.executable("node");systemNode=true;}catch(java.io.IOException missing){systemNode=false;}
        Editor editor=edt(()->{var e=new Editor(new String[0]);e.folder(root);e.open(jf);e.open(yf);e.setVisible(true);return e;});
        try {
            waitFor(()->edt(()->editor.documents.values().stream().filter(d->d.path!=null&&(d.path.equals(jf)||d.path.equals(yf))).allMatch(d->d.server!=null)),180,"Separate structured server provisioning did not attach");
            var jsonTab=edt(()->editor.documents.values().stream().filter(d->jf.equals(d.path)).findFirst().orElseThrow());
            var yamlTab=edt(()->editor.documents.values().stream().filter(d->yf.equals(d.path)).findFirst().orElseThrow());
            assertTrue(jsonTab.server.serverName().contains("vscode-json-language-server"),jsonTab.server.serverName());
            assertTrue(yamlTab.server.serverName().contains("yaml-language-server"),yamlTab.server.serverName());
            assertNotEquals(jsonTab.server.serverName(),yamlTab.server.serverName());
            if(!systemNode){assertTrue(Runners.executable("node").startsWith(home));System.out.println("FRAME-LOCAL NODE VERIFIED");}
            String[] ids={"json","yaml"};String[] programs={"vscode-json-language-server","yaml-language-server"};
            String[] contents={json,yaml};
            var tabs=List.of(jsonTab,yamlTab);
            for(int i=0;i<tabs.size();i++){
                var doc=tabs.get(i).server;
                var diagnostics=new AtomicReference<List<Diagnostic>>(List.of());
                doc.listen(diagnostics::set);
                String content=contents[i]+"\n";
                Position position=i==0?new Position(0,content.indexOf("frame")+5):new Position(1,"mode: frame".length());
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
                assertTrue(Path.of(cmd.getFirst()).startsWith(home),cmd.toString());
                // Verify the same explicit action bound to Ctrl+Space retrieves the schema item in the Editor.
                var tab=tabs.get(i);
                int caret=i==0?content.indexOf("frame")+5:content.indexOf("mode: frame")+"mode: frame".length();
                edt(()->{editor.select(tab);tab.area.setText(content);tab.area.setCaretPosition(caret);tab.area.requestFocusInWindow();return null;});
                Thread.sleep(300);
                edt(()->{var action=editor.actions.get("complete");assertNotNull(action.getValue(Action.ACCELERATOR_KEY));action.actionPerformed(null);return null;});
                waitFor(()->edt(()->tab.completion.getCompletionProvider().getCompletions(tab.area).stream().anyMatch(c->c.getInputText().contains("frameChoiceAlpha"))),15,ids[i]+" editor Ctrl+Space action did not present schema suggestions");
                edt(()->{tab.completion.hideChildWindows();return null;});
                System.out.println(ids[i]+" verified schema completion, schema diagnostics, Ctrl+Space action, "+doc.serverName()+" generation="+doc.connectionGeneration());
            }
        } finally {edt(()->{editor.dispose();return null;});LanguageServers.awaitShutdowns();}
    }
}
