package ch.framedev.ui;

import ch.framedev.editor.DocumentTab;
import ch.framedev.extensions.ExtensionContext.*;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.CancellationException;
import java.util.function.*;
import javax.swing.SwingUtilities;

/** Scope-bound extension work. Java extensions remain trusted local code, not a sandbox. */
final class ExtensionWork {
    static final int MAX_DOCUMENTS=16, MAX_CHARS=1_000_000;
    private ExtensionWork(){}
    static WorkspaceSnapshot capture(Editor editor,String profile,long generation,Function<DocumentTab,DocumentSnapshot> snapshot){
        Path project=editor.selectedProjectDirectory();
        var result=new ArrayList<DocumentSnapshot>();
        int chars=0,omitted=0;
        for(var tab:editor.documents.values()){
            if(!within(project,tab.path))continue;
            int length=tab.area.getDocument().getLength();
            if(result.size()>=MAX_DOCUMENTS||length>MAX_CHARS-chars){omitted++;continue;}
            var value=snapshot.apply(tab);
            result.add(value);chars+=value.text().length();
        }
        return new WorkspaceSnapshot(project,profile,generation,result,omitted);
    }
    static boolean within(Path project,Path file){
        if(project==null||file==null)return false;
        try{
            Path root=project.toRealPath(),real=file.toRealPath();
            return !root.equals(real)&&real.startsWith(root);
        }catch(java.io.IOException|RuntimeException invalid){return false;}
    }
    static final class Task<T> implements TaskHandle,Cancellation {
        private final WorkspaceSnapshot context;
        private final TaskWork<T> work;
        private final Consumer<T> success;
        private final Consumer<Exception> failure;
        private final BooleanSupplier live;
        private final Consumer<Task<?>> remove;
        private final Consumer<Throwable> callbackError;
        private volatile boolean cancelled,done;
        private volatile Thread worker;
        Task(WorkspaceSnapshot context,TaskWork<T> work,Consumer<T> success,Consumer<Exception> failure,
             BooleanSupplier live,Consumer<Task<?>> remove,Consumer<Throwable> callbackError){
            this.context=context;this.work=Objects.requireNonNull(work);this.success=Objects.requireNonNull(success);
            this.failure=Objects.requireNonNull(failure);this.live=live;this.remove=remove;this.callbackError=callbackError;
        }
        void start(){
            worker=Thread.ofVirtual().unstarted(()->{
                T value=null;Exception problem=null;
                try{checkCancelled();value=work.run(context,this);}
                catch(InterruptedException|CancellationException ex){cancelled=true;}
                catch(Exception ex){problem=ex;}
                catch(LinkageError|ServiceConfigurationError|AssertionError ex){problem=new IllegalStateException("Extension background task failed",ex);}
                catch(VirtualMachineError|ThreadDeath fatal){cancelled=true;throw fatal;}
                finally{
                    T result=value;Exception error=problem;
                    SwingUtilities.invokeLater(()->{
                        try{if(!cancelled&&live.getAsBoolean()){if(error==null)success.accept(result);else failure.accept(error);}}
                        catch(RuntimeException|LinkageError|ServiceConfigurationError|AssertionError ex){callbackError.accept(ex);}
                        finally{done=true;remove.accept(this);}
                    });
                }
            });
            worker.start();
        }
        public void cancel(){cancelled=true;Thread current=worker;if(current!=null)current.interrupt();}
        public boolean isCancelled(){return cancelled;}
        public boolean isDone(){return done;}
    }
    private record Target(DocumentTab tab,DocumentSnapshot snapshot,WorkspaceReplacement edit,String after){}
    static WorkspaceEditResult review(Editor editor,WorkspaceSnapshot context,List<WorkspaceReplacement> requested,String owner,
                                      BooleanSupplier live,Function<String,DocumentTab> lookup){
        if(context==null||requested==null)return WorkspaceEditResult.INVALID;
        if(!live.getAsBoolean()||!Objects.equals(context.project(),editor.selectedProjectDirectory()))return WorkspaceEditResult.STALE;
        if(context.project()==null||requested.isEmpty()||requested.size()>MAX_DOCUMENTS||context.documents().size()>MAX_DOCUMENTS)return WorkspaceEditResult.INVALID;
        List<WorkspaceReplacement> edits;
        try{edits=List.copyOf(requested);}catch(NullPointerException invalid){return WorkspaceEditResult.INVALID;}
        var seen=new HashSet<String>();
        var targets=new ArrayList<Target>();
        var previews=new ArrayList<WorkspaceRefactor.Target>();
        long chars=0;
        for(var edit:edits){
            if(!seen.add(edit.documentId()))return WorkspaceEditResult.INVALID;
            var snapshot=context.documents().stream().filter(d->d.id().equals(edit.documentId())).findFirst().orElse(null);
            if(snapshot==null||snapshot.readOnly()||snapshot.revision()!=edit.revision()||edit.start()<0||edit.end()<edit.start()||edit.end()>snapshot.text().length())return WorkspaceEditResult.INVALID;
            var tab=lookup.apply(edit.documentId());
            if(!current(tab,snapshot,context.project(),editor))return WorkspaceEditResult.STALE;
            chars+=(long)snapshot.text().length()+edit.text().length();
            if(chars>MAX_CHARS)return WorkspaceEditResult.INVALID;
            String after=snapshot.text().substring(0,edit.start())+edit.text()+snapshot.text().substring(edit.end());
            if(after.equals(snapshot.text()))continue;
            targets.add(new Target(tab,snapshot,edit,after));
            previews.add(new WorkspaceRefactor.Target(tab.path,new WorkspaceRefactor.Snapshot(tab,tab.revision,snapshot.text()),snapshot.text(),after,1));
        }
        if(targets.isEmpty())return WorkspaceEditResult.INVALID;
        Path reviewRoot;
        try{reviewRoot=context.project().toRealPath();}
        catch(java.io.IOException|RuntimeException invalid){return WorkspaceEditResult.STALE;}
        if(!WorkspaceRefactor.preview(editor,reviewRoot,new WorkspaceRefactor.Plan(List.copyOf(previews),List.of()),owner+": Review workspace changes"))
            return WorkspaceEditResult.CANCELLED;
        // A modal review pumps the EDT; the provider may have been disabled, project changed, or buffer modified.
        if(!live.getAsBoolean()||!Objects.equals(context.project(),editor.selectedProjectDirectory())
                ||targets.stream().anyMatch(t->!current(t.tab(),t.snapshot(),context.project(),editor)))return WorkspaceEditResult.STALE;
        var applied=new ArrayList<Target>();
        try{
            for(var target:targets){
                var tab=target.tab();
                tab.completion.hideChildWindows();
                if(tab.area instanceof ch.framedev.syntax.CodeArea area)area.clearCarets();
                applied.add(target);
                tab.area.beginAtomicEdit();
                try{tab.area.replaceRange(target.edit().text(),target.edit().start(),target.edit().end());}
                finally{tab.area.endAtomicEdit();}
                if(!target.after().equals(tab.area.getText()))throw new IllegalStateException("Editor rejected reviewed replacement");
            }
        }catch(RuntimeException failure){
            for(var target:applied.reversed()){
                try{if(!target.snapshot().text().equals(target.tab().area.getText()))target.tab().area.undoLastAction();}
                catch(RuntimeException rollback){failure.addSuppressed(rollback);}
            }
            editor.error(new java.io.IOException("Workspace edit interrupted. Inspect unsaved tabs before saving; no files were written.",failure));
            return WorkspaceEditResult.INVALID;
        }
        return WorkspaceEditResult.APPLIED;
    }
    private static boolean current(DocumentTab tab,DocumentSnapshot snapshot,Path project,Editor editor){
        return tab!=null&&editor.documents.containsValue(tab)&&!tab.readOnly()&&tab.area.isEditable()
                &&snapshot.path().equals(Optional.ofNullable(tab.path))&&within(project,tab.path)
                &&tab.revision==snapshot.revision()&&snapshot.text().equals(tab.area.getText());
    }
}

