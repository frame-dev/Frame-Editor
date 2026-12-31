package ch.framedev.assistant;

import javax.swing.*;
import javax.swing.table.AbstractTableModel;
import javax.swing.text.DefaultHighlighter;
import java.awt.*;
import java.nio.file.Path;
import java.util.*;
import java.util.List;

/** Shared, explicit multi-file review used by assistant extensions. Does not write files. */
public final class ProjectReviewDialog {
    public enum Action { APPLY, DISCARD, CLOSE }
    public record Decision(Action action,List<Path> selected) {
        public Decision { Objects.requireNonNull(action); selected=List.copyOf(selected); }
    }
    private ProjectReviewDialog() {}

    /** EDT-only modal review. Closing leaves the caller's pending proposal intact. */
    public static Decision show(Component parent,String title,ProjectEditSession.Review review) {
        if(!SwingUtilities.isEventDispatchThread())throw new IllegalStateException("Review must run on the Swing event thread");
        Objects.requireNonNull(review);
        Window owner=parent instanceof Window w?w:parent==null?null:SwingUtilities.getWindowAncestor(parent);
        var dialog=new JDialog(owner,title,Dialog.ModalityType.APPLICATION_MODAL);
        var changes=review.changes();
        var selected=new BitSet(changes.size());selected.set(0,changes.size());
        var result=new Decision[]{new Decision(Action.CLOSE,List.of())};
        var model=new AbstractTableModel(){
            public int getRowCount(){return changes.size();}
            public int getColumnCount(){return 3;}
            public String getColumnName(int col){return switch(col){case 0->"Include";case 1->"Change";default->"File";};}
            public Class<?> getColumnClass(int col){return col==0?Boolean.class:String.class;}
            public boolean isCellEditable(int row,int col){return col==0;}
            public Object getValueAt(int row,int col){var c=changes.get(row);return switch(col){case 0->selected.get(row);case 1->c.kind().name();default->c.relativePath().toString();};}
            public void setValueAt(Object value,int row,int col){if(col==0){selected.set(row,Boolean.TRUE.equals(value));fireTableCellUpdated(row,col);}}
        };
        var files=new JTable(model);files.setName("assistantReviewFiles");files.getAccessibleContext().setAccessibleName("Review files and include selections");
        files.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        files.getColumnModel().getColumn(0).setMaxWidth(75);files.getColumnModel().getColumn(1).setMaxWidth(90);
        JTextArea before=preview("assistantReviewBefore"),after=preview("assistantReviewAfter");
        var compare=new JSplitPane(JSplitPane.HORIZONTAL_SPLIT,side("Before",before),side("After",after));compare.setResizeWeight(.5);
        compare.setContinuousLayout(true);
        var body=new JSplitPane(JSplitPane.HORIZONTAL_SPLIT,new JScrollPane(files),compare);body.setResizeWeight(.28);body.setContinuousLayout(true);
        var description=new JLabel("Check changes to apply. Unchecked files will not be modified.");
        description.setBorder(BorderFactory.createEmptyBorder(6,8,6,8));
        var header=new JPanel(new BorderLayout());header.add(description,BorderLayout.NORTH);
        var toggles=new JPanel(new FlowLayout(FlowLayout.LEFT));
        var all=new JButton("Select all");var clear=new JButton("Clear selection");
        toggles.add(all);toggles.add(clear);header.add(toggles,BorderLayout.SOUTH);
        var apply=new JButton();apply.setName("assistantReviewApply");
        var discard=new JButton("Discard proposal");discard.setName("assistantReviewDiscard");
        var close=new JButton("Close");close.setName("assistantReviewClose");
        Runnable refresh=()->{apply.setText("Apply selected ("+selected.cardinality()+")");apply.setEnabled(!selected.isEmpty());};
        model.addTableModelListener(event->refresh.run());
        all.addActionListener(event->{selected.set(0,changes.size());model.fireTableDataChanged();});
        clear.addActionListener(event->{selected.clear();model.fireTableDataChanged();});
        files.getSelectionModel().addListSelectionListener(event->{
            if(event.getValueIsAdjusting())return;
            int row=files.getSelectedRow();if(row<0)return;
            var change=changes.get(files.convertRowIndexToModel(row));
            showChange(before,after,change);
        });
        if(!changes.isEmpty())files.setRowSelectionInterval(0,0);
        apply.addActionListener(event->{
            if(files.isEditing())files.getCellEditor().stopCellEditing();
            var paths=selected.stream().mapToObj(i->changes.get(i).relativePath()).toList();
            if(paths.isEmpty())return;
            result[0]=new Decision(Action.APPLY,paths);dialog.dispose();
        });
        discard.addActionListener(event->{result[0]=new Decision(Action.DISCARD,List.of());dialog.dispose();});
        close.addActionListener(event->dialog.dispose());
        var footer=new JPanel(new FlowLayout(FlowLayout.RIGHT));footer.add(discard);footer.add(close);footer.add(apply);
        dialog.add(header,BorderLayout.NORTH);dialog.add(body,BorderLayout.CENTER);dialog.add(footer,BorderLayout.SOUTH);
        dialog.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        dialog.getRootPane().registerKeyboardAction(event->dialog.dispose(),KeyStroke.getKeyStroke("ESCAPE"),JComponent.WHEN_IN_FOCUSED_WINDOW);
        // Do not default Enter to Apply: selecting or inspecting a file must not approve it.
        refresh.run();
        dialog.setSize(1000,620);dialog.setMinimumSize(new Dimension(620,360));dialog.setLocationRelativeTo(owner);
        dialog.setVisible(true);
        return result[0];
    }

    private static JTextArea preview(String name){
        var area=new JTextArea();area.setName(name);area.setEditable(false);area.setFont(new Font(Font.MONOSPACED,Font.PLAIN,12));area.setTabSize(4);return area;
    }
    private static JPanel side(String label,JTextArea area){
        var panel=new JPanel(new BorderLayout());var heading=new JLabel(label);heading.setBorder(BorderFactory.createEmptyBorder(4,6,4,6));panel.add(heading,BorderLayout.NORTH);panel.add(new JScrollPane(area),BorderLayout.CENTER);return panel;
    }

    // Mark the contiguous changed region using common prefix/suffix. The full
    // texts are always available, including multiple independent changes.
    private static void showChange(JTextArea before,JTextArea after,ProjectEditSession.Change change){
        String a=Objects.toString(change.before(),""),b=change.after();
        before.setText(a);after.setText(b);
        int prefix=0,suffix=0,limit=Math.min(a.length(),b.length());
        while(prefix<limit&&a.charAt(prefix)==b.charAt(prefix))prefix++;
        while(suffix<limit-prefix&&a.charAt(a.length()-1-suffix)==b.charAt(b.length()-1-suffix))suffix++;
        mark(before,prefix,a.length()-suffix);mark(after,prefix,b.length()-suffix);
    }
    private static void mark(JTextArea text,int start,int end){
        text.getHighlighter().removeAllHighlights();
        text.setCaretPosition(Math.min(start,text.getDocument().getLength()));
        if(start>=end)return;
        Color color=UIManager.getColor("TextArea.selectionBackground");
        if(color==null)color=text.getSelectionColor();
        try{text.getHighlighter().addHighlight(start,end,new DefaultHighlighter.DefaultHighlightPainter(color));}
        catch(javax.swing.text.BadLocationException impossible){/* full text is still displayed */}
    }
}