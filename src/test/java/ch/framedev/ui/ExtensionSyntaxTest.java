package ch.framedev.ui;

import ch.framedev.config.Yaml;
import ch.framedev.extensions.ExtensionContext;
import ch.framedev.syntax.Language;
import org.fife.ui.rsyntaxtextarea.TokenTypes;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

import javax.swing.SwingUtilities;
import javax.tools.ToolProvider;
import java.awt.GraphicsEnvironment;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.FutureTask;
import java.util.jar.*;
import static org.junit.jupiter.api.Assertions.*;

class ExtensionSyntaxTest {
    @TempDir static Path home;
    @BeforeAll static void configure() throws Exception {
        String old=System.getProperty("user.home");
        try {
            System.setProperty("user.home",home.toString());
            Yaml.install();
            Path settings=Yaml.HOME.resolve("settings.yml");
            Files.writeString(settings,Files.readString(settings)
                    .replace("autoUpdateLanguageServers: true","autoUpdateLanguageServers: false")
                    .replace("languageServers: true","languageServers: false")
                    .replace("autoUpdateExtensions: true","autoUpdateExtensions: false"));
        } finally { System.setProperty("user.home",old); }
    }

    @Test void syntaxMethodIsAdditiveAndRejectsInvalidExtensionDefinitions() throws Exception {
        assertTrue(ExtensionContext.class.getMethod("registerSyntax",String.class).isDefault());
        var good=Language.fromExtensionYaml("name: Custom\nextensions: [Demo, DEMO2]\nkeywords: [begin]\nrules:\n  number: '[0-9]+'\n");
        assertEquals(List.of("demo","demo2"),good.extensions());
        assertTrue(good.keywords().contains("begin"));
        assertThrows(UnsupportedOperationException.class,()->good.rules().clear());
        for(String bad:List.of(
                "name: Bad\nextensions: []",
                "name: Bad\nextensions: ['*']",
                "name: Bad\nextensions: ['../demo']",
                "name: Bad\nextensions: [demo, DEMO]",
                "name: Bad\nextensions: [bad]\nrules:\n  number: '['",
                "name: Bad\nextensions: [bad]\nunknown: true"))
            assertThrows(IllegalArgumentException.class,()->Language.fromExtensionYaml(bad),bad);
    }

    @Test void realExtensionJarRegistrationRefreshesDirtyOpenTabsAndRestoresPrecedence(@TempDir Path root) throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        Assumptions.assumeTrue(ToolProvider.getSystemJavaCompiler()!=null);
        Path folder=Yaml.HOME.resolve("languages");
        Path user=Files.writeString(folder.resolve("user-owned.yml"),
                "name: User syntax\nextensions: [owned]\nkeywords: [user]\n");
        byte[] original=Files.readAllBytes(user);
        Path directory=Files.createDirectories(Yaml.HOME.resolve("extensions"));
        Path b=build(root,directory,"b.jar","beta",
                "name: Beta language\nextensions: [framefixture, owned]\nkeywords: [begin]\nrules:\n  number: '[0-9]+'\n",false);
        Path a=build(root,directory,"a.jar","alpha",
                "name: Alpha language\nextensions: [framefixture, owned]\nkeywords: [begin]\nrules:\n  keyword: 'begin'\n",false);
        build(root,directory,"broken.jar","broken",
                "name: Failed syntax\nextensions: [failedfixture]\nkeywords: [begin]\n",true);
        Path file=Files.writeString(root.resolve("main.framefixture"),"begin 123");
        Path owned=Files.writeString(root.resolve("explicit.owned"),"user");
        FutureTask<Void> task=new FutureTask<>(()->{
            var editor=new Editor(new String[0]);
            try {
                var field=Editor.class.getDeclaredField("extensions");field.setAccessible(true);
                var host=(ExtensionHost)field.get(editor);
                editor.open(owned);var ownedTab=editor.current();
                editor.open(file);var tab=editor.current();
                String baseline=tab.language;
                assertNotEquals("Beta language",baseline);
                tab.area.append(" dirty");
                assertTrue(tab.dirty);
                host.enableExtension(b.getFileName().toString());
                assertEquals("Beta language",tab.language);
                assertEquals("User syntax",ownedTab.language);
                assertEquals(TokenTypes.RESERVED_WORD,tab.area.getTokenListForLine(0).getType());
                assertTrue(tab.keywords.contains("begin"));
                host.enableExtension(a.getFileName().toString()); // Enable order must not choose the winner.
                assertEquals("Alpha language",tab.language);
                editor.reload(); // Replace Config; the enabled extension syntax must be re-applied.
                assertEquals("Alpha language",tab.language);
                assertEquals("User syntax",ownedTab.language);
                assertEquals("begin 123 dirty",tab.area.getText());
                assertTrue(tab.dirty);
                host.enableExtension("broken.jar");
                assertEquals("Needs review",host.extensionStatus("broken.jar"));
                assertFalse(editor.config.languages.containsKey("failedfixture"));
                host.createProfile("No syntax extensions",false);
                assertEquals(baseline,tab.language);
                assertFalse(editor.config.languages.containsKey("framefixture"));
                host.selectProfile("Default");
                assertEquals("Alpha language",tab.language);
                host.uninstallExtension("a.jar");
                assertFalse(Files.exists(a));
                assertEquals("Beta language",tab.language);
                host.disableExtension("b.jar");
                assertEquals(baseline,tab.language);
                assertFalse(editor.config.languages.containsKey("framefixture"));
                assertEquals("User syntax",ownedTab.language);
                assertEquals("begin 123 dirty",tab.area.getText());
                assertTrue(tab.dirty);
                assertArrayEquals(original,Files.readAllBytes(user));
                try(var files=Files.list(folder)){
                    assertFalse(files.anyMatch(path->path.getFileName().toString().contains("fixture")),
                            "Extension contributions must never be persisted as user YAML");
                }
            } finally { editor.dispose(); }
            return null;
        });
        SwingUtilities.invokeAndWait(task);task.get();
    }

    private static Path build(Path root,Path directory,String filename,String id,String yaml,boolean fail)throws Exception {
        Path work=Files.createDirectory(root.resolve(id));
        String payload=Base64.getEncoder().encodeToString(yaml.getBytes(StandardCharsets.UTF_8));
        String source="package sample; import ch.framedev.extensions.*; public final class SyntaxPlugin implements FrameExtension {"
                +" public String id(){return \""+id+"\";} public String name(){return \"Syntax fixture\";}"
                +" public void activate(ExtensionContext context){ context.registerSyntax(new String(java.util.Base64.getDecoder().decode(\""
                +payload+"\"),java.nio.charset.StandardCharsets.UTF_8));"
                +(fail?"throw new IllegalStateException(\"fixture activation failed\");":"")+"}}";
        Path file=Files.writeString(work.resolve("SyntaxPlugin.java"),source);
        Path classes=Files.createDirectory(work.resolve("classes"));
        assertEquals(0,ToolProvider.getSystemJavaCompiler().run(null,null,null,"--release","25","-cp",
                System.getProperty("java.class.path"),"-d",classes.toString(),file.toString()));
        Path jar=directory.resolve(filename);
        try(var archive=new JarOutputStream(Files.newOutputStream(jar))){
            archive.putNextEntry(new JarEntry("sample/SyntaxPlugin.class"));Files.copy(classes.resolve("sample/SyntaxPlugin.class"),archive);archive.closeEntry();
            archive.putNextEntry(new JarEntry("META-INF/services/ch.framedev.extensions.FrameExtension"));
            archive.write("sample.SyntaxPlugin".getBytes(StandardCharsets.UTF_8));archive.closeEntry();
        }
        return jar;
    }
}
