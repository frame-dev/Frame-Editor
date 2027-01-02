package ch.framedev.ui;

import java.io.*;
import java.nio.charset.*;
import java.nio.file.*;
import java.util.*;
import java.util.jar.*;

/** Static, bounded inspection; never creates a class loader or executes a provider. */
final class ExtensionJarValidator {
    static final String SERVICE = "META-INF/services/ch.framedev.extensions.FrameExtension";
    private static final long MAX_JAR = 256L * 1024 * 1024;
    record Result(ExtensionMetadata metadata,List<String> providers,List<String> dependencies,List<String> warnings) {
        String report() {
            return (metadata==null?"Legacy API 1 (identity not declared)":metadata.id()+" "+metadata.version())
                    +"\nEntry points: "+String.join(", ",providers)+"\nDependencies: "+(dependencies.isEmpty()?"none declared":String.join(", ",dependencies))
                    +"\nStatic validation passed. Code has NOT been executed or trusted."
                    +(warnings.isEmpty()?"":"\nWarnings: "+String.join("; ",warnings));
        }
    }
    private ExtensionJarValidator() {}
    static Result inspect(Path jar)throws IOException {
        if(!Files.isRegularFile(jar,LinkOption.NOFOLLOW_LINKS)||Files.size(jar)>MAX_JAR)throw new IOException("Select an ordinary JAR no larger than 256 MiB");
        try(var file=new JarFile(jar.toFile(),false)) {
            Set<String> names=new HashSet<>();
            var entries=file.entries();
            while(entries.hasMoreElements()) {
                var entry=entries.nextElement(); String name=entry.getName();
                if(names.size()>=50000)throw new IOException("JAR contains too many entries");
                if(!names.add(name))throw new IOException("Duplicate JAR entry: "+name);
                if(name.startsWith("/")||name.contains("\\")||name.contains(":")||Arrays.stream(name.split("/",-1)).anyMatch(x->x.equals("..")||x.equals("."))||name.chars().anyMatch(Character::isISOControl))throw new IOException("Unsafe JAR entry path: "+name);
                if(name.startsWith("ch/framedev/extensions/")&&name.endsWith(".class"))throw new IOException("Do not bundle the Frame extension API; use Maven provided scope: "+name);
            }
            var metadata=ExtensionMetadata.read(jar);
            if(metadata!=null&&!metadata.compatible(ExtensionMetadata.frameVersion(),ExtensionMetadata.API))throw new IOException(metadata.incompatibility());
            var service=file.getJarEntry(SERVICE);
            if(service==null)throw new IOException("Missing service descriptor "+SERVICE);
            String descriptor=StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(read(file,service,16384))).toString();
            var providers=new LinkedHashSet<String>();
            for(String line:descriptor.split("\\R")) {
                String provider=line.split("#",2)[0].strip();if(provider.isEmpty())continue;
                if(!provider.matches("[\\p{javaJavaIdentifierStart}][\\p{javaJavaIdentifierPart}]*(\\.[\\p{javaJavaIdentifierStart}][\\p{javaJavaIdentifierPart}]*)*"))throw new IOException("Invalid provider class name: "+provider);
                if(!providers.add(provider)||providers.size()>64)throw new IOException("Duplicate or excessive provider declaration: "+provider);
                String className=provider.replace('.','/')+".class";
                var clazz=file.getJarEntry(className);
                if(clazz==null)throw new IOException("Provider class missing from JAR: "+className);
                byte[] bytecode=read(file,clazz,8*1024*1024);
                try {
                    var model=java.lang.classfile.ClassFile.of().parse(bytecode);
                    if(!model.thisClass().asInternalName().equals(provider.replace('.','/')))throw new IOException("Provider class name does not match its JAR path: "+className);
                    if(model.majorVersion()<45||model.majorVersion()>Runtime.version().feature()+44||model.minorVersion()==65535)throw new IOException("Unsupported provider bytecode version: "+className+" ("+model.majorVersion()+"."+model.minorVersion()+")");
                    if(!model.flags().has(java.lang.reflect.AccessFlag.PUBLIC)||model.flags().has(java.lang.reflect.AccessFlag.ABSTRACT)||model.flags().has(java.lang.reflect.AccessFlag.INTERFACE))throw new IOException("Provider must be a public concrete class: "+provider);
                    boolean constructor=model.methods().stream().anyMatch(m->m.methodName().equalsString("<init>")&&m.methodType().equalsString("()V")&&m.flags().has(java.lang.reflect.AccessFlag.PUBLIC));
                    if(!constructor)throw new IOException("Provider must have a public zero-argument constructor: "+provider);
                }catch(IllegalArgumentException|IndexOutOfBoundsException ex){throw new IOException("Malformed provider class file: "+className,ex);}
            }
            if(providers.isEmpty())throw new IOException("Service descriptor has no provider class");
            var dependencies=new ArrayList<String>();
            if(metadata!=null) {
                var props=new Properties();props.load(new ByteArrayInputStream(read(file,file.getJarEntry(ExtensionMetadata.RESOURCE),8192)));
                var ids=new HashSet<String>();
                for(String key:List.of("dependencies","optionalDependencies")) {
                    String raw=props.getProperty(key,"").strip(); if(raw.isEmpty())continue;
                    for(String token:raw.split(";",-1)) {
                        String[] parts=token.strip().split(":",-1);
                        if(parts.length!=3||!parts[0].matches("[a-zA-Z0-9][a-zA-Z0-9_.-]{0,127}")||parts[0].equals(metadata.id())||!ids.add(parts[0])||ids.size()>64)throw new IOException("Invalid, self-referencing or duplicate "+key+": "+token+"; expected id:minVersion:maxExclusiveVersion");
                        try{if(ExtensionMetadata.compare(parts[1],parts[2])>=0)throw new IllegalArgumentException();}catch(IllegalArgumentException ex){throw new IOException("Invalid dependency version range: "+token,ex);}
                        dependencies.add(key+": "+parts[0]+" "+parts[1]+" to < "+parts[2]);
                    }
                }
            }
            return new Result(metadata,List.copyOf(providers),List.copyOf(dependencies),metadata==null?List.of("No manifest; compatibility and dependency declarations are unknown"):dependencies.isEmpty()?List.of():List.of("Dependency declarations validated only; availability is not resolved by static inspection"));
        }catch(IllegalArgumentException ex){throw new IOException("Invalid JAR metadata: "+ex.getMessage(),ex);}
    }
    private static byte[] read(JarFile jar,JarEntry entry,int limit)throws IOException {
        if(entry.getSize()>limit)throw new IOException("Entry too large: "+entry.getName());
        try(var in=jar.getInputStream(entry)){byte[] bytes=in.readNBytes(limit+1);if(bytes.length>limit)throw new IOException("Entry too large: "+entry.getName());return bytes;}
    }
    static Result install(Path source,Path destination)throws IOException {
        if(!Files.isRegularFile(source,LinkOption.NOFOLLOW_LINKS)||Files.size(source)>MAX_JAR)throw new IOException("Select an ordinary JAR no larger than 256 MiB");
        Path staged=Files.createTempFile(destination.getParent(),".extension-install-",".tmp");
        try {
            try(var in=Files.newInputStream(source,LinkOption.NOFOLLOW_LINKS);var out=Files.newOutputStream(staged)) {
                byte[] buffer=new byte[8192];long total=0;
                for(int n;(n=in.read(buffer))!=-1;){total+=n;if(total>MAX_JAR)throw new IOException("JAR exceeds 256 MiB");out.write(buffer,0,n);}
            }
            Result result=inspect(staged);
            // No replace: preserve already installed files, including their trust fingerprint.
            Files.move(staged,destination);
            return result;
        }finally{Files.deleteIfExists(staged);}
    }
}
