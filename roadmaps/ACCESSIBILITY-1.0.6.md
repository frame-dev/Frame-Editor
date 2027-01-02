# Workbench accessibility and scaling verification — 1.0.6

## 6.1 Keyboard and accessible controls

- Command palette now offers **Focus editor** and **Focus project Explorer** without claiming new default shortcuts. Existing configured shortcuts are retained.
- Explorer file tree has a descriptive accessible name, keyboard selection, Enter to open, and Shift+F10 context menu. Focus Explorer reveals the project panel without opening an unrelated file.
- Structure has named tree/filter controls; keyboard selection stays in the tree, Enter navigates. Existing mouse and programmatic navigation is retained.
- Search fields/results have accessible names and associated labels, including the wrapped replacement editor. Search and review controls keep existing behavior.
- Notifications bell and explicit history view are keyboard reachable. Unsolicited toasts and diagnostic hover cards deliberately do not request focus; use Notifications or Problems/Quick Fix actions for their keyboard-accessible equivalent. Language support status action is keyboard focusable.
- Existing toolbar, activity bar, menu actions and configuration shortcut behavior are retained. Diagnostics has already been verified in 4.3 with arrow-key navigation, Enter/Escape and sanitized copy.

Windows focused suite: 11 cases, 10 passed, one conditional skip (directory symlink unavailable), no failures or errors. Included actual editor file-open action, accessible Explorer/Structure/search/notifications controls, configured save binding preservation, notification focus/painting, search, diagnostics, and actual JUnit pass/fail/cancellation; native Arch Hyprland all 11/11 passed (59.262 s), native macOS 10/11 first pass with one test-only lexical/canonical temp-path assertion; corrected b874081 changed only that test and passed on all three platforms (Mac 1/1, Arch 1/1, Windows 1/1). Product code unchanged, all 11 Mac cases ultimately proven, Windows symlink skip only.

The automated checks exercise real Swing controls and bindings. They do not establish comprehensive screen-reader speech output or physical mixed-DPI multi-monitor usability; these remain limitations unless independently tested.