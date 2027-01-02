package ch.framedev.ui;

import java.nio.file.Path;
import java.util.*;
import java.util.function.BooleanSupplier;

/** Dialog-local incremental lexical index. Reads still verify exact fresh source, never mtime alone. */
final class WorkspaceLexicalCache implements AutoCloseable {
    private static final int MAX_ENTRIES=256, MAX_CHARS=2*1024*1024, MAX_SYMBOLS=12_000;
    private record Entry(String language,String source,List<OutlineView.Symbol> symbols,int weight) {}
    private final LinkedHashMap<Path,Entry> entries=new LinkedHashMap<>(16,.75f,true);
    private int chars,symbols;
    private boolean closed;

    List<OutlineView.Symbol> symbols(Path path,String language,String source,BooleanSupplier cancelled) {
        synchronized(this){
            if(closed||cancelled.getAsBoolean())return List.of();
            Entry previous=entries.get(path);
            if(previous!=null&&Objects.equals(previous.language,language)&&previous.source.equals(source))return previous.symbols;
        }
        // Parsing runs outside the lock; cancel/close and unrelated queries never wait for it.
        var parsed=OutlineView.localSymbols(language,source);
        int weight=count(parsed);
        synchronized(this){
            if(closed||cancelled.getAsBoolean())return List.of();
            Entry old=entries.remove(path);
            if(old!=null)subtract(old);
            if(source.length()<=MAX_CHARS&&weight<=MAX_SYMBOLS){
                while(!entries.isEmpty()&&(entries.size()>=MAX_ENTRIES||chars+source.length()>MAX_CHARS||symbols+weight>MAX_SYMBOLS)){
                    var first=entries.pollFirstEntry();
                    subtract(first.getValue());
                }
                entries.put(path,new Entry(language,source,parsed,weight));
                chars+=source.length();symbols+=weight;
            }
        }
        return parsed;
    }
    private void subtract(Entry entry){chars-=entry.source.length();symbols-=entry.weight;}
    private static int count(List<OutlineView.Symbol> items){
        int n=0;
        for(var item:items){n+=1+count(item.children());if(n>MAX_SYMBOLS)return n;}
        return n;
    }
    synchronized int entries(){return entries.size();}
    synchronized int retainedChars(){return chars;}
    synchronized int retainedSymbols(){return symbols;}
    @Override public synchronized void close(){closed=true;entries.clear();chars=0;symbols=0;}
}
