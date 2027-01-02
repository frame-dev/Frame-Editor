package ch.framedev.ui;

import ch.framedev.extensions.*;
import org.junit.jupiter.api.Test;
import java.io.*;
import java.lang.invoke.MethodType;
import java.lang.reflect.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class ExtensionCapabilityContractTest {
    @Test void immutableVersionedContractRejectsUnknownAndInvalidCapabilities() throws Exception {
        var revisions=new HashMap<String,Integer>();
        revisions.put("commands.palette", 1);
        var contract=new ExtensionCapabilities(1,1,revisions);
        revisions.put("commands.palette", 2);
        assertTrue(contract.supports("commands.palette",1));
        assertFalse(contract.supports("commands.palette",2));
        assertFalse(contract.supports("unlisted.action",1));
        assertFalse(contract.supports("commands.palette",0));
        assertFalse(contract.supports(null,1));
        assertThrows(UnsupportedOperationException.class,()->contract.revisions().put("other.action",1));
        assertThrows(IllegalArgumentException.class,()->new ExtensionCapabilities(1,1,Map.of("bad",1)));
        assertThrows(IllegalArgumentException.class,()->new ExtensionCapabilities(1,1,Map.of("valid.name",0)));
        assertThrows(IllegalArgumentException.class,()->new ExtensionCapabilities(0,1,Map.of("valid.name",1)));
        assertFalse(new ExtensionCapabilities(2,1,Map.of("commands.palette",1)).supports("commands.palette",1));
        assertTrue(ExtensionContext.class.getMethod("capabilities").isDefault());
        var fallback=(ExtensionContext)Proxy.newProxyInstance(ExtensionContext.class.getClassLoader(),
                new Class<?>[]{ExtensionContext.class},(p,m,args)->{
                    if(m.isDefault())return InvocationHandler.invokeDefault(p,m,args);
                    throw new UnsupportedOperationException(m.getName());
                });
        assertEquals(ExtensionCapabilities.unknown(),fallback.capabilities());
        assertFalse(fallback.capabilities().supports("commands.palette",1));
        assertEquals(1, ExtensionMetadata.API);
    }

    /** Preserve the complete checked-in pre-1.0.7 public binary surface, independently of current host source. */
    @Test void allCandidateApi1BinarySignaturesRemainAndNoOldInterfaceGainsAbstractObligations() throws Exception {
        var baseline=new TreeSet<String>();
        try(var stream=Objects.requireNonNull(getClass().getResourceAsStream("/extension-api-1.0.6.txt"));
            var reader=new BufferedReader(new InputStreamReader(stream,StandardCharsets.UTF_8))){
            reader.lines().filter(line->!line.isBlank()&&!line.startsWith("#")).forEach(baseline::add);
        }
        assertEquals(329,baseline.size(),"The frozen 1.0.6 candidate inventory must not be silently reduced");
        var current=new TreeSet<String>();
        for(var root:List.of(ExtensionConsole.class,ExtensionContext.class,ExtensionSetting.class,
                FrameExtension.class,NotificationContent.class,ProjectRunner.class,ExtensionCapabilities.class))
            add(root,current);
        var missing=new TreeSet<>(baseline);missing.removeAll(current);
        assertTrue(missing.isEmpty(),()->"Removed or changed API-1 binary signatures: "+missing);
        var existingInterfaces=new HashSet<String>();
        for(String entry:baseline)if(entry.startsWith("type ")&&entry.contains(" interface "))
            existingInterfaces.add(entry.split(" ")[1]);
        var added=new TreeSet<>(current);added.removeAll(baseline);
        assertTrue(added.stream().noneMatch(line->line.startsWith("method ")&&line.contains(" public abstract ")
                        &&existingInterfaces.contains(line.split(" ")[1])),
                ()->"An old API-1 implementation must not acquire mandatory abstract methods: "+added);
    }

    private static String modifiers(int value) {
        return Modifier.toString(value & (Modifier.PUBLIC | Modifier.PROTECTED | Modifier.STATIC | Modifier.FINAL | Modifier.ABSTRACT));
    }
    private static void add(Class<?> type,Set<String> out) {
        if(!Modifier.isPublic(type.getModifiers())||type.isSynthetic())return;
        String kind=type.isEnum()?"enum":type.isRecord()?"record":type.isInterface()?"interface":"class";
        out.add("type "+type.getName()+" "+kind+" "+modifiers(type.getModifiers())+" super="
                +(type.getSuperclass()==null?"-":type.getSuperclass().getName())+" interfaces="
                +String.join(",",Arrays.stream(type.getInterfaces()).map(Class::getName).sorted().toList()));
        for(var c:type.getDeclaredConstructors())if(Modifier.isPublic(c.getModifiers())&&!c.isSynthetic())
            out.add("ctor "+type.getName()+" "+modifiers(c.getModifiers())+" "+MethodType.methodType(void.class,c.getParameterTypes()).toMethodDescriptorString());
        for(var m:type.getDeclaredMethods())if(Modifier.isPublic(m.getModifiers())&&!m.isSynthetic()&&!m.isBridge())
            out.add("method "+type.getName()+" "+m.getName()+" "+modifiers(m.getModifiers())+(m.isDefault()?" default":"")
                    +" "+MethodType.methodType(m.getReturnType(),m.getParameterTypes()).toMethodDescriptorString());
        for(var f:type.getDeclaredFields())if(Modifier.isPublic(f.getModifiers())&&!f.isSynthetic())
            out.add("field "+type.getName()+" "+f.getName()+" "+modifiers(f.getModifiers())+" "+f.getType().descriptorString());
        for(var child:type.getDeclaredClasses())add(child,out);
    }
}
