package ch.framedev.ui;

import com.google.gson.Gson;
import org.eclipse.lsp4j.*;
import org.eclipse.lsp4j.jsonrpc.messages.Either;
import java.util.*;

/** Select actual diagnostics at the editor selection/caret and rank server-provided text fixes. */
final class QuickFixPlanner {
    private QuickFixPlanner() {}

    record Target(Range range,List<Diagnostic> diagnostics) {}
    record Choice(String title,WorkspaceEdit edit,CodeAction unresolved,boolean preferred,int rank) {}

    static int compare(Position a,Position b){
        int lines=Integer.compare(a.getLine(),b.getLine());
        return lines==0?Integer.compare(a.getCharacter(),b.getCharacter()):lines;
    }
    private static boolean valid(Diagnostic d){
        return d!=null && d.getRange()!=null && d.getRange().getStart()!=null
                && d.getRange().getEnd()!=null && compare(d.getRange().getStart(),d.getRange().getEnd())<=0;
    }
    private static boolean contains(Range range,Position caret){
        return compare(range.getStart(),caret)<=0 &&
                (compare(caret,range.getEnd())<0 || range.getStart().equals(range.getEnd())&&caret.equals(range.getStart()));
    }
    private static boolean overlaps(Range first,Range second){
        return compare(first.getStart(),second.getEnd())<0 && compare(second.getStart(),first.getEnd())<0;
    }
    private static int distance(Range range,Position caret){
        if(contains(range,caret))return 0;
        if(range.getStart().getLine()>caret.getLine() || range.getEnd().getLine()<caret.getLine()) return Integer.MAX_VALUE;
        return compare(caret,range.getStart())<0 ? range.getStart().getCharacter()-caret.getCharacter()
                : Math.max(0,caret.getCharacter()-range.getEnd().getCharacter());
    }
    static Target at(List<Diagnostic> issues,Position caret,Range selection){
        var valid=issues.stream().filter(QuickFixPlanner::valid).toList();
        if(selection!=null && compare(selection.getStart(),selection.getEnd())<0)
            return new Target(selection,valid.stream().filter(d->overlaps(d.getRange(),selection)
                    || contains(selection,d.getRange().getStart())).toList());
        var exact=valid.stream().filter(d->contains(d.getRange(),caret)).toList();
        if(!exact.isEmpty()){
            Range best=exact.stream().map(Diagnostic::getRange).min(Comparator
                    .comparingInt((Range r)->r.getEnd().getLine()-r.getStart().getLine())
                    .thenComparingInt(r->r.getEnd().getCharacter()-r.getStart().getCharacter())).orElseThrow();
            return new Target(best,exact);
        }
        // If the cursor is beside a squiggle, prefer the nearest diagnostic on
        // that line, not the first error the server happened to publish.
        var nearest=valid.stream().filter(d->distance(d.getRange(),caret)!=Integer.MAX_VALUE)
                .min(Comparator.comparingInt((Diagnostic d)->distance(d.getRange(),caret))
                        .thenComparingInt(d->d.getSeverity()==null?5:d.getSeverity().getValue())).orElse(null);
        if(nearest==null)return new Target(new Range(caret,caret),List.of());
        Range selected=nearest.getRange();
        return new Target(selected,valid.stream().filter(d->selected.equals(d.getRange())).toList());
    }
    private static boolean matchesDiagnostic(CodeAction action,List<Diagnostic> issues){
        if(action==null || action.getDiagnostics()==null) return false;
        return action.getDiagnostics().stream().filter(QuickFixPlanner::valid).anyMatch(a->issues.stream().anyMatch(b->
                Objects.equals(a.getRange(),b.getRange())&&Objects.equals(a.getMessage(),b.getMessage())));
    }
    static WorkspaceEdit textEdit(CodeAction action,Command fallback){
        if(action!=null){
            if(action.getDisabled()!=null)return null;
            if(action.getEdit()!=null)return action.getEdit();
            fallback=action.getCommand();
        }
        if(fallback==null || !"java.apply.workspaceEdit".equals(fallback.getCommand()) ||
                fallback.getArguments()==null || fallback.getArguments().isEmpty())return null;
        try{return new Gson().fromJson(new Gson().toJsonTree(fallback.getArguments().getFirst()),WorkspaceEdit.class);}
        catch(RuntimeException malformed){return null;}
    }
    static List<Choice> choices(List<Either<Command,CodeAction>> values,List<Diagnostic> diagnostics,String only,boolean canResolve){
        var result=new ArrayList<Choice>();
        for(var entry:values){
            if(entry==null)continue;
            CodeAction action=entry.isRight()?entry.getRight():null;
            Command command=entry.isLeft()?entry.getLeft():null;
            if(action!=null && action.getDisabled()!=null)continue;
            if(only!=null && (action==null || action.getKind()==null ||
                    !(only.equals(action.getKind()) || action.getKind().startsWith(only+"."))))continue;
            String title=action!=null?action.getTitle():command==null?null:command.getTitle();
            if(title==null||title.isBlank())continue;
            WorkspaceEdit edit=textEdit(action,command);
            CodeAction unresolved=edit==null&&canResolve&&action!=null&&action.getData()!=null?action:null;
            if(edit==null&&unresolved==null)continue;
            boolean preferred=action!=null&&Boolean.TRUE.equals(action.getIsPreferred());
            String kind=action==null?"":Objects.toString(action.getKind(),"");
            int rank=0;
            if(!diagnostics.isEmpty()){
                if(matchesDiagnostic(action,diagnostics))rank-=4;
                if(kind.equals("quickfix")||kind.startsWith("quickfix."))rank-=2;
                if(kind.equals("source")||kind.startsWith("source."))rank+=4;
                if(kind.equals("refactor")||kind.startsWith("refactor."))rank+=2;
            }
            if(preferred)rank--;
            result.add(new Choice(title,edit,unresolved,preferred,rank));
        }
        result.sort(Comparator.comparingInt(Choice::rank)); // stable: preserve server ordering on ties
        return List.copyOf(result);
    }
}
