# Codex for Frame Editor

Optional Java extension, separate from the Frame Editor core. The extension does not include a model or sell access to AI. It requires an eligible ChatGPT account and usage is subject to that account's Codex plan/limits.

## Use
1. Install and enable the trusted extension from Frame’s Extensions view. Open **Codex: Open Codex** from the command palette.
2. Select **Install Codex** to install the official checksum-pinned OpenAI app-server package in Frame’s extension tools. Alternatively, select a compatible official executable with **Configure CLI**.
3. Connect and select **Sign in with ChatGPT**. The upstream app-server handles its native browser callback and credentials inside Frame's separate extension data directory. Frame does not obtain or log an API key, reuse other Codex installations' credential files, or open their conversations.
4. Pick **Chat (read-only)** or **Edit (review required)**, enter a prompt, then explicitly select the saved project files to share. Do not select secrets. The selected files must be supported, bounded UTF-8 text, and unsaved selected files must be saved first.
5. Chat uses an isolated **tool-free** thread with no local environments or filesystem tools. Only the explicitly selected saved source text (maximum 300,000 characters), recent conversation, and prompt are sent. Edit uses an upstream named permission profile with a single isolated staging root, minimal platform reads, no network and no escalation approval. The confirmed profile and root must match before sending. Unsupported restrictions fail closed.
6. **Windows Edit:** Select **Set up restricted Windows sandbox** after connecting. Frame first checks official readiness. If setup is required, it asks for confirmation before invoking the upstream elevated setup flow; Windows may request administrator/UAC approval and configure sandbox support accounts/resources. Decline if you do not want these changes. Reconnect when setup completes. Tool-free Chat does not require elevation. Restricted Edit remains blocked if setup fails or is declined.
7. Edit proposals display each changed or new file with its before/after content. Only accepting the review applies the exact proposed changes. A changed original or dirty editor buffer blocks application. Deletions are not supported. Tests may require tools/configuration available within the restrictive sandbox; the extension does not bypass it.

The official protocol is documented at [Codex app-server](https://developers.openai.com/codex/app-server). The browser account flow uses app-server's managed `account/login/start` (ChatGPT), `account/read`, and `account/logout`. The app-server bundle comes from the official [OpenAI Codex release](https://github.com/openai/codex/releases/tag/rust-v0.180.0), with per-platform SHA-256 digests pinned in source.

Verification: protocol fixture and fail-closed permission checks; real upstream Windows empty-account tool-free thread negotiation and readiness (no elevation); Debian WSL empty-account restricted read and edit profile negotiation. The optional FRAME_TEST_CODEX_NATIVE=true test verifies downloaded official runtime on the current platform without signing in or starting a model turn. Real browser sign-in, plan entitlement, OS sandbox behavior and model turns require a user-authorized end-to-end session; no such account operation is part of automated tests.

## License

The source and documentation in this extension module are provided under the
[MIT License](LICENSE.txt). The Frame Editor core remains subject to its own
separate license; the upstream Codex app-server and third-party dependencies
remain subject to their own licenses. Installing or modifying this extension
does not change those separate licensing terms.
