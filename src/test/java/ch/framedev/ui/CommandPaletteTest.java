package ch.framedev.ui;

import org.junit.jupiter.api.Test;
import javax.swing.*;
import java.awt.event.ActionEvent;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class CommandPaletteTest {
    @org.junit.jupiter.api.io.TempDir static java.nio.file.Path home;
    private static String previousHome;
    @org.junit.jupiter.api.BeforeAll static void isolatedHome()throws Exception{
        previousHome=System.getProperty("user.home");System.setProperty("user.home",home.toString());
        assertEquals(home.resolve(".framedev/editor").toAbsolutePath().normalize(),ch.framedev.config.Yaml.HOME.toAbsolutePath().normalize());
        ch.framedev.config.Yaml.install();
        var settings=ch.framedev.config.Yaml.HOME.resolve("settings.yml");
        java.nio.file.Files.writeString(settings,java.nio.file.Files.readString(settings)
                .replace("autoUpdateLanguageServers: true","autoUpdateLanguageServers: false")
                .replace("languageServers: true","languageServers: false")
                .replace("autoUpdateExtensions: true","autoUpdateExtensions: false"));
    }
    @org.junit.jupiter.api.AfterAll static void restoreHome(){if(previousHome!=null)System.setProperty("user.home",previousHome);}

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
        assertEquals(format,CommandPalette.filter(all,"active writable buffer",List.of()).getFirst());
        assertEquals(format,CommandPalette.filter(all,"frmatdoc",List.of()).getFirst());
        assertEquals(git,CommandPalette.filter(all,"source control",List.of()).getFirst());
        assertEquals(git,CommandPalette.filter(all,"Control Shift G",List.of()).getFirst());
        assertEquals(extension,CommandPalette.filter(all,"extension extract",List.of()).getFirst());
        assertEquals(extension,CommandPalette.filter(all,"demonstration",List.of()).getFirst());
        assertEquals(extension,CommandPalette.filter(all,"\u2318\u2325M",List.of()).getFirst());
        assertEquals(extension,CommandPalette.filter(all,"",List.of(extension.id())).getFirst());
        assertEquals(format,CommandPalette.filter(all,"format document",List.of(git.id())).getFirst());
    }

    @Test void actionOpensPaletteAndInvokesSelectedExtensionCommand() throws Exception {
        org.junit.jupiter.api.Assumptions.assumeFalse(java.awt.GraphicsEnvironment.isHeadless());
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
                        var results=find(dialog,JList.class,"commandPaletteResults");
                        var description=find(dialog,JLabel.class,"commandPaletteDescription");
                        assertNotNull(results);assertNotNull(description);
                        assertEquals("Extension command",description.getText());
                        search.getActionMap().get("DOWN").actionPerformed(null);
                        search.getActionMap().get("UP").actionPerformed(null);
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

    @Test void completeInventoryAndLiveContextUseExistingActions(@org.junit.jupiter.api.io.TempDir java.nio.file.Path work)throws Exception{
        org.junit.jupiter.api.Assumptions.assumeFalse(java.awt.GraphicsEnvironment.isHeadless());
        var project=java.nio.file.Files.createDirectory(work.resolve("project"));
        var md=java.nio.file.Files.writeString(project.resolve("hello.md"),"# Hello");
        var plain=java.nio.file.Files.writeString(project.resolve("sample.txt"),"Hello");
        var edited=new java.util.concurrent.atomic.AtomicInteger();
        var editorRef=new java.util.concurrent.atomic.AtomicReference<Editor>();
        var paletteRef=new java.util.concurrent.atomic.AtomicReference<CommandPalette>();
        try{
            edt(()->{
                var editor=new Editor(new String[0]);editorRef.set(editor);
                var palette=new CommandPalette(editor);paletteRef.set(palette);
                var inventory=new java.util.HashSet<>(PaletteCatalog.ids());inventory.addAll(PaletteCatalog.omitted());
                assertEquals(editor.actions.keySet(),inventory,"Every built-in action must be catalogued or explicitly omitted");
                assertTrue(PaletteCatalog.ids().size()>=90);
                for(String id:PaletteCatalog.ids()){
                    var info=PaletteCatalog.entry(id);assertFalse(info.category().isBlank());assertFalse(info.description().isBlank());
                }
                var initial=palette.commands().stream().map(CommandPalette.Command::id).toList();
                assertTrue(initial.containsAll(List.of("new","open","folder","settings","extensions","browseExtensions","newTerminal","quickOpen")));
                assertFalse(initial.contains("everywhere"));assertFalse(initial.contains("palette"));
                assertFalse(initial.contains("searchProject"));assertFalse(initial.contains("runProject"));assertFalse(initial.contains("git"));
                assertFalse(initial.contains("save"));assertFalse(initial.contains("declaration"));assertFalse(initial.contains("previewOnly"));
                editor.folder(project);editor.open(plain);
                var ids=palette.commands().stream().map(CommandPalette.Command::id).toList();
                assertTrue(ids.containsAll(List.of("searchProject","save","runConfig","testExplorer")));
                assertFalse(ids.contains("refreshDependencies"));assertFalse(ids.contains("copy"));assertFalse(ids.contains("previewSide"));
                editor.current().area.selectAll();assertTrue(palette.commands().stream().anyMatch(c->c.id().equals("copy")));
                editor.current().area.setCaretPosition(0);
                editor.current().area.append("!");assertTrue(palette.commands().stream().anyMatch(c->c.id().equals("undo")));
                var undo=palette.commands().stream().filter(c->c.id().equals("undo")).findFirst().orElseThrow();
                assertTrue(palette.invoke(undo));
                return null;
            });
            edt(()->{
                var editor=editorRef.get();var palette=paletteRef.get();
                assertEquals("Hello",editor.current().area.getText());assertEquals("undo",palette.recent().getFirst());
                java.nio.file.Files.writeString(project.resolve("pom.xml"),"<project/>");
                java.nio.file.Files.createDirectory(project.resolve(".git"));
                var ids=palette.commands().stream().map(CommandPalette.Command::id).toList();
                assertTrue(ids.containsAll(List.of("git","build","runProject","refreshDependencies")));
                editor.open(md);
                var preview=palette.commands().stream().filter(c->c.id().equals("previewSide")).findFirst().orElseThrow();
                assertTrue(palette.invoke(preview));
                return null;
            });
            edt(()->{
                var editor=editorRef.get();var palette=paletteRef.get();
                var ids=palette.commands().stream().map(CommandPalette.Command::id).toList();
                assertTrue(ids.contains("previewCode"));assertFalse(ids.contains("previewSide"));
                assertTrue(ids.contains("previewOnly"));
                editor.actions.register("extension.stale.test","Stale command",edited::incrementAndGet);
                var stale=palette.commands().stream().filter(c->c.id().equals("extension.stale.test")).findFirst().orElseThrow();
                assertTrue(palette.invoke(stale));
                editor.actions.register("extension.stale.test","Replacement command",edited::incrementAndGet);
                return null;
            });
            var switched=new java.util.concurrent.CountDownLatch(1);
            edt(()->{
                assertEquals(0,edited.get());
                assertFalse(paletteRef.get().recent().contains("extension.stale.test"));
                var editor=editorRef.get();var palette=paletteRef.get();
                var field=Editor.class.getDeclaredField("extensions");field.setAccessible(true);
                var host=(ExtensionHost)field.get(editor);host.createProfile("Palette alternate",false);
                assertTrue(palette.recent().isEmpty(),"Previous profile history is not carried over");
                var profile=palette.commands().stream().filter(c->c.id().equals("switchProfile")).findFirst().orElseThrow();
                var timer=new Timer(100,null);
                timer.addActionListener(event->{
                    for(var window:editor.getOwnedWindows())if(window instanceof JDialog dialog&&dialog.isShowing()&&dialog.getTitle().equals("Switch profile")){
                        var content=dialog.getContentPane().getComponent(0);
                        if(content instanceof JOptionPane options){
                            timer.stop();options.setInputValue("Default");options.setValue(JOptionPane.OK_OPTION);switched.countDown();
                        }
                    }
                });timer.start();
                assertTrue(palette.invoke(profile));
                return null;
            });
            assertTrue(switched.await(10,java.util.concurrent.TimeUnit.SECONDS));
            for(int attempt=0;attempt<100&&!edt(()->"Default".equals(editorRef.get().profileName()));attempt++)Thread.sleep(20);
            assertEquals("Default",edt(()->editorRef.get().profileName()));
        }finally{if(editorRef.get()!=null)edt(()->{editorRef.get().dispose();return null;});}
    }
    private static <T> T edt(java.util.concurrent.Callable<T> action)throws Exception{
        var future=new java.util.concurrent.FutureTask<>(action);SwingUtilities.invokeAndWait(future);return future.get();
    }
    private static <T extends java.awt.Component> T find(java.awt.Component component,Class<T> type,String name){
        if(type.isInstance(component)&&name.equals(component.getName()))return type.cast(component);
        if(component instanceof java.awt.Container parent)for(var child:parent.getComponents()){
            var found=find(child,type,name);if(found!=null)return found;
        }
        return null;
    }
}
