package example.frame;

import ch.framedev.extensions.*;
import java.nio.file.*;
import java.util.*;
import javax.swing.*;
import java.awt.BorderLayout;

/** Independent extension using only the public Frame SDK. No external work runs on activation. */
public final class NotesExtension implements FrameExtension {
    static final ExtensionSetting<Boolean> COUNT_EVENTS=ExtensionSetting.bool("countEvents","Count workspace events",true);
    static final ExtensionSetting<Integer> MAX_LABEL=ExtensionSetting.integer("maxLabel","Maximum label characters",80,20,160);
    private JLabel events;
    private int eventCount;

    public String id(){return "example.frame.notes";}
    public String name(){return "SDK Notes";}
    @Override public void activate(ExtensionContext c)throws Exception{
        c.registerSettingsSchema(new ExtensionSettingsSchema(1,List.of(COUNT_EVENTS,MAX_LABEL),List.of()));
        c.registerCommand(new ExtensionContext.CommandContribution("panel","SDK Notes: Open panel",
                "Show an extension-owned tool panel and workspace event count","Examples",List.of("notes panel"),
                ExtensionContext.ActionContext.any(),Set.of(ExtensionContext.ActionPlacement.MENU),null),()->showPanel(c));
        c.registerCommand(new ExtensionContext.CommandContribution("settings","SDK Notes: Show preferences",
                "Read typed local preferences","Examples",List.of("notes settings"),ExtensionContext.ActionContext.any(),Set.of(),null),
                ()->{try{c.status("SDK Notes label limit: "+c.settingValue(MAX_LABEL));}catch(Exception ex){c.status("SDK Notes preferences unavailable");}});
        c.registerCommand(new ExtensionContext.CommandContribution("language","SDK Notes: Language capabilities",
                "Inspect real current language server capabilities, without inventing support","Examples",List.of("notes language"),
                new ExtensionContext.ActionContext(Set.of("sdknotes"),true,true,false,false),Set.of(),null),()->{
            var document=c.activeDocument();
            document.flatMap(d->c.languageSupport(c.workspaceSnapshot(),d)).ifPresentOrElse(
                    support->c.status("SDK Notes server: "+(support.serverReady()?support.advertised():"not ready")),
                    ()->c.status("SDK Notes context unavailable"));
        });
        c.onWorkspaceEvent(event->{
            try{if(c.settingValue(COUNT_EVENTS)){eventCount++;if(events!=null)events.setText("Workspace events: "+eventCount);}}
            catch(Exception ex){/* Do not expose filesystem paths or data in logs. */}
        });
        c.registerSyntax("""
                name: SDKNotes
                extensions: [sdknotes]
                keywords: [note, task, done]
                comments:
                  line: '#'
                strings: ['"']
                """);
        Path runtime=runtimeJar(c);
        c.registerLanguageServer("sdknotes",javaCommand(NotesLanguageServer.class.getName(),runtime));
        c.registerFormatter("sdknotes","SDK Notes trim trailing whitespace",NotesExtension::format);
        c.registerProjectRunner("sdknotes","SDK Notes checker",EnumSet.of(ProjectRunner.Mode.RUN),runner(runtime));
        c.registerProjectTask("count","SDK Notes: Count open project notes",null,(scope,cancellation)->{
            int count=0;for(var document:scope.documents()){cancellation.checkCancelled();if("sdknotes".equalsIgnoreCase(document.language()))count++;}
            return "Open notes in captured workspace: "+count;
        });
    }
    private void showPanel(ExtensionContext c){
        var panel=new JPanel(new BorderLayout());events=new JLabel("Workspace events: "+eventCount);
        var title=new JLabel("SDK Notes — local example");
        var close=new JButton("Hide panel");close.addActionListener(e->c.hideToolPanel("notes"));
        panel.add(title,BorderLayout.NORTH);panel.add(events,BorderLayout.CENTER);panel.add(close,BorderLayout.SOUTH);
        c.showToolPanel("notes","SDK Notes",panel,ExtensionContext.DockPosition.RIGHT);
    }
    static String format(String text,int tabWidth){
        // Preserve line endings; trim only horizontal trailing spaces (not empty lines or other whitespace).
        return text.replaceAll("[ \\t]+(?=\\r?\\n|\\r|\\z)","");
    }
    static Path codePath()throws Exception{
        return Path.of(NotesExtension.class.getProtectionDomain().getCodeSource().getLocation().toURI());
    }
    static Path runtimeJar(ExtensionContext context)throws Exception{
        Path source=codePath();
        if(Files.isDirectory(source))return source; // In-memory unit test; real builds are JARs.
        if(!Files.isRegularFile(source,LinkOption.NOFOLLOW_LINKS)||Files.size(source)>16*1024*1024)
            throw new java.io.IOException("Expected a bounded ordinary SDK Notes JAR");
        byte[] bytes=Files.readAllBytes(source);
        var digest=java.security.MessageDigest.getInstance("SHA-256");
        String hash=HexFormat.of().formatHex(digest.digest(bytes));
        Path directory=context.dataDirectory(),runtime=directory.resolve("sdk-notes-runtime-"+hash+".jar");
        // Child JVMs must not hold the installed JAR open while Frame unloads it (notably Windows).
        // The copy is private, content-addressed and never executes except via the host's server/runner.
        if(!Files.exists(runtime,LinkOption.NOFOLLOW_LINKS)){
            Path staged=Files.createTempFile(directory,"sdk-notes-runtime-",".tmp");
            try{Files.write(staged,bytes);try{Files.move(staged,runtime);}catch(FileAlreadyExistsException concurrent){/* verify below */}}
            finally{Files.deleteIfExists(staged);}
        }
        if(!Files.isRegularFile(runtime,LinkOption.NOFOLLOW_LINKS)||Files.size(runtime)!=bytes.length
                ||!java.security.MessageDigest.isEqual(digest.digest(Files.readAllBytes(runtime)),digest.digest(bytes)))
            throw new java.io.IOException("Private runtime copy verification failed");
        return runtime;
    }
    static List<String> javaCommand(String main,Path runtime){
        Path javaExecutable=Path.of(System.getProperty("java.home"),"bin",(java.io.File.separatorChar==92?"java.exe":"java"));
        return List.of(javaExecutable.toString(),"-Xmx128m","-cp",runtime.toString(),main);
    }
    static ProjectRunner runner()throws Exception{return runner(codePath());}
    static ProjectRunner runner(Path runtime){
        return new ProjectRunner(){
            @Override public Descriptor descriptor(){return new Descriptor(List.of(
                    new ProjectType("sdknotes","SDK Notes project",List.of("*.sdknotes"))),List.of());}
            @Override public Plan prepare(Request request,Tools tools)throws Exception{
                if(tools.cancelled())throw new InterruptedException();
                if(request.mode()!=Mode.RUN||!request.source().toRealPath().startsWith(request.projectDirectory().toRealPath()))
                    throw new IllegalArgumentException("Select a saved note in the project");
                var args=new ArrayList<>(javaCommand(NotesChecker.class.getName(),runtime));args.add(request.source().toString());
                return new Plan(List.of(new Command(request.projectDirectory(),args,Map.of())));
            }
        };
    }
    @Override public void close(){events=null;}
}