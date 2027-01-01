package ch.framedev.ui;

import ch.framedev.editor.DocumentTab;
import javax.swing.SwingUtilities;
import java.io.IOException;
import java.nio.file.Path;
import java.util.*;

/** EDT application of reviewed edits to ordinary undoable buffers. Does not save anything to disk. */
final class WorkspaceReplace {
    private WorkspaceReplace(){}
    static Map<Path,WorkspaceSearch.OpenSnapshot> snapshot(Editor editor,int maximum){
        var snapshots=new LinkedHashMap<Path,WorkspaceSearch.OpenSnapshot>();
        long retained=0;
        // Prefer the explicitly selected project when the editor also contains unrelated tabs.
        var tabs=new ArrayList<>(editor.documents.values());
        Path project=editor.selectedProjectDirectory();
        tabs.sort(Comparator.comparingInt(tab->project!=null&&tab.path!=null&&tab.path.startsWith(project)?0:1));
        for(var tab:tabs){
            if(tab.path==null||tab.readOnly())continue;
            int length=tab.area.getDocument().getLength();
            // Preserve oversized/omitted open documents as explicit exclusions.
            String text=length<=maximum&&retained+length<=16_000_000?tab.area.getText():null;
            if(text!=null)retained+=text.length();
            snapshots.put(tab.path,new WorkspaceSearch.OpenSnapshot(tab,tab.revision,text,tab.savedFingerprint(),tab.stamp,tab.dirty));
        }
        return Map.copyOf(snapshots);
    }

    private static DocumentTab open(Editor editor,Path path){
        return editor.documents.values().stream().filter(tab->path.equals(tab.path)).findFirst().orElse(null);
    }
    private static IOException changed(WorkspaceSearch.Target target){
        return new IOException("Editor buffer changed since search: "+target.file().path());
    }
    static void verifyBuffers(Editor editor,Path selectedProject,WorkspaceSearch.Plan plan)throws IOException{
        verifyBuffers(editor,selectedProject,plan,Map.of());
    }
    private static void verifyBuffers(Editor editor,Path selectedProject,WorkspaceSearch.Plan plan,Map<Path,DocumentTab> opened)throws IOException{
        if(!SwingUtilities.isEventDispatchThread())throw new IllegalStateException("Workspace buffer checks run on EDT");
        if(!editor.isDisplayable()||!Objects.equals(selectedProject,editor.selectedProjectDirectory()))
            throw new IOException("Project changed; search again.");
        for(var target:plan.targets()){
            var source=target.file();var tab=open(editor,source.path());
            var initial=source.open();
            if(initial==null){
                var created=opened.get(source.path());
                if(tab!=created)throw changed(target);
                if(created!=null&&(created.readOnly()||!created.area.isEditable()||created.dirty||created.revision!=0
                        ||!source.before().equals(created.area.getText())
                        ||!Objects.equals(created.savedFingerprint(),source.disk().version().sha256())))throw changed(target);
            }else{
                if(tab!=initial.tab()||tab.readOnly()||!tab.area.isEditable()||tab.revision!=initial.revision()
                        ||tab.dirty!=initial.dirty()||tab.stamp!=initial.stamp()
                        ||!Objects.equals(tab.savedFingerprint(),initial.fingerprint())
                        ||!source.before().equals(tab.area.getText()))throw changed(target);
            }
        }
    }

    /** Only after worker-side verifyDisk has succeeded immediately before this EDT callback. */
    static int apply(Editor editor,Path selectedProject,WorkspaceSearch.Plan plan)throws IOException{
        verifyBuffers(editor,selectedProject,plan);
        var original=editor.current();
        var opened=new LinkedHashMap<Path,DocumentTab>();
        var targets=new LinkedHashMap<WorkspaceSearch.Target,DocumentTab>();
        for(var target:plan.targets()){
            var source=target.file();DocumentTab tab=open(editor,source.path());
            if(tab==null){
                tab=editor.openReviewedSearchBuffer(source.disk().loaded());
                opened.put(source.path(),tab);
            }
            targets.put(target,tab);
        }
        verifyBuffers(editor,selectedProject,plan,opened);
        var applied=new ArrayList<WorkspaceSearch.Target>();
        try{
            for(var entry:targets.entrySet()){
                var target=entry.getKey();var tab=entry.getValue();
                tab.completion.hideChildWindows();
                if(tab.area instanceof ch.framedev.syntax.CodeArea area)area.clearCarets();
                applied.add(target);
                tab.area.beginAtomicEdit();
                try{
                    for(var edit:target.edits().reversed())tab.area.replaceRange(edit.replacement(),edit.start(),edit.end());
                }finally{tab.area.endAtomicEdit();}
                if(!target.after().equals(tab.area.getText()))throw new IllegalStateException("Editor rejected a reviewed replacement");
            }
        }catch(RuntimeException failure){
            var error=new IOException("Replacement could not be fully applied. Attempted undo of the affected buffers; no disk files were written.",failure);
            for(var target:applied.reversed()){
                var tab=targets.get(target);
                if(!target.file().before().equals(tab.area.getText())){
                    try{
                        tab.area.undoLastAction();
                        if(!target.file().before().equals(tab.area.getText()))throw new IllegalStateException("Review buffer recovery for "+target.file().path());
                    }catch(RuntimeException rollback){error.addSuppressed(rollback);}
                }
            }
            if(error.getSuppressed().length>0)
                throw new IOException("Replacement interrupted; some unsaved edits could not be undone automatically. Inspect open tabs before saving; no disk files were written.",error);
            throw error;
        }finally{
            if(original!=null&&editor.documents.containsValue(original))editor.select(original);
        }
        editor.status.setText(plan.count()+" replacements in "+plan.targets().size()+" unsaved editor tabs. Save explicitly when ready.");
        return plan.count();
    }
}
