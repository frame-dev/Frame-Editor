package ch.framedev.ui;

import static ch.framedev.config.InterfaceScale.px;
import ch.framedev.config.Config;
import ch.framedev.config.Platform;
import ch.framedev.config.ProfilePreferences;
import java.awt.*;
import java.awt.event.*;
import java.io.IOException;
import java.util.*;
import java.util.List;
import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.table.DefaultTableModel;

/** Opt-in current-profile preferences. Shared YAML settings remain a separate edit transaction. */
// Runtime-only Swing component; Frame persists data, not the live component graph.
@SuppressWarnings("serial")
final class ProfilePreferencesDialog extends JDialog {
    private record BooleanSetting(String key,String label) {}
    private static final List<BooleanSetting> SETTINGS=List.of(
            new BooleanSetting("wordWrap","Word wrap"),new BooleanSetting("lineNumbers","Line numbers"),
            new BooleanSetting("folding","Code folding"),new BooleanSetting("autoComplete","Suggest as you type"),
            new BooleanSetting("breadcrumbs","Breadcrumbs"),new BooleanSetting("minimap","Minimap"),
            new BooleanSetting("rainbow","Rainbow brackets"),new BooleanSetting("guides","Indent guides"));
    private final Editor editor;
    private final Config shared;
    private final String profile;
    private final ProfilePreferences original;
    private final Map<String,JComboBox<String>> toggles=new LinkedHashMap<>();
    private final JComboBox<String> theme=new JComboBox<>();
    private final List<String> themeNames=new ArrayList<>();
    private final JCheckBox customKeys=new JCheckBox("Use a separate keyboard shortcut map for this profile");
    private final Map<String,String> keys=new LinkedHashMap<>();
    private final Map<String,String> names=new LinkedHashMap<>();
    private final DefaultTableModel model=new DefaultTableModel(new Object[]{"Command","Shortcut"},0){
        @Override public boolean isCellEditable(int row,int column){return false;}
    };
    private final JTable table=new JTable(model);
    private final List<String> rows=new ArrayList<>();
    private final JTextField filter=new JTextField();
    private final JTextField capture=new JTextField();
    private final JButton clear=new JButton("Clear shortcut"), inheritOne=new JButton("Use shared shortcut"),
            resetAll=new JButton("Copy shared shortcuts");
    private final JLabel status=new JLabel("Profile settings do not change shared YAML.");

    ProfilePreferencesDialog(Editor editor)throws IOException {
        super(editor,"Profile Preferences",true);
        this.editor=editor;
        profile=Objects.requireNonNull(editor.profileName(),"Profile not available");
        original=editor.profilePreferences();
        shared=new Config(editor.actions.keySet(),false);
        editor.actions.forEach((id,action)->{
            if(!id.startsWith("extension."))names.put(id,Objects.toString(action.getValue(Action.NAME),id));
        });
        if(original.shortcuts()!=null)keys.putAll(original.shortcuts());
        else copyShared();
        customKeys.setSelected(original.shortcuts()!=null);
        var tabs=new JTabbedPane();
        tabs.setName("profilePreferenceTabs");
        tabs.addTab("Editor and appearance",new JScrollPane(editorPanel()));
        tabs.addTab("Keyboard shortcuts",shortcutsPanel());
        var header=new JPanel(new BorderLayout(0,px(5)));
        header.add(Workspace.label("Profile: "+profile,20,Font.BOLD),BorderLayout.NORTH);
        var help=new JTextArea("Overrides apply only while this profile is active. Inherited values follow shared Settings. Extensions, advanced YAML, window geometry and interface scaling keep their existing scopes.");
        help.setEditable(false);help.setLineWrap(true);help.setWrapStyleWord(true);help.setOpaque(false);
        help.setFont(UIManager.getFont("Label.font"));header.add(help);
        var save=new JButton("Save profile preferences");save.setName("saveProfilePreferences");
        save.addActionListener(event->{try{save();dispose();}catch(Exception ex){status.setText(Objects.toString(ex.getMessage(),ex.getClass().getSimpleName()));}});
        var cancel=new JButton("Cancel");cancel.addActionListener(event->dispose());
        var buttons=new JPanel(new FlowLayout(FlowLayout.RIGHT,px(6),0));buttons.add(cancel);buttons.add(save);
        var footer=new JPanel(new BorderLayout(px(8),0));footer.add(status);footer.add(buttons,BorderLayout.EAST);
        status.setName("profilePreferenceStatus");status.addPropertyChangeListener("text",event->status.setToolTipText(status.getText()));
        var content=new JPanel(new BorderLayout(0,px(12)));
        content.setBorder(BorderFactory.createEmptyBorder(px(16),px(18),px(14),px(18)));
        content.add(header,BorderLayout.NORTH);content.add(tabs);content.add(footer,BorderLayout.SOUTH);
        setContentPane(content);setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        getRootPane().setDefaultButton(save);
        getRootPane().registerKeyboardAction(event->dispose(),KeyStroke.getKeyStroke("ESCAPE"),JComponent.WHEN_IN_FOCUSED_WINDOW);
        setSize(px(830),px(560));setMinimumSize(new Dimension(px(580),px(400)));setLocationRelativeTo(editor);
    }

    private JPanel editorPanel(){
        var form=new JPanel(new GridBagLayout());
        form.setBorder(BorderFactory.createEmptyBorder(px(14),px(12),px(10),px(12)));
        var g=new GridBagConstraints();g.gridy=0;g.fill=GridBagConstraints.HORIZONTAL;g.anchor=GridBagConstraints.WEST;
        g.insets=new Insets(px(5),px(6),px(5),px(8));
        for(var setting:SETTINGS){
            var box=new JComboBox<>(new String[]{"Inherit shared ("+(shared.settings.flag(setting.key)?"On":"Off")+")","On","Off"});
            box.setName("profileSetting."+setting.key);box.getAccessibleContext().setAccessibleName(setting.label);
            Object value=original.settings().get(setting.key);
            box.setSelectedIndex(value instanceof Boolean flag?(flag?1:2):0);
            toggles.put(setting.key,box);
            addRow(form,g,setting.label,box);
        }
        theme.setName("profileTheme");theme.getAccessibleContext().setAccessibleName("Profile theme");
        theme.addItem("Inherit shared ("+shared.settings.str("theme")+")");themeNames.add(null);
        for(String name:shared.themes.keySet()){theme.addItem(name);themeNames.add(name);}
        if(original.settings().get("theme") instanceof String selected){
            int index=themeNames.indexOf(selected);
            if(index<0){themeNames.add(selected);theme.addItem("Unavailable: "+selected);index=themeNames.size()-1;}
            theme.setSelectedIndex(index);
        }
        addRow(form,g,"Theme",theme);
        g.gridy++;g.gridx=0;g.gridwidth=2;g.weighty=1;g.fill=GridBagConstraints.BOTH;form.add(Box.createGlue(),g);
        return form;
    }

    private static void addRow(JPanel form,GridBagConstraints g,String title,JComponent component){
        g.gridx=0;g.weightx=.55;var label=new JLabel(title);label.setLabelFor(component);form.add(label,g);
        g.gridx=1;g.weightx=.45;form.add(component,g);g.gridy++;
    }

    private JPanel shortcutsPanel(){
        var panel=new JPanel(new BorderLayout(0,px(7)));
        panel.setBorder(BorderFactory.createEmptyBorder(px(10),px(10),px(10),px(10)));
        customKeys.setName("profileCustomShortcuts");
        customKeys.setToolTipText("If off, use shared shortcuts. If on, this profile has its own complete map, including deliberately unassigned commands.");
        var top=new JPanel(new BorderLayout(0,px(5)));top.add(customKeys,BorderLayout.NORTH);
        filter.setName("profileShortcutSearch");filter.putClientProperty("JTextField.placeholderText","Search commands, action IDs or shortcuts");
        filter.getAccessibleContext().setAccessibleName("Search profile shortcuts");top.add(filter);
        panel.add(top,BorderLayout.NORTH);
        table.setName("profileShortcutTable");table.getAccessibleContext().setAccessibleName("Profile shortcut list");
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);table.setRowHeight(px(28));
        table.getTableHeader().setReorderingAllowed(false);
        table.getColumnModel().getColumn(0).setPreferredWidth(px(340));table.getColumnModel().getColumn(1).setPreferredWidth(px(165));
        panel.add(new JScrollPane(table));
        capture.setName("profileShortcutCapture");capture.setEditable(false);capture.putClientProperty("JTextField.placeholderText","Select a command, then press a shortcut");
        capture.getAccessibleContext().setAccessibleName("Capture selected profile shortcut");
        capture.addKeyListener(new KeyAdapter(){
            @Override public void keyPressed(KeyEvent event){
                if(event.getKeyCode()==KeyEvent.VK_TAB||event.getKeyCode()==KeyEvent.VK_ESCAPE)return;
                event.consume();
                if(event.getKeyCode()==KeyEvent.VK_BACK_SPACE&&event.getModifiersEx()==0){clearSelected();return;}
                if(Set.of(KeyEvent.VK_CONTROL,KeyEvent.VK_SHIFT,KeyEvent.VK_ALT,KeyEvent.VK_ALT_GRAPH,KeyEvent.VK_META).contains(event.getKeyCode()))return;
                assign(KeyStroke.getKeyStrokeForEvent(event));
            }
        });
        clear.setName("profileShortcutClear");clear.addActionListener(e->clearSelected());
        inheritOne.setName("profileShortcutShared");inheritOne.addActionListener(e->{
            String id=selected();if(id==null)return;
            String binding=shared.keys.data().containsKey(id)?shared.keys.str(id):null;
            if(binding==null)clearSelected();else assign(Platform.shortcut(binding));
        });
        resetAll.setName("profileShortcutReset");resetAll.addActionListener(e->{
            if(JOptionPane.showConfirmDialog(this,"Replace this profile's shortcut map with the current shared shortcuts?",
                    "Profile shortcuts",JOptionPane.YES_NO_OPTION)==JOptionPane.YES_OPTION){copyShared();rebuild(selected());status.setText("Copied shared shortcuts; save to apply.");}
        });
        var bottom=new JPanel(new BorderLayout(0,px(5)));bottom.add(capture,BorderLayout.NORTH);
        var tools=new JPanel(new FlowLayout(FlowLayout.LEFT,px(5),0));tools.add(clear);tools.add(inheritOne);tools.add(resetAll);
        bottom.add(tools);panel.add(bottom,BorderLayout.SOUTH);
        table.getSelectionModel().addListSelectionListener(e->{if(!e.getValueIsAdjusting())selection();});
        customKeys.addActionListener(e->{rebuild(selected());status.setText(customKeys.isSelected()?"Profile map enabled; save to apply.":"Shared shortcuts inherited; save to apply.");});
        filter.getDocument().addDocumentListener(new DocumentListener(){
            public void insertUpdate(DocumentEvent e){rebuild(selected());}
            public void removeUpdate(DocumentEvent e){rebuild(selected());}
            public void changedUpdate(DocumentEvent e){rebuild(selected());}
        });
        rebuild(null);
        return panel;
    }

    private void copyShared(){
        keys.clear();
        shared.keys.data().keySet().stream().filter(names::containsKey).forEach(id->keys.put(id,shared.keys.str(id)));
    }

    private String selected(){
        int index=table.getSelectedRow();
        return index>=0&&index<rows.size()?rows.get(index):null;
    }

    private String display(String id){
        String binding=customKeys.isSelected()?keys.get(id):shared.keys.data().containsKey(id)?shared.keys.str(id):null;
        if(binding==null)return "";
        try{KeyStroke stroke=Platform.shortcut(binding);return stroke==null?"Invalid shortcut":Workspace.shortcut(stroke);}
        catch(RuntimeException invalid){return "Invalid shortcut";}
    }

    private void rebuild(String prior){
        model.setRowCount(0);rows.clear();
        String query=filter.getText().strip().toLowerCase(Locale.ROOT);
        names.entrySet().stream().sorted(Map.Entry.comparingByValue(String.CASE_INSENSITIVE_ORDER)).forEach(entry->{
            String id=entry.getKey(),binding=display(id);
            String fields=(entry.getValue()+" "+id+" "+binding).toLowerCase(Locale.ROOT);
            if(!query.isEmpty()&&!Arrays.stream(query.split("\\s+")).allMatch(fields::contains))return;
            rows.add(id);model.addRow(new Object[]{entry.getValue(),binding.isBlank()?"Unassigned":binding});
        });
        int index=rows.indexOf(prior);
        if(index>=0)table.setRowSelectionInterval(index,index);
        else if(!rows.isEmpty())table.setRowSelectionInterval(0,0);
        selection();
    }

    private void selection(){
        String id=selected();boolean enabled=customKeys.isSelected()&&id!=null;
        capture.setText(id==null?"":display(id));capture.setEnabled(enabled);
        clear.setEnabled(enabled);inheritOne.setEnabled(enabled);resetAll.setEnabled(customKeys.isSelected());
    }

    private void clearSelected(){
        String id=selected();if(!customKeys.isSelected()||id==null)return;
        keys.remove(id);rebuild(id);status.setText("Shortcut cleared in this profile; save to apply.");
    }

    private void assign(KeyStroke stroke){
        String id=selected();if(stroke==null||id==null||!customKeys.isSelected())return;
        for(var entry:keys.entrySet()){
            if(id.equals(entry.getKey())||!names.containsKey(entry.getKey()))continue;
            try{
                if(stroke.equals(Platform.shortcut(entry.getValue()))){
                    status.setText("Shortcut already assigned to "+names.get(entry.getKey())+". Clear it first.");
                    return;
                }
            }catch(RuntimeException invalid){/* show invalid row; it must be cleared before Save validates */}
        }
        keys.put(id,stroke.toString());rebuild(id);status.setText("Profile shortcut assigned; save to apply.");
    }

    ProfilePreferences draft(){
        var settings=new LinkedHashMap<String,Object>();
        toggles.forEach((key,box)->{if(box.getSelectedIndex()>0)settings.put(key,box.getSelectedIndex()==1);});
        if(theme.getSelectedIndex()>0)settings.put("theme",themeNames.get(theme.getSelectedIndex()));
        return new ProfilePreferences(settings,customKeys.isSelected()?keys:null);
    }

    void save()throws IOException {
        var edited=draft();
        // Re-read current shared YAML before validating; do not persist a stale global snapshot.
        new Config(editor.actions.keySet(),false).withProfilePreferences(editor.actions.keySet(),edited);
        editor.saveProfilePreferences(profile,original,edited);
    }
}
