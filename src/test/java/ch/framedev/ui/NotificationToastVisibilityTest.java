package ch.framedev.ui;

import ch.framedev.config.Yaml;
import ch.framedev.extensions.NotificationContent;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import javax.swing.*;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.nio.file.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

class NotificationToastVisibilityTest {
    static <T>T edt(Callable<T> work)throws Exception{var task=new FutureTask<>(work);SwingUtilities.invokeAndWait(task);return task.get(15,TimeUnit.SECONDS);}
    @Test void actualLayeredWindowPaintAndDockVisibility(@TempDir Path root)throws Exception{
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        String old=System.getProperty("user.home");try{System.setProperty("user.home",root.resolve("home").toString());Yaml.install();
            var prefs=Yaml.read(Yaml.HOME.resolve("settings.yml"));prefs.data().put("autoUpdateLanguageServers",false);prefs.data().put("languageServers",false);prefs.save(Yaml.HOME.resolve("settings.yml"));
        }finally{System.setProperty("user.home",old);}
        Editor editor=edt(()->new Editor(new String[0]));
        try{
            var chat=new JPanel();chat.setBackground(Color.MAGENTA);
            edt(()->{editor.notifyUser("Before window","Queued until shown",false);editor.setSize(950,640);editor.setVisible(true);editor.terminals.docks.pin("Chat fixture",DockManager.Position.RIGHT);editor.terminals.panel("Chat fixture",chat);editor.validate();return null;});
            edt(()->{assertPainted(editor);editor.notifyUser("Startup fixture","Visible toast",false);assertPainted(editor);return null;});
            edt(()->{editor.actions.get("notifications").actionPerformed(null);editor.validate();assertFalse(card(editor).isVisible());editor.notifyUser("Open history","Should stay in history",false);assertFalse(card(editor).isVisible(),"Selected visible Notification Center should suppress toast");return null;});
            edt(()->{
                for(String name:java.util.List.of("Shades of Purple","Light")){
                    var theme=editor.config.themes.get(name);assertNotNull(theme,name);editor.config.theme=theme;editor.apply(theme);editor.validate();
                    var right=editor.terminals.docks.group(DockManager.Position.RIGHT);var center=(Container)right.getSelectedComponent();
                    var title=find(center,JLabel.class,c->"notificationCenterTitle".equals(c.getName()));
                    var clear=find(center,JButton.class,c->"Clear all".equals(c.getText()));
                    var item=find(center,JPanel.class,c->"notificationHistoryCard".equals(c.getName()));
                    assertNotNull(title);assertNotNull(clear);assertNotNull(item);
                    assertTrue(title.isShowing());assertEquals(theme.color("foreground"),title.getForeground());
                    assertEquals(theme.color("foreground"),clear.getForeground());
                    assertNotEquals(Color.WHITE,clear.getBackground());
                    assertNotEquals(theme.color("sidebar"),item.getBackground());
                    var painted=new BufferedImage(center.getWidth(),center.getHeight(),BufferedImage.TYPE_INT_RGB);
                    var g=painted.getGraphics();center.printAll(g);g.dispose();
                    assertTrue(painted.getWidth()>0);
                }
                return null;
            });
            edt(()->{var right=editor.terminals.docks.group(DockManager.Position.RIGHT);right.setSelectedComponent(chat);editor.validate();
                editor.notifications.postRich("Hidden history",NotificationContent.markdown("**Rich toast**"),true,null,null);assertPainted(editor);return null;});
            edt(()->{editor.setSize(770,500);editor.validate();return null;});
            edt(()->{assertPainted(editor);editor.terminals.docks.collapse(DockManager.Position.RIGHT);editor.validate();editor.notifyUser("Collapsed","Toast must remain visible",false);assertPainted(editor);return null;});
            edt(()->{var field=Notifications.class.getDeclaredField("timeout");field.setAccessible(true);var timer=(Timer)field.get(editor.notifications);timer.setInitialDelay(50);timer.restart();return null;});
            long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(3);while(edt(()->card(editor).isVisible())&&System.nanoTime()<deadline)Thread.sleep(20);
            assertFalse(edt(()->card(editor).isVisible()),"Toast timer did not dismiss");
        }finally{edt(()->{editor.dispose();return null;});}
    }
    static <T extends Component>T find(Container parent,Class<T> type,java.util.function.Predicate<T> filter){
        for(Component c:parent.getComponents()){if(type.isInstance(c)&&filter.test(type.cast(c)))return type.cast(c);
            if(c instanceof Container child){var found=find(child,type,filter);if(found!=null)return found;}}
        return null;
    }
    static JComponent card(Editor e){for(Component c:e.getLayeredPane().getComponents())if("frameNotification".equals(c.getName()))return (JComponent)c;throw new AssertionError("Toast not attached");}
    static void assertPainted(Editor e){
        var layer=e.getLayeredPane();var toast=card(e);e.validate();toast.doLayout();
        assertTrue(toast.isShowing());Rectangle bounds=toast.getBounds();
        assertEquals(layer.getWidth()-12,bounds.x+bounds.width);assertEquals(layer.getHeight()-32,bounds.y+bounds.height);
        Component hit=SwingUtilities.getDeepestComponentAt(layer,bounds.x+12,bounds.y+12);
        assertTrue(hit==toast||SwingUtilities.isDescendingFrom(hit,toast),"Toast obscured by "+hit);
        BufferedImage before=new BufferedImage(layer.getWidth(),layer.getHeight(),BufferedImage.TYPE_INT_RGB),after=new BufferedImage(layer.getWidth(),layer.getHeight(),BufferedImage.TYPE_INT_RGB);
        Graphics g=before.getGraphics();layer.printAll(g);g.dispose();toast.setVisible(false);
        g=after.getGraphics();layer.printAll(g);g.dispose();toast.setVisible(true);
        int changed=0;for(int y=bounds.y;y<bounds.y+bounds.height;y+=3)for(int x=bounds.x;x<bounds.x+bounds.width;x+=3)if(before.getRGB(x,y)!=after.getRGB(x,y))changed++;
        assertTrue(changed>100,"Toast not painted in true layered window composition; changed pixels="+changed);
        System.out.println("Toast painted bottom-right at "+bounds+" changed sample pixels="+changed);
    }
}