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
   assertEquals("frame-python-lsp  |  Release 1.1.0  |  Available",OfficialExtensionBrowser.rowText("frame-python-lsp","1.1.0",null,"Available"));
   assertEquals("frame-python-lsp  |  Installed 1.1.0 | Release 1.1.0  |  Enabled",OfficialExtensionBrowser.rowText("frame-python-lsp","1.1.0","1.1.0","Enabled"));
   assertEquals("frame-python-lsp  |  Installed 1.1.0 | Release 1.2.0  |  Enabled",OfficialExtensionBrowser.rowText("frame-python-lsp","1.2.0","1.1.0","Enabled"));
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
 static Path fixtureJar(Path file,String id,String version,String min)throws Exception{
   try(var out=new java.util.jar.JarOutputStream(Files.newOutputStream(file))){
     out.putNextEntry(new java.util.jar.JarEntry(ExtensionMetadata.RESOURCE));
     out.write(("id="+id+"\nversion="+version+"\nauthor=Frame Dev\nminFrameVersion="+min+"\nmaxFrameVersion=3.0.0\nminApiVersion=1\nmaxApiVersion=2\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));out.closeEntry();
     out.putNextEntry(new java.util.jar.JarEntry("META-INF/services/ch.framedev.extensions.FrameExtension"));out.closeEntry();
   }
   return file;
 }
 @Test void localInventoryDistinguishesVersionsAndCustomAliases(@TempDir Path dir)throws Exception{
   var python=entry("frame-python-lsp");
   Path old=fixtureJar(dir.resolve("frame-python-lsp.jar"),"frame-python-lsp","1.0.0","1.0.2");
   var inventory=OfficialExtensionBrowser.installedSnapshot(dir);
   var local=inventory.get("frame-python-lsp");assertEquals(1,local.size());
   assertTrue(OfficialExtensionBrowser.newerRelease(python,local));assertTrue(local.getFirst().compatible());
   assertTrue(OfficialExtensionBrowser.matches("python frame dev 1.0","frame-python-lsp","Frame Dev","1.0.0"));
   assertFalse(OfficialExtensionBrowser.matches("python rust","frame-python-lsp"));
   fixtureJar(dir.resolve("custom.jar"),"frame-python-lsp","1.0.0","1.0.2");
   local=OfficialExtensionBrowser.installedSnapshot(dir).get("frame-python-lsp");
   assertEquals(2,local.size());assertFalse(OfficialExtensionBrowser.newerRelease(python,local));assertTrue(OfficialExtensionBrowser.needsReview(local,"Disabled"));
   Files.delete(old);
   local=OfficialExtensionBrowser.installedSnapshot(dir).get("frame-python-lsp");
   assertFalse(local.getFirst().manageable());assertFalse(OfficialExtensionBrowser.newerRelease(python,local));
   fixtureJar(dir.resolve("frame-csharp-lsp.jar"),"frame-csharp-lsp","1.2.0","2.0.0");
   var incompatible=OfficialExtensionBrowser.installedSnapshot(dir).get("frame-csharp-lsp");
   assertFalse(incompatible.getFirst().compatible());assertTrue(OfficialExtensionBrowser.needsReview(incompatible,"Disabled"));
 }
 @Test void catalogFailureDisablesInstallAndInstalledCompatibilityIsIndependent(@TempDir Path dir)throws Exception{
   Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
   fixtureJar(dir.resolve("frame-python-lsp.jar"),"frame-python-lsp","1.0.0","2.0.0");
   var a=entry("frame-python-lsp");var b=entry("frame-csharp-lsp");
   var calls=new java.util.concurrent.atomic.AtomicInteger();
   var task=new FutureTask<Void>(()->{
     var editor=new Editor(new String[0]);try(var host=new ExtensionHost(editor,dir)){
       host.start();var result=new CompletableFuture<Void>();var step=new int[]{0};
       var timer=new javax.swing.Timer(50,null);timer.addActionListener(event->{
         JDialog dialog=Arrays.stream(Window.getWindows()).filter(w->w instanceof JDialog d&&d.isShowing()&&d.getTitle().equals("Official Extension Browser")).map(w->(JDialog)w).findFirst().orElse(null);
         if(dialog==null)return;
         try{
           JLabel status=find(dialog,JLabel.class,"officialExtensionStatus");JList<?> list=find(dialog,JList.class,"officialExtensionList");
           var refresh=find(dialog,JButton.class,"officialRefresh");
           if(step[0]==0&&status.getText().startsWith("2 official extensions")&&refresh.isEnabled()){
             var search=find(dialog,JTextField.class,"officialExtensionSearch");
             var filter=find(dialog,JComboBox.class,"officialExtensionFilter");
             search.setText("python frame dev");assertEquals(1,list.getModel().getSize());
             assertFalse(find(dialog,JButton.class,"officialEnable").isEnabled(),"installed JAR is incompatible even though catalog is compatible");
             assertTrue(find(dialog,JTextArea.class,"officialExtensionDetail").getText().contains("running "));
             filter.setSelectedIndex(4);assertEquals(1,list.getModel().getSize());
             search.setText("csharp");filter.setSelectedIndex(0);
             assertTrue(find(dialog,JButton.class,"officialInstall").isEnabled());
             step[0]=1;refresh.doClick(0);
           }else if(step[0]==1&&refresh.isEnabled()&&status.getText().startsWith("Catalog unavailable")){
             assertEquals(1,list.getModel().getSize());assertFalse(find(dialog,JButton.class,"officialInstall").isEnabled());
             assertTrue(find(dialog,JTextArea.class,"officialExtensionDetail").getText().contains("stale"));
             assertTrue(status.getText().contains("Refresh"));result.complete(null);
           }
         }catch(Throwable error){result.completeExceptionally(error);}
         finally{if(result.isDone()){timer.stop();dialog.dispose();}}
       });timer.start();
       var timeout=new javax.swing.Timer(6000,event->{if(!result.isDone()){result.completeExceptionally(new AssertionError("Browser not ready"));for(Window w:Window.getWindows())if(w instanceof JDialog d&&d.getTitle().equals("Official Extension Browser"))d.dispose();}});timeout.setRepeats(false);timeout.start();
       OfficialExtensionBrowser.show(editor,host,dir,()->{},()->{if(calls.incrementAndGet()==1)return List.of(a,b);throw new java.io.IOException("simulated offline");});
       timeout.stop();timer.stop();result.get(1,TimeUnit.SECONDS);
     }finally{editor.dispose();}
     return null;
   });SwingUtilities.invokeAndWait(task);task.get();assertEquals(2,calls.get());
 }
 @Test void reviewedDigestAndProfileCannotBeSwapped(@TempDir Path dir)throws Exception{
   Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
   String name="frame-python-lsp.jar";
   Path jar=fixtureJar(dir.resolve(name),"frame-python-lsp","1.0.0","1.0.2");
   String approved=OfficialExtensionBrowser.installedSnapshot(dir).get("frame-python-lsp").getFirst().digest();
   assertEquals(ExtensionHost.digest(jar),approved);
   var task=new FutureTask<Void>(()->{
     var editor=new Editor(new String[0]);try(var host=new ExtensionHost(editor,dir)){
       host.start();
       fixtureJar(jar,"frame-python-lsp","1.0.1","1.0.2");
       assertThrows(java.io.IOException.class,()->host.enableReviewedExtension(name,approved,"Default"));
       assertTrue(ExtensionProfiles.open(dir).enabled().isEmpty());
       String now=ExtensionHost.digest(jar);host.createProfile("Other",false);
       assertThrows(java.io.IOException.class,()->host.enableReviewedExtension(name,now,"Default"));
       assertTrue(ExtensionProfiles.open(dir).enabled().isEmpty());
     }finally{editor.dispose();}
     return null;
   });SwingUtilities.invokeAndWait(task);task.get();
 }
 @Test void installationWithoutPriorTrustStillRejectsConcurrentManifestChange(@TempDir Path dir)throws Exception{
   Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
   String name="frame-python-lsp.jar";
   Path staged=fixtureJar(dir.resolve("staged.tmp"),"frame-python-lsp","1.1.0","1.0.2");
   String hash=ExtensionHost.digest(staged);
   var candidate=new OfficialExtensionUpdates.Indexed(ExtensionMetadata.read(staged),new OfficialExtensionUpdates.Asset(name,hash,URI.create("https://example.invalid/staged")));
   var task=new FutureTask<Void>(()->{
     var editor=new Editor(new String[0]);try(var host=new ExtensionHost(editor,dir)){
       host.start();assertTrue(ExtensionProfiles.open(dir).enabled().isEmpty());
       var other=ExtensionProfiles.open(dir);other.enable(name,hash);
       assertThrows(java.io.IOException.class,()->host.installOfficial(candidate,staged));
       assertFalse(Files.exists(dir.resolve(name)),"Stale no-op trust removal cannot leave a newly trusted JAR installed");
       assertEquals(hash,ExtensionProfiles.open(dir).enabled().get(name),"Concurrent approval record must not be overwritten");
     }finally{editor.dispose();}
     return null;
   });SwingUtilities.invokeAndWait(task);task.get();
 }
 @Test void installationRollsBackWhenAnotherWindowChangesTrust(@TempDir Path dir)throws Exception{
   Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
   String name="frame-python-lsp.jar";
   Path stage=fixtureJar(dir.resolve("staged.tmp"),"frame-python-lsp","1.1.0","1.0.2");
   String hash=ExtensionHost.digest(stage);
   var candidate=new OfficialExtensionUpdates.Indexed(ExtensionMetadata.read(stage),new OfficialExtensionUpdates.Asset(name,hash,URI.create("https://example.invalid/staged")));
   var profiles=ExtensionProfiles.open(dir);profiles.enable(name,"a".repeat(64));
   var task=new FutureTask<Void>(()->{
     var editor=new Editor(new String[0]);try(var host=new ExtensionHost(editor,dir)){
       host.start();ExtensionProfiles.open(dir).create("Other",false);
       assertThrows(java.io.IOException.class,()->host.installOfficial(candidate,stage));
       assertFalse(Files.exists(dir.resolve(name)),"failed trust commit cannot leave installed JAR");
       var current=ExtensionProfiles.open(dir);
       assertEquals("Other",current.active());assertEquals("a".repeat(64),current.enabled("Default").get(name));assertTrue(current.enabled("Other").isEmpty());
     }finally{editor.dispose();}
     return null;
   });SwingUtilities.invokeAndWait(task);task.get();
 }
 @Test @org.junit.jupiter.api.condition.EnabledIfSystemProperty(named="frame.live.catalog",matches="true")
 void verifiedLiveCatalogInstallsEnablesAndUninstalls(@TempDir Path dir)throws Exception{
   Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
   String snapshot=System.getenv("FRAME_TEST_OFFICIAL_RELEASES_JSON");
   var entries=snapshot==null||snapshot.isBlank()?OfficialExtensionUpdates.catalog(dir):
       OfficialExtensionUpdates.catalogFromReleases(dir,com.google.gson.JsonParser.parseString(
           Files.readString(Path.of(snapshot))).getAsJsonArray());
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
