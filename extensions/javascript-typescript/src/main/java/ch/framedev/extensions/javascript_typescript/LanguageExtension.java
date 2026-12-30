package ch.framedev.extensions.javascript_typescript;
import ch.framedev.extensions.*;
import java.util.List;
public final class LanguageExtension implements FrameExtension {
    public String id(){return "frame.javascript-typescript";}
    public String name(){return "Javascript-Typescript Language Support";}
    public void activate(ExtensionContext context) {
        context.registerNpmLanguageServer("javascript",List.of("typescript-language-server","--stdio"),List.of("typescript@5.9.3","typescript-language-server@6.1.0"));
        context.registerCommand("install-javascript","Install or configure javascript server",()->context.openLanguageExtensions("javascript"));
        context.registerNpmLanguageServer("typescript",List.of("typescript-language-server","--stdio"),List.of("typescript@5.9.3","typescript-language-server@6.1.0"));
        context.registerCommand("install-typescript","Install or configure typescript server",()->context.openLanguageExtensions("typescript"));
    }
}
