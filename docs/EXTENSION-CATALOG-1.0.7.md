# Extension catalog discovery (1.0.7 development)

Open **Extensions → Browse official extensions**. Search by identity, description, author, version, category, platform, architecture, host prerequisites, dependency identity/range, local filename or status. Search is case-insensitive and matches every normalized word. Category and status filters compose and retain the selected identity when possible.

The current catalog shows release identity, author, category and available/installed version without conflating release readiness with local/profile state. Status filters include installed, available, enabled, compatible releases, update available, needs review, incompatible and missing dependency. Details list the actual verified manifest platform/architecture restrictions, Java minimum, inclusive/exclusive Frame and API ranges, host capability prerequisites, declared capabilities, and local installed compatibility. An omitted platform or architecture restriction means **not restricted by the manifest**, not proof a runtime is available on every platform. The older verified catalog format remains supported; official IDs receive a deterministic fallback category when an older manifest omits a category. All 20 current official source manifests declare category and description for later packaging.

Optional metadata fields:

```properties
category=languages
description=Example language server integration.
dependencies=example.core:1.0.0:2.0.0
optionalDependencies=example.theme:1.0.0:2.0.0
```

Categories: `languages`, `web`, `config`, `ai`, `formatting`, `tools`, `other`. Descriptions are bounded plain text. The release index preserves these fields and dependency declarations under its existing verified asset/hash association. Static metadata parsing rejects bad ranges, duplicates and self-dependencies. Manifest omission does not invent dependencies. The same dependency grammar is used by the local JAR validator.

Dependency status is a **read-only snapshot of directly declared dependencies** in the active profile: absent, duplicate/unverifiable identity, version out of range, incompatible, or not enabled. Optional missing dependencies are reported without blocking. The browser disables install/enable for entries whose direct required dependencies are not ready; use separate explicit review and refresh. The direct status was introduced in roadmap 3.1; the separate [reviewed dependency planner](EXTENSION-DEPENDENCIES-1.0.7.md) in 3.2 adds explicit cycle/conflict-safe transitive planning and reviewed dependency actions. Nothing is installed or enabled automatically merely by browsing. Existing metadata checks and digest/profile trust review remain unchanged. Do not infer API sandboxing or runtime readiness from a compatible release label.

The catalog and local inventory are read off the EDT; no disk reads in cell renderers or search. On catalog refresh failure the last in-session catalog is explicitly stale and installs remain disabled. Persistent offline cache/version history and rollback remain roadmap 3.3. The native dialog uses reachable pinned action controls rather than overflowing a narrow footer.

## Native evidence

Exact implementation 7993e4d4bd9cfdb25a4c5053ebbe105ee80ca146: Windows, native macOS and Arch Hyprland each 22 passed of 24 focused tests (two existing opt-in live catalog/network tests were not invoked), no failures/errors. Native real dialogs exercised category/status/search combinations, prerequisite details, missing versus optional dependencies, real compiled provider profile enable/disable updates and narrow pinned action controls, stale catalog behavior, verified manifest/index metadata, legacy and official Python example activation. Release staging/source validation 14/14 on each platform, including all 20 category/description source declarations and dependency schema roundtrip/rejection. No release or full matrix run.

See [version history, reviewed updates and rollback](EXTENSION-VERSIONS-1.0.7.md) for exact version selection and persistent offline snapshots.
