package ch.framedev.ui;

import ch.framedev.config.*;
import ch.framedev.editor.LanguageServers;
import org.eclipse.lsp4j.DocumentSymbolParams;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.*;
import org.junit.jupiter.api.io.TempDir;
import java.awt.GraphicsEnvironment;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

/** Optional targeted real protocol receipts. No normal user profile/project is opened. */
class OfficialLanguageRuntimeAuditTest {
    @TempDir static Path home;
    @BeforeAll static void setup()throws Exception{
        System.setProperty("user.home",home.toString());assertTrue(Yaml.HOME.startsWith(home));Yaml.install();
        Path settings=Yaml.HOME.resolve("settings.yml");var cfg=Yaml.read(settings);cfg.data().put("autoUpdateExtensions",false);cfg.data().put("autoUpdateLanguageServers",false);cfg.data().put("languageServers",true);Files.writeString(settings,cfg.dump());
    }
    static <T>T edt(Callable<T> action)throws Exception{return ExtensionDependencyPlanTest.edt(action);}
    @Test @EnabledIfEnvironmentVariable(named="FRAME_AUDIT_NPM_PREFIX",matches=".+")
    void realFrameClientCapabilitiesAcrossPinnedNpmLanguages(@TempDir Path project)throws Exception{
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        Path prefix=Path.of(System.getenv("FRAME_AUDIT_NPM_PREFIX")).toAbsolutePath().normalize();
        assertTrue(Files.isDirectory(prefix.resolve("node_modules/.bin")));
        var ids=List.of("yaml","json","python","javascript","typescript","html","css","php","shellscript");
        var filenames=List.of("audit.yml","audit.json","audit.py","audit.js","audit.ts","audit.html","audit.css","audit.php","audit.sh");
        var sources=List.of("value: 1\n","{\"value\":1}\n","value = 'example'\n","const value = 'example';\n","const value: string = 'example';\n","<html><body>example</body></html>\n","body { color: red; }\n","<?php echo 'example';\n","echo example\n");
        Path dir=Files.createDirectories(Yaml.HOME.resolve("extensions"));var compiler=new OfficialLanguageProvisioningTest();compiler.fixture=Files.createDirectory(project.resolve("build-fixtures"));var installed=new ArrayList<Path>();
        for(String mod:List.of("python","javascript-typescript","html-css","php","shell")){
            Path stage=compiler.compileOfficial(mod);var metadata=ExtensionMetadata.read(stage);installed.add(Files.copy(stage,dir.resolve(metadata.id()+".jar")));
        }
        Path config=Yaml.HOME.resolve("servers.yml");var yaml=Yaml.read(config);
        for(String id:ids){
            var cmd=new ArrayList<>(LanguagePacks.forLanguage(id).orElseThrow().command());String name=cmd.getFirst()+(java.io.File.separatorChar=='\\'?".cmd":"");
            Path server=prefix.resolve("node_modules/.bin").resolve(name);assertTrue(Files.isRegularFile(server),id+" pinned executable missing");
            cmd.set(0,server.toString());yaml.data().put(id,cmd);
        }
        Files.writeString(config,yaml.dump());
        var editor=edt(()->{var e=new Editor(new String[0]);var host=OfficialLanguageProvisioningTest.host(e);for(Path jar:installed)host.enableReviewedExtension(jar.getFileName().toString(),ExtensionHost.digest(jar),host.activeProfile());e.folder(project);return e;});
        try{
            for(int i=0;i<ids.size();i++){
                String id=ids.get(i),text=sources.get(i);Path file=Files.writeString(project.resolve(filenames.get(i)),text);
                var tab=edt(()->{editor.open(file);return editor.current();});assertNotNull(tab.server,id+" server not attached");
                // A read-only query waits for the real initialize/document synchronization, rather than assuming a found executable is ready.
                tab.server.query(text,(service,doc)->CompletableFuture.completedFuture(Boolean.TRUE)).get(30,TimeUnit.SECONDS);
                assertTrue(tab.server.connectionGeneration()>0,id+" initialize did not complete: "+tab.server.progress());
                assertFalse(tab.server.advertisedOperations().isEmpty(),id+" no tracked capabilities advertised");
                if(tab.server.supports(LanguageServers.SemanticOperation.DOCUMENT_SYMBOLS))tab.server.query(text,(service,doc)->service.documentSymbol(new DocumentSymbolParams(doc))).get(20,TimeUnit.SECONDS);
                String report=edt(()->LanguageSupportAudit.report(editor,id,LanguageSupportAudit.detect(id,editor.config.servers.get(id))));
                assertTrue(report.contains("Protocol: initialized"),report);assertTrue(report.contains("Executable: found"),report);
                if(tab.server.additionalAdvertisedCapabilities().contains("pull diagnostics"))assertTrue(report.contains("not a pull-diagnostic feature claim"),report);System.out.println("REAL FRAME LSP AUDIT "+id+" "+new TreeSet<>(tab.server.advertisedOperations())+" additional "+new TreeSet<>(tab.server.additionalAdvertisedCapabilities()));
            }
        }finally{edt(()->{editor.dispose();return null;});LanguageServers.awaitShutdowns();}
    }
    @Test @EnabledIfSystemProperty(named="frame.audit.rust.fallback",matches="true")
    void realManagedRustFallbackWhenInstalledProxyHasNoComponent(@TempDir Path project)throws Exception{
        boolean external;try{Runners.executable("rust-analyzer");external=true;}catch(IOException missing){external=false;}
        Assumptions.assumeFalse(external,"Usable external Rust analyzer exists; managed fallback not needed");
        var declared=List.of("rust-analyzer");
        assertTrue(ManagedLanguageServers.update("rust",declared,List.of(),List.of()));
        var command=ManagedLanguageServers.command("rust",declared);assertNotEquals(declared,command);
        Path managed=Path.of(command.getFirst());assertTrue(managed.toRealPath().startsWith(ManagedToolDownloads.toolsRoot().toRealPath()));
        Files.writeString(project.resolve("Cargo.toml"),"[package]\nname=\"audit_fixture\"\nversion=\"0.1.0\"\nedition=\"2021\"\n");
        Path file=Files.writeString(Files.createDirectory(project.resolve("src")).resolve("main.rs"),"fn main() {}\n");String text=Files.readString(file);
        try(var host=new LanguageServers();var doc=host.connect(file,project,"rust",Map.of("rust",command))){
            assertNotNull(doc);doc.query(text,(service,id)->CompletableFuture.completedFuture(Boolean.TRUE)).get(35,TimeUnit.SECONDS);
            assertTrue(doc.connectionGeneration()>0);assertTrue(doc.supports(LanguageServers.SemanticOperation.COMPLETION));System.out.println("REAL MANAGED RUST FALLBACK "+new TreeSet<>(doc.advertisedOperations()));
        }finally{LanguageServers.awaitShutdowns();}
    }
}
