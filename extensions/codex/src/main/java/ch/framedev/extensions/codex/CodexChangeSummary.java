package ch.framedev.extensions.codex;

import ch.framedev.assistant.ProjectEditSession;
import com.google.gson.*;
import java.nio.file.Path;
import java.util.*;
import java.util.regex.Pattern;

/** Exact staged-review diff statistics; deliberately partial, protocol-only statistics for live Full access. */
final class CodexChangeSummary {
    record Counts(long added,long deleted) {}
    record Row(String path,String displayName,Counts counts,String detail) {}
    record Report(boolean fullAccess,boolean completed,List<Row> rows,boolean truncated) {
        Report{rows=List.copyOf(rows);}
        long added(){return rows.stream().filter(r->r.counts()!=null).mapToLong(r->r.counts().added()).sum();}
        long deleted(){return rows.stream().filter(r->r.counts()!=null).mapToLong(r->r.counts().deleted()).sum();}
        long unknown(){return rows.stream().filter(r->r.counts()==null).count();}
        String title(){return fullAccess?"Reported live file changes":"Proposed file changes";}
        String explanation(){return fullAccess
                ?(completed?"Completed file-change reports only; command edits may not be reported.":"Turn incomplete; completed file-change reports only.")
                :"From the staged review; changes require explicit acceptance.";}
    }
    private static final int MAX_FILES=256,MAX_ITEMS=512,MAX_DIFF=1_048_576;
    private static final Pattern HUNK=Pattern.compile("^@@ -(\\d+)(?:,(\\d+))? \\+(\\d+)(?:,(\\d+))? @@(?:.*)?$");
    private CodexChangeSummary(){}

    static Report staged(ProjectEditSession.Review review){
        var rows=new ArrayList<Row>();var budget=new Budget();
        for(var change:review.changes()){
            String path=change.relativePath().toString();
            Counts counts=change.kind()==ProjectEditSession.Kind.CREATE?
                    new Counts(lines(change.after()).size(),0):compare(change.before(),change.after(),budget);
            rows.add(new Row(path,display(path),counts,counts==null?"Exact diff exceeded the safe computation budget.":change.kind()==ProjectEditSession.Kind.CREATE?"New file":"Modified file"));
        }
        return new Report(false,true,rows,false);
    }
    static Counts compare(String before,String after){return compare(before,after,new Budget());}
    private static final class Budget {
        long operations=12_000_000L;final long deadline=System.nanoTime()+2_000_000_000L;
        boolean spend(){return operations-->0&&(operations%1024!=0||System.nanoTime()<deadline);}
    }
    /** A line token includes its exact terminator; adding/removing a final newline changes that line. */
    static List<String> lines(String text){
        if(text==null||text.isEmpty())return List.of();
        var result=new ArrayList<String>();int start=0;
        for(int i=0;i<text.length();i++){
            char c=text.charAt(i);
            if(c=='\r'||c=='\n'){
                if(c=='\r'&&i+1<text.length()&&text.charAt(i+1)=='\n')i++;
                result.add(text.substring(start,i+1));start=i+1;
            }
        }
        if(start<text.length())result.add(text.substring(start));
        return result;
    }
    /** Myers shortest edit distance; matches determine exact insert/delete counts. No estimated fallback. */
    private static Counts compare(String before,String after,Budget budget){
        if(Objects.equals(before,after))return new Counts(0,0);
        var a=lines(before);var b=lines(after);int start=0,n=a.size(),m=b.size();
        while(start<n&&start<m&&Objects.equals(a.get(start),b.get(start)))start++;
        while(n>start&&m>start&&Objects.equals(a.get(n-1),b.get(m-1))){n--;m--;}
        n-=start;m-=start;
        if(n==0||m==0)return new Counts(m,n);
        // Entirely disjoint changed middle ranges have an exact, immediate answer.
        var set=new HashSet<String>();for(int i=0;i<n;i++)set.add(a.get(start+i));
        boolean common=false;for(int i=0;i<m;i++)if(set.contains(b.get(start+i))){common=true;break;}
        if(!common)return new Counts(m,n);
        if(!budget.spend())return null;
        int max=n+m,offset=max+1;var frontier=new int[2*max+3];frontier[offset+1]=0;
        for(int d=0;d<=max;d++)for(int k=-d;k<=d;k+=2){
            if(!budget.spend())return null;
            int i=offset+k;
            int x=k==-d||(k!=d&&frontier[i-1]<frontier[i+1])?frontier[i+1]:frontier[i-1]+1;
            int y=x-k;
            while(x<n&&y<m&&Objects.equals(a.get(start+x),b.get(start+y))){
                if(!budget.spend())return null;x++;y++;
            }
            frontier[i]=x;
            if(x>=n&&y>=m){long matched=((long)n+m-d)/2;return new Counts(m-matched,n-matched);}
        }
        return null;
    }

    /** Data contract in the pinned official app-server: add/delete diff is raw content; update is unified diff. */
    static Counts patchCounts(JsonObject change){
        JsonObject kind=object(change,"kind");
        String type=string(kind,"type");String diff=stringOrNull(change,"diff");
        if(diff==null||diff.length()>MAX_DIFF||diff.codePoints().anyMatch(c->Character.isISOControl(c)&&c!='\n'&&c!='\r'&&c!='\t'))return null;
        // Binary markers are not lines of source; conservative even if presented as text.
        if(diff.startsWith("GIT binary patch")||diff.startsWith("Binary files ")&&diff.trim().endsWith(" differ"))return null;
        return switch(type){
            case "add"->new Counts(lines(diff).size(),0);
            case "delete"->new Counts(0,lines(diff).size());
            case "update"->{
                // A move's event includes an additional destination suffix and may overlap further events.
                if(movePath(kind)!=null)yield null;
                yield unified(diff);
            }
            default->null;
        };
    }
    static Counts unified(String diff){
        if(diff==null||diff.isEmpty()||diff.length()>MAX_DIFF)return null;
        String[] lines=diff.split("\n",-1);int used=lines.length-(diff.endsWith("\n")?1:0);
        boolean inHunk=false,sawHunk=false,previousContent=false;long left=0,right=0,plus=0,minus=0;
        for(int i=0;i<used;i++){
            String line=lines[i];String header=line.endsWith("\r")?line.substring(0,line.length()-1):line;
            var match=HUNK.matcher(header);
            if(match.matches()){
                if(inHunk&&(left!=0||right!=0))return null;
                try{left=match.group(2)==null?1:Long.parseLong(match.group(2));right=match.group(4)==null?1:Long.parseLong(match.group(4));}catch(NumberFormatException bad){return null;}
                if(left>MAX_DIFF||right>MAX_DIFF)return null;
                inHunk=true;sawHunk=true;previousContent=false;continue;
            }
            if(!inHunk){
                if(header.startsWith("--- ")||header.startsWith("+++ ")||header.startsWith("diff --git ")||header.startsWith("index "))continue;
                return null;
            }
            if(header.equals("\\ No newline at end of file")){
                if(!previousContent)return null;previousContent=false;continue;
            }
            if(line.isEmpty())return null;
            switch(line.charAt(0)){
                case ' '->{left--;right--;}
                case '+'->{right--;plus++;}
                case '-'->{left--;minus++;}
                default->{return null;}
            }
            previousContent=true;
            if(left<0||right<0)return null;
        }
        return sawHunk&&left==0&&right==0?new Counts(plus,minus):null;
    }

    /** One collector per Full access turn. Only final successful fileChange items count. */
    static final class Live {
        private final Path root;
        private final Set<String> items=new HashSet<>();
        private final Map<String,Row> rows=new LinkedHashMap<>();
        private final Map<String,String> aliases=new HashMap<>();
        private String observedTurn;
        private boolean truncated;
        Live(Path root){this.root=root.toAbsolutePath().normalize();}
        synchronized void accept(String expectedThread,String expectedTurn,String method,JsonObject params){
            if(!"item/completed".equals(method)||expectedThread==null||!expectedThread.equals(string(params,"threadId")))return;
            String turn=string(params,"turnId");if(turn.isBlank()||expectedTurn!=null&&!expectedTurn.equals(turn))return;
            if(observedTurn!=null&&!observedTurn.equals(turn))return;
            var item=object(params,"item");
            if(!"fileChange".equals(string(item,"type"))||!"completed".equals(string(item,"status")))return;
            String id=string(item,"id");if(id.isBlank()){truncated=true;return;}
            observedTurn=turn;
            if(items.contains(id))return;
            if(items.size()>=MAX_ITEMS){truncated=true;return;}items.add(id);
            if(!item.has("changes")||!item.get("changes").isJsonArray()){truncated=true;return;}
            for(var value:item.getAsJsonArray("changes")){
                if(!value.isJsonObject()){truncated=true;continue;}
                var change=value.getAsJsonObject();String path=stringOrNull(change,"path");
                String key=pathKey(path);
                if(key==null){truncated=true;continue;}
                String original=canonicalKey(key);
                var previous=rows.get(original);
                String move=movePath(object(change,"kind"));String destination=pathKey(move);
                String shown=previous==null?projectRelative(path):previous.path();
                if(move!=null){
                    shown+=" -> "+projectRelative(move);
                    if(destination!=null&&aliases.size()>=MAX_ITEMS)truncated=true;
                    if(destination!=null&&aliases.size()<MAX_ITEMS){
                        String existingKey=canonicalKey(destination);
                        if(!existingKey.equals(original)){
                            rows.remove(existingKey);aliases.put(existingKey,original);
                        }
                        if(!destination.equals(original))aliases.put(destination,original);
                    }
                }
                if(previous!=null){
                    rows.put(original,new Row(shown,display(shown),null,"Multiple patch reports for this file; final net counts are unknown."));
                    continue;
                }
                if(rows.size()>=MAX_FILES){truncated=true;continue;}
                Counts counts=patchCounts(change);
                rows.put(original,new Row(shown,display(shown),counts,move!=null?"Moved file; net counts unknown.":counts==null?"Missing, binary, malformed or oversized patch; line counts unknown.":"Reported completed patch"));
            }
        }
        synchronized Report report(String expectedTurn,boolean completed){
            // Early events can arrive before the turn response; do not retain events for a different turn.
            if(expectedTurn!=null&&observedTurn!=null&&!expectedTurn.equals(observedTurn))return new Report(true,completed,List.of(),true);
            if(truncated)return new Report(true,completed,rows.values().stream().map(r->new Row(r.path(),r.displayName(),null,"Reporting limit or malformed item; net counts cannot be confirmed.")).toList(),true);
            return new Report(true,completed,List.copyOf(rows.values()),false);
        }
        private String canonicalKey(String key){
            for(int i=0;i<MAX_FILES;i++){
                String next=aliases.get(key);if(next==null||next.equals(key))return key;key=next;
            }
            return key;
        }
        private String pathKey(String path){
            if(path==null||path.isBlank()||path.length()>4096||path.codePoints().anyMatch(c->Character.isISOControl(c)||Character.getType(c)==Character.FORMAT))return null;
            try{
                var absolute=root.resolve(Path.of(path)).normalize().toString();
                return CodexProcess.windows(System.getProperty("os.name"))?absolute.toLowerCase(Locale.ROOT):absolute;
            }catch(RuntimeException invalid){return null;}
        }
        private String projectRelative(String path){
            try{Path absolute=root.resolve(Path.of(path)).normalize();return absolute.startsWith(root)?root.relativize(absolute).toString():absolute.toString();}
            catch(RuntimeException invalid){return "Unknown path";}
        }
    }
    static String display(String path){
        // Compact basename with parent path retained in tooltip; moves retain both names where possible.
        int move=path.indexOf(" -> ");
        if(move>=0)return shortName(path.substring(0,move))+" -> "+shortName(path.substring(move+4));
        return shortName(path);
    }
    private static String shortName(String path){
        int slash=Math.max(path.lastIndexOf('/'),path.lastIndexOf('\\'));String name=slash>=0?path.substring(slash+1):path;
        name=name.replaceAll("[\\p{Cntrl}\\p{Cf}]"," ");
        return name.length()>42?name.substring(0,20)+"..."+name.substring(name.length()-19):name;
    }
    private static String movePath(JsonObject kind){
        String destination=stringOrNull(kind,"movePath");if(destination==null)destination=stringOrNull(kind,"move_path");
        return destination==null||destination.isBlank()?null:destination;
    }
    private static JsonObject object(JsonObject o,String key){return o!=null&&o.has(key)&&o.get(key).isJsonObject()?o.getAsJsonObject(key):new JsonObject();}
    private static String string(JsonObject o,String key){return Objects.requireNonNullElse(stringOrNull(o,key),"");}
    private static String stringOrNull(JsonObject o,String key){return o!=null&&o.has(key)&&o.get(key).isJsonPrimitive()&&o.getAsJsonPrimitive(key).isString()?o.get(key).getAsString():null;}
}
