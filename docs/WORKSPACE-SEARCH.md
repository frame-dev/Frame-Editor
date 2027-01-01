# Workspace search and reviewed replacement

Open a project folder, then use **Find in project** (Ctrl+Shift+F with the default keymap). The search dialog stays open while you work. It only scans the explicitly selected project; opening the editor without a project does not search your home folder.

- Enter search text, optionally enable case-sensitive matching, whole words or Java regular expressions. Whole words treat Unicode letters, marks, numbers, underscores and dollar signs as identifier characters.
- Include and exclude globs are semicolon-separated. Bare patterns such as `*.java;*.kt` match filenames at any depth; `src/**`, `**/*.xml` and `generated;*.log` also work. Excludes take precedence. Common build/dependency directories (`.git`, `.idea`, `target`, `node_modules`, `.gradle`, `build`, `__pycache__`, `.venv`) are always skipped. Symbolic links are not followed.
- Adjust maximum returned matches, maximum file size (KiB) and maximum visited files. Defaults: 1,000 matches, 4,096 KiB, 100,000 files. Search results arrive incrementally; **Cancel search** stops further scanning and keeps visibly labelled partial results. Changing the query or filters invalidates old results.
- Named open documents contribute their current unsaved text, not stale disk copies. Unsupported/binary and oversized files are skipped. The status reports discovered matches, searched files and skipped files. A per-file regex time budget and bounded snapshot memory protect the editor from excessive work.
- Double-click a result or use Enter to navigate to its line and column. Results refer to the searched snapshot; run a new search after editing if you need up-to-date positions.

## Reviewed replacement

Enter replacement text (empty means deletion). In regex mode Java-style numbered groups such as `$1`, `$0` and named groups are supported. Non-regex replacement is literal text, including dollar signs and backslashes. Select individual matches via the **Use** checkboxes, or use **Select/Clear file** and **Select/Clear all**.

Click **Review selected replacements**. Select a file in the before/after window and inspect the complete changed text; deleted and inserted ranges are highlighted. Click **Apply to editor tabs** only if the selected changes are correct.

Frame checks that every selected file's real path, disk identity, timestamp and SHA-256 bytes still match the search snapshot. Open buffers must still have exactly the same tab identity, revision, content, saved fingerprint and dirty state. A changed disk file, closed/opened tab or changed buffer blocks application before edits. The review limit is 32 files per operation, up to 524,288 characters per file's before/after preview and 8,000,000 characters across the review. Select fewer files for larger changes.

Only the reviewed replacements are applied as **unsaved edits in ordinary editor tabs**. Nothing is saved automatically. Each affected file gets one normal undo operation, and the editor's existing unsaved-session recovery continues to apply. You may inspect, undo or explicitly save the tabs afterward. If another program changes a file after the preflight, the ordinary save fingerprint check still protects the disk from being overwritten without review.

The normal editor supports UTF-8 source, including UTF-8 BOM and consistent LF/CRLF/CR line endings. Search-only results from mixed line endings or externally changed buffers cannot be replaced via this dialog; resolve the file manually instead. Non-UTF-8 and binary files are not modified. No cross-file disk transaction or automatic Git commit occurs.
