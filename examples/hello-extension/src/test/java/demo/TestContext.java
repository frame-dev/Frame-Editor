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
    String theme, status, inserted, panelId, panelTitle, language, runnerTitle;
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
}
