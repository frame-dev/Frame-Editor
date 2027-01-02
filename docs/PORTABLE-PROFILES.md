# Portable profiles

Open **View > Extensions** and use **Export profile**, **Import profile**, or **Apply extension preferences**.

- Export selected effective theme, editor preferences and core keyboard shortcuts. Review the contents, then choose a new file. Existing files are not overwritten.
- Import validates the file and current workbench compatibility before displaying a preview. Choose a new profile name. The imported profile is inactive, has no trusted extensions, and does not alter the current profile or open documents. Switch to it explicitly when ready.
- Optional extension preferences are separate because structured extension settings are shared across profiles. Export requires selecting an already-enabled extension; only compatible boolean and integer settings are portable. Free-form strings, choices, paths, credentials and sensitive identifiers are excluded. To apply them on another computer, explicitly enable/review the extension through the normal manager, choose **Apply extension preferences**, choose one compatible owner and review the displayed old and new values. Importing the workbench profile never applies extension settings; applying preferences never activates extensions. Incompatible, disabled or missing owners are not selectable.

## Format (schema 1)

UTF-8 JSON, maximum 512 KiB. The root has the format marker, schema, name, preferences and optional extensionSettings. Unknown/duplicate fields, invalid value types, excessive nesting and unsupported versions are rejected.

Example (synthetic values only):

    {
      "format": "frame-editor-profile",
      "schema": 1,
      "name": "Java workbench",
      "preferences": {
        "settings": {
          "theme": "Nord",
          "wordWrap": true
        },
        "shortcuts": {
          "save": "ctrl S"
        }
      },
      "extensionSettings": {
        "demo.owner": {
          "flag": true,
          "count": 4
        }
      }
    }

Omit a category to inherit shared defaults; an explicit shortcut object represents a complete selected core shortcut map, including intentionally unassigned commands. Individual unknown or extension-owned commands are not installed as core shortcuts. Imported theme and mapped shortcut conflicts are validated against the receiving workbench.

The optional extension object uses the extension's declared owner ID and setting IDs. The receiving extension must expose matching eligible fields and validate each value. Application is separately confirmed for one owner at a time and refuses stale reviewed values. No credentials, private chats, account data, executable paths or trust records belong in a portable profile.

## Verification (1.0.6)

Windows: six focused tests passed, no failures or skips. Included strict JSON and extension data round trips, rejection of invalid/duplicate/sensitive fields, no-overwrite export, active-profile/trust preservation, stale extension setting review rejection, and the real profile manager export/preview/file selection/import flow. Native macOS: 6/6 passed (11.842 s); Arch Hyprland: 6/6 passed (16.350 s), both on exact code d93a8ae, no failures or skips. Actual profile-manager file chooser, export preview and inactive import succeeded on all three systems. Full GitHub validation follows accepted preview.
### Privacy and compatibility hardening

Portable profile/theme labels reject path separators, markup and control characters. Import/export reject symbolic-link files; existing export files cannot be overwritten. Extension portability checks both identifiers and labels for sensitive categories; only supported primitive values are selected. Disabled or incompatible owners cannot be selected, and a reviewed owner must still be enabled when Apply is confirmed. The original settings and unrelated extension fields stay unchanged.

Windows focused privacy suite: nine tests, eight passed and one conditional skip because the environment could not create a symbolic link; no failures/errors. Native macOS 9/9 (11.158 s) and Arch Hyprland 9/9 (16.978 s) passed on exact code d6f91b5, including real symbolic-link rejection and GUI import; zero failures or skips. The Windows skip is limited to link creation support.
### Conflict handling and undo

The import preview suggests a unique inactive profile name, including case-insensitive conflicts. A conflicting user-edited name is rejected rather than replacing an existing profile. The import notification offers **Undo import**. It removes only the exact newly imported inactive profile if the profile manifest has not changed since import; switching, renaming, adding trust or another profile update invalidates the undo receipt. No current profile, shared preferences or open documents are overwritten.

For separately reviewed extension preferences, **Undo preferences** restores only the reviewed values if the same extension is still enabled and those values have not changed. Other settings are preserved. If the review is stale, nothing is overwritten.

Schema 1 is the initial portable format; earlier workbench-only files from the initial schema-1 implementation omit the optional extensionSettings section and remain readable. Older local extension profiles and enabled.txt migration retain their existing separate migration path; a trust manifest is never accepted as a portable import.

Windows focused rollback suite: 13 cases, 12 passed and one conditional symlink-creation skip, no failures/errors. Existing legacy migration and profile lifecycle, collision-safe names, rollback after import, stale rollback rejection, and the real GUI with an unsaved document were verified; unrelated extension fields were preserved. Native macOS 13/13 (11.830 s) and Arch Hyprland 13/13 (17.655 s) passed on exact code 3639730, zero failures or skips. Real GUI import and undo retained the unsaved draft on all three platforms; native symlink checks passed.