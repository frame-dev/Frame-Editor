package ch.framedev.ui;
import ch.framedev.config.Yaml;
import ch.framedev.extensions.ProjectRunner;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import javax.swing.*;
import static org.junit.jupiter.api.Assertions.*;
class PublishedUpdateSmokeTest {
 @TempDir static Path home;
 static final List<String> languages=List.of("python","csharp","cpp");
 @Test @org.junit.jupiter.api.condition.EnabledIfSystemProperty(named="frame.live.update.dir",matches=".+") void reviewedPublishedAdaptersRegisterRunnersWithoutStartupReplacement()throws Exception{
  System.setProperty("user.home",home.toString());
  assertTrue(Yaml.HOME.startsWith(home),"Isolated configuration mandatory");
  Yaml.install();
  Path settings=Yaml.HOME.resolve("settings.yml");
  var yaml=Yaml.read(settings);yaml.data().put("autoUpdateLanguageServers",false);
  boolean local=Boolean.getBoolean("frame.test.local");
  yaml.data().put("autoUpdateExtensions",!local&&!Boolean.getBoolean("frame.test.adopt"));Files.writeString(settings,yaml.dump());
  Path dir=Files.createDirectories(Yaml.HOME.resolve("extensions"));
  Path old=Path.of(System.getProperty("frame.live.update.dir")).toAbsolutePath();
  boolean adopt=Boolean.getBoolean("frame.test.adopt");
  Map<String,String> oldHashes=new LinkedHashMap<>();
  for(String language:languages){
   String name="frame-"+language+"-lsp-1.0-SNAPSHOT.jar";
   Files.copy(old.resolve(name),dir.resolve(name));
   if(adopt&&language.equals("csharp")){
    try(var out=Files.newOutputStream(dir.resolve(name),StandardOpenOption.APPEND)){out.write("local build".getBytes());}
    assertTrue(OfficialExtensionUpdates.canAdopt(dir,name));
    assertNotEquals(ExtensionHost.digest(old.resolve(name)),ExtensionHost.digest(dir.resolve(name)));
   }
   oldHashes.put(name,ExtensionHost.digest(dir.resolve(name)));
  }
  Path custom=Files.copy(old.resolve("frame-python-lsp-1.0-SNAPSHOT.jar"),dir.resolve("custom-adapter.jar"));
  String customHash=ExtensionHost.digest(custom);
  assertFalse(OfficialExtensionUpdates.canAdopt(dir,custom.getFileName().toString()));
  if(adopt){
   var duplicate=Files.copy(dir.resolve("frame-csharp-lsp-1.0-SNAPSHOT.jar"),dir.resolve("frame-csharp-lsp.jar"));
   assertFalse(OfficialExtensionUpdates.canAdopt(dir,"frame-csharp-lsp-1.0-SNAPSHOT.jar"));
   Files.delete(duplicate);
   assertTrue(OfficialExtensionUpdates.canAdopt(dir,"frame-csharp-lsp-1.0-SNAPSHOT.jar"));
  }
  var profiles=ExtensionProfiles.open(dir);
  oldHashes.forEach((name,hash)->{try{profiles.enable(name,hash);}catch(Exception e){throw new RuntimeException(e);}});
  profiles.create("Second enabled",true);profiles.create("Disabled",false);profiles.select("Default");
  Path data=Yaml.HOME.resolve("extension-data").resolve(UUID.nameUUIDFromBytes("frame.python".getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString());
  Files.createDirectories(data);Files.writeString(data.resolve("custom-setting.txt"),"preserved");
  var task=new FutureTask<Editor>(()->new Editor(new String[0]));
  SwingUtilities.invokeAndWait(task);Editor editor=task.get();
  try{
   if(local||adopt){
    var approved=(!local&&adopt)?OfficialExtensionUpdates.adopt(dir,"frame-csharp-lsp-1.0-SNAPSHOT.jar",oldHashes.get("frame-csharp-lsp-1.0-SNAPSHOT.jar")):null;
    var apply=new FutureTask<Void>(()->{
     var field=Editor.class.getDeclaredField("extensions");field.setAccessible(true);
     var host=(ExtensionHost)field.get(editor);
     if(local)for(String language:languages){
      String name="frame-"+language+"-lsp-1.0-SNAPSHOT.jar";
      assertEquals("Enabled",host.extensionStatus(name),"Published old JAR must link and activate before replacement: "+name);
      assertTrue(host.languageEnabled(language),"Old adapter must register its actual language: "+language);
      assertEquals(oldHashes.get(name),ExtensionHost.digest(dir.resolve(name)));
     }
     for(String language:languages){
      String name="frame-"+language+"-lsp-1.0-SNAPSHOT.jar",assetName="frame-"+language+"-lsp.jar";
      if(!local&&adopt&&language.equals("csharp")){
       host.applyOfficialUpdate(approved);continue;
      }
      if(!local){continue;}
      Path staged=Files.copy(Path.of(System.getProperty("frame.live.update.next.dir","new"),assetName),dir.resolve("staged-"+language+".tmp"));
      String hash=ExtensionHost.digest(staged);
      assertThrows(java.io.IOException.class,()->host.applyOfficialUpdate(new OfficialExtensionUpdates.Staged(new OfficialExtensionUpdates.Update(name,oldHashes.get(name),new OfficialExtensionUpdates.Asset(assetName,"a".repeat(64),java.net.URI.create("https://example.invalid/local"))),staged)));
      assertEquals(oldHashes.get(name),ExtensionHost.digest(dir.resolve(name)));
      host.applyOfficialUpdate(new OfficialExtensionUpdates.Staged(new OfficialExtensionUpdates.Update(name,oldHashes.get(name),new OfficialExtensionUpdates.Asset(assetName,hash,java.net.URI.create("https://example.invalid/local"))),staged));
     }
     return null;
    });SwingUtilities.invokeAndWait(apply);apply.get();

   }
   if(!local){
    // Startup checks must not replace artifacts. The live fixture explicitly approves
    // the exact digest-bound plan, including older manifestless published adapters.
    for(String language:languages){
     String name="frame-"+language+"-lsp-1.0-SNAPSHOT.jar";
     if(!adopt||!language.equals("csharp"))assertEquals(oldHashes.get(name),ExtensionHost.digest(dir.resolve(name)));
    }
    var staged=OfficialExtensionUpdates.discover(dir);
    try{
     var apply=new FutureTask<Void>(()->{
      var field=Editor.class.getDeclaredField("extensions");field.setAccessible(true);var host=(ExtensionHost)field.get(editor);
      for(var item:staged){assertEquals(item.update().oldHash(),ExtensionHost.digest(dir.resolve(item.update().name())));host.applyOfficialUpdate(item);}
      return null;
     });SwingUtilities.invokeAndWait(apply);apply.get();
    }finally{for(var item:staged)Files.deleteIfExists(item.file());}
   }
   long until=System.nanoTime()+TimeUnit.MINUTES.toNanos(4);
   boolean done=false;
   while(System.nanoTime()<until){
    var check=new FutureTask<Boolean>(()->languages.stream().allMatch(id->!editor.extensionRunners(id).isEmpty()));
    SwingUtilities.invokeAndWait(check);
    if(check.get()){done=true;break;}Thread.sleep(500);
   }
   assertTrue(done,"Reviewed published update did not activate all three official project runners");
   var reloaded=ExtensionProfiles.open(dir);
   for(String language:languages){
    String name="frame-"+language+"-lsp-1.0-SNAPSHOT.jar";
    String hash=ExtensionHost.digest(dir.resolve(name));
    assertNotEquals(oldHashes.get(name),hash);
    var metadata=ExtensionMetadata.read(dir.resolve(name));
    assertNotNull(metadata);assertTrue(ExtensionMetadata.compare(metadata.version(),"1.1.0")>=0);
    assertEquals(hash,reloaded.enabled("Default").get(name));assertEquals(hash,reloaded.enabled("Second enabled").get(name));
    assertFalse(reloaded.enabled("Disabled").containsKey(name));
    var check=new FutureTask<Void>(()->{
      assertTrue(editor.extensionRunners(language).stream().anyMatch(r->r.modes().containsAll(EnumSet.allOf(ProjectRunner.Mode.class))));
      return null;
    });SwingUtilities.invokeAndWait(check);check.get();
    System.out.println("Verified actual reviewed extension update "+language+" "+hash);
   }
   assertEquals(customHash,ExtensionHost.digest(custom));assertEquals("preserved",Files.readString(data.resolve("custom-setting.txt")));
   assertEquals(4,Files.list(dir).filter(p->p.toString().endsWith(".jar")).count());
  }finally{SwingUtilities.invokeAndWait(editor::dispose);}
 }
}
