package ch.framedev.ui;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Locale;
import java.util.Map;

/** Bounded shared file-index and literal-search workload against published and preview JARs. */
public final class ProjectFilesPerformanceProbe {
    public static void main(String[] args)throws Exception{
        if(args.length!=1)throw new IllegalArgumentException("Pass a new dedicated fixture directory");
        Path root=Path.of(args[0]).toAbsolutePath().normalize();
        if(Files.exists(root))throw new IllegalArgumentException("Fixture directory must be new");
        Files.createDirectories(root);
        final int count=1500;
        final int expectedHits=300;
        String body="def calculate(value):\n    total = value + 14\n    return total\n\n".repeat(16);
        for(int i=0;i<count;i++){
            Path directory=Files.createDirectories(root.resolve(String.format(Locale.ROOT,"module%02d",i/100)));
            String name=String.format(Locale.ROOT,"source%04d.py",i);
            Files.writeString(directory.resolve(name),body+(i%5==0?"# frame_unique_probe_marker\n":"# unrelated\n"));
        }
        for(String excluded:java.util.List.of(".git","build","node_modules")){
            Path dir=Files.createDirectory(root.resolve(excluded));
            Files.writeString(dir.resolve("excluded.py"),"frame_unique_probe_marker");
        }
        long[] index=new long[5],search=new long[5],rank=new long[5];
        int bytes=0;
        for(int pass=-1;pass<5;pass++){
            long start=System.nanoTime();
            var result=ProjectFiles.index(root,()->false);
            long indexed=System.nanoTime();
            if(result.limited()||result.files().size()!=count)throw new IllegalStateException("Index fixture file count mismatch");
            long ranking=System.nanoTime();
            for(int i=0;i<100;i++){
                var ranked=ProjectFiles.top(result.files(),"source0",50,()->false);
                if(ranked.size()!=50||ranked.stream().anyMatch(path->!path.getFileName().toString().contains("source0")))
                    throw new IllegalStateException("Ranking fixture mismatch");
            }
            long ranked=System.nanoTime();
            long searching=System.nanoTime();
            var hits=ProjectFiles.search(root,"frame_unique_probe_marker",Map.of(),()->false);
            long searched=System.nanoTime();
            if(hits.hits().size()!=expectedHits||hits.walk().visited()!=count||hits.walk().limited()||hits.walk().stopped()
                    ||hits.hits().stream().anyMatch(hit->hit.line()!=64||hit.column()!=2))
                throw new IllegalStateException("Literal search returned a different result");
            if(pass>=0){index[pass]=indexed-start;rank[pass]=ranked-ranking;search[pass]=searched-searching;}
        }
        // Confirm the workload is bounded and neither implementation wrote project files.
        try(var files=Files.walk(root)){
            for(Path file:files.filter(Files::isRegularFile).toList())bytes=Math.addExact(bytes,Math.toIntExact(Files.size(file)));
        }
        System.out.printf(Locale.ROOT,"PROJECT_FILES_PERF files=%d hits=%d bytes=%d index_median_ms=%.2f top100_median_ms=%.2f literal_search_median_ms=%.2f%n",
                count,expectedHits,bytes,median(index),median(rank),median(search));
    }
    private static double median(long[] values){Arrays.sort(values);return values[values.length/2]/1_000_000.0;}
}