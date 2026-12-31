package ch.framedev.ui;
import ch.framedev.config.Yaml;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import java.awt.*;
import java.nio.file.*;
import java.net.URI;
import java.util.*;
import java.util.List;
import java.util.concurrent.*;
import javax.swing.*;
import static org.junit.jupiter.api.Assertions.*;
class OfficialExtensionBrowserTest {
 @TempDir static Path home;
 @BeforeAll static void setup()throws Exception{
   System.setProperty("user.home",home.toString());assertTrue(Yaml.HOME.startsWith(home));Yaml.install();
   Path settings=Yaml.HOME.resolve("settings.yml");var yaml=Yaml.read(settings);
   yaml.data().put("autoUpdateExtensions",false);yaml.data().put("autoUpdateLanguageServers",false);Files.writeString(settings,yaml.dump());
 }
 @Test void readableVersionSeparators(){
   assertEquals("frame-python-lsp  1.1.0  |  Available",OfficialExtensionBrowser.rowText("frame-python-lsp","1.1.0",null,"Available"));
   assertEquals("frame-python-lsp  1.1.0  |  Enabled",OfficialExtensionBrowser.rowText("frame-python-lsp","1.1.0","1.1.0","Enabled"));
   assertEquals("frame-python-lsp  1.1.0 -> 1.2.0  |  Enabled",OfficialExtensionBrowser.rowText("frame-python-lsp","1.2.0","1.1.0","Enabled"));
 }
 @Test void actualBrowserSearchAndFilter(@TempDir Path dir)throws Exception{
   Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
   var a=entry("frame-python-lsp");var b=entry("frame-csharp-lsp");
   var task=new FutureTask<Void>(()->{
     var editor=new Editor(new String[0]);try(var host=new ExtensionHost(editor,dir)){
       host.start();
       var result=new CompletableFuture<Void>();
       var timer=new javax.swing.Timer(50,null);timer.addActionListener(event->{
         JDialog dialog=Arrays.stream(Window.getWindows()).filter(w->w instanceof JDialog d&&d.isShowing()&&d.getTitle().equals("Official Extension Browser")).map(w->(JDialog)w).findFirst().orElse(null);
         if(dialog==null)return;
         try{
           JList<?> list=find(dialog,JList.class,"officialExtensionList");
           if(list==null||list.getModel().getSize()!=2)return;
           assertNotNull(find(dialog,JLabel.class,"officialExtensionStatus"));assertEquals("2 official extensions | Profile: Default",find(dialog,JLabel.class,"officialExtensionStatus").getText());
           JTextField search=find(dialog,JTextField.class,"officialExtensionSearch");
           JComboBox<?> filter=find(dialog,JComboBox.class,"officialExtensionFilter");
           search.setText("python");assertEquals(1,list.getModel().getSize());assertEquals(a,list.getModel().getElementAt(0));
           filter.setSelectedIndex(1);assertEquals(0,list.getModel().getSize());
           filter.setSelectedIndex(2);assertEquals(1,list.getModel().getSize());
           result.complete(null);
         }catch(Throwable error){result.completeExceptionally(error);}
         finally{if(result.isDone()){timer.stop();dialog.dispose();}}
       });timer.start();
       var timeout=new javax.swing.Timer(5000,event->{if(!result.isDone()){result.completeExceptionally(new AssertionError("Browser not ready"));for(Window w:Window.getWindows())if(w instanceof JDialog d&&d.getTitle().equals("Official Extension Browser"))d.dispose();}});timeout.setRepeats(false);timeout.start();
       OfficialExtensionBrowser.show(editor,host,dir,()->{},()->List.of(a,b));
       timeout.stop();timer.stop();result.get(1,TimeUnit.SECONDS);
     }finally{editor.dispose();}
     return null;
   });SwingUtilities.invokeAndWait(task);task.get();
 }
 static <T extends Component>T find(Component root,Class<T> type,String name){
   if(type.isInstance(root)&&name.equals(root.getName()))return type.cast(root);
   if(root instanceof Container container)for(Component child:container.getComponents()){T match=find(child,type,name);if(match!=null)return match;}
   return null;
 }
 static OfficialExtensionUpdates.Indexed entry(String id){
   var m=new ExtensionMetadata(id,"1.1.0","Frame Dev","1.0.2","2.0.0",1,2);
   return new OfficialExtensionUpdates.Indexed(m,new OfficialExtensionUpdates.Asset(id+".jar","a".repeat(64),URI.create("https://example.invalid/"+id)));
 }
 @Test @org.junit.jupiter.api.condition.EnabledIfSystemProperty(named="frame.live.catalog",matches="true")
 void verifiedLiveCatalogInstallsEnablesAndUninstalls(@TempDir Path dir)throws Exception{
   Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
   var entries=OfficialExtensionUpdates.catalog(dir);
   assertTrue(entries.size()>=18);var python=entries.stream().filter(e->e.metadata().id().equals("frame-python-lsp")).findFirst().orElseThrow();
   Path staged=OfficialExtensionUpdates.stageInstall(dir,python);
   assertEquals(python.asset().hash(),ExtensionHost.digest(staged));
   var task=new FutureTask<Void>(()->{
     var editor=new Editor(new String[0]);try(var host=new ExtensionHost(editor,dir)){
       host.start();host.createProfile("Other",false);host.selectProfile("Default");
       String name=host.installOfficial(python,staged);
       assertEquals("Disabled",host.extensionStatus(name));
       assertEquals(List.of(name),host.installedByIdentity(python.metadata().id()));
       assertThrows(java.io.IOException.class,()->host.installOfficial(python,dir.resolve(name)));
       host.enableExtension(name);assertEquals("Enabled",host.extensionStatus(name));assertTrue(host.languageEnabled("python"));
       host.selectProfile("Other");assertEquals("Disabled",host.extensionStatus(name));host.selectProfile("Default");
       host.uninstallExtension(name);assertFalse(Files.exists(dir.resolve(name)));
       var profiles=ExtensionProfiles.open(dir);assertEquals(List.of("Default","Other"),profiles.names());assertTrue(profiles.enabled("Default").isEmpty());assertTrue(profiles.enabled("Other").isEmpty());
       assertTrue(host.installedByIdentity(python.metadata().id()).isEmpty());
     }finally{editor.dispose();}
     return null;
   });SwingUtilities.invokeAndWait(task);task.get();
 }
}
