# Project Runner API (Frame Editor 1.0.2)

Extensions can register project-aware Run, Build and Debug actions during activation using
the public API in ch.framedev.extensions.ProjectRunner. This is the same trusted Java
extension system used for language servers, themes and formatters; no editor fork is
needed.

## Register a runner

A runner is an extension contribution, scoped to its enabled profile and language ID.
Choose exactly the modes you implement. The callback creates a plan on a worker thread;
Frame starts and owns the commands in its interactive terminal.

    context.registerProjectRunner("lua", "Lua script",
        java.util.EnumSet.of(ProjectRunner.Mode.RUN, ProjectRunner.Mode.BUILD),
        (request, tools) -> {
            if (tools.cancelled()) throw new InterruptedException();
            var command = new java.util.ArrayList<String>();
            if (request.mode() == ProjectRunner.Mode.BUILD) {
                command.add(tools.executable("luac").toString());
                command.add("-p");
            } else {
                command.add(tools.executable("lua").toString());
            }
            command.add(request.source().toString());
            if (request.mode() == ProjectRunner.Mode.RUN)
                command.addAll(request.arguments());
            return new ProjectRunner.Plan(java.util.List.of(
                new ProjectRunner.Command(request.runDirectory(request.source().getParent()),
                    command, request.environment())));
        });

The complete runnable Lua sample is in examples/runner-extension. It intentionally
does not advertise Debug: a runner must launch a real debugger to register that mode.

## Planning model

- Request: mode, saved source path, project directory, language ID, optional target,
  program arguments, environment overrides and optional run working directory. All
  values are immutable. runDirectory(fallback) resolves a configured override.
- Tools: executable(name) resolves Frame's configured executable or a tool available
  on the local machine. pythonInterpreter(project, source) returns Frame's selected
  Python interpreter or a descriptive error. cancelled() is a cooperative flag.
- Command: an argument vector, working directory and environment map. Elements are
  passed as literal process arguments, not assembled shell code.
- Plan: one to 32 consecutive commands. A non-zero exit prevents subsequent steps.

For example, a build followed by a launch is a two-step Plan:
first the compiler command, then the executable command. Both share the same
managed terminal. Do not spawn processes from prepare(); return the plan so
Frame can own output, stop requests and exit codes.

## UI and configuration

With a saved supported file active, Run, Run Project, Build and Debug select an
enabled runner for the corresponding mode. If several registered runners match,
Frame asks which one to use. Run configurations opens the language runner's local
configuration when its extension is active; edit target, run directory, one
argument per line and environment NAME=value pairs. Settings are stored in Frame's
local configuration, not in project source. Do not save secrets in the
configuration; prefer inherited environment variables.

Stop Run stops the active managed terminal process tree. Stop also cancels
pending preparation; disabled extensions cannot launch a prepared request.
An extension that ignores cooperative cancellation cannot start its abandoned
plan later. Already running processes remain owned by the terminal and can be
stopped independently. Preparation callbacks cannot manipulate Swing; if an
extension provides commands alongside its runner, those commands can use the
normal extension UI methods on the event thread.

## Official runners

| Extension | Build | Run | Debug |
| --- | --- | --- | --- |
| Python | selected interpreter, py_compile | selected interpreter, script and arguments | standard interactive pdb |
| C# / .NET | dotnet build | dotnet run --project | managed or installed NetCoreDbg CLI, Debug build |
| C / C++ | CMake configure and build, or compile active standalone source | built executable | installed GDB or LLDB CLI |

Python uses the interpreter chosen in Frame's interpreter manager. Native tools
must already be installed or configured in Frame; a missing tool reports an
actionable error rather than simulating a debugger. CMake uses a project-local
build/frame-editor directory; for more than one executable target or generated
target expressions, choose the literal executable target in Run configurations.
Custom CMake output locations may need a custom runner. The .NET target can be a
.csproj relative to the workspace or an absolute project file; multi-project
folders need an explicit selection when ambiguous. Run configurations accepts
program arguments, not shell pipelines.

Python, native and .NET debuggers run in the existing interactive terminal.
Use the debugger's own commands for breakpoints, stepping, inspection and resume.
For example pdb uses b, n, s, c and p; GDB/LLDB use their normal debugger commands.
NetCoreDbg uses its documented CLI. Since the official C# extension 1.1.1, the first Debug action downloads the pinned, checksum-verified NetCoreDbg package on Windows x64, Linux x64/ARM64, and macOS ARM64 when no executable is installed. A configured or PATH executable takes precedence; unsupported platforms require a manually installed debugger. The .NET SDK remains a prerequisite.

C# extension **1.2.1** pins the Windows x64 package to NetCoreDbg **3.1.2-1054** only. Newer 3.1.3/3.2.0 Windows CLI builds have a reported launch failure ([upstream issue #217](https://github.com/Samsung/netcoredbg/issues/217)); 3.1.2 was verified through the actual Frame WinConPTY runner with .NET 10 and .NET 11 breakpoints, local variables, continuation and normal exit. The SHA-256 for the official Samsung release ZIP is independently corroborated by the [immutable Scoop Main package manifest](https://github.com/ScoopInstaller/Main/blob/d463e52759f0a26231830cc04a595b2e8b178d66/bucket/netcoredbg.json); the older upstream asset API does not supply a digest. Linux and macOS pins are unchanged. The managed install is version/checksum-addressed in Frame's tools directory, not a system-wide downgrade: existing packages are kept and explicit user-configured or PATH executables still take precedence. It does not alter extension trust or install anything until Debug is requested.
These are actual debugger processes, not simulated UI state. The built-in Java
JDI graphical debugger and Maven/Gradle Run behavior are unchanged. Frame's Java
gutter breakpoints and graphical variables/call-stack views are not currently
wired to the external CLI debuggers.

## Trust and testing

Runner contributions execute with the same permissions as their explicitly
enabled Java extension. Review extension JARs before enabling them. Host-owned
processes have a bounded plan length and sequential exit handling; extensions
must not overwrite project source when planning. Build tools run only when the
user selects Run, Build or Debug.

The core ProjectRunnerTest exercises actual process sequencing, working directory,
environment, and fail-fast behavior. The RunnerSmoke script exercises official
extension plans against disposable fixture projects and installed tools.

## Select a project runner

Open Run Configurations, select an installed runner (such as .NET), and choose its source file. Once saved, toolbar Run uses that project selection even when a README is active. If the selected extension is later disabled, Frame reports it as unavailable rather than running another language. The packaged runner UI smoke test exercises this flow with a real .NET project.

## Frame 1.0.3: descriptors, lifecycle events and diagnostics

The 1.0.2 functional interface is still valid. Existing lambdas have one abstract
method, `prepare(Request, Tools)`; additive defaults do not require recompilation.
Extensions that use the new methods must declare `minFrameVersion=1.0.3` and
compile against the provided 1.0.3 artifact. Keep the extension's own semantic
version independent of Frame's version.

| Contract | Purpose |
| --- | --- |
| `Descriptor descriptor()` | Immutable contributions read during activation; return `Descriptor.empty()` when none are needed. |
| `ProjectType(String id, String title, List<String> markers)` | Advisory root-level project detection using filenames or simple globs, not recursive arbitrary paths. |
| `ConfigTemplate(String id, String title, String target, List<String> arguments, Map<String,String> environment, String directory)` | User-selectable defaults; applying a template does not automatically run it. |
| `List<Diagnostic> onEvent(Event event) throws Exception` | Observe a host-owned execution on a worker thread, optionally convert recognizable compiler messages to diagnostics. |
| `Diagnostic(Path file,int line,int column,Severity severity,String message)` | One-based line/column; relative paths resolve under the project root. |
| `Tools.provision(String id,List<ManagedArtifact> artifacts)` | Explicitly prepare a checksum-pinned platform tool during launch planning, scoped to this extension. |

`Event` supplies the original immutable request, phase, text and nullable exitCode.
Phases: PREPARING, STARTED, OUTPUT, STOP_REQUESTED, FINISHED, CANCELLED, FAILED.
Severity: INFO, WARNING, ERROR. Output is decoded PTY data, potentially merged and
bounded in chunks, not a guaranteed whole compiler diagnostic. Ignore output that
does not match your parser. Never block the EDT or assume the shell stream has
separate stderr. The terminal remains the authoritative execution output. The callback queue is bounded: excessive OUTPUT events may be dropped so a slow extension cannot stall the terminal, and lifecycle events remain separately delivered.

See the updated [Lua runner example](../examples/runner-extension/) for a real
`descriptor()` and `onEvent()`, JUnit tests for command arguments and diagnostics,
and an optional actual Lua/luac invocation. Its project markers are deliberately
simple (`*.lua`, `*.rockspec`); use unique descriptor IDs. User-selected configuration
still takes precedence. On disable/profile switch, Frame removes registered
runner contributions; any extension-owned state must be released in `close()`.
A runner may provision only a trusted pinned upstream tool, and that tool should
never modify global user toolchains.
