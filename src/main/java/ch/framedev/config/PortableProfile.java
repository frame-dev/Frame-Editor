package ch.framedev.config;

import ch.framedev.editor.TextFileIO;
import com.google.gson.*;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** Versioned portable workbench data only; never a trust manifest or extension activation request. */
public record PortableProfile(String name, ProfilePreferences preferences, Map<String,Map<String,Object>> extensionSettings) {
    public static final int SCHEMA=1;
    public static final int LIMIT=512*1024;
    public PortableProfile(String name,ProfilePreferences preferences){this(name,preferences,Map.of());}
    public PortableProfile {
        if(!portableProfileName(name))
            throw new IllegalArgumentException("Enter a profile name (1-80 characters).");
        name=name.strip();
        Objects.requireNonNull(preferences,"preferences");
        if(preferences.settings().get("theme") instanceof String theme && !portableLabel(theme,160))
            throw new IllegalArgumentException("Invalid portable theme name.");
        Objects.requireNonNull(extensionSettings,"extensionSettings");
        if(extensionSettings.size()>64)throw new IllegalArgumentException("Too many extension owners.");
        var safe=new LinkedHashMap<String,Map<String,Object>>();
        extensionSettings.forEach((owner,fields)->{
            if(owner==null||!owner.matches("[A-Za-z0-9_.-]{1,160}")||fields==null||fields.size()>100)
                throw new IllegalArgumentException("Invalid extension settings owner.");
            var values=new LinkedHashMap<String,Object>();
            fields.forEach((id,value)->{
                if(!portableExtensionId(id)||!(value instanceof Boolean||value instanceof Integer))
                    throw new IllegalArgumentException("Non-portable extension setting.");
                values.put(id,value);
            });
            if(!values.isEmpty())safe.put(owner,Collections.unmodifiableMap(values));
        });
        extensionSettings=Collections.unmodifiableMap(safe);
        if(preferences.shortcuts()!=null)for(String shortcut:preferences.shortcuts().values())
            if(Platform.shortcut(shortcut)==null)throw new IllegalArgumentException("Invalid portable shortcut.");
    }
    private static boolean portableLabel(String label,int limit){
        return label!=null&&!label.isBlank()&&label.length()<=limit
                &&label.chars().noneMatch(c->Character.isISOControl(c)||c=='<'||c=='>'||c=='/'||c=='\\');
    }
    public static boolean portableProfileName(String name){return portableLabel(name,80);}
    public static boolean portableExtensionId(String id){
        if(id==null||!id.matches("[A-Za-z0-9_-][A-Za-z0-9_.-]{0,79}")||id.contains(".."))return false;
        return !sensitiveName(id);
    }
    public static boolean sensitiveName(String label){
        String lower=Objects.requireNonNullElse(label,"").toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]","");
        return lower.matches(".*(token|password|passphrase|secret|credential|auth|session|account|apikey|accesskey|privatekey|path|directory|endpoint|url|hostname|portnumber|pincode|chat|cookie|bearer).*");
    }
    public String json(){
        var root=new JsonObject();
        root.addProperty("format","frame-editor-profile");
        root.addProperty("schema",SCHEMA);
        root.addProperty("name",name);
        root.add("preferences",preferences.toJson());
        if(!extensionSettings.isEmpty()){
            var owners=new JsonObject();
            extensionSettings.forEach((owner,fields)->{
                var values=new JsonObject();
                fields.forEach((id,value)->{if(value instanceof Boolean flag)values.addProperty(id,flag);else values.addProperty(id,(Integer)value);});
                owners.add(owner,values);
            });
            root.add("extensionSettings",owners);
        }
        return new GsonBuilder().setPrettyPrinting().create().toJson(root)+"\n";
    }
    public void writeNew(Path destination)throws IOException{
        String text=json();
        if(text.getBytes(StandardCharsets.UTF_8).length>LIMIT)throw new IOException("Portable profile exceeds size limit.");
        if(Files.exists(destination,LinkOption.NOFOLLOW_LINKS))throw new IOException("Choose an unused profile export filename.");
        var version=TextFileIO.version(destination);
        if(version.exists())throw new IOException("Choose an unused profile export filename.");
        TextFileIO.write(destination,text,version);
    }
    public static PortableProfile read(Path file)throws IOException{
        if(!Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS))throw new IOException("Choose a regular portable profile file.");
        try(var in=Files.newInputStream(file,LinkOption.NOFOLLOW_LINKS)){
            byte[] bytes=in.readNBytes(LIMIT+1);
            if(bytes.length>LIMIT)throw new IOException("Portable profile exceeds size limit.");
            String text=StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes)).toString();
            return parse(text);
        }catch(IllegalArgumentException|IllegalStateException ex){throw new IOException("Invalid or unsupported portable profile.",ex);}
    }
    public static PortableProfile parse(String text)throws IOException{
        if(text==null||text.getBytes(StandardCharsets.UTF_8).length>LIMIT)throw new IOException("Portable profile exceeds size limit.");
        try(var reader=new JsonReader(new StringReader(text))){
            reader.setStrictness(Strictness.STRICT);
            reader.setNestingLimit(8);
            var root=object(reader,0);
            if(reader.peek()!=JsonToken.END_DOCUMENT||!root.keySet().containsAll(Set.of("format","schema","name","preferences"))||!Set.of("format","schema","name","preferences","extensionSettings").containsAll(root.keySet())
                    ||!root.get("format").isJsonPrimitive()||!root.get("format").getAsJsonPrimitive().isString()
                    ||!"frame-editor-profile".equals(root.get("format").getAsString())
                    ||!root.get("schema").isJsonPrimitive()||!root.get("schema").getAsJsonPrimitive().isNumber()
                    ||!Integer.toString(SCHEMA).equals(root.get("schema").getAsString())
                    ||!root.get("name").isJsonPrimitive()||!root.get("name").getAsJsonPrimitive().isString())
                throw new IllegalArgumentException("Unsupported portable profile format.");
                        var owners=new LinkedHashMap<String,Map<String,Object>>();
            if(root.has("extensionSettings"))for(var entry:root.getAsJsonObject("extensionSettings").entrySet()){
                var fields=new LinkedHashMap<String,Object>();
                for(var field:entry.getValue().getAsJsonObject().entrySet()){
                    if(!field.getValue().isJsonPrimitive())throw new IllegalArgumentException("Invalid extension value.");
                    var value=field.getValue().getAsJsonPrimitive();
                    if(value.isBoolean())fields.put(field.getKey(),value.getAsBoolean());
                    else if(value.isNumber())fields.put(field.getKey(),value.getAsBigDecimal().intValueExact());
                    else throw new IllegalArgumentException("Invalid extension value.");
                }
                owners.put(entry.getKey(),fields);
            }
            return new PortableProfile(root.get("name").getAsString(),ProfilePreferences.fromJson(root.getAsJsonObject("preferences")),owners);
        }catch(RuntimeException ex){throw new IOException("Invalid or unsupported portable profile.",ex);}
    }
    private static JsonObject object(JsonReader reader,int depth)throws IOException{
        if(depth>6)throw new IOException("Portable profile nesting exceeds limit.");
        var result=new JsonObject();
        reader.beginObject();
        while(reader.hasNext()){
            if(result.size()>=1000)throw new IOException("Too many portable profile fields.");
            String key=reader.nextName();
            if(result.has(key))throw new IOException("Duplicate portable profile field.");
            JsonElement value=switch(reader.peek()){
                case BEGIN_OBJECT -> object(reader,depth+1);
                case STRING -> new JsonPrimitive(reader.nextString());
                case BOOLEAN -> new JsonPrimitive(reader.nextBoolean());
                case NUMBER -> new JsonPrimitive(new java.math.BigDecimal(reader.nextString()));
                default -> throw new IOException("Unsupported portable profile value.");
            };
            result.add(key,value);
        }
        reader.endObject();return result;
    }
}