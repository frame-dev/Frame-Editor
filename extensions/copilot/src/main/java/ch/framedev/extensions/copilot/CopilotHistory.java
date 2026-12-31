package ch.framedev.extensions.copilot;

import com.google.gson.Gson;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;

/** Local history only. Scope is account and workspace, never shared with Codex. */
final class CopilotHistory {
    private static final Gson JSON=new Gson();
    private final Path data;
    record Turn(String question,String answer){}
    record Chat(UUID id,String title,long updated,List<Turn> turns){
        Chat {Objects.requireNonNull(id);Objects.requireNonNull(title);turns=List.copyOf(turns);}
        static Chat create(){return new Chat(UUID.randomUUID(),"New chat",System.currentTimeMillis(),List.of());}
        Chat add(String q,String a){
            var next=new ArrayList<>(turns);
            next.add(new Turn(bounded(q,16000),bounded(a,30000)));
            while(next.size()>40||next.stream().mapToInt(t->t.question.length()+t.answer.length()).sum()>120000)next.removeFirst();
            return new Chat(id,turns.isEmpty()?bounded(q.replaceAll("\\p{Cntrl}"," "),80):title,System.currentTimeMillis(),next);
        }
        @Override public String toString(){return title;}
    }
    CopilotHistory(Path base){data=base.resolve("chat-history");}
    private static String bounded(String s,int max){s=CopilotBackend.redact(s);return s.length()<=max?s:s.substring(0,max);}
    private Path scope(String account,Path root)throws IOException{
        if(account.isBlank())throw new IOException("No signed-in account");
        String key=account.toLowerCase(Locale.ROOT)+"\\0"+(root==null?"":root.toAbsolutePath().normalize().toString());
        try{return data.resolve(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(key.getBytes(StandardCharsets.UTF_8))));}
        catch(Exception ex){throw new IOException(ex);}
    }
    synchronized void save(String account,Path root,Chat chat)throws IOException{
        Path dir=Files.createDirectories(scope(account,root));
        var existing=list(account,root);
        if(existing.size()>=100&&!existing.stream().anyMatch(c->c.id.equals(chat.id)))throw new IOException("History limit reached; delete an older chat first.");
        Path tmp=Files.createTempFile(dir,"chat-",".tmp");
        try{Files.writeString(tmp,JSON.toJson(chat));Files.move(tmp,dir.resolve(chat.id+".json"),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);}
        finally{Files.deleteIfExists(tmp);}
    }
    synchronized List<Chat> list(String account,Path root)throws IOException{
        Path dir=scope(account,root);if(!Files.isDirectory(dir))return List.of();
        var chats=new ArrayList<Chat>();
        try(var files=Files.list(dir)){
            for(Path file:files.filter(p->p.getFileName().toString().matches("[a-f0-9-]{36}\\.json")).limit(100).toList()){
                try{if(!Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS)||Files.size(file)>1000000)continue;
                    Chat chat=JSON.fromJson(Files.readString(file),Chat.class);
                    if(chat!=null&&file.getFileName().toString().equals(chat.id+".json")&&chat.turns.size()<=40)chats.add(chat);
                }catch(Exception ignored){}
            }
        }
        chats.sort(Comparator.comparingLong(Chat::updated).reversed());return List.copyOf(chats);
    }
    synchronized void delete(String account,Path root,Chat chat)throws IOException{Files.deleteIfExists(scope(account,root).resolve(chat.id+".json"));}
}
