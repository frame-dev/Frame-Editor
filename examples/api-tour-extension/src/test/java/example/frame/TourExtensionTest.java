package example.frame;
import ch.framedev.extensions.*;
import org.junit.jupiter.api.Test;
import java.lang.reflect.Proxy;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
class TourExtensionTest {
    @Test void allContributionsRegisterWithoutExecutingUserActions()throws Exception{
        var calls=new HashMap<String,List<Object[]>>();
        var ctx=(ExtensionContext)Proxy.newProxyInstance(ExtensionContext.class.getClassLoader(),new Class<?>[]{ExtensionContext.class},(proxy,m,args)->{
            if(!(m.getName().startsWith("register")||m.getName().startsWith("on")))throw new AssertionError("Activation unexpectedly executed "+m.getName());
            calls.computeIfAbsent(m.getName(),k->new ArrayList<>()).add(args);return null;
        });
        var extension=ServiceLoader.load(FrameExtension.class).findFirst().orElseThrow();extension.activate(ctx);
        for(String required:List.of("registerSettingsSchema","registerConfiguration","registerContextAction","registerTreeView","registerStatusItem","registerMarkerProvider","registerSnippet","registerTemplate","registerProjectTask","onDocumentEvent","registerProvisioner","registerProjectTestRunner","onExplicitEnable"))assertTrue(calls.containsKey(required),required);
        var schema=(ExtensionSettingsSchema)calls.get("registerSettingsSchema").getFirst()[0];assertEquals(Map.of("oldLabel","label"),schema.migrations().getFirst().renames());
        assertEquals(6,calls.get("registerCommand").size());extension.close();
    }
}
