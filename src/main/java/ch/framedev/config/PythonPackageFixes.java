package ch.framedev.config;

import org.eclipse.lsp4j.Diagnostic;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/** Explicit project package repair. Never guesses a PyPI distribution from an import. */
public final class PythonPackageFixes {
    private PythonPackageFixes() {}
    private static final Pattern IMPORT = Pattern.compile("(?i)\\bImport [\"']([a-zA-Z_][a-zA-Z0-9_.]*)[\"'] could not be resolved");
    private static final Pattern PIN = Pattern.compile("^([a-zA-Z0-9][a-zA-Z0-9_.-]*)\\s*==\\s*([a-zA-Z0-9][a-zA-Z0-9_.+!-]*)\\s*(?:#.*)?$");
    public record Fix(String title, Path requirements, String packagePin, String manifest) {
        public List<String> arguments() {
            return packagePin == null ? List.of("-r", requirements.toString()) : List.of(packagePin);
        }
    }
    private static String normalized(String name) { return name.toLowerCase(Locale.ROOT).replaceAll("[-_.]+", "-"); }
    public static List<Fix> fixes(Path project, List<Diagnostic> diagnostics) throws IOException {
        if (project == null) return List.of();
        Set<String> modules = new LinkedHashSet<>();
        for (var d : diagnostics) {
            var code = d.getCode();
            if (code == null || !code.isLeft() || !"reportMissingImports".equals(code.getLeft())) continue;
            var match = IMPORT.matcher(d.getMessage());
            if (match.find()) modules.add(normalized(match.group(1).split("\\.")[0]));
        }
        Path requirements = project.resolve("requirements.txt");
        if (modules.isEmpty()) return List.of();
        if (!Files.isRegularFile(requirements)) return List.of(new Fix("Choose distribution to install...", requirements, "", null));
        if (Files.size(requirements)>1024*1024) return List.of();
        String manifest = Files.readString(requirements);
        Map<String,List<String>> pins = new LinkedHashMap<>();
        for (String line : manifest.split("\\R")) {
            var match = PIN.matcher(line.strip());
            if (match.matches()) pins.computeIfAbsent(normalized(match.group(1)), ignored -> new ArrayList<>()).add(match.group(1)+"=="+match.group(2));
        }
        var result = new ArrayList<Fix>();
        for (String module : modules) {
            var candidates = pins.getOrDefault(module,List.of());
            if (candidates.size()==1) result.add(new Fix("Install " + candidates.getFirst(), requirements, candidates.getFirst(), manifest));
        }
        result.add(new Fix("Install project requirements.txt",requirements,null,manifest));
        result.add(new Fix("Choose distribution to install...",requirements,"",manifest));
        return List.copyOf(result);
    }
    public static Fix requirements(Path project) throws IOException {
        Path file = project.resolve("requirements.txt");
        return Files.isRegularFile(file) ? new Fix("Install project requirements.txt",file,null,Files.readString(file)) : null;
    }
    public static Fix distribution(Fix original, String input) throws IOException {
        String value=input.strip();
        if (!value.matches("[a-zA-Z0-9][a-zA-Z0-9_.-]*(?:==[a-zA-Z0-9][a-zA-Z0-9_.+!-]*)?"))
            throw new IOException("Enter an exact distribution name or name==version, not a command or URL.");
        return new Fix("Install "+value,original.requirements(),value,original.manifest());
    }
    public static String install(PythonInterpreters.Selection selection, Fix fix) throws Exception {
        if (!selection.usable()) throw new IOException(selection.problem());
        if (!Objects.equals(selection.project(), fix.requirements().getParent()) || !Objects.equals(Files.exists(fix.requirements()) ? Files.readString(fix.requirements()) : null, fix.manifest()))
            throw new IOException("Project requirements changed. Retry Quick Fix and review the updated requirements.");
        // Never install into the system interpreter or shared managed base runtime.
        run(selection, List.of("-I", "-c", "import sys; assert sys.prefix != sys.base_prefix, 'Select or create a virtual environment in Language Extensions first'"), 15);
        var args = new ArrayList<>(List.of("-I","-m","pip","--isolated","--disable-pip-version-check","install"));
        args.addAll(fix.arguments());
        String output=run(selection,args,300);
        if (fix.packagePin()!=null && !fix.title().equals("Install project requirements.txt")) {
            String distribution=fix.packagePin().split("==")[0];
            boolean alreadyDeclared=fix.manifest()!=null && fix.manifest().lines().anyMatch(line->{
                var match=Pattern.compile("^([a-zA-Z0-9][a-zA-Z0-9_.-]*)").matcher(line.strip());
                return match.find() && normalized(match.group(1)).equals(normalized(distribution));
            });
            if (!alreadyDeclared) {
                String version=run(selection,List.of("-I","-c","import importlib.metadata, sys; print(importlib.metadata.version(sys.argv[1]))",distribution),15).strip();
                if (!version.matches("[a-zA-Z0-9][a-zA-Z0-9_.+!-]*")) throw new IOException("Package installed, but version could not be recorded.");
                var previous=ch.framedev.editor.TextFileIO.version(fix.requirements());
                String manifest=Files.exists(fix.requirements()) ? Files.readString(fix.requirements()) : null;
                if (!Objects.equals(manifest,fix.manifest())) throw new IOException("Package installed, but requirements.txt changed; record "+distribution+"=="+version+" manually.");
                String text=Objects.toString(manifest,"");
                ch.framedev.editor.TextFileIO.write(fix.requirements(),text+(text.isEmpty()||text.endsWith("\n")?"":"\n")+distribution+"=="+version+"\n",previous);
            }
        }
        return output;
    }
    private static String run(PythonInterpreters.Selection selection, List<String> arguments, long seconds) throws Exception {
        var command = new ArrayList<>(List.of(selection.executable().toString()));
        command.addAll(arguments);
        Process process = new ProcessBuilder(command).directory(selection.project().toFile()).redirectErrorStream(true).start();
        var output = new java.util.concurrent.FutureTask<String>(() -> {
            try (InputStream in = process.getInputStream()) {
                var tail = new StringBuilder();
                try (var reader = new BufferedReader(new InputStreamReader(in, java.nio.charset.StandardCharsets.UTF_8))) {
                    for (String line; (line=reader.readLine())!=null;) { tail.append(line).append('\n'); if (tail.length()>16000) tail.delete(0,tail.length()-16000); }
                }
                return tail.toString();
            }
        });
        Thread.startVirtualThread(output);
        try {
            if (!process.waitFor(seconds,TimeUnit.SECONDS)) throw new IOException("Python package installation timed out.");
            String detail=output.get(2,TimeUnit.SECONDS);
            if (process.exitValue()!=0) throw new IOException(detail);
            return detail;
        } finally { if (process.isAlive()) { process.descendants().forEach(ProcessHandle::destroyForcibly); process.destroyForcibly(); } }
    }
}
