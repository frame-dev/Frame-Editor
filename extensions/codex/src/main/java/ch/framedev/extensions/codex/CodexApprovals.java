package ch.framedev.extensions.codex;

import com.google.gson.*;
import java.nio.file.*;
import java.util.*;

/** Conservative subset of pinned app-server approval protocol. No unsandboxed commands or persistent grants. */
final class CodexApprovals {
    private static final Gson JSON=new Gson();
    record Offer(String prompt,JsonObject allowed) {}
    static String string(JsonObject o,String key){return o!=null&&o.has(key)&&o.get(key).isJsonPrimitive()&&o.getAsJsonPrimitive(key).isString()?o.get(key).getAsString():"";}
    static JsonObject object(JsonObject o,String key){return o!=null&&o.has(key)&&o.get(key).isJsonObject()?o.getAsJsonObject(key):null;}
    static boolean absent(JsonObject o,String key){return !o.has(key)||o.get(key).isJsonNull();}
    static boolean emptyArray(JsonObject o,String key){return absent(o,key)||o.get(key).isJsonArray()&&o.getAsJsonArray(key).isEmpty();}
    static JsonObject deny(String method){
        return switch(method){
            case "item/commandExecution/requestApproval","item/fileChange/requestApproval" -> JSON.toJsonTree(Map.of("decision","decline")).getAsJsonObject();
            case "item/permissions/requestApproval" -> JSON.toJsonTree(Map.of("permissions",Map.of(),"scope","turn")).getAsJsonObject();
            default -> null;
        };
    }
    static Offer offer(JsonObject request,Path stage,String thread,String turn){
        try{
            String method=string(request,"method");
            JsonObject p=object(request,"params");
            if(p==null||thread==null||thread.isBlank()||turn==null||turn.isBlank()||!thread.equals(string(p,"threadId"))||!turn.equals(string(p,"turnId"))||!"local".equals(string(p,"environmentId")))return null;
            if(method.equals("item/commandExecution/requestApproval")){
                // A normal command approval may run outside the sandbox. Only the official managed-host request is distinct.
                JsonObject network=object(p,"networkApprovalContext");
                if(network==null||!"command".equals(string(p,"kind"))||!absent(p,"command")||!absent(p,"cwd")||!absent(p,"additionalPermissions"))return null;
                if(p.has("availableDecisions")&&!p.get("availableDecisions").isJsonNull()){
                    if(!p.get("availableDecisions").isJsonArray())return null;
                    boolean accept=false;for(JsonElement decision:p.getAsJsonArray("availableDecisions"))if(decision.isJsonPrimitive()&&"accept".equals(decision.getAsString()))accept=true;
                    if(!accept)return null;
                }
                String host=string(network,"host"),protocol=string(network,"protocol");
                if(!Set.of("https","http").contains(protocol)||host.length()>253||!host.matches("(?i)[a-z0-9][a-z0-9.-]*[a-z0-9](?::[0-9]{1,5})?")||host.contains("..")||!host.contains(".")
                        ||host.matches("[0-9.]+(?::[0-9]+)?")||host.toLowerCase(Locale.ROOT).matches(".*(?:localhost|\\.local)(?::[0-9]+)?"))return null;
                var uri=java.net.URI.create(protocol+"://"+host);
                if(uri.getHost()==null||uri.getPort()>65535||uri.getPort()==0)return null;
                return new Offer("Allow this specific managed network request once?\n\nDestination: "+protocol+"://"+host+"\n\nData from the staged project could be sent to this destination. No session or persistent rule will be granted.",
                        JSON.toJsonTree(Map.of("decision","accept")).getAsJsonObject());
            }
            if(!method.equals("item/permissions/requestApproval"))return null;
            Path cwd=Path.of(string(p,"cwd")).toRealPath();
            if(!cwd.startsWith(stage.toRealPath()))return null;
            JsonObject permissions=object(p,"permissions");
            if(permissions==null||!permissions.keySet().stream().allMatch(Set.of("network","fileSystem")::contains))return null;
            if(!absent(permissions,"network")){
                JsonObject net=object(permissions,"network");
                if(net==null||!net.keySet().stream().allMatch("enabled"::equals)||!net.has("enabled")||!net.get("enabled").isJsonPrimitive()||!net.getAsJsonPrimitive("enabled").isBoolean()||net.get("enabled").getAsBoolean())return null;
            }
            JsonObject files=object(permissions,"fileSystem");
            if(files==null||!files.keySet().stream().allMatch(Set.of("read","write","entries")::contains)||!emptyArray(files,"write"))return null;
            var paths=new LinkedHashSet<Path>();
            if(!absent(files,"read")){
                if(!files.get("read").isJsonArray())return null;
                for(JsonElement value:files.getAsJsonArray("read")){
                    if(!value.isJsonPrimitive()||!value.getAsJsonPrimitive().isString())return null;
                    if(!addPath(paths,value.getAsString(),stage))return null;
                }
            }
            if(!absent(files,"entries")){
                if(!files.get("entries").isJsonArray())return null;
                for(JsonElement value:files.getAsJsonArray("entries")){
                    if(!value.isJsonObject())return null;
                    JsonObject item=value.getAsJsonObject(),path=object(item,"path");
                    if(!"read".equals(string(item,"access"))||!"path".equals(string(path,"type"))||!addPath(paths,string(path,"path"),stage))return null;
                }
            }
            if(paths.isEmpty()||paths.size()>5)return null;
            var entries=new JsonArray();for(Path path:paths)entries.add(JSON.toJsonTree(Map.of("path",Map.of("type","path","path",path.toString()),"access","read")));
            var fs=new JsonObject();fs.add("read",JsonNull.INSTANCE);fs.add("write",JsonNull.INSTANCE);fs.add("entries",entries);
            var grant=new JsonObject();grant.add("fileSystem",fs);
            var result=new JsonObject();result.add("permissions",grant);result.addProperty("scope","turn");
            return new Offer("Allow read-only access to these exact files for this Codex turn? Their content may be sent to Codex. No write or network access is granted.\n\n"+String.join("\n",paths.stream().map(Path::toString).toList()),result);
        }catch(Exception failure){return null;}
    }
    private static boolean addPath(Set<Path> paths,String value,Path stage)throws Exception{
        if(value.isBlank()||value.length()>4096||value.chars().anyMatch(Character::isISOControl))return false;
        if(value.startsWith("\\\\")||value.startsWith("//"))return false; // reject remote/device paths
        Path raw=Path.of(value);
        if(!raw.isAbsolute()||!raw.equals(raw.normalize())||!Files.isRegularFile(raw,LinkOption.NOFOLLOW_LINKS))return false;
        Path actual=raw.toRealPath();
        if(!raw.equals(actual)||actual.startsWith(stage.toRealPath())||Files.size(actual)>10_000_000)return false;
        for(Path part:actual){
            String name=part.toString().toLowerCase(Locale.ROOT);
            if(Set.of(".ssh",".gnupg",".codex",".git",".aws",".azure",".kube","auth.json","credentials","id_rsa","id_ed25519").contains(name)||name.startsWith(".env")||name.endsWith(".pem")||name.endsWith(".key")||name.endsWith(".pfx"))return false;
        }
        paths.add(actual);return paths.size()<=5;
    }
}
