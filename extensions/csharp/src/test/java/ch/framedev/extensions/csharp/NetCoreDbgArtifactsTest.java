package ch.framedev.extensions.csharp;
import ch.framedev.extensions.ExtensionContext;
import ch.framedev.extensions.ProjectRunner;
import java.lang.reflect.Proxy;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class NetCoreDbgArtifactsTest {
    @TempDir Path root;
    @Test void exactPlatformPins() {
        var win = NetCoreDbgArtifacts.ALL.stream().filter(a -> a.os().equals("windows")).findFirst().orElseThrow();
        assertEquals("x64", win.arch());
        assertEquals("https://github.com/Samsung/netcoredbg/releases/download/3.1.2-1054/netcoredbg-win64.zip", win.url());
        assertEquals("09b4385fd556014a8a96df7a368d4937f4fc9e06f031365d41a288aabd2d78f9", win.sha256());
        assertEquals("netcoredbg/netcoredbg.exe", win.executable());
        assertEquals(4, NetCoreDbgArtifacts.ALL.size());
        for (var a: NetCoreDbgArtifacts.ALL) {
            if (a.os().equals("linux")) assertTrue(a.url().contains("/3.1.3-1062/"));
            if (a.os().equals("macos")) assertTrue(a.url().contains("/3.2.0-1092/"));
        }
    }
    @Test void explicitOverrideWinsWithoutProvision() throws Exception {
        var calls = new AtomicInteger();
        var debugger = Files.writeString(root.resolve("configured-debugger"), "existing-user-binary");
        var runner = new DotnetRunner(context(calls, root.resolve("managed")));
        var plan = runner.prepare(request(), tools(debugger, false));
        assertEquals(debugger.toString(), plan.commands().getLast().arguments().getFirst());
        assertEquals("--interpreter=cli", plan.commands().getLast().arguments().get(1));
        assertEquals(0, calls.get());
        assertEquals("existing-user-binary", Files.readString(debugger));
    }
    @Test void missingDebuggerProvisionsPinnedArtifactsOnly() throws Exception {
        var calls = new AtomicInteger();
        var managed = root.resolve("managed-debugger");
        var runner = new DotnetRunner(context(calls, managed));
        var request = request();
        assertEquals(managed.toString(), runner.prepare(request, tools(null, false)).commands().getLast().arguments().getFirst());
        assertEquals(1, calls.get());
        assertThrows(InterruptedException.class, () -> runner.prepare(request, tools(null, true)));
        assertEquals(1, calls.get());
    }
    private ProjectRunner.Request request() throws Exception {
        Files.writeString(root.resolve("Probe.csproj"), "<Project/>");
        var source = Files.writeString(root.resolve("Program.cs"), "class Probe {}");
        return new ProjectRunner.Request(ProjectRunner.Mode.DEBUG, root, source, "csharp", "", List.of(), Map.of(), root);
    }
    private ExtensionContext context(AtomicInteger calls, Path managed) {
        return (ExtensionContext) Proxy.newProxyInstance(ExtensionContext.class.getClassLoader(),new Class<?>[]{ExtensionContext.class}, (proxy, method, args) -> {
            assertEquals("installManagedTool", method.getName());
            assertEquals("netcoredbg", args[0]);
            assertEquals(NetCoreDbgArtifacts.ALL, args[1]);
            calls.incrementAndGet();
            return managed;
        });
    }
    private ProjectRunner.Tools tools(Path debugger, boolean cancelled) {
        return new ProjectRunner.Tools() {
            public Path executable(String name) throws java.io.IOException {
                if (name.equals("dotnet")) return root.resolve("dotnet");
                if (debugger != null) return debugger;
                throw new NoSuchFileException(name);
            }
            public Path pythonInterpreter(Path project, Path source) { throw new UnsupportedOperationException(); }
            public boolean cancelled() { return cancelled; }
        };
    }
}
