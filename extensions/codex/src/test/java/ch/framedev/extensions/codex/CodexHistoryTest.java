package ch.framedev.extensions.codex;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.io.IOException;
import static org.junit.jupiter.api.Assertions.*;

class CodexHistoryTest {
    @TempDir Path home;
    @Test void multipleChatsRestoreAndIsolateByProfileAndProject()throws Exception{
        var scope=new CodexHistory.Scope("One",home.resolve("project"));
        var store=new CodexHistory(home,scope);
        var first=store.save(CodexHistory.Chat.create("First prompt").begin("First prompt",true));
        first=store.save(first.finish("**Answer**","completed"));
        var second=store.save(CodexHistory.Chat.create("Second prompt").begin("Second prompt",false));
        second=store.save(second.finish("| A | B |","completed"));
        var reopened=new CodexHistory(home,scope);
        assertEquals(2,reopened.list().chats().size());
        var restored=reopened.read(first.id());
        assertTrue(restored.lastFullAccess());assertTrue(restored.context().contains("**Answer**"));
        assertFalse(reopened.read(second.id()).lastFullAccess());
        assertTrue(new CodexHistory(home,new CodexHistory.Scope("Two",scope.project())).list().chats().isEmpty());
        assertTrue(new CodexHistory(home,new CodexHistory.Scope("One",home.resolve("other"))).list().chats().isEmpty());
        assertTrue(new CodexHistory(home,new CodexHistory.Scope("One",null)).list().chats().isEmpty());
    }
    @Test void invalidEntriesAreNotOverwrittenAndStaleWritesFail()throws Exception{
        var scope=new CodexHistory.Scope("One",null);
        var store=new CodexHistory(home,scope);
        var old=store.save(CodexHistory.Chat.create("A").begin("A",false));
        var latest=store.save(old.finish("B","completed"));
        assertThrows(IOException.class,()->store.save(old.finish("stale","failed")));
        Path malformed=home.resolve("chat-history-v1").resolve(scope.key()).resolve(java.util.UUID.randomUUID()+".json");
        Files.writeString(malformed,"broken");
        var listing=store.list();assertEquals(1,listing.unreadable());assertEquals(latest,listing.chats().getFirst());
        assertEquals("broken",Files.readString(malformed));
    }
    @Test void renameDeleteAreScopedAndRequireLatestRevision()throws Exception{
        var scope=new CodexHistory.Scope("One",null);
        var store=new CodexHistory(home,scope);
        var before=store.save(CodexHistory.Chat.create("First").begin("A",true).finish("B","completed"));
        var renamed=store.save(before.renamed("Renamed project chat"));
        assertEquals("Renamed project chat",store.read(before.id()).title());
        assertTrue(renamed.lastFullAccess());
        assertThrows(IOException.class,()->store.delete(before),"Stale dialog cannot delete a renamed chat");
        var other=store.save(CodexHistory.Chat.create("Other").begin("C",false));
        store.delete(renamed);
        assertEquals(java.util.List.of(other),store.list().chats());
        assertThrows(IOException.class,()->store.read(renamed.id()));
    }

    @Test void pendingAndFailedTurnsAreNotReplayedAndContextIsBounded()throws Exception{
        var chat=CodexHistory.Chat.create("First").begin("first",true).finish("partial","failed").begin("second",false);
        assertEquals("",chat.context());
        chat=chat.finish("complete","completed").begin("pending",true).begin("third",false);
        assertEquals("interrupted",chat.turns().get(chat.turns().size()-2).status());
        assertTrue(chat.context().contains("complete"));assertFalse(chat.context().contains("partial"));
        for(int n=0;n<100;n++)chat=chat.finish("x".repeat(45_000),"completed").begin("n".repeat(45_000),false);
        assertTrue(chat.context().length()<=24_000);assertTrue(chat.turns().size()<=60);
    }
}
