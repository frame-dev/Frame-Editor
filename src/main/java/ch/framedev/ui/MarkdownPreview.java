package ch.framedev.ui;

import ch.framedev.config.InterfaceScale;
import ch.framedev.syntax.Formats;
import ch.framedev.theme.Theme;
import ch.framedev.theme.ThemePalette;
import org.commonmark.Extension;
import org.commonmark.ext.autolink.AutolinkExtension;
import org.commonmark.ext.footnotes.FootnotesExtension;
import org.commonmark.ext.gfm.strikethrough.StrikethroughExtension;
import org.commonmark.ext.gfm.tables.TablesExtension;
import org.commonmark.ext.task.list.items.TaskListItemsExtension;
import org.commonmark.parser.Parser;
import org.commonmark.renderer.html.HtmlRenderer;
import org.fife.ui.rsyntaxtextarea.*;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Element;
import org.jsoup.safety.Cleaner;
import org.jsoup.safety.Safelist;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import javax.swing.*;
import javax.swing.event.HyperlinkEvent;
import javax.swing.text.*;
import javax.swing.text.html.*;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.*;
import java.net.URI;
import java.nio.file.*;
import java.util.*;
import java.util.List;
import static org.fife.ui.rsyntaxtextarea.TokenTypes.*;

/** Sanitized, local, theme-aware preview. No browser, JavaScript, external resource loading or user CSS. */
final class MarkdownPreview {
    private static final List<Extension> DIALECT=List.of(TablesExtension.create(),StrikethroughExtension.create(),
        TaskListItemsExtension.create(),AutolinkExtension.create(),FootnotesExtension.create());
    private static final Parser MARKDOWN=Parser.builder().extensions(DIALECT).build();
    private static final HtmlRenderer HTML=HtmlRenderer.builder().extensions(DIALECT).escapeHtml(true).sanitizeUrls(true).build();
    private static final String IMAGE_CACHE="frame.preview.local-images";
    private static final int MAX_IMAGE_COUNT=16,MAX_IMAGE_BYTES=8*1024*1024,MAX_CODE=70_000,MAX_HIGHLIGHT=100_000;
    record Rendered(String html,Map<String,BufferedImage> images) {Rendered{images=Map.copyOf(images);}}
    private MarkdownPreview(){}
    static Rendered render(String source,boolean markdown,Path document,Path project){
        var raw=Jsoup.parseBodyFragment(markdown?HTML.render(MARKDOWN.parse(source)):source);
        raw.outputSettings().prettyPrint(false);
        // CommonMark task markers are represented by disabled HTML checkboxes.
        // Replace with an inert glyph before the sanitizer removes all form elements.
        if(markdown)for(Element input:raw.select("li input[type=checkbox]")){
            var marker=new Element("span").addClass("task-marker").text(input.hasAttr("checked")?"☑ ":"☐ ");
            input.replaceWith(marker);
        }
        raw.select("del").tagName("strike");
        for(Element section:raw.select("section.footnotes, section[data-footnotes]")){
            section.tagName("div");section.prependElement("h2").text("Footnotes");
        }
        var images=new LinkedHashMap<String,BufferedImage>();long[] pixels={0};
        for(Element image:raw.select("img")){
            String alt=image.attr("alt");BufferedImage decoded=null;
            if(images.size()<MAX_IMAGE_COUNT)decoded=loadLocalImage(image.attr("src"),document,project,pixels);
            if(decoded!=null){
                String id="frame-local-"+images.size();images.put(id,decoded);
                image.clearAttributes().attr("src",id).attr("alt",alt);
            }else{
                image.replaceWith(new Element("em").text(alt.isBlank()?"[Image unavailable · local assets only]":"[Image: "+alt+" · not loaded]"));
            }
        }
        // All HTML/CSS supplied by a document is untrusted. Preserve only inert structural markup.
        var allow=Safelist.none().addTags("p","div","h1","h2","h3","h4","h5","h6","br","hr","strong","b","em","i","strike","s","u",
                "pre","code","blockquote","ul","ol","li","dl","dt","dd","table","thead","tbody","tfoot","tr","th","td","sup","sub","span","a","img")
                .addAttributes("code","class").addAttributes("ol","start").addAttributes("li","value","id")
                .addAttributes("h1","id").addAttributes("h2","id").addAttributes("h3","id")
                .addAttributes("a","href","title").addProtocols("a","href","http","https","mailto").preserveRelativeLinks(true)
                .addAttributes("img","src","alt").addAttributes("span","class").addAttributes("th","align").addAttributes("td","align");
        var clean=new Cleaner(allow).clean(raw);
        clean.outputSettings().prettyPrint(false);
        // No arbitrary document-controlled CSS classes, except known task marker and code-language.
        for(Element span:clean.select("span[class]"))if(!span.classNames().equals(Set.of("task-marker")))span.removeAttr("class");
        // Swing HTML supports table rows/cells, not the modern section wrappers.
        for(Element wrapper:clean.select("thead,tbody,tfoot"))wrapper.unwrap();
        for(Element cell:clean.select("th[align],td[align]"))if(!Set.of("left","center","right").contains(cell.attr("align").toLowerCase(Locale.ROOT)))cell.removeAttr("align");
        for(Element table:clean.select("table"))table.attr("border","1").attr("cellspacing","0").attr("cellpadding","6");
        // Render link destinations inertly inside the preview. External link activation is
        // only handled by the host's explicit confirmation; relative/fragment links remain text.
        for(Element link:clean.select("a")){
            String href=link.attr("href");
            if(!safeWeb(href))link.removeAttr("href");
            link.removeAttr("title");
            if(safeWeb(href))link.attr("title",href);
        }
        int highlightBudget=MAX_HIGHLIGHT;
        for(Element code:clean.select("pre > code")){
            String language=code.classNames().stream().filter(s->s.startsWith("language-"))
                    .map(s->s.substring(9)).filter(s->s.matches("[A-Za-z0-9_+.-]{1,24}")).findFirst().orElse("");
            String literal=code.wholeText();Element pre=code.parent();
            pre.empty().addClass("fenced");
            if(!language.isEmpty())pre.before(new Element("div").addClass("code-label").text(language));
            if(literal.length()<=MAX_CODE&&literal.length()<=highlightBudget){
                highlightBudget-=literal.length();highlight(pre,literal,language);
            }else pre.appendText(literal);
        }
        // Raw HTML <pre> still gets code block styling. All remaining code is inline and
        // class attributes no longer carry user-controlled styling.
        for(Element code:clean.select("code[class]"))code.removeAttr("class");
        String result=clean.body().html();
        if(result.length()>2_000_000)return new Rendered("<p>Preview paused: rendered document is too large.</p>",Map.of());
        return new Rendered(result,images);
    }
    private static boolean safeWeb(String value){
        try{URI uri=URI.create(value);return Set.of("https","http").contains(Objects.requireNonNullElse(uri.getScheme(),"").toLowerCase(Locale.ROOT))&&uri.getHost()!=null&&uri.getUserInfo()==null;}
        catch(RuntimeException invalid){return false;}
    }
    private static void highlight(Element container,String literal,String language){
        String selector=switch(language.toLowerCase(Locale.ROOT)){case "c++"->"cpp";case "c#","csharp"->"cs";case "shell","shellscript"->"sh";default->language;};
        String style=selector.isBlank()?null:Formats.style(selector);
        if(style==null){container.appendText(literal);return;}
        try{
            TokenMaker maker=TokenMakerFactory.getDefaultInstance().getTokenMaker(style);
            int state=NULL,tokens=0;String[] lines=literal.split("\\n",-1);
            var spans=new ArrayList<Map.Entry<String,String>>();
            for(int n=0;n<lines.length;n++){
                String line=lines[n];var segment=new Segment(line.toCharArray(),0,line.length());int offset=0;
                for(Token token=maker.getTokenList(segment,state,0);token!=null&&token.isPaintable();token=token.getNextToken()){
                    int start=token.getOffset(),end=start+token.length();
                    if(start<offset||end>line.length())throw new IllegalStateException("Unexpected token range");
                    if(start>offset)spans.add(Map.entry("foreground",line.substring(offset,start)));
                    spans.add(Map.entry(color(token.getType()),line.substring(start,end)));offset=end;
                    if(++tokens>30_000){container.appendText(literal);return;}
                }
                if(offset<line.length())spans.add(Map.entry("foreground",line.substring(offset)));
                if(n+1<lines.length)spans.add(Map.entry("foreground","\n"));
                state=maker.getLastTokenTypeOnLine(segment,state);
            }
            for(var span:spans)if(span.getKey().equals("foreground"))container.appendText(span.getValue());
            else container.appendElement("span").addClass("tok-"+span.getKey()).text(span.getValue());
        }catch(RuntimeException|LinkageError invalid){container.empty().appendText(literal);}
    }
    private static String color(int token){return switch(token){
        case COMMENT_EOL,COMMENT_MULTILINE,COMMENT_DOCUMENTATION,COMMENT_MARKUP,MARKUP_COMMENT -> "comment";
        case RESERVED_WORD,RESERVED_WORD_2 -> "keyword";case DATA_TYPE -> "type";
        case LITERAL_BOOLEAN,MARKUP_ENTITY_REFERENCE -> "constant";case ANNOTATION,PREPROCESSOR,COMMENT_KEYWORD,MARKUP_DTD,MARKUP_PROCESSING_INSTRUCTION -> "annotation";
        case LITERAL_STRING_DOUBLE_QUOTE,LITERAL_CHAR,LITERAL_BACKQUOTE,MARKUP_TAG_ATTRIBUTE_VALUE,MARKUP_CDATA,REGEX -> "string";
        case FUNCTION -> "function";case MARKUP_TAG_ATTRIBUTE,VARIABLE -> "property";case LITERAL_NUMBER_DECIMAL_INT,LITERAL_NUMBER_FLOAT,LITERAL_NUMBER_HEXADECIMAL -> "number";
        case OPERATOR -> "operator";case SEPARATOR,MARKUP_TAG_DELIMITER,MARKUP_CDATA_DELIMITER -> "punctuation";
        case MARKUP_TAG_NAME -> "tag";case ERROR_IDENTIFIER,ERROR_STRING_DOUBLE,ERROR_CHAR,ERROR_NUMBER_FORMAT -> "error";default -> "foreground";
    };}
    private static BufferedImage loadLocalImage(String value,Path document,Path project,long[] pixels){
        if(document==null||document.getParent()==null)return null;
        try{
            URI uri=URI.create(value);if(uri.isAbsolute()||uri.getAuthority()!=null||uri.getQuery()!=null||uri.getFragment()!=null||uri.getPath()==null)return null;
            Path relative=Path.of(uri.getPath());if(relative.isAbsolute()||relative.toString().isBlank())return null;
            Path base=document.toAbsolutePath().normalize().getParent(),root=(project==null?base:project.toAbsolutePath().normalize());
            Path candidate=base.resolve(relative).normalize();if(!candidate.startsWith(root))return null;
            Path canonicalRoot=root.toRealPath();Path cursor=canonicalRoot;
            for(Path part:root.relativize(candidate)){
                if(part.toString().startsWith("."))return null;
                cursor=cursor.resolve(part);if(Files.isSymbolicLink(cursor)||!cursor.toRealPath().startsWith(canonicalRoot))return null;
            }
            String name=cursor.getFileName().toString().toLowerCase(Locale.ROOT);
            if(!name.matches(".+\\.(png|jpe?g|gif|bmp|wbmp)$")||!Files.isRegularFile(cursor,LinkOption.NOFOLLOW_LINKS)||Files.size(cursor)>MAX_IMAGE_BYTES)return null;
            byte[] bytes;try(var in=Files.newInputStream(cursor,LinkOption.NOFOLLOW_LINKS)){bytes=in.readNBytes(MAX_IMAGE_BYTES+1);}
            if(bytes.length>MAX_IMAGE_BYTES)return null;
            try(ImageInputStream input=ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))){
                if(input==null)return null;var readers=ImageIO.getImageReaders(input);if(!readers.hasNext())return null;
                ImageReader reader=readers.next();
                try{
                    reader.setInput(input,true,true);int width=reader.getWidth(0),height=reader.getHeight(0);long count=(long)width*height;
                    if(width<1||height<1||count>8_000_000||pixels[0]+count>16_000_000)return null;
                    BufferedImage image=reader.read(0);if(image==null)return null;pixels[0]+=count;
                    double scale=Math.min(1,Math.min(1000.0/width,1000.0/height));
                    if(scale==1)return image;
                    var smaller=new BufferedImage(Math.max(1,(int)Math.round(width*scale)),Math.max(1,(int)Math.round(height*scale)),BufferedImage.TYPE_INT_ARGB);
                    Graphics2D g=smaller.createGraphics();try{g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,RenderingHints.VALUE_INTERPOLATION_BILINEAR);g.drawImage(image,0,0,smaller.getWidth(),smaller.getHeight(),null);}finally{g.dispose();}
                    return smaller;
                }finally{reader.dispose();}
            }
        }catch(IOException|RuntimeException failed){return null;}
    }
    // Runtime-only Swing component; Frame persists data, not the live component graph.
    @SuppressWarnings("serial")
    static final class Pane extends JEditorPane {
        private final HTMLEditorKit safeKit=new HTMLEditorKit(){
            private final ViewFactory delegate=super.getViewFactory();
            @Override public ViewFactory getViewFactory(){return element->element.getAttributes().getAttribute(StyleConstants.NameAttribute)==javax.swing.text.html.HTML.Tag.IMG?new LocalImageView(element):delegate.create(element);}
        };
        private Rendered last=new Rendered("",Map.of());private String css="";
        Pane(){
            setEditorKit(safeKit);setEditable(false);setName("editorLivePreview");putClientProperty(HONOR_DISPLAY_PROPERTIES,true);
            getAccessibleContext().setAccessibleName("Live document preview");
            addHyperlinkListener(event->{
                if(event.getEventType()!=HyperlinkEvent.EventType.ACTIVATED||!safeWeb(event.getDescription()))return;
                String url=event.getDescription();
                // Deliberate activation and explicit confirmation; the preview itself never visits a URL.
                if(JOptionPane.showConfirmDialog(this,"Open in your browser?\n"+url,"Open external link",JOptionPane.OK_CANCEL_OPTION,JOptionPane.QUESTION_MESSAGE)!=JOptionPane.OK_OPTION)return;
                Thread.startVirtualThread(()->{try{if(Desktop.isDesktopSupported()&&Desktop.getDesktop().isSupported(Desktop.Action.BROWSE))Desktop.getDesktop().browse(URI.create(url));}catch(Exception ignored){}});
            });
        }
        void palette(Theme theme){
            Color bg=theme.color("background"),fg=ThemePalette.readable(theme.color("foreground"),bg),block=ThemePalette.mix(bg,fg,.09),line=ThemePalette.mix(bg,fg,.25),accent=ThemePalette.readable(theme.color("accent"),bg);
            setBackground(bg);setForeground(fg);setFont(new Font(Font.SANS_SERIF,Font.PLAIN,InterfaceScale.px(15)));
            StringBuilder style=new StringBuilder("body { background-color:"+hex(bg)+"; color:"+hex(fg)+"; font-family:sans-serif; font-size:"+InterfaceScale.px(15)+"pt; margin:14px; }");
            style.append("p { margin-top:7px; margin-bottom:12px; } h1 { font-size:190%; margin-top:14px; margin-bottom:10px; } h2 { font-size:155%; margin-top:18px; margin-bottom:8px; } h3 { font-size:130%; margin-top:14px; margin-bottom:7px; } h4,h5,h6 { font-size:112%; margin-top:10px; margin-bottom:6px; } ");
            style.append("ul,ol { margin-top:6px; margin-bottom:10px; margin-left:22px; } li { margin-bottom:3px; } blockquote { margin-left:12px; padding-left:10px; border-left:3px solid "+hex(accent)+"; color:"+hex(ThemePalette.readable(theme.color("comment"),bg))+"; } ");
            style.append("a { color:"+hex(accent)+"; text-decoration:underline; } code { font-family:monospace; background-color:"+hex(block)+"; font-size:95%; } pre { background-color:"+hex(block)+"; font-family:monospace; font-size:"+InterfaceScale.px(15)+"pt; padding:9px; margin-top:5px; margin-bottom:12px; border:1px solid "+hex(line)+"; } ");
            style.append("div.code-label { color:"+hex(accent)+"; font-weight:bold; font-size:90%; margin-top:9px; } table { border:1px solid "+hex(line)+"; margin-top:8px; margin-bottom:12px; } th { background-color:"+hex(block)+"; font-weight:bold; padding:6px; border:1px solid "+hex(line)+"; } td { padding:6px; border:1px solid "+hex(line)+"; } hr { color:"+hex(line)+"; } span.task-marker { color:"+hex(accent)+"; font-weight:bold; } ");
            for(String key:List.of("comment","keyword","type","constant","annotation","string","function","property","number","operator","punctuation","tag","error")){
                style.append("span.tok-").append(key).append(" { color:").append(hex(ThemePalette.readable(theme.color(key),block))).append("; } ");
            }
            css=style.toString();display(last);
        }
        void display(Rendered rendered){
            last=rendered;int pos=getCaretPosition();
            try{
                HTMLDocument document=(HTMLDocument)safeKit.createDefaultDocument();
                document.putProperty(IMAGE_CACHE,rendered.images);document.getStyleSheet().addRule(css);
                safeKit.read(new StringReader("<html><body>"+rendered.html+"</body></html>"),document,0);
                setDocument(document);setCaretPosition(Math.min(pos,document.getLength()));
            }catch(IOException|BadLocationException failure){setText("<html><body>Could not display live preview.</body></html>");}
        }
        private static String hex(Color c){return "#%02x%02x%02x".formatted(c.getRed(),c.getGreen(),c.getBlue());}
    }
    private static final class LocalImageView extends View{
        private final BufferedImage image;
        LocalImageView(javax.swing.text.Element element){
            super(element);Object property=element.getDocument().getProperty(IMAGE_CACHE);
            String id=Objects.toString(element.getAttributes().getAttribute(javax.swing.text.html.HTML.Attribute.SRC),"");
            image=property instanceof Map<?,?> map&&map.get(id) instanceof BufferedImage found?found:null;
        }
        @Override public float getPreferredSpan(int axis){if(image==null)return axis==X_AXIS?120:20;return axis==X_AXIS?image.getWidth():image.getHeight();}
        @Override public void paint(Graphics g,Shape allocation){Rectangle r=allocation.getBounds();if(image!=null)g.drawImage(image,r.x,r.y,null);}
        @Override public Shape modelToView(int pos,Shape allocation,Position.Bias bias){return allocation;}
        @Override public int viewToModel(float x,float y,Shape allocation,Position.Bias[] bias){bias[0]=Position.Bias.Forward;return getStartOffset();}
    }
}
