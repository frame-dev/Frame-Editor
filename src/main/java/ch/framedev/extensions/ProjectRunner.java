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

    interface Tools {
        Path executable(String name) throws java.io.IOException;
        /** Resolve the interpreter selected by Frame for this project/file. */
        Path pythonInterpreter(Path project,Path source) throws java.io.IOException;
        boolean cancelled();
    }

    Plan prepare(Request request, Tools tools) throws Exception;
}
