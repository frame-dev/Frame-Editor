package ch.framedev.ui;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;

/** Stage every reviewed download before any local mutation; apply in dependency order and stop at the first failure. */
final class ExtensionDependencyExecutor {
    @FunctionalInterface interface StageProvider { Path stage(Path directory,ExtensionDependencyPlan.Step step)throws Exception; }
    record Result(List<String> completed,String failure){Result{completed=List.copyOf(completed);}String report(){return (completed.isEmpty()?"No dependency changes completed.":"Completed: "+String.join(", ",completed))+(failure==null?". Review the selected extension separately.":". Stopped: "+failure+". Refresh and inspect Extensions before retrying.");}}
    private ExtensionDependencyExecutor(){}
    static String profileFingerprint(Path directory)throws IOException{
        var path=directory.resolve("profiles.json");if(!Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS))throw new IOException("Extension profile manifest unavailable; refresh first");return ExtensionHost.digest(path);
    }
    static Map<String,Path> stage(Path directory,ExtensionDependencyPlan.Plan plan,StageProvider provider)throws Exception{
        if(!plan.applicable())throw new IOException("Dependency plan is blocked or has no changes");
        var stages=new LinkedHashMap<String,Path>();
        try{
            for(var step:plan.steps())if(step.action()==ExtensionDependencyPlan.Action.INSTALL||step.action()==ExtensionDependencyPlan.Action.UPDATE){
                Path path=provider.stage(directory,step);
                if(path==null||!path.toAbsolutePath().normalize().getParent().equals(directory.toAbsolutePath().normalize())||!path.getFileName().toString().startsWith(".official-install-")||!Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS))throw new IOException("Invalid private dependency stage path");
                stages.put(step.id(),path);verify(step,path);
            }
            return Map.copyOf(stages);
        }catch(Exception error){cleanup(stages);throw error;}
    }
    private static void verify(ExtensionDependencyPlan.Step step,Path staged)throws IOException{
        if(staged==null)throw new IOException("Missing reviewed stage: "+step.id());
        OfficialExtensionUpdates.verify(staged,step.digest());
        if(!step.metadata().equals(ExtensionJarValidator.inspect(staged).metadata()))throw new IOException("Reviewed extension metadata mismatch: "+step.id());
    }
    static Result apply(ExtensionHost host,Path directory,ExtensionMetadata root,List<OfficialExtensionUpdates.Indexed> catalog,
                        ExtensionDependencyPlan.Plan reviewed,String profileHash,Map<String,Path> staged){
        var done=new ArrayList<String>();
        try{
            if(!reviewed.applicable()||!reviewed.profile().equals(host.activeProfile())||!profileHash.equals(profileFingerprint(directory)))throw new IOException("Extension profile changed; review the plan again");
            // Revalidate all reviewed inventory and staged bytes before touching any installed file.
            var inventory=OfficialExtensionBrowser.installedSnapshot(directory);
            var current=ExtensionDependencyPlan.build(root,host.activeProfile(),reviewed.includeOptional(),catalog,inventory,host::extensionStatus);
            if(!reviewed.equals(current))throw new IOException("Extension inventory or dependency selection changed; review again");
            for(var step:reviewed.steps())if(step.candidate()!=null)verify(step,staged.get(step.id()));
            for(var step:reviewed.steps()){
                if(!reviewed.profile().equals(host.activeProfile())||!reviewed.profile().equals(ExtensionProfiles.open(directory).active()))throw new IOException("Active extension profile changed");
                if(step.installed()!=null){if(!host.installedByIdentity(step.id()).equals(List.of(step.name())))throw new IOException("Installed dependency identity changed: "+step.id());Path old=directory.resolve(step.name());if(!Files.isRegularFile(old,LinkOption.NOFOLLOW_LINKS)||!Objects.equals(step.installed().digest(),ExtensionHost.digest(old)))throw new IOException("Installed dependency changed: "+step.id());}
                if(step.action()==ExtensionDependencyPlan.Action.KEEP){if(!"Enabled".equals(host.extensionStatus(step.name())))throw new IOException("Previously enabled dependency changed: "+step.id());continue;}
                if(step.action()==ExtensionDependencyPlan.Action.INSTALL){String installed=host.installOfficial(step.candidate(),staged.get(step.id()));if(!installed.equals(step.name()))throw new IOException("Installed dependency name changed");}
                if(step.action()==ExtensionDependencyPlan.Action.UPDATE){host.applyOfficialUpdate(new OfficialExtensionUpdates.Staged(new OfficialExtensionUpdates.Update(step.name(),step.installed().digest(),step.candidate().asset()),staged.get(step.id())));}
                if(!"Enabled".equals(host.extensionStatus(step.name())))host.enableReviewedExtension(step.name(),step.digest(),reviewed.profile());
                if(!"Enabled".equals(host.extensionStatus(step.name())))throw new IOException("Dependency activation needs review: "+step.id()+" (installed/updated bytes may remain disabled)");
                done.add(step.action()+" "+step.id()+" "+step.metadata().version());
            }
            return new Result(done,null);
        }catch(Exception error){return new Result(done,Objects.toString(error.getMessage(),error.getClass().getSimpleName()));}
        finally{cleanup(staged);}
    }
    static void cleanup(Map<String,Path> staged){for(var path:staged.values())try{Files.deleteIfExists(path);}catch(IOException ignored){/* Private stage never becomes enabled by itself. */}}
}
