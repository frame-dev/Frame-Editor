package ch.framedev.ui;

import ch.framedev.config.PortableProfile;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import javax.swing.*;
import java.awt.*;
import java.nio.file.*;
import java.util.concurrent.atomic.*;
import static org.junit.jupiter.api.Assertions.*;

class PortableProfileDialogTest {
    @Test void actualManagerExportPreviewAndInactiveImport(@TempDir Path root)throws Exception{
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        Path destination=root.resolve("fixture.frame-profile.json");
        String importedName="Portable fixture "+java.util.UUID.randomUUID();
        var editor=ExtensionSettingsTest.edt(()->{var e=new Editor(new String[0]);e.setVisible(true);e.open(null);e.current().area.setText("unsaved portable draft");return e;});
        var draft=editor.current();
        try {
            var field=Editor.class.getDeclaredField("extensions");field.setAccessible(true);
            var host=(ExtensionHost)field.get(editor);
            var profilesField=ExtensionHost.class.getDeclaredField("profiles");profilesField.setAccessible(true);
            var profiles=(ExtensionProfiles)profilesField.get(host);
            String oldActive=profiles.active();
            ExtensionSettingsTest.edt(()->{
                var stage=new AtomicInteger();
                var failure=new AtomicReference<Throwable>();
                var timer=new Timer(50,null);
                timer.addActionListener(event->{
                    try {
                        switch(stage.get()){
                            case 0 -> {
                                var manager=ExtensionSettingsTest.dialog("Extensions");
                                if(manager==null)return;
                                var export=ExtensionSettingsTest.button(manager,"Export profile");
                                assertNotNull(export);
                                stage.set(1);SwingUtilities.invokeLater(export::doClick);
                            }
                            case 1 -> {
                                var dialog=ExtensionSettingsTest.dialog("Export portable profile");if(dialog==null)return;
                                var pane=ExtensionSettingsTest.find(dialog,JOptionPane.class,p->true);assertNotNull(pane);
                                stage.set(2);pane.setValue(JOptionPane.OK_OPTION);
                            }
                            case 2 -> {
                                var dialog=ExtensionSettingsTest.dialog("Review profile export");if(dialog==null)return;
                                var preview=ExtensionSettingsTest.find(dialog,JTextArea.class,t->"portableProfilePreview".equals(t.getName()));assertNotNull(preview);
                                assertTrue(preview.getText().contains("No credentials"));
                                stage.set(3);ExtensionSettingsTest.find(dialog,JOptionPane.class,p->true).setValue(JOptionPane.OK_OPTION);
                            }
                            case 3 -> {
                                var dialog=ExtensionSettingsTest.dialog("Save portable profile (new file)");if(dialog==null)return;
                                var chooser=ExtensionSettingsTest.find(dialog,JFileChooser.class,c->true);assertNotNull(chooser);
                                stage.set(4);chooser.setSelectedFile(destination.toFile());chooser.approveSelection();
                            }
                            case 4 -> {
                                if(!Files.exists(destination))return;
                                var manager=ExtensionSettingsTest.dialog("Extensions");if(manager==null)return;
                                assertEquals(oldActive,profiles.active());
                                var button=ExtensionSettingsTest.button(manager,"Import profile");assertNotNull(button);
                                stage.set(5);SwingUtilities.invokeLater(button::doClick);
                            }
                            case 5 -> {
                                var dialog=ExtensionSettingsTest.dialog("Open portable profile");if(dialog==null)return;
                                var chooser=ExtensionSettingsTest.find(dialog,JFileChooser.class,c->true);assertNotNull(chooser);
                                stage.set(6);chooser.setSelectedFile(destination.toFile());chooser.approveSelection();
                            }
                            case 6 -> {
                                var dialog=ExtensionSettingsTest.dialog("Review portable profile import");if(dialog==null)return;
                                var preview=ExtensionSettingsTest.find(dialog,JTextArea.class,t->"portableProfilePreview".equals(t.getName()));assertNotNull(preview);
                                assertTrue(preview.getText().contains("new inactive profile"));
                                var name=ExtensionSettingsTest.find(dialog,JTextField.class,t->true);assertNotNull(name);name.setText(importedName);
                                stage.set(7);ExtensionSettingsTest.find(dialog,JOptionPane.class,p->true).setValue(JOptionPane.OK_OPTION);
                            }
                            case 7 -> {
                                if(!profiles.names().contains(importedName)||editor.notifications.history().stream().noneMatch(n->"Undo import".equals(n.actionLabel())))return;
                                assertEquals(oldActive,profiles.active());assertTrue(profiles.enabled(importedName).isEmpty());
                                assertSame(draft,editor.current());assertTrue(draft.dirty);assertEquals("unsaved portable draft",draft.area.getText());
                                assertEquals(PortableProfile.read(destination).preferences(),profiles.preferences(importedName));
                                stage.set(8);timer.stop();ExtensionSettingsTest.dialog("Extensions").dispose();
                            }
                        }
                    }catch(Throwable ex){failure.set(ex);timer.stop();closeDialogs(editor);}
                });
                var watchdog=new Timer(12000,event->{failure.set(new AssertionError("Portable profile GUI did not finish, stage "+stage.get()+" notices="+editor.notifications.history().stream().map(n->n.title()+":"+n.actionLabel()+":"+n.message()).toList()));timer.stop();closeDialogs(editor);});
                watchdog.setRepeats(false);timer.start();watchdog.start();
                try{editor.openExtensions();}finally{watchdog.stop();timer.stop();}
                if(failure.get()!=null)throw new AssertionError(failure.get());
                assertEquals(8,stage.get());
                var undo=editor.notifications.history().stream().filter(n->"Undo import".equals(n.actionLabel())).findFirst().orElseThrow();
                undo.action().run();
                assertFalse(profiles.names().contains(importedName));
                assertEquals(oldActive,profiles.active());assertSame(draft,editor.current());
                assertTrue(draft.dirty);assertEquals("unsaved portable draft",draft.area.getText());
                return null;
            });
        } finally {ExtensionSettingsTest.edt(()->{editor.dispose();return null;});}
    }
    private static void closeDialogs(Editor editor){
        for(Window w:Window.getWindows())if(w instanceof JDialog d&&d.isShowing()&&ownedBy(d,editor))d.dispose();
    }
    private static boolean ownedBy(Window window,Window owner){
        for(Window w=window;w!=null;w=w.getOwner())if(w==owner)return true;return false;
    }
}