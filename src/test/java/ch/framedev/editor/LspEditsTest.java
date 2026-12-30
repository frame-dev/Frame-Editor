package ch.framedev.editor;
import org.eclipse.lsp4j.*;
import org.eclipse.lsp4j.jsonrpc.messages.Either;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
class LspEditsTest {
    @Test void snippetAndImportUseOriginalDocumentPositions() {
        String source = "package demo;\nclass Main { void run() { value.sub } }";
        int start = source.indexOf("sub"), caret = start+3;
        CompletionItem item = new CompletionItem("substring(int beginIndex)");
        item.setInsertTextFormat(InsertTextFormat.Snippet);
        item.setTextEdit(Either.forLeft(new TextEdit(new Range(new Position(1, start-source.indexOf('\n')-1),new Position(1,caret-source.indexOf('\n')-1)),"substring($"+"{1:beginIndex})$0")));
        item.setAdditionalTextEdits(List.of(new TextEdit(new Range(new Position(1,0),new Position(1,0)),"import java.util.List;\n")));
        var plan = LspEdits.plan(source,item,start,caret);
        var text = new StringBuilder(source);
        for(var edit: plan.edits()) text.replace(edit.start(),edit.end(),edit.text());
        assertTrue(text.toString().contains("value.substring(beginIndex)"));
        assertEquals("beginIndex",text.substring(plan.caret(),plan.selectionEnd()));
        assertTrue(text.toString().contains("import java.util.List;"));
    }
    @Test void tabStopsFollowParameterOrder() {
        var snippet = LspEdits.expand("method($"+"{1:a}, $"+"{2:b})$0",true);
        assertEquals("method(a, b)",snippet.text());
        assertEquals(List.of(1,2,0),snippet.stops().stream().map(LspEdits.Stop::number).toList());
    }
    @Test void rejectInvalidOverlappingEdits() {
        var item = new CompletionItem("method");
        item.setAdditionalTextEdits(List.of(new TextEdit(new Range(new Position(0,1),new Position(0,3)),"x")));
        assertThrows(IllegalArgumentException.class,()->LspEdits.plan("test",item,0,4));
    }
}
