package ch.framedev.ui;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.SecureRandom;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Ephemeral, read-only localhost origin for an explicitly approved local website.
 * This constrains the host server; it is NOT a JavaScript/network sandbox. */
final class ActiveWebSite implements AutoCloseable {
    static final int MAX_TEXT=1_000_000, MAX_ASSET=8_000_000, MAX_BUFFERS=32;
    static final Map<String,String> TYPES=Map.ofEntries(
        Map.entry("html","text/html; charset=UTF-8"),Map.entry("htm","text/html; charset=UTF-8"),
        Map.entry("xhtml","text/html; charset=UTF-8"),Map.entry("css","text/css; charset=UTF-8"),
        Map.entry("js","text/javascript; charset=UTF-8"),Map.entry("mjs","text/javascript; charset=UTF-8"),
        Map.entry("png","image/png"),Map.entry("jpg","image/jpeg"),Map.entry("jpeg","image/jpeg"),
        Map.entry("gif","image/gif"),Map.entry("webp","image/webp"),Map.entry("ico","image/x-icon"),
        Map.entry("woff","font/woff"),Map.entry("woff2","font/woff2"));
    private static final String CSP="default-src 'none'; script-src 'self' 'unsafe-inline'; style-src 'self' 'unsafe-inline'; img-src 'self' data:; font-src 'self'; connect-src 'none'; object-src 'none'; frame-src 'none'; worker-src 'none'; form-action 'none'; base-uri 'none'; frame-ancestors 'none'";
    private final Path root, requestedRoot;
    private final String prefix,origin;
    private final HttpServer server;
    private final ExecutorService pool;
    private volatile Map<Path,String> buffers=Map.of();
    private final Map<Path,String> served=new java.util.concurrent.ConcurrentHashMap<>();
    ActiveWebSite(Path directory)throws IOException{
        requestedRoot=directory.toAbsolutePath().normalize();
        root=requestedRoot.toRealPath();
        if(!Files.isDirectory(root))throw new IOException("Website root is not a directory");
        byte[] secret=new byte[24];new SecureRandom().nextBytes(secret);
        prefix="/"+HexFormat.of().formatHex(secret)+"/";
        server=HttpServer.create(new InetSocketAddress(InetAddress.getByName("127.0.0.1"),0),8);
        origin="http://127.0.0.1:"+server.getAddress().getPort();
        pool=Executors.newFixedThreadPool(2,r->{Thread t=new Thread(r,"frame-preview-assets");t.setDaemon(true);return t;});
        server.setExecutor(pool);server.createContext("/",this::handle);server.start();
    }
    boolean allowed(Path original){
        try{
            if(original==null)return false;
            Path absolute=original.toAbsolutePath().normalize();
            // macOS exposes /var and /tmp through ancestor aliases. Keep the explicitly
            // approved root spelling and its canonical identity, but still reject every
            // symbolic link below either root via safe(). A changed root alias fails closed.
            Path relative=absolute.startsWith(requestedRoot)?requestedRoot.relativize(absolute)
                :absolute.startsWith(root)?root.relativize(absolute):null;
            return relative!=null&&safe(relative).equals(original.toRealPath());
        }catch(IOException|RuntimeException invalid){return false;}
    }
    String page(Path path)throws IOException{
        if(!allowed(path)||!Set.of("html","htm","xhtml").contains(extension(path)))throw new IOException("Select a local HTML file within the approved website root");
        try{return origin+prefix+new URI(null,null,root.relativize(path.toRealPath()).toString().replace('\\','/'),null).toASCIIString();}
        catch(URISyntaxException invalid){throw new IOException(invalid);}
    }
    boolean owns(String url){return url!=null&&(url.startsWith(origin+prefix)||url.equals("about:blank"));}
    void buffers(Map<Path,String> values){
        var copy=new LinkedHashMap<Path,String>();long total=0;
        for(var value:values.entrySet()){
            if(copy.size()>=MAX_BUFFERS)break;
            if(value.getValue().length()>MAX_TEXT||total+value.getValue().length()>4L*MAX_TEXT||!allowed(value.getKey()))continue;
            if(!Set.of("html","htm","xhtml","css","js","mjs").contains(extension(value.getKey())))continue;
            try{copy.put(value.getKey().toRealPath(),value.getValue());total+=value.getValue().length();}catch(IOException ignored){}
        }
        buffers=Map.copyOf(copy);
    }
    boolean watches(Path file){
        if(!allowed(file))return false;
        try{return served.containsKey(file.toRealPath());}catch(IOException invalid){return false;}
    }
    boolean refreshBuffers(Map<Path,String> values){
        buffers(values);
        for(var entry:served.entrySet()){
            try{
                Path path=safe(root.relativize(entry.getKey()));
                if(!digest(effective(path)).equals(entry.getValue()))return true;
            }catch(IOException|RuntimeException missing){return true;}
        }
        return false;
    }
    boolean servedPage(String url){
        String name=displayName(url);
        if(name.isEmpty())return false;
        try{
            Path target=safe(Path.of(name));
            return Set.of("html","htm","xhtml").contains(extension(target))&&served.containsKey(target);
        }catch(IOException|RuntimeException unavailable){return false;}
    }
    void resetServed(){served.clear();}
    String displayName(String url){
        try{var path=URI.create(url).getPath();return path!=null&&path.startsWith(prefix)?path.substring(prefix.length()):"";}catch(RuntimeException invalid){return "";}
    }
    private byte[] effective(Path target)throws IOException{
        String text=buffers.get(target);byte[] body;
        if(text!=null)body=text.getBytes(StandardCharsets.UTF_8);
        else{
            if(Files.size(target)>MAX_ASSET)throw new IOException("Large resource");
            try(var stream=Files.newInputStream(target,LinkOption.NOFOLLOW_LINKS)){body=stream.readNBytes(MAX_ASSET+1);}
        }
        if(body.length>MAX_ASSET)throw new IOException("Large resource");
        return body;
    }
    private static String digest(byte[] data){
        try{return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(data));}
        catch(java.security.NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}
    }
    private Path safe(Path relative)throws IOException{
        if(relative.isAbsolute()||relative.getNameCount()>24)throw new IOException("Invalid path");
        Path cursor=root;
        for(Path segment:relative){
            String name=segment.toString(),lower=name.toLowerCase(Locale.ROOT);
            if(name.isBlank()||name.startsWith(".")||name.contains(":")||name.contains("\\")||name.contains("%")||
                lower.matches(".*(secret|credential|password|private[-_]?key|token|[.]env|keystore).*"))throw new IOException("Private or invalid path");
            cursor=cursor.resolve(segment);
            if(Files.isSymbolicLink(cursor)||!cursor.toRealPath().startsWith(root))throw new IOException("Outside site root");
        }
        if(!TYPES.containsKey(extension(cursor))||!Files.isRegularFile(cursor,LinkOption.NOFOLLOW_LINKS))throw new IOException("Unsupported resource");
        return cursor;
    }
    private static String extension(Path p){
        String n=p.getFileName().toString().toLowerCase(Locale.ROOT);int dot=n.lastIndexOf('.');return dot<0?"":n.substring(dot+1);
    }
    private void handle(HttpExchange exchange)throws IOException{
        try(exchange){
            var headers=exchange.getResponseHeaders();headers.set("Cache-Control","no-store");headers.set("Content-Security-Policy",CSP);
            headers.set("X-Content-Type-Options","nosniff");headers.set("Referrer-Policy","no-referrer");
            headers.set("Permissions-Policy","camera=(), microphone=(), geolocation=(), payment=(), usb=()");
            URI uri=exchange.getRequestURI();
            String path=uri.getPath();
            if(!exchange.getRequestMethod().equals("GET")||!Objects.equals(exchange.getRequestHeaders().getFirst("Host"),origin.substring(7))||
                path==null||!path.startsWith(prefix)||uri.getRawPath().toLowerCase(Locale.ROOT).matches(".*%(2f|5c|00|25).*")||
                path.contains("\\")||path.indexOf(0)>=0){exchange.sendResponseHeaders(404,-1);return;}
            byte[] body;Path target;
            try{
                target=safe(Path.of(path.substring(prefix.length())));
                body=effective(target);
            }catch(IOException|RuntimeException denied){
                // A nonempty, inert response renders reliably in WebKit on a
                // missing local navigation rather than silently retaining the old page.
                byte[] missing="Page unavailable. Check the local link, then stop and run the trusted page again.".getBytes(StandardCharsets.UTF_8);
                headers.set("Content-Type","text/plain; charset=UTF-8");
                exchange.sendResponseHeaders(404,missing.length);exchange.getResponseBody().write(missing);return;
            }
            if(Set.of("html","htm","xhtml","css","js","mjs").contains(extension(target))&&served.size()<128)served.put(target,digest(body));
            headers.set("Content-Type",TYPES.get(extension(target)));
            exchange.sendResponseHeaders(200,body.length);exchange.getResponseBody().write(body);
        }
    }
    @Override public void close(){server.stop(0);pool.shutdownNow();buffers=Map.of();}
}
