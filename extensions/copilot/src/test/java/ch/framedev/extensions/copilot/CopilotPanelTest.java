package ch.framedev.extensions.copilot;

import ch.framedev.extensions.ExtensionContext;
import javax.swing.*;
import java.awt.*;
import java.lang.reflect.Proxy;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CopilotPanelTest {
    static <T> T edt(Callable<T> call)throws Exception{
        FutureTask<T> task=new FutureTask<>(call);SwingUtilities.invokeAndWait(task);return task.get();
    }
    static <T extends Component> T find(Container c,Class<T> t,java.util.function.Predicate<T> predicate){
        for(Component item:c.getComponents()){
            if(t.isInstance(item)&&predicate.test(t.cast(item)))return t.cast(item);
            if(item instanceof Container panel){T found=find(panel,t,predicate);if(found!=null)return found;}
        }return null;
    }
    static void waitUntil(Callable<Boolean> check)throws Exception{
        for(int i=0;i<100;i++){if(edt(check))return;Thread.sleep(30);}fail("Timed out waiting for panel");
    }
    @Test void chatEntryPointStreamsAndReportsError(@org.junit.jupiter.api.io.TempDir java.nio.file.Path data)throws Exception{
        ExtensionContext context=(ExtensionContext)Proxy.newProxyInstance(ExtensionContext.class.getClassLoader(),new Class<?>[]{ExtensionContext.class},(p,m,a)->switch(m.getName()){
            case "runOnUiThread" -> {SwingUtilities.invokeLater((Runnable)a[0]);yield null;}
            case "projectFolder" -> null;
            case "dataDirectory" -> data;
            case "dirtyDocumentPaths" -> Set.of();
            default -> throw new UnsupportedOperationException(m.getName());
        });
        CopilotProvider provider=new CopilotProvider(){
            public void prepare(){}
            public Auth status(){return new Auth(true,"fixture","Ready");}
            public Auth login(Consumer<String> out){return status();}
            public Auth logout(){return new Auth(false,null,"Disconnected");}
            public String request(String text,Consumer<String> delta)throws Exception{
                if(text.contains("fail-request"))throw new java.io.IOException("Mock failure");
                delta.accept("mock ");delta.accept("response");return "mock response";
            }
            public java.util.List<Model> models(){return java.util.List.of(new Model("fixture-model","Fixture model",java.util.List.of("low","high")));}
            public String request(String text,String model,String effort,Consumer<String> delta)throws Exception{
                if(text.contains("question")){assertEquals("fixture-model",model);assertEquals("high",effort);}
                return request(text,delta);
            }
            public void cancel(){}
            public void close(){}
        };
        CopilotPanel panel=edt(()->{var p=new CopilotPanel(context,provider);p.checkStatus();return p;});
        try{
            JButton send=edt(()->find(panel,JButton.class,b->b.getText().equals("Send")));
            JTextArea prompt=edt(()->find(panel,JTextArea.class,JTextArea::isEditable));
            ch.framedev.assistant.AssistantTranscript output=edt(()->find(panel,ch.framedev.assistant.AssistantTranscript.class,t->!t.isEditable()));
            waitUntil(send::isEnabled);
            edt(()->{find(panel,JButton.class,b->b.getText().equals("Refresh models")).doClick();return null;});
            waitUntil(()->find(panel,JComboBox.class,c->c.getItemCount()==2&&c.getItemAt(1) instanceof CopilotProvider.Model)!=null);
            edt(()->{find(panel,JComboBox.class,c->c.getItemCount()==2&&c.getItemAt(1) instanceof CopilotProvider.Model).setSelectedIndex(1);
                find(panel,JComboBox.class,c->c.getItemCount()==3&&"high".equals(c.getItemAt(2))).setSelectedIndex(2);return null;});
            edt(()->{prompt.setText("question");send.doClick();return null;});
            waitUntil(()->send.isEnabled()&&output.getText().contains("mock response"));
            edt(()->{prompt.setText("fail-request");send.doClick();return null;});
            waitUntil(()->find(panel,JLabel.class,l->l.getText().contains("Mock failure"))!=null);
            assertEquals(1,new CopilotHistory(data).list("fixture",null).size());
            edt(()->{find(panel,JButton.class,b->b.getText().equals("New chat")).doClick();assertFalse(output.getText().contains("mock response"));return null;});
            if(!GraphicsEnvironment.isHeadless()){
                edt(()->{var timer=new javax.swing.Timer(30,null);
                    timer.addActionListener(event->{for(Window window:Window.getWindows())if(window instanceof JDialog dialog&&dialog.isShowing()&&dialog.getTitle().equals("Local Copilot chat history")){
                        var open=find(dialog,JButton.class,b->b.getText().equals("Open"));if(open!=null){timer.stop();open.doClick();}return;}});
                    timer.start();find(panel,JButton.class,b->b.getText().equals("History")).doClick();return null;});
                waitUntil(()->output.getText().contains("mock response"));
                edt(()->{output.updateUI();output.flush();assertTrue(output.getText().contains("mock response"));return null;});
            }
        }finally{edt(()->{panel.close();return null;});}
    }
    @Test void settingsCommandRevokesAutomaticConsent(@org.junit.jupiter.api.io.TempDir java.nio.file.Path data)throws Exception{
        org.junit.jupiter.api.Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        var settings=new java.util.concurrent.ConcurrentHashMap<String,String>();
        settings.put("inlineConsent","fixture");
        var actions=new java.util.HashMap<String,Runnable>();
        ExtensionContext context=(ExtensionContext)Proxy.newProxyInstance(ExtensionContext.class.getClassLoader(),new Class<?>[]{ExtensionContext.class},(p,m,a)->switch(m.getName()){
            case "dataDirectory" -> data;
            case "projectFolder" -> null;
            case "registerWorkbenchAction" -> {actions.put((String)a[0],(Runnable)a[4]);yield null;}
            case "registerProvisioner","onExplicitEnable","onInlineSuggestionTrigger" -> null;
            case "readSetting" -> java.util.Optional.ofNullable(settings.get(a[0]));
            case "writeSetting" -> {settings.put((String)a[0],(String)a[1]);yield null;}
            case "runOnUiThread" -> {SwingUtilities.invokeLater((Runnable)a[0]);yield null;}
            default -> throw new UnsupportedOperationException(m.getName());
        });
        var extension=new CopilotExtension();edt(()->{extension.activate(context);return null;});
        try{
            edt(()->{var timer=new javax.swing.Timer(30,null);var failure=new java.util.concurrent.atomic.AtomicReference<Throwable>();
                timer.addActionListener(event->{for(Window window:Window.getWindows())if(window instanceof JDialog dialog&&dialog.isShowing()&&dialog.getTitle().equals("GitHub Copilot Settings")){
                    timer.stop();try{var check=find(dialog,JCheckBox.class,c->true);assertNotNull(check);assertTrue(check.isSelected());check.doClick();find(dialog,JButton.class,b->"OK".equals(b.getText())).doClick();}
                    catch(Throwable error){failure.set(error);dialog.dispose();}return;}});
                var timeout=new javax.swing.Timer(3000,event->{for(Window window:Window.getWindows())if(window instanceof JDialog dialog&&dialog.isShowing()&&dialog.getTitle().equals("GitHub Copilot Settings"))dialog.dispose();});
                timeout.setRepeats(false);timer.start();timeout.start();actions.get("settings").run();timer.stop();timeout.stop();
                if(failure.get()!=null)throw new AssertionError(failure.get());return null;});
            assertEquals("false",settings.get("inlineEnabled"));assertEquals("",settings.get("inlineConsent"));
        }finally{edt(()->{extension.close();return null;});}
    }
}
