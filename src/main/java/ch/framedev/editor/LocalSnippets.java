package ch.framedev.editor;

import ch.framedev.config.Completions.SnippetOptions;
import ch.framedev.config.Completions.SnippetFormat;
import java.util.*;
import java.util.regex.Pattern;

/** Expands user-authored snippets without changing legacy scalar definitions. */
final class LocalSnippets {
    private static final Pattern PLACEHOLDER=Pattern.compile("\\$(?:\\{(\\d{1,4})(?::([^}]*))?\\}|(\\d{1,4})(?!\\d))");
    private LocalSnippets(){}
    static LspEdits.Snippet prepare(String body,SnippetOptions options,String base,int width,boolean spaces,boolean openingAngle){
        body=body.replace("\r\n","\n").replace('\r','\n');
        if(openingAngle&&body.startsWith("<"))body=body.substring(1);
        String[] lines=body.split("\n",-1);var normalized=new StringBuilder(lines[0]);
        for(int i=1;i<lines.length;i++){
            normalized.append('\n').append(base);
            String line=lines[i];
            if(options.relativeIndent()){
                int cursor=0,columns=0;
                while(cursor<line.length()){
                    char c=line.charAt(cursor);
                    if(c==' ')columns++;else if(c=='\t')columns+=4;else break;
                    cursor++;
                }
                int units=columns/4,remainder=columns%4;
                normalized.append(spaces?" ".repeat(width*units):"\t".repeat(units)).append(" ".repeat(remainder));
                line=line.substring(cursor);
            }
            normalized.append(line);
        }
        if(options.format()==SnippetFormat.LITERAL)return new LspEdits.Snippet(normalized.toString(),List.of());
        var text=new StringBuilder();var stops=new ArrayList<LspEdits.Stop>();boolean legacyMarker=false;
        for(int i=0;i<normalized.length();){
            char c=normalized.charAt(i);
            if(c=='\\'&&i+1<normalized.length()){
                char next=normalized.charAt(i+1);
                if(next=='|' || (options.format()==SnippetFormat.PLACEHOLDERS&&(next=='$'||next=='\\'))){
                    text.append(next);i+=2;continue;
                }
            }
            if(options.format()==SnippetFormat.LEGACY && c=='|' && !legacyMarker){
                stops.add(new LspEdits.Stop(0,text.length(),text.length()));legacyMarker=true;i++;continue;
            }
            if(options.format()==SnippetFormat.PLACEHOLDERS&&c=='$'){
                var match=PLACEHOLDER.matcher(normalized).region(i,normalized.length());
                if(match.lookingAt()){
                    int n=Integer.parseInt(match.group(1)==null?match.group(3):match.group(1));
                    int start=text.length();
                    if(match.group(2)!=null)text.append(match.group(2));
                    stops.add(new LspEdits.Stop(n,start,text.length()));i=match.end();continue;
                }
            }
            text.append(c);i++;
        }
        stops.sort(Comparator.comparingInt(stop->stop.number()==0?Integer.MAX_VALUE:stop.number()));
        return new LspEdits.Snippet(text.toString(),List.copyOf(stops));
    }
}
