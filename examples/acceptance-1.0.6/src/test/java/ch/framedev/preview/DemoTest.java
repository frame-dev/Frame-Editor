package ch.framedev.preview;
import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.assertEquals;

class DemoTest {
    @Test void sumLengths() {
        assertEquals(12, Demo.sum(List.of("Coding", "Gaming")));
    }
}