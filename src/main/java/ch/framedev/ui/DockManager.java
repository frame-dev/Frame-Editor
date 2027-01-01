package ch.framedev.ui;

import static ch.framedev.config.InterfaceScale.px;

import ch.framedev.config.Yaml;
import ch.framedev.theme.Theme;

import javax.swing.*;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.List;

/** Moves existing tool components between dock groups. Terminal/run sessions remain in their original dock. */
final class DockManager {
    enum Position { LEFT, RIGHT, BOTTOM }

    private final Editor editor;
    private final TerminalDock bottom;
    private final Path preferences;
    private final JTabbedPane left = group("leftToolDock"), right = group("rightToolDock");
    private final Map<String,Position> positions = new LinkedHashMap<>();
    private record StackSlot(Position side,int index){}
    private final Map<String,Integer> stackSlots=new LinkedHashMap<>();
    private final Map<StackSlot,JTabbedPane> stacked=new LinkedHashMap<>();
    private final Map<StackSlot,Integer> stackHeights=new HashMap<>();
    private final Map<Component,String> tools = new IdentityHashMap<>();
    private final Map<Component,JDialog> floating=new IdentityHashMap<>();
    private final Set<String> floatingPreferences=new HashSet<>();
    private final Map<Component,Runnable> onHide = new IdentityHashMap<>();
    private JComponent base;
    private JComponent explorerTab;
    private Position explorerSide=Position.LEFT;
    private boolean leftCollapsed,rightCollapsed,selectExplorerOnLayout;
    private boolean leftWidthStored,rightWidthStored;
    private int configuredExplorerWidth=-1;
    private JSplitPane leftSplit, rightSplit;
    private int leftWidth=px(275),rightWidth=px(275);
    private boolean laidOutLeft,laidOutRight;
    private Set<StackSlot> laidOutSlots=Set.of();
    private boolean laidOutPrimaryLeft,laidOutPrimaryRight;
    private Component dragging;
    private Point pressed;
    private boolean dragStarted;
    private final DropOverlay overlay = new DropOverlay();
    private final javax.swing.Timer resizeSave = new javax.swing.Timer(400, event -> save());

    DockManager(Editor editor, TerminalDock bottom) {
        this(editor,bottom,Yaml.HOME.resolve("tool-docks.yml"));
    }

    DockManager(Editor editor, TerminalDock bottom, Path preferences) {
        this.editor=editor;this.bottom=bottom;this.preferences=preferences;
        read();
        resizeSave.setRepeats(false);
        configureSideGroup(left,Position.LEFT,true);
        configureSideGroup(right,Position.RIGHT,true);
        popup(bottom);
        editor.addWindowFocusListener(new java.awt.event.WindowAdapter(){
            @Override public void windowLostFocus(java.awt.event.WindowEvent event){cancelDrag();}
        });
    }

    private void configureSideGroup(JTabbedPane pane,Position side,boolean primary){
        pane.putClientProperty("JTabbedPane.tabClosable",true);
        var controls=Box.createHorizontalBox();controls.add(selector(pane));
        if(primary){
            var collapse=new JButton("-");
            collapse.setToolTipText("Collapse sidebar (preserves tools)");
            collapse.getAccessibleContext().setAccessibleName("Collapse sidebar");
            collapse.putClientProperty("JButton.buttonType","toolBarButton");
            collapse.addActionListener(event->collapse(side));controls.add(collapse);
        }
        pane.putClientProperty("JTabbedPane.trailingComponent",controls);
        pane.putClientProperty("JTabbedPane.tabCloseCallback",(java.util.function.IntConsumer) index->{
            if(index>=0&&index<pane.getTabCount()){
                var component=pane.getComponentAt(index);
                if(component==explorerTab)collapse(side);else remove(component);
            }
        });
        popup(pane);
    }

    private JTabbedPane toolPane(Position side,int slot){
        if(side==Position.BOTTOM||slot<=0)return group(side);
        var key=new StackSlot(side,slot);
        return stacked.computeIfAbsent(key,k->{
            var pane=group((side==Position.LEFT?"left":"right")+"StackGroup"+slot);
            pane.getAccessibleContext().setAccessibleName((side==Position.LEFT?"Left":"Right")+" tool group "+slot);
            configureSideGroup(pane,side,false);editor.config.theme.paintToolPanel(pane);
            return pane;
        });
    }

    private JTabbedPane containingPane(Component tool){
        if(left.indexOfComponent(tool)>=0)return left;
        if(right.indexOfComponent(tool)>=0)return right;
        if(bottom.indexOfComponent(tool)>=0&&tools.containsKey(tool))return bottom;
        for(var pane:stacked.values())if(pane.indexOfComponent(tool)>=0)return pane;
        return null;
    }

    int stackGroup(Component tool){
        var pane=containingPane(tool);
        return stacked.entrySet().stream().filter(entry->entry.getValue()==pane)
                .mapToInt(entry->entry.getKey().index()).findFirst().orElse(0);
    }

    private boolean detachFromPane(Component component){
        var pane=containingPane(component);
        if(pane==null)return false;
        pane.remove(component);
        if(pane.getTabCount()==0)stacked.entrySet().removeIf(e->e.getValue()==pane);
        return pane!=left&&pane!=right&&pane!=bottom;
    }
    private static JTabbedPane group(String name) {
        var pane=new JTabbedPane(JTabbedPane.TOP,JTabbedPane.SCROLL_TAB_LAYOUT);
        pane.setName(name);
        pane.setMinimumSize(new Dimension(px(90), px(60)));
        pane.putClientProperty("JTabbedPane.showTabSeparators",false);
        return pane;
    }

    private void read() {
        if(!Files.isRegularFile(preferences))return;
        try{
            var yaml=Yaml.read(preferences);
            if(yaml.data().get("__frame_left_width") instanceof Integer width){leftWidth=px(Math.clamp(width,90,2000));leftWidthStored=true;}
            if(yaml.data().get("__frame_right_width") instanceof Integer width){rightWidth=px(Math.clamp(width,90,2000));rightWidthStored=true;}
            for(var entry:yaml.data().entrySet()) {
                if(entry.getKey().startsWith("__frame_stack_slot_")){
                    if(entry.getValue() instanceof Number n&&n.intValue()>0&&n.intValue()<=1000)
                        stackSlots.put(entry.getKey().substring("__frame_stack_slot_".length()),n.intValue());
                    continue;
                }
                if(entry.getKey().startsWith("__frame_stack_height_")){
                    String key=entry.getKey().substring("__frame_stack_height_".length());
                    int separator=key.lastIndexOf('_');
                    try{if(separator>0&&entry.getValue() instanceof Number n){
                        var side=Position.valueOf(key.substring(0,separator));
                        int slot=Integer.parseInt(key.substring(separator+1));
                        if(side!=Position.BOTTOM&&slot>0&&slot<=1000)stackHeights.put(new StackSlot(side,slot),Math.clamp(n.intValue(),15,85));
                    }}catch(IllegalArgumentException ignored){}
                    continue;
                }
                if(entry.getKey().startsWith("__frame_float_")&&Boolean.TRUE.equals(entry.getValue())){floatingPreferences.add(entry.getKey().substring(14));continue;}
                if(entry.getValue() instanceof String value) {
                    try { positions.put(entry.getKey(),Position.valueOf(value)); } catch(IllegalArgumentException ignored){}
                }
            }
        } catch(IOException|RuntimeException error) {
            java.util.logging.Logger.getLogger(DockManager.class.getName()).warning("Cannot read tool dock preferences: "+error.getMessage());
        }
    }

    private void save() {
        try{
            Files.createDirectories(preferences.getParent());
            var data=new LinkedHashMap<String,Object>();
            positions.forEach((title,position)->data.put(title,position.name()));
            floatingPreferences.forEach(title->data.put("__frame_float_"+title,true));
            stackSlots.forEach((title,slot)->data.put("__frame_stack_slot_"+title,slot));
            stackHeights.forEach((slot,height)->data.put("__frame_stack_height_"+slot.side().name()+"_"+slot.index(),height));
            data.put("__frame_left_width",ch.framedev.config.InterfaceScale.unscale(leftWidth));data.put("__frame_right_width",ch.framedev.config.InterfaceScale.unscale(rightWidth));
            Sessions.write(preferences,new Yaml(data).dump());
        }catch(IOException error){editor.error(error);}
    }

    Position preference(String title){return positions.getOrDefault(title,Position.BOTTOM);}
    boolean hasPreference(String title){return positions.containsKey(title);}
    void pin(String title,Position position){positions.put(title,position);stackSlots.remove(title);save();}
    void pinStack(String title,Position side,int slot){if(side!=Position.BOTTOM&&slot>0&&slot<=1000){positions.put(title,side);stackSlots.remove(title);stackSlots.put(title,slot);save();}}
    void clearPreference(String title){positions.remove(title);floatingPreferences.remove(title);stackSlots.remove(title);save();}
    void onHide(Component component,Runnable callback){onHide.put(component,callback);}
    Position position(Component tool) {
        var pane=containingPane(tool);
        if(pane==left)return Position.LEFT;
        if(pane==right)return Position.RIGHT;
        if(pane==bottom)return Position.BOTTOM;
        return stacked.entrySet().stream().filter(e->e.getValue()==pane).map(e->e.getKey().side()).findFirst().orElse(null);
    }
    boolean hasTools(){return !tools.isEmpty();}
    boolean contains(Component tool){return tools.containsKey(tool);}
    JTabbedPane group(Position position){return switch(position){case LEFT->left;case RIGHT->right;case BOTTOM->bottom;};}

    void show(String title,Component component,Position defaultPosition) {
        positions.putIfAbsent(title,defaultPosition);
        show(title,component);
    }

    void show(String title,Component component) {
        if(!tools.containsKey(component)) {
            tools.put(component,title);
            editor.config.theme.paintToolPanel(component);
            add(component,title,preference(title));
            if(floatingPreferences.contains(title))undock(component);
        } else {
            if(floating.containsKey(component)){floating.get(component).setVisible(true);floating.get(component).toFront();return;}
            Position current=position(component);
            if(current==null){add(component,title,preference(title));return;}
            var pane=containingPane(component);
            editor.config.theme.refreshScrollbars(component);
            pane.setSelectedComponent(component);
            if(pane==bottom)editor.showTerminal(true); else reveal(current);
        }
    }

    private void add(Component component,String title,Position position) {
        int slot=position==Position.BOTTOM?0:stackSlots.getOrDefault(title,0);
        var pane=toolPane(position,slot);
        editor.config.theme.refreshScrollbars(component);
        String label=title;
        int identity=title.lastIndexOf(" [");
        if(identity>0&&title.endsWith("]")&&title.substring(identity+2,title.length()-1).matches("[A-Za-z0-9_.-]+"))label=title.substring(0,identity);
        if(slot>0){
            // The insertion order of persisted stack assignments is also the
            // tab order; reopening tools in a different order restores it.
            var ordered=new ArrayList<>(stackSlots.keySet());
            int rank=ordered.indexOf(title),index=0;
            while(index<pane.getTabCount()&&ordered.indexOf(tools.get(pane.getComponentAt(index)))<=rank)index++;
            pane.insertTab(label,null,component,null,index);
        }else pane.addTab(label,component);
        if(!label.equals(title))pane.setToolTipTextAt(pane.indexOfComponent(component),title);
        pane.setSelectedComponent(component);
        if(position==Position.BOTTOM)editor.showTerminal(true); else reveal(position);
        rebuildSideLayout();
    }

    /** The exact component survives every relocation, including its selected rows, editor and running tasks. */
    void move(Component component,Position position){moveToGroup(component,position,0);}

    void moveToGroup(Component component,Position position,int slot){
        String title=tools.get(component);
        if(title==null||slot<0||slot>1000||position==Position.BOTTOM&&slot!=0)return;
        Position previous=position(component);
        if(previous==position&&stackGroup(component)==slot)return;
        positions.put(title,position);
        stackSlots.remove(title);if(slot>0)stackSlots.put(title,slot);
        floatingPreferences.remove(title);
        var window=floating.remove(component);
        if(window!=null){window.getContentPane().remove(component);window.dispose();}
        else if(previous!=null)detachFromPane(component);
        add(component,title,position);
        if(previous==Position.BOTTOM&&bottom.getTabCount()==0)editor.showTerminal(false);
        rebuildSideLayout();save();
    }

    int nextStackGroup(Position side){
        int max=positions.entrySet().stream().filter(e->e.getValue()==side)
                .mapToInt(e->stackSlots.getOrDefault(e.getKey(),0)).max().orElse(0);
        if(max<1000)return max+1;
        for(int i=1;i<1000;i++){
            final int candidate=i;
            if(positions.entrySet().stream().noneMatch(e->e.getValue()==side&&stackSlots.getOrDefault(e.getKey(),0)==candidate))return i;
        }
        return -1;
    }
    void removeTitle(String title) {
        for(var component:List.copyOf(tools.keySet()))
            if(title.equals(tools.get(component)))remove(component);
    }

    void forget(Component component){
        tools.remove(component);
        var callback=onHide.remove(component);if(callback!=null)callback.run();
    }

    private void remove(Component component) {
        Position current=position(component);
        var window=floating.remove(component);
        if(current==null&&window==null)return;
        if(window!=null){window.getContentPane().remove(component);window.dispose();}
        else detachFromPane(component);
        forget(component);
        if(current==Position.BOTTOM&&bottom.getTabCount()==0)editor.showTerminal(false);
        rebuildSideLayout();
    }

    void clearSides() {
        for(var component:List.copyOf(floating.keySet()))remove(component);
        cancelDrag();
        if(resizeSave.isRunning()){resizeSave.stop();save();}
        for(var pane:sidePanes()) {
            for(int i=pane.getTabCount()-1;i>=0;i--) {
                Component component=pane.getComponentAt(i);
                if(component!=explorerTab){forget(component);pane.removeTabAt(i);}
            }
        }
        stacked.clear();rebuildSideLayout();
    }

    private List<JTabbedPane> sidePanes(){
        var result=new ArrayList<JTabbedPane>(List.of(left,right));result.addAll(stacked.values());return result;
    }

    void apply(Theme theme) {
        for(var component:floating.keySet())theme.paintToolPanel(component);
        for(var pane:sidePanes()) {
            Theme.refreshToolTree(pane);
            for(int i=0;i<pane.getTabCount();i++)theme.paintToolPanel(pane.getComponentAt(i));
        }
    }

    private void rememberWidths() {
        if(leftSplit!=null&&leftSplit.getWidth()>100&&leftSplit.getDividerLocation()>=90)leftWidth=Math.clamp(leftSplit.getDividerLocation(),90,2000);
        if(rightSplit!=null&&rightSplit.getWidth()>100){int width=rightSplit.getWidth()-rightSplit.getDividerLocation()-rightSplit.getDividerSize();if(width>=90)rightWidth=Math.clamp(width,90,2000);}
    }

    private boolean hasStack(Position side){return stacked.keySet().stream().anyMatch(slot->slot.side()==side);}

    private boolean sideVisible(Position position) {
        return switch(position){
            case LEFT->!leftCollapsed&&(left.getTabCount()>0||hasStack(Position.LEFT));
            case RIGHT->!rightCollapsed&&(right.getTabCount()>0||hasStack(Position.RIGHT));
            case BOTTOM->bottom.isShowing();
        };
    }

    void collapse(Position position) {
        rememberWidths();
        if(position==Position.LEFT)leftCollapsed=true;
        else if(position==Position.RIGHT)rightCollapsed=true;
        else {editor.showTerminal(false);return;}
        rebuildIfNeeded();
    }

    private void reveal(Position position) {
        if(position==Position.LEFT)leftCollapsed=false;
        else if(position==Position.RIGHT)rightCollapsed=false;
        else {editor.showTerminal(true);return;}
        rebuildIfNeeded();
    }

    boolean explorerCovered(){
        return explorerTab!=null && (!sideVisible(explorerSide)||group(explorerSide).getSelectedComponent()!=explorerTab);
    }

    void revealExplorer(){
        selectExplorerOnLayout=true;
        if(explorerTab!=null)group(explorerSide).setSelectedComponent(explorerTab);
        reveal(explorerSide);
    }

    void collapseExplorerSide(){collapse(explorerSide);}

    /** Explorer is the first tab in its primary side group; stacked groups remain independent. */
    JComponent layout(JComponent content,JComponent sidebar,Position preferredExplorerSide,int explorerWidth){
        rememberWidths();
        var old=explorerTab;
        boolean wasSelected=old!=null&&group(explorerSide).getSelectedComponent()==old;
        if(old!=null)group(explorerSide).remove(old);
        explorerSide=preferredExplorerSide;
        explorerTab=sidebar;
        if(configuredExplorerWidth<0) {
            if(explorerSide==Position.LEFT&&!leftWidthStored)leftWidth=explorerWidth;
            if(explorerSide==Position.RIGHT&&!rightWidthStored)rightWidth=explorerWidth;
        } else if(configuredExplorerWidth!=explorerWidth) {
            if(explorerSide==Position.LEFT)leftWidth=explorerWidth;else rightWidth=explorerWidth;
        }
        configuredExplorerWidth=explorerWidth;
        if(sidebar!=null){
            var pane=group(explorerSide);
            var previousSelection=pane.getSelectedComponent();
            pane.insertTab("Explorer",new Glyph("explorer",15),sidebar,"Project Explorer",0);
            if(selectExplorerOnLayout||wasSelected||previousSelection==null)pane.setSelectedComponent(sidebar);
            else pane.setSelectedComponent(previousSelection);
        }
        if(selectExplorerOnLayout){
            if(explorerSide==Position.LEFT)leftCollapsed=false;else rightCollapsed=false;
            selectExplorerOnLayout=false;
        }
        return compose(content);
    }

    private JComponent compose(JComponent content) {
        base=content;
        JComponent result=content;
        laidOutLeft=sideVisible(Position.LEFT);laidOutRight=sideVisible(Position.RIGHT);
        laidOutSlots=Set.copyOf(stacked.keySet());laidOutPrimaryLeft=left.getTabCount()>0;laidOutPrimaryRight=right.getTabCount()>0;
        leftSplit=null;rightSplit=null;
        if(!laidOutLeft&&!laidOutRight)return result;
        // Preserve a usable editing area even at the minimum window width; side tab strips can scroll.
        base.setMinimumSize(new Dimension(px(210), px(60)));
        int available=Math.max(490,editor.workspace.getWidth()>0?editor.workspace.getWidth():editor.getWidth());
        int count=(laidOutLeft?1:0)+(laidOutRight?1:0);
        int limit=Math.max(90,(available-250-count*5)/count);
        int lw=Math.min(leftWidth,limit),rw=Math.min(rightWidth,limit);
        if(laidOutRight) {
            rightSplit=split(result,sideComponent(Position.RIGHT),1);
            rightSplit.setDividerLocation(Math.max(100,available-(laidOutLeft?lw+5:0)-rw-5));
            result=rightSplit;
        }
        if(laidOutLeft) {
            leftSplit=split(sideComponent(Position.LEFT),result,0);
            leftSplit.setDividerLocation(lw);
            result=leftSplit;
        }
        var ls=leftSplit;var rs=rightSplit;
        SwingUtilities.invokeLater(()->{
            if(leftSplit==ls&&ls!=null){
                ls.setDividerLocation(Math.max(90,Math.min(lw,ls.getWidth()-220)));
                ls.addPropertyChangeListener(JSplitPane.DIVIDER_LOCATION_PROPERTY,event->{
                    if(leftSplit==ls&&ls.isShowing()&&ls.getDividerLocation()>=90){
                        leftWidth=Math.clamp(ls.getDividerLocation(),90,2000);resizeSave.restart();
                    }
                });
            }
            if(rightSplit==rs&&rs!=null){
                rs.setDividerLocation(Math.max(100,rs.getWidth()-rw-rs.getDividerSize()));
                rs.addPropertyChangeListener(JSplitPane.DIVIDER_LOCATION_PROPERTY,event->{
                    int width=rs.getWidth()-rs.getDividerLocation()-rs.getDividerSize();
                    if(rightSplit==rs&&rs.isShowing()&&width>=90){
                        rightWidth=Math.clamp(width,90,2000);resizeSave.restart();
                    }
                });
            }
        });
        return result;
    }

    private JComponent sideComponent(Position side){
        var groups=stacked.entrySet().stream().filter(e->e.getKey().side()==side)
                .sorted(Comparator.comparingInt(e->e.getKey().index())).toList();
        var primary=group(side);
        JComponent result=primary.getTabCount()>0?primary:null;
        for(var entry:groups){
            if(result==null){result=entry.getValue();continue;}
            var slot=entry.getKey();
            var vertical=new JSplitPane(JSplitPane.VERTICAL_SPLIT,result,entry.getValue());
            vertical.setName(side.name().toLowerCase(Locale.ROOT)+"StackDivider"+slot.index());
            vertical.setBorder(null);vertical.setContinuousLayout(true);vertical.setDividerSize(px(5));
            int height=stackHeights.getOrDefault(slot,45);
            vertical.setResizeWeight(1-height/100.0);
            vertical.setDividerLocation(1-height/100.0);
            SwingUtilities.invokeLater(()->{
                if(!SwingUtilities.isDescendingFrom(vertical,editor.workspace))return;
                vertical.setDividerLocation(1-height/100.0);
                vertical.addPropertyChangeListener(JSplitPane.DIVIDER_LOCATION_PROPERTY,event->{
                    int total=vertical.getHeight()-vertical.getDividerSize();
                    if(total>px(100)&&vertical.isDisplayable()&&SwingUtilities.isDescendingFrom(vertical,editor.workspace)){
                        stackHeights.put(slot,Math.clamp(100-(100*vertical.getDividerLocation()/total),15,85));
                        resizeSave.restart();
                    }
                });
            });
            result=vertical;
        }
        result.setMinimumSize(new Dimension(px(90),px(60)));
        return result;
    }

    private void rebuildSideLayout(){
        if(base==null)return;
        boolean primaryChanged=hasStack(Position.LEFT)&&laidOutPrimaryLeft!=(left.getTabCount()>0)
                ||hasStack(Position.RIGHT)&&laidOutPrimaryRight!=(right.getTabCount()>0);
        if(laidOutSlots.equals(stacked.keySet())&&!primaryChanged){rebuildIfNeeded();return;}
        rememberWidths();editor.workspace.setTopComponent(compose(base));
        editor.workspace.revalidate();editor.workspace.repaint();
    }
    private static JSplitPane split(Component first,Component second,double weight) {
        var split=new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, first,second);
        split.setResizeWeight(weight);
        split.setBorder(null);
        split.setContinuousLayout(true);
        split.setDividerSize(px(5));
        return split;
    }

    private void rebuildIfNeeded() {
        if(base==null)return;
        if(laidOutLeft!=sideVisible(Position.LEFT)||laidOutRight!=sideVisible(Position.RIGHT)) {
            rememberWidths();
            editor.workspace.setTopComponent(compose(base));
            editor.workspace.revalidate();
            editor.workspace.repaint();
        }
    }

    JButton selector(JTabbedPane pane) {
        var button=new JButton("Dock");
        button.getAccessibleContext().setAccessibleName("Move or stack selected tool");
        button.setToolTipText("Move selected tool or stack it in another group");
        button.putClientProperty("JButton.buttonType","toolBarButton");
        Runnable update=()->button.setEnabled(tools.containsKey(pane.getSelectedComponent()));
        pane.addChangeListener(e->update.run());
        button.addActionListener(e->{
            var selected=pane.getSelectedComponent();
            if(tools.containsKey(selected))menu(selected).show(button,0,button.getHeight());
        });
        update.run();
        return button;
    }

    void undock(Component component){
        if(!tools.containsKey(component)||floating.containsKey(component))return;
        Position previous=position(component);if(previous==null)return;
        String title=tools.get(component);
        int previousSlot=stackGroup(component);detachFromPane(component);
        if(previous==Position.BOTTOM&&bottom.getTabCount()==0)editor.showTerminal(false);
        var window=new JDialog(editor,title,false);
        window.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        var controls=new JPanel(new FlowLayout(FlowLayout.RIGHT));
        var dock=new JButton("Dock");dock.addActionListener(event->menu(component).show(dock,0,dock.getHeight()));controls.add(dock);
        window.getContentPane().add(controls,BorderLayout.NORTH);
        window.getContentPane().add(component,BorderLayout.CENTER);
        window.addWindowListener(new java.awt.event.WindowAdapter(){@Override public void windowClosing(java.awt.event.WindowEvent event){moveToGroup(component,previous,previousSlot);}});
        floating.put(component,window);
        floatingPreferences.add(title);save();
        window.setSize(600,420);window.setLocationRelativeTo(editor);window.setVisible(true);
        rebuildSideLayout();
    }
    JPopupMenu menu(Component component) {
        var menu=new JPopupMenu();
        for(var where:Position.values()){
            var item=new JMenuItem(switch(where){case LEFT->"Dock left";case RIGHT->"Dock right";case BOTTOM->"Dock bottom";});
            item.setEnabled(position(component)!=where||stackGroup(component)!=0);
            item.addActionListener(e->move(component,where));
            menu.add(item);
        }
        menu.addSeparator();
        for(var side:List.of(Position.LEFT,Position.RIGHT)){
            var stackMenu=new JMenu(side==Position.LEFT?"Stack left":"Stack right");
            int next=nextStackGroup(side);
            var newGroup=new JMenuItem("New stacked group");
            newGroup.setEnabled(next>0);
            newGroup.addActionListener(event->moveToGroup(component,side,next));
            stackMenu.add(newGroup);
            for(var slot:stacked.keySet().stream().filter(s->s.side()==side).sorted(Comparator.comparingInt(StackSlot::index)).toList()){
                var existing=new JMenuItem("Group "+slot.index()+" (tabs)");
                existing.setEnabled(position(component)!=side||stackGroup(component)!=slot.index());
                existing.addActionListener(event->moveToGroup(component,side,slot.index()));
                stackMenu.add(existing);
            }
            menu.add(stackMenu);
        }        var detach=new JMenuItem("Undock into window");detach.setEnabled(!floating.containsKey(component));detach.addActionListener(event->undock(component));menu.add(detach);
        menu.addSeparator();
        var hide=new JMenuItem("Hide tool");
        hide.addActionListener(e->remove(component));
        menu.add(hide);
        return menu;
    }

    private static Rectangle zone(Position position,Dimension size) {
        int width=Math.max(0,size.width),height=Math.max(0,size.height);
        int side=Math.min(width/3,Math.max(60,Math.min(170,width/5)));
        int foot=Math.min(height/3,Math.max(50,Math.min(140,height/5)));
        return switch(position) {
            case LEFT->new Rectangle(0,0,side,Math.max(0,height-foot));
            case RIGHT->new Rectangle(Math.max(0,width-side),0,side,Math.max(0,height-foot));
            case BOTTOM->new Rectangle(0,Math.max(0,height-foot),width,foot);
        };
    }

    static Position dropPosition(Point workspacePoint,Dimension workspaceSize) {
        if(workspacePoint==null||workspaceSize.width<=0||workspaceSize.height<=0)return null;
        for(var position:Position.values())if(zone(position,workspaceSize).contains(workspacePoint))return position;
        return null;
    }

    /** Non-interactive overlay in the same window: input continues to be delivered to source tab. */
    // Runtime-only Swing component; Frame persists data, not the live component graph.
    @SuppressWarnings("serial")
    private final class DropOverlay extends JComponent {
        private Position hovered;
        DropOverlay(){setName("toolDockDropOverlay");setOpaque(false);setFocusable(false);}
        @Override public boolean contains(int x,int y){return false;}
        @Override protected void paintComponent(Graphics g){
            Graphics2D canvas=(Graphics2D)g.create();
            try{
                canvas.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
                var accent=editor.config.theme.color("accent");
                var foreground=editor.config.theme.color("foreground");
                for(var position:Position.values()){
                    Rectangle bounds=zone(position,getSize());
                    if(bounds.width<10||bounds.height<10)continue;
                    boolean selected=hovered==position;
                    canvas.setColor(new Color(accent.getRed(),accent.getGreen(),accent.getBlue(),selected?105:35));
                    canvas.fillRoundRect(bounds.x+4,bounds.y+4,bounds.width-8,bounds.height-8,10,10);
                    canvas.setColor(new Color(accent.getRed(),accent.getGreen(),accent.getBlue(),selected?255:170));
                    canvas.setStroke(new BasicStroke(selected?3f:1.5f));
                    canvas.drawRoundRect(bounds.x+4,bounds.y+4,bounds.width-9,bounds.height-9,10,10);
                    String label=switch(position){case LEFT->"Dock left";case RIGHT->"Dock right";case BOTTOM->"Dock bottom";};
                    canvas.setColor(foreground);
                    canvas.setFont(getFont()==null?new Font(Font.SANS_SERIF,Font.BOLD,px(12)):getFont().deriveFont(Font.BOLD,px(12f)));
                    FontMetrics fm=canvas.getFontMetrics();
                    canvas.drawString(label,bounds.x+Math.max(8,(bounds.width-fm.stringWidth(label))/2),bounds.y+bounds.height/2+fm.getAscent()/2);
                }
            }finally{canvas.dispose();}
        }
    }

    private void updateOverlay(JTabbedPane source,Point point) {
        var layer=editor.getLayeredPane();
        var top=SwingUtilities.convertPoint(editor.workspace,0,0,layer);
        overlay.setBounds(top.x,top.y,editor.workspace.getWidth(),editor.workspace.getHeight());
        overlay.hovered=dropPosition(SwingUtilities.convertPoint(source,point,editor.workspace),editor.workspace.getSize());
        if(overlay.getParent()!=layer)layer.add(overlay,JLayeredPane.DRAG_LAYER);
        overlay.setVisible(true);overlay.repaint();
    }

    private void cancelDrag(){
        dragging=null;pressed=null;dragStarted=false;
        var parent=overlay.getParent();
        if(parent!=null){parent.remove(overlay);parent.repaint();}
    }

    private void popup(JTabbedPane pane) {
        var mouse=new MouseAdapter(){
            @Override public void mousePressed(MouseEvent e){
                cancelDrag();
                if(showMenu(e)||!SwingUtilities.isLeftMouseButton(e))return;
                int i=pane.indexAtLocation(e.getX(),e.getY());
                if(i>=0&&tools.containsKey(pane.getComponentAt(i))){
                    dragging=pane.getComponentAt(i);
                    pressed=e.getPoint();
                }
            }
            @Override public void mouseDragged(MouseEvent e){
                if(dragging==null||pressed==null)return;
                if(!dragStarted&&pressed.distance(e.getPoint())<7)return;
                dragStarted=true;
                updateOverlay(pane,e.getPoint());
            }
            @Override public void mouseReleased(MouseEvent e){
                if(showMenu(e)){cancelDrag();return;}
                var component=dragging;
                Position target=dragStarted?dropPosition(SwingUtilities.convertPoint(pane,e.getPoint(),editor.workspace),editor.workspace.getSize()):null;
                cancelDrag();
                if(component!=null&&target!=null&&tools.containsKey(component))move(component,target);
            }
            private boolean showMenu(MouseEvent event){
                if(!event.isPopupTrigger())return false;
                int i=pane.indexAtLocation(event.getX(),event.getY());
                if(i<0)return false;
                Component component=pane.getComponentAt(i);
                if(!tools.containsKey(component))return false;
                menu(component).show(pane,event.getX(),event.getY());
                return true;
            }
        };
        pane.addMouseListener(mouse);
        pane.addMouseMotionListener(mouse);
    }
}