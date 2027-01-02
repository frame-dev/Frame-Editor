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
## 6.2 Typography, contrast and application scale

The Diagnostics dialog now scales row padding, margins, button gaps and preferred/minimum geometry with the configured application scale and constrains its size and position to the receiving display's usable bounds. It retains compact controls, live theme colors, disabled/enabled action behavior, and the native operating-system DPI transform.

Windows targeted suite: 8/8 passed (42.327 s). The real Main startup tested application scales 100/150/200% with increasing font/button sizes, live Shades of Purple, Light and Nord changes, contrast and complete button bounds; the established 100/125/100/50% startup/reset regression verified toolbar, dock/control dimensions and preserved native DPI. Existing all-theme diagnostics and actual Problems narrow docks and workbench theme tests passed. No system accessibility/display settings or real editor profile changed. Native macOS 8/8 (36.993 s) and Arch Hyprland 8/8 (44.433 s) passed on exact code 8e88bad, no failures or skips. Native application scale and theme changes verified without changing system settings; physical mixed-display behavior remains untested.
## 6.3 Representative keyboard and visual regression checks

Diagnostics now draws a contrast-adjusted selected-row marker, keeping selected and unselected states visually distinct even where theme selection colors are subtle. Native Swing regression renders the actual selected/unselected cell into a test image in each installed theme, verifies changed pixels and a minimum 3:1 marker contrast, and redispatches Down/Enter key events specifically to the isolated list. Enter opens the real Debugger recovery panel, without sending global keystrokes to other applications. Existing Diagnostics, Workbench accessibility and notification toast pixel tests remain in the focused group.

Windows targeted group: 6/6 passed (23.118 s), no failures/skips. Native macOS 6/6 (22.709 s) and Arch Hyprland 6/6 (27.313 s) passed on exact code a70629a, no failures or skips. Real target-component key-event dispatch and all-theme selected-row pixel checks passed on all three platforms.

Scope limits: these are targeted application keyboard-event dispatch and rendered-control regressions, not evidence of every physical keyboard layout, all assistive technology or full screen-reader speech output. Native display scaling is preserved and application-scale startup was exercised on the three platforms; physically moving a window between mixed-DPI monitors, external screen readers and OS accessibility combinations still require manual validation. Tests do not change the user's system settings or actual clipboard.