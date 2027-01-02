package ch.framedev.ui;

import ch.framedev.config.ProfilePreferences;
import ch.framedev.config.Config;

import static ch.framedev.config.InterfaceScale.px;

import ch.framedev.config.Yaml;
import ch.framedev.extensions.*;
import ch.framedev.syntax.Language;
import javax.swing.*;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.io.IOException;
import java.net.URLClassLoader;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.jar.JarFile;

/** Explicit opt-in loader. Java extensions are trusted local code, not sandboxed scripts. */
final class ExtensionHost implements AutoCloseable {
    private final Editor editor;
    private final InlineSuggestions inlineSuggestions;
    private final ExtensionPresentation presentation;
    private final Path directory;
    private ExtensionProfiles profiles;
    private boolean updateRunning,closed;
    private long lastUpdateCheck;
    private final ExtensionDeveloperMode developer=new ExtensionDeveloperMode();
    private final Map<String, String> trustedLoaded = new LinkedHashMap<>();
    private final Map<String, String> failedHashes = new LinkedHashMap<>();
    private final Map<String, String> activationFailures = new LinkedHashMap<>();
    JComponent presentationStatus(){return presentation.statusComponent();}
    String diagnosticState(){return loaded.size()+" active; "+activationFailures.size()+" activation failures"+(updateRunning?"; update in progress":"");}
    private Map<String,List<String>> languageTarget;
    private Map<String,Language> syntaxTarget;
    private final Map<String,Language> contributedSyntax = new LinkedHashMap<>();
    private final Map<String,Map<String,Language>> syntaxByJar = new LinkedHashMap<>();
    private final Map<String,List<String>> contributedCommands = new LinkedHashMap<>();
    private final Map<String, Loaded> loaded = new LinkedHashMap<>();
    private final Map<String,Map<String,List<String>>> languages = new LinkedHashMap<>();
    private final Map<String,Map<String,List<String>>> npmInstallers = new LinkedHashMap<>();
    private final Map<String,Map<String,List<ExtensionContext.ManagedArtifact>>> nativeInstallers = new LinkedHashMap<>();
    record FormatterEntry(String language, String title, ExtensionContext.Formatter formatter) {}
    record RunnerEntry(String id,String language,String title,Set<ProjectRunner.Mode> modes,ProjectRunner runner,boolean testOnly) {
        @Override public String toString(){return title;}
    }
    private final Map<String,List<RunnerEntry>> runners = new LinkedHashMap<>();
    List<RunnerEntry> allLaunchers(){return runners.values().stream().flatMap(List::stream).toList();}
    List<RunnerEntry> allRunners(){return allLaunchers().stream().filter(r->!r.testOnly()).toList();}
    List<RunnerEntry> runners(String language){return allRunners().stream().filter(r->r.language().equalsIgnoreCase(language)).toList();}
    List<RunnerEntry> testRunners(String language){return allLaunchers().stream().filter(r->r.testOnly()&&r.language().equalsIgnoreCase(language)).toList();}
    private final Map<String,List<ExtensionSettings.Owner>> settingOwners = new LinkedHashMap<>();
    private final Map<String,List<ExtensionContext.SnippetContribution>> snippetOwners=new LinkedHashMap<>();
    private final Map<String,java.util.function.BooleanSupplier> contextualActions=new LinkedHashMap<>();
    private static String languageId(String lang){return ch.framedev.config.LanguagePacks.id(lang);}
    private boolean eligible(ExtensionContext.ActionContext scope){
        var d=editor.current();Path project=editor.selectedProjectDirectory();
        if(scope.projectRequired()&&project==null)return false;
        if(scope.projectDocument()&&(d==null||!ExtensionWork.within(project,d.path)))return false;
        if(scope.writableDocument()&&(d==null||d.readOnly()||!d.area.isEditable()))return false;
        if(scope.selectionRequired()&&(d==null||d.area.getSelectionStart()==d.area.getSelectionEnd()))return false;
        return scope.languages().isEmpty()||d!=null&&d.language!=null&&scope.languages().stream().anyMatch(lang->languageId(lang).equals(languageId(d.language)));
    }
    void refreshContextActions(){
        contextualActions.forEach((id,predicate)->{
            var action=editor.actions.get(id);if(action!=null)action.setEnabled(predicate.getAsBoolean());
        });
    }
    private static ch.framedev.config.Completions.SnippetOptions snippetOptions(ExtensionContext.SnippetContribution snippet){
        return new ch.framedev.config.Completions.SnippetOptions(ch.framedev.config.Completions.SnippetFormat.valueOf(snippet.style().name()),snippet.relativeIndent());
    }
    ch.framedev.config.Completions.Vocabulary snippetVocabulary(ch.framedev.editor.DocumentTab tab,ch.framedev.config.Completions.Vocabulary base){
        if(tab.readOnly()||tab.language==null||snippetOwners.isEmpty())return base;
        var snippets=new TreeMap<>(base.snippets());var options=new HashMap<>(base.snippetOptions());
        var used=new HashSet<String>();snippets.keySet().forEach(trigger->used.add(trigger.toLowerCase(Locale.ROOT)));
        for(var owned:snippetOwners.values())for(var item:owned){
            if(languageId(item.language()).equals(languageId(tab.language))&&used.add(item.trigger().toLowerCase(Locale.ROOT))){
                snippets.put(item.trigger(),item.body());options.put(item.trigger(),snippetOptions(item));
            }
        }
        return new ch.framedev.config.Completions.Vocabulary(base.words(),Map.copyOf(snippets),base.members(),Map.copyOf(options));
    }
    private static void validateContribution(String title,String content){
        if(title==null||title.isBlank()||title.length()>120||title.chars().anyMatch(Character::isISOControl))
            throw new IllegalArgumentException("Invalid contribution title");
        if(content==null||content.isEmpty()||content.length()>65_536||content.indexOf(0)>=0)
            throw new IllegalArgumentException("Invalid contribution text");
    }
    private ExtensionContext.LanguageSupport languageSupport(ch.framedev.editor.DocumentTab tab){
        var advertised=EnumSet.noneOf(ExtensionContext.LanguageFeature.class);
        var local=EnumSet.noneOf(ExtensionContext.LanguageFeature.class);
        var contributed=EnumSet.noneOf(ExtensionContext.LanguageFeature.class);
        var server=tab.server;
        if(server!=null)for(var feature:server.advertisedOperations())
            advertised.add(ExtensionContext.LanguageFeature.valueOf(feature.name().equals("CODE_ACTION")?"CODE_ACTIONS":feature.name()));
        boolean writable=!tab.readOnly()&&tab.area.isEditable();
        local.add(ExtensionContext.LanguageFeature.DOCUMENT_SYMBOLS); // Existing lexical outline fallback.
        if(writable){local.add(ExtensionContext.LanguageFeature.COMPLETION);local.add(ExtensionContext.LanguageFeature.FORMATTING);}
        if(editor.selectedProjectDirectory()!=null){
            local.add(ExtensionContext.LanguageFeature.WORKSPACE_SYMBOLS);
            local.add(ExtensionContext.LanguageFeature.TEST_EXPLORER);
        }
        boolean diagnostics=server!=null&&server.diagnosticsObserved(tab.area.getText());
        if(diagnostics)local.add(ExtensionContext.LanguageFeature.DIAGNOSTICS);
        String lang=languageId(tab.language);
        if(writable&&!formatters(tab.language).isEmpty())contributed.add(ExtensionContext.LanguageFeature.FORMATTING);
        if(writable&&tab.path!=null){
            for(var runner:runners(lang))for(var mode:runner.modes())contributed.add(ExtensionContext.LanguageFeature.valueOf(mode.name()));
            if(ExtensionWork.within(editor.selectedProjectDirectory(),tab.path)&&!testRunners(lang).isEmpty())
                contributed.add(ExtensionContext.LanguageFeature.TEST_RUN);
            if(tab==editor.current()){
                if(editor.actions.get("run").isEnabled())local.add(ExtensionContext.LanguageFeature.RUN);
                if(PaletteCatalog.available(editor,"build"))local.add(ExtensionContext.LanguageFeature.BUILD);
                if(editor.actions.get("debug").isEnabled()&&"text/java".equals(tab.area.getSyntaxEditingStyle()))local.add(ExtensionContext.LanguageFeature.DEBUG);
            }
        }
        return new ExtensionContext.LanguageSupport(tab.language,Optional.ofNullable(server).map(s->s.serverName()),
                server!=null&&server.connectionGeneration()>=0,advertised,local,contributed,diagnostics);
    }
    private record ConfigurationEntry(String id,String ownerName,String title,ExtensionContext.ConfigurationFactory factory) {}
    private record ConfigurationKey(String jar,String id) {}
    private record ConfigurationWindow(JDialog dialog,ExtensionContext.ConfigurationPage page) {}
    private final Map<String,List<ConfigurationEntry>> configurationOwners = new LinkedHashMap<>();
    private final Map<ConfigurationKey,ConfigurationWindow> configurationWindows = new LinkedHashMap<>();
    private final Set<ConfigurationKey> openingConfigurations = new HashSet<>();
    private final Map<String,List<FormatterEntry>> formatters = new LinkedHashMap<>();
    List<FormatterEntry> formatters(String language) { return formatters.values().stream().flatMap(List::stream).filter(f -> f.language().equalsIgnoreCase(language)).toList(); }
    private record Loaded(URLClassLoader loader,Path runtimeSnapshot, Lifetime lifetime, List<FrameExtension> plugins, List<String> actions, List<ProvisionTask> provisioners, Map<String,String> panels, Map<String,ExtensionConsolePanel> consoles,List<Runnable> enableActions) {}
    private final Map<String,List<java.util.function.Consumer<ExtensionContext.WorkspaceEvent>>> workbenchEvents=new LinkedHashMap<>();
    private Path eventProject,eventFile;
    private long workGeneration;
    private final Map<String,List<java.util.function.BiConsumer<ExtensionContext.DocumentEventType,ch.framedev.editor.DocumentTab>>> documentEvents=new LinkedHashMap<>();
    private final Map<ch.framedev.editor.DocumentTab,Long> pendingChanges=new IdentityHashMap<>();
    private void invalidateWork(){
        workGeneration++;pendingChanges.clear();presentation.scopeChanged();editor.projectRunners.invalidateTestScope();
        for(var entry:loaded.values())entry.lifetime().cancelTasks();
        refreshContextActions();
    }
    void documentEvent(ExtensionContext.DocumentEventType type,ch.framedev.editor.DocumentTab tab){
        if(type==ExtensionContext.DocumentEventType.CHANGED||type==ExtensionContext.DocumentEventType.CLOSED||type==ExtensionContext.DocumentEventType.SAVED)presentation.documentInvalidated(tab);
        if(documentEvents.isEmpty())return;
        // Coalesce edit bursts; no document contents are copied into event queues.
        if(type==ExtensionContext.DocumentEventType.CHANGED){
            if(pendingChanges.put(tab,workGeneration)!=null)return;
        }
        var listeners=documentEvents.values().stream().flatMap(List::stream).toList();
        long generation=workGeneration;
        SwingUtilities.invokeLater(()->{
            if(type==ExtensionContext.DocumentEventType.CHANGED && !pendingChanges.remove(tab,generation))return;
            if(generation!=workGeneration)return;
            if(type!=ExtensionContext.DocumentEventType.CLOSED&&!editor.documents.containsValue(tab))return;
            listeners.forEach(listener->listener.accept(type,tab));
        });
    }
    void workspaceChanged(){
        inlineSuggestions.workspaceChanged();
        Path project=editor.selectedProjectDirectory(),file=editor.current()==null?null:editor.current().path;
        var events=new ArrayList<ExtensionContext.WorkspaceEvent>();
        if(!Objects.equals(eventProject,project))invalidateWork();
        if(!Objects.equals(eventProject,project))events.add(new ExtensionContext.WorkspaceEvent(ExtensionContext.WorkspaceEventType.PROJECT_CHANGED,project,file));
        if(!Objects.equals(eventFile,file))events.add(new ExtensionContext.WorkspaceEvent(ExtensionContext.WorkspaceEventType.ACTIVE_FILE_CHANGED,project,file));
        eventProject=project;eventFile=file;
        dispatchWorkspaceEvents(events);
    }
    void fileEvent(ExtensionContext.WorkspaceEventType type,Path file){
        if(file==null)return;
        dispatchWorkspaceEvents(List.of(new ExtensionContext.WorkspaceEvent(type,editor.selectedProjectDirectory(),
                editor.current()==null?null:editor.current().path,file)));
    }
    private void dispatchWorkspaceEvents(List<ExtensionContext.WorkspaceEvent> events){
        if(!events.isEmpty()){
            var listeners=workbenchEvents.values().stream().flatMap(List::stream).toList();
            long generation=workGeneration;
            if(!listeners.isEmpty())SwingUtilities.invokeLater(()->events.forEach(event->{
                if(generation==workGeneration)listeners.forEach(listener->{if(generation==workGeneration)listener.accept(event);});
            }));
        }
    }
    private static final class ProvisionTask {
        final String id,title;
        final ExtensionContext.Provisioner callback;
        boolean attempted,running;
        ProvisionTask(String id,String title,ExtensionContext.Provisioner callback){this.id=id;this.title=title;this.callback=callback;}
    }
    private record ThemeContribution(Path path, ch.framedev.theme.Theme theme) {}
    private static final class Lifetime {
        private volatile boolean live = true;
        private boolean initializing = true;
        void check() {
            if (!live) throw new IllegalStateException("Extension no longer active");
        }
        private final Set<ExtensionWork.Task<?>> tasks = new HashSet<>();
        synchronized void add(ExtensionWork.Task<?> task) {
            check(); if(tasks.size()>=8)throw new IllegalStateException("Maximum 8 pending extension tasks");
            tasks.add(task);
        }
        synchronized void remove(ExtensionWork.Task<?> task){tasks.remove(task);}
        synchronized void cancelTasks(){for(var task:List.copyOf(tasks))task.cancel();}
        void stop() { live = false; cancelTasks(); }
    }
    private static final java.util.logging.Logger LOG = java.util.logging.Logger.getLogger(ExtensionHost.class.getName());

    // ServiceLoader may wrap a provider's constructor error. Never swallow fatal VM failures.
    @SuppressWarnings("removal")
    private static void rethrowFatal(Throwable error) {
        var seen = Collections.newSetFromMap(new IdentityHashMap<Throwable,Boolean>());
        for (Throwable cause = error; cause != null && seen.add(cause); cause = cause.getCause()) {
            if (cause instanceof VirtualMachineError fatal) throw fatal;
            if (cause instanceof ThreadDeath terminated) throw terminated;

        }
    }

    private static String failureMessage(Throwable error) {
        return error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage();
    }
    private static final String PROVIDERS = "META-INF/services/ch.framedev.extensions.FrameExtension";

    ExtensionHost(Editor editor) { this(editor, Yaml.HOME.resolve("extensions")); }
    ExtensionHost(Editor editor, Path directory) { this.editor = editor; this.directory = directory;this.inlineSuggestions=new InlineSuggestions(editor);this.presentation=new ExtensionPresentation(editor); }
    // Load the active profile before the editor's first Config reload; startup
    // does not need a second theme/LSP initialization for profile overrides.
    void prepareProfiles() {
        if(profiles!=null)return;
        try{profiles=ExtensionProfiles.open(directory);}catch(IOException ignored){/* start retries and reports the error */}
    }

    Config effectiveConfig(Config shared) {
        if(profiles==null)return shared;
        try{return shared.withProfilePreferences(editor.actions.keySet(),profiles.preferences());}
        catch(IOException|RuntimeException invalid){
            SwingUtilities.invokeLater(()->editor.notifyUser("Profile preferences unavailable",
                    "Using shared settings: "+Objects.toString(invalid.getMessage(),invalid.getClass().getSimpleName()),true,
                    "Settings",()->editor.actions.get("settings").actionPerformed(null)));
            return shared;
        }
    }

    void start() {
        try {
            boolean loadedLate=profiles==null;
            if(loadedLate)profiles = ExtensionProfiles.open(directory);
            reconcile();
            if(loadedLate&&!profiles.preferences().isEmpty())editor.reload();
            checkOfficialUpdates(false);
        } catch (IOException ex) {
            editor.notifyUser("Extension profiles unavailable", Objects.toString(ex.getMessage(), ex.toString()), true, "Extensions", this::show);
        }
    }

    void checkOfficialUpdates(boolean manual){checkOfficialUpdates(manual,()->OfficialExtensionUpdates.catalog(directory));}
    void checkOfficialUpdates(boolean manual,OfficialExtensionBrowser.Catalog source){
        if(closed||profiles==null)return;
        if(manual){reconcile();OfficialExtensionBrowser.show(editor,this,directory,()->{});return;}
        if(updateRunning||!Boolean.TRUE.equals(editor.config.settings.data().getOrDefault("autoUpdateExtensions",true))
                ||System.currentTimeMillis()-lastUpdateCheck<86400000L)return;
        boolean candidates;
        try(var paths=Files.list(directory)){candidates=paths.anyMatch(p->Files.isRegularFile(p,LinkOption.NOFOLLOW_LINKS)&&OfficialExtensionUpdates.officialName(p.getFileName().toString()));}
        catch(IOException error){return;}
        if(!candidates)return;
        updateRunning=true;lastUpdateCheck=System.currentTimeMillis();
        Thread.startVirtualThread(()->{
            List<String> available=List.of();
            try{
                var catalog=source.load();
                try{OfficialExtensionHistory.saveCatalog(directory,catalog);}catch(IOException ignored){}
                var inventory=OfficialExtensionBrowser.installedSnapshot(directory);
                available=catalog.stream().filter(entry->OfficialExtensionBrowser.newerRelease(entry,inventory.getOrDefault(entry.metadata().id(),List.of())))
                        .map(entry->entry.metadata().id()+" "+entry.metadata().version()).toList();
            }catch(Exception ignored){/* Offline checks must not modify installed artifacts or trust. */}
            var result=available;
            SwingUtilities.invokeLater(()->{
                updateRunning=false;
                if(!closed&&!result.isEmpty())editor.notifyUser("Official extension versions available",String.join("\n",result)+"\nReview exact published versions before changing installed extensions.",false,"Review",()->checkOfficialUpdates(true));
            });
        });
    }

    private static void discardStage(Path stage){
        try{Files.deleteIfExists(stage);}catch(IOException ex){LOG.log(java.util.logging.Level.WARNING,"Could not clean extension update stage",ex);}
    }

    private void adoptOfficialExtension(String name,Runnable refresh){
        if(updateRunning){editor.notifyUser("Extension update in progress","Wait for the existing extension update to finish.",false);return;}
        try{
            if(!OfficialExtensionUpdates.canAdopt(directory,name)){
                editor.notifyUser("Official replacement unavailable","Select one installed legacy official-named JAR without metadata (no duplicates). Custom extensions are not replaced.",false);return;
            }
            String approvedHash=digest(directory.resolve(name));
            if(JOptionPane.showConfirmDialog(editor,"Replace "+name+" with a verified compatible official Frame release?\n"
                    +"The existing local JAR will be replaced after verification. Matching trusted profile entries will be updated; disabled profiles and extension settings remain unchanged.\n"
                    +"Only continue if you intend to replace this local adapter.",
                    "Replace with official release",JOptionPane.YES_NO_OPTION,JOptionPane.WARNING_MESSAGE)!=JOptionPane.YES_OPTION)return;
            updateRunning=true;
            editor.status.setText("Checking verified official replacement...");
            Thread.startVirtualThread(()->{
                OfficialExtensionUpdates.Staged staged=null;Exception failure=null;
                try{staged=OfficialExtensionUpdates.adopt(directory,name,approvedHash);}catch(Exception error){failure=error;}
                var result=staged;var problem=failure;
                SwingUtilities.invokeLater(()->{
                    updateRunning=false;
                    try{
                        if(closed)return;
                        if(problem!=null)throw problem;
                        if(!OfficialExtensionUpdates.canAdopt(directory,name))throw new IOException("Legacy extension changed while checking replacement");
                        applyOfficialUpdate(result);
                        editor.notifyUser("Official extension installed",name+" can now receive reviewed official updates.",false,"Extensions",this::show);
                    }catch(Exception error){editor.notifyUser("Official replacement failed",failureMessage(error),true);}
                    finally{if(result!=null)discardStage(result.file());refresh.run();}
                });
            });
        }catch(IOException error){editor.error(error);}
    }
    void applyOfficialUpdate(OfficialExtensionUpdates.Staged staged)throws Exception{applyOfficialReplacement(staged,false);}
    void applyOfficialReplacement(OfficialExtensionUpdates.Staged staged,boolean allowRollback)throws Exception{
        if(closed||profiles==null)throw new IOException("Extension profiles unavailable");profiles.requireCurrent();
        var update=staged.update();String name=update.name();
        if(!OfficialExtensionUpdates.officialName(name))throw new IOException("Not an official extension artifact");
        Path current=directory.resolve(name);
        if(!matchesOrdinaryFile(current,update.oldHash()))throw new IOException("Installed extension changed while checking updates");
        OfficialExtensionUpdates.verify(staged.file(),update.asset().hash());
        if(!OfficialExtensionUpdates.compatibleReplacement(current,staged.file(),update.asset(),allowRollback))throw new IOException("Extension update is incompatible or identity/version does not match");
        Path backup=Files.createTempFile(directory,".official-backup-",".tmp");Path privateStage=null;
        Set<String> migrated=Set.of();boolean retainBackup=false,replaced=false;
        boolean activeTrusted=update.oldHash().equals(enabled().get(name)),wasLoaded=loaded.containsKey(name);
        try{
            Path staging=Files.createTempDirectory(directory,".official-publish-");privateStage=staging.resolve(name);ExtensionArtifact.copyVerified(staged.file(),privateStage,update.asset().hash());
            if(!OfficialExtensionUpdates.compatibleReplacement(current,privateStage,update.asset(),allowRollback))throw new IOException("Verified replacement metadata changed");
            Files.copy(current,backup,StandardCopyOption.REPLACE_EXISTING,LinkOption.NOFOLLOW_LINKS);
            if(!matchesOrdinaryFile(backup,update.oldHash()))throw new IOException("Installed extension changed during backup");
            unload(name);
            // Extension shutdown may execute provider code; another window may also
            // replace files. Revalidate both paths after unloading, before replacement.
            if(!matchesOrdinaryFile(current,update.oldHash()))throw new IOException("Installed extension changed during shutdown");
            OfficialExtensionUpdates.verify(staged.file(),update.asset().hash());
            profiles.requireCurrent();if(!installedByIdentity(OfficialExtensionUpdates.identity(name)).equals(List.of(name)))throw new IOException("Installed extension identity changed during review");OfficialExtensionUpdates.verify(privateStage,update.asset().hash());
            replaceFile(privateStage,current);replaced=true;
            if(!matchesOrdinaryFile(current,update.asset().hash()))throw new IOException("Installed replacement path changed");
            migrated=profiles.replaceVerifiedDigest(name,update.oldHash(),update.asset().hash(),null);
            failedHashes.remove(name);activationFailures.remove(name);reconcile();
            if(activeTrusted&&!loaded.containsKey(name))throw new IOException("Updated extension failed activation");
        }catch(Exception failure){
            try{
                if(replaced){
                    unload(name);
                    if(!matchesOrdinaryFile(current,update.asset().hash()))
                        throw new IOException("Installed path changed during update; refusing to overwrite it");
                    Files.copy(backup,current,StandardCopyOption.REPLACE_EXISTING);
                    profiles.replaceVerifiedDigest(name,update.asset().hash(),update.oldHash(),migrated);
                }else if(!matchesOrdinaryFile(current,update.oldHash())){
                    throw new IOException("Original extension path changed; refusing to overwrite it");
                }
                failedHashes.remove(name);activationFailures.remove(name);reconcile();
                if(wasLoaded&&!loaded.containsKey(name))throw new IOException("Previous extension could not be reactivated");
            }catch(Exception rollback){retainBackup=true;failure.addSuppressed(rollback);throw new IOException("Extension update rollback needs attention: "+backup,failure);}
            throw failure;
        }finally{ExtensionArtifact.cleanup(privateStage);if(!retainBackup)discardStage(backup);}
    }
    private static boolean matchesOrdinaryFile(Path path,String hash)throws IOException{
        return Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS)&&Files.size(path)<=ExtensionArtifact.MAX_BYTES&&digest(path).equals(hash);
    }

    private static void replaceFile(Path source,Path destination)throws IOException{
        try{Files.move(source,destination,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);}
        catch(AtomicMoveNotSupportedException ex){Files.move(source,destination,StandardCopyOption.REPLACE_EXISTING);}
    }

    private static boolean safeName(String name) { return ExtensionProfiles.safeJar(name); }

    private Map<String, String> enabled() {
        return profiles == null ? Map.of() : profiles.enabled();
    }

    /** A declared required dependency must be a unique, compatible and actually loaded verified version. */
    private String requiredDependencyFailure(ExtensionMetadata metadata,Map<String,ExtensionMetadata> verifiedMetadata){
        if(metadata==null)return null;
        for(var dependency:metadata.dependencies())if(!dependency.optional()){
            var names=verifiedMetadata.entrySet().stream().filter(e->e.getValue()!=null&&dependency.id().equals(e.getValue().id())).toList();
            if(names.isEmpty())return "Required dependency not enabled/trusted: "+dependency.range();
            if(names.size()!=1)return "Duplicate trusted dependency identity: "+dependency.id();
            var item=names.getFirst();var other=item.getValue();
            if(!dependency.accepts(other.version())||!other.compatible(ExtensionMetadata.frameVersion(),ExtensionMetadata.API))return "Required dependency incompatible: "+dependency.range()+"; found "+other.version();
            if(!loaded.containsKey(item.getKey()))return "Required dependency not active: "+dependency.range();
        }
        return null;
    }
    /** Apply only the trust manifest of the selected profile, keeping unchanged extensions live. */
    private void reconcile() {
        if(developer.enabled()&&!Objects.equals(developer.profile(),profiles.active()))endDeveloperMode();
        try{profiles.requireCurrent();}catch(IOException stale){endDeveloperMode();for(String name:List.copyOf(loaded.keySet()))unload(name);applyLanguages();editor.refreshLanguageSupport();editor.status.setText("Extension profile changed on disk; reopen Frame Editor to review.");return;}
        var desired = enabled();
        var failures = new ArrayList<String>();
        var newlyFailed = new ArrayList<String>();
        var newlyIncompatible = new ArrayList<String>();
        var verified = new LinkedHashMap<String, String>();
        for (var entry : desired.entrySet()) {
            Path jar = directory.resolve(entry.getKey());
            try {
                if (matchesOrdinaryFile(jar,entry.getValue()))
                    verified.put(entry.getKey(), entry.getValue());
                else failures.add(entry.getKey());
            } catch (IOException ex) { failures.add(entry.getKey()); }
        }
        boolean changed = false;
        for (String name : List.copyOf(loaded.keySet())) {
            if(Objects.equals(name,developer.activeName()))continue;
            if (!verified.containsKey(name) || !Objects.equals(trustedLoaded.get(name), verified.get(name))) {
                unload(name);
                changed = true;
            }
        }
        var verifiedMetadata=new LinkedHashMap<String,ExtensionMetadata>();
        for(String name:verified.keySet())try{verifiedMetadata.put(name,ExtensionMetadata.read(directory.resolve(name)));}
        catch(IOException ex){/* Invalid metadata is reported by the authoritative activation check below. */}
        var duplicates=new HashSet<String>();var identities=new HashMap<String,String>();
        for(var item:verifiedMetadata.entrySet())if(item.getValue()!=null){String first=identities.putIfAbsent(item.getValue().id(),item.getKey());if(first!=null){duplicates.add(first);duplicates.add(item.getKey());}}
        for(String name:duplicates){
            if(loaded.containsKey(name)){unload(name);changed=true;}
            verified.remove(name);verifiedMetadata.remove(name);failures.add(name);
            activationFailures.put(name,"Duplicate trusted extension identity; disable duplicate artifacts before enabling.");
        }
        // A disabled/removed or re-versioned dependency invalidates already loaded dependents.
        // Iterate so transitive dependents are unloaded without executing any new code.
        boolean removed;
        do{removed=false;for(String name:List.copyOf(loaded.keySet())){
            if(Objects.equals(name,developer.activeName()))continue;
            String problem=requiredDependencyFailure(verifiedMetadata.get(name),verifiedMetadata);
            if(problem!=null){unload(name);changed=true;removed=true;}
        }}while(removed);
        var pending=new LinkedHashMap<>(verified);boolean progress;
        do {
            progress=false;
            for(var entry:List.copyOf(pending.entrySet())){
                String name=entry.getKey();
                if(loaded.containsKey(name)){pending.remove(name);continue;}
                if(Objects.equals(failedHashes.get(name),entry.getValue())){failures.add(name);pending.remove(name);continue;}
                var metadata=verifiedMetadata.get(name);
                if(metadata!=null&&!metadata.compatible(ExtensionMetadata.frameVersion(),ExtensionMetadata.API)){
                    failedHashes.put(name,entry.getValue());activationFailures.put(name,metadata.incompatibility());
                    newlyIncompatible.add(name+": "+metadata.incompatibility());failures.add(name);pending.remove(name);continue;
                }
                // Wait for pending prerequisites. A cycle/missing dependency leaves the entry disabled rather than running uncertain code.
                if(requiredDependencyFailure(metadata,verifiedMetadata)!=null)continue;
                try{
                    activateVerified(directory.resolve(name),entry.getValue(),true);trustedLoaded.put(name,entry.getValue());
                    failedHashes.remove(name);activationFailures.remove(name);changed=true;progress=true;
                }catch(Exception|LinkageError|ServiceConfigurationError|AssertionError ex){
                    rethrowFatal(ex);failedHashes.put(name,entry.getValue());activationFailures.put(name,failureMessage(ex));
                    newlyFailed.add(name+": "+failureMessage(ex));LOG.log(java.util.logging.Level.WARNING,"Extension activation failed: "+name,ex);failures.add(name);
                }
                pending.remove(name);
            }
        }while(progress&&!pending.isEmpty());
        for(String name:pending.keySet()){
            String problem=Objects.toString(requiredDependencyFailure(verifiedMetadata.get(name),verifiedMetadata),"Required dependencies unavailable");
            if(!Objects.equals(activationFailures.put(name,problem),problem))newlyFailed.add(name+": "+problem);
            failures.add(name); // Dependency readiness may change: do not cache as a failed artifact hash.
        }
        if (changed) {
            applyLanguages();
            editor.refreshLanguageSupport();
        }
        refreshContextActions();
        if (!failures.isEmpty()) editor.status.setText("Profile " + profiles.active()
                + ": " + failures.size() + " extension(s) need review (see Extensions)");
        if(!newlyIncompatible.isEmpty())editor.notifyUser("Incompatible extensions",String.join("\n",newlyIncompatible),true,"Check updates",()->checkOfficialUpdates(true));
        if (!newlyFailed.isEmpty()) editor.notifyUser("Extension activation failed", String.join("\n", newlyFailed), true, "Extensions", this::show);
    }
    static String digest(Path path) throws IOException {
        try {
            var md = MessageDigest.getInstance("SHA-256");
            try (var in = Files.newInputStream(path,LinkOption.NOFOLLOW_LINKS)) {
                byte[] bytes = new byte[8192];
                for (int length; (length = in.read(bytes)) >= 0;) md.update(bytes,0,length);
            }
            return HexFormat.of().formatHex(md.digest());
        } catch (java.security.NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }
    static void checkJar(Path jar) throws IOException {
        if(!Files.isRegularFile(jar,LinkOption.NOFOLLOW_LINKS)||Files.size(jar)>ExtensionArtifact.MAX_BYTES)throw new IOException("Extension must be an ordinary bounded JAR");
        try (JarFile file = new JarFile(jar.toFile())) {
            ExtensionArtifact.requireClosedClasspath(file);
            if (file.getJarEntry(PROVIDERS) == null) throw new IOException("Not a Frame extension: missing " + PROVIDERS);
        }
    }
    void activate(Path jar) throws Exception {
        activateVerified(jar,digest(jar),false);
        applyLanguages();
        editor.refreshLanguageSupport();
    }

    private void activateVerified(Path source,String digest,boolean persistentTrust)throws Exception{
        if(loaded.containsKey(source.getFileName().toString()))return;
        Path snapshot=ExtensionArtifact.snapshot(source,digest);
        try{if(!matchesOrdinaryFile(source,digest))throw new IOException("Installed artifact changed before activation");if(persistentTrust){profiles.requireCurrent();if(!digest.equals(enabled().get(source.getFileName().toString())))throw new IOException("Extension trust changed before activation");var providers=new LinkedHashMap<String,ExtensionMetadata>();for(var entry:loaded.entrySet())if(trustedLoaded.containsKey(entry.getKey())&&entry.getValue().runtimeSnapshot()!=null)providers.put(entry.getKey(),ExtensionMetadata.read(entry.getValue().runtimeSnapshot()));String dependencyProblem=requiredDependencyFailure(ExtensionMetadata.read(snapshot),providers);if(dependencyProblem!=null)throw new IOException(dependencyProblem);}activateInternal(snapshot,null,snapshot);}
        catch(Exception|LinkageError|ServiceConfigurationError|AssertionError error){ExtensionArtifact.cleanup(snapshot);throw error;}
    }
    private void activateInternal(Path jar,String developerId,Path runtimeSnapshot) throws Exception {
        String name = jar.getFileName().toString();
        if (loaded.containsKey(name)) return;
        checkJar(jar);
        ExtensionMetadata.requireCompatible(jar);
        var loader = new URLClassLoader(new java.net.URL[]{jar.toUri().toURL()}, FrameExtension.class.getClassLoader());
        var lifetime = new Lifetime();
        var plugins = new ArrayList<FrameExtension>();
        var stagedPresentation=new ArrayList<ExtensionPresentation.Owner>();
        var stagedSnippets=new ArrayList<ExtensionContext.SnippetContribution>();
        var stagedContextActions=new LinkedHashMap<String,java.util.function.BooleanSupplier>();
        var stagedSettings = new ArrayList<ExtensionSettings.Owner>();
        var stagedConfigurations = new ArrayList<ConfigurationEntry>();
        var stagedFormatters = new ArrayList<FormatterEntry>();
        var stagedRunners = new ArrayList<RunnerEntry>();
        var stagedProvisioners = new ArrayList<ProvisionTask>();
        var stagedThemes = new LinkedHashMap<String,ThemeContribution>();
        var stagedSyntax = new LinkedHashMap<String,Language>();
        var installedThemes = new ArrayList<ThemeContribution>();
        var commands = new ArrayList<String>();
        var stagedDocumentEvents=new ArrayList<java.util.function.BiConsumer<ExtensionContext.DocumentEventType,ch.framedev.editor.DocumentTab>>();
        var stagedEvents=new ArrayList<java.util.function.Consumer<ExtensionContext.WorkspaceEvent>>();
        var stagedInlineTriggers=new ArrayList<java.util.function.BooleanSupplier>();
        var stagedEnableActions=new ArrayList<Runnable>();
        var panels = new LinkedHashMap<String,String>();
        var consoles = new LinkedHashMap<String,ExtensionConsolePanel>();
        var contributed = new LinkedHashMap<String,List<String>>();
        var npm = new LinkedHashMap<String,List<String>>();
        var artifacts = new LinkedHashMap<String,List<ExtensionContext.ManagedArtifact>>();
        try {
            for (var provider : ServiceLoader.load(FrameExtension.class, loader).stream().toList()) {
                if (provider.type().getClassLoader() != loader) continue;
                var plugin = provider.get();
                plugins.add(plugin);
                if (plugin.apiVersion() != 1 || !plugin.id().matches("[a-zA-Z0-9_.-]+"))
                    throw new IOException("Unsupported extension API or invalid extension ID");
                if(developerId!=null&&(!developerId.equals(plugin.id())||plugins.size()!=1))
                    throw new IOException("Test JAR must contain one provider matching its reviewed identity");
                if(loaded.values().stream().flatMap(entry->entry.plugins().stream()).anyMatch(existing->existing.id().equals(plugin.id()))
                        ||plugins.stream().filter(existing->existing.id().equals(plugin.id())).count()>1)
                    throw new IOException("Extension identity already active");
                String settingsOwnerId = developerId==null?plugin.id():"developer:"+plugin.id();
                var schema = new LinkedHashMap<String,ExtensionSetting<?>>();
                var schemaVersion = new int[1];
                plugin.activate(new ExtensionContext() {
                    @Override public ExtensionCapabilities capabilities() { lifetime.check(); return ExtensionHostCapabilities.CURRENT; }
                    public void registerSettingsSchema(ExtensionSettingsSchema declaration) throws IOException {
                        requireUi();
                        if(!lifetime.initializing || !schema.isEmpty() || schemaVersion[0]!=0)
                            throw new IllegalStateException("Register exactly one schema before declaring settings");
                        Objects.requireNonNull(declaration);
                        if(stagedSettings.stream().anyMatch(o->o.id().equals(settingsOwnerId))
                                || settingOwners.values().stream().flatMap(List::stream).anyMatch(o->o.id().equals(settingsOwnerId)))
                            throw new IOException("Duplicate settings owner");
                        ExtensionSettings.migrate(settingsOwnerId,declaration);
                        schemaVersion[0]=declaration.version();
                        declaration.fields().forEach(field->schema.put(field.id(),field));
                    }
                    public void registerSetting(ExtensionSetting<?> setting) {
                        requireUi();
                        if (!lifetime.initializing || schemaVersion[0]!=0) throw new IllegalStateException("Register legacy settings during activation");
                        Objects.requireNonNull(setting);
                        if (schema.size() >= 64 || schema.putIfAbsent(setting.id(),setting) != null)
                            throw new IllegalArgumentException("Duplicate or excessive extension setting: "+setting.id());
                    }
                    public void registerConfiguration(String id,String title,ConfigurationFactory factory){
                        requireUi();
                        if(!lifetime.initializing)throw new IllegalStateException("Register configuration during activation");
                        String pageId=plugin.id()+"."+key(id);
                        if(title==null||title.isBlank()||title.length()>120||title.chars().anyMatch(Character::isISOControl)||factory==null)
                            throw new IllegalArgumentException("Invalid configuration page");
                        if(stagedConfigurations.size()>=64||stagedConfigurations.stream().anyMatch(page->page.id().equals(pageId)))
                            throw new IllegalArgumentException("Duplicate or excessive configuration page: "+pageId);
                        stagedConfigurations.add(new ConfigurationEntry(pageId,plugin.name(),title,factory));
                    }
                    public void showConfiguration(String id){
                        requireUi();
                        if(lifetime.initializing)throw new IllegalStateException("Open configuration after activation");
                        String pageId=plugin.id()+"."+key(id);
                        var page=configurationOwners.getOrDefault(name,List.of()).stream()
                                .filter(item->item.id().equals(pageId)).findFirst()
                                .orElseThrow(()->new IllegalArgumentException("Unknown configuration page: "+id));
                        openConfiguration(editor,name,page);
                    }
                    public <T> T settingValue(ExtensionSetting<T> setting) throws IOException {
                        lifetime.check();
                        if (schema.get(setting.id()) != setting) throw new IllegalArgumentException("Setting not registered by this extension");
                        return ExtensionSettings.read(settingsOwnerId,setting,schemaVersion[0]);
                    }
                    public Path projectFolder() { lifetime.check(); return editor.selectedProjectDirectory(); }
                    public Optional<Path> activeFile() { lifetime.check(); return Optional.ofNullable(editor.current()).map(d -> d.path); }
                    public Optional<String> activeText() { lifetime.check(); return Optional.ofNullable(editor.current()).map(d -> d.area.getText()); }
                    public void replaceSelection(String text) {
                        lifetime.check();
                        if (editor.current() != null) editor.current().area.replaceSelection(text);
                    }
                    public void open(Path path) { lifetime.check(); editor.openPath(path); }
                    public void status(String message) { lifetime.check(); editor.status.setText(message); }
                    private final Map<ch.framedev.editor.DocumentTab,String> documentIds=new WeakHashMap<>();
                    private final Object inlineOwner=new Object();
                    private ExtensionPresentation.Owner ownPresentation;
                    private ExtensionPresentation.Owner presentationOwner(){
                        if(ownPresentation==null){
                            if(!lifetime.initializing)throw new IllegalStateException("Register presentation resources during activation");
                            ownPresentation=presentation.new Owner(plugin.name(),plugin.id(),()->lifetime.live&&!lifetime.initializing,
                                    id->{String command="extension."+plugin.id()+"."+id;var action=editor.actions.get(command);
                                        if(lifetime.live&&commands.contains(command)&&action!=null&&action.isEnabled())action.actionPerformed(null);},
                                    id->{String command="extension."+plugin.id()+"."+id;var action=editor.actions.get(command);
                                        return lifetime.live&&commands.contains(command)&&action!=null&&action.isEnabled();});
                            stagedPresentation.add(ownPresentation);
                        }
                        return ownPresentation;
                    }
                    private boolean presentationScope(WorkspaceSnapshot scope){
                        return scope!=null&&!lifetime.initializing&&scope.generation()==workGeneration
                                &&Objects.equals(activeProfileOrDefault(),scope.profile())&&Objects.equals(editor.selectedProjectDirectory(),scope.project());
                    }
                    private ch.framedev.editor.DocumentTab currentLanguageDocument(WorkspaceSnapshot scope,DocumentSnapshot document){
                        if(!presentationScope(scope)||document==null)return null;
                        var tab=editor.documents.values().stream().filter(d->Objects.equals(documentIds.get(d),document.id())).findFirst().orElse(null);
                        if(tab==null||tab.revision!=document.revision()||!Objects.equals(Optional.ofNullable(tab.path),document.path())
                                ||!Objects.equals(tab.language,document.language())
                                ||scope.project()!=null&&tab.path!=null&&!ExtensionWork.within(scope.project(),tab.path)
                                ||!tab.area.getText().equals(document.text()))return null;
                        return tab;
                    }
                    public Optional<LanguageSupport> languageSupport(WorkspaceSnapshot scope,DocumentSnapshot document){
                        requireUi();var tab=currentLanguageDocument(scope,document);
                        return Optional.ofNullable(tab).map(ExtensionHost.this::languageSupport);
                    }
                    public boolean invokeLanguageFeature(WorkspaceSnapshot scope,DocumentSnapshot document,LanguageFeature feature){
                        requireUi();Objects.requireNonNull(feature);
                        var tab=currentLanguageDocument(scope,document);
                        if(tab==null||tab!=editor.current())return false;
                        var support=ExtensionHost.this.languageSupport(tab);
                        if(!support.advertised().contains(feature)&&!support.local().contains(feature)&&!support.contributed().contains(feature))return false;
                        if(Set.of(LanguageFeature.RENAME,LanguageFeature.FORMATTING,LanguageFeature.CODE_ACTIONS,LanguageFeature.RUN,LanguageFeature.BUILD,
                                LanguageFeature.DEBUG,LanguageFeature.TEST_RUN).contains(feature)&&(tab.readOnly()||!tab.area.isEditable()))return false;
                        if(feature==LanguageFeature.TEST_RUN){
                            var entries=testRunners(languageId(tab.language));if(entries.isEmpty())return false;
                            var chosen=entries.size()==1?entries.getFirst():JOptionPane.showInputDialog(editor,"Choose test runner","Run tests",
                                    JOptionPane.QUESTION_MESSAGE,null,entries.toArray(),entries.getFirst());
                            if(!(chosen instanceof RunnerEntry entry)||currentLanguageDocument(scope,document)!=tab||editor.current()!=tab)return false;
                            return editor.projectRunners.startTest(tab,entry);
                        }
                        String actionId=switch(feature){
                            case COMPLETION->"complete";case DEFINITION->"definition";case DECLARATION->"declaration";
                            case TYPE_DEFINITION->"typeDefinition";case IMPLEMENTATION->"implementation";case REFERENCES->"references";
                            case DOCUMENT_SYMBOLS->"structure";case WORKSPACE_SYMBOLS->"workspaceSymbols";case DIAGNOSTICS->"problems";
                            case FORMATTING->support.advertised().contains(feature)&&tab.path!=null?"formatLanguageServer":"formatWith";
                            case CODE_ACTIONS->"quickFix";case RENAME->"renameSymbol";case RUN->"run";case BUILD->"build";
                            case DEBUG->"debug";case TEST_EXPLORER->"testExplorer";case TEST_RUN->throw new AssertionError();
                        };
                        var action=editor.actions.get(actionId);
                        if(action==null||!action.isEnabled()||!PaletteCatalog.available(editor,actionId))return false;
                        action.actionPerformed(null);return true;
                    }
                    public void registerTreeView(String id,String title){
                        requireUi();if(!lifetime.initializing)throw new IllegalStateException("Register tree views during activation");
                        presentationOwner().registerTree(id,title);
                        registerContextAction("tree."+id,"Open tree: "+title,new ActionContext(Set.of(),true,false,false,false),
                                Set.of(ActionPlacement.MENU),null,()->presentationOwner().showTree(id));
                    }
                    public boolean publishTree(String id,WorkspaceSnapshot scope,List<TreeNode> nodes){
                        requireUi();if(!presentationScope(scope)||scope.project()==null)return false;
                        return presentationOwner().publishTree(id,nodes);
                    }
                    public void registerStatusItem(String id,String title,String commandId){
                        requireUi();if(!lifetime.initializing)throw new IllegalStateException("Register status items during activation");
                        presentationOwner().registerStatus(id,title,commandId);
                    }
                    public boolean publishStatus(String id,WorkspaceSnapshot scope,String value){
                        requireUi();return presentationScope(scope)&&presentationOwner().publishStatus(id,value);
                    }
                    public void registerMarkerProvider(String id,String title){
                        requireUi();if(!lifetime.initializing)throw new IllegalStateException("Register marker providers during activation");
                        presentationOwner().registerMarkers(id,title);
                        registerContextAction("markers."+id,"Show diagnostics: "+title,ActionContext.any(),
                                Set.of(ActionPlacement.MENU),null,()->presentationOwner().showMarkers(id));
                    }
                    public boolean publishMarkers(String id,WorkspaceSnapshot scope,DocumentSnapshot document,List<EditorMarker> markers){
                        requireUi();if(!presentationScope(scope)||document==null)return false;
                        var tab=editor.documents.values().stream().filter(d->Objects.equals(documentIds.get(d),document.id())).findFirst().orElse(null);
                        if(tab==null||tab.readOnly()||tab.revision!=document.revision()||!Objects.equals(Optional.ofNullable(tab.path),document.path())
                                ||scope.project()!=null&&tab.path!=null&&!ExtensionWork.within(scope.project(),tab.path)
                                ||!tab.area.getText().equals(document.text()))return false;
                        return presentationOwner().publishMarkers(id,tab,markers);
                    }
                    private final List<java.util.function.Consumer<DocumentEvent>> ownDocumentListeners=new ArrayList<>();
                    private void requireUi(){lifetime.check();if(!SwingUtilities.isEventDispatchThread())throw new IllegalStateException("Editor document/UI access requires the Swing event thread");}
                    private String key(String id){if(id==null||!id.matches("[a-zA-Z0-9_-][a-zA-Z0-9_.-]{0,79}")||id.contains(".."))throw new IllegalArgumentException("Invalid extension resource ID");return id;}
                    private String namespace(){return UUID.nameUUIDFromBytes(settingsOwnerId.getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString();}
                    private ExtensionContext.DocumentSnapshot snapshot(ch.framedev.editor.DocumentTab d){
                        return new ExtensionContext.DocumentSnapshot(documentIds.computeIfAbsent(d,ignored->UUID.randomUUID().toString()),
                                Optional.ofNullable(d.path),d.language,d.area.getText(),d.revision,d.readOnly());
                    }
                    public Optional<ExtensionContext.DocumentSnapshot> activeDocument(){requireUi();return Optional.ofNullable(editor.current()).map(this::snapshot);}
                    public Optional<ExtensionContext.DocumentSelection> activeSelection(){
                        requireUi();var d=editor.current();if(d==null)return Optional.empty();
                        int start=d.area.getSelectionStart(),end=d.area.getSelectionEnd();
                        return start==end?Optional.empty():Optional.of(new ExtensionContext.DocumentSelection(snapshot(d),start,end));
                    }
                    public List<ExtensionContext.DocumentSnapshot> openDocuments(){requireUi();return editor.documents.values().stream().map(this::snapshot).toList();}
                    public void onDocumentEvent(java.util.function.Consumer<DocumentEvent> listener){
                        requireUi();if(!lifetime.initializing)throw new IllegalStateException("Register document events during activation");
                        Objects.requireNonNull(listener);
                        if(ownDocumentListeners.size()>=64)throw new IllegalArgumentException("Too many document event listeners");
                        ownDocumentListeners.add(listener);
                        if(ownDocumentListeners.size()>1)return;
                        stagedDocumentEvents.add((type,tab)->{
                            if(!lifetime.live)return;
                            String id=documentIds.computeIfAbsent(tab,ignored->UUID.randomUUID().toString());
                            var event=new DocumentEvent(type,id,Optional.ofNullable(tab.path),tab.revision);
                            try{for(var subscriber:ownDocumentListeners){
                                if(!lifetime.live)break;
                                try{subscriber.accept(event);}
                                catch(RuntimeException|LinkageError|ServiceConfigurationError|AssertionError failure){
                                    rethrowFatal(failure);editor.error(new IOException("Extension document listener failed",failure));
                                }
                            }}finally{if(type==DocumentEventType.CLOSED)documentIds.remove(tab);}
                        });
                    }
                    public WorkspaceSnapshot workspaceSnapshot(){
                        requireUi(); return ExtensionWork.capture(editor,activeProfileOrDefault(),workGeneration,this::snapshot);
                    }
                    public <T> TaskHandle submitTask(TaskWork<T> work,java.util.function.Consumer<T> success,java.util.function.Consumer<Exception> failure){
                        requireUi();if(lifetime.initializing)throw new IllegalStateException("Start tasks after activation");
                        var context=workspaceSnapshot();
                        var task=new ExtensionWork.Task<T>(context,work,success,failure,
                                ()->lifetime.live&&context.generation()==workGeneration,
                                lifetime::remove,error->{rethrowFatal(error);editor.error(new IOException("Extension task callback failed",error));});
                        lifetime.add(task); task.start(); return task;
                    }
                    public WorkspaceEditResult reviewWorkspaceEdits(WorkspaceSnapshot context,List<WorkspaceReplacement> edits){
                        requireUi();if(lifetime.initializing)throw new IllegalStateException("Review edits after activation");
                        return ExtensionWork.review(editor,context,edits,plugin.name(),
                                ()->lifetime.live&&context.generation()==workGeneration&&Objects.equals(activeProfileOrDefault(),context.profile()),
                                id->editor.documents.values().stream().filter(tab->Objects.equals(id,documentIds.get(tab))).findFirst().orElse(null));
                    }
                    public Set<Path> dirtyDocumentPaths(){requireUi();return editor.documents.values().stream().filter(tab->tab.dirty && !tab.readOnly() && tab.path!=null).map(tab->tab.path.toAbsolutePath().normalize()).collect(java.util.stream.Collectors.toUnmodifiableSet());}
                    public AppliedRefresh refreshAppliedFiles(Path project,Map<Path,String> expectedContents){
                        requireUi();return editor.refreshAppliedFiles(project,Map.copyOf(expectedContents));
                    }
                    public Optional<InlineSuggestionRequest> beginInlineSuggestion(Runnable onCancel){
                        Objects.requireNonNull(onCancel);return beginInlineSuggestion(reason->onCancel.run());
                    }
                    public Optional<InlineSuggestionRequest> beginInlineSuggestion(java.util.function.Consumer<InlineSuggestionCancelReason> onCancel){
                        requireUi();
                        if(lifetime.initializing)throw new IllegalStateException("Request inline suggestions after activation");
                        var tab=editor.current();
                        return tab==null?Optional.empty():inlineSuggestions.begin(name,inlineOwner,tab,snapshot(tab),onCancel);
                    }
                    public boolean showInlineSuggestion(InlineSuggestionRequest request,String insertion){
                        requireUi();return inlineSuggestions.show(inlineOwner,request,insertion);
                    }
                    public void cancelInlineSuggestion(InlineSuggestionRequest request){
                        requireUi();inlineSuggestions.cancel(inlineOwner,request);
                    }
                    public void onInlineSuggestionTrigger(Runnable callback){
                        Objects.requireNonNull(callback);onInlineSuggestionTriggerRetry(()->{callback.run();return true;});
                    }
                    public void onInlineSuggestionTriggerRetry(java.util.function.BooleanSupplier callback){
                        requireUi();if(!lifetime.initializing)throw new IllegalStateException("Register inline typing during activation");
                        Objects.requireNonNull(callback);
                        stagedInlineTriggers.add(()->!lifetime.live||callback.getAsBoolean());
                    }
                    public boolean editDocument(String id,int revision,int start,int end,String replacement){
                        requireUi();Objects.requireNonNull(replacement);
                        var d=editor.documents.values().stream().filter(tab->Objects.equals(id,documentIds.get(tab))&&id!=null).findFirst().orElse(null);
                        if(d==null||d.readOnly()||d.revision!=revision||start<0||end<start||end>d.area.getDocument().getLength())return false;
                        d.area.replaceRange(replacement,start,end);return true;
                    }
                    public void runOnUiThread(Runnable action){
                        lifetime.check();Objects.requireNonNull(action);
                        SwingUtilities.invokeLater(()->{
                            if(!lifetime.live)return;
                            try{action.run();}catch(RuntimeException|LinkageError|ServiceConfigurationError|AssertionError error){
                                rethrowFatal(error);editor.error(new IOException("Extension UI callback failed",error));
                            }
                        });
                    }
                    public void notifyUser(String title,String message,boolean error,String actionLabel,Runnable action){
                        lifetime.check();
                        runOnUiThread(()->editor.notifyUser(plugin.name()+": "+title,message,error,actionLabel,
                                action==null?null:()->{if(lifetime.live)runOnUiThread(action);}));
                    }
                    public void notifyRich(String title,NotificationContent content,boolean error,String actionLabel,Runnable action){
                        lifetime.check();Objects.requireNonNull(content);
                        runOnUiThread(()->editor.notifyRich(plugin.name()+": "+title,content,error,actionLabel,
                                action==null?null:()->{if(lifetime.live)runOnUiThread(action);}));
                    }
                    public Optional<String> activeProfileName(){requireUi();return Optional.ofNullable(profiles).map(ExtensionProfiles::active);}
                    public Path dataDirectory() throws IOException {
                        lifetime.check();
                        Path root=Yaml.HOME.resolve("extension-data"),folder=root.resolve(namespace());
                        Files.createDirectories(folder);
                        if(!folder.toRealPath().startsWith(root.toRealPath()))throw new IOException("Extension data path escapes Frame directory");
                        return folder;
                    }
                    public Optional<String> readSetting(String id)throws IOException {
                        Path file=dataDirectory().resolve(key(id)+".txt");
                        synchronized(ExtensionHost.this){return Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS)?Optional.of(Files.readString(file)):Optional.empty();}
                    }
                    public void writeSetting(String id,String value)throws IOException {
                        Path file=dataDirectory().resolve(key(id)+".txt");
                        synchronized(ExtensionHost.this){if(value==null)Files.deleteIfExists(file);else Sessions.write(file,value);}
                    }
                    public ExtensionConsole openConsole(String id,String title){ return openConsole(id,title,ExtensionContext.DockPosition.BOTTOM); }
                    public ExtensionConsole openConsole(String id,String title,ExtensionContext.DockPosition position){
                        requireUi();if(lifetime.initializing)throw new IllegalStateException("Open consoles from commands after activation");
                        String panelKey=plugin.id()+"."+key(id);
                        var existing=consoles.get(panelKey);
                        if(existing!=null&&!existing.isClosed()){
                            editor.terminals.panel(panels.get(panelKey),existing);return existing;
                        }
                        var ref=new ExtensionConsolePanel[1];
                        var console=new ExtensionConsolePanel(()->{
                            if(consoles.remove(panelKey,ref[0])){
                                String caption=panels.remove(panelKey);if(caption!=null)editor.terminals.removeTool(caption);
                            }
                        });
                        ref[0]=console;
                        showToolPanel(id,title,console,position);
                        consoles.put(panelKey,console);
                        editor.terminals.docks.onHide(console,console::close);
                        return console;
                    }
                    public void showToolPanel(String id,String title,JComponent panel){
                        requireUi();if(lifetime.initializing)throw new IllegalStateException("Open tool panels from commands after activation");
                        String panelKey=plugin.id()+"."+key(id);
                        String caption=plugin.name()+": "+title+" ["+panelKey+"]";
                        var existingConsole=consoles.remove(panelKey);if(existingConsole!=null)existingConsole.close();
                        String previous=panels.put(panelKey,caption);
                        if(previous!=null)editor.terminals.removeTool(previous);
                        editor.terminals.panel(caption,Objects.requireNonNull(panel));
                    }
                    public void showRightToolPanel(String id,String title,JComponent panel){
                        showToolPanel(id,title,panel,ExtensionContext.DockPosition.RIGHT);
                    }
                    public void showToolPanel(String id,String title,JComponent panel,ExtensionContext.DockPosition position){
                        requireUi();if(lifetime.initializing)throw new IllegalStateException("Open tool panels from commands after activation");
                        String panelKey=plugin.id()+"."+key(id);
                        String caption=plugin.name()+": "+title+" ["+panelKey+"]";
                        if(!editor.terminals.docks.hasPreference(caption))editor.terminals.docks.pin(caption,DockManager.Position.valueOf(position.name()));
                        showToolPanel(id,title,panel);
                    }
                    public void registerWorkbenchAction(String id,String title,Set<ExtensionContext.ActionPlacement> placements,String shortcut,Runnable action){
                        registerWorkbenchAction(id,title,placements,shortcut,null,null,action);
                    }
                    public void registerWorkbenchAction(String id,String title,Set<ExtensionContext.ActionPlacement> placements,String shortcut,String group,Icon icon,Runnable action){
                        requireUi();if(!lifetime.initializing)throw new IllegalStateException("Register workbench actions during activation");
                        var locations=Set.copyOf(placements);
                        KeyStroke stroke=shortcut==null||shortcut.isBlank()?null:ch.framedev.config.Platform.shortcut(shortcut);
                        if(shortcut!=null&&!shortcut.isBlank()&&stroke==null)throw new IllegalArgumentException("Invalid shortcut");
                        String groupName=group==null?"":group.strip();
                        if(groupName.length()>80||groupName.chars().anyMatch(Character::isISOControl))throw new IllegalArgumentException("Invalid extension menu group");
                        if(icon!=null&&(icon.getIconWidth()<1||icon.getIconHeight()<1||icon.getIconWidth()>24||icon.getIconHeight()>24))throw new IllegalArgumentException("Extension action icon must be 1-24 pixels");
                        registerCommand(id,title,action);
                        var registered=editor.actions.get("extension."+plugin.id()+"."+id);
                        if(!groupName.isEmpty()){
                            registered.putValue(Workspace.EXTENSION_GROUP_KEY,plugin.id()+":"+groupName);
                            registered.putValue(Workspace.EXTENSION_GROUP_TITLE,plugin.name()+" / "+groupName);
                        }
                        if(icon!=null)registered.putValue(Action.SMALL_ICON,icon);
                        registered.putValue(Workspace.EXTENSION_MENU,locations.contains(ExtensionContext.ActionPlacement.MENU));
                        registered.putValue(Workspace.EXTENSION_TOOLBAR,locations.contains(ExtensionContext.ActionPlacement.TOOLBAR));
                        registered.putValue(Workspace.EXTENSION_ACTIVITY,locations.contains(ExtensionContext.ActionPlacement.ACTIVITY));
                        registered.putValue(Workspace.EXTENSION_CONTEXT,locations.contains(ExtensionContext.ActionPlacement.EDITOR_CONTEXT));
                        registered.putValue(Workspace.EXTENSION_SHORTCUT,stroke);
                    }
                    public void registerCommand(CommandContribution command,Runnable action){
                        requireUi();if(!lifetime.initializing)throw new IllegalStateException("Register commands during activation");
                        Objects.requireNonNull(command);key(command.id());Objects.requireNonNull(action);
                        if(!validMetadata(command.description(),512)||!validMetadata(command.category(),80)
                                ||command.aliases().size()>16||command.aliases().stream().anyMatch(alias->alias.isBlank()||!validMetadata(alias,120)))
                            throw new IllegalArgumentException("Invalid command metadata");
                        var aliases=new LinkedHashSet<String>();var unique=new HashSet<String>();
                        for(String alias:command.aliases()){
                            String clean=alias.strip();
                            if(!unique.add(clean.toLowerCase(Locale.ROOT)))throw new IllegalArgumentException("Duplicate command alias: "+clean);
                            aliases.add(clean);
                        }
                        addContextAction(command.id(),command.title(),command.context(),command.placements(),
                                command.shortcut(),()->true,action);
                        var registered=editor.actions.get("extension."+plugin.id()+"."+command.id());
                        if(!command.description().isBlank())registered.putValue(Action.SHORT_DESCRIPTION,command.description().strip());
                        if(!command.category().isBlank())registered.putValue(Workspace.EXTENSION_COMMAND_CATEGORY,command.category().strip());
                        registered.putValue(Workspace.EXTENSION_COMMAND_ALIASES,List.copyOf(aliases));
                    }
                    private boolean validMetadata(String text,int maximum){
                        return text.length()<=maximum&&!text.chars().anyMatch(Character::isISOControl);
                    }
                    public void registerContextAction(String id,String title,ActionContext context,
                                                      Set<ActionPlacement> placements,String shortcut,Runnable action){
                        addContextAction(id,title,context,placements,shortcut,()->true,action);
                    }
                    private void addContextAction(String id,String title,ActionContext context,
                                                  Set<ActionPlacement> locations,String shortcut,
                                                  java.util.function.BooleanSupplier extra,Runnable action){
                        requireUi();if(!lifetime.initializing)throw new IllegalStateException("Register contributions during activation");
                        key(id);Objects.requireNonNull(context);Objects.requireNonNull(action);
                        if(title==null||title.isBlank()||title.length()>120||title.chars().anyMatch(Character::isISOControl))
                            throw new IllegalArgumentException("Invalid action title");
                        if(context.languages().size()>32||context.languages().stream().anyMatch(lang->lang.isBlank()||lang.length()>80))
                            throw new IllegalArgumentException("Invalid action languages");
                        if(stagedContextActions.size()>=128)throw new IllegalArgumentException("Too many context actions");
                        java.util.function.BooleanSupplier available=()->lifetime.live&&!lifetime.initializing&&eligible(context)&&extra.getAsBoolean();
                        registerWorkbenchAction(id,title,locations,shortcut,()->{
                            if(available.getAsBoolean())action.run();
                            else editor.status.setText("Extension action unavailable in current context");
                        });
                        stagedContextActions.put("extension."+plugin.id()+"."+id,available);
                    }
                    public void registerSnippet(SnippetContribution snippet){
                        requireUi();if(!lifetime.initializing)throw new IllegalStateException("Register snippets during activation");
                        Objects.requireNonNull(snippet);key(snippet.id());validateContribution(snippet.title(),snippet.body());Objects.requireNonNull(snippet.style());
                        if(snippet.language()==null||snippet.language().isBlank()||snippet.language().length()>80||snippet.trigger()==null
                                ||!snippet.trigger().matches("[a-zA-Z_][a-zA-Z0-9_]{0,63}")||stagedSnippets.size()>=64)
                            throw new IllegalArgumentException("Invalid snippet contribution");
                        boolean duplicate=java.util.stream.Stream.concat(stagedSnippets.stream(),snippetOwners.values().stream().flatMap(List::stream))
                                .anyMatch(other->languageId(other.language()).equals(languageId(snippet.language()))&&other.trigger().equalsIgnoreCase(snippet.trigger()));
                        if(duplicate)throw new IllegalArgumentException("Duplicate extension snippet trigger: "+snippet.trigger());
                        registerContextAction("snippet."+snippet.id(),"Insert snippet: "+snippet.title(),
                                new ActionContext(Set.of(snippet.language()),false,false,true,false),
                                Set.of(ActionPlacement.MENU,ActionPlacement.EDITOR_CONTEXT),snippet.shortcut(),()->{
                                    if(!editor.current().completion.insertSnippet(snippet.body(),snippetOptions(snippet)))
                                        editor.status.setText("Snippet unavailable for current editor selection");
                                });
                        stagedSnippets.add(snippet);
                    }
                    public void registerTemplate(TemplateContribution template){
                        requireUi();Objects.requireNonNull(template);key(template.id());validateContribution(template.title(),template.body());
                        if(template.fileExtension()==null||!template.fileExtension().matches("[a-zA-Z0-9_-]{1,24}"))
                            throw new IllegalArgumentException("Invalid template syntax extension");
                        registerContextAction("template."+template.id(),"New from template: "+template.title(),
                                new ActionContext(Set.of(),template.projectRequired(),false,false,false),Set.of(ActionPlacement.MENU),template.shortcut(),()->{
                                    var previous=editor.current();editor.open(null);
                                    var tab=editor.current();
                                    if(tab==null||tab==previous||tab.path!=null||tab.readOnly())return;
                                    tab.override=template.fileExtension().toLowerCase(Locale.ROOT);
                                    editor.configure(tab);tab.area.replaceSelection(template.body());tab.area.setCaretPosition(0);
                                });
                    }
                    public void registerProjectTask(String id,String title,String shortcut,TaskWork<String> work){
                        requireUi();key(id);validateContribution(title,"task");Objects.requireNonNull(work);
                        var task=new java.util.concurrent.atomic.AtomicReference<TaskHandle>();
                        java.util.function.BooleanSupplier running=()->task.get()!=null&&!task.get().isDone()&&!task.get().isCancelled();
                        addContextAction("task."+id,"Run task: "+title,new ActionContext(Set.of(),true,false,false,false),
                                Set.of(ActionPlacement.MENU),shortcut,()->!running.getAsBoolean(),()->{
                                    task.set(submitTask(work,value->{
                                        task.set(null);refreshContextActions();
                                        editor.notifyUser(plugin.name()+": "+title,Objects.toString(value,"Task completed"),false);
                                    },failure->{
                                        task.set(null);refreshContextActions();
                                        editor.notifyUser(plugin.name()+": "+title,failureMessage(failure),true);
                                    }));refreshContextActions();
                                });
                        addContextAction("task."+id+".cancel","Cancel task: "+title,ActionContext.any(),
                                Set.of(ActionPlacement.MENU),null,running,()->{
                                    task.get().cancel();refreshContextActions();editor.status.setText("Extension task cancelled");
                                });
                    }
                    public void onExplicitEnable(Runnable action){
                        requireUi();if(!lifetime.initializing)throw new IllegalStateException("Register enable actions during activation");
                        stagedEnableActions.add(Objects.requireNonNull(action));
                    }
                    public void onWorkspaceEvent(java.util.function.Consumer<ExtensionContext.WorkspaceEvent> listener){
                        requireUi();if(!lifetime.initializing)throw new IllegalStateException("Register workspace events during activation");
                        Objects.requireNonNull(listener);
                        stagedEvents.add(event->{if(lifetime.live)try{listener.accept(event);}catch(RuntimeException|LinkageError|AssertionError ex){rethrowFatal(ex);editor.error(new IOException("Extension workspace listener failed",ex));}});
                    }
                    public void hideToolPanel(String id){
                        requireUi();String panelKey=plugin.id()+"."+key(id);
                        var console=consoles.remove(panelKey);if(console!=null)console.close();
                        String caption=panels.remove(panelKey);
                        if(caption!=null)editor.terminals.removeTool(caption);
                    }
                    private Path toolBase(String id)throws IOException {
                        lifetime.check();
                        if(SwingUtilities.isEventDispatchThread())throw new IOException("Managed tool installation/checks must run on a worker thread");
                        return ch.framedev.config.ManagedToolDownloads.toolsRoot().resolve("extensions").resolve(namespace()).resolve(key(id));
                    }
                    public Path installManagedTool(String id,List<ExtensionContext.ManagedArtifact> artifacts)throws Exception {
                        Path base=toolBase(id);
                        var selected=ch.framedev.config.ManagedToolDownloads.select(List.copyOf(artifacts))
                                .orElseThrow(()->new IOException("No compatible managed tool artifact for this platform"));
                        Path result=ch.framedev.config.ManagedToolDownloads.install(selected,base);lifetime.check();return result;
                    }
                    public Optional<Path> availableManagedTool(String id,List<ExtensionContext.ManagedArtifact> artifacts)throws IOException {
                        Path base=toolBase(id);
                        return ch.framedev.config.ManagedToolDownloads.select(List.copyOf(artifacts))
                                .map(artifact->ch.framedev.config.ManagedToolDownloads.available(artifact,base));
                    }
                    public void registerSyntax(String yaml) {
                        requireUi();
                        if (!lifetime.initializing) throw new IllegalStateException("Register syntax during activation");
                        Language definition=Language.fromExtensionYaml(yaml);
                        var extensions=definition.extensions();
                        if(stagedSyntax.size()+extensions.size()>256 || extensions.stream().anyMatch(stagedSyntax::containsKey))
                            throw new IllegalArgumentException("Duplicate or excessive syntax definition in "+name);
                        extensions.forEach(ext->stagedSyntax.put(ext,definition));
                    }
                    public void registerLanguageServer(String language,List<String> command) {
                        lifetime.check();
                        if(!language.matches("[a-z][a-z0-9-]*")||command.isEmpty()||command.stream().anyMatch(String::isBlank))
                            throw new IllegalArgumentException("Invalid language server declaration");
                        contributed.put(language,List.copyOf(command));
                    }
                    public void requestProvisioning(String id){
                        requireUi();
                        String taskId=plugin.id()+"."+key(id);
                        var entry=loaded.get(name);
                        if(entry==null||!trustedLoaded.containsKey(name))throw new IllegalStateException("Extension is not enabled");
                        var task=entry.provisioners().stream().filter(item->item.id.equals(taskId)).findFirst()
                                .orElseThrow(()->new IllegalArgumentException("Unknown provisioner "+id));
                        queueProvision(name,entry,task,true);
                    }
                    public void registerProvisioner(String id,String title,ExtensionContext.Provisioner callback){
                        lifetime.check();
                        if(!lifetime.initializing)throw new IllegalStateException("Provisioners must be registered during extension activation");
                        if(id==null||!id.matches("[a-zA-Z0-9_.-]+")||title==null||title.isBlank()||callback==null)
                            throw new IllegalArgumentException("Invalid extension provisioner");
                        String key=plugin.id()+"."+id;
                        if(stagedProvisioners.stream().anyMatch(task->task.id.equals(key)))throw new IllegalArgumentException("Duplicate provisioner "+key);
                        stagedProvisioners.add(new ProvisionTask(key,title,callback));
                    }
                    public void registerProjectRunner(String language,String title,Set<ProjectRunner.Mode> modes,ProjectRunner runner){
                        addRunner(plugin.id()+":"+language.toLowerCase(Locale.ROOT)+":"+title,language,title,modes,runner,false);
                    }
                    public void registerProjectTestRunner(String id,String language,String title,ProjectRunner runner){
                        requireUi();key(id);validateContribution(title,"test");
                        var entry=addRunner(plugin.id()+":test:"+id,language,title,Set.of(ProjectRunner.Mode.RUN),runner,true);
                        registerContextAction("test."+id,"Run tests: "+title,new ActionContext(Set.of(language),true,true,true,false),
                                Set.of(ActionPlacement.MENU),null,()->editor.projectRunners.startTest(editor.current(),entry));
                    }
                    private RunnerEntry addRunner(String runnerId,String language,String title,Set<ProjectRunner.Mode> modes,ProjectRunner runner,boolean testOnly){
                        lifetime.check();
                        if(!lifetime.initializing||!language.matches("[a-zA-Z0-9_-]+")||title.isBlank()||modes.isEmpty()||runner==null)
                            throw new IllegalArgumentException("Invalid project runner");
                        if(stagedRunners.stream().anyMatch(r->r.id().equals(runnerId)))throw new IllegalArgumentException("Duplicate project runner "+title);
                        var descriptor=Objects.requireNonNull(runner.descriptor());
                        var entry=new RunnerEntry(runnerId,language,title,Set.copyOf(modes),new ProjectRunner(){
                            public Descriptor descriptor(){return descriptor;}
                            public Plan prepare(Request request,Tools tools)throws Exception{
                                lifetime.check();
                                try{
                                    var result=runner.prepare(request,new Tools(){
                                        public Path executable(String name)throws IOException{return tools.executable(name);}
                                        public Path pythonInterpreter(Path project,Path source)throws IOException{return tools.pythonInterpreter(project,source);}
                                        public boolean cancelled(){return tools.cancelled()||!lifetime.live;}
                                        public Path provision(String id,List<ExtensionContext.ManagedArtifact> artifacts)throws Exception{
                                            if(cancelled())throw new IOException("Runner cancelled");
                                            Path tool=installManagedTool(id,artifacts);
                                            if(cancelled())throw new IOException("Runner cancelled");
                                            return tool;
                                        }
                                    });lifetime.check();return Objects.requireNonNull(result);
                                }catch(LinkageError|ServiceConfigurationError|AssertionError ex){rethrowFatal(ex);throw new IOException("Extension runner failed: "+failureMessage(ex),ex);}
                            }
                            public List<Diagnostic> onEvent(Event event)throws Exception{
                                if(!lifetime.live)return List.of();
                                try{return List.copyOf(runner.onEvent(event));}
                                catch(LinkageError|ServiceConfigurationError|AssertionError ex){rethrowFatal(ex);throw new IOException("Extension runner callback failed: "+failureMessage(ex),ex);}
                            }
                        },testOnly);stagedRunners.add(entry);return entry;
                    }
                    public void registerFormatter(String language,String title,ExtensionContext.Formatter formatter) {
                        lifetime.check();
                        if (!language.matches("[a-zA-Z0-9_-]+") || title.isBlank() || formatter == null)
                            throw new IllegalArgumentException("Invalid formatter");
                        stagedFormatters.add(new FormatterEntry(language,title,(source,width) -> {
                            lifetime.check();
                            try {
                                String result = formatter.format(source,width);
                                lifetime.check();
                                return result;
                            } catch (LinkageError | ServiceConfigurationError | AssertionError ex) {
                                rethrowFatal(ex);
                                throw new IOException("Extension formatter failed: " + failureMessage(ex), ex);
                            }
                        }));
                    }
                    public void registerNpmLanguageServer(String language,List<String> command,List<String> packages) {
                        lifetime.check();
                        if(packages.isEmpty() || packages.stream().anyMatch(p -> !p.matches("(@[a-z0-9._-]+/)?[a-z0-9._-]+(@[0-9][a-zA-Z0-9.+-]*)?")))
                            throw new IllegalArgumentException("Expected npm package names and optional pinned versions");
                        registerLanguageServer(language,command);
                        npm.put(language,List.copyOf(packages));
                    }
                    public void registerManagedLanguageServer(String language,List<String> command,List<ExtensionContext.ManagedArtifact> values) {
                        lifetime.check();
                        if(values==null||values.isEmpty()||values.stream().anyMatch(a->a==null||a.os()==null||a.arch()==null
                                ||a.url()==null||!a.url().startsWith("https://")||a.sha256()==null||!a.sha256().matches("[a-fA-F0-9]{64}")
                                ||a.executable()==null||a.executable().isBlank()||a.executable().startsWith("/")||a.executable().contains("..")||a.executable().contains(":")))
                            throw new IllegalArgumentException("Expected HTTPS managed artifacts with SHA-256 and package-relative executable paths");
                        registerLanguageServer(language,command);
                        artifacts.put(language,List.copyOf(values));
                    }
                    public void openLanguageExtensions(String language) { lifetime.check(); ServerManager.show(editor,language); }
                    public void openProjectPackages(String language){
                        requireUi();if(lifetime.initializing||!"csharp".equals(language)||!editor.languageExtensionEnabled(language))throw new IllegalStateException("Enable C# language support and invoke a project package command");
                        long generation=workGeneration;String profile=activeProfileOrDefault();Path root=editor.selectedProjectDirectory();
                        NugetManager.show(editor,()->lifetime.live&&workGeneration==generation&&Objects.equals(profile,activeProfileOrDefault())&&Objects.equals(root,editor.selectedProjectDirectory()));
                    }
                    public void registerTheme(String yaml) throws IOException {
                        lifetime.check();
                        if(developerId!=null)throw new IOException("Persistent theme installation is unavailable during developer testing");
                        var theme = new ch.framedev.theme.Theme(Yaml.parse(yaml));
                        var existing = editor.config.themes.get(theme.name());
                        if (existing == null && stagedThemes.containsKey(theme.name())) existing = stagedThemes.get(theme.name()).theme();
                        if (existing != null) {
                            if (existing.equals(theme)) return;
                            throw new IOException("Theme already exists: " + theme.name());
                        }
                        var dir = Yaml.HOME.resolve("themes");
                        Files.createDirectories(dir);
                        String key = UUID.nameUUIDFromBytes((plugin.id() + ":" + theme.name()).getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString();
                        Path installed = dir.resolve("extension-" + key + ".yml");
                        if (Files.exists(installed)) throw new IOException("Extension theme exists: " + theme.name());
                        if (lifetime.initializing) stagedThemes.put(theme.name(), new ThemeContribution(installed, theme));
                        else {
                            Sessions.write(installed, theme.yaml().dump());
                            editor.config.themes.put(theme.name(),theme);
                        }
                    }
                    public void registerCommand(String id, String title, Runnable action) {
                        lifetime.check();
                        if (!id.matches("[a-zA-Z0-9_.-]+") || title.isBlank()) throw new IllegalArgumentException("Invalid command");
                        String key = "extension." + plugin.id() + "." + id;
                        if (editor.actions.containsKey(key)) throw new IllegalArgumentException("Duplicate extension command " + key);
                        Objects.requireNonNull(action);
                        var registered=new AbstractAction(plugin.name()+": "+title){
                            public void actionPerformed(java.awt.event.ActionEvent event){
                                if(!lifetime.live||editor.actions.get(key)!=this)return;
                                try{action.run();}
                                catch(RuntimeException|LinkageError|ServiceConfigurationError|AssertionError ex){
                                    rethrowFatal(ex);
                                    editor.notifyUser(plugin.name()+": Command failed",failureMessage(ex),true);
                                }
                            }
                        };
                        editor.actions.put(key,registered);
                        commands.add(key);
                    }
                });
                if (!schema.isEmpty()) {
                    if (stagedSettings.stream().anyMatch(o->o.id().equals(settingsOwnerId))
                            || settingOwners.values().stream().flatMap(List::stream).anyMatch(o->o.id().equals(settingsOwnerId)))
                        throw new IOException("Duplicate settings owner: "+plugin.id());
                    stagedSettings.add(new ExtensionSettings.Owner(settingsOwnerId,plugin.name(),List.copyOf(schema.values()),schemaVersion[0]));
                }
            }
            if (plugins.isEmpty()) throw new IOException("No extension provider found");
            // Theme imports are staged until all providers in this JAR have activated successfully.
            for (var item : stagedThemes.values()) {
                if (Files.exists(item.path())) throw new IOException("Extension theme exists: " + item.theme().name());
                Sessions.write(item.path(), item.theme().yaml().dump());
                installedThemes.add(item);
                editor.config.themes.put(item.theme().name(),item.theme());
            }
            lifetime.initializing = false;
            loaded.put(name, new Loaded(loader,runtimeSnapshot, lifetime, plugins, commands,List.copyOf(stagedProvisioners),panels,consoles,List.copyOf(stagedEnableActions)));
            languages.put(name,contributed);
            npmInstallers.put(name,npm);
            nativeInstallers.put(name,artifacts);
            settingOwners.put(name,List.copyOf(stagedSettings));
            formatters.put(name,stagedFormatters);
            runners.put(name,stagedRunners);
            workbenchEvents.put(name,List.copyOf(stagedEvents));
            documentEvents.put(name,List.copyOf(stagedDocumentEvents));
            presentation.install(name,stagedPresentation);
            snippetOwners.put(name,List.copyOf(stagedSnippets));contextualActions.putAll(stagedContextActions);refreshContextActions();
            refreshWorkbench(commands);
            // Syntax registrations become visible only after successful JAR activation.
            syntaxByJar.put(name,Map.copyOf(stagedSyntax));
            configurationOwners.put(name,List.copyOf(stagedConfigurations));
            inlineSuggestions.registerTriggers(name,stagedInlineTriggers);
        } catch (Exception | LinkageError | ServiceConfigurationError | AssertionError ex) {
            rethrowFatal(ex);
            lifetime.stop();presentation.remove(name);
            if(!loaded.containsKey(name))removeCommands(commands);
            for (var item : installedThemes.reversed()) {
                try {
                    editor.config.themes.remove(item.theme().name(),item.theme());
                    Files.deleteIfExists(item.path());
                } catch (IOException | RuntimeException cleanup) {
                    ex.addSuppressed(cleanup);
                }
            }
            if(loaded.containsKey(name)){try{unload(name);}catch(RuntimeException cleanup){ex.addSuppressed(cleanup);}}
            else {try{List.copyOf(consoles.values()).forEach(ExtensionConsolePanel::close);consoles.clear();List.copyOf(panels.values()).forEach(editor.terminals::removeTool);panels.clear();}catch(RuntimeException cleanup){ex.addSuppressed(cleanup);}finally{closePluginResources(name,plugins,loader);}}
            throw new IOException("Extension activation failed: " + failureMessage(ex), ex);
        }
    }

    private boolean hasWorkbench(List<String> commands){
        return commands.stream().map(editor.actions::get).filter(Objects::nonNull).anyMatch(action->Boolean.TRUE.equals(action.getValue(Workspace.EXTENSION_MENU))||Boolean.TRUE.equals(action.getValue(Workspace.EXTENSION_TOOLBAR))||Boolean.TRUE.equals(action.getValue(Workspace.EXTENSION_ACTIVITY))||Boolean.TRUE.equals(action.getValue(Workspace.EXTENSION_CONTEXT))||action.getValue(Workspace.EXTENSION_SHORTCUT)!=null);
    }
    private void refreshWorkbench(List<String> commands){if(hasWorkbench(commands))refreshWorkbenchHeader();}
    private void refreshWorkbenchHeader(){
        if(editor.getJMenuBar()!=null){editor.refreshExtensionShortcuts();editor.layoutPanels();editor.setJMenuBar(Workspace.header(editor.actions,editor.config.layout,editor));editor.revalidate();editor.repaint();}
    }
    private void removeCommands(List<String> commands) {
        commands.forEach(id -> {
            contextualActions.remove(id);
            var action = editor.actions.remove(id);
            if (action != null) action.setEnabled(false);
            var input=editor.getRootPane().getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW);
            if(input.keys()!=null)for(KeyStroke key:input.keys())if(Objects.equals(input.get(key),id))input.remove(key);
            editor.getRootPane().getActionMap().remove(id);
        });
    }

    private static void closePluginResources(String name,List<FrameExtension> plugins,URLClassLoader loader) {
        try {
            for (var plugin : plugins.reversed()) {
                try { plugin.close(); }
                catch (Exception | LinkageError | ServiceConfigurationError | AssertionError ex) {
                    rethrowFatal(ex);
                    LOG.log(java.util.logging.Level.WARNING,"Extension cleanup failed: " + name,ex);
                }
            }
        } finally {
            try { loader.close(); }
            catch (IOException | RuntimeException ex) {
                LOG.log(java.util.logging.Level.WARNING,"Extension loader cleanup failed: " + name,ex);
            }
        }
    }

    private void unload(String name) {
        trustedLoaded.remove(name);
        languages.remove(name);
        syntaxByJar.remove(name);
        npmInstallers.remove(name);
        nativeInstallers.remove(name);
        settingOwners.remove(name);
        configurationOwners.remove(name);
        formatters.remove(name);
        runners.remove(name);
        editor.projectRunners.reconcile();
        workbenchEvents.remove(name);
        documentEvents.remove(name);
        snippetOwners.remove(name);
        var entry = loaded.remove(name);
        if (entry == null) return;
        entry.lifetime().stop();presentation.remove(name);
        inlineSuggestions.cancelJar(name);
        closeConfigurationWindows(name);
        List.copyOf(entry.consoles().values()).forEach(ExtensionConsolePanel::close);
        entry.consoles().clear();
        List.copyOf(entry.panels().values()).forEach(editor.terminals::removeTool);
        entry.panels().clear();
        boolean workbench=hasWorkbench(entry.actions());
        removeCommands(entry.actions());
        if(workbench)refreshWorkbenchHeader();
        try{closePluginResources(name,entry.plugins(),entry.loader());}finally{ExtensionArtifact.cleanup(entry.runtimeSnapshot());}
    }
    boolean languageEnabled(String language) {
        String id = ch.framedev.config.LanguagePacks.id(language);
        if (ch.framedev.config.LanguagePacks.forLanguage(id).map(ch.framedev.config.LanguagePacks.Pack::core).orElse(false)) return true;
        return languages.values().stream().anyMatch(map -> map.containsKey(id));
    }
    List<String> languageServerPackages(String language) {
        String id = ch.framedev.config.LanguagePacks.id(language);
        if (id.equals("yaml")) return List.of("yaml-language-server@2.0.0");
        if (id.equals("json")) return List.of("vscode-langservers-extracted@4.10.0");
        return npmInstallers.values().stream().map(map -> map.get(id)).filter(java.util.Objects::nonNull)
                .findFirst().orElse(List.of());
    }
    /** Called on the EDT only; trusted callbacks themselves run on virtual workers. */
    void provisionEnabled(){
        if(editor.config==null||!editor.config.settings.flag("autoUpdateLanguageServers"))return;
        loaded.forEach((name,entry)->{
            if(trustedLoaded.containsKey(name))for(var task:entry.provisioners())queueProvision(name,entry,task,false);
        });
    }

    private void queueProvision(String name,Loaded entry,ProvisionTask task,boolean retry){
        if(loaded.get(name)!=entry||!entry.lifetime().live||!trustedLoaded.containsKey(name)||task.running||(!retry&&task.attempted))return;
        task.attempted=true;task.running=true;
        editor.toolSetupStarted(task, task.title);
        Thread.startVirtualThread(()->{
            Throwable problem=null;
            try (var progress = ch.framedev.config.DownloadProgress.observe(detail -> editor.toolSetupProgress(task,detail))) {if(entry.lifetime().live)task.callback.prepare();}
            catch(Exception|LinkageError|ServiceConfigurationError|AssertionError error){rethrowFatal(error);problem=error;}
            Throwable failure=problem;
            SwingUtilities.invokeLater(()->{
                task.running=false;
                editor.toolSetupFinished(task);
                if(!editor.isDisplayable()||loaded.get(name)!=entry||!entry.lifetime().live)return;
                if(failure==null)editor.notifyUser(task.title,"Extension dependency is ready.",false);
                else editor.notifyUser(task.title+" setup failed",failureMessage(failure),true,"Retry",()->queueProvision(name,entry,task,true));
            });
        });
    }

    Set<String> registeredLanguageIds() {
        var result=new LinkedHashSet<String>();
        languages.values().forEach(map->result.addAll(map.keySet()));
        return Set.copyOf(result);
    }
    List<ExtensionContext.ManagedArtifact> languageServerArtifacts(String language) {
        String id=ch.framedev.config.LanguagePacks.id(language);
        return nativeInstallers.values().stream().map(map->map.get(id)).filter(Objects::nonNull).findFirst().orElse(List.of());
    }

    private void applySyntax() {
        var target=editor.config.languages;
        if(syntaxTarget!=target){
            contributedSyntax.clear();
            syntaxTarget=target;
        }
        // Remove only the objects this host inserted; explicit user YAML remains authoritative.
        contributedSyntax.forEach((extension,definition)->{
            if(target.get(extension)==definition)target.remove(extension);
        });
        contributedSyntax.clear();
        // Filename order is stable across enable order, restart and profile changes.
        new TreeMap<>(syntaxByJar).values().forEach(definitions->definitions.forEach((extension,definition)->{
            if(target.putIfAbsent(extension,definition)==null)contributedSyntax.put(extension,definition);
        }));
    }

    void applyLanguages() {
        if (editor.config == null) return;
        applySyntax(); // Syntax highlighting also works with language servers disabled.
        var target = editor.config.servers;
        if (languageTarget != target) {
            contributedCommands.clear();
            languageTarget = target;
        }
        // Remove only entries this host inserted; configured user/core commands stay intact.
        contributedCommands.forEach((id, command) -> target.remove(id, command));
        contributedCommands.clear();
        if (editor.config.settings.flag("languageServers")) {
            languages.values().forEach(map -> map.forEach((id, command) -> {
                if (!target.containsKey(id)) {
                    target.put(id, command);
                    contributedCommands.put(id, command);
                }
            }));
        }
    }

    String activeProfile() { return profiles.active(); }
    String activeProfileOrDefault(){return profiles==null?ExtensionProfiles.DEFAULT:profiles.active();}
    ProfilePreferences profilePreferences(){return profiles==null?ProfilePreferences.EMPTY:profiles.preferences();}
    void saveProfilePreferences(String expectedProfile,ProfilePreferences original,ProfilePreferences edited)throws IOException {
        if(profiles==null)throw new IOException("Extension profiles are unavailable; reopen Extensions.");
        new Config(editor.actions.keySet(),false).withProfilePreferences(editor.actions.keySet(),edited);
        profiles.savePreferences(expectedProfile,original,edited);
        editor.reload();
    }
    private void applyChangedProfilePreferences(ProfilePreferences previous) {
        if(!previous.equals(profiles.preferences()))editor.reload();
    }
    void createProfile(String name, boolean copy) throws IOException {
        var previous=profiles.preferences();profiles.create(name, copy);invalidateWork();reconcile();applyChangedProfilePreferences(previous);
    }
    void renameProfile(String name) throws IOException { endDeveloperMode();profiles.rename(name);invalidateWork(); }
    void deleteProfile() throws IOException {
        var previous=profiles.preferences();profiles.deleteActive();invalidateWork();reconcile();applyChangedProfilePreferences(previous);
    }
    void selectProfile(String name) throws IOException {
        var previous=profiles.preferences();profiles.select(name);invalidateWork();reconcile();applyChangedProfilePreferences(previous);
    }
    void enableExtension(String name) throws IOException {
        if (!safeName(name)) throw new IOException("Invalid extension filename");
        Path jar = directory.resolve(name);
        checkJar(jar);
        enableWithDigest(name,digest(jar));
    }
    /** Browser trust is scoped to the exact reviewed file and profile. */
    void enableReviewedExtension(String name,String approvedDigest,String profile)throws IOException{
        if(closed||profiles==null||!profiles.active().equals(profile)||!safeName(name))throw new IOException("Extension profile or selection changed; refresh and review again");
        Path jar=directory.resolve(name);
        if(!Files.isRegularFile(jar,LinkOption.NOFOLLOW_LINKS)||!Objects.equals(digest(jar),approvedDigest))
            throw new IOException("Extension JAR changed; refresh and review again");
        checkJar(jar);ExtensionMetadata.requireCompatible(jar);
        // Record the approved digest, never a new hash taken after confirmation.
        enableWithDigest(name,approvedDigest);
    }
    private void enableWithDigest(String name,String hash)throws IOException{
        try{profiles.requireCurrent();}catch(IOException stale){reconcile();throw stale;}
        boolean alreadyLoaded=loaded.containsKey(name);
        profiles.enable(name,hash);
        // An explicit Enable is a retry; unrelated profile mutations do not repeatedly activate broken code.
        failedHashes.remove(name);
        activationFailures.remove(name);
        reconcile();
        if(!alreadyLoaded&&loaded.containsKey(name)){
            editor.notifyUser("Extension enabled",name,false);
            var enabled=loaded.get(name);
            for(Runnable callback:enabled.enableActions()){
                if(loaded.get(name)!=enabled||!enabled.lifetime().live)break;
                try{callback.run();}catch(RuntimeException|LinkageError|AssertionError ex){rethrowFatal(ex);editor.error(new IOException("Extension enable action failed: "+name,ex));}
            }
        }
    }
    void disableExtension(String name) throws IOException { profiles.disable(name); failedHashes.remove(name); activationFailures.remove(name); reconcile(); }
    List<String> installedByIdentity(String id)throws IOException{
        try(var files=Files.list(directory)){
            var result=new ArrayList<String>();
            for(var path:files.filter(p->Files.isRegularFile(p,LinkOption.NOFOLLOW_LINKS)||Files.isSymbolicLink(p)).filter(p->safeName(p.getFileName().toString())).toList()){
                String name=path.getFileName().toString();
                if(id.equals(OfficialExtensionUpdates.identity(name))){result.add(name);continue;}if(Files.isSymbolicLink(path))continue;
                try{var metadata=ExtensionMetadata.read(path);if(metadata!=null&&id.equals(metadata.id()))result.add(name);}
                catch(IOException ignored){}
            }
            return List.copyOf(result);
        }
    }
    String installedExtensionVersion(String name){try{var m=ExtensionMetadata.read(directory.resolve(name));return m==null?"legacy API 1":m.version();}catch(IOException error){return "invalid metadata";}}
    String extensionStatus(String name){return loaded.containsKey(name)?"Enabled":enabled().containsKey(name)?"Needs review":"Disabled";}
    String installOfficial(OfficialExtensionUpdates.Indexed candidate,Path staged)throws Exception{
        if(closed||profiles==null)throw new IOException("Extension profiles unavailable; reopen Extensions before installing");
        String id=candidate.metadata().id(),name=candidate.asset().name();
        if(!safeName(name)||!id.equals(OfficialExtensionUpdates.identity(name))||!OfficialExtensionUpdates.newerCompatible(candidate,null,ExtensionMetadata.frameVersion()))throw new IOException("Incompatible official extension");
        OfficialExtensionUpdates.verify(staged,candidate.asset().hash());
        if(!candidate.metadata().equals(ExtensionMetadata.read(staged)))throw new IOException("Official index and JAR mismatch");
        if(!installedByIdentity(id).isEmpty()||Files.exists(directory.resolve(name),LinkOption.NOFOLLOW_LINKS))throw new IOException("An extension with that identity is already installed");
        publishDisabled(staged,name,candidate.asset().hash(),candidate.metadata());
        return name;
    }
    void installLocal(Path source)throws Exception{
        String name=source.getFileName().toString();if(!safeName(name))throw new IOException("Use a simple .jar filename");
        if(closed||profiles==null)throw new IOException("Extension profiles unavailable");
        String hash=digest(source);publishDisabled(source,name,hash,null);
    }
    /** Clear stale name-based trust BEFORE publishing bytes. A process interrupted before
     * or after the move leaves no automatic trust grant for the newly installed artifact. */
    private void publishDisabled(Path source,String name,String hash,ExtensionMetadata expected)throws Exception{
        Path target=directory.resolve(name);
        if(Files.exists(target,LinkOption.NOFOLLOW_LINKS))throw new IOException("Extension filename already installed");
        Path temp=Files.createTempDirectory(directory,".extension-publish-");Path copy=temp.resolve(name);
        boolean moved=false;
        try{
            ExtensionArtifact.copyVerified(source,copy,hash);
            var inspected=ExtensionJarValidator.inspect(copy);
            if(expected!=null&&!expected.equals(inspected.metadata()))throw new IOException("Official index and verified JAR mismatch");
            profiles.removeEverywhere(name);
            profiles.requireCurrent();
            if(expected!=null&&!installedByIdentity(expected.id()).isEmpty())throw new IOException("An extension with that identity appeared during installation");
            if(!matchesOrdinaryFile(copy,hash))throw new IOException("Verified installation stage changed");
            Files.move(copy,target);moved=true;
            if(!matchesOrdinaryFile(target,hash))throw new IOException("Installed path changed while publishing");
            profiles.requireCurrent();
        }catch(Exception error){
            if(moved)try{
                if(Files.exists(target,LinkOption.NOFOLLOW_LINKS)){
                    if(!matchesOrdinaryFile(target,hash))throw new IOException("Installed path changed during rollback");
                    Files.delete(target);
                }
            }catch(IOException rollback){error.addSuppressed(rollback);throw new IOException("Installation rollback needs attention; inspect "+target.getFileName()+" in Extensions",error);}
            throw error;
        }finally{ExtensionArtifact.cleanup(copy);}
    }
    /** Complete the one-step browser action only for the exact reviewed digest and profile.
     * Installation remains successful/disabled if the profile changed during download.
     */
    String completeOfficialInstall(OfficialExtensionUpdates.Indexed candidate,Path staged,boolean enableAfterInstall,
                                   String reviewedProfile,String reviewedDigest)throws Exception{
        if(!Objects.equals(candidate.asset().hash(),reviewedDigest))
            throw new IOException("Official extension selection changed; refresh and review again");
        String name=installOfficial(candidate,staged);
        if(!enableAfterInstall)return "Installed; disabled until explicitly enabled.";
        if(closed||profiles==null||!Objects.equals(profiles.active(),reviewedProfile))
            return "Installed; profile changed during download. Enable explicitly in the intended profile.";
        try{
            enableReviewedExtension(name,reviewedDigest,reviewedProfile);
        }catch(IOException error){
            return "Installed; enable needs review: "+Objects.toString(error.getMessage(),"Check Extensions.");
        }
        if(!extensionStatus(name).equals("Enabled"))
            return "Installed; activation needs review in Extensions.";
        return "Installed and enabled. Managed language server setup follows your settings in the background.";
    }

    void uninstallExtension(String name)throws IOException{
        if(!safeName(name)||!Files.isRegularFile(directory.resolve(name),LinkOption.NOFOLLOW_LINKS))throw new IOException("Installed extension not found");
        uninstallReviewedExtension(name,digest(directory.resolve(name)),profiles.active());
    }
    void uninstallReviewedExtension(String name,String approvedDigest,String reviewedProfile)throws IOException{
        if(!safeName(name)||profiles==null||!profiles.active().equals(reviewedProfile))throw new IOException("Extension selection/profile changed");
        profiles.requireCurrent();
        Path current=directory.resolve(name);if(!matchesOrdinaryFile(current,approvedDigest))throw new IOException("Extension changed after uninstall review");
        Path backup=Files.createTempFile(directory,".uninstall-",".tmp");
        boolean removed=false;
        try{
            unload(name);
            profiles.requireCurrent();
            if(!matchesOrdinaryFile(current,approvedDigest))throw new IOException("Installed extension changed during shutdown");
            Files.move(current,backup,StandardCopyOption.REPLACE_EXISTING);removed=true;
            if(!matchesOrdinaryFile(backup,approvedDigest))throw new IOException("Uninstall backup changed");
            profiles.removeEverywhere(name);
        }catch(IOException failure){
            if(removed)try{
                if(Files.exists(current,LinkOption.NOFOLLOW_LINKS)||!matchesOrdinaryFile(backup,approvedDigest))throw new IOException("Uninstall path or backup changed; refusing to overwrite");
                Files.move(backup,current);removed=false;
            }catch(IOException rollback){failure.addSuppressed(rollback);throw new IOException("Extension uninstall rollback needs attention: "+backup,failure);}
            reconcile();throw failure;
        }finally{if(!removed)Files.deleteIfExists(backup);}
        failedHashes.remove(name);activationFailures.remove(name);
        applyLanguages();editor.refreshLanguageSupport();Files.deleteIfExists(backup);
    }
    private record SettingsChoice(String label,ExtensionSettings.Owner typed,ConfigurationEntry custom){
        @Override public String toString(){return label;}
    }
    private void showExtensionSettings(java.awt.Window parent,String name){
        var owners=settingOwners.getOrDefault(name,List.of());
        var pages=configurationOwners.getOrDefault(name,List.of());
        var choices=new ArrayList<SettingsChoice>();
        owners.forEach(owner->choices.add(new SettingsChoice("Settings: "+owner.name()+" ("+owner.id()+")",owner,null)));
        pages.forEach(page->choices.add(new SettingsChoice("Custom: "+page.ownerName()+" - "+page.title(),null,page)));
        if(choices.isEmpty()){
            JOptionPane.showMessageDialog(parent,"Select an enabled extension with settings or custom configuration.",
                    "Extension settings",JOptionPane.INFORMATION_MESSAGE);return;
        }
        SettingsChoice selected=choices.getFirst();
        if(choices.size()>1)selected=(SettingsChoice)JOptionPane.showInputDialog(parent,"Choose configuration",
                "Extension settings",JOptionPane.PLAIN_MESSAGE,null,choices.toArray(),selected);
        if(selected==null)return;
        if(selected.custom()!=null)openConfiguration(parent,name,selected.custom());
        else try{ExtensionSettings.show(parent,selected.typed(),()->settingOwners.get(name)==owners);}
        catch(IOException error){editor.error(error);}
    }

    private void openConfiguration(java.awt.Window owner,String jar,ConfigurationEntry entry){
        var key=new ConfigurationKey(jar,entry.id());
        var plugin=loaded.get(jar);
        if(plugin==null||!plugin.lifetime().live||!configurationOwners.getOrDefault(jar,List.of()).contains(entry))return;
        var existing=configurationWindows.get(key);
        if(existing!=null){
            if(existing.dialog().isDisplayable()){existing.dialog().setVisible(true);existing.dialog().toFront();return;}
            closeConfiguration(key,existing);
        }
        if(!openingConfigurations.add(key))return;
        ExtensionContext.ConfigurationPage page=null;
        JDialog dialog=null;
        boolean registered=false;
        try{
            page=Objects.requireNonNull(entry.factory().create(),"Configuration factory returned null");
            if(closed||loaded.get(jar)!=plugin||!plugin.lifetime().live||!configurationOwners.getOrDefault(jar,List.of()).contains(entry))
                return;
            if(page.component().getParent()!=null)throw new IllegalArgumentException("Configuration factory must return a new unparented component");
            dialog=new JDialog(owner,entry.ownerName()+" - "+entry.title(),java.awt.Dialog.ModalityType.MODELESS);
            dialog.setName("extensionConfiguration."+entry.id());
            dialog.getAccessibleContext().setAccessibleName(entry.title());
            dialog.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
            var view=new JPanel(new BorderLayout(0,8));view.setBorder(BorderFactory.createEmptyBorder(px(12),px(12),px(12),px(12)));
            view.add(new JScrollPane(page.component()),BorderLayout.CENTER);
            var window=new ConfigurationWindow(dialog,page);
            var buttons=new JPanel(new FlowLayout(FlowLayout.RIGHT));buttons.add(ProjectTools.button("Close",()->closeConfiguration(key,window)));
            view.add(buttons,BorderLayout.SOUTH);
            dialog.setContentPane(view);
            dialog.addWindowListener(new java.awt.event.WindowAdapter(){
                @Override public void windowClosing(java.awt.event.WindowEvent event){closeConfiguration(key,window);}
                @Override public void windowClosed(java.awt.event.WindowEvent event){closeConfiguration(key,window);}
            });
            dialog.pack();
            dialog.setSize(Math.min(px(900),Math.max(px(420),dialog.getWidth())),Math.min(px(740),Math.max(px(200),dialog.getHeight())));
            dialog.setLocationRelativeTo(owner);
            configurationWindows.put(key,window);registered=true;
            dialog.setVisible(true);
        }catch(Exception|LinkageError|ServiceConfigurationError|AssertionError error){
            rethrowFatal(error);
            editor.error(new IOException("Extension configuration failed: "+failureMessage(error),error));
            if(registered)closeConfiguration(key,configurationWindows.get(key));
        }finally{
            openingConfigurations.remove(key);
            if(!registered){
                if(dialog!=null)dialog.dispose();
                if(page!=null)cleanupConfiguration(page);
            }
        }
    }
    private void cleanupConfiguration(ExtensionContext.ConfigurationPage page){
        try{page.onClose().run();}
        catch(RuntimeException|LinkageError|ServiceConfigurationError|AssertionError error){
            rethrowFatal(error);LOG.log(java.util.logging.Level.WARNING,"Extension configuration cleanup failed",error);
        }
    }
    private void closeConfiguration(ConfigurationKey key,ConfigurationWindow window){
        if(window==null||!configurationWindows.remove(key,window))return;
        try{window.dialog().dispose();}
        catch(RuntimeException|LinkageError|ServiceConfigurationError|AssertionError error){
            rethrowFatal(error);LOG.log(java.util.logging.Level.WARNING,"Extension configuration window disposal failed",error);
        }finally{cleanupConfiguration(window.page());}
    }
    private void closeConfigurationWindows(String jar){
        for(var key:List.copyOf(configurationWindows.keySet()))if(key.jar().equals(jar))
            closeConfiguration(key,configurationWindows.get(key));
    }

    @FunctionalInterface
    private interface ProfileChange { void run() throws IOException; }

    boolean paletteProfileAvailable(){return profiles!=null&&profiles.names().size()>1;}
    boolean paletteUpdatesAvailable(){return profiles!=null&&!updateRunning;}
    void chooseProfile(){
        if(profiles==null||profiles.names().size()<2)return;
        Object selected=JOptionPane.showInputDialog(editor,"Select active extension profile","Switch profile",
                JOptionPane.PLAIN_MESSAGE,null,profiles.names().toArray(String[]::new),profiles.active());
        if(selected instanceof String name&&!name.equals(profiles.active()))
            try{selectProfile(name);}catch(IOException failure){editor.error(failure);}
    }
    void browseOfficial(){
        if(profiles==null){show();return;}
        reconcile();OfficialExtensionBrowser.show(editor,this,directory,()->{});
    }
    void beginDeveloperMode() throws IOException {
        if(closed||profiles==null)throw new IOException("Extension profiles unavailable");
        profiles.requireCurrent();developer.begin(profiles.active());
    }
    ExtensionDeveloperMode developerMode(){return developer;}
    void unloadDeveloper() {
        String name=developer.activeName();
        if(name==null)return;
        unload(name);developer.unloaded();applyLanguages();editor.refreshLanguageSupport();refreshContextActions();
    }
    void endDeveloperMode(){
        if(!developer.enabled())return;
        unloadDeveloper();developer.end();
    }
    void activateDeveloper(ExtensionDeveloperMode.Review review)throws Exception {
        if(closed||profiles==null)throw new IOException("Editor closed or profile unavailable");profiles.requireCurrent();
        if(!installedByIdentity(review.metadata().id()).isEmpty())
            throw new IOException("A regular extension with this identity is installed; keep development separate");
        if(loaded.values().stream().flatMap(e->e.plugins().stream()).anyMatch(p->p.id().equals(review.metadata().id()))
                &&(developer.active()==null||!developer.active().metadata().id().equals(review.metadata().id())))
            throw new IOException("An extension with this identity is active");
        Path snapshot=developer.stage(review,profiles.active());
        unloadDeveloper();
        try{
            activateInternal(snapshot,review.metadata().id(),null);
            developer.activated(snapshot,review);
            applyLanguages();editor.refreshLanguageSupport();refreshContextActions();
            // Test artifacts do not gain persistent trust or auto-run onEnable/provisioner jobs.
        }catch(Exception failure){
            unload(snapshot.getFileName().toString());ExtensionDeveloperMode.cleanup(snapshot);
            applyLanguages();editor.refreshLanguageSupport();
            developer.record("Activation failed; test extension unloaded ("+failure.getClass().getSimpleName()+").");
            throw failure;
        }
    }
    void showDeveloperMode(){ExtensionDeveloperDialog.show(editor,this);}
    void show() {
        if (profiles == null) {
            try { profiles = ExtensionProfiles.open(directory); reconcile(); if(!profiles.preferences().isEmpty())editor.reload(); }
            catch (IOException ex) { editor.error(ex); return; }
        } else reconcile();
        var dialog = new JDialog(editor, "Extensions", true);
        dialog.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        dialog.getRootPane().getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW)
                .put(KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_ESCAPE,0),"closeExtensions");
        dialog.getRootPane().getActionMap().put("closeExtensions",new AbstractAction(){
            @Override public void actionPerformed(java.awt.event.ActionEvent event){dialog.dispose();}
        });
        var model = new DefaultListModel<String>();
        var list = new JList<>(model);
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        ToolTipManager.sharedInstance().registerComponent(list);
        list.getAccessibleContext().setAccessibleName("Installed extensions");
        var profile = new JComboBox<String>();
        profile.getAccessibleContext().setAccessibleName("Active extension profile");
        profile.setPrototypeDisplayValue("Default extension profile");
        var note = new JLabel("Installed JARs are shared; enable trusted extensions independently per profile.");
        var refreshing = new boolean[]{false};
        Runnable refresh = () -> {
            refreshing[0] = true;
            try {
                String selected = list.getSelectedValue();
                profile.setModel(new DefaultComboBoxModel<>(profiles.names().toArray(String[]::new)));
                profile.setSelectedItem(profiles.active());
                model.clear();
                var names = new TreeSet<String>();
                names.addAll(enabled().keySet());
                try (var paths = Files.list(directory)) {
                    paths.filter(p->Files.isRegularFile(p,LinkOption.NOFOLLOW_LINKS)||Files.isSymbolicLink(p)).filter(p -> safeName(p.getFileName().toString()))
                            .forEach(p -> names.add(p.getFileName().toString()));
                } catch (IOException ex) { editor.error(ex); }
                names.forEach(model::addElement);
                if (selected != null) list.setSelectedValue(selected, true);
                note.setText("Profile: " + profiles.active() + "  •  " + loaded.size() + " enabled  •  JARs are shared");
            } finally { refreshing[0] = false; }
        };
        java.util.function.Consumer<ProfileChange> change = operation -> {
            try { operation.run(); }
            catch (Exception ex) { editor.error(ex); }
            finally { refresh.run(); }
        };
        profile.addActionListener(event -> {
            if (!refreshing[0] && profile.getSelectedItem() instanceof String name && !name.equals(profiles.active()))
                change.accept(() -> selectProfile(name));
        });
        var header = new JPanel(new BorderLayout(0, 7));
        header.setBorder(BorderFactory.createEmptyBorder(px(12), px(12), px(8), px(12)));
        var controls = new JPanel(new java.awt.GridLayout(0,3,px(6),px(4)));
        controls.add(new JLabel("Profile"));
        controls.add(profile);
        controls.add(ProjectTools.button("New", () -> {
            var name = new JTextField(20);
            var copy = new JCheckBox("Copy enabled extensions and profile preferences");
            if (JOptionPane.showConfirmDialog(dialog, new Object[]{"Profile name", name, copy},
                    "Create extension profile", JOptionPane.OK_CANCEL_OPTION) != JOptionPane.OK_OPTION) return;
            change.accept(() -> createProfile(name.getText(), copy.isSelected()));
        }));
        controls.add(ProjectTools.button("Rename", () -> {
            String name = JOptionPane.showInputDialog(dialog, "Profile name", profiles.active());
            if (name != null) change.accept(() -> renameProfile(name));
        }));
        controls.add(ProjectTools.button("Delete profile", () -> {
            if (profiles.names().size() == 1) {
                JOptionPane.showMessageDialog(dialog, "Keep at least one extension profile.", "Extension profiles",
                        JOptionPane.INFORMATION_MESSAGE);
                return;
            }
            if (JOptionPane.showConfirmDialog(dialog, "Delete profile '" + profiles.active()
                    + "'? This profile's preferences will also be removed. Installed extensions and other profiles will not be removed.",
                    "Delete profile", JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE) == JOptionPane.YES_OPTION)
                change.accept(this::deleteProfile);
        }));
        var portability=new JPanel(new java.awt.GridLayout(1,3,px(6),px(4)));
        portability.add(ProjectTools.button("Export profile",()->change.accept(()->PortableProfileDialog.exportProfile(dialog,editor,profiles.active(),settingOwners.values().stream().flatMap(List::stream).filter(o->!o.id().startsWith("developer:")).toList()))));
        portability.add(ProjectTools.button("Import profile",()->change.accept(()->PortableProfileDialog.importProfile(dialog,editor,profiles))));
        portability.add(ProjectTools.button("Apply extension preferences",()->change.accept(()->PortableProfileDialog.applyExtensionPreferences(dialog,editor,()->settingOwners.values().stream().flatMap(List::stream).filter(o->!o.id().startsWith("developer:")).toList()))));
        var profileActions=new JPanel(new BorderLayout());profileActions.add(controls,BorderLayout.NORTH);profileActions.add(portability,BorderLayout.SOUTH);
        header.add(profileActions, BorderLayout.NORTH);
        var statusRow=new JPanel(new BorderLayout(px(8),0));statusRow.add(note,BorderLayout.CENTER);
        statusRow.add(ProjectTools.button("Developer mode",()->ExtensionDeveloperDialog.show(dialog,this)),BorderLayout.EAST);
        header.add(statusRow, BorderLayout.SOUTH);
        list.setCellRenderer(new DefaultListCellRenderer() {
            @Override public java.awt.Component getListCellRendererComponent(JList<?> owner,Object value,int index,boolean selected,boolean focus) {
                String name = value.toString();
                String state = loaded.containsKey(name) ? "Enabled" : enabled().containsKey(name)
                        ? (Files.isRegularFile(directory.resolve(name)) ? "Needs review" : "Missing") : "Disabled";
                String details=name; String metadataProblem=null;
                try {
                    if(Files.isSymbolicLink(directory.resolve(name))){state="Linked JAR";metadataProblem="Linked artifacts cannot be trusted; manage the original file manually.";}else if(Files.isRegularFile(directory.resolve(name),LinkOption.NOFOLLOW_LINKS)){
                        var metadata=ExtensionMetadata.read(directory.resolve(name));
                        if(metadata!=null){
                            details=metadata.id()+" "+metadata.version()+" - "+metadata.author();
                            if(!metadata.compatible(ExtensionMetadata.frameVersion(),ExtensionMetadata.API)){state="Incompatible";metadataProblem=metadata.incompatibility();}
                        }else details+=" (legacy API 1)";
                    }
                }catch(IOException ex){state="Invalid metadata";metadataProblem=ex.getMessage();}
                var cell = super.getListCellRendererComponent(owner, state + "  |  " + details, index,selected,focus);
                setToolTipText(metadataProblem!=null?metadataProblem:activationFailures.get(name));
                return cell;
            }
        });
        // FlowLayout reports one preferred row even when its buttons wrap. BorderLayout
        // then clips the wrapped rows on narrow native dialogs (notably Hyprland).
        // Keep the essential actions in their own pinned row and give secondary
        // controls explicit rows so all buttons remain actually reachable.
        var buttons = new JPanel(new java.awt.GridLayout(0,3,px(6),px(5)));
        var essential = new JPanel(new java.awt.GridLayout(1,3,px(6),px(5)));
        buttons.add(ProjectTools.button("Language Extensions", () -> { dialog.dispose(); ServerManager.show(editor); }));
        controls.add(ProjectTools.button("Browse official extensions", () -> OfficialExtensionBrowser.show(editor,this,directory,refresh)));
        buttons.add(ProjectTools.button("Check updates", () -> checkOfficialUpdates(true)));
        buttons.add(ProjectTools.button("Replace with official release", () -> {
            String name=list.getSelectedValue();if(name!=null)adoptOfficialExtension(name,refresh);
        }));
        buttons.add(ProjectTools.button("Validate local JAR", () -> {
            var picker = new JFileChooser();
            picker.setFileFilter(new javax.swing.filechooser.FileNameExtensionFilter("Java extension JAR", "jar"));
            if(picker.showOpenDialog(dialog)!=JFileChooser.APPROVE_OPTION)return;
            try {
                var result=ExtensionJarValidator.inspect(picker.getSelectedFile().toPath());
                JOptionPane.showMessageDialog(dialog,result.report(),"Extension JAR validation",JOptionPane.INFORMATION_MESSAGE);
            }catch(Exception ex){editor.error(ex);}
        }));
        buttons.add(ProjectTools.button("Install JAR", () -> {
            var picker = new JFileChooser();
            picker.setFileFilter(new javax.swing.filechooser.FileNameExtensionFilter("Java extension JAR", "jar"));
            if(picker.showOpenDialog(dialog) != JFileChooser.APPROVE_OPTION) return;
            try {
                Path source = picker.getSelectedFile().toPath();
                String name = source.getFileName().toString();
                if (!safeName(name)) throw new IOException("Use a simple .jar filename");
                installLocal(source);
                checkOfficialUpdates(false);
                refresh.run();
                list.setSelectedValue(name,true);
            } catch (Exception ex) { editor.error(ex); }
        }));
        essential.add(ProjectTools.button("Enable", () -> {
            String name = list.getSelectedValue();
            if (name == null || loaded.containsKey(name)) return;
            try {
                boolean setupSwift=name.equals("frame-swift-lsp.jar")&&ch.framedev.config.WindowsSwiftSetup.needsInstall();
                Path source=directory.resolve(name);checkJar(source);String reviewedDigest=digest(source),reviewedProfile=profiles.active();
                if (JOptionPane.showConfirmDialog(dialog, "Enable " + name + " in '" + reviewedProfile
                        + "'?\nSHA-256: "+reviewedDigest+"\nJava plugins run with your normal account permissions. Only enable trusted code."+(setupSwift?ch.framedev.config.WindowsSwiftSetup.NOTICE:""),
                        "Trust extension", JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE) != JOptionPane.YES_OPTION) return;
                change.accept(() -> {enableReviewedExtension(name,reviewedDigest,reviewedProfile);if(setupSwift&&extensionStatus(name).equals("Enabled"))editor.setupApprovedSwift();});
            } catch (Exception ex) { editor.error(ex); }
        }));
        buttons.add(ProjectTools.button("Extension settings", () -> showExtensionSettings(dialog,list.getSelectedValue())));
        essential.add(ProjectTools.button("Disable", () -> {
            String name = list.getSelectedValue();
            if (name != null) change.accept(() -> disableExtension(name));
        }));
        buttons.add(ProjectTools.button("Uninstall", () -> {
            String name=list.getSelectedValue();if(name==null)return;
            try{
                String hash=digest(directory.resolve(name)),reviewedProfile=profiles.active();
                if(JOptionPane.showConfirmDialog(dialog,"Uninstall "+name+" from all profiles?\nSHA-256: "+hash+"\nExtension settings and other extensions will be retained.","Uninstall extension",JOptionPane.YES_NO_OPTION,JOptionPane.WARNING_MESSAGE)==JOptionPane.YES_OPTION)change.accept(()->uninstallReviewedExtension(name,hash,reviewedProfile));
            }catch(IOException error){editor.error(error);}
        }));
        essential.add(ProjectTools.button("Close", dialog::dispose));
        var footer=new JPanel(new BorderLayout(0,px(6)));
        footer.setBorder(BorderFactory.createEmptyBorder(px(6),px(12),px(10),px(12)));
        footer.add(buttons,BorderLayout.CENTER);footer.add(essential,BorderLayout.SOUTH);
        dialog.add(header, BorderLayout.NORTH);
        dialog.add(new JScrollPane(list), BorderLayout.CENTER);
        dialog.add(footer, BorderLayout.SOUTH);
        refresh.run();
        dialog.setSize(760,500);
        dialog.setLocationRelativeTo(editor);
        dialog.setVisible(true);
    }
    void attachInlineTyping(ch.framedev.editor.DocumentTab tab){inlineSuggestions.attachTyping(tab);}
    void detachInlineTyping(ch.framedev.editor.DocumentTab tab){inlineSuggestions.detachTyping(tab);}
    @Override public void close() { closed=true; endDeveloperMode(); inlineSuggestions.close();for (String name : List.copyOf(loaded.keySet())) unload(name); applyLanguages(); }
}
