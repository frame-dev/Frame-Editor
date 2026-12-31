package ch.framedev.extensions.codex;

import com.google.gson.*;
import java.util.*;

/** Model choices come from the active app-server, never from a hard-coded model list. */
final class CodexModels {
    record Choice(String id,String label) { @Override public String toString(){return label;} }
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
            models.putIfAbsent(id,new Choice(id,valid(label)?label:id));
        }
        return List.copyOf(models.values());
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
