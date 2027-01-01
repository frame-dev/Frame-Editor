package ch.framedev;

import ch.framedev.ui.Editor;

import javax.swing.*;

public class Main {
    public static void main(String[] args) {
        if (args.length == 1 && args[0].equals("--self-test")) {
            try {
                verifyInstallation();
                System.out.println("Frame Editor packaged-runtime self-test passed");
                return;
            } catch (Exception | LinkageError failure) {
                failure.printStackTrace();
                System.exit(1);
                return;
            }
        }
        ch.framedev.config.InterfaceScale.initialize();
        System.setProperty("apple.awt.application.name", "Frame Editor");
        System.setProperty("apple.awt.application.appearance", "system");
        SwingUtilities.invokeLater(
                () -> {
                    ch.framedev.ui.StartupScreen screen = null;
                    try {
                        screen = ch.framedev.ui.StartupScreen.open();
                    } catch (RuntimeException unavailable) {
                        // Failure of an optional progress window must not prevent startup.
                    }
                    var splash = screen;
                    // Let the first splash paint be processed before creating the editor.
                    SwingUtilities.invokeLater(() -> {
                        try {
                            var editor = new Editor(args);
                            if (splash != null) splash.phase(1, "Restoring workspace...");
                            editor.startSession(args.length == 0);
                            if (splash != null) splash.phase(2, "Opening editor...");
                            editor.setVisible(true);
                            if (splash != null) {
                                splash.phase(3, "Ready");
                                splash.close();
                            }
                            editor.integrateDesktop();
                        } catch (Exception e) {
                            if (splash != null) splash.close();
                            e.printStackTrace();
                            JOptionPane.showMessageDialog(null, e.toString());
                        } finally {
                            if (splash != null) splash.close();
                        }
                    });
                });
    }

    
    // Does not open a window, write to user settings, or download external tools.
    private static void verifyInstallation() throws Exception {
        for (String resource : new String[] {
                "settings.yml", "layout.yml", "keybindings.yml", "runners.yml", "servers.yml",
                "completions.yml", "themes/ShadesOfPurple.yml",
                "tools/jdtls-" + ch.framedev.editor.BundledJdt.VERSION + ".tar.gz"}) {
            try (var input = Main.class.getResourceAsStream("/" + resource)) {
                if (input == null || input.read() < 0)
                    throw new java.io.IOException("Missing packaged resource: " + resource);
            }
        }
        for (String name : new String[] {
                "com.formdev.flatlaf.FlatDarkLaf", "org.fife.ui.rsyntaxtextarea.RSyntaxTextArea",
                "org.eclipse.lsp4j.services.LanguageServer", "com.google.gson.Gson", "javafx.embed.swing.JFXPanel", "javafx.scene.web.WebView", "netscape.javascript.JSObject"}) {
            Class.forName(name, false, Main.class.getClassLoader());
        }
        if (javax.tools.ToolProvider.getSystemJavaCompiler() == null)
            throw new IllegalStateException("Bundled Java compiler is unavailable");
        for(String module:java.util.List.of("jdk.httpserver","jdk.xml.dom","jdk.unsupported.desktop"))
            if(ModuleLayer.boot().findModule(module).isEmpty())throw new IllegalStateException("Bundled active website module unavailable: "+module);
        String os=System.getProperty("os.name","").toLowerCase(java.util.Locale.ROOT);
        String webkit=os.contains("win")?"jfxwebkit.dll":os.contains("mac")?"libjfxwebkit.dylib":"libjfxwebkit.so";
        if(Main.class.getResource("/"+webkit)==null)throw new IllegalStateException("Packaged native WebKit resource missing: "+webkit);
        if (!java.lang.ModuleLayer.boot().findModule("jdk.jdi").isPresent())
            throw new IllegalStateException("Bundled Java debugger is unavailable");
    }
}
