package ch.framedev.extensions.copilot;

import ch.framedev.extensions.ExtensionContext;
import ch.framedev.extensions.FrameExtension;

public final class CopilotExtension implements FrameExtension {
    private ExtensionContext context;
    private CopilotPanel panel;
    @Override public String id(){return "frame.copilot";}
    @Override public String name(){return "GitHub Copilot";}
    @Override public void activate(ExtensionContext context) {
        this.context=context;
        CopilotBackend backend=new CopilotBackend(context);
        panel=new CopilotPanel(context,backend);
        context.registerProvisioner("cli","GitHub Copilot CLI",backend::prepare);
        context.registerWorkbenchAction("chat","GitHub Copilot Chat",java.util.Set.of(ExtensionContext.ActionPlacement.MENU,ExtensionContext.ActionPlacement.ACTIVITY,ExtensionContext.ActionPlacement.TOOLBAR),null,this::open);
        context.onExplicitEnable(this::open);
    }
    private void open(){
        context.showRightToolPanel("chat","Copilot",panel);
    }
    @Override public void close(){
        if(panel!=null)panel.close();
        // Host removes dock panels when an extension is unloaded.
    }
}
