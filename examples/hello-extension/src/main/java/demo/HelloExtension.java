package demo;
import ch.framedev.extensions.*;

public final class HelloExtension implements FrameExtension {
    private ExtensionConsole console;
    private AutoCloseable input;


    public String id() { return "demo.hello"; }
    public String name() { return "Hello Extension"; }
    public void activate(ExtensionContext context) throws Exception {

        try (var in = getClass().getResourceAsStream("/themes/HelloPurple.yml")) {
            if (in != null) context.registerTheme(new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
        }
        context.registerCommand("panel", "Show greeting panel", () -> {
            var panel = new javax.swing.JPanel(new java.awt.BorderLayout());
            var field = new javax.swing.JTextField();
            try { field.setText(context.readSetting("greeting").orElse("Hello from Frame!")); }
            catch (java.io.IOException failure) { context.status(failure.getMessage()); }
            var save = new javax.swing.JButton("Save greeting");
            save.addActionListener(event -> {
                try { context.writeSetting("greeting", field.getText()); context.status("Greeting saved."); }
                catch (java.io.IOException failure) { context.status(failure.getMessage()); }
            });
            panel.add(field, java.awt.BorderLayout.CENTER);
            panel.add(save, java.awt.BorderLayout.SOUTH);
            context.showToolPanel("hello", "Hello Extension", panel, ExtensionContext.DockPosition.LEFT);
        });
        context.registerWorkbenchAction("hello", "Insert greeting", java.util.EnumSet.of(
                ExtensionContext.ActionPlacement.MENU, ExtensionContext.ActionPlacement.TOOLBAR,
                ExtensionContext.ActionPlacement.EDITOR_CONTEXT), null, () -> {
            context.replaceSelection("Hello from a Frame extension!");
            context.status("Hello extension ran.");
        });
        context.onWorkspaceEvent(event -> {
            if (console != null) console.status("Workspace: " + event.type());
        });
        context.registerCommand("console", "Show greeting console", () -> {
            try {
                if (input != null) input.close();
                console = context.openConsole("hello-console", "Hello Console", ExtensionContext.DockPosition.BOTTOM);
                console.append("Type anything and press Enter.\n");
                console.progress(100, "Ready");
                input=console.onInput(line -> console.append("You entered: "+line+"\n"));
            } catch(Exception failure) { context.status(failure.getMessage()); }
        });
    }
    @Override public void close() throws Exception {
        try {
            if(input!=null) input.close();
        } finally {
            input=null;
            if(console!=null)console.close();
            console=null;

        }
    }
}
