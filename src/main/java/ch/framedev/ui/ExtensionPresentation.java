package ch.framedev.ui;

import ch.framedev.editor.DocumentTab;
import ch.framedev.extensions.ExtensionContext.*;
import javax.swing.*;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.DefaultTreeModel;
import javax.swing.tree.DefaultTreeCellRenderer;
import javax.swing.text.DefaultHighlighter;
import javax.swing.text.BadLocationException;
import java.awt.Color;
import java.awt.event.*;
import java.util.*;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Consumer;

/** Host-owned, typed presentation resources. No filesystem tree, Swing editor or LSP internals escape. */
final class ExtensionPresentation {
    private static final int MAX_NODES=256,MAX_DEPTH=8,MAX_MARKERS=128,MAX_DOCUMENTS=16,MAX_ITEMS=8;
    private final Editor editor;
    private final Map<String,List<Owner>> owners=new LinkedHashMap<>();
    private final JButton status=new JButton("Extension status");
    ExtensionPresentation(Editor editor){
        this.editor=editor;
        status.setName("extensionStatusItems");status.setVisible(false);
        status.putClientProperty("JButton.buttonType","toolBarButton");
        status.getAccessibleContext().setAccessibleName("Extension status items");
        status.addActionListener(event->showStatus());
    }
    JComponent statusComponent(){return status;}
    void install(String jar,List<Owner> staged){owners.put(jar,List.copyOf(staged));refreshStatus();}
    void remove(String jar){var old=owners.remove(jar);if(old!=null)old.forEach(Owner::clear);refreshStatus();}
    void scopeChanged(){owners.values().forEach(list->list.forEach(Owner::clear));refreshStatus();}
    void documentInvalidated(DocumentTab tab){owners.values().forEach(list->list.forEach(owner->owner.invalidate(tab)));}
    private void refreshStatus(){
        int count=owners.values().stream().flatMap(List::stream).mapToInt(owner->owner.statuses.values().stream().mapToInt(item->item.text.isEmpty()?0:1).sum()).sum();
        status.setVisible(count>0);status.setText("Ext status ("+count+")");
        status.setToolTipText("View "+count+" published extension status items");status.revalidate();status.repaint();
    }
    private void showStatus(){
        var popup=new JPopupMenu();
        for(var list:owners.values())for(var owner:list)for(var item:owner.statuses.values()){
            if(item.text.isEmpty())continue;
            var entry=new JMenuItem();entry.putClientProperty("html.disable",true);
            entry.setText(owner.name+": "+item.title+" - "+item.text);
            entry.setEnabled(item.command!=null&&owner.commandAvailable.apply(item.command));
            entry.addActionListener(e->{if(owner.live.getAsBoolean()&&item.command!=null&&!item.text.isEmpty())owner.invoke.accept(item.command);});
            popup.add(entry);
        }
        if(popup.getComponentCount()>0)popup.show(status,0,-popup.getPreferredSize().height);
    }
    private static boolean text(String value,int limit,boolean empty){
        return value!=null&&value.length()<=limit&&(empty||!value.isBlank())&&!value.chars().anyMatch(Character::isISOControl);
    }
    private static boolean key(String value){
        return value!=null&&value.matches("[a-zA-Z0-9_-][a-zA-Z0-9_.-]{0,79}")&&!value.contains("..");
    }
    private static void resource(String id,String title,Map<String,?> map){
        if(!key(id)||!text(title,100,false)||map.size()>=MAX_ITEMS||map.containsKey(id))
            throw new IllegalArgumentException("Invalid, duplicate or excessive extension presentation resource");
    }
    private static final class StatusItem {
        final String title,command;String text="";
        StatusItem(String title,String command){this.title=title;this.command=command;}
    }
    final class Owner {
        private final String name,identity;
        private final BooleanSupplier live;
        private final Consumer<String> invoke;
        private final Function<String,Boolean> commandAvailable;
        private final Map<String,TreeView> trees=new LinkedHashMap<>();
        private final Map<String,StatusItem> statuses=new LinkedHashMap<>();
        private final Map<String,MarkerView> markers=new LinkedHashMap<>();
        Owner(String name,String identity,BooleanSupplier live,Consumer<String> invoke,Function<String,Boolean> commandAvailable){
            this.name=name;this.identity=identity;this.live=live;this.invoke=invoke;this.commandAvailable=commandAvailable;
        }
        void registerTree(String id,String title){resource(id,title,trees);trees.put(id,new TreeView(id,title));}
        void registerStatus(String id,String title,String command){
            resource(id,title,statuses);if(command!=null&&!key(command))throw new IllegalArgumentException("Invalid status command");
            statuses.put(id,new StatusItem(title,command));
        }
        void registerMarkers(String id,String title){resource(id,title,markers);markers.put(id,new MarkerView(id,title));}
        void showTree(String id){required(trees,id).show();}
        void showMarkers(String id){required(markers,id).show();}
        boolean publishTree(String id,List<TreeNode> values){
            var view=required(trees,id);
            if(values==null)return false;
            var root=new DefaultMutableTreeNode(view.title);
            var ids=new HashSet<String>();for(var node:values)if(!append(root,node,ids,1))return false;
            view.tree.setModel(new DefaultTreeModel(root));
            if(view.tree.getRowCount()>0)view.tree.setSelectionRow(0);
            return true;
        }
        private boolean append(DefaultMutableTreeNode parent,TreeNode node,Set<String> ids,int depth){
            if(node==null||depth>MAX_DEPTH||ids.size()>=MAX_NODES||!key(node.id())||!ids.add(node.id())||!text(node.label(),160,false)
                    ||node.commandId()!=null&&!key(node.commandId()))return false;
            var item=new DefaultMutableTreeNode(node);parent.add(item);
            for(var child:node.children())if(!append(item,child,ids,depth+1))return false;
            return true;
        }
        boolean publishStatus(String id,String value){
            var item=required(statuses,id);
            if(!text(value,120,true))return false;
            item.text=value.strip();refreshStatus();return true;
        }
        boolean publishMarkers(String id,DocumentTab tab,List<EditorMarker> values){
            var view=required(markers,id);
            return view.publish(tab,values);
        }
        private <T>T required(Map<String,T> map,String id){
            T item=map.get(id);if(item==null)throw new IllegalArgumentException("Unknown presentation resource: "+id);
            return item;
        }
        void invalidate(DocumentTab tab){markers.values().forEach(view->view.remove(tab));}
        void clear(){
            trees.values().forEach(TreeView::clear);
            statuses.values().forEach(item->item.text="");
            markers.values().forEach(MarkerView::clear);
        }
        private String caption(String kind,String title,String id){return name+": "+kind+" "+title+" ["+identity+"."+id+"]";}
        private void showPanel(String title,JComponent component,boolean left){
            if(left&&!editor.terminals.docks.hasPreference(title))editor.terminals.docks.pin(title,DockManager.Position.LEFT);
            editor.terminals.panel(title,component);
        }
        private final class TreeView{
            final String title,caption;final JTree tree;final JScrollPane scroll;
            TreeView(String id,String title){
                this.title=title;caption=caption("Tree",title,id);
                tree=new JTree(new DefaultMutableTreeNode(title));tree.setRootVisible(false);
                tree.setName("extensionTree."+identity+"."+id);
                tree.getAccessibleContext().setAccessibleName(name+" "+title);
                tree.setCellRenderer(new DefaultTreeCellRenderer(){
                    @Override public java.awt.Component getTreeCellRendererComponent(JTree t,Object value,boolean selected,boolean expanded,boolean leaf,int row,boolean focus){
                        super.getTreeCellRendererComponent(t,value,selected,expanded,leaf,row,focus);
                        putClientProperty("html.disable",true);
                        if(value instanceof DefaultMutableTreeNode n&&n.getUserObject() instanceof TreeNode node)setText(node.label());
                        return this;
                    }
                });
                tree.getInputMap().put(KeyStroke.getKeyStroke("ENTER"),"activateExtensionNode");
                tree.getActionMap().put("activateExtensionNode",new AbstractAction(){public void actionPerformed(ActionEvent e){activate();}});
                tree.addMouseListener(new MouseAdapter(){public void mouseClicked(MouseEvent e){
                    if(e.getClickCount()==2&&tree.getPathForLocation(e.getX(),e.getY())!=null)activate();
                }});
                scroll=new JScrollPane(tree);
            }
            void activate(){
                if(!live.getAsBoolean())return;
                Object selected=tree.getLastSelectedPathComponent();
                if(selected instanceof DefaultMutableTreeNode n&&n.getUserObject() instanceof TreeNode node&&node.commandId()!=null)
                    invoke.accept(node.commandId());
            }
            void show(){showPanel(caption,scroll,true);}
            void clear(){tree.setModel(new DefaultTreeModel(new DefaultMutableTreeNode(title)));editor.terminals.removeTool(caption);}
        }
        private record Marked(DocumentTab tab,int revision,List<EditorMarker> markers,javax.swing.text.Highlighter highlighter,List<Object> tags){}
        private record Row(DocumentTab tab,int revision,EditorMarker marker){
            public String toString(){return tab.title()+" @ "+(marker.start()+1)+" ["+marker.severity()+"] "+marker.message();}
        }
        private final class MarkerView{
            final String caption;final JList<Row> list=new JList<>();final JScrollPane scroll=new JScrollPane(list);
            final Map<DocumentTab,Marked> docs=new LinkedHashMap<>();
            MarkerView(String id,String title){
                caption=caption("Diagnostics",title,id);list.setName("extensionDiagnostics."+identity+"."+id);
                list.getAccessibleContext().setAccessibleName(name+" "+title+" diagnostics");
                list.setCellRenderer(new DefaultListCellRenderer(){
                    @Override public java.awt.Component getListCellRendererComponent(JList<?> items,Object value,int index,boolean selected,boolean focus){
                        super.getListCellRendererComponent(items,value,index,selected,focus);putClientProperty("html.disable",true);return this;
                    }
                });
                list.getInputMap().put(KeyStroke.getKeyStroke("ENTER"),"gotoExtensionDiagnostic");
                list.getActionMap().put("gotoExtensionDiagnostic",new AbstractAction(){public void actionPerformed(ActionEvent e){navigate();}});
                list.addMouseListener(new MouseAdapter(){public void mouseClicked(MouseEvent e){
                    if(e.getClickCount()==2){int index=list.locationToIndex(e.getPoint());if(index>=0&&list.getCellBounds(index,index).contains(e.getPoint()))navigate();}
                }});
            }
            boolean publish(DocumentTab tab,List<EditorMarker> values){
                if(values==null||values.size()>MAX_MARKERS||(!docs.containsKey(tab)&&docs.size()>=MAX_DOCUMENTS&&!values.isEmpty()))return false;
                if(values.isEmpty()){remove(tab);return true;}
                List<EditorMarker> copied;
                try{copied=List.copyOf(values);}catch(NullPointerException invalid){return false;}
                int length=tab.area.getDocument().getLength();
                for(var marker:copied)if(marker.start()<0||marker.end()<=marker.start()||marker.end()>length||!text(marker.message(),512,false))return false;
                var tags=new ArrayList<Object>();var highlighter=tab.area.getHighlighter();
                try{
                    for(var marker:copied)tags.add(highlighter.addHighlight(marker.start(),marker.end(),
                            new DefaultHighlighter.DefaultHighlightPainter(color(tab,marker.severity()))));
                }catch(BadLocationException failure){
                    tags.forEach(highlighter::removeHighlight);return false;
                }
                remove(tab);docs.put(tab,new Marked(tab,tab.revision,copied,highlighter,List.copyOf(tags)));refresh();return true;
            }
            private Color color(DocumentTab tab,MarkerSeverity severity){
                Color accent=switch(severity){case ERROR->new Color(0xE1585B);case WARNING->new Color(0xD2A12A);
                    case INFORMATION->new Color(0x5599DA);case HINT->new Color(0x7B9C87);};
                Color bg=tab.area.getBackground();return new Color((bg.getRed()*3+accent.getRed())/4,
                        (bg.getGreen()*3+accent.getGreen())/4,(bg.getBlue()*3+accent.getBlue())/4);
            }
            void remove(DocumentTab tab){
                var old=docs.remove(tab);if(old!=null){old.tags.forEach(old.highlighter::removeHighlight);refresh();}
            }
            private void refresh(){
                var rows=new ArrayList<Row>();for(var doc:docs.values())for(var marker:doc.markers)
                    if(marker.kind()==MarkerKind.DIAGNOSTIC)rows.add(new Row(doc.tab,doc.revision,marker));
                list.setListData(rows.toArray(Row[]::new));
            }
            private void navigate(){
                var row=list.getSelectedValue();if(row==null||!live.getAsBoolean()||!editor.documents.containsValue(row.tab)
                        ||row.tab.revision!=row.revision)return;
                var source=docs.get(row.tab);
                if(source==null||!source.markers.contains(row.marker))return;
                editor.navigation.mark();editor.select(row.tab);row.tab.area.setCaretPosition(row.marker.start());row.tab.area.requestFocusInWindow();
            }
            void show(){showPanel(caption,scroll,false);}
            void clear(){for(var tab:List.copyOf(docs.keySet()))remove(tab);editor.terminals.removeTool(caption);}
        }
    }
}

