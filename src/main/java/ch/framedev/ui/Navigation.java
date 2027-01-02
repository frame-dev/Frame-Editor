package ch.framedev.ui;

import static ch.framedev.config.InterfaceScale.px;

import ch.framedev.editor.DocumentTab;

import java.awt.*;
import java.awt.event.*;
import java.util.*;
import java.util.List;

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

    private record Place(DocumentTab tab, java.nio.file.Path path, int offset, int line, int column, java.nio.file.Path project) {}
    private java.nio.file.Path recentProject;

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
            if(structure!=null)structure.clearLexicalCache();
            e.terminals.removeTool("Structure");
            e.layoutPanels();
        }
    }

    private void showDockedStructure() {
        e.terminals.docks.onHide(structure,()->{structureVisible=false;timer.stop();structure.clearLexicalCache();});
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
        var docks=e.terminals.docks;
        for(var side:List.of(DockManager.Position.LEFT,DockManager.Position.RIGHT)){
            int slot=docks.nextStackGroup(side);
            var stack=new JMenuItem(side==DockManager.Position.LEFT?"Stack in new left group":"Stack in new right group");
            stack.setEnabled(slot>0);
            stack.addActionListener(event->{
                if(docks.contains(structure))docks.moveToGroup(structure,side,slot);
                else{
                    docks.pinStack("Structure",side,slot);
                    e.layoutPanels();showDockedStructure();
                }
            });
            menu.add(stack);
        }        var explorerItem=new JMenuItem("Return to Explorer");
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
        a.register("workspaceSymbols","Workspace symbols",()->{
            var project=e.selectedProjectDirectory();
            if(project==null){e.status.setText("Open a project first");return;}
            new WorkspaceSymbols(e,project).show();
        });
        a.register("recentLocations","Recent locations",this::recentLocations);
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
    private Place capture(DocumentTab tab){
        int offset=tab.area.getCaretPosition();
        return new Place(tab,tab.path,offset,tab.area.getCaretLineNumber(),offset-tab.area.getLineStartOffsetOfCurrentLine(),e.selectedProjectDirectory());
    }
    private void resetHistoryIfProjectChanged(){
        var project=e.selectedProjectDirectory();
        if(!Objects.equals(project,recentProject)){recentProject=project;back.clear();forward.clear();last=null;
            if(structure!=null)structure.clearLexicalCache();}
    }
    boolean paletteHistoryAvailable(String id){
        resetHistoryIfProjectChanged();
        return id.equals("forward")?!forward.isEmpty():!back.isEmpty();
    }
    private void recentLocations(){
        resetHistoryIfProjectChanged();
        var list=ProjectTools.list();var rows=new ArrayList<ProjectTools.Item>();var seen=new HashSet<String>();
        for(var place:back){
            String label=Objects.toString(place.path,place.tab.title())+":"+(place.line+1)+":"+(place.column+1);
            if(seen.add(label))rows.add(new ProjectTools.Item(label,()->{mark();visit(place);}));
        }
        var dialog=new JDialog(e,"Recent locations",Dialog.ModalityType.MODELESS);
        var wrapped=rows.stream().map(row->new ProjectTools.Item(row.label(),()->{dialog.dispose();row.action().run();})).toArray(ProjectTools.Item[]::new);
        list.setListData(wrapped);if(wrapped.length>0)list.setSelectedIndex(0);list.setName("recentLocations");
        dialog.add(new JScrollPane(list));dialog.setSize(580,360);dialog.setLocationRelativeTo(e);
        dialog.getRootPane().registerKeyboardAction(a->dialog.dispose(),KeyStroke.getKeyStroke("ESCAPE"),JComponent.WHEN_IN_FOCUSED_WINDOW);
        dialog.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);dialog.setVisible(true);list.requestFocusInWindow();
    }
    private boolean visit(Place place){
        if(!Objects.equals(place.project,e.selectedProjectDirectory()))return false;
        moving=true;
        try{
            if(e.documents.containsValue(place.tab) && Objects.equals(place.path,place.tab.path)){
                e.select(place.tab);
                place.tab.area.setCaretPosition(Math.min(place.offset,place.tab.area.getDocument().getLength()));
                place.tab.area.requestFocusInWindow();return true;
            }
            if(place.path==null || !java.nio.file.Files.isRegularFile(place.path))return false;
            e.project.go(place.path,place.line,place.column);
            return e.current()!=null&&place.path.equals(e.current().path);
        }finally{moving=false;}
    }
    void mark() {
        resetHistoryIfProjectChanged();
        if (e.current() == null || moving) return;
        back.push(capture(e.current()));
        while (back.size() > 80) back.removeLast();
        forward.clear();
    }

    void changed() {
        resetHistoryIfProjectChanged();
        var d = e.current();
        if (last != d) {
            if (!moving && last != null && e.documents.containsKey(last.pane)) {
                back.push(capture(last));
                forward.clear();
                while (back.size() > 80) back.removeLast();
            }
            last = d;
            edited();
        }
    }

    void resetOutlineCache(){
        if(structure!=null){structure.clearLexicalCache();edited();}
    }

    void edited(DocumentTab changed){if(changed==e.current())edited();}
    void edited() {
        if (structure!=null && structure.isShowing()) {
            structure.cancelPending();
            timer.restart();
        }
    }

    private void jump(Deque<Place> from, Deque<Place> to) {
        resetHistoryIfProjectChanged();
        while(!from.isEmpty()){
            var place=from.pop();var current=e.current()==null?null:capture(e.current());
            if(visit(place)){if(current!=null)to.push(current);break;}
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
        box.setBorder(BorderFactory.createCompoundBorder(DockStyle.divider(0,0,0,1),BorderFactory.createEmptyBorder(px(5),px(4),px(5),px(4))));
        for (String id : e.config.layout.list("activityBar")) {
            if (id.equals("build")) box.add(Box.createVerticalGlue());
            var b = new JToggleButton(e.actions.get(id)){
                @Override protected void paintComponent(Graphics graphics){
                    super.paintComponent(graphics);
                    if(isSelected()){
                        graphics.setColor(ch.framedev.theme.ThemePalette.contrasting(Glyph.accent(),ch.framedev.theme.ThemePalette.surface(),3.0));
                        graphics.fillRoundRect(0,px(5),px(3),Math.max(1,getHeight()-px(10)),px(3),px(3));
                    }
                }
            };
            b.setHideActionText(true);
            b.getAccessibleContext().setAccessibleName(String.valueOf(e.actions.get(id).getValue(Action.NAME)));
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
            b.setFocusable(true);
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
            button.setPreferredSize(new Dimension(px(34), px(33)));button.setMaximumSize(new Dimension(px(34), px(33)));button.setFocusable(true);
            button.putClientProperty("JButton.buttonType","toolBarButton");box.add(button);box.add(Box.createVerticalStrut(px(3)));
        });
        return box;
    }
}
