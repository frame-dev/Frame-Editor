package ch.framedev;

import ch.framedev.ui.Editor;

import javax.swing.*;

public class Main {
    public static void main(String[] args) {
        System.setProperty("apple.awt.application.name", "Frame Editor");
        System.setProperty("apple.awt.application.appearance", "system");
        SwingUtilities.invokeLater(
                () -> {
                    try {
                        var editor = new Editor(args);
                        editor.startSession(args.length == 0);
                        editor.setVisible(true);
                        editor.integrateDesktop();
                    } catch (Exception e) {
                        e.printStackTrace();
                        JOptionPane.showMessageDialog(null, e.toString());
                    }
                });
    }
}
