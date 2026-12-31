package ch.framedev.ui;

import static ch.framedev.config.InterfaceScale.px;

import ch.framedev.editor.DocumentTab;

import java.awt.*;
import java.awt.event.*;
import java.util.*;
import java.util.List;
import java.util.regex.Pattern;

import javax.swing.*;
import javax.swing.Timer;

final class Navigation {
    private final Editor e;
    private OutlineView structure;
    private boolean structureVisible;
    private int structureHeight=230;
    private JSplitPane split;
    private final Timer timer = new Timer(300, a -> populate());
    private final Deque<Place> back = new ArrayDeque<>(), forward = new ArrayDeque<>();

    private record Place(DocumentTab tab, int offset) {}

    private DocumentTab last;
    private boolean moving;
    private final DoubleShiftGesture shift = new DoubleShiftGesture();
    private final WindowFocusListener shiftFocus = new WindowAdapter(){ @Override public void windowLostFocus(WindowEvent event){shift.reset();} };
    private final KeyEventDispatcher keys = this::key;

    Navigation(Editor e) {
        this.e = e;
        timer.setRepeats(false);
    }
    // Outline is closed at startup; build its Swing tree only when first opened.
    private OutlineView structure(){
        if(structure!=null)return structure;
        structure=new OutlineView(this::toggleStructure,(doc,symbol)->{
            if(!e.documents.containsKey(doc.pane))return;
            mark(); e.select(doc);
            try {
                int line=Math.min(symbol.line(),doc.area.getLineCount()-1);
                int start=doc.area.getLineStartOffset(line);
                int end=doc.area.getLineEndOffset(line);
                doc.area.setCaretPosition(Math.min(end-1,start+Math.max(0,symbol.character())));
                doc.area.requestFocusInWindow();
            }catch(javax.swing.text.BadLocationException ignored){}
        },this::structureDockMenu);
        if(e.config!=null)structure.applyTheme(e.config.theme);
        return structure;
    }
    boolean structureVisible(){return structureVisible;}
    JPanel structurePanel(){return structure();}
    boolean structureInitialized(){return structure!=null;}
    void applyTheme(ch.framedev.theme.Theme theme){if(structure!=null)structure.applyTheme(theme);}
    private void rememberSize(){
        if(split!=null&&split.getHeight()>100)structureHeight=Math.max(70,split.getHeight()-split.getDividerLocation());
    }
    JComponent sidebar(JComponent explorerPanel){
        rememberSize();
        if(!structureVisible||e.terminals.docks.hasPreference("Structure")){split=null;return explorerPanel;}
        split=new JSplitPane(JSplitPane.VERTICAL_SPLIT,explorerPanel,structure());
        split.setResizeWeight(1);
        split.setContinuousLayout(true);
        split.setDividerSize(px(5));
        var current=split;
        SwingUtilities.invokeLater(()->{if(split==current)current.setDividerLocation(Math.max(100,current.getHeight()-structureHeight));});
        return split;
    }
    void toggleStructure(){
        rememberSize();
        structureVisible=!structureVisible;
        if(structureVisible){
            e.visible=true;populate();applyTheme(e.config.theme);
            if(!e.terminals.docks.hasPreference("Structure"))e.terminals.docks.revealExplorer();
            e.layoutPanels();
            if(e.terminals.docks.hasPreference("Structure")) showDockedStructure();
        } else {
            timer.stop();
            if(structure!=null)structure.cancelPending();
            e.terminals.removeTool("Structure");
            e.layoutPanels();
        }
    }

    private void showDockedStructure() {
        e.terminals.docks.onHide(structure,()->{structureVisible=false;timer.stop();structure.cancelPending();});
        e.terminals.panel("Structure",structure);
    }

    private void structureDockMenu(JButton button) {
        var menu=new JPopupMenu();
        for(var position:DockManager.Position.values()) {
            var move=new JMenuItem(switch(position){case LEFT->"Dock left";case RIGHT->"Dock right";case BOTTOM->"Dock bottom";});
            move.setEnabled(e.terminals.docks.position(structure)!=position);
            move.addActionListener(event->{
                var docks=e.terminals.docks;
                if(docks.contains(structure))docks.move(structure,position);
                else {
                    docks.pin("Structure",position);
                    e.layoutPanels();
                    showDockedStructure();
                }
            });
            menu.add(move);
        }
        var explorerItem=new JMenuItem("Return to Explorer");
        explorerItem.setEnabled(e.terminals.docks.hasPreference("Structure"));
        explorerItem.addActionListener(event->{
            e.terminals.docks.clearPreference("Structure");
            e.terminals.removeTool("Structure");
            structureVisible=true;e.visible=true;populate();e.terminals.docks.revealExplorer();e.layoutPanels();
        });
        menu.addSeparator();menu.add(explorerItem);
        menu.show(button,0,button.getHeight());
    }

    void register() {
        var a = e.actions;
        a.register(
                "structure",
                "File structure",
                this::toggleStructure);
        a.register("goLine", "Go to line…", this::line);
        a.register("back", "Navigate back", () -> jump(back, forward));
        a.register("forward", "Navigate forward", () -> jump(forward, back));
        a.register("duplicate", "Duplicate line or selection", this::duplicate);
        a.register("everywhere", "Search everywhere", () -> e.project.picker(true));
        KeyboardFocusManager.getCurrentKeyboardFocusManager().addKeyEventDispatcher(keys);
        e.addWindowFocusListener(shiftFocus);
    }

    void dispose() {
        KeyboardFocusManager.getCurrentKeyboardFocusManager().removeKeyEventDispatcher(keys);
        e.removeWindowFocusListener(shiftFocus);shift.reset();
        timer.stop();
        if(structure!=null)structure.dispose();
    }

    boolean key(KeyEvent k) {
        if (!e.isActive()) { shift.reset(); return false; }
        if (shift.accept(k)) {
            SwingUtilities.invokeLater(() -> e.project.picker(true));
            return true;
        }
        return false;
    }
    void mark() {
        if (e.current() == null || moving) return;
        back.push(new Place(e.current(), e.current().area.getCaretPosition()));
        while (back.size() > 80) back.removeLast();
        forward.clear();
    }

    void changed() {
        var d = e.current();
        if (last != d) {
            if (!moving && last != null && e.documents.containsKey(last.pane)) {
                back.push(new Place(last, last.area.getCaretPosition()));
                forward.clear();
                while (back.size() > 80) back.removeLast();
            }
            last = d;
            edited();
        }
    }

    void edited() {
        if (structure!=null && structure.isShowing()) {
            structure.cancelPending();
            timer.restart();
        }
    }

    private void jump(Deque<Place> from, Deque<Place> to) {
        while (!from.isEmpty()) {
            Place place = from.pop();
            if (!e.documents.containsKey(place.tab.pane)) continue;
            if (e.current() != null)
                to.push(new Place(e.current(), e.current().area.getCaretPosition()));
            moving = true;
            try {
                e.select(place.tab);
                place.tab.area.setCaretPosition(
                        Math.min(place.offset, place.tab.area.getDocument().getLength()));
                place.tab.area.requestFocusInWindow();
            } finally {
                moving = false;
            }
            break;
        }
    }

    private void line() {
        var d = e.current();
        if (d == null) return;
        String text =
                JOptionPane.showInputDialog(e, "Line number (1–" + d.area.getLineCount() + ")");
        if (text == null) return;
        try {
            int n = Integer.parseInt(text.strip());
            if (n < 1 || n > d.area.getLineCount()) throw new NumberFormatException();
            mark();
            d.area.setCaretPosition(d.area.getLineStartOffset(n - 1));
        } catch (Exception error) {
            e.status.setText("Invalid line number");
        }
    }

    private void duplicate() {
        var d = e.current();
        if (d == null) return;
        var a = d.area;
        if (a.getSelectedText() != null) {
            a.insert(a.getSelectedText(), a.getSelectionEnd());
            return;
        }
        var row = a.getDocument().getDefaultRootElement().getElement(a.getCaretLineNumber());
        try {
            int end = row.getEndOffset() - 1;
            a.insert("\n" + a.getText(row.getStartOffset(), end - row.getStartOffset()), end);
        } catch (javax.swing.text.BadLocationException ex) {
            e.error(ex);
        }
    }

    void populate() { structure().populate(e.current()); }

    JComponent rail() {
        var box = Box.createVerticalBox();
        box.setBorder(BorderFactory.createEmptyBorder(px(5), px(4), px(5), px(4)));
        for (String id : e.config.layout.list("activityBar")) {
            if (id.equals("build")) box.add(Box.createVerticalGlue());
            var b = new JToggleButton(e.actions.get(id));
            b.setHideActionText(true);
            b.setIcon(new Glyph(id, 19));
            b.setSelected((id.equals("explorer") && e.visible) || (id.equals("structure") && structureVisible));
            b.setToolTipText(
                    e.actions.get(id).getValue(Action.NAME)
                            + "  "
                            + Workspace.shortcut(e.actions.get(id)));
            b.putClientProperty("JButton.buttonType", "toolBarButton");
            b.setMaximumSize(new Dimension(px(34), px(33)));
            b.setPreferredSize(new Dimension(px(34), px(33)));
            b.setMinimumSize(new Dimension(px(34), px(22)));
            b.setMargin(new Insets(px(3), px(3), px(3), px(3)));
            b.setFocusable(false);
            b.addActionListener(event -> b.setSelected(false));
            box.add(b);
            box.add(Box.createVerticalStrut(px(3)));
        }
        e.actions.forEach((id,action)->{
            if(!Boolean.TRUE.equals(action.getValue(Workspace.EXTENSION_ACTIVITY)))return;
            var button=new JButton(action);
            String name=String.valueOf(action.getValue(Action.NAME));
            int colon=name.indexOf(':');String shortName=colon>=0?name.substring(colon+1).strip():name;
            button.setText(button.getIcon()!=null?"":shortName.isEmpty()?"E":shortName.substring(0,Math.min(2,shortName.length())));
            button.setToolTipText(name);button.getAccessibleContext().setAccessibleName(name);
            button.setPreferredSize(new Dimension(px(34), px(33)));button.setMaximumSize(new Dimension(px(34), px(33)));button.setFocusable(false);
            button.putClientProperty("JButton.buttonType","toolBarButton");box.add(button);box.add(Box.createVerticalStrut(px(3)));
        });
        return box;
    }
}
