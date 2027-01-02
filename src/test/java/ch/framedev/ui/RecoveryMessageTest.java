package ch.framedev.ui;

import org.junit.jupiter.api.Test;
import java.io.IOException;
import java.net.UnknownHostException;
import java.net.http.HttpTimeoutException;
import static org.junit.jupiter.api.Assertions.*;

class RecoveryMessageTest {
    @Test void meaningfulCategoriesNeverEchoArbitraryDetails(){
        String secret=" token=secret123 C:/Users/private/project.java\nsource code: secretFunction()";
        assertEquals(RecoveryMessage.Kind.MISSING_FILE.message,RecoveryMessage.describe(new IOException("Working directory does not exist")));
        assertEquals(RecoveryMessage.Kind.NETWORK.message,RecoveryMessage.describe(new IOException(secret,new UnknownHostException(secret))));
        assertEquals(RecoveryMessage.Kind.TIMEOUT.message,RecoveryMessage.describe(new HttpTimeoutException(secret)));
        assertEquals(RecoveryMessage.Kind.INTEGRITY.message,RecoveryMessage.describe("Managed download SHA-256 verification failed"+secret));
        assertEquals(RecoveryMessage.Kind.SDK.message,RecoveryMessage.describe("Cannot run program "+secret));
        assertEquals(RecoveryMessage.Kind.SDK.message,RecoveryMessage.describe(new java.nio.file.NoSuchFileException("node",null,"Node.js/npm not found"+secret)));
        assertEquals(RecoveryMessage.Kind.MISSING_FILE.message,RecoveryMessage.describe(new java.nio.file.NoSuchFileException(secret)));
        assertEquals(RecoveryMessage.Kind.EXIT.message,RecoveryMessage.describe("Process exited (17)"+secret));
        assertEquals(RecoveryMessage.Kind.DOWNLOAD.message,RecoveryMessage.describe("Managed download returned HTTP 503"+secret));
        assertEquals(RecoveryMessage.Kind.UNKNOWN.message,RecoveryMessage.describe(secret));
        assertFalse(RecoveryMessage.progress("Error: "+secret).contains("secret123"));
        assertFalse(RecoveryMessage.progress(secret).contains("secretFunction"));
        assertEquals("Indexing project",RecoveryMessage.progress("Indexing project"));
        assertEquals("Stopped; retry required",RecoveryMessage.progress("Language server stopped: "+secret));
        assertEquals("Reconnecting automatically",RecoveryMessage.progress("Language server restarting (1/3)"));
    }
}