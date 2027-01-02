package ch.framedev.config;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.*;

/** Opt-in per-profile overrides; a missing value always inherits shared YAML. */
public record ProfilePreferences(Map<String,Object> settings, Map<String,String> shortcuts) {
    public static final Set<String> BOOLEAN_SETTINGS=Set.of("wordWrap","lineNumbers","folding","autoComplete","javaOrganizeImportsOnSave",
            "breadcrumbs","minimap","rainbow","guides");
    public static final ProfilePreferences EMPTY=new ProfilePreferences(Map.of(),null);

    public ProfilePreferences {
        Objects.requireNonNull(settings,"settings");
        for(var entry:settings.entrySet()){
            String key=entry.getKey();Object value=entry.getValue();
            if(BOOLEAN_SETTINGS.contains(key)){
                if(!(value instanceof Boolean))throw new IllegalArgumentException("Expected a boolean profile setting: "+key);
            }else if(key.equals("theme")){
                if(!(value instanceof String name)||name.isBlank()||name.length()>160||name.chars().anyMatch(Character::isISOControl))
                    throw new IllegalArgumentException("Invalid profile theme");
            }else throw new IllegalArgumentException("Unsupported profile setting: "+key);
        }
        settings=Collections.unmodifiableMap(new LinkedHashMap<>(settings));
        if(shortcuts!=null){
            if(shortcuts.size()>1000)throw new IllegalArgumentException("Too many profile shortcuts");
            for(var entry:shortcuts.entrySet()){
                String id=entry.getKey(),value=entry.getValue();
                if(id==null||!id.matches("[A-Za-z0-9_.-]{1,160}")||id.startsWith("extension.")
                        ||value==null||value.isBlank()||value.length()>160||value.chars().anyMatch(Character::isISOControl))
                    throw new IllegalArgumentException("Invalid profile shortcut");
            }
            shortcuts=Collections.unmodifiableMap(new LinkedHashMap<>(shortcuts));
        }
    }
    public boolean isEmpty(){return settings.isEmpty()&&shortcuts==null;}

    public JsonObject toJson(){
        var value=new JsonObject();
        var values=new JsonObject();
        settings.forEach((key,setting)->{
            if(setting instanceof Boolean flag)values.addProperty(key,flag);
            else values.addProperty(key,(String)setting);
        });
        value.add("settings",values);
        if(shortcuts!=null){
            var keys=new JsonObject();shortcuts.forEach(keys::addProperty);value.add("shortcuts",keys);
        }
        return value;
    }

    public static ProfilePreferences fromJson(JsonObject value){
        if(!value.keySet().stream().allMatch(Set.of("settings","shortcuts")::contains))
            throw new IllegalArgumentException("Unknown workbench preference field");
        var settings=new LinkedHashMap<String,Object>();
        if(value.has("settings")){
            for(var entry:value.getAsJsonObject("settings").entrySet()){
                JsonElement element=entry.getValue();
                if(!element.isJsonPrimitive())throw new IllegalArgumentException("Invalid profile setting");
                var scalar=element.getAsJsonPrimitive();
                if(scalar.isBoolean())settings.put(entry.getKey(),scalar.getAsBoolean());
                else if(scalar.isString())settings.put(entry.getKey(),scalar.getAsString());
                else throw new IllegalArgumentException("Invalid profile setting");
            }
        }
        Map<String,String> shortcuts=null;
        if(value.has("shortcuts")){
            shortcuts=new LinkedHashMap<>();
            for(var entry:value.getAsJsonObject("shortcuts").entrySet()){
                if(!entry.getValue().isJsonPrimitive()||!entry.getValue().getAsJsonPrimitive().isString())
                    throw new IllegalArgumentException("Invalid profile shortcut");
                shortcuts.put(entry.getKey(),entry.getValue().getAsString());
            }
        }
        return new ProfilePreferences(settings,shortcuts);
    }
}
