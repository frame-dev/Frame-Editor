package ch.framedev.ui;

import org.junit.jupiter.api.Test;
import javax.swing.*;
import java.awt.event.ActionEvent;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class CommandPaletteTest {
    private CommandPalette.Command command(String id, String name, String category) {
        return new CommandPalette.Command(id, name, category, "Ctrl+P", new AbstractAction(name) {
            public void actionPerformed(ActionEvent e) {}
        });
    }
    @Test void ranksNamesCategoriesAndAcronymsAndExcludesDisabledActions() {
        var force = command("forceRefreshDependencies", "Force Refresh Dependencies", "Project");
        var refresh = command("refreshDependencies", "Refresh Dependencies", "Project");
        var ext = command("extension.demo", "Demo: Format Java", "Extension");
        var list = List.of(force, refresh, ext);
        assertEquals(refresh, CommandPalette.filter(list, "refresh", List.of()).getFirst());
        assertEquals(List.of(force), CommandPalette.filter(list, "frd", List.of()));
        assertEquals(List.of(ext), CommandPalette.filter(list, "extension format", List.of()));
        assertEquals(force, CommandPalette.filter(list, "", List.of(force.id())).getFirst());
        force.action().setEnabled(false);
        assertEquals(List.of(), CommandPalette.filter(list, "frd", List.of()));
        assertEquals(List.of(), CommandPalette.filter(list, "invalid", List.of()));
    }

    @Test void aliasesFuzzyCategoriesShortcutAndRecencyRemainDistinct(){
        var format=command("format","Format document","Code");
        var git=new CommandPalette.Command("git","Git changes","Project","Ctrl+Shift+G",new AbstractAction(){public void actionPerformed(ActionEvent e){}});
        var extension=new CommandPalette.Command("extension.demo.refactor","Démonstration: Extract Method","Extension","Cmd+Alt+M",new AbstractAction(){public void actionPerformed(ActionEvent e){}});
        var all=List.of(git,format,extension);
        assertEquals(format,CommandPalette.filter(all,"beautify",List.of()).getFirst());
        assertEquals(format,CommandPalette.filter(all,"frmatdoc",List.of()).getFirst());
        assertEquals(git,CommandPalette.filter(all,"source control",List.of()).getFirst());
        assertEquals(git,CommandPalette.filter(all,"Control Shift G",List.of()).getFirst());
        assertEquals(extension,CommandPalette.filter(all,"extension extract",List.of()).getFirst());
        assertEquals(extension,CommandPalette.filter(all,"demonstration",List.of()).getFirst());
        assertEquals(extension,CommandPalette.filter(all,"\u2318\u2325M",List.of()).getFirst());
        assertEquals(extension,CommandPalette.filter(all,"",List.of(extension.id())).getFirst());
        assertEquals(format,CommandPalette.filter(all,"format document",List.of(git.id())).getFirst());
    }

    @Test void actionOpensPaletteAndInvokesSelectedExtensionCommand(@org.junit.jupiter.api.io.TempDir java.nio.file.Path home) throws Exception {
        org.junit.jupiter.api.Assumptions.assumeFalse(java.awt.GraphicsEnvironment.isHeadless());
        String old = System.getProperty("user.home");
        try {
            System.setProperty("user.home", home.toString());
            ch.framedev.config.Yaml.install();
        } finally { System.setProperty("user.home", old); }
        var invoked = new java.util.concurrent.CountDownLatch(1);
        var failure = new java.util.concurrent.atomic.AtomicReference<Throwable>();
        var pane = new java.util.concurrent.atomic.AtomicReference<Editor>();
        SwingUtilities.invokeAndWait(() -> {
            try {
                var editor = new Editor(new String[0]);
                pane.set(editor);
                editor.setVisible(true);
                editor.actions.register("extension.palette.fixture", "Palette Test Command", invoked::countDown);
                var timer = new Timer(200, e -> {
                    ((Timer)e.getSource()).stop();
                    try {
                        var dialog = java.util.Arrays.stream(editor.getOwnedWindows())
                                .filter(w -> w instanceof JDialog d && d.isShowing() && d.getTitle().equals("Command Palette"))
                                .map(JDialog.class::cast).findFirst().orElseThrow();
                        var search = (JTextField)((java.awt.BorderLayout)dialog.getContentPane().getLayout())
                                .getLayoutComponent(java.awt.BorderLayout.NORTH);
                        search.setText("palette test command");
                        search.postActionEvent();
                    } catch (Throwable ex) {
                        failure.set(ex);
                        for (var w : editor.getOwnedWindows()) if (w instanceof JDialog) w.dispose();
                    }
                });
                timer.setRepeats(false);
                timer.start();
                editor.actions.get("palette").actionPerformed(null);
                timer.stop();
            } catch (Throwable ex) { failure.set(ex); }
        });
        try {
            if (failure.get() != null) throw new AssertionError(failure.get());
            assertTrue(invoked.await(3, java.util.concurrent.TimeUnit.SECONDS));
        } finally {
            if (pane.get() != null) SwingUtilities.invokeAndWait(() -> pane.get().dispose());
        }
    }
}
