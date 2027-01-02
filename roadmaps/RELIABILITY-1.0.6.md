# Frame Editor 1.0.6 – reliability validation

## 3.1 Managed language-server lifecycle (in progress, 2027-01-02)

The previous full validation-only matrix [53217784284](https://github.com/frame-dev/Frame-Editor/actions/runs/53217784284), source b6c671d, verified actual managed JSON/YAML schema completion and diagnostics, Python/PHP/HTML/CSS completion, Python external-file reindexing, version switch, actual native archive/runtime checks and isolated tool provisioning across the native package jobs. It had 1,388 Maven cases, 1,350 passes, 38 existing conditional skips, no failures or errors. No release.

### Focused macOS baseline

JDK25, isolated Surefire homes, 23 cases, 22 passes, one conditional live-tool provisioning skip (that live gate ran in the prior complete matrix), no errors/failures. ManagedLanguageServersTest, ManagedToolDownloadsTest, ManagedToolchainServersTest, LanguageServerLifecycleTest, LanguageServerRecoveryTest, LanguageServerDiagnosticsTest, LspLifecycleGuiTest, LspRecoveryGuiTest, WorkspaceNavigationGuiTest. Eight fixture child starts with zero still live; three editor project-close/last-tab cases with no retained processes. Bounded crash retries (four launches, two notifications), real child EOF retirement, current-only diagnostics, coalesced typing and cancellation, unsaved recovery and native editor completion verified. Local elapsed Maven time 30.03 s.

### New real managed offline regression

Extend the existing packaged ManagedLspSmoke, not a second package install in hosted validation. First provision real Pyright using the existing pinned registry flow. Spawn an isolated child JVM with the already installed managed server, an empty npm cache, npm offline mode and empty isolated user/global npm config files; no system network or real user profile settings changed. Verify intact compatible pinned version reused when registry metadata is unavailable; attempt a different unavailable pinned major, verify the failure propagates, active pointer remains exact, no incomplete stage remains and automatic retry is throttled. Re-run a manual supported-pin check and request an actual project-local Python method via LSP in the fresh process. Await shutdown and verify no owned child is still running. Assert explicit executable override takes precedence and failed-pin update cannot replace the selected tool; do not run the alternate executable as an LSP. Restore fixture override file. Local native Mac smoke passed twice, final pass includes explicit override. This exercises npm offline operation, not an assertion about every internet-dependent editor feature.

### New native profile-switch regression

In an isolated editor profile, enable a reviewed fixture extension contributing a Python protocol-server command. Start it and verify real wire completion (launch1). Make an unsaved edit and observe the actual slow request starting over the wire before switching to a new profile without the extension. Verify the old document becomes unavailable, tab detaches its server, process is retired, unsaved text remains, and no stale completion/error callback reaches the editor. Switch back to Default, verify a new real process (launch2), exact new unsaved text and completion labels, unchanged saved file, then retire the second child on close. Local macOS 1/1 passed with no failures/errors/skips. This is a deterministic protocol fixture, not an assertion that every third-party LSP behaves identically. The separate real Pyright/structured smoke verifies real managed executable operation.

Next: validate both new checks on Windows, macOS and Ubuntu with the unchanged full package/extension gate. Keep 3.1 open until the native matrix is confirmed.
