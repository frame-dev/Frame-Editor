package ch.framedev.ui;

import static ch.framedev.config.InterfaceScale.px;

import ch.framedev.extensions.NotificationContent;
import org.commonmark.parser.Parser;
import org.commonmark.renderer.html.HtmlRenderer;
import org.jsoup.Jsoup;
import org.jsoup.nodes.*;
import javax.swing.*;
import javax.swing.text.*;
import java.awt.Color;
import java.awt.Font;
import java.util.*;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Shared native text-only rich renderer. HTML/Markdown are parsed as data and
 * translated into StyledDocument attributes. There is no HTML Swing view,
 * browser, URI handler, image renderer, CSS engine or remote-resource loader.
 */
public final class RichContentView {
    private static final int LIMIT=16_000, DOCUMENT_LIMIT=256_000;
    private static final String OUTPUT_LIMIT="frame.richContentLimit";
    private static final Parser MARKDOWN=Parser.builder().build();
    private static final HtmlRenderer HTML=HtmlRenderer.builder().escapeHtml(true).sanitizeUrls(true).build();
    private static final Set<String> OMIT=Set.of("script","style","iframe","object","embed","svg","math","audio","video","picture","canvas","head","link","meta","form","input","button","select","textarea");
    private static final Set<String> BLOCK=Set.of("p","div","section","article","header","footer","blockquote","pre","ul","ol","li","h1","h2","h3","h4","h5","h6","tr","table","dl","dt","dd");
    private static final Pattern RULE=Pattern.compile("([a-zA-Z][a-zA-Z0-9-]*|\\.[a-zA-Z_][a-zA-Z0-9_-]*)\\s*\\{([^{}]{0,512})}");
    private static final Map<String,Color> COLORS=Map.ofEntries(Map.entry("red",new Color(180,40,40)),Map.entry("green",new Color(30,130,55)),
            Map.entry("blue",new Color(40,100,190)),Map.entry("orange",new Color(190,100,20)),Map.entry("gray",Color.GRAY),
            Map.entry("grey",Color.GRAY),Map.entry("black",Color.BLACK),Map.entry("white",Color.WHITE),Map.entry("purple",new Color(130,75,170)));
    private record Rule(String selector,String declarations) {}
    private RichContentView(){}

    /** EDT: create a theme-native, read-only view. Content cannot perform actions. */
    public static JTextPane render(NotificationContent content){
        return render(content,LIMIT);
    }
    /** Scrollable document rendering for longer trusted-local or downloaded release notes. Same safe renderer. */
    public static JTextPane renderDocument(NotificationContent content) {
        return render(content,DOCUMENT_LIMIT);
    }
    private static JTextPane render(NotificationContent content,int limit){
        var pane=new JTextPane(){
            @Override public boolean getScrollableTracksViewportWidth(){return limit==DOCUMENT_LIMIT||super.getScrollableTracksViewportWidth();}
        };
        RichCodeBlock.install(pane);pane.setEditable(false);pane.setName("richContent");
        pane.putClientProperty(OUTPUT_LIMIT,limit*2);
        pane.setOpaque(false);pane.setBorder(BorderFactory.createEmptyBorder(px(2), px(2), px(2), px(2)));
        String source=content.source();if(source.length()>limit)source=source.substring(0,limit)+(limit==LIMIT?"…":"\n\n[Remaining content omitted: document size limit]");
        var style=new SimpleAttributeSet();StyleConstants.setFontFamily(style,pane.getFont().getFamily());
        StyleConstants.setFontSize(style,pane.getFont().getSize());StyleConstants.setForeground(style,pane.getForeground());
        try{
            if(content.format()==NotificationContent.Format.PLAIN){add(pane,source,style);return pane;}
            String markup=content.format()==NotificationContent.Format.MARKDOWN?HTML.render(MARKDOWN.parse(source)):source;
            var dom=Jsoup.parseBodyFragment(markup);
            var rules=new ArrayList<Rule>();
            for(var stylesheet:dom.select("style")){
                String css=stylesheet.data();
                if(css.length()>4096)continue;
                var matcher=RULE.matcher(css);
                while(rules.size()<32&&matcher.find())rules.add(new Rule(matcher.group(1),matcher.group(2)));
            }
            for(var node:dom.body().childNodes())node(pane,node,style,rules,0,false);
        }catch(BadLocationException|RuntimeException ex){
            pane.setText("");
            // Fail closed to literal source, still non-executable and selectable.
            pane.setText(source);
        }
        pane.setCaretPosition(0);return pane;
    }

    private static void node(JTextPane pane,Node node,AttributeSet inherited,List<Rule> rules,int depth,boolean preserve)throws BadLocationException{
        if(depth>80||pane.getDocument().getLength()>outputLimit(pane))return;
        if(node instanceof TextNode text){
            String value=preserve?text.getWholeText():text.text();
            if(!preserve&&value.isBlank()){
                if(pane.getDocument().getLength()==0)return;
                String last=pane.getDocument().getText(pane.getDocument().getLength()-1,1);
                if(Character.isWhitespace(last.charAt(0)))return;
            }
            add(pane,value,inherited);return;
        }
        if(!(node instanceof org.jsoup.nodes.Element element))return;
        String tag=element.normalName();
        if(OMIT.contains(tag))return;
        if(tag.equals("img")){String alt=element.attr("alt");add(pane,alt.isBlank()?"[Image omitted]":"[Image omitted: "+alt+"]",inherited);return;}
        if(tag.equals("br")){add(pane,"\n",inherited);return;}
        boolean block=BLOCK.contains(tag);
        if(block)line(pane,inherited);
        var style=new SimpleAttributeSet(inherited);
        switch(tag){
            case "b","strong","th" -> StyleConstants.setBold(style,true);
            case "em","i","blockquote" -> StyleConstants.setItalic(style,true);
            case "u","a" -> StyleConstants.setUnderline(style,true);
            case "s","del","strike" -> StyleConstants.setStrikeThrough(style,true);
            case "code","pre","kbd","samp" -> StyleConstants.setFontFamily(style,Font.MONOSPACED);
            case "h1","h2","h3","h4","h5","h6" -> {StyleConstants.setBold(style,true);StyleConstants.setFontSize(style,Math.min(24,StyleConstants.getFontSize(style)+3));}
            default -> {}
        }
        for(Rule rule:rules)if(rule.selector.startsWith(".")?element.hasClass(rule.selector.substring(1)):tag.equals(rule.selector.toLowerCase(Locale.ROOT)))
            css(style,rule.declarations);
        css(style,element.attr("style"));
        if(tag.equals("pre")){
            var inner=element.selectFirst("code");
            String language="";
            if(inner!=null)for(String cls:inner.classNames())if(cls.startsWith("language-")){language=cls.substring(9);break;}
            RichCodeBlock.append(pane,element.wholeText(),language,style);return;
        }
        if(tag.equals("li")){
            if(element.parent()!=null&&element.parent().normalName().equals("ol"))add(pane,(element.elementSiblingIndex()+1)+". ",style);
            else add(pane,"• ",style);
        }
        if(tag.equals("hr")){add(pane,"────────────────",style);line(pane,style);return;}
        for(Node child:element.childNodes())node(pane,child,style,rules,depth+1,preserve||tag.equals("pre"));
        if(tag.equals("td")||tag.equals("th"))add(pane,"   ",style);
        if(block)line(pane,style);
    }
    private static int outputLimit(JTextPane pane){return (Integer)pane.getClientProperty(OUTPUT_LIMIT);}
    private static void add(JTextPane pane,String s,AttributeSet attrs)throws BadLocationException{
        int available=outputLimit(pane)-pane.getDocument().getLength();
        if(available>0)pane.getStyledDocument().insertString(pane.getDocument().getLength(),s.substring(0,Math.min(s.length(),available)),attrs);
    }
    private static void line(JTextPane pane,AttributeSet attrs)throws BadLocationException{
        int end=pane.getDocument().getLength();
        if(end>0&&!pane.getDocument().getText(end-1,1).equals("\n"))add(pane,"\n",attrs);
    }
    /** Strictly parse individual values, never pass CSS text to another renderer. */
    private static void css(SimpleAttributeSet attrs,String declarations){
        if(declarations.length()>1024)return;
        for(String part:declarations.split(";")){
            int sep=part.indexOf(':');if(sep<0)continue;
            String key=part.substring(0,sep).strip().toLowerCase(Locale.ROOT),value=part.substring(sep+1).strip().toLowerCase(Locale.ROOT);
            switch(key){
                case "color" -> {Color color=color(value);if(color!=null)StyleConstants.setForeground(attrs,color);}
                case "background-color" -> {Color color=color(value);if(color!=null)StyleConstants.setBackground(attrs,color);}
                case "font-weight" -> {if(Set.of("bold","600","700","800","900").contains(value))StyleConstants.setBold(attrs,true);else if(value.equals("normal")||value.equals("400"))StyleConstants.setBold(attrs,false);}
                case "font-style" -> {if(value.equals("italic"))StyleConstants.setItalic(attrs,true);else if(value.equals("normal"))StyleConstants.setItalic(attrs,false);}
                case "text-decoration" -> {if(value.equals("underline"))StyleConstants.setUnderline(attrs,true);else if(value.equals("line-through"))StyleConstants.setStrikeThrough(attrs,true);}
                case "font-family" -> {if(value.equals("monospace"))StyleConstants.setFontFamily(attrs,Font.MONOSPACED);else if(value.equals("sans-serif"))StyleConstants.setFontFamily(attrs,Font.SANS_SERIF);else if(value.equals("serif"))StyleConstants.setFontFamily(attrs,Font.SERIF);}
                case "font-size" -> {if(value.matches("[0-9]{1,2}px"))StyleConstants.setFontSize(attrs,Math.clamp(Integer.parseInt(value.substring(0,value.length()-2)),10,24));}
                default -> {}
            }
        }
    }
    private static Color color(String value){
        if(value.matches("#[0-9a-f]{6}"))return new Color(Integer.parseInt(value.substring(1),16));
        if(value.matches("#[0-9a-f]{3}"))return new Color(Integer.parseInt(""+value.charAt(1)+value.charAt(1)+value.charAt(2)+value.charAt(2)+value.charAt(3)+value.charAt(3),16));
        return COLORS.get(value);
    }
}