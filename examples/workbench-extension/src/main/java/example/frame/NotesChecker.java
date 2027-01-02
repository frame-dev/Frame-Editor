package example.frame;
import java.nio.file.*;
import java.util.Set;

/** Offline read-only checker for the explicitly selected note. Host owns this process. */
public final class NotesChecker {
    private static final Set<String> DIRECTIVES=Set.of("note","task","done","review");
    public static int check(String text){
        int count=0;
        for(String line:text.split("\\R")){
            String stripped=line.strip();
            if(stripped.isEmpty()||stripped.startsWith("#"))continue;
            String token=stripped.split("\\s+",2)[0];
            if(!DIRECTIVES.contains(token))throw new IllegalArgumentException("Unknown directive at entry "+(count+1));
            count++;
        }
        return count;
    }
    public static void main(String[] args)throws Exception{
        if(args.length!=1)throw new IllegalArgumentException("Select a saved SDK Notes file");
        Path file=Path.of(args[0]);
        if(!Files.isRegularFile(file)||Files.size(file)>1024*1024)throw new IllegalArgumentException("Note must be an ordinary file under 1 MiB");
        System.out.println("SDK Notes checked "+check(Files.readString(file))+" entries.");
    }
}