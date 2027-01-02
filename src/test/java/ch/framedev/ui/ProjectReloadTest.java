package ch.framedev.ui;

import ch.framedev.config.Yaml;
import ch.framedev.editor.BundledJdt;
import ch.framedev.editor.LanguageServers;
import ch.framedev.editor.DocumentTab;
import java.awt.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.List;
import java.util.concurrent.*;
import javax.swing.*;
import javax.swing.tree.TreePath;
import org.eclipse.lsp4j.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class ProjectReloadTest {
    static final boolean WINDOWS=File.separatorChar=='\\';
    private static long phase(String fixture,String name,long start) {
        long now=System.nanoTime();
        System.out.printf(Locale.ROOT,"FRAME_TEST_TIMING %s %s %.3fs%n",fixture,name,(now-start)/1_000_000_000.0);
        return now;
    }
    static <T> T edt(Callable<T> action)throws Exception {
        FutureTask<T> task=new FutureTask<>(action);SwingUtilities.invokeAndWait(task);return task.get(20,TimeUnit.SECONDS);
    }
    static void await(Callable<Boolean> condition,int seconds)throws Exception {
        long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(seconds);
        while(!condition.call()){if(System.nanoTime()>end)throw new AssertionError("Reload fixture did not finish");Thread.sleep(80);}
    }
    @BeforeAll static void isolate()throws Exception {
        String declared=System.getProperty("frame.test.home");assertNotNull(declared);
        Path home=Path.of(System.getProperty("user.home")).toAbsolutePath().normalize();
        assertEquals(Path.of(declared).toAbsolutePath().normalize(),home,"Require dedicated startup JVM home");
        assertEquals(home.resolve(".framedev/editor").normalize(),Yaml.HOME.toAbsolutePath().normalize());
        Yaml.install();var config=Yaml.read(Yaml.HOME.resolve("settings.yml"));
        for(String key:List.of("restoreSession","autoUpdateLanguageServers","autoUpdateExtensions"))
            config.data().put(key,false);
        // Surefire may reuse the test-home directory across forked classes.
        // Keep real dependency fixtures independent of previous tests disabling LSP.
        config.data().put("languageServers",true);
        config.save(Yaml.HOME.resolve("settings.yml"));
    }
    static Editor hidden(Path root,boolean lsp)throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        return edt(()->{
            var e=new Editor(new String[0]);e.config.settings.data().put("languageServers",lsp);
            e.setAutoRequestFocus(false);e.setFocusableWindowState(false);e.setSize(1000,700);
            e.addNotify();e.validate();assertFalse(e.isShowing(),"Never show fixtures while user preview owns focus");
            e.folder(root);return e;
        });
    }
    static JMenuItem menu(JPopupMenu popup,String title){
        return Arrays.stream(popup.getComponents()).filter(c->c instanceof JMenuItem i&&i.isVisible()&&title.equals(i.getText()))
                .map(JMenuItem.class::cast).findFirst().orElse(null);
    }
    static JPopupMenu explorerMenu(Editor e,Path selected){
        // Actual ExplorerMenu uses the selected Entry path, independent of active document.
        var root=new Explorer.Entry(selected.getParent());var file=new Explorer.Entry(selected);
        root.add(file);var tree=new JTree(root);tree.setSelectionPath(new TreePath(file.getPath()));
        return e.explorer.menu.popup(tree);
    }
    static void wrapper(Path path)throws Exception{
        if(WINDOWS)Files.writeString(path,"@echo off\r\necho %* > reload-args.txt\r\necho %CD% > reload-cwd.txt\r\nexit /b 0\r\n");
        else{Files.writeString(path,"#!/bin/sh\nprintf '%s\\n' \"$*\" > reload-args.txt\npwd > reload-cwd.txt\n");assertTrue(path.toFile().setExecutable(true));}
    }
    static DocumentTab open(Editor e,Path file)throws Exception {
        return edt(()->{e.open(file);return e.current();});
    }
    @Test void selectsNestedDescriptorAndNormalWrapperTasks(@TempDir Path workspace)throws Exception {
        workspace=workspace.toRealPath();Path nested=Files.createDirectories(workspace.resolve("nested"));
        Path pom=Files.writeString(nested.resolve("pom.xml"),"<project/>");
        Path rootWrapper=workspace.resolve(WINDOWS?"mvnw.cmd":"mvnw");wrapper(rootWrapper);
        var maven=ProjectTools.reloadTarget(pom,workspace);
        assertEquals(nested,maven.root());assertEquals(workspace,maven.toolingRoot());assertEquals("Reload Maven Project",maven.label());
        assertEquals(List.of("-f","pom.xml","dependency:resolve"),maven.tasks(null));
        Path gradle=Files.createDirectories(workspace.resolve("gradle-child"));Path kts=Files.writeString(gradle.resolve("build.gradle.kts"),"");
        Path settings=Files.writeString(gradle.resolve("settings.gradle.kts"),"");Path properties=Files.writeString(gradle.resolve("gradle.properties"),"");
        Path catalog=Files.writeString(Files.createDirectories(gradle.resolve("gradle")).resolve("libs.versions.toml"),"");
        wrapper(workspace.resolve(WINDOWS?"gradlew.bat":"gradlew"));
        Path script=workspace.resolve("fixture.gradle");
        for(Path path:List.of(kts,settings,properties,catalog)){
            var g=ProjectTools.reloadTarget(path,workspace);assertNotNull(g);assertEquals(gradle,g.root());assertEquals(workspace,g.toolingRoot());
            assertEquals("Reload Gradle Project",g.label());assertEquals(List.of("-p",".","--no-configuration-cache","--init-script",script.toString(),"frameReloadProjectDependencies"),g.tasks(script));
        }
        assertNull(ProjectTools.reloadTarget(Files.writeString(workspace.resolve("readme.txt"),"hi"),workspace));
        assertNull(ProjectTools.reloadTarget(nested,workspace));
    }
    @Test void actualExplorerAndEditorMenusPreserveDirtyBuffersAndUseSelectedBuildRoot(@TempDir Path fixture)throws Exception{
        Path root=Files.createDirectories(fixture.resolve("workspace")).toRealPath();
        Path m=Files.createDirectories(root.resolve("maven-module"));Path pom=Files.writeString(m.resolve("pom.xml"),"<project/>");
        Path source=Files.writeString(m.resolve("Example.java"),"class Example {}");
        Path g=Files.createDirectories(root.resolve("gradle-module"));Path kts=Files.writeString(g.resolve("build.gradle.kts"),"plugins { java }");
        wrapper(root.resolve(WINDOWS?"mvnw.cmd":"mvnw"));wrapper(root.resolve(WINDOWS?"gradlew.bat":"gradlew"));
        Editor e=hidden(root,false);
        try{
            DocumentTab p=open(e,pom), j=open(e,source);
            edt(()->{p.area.append("\n<!-- unsaved pom -->");j.area.append("\n// unsaved java");assertTrue(p.dirty);assertTrue(j.dirty);
                assertSame(j,e.current());assertNull(menu(explorerMenu(e,source),"Reload Maven Project"));
                JMenuItem item=menu(explorerMenu(e,pom),"Reload Maven Project");assertNotNull(item);item.doClick(0);
                assertFalse(e.isShowing());return null;});
            await(()->Files.exists(m.resolve("reload-args.txt"))&&edt(()->!e.terminals.automaticRunBusy()),35);
            assertEquals("-f pom.xml dependency:resolve",Files.readString(m.resolve("reload-args.txt")).strip());
            assertEquals(m,Path.of(Files.readString(m.resolve("reload-cwd.txt")).strip()).toRealPath());
            assertEquals("<project/>",Files.readString(pom));assertEquals("class Example {}",Files.readString(source));
            edt(()->{assertTrue(p.dirty);assertTrue(j.dirty);assertTrue(p.area.getText().contains("unsaved pom"));assertTrue(j.area.getText().contains("unsaved java"));assertSame(j,e.current());return null;});
            DocumentTab gdoc=open(e,kts);
            edt(()->{gdoc.area.append("\n// unsaved gradle");assertTrue(gdoc.dirty);
                JMenuItem item=menu(gdoc.area.getPopupMenu(),"Reload Gradle Project");assertNotNull(item);item.doClick(0);return null;});
            await(()->Files.exists(g.resolve("reload-args.txt"))&&edt(()->!e.terminals.automaticRunBusy()),35);
            String args=Files.readString(g.resolve("reload-args.txt")).strip();
            assertTrue(args.startsWith("-p . --no-configuration-cache --init-script "),args);
            assertTrue(args.endsWith("frameReloadProjectDependencies"),args);assertFalse(args.contains("--refresh-dependencies"),args);
            assertEquals(g,Path.of(Files.readString(g.resolve("reload-cwd.txt")).strip()).toRealPath());
            edt(()->{assertTrue(gdoc.dirty);assertTrue(gdoc.area.getText().contains("unsaved gradle"));assertTrue(e.projectUpdateStatus.getToolTipText().contains("reindexing"));return null;});
            assertEquals("plugins { java }",Files.readString(kts));
        }finally{edt(()->{e.dispose();return null;});LanguageServers.awaitShutdowns();}
    }
    @Test void realGradleResolverOnlyChecksSelectedModuleAndFailsForUnresolvedDependency(@TempDir Path root)throws Exception{
        Path gradle;
        try { gradle=ch.framedev.config.Runners.executable("gradle"); }
        catch (IOException missing) { Assumptions.assumeTrue(false,"Gradle unavailable");return; }
        Files.writeString(root.resolve("settings.gradle"),"rootProject.name='scope'; include 'good','bad'");
        Path good=Files.createDirectories(root.resolve("good")),bad=Files.createDirectories(root.resolve("bad"));
        Files.createDirectories(bad.resolve("empty"));
        Files.writeString(good.resolve("build.gradle"),"plugins { id 'java' }");
        Files.writeString(bad.resolve("build.gradle"),"plugins { id 'java' }; repositories { flatDir { dirs 'empty' } }; dependencies { implementation 'invalid:frame-missing-unique:1.0' }");
        Path script=root.resolve("reload-project.gradle");
        try(var resource=Yaml.openResource("reload-project.gradle")){Files.copy(resource,script);}
        for(Path selected:List.of(good,bad)){
            Path log=selected.resolve("result.txt");
            long phaseStart=System.nanoTime();
            Process child=ch.framedev.config.Platform.process(List.of(gradle.toString(),"-p",selected.toString(),
                    "--offline","--no-daemon","--no-configuration-cache","--init-script",script.toString(),"frameReloadProjectDependencies"))
                    .directory(selected.toFile()).redirectErrorStream(true).redirectOutput(log.toFile()).start();
            try{
                assertTrue(child.waitFor(90,TimeUnit.SECONDS),"Gradle resolution fixture timed out");
                String output=Files.readString(log);
                if(selected.equals(good)){
                    assertEquals(0,child.exitValue(),output);
                    assertTrue(output.contains("Frame resolved")&&output.contains(":good"),output);
                }else{
                    assertNotEquals(0,child.exitValue(),output);
                    assertTrue(output.contains("Some dependencies could not be resolved"),output);
                }
            }finally{if(child.isAlive())child.destroyForcibly();phase("gradle-resolver",selected.equals(good)?"valid-module":"unresolved-module",phaseStart);}
        }
    }

    @Test void actualMavenSavedDependencyReloadUpdatesJdtCompletion(@TempDir Path root)throws Exception{
        realDependency(root,false);
    }
    @Test void actualGradleSavedDependencyReloadUpdatesJdtCompletion(@TempDir Path root)throws Exception{
        realDependency(root,true);
    }
    private void realDependency(Path fixture,boolean gradle)throws Exception{
        String fixtureKind=gradle?"gradle-reload":"maven-reload";
        long phaseStart=System.nanoTime();
        Assumptions.assumeTrue(BundledJdt.available(),"Real bundled JDT required");
        ch.framedev.config.Runners.executable(gradle?"gradle":"mvn");
        Path root=Files.createDirectories(fixture.resolve("project")).toRealPath();
        Path sourceDir=Files.createDirectories(root.resolve("src/main/java/demo"));
        String pom="<project xmlns=\"http://maven.apache.org/POM/4.0.0\"><modelVersion>4.0.0</modelVersion><groupId>demo</groupId><artifactId>reload</artifactId><version>1.0</version><properties><maven.compiler.source>17</maven.compiler.source><maven.compiler.target>17</maven.compiler.target></properties>%s</project>";
        Path descriptor=Files.writeString(root.resolve(gradle?"build.gradle.kts":"pom.xml"),gradle?"plugins { java }\n":pom.formatted(""));
        if(gradle)Files.writeString(root.resolve("settings.gradle.kts"),"rootProject.name = \"reload\"\n");
        String disk="package demo; class Main { void run() { new lib.Indexed().refreshedM; } }";
        Path source=Files.writeString(sourceDir.resolve("Main.java"),disk);
        Path compiled=Files.createDirectories(fixture.resolve("compiled"));Path library=Files.writeString(compiled.resolve("Indexed.java"),"package lib; public class Indexed { public String refreshedMethod(){return \"ok\";} }");
        assertEquals(0,javax.tools.ToolProvider.getSystemJavaCompiler().run(null,null,null,"--release","17","-d",compiled.toString(),library.toString()));
        Path jar=root.resolve("test-dependency.jar");try(var out=new java.util.jar.JarOutputStream(Files.newOutputStream(jar))){
            out.putNextEntry(new java.util.jar.JarEntry("lib/Indexed.class"));Files.copy(compiled.resolve("lib/Indexed.class"),out);out.closeEntry();}
        Editor e=hidden(root,true);
        try{
            DocumentTab tab=open(e,source);String text=disk+"\n// unsaved source";
            edt(()->{tab.area.append("\n// unsaved source");assertTrue(tab.dirty);return null;});
            await(()->edt(()->tab.server!=null),40);
            LanguageServers.Document doc=edt(()->tab.server);
            Boolean before=null;long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(120);
            while(before==null&&System.nanoTime()<deadline){before=method(doc,text);if(before==null)Thread.sleep(500);}
            assertNotNull(before,"Initial real project import must answer");assertFalse(before,"Dependency must not exist initially");
            phaseStart=phase(fixtureKind,"initial-project-ready",phaseStart);
            // Simulate an external watcher missing a saved config event. The explicit Reload action
            // must deliver reindex itself, not accidentally pass because the watcher handled it.
            var sessionField=doc.getClass().getDeclaredField("session");sessionField.setAccessible(true);Object session=sessionField.get(doc);
            var watchField=session.getClass().getDeclaredField("watcher");watchField.setAccessible(true);
            AutoCloseable watcher=(AutoCloseable)watchField.get(session);assertNotNull(watcher);watcher.close();
            String systemPath=jar.toString().replace('\\','/').replace("&","&amp;").replace("<","&lt;");
            String deps="<dependencies><dependency><groupId>demo</groupId><artifactId>test-dependency</artifactId><version>1.0</version><scope>system</scope><systemPath>"+systemPath+"</systemPath></dependency></dependencies>";
            Files.writeString(descriptor,gradle?"plugins { java }\ndependencies { implementation(files(\"test-dependency.jar\")) }\n":pom.formatted(deps));
            JMenuItem item=edt(()->menu(explorerMenu(e,descriptor),gradle?"Reload Gradle Project":"Reload Maven Project"));assertNotNull(item);
            edt(()->{item.doClick(0);assertSame(tab,e.current());assertTrue(tab.dirty);assertFalse(e.isShowing());return null;});
            await(()->edt(()->!e.terminals.automaticRunBusy()&&e.projectUpdateStatus.getToolTipText()!=null&&e.projectUpdateStatus.getToolTipText().contains("reindexing")),100);
            phaseStart=phase(fixtureKind,"explicit-reload-finished",phaseStart);
            boolean found=false;deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(180);
            while(!found&&System.nanoTime()<deadline){found=Boolean.TRUE.equals(method(doc,text));if(!found)Thread.sleep(900);}
            assertTrue(found,"Actual JDT must discover newly declared dependency through explicit reload");
            phaseStart=phase(fixtureKind,"dependency-completion-ready",phaseStart);
            assertEquals(disk,Files.readString(source));edt(()->{assertSame(doc,tab.server);assertTrue(tab.dirty);assertEquals(text,tab.area.getText());return null;});
            System.out.println((gradle?"GRADLE":"MAVEN")+" MENU RELOAD ACTUAL DEPENDENCY RESOLUTION AND JDT COMPLETION VERIFIED");
            phase(fixtureKind,"dirty-buffer-and-disk-verified",phaseStart);
        }finally{edt(()->{e.dispose();return null;});LanguageServers.awaitShutdowns();}
    }

    @Test void actualMavenCoordinateSavedThroughLegacyProfileRecognized(@TempDir Path root)throws Exception{
        coordinateDependency(root,false);
    }
    @Test void actualGradleCoordinateSavedThroughLegacyProfileRecognized(@TempDir Path root)throws Exception{
        coordinateDependency(root,true);
    }
    private void coordinateDependency(Path fixture,boolean gradle)throws Exception{
        Assumptions.assumeTrue(BundledJdt.available(),"Real bundled JDT required");
        ch.framedev.config.Runners.executable(gradle?"gradle":"mvn");
        Path root=Files.createDirectory(fixture.resolve("project")).toRealPath();
        Path src=Files.createDirectories(root.resolve("src/main/java/demo"));
        String disk="package demo; class Main { void run() { new lib.Indexed().refreshedM; } }";
        Path source=Files.writeString(src.resolve("Main.java"),disk);
        Path compiled=Files.createDirectory(fixture.resolve("compiled"));
        Path library=Files.writeString(compiled.resolve("Indexed.java"),
                "package lib; public class Indexed { public String refreshedMethod(){return \"ok\";} }");
        assertEquals(0,javax.tools.ToolProvider.getSystemJavaCompiler().run(null,null,null,"--release","17","-d",compiled.toString(),library.toString()));
        // Real repository coordinates, not system scope, flat files or a mocked classpath.
        String artifact="repo-"+UUID.randomUUID().toString().replace("-","");
        Path repo=Files.createDirectories(fixture.resolve("repository")).toRealPath();
        Path version=Files.createDirectories(repo.resolve("fixture/frame/"+artifact+"/1.0.0"));
        try(var jar=new java.util.jar.JarOutputStream(Files.newOutputStream(version.resolve(artifact+"-1.0.0.jar")))){
            jar.putNextEntry(new java.util.jar.JarEntry("lib/Indexed.class"));Files.copy(compiled.resolve("lib/Indexed.class"),jar);jar.closeEntry();
        }
        Files.writeString(version.resolve(artifact+"-1.0.0.pom"),"""
                <project><modelVersion>4.0.0</modelVersion><groupId>fixture.frame</groupId><artifactId>%s</artifactId><version>1.0.0</version></project>
                """.formatted(artifact));
        String url=repo.toUri().toASCIIString();
        String pom="<project xmlns=\"http://maven.apache.org/POM/4.0.0\"><modelVersion>4.0.0</modelVersion><groupId>demo</groupId><artifactId>coordinate-reload</artifactId><version>1.0</version><properties><maven.compiler.source>17</maven.compiler.source><maven.compiler.target>17</maven.compiler.target></properties><repositories><repository><id>fixture-local</id><url>"+url+"</url></repository></repositories>%s</project>";
        String gradleBase="plugins { java }\nrepositories { maven { url = uri(\""+url+"\") } }\n";
        String initial=gradle?gradleBase:pom.formatted("");
        String updated=gradle?gradleBase+"dependencies { implementation(\"fixture.frame:"+artifact+":1.0.0\") }\n"
                :pom.formatted("<dependencies><dependency><groupId>fixture.frame</groupId><artifactId>"+artifact+"</artifactId><version>1.0.0</version></dependency></dependencies>");
        Path descriptor=Files.writeString(root.resolve(gradle?"build.gradle.kts":"pom.xml"),initial);
        if(gradle)Files.writeString(root.resolve("settings.gradle.kts"),"rootProject.name = \"coordinate-reload\"\n");
        Path settings=Yaml.HOME.resolve("settings.yml");
        String original=Files.readString(settings);
        var legacy=Yaml.read(settings);legacy.data().remove("javaOrganizeImportsOnSave");
        String legacyText=legacy.dump();Files.writeString(settings,legacyText);
        Editor e=null;
        try{
            e=hidden(root,true);Editor editor=e;
            DocumentTab tab=open(editor,source);
            String unsaved=disk+"\n// unsaved source";
            edt(()->{tab.area.append("\n// unsaved source");return null;});
            await(()->edt(()->tab.server!=null),40);
            LanguageServers.Document doc=edt(()->tab.server);
            Boolean before=null;long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(120);
            while(before==null&&System.nanoTime()<deadline){before=method(doc,unsaved);if(before==null)Thread.sleep(500);}
            assertNotNull(before,"Initial real import must answer");assertFalse(before,"Dependency not yet declared");
            // Save the actual descriptor through the editor's platform shortcut, not an external write.
            DocumentTab build=open(editor,descriptor);
            edt(()->{
                build.area.setText(updated);assertTrue(build.dirty);
                var stroke=ch.framedev.config.Platform.shortcut(editor.config.keys.str("save"));
                var actionKey=build.area.getInputMap().get(stroke);assertEquals("editor.save",actionKey);
                assertDoesNotThrow(()->build.area.getActionMap().get(actionKey).actionPerformed(new java.awt.event.ActionEvent(build.area,0,stroke.toString())));
                assertFalse(build.dirty);assertTrue(tab.dirty);return null;
            });
            assertEquals(updated,Files.readString(descriptor));assertEquals(legacyText,Files.readString(settings),"Save must not rewrite profile YAML");
            // Real saved build change notifies JDT. Explicit Reload also exercises native dependency resolver.
            JMenuItem reload=edt(()->menu(explorerMenu(editor,descriptor),gradle?"Reload Gradle Project":"Reload Maven Project"));
            assertNotNull(reload);
            edt(()->{reload.doClick(0);return null;});
            await(()->edt(()->!editor.terminals.automaticRunBusy()&&editor.projectUpdateStatus.getToolTipText()!=null
                    &&editor.projectUpdateStatus.getToolTipText().contains("reindexing")),100);
            boolean found=false;deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(180);
            while(!found&&System.nanoTime()<deadline){found=Boolean.TRUE.equals(method(doc,unsaved));if(!found)Thread.sleep(900);}
            assertTrue(found,"JDT must index real Maven-repository coordinate after Save and Reload: "+artifact);
            String chained=unsaved.replace("refreshedM","refreshedMethod().subs");
            int caret=chained.indexOf("subs")+4;
            boolean chainFound=false;
            for(int i=0;i<6&&!chainFound;i++){
                var reply=doc.query(chained,(svc,id)->svc.completion(new CompletionParams(id,new Position(0,caret)))).get(48,TimeUnit.SECONDS);
                var items=reply==null?List.<CompletionItem>of():reply.isLeft()?reply.getLeft():reply.getRight().getItems();
                chainFound=items!=null&&items.stream().anyMatch(c->c.getLabel().contains("substring"));
                if(!chainFound)Thread.sleep(500);
            }
            assertTrue(chainFound,"Real library return type must support chained completion");
            assertEquals(disk,Files.readString(source));edt(()->{assertSame(doc,tab.server);assertTrue(tab.dirty);assertEquals(unsaved,tab.area.getText());return null;});
            System.out.println((gradle?"GRADLE":"MAVEN")+" COORDINATE SAVED VIA LEGACY PROFILE AND ACTUAL JDT RELOAD/CHAINED COMPLETION VERIFIED");
        }finally{
            if(e!=null){Editor editor=e;edt(()->{editor.dispose();return null;});LanguageServers.awaitShutdowns();}
            Files.writeString(settings,original);
        }
    }
    private static Boolean method(LanguageServers.Document doc,String text)throws Exception{
        int pos=text.indexOf("refreshedM")+"refreshedM".length();
        try{
            var reply=doc.query(text,(s,id)->s.completion(new CompletionParams(id,new Position(0,pos)))).get(48,TimeUnit.SECONDS);
            if(reply==null)return false;
            var items=reply.isLeft()?reply.getLeft():reply.getRight().getItems();
            return items!=null&&items.stream().anyMatch(c->c.getLabel().contains("refreshedMethod"));
        }catch(TimeoutException failure){return null;}catch(ExecutionException failure){if(failure.getCause() instanceof TimeoutException)return null;throw failure;}
    }
}
