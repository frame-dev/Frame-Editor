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
public record PortableProfile(String name, ProfilePreferences preferences) {
    public static final int SCHEMA=1;
    public static final int LIMIT=512*1024;
    public PortableProfile {
        if(name==null||name.isBlank()||name.length()>80||name.chars().anyMatch(Character::isISOControl))
            throw new IllegalArgumentException("Enter a profile name (1-80 characters).");
        name=name.strip();
        Objects.requireNonNull(preferences,"preferences");
        if(preferences.shortcuts()!=null)for(String shortcut:preferences.shortcuts().values())
            if(Platform.shortcut(shortcut)==null)throw new IllegalArgumentException("Invalid portable shortcut.");
    }
    public String json(){
        var root=new JsonObject();
        root.addProperty("format","frame-editor-profile");
        root.addProperty("schema",SCHEMA);
        root.addProperty("name",name);
        root.add("preferences",preferences.toJson());
        return new GsonBuilder().setPrettyPrinting().create().toJson(root)+"\n";
    }
    public void writeNew(Path destination)throws IOException{
        String text=json();
        if(text.getBytes(StandardCharsets.UTF_8).length>LIMIT)throw new IOException("Portable profile exceeds size limit.");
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
            if(reader.peek()!=JsonToken.END_DOCUMENT||!root.keySet().equals(Set.of("format","schema","name","preferences"))
                    ||!root.get("format").isJsonPrimitive()||!root.get("format").getAsJsonPrimitive().isString()
                    ||!"frame-editor-profile".equals(root.get("format").getAsString())
                    ||!root.get("schema").isJsonPrimitive()||!root.get("schema").getAsJsonPrimitive().isNumber()
                    ||!Integer.toString(SCHEMA).equals(root.get("schema").getAsString())
                    ||!root.get("name").isJsonPrimitive()||!root.get("name").getAsJsonPrimitive().isString())
                throw new IllegalArgumentException("Unsupported portable profile format.");
            return new PortableProfile(root.get("name").getAsString(),ProfilePreferences.fromJson(root.getAsJsonObject("preferences")));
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