package ch.framedev.update;

import com.google.gson.*;
import java.io.*;
import java.net.URI;
import java.net.http.*;
import java.nio.file.*;
import java.nio.file.attribute.*;
import java.security.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.TimeUnit;
import org.apache.commons.compress.archivers.tar.*;
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream;
import java.util.zip.ZipInputStream;

/** Stable GitHub releases only. Never modifies a checkout or a loose JAR. */
public final class AppUpdater {
    private static final String REPO="https://github.com/frame-dev/Frame-Editor/releases/";
    private static final URI API=URI.create("https://api.github.com/repos/frame-dev/Frame-Editor/releases/latest");
    private static final HttpClient HTTP=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15))
            .followRedirects(HttpClient.Redirect.NORMAL).build();
    private static final long LIMIT=1_500_000_000L;
    public record Version(int major,int minor,int patch,long build) implements Comparable<Version> {
        public static Version parse(String value) {
            var m=java.util.regex.Pattern.compile("^v?(\\d+)\\.(\\d+)\\.(\\d+)(?:-build\\.(\\d+))?$").matcher(value);
            if(!m.matches())throw new IllegalArgumentException("Invalid release tag");
            return new Version(Integer.parseInt(m.group(1)),Integer.parseInt(m.group(2)),Integer.parseInt(m.group(3)),m.group(4)==null?0:Long.parseLong(m.group(4)));
        }
        public int compareTo(Version v){int c=Integer.compare(major,v.major);if(c==0)c=Integer.compare(minor,v.minor);if(c==0)c=Integer.compare(patch,v.patch);return c!=0?c:Long.compare(build,v.build);}
        public String toString(){return major+"."+minor+"."+patch+"-build."+build;}
    }
    public record Release(Version version,String tag,String notes,URI page,URI asset,URI sums,String filename){}
    public record Image(Path root,String launcher,Path runtime,Path jar){}
    public record Staged(Image image,Path directory,Release release){}
    private AppUpdater(){}
    private static Version version(Properties p){return Version.parse(p.getProperty("frame.version")+"-build."+p.getProperty("frame.build","0"));}
    static Version embeddedVersion(Path jar)throws IOException{
        try(var j=new java.util.jar.JarFile(jar.toFile())){var e=j.getJarEntry("META-INF/frame-editor/version.properties");if(e==null)throw new IOException("Update has no embedded release version");
            var p=new Properties();try(var in=j.getInputStream(e)){p.load(in);}return version(p);
        }catch(IllegalArgumentException ex){throw new IOException("Invalid embedded release version",ex);}
    }
    public static Version current() {
        try(var in=AppUpdater.class.getResourceAsStream("/META-INF/frame-editor/version.properties")){
            if(in==null)return null;var p=new Properties();p.load(in);
            return Version.parse(p.getProperty("frame.version")+"-build."+p.getProperty("frame.build","0"));
        }catch(Exception ex){return null;}
    }
    public static String assetName(String os,String arch){
        boolean arm=arch.equals("aarch64")||arch.equals("arm64");
        if(!arm&&!Set.of("amd64","x86_64","x64").contains(arch))return null;
        if(os.startsWith("windows"))return "FrameEditor-Windows-"+(arm?"arm64":"x64")+".zip";
        if(os.startsWith("mac"))return "FrameEditor-macOS-"+(arm?"arm64":"x86_64")+".zip";
        if(os.startsWith("linux"))return "FrameEditor-Linux-"+(arm?"aarch64":"x86_64")+".tar.gz";
        return null;
    }
    public static Optional<Release> latest()throws Exception{
        return parseRelease(new String(fetch(API,2_000_000),java.nio.charset.StandardCharsets.UTF_8),
                assetName(System.getProperty("os.name").toLowerCase(Locale.ROOT),System.getProperty("os.arch").toLowerCase(Locale.ROOT)));
    }
    static Optional<Release> parseRelease(String json,String filename){
        if(filename==null)return Optional.empty();
        JsonObject obj=JsonParser.parseString(json).getAsJsonObject();
        if(obj.get("draft").getAsBoolean()||obj.get("prerelease").getAsBoolean())return Optional.empty();
        String tag=obj.get("tag_name").getAsString(); Version version=Version.parse(tag);
        URI asset=null,sums=null;
        for(var item:obj.getAsJsonArray("assets")){
            var a=item.getAsJsonObject();String name=a.get("name").getAsString();
            if(!name.equals(filename)&&!name.equals("SHA256SUMS.txt"))continue;
            URI expected=URI.create(REPO+"download/"+tag+"/"+name);
            if(!expected.toString().equals(a.get("browser_download_url").getAsString()))continue;
            if(name.equals(filename)){if(asset!=null)return Optional.empty();asset=expected;}
            if(name.equals("SHA256SUMS.txt")){if(sums!=null)return Optional.empty();sums=expected;}
        }
        if(asset==null||sums==null)return Optional.empty();
        String notes=obj.has("body")&&!obj.get("body").isJsonNull()?obj.get("body").getAsString():"";
        return Optional.of(new Release(version,tag,notes,URI.create(REPO+"tag/"+tag),asset,sums,filename));
    }
    private static InputStream request(URI uri)throws IOException,InterruptedException{
        var req=HttpRequest.newBuilder(uri).header("User-Agent","Frame-Editor-Updater").timeout(Duration.ofMinutes(10)).GET().build();
        var response=HTTP.send(req,HttpResponse.BodyHandlers.ofInputStream());
        if(response.statusCode()!=200){response.body().close();throw new IOException("GitHub HTTP "+response.statusCode());}
        if(!"https".equals(response.uri().getScheme())){response.body().close();throw new IOException("Insecure update redirect");}
        return response.body();
    }
    private static byte[] fetch(URI uri,int max)throws Exception{
        try(var in=request(uri)){byte[] result=in.readNBytes(max+1);if(result.length>max)throw new IOException("Update metadata too large");return result;}
    }
    static String checksum(String manifest,String filename)throws IOException{
        String found=null;
        for(String line:manifest.lines().toList()){
            var m=java.util.regex.Pattern.compile("^([a-fA-F0-9]{64})\\s+\\*?(.+)$").matcher(line.strip());
            if(m.matches()&&m.group(2).equals(filename)){
                if(found!=null)throw new IOException("Duplicate checksum");
                found=m.group(1).toLowerCase(Locale.ROOT);
            }
        }
        if(found==null)throw new IOException("Missing published SHA-256");return found;
    }
    public static Optional<Image> installed(){
        try{
            Path jar=Path.of(AppUpdater.class.getProtectionDomain().getCodeSource().getLocation().toURI()).toRealPath();
            Path root;
            if(jar.endsWith("Contents/app/FrameEditor.jar")){
                root=jar.getParent().getParent().getParent();
                if(System.getProperty("os.name").toLowerCase(Locale.ROOT).startsWith("mac")
                        &&root.getFileName().toString().endsWith(".app")&&Files.isRegularFile(root.resolve("Contents/MacOS/Frame Editor"))
                        &&Files.isWritable(root.getParent())&&!root.startsWith(Path.of("/System"))&&!root.startsWith(Path.of("/usr"))&&!root.startsWith(Path.of("/opt")))
                    return Optional.of(image(root,"Contents/MacOS/Frame Editor"));
                return Optional.empty();
            }
            if(jar.endsWith("app/FrameEditor.jar")){
                root=jar.getParent().getParent();
                if(Files.isRegularFile(root.resolve("FrameEditor.exe")))return Optional.of(image(root,"FrameEditor.exe"));
            }
            if(jar.endsWith("lib/app/FrameEditor.jar")){
                root=jar.getParent().getParent().getParent();
                if(Files.isRegularFile(root.resolve("bin/FrameEditor"))&&!root.startsWith(Path.of("/usr"))&&!root.startsWith(Path.of("/opt")))return Optional.of(image(root,"bin/FrameEditor"));
            }
        }catch(Exception ignored){}
        return Optional.empty(); // Protected paths and unrecognized images use manual download.
    }
    private static Image image(Path root,String launcher){
        boolean win=launcher.endsWith(".exe");
        if(launcher.startsWith("Contents/"))return new Image(root,launcher,root.resolve("Contents/runtime/Contents/Home"),root.resolve("Contents/app/FrameEditor.jar"));
        return new Image(root,launcher,root.resolve(win?"runtime":"lib/runtime"),root.resolve(win?"app/FrameEditor.jar":"lib/app/FrameEditor.jar"));
    }
    @FunctionalInterface interface Source {InputStream open(URI uri)throws Exception;}
    public static Staged stage(Release release,Image installed)throws Exception{
        return stage(release,installed,current(),AppUpdater::request);
    }
    /** Transport boundary for deterministic full-package verification; production always uses the official HTTPS source. */
    static Staged stage(Release release,Image installed,Version local,Source source)throws Exception{
        if(local==null||release.version().compareTo(local)<=0)throw new IOException("Update is not newer than this installation");
        String expectedName=assetName(System.getProperty("os.name").toLowerCase(Locale.ROOT),System.getProperty("os.arch").toLowerCase(Locale.ROOT));
        if(expectedName==null||!expectedName.equals(release.filename())||!Version.parse(release.tag()).equals(release.version())
                ||!URI.create(REPO+"download/"+release.tag()+"/"+expectedName).equals(release.asset())
                ||!URI.create(REPO+"download/"+release.tag()+"/SHA256SUMS.txt").equals(release.sums()))
            throw new IOException("Release metadata does not match the supported official package");
        String expectedLauncher=expectedName.startsWith("FrameEditor-Windows")?"FrameEditor.exe":expectedName.startsWith("FrameEditor-macOS")?"Contents/MacOS/Frame Editor":"bin/FrameEditor";
        if(!installed.launcher().equals(expectedLauncher)||!image(installed.root(),expectedLauncher).equals(installed)
                ||!Files.isDirectory(installed.root(),LinkOption.NOFOLLOW_LINKS)||!Files.isRegularFile(installed.jar(),LinkOption.NOFOLLOW_LINKS)
                ||!Files.isRegularFile(installed.root().resolve(expectedLauncher),LinkOption.NOFOLLOW_LINKS)
                ||!embeddedVersion(installed.jar()).equals(local))
            throw new IOException("The installed image does not match the current Frame Editor version");
        if(!Files.isWritable(installed.root().getParent()))throw new IOException("Installation folder is not writable; download manually.");
        Path dir=Files.createTempDirectory(installed.root().getParent(),".frame-update-");
        Files.writeString(dir.resolve("frame-update-owner"),installed.root().toString(),StandardOpenOption.CREATE_NEW);
        try {
        Path archive=dir.resolve(release.filename());
        String expected;
        try(var in=source.open(release.sums())){
            byte[] manifest=in.readNBytes(1_000_001);if(manifest.length>1_000_000)throw new IOException("Update checksum manifest too large");
            expected=checksum(new String(manifest,java.nio.charset.StandardCharsets.UTF_8),release.filename());
        }
        var hash=MessageDigest.getInstance("SHA-256");long bytes=0;
        try(var in=source.open(release.asset());var out=Files.newOutputStream(archive,StandardOpenOption.CREATE_NEW)){
            byte[] buf=new byte[65536];for(int n;(n=in.read(buf))!=-1;){if(Thread.currentThread().isInterrupted())throw new InterruptedException();bytes+=n;if(bytes>LIMIT)throw new IOException("Update exceeds size limit");hash.update(buf,0,n);out.write(buf,0,n);}
        }
        if(!HexFormat.of().formatHex(hash.digest()).equals(expected))throw new IOException("Update checksum mismatch; no installation changed.");
        boolean mac=installed.launcher().startsWith("Contents/");
        if(mac)unpackMac(archive,dir);else unpack(archive,dir,release.filename().endsWith(".tar.gz"));
        Image next=image(dir.resolve(mac?"Frame Editor.app":"FrameEditor"),installed.launcher());
        if(!Files.isRegularFile(next.root().resolve(next.launcher()))||!Files.isRegularFile(next.jar()))throw new IOException("Incomplete application package");
        if(!embeddedVersion(next.jar()).equals(release.version()))throw new IOException("Package version does not match release tag");
        if(mac)verifyMac(next.root());
        Path java=next.runtime().resolve("bin/"+(installed.launcher().endsWith(".exe")?"java.exe":"java"));
        Process selftest=new ProcessBuilder(java.toString(),"-Djava.awt.headless=true","-jar",next.jar().toString(),"--self-test")
                .redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start();
        try{if(!selftest.waitFor(60,TimeUnit.SECONDS)||selftest.exitValue()!=0)throw new IOException("New image self-test failed");}
        finally{if(selftest.isAlive())selftest.destroyForcibly();}
        // Keep a separate helper runtime so Windows can rename both the old and new images.
        Path helper=dir.resolve("helper"),runtime=helper.resolve("runtime");
        if(mac){Files.createDirectories(helper);runTool(List.of("/usr/bin/ditto",installed.runtime().toString(),runtime.toString()),180);}else copyRuntime(installed.runtime(),runtime);
        Path cls=helper.resolve("classes/ch/framedev/update");Files.createDirectories(cls);
        for(String name:List.of("UpdateInstaller.class","UpdateInstaller$1.class")){
            try(var in=AppUpdater.class.getResourceAsStream(name)){if(in==null)throw new IOException("Missing update helper");Files.copy(in,cls.resolve(name));}
        }
        Files.writeString(dir.resolve("release-notes.txt"),release.notes());
        Files.writeString(dir.resolve("release-tag.txt"),release.tag());
        return new Staged(installed,dir,release);
        }catch(Exception ex){
            try{Files.writeString(dir.resolve("complete"),"staging failed");deleteOwnedStage(installed,dir);}
            catch(Exception cleanup){ex.addSuppressed(cleanup);}
            throw ex;
        }
    }
    static void unpackMac(Path archive,Path destination)throws Exception{
        Path bundle=destination.resolve("Frame Editor.app");
        Set<Path> entries=new HashSet<>(),links=new HashSet<>(); Map<Path,Path> targets=new HashMap<>();
        long total=0;
        try(var zip=org.apache.commons.compress.archivers.zip.ZipFile.builder().setPath(archive).get()){
            var all=zip.getEntries();
            while(all.hasMoreElements()){
                var entry=all.nextElement();
                String name=entry.getName();
                if(name.contains("\\")||name.contains(":")||name.startsWith("/")||Arrays.asList(name.split("/")).contains(".."))
                    throw new IOException("Unsafe macOS archive path");
                boolean metadata=name.equals("__MACOSX/")||name.equals("__MACOSX/Frame Editor.app")||name.equals("__MACOSX/._Frame Editor.app")
                        ||name.startsWith("__MACOSX/Frame Editor.app/");
                if(!(metadata||name.equals("Frame Editor.app")||name.startsWith("Frame Editor.app/")))
                    throw new IOException("Unexpected macOS archive entry");
                Path path=destination.resolve(name).normalize();
                if(!path.startsWith(destination)||!entries.add(path)||entries.size()>100_000||entry.getSize()<0)
                    throw new IOException("Unsafe macOS archive entry");
                total=Math.addExact(total,entry.getSize());if(total>LIMIT*2)throw new IOException("Expanded archive exceeds size limit");
                if(entry.isUnixSymlink()){
                    if(metadata||entry.getSize()>4096)throw new IOException("Unsafe macOS archive link");
                    String link=zip.getUnixSymlink(entry);if(link==null||link.contains("\\")||link.contains(":"))throw new IOException("Invalid archive link");
                    Path target=Path.of(link);
                    if(target.isAbsolute()||!path.getParent().resolve(target).normalize().startsWith(bundle))throw new IOException("Archive link escapes app bundle");
                    links.add(path);targets.put(path,target);
                }else{
                    int type=entry.getUnixMode()&0170000;
                    if(type!=0&&type!=0100000&&type!=0040000)throw new IOException("Unsupported macOS archive entry type");
                }
            }
        }
        for(Path path:entries)for(Path ancestor=path.getParent();ancestor!=null&&ancestor.startsWith(destination);ancestor=ancestor.getParent())
            if(links.contains(ancestor))throw new IOException("Archive entry traverses a symbolic link");
        for(var link:targets.entrySet()){
            Path cursor=link.getKey().getParent();int part=0;
            for(Path component:link.getValue()){part++;if(component.toString().equals(".."))cursor=cursor.getParent();else cursor=cursor.resolve(component);
                if(cursor==null||!cursor.startsWith(bundle)||part<link.getValue().getNameCount()&&links.contains(cursor))throw new IOException("Archive link traverses an unsafe path");}
        }
        // ditto restores resource forks, executable modes and signed bundle structure.
        runTool(List.of("/usr/bin/ditto","-x","-k",archive.toString(),destination.toString()),180);
        if(!Files.isDirectory(bundle,LinkOption.NOFOLLOW_LINKS))throw new IOException("Missing extracted macOS app");
        Path real=bundle.toRealPath();
        try(var paths=Files.walk(bundle)){
            for(Path p:paths.toList())if(Files.isSymbolicLink(p)&&!p.toRealPath().startsWith(real))
                throw new IOException("App bundle contains an escaping symbolic link");
        }
        verifyMac(bundle);
    }
    static void verifyMac(Path bundle)throws Exception{
        runTool(List.of("/usr/bin/codesign","--verify","--deep","--strict",bundle.toString()),60);
    }
    private static void runTool(List<String> command,int seconds)throws Exception{
        Process p=new ProcessBuilder(command).redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start();
        try{if(!p.waitFor(seconds,TimeUnit.SECONDS)||p.exitValue()!=0)throw new IOException(command.getFirst()+" failed; use manual update");}
        finally{if(p.isAlive())p.destroyForcibly();}
    }

    static void unpack(Path archive,Path destination,boolean tar)throws IOException{
        long[] total={0}; Set<Path> seen=new HashSet<>();
        if(tar)try(var in=new TarArchiveInputStream(new GzipCompressorInputStream(Files.newInputStream(archive)))){
            for(TarArchiveEntry entry;(entry=in.getNextEntry())!=null;){
                if(!entry.isFile()&&!entry.isDirectory())throw new IOException("Unsupported archive link or special file; use manual update");
                extract(in,destination,entry.getName(),entry.isDirectory(),entry.getMode(),seen,total);
            }
        }else try(var in=new ZipInputStream(Files.newInputStream(archive))){
            for(java.util.zip.ZipEntry entry;(entry=in.getNextEntry())!=null;){
                extract(in,destination,entry.getName(),entry.isDirectory(),0,seen,total);in.closeEntry();
            }
        }
    }
    private static void extract(InputStream in,Path dest,String name,boolean directory,int mode,Set<Path> seen,long[] total)throws IOException{
        if(name.contains("\\")||name.contains(":")||Arrays.asList(name.split("/")).contains("..")||name.startsWith("/")||!name.startsWith("FrameEditor/"))throw new IOException("Unexpected application archive path");
        Path path=dest.resolve(name).normalize();if(!path.startsWith(dest.resolve("FrameEditor"))||!seen.add(path)||seen.size()>100_000)throw new IOException("Unsafe archive entry");
        if(directory)Files.createDirectories(path);else{
            Files.createDirectories(path.getParent());
            try(var out=Files.newOutputStream(path,StandardOpenOption.CREATE_NEW)){byte[] buf=new byte[65536];for(int n;(n=in.read(buf))!=-1;){total[0]+=n;if(total[0]>LIMIT*2)throw new IOException("Expanded archive exceeds size limit");out.write(buf,0,n);}}
        }
        if(mode!=0&&!directory)try{var perms=Files.getPosixFilePermissions(path);if((mode&0111)!=0){perms.add(PosixFilePermission.OWNER_EXECUTE);if((mode&0010)!=0)perms.add(PosixFilePermission.GROUP_EXECUTE);if((mode&0001)!=0)perms.add(PosixFilePermission.OTHERS_EXECUTE);Files.setPosixFilePermissions(path,perms);}}catch(UnsupportedOperationException ignored){}
    }
    private static void copyRuntime(Path root,Path dest)throws IOException{
        Files.walkFileTree(root,new SimpleFileVisitor<>(){
            @Override public FileVisitResult preVisitDirectory(Path d,BasicFileAttributes a)throws IOException{Files.createDirectories(dest.resolve(root.relativize(d)));return FileVisitResult.CONTINUE;}
            @Override public FileVisitResult visitFile(Path p,BasicFileAttributes a)throws IOException{
                if(a.isSymbolicLink()||!a.isRegularFile())throw new IOException("Runtime contains unsupported links; use manual update");
                Files.copy(p,dest.resolve(root.relativize(p)),StandardCopyOption.COPY_ATTRIBUTES);return FileVisitResult.CONTINUE;
            }
        });
    }
    public static void restart(Staged staged,Runnable close,java.util.function.BooleanSupplier closed)throws Exception{
        Path stage=staged.directory();Image image=staged.image();
        Path java=stage.resolve("helper/runtime/bin/"+(image.launcher().endsWith(".exe")?"java.exe":"java"));
        long parent=ProcessHandle.current().parent().filter(p->p.info().command().map(c->c.startsWith(image.root().toString())).orElse(false)).map(ProcessHandle::pid).orElse(0L);
        Process helper=new ProcessBuilder(java.toString(),"-cp",stage.resolve("helper/classes").toString(),UpdateInstaller.class.getName(),
                image.root().toString(),stage.toString(),Long.toString(ProcessHandle.current().pid()),Long.toString(parent),image.launcher())
                .directory(stage.toFile()).redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start();
        try{
            close.run();
            if(closed.getAsBoolean()){Files.writeString(stage.resolve("proceed"),"yes",StandardOpenOption.CREATE_NEW);System.exit(0);}
        }finally{
            // If the user declines closing or a callback fails, the helper must not wait
            // indefinitely for a proceed marker and must never replace the current image.
            if(!Files.exists(stage.resolve("proceed"),LinkOption.NOFOLLOW_LINKS)){
                Files.writeString(stage.resolve("cancel"),"cancelled",StandardOpenOption.CREATE_NEW);
                helper.onExit().thenRunAsync(()->{try{deleteOwnedStage(image,stage);}catch(IOException ignored){}});
            }
        }
    }
    public static void discard(Staged staged){
        try{
            Path directory=staged.directory();
            if(ownsStage(staged.image(),directory)){
                Files.writeString(directory.resolve("complete"),"cancelled");deleteOwnedStage(staged.image(),directory);
            }
        }catch(IOException ignored){}
    }
    public static void cleanupCompleted(){
        var image=installed().orElse(null);if(image==null)return;
        try(var dirs=Files.newDirectoryStream(image.root().getParent(),".frame-update-*")){
            for(Path dir:dirs)try{deleteOwnedStage(image,dir);}catch(IOException ignored){}
        }catch(IOException ignored){}
    }
    private static boolean ownsStage(Image image,Path dir)throws IOException{
        Path absolute=dir.toAbsolutePath().normalize(),root=image.root().toAbsolutePath().normalize();
        if(absolute.getParent()==null||!absolute.getParent().equals(root.getParent())||!absolute.getFileName().toString().startsWith(".frame-update-")
                ||!Files.isDirectory(absolute,LinkOption.NOFOLLOW_LINKS))return false;
        Path owner=absolute.resolve("frame-update-owner");
        return Files.isRegularFile(owner,LinkOption.NOFOLLOW_LINKS)&&Files.readString(owner).equals(image.root().toString());
    }
    private static void deleteOwnedStage(Image image,Path dir)throws IOException{
        if(!ownsStage(image,dir)||!Files.isRegularFile(dir.resolve("complete"),LinkOption.NOFOLLOW_LINKS))return;
        Path owner=dir.resolve("frame-update-owner"),done=dir.resolve("complete");
        try(var children=Files.newDirectoryStream(dir)){
            for(Path child:children)if(!child.equals(owner)&&!child.equals(done))deleteStageChild(child,dir);
        }
        Files.deleteIfExists(done);Files.deleteIfExists(owner);Files.deleteIfExists(dir);
    }
    private static void deleteStageChild(Path child,Path dir)throws IOException{
        if(!child.normalize().startsWith(dir)||child.equals(dir))throw new IOException("Unsafe staging cleanup");
        Files.walkFileTree(child,new SimpleFileVisitor<>(){
            @Override public FileVisitResult visitFile(Path file,BasicFileAttributes attrs)throws IOException{Files.delete(file);return FileVisitResult.CONTINUE;}
            @Override public FileVisitResult postVisitDirectory(Path folder,IOException error)throws IOException{if(error!=null)throw error;Files.delete(folder);return FileVisitResult.CONTINUE;}
        });
    }
    private static boolean validHealthStage(Image image,Version version,Path marker)throws IOException{
        if(image==null||version==null||marker.getParent()==null||marker.getFileName()==null||!marker.getFileName().toString().equals("healthy"))return false;
        Path stage=marker.toAbsolutePath().normalize().getParent();Path tag=stage.resolve("release-tag.txt");
        return ownsStage(image,stage)&&Files.isRegularFile(tag,LinkOption.NOFOLLOW_LINKS)
                &&Version.parse(Files.readString(tag).strip()).equals(version);
    }
    /** Notes are only read from the verified transaction which confirmed this exact embedded build. */
    public static Optional<String> startupNotes(){
        String value=System.getenv("FRAME_UPDATE_HEALTH");if(value==null)return Optional.empty();
        try{return startupNotes(installed().orElse(null),current(),Path.of(value));}
        catch(Exception ignored){return Optional.empty();}
    }
    static Optional<String> startupNotes(Image image,Version version,Path marker)throws IOException{
        if(!validHealthStage(image,version,marker)||!Files.isRegularFile(marker,LinkOption.NOFOLLOW_LINKS))return Optional.empty();
        Path notes=marker.toAbsolutePath().normalize().getParent().resolve("release-notes.txt");
        if(!Files.isRegularFile(notes,LinkOption.NOFOLLOW_LINKS)||Files.size(notes)>2_000_000)return Optional.empty();
        try(var in=Files.newInputStream(notes)){byte[] bytes=in.readNBytes(2_000_001);return bytes.length>2_000_000?Optional.empty():Optional.of(new String(bytes,java.nio.charset.StandardCharsets.UTF_8));}
    }
    public static void markHealthy(){
        String value=System.getenv("FRAME_UPDATE_HEALTH");if(value==null)return;
        try{Path marker=Path.of(value).toAbsolutePath().normalize();
            if(validHealthStage(installed().orElse(null),current(),marker)&&!Files.exists(marker,LinkOption.NOFOLLOW_LINKS))
                Files.writeString(marker,"healthy",StandardOpenOption.CREATE_NEW);
        }catch(Exception ignored){}
    }
}
