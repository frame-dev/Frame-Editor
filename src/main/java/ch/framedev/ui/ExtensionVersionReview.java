package ch.framedev.ui;

import javax.swing.*;
import java.awt.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.List;

/** Review an exact stable official version, preserving manual artifacts and existing profile trust boundaries. */
final class ExtensionVersionReview {
    record Review(OfficialExtensionHistory.Version version,OfficialExtensionBrowser.Local old,String profile,String profileHash,Map<String,List<OfficialExtensionBrowser.Local>> inventory){
        String action(){return ExtensionMetadata.compare(version.indexed().metadata().version(),old.version())<0?"Rollback":"Update";}
    }
    static Review prepare(Path directory,OfficialExtensionHistory.Snapshot history,OfficialExtensionHistory.Version version,String profile)throws IOException{
        if(!history.fresh()||!history.versions().contains(version))throw new IOException("Refresh official history before changing an extension");
        var inventory=OfficialExtensionBrowser.installedSnapshot(directory);var candidate=version.indexed();var names=inventory.getOrDefault(candidate.metadata().id(),List.of());
        if(names.size()!=1)throw new IOException("Select one uniquely installed official extension");
        var old=names.getFirst();
        if(!old.manageable()||old.problem()!=null||old.metadata()==null||old.digest()==null||!history.contains(candidate.metadata().id(),old.digest()))throw new IOException("Installed artifact is custom, legacy or not a known indexed official release; left unchanged");
        if(!candidate.metadata().compatible(ExtensionMetadata.frameVersion(),ExtensionMetadata.API))throw new IOException(candidate.metadata().incompatibility());
        if(ExtensionMetadata.compare(candidate.metadata().version(),old.version())==0)throw new IOException("Already installed version; same-version replacement is not permitted");
        // Do not invalidate any installed reverse dependency, including disabled profiles.
        for(var local:inventory.values())for(var item:local)if(item.metadata()!=null&&!item.metadata().id().equals(candidate.metadata().id()))
            for(var dep:item.metadata().dependencies())if(!dep.optional()&&dep.id().equals(candidate.metadata().id())&&!dep.accepts(candidate.metadata().version()))throw new IOException("Would break installed "+item.metadata().id()+" requiring "+dep.range());
        var profiles=ExtensionProfiles.open(directory);
        if(!profiles.active().equals(profile))throw new IOException("Active profile changed");
        // All profiles trusting the old digest retain trust after replacement. Require the
        // new version's dependency graph already satisfied in each; no implicit enables.
        for(String name:profiles.names()){
            var enabled=profiles.enabled(name);
            var plan=ExtensionDependencyPlan.build(candidate.metadata(),name,false,List.of(),inventory,jar->{
                for(var choices:inventory.values())for(var local:choices)if(local.name().equals(jar)&&local.digest()!=null&&local.digest().equals(enabled.get(jar)))return "Enabled";
                return "Disabled";
            });
            if(!plan.blockers().isEmpty()||(!plan.steps().isEmpty()&&plan.steps().stream().anyMatch(s->s.action()!=ExtensionDependencyPlan.Action.KEEP)&&old.digest().equals(enabled.get(old.name()))))
                throw new IOException("Review dependencies first for profile "+name+": "+plan.report());
        }
        return new Review(version,old,profile,ExtensionDependencyExecutor.profileFingerprint(directory),inventory);
    }
    static Path stage(Path directory,Review review)throws Exception{return OfficialExtensionUpdates.stageInstall(directory,review.version().indexed());}
    static void apply(ExtensionHost host,Path directory,OfficialExtensionHistory.Snapshot history,Review reviewed,Path staged)throws Exception{
        if(!reviewed.profile().equals(host.activeProfile())||!reviewed.equals(prepare(directory,history,reviewed.version(),reviewed.profile())))throw new IOException("Installed inventory or profile changed; review again");
        var candidate=reviewed.version().indexed();
        if(!staged.toAbsolutePath().normalize().getParent().equals(directory.toAbsolutePath().normalize())||!staged.getFileName().toString().startsWith(".official-install-"))throw new IOException("Invalid reviewed stage");
        OfficialExtensionUpdates.verify(staged,candidate.asset().hash());
        if(!candidate.metadata().equals(ExtensionJarValidator.inspect(staged).metadata()))throw new IOException("Verified JAR metadata mismatch");
        host.applyOfficialReplacement(new OfficialExtensionUpdates.Staged(new OfficialExtensionUpdates.Update(reviewed.old().name(),reviewed.old().digest(),candidate.asset()),staged),true);
    }
    static String report(Review review){
        var v=review.version();return review.action()+" "+v.indexed().metadata().id()+"\nInstalled "+review.old().version()+" → "+v.indexed().metadata().version()+"\nProfile: "+review.profile()+"\nCurrent SHA-256: "+review.old().digest()+"\nSelected SHA-256: "+v.indexed().asset().hash()+"\nRelease: "+v.tag()+" ("+v.published()+")\nOnly profiles trusting the exact old bytes retain trust; disabled profiles remain disabled. Java extension code runs with your account privileges. Existing extension data is retained; incompatible data migrations are not reversed automatically. A failed activation restores the previous artifact and trust where safe.\n\nRelease-wide changelog:\n"+v.notes();
    }
    static Review show(Window owner,Path directory,OfficialExtensionHistory.Snapshot history,String profile){
        var dialog=new JDialog(owner,"Extension version history",Dialog.ModalityType.APPLICATION_MODAL);
        var list=new JList<>(history.versions().toArray(OfficialExtensionHistory.Version[]::new));list.setName("extensionVersionList");list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.setCellRenderer(new DefaultListCellRenderer(){@Override public Component getListCellRendererComponent(JList<?> l,Object v,int i,boolean sel,boolean focus){super.getListCellRendererComponent(l,v.toString(),i,sel,focus);putClientProperty("html.disable",true);return this;}});
        var detail=new JTextArea(13,55);detail.setName("extensionVersionDetail");detail.setEditable(false);detail.setLineWrap(true);detail.setWrapStyleWord(true);
        var heading=new JLabel(history.fresh()?"Verified stable release history":"Offline cached history — display only; refresh online to change versions");heading.setName("extensionVersionStatus");
        var reviewButton=new JButton("Review update / rollback");reviewButton.setName("extensionVersionReview");reviewButton.setEnabled(false);var close=new JButton("Close");close.setName("extensionVersionClose");
        Review[] selected={null},approved={null};int[] generation={0};
        Runnable select=()->{int request=++generation[0];selected[0]=null;var v=list.getSelectedValue();reviewButton.setEnabled(false);
            if(v==null){detail.setText("No indexed official release history available.");return;}
            String notes=v.indexed().metadata().id()+" "+v.indexed().metadata().version()+"\n"+OfficialExtensionBrowser.prerequisites(v.indexed().metadata())+"\nSHA-256: "+v.indexed().asset().hash()+"\n\nRelease-wide changelog:\n"+v.notes();
            detail.setText(notes);detail.setCaretPosition(0);
            if(history.fresh())Thread.startVirtualThread(()->{
                Review value=null;String problem=null;try{value=prepare(directory,history,v,profile);}catch(Exception e){problem=Objects.toString(e.getMessage(),"Version review unavailable");}
                var result=value;var failure=problem;SwingUtilities.invokeLater(()->{
                    if(request!=generation[0]||!dialog.isDisplayable())return;
                    selected[0]=result;if(result!=null){reviewButton.setText("Review "+result.action().toLowerCase(Locale.ROOT));reviewButton.setEnabled(true);}
                    else {detail.setText(notes+"\n\nUnavailable: "+failure);detail.setCaretPosition(0);}
                });
            });
        };
        list.addListSelectionListener(e->select.run());reviewButton.addActionListener(e->{if(selected[0]==null)return;
            var text=new JTextArea(report(selected[0]),15,55);text.setName("extensionVersionApproval");text.setEditable(false);text.setLineWrap(true);text.setWrapStyleWord(true);text.setCaretPosition(0);
            if(JOptionPane.showConfirmDialog(dialog,new JScrollPane(text),"Approve "+selected[0].action().toLowerCase(Locale.ROOT),JOptionPane.OK_CANCEL_OPTION,JOptionPane.WARNING_MESSAGE)==JOptionPane.OK_OPTION){approved[0]=selected[0];dialog.dispose();}
        });
        close.addActionListener(e->dialog.dispose());dialog.getRootPane().registerKeyboardAction(e->dialog.dispose(),KeyStroke.getKeyStroke("ESCAPE"),JComponent.WHEN_IN_FOCUSED_WINDOW);
        var controls=new JPanel(new FlowLayout(FlowLayout.RIGHT));controls.add(reviewButton);controls.add(close);
        var split=new JSplitPane(JSplitPane.VERTICAL_SPLIT,new JScrollPane(list),new JScrollPane(detail));split.setResizeWeight(.35);
        dialog.add(heading,BorderLayout.NORTH);dialog.add(split,BorderLayout.CENTER);dialog.add(controls,BorderLayout.SOUTH);dialog.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        dialog.setSize(730,560);dialog.setMinimumSize(new Dimension(500,350));dialog.setLocationRelativeTo(owner);SwingUtilities.invokeLater(()->{if(!history.versions().isEmpty())list.setSelectedIndex(0);else select.run();});dialog.setVisible(true);return approved[0];
    }
}
