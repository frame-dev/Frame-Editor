package ch.framedev.extensions.cpp;
import ch.framedev.extensions.*;
import java.util.List;
public final class LanguageExtension implements FrameExtension {
    public String id(){return "frame.cpp";}
    public String name(){return "Cpp Language Support";}
    public void activate(ExtensionContext context) {
        context.registerProjectRunner("c","C / CMake",java.util.EnumSet.allOf(ProjectRunner.Mode.class),new NativeRunner());
        context.registerProjectRunner("cpp","C++ / CMake",java.util.EnumSet.allOf(ProjectRunner.Mode.class),new NativeRunner());
        context.registerProjectTestRunner("ctest-c","c","CMake C tests (CTest)",NativeRunner::tests);
        context.registerProjectTestRunner("ctest-cpp","cpp","CMake C++ tests (CTest)",NativeRunner::tests);
        context.registerLanguageServer("c",List.of("clangd"));
        context.registerCommand("install-c","Install or configure c server",()->context.openLanguageExtensions("c"));
        context.registerLanguageServer("cpp",List.of("clangd"));
        context.registerCommand("install-cpp","Install or configure cpp server",()->context.openLanguageExtensions("cpp"));
    }
}
