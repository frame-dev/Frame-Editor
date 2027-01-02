package ch.framedev.ui;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.util.jar.*;
import java.net.URI;
import java.time.Instant;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
class ExtensionMetadataTest {
    private static Path jar(Path file,String properties)throws Exception{
        try(var out=new JarOutputStream(Files.newOutputStream(file))){
            if(properties!=null){out.putNextEntry(new JarEntry(ExtensionMetadata.RESOURCE));out.write(properties.getBytes(java.nio.charset.StandardCharsets.UTF_8));out.closeEntry();}
        }return file;
    }
    private static String props(String id,String version){
        return "id="+id+"\nversion="+version+"\nauthor=Frame Dev\nminFrameVersion=1.0.2\nmaxFrameVersion=2.0.0\nminApiVersion=1\nmaxApiVersion=2\n";
    }
    @Test void manifestPrerequisitesAreDeclarativeAndFailClosed(@TempDir Path dir)throws Exception {
        var metadata=ExtensionMetadata.read(jar(dir.resolve("prerequisite.jar"),props("sample","1.1.0")+
                "platforms=windows,linux\narchitectures=x86_64\nminJavaVersion=25\nrequiresCapabilities=settings.versioned-private:1\ndeclaresCapabilities=sample.format\n"));
        assertEquals(Set.of("sample.format"),metadata.declaredCapabilities());
        assertTrue(metadata.prerequisiteFailure("windows","x86_64",25,ExtensionHostCapabilities.CURRENT).isEmpty());
        assertTrue(metadata.prerequisiteFailure("macos","x86_64",25,ExtensionHostCapabilities.CURRENT).isPresent());
        assertTrue(metadata.prerequisiteFailure("linux","aarch64",25,ExtensionHostCapabilities.CURRENT).isPresent());
        assertTrue(metadata.prerequisiteFailure("linux","x86_64",24,ExtensionHostCapabilities.CURRENT).isPresent());
        assertTrue(metadata.prerequisiteFailure("linux","x86_64",25,ch.framedev.extensions.ExtensionCapabilities.unknown()).isPresent());
        assertThrows(java.io.IOException.class,()->ExtensionMetadata.requireCompatible(jar(dir.resolve("future.jar"),props("sample","1.1.0")+"minJavaVersion=999\n")));
        assertThrows(java.io.IOException.class,()->ExtensionMetadata.read(jar(dir.resolve("invalid-platform.jar"),props("sample","1.1.0")+"platforms=windows,unknown\n")));
    }
    @Test void compatibilityBoundsAndLegacy(@TempDir Path dir)throws Exception{
        var metadata=ExtensionMetadata.read(jar(dir.resolve("new.jar"),props("sample","1.1.0")));
        assertTrue(metadata.compatible("1.0.2",1));assertFalse(metadata.compatible("1.0.1",1));assertFalse(metadata.compatible("2.0.0",1));assertFalse(metadata.compatible("1.0.2",2));
        assertNull(ExtensionMetadata.read(jar(dir.resolve("legacy.jar"),null)));
        assertThrows(java.io.IOException.class,()->ExtensionMetadata.read(jar(dir.resolve("invalid.jar"),props("sample","1.1.0").replace("maxApiVersion=2","maxApiVersion=1"))));
    }
    @Test void verifiedUpdateMetadataRejectsOtherIdentityAndIncompatibleVersion(@TempDir Path dir)throws Exception{
        Path previous=jar(dir.resolve("frame-python-lsp-1.0-SNAPSHOT.jar"),null);
        var asset=new OfficialExtensionUpdates.Asset("frame-python-lsp.jar","b".repeat(64),URI.create("https://example.invalid/b"));
        Path wrong=jar(dir.resolve("wrong.jar"),props("frame-php-lsp","1.1.0"));
        Path future=jar(dir.resolve("future.jar"),props("frame-python-lsp","1.1.0").replace("minFrameVersion=1.0.2","minFrameVersion=1.9.0"));
        assertFalse(OfficialExtensionUpdates.compatibleUpdate(previous,wrong,asset));
        assertFalse(OfficialExtensionUpdates.compatibleUpdate(previous,future,asset));
        assertThrows(java.io.IOException.class,()->ExtensionMetadata.requireCompatible(future));
        Path good=jar(dir.resolve("good.jar"),props("frame-python-lsp","1.1.0").replace("minFrameVersion=1.0.2","minFrameVersion=0.0.0"));
        assertTrue(OfficialExtensionUpdates.compatibleUpdate(previous,good,asset));
    }
    @Test void indexMatchesOfficialAssetAndFiltersCompatibility()throws Exception{
        String asset="frame-python-lsp.jar",hash="a".repeat(64);
        var release=new OfficialExtensionUpdates.Release(Instant.EPOCH,Map.of(asset,new OfficialExtensionUpdates.Asset(asset,hash,URI.create("https://example.invalid/release"))));
        String body="""
                {"schema":1,"extensions":[{"id":"frame-python-lsp","version":"1.2.0","author":"Frame Dev","minFrameVersion":"1.0.2","maxFrameVersion":"2.0.0","minApiVersion":1,"maxApiVersion":2,"asset":"frame-python-lsp.jar","sha256":"HASH"}]}
                """.replace("HASH",hash);
        var indexed=assertDoesNotThrow(()->OfficialExtensionUpdates.parseIndex(com.google.gson.JsonParser.parseString(body).getAsJsonObject(),release)).get("frame-python-lsp");
        assertTrue(OfficialExtensionUpdates.newerCompatible(indexed,null,"1.0.2"));
        var enriched=com.google.gson.JsonParser.parseString(body).getAsJsonObject();var manifest=enriched.getAsJsonArray("extensions").get(0).getAsJsonObject();
        manifest.addProperty("category","languages");manifest.addProperty("description","Python language server");manifest.addProperty("dependencies","frame-python-formatting:1.0.0:2.0.0");manifest.addProperty("optionalDependencies","frame-codex:1.0.0:2.0.0");
        var rich=OfficialExtensionUpdates.parseIndex(enriched,release).get("frame-python-lsp").metadata();
        assertEquals("languages",rich.category());assertEquals("Python language server",rich.description());assertEquals(2,rich.dependencies().size());assertTrue(rich.dependencies().getFirst().accepts("1.5.0"));assertFalse(rich.dependencies().getLast().accepts("2.0.0"));assertTrue(rich.dependencies().getLast().optional());
        manifest.addProperty("dependencies","frame-python-lsp:1.0.0:2.0.0");assertThrows(java.io.IOException.class,()->OfficialExtensionUpdates.parseIndex(enriched,release));
        var constrained=com.google.gson.JsonParser.parseString(body).getAsJsonObject();
        constrained.getAsJsonArray("extensions").get(0).getAsJsonObject().addProperty("minJavaVersion","999");
        assertFalse(OfficialExtensionUpdates.newerCompatible(OfficialExtensionUpdates.parseIndex(constrained,release).get("frame-python-lsp"),null,"1.0.2"));
        assertFalse(OfficialExtensionUpdates.newerCompatible(indexed,null,"2.0.0"));
        assertFalse(OfficialExtensionUpdates.newerCompatible(indexed,indexed.metadata(),"1.0.2"));
        assertThrows(java.io.IOException.class,()->OfficialExtensionUpdates.parseIndex(com.google.gson.JsonParser.parseString(body.replace(hash,"b".repeat(64))).getAsJsonObject(),release));
    }
    @Test void stableAssetMigrationAndCustomIdentity(){
        String old="frame-python-lsp-1.0-SNAPSHOT.jar",next="frame-python-lsp.jar",hash="a".repeat(64),update="b".repeat(64);
        var first=new OfficialExtensionUpdates.Release(Instant.EPOCH,Map.of(old,new OfficialExtensionUpdates.Asset(old,hash,URI.create("https://example.invalid/a"))));
        var later=new OfficialExtensionUpdates.Release(Instant.EPOCH.plusSeconds(1),Map.of(next,new OfficialExtensionUpdates.Asset(next,update,URI.create("https://example.invalid/b"))));
        var plan=OfficialExtensionUpdates.plan(Map.of(old,hash,"custom.jar",hash),later,List.of(first));
        assertEquals(1,plan.size());assertEquals(old,plan.getFirst().name());assertEquals(next,plan.getFirst().asset().name());
        assertTrue(OfficialExtensionUpdates.plan(Map.of(old,"c".repeat(64)),later,List.of(first)).isEmpty());
        assertTrue(OfficialExtensionUpdates.plan(Map.of(),later,List.of(first)).isEmpty());
    }
}
