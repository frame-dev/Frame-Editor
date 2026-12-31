package ch.framedev.ui;

import static ch.framedev.config.InterfaceScale.px;

import ch.framedev.config.Platform;
import ch.framedev.config.Runners;
import ch.framedev.config.Yaml;
import com.google.gson.GsonBuilder;
import java.awt.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.List;
import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;

/** One project-local run profile manager; arguments are never evaluated as shell text. */
final class RunConfigurations {
    private RunConfigurations() {}

    static Path workingDirectory(Path root, String value) {
        String expanded = Platform.expandEnvironment(value.isBlank() ? "." : value.strip()).replace("{project}",root.toString());
        if(expanded.equals("~"))expanded=System.getProperty("user.home");
        else if(expanded.startsWith("~/") || expanded.startsWith("~"+(char)92)) expanded=System.getProperty("user.home")+expanded.substring(1);
        return root.resolve(expanded).toAbsolutePath().normalize();
    }

    static ProjectTools.Profile template(String kind, Path root, String mainClass) {
        String cmd="", args="";
        switch(kind) {
            case "Maven • Build and run" -> {
                var build=ProjectTools.buildCommand(root,false,"package exec:java"+(mainClass.isBlank()?"":" -Dexec.mainClass="+mainClass));
                cmd=build.getFirst(); args=String.join("\n",build.subList(1,build.size()));
            }
            case "Gradle • Build and run" -> {
                var build=ProjectTools.buildCommand(root,true,"build run");
                cmd=build.getFirst(); args=String.join("\n",build.subList(1,build.size()));
            }
            case "Python • Current file" -> {cmd="python3";args="{file}";}
            case "Node.js • Current file" -> {cmd="node";args="{file}";}
            case "Java • Current file" -> {cmd="java";args="{file}";}
            case "PHP • Current file" -> {cmd="php";args="{file}";}
            case "npm • Start" -> {cmd="npm";args="start";}
            default -> { }
        }
        return new ProjectTools.Profile(kind,cmd,args,"",".");
    }

    static List<String> resolved(ProjectTools.Profile profile, Path root, Path active) throws IOException {
        Path dir=workingDirectory(root,profile.directory());
        if(!Files.isDirectory(dir))throw new IOException("Working directory does not exist: "+dir);
        String command=Platform.expandEnvironment(profile.command().strip()).replace("{project}",root.toString());
        if(command.isBlank())throw new IOException("Enter an executable.");
        Path path=Path.of(command);
        if(!path.isAbsolute() && path.getParent()!=null)command=dir.resolve(path).normalize().toString();
        var args=new ArrayList<>(profile.args(root,active));
        args.set(0,Runners.executable(command,profile.environment()).toString());
        for(int i=1;i<args.size();i++)args.set(i,Platform.expandEnvironment(args.get(i)));
        return args;
    }

    private static Path profilesFile(Path root) {
        return Yaml.HOME.resolve("runs-" + UUID.nameUUIDFromBytes(
                root.toUri().toASCIIString().getBytes(java.nio.charset.StandardCharsets.UTF_8)) + ".json");
    }

    static JMenu savedMenu(Editor editor) {
        var menu = new JMenu("Run saved configuration");
        menu.addMenuListener(new javax.swing.event.MenuListener() {
            public void menuSelected(javax.swing.event.MenuEvent event) {
                menu.removeAll();
                var root = editor.projectDirectory();
                try {
                    var file = profilesFile(root);
                    if (Files.isRegularFile(file) && Files.size(file) <= 1_000_000) {
                        var saved = new GsonBuilder().create().fromJson(Files.readString(file), ProjectTools.Profile[].class);
                        if (saved != null) for (var profile : saved) {
                            if (profile == null || profile.name() == null || profile.command() == null) continue;
                            var item = new JMenuItem(profile.name());
                            item.putClientProperty("html.disable", true);
                            item.addActionListener(e -> executeSaved(editor, root, profile));
                            menu.add(item);
                        }
                    }
                    if (menu.getItemCount() == 0) {
                        var none = new JMenuItem("No saved configurations");
                        none.setEnabled(false); menu.add(none);
                    }
                } catch (Exception ex) { editor.error(ex); }
            }
            public void menuDeselected(javax.swing.event.MenuEvent event) {}
            public void menuCanceled(javax.swing.event.MenuEvent event) {}
        });
        return menu;
    }

    private static void executeSaved(Editor editor, Path root, ProjectTools.Profile profile) {
        try {
            if (!Objects.equals(root, editor.projectDirectory())) throw new IOException("Project changed; choose the configuration again.");
            var active = editor.current();
            if (active != null && active.dirty && !editor.save(active, false)) return;
            var args = resolved(profile, root, active == null ? null : active.path);
            editor.terminals.execute(workingDirectory(root, profile.directory()), profile.name(), args, profile.environment());
        } catch (Exception ex) { editor.error(ex); }
    }

    static void show(Editor editor) {
        Path root=editor.projectDirectory();
        Path file=profilesFile(root);
        var gson=new GsonBuilder().setPrettyPrinting().create();
        var profiles=new LinkedHashMap<String,ProjectTools.Profile>();
        try {
            if(Files.isRegularFile(file)){
                var values=gson.fromJson(Files.readString(file),ProjectTools.Profile[].class);
                if(values!=null)for(var profile:values)if(profile!=null && profile.name()!=null) profiles.put(profile.name(),profile);
            }
        } catch(Exception ex){editor.error(ex);return;}
        var dialog=new JDialog(editor,"Run configurations",true);
        var model=new DefaultListModel<String>();
        var list=new JList<>(model); list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        var name=new JTextField(); var command=new JTextField(); var directory=new JTextField(".");
        var arguments=new JTextArea(6,30); var env=new JTextArea(5,30);
        var monospace=new Font(Font.MONOSPACED,Font.PLAIN,px(13));
        arguments.setFont(monospace);env.setFont(monospace);
        var preview=new JTextArea(3,30);preview.setFont(monospace);preview.setEditable(false);preview.setLineWrap(true);preview.setWrapStyleWord(true);
        var status=new JLabel("Choose a profile or create a new one.");
        var template=new JComboBox<>(new String[]{"Custom command","Maven • Build and run","Gradle • Build and run","Python • Current file","Node.js • Current file","Java • Current file","PHP • Current file","npm • Start"});
        final String[] selected={null};
        final boolean[] updating={false};
        java.util.function.Supplier<ProjectTools.Profile> fields=()->new ProjectTools.Profile(name.getText().strip(),command.getText().strip(),arguments.getText(),env.getText(),directory.getText().strip());
        Runnable updatePreview=()->{
            var p=fields.get();
            preview.setText(p.command()+"\n"+p.arguments().lines().map(s->"  "+s).collect(java.util.stream.Collectors.joining("\n")));
            preview.setCaretPosition(0);
        };
        DocumentListener listener=new DocumentListener(){public void insertUpdate(DocumentEvent e){updatePreview.run();}public void removeUpdate(DocumentEvent e){updatePreview.run();}public void changedUpdate(DocumentEvent e){updatePreview.run();}};
        for(var field:List.of(name,command,directory,arguments,env)) field.getDocument().addDocumentListener(listener);
        java.util.function.Consumer<ProjectTools.Profile> load=p->{
            name.setText(p==null?"":p.name());command.setText(p==null?"":p.command());directory.setText(p==null?".":p.directory());arguments.setText(p==null?"":p.arguments());env.setText(p==null?"":p.env());
            updatePreview.run();
        };
        Runnable refresh=()->{updating[0]=true;model.clear();profiles.keySet().forEach(model::addElement);if(selected[0]!=null)list.setSelectedValue(selected[0],true);updating[0]=false;};
        java.util.function.BooleanSupplier discard=()->{
            var current=selected[0]==null?null:profiles.get(selected[0]);
            var value=fields.get();
            boolean dirty=current==null?!value.name().isBlank()||!value.command().isBlank()||!value.arguments().isBlank()||!value.env().isBlank():!current.equals(value);
            return !dirty || JOptionPane.showConfirmDialog(dialog,"Discard unsaved profile changes?","Run configurations",JOptionPane.YES_NO_OPTION)==JOptionPane.YES_OPTION;
        };
        list.addListSelectionListener(event->{
            if(event.getValueIsAdjusting()||updating[0])return;
            String next=list.getSelectedValue();
            if(Objects.equals(next,selected[0]))return;
            if(!discard.getAsBoolean()){refresh.run();return;}
            selected[0]=next;
            load.accept(profiles.get(next));
        });
        Runnable newProfile=()->{if(!discard.getAsBoolean())return;selected[0]=null;refresh.run();load.accept(null);name.requestFocusInWindow();};
        JButton add=new JButton("New");add.addActionListener(e->newProfile.run());
        JButton duplicate=new JButton("Copy");duplicate.setToolTipText("Duplicate the selected configuration");duplicate.addActionListener(e->{var p=fields.get();selected[0]=null;refresh.run();load.accept(new ProjectTools.Profile(p.name()+" copy",p.command(),p.arguments(),p.env(),p.directory()));name.selectAll();name.requestFocusInWindow();});
        JButton delete=new JButton("Delete");delete.addActionListener(e->{
            if(selected[0]==null)return;
            if(JOptionPane.showConfirmDialog(dialog,"Delete profile "+selected[0]+"?","Run configurations",JOptionPane.YES_NO_OPTION)!=JOptionPane.YES_OPTION)return;
            try{
                var next=new LinkedHashMap<>(profiles);next.remove(selected[0]);
                Sessions.write(file,gson.toJson(next.values()));
                profiles.clear();profiles.putAll(next);selected[0]=null;refresh.run();load.accept(null);status.setText("Profile deleted.");
            }catch(Exception ex){status.setText(ex.getMessage());}
        });
        JButton apply=new JButton("Use template");
        apply.addActionListener(e->{
            if(!discard.getAsBoolean())return;
            var active=editor.current();
            String main=active==null?"":ProjectTools.suggestedMain(active.path,active.area.getText());
            selected[0]=null;refresh.run();load.accept(template(Objects.toString(template.getSelectedItem()),root,main));status.setText("Review the template before saving or running.");
        });
        var left=new JPanel(new BorderLayout(6,6));left.setPreferredSize(new Dimension(px(230), px(380)));
        var heading=new JLabel("SAVED PROFILES");heading.setFont(heading.getFont().deriveFont(Font.BOLD));left.add(heading,BorderLayout.NORTH);left.add(new JScrollPane(list),BorderLayout.CENTER);
        var listButtons=new JPanel(new GridLayout(1,3,4,0));listButtons.add(add);listButtons.add(duplicate);listButtons.add(delete);left.add(listButtons,BorderLayout.SOUTH);
        var form=new JPanel(new GridBagLayout());var g=new GridBagConstraints();g.gridx=0;g.gridy=0;g.weightx=1;g.fill=GridBagConstraints.HORIZONTAL;g.insets=new Insets(px(3), px(6), px(5), px(6));
        java.util.function.BiConsumer<String,Component> row=(label,field)->{g.weighty=0;g.fill=GridBagConstraints.HORIZONTAL;form.add(new JLabel(label),g);g.gridy++;form.add(field,g);g.gridy++;};
        var templates=new JPanel(new BorderLayout(6,0));templates.add(template);templates.add(apply,BorderLayout.EAST);row.accept("Quick template",templates);row.accept("Configuration name",name);
        var pickCommand=new JButton("Browse…");pickCommand.addActionListener(e->NativeFolders.chooseFile(editor,root,path->command.setText(path.toString()),()->{var picker=new JFileChooser(root.toFile());if(picker.showOpenDialog(dialog)==JFileChooser.APPROVE_OPTION)command.setText(picker.getSelectedFile().toString());}));
        var commandField=new JPanel(new BorderLayout(6,0));commandField.add(command);commandField.add(pickCommand,BorderLayout.EAST);row.accept("Executable / command",commandField);
        var pickDir=new JButton("Browse…");pickDir.addActionListener(e->NativeFolders.choose(editor,root,path->directory.setText(path.toString()),()->{var picker=new JFileChooser(root.toFile());picker.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);if(picker.showOpenDialog(dialog)==JFileChooser.APPROVE_OPTION)directory.setText(picker.getSelectedFile().toString());}));
        var dirField=new JPanel(new BorderLayout(6,0));dirField.add(directory);dirField.add(pickDir,BorderLayout.EAST);row.accept("Working directory  (relative to project or absolute)",dirField);
        var tabs=new JTabbedPane();tabs.addTab("Arguments",new JScrollPane(arguments));var envPanel=new JPanel(new BorderLayout(4,4));envPanel.add(new JLabel("Values are stored locally as text. Avoid secrets. Explicit PATH uses absolute folders only."),BorderLayout.NORTH);envPanel.add(new JScrollPane(env));tabs.addTab("Environment",envPanel);tabs.addTab("Command preview",new JScrollPane(preview));tabs.setPreferredSize(new Dimension(px(440), px(150)));row.accept("One argument per line • {file} / {project} • Environment NAME=value",tabs);
        g.weighty=1;g.fill=GridBagConstraints.BOTH;form.add(Box.createGlue(),g);
        var split=new JSplitPane(JSplitPane.HORIZONTAL_SPLIT,left,new JScrollPane(form));split.setResizeWeight(0.25);split.setDividerLocation(225);
        var header=new JPanel(new BorderLayout());var title=new JLabel("Run configurations");title.setFont(title.getFont().deriveFont(Font.BOLD,px(23f)));header.add(title,BorderLayout.NORTH);header.add(new JLabel("Project: "+root),BorderLayout.SOUTH);
        var save=new JButton("Save");var run=new JButton("Save & Run");run.putClientProperty("JButton.buttonType","roundRect");run.setBackground(Glyph.accent());run.setForeground(new Color(0x201835));var check=new JButton("Check executable");var close=new JButton("Close");
        java.util.function.Consumer<Boolean> commit=execute->{
            try{
                var p=fields.get();if(p.name().isBlank()||p.command().isBlank())throw new IOException("Enter a configuration name and command.");
                p.environment();if(profiles.containsKey(p.name())&&!Objects.equals(p.name(),selected[0]))if(JOptionPane.showConfirmDialog(dialog,"Replace profile "+p.name()+"?","Run configurations",JOptionPane.YES_NO_OPTION)!=JOptionPane.YES_OPTION)return;
                var active=editor.current();if(execute&&active!=null&&active.dirty&&!editor.save(active,false))return;
                var args=execute?resolved(p,root,active==null?null:active.path):List.<String>of();
                var next=new LinkedHashMap<>(profiles);if(selected[0]!=null&&!selected[0].equals(p.name()))next.remove(selected[0]);next.put(p.name(),p);
                Sessions.write(file,gson.toJson(next.values()));profiles.clear();profiles.putAll(next);selected[0]=p.name();refresh.run();status.setText("Saved "+p.name());
                if(execute){dialog.dispose();editor.terminals.execute(workingDirectory(root,p.directory()),p.name(),args,p.environment());}
            }catch(Exception ex){status.setText(ex.getMessage()==null?ex.toString():ex.getMessage());}
        };
        save.addActionListener(e->commit.accept(false));run.addActionListener(e->commit.accept(true));
        check.addActionListener(e->{try{var active=editor.current();var args=resolved(fields.get(),root,active==null?null:active.path);status.setText("Found: "+args.getFirst());preview.setText(String.join("\n",args));tabs.setSelectedIndex(2);}catch(Exception ex){status.setText(ex.getMessage());}});
        close.addActionListener(e->{if(discard.getAsBoolean())dialog.dispose();});
        dialog.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);dialog.addWindowListener(new java.awt.event.WindowAdapter(){public void windowClosing(java.awt.event.WindowEvent e){close.doClick();}});
        var buttons=new JPanel(new FlowLayout(FlowLayout.RIGHT));buttons.add(check);buttons.add(save);buttons.add(run);buttons.add(close);var footer=new JPanel(new BorderLayout());footer.add(status,BorderLayout.CENTER);footer.add(buttons,BorderLayout.SOUTH);
        var content=new JPanel(new BorderLayout(10,10));content.setBorder(BorderFactory.createEmptyBorder(px(14), px(14), px(14), px(14)));content.add(header,BorderLayout.NORTH);content.add(split,BorderLayout.CENTER);content.add(footer,BorderLayout.SOUTH);
        if(!profiles.isEmpty())selected[0]=profiles.keySet().iterator().next();refresh.run();load.accept(profiles.get(selected[0]));
        dialog.setContentPane(content);dialog.setMinimumSize(new Dimension(620,440));dialog.setSize(860,640);dialog.setLocationRelativeTo(editor);dialog.setVisible(true);
    }
}

