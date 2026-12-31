package ch.framedev.extensions.codex;

import com.google.gson.*;
import java.nio.file.*;
import java.util.*;

/** Conservative subset of pinned app-server approval protocol. Explicit one-time command approval; never persistent grants. */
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
        return offer(request,stage,thread,turn,null);
    }
    static Offer offer(JsonObject request,Path stage,String thread,String turn,Path mavenRoot){
        try{
            String method=string(request,"method");
            JsonObject p=object(request,"params");
            if(p==null||thread==null||thread.isBlank()||turn==null||turn.isBlank()||!thread.equals(string(p,"threadId"))||!turn.equals(string(p,"turnId"))||!"local".equals(string(p,"environmentId")))return null;
            if(method.equals("item/commandExecution/requestApproval")){
                if(!"command".equals(string(p,"kind")))return null; // stdin and other kinds are not command approval
                JsonObject network=object(p,"networkApprovalContext");
                if(p.has("availableDecisions")&&!p.get("availableDecisions").isJsonNull()){
                    if(!p.get("availableDecisions").isJsonArray())return null;
                    boolean accept=false;for(JsonElement decision:p.getAsJsonArray("availableDecisions"))if(decision.isJsonPrimitive()&&"accept".equals(decision.getAsString()))accept=true;
                    if(!accept)return null;
                }
                if(network==null){
                    if(!absent(p,"networkApprovalContext"))return null;
                    return commandOffer(p,stage);
                }
                if(!absent(p,"command")||!absent(p,"cwd")||!absent(p,"additionalPermissions"))return null;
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
                    if(!addPath(paths,value.getAsString(),stage,mavenRoot))return null;
                }
            }
            if(!absent(files,"entries")){
                if(!files.get("entries").isJsonArray())return null;
                for(JsonElement value:files.getAsJsonArray("entries")){
                    if(!value.isJsonObject())return null;
                    JsonObject item=value.getAsJsonObject(),path=object(item,"path");
                    if(!"read".equals(string(item,"access"))||!"path".equals(string(path,"type"))||!addPath(paths,string(path,"path"),stage,mavenRoot))return null;
                }
            }
            if(paths.isEmpty()||paths.size()>5)return null;
            var entries=new JsonArray();for(Path path:paths)entries.add(JSON.toJsonTree(Map.of("path",Map.of("type","path","path",path.toString()),"access","read")));
            var fs=new JsonObject();fs.add("read",JsonNull.INSTANCE);fs.add("write",JsonNull.INSTANCE);fs.add("entries",entries);
            var grant=new JsonObject();grant.add("fileSystem",fs);
            var result=new JsonObject();result.add("permissions",grant);result.addProperty("scope","turn");
            boolean directory=paths.stream().anyMatch(pth->Files.isDirectory(pth,LinkOption.NOFOLLOW_LINKS));
            boolean distribution=mavenRoot!=null&&paths.contains(mavenRoot)&&CodexBuildHints.isMavenRoot(mavenRoot);
            String prompt=directory?"Allow recursive READ-ONLY access to the listed folders (and listed exact files) for this Codex turn? "
                    +(distribution?"This includes the entire verified Maven installation directory. ":"")
                    +"All files and subfolders within a granted folder may be read, including files that are added during this turn. Content may include sensitive information and may be sent to Codex. Deny if you are unsure. No write or network access is granted, and no permission is retained after this turn."
                    :"Allow read-only access to these exact files for this Codex turn? Their content may be sent to Codex. No write or network access is granted.";
            return new Offer(prompt+"\n\n"+String.join("\n",paths.stream().map(pth->(Files.isDirectory(pth,LinkOption.NOFOLLOW_LINKS)?"Folder (recursive): ":"File: ")+pth).toList()),result);
        }catch(Exception failure){return null;}
    }
    /** The official accept decision may retry this particular command without sandbox restrictions.
     * Never return an approval for a partial command, a hidden scope, or a different action kind. */
    private static Offer commandOffer(JsonObject p,Path stage)throws Exception{
        String command=string(p,"command"),cwd=string(p,"cwd");
        if(!safeDisplay(command,12000,true)||!safeDisplay(cwd,4096,false)||string(p,"itemId").isBlank())return null;
        Path directory=Path.of(cwd);
        if(!directory.isAbsolute()||cwd.startsWith("\\\\")||cwd.startsWith("//")||!directory.equals(directory.normalize())
                ||!Files.isDirectory(directory,LinkOption.NOFOLLOW_LINKS))return null;
        Path actual=directory.toRealPath();
        if(!directory.equals(actual))return null;
        JsonObject extra=object(p,"additionalPermissions");
        if(!absent(p,"additionalPermissions")&&extra==null)return null;
        // Display the full provider-supplied scope, not a summary that could hide a permission.
        if(extra!=null&&!extra.keySet().stream().allMatch(Set.of("network","fileSystem")::contains))return null;
        String permissions=extra==null?"Not specified by Codex (the command may still run outside the sandbox).":new GsonBuilder().setPrettyPrinting().create().toJson(extra);
        if(!safeDisplay(permissions,12000,true))return null;
        String location=actual.startsWith(stage.toRealPath())?"In the staged copy":"Outside the staged project";
        return new Offer("HIGH RISK: Allow this exact command once?\n\nCodex may execute it outside the sandbox with your normal user privileges. "
                +"It may read or modify live files, access the Internet, invoke other commands, or transmit data before the staged-file review. "
                +"Shell expansion and invoked programs may have additional effects. Nothing is granted for future commands. Deny if you are unsure.\n\n"
                +"Working directory ("+location+"):\n"+cwd+"\n\nCommand:\n"+command+"\n\nRequested additional permissions (as reported by Codex):\n"+permissions,
                JSON.toJsonTree(Map.of("decision","accept")).getAsJsonObject());
    }
    private static boolean safeDisplay(String text,int max,boolean multiline){
        return !text.isBlank()&&text.length()<=max&&text.codePoints().noneMatch(c->
                Character.getType(c)==Character.FORMAT||Character.isISOControl(c)&&!(multiline&&(c=='\n'||c=='\r'||c=='\t')));
    }
    private static boolean addPath(Set<Path> paths,String value,Path stage,Path mavenRoot)throws Exception{
        if(!safeDisplay(value,4096,false))return false;
        if(value.startsWith("\\\\")||value.startsWith("//"))return false; // reject remote/device paths
        Path raw=Path.of(value);
        if(!raw.isAbsolute()||!raw.equals(raw.normalize()))return false;
        Path actual=raw.toRealPath();
        if(!raw.equals(actual)||actual.startsWith(stage.toRealPath())||!CodexReadScope.canonicalLocalPath(actual))return false;
        if(Files.isDirectory(actual,LinkOption.NOFOLLOW_LINKS)){
            if(!CodexReadScope.safeFolder(actual,stage.toRealPath()))return false;
        }else if(!Files.isRegularFile(actual,LinkOption.NOFOLLOW_LINKS)||Files.size(actual)>10_000_000)return false;
        paths.add(actual);return paths.size()<=5;
    }
}
