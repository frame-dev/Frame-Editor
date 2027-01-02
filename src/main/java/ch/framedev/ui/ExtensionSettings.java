package ch.framedev.ui;

import static ch.framedev.config.InterfaceScale.px;

import ch.framedev.config.Yaml;
import ch.framedev.extensions.ExtensionSetting;
import ch.framedev.extensions.ExtensionSettingsSchema;
import javax.swing.*;
import java.awt.*;
import java.io.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.List;
import java.util.function.BooleanSupplier;

/** Frame-owned declarative settings UI and atomic per-owner storage, independent of profiles. */
final class ExtensionSettings {
    private static final int LIMIT = 512 * 1024;
    record Owner(String id, String name, List<ExtensionSetting<?>> schema, int version) {
        Owner(String id,String name,List<ExtensionSetting<?>> schema){this(id,name,schema,0);}
    }
    private static final String VERSION="@schema";
    private static int version(Properties p)throws IOException {
        try { int v=Integer.parseInt(p.getProperty(VERSION,"0")); if(v<0)throw new NumberFormatException();return v; }
        catch(NumberFormatException ex){throw new IOException("Invalid extension settings version");}
    }
    private static void write(Path path,Properties p)throws IOException {
        var bytes=new ByteArrayOutputStream();p.store(bytes,"Frame extension settings");
        if(bytes.size()>LIMIT)throw new IOException("Extension settings too large");
        Sessions.write(path,bytes.toString(StandardCharsets.ISO_8859_1));
    }
    private static Properties checked(Path path,int expected)throws IOException {
        var p=load(path);
        if(version(p)!=expected)throw new IOException("Extension settings schema differs; migration required");
        return p;
    }
    static synchronized void migrate(String owner,ExtensionSettingsSchema schema)throws IOException {
        Path path=file(owner);var p=load(path);int old=version(p);
        if(old>schema.version())throw new IOException("Extension settings downgrade refused");
        boolean alreadyCurrent=old==schema.version();
        if(p.isEmpty()) { p.setProperty(VERSION,Integer.toString(schema.version()));write(path,p);return; }
        while(old<schema.version()){
            int step=old;
            var migration=schema.migrations().stream().filter(m->m.fromVersion()==step).findFirst()
                    .orElseThrow(()->new IOException("Missing extension settings migration from "+step));
            for(var entry:migration.renames().entrySet()){
                if(ch.framedev.config.PortableProfile.sensitiveName(entry.getKey())||
                        ch.framedev.config.PortableProfile.sensitiveName(entry.getValue()))
                    throw new IOException("Sensitive setting rename refused");
                if(p.containsKey(entry.getValue()))throw new IOException("Migration target already exists");
                if(p.containsKey(entry.getKey()))p.setProperty(entry.getValue(),(String)p.remove(entry.getKey()));
            }
            migration.removals().forEach(p::remove);old++;
        }
        for(var field:schema.fields()){
            String raw=p.getProperty(field.id());
            if(raw!=null)try{field.parse(raw);}catch(IllegalArgumentException invalid){throw new IOException("Invalid migrated setting: "+field.id());}
        }
        // Unlisted old fields stay private and inaccessible, rather than being implicitly exported.
        if(!alreadyCurrent){p.setProperty(VERSION,Integer.toString(schema.version()));write(path,p);}
    }
    private static Path file(String owner) throws IOException {
        Path root = Yaml.HOME.resolve("extension-data");
        Files.createDirectories(root);
        Path folder = root.resolve(UUID.nameUUIDFromBytes(owner.getBytes(StandardCharsets.UTF_8)).toString());
        Files.createDirectories(folder);
        if (!folder.toRealPath().equals(root.toRealPath().resolve(folder.getFileName())))
            throw new IOException("Invalid extension settings directory");
        Path path = folder.resolve("structured-settings.properties");
        if (Files.isSymbolicLink(path)) throw new IOException("Invalid extension settings file");
        return path;
    }
    private static Properties load(Path path) throws IOException {
        var p = new Properties();
        if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS)) return p;
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Invalid extension settings file");
        try (var in = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) {
            byte[] bytes = in.readNBytes(LIMIT+1);
            if (bytes.length > LIMIT) throw new IOException("Extension settings too large");
            p.load(new ByteArrayInputStream(bytes));
        } catch (IllegalArgumentException ex) { throw new IOException("Invalid extension settings", ex); }
        return p;
    }
    static synchronized <T> T read(String owner, ExtensionSetting<T> field) throws IOException {
        return read(owner,field,0);
    }
    static synchronized <T> T read(String owner, ExtensionSetting<T> field,int version) throws IOException {
        String saved = checked(file(owner),version).getProperty(field.id());
        if (saved == null) return field.defaultValue();
        try { return field.parse(saved); } catch (IllegalArgumentException oldSchema) { if(version!=0)throw new IOException("Invalid versioned setting: "+field.id());return field.defaultValue(); }
    }
    static synchronized void save(Owner owner, Map<String,String> values) throws IOException {
        if (!values.keySet().equals(new HashSet<>(owner.schema().stream().map(ExtensionSetting::id).toList())))
            throw new IllegalArgumentException("Incomplete extension settings");
        Path path = file(owner.id());
        var p = checked(path,owner.version());
        for (var field : owner.schema()) p.setProperty(field.id(), field.parse(values.get(field.id())).toString());
        // Properties.store(Writer) emits Unicode; use escaped byte encoding for Properties.load(InputStream).
        var bytes = new ByteArrayOutputStream();
        p.store(bytes, "Frame extension settings");
        if (bytes.size() > LIMIT) throw new IOException("Extension settings too large");
        Sessions.write(path, bytes.toString(StandardCharsets.ISO_8859_1));
    }

    static boolean canTransfer(Owner owner, ExtensionSetting<?> field){return owner.version()==0 && canTransfer(field);}
    static boolean canTransfer(ExtensionSetting<?> field){
        return ch.framedev.config.PortableProfile.portableExtensionId(field.id())
                && !ch.framedev.config.PortableProfile.sensitiveName(field.label())
                && (field.kind()==ExtensionSetting.Kind.BOOLEAN||field.kind()==ExtensionSetting.Kind.INTEGER);
    }
    static synchronized Map<String,Object> capturePortable(Owner owner) throws IOException{
        var values=new LinkedHashMap<String,Object>();
        var saved=checked(file(owner.id()),owner.version());
        for(var field:owner.schema())if(canTransfer(owner,field)){
            String raw=saved.getProperty(field.id());
            Object value=field.defaultValue();
            if(raw!=null)try{value=field.parse(raw);}catch(IllegalArgumentException obsolete){/* Older schema uses default. */}
            values.put(field.id(),value);
        }
        return Map.copyOf(values);
    }
    static Map<String,ExtensionSetting<?>> validatePortable(Owner owner,Map<String,Object> values){
        var fields=new LinkedHashMap<String,ExtensionSetting<?>>();
        for(var entry:values.entrySet()){
            var field=owner.schema().stream().filter(f->f.id().equals(entry.getKey())&&canTransfer(owner,f)).findFirst()
                    .orElseThrow(()->new IllegalArgumentException("Extension setting is missing or not portable."));
            var value=entry.getValue();
            if((field.kind()==ExtensionSetting.Kind.BOOLEAN&&!(value instanceof Boolean))||
                    (field.kind()==ExtensionSetting.Kind.INTEGER&&!(value instanceof Integer)))
                throw new IllegalArgumentException("Extension setting type differs.");
            field.parse(value.toString());fields.put(field.id(),field);
        }
        return fields;
    }
    /** One explicitly reviewed owner at a time; untouched settings are preserved. Does not activate anything. */
    static synchronized void applyPortable(Owner owner,Map<String,Object> values,Map<String,Object> expected)throws IOException{
        var fields=validatePortable(owner,values);
        var path=file(owner.id());var saved=checked(path,owner.version());
        for(var field:fields.values()){
            String raw=saved.getProperty(field.id());
            Object current=raw==null?field.defaultValue():field.parse(raw);
            if(!Objects.equals(current,expected.get(field.id())))throw new IOException("Extension settings changed; review again.");
        }
        for(var field:fields.values())saved.setProperty(field.id(),field.parse(values.get(field.id()).toString()).toString());
        var bytes=new ByteArrayOutputStream();saved.store(bytes,"Frame extension settings");
        if(bytes.size()>LIMIT)throw new IOException("Extension settings too large");
        Sessions.write(path,bytes.toString(StandardCharsets.ISO_8859_1));
    }
    static void show(Window parent, Owner owner, BooleanSupplier active) throws IOException {
        var dialog = new JDialog(parent, owner.name()+" - Extension settings", Dialog.ModalityType.APPLICATION_MODAL);
        var form = new JPanel(new GridBagLayout());
        form.setBorder(BorderFactory.createEmptyBorder(px(12), px(12), px(12), px(12)));
        var fields = new LinkedHashMap<ExtensionSetting<?>,JComponent>();
        int row = 0;
        for (var setting : owner.schema()) {
            Object value = read(owner.id(), setting,owner.version());
            JComponent input = switch (setting.kind()) {
                case BOOLEAN -> new JCheckBox("", (Boolean)value);
                case CHOICE -> {
                    var combo = new JComboBox<>(setting.choices().toArray(ExtensionSetting.Choice[]::new));
                    combo.setRenderer(new DefaultListCellRenderer() {
                        @Override public Component getListCellRendererComponent(JList<?> list,Object value,int index,boolean selected,boolean focus) {
                            putClientProperty("html.disable",Boolean.TRUE);
                            return super.getListCellRendererComponent(list,value,index,selected,focus);
                        }
                    });
                    for (var choice : setting.choices()) if (choice.value().equals(value)) combo.setSelectedItem(choice);
                    yield combo;
                }
                case STRING, INTEGER -> new JTextField(value.toString(), 24);
            };
            input.setName("extensionSetting."+setting.id());
            input.getAccessibleContext().setAccessibleName(setting.label());
            JLabel label = new JLabel(setting.label());
            label.putClientProperty("html.disable", Boolean.TRUE);
            label.setLabelFor(input);
            var left = new GridBagConstraints(); left.gridx=0; left.gridy=row; left.anchor=GridBagConstraints.LINE_START; left.insets=new Insets(px(5), px(5), px(5), px(12));
            var right = new GridBagConstraints(); right.gridx=1; right.gridy=row++; right.fill=GridBagConstraints.HORIZONTAL; right.weightx=1; right.insets=new Insets(px(5), px(5), px(5), px(5));
            form.add(label,left); form.add(input,right); fields.put(setting,input);
        }
        var message = new JLabel("Values are saved only when you click Save.");
        message.putClientProperty("html.disable",Boolean.TRUE);
        var buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        buttons.add(ProjectTools.button("Cancel",dialog::dispose));
        buttons.add(ProjectTools.button("Save",()->{
            try {
                if (!active.getAsBoolean()) throw new IOException("Extension is no longer enabled");
                var values = new LinkedHashMap<String,String>();
                fields.forEach((setting,input)->values.put(setting.id(),switch(setting.kind()){
                    case BOOLEAN -> Boolean.toString(((JCheckBox)input).isSelected());
                    case CHOICE -> ((ExtensionSetting.Choice)((JComboBox<?>)input).getSelectedItem()).value();
                    case STRING,INTEGER -> ((JTextField)input).getText();
                }));
                save(owner,values);
                dialog.dispose();
            } catch (IOException | IllegalArgumentException ex) { message.setText(ex.getMessage()); }
        }));
        var footer = new JPanel(new BorderLayout()); footer.add(message,BorderLayout.NORTH); footer.add(buttons,BorderLayout.SOUTH);
        dialog.add(new JScrollPane(form),BorderLayout.CENTER); dialog.add(footer,BorderLayout.SOUTH);
        dialog.pack();
        dialog.setSize(Math.min(720,Math.max(440,dialog.getWidth())),Math.min(580,Math.max(160,dialog.getHeight())));
        dialog.setLocationRelativeTo(parent);
        dialog.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        dialog.setVisible(true);
    }
}
