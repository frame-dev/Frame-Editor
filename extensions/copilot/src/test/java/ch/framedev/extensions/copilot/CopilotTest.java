package ch.framedev.extensions.copilot;

import ch.framedev.assistant.ProjectEditSession;
import ch.framedev.extensions.ExtensionContext;
import java.lang.reflect.Proxy;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.*;

class CopilotTest {
    @TempDir Path temp;
    @Test void noCredentialsInProviderEnvironment(){
        var env=CopilotBackend.safeEnvironment(Map.of("PATH","path","GH_TOKEN","secret","GITHUB_TOKEN","secret","COPILOT_GITHUB_TOKEN","secret","OPENAI_API_KEY","secret"),temp);
        assertFalse(env.containsValue("secret"));assertEquals("path",env.get("PATH"));assertEquals(6,CopilotBackend.artifacts().size());
        for(var artifact:CopilotBackend.artifacts())assertTrue(artifact.sha256().matches("[a-f0-9]{64}"));
        assertEquals("[redacted]",CopilotBackend.redact("ghp_secret"));
        assertTrue(CopilotBackend.sessionConfig(temp).getTools().getAvailableTools().isEmpty());
    }
    @Test void reviewedEditsAndNoLiveMutationBeforeApproval() throws Exception {
        Path root=Files.createDirectories(temp.resolve("project"));
        Path original=Files.writeString(root.resolve("app.py"),"x=1\n");
        try(var snapshot=ProjectEditSession.create(root,List.of(original))){
            String reply="{\"summary\":\"Example\",\"changes\":[{\"path\":\"app.py\",\"content\":\"x=2\\n\"},{\"path\":\"test_app.py\",\"content\":\"assert True\\n\"}]}";
            assertEquals("Example",EditProposal.stage(reply,snapshot));assertEquals("x=1\n",Files.readString(original));assertFalse(Files.exists(root.resolve("test_app.py")));
            var review=snapshot.review();assertEquals(2,review.changes().size());
            assertThrows(Exception.class,()->snapshot.apply(review,Set.of(original)));
            assertEquals("x=1\n",Files.readString(original));
            snapshot.apply(review,Set.of());
            assertEquals("x=2\n",Files.readString(original));assertTrue(Files.isRegularFile(root.resolve("test_app.py")));
        }
    }
    @Test void rejectsTraversalAndUnexpectedResponse() throws Exception {
        Path root=Files.createDirectories(temp.resolve("project"));
        Path original=Files.writeString(root.resolve("app.py"),"x=1\n");
        try(var snapshot=ProjectEditSession.create(root,List.of(original))){
            assertThrows(Exception.class,()->EditProposal.stage("{\"summary\":\"x\",\"changes\":[{\"path\":\"../bad.py\",\"content\":\"x\"}]}",snapshot));
            assertThrows(Exception.class,()->EditProposal.stage("{\"summary\":\"x\",\"changes\":[],\"command\":\"run\"}",snapshot));
            assertFalse(Files.exists(temp.resolve("bad.py")));
        }
    }
    @Test void realCliProtocolWithoutUserCredentials() throws Exception {
        assumeTrue(Boolean.getBoolean("frame.test.copilot.cli"),"Opt-in local official CLI protocol smoke test");
        ExtensionContext context=(ExtensionContext)Proxy.newProxyInstance(ExtensionContext.class.getClassLoader(),new Class<?>[]{ExtensionContext.class},(p,m,a)->switch(m.getName()){
            case "dataDirectory" -> temp;
            case "installManagedTool" -> throw new IllegalStateException("Install official Copilot CLI before opting in");
            default -> throw new UnsupportedOperationException(m.getName());
        });
        try(var backend=new CopilotBackend(context)){
            backend.prepare();
            try(var client=backend.connect(false)){
                assertNotNull(client.getStatus().get(20,TimeUnit.SECONDS));
                assertFalse(client.getAuthStatus().get(20,TimeUnit.SECONDS).isAuthenticated());
            }
        }
    }
}
