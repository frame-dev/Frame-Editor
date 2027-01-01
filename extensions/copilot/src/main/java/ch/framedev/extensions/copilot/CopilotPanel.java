package ch.framedev.extensions.copilot;

import ch.framedev.assistant.ProjectEditSession;
import ch.framedev.assistant.AssistantTranscript;
import ch.framedev.assistant.ProjectReviewDialog;
import ch.framedev.extensions.ExtensionContext;
import javax.swing.*;
import java.awt.*;
import java.net.URI;
import java.nio.file.Path;
import java.util.List;
import java.util.*;
import java.util.concurrent.Callable;

final class CopilotPanel extends JPanel implements AutoCloseable {
    private final ExtensionContext context;
    private final CopilotProvider provider;
    private final JLabel status=new JLabel("Disconnected"), selection=new JLabel("No project files selected");
    private final AssistantTranscript output=new AssistantTranscript("Copilot");
    private final JTextArea prompt=new JTextArea(4,16);
    private final JComboBox<CopilotProvider.Model> models=new JComboBox<>();
    private final JComboBox<String> effort=new JComboBox<>();
    private final JButton refreshModels=new JButton("Refresh models"),newChat=new JButton("New chat"), historyButton=new JButton("History");
    private final CopilotHistory history;
    private CopilotHistory.Chat chat;
    private String account="";
    private Path conversationRoot;
    private final JComboBox<String> mode=new JComboBox<>(new String[]{"Chat · read only","Edit · review first"});
    private final JButton login=new JButton("Sign in"), logout=new JButton("Sign out"), files=new JButton("Select files"),
            send=primary("Send"), stop=new JButton("Stop"), reviewButton=new JButton("Review changes"),
            discard=new JButton("Discard"), device=new JButton("Open GitHub");
    private List<Path> selected=List.of();
    private Path selectedRoot;
    private volatile boolean closed, cancelled;
    private volatile ProjectEditSession completedProposal;
    private boolean busy, signedIn;
    private Runnable beforeWork=()->{};
    private ProjectEditSession pending;
    private ProjectEditSession.Review review;
    private String prior="";
    CopilotPanel(ExtensionContext context,CopilotProvider provider){
        super(new BorderLayout(px(8),px(8)));this.context=context;this.provider=provider;
        CopilotHistory local=null;try{local=new CopilotHistory(context.dataDirectory());}catch(Exception ignored){}
        history=local;resetConversation();
        models.addItem(new CopilotProvider.Model("","Provider default",List.of()));effort.addItem("Default");
        models.addActionListener(e->updateEfforts());refreshModels.addActionListener(e->loadModels());
        newChat.addActionListener(e->{resetConversation();status.setText("New chat");});
        historyButton.addActionListener(e->chooseHistory());
        setBorder(BorderFactory.createEmptyBorder(px(8),px(8),px(8),px(8)));
        var body=new DockBody();
        JPanel top=column();
        var heading=new JLabel("GitHub Copilot");
        heading.setFont(heading.getFont().deriveFont(Font.BOLD,heading.getFont().getSize2D()+4f));
        heading.setAlignmentX(LEFT_ALIGNMENT);top.add(heading);
        status.setAlignmentX(LEFT_ALIGNMENT);top.add(status);
        top.add(row(login,logout,newChat,historyButton));
        var checkConnection=new JButton("Check connection");
        checkConnection.addActionListener(e->checkStatus());
        String privacyDetail="Selected files and messages are sent to GitHub Copilot. Completed chat turns are stored locally by account and project. Account access and usage limits apply.";
        var privacy=new JButton("Privacy");privacy.getAccessibleContext().setAccessibleName("GitHub Copilot data and privacy information");
        privacy.setToolTipText(privacyDetail);privacy.addActionListener(e->JOptionPane.showMessageDialog(this,privacyDetail,"GitHub Copilot privacy",JOptionPane.INFORMATION_MESSAGE));
        top.add(row(checkConnection,device,privacy));
        JLabel disclosure=new JLabel("<html>Messages and selected files go to GitHub.</html>"){
            @Override public Color getForeground(){return readable(color("Frame.muted",color("Label.foreground",Color.GRAY)),color("Panel.background",Color.WHITE));}
        };
        disclosure.setAlignmentX(LEFT_ALIGNMENT);disclosure.setToolTipText(privacyDetail);top.add(disclosure);
        body.add(card(top),BorderLayout.NORTH);
        output.setEditable(false);
        var conversation=new JPanel(new BorderLayout(0,px(5)));conversation.setOpaque(false);
        conversation.add(section("Conversation"),BorderLayout.NORTH);
        var transcriptScroll=new JScrollPane(output);transcriptScroll.setBorder(BorderFactory.createEmptyBorder());
        transcriptScroll.setPreferredSize(new Dimension(px(180),px(110)));
        conversation.add(transcriptScroll,BorderLayout.CENTER);
        body.add(card(conversation),BorderLayout.CENTER);
        JPanel bottom=column();
        bottom.add(section("Context and model"));
        mode.setAlignmentX(LEFT_ALIGNMENT);mode.setMaximumSize(new Dimension(Integer.MAX_VALUE,mode.getPreferredSize().height));bottom.add(mode);
        // A provider may report a very long model label. Keep that full label
        // in the model and tooltip without forcing a horizontal dock overflow.
        models.setPrototypeDisplayValue(new CopilotProvider.Model("","Provider default",List.of()));
        models.addActionListener(e->{Object selectedModel=models.getSelectedItem();models.setToolTipText(selectedModel==null?"Model":selectedModel.toString());});
        bottom.add(row(models,effort));bottom.add(row(refreshModels,files));selection.setAlignmentX(LEFT_ALIGNMENT);bottom.add(selection);
        prompt.setLineWrap(true);prompt.setWrapStyleWord(true);JScrollPane sc=new JScrollPane(prompt);sc.setAlignmentX(LEFT_ALIGNMENT);bottom.add(sc);
        bottom.add(row(send,stop,reviewButton,discard));body.add(card(bottom),BorderLayout.SOUTH);
        var dockScroll=new JScrollPane(body,ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED,ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER){
            @Override public void doLayout(){super.doLayout();getViewport().doLayout();super.doLayout();getViewport().doLayout();}
        };
        dockScroll.setName("copilotDockScroll");dockScroll.setBorder(BorderFactory.createEmptyBorder());
        dockScroll.getVerticalScrollBar().setUnitIncrement(px(18));
        dockScroll.getViewport().addComponentListener(new java.awt.event.ComponentAdapter(){@Override public void componentResized(java.awt.event.ComponentEvent e){body.revalidate();}});
        add(dockScroll,BorderLayout.CENTER);revealFocusedControls(body);
        login.addActionListener(e->run(()->provider.login(this::append),this::showAuth));
        logout.addActionListener(e->{if(JOptionPane.showConfirmDialog(this,"Sign out of the GitHub Copilot CLI account? Other CLI clients may also be affected.","Sign out",JOptionPane.YES_NO_OPTION)==JOptionPane.YES_OPTION)run(provider::logout,this::showAuth);});
        device.addActionListener(e->{try{Desktop.getDesktop().browse(URI.create("https://github.com/login/device"));}catch(Exception ex){append("Open https://github.com/login/device in your browser.\n");}});
        files.addActionListener(e->selectFiles());send.addActionListener(e->send());stop.addActionListener(e->{cancelled=true;provider.cancel();status.setText("Cancelling…");});
        reviewButton.addActionListener(e->showReview());discard.addActionListener(e->discard());mode.addActionListener(e->update());
        update();
    }
    /** Theme-only styling. Uses standard Swing palette keys, including on older compatible Frame hosts. */
    private static int px(int value){
        Font font=UIManager.getFont("Label.font");return Math.max(value==0?0:1,Math.round(value*(font==null?13f:font.getSize2D())/13f));
    }
    private static Color color(String key,Color fallback){Color c=UIManager.getColor(key);return c==null?fallback:c;}
    private static Color mix(Color a,Color b,double w){return new Color((int)Math.round(a.getRed()*(1-w)+b.getRed()*w),
            (int)Math.round(a.getGreen()*(1-w)+b.getGreen()*w),(int)Math.round(a.getBlue()*(1-w)+b.getBlue()*w));}
    private static double linear(int v){double s=v/255.;return s<=.04045?s/12.92:Math.pow((s+.055)/1.055,2.4);}
    private static double luminance(Color c){return .2126*linear(c.getRed())+.7152*linear(c.getGreen())+.0722*linear(c.getBlue());}
    private static double contrast(Color a,Color b){double x=luminance(a),y=luminance(b);return (Math.max(x,y)+.05)/(Math.min(x,y)+.05);}
    private static Color readable(Color fg,Color bg){
        if(contrast(fg,bg)>=4.5)return fg;
        return contrast(Color.BLACK,bg)>=contrast(Color.WHITE,bg)?Color.BLACK:Color.WHITE;
    }
    private static JButton primary(String title){
        return new JButton(title){
            @Override public void updateUI(){
                super.updateUI();
                Color bg=color("Component.accentColor",new Color(88,103,199));
                setBackground(bg);setForeground(readable(color("Button.foreground",Color.WHITE),bg));
                putClientProperty("JButton.buttonType","roundRect");
            }
        };
    }
    private static JPanel column(){return new Column();}
    /** At normal sizes keep the conversation flexible. If the tool dock is short,
     * retain every control at its natural height and scroll the entire dock. */
    private static final class DockBody extends JPanel implements Scrollable {
        DockBody(){super(new BorderLayout(0,px(8)));setOpaque(false);}
        int layoutWidth(){
            if(getParent() instanceof JViewport v){
                int width=v.getExtentSize().width;
                if(v.getParent() instanceof JScrollPane scroll&&scroll.getWidth()>0){
                    Insets i=scroll.getInsets();int proposed=scroll.getWidth()-i.left-i.right-scroll.getVerticalScrollBar().getPreferredSize().width;
                    if(proposed>0)width=width>0?Math.min(width,proposed):proposed;
                }
                if(width>0)return width;
            }
            return Math.max(px(275),getWidth());
        }
        @Override public Dimension getPreferredScrollableViewportSize(){return new Dimension(px(360),px(640));}
        @Override public int getScrollableUnitIncrement(Rectangle visible,int orientation,int direction){return px(18);}
        @Override public int getScrollableBlockIncrement(Rectangle visible,int orientation,int direction){return Math.max(px(18),visible.height-px(24));}
        @Override public boolean getScrollableTracksViewportWidth(){return true;}
        @Override public boolean getScrollableTracksViewportHeight(){
            return getParent() instanceof JViewport v&&v.getExtentSize().height>=getPreferredSize().height;
        }
    }
    private static void revealFocusedControls(Container parent){
        for(Component child:parent.getComponents()){
            if(child instanceof JComponent c&&(child instanceof AbstractButton||child instanceof JComboBox<?>||
                    child instanceof javax.swing.text.JTextComponent t&&t.isEditable())){
                c.addFocusListener(new java.awt.event.FocusAdapter(){@Override public void focusGained(java.awt.event.FocusEvent e){
                    SwingUtilities.invokeLater(()->c.scrollRectToVisible(new Rectangle(0,0,c.getWidth(),Math.min(c.getHeight(),px(48)))));
                }});
            }
            if(child instanceof Container container)revealFocusedControls(container);
        }
    }
    /** Width-aware column, so a wrapped toolbar reserves its entire new height
     * immediately when the surrounding workbench becomes narrower. */
    private static final class Column extends JPanel {
        Column(){super(null);setOpaque(false);}
        int heightFor(int width){
            int height=0;for(Component c:getComponents())if(c.isVisible())height+=childHeight(c,width);
            return height;
        }
        private static int childHeight(Component c,int width){
            if(c instanceof WrapRow toolbar)return toolbar.heightFor(width);
            if(c instanceof JLabel label){
                Object html=label.getClientProperty(javax.swing.plaf.basic.BasicHTML.propertyKey);
                if(html instanceof javax.swing.text.View view&&width>0){view.setSize(width,0);return Math.max(label.getFontMetrics(label.getFont()).getHeight(),(int)Math.ceil(view.getPreferredSpan(javax.swing.text.View.Y_AXIS)));}
            }
            return c.getPreferredSize().height;
        }
        @Override public Dimension getPreferredSize(){
            int width=getWidth();if(width<=0){width=px(220);for(Component c:getComponents())width=Math.max(width,c.getPreferredSize().width);}
            return new Dimension(width,heightFor(width));
        }
        @Override public void doLayout(){
            int y=0,w=getWidth();
            for(Component c:getComponents())if(c.isVisible()){
                int h=childHeight(c,w);c.setBounds(0,y,w,h);y+=h;
            }
        }
    }
    private static JLabel section(String title){
        var label=new JLabel(title);label.setAlignmentX(LEFT_ALIGNMENT);label.setFont(label.getFont().deriveFont(Font.BOLD));return label;
    }
    private static JPanel card(JComponent content){
        var p=new JPanel(new BorderLayout()){
            @Override public Dimension getPreferredSize(){
                if(content instanceof Column column&&getParent()!=null){
                    Insets outer=getParent().getInsets(),inner=getInsets();
                    int parentWidth=getParent() instanceof DockBody body?body.layoutWidth():getParent().getWidth();
                    int width=Math.max(1,parentWidth-outer.left-outer.right);
                    return new Dimension(width,column.heightFor(Math.max(1,width-inner.left-inner.right))+inner.top+inner.bottom);
                }
                return super.getPreferredSize();
            }
            @Override protected void paintComponent(Graphics graphics){
                var g=(Graphics2D)graphics.create();
                try{
                    Color bg=color("Panel.background",Color.WHITE),fg=color("Panel.foreground",Color.BLACK);
                    g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
                    g.setColor(mix(bg,color("Frame.canvas",bg),.5));g.fillRoundRect(0,0,Math.max(0,getWidth()-1),Math.max(0,getHeight()-1),px(12),px(12));
                    g.setColor(mix(bg,fg,.20));g.drawRoundRect(0,0,Math.max(0,getWidth()-1),Math.max(0,getHeight()-1),px(12),px(12));
                }finally{g.dispose();}
            }
        };
        p.setOpaque(false);p.setBorder(BorderFactory.createEmptyBorder(px(8),px(8),px(8),px(8)));p.add(content);return p;
    }
    /** Wrap button groups at the actual dock width. Every existing action remains visible and focusable. */
    private static JPanel row(Component... items){
        var p=new WrapRow();
        for(Component c:items){if(c instanceof JButton button){button.putClientProperty("JButton.buttonType","roundRect");button.setMargin(new Insets(px(4),px(8),px(4),px(8)));}p.add(c);}
        return p;
    }
    private static final class WrapRow extends JPanel {
        WrapRow(){super(null);setOpaque(false);setAlignmentX(LEFT_ALIGNMENT);}
        int heightFor(int width){
            int gap=px(4),vGap=px(3),available=Math.max(1,width-2*gap),used=0,rowHeight=0,height=vGap;
            for(Component c:getComponents())if(c.isVisible()){
                Dimension d=c.getPreferredSize();int w=Math.min(available,d.width);
                if(used>0&&used+gap+w>available){height+=rowHeight+vGap;used=0;rowHeight=0;}
                used+=(used==0?0:gap)+w;rowHeight=Math.max(rowHeight,d.height);
            }
            return height+rowHeight+vGap;
        }
        @Override public Dimension getPreferredSize(){
            int width=getWidth();
            if(width<=0){width=2*px(4);for(Component c:getComponents())if(c.isVisible())width+=c.getPreferredSize().width+px(4);}
            return new Dimension(width,heightFor(width));
        }
        @Override public void doLayout(){
            int gap=px(4),vGap=px(3),available=Math.max(1,getWidth()-2*gap),x=gap,y=vGap,rowHeight=0;
            for(Component c:getComponents())if(c.isVisible()){
                Dimension d=c.getPreferredSize();int w=Math.min(available,d.width);
                if(x>gap&&x+w>gap+available){x=gap;y+=rowHeight+vGap;rowHeight=0;}
                c.setBounds(x,y,w,d.height);x+=w+gap;rowHeight=Math.max(rowHeight,d.height);
            }
        }
    }

    void beforeWork(Runnable action){beforeWork=action;}
    boolean inlineAvailable(){return !busy&&signedIn&&!closed;}
    String account(){return account;}
    void checkStatus(){if(!busy&&!closed)run(provider::status,this::showAuth);}
    private void showAuth(CopilotProvider.Auth a){
        String next=a.authenticated()?Objects.requireNonNullElse(a.login(),""):"";
        if(!next.equals(account)){account=next;resetConversation();models.removeAllItems();models.addItem(new CopilotProvider.Model("","Provider default",List.of()));}
        signedIn=a.authenticated();if(provider instanceof CopilotBackend backend)backend.expectedAccount(signedIn?account:null);status.setText(a.authenticated()?"Signed in - "+a.login():a.detail());update();
    }
    private void updateEfforts(){effort.removeAllItems();effort.addItem("Default");var m=(CopilotProvider.Model)models.getSelectedItem();if(m!=null)for(String e:m.efforts())effort.addItem(e);}
    private void loadModels(){run(provider::models,list->{models.removeAllItems();models.addItem(new CopilotProvider.Model("","Provider default",List.of()));for(var m:list)models.addItem(m);status.setText(list.isEmpty()?"No models reported by provider":"Available models loaded");});}
    private void resetConversation(){prior="";chat=CopilotHistory.Chat.create();conversationRoot=context.projectFolder();output.clearConversation();}
    private void ensureScope(){if(!Objects.equals(conversationRoot,context.projectFolder()))resetConversation();}
    private void saveTurn(String question,String answer){chat=chat.add(question,answer);if(history!=null&&!account.isBlank())try{history.save(account,conversationRoot,chat);}catch(Exception e){output.note("Local chat history could not be saved.");}}
    private void chooseHistory(){
        ensureScope();if(history==null||account.isBlank())return;
        run(()->history.list(account,conversationRoot),chats->{
            var chooser=new JComboBox<>(chats.toArray(CopilotHistory.Chat[]::new));var options=new Object[]{"Open","Delete","Cancel"};
            int action=JOptionPane.showOptionDialog(this,chooser,"Local Copilot chat history",JOptionPane.DEFAULT_OPTION,JOptionPane.PLAIN_MESSAGE,null,options,options[0]);
            var picked=(CopilotHistory.Chat)chooser.getSelectedItem();if(picked==null||action<0||action==2){status.setText("Ready");return;}
            if(action==1){try{history.delete(account,conversationRoot,picked);if(chat.id().equals(picked.id()))resetConversation();}catch(Exception ex){status.setText("Could not delete history");return;}}
            else {chat=picked;output.clearConversation();prior="";for(var turn:chat.turns()){output.begin(turn.question());output.appendAnswer(turn.answer());prior+="\nYou: "+turn.question()+"\nCopilot: "+turn.answer();}output.flush();if(prior.length()>12000)prior=prior.substring(prior.length()-12000);}
            status.setText("Ready");
        });
    }
    private void ui(Runnable r){if(!closed)context.runOnUiThread(()->{if(!closed)r.run();});}
    private void append(String text){ui(()->{if(output.getDocument().getLength()<300_000){output.appendAnswer(CopilotBackend.redact(text));output.setCaretPosition(output.getDocument().getLength());}});}
    private void update(){
        newChat.setEnabled(!busy&&pending==null);historyButton.setEnabled(!busy&&signedIn&&pending==null&&history!=null);refreshModels.setEnabled(!busy&&signedIn);models.setEnabled(!busy);effort.setEnabled(!busy);
        login.setEnabled(!busy&&!signedIn);logout.setEnabled(!busy&&signedIn);files.setEnabled(!busy&&pending==null);
        send.setEnabled(!busy&&signedIn&&pending==null);stop.setEnabled(busy&&pending==null);mode.setEnabled(!busy&&pending==null);
        reviewButton.setText(review==null ? "Review changes" : "Review changes ("+review.changes().size()+")");
        reviewButton.setEnabled(!busy&&pending!=null);discard.setEnabled(!busy&&pending!=null);
    }
    private <T> void run(Callable<T> work,java.util.function.Consumer<T> completed){
        if(closed||busy)return;beforeWork.run();busy=true;cancelled=false;status.setText("Working…");update();
        Thread.startVirtualThread(()->{
            try{T result=work.call();if(result instanceof Result r&&r.session()!=null){completedProposal=r.session();if(cancelled||closed){r.session().close();completedProposal=null;}}ui(()->{busy=false;if(!cancelled)completed.accept(result);else{discardCompleted();status.setText("Cancelled");}update();});}
            catch(Exception ex){ui(()->{busy=false;status.setText(cancelled?"Cancelled":"Error · "+CopilotBackend.redact(ex.getMessage()));update();});}
        });
    }
    private void selectFiles(){
        Path root=context.projectFolder();
        if(root==null){status.setText("Open a project first");return;}
        run(()->ProjectEditSession.suggestedFiles(root), candidates->{
            JList<Path> choices=new JList<>(candidates.toArray(Path[]::new));
            choices.setSelectionMode(ListSelectionModel.MULTIPLE_INTERVAL_SELECTION);
            if(Objects.equals(selectedRoot,root))for(int i=0;i<candidates.size();i++)if(selected.contains(candidates.get(i)))choices.addSelectionInterval(i,i);
            JScrollPane scroll=new JScrollPane(choices);scroll.setPreferredSize(new Dimension(480,300));
            if(JOptionPane.showConfirmDialog(this,scroll,"Choose files to send to GitHub Copilot",JOptionPane.OK_CANCEL_OPTION)==JOptionPane.OK_OPTION){
                selected=List.copyOf(choices.getSelectedValuesList());selectedRoot=root;selection.setText(selected.size()+" selected file(s)");selection.setToolTipText(selected.toString());
            }status.setText("Ready");
        });
    }
    private record Result(String answer,ProjectEditSession session,ProjectEditSession.Review proposal){}
    private void send(){
        ensureScope();String question=prompt.getText().strip();
        if(question.isEmpty())return;
        if(question.length()>16_000){status.setText("Message too long (16,000 characters maximum)");return;}
        boolean edit=mode.getSelectedIndex()==1;
        Path root=context.projectFolder();
        List<Path> chosen=Objects.equals(root,selectedRoot)?List.copyOf(selected):List.of();
        if(edit&&root==null){status.setText("Open a project for Edit mode");return;}
        if(edit&&chosen.isEmpty()){status.setText("Select project files first");return;}
        Set<Path> dirty=context.dirtyDocumentPaths();
        if(chosen.stream().anyMatch(p->dirty.contains(root.resolve(p).toAbsolutePath().normalize()))){status.setText("Save selected files before sending");return;}
        prompt.setText("");output.begin(question);
        var selectedModel=(CopilotProvider.Model)models.getSelectedItem();
        String model=selectedModel==null?"":selectedModel.id();
        String reasoning=effort.getSelectedIndex()<=0?"":String.valueOf(effort.getSelectedItem());
        String history=edit?"":prior;
        run(()->{
            ProjectEditSession snapshot=null;boolean retain=false;
            try{
                if(root!=null&&!chosen.isEmpty())snapshot=ProjectEditSession.create(root,chosen);
                String request=EditProposal.prompt(history.isEmpty()?question:"Previous conversation:\n"+history+"\nCurrent request:\n"+question,
                        snapshot==null?Map.of():snapshot.readOnlyContext(),edit);
                if(cancelled||closed)throw new java.io.IOException("Cancelled");
                java.util.concurrent.atomic.AtomicBoolean streamed=new java.util.concurrent.atomic.AtomicBoolean();
                String reply=provider.request(request,model,reasoning,edit?chunk->{}:chunk->{streamed.set(true);append(chunk);});
                if(!edit&&!streamed.get())append(reply);
                if(cancelled||closed)throw new java.io.IOException("Cancelled");
                if(!edit)return new Result(reply,null,null);
                String summary=EditProposal.stage(reply,snapshot);
                var proposal=snapshot.review();retain=true;
                return new Result(summary,snapshot,proposal);
            }finally{if(snapshot!=null&&!retain)snapshot.close();}
        },result->{
            if(result.session()!=null){pending=result.session();completedProposal=null;review=result.proposal();output.appendAnswer(result.answer());output.note(review.changes().size()+" proposed file change(s). Review before applying.");
                for(var change:review.changes())output.appendActivity("Proposed change",change.kind()+": "+change.relativePath());saveTurn(question,result.answer());}
            else {saveTurn(question,result.answer());prior=(history+"\nYou: "+question+"\nCopilot: "+result.answer());if(prior.length()>12000)prior=prior.substring(prior.length()-12000);}
            output.flush();status.setText("Ready");
        });
    }
    private void showReview(){
        if(pending==null||review==null)return;
        if(review.changes().isEmpty()){discard();return;}
        var session=pending;var reviewed=review;
        if(!Objects.equals(selectedRoot,context.projectFolder())){status.setText("Return to the original project to review or discard the proposal.");return;}
        var decision=ProjectReviewDialog.show(this,"Review GitHub Copilot changes",reviewed);
        // Modal review dispatches other UI events: verify the proposal and owner
        // are still current before any project write.
        if(closed||pending!=session||review!=reviewed)return;
        if(decision.action()==ProjectReviewDialog.Action.CLOSE)return;
        if(decision.action()==ProjectReviewDialog.Action.DISCARD){discard();return;}
        if(!Objects.equals(selectedRoot,context.projectFolder())){status.setText("Project changed; return to the original project before applying.");return;}
        try{
            // Keep the EDT occupied for bounded atomic apply so no editor buffer
            // can become dirty between validation and the actual write.
            session.applySelected(reviewed,decision.selected(),Set.copyOf(context.dirtyDocumentPaths()));
            var expected=new LinkedHashMap<Path,String>();
            reviewed.changes().stream().filter(change->decision.selected().contains(change.relativePath())).forEach(change->expected.put(change.relativePath(),change.after()));
            ExtensionContext.AppliedRefresh refresh;
            try{refresh=context.refreshAppliedFiles(selectedRoot,expected);}
            catch(RuntimeException failure){refresh=new ExtensionContext.AppliedRefresh(0,List.copyOf(expected.keySet()));}
            pending=null;review=null;
            String result="Applied "+decision.selected().size()+" selected change(s). "+refresh.refreshed()+" open tab(s) updated."
                    +(refresh.skipped().isEmpty()?"":" "+refresh.skipped().size()+" refresh conflict(s); buffers preserved.");
            status.setText(result);output.note(result+" Unselected files were left unchanged. Run tests from Frame when ready.");
            Thread.startVirtualThread(()->{try{session.close();}catch(Exception ignored){}});
            update();
        }catch(Exception ex){status.setText("Apply failed - "+CopilotBackend.redact(ex.getMessage()));}
    }
    private void discard(){var s=pending;pending=null;review=null;if(s!=null)run(()->{s.close();return true;},ignored->status.setText("Proposal discarded"));update();}
    private void discardCompleted(){var s=completedProposal;completedProposal=null;if(s!=null)Thread.startVirtualThread(()->{try{s.close();}catch(Exception ignored){}});}
    @Override public void close(){closed=true;provider.close();discardCompleted();var s=pending;pending=null;if(s!=null)Thread.startVirtualThread(()->{try{s.close();}catch(Exception ignored){}});}
}
