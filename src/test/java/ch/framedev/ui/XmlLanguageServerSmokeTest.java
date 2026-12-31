package ch.framedev.ui;
import ch.framedev.config.*;
import ch.framedev.editor.DocumentTab;
import org.eclipse.lsp4j.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import java.awt.GraphicsEnvironment;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import javax.swing.*;
import static org.junit.jupiter.api.Assertions.*;
class XmlLanguageServerSmokeTest {
 @TempDir static Path home;
 @Test @org.junit.jupiter.api.condition.EnabledIfSystemProperty(named="frame.live.xml",matches="true")
 void existingProfileAutomaticallyStartsRealXmlServerAndSchemaCompletion(@TempDir Path project)throws Exception{
   Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
   System.setProperty("user.home",home.toString());assertTrue(Yaml.HOME.startsWith(home),"isolated config");
   Yaml.install();
   Path config=Yaml.HOME.resolve("servers.yml");var servers=Yaml.read(config);servers.data().remove("xml");Files.writeString(config,servers.dump());
   Path settings=Yaml.HOME.resolve("settings.yml");var options=Yaml.read(settings);options.data().put("autoUpdateLanguageServers",true);options.data().put("autoUpdateExtensions",false);Files.writeString(settings,options.dump());
   Files.writeString(project.resolve("fixture.xsd"),"""
       <xs:schema xmlns:xs="http://www.w3.org/2001/XMLSchema">
         <xs:element name="configuration">
           <xs:complexType><xs:sequence><xs:element name="uniqueXmlSetting" type="xs:string"/></xs:sequence></xs:complexType>
         </xs:element>
       </xs:schema>
       """);
   String base="<configuration xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\" xsi:noNamespaceSchemaLocation=\"fixture.xsd\">\n  <\n</configuration>";
   Path xml=Files.writeString(project.resolve("pom.xml"),base);
   var task=new FutureTask<Editor>(()->{var e=new Editor(new String[0]);e.setVisible(true);e.openPath(xml);return e;});SwingUtilities.invokeAndWait(task);Editor editor=task.get();
   try{
      long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(100);
      DocumentTab doc=null;
      while(System.nanoTime()<deadline){
          var check=new FutureTask<DocumentTab>(()->editor.current());SwingUtilities.invokeAndWait(check);doc=check.get();
          if(doc!=null&&doc.server!=null)break;Thread.sleep(250);
      }
      assertNotNull(doc);assertEquals("xml",LanguagePacks.id(doc.language));assertNotNull(doc.server,"XML language server did not auto-install/attach");
      var managerCommand=ManagedLanguageServers.command("xml",List.of("lemminx"));
      assertTrue(managerCommand.stream().anyMatch(s->s.endsWith("lemminx-0.31.2.jar")));
      assertTrue(editor.languageExtensionEnabled("xml"));assertTrue(editor.config.servers.containsKey("xml"));
      var server=doc.server; assertEquals("lemminx",server.serverName());
      boolean found=false;
      while(System.nanoTime()<deadline&&!found){
          try{
             var response=server.query(base,(service,id)->service.completion(new CompletionParams(id,new Position(1,3))),20).get(25,TimeUnit.SECONDS);
             var items=response.isLeft()?response.getLeft():response.getRight().getItems();
             found=items.stream().anyMatch(item->item.getLabel().contains("uniqueXmlSetting"));
          }catch(ExecutionException transientFailure){}
          if(!found)Thread.sleep(500);
      }
      assertTrue(found,"LemMinX did not return schema-defined uniqueXmlSetting");
      var diagnostic=new CompletableFuture<List<Diagnostic>>();
      var observed=new java.util.concurrent.atomic.AtomicReference<List<Diagnostic>>(List.of());
      server.listen(items->{observed.set(items);if(items.stream().anyMatch(d->d.getSeverity()==DiagnosticSeverity.Error&&d.getMessage().contains("wrongXmlSetting")))diagnostic.complete(items);});
      String invalid=base.replace("  <\n","  <wrongXmlSetting/>\n");
      // Use the actual editor buffer; an asynchronous document sync must not restore the old text.
      DocumentTab tab=doc;
      SwingUtilities.invokeAndWait(()->tab.area.setText(invalid));
      server.query(invalid,(service,id)->service.completion(new CompletionParams(id,new Position(1,3)))).get(20,TimeUnit.SECONDS);
      try { assertTrue(diagnostic.get(30,TimeUnit.SECONDS).stream().anyMatch(d->d.getMessage().contains("wrongXmlSetting"))); }
      catch (TimeoutException ex) { throw new AssertionError("Expected live XML diagnostic; observed: "+observed.get(),ex); }
      String pom="<project xmlns=\"http://maven.apache.org/POM/4.0.0\" xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\" xsi:schemaLocation=\"http://maven.apache.org/POM/4.0.0 https://maven.apache.org/xsd/maven-4.0.0.xsd\">\n  <\n</project>";
      SwingUtilities.invokeAndWait(()->tab.area.setText(pom));
      boolean maven=false;long mavenDeadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(60);
      while(System.nanoTime()<mavenDeadline&&!maven){
          try{
              var response=server.query(pom,(service,id)->service.completion(new CompletionParams(id,new Position(1,3))),20).get(25,TimeUnit.SECONDS);
              var items=response.isLeft()?response.getLeft():response.getRight().getItems();
              maven=items.stream().anyMatch(item->item.getLabel().contains("modelVersion"));
          }catch(ExecutionException transientFailure){}
          if(!maven)Thread.sleep(500);
      }
      assertTrue(maven,"LemMinX did not return Maven POM schema element modelVersion");
      System.out.println("Verified automatic XML via LemMinX on pom.xml: schema completion, validation error, and Maven modelVersion completion.");
   }finally{SwingUtilities.invokeAndWait(editor::dispose);ch.framedev.editor.LanguageServers.awaitShutdowns();}
 }
}
