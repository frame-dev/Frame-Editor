package demo;

import ch.framedev.extensions.FrameExtension;
import org.junit.jupiter.api.Test;
import javax.swing.*;
import java.awt.BorderLayout;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class HelloExtensionTest {
    @Test void discoveryMetadataAndCommands() throws Exception {
        try(var extension=ServiceLoader.load(FrameExtension.class).stream()
                .map(ServiceLoader.Provider::get).filter(e->e.id().equals("demo.hello")).findFirst().orElseThrow()) {
            var metadata=new Properties();
            try(var in=HelloExtension.class.getResourceAsStream("/META-INF/frame-editor/extension.properties")){
                assertNotNull(in);metadata.load(in);
            }
            assertEquals(extension.id(),metadata.getProperty("id"));
            assertEquals("1.1.0",metadata.getProperty("version"));
            assertEquals("1.0.2",metadata.getProperty("minFrameVersion"));
            var context=new TestContext();
            extension.activate(context);
            assertNotNull(context.theme);
            assertTrue(context.theme.contains("Hello Purple"));
            assertEquals(Set.of("hello","panel"),context.commands.keySet());
            SwingUtilities.invokeAndWait(()->context.commands.get("hello").run());
            assertEquals("Hello from a Frame extension!",context.inserted);
            assertEquals("Hello extension ran.",context.status);
        }
    }

    @Test void greetingPanelLoadsAndPersistsSettings() throws Exception {
        var extension=new HelloExtension();
        var context=new TestContext();
        context.settings.put("greeting","Saved before");
        extension.activate(context);
        SwingUtilities.invokeAndWait(()->{
            context.commands.get("panel").run();
            assertEquals("hello",context.panelId);
            assertEquals("Hello Extension",context.panelTitle);
            var layout=(BorderLayout)context.panel.getLayout();
            var field=(JTextField)layout.getLayoutComponent(BorderLayout.CENTER);
            var save=(JButton)layout.getLayoutComponent(BorderLayout.SOUTH);
            assertEquals("Saved before",field.getText());
            field.setText("Updated greeting"); save.doClick(0);
            assertEquals("Updated greeting",context.settings.get("greeting"));
            assertEquals("Greeting saved.",context.status);
            context.commands.get("panel").run();
            assertEquals("Updated greeting",((JTextField)((BorderLayout)context.panel.getLayout())
                    .getLayoutComponent(BorderLayout.CENTER)).getText());
        });
    }
}
