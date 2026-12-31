package ch.framedev.extensions.codex;

import com.google.gson.*;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.OverlappingFileLockException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.util.*;

/** Local, bounded, project/profile-scoped transcript. Never stores tokens, tool output or access grants. */
final class CodexHistory {
    static final int CONTEXT_LIMIT=24_000;
    private static final int CHAT_LIMIT=160_000, TURN_LIMIT=40_000, MAX_TURNS=60, MAX_CHATS=100;
    private static final long MAX_BYTES=2_000_000;
    private static final Gson JSON=new GsonBuilder().disableHtmlEscaping().create();
    record Scope(String profile,Path project) {
        Scope {
            if(profile==null||profile.isBlank())throw new IllegalArgumentException("Profile required");
            if(project!=null)project=project.toAbsolutePath().normalize();
        }
        String key() throws IOException {
            String path=project==null?"":project.toString();
            if(CodexProcess.windows(System.getProperty("os.name","")))path=path.toLowerCase(Locale.ROOT);
            String identity=profile+"\0"+(project==null?"no-project":"project\0"+path);
            try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(identity.getBytes(StandardCharsets.UTF_8)));}
            catch(java.security.NoSuchAlgorithmException e){throw new IOException(e);}
        }
    }
    record Turn(String prompt,String answer,String status,boolean fullAccess) {
        Turn {
            prompt=bounded(Objects.requireNonNull(prompt),TURN_LIMIT);
            answer=bounded(Objects.requireNonNull(answer),TURN_LIMIT);
            if(!Set.of("pending","completed","interrupted","failed").contains(status))throw new IllegalArgumentException("Invalid turn status");
        }
    }
    record Chat(UUID id,long revision,String title,long updated,List<Turn> turns) {
        Chat {
            Objects.requireNonNull(id);Objects.requireNonNull(title);
            if(revision<0||title.isBlank()||title.length()>120||updated<0||turns==null||turns.size()>MAX_TURNS)throw new IllegalArgumentException("Invalid chat");
            turns=List.copyOf(turns);
            if(turns.stream().mapToInt(t->t.prompt.length()+t.answer.length()).sum()>CHAT_LIMIT)throw new IllegalArgumentException("Oversized chat");
        }
        static Chat create(String firstPrompt){
            String title=firstPrompt.replaceAll("[\\p{Cntrl}\\p{Zl}\\p{Zp}]"," ").strip();
            if(title.isBlank())title="New chat";
            if(title.length()>100)title=title.substring(0,100)+"…";
            return new Chat(UUID.randomUUID(),0,title,System.currentTimeMillis(),List.of());
        }
        Chat begin(String prompt,boolean fullAccess) {
            var next=new ArrayList<>(turns);
            if(!next.isEmpty()&&next.getLast().status.equals("pending")){
                Turn previous=next.removeLast();
                next.add(new Turn(previous.prompt,previous.answer,"interrupted",previous.fullAccess));
            }
            next.add(new Turn(prompt,"","pending",fullAccess));
            return changed(next);
        }
        Chat finish(String answer,String status) {
            var next=new ArrayList<>(turns);
            if(next.isEmpty())throw new IllegalStateException("No submitted prompt");
            Turn previous=next.removeLast();
            next.add(new Turn(previous.prompt,answer,status,previous.fullAccess));
            return changed(next);
        }
        private Chat changed(ArrayList<Turn> next) {
            int chars=next.stream().mapToInt(t->t.prompt.length()+t.answer.length()).sum();
            while(next.size()>MAX_TURNS||chars>CHAT_LIMIT){var removed=next.removeFirst();chars-=removed.prompt.length()+removed.answer.length();}
            return new Chat(id,revision,title,System.currentTimeMillis(),next);
        }
        String context() {
            var result=new StringBuilder();
            for(var turn:turns)if(turn.status.equals("completed"))
                result.append("\nUser: ").append(turn.prompt).append("\nCodex: ").append(turn.answer);
            return bounded(result.toString(),CONTEXT_LIMIT);
        }
        Chat renamed(String name){
            String value=Objects.requireNonNull(name).strip();
            if(value.isBlank()||value.length()>120||value.chars().anyMatch(Character::isISOControl))throw new IllegalArgumentException("Choose a name of 1–120 characters without control characters.");
            return new Chat(id,revision,value,System.currentTimeMillis(),turns);
        }
        boolean lastFullAccess(){return !turns.isEmpty()&&turns.getLast().fullAccess;}
        @Override public String toString(){return title;}
    }
    record Listing(List<Chat> chats,int unreadable) {
        Listing{chats=List.copyOf(chats);}
    }
    private final Path directory;
    CodexHistory(Path extensionData,Scope scope) throws IOException {
        Path base=extensionData.toRealPath();
        Path history=child(base,"chat-history-v1");
        directory=child(history,scope.key());
    }
    private static Path child(Path base,String name)throws IOException {
        Path path=base.resolve(name);
        Files.createDirectories(path);
        if(Files.isSymbolicLink(path)||!path.toRealPath().getParent().equals(base.toRealPath()))
            throw new IOException("Invalid conversation storage path");
        return path.toRealPath();
    }
    private Path file(UUID id){return directory.resolve(id+".json");}
    private static String bounded(String s,int max){return s.length()<=max?s:s.substring(s.length()-max);}
    Listing list() throws IOException {
        var chats=new ArrayList<Chat>();int unreadable=0;
        try(var entries=Files.newDirectoryStream(directory,"*.json")){
            for(Path file:entries){
                try{
                    String name=file.getFileName().toString();
                    chats.add(read(UUID.fromString(name.substring(0,name.length()-5))));
                }catch(IOException|IllegalArgumentException bad){unreadable++;}
            }
        }
        chats.sort(Comparator.comparingLong(Chat::updated).reversed());
        if(chats.size()>MAX_CHATS)chats.subList(MAX_CHATS,chats.size()).clear();
        return new Listing(chats,unreadable);
    }
    Chat read(UUID id)throws IOException{
        Path path=file(id);
        if(!Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS)||Files.size(path)>MAX_BYTES)throw new IOException("Invalid conversation file");
        try {
            JsonObject root=JsonParser.parseString(Files.readString(path)).getAsJsonObject();
            if(root.get("schema").getAsInt()!=1)throw new IOException("Unsupported conversation schema");
            Chat chat=JSON.fromJson(root.get("chat"),Chat.class);
            if(chat==null||!id.equals(chat.id)||chat.revision<1)throw new IOException("Conversation identity mismatch");
            return chat;
        }catch(RuntimeException bad){throw new IOException("Invalid conversation file",bad);}
    }
    /** Delete only the exact saved revision the user selected. */
    void delete(Chat chat)throws IOException {
        Path path=file(chat.id),lockPath=directory.resolve(".history.lock");
        try(var channel=FileChannel.open(lockPath,StandardOpenOption.CREATE,StandardOpenOption.WRITE,LinkOption.NOFOLLOW_LINKS)){
            java.nio.channels.FileLock guard;
            try{guard=channel.tryLock();}catch(OverlappingFileLockException occupied){throw new IOException("Conversation store is busy",occupied);}
            if(guard==null)throw new IOException("Conversation store is busy");
            try(guard){if(read(chat.id).revision!=chat.revision)throw new IOException("Conversation changed in another window");Files.delete(path);}
        }
    }
    Chat save(Chat chat)throws IOException {
        Path path=file(chat.id), lockPath=directory.resolve(".history.lock");
        // Protect against stale windows updating the same file. No permanent authority is read from disk.
        try(var channel=FileChannel.open(lockPath,StandardOpenOption.CREATE,StandardOpenOption.WRITE,LinkOption.NOFOLLOW_LINKS)){
            java.nio.channels.FileLock guard;
            try{guard=channel.tryLock();}catch(OverlappingFileLockException occupied){throw new IOException("Conversation store is busy",occupied);}
            if(guard==null)throw new IOException("Conversation store is busy");
            try(guard){
                if(Files.exists(path,LinkOption.NOFOLLOW_LINKS)){
                    if(read(chat.id).revision!=chat.revision)throw new IOException("Conversation changed in another window");
                }else{
                    if(chat.revision!=0)throw new IOException("Conversation no longer exists");
                    try(var files=Files.newDirectoryStream(directory,"*.json")){
                        int n=0;for(Path ignored:files)if(++n>=MAX_CHATS)throw new IOException("Conversation storage limit reached");
                    }
                }
                Chat next=new Chat(chat.id,chat.revision+1,chat.title,chat.updated,chat.turns);
                var root=new JsonObject();root.addProperty("schema",1);root.add("chat",JSON.toJsonTree(next));
                byte[] data=JSON.toJson(root).getBytes(StandardCharsets.UTF_8);
                if(data.length>MAX_BYTES)throw new IOException("Conversation storage limit reached");
                Path tmp=Files.createTempFile(directory,"chat-",".tmp");
                try{
                    try{Files.setPosixFilePermissions(tmp,PosixFilePermissions.fromString("rw-------"));}catch(UnsupportedOperationException ignored){}
                    try(var out=FileChannel.open(tmp,StandardOpenOption.WRITE,StandardOpenOption.TRUNCATE_EXISTING)){
                        var bytes=java.nio.ByteBuffer.wrap(data);while(bytes.hasRemaining())out.write(bytes);out.force(true);
                    }
                    Files.move(tmp,path,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
                }finally{Files.deleteIfExists(tmp);}
                return next;
            }
        }
    }
}
