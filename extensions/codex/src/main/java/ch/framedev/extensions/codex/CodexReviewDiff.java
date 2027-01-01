package ch.framedev.extensions.codex;

import java.util.*;

/** Bounded line-level review navigation. Never creates a patch or applies a partial file. */
final class CodexReviewDiff {
    record Range(int startLine,int endLine,int startOffset,int endOffset) {
        String display(){return startLine==endLine?"at "+(startLine+1):(startLine+1)==endLine?Integer.toString(endLine):(startLine+1)+"–"+endLine;}
    }
    record Hunk(Range before,Range after,boolean coarse) {}
    record Result(List<Hunk> hunks,boolean coarse){Result{hunks=List.copyOf(hunks);}}
    private record Line(String exact,int start,int end) {}
    private record Anchor(int oldLine,int newLine) {}
    private static final long CELL_BUDGET=2_000_000;
    private static final int HUNK_LIMIT=2000;

    static Result compare(String before,String after){
        List<Line> a=lines(Objects.requireNonNullElse(before,"")),b=lines(Objects.requireNonNull(after));
        var algorithm=new Builder(a,b);algorithm.compare(0,a.size(),0,b.size());return new Result(algorithm.hunks,algorithm.coarse);
    }
    private static List<Line> lines(String text){
        var list=new ArrayList<Line>();int start=0;
        for(int i=0;i<text.length();i++){ if((i&4095)==0)checkCancelled();
            char c=text.charAt(i);
            if(c=='\r'||c=='\n'){
                if(c=='\r'&&i+1<text.length()&&text.charAt(i+1)=='\n')i++;
                int end=i+1;list.add(new Line(text.substring(start,end),start,end));start=end;
            }
        }
        if(start<text.length())list.add(new Line(text.substring(start),start,text.length()));
        return list;
    }
    private static void checkCancelled(){if(Thread.currentThread().isInterrupted())throw new java.util.concurrent.CancellationException();}
    private static Range range(List<Line> lines,int start,int end){
        int from=start==lines.size()?(lines.isEmpty()?0:lines.getLast().end):lines.get(start).start;
        int to=start==end?from:lines.get(end-1).end;
        return new Range(start,end,from,to);
    }
    private static final class Builder {
        final List<Line> a,b;final ArrayList<Hunk> hunks=new ArrayList<>();long budget=CELL_BUDGET;boolean coarse;
        Builder(List<Line> a,List<Line> b){this.a=a;this.b=b;}
        boolean equal(int x,int y){return a.get(x).exact.equals(b.get(y).exact);}
        void add(int ax,int ae,int bx,int be,boolean approximate){
            if(ax==ae&&bx==be)return;
            // If a pathological edit produces thousands of alternating hunks, preserve the full
            // remaining coverage in a clearly marked coarse navigation region rather than freezing UI.
            if(hunks.size()>=HUNK_LIMIT){
                Hunk previous=hunks.removeLast();ax=previous.before.startLine;bx=previous.after.startLine;approximate=true;
            }
            coarse|=approximate;hunks.add(new Hunk(range(a,ax,ae),range(b,bx,be),approximate));
        }
        void compare(int ax,int ae,int bx,int be){
            while(ax<ae&&bx<be&&equal(ax,bx)){ax++;bx++;}
            while(ax<ae&&bx<be&&equal(ae-1,be-1)){ae--;be--;}
            if(ax==ae||bx==be){add(ax,ae,bx,be,false);return;}
            long cells=(ae-ax+1L)*(be-bx+1L);
            if(cells<=budget){lcs(ax,ae,bx,be);return;}
            // Patience anchors partition large files by unique, identical, ordered lines; each
            // gap receives exact bounded LCS if possible, otherwise a marked coarse region.
            var anchors=anchors(ax,ae,bx,be);
            if(anchors.isEmpty()){add(ax,ae,bx,be,true);return;}
            for(var anchor:anchors){checkCancelled();gap(ax,anchor.oldLine,bx,anchor.newLine);ax=anchor.oldLine+1;bx=anchor.newLine+1;}
            gap(ax,ae,bx,be);
        }
        void gap(int ax,int ae,int bx,int be){
            while(ax<ae&&bx<be&&equal(ax,bx)){ax++;bx++;}
            while(ax<ae&&bx<be&&equal(ae-1,be-1)){ae--;be--;}
            if(ax==ae||bx==be){add(ax,ae,bx,be,false);return;}
            if((ae-ax+1L)*(be-bx+1L)<=budget)lcs(ax,ae,bx,be);else add(ax,ae,bx,be,true);
        }
        void lcs(int ax,int ae,int bx,int be){
            int n=ae-ax,m=be-bx,w=m+1;budget-=(long)(n+1)*w;
            int[] dp=new int[(n+1)*w];
            for(int i=n-1;i>=0;i--){checkCancelled();for(int j=m-1;j>=0;j--)
                dp[i*w+j]=equal(ax+i,bx+j)?1+dp[(i+1)*w+j+1]:Math.max(dp[(i+1)*w+j],dp[i*w+j+1]);}
            int i=0,j=0,oldStart=0,newStart=0;
            while(i<n||j<m){
                if(i<n&&j<m&&equal(ax+i,bx+j)){
                    add(ax+oldStart,ax+i,bx+newStart,bx+j,false);i++;j++;oldStart=i;newStart=j;
                }else if(j==m||i<n&&dp[(i+1)*w+j]>=dp[i*w+j+1])i++;else j++;
            }
            add(ax+oldStart,ae,bx+newStart,be,false);
        }
        List<Anchor> anchors(int ax,int ae,int bx,int be){
            var old=new HashMap<String,Integer>();var newer=new HashMap<String,Integer>();
            for(int i=ax;i<ae;i++){if((i&1023)==0)checkCancelled();old.merge(a.get(i).exact,i,(left,right)->-1);}
            for(int j=bx;j<be;j++){if((j&1023)==0)checkCancelled();newer.merge(b.get(j).exact,j,(left,right)->-1);}
            var pairs=new ArrayList<Anchor>();
            for(int i=ax;i<ae;i++){
                String line=a.get(i).exact;Integer x=old.get(line),y=newer.get(line);
                if(x!=null&&x==i&&y!=null&&y>=0)pairs.add(new Anchor(i,y));
            }
            if(pairs.isEmpty())return List.of();
            int[] tail=new int[pairs.size()],previous=new int[pairs.size()];Arrays.fill(previous,-1);int n=0;
            for(int i=0;i<pairs.size();i++){
                int y=pairs.get(i).newLine,lo=0,hi=n;
                while(lo<hi){int mid=(lo+hi)>>>1;if(pairs.get(tail[mid]).newLine<y)lo=mid+1;else hi=mid;}
                if(lo>0)previous[i]=tail[lo-1];tail[lo]=i;if(lo==n)n++;
            }
            var result=new ArrayList<Anchor>();for(int i=tail[n-1];i>=0;i=previous[i])result.add(pairs.get(i));Collections.reverse(result);return result;
        }
    }
}
