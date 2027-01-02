package ch.framedev.ui;

import java.util.*;
import java.util.function.Function;

/** Bounded deterministic dependency planning over a verified catalog and an immutable local/profile snapshot. */
final class ExtensionDependencyPlan {
    enum Action { KEEP, ENABLE, INSTALL, UPDATE }
    record Step(Action action,ExtensionMetadata metadata,OfficialExtensionUpdates.Indexed candidate,OfficialExtensionBrowser.Local installed,String previousState) {
        String id(){return metadata.id();}
        String name(){return installed==null?candidate.asset().name():installed.name();}
        String digest(){return candidate==null?installed.digest():candidate.asset().hash();}
        String description(){return action+" "+id()+" "+metadata.version()+" ("+name()+")"+(action==Action.UPDATE?" from "+installed.version()+"\n  Previous SHA-256: "+installed.digest():"")+"\n  SHA-256: "+Objects.toString(digest(),"manual installed artifact")+(action==Action.KEEP?"; already enabled":"");}
    }
    record Plan(String root,String profile,boolean includeOptional,List<OfficialExtensionBrowser.Local> rootInventory,List<Step> steps,List<String> blockers,List<String> omittedOptional,Map<String,List<String>> ranges){
        Plan{rootInventory=List.copyOf(rootInventory);steps=List.copyOf(steps);blockers=List.copyOf(blockers);omittedOptional=List.copyOf(omittedOptional);var copy=new TreeMap<String,List<String>>();ranges.forEach((id,items)->copy.put(id,List.copyOf(items)));ranges=Map.copyOf(copy); }
        boolean applicable(){return blockers.isEmpty()&&steps.stream().anyMatch(s->s.action()!=Action.KEEP);}
        String report(){var text=new StringBuilder("Dependencies for "+root+" | Profile: "+profile+"\nDependency order (first to last):\n");
            if(steps.isEmpty())text.append("No dependency actions.\n");else for(var step:steps){text.append(step.description()).append('\n');for(String range:ranges.getOrDefault(step.id(),List.of()))text.append("  ").append(range).append('\n');}
            if(!omittedOptional.isEmpty())text.append("\nOptional dependencies not selected:\n").append(String.join("\n",omittedOptional)).append('\n');
            if(!blockers.isEmpty())text.append("\nBlocked:\n").append(String.join("\n",blockers)).append('\n');
            text.append("\nApplying explicitly enables required new/reviewed dependencies in the selected profile. Updates replace only known official artifacts and update matching existing trusted profile digests; disabled profiles are not enabled. Java extensions execute with your account privileges. The selected root extension is installed/enabled separately. A failure stops subsequent steps and reports any already completed ones.");return text.toString();}
    }
    private record Choice(ExtensionMetadata metadata,OfficialExtensionBrowser.Local installed,OfficialExtensionUpdates.Indexed candidate,String state){
        Step step(){Action action=candidate!=null?(installed==null?Action.INSTALL:Action.UPDATE):"Enabled".equals(state)?Action.KEEP:Action.ENABLE;return new Step(action,metadata,candidate,installed,state);}
    }
    private final ExtensionMetadata root;
    private final String profile;
    private final boolean optional;
    private final Map<String,OfficialExtensionUpdates.Indexed> catalog;
    private final Map<String,List<OfficialExtensionBrowser.Local>> local;
    private final Function<String,String> state;
    private int attempts;
    private String lastProblem="No compatible dependency selection";
    private ExtensionDependencyPlan(ExtensionMetadata root,String profile,boolean optional,List<OfficialExtensionUpdates.Indexed> catalog,Map<String,List<OfficialExtensionBrowser.Local>> local,Function<String,String> state){
        this.root=root;this.profile=profile;this.optional=optional;this.local=local;this.state=state;this.catalog=new TreeMap<>();
        for(var entry:catalog)if(this.catalog.put(entry.metadata().id(),entry)!=null)throw new IllegalArgumentException("Duplicate catalog identity");
    }
    static Plan build(ExtensionMetadata root,String profile,boolean optional,List<OfficialExtensionUpdates.Indexed> catalog,Map<String,List<OfficialExtensionBrowser.Local>> local,Function<String,String> state){
        var solver=new ExtensionDependencyPlan(root,profile,optional,catalog,local,state);
        if(!root.compatible(ExtensionMetadata.frameVersion(),ExtensionMetadata.API))return new Plan(root.id()+" "+root.version(),profile,optional,local.getOrDefault(root.id(),List.of()),List.of(),List.of(root.incompatibility()),List.of(),Map.of());
        var chosen=new LinkedHashMap<String,Choice>();chosen.put(root.id(),new Choice(root,null,null,"Root"));
        var result=solver.solve(chosen);
        if(result==null)return new Plan(root.id()+" "+root.version(),profile,optional,local.getOrDefault(root.id(),List.of()),List.of(),List.of(solver.lastProblem),solver.omitted(chosen),Map.of());
        var steps=new ArrayList<Step>();var visited=new HashSet<String>();solver.order(root.id(),result,visited,steps);
        return new Plan(root.id()+" "+root.version(),profile,optional,local.getOrDefault(root.id(),List.of()),steps,List.of(),solver.omitted(result),solver.reviewRanges(result));
    }
    private boolean selected(ExtensionMetadata.Dependency d){return !d.optional()||optional;}
    private Map<String,List<ExtensionMetadata.Dependency>> constraints(Map<String,Choice> chosen){
        var result=new TreeMap<String,List<ExtensionMetadata.Dependency>>();for(var c:chosen.values())for(var d:c.metadata().dependencies())if(selected(d))result.computeIfAbsent(d.id(),ignored->new ArrayList<>()).add(d);return result;
    }
    private Map<String,Choice> solve(LinkedHashMap<String,Choice> chosen){
        if(++attempts>1024||chosen.size()>128){lastProblem="Dependency graph exceeds bounded planning limits";return null;}
        var requirements=constraints(chosen);
        for(var item:requirements.entrySet())if(chosen.containsKey(item.getKey())&&!accepts(chosen.get(item.getKey()).metadata(),item.getValue())){
            lastProblem="Conflicting version ranges for "+item.getKey()+": "+ranges(item.getValue())+" (selected "+chosen.get(item.getKey()).metadata().version()+")";return null;}
        var next=requirements.entrySet().stream().filter(e->!chosen.containsKey(e.getKey())).findFirst();
        if(next.isEmpty()){
            var cycle=cycle(root.id(),chosen,new LinkedHashSet<>(),new HashSet<>());if(cycle!=null){lastProblem="Dependency cycle: "+cycle;return null;}
            String reverse=reverseConflict(chosen);if(reverse!=null){lastProblem=reverse;return null;}return new LinkedHashMap<>(chosen);
        }
        String id=next.get().getKey();var ranges=next.get().getValue();var choices=choices(id,ranges);
        for(var c:choices){chosen.put(id,c);var result=solve(chosen);if(result!=null)return result;chosen.remove(id);}
        return null;
    }
    private static String ranges(List<ExtensionMetadata.Dependency> ranges){return String.join("; ",ranges.stream().map(ExtensionMetadata.Dependency::range).distinct().toList());}
    /** A shared installed dependency update must not invalidate another installed extension's required range,
     * even if that other extension is currently disabled (it may be enabled in another profile). */
    private String reverseConflict(Map<String,Choice> chosen){
        for(var changed:chosen.values())if(changed.candidate()!=null&&changed.installed()!=null){
            for(var candidates:local.values())for(var current:candidates){
                if(current.metadata()==null||current.metadata().id().equals(changed.metadata().id()))continue;
                // This is an ordered, not atomic multi-JAR transaction. Keep every current installed dependent valid until replaced separately.
                var dependent=current.metadata();
                for(var requires:dependent.dependencies())if(!requires.optional()&&requires.id().equals(changed.metadata().id())&&!requires.accepts(changed.metadata().version()))
                    return "Conflicting installed dependency range: "+dependent.id()+" requires "+requires.range()+"; planned "+changed.metadata().version()+" would break that installed extension";
            }
        }
        return null;
    }    private static boolean accepts(ExtensionMetadata metadata,List<ExtensionMetadata.Dependency> ranges){return ranges.stream().allMatch(d->d.accepts(metadata.version()));}
    private List<Choice> choices(String id,List<ExtensionMetadata.Dependency> ranges){
        var installed=local.getOrDefault(id,List.of());var entry=catalog.get(id);var choices=new ArrayList<Choice>();
        if(installed.size()>1){lastProblem="Multiple installed identities for "+id+"; resolve manually before planning";return choices;}
        OfficialExtensionBrowser.Local current=installed.isEmpty()?null:installed.getFirst();
        String currentState=current==null?"Absent":state.apply(current.name());
        if(current!=null){
            if(current.metadata()==null||current.problem()!=null||current.linked()||!id.equals(current.metadata().id())||current.digest()==null){lastProblem="Unverifiable installed dependency "+id+"; inspect manually";return choices;}
            if(current.compatible()&&accepts(current.metadata(),ranges)){
                if("Enabled".equals(currentState)||current.manageable())choices.add(new Choice(current.metadata(),current,null,currentState));
                else {lastProblem="Custom dependency "+id+" is disabled; review and enable manually";return choices;}
            }
        }
        if(entry!=null&&entry.metadata().compatible(ExtensionMetadata.frameVersion(),ExtensionMetadata.API)&&accepts(entry.metadata(),ranges)){
            if(current==null)choices.add(new Choice(entry.metadata(),null,entry,"Absent"));
            else if(current.manageable()&&ExtensionMetadata.compare(entry.metadata().version(),current.metadata().version())>0)
                choices.add(new Choice(entry.metadata(),current,entry,currentState));
        }
        if(choices.isEmpty())lastProblem="No compatible verified candidate for "+id+": "+ranges(ranges)+(current==null?" (not installed)":" (installed "+current.version()+"; no automatic downgrade or custom replacement)");
        return choices;
    }
    private String cycle(String id,Map<String,Choice> chosen,LinkedHashSet<String> stack,Set<String> visited){
        if(stack.contains(id)){var trail=new ArrayList<>(stack);trail.add(id);return String.join(" -> ",trail);}
        if(!visited.add(id))return null;stack.add(id);
        for(var d:chosen.get(id).metadata().dependencies())if(selected(d)){var result=cycle(d.id(),chosen,stack,visited);if(result!=null)return result;}
        stack.remove(id);return null;
    }
    private void order(String id,Map<String,Choice> chosen,Set<String> visited,List<Step> result){
        if(!visited.add(id))return;var c=chosen.get(id);
        for(var d:c.metadata().dependencies())if(selected(d))order(d.id(),chosen,visited,result);
        if(!id.equals(root.id()))result.add(c.step());
    }
    private Map<String,List<String>> reviewRanges(Map<String,Choice> chosen){
        var result=new TreeMap<String,List<String>>();
        for(var c:chosen.values())for(var d:c.metadata().dependencies())if(selected(d))
            result.computeIfAbsent(d.id(),ignored->new ArrayList<>()).add((d.optional()?"Optional selected by ":"Required by ")+c.metadata().id()+" "+c.metadata().version()+": "+d.range());
        return result;
    }    private List<String> omitted(Map<String,Choice> chosen){
        if(optional)return List.of();return chosen.values().stream().flatMap(c->c.metadata().dependencies().stream()).filter(ExtensionMetadata.Dependency::optional).map(ExtensionMetadata.Dependency::range).distinct().sorted().toList();
    }
}
