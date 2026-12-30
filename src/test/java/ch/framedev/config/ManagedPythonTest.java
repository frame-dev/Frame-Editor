package ch.framedev.config;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

class ManagedPythonTest {
    @TempDir static Path home;
    @BeforeAll static void configure() throws Exception {
        String old=System.getProperty("user.home");
        try { System.setProperty("user.home",home.toString());Yaml.install(); }
        finally {System.setProperty("user.home",old);}
    }
    @Test void catalogSupportsSixPlatformsWithPinnedHashes() {
        assertEquals(6,ManagedPython.ARTIFACTS.size());
        assertEquals(6,ManagedPython.ARTIFACTS.stream().map(a->a.os()+"/"+a.arch()).distinct().count());
        for(var artifact:ManagedPython.ARTIFACTS) {
            assertTrue(artifact.url().contains("/astral-sh/python-build-standalone/releases/download/"+ManagedPython.RELEASE+"/"));
            assertTrue(artifact.sha256().matches("[0-9a-f]{64}"));
            assertTrue(artifact.executable().startsWith("python/"));
        }
    }
    @Test void existingEnvironmentIsNeverOverwritten(@TempDir Path project) throws Exception {
        Path existing=Files.createDirectory(project.resolve(".venv"));
        Files.writeString(existing.resolve("keep.txt"),"existing packages");
        assertThrows(java.io.IOException.class,()->ManagedPython.createEnvironment(project,".venv",Path.of("unused")));
        assertThrows(java.io.IOException.class,()->ManagedPython.createEnvironment(project,"../escape",Path.of("unused")));
        assertEquals("existing packages",Files.readString(existing.resolve("keep.txt")));
    }
    @Test void portableDownloadCreatesAndRunsRealVirtualEnvironment(@TempDir Path project) throws Exception {
        Assumptions.assumeTrue("true".equalsIgnoreCase(System.getenv("FRAME_TEST_MANAGED_PYTHON")),
                "Explicit portable runtime download integration test");
        Path base=ManagedPython.install();
        assertTrue(base.startsWith(ManagedToolDownloads.toolsRoot()));
        assertEquals(base,ManagedPython.install());
        assertEquals(base,ManagedPython.available());
        Path existing=Files.createDirectory(project.resolve(".venv"));
        Files.writeString(existing.resolve("keep.txt"),"existing environment");
        Path python=ManagedPython.createEnvironment(project,".venv-frame",base);
        assertEquals("existing environment",Files.readString(existing.resolve("keep.txt")));
        assertTrue(python.toRealPath().startsWith(project.resolve(".venv-frame").toRealPath()), "Interpreter must remain in the created project-local environment");
        PythonInterpreters.select(project,python);
        var selected=PythonInterpreters.resolve(project,null);
        assertTrue(selected.usable(),selected.problem());
        assertEquals(python,selected.executable());
        Process process=new ProcessBuilder(selected.executable().toString(),"-I","-c","import sys, pip; print(sys.version.split()[0])")
                .redirectErrorStream(true).start();
        assertTrue(process.waitFor(15,TimeUnit.SECONDS));
        String output=new String(process.getInputStream().readAllBytes()).strip();
        assertEquals(0,process.exitValue(),output);
        assertEquals(ManagedPython.VERSION,output);
        System.out.println("MANAGED PYTHON "+output+" DOWNLOAD HASH / PROJECT VENV / IMPORT VERIFIED");
        // A package present exclusively in this newly managed virtual environment
        // must be available both to Python Run and to the real Pyright server.
        Process location = new ProcessBuilder(python.toString(), "-c", "import sysconfig; print(sysconfig.get_path('purelib'))")
                .redirectErrorStream(true).start();
        assertTrue(location.waitFor(15,TimeUnit.SECONDS));
        String site = new String(location.getInputStream().readAllBytes()).strip();
        assertEquals(0,location.exitValue(),site);
        Path module = Files.createDirectories(Path.of(site).resolve("frame_managed_venv_demo"));
        Files.writeString(module.resolve("__init__.py"),"def frame_managed_unique_method() -> str:\n    return 'ok'\n");
        Files.writeString(module.resolve("py.typed"),"");
        Process run = new ProcessBuilder(python.toString(), "-c", "import frame_managed_venv_demo as x; print(x.frame_managed_unique_method())")
                .redirectErrorStream(true).start();
        assertTrue(run.waitFor(15,TimeUnit.SECONDS));
        assertEquals("ok",new String(run.getInputStream().readAllBytes()).strip());
        assertEquals(0,run.exitValue());
        Path pyright=null;
        try { pyright=Runners.executable("pyright-langserver"); }
        catch(Exception missing) {
            Path existingServer=Path.of(System.getProperty("user.home"),".framedev","tools","node_modules",".bin",
                    java.io.File.separatorChar=='\\'?"pyright-langserver.cmd":"pyright-langserver");
            if(Files.isRegularFile(existingServer)) pyright=existingServer;
        }
        if(pyright==null) {
            if("true".equalsIgnoreCase(System.getenv("FRAME_REQUIRE_LSP_TESTS"))) fail("Pyright unavailable");
            System.out.println("Managed Python verified, Pyright executable unavailable for optional integration");
            return;
        }
        String text="import frame_managed_venv_demo as package\npackage.frame_managed_unique_m";
        Path source=Files.writeString(project.resolve("test_managed.py"),text);
        try(var servers=new ch.framedev.editor.LanguageServers();
            var doc=servers.connect(source,project,"python",Map.of("python",List.of(pyright.toString(),"--stdio")))) {
            boolean completed=false;
            for(int i=0;i<12&&!completed;i++) {
                var response=doc.query(text,(service,id)->service.completion(new org.eclipse.lsp4j.CompletionParams(id,
                    new org.eclipse.lsp4j.Position(1,"package.frame_managed_unique_m".length())))).get(45,TimeUnit.SECONDS);
                var items=response==null?List.<org.eclipse.lsp4j.CompletionItem>of():response.isLeft()?response.getLeft():response.getRight().getItems();
                completed=items.stream().anyMatch(item->item.getLabel().contains("frame_managed_unique_method"));
                if(!completed)Thread.sleep(700);
            }
            assertTrue(completed,"Pyright completion must use the newly selected managed interpreter/venv");
        }
        System.out.println("MANAGED PYTHON VENV REAL PYRIGHT COMPLETION VERIFIED");
    }
}
