package ch.framedev.ui;

import javafx.application.Platform;
import javafx.scene.web.WebEngine;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import javax.swing.*;
import java.awt.GraphicsEnvironment;
import java.net.*;
import java.net.http.*;
import java.nio.file.*;
import java.util.Map;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

class ActiveWebPreviewTest {
    @TempDir Path sandbox;
    private static final HttpClient HTTP=HttpClient.newHttpClient();
    private static HttpResponse<String> get(String url)throws Exception{return HTTP.send(HttpRequest.newBuilder(URI.create(url)).GET().build(),HttpResponse.BodyHandlers.ofString());}
    @Test void siteOnlyServesTokenizedAllowlistedLocalFilesAndUnsavedBuffers()throws Exception{
        Path root=Files.createDirectory(sandbox.resolve("site")),page=Files.writeString(root.resolve("index.html"),"<p>disk</p>"),
            css=Files.writeString(root.resolve("style.css"),"body{color:red}"),
            outside=Files.writeString(sandbox.resolve("outside.js"),"outside"),
            hidden=Files.writeString(root.resolve(".private.js"),"hidden"),
            credential=Files.writeString(root.resolve("password.js"),"password");
        try(var site=new ActiveWebSite(root)){
            String url=site.page(page),base=url.substring(0,url.lastIndexOf('/')+1);
            site.buffers(Map.of(page,"<p>unsaved</p>",css,"body{color:blue}",outside,"outside"));
            var response=get(url);assertEquals(200,response.statusCode());assertEquals("<p>unsaved</p>",response.body());
            assertTrue(response.headers().firstValue("Content-Security-Policy").orElseThrow().contains("connect-src 'none'"));
            assertEquals("body{color:blue}",get(base+"style.css").body());
            assertTrue(site.servedPage(url));assertFalse(site.servedPage(base+"style.css"));
            assertFalse(site.servedPage(base+"missing.html"));
            var missing=get(base+"missing.html");assertEquals(404,missing.statusCode());
            assertTrue(missing.body().startsWith("Page unavailable"));assertFalse(missing.body().contains(root.toString()));
            assertFalse(site.refreshBuffers(Map.of(page,"<p>unsaved</p>",css,"body{color:blue}")),"Identical served buffers must not reload");
            Path unrelated=Files.writeString(root.resolve("unrelated.js"),"old");
            assertFalse(site.refreshBuffers(Map.of(page,"<p>unsaved</p>",css,"body{color:blue}",unrelated,"new")),"Unserved asset must not reload");
            assertTrue(site.refreshBuffers(Map.of(page,"<p>unsaved</p>",css,"body{color:green}")),"Changing served CSS must reload");
            site.buffers(Map.of(page,"<p>unsaved</p>",css,"body{color:blue}"));
            assertEquals(404,get(base+"%2e%2e/outside.js").statusCode());assertEquals(404,get(base+".private.js").statusCode());assertEquals(404,get(base+"password.js").statusCode());
            assertEquals(404,get(URI.create(url).resolve("/index.html").toString()).statusCode());
            assertThrows(java.io.IOException.class,()->site.page(outside));
            assertFalse(site.owns("https://example.invalid"));assertFalse(site.owns(outside.toUri().toString()));
            assertEquals("<p>disk</p>",Files.readString(page));
        }
    }
    @Test void approvedRootAliasWorksButLinkedAssetsRemainDenied()throws Exception{
        Path real=Files.createDirectory(sandbox.resolve("physical"));
        Path page=Files.writeString(real.resolve("index.html"),"<p>disk</p>");
        Path css=Files.writeString(real.resolve("style.css"),"body{color:red}");
        Path outside=Files.writeString(sandbox.resolve("outside.html"),"outside");
        Path alias=sandbox.resolve("alias");
        try{Files.createSymbolicLink(alias,real);}catch(UnsupportedOperationException|FileSystemException e){
            Assumptions.assumeTrue(false,"Symbolic link creation unavailable: "+e.getClass().getSimpleName());
        }
        Path aliasedPage=alias.resolve("index.html");
        Files.createSymbolicLink(real.resolve("linked.html"),page);
        Files.createSymbolicLink(real.resolve("escape.html"),outside);
        try(var site=new ActiveWebSite(alias)){
            String url=site.page(aliasedPage),base=url.substring(0,url.lastIndexOf('/')+1);
            assertEquals(url,site.page(page.toRealPath()));
            site.buffers(Map.of(aliasedPage,"<p>unsaved</p>",alias.resolve("style.css"),"body{color:blue}"));
            assertEquals("<p>unsaved</p>",get(url).body());
            assertEquals("body{color:blue}",get(base+"style.css").body());
            assertTrue(site.watches(aliasedPage));assertTrue(site.watches(css.toRealPath()));
            assertTrue(site.refreshBuffers(Map.of(aliasedPage,"<p>changed</p>")));
            assertThrows(java.io.IOException.class,()->site.page(alias.resolve("linked.html")));
            assertThrows(java.io.IOException.class,()->site.page(alias.resolve("escape.html")));
            assertEquals(404,get(base+"linked.html").statusCode());
            assertEquals(404,get(base+"escape.html").statusCode());
            assertFalse(site.watches(outside));
        }
    }
    @Test void nativeWebkitExecutesLocalScriptAndModernCssUnsaved()throws Exception{
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        probe(sandbox);
    }
    static void probe(Path root)throws Exception{
        Path page=Files.writeString(root.resolve("index.html"),"<p>disk</p>");
        Path css=Files.writeString(root.resolve("style.css"),"main{display:grid;color:red}");
        Path js=Files.writeString(root.resolve("script.js"),"document.querySelector('main').textContent='disk';");
        var requests=new java.util.concurrent.atomic.AtomicInteger();
        var trap=com.sun.net.httpserver.HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);trap.createContext("/",exchange->{requests.incrementAndGet();exchange.sendResponseHeaders(204,-1);exchange.close();});trap.start();
        String external="http://127.0.0.1:"+trap.getAddress().getPort()+"/blocked";
        String html="<html><head><link rel='stylesheet' href='style.css'></head><body><main>initial</main><script src='script.js'></script><script src='"+external+"'></script><img src='"+external+"'><script>fetch('"+external+"').catch(()=>{});</script></body></html>";
        FutureTask<ActiveWebPreview> create=new FutureTask<>(()->new ActiveWebPreview(root));
        SwingUtilities.invokeLater(create);var preview=create.get(30, TimeUnit.SECONDS);
        try{
            preview.load(page,Map.of(page,html,css,"main{display:grid;color:rgb(7, 18, 29)}",js,"document.querySelector('main').textContent='unsaved-script';"));
            WebEngine engine=preview.engine().get(30,TimeUnit.SECONDS);
            long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(20);boolean ready=false;
            while(System.nanoTime()<deadline){
                FutureTask<Boolean> query=new FutureTask<>(()->{
                    Object result=engine.executeScript("!!document.querySelector('main') && document.querySelector('main').textContent==='unsaved-script' && getComputedStyle(document.querySelector('main')).display==='grid' && getComputedStyle(document.querySelector('main')).color==='rgb(7, 18, 29)'");
                    return Boolean.TRUE.equals(result);
                });Platform.runLater(query);
                try{if(query.get(3,TimeUnit.SECONDS)){ready=true;break;}}catch(ExecutionException ignored){}
                Thread.sleep(100);
            }
            assertTrue(ready,"WebKit must actually execute linked unsaved JavaScript and render CSS grid/color");
            assertEquals("<p>disk</p>",Files.readString(page));
            assertEquals(0,requests.get(),"CSP must block the synthetic external resource and fetch requests");
        }finally{preview.close();trap.stop(0);}
    }
    public static void main(String[] args)throws Exception{
        try{probe(Files.createTempDirectory("frame-web-shaded-test-"));System.out.println("ACTIVE_WEB_SHADED_PASS");}
        finally{Platform.exit();}
    }
}
