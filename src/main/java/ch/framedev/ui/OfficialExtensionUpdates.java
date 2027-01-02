package ch.framedev.ui;

import com.google.gson.*;
import java.io.*;
import java.net.URI;
import java.net.http.*;
import java.nio.file.*;
import java.time.*;
import java.util.*;

/** Only known, checksum-verified releases of the official repository are reviewed update sources. */
final class OfficialExtensionUpdates {
    static final Set<String> NAMES=Set.of("cpp","csharp","dart","go","html-css","javascript-typescript","kotlin","lua","markdown","php","python","ruby","rust","shell","swift","toml","zig").stream()
            .map(id->"frame-"+id+"-lsp-1.0-SNAPSHOT.jar").collect(java.util.stream.Collectors.toUnmodifiableSet());
    private static final Set<String> IDS;
    static {
        var ids=new HashSet<String>();for(String name:NAMES)ids.add(name.replace("-1.0-SNAPSHOT.jar",""));
        ids.addAll(Set.of("frame-python-formatting","frame-codex","frame-copilot"));IDS=Set.copyOf(ids);
    }
    static String identity(String name){
        for(String id:IDS)if(name.equals(id+".jar")||name.equals(id+"-1.0-SNAPSHOT.jar")||name.matches(java.util.regex.Pattern.quote(id)+"-[0-9]+\\.[0-9]+\\.[0-9]+\\.jar"))return id;
        return null;
    }
    static boolean officialName(String name){return identity(name)!=null;}
    private static Asset byIdentity(Release release,String name){
        var direct=release.assets().get(name);
        if(direct!=null)return direct;
        String id=identity(name);if(id==null)return null;
        return release.assets().get(id+".jar");
    }
    static final String API="https://api.github.com/repos/frame-dev/Frame-Editor/releases";
    static final String REPO="https://github.com/frame-dev/Frame-Editor/releases/download/";
    private static final HttpClient HTTP=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NORMAL).build();
    record Asset(String name,String hash,URI url) {}
    record Release(Instant published,Map<String,Asset> assets) {}
    record Update(String name,String oldHash,Asset asset) {}
    record Staged(Update update,Path file) {}
    record Indexed(ExtensionMetadata metadata,Asset asset) {}
    static final String INDEX="FrameEditor-Extensions.json";

    static Map<String,Indexed> parseIndex(JsonObject index,Release release)throws IOException{
        try{
            if(!index.get("schema").isJsonPrimitive()||!index.get("schema").getAsJsonPrimitive().isNumber()||!"1".equals(index.get("schema").getAsString())||index.getAsJsonArray("extensions").size()>100)throw new IllegalArgumentException("Unsupported extension index schema or too many entries");
            var result=new LinkedHashMap<String,Indexed>();
            for(var item:index.getAsJsonArray("extensions")){
                var e=item.getAsJsonObject();String id=requiredString(e,"id");
                if(!IDS.contains(id))continue;
                String name=requiredString(e,"asset"),hash=requiredString(e,"sha256");
                Asset asset=release.assets().get(name);
                if(asset==null||!hash.matches("[0-9a-f]{64}")||!id.equals(identity(name))||!hash.equals(asset.hash()))throw new IllegalArgumentException("Extension index asset/hash mismatch: "+id);
                var props=new Properties();
                for(String key:List.of("id","version","author","minFrameVersion","maxFrameVersion","minApiVersion","maxApiVersion",
                        "platforms","architectures","minJavaVersion","requiresCapabilities","declaresCapabilities","category","description","dependencies","optionalDependencies"))
                    if(e.has(key)){var value=e.get(key);if(Set.of("minApiVersion","maxApiVersion","minJavaVersion").contains(key)){if(!value.isJsonPrimitive()||!value.getAsString().matches("[0-9]{1,9}"))throw new IllegalArgumentException("Invalid numeric field: "+key);}else requiredString(e,key);props.setProperty(key,value.getAsString());}
                var m=ExtensionMetadata.parse(props);
                if(result.put(id,new Indexed(m,asset))!=null)throw new IllegalArgumentException("Duplicate extension identity "+id);
            }
            return Map.copyOf(result);
        }catch(RuntimeException error){throw new IOException("Invalid official extension index",error);}
    }
    private static String requiredString(JsonObject object,String key){
        var value=object.get(key);if(value==null||!value.isJsonPrimitive()||!value.getAsJsonPrimitive().isString())throw new IllegalArgumentException("Expected string: "+key);return value.getAsString();
    }
    /** Reject duplicate keys rather than allowing Gson's tree parser to silently keep the last value. */
    static JsonElement strictJson(String text)throws IOException{
        try(var reader=new com.google.gson.stream.JsonReader(new StringReader(text))){
            reader.setStrictness(Strictness.STRICT);reader.setNestingLimit(24);
            var result=readJson(reader,new int[]{0});
            if(reader.peek()!=com.google.gson.stream.JsonToken.END_DOCUMENT)throw new IOException("Trailing JSON data");
            return result;
        }catch(IllegalArgumentException|IllegalStateException e){throw new IOException("Invalid official JSON",e);}
    }
    private static JsonElement readJson(com.google.gson.stream.JsonReader reader,int[] nodes)throws IOException{
        if(++nodes[0]>500000)throw new IOException("Official JSON exceeds node limit");
        return switch(reader.peek()){
            case BEGIN_OBJECT -> {var o=new JsonObject();reader.beginObject();while(reader.hasNext()){String key=reader.nextName();if(o.has(key))throw new IOException("Duplicate JSON property: "+key);o.add(key,readJson(reader,nodes));}reader.endObject();yield o;}
            case BEGIN_ARRAY -> {var a=new JsonArray();reader.beginArray();while(reader.hasNext())a.add(readJson(reader,nodes));reader.endArray();yield a;}
            case NUMBER -> new JsonPrimitive(new java.math.BigDecimal(reader.nextString()));
            case STRING -> new JsonPrimitive(reader.nextString());
            case BOOLEAN -> new JsonPrimitive(reader.nextBoolean());
            case NULL -> {reader.nextNull();yield JsonNull.INSTANCE;}
            default -> throw new IOException("Invalid official JSON value");
        };
    }
    static boolean newerCompatible(Indexed candidate,ExtensionMetadata installed,String frame){
        var m=candidate.metadata();
        return m.compatible(frame,ExtensionMetadata.API)&&(installed==null||installed.id().equals(m.id())&&ExtensionMetadata.compare(m.version(),installed.version())>0);
    }
    static Map<String,Indexed> fetchIndex(Release release,Path directory)throws Exception{
        var asset=release.assets().get(INDEX);
        if(asset==null)return Map.of();
        Path temp=Files.createTempFile(directory,".official-index-",".tmp");
        try{
            download(asset.url(),temp,1024*1024);
            if(!ExtensionHost.digest(temp).equals(asset.hash()))throw new IOException("Official extension index checksum mismatch");
            return parseIndex(strictJson(Files.readString(temp)).getAsJsonObject(),release);
        }finally{Files.deleteIfExists(temp);}
    }

    /** Browse signed-by-GitHub-hash stable releases; include an incompatible entry when none fits. */
    static List<Indexed> catalog(Path directory)throws Exception{
        return catalogFromReleases(directory,json(API+"?per_page=100").getAsJsonArray());
    }

    // Also accept freshly fetched release metadata in a real, authenticated CI catalog test.
    // No credential is passed to the editor or to asset downloads.
    static List<Indexed> catalogFromReleases(Path directory,com.google.gson.JsonArray metadata)throws Exception{
        Files.createDirectories(directory);
        var releases=new ArrayList<Release>();
        for(var item:metadata){
            var release=parseRelease(item.getAsJsonObject());if(release!=null&&release.assets().containsKey(INDEX))releases.add(release);
        }
        releases.sort(Comparator.comparing(Release::published).reversed());
        var latest=new LinkedHashMap<String,Indexed>();var compatible=new LinkedHashMap<String,Indexed>();
        for(var release:releases){
            for(var item:fetchIndex(release,directory).values()){
                String id=item.metadata().id();
                latest.putIfAbsent(id,item);
                if(newerCompatible(item,null,ExtensionMetadata.frameVersion()))compatible.putIfAbsent(id,item);
            }
            if(compatible.keySet().containsAll(IDS))break;
        }
        latest.putAll(compatible);
        return latest.values().stream().sorted(Comparator.comparing(item->item.metadata().id())).toList();
    }

    static Path stageInstall(Path directory,Indexed candidate)throws Exception{return stageInstall(directory,candidate,OfficialExtensionUpdates::download);}
    @FunctionalInterface interface Transfer{void download(URI url,Path destination,long limit)throws Exception;}
    static Path stageInstall(Path directory,Indexed candidate,Transfer transfer)throws Exception{
        if(!newerCompatible(candidate,null,ExtensionMetadata.frameVersion()))throw new IOException("Extension is incompatible");
        if(!Objects.equals(identity(candidate.asset().name()),candidate.metadata().id()))throw new IOException("Unknown extension asset identity");
        Path staged=Files.createTempFile(directory,".official-install-",".tmp");
        try{
            transfer.download(candidate.asset().url(),staged,64L*1024*1024);
            verify(staged,candidate.asset().hash());
            if(!candidate.metadata().equals(ExtensionMetadata.read(staged)))throw new IOException("Official index and JAR metadata mismatch");
            return staged;
        }catch(Exception error){Files.deleteIfExists(staged);throw error;}
    }

    /** A dependency update must retain the existing official provenance rule, not trust a filename alone. */
    static boolean knownOfficialDigest(String identity,String digest,List<Release> history){
        return identity!=null&&digest!=null&&history.stream().flatMap(r->r.assets().values().stream())
                .anyMatch(asset->identity.equals(identity(asset.name()))&&digest.equals(asset.hash()));
    }
    static Path stageReviewedDependency(Path directory,ExtensionDependencyPlan.Step step)throws Exception{
        if(step.action()==ExtensionDependencyPlan.Action.UPDATE){
            var releases=new ArrayList<Release>();
            for(var item:json(API+"?per_page=100").getAsJsonArray()){var release=parseRelease(item.getAsJsonObject());if(release!=null)releases.add(release);}
            if(!knownOfficialDigest(step.id(),step.installed().digest(),releases))throw new IOException("Installed dependency is not a known verified official release: "+step.name());
            if(!ExtensionHost.digest(directory.resolve(step.name())).equals(step.installed().digest()))throw new IOException("Installed dependency changed before staging: "+step.name());
        }
        return stageInstall(directory,step.candidate());
    }
    static List<Update> plan(Map<String,String> installed,Release latest,List<Release> history){
        var result=new ArrayList<Update>();
        installed.forEach((name,hash)->{
            Asset next=byIdentity(latest,name);
            if(!officialName(name)||next==null||hash.equals(next.hash()))return;
            boolean known=history.stream().filter(release->release.published().isBefore(latest.published()))
                    .flatMap(release->release.assets().values().stream()).anyMatch(asset->Objects.equals(identity(asset.name()),identity(name))&&asset.hash().equals(hash));
            if(known)result.add(new Update(name,hash,next));
        });
        return result;
    }

    /** Dependency-sensitive replacements require an explicit reviewed dependency/version workflow. */
    static boolean automaticDependencySafe(ExtensionMetadata candidate,Collection<ExtensionMetadata> installed){
        if(candidate.dependencies().stream().anyMatch(d->!d.optional()))return false;
        for(var other:installed)if(!other.id().equals(candidate.id()))for(var dependency:other.dependencies())
            if(!dependency.optional()&&dependency.id().equals(candidate.id())&&!dependency.accepts(candidate.version()))return false;
        return true;
    }
    static List<Staged> discover(Path directory) throws Exception {
        var installed=new LinkedHashMap<String,String>();
        try(var paths=Files.list(directory)){
            for(Path path:paths.filter(Files::isRegularFile).filter(p->officialName(p.getFileName().toString())).toList())
                installed.put(path.getFileName().toString(),ExtensionHost.digest(path));
        }
        if(installed.isEmpty())return List.of();
        var installedMetadata=OfficialExtensionBrowser.installedSnapshot(directory).values().stream().flatMap(List::stream).map(OfficialExtensionBrowser.Local::metadata).filter(Objects::nonNull).distinct().toList();
        List<Release> history=new ArrayList<>();
        for(var item:json(API+"?per_page=100").getAsJsonArray()){
            var release=parseRelease(item.getAsJsonObject());if(release!=null)history.add(release);
        }
        history.sort(Comparator.comparing(Release::published).reversed());
        var pending=new LinkedHashMap<String,String>();
        // Never install a missing adapter or automatically manipulate ambiguous duplicate installs.
        installed.forEach((name,hash)->{
            if(installed.keySet().stream().filter(other->Objects.equals(identity(other),identity(name))).count()!=1)return;
            if(history.stream().flatMap(r->r.assets().values().stream()).anyMatch(a->Objects.equals(identity(a.name()),identity(name))&&hash.equals(a.hash())))pending.put(name,hash);
        });
        var updates=new ArrayList<Update>();
        var expected=new HashMap<String,ExtensionMetadata>();
        for(var release:history){
            if(pending.isEmpty())break;
            // Historical hashes are provenance only. Never downgrade to a release older than the installed artifact's most recent occurrence.
            for(var name:List.copyOf(pending.keySet())){
                String hash=pending.get(name);
                if(release.assets().values().stream().anyMatch(a->Objects.equals(identity(a.name()),identity(name))&&hash.equals(a.hash())))pending.remove(name);
            }
            if(pending.isEmpty())break;
            if(release.assets().containsKey(INDEX)){
                var index=fetchIndex(release,directory);
                for(var name:List.copyOf(pending.keySet())){
                    var candidate=index.get(identity(name));
                    if(candidate==null)continue;
                    if(!newerCompatible(candidate,ExtensionMetadata.read(directory.resolve(name)),ExtensionMetadata.frameVersion())||!automaticDependencySafe(candidate.metadata(),installedMetadata))continue;
                    updates.add(new Update(name,pending.remove(name),candidate.asset()));
                    expected.put(name,candidate.metadata());
                }
            }else{
                // Legacy releases predate metadata; only legacy SNAPSHOT artifacts can be selected without an index.
                for(var name:List.copyOf(pending.keySet())){
                    Asset candidate=byIdentity(release,name);
                    if(candidate==null||!candidate.name().endsWith("-1.0-SNAPSHOT.jar")||ExtensionMetadata.read(directory.resolve(name))!=null)continue;
                    updates.add(new Update(name,pending.remove(name),candidate));
                }
            }
        }
        var staged=new ArrayList<Staged>();
        try{
            for(var update:updates){
                Path file=Files.createTempFile(directory,".official-update-",".tmp");
                try{
                    download(update.asset().url(),file,64L*1024*1024);
                    verify(file,update.asset().hash());
                    if(expected.containsKey(update.name())&&!expected.get(update.name()).equals(ExtensionMetadata.read(file)))throw new IOException("Extension metadata does not match official index: "+update.name());
                    if(compatibleUpdate(directory.resolve(update.name()),file,update.asset()))staged.add(new Staged(update,file));
                    else Files.deleteIfExists(file);
                }catch(Exception error){Files.deleteIfExists(file);throw error;}
            }
            return List.copyOf(staged);
        }catch(Exception error){for(var item:staged)Files.deleteIfExists(item.file());throw error;}
    }

    static boolean canAdopt(Path directory,String name)throws IOException{
        if(!NAMES.contains(name)&&!name.equals("frame-python-formatting-1.0-SNAPSHOT.jar"))return false;
        Path current=directory.resolve(name);
        if(!Files.isRegularFile(current,LinkOption.NOFOLLOW_LINKS)||ExtensionMetadata.read(current)!=null)return false;
        try(var files=Files.list(directory)){
            return files.filter(p->Files.isRegularFile(p,LinkOption.NOFOLLOW_LINKS))
                    .filter(p->Objects.equals(identity(p.getFileName().toString()),identity(name))).count()==1;
        }
    }

    /** Explicit user-approved local legacy replacement; never called by automatic discovery. */
    static Staged adopt(Path directory,String name,String approvedHash)throws Exception{
        if(!canAdopt(directory,name)||!ExtensionHost.digest(directory.resolve(name)).equals(approvedHash))
            throw new IOException("Selected legacy extension changed or is no longer eligible");
        var releases=new ArrayList<Release>();
        for(var item:json(API+"?per_page=100").getAsJsonArray()){
            var release=parseRelease(item.getAsJsonObject());if(release!=null&&release.assets().containsKey(INDEX))releases.add(release);
        }
        releases.sort(Comparator.comparing(Release::published).reversed());
        for(var release:releases){
            var candidate=fetchIndex(release,directory).get(identity(name));
            if(candidate==null||!newerCompatible(candidate,null,ExtensionMetadata.frameVersion()))continue;
            Path staged=Files.createTempFile(directory,".official-adoption-",".tmp");
            try{
                download(candidate.asset().url(),staged,64L*1024*1024);
                verify(staged,candidate.asset().hash());
                if(!candidate.metadata().equals(ExtensionMetadata.read(staged))||
                        !compatibleUpdate(directory.resolve(name),staged,candidate.asset()))throw new IOException("Verified index and JAR metadata do not match");
                return new Staged(new Update(name,approvedHash,candidate.asset()),staged);
            }catch(Exception error){Files.deleteIfExists(staged);throw error;}
        }
        throw new IOException("No compatible indexed official release is published yet");
    }
    static boolean compatibleUpdate(Path old,Path next,Asset asset)throws IOException{return compatibleReplacement(old,next,asset,false);}
    static boolean compatibleReplacement(Path old,Path next,Asset asset,boolean allowRollback)throws IOException{
        String identity=identity(old.getFileName().toString());
        if(identity==null || !identity.equals(identity(asset.name()))
                || !Files.isRegularFile(old,LinkOption.NOFOLLOW_LINKS)
                || !Files.isRegularFile(next,LinkOption.NOFOLLOW_LINKS))return false;
        var previous=ExtensionMetadata.read(old);
        var metadata=ExtensionMetadata.read(next);
        if(metadata==null)return previous==null&&asset.name().endsWith("-1.0-SNAPSHOT.jar");
        if(!metadata.id().equals(identity(asset.name()))||!metadata.id().equals(identity(old.getFileName().toString())))return false;
        if(!metadata.compatible(ExtensionMetadata.frameVersion(),ExtensionMetadata.API))return false;
        return previous==null||previous.id().equals(metadata.id())&&(allowRollback?ExtensionMetadata.compare(metadata.version(),previous.version())!=0:ExtensionMetadata.compare(metadata.version(),previous.version())>0);
    }
    static void verify(Path file,String hash)throws IOException{
        if(!Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS))throw new IOException("Official extension stage is not an ordinary file");
        if(!ExtensionHost.digest(file).equals(hash))throw new IOException("Official extension checksum mismatch");
        ExtensionHost.checkJar(file);
    }

    static Release parseRelease(JsonObject object){
        if(object.get("draft").getAsBoolean()||object.get("prerelease").getAsBoolean())return null;
        String tag=object.get("tag_name").getAsString();
        if(!tag.matches("[a-zA-Z0-9_.-]+")||object.get("published_at").isJsonNull())return null;
        Instant published=Instant.parse(object.get("published_at").getAsString());
        var assets=new LinkedHashMap<String,Asset>();var seenOfficial=new HashSet<String>();
        for(var item:object.getAsJsonArray("assets")){
            var a=item.getAsJsonObject();String name=a.get("name").getAsString();
            if(!officialName(name)&&!name.equals(INDEX))continue;if(!seenOfficial.add(name))throw new IllegalArgumentException("Duplicate official release asset: "+name);if(!a.has("digest")||a.get("digest").isJsonNull())continue;
            String digest=a.get("digest").getAsString(),url=a.get("browser_download_url").getAsString();
            if(!digest.matches("sha256:[0-9a-f]{64}")||!url.equals(REPO+tag+"/"+name))continue;
            if(assets.putIfAbsent(name,new Asset(name,digest.substring(7),URI.create(url)))!=null)throw new IllegalArgumentException("Duplicate official release asset: "+name);
        }
        return new Release(published,Map.copyOf(assets));
    }

    static JsonElement json(String url)throws Exception{
        var response=HTTP.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(25))
                .header("Accept","application/vnd.github+json").header("User-Agent","Frame-Editor").build(),HttpResponse.BodyHandlers.ofInputStream());
        try(var stream=response.body()){
            if(response.statusCode()!=200)throw new IOException("GitHub release lookup: HTTP "+response.statusCode());
            var bytes=stream.readNBytes(16*1024*1024+1);
            if(bytes.length>16*1024*1024)throw new IOException("Release metadata too large");
            return strictJson(java.nio.charset.StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes)).toString());
        }
    }

    private static void download(URI url,Path file,long limit)throws Exception{
        var response=HTTP.send(HttpRequest.newBuilder(url).timeout(Duration.ofSeconds(50)).header("User-Agent","Frame-Editor").build(),HttpResponse.BodyHandlers.ofInputStream());
        try(var stream=response.body();var out=Files.newOutputStream(file,StandardOpenOption.WRITE,StandardOpenOption.TRUNCATE_EXISTING,LinkOption.NOFOLLOW_LINKS)){
            if(response.statusCode()!=200)throw new IOException("Extension download: HTTP "+response.statusCode());
            copyDownload(stream,out,limit,response.headers().firstValueAsLong("Content-Length").orElse(-1));
        }
    }
    static void copyDownload(InputStream stream,OutputStream out,long limit,long expected)throws IOException{
        if(expected>limit)throw new IOException("Extension archive too large");
        long total=0;byte[] buffer=new byte[8192];var meter=ch.framedev.config.DownloadProgress.begin(expected);
        while(true){
            if(Thread.currentThread().isInterrupted())throw new java.io.InterruptedIOException("Extension download cancelled");
            int count=stream.read(buffer);if(count<0)break;total+=count;if(total>limit)throw new IOException("Extension archive too large");out.write(buffer,0,count);meter.update(total);
        }
        if(expected>=0&&total!=expected)throw new IOException("Incomplete extension download: expected "+expected+" bytes, got "+total);
        meter.finish(total);ch.framedev.config.DownloadProgress.phase("Verifying extension checksum...");
    }
}
