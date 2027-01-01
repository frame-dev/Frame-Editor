package ch.framedev.editor;

import ch.framedev.config.Completions;
import ch.framedev.config.Yaml;
import org.fife.ui.rsyntaxtextarea.RSyntaxTextArea;
import javax.swing.*;
import java.awt.event.ActionEvent;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class LocalSnippetsTest {
    @Test void structuredVocabularyInheritsAndRejectsBadOptions(){
        var yaml=Yaml.parse("""
                javascript:
                  snippets:
                    old: 'call(|)'
                    new:
                      body: 'call($1)$0'
                      format: placeholders
                      indent: relative
                typescript:
                  snippets:
                    old:
                      body: 'a | b'
                      format: literal
                """);
        var completions=new Completions(yaml);
        assertEquals(Completions.SnippetFormat.LEGACY,completions.get("javascript").options("old").format());
        assertEquals(Completions.SnippetFormat.LITERAL,completions.get("typescript").options("old").format());
        assertTrue(completions.get("typescript").options("new").relativeIndent());
        assertThrows(IllegalArgumentException.class,()->new Completions(Yaml.parse("java:\n  snippets:\n    bad: {body: test, indent: invalid}")));
        assertThrows(IllegalArgumentException.class,()->new Completions(Yaml.parse("java:\n  snippets:\n    bad: {body: test, unknown: true}")));
    }
    @Test void expandsLegacyAndStructuredWithRealIndentation(){
        var legacy=LocalSnippets.prepare("a \\| b | c | d",Completions.SnippetOptions.LEGACY,"",4,true,false);
        assertEquals("a | b  c | d",legacy.text());assertEquals(6,legacy.stops().getFirst().start());
        var options=new Completions.SnippetOptions(Completions.SnippetFormat.PLACEHOLDERS,true);
        var yaml=LocalSnippets.prepare("root:\n    $"+ "{1:name}: $"+ "{2:value}\n    $0",options,"  ",2,true,false);
        assertEquals("root:\n    name: value\n    ",yaml.text());assertEquals(List.of(1,2,0),yaml.stops().stream().map(LspEdits.Stop::number).toList());
        assertEquals("name",yaml.text().substring(yaml.stops().getFirst().start(),yaml.stops().getFirst().end()));
        var tabs=LocalSnippets.prepare("node\n        $0",options,"\t",8,false,false);
        assertEquals("node\n\t\t\t",tabs.text());
        var literal=LocalSnippets.prepare("a | $1",new Completions.SnippetOptions(Completions.SnippetFormat.LITERAL,false),"",4,true,false);
        assertEquals("a | $1",literal.text());assertTrue(literal.stops().isEmpty());
    }
    @Test void actualCompletionMovesTabStopsAndRestoresBinding()throws Exception{
        var holder=edt(()->{
            var area=new RSyntaxTextArea();area.setTabSize(3);area.setTabsEmulated(true);
            var completion=new CodeCompletion();completion.install(area);
            var vocab=new Completions(Yaml.parse("xml:\n  snippets:\n    pair:\n      body: \"<node $"+ "{1:key}=\\\"$"+ "{2:value}\\\">\\n    $0\\n</node>\"\n      format: placeholders\n      indent: relative")).get("xml");
            completion.configure(vocab,Set.of(),false,null);
            area.setText("  pair");area.setCaretPosition(area.getText().length());
            var old=area.getInputMap().get(KeyStroke.getKeyStroke("TAB"));
            var choices=completion.getCompletionProvider().getCompletions(area);
            var choice=choices.stream().filter(c->c.getInputText().equals("pair")).findFirst().orElseThrow();
            completion.insertCompletion(choice,false);
            assertEquals("  <node key=\"value\">\n     \n  </node>",area.getText());
            assertEquals("key",area.getSelectedText());
            return new Object[]{area,completion,old};
        });
        try{
            var area=(RSyntaxTextArea)holder[0];
            edt(()->{area.replaceSelection("id");return null;});
            edt(()->{press(area,"TAB");assertEquals("value",area.getSelectedText());press(area,"shift TAB");assertEquals("id",area.getSelectedText());
                area.setCaretPosition(0);return null;});
            edt(()->{assertEquals(holder[2],area.getInputMap().get(KeyStroke.getKeyStroke("TAB")));return null;});
        }finally{edt(()->{((CodeCompletion)holder[1]).uninstall();return null;});}
    }
    private static void press(RSyntaxTextArea area,String stroke){
        var id=area.getInputMap().get(KeyStroke.getKeyStroke(stroke));
        area.getActionMap().get(id).actionPerformed(new ActionEvent(area,ActionEvent.ACTION_PERFORMED,stroke));
    }
    private static <T>T edt(Callable<T> c)throws Exception{var f=new FutureTask<>(c);SwingUtilities.invokeAndWait(f);return f.get();}
}
