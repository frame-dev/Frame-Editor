# Frame Editor 1.0.6 — acceptance workspace

This is a disposable preview project, not your regular workbench profile. Change anything here; use Undo or Git to restore the examples. Do not paste personal credentials or source code into the examples.

## Start here

Open this README, src/main/java/ch/framedev/preview/Demo.java, web/index.html, and the profile file. The preview has its own settings and extension storage. The optional extensions are built from the exact candidate; provider sessions require your explicit connection and consent.

| Area | Exercise |
| --- | --- |
| Java completion | In Demo.java type test.strings. and press Ctrl+Space; try repeated completion and parameter signatures. |
| Java errors and Quick Fix | Temporarily remove the List import or throws IOException; observe errors as you type, use Quick Fix, then Undo. |
| Import organization | Add an unused import. Use Organize Imports; enable the Java on-save setting and save; use Paste and Organize Imports with Ctrl+Shift+V. |
| Project runtimes | Inspect the Java project / Diagnostics status; Java 25 is the default sample target. Open the supplied Java 8/27 and Maven/Gradle annotation-processor projects under fixtures/ separately. See fixtures/README.md. |
| Run / Debug / Tests | Run Demo with working directory at this project; set a breakpoint in sum, step and inspect variables. Run DemoTest, change expected value to 13 to observe failure and restore. |
| Codex | Open the Codex tool and connect explicitly if desired. Use the comment in Demo.java for a multiline suggestion, then Tab to accept, Escape to dismiss; no provider credentials are copied. |
| Editor and Git | Open tabs, use Explorer Enter, File Structure, Problems, project search/replace preview, Git changes, navigation history and Command Palette. The disposable Git project has a baseline commit. |
| Live preview | Open web/index.html. Start Web Preview; explicitly allow local JavaScript if desired. Click the counter, edit CSS, switch files, follow the local second page, stop/restart. |
| Markdown | Use Code/Preview/Side by side on this README including the table, task list and code below. |
| JSON/YAML/XML | Open config files and try formatting, schema/diagnostic support and completion where the appropriate verified language extension is enabled. |
| Profiles | In Extensions use Import profile on profile.frame-profile.json, review it, verify current profile stays active, and use Undo import. Export and re-import to a new name. |
| Diagnostics and recovery | Open Diagnostics and status, navigate with keyboard, copy a sanitized report, review language-server manager and missing-service states. |
| Accessibility | Switch themes including light/dark, resize docks, use Focus editor/Focus project Explorer and arrow/Enter navigation. App scale can be changed in isolated settings and applies after restart. |
| Performance | Open and close several files, edit continuously, switch projects and inspect Diagnostics. Measured baseline and retained coverage documents are in the preview's evidence folder. |

- [ ] Java semantic completion and Quick Fix
- [ ] Preview state and both themes
- [ ] Portable profile import/undo
- [ ] Codex multiline suggestion (only if you choose to connect)
- [ ] Runner/debugger/test results

    var values = List.of("one", "two");

The exact release candidate is not yet released. Full hosted verification waits for your acceptance of this preview.