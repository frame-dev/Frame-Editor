package ch.framedev.ui;

import ch.framedev.editor.LanguageServers.SemanticOperation;
import java.nio.file.*;
import java.util.*;

/** Inventory of meaningful built-in commands. Only one palette entry per canonical action ID. */
final class PaletteCatalog {
    record Entry(String category,String title,String description,String aliases){}
    private static final Map<String,Entry> ENTRIES;
    static{
        var entries=new LinkedHashMap<String,Entry>();
        String category="";
        for(String line:("""
@Files & Workspace
new|New file|Create an untitled editor buffer|untitled create text
open|Open file|Select and open a local file|browse file
folder|Open project folder|Select a directory as the active workspace|open workspace
newJava|New Java project|Open the Java project creation wizard|scaffold maven gradle
save|Save current file|Save the selected editable buffer|write
saveAs|Save file as|Choose a destination for the selected buffer|rename copy file
close|Close current tab|Close the selected tab after checking unsaved changes|close document
closeProject|Close project|Close the active workspace after checking dirty files|close workspace
recent|Recent projects|Choose a recently opened workspace|history open recent
exit|Close Frame Editor|Close the application after checking unsaved changes|quit exit
@Editing
undo|Undo|Undo the latest edit in the active document|revert edit
redo|Redo|Redo the latest undone edit|repeat edit
cut|Cut|Cut selected text to clipboard|remove selection
copy|Copy|Copy selected text to clipboard|copy selection
paste|Paste|Insert clipboard text into the active buffer|clipboard
pasteOrganizeImports|Java: Paste and organize imports|Paste and request Java import organization|smart paste
selectAll|Select all|Select the contents of the active document|mark all
find|Find / replace|Find text in the active document and replace where editable|search in file
complete|Code completion|Request suggestions at the caret|autocomplete intellisense ctrl space
duplicate|Duplicate line or selection|Duplicate the current line or selected text|clone line
syntax|Choose syntax|Select the syntax highlighting for this editor tab|language mode
clearCarets|Clear extra cursors|Return to a single caret|multi cursor
@Navigation
quickOpen|Go to file / Search everywhere|Find files and commands by name in the existing quick picker|quick open search everywhere find file
goLine|Go to line|Jump to a line number in the active document|goto line number
structure|File structure|Open or focus the structure panel|outline symbols
workspaceSymbols|Workspace symbols|Find symbols across the selected workspace|search types classes functions
recentLocations|Recent locations|Choose from previously visited editor locations|location history
back|Navigate back|Return to an earlier editor location|previous location
forward|Navigate forward|Advance to a later editor location|next location
definition|Go to definition|Ask the connected language server for the symbol definition|goto definition jump
declaration|Go to declaration|Ask the language server where the symbol is declared|goto declaration
typeDefinition|Go to type definition|Ask the language server for the symbol type definition|goto type
implementation|Go to implementation|Find implementations supplied by the connected language server|goto implementation
references|Find all references|Find language-server references to the active symbol|find usages
focusBreadcrumbs|Focus file breadcrumbs|Move keyboard focus to file breadcrumbs|path navigation
@Code & Language
renameSymbol|Rename symbol across project|Preview and review semantic rename edits|refactor rename identifier
format|Format document|Format the active writable buffer|beautify pretty print reformat
formatWith|Format document with|Choose a registered formatter where available|choose formatter
formatLanguageServer|Format with language server|Format using the connected server's advertised document formatting|lsp format
quickFix|Quick fixes and imports|Request available language-server fixes for the caret or selection|code action fix problem
parameterInfo|Java: Parameter information|Show Java method signature and parameter hints|signature help
javaSymbolDocumentation|Java: Symbol documentation|Show documentation for the Java symbol|hover documentation
inspectJavaProject|Java: Inspect project|Inspect the Java project using its language server|classpath project details
organizeJavaImports|Java: Organize imports|Request Java import cleanup and organization|sort imports
problems|Problems|Open diagnostics and problem navigation|errors warnings
servers|Language server manager|Manage optional language servers and toolchains|lsp install language support
@Git & Search
git|Git changes|Open repository changes, diffs, branches and history|source control version control scm stage commit
searchProject|Find in project|Search text across the explicitly opened project|find in files ripgrep workspace search
@Run, Build & Test
run|Run current file|Run the selected file using its existing runner|execute
stopRun|Stop selected run|Cancel preparation or stop the selected run process|cancel process
runConfig|Run configurations|Open project run configuration management|launch configuration settings
runProject|Run project|Run the configured project or its detected build system|launch project
build|Maven / Gradle tasks|Choose and execute a project build task|compile package
gradle|Gradle tasks|Configure and execute tasks for the active Gradle project|gradlew
addJars|Add JARs from folder|Review Java libraries to add to the active project|dependencies libraries
refreshDependencies|Refresh Maven / Gradle dependencies|Resolve dependencies for the detected build|reload sync dependencies
forceRefreshDependencies|Force refresh dependencies|Review and rebuild the selected project's dependency cache|repair packages purge
cleanWorkspace|Clean workspace and reindex|Confirm clearing Frame-owned workspace index caches|repair index clean cache
testExplorer|Test Explorer|Discover and manage tests in the active project|junit pytest run tests
@Debug
breakpoint|Toggle breakpoint|Set or remove a Java breakpoint at the caret|debug breakpoint
debug|Debug current file or project|Start a supported debugger session|launch debugger
resume|Resume debugger|Continue the paused debugger|continue
step|Step over|Advance over the current statement|debug next
stepInto|Step into|Enter the next function call|debug step in
stepOut|Step out|Continue until the current function returns|debug return
stopDebug|Stop debugger|Stop the active debugging session|terminate debug
clearBreakpoints|Remove all breakpoints|Clear stored debugger breakpoints|reset breakpoints
@Terminal
terminal|Toggle terminal|Show or hide the terminal dock|console shell
newTerminal|New terminal|Open a terminal at the current working directory|shell command prompt
@Workbench
explorer|Toggle explorer|Show or hide the project explorer|sidebar tree
focusExplorer|Focus project explorer|Move keyboard focus to the explorer tree|focus sidebar
focusEditor|Focus editor|Move keyboard focus to the active text editor|focus document
wrap|Toggle word wrap|Toggle wrapping of long editor lines|line wrap
resetZoom|Reset zoom|Restore the current zoom to its default|font size
splitRight|Split right|Split editor groups horizontally|split editor
splitDown|Split below|Split editor groups vertically|split vertical
unsplit|Merge editor groups|Merge existing split editor groups|unsplit
pinTab|Pin / unpin current tab|Toggle pinning of the selected tab|keep tab
nextTab|Next editor tab|Select the next tab in the current group|switch tab
previousTab|Previous editor tab|Select the previous tab in the current group|switch tab
moveTabLeft|Move tab left|Move selected tab one position left within its pin group|reorder tab
moveTabRight|Move tab right|Move selected tab one position right within its pin group|reorder tab
focusOtherGroup|Focus other editor group|Focus the other populated editor group|switch split
moveOtherGroup|Move current tab to other group|Move the tab to another editor group|move split
rainbow|Rainbow brackets|Toggle colored matching brackets|bracket color
guides|Indent guides|Toggle indentation guides|indent lines
minimap|Minimap|Toggle the editor overview minimap|overview
breadcrumbs|Breadcrumbs|Toggle file breadcrumbs|path bar
@Preview
preview|Toggle live preview|Toggle source and rendered preview when supported|markdown html preview
previewCode|Show source only|Return to the source editor without preview|code mode
previewOnly|Show live preview only|Show the rendered document without source pane|rendered mode
previewSide|Show source and preview side by side|Show both source and live rendered preview|split preview
@Settings & Profiles
settings|Settings|Open editor and profile preference settings|preferences configuration
themes|Themes|Open theme editor and selection|appearance theme
icons|File icons|Choose the file icon theme|icon appearance
config|Show configuration folder|Browse Frame's configuration directory|config files
backToProject|Back to project|Return from configuration browsing to the workspace|return workspace
reload|Reload configuration|Reload persisted editor settings|refresh settings
memorySettings|Memory settings|Open editor runtime memory settings|heap ram jvm
switchProfile|Switch extension profile|Choose another existing profile|profile workspace preferences
@Extensions
extensions|Manage extensions|Review installed extensions and per-profile trust|plugins addons marketplace install disable
browseExtensions|Browse official extensions|Open the official extension catalog|marketplace discover plugins
extensionDeveloperMode|Extension developer mode|Review, test and reload a locally built extension|extension sdk development local jar
checkExtensionUpdates|Check extension updates|Check installed official extensions for verified updates|update extensions adapters
@Help & Status
diagnostics|Diagnostics and status|Open the workbench diagnostic status overview|health troubleshooting
notifications|Notifications|Review editor notifications and pending actions|alerts messages
checkUpdates|Check for editor updates|Open editor update checking and review|upgrade release
whatsNew|What's new|Read release notes and version changes|changelog
""").lines().toList()){
            if(line.isBlank())continue;
            if(line.startsWith("@")){category=line.substring(1);continue;}
            String[] parts=line.split("\\|",-1);
            if(parts.length!=4||entries.putIfAbsent(parts[0],new Entry(category,parts[1],parts[2],parts[3]))!=null)
                throw new IllegalStateException("Invalid palette entry: "+line);
        }
        ENTRIES=Collections.unmodifiableMap(entries);
    }
    static Entry entry(String id){return ENTRIES.get(id);}
    static Set<String> ids(){return ENTRIES.keySet();}
    static Set<String> omitted(){return Set.of("palette","everywhere");}
    static boolean known(String id){return ENTRIES.containsKey(id)||id.startsWith("extension.");}
    static boolean available(Editor editor,String id){
        var d=editor.current();boolean document=d!=null, writable=document&&!d.readOnly()&&d.area.isEditable();
        Path project=editor.selectedProjectDirectory();
        boolean workspace=project!=null&&Files.isDirectory(project);
        if(id.startsWith("extension."))return true; // Existing owner/action guard remains authoritative.
        return switch(id){
            case "save","saveAs","paste","duplicate","complete","format","formatWith" -> writable;
            case "undo" -> writable&&d.area.canUndo();
            case "redo" -> writable&&d.area.canRedo();
            case "copy" -> document&&d.area.getSelectionStart()!=d.area.getSelectionEnd();
            case "cut" -> writable&&d.area.getSelectionStart()!=d.area.getSelectionEnd();
            case "selectAll","find","syntax","close","goLine","structure","focusEditor","pinTab" -> document;
            case "clearCarets" -> writable&&d.area instanceof ch.framedev.syntax.CodeArea code&&code.multiple();
            case "formatLanguageServer" -> writable&&d.path!=null&&semantic(d,SemanticOperation.FORMATTING);
            case "definition" -> semantic(d,SemanticOperation.DEFINITION);
            case "declaration" -> semantic(d,SemanticOperation.DECLARATION);
            case "typeDefinition" -> semantic(d,SemanticOperation.TYPE_DEFINITION);
            case "implementation" -> semantic(d,SemanticOperation.IMPLEMENTATION);
            case "references" -> semantic(d,SemanticOperation.REFERENCES);
            case "renameSymbol" -> writable&&d.path!=null&&semantic(d,SemanticOperation.RENAME);
            case "quickFix","organizeJavaImports" -> writable&&d.path!=null&&semantic(d,SemanticOperation.CODE_ACTION);
            case "pasteOrganizeImports","parameterInfo","javaSymbolDocumentation" -> document&&"java".equalsIgnoreCase(d.language)
                    &&d.server!=null&&d.server.connectionGeneration()>=0&&(id.equals("pasteOrganizeImports")?writable:true);
            case "inspectJavaProject" -> workspace&&document&&"java".equalsIgnoreCase(d.language)&&d.server!=null&&d.server.connectionGeneration()>=0;
            case "closeProject","workspaceSymbols","searchProject","runConfig","addJars","testExplorer","cleanWorkspace" -> workspace;
            case "git" -> workspace&&gitRoot(project);
            case "build","runProject" -> workspace&&projectRunnable(editor,project,d,id);
            case "refreshDependencies","forceRefreshDependencies" -> workspace&&buildProject(project,d);
            case "gradle" -> workspace&&JavaProjects.gradle(project);
            case "back","forward","recentLocations" -> editor.navigation.paletteHistoryAvailable(id);
            case "splitRight","splitDown","unsplit","focusOtherGroup","moveOtherGroup","nextTab","previousTab","moveTabLeft","moveTabRight",
                    "focusBreadcrumbs","preview","previewCode","previewOnly","previewSide" -> editor.views.paletteAvailable(id);
            case "switchProfile" -> editor.paletteProfileAvailable();
            case "checkExtensionUpdates" -> editor.paletteExtensionUpdatesAvailable();
            default -> known(id); // Other commands are global or have authoritative Action enabled state.
        };
    }
    private static boolean semantic(ch.framedev.editor.DocumentTab tab,SemanticOperation operation){
        return tab!=null&&tab.server!=null&&tab.server.supports(operation);
    }
    private static boolean projectRunnable(Editor editor,Path project,ch.framedev.editor.DocumentTab tab,String id){
        var mode=id.equals("build")?ch.framedev.extensions.ProjectRunner.Mode.BUILD:ch.framedev.extensions.ProjectRunner.Mode.RUN;
        return editor.projectRunners.paletteConfiguredSupports(mode)
                .orElseGet(()->editor.projectRunners.supports(mode,tab)||buildProject(project,tab));
    }
    private static boolean buildProject(Path project,ch.framedev.editor.DocumentTab tab){
        Path root=ProjectTools.buildRoot(project,tab==null?null:tab.path);
        return JavaProjects.gradle(root)||Files.isRegularFile(root.resolve("pom.xml"));
    }
    private static boolean gitRoot(Path project){
        for(Path p=project;p!=null;p=p.getParent())if(Files.exists(p.resolve(".git")))return true;
        return false;
    }
}

