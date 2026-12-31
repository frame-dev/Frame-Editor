package ch.framedev.extensions.codex;

import com.google.gson.*;
import java.util.*;

/** Model choices come from the active app-server, never from a hard-coded model list. */
final class CodexModels {
    record Effort(String id,String description) { @Override public String toString(){return id.isBlank()?"Automatic (model default)":id;} }
    static final Effort AUTO_EFFORT=new Effort("","Use the model's server default.");
    record Choice(String id,String label,List<Effort> efforts,String defaultEffort,boolean serverDefault) {
        Choice{efforts=List.copyOf(efforts);}
        Choice(String id,String label){this(id,label,List.of(),"",false);}
        Choice(String id,String label,List<Effort> efforts,String defaultEffort){this(id,label,efforts,defaultEffort,false);}
        @Override public String toString(){return label;}
        String supportedEffort(String selected){return efforts.stream().anyMatch(e->e.id().equals(selected))?selected:"";}
    }
    static final Choice AUTO=new Choice("","Automatic (server default)");
    private CodexModels(){}
    static List<Choice> parse(JsonObject page){
        var models=new LinkedHashMap<String,Choice>();
        if(page==null||!page.has("data")||!page.get("data").isJsonArray())return List.of();
        for(var value:page.getAsJsonArray("data")){
            if(!value.isJsonObject())continue;
            var item=value.getAsJsonObject();
            if(item.has("hidden")&&item.get("hidden").isJsonPrimitive()&&item.get("hidden").getAsBoolean())continue;
            String id=read(item,"model"),label=read(item,"displayName");
            if(!valid(id))continue;
            var efforts=new LinkedHashMap<String,Effort>();
            if(item.has("supportedReasoningEfforts")&&item.get("supportedReasoningEfforts").isJsonArray())for(var option:item.getAsJsonArray("supportedReasoningEfforts")){
                if(!option.isJsonObject())continue;String effort=read(option.getAsJsonObject(),"reasoningEffort"),description=read(option.getAsJsonObject(),"description");
                // These are wire enum values, not arbitrary server-supplied markup or instructions.
                if(effort.matches("[a-z][a-z0-9_-]{0,31}"))efforts.putIfAbsent(effort,new Effort(effort,valid(description)?description:""));
            }
            String fallback=read(item,"defaultReasoningEffort");
            boolean serverDefault=item.has("isDefault")&&item.get("isDefault").isJsonPrimitive()
                    &&item.getAsJsonPrimitive("isDefault").isBoolean()&&item.get("isDefault").getAsBoolean();
            models.putIfAbsent(id,new Choice(id,valid(label)?label:id,List.copyOf(efforts.values()),efforts.containsKey(fallback)?fallback:"",serverDefault));
        }
        return List.copyOf(models.values());
    }
    /** No guess from list order; ambiguous or absent default leaves server Automatic unchanged. */
    static Optional<Choice> uniqueDefault(List<Choice> choices){
        var known=choices.stream().filter(c->!c.id().isBlank()&&c.serverDefault()).toList();
        return known.size()==1?Optional.of(known.getFirst()):Optional.empty();
    }
    static List<Choice> fetch(CodexProcess server)throws Exception{
        var models=new LinkedHashMap<String,Choice>();var seen=new HashSet<String>();String cursor="";
        for(int i=0;i<12;i++){
            var params=new LinkedHashMap<String,Object>();params.put("limit",100);params.put("includeHidden",false);
            if(!cursor.isBlank())params.put("cursor",cursor);
            var page=server.request("model/list",params).get();
            for(var choice:parse(page))models.putIfAbsent(choice.id(),choice);
            cursor=read(page,"nextCursor");if(cursor.isBlank()||!seen.add(cursor))break;
        }
        return List.copyOf(models.values());
    }
    private static String read(JsonObject value,String key){
        return value!=null&&value.has(key)&&value.get(key).isJsonPrimitive()&&value.getAsJsonPrimitive(key).isString()?value.get(key).getAsString():"";
    }
    private static boolean valid(String value){return !value.isBlank()&&value.length()<=120&&value.chars().noneMatch(Character::isISOControl);}
}
