package ch.framedev.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class PropertiesServerMigrationTest {
    @Test void migrationPreservesCommentsOverridesAndLaterRemoval(@TempDir Path home)throws Exception{
        var file=home.resolve("servers.yml");
        var old="# custom configuration\njava: [custom-jdt]\n";
        Files.writeString(file,old);
        Yaml.installPropertiesServerDefault(home);
        assertEquals(old+"properties: [frame-properties-lsp]\n",Files.readString(file));
        assertEquals(List.of("custom-jdt"),Yaml.read(file).list("java"));
        Files.writeString(file,old);
        Yaml.installPropertiesServerDefault(home);
        assertEquals(old,Files.readString(file),"Explicit later removal must persist");
        var second=Files.createDirectory(home.resolve("custom"));
        var custom="properties: [my-custom-server, --stdio]\n";
        Files.writeString(second.resolve("servers.yml"),custom);
        Yaml.installPropertiesServerDefault(second);
        assertEquals(custom,Files.readString(second.resolve("servers.yml")));
    }
}