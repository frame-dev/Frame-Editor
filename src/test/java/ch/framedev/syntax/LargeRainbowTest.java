package ch.framedev.syntax;

import org.junit.jupiter.api.Test;
import javax.swing.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

class LargeRainbowTest {
    private static <T> T edt(Callable<T> action) throws Exception {
        var future = new FutureTask<>(action);
        SwingUtilities.invokeAndWait(future);
        return future.get();
    }

    private static void await(Callable<Boolean> condition) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (!edt(condition)) {
            if (System.nanoTime() > deadline) fail("Rainbow scan did not finish");
            Thread.sleep(10);
        }
    }

    @Test void scansInBoundedChunksAndNeverPublishesStaleOffsets() throws Exception {
        String text = "{\n" + "int[] a = {1, 2, 3};\n".repeat(12000) + "}\n";
        int finalBracket = text.length() - 2;
        CodeArea area = edt(() -> {
            var a = new CodeArea();
            a.setSyntaxEditingStyle("text/java");
            a.setText(text);
            a.rainbow(true);
            var start = CodeArea.class.getDeclaredMethod("rebuildDepths");
            start.setAccessible(true);
            start.invoke(a);
            // Large scans yield to queued input before publishing a complete map.
            assertEquals(0, a.rainbowDepthAt(finalBracket));
            return a;
        });
        try {
            await(() -> area.rainbowDepthAt(finalBracket) == 1);
            edt(() -> {
                assertEquals(1, area.rainbowDepthAt(0));
                assertEquals(2, area.rainbowDepthAt(text.indexOf('[')));
                area.insert("(", 0);
                assertEquals(0, area.rainbowDepthAt(finalBracket));
                return null;
            });
            await(() -> area.rainbowDepthAt(finalBracket + 1) == 2);
            edt(() -> {
                assertEquals(1, area.rainbowDepthAt(0));
                assertEquals(2, area.rainbowDepthAt(1));
                assertEquals(3, area.rainbowDepthAt(text.indexOf('[') + 1));
                area.rainbow(false);
                assertEquals(0, area.rainbowDepthAt(finalBracket + 1));
                return null;
            });
        } finally { edt(() -> { area.rainbow(false); return null; }); }
    }
}
