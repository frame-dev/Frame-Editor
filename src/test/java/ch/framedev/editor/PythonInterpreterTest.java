package ch.framedev.editor;

import ch.framedev.config.*;
import org.eclipse.lsp4j.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.jupiter.api.Assertions.*;

class PythonInterpreterTest {
    @TempDir static Path home;
    @BeforeAll static void home() throws Exception {
        String old=System.getProperty("user.home");
        try {System.setProperty("user.home",home.toString());Yaml.install();}
        finally {System.setProperty("user.home",old);}
    }
    private static String run(Path executable, String... arguments) throws Exception {
        var command=new ArrayList<String>(); command.add(executable.toString()); command.addAll(List.of(arguments));
        Process p=new ProcessBuilder(command).redirectErrorStream(true).start();
        var output=new FutureTask<String>(() -> new String(p.getInputStream().readAllBytes(),java.nio.charset.StandardCharsets.UTF_8));
        Thread.startVirtualThread(output);
        if(!p.waitFor(30,TimeUnit.SECONDS)){p.destroyForcibly();fail("Python process timed out");}
        String result=output.get(3,TimeUnit.SECONDS).strip();
        assertEquals(0,p.exitValue(),result); return result;
    }

    @Test void brokenLocalEnvironmentIsNotSilentlyReplaced(@TempDir Path root) throws Exception {
        Files.createDirectory(root.resolve(".venv"));
        var result=PythonInterpreters.resolve(root,null);
        assertFalse(result.usable()); assertEquals(".venv",result.source());
        assertTrue(result.problem().contains("Recreate"));
        assertEquals(PythonInterpreters.environmentExecutable(root.resolve(".venv")),result.executable());
        PythonInterpreters.select(root,root.resolve("missing-custom-python"));
        assertEquals("Selected",PythonInterpreters.resolve(root,null).source());
        PythonInterpreters.select(root,null);
        assertEquals(".venv",PythonInterpreters.resolve(root,null).source());
    }

    @Test void pyrightResolvesOnlyVirtualenvInstalledPackage(@TempDir Path root) throws Exception {
        Path base;
        try {base=Runners.executable("python");} catch(Exception noPython){
            try {base=Runners.executable("python3");} catch(Exception missing){Assumptions.assumeTrue(false,"Python unavailable");return;}
        }
        Path pyright;
        try {pyright=Runners.executable("pyright-langserver");}
        catch(Exception missing){
            Path configured=Path.of(System.getProperty("user.home"),".framedev","tools","node_modules",".bin",
                    java.io.File.separatorChar=='\\'?"pyright-langserver.cmd":"pyright-langserver");
            if(Files.isRegularFile(configured))pyright=configured;
            else {if("true".equalsIgnoreCase(System.getenv("FRAME_REQUIRE_LSP_TESTS")))fail("Pyright unavailable");Assumptions.assumeTrue(false,"Pyright unavailable");return;}
        }
        Path venv=root.resolve(".venv");
        run(base,"-m","venv","--without-pip",venv.toString());
        Path interpreter=PythonInterpreters.environmentExecutable(venv);
        var selection=PythonInterpreters.resolve(root,null);
        assertTrue(selection.usable(),selection.problem());assertEquals(interpreter,selection.executable());
        Path site=Path.of(run(interpreter,"-c","import sysconfig; print(sysconfig.get_path('purelib'))"));
        Path module=Files.createDirectories(site.resolve("frame_only_virtual_package"));
        Files.writeString(module.resolve("__init__.py"),"def frame_unique_virtual_method() -> str:\n    return 'works'\n");
        Files.writeString(module.resolve("py.typed"),"");
        assertEquals("works",run(selection.executable(),"-c","import frame_only_virtual_package as p; print(p.frame_unique_virtual_method())"));
        PythonInterpreters.select(root,interpreter);
        assertEquals("Selected",PythonInterpreters.resolve(root,null).source());
        String text="import frame_only_virtual_package as package\nimport frame_missing_virtual_sentinel\npackage.frame_unique_virtual_m";
        Path file=Files.writeString(root.resolve("main.py"),text);
        var diagnostic=new AtomicReference<List<Diagnostic>>(List.of());
        try(var servers=new LanguageServers();var doc=servers.connect(file,root,"python",Map.of("python",List.of(pyright.toString(),"--stdio")))) {
            doc.listen(diagnostic::set);
            boolean completed=false;
            for(int i=0;i<12&&!completed;i++){
                var response=doc.query(text,(service,id)->service.completion(new CompletionParams(id,new Position(2,"package.frame_unique_virtual_m".length())))).get(45,TimeUnit.SECONDS);
                var items=response==null?List.<CompletionItem>of():response.isLeft()?response.getLeft():response.getRight().getItems();
                completed=items.stream().anyMatch(item->item.getLabel().contains("frame_unique_virtual_method"));
                if(!completed)Thread.sleep(700);
            }
            assertTrue(completed,"Completion must come from virtualenv-installed module");
            long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(15);
            while(System.nanoTime()<end && diagnostic.get().stream().noneMatch(d->d.getMessage().contains("frame_missing_virtual_sentinel")))Thread.sleep(100);
            assertTrue(diagnostic.get().stream().anyMatch(d->d.getMessage().contains("frame_missing_virtual_sentinel")),diagnostic.get().toString());
            assertFalse(diagnostic.get().stream().anyMatch(d->d.getMessage().contains("Import") && d.getMessage().contains("frame_only_virtual_package")),diagnostic.get().toString());
            System.out.println("PYTHON VENV IMPORT AND REAL PYRIGHT COMPLETION VERIFIED");
        }
    }
}
