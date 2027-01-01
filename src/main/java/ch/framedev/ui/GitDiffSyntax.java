package ch.framedev.ui;

import ch.framedev.syntax.Formats;
import org.fife.ui.rsyntaxtextarea.*;
import javax.swing.text.Segment;
import java.util.*;
import java.util.regex.Pattern;
import static org.fife.ui.rsyntaxtextarea.TokenTypes.*;

/** Display-only lexical projection. The original Git patch remains the only mutation source. */
final class GitDiffSyntax {
    enum Kind { META, CONTEXT, ADDED, REMOVED }
    record Span(int start,int end,String color){}
    record Line(String text,Kind kind,List<Span> before,List<Span> after){
        Line{before=List.copyOf(before);after=List.copyOf(after);}
        List<Span> unified(){return kind==Kind.REMOVED?before:after;}
    }
    record View(List<Line> lines,boolean truncated){View{lines=List.copyOf(lines);}}
    private static final int CHAR_LIMIT=300_000,LINE_LIMIT=20_000,SPAN_LIMIT=40_000;
    private static final Pattern HUNK=Pattern.compile("^@@ -(\\d+)(?:,(\\d+))? \\+(\\d+)(?:,(\\d+))? @@.*$");
    private static final class Lexer {
        private String style;
        private TokenMaker maker;
        private int state=NULL;
        void reset(String path){
            state=NULL;maker=null;style=null;
            if(path==null||path.equals("/dev/null"))return;
            try{String filename=path.replace('\\','/');filename=filename.substring(filename.lastIndexOf('/')+1);
                style=Formats.style(Formats.extension(filename.replaceFirst("\"$","")));
                if(style!=null)maker=TokenMakerFactory.getDefaultInstance().getTokenMaker(style);
            }catch(RuntimeException|LinkageError ignored){maker=null;}
        }
        void hunk(){state=NULL;}
        List<Span> tokenize(String line,int[] remaining){
            if(maker==null||line.length()>4096||remaining[0]<=0){state=NULL;return List.of();}
            String value=line.substring(1);char[] chars=value.toCharArray();var segment=new Segment(chars,0,chars.length);
            var output=new ArrayList<Span>();
            try{
                for(Token token=maker.getTokenList(segment,state,0);token!=null&&token.isPaintable();token=token.getNextToken()){
                    int start=token.getOffset()+1,end=start+token.length();if(start<1||end>line.length()||end<=start)continue;
                    String key=color(token.getType());if(!key.equals("foreground")){output.add(new Span(start,end,key));if(--remaining[0]<=0)break;}
                }
                state=maker.getLastTokenTypeOnLine(segment,state);
            }catch(RuntimeException|LinkageError ignored){state=NULL;return List.of();}
            return List.copyOf(output);
        }
    }
    static View parse(String patch,String selectedPath){
        boolean truncated=patch.length()>CHAR_LIMIT;
        String display=truncated?patch.substring(0,CHAR_LIMIT):patch;
        // Do not split a surrogate in a display-only truncation.
        if(truncated&&!display.isEmpty()&&Character.isHighSurrogate(display.charAt(display.length()-1)))display=display.substring(0,display.length()-1);
        var output=new ArrayList<Line>();var old=new Lexer();var next=new Lexer();old.reset(selectedPath);next.reset(selectedPath);
        int oldRemaining=0,newRemaining=0;int[] budget={SPAN_LIMIT};
        for(String text:display.split("\n",-1)){
            if(Thread.currentThread().isInterrupted())return new View(List.of(),true);
            if(output.size()>=LINE_LIMIT){truncated=true;break;}
            var header=HUNK.matcher(text);
            if(header.matches()){
                try{oldRemaining=header.group(2)==null?1:Integer.parseInt(header.group(2));newRemaining=header.group(4)==null?1:Integer.parseInt(header.group(4));}
                catch(NumberFormatException invalid){oldRemaining=newRemaining=0;}
                old.hunk();next.hunk();output.add(new Line(text,Kind.META,List.of(),List.of()));continue;
            }
            if(text.startsWith("diff --git ")){oldRemaining=newRemaining=0;old.reset(selectedPath);next.reset(selectedPath);}
            if(oldRemaining>0||newRemaining>0){
                if(text.startsWith("-")&&oldRemaining>0){oldRemaining--;output.add(new Line(text,Kind.REMOVED,old.tokenize(text,budget),List.of()));continue;}
                if(text.startsWith("+")&&newRemaining>0){newRemaining--;output.add(new Line(text,Kind.ADDED,List.of(),next.tokenize(text,budget)));continue;}
                if(text.startsWith(" ")&&oldRemaining>0&&newRemaining>0){oldRemaining--;newRemaining--;output.add(new Line(text,Kind.CONTEXT,old.tokenize(text,budget),next.tokenize(text,budget)));continue;}
            }
            if(text.startsWith("--- "))old.reset(text.substring(4));
            if(text.startsWith("+++ "))next.reset(text.substring(4));
            output.add(new Line(text,Kind.META,List.of(),List.of()));
        }
        if(truncated)output.add(new Line("[Display truncated]",Kind.META,List.of(),List.of()));
        return new View(output,truncated);
    }
    private static String color(int token){return switch(token){
        case COMMENT_EOL,COMMENT_MULTILINE,COMMENT_DOCUMENTATION,COMMENT_MARKUP,MARKUP_COMMENT -> "comment";
        case RESERVED_WORD,RESERVED_WORD_2 -> "keyword";
        case DATA_TYPE -> "type";
        case LITERAL_BOOLEAN,MARKUP_ENTITY_REFERENCE -> "constant";
        case ANNOTATION,PREPROCESSOR,COMMENT_KEYWORD,MARKUP_DTD,MARKUP_PROCESSING_INSTRUCTION -> "annotation";
        case LITERAL_STRING_DOUBLE_QUOTE,LITERAL_CHAR,LITERAL_BACKQUOTE,MARKUP_TAG_ATTRIBUTE_VALUE,MARKUP_CDATA,REGEX -> "string";
        case FUNCTION -> "function";
        case MARKUP_TAG_ATTRIBUTE,VARIABLE -> "property";
        case LITERAL_NUMBER_DECIMAL_INT,LITERAL_NUMBER_FLOAT,LITERAL_NUMBER_HEXADECIMAL -> "number";
        case OPERATOR -> "operator";
        case SEPARATOR,MARKUP_TAG_DELIMITER,MARKUP_CDATA_DELIMITER -> "punctuation";
        case MARKUP_TAG_NAME -> "tag";
        case ERROR_IDENTIFIER,ERROR_STRING_DOUBLE,ERROR_CHAR,ERROR_NUMBER_FORMAT -> "error";
        default -> "foreground";
    };}
}
