package ch.framedev.extensions;

import java.nio.file.Path;
import java.util.*;

/** Extension-owned project launch planning. prepare() runs off the EDT; the host
 * owns all process execution, terminal output, cancellation and lifecycle. */
@FunctionalInterface
public interface ProjectRunner {
    enum Mode { RUN, BUILD, DEBUG }

    record Request(Mode mode, Path projectDirectory, Path source, String language,
                   String target, List<String> arguments, Map<String,String> environment, Path workingDirectory) {
        public Request {
            Objects.requireNonNull(mode); Objects.requireNonNull(projectDirectory);
            Objects.requireNonNull(source); Objects.requireNonNull(language);
            projectDirectory=projectDirectory.toAbsolutePath().normalize();
            source=source.toAbsolutePath().normalize();
            if(workingDirectory!=null)workingDirectory=workingDirectory.toAbsolutePath().normalize();
            target=Objects.requireNonNullElse(target,"").strip();
            arguments=List.copyOf(arguments); environment=Map.copyOf(environment);
        }
        public Path runDirectory(Path fallback){return workingDirectory==null?fallback:workingDirectory;}
    }

    /** Each command is an argument vector, never a shell command string. */
    record Command(Path directory,List<String> arguments,Map<String,String> environment) {
        public Command {
            Objects.requireNonNull(directory);
            directory=directory.toAbsolutePath().normalize();
            arguments=List.copyOf(arguments); environment=Map.copyOf(environment);
            if(arguments.isEmpty() || arguments.getFirst().isBlank()
                    || arguments.stream().anyMatch(a->a.indexOf(0)>=0))
                throw new IllegalArgumentException("Invalid runner command");
            if(environment.keySet().stream().anyMatch(k->k.isBlank()||k.indexOf('=')>=0||k.indexOf(0)>=0)
                    || environment.values().stream().anyMatch(v->v.indexOf(0)>=0))
                throw new IllegalArgumentException("Invalid environment");
        }
    }

    record Plan(List<Command> commands) {
        public Plan {
            commands=List.copyOf(commands);
            if(commands.isEmpty()||commands.size()>32) throw new IllegalArgumentException("Expected one to 32 commands");
        }
    }

    /** Root-level project detection markers are file names or simple globs, e.g. pom.xml or *.csproj.
     * Detection is advisory; a contributed runner can still be selected explicitly. */
    record ProjectType(String id,String title,List<String> markers) {
        public ProjectType {
            id=identifier(id); title=label(title);
            markers=List.copyOf(markers);
            if(markers.isEmpty()||markers.size()>32||markers.stream().anyMatch(m->m.isBlank()||m.length()>120||m.contains("/")||m.contains("\\")||m.contains("..")||m.indexOf(0)>=0))
                throw new IllegalArgumentException("Expected root-level file markers");
        }
        @Override public String toString(){return title;}
    }

    /** User-selectable configuration defaults. Templates never run or overwrite saved settings automatically. */
    record ConfigTemplate(String id,String title,String target,List<String> arguments,Map<String,String> environment,String directory) {
        public ConfigTemplate {
            id=identifier(id); title=label(title); target=Objects.requireNonNullElse(target,""); directory=Objects.requireNonNullElse(directory,"");
            arguments=List.copyOf(arguments); environment=Map.copyOf(environment);
            if(arguments.size()>128||environment.size()>128||target.length()>4096||directory.length()>4096||
                    arguments.stream().anyMatch(a->a.length()>4096||a.indexOf(0)>=0)||
                    environment.entrySet().stream().anyMatch(e->e.getKey().isBlank()||e.getKey().contains("=")||e.getKey().indexOf(0)>=0||e.getValue().length()>4096||e.getValue().indexOf(0)>=0))
                throw new IllegalArgumentException("Invalid runner configuration template");
        }
        @Override public String toString(){return title;}
    }
    record Descriptor(List<ProjectType> projectTypes,List<ConfigTemplate> templates) {
        public Descriptor {
            projectTypes=List.copyOf(projectTypes); templates=List.copyOf(templates);
            if(projectTypes.size()>32||templates.size()>32||projectTypes.stream().map(ProjectType::id).distinct().count()!=projectTypes.size()
                    ||templates.stream().map(ConfigTemplate::id).distinct().count()!=templates.size())
                throw new IllegalArgumentException("Too many or duplicate runner contributions");
        }
        public static Descriptor empty(){return new Descriptor(List.of(),List.of());}
    }
    enum Phase { PREPARING, STARTED, OUTPUT, STOP_REQUESTED, FINISHED, CANCELLED, FAILED }
    enum Severity { INFO, WARNING, ERROR }
    /** PTY output is decoded and merged; text is a complete line or bounded chunk, not necessarily a compiler diagnostic.
     * exitCode is present for a completed process, including a nonzero result. Callbacks run off the EDT. */
    record Event(Request request,Phase phase,String text,Integer exitCode) {
        public Event { Objects.requireNonNull(request); Objects.requireNonNull(phase); text=Objects.requireNonNullElse(text,""); }
    }
    /** Source location uses one-based line and column numbers. Relative file paths are resolved under the project root. */
    record Diagnostic(Path file,int line,int column,Severity severity,String message) {
        public Diagnostic {
            Objects.requireNonNull(file); Objects.requireNonNull(severity); message=label(message);
            if(line<1||column<1)throw new IllegalArgumentException("Expected one-based source position");
        }
    }
    private static String identifier(String id){
        if(id==null||!id.matches("[A-Za-z0-9_.-]{1,80}"))throw new IllegalArgumentException("Invalid runner contribution ID");
        return id;
    }
    private static String label(String text){
        if(text==null||text.isBlank()||text.length()>4096||text.indexOf(0)>=0)throw new IllegalArgumentException("Invalid runner contribution text");
        return text;
    }

    /** Called at activation; return immutable project types and config templates, not live mutable state. */
    default Descriptor descriptor(){return Descriptor.empty();}
    /** Observe host-owned execution and optionally parse output into diagnostics. Never executes on the EDT. */
    default List<Diagnostic> onEvent(Event event)throws Exception{return List.of();}
    interface Tools {
        Path executable(String name) throws java.io.IOException;
        /** Resolve the interpreter selected by Frame for this project/file. */
        Path pythonInterpreter(Path project,Path source) throws java.io.IOException;
        boolean cancelled();
        /** Install a checksum-pinned tool scoped to this extension via the host, during explicit launch preparation. */
        default Path provision(String id,List<ExtensionContext.ManagedArtifact> artifacts)throws Exception{throw new UnsupportedOperationException("Managed runner provisioning requires Frame 1.0.3");}
    }

    Plan prepare(Request request, Tools tools) throws Exception;
}
