package ch.framedev.ui;

import ch.framedev.config.Yaml;
import ch.framedev.theme.Theme;
import ch.framedev.theme.ThemePalette;
import org.jsoup.Jsoup;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import javax.imageio.ImageIO;
import javax.swing.*;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.nio.file.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

class MarkdownPreviewTest {
    @TempDir static Path home;
    private static final String SAMPLE="""
            # Frame Markdown fixture

            A readable paragraph with **bold**, *italic*, ~~struck text~~,
            `inlineCode()`, [a link](https://example.invalid/docs), and https://example.invalid/bare.

            > A block quote with an emphasized **detail**.

            - [x] Finished task
            - [ ] Pending task
              - Nested bullet

            1. Ordered step
            2. Next step

            | Name | Value | Notes |
            | :--- | ---: | :--- |
            | Alpha | 42 | A useful table |
            | Beta | 7 | Another row |

            ```java
            public class Fixture {
                String title = "hello";
                int number = 42;
            }
            ```

            A reference[^one].

            [^one]: This is a footnote.
            """;
    @BeforeAll static void setup() throws Exception{
        // Surefire provides isolated startup user.home; additionally install synthetic fixture config.
        String original=System.getProperty("user.home");
        try{System.setProperty("user.home",home.toString());Yaml.install();}
        finally{System.setProperty("user.home",original);}
        assertFalse(Yaml.HOME.toString().equals(Path.of(original,".framedev","editor").toString())&&!original.contains("test-homes"));
        Path settings=Yaml.HOME.resolve("settings.yml");Files.writeString(settings,Files.readString(settings).replace("autoUpdateLanguageServers: true","autoUpdateLanguageServers: false"));
    }
    @Test void gfmCommonMarkAndInertSanitizedLinks(){
        String html=Views.markup(SAMPLE,true);var tree=Jsoup.parseBodyFragment(html);
        assertEquals(1,tree.select("table").size(),html);assertEquals(3,tree.select("th").size(),html);assertEquals(6,tree.select("td").size(),html);assertEquals(2,tree.select("td[align=right]").size(),html);
        assertTrue(tree.select("pre").first().wholeText().contains("    String title = \"hello\";"),html);
        assertTrue(tree.select("pre .tok-keyword").eachText().contains("public"),html);
        assertTrue(tree.select("pre .tok-string").text().contains("hello"),html);
        assertTrue(tree.select("div.code-label").text().contains("java"));
        assertTrue(tree.select("h1").text().contains("Frame Markdown fixture"));
        assertTrue(tree.select("strong").text().contains("bold"));assertTrue(tree.select("em").text().contains("italic"));
        assertTrue(tree.select("strike").text().contains("struck text"),html);
        assertTrue(tree.text().contains("☑ Finished task"),html);assertTrue(tree.text().contains("☐ Pending task"),html);
        assertTrue(tree.select("li li").text().contains("Nested bullet"));
        assertTrue(tree.select("blockquote").text().contains("block quote"));
        assertTrue(tree.select("a[href=https://example.invalid/docs]").size()>0,html);
        assertTrue(tree.select("a[href=https://example.invalid/bare]").size()>0,html);
        assertTrue(tree.text().contains("This is a footnote."),html);assertFalse(tree.text().contains("[^one]"),html);
        var safe=Jsoup.parseBodyFragment(Views.markup("<script>alert(1)</script><style>body{background:url(https://example.invalid/a)}</style><img src='https://example.invalid/remote'><a href='javascript:alert(1)' onclick='alert(1)'>bad</a><iframe src='https://example.invalid'></iframe>",false));
        assertTrue(safe.select("script,style,iframe,img,[onclick],[href^=javascript]").isEmpty(),safe.html());
        assertFalse(safe.html().contains("https://example.invalid/remote"));
        var raw=Jsoup.parseBodyFragment(Views.markup("<script>alert(1)</script>",true));assertTrue(raw.select("script").isEmpty());
    }
    @Test void onlyBoundedRelativeLocalImagesAreDecoded(@TempDir Path root)throws Exception{
        Path project=Files.createDirectory(root.resolve("project")),doc=Files.writeString(project.resolve("readme.md"),"fixture");
        Path local=project.resolve("local.png"),outside=root.resolve("outside.png");
        var image=new BufferedImage(40,24,BufferedImage.TYPE_INT_RGB);Graphics2D g=image.createGraphics();g.setColor(Color.MAGENTA);g.fillRect(0,0,40,24);g.dispose();
        ImageIO.write(image,"png",local.toFile());ImageIO.write(image,"png",outside.toFile());
        var result=MarkdownPreview.render("![local](local.png) ![remote](https://example.invalid/remote.png) ![outside](../outside.png) ![absolute]("+outside.toUri()+")",true,doc,project);
        assertEquals(1,result.images().size(),result.html());assertEquals(40,result.images().values().iterator().next().getWidth());
        var html=Jsoup.parseBodyFragment(result.html());assertEquals(1,html.select("img").size());assertEquals("frame-local-0",html.select("img").first().attr("src"));
        assertTrue(html.text().contains("remote"));assertTrue(html.text().contains("outside"));assertFalse(result.html().contains("https://example.invalid"));
        assertTrue(MarkdownPreview.render("![remote](https://example.invalid/image.png)",true,doc,project).images().isEmpty());
    }
    @Test void contextualModeSwitchingUnsavedBufferAndOffscreenThemes(@TempDir Path project)throws Exception{
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        Path markdown=Files.writeString(project.resolve("README.md"),SAMPLE),plain=Files.writeString(project.resolve("plain.txt"),"plain"),htmlFile=Files.writeString(project.resolve("index.html"),"<h1>Safe HTML page</h1><script>alert(1)</script>"),cssFile=Files.writeString(project.resolve("style.css"),"body {color: red;}");
        Editor editor=edt(()->{var e=new Editor(new String[0]);e.folder(project);e.open(markdown);return e;});
        try{
            var preview=edt(()->find(editor.views.container,MarkdownPreview.Pane.class,"editorLivePreview"));
            // The preview pane is detached in Code mode, so obtain the existing pane as the split switches.
            assertNull(preview);
            edt(()->{
                var code=find(editor.views.container,JToggleButton.class,"editorPreviewModeCODE");
                var mode=find(editor.views.container,JToggleButton.class,"editorPreviewModePREVIEW");
                var side=find(editor.views.container,JToggleButton.class,"editorPreviewModeSIDE");
                assertTrue(code.isVisible());assertTrue(code.isSelected());assertTrue(mode.isVisible());assertTrue(side.isVisible());
                assertTrue(side.getToolTipText().contains("preview"));
                editor.config.settings.data().put("breadcrumbs",false);editor.views.settings();editor.views.refresh();
                assertTrue(mode.isVisible()&&mode.getParent().getParent().isVisible(),"Preview control is independent of breadcrumbs");
                mode.doClick(0);assertTrue(mode.isSelected());
                assertFalse(SwingUtilities.isDescendingFrom(editor.current().pane,editor.views.container),"Preview-only hides code");
                assertNotNull(find(editor.views.container,MarkdownPreview.Pane.class,"editorLivePreview"));return null;
            });
            await(()->edt(()->find(editor.views.container,MarkdownPreview.Pane.class,"editorLivePreview").getText().contains("Alpha")));
            edt(()->{editor.current().area.append("\n## Unsaved live marker\n");return null;});
            await(()->edt(()->find(editor.views.container,MarkdownPreview.Pane.class,"editorLivePreview").getText().contains("Unsaved live marker")));
            assertFalse(Files.readString(markdown).contains("Unsaved live marker"));
            edt(()->{var side=find(editor.views.container,JToggleButton.class,"editorPreviewModeSIDE");side.doClick(0);
                assertTrue(SwingUtilities.isDescendingFrom(editor.current().pane,editor.views.container));
                editor.open(plain);assertFalse(find(editor.views.container,JToggleButton.class,"editorPreviewModePREVIEW").getParent().isVisible());
                assertNull(find(editor.views.container,MarkdownPreview.Pane.class,"editorLivePreview"));
                editor.open(markdown);assertTrue(find(editor.views.container,JToggleButton.class,"editorPreviewModeSIDE").isSelected());
                assertTrue(editor.current().area.getText().contains("Unsaved live marker"));return null;});
            await(()->edt(()->find(editor.views.container,MarkdownPreview.Pane.class,"editorLivePreview").getText().contains("Unsaved live marker")));
            Path outputs=Path.of(System.getProperty("frame.test.home",project.toString())).getParent().resolve("markdown-preview-screenshots");
            Files.createDirectories(outputs);
            edt(()->{find(editor.views.container,JToggleButton.class,"editorPreviewModePREVIEW").doClick(0);return null;});
            await(()->edt(()->find(editor.views.container,MarkdownPreview.Pane.class,"editorLivePreview").getText().contains("Unsaved live marker")));
            for(String name:new String[]{"ShadesOfPurple","Light","Abyss","Aurora","Cobalt","Dark","Ember","Glacier","Midnight","Nord","Orchid","Parchment","Rosewater"}){
                edt(()->{
                    Theme theme;try(var resource=Yaml.openResource("themes/"+name+".yml")){theme=new Theme(Yaml.parse(new String(resource.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8)));}
                    editor.apply(theme);
                    var panel=editor.views.container;panel.setSize(1120,780);layoutTree(panel);
                    var pane=find(panel,MarkdownPreview.Pane.class,"editorLivePreview");
                    assertTrue(ThemePalette.contrast(pane.getForeground(),pane.getBackground())>=4.5);assertEquals(theme.color("background"),pane.getBackground());
                    var image=new BufferedImage(panel.getWidth(),panel.getHeight(),BufferedImage.TYPE_INT_RGB);Graphics2D g=image.createGraphics();
                    try{panel.printAll(g);}finally{g.dispose();}
                    assertEquals(theme.color("background").getRGB(),image.getRGB(panel.getWidth()-50,110),"Preview body must use the currently applied theme");ImageIO.write(image,"png",outputs.resolve(name+"-markdown-preview.png").toFile());return null;
                });
            }
            edt(()->{editor.open(htmlFile);var previewButton=find(editor.views.container,JToggleButton.class,"editorPreviewModePREVIEW");assertTrue(previewButton.getParent().isVisible());previewButton.doClick(0);return null;});
            await(()->edt(()->find(editor.views.container,MarkdownPreview.Pane.class,"editorLivePreview").getText().contains("Safe HTML page")));
            edt(()->{assertFalse(find(editor.views.container,MarkdownPreview.Pane.class,"editorLivePreview").getText().contains("alert"));
                editor.open(cssFile);assertFalse(find(editor.views.container,JToggleButton.class,"editorPreviewModeSIDE").getParent().isVisible());assertNull(find(editor.views.container,MarkdownPreview.Pane.class,"editorLivePreview"));return null;});
        }finally{edt(()->{editor.dispose();return null;});ch.framedev.editor.LanguageServers.awaitShutdowns();}
    }
    @Test void previewPaintsApprovedLocalPixelsAndScrollsWideLiteralCode(@TempDir Path project)throws Exception{
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        Path doc=Files.writeString(project.resolve("fixture.md"),"fixture"),local=project.resolve("small.png");
        var source=new BufferedImage(40,24,BufferedImage.TYPE_INT_RGB);var graphics=source.createGraphics();graphics.setColor(Color.MAGENTA);graphics.fillRect(0,0,40,24);graphics.dispose();ImageIO.write(source,"png",local.toFile());
        edt(()->{
            Theme theme;try(var input=Yaml.openResource("themes/Light.yml")){theme=new Theme(Yaml.parse(new String(input.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8)));}
            var pane=new MarkdownPreview.Pane();pane.palette(theme);pane.display(MarkdownPreview.render("![fixture](small.png)",true,doc,project));
            var scroll=new JScrollPane(pane);scroll.setSize(300,180);layoutTree(scroll);scroll.getViewport().doLayout();layoutTree(scroll);
            var image=new BufferedImage(300,180,BufferedImage.TYPE_INT_RGB);var g=image.createGraphics();try{scroll.printAll(g);}finally{g.dispose();}
            long magenta=0;for(int x=0;x<image.getWidth();x++)for(int y=0;y<image.getHeight();y++)if((image.getRGB(x,y)&0xffffff)==0xff00ff)magenta++;
            assertTrue(magenta>=200,"The preview must paint decoded local pixels, not fetch an image URL; painted "+magenta);
            String wideLiteral="UNBREAKABLE_"+"x".repeat(600);
            pane.display(MarkdownPreview.render("```text\n"+wideLiteral+"\n```\n\n|Wide|Value|\n|---|---|\n|"+wideLiteral+"|cell|",true,doc,project));
            scroll.setSize(300,180);layoutTree(scroll);scroll.getViewport().doLayout();layoutTree(scroll);
            assertTrue(pane.getDocument().getText(0,pane.getDocument().getLength()).contains(wideLiteral));
            assertTrue(scroll.getHorizontalScrollBar().isVisible()||pane.getPreferredSize().width>scroll.getViewport().getExtentSize().width,
                    "Wide code/table content must remain horizontally inspectable");
            return null;
        });
    }

    static void layoutTree(Container container){container.doLayout();for(Component c:container.getComponents())if(c instanceof Container child)layoutTree(child);}
    static <T>T edt(Callable<T> action)throws Exception{var task=new FutureTask<>(action);SwingUtilities.invokeLater(task);return task.get(12,TimeUnit.SECONDS);}
    static void await(Callable<Boolean> condition)throws Exception{long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(12);while(!condition.call()){if(System.nanoTime()>end)fail("Timed out waiting for preview update");Thread.sleep(40);}}
    static <T extends Component>T find(Container parent,Class<T> type,String name){for(Component c:parent.getComponents()){if(type.isInstance(c)&&name.equals(c.getName()))return type.cast(c);if(c instanceof Container x){var found=find(x,type,name);if(found!=null)return found;}}return null;}
}
