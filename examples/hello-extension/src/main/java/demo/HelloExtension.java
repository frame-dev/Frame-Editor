package demo;
import ch.framedev.extensions.*;
public final class HelloExtension implements FrameExtension {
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
            context.showRightToolPanel("hello", "Hello Extension", panel);
        });
        context.registerCommand("hello", "Insert greeting", () -> {
            context.replaceSelection("Hello from a Frame extension!");
            context.status("Hello extension ran.");
        });
    }
}
