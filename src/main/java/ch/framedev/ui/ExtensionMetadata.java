package ch.framedev.ui;

import java.io.IOException;
import java.nio.file.Path;
import java.util.*;
import java.util.jar.JarFile;

/** Manifest read before executing any extension class. Missing metadata denotes a legacy API-1 jar. */
record ExtensionMetadata(String id,String version,String author,String minFrameVersion,String maxFrameVersion,int minApiVersion,int maxApiVersion, Set<String> platforms, Set<String> architectures, int minJavaVersion, Map<String,Integer> requiredCapabilities, Set<String> declaredCapabilities, String category, String description, List<Dependency> dependencies) {
    ExtensionMetadata(String id,String version,String author,String minFrameVersion,String maxFrameVersion,int minApiVersion,int maxApiVersion){
        this(id,version,author,minFrameVersion,maxFrameVersion,minApiVersion,maxApiVersion,Set.of(),Set.of(),0,Map.of(),Set.of(),"","",List.of());
    }
    ExtensionMetadata {
        platforms=Set.copyOf(platforms);architectures=Set.copyOf(architectures);
        requiredCapabilities=Map.copyOf(requiredCapabilities);declaredCapabilities=Set.copyOf(declaredCapabilities);
        dependencies=List.copyOf(dependencies);
    }
    record Dependency(String id,String minimum,String maximum,boolean optional){
        boolean accepts(String version){return compare(version,minimum)>=0&&compare(version,maximum)<0;}
        String range(){return id+" "+minimum+" to < "+maximum;}
    }
    private static List<Dependency> dependencies(Properties props,String owner){
        var result=new ArrayList<Dependency>();var ids=new HashSet<String>();
        for(String key:List.of("dependencies","optionalDependencies")){
            String raw=props.getProperty(key,"").strip();if(raw.isEmpty())continue;
            for(String item:raw.split(";",-1)){
                String token=item.strip();String[] parts=token.split(":",-1);
                if(parts.length!=3||!parts[0].matches("[a-zA-Z0-9][a-zA-Z0-9_.-]{0,127}")||parts[0].equals(owner)||!ids.add(parts[0])||ids.size()>64)
                    throw new IllegalArgumentException("Invalid, self-referencing or duplicate "+key+": "+token+"; expected id:minVersion:maxExclusiveVersion");
                if(compare(parts[1],parts[2])>=0)throw new IllegalArgumentException("Invalid dependency version range: "+token);
                result.add(new Dependency(parts[0],parts[1],parts[2],key.equals("optionalDependencies")));
            }
        }
        return List.copyOf(result);
    }
    private static String category(Properties props){
        String value=props.getProperty("category","").strip();
        if(!value.isEmpty()&&!Set.of("languages","web","config","ai","formatting","tools","other").contains(value))throw new IllegalArgumentException("Invalid catalog category");
        return value;
    }
    private static String description(Properties props){
        String value=props.getProperty("description","").strip();
        if(value.length()>500||value.chars().anyMatch(Character::isISOControl))throw new IllegalArgumentException("Invalid catalog description");
        return value;
    }
    private static Set<String> tokens(Properties p,String key,String pattern){
        String raw=p.getProperty(key,"").strip();if(raw.isEmpty())return Set.of();
        var result=new LinkedHashSet<String>();
        for(String item:raw.split(",",-1)){
            String token=item.strip();
            if(!token.matches(pattern)||!result.add(token)||result.size()>64)throw new IllegalArgumentException("Invalid "+key);
        }
        return Set.copyOf(result);
    }
    private static Map<String,Integer> required(Properties props){
        var result=new LinkedHashMap<String,Integer>();
        for(String token:tokens(props,"requiresCapabilities","[a-z][a-z0-9-]*(\\.[a-z][a-z0-9-]*)+:[1-9][0-9]{0,8}")){
            int split=token.lastIndexOf(':');
            if(result.putIfAbsent(token.substring(0,split),Integer.parseInt(token.substring(split+1)))!=null)
                throw new IllegalArgumentException("Duplicate required capability");
        }
        return Map.copyOf(result);
    }
    Optional<String> prerequisiteFailure(String os,String arch,int javaVersion,ch.framedev.extensions.ExtensionCapabilities host){
        if(!platforms.isEmpty()&&!platforms.contains(os))return Optional.of("Requires platform "+platforms);
        if(!architectures.isEmpty()&&!architectures.contains(arch))return Optional.of("Requires architecture "+architectures);
        if(javaVersion<minJavaVersion)return Optional.of("Requires Java "+minJavaVersion+" or newer");
        for(var item:requiredCapabilities.entrySet())if(!host.supports(item.getKey(),item.getValue()))
            return Optional.of("Requires host capability "+item.getKey()+" revision "+item.getValue());
        return Optional.empty();
    }
    Optional<String> prerequisiteFailure(){
        String os=System.getProperty("os.name","").toLowerCase(Locale.ROOT);
        os=os.contains("win")?"windows":os.contains("mac")?"macos":os.contains("linux")?"linux":"other";
        String arch=System.getProperty("os.arch","").toLowerCase(Locale.ROOT);
        arch=switch(arch){case "amd64","x86_64"->"x86_64";case "aarch64","arm64"->"aarch64";default->arch;};
        return prerequisiteFailure(os,arch,Runtime.version().feature(),ExtensionHostCapabilities.CURRENT);
    }
    static final int API=1;
    static final String RESOURCE="META-INF/frame-editor/extension.properties";
    static String frameVersion() {
        var p=new Properties();
        try(var in=ExtensionMetadata.class.getClassLoader().getResourceAsStream("META-INF/frame-editor/version.properties")){
            if(in!=null)p.load(in);
        }catch(IOException ex){throw new IllegalStateException("Frame version unavailable",ex);}
        return p.getProperty("frame.version","0.0.0");
    }
    static int compare(String a,String b){
        String[] x=parts(a),y=parts(b);
        for(int i=0;i<3;i++){int c=Integer.compare(Integer.parseInt(x[i]),Integer.parseInt(y[i]));if(c!=0)return c;}
        return 0;
    }
    private static String[] parts(String value){
        if(value==null||!value.matches("(0|[1-9][0-9]{0,8})\\.(0|[1-9][0-9]{0,8})\\.(0|[1-9][0-9]{0,8})"))throw new IllegalArgumentException("Expected numeric semantic version: "+value);
        return value.split("\\.");
    }
    static ExtensionMetadata read(Path jar)throws IOException{
        try(var file=new JarFile(jar.toFile())){
            var entry=file.getJarEntry(RESOURCE);if(entry==null)return null;
            if(entry.getSize()>8192)throw new IOException("Extension metadata too large");
            var props=new Properties();
            try(var in=file.getInputStream(entry)){
                byte[] bytes=in.readNBytes(8193);if(bytes.length>8192)throw new IOException("Extension metadata too large");
                props.load(new java.io.ByteArrayInputStream(bytes));
            }
            return parse(props);
        }catch(RuntimeException ex){throw new IOException("Invalid extension metadata: "+ex.getMessage(),ex);}
    }
    static ExtensionMetadata parse(Properties props){
            String id=props.getProperty("id"),v=props.getProperty("version"),author=props.getProperty("author"),min=props.getProperty("minFrameVersion"),max=props.getProperty("maxFrameVersion");

                if(id==null||!id.matches("[a-zA-Z0-9][a-zA-Z0-9_.-]{0,127}")||author==null||author.isBlank()||author.length()>160||author.chars().anyMatch(Character::isISOControl))throw new IllegalArgumentException("Missing or invalid extension identity");
                parts(v);int low=Integer.parseInt(props.getProperty("minApiVersion")),high=Integer.parseInt(props.getProperty("maxApiVersion"));
                if(compare(min,max)>=0||low<1||high<=low)throw new IllegalArgumentException("Invalid compatibility range");
                int javaVersion=Integer.parseInt(props.getProperty("minJavaVersion","0"));
                if(javaVersion<0||javaVersion>1000)throw new IllegalArgumentException("Invalid minimum Java version");
                return new ExtensionMetadata(id,v,author,min,max,low,high,
                        tokens(props,"platforms","windows|macos|linux"),
                        tokens(props,"architectures","x86_64|aarch64"),javaVersion,required(props),
                        tokens(props,"declaresCapabilities","[a-z][a-z0-9-]*(\\.[a-z][a-z0-9-]*)+"),category(props),description(props),dependencies(props,id));
    }
    boolean compatible(String frame,int api){return compare(frame,minFrameVersion)>=0&&compare(frame,maxFrameVersion)<0&&api>=minApiVersion&&api<maxApiVersion&&prerequisiteFailure().isEmpty();}
    String incompatibility(){return prerequisiteFailure().orElse("Requires Frame "+minFrameVersion+" to < "+maxFrameVersion+", API "+minApiVersion+" to < "+maxApiVersion+"; running "+frameVersion()+", API "+API);}
    static void requireCompatible(Path jar)throws IOException{
        var metadata=read(jar);if(metadata!=null){if(!metadata.compatible(frameVersion(),API))throw new IOException(metadata.incompatibility());
            var failure=metadata.prerequisiteFailure();if(failure.isPresent())throw new IOException(failure.get());}
    }
}
