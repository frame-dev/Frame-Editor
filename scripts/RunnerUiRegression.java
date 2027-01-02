package ch.framedev.ui;
import ch.framedev.config.Yaml;
import ch.framedev.extensions.ProjectRunner;
import java.nio.file.*;
import java.util.*;
import javax.swing.*;
import java.awt.Component;
import java.awt.Container;
import java.awt.Window;
import java.security.MessageDigest;
/** Actual packaged runner UI smoke. Run in a disposable home with real extension JARs and a .NET SDK. */
public class RunnerUiRegression {
 static void check(boolean ok,String msg){if(!ok)throw new AssertionError(msg);}
 static <T> List<T> find(Component component,Class<T> type){
   var result=new ArrayList<T>();
   if(type.isInstance(component))result.add(type.cast(component));
   if(component instanceof Container c)for(Component child:c.getComponents())result.addAll(find(child,type));
   return result;
 }
 public static void main(String[] args){
   try{run(args);System.exit(0);}catch(Throwable failure){failure.printStackTrace();System.exit(1);}
 }
 private static void run(String[] args)throws Exception{
   if(args.length!=1)throw new IllegalArgumentException("Pass the packaged extension directory");
   if(java.awt.GraphicsEnvironment.isHeadless())throw new IllegalStateException("Graphical desktop required");
   Yaml.install();
   Path ext=Files.createDirectories(Yaml.HOME.resolve("extensions")); var enabled=new StringBuilder();
   for(String name:List.of("frame-python-lsp.jar","frame-cpp-lsp.jar","frame-csharp-lsp.jar")){
     Path file=Files.copy(Path.of(args[0]).resolve(name),ext.resolve(name));
     enabled.append(name).append("\t").append(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file)))).append("\n");
   }
   Files.writeString(ext.resolve("enabled.txt"),enabled);
   Path root=Files.createTempDirectory("frame-runner-ui-project-").toRealPath();
   Path cs=Files.writeString(root.resolve("Program.cs"),"System.IO.File.WriteAllText(\"marker.txt\",\"verified\");\n");
   var sdk=ch.framedev.config.Platform.process(List.of(ch.framedev.config.Runners.executable("dotnet").toString(),"--version")).redirectErrorStream(true).start();
   String version=new String(sdk.getInputStream().readAllBytes()).strip();
   check(sdk.waitFor()==0,".NET SDK missing");
   String major=version.split("\\.")[0];
   Files.writeString(root.resolve("Probe.csproj"),"<Project Sdk=\"Microsoft.NET.Sdk\"><PropertyGroup><OutputType>Exe</OutputType><TargetFramework>net"+major+".0</TargetFramework></PropertyGroup></Project>");
   Path readme=Files.writeString(root.resolve("README.md"),"# Runner fixture");
   var ref=new java.util.concurrent.atomic.AtomicReference<Editor>();
   var failure=new java.util.concurrent.atomic.AtomicReference<Throwable>();
   try{
   SwingUtilities.invokeAndWait(()->{
    try{
     Editor e=new Editor(new String[]{root.toString()});ref.set(e);
     e.setVisible(true);
     e.open(readme);
     check(e.allExtensionRunners().size()>=3,"Missing registered runners");
     check(e.extensionRunners("markdown").isEmpty(),"README unexpectedly has a runner");
     var timer=new javax.swing.Timer(100,event->{
       for(Window w:e.getOwnedWindows())if(w instanceof JDialog dialog&&dialog.isShowing()&&dialog.getTitle().equals("Extension runner configuration")){
        try{
          var runner=find(dialog,JComboBox.class).getFirst();
          var names=new ArrayList<String>(); for(int i=0;i<runner.getItemCount();i++){Object item=runner.getItemAt(i);names.add(item.toString());if(item.toString().equals(".NET"))runner.setSelectedIndex(i);}
          System.out.println("Installed runners="+names);
          check(names.containsAll(List.of("Python","C++ / CMake",".NET")),"Installed runner selector missing entries");
          find(dialog,JTextField.class).getFirst().setText(cs.toString());
          find(dialog,JButton.class).stream().filter(b->b.getText().equals("Save runner config")).findFirst().orElseThrow().doClick();
        }catch(Throwable err){failure.set(err);dialog.dispose();}
       }
     });
     var timeout=new javax.swing.Timer(10000,event->{failure.set(new AssertionError("Run configurations dialog not handled"));for(Window w:e.getOwnedWindows())if(w instanceof JDialog dialog&&dialog.isShowing())dialog.dispose();});timeout.setRepeats(false);
     timeout.start();timer.start();e.actions.get("runConfig").actionPerformed(null);timer.stop();timeout.stop();
     check(failure.get()==null,"Modal failed "+failure.get());
     check(e.current().path.equals(cs),"Configured source did not open");
     check(e.actions.get("run").isEnabled(),"C# Run action not enabled");
     e.open(readme);
     check(e.actions.get("run").isEnabled(),"Configured project Run not enabled on README");
     e.actions.get("run").actionPerformed(null);
    }catch(Exception ex){throw new RuntimeException(ex);}
   });
     for(int i=0;i<300&&!Files.isRegularFile(root.resolve("marker.txt"));i++)Thread.sleep(100);
     check(Files.isRegularFile(root.resolve("marker.txt")),"Project runner did not execute C# source");
     check(Files.readString(root.resolve("marker.txt")).equals("verified"),"Wrong C# project output");
     System.out.println("ACTUAL C# TOOLBAR RUN FROM README VERIFIED");
     var registered=new java.util.concurrent.FutureTask<ProjectRunner>(() -> ref.get().extensionRunners("csharp").getFirst().runner());
     SwingUtilities.invokeAndWait(registered);
     var managedTools=new ProjectRunner.Tools(){
       public Path executable(String name)throws java.io.IOException{
         if(name.equals("netcoredbg"))throw new NoSuchFileException(name);
         return ch.framedev.config.Runners.executable(name);
       }
       public Path pythonInterpreter(Path project,Path source)throws java.io.IOException{throw new java.io.IOException("Not a Python project");}
       public boolean cancelled(){return false;}
     };
     var debugRequest=new ProjectRunner.Request(ProjectRunner.Mode.DEBUG,root,cs,"csharp","",List.of(),Map.of(),null);
     var debugPlan=registered.get().prepare(debugRequest,managedTools);
     Path debugger=Path.of(debugPlan.commands().getLast().arguments().getFirst());
     check(Files.isExecutable(debugger)&&debugger.startsWith(ch.framedev.config.ManagedToolDownloads.toolsRoot()),"Missing verified managed debugger");
     var second=registered.get().prepare(debugRequest,managedTools);
     check(second.commands().getLast().arguments().getFirst().equals(debugger.toString()),"Managed debugger not reused");
     var versionCheck=ch.framedev.config.Platform.process(List.of(debugger.toString(),"--version")).redirectErrorStream(true).start();
     check(versionCheck.waitFor(20,java.util.concurrent.TimeUnit.SECONDS),"Debugger version probe timed out");
     String debuggerVersion=new String(versionCheck.getInputStream().readAllBytes());
     check(versionCheck.exitValue()==0&&(debuggerVersion.contains("3.2.0")||debuggerVersion.contains("3.1.3")),"Managed debugger start failed: "+debuggerVersion);
     System.out.println("VERIFIED AUTOMATIC MANAGED NETCOREDBG INSTALL AND REUSE: "+debuggerVersion.strip());
     Files.delete(root.resolve("marker.txt"));
     SwingUtilities.invokeAndWait(()->{
        var e=ref.get();e.open(readme);
        // Disable the selected real extension without deleting the persisted selection.
        try{
          var field=Editor.class.getDeclaredField("extensions");field.setAccessible(true);
          ((ExtensionHost)field.get(e)).disableExtension("frame-csharp-lsp.jar");
          check(e.extensionRunners("csharp").isEmpty(),"Disabled runner still registered");
          e.actions.get("runProject").actionPerformed(null);
          check(e.notifications.history().stream().anyMatch(n->n.title().equals("Configured project runner unavailable")),
            "Disabled configured runner didn't produce explicit warning");
        }catch(Exception ex){throw new RuntimeException(ex);}
     });
     Thread.sleep(500);
     check(!Files.exists(root.resolve("marker.txt")),"Disabled runner unexpectedly ran");
   }finally{if(ref.get()!=null)SwingUtilities.invokeAndWait(()->ref.get().dispose());}
 }
}
