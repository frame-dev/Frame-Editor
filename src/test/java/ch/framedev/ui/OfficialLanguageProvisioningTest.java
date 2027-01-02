package ch.framedev.ui;

import ch.framedev.config.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import javax.swing.*;
import javax.tools.ToolProvider;
import java.awt.GraphicsEnvironment;
import java.io.*;
import java.net.URI;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.jar.*;
import static org.junit.jupiter.api.Assertions.*;

class OfficialLanguageProvisioningTest {
    static final boolean WINDOWS=File.separatorChar=='\\';
    @TempDir Path fixture;

    static <T>T edt(Callable<T> task)throws Exception{
        var callback=new FutureTask<>(task);SwingUtilities.invokeAndWait(callback);return callback.get();
    }
    static void waitFor(Callable<Boolean> condition)throws Exception{
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(20);
        while(!condition.call()){
            if(System.nanoTime()>deadline)throw new AssertionError("Expected background provisioning did not finish");
            Thread.sleep(50);
        }
    }
    static Path managed(String id){return Yaml.HOME.resolveSibling("tools").resolve("managed-lsp").resolve(id);}
    static int installs(String id)throws IOException{
        Path log=managed(id).resolve("fixture-installs.txt");
        return Files.exists(log)?Files.readAllLines(log).size():0;
    }
    static boolean ready(String id){
        return Files.isRegularFile(managed(id).resolve("active"));
    }
    static ExtensionHost host(Editor e)throws Exception {
        var f=Editor.class.getDeclaredField("extensions");f.setAccessible(true);return (ExtensionHost)f.get(e);
    }
    Path compileOfficial(String module)throws Exception{
        Path extension=Path.of("extensions",module).toAbsolutePath().normalize();
        Path classes=Files.createDirectory(fixture.resolve(module+"-classes"));
        var args=new ArrayList<>(List.of("--release","25","-cp",System.getProperty("java.class.path"),"-d",classes.toString()));
        try(var files=Files.walk(extension.resolve("src/main/java"))){
            files.filter(p->p.toString().endsWith(".java")).map(Path::toString).forEach(args::add);
        }
        assertEquals(0,ToolProvider.getSystemJavaCompiler().run(null,null,null,args.toArray(String[]::new)));
        Path jar=fixture.resolve(module+".stage");
        try(var out=new JarOutputStream(Files.newOutputStream(jar))){
            for(Path dir:List.of(classes,extension.resolve("src/main/resources"))){
                try(var files=Files.walk(dir)){
                    for(Path file:files.filter(Files::isRegularFile).toList()){
                        var name=dir.relativize(file).toString().replace('\\','/');
                        out.putNextEntry(new JarEntry(name));Files.copy(file,out);out.closeEntry();
                    }
                }
            }
        }
        return jar;
    }
    static OfficialExtensionUpdates.Indexed index(Path staged,String name)throws Exception{
        return new OfficialExtensionUpdates.Indexed(ExtensionMetadata.read(staged),
                new OfficialExtensionUpdates.Asset(name,ExtensionHost.digest(staged),URI.create("https://example.invalid/fixture")));
    }

    /** The fake package manager requires an empty tool search path, even on a CI
     * runner with real preinstalled language servers. Only this isolated fork's
     * resolver cache is changed; restore it on exit. Production policy is unchanged. */
    private static final class FixturePath implements AutoCloseable {
        private final java.lang.reflect.Field path, checked;
        private final Object previousPath, previousChecked;
        FixturePath()throws Exception{
            path=Platform.class.getDeclaredField("currentPath");path.setAccessible(true);
            checked=Platform.class.getDeclaredField("pathChecked");checked.setAccessible(true);
            previousPath=path.get(null);previousChecked=checked.get(null);
        }
        void use(Path bin)throws Exception{
            path.set(null,bin.toAbsolutePath().toString());
            checked.setLong(null,System.nanoTime()+TimeUnit.HOURS.toNanos(1));
        }
        public void close()throws Exception{path.set(null,previousPath);checked.set(null,previousChecked);}
    }

    @Test void explicitInstallAndEnableQueuesEveryManagedWebServerWithoutOpeningFiles()throws Exception{
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        Path expected=Path.of(System.getProperty("frame.test.home")).toAbsolutePath().normalize();
        assertEquals(expected,Path.of(System.getProperty("user.home")).toAbsolutePath().normalize());
        // The JVM starts with the project-owned isolated home; choose an even
        // more specific disposable fixture before Yaml is initialized.
        Path isolated=Files.createDirectory(fixture.resolve("profile"));
        System.setProperty("user.home",isolated.toString());
        assertEquals(isolated.resolve(".framedev/editor"),Yaml.HOME.toAbsolutePath().normalize());
        Yaml.install();
        Path settings=Yaml.HOME.resolve("settings.yml");
        var cfg=Yaml.read(settings);cfg.data().put("autoUpdateExtensions",false);
        cfg.data().put("autoUpdateLanguageServers",false);cfg.data().put("languageServers",true);
        cfg.data().put("restoreSession",false);cfg.save(settings);

        Path java=JdkHomes.javaExecutable(Path.of(System.getProperty("java.home")));
        Path cp=Path.of(getClass().getProtectionDomain().getCodeSource().getLocation().toURI());
        Path npm=fixture.resolve(WINDOWS?"fixture-npm.cmd":"fixture-npm.sh");
        String command=WINDOWS?"@\""+java+"\" -cp \""+cp+"\" "+FakeNpm.class.getName()+" %*\r\n"
                :"#!/bin/sh\nexec '"+java+"' -cp '"+cp+"' '"+FakeNpm.class.getName()+"' \"$@\"\n";
        Files.writeString(npm,command);if(!WINDOWS)assertTrue(npm.toFile().setExecutable(true));
        Path executables=Yaml.HOME.resolve("executables.yml");var tools=Yaml.read(executables);
        tools.data().put("npm",npm.toString());tools.data().put("node",java.toString());tools.save(executables);

        try(var fixturePath=new FixturePath()){
        // Exercise the existing unmanaged-server guard deterministically first.
        Path externalBin=Files.createDirectory(fixture.resolve("external-bin"));
        Path external=Files.writeString(externalBin.resolve(WINDOWS?"vscode-html-language-server.cmd":"vscode-html-language-server"),
                WINDOWS?"@exit /b 0\r\n":"#!/bin/sh\nexit 0\n");
        if(!WINDOWS)assertTrue(external.toFile().setExecutable(true));
        fixturePath.use(externalBin);
        assertEquals(external.toRealPath(),Runners.executable("vscode-html-language-server").toRealPath());
        assertFalse(ManagedLanguageServers.update("html",List.of("vscode-html-language-server","--stdio"),
                List.of("vscode-langservers-extracted@4.10.0")));
        assertEquals(0,installs("html"));assertFalse(ready("html"));
        // Now explicitly model a fresh machine without the three CLI executables.
        fixturePath.use(Files.createDirectory(fixture.resolve("empty-bin")));
        for(String executable:List.of("vscode-html-language-server","vscode-css-language-server","typescript-language-server"))
            assertThrows(IOException.class,()->Runners.executable(executable));
        Path html=compileOfficial("html-css"),js=compileOfficial("javascript-typescript"),cpp=compileOfficial("cpp");
        var htmlEntry=index(html,"frame-html-css-lsp-1.2.0.jar");
        var jsEntry=index(js,"frame-javascript-typescript-lsp-1.2.0.jar");
        var cppEntry=index(cpp,"frame-cpp-lsp-1.2.0.jar");
        Files.createDirectories(managed("css"));Files.writeString(managed("css").resolve("fixture-fail"),"offline");
        Editor editor=edt(()->{var e=new Editor(new String[0]);e.addNotify();e.validate();assertFalse(e.isShowing());return e;});
        try{
            var host=edt(()->host(editor));
            edt(()->{
                // Wrong reviewed digest cannot even install. Explicit install-only keeps JS/TS disabled.
                assertThrows(IOException.class,()->host.completeOfficialInstall(htmlEntry,html,true,host.activeProfile(),"0".repeat(64)));
                var disabled=host.completeOfficialInstall(jsEntry,js,false,host.activeProfile(),jsEntry.asset().hash());
                assertTrue(disabled.contains("disabled"));assertEquals("Disabled",host.extensionStatus(jsEntry.asset().name()));
                // C/C++ descriptors are present after approved enable, but automatic setup still off.
                String originalProfile=host.activeProfile();
                host.createProfile("Other",false);
                var changedProfile=host.completeOfficialInstall(cppEntry,cpp,true,originalProfile,cppEntry.asset().hash());
                assertTrue(changedProfile.contains("profile changed"));
                assertEquals("Disabled",host.extensionStatus(cppEntry.asset().name()));
                assertFalse(host.languageEnabled("cpp"));
                host.selectProfile(originalProfile);
                host.enableReviewedExtension(cppEntry.asset().name(),cppEntry.asset().hash(),originalProfile);
                assertFalse(Files.exists(managed("c")));
                assertFalse(Files.exists(managed("cpp")));
                assertTrue(host.registeredLanguageIds().containsAll(Set.of("c","cpp")));
                host.disableExtension(cppEntry.asset().name());
                assertFalse(host.languageEnabled("cpp"));
                assertEquals(0,editor.documents.size());return null;
            });
            assertFalse(ready("javascript"));assertFalse(ready("typescript"));
            edt(()->{
                editor.config.settings.data().put("autoUpdateLanguageServers",true);
                var message=host.completeOfficialInstall(htmlEntry,html,true,host.activeProfile(),htmlEntry.asset().hash());
                assertTrue(message.contains("Installed and enabled"));
                assertTrue(host.registeredLanguageIds().containsAll(Set.of("html","css")));
                host.enableReviewedExtension(jsEntry.asset().name(),jsEntry.asset().hash(),host.activeProfile());
                assertTrue(host.registeredLanguageIds().containsAll(Set.of("html","css","javascript","typescript")));
                assertEquals(0,editor.documents.size());
                // A second refresh while tasks are queued must not launch duplicate installs.
                editor.refreshLanguageSupport();return null;
            });
            waitFor(()->ready("html")&&ready("javascript")&&ready("typescript")
                    &&edt(()->editor.notifications.history().stream().anyMatch(n->n.title().equals("Language server update failed: css"))));
            assertFalse(ready("css"));assertEquals(1,installs("css"));
            assertEquals(1,installs("html"));assertEquals(1,installs("javascript"));assertEquals(1,installs("typescript"));
            assertTrue(edt(()->editor.notifications.history().stream().filter(n->n.title().equals("Language server update failed: css"))
                    .anyMatch(n->"Manage servers".equals(n.actionLabel())&&n.message().contains("Network unavailable")&&!n.message().contains("offline fixture"))));
            // Manual Manager retry uses the same managed update API; a later check must reuse cached install.
            Files.delete(managed("css").resolve("fixture-fail"));
            var cssCommand=List.of("vscode-css-language-server","--stdio");
            var packages=List.of("vscode-langservers-extracted@4.10.0");
            assertTrue(ManagedLanguageServers.update("css",cssCommand,packages));
            assertTrue(ready("css"));assertEquals(2,installs("css"));
            assertFalse(ManagedLanguageServers.update("css",cssCommand,packages));assertEquals(2,installs("css"));
            edt(()->{
                host.disableExtension(htmlEntry.asset().name());host.disableExtension(jsEntry.asset().name());
                editor.refreshLanguageSupport();assertEquals(0,editor.documents.size());return null;
            });
            assertEquals(1,installs("html"));assertEquals(1,installs("javascript"));assertEquals(1,installs("typescript"));
        }finally{edt(()->{editor.dispose();return null;});}
        }
    }

    /** Local deterministic package-manager stand-in; no registry or network, only the isolated stage. */
    public static class FakeNpm {
        public static void main(String[] args)throws Exception{
            Path cwd=Path.of("").toAbsolutePath(),log=cwd.resolve("fixture-installs.txt");
            if(args[0].equals("view")){String spec=args[1];System.out.println("\""+spec.substring(spec.lastIndexOf('@')+1).replace("~","")+"\"");return;}
            if(args[0].equals("ls")){System.out.println("{}");return;}
            if(!args[0].equals("install"))System.exit(99);
            Files.writeString(log,"install\n",StandardOpenOption.CREATE,StandardOpenOption.APPEND);
            if(Files.exists(cwd.resolve("fixture-fail"))){System.err.println("offline fixture");System.exit(17);}
            Path stage=Path.of(args[2]);Path modules=Files.createDirectories(stage.resolve("node_modules"));
            Path bin=Files.createDirectories(modules.resolve(".bin"));
            for(String arg:args){
                int at=arg.lastIndexOf('@');if(at<=0)continue;
                String pkg=arg.substring(0,at),version=arg.substring(at+1);
                Path folder=Files.createDirectories(modules.resolve(pkg));Files.writeString(folder.resolve("package.json"),"{\"version\":\""+version+"\"}");
            }
            String id=cwd.getFileName().toString();
            String executable=switch(id){case "html"->"vscode-html-language-server";case "css"->"vscode-css-language-server";default->"typescript-language-server";};
            boolean windows=File.separatorChar=='\\';
            Path shim=Files.writeString(bin.resolve(executable+(windows?".cmd":"")),windows?"@exit /b 0\r\n":"#!/bin/sh\nexit 0\n");
            if(!windows)shim.toFile().setExecutable(true);
        }
    }
}
