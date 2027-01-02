# Frame Editor 1.0.9 - Java and Project Workflow Update

Status: planned. Improve Java development reliability and project workflows after 1.0.7 and 1.0.8. Preserve existing behavior, profiles, and backward compatibility. Complete focused checks during development; run the complete release matrix only after user acceptance.

## 1. Quality and reliability

- [ ] Ensure Maven and Gradle dependencies resolve reliably. Diagnose missing imports, unresolved artifacts, and incorrect JDT LS configuration without hiding compiler errors.
- [ ] Detect project JDKs, Maven and Gradle wrappers, toolchains, language levels, and required runtimes; explain incompatible versions and allow explicit selection.
- [ ] Show project import, indexing, and dependency resolution progress, with actionable errors and safe retry or reload commands.
- [ ] Support Maven reactor and Gradle multi-module projects, including included builds, sibling-module dependencies, generated sources, and test source sets.
- [ ] Refresh classpaths after build-file changes, annotation processing, and dependency updates without losing unsaved edits; verify offline cache reuse and recovery.

## 2. Java editing and refactoring

- [ ] Improve Java completion ranking, Ctrl+Space, method signatures, overload suggestions, chained methods, and documentation from actual JDT LS results.
- [ ] Improve as-you-type diagnostics and Quick Fixes for missing imports, checked exceptions, missing methods, type mismatches, and unused code.
- [ ] Provide reviewed refactoring actions: Rename across project files, Extract Variable, and Extract Method when supported by JDT LS; preview changes and support undo.
- [ ] Improve Java navigation with go to definition, implementations, references, type hierarchy, and project-wide symbol search across source and dependencies.

## 3. Maven and Gradle project tools

- [ ] Provide integrated Maven and Gradle tool windows showing modules, lifecycle phases, tasks, dependencies, and execution status.
- [ ] Add project-aware dependency search, add, update, and remove actions with a preview of build-file changes and explicit approval before applying.
- [ ] Show dependency trees, scopes, version conflicts, and unresolved artifacts; make dependency and artifact details easy to inspect.
- [ ] Improve build and test actions for selected modules, classes and methods with clear output, progress, cancellation, and actionable failures.
- [ ] Provide a unified Java project diagnostics panel for JDK, Maven, Gradle, JDT LS, project configuration, indexing, and dependency status, with sanitized exportable reports.

## 4. Validation and release acceptance

- [ ] Add focused regression tests for old settings, dependency resolution, multi-module import, reload, Java completion, Quick Fixes, and refactoring without weakening existing tests.
- [ ] Verify real Maven and Gradle projects and native GUI workflows on Windows, macOS and Linux, including Arch Hyprland; document actual limitations and conditional skips.
- [ ] Prepare an isolated acceptance preview containing runnable sample Maven and Gradle projects, a dependency issue fixture, and a checklist for all new features.
- [ ] After user acceptance, run the complete GitHub validation matrix and publish only after all release gates pass; update the local roadmap, GitHub, release notes, README and website.
