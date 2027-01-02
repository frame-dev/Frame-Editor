package ch.framedev.ui;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class WorkspaceLexicalCacheTest {
    @Test void exactFreshSourceReusesOnlyUnchangedLexicalResults(@TempDir Path root)throws Exception{
        try(var cache=new WorkspaceLexicalCache()){
            Path file=Files.writeString(root.resolve("One.java"),"class First {}");
            var stamp=Files.getLastModifiedTime(file);
            var one=cache.symbols(file,"code",Files.readString(file),()->false);
            assertEquals("First",one.getFirst().name());
            assertSame(one,cache.symbols(file,"code",Files.readString(file),()->false));
            Files.writeString(file,"class Other {}");Files.setLastModifiedTime(file,stamp);
            var two=cache.symbols(file,"code",Files.readString(file),()->false);
            assertEquals("Other",two.getFirst().name());
            assertNotSame(one,two);
            var renamed=Files.move(file,root.resolve("Renamed.java"));
            assertEquals("Other",cache.symbols(renamed,"code",Files.readString(renamed),()->false).getFirst().name());
            Files.writeString(file,"class Third {}");
            assertEquals("Third",cache.symbols(file,"code",Files.readString(file),()->false).getFirst().name());
            assertEquals(List.of(),cache.symbols(file,"code","class Cancelled {}",()->true));
            assertEquals("Third",cache.symbols(file,"code",Files.readString(file),()->false).getFirst().name());
        }
    }
    @Test void boundedByEntriesSourceAndSymbolsAndClearedOnClose(@TempDir Path root){
        var cache=new WorkspaceLexicalCache();
        try{
            for(int i=0;i<300;i++)cache.symbols(root.resolve(i+".java"),"code","class Example"+i+" {}",()->false);
            assertTrue(cache.entries()<=256);
            String large="class Large {}\n"+" ".repeat(255_000);
            for(int i=0;i<12;i++)cache.symbols(root.resolve("large"+i+".java"),"code",large,()->false);
            assertTrue(cache.retainedChars()<=2*1024*1024);
            String many="class Example {}\n".repeat(2000);
            for(int i=0;i<12;i++)cache.symbols(root.resolve("many"+i+".java"),"code",many,()->false);
            assertTrue(cache.retainedSymbols()<=12_000);
        }finally{cache.close();}
        assertEquals(0,cache.entries());assertEquals(0,cache.retainedChars());assertEquals(0,cache.retainedSymbols());
        assertTrue(cache.symbols(root.resolve("closed.java"),"code","class Closed {}",()->false).isEmpty());
    }
}
