package ch.framedev.extensions.codex;

import static ch.framedev.config.InterfaceScale.px;

import javax.swing.*;
import java.awt.*;
import java.awt.event.*;
import java.nio.file.Path;
import java.util.Objects;

/** Local, theme-native presentation for the Codex dock and its modal decisions. */
final class CodexUi {
    private CodexUi(){}
    enum Tone { NORMAL, MUTED, ACCENT, WARNING, SUCCESS }
    static Color palette(String key,Color fallback){Color color=UIManager.getColor(key);return color==null?fallback:color;}
    static Color surface(){return palette("Panel.background",new Color(36,39,46));}
    static Color foreground(){return palette("Panel.foreground",new Color(225,228,234));}
    static Color canvas(){return palette("Frame.canvas",mix(surface(),foreground(),.035));}
    static Color accent(){return palette("Component.accentColor",new Color(124,99,214));}
    static Color mix(Color a,Color b,double w){return new Color(
            (int)Math.round(a.getRed()*(1-w)+b.getRed()*w),
            (int)Math.round(a.getGreen()*(1-w)+b.getGreen()*w),
            (int)Math.round(a.getBlue()*(1-w)+b.getBlue()*w));}
    private static double lum(Color c){return .2126*linear(c.getRed()/255.)+.7152*linear(c.getGreen()/255.)+.0722*linear(c.getBlue()/255.);}
    private static double linear(double c){return c<=.04045?c/12.92:Math.pow((c+.055)/1.055,2.4);}
    static double contrast(Color a,Color b){return (Math.max(lum(a),lum(b))+.05)/(Math.min(lum(a),lum(b))+.05);}
    static Color readable(Color color,Color bg){
        if(contrast(color,bg)>=4.5)return color;
        Color target=contrast(Color.BLACK,bg)>=contrast(Color.WHITE,bg)?Color.BLACK:Color.WHITE;
        for(int i=1;i<=10;i++){Color next=mix(color,target,i/10.);if(contrast(next,bg)>=4.5)return next;}
        return target;
    }
    static Color tone(Tone tone,Color background){
        Color base=switch(tone){
            case NORMAL->foreground();
            case MUTED->palette("Frame.muted",mix(foreground(),background,.30));
            case ACCENT->accent();
            case WARNING->palette("Actions.Yellow",new Color(208,141,34));
            case SUCCESS->palette("Actions.Green",new Color(45,151,113));
        };
        return readable(base,background);
    }
    static JPanel transparent(LayoutManager layout){var p=new JPanel(layout);p.setOpaque(false);return p;}
    static JPanel card(LayoutManager layout,int padding){
        var p=new JPanel(layout){
            @Override protected void paintComponent(Graphics graphics){
                var g=(Graphics2D)graphics.create();
                try{
                    g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
                    g.setColor(mix(surface(),canvas(),.75));
                    g.fillRoundRect(0,0,Math.max(0,getWidth()-1),Math.max(0,getHeight()-1),px(16),px(16));
                    g.setColor(mix(surface(),foreground(),.16));
                    g.drawRoundRect(0,0,Math.max(0,getWidth()-1),Math.max(0,getHeight()-1),px(16),px(16));
                }finally{g.dispose();}
            }
        };
        p.setOpaque(false);p.setBorder(BorderFactory.createEmptyBorder(px(padding),px(padding),px(padding),px(padding)));return p;
    }
    static JLabel label(String text,Tone tone,int size,boolean bold){
        return new PaletteLabel(text,tone,size,bold);
    }
    static final class PaletteLabel extends JLabel {
        private Tone tone;
        private int size;
        private boolean bold;
        PaletteLabel(String text,Tone tone,int size,boolean bold){
            super(text);this.tone=tone;this.size=size;this.bold=bold;restyle();
            putClientProperty("html.disable",Boolean.TRUE);
        }
        void tone(Tone tone){this.tone=tone;restyle();}
        private void restyle(){
            if(tone==null)return;
            setForeground(CodexUi.tone(tone,surface()));
            var font=UIManager.getFont("Label.font");
            if(font!=null)setFont(font.deriveFont(bold?Font.BOLD:Font.PLAIN,px((float)size)));
        }
        @Override public void updateUI(){super.updateUI();restyle();}
    }
    static JButton button(String text,boolean primary){return new PaletteButton(text,primary);}
    private static final class PaletteButton extends JButton{
        private boolean primary;
        private boolean initialized;
        PaletteButton(String text,boolean primary){super(text);this.primary=primary;initialized=true;restyle();}
        private void restyle(){
            if(!initialized)return;
            putClientProperty("JButton.buttonType","roundRect");
            setMargin(new Insets(px(4),px(10),px(4),px(10)));
            Color bg=primary?accent():mix(surface(),foreground(),.055);
            setBackground(bg);setForeground(readable(primary?Color.WHITE:foreground(),bg));
            var font=UIManager.getFont("Button.font");if(font!=null)setFont(font.deriveFont(Font.BOLD));
        }
        @Override public void updateUI(){super.updateUI();restyle();}
    }
    static JScrollPane scroll(Component component){
        var scroll=new JScrollPane(component);scroll.setBorder(BorderFactory.createEmptyBorder());
        scroll.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_AS_NEEDED);
        return scroll;
    }
    static JTextArea text(String content,int rows){
        var text=new JTextArea(content,rows,46);text.setName("codexDialogDetails");
        text.setEditable(false);text.setLineWrap(true);text.setWrapStyleWord(true);
        text.setBorder(BorderFactory.createEmptyBorder(px(6),px(8),px(6),px(8)));
        text.setCaretPosition(0);text.getAccessibleContext().setAccessibleName("Exact request details");
        return text;
    }
    static JComponent details(String exact,int rows){
        var pane=card(new BorderLayout(),6);pane.add(scroll(text(exact,rows)));return pane;
    }

    /**
     * A standard modal with a safe initial and keyboard default. Only the explicitly
     * labelled positive button can set confirmed; closing, timeout, Escape and Deny
     * leave it false. All request text is selectable, literal and untruncated.
     */
    static final class PromptDialog extends JDialog {
        private boolean confirmed;
        private final JButton deny,allow;
        PromptDialog(Component parent,String title,String eyebrow,JComponent content,String negative,String positive,boolean warning,int width,int height){
            super(owner(parent),title,Dialog.ModalityType.APPLICATION_MODAL);
            setName("codexPromptDialog");
            setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
            var page=new JPanel(new BorderLayout(px(12),px(12)));
            page.setBorder(BorderFactory.createEmptyBorder(px(16),px(18),px(14),px(18)));
            var header=transparent(new BorderLayout(0,px(4)));
            var badge=label(eyebrow,warning?Tone.WARNING:Tone.ACCENT,12,true);
            badge.setName("codexDialogEyebrow");header.add(badge,BorderLayout.NORTH);
            var heading=label(title,Tone.NORMAL,20,true);heading.setName("codexDialogTitle");header.add(heading);
            page.add(header,BorderLayout.NORTH);page.add(content,BorderLayout.CENTER);
            var footer=transparent(new BorderLayout(px(8),0));
            footer.add(label(warning?"No access is granted by dismissal.":"Confirm to continue.",Tone.MUTED,11,false),BorderLayout.WEST);
            var actions=transparent(new FlowLayout(FlowLayout.TRAILING,px(8),0));
            deny=button(negative,true);deny.setName("codexDialogDeny");
            allow=button(positive,false);allow.setName("codexDialogAllow");
            deny.addActionListener(e->dispose());allow.addActionListener(e->{confirmed=true;dispose();});
            actions.add(deny);actions.add(allow);footer.add(actions,BorderLayout.EAST);
            page.add(footer,BorderLayout.SOUTH);setContentPane(page);
            getRootPane().setDefaultButton(deny);
            getRootPane().registerKeyboardAction(e->dispose(),KeyStroke.getKeyStroke("ESCAPE"),JComponent.WHEN_IN_FOCUSED_WINDOW);
            addWindowListener(new WindowAdapter(){@Override public void windowOpened(WindowEvent e){deny.requestFocusInWindow();}});
            pack();
            Rectangle screen=GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
            int w=Math.min(px(width),Math.max(320,screen.width-32)),h=Math.min(px(height),Math.max(240,screen.height-32));
            setSize(w,h);setMinimumSize(new Dimension(Math.min(w,px(420)),Math.min(h,px(260))));setLocationRelativeTo(parent);
        }
        boolean confirmed(){return confirmed;}
        private static Window owner(Component parent){return parent instanceof Window w?w:parent==null?null:SwingUtilities.getWindowAncestor(parent);}
    }
    static PromptDialog approval(Component parent,String exact){
        Objects.requireNonNull(exact);
        boolean highRisk=exact.startsWith("HIGH RISK:");
        return new PromptDialog(parent,"Codex additional access",highRisk?"HIGH RISK  /  ONE-TIME COMMAND":"PERMISSION REQUEST  /  ONE TIME",
                details(exact,14),"Deny","Allow once",true,660,460);
    }
    static boolean confirm(Component parent,String title,String eyebrow,String exact,String positive,boolean warning){
        var dialog=new PromptDialog(parent,title,eyebrow,details(exact,6),"Cancel",positive,warning,550,320);
        try{dialog.setVisible(true);return dialog.confirmed();}finally{dialog.dispose();}
    }
    static JComponent scope(JList<Path> list,boolean edit){
        var page=transparent(new BorderLayout(0,px(10)));
        String exact=edit?"All supported project files are selected for Edit by default. Only selected files are staged and shared with Codex. Excluded files and secrets are not staged. Deselect files you do not want to share; the assistant cannot overwrite omitted existing files."
                :"Select files to share with Codex. Only these staged files and your prompt will be available to the agent, together with recent conversation. Never select secrets.";
        var information=text(exact,4);information.setOpaque(false);information.setBorder(BorderFactory.createEmptyBorder());
        page.add(information,BorderLayout.NORTH);
        var card=card(new BorderLayout(0,px(6)),8);
        var tools=transparent(new BorderLayout(px(8),0));
        var count=label("",Tone.NORMAL,12,true);count.setName("codexScopeCount");
        Runnable refresh=()->count.setText(list.getSelectedIndices().length+" of "+list.getModel().getSize()+" selected");
        refresh.run();list.addListSelectionListener(e->{if(!e.getValueIsAdjusting())refresh.run();});
        tools.add(count);
        var buttons=transparent(new FlowLayout(FlowLayout.TRAILING,px(5),0));
        var all=button("Select all",false);all.addActionListener(e->{int n=list.getModel().getSize();if(n>0)list.setSelectionInterval(0,n-1);});
        var clear=button("Clear",false);clear.addActionListener(e->list.clearSelection());
        buttons.add(all);buttons.add(clear);tools.add(buttons,BorderLayout.EAST);card.add(tools,BorderLayout.NORTH);
        list.setName("codexScopeFiles");list.getAccessibleContext().setAccessibleName("Project files selected for Codex");
        list.setFixedCellHeight(px(30));
        list.setCellRenderer(new DefaultListCellRenderer(){
            @Override public Component getListCellRendererComponent(JList<?> l,Object value,int index,boolean selected,boolean focus){
                var component=(JLabel)super.getListCellRendererComponent(l,value,index,selected,focus);
                component.putClientProperty("html.disable",Boolean.TRUE);
                component.setBorder(BorderFactory.createEmptyBorder(0,px(8),0,px(8)));
                component.setText(Objects.toString(value));component.setToolTipText(component.getText());
                return component;
            }
        });
        card.add(scroll(list));page.add(card,BorderLayout.CENTER);
        page.add(label("Ctrl/Cmd-click to toggle individual files; Ctrl/Cmd+A selects all.",Tone.MUTED,11,false),BorderLayout.SOUTH);
        return page;
    }
}
