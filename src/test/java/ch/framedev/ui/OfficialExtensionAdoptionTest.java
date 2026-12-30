package ch.framedev.ui;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.util.jar.*;
import static org.junit.jupiter.api.Assertions.*;
class OfficialExtensionAdoptionTest {
    private static Path jar(Path file,String metadata)throws Exception{
        try(var out=new JarOutputStream(Files.newOutputStream(file))){
            if(metadata!=null){out.putNextEntry(new JarEntry(ExtensionMetadata.RESOURCE));out.write(metadata.getBytes(java.nio.charset.StandardCharsets.UTF_8));out.closeEntry();}
        }return file;
    }
    @Test void exactLegacyOnlyAndNoAmbiguousDuplicatesOrSymlinks(@TempDir Path dir)throws Exception{
        String name="frame-csharp-lsp-1.0-SNAPSHOT.jar";
        Path legacy=jar(dir.resolve(name),null);
        assertTrue(OfficialExtensionUpdates.canAdopt(dir,name));
        jar(dir.resolve("custom.jar"),null);
        assertFalse(OfficialExtensionUpdates.canAdopt(dir,"custom.jar"));
        Path versioned=jar(dir.resolve("frame-csharp-lsp-1.1.0.jar"),null);
        assertFalse(OfficialExtensionUpdates.canAdopt(dir,versioned.getFileName().toString()));
        assertFalse(OfficialExtensionUpdates.canAdopt(dir,name));
        Files.delete(versioned);
        assertTrue(OfficialExtensionUpdates.canAdopt(dir,name));
        Files.delete(legacy);
        Path source=jar(dir.resolve("real.jar"),null);
        try{
            Files.createSymbolicLink(legacy,source);
            assertFalse(OfficialExtensionUpdates.canAdopt(dir,name));
        }catch(java.io.IOException|UnsupportedOperationException unavailable){
            // Windows may prohibit symlink creation; remaining assertions still run.
        }
        Files.deleteIfExists(legacy);
        String metadata="id=frame-csharp-lsp\nversion=1.1.0\nauthor=Frame Dev\nminFrameVersion=1.0.2\nmaxFrameVersion=2.0.0\nminApiVersion=1\nmaxApiVersion=2\n";
        jar(legacy,metadata);
        assertFalse(OfficialExtensionUpdates.canAdopt(dir,name));
    }
    @Test void changedHashRejectedBeforeNetwork(@TempDir Path dir)throws Exception{
        String name="frame-csharp-lsp-1.0-SNAPSHOT.jar";
        jar(dir.resolve(name),null);
        assertThrows(java.io.IOException.class,()->OfficialExtensionUpdates.adopt(dir,name,"a".repeat(64)));
    }
}
