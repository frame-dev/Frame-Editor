# Focused extension development harness (1.0.7)

Use a native desktop session, Python 3.11+, Maven and the editor's supported JDK 25 or later. From the Frame Editor source checkout:

```sh
python scripts/extension_harness.py
```

This runs only four focused suites, not the release validation matrix. It constructs a temporary synthetic workspace with Java and text files, initializes isolated editor settings, creates real compiled extension JARs, and runs real native Swing editor lifecycles. It checks activation, commands, real workspace events and listener removal, repeated unload/reload, failed activation cleanup, uninstall, preservation of dirty buffers, static package validation, earlier API-1 compatibility against the frozen 329 binary signatures and actual extensions compiled against the earlier minimal API. It uses an internally compiled and fingerprinted fixture by default; it does not open the normal profile or install to the normal extensions directory. Successful results require fresh XML receipts for every selected suite, with no missing, failed, or skipped cases. Start from a native GUI session (not headless); missing display is treated as failure by the harness.

To exercise a separately reviewed, locally built JAR, obtain its SHA-256 (e.g. `sha256sum` on Linux, `shasum -a 256` on macOS, or `Get-FileHash -Algorithm SHA256` on PowerShell). Then run:

```sh
python scripts/extension_harness.py --trusted-jar path/to/extension.jar --sha256 <reviewed-64-digit-sha256>
```

The fingerprint must match before Maven is invoked and again after staged static validation. The harness runs the actual reviewed artifact through two activation/disable cycles and checks that commands are cleaned up and the file can be uninstalled. Arbitrary extension commands are not automatically invoked. The default fixture and prior API compatibility cases still run. Flags `--maven /path/to/mvn` and `--offline` are available. Existing artifact-related environment variables are cleared unless an exact artifact is explicitly supplied.

**Security boundary:** an approved JAR executes with ordinary user account permissions; the test-owned settings/workspace are not an OS sandbox. Never pass untrusted extension code. The local static JAR validator is available separately and does not execute or trust any code. Normal editor trust/activation remains unchanged. A custom extension requiring external tools or a specific project type may need its own targeted fixture rather than this generic synthetic project; the harness will report failures instead of declaring unsupported behavior passed.

Pure runner safeguards can be checked without launching Maven or extension code:

```sh
python -m unittest discover -s scripts -p test_extension_harness.py
```

## Native verification

Exact code checkpoint 33ce19cf2e138f9b462884c103893d6c914beebf: actual CLI default suite Windows 15/15, macOS 15/15, Arch Hyprland 15/15, no failures/errors/skips. Pure Python runner safeguards 3/3 on each. Additional Windows run explicitly supplied the maintained workbench JAR (SHA-256 34277d06c0c1e012cf622dd2f1fc721a2cbfe6d094a92fae2324ea3dbf46e6ca), 15/15; actual staged fingerprinted artifact activated and disabled twice and uninstalled, command ownership checked. Cases include 329 frozen API binary signatures, old minimal API provider, current real example JARs, actual project switches and event delivery/unregistration, dirty document protection, deliberate partial activation failure cleanup and static package validation. No full CI, normal profile or publication.

