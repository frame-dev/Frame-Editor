package ch.framedev.ui;

import ch.framedev.config.Config;
import ch.framedev.config.PortableProfile;
import ch.framedev.config.ProfilePreferences;
import javax.swing.*;
import java.awt.*;
import java.io.IOException;
import java.util.*;

/** Explicit, preview-first export/import entry points for portable workbench preferences. */
final class PortableProfileDialog {
    private PortableProfileDialog(){}
    static PortableProfile capture(Config config,Set<String> actionIds,String name,boolean theme,boolean settings,boolean shortcuts){
        var values=new LinkedHashMap<String,Object>();
        if(theme)values.put("theme",config.settings.str("theme"));
        if(settings)for(String key:new TreeSet<>(ProfilePreferences.BOOLEAN_SETTINGS))values.put(key,config.settings.flag(key));
        Map<String,String> keys=null;
        if(shortcuts){
            keys=new LinkedHashMap<>();
            for(String id:new TreeSet<>(config.keys.data().keySet())){
                if(actionIds.contains(id)&&!id.startsWith("extension."))keys.put(id,config.keys.str(id));
            }
        }
        return new PortableProfile(name,new ProfilePreferences(values,keys));
    }
    static String preview(PortableProfile data){
        var prefs=data.preferences();
        var lines=new ArrayList<String>();
        lines.add("Profile: "+data.name());
        lines.add("Theme: "+prefs.settings().getOrDefault("theme","inherit"));
        lines.add("Editor preferences: "+prefs.settings().entrySet().stream().filter(e->!e.getKey().equals("theme")).count());
        prefs.settings().entrySet().stream().filter(e->!e.getKey().equals("theme")).sorted(Map.Entry.comparingByKey()).forEach(e->lines.add("  "+e.getKey()+": "+e.getValue()));
        lines.add("Keyboard shortcuts: "+(prefs.shortcuts()==null?"inherit":prefs.shortcuts().size()+" selected"));
        lines.add("Optional extension settings: "+data.extensionSettings().size()+" owners (apply separately after review).");
        data.extensionSettings().forEach((owner,fields)->fields.forEach((id,value)->lines.add("  "+owner+" / "+id+": "+value)));
        lines.add("No credentials, account sessions, trust approvals or extension activation.");
        lines.add("Import creates a new inactive profile. Current profile and open documents stay unchanged.");
        return String.join("\n",lines);
    }
    private static JScrollPane previewPane(PortableProfile data){
        var text=new JTextArea(preview(data),12,44);
        text.setName("portableProfilePreview");text.setEditable(false);text.setLineWrap(true);text.setWrapStyleWord(true);text.setCaretPosition(0);
        text.getAccessibleContext().setAccessibleName("Portable profile preview");
        return new JScrollPane(text);
    }
    static void exportProfile(Window parent,Editor editor,String profile,java.util.List<ExtensionSettings.Owner> owners)throws IOException {
        var theme=new JCheckBox("Theme",true);var prefs=new JCheckBox("Editor preferences",true);var keys=new JCheckBox("Keyboard shortcuts",true);
        var selectedOwners=new JList<>(owners.stream().filter(o->o.schema().stream().anyMatch(f->ExtensionSettings.canTransfer(o,f))).map(ExtensionSettings.Owner::id).toArray(String[]::new));
        selectedOwners.setVisibleRowCount(3);selectedOwners.setSelectionMode(ListSelectionModel.MULTIPLE_INTERVAL_SELECTION);
        selectedOwners.getAccessibleContext().setAccessibleName("Optional compatible extension settings owners");
        var name=new JTextField(profile,24);
        if(JOptionPane.showConfirmDialog(parent,new Object[]{"Export selected effective preferences",name,theme,prefs,keys,"Optional: select enabled extensions to export boolean/integer settings",new JScrollPane(selectedOwners),
                "Credentials, local paths and trust approvals are excluded."},"Export portable profile",JOptionPane.OK_CANCEL_OPTION)!=JOptionPane.OK_OPTION)return;
        var workbench=capture(editor.config,editor.actions.keySet(),name.getText(),theme.isSelected(),prefs.isSelected(),keys.isSelected());
        var values=new LinkedHashMap<String,Map<String,Object>>();
        for(var owner:owners)if(selectedOwners.getSelectedValuesList().contains(owner.id()))values.put(owner.id(),ExtensionSettings.capturePortable(owner));
        var portable=new PortableProfile(workbench.name(),workbench.preferences(),values);
        if(JOptionPane.showConfirmDialog(parent,previewPane(portable),"Review profile export",JOptionPane.OK_CANCEL_OPTION)!=JOptionPane.OK_OPTION)return;
        var chooser=new JFileChooser();chooser.setDialogTitle("Save portable profile (new file)");
        chooser.setSelectedFile(new java.io.File("frame-editor-profile.json"));
        if(chooser.showSaveDialog(parent)!=JFileChooser.APPROVE_OPTION)return;
        portable.writeNew(chooser.getSelectedFile().toPath());
        editor.notifyUser("Portable profile exported","Selected profile preferences saved.",false);
    }
    static void importProfile(Window parent,Editor editor,ExtensionProfiles profiles)throws IOException {
        var chooser=new JFileChooser();chooser.setDialogTitle("Open portable profile");
        if(chooser.showOpenDialog(parent)!=JFileChooser.APPROVE_OPTION)return;
        var data=PortableProfile.read(chooser.getSelectedFile().toPath());
        // Validate against this editor's themes, known action IDs and shortcut conflict rules before review.
        validate(editor,data);
        var name=new JTextField(suggestImportName(data.name(),profiles.names()),24);
        if(JOptionPane.showConfirmDialog(parent,new Object[]{previewPane(data),"New profile name",name},
                "Review portable profile import",JOptionPane.OK_CANCEL_OPTION)!=JOptionPane.OK_OPTION)return;
        if(!PortableProfile.portableProfileName(name.getText()))throw new IllegalArgumentException("Use a plain profile name, without paths or markup.");
        var receipt=profiles.importPreferences(name.getText(),data.preferences());
        editor.notifyUser("Portable profile imported","New inactive profile created. Select it when ready.",false,"Undo import",()->{
            try{profiles.rollbackImport(receipt);editor.notifyUser("Portable profile import undone","Only the new inactive imported profile was removed.",false);}
            catch(IOException conflict){editor.notifyUser("Import cannot be undone","Profiles changed since import. Nothing was removed.",true);}
        });
    }
    static String suggestImportName(String base,java.util.List<String> existing){
        for(int n=1;n<=10000;n++){
            String suffix=n==1?" (Imported)":" (Imported "+n+")";
            String name=base.substring(0,Math.min(base.length(),80-suffix.length())).stripTrailing()+suffix;
            if(existing.stream().noneMatch(name::equalsIgnoreCase))return name;
        }
        throw new IllegalArgumentException("Choose a different profile name.");
    }
    static void applyExtensionPreferences(Window parent,Editor editor,java.util.function.Supplier<java.util.List<ExtensionSettings.Owner>> owners)throws IOException{
        var chooser=new JFileChooser();chooser.setDialogTitle("Open profile to review extension preferences");
        if(chooser.showOpenDialog(parent)!=JFileChooser.APPROVE_OPTION)return;
        var data=PortableProfile.read(chooser.getSelectedFile().toPath());
        var compatible=compatibleOwners(data,owners.get());
        if(compatible.isEmpty()){
            JOptionPane.showMessageDialog(parent,"No already-enabled extension has compatible portable settings. Nothing was changed.","Portable extension preferences",JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        Object selected=JOptionPane.showInputDialog(parent,"Choose one already-enabled extension. No extension will be activated.",
                "Review extension preferences",JOptionPane.PLAIN_MESSAGE,null,compatible.keySet().toArray(),compatible.keySet().iterator().next());
        if(selected==null)return;
        var owner=compatible.get(selected);var values=data.extensionSettings().get(owner.id());var expected=ExtensionSettings.capturePortable(owner);
        var text=new JTextArea("These settings are shared by profiles. Review each change before applying.\n"+owner.id()+"\n");
        values.forEach((id,value)->text.append(id+": "+expected.get(id)+" → "+value+"\n"));
        text.setEditable(false);text.setRows(9);text.setColumns(46);
        if(JOptionPane.showConfirmDialog(parent,new JScrollPane(text),"Apply extension preferences",JOptionPane.OK_CANCEL_OPTION)!=JOptionPane.OK_OPTION)return;
        applyReviewedExtension(owner,values,expected,owners);
        editor.notifyUser("Extension preferences applied","Only the reviewed compatible settings were changed.",false,"Undo preferences",()->{
            try{rollbackReviewedExtension(owner,values,expected,owners);editor.notifyUser("Extension preferences restored","Only the reviewed values were restored.",false);}
            catch(IOException|IllegalArgumentException conflict){editor.notifyUser("Preferences cannot be undone","The extension or its settings changed. Nothing was overwritten.",true);}
        });
    }
    static Map<String,ExtensionSettings.Owner> compatibleOwners(PortableProfile data,java.util.List<ExtensionSettings.Owner> enabled){
        var compatible=new LinkedHashMap<String,ExtensionSettings.Owner>();
        for(var owner:enabled)if(data.extensionSettings().containsKey(owner.id())){
            try{ExtensionSettings.validatePortable(owner,data.extensionSettings().get(owner.id()));compatible.put(owner.id(),owner);}
            catch(IllegalArgumentException unavailable){/* Incompatible schemas are not selectable. */}
        }
        return Collections.unmodifiableMap(compatible);
    }
    static void applyReviewedExtension(ExtensionSettings.Owner owner,Map<String,Object> values,Map<String,Object> expected,
                                       java.util.function.Supplier<java.util.List<ExtensionSettings.Owner>> enabled)throws IOException{
        if(!enabled.get().contains(owner))throw new IOException("Extension changed or was disabled; review again.");
        ExtensionSettings.applyPortable(owner,values,expected);
    }
    static void rollbackReviewedExtension(ExtensionSettings.Owner owner,Map<String,Object> applied,Map<String,Object> previous,
                                          java.util.function.Supplier<java.util.List<ExtensionSettings.Owner>> enabled)throws IOException{
        var restore=new LinkedHashMap<String,Object>();
        for(String key:applied.keySet())restore.put(key,Objects.requireNonNull(previous.get(key),"Original reviewed setting"));
        applyReviewedExtension(owner,restore,applied,enabled);
    }
    static void validate(Editor editor,PortableProfile data)throws IOException{
        new Config(editor.actions.keySet(),false).withProfilePreferences(editor.actions.keySet(),data.preferences());
    }
}