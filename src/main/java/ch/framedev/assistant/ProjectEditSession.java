package ch.framedev.assistant;

import ch.framedev.editor.TextFileIO;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;

/**
 * Conservative assistant transaction. Only explicitly selected UTF-8 files are copied.
 * The staging directory is NOT a process sandbox: callers must independently confine agents.
 * No live source writes occur before an explicit, current review is accepted.
 */
public final class ProjectEditSession implements AutoCloseable {
    public enum Kind { MODIFY, CREATE }
    public record Change(Path relativePath, Kind kind, String before, String after) {}
    public record Review(List<Change> changes) {
        public Review { changes = List.copyOf(changes); }
    }
    private record Snapshot(String text, TextFileIO.Version version) {}
    private record Written(Change change, TextFileIO.Version version) {}

    private static final int MAX_FILES = 128, MAX_FILE = 512 * 1024, MAX_TOTAL = 8 * 1024 * 1024;
    private static final Set<String> EXCLUDED_DIRS = Set.of("target","build","out","dist","node_modules","vendor","__pycache__","venv","backup","backups");
    private static final Set<String> GENERATED_DIRS = Set.of("target","build","out","dist","node_modules","__pycache__",
            ".gradle",".kotlin",".pytest_cache",".mypy_cache",".ruff_cache");
    private final Path root, staging;
    private final Map<Path,Snapshot> baseline = new LinkedHashMap<>();
    private Review latestReview;
    private boolean closed, applied, cleanupComplete;
    private final BasicFileAttributes stagingIdentity;
    private static final int CLEANUP_ATTEMPTS=3;

    private ProjectEditSession(Path root, Path staging) throws IOException {
        this.root=root;this.staging=staging;
        stagingIdentity=Files.readAttributes(staging,BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
    }

    public static ProjectEditSession create(Path projectRoot, Collection<Path> files) throws IOException {
        Path root = projectRoot.toRealPath();
        if (!Files.isDirectory(root)) throw new IOException("Select a project directory first");
        if (files.size() > MAX_FILES) throw new IOException("Too many selected source files");
        var session = new ProjectEditSession(root, Files.createTempDirectory("frame-assistant-").toRealPath());
        try {
            long total=0;
            for (Path selected : files) {
                Path relative = relative(root,projectRoot,selected);
                if (session.baseline.containsKey(relative)) continue;
                Path source = safe(root,relative);
                if(!Files.isRegularFile(source,LinkOption.NOFOLLOW_LINKS) || Files.size(source)>MAX_FILE)
                    throw new IOException("Unsupported selected file: "+relative);
                var version = TextFileIO.version(source);
                if(!source.equals(version.target())) throw new IOException("Selected file path changed: "+relative);
                if (!version.exists()) throw new IOException("Selected file no longer exists: "+relative);
                String text = readText(source);
                if (!version.equals(TextFileIO.version(source))) throw new IOException("Selected file changed: "+relative);
                total += version.size();
                if (total > MAX_TOTAL) throw new IOException("Selected context exceeds size limit");
                session.baseline.put(relative,new Snapshot(text,version));
                Path target = session.staging.resolve(relative);
                Files.createDirectories(target.getParent());
                Files.writeString(target,text,StandardOpenOption.CREATE_NEW);
            }
            return session;
        } catch (IOException | RuntimeException ex) {
            try { session.close(); } catch(IOException cleanup) {ex.addSuppressed(cleanup);}
            throw ex;
        }
    }

    /** Bounded suggestions only; caller must obtain authorization before copying/disclosing files. */
    public static List<Path> suggestedFiles(Path projectRoot) throws IOException {
        Path root=projectRoot.toRealPath();
        var result=new ArrayList<Path>();
        final long[] bytes={0}, visited={0}, inspected={0};
        Files.walkFileTree(root,EnumSet.noneOf(FileVisitOption.class),24,new SimpleFileVisitor<>() {
            @Override public FileVisitResult preVisitDirectory(Path dir,BasicFileAttributes attrs) {
                if (++visited[0]>10000 || result.size()>=MAX_FILES) return FileVisitResult.TERMINATE;
                return dir.equals(root)||allowed(root.relativize(dir))?FileVisitResult.CONTINUE:FileVisitResult.SKIP_SUBTREE;
            }
            @Override public FileVisitResult visitFile(Path file,BasicFileAttributes attrs) {
                if (++visited[0]>10000 || result.size()>=MAX_FILES) return FileVisitResult.TERMINATE;
                Path rel=root.relativize(file);
                if (attrs.isRegularFile() && !attrs.isSymbolicLink() && allowed(rel) && attrs.size()<=MAX_FILE
                        && bytes[0]+attrs.size()<=MAX_TOTAL) {
                    if(inspected[0]+attrs.size()>2L*MAX_TOTAL)return FileVisitResult.TERMINATE;
                    inspected[0]+=attrs.size();
                    try { readText(file);result.add(rel);bytes[0]+=attrs.size(); } catch(IOException ignored) {}
                }
                return FileVisitResult.CONTINUE;
            }
            @Override public FileVisitResult visitFileFailed(Path file,IOException error) {return FileVisitResult.CONTINUE;}
        });
        result.sort(Comparator.comparing(Path::toString));
        return List.copyOf(result);
    }

    public Path stagingRoot() { return staging; }
    public synchronized Map<Path,String> readOnlyContext() {
        var result=new LinkedHashMap<Path,String>();
        baseline.forEach((p,s)->result.put(p,s.text()));
        return Collections.unmodifiableMap(result);
    }

    /** Store a proposed full text replacement in the isolated workspace, never in the project. */
    public synchronized void stageText(Path relativePath,String content) throws IOException {
        ensureActive();
        Objects.requireNonNull(content);
        if (relativePath.isAbsolute() || !allowed(relativePath) || !relativePath.equals(relativePath.normalize()))
            throw new IOException("Forbidden staged path");
        if (content.getBytes(StandardCharsets.UTF_8).length>MAX_FILE || content.indexOf(0)>=0)
            throw new IOException("Unsupported staged text");
        Path live=safe(root,relativePath);
        if (!baseline.containsKey(relativePath) && Files.exists(live,LinkOption.NOFOLLOW_LINKS))
            throw new IOException("Cannot modify an unselected file: "+relativePath);
        Path target=safe(staging,relativePath);
        Path parent=relativePath.getParent();
        if(parent!=null) {
            Path partial=Path.of("");
            for(Path part:parent) {
                partial=partial.resolve(part);
                Path directory=safe(staging,partial);
                if(!Files.exists(directory,LinkOption.NOFOLLOW_LINKS))Files.createDirectory(directory);
                else if(!Files.isDirectory(directory,LinkOption.NOFOLLOW_LINKS))throw new IOException("Not a staged directory");
            }
        }
        Files.writeString(target,content,StandardOpenOption.CREATE,StandardOpenOption.TRUNCATE_EXISTING,StandardOpenOption.WRITE,LinkOption.NOFOLLOW_LINKS);
        latestReview=null;
        scan();
    }
    public synchronized Review review() throws IOException {
        ensureActive();
        latestReview = new Review(scan());
        return latestReview;
    }

    private List<Change> scan() throws IOException {
        var seen=new HashSet<Path>();
        var changes=new ArrayList<Change>();
        long[] bytes={0};
        int[] visited={0};
        Files.walkFileTree(staging,EnumSet.noneOf(FileVisitOption.class),24,new SimpleFileVisitor<>() {
            @Override public FileVisitResult preVisitDirectory(Path dir,BasicFileAttributes attrs) throws IOException {
                if (++visited[0]>10000) throw new IOException("Staging has too many paths");
                if (!dir.equals(staging)) {
                    // Build/test output is never imported into the project. Do not
                    // traverse generated subtrees (including any contained links).
                    if (GENERATED_DIRS.contains(dir.getFileName().toString().toLowerCase(Locale.ROOT))
                            && !attrs.isSymbolicLink()) return FileVisitResult.SKIP_SUBTREE;
                    safe(staging,staging.relativize(dir));
                }
                return FileVisitResult.CONTINUE;
            }
            @Override public FileVisitResult visitFile(Path file,BasicFileAttributes attrs) throws IOException {
                if (++visited[0]>10000 || seen.size()>=MAX_FILES) throw new IOException("Staging contains too many files");
                Path rel=staging.relativize(file);
                safe(staging,rel);
                if (!attrs.isRegularFile() || attrs.isSymbolicLink()) throw new IOException("Unsupported staged file: "+rel);
                String text=readText(file);
                bytes[0]+=attrs.size();
                if(bytes[0]>MAX_TOTAL) throw new IOException("Staging exceeds size limit");
                seen.add(rel);
                Snapshot before=baseline.get(rel);
                if (before == null) changes.add(new Change(rel,Kind.CREATE,"",text));
                else if (!before.text().equals(text)) changes.add(new Change(rel,Kind.MODIFY,before.text(),text));
                return FileVisitResult.CONTINUE;
            }
        });
        if (!seen.containsAll(baseline.keySet())) throw new IOException("Assistant deleted or moved a selected file; deletion is not allowed");
        changes.sort(Comparator.comparing(c->c.relativePath().toString()));
        return List.copyOf(changes);
    }

    @FunctionalInterface interface FileWriter { void write(Path path, String text, TextFileIO.Version expected) throws IOException; }

    /** Apply exactly the reviewed changes; no new edits, overwrites of dirty buffers or deletions. */
    public synchronized void apply(Review reviewed, Collection<Path> dirtyFiles) throws IOException {
        apply(reviewed,dirtyFiles,TextFileIO::write);
    }

    synchronized void apply(Review reviewed, Collection<Path> dirtyFiles, FileWriter writer) throws IOException {
        applySelected(reviewed,reviewed==null?List.of():reviewed.changes().stream().map(Change::relativePath).toList(),dirtyFiles,writer);
    }

    /**
     * Accept only explicitly chosen relative paths from the exact latest full
     * review. All staged changes must still match that review, including omitted
     * files. The transaction is consumed; unselected changes are never written.
     */
    public synchronized void applySelected(Review reviewed,Collection<Path> selected,Collection<Path> dirtyFiles) throws IOException {
        applySelected(reviewed,selected,dirtyFiles,TextFileIO::write);
    }

    synchronized void applySelected(Review reviewed,Collection<Path> selected,Collection<Path> dirtyFiles,FileWriter writer) throws IOException {
        ensureActive();
        Objects.requireNonNull(dirtyFiles,"Caller must supply current dirty editor paths");
        if (reviewed == null || reviewed != latestReview || !reviewed.changes().equals(scan()))
            throw new IOException("Staging changed since review; review again");
        if(selected==null||selected.isEmpty())throw new IOException("Select at least one reviewed change");
        var reviewedPaths=new HashSet<Path>();
        reviewed.changes().forEach(change->reviewedPaths.add(change.relativePath()));
        var chosen=new HashSet<Path>();
        for(Path path:selected){
            if(path==null||!allowed(path)||!path.equals(path.normalize())||!reviewedPaths.contains(path)||!chosen.add(path))
                throw new IOException("Invalid or duplicate reviewed path: "+path);
        }
        var changes=reviewed.changes().stream().filter(change->chosen.contains(change.relativePath())).toList();
        var dirty=new HashSet<Path>();
        for (Path path:dirtyFiles) {
            Path full=(path.isAbsolute()?path:root.resolve(path)).toAbsolutePath().normalize();
            if (Files.exists(full,LinkOption.NOFOLLOW_LINKS)) full=full.toRealPath();
            dirty.add(full);
        }
        for (Change change:changes) preflight(change,dirty);
        var written=new ArrayList<Written>();
        var createdDirs=new ArrayList<Path>();
        try {
            for (Change change:changes) {
                Path target=preflight(change,dirty);
                createParents(change.relativePath(),createdDirs);
                target=preflight(change,dirty);
                var expected=change.kind()==Kind.MODIFY?baseline.get(change.relativePath()).version():TextFileIO.version(target);
                if(change.kind()==Kind.CREATE && expected.exists()) throw new IOException("File appeared during apply: "+change.relativePath());
                writer.write(target,change.after(),expected);
                var actual=TextFileIO.version(target);
                if(!readText(target).equals(change.after()) || !actual.equals(TextFileIO.version(target)))
                    throw new IOException("File independently changed during apply; not safe to rollback: "+change.relativePath());
                written.add(new Written(change,actual));
            }
            applied=true;
        } catch(IOException | RuntimeException failure) {
            Collections.reverse(written);
            for (Written w:written) try {
                Path target=safe(root,w.change().relativePath());
                if (!w.version().equals(TextFileIO.version(target))) throw new IOException("Cannot safely rollback independently changed file: "+w.change().relativePath());
                if (w.change().kind()==Kind.CREATE) Files.delete(target);
                else TextFileIO.write(target,w.change().before(),w.version());
            } catch(IOException ex) { failure.addSuppressed(ex); }
            Collections.reverse(createdDirs);
            for(Path dir:createdDirs) try {
                if(Files.isDirectory(dir,LinkOption.NOFOLLOW_LINKS) && dir.equals(safe(root,root.relativize(dir)))) Files.delete(dir);
            } catch(IOException ex) { failure.addSuppressed(ex); }
            latestReview=null;
            throw failure;
        }
    }

    private Path preflight(Change change,Set<Path> dirty) throws IOException {
        Path target=safe(root,change.relativePath());
        if (dirty.contains(target)) throw new IOException("Unsaved editor buffer would be overwritten: "+change.relativePath());
        if (change.kind()==Kind.CREATE) {
            if (Files.exists(target,LinkOption.NOFOLLOW_LINKS)) throw new IOException("Assistant cannot overwrite unselected file: "+change.relativePath());
        } else if (!baseline.get(change.relativePath()).version().equals(TextFileIO.version(target)))
            throw new IOException("Project file changed since review: "+change.relativePath());
        return target;
    }

    private void createParents(Path relative,List<Path> created) throws IOException {
        Path parent=relative.getParent();
        if(parent==null)return;
        Path partial=Path.of("");
        for(Path part:parent) {
            partial=partial.resolve(part);Path path=safe(root,partial);
            if (!Files.exists(path,LinkOption.NOFOLLOW_LINKS)) {Files.createDirectory(path);created.add(path);}
            else if (!Files.isDirectory(path,LinkOption.NOFOLLOW_LINKS)) throw new IOException("Not a directory: "+partial);
        }
    }

    private static String readText(Path file) throws IOException {
        if (!Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS) || Files.size(file)>MAX_FILE) throw new IOException("Not a supported small UTF-8 file: "+file.getFileName());
        byte[] bytes;
        try(var in=Files.newInputStream(file,LinkOption.NOFOLLOW_LINKS)){bytes=in.readNBytes(MAX_FILE+1);}
        if(bytes.length>MAX_FILE) throw new IOException("Oversized file");
        String text=StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes)).toString();
        if(text.indexOf('\0')>=0) throw new IOException("Binary file: "+file.getFileName());
        if(text.matches("(?s).*-----BEGIN [A-Z ]*PRIVATE KEY-----.*")
                || text.matches("(?s).*(?:gh[pousr]_[A-Za-z0-9]{30,}|github_pat_[A-Za-z0-9_]{30,}|sk-(?:proj-)?[A-Za-z0-9_-]{30,}).*"))
            throw new IOException("File contains a possible secret and cannot be staged: "+file.getFileName());
        return text;
    }

    private static Path relative(Path root,Path suppliedRoot,Path path) throws IOException {
        if (!path.equals(path.normalize())) throw new IOException("Forbidden project path: "+path);
        if(path.isAbsolute()) {
            Path absolute=path.toAbsolutePath();
            Path lexicalRoot=suppliedRoot.toAbsolutePath().normalize();
            if(absolute.startsWith(root)) path=root.relativize(absolute);
            else if(absolute.startsWith(lexicalRoot)) path=lexicalRoot.relativize(absolute);
            else {
                // macOS commonly spells the same temp root /var/... or /private/var/...
                // Resolve only candidate root ancestors; keep the relative components
                // intact so safe() still rejects symlinks within the authorized project.
                Path alias=null;
                for(Path ancestor=absolute.getParent();ancestor!=null;ancestor=ancestor.getParent()) {
                    if(Files.isDirectory(ancestor) && ancestor.toRealPath().equals(root)) {
                        alias=ancestor; break;
                    }
                }
                if(alias==null)throw new IOException("Selection outside project");
                path=alias.relativize(absolute);
            }
        }
        if (!allowed(path) || !path.equals(path.normalize())) throw new IOException("Forbidden project path: "+path);
        return path;
    }

    private static boolean allowed(Path relative) {
        if(relative.isAbsolute() || relative.toString().isBlank())return false;
        for(Path part:relative) {
            String name=part.toString().toLowerCase(Locale.ROOT);
            if(name.startsWith(".") || name.endsWith(".") || name.endsWith(" ") || name.contains(":")
                    || name.matches("(con|nul|prn|aux|com[1-9]|lpt[1-9])(\\..*)?")
                    || name.equals("..") || EXCLUDED_DIRS.contains(name)
                    || name.contains("secret") || name.contains("credential") || name.contains("password")
                    || name.contains("token") || name.startsWith("id_rsa") || name.startsWith("id_ed25519")
                    || name.equals("settings.xml") || name.equals("agents.md") || name.matches(".*\\.(pem|key|p12|pfx|jks|keystore|kdbx)$"))
                return false;
        }
        return true;
    }

    private static Path safe(Path root,Path rel) throws IOException {
        if(!allowed(rel)||!rel.equals(rel.normalize())) throw new IOException("Forbidden project path: "+rel);
        if(Files.isSymbolicLink(root)||!Files.isDirectory(root,LinkOption.NOFOLLOW_LINKS)) throw new IOException("Staging/project root no longer a directory");
        Path current=root;
        for(Path part:rel) {
            current=current.resolve(part);
            if(Files.isSymbolicLink(current))throw new IOException("Symbolic links are not allowed: "+rel);
            if(Files.exists(current,LinkOption.NOFOLLOW_LINKS) && !current.toRealPath().startsWith(root))
                throw new IOException("Path escapes project: "+rel);
        }
        return current;
    }

    private void ensureActive() throws IOException { if(closed||applied)throw new IOException("Assistant transaction is closed"); }

    @FunctionalInterface interface StagingDeleter { void delete(Path path) throws IOException; }
    private static final class StagingReplaced extends IOException {
        private static final long serialVersionUID = 1L;
        StagingReplaced(){super("Isolated workspace was replaced; refusing cleanup");}
    }

    // A successful cleanup is terminal. A failed cleanup never reopens the transaction,
    // but a later close may retry the original staging directory (e.g. a Windows file lock).
    @Override public synchronized void close() throws IOException { close(Files::deleteIfExists); }

    synchronized void close(StagingDeleter deleter) throws IOException {
        if(!closed){closed=true;latestReview=null;baseline.clear();}
        if(cleanupComplete)return;
        IOException failure=null;
        for(int attempt=0;attempt<CLEANUP_ATTEMPTS;attempt++){
            try{
                if(!ownedStagingExists()){cleanupComplete=true;return;}
                cleanup(deleter);
                if(ownedStagingExists())throw new IOException("Isolated workspace cleanup did not finish");
                cleanupComplete=true;return;
            }catch(StagingReplaced replaced){throw replaced;}
            catch(IOException ex){failure=ex;}
            if(attempt+1<CLEANUP_ATTEMPTS){
                try{Thread.sleep(50L*(attempt+1));}
                catch(InterruptedException interrupted){
                    Thread.currentThread().interrupt();
                    throw new IOException("Isolated workspace cleanup interrupted",interrupted);
                }
            }
        }
        throw failure;
    }

    private boolean ownedStagingExists() throws IOException {
        final BasicFileAttributes attrs;
        try{attrs=Files.readAttributes(staging,BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);}
        catch(NoSuchFileException absent){return false;}
        boolean same=stagingIdentity.fileKey()!=null
                ?Objects.equals(stagingIdentity.fileKey(),attrs.fileKey())
                :Objects.equals(stagingIdentity.creationTime(),attrs.creationTime());
        if(!same||!attrs.isDirectory()||attrs.isSymbolicLink()||!staging.equals(staging.toRealPath()))
            throw new StagingReplaced();
        return true;
    }

    private void cleanup(StagingDeleter deleter) throws IOException {
        // Never follow a link or a directory alias into another location.
        Files.walkFileTree(staging,new SimpleFileVisitor<>() {
            @Override public FileVisitResult preVisitDirectory(Path dir,BasicFileAttributes attrs)throws IOException{
                if(!dir.startsWith(staging)||!dir.equals(dir.toRealPath()))throw new StagingReplaced();
                if(dir.equals(staging)&&!ownedStagingExists())throw new NoSuchFileException(staging.toString());
                return FileVisitResult.CONTINUE;
            }
            @Override public FileVisitResult visitFile(Path file,BasicFileAttributes attrs) throws IOException {
                if(!file.startsWith(staging)||!file.getParent().equals(file.getParent().toRealPath()))throw new StagingReplaced();
                deleter.delete(file);return FileVisitResult.CONTINUE;
            }
            @Override public FileVisitResult postVisitDirectory(Path dir,IOException error) throws IOException {
                if(error!=null)throw error;
                if(!dir.startsWith(staging)||!dir.equals(dir.toRealPath()))throw new StagingReplaced();
                if(dir.equals(staging)&&!ownedStagingExists())return FileVisitResult.CONTINUE;
                deleter.delete(dir);return FileVisitResult.CONTINUE;
            }
        });
    }
}
