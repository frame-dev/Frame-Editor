package ch.framedev.ui;
import static ch.framedev.config.InterfaceScale.px;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.List;

/** Official, checksum-verified extension discovery. Nothing is installed or enabled merely by browsing. */
final class OfficialExtensionBrowser {
    static void show(Editor editor,ExtensionHost host,Path directory,Runnable changed){
        show(editor,host,directory,changed,()->OfficialExtensionUpdates.catalog(directory),OfficialExtensionUpdates::stageReviewedDependency);
    }
    static String rowText(String id,String available,String installed,String state){return id+"  |  "+(installed==null?"Release "+available:"Installed "+installed+" | Release "+available)+"  |  "+state;}
    @FunctionalInterface interface Catalog { List<OfficialExtensionUpdates.Indexed> load()throws Exception; }
    record Local(String name,ExtensionMetadata metadata,String problem,boolean officialName,boolean linked,String digest){
        String version(){return problem!=null?"Invalid metadata":metadata==null?"Legacy API 1":metadata.version();}
        boolean manageable(){return officialName&&!linked&&(metadata==null||OfficialExtensionUpdates.identity(name).equals(metadata.id()));}
        boolean compatible(){return problem==null&&(metadata==null||metadata.compatible(ExtensionMetadata.frameVersion(),ExtensionMetadata.API));}
    }
    /** Inspect each JAR once, off EDT, and never follow linked extension paths. */
    static Map<String,List<Local>> installedSnapshot(Path directory)throws IOException{
        var result=new TreeMap<String,List<Local>>();
        try(var files=Files.list(directory)){
            for(Path path:files.sorted().toList()){
                String name=path.getFileName().toString();if(!ExtensionProfiles.safeJar(name))continue;
                String official=OfficialExtensionUpdates.identity(name);
                boolean linked=Files.isSymbolicLink(path);
                if(!Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS)&&!linked)continue;
                ExtensionMetadata metadata=null;String problem=null,digest=null;
                if(linked)problem="Linked JAR; manage its source manually.";
                else try{ExtensionHost.checkJar(path);metadata=ExtensionMetadata.read(path);if((metadata!=null||official!=null)&&Files.size(path)<=256L*1024*1024)digest=ExtensionHost.digest(path);}catch(IOException error){problem="Invalid or unreadable Frame JAR/metadata; inspect or replace the file manually.";}
                var local=new Local(name,metadata,problem,official!=null,linked,digest);
                var identities=new LinkedHashSet<String>();if(official!=null)identities.add(official);if(metadata!=null)identities.add(metadata.id());
                for(String id:identities)result.computeIfAbsent(id,ignored->new ArrayList<>()).add(local);
            }
        }
        var copy=new TreeMap<String,List<Local>>();result.forEach((id,items)->copy.put(id,List.copyOf(items)));return Collections.unmodifiableMap(copy);
    }
    static boolean newerRelease(OfficialExtensionUpdates.Indexed entry,List<Local> names){
        if(names.size()!=1)return false;
        Local local=names.getFirst();var candidate=entry.metadata();
        return local.problem()==null&&local.metadata()!=null&&local.manageable()
                &&OfficialExtensionUpdates.newerCompatible(entry,local.metadata(),ExtensionMetadata.frameVersion());
    }
    static boolean needsReview(List<Local> names,String profileState){
        return names.size()>1||names.size()==1&&(!names.getFirst().manageable()||!names.getFirst().compatible()
                ||names.getFirst().metadata()==null||profileState.equals("Needs review"));
    }
    static boolean matches(String query,String... fields){
        String haystack=normalize(String.join(" ",fields));
        for(String token:normalize(query).split("\\s+"))if(!token.isEmpty()&&!haystack.contains(token))return false;
        return true;
    }
    record DependencyStatus(ExtensionMetadata.Dependency dependency,String problem){
        boolean blocking(){return !dependency.optional()&&problem!=null;}
        String display(){return (dependency.optional()?"Optional: ":"Required: ")+dependency.range()+" — "+(problem==null?"Enabled and compatible":problem);}
    }
    static String category(ExtensionMetadata metadata){
        if(!metadata.category().isEmpty())return metadata.category();
        String id=metadata.id();
        if(Set.of("frame-codex","frame-copilot").contains(id))return "ai";
        if(id.endsWith("-formatting"))return "formatting";
        if(Set.of("frame-html-css-lsp","frame-javascript-typescript-lsp","frame-php-lsp").contains(id))return "web";
        if(Set.of("frame-markdown-lsp","frame-toml-lsp").contains(id))return "config";
        return id.endsWith("-lsp")?"languages":"other";
    }
    static String categoryLabel(String category){return switch(category){
        case "languages"->"Programming languages";case "web"->"Web development";case "config"->"Markup & configuration";case "ai"->"AI assistants";case "formatting"->"Formatting";case "tools"->"Developer tools";default->"Other";
    };}
    private static String listOrAll(Collection<String> values,String fallback){return values.isEmpty()?fallback:String.join(", ",new TreeSet<>(values));}
    static String prerequisites(ExtensionMetadata meta){
        String capabilities=meta.requiredCapabilities().isEmpty()?"None declared":String.join(", ",new TreeMap<>(meta.requiredCapabilities()).entrySet().stream().map(e->e.getKey()+" revision "+e.getValue()).toList());
        return "Platforms: "+listOrAll(meta.platforms(),"Not restricted by manifest")+"\nArchitectures: "+listOrAll(meta.architectures(),"Not restricted by manifest")
                +"\nJava: "+(meta.minJavaVersion()==0?"No minimum declared":meta.minJavaVersion()+" or newer")+"\nFrame: "+meta.minFrameVersion()+" to < "+meta.maxFrameVersion()+" | API: "+meta.minApiVersion()+" to < "+meta.maxApiVersion()
                +"\nRequired host capabilities: "+capabilities+"\nDeclared extension capabilities: "+listOrAll(meta.declaredCapabilities(),"None declared");
    }
    static List<DependencyStatus> dependencyStatus(ExtensionMetadata metadata,Map<String,List<Local>> inventory,java.util.function.Function<String,String> profileState){
        if(metadata==null)return List.of();var statuses=new ArrayList<DependencyStatus>();
        for(var dependency:metadata.dependencies()){
            var candidates=inventory.getOrDefault(dependency.id(),List.of());String problem=null;
            if(candidates.isEmpty())problem="Not installed";
            else if(candidates.size()!=1)problem="Multiple installed identities; review locally";
            else {var candidate=candidates.getFirst();
                if(candidate.metadata()==null||candidate.problem()!=null||candidate.linked())problem="Installed dependency identity/version cannot be verified";
                else if(!candidate.metadata().id().equals(dependency.id())||!dependency.accepts(candidate.metadata().version()))problem="Installed version outside required range: "+candidate.version();
                else if(!candidate.compatible())problem="Installed dependency is incompatible";
                else if(!"Enabled".equals(profileState.apply(candidate.name())))problem="Dependency not enabled in active profile";
            }
            statuses.add(new DependencyStatus(dependency,problem));
        }
        return List.copyOf(statuses);
    }
    private static boolean requiresDependencyPlan(ExtensionMetadata root,String profile,List<OfficialExtensionUpdates.Indexed> catalog,Map<String,List<Local>> installed,java.util.function.Function<String,String> state){
        if(root==null||root.dependencies().stream().noneMatch(d->!d.optional()))return false;
        var plan=ExtensionDependencyPlan.build(root,profile,false,catalog,installed,state);
        return !plan.blockers().isEmpty()||plan.applicable();
    }
    private static String normalize(String text){return text.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+"," ").strip();}
    private static String issue(Exception error,String next){
        String message=Objects.toString(error.getMessage(),error.getClass().getSimpleName()).replaceAll("[\\p{Cntrl}]+"," ").strip();
        if(message.length()>260)message=message.substring(0,260)+"...";
        return message+"  |  "+next;
    }
    static void show(Editor editor,ExtensionHost host,Path directory,Runnable changed,Catalog catalog){
        show(editor,host,directory,changed,catalog,OfficialExtensionUpdates::stageReviewedDependency);
    }
    static void show(Editor editor,ExtensionHost host,Path directory,Runnable changed,Catalog catalog,ExtensionDependencyExecutor.StageProvider stageProvider){
        show(editor,host,directory,changed,catalog,stageProvider,OfficialExtensionHistory::fetch,ExtensionVersionReview::stage);
    }
    @FunctionalInterface interface HistoryProvider{OfficialExtensionHistory.Snapshot load(Path directory,String id)throws Exception;}
    @FunctionalInterface interface VersionStage{Path stage(Path directory,ExtensionVersionReview.Review review)throws Exception;}
    static void show(Editor editor,ExtensionHost host,Path directory,Runnable changed,Catalog catalog,ExtensionDependencyExecutor.StageProvider stageProvider,HistoryProvider historyProvider,VersionStage versionStage){
        var dialog=new JDialog(editor,"Official Extension Browser",true);
        var model=new DefaultListModel<OfficialExtensionUpdates.Indexed>();
        var list=new JList<>(model);list.setName("officialExtensionList");list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.setFixedCellHeight(Math.max(px(28),list.getFontMetrics(list.getFont()).getHeight()+px(10)));
        var search=new JTextField(24);search.setName("officialExtensionSearch");search.getAccessibleContext().setAccessibleName("Search official extensions");search.setToolTipText("Search identity, author, version, category, platforms, architecture, prerequisites, dependencies and status; all words must match.");
        var filter=new JComboBox<>(new String[]{"All extensions","Installed","Available","Compatible releases","Update available","Needs review","Incompatible","Enabled","Missing dependency"});filter.setName("officialExtensionFilter");
        var categoryFilter=new JComboBox<>(new String[]{"All categories","Programming languages","Web development","Markup & configuration","AI assistants","Formatting","Developer tools","Other"});categoryFilter.setName("officialExtensionCategory");
        var status=new JLabel("Loading verified release index...");status.setName("officialExtensionStatus");
        status.addPropertyChangeListener("text",event->status.setToolTipText(status.getText()));
        var count=new JLabel(" ");count.setName("officialExtensionMatches");
        var detail=new JTextArea(9,40);detail.setName("officialExtensionDetail");detail.setEditable(false);detail.setLineWrap(true);detail.setWrapStyleWord(true);detail.setMargin(new Insets(px(8),px(10),px(8),px(10)));
        var values=new ArrayList<OfficialExtensionUpdates.Indexed>();var installed=new HashMap<String,List<Local>>();
        var busy=new boolean[]{false};var catalogFresh=new boolean[]{false};var inventoryReady=new boolean[]{false};
        JButton install=new JButton("Install & Enable"),enable=new JButton("Enable in profile"),uninstall=new JButton("Uninstall"),reload=new JButton("Refresh"),planButton=new JButton("Review dependencies"),historyButton=new JButton("Versions / changelog");
        install.setName("officialInstall");enable.setName("officialEnable");uninstall.setName("officialUninstall");reload.setName("officialRefresh");planButton.setName("officialDependencyPlan");historyButton.setName("officialVersionHistory");
        java.util.function.Function<OfficialExtensionUpdates.Indexed,List<Local>> locals=entry->installed.getOrDefault(entry.metadata().id(),List.of());
        java.util.function.Function<List<Local>,String> profileState=names->names.isEmpty()?"Available":names.size()>1?"Multiple installed":host.extensionStatus(names.getFirst().name());
        java.util.function.Function<OfficialExtensionUpdates.Indexed,String> state=entry->{
            var names=locals.apply(entry);String result=inventoryReady[0]?profileState.apply(names):"Local inventory pending/unavailable";
            if(!entry.metadata().compatible(ExtensionMetadata.frameVersion(),ExtensionMetadata.API))result+=" | Incompatible release";
            if(names.size()==1){
                var local=names.getFirst();
                if(!local.manageable())result+=" | Manual JAR";
                else if(local.problem()!=null)result+=" | Invalid metadata";
                else if(!local.compatible())result+=" | Installed incompatible";
                else if(local.metadata()==null)result+=" | Legacy";
                if(newerRelease(entry,names))result+=" | Update available (compatible release)";
                else if(local.metadata()!=null&&ExtensionMetadata.compare(local.metadata().version(),entry.metadata().version())>0)result+=" | Installed version newer";
            }
            if(inventoryReady[0]&&(dependencyStatus(entry.metadata(),installed,host::extensionStatus).stream().anyMatch(DependencyStatus::blocking)||names.stream().anyMatch(l->dependencyStatus(l.metadata(),installed,host::extensionStatus).stream().anyMatch(DependencyStatus::blocking))))result+=" | Missing dependency";
            if(!catalogFresh[0])result+=" | Last catalog";
            return result;
        };
        Runnable select=()->{
            var selected=list.getSelectedValue();
            var names=selected==null?List.<Local>of():locals.apply(selected);
            var local=names.size()==1?names.getFirst():null;
            boolean compatible=selected!=null&&selected.metadata().compatible(ExtensionMetadata.frameVersion(),ExtensionMetadata.API);
            boolean ready=!busy[0]&&inventoryReady[0];
            boolean missing=selected!=null&&compatible&&requiresDependencyPlan(selected.metadata(),host.activeProfile(),values,installed,host::extensionStatus);
            boolean localMissing=local!=null&&local.compatible()&&requiresDependencyPlan(local.metadata(),host.activeProfile(),values,installed,host::extensionStatus);
            install.setEnabled(ready&&catalogFresh[0]&&compatible&&names.isEmpty()&&!missing);
            enable.setEnabled(ready&&catalogFresh[0]&&local!=null&&local.manageable()&&local.compatible()&&local.digest()!=null&&!localMissing&&!profileState.apply(names).equals("Enabled"));
            uninstall.setEnabled(ready&&catalogFresh[0]&&local!=null&&local.manageable()&&local.digest()!=null);
            planButton.setEnabled(ready&&catalogFresh[0]&&selected!=null&&(!selected.metadata().dependencies().isEmpty()||local!=null&&local.metadata()!=null&&!local.metadata().dependencies().isEmpty()));
            reload.setEnabled(!busy[0]);historyButton.setEnabled(!busy[0]&&selected!=null);
            if(selected==null){detail.setText(values.isEmpty()?"No verified catalog loaded. Select Refresh to retry.":"No matches. Change search or filter.");return;}
            var m=selected.metadata();
            StringBuilder text=new StringBuilder(m.id()+" "+m.version()+" by "+m.author()+"\nCategory: "+categoryLabel(category(m))+"\nCatalog: "+(compatible?"Compatible release":m.incompatibility())+"\n"+prerequisites(m));
            if(!m.description().isEmpty())text.append("\n").append(m.description());
            if(inventoryReady[0]){var deps=dependencyStatus(m,installed,host::extensionStatus);
                if(deps.isEmpty())text.append("\nExtension dependencies: None declared");else for(var dep:deps)text.append("\n").append(dep.display());
                if(missing)text.append("\nMissing dependency: Review dependencies to select and approve required actions before installing or enabling this release.");
                if(localMissing){text.append("\nInstalled release requires dependencies:");for(var dep:dependencyStatus(local.metadata(),installed,host::extensionStatus))text.append("\n").append(dep.display());}
            }
            if(!catalogFresh[0])text.append("\nCatalog is stale. Refresh before installing.");
            if(!inventoryReady[0])text.append("\nLocal inventory unavailable. Actions disabled until refresh succeeds.");
            if(names.isEmpty())text.append("\nNot installed. Installation does not enable JVM code.");
            else for(var item:names){
                text.append("\nInstalled: ").append(item.name()).append(" (").append(item.version()).append("); ").append(host.extensionStatus(item.name()));
                if(item.problem()!=null)text.append(". ").append(item.problem());
                else if(item.metadata()!=null&&!item.compatible())text.append(". ").append(item.metadata().incompatibility());
                if(!item.manageable())text.append(". Manual JAR; manage it in Extensions.");
            }
            if(names.size()>1)text.append("\nDuplicate identities: resolve in Extensions before installing, enabling or uninstalling here.");
            if(newerRelease(selected,names))text.append("\nNewer compatible release exists. Use Versions / changelog to review an exact version. Custom JARs are unchanged.");
            else if(local!=null&&local.metadata()==null&&local.manageable())text.append("\nLegacy JAR: use Extensions > Replace with official release only after explicit review.");
            if(local!=null&&profileState.apply(names).equals("Needs review"))text.append("\nReview trust/activation in Extensions. Incompatible or invalid JARs cannot be enabled here.");
            detail.setText(text.toString());detail.setCaretPosition(0);
        };
        Runnable repaint=()->{
            String query=search.getText();
            String selectedId=list.getSelectedValue()==null?null:list.getSelectedValue().metadata().id();model.clear();
            int selectedIndex=-1;
            for(var entry:values){
                var meta=entry.metadata();var names=locals.apply(entry);boolean present=!names.isEmpty(),compatible=meta.compatible(ExtensionMetadata.frameVersion(),ExtensionMetadata.API);
                String versions=String.join(" ",names.stream().map(Local::version).toList());
                String filenames=String.join(" ",names.stream().map(Local::name).toList());
                if(!matches(query,meta.id(),meta.version(),meta.author(),meta.description(),categoryLabel(category(meta)),category(meta),prerequisites(meta),versions,filenames,state.apply(entry),String.join(" ",dependencyStatus(meta,installed,host::extensionStatus).stream().map(DependencyStatus::display).toList())))continue;
                if(categoryFilter.getSelectedIndex()!=0&&!categoryLabel(category(meta)).equals(categoryFilter.getSelectedItem()))continue;
                if(switch(filter.getSelectedIndex()){
                    case 1->!present;case 2->present;case 3->!compatible;case 4->!newerRelease(entry,names);
                    case 5->!needsReview(names,profileState.apply(names));case 6->compatible&&names.stream().allMatch(Local::compatible);
                    case 7->!"Enabled".equals(profileState.apply(names));case 8->!inventoryReady[0]||dependencyStatus(meta,installed,host::extensionStatus).stream().noneMatch(DependencyStatus::blocking)&&names.stream().noneMatch(l->dependencyStatus(l.metadata(),installed,host::extensionStatus).stream().anyMatch(DependencyStatus::blocking));default->false;
                })continue;
                if(meta.id().equals(selectedId))selectedIndex=model.size();model.addElement(entry);
            }
            list.setSelectedIndex(selectedIndex>=0?selectedIndex:model.isEmpty()?-1:0);
            count.setText(model.size()+" of "+values.size()+" shown");select.run();
        };
        // Every refresh owns one immutable snapshot. No filesystem reads in cell
        // renderers, filters, or selection changes. Keep stale data read-only.
        java.util.function.Consumer<String> refreshInstalled=message->{
            busy[0]=true;inventoryReady[0]=false;status.setText(message+" | Reading local inventory...");select.run();
            Thread.startVirtualThread(()->{
                Map<String,List<Local>> snapshot=Map.of();Exception error=null;
                try{snapshot=installedSnapshot(directory);}catch(Exception failure){error=failure;}
                var result=snapshot;var problem=error;
                SwingUtilities.invokeLater(()->{
                    if(!dialog.isDisplayable())return;
                    busy[0]=false;
                    if(problem!=null){status.setText("Local inventory unavailable: "+issue(problem,"Refresh; check folder permissions."));select.run();return;}
                    installed.clear();installed.putAll(result);inventoryReady[0]=true;status.setText(message);repaint.run();
                });
            });
        };
        list.setCellRenderer(new DefaultListCellRenderer(){
            @Override public Component getListCellRendererComponent(JList<?> owner,Object value,int index,boolean selected,boolean focus){
                var entry=(OfficialExtensionUpdates.Indexed)value;var m=entry.metadata();var names=locals.apply(entry);
                String local=names.size()==1?names.getFirst().version():names.size()>1?"Multiple":null;
                String row=rowText(m.id()+" · "+categoryLabel(category(m))+" · "+m.author(),m.version(),local,state.apply(entry));
                // Disable HTML interpretation of arbitrary labels.
                var cell=super.getListCellRendererComponent(owner,row,index,selected,focus);putClientProperty("html.disable",Boolean.TRUE);setToolTipText(row);return cell;
            }
        });
        list.addListSelectionListener(e->select.run());
        search.getDocument().addDocumentListener(new DocumentListener(){public void insertUpdate(DocumentEvent e){repaint.run();}public void removeUpdate(DocumentEvent e){repaint.run();}public void changedUpdate(DocumentEvent e){repaint.run();}});
        filter.addActionListener(e->repaint.run());categoryFilter.addActionListener(e->repaint.run());
        reload.addActionListener(e->{
            busy[0]=true;catalogFresh[0]=false;inventoryReady[0]=false;status.setText("Loading verified release index...");select.run();
            Thread.startVirtualThread(()->{
                List<OfficialExtensionUpdates.Indexed> result=List.of();Exception failure=null;
                try{result=catalog.load();try{OfficialExtensionHistory.saveCatalog(directory,result);}catch(IOException ignored){}}catch(Exception error){failure=error;result=OfficialExtensionHistory.cachedCatalog(directory);}
                var entries=result;var problem=failure;
                SwingUtilities.invokeLater(()->{
                    if(!dialog.isDisplayable())return;
                    if(problem!=null){if(!entries.isEmpty()){values.clear();values.addAll(entries);}refreshInstalled.accept("Catalog unavailable: "+issue(problem,"Refresh and check internet connection; cached inventory is display-only."));return;}
                    values.clear();values.addAll(entries.stream().sorted(Comparator.comparing(item->item.metadata().id())).toList());catalogFresh[0]=true;
                    refreshInstalled.accept(values.size()+" official extensions | Profile: "+host.activeProfile());
                });
            });
        });
        historyButton.addActionListener(e->{
            var selected=list.getSelectedValue();if(selected==null||!historyButton.isEnabled())return;
            String id=selected.metadata().id();busy[0]=true;status.setText("Loading official version history...");select.run();
            Thread.startVirtualThread(()->{
                OfficialExtensionHistory.Snapshot snapshot;try(var progress=ch.framedev.config.DownloadProgress.observe(progressText->SwingUtilities.invokeLater(()->{if(dialog.isDisplayable())status.setText(progressText);}))){snapshot=historyProvider.load(directory,id);}catch(Exception failure){snapshot=OfficialExtensionHistory.cachedHistory(directory,id);}
                var history=snapshot;SwingUtilities.invokeLater(()->{
                    if(!dialog.isDisplayable())return;
                    var review=ExtensionVersionReview.show(dialog,directory,history,host.activeProfile());
                    if(review==null){busy[0]=false;status.setText(history.fresh()?"Version history closed.":"Offline cached version history; no changes applied.");select.run();return;}
                    status.setText("Downloading approved official version...");
                    Thread.startVirtualThread(()->{
                        Path staged=null;Exception error=null;
                        try(var progress=ch.framedev.config.DownloadProgress.observe(progressText->SwingUtilities.invokeLater(()->{if(dialog.isDisplayable())status.setText(progressText);}))){staged=versionStage.stage(directory,review);}catch(Exception failure){error=failure;}
                        var file=staged;var problem=error;
                        SwingUtilities.invokeLater(()->{
                            String message;try{if(!dialog.isDisplayable())return;if(problem!=null)throw problem;
                                ExtensionVersionReview.apply(host,directory,history,review,file);message=review.action()+" completed: "+id+" "+review.version().indexed().metadata().version();changed.run();
                            }catch(Exception failure){message="Version change failed: "+issue(failure,"Refresh and review before retrying.");}
                            finally{if(file!=null)try{Files.deleteIfExists(file);}catch(IOException ignored){}}
                            refreshInstalled.accept(message);
                        });
                    });
                });
            });
        });
        planButton.addActionListener(e->{
            var selected=list.getSelectedValue();if(selected==null||!planButton.isEnabled())return;
            var names=locals.apply(selected);var local=names.size()==1?names.getFirst():null;
            ExtensionMetadata root=selected.metadata();
            if(local!=null&&local.metadata()!=null&&!local.metadata().equals(root)){
                Object[] options={"Installed "+local.version(),"Catalog release "+root.version(),"Cancel"};
                int choice=JOptionPane.showOptionDialog(dialog,"Which extension version should the dependency plan satisfy?","Choose dependency target",JOptionPane.DEFAULT_OPTION,JOptionPane.QUESTION_MESSAGE,null,options,options[0]);
                if(choice!=0&&choice!=1)return;if(choice==0)root=local.metadata();
            }
            var target=root;var catalogSnapshot=List.copyOf(values);var inventorySnapshot=Map.copyOf(installed);String reviewedProfile=host.activeProfile();String profileHash;
            try{profileHash=ExtensionDependencyExecutor.profileFingerprint(directory);}catch(IOException failure){status.setText("Cannot review dependencies: "+issue(failure,"Refresh and retry."));return;}
            var plan=ExtensionDependencyReview.show(dialog,optional->ExtensionDependencyPlan.build(target,reviewedProfile,optional,catalogSnapshot,inventorySnapshot,host::extensionStatus));
            if(plan==null)return;
            busy[0]=true;status.setText("Staging approved dependency artifacts...");select.run();
            Thread.startVirtualThread(()->{
                Map<String,Path> staged=Map.of();Exception error=null;
                try(var progress=ch.framedev.config.DownloadProgress.observe(progressText->SwingUtilities.invokeLater(()->{if(dialog.isDisplayable())status.setText(progressText);}))){
                    staged=ExtensionDependencyExecutor.stage(directory,plan,stageProvider);
                }catch(Exception problem){error=problem;}
                var files=staged;var failure=error;
                SwingUtilities.invokeLater(()->{
                    if(!dialog.isDisplayable()){ExtensionDependencyExecutor.cleanup(files);return;}
                    String message;
                    if(failure!=null){ExtensionDependencyExecutor.cleanup(files);message="No dependency changes applied: "+issue(failure,"Refresh and review again.");}
                    else {var result=ExtensionDependencyExecutor.apply(host,directory,target,catalogSnapshot,plan,profileHash,files);message=result.report();changed.run();}
                    refreshInstalled.accept(message);
                });
            });
        });
        install.addActionListener(e->{
            var entry=list.getSelectedValue();if(entry==null||!install.isEnabled())return;
            String reviewedProfile=host.activeProfile();
            String reviewedDigest=entry.asset().hash();
            boolean setupSwift=entry.metadata().id().equals("frame-swift-lsp")&&ch.framedev.config.WindowsSwiftSetup.needsInstall();
            Object[] options={"Install & Enable","Install only (disabled)","Cancel"};
            int choice=JOptionPane.showOptionDialog(dialog,
                    "Install verified official "+entry.metadata().id()+" "+entry.metadata().version()+"?\n"
                            +"Profile: "+reviewedProfile+"\nSHA-256: "+reviewedDigest+"\n"
                            +"Enabling runs Java extension code with your account privileges. Only enable trusted code.\n"
                            +"If language servers and automatic updates are enabled, all registered managed servers\n"
                            +"will be prepared in the background. Install only keeps the extension disabled."+(setupSwift?ch.framedev.config.WindowsSwiftSetup.NOTICE:""),
                    "Install & trust official extension",JOptionPane.DEFAULT_OPTION,JOptionPane.WARNING_MESSAGE,
                    null,options,options[0]);
            if(choice!=0&&choice!=1)return;
            boolean enableAfterInstall=choice==0;
            busy[0]=true;status.setText("Downloading and verifying official JAR...");select.run();
            Thread.startVirtualThread(()->{
                Path staged=null;Exception error=null;
                try(var progress=ch.framedev.config.DownloadProgress.observe(progressText -> SwingUtilities.invokeLater(() -> {
                    if(dialog.isDisplayable())status.setText(progressText);
                }))){staged=OfficialExtensionUpdates.stageInstall(directory,entry);}catch(Exception problem){error=problem;}
                var file=staged;var failure=error;
                SwingUtilities.invokeLater(()->{
                    String message;
                    try{if(!dialog.isDisplayable())return;if(failure!=null)throw failure;
                        message=host.completeOfficialInstall(entry,file,enableAfterInstall,reviewedProfile,reviewedDigest);changed.run();
                        if(setupSwift&&enableAfterInstall&&message.startsWith("Installed and enabled."))editor.setupApprovedSwift();
                    }catch(Exception problem){message="Installation failed: "+issue(problem,"Refresh, inspect Extensions, then retry.");}
                    finally{if(file!=null)try{Files.deleteIfExists(file);}catch(Exception ignored){}}
                    refreshInstalled.accept(message);
                });
            });
        });
        enable.addActionListener(e->{
            var entry=list.getSelectedValue();if(entry==null||!enable.isEnabled())return;var names=locals.apply(entry);if(names.size()!=1)return;
            var local=names.getFirst();String name=local.name(),profile=host.activeProfile(),approvedDigest=local.digest();
            boolean setupSwift=entry.metadata().id().equals("frame-swift-lsp")&&ch.framedev.config.WindowsSwiftSetup.needsInstall();
            if(JOptionPane.showConfirmDialog(dialog,"Enable "+name+" ("+local.version()+") in "+profile+"?\nSHA-256: "+approvedDigest+"\nJava extensions execute with your account privileges. Only enable trusted code."+(setupSwift?ch.framedev.config.WindowsSwiftSetup.NOTICE:""),"Trust extension",JOptionPane.YES_NO_OPTION,JOptionPane.WARNING_MESSAGE)!=JOptionPane.YES_OPTION)return;
            String message;
            try{host.enableReviewedExtension(name,approvedDigest,profile);message="Extension "+host.extensionStatus(name);changed.run();if(setupSwift&&host.extensionStatus(name).equals("Enabled"))editor.setupApprovedSwift();}
            catch(Exception error){message="Enable failed: "+issue(error,"Inspect Extensions and Extension Console; review trust before retrying.");}
            refreshInstalled.accept(message);
        });
        uninstall.addActionListener(e->{
            var entry=list.getSelectedValue();if(entry==null||!uninstall.isEnabled())return;var names=locals.apply(entry);if(names.size()!=1)return;
            String name=names.getFirst().name(),hash=names.getFirst().digest(),reviewedProfile=host.activeProfile();
            if(JOptionPane.showConfirmDialog(dialog,"Uninstall "+name+" from all profiles?\nSHA-256: "+hash+"\nExtension settings and other profiles will be retained.","Uninstall extension",JOptionPane.YES_NO_OPTION,JOptionPane.WARNING_MESSAGE)!=JOptionPane.YES_OPTION)return;
            String message;
            try{host.uninstallReviewedExtension(name,hash,reviewedProfile);message="Uninstalled.";changed.run();}
            catch(Exception error){message="Uninstall failed: "+issue(error,"Inspect Extensions; close other Frame windows if the JAR is locked.");}
            refreshInstalled.accept(message);
        });
        var header=new JPanel(new BorderLayout(0,px(6)));
        var title=Workspace.label("Official extensions",19,Font.BOLD);
        header.add(title,BorderLayout.NORTH);
        var controls=new JPanel(new DockStyle.WrapFlow(px(5),px(3)));
        controls.add(new JLabel("Search"));controls.add(search);controls.add(filter);controls.add(categoryFilter);controls.add(reload);
        header.add(controls,BorderLayout.CENTER);
        count.setForeground(ch.framedev.theme.ThemePalette.muted(ch.framedev.theme.ThemePalette.surface()));
        header.add(count,BorderLayout.SOUTH);
        var footer=new JPanel(new BorderLayout(0,px(6)));
        footer.add(new JScrollPane(detail),BorderLayout.NORTH);
        status.setBorder(BorderFactory.createEmptyBorder(px(2),px(2),px(2),px(2)));
        footer.add(status,BorderLayout.CENTER);
        var actions=new JPanel(new java.awt.GridLayout(0,3,px(7),px(4)));
        actions.add(install);actions.add(enable);actions.add(uninstall);actions.add(planButton);actions.add(historyButton);
        var close=new JButton("Close");close.addActionListener(e->dialog.dispose());actions.add(close);
        footer.add(actions,BorderLayout.SOUTH);
        var page=new JPanel(new BorderLayout(0,px(10)));
        page.setBorder(BorderFactory.createEmptyBorder(px(14),px(16),px(12),px(16)));
        page.add(header,BorderLayout.NORTH);page.add(new JScrollPane(list),BorderLayout.CENTER);page.add(footer,BorderLayout.SOUTH);
        dialog.setContentPane(page);
        dialog.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        dialog.setSize(px(900),px(650));dialog.setMinimumSize(new Dimension(px(520),px(430)));dialog.setLocationRelativeTo(editor);
        select.run();SwingUtilities.invokeLater(reload::doClick);dialog.setVisible(true);
    }
}