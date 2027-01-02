package ch.framedev.ui;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import javax.swing.*;
import java.awt.*;
import java.nio.file.*;
import java.awt.event.ActionEvent;
import static org.junit.jupiter.api.Assertions.*;

class WorkbenchAccessibilityTest {
    @Test void keyboardCommandsAndAccessibleWorkbenchControls(@TempDir Path root)throws Exception{
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        Path file=Files.writeString(root.resolve("Example.java"),"class Example { void hello(){} }").toRealPath();
        var editor=ExtensionSettingsTest.edt(()->{var e=new Editor(new String[0]);e.config.settings.data().put("languageServers",false);e.setVisible(true);e.folder(root);return e;});
        try {
            ExtensionSettingsTest.edt(()->{
                var key=ch.framedev.config.Platform.shortcut(editor.config.keys.str("save"));
                var input=editor.getRootPane().getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW);
                var saveBinding=key==null?null:input.get(key);
                assertNotNull(editor.actions.get("focusExplorer"));assertNotNull(editor.actions.get("focusEditor"));
                editor.actions.get("focusExplorer").actionPerformed(null);
                if(key!=null)assertEquals(saveBinding,editor.getRootPane().getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).get(key));
                JTree tree=MarkdownPreviewTest.find(editor,JTree.class,"projectExplorerTree");
                assertNotNull(tree);assertTrue(tree.isShowing()&&tree.isFocusable());
                assertEquals("Project Explorer files",tree.getAccessibleContext().getAccessibleName());
                int row=-1;
                for(int i=0;i<tree.getRowCount();i++)if(tree.getPathForRow(i).getLastPathComponent().toString().equals("Example.java")){row=i;break;}
                assertTrue(row>=0,"Project file visible");
                tree.setSelectionRow(row);
                var enter=tree.getInputMap(JComponent.WHEN_FOCUSED).get(KeyStroke.getKeyStroke("ENTER"));
                assertNotNull(enter);tree.getActionMap().get(enter).actionPerformed(new ActionEvent(tree,0,"enter"));
                return null;
            });
            // Opening a selected file may be asynchronous; allow only bounded native EDT processing.
            long deadline=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(5);
            while(System.nanoTime()<deadline&&!ExtensionSettingsTest.edt(()->editor.current()!=null&&file.equals(editor.current().path)))Thread.sleep(30);
            ExtensionSettingsTest.edt(()->{
                assertNotNull(editor.current());assertEquals(file,editor.current().path);
                editor.actions.get("focusEditor").actionPerformed(null);
                assertTrue(editor.current().area.isFocusable());
                editor.actions.get("structure").actionPerformed(null);
                var structure=editor.navigation.structurePanel();
                var symbols=MarkdownPreviewTest.find(structure,JTree.class,"structureTree");
                assertNotNull(symbols);assertEquals("File structure symbols",symbols.getAccessibleContext().getAccessibleName());
                assertNotNull(symbols.getInputMap(JComponent.WHEN_FOCUSED).get(KeyStroke.getKeyStroke("ENTER")));
                assertNotNull(MarkdownPreviewTest.find(structure,JTextField.class,"structureFilter").getAccessibleContext().getAccessibleName());
                editor.actions.get("searchProject").actionPerformed(null);
                var query=MarkdownPreviewTest.find(editor,JTextField.class,"workspaceSearchQuery");
                var results=MarkdownPreviewTest.find(editor,JTable.class,"workspaceSearchResults");
                assertNotNull(query);assertEquals("Find in project",query.getAccessibleContext().getAccessibleName());
                assertNotNull(results);assertEquals("Project search results",results.getAccessibleContext().getAccessibleName());
                var bell=editor.notifications.button();
                assertTrue(bell.isFocusable());assertEquals("Open notifications",bell.getAccessibleContext().getAccessibleName());
                editor.actions.get("notifications").actionPerformed(null);
                var history=MarkdownPreviewTest.find(editor,JPanel.class,"notificationHistory");
                assertNotNull(history);assertTrue(history.isFocusable());
                assertEquals("Notification history",history.getAccessibleContext().getAccessibleName());
                return null;
            });
        }finally{ExtensionSettingsTest.edt(()->{editor.dispose();return null;});ch.framedev.editor.LanguageServers.awaitShutdowns();}
    }
}