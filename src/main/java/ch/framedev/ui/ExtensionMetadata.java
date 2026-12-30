package ch.framedev.ui;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Properties;
import java.util.jar.JarFile;

/** Manifest read before executing any extension class. Missing metadata denotes a legacy API-1 jar. */
record ExtensionMetadata(String id,String version,String author,String minFrameVersion,String maxFrameVersion,int minApiVersion,int maxApiVersion) {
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
            String id=props.getProperty("id"),v=props.getProperty("version"),author=props.getProperty("author"),min=props.getProperty("minFrameVersion"),max=props.getProperty("maxFrameVersion");
            try{
                if(id==null||!id.matches("[a-zA-Z0-9][a-zA-Z0-9_.-]{0,127}")||author==null||author.isBlank()||author.length()>160||author.chars().anyMatch(Character::isISOControl))throw new IllegalArgumentException("Missing or invalid extension identity");
                parts(v);int low=Integer.parseInt(props.getProperty("minApiVersion")),high=Integer.parseInt(props.getProperty("maxApiVersion"));
                if(compare(min,max)>=0||low<1||high<=low)throw new IllegalArgumentException("Invalid compatibility range");
                return new ExtensionMetadata(id,v,author,min,max,low,high);
            }catch(RuntimeException ex){throw new IOException("Invalid extension metadata: "+ex.getMessage(),ex);}
        }
    }
    boolean compatible(String frame,int api){return compare(frame,minFrameVersion)>=0&&compare(frame,maxFrameVersion)<0&&api>=minApiVersion&&api<maxApiVersion;}
    String incompatibility(){return "Requires Frame "+minFrameVersion+" to < "+maxFrameVersion+", API "+minApiVersion+" to < "+maxApiVersion+"; running "+frameVersion()+", API "+API;}
    static void requireCompatible(Path jar)throws IOException{
        var metadata=read(jar);if(metadata!=null&&!metadata.compatible(frameVersion(),API))throw new IOException(metadata.incompatibility());
    }
}
