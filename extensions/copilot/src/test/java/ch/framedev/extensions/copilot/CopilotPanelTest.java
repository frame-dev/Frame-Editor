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
    @Test void chatEntryPointStreamsAndReportsError()throws Exception{
        ExtensionContext context=(ExtensionContext)Proxy.newProxyInstance(ExtensionContext.class.getClassLoader(),new Class<?>[]{ExtensionContext.class},(p,m,a)->switch(m.getName()){
            case "runOnUiThread" -> {SwingUtilities.invokeLater((Runnable)a[0]);yield null;}
            case "projectFolder" -> null;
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
            public void cancel(){}
            public void close(){}
        };
        CopilotPanel panel=edt(()->{var p=new CopilotPanel(context,provider);p.checkStatus();return p;});
        try{
            JButton send=edt(()->find(panel,JButton.class,b->b.getText().equals("Send")));
            JTextArea prompt=edt(()->find(panel,JTextArea.class,JTextArea::isEditable));
            JTextArea output=edt(()->find(panel,JTextArea.class,t->!t.isEditable()));
            waitUntil(send::isEnabled);
            edt(()->{prompt.setText("question");send.doClick();return null;});
            waitUntil(()->send.isEnabled()&&output.getText().contains("mock response"));
            edt(()->{prompt.setText("fail-request");send.doClick();return null;});
            waitUntil(()->find(panel,JLabel.class,l->l.getText().contains("Mock failure"))!=null);
        }finally{edt(()->{panel.close();return null;});}
    }
}
