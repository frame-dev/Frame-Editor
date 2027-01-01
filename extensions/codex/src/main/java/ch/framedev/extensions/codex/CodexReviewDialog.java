package ch.framedev.extensions.codex;

import ch.framedev.assistant.ProjectEditSession;
import ch.framedev.assistant.ProjectReviewDialog;
import javax.swing.*;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.text.DefaultHighlighter;
import java.awt.*;
import java.nio.file.Path;
import java.util.*;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import static ch.framedev.config.InterfaceScale.px;

/** Codex-only review UI. Hunks are navigation, not permission to apply partial patches. */
final class CodexReviewDialog {
    private CodexReviewDialog(){}
    static ProjectReviewDialog.Decision show(Component parent,String title,ProjectEditSession.Review review,
                                             Path project,Set<Path> dirtyDocuments){
        if(!SwingUtilities.isEventDispatchThread())throw new IllegalStateException("Review requires EDT");
        var changes=review.changes();
        var dirty=new HashSet<Path>();dirtyDocuments.forEach(p->dirty.add(p.toAbsolutePath().normalize()));
        var blocked=new BitSet();var selected=new BitSet();
        for(int i=0;i<changes.size();i++){
            if(dirty.contains(project.resolve(changes.get(i).relativePath()).toAbsolutePath().normalize()))blocked.set(i);else selected.set(i);
        }
        Window owner=parent instanceof Window w?w:parent==null?null:SwingUtilities.getWindowAncestor(parent);
        var dialog=new JDialog(owner,title,Dialog.ModalityType.APPLICATION_MODAL);
        dialog.setName("codexReviewDialog");dialog.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        var result=new ProjectReviewDialog.Decision[]{new ProjectReviewDialog.Decision(ProjectReviewDialog.Action.CLOSE,List.of())};
        var model=new AbstractTableModel(){
            public int getRowCount(){return changes.size();}
            public int getColumnCount(){return 3;}
            public String getColumnName(int c){return switch(c){case 0->"Include";case 1->"Change";default->"File";};}
            public Class<?> getColumnClass(int c){return c==0?Boolean.class:String.class;}
            public boolean isCellEditable(int i,int c){return c==0&&!blocked.get(i);}
            public Object getValueAt(int i,int c){
                var change=changes.get(i);
                return switch(c){case 0->selected.get(i);case 1->blocked.get(i)?"Unsaved":change.kind().toString();default->change.relativePath().toString();};
            }
            public void setValueAt(Object value,int i,int c){if(isCellEditable(i,c)){selected.set(i,Boolean.TRUE.equals(value));fireTableCellUpdated(i,c);}}
        };
        var files=new JTable(model);files.setName("assistantReviewFiles");files.getAccessibleContext().setAccessibleName("Proposed files with include selections");
        files.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);files.setRowHeight(Math.max(px(28),files.getFontMetrics(files.getFont()).getHeight()+px(8)));
        files.setShowGrid(false);files.getColumnModel().getColumn(0).setMaxWidth(px(75));files.getColumnModel().getColumn(1).setMaxWidth(px(90));
        files.setDefaultRenderer(String.class,new DefaultTableCellRenderer(){
            @Override public Component getTableCellRendererComponent(JTable table,Object value,boolean isSelected,boolean focus,int row,int column){
                var label=(JLabel)super.getTableCellRendererComponent(table,"",isSelected,focus,row,column);
                label.putClientProperty("html.disable",Boolean.TRUE);label.setText(Objects.toString(value,""));label.setToolTipText(label.getText());return label;
            }
        });
        files.getTableHeader().setReorderingAllowed(false);
        var before=preview("assistantReviewBefore");var after=preview("assistantReviewAfter");
        var oldScroll=CodexUi.scroll(before);var newScroll=CodexUi.scroll(after);
        var compare=new JSplitPane(JSplitPane.HORIZONTAL_SPLIT,side("BEFORE",oldScroll),side("PROPOSED",newScroll));compare.setResizeWeight(.5);compare.setContinuousLayout(true);
        var fileCard=CodexUi.card(new BorderLayout(0,px(5)),7);fileCard.add(CodexUi.label("CHANGED FILES",CodexUi.Tone.MUTED,12,true),BorderLayout.NORTH);fileCard.add(CodexUi.scroll(files));
        var body=new JSplitPane(JSplitPane.HORIZONTAL_SPLIT,fileCard,compare);body.setResizeWeight(.28);body.setContinuousLayout(true);
        var prev=CodexUi.button("Previous hunk",false);prev.setName("codexReviewPrevHunk");
        var next=CodexUi.button("Next hunk",false);next.setName("codexReviewNextHunk");
        var prevFile=CodexUi.button("Previous file",false);prevFile.setName("codexReviewPrevFile");
        var nextFile=CodexUi.button("Next file",false);nextFile.setName("codexReviewNextFile");
        var position=CodexUi.label("Choose a file",CodexUi.Tone.NORMAL,12,true);position.setName("codexReviewHunkStatus");
        var choices=new JComboBox<String>();choices.setName("codexReviewHunks");choices.getAccessibleContext().setAccessibleName("Changed line hunks of selected file");
        var nav=CodexUi.transparent(new BorderLayout(px(4),px(3)));
        var navigationButtons=CodexUi.transparent(new FlowLayout(FlowLayout.LEADING,px(5),0));
        for(var button:List.of(prevFile,nextFile,prev,next))navigationButtons.add(button);
        nav.add(navigationButtons,BorderLayout.NORTH);
        var navigationChoice=CodexUi.transparent(new BorderLayout(px(5),0));navigationChoice.add(position,BorderLayout.WEST);navigationChoice.add(choices);nav.add(navigationChoice,BorderLayout.SOUTH);
        var sequence=new AtomicLong();var worker=new Thread[1];var diff=new CodexReviewDiff.Result[]{new CodexReviewDiff.Result(List.of(),false)};boolean[] updating={false};
        Runnable navigate=()->{
            int index=choices.getSelectedIndex(),count=diff[0].hunks().size();
            prev.setEnabled(index>0);next.setEnabled(index>=0&&index+1<count);choices.setEnabled(count>0);
            int row=files.getSelectedRow();prevFile.setEnabled(row>0);nextFile.setEnabled(row>=0&&row+1<files.getRowCount());
            if(index<0||index>=count){before.getHighlighter().removeAllHighlights();after.getHighlighter().removeAllHighlights();return;}
            var hunk=diff[0].hunks().get(index);
            position.setText((index+1)+" / "+count+" hunks"+(diff[0].coarse()?" · coarse regions":""));
            mark(before,hunk.before(),new Color(190,55,65));mark(after,hunk.after(),new Color(45,150,90));
        };
        choices.addActionListener(e->{if(!updating[0])navigate.run();});prev.addActionListener(e->choices.setSelectedIndex(Math.max(0,choices.getSelectedIndex()-1)));
        next.addActionListener(e->choices.setSelectedIndex(Math.min(choices.getItemCount()-1,choices.getSelectedIndex()+1)));
        prevFile.addActionListener(e->files.setRowSelectionInterval(files.getSelectedRow()-1,files.getSelectedRow()-1));
        nextFile.addActionListener(e->files.setRowSelectionInterval(files.getSelectedRow()+1,files.getSelectedRow()+1));
        files.getSelectionModel().addListSelectionListener(e->{
            if(e.getValueIsAdjusting())return;int index=files.getSelectedRow();if(index<0)return;
            var change=changes.get(files.convertRowIndexToModel(index));String oldText=Objects.toString(change.before(),""),newText=change.after();
            before.setText(oldText);after.setText(newText);
            before.setCaretPosition(0);after.setCaretPosition(0);
            long token=sequence.incrementAndGet();if(worker[0]!=null)worker[0].interrupt();
            updating[0]=true;choices.removeAllItems();diff[0]=new CodexReviewDiff.Result(List.of(),false);position.setText("Comparing changed lines…");updating[0]=false;navigate.run();
            worker[0]=Thread.startVirtualThread(()->{
                final CodexReviewDiff.Result calculated;
                try{calculated=CodexReviewDiff.compare(oldText,newText);}catch(java.util.concurrent.CancellationException cancelled){return;}
                SwingUtilities.invokeLater(()->{
                    if(sequence.get()!=token||!dialog.isDisplayable())return;
                    diff[0]=calculated;updating[0]=true;
                    for(int i=0;i<calculated.hunks().size();i++){
                        var h=calculated.hunks().get(i);
                        choices.addItem((i+1)+" · before "+h.before().display()+" → proposed "+h.after().display()+(h.coarse()?" (coarse)":""));
                    }
                    if(choices.getItemCount()>0)choices.setSelectedIndex(0);
                    else position.setText("No changed lines");
                    updating[0]=false;navigate.run();
                });
            });
        });
        var header=CodexUi.transparent(new BorderLayout(0,px(6)));
        header.add(CodexUi.label("CODEX / EXPLICIT REVIEW",CodexUi.Tone.ACCENT,12,true),BorderLayout.NORTH);
        var details=CodexUi.transparent(new BorderLayout(0,px(4)));
        details.add(CodexUi.label("Review proposed changes",CodexUi.Tone.NORMAL,20,true),BorderLayout.NORTH);
        details.add(CodexUi.label("Inspect individual hunks; Apply selected accepts entire checked files only. Unsaved files are excluded.",CodexUi.Tone.MUTED,11,false),BorderLayout.SOUTH);header.add(details);
        var toggles=CodexUi.transparent(new FlowLayout(FlowLayout.LEADING,px(5),0));
        var all=CodexUi.button("Select all eligible",false);var clear=CodexUi.button("Clear selection",false);
        var count=CodexUi.label("",CodexUi.Tone.NORMAL,11,true);count.setName("codexReviewSelection");toggles.add(all);toggles.add(clear);toggles.add(count);header.add(toggles,BorderLayout.SOUTH);
        var footer=CodexUi.transparent(new FlowLayout(FlowLayout.TRAILING,px(6),0));
        var apply=CodexUi.button("Apply selected",true);apply.setName("assistantReviewApply");
        var discard=CodexUi.button("Discard proposal",false);discard.setName("assistantReviewDiscard");
        var close=CodexUi.button("Close",false);close.setName("assistantReviewClose");
        footer.add(discard);footer.add(close);footer.add(apply);
        Runnable refresh=()->{
            apply.setText("Apply selected ("+selected.cardinality()+")");apply.setEnabled(!selected.isEmpty());
            count.setText(selected.cardinality()+" / "+changes.size()+" files"+(blocked.isEmpty()?"":" · "+blocked.cardinality()+" unsaved"));
        };
        model.addTableModelListener(event->refresh.run());all.addActionListener(event->{selected.set(0,changes.size());selected.andNot(blocked);model.fireTableDataChanged();});
        clear.addActionListener(event->{selected.clear();model.fireTableDataChanged();});
        apply.addActionListener(e->{if(files.isEditing())files.getCellEditor().stopCellEditing();var paths=selected.stream().mapToObj(i->changes.get(i).relativePath()).toList();
            if(!paths.isEmpty()){result[0]=new ProjectReviewDialog.Decision(ProjectReviewDialog.Action.APPLY,paths);dialog.dispose();}});
        close.addActionListener(e->dialog.dispose());discard.addActionListener(e->{result[0]=new ProjectReviewDialog.Decision(ProjectReviewDialog.Action.DISCARD,List.of());dialog.dispose();});
        dialog.getRootPane().setDefaultButton(close);dialog.getRootPane().registerKeyboardAction(e->dialog.dispose(),KeyStroke.getKeyStroke("ESCAPE"),JComponent.WHEN_IN_FOCUSED_WINDOW);
        var page=new JPanel(new BorderLayout(px(8),px(9)));page.setBorder(BorderFactory.createEmptyBorder(px(14),px(16),px(12),px(16)));
        var center=CodexUi.transparent(new BorderLayout(0,px(5)));center.add(nav,BorderLayout.NORTH);center.add(body);
        page.add(header,BorderLayout.NORTH);page.add(center);page.add(footer,BorderLayout.SOUTH);dialog.setContentPane(page);
        Rectangle screen=GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
        dialog.setSize(Math.min(px(1160),Math.max(640,screen.width-30)),Math.min(px(730),Math.max(400,screen.height-30)));
        dialog.setMinimumSize(new Dimension(Math.min(px(650),dialog.getWidth()),Math.min(px(390),dialog.getHeight())));dialog.setLocationRelativeTo(owner);
        refresh.run();navigate.run();
        if(!changes.isEmpty())files.setRowSelectionInterval(0,0);
        try{dialog.setVisible(true);}finally{sequence.incrementAndGet();if(worker[0]!=null)worker[0].interrupt();dialog.dispose();}
        return result[0];
    }
    private static JTextArea preview(String name){
        var text=new JTextArea();text.setName(name);text.getAccessibleContext().setAccessibleName(name.endsWith("Before")?"Original file":"Proposed file");text.setEditable(false);
        text.setFont(new Font(Font.MONOSPACED,Font.PLAIN,px(12)));text.setTabSize(4);text.setBackground(CodexUi.canvas());text.setBorder(BorderFactory.createEmptyBorder(px(5),px(6),px(5),px(6)));return text;
    }
    private static JPanel side(String title,JScrollPane scroll){var card=CodexUi.card(new BorderLayout(0,px(5)),7);card.add(CodexUi.label(title,CodexUi.Tone.MUTED,12,true),BorderLayout.NORTH);card.add(scroll);return card;}
    private static void mark(JTextArea text,CodexReviewDiff.Range range,Color tint){
        text.getHighlighter().removeAllHighlights();int length=text.getDocument().getLength();
        int start=Math.min(range.startOffset(),length),end=Math.min(range.endOffset(),length);
        text.setCaretPosition(start);
        if(end>start)try{
            Color background=text.getBackground(),foreground=text.getForeground();
            Color color=CodexUi.mix(background,tint,.24);
            if(CodexUi.contrast(color,foreground)<4.5)color=CodexUi.mix(background,tint,.12);
            text.getHighlighter().addHighlight(start,end,new DefaultHighlighter.DefaultHighlightPainter(color));
        }catch(javax.swing.text.BadLocationException ignored){}
    }
}
