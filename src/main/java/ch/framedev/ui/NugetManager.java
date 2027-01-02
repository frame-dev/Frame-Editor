package ch.framedev.ui;

import ch.framedev.config.LanguagePacks;
import javax.swing.*;
import java.awt.*;
import java.awt.event.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** Host-owned modal UI: an explicit reviewed user action starts every search or mutation. */
final class NugetManager {
    private final Editor editor;private final Path root;private final BooleanSupplier valid;private final Map<String,String> environment;
    private final JDialog dialog;
    private final JComboBox<Path> projects=new JComboBox<>();
    private final DefaultListModel<NugetPackages.Package> installed=new DefaultListModel<>(), discovered=new DefaultListModel<>();
    private final JList<NugetPackages.Package> installedList=new JList<>(installed), results=new JList<>(discovered);
    private final JTextField query=new JTextField(20),feed=new JTextField(NugetPackages.PUBLIC_SOURCE,28),id=new JTextField(19),version=new JTextField(15);
    private final JCheckBox exact=new JCheckBox("All versions of exact ID"),offline=new JCheckBox("Offline local feed restore");
    private final JLabel status=new JLabel("Select a project. Search only contacts the selected source.");
    private final JProgressBar progress=new JProgressBar();
    private final JButton search=new JButton("Search"),add=new JButton("Add + restore"),update=new JButton("Update + restore"),
        remove=new JButton("Remove + restore"),restore=new JButton("Restore"),reload=new JButton("Reload project"),cancel=new JButton("Cancel operation"),close=new JButton("Close");
    private NugetPackages.Project selected;private AtomicBoolean cancellation;private boolean loadingProjects;
    static void show(Editor editor,BooleanSupplier valid){
        if(editor.selectedProjectDirectory()==null){editor.notifyUser("NuGet packages","Open a .NET project workspace first.",false);return;}
        try{var manager=new NugetManager(editor,editor.selectedProjectDirectory().toRealPath(),valid);manager.dialog.setVisible(true);}
        catch(Exception ex){editor.error(ex);}
    }
    NugetManager(Editor editor,Path root,BooleanSupplier valid){this(editor,root,valid,Map.of());}
    NugetManager(Editor editor,Path root,BooleanSupplier valid,Map<String,String> environment){
        this.editor=editor;this.root=root;this.valid=valid;this.environment=Map.copyOf(environment);
        dialog=new JDialog(editor,"C# — NuGet packages",true);dialog.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        projects.setName("nugetProject");feed.setName("nugetSource");query.setName("nugetQuery");id.setName("nugetPackageId");version.setName("nugetPackageVersion");
        installedList.setName("nugetInstalled");results.setName("nugetResults");status.setName("nugetStatus");
        projects.setRenderer(new DefaultListCellRenderer(){@Override public Component getListCellRendererComponent(JList<?> list,Object value,int index,boolean selection,boolean focused){
            return super.getListCellRendererComponent(list,value instanceof Path p?root.relativize(p).toString():value,index,selection,focused);}});
        installedList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);results.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        var top=new JPanel(new GridLayout(0,1,6,6));top.add(row(new JLabel("Project"),projects,reload));top.add(row(new JLabel("Source (HTTPS/local feed)"),feed));top.add(row(new JLabel("Search package ID"),query,exact,search));
        var split=new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, titled("Direct PackageReference entries",installedList),titled("Search results — select a version",results));split.setResizeWeight(.48);
        var middle=new JPanel(new BorderLayout(6,6));middle.add(split);middle.add(row(new JLabel("Package"),id,new JLabel("Version"),version),BorderLayout.SOUTH);
        var bottom=new JPanel(new GridLayout(0,1,4,4));bottom.add(row(add,update,remove,restore));bottom.add(row(offline,cancel,close));bottom.add(progress);bottom.add(status);
        var panel=new JPanel(new BorderLayout(8,8));panel.setBorder(BorderFactory.createEmptyBorder(10,10,10,10));panel.add(top,BorderLayout.NORTH);panel.add(middle);panel.add(bottom,BorderLayout.SOUTH);dialog.setContentPane(panel);
        dialog.setSize(790,510);dialog.setLocationRelativeTo(editor);
        projects.addActionListener(event->{if(!loadingProjects&&cancellation==null)readProject();});
        results.addListSelectionListener(event->{if(!event.getValueIsAdjusting()&&results.getSelectedValue()!=null){var p=results.getSelectedValue();id.setText(p.id());version.setText(p.version());}});
        installedList.addListSelectionListener(event->{if(!event.getValueIsAdjusting()&&installedList.getSelectedValue()!=null){var p=installedList.getSelectedValue();id.setText(p.id());version.setText(p.version());}});
        search.addActionListener(event->search());reload.addActionListener(event->readProject());add.addActionListener(event->review(NugetPackages.Operation.ADD));update.addActionListener(event->review(NugetPackages.Operation.UPDATE));
        remove.addActionListener(event->review(NugetPackages.Operation.REMOVE));restore.addActionListener(event->review(NugetPackages.Operation.RESTORE));
        cancel.addActionListener(event->{if(cancellation!=null){cancellation.set(true);status.setText("Cancelling — inspect the project if an edit had already started.");}});
        close.addActionListener(event->close());dialog.addWindowListener(new WindowAdapter(){@Override public void windowClosing(WindowEvent event){close();}@Override public void windowClosed(WindowEvent event){if(cancellation!=null)cancellation.set(true);}});
        var scopeTimer=new javax.swing.Timer(250,event->{if(!valid.getAsBoolean()||!editor.isDisplayable()){if(cancellation!=null)cancellation.set(true);else dialog.dispose();}});
        dialog.addWindowListener(new WindowAdapter(){@Override public void windowOpened(WindowEvent event){scopeTimer.start();}@Override public void windowClosed(WindowEvent event){scopeTimer.stop();}});
        dialog.getRootPane().registerKeyboardAction(event->close(),KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE,0),JComponent.WHEN_IN_FOCUSED_WINDOW);
        run("Discovering project files...",()->NugetPackages.projects(root),paths->{
            loadingProjects=true;try{projects.setModel(new DefaultComboBoxModel<>(paths.toArray(Path[]::new)));
                Path active=editor.current()==null?null:editor.current().path;
                if(active!=null)paths.stream().filter(p->active.startsWith(p.getParent())).max(Comparator.comparingInt(p->p.getParent().getNameCount())).ifPresent(projects::setSelectedItem);
            }finally{loadingProjects=false;}
            if(paths.isEmpty())status.setText("No .csproj within the bounded workspace scan.");else SwingUtilities.invokeLater(this::readProject);
        });
    }
    static JPanel row(Component... components){var row=new JPanel(new FlowLayout(FlowLayout.LEADING,6,2));for(var c:components)row.add(c);return row;}
    static JScrollPane titled(String title,JList<?> list){var scroll=new JScrollPane(list);scroll.setBorder(BorderFactory.createTitledBorder(title));return scroll;}
    JDialog dialog(){return dialog;}
    private void close(){if(cancellation!=null){cancellation.set(true);status.setText("Cancelling; the dialog can close when the process stops.");}else dialog.dispose();}
    private boolean current(){return valid.getAsBoolean()&&dialog.isDisplayable();}
    private void controls(){
        boolean free=cancellation==null;projects.setEnabled(free);query.setEnabled(free);feed.setEnabled(free);id.setEnabled(free);version.setEnabled(free);exact.setEnabled(free);offline.setEnabled(free);
        search.setEnabled(free&&selected!=null);reload.setEnabled(free&&projects.getSelectedItem()!=null);
        add.setEnabled(free&&selected!=null&&!selected.central());update.setEnabled(add.isEnabled());remove.setEnabled(add.isEnabled());restore.setEnabled(free&&selected!=null);
        cancel.setEnabled(!free);progress.setIndeterminate(!free);
    }
    private <T>void run(String message,Callable<T> task,Consumer<T> done){
        if(cancellation!=null)return;AtomicBoolean token=new AtomicBoolean();cancellation=token;controls();status.setText(message);
        Thread.startVirtualThread(()->{
            T value=null;Exception failure=null;
            try{value=task.call();}catch(Exception ex){failure=ex;}
            T result=value;Exception error=failure;
            SwingUtilities.invokeLater(()->{
                if(cancellation!=token)return;cancellation=null;controls();
                if(!current())return;
                if(token.get()||error instanceof InterruptedException){status.setText("Cancelled. Inspect project state before retrying.");return;}
                if(error!=null){status.setText(error instanceof IOException?error.getMessage():"NuGet failed; check project XML, .NET SDK, and source configuration.");return;}
                done.accept(result);
            });
        });
    }
    private void readProject(){
        Path path=(Path)projects.getSelectedItem();selected=null;installed.clear();discovered.clear();controls();if(path==null)return;
        run("Reading project references...",()->NugetPackages.inspect(root,path),project->{
            selected=project;installed.clear();project.references().forEach(installed::addElement);controls();
            status.setText(project.central()?"Central package management: restore only. Edit shared versions explicitly.":"Project selected. "+installed.size()+" direct package references.");
        });
    }
    private void search(){
        var project=selected;if(project==null)return;String q=query.getText(),source=feed.getText();boolean all=exact.isSelected();discovered.clear();
        run("Searching explicit NuGet source...",()->{
            var command=NugetPackages.searchCommand(NugetPackages.sdk(),q,source,all);
            return NugetPackages.parseSearch(NugetPackages.run(project.path().getParent(),command,environment,cancellation::get));
        },packages->{packages.forEach(discovered::addElement);status.setText(packages.size()+" package/version results. Select a version or enter an exact ID and version.");});
    }
    private boolean cleanProjectDescriptor(NugetPackages.Project project){
        return editor.documents.values().stream().noneMatch(d->d.path!=null&&d.dirty&&
                (d.path.equals(project.path())||Set.of("Directory.Build.props","Directory.Build.targets","Directory.Packages.props","NuGet.Config","nuget.config","global.json").contains(d.path.getFileName().toString())&&project.path().startsWith(d.path.getParent())));
    }
    private void review(NugetPackages.Operation operation){
        var project=selected;if(project==null||!current())return;
        if(!cleanProjectDescriptor(project)){status.setText("Save or close dirty project/configuration buffers before changing dependencies.");return;}
        String packageId=id.getText().strip(),requested=version.getText().strip(),source=feed.getText();boolean local=offline.isSelected();
        try{
            Path placeholder=Path.of("dotnet");var restoreCommand=NugetPackages.restoreCommand(placeholder,project,source,local);
            var edit=operation==NugetPackages.Operation.RESTORE?List.<String>of():NugetPackages.editCommand(placeholder,project,operation,packageId,requested);
            String previous=project.references().stream().filter(p->p.id().equalsIgnoreCase(packageId)).map(NugetPackages.Package::version).findFirst().orElse("(not installed)");
            String detail=operation==NugetPackages.Operation.RESTORE?"Restore existing direct/transitive references":operation+" "+packageId+"  "+previous+" → "+(operation==NugetPackages.Operation.REMOVE?"(removed)":requested);
            String reviewed=detail+"\nProject: "+root.relativize(project.path())+"\nSource: "+(source.isBlank()?"project/SDK-configured sources":source)+"\n\n"
                    +(edit.isEmpty()?"":String.join(" ",edit)+"\n")+String.join(" ",restoreCommand)
                    +"\n\nThe SDK may update project files and restore caches. On a failed/cancelled restore, an already-applied edit may remain. Continue?";
            var text=new JTextArea(reviewed,10,65);text.setEditable(false);text.setLineWrap(true);text.setWrapStyleWord(true);text.setCaretPosition(0);
            if(JOptionPane.showConfirmDialog(dialog,new JScrollPane(text),"Review NuGet operation",JOptionPane.OK_CANCEL_OPTION,JOptionPane.WARNING_MESSAGE)!=JOptionPane.OK_OPTION)return;
            if(!current()||!cleanProjectDescriptor(project))return;
            run(operation+" / restoring — Cancel is available...",()->{
                var dotnet=NugetPackages.sdk();NugetPackages.verify(root,project);
                if(operation!=NugetPackages.Operation.RESTORE)NugetPackages.run(project.path().getParent(),NugetPackages.editCommand(dotnet,project,operation,packageId,requested),environment,cancellation::get);
                NugetPackages.run(project.path().getParent(),NugetPackages.restoreCommand(dotnet,project,source,local),environment,cancellation::get);
                return NugetPackages.inspect(root,project.path());
            },updated->{
                selected=updated;installed.clear();updated.references().forEach(installed::addElement);
                try{editor.refreshAppliedFiles(root,Map.of(root.relativize(updated.path()),Files.readString(updated.path())));}catch(IOException ignored){}
                editor.refreshCsharpProject(updated.path());status.setText("Restore succeeded. C# dependencies are reindexing.");controls();
            });
        }catch(IOException ex){status.setText(ex.getMessage());}
    }
}
