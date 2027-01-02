package ch.framedev.editor;

import ch.framedev.config.Yaml;
import org.eclipse.lsp4j.CompletionParams;
import org.eclipse.lsp4j.Position;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;

/** Isolated real bundled JDT LS workload, no mock server or user project. */
public final class RealCompletionPerformanceProbe {
    public static void main(String[] args) throws Exception {
        if (args.length != 1) throw new IllegalArgumentException("Pass an empty fixture directory");
        Path root = Path.of(args[0]).toAbsolutePath().normalize();
        Files.createDirectory(root);
        System.setProperty("user.home", Files.createDirectory(root.resolve("home")).toString());
        Yaml.install();
        long start = System.nanoTime();
        BundledJdt.ensure();
        double provision = ms(start);
        Path project = Files.createDirectories(root.resolve("project"));
        Path src = Files.createDirectories(project.resolve("src/demo"));
        Files.writeString(src.resolve("Helper.java"),
                "package demo; public class Helper { public String customProjectMethod() { return \"ok\"; } }");
        String text = "package demo; class Main { void run() { new Helper().customPro } }";
        Path file = Files.writeString(src.resolve("Main.java"), text);
        if (!LanguageServers.javaWorkspace(file, project).equals(project))
            throw new IllegalStateException("Fixture is inside an ancestor build root; use a directory outside the repository");
        Set<ProcessHandle> children = ConcurrentHashMap.newKeySet();
        Set<Long> original = new HashSet<>();
        ProcessHandle.current().descendants().forEach(p -> original.add(p.pid()));
        var poll = Executors.newSingleThreadScheduledExecutor();
        Runnable collect = () -> ProcessHandle.current().descendants()
                .filter(p -> !original.contains(p.pid())).forEach(children::add);
        poll.scheduleAtFixedRate(collect, 0, 25, TimeUnit.MILLISECONDS);
        double ready;
        double[] samples = new double[12];
        int attempts = 0;
        try {
            start = System.nanoTime();
            try (var servers = new LanguageServers();
                 var doc = servers.connect(file, project, "java", Map.of("java", List.of("jdtls")))) {
                boolean found = false;
                long deadline = start + TimeUnit.SECONDS.toNanos(90);
                while (!found && System.nanoTime() < deadline) {
                    attempts++;
                    found = contains(doc, text, "customPro", "customProjectMethod");
                    if (!found) Thread.sleep(500);
                }
                if (!found) throw new IllegalStateException("Real project completion missing");
                ready = ms(start);
                collect.run();
                if (children.stream().noneMatch(ProcessHandle::isAlive)) throw new IllegalStateException("No owned live server observed");
                String library = "package demo; class Main { void run() { String value = \"abc\"; value.subs } }";
                for (int i = 0; i < samples.length; i++) {
                    long begin = System.nanoTime();
                    boolean projectMethod = i % 2 == 0;
                    if (!contains(doc, projectMethod ? text : library, projectMethod ? "customPro" : "subs",
                            projectMethod ? "customProjectMethod" : "substring"))
                        throw new IllegalStateException("Warm completion missing at " + i);
                    samples[i] = ms(begin);
                }
                collect.run();
            }
            start = System.nanoTime();
            LanguageServers.awaitShutdowns();
            long deadline = start + TimeUnit.SECONDS.toNanos(10);
            while (children.stream().anyMatch(ProcessHandle::isAlive) && System.nanoTime() < deadline) Thread.sleep(25);
            long remaining = children.stream().filter(ProcessHandle::isAlive).count();
            if (remaining != 0) throw new IllegalStateException("Owned server processes remain: " + remaining);
            Arrays.sort(samples);
            Runtime jvm = Runtime.getRuntime();
            System.out.printf(Locale.ROOT,
                    "REAL_COMPLETION_PERF provision_ms=%.2f first_completion_ms=%.2f attempts=%d warm_median_ms=%.2f warm_p95_ms=%.2f warm_verified=%d owned_children=%d remaining=%d shutdown_ms=%.2f editor_heap_used_mib=%.2f%n",
                    provision, ready, attempts, (samples[5]+samples[6])/2, samples[11],
                    samples.length, children.size(), remaining, ms(start),
                    (jvm.totalMemory()-jvm.freeMemory())/1048576.0);
        } finally { poll.shutdownNow(); }
    }
    private static boolean contains(LanguageServers.Document doc, String text, String prefix, String expected) throws Exception {
        int caret = text.lastIndexOf(prefix) + prefix.length();
        var reply = doc.query(text, (svc, id) -> svc.completion(new CompletionParams(id, new Position(0, caret))))
                .get(55, TimeUnit.SECONDS);
        var items = reply == null ? List.<org.eclipse.lsp4j.CompletionItem>of()
                : reply.isLeft() ? reply.getLeft() : reply.getRight().getItems();
        return items != null && items.stream().anyMatch(item -> item.getLabel().contains(expected));
    }
    private static double ms(long start) { return (System.nanoTime()-start)/1_000_000.0; }
}
