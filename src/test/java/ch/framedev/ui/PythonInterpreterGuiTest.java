package ch.framedev.ui;
import ch.framedev.config.Yaml;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import javax.swing.*;
import java.awt.*;
import java.nio.file.*;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.jupiter.api.Assertions.*;
class PythonInterpreterGuiTest {
    @TempDir static Path home;
    @BeforeAll static void setup() throws Exception {
        String old=System.getProperty("user.home");try{
            System.setProperty("user.home",home.toString());Yaml.install();
            Path file=Yaml.HOME.resolve("settings.yml");var settings=Yaml.read(file);
            settings.data().put("languageServers",false);settings.data().put("autoUpdateLanguageServers",false);settings.save(file);
        }finally{System.setProperty("user.home",old);}
    }
    @Test void languageExtensionsShowsBrokenProjectInterpreter(@TempDir Path project) throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        Files.createDirectory(project.resolve(".venv"));
        var status=new AtomicReference<String>();
        var foundButtons=new AtomicReference<Boolean>(false);
        SwingUtilities.invokeAndWait(()->{
            Editor e=null; Timer timer=null;
            try {
                e=new Editor(new String[0]);e.folder(project);
                int[] ticks={0};
                timer=new Timer(60,event->{
                    for(Window window:Window.getWindows())if(window instanceof JDialog dialog && dialog.isShowing() && dialog.getTitle().equals("Language Extensions")){
                        JTextArea text=find(dialog,JTextArea.class,"pythonInterpreterStatus");
                        if(text!=null && text.getText().contains("Interpreter is missing")) {
                            status.set(text.getText());
                            foundButtons.set(button(dialog,"Select interpreter…") && button(dialog,"Detect automatically") && button(dialog,"Install Python") && button(dialog,"Create Virtual Environment"));
                            dialog.dispose();
                        }else if(++ticks[0]>150)dialog.dispose();
                    }
                });
                timer.start();
                ServerManager.show(e,"python");
            }catch(Exception error){throw new AssertionError(error);}
            finally{if(timer!=null)timer.stop();if(e!=null)e.dispose();}
        });
        assertNotNull(status.get());
        assertTrue(status.get().contains(".venv"));
        assertTrue(foundButtons.get());
    }
    private static <T extends Component> T find(Container root,Class<T> type,String name){
        for(Component child:root.getComponents()){
            if(type.isInstance(child)&&name.equals(child.getName()))return type.cast(child);
            if(child instanceof Container nested){var value=find(nested,type,name);if(value!=null)return value;}
        }return null;
    }
    private static boolean button(Container root,String name){
        for(Component child:root.getComponents()){
            if(child instanceof JButton b&&name.equals(b.getText()))return true;
            if(child instanceof Container nested&&button(nested,name))return true;
        }return false;
    }
}
