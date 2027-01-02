package ch.framedev.ui;

import com.google.gson.*;
import java.io.IOException;
import java.net.URI;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;

/** Display-only persistent snapshots. Only a freshly retrieved official history authorizes a replacement. */
final class OfficialExtensionHistory {
    private static final int CACHE_LIMIT=8*1024*1024;
    private static final Gson GSON=new Gson();
    record Version(OfficialExtensionUpdates.Indexed indexed,String tag,String published,String notes){
        @Override public String toString(){return indexed.metadata().version()+" | "+tag+" | "+published+" | "+(indexed.metadata().compatible(ExtensionMetadata.frameVersion(),ExtensionMetadata.API)?"Compatible":"Incompatible");}
    }
    record Snapshot(List<Version> versions,boolean fresh){
        Snapshot{versions=List.copyOf(versions);}
        boolean contains(String id,String hash){return versions.stream().anyMatch(v->v.indexed().metadata().id().equals(id)&&v.indexed().asset().hash().equals(hash));}
    }
    private record Cached(ExtensionMetadata metadata,String asset,String digest,String url,String tag,String published,String notes){}
    static Snapshot fetch(Path directory,String id)throws Exception{
        if(!OfficialExtensionUpdates.officialName(id+".jar"))throw new IOException("Unknown official identity");
        var raw=OfficialExtensionUpdates.json(OfficialExtensionUpdates.API+"?per_page=100").getAsJsonArray();
        return fetchFromReleases(directory,id,raw,OfficialExtensionUpdates::fetchIndex);
    }
    @FunctionalInterface interface IndexReader{Map<String,OfficialExtensionUpdates.Indexed> read(OfficialExtensionUpdates.Release release,Path directory)throws Exception;}
    static Snapshot fetchFromReleases(Path directory,String id,JsonArray raw,IndexReader reader)throws Exception{
        var versions=new ArrayList<Version>();
        var seen=new HashSet<String>();
        for(var item:raw){
            var object=item.getAsJsonObject();var release=OfficialExtensionUpdates.parseRelease(object);
            if(release==null||!release.assets().containsKey(OfficialExtensionUpdates.INDEX)||release.assets().values().stream().noneMatch(a->id.equals(OfficialExtensionUpdates.identity(a.name()))))continue;
            ch.framedev.config.DownloadProgress.phase("Verifying index for "+object.get("tag_name").getAsString()+"...");
            var entry=reader.read(release,directory).get(id);
            if(entry==null||!seen.add(entry.asset().hash()))continue;
            String notes=object.has("body")&&!object.get("body").isJsonNull()?object.get("body").getAsString():"";
            versions.add(new Version(entry,object.get("tag_name").getAsString(),release.published().toString(),plainNotes(notes)));
        }
        versions.sort(Comparator.comparing((Version v)->v.indexed().metadata().version(),ExtensionMetadata::compare).reversed().thenComparing(Version::published,Comparator.reverseOrder()));
        var result=new Snapshot(versions,true);
        try{saveHistory(directory,id,versions);}catch(IOException ignored){/* Live verified results remain usable. */}
        return result;
    }
    static String plainNotes(String notes){
        String safe=notes.replaceAll("[\\p{Cntrl}&&[^\\n\\t]]"," ").strip();
        return safe.isEmpty()?"No release changelog published.":safe.length()>12000?safe.substring(0,12000)+"\n[Release notes truncated]":safe;
    }
    static void saveCatalog(Path directory,List<OfficialExtensionUpdates.Indexed> entries)throws IOException{
        var versions=new ArrayList<Version>();for(var entry:entries){String url=entry.asset().url().toString();if(!url.startsWith(OfficialExtensionUpdates.REPO))continue;String tag=url.substring(OfficialExtensionUpdates.REPO.length(),url.lastIndexOf('/'));versions.add(new Version(entry,tag,Instant.EPOCH.toString(),"Refresh version history for changelog."));}
        write(directory,"catalog",versions);
    }
    static List<OfficialExtensionUpdates.Indexed> cachedCatalog(Path directory){return read(directory,"catalog").versions().stream().map(Version::indexed).toList();}
    static void saveHistory(Path directory,String id,List<Version> versions)throws IOException{write(directory,"history-"+id,versions);}
    static Snapshot cachedHistory(Path directory,String id){return read(directory,"history-"+id);}
    private static Path cache(Path directory,String key){if(!key.matches("(catalog|history-frame-[a-z0-9-]+)"))throw new IllegalArgumentException("Invalid cache key");return directory.resolve(".official-"+key+".json");}
    private static void write(Path directory,String key,List<Version> versions)throws IOException{
        if(versions.size()>100)throw new IOException("Too many cached entries");
        var rows=versions.stream().map(v->new Cached(v.indexed().metadata(),v.indexed().asset().name(),v.indexed().asset().hash(),v.indexed().asset().url().toString(),v.tag(),v.published(),v.notes())).toList();
        String json=GSON.toJson(rows);if(json.getBytes(java.nio.charset.StandardCharsets.UTF_8).length>CACHE_LIMIT)throw new IOException("Cache too large");
        Path target=cache(directory,key);if(Files.exists(target,LinkOption.NOFOLLOW_LINKS)&&!Files.isRegularFile(target,LinkOption.NOFOLLOW_LINKS))throw new IOException("Cache is not an ordinary file");
        Path stage=Files.createTempFile(directory,".official-cache-",".tmp");
        try{Files.writeString(stage,json);try{Files.move(stage,target,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);}catch(AtomicMoveNotSupportedException e){Files.move(stage,target,StandardCopyOption.REPLACE_EXISTING);}}finally{Files.deleteIfExists(stage);}
    }
    private static Snapshot read(Path directory,String key){
        try{
            Path file=cache(directory,key);if(!Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS)||Files.size(file)>CACHE_LIMIT)return new Snapshot(List.of(),false);
            byte[] bytes;try(var in=Files.newInputStream(file)){bytes=in.readNBytes(CACHE_LIMIT+1);}if(bytes.length>CACHE_LIMIT)return new Snapshot(List.of(),false);
            var raw=JsonParser.parseString(new String(bytes,java.nio.charset.StandardCharsets.UTF_8)).getAsJsonArray();
            if(raw.size()>100)return new Snapshot(List.of(),false);
            var list=new ArrayList<Version>();var seen=new HashSet<String>();
            for(var item:raw){
                var row=GSON.fromJson(item,Cached.class);var m=row.metadata();
                if(!m.id().equals(OfficialExtensionUpdates.identity(row.asset()))||!row.digest().matches("[a-f0-9]{64}")||!row.tag().matches("[a-zA-Z0-9_.-]+")||!row.url().equals(OfficialExtensionUpdates.REPO+row.tag()+"/"+row.asset())||!seen.add(key.equals("catalog")?m.id():row.digest()))throw new IOException("Invalid cache identity");
                if(!key.equals("catalog")&&!key.equals("history-"+m.id()))throw new IOException("Wrong cache identity");
                // Re-run manifest validation, including all ranges and tokens, rather than trusting serialized metadata.
                var p=new Properties();p.setProperty("id",m.id());p.setProperty("version",m.version());p.setProperty("author",m.author());p.setProperty("minFrameVersion",m.minFrameVersion());p.setProperty("maxFrameVersion",m.maxFrameVersion());p.setProperty("minApiVersion",Integer.toString(m.minApiVersion()));p.setProperty("maxApiVersion",Integer.toString(m.maxApiVersion()));p.setProperty("minJavaVersion",Integer.toString(m.minJavaVersion()));
                p.setProperty("platforms",String.join(",",m.platforms()));p.setProperty("architectures",String.join(",",m.architectures()));p.setProperty("category",m.category());p.setProperty("description",m.description());p.setProperty("declaresCapabilities",String.join(",",m.declaredCapabilities()));
                p.setProperty("requiresCapabilities",String.join(",",m.requiredCapabilities().entrySet().stream().map(e->e.getKey()+":"+e.getValue()).toList()));
                for(boolean optional:List.of(false,true))p.setProperty(optional?"optionalDependencies":"dependencies",String.join(";",m.dependencies().stream().filter(d->d.optional()==optional).map(d->d.id()+":"+d.minimum()+":"+d.maximum()).toList()));
                if(!m.equals(ExtensionMetadata.parse(p)))throw new IOException("Invalid cached metadata");
                Instant.parse(row.published());list.add(new Version(new OfficialExtensionUpdates.Indexed(m,new OfficialExtensionUpdates.Asset(row.asset(),row.digest(),URI.create(row.url()))),row.tag(),row.published(),plainNotes(row.notes())));
            }
            return new Snapshot(list,false);
        }catch(IOException|RuntimeException invalid){return new Snapshot(List.of(),false);}
    }
}
