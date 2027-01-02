package ch.framedev.ui;

import ch.framedev.extensions.ExtensionSetting;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import javax.swing.*;
import java.awt.*;
import java.nio.file.*;
import java.util.List;
import java.util.Map;
import java.io.IOException;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

class ExtensionSettingsTest {
    static <T>T edt(Callable<T> c)throws Exception {var f=new FutureTask<>(c);SwingUtilities.invokeAndWait(f);return f.get();}
    static <T extends Component>T find(Container p,Class<T> type,java.util.function.Predicate<T> filter){
        for(Component c:p.getComponents()){
            if(type.isInstance(c)&&filter.test(type.cast(c)))return type.cast(c);
            if(c instanceof Container child){var result=find(child,type,filter);if(result!=null)return result;}
        }return null;
    }
    static JButton button(Container p,String label){return find(p,JButton.class,b->label.equals(b.getText()));}
    static JDialog dialog(String title){for(Window w:Window.getWindows())if(w instanceof JDialog d&&d.isShowing()&&d.getTitle().equals(title))return d;return null;}
    @Test void schemaValidation(){
        assertThrows(IllegalArgumentException.class,()->ExtensionSetting.integer("count","Count",4,1,3));
        assertThrows(IllegalArgumentException.class,()->ExtensionSetting.bool("../bad","Bad",true));
        assertThrows(IllegalArgumentException.class,()->ExtensionSetting.choice("mode","Mode","wrong",List.of(new ExtensionSetting.Choice("a","A"))));
        assertThrows(IllegalArgumentException.class,()->ExtensionSetting.bool("flag","Flag",true).parse("TRUE"));
        assertThrows(IllegalArgumentException.class,()->ExtensionSetting.integer("count","Count",2,1,3).parse("999"));
    }
    @Test void portableApplyOnlyReviewedCompatiblePrimitiveSettings(@TempDir Path root)throws Exception{
        String id="portable.fixture."+java.util.UUID.randomUUID();
        var flag=ExtensionSetting.bool("flag","Flag",false);
        var count=ExtensionSetting.integer("count","Count",2,1,8);
        var secret=ExtensionSetting.string("text","Text","secret-default");
        var token=ExtensionSetting.integer("tokenCount","Sensitive",1,1,99);
        var owner=new ExtensionSettings.Owner(id,"Portable fixture",List.of(flag,count,secret,token));
        ExtensionSettings.save(owner,Map.of("flag","false","count","2","text","private-value","tokenCount","9"));
        var captured=ExtensionSettings.capturePortable(owner);
        assertEquals(Map.of("flag",false,"count",2),captured);
        ExtensionSettings.applyPortable(owner,Map.of("flag",true,"count",4),captured);
        assertEquals(true,ExtensionSettings.read(id,flag));assertEquals(4,ExtensionSettings.read(id,count));
        assertEquals("private-value",ExtensionSettings.read(id,secret));assertEquals(9,ExtensionSettings.read(id,token));
        assertThrows(IOException.class,()->ExtensionSettings.applyPortable(owner,Map.of("count",5),captured));
        assertThrows(IllegalArgumentException.class,()->ExtensionSettings.applyPortable(owner,Map.of("count",99),ExtensionSettings.capturePortable(owner)));
        assertThrows(IllegalArgumentException.class,()->ExtensionSettings.applyPortable(owner,Map.of("tokenCount",3),captured));
        assertEquals(4,ExtensionSettings.read(id,count));
        PortableProfileDialog.rollbackReviewedExtension(owner,Map.of("flag",true,"count",4),captured,()->List.of(owner));
        assertEquals(false,ExtensionSettings.read(id,flag));assertEquals(2,ExtensionSettings.read(id,count));
        assertEquals("private-value",ExtensionSettings.read(id,secret));assertEquals(9,ExtensionSettings.read(id,token));
        assertThrows(IOException.class,()->PortableProfileDialog.rollbackReviewedExtension(owner,Map.of("count",4),captured,()->List.of(owner)));
    }    @Test void portableOwnerMustBeEnabledCompatibleAndReviewedAgain(){
        var flag=ExtensionSetting.bool("flag","Flag",false);
        var misleading=ExtensionSetting.integer("count","API token",2,1,8);
        var owner=new ExtensionSettings.Owner("portable.review.fixture","Fixture",List.of(flag,misleading));
        assertFalse(ExtensionSettings.canTransfer(misleading));
        var data=new ch.framedev.config.PortableProfile("Dev",ch.framedev.config.ProfilePreferences.EMPTY,Map.of(owner.id(),Map.of("flag",true)));
        assertTrue(PortableProfileDialog.compatibleOwners(data,List.of()).isEmpty());
        var incompatible=new ExtensionSettings.Owner(owner.id(),"Fixture",List.of(ExtensionSetting.integer("flag","Flag",1,1,2)));
        assertTrue(PortableProfileDialog.compatibleOwners(data,List.of(incompatible)).isEmpty());
        assertEquals(Map.of(owner.id(),owner),PortableProfileDialog.compatibleOwners(data,List.of(owner)));
        assertThrows(IOException.class,()->PortableProfileDialog.applyReviewedExtension(owner,Map.of("flag",true),Map.of("flag",false),List::of));
        assertThrows(IOException.class,()->PortableProfileDialog.applyReviewedExtension(owner,Map.of("flag",true),Map.of("flag",false),()->List.of(incompatible)));
    }    @Test void actualManagerEditsJarSettingsAndRetainsAcrossDisable(@TempDir Path root)throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        var compiler=javax.tools.ToolProvider.getSystemJavaCompiler();Assumptions.assumeTrue(compiler!=null);
        String original=System.getProperty("user.home");Path home=Files.createDirectory(root.resolve("home"));
        try{System.setProperty("user.home",home.toString());ch.framedev.config.Yaml.install();}
        finally{System.setProperty("user.home",original);}
        assertTrue(ch.framedev.config.Yaml.HOME.startsWith(home));
        Path directory=Files.createDirectories(ch.framedev.config.Yaml.HOME.resolve("extensions"));
        Path classes=Files.createDirectory(root.resolve("classes"));
        Path source=Files.writeString(root.resolve("Demo.java"),"""
          package sample;
          import ch.framedev.extensions.*;
          import java.util.*;
          public class Demo implements FrameExtension {
            public String id(){return "settings.sample";}
            public String name(){return "Settings sample";}
            public void activate(ExtensionContext c){
              var text=ExtensionSetting.string("text","Text","hello");
              var flag=ExtensionSetting.bool("flag","Flag",false);
              var count=ExtensionSetting.integer("count","Count",2,1,8);
              var mode=ExtensionSetting.choice("mode","Mode","a",List.of(new ExtensionSetting.Choice("a","Alpha"),new ExtensionSetting.Choice("b","Beta")));
              for(var field:List.of(text,flag,count,mode))c.registerSetting(field);
              c.registerCommand("read","Read settings",()->{
                try {c.status(c.settingValue(text)+":"+c.settingValue(flag)+":"+c.settingValue(count)+":"+c.settingValue(mode));}
                catch(Exception ex){throw new RuntimeException(ex);}
              });
            }
          }
          """);
        assertEquals(0,compiler.run(null,null,null,"--release","25","-cp",System.getProperty("java.class.path"),"-d",classes.toString(),source.toString()));
        Path jar=directory.resolve("settings.jar");
        try(var output=new java.util.jar.JarOutputStream(Files.newOutputStream(jar));var paths=Files.walk(classes)){
            for(Path f:paths.filter(Files::isRegularFile).toList()){output.putNextEntry(new java.util.jar.JarEntry(classes.relativize(f).toString().replace((char)92,'/')));Files.copy(f,output);output.closeEntry();}
            output.putNextEntry(new java.util.jar.JarEntry("META-INF/services/ch.framedev.extensions.FrameExtension"));output.write("sample.Demo".getBytes());output.closeEntry();
        }
        Editor editor=edt(()->new Editor(new String[0]));
        try {
            var field=Editor.class.getDeclaredField("extensions");field.setAccessible(true);var host=(ExtensionHost)field.get(editor);
            edt(()->{host.activate(jar);return null;});
            String action="extension.settings.sample.read";
            assertEquals("hello:false:2:a",edt(()->{editor.actions.get(action).actionPerformed(null);return editor.status.getText();}));
            edit(host,false);
            assertEquals("hello:false:2:a",edt(()->{editor.actions.get(action).actionPerformed(null);return editor.status.getText();}));
            edit(host,true);
            assertEquals("changed:true:7:b",edt(()->{editor.actions.get(action).actionPerformed(null);return editor.status.getText();}));
            edt(()->{host.disableExtension("settings.jar");assertNull(editor.actions.get(action));host.activate(jar);return null;});
            assertEquals("changed:true:7:b",edt(()->{editor.actions.get(action).actionPerformed(null);return editor.status.getText();}));
            assertEquals("hello",ExtensionSettings.read("other.owner",ExtensionSetting.string("text","Text","hello")));
        }finally{edt(()->{editor.dispose();return null;});}
    }
    static void edit(ExtensionHost host,boolean save)throws Exception{
        edt(()->{
            var failure=new java.util.concurrent.atomic.AtomicReference<Throwable>();
            var watchdog=new Timer(8000,event->{
                failure.set(new AssertionError("Extension settings dialogs did not complete"));
                for(Window window:Window.getWindows())if(window instanceof JDialog d&&d.isShowing()&&(d.getTitle().equals("Extensions")||d.getTitle().equals("Settings sample - Extension settings")))d.dispose();
            });watchdog.setRepeats(false);watchdog.start();
            var timer=new Timer(50,null);timer.addActionListener(event->{
                JDialog manager=dialog("Extensions");if(manager==null)return;
                timer.stop();
                try{
                    var list=find(manager,JList.class,l->true);assertNotNull(list);list.setSelectedValue("settings.jar",true);
                    var nested=new Timer(50,null);nested.addActionListener(ev->{
                        JDialog settings=dialog("Settings sample - Extension settings");if(settings==null)return;
                        nested.stop();
                        try{
                            find(settings,JTextField.class,t->"extensionSetting.text".equals(t.getName())).setText("changed");
                            find(settings,JCheckBox.class,t->"extensionSetting.flag".equals(t.getName())).setSelected(true);
                            var count=find(settings,JTextField.class,t->"extensionSetting.count".equals(t.getName()));
                            count.setText("99");
                            find(settings,JComboBox.class,t->"extensionSetting.mode".equals(t.getName())).setSelectedIndex(1);
                            if(save){button(settings,"Save").doClick();assertTrue(settings.isShowing());count.setText("7");button(settings,"Save").doClick();}
                            else button(settings,"Cancel").doClick();
                        }catch(Throwable ex){failure.set(ex);settings.dispose();}
                    });nested.start();
                    button(manager,"Extension settings").doClick();
                    nested.stop();
                }catch(Throwable ex){failure.set(ex);}
                finally{manager.dispose();}
            });timer.start();
            host.show();timer.stop();watchdog.stop();
            if(failure.get()!=null)throw new AssertionError(failure.get());
            return null;
        });
    }
}