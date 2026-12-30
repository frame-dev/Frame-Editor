package ch.framedev.ui;

import com.google.gson.*;
import java.io.*;
import java.net.URI;
import java.net.http.*;
import java.nio.file.*;
import java.time.*;
import java.util.*;

/** Only known, checksum-verified releases of the official repository are automatic update sources. */
final class OfficialExtensionUpdates {
    static final Set<String> NAMES=Set.of("cpp","csharp","dart","go","html-css","javascript-typescript","kotlin","lua","markdown","php","python","ruby","rust","shell","swift","toml","zig").stream()
            .map(id->"frame-"+id+"-lsp-1.0-SNAPSHOT.jar").collect(java.util.stream.Collectors.toUnmodifiableSet());
    static boolean officialName(String name){return NAMES.contains(name)||name.equals("frame-python-formatting-1.0-SNAPSHOT.jar");}
    private static final String API="https://api.github.com/repos/frame-dev/Frame-Editor/releases";
    private static final String REPO="https://github.com/frame-dev/Frame-Editor/releases/download/";
    private static final HttpClient HTTP=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NORMAL).build();
    record Asset(String name,String hash,URI url) {}
    record Release(Instant published,Map<String,Asset> assets) {}
    record Update(String name,String oldHash,Asset asset) {}
    record Staged(Update update,Path file) {}

    static List<Update> plan(Map<String,String> installed,Release latest,List<Release> history){
        var result=new ArrayList<Update>();
        installed.forEach((name,hash)->{
            Asset next=latest.assets().get(name);
            if(!officialName(name)||next==null||hash.equals(next.hash()))return;
            boolean known=history.stream().filter(release->release.published().isBefore(latest.published()))
                    .map(release->release.assets().get(name)).filter(Objects::nonNull).anyMatch(asset->asset.hash().equals(hash));
            if(known)result.add(new Update(name,hash,next));
        });
        return result;
    }

    static List<Staged> discover(Path directory) throws Exception {
        var installed=new LinkedHashMap<String,String>();
        try(var paths=Files.list(directory)){
            for(Path path:paths.filter(Files::isRegularFile).filter(p->officialName(p.getFileName().toString())).toList())
                installed.put(path.getFileName().toString(),ExtensionHost.digest(path));
        }
        if(installed.isEmpty())return List.of();
        var latest=parseRelease(json(API+"/latest").getAsJsonObject());
        if(latest==null)throw new IOException("No published stable Frame Editor release");
        if(installed.entrySet().stream().allMatch(entry->latest.assets().containsKey(entry.getKey())&&latest.assets().get(entry.getKey()).hash().equals(entry.getValue())))return List.of();
        List<Release> history=new ArrayList<>();
        for(var item:json(API+"?per_page=100").getAsJsonArray()){
            var release=parseRelease(item.getAsJsonObject());if(release!=null)history.add(release);
        }
        var staged=new ArrayList<Staged>();
        try{
            for(var update:plan(installed,latest,history)){
                Path file=Files.createTempFile(directory,".official-update-",".tmp");
                try{
                    download(update.asset().url(),file,64L*1024*1024);
                    verify(file,update.asset().hash());
                    staged.add(new Staged(update,file));
                }catch(Exception error){Files.deleteIfExists(file);throw error;}
            }
            return List.copyOf(staged);
        }catch(Exception error){for(var item:staged)Files.deleteIfExists(item.file());throw error;}
    }

    static void verify(Path file,String hash)throws IOException{
        if(!ExtensionHost.digest(file).equals(hash))throw new IOException("Official extension checksum mismatch");
        ExtensionHost.checkJar(file);
    }

    private static Release parseRelease(JsonObject object){
        if(object.get("draft").getAsBoolean()||object.get("prerelease").getAsBoolean())return null;
        String tag=object.get("tag_name").getAsString();
        if(!tag.matches("[a-zA-Z0-9_.-]+")||object.get("published_at").isJsonNull())return null;
        Instant published=Instant.parse(object.get("published_at").getAsString());
        var assets=new LinkedHashMap<String,Asset>();
        for(var item:object.getAsJsonArray("assets")){
            var a=item.getAsJsonObject();String name=a.get("name").getAsString();
            if(!officialName(name)||!a.has("digest")||a.get("digest").isJsonNull())continue;
            String digest=a.get("digest").getAsString(),url=a.get("browser_download_url").getAsString();
            if(!digest.matches("sha256:[0-9a-f]{64}")||!url.equals(REPO+tag+"/"+name))continue;
            assets.put(name,new Asset(name,digest.substring(7),URI.create(url)));
        }
        return new Release(published,Map.copyOf(assets));
    }

    private static JsonElement json(String url)throws Exception{
        var response=HTTP.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(25))
                .header("Accept","application/vnd.github+json").header("User-Agent","Frame-Editor").build(),HttpResponse.BodyHandlers.ofInputStream());
        try(var stream=response.body()){
            if(response.statusCode()!=200)throw new IOException("GitHub release lookup: HTTP "+response.statusCode());
            var bytes=stream.readNBytes(16*1024*1024+1);
            if(bytes.length>16*1024*1024)throw new IOException("Release metadata too large");
            return JsonParser.parseString(new String(bytes,java.nio.charset.StandardCharsets.UTF_8));
        }
    }

    private static void download(URI url,Path file,long limit)throws Exception{
        var response=HTTP.send(HttpRequest.newBuilder(url).timeout(Duration.ofSeconds(50)).header("User-Agent","Frame-Editor").build(),HttpResponse.BodyHandlers.ofInputStream());
        try(var stream=response.body();var out=Files.newOutputStream(file)){
            if(response.statusCode()!=200)throw new IOException("Extension download: HTTP "+response.statusCode());
            long total=0;byte[] buffer=new byte[8192];
            for(int count;(count=stream.read(buffer))!=-1;){total+=count;if(total>limit)throw new IOException("Extension archive too large");out.write(buffer,0,count);}
        }
    }
}
