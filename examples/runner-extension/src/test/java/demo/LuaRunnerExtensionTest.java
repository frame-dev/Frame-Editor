package demo;

import ch.framedev.extensions.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import static org.junit.jupiter.api.Assertions.*;

class LuaRunnerExtensionTest {
    private static ProjectRunner.Tools tools(Path lua,Path luac,boolean cancelled) {
        return new ProjectRunner.Tools() {
            public Path executable(String name){return name.equals("luac")?luac:lua;}
            public Path pythonInterpreter(Path project,Path source){throw new UnsupportedOperationException();}
            public boolean cancelled(){return cancelled;}
        };
    }

    @Test void serviceMetadataAndSupportedModes() throws Exception {
        try(var extension=ServiceLoader.load(FrameExtension.class).stream().map(ServiceLoader.Provider::get)
                .filter(e->e.id().equals("demo.lua-runner")).findFirst().orElseThrow()){
            var metadata=new Properties();
            try(var in=LuaRunnerExtension.class.getResourceAsStream("/META-INF/frame-editor/extension.properties")){
                assertNotNull(in);metadata.load(in);
            }
            assertEquals(extension.id(),metadata.getProperty("id"));
            assertEquals("1.1.0",metadata.getProperty("version"));
            assertEquals("1.0.3",metadata.getProperty("minFrameVersion"));
            var context=new TestContext();extension.activate(context);
            assertEquals("lua",context.language);
            assertEquals("Sample Lua Runner",context.runnerTitle);
            assertEquals(Set.of(ProjectRunner.Mode.RUN,ProjectRunner.Mode.BUILD),context.modes);
            assertNotNull(context.runner);
        }
    }

    @Test void runnerPlansPreserveArgumentsEnvironmentAndWorkingDirectory(@TempDir Path root) throws Exception {
        Path source=Files.writeString(root.resolve("main.lua"),"print('hello')");
        Path lua=root.resolve("lua binary"),luac=root.resolve("luac binary"),cwd=Files.createDirectory(root.resolve("other directory"));
        var context=new TestContext();new LuaRunnerExtension().activate(context);
        var arguments=List.of("with spaces","a;b");var env=Map.of("FRAME_EXAMPLE","value");
        var run=new ProjectRunner.Request(ProjectRunner.Mode.RUN,root,source,"lua","",arguments,env,cwd);
        var build=new ProjectRunner.Request(ProjectRunner.Mode.BUILD,root,source,"lua","",arguments,env,null);
        var command=context.runner.prepare(run,tools(lua,luac,false)).commands().getFirst();
        assertEquals(cwd,command.directory());
        assertEquals(List.of(lua.toString(),source.toString(),"with spaces","a;b"),command.arguments());
        assertEquals(env,command.environment());
        var syntax=context.runner.prepare(build,tools(lua,luac,false)).commands().getFirst();
        assertEquals(root,syntax.directory());
        assertEquals(List.of(luac.toString(),"-p",source.toString()),syntax.arguments());
        assertThrows(InterruptedException.class,()->context.runner.prepare(run,tools(lua,luac,true)));
    }

    @Test void contributesTemplatesAndParsesCompilerDiagnostics(@TempDir Path root)throws Exception{
        var context=new TestContext();new LuaRunnerExtension().activate(context);
        var descriptor=context.runner.descriptor();
        assertEquals(List.of("*.lua","*.rockspec"),descriptor.projectTypes().getFirst().markers());
        assertEquals(List.of("hello"),descriptor.templates().getFirst().arguments());
        var request=new ProjectRunner.Request(ProjectRunner.Mode.BUILD,root,root.resolve("main.lua"),"lua","",List.of(),Map.of(),null);
        var events=context.runner.onEvent(new ProjectRunner.Event(request,ProjectRunner.Phase.OUTPUT,"luac: main.lua:3: unexpected symbol",null));
        assertEquals(1,events.size());assertEquals(3,events.getFirst().line());assertEquals(1,events.getFirst().column());assertEquals(Path.of("main.lua"),events.getFirst().file());
        assertTrue(context.runner.onEvent(new ProjectRunner.Event(request,ProjectRunner.Phase.FINISHED,"",0)).isEmpty());
    }
    @Test
    @EnabledIfSystemProperty(named="frame.example.lua.integration",matches="true")
    void runsActualLuaAndChecksSyntax(@TempDir Path root) throws Exception {
        Path lua=executable("lua"),luac=executable("luac");
        Path source=Files.writeString(root.resolve("main.lua"),"print('FRAME_LUA_TEST:' .. arg[1])\n");
        var context=new TestContext();new LuaRunnerExtension().activate(context);
        var run=new ProjectRunner.Request(ProjectRunner.Mode.RUN,root,source,"lua","",List.of("hello world"),Map.of(),null);
        var build=new ProjectRunner.Request(ProjectRunner.Mode.BUILD,root,source,"lua","",List.of(),Map.of(),null);
        assertTrue(execute(context.runner.prepare(run,tools(lua,luac,false))).contains("FRAME_LUA_TEST:hello world"));
        execute(context.runner.prepare(build,tools(lua,luac,false)));
        Files.writeString(source,"function invalid(");
        assertThrows(AssertionError.class,()->execute(context.runner.prepare(build,tools(lua,luac,false))));
    }

    private static Path executable(String name) {
        String explicit=System.getenv("FRAME_EXAMPLE_"+name.toUpperCase(Locale.ROOT));
        if(explicit!=null&&!explicit.isBlank()) {
            Path candidate=Path.of(explicit).toAbsolutePath();
            if(Files.isRegularFile(candidate)&&Files.isExecutable(candidate))return candidate;
            throw new AssertionError("Configured executable is missing: "+candidate);
        }
        boolean windows=System.getProperty("os.name").startsWith("Windows");
        for(String entry:System.getenv().getOrDefault("PATH","").split(java.util.regex.Pattern.quote(java.io.File.pathSeparator))){
            if(entry.isBlank())continue;
            Path candidate=Path.of(entry).resolve(name+(windows?".exe":"")).toAbsolutePath();
            if(Files.isRegularFile(candidate)&&Files.isExecutable(candidate))return candidate;
        }
        throw new AssertionError("Install "+name+" or set FRAME_EXAMPLE_"+name.toUpperCase(Locale.ROOT));
    }

    private static String execute(ProjectRunner.Plan plan) throws Exception {
        var command=plan.commands().getFirst();
        var builder=new ProcessBuilder(command.arguments()).directory(command.directory().toFile()).redirectErrorStream(true);
        builder.environment().putAll(command.environment());
        var child=builder.start();
        try {
            assertTrue(child.waitFor(10,TimeUnit.SECONDS),"Lua fixture timed out");
            String output=new String(child.getInputStream().readAllBytes(),java.nio.charset.StandardCharsets.UTF_8);
            assertEquals(0,child.exitValue(),output);
            return output;
        } finally {if(child.isAlive())child.destroyForcibly();}
    }
}
