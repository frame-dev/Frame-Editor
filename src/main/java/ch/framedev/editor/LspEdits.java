package ch.framedev.editor;
import java.util.*;
import java.util.regex.Pattern;
import org.eclipse.lsp4j.*;

/** Evaluate UTF-16 LSP edit ranges against the exact completion request snapshot. */
final class LspEdits {
    record Stop(int number, int start, int end) {}
    record Snippet(String text, List<Stop> stops) {}
    record Edit(int start, int end, String text) {}
    record Plan(List<Edit> edits, int caret, int selectionEnd, List<Stop> stops) {}
    private static final Pattern PLACEHOLDER = Pattern.compile("\\$(?:\\{(\\d+)(?::([^}]*))?\\}|(\\d+))");
    static Snippet expand(String raw, boolean snippet) {
        if (!snippet) return new Snippet(raw,List.of());
        var matcher=PLACEHOLDER.matcher(raw);
        var result=new StringBuilder();
        var stops=new ArrayList<Stop>();
        int previous=0;
        while(matcher.find()) {
            result.append(raw.substring(previous,matcher.start()));
            int number=Integer.parseInt(matcher.group(1)!=null?matcher.group(1):matcher.group(3));
            int from=result.length();
            if(matcher.group(2)!=null) result.append(matcher.group(2));
            stops.add(new Stop(number,from,result.length()));
            previous=matcher.end();
        }
        result.append(raw.substring(previous));
        stops.sort(Comparator.comparingInt(stop->stop.number()==0?Integer.MAX_VALUE:stop.number()));
        return new Snippet(result.toString(),List.copyOf(stops));
    }
    static int offset(String text,Position p) {
        if(p==null||p.getLine()<0||p.getCharacter()<0)throw new IllegalArgumentException("Invalid LSP position");
        int start=0;
        for(int line=0;line<p.getLine();line++){
            int end=text.indexOf('\n',start);
            if(end<0)throw new IllegalArgumentException("Line outside document");
            start=end+1;
        }
        int end=text.indexOf('\n',start);
        if(end<0)end=text.length();
        if(p.getCharacter()>end-start)throw new IllegalArgumentException("Character outside line");
        return start+p.getCharacter();
    }
    /** Request-scoped UTF-16 line starts, extended only as far as a requested range needs. */
    static final class LineIndex {
        private final String text;
        private int[] starts=new int[32];
        private int size=1,lastEnd=-2;
        LineIndex(String text){this.text=Objects.requireNonNull(text);}
        private int lastLineEnd(){
            if(lastEnd==-2)lastEnd=text.indexOf('\n',starts[size-1]);
            return lastEnd;
        }
        int offset(Position p){
            if(p==null||p.getLine()<0||p.getCharacter()<0)throw new IllegalArgumentException("Invalid LSP position");
            int line=p.getLine();
            if(line>text.length())throw new IllegalArgumentException("Line outside document");
            while(size<=line){
                int end=lastLineEnd();
                if(end<0)throw new IllegalArgumentException("Line outside document");
                if(size==starts.length)starts=Arrays.copyOf(starts,Math.multiplyExact(size,2));
                starts[size++]=end+1;lastEnd=-2;
            }
            int start=starts[line];
            int end=line+1<size?starts[line+1]-1:lastLineEnd();
            if(end<0)end=text.length();
            if(p.getCharacter()>end-start)throw new IllegalArgumentException("Character outside line");
            return start+p.getCharacter();
        }
    }
    static Plan plan(String snapshot,CompletionItem item,int prefixStart,int caret) {
        String replacement=item.getInsertText();
        int from=prefixStart,to=caret;
        var te=item.getTextEdit();
        if(te!=null){
            Range range=te.isLeft()?te.getLeft().getRange():te.getRight().getReplace();
            from=offset(snapshot,range.getStart());to=offset(snapshot,range.getEnd());
            if(from>caret||to<caret||to<from)throw new IllegalArgumentException("Completion range does not contain cursor");
            replacement=te.isLeft()?te.getLeft().getNewText():te.getRight().getNewText();
        }
        if(replacement==null)replacement=item.getLabel();
        if(replacement==null)throw new IllegalArgumentException("No insertion text");
        var snippet=expand(replacement,item.getInsertTextFormat()==InsertTextFormat.Snippet);
        var edits=new ArrayList<Edit>();var main=new Edit(from,to,snippet.text());edits.add(main);
        if(item.getAdditionalTextEdits()!=null)for(var edit:item.getAdditionalTextEdits()){
            int start=offset(snapshot,edit.getRange().getStart()),end=offset(snapshot,edit.getRange().getEnd());
            if(end<start||edit.getNewText()==null)throw new IllegalArgumentException("Invalid additional edit");
            edits.add(new Edit(start,end,edit.getNewText()));
        }
        edits.sort(Comparator.comparingInt(Edit::start));
        int shift=0,previousEnd=-1;
        for(var edit:edits){
            if(edit.start()<previousEnd)throw new IllegalArgumentException("Overlapping LSP edits");
            previousEnd=edit.end();
            if(edit!=main&&edit.end()<=main.start())shift+=edit.text().length()-(edit.end()-edit.start());
        }
        final int insertAt=from+shift;
        var stops=snippet.stops().stream().map(stop->new Stop(stop.number(),insertAt+stop.start(),insertAt+stop.end())).toList();
        int position=stops.isEmpty()?insertAt+snippet.text().length():stops.getFirst().start();
        int end=stops.isEmpty()?position:stops.getFirst().end();
        edits.sort(Comparator.comparingInt(Edit::start).reversed());
        return new Plan(List.copyOf(edits),position,end,stops);
    }
}
