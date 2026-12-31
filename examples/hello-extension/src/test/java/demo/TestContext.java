package demo;

import ch.framedev.extensions.ExtensionContext;
import ch.framedev.extensions.ProjectRunner;
import java.nio.file.Path;
import java.util.*;
import javax.swing.JComponent;

/** In-memory implementation of the small part of Frame's API used by this example. */
final class TestContext implements ExtensionContext {
    final Map<String,Runnable> commands = new LinkedHashMap<>();
    final Map<String,String> settings = new HashMap<>();
    String theme, syntax, status, inserted, panelId, panelTitle, language, runnerTitle;
    JComponent panel;
    Set<ProjectRunner.Mode> modes;
    ProjectRunner runner;

    @Override public Path projectFolder(){return Path.of(".");}
    @Override public Optional<Path> activeFile(){return Optional.empty();}
    @Override public Optional<String> activeText(){return Optional.empty();}
    @Override public void replaceSelection(String text){inserted=text;}
    @Override public void open(Path path){throw new UnsupportedOperationException();}
    @Override public void status(String message){status=message;}
    @Override public void registerCommand(String id,String title,Runnable action){commands.put(id,action);}
    @Override public void registerTheme(String yaml){theme=yaml;}
    @Override public void registerSyntax(String yaml){syntax=yaml;}
    @Override public void registerLanguageServer(String language,List<String> command){throw new UnsupportedOperationException();}
    @Override public void registerNpmLanguageServer(String language,List<String> command,List<String> packages){throw new UnsupportedOperationException();}
    @Override public void openLanguageExtensions(String language){throw new UnsupportedOperationException();}
    @Override public Optional<String> readSetting(String key){return Optional.ofNullable(settings.get(key));}
    @Override public void writeSetting(String key,String value){settings.put(key,value);}
    @Override public void showRightToolPanel(String id,String title,JComponent panel){
        panelId=id;panelTitle=title;this.panel=panel;
    }
    @Override public void registerProjectRunner(String language,String title,Set<ProjectRunner.Mode> modes,ProjectRunner runner){
        this.language=language;runnerTitle=title;this.modes=Set.copyOf(modes);this.runner=runner;
    }
    final Map<String,ch.framedev.extensions.ExtensionSetting<?>> schemas=new LinkedHashMap<>();
    final Map<String,String> structuredValues=new HashMap<>();
    @Override public void registerSetting(ch.framedev.extensions.ExtensionSetting<?> schema){schemas.put(schema.id(),schema);}
    @Override public <T>T settingValue(ch.framedev.extensions.ExtensionSetting<T> schema){
        if(schemas.get(schema.id())!=schema)throw new IllegalArgumentException("Unregistered schema");
        var saved=structuredValues.get(schema.id()); return saved==null?schema.defaultValue():schema.parse(saved);
    }
    String actionGroup;javax.swing.Icon actionIcon;
    @Override public void registerWorkbenchAction(String id,String title,Set<ExtensionContext.ActionPlacement> placements,String shortcut,String group,javax.swing.Icon icon,Runnable action){
        actionGroup=group;actionIcon=icon;registerWorkbenchAction(id,title,placements,shortcut,action);
    }
    String consoleId;
    final FakeConsole console=new FakeConsole();
    @Override public ch.framedev.extensions.ExtensionConsole openConsole(String id,String title){consoleId=id;return console;}
    static final class FakeConsole implements ch.framedev.extensions.ExtensionConsole {
        String status;final StringBuilder output=new StringBuilder();java.util.function.Consumer<String> listener;boolean closed;
        public void append(String text){output.append(text);}
        public void status(String text){status=text;}
        public void progress(int percent,String text){}
        public AutoCloseable onInput(java.util.function.Consumer<String> callback){listener=callback;return ()->listener=null;}
        public java.util.concurrent.CompletableFuture<Integer> launch(ProcessSpec spec){throw new UnsupportedOperationException();}
        public boolean sendInput(String text){return false;}
        public void stop(){}
        public boolean running(){return false;}
        public void close(){closed=true;listener=null;}
    }
    ExtensionContext.DockPosition panelPosition,consolePosition;
    Set<ExtensionContext.ActionPlacement> actionPlacements;
    java.util.function.Consumer<ExtensionContext.WorkspaceEvent> workspaceListener;
    @Override public void showToolPanel(String id,String title,JComponent panel,ExtensionContext.DockPosition position){
        showRightToolPanel(id,title,panel);panelPosition=position;
    }
    @Override public void registerWorkbenchAction(String id,String title,Set<ExtensionContext.ActionPlacement> placements,String shortcut,Runnable action){
        actionPlacements=Set.copyOf(placements);registerCommand(id,title,action);
    }
    @Override public void onWorkspaceEvent(java.util.function.Consumer<ExtensionContext.WorkspaceEvent> listener){workspaceListener=listener;}
    @Override public ch.framedev.extensions.ExtensionConsole openConsole(String id,String title,ExtensionContext.DockPosition position){
        consolePosition=position;return openConsole(id,title);
    }
}