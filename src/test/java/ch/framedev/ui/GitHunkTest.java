package ch.framedev.ui;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class GitHunkTest {
    static void init(Path root)throws Exception{
        Git.git(root,"init");Git.git(root,"config","user.email","test@example.invalid");Git.git(root,"config","user.name","Fixture");Git.git(root,"config","commit.gpgsign","false");
    }
    static GitData.Change change(Path root,String name)throws Exception{return GitData.snapshot(root).changes().stream().filter(c->c.path().equals(name)).findFirst().orElseThrow();}
    static String source(){return String.join("\n",java.util.stream.IntStream.rangeClosed(1,40).mapToObj(i->"line "+i).toList())+"\n";}
    @Test void stageAndUnstageIndividualHunkPreservesUnrelatedIndexAndDisk(@TempDir Path folder)throws Exception{
        Path root=folder.toRealPath();init(root);String name="GrÃ¼ÃŸe file.java";Path source=root.resolve(name),other=root.resolve("other.txt");
        Files.writeString(source,source());Files.writeString(other,"before\n");Git.git(root,"add","--",name,"other.txt");Git.git(root,"commit","-m","initial");
        String working=source().replace("line 2\n","first change\n").replace("line 30\n","second change\n");Files.writeString(source,working);
        Files.writeString(other,"unrelated\n");Git.git(root,"add","--","other.txt");
        var patch=GitData.patch(root,change(root,name),GitData.Side.WORKING);assertEquals(2,patch.hunks().size());
        GitData.applyHunk(root,patch,0);
        String cached=Git.git(root,"diff","--cached","--",name),remaining=Git.git(root,"diff","--",name);
        assertTrue(cached.contains("+first change"));assertFalse(cached.contains("second change"));assertTrue(remaining.contains("+second change"));assertFalse(remaining.contains("+first change"));
        assertTrue(Git.git(root,"diff","--cached","--","other.txt").contains("+unrelated"));assertEquals(working,Files.readString(source));
        var staged=GitData.patch(root,change(root,name),GitData.Side.STAGED);assertEquals(1,staged.hunks().size());
        GitData.applyHunk(root,staged,0);assertTrue(Git.git(root,"diff","--cached","--",name).isBlank());assertEquals(working,Files.readString(source));assertTrue(Git.git(root,"diff","--cached","--","other.txt").contains("+unrelated"));
        var stale=GitData.patch(root,change(root,name),GitData.Side.WORKING);Files.writeString(source,working.replace("first change","newer change"));
        assertThrows(java.io.IOException.class,()->GitData.applyHunk(root,stale,0));assertTrue(Git.git(root,"diff","--cached","--",name).isBlank());
    }
    @Test void unbornDetachedRenamedAndBinaryRemainSafe(@TempDir Path folder)throws Exception{
        Path root=folder.toRealPath();init(root);assertTrue(GitData.snapshot(root).history().isEmpty());
        Files.writeString(root.resolve("file.txt"),"original\n");Files.write(root.resolve("bin"),new byte[]{0,1});Git.git(root,"add","--","file.txt","bin");Git.git(root,"commit","-m","initial");
        Git.git(root,"checkout","--detach","HEAD");assertTrue(GitData.snapshot(root).branch().contains("HEAD"));
        Git.git(root,"mv","--","file.txt","renamed.txt");var rename=change(root,"renamed.txt");assertEquals("file.txt",rename.original());assertTrue(GitData.patch(root,rename,GitData.Side.STAGED).hunks().isEmpty());
        Files.write(root.resolve("bin"),new byte[]{0,2});var binary=change(root,"bin");assertTrue(GitData.patch(root,binary,GitData.Side.WORKING).hunks().isEmpty());
        assertTrue(GitData.diff(root,binary,GitData.Side.WORKING,false).contains("Binary files"));
    }
    @Test void sideBySideKeepsActualLineCoordinates(){
        var model=GitDiffRows.model("@@ -10,3 +12,4 @@\n before\n-old\n+new\n+another\n after\n");
        assertEquals("10",model.getValueAt(1,0));assertEquals("12",model.getValueAt(1,2));assertEquals("-old",model.getValueAt(2,1));assertEquals("+new",model.getValueAt(2,3));assertEquals("",model.getValueAt(3,0));assertEquals("14",model.getValueAt(3,2));assertEquals("12",model.getValueAt(4,0));assertEquals("15",model.getValueAt(4,2));
    }
    @Test void localRemoteOnlyFastForwardAndNonForceUpstreamPush(@TempDir Path folder)throws Exception{
        Path root=Files.createDirectory(folder.resolve("source")).toRealPath();init(root);
        Path remote=folder.resolve("remote.git"),peer=folder.resolve("peer");
        Git.git(folder,"init","--bare",remote.toString());
        Files.writeString(root.resolve("file.txt"),"initial\n");Git.git(root,"add","--","file.txt");Git.git(root,"commit","-m","initial");
        String initial=Git.git(root,"rev-parse","HEAD").strip();String branch=GitData.branches(root).current();
        Git.git(root,"remote","add","origin",remote.toString());Git.git(root,"push","-u","origin",branch);
        Git.git(folder,"clone","--branch",branch,remote.toString(),peer.toString());
        Git.git(peer,"config","user.email","test@example.invalid");Git.git(peer,"config","user.name","Peer");Git.git(peer,"config","commit.gpgsign","false");
        var info=GitData.branches(root);assertEquals("refs/heads/"+branch,info.upstreamRef());assertEquals("origin",info.upstreamRemote());
        GitData.switchBranch(root,"fixture-branch",true);assertEquals("fixture-branch",GitData.branches(root).current());
        Files.writeString(root.resolve("file.txt"),"dirty\n");assertThrows(java.io.IOException.class,()->GitData.switchBranch(root,branch,false));assertEquals("dirty\n",Files.readString(root.resolve("file.txt")));
        Files.writeString(root.resolve("file.txt"),"initial\n");GitData.switchBranch(root,branch,false);
        Files.writeString(peer.resolve("file.txt"),"peer change\n");Git.git(peer,"add","--","file.txt");Git.git(peer,"commit","-m","peer");Git.git(peer,"push","origin",branch);
        GitData.fetch(root,"origin");assertEquals(initial,Git.git(root,"rev-parse","HEAD").strip());GitData.pull(root,GitData.branches(root));assertEquals("peer change\n",GitData.normalize(Files.readString(root.resolve("file.txt"))));
        Files.writeString(root.resolve("file.txt"),"local change\n");Git.git(root,"add","--","file.txt");Git.git(root,"commit","-m","local");GitData.push(root,GitData.branches(root));assertEquals(Git.git(root,"rev-parse","HEAD").strip(),Git.git(remote,"rev-parse",branch).strip());
        // Peer is now behind; its own commit diverges. Neither force-push nor merge can be triggered.
        Files.writeString(peer.resolve("file.txt"),"divergent\n");Git.git(peer,"add","--","file.txt");Git.git(peer,"commit","-m","divergent");
        String peerHead=Git.git(peer,"rev-parse","HEAD").strip();
        assertThrows(java.io.IOException.class,()->GitData.push(peer,GitData.branches(peer)));
        assertThrows(java.io.IOException.class,()->GitData.pull(peer,GitData.branches(peer)));
        assertEquals(peerHead,Git.git(peer,"rev-parse","HEAD").strip());assertEquals("divergent\n",Files.readString(peer.resolve("file.txt")));
        Path nested=Files.createDirectories(root.resolve("dir").resolve("sub"));assertEquals(root,GitData.snapshot(nested).root());
    }
    @Test void linkedWorktreeHunkChangesOnlyItsOwnIndex(@TempDir Path folder)throws Exception{
        Path root=Files.createDirectory(folder.resolve("main")).toRealPath();init(root);
        String name="Source.java";Files.writeString(root.resolve(name),source());Git.git(root,"add","--",name);Git.git(root,"commit","-m","initial");
        Path work=folder.resolve("linked");Git.git(root,"worktree","add","-b","linked-fixture",work.toString());work=work.toRealPath();
        Path nested=Files.createDirectories(work.resolve("nested").resolve("dir"));assertEquals(work,GitData.snapshot(nested).root());
        String updated=source().replace("line 2\n","linked first\n").replace("line 30\n","linked second\n");
        Files.writeString(work.resolve(name),updated);var patch=GitData.patch(work,change(work,name),GitData.Side.WORKING);assertEquals(2,patch.hunks().size());
        GitData.applyHunk(work,patch,0);
        assertTrue(Git.git(work,"diff","--cached","--",name).contains("+linked first"));
        assertFalse(Git.git(work,"diff","--cached","--",name).contains("linked second"));
        assertEquals(updated,Files.readString(work.resolve(name)));
        assertTrue(Git.git(root,"status","--porcelain").isEmpty());assertEquals(source(),GitData.normalize(Files.readString(root.resolve(name))));
    }
    @Test void separateHistoryFiltersAreInclusiveAndRejectInvalidDates(){
        var one=new GitData.Commit("aaa","a","2026-01-01","Alice","Refactor");
        var two=new GitData.Commit("bbb","b","2026-02-02","Bob","Refactor");
        var three=new GitData.Commit("ccc","c","2026-03-03","Alice","Fix tests");
        var history=List.of(three,two,one);
        assertEquals(List.of(one),GitData.filterHistory(history,"refactor","ali","2026-01-01","2026-01-01"));
        assertEquals(List.of(two),GitData.filterHistory(history,"refactor","","2026-02-01","2026-03-01"));
        assertEquals(List.of(three,one),GitData.filterHistory(history,"","ALICE","",""));
        assertThrows(java.time.DateTimeException.class,()->GitData.filterHistory(history,"","","2026-02-30",""));
        assertThrows(IllegalArgumentException.class,()->GitData.filterHistory(history,"","","2026-03-01","2026-01-01"));
    }
    @Test void lexicalSpansAreSourceOnlyAndKeepIndependentDiffSides(){
        String patch="diff --git a/A.java b/A.java\nindex old..new 100644\n--- a/A.java\n+++ b/A.java\n@@ -1,2 +1,2 @@\n-public int field = 1;\n+public String field = \"new\";\n // comment\n";
        var view=GitDiffSyntax.parse(patch,null);assertFalse(view.truncated());
        var old=view.lines().get(5);var next=view.lines().get(6);var context=view.lines().get(7);
        assertEquals(GitDiffSyntax.Kind.REMOVED,old.kind());assertEquals(GitDiffSyntax.Kind.ADDED,next.kind());
        assertTrue(old.before().stream().anyMatch(span->span.color().equals("keyword")&&old.text().substring(span.start(),span.end()).equals("public")));
        assertTrue(old.before().stream().anyMatch(span->span.color().equals("number")));
        assertTrue(next.after().stream().anyMatch(span->span.color().equals("string")&&next.text().substring(span.start(),span.end()).equals("\"new\"")));
        assertTrue(context.before().stream().anyMatch(span->span.color().equals("comment")));
        assertTrue(context.after().stream().anyMatch(span->span.color().equals("comment")));
        assertTrue(view.lines().get(3).after().isEmpty());
        var model=GitDiffRows.model(view);assertEquals("-public int field = 1;",model.getValueAt(5,1));assertEquals("+public String field = \"new\";",model.getValueAt(5,3));
        assertTrue(model.cell(5,1).spans().stream().anyMatch(span->span.color().equals("number")));
        var plus=GitDiffSyntax.parse("@@ -1 +1 @@\n---i;\n+++i;\n","A.java");
        assertEquals(GitDiffSyntax.Kind.REMOVED,plus.lines().get(1).kind());assertEquals(GitDiffSyntax.Kind.ADDED,plus.lines().get(2).kind());
        assertTrue(GitDiffSyntax.parse("x".repeat(300001),null).truncated());
        for(var base:List.of(java.awt.Color.BLACK,java.awt.Color.WHITE)){
            var tinted=Git.mix(base,java.awt.Color.GREEN,14);
            assertNotEquals(base,tinted);
            assertTrue(DockStyle.contrast(DockStyle.readable(java.awt.Color.GREEN,tinted),tinted)>=4.5);
        }
    }
}
