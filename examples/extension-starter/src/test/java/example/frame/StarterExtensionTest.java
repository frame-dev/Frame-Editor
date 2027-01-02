package example.frame;
import ch.framedev.extensions.*;
import org.junit.jupiter.api.Test;
import java.lang.reflect.Proxy;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.jupiter.api.Assertions.*;

class StarterExtensionTest {
    @Test void serviceMetadataAndExplicitCommand()throws Exception{
        var plugin=ServiceLoader.load(FrameExtension.class).findFirst().orElseThrow();
        assertEquals("example.frame.starter",plugin.id());
        var props=new Properties();
        try(var in=plugin.getClass().getClassLoader().getResourceAsStream("META-INF/frame-editor/extension.properties")){
            assertNotNull(in);props.load(in);
        }
        assertEquals(plugin.id(),props.getProperty("id"));assertEquals("1.0.0",props.getProperty("version"));
        var command=new AtomicReference<Runnable>();var status=new AtomicReference<String>();
        var context=(ExtensionContext)Proxy.newProxyInstance(ExtensionContext.class.getClassLoader(),new Class<?>[]{ExtensionContext.class},(proxy,method,args)->{
            return switch(method.getName()){
                case "capabilities"->new ExtensionCapabilities(1,1,Map.of("commands.metadata",1));
                case "registerCommand"->{assertEquals("hello",((ExtensionContext.CommandContribution)args[0]).id());command.set((Runnable)args[1]);yield null;}
                case "status"->{status.set((String)args[0]);yield null;}
                default->throw new AssertionError("Unexpected call: "+method.getName());
            };
        });
        plugin.activate(context);assertNull(status.get(),"Activation must not invoke command");
        assertNotNull(command.get());command.get().run();assertEquals("Hello from the Frame extension starter!",status.get());
        plugin.close();
    }
}