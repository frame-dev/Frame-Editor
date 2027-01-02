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
 @Test void compiledWorkspaceAndDatabaseSelection(@TempDir Path root)throws Exception {
    Path cmake=Files.createDirectories(root.resolve("cpp"));
    Files.writeString(cmake.resolve("CMakeLists.txt"),"project(demo)");
    Path nested=Files.createDirectories(cmake.resolve("src/nested"));
    Path cf=Files.writeString(nested.resolve("main.cpp"),"int main(){}");
    assertEquals(cmake,LanguageServers.nativeProjectWorkspace(cf,root,"cpp"));
    Path db=Files.createDirectories(cmake.resolve("build/frame-editor"));
    Files.writeString(db.resolve("compile_commands.json"),"[]");
    assertEquals(cmake,LanguageServers.nativeProjectWorkspace(cf,root,"cpp"));
    assertEquals(java.util.List.of("clangd","--compile-commands-dir="+db),LanguageServers.clangdProjectCommand(java.util.List.of("clangd"),cmake));
    assertEquals(java.util.List.of("clangd","--compile-commands-dir=custom"),LanguageServers.clangdProjectCommand(java.util.List.of("clangd","--compile-commands-dir=custom"),cmake));
    assertEquals(java.util.List.of("custom-wrapper"),LanguageServers.clangdProjectCommand(java.util.List.of("custom-wrapper"),cmake));
    Files.writeString(cmake.resolve("compile_commands.json"),"[]");
    assertEquals(java.util.List.of("clangd"),LanguageServers.clangdProjectCommand(java.util.List.of("clangd"),cmake));
    Path gradle=Files.createDirectories(root.resolve("kotlin"));
    Files.writeString(gradle.resolve("settings.gradle.kts"),"include(\":app\")");
    Path app=Files.createDirectories(gradle.resolve("app"));
    Files.writeString(app.resolve("build.gradle.kts"),"plugins {}");
    Path kt=Files.writeString(Files.createDirectories(app.resolve("src/main/kotlin")).resolve("Main.kt"),"fun main() {}");
    assertEquals(gradle,LanguageServers.nativeProjectWorkspace(kt,root,"kotlin"));
    assertEquals(app,LanguageServers.nativeProjectWorkspace(kt,app,"kotlin"),"Explicit nested workspace boundary must be respected");
    for(String[] fixture:new String[][]{{"rust","Cargo.toml","main.rs"},{"go","go.mod","main.go"},{"dart","pubspec.yaml","main.dart"},{"zig","build.zig","main.zig"}}){
        Path model=Files.createDirectories(root.resolve(fixture[0]));
        Files.writeString(model.resolve(fixture[1]),"");
        Path src=Files.writeString(Files.createDirectories(model.resolve("src")).resolve(fixture[2]),"");
        assertEquals(model,LanguageServers.nativeProjectWorkspace(src,root,fixture[0]));
    }
 }
}