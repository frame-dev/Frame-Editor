package ch.framedev.extensions.codex;

import static ch.framedev.config.InterfaceScale.px;
import javax.swing.*;
import java.awt.*;
import java.util.List;
import java.util.Objects;

/** Theme-native settings for supported extension features, not an arbitrary config.toml editor. */
final class CodexSettingsDialog extends JDialog {
    enum Action { CONNECT, DISCONNECT, LOGIN, LOGOUT, CONFIGURE, INSTALL, AUTOMATIC_CLI, CHECK_SANDBOX, REFRESH_MODELS }
    interface Listener {
        void action(Action action);
        void model(String id);
        void effort(String id);
        void zoom(int percent);
        void mode(boolean edit);
        void access(boolean full);
        default void inline(boolean enabled){}
        default void autoInline(boolean enabled){}
    }
    record State(boolean connected,boolean authenticated,boolean available,boolean sandboxCheck,
                 String status,String runtime,List<CodexModels.Choice> models,String model,String effort,
                 int zoom,boolean edit,boolean fullAccessSelected,String modelStatus,boolean modelsLoading,boolean inlineEnabled,boolean autoInlineEnabled,boolean autoInlineAvailable,boolean autoInlineConsented) {
        State { models=List.copyOf(models); }
        State(boolean connected,boolean authenticated,boolean available,boolean sandboxCheck,String status,String runtime,
              List<CodexModels.Choice> models,String model,String effort,int zoom,boolean edit,boolean fullAccessSelected) {
            this(connected,authenticated,available,sandboxCheck,status,runtime,models,model,effort,zoom,edit,fullAccessSelected,"",false,false,false,true,false);
        }
    }
    private final Listener listener;
    private final JTextArea status=CodexUi.text("Not connected",3),runtime=CodexUi.text("Automatic discovery",2);
    private final JLabel accountBadge=CodexUi.label("OFFLINE",CodexUi.Tone.MUTED,12,true);
    private final JComboBox<CodexModels.Choice> model=new JComboBox<>();
    private final JComboBox<CodexModels.Effort> effort=new JComboBox<>();
    private final JComboBox<String> mode=new JComboBox<>(new String[]{"Chat (read-only)","Edit (review required)"});
    private final JComboBox<String> access=new JComboBox<>(new String[]{CodexExtension.DIRECTORY_ACCESS,CodexExtension.FULL_ACCESS});
    private final JLabel effortHint=CodexUi.label("Select a model to see its supported reasoning efforts.",CodexUi.Tone.MUTED,11,false);
    private final JLabel zoomLabel=CodexUi.label("100%",CodexUi.Tone.ACCENT,13,true);
    private final JSlider zoom=new JSlider(60,200,100);
    private final JCheckBox inlineEnabled=new JCheckBox("Enable on-demand Codex inline suggestions");
    private final JCheckBox autoInlineEnabled=new JCheckBox("Automatic suggestions while typing (sends code to Codex)");
    private final java.util.EnumMap<Action,JButton> actions=new java.util.EnumMap<>(Action.class);
    private boolean updating;

    CodexSettingsDialog(Component parent,Listener listener){
        super(parent instanceof Window w?w:SwingUtilities.getWindowAncestor(parent),"Codex Settings",Dialog.ModalityType.MODELESS);
        this.listener=Objects.requireNonNull(listener);
        setName("codexSettingsDialog");setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        var page=new JPanel(new BorderLayout(px(12),px(12)));
        page.setBorder(BorderFactory.createEmptyBorder(px(16),px(18),px(14),px(18)));
        var header=CodexUi.transparent(new BorderLayout(0,px(4)));
        header.add(CodexUi.label("FRAME EDITOR  /  ASSISTANT",CodexUi.Tone.ACCENT,11,true),BorderLayout.NORTH);
        header.add(CodexUi.label("Codex settings",CodexUi.Tone.NORMAL,22,true),BorderLayout.CENTER);
        page.add(header,BorderLayout.NORTH);
        var tabs=new JTabbedPane();tabs.setName("codexSettingsTabs");
        tabs.addTab("Account",scrollPage(accountPage()));
        tabs.addTab("Runtime",scrollPage(runtimePage()));
        tabs.addTab("Chat",scrollPage(chatPage()));
        tabs.addTab("Permissions",scrollPage(accessPage()));
        page.add(tabs,BorderLayout.CENTER);
        var footer=CodexUi.transparent(new BorderLayout(px(8),0));
        footer.add(CodexUi.label("Chat preferences apply immediately; no access is granted here.",CodexUi.Tone.MUTED,11,false),BorderLayout.CENTER);
        var close=CodexUi.button("Done",true);close.setName("codexSettingsDone");close.addActionListener(e->dispose());footer.add(close,BorderLayout.EAST);
        page.add(footer,BorderLayout.SOUTH);
        getRootPane().setDefaultButton(close);getRootPane().registerKeyboardAction(e->dispose(),KeyStroke.getKeyStroke("ESCAPE"),JComponent.WHEN_IN_FOCUSED_WINDOW);
        setContentPane(page);
        model.setName("codexSettingsModel");effort.setName("codexSettingsEffort");mode.setName("codexSettingsMode");access.setName("codexSettingsAccess");
        status.setName("codexSettingsConnectionStatus");runtime.setName("codexSettingsRuntimePath");zoom.setName("codexSettingsZoom");
        inlineEnabled.setName("codexSettingsInlineSuggestions");inlineEnabled.addActionListener(e->{if(!updating)listener.inline(inlineEnabled.isSelected());});
        autoInlineEnabled.setName("codexSettingsAutomaticInlineSuggestions");autoInlineEnabled.addActionListener(e->{if(!updating)listener.autoInline(autoInlineEnabled.isSelected());});
        model.addActionListener(e->{if(!updating&&model.getSelectedItem() instanceof CodexModels.Choice choice)listener.model(choice.id());});
        effort.addActionListener(e->{if(!updating&&effort.getSelectedItem() instanceof CodexModels.Effort choice)listener.effort(choice.id());});
        mode.addActionListener(e->{if(!updating)listener.mode(mode.getSelectedIndex()==1);});
        access.addActionListener(e->{if(!updating)listener.access(access.getSelectedIndex()==1);});
        zoom.addChangeListener(e->{zoomLabel.setText(zoom.getValue()+"%");if(!updating&&!zoom.getValueIsAdjusting())listener.zoom(zoom.getValue());});
        pack();var screen=GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
        setSize(Math.min(px(720),Math.max(320,screen.width-32)),Math.min(px(580),Math.max(300,screen.height-32)));
        setLocationRelativeTo(parent);
    }
    private JPanel accountPage(){
        var page=column();
        var card=section("Connection and account");
        put(card,accountBadge);put(card,CodexUi.scroll(status));
        var row=buttonRow(Action.CONNECT,Action.DISCONNECT);put(card,row);
        put(card,buttonRow(Action.LOGIN,Action.LOGOUT));
        put(page,card);
        put(page,information("Sign in using the official ChatGPT browser flow. Frame never reads your account password, API key or stored credentials. Signing out uses the official app-server account operation."));
        return page;
    }
    private JPanel runtimePage(){
        var page=column();var card=section("Official Codex runtime");
        put(card,information("Checksum-verified managed package: "+CodexArtifacts.RELEASE+". A configured executable must be a trusted, compatible Codex CLI."));
        put(card,CodexUi.scroll(runtime));put(card,buttonRow(Action.INSTALL,Action.CONFIGURE));
        put(card,buttonRow(Action.AUTOMATIC_CLI));put(page,card);
        var sandbox=section("Restricted sandbox");
        put(sandbox,information("Edit (review required) fails closed if the runtime cannot enforce Frame's restricted profile. On Windows the official MXC readiness check is available."));
        put(sandbox,buttonRow(Action.CHECK_SANDBOX));put(page,sandbox);
        return page;
    }
    private JPanel chatPage(){
        var page=column();var intelligence=section("Model and reasoning");
        put(intelligence,CodexUi.label("MODEL",CodexUi.Tone.MUTED,10,true));put(intelligence,model);put(intelligence,buttonRow(Action.REFRESH_MODELS));
        put(intelligence,CodexUi.label("REASONING EFFORT",CodexUi.Tone.MUTED,10,true));put(intelligence,effort);put(intelligence,effortHint);
        put(intelligence,information("Options are reported by the connected account and selected model. Automatic leaves the server default unchanged; no unsupported values are guessed."));
        put(page,intelligence);
        var appearance=section("Appearance");var row=CodexUi.transparent(new BorderLayout(px(8),0));row.add(zoom,BorderLayout.CENTER);row.add(zoomLabel,BorderLayout.EAST);
        put(appearance,row);var reset=CodexUi.button("Reset to 100%",false);reset.setName("codexSettingsResetZoom");reset.addActionListener(e->zoom.setValue(100));put(appearance,reset);
        put(appearance,information("The conversation and composer text resize together. The editor's own text size and the current Frame theme are unchanged."));put(page,appearance);
        var inline=section("Inline suggestions");put(inline,inlineEnabled);
        put(inline,information("Request with Ctrl+Alt+I or the Codex workbench action. Confirm the exact bounded text around the caret before sending. Accept with Tab or Ctrl+Alt+Enter, dismiss with Escape. Ordinary language-server completion is independent."));
        put(inline,autoInlineEnabled);
        put(inline,information("Optional automatic mode sends up to 1200 characters before and 400 after the caret plus file basename/language when typing pauses in a supported code file. Uses your signed-in Codex account; skips credential-like files and potentially sensitive code (not a guarantee). Read-only, no tools, no automatic file edits. Disable any time."));put(page,inline);
        return page;
    }
    private JPanel accessPage(){
        var page=column();var section=section("Workspace access");
        put(section,CodexUi.label("MODE",CodexUi.Tone.MUTED,10,true));put(section,mode);
        put(section,CodexUi.label("ACCESS FOR NEXT EDIT",CodexUi.Tone.MUTED,10,true));put(section,access);
        put(section,information("Chat stays tool-free and shares only explicitly selected saved text. Only directory access is the safe Edit default: changes are staged and reviewed, additional access must be explicitly approved."));put(page,section);
        var warning=section("Full access requires confirmation");
        put(warning,CodexUi.label("NO SANDBOX  /  LIVE FILES AND NETWORK",CodexUi.Tone.WARNING,12,true));
        put(warning,information("Selecting Full access here does not grant it. Each Full access send needs a separate explicit warning and approval. Codex may then change any file accessible to your OS user and use the network, without staged review or guaranteed undo. Frame resets actual access after the turn and on reconnect."));put(page,warning);
        return page;
    }
    private static JPanel column(){var p=new JPanel();p.setLayout(new BoxLayout(p,BoxLayout.Y_AXIS));p.setOpaque(false);return p;}
    private static JPanel section(String title){
        var p=new JPanel();p.setLayout(new BoxLayout(p,BoxLayout.Y_AXIS));p.setOpaque(false);
        p.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(CodexUi.mix(CodexUi.surface(),CodexUi.foreground(),.16),1,true),BorderFactory.createEmptyBorder(px(10),px(12),px(10),px(12))));
        put(p,CodexUi.label(title,CodexUi.Tone.NORMAL,15,true));return p;
    }
    private static void put(JPanel p,JComponent component){
        component.setAlignmentX(Component.LEFT_ALIGNMENT);p.add(component);p.add(Box.createVerticalStrut(px(6)));
    }
    private static JComponent scrollPage(JPanel content){
        var outer=new CodexUi.DockBody(new BorderLayout());outer.setBorder(BorderFactory.createEmptyBorder(px(8),px(5),px(8),px(5)));outer.add(content,BorderLayout.NORTH);
        var scroll=CodexUi.dockScroll(outer);scroll.getVerticalScrollBar().setUnitIncrement(px(16));CodexUi.revealFocusedControls(outer);return scroll;
    }
    private static JTextArea information(String text){
        var area=new JTextArea(text){
            @Override public Dimension getPreferredSize(){
                int width=Math.max(1,CodexUi.availableWidth(this,px(420)));
                Insets insets=getInsets();
                javax.swing.text.View view=getUI()==null?null:getUI().getRootView(this);
                if(view==null)return super.getPreferredSize();
                view.setSize(Math.max(1,width-insets.left-insets.right),Float.MAX_VALUE);
                int height=(int)Math.ceil(view.getPreferredSpan(javax.swing.text.View.Y_AXIS))+insets.top+insets.bottom+px(2);
                return new Dimension(width,Math.max(getFontMetrics(getFont()).getHeight(),height));
            }
            @Override public Dimension getMinimumSize(){return new Dimension(0,getPreferredSize().height);}
            @Override public Dimension getMaximumSize(){return new Dimension(Integer.MAX_VALUE,getPreferredSize().height);}
            @Override public void updateUI(){super.updateUI();setForeground(CodexUi.tone(CodexUi.Tone.MUTED,CodexUi.surface()));}
        };
        area.setEditable(false);area.setLineWrap(true);area.setWrapStyleWord(true);area.setOpaque(false);area.setCaretPosition(0);
        area.setBorder(BorderFactory.createEmptyBorder());area.setForeground(CodexUi.tone(CodexUi.Tone.MUTED,CodexUi.surface()));return area;
    }
    private JPanel buttonRow(Action... requested){
        var row=CodexUi.wrap();
        for(var action:requested){
            String title=switch(action){case CONNECT->"Connect";case DISCONNECT->"Disconnect";case LOGIN->"Sign in with ChatGPT";case LOGOUT->"Sign out";case CONFIGURE->"Choose executable";case INSTALL->"Install / verify Codex";case AUTOMATIC_CLI->"Use automatic discovery";case CHECK_SANDBOX->"Check Windows sandbox";case REFRESH_MODELS->"Refresh available models";};
            var button=CodexUi.button(title,action==Action.CONNECT||action==Action.LOGIN||action==Action.INSTALL);
            button.setName("codexSettings"+action.name());button.addActionListener(e->listener.action(action));actions.put(action,button);row.add(button);
        }
        return row;
    }
    void update(State state){
        updating=true;
        try{
            status.setText(state.status());status.setCaretPosition(0);runtime.setText(state.runtime());runtime.setCaretPosition(0);
            accountBadge.setText(state.authenticated()?"SIGNED IN":state.connected()?"CONNECTED":"OFFLINE");
            if(accountBadge instanceof CodexUi.PaletteLabel label)label.tone(state.authenticated()?CodexUi.Tone.SUCCESS:CodexUi.Tone.MUTED);
            enable(Action.CONNECT,state.available()&&!state.connected());
            enable(Action.DISCONNECT,state.available()&&state.connected());enable(Action.LOGIN,state.available()&&state.connected()&&!state.authenticated());
            enable(Action.LOGOUT,state.available()&&state.authenticated());enable(Action.INSTALL,state.available());enable(Action.CONFIGURE,state.available());enable(Action.AUTOMATIC_CLI,state.available());
            enable(Action.CHECK_SANDBOX,state.available()&&state.connected()&&state.sandboxCheck());actions.get(Action.CHECK_SANDBOX).setVisible(state.sandboxCheck());
            var selected=CodexModels.AUTO;
            model.removeAllItems();model.addItem(CodexModels.AUTO);
            for(var choice:state.models()){if(choice.id().isEmpty())continue;model.addItem(choice);if(choice.id().equals(state.model()))selected=choice;}
            model.setSelectedItem(selected);model.setEnabled(state.available()&&state.authenticated()&&!state.modelsLoading()&&model.getItemCount()>1);
            model.setToolTipText(state.modelStatus().isEmpty()?"Models from connected account":state.modelStatus());
            enable(Action.REFRESH_MODELS,state.available()&&state.authenticated()&&!state.modelsLoading());
            effort.removeAllItems();effort.addItem(CodexModels.AUTO_EFFORT);var chosen=CodexModels.AUTO_EFFORT;
            for(var option:selected.efforts()){effort.addItem(option);if(option.id().equals(state.effort()))chosen=option;}
            effort.setSelectedItem(chosen);effort.setEnabled(model.isEnabled()&&!selected.efforts().isEmpty());
            effortHint.setText(!state.modelStatus().isEmpty()?state.modelStatus():selected.id().isEmpty()?"Select a model to see its supported reasoning efforts.":selected.efforts().isEmpty()?"This model has no advertised reasoning-effort options.":"Server default: "+(selected.defaultEffort().isBlank()?"not specified":selected.defaultEffort()));
            effort.setToolTipText(chosen.description());
            mode.setSelectedIndex(state.edit()?1:0);mode.setEnabled(state.available());
            access.setSelectedIndex(state.fullAccessSelected()&&state.edit()?1:0);access.setEnabled(state.available());
            zoom.setValue(state.zoom());inlineEnabled.setSelected(state.inlineEnabled());autoInlineEnabled.setSelected(state.autoInlineEnabled());autoInlineEnabled.setEnabled(state.autoInlineAvailable()&&(state.autoInlineEnabled()||state.available()));autoInlineEnabled.setToolTipText(state.autoInlineAvailable()?(state.autoInlineEnabled()&&!state.autoInlineConsented()?"Enabled by default; first-use sharing confirmation required.":"Optional bounded code sharing with Codex"):"Automatic suggestions require a newer Frame host.");
            autoInlineEnabled.setText(state.autoInlineEnabled()&&!state.autoInlineConsented()?"Automatic suggestions while typing (consent pending)":"Automatic suggestions while typing (sends code to Codex)");
        }finally{updating=false;}
    }
    private void enable(Action action,boolean enabled){actions.get(action).setEnabled(enabled);}
}
