package ch.framedev.extensions.codex;
import com.google.gson.JsonParser;
import java.nio.file.Path;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CodexModelsTest {
    @Test void availableOnlyAndLiteralServerModelIsPassedToRestrictedThread(){
        var page=JsonParser.parseString("""
                {"data":[{"model":"fixture-fast","displayName":"Fixture Fast"},{"model":"fixture-fast"},{"model":"fixture-hidden","hidden":true},{"model":"fixture-precise"},{"model":""}]}
                """).getAsJsonObject();
        assertEquals(List.of(new CodexModels.Choice("fixture-fast","Fixture Fast"),new CodexModels.Choice("fixture-precise","fixture-precise")),CodexModels.parse(page));
        for(boolean edit:new boolean[]{false,true}){
            Path root=Path.of("fixture").toAbsolutePath();
            var baseline=CodexProcess.threadParams(root,edit);var chosen=new LinkedHashMap<>(CodexProcess.threadParams(root,edit,"fixture-fast"));
            assertEquals("fixture-fast",chosen.remove("model"));assertEquals(baseline,chosen);
            assertFalse(baseline.containsKey("model"));
        }
    }
    @Test void uniqueAdvertisedDefaultOnly(){
        var one=CodexModels.parse(JsonParser.parseString("{\"data\":[{\"model\":\"one\",\"displayName\":\"One\",\"isDefault\":true},{\"model\":\"two\",\"isDefault\":false}]}").getAsJsonObject());
        assertEquals("one",CodexModels.uniqueDefault(one).orElseThrow().id());
        assertTrue(CodexModels.uniqueDefault(CodexModels.parse(JsonParser.parseString("{\"data\":[{\"model\":\"one\"},{\"model\":\"two\"}]}").getAsJsonObject())).isEmpty());
        assertTrue(CodexModels.uniqueDefault(CodexModels.parse(JsonParser.parseString("{\"data\":[{\"model\":\"one\",\"isDefault\":true},{\"model\":\"two\",\"isDefault\":true}]}").getAsJsonObject())).isEmpty());
        assertTrue(CodexModels.uniqueDefault(CodexModels.parse(JsonParser.parseString("{\"data\":[{\"model\":\"one\",\"isDefault\":\"true\"}]}").getAsJsonObject())).isEmpty());
    }
}