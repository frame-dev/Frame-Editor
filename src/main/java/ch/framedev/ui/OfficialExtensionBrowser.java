package ch.framedev.ui;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.*;
import java.nio.file.*;
import java.util.*;
import java.util.List;

/** Official, checksum-verified extension discovery. Nothing is installed or enabled merely by browsing. */
final class OfficialExtensionBrowser {
    static void show(Editor editor,ExtensionHost host,Path directory,Runnable changed){
        show(editor,host,directory,changed,()->OfficialExtensionUpdates.catalog(directory));
    }
    static String rowText(String id,String available,String installed,String state){return id+"  "+(installed==null||installed.equals(available)?available:installed+" -> "+available)+"  |  "+state;}
    @FunctionalInterface interface Catalog { List<OfficialExtensionUpdates.Indexed> load()throws Exception; }
    static void show(Editor editor,ExtensionHost host,Path directory,Runnable changed,Catalog catalog){
        var dialog=new JDialog(editor,"Official Extension Browser",true);
        var model=new DefaultListModel<OfficialExtensionUpdates.Indexed>();
        var list=new JList<>(model);list.setName("officialExtensionList");list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        var search=new JTextField(24);search.setName("officialExtensionSearch");
        var filter=new JComboBox<>(new String[]{"All extensions","Installed","Available","Compatible"});filter.setName("officialExtensionFilter");
        var status=new JLabel("Loading verified release index...");status.setName("officialExtensionStatus");
        var detail=new JTextArea(4,40);detail.setEditable(false);detail.setLineWrap(true);detail.setWrapStyleWord(true);
        var values=new ArrayList<OfficialExtensionUpdates.Indexed>();var installed=new HashMap<String,List<String>>();
        var busy=new boolean[]{false};
        JButton install=new JButton("Install"),enable=new JButton("Enable in profile"),uninstall=new JButton("Uninstall"),reload=new JButton("Refresh");
        Runnable select=()->{
            var selected=list.getSelectedValue();
            var names=selected==null?List.<String>of():installed.getOrDefault(selected.metadata().id(),List.of());
            boolean compatible=selected!=null&&selected.metadata().compatible(ExtensionMetadata.frameVersion(),ExtensionMetadata.API);
            install.setEnabled(!busy[0]&&compatible&&names.isEmpty());
            enable.setEnabled(!busy[0]&&names.size()==1&&!host.extensionStatus(names.getFirst()).equals("Enabled"));
            uninstall.setEnabled(!busy[0]&&names.size()==1);
            reload.setEnabled(!busy[0]);
            detail.setText(selected==null?"Select an extension to see details.":selected.metadata().id()+" "+selected.metadata().version()+" by "+selected.metadata().author()+"\nFrame "+selected.metadata().minFrameVersion()+" to < "+selected.metadata().maxFrameVersion()+", API "+selected.metadata().minApiVersion()+" to < "+selected.metadata().maxApiVersion()+"\n"+(names.isEmpty()?"Not installed":String.join(", ",names.stream().map(name->name+" ("+host.installedExtensionVersion(name)+")").toList()))+"; "+(compatible?"Compatible":"Incompatible with this Frame version"));
        };
        Runnable repaint=()->{
            String query=search.getText().strip().toLowerCase(Locale.ROOT);
            var selected=list.getSelectedValue();model.clear();
            for(var entry:values){
                var meta=entry.metadata();boolean present=!installed.getOrDefault(meta.id(),List.of()).isEmpty();
                if(!(meta.id()+" "+meta.version()+" "+meta.author()).toLowerCase(Locale.ROOT).contains(query))continue;
                if(filter.getSelectedIndex()==1&&!present||filter.getSelectedIndex()==2&&present||filter.getSelectedIndex()==3&&!meta.compatible(ExtensionMetadata.frameVersion(),ExtensionMetadata.API))continue;
                model.addElement(entry);
            }
            if(selected!=null)list.setSelectedValue(selected,true);
            if(list.getSelectedIndex()<0&&model.size()>0)list.setSelectedIndex(0);
            select.run();
        };
        Runnable refreshInstalled=()->{
            installed.clear();
            try{for(var entry:values)installed.put(entry.metadata().id(),host.installedByIdentity(entry.metadata().id()));repaint.run();}
            catch(Exception error){status.setText("Cannot read installed extensions: "+error.getMessage());install.setEnabled(false);enable.setEnabled(false);uninstall.setEnabled(false);}
        };
        list.setCellRenderer(new DefaultListCellRenderer(){
            @Override public Component getListCellRendererComponent(JList<?> owner,Object value,int index,boolean selected,boolean focus){
                var entry=(OfficialExtensionUpdates.Indexed)value;var m=entry.metadata();var names=installed.getOrDefault(m.id(),List.<String>of());
                String state=names.isEmpty()?"Available":names.size()>1?"Multiple installed":host.extensionStatus(names.getFirst());
                if(!m.compatible(ExtensionMetadata.frameVersion(),ExtensionMetadata.API))state+=" | Incompatible";
                return super.getListCellRendererComponent(owner,rowText(m.id(),m.version(),names.isEmpty()?null:host.installedExtensionVersion(names.getFirst()),state),index,selected,focus);
            }
        });
        list.addListSelectionListener(e->select.run());
        search.getDocument().addDocumentListener(new DocumentListener(){public void insertUpdate(DocumentEvent e){repaint.run();}public void removeUpdate(DocumentEvent e){repaint.run();}public void changedUpdate(DocumentEvent e){repaint.run();}});
        filter.addActionListener(e->repaint.run());
        reload.addActionListener(e->{
            busy[0]=true;status.setText("Loading verified release index...");select.run();
            Thread.startVirtualThread(()->{
                List<OfficialExtensionUpdates.Indexed> result=List.of();Exception failure=null;
                try{result=catalog.load();}catch(Exception error){failure=error;}
                var entries=result;var problem=failure;
                SwingUtilities.invokeLater(()->{
                    if(!dialog.isDisplayable())return;
                    busy[0]=false;
                    if(problem!=null){status.setText("Catalog unavailable: "+problem.getMessage());select.run();return;}
                    values.clear();values.addAll(entries);status.setText(values.size()+" official extensions | Profile: "+host.activeProfile());refreshInstalled.run();
                });
            });
        });
        install.addActionListener(e->{
            var entry=list.getSelectedValue();if(entry==null)return;
            if(JOptionPane.showConfirmDialog(dialog,"Install verified official "+entry.metadata().id()+" "+entry.metadata().version()+"? It will be disabled until you explicitly enable it.","Install extension",JOptionPane.YES_NO_OPTION)!=JOptionPane.YES_OPTION)return;
            busy[0]=true;status.setText("Downloading and verifying official JAR...");select.run();
            Thread.startVirtualThread(()->{
                Path staged=null;Exception error=null;try{staged=OfficialExtensionUpdates.stageInstall(directory,entry);}catch(Exception problem){error=problem;}
                var file=staged;var failure=error;
                SwingUtilities.invokeLater(()->{
                    try{if(!dialog.isDisplayable())return;if(failure!=null)throw failure;
                        host.installOfficial(entry,file);status.setText("Installed; enable it in your profile when ready.");changed.run();
                    }catch(Exception problem){status.setText("Installation failed: "+problem.getMessage());}
                    finally{if(file!=null)try{Files.deleteIfExists(file);}catch(Exception ignored){}busy[0]=false;if(dialog.isDisplayable())refreshInstalled.run();}
                });
            });
        });
        enable.addActionListener(e->{
            var entry=list.getSelectedValue();if(entry==null)return;var names=installed.getOrDefault(entry.metadata().id(),List.of());if(names.size()!=1)return;
            String name=names.getFirst();
            if(JOptionPane.showConfirmDialog(dialog,"Enable "+name+" in "+host.activeProfile()+"? Java extensions execute with your account privileges. Only enable trusted code.","Trust extension",JOptionPane.YES_NO_OPTION,JOptionPane.WARNING_MESSAGE)!=JOptionPane.YES_OPTION)return;
            try{host.enableExtension(name);status.setText("Extension "+host.extensionStatus(name));changed.run();refreshInstalled.run();}
            catch(Exception error){status.setText("Enable failed: "+error.getMessage());}
        });
        uninstall.addActionListener(e->{
            var entry=list.getSelectedValue();if(entry==null)return;var names=installed.getOrDefault(entry.metadata().id(),List.of());if(names.size()!=1)return;
            String name=names.getFirst();
            if(JOptionPane.showConfirmDialog(dialog,"Uninstall "+name+" from all profiles? Extension settings and other profiles will be retained.","Uninstall extension",JOptionPane.YES_NO_OPTION,JOptionPane.WARNING_MESSAGE)!=JOptionPane.YES_OPTION)return;
            try{host.uninstallExtension(name);status.setText("Uninstalled.");changed.run();refreshInstalled.run();}
            catch(Exception error){status.setText("Uninstall failed: "+error.getMessage());}
        });
        var header=new JPanel(new FlowLayout(FlowLayout.LEFT));header.add(new JLabel("Search"));header.add(search);header.add(filter);header.add(reload);
        var footer=new JPanel(new BorderLayout(4,4));footer.add(new JScrollPane(detail),BorderLayout.NORTH);footer.add(status,BorderLayout.CENTER);
        var actions=new JPanel(new FlowLayout(FlowLayout.RIGHT));actions.add(install);actions.add(enable);actions.add(uninstall);var close=new JButton("Close");close.addActionListener(e->dialog.dispose());actions.add(close);footer.add(actions,BorderLayout.SOUTH);
        dialog.add(header,BorderLayout.NORTH);dialog.add(new JScrollPane(list),BorderLayout.CENTER);dialog.add(footer,BorderLayout.SOUTH);
        dialog.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);dialog.setSize(720,500);dialog.setLocationRelativeTo(editor);
        select.run();SwingUtilities.invokeLater(reload::doClick);dialog.setVisible(true);
    }
}
