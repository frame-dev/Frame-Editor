package ch.framedev.extensions.copilot;

import ch.framedev.extensions.ExtensionContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class CopilotHistoryInlineTest {
    @TempDir Path temp;
    @Test void localHistorySeparatesAccountsProjectsAndChats() throws Exception {
        var store=new CopilotHistory(temp);
        var first=CopilotHistory.Chat.create().add("first question","answer ghp_fixture");
        var second=CopilotHistory.Chat.create().add("second question","second answer");
        Path project=temp.resolve("project");
        store.save("alice",project,first);store.save("alice",project,second);
        assertEquals(2,store.list("alice",project).size());
        var reopened=new CopilotHistory(temp);
        assertEquals(List.of(),reopened.list("bob",project));
        assertEquals(List.of(),reopened.list("alice",temp.resolve("other")));
        assertEquals("answer [redacted]",reopened.list("alice",project).stream().filter(c->c.id().equals(first.id())).findFirst().orElseThrow().turns().getFirst().answer());
        reopened.delete("alice",project,first);
        assertEquals(List.of(second),reopened.list("alice",project));
    }
    private ExtensionContext.InlineSuggestionRequest request(Path path,String text,int offset){
        return new ExtensionContext.InlineSuggestionRequest(new ExtensionContext.DocumentSnapshot("doc",Optional.of(path),"java",text,1,false),offset,"test");
    }
    @Test void inlineContextAndResponseAreStrictlyBounded() throws Exception {
        String query=CopilotInline.prompt(request(temp.resolve("Main.java"),"a".repeat(2000)+"b".repeat(900),2000));
        assertTrue(query.contains("a".repeat(1200)));assertFalse(query.contains("a".repeat(1201)));
        assertTrue(query.contains("b".repeat(400)));assertFalse(query.contains("b".repeat(401)));
        assertThrows(Exception.class,()->CopilotInline.prompt(request(temp.resolve(".ssh").resolve("Main.java"),"x",1)));
        assertThrows(Exception.class,()->CopilotInline.prompt(request(temp.resolve("Main.java"),"String password = secret;",1)));
        assertEquals("return 42;",CopilotInline.insertion("{\"insertion\":\"return 42;\"}"));
        assertThrows(Exception.class,()->CopilotInline.insertion("{\"insertion\":\"a\",\"tool\":true}"));
    }
}
