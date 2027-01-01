package ch.framedev.ui;

import java.nio.file.Path;
import java.util.*;
import java.util.function.BooleanSupplier;

/** Prepared path keys and a bounded top-k heap; fuzzy fallback never scans the disk. */
final class QuickOpen {
    private QuickOpen(){}
    record FileChoice(Path path,String display,String key,String basename,String acronym){
        static FileChoice create(Path root,Path path){
            String display=(root==null?path.toString():root.relativize(path).toString()).replace('\\','/');
            String name=path.getFileName().toString();
            return new FileChoice(path,display,CommandPalette.normalize(display),CommandPalette.normalize(name),CommandPalette.acronym(name));
        }
    }
    record Match(FileChoice file,CommandPalette.Command command,int score,int recent,String key){
        String label(){return file!=null?file.display():"[Command] "+command.category()+" > "+command.name()+(command.shortcut().isBlank()?"":"    "+command.shortcut());}
    }
    private record Query(String text,String[] tokens,boolean files,boolean commands){
        static Query create(String value){
            String raw=value.strip();
            boolean command=raw.startsWith(">"),file=raw.regionMatches(true,0,"file:",0,5);
            if(command)raw=raw.substring(1);else if(file)raw=raw.substring(5);
            String text=CommandPalette.normalize(raw.replace('\\','/'));
            return new Query(text,text.split("\\s+"),!command,!file);
        }
    }
    private static int rank(FileChoice file,Query query){
        String q=query.text(),name=file.basename(),key=file.key();
        if(q.isEmpty())return 100;
        if(q.length()>160)return CommandPalette.NONE;
        if(name.equals(q)||key.equals(q))return 0;
        if(name.startsWith(q))return 10;
        if(name.contains(q))return 25+Math.min(name.indexOf(q),15);
        if(key.startsWith(q))return 50;
        int index=key.indexOf(q);if(index>=0)return 60+Math.min(20,index);
        if(query.tokens().length>1){
            int score=85;
            for(String token:query.tokens()){
                if(!key.contains(token))return CommandPalette.NONE;
                if(!name.contains(token))score+=3;
            }
            return score;
        }
        if(q.length()>=2&&file.acronym().startsWith(q))return 110;
        return CommandPalette.fuzzy(name,q);
    }
    static List<Match> top(List<FileChoice> files,List<CommandPalette.Command> commands,String raw,List<Path> recentFiles,List<String> recentCommands,int limit,BooleanSupplier cancelled){
        if(limit<1||cancelled.getAsBoolean())return List.of();
        var query=Query.create(raw);if(query.text().length()>160)return List.of();
        var fileRecents=new HashMap<Path,Integer>();for(int i=0;i<recentFiles.size();i++)fileRecents.putIfAbsent(recentFiles.get(i),i);
        var commandRecents=new HashMap<String,Integer>();for(int i=0;i<recentCommands.size();i++)commandRecents.putIfAbsent(recentCommands.get(i),i);
        var order=Comparator.comparingInt(Match::score).thenComparingInt(Match::recent).thenComparing(Match::key);
        var heap=new PriorityQueue<Match>(limit,order.reversed());int visited=0;
        if(query.files())for(var file:files){
            if((visited++&127)==0&&cancelled.getAsBoolean())return List.of();
            int score=rank(file,query);if(score==CommandPalette.NONE)continue;
            int recent=fileRecents.getOrDefault(file.path,Integer.MAX_VALUE);
            if(query.text.isEmpty()&&recent!=Integer.MAX_VALUE)score=0;
            offer(heap,new Match(file,null,score,recent,file.key),order,limit);
        }
        if(query.commands())for(var command:commands){
            if((visited++&127)==0&&cancelled.getAsBoolean())return List.of();
            int score=CommandPalette.rank(command,query.text);if(score==CommandPalette.NONE)continue;
            int recent=commandRecents.getOrDefault(command.id(),Integer.MAX_VALUE);
            // Recent project files precede recent commands on an empty mixed search; nonempty exact
            // commands still outrank weak path matches. Explicit '>' removes any file preference.
            if(query.text.isEmpty())score=recent!=Integer.MAX_VALUE?5:command.category().equalsIgnoreCase("Project")?25:40;
            else if(query.files())score+=5;
            offer(heap,new Match(null,command,score,recent,command.id()),order,limit);
        }
        if(cancelled.getAsBoolean())return List.of();
        return heap.stream().sorted(order).toList();
    }
    private static void offer(PriorityQueue<Match> heap,Match value,Comparator<Match> order,int limit){
        if(heap.size()<limit)heap.add(value);else if(order.compare(value,heap.peek())<0){heap.remove();heap.add(value);}
    }
}
