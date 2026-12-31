package ch.framedev.ui;

import ch.framedev.config.Yaml;
import java.awt.*;
import java.nio.file.*;
import java.util.*;
import javax.swing.*;

/** Packaged official AI extension UI smoke. Run with an empty temporary user.home and both JARs. */
public final class AiDockSmoke {
    static void require(boolean condition,String message){if(!condition)throw new AssertionError(message);}
    static JButton button(Component root,String text){
        if(root instanceof JButton b&&text.equals(b.getText()))return b;
        if(root instanceof Container c)for(Component child:c.getComponents()){
            JButton found=button(child,text);if(found!=null)return found;
        }
        return null;
    }
    static Component tab(JTabbedPane pane,String prefix){
        for(int i=0;i<pane.getTabCount();i++)if(pane.getTitleAt(i).startsWith(prefix))return pane.getComponentAt(i);
        return null;
    }
    public static void main(String[] args)throws Exception{
        if(args.length!=2)throw new IllegalArgumentException("Pass Codex JAR and Copilot JAR");
        if(GraphicsEnvironment.isHeadless())throw new IllegalStateException("Graphical desktop required");
        Path home=Path.of(System.getProperty("user.home"));
        if(Files.exists(Yaml.HOME))throw new IllegalStateException("Use empty temporary -Duser.home");
        Yaml.install();
        Path settings=Yaml.HOME.resolve("settings.yml");
        String config=Files.readString(settings).replace("autoUpdateLanguageServers: true","autoUpdateLanguageServers: false");
        if(config.contains("autoUpdateExtensions:"))config=config.replace("autoUpdateExtensions: true","autoUpdateExtensions: false");
        else config+="\nautoUpdateExtensions: false\n";
        Files.writeString(settings,config);
        Path dir=Files.createDirectories(Yaml.HOME.resolve("extensions"));
        Files.copy(Path.of(args[0]),dir.resolve("frame-codex.jar"));
        Files.copy(Path.of(args[1]),dir.resolve("frame-copilot.jar"));
        Path project=Files.createTempDirectory("frame-ai-dock-fixture-");
        SwingUtilities.invokeAndWait(()->{
            Editor editor=null;
            try{
                editor=new Editor(new String[]{project.toString()});editor.setSize(1300,850);editor.setVisible(true);
                var field=Editor.class.getDeclaredField("extensions");field.setAccessible(true);
                var host=(ExtensionHost)field.get(editor);
                var right=editor.terminals.docks.group(DockManager.Position.RIGHT);
                require(tab(right,"Codex")==null&&tab(right,"GitHub Copilot")==null,"Untrusted installed extension started");
                host.enableExtension("frame-codex.jar");
                host.enableExtension("frame-copilot.jar");
                Component codex=tab(right,"Codex"),copilot=tab(right,"GitHub Copilot");
                require(codex!=null&&copilot!=null,"Both assistant panels must dock right after explicit enable");
                require(button(codex,"Connect")!=null&&button(codex,"Connect").isVisible()&&button(codex,"Setup")!=null,"Codex connection and setup controls absent");
                require(button(codex,"Review changes (0)")!=null&&!button(codex,"Review changes (0)").isEnabled()&&button(codex,"Discard proposal")!=null&&!button(codex,"Discard proposal").isEnabled(),"Codex review controls must be visible but disabled without a proposal");
                require(button(copilot,"Sign in")!=null&&button(copilot,"Open GitHub")!=null&&button(copilot,"Check connection")!=null,"Copilot sign-in controls absent");
                require(button(copilot,"Sign in").isEnabled(),"Copilot sign-in should be available without automatic login");
                require(!button(codex,"Send").isEnabled()&&!button(copilot,"Send").isEnabled(),"Sending enabled before authentication");
                var codexAction=editor.actions.get("extension.frame-codex.open");
                var copilotAction=editor.actions.get("extension.frame.copilot.chat");
                require(codexAction!=null&&copilotAction!=null,"Missing chat actions");
                for(var action:java.util.List.of(codexAction,copilotAction)){
                    require(Boolean.TRUE.equals(action.getValue(Workspace.EXTENSION_MENU)),"Missing Extension Actions menu entry");
                    require(Boolean.TRUE.equals(action.getValue(Workspace.EXTENSION_ACTIVITY)),"Missing left activity action");
                    require(!Boolean.TRUE.equals(action.getValue(Workspace.EXTENSION_TOOLBAR)),"Assistant action must not duplicate top toolbar");
                }
                require(String.valueOf(copilotAction.getValue(Action.NAME)).contains("GitHub Copilot Chat"),"Copilot action name unclear");
                var activity=editor.navigation.rail();
                require(button(activity,"Co")!=null&&button(activity,"Gi")!=null,"Distinct chat activity buttons missing");
                codexAction.actionPerformed(null);require(right.getSelectedComponent()==codex,"Codex action didn't reveal tab");
                copilotAction.actionPerformed(null);require(right.getSelectedComponent()==copilot,"Copilot action didn't reveal tab");
                editor.terminals.docks.move(codex,DockManager.Position.LEFT);
                host.disableExtension("frame-codex.jar");require(!editor.terminals.docks.contains(codex)&&editor.terminals.docks.contains(copilot),"Disable removed wrong panel or left stale panel");
                host.enableExtension("frame-codex.jar");
                require(tab(editor.terminals.docks.group(DockManager.Position.LEFT),"Codex")!=null,"Explicit enable ignored user dock preference");
                host.disableExtension("frame-codex.jar");host.disableExtension("frame-copilot.jar");
                require(!editor.terminals.docks.contains(copilot),"Copilot panel not removed");
                require(editor.actions.get("extension.frame.copilot.chat")==null,"Disabled action retained");
                System.out.println("AI DOCK SMOKE: both official extension JARs activated, displayed, reopened and removed; sign-in controls visible");
            }catch(Exception ex){throw new RuntimeException(ex);}
            finally{if(editor!=null)editor.dispose();}
        });
        Path data=Yaml.HOME.resolve("extension-data");
        if(Files.isDirectory(data))try(var paths=Files.walk(data)){
            require(paths.noneMatch(p->Set.of("copilot-home","codex-home","provider-work").contains(p.getFileName().toString())),"Opening panels started account/backend setup");
        }
        System.exit(0);
    }
}
