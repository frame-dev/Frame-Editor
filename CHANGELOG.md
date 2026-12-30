# Changelog

## Current development build

### Linux editor
- Use an in-editor completion overlay on Linux, avoiding native popup focus loss on Wayland/XWayland.
- Adaptive popup sizing, visible keyboard selection, resize grip, mouse selection, Enter/Tab insertion, Ctrl+Space and Ctrl+Shift+Space.
- The welcome screen scrolls in small windows, preserving usable action buttons.
- Wait for language-server shutdown before cleaning up temporary workspaces.

### Language support
- Notify active servers of saved files and external project changes, batching filesystem events and skipping generated/dependency folders.
- Java project dependency refresh on Maven/Gradle descriptor changes and a new manual **Refresh Maven / Gradle dependencies** command.
- Enabled npm-backed extensions can prepare missing servers and check for compatible patch updates in versioned Frame-owned directories. Existing global tools and bundled JDT LS remain separate.
- Configurable automatic installation and updates; separate package and executable validation before switching versions.

### Distribution and licensing
- Add the Frame Editor License for original application materials: use and unmodified redistribution permitted, modified redistribution requires written permission.
- Include the license in native Windows, Linux and macOS packages and enforce its presence in release validation; third-party notices remain separate.
