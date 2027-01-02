package ch.framedev.ui;

import ch.framedev.config.Yaml;
import ch.framedev.editor.DocumentTab;
import javafx.scene.web.WebEngine;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import javax.swing.*;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.nio.file.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

class ActiveWebTabSessionTest {
    @TempDir Path project;
    static <T>T edt(Callable<T> action)throws Exception{return ActiveWebPaintTest.edt(action);}
    static <T>T fx(Callable<T> action)throws Exception{return ActiveWebPaintTest.fx(action);}
    private static Object script(WebEngine e,String source)throws Exception{return fx(()->e.executeScript(source));}
    private static ActiveWebPreview browser(Editor e){return MarkdownPreviewTest.find(e.views.container,ActiveWebPreview.class,"activeWebsitePreview");}
    private static void await(Callable<Boolean> check)throws Exception{
        long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(15);while(!check.call()){if(System.nanoTime()>end)fail("Timed out waiting for displayed active website");Thread.sleep(80);}
    }
    private static int painted(ActiveWebPreview p)throws Exception{return edt(()->{int w=p.getWidth(),h=p.getHeight();if(w<=0||h<=0)return 0;var im=new BufferedImage(w,h,BufferedImage.TYPE_INT_RGB);Graphics2D g=im.createGraphics();try{p.printAll(g);}finally{g.dispose();}return im.getRGB(w/2,h/2)&0xffffff;});}
    @Test void sameBrowserPaintsAcrossWebTabsContentChangesAndNavigation()throws Exception{
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        Yaml.install();Path settings=Yaml.HOME.resolve("settings.yml");
        Files.writeString(settings,Files.readString(settings).replace("languageServers: true","languageServers: false").replace("autoUpdateLanguageServers: true","autoUpdateLanguageServers: false").replace("autosave: true","autosave: false"));
        Path first=Files.writeString(project.resolve("index.html"),"<html><head><link rel='stylesheet' href='style.css'></head><body><p id='data'>hello world</p><a id='next' href='other.html'>Other page</a><a id='missing' href='missing.html'>Missing page</a><script src='script.js'></script></body></html>");
        Path css=Files.writeString(project.resolve("style.css"),"body{margin:0;background:#12ab34}"),js=Files.writeString(project.resolve("script.js"),"window.counter=1;"),
             ts=Files.writeString(project.resolve("types.ts"),"const unrelated: number = 1;"),
             other=Files.writeString(project.resolve("other.html"),"<html><body style='margin:0;background:#654321'><p>Other page</p><script>window.counter=2</script></body></html>");
        Editor editor=edt(()->{var e=new Editor(new String[0]);e.folder(project);e.open(first);e.setAutoRequestFocus(false);e.setFocusableWindowState(false);e.setLocation(-20000,-20000);e.setSize(1200,800);e.setVisible(true);return e;});
        try{
            DocumentTab html=edt(editor::current);
            edt(()->{editor.open(css);var side=MarkdownPreviewTest.find(editor.views.container,JToggleButton.class,"editorPreviewModeSIDE");assertTrue(side.getParent().isVisible());side.doClick(0);editor.views.startActiveWebsite(project,html);editor.validate();return null;});
            ActiveWebPreview preview=edt(()->browser(editor));assertNotNull(preview);
            WebEngine web=preview.engine().get(12,TimeUnit.SECONDS);
            await(()->painted(preview)==0x12ab34);
            assertEquals("hello world",script(web,"document.getElementById('data').textContent"));
            script(web,"window.counter=7");
            for(Path path:java.util.List.of(first,js,ts,css)){
                edt(()->{editor.open(path);assertSame(preview,browser(editor));assertTrue(preview.isShowing());return null;});
                assertEquals(7,((Number)script(web,"window.counter")).intValue(),"Switching tabs must not reload or close the browser");
            }
            edt(()->{var code=MarkdownPreviewTest.find(editor.views.container,JToggleButton.class,"editorPreviewModeCODE");code.doClick(0);assertFalse(preview.isShowing());var side=MarkdownPreviewTest.find(editor.views.container,JToggleButton.class,"editorPreviewModeSIDE");side.doClick(0);assertSame(preview,browser(editor));return null;});
            await(()->painted(preview)==0x12ab34);
            assertEquals(7,((Number)script(web,"window.counter")).intValue(),"Explicit Code hide and Side show preserve browser state");
            edt(()->{editor.current().area.setText("body{margin:0;background:#dc2456}");return null;});
            await(()->painted(preview)==0xdc2456);
            assertEquals(1,((Number)script(web,"window.counter")).intValue(),"Actual changed linked CSS reloads the displayed page");
            assertTrue(Files.readString(css).contains("#12ab34"),"Unsaved CSS is not written by preview");
            script(web,"document.getElementById('next').click()");
            await(()->painted(preview)==0x654321);
            assertTrue(fx(web::getLocation).endsWith("/other.html"));
            script(web,"window.counter=9");
            edt(()->{editor.open(first);editor.current().area.append("<!-- old entry changed -->");return null;});
            Thread.sleep(650);
            assertEquals(9,((Number)script(web,"window.counter")).intValue(),"Previous entry edit must not reload current linked page");
            assertTrue(fx(web::getLocation).endsWith("/other.html"));
            edt(()->{editor.open(other);editor.current().area.setText("<body style='margin:0;background:#1357ac'><p>Changed page</p></body>");return null;});
            await(()->painted(preview)==0x1357ac);
            edt(()->{editor.views.stopActiveWebsite();editor.open(first);var side=MarkdownPreviewTest.find(editor.views.container,JToggleButton.class,"editorPreviewModeSIDE");side.doClick(0);editor.views.startActiveWebsite(project,editor.current());return null;});
            var restarted=edt(()->browser(editor));assertNotNull(restarted);assertNotSame(preview,restarted);
            await(()->painted(restarted)==0xdc2456);
            var restartedEngine=restarted.engine().get(12,TimeUnit.SECONDS);
            String oldUrl=fx(restartedEngine::getLocation);
            assertTrue(oldUrl.endsWith("/index.html"));
            script(restartedEngine,"document.getElementById('missing').click()");
            try{
                await(()->edt(()->{
                    String label=MarkdownPreviewTest.find(restarted,JLabel.class,"activeWebsiteLocation").getText();
                    return label.startsWith("Page unavailable")||label.startsWith("Website could not be loaded");
                }));
            }catch(AssertionError failure){
                throw new AssertionError("Missing page: "+edt(()->MarkdownPreviewTest.find(restarted,JLabel.class,"activeWebsiteLocation").getText())
                        +"; WebKit state="+fx(()->restartedEngine.getLoadWorker().getState())
                        +"; path="+fx(()->restartedEngine.getLocation().endsWith("/missing.html"))
                        +"; body="+script(restartedEngine,"document.body && document.body.innerText"),failure);
            }
            edt(()->{editor.views.stopActiveWebsite();assertNull(browser(editor));return null;});
            // Stopping shuts down its unique origin; the old page is no longer served.
            var client=java.net.http.HttpClient.newBuilder().connectTimeout(java.time.Duration.ofSeconds(2)).build();
            assertThrows(java.io.IOException.class,()->client.send(java.net.http.HttpRequest.newBuilder(java.net.URI.create(oldUrl))
                    .timeout(java.time.Duration.ofSeconds(2)).GET().build(),java.net.http.HttpResponse.BodyHandlers.discarding()));
            edt(()->{editor.open(first);var side=MarkdownPreviewTest.find(editor.views.container,JToggleButton.class,"editorPreviewModeSIDE");side.doClick(0);editor.views.startActiveWebsite(project,editor.current());return null;});
            var recovered=edt(()->browser(editor));assertNotNull(recovered);assertNotSame(restarted,recovered);
            await(()->painted(recovered)==0xdc2456);
            assertNotEquals(oldUrl,fx(()->recovered.engine().get().getLocation()),"Restart must create a fresh session origin/token");
        }finally{edt(()->{editor.dispose();return null;});ch.framedev.editor.LanguageServers.awaitShutdowns();}
    }
}
