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
    @Test void indexedOffsetsMatchOriginalAcrossUtf16AndLineBoundaries(){
        for(String text:List.of("", "one\n", "a\r\nβ😀\n\nlast", "\n\n")){
            var index=new LspEdits.LineIndex(text);
            for(int line=text.split("\n",-1).length-1;line>=0;line--){
                String value=text.split("\n",-1)[line];
                for(int column=0;column<=value.length();column++){
                    var position=new Position(line,column);
                    assertEquals(LspEdits.offset(text,position),index.offset(position));
                }
                int current=line;
                assertThrows(IllegalArgumentException.class,()->index.offset(new Position(current,value.length()+1)));
            }
            assertThrows(IllegalArgumentException.class,()->index.offset(new Position(text.length()+1,0)));
            assertThrows(IllegalArgumentException.class,()->index.offset(new Position(0,Integer.MAX_VALUE)));
            assertThrows(IllegalArgumentException.class,()->index.offset(new Position(-1,0)));
        }
        var text="line\n".repeat(10000)+"tail";var index=new LspEdits.LineIndex(text);
        assertEquals(50004,index.offset(new Position(10000,4)));
        assertEquals(7,index.offset(new Position(1,2)));
        assertEquals(25000,index.offset(new Position(5000,0)));
    }

    @Test void rejectInvalidOverlappingEdits() {
        var item = new CompletionItem("method");
        item.setAdditionalTextEdits(List.of(new TextEdit(new Range(new Position(0,1),new Position(0,3)),"x")));
        assertThrows(IllegalArgumentException.class,()->LspEdits.plan("test",item,0,4));
    }
}
