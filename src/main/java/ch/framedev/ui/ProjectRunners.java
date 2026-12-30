package ch.framedev.ui;

import ch.framedev.config.*;
import ch.framedev.editor.DocumentTab;
import ch.framedev.extensions.ProjectRunner;
import com.google.gson.Gson;
import javax.swing.*;
import java.awt.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/** Resolves only registered, enabled extension runners; their callbacks never block Swing. */
final class ProjectRunners {
    static final String DEBUG_TITLE="Extension Debug ";
    private final Editor editor;
    private final Gson gson=new Gson();
    private record Config(String target,List<String> arguments,Map<String,String> environment,String directory) {
        static Config empty(){return new Config("",List.of(),Map.of(),"");}
    }
    private record Selection(String runnerId,String source) {}
    private static Path canonical(Path root)throws IOException{return root.toRealPath();}
    private static boolean within(Path root,Path source)throws IOException{return source.toRealPath().startsWith(canonical(root));}
    private Path selectionPath(Path root){return settings(root,"project-selection");}
    boolean hasProjectSelection(){
        try{return Files.isRegularFile(selectionPath(canonical(editor.projectDirectory())));}
        catch(IOException|RuntimeException ex){return false;}
    }
    private Selection selection(Path root)throws IOException{
        Path file=selectionPath(root);
        if(!Files.isRegularFile(file))return null;
        if(Files.size(file)>1024*1024)throw new IOException("Invalid runner selection");
        try{return gson.fromJson(Files.readString(file),Selection.class);}
        catch(RuntimeException ex){throw new IOException("Invalid runner selection",ex);}
    }
    private void saveSelection(Path root,Selection selected)throws IOException{
        Path file=selectionPath(root);Files.createDirectories(file.getParent());Sessions.write(file,gson.toJson(selected));
    }
    boolean startProject(ProjectRunner.Mode mode,DocumentTab d){
        try{
            Path root=canonical(editor.projectDirectory()); Selection configured=selection(root);
            if(configured==null)return start(mode,d);
            var entry=editor.allExtensionRunners().stream().filter(r->r.id().equals(configured.runnerId())).findFirst().orElse(null);
            if(entry==null||!entry.modes().contains(mode)){
                editor.notifyUser("Configured project runner unavailable","Open Run configurations to select an enabled runner supporting "+mode+".",false);return true;
            }
            if(configured.source()==null||configured.source().isBlank())throw new IOException("Configured source is missing");
            Path candidate=root.resolve(configured.source()).normalize();
            if(!Files.isRegularFile(candidate)||!within(root,candidate)){editor.notifyUser("Runner source unavailable","Choose a saved source in Run configurations.",false);return true;}
            Path source=candidate.toRealPath();
            if(d==null||!source.equals(d.path)){editor.open(source);d=editor.current();}
            if(d==null||!source.equals(d.path)||!entries(d).contains(entry)){editor.notifyUser("Configured runner mismatch","Choose a source matching "+entry.title()+" in Run configurations.",false);return true;}
            return start(mode,d,entry);
        }catch(IOException|RuntimeException ex){editor.error(ex);return true;}
    }
    private record Pending(ProjectRunner.Mode mode,AtomicBoolean cancelled) {}
    private Pending pending;
    ProjectRunners(Editor editor){this.editor=editor;}
    private List<ExtensionHost.RunnerEntry> entries(DocumentTab d){
        return d==null||d.readOnly()||d.path==null||d.language==null?List.of():editor.extensionRunners(LanguagePacks.id(d.language));
    }
    boolean supports(ProjectRunner.Mode mode,DocumentTab d){return entries(d).stream().anyMatch(r->r.modes().contains(mode));}
    boolean hasPending(){return pending!=null;}
    boolean stopPending(){
        if(pending==null)return false;
        pending.cancelled().set(true);
        pending=null;
        editor.actions.get("stopRun").setEnabled(false);
        editor.status.setText("Runner preparation cancelled");
        editor.debugger.updateControls();
        return true;
    }
    boolean debugActive(){return pending!=null && pending.mode()==ProjectRunner.Mode.DEBUG || editor.terminals!=null && editor.terminals.externalDebugActive();}
    boolean stopDebug(){
        if(pending!=null && pending.mode()==ProjectRunner.Mode.DEBUG)return stopPending();
        if(editor.terminals.externalDebugActive()){editor.terminals.stopAutomatic();return true;}
        return false;
    }
    private Path settings(Path root,String language){
        String key=UUID.nameUUIDFromBytes((root+"|"+language).getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString();
        return Yaml.HOME.resolve("runner-configs").resolve(key+".json");
    }
    private Config config(Path root,String language)throws IOException{
        Path file=settings(root,language);
        if(!Files.isRegularFile(file))return Config.empty();
        if(Files.size(file)>1024*1024)throw new IOException("Runner configuration too large");
        try{
            var c=gson.fromJson(Files.readString(file),Config.class);
            if(c==null||c.target()==null||c.arguments()==null||c.environment()==null||c.directory()==null)throw new IOException("Invalid runner configuration");
            return c;
        }catch(RuntimeException ex){throw new IOException("Invalid runner configuration",ex);}
    }
    boolean configure(DocumentTab d){
        var all=editor.allExtensionRunners();
        if(all.isEmpty())return false;
        try{
            Path root=canonical(editor.projectDirectory());
            Selection saved=selection(root);
            var runner=new JComboBox<>(all.toArray(ExtensionHost.RunnerEntry[]::new));
            var active=entries(d);
            if(saved!=null)all.stream().filter(r->r.id().equals(saved.runnerId())).findFirst().ifPresent(runner::setSelectedItem);
            else if(!active.isEmpty())runner.setSelectedItem(active.getFirst());
            var source=new JTextField(saved==null?(d==null||d.path==null?"":d.path.toString()):saved.source(),28);
            var target=new JTextField(28);
            var directory=new JTextField(28);
            var args=new JTextArea(4,28);
            var env=new JTextArea(4,28);
            Runnable load=()->{
                try{
                    var selected=(ExtensionHost.RunnerEntry)runner.getSelectedItem();
                    Config c=Files.isRegularFile(settings(root,selected.id()))?config(root,selected.id()):config(root,selected.language());
                    target.setText(c.target());directory.setText(c.directory());
                    args.setText(String.join("\n",c.arguments()));
                    env.setText(c.environment().entrySet().stream().map(e->e.getKey()+"="+e.getValue()).collect(java.util.stream.Collectors.joining("\n")));
                }catch(IOException ex){editor.error(ex);}
            };
            load.run();runner.addActionListener(e->load.run());
            var pick=new JButton("Browse...");
            pick.addActionListener(e->{var chooser=new JFileChooser(root.toFile());if(chooser.showOpenDialog(editor)==JFileChooser.APPROVE_OPTION)source.setText(chooser.getSelectedFile().toString());});
            var sourceRow=new JPanel(new BorderLayout(6,0));sourceRow.add(source);sourceRow.add(pick,BorderLayout.EAST);
            var content=new JPanel(new GridLayout(0,1,4,4));
            content.add(new JLabel("Installed extension runner"));content.add(runner);
            content.add(new JLabel("Source file in project (relative or absolute)"));content.add(sourceRow);
            content.add(new JLabel("Optional project target (e.g. CMake executable or .csproj)"));content.add(target);
            content.add(new JLabel("Optional run directory (relative to project or absolute)"));content.add(directory);
            content.add(new JLabel("Program arguments, one per line"));content.add(new JScrollPane(args));
            content.add(new JLabel("Environment NAME=value, one per line (stored locally)"));content.add(new JScrollPane(env));
            Object[] options={"Save runner config","Custom command profiles","Clear project runner","Cancel"};
            int option=JOptionPane.showOptionDialog(editor,content,"Extension runner configuration",JOptionPane.DEFAULT_OPTION,
                    JOptionPane.PLAIN_MESSAGE,null,options,options[0]);
            if(option==1)return false;
            if(option==2){Files.deleteIfExists(selectionPath(root));editor.status();editor.status.setText("Project runner selection cleared");return true;}
            if(option!=0)return true;
            var chosen=(ExtensionHost.RunnerEntry)runner.getSelectedItem();
            if(source.getText().isBlank())throw new IOException("Choose a saved project source file");
            Path file=root.resolve(source.getText().strip()).toAbsolutePath().normalize();
            if(!Files.isRegularFile(file)||!within(root,file))throw new IOException("Choose a source file in the open project");
            file=file.toRealPath();
            editor.open(file);
            var selectedDoc=editor.current();
            if(selectedDoc==null||!file.equals(selectedDoc.path)||!entries(selectedDoc).contains(chosen))
                throw new IOException("Selected file does not match "+chosen.title());
            var variables=new LinkedHashMap<String,String>();
            for(String line:env.getText().lines().filter(s->!s.isBlank()).toList()){
                int eq=line.indexOf('=');
                if(eq<=0)throw new IOException("Expected NAME=value");
                variables.put(line.substring(0,eq),line.substring(eq+1));
            }
            var next=new Config(target.getText().strip(),args.getText().lines().toList(),variables,directory.getText().strip());
            Path configFile=settings(root,chosen.id());Files.createDirectories(configFile.getParent());Sessions.write(configFile,gson.toJson(next));
            saveSelection(root,new Selection(chosen.id(),root.relativize(file).toString()));
            editor.status();editor.status.setText("Runner configuration saved: "+chosen.title());
        }catch(IOException|RuntimeException ex){editor.error(new IOException(ex.getMessage(),ex));}
        return true;
    }
    boolean start(ProjectRunner.Mode mode,DocumentTab d){return start(mode,d,null);}
    private boolean start(ProjectRunner.Mode mode,DocumentTab d,ExtensionHost.RunnerEntry preferred){
        var choices=entries(d).stream().filter(r->r.modes().contains(mode)).toList();
        if(choices.isEmpty())return false;
        if(pending!=null||editor.terminals.automaticRunBusy()){
            editor.notifyUser("A command is already running","Stop it or wait until it finishes.",false);return true;
        }
        ExtensionHost.RunnerEntry runner=preferred!=null?preferred:choices.getFirst();
        if(preferred==null&&choices.size()>1){
            var selected=JOptionPane.showInputDialog(editor,"Choose project runner","Project runner",JOptionPane.QUESTION_MESSAGE,
                    null,choices.toArray(),runner);
            if(!(selected instanceof ExtensionHost.RunnerEntry r))return true;
            runner=r;
        }
        Path root,file;
        try{root=canonical(editor.projectDirectory());file=d.path.toRealPath();}
        catch(IOException ex){editor.error(ex);return true;}
        if(d.dirty&&!editor.save(d,false))return true;
        Path home=Path.of(System.getProperty("user.home")).toAbsolutePath().normalize();
        if(!root.equals(home)&&file.startsWith(root))
            for(var source:List.copyOf(editor.documents.values()))
                if(source.path!=null&&source.path.startsWith(root)&&source.dirty&&!editor.save(source,false))return true;
        Config c;
        try{c=Files.isRegularFile(settings(root,runner.id()))?config(root,runner.id()):config(root,LanguagePacks.id(d.language));}catch(IOException ex){editor.error(ex);return true;}
        Path cwd;
        try{cwd=c.directory().isBlank()?null:root.resolve(c.directory()).toAbsolutePath().normalize();
            if(cwd!=null&&!Files.isDirectory(cwd))throw new IOException("Run directory does not exist: "+cwd);
        }catch(IOException|InvalidPathException ex){editor.error(new IOException(ex.getMessage(),ex));return true;}
        var request=new ProjectRunner.Request(mode,root,file,LanguagePacks.id(d.language),c.target(),c.arguments(),c.environment(),cwd);
        var job=new Pending(mode,new AtomicBoolean());
        pending=job;
        editor.status.setText("Preparing "+runner.title()+"...");
        editor.actions.get("stopRun").setEnabled(true);
        editor.debugger.updateControls();
        var selected=runner;
        Thread.startVirtualThread(()->{
            Path stage=null;Exception failure=null;
            try{
                ProjectRunner.Plan plan=selected.runner().prepare(request,new ProjectRunner.Tools(){
                    public Path executable(String name)throws IOException{return Runners.executable(name);}
                    public Path pythonInterpreter(Path project,Path source)throws IOException{
                        var choice=PythonInterpreters.resolve(project,source);
                        if(!choice.usable())throw new IOException(choice.problem());
                        return choice.executable();
                    }
                    public boolean cancelled(){return job.cancelled().get();}
                });
                if(!job.cancelled().get())stage=RunnerProcess.stage(plan);
            }catch(Exception ex){failure=ex;}
            Path prepared=stage;Exception error=failure;
            SwingUtilities.invokeLater(()->{
                if(pending!=job){discard(prepared);return;}
                pending=null;
                editor.actions.get("stopRun").setEnabled(false);
                editor.debugger.updateControls();
                if(job.cancelled().get()||!editor.isDisplayable()||!entries(d).contains(selected)||!sameProject(root)||d.dirty||!Objects.equals(file,d.path)){
                    discard(prepared);editor.status.setText("Runner preparation cancelled");return;
                }
                if(error!=null){editor.notifyUser(selected.title()+" failed",Objects.toString(error.getMessage(),error.toString()),true);return;}
                if(prepared==null)return;
                if(editor.terminals.automaticRunBusy()){discard(prepared);editor.notifyUser("Runner not started","Another command is running.",false);return;}
                String title=mode==ProjectRunner.Mode.DEBUG?DEBUG_TITLE+selected.title():mode+" - "+selected.title();
                editor.terminals.execute(root,title,RunnerProcess.command(prepared),Map.of());
            });
        });
        return true;
    }
    private boolean sameProject(Path root){
        try{return root.equals(canonical(editor.projectDirectory()));}
        catch(IOException|RuntimeException ex){return false;}
    }
    private static void discard(Path path){if(path!=null)try{Files.deleteIfExists(path);}catch(IOException ignored){}}
}
