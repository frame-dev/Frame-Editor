package ch.framedev.editor;

import org.fife.ui.rsyntaxtextarea.RSyntaxTextArea;
import javax.swing.*;
import javax.swing.text.Position;
import javax.swing.text.BadLocationException;
import java.awt.event.ActionEvent;
import java.util.*;

/** Simple LSP tab stops. Restore the editor's shortcuts when the session ends. */
final class SnippetNavigation {
    private record Mark(int number, Position start, Position end) {}
    private final RSyntaxTextArea area;
    private final List<Mark> marks = new ArrayList<>();
    private final Map<KeyStroke,Object> previous = new HashMap<>();
    private final Map<KeyStroke,String> installed = new HashMap<>();
    private int index;
    private boolean closed;
    SnippetNavigation(RSyntaxTextArea area, List<LspEdits.Stop> stops) throws BadLocationException {
        this.area=area;
        Set<Integer> seen = new HashSet<>();
        for(var stop:stops) {
            if(!seen.add(stop.number()))continue;
            marks.add(new Mark(stop.number(),area.getDocument().createPosition(stop.start()),area.getDocument().createPosition(stop.end())));
        }
        if(marks.size() <= 1) { closed=true; return; }
        bind("TAB",1);bind("shift TAB",-1);bind("ESCAPE",0);
    }
    private void bind(String key,int direction) {
        var stroke=KeyStroke.getKeyStroke(key);
        var input=area.getInputMap();
        previous.put(stroke,input.get(stroke));
        String action="frame.snippet."+key;
        installed.put(stroke,action);
        input.put(stroke,action);
        area.getActionMap().put(action,new AbstractAction() {
            public void actionPerformed(ActionEvent event) {
                if(direction==0){close();return;}
                if(closed)return;
                int next=index+direction;
                if(next<0)next=0;
                if(next>=marks.size()){close();return;}
                index=next;
                Mark mark=marks.get(index);
                area.select(mark.start().getOffset(),mark.end().getOffset());
                if(mark.number()==0)close();
            }
        });
    }
    void close() {
        if(closed)return;
        closed=true;
        var input=area.getInputMap();
        installed.forEach((stroke,id)->{
            if(id.equals(input.get(stroke))){
                Object old=previous.get(stroke);
                if(old==null)input.remove(stroke);else input.put(stroke,old);
            }
            area.getActionMap().remove(id);
        });
    }
}
