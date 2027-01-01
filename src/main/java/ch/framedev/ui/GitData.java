package ch.framedev.ui;

import ch.framedev.config.Platform;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;

final class GitData {
    static final int LIMIT = 4_000_000;
    record Change(String code, String path, String original) {
        boolean conflicted() {
            return Set.of("DD", "AU", "UD", "UA", "DU", "AA", "UU").contains(code);
        }
        boolean untracked() { return code.equals("??"); }
        boolean working() { return untracked() || (!conflicted() && code.charAt(1) != ' '); }
        boolean staged() { return !untracked() && code.charAt(0) != ' ' && !conflicted(); }
        @Override public String toString() {
            return code + "  " + (original == null ? path : original + " → " + path);
        }
    }
    record Commit(String hash, String shortHash, String date, String author, String subject) {
        @Override public String toString() {
            return shortHash + "  " + date + "  " + subject + "  —  " + author;
        }
    }
    record Snapshot(Path root, String branch, List<Change> changes, List<Commit> history) {}
    record Merge(String current, String base, String ours, String theirs) {}

    static byte[] run(Path root, String... args) throws Exception {return runWithInput(root,null,args);}

    private static byte[] runWithInput(Path root, byte[] input, String... args) throws Exception {
        var cmd = new ArrayList<>(List.of("git", "--no-pager", "--literal-pathspecs"));
        cmd.addAll(List.of(args));
        var builder = Platform.process(cmd).directory(root.toFile()).redirectErrorStream(false);
        builder.environment().put("GIT_TERMINAL_PROMPT", "0");
        builder.environment().put("GIT_OPTIONAL_LOCKS", "0");
        builder.environment().put("LC_ALL","C");
        var process = builder.start();
        var stderr=new java.util.concurrent.FutureTask<byte[]>(()->process.getErrorStream().readNBytes(LIMIT+1));
        Thread.startVirtualThread(stderr);
        var writer=new java.util.concurrent.FutureTask<Void>(() -> {
            try(var out=process.getOutputStream()){if(input!=null)out.write(input);}
            return null;
        });
        Thread.startVirtualThread(writer);
        // Read concurrently so a stuck Git process cannot hold the background worker forever.
        var result = new java.util.concurrent.FutureTask<byte[]>(
                () -> process.getInputStream().readNBytes(LIMIT + 1));
        Thread.startVirtualThread(result);
        try {
            byte[] bytes;
            try { bytes = result.get(30, TimeUnit.SECONDS); }
            catch (java.util.concurrent.TimeoutException ex) {
                throw new IOException("Git command timed out", ex);
            }
            if (bytes.length > LIMIT) throw new IOException("Git output exceeds the 4 MB display limit");
            if (!process.waitFor(10, TimeUnit.SECONDS)) throw new IOException("Git command timed out");
            if (process.exitValue() != 0)
                throw new IOException(sanitize(new String(stderr.get(5,TimeUnit.SECONDS),StandardCharsets.UTF_8)+"\n"+new String(bytes,StandardCharsets.UTF_8)).strip());
            writer.get(5,TimeUnit.SECONDS);
            return bytes;
        } catch(InterruptedException cancelled) {
            Thread.currentThread().interrupt();throw cancelled;
        } finally {
            boolean interrupted=Thread.interrupted();
            try{
                if(process.isAlive()){
                    process.descendants().forEach(ProcessHandle::destroyForcibly);process.destroyForcibly();
                    // Windows retains the process working-directory handle until exit. Reap it
                    // before a cancelled dock/temporary repository is considered idle.
                    process.waitFor(3,TimeUnit.SECONDS);
                }
            }catch(InterruptedException cancelled){interrupted=true;}
            finally{
                try{process.getInputStream().close();}catch(IOException ignored){}
                try{process.getErrorStream().close();}catch(IOException ignored){}
                try{process.getOutputStream().close();}catch(IOException ignored){}
                writer.cancel(true);stderr.cancel(true);result.cancel(true);
                if(interrupted)Thread.currentThread().interrupt();
            }
        }
    }

    private static String sanitize(String value){
        return value.replaceAll("(?i)(https?://)[^/@\\s]+@", "$1[redacted]@")
                .replaceAll("(?i)(gh[pousr]_[A-Za-z0-9_]+|github_pat_[A-Za-z0-9_]+|Bearer +[A-Za-z0-9_.-]+)","[redacted]");
    }
    static String git(Path root, String... args) throws Exception {
        return new String(run(root, args), StandardCharsets.UTF_8);
    }

    static List<Change> changes(String porcelain) {
        var entries = porcelain.split("\\x00", -1);
        var result = new ArrayList<Change>();
        for (int i = 0; i < entries.length; i++) {
            String entry = entries[i];
            if (entry.length() < 4) continue;
            String code = entry.substring(0, 2), path = entry.substring(3);
            String original = null;
            if ((code.indexOf('R') >= 0 || code.indexOf('C') >= 0) && i + 1 < entries.length)
                original = entries[++i];
            result.add(new Change(code, path, original));
        }
        return List.copyOf(result);
    }

    static List<Commit> history(String output) {
        var fields = output.split("\\x00", -1);
        var result = new ArrayList<Commit>();
        for (int i = 0; i + 4 < fields.length; i += 5) {
            String hash = fields[i].strip();
            if (hash.matches("[a-f0-9]{40,64}"))
                result.add(new Commit(hash, fields[i+1], fields[i+2], fields[i+3], fields[i+4]));
        }
        return List.copyOf(result);
    }

    static Snapshot snapshot(Path project) throws Exception {
        Path root = Path.of(git(project, "rev-parse", "--show-toplevel").strip()).toRealPath();
        String status = git(root, "status", "--porcelain=v1", "-z", "--branch", "--untracked-files=all");
        int first=status.indexOf(0);
        if(first<0||!status.startsWith("## "))throw new IOException("Git status did not report a branch");
        String branch=status.substring(3,first);
        var changes=changes(status.substring(first+1));
        List<Commit> history;
        try {
            history = history(git(root, "log", "-100", "-z",
                    "--format=%H%x00%h%x00%as%x00%an%x00%s"));
        } catch (IOException ex) {
            // A newly initialized repository has no HEAD until its first commit.
            if (!branch.startsWith("No commits yet")) throw ex;
            history = List.of();
        }
        return new Snapshot(root, branch, changes, history);
    }

    static Path path(Path root, String relative) throws IOException {
        Path file = root.resolve(relative).normalize();
        if (!file.startsWith(root)) throw new IOException("Path outside repository");
        Path real = file.toRealPath();
        if (!real.equals(file) || !Files.isRegularFile(real, LinkOption.NOFOLLOW_LINKS))
            throw new IOException("Only regular files inside the repository can be opened");
        return real;
    }

    static String readText(Path file) throws IOException {
        if (Files.size(file) > LIMIT) throw new IOException("File exceeds the 4 MB display limit");
        try (var in = Files.newInputStream(file)) {
            byte[] bytes = in.readNBytes(LIMIT + 1);
            if (bytes.length > LIMIT) throw new IOException("File exceeds the 4 MB display limit");
            return text(bytes);
        }
    }

    static String text(byte[] bytes) throws IOException {
        String value = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();
        if (value.indexOf(0) >= 0) throw new IOException("Binary file cannot be edited as text");
        return value;
    }

    enum Side { STAGED, WORKING }
    record Hunk(String header,String patch) {
        @Override public String toString(){return header;}
    }
    record Patch(String path,Side side,String text,String header,List<Hunk> hunks) {
        Patch {hunks=List.copyOf(hunks);}
    }

    static String diff(Path root, Change change) throws Exception {
        if (change.untracked()) return "Untracked file: " + change.path() + "\n\n" + readText(path(root, change.path()));
        String staged = diff(root,change,Side.STAGED,false);
        String working = diff(root,change,Side.WORKING,false);
        return "STAGED\n" + (staged.isBlank() ? "(no changes)\n" : staged)
                + "\nWORKING TREE\n" + (working.isBlank() ? "(no changes)\n" : working);
    }

    static String diff(Path root,Change change,Side side,boolean ignoreWhitespace)throws Exception{
        if(change.untracked())return side==Side.STAGED?"": "Untracked file: "+change.path()+"\n\n"+readText(path(root,change.path()));
        var args=new ArrayList<>(List.of("diff","--no-ext-diff","--no-textconv","--no-color","--src-prefix=a/","--dst-prefix=b/","--full-index","--unified=3"));
        if(side==Side.STAGED)args.add("--cached");
        if(ignoreWhitespace)args.add("--ignore-space-change");
        args.add("--");
        if(change.original()!=null)args.add(change.original());
        args.add(change.path());
        return text(run(root,args.toArray(String[]::new)));
    }

    /** Only ordinary UTF-8 regular-file modifications are eligible. Mode/rename/binary/add/delete changes remain whole-file actions. */
    static Patch patch(Path root,Change change,Side side)throws Exception{
        return patch(change,side,diff(root,change,side,false));
    }
    static Patch patch(Change change,Side side,String full){
        if(change.conflicted()||change.untracked()||change.original()!=null||change.code().charAt(side==Side.STAGED?0:1)!='M')
            return new Patch(change.path(),side,full,"",List.of());
        int first=full.indexOf("\n@@ ");
        if(first<0||!full.startsWith("diff --git "))return new Patch(change.path(),side,full,"",List.of());
        String header=full.substring(0,first+1);
        var headers=header.lines().toList();
        if(headers.size()!=4||!headers.get(1).matches("index [a-f0-9]+\\.\\.[a-f0-9]+ 100(?:644|755)")||!headers.get(2).startsWith("--- ")||!headers.get(3).startsWith("+++ "))
            return new Patch(change.path(),side,full,"",List.of());
        var matcher=java.util.regex.Pattern.compile("(?m)^@@ [^\\r\\n]*").matcher(full);
        var starts=new ArrayList<Integer>();var labels=new ArrayList<String>();
        while(matcher.find()){starts.add(matcher.start());labels.add(matcher.group());}
        if(starts.size()>1000)return new Patch(change.path(),side,full,"",List.of());
        var hunks=new ArrayList<Hunk>();
        for(int i=0;i<starts.size();i++)hunks.add(new Hunk(labels.get(i),full.substring(starts.get(i),i+1==starts.size()?full.length():starts.get(i+1))));
        return new Patch(change.path(),side,full,header,hunks);
    }

    /** Re-read the current patch before mutating only the index. Git applies the exact reviewed hunk atomically. */
    static void applyHunk(Path root,Patch reviewed,int number)throws Exception{
        if(number<0||number>=reviewed.hunks().size())throw new IOException("Select an eligible hunk");
        var current=changes(git(root,"status","--porcelain=v1","-z","--untracked-files=all","--",reviewed.path())).stream()
                .filter(c->c.path().equals(reviewed.path())).findFirst().orElseThrow(()->new IOException("File status changed; refresh"));
        Patch latest=patch(root,current,reviewed.side());
        if(!latest.equals(reviewed))throw new IOException("The diff changed since review; refresh before staging");
        var args=new ArrayList<>(List.of("apply","--cached","--whitespace=nowarn"));
        if(reviewed.side()==Side.STAGED)args.add("--reverse");
        args.add("-");
        byte[] bytes=(reviewed.header()+reviewed.hunks().get(number).patch()).getBytes(StandardCharsets.UTF_8);
        runWithInput(root,bytes,args.toArray(String[]::new));
    }

    static List<Commit> fileHistory(Path root,String path)throws Exception{
        return history(git(root,"log","--follow","-100","-z","--format=%H%x00%h%x00%as%x00%an%x00%s","--",path));
    }

    static List<Commit> filterHistory(List<Commit> history,String query,String author,String from,String to){
        String q=query.strip().toLowerCase(Locale.ROOT),who=author.strip().toLowerCase(Locale.ROOT);
        java.time.LocalDate first=from.isBlank()?null:java.time.LocalDate.parse(from.strip());
        java.time.LocalDate last=to.isBlank()?null:java.time.LocalDate.parse(to.strip());
        if(first!=null&&last!=null&&first.isAfter(last))throw new IllegalArgumentException("From date must not be after To date");
        return history.stream().filter(c->{
            if(!c.author().toLowerCase(Locale.ROOT).contains(who))return false;
            if(!q.isEmpty()&&!c.toString().toLowerCase(Locale.ROOT).contains(q)&&!c.hash().contains(q))return false;
            if(first==null&&last==null)return true;
            try{var date=java.time.LocalDate.parse(c.date());return (first==null||!date.isBefore(first))&&(last==null||!date.isAfter(last));}
            catch(java.time.format.DateTimeParseException invalid){return false;}
        }).toList();
    }

    record Branches(String current,List<String> local,List<String> remotes,String upstreamRemote,String upstreamRef){}
    static Branches branches(Path root)throws Exception{
        String current=git(root,"branch","--show-current").strip();
        var local=git(root,"for-each-ref","--format=%(refname:short)","refs/heads").lines().filter(s->!s.isBlank()).toList();
        var remotes=git(root,"remote").lines().filter(s->!s.isBlank()).toList();
        String remote="",ref="";
        if(!current.isBlank()){
            var info=git(root,"for-each-ref","--format=%(upstream:remotename)%00%(upstream:remoteref)","refs/heads/"+current).strip().split("\\x00",-1);
            if(info.length==2){remote=info[0];ref=info[1];}
            if(!remotes.contains(remote)||remote.startsWith("-")||!ref.startsWith("refs/heads/")){remote="";ref="";}
        }
        return new Branches(current,local,remotes,remote,ref);
    }
    private static void clean(Path root)throws Exception{
        if(!git(root,"status","--porcelain=v1","-z","--untracked-files=all").isEmpty())
            throw new IOException("Commit or safely resolve existing staged, working and untracked changes before switching branches or pulling.");
    }
    static String switchBranch(Path root,String branch,boolean create)throws Exception{
        if(branch.isBlank()||branch.startsWith("-")||branch.equals("@")||branch.startsWith("@{"))throw new IOException("Invalid branch name");
        git(root,"check-ref-format","--branch",branch);
        var local=branches(root).local();
        if(create&&local.contains(branch)||!create&&!local.contains(branch))throw new IOException("Branch list changed; refresh");
        clean(root);
        if(create)git(root,"switch","--no-guess","-c",branch);else git(root,"switch","--no-guess","--",branch);
        return "Switched to "+branch;
    }
    static String fetch(Path root,String remote)throws Exception{
        if(remote.startsWith("-")||!branches(root).remotes().contains(remote))throw new IOException("Unknown remote");
        git(root,"fetch","--no-tags","--no-recurse-submodules","--",remote);return "Fetched "+remote+" (no working files changed)";
    }
    static String pull(Path root,Branches expected)throws Exception{
        var actual=branches(root);
        if(!sameUpstream(expected,actual))throw new IOException("Current branch or upstream changed; refresh");
        clean(root);
        git(root,"pull","--ff-only","--no-rebase","--no-tags","--no-recurse-submodules","--",actual.upstreamRemote(),actual.upstreamRef());
        return "Fast-forward pull completed";
    }
    static String push(Path root,Branches expected)throws Exception{
        var actual=branches(root);
        if(!sameUpstream(expected,actual))throw new IOException("Current branch or upstream changed; refresh");
        // Explicit refspec and --no-force prevent configured multi-branch/forced pushes.
        git(root,"-c","push.followTags=false","push","--no-force","--no-mirror","--no-follow-tags","--recurse-submodules=no","--",actual.upstreamRemote(),"refs/heads/"+actual.current()+":"+actual.upstreamRef());
        return "Pushed "+actual.current()+" to "+actual.upstreamRemote();
    }
    private static boolean sameUpstream(Branches expected,Branches actual){
        return !actual.current().isBlank()&&!actual.upstreamRemote().isBlank()&&expected.current().equals(actual.current())
                &&expected.upstreamRemote().equals(actual.upstreamRemote())&&expected.upstreamRef().equals(actual.upstreamRef());
    }

    static String commitDiff(Path root, Commit commit) throws Exception {
        return git(root, "show", "--no-ext-diff", "--no-textconv", "--no-color",
                "--format=fuller", "--stat", "--patch", commit.hash(), "--");
    }

    static Merge merge(Path root, Change change) throws Exception {
        if (!change.conflicted()) throw new IOException("Select an unmerged file");
        var stages = git(root, "ls-files", "-u", "-z", "--", change.path());
        var versions = new HashMap<Integer, String>();
        for (String entry : stages.split("\\x00", -1)) {
            int tab = entry.indexOf('\t');
            if (tab < 0) continue;
            String[] mode = entry.substring(0, tab).split(" ");
            if (mode.length != 3 || !mode[0].matches("100[0-9]{3}") || !mode[1].matches("[a-f0-9]{40,64}"))
                throw new IOException("Non-regular conflict cannot be resolved in the text editor");
            int stage = Integer.parseInt(mode[2]);
            versions.put(stage, text(run(root, "cat-file", "blob", mode[1])));
        }
        if (!versions.containsKey(2) || !versions.containsKey(3))
            throw new IOException("This conflict involves a deletion; use Git's explicit merge commands");
        return new Merge(readText(path(root, change.path())), versions.get(1), versions.get(2), versions.get(3));
    }

    static boolean conflictMarkers(String value) {
        return value.lines().anyMatch(line -> line.matches("^(<{7,}|={7,}|>{7,}|\\|{7,})( .*|)$"));
    }

    static String normalize(String value) {
        if(value.startsWith("\uFEFF")) value=value.substring(1);
        return value.replace("\r\n", "\n").replace('\r', '\n');
    }
}
