# Frame Editor 1.0.8 - themes and design

Status: planned (2027-01-01). Start after 1.0.7 is complete and approved. Keep previous release gates independent; no publication without separate approval.

## 1. Theme inventory and visual direction

- [ ] Audit the 13 currently bundled themes (Abyss, Aurora, Cobalt, Dark, Ember, Glacier, Light, Midnight, Nord, Orchid, Parchment, Rosewater and Shades of Purple), including custom and extension-provided palettes. Record readable/contrast problems and current screenshots before changes.
- [ ] Define an internally consistent design system for Frame: semantic surface, border, text, accent, selection, focus, warning/error/success and disabled states; spacing, typography, icon sizing and density. Preserve existing user preferences while adding opt-in alternatives.
- [ ] Add a curated set of at least eight genuinely distinct new themes (for example deep violet/blue, graphite, muted teal, warm dark, OLED, cool light, warm light and high-contrast light/dark variants). Prefer original palettes with clear intent instead of many near-identical recolors; choose final names and colors after visual review.
- [ ] Verify existing and new themes on source code, diagnostics, Git diffs, search highlights, terminal ANSI colors, Markdown and web preview, Run/Debug/Test, dialogs and official extensions. No theme should rely only on red/green or a dark-only hard-coded color.

## 2. Theme editor and personalization

- [ ] Expand the theme picker with searchable categories (light/dark/high contrast, built-in/custom/extension), swatches, actual editor preview and clear active/installed status. Make preview reversible and preserve the selected theme after restart/profile switch.
- [ ] Improve the theme editor with named semantic colors, per-language syntax preview, UI sample controls, preview of diff/diagnostic states, contrast indicators, fallbacks and undo/reset per setting. Never overwrite a bundled or third-party theme silently.
- [ ] Support versioned theme import/export and safe duplication, rename and delete of user-created themes; validate malformed, incomplete and older schema input, and preview before applying. Preserve custom overrides and existing profile settings.
- [ ] Make accent, editor font and size, line height, UI density and supported icon/visual preferences independently configurable when safe. Preserve keyboard shortcuts and native accessibility preferences.
- [ ] Expose additive, documented theme contributions for third-party extensions, with defaults for missing tokens, compatibility metadata and lifecycle-aware theme changes. Verify previously supported third-party themes.

## 3. Complete workbench design

- [ ] Refine title area, compact menu bar, toolbar, activity/side bars, editor tabs and breadcrumbs, status bar, sidebar headings and file rows into a coherent visual system; use consistent icon alignment, meaningful tooltips and clear mouse/keyboard states. Retain existing commands and shortcuts.
- [ ] Improve dock headers, tab groups, pinning, dividers, drag targets and narrow-layout controls across left/right/bottom docks. Preserve saved layouts, existing tool-window positions and accepted Problems layout unless a concrete issue justifies change.
- [ ] Bring Explorer, Structure, Git, Search/Replace, Problems, Terminal, Debugger, Test Explorer, Extension Browser, Language Server and other tool views into the same visual language. Keep full functionality, scrolling and selection at narrow and enlarged sizes.
- [ ] Modernize Settings, Profile Preferences, Theme Editor, Extension Browser, Command Palette, notifications, confirmations, dialogs, About and What's New using accessible controls and predictable keyboard focus.
- [ ] Refine welcome/startup and empty/error states with helpful actions, consistent logos and restrained animation. Preserve startup measurements; do not add unnecessary initialization or delay first useful editor view.

- [ ] Improve Open Recent Project: make the last and recently opened projects clearly accessible from the welcome screen, File menu and Command Palette. Show project name and path, retain bounded deduplicated project history across restarts, handle missing or renamed folders and allow removal or clearing; reopening must respect existing unsaved-document safeguards. Verify actual selection, reopening, history persistence and keyboard access on Windows, macOS and Linux.

## 4. Editor and specialized views

- [ ] Improve text editor visual hierarchy, gutter/line numbers, indentation guides, selection/current-line highlighting, fold markers, inline completion/parameter hints and diagnostic underline/readability. Preserve caret position, undo/redo, completion behavior and actual source encoding.
- [ ] Verify Git diff/conflict review, Markdown code/table/task-list rendering and dynamic web preview in every palette; maintain live rendering and local resource/JS consent boundaries rather than reworking approved functional behavior.
- [ ] Harmonize Codex, Copilot and future extension panels with semantic theme colors, clear status/action affordances, readable rich text, compact responsive controls, and live theme changes; keep all existing consent, scope, history and staged-review functionality.
- [ ] Ensure extension-provided tool views and commands continue to appear and behave correctly after changes to icons, spacing and theme tokens; do not require extension developers to use private UI internals.

## 5. Accessibility, scaling and performance

- [ ] Measure text and interactive control contrast in light/dark and high-contrast palettes (aim for 4.5:1 normal text and 3:1 large text/non-text UI where applicable). Improve keyboard-only operation, visible focus, accessible control names and distinguishable status signals.
- [ ] Test 100%, 125%, 150%, 200% scaling, small windows, narrow docks, enlarged fonts and multi-monitor transitions on Windows, macOS and Linux; document physical display or screen-reader limitations.
- [ ] Profile theme switching and editor startup/painting before and after visual changes, with short repeatable measurements for responsiveness, heap and large files. Do not trade stability or responsiveness for cosmetic animation.
- [ ] Preserve existing profile/theme settings, unsaved documents and window/dock layout across upgrades, live theme changes and restart. Provide safe fallback when an extension theme is unavailable.

## 6. Verification and release

- [ ] Create real screenshot matrices of every bundled theme and representative editor, dock, dialog and extension view. Use synthetic projects only; update README and theme gallery with actual final light, dark and high-contrast examples, not mockups.
- [ ] Verify new and existing themes and UI interactions on Windows, macOS and Linux, including representative physical keyboard/focus cases, screen scaling, profile switches, extension activation/deactivation and rollback. Run the quick validation path during development and every required native release test before publication.
- [ ] Show a local preview of design and new themes for manual acceptance; record accepted changes neutrally, address concrete visual defects and obtain separate release approval.
