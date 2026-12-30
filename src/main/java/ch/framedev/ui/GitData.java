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

    static byte[] run(Path root, String... args) throws Exception {
        var cmd = new ArrayList<>(List.of("git", "--no-pager", "--literal-pathspecs"));
        cmd.addAll(List.of(args));
        var builder = Platform.process(cmd).directory(root.toFile()).redirectErrorStream(true);
        builder.environment().put("GIT_TERMINAL_PROMPT", "0");
        builder.environment().put("GIT_OPTIONAL_LOCKS", "0");
        var process = builder.start();
        process.getOutputStream().close();
        try {
            // Read concurrently so a stuck Git process cannot hold the background worker forever.
            var result = new java.util.concurrent.FutureTask<byte[]>(
                    () -> process.getInputStream().readNBytes(LIMIT + 1));
            Thread.startVirtualThread(result);
            byte[] bytes;
            try { bytes = result.get(30, TimeUnit.SECONDS); }
            catch (java.util.concurrent.TimeoutException ex) {
                throw new IOException("Git command timed out", ex);
            }
            if (bytes.length > LIMIT) throw new IOException("Git output exceeds the 4 MB display limit");
            if (!process.waitFor(10, TimeUnit.SECONDS)) throw new IOException("Git command timed out");
            if (process.exitValue() != 0)
                throw new IOException(new String(bytes, StandardCharsets.UTF_8).strip());
            return bytes;
        } finally {
            if (process.isAlive()) process.destroyForcibly();
        }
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
        String status = git(root, "status", "--short", "--branch");
        String branch = status.lines().findFirst().orElse("Git").replaceFirst("^## ", "");
        var changes = changes(git(root, "status", "--porcelain=v1", "-z", "--untracked-files=all"));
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

    static String diff(Path root, Change change) throws Exception {
        if (change.untracked()) return "Untracked file: " + change.path() + "\n\n" + readText(path(root, change.path()));
        List<String> paths = change.original() == null ? List.of(change.path()) : List.of(change.original(), change.path());
        var stagedArgs = new ArrayList<>(List.of("diff", "--no-ext-diff", "--no-textconv", "--no-color", "--cached", "--"));
        stagedArgs.addAll(paths);
        var workingArgs = new ArrayList<>(List.of("diff", "--no-ext-diff", "--no-textconv", "--no-color", "--"));
        workingArgs.addAll(paths);
        String staged = git(root, stagedArgs.toArray(String[]::new));
        String working = git(root, workingArgs.toArray(String[]::new));
        return "STAGED\n" + (staged.isBlank() ? "(no changes)\n" : staged)
                + "\nWORKING TREE\n" + (working.isBlank() ? "(no changes)\n" : working);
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
