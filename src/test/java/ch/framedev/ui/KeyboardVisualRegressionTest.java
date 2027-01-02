package ch.framedev.ui;

import ch.framedev.theme.ThemePalette;
import javax.swing.*;
import java.awt.*;
import java.awt.event.KeyEvent;
import java.awt.image.BufferedImage;
import java.nio.file.*;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class KeyboardVisualRegressionTest {
    @Test void nativeSwingKeyboardEventsAndPaintedSelectionAcrossThemes(@TempDir Path root)throws Exception{
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        Path file=Files.writeString(root.resolve("Example.txt"),"keyboard regression");
        var copied=new AtomicReference<String>();
        var editor=ExtensionSettingsTest.edt(()->{var e=new Editor(new String[0]);e.config.settings.data().put("languageServers",false);e.open(file);e.setVisible(true);return e;});
        JDialog dialog=ExtensionSettingsTest.edt(()->{
            DiagnosticsView.show(editor,copied::set);
            return (JDialog)java.util.Arrays.stream(editor.getOwnedWindows()).filter(w->"workbenchDiagnostics".equals(w.getName())).findFirst().orElseThrow();
        });
        try{
            var themes=ExtensionSettingsTest.edt(()->java.util.List.copyOf(editor.config.themes.values()));
            assertTrue(themes.size()>=13);
            for(var theme:themes){
                ExtensionSettingsTest.edt(()->{editor.config.theme=theme;editor.apply(theme);dialog.validate();return null;});
                ExtensionSettingsTest.edt(()->{
                    @SuppressWarnings("unchecked") JList<DiagnosticsView.Row> list=(JList<DiagnosticsView.Row>)MarkdownPreviewTest.find(dialog,JList.class,"diagnosticAreas");
                    list.setSelectedIndex(0);
                    var row=list.getModel().getElementAt(0);
                    Component normal=list.getCellRenderer().getListCellRendererComponent(list,row,0,false,false);
                    var plain=paint(normal);
                    Component selected=list.getCellRenderer().getListCellRendererComponent(list,row,0,true,true);
                    var selectedImage=paint(selected);Color bg=selected.getBackground();
                    Color marker=ThemePalette.contrasting(UIManager.getColor("Component.focusColor"),bg,3);
                    assertTrue(ThemePalette.contrast(marker,bg)>=3,theme.name()+" marker contrast");
                    long pixels=0,differences=0;
                    for(int y=0;y<selectedImage.getHeight();y++)for(int x=0;x<selectedImage.getWidth();x++){
                        if(selectedImage.getRGB(x,y)==marker.getRGB()&&x<10)pixels++;
                        if(selectedImage.getRGB(x,y)!=plain.getRGB(x,y))differences++;
                    }
                    assertTrue(pixels>=10,theme.name()+" selection marker not actually painted");
                    assertTrue(differences>=100,theme.name()+" selected/unselected rendering was indistinguishable");
                    return null;
                });
            }
            ExtensionSettingsTest.edt(()->{
                var list=MarkdownPreviewTest.find(dialog,JList.class,"diagnosticAreas");
                list.setSelectedIndex(0);
                // Targeted AWT redispatch never injects an operating-system keystroke into another app.
                key(list,KeyEvent.VK_DOWN);
                assertEquals(1,list.getSelectedIndex(),"Swing arrow binding");
                key(list,KeyEvent.VK_DOWN);key(list,KeyEvent.VK_DOWN);
                assertEquals(3,list.getSelectedIndex(),"Navigate to Debugger");
                key(list,KeyEvent.VK_ENTER);
                assertFalse(dialog.isDisplayable(),"Actual Enter binding opened recovery");
                assertNotNull(editor.debugger.debugPanel().getParent());
                return null;
            });
        }finally{ExtensionSettingsTest.edt(()->{dialog.dispose();editor.dispose();return null;});ch.framedev.editor.LanguageServers.awaitShutdowns();}
    }
    private static BufferedImage paint(Component component){
        component.setSize(340,42);
        if(component instanceof Container container)container.doLayout();
        var image=new BufferedImage(340,42,BufferedImage.TYPE_INT_RGB);
        var g=image.createGraphics();try{component.printAll(g);}finally{g.dispose();}
        return image;
    }
    private static void key(JComponent component,int key){
        var manager=KeyboardFocusManager.getCurrentKeyboardFocusManager();
        manager.redispatchEvent(component,new KeyEvent(component,KeyEvent.KEY_PRESSED,System.currentTimeMillis(),0,key,KeyEvent.CHAR_UNDEFINED));
        manager.redispatchEvent(component,new KeyEvent(component,KeyEvent.KEY_RELEASED,System.currentTimeMillis(),0,key,KeyEvent.CHAR_UNDEFINED));
    }
}