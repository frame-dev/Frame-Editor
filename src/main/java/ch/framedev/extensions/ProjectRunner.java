package ch.framedev.extensions;

import java.nio.file.Path;
import java.util.*;

/** Extension-owned project launch planning. prepare() runs off the EDT; the host
 * owns all process execution, terminal output, cancellation and lifecycle. */
@FunctionalInterface
public interface ProjectRunner {
    /** Explicit user-selected project launch mode. */
    enum Mode {
        /** Explicit run action. */ RUN,
        /** Explicit build action. */ BUILD,
        /** Explicit debug action. */ DEBUG
    }

    /**
     * Immutable snapshot of an explicit requested project launch; paths are normalized and collections copied.
     * @param mode explicit requested runner mode
     * @param projectDirectory explicit project root path
     * @param source source file path for the requested run
     * @param language language identifier recognized by the host
     * @param target selected launch target or template default
     * @param arguments ordered executable argument vector or user-selected arguments
     * @param environment explicit process environment entries
     * @param workingDirectory optional configured process working directory
     */
    record Request(Mode mode, Path projectDirectory, Path source, String language,
                   String target, List<String> arguments, Map<String,String> environment, Path workingDirectory) {
        /**
         * Creates a Request with the documented component values.
         * @param mode explicit requested runner mode
         * @param projectDirectory explicit project root path
         * @param source source file path for the requested run
         * @param language language identifier recognized by the host
         * @param target selected launch target or template default
         * @param arguments ordered executable argument vector or user-selected arguments
         * @param environment explicit process environment entries
         * @param workingDirectory optional configured process working directory
         */
        public Request {
            Objects.requireNonNull(mode); Objects.requireNonNull(projectDirectory);
            Objects.requireNonNull(source); Objects.requireNonNull(language);
            projectDirectory=projectDirectory.toAbsolutePath().normalize();
            source=source.toAbsolutePath().normalize();
            if(workingDirectory!=null)workingDirectory=workingDirectory.toAbsolutePath().normalize();
            target=Objects.requireNonNullElse(target,"").strip();
            arguments=List.copyOf(arguments); environment=Map.copyOf(environment);
        }
        /**
         * Choose the configured working directory or the caller-provided fallback.
         * @param fallback fallback working directory if none is configured
         * @return configured directory, or fallback if unset
         */
        public Path runDirectory(Path fallback){return workingDirectory==null?fallback:workingDirectory;}
    }

    /**
     * Each command is an argument vector, never a shell command string.
     * @param directory working directory path
     * @param arguments ordered executable argument vector or user-selected arguments
     * @param environment explicit process environment entries
     */
    record Command(Path directory,List<String> arguments,Map<String,String> environment) {
        /**
         * Creates a Command with the documented component values.
         * @param directory working directory path
         * @param arguments ordered executable argument vector or user-selected arguments
         * @param environment explicit process environment entries
         */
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

    /**
     * Immutable ordered sequence of one to 32 commands for host-owned execution.
     * @param commands ordered host-executed commands
     */
    record Plan(List<Command> commands) {
        /**
         * Creates a Plan with the documented component values.
         * @param commands ordered host-executed commands
         */
        public Plan {
            commands=List.copyOf(commands);
            if(commands.isEmpty()||commands.size()>32) throw new IllegalArgumentException("Expected one to 32 commands");
        }
    }

    /**
     * Root-level project detection markers are file names or simple globs, e.g. pom.xml or *.csproj.
     * Detection is advisory; a contributed runner can still be selected explicitly.
     * @param id stable owner-local identifier; must be valid for the contribution
     * @param title human-readable contribution title
     * @param markers complete replacement list of provider-owned markers
     */
    record ProjectType(String id,String title,List<String> markers) {
        /**
         * Creates a ProjectType with the documented component values.
         * @param id stable owner-local identifier; must be valid for the contribution
         * @param title human-readable contribution title
         * @param markers complete replacement list of provider-owned markers
         */
        public ProjectType {
            id=identifier(id); title=label(title);
            markers=List.copyOf(markers);
            if(markers.isEmpty()||markers.size()>32||markers.stream().anyMatch(m->m.isBlank()||m.length()>120||m.contains("/")||m.contains("\\")||m.contains("..")||m.indexOf(0)>=0))
                throw new IllegalArgumentException("Expected root-level file markers");
        }
        /**
         * Render the contribution using its user-facing title.
         * @return display title
         */
        @Override public String toString(){return title;}
    }

    /**
     * User-selectable configuration defaults. Templates never run or overwrite saved settings automatically.
     * @param id stable owner-local identifier; must be valid for the contribution
     * @param title human-readable contribution title
     * @param target selected launch target or template default
     * @param arguments ordered executable argument vector or user-selected arguments
     * @param environment explicit process environment entries
     * @param directory working directory path
     */
    record ConfigTemplate(String id,String title,String target,List<String> arguments,Map<String,String> environment,String directory) {
        /**
         * Creates a ConfigTemplate with the documented component values.
         * @param id stable owner-local identifier; must be valid for the contribution
         * @param title human-readable contribution title
         * @param target selected launch target or template default
         * @param arguments ordered executable argument vector or user-selected arguments
         * @param environment explicit process environment entries
         * @param directory working directory path
         */
        public ConfigTemplate {
            id=identifier(id); title=label(title); target=Objects.requireNonNullElse(target,""); directory=Objects.requireNonNullElse(directory,"");
            arguments=List.copyOf(arguments); environment=Map.copyOf(environment);
            if(arguments.size()>128||environment.size()>128||target.length()>4096||directory.length()>4096||
                    arguments.stream().anyMatch(a->a.length()>4096||a.indexOf(0)>=0)||
                    environment.entrySet().stream().anyMatch(e->e.getKey().isBlank()||e.getKey().contains("=")||e.getKey().indexOf(0)>=0||e.getValue().length()>4096||e.getValue().indexOf(0)>=0))
                throw new IllegalArgumentException("Invalid runner configuration template");
        }
        /**
         * Render the template using its user-facing title.
         * @return display title
         */
        @Override public String toString(){return title;}
    }
    /**
     * Immutable optional project detection markers and configuration templates.
     * @param projectTypes advisory project detection descriptors
     * @param templates user-selectable default launch configuration templates
     */
    record Descriptor(List<ProjectType> projectTypes,List<ConfigTemplate> templates) {
        /**
         * Creates a Descriptor with the documented component values.
         * @param projectTypes advisory project detection descriptors
         * @param templates user-selectable default launch configuration templates
         */
        public Descriptor {
            projectTypes=List.copyOf(projectTypes); templates=List.copyOf(templates);
            if(projectTypes.size()>32||templates.size()>32||projectTypes.stream().map(ProjectType::id).distinct().count()!=projectTypes.size()
                    ||templates.stream().map(ConfigTemplate::id).distinct().count()!=templates.size())
                throw new IllegalArgumentException("Too many or duplicate runner contributions");
        }
        /**
         * Create a descriptor without project type or configuration templates.
         * @return empty immutable descriptor
         */
        public static Descriptor empty(){return new Descriptor(List.of(),List.of());}
    }
    /** Lifecycle phases of host-owned runner execution. */
    enum Phase {
        /** Preparing a launch plan. */ PREPARING,
        /** Host process started. */ STARTED,
        /** Output from an owned process. */ OUTPUT,
        /** User or host requested stop. */ STOP_REQUESTED,
        /** Process completed with an exit status. */ FINISHED,
        /** The operation was cancelled; no successful result is implied. */ CANCELLED,
        /** Preparation or execution failed. */ FAILED
    }
    /** Severity of a source diagnostic emitted by a runner. */
    enum Severity {
        /** Informational severity. */ INFO,
        /** Warning severity. */ WARNING,
        /** Error severity. */ ERROR
    }
    /**
     * PTY output is decoded and merged; text is a complete line or bounded chunk, not necessarily a compiler diagnostic.
     * exitCode is present for a completed process, including a nonzero result. Callbacks run off the EDT.
     * @param request immutable explicit request for this operation
     * @param phase host execution lifecycle phase
     * @param text literal or replacement text for this operation
     * @param exitCode completed process exit code, or null before completion
     */
    record Event(Request request,Phase phase,String text,Integer exitCode) {
        /**
         * Creates an Event with the documented component values.
         * @param request immutable explicit request for this operation
         * @param phase host execution lifecycle phase
         * @param text literal or replacement text for this operation
         * @param exitCode completed process exit code, or null before completion
         */
        public Event { Objects.requireNonNull(request); Objects.requireNonNull(phase); text=Objects.requireNonNullElse(text,""); }
    }
    /**
     * Source location uses one-based line and column numbers. Relative file paths are resolved under the project root.
     * @param file file associated with the event or diagnostic
     * @param line one-based source line
     * @param column one-based source column
     * @param severity display severity of the marker or diagnostic
     * @param message human-readable status or diagnostic text
     */
    record Diagnostic(Path file,int line,int column,Severity severity,String message) {
        /**
         * Creates a Diagnostic with the documented component values.
         * @param file file associated with the event or diagnostic
         * @param line one-based source line
         * @param column one-based source column
         * @param severity display severity of the marker or diagnostic
         * @param message human-readable status or diagnostic text
         */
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

    /**
     * Called at activation; return immutable project types and config templates, not live mutable state.
     * @return declared immutable runner contributions
     */
    default Descriptor descriptor(){return Descriptor.empty();}
    /**
     * Observe host-owned execution and optionally parse output into diagnostics. Never executes on the EDT.
     * @param event host-owned execution event
     * @return source diagnostics parsed from the execution event, or an empty list
     * @throws Exception if activation, preparation, or callback execution cannot complete successfully
     */
    default List<Diagnostic> onEvent(Event event)throws Exception{return List.of();}
    /** Host tools available during background launch preparation, scoped to this explicit run. */
    interface Tools {
        /**
         * Resolve an executable using the host configuration and environment.
         * @param name configured executable name to resolve
         * @return resolved executable path
         * @throws java.io.IOException if the requested persistent data, file or tool operation cannot be completed
         */
        Path executable(String name) throws java.io.IOException;
        /**
         * Resolve the interpreter selected by Frame for this project/file.
         * @param project explicit selected project path; null where the contract permits no project
         * @param source source file path for the requested run
         * @return resolved project/file interpreter path
         * @throws java.io.IOException if the requested persistent data, file or tool operation cannot be completed
         */
        Path pythonInterpreter(Path project,Path source) throws java.io.IOException;
        /**
         * Check whether the host requested launch cancellation.
         * @return true when cancellation was requested
         */
        boolean cancelled();
        /**
         * Install a checksum-pinned tool scoped to this extension via the host, during explicit launch preparation.
         * @param id stable owner-local identifier; must be valid for the contribution
         * @param artifacts platform-specific checksum-pinned artifact candidates
         * @return verified installed executable path
         * @throws Exception if activation, preparation, or callback execution cannot complete successfully
         */
        default Path provision(String id,List<ExtensionContext.ManagedArtifact> artifacts)throws Exception{throw new UnsupportedOperationException("Managed runner provisioning requires Frame 1.0.3");}
    }

    /**
     * Prepare a launch plan off the EDT, using host tool resolution and cooperative cancellation. The host executes commands.
     * @param request immutable explicit request for this operation
     * @param tools host-scoped executable resolution and cancellation tools
     * @return immutable command sequence owned and executed by the host
     * @throws Exception if activation, preparation, or callback execution cannot complete successfully
     */
    Plan prepare(Request request, Tools tools) throws Exception;
}
