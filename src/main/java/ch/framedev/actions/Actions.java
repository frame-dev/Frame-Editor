package ch.framedev.actions;

import java.awt.event.ActionEvent;
import java.util.LinkedHashMap;

import javax.swing.*;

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
