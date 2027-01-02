package ch.framedev.ui;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import javax.tools.ToolProvider;
import java.nio.file.*;
import java.io.*;
import java.util.jar.*;
import static org.junit.jupiter.api.Assertions.*;

class ExtensionJarValidatorTest {
    @TempDir Path dir;
    static final String MANIFEST="id=fixture.validator\nversion=1.0.0\nauthor=Fixture\nminFrameVersion=1.0.0\nmaxFrameVersion=2.0.0\nminApiVersion=1\nmaxApiVersion=2\n";
    Path fixture(String metadata,String service,String extra,boolean compiled)throws Exception {
        Path jar=Files.createTempFile(dir,"test-",".jar");
        Path source=dir.resolve("Plugin.java");
        Files.writeString(source,"package fixture; public class Plugin implements ch.framedev.extensions.FrameExtension { static { System.setProperty(\"fixture.validator.loaded\",\"yes\"); } public String id(){return \"fixture.validator\";} public String name(){return \"Validator\";} public void activate(ch.framedev.extensions.ExtensionContext context){} }");
        assertEquals(0,ToolProvider.getSystemJavaCompiler().run(null,null,null,"--release","25","-cp",System.getProperty("java.class.path"),"-d",dir.toString(),source.toString()));
        try(var out=new JarOutputStream(Files.newOutputStream(jar))) {
            if(metadata!=null)entry(out,ExtensionMetadata.RESOURCE,metadata.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            if(service!=null)entry(out,ExtensionJarValidator.SERVICE,service.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            if(compiled)entry(out,"fixture/Plugin.class",Files.readAllBytes(dir.resolve("fixture/Plugin.class")));
            if(extra!=null)entry(out,extra,new byte[]{1,2,3});
        }
        return jar;
    }
    static void entry(JarOutputStream out,String name,byte[] bytes)throws IOException {out.putNextEntry(new JarEntry(name));out.write(bytes);out.closeEntry();}
    @Test void genuineProviderValidatedAndInstalledWithoutExecutionOrTrust()throws Exception {
        System.clearProperty("fixture.validator.loaded");
        Path source=fixture(MANIFEST+"dependencies=other:1.0.0:2.0.0\noptionalDependencies=optional:0.0.1:1.0.0\n","# provider\nfixture.Plugin\n",null,true);
        var inspected=ExtensionJarValidator.inspect(source);assertEquals("fixture.validator",inspected.metadata().id());assertEquals(2,inspected.dependencies().size());
        Path installed=dir.resolve("installed.jar");assertEquals(inspected,ExtensionJarValidator.install(source,installed));assertArrayEquals(Files.readAllBytes(source),Files.readAllBytes(installed));
        assertThrows(IOException.class,()->ExtensionJarValidator.install(source,installed));assertNull(System.getProperty("fixture.validator.loaded"));
        assertTrue(ExtensionJarValidator.inspect(fixture(null,"fixture.Plugin",null,true)).report().contains("Legacy API 1"));
    }
    @Test void rejectsBadIdentityVersionCompatibilityCapabilitiesAndDependencies()throws Exception {
        for(String manifest:new String[]{MANIFEST.replace("1.0.0\nauthor","nonsense\nauthor"),MANIFEST.replace("id=fixture.validator","id=!"),MANIFEST.replace("minApiVersion=1","minApiVersion=2"),MANIFEST+"requiresCapabilities=unknown.feature:1\n",MANIFEST+"declaresCapabilities=bad\n",MANIFEST+"dependencies=fixture.validator:1.0.0:2.0.0\n",MANIFEST+"dependencies=other:2.0.0:1.0.0\n",MANIFEST+"dependencies=other:1.0.0:2.0.0\noptionalDependencies=other:1.0.0:3.0.0\n"}) {
            Path bad=fixture(manifest,"fixture.Plugin",null,true);Path destination=dir.resolve("rejected.jar");assertThrows(IOException.class,()->ExtensionJarValidator.install(bad,destination),manifest);assertFalse(Files.exists(destination));
        }
    }
    @Test void rejectsMissingInvalidEntryPointsAndUnsafePackaging()throws Exception {
        assertThrows(IOException.class,()->ExtensionJarValidator.inspect(fixture(MANIFEST,null,null,true)));
        assertThrows(IOException.class,()->ExtensionJarValidator.inspect(fixture(MANIFEST,"fixture.Missing",null,true)));
        assertThrows(IOException.class,()->ExtensionJarValidator.inspect(fixture(MANIFEST,"fixture.Plugin;bad",null,true)));
        assertThrows(IOException.class,()->ExtensionJarValidator.inspect(fixture(MANIFEST,"fixture.Plugin","../outside",true)));
        assertThrows(IOException.class,()->ExtensionJarValidator.inspect(fixture(MANIFEST,"fixture.Plugin","ch/framedev/extensions/FrameExtension.class",true)));
        assertThrows(IOException.class,()->ExtensionJarValidator.inspect(fixture(MANIFEST,"fixture.Plugin","META-INF/versions/25/ch/framedev/extensions/FrameExtension.class",true)));
        assertDoesNotThrow(()->ExtensionJarValidator.inspect(fixture(MANIFEST,"fixture.Plugin","ch/framedev/extensions/python/LanguageExtension.class",true)));
        assertThrows(IOException.class,()->ExtensionJarValidator.inspect(fixture(MANIFEST,"fixture.Plugin","fixture/Plugin.class",false)));
    }
}
