package ch.framedev.extensions.copilot;

import ch.framedev.extensions.ExtensionContext;
import ch.framedev.extensions.FrameExtension;

public final class CopilotExtension implements FrameExtension {
    private ExtensionContext context;
    private CopilotPanel panel;
    private CopilotInline inline;
    @Override public String id(){return "frame.copilot";}
    @Override public String name(){return "GitHub Copilot";}
    @Override public void activate(ExtensionContext context) {
        this.context=context;
        CopilotBackend backend=new CopilotBackend(context);
        panel=new CopilotPanel(context,backend);
        context.registerProvisioner("cli","GitHub Copilot CLI",backend::prepare);
        context.registerWorkbenchAction("chat","GitHub Copilot Chat",java.util.Set.of(ExtensionContext.ActionPlacement.MENU,ExtensionContext.ActionPlacement.ACTIVITY),null,this::open);
        inline=new CopilotInline(context,panel::inlineAvailable,panel::account);
        panel.beforeWork(inline::clear);
        context.onInlineSuggestionTrigger(()->inline.trigger(false));
        context.registerWorkbenchAction("inline","GitHub Copilot: Suggest inline",java.util.Set.of(ExtensionContext.ActionPlacement.MENU),null,()->inline.trigger(true));
        context.registerWorkbenchAction("settings","GitHub Copilot: Settings",java.util.Set.of(ExtensionContext.ActionPlacement.MENU),null,this::settings);
        context.onExplicitEnable(this::open);
    }
    private void settings(){
        javax.swing.JCheckBox automatic=new javax.swing.JCheckBox("Automatic inline suggestions (after consent)");
        try{automatic.setSelected(!context.readSetting("inlineEnabled").orElse("true").equals("false"));}
        catch(Exception ignored){return;}
        if(javax.swing.JOptionPane.showConfirmDialog(null,automatic,"GitHub Copilot Settings",javax.swing.JOptionPane.OK_CANCEL_OPTION)==javax.swing.JOptionPane.OK_OPTION)
            try{context.writeSetting("inlineEnabled",Boolean.toString(automatic.isSelected()));if(!automatic.isSelected()){context.writeSetting("inlineConsent","");inline.clear();}}catch(Exception ignored){}
    }
    private void open(){
        context.showRightToolPanel("chat","Copilot",panel);
        // A fresh panel must remain immediately usable and must not provision the CLI.
        // Previously approved users can reconnect automatically without repeating sign-in.
        try{if(context.readSetting("loginApproved").orElse("false").equals("true"))panel.checkStatus();}
        catch(java.io.IOException ignored){}
    }
    @Override public void close(){
        if(inline!=null)inline.close();
        if(panel!=null)panel.close();
        // Host removes dock panels when an extension is unloaded.
    }
}
