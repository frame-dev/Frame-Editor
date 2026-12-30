package ch.framedev.ui;

import ch.framedev.editor.DocumentTab;
import ch.framedev.editor.LanguageServers;
import org.eclipse.lsp4j.*;
import org.eclipse.lsp4j.jsonrpc.messages.Either;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import javax.swing.*;

import static org.junit.jupiter.api.Assertions.*;

class WorkspaceRefactorTest {
    @Test void rangesAndOrdering() {
        String source = "one\n😀 abc\n";
        assertEquals("first\n😀 renamed\n", WorkspaceRefactor.applyText(source, List.of(
                new TextEdit(new Range(new Position(1,3), new Position(1,6)), "renamed"),
                new TextEdit(new Range(new Position(0,0), new Position(0,3)), "first"))));
        assertEquals("ABone", WorkspaceRefactor.applyText("one", List.of(
                new TextEdit(new Range(new Position(0,0), new Position(0,0)), "A"),
                new TextEdit(new Range(new Position(0,0), new Position(0,0)), "B"))));
        assertThrows(IllegalArgumentException.class, () -> WorkspaceRefactor.applyText("one\n", List.of(
                new TextEdit(new Range(new Position(0,3),new Position(0,4)),"bad"))));
        assertThrows(IllegalArgumentException.class, () -> WorkspaceRefactor.applyText("abc", List.of(
                new TextEdit(new Range(new Position(0,0), new Position(0,2)), "a"),
                new TextEdit(new Range(new Position(0,1), new Position(0,3)), "b"))));
    }

    @Test void validatesWholeEditWithoutTouchingDisk(@TempDir Path workspace) throws Exception {
        Path root=Files.createDirectory(workspace.resolve("project")).toRealPath();
        Path one=Files.writeString(root.resolve("One.java"),"class One {}");
        Path two=Files.writeString(root.resolve("Two.java"),"class Two { One x; }");
        Path destination=root.resolve("Renamed.java");
        Path outside=Files.writeString(workspace.resolve("No.java"),"class No {}");
        TextEdit change=new TextEdit(new Range(new Position(0,6), new Position(0,9)), "Renamed");
        var external = new WorkspaceEdit(Map.of(one.toUri().toString(),List.of(change),
                outside.toUri().toString(),List.of(change)));
        assertThrows(java.io.IOException.class, () -> WorkspaceRefactor.plan(root,external,Map.of(),Long.MAX_VALUE));
        assertEquals("class One {}", Files.readString(one));
        var edit = new WorkspaceEdit(List.of(
                Either.forLeft(new TextDocumentEdit(new VersionedTextDocumentIdentifier(one.toUri().toString(), null), List.of(change))),
                Either.forLeft(new TextDocumentEdit(new VersionedTextDocumentIdentifier(two.toUri().toString(), null),
                        List.of(new TextEdit(new Range(new Position(0,12), new Position(0,15)), "Renamed")))),
                Either.forRight(new RenameFile(one.toUri().toString(),destination.toUri().toString()))));
        var plan=WorkspaceRefactor.plan(root,edit,Map.of(),Long.MAX_VALUE);
        assertEquals(2,plan.targets().size());
        assertEquals("class Renamed {}",plan.targets().getFirst().after());
        assertEquals("class Two { Renamed x; }",plan.targets().getLast().after());
        assertEquals(destination,plan.moves().getFirst().to());
        assertTrue(Files.exists(one)); assertFalse(Files.exists(destination));
        Files.writeString(destination,"do not overwrite");
        assertThrows(java.io.IOException.class, () -> WorkspaceRefactor.plan(root,edit,Map.of(),Long.MAX_VALUE));
        assertEquals("do not overwrite",Files.readString(destination));
    }

    @Test void referenceContextAndOrdering(@TempDir Path root) throws Exception {
        Path source=Files.writeString(root.resolve("Use.java"),"line zero\n   selected();\n");
        Location later=new Location(source.toUri().toString(),new Range(new Position(1,3),new Position(1,11)));
        Location earlier=new Location(source.toUri().toString(),new Range(new Position(0,0),new Position(0,4)));
        var refs=ReferenceResults.collect(root,List.of(later,earlier,later),Map.of(source.toRealPath(),"unsaved\n selected();"));
        assertEquals(2,refs.size());
        assertEquals("Use.java",refs.getFirst().file());
        assertTrue(refs.getFirst().label().contains("unsaved"));
        assertTrue(refs.getLast().label().contains("selected()"));
    }

    @Test void actualJavaMethodAndClassRename(@TempDir Path directory) throws Exception {
        boolean available=ch.framedev.editor.BundledJdt.available() || LanguageServers.findJdtHome().isPresent();
        if ("true".equalsIgnoreCase(System.getenv("FRAME_REQUIRE_LSP_TESTS"))) assertTrue(available, "JDT LS missing");
        else org.junit.jupiter.api.Assumptions.assumeTrue(available,"JDT LS required");
        Path root=directory.toRealPath();
        Path src=Files.createDirectories(root.resolve("src/main/java/demo"));
        Files.writeString(root.resolve("pom.xml"),"""
                <project xmlns="http://maven.apache.org/POM/4.0.0"><modelVersion>4.0.0</modelVersion>
                <groupId>demo</groupId><artifactId>rename-test</artifactId><version>1</version>
                <properties><maven.compiler.source>17</maven.compiler.source><maven.compiler.target>17</maven.compiler.target></properties></project>
                """);
        String one="package demo; public class One { public void originalMethod() {} }";
        String two="package demo; class Two { void invoke() { new One().originalMethod(); } }";
        Path first=Files.writeString(src.resolve("One.java"),one);
        Path second=Files.writeString(src.resolve("Two.java"),two);
        try (var servers = new LanguageServers();
             var firstDoc=servers.connect(first,root,"java",Map.of("java",List.of("jdtls")));
             var secondDoc=servers.connect(second,root,"java",Map.of("java",List.of("jdtls")))) {
            assertNotNull(firstDoc); assertNotNull(secondDoc);
            firstDoc.sync(one); secondDoc.sync(two);
            Position pos=new Position(0,one.indexOf("originalMethod")+3);
            List<? extends Location> refs=List.of();
            long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(120);
            while (refs.size()<2 && System.nanoTime()<deadline) {
                try {
                    var response=firstDoc.query(one,(service,id)->service.references(new ReferenceParams(id,pos,new ReferenceContext(true))),45)
                            .get(80,TimeUnit.SECONDS);
                    if(response!=null) refs=response;
                } catch (java.util.concurrent.ExecutionException ex) {
                    if (!(ex.getCause() instanceof java.util.concurrent.TimeoutException)) throw ex;
                }
                if(refs.size()<2) Thread.sleep(500);
            }
            assertTrue(refs.stream().anyMatch(r->r.getUri().equals(second.toUri().toString())), "Cross-file references");
            var snapshots=new LinkedHashMap<Path,WorkspaceRefactor.Snapshot>();
            SwingUtilities.invokeAndWait(()-> {
                try {
                    var d1=new DocumentTab(first); d1.server=firstDoc;
                    var d2=new DocumentTab(second); d2.server=secondDoc;
                    snapshots.put(first,new WorkspaceRefactor.Snapshot(d1,d1.revision,one));
                    snapshots.put(second,new WorkspaceRefactor.Snapshot(d2,d2.revision,two));
                } catch (Exception ex) { throw new RuntimeException(ex); }
            });
            var rename=firstDoc.rename(one,pos,"renamedMethod").get(80,TimeUnit.SECONDS);
            assertNotNull(rename);
            var methodPlan=WorkspaceRefactor.plan(root,rename,snapshots,Long.MAX_VALUE);
            assertEquals(2,methodPlan.targets().size());
            assertTrue(methodPlan.targets().stream().allMatch(t->t.after().contains("renamedMethod")));
            var typeRename=firstDoc.rename(one,new Position(0,one.indexOf("One")+1),"Other").get(80,TimeUnit.SECONDS);
            assertNotNull(typeRename);
            var typePlan=WorkspaceRefactor.plan(root,typeRename,snapshots,Long.MAX_VALUE);
            assertTrue(typePlan.targets().stream().allMatch(t->t.after().contains("Other")));
            assertEquals(src.resolve("Other.java"),typePlan.moves().getFirst().to());
            assertEquals(one,Files.readString(first)); assertEquals(two,Files.readString(second));
            System.out.println("REAL JDT REFERENCES, METHOD RENAME AND CLASS FILE RENAME VERIFIED");
        } finally { LanguageServers.awaitShutdowns(); }
    }
}
