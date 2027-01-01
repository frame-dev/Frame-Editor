package ch.framedev.ui;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.swing.JSplitPane;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class SessionsTest {
    @Test void rejectsMalformedOrIncompleteRecoveryFile(@TempDir Path root) throws Exception {
        Path recovery = root.resolve("session.json");
        for (String text : new String[]{"null", "{}", "{broken", "{\"recent\":[],\"tabs\":[null]}"}) {
            Files.writeString(recovery, text);
            assertThrows(JsonParseException.class, () -> Sessions.readState(recovery));
            assertEquals(text, Files.readString(recovery));
        }
    }

    @Test void handlesMissingFolderAndInvalidRecentPaths(@TempDir Path root) throws Exception {
        String json = new Gson().toJson(Map.of("recent", Arrays.asList(null,
                String.valueOf((char) 0), "project", "project"), "tabs", List.of(), "orientation", 99));
        Path recovery = Files.writeString(root.resolve("session.json"), json);
        var state = Sessions.readState(recovery);
        assertNull(state.folder());
        assertEquals(List.of("project"), state.recent());
        assertEquals(JSplitPane.HORIZONTAL_SPLIT, state.orientation());
        assertTrue(state.tabs().isEmpty());
    }
    @Test void readsLegacyAndRoundTripsPinAndDivider(@TempDir Path root)throws Exception{
        Path file=root.resolve("session.json");
        Files.writeString(file,"{\"recent\":[],\"tabs\":[{\"file\":\"legacy.txt\",\"caret\":2,\"second\":false}],\"selected\":0,\"orientation\":1}");
        var legacy=Sessions.readState(file);
        assertFalse(legacy.tabs().getFirst().pinned());
        var current=new Sessions.State(null,List.of(),List.of(new Sessions.Tab("a.txt",2,null,"draft",0,true,null,null,true)),0,
                JSplitPane.VERTICAL_SPLIT,.62,-1,0);
        Files.writeString(file,new Gson().toJson(current));
        assertEquals(current,Sessions.readState(file));
    }
}
