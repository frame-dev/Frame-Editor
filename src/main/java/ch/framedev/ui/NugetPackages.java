package ch.framedev.ui;

import ch.framedev.config.Platform;
import ch.framedev.config.Runners;
import com.google.gson.*;
import java.io.*;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;
import javax.xml.parsers.DocumentBuilderFactory;

/** Explicit, bounded .NET SDK operations; never reads credential configuration or executes a shell. */
final class NugetPackages {
    private NugetPackages(){}
    record Package(String id,String version){public String toString(){return id+"  "+version;}}
    record Project(Path path,String digest,List<Package> references,boolean central){Project{references=List.copyOf(references);}}
    enum Operation{ADD,UPDATE,REMOVE,RESTORE}
    static final String PUBLIC_SOURCE="https://api.nuget.org/v3/index.json";
    private static final int LIMIT=2*1024*1024;
    private static final Set<String> SKIP=Set.of(".git",".idea",".vs","bin","obj","node_modules","target","build");
    static List<Path> projects(Path root)throws IOException{
        Path real=root.toRealPath();var result=new ArrayList<Path>();int[] visited={0};
        Files.walkFileTree(real,EnumSet.noneOf(FileVisitOption.class),16,new SimpleFileVisitor<>(){
            @Override public FileVisitResult preVisitDirectory(Path dir,BasicFileAttributes attrs){
                if(++visited[0]>15000||result.size()>=256)return FileVisitResult.TERMINATE;
                return !dir.equals(real)&&SKIP.contains(dir.getFileName().toString().toLowerCase(Locale.ROOT))?FileVisitResult.SKIP_SUBTREE:FileVisitResult.CONTINUE;
            }
            @Override public FileVisitResult visitFile(Path file,BasicFileAttributes attrs){
                if(++visited[0]>15000||result.size()>=256)return FileVisitResult.TERMINATE;
                if(attrs.isRegularFile()&&file.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".csproj"))result.add(file);
                return FileVisitResult.CONTINUE;
            }
            @Override public FileVisitResult visitFileFailed(Path file,IOException error){return FileVisitResult.CONTINUE;}
        });
        result.sort(Comparator.comparing(Path::toString,String.CASE_INSENSITIVE_ORDER));return List.copyOf(result);
    }
    static Path selected(Path root,Path path)throws IOException{
        Path real=root.toRealPath(),candidate=path.toAbsolutePath().normalize();
        if(Files.isSymbolicLink(candidate)||!Files.isRegularFile(candidate,LinkOption.NOFOLLOW_LINKS)
                ||!candidate.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".csproj")
                ||!candidate.toRealPath().startsWith(real))throw new IOException("Select a real .csproj in this workspace");
        return candidate.toRealPath();
    }
    static Project inspect(Path root,Path path)throws Exception{
        Path file=selected(root,path);
        if(Files.size(file)>LIMIT)throw new IOException("Project XML exceeds review limit");
        byte[] bytes=Files.readAllBytes(file);if(bytes.length>LIMIT)throw new IOException("Project XML exceeds review limit");
        var xml=DocumentBuilderFactory.newInstance();xml.setFeature("http://apache.org/xml/features/disallow-doctype-decl",true);
        xml.setFeature("http://xml.org/sax/features/external-general-entities",false);xml.setFeature("http://xml.org/sax/features/external-parameter-entities",false);
        xml.setAttribute(javax.xml.XMLConstants.ACCESS_EXTERNAL_DTD,"");xml.setAttribute(javax.xml.XMLConstants.ACCESS_EXTERNAL_SCHEMA,"");
        var document=xml.newDocumentBuilder().parse(new ByteArrayInputStream(bytes));
        var refs=new ArrayList<Package>();var nodes=document.getElementsByTagName("PackageReference");
        for(int i=0;i<nodes.getLength();i++){
            var element=(org.w3c.dom.Element)nodes.item(i);String id=element.getAttribute("Include");if(id.isBlank())continue;
            String version=element.getAttribute("Version");if(version.isBlank()){var versions=element.getElementsByTagName("Version");if(versions.getLength()>0)version=versions.item(0).getTextContent();}
            refs.add(new Package(id,version.isBlank()?"(inherited)":version));
        }
        boolean central=false;for(Path dir=file.getParent();dir!=null;dir=dir.getParent())if(Files.exists(dir.resolve("Directory.Packages.props"))){central=true;break;}
        var settings=document.getElementsByTagName("ManagePackageVersionsCentrally");
        for(int i=0;i<settings.getLength();i++)if(settings.item(i).getTextContent().strip().equalsIgnoreCase("true"))central=true;
        return new Project(file,HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)),refs,central);
    }
    static void verify(Path root,Project expected)throws Exception{
        var current=inspect(root,expected.path());if(!expected.equals(current))throw new IOException("Project changed since review. Reload the project and review again.");
    }
    static String packageId(String id)throws IOException{
        if(id==null||!id.matches("[A-Za-z0-9][A-Za-z0-9_.-]{0,99}"))throw new IOException("Enter a NuGet package ID, not a command");return id;
    }
    static String version(String version)throws IOException{
        if(version==null||!version.matches("[0-9]+(?:\\.[0-9]+){1,3}(?:-[0-9A-Za-z.-]+)?(?:\\+[0-9A-Za-z.-]+)?")||version.length()>100)
            throw new IOException("Select an explicit package version (no wildcard or range)");return version;
    }
    static String source(String value)throws IOException{
        value=Objects.requireNonNullElse(value,"").strip();if(value.isBlank())return "";
        if(value.length()>1024)throw new IOException("Source is too long");
        if(value.startsWith("https://")){
            try{URI uri=URI.create(value);if(uri.getHost()==null||uri.getUserInfo()!=null||uri.getRawQuery()!=null||uri.getRawFragment()!=null)throw new IllegalArgumentException();return uri.toString();}
            catch(IllegalArgumentException ex){throw new IOException("Enter an HTTPS NuGet source without credentials, query or fragment");}
        }
        try{Path path=Path.of(value);if(path.isAbsolute()&&Files.isDirectory(path))return path.toRealPath().toString();}
        catch(RuntimeException ignored){}
        throw new IOException("Choose an HTTPS NuGet endpoint or existing absolute local feed folder");
    }
    static List<String> searchCommand(Path dotnet,String query,String feed,boolean exact)throws IOException{
        query=packageId(query.strip());String source=source(feed);if(source.isBlank())throw new IOException("Enter an explicit source for search");
        var command=new ArrayList<>(List.of(dotnet.toString(),"package","search",query,"--source",source,"--format","json","--take","50"));
        if(exact)command.add("--exact-match");return List.copyOf(command);
    }
    static List<Package> parseSearch(String output)throws IOException{
        try{
            var result=new ArrayList<Package>();boolean exact=true;var json=JsonParser.parseString(output.strip()).getAsJsonObject();
            if(json.has("problems")&&!json.getAsJsonArray("problems").isEmpty())throw new IOException("NuGet source returned problems; check source availability and authentication");
            for(var group:json.getAsJsonArray("searchResult"))for(var item:group.getAsJsonObject().getAsJsonArray("packages")){
                var obj=item.getAsJsonObject();var itemVersion=obj.get("version");if(itemVersion==null){exact=false;itemVersion=obj.get("latestVersion");}
                var pkg=new Package(packageId(obj.get("id").getAsString()),version(itemVersion.getAsString()));
                if(!result.contains(pkg))result.add(pkg);if(result.size()>=500)return List.copyOf(exact?result.reversed():result);
            }
            return List.copyOf(exact?result.reversed():result);
        }catch(JsonParseException|IllegalStateException|NullPointerException ex){throw new IOException("NuGet search did not supply supported JSON; use a compatible .NET SDK",ex);}
    }
    static List<String> editCommand(Path dotnet,Project project,Operation operation,String id,String requestedVersion)throws IOException{
        if(operation==Operation.RESTORE)throw new IOException("Restore is a separate command");
        if(project.central())throw new IOException("Central package management detected. Edit the central versions explicitly; this manager will not change shared files.");
        id=packageId(id);String checkedId=id;
        long matches=project.references().stream().filter(p->p.id().equalsIgnoreCase(checkedId)).count();
        if(operation==Operation.ADD&&matches!=0)throw new IOException("Package already exists. Choose Update.");
        if(operation!=Operation.ADD&&matches!=1)throw new IOException("Select exactly one direct PackageReference to update or remove");
        if(operation==Operation.REMOVE)return List.of(dotnet.toString(),"remove",project.path().toString(),"package",id);
        return List.of(dotnet.toString(),"add",project.path().toString(),"package",id,"--version",version(requestedVersion),"--no-restore");
    }
    static List<String> restoreCommand(Path dotnet,Project project,String feed,boolean offline)throws IOException{
        var result=new ArrayList<>(List.of(dotnet.toString(),"restore",project.path().toString()));
        String source=source(feed);if(!source.isBlank())result.addAll(List.of("--source",source));
        if(offline){
            if(source.isBlank()||source.startsWith("https://"))throw new IOException("Offline restore requires an explicit local feed folder; no online sources will be queried");
            result.addAll(List.of("--ignore-failed-sources","-p:NuGetAudit=false"));
        }
        return List.copyOf(result);
    }
    static Path sdk()throws IOException{
        try{return Runners.executable("dotnet");}catch(IOException ex){
            if(!ch.framedev.config.Yaml.read(ch.framedev.config.Yaml.HOME.resolve("executables.yml")).data().containsKey("dotnet")){
                Path managed=ch.framedev.config.ManagedToolchainServers.existingDotnetSdk();if(managed!=null)return managed;
            }
            throw new IOException("Install a compatible .NET SDK, then configure dotnet under executable settings",ex);
        }
    }
    private static CompletableFuture<String> readBounded(InputStream stream){
        var reader=new CompletableFuture<String>();Thread.startVirtualThread(()->{
            try(var input=stream;var output=new ByteArrayOutputStream()){
                byte[] buffer=new byte[8192];for(int n;(n=input.read(buffer))!=-1;){if(output.size()+n>LIMIT)throw new IOException("NuGet output exceeded its safety limit");output.write(buffer,0,n);}
                reader.complete(output.toString(StandardCharsets.UTF_8));
            }catch(Exception ex){reader.completeExceptionally(ex);}
        });return reader;
    }
    static String run(Path directory,List<String> command,Map<String,String> environment,BooleanSupplier cancel)throws Exception{
        if(cancel.getAsBoolean())throw new InterruptedException("Cancelled");
        var builder=Platform.process(command).directory(directory.toFile()).redirectErrorStream(false);
        builder.environment().put("DOTNET_CLI_TELEMETRY_OPTOUT","1");builder.environment().put("DOTNET_NOLOGO","1");builder.environment().put("DOTNET_CLI_WORKLOAD_UPDATE_NOTIFY_DISABLE","true");builder.environment().putAll(environment);
        Process process=builder.start();var tree=new OwnedProcessTree(process);
        // SDK workload warnings can be printed to stderr even when stdout is valid JSON.
        // Drain both streams separately and boundedly; never expose raw credential-bearing stderr.
        var reader=readBounded(process.getInputStream());var errors=readBounded(process.getErrorStream());
        long deadline=System.nanoTime()+TimeUnit.MINUTES.toNanos(5);
        try{
            while(!process.waitFor(100,TimeUnit.MILLISECONDS)){
                if(cancel.getAsBoolean())throw new InterruptedException("Cancelled");
                if(reader.isCompletedExceptionally())reader.get();if(errors.isCompletedExceptionally())errors.get();
                if(System.nanoTime()>deadline)throw new IOException("NuGet operation timed out");
            }
            if(cancel.getAsBoolean())throw new InterruptedException("Cancelled");
            String output=reader.get(5,TimeUnit.SECONDS);errors.get(5,TimeUnit.SECONDS);
            if(process.exitValue()!=0)throw new IOException("dotnet exited with code "+process.exitValue()+". Check SDK, feed authentication, connectivity and target framework. External changes may remain; inspect the project before retrying.");
            return output;
        }finally{if(tree.hasLiveProcesses())tree.stop();tree.close();}
    }
}
