package ch.framedev.extensions.copilot;

import ch.framedev.extensions.ExtensionContext;
import java.io.IOException;
import java.lang.reflect.Proxy;
import java.nio.file.*;
import java.util.Optional;
import java.util.concurrent.atomic.*;
import javax.swing.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class CopilotConsentTest {
    @TempDir Path data;

    @Test void unapprovedStatusDoesNotAccessProviderDataOrProvision() throws Exception {
        var context=(ExtensionContext)Proxy.newProxyInstance(ExtensionContext.class.getClassLoader(),new Class<?>[]{ExtensionContext.class},(p,m,a)->switch(m.getName()){
            case "readSetting" -> Optional.empty();
            case "dataDirectory","installManagedTool" -> throw new AssertionError("Unapproved status must not prepare the provider");
            default -> throw new UnsupportedOperationException(m.getName());
        });
        try(var backend=new CopilotBackend(context)){
            var status=backend.status();
            assertFalse(status.authenticated());
            assertEquals("Sign in with GitHub",status.detail());
        }
    }

    @Test void freshOpenAndExplicitCheckDoNotProvisionButApprovedOpenChecksStatus() throws Exception {
        var approved=new AtomicBoolean();
        var dataCalls=new AtomicInteger();
        var enable=new AtomicReference<Runnable>();
        var reopen=new AtomicReference<Runnable>();
        var panel=new AtomicReference<JComponent>();
        var context=(ExtensionContext)Proxy.newProxyInstance(ExtensionContext.class.getClassLoader(),new Class<?>[]{ExtensionContext.class},(p,m,a)->switch(m.getName()){
            case "readSetting" -> approved.get()?Optional.of("true"):Optional.empty();
            case "dataDirectory" -> {
                // The first call is purely local history. Deliberately reject subsequent
                // provider preparation so even the approved fixture cannot start a real CLI.
                if(dataCalls.incrementAndGet()==1)yield data;
                throw new IOException("Synthetic provider preparation");
            }
            case "projectFolder" -> null;
            case "registerProvisioner","onInlineSuggestionTrigger" -> null;
            case "onExplicitEnable" -> {enable.set((Runnable)a[0]);yield null;}
            case "registerWorkbenchAction" -> {if(a[0].equals("chat"))reopen.set((Runnable)a[4]);yield null;}
            case "showRightToolPanel" -> {panel.set((JComponent)a[2]);yield null;}
            case "runOnUiThread" -> {SwingUtilities.invokeLater((Runnable)a[0]);yield null;}
            case "installManagedTool" -> throw new AssertionError("No CLI installation during test");
            default -> throw new UnsupportedOperationException(m.getName());
        });
        var extension=new CopilotExtension();
        CopilotPanelTest.edt(()->{extension.activate(context);enable.get().run();return null;});
        try{
            var login=CopilotPanelTest.edt(()->CopilotPanelTest.find(panel.get(),JButton.class,b->b.getText().equals("Sign in")));
            var send=CopilotPanelTest.edt(()->CopilotPanelTest.find(panel.get(),JButton.class,b->b.getText().equals("Send")));
            assertNotNull(login);assertNotNull(send);
            CopilotPanelTest.edt(()->{
                assertTrue(login.isEnabled(),"Sign in must be immediately possible");
                assertFalse(send.isEnabled());
                reopen.get().run();
                assertTrue(login.isEnabled(),"Opening again must not start unapproved provider work");
                CopilotPanelTest.find(panel.get(),JButton.class,b->b.getText().equals("Check connection")).doClick();
                return null;
            });
            CopilotPanelTest.waitUntil(()->login.isEnabled()&&CopilotPanelTest.find(panel.get(),JLabel.class,l->l.getText().equals("Sign in with GitHub"))!=null);
            assertEquals(1,dataCalls.get(),"Only local history may access extension data before consent");
            assertFalse(Files.exists(data.resolve("copilot-home")));
            assertFalse(Files.exists(data.resolve("provider-work")));
            approved.set(true);
            CopilotPanelTest.edt(()->{reopen.get().run();assertFalse(login.isEnabled(),"Approved connection check starts asynchronously");return null;});
            CopilotPanelTest.waitUntil(()->CopilotPanelTest.find(panel.get(),JLabel.class,l->l.getText().contains("Synthetic provider preparation"))!=null);
            assertEquals(2,dataCalls.get(),"Approved panel rechecks provider status");
            assertFalse(send.isEnabled(),"Synthetic connection failure never authenticates");
        }finally{CopilotPanelTest.edt(()->{extension.close();return null;});}
    }
}
