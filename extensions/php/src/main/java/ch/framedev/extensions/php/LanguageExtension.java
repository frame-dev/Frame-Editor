package ch.framedev.extensions.php;
import ch.framedev.extensions.*;
import java.util.List;
public final class LanguageExtension implements FrameExtension {
    public String id(){return "frame.php";}
    public String name(){return "Php Language Support";}
    public void activate(ExtensionContext context) {
        context.registerNpmLanguageServer("php",List.of("intelephense","--stdio"),List.of("intelephense@1.18.5"));
        context.registerCommand("install-php","Install or configure php server",()->context.openLanguageExtensions("php"));
    }
}
