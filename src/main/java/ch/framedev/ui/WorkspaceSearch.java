package ch.framedev.ui;

import ch.framedev.editor.DocumentTab;
import ch.framedev.editor.TextFileIO;
import java.io.*;
import java.nio.*;
import java.nio.charset.*;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.util.*;
import java.util.function.*;
import java.util.regex.*;

/** Worker-side bounded project search and exact, selectable replacement planning. Never writes source files. */
final class WorkspaceSearch {
    static final int MAX_MATCHES=5000,MAX_FILE_BYTES=4_194_304,MAX_FILES=100_000;
    private static final int SNAPSHOT_BUDGET=16_000_000,MAX_REVIEW_FILES=32,MAX_REVIEW_CHARS=524_288,MAX_REPLACE_CHARS=8_000_000;
    private WorkspaceSearch(){}
    record Options(String query,boolean matchCase,boolean wholeWord,boolean regex,String includes,String excludes,
                   int maxMatches,int maxFileBytes,int maxFiles){
        Options{
            if(query==null||query.isEmpty()||query.length()>4096)throw new IllegalArgumentException("Enter 1–4096 search characters");
            if(maxMatches<1||maxMatches>MAX_MATCHES||maxFileBytes<1||maxFileBytes>MAX_FILE_BYTES||maxFiles<1||maxFiles>MAX_FILES)
                throw new IllegalArgumentException("Invalid search limits");
        }
        Pattern pattern(){
            String expression=regex?query:Pattern.quote(query);
            if(wholeWord)expression="(?<![\\p{L}\\p{M}\\p{N}_$])(?:"+expression+")(?![\\p{L}\\p{M}\\p{N}_$])";
            return Pattern.compile(expression,Pattern.MULTILINE|(matchCase?0:Pattern.CASE_INSENSITIVE|Pattern.UNICODE_CASE));
        }
    }
    record OpenSnapshot(DocumentTab tab,int revision,String text,String fingerprint,long stamp,boolean dirty){}
    record Disk(DocumentTab.LoadedFile loaded,TextFileIO.Version version,boolean mixedNewlines){}
    record Match(int index,int start,int end,int line,int column,String excerpt){}
    record FileResult(Path path,String before,Disk disk,OpenSnapshot open,List<Match> matches,String replacementProblem){
        FileResult{matches=List.copyOf(matches);}
        boolean replaceable(){return replacementProblem==null;}
    }
    record Summary(int visited,int searched,int skipped,int files,int matches,boolean limited,boolean cancelled){}
    record Selection(FileResult file,Set<Integer> matches){
        Selection{matches=Set.copyOf(matches);}
    }
    record Edit(int start,int end,String replacement){}
    record Target(FileResult file,List<Edit> edits,String after){
        Target{edits=List.copyOf(edits);}
    }
    record Plan(Path root,List<Target> targets,int count){
        Plan{targets=List.copyOf(targets);}
    }

    private record Glob(PathMatcher matcher,PathMatcher rootMatcher,boolean baseName){
        boolean matches(Path relative){
            return matcher.matches(relative)||rootMatcher!=null&&rootMatcher.matches(relative)
                    ||baseName&&relative.getFileName()!=null&&matcher.matches(relative.getFileName());
        }
    }
    private static List<Glob> globs(String value){
        if(value==null||value.isBlank())return List.of();
        if(value.length()>4096)throw new IllegalArgumentException("Glob filter too long");
        var result=new ArrayList<Glob>();
        for(String item:value.split(";")){
            String glob=item.strip();if(glob.isEmpty())continue;
            if(glob.startsWith("/")||glob.startsWith("\\")||glob.matches("^[A-Za-z]:.*"))
                throw new IllegalArgumentException("Use relative globs inside the selected project");
            var fs=FileSystems.getDefault();
            PathMatcher matcher=fs.getPathMatcher("glob:"+glob);
            PathMatcher root=glob.startsWith("**/")?fs.getPathMatcher("glob:"+glob.substring(3)):null;
            result.add(new Glob(matcher,root,!glob.contains("/")&&!glob.contains("\\")));
            if(result.size()>64)throw new IllegalArgumentException("Too many glob filters");
        }
        return List.copyOf(result);
    }
    static void validate(Options options){
        options.pattern();globs(options.includes());globs(options.excludes());
    }
    private static boolean allowed(Path relative,List<Glob> include,List<Glob> exclude){
        if(excluded(relative,exclude))return false;
        return include.isEmpty()||include.stream().anyMatch(glob->glob.matches(relative));
    }

    private static boolean excluded(Path relative,List<Glob> exclude){
        for(Path part=relative;part!=null;part=part.getParent()){
            Path current=part;
            if(exclude.stream().anyMatch(glob->glob.matches(current)))return true;
        }
        return false;
    }

    static Summary scan(Path root,Options options,Map<Path,OpenSnapshot> open,BooleanSupplier cancelled,
                        Consumer<FileResult> incremental)throws IOException{
        root=root.toRealPath();
        final Path scope=root;
        Pattern pattern=options.pattern();
        var include=globs(options.includes());var exclude=globs(options.excludes());
        int[] count=new int[6]; // visited, searched, skipped, files, matches, retained characters
        boolean[] limited={false};
        ProjectFiles.Walk walk=ProjectFiles.walk(root,cancelled,path->excluded(scope.relativize(path),exclude),(path,attrs)->{
            if(cancelled.getAsBoolean())return false;
            if(count[0]>=options.maxFiles()){limited[0]=true;return false;}
            count[0]++;
            if(!allowed(scope.relativize(path),include,exclude))return true;
            if(attrs.size()>options.maxFileBytes()){count[2]++;return true;}
            Disk disk;
            try{disk=read(scope,path,options.maxFileBytes());}
            catch(IOException error){count[2]++;return true;}
            OpenSnapshot snapshot=open.get(path);
            String before=snapshot==null?disk.loaded().text():snapshot.text();
            if(before==null||before.length()>options.maxFileBytes()||before.indexOf(0)>=0){count[2]++;return true;}
            count[1]++;
            List<Match> matches;
            try{matches=find(pattern,before,options.maxMatches()-count[4],cancelled);}
            catch(Abort abort){if(cancelled.getAsBoolean())return false;throw new IOException("Search expression exceeded its time limit; simplify the pattern");}
            catch(StackOverflowError error){throw new IOException("Search expression is too deeply nested; simplify the pattern");}
            if(matches.isEmpty())return true;
            int weight=before.length()+(snapshot==null?0:disk.loaded().text().length());
            if(count[5]+weight>SNAPSHOT_BUDGET){limited[0]=true;return false;}
            count[5]+=weight;
            String issue=disk.mixedNewlines()?"Mixed line endings; use an explicit editor operation instead.":null;
            if(snapshot!=null&&(!Objects.equals(snapshot.fingerprint(),disk.version().sha256())
                    ||snapshot.stamp()!=disk.loaded().stamp()))issue="File changed on disk; review/reload before replacing.";
            incremental.accept(new FileResult(path,before,disk,snapshot,matches,issue));
            count[3]++;count[4]+=matches.size();
            if(count[4]>=options.maxMatches()){limited[0]=true;return false;}
            return true;
        });
        return new Summary(count[0],count[1],count[2],count[3],count[4],limited[0]||walk.limited(),cancelled.getAsBoolean());
    }

    static Disk read(Path root,Path path,int maximum)throws IOException{
        if(!path.startsWith(root)||!path.equals(path.toRealPath()))throw new IOException("File path changed or points through a link");
        var before=Files.readAttributes(path,BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
        if(!before.isRegularFile()||before.size()>maximum)throw new IOException("Not a bounded regular file");
        byte[] bytes;
        try(var in=Files.newInputStream(path,LinkOption.NOFOLLOW_LINKS)){bytes=in.readNBytes(maximum+1);}
        if(bytes.length>maximum)throw new IOException("File grew beyond the search limit");
        var after=Files.readAttributes(path,BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
        if(!path.equals(path.toRealPath())||!after.isRegularFile()||before.size()!=after.size()||bytes.length!=after.size()
                ||!before.lastModifiedTime().equals(after.lastModifiedTime())||!Objects.equals(before.fileKey(),after.fileKey()))
            throw new IOException("File changed during search");
        String raw=StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
        if(raw.chars().anyMatch(c->Character.isISOControl(c)&&c!='\r'&&c!='\n'&&c!='\t'&&c!='\f'))
            throw new IOException("Binary or unsupported source encoding");
        boolean bom=raw.startsWith("\uFEFF");
        boolean crlf=false,cr=false,lf=false;
        for(int i=0;i<raw.length();i++){
            if(raw.charAt(i)=='\r'){
                if(i+1<raw.length()&&raw.charAt(i+1)=='\n'){crlf=true;i++;}else cr=true;
            }else if(raw.charAt(i)=='\n')lf=true;
        }
        boolean mixed=(crlf?1:0)+(cr?1:0)+(lf?1:0)>1;
        String newline=crlf?"\r\n":cr?"\r":"\n";
        String normalized=raw.substring(bom?1:0).replace("\r\n","\n").replace('\r','\n');
        String digest;
        try{digest=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));}
        catch(java.security.NoSuchAlgorithmException impossible){throw new AssertionError(impossible);}
        var version=new TextFileIO.Version(path,true,digest,bytes.length,after.lastModifiedTime(),after.fileKey());
        return new Disk(new DocumentTab.LoadedFile(path,normalized,after.lastModifiedTime().toMillis(),digest,newline,bom),version,mixed);
    }

    private static final class Abort extends RuntimeException{
        private static final long serialVersionUID = 1L;
    }
    private static final class Budget {
        final BooleanSupplier cancelled;final long deadline=System.nanoTime()+1_500_000_000L;int calls;
        Budget(BooleanSupplier cancelled){this.cancelled=cancelled;}
        void check(){if(cancelled.getAsBoolean()||Thread.currentThread().isInterrupted()||System.nanoTime()>deadline)throw new Abort();}
        void tick(){if((++calls&255)==0)check();}
    }
    private record GuardedText(String text,int start,int end,Budget budget) implements CharSequence {
        public int length(){return end-start;}
        public char charAt(int index){Objects.checkIndex(index,length());budget.tick();return text.charAt(start+index);}
        public CharSequence subSequence(int from,int to){Objects.checkFromToIndex(from,to,length());return new GuardedText(text,start+from,start+to,budget);}
        public String toString(){budget.check();return text.substring(start,end);}
    }
    private static Matcher matcher(Pattern pattern,String text,Budget budget){return pattern.matcher(new GuardedText(text,0,text.length(),budget));}
    private static List<Match> find(Pattern pattern,String source,int limit,BooleanSupplier cancelled){
        var budget=new Budget(cancelled);Matcher matcher=matcher(pattern,source,budget);
        var matches=new ArrayList<Match>();
        int line=0,lineStart=0,lineEnd=source.indexOf('\n');if(lineEnd<0)lineEnd=source.length();
        while(matches.size()<limit&&matcher.find()){
            budget.check();int start=matcher.start(),end=matcher.end();
            while(lineEnd<start&&lineEnd<source.length()){
                line++;lineStart=lineEnd+1;lineEnd=source.indexOf('\n',lineStart);if(lineEnd<0)lineEnd=source.length();
            }
            int from=Math.max(lineStart,start-90),to=Math.min(lineEnd,Math.max(start,Math.min(end,lineEnd))+180);
            to=Math.min(to,from+420);
            String excerpt=(from>lineStart?"…":"")+source.substring(from,to)+(to<lineEnd||end>lineEnd?"…":"");
            matches.add(new Match(matches.size(),start,end,line,start-lineStart,excerpt));
        }
        return List.copyOf(matches);
    }

    static Plan plan(Path root,Options options,String replacement,List<Selection> selections,BooleanSupplier cancelled)throws IOException{
        if(replacement==null||replacement.length()>4096||replacement.indexOf(0)>=0)
            throw new IllegalArgumentException("Replacement must contain at most 4096 characters and no NUL");
        replacement=replacement.replace("\r\n","\n").replace('\r','\n');
        if(selections.isEmpty()||selections.size()>MAX_REVIEW_FILES)
            throw new IOException("Select matches in 1–"+MAX_REVIEW_FILES+" files per reviewed replacement.");
        var targets=new ArrayList<Target>();var seen=new HashSet<Path>();int count=0,total=0;
        Pattern pattern=options.pattern();
        for(var selected:selections){
            if(cancelled.getAsBoolean())throw new IOException("Replacement review cancelled");
            FileResult file=selected.file();
            if(!file.path().startsWith(root)||!seen.add(file.path()))throw new IOException("Invalid or duplicate target");
            if(!file.replaceable())throw new IOException(root.relativize(file.path())+": "+file.replacementProblem());
            if(file.before().length()>MAX_REVIEW_CHARS)throw new IOException("File too large for a complete reviewed replacement: "+root.relativize(file.path()));
            if(selected.matches().isEmpty()||selected.matches().stream().anyMatch(i->i<0||i>=file.matches().size()))
                throw new IOException("Invalid match selection");
            var edits=new ArrayList<Edit>();
            try{
                Budget budget=new Budget(cancelled);Matcher matcher=matcher(pattern,file.before(),budget);
                int index=0,highest=Collections.max(selected.matches());
                long expansion=0;
                while(index<=highest&&matcher.find()){
                    budget.check();Match original=file.matches().get(index);
                    int start=matcher.start(),end=matcher.end();
                    if(start!=original.start()||end!=original.end())throw new IOException("Search result no longer matches review");
                    if(selected.matches().contains(index)){
                        String value=options.regex()?expand(matcher,replacement):replacement;
                        expansion+=value.length();
                        if(expansion>MAX_REPLACE_CHARS)throw new IOException("Expanded replacements are too large");
                        if(!file.before().substring(start,end).equals(value))edits.add(new Edit(start,end,value));
                    }
                    index++;
                }
                if(index<=highest)throw new IOException("Search matches changed");
            }catch(Abort|StackOverflowError error){throw new IOException("Replacement expression cancelled or too complex");}
            long newLength=file.before().length();
            for(Edit edit:edits)newLength+=(long)edit.replacement().length()-(edit.end()-edit.start());
            if(newLength>MAX_REVIEW_CHARS||newLength<0||total+newLength+file.before().length()>MAX_REPLACE_CHARS)
                throw new IOException("Reviewed replacement exceeds the safe preview size. Select fewer matches.");
            if(edits.isEmpty())continue;
            var after=new StringBuilder(file.before());
            for(Edit edit:edits.reversed())after.replace(edit.start(),edit.end(),edit.replacement());
            total+=after.length()+file.before().length();count+=edits.size();
            targets.add(new Target(file,edits,after.toString()));
        }
        if(targets.isEmpty())throw new IOException("Selected replacements would not change any text");
        return new Plan(root,targets,count);
    }

    /** Bounded Java-style numbered and named group expansion. */
    private static String expand(Matcher match,String replacement){
        var result=new StringBuilder();
        for(int i=0;i<replacement.length();){
            char c=replacement.charAt(i++);String token;
            if(c=='\\'){
                if(i==replacement.length())throw new IllegalArgumentException("Trailing escape in regex replacement");
                token=String.valueOf(replacement.charAt(i++));
            }else if(c=='$'){
                if(i==replacement.length())throw new IllegalArgumentException("Missing regex replacement group");
                if(replacement.charAt(i)=='{'){
                    int end=replacement.indexOf('}',++i);if(end<0)throw new IllegalArgumentException("Unclosed named replacement group");
                    token=match.group(replacement.substring(i,end));i=end+1;
                }else{
                    char digit=replacement.charAt(i++);if(digit<'0'||digit>'9')throw new IllegalArgumentException("Invalid regex replacement group");
                    int group=digit-'0';if(group>match.groupCount())throw new IllegalArgumentException("Unknown replacement group $"+group);
                    while(i<replacement.length()){
                        char next=replacement.charAt(i);
                        if(next<'0'||next>'9'||(long)group*10+next-'0'>match.groupCount())break;
                        group=group*10+next-'0';i++;
                    }
                    token=match.group(group);
                }
            }else token=String.valueOf(c);
            if(token!=null){
                if(result.length()+token.length()>MAX_REVIEW_CHARS)throw new IllegalArgumentException("Expanded replacement is too large");
                result.append(token);
            }
        }
        return result.toString();
    }
    static void verifyDisk(Plan plan,BooleanSupplier cancelled)throws IOException{
        for(Target target:plan.targets()){
            if(cancelled.getAsBoolean())throw new IOException("Replacement cancelled");
            FileResult file=target.file();
            var current=read(plan.root(),file.path(),MAX_FILE_BYTES);
            if(!current.version().equals(file.disk().version()))throw new IOException("File changed since search: "+plan.root().relativize(file.path()));
        }
    }
}
