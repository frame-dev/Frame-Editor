package ch.framedev.extensions.codex;
import com.google.gson.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CodexActivityTest {
    private static JsonObject json(String text){return JsonParser.parseString(text).getAsJsonObject();}
    @Test void commandOutputStreamsInOrderWithoutRepeatingAggregate(){
        var a=new CodexActivity();
        var start=a.accept("item/started",json("""
            {"threadId":"t","item":{"id":"c","type":"commandExecution","command":"mvn test","status":"inProgress"}}
            """));
        assertEquals("Running command",start.getFirst().label());
        assertEquals("mvn test",start.getFirst().text());
        assertEquals("first\n",a.accept("item/commandExecution/outputDelta",json("""
            {"threadId":"t","itemId":"c","delta":"first\\n"}
            """)).getFirst().text());
        assertEquals("second",a.accept("item/commandExecution/outputDelta",json("""
            {"threadId":"t","itemId":"c","delta":"second"}
            """)).getFirst().text());
        var end=a.accept("item/completed",json("""
            {"threadId":"t","item":{"id":"c","type":"commandExecution","aggregatedOutput":"first\\nsecond","status":"completed","exitCode":0}}
            """));
        assertEquals(1,end.size());assertEquals("completed · exit 0",end.getFirst().text());
    }
    @Test void finalOutputFallbackAndNewThread(){
        var a=new CodexActivity();
        a.accept("item/commandExecution/outputDelta",json("""
            {"threadId":"old","itemId":"c","delta":"old"}
            """));
        var result=a.accept("item/completed",json("""
            {"threadId":"new","item":{"id":"c","type":"commandExecution","aggregatedOutput":"actual output","status":"failed","exitCode":1}}
            """));
        assertEquals("actual output",result.getFirst().text());
        assertTrue(result.getLast().text().contains("exit 1"));
    }
    @Test void filePlanAndPublicActivityOnly(){
        var a=new CodexActivity();
        var files=a.accept("item/completed",json("""
            {"threadId":"t","item":{"type":"fileChange","status":"completed","changes":[{"path":"src/Main.java","kind":{"type":"update"}}]}}
            """));
        assertTrue(files.getFirst().text().contains("src/Main.java"));
        assertTrue(a.accept("turn/plan/updated",json("""
            {"threadId":"t","plan":[{"step":"Run tests","status":"inProgress"}]}
            """)).getFirst().text().contains("Run tests"));
        assertTrue(a.accept("item/reasoning/textDelta",json("""
            {"threadId":"t","delta":"not a public summary"}
            """)).isEmpty());
        assertTrue(a.accept("item/agentMessage/delta",json("{}")).isEmpty());
    }
    @Test void interleavedCommandsKeepDistinctStableActivityKeys(){
        var a=new CodexActivity();
        var first=a.accept("item/started",json("""
            {"threadId":"t","turnId":"turn","item":{"type":"commandExecution","id":"first","command":"one"}}
            """)).getFirst();
        var second=a.accept("item/started",json("""
            {"threadId":"t","turnId":"turn","item":{"type":"commandExecution","id":"second","command":"two"}}
            """)).getFirst();
        var output=a.accept("item/commandExecution/outputDelta",json("""
            {"threadId":"t","turnId":"turn","itemId":"first","delta":"one output"}
            """)).getFirst();
        assertNotEquals(first.key(),second.key()); assertEquals(first.key(),output.key());
    }
    @Test void controlsAndHugeOutputAreBounded(){
        var a=new CodexActivity();
        JsonObject p=json("""
            {"threadId":"t","itemId":"huge"}
            """);p.addProperty("delta","\u001b[31m"+"x".repeat(40_000)+"\u001b[0m");
        var output=a.accept("item/commandExecution/outputDelta",p);
        assertEquals(32_000,output.getFirst().text().length());
        assertFalse(output.getFirst().text().contains("\u001b"));
        assertTrue(output.getLast().text().contains("limit"));
        assertTrue(a.accept("item/commandExecution/outputDelta",p).isEmpty());
    }
}
