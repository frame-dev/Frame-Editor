# Changelog

## Current development build

### Linux editor
- Use an in-editor completion overlay on Linux, avoiding native popup focus loss on Wayland/XWayland.
- Adaptive popup sizing, visible keyboard selection, resize grip, mouse selection, Enter/Tab insertion, Ctrl+Space and Ctrl+Shift+Space.
- The welcome screen scrolls in small windows, preserving usable action buttons.
- Wait for language-server shutdown before cleaning up temporary workspaces.

- Completion lists use a single column and concise, one-line symbol labels; Right/Left opens or closes a separate documentation pane.
- Hover over diagnostics to view the problem, copy the error, or choose an actual LSP quick fix, including ambiguous imports.
- Live language-server and project update statuses appear in the status bar.
- Navigate to declarations, types, implementations and references from the editor context menu. Open external Java library source or signatures in a read-only editor tab.
- Frame window/taskbar icons and a native Windows executable icon.

### Language support
- Notify active servers of saved files and external project changes, batching filesystem events and skipping generated/dependency folders.
- Java project dependency refresh on Maven/Gradle descriptor changes and a new manual **Refresh Maven / Gradle dependencies** command.
- Enabled npm-backed extensions can prepare missing servers and check for compatible patch updates in versioned Frame-owned directories. Existing global tools and bundled JDT LS remain separate.
- Configurable automatic installation and updates; separate package and executable validation before switching versions.
- Real Maven and Gradle dependency reindexing, managed Python/PHP/HTML/CSS completion, version-switch and license checks are now release pipeline tests.

- New Force Refresh Dependencies repair action for Maven and Gradle, and Clean Workspace & Reindex for Frame-owned project indexes.

### Formatting and extensions

- Built-in XML, YAML and JSON formatters; custom formatter registration API and separate Python Formatting extension using locally installed Ruff.
- Format Document With lets users select a contributed formatter.

### Distribution and licensing
- Add the Frame Editor License for original application materials: use and unmodified redistribution permitted, modified redistribution requires written permission.
- Include the license in the editor and extension JARs and native Windows, Linux and macOS packages and enforce its presence in release validation; third-party notices remain separate.
