package example.frame;

import ch.framedev.extensions.*;
import java.util.*;
import java.nio.file.Path;
import javax.swing.*;

/** An offline tour of the additional public contributions; no provider/network work on activation. */
public final class TourExtension implements FrameExtension {
    static final ExtensionSetting<String> LABEL=ExtensionSetting.string("label","Tour label","Local API tour");
    private int documentEvents;
    public String id(){return "example.frame.tour";}
    public String name(){return "Public API tour";}
    public void activate(ExtensionContext c)throws Exception {
        c.registerSettingsSchema(new ExtensionSettingsSchema(1,List.of(LABEL),List.of(new ExtensionSettingsSchema.Migration(0,Map.of("oldLabel","label"),Set.of()))));
        c.registerConfiguration("preferences","Tour preferences",()->{
            var field=new JTextField(c.settingValue(LABEL),24);var panel=new JPanel();panel.add(new JLabel("Label"));panel.add(field);
            var save=new JButton("Save label");save.addActionListener(e->{try{c.writeSetting(LABEL.id(),LABEL.parse(field.getText()));c.status("Tour label saved");}catch(Exception ex){c.notifyUser("Invalid preference",ex.getMessage(),true,null,null);}});panel.add(save);
            return new ExtensionContext.ConfigurationPage(panel);
        });
        c.registerCommand("preferences","Tour: Open preferences",()->c.showConfiguration("preferences"));
        c.registerContextAction("inspect","Tour: Inspect active document",new ExtensionContext.ActionContext(Set.of(),true,true,true,false),Set.of(ExtensionContext.ActionPlacement.EDITOR_CONTEXT),null,()->inspect(c));
        c.registerTreeView("outline","Tour document tree");c.registerStatusItem("status","Tour status","inspect");c.registerMarkerProvider("notes","Tour markers");
        c.registerSnippet(new ExtensionContext.SnippetContribution("note","Tour note","java","tourNote","// API tour note",ExtensionContext.SnippetStyle.LITERAL,true,null));
        c.registerTemplate(new ExtensionContext.TemplateContribution("note","Tour text note","txt","Tour note\n",false,null));
        c.registerProjectTask("count","Tour: Count captured documents",null,(snapshot,cancel)->{int count=0;for(var ignored:snapshot.documents()){cancel.checkCancelled();count++;}return "Tour documents: "+count;});
        c.onDocumentEvent(event->documentEvents++);
        c.registerCommand("review","Tour: Review insertion",()->{
            var scope=c.workspaceSnapshot();c.activeDocument().filter(d->!d.readOnly()).ifPresent(d->{
                if(scope.documents().stream().noneMatch(x->x.id().equals(d.id())&&x.revision()==d.revision()))return;
                var result=c.reviewWorkspaceEdits(scope,List.of(new ExtensionContext.WorkspaceReplacement(d.id(),d.revision(),0,0,"// reviewed local tour\n")));
                c.status("Tour review: "+result);
            });
        });
        c.registerCommand("console","Tour: Open local text console",()->{var console=c.openConsole("tour","Tour local console");console.append("Local tour console\n");console.status("No child process launched");});
        c.registerCommand("notify","Tour: Show notification",()->c.notifyRich("API tour",NotificationContent.markdown("**Local** notification; no external resources."),false,null,null));
        c.registerCommand("inline","Tour: Preview local insertion",()->c.beginInlineSuggestion(()->{}).ifPresent(request->c.showInlineSuggestion(request," // local preview")));
        c.registerProvisioner("local-check","Check local tour",()->{if(!Path.of(System.getProperty("java.home"),"bin",javaExe()).toFile().isFile())throw new java.io.IOException("Current Java executable is unavailable");});
        c.registerCommand("check","Tour: Check local tool",()->c.requestProvisioning("local-check"));
        c.registerProjectTestRunner("runtime","java","Tour Java runtime smoke test",(request,tools)->{
            if(tools.cancelled())throw new java.util.concurrent.CancellationException();
            return new ProjectRunner.Plan(List.of(new ProjectRunner.Command(request.projectDirectory(),List.of(Path.of(System.getProperty("java.home"),"bin",javaExe()).toString(),"-version"),Map.of())));
        });
        c.onExplicitEnable(()->c.status("API tour explicitly enabled"));
    }
    private void inspect(ExtensionContext c){
        var scope=c.workspaceSnapshot();c.activeDocument().ifPresent(d->{
            c.publishTree("outline",scope,List.of(new ExtensionContext.TreeNode("active","Active document",null)));
            c.publishStatus("status",scope,"Tour document events: "+documentEvents);
            if(!d.text().isEmpty())c.publishMarkers("notes",scope,d,List.of(new ExtensionContext.EditorMarker(ExtensionContext.MarkerKind.DECORATION,ExtensionContext.MarkerSeverity.INFORMATION,0,1,"Tour local marker")));
            c.status("Tour inspected active document");
        });
    }
    private static String javaExe(){return java.io.File.separatorChar==92?"java.exe":"java";}
}
