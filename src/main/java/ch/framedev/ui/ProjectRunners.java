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
        if(entries(d).isEmpty())return false;
        Path root=editor.projectDirectory();String language=LanguagePacks.id(d.language);
        try{
            Config c=config(root,language);
            var target=new JTextField(c.target(),28);
            var directory=new JTextField(c.directory(),28);
            var args=new JTextArea(String.join("\n",c.arguments()),4,28);
            var env=new JTextArea(c.environment().entrySet().stream().map(e->e.getKey()+"="+e.getValue()).collect(java.util.stream.Collectors.joining("\n")),4,28);
            var content=new JPanel(new GridLayout(0,1,4,4));
            content.add(new JLabel("Optional project target (e.g. CMake executable or .csproj)"));content.add(target);
            content.add(new JLabel("Optional run directory (relative to project or absolute)"));content.add(directory);
            content.add(new JLabel("Program arguments, one per line"));content.add(new JScrollPane(args));
            content.add(new JLabel("Environment NAME=value, one per line (stored locally)"));content.add(new JScrollPane(env));
            Object[] options={"Save runner config","Custom command profiles","Cancel"};
            int option=JOptionPane.showOptionDialog(editor,content,"Extension runner configuration",JOptionPane.DEFAULT_OPTION,
                    JOptionPane.PLAIN_MESSAGE,null,options,options[0]);
            if(option==1)return false;
            if(option!=0)return true;
            var variables=new LinkedHashMap<String,String>();
            for(String line:env.getText().lines().filter(s->!s.isBlank()).toList()){
                int eq=line.indexOf('=');
                if(eq<=0)throw new IOException("Expected NAME=value");
                variables.put(line.substring(0,eq),line.substring(eq+1));
            }
            var next=new Config(target.getText().strip(),args.getText().lines().toList(),variables,directory.getText().strip());
            Path file=settings(root,language);Files.createDirectories(file.getParent());Sessions.write(file,gson.toJson(next));
            editor.status.setText("Runner configuration saved");
        }catch(IOException|RuntimeException ex){editor.error(new IOException(ex.getMessage(),ex));}
        return true;
    }
    boolean start(ProjectRunner.Mode mode,DocumentTab d){
        var choices=entries(d).stream().filter(r->r.modes().contains(mode)).toList();
        if(choices.isEmpty())return false;
        if(pending!=null||editor.terminals.automaticRunBusy()){
            editor.notifyUser("A command is already running","Stop it or wait until it finishes.",false);return true;
        }
        ExtensionHost.RunnerEntry runner=choices.getFirst();
        if(choices.size()>1){
            var selected=JOptionPane.showInputDialog(editor,"Choose project runner","Project runner",JOptionPane.QUESTION_MESSAGE,
                    null,choices.toArray(),runner);
            if(!(selected instanceof ExtensionHost.RunnerEntry r))return true;
            runner=r;
        }
        Path root=editor.projectDirectory(), file=d.path;
        if(d.dirty&&!editor.save(d,false))return true;
        Path home=Path.of(System.getProperty("user.home")).toAbsolutePath().normalize();
        if(!root.equals(home)&&file.startsWith(root))
            for(var source:List.copyOf(editor.documents.values()))
                if(source.path!=null&&source.path.startsWith(root)&&source.dirty&&!editor.save(source,false))return true;
        Config c;
        try{c=config(root,LanguagePacks.id(d.language));}catch(IOException ex){editor.error(ex);return true;}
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
                if(job.cancelled().get()||!editor.isDisplayable()||!entries(d).contains(selected)||!Objects.equals(root,editor.projectDirectory())||d.dirty||!Objects.equals(file,d.path)){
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
    private static void discard(Path path){if(path!=null)try{Files.deleteIfExists(path);}catch(IOException ignored){}}
}
