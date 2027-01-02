package ch.framedev.ui;

import ch.framedev.editor.TextFileIO;
import ch.framedev.config.ProfilePreferences;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;


import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;

/** Per-profile trust manifests; installed extension JARs remain shared. */
final class ExtensionProfiles {
    static final String DEFAULT = "Default";
    private static final long MANIFEST_LIMIT=4L*1024*1024;
    private final Path file;
    private String active;
    private Map<String, Map<String, String>> profiles;
    private Map<String,ProfilePreferences> preferences;
    private TextFileIO.Version expected;

    private ExtensionProfiles(Path file, String active, Map<String, Map<String, String>> profiles,
                              TextFileIO.Version expected, Map<String,ProfilePreferences> preferences) {
        this.file = file;
        this.active = active;
        this.profiles = profiles;
        this.preferences = new LinkedHashMap<>(preferences);
        this.expected = expected;
    }

    static boolean safeJar(String name) {
        return name.matches("[a-zA-Z0-9_.-]+\\.jar") && !name.equals(".jar");
    }

    private static boolean validHash(String hash) {
        return hash != null && hash.matches("[0-9a-f]{64}");
    }

    private static String validateName(String name) {
        if (name == null || name.isBlank() || name.length() > 80 || name.chars().anyMatch(Character::isISOControl))
            throw new IllegalArgumentException("Enter a profile name (1–80 characters).");
        return name.strip();
    }

    static ExtensionProfiles open(Path directory) throws IOException {
        Files.createDirectories(directory);
        Path file = directory.resolve("profiles.json");
        if(Files.exists(file,java.nio.file.LinkOption.NOFOLLOW_LINKS)&&(!Files.isRegularFile(file,java.nio.file.LinkOption.NOFOLLOW_LINKS)||Files.size(file)>MANIFEST_LIMIT))throw new IOException("Extension profile manifest must be an ordinary file no larger than 4 MiB");
        TextFileIO.Version expected = TextFileIO.version(file);
        if (expected.exists()) {
            try {
                String manifest;try(var in=Files.newInputStream(file,java.nio.file.LinkOption.NOFOLLOW_LINKS)){byte[] bytes=in.readNBytes((int)MANIFEST_LIMIT+1);if(bytes.length>MANIFEST_LIMIT)throw new IOException("Extension profile manifest exceeds size limit");manifest=StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes)).toString();}
                if (!expected.equals(TextFileIO.version(file)) || !hash(manifest).equals(expected.sha256()))
                    throw changed();
                var root = OfficialExtensionUpdates.strictJson(manifest).getAsJsonObject();
                if (!root.get("schema").isJsonPrimitive()||!root.get("schema").getAsJsonPrimitive().isNumber()||!"1".equals(root.get("schema").getAsString())) throw new IllegalArgumentException("Unknown profile format");
                if(!root.get("active").isJsonPrimitive()||!root.get("active").getAsJsonPrimitive().isString())throw new IllegalArgumentException("Invalid active profile");String active = root.get("active").getAsString();
                var profiles = new LinkedHashMap<String, Map<String, String>>();
                for (var entry : root.getAsJsonObject("profiles").entrySet()) {
                    String name = validateName(entry.getKey());
                    if (!name.equals(entry.getKey()) || profiles.keySet().stream().anyMatch(name::equalsIgnoreCase))
                        throw new IllegalArgumentException("Invalid or duplicate profile name");
                    var map = new LinkedHashMap<String, String>();
                    for (var item : entry.getValue().getAsJsonObject().entrySet()) {
                        if(!item.getValue().isJsonPrimitive()||!item.getValue().getAsJsonPrimitive().isString())throw new IllegalArgumentException("Invalid trust fingerprint type");String hash = item.getValue().getAsString();
                        if (!safeJar(item.getKey()) || !validHash(hash))
                            throw new IllegalArgumentException("Invalid extension trust record");
                        map.put(item.getKey(), hash);
                    }
                    profiles.put(name, map);
                }
                if (!profiles.containsKey(active)) throw new IllegalArgumentException("Missing active profile");
                var preferences=new LinkedHashMap<String,ProfilePreferences>();
                if(root.has("workbenchPreferences")){
                    for(var entry:root.getAsJsonObject("workbenchPreferences").entrySet()){
                        if(!profiles.containsKey(entry.getKey()))throw new IllegalArgumentException("Preferences for missing profile");
                        var value=ProfilePreferences.fromJson(entry.getValue().getAsJsonObject());
                        if(!value.isEmpty())preferences.put(entry.getKey(),value);
                    }
                }
                return new ExtensionProfiles(file, active, profiles, expected,preferences);
            } catch (RuntimeException ex) {
                throw new IOException("Invalid extension profiles.json; restore or repair it before enabling extensions.", ex);
            }
        }
        // Legacy file is left unchanged, so migration does not destroy prior trust records.
        var legacy = new LinkedHashMap<String, String>();
        Path enabled = directory.resolve("enabled.txt");
        if(Files.exists(enabled,java.nio.file.LinkOption.NOFOLLOW_LINKS)&&(!Files.isRegularFile(enabled,java.nio.file.LinkOption.NOFOLLOW_LINKS)||Files.size(enabled)>MANIFEST_LIMIT))throw new IOException("Legacy extension trust file is not an ordinary bounded file");
        if (Files.isRegularFile(enabled,java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
            for (String line : Files.readAllLines(enabled)) {
                String[] parts = line.split("\\t", 2);
                if (parts.length == 2 && safeJar(parts[0]) && validHash(parts[1])) legacy.put(parts[0], parts[1]);
            }
        }
        var profiles = new LinkedHashMap<String, Map<String, String>>();
        profiles.put(DEFAULT, legacy);
        var result = new ExtensionProfiles(file, DEFAULT, profiles, expected,Map.of());
        result.commit(DEFAULT, profiles);
        return result;
    }

    String active() { return active; }
    List<String> names() { return List.copyOf(profiles.keySet()); }
    Map<String, String> enabled() { return Collections.unmodifiableMap(profiles.get(active)); }
    Map<String, String> enabled(String profile) {
        if (!profiles.containsKey(profile)) throw new IllegalArgumentException("Unknown profile: " + profile);
        return Collections.unmodifiableMap(profiles.get(profile));
    }

    ProfilePreferences preferences() { return preferences.getOrDefault(active,ProfilePreferences.EMPTY); }
    ProfilePreferences preferences(String profile) {
        if(!profiles.containsKey(profile))throw new IllegalArgumentException("Unknown profile: "+profile);
        return preferences.getOrDefault(profile,ProfilePreferences.EMPTY);
    }

    void savePreferences(String expectedActive,ProfilePreferences expectedValue,ProfilePreferences edited)throws IOException {
        if(!active.equals(expectedActive)||!preferences().equals(expectedValue))
            throw new IOException("Active profile or its preferences changed; reopen Profile Preferences.");
        var next=new LinkedHashMap<>(preferences);
        if(edited.isEmpty())next.remove(active);else next.put(active,edited);
        // Same short version-checked transaction as trust records; no extension enablement changes.
        commit(active,copy(),next);
    }

    private LinkedHashMap<String, Map<String, String>> copy() {
        var result = new LinkedHashMap<String, Map<String, String>>();
        profiles.forEach((name, enabled) -> result.put(name, new LinkedHashMap<>(enabled)));
        return result;
    }

    void create(String name, boolean copyActive) throws IOException {
        name = validateName(name);
        if (profiles.keySet().stream().anyMatch(name::equalsIgnoreCase))
            throw new IllegalArgumentException("A profile with that name exists.");
        var next = copy();
        next.put(name, copyActive ? new LinkedHashMap<>(enabled()) : new LinkedHashMap<>());
        var nextPreferences=new LinkedHashMap<>(preferences);
        if(copyActive&&!preferences().isEmpty())nextPreferences.put(name,preferences());
        commit(name,next,nextPreferences);
    }

    /** Import preferences into a new inactive profile, without copying trust or switching the current workspace. */
    record ImportReceipt(String name,ProfilePreferences preferences,TextFileIO.Version version) {}
    ImportReceipt importPreferences(String name, ProfilePreferences imported) throws IOException {
        name=validateName(name);
        if(profiles.keySet().stream().anyMatch(name::equalsIgnoreCase))throw new IllegalArgumentException("A profile with that name exists.");
        var next=copy();next.put(name,new LinkedHashMap<>());
        var nextPreferences=new LinkedHashMap<>(preferences);
        if(!imported.isEmpty())nextPreferences.put(name,imported);
        commit(active,next,nextPreferences);
        return new ImportReceipt(name,imported,expected);
    }
    /** Roll back only the exact untouched inactive import. Any intervening manifest write invalidates the receipt. */
    void rollbackImport(ImportReceipt receipt)throws IOException {
        Objects.requireNonNull(receipt);
        if(!Objects.equals(expected,receipt.version())||receipt.name().equals(active)||!profiles.containsKey(receipt.name())
                ||!enabled(receipt.name()).isEmpty()||!preferences(receipt.name()).equals(receipt.preferences()))
            throw new IOException("Profile changed since import; nothing was removed.");
        var next=copy();next.remove(receipt.name());
        var nextPreferences=new LinkedHashMap<>(preferences);nextPreferences.remove(receipt.name());
        commit(active,next,nextPreferences);
    }
    void rename(String name) throws IOException {
        name = validateName(name);
        if (name.equals(active)) return;
        final String newName = name;
        if (profiles.keySet().stream().anyMatch(p -> !p.equals(active) && p.equalsIgnoreCase(newName)))
            throw new IllegalArgumentException("A profile with that name exists.");
        var next = new LinkedHashMap<String, Map<String, String>>();
        profiles.forEach((p, enabled) -> next.put(p.equals(active) ? newName : p, new LinkedHashMap<>(enabled)));
        var nextPreferences=new LinkedHashMap<>(preferences);
        ProfilePreferences renamed=nextPreferences.remove(active);
        if(renamed!=null)nextPreferences.put(newName,renamed);
        commit(newName,next,nextPreferences);
    }

    void deleteActive() throws IOException {
        if (profiles.size() == 1) throw new IllegalArgumentException("Keep at least one extension profile.");
        var next = copy();
        next.remove(active);
        var nextPreferences=new LinkedHashMap<>(preferences);
        nextPreferences.remove(active);
        commit(next.keySet().iterator().next(),next,nextPreferences);
    }

    void select(String name) throws IOException {
        if (!profiles.containsKey(name)) throw new IllegalArgumentException("Unknown profile: " + name);
        if (!active.equals(name)) commit(name, copy());
    }

    void enable(String jar, String hash) throws IOException {
        if (!safeJar(jar) || !validHash(hash)) throw new IllegalArgumentException("Invalid extension trust record");
        var next = copy();
        next.get(active).put(jar, hash);
        commit(active, next);
    }

    void disable(String jar) throws IOException {
        var next = copy();
        next.get(active).remove(jar);
        commit(active, next);
    }

    Set<String> replaceVerifiedDigest(String jar,String oldHash,String newHash,Set<String> only) throws IOException{
        if(!safeJar(jar)||!validHash(oldHash)||!validHash(newHash))throw new IllegalArgumentException("Invalid extension digest");
        var next=copy();var changed=new LinkedHashSet<String>();
        next.forEach((profile,enabled)->{
            if((only==null||only.contains(profile))&&oldHash.equals(enabled.get(jar))){
                enabled.put(jar,newHash);changed.add(profile);
            }
        });
        if(!changed.isEmpty())commit(active,next);else checkCurrent();
        return Set.copyOf(changed);
    }

    void removeEverywhere(String jar)throws IOException{
        var next=copy();boolean changed=false;
        for(var enabled:next.values())changed|=enabled.remove(jar)!=null;
        if(changed)commit(active,next);else checkCurrent();
    }

    private void commit(String newActive, Map<String, Map<String, String>> next) throws IOException {
        commit(newActive,next,new LinkedHashMap<>(preferences));
    }

    private void commit(String newActive, Map<String, Map<String, String>> next,Map<String,ProfilePreferences> nextPreferences) throws IOException {
        var root = new JsonObject();
        root.addProperty("schema", 1);
        root.addProperty("active", newActive);
        var manifests = new JsonObject();
        next.forEach((name, enabled) -> {
            var manifest = new JsonObject();
            enabled.forEach(manifest::addProperty);
            manifests.add(name, manifest);
        });
        root.add("profiles", manifests);
        if(!nextPreferences.isEmpty()){
            var workbench=new JsonObject();
            nextPreferences.forEach((name,value)->workbench.add(name,value.toJson()));
            root.add("workbenchPreferences",workbench);
        }
        String manifest = new GsonBuilder().setPrettyPrinting().create().toJson(root) + "\n";if(manifest.getBytes(StandardCharsets.UTF_8).length>MANIFEST_LIMIT)throw new IOException("Extension profile manifest exceeds size limit");
        // Serialize only the short commit across Frame windows/processes. A simple
        // version comparison alone has a race between rechecking and replacing the
        // file. Never wait on the EDT or delete another window's lock file.
        Path lockPath = file.resolveSibling(".profiles.lock");
        try (var channel = FileChannel.open(lockPath, StandardOpenOption.CREATE, StandardOpenOption.WRITE,java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
            FileLock lock;
            try { lock = channel.tryLock(); }
            catch (OverlappingFileLockException occupied) { throw busy(); }
            if (lock == null) throw busy();
            try (lock) {
                // Never silently merge or restore stale trust decisions.
                checkCurrent();
                try { TextFileIO.write(file, manifest, expected); }
                catch (IOException failure) {
                    try { checkCurrent(); }
                    catch (IOException conflict) { conflict.addSuppressed(failure); throw conflict; }
                    throw failure;
                }
                var written = TextFileIO.version(file);
                if (!written.exists() || !hash(manifest).equals(written.sha256())) throw changed();
                expected = written;
                active = newActive;
                profiles = next;
                preferences = nextPreferences;
            }
        }
    }

    void requireCurrent() throws IOException {checkCurrent();}
    private void checkCurrent() throws IOException {
        if(Files.exists(file,java.nio.file.LinkOption.NOFOLLOW_LINKS)&&(!Files.isRegularFile(file,java.nio.file.LinkOption.NOFOLLOW_LINKS)||Files.size(file)>MANIFEST_LIMIT))throw changed();
        if (!expected.equals(TextFileIO.version(file))) throw changed();
    }

    private static IOException busy() {
        return new IOException("Another Frame window is changing extension profiles; retry shortly.");
    }

    private static IOException changed() {
        return new IOException("Extension profiles changed on disk; reopen Frame Editor before changing profiles.");
    }

    private static String hash(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }
}
