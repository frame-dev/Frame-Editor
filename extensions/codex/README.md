# Codex for Frame Editor

Optional Java extension, separate from the Frame Editor core. The extension does not include a model or sell access to AI. It requires an eligible ChatGPT account and usage is subject to that account's Codex plan/limits.

## Use
1. Install and enable the trusted extension from Frame’s Extensions view. Open **Codex: Open Codex** from the command palette.
2. Select **Install Codex** to install the official checksum-pinned OpenAI app-server package in Frame’s extension tools. Alternatively, select a compatible official executable with **Configure CLI**.
3. Connect and select **Sign in with ChatGPT**. The upstream app-server handles its native browser callback and credentials inside Frame's separate extension data directory. Frame does not obtain or log an API key, reuse other Codex installations' credential files, or open their conversations.
4. Pick **Chat (read-only)** or **Edit (review required)**, enter a prompt, then explicitly select the saved project files to share. Do not select secrets. The selected files must be supported, bounded UTF-8 text, and unsaved selected files must be saved first.
5. Chat uses an isolated **tool-free** thread with no local environments or filesystem tools. Only the explicitly selected saved source text (maximum 300,000 characters), recent conversation, and prompt are sent. Edit uses an upstream named permission profile with a single isolated staging root, minimal platform reads, and network disabled by default. Ordinary sandboxed commands can use installed tools on PATH and selected standard build-tool environment variables; arbitrary inherited environment variables are not exported to shell tools. Explicit, one-time human approval is available for a specific command (including a retry outside the sandbox), or a supported managed-host request; exact additional regular-file reads and ordinary local folder reads may be granted for the current turn, after explicit confirmation. A folder grant covers all its subfolders and files (including files added during the turn); contents may be sensitive and may be sent to Codex. Frame rejects volume roots, home or broad system roots, credential paths, linked/remote paths that it can detect, and directories that cannot be boundedly checked. No folder write, network, or persistent grants are implied. No session-wide or persistent grants, blanket network grants, or ambiguous file-change approvals are sent. An approved command can run with your user privileges, including accessing the network, reading or modifying live files, or invoking other programs before the staged review. Approve only commands you understand. The confirmed profile and root must match before sending. Unsupported restrictions fail closed.
6. **Windows Edit:** Uses the official MXC backend. Frame checks readiness; no elevated setup is required. Restricted Edit remains blocked if the runtime cannot confirm its required restrictions. Tool-free Chat does not require elevation.
7. Edit proposals display each changed or new file with its before/after content. Only accepting the review applies the exact proposed changes. A changed original or dirty editor buffer blocks application. Deletions are not supported. Tests may require tools/configuration available within the restrictive sandbox. A launcher may be present on the host PATH but hidden by the sandbox. For a relevant Maven build request, Frame shares only the resolved Maven launcher path (not the entire PATH). If the launcher is inside a verified Maven distribution, you may explicitly approve read-only access to that exact distribution directory for the current turn. This does not grant cache writes or network access. If a build still cannot run, Codex may request approval of the exact command with the staged working directory. Any separately approved command outside its sandbox is not covered by this review and can have immediate side effects.

The official protocol is documented at [Codex app-server](https://developers.openai.com/codex/app-server). The browser account flow uses app-server's managed `account/login/start` (ChatGPT), `account/read`, and `account/logout`. The app-server bundle comes from the official [OpenAI Codex release](https://github.com/openai/codex/releases/tag/rust-v0.180.0), with per-platform SHA-256 digests pinned in source.

Verification: protocol fixture and fail-closed permission checks; real upstream Windows empty-account tool-free thread negotiation and readiness (no elevation), plus native MXC command execution (shell, Java and Git version checks) and exclusion of a synthetic non-allowlisted environment variable; Debian WSL empty-account restricted read and edit profile negotiation. The optional FRAME_TEST_CODEX_NATIVE=true test verifies downloaded official runtime on the current platform without signing in or starting a model turn. Real browser sign-in, plan entitlement, OS sandbox behavior and model turns require a user-authorized end-to-end session; no such account operation is part of automated tests.

## License

The source and documentation in this extension module are provided under the
[MIT License](LICENSE.txt). The Frame Editor core remains subject to its own
separate license; the upstream Codex app-server and third-party dependencies
remain subject to their own licenses. Installing or modifying this extension
does not change those separate licensing terms.

## Model selection and chat zoom (Frame 1.0.4)

After sign-in, the model selector uses the model list reported by the connected Codex app-server; Automatic leaves the server default unchanged. The actual model reported for each new thread remains visible. Ctrl+mouse wheel or Ctrl+plus/minus changes conversation and composer text size; Ctrl+0 resets the chat size. This does not change the main editor zoom or permissions.

## Access selector (Frame 1.0.5)

Only directory access is the default in Edit mode. It retains the isolated staging workspace, explicit additional approvals and staged file review. Chat remains tool-free. **Full access** is available only when signed in, Edit is selected, and a real project is open. Before every such turn, Frame requires a separate confirmation listing the project's working directory and the consequences of unsandboxed execution. Save all open modified files before proceeding. This requests the official built-in `:danger-full-access` profile and never changes the default global profile or command-line environment allowlist. The returned profile, local environment and project directory must match before Frame starts a model turn; unsupported or rejected profiles do not silently fall back. Full access operates directly on live files and can run programs and access network or files outside the project with the current OS user's privileges (not administrator elevation). User data can be disclosed and changes, including deletion, have no staged review or guaranteed undo. Project configuration/hooks may execute; only use it with trusted projects. Cancel cannot undo completed actions. The app-server connection is stopped after the turn and the selector resets to directory-only; reconnect before sending another request. Login is preserved by the upstream app-server. This feature is verified by an offline protocol/UI fixture; tests never execute real unrestricted commands or access an account.

## Dedicated Codex Settings (Frame 1.0.5)

Open **Settings** in the Codex panel header, or invoke **Codex Settings** from the workbench actions. The Account tab controls connect/disconnect and official browser sign-in/sign-out. Runtime controls the checksum-pinned managed installation, explicit trusted executable, automatic discovery and supported Windows readiness checks. Chat controls the account-provided model, reasoning effort advertised by that exact model, and zoom; supported model/effort and zoom preferences are stored in extension settings. Automatic model/effort leaves the server default unchanged, and unsupported values are not sent. Permissions selects the next Edit's access mode; Full access is not granted by settings and still requires explicit per-turn consent. The settings dialog follows Frame's active light/dark theme. No arbitrary CLI configuration edits, credential display, elevated sandbox setup, or hidden provider controls are exposed.

## On-demand inline suggestions

Opt in under **Codex Settings > Chat > Enable on-demand Codex inline suggestions**. Place one caret in a writable editor without selecting text, then use **Codex: Request inline suggestion** from the workbench action or Ctrl+Alt+I when its shortcut is available. Review and explicitly confirm the exact bounded code around the caret (up to 6,000 preceding and 1,500 following UTF-16 units, file name and language). Obvious credential-file names are excluded. This always uses a fresh, verified tool-free Chat thread even if the separate Edit access selector shows Full access. No code is transmitted on ordinary typing and no tool is requested. The result is a short JSON insertion proposal, not an automatic document edit. Accept it with Ctrl+Alt+Enter or dismiss with Escape; stale requests, changed documents/caret, unsuitable viewport or unsupported host APIs fail safely. The independent language-server completion system is unchanged. Turning the setting off cancels pending suggestions.


## Explicit editor context (Frame 1.0.5)

Use **Attach… → Current editor file**, **Selected code**, or **Open editor files…** in the composer. Each editor chip is a read-only snapshot of the original editor revision (including unsaved text). **Saved project file…** explicitly chooses and reads one small UTF-8 disk file inside the project, separately from editor buffers. **Paste snippet…** accepts only explicitly typed/pasted text (also in no-project, tool-free Chat). Review with **View**, or remove it with **×**. No attachment is sent until
you confirm the subsequent sharing prompt. In Chat mode, attaching code does
not automatically select the entire active disk file; the existing project-file
scope remains a separate explicit selection. In Edit mode, attachments are
context only and never expand the staged writable file scope. Full access
still requires its separate per-turn high-risk confirmation.

File snapshots must be named project files; outside-project, hidden, excluded and
credential-like paths, path escapes, binary text and recognized secret patterns
are rejected. Attachments are limited to four snapshots, at most 30,000
characters each and 60,000 total. Secret detection is not exhaustive: verify
each snapshot before sharing. The input text is sent as contextual JSON data,
not as a permission grant. Attachments clear on accepted send, new chat or
project/profile change; a cancelled sharing prompt keeps the chips. Raw
attachment data is not added to local history or subsequent prompt replay,
although the assistant's saved reply may quote the text.

## Hunk navigation in proposed changes (Frame 1.0.5)

Restricted Edit review shows changed files with independent whole-file selection, original/proposed text and Previous/Next file or hunk navigation. Changed ranges are computed as bounded line diffs off the UI thread. Large unique-line changes are partitioned by unchanged anchors; excessive/repetitive ranges may be marked **coarse** rather than claiming a precise hunk. Every original and proposed file remains fully inspectable. Hunk navigation is not a partial-file editing operation: Apply selected accepts entire checked files only, and unsaved files are excluded from the review selection. The original staged transaction still checks dirty buffers, external/revision changes and exact selected project files before writing. Close leaves the proposal pending; only explicit Apply selected modifies approved live files. Full access is unchanged and does not imply staged review.

## Local conversations (Frame 1.0.5)

**New chat** starts an empty conversation without destroying previous chats.
Open **History** to reopen, rename or explicitly delete a local conversation.
On reopening a project/profile, the most recent saved conversation is restored.
The stored last-used Full access indication is descriptive only; reopening does
not restore an access grant.

History is local, stored as plain-text JSON in Frame's extension-data directory
and scoped to the current named extension profile and normalized project path
(no-project chat has its own scope). Renaming a profile or moving its project
changes that scope without deleting older data. The store retains up to 100
conversations per scope, each with at most 60 recent turns and 160,000 total
prompt/reply characters. It retains a bounded recent 24,000-character context
from successful turns for future requests; interrupted and failed turns are
displayed but not replayed. Renaming/deleting the chat does not change account
credentials or upstream service history. Existing corrupt/stale files are not
overwritten. No raw command logs, account tokens or permission grants are
stored. Prompts and assistant replies may contain sensitive text; review and
delete conversations as appropriate.

## Latest turn state and changed-file summary

The latest chat request shows a distinct Ready, Working, Completed, Failed, Cancelling or Cancelled state. The actual phase or sanitized server error details remain visible in the status text and tooltip. A completed staged Edit displays the original proposed files and exact added/deleted-line counts from the immutable staged-review before/after contents; approval or discard remains explicit. Only the first few rows are shown initially; expand the card for the remaining files. Very complex diffs that exceed the bounded computation budget are labeled unknown, not estimated. The summary does not imply that proposed edits were applied.

Full access summarizes only completed App Server file-change reports, not a filesystem scan or arbitrary shell-command effects. Exact raw additions/deletions and valid unified patch hunks are counted where supported. Binary, missing, malformed, oversized, repeated or moved-file reports are marked unknown when net counts cannot be determined. Totals then include known counts only. An incomplete turn can still have live side effects; there is no staged review or guaranteed undo. Previous conversation summaries are not reconstructed from model text.

If the transport is offline, pressing Send with a draft reconnects using the existing account and runtime, waits for sign-in state and the model catalog, then resumes the original send once. No browser sign-in, permission grant or changed draft is submitted automatically. If the account is signed out, the draft remains for a new explicit Send after sign-in. Changes to the draft, workspace, context attachments, mode or unavailable model/effort preference cancel the queued send. Full access still ends after each turn, resets to directory-only, and always requires fresh explicit authorization before a later unrestricted turn.

### Automatic inline suggestions (separate opt-in)

In Codex Settings > Chat, **Automatic suggestions while typing (sends code to Codex)** is enabled by default for fresh installations, but source sharing remains blocked until you explicitly accept the one-time first-use sharing warning. Declining or disabling persists the off preference. Existing manual-only and saved disabled profiles stay off; previously confirmed automatic profiles stay enabled. When you pause typing in a supported writable code file, Frame may send up to 1,200 characters before and 400 after the caret, the file basename and language, to your signed-in Codex account. It checks sensitive filenames/paths and credential-like code locally; this cannot detect every secret. Do not enable for confidential code you cannot share. Automatic requests have no tools or live file access and do not enter chat history. The existing signed-in profile may connect; this never initiates browser login. Requests are rate-limited and canceled when the editor context changes. Press **Tab** or **Ctrl+Alt+Enter** to accept a visible valid preview, or Escape to dismiss; normal language-server popup completion has priority. Disable automatic mode at any time, independent of the on-demand option.
