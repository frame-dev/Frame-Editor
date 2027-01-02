package ch.framedev.ui;

import org.fife.ui.rsyntaxtextarea.*;
import javax.swing.text.Segment;
import java.util.*;

/** Conservative lexical check for automated import-only edits. */
final class JavaImportEdits {
    private JavaImportEdits(){}
    static boolean onlyImports(String before,String after){
        try{return withoutImports(before).equals(withoutImports(after));}catch(RuntimeException invalid){return false;}
    }
    private static List<String> withoutImports(String source){
        var maker=TokenMakerFactory.getDefaultInstance().getTokenMaker(SyntaxConstants.SYNTAX_STYLE_JAVA);
        List<String> tokens=new ArrayList<>();
        int state=TokenTypes.NULL;boolean inImport=false,seenBody=false;
        for(String line:source.split("\n",-1)){
            char[] chars=line.toCharArray();var segment=new Segment(chars,0,chars.length);
            for(Token token=maker.getTokenList(segment,state,0);token!=null&&token.isPaintable();token=token.getNextToken()){
                if(token.isWhitespace())continue;
                String text=token.getLexeme();
                boolean keyword=token.getType()==TokenTypes.RESERVED_WORD||token.getType()==TokenTypes.RESERVED_WORD_2;
                if(!inImport&&!seenBody&&keyword&&"import".equals(text)){inImport=true;continue;}
                if(inImport){
                    if(";".equals(text)){inImport=false;continue;}
                    if(token.isComment()||"{".equals(text)||"}".equals(text))throw new IllegalArgumentException("Unexpected import token");
                    continue;
                }
                if("{".equals(text)&&token.getType()==TokenTypes.SEPARATOR)seenBody=true;
                tokens.add(token.getType()+":"+text);
            }
            state=maker.getLastTokenTypeOnLine(segment,state);
        }
        if(inImport)throw new IllegalArgumentException("Incomplete import");
        return tokens;
    }
}
