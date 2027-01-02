package ch.framedev.ui;

import java.lang.reflect.*;
import java.nio.file.*;
import java.util.*;

/** Same-source generated directory/search and exact incremental lexical indexing probe. */
public final class ProjectIndexAuditProbe {
    private static long count(List<OutlineView.Symbol> list,String query){
        long found=0;
        for(var symbol:list){if(symbol.name().contains(query))found++;found+=count(symbol.children(),query);}
        return found;
    }
    public static void main(String[] args)throws Exception{
        Path root=Files.createDirectories(Path.of(args[0]).toAbsolutePath());
        Path source=Files.createDirectories(root.resolve("src"));
        var files=new ArrayList<Path>();
        StringBuilder content=new StringBuilder();
        for(int i=0;i<75;i++)content.append("class Source").append(i).append(" {}\n");
        for(int i=0;i<100;i++)files.add(Files.writeString(source.resolve("File"+i+".java"),content));
        for(String dir:List.of("archive",".next","target","node_modules")){
            Path excluded=Files.createDirectories(root.resolve(dir+"/nested"));
            for(int i=0;i<1500;i++)Files.writeString(excluded.resolve(i+".java"),"class SourceExcluded {}");
        }
        var options=new WorkspaceSearch.Options("class Source0",true,false,false,"**/*.java","archive;.next",1000,262144,100000);
        double[] search=new double[5],lexical=new double[5];
        long visited=0,results=0,symbols=0,reused=0;
        Object cache=null;Method method=null;
        try{
            var cls=Class.forName("ch.framedev.ui.WorkspaceLexicalCache");
            var ctor=cls.getDeclaredConstructor();ctor.setAccessible(true);cache=ctor.newInstance();
            method=cls.getDeclaredMethod("symbols",Path.class,String.class,String.class,java.util.function.BooleanSupplier.class);
            method.setAccessible(true);
        }catch(ClassNotFoundException baseline){}
        Map<Path,List<OutlineView.Symbol>> preceding=new HashMap<>();
        try {
            for(int pass=0;pass<5;pass++){
                var actual=new HashSet<Path>();
                long start=System.nanoTime();
                var summary=WorkspaceSearch.scan(root,options,Map.of(),()->false,f->actual.add(f.path()));
                search[pass]=(System.nanoTime()-start)/1e6;
                if(summary.matches()!=100||!actual.equals(new HashSet<>(files))||summary.limited()||summary.cancelled())
                    throw new IllegalStateException("Search result changed: "+summary);
                visited=summary.visited();results=summary.matches();
                start=System.nanoTime();long found=0;
                for(Path file:files){
                    String text=Files.readString(file);
                    List<OutlineView.Symbol> parsed;
                    if(cache==null)parsed=OutlineView.localSymbols("code",text);
                    else{
                        @SuppressWarnings("unchecked") var value=(List<OutlineView.Symbol>)method.invoke(cache,file,"code",text,(java.util.function.BooleanSupplier)()->false);
                        parsed=value;
                    }
                    if(preceding.put(file,parsed)==parsed)reused++;
                    found+=count(parsed,"Source");
                }
                if(found!=7500)throw new IllegalStateException("Lexical result changed: "+found);
                symbols=found;lexical[pass]=(System.nanoTime()-start)/1e6;
            }
        }finally{if(cache instanceof AutoCloseable resource)resource.close();}
        Arrays.sort(search);Arrays.sort(lexical);
        System.out.printf(Locale.ROOT,"INDEX_AUDIT visited=%d matches=%d lexical_symbols=%d reused=%d search_median_ms=%.2f lexical_median_ms=%.2f%n",visited,results,symbols,reused,search[2],lexical[2]);
    }
}
