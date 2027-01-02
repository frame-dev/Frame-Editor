package example.frame;
import ch.framedev.extensions.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.lang.reflect.Proxy;
import java.nio.file.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class NotesExtensionTest {
    @Test void actualServiceRegistersTypedContributionsAndNoCommandsExecute()throws Exception{
        var calls=new LinkedHashMap<String,List<Object[]>>();
        var context=(ExtensionContext)Proxy.newProxyInstance(ExtensionContext.class.getClassLoader(),new Class<?>[]{ExtensionContext.class},(proxy,method,args)->{
            if(!method.getName().startsWith("register")&&!method.getName().equals("onWorkspaceEvent"))
                throw new AssertionError("Unexpected activation action "+method.getName());
            calls.computeIfAbsent(method.getName(),k->new ArrayList<>()).add(args);return null;
        });
        var extension=ServiceLoader.load(FrameExtension.class).findFirst().orElseThrow();
        assertEquals("example.frame.notes",extension.id());extension.activate(context);
        assertEquals(3,calls.get("registerCommand").size());
        var schema=(ExtensionSettingsSchema)calls.get("registerSettingsSchema").getFirst()[0];
        assertEquals(1,schema.version());assertEquals(List.of(NotesExtension.COUNT_EVENTS,NotesExtension.MAX_LABEL),schema.fields());
        assertEquals("sdknotes",calls.get("registerLanguageServer").getFirst()[0]);
        assertTrue(((List<?>)calls.get("registerLanguageServer").getFirst()[1]).contains(NotesLanguageServer.class.getName()));
        assertEquals("sdknotes",calls.get("registerProjectRunner").getFirst()[0]);
        assertNotNull(calls.get("onWorkspaceEvent"));assertNotNull(calls.get("registerProjectTask"));
        var formatter=(ExtensionContext.Formatter)calls.get("registerFormatter").getFirst()[2];
        assertEquals("note hi\r\n\nreview now\r",formatter.format("note hi  \r\n\t\nreview now\t\r",4));
        extension.close();
    }
    @Test void realPrefixCompletionAndOfflineChecker(){
        assertEquals(List.of("review"),NotesLanguageServer.suggestions("note hi\nre",1,2));
        assertEquals(List.of(),NotesLanguageServer.suggestions("note hi",0,7));
        assertEquals(2,NotesChecker.check("# Sample\nnote hello\nreview later\n"));
        assertThrows(IllegalArgumentException.class,()->NotesChecker.check("unknown hi"));
        var server=new NotesLanguageServer();var caps=server.initialize(new org.eclipse.lsp4j.InitializeParams()).join().getCapabilities();
        assertNotNull(caps.getCompletionProvider());assertNull(caps.getDefinitionProvider());assertNull(caps.getDocumentFormattingProvider());
    }
    @Test void runtimePlanUsesExplicitProjectFileAndCancellation(@TempDir Path project)throws Exception{
        Path note=Files.writeString(project.resolve("demo.sdknotes"),"note hello");
        var request=new ProjectRunner.Request(ProjectRunner.Mode.RUN,project,note,"sdknotes","",List.of(),Map.of(),null);
        var runner=NotesExtension.runner();
        var tools=new ProjectRunner.Tools(){
            public Path executable(String name){throw new AssertionError("Uses the current JDK");}
            public Path pythonInterpreter(Path p,Path s){throw new AssertionError("No Python dependency");}
            public boolean cancelled(){return false;}
        };
        var command=runner.prepare(request,tools).commands().getFirst();assertEquals(project,command.directory());
        assertTrue(command.arguments().contains(NotesChecker.class.getName()));assertEquals(note.toString(),command.arguments().getLast());
        assertTrue(command.environment().isEmpty());
    }
}