package demo;
import ch.framedev.extensions.*;

public final class HelloExtension implements FrameExtension {
    static final ExtensionSetting<Boolean> LOG_FILE_EVENTS = ExtensionSetting.bool("logFileEvents", "Log file events in greeting console", true);
    private ExtensionConsole console;
    private AutoCloseable input;


    public String id() { return "demo.hello"; }
    public String name() { return "Hello Extension"; }
    public void activate(ExtensionContext context) throws Exception {
        context.registerSetting(LOG_FILE_EVENTS);

        // The new host automatically applies this bundled syntax to .hello/.hscript files.
        try (var in = getClass().getResourceAsStream("/languages/HelloScript.yml")) {
            if (in == null) throw new java.io.IOException("Missing HelloScript syntax");
            try {
                context.registerSyntax(new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
            } catch (UnsupportedOperationException | NoSuchMethodError olderHost) {
                // This sample still works on its declared minimum host, where
                // automatic syntax registration is not yet available.
            }
        }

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
                ExtensionContext.ActionPlacement.EDITOR_CONTEXT), null, "Greetings", greetingIcon(), () -> {
            context.replaceSelection("Hello from a Frame extension!");
            context.status("Hello extension ran.");
        });
        context.onWorkspaceEvent(event -> {
            if (console == null) return;
            console.status("Workspace: " + event.type());
            // Read the typed value when handling the event so changes apply immediately.
            try {
                if (event.file() != null && context.settingValue(LOG_FILE_EVENTS)
                        && java.util.EnumSet.of(ExtensionContext.WorkspaceEventType.FILE_OPENED,
                            ExtensionContext.WorkspaceEventType.FILE_SAVED,
                            ExtensionContext.WorkspaceEventType.FILE_CLOSED).contains(event.type()))
                    console.append(event.type() + ": " + event.file().getFileName() + "\n");
            } catch (java.io.IOException failure) { context.status(failure.getMessage()); }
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
    private static javax.swing.Icon greetingIcon() {
        return new javax.swing.Icon() {
            public int getIconWidth(){return 16;}
            public int getIconHeight(){return 16;}
            public void paintIcon(java.awt.Component c,java.awt.Graphics graphics,int x,int y){
                var g=graphics.create();
                try { g.setColor(c.getForeground()); g.drawLine(x+3,y+3,x+3,y+12); g.drawLine(x+12,y+3,x+12,y+12); g.drawLine(x+3,y+7,x+12,y+7); }
                finally { g.dispose(); }
            }
        };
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
