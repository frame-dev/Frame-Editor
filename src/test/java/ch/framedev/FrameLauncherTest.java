package ch.framedev;

import org.junit.jupiter.api.Test;
import java.nio.file.Path;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class FrameLauncherTest {
    @Test void buildsQuotedPathSafeSingleRelaunchWithoutGlobalEnvironmentChanges() {
        Path java = Path.of("Java runtime", "bin", "java");
        Path jar = Path.of("Frame Editor", "FrameEditor.jar");
        Path icon = Path.of("Frame Editor", "Frame.icns");
        var command = FrameLauncher.command(java, jar, 1536,
                List.of("-Duser.home=home with spaces", "-Xdock:name=old", "-Dframe.memory.applied=false"),
                new String[] {"one file.java", "--option"}, true, icon);
        assertEquals(java.toString(), command.getFirst());
        assertTrue(command.contains("-Xmx1536m"));
        assertTrue(command.contains("-Dframe.memory.applied=true"));
        assertTrue(command.contains("-Duser.home=home with spaces"));
        assertTrue(command.contains("-Xdock:name=Frame Editor"));
        assertTrue(command.contains("-Xdock:icon=" + icon));
        assertFalse(command.contains("-Dframe.memory.applied=false"));
        assertFalse(command.contains("-Xdock:name=old"));
        int jarFlag = command.indexOf("-jar");
        assertEquals(List.of(jar.toString(), "one file.java", "--option"), command.subList(jarFlag+1, command.size()));
        assertTrue(FrameLauncher.agentArgument("-javaagent:myagent.jar"));
        assertTrue(FrameLauncher.agentArgument("-agentlib:jdwp=transport=dt_socket"));
        assertFalse(FrameLauncher.agentArgument("-Duser.home=foo"));
    }
}
