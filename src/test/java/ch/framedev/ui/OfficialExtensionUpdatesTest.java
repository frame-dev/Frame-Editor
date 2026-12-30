package ch.framedev.ui;
import ch.framedev.config.Yaml;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.net.URI;
import java.time.Instant;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class OfficialExtensionUpdatesTest {
 @Test void exactOfficialDigestAndOlderReleaseRequired(){
  String name="frame-python-lsp-1.0-SNAPSHOT.jar", old="a".repeat(64), next="b".repeat(64);
  var before=new OfficialExtensionUpdates.Release(Instant.parse("2025-01-01T00:00:00Z"),Map.of(name,new OfficialExtensionUpdates.Asset(name,old,URI.create("https://example.invalid/old"))));
  var latest=new OfficialExtensionUpdates.Release(Instant.parse("2025-02-01T00:00:00Z"),Map.of(name,new OfficialExtensionUpdates.Asset(name,next,URI.create("https://example.invalid/new"))));
  assertEquals(1,OfficialExtensionUpdates.plan(Map.of(name,old),latest,List.of(before)).size());
  assertTrue(OfficialExtensionUpdates.plan(Map.of(name,"c".repeat(64)),latest,List.of(before)).isEmpty());
  assertTrue(OfficialExtensionUpdates.plan(Map.of("custom.jar",old),latest,List.of(before)).isEmpty());
  assertTrue(OfficialExtensionUpdates.plan(Map.of(name,next),latest,List.of(before)).isEmpty());
  assertTrue(OfficialExtensionUpdates.plan(Map.of(name,old),latest,List.of(latest)).isEmpty());
 }
 @Test void profileTrustMigrationNeverEnablesDisabledOrChangedProfile(@TempDir Path dir)throws Exception{
  String name="frame-python-lsp-1.0-SNAPSHOT.jar",old="a".repeat(64),next="b".repeat(64),other="c".repeat(64);
  var profiles=ExtensionProfiles.open(dir);profiles.enable(name,old);
  profiles.create("copy",true);profiles.create("disabled",false);profiles.create("other",false);profiles.enable(name,other);
  var changed=profiles.replaceVerifiedDigest(name,old,next,null);
  assertEquals(Set.of("Default","copy"),changed);
  assertEquals(Map.of(name,next),profiles.enabled("Default"));assertEquals(Map.of(name,next),profiles.enabled("copy"));
  assertTrue(profiles.enabled("disabled").isEmpty());assertEquals(Map.of(name,other),profiles.enabled("other"));
  profiles.replaceVerifiedDigest(name,next,old,changed);
  assertEquals(Map.of(name,old),ExtensionProfiles.open(dir).enabled("Default"));
 }
 @Test void checksumMismatchNeverAcceptsStagedJar(@TempDir Path dir)throws Exception{
  Path file=Files.writeString(dir.resolve("update.tmp"),"not a jar");
  assertThrows(java.io.IOException.class,()->OfficialExtensionUpdates.verify(file,"a".repeat(64)));
 }
 @Test
 @org.junit.jupiter.api.condition.EnabledIfSystemProperty(named="frame.live.official.update.dir",matches=".+")
 void verifiesActualPublishedReleaseUpdate()throws Exception{
  Path dir=Path.of(System.getProperty("frame.live.official.update.dir"));
  var staged=OfficialExtensionUpdates.discover(dir);
  try{
   assertFalse(staged.isEmpty(),"Expected actual prior official JAR to have an update");
   for(var item:staged){
    OfficialExtensionUpdates.verify(item.file(),item.update().asset().hash());
    assertNotEquals(item.update().oldHash(),item.update().asset().hash());
    System.out.println("VERIFIED OFFICIAL UPDATE "+item.update().name());
   }
  }finally{for(var item:staged)Files.deleteIfExists(item.file());}
 }
}
