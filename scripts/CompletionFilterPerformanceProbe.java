package ch.framedev.editor;

import ch.framedev.config.Completions.Vocabulary;
import org.eclipse.lsp4j.*;
import org.eclipse.lsp4j.jsonrpc.messages.Either;
import org.fife.ui.rsyntaxtextarea.RSyntaxTextArea;
import org.fife.ui.autocomplete.Completion;
import javax.swing.SwingUtilities;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.LongSupplier;

/** Actual completion provider filtering against a generated structured-language response. */
public final class CompletionFilterPerformanceProbe {
    public static void main(String[] args)throws Exception{
        int lines=Integer.parseInt(args[0]);
        if(lines<1||lines>25_000)throw new IllegalArgumentException("1–25000 lines");
        var task=new FutureTask<>(()->measure(lines));SwingUtilities.invokeAndWait(task);task.get();
    }
    private static Void measure(int lines)throws Exception{
        String text="entry: value\n".repeat(lines)+"key: foo-bar";
        var area=new RSyntaxTextArea(text);area.setCaretPosition(text.length());
        var completion=new CodeCompletion();completion.configure(new Vocabulary(Set.of(),Map.of(),Map.of()),Set.of(),false,null);
        var provider=completion.getCompletionProvider();
        var items=new ArrayList<CompletionItem>();
        // All candidate labels match the explicit edit prefix, but not the generic 'bar' token.
        for(int i=0;i<1200;i++){
            String label=String.format(Locale.ROOT,"foo-bar%04d",i);var item=new CompletionItem(label);
            item.setTextEdit(Either.forLeft(new TextEdit(new Range(new Position(lines,5),new Position(lines,12)),label)));
            item.setSortText(String.format(Locale.ROOT,"%04d",1199-i));items.add(item);
        }
        for(int i=0;i<300;i++){
            var item=new CompletionItem("unrelated"+i);
            item.setTextEdit(Either.forLeft(new TextEdit(new Range(new Position(lines,5),new Position(lines,12)),item.getLabel())));items.add(item);
        }
        // Test-only injection of a deterministic server response: no live credentials/network.
        field(provider,"serverItems",List.copyOf(items));field(provider,"serverStart",text.length()-3);
        field(provider,"serverCaret",text.length());field(provider,"serverEpoch",1L);
        field(provider,"currentEpoch",(LongSupplier)()->1L);field(provider,"snapshot",text);field(provider,"hasServer",true);
        Set<String> expected=new HashSet<>();for(int i=900;i<1200;i++)expected.add(String.format(Locale.ROOT,"foo-bar%04d",i));
        long[] sample=new long[12];
        for(int i=-3;i<sample.length;i++){
            long start=System.nanoTime();List<Completion> result=provider.getCompletions(area);long end=System.nanoTime();
            var labels=new HashSet<String>();for(var proposal:result)labels.add(proposal.getInputText());
            if(result.size()!=300||!labels.equals(expected))throw new IllegalStateException("Unexpected results: "+result.size());
            if(i>=0)sample[i]=end-start;
        }
        Arrays.sort(sample);
        System.out.printf(Locale.ROOT,"COMPLETION_FILTER_PERF lines=%d chars=%d responses=%d matches=300 median_ms=%.2f p95_ms=%.2f%n",lines,text.length(),items.size(),(sample[5]+sample[6])/2_000_000.0,sample[11]/1_000_000.0);
        return null;
    }
    private static void field(Object target,String name,Object value)throws Exception{
        var field=target.getClass().getDeclaredField(name);field.setAccessible(true);field.set(target,value);
    }
}
