# GitHub Copilot for Frame Editor

Optional MIT-licensed extension; install and enable only if you want it. It uses the official Copilot Java SDK 2.0.0 and GitHub Copilot CLI, not a personal API key. Copilot's separate account eligibility, limits and terms apply; this extension does not promise free or unlimited Copilot service.

1. Open **GitHub Copilot: Open Chat** in Frame's command palette.
2. Select **Sign in**. Follow the official GitHub device sign-in instructions and use **Open GitHub** to open the device activation site.
3. Choose **Select files** only if you want to send selected project file content to GitHub. Chat can also be used without project context.
4. **Chat** is read-only. **Edit** returns proposed complete file changes, including new tests. Review before/after text for each proposed file; apply only if you explicitly approve. Nothing executes automatically. Save dirty files before requesting edits; changes conflict with unsaved or externally modified files are rejected.
5. **Stop** cancels the active provider process; **Sign out** uses the CLI account logout API.

The SDK runs in EMPTY mode with an isolated working directory and credential environment, no authorized tools, no raw token handling, no automatic commands and no automatic live writes. File context is explicit and bounded. The official CLI handles authentication in its own credential storage. A compatible installed CLI is preferred; otherwise Frame can install a pinned, checksum-verified official portable CLI.

- [Official CLI setup](https://docs.github.com/en/copilot/how-tos/copilot-sdk/setup/local-cli)
- [Official SDK authentication](https://docs.github.com/en/copilot/how-tos/copilot-sdk/auth/authenticate)
- [Java SDK](https://github.com/microsoft/copilot-sdk)

Build/test from the extension aggregator after installing Frame Editor 1.0.2 locally:
`mvn -f extensions/pom.xml -pl copilot test package`
Opt-in protocol-only smoke test using an already installed compatible CLI and no logged-in identity or model request:
`mvn -f extensions/pom.xml -pl copilot -Dframe.test.copilot.cli=true test`
