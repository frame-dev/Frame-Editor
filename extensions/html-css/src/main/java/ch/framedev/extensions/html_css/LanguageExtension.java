package ch.framedev.extensions.html_css;
import ch.framedev.extensions.*;
import java.util.List;
public final class LanguageExtension implements FrameExtension {
    public String id(){return "frame.html-css";}
    public String name(){return "Html-Css Language Support";}
    public void activate(ExtensionContext context) {
        context.registerNpmLanguageServer("html",List.of("vscode-html-language-server","--stdio"),List.of("vscode-langservers-extracted@4.10.0"));
        context.registerCommand("install-html","Install or configure html server",()->context.openLanguageExtensions("html"));
        context.registerNpmLanguageServer("css",List.of("vscode-css-language-server","--stdio"),List.of("vscode-langservers-extracted@4.10.0"));
        context.registerCommand("install-css","Install or configure css server",()->context.openLanguageExtensions("css"));
    }
}
