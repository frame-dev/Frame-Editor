package ch.framedev.ui;

import ch.framedev.config.Yaml;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

import javax.swing.SwingUtilities;
import java.awt.GraphicsEnvironment;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.List;
import java.util.Map;
import java.util.concurrent.FutureTask;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import javax.tools.ToolProvider;

import static org.junit.jupiter.api.Assertions.*;

class ExtensionProfilesTest {
    @TempDir static Path home;

    @BeforeAll static void config() throws IOException {
        String original = System.getProperty("user.home");
        try {
            System.setProperty("user.home", home.toString());
            Yaml.install();
            Path settings = Yaml.HOME.resolve("settings.yml");
            Files.writeString(settings, Files.readString(settings).replace("autoUpdateLanguageServers: true",
                    "autoUpdateLanguageServers: false"));
        } finally { System.setProperty("user.home", original); }
    }

    @Test void migratesLegacyAndPersistsIndependentCustomProfiles(@TempDir Path root) throws Exception {
        String hash = "a".repeat(64);
        String old = "python.jar\t" + hash + "\n../untrusted.jar\t" + hash + "\n";
        Path legacy = Files.writeString(root.resolve("enabled.txt"), old);
        var profiles = ExtensionProfiles.open(root);
        assertEquals("Default", profiles.active());
        assertEquals(Map.of("python.jar", hash), profiles.enabled());
        assertEquals(old, Files.readString(legacy));
        profiles.create("My web tools", false);
        assertTrue(profiles.enabled().isEmpty());
        profiles.enable("web.jar", "b".repeat(64));
        profiles.create("My copy", true);
        profiles.disable("web.jar");
        assertTrue(profiles.enabled().isEmpty());
        profiles.rename("Custom tooling");
        profiles.select("Default");
        assertEquals(Map.of("python.jar", hash), profiles.enabled());
        var reloaded = ExtensionProfiles.open(root);
        assertEquals("Default", reloaded.active());
        assertEquals(List.of("Default", "My web tools", "Custom tooling"), reloaded.names());
        reloaded.select("My web tools");
        assertEquals(Map.of("web.jar", "b".repeat(64)), reloaded.enabled());
        assertThrows(IllegalArgumentException.class, () -> reloaded.create("default", true));
        reloaded.deleteActive();
        assertEquals("Default", reloaded.active());
        assertEquals(List.of("Default", "Custom tooling"), ExtensionProfiles.open(root).names());
    }

    @Test void portableImportCreatesInactiveProfileWithoutTrust(@TempDir Path root)throws Exception{
        var profiles=ExtensionProfiles.open(root);
        profiles.enable("fixture.jar","a".repeat(64));
        var imported=new ch.framedev.config.ProfilePreferences(Map.of("theme","Nord","wordWrap",true),Map.of("save","ctrl S"));
        profiles.importPreferences("Imported",imported);
        assertEquals("Default",profiles.active());
        assertEquals(Map.of("fixture.jar","a".repeat(64)),profiles.enabled());
        assertTrue(profiles.enabled("Imported").isEmpty());
        assertEquals(imported,ExtensionProfiles.open(root).preferences("Imported"));
        assertThrows(IllegalArgumentException.class,()->profiles.importPreferences("imported",imported));
        assertEquals("Default",ExtensionProfiles.open(root).active());
    }
    @Test void rollbackOnlyExactUntouchedInactiveImport(@TempDir Path root)throws Exception{
        var profiles=ExtensionProfiles.open(root);
        var prefs=new ch.framedev.config.ProfilePreferences(Map.of("wordWrap",true),null);
        profiles.enable("trusted.jar","a".repeat(64));
        var receipt=profiles.importPreferences("Rollback",prefs);
        profiles.rollbackImport(receipt);
        assertEquals(List.of("Default"),profiles.names());
        assertEquals(Map.of("trusted.jar","a".repeat(64)),profiles.enabled());
        var stale=profiles.importPreferences("Changed",prefs);
        profiles.importPreferences("Other",prefs);
        assertThrows(IOException.class,()->profiles.rollbackImport(stale));
        assertTrue(profiles.names().contains("Changed"));
        var activeReceipt=profiles.importPreferences("Now active",prefs);
        profiles.select("Now active");
        assertThrows(IOException.class,()->profiles.rollbackImport(activeReceipt));
        assertEquals("Now active",profiles.active());
    }

    @Test void portableImportNameSuggestionsPreserveExistingNames(){
        assertEquals("Dev (Imported 2)",PortableProfileDialog.suggestImportName("Dev",List.of("dev (imported)")));
        assertTrue(PortableProfileDialog.suggestImportName("x".repeat(80),List.of()).length()<=80);
    }
    @Test void preferencesInheritAndFollowAtomicProfileLifecycle(@TempDir Path root)throws Exception {
        var profiles=ExtensionProfiles.open(root);
        Path manifest=root.resolve("profiles.json");
        String legacy=Files.readString(manifest);
        assertEquals(ch.framedev.config.ProfilePreferences.EMPTY,profiles.preferences());
        assertFalse(legacy.contains("workbenchPreferences"));
        var stale=ExtensionProfiles.open(root);
        var prefs=new ch.framedev.config.ProfilePreferences(Map.of("wordWrap",true),Map.of("save","ctrl pressed S"));
        profiles.savePreferences("Default",profiles.preferences(),prefs);
        assertEquals(prefs,ExtensionProfiles.open(root).preferences());
        assertThrows(IOException.class,()->stale.savePreferences("Default",stale.preferences(),prefs));
        profiles.enable("fixture.jar","a".repeat(64));
        assertEquals(prefs,profiles.preferences());
        profiles.create("Independent",false);
        assertEquals(ch.framedev.config.ProfilePreferences.EMPTY,profiles.preferences());
        profiles.select("Default");
        profiles.create("Copy",true);
        assertEquals(prefs,profiles.preferences());
        assertEquals(Map.of("fixture.jar","a".repeat(64)),profiles.enabled());
        profiles.rename("Renamed");
        assertEquals(prefs,profiles.preferences());
        assertThrows(IOException.class,()->profiles.savePreferences("Copy",prefs,ch.framedev.config.ProfilePreferences.EMPTY));
        profiles.savePreferences("Renamed",prefs,ch.framedev.config.ProfilePreferences.EMPTY);
        assertTrue(profiles.preferences().isEmpty());
        profiles.deleteActive();
        assertEquals(List.of("Default","Independent"),profiles.names());
        assertEquals(prefs,ExtensionProfiles.open(root).preferences("Default"));
        assertEquals(ch.framedev.config.ProfilePreferences.EMPTY,profiles.preferences("Independent"));
    }

    @Test void concurrentProfileHandlesCannotOverwriteNewManifest(@TempDir Path root) throws Exception {
        var first = ExtensionProfiles.open(root);
        var stale = ExtensionProfiles.open(root);
        first.enable("one.jar", "a".repeat(64));
        Path manifest = root.resolve("profiles.json");
        byte[] latest = Files.readAllBytes(manifest);
        var failure = assertThrows(IOException.class, () -> stale.enable("two.jar", "b".repeat(64)));
        assertTrue(failure.getMessage().contains("reopen Frame Editor"));
        assertArrayEquals(latest, Files.readAllBytes(manifest));
        assertTrue(stale.enabled().isEmpty(), "Failed commit must not change in-memory trust");
        var reopened = ExtensionProfiles.open(root);
        reopened.enable("two.jar", "b".repeat(64));
        assertEquals(Map.of("one.jar", "a".repeat(64), "two.jar", "b".repeat(64)),
                ExtensionProfiles.open(root).enabled());
    }

    @Test void staleProfileCopyCannotResurrectRevokedTrust(@TempDir Path root) throws Exception {
        var current = ExtensionProfiles.open(root);
        current.enable("revoked.jar", "a".repeat(64));
        var stale = ExtensionProfiles.open(root);
        current.disable("revoked.jar");
        Path manifest = root.resolve("profiles.json");
        byte[] revoked = Files.readAllBytes(manifest);
        assertThrows(IOException.class, () -> stale.create("Copy stale trust", true));
        assertEquals("Default", stale.active());
        assertArrayEquals(revoked, Files.readAllBytes(manifest));
        var reopened = ExtensionProfiles.open(root);
        assertTrue(reopened.enabled().isEmpty());
        assertEquals(List.of("Default"), reopened.names());
        reopened.create("Fresh copy", true);
        assertTrue(ExtensionProfiles.open(root).enabled().isEmpty());
    }

    @Test void profileCommitFailsWithoutWaitingOrOverwritingWhileAnotherWriterOwnsLock(@TempDir Path root) throws Exception {
        var profiles = ExtensionProfiles.open(root);
        Path manifest = root.resolve("profiles.json");
        Path lock = root.resolve(".profiles.lock");
        byte[] original = Files.readAllBytes(manifest);
        try (var channel = FileChannel.open(lock, StandardOpenOption.CREATE, StandardOpenOption.WRITE);
             var held = channel.tryLock()) {
            assertNotNull(held);
            var failure = assertThrows(IOException.class, () -> profiles.enable("fixture.jar", "a".repeat(64)));
            assertTrue(failure.getMessage().contains("Another Frame window"));
            assertArrayEquals(original, Files.readAllBytes(manifest));
            assertTrue(profiles.enabled().isEmpty());
        }
        profiles.enable("fixture.jar", "a".repeat(64));
        assertEquals(Map.of("fixture.jar", "a".repeat(64)), ExtensionProfiles.open(root).enabled());
        assertTrue(Files.exists(lock), "Lock pathname stays shared between Frame windows");
    }

    @Test void legacyMigrationAlsoRespectsProfileWriterLock(@TempDir Path root) throws Exception {
        String legacy = "legacy.jar\t" + "a".repeat(64);
        Path enabled = Files.writeString(root.resolve("enabled.txt"), legacy);
        Path lock = root.resolve(".profiles.lock");
        try (var channel = FileChannel.open(lock, StandardOpenOption.CREATE, StandardOpenOption.WRITE);
             var held = channel.tryLock()) {
            assertNotNull(held);
            assertThrows(IOException.class, () -> ExtensionProfiles.open(root));
            assertFalse(Files.exists(root.resolve("profiles.json")));
            assertEquals(legacy, Files.readString(enabled));
        }
        assertEquals(Map.of("legacy.jar", "a".repeat(64)), ExtensionProfiles.open(root).enabled());
        assertEquals(legacy, Files.readString(enabled));
    }

    @Test void invalidManifestDoesNotFallBackToStaleLegacyTrust(@TempDir Path root) throws IOException {
        Files.writeString(root.resolve("enabled.txt"), "old.jar\t" + "a".repeat(64));
        Path current = Files.writeString(root.resolve("profiles.json"), "{\"schema\":1,\"profiles\":{}}");
        assertThrows(IOException.class, () -> ExtensionProfiles.open(root));
        assertEquals("{\"schema\":1,\"profiles\":{}}", Files.readString(current));
    }

    @Test void profileSwitchUnloadsAndRestoresRealExtensionContributions(@TempDir Path root) throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        var compiler = ToolProvider.getSystemJavaCompiler();
        Assumptions.assumeTrue(compiler != null);
        Path directory = Files.createDirectory(root.resolve("extensions"));
        Path source = Files.writeString(root.resolve("ProfilePlugin.java"), """
                package sample;
                import ch.framedev.extensions.*;
                public class ProfilePlugin implements FrameExtension {
                    public String id() { return "profiletest"; }
                    public String name() { return "Profile test"; }
                    public void activate(ExtensionContext context) {
                        context.registerCommand("hello", "Hello", () -> context.replaceSelection("hello profile"));
                        context.registerFormatter("profile-test","Test formatter",(text,width)->text.strip());
                        context.registerNpmLanguageServer("profile-test", java.util.List.of("test-server"),
                            java.util.List.of("test-server@1.0.0"));
                        context.registerManagedLanguageServer("native-test",java.util.List.of("native-server"),
                            java.util.List.of(new ExtensionContext.ManagedArtifact("linux","x86_64","https://example.invalid/server.zip","a".repeat(64),"bin/server")));
                    }
                }
                """);
        Path classes = Files.createDirectory(root.resolve("classes"));
        assertEquals(0, compiler.run(null, null, null, "--release", "25", "-cp",
                System.getProperty("java.class.path"), "-d", classes.toString(), source.toString()));
        Path jar = directory.resolve("profile.jar");
        try (var archive = new JarOutputStream(Files.newOutputStream(jar))) {
            archive.putNextEntry(new JarEntry("sample/ProfilePlugin.class"));
            Files.copy(classes.resolve("sample/ProfilePlugin.class"), archive);
            archive.closeEntry();
            archive.putNextEntry(new JarEntry("META-INF/services/ch.framedev.extensions.FrameExtension"));
            archive.write("sample.ProfilePlugin".getBytes(StandardCharsets.UTF_8));
            archive.closeEntry();
        }
        FutureTask<Void> task = new FutureTask<>(() -> {
            var editor = new Editor(new String[0]);
            try (var host = new ExtensionHost(editor, directory)) {
                host.start();
                host.enableExtension("profile.jar");
                assertEquals("Default", host.activeProfile());
                assertTrue(host.languageEnabled("profile-test"));
                assertEquals(List.of("test-server@1.0.0"), host.languageServerPackages("profile-test"));
                assertEquals(List.of("test-server"), editor.config.servers.get("profile-test"));
                assertEquals(1,host.languageServerArtifacts("native-test").size());
                assertTrue(host.registeredLanguageIds().containsAll(List.of("profile-test","native-test")));
                assertEquals(1, host.formatters("profile-test").size());
                var firstAction = editor.actions.get("extension.profiletest.hello");
                assertNotNull(firstAction);
                editor.open(null);
                firstAction.actionPerformed(null);
                assertEquals("hello profile", editor.current().area.getText());
                host.createProfile("Same", true);
                assertSame(firstAction, editor.actions.get("extension.profiletest.hello"));
                host.createProfile("No extensions", false);
                assertTrue(host.languageServerArtifacts("native-test").isEmpty());
                assertFalse(host.registeredLanguageIds().contains("native-test"));
                assertFalse(host.languageEnabled("profile-test"));
                assertTrue(host.formatters("profile-test").isEmpty());
                assertFalse(editor.config.servers.containsKey("profile-test"));
                assertFalse(editor.actions.containsKey("extension.profiletest.hello"));
                assertFalse(firstAction.isEnabled());
                // Exercise the actual modal Extensions panel and its profile selector.
                var uiError = new java.util.concurrent.atomic.AtomicReference<Throwable>();
                var switcher = new javax.swing.Timer(100, event -> {
                    for (var window : editor.getOwnedWindows()) {
                        if (window instanceof javax.swing.JDialog dialog && dialog.isShowing()
                                && dialog.getTitle().equals("Extensions")) {
                            try {
                                var selector = findProfileSelector(dialog);
                                assertNotNull(selector);
                                selector.setSelectedItem("Default");
                            } catch (Throwable error) { uiError.set(error); }
                            finally { dialog.dispose(); }
                        }
                    }
                });
                switcher.setRepeats(false);
                switcher.start();
                host.show();
                assertNull(uiError.get());
                assertEquals("Default", host.activeProfile());

                assertTrue(host.languageEnabled("profile-test"));
                assertNotNull(editor.actions.get("extension.profiletest.hello"));
                host.disableExtension("profile.jar");
                host.selectProfile("Same");
                assertTrue(host.languageEnabled("profile-test"));
                assertTrue(Files.isRegularFile(jar));
                host.selectProfile("No extensions");
                // Changed bytes invalidate previously granted profile-specific trust.
                Files.writeString(jar, "changed", StandardOpenOption.APPEND);
                host.selectProfile("Same");
                assertFalse(host.languageEnabled("profile-test"));
                assertFalse(editor.actions.containsKey("extension.profiletest.hello"));
                assertTrue(ExtensionProfiles.open(directory).enabled().containsKey("profile.jar"));
            } finally { editor.dispose(); }
            return null;
        });
        SwingUtilities.invokeAndWait(task);
        task.get();
    }
    private static javax.swing.JComboBox<?> findProfileSelector(java.awt.Container component) {
        for (var child : component.getComponents()) {
            if (child instanceof javax.swing.JComboBox<?> combo
                    && "Active extension profile".equals(combo.getAccessibleContext().getAccessibleName())) return combo;
            if (child instanceof java.awt.Container nested) {
                var result = findProfileSelector(nested);
                if (result != null) return result;
            }
        }
        return null;
    }
    @Test void verifiedOfficialReplacementActivatesAndRollsBackFailedJar(@TempDir Path root)throws Exception{
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        var compiler=ToolProvider.getSystemJavaCompiler();Assumptions.assumeTrue(compiler!=null);
        Path dir=Files.createDirectory(root.resolve("extensions"));
        String name="frame-python-lsp-1.0-SNAPSHOT.jar";
        Path old=buildUpdateFixture(root,dir.resolve(name),"old",false);
        Path next=buildUpdateFixture(root,root.resolve("new.tmp"),"new",false);
        Path bad=buildUpdateFixture(root,root.resolve("bad.tmp"),"broken",true);
        String oldHash=ExtensionHost.digest(old),nextHash=ExtensionHost.digest(next),badHash=ExtensionHost.digest(bad);
        FutureTask<Void> check=new FutureTask<>(()->{
            var editor=new Editor(new String[0]);
            editor.config.settings.data().put("autoUpdateExtensions",false);
            try(var host=new ExtensionHost(editor,dir)){
                host.start();host.enableExtension(name);
                host.createProfile("Copy",true);host.createProfile("Disabled",false);host.selectProfile("Default");
                host.applyOfficialUpdate(new OfficialExtensionUpdates.Staged(new OfficialExtensionUpdates.Update(name,oldHash,
                        new OfficialExtensionUpdates.Asset(name,nextHash,java.net.URI.create("https://example.invalid/new"))),next));
                assertEquals(nextHash,ExtensionHost.digest(old));
                var profiles=ExtensionProfiles.open(dir);
                assertEquals(nextHash,profiles.enabled("Default").get(name));
                assertEquals(nextHash,profiles.enabled("Copy").get(name));assertTrue(profiles.enabled("Disabled").isEmpty());
                editor.open(null);editor.actions.get("extension.updatefixture.hello").actionPerformed(null);
                assertEquals("new",editor.current().area.getText());
                assertThrows(java.io.IOException.class,()->host.applyOfficialUpdate(new OfficialExtensionUpdates.Staged(
                        new OfficialExtensionUpdates.Update(name,nextHash,new OfficialExtensionUpdates.Asset(name,badHash,java.net.URI.create("https://example.invalid/bad"))),bad)));
                assertEquals(nextHash,ExtensionHost.digest(old));
                assertEquals(nextHash,ExtensionProfiles.open(dir).enabled("Copy").get(name));
                assertNotNull(editor.actions.get("extension.updatefixture.hello"));
            }finally{editor.dispose();}
            return null;
        });
        SwingUtilities.invokeAndWait(check);check.get();
    }
    @Test void rejectsTamperedStageAfterProviderShutdownAndRetainsPreviousActivation(@TempDir Path root)throws Exception{
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        Assumptions.assumeTrue(ToolProvider.getSystemJavaCompiler()!=null);
        Path dir=Files.createDirectory(root.resolve("extensions"));
        String name="frame-python-lsp-1.0-SNAPSHOT.jar";
        Path old=buildUpdateFixture(root,dir.resolve(name),"old",false,
                "public void close(){String p=System.getProperty(\"frame.test.update.stage\"); if(p!=null)try{java.nio.file.Files.writeString(java.nio.file.Path.of(p),\"changed\",java.nio.file.StandardOpenOption.APPEND);}catch(java.io.IOException ex){throw new RuntimeException(ex);}}");
        Path next=buildUpdateFixture(root,root.resolve("new.tmp"),"new",false);
        String oldHash=ExtensionHost.digest(old),nextHash=ExtensionHost.digest(next);
        var candidate=new OfficialExtensionUpdates.Staged(new OfficialExtensionUpdates.Update(name,oldHash,
               new OfficialExtensionUpdates.Asset(name,nextHash,java.net.URI.create("https://example.invalid/new"))),next);
        assertFalse(OfficialExtensionUpdates.compatibleUpdate(old,next,new OfficialExtensionUpdates.Asset("frame-go-lsp-1.0-SNAPSHOT.jar",nextHash,java.net.URI.create("https://example.invalid/wrong"))));
        FutureTask<Void> check=new FutureTask<>(()->{
            var editor=new Editor(new String[0]);editor.config.settings.data().put("autoUpdateExtensions",false);
            try(var host=new ExtensionHost(editor,dir)){
                host.start();host.enableExtension(name);
                assertEquals("Enabled",host.extensionStatus(name));
                System.setProperty("frame.test.update.stage",next.toString());
                try{assertThrows(java.io.IOException.class,()->host.applyOfficialUpdate(candidate));}
                finally{System.clearProperty("frame.test.update.stage");}
                assertNotEquals(nextHash,ExtensionHost.digest(next),"Fixture must actually change staged bytes during shutdown");
                assertEquals(oldHash,ExtensionHost.digest(old));
                assertEquals(oldHash,ExtensionProfiles.open(dir).enabled().get(name));
                assertEquals("Enabled",host.extensionStatus(name));
                editor.open(null);editor.actions.get("extension.updatefixture.hello").actionPerformed(null);
                assertEquals("old",editor.current().area.getText());
                try(var files=Files.list(dir)){assertFalse(files.anyMatch(p->p.getFileName().toString().startsWith(".official-backup-")));}
            }finally{editor.dispose();}
            return null;
        });SwingUtilities.invokeAndWait(check);check.get();
    }

    private static Path buildUpdateFixture(Path root,Path output,String marker,boolean fail)throws Exception{
        return buildUpdateFixture(root,output,marker,fail,"");
    }
    private static Path buildUpdateFixture(Path root,Path output,String marker,boolean fail,String closeMethod)throws Exception{
        Path source=Files.writeString(root.resolve("UpdateFixture.java"),"package sample; import ch.framedev.extensions.*; public class UpdateFixture implements FrameExtension {public String id(){return \"updatefixture\";} public String name(){return \"Update fixture\";} public void activate(ExtensionContext c){"+(fail?"throw new IllegalStateException(\"bad update\");":"c.registerCommand(\"hello\",\"Hello\",()->c.replaceSelection(\""+marker+"\"));")+"}"+closeMethod+"}");
        Path classes=Files.createDirectory(root.resolve("classes-"+marker));
        assertEquals(0,ToolProvider.getSystemJavaCompiler().run(null,null,null,"--release","25","-cp",System.getProperty("java.class.path"),"-d",classes.toString(),source.toString()));
        try(var jar=new JarOutputStream(Files.newOutputStream(output))){
            jar.putNextEntry(new JarEntry("sample/UpdateFixture.class"));Files.copy(classes.resolve("sample/UpdateFixture.class"),jar);jar.closeEntry();
            jar.putNextEntry(new JarEntry("META-INF/services/ch.framedev.extensions.FrameExtension"));jar.write("sample.UpdateFixture".getBytes(StandardCharsets.UTF_8));jar.closeEntry();
        }
        return output;
    }
    @Test void customWorkbenchApiEditsDocumentStoresSettingsAndRemovesOwnedPanel(@TempDir Path root)throws Exception{
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        var compiler=ToolProvider.getSystemJavaCompiler();Assumptions.assumeTrue(compiler!=null);
        Path source=Files.writeString(root.resolve("WorkbenchApi.java"),"""
            package sample;
            import ch.framedev.extensions.*;
            import javax.swing.*;
            public class WorkbenchApi implements FrameExtension {
                public String id(){return "workbench-fixture";}
                public String name(){return "Workbench fixture";}
                public void activate(ExtensionContext c){
                    c.registerProvisioner("setup","Fixture installer",()->{
                        if(SwingUtilities.isEventDispatchThread())throw new AssertionError("EDT");
                        c.writeSetting("installed","yes");
                    });
                    c.registerCommand("install","Install",()->c.requestProvisioning("setup"));
                    c.registerCommand("edit","Edit",()->{
                        var d=c.activeDocument().orElseThrow();
                        if(c.openDocuments().isEmpty())throw new AssertionError("Missing open documents");
                        if(!c.editDocument(d.id(),d.revision(),0,0,"hello"))throw new AssertionError("Edit rejected");
                        if(c.editDocument(d.id(),d.revision(),0,0,"unexpected"))throw new AssertionError("Stale revision accepted");
                        try {
                            c.writeSetting("test","saved");
                            if(!"saved".equals(c.readSetting("test").orElseThrow()))throw new AssertionError("Settings");
                        }catch(java.io.IOException error){throw new IllegalStateException(error);}
                        c.showToolPanel("work","Workbench tab",new JPanel());
                        c.notifyUser("Done","Works",false,null,null);
                    });
                }
            }
            """);
        Path directory=Files.createDirectory(root.resolve("extensions")),classes=Files.createDirectory(root.resolve("classes"));
        assertEquals(0,compiler.run(null,null,null,"--release","25","-cp",System.getProperty("java.class.path"),"-d",classes.toString(),source.toString()));
        Path jarPath=directory.resolve("workbench.jar");
        try(var jar=new JarOutputStream(Files.newOutputStream(jarPath))){
            jar.putNextEntry(new JarEntry("sample/WorkbenchApi.class"));Files.copy(classes.resolve("sample/WorkbenchApi.class"),jar);jar.closeEntry();
            jar.putNextEntry(new JarEntry("META-INF/services/ch.framedev.extensions.FrameExtension"));jar.write("sample.WorkbenchApi".getBytes(StandardCharsets.UTF_8));jar.closeEntry();
        }
        FutureTask<Void> task=new FutureTask<>(()->{
            var editor=new Editor(new String[0]);
            editor.setVisible(true);
            try(var host=new ExtensionHost(editor,directory)){
                host.start();host.enableExtension("workbench.jar");editor.open(null);
                editor.actions.get("extension.workbench-fixture.edit").actionPerformed(null);
                assertEquals("hello",editor.current().area.getText());
                assertTrue(editor.terminals.hasToolTabs());
                Path data=Yaml.HOME.resolve("extension-data").resolve(java.util.UUID.nameUUIDFromBytes("workbench-fixture".getBytes(StandardCharsets.UTF_8)).toString());
                assertEquals("saved",Files.readString(data.resolve("test.txt")));
                host.disableExtension("workbench.jar");
                assertFalse(editor.actions.containsKey("extension.workbench-fixture.edit"));
                assertFalse(editor.terminals.hasToolTabs());
            }finally{editor.dispose();}
            return null;
        });
        SwingUtilities.invokeAndWait(task);task.get();
    }
}
