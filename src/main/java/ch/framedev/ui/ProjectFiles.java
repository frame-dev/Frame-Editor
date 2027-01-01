package ch.framedev.ui;

import ch.framedev.editor.GeneratedDirectories;
import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;

final class ProjectFiles {
    private ProjectFiles() {}
    static final int MAX_FILES = 100_000;
    static final int MAX_DEPTH = 128;
    static final int MAX_MATCHES = 1_000;

    interface Visitor { boolean visit(Path path, BasicFileAttributes attrs) throws IOException; }
    record Walk(int visited, boolean limited, boolean stopped) {}
    static Walk walk(Path root, BooleanSupplier cancelled, Visitor visitor) throws IOException {
        return walk(root, cancelled, path -> false, visitor);
    }

    /** Prune only an explicitly excluded directory, never infer exclusion from an include glob. */
    static Walk walk(Path root, BooleanSupplier cancelled, Predicate<Path> pruneDirectory, Visitor visitor) throws IOException {
        int[] count = {0};
        boolean[] limited = {false}, stopped = {false};
        Files.walkFileTree(root, EnumSet.noneOf(FileVisitOption.class), MAX_DEPTH, new SimpleFileVisitor<>() {
            @Override public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                if (cancelled.getAsBoolean()) { stopped[0] = true; return FileVisitResult.TERMINATE; }
                return !dir.equals(root) && (GeneratedDirectories.contains(dir.getFileName().toString()) || pruneDirectory.test(dir))
                        ? FileVisitResult.SKIP_SUBTREE : FileVisitResult.CONTINUE;
            }
            @Override public FileVisitResult visitFile(Path path, BasicFileAttributes attrs) throws IOException {
                if (cancelled.getAsBoolean()) { stopped[0] = true; return FileVisitResult.TERMINATE; }
                if (attrs.isDirectory()) { limited[0] = true; return FileVisitResult.CONTINUE; }
                if (!attrs.isRegularFile()) return FileVisitResult.CONTINUE;
                if (count[0] >= MAX_FILES) { limited[0] = true; return FileVisitResult.TERMINATE; }
                count[0]++;
                if (!visitor.visit(path, attrs)) { stopped[0] = true; return FileVisitResult.TERMINATE; }
                return FileVisitResult.CONTINUE;
            }
            @Override public FileVisitResult visitFileFailed(Path path, IOException error) {
                return FileVisitResult.CONTINUE; // A concurrent rename or unreadable file does not abort the project.
            }
        });
        return new Walk(count[0], limited[0], stopped[0]);
    }

    record Choice<T>(String normalized, T value) {}
    record Index(List<Choice<Path>> files, boolean limited) {}
    static Index index(Path root, BooleanSupplier cancelled) throws IOException {
        var paths = new ArrayList<Choice<Path>>();
        var result = walk(root, cancelled, (path, attrs) -> {
            paths.add(new Choice<>(root.relativize(path).toString().toLowerCase(Locale.ROOT), path));
            return true;
        });
        // Cache stable normalized path keys once rather than recalculating them on every keypress.
        paths.sort(Comparator.comparing(Choice<Path>::normalized));
        return new Index(List.copyOf(paths), result.limited());
    }

    private record Ranked<T>(int rank, long order, T value) {}
    static <T> List<T> top(List<Choice<T>> candidates, String query, int limit, BooleanSupplier cancelled) {
        if(limit < 1) return List.of();
        var comparator = Comparator.comparingInt(Ranked<T>::rank).thenComparingLong(Ranked::order);
        var heap = new PriorityQueue<>(limit, comparator.reversed());
        long order = 0;
        for (var item : candidates) {
            if ((order & 255) == 0 && cancelled.getAsBoolean()) return List.of();
            int rank = item.normalized().indexOf(query);
            if (rank >= 0 && (heap.size() < limit || rank < heap.peek().rank())) {
                if (heap.size() >= limit) heap.remove();
                heap.add(new Ranked<>(rank, order, item.value()));
            }
            order++;
        }
        return heap.stream().sorted(comparator).map(Ranked::value).toList();
    }

    record Hit(Path path, int line, int column, String text) {}
    record Search(List<Hit> hits, Walk walk) {}
    static Search search(Path root, String query, Map<Path,String> drafts, BooleanSupplier cancelled)
            throws IOException {
        var hits = new ArrayList<Hit>();
        if (query.isEmpty()) throw new IllegalArgumentException("Empty search");
        var result = walk(root, cancelled, (path, attrs) -> {
            try {
                String value = drafts.get(path);
                if (value == null) {
                    if (attrs.size() > 4_000_000) return true;
                    // Bound the read itself: the file can grow after metadata is read.
                    try (var in = Files.newInputStream(path)) {
                        byte[] bytes = in.readNBytes(4_000_001);
                        if (bytes.length > 4_000_000) return true;
                        value = java.nio.charset.StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes)).toString();
                    }
                } else if (value.length() > 4_000_000) return true;
                if (value.indexOf(0) >= 0) return true;
                int line = 0;
                for (var it = value.lines().iterator(); it.hasNext(); line++) {
                    if ((line & 255) == 0 && cancelled.getAsBoolean()) return false;
                    String s = it.next();
                    for(int col = s.indexOf(query); col >= 0; col = s.indexOf(query, col + query.length())) {
                        // Only display a bounded excerpt; an entire minified file can occupy one line.
                        int from = Math.max(0, col - 100);
                        int to = Math.min(s.length(), col + query.length() + 250);
                        String preview = (from > 0 ? "…" : "") + s.substring(from, to).strip()
                                + (to < s.length() ? "…" : "");
                        if (preview.length() > 700) preview = preview.substring(0, 700) + "…";
                        hits.add(new Hit(path, line, col, preview));
                        if(hits.size() >= MAX_MATCHES) return false;
                    }
                }
            } catch (IOException ignored) {}
            return true;
        });
        return new Search(List.copyOf(hits), result);
    }
}
