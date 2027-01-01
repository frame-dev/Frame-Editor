# Editor tabs and split layout

Use the Window menu or Command Palette to pin/unpin the current tab, select the next/previous tab, reorder the selected tab, focus the other group, or move the current tab to the other group. Tab context menus expose the same controls. A pinned tab is labelled **[Pinned]** and stays at the beginning of its group. Dragging or moving a tab keeps pinned and unpinned tabs in their respective sections. Clicking the tab close control on a pinned tab does not close it; use the explicit Close action (which retains normal unsaved-change confirmation) or unpin first.

Default shortcuts:

| Action | Shortcut |
|---|---|
| Pin/unpin | Ctrl+Alt+P |
| Next/previous tab | Ctrl+Page Down / Ctrl+Page Up |
| Move tab left/right | Ctrl+Shift+Page Up / Ctrl+Shift+Page Down |
| Focus other group | Ctrl+Alt+G |
| Move tab to other group | Ctrl+Shift+G |

Existing customized shortcuts are respected. Split right and Split below still use a maximum of two editor groups. Moving and merging tabs reuses the live document, preserving dirty content, caret and undo history without saving a file. When session restoration is enabled, Frame additionally remembers each recoverable tab's pin state, order and group, both group's selected tabs, active document, orientation and divider proportion. Legacy sessions remain readable; unavailable files and changed disk content use the existing recovery checks. Draft recovery preferences remain unchanged. This is session restoration, not named workspace-layout presets; it does not create duplicate views of the same document.
