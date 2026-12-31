package ch.framedev.assistant;
import ch.framedev.editor.TextFileIO;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.io.IOException;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class ProjectEditSessionTest {
 @Test void temporaryCleanupFailureIsRetriedWithoutReopeningTransaction(@TempDir Path root)throws Exception {
   Path live=Files.writeString(root.resolve("A.java"),"original");
   try(var session=ProjectEditSession.create(root,List.of(live))){
     Path stage=session.stagingRoot(), staged=stage.resolve("A.java");
     var failures=new java.util.concurrent.atomic.AtomicInteger();
     session.stageText(Path.of("A.java"),"proposal");var review=session.review();
     session.close(path->{
       if(path.equals(staged)&&failures.getAndIncrement()==0)throw new AccessDeniedException(path.toString());
       Files.deleteIfExists(path);
     });
     assertTrue(failures.get()>=2,"same staged file must be attempted again");
     assertFalse(Files.exists(stage));
     assertTrue(session.readOnlyContext().isEmpty());
     assertThrows(IOException.class,session::review);
     assertThrows(IOException.class,()->session.stageText(Path.of("A.java"),"other"));
     assertThrows(IOException.class,()->session.apply(review,List.of()));
     assertEquals("original",Files.readString(live));

     // Successful cleanup stays terminal even if an unrelated directory later reuses
     // this exact path. Do not delete that replacement on another close.
     Files.createDirectory(stage);
     Path replacement=Files.writeString(stage.resolve("unrelated.txt"),"keep");
     try{session.close();assertEquals("keep",Files.readString(replacement));}
     finally{Files.deleteIfExists(replacement);Files.deleteIfExists(stage);}
   }
 }

 @Test void failedCleanupCanBeRetriedAfterLockIsReleased(@TempDir Path root)throws Exception {
   Path live=Files.writeString(root.resolve("A.java"),"original");
   try(var session=ProjectEditSession.create(root,List.of(live))){
     Path stage=session.stagingRoot(), staged=stage.resolve("A.java");
     var attempts=new java.util.concurrent.atomic.AtomicInteger();
     assertThrows(AccessDeniedException.class,()->session.close(path->{
       if(path.equals(staged)){attempts.incrementAndGet();throw new AccessDeniedException(path.toString());}
       Files.deleteIfExists(path);
     }));
     assertEquals(3,attempts.get(),"persistent locks have a bounded retry budget");
     assertTrue(Files.exists(staged));
     assertTrue(session.readOnlyContext().isEmpty());
     assertThrows(IOException.class,session::review);
     assertThrows(IOException.class,()->session.stageText(Path.of("A.java"),"other"));
     session.close();
     assertFalse(Files.exists(stage));
     assertEquals("original",Files.readString(live));
   }
 }

 @Test void failedCleanupRefusesReplacedStagingRoot(@TempDir Path root)throws Exception {
   Path live=Files.writeString(root.resolve("A.java"),"original");
   try(var session=ProjectEditSession.create(root,List.of(live))){
     Path stage=session.stagingRoot(), staged=stage.resolve("A.java");
     assertThrows(AccessDeniedException.class,()->session.close(path->{throw new AccessDeniedException(path.toString());}));
     Path original=stage.resolveSibling(stage.getFileName()+"-saved");
     Files.move(stage,original);
     try{
       Files.createDirectory(stage);
       Path unrelated=Files.writeString(stage.resolve("unrelated.txt"),"keep");
       try{
         assertThrows(IOException.class,session::close);
         assertEquals("keep",Files.readString(unrelated));
         assertEquals("original",Files.readString(original.resolve(staged.getFileName())));
         assertEquals("original",Files.readString(live));
       }finally{Files.deleteIfExists(unrelated);Files.deleteIfExists(stage);}
     }finally{Files.move(original,stage);}
     session.close();
     assertFalse(Files.exists(stage));
   }
 }

 @Test void reviewMultiFileAndNewFile(@TempDir Path root) throws Exception {
   Path a=Files.writeString(root.resolve("A.java"),"class A {}\r\n"), b=Files.writeString(root.resolve("B.java"),"class B {}");
   Path stage;
   try(var s=ProjectEditSession.create(root,List.of(a,b))){
     stage=s.stagingRoot();assertFalse(stage.startsWith(root));
     assertEquals("class A {}\r\n",s.readOnlyContext().get(Path.of("A.java")));
     assertThrows(UnsupportedOperationException.class,()->s.readOnlyContext().clear());
     s.stageText(Path.of("A.java"),"class A { int x; }\r\n");s.stageText(Path.of("B.java"),"class B { int y; }");
     s.stageText(Path.of("nested/C.java"),"class C {}");
     var review=s.review();assertEquals(3,review.changes().size());
     assertEquals("class A {}\r\n",Files.readString(a));assertFalse(Files.exists(root.resolve("nested")));
     s.apply(review,List.of());assertEquals("class A { int x; }\r\n",Files.readString(a));
     assertEquals("class B { int y; }",Files.readString(b));assertTrue(Files.exists(root.resolve("nested/C.java")));
     assertThrows(IOException.class,()->s.apply(review,List.of()));
   }
   assertFalse(Files.exists(stage));
 }

 @Test void staleDirtyCancelledAndUnselectedFiles(@TempDir Path root) throws Exception {
   Path a=Files.writeString(root.resolve("A.java"),"a"),b=Files.writeString(root.resolve("B.java"),"b");
   try(var s=ProjectEditSession.create(root,List.of(a))){
     Files.writeString(s.stagingRoot().resolve("A.java"),"new");var review=s.review();
     assertThrows(IOException.class,()->s.apply(review,List.of(a)));assertEquals("a",Files.readString(a));
     Files.writeString(s.stagingRoot().resolve("A.java"),"changed after review");
     assertThrows(IOException.class,()->s.apply(review,List.of()));
     var second=s.review(); Files.writeString(a,"external");
     assertThrows(IOException.class,()->s.apply(second,List.of()));assertEquals("external",Files.readString(a));
   }
   try(var s=ProjectEditSession.create(root,List.of(a))){
     Files.writeString(s.stagingRoot().resolve("B.java"),"bad");var review=s.review();
     assertThrows(IOException.class,()->s.apply(review,List.of()));assertEquals("b",Files.readString(b));
   }
   try(var s=ProjectEditSession.create(root,List.of(a))){
     Files.delete(s.stagingRoot().resolve("A.java"));assertThrows(IOException.class,s::review);assertTrue(Files.exists(a));
   }
   try(var s=ProjectEditSession.create(root,List.of(a))){
     Files.writeString(s.stagingRoot().resolve("A.java"),"discarded");
   }
   assertEquals("external",Files.readString(a));
 }

 @Test void confinedNoSecretsOrSymlinks(@TempDir Path folder) throws Exception {
   Path root=Files.createDirectory(folder.resolve("project"));Path outside=Files.writeString(folder.resolve("outside.txt"),"outside");
   Path good=Files.writeString(root.resolve("A.java"),"ok");
   Path env=Files.writeString(root.resolve(".env"),"secret");Path git=Files.createDirectory(root.resolve(".git"));
   Files.writeString(git.resolve("config"),"secret");Files.writeString(root.resolve("credentials.json"),"private"); Path embedded=Files.writeString(root.resolve("example.txt"),"-----BEGIN PRIVATE KEY-----"); assertThrows(IOException.class,()->ProjectEditSession.create(root,List.of(embedded)));
   assertEquals(List.of(Path.of("A.java")),ProjectEditSession.suggestedFiles(root));
   assertThrows(IOException.class,()->ProjectEditSession.create(root,List.of(env)));
   assertThrows(IOException.class,()->ProjectEditSession.create(root,List.of(outside)));
   try(var s=ProjectEditSession.create(root,List.of(good))){
     Files.writeString(s.stagingRoot().resolve(".env"),"bad");assertThrows(IOException.class,s::review);
   }
   // Windows may deny symlink creation to the test process. Fail closed where available.
   try {Files.createSymbolicLink(root.resolve("escape"),outside);}
   catch(IOException|UnsupportedOperationException ex){return;}
   assertThrows(IOException.class,()->ProjectEditSession.create(root,List.of(root.resolve("escape"))));
   try(var s=ProjectEditSession.create(root,List.of(good))){
     Files.createSymbolicLink(s.stagingRoot().resolve("escape"),outside);
     assertThrows(IOException.class,s::review);
   }
   assertEquals("outside",Files.readString(outside));
 }

 @Test void rollsBackFirstFileOnSecondWriteFailure(@TempDir Path root) throws Exception {
   Path a=Files.writeString(root.resolve("A.java"),"original-a"), b=Files.writeString(root.resolve("B.java"),"original-b");
   try(var s=ProjectEditSession.create(root,List.of(a,b))){
     Files.writeString(s.stagingRoot().resolve("A.java"),"changed-a");Files.writeString(s.stagingRoot().resolve("B.java"),"changed-b");
     var review=s.review();
     assertThrows(IOException.class,()->s.apply(review,List.of(),(target,text,expected)->{
       if(target.getFileName().toString().equals("B.java"))throw new IOException("simulated disk failure");
       TextFileIO.write(target,text,expected);
     }));
     assertEquals("original-a",Files.readString(a));assertEquals("original-b",Files.readString(b));
   }
 }

 @Test void canonicalRootAliasPreservesRelativeSelectionAndRejectsInteriorLinks(@TempDir Path folder) throws Exception {
   Path project=Files.createDirectory(folder.resolve("project"));
   Path nested=Files.createDirectory(project.resolve("src"));
   Path source=Files.writeString(nested.resolve("A.java"),"one");
   // JUnit's /var temp paths on macOS may differ from toRealPath's /private/var.
   try(var s=ProjectEditSession.create(project.toRealPath(),List.of(source))){
     assertEquals("one",s.readOnlyContext().get(Path.of("src","A.java")));
     s.stageText(Path.of("src","A.java"),"two");
     s.apply(s.review(),List.of());
   }
   assertEquals("two",Files.readString(source));
   Path alias=folder.resolve("alias");
   try{Files.createSymbolicLink(alias,project);}catch(IOException|UnsupportedOperationException unavailable){return;}
   try(var s=ProjectEditSession.create(project,List.of(alias.resolve("src/A.java")))){
     assertEquals("two",s.readOnlyContext().get(Path.of("src","A.java")));
   }
   try(var s=ProjectEditSession.create(alias,List.of(alias.resolve("src/A.java")))){
     assertEquals("two",s.readOnlyContext().get(Path.of("src","A.java")));
   }
   Files.createSymbolicLink(project.resolve("inside"),nested);
   assertThrows(IOException.class,()->ProjectEditSession.create(project,List.of(project.resolve("inside/A.java"))));
   assertThrows(IOException.class,()->ProjectEditSession.create(alias,List.of(alias.resolve("inside/A.java"))));
 }

 @Test void generatedTestOutputNeverAppearsInReviewOrProject(@TempDir Path root) throws Exception {
   Path source=Files.writeString(root.resolve("A.java"),"before");
   try(var s=ProjectEditSession.create(root,List.of(source))){
     s.stageText(Path.of("A.java"),"after");
     for(String generated:List.of("target","build","__pycache__",".gradle")){
       Path output=Files.createDirectory(s.stagingRoot().resolve(generated));
       Files.writeString(output.resolve("output.txt"),"generated build data");
     }
     var reviewed=s.review();
     assertEquals(List.of(Path.of("A.java")),reviewed.changes().stream().map(ProjectEditSession.Change::relativePath).toList());
     s.apply(reviewed,List.of());
   }
   assertEquals("after",Files.readString(source));
   assertFalse(Files.exists(root.resolve("target")));
   assertFalse(Files.exists(root.resolve(".gradle")));
   try(var s=ProjectEditSession.create(root,List.of(source))){
     Files.createDirectory(s.stagingRoot().resolve(".git"));
     assertThrows(IOException.class,s::review);
   }
 }

 @Test void selectedChangesOnlyAndFullReviewGuard(@TempDir Path root)throws Exception {
   Path a=Files.writeString(root.resolve("A.java"),"old a"), b=Files.writeString(root.resolve("B.java"),"old b");
   Path ra=Path.of("A.java"),rb=Path.of("B.java"),newFile=Path.of("src/C.java");
   try(var s=ProjectEditSession.create(root,List.of(a,b))){
     s.stageText(ra,"new a");s.stageText(rb,"new b");s.stageText(newFile,"new class");
     var review=s.review();
     for(var invalid:List.of(List.<Path>of(),List.of(ra,ra),List.of(Path.of("../outside")),List.of(a),List.of(Path.of("absent")),List.of(Path.of("src/../A.java")))){
       assertThrows(IOException.class,()->s.applySelected(review,invalid,List.of()));
     }
     assertThrows(IOException.class,()->s.applySelected(review,List.of(ra,newFile),List.of(a)));
     assertThrows(IOException.class,()->s.applySelected(new ProjectEditSession.Review(review.changes()),List.of(ra),List.of()));
     assertEquals("old a",Files.readString(a));assertFalse(Files.exists(root.resolve("src")));
     Files.writeString(s.stagingRoot().resolve(rb),"new b after review");
     assertThrows(IOException.class,()->s.applySelected(review,List.of(ra),List.of()));
     var updated=s.review();
     Files.writeString(b,"unsaved independently changed b");
     // Unselected and dirty B must be left alone; it does not block A and C.
     s.applySelected(updated,List.of(ra,newFile),List.of(b));
     assertEquals("new a",Files.readString(a));assertEquals("unsaved independently changed b",Files.readString(b));
     assertEquals("new class",Files.readString(root.resolve(newFile)));
     assertThrows(IOException.class,()->s.applySelected(updated,List.of(rb),List.of()));
   }
 }
 @Test void selectedWriteRollbackAndStaleSelectedFile(@TempDir Path root)throws Exception {
   Path a=Files.writeString(root.resolve("A.java"),"a"),b=Files.writeString(root.resolve("B.java"),"b"),c=Files.writeString(root.resolve("C.java"),"c");
   Path ra=Path.of("A.java"),rb=Path.of("B.java"),rc=Path.of("C.java");
   try(var s=ProjectEditSession.create(root,List.of(a,b,c))){
      s.stageText(ra,"new-a");s.stageText(rb,"new-b");s.stageText(rc,"new-c");var review=s.review();
      assertThrows(IOException.class,()->s.applySelected(review,List.of(ra,rc),List.of(),(target,text,version)->{
          if(target.equals(c.toRealPath()))throw new IOException("simulated selected write failure");
          TextFileIO.write(target,text,version);
      }));
      assertEquals("a",Files.readString(a));assertEquals("b",Files.readString(b));assertEquals("c",Files.readString(c));
      var next=s.review();Files.writeString(c,"external");
      assertThrows(IOException.class,()->s.applySelected(next,List.of(ra,rc),List.of()));
      assertEquals("a",Files.readString(a));assertEquals("external",Files.readString(c));
   }
 }}
