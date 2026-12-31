# GitHub Copilot for Frame Editor

Optional MIT-licensed extension; install and enable only if you want it. It uses the official Copilot Java SDK 2.0.0 and GitHub Copilot CLI, not a personal API key. Copilot's separate account eligibility, limits and terms apply; this extension does not promise free or unlimited Copilot service.

1. Open **GitHub Copilot: Open Chat** in Frame's command palette.
2. Select **Sign in**. Follow the official GitHub device sign-in instructions and use **Open GitHub** to open the device activation site.
3. Choose **Select files** only if you want to send selected project file content to GitHub. Chat can also be used without project context.
4. **Chat** is read-only. **Edit** returns proposed complete file changes, including new tests. Review before/after text for each proposed file; apply only if you explicitly approve. Nothing executes automatically. Save dirty files before requesting edits; changes conflict with unsaved or externally modified files are rejected.
5. **Stop** cancels the active provider process; **Sign out** uses the CLI account logout API.

**Chat experience:** New chat and History are local, account/project-scoped conversations. Completed answers are stored in the extension data directory and the most recent bounded conversation is sent with a follow-up. Delete conversations from History; local history is not an encrypted vault. Refresh models queries the official SDK catalog after sign-in; the reasoning effort menu contains only values the selected model actually reports. If supported models cannot be loaded, the provider default remains available. Markdown answers use Frame's theme-aware transcript; proposed file paths are shown as compact activity details. Edit still requires explicit review.

**Inline suggestions:** GitHub Copilot: Suggest inline requests a bounded insertion preview. Automatic suggestions are ready after sign-in but do not send code before one-time account-specific consent. The first consent dialog grants permission; a fresh typing pause or explicit command starts the actual request. Only recognized ordinary code files, filename/language, and at most 1,200 characters before and 400 after the caret are sent; common credential names and text patterns are blocked (not a guarantee against all secrets). Requests are throttled and canceled on changed editor state. Tab acceptance is handled by Frame's revision-safe preview, not by the provider. The **GitHub Copilot: Settings** command disables automatic requests and revokes consent. These suggestions use restricted SDK chat inference, consume the account's applicable allowance, and are not a native Copilot IDE completion API.

**Access policy:** This extension intentionally does not expose Codex-style full access, shell approval, or native agent tools. Chat is restricted, and Edit is a proposal followed by explicit Frame review; the SDK must not be permitted to execute local commands. GitHub's own account/policy/model availability still governs inference.

The SDK runs in EMPTY mode with an isolated working directory and credential environment, no authorized tools, no raw token handling, no automatic commands and no automatic live writes. File context is explicit and bounded. The official CLI handles authentication in its own credential storage. A compatible installed CLI is preferred; otherwise Frame can install a pinned, checksum-verified official portable CLI.

- [Official CLI setup](https://docs.github.com/en/copilot/how-tos/copilot-sdk/setup/local-cli)
- [Official SDK authentication](https://docs.github.com/en/copilot/how-tos/copilot-sdk/auth/authenticate)
- [Java SDK](https://github.com/microsoft/copilot-sdk)

Build/test from the extension aggregator after installing Frame Editor 1.0.5 locally:
`mvn -f extensions/pom.xml -pl copilot test package`
Opt-in protocol-only smoke test using an already installed compatible CLI and no logged-in identity or model request:
`mvn -f extensions/pom.xml -pl copilot -Dframe.test.copilot.cli=true test`
\nOfficial model and CLI capability references: [SDK compatibility](https://docs.github.com/en/copilot/how-tos/copilot-sdk/troubleshooting/compatibility), [Java SDK](https://github.com/microsoft/copilot-sdk/tree/main/java).\n