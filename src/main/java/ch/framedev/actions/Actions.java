package ch.framedev.actions;

import java.awt.event.ActionEvent;
import java.util.LinkedHashMap;

import javax.swing.*;

// Live UI/action state is not Java-serialized; configuration and recovery store data, not Swing objects.
@SuppressWarnings("serial")
public class Actions extends LinkedHashMap<String, Action> {
    public void register(String id, String title, Runnable run) {
        put(
                id,
                new AbstractAction(title) {
                    public void actionPerformed(ActionEvent event) {
                        run.run();
                    }
                });
    }
}
