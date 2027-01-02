package ch.framedev.ui;

import ch.framedev.config.*;
import ch.framedev.editor.LanguageServers;
import org.eclipse.lsp4j.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import javax.swing.*;
import java.awt.GraphicsEnvironment;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

class OfficialLanguageAuditTest {
    @TempDir static Path home;
    @BeforeAll static void setup()throws Exception{
        System.setProperty("user.home",home.toString());assertTrue(Yaml.HOME.startsWith(home));Yaml.install();
        Path settings=Yaml.HOME.resolve("settings.yml");var cfg=Yaml.read(settings);cfg.data().put("autoUpdateExtensions",false);cfg.data().put("autoUpdateLanguageServers",false);cfg.data().put("languageServers",true);Files.writeString(settings,cfg.dump());
    }
    static <T>T edt(Callable<T> task)throws Exception{return ExtensionDependencyPlanTest.edt(task);}
    @Test void everyOfficialModuleAndLanguagePackHasAnExplicitAuditEntry()throws Exception{
        var ids=new TreeSet<String>();LanguagePacks.ALL.forEach(pack->ids.add(pack.id()));assertEquals(ids,LanguageSupportAudit.LANGUAGES.keySet());
        var modules=new TreeSet<String>();try(var dirs=Files.list(Path.of("extensions"))){for(Path dir:dirs.toList())if(Files.isRegularFile(dir.resolve("src/main/resources/META-INF/frame-editor/extension.properties")))modules.add(dir.getFileName().toString());}
        var covered=new TreeSet<String>(LanguageSupportAudit.NON_LSP_MODULES);LanguageSupportAudit.LANGUAGES.values().stream().map(LanguageSupportAudit.Entry::module).filter(m->!m.equals("core")).forEach(covered::add);
        assertEquals(modules,covered);assertEquals(20,covered.size());
        for(var pack:LanguagePacks.ALL){var audit=LanguageSupportAudit.LANGUAGES.get(pack.id());assertEquals(pack.core(),audit.module().equals("core"));}
        assertTrue(LanguageSupportAudit.provisioning("cpp",List.of(),List.of()).contains("catalog entry"));assertTrue(LanguageSupportAudit.provisioning("swift",List.of(),List.of()).contains("SDK"));
        assertTrue(LanguageSupportAudit.provisioning("python",List.of("pyright@1.1.414"),List.of()).contains("pyright@1.1.414"));
    }
    @Test void actualAllOfficialLanguageAdaptersActivateAndRegisterRealCapabilities(@TempDir Path root)throws Exception{
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        var compiler=new OfficialLanguageProvisioningTest();compiler.fixture=root;
        Path directory=Files.createDirectories(Yaml.HOME.resolve("extensions"));
        var modules=new TreeSet<String>();LanguageSupportAudit.LANGUAGES.values().stream().map(LanguageSupportAudit.Entry::module).filter(m->!m.equals("core")).forEach(modules::add);modules.add("python-formatting");
        var built=new LinkedHashMap<String,Path>();
        for(String module:modules){Path stage=compiler.compileOfficial(module);var manifest=ExtensionJarValidator.inspect(stage).metadata();String name=manifest.id()+".jar";Path installed=Files.copy(stage,directory.resolve(name));built.put(module,installed);}
        var editor=edt(()->new Editor(new String[0]));
        try{edt(()->{
            var host=OfficialLanguageProvisioningTest.host(editor);
            for(var file:built.values()){
                String name=file.getFileName().toString();host.enableReviewedExtension(name,ExtensionHost.digest(file),host.activeProfile());assertEquals("Enabled",host.extensionStatus(name),name);
            }
            var expected=new TreeSet<String>();LanguagePacks.ALL.stream().filter(p->!p.core()).forEach(pack->expected.add(pack.id()));assertEquals(expected,host.registeredLanguageIds());
            for(var pack:LanguagePacks.ALL){assertTrue(editor.languageExtensionEnabled(pack.id()),pack.id());assertEquals(pack.command(),editor.config.servers.get(pack.id()),pack.id());
                var report=LanguageSupportAudit.report(editor,pack.id(),new LanguageSupportAudit.Detection(false,"fixture",List.of()));
                assertTrue(report.contains("capabilities unknown"),pack.id());assertFalse(report.contains("Protocol: initialized"),pack.id());
                if(Set.of("c","cpp","csharp","python").contains(pack.id()))assertFalse(editor.extensionRunners(pack.id()).isEmpty(),pack.id());
                else assertTrue(editor.extensionRunners(pack.id()).isEmpty(),pack.id());
                assertEquals(Set.of("c","cpp","csharp").contains(pack.id())?1:0,editor.extensionTestRunners(pack.id()).size(),pack.id());
            }
            assertTrue(editor.formatters("python").stream().anyMatch(f->f.title().contains("Ruff")));
            host.createProfile("Empty audit",false);assertTrue(host.registeredLanguageIds().isEmpty());assertTrue(editor.extensionRunners("python").isEmpty());assertTrue(editor.formatters("python").isEmpty());
            host.selectProfile("Default");assertEquals(expected,host.registeredLanguageIds());return null;
        });}finally{edt(()->{editor.dispose();return null;});LanguageServers.awaitShutdowns();}
    }
    @Test void liveBundledProtocolReportsWhatWasActuallyAdvertisedAndObserved(@TempDir Path root)throws Exception{
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        String text="name=first\nname=second\n";Path source=Files.writeString(root.resolve("audit.properties"),text);
        var editor=edt(()->{var e=new Editor(new String[0]);e.folder(root);e.open(source);return e;});
        try{
            var tab=edt(()->editor.current());assertNotNull(tab.server);
            var symbols=tab.server.query(text,(service,id)->service.documentSymbol(new DocumentSymbolParams(id))).get(20,TimeUnit.SECONDS);assertNotNull(symbols);
            long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);while(!tab.server.diagnosticsObserved(text)&&System.nanoTime()<until)Thread.sleep(30);
            assertTrue(tab.server.diagnosticsObserved(text),"Real bundled duplicate-key diagnostic receipt required");
            String report=edt(()->LanguageSupportAudit.report(editor,"properties",LanguageSupportAudit.detect("properties",editor.config.servers.get("properties"))));
            assertTrue(report.contains("Protocol: initialized"),report);assertTrue(report.contains("Advertised operations: completion, document symbols")||report.contains("Advertised operations: document symbols, completion"),report);
            assertTrue(report.contains("notification observed for current document version"),report);assertTrue(report.contains("formatting"),report);
            assertFalse(tab.server.advertisedOperations().contains(LanguageServers.SemanticOperation.FORMATTING));
            var dialog=edt(()->{var d=ServerManager.createDialog(editor,"properties");assertNotNull(d);d.setAutoRequestFocus(false);d.setFocusableWindowState(false);d.addNotify();d.validate();return d;});
            try{
                var detail=edt(()->OfficialExtensionBrowserTest.find(dialog,JTextArea.class,"languageCapabilityReport"));assertNotNull(detail);
                long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);
                while(!edt(()->detail.getText().contains("Executable: found"))&&System.nanoTime()<deadline)Thread.sleep(50);
                assertTrue(edt(()->detail.getText().contains("Protocol: initialized")));assertTrue(edt(()->detail.getText().contains("Executable: found")));
                edt(()->{OfficialExtensionBrowserTest.find(dialog,JList.class,"languageServerList").setSelectedValue("rust",true);return null;});
                assertTrue(edt(()->detail.getText().contains("not enabled in this profile")));assertTrue(edt(()->detail.getText().contains("capabilities unknown")));
            }finally{edt(()->{dialog.dispose();return null;});}
        }finally{edt(()->{editor.dispose();return null;});LanguageServers.awaitShutdowns();}
    }
}
