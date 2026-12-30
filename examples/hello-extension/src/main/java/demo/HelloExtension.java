package demo;
import ch.framedev.extensions.*;
public final class HelloExtension implements FrameExtension {
    public String id() { return "demo.hello"; }
    public String name() { return "Hello Extension"; }
    public void activate(ExtensionContext context) throws Exception {
        try (var in = getClass().getResourceAsStream("/themes/HelloPurple.yml")) {
            if (in != null) context.registerTheme(new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
        }
        context.registerCommand("hello", "Insert greeting", () -> {
            context.replaceSelection("Hello from a Frame extension!");
            context.status("Hello extension ran.");
        });
    }
}
