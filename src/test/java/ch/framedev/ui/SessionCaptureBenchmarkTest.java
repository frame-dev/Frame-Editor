package ch.framedev.ui;

import ch.framedev.config.Yaml;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

import javax.swing.*;
import java.awt.GraphicsEnvironment;
import java.nio.file.Path;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class SessionCaptureBenchmarkTest {
    @TempDir static Path home;

    @BeforeAll static void configure() throws Exception {
        String previous = System.getProperty("user.home");
        try {
            System.setProperty("user.home", home.toString());
            Yaml.install();
            var prefs = Yaml.read(Yaml.HOME.resolve("settings.yml"));
            prefs.data().put("languageServers", false);
            prefs.data().put("autoUpdateLanguageServers", false);
            prefs.save(Yaml.HOME.resolve("settings.yml"));
        } finally { System.setProperty("user.home", previous); }
    }

    @Test void captureUnchangedLargeDrafts() throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        var task = new FutureTask<Void>(() -> {
            var editor = new Editor(new String[0]);
            try {
                String text = "abcdef0123456789 ".repeat(8) + "\n";
                text = text.repeat(1000);
                for (int i = 0; i < 4; i++) {
                    editor.open(null);
                    editor.current().area.setText(text + i);
                }
                Sessions.State previous = editor.sessions.capture(false);
                int reuse = 0;
                long start = System.nanoTime();
                for (int n = 0; n < 60; n++) {
                    Sessions.State state = editor.sessions.capture(false);
                    for (int i = 0; i < state.tabs().size(); i++)
                        if (previous.tabs().get(i).draft() == state.tabs().get(i).draft()) reuse++;
                    previous = state;
                }
                double millis = (System.nanoTime() - start) / 1_000_000.0;
                assertEquals(240, reuse, "Unchanged dirty buffers must share cached text");
                assertEquals(4, previous.tabs().size());
                assertEquals(text.length() + 1, previous.tabs().getFirst().draft().length());
                System.out.printf(java.util.Locale.ROOT,
                        "SESSION CAPTURE BENCHMARK: 4 × %d chars, 60 snapshots %.2f ms, %d/240 shared draft strings%n",
                        text.length() + 1, millis, reuse);
            } finally { editor.dispose(); }
            return null;
        });
        SwingUtilities.invokeAndWait(task);
        task.get(45, TimeUnit.SECONDS);
    }
}
