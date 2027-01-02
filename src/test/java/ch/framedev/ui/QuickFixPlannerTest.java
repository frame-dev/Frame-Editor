package ch.framedev.ui;

import org.eclipse.lsp4j.*;
import org.eclipse.lsp4j.jsonrpc.messages.Either;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class QuickFixPlannerTest {
    private static Diagnostic issue(int start,int end,String message){
        var d=new Diagnostic(new Range(new Position(0,start),new Position(0,end)),message);
        d.setSeverity(DiagnosticSeverity.Error);return d;
    }
    @Test void selectsExactNearestAndSelectionDiagnostics(){
        var first=issue(2,6,"Missing ArrayList");var second=issue(20,24,"Missing Date");
        var issues=List.of(first,second);
        var exact=QuickFixPlanner.at(issues,new Position(0,22),null);
        assertEquals(List.of(second),exact.diagnostics());assertEquals(second.getRange(),exact.range());
        assertEquals(List.of(second),QuickFixPlanner.at(issues,new Position(0,18),null).diagnostics());
        var selection=new Range(new Position(0,0),new Position(0,25));
        assertEquals(issues,QuickFixPlanner.at(issues,new Position(0,25),selection).diagnostics());
        var unrelated=QuickFixPlanner.at(issues,new Position(1,4),null);
        assertTrue(unrelated.diagnostics().isEmpty());
        assertEquals(new Range(new Position(1,4),new Position(1,4)),unrelated.range());
    }
    private static CodeAction action(String title,String kind,Diagnostic issue,boolean preferred){
        var a=new CodeAction(title);a.setKind(kind);a.setIsPreferred(preferred);
        if(issue!=null)a.setDiagnostics(List.of(issue));
        a.setEdit(new WorkspaceEdit(Map.of("file:///fixture/Main.java",List.of(new TextEdit(new Range(new Position(0,0),new Position(0,0)),"import java.util.Date;")))));
        return a;
    }
    @Test void ranksActualMatchingPreferredAndRejectsUnsupportedOrDisabledActions(){
        var exact=issue(20,24,"Missing Date");var other=issue(2,6,"Missing ArrayList");
        var unrelated=action("Unrelated import","quickfix",other,false);
        var source=action("Organize imports","source.organizeImports",null,true);
        var matching=action("Import java.sql.Date","quickfix",exact,false);
        var preferred=action("Import java.util.Date","quickfix",exact,true);
        var disabled=action("Disabled","quickfix",exact,true);disabled.setDisabled(new CodeActionDisabled("Unavailable"));
        var lazy=new CodeAction("Resolve edit");lazy.setKind("quickfix");lazy.setDiagnostics(List.of(exact));lazy.setData(Map.of("id","fixture"));
        var unsafe=new Command("Execute arbitrary","java.unrelated.command",List.of("bad"));
        var malformed=new Command("Malformed","java.apply.workspaceEdit",List.of("not an edit"));
        List<Either<Command,CodeAction>> values=List.of(Either.forRight(source),Either.forRight(unrelated),Either.forRight(matching),Either.forRight(disabled),Either.forRight(preferred),Either.forLeft(unsafe),Either.forLeft(malformed),Either.forRight(lazy));
        var available=QuickFixPlanner.choices(values,List.of(exact),null,true);
        assertEquals(List.of("Import java.util.Date","Import java.sql.Date","Resolve edit","Unrelated import","Organize imports"),available.stream().map(QuickFixPlanner.Choice::title).toList());
        assertTrue(available.getFirst().preferred());
        assertSame(lazy,available.get(2).unresolved());
        assertFalse(QuickFixPlanner.choices(values,List.of(exact),null,false).stream().anyMatch(c->c.title().equals("Resolve edit")));
        assertEquals(List.of("Organize imports"),QuickFixPlanner.choices(values,List.of(),"source.organizeImports",true).stream().map(QuickFixPlanner.Choice::title).toList());
    }
}
