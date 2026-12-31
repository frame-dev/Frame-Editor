package demo;

import ch.framedev.extensions.FrameExtension;
import ch.framedev.extensions.ExtensionContext;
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
            assertEquals("1.2.0",metadata.getProperty("version"));
            assertEquals("1.0.3",metadata.getProperty("minFrameVersion"));
            var context=new TestContext();
            extension.activate(context);
            assertNotNull(context.theme);
            assertTrue(context.theme.contains("Hello Purple"));
            assertNotNull(context.syntax);
            assertTrue(context.syntax.contains("HelloScript"));
            assertTrue(context.syntax.contains("extensions: [hello, hscript]"));
            assertEquals(Set.of("hello","panel","console"),context.commands.keySet());
            SwingUtilities.invokeAndWait(()->context.commands.get("hello").run());
            assertEquals("Hello from a Frame extension!",context.inserted);
            assertEquals("Hello extension ran.",context.status);
            assertTrue(context.actionPlacements.contains(ExtensionContext.ActionPlacement.TOOLBAR));
            assertTrue(context.actionPlacements.contains(ExtensionContext.ActionPlacement.MENU));
            assertEquals("Greetings",context.actionGroup);
            assertEquals(16,context.actionIcon.getIconWidth());assertEquals(16,context.actionIcon.getIconHeight());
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
            assertEquals(ExtensionContext.DockPosition.LEFT,context.panelPosition);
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
    @Test void consoleInputAndCloseReleaseOwnedResources()throws Exception{
        var extension=new HelloExtension();var context=new TestContext();extension.activate(context);
        SwingUtilities.invokeAndWait(()->{
            context.commands.get("console").run();assertEquals("hello-console",context.consoleId);
            assertEquals(ExtensionContext.DockPosition.BOTTOM,context.consolePosition);
            context.workspaceListener.accept(new ExtensionContext.WorkspaceEvent(ExtensionContext.WorkspaceEventType.ACTIVE_FILE_CHANGED,java.nio.file.Path.of("."),null));
            assertEquals("Workspace: ACTIVE_FILE_CHANGED",context.console.status);
            assertNotNull(context.console.listener);context.console.listener.accept("test");
            assertTrue(context.console.output.toString().contains("You entered: test"));
        });
        extension.close();assertTrue(context.console.closed);assertNull(context.console.listener);
    }
    @Test void typedSettingControlsFileLifecycleOutput()throws Exception{
        var extension=new HelloExtension();var context=new TestContext();extension.activate(context);
        assertSame(HelloExtension.LOG_FILE_EVENTS,context.schemas.get("logFileEvents"));
        assertTrue(context.settingValue(HelloExtension.LOG_FILE_EVENTS));
        SwingUtilities.invokeAndWait(()->{
            context.commands.get("console").run();
            var project=java.nio.file.Path.of("project");var active=project.resolve("active.java");var file=project.resolve("other.java");
            for(var type:java.util.List.of(ExtensionContext.WorkspaceEventType.FILE_OPENED,ExtensionContext.WorkspaceEventType.FILE_SAVED,ExtensionContext.WorkspaceEventType.FILE_CLOSED)){
                context.workspaceListener.accept(new ExtensionContext.WorkspaceEvent(type,project,active,file));
                assertTrue(context.console.output.toString().contains(type+": other.java"));
            }
            String before=context.console.output.toString();context.structuredValues.put("logFileEvents","false");
            context.workspaceListener.accept(new ExtensionContext.WorkspaceEvent(ExtensionContext.WorkspaceEventType.FILE_SAVED,project,active,file));
            assertEquals(before,context.console.output.toString());
            // Legacy custom panel settings remain independent of the structured schema.
            context.settings.put("greeting","legacy setting");assertEquals("legacy setting",context.readSetting("greeting").orElseThrow());
        });
        extension.close();
    }
}