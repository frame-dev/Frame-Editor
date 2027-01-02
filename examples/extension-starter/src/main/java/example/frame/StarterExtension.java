package example.frame;
import ch.framedev.extensions.ExtensionContext;
import ch.framedev.extensions.FrameExtension;
import java.util.List;
import java.util.Set;

/** Minimal copyable extension: a discoverable command that acts only when invoked. */
public final class StarterExtension implements FrameExtension {
    public String id() { return "example.frame.starter"; }
    public String name() { return "Extension Starter"; }
    public void activate(ExtensionContext context) {
        if (!context.capabilities().supports("commands.metadata", 1))
            throw new UnsupportedOperationException("This example requires command metadata");
        context.registerCommand(new ExtensionContext.CommandContribution(
                "hello", "Starter: Say hello", "Show a local greeting", "Examples",
                List.of("greeting", "sample"), ExtensionContext.ActionContext.any(), Set.of(), null),
                () -> context.status("Hello from the Frame extension starter!"));
    }
}