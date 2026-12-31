package ch.framedev.extensions.codex;

import com.google.gson.*;
import java.util.*;
import java.util.regex.Pattern;

/** Presentation only: translate public App Server activity notifications into bounded literal chat entries. */
final class CodexActivity {
    record Entry(String key, String label, String text) { Entry(String label,String text){this("",label,text);} }
    private static final int OUTPUT_LIMIT = 32_000, ENTRY_LIMIT = 256;
    private static final Pattern ANSI = Pattern.compile("\\u001B(?:\\[[0-?]*[ -/]*[@-~]|\\][^\\u0007\\u001B]*(?:\\u0007|\\u001B\\\\))");
    private final LinkedHashMap<String,Integer> streamed = new LinkedHashMap<>();
    private String activeThread = "", activeTurn = "";

    synchronized List<Entry> accept(String method, JsonObject params) {
        String thread = str(params,"threadId");
        if (!Objects.equals(thread, activeThread)) {
            activeThread = thread; activeTurn = "";
            streamed.clear();
        }
        String turn = str(params,"turnId");
        if(!turn.isBlank()){
            if(!activeTurn.isBlank()&&!activeTurn.equals(turn))return List.of();
            activeTurn=turn;
        }
        List<Entry> entries = new ArrayList<>();
        switch (method) {
            case "item/commandExecution/outputDelta" -> delta(entries,params,"Command output");
            case "item/fileChange/outputDelta" -> delta(entries,params,"File change output");
            case "item/reasoning/summaryTextDelta" -> delta(entries,params,"Progress summary");
            case "turn/plan/updated" -> {
                var plan = params.get("plan");
                if (plan != null && plan.isJsonArray()) {
                    StringBuilder text = new StringBuilder();
                    for (JsonElement element : plan.getAsJsonArray()) {
                        if (element.isJsonObject()) {
                            var step=element.getAsJsonObject();
                            text.append(str(step,"status")).append(": ").append(str(step,"step")).append('\n');
                        }
                        if (text.length() > OUTPUT_LIMIT) break;
                    }
                    add(entries,"Plan",text.toString());
                }
            }
            case "item/started", "item/completed" -> {
                var element = params.get("item");
                if (element != null && element.isJsonObject())
                    item(entries,element.getAsJsonObject(),method.equals("item/completed"));
            }
            default -> { }
        }
        String itemId=str(params,"itemId");
        JsonElement item=params.get("item");
        if(itemId.isBlank()&&item!=null&&item.isJsonObject())itemId=str(item.getAsJsonObject(),"id");
        String key=activeThread+"/"+activeTurn+"/"+(itemId.isBlank()?method:itemId);
        return entries.stream().map(entry->new Entry(key,entry.label(),entry.text())).toList();
    }
    private void delta(List<Entry> out,JsonObject p,String label) {
        String id=str(p,"itemId");
        if(id.isBlank()) return;
        String chunk=str(p,"delta");
        int count=streamed.getOrDefault(id,0);
        if(count>=OUTPUT_LIMIT) return;
        String clean=clean(chunk);
        int keep=Math.min(OUTPUT_LIMIT-count,clean.length());
        if(keep>0)out.add(new Entry(label,clean.substring(0,keep)));
        streamed.put(id,count+keep);
        if(count+keep>=OUTPUT_LIMIT && clean.length()>=keep)
            out.add(new Entry(label,"\n[Output display limit reached]\n"));
        if(streamed.size()>ENTRY_LIMIT)streamed.remove(streamed.keySet().iterator().next());
    }
    private void item(List<Entry> out,JsonObject item,boolean done) {
        String type=str(item,"type"), status=str(item,"status"), id=str(item,"id");
        switch(type) {
            case "commandExecution" -> {
                if(!done) {
                    add(out,"Running command",str(item,"command"));
                } else {
                    if(!streamed.containsKey(id))add(out,"Command output",str(item,"aggregatedOutput"));
                    String exit=str(item,"exitCode");
                    add(out,"Command finished",status+(exit.isBlank()?"":" · exit "+exit));
                }
            }
            case "fileChange" -> {
                StringBuilder files=new StringBuilder();
                JsonElement changes=item.get("changes");
                if(changes!=null&&changes.isJsonArray()) {
                    for(JsonElement x:changes.getAsJsonArray()) {
                        if(!x.isJsonObject())continue;
                        JsonObject change=x.getAsJsonObject();
                        JsonElement kind=change.get("kind");
                        String action=kind!=null&&kind.isJsonObject()?str(kind.getAsJsonObject(),"type"):"";
                        files.append(action.isBlank()?"":action+" ").append(str(change,"path")).append('\n');
                        if(files.length()>OUTPUT_LIMIT)break;
                    }
                }
                add(out,done?"File changes · "+(status.isBlank()?"finished":status):"Editing files",files.toString());
            }
            case "webSearch" -> add(out,done?"Web search finished":"Searching web",str(item,"query"));
            case "mcpToolCall", "dynamicToolCall" -> {
                String server=str(item,"server"), tool=str(item,"tool");
                if(done) {
                    JsonElement result=item.get("result");
                    if(result==null)result=item.get("contentItems");
                    if(result!=null&&!result.isJsonNull())add(out,"Tool output",result.toString());
                    add(out,"Tool finished",(server.isBlank()?"":server+" / ")+tool+" "+status);
                } else add(out,"Using tool",(server.isBlank()?"":server+" / ")+tool);
            }
            default -> { /* Agent messages and hidden reasoning are not activity logs. */ }
        }
    }
    private static void add(List<Entry> entries,String label,String value) {
        String safe=clean(value);
        if(safe.isBlank())return;
        if(safe.length()>OUTPUT_LIMIT)safe=safe.substring(0,OUTPUT_LIMIT)+"\n[Output display limit reached]";
        entries.add(new Entry(label,safe));
    }
    private static String clean(String text) {
        return ANSI.matcher(text).replaceAll("").replaceAll("[\\p{Cc}&&[^\\n\\r\\t]]","");
    }
    private static String str(JsonObject obj,String key){
        JsonElement value=obj.get(key);
        return value!=null&&value.isJsonPrimitive()?value.getAsString():"";
    }
}
