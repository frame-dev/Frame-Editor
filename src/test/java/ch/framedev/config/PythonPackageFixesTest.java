package ch.framedev.config;

import org.eclipse.lsp4j.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.zip.*;
import static org.junit.jupiter.api.Assertions.*;

class PythonPackageFixesTest {
    private static Diagnostic missing(String module) {
        var d=new Diagnostic();
        d.setCode("reportMissingImports");
        d.setMessage("Import \""+module+"\" could not be resolved");
        return d;
    }
    @Test void offersOnlyUnambiguousPinsAndExplicitManifest(@TempDir Path root) throws Exception {
        Files.writeString(root.resolve("requirements.txt"),"# keep\nFlask==3.1.2\nflask-cors==6.0.1\nflask-limiter==4.0.0\nfoo==1\nfoo==2\n");
        var fixes=PythonPackageFixes.fixes(root,List.of(missing("flask_cors"),missing("flask"),missing("foo"),missing("unrelated")));
        assertEquals(List.of("Install flask-cors==6.0.1","Install Flask==3.1.2","Install project requirements.txt","Choose distribution to install..."),fixes.stream().map(PythonPackageFixes.Fix::title).toList());
        assertThrows(java.io.IOException.class,()->PythonPackageFixes.distribution(fixes.getLast(),"--index-url malicious"));
        var unrelated=new Diagnostic(); unrelated.setMessage("Import \"flask\" could not be resolved");unrelated.setCode("reportUndefinedVariable");
        assertTrue(PythonPackageFixes.fixes(root,List.of(unrelated)).isEmpty());
    }
    @Test void installsActualLocalWheelIntoExactVirtualEnvironment(@TempDir Path root) throws Exception {
        Path base;
        try {base=Runners.executable("python");} catch(Exception missing) {
            try {base=Runners.executable("python3");} catch(Exception unavailable) {Assumptions.assumeTrue(false,"Python unavailable");return;}
        }
        Path interpreter=ManagedPython.createEnvironment(root,".venv",base);
        Path wheel=root.resolve("frame_fixture-1.0-py3-none-any.whl");
        try(var zip=new ZipOutputStream(Files.newOutputStream(wheel))) {
            for(var item:Map.of("frame_fixture/__init__.py","answer = 42\n",
                "frame_fixture-1.0.dist-info/METADATA","Metadata-Version: 2.1\nName: frame-fixture\nVersion: 1.0\n",
                "frame_fixture-1.0.dist-info/WHEEL","Wheel-Version: 1.0\nGenerator: frame-test\nRoot-Is-Purelib: true\nTag: py3-none-any\n",
                "frame_fixture-1.0.dist-info/RECORD","").entrySet()) {
                zip.putNextEntry(new ZipEntry(item.getKey()));zip.write(item.getValue().getBytes(java.nio.charset.StandardCharsets.UTF_8));zip.closeEntry();
            }
        }
        String requirements="# existing comment\n--no-index\n--find-links .\nframe-fixture==1.0\n";
        Path manifest=Files.writeString(root.resolve("requirements.txt"),requirements);
        var selected=PythonInterpreters.validate(root,interpreter,"test");
        assertTrue(selected.usable(),selected.problem());
        var fix=PythonPackageFixes.requirements(root);
        PythonPackageFixes.install(selected,fix);
        assertEquals(requirements,Files.readString(manifest));
        var process=new ProcessBuilder(interpreter.toString(),"-I","-c","import frame_fixture; print(frame_fixture.answer)").redirectErrorStream(true).start();
        assertTrue(process.waitFor(15,TimeUnit.SECONDS));
        assertEquals(0,process.exitValue());
        assertEquals("42",new String(process.getInputStream().readAllBytes()).strip());
        Files.writeString(manifest,requirements+"# changed\n");
        assertThrows(java.io.IOException.class,()->PythonPackageFixes.install(selected,fix));
        // An explicitly chosen distribution which is already installed must still be recorded
        // without needing network. Exercise both the new-file and append paths.
        Files.delete(manifest);
        var noManifest=PythonPackageFixes.fixes(root,List.of(missing("frame_fixture"))).getFirst();
        var choose=PythonPackageFixes.distribution(noManifest,"frame-fixture==1.0");
        PythonPackageFixes.install(selected,choose);
        assertEquals("frame-fixture==1.0\n",Files.readString(manifest));
        String oldManifest="# preserved comment\n";
        Files.writeString(manifest,oldManifest);
        var append=PythonPackageFixes.distribution(PythonPackageFixes.fixes(root,List.of(missing("frame_fixture"))).getLast(),"frame-fixture==1.0");
        PythonPackageFixes.install(selected,append);
        assertEquals(oldManifest+"frame-fixture==1.0\n",Files.readString(manifest));
        System.out.println("Python requirements actual wheel installation, isolated import, creation and append verified");
    }
}
