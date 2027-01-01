package ch.framedev.ui;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import static org.junit.jupiter.api.Assertions.*;

class WorkspaceSearchTest {
    private static WorkspaceSearch.Options options(String q,boolean c,boolean w,boolean r,String include,String exclude,int matches,int bytes,int files){
        return new WorkspaceSearch.Options(q,c,w,r,include,exclude,matches,bytes,files);
    }
    @Test void filtersCaseWholeWordGlobsDefaultsAndBinary(@TempDir Path folder)throws Exception{
        Path root=folder.toRealPath();
        Files.writeString(root.resolve("one.java"),"Needle needle needles needle_");
        Path src=Files.createDirectory(root.resolve("src"));
        Files.writeString(src.resolve("two.java"),"needle");
        Files.writeString(src.resolve("skip.java"),"needle");
        Path target=Files.createDirectory(root.resolve("target"));Files.writeString(target.resolve("ignored.java"),"needle");
        Files.write(root.resolve("binary.java"),new byte[]{0,'n','e','e','d','l','e'});
        Files.writeString(root.resolve("large.java"),"needle".repeat(100));
        Files.writeString(root.resolve("other.txt"),"needle");
        var files=new ArrayList<WorkspaceSearch.FileResult>();
        var summary=WorkspaceSearch.scan(root,options("needle",false,true,false,"**/*.java","skip.java",100,200,1000),Map.of(),()->false,files::add);
        assertEquals(3,summary.matches());assertEquals(2,summary.files());assertEquals(2,summary.skipped());
        assertEquals(Set.of(root.resolve("one.java"),src.resolve("two.java")),new HashSet<>(files.stream().map(WorkspaceSearch.FileResult::path).toList()));
        files.clear();summary=WorkspaceSearch.scan(root,options("needle",true,true,false,"*.java","src",100,200,1000),Map.of(),()->false,files::add);
        assertEquals(1,summary.matches());assertEquals(7,files.getFirst().matches().getFirst().column());
    }
    @Test void excludedSubtreesPrunedWithoutHidingAmbiguousSourceOrNewFiles(@TempDir Path folder)throws Exception{
        Path root=folder.toRealPath();
        for(String name:List.of("target","build","node_modules",".next",".nuxt",".svelte-kit",".gradle",".pytest_cache")){
            Path dir=Files.createDirectories(root.resolve(name+"/nested"));
            Files.writeString(dir.resolve("ignored.java"),"needle");
        }
        for(String name:List.of("dist","out","vendor","src/main/generated")){
            Path dir=Files.createDirectories(root.resolve(name));
            Files.writeString(dir.resolve("source.java"),"needle");
        }
        Path excluded=Files.createDirectories(root.resolve("archive/old"));
        for(int i=0;i<120;i++)Files.writeString(excluded.resolve(i+".java"),"needle");
        Path current=Files.writeString(root.resolve("current.java"),"needle");
        var opts=options("needle",true,false,false,"**/*.java","archive",100,100,10);
        var found=new ArrayList<WorkspaceSearch.FileResult>();
        var summary=WorkspaceSearch.scan(root,opts,Map.of(),()->false,found::add);
        assertEquals(5,summary.visited());assertEquals(5,summary.matches());assertFalse(summary.limited());
        assertEquals(5,found.size());assertTrue(found.stream().noneMatch(f->f.path().startsWith(root.resolve("archive"))));
        // A project explicitly opened at an otherwise excluded directory is not silently skipped.
        var explicit=ProjectFiles.index(root.resolve(".next"),()->false);
        assertEquals(1,explicit.files().size());
        var renamed=Files.move(current,root.resolve("renamed.java"));
        Files.writeString(root.resolve("vendor/source.java"),"changed");
        Files.delete(root.resolve("dist/source.java"));
        Path created=Files.writeString(root.resolve("new.java"),"needle");
        found.clear();summary=WorkspaceSearch.scan(root,opts,Map.of(),()->false,found::add);
        assertEquals(4,summary.matches());
        assertEquals(Set.of(root.resolve("out/source.java"),root.resolve("src/main/generated/source.java"),renamed,created),
                new HashSet<>(found.stream().map(WorkspaceSearch.FileResult::path).toList()));
    }

    @Test void exactSelectedRegexGroupsFingerprintAndEncoding(@TempDir Path folder)throws Exception{
        Path root=folder.toRealPath();Path file=Files.writeString(root.resolve("source.txt"),"\uFEFFname=one\r\nname=two\r\n");
        byte[] original=Files.readAllBytes(file);
        var opts=options("name=(?<value>\\w+)",true,false,true,"","",10,1000,100);
        var files=new ArrayList<WorkspaceSearch.FileResult>();
        WorkspaceSearch.scan(root,opts,Map.of(),()->false,files::add);
        var hit=files.getFirst();assertEquals(2,hit.matches().size());assertTrue(hit.disk().loaded().bom());assertEquals("\r\n",hit.disk().loaded().newline());
        var plan=WorkspaceSearch.plan(root,opts,"$"+"{value}=$0",List.of(new WorkspaceSearch.Selection(hit,Set.of(1))),()->false);
        assertEquals("name=one\ntwo=name=two\n",plan.targets().getFirst().after());
        assertEquals(1,plan.count());WorkspaceSearch.verifyDisk(plan,()->false);
        assertArrayEquals(original,Files.readAllBytes(file));
        var stamp=Files.getLastModifiedTime(file);
        Files.writeString(file,"\uFEFFname=xxx\r\nname=two\r\n");Files.setLastModifiedTime(file,stamp);
        assertThrows(java.io.IOException.class,()->WorkspaceSearch.verifyDisk(plan,()->false),"Same-size same-timestamp edit must be caught");
        var mixed=Files.writeString(root.resolve("mixed.txt"),"name=one\r\nname=two\n");
        files.clear();WorkspaceSearch.scan(root,opts,Map.of(),()->false,files::add);
        var blocked=files.stream().filter(f->f.path().equals(mixed)).findFirst().orElseThrow();
        assertFalse(blocked.replaceable());
        assertThrows(java.io.IOException.class,()->WorkspaceSearch.plan(root,opts,"x",List.of(new WorkspaceSearch.Selection(blocked,Set.of(0))),()->false));
    }
    @Test void incrementalCancellationLimitsAndZeroLength(@TempDir Path folder)throws Exception{
        Path root=folder.toRealPath();
        for(int i=0;i<4;i++)Files.writeString(root.resolve("file"+i+".txt"),"aba aba aba");
        AtomicBoolean cancelled=new AtomicBoolean();var files=new ArrayList<WorkspaceSearch.FileResult>();
        var summary=WorkspaceSearch.scan(root,options("aba",true,false,false,"","",100,100,100),Map.of(),cancelled::get,file->{files.add(file);cancelled.set(true);});
        assertTrue(summary.cancelled());assertEquals(1,files.size());assertEquals(3,summary.matches());
        files.clear();summary=WorkspaceSearch.scan(root,options("aba",true,false,false,"","",100,100,1),Map.of(),()->false,files::add);
        assertTrue(summary.limited());assertEquals(1,summary.visited());assertEquals(1,files.size());
        files.clear();summary=WorkspaceSearch.scan(root,options("(?=aba)",true,false,true,"","",2,100,100),Map.of(),()->false,files::add);
        assertTrue(summary.limited());assertEquals(2,summary.matches());
        var first=files.getFirst();
        var plan=WorkspaceSearch.plan(root,options("(?=aba)",true,false,true,"","",2,100,100),"X",List.of(new WorkspaceSearch.Selection(first,Set.of(0,1))),()->false);
        assertEquals("Xaba Xaba aba",plan.targets().getFirst().after());
        assertThrows(IllegalArgumentException.class,()->WorkspaceSearch.plan(root,options("(?=aba)",true,false,true,"","",2,100,100),"$1",List.of(new WorkspaceSearch.Selection(first,Set.of(0))),()->false));
    }
}
