package ch.framedev.editor;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import static org.junit.jupiter.api.Assertions.*;
class NativeProjectWorkspaceTest {
 @Test void choosesNestedCsharpAndSwiftProjects(@TempDir Path root)throws Exception {
    Path cs=Files.createDirectories(root.resolve("fixtures/csharp"));
    Files.writeString(cs.resolve("Demo.csproj"),"<Project/>");
    Path cf=Files.writeString(cs.resolve("Program.cs"),"class Demo {}");
    assertEquals(cs,LanguageServers.nativeProjectWorkspace(cf,root,"csharp"));
    Path nested=Files.createDirectories(cs.resolve("sub"));
    Path inner=Files.writeString(nested.resolve("File.cs"),"class File {}");
    assertEquals(cs,LanguageServers.nativeProjectWorkspace(inner,nested,"csharp"));
    Path swift=Files.createDirectories(root.resolve("fixtures/swift"));
    Files.writeString(swift.resolve("Package.swift"),"// package");
    Path sf=Files.writeString(Files.createDirectories(swift.resolve("Sources/Demo")).resolve("Demo.swift"),"struct Demo {}");
    assertEquals(swift,LanguageServers.nativeProjectWorkspace(sf,root,"swift"));
    Files.writeString(root.resolve("Demo.sln"),"");
    assertEquals(root,LanguageServers.nativeProjectWorkspace(cf,root,"csharp"));
 }
}
