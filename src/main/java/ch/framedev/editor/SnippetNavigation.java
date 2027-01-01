package ch.framedev.editor;

import org.fife.ui.rsyntaxtextarea.RSyntaxTextArea;
import javax.swing.*;
import javax.swing.text.BadLocationException;
import java.awt.event.ActionEvent;
import java.util.*;

/** Simple ordered tab stops for LSP and configured snippets; restore normal editing keys on exit. */
final class SnippetNavigation {
    private static final class Mark {
        final int number;
        int start,end;
        Mark(int number,int start,int end){this.number=number;this.start=start;this.end=end;}
    }
    private final RSyntaxTextArea area;
    private final List<Mark> marks=new ArrayList<>();
    private final Map<KeyStroke,Object> previous=new HashMap<>();
    private final Map<KeyStroke,String> installed=new HashMap<>();
    private int index;
    private boolean closed;
    private final javax.swing.event.CaretListener caretListener=event->SwingUtilities.invokeLater(this::checkCaret);
    private final java.awt.event.FocusListener focusListener=new java.awt.event.FocusAdapter(){
        @Override public void focusLost(java.awt.event.FocusEvent event){close();}
    };
    private final javax.swing.event.DocumentListener documentListener=new javax.swing.event.DocumentListener(){
        public void insertUpdate(javax.swing.event.DocumentEvent event){edited(event.getOffset(),0,event.getLength());}
        public void removeUpdate(javax.swing.event.DocumentEvent event){edited(event.getOffset(),event.getLength(),0);}
        public void changedUpdate(javax.swing.event.DocumentEvent event){}
    };
    SnippetNavigation(RSyntaxTextArea area,List<LspEdits.Stop> stops)throws BadLocationException{
        this.area=area;
        Set<Integer> seen=new HashSet<>();
        int length=area.getDocument().getLength();
        for(var stop:stops){
            if(!seen.add(stop.number()))continue;
            if(stop.start()<0||stop.end()<stop.start()||stop.end()>length)
                throw new BadLocationException("Invalid snippet stop",stop.start());
            marks.add(new Mark(stop.number(),stop.start(),stop.end()));
        }
        if(marks.size()<=1){closed=true;return;}
        bind("TAB",1);bind("shift TAB",-1);bind("ESCAPE",0);
        area.addCaretListener(caretListener);area.addFocusListener(focusListener);area.getDocument().addDocumentListener(documentListener);
    }
    private void checkCaret(){
        if(closed||marks.isEmpty())return;
        var mark=marks.get(index);
        if(area.getSelectionStart()<mark.start||area.getSelectionEnd()>mark.end)close();
    }
    private void edited(int offset,int removed,int inserted){
        if(closed)return;
        var active=marks.get(index);
        int end=offset+removed,delta=inserted-removed;
        // Only edits contained in the active placeholder can retain tab-stop navigation.
        if(offset<active.start||end>active.end){close();return;}
        for(int i=0;i<marks.size();i++){
            var mark=marks.get(i);
            if(mark==active){mark.end+=delta;continue;}
            if(mark.start>=end && (removed>0||mark.start>offset||i>index)){
                mark.start+=delta;mark.end+=delta;
            }else if(mark.end>offset){close();return;}
        }
    }
    private void bind(String key,int direction){
        var stroke=KeyStroke.getKeyStroke(key);var input=area.getInputMap();
        previous.put(stroke,input.get(stroke));
        String action="frame.snippet."+key;installed.put(stroke,action);input.put(stroke,action);
        area.getActionMap().put(action,new AbstractAction(){
            public void actionPerformed(ActionEvent event){
                if(direction==0){close();return;}
                if(closed)return;
                int next=Math.max(0,index+direction);
                if(next>=marks.size()){close();return;}
                index=next;var mark=marks.get(index);
                area.select(mark.start,mark.end);
                if(mark.number==0)close();
            }
        });
    }
    void close(){
        if(closed)return;closed=true;
        area.removeCaretListener(caretListener);area.removeFocusListener(focusListener);area.getDocument().removeDocumentListener(documentListener);
        var input=area.getInputMap();
        installed.forEach((stroke,id)->{
            if(id.equals(input.get(stroke))){
                Object old=previous.get(stroke);if(old==null)input.remove(stroke);else input.put(stroke,old);
            }
            area.getActionMap().remove(id);
        });
    }
}
