#!/usr/bin/env python3
"""Read-only local runtime inventory and optional bounded real LSP initialize probes.
No packages are installed. No project outside a fresh synthetic temp directory is opened.
Existing managed toolchain wrapper scripts are inventoried but not executed, because they
may intentionally point at the user's shared SDK/cache. JSON output excludes absolute paths.
"""
from __future__ import annotations

import argparse
import concurrent.futures
import json
import os
from pathlib import Path
import platform
import queue
import re
import shutil
import signal
import subprocess
import tempfile
import threading
import time

ROOT = Path(__file__).resolve().parent.parent
WINDOWS = os.name == "nt"
PACK_SOURCE = ROOT / "src/main/java/ch/framedev/config/LanguagePacks.java"
AUDIT_SOURCE = ROOT / "src/main/java/ch/framedev/ui/LanguageSupportAudit.java"
CAPABILITIES = {
    "completionProvider": "completion", "definitionProvider": "definition",
    "declarationProvider": "declaration", "typeDefinitionProvider": "type definition",
    "implementationProvider": "implementation", "referencesProvider": "references",
    "renameProvider": "rename", "codeActionProvider": "code action",
    "documentSymbolProvider": "document symbols", "workspaceSymbolProvider": "workspace symbols",
    "documentFormattingProvider": "formatting", "diagnosticProvider": "pull diagnostics",
    "hoverProvider": "hover", "signatureHelpProvider": "signature help",
}
SAMPLES = {
    "java": ("Audit.java", "class Audit { int x = 1; }\n"),
    "yaml": ("audit.yml", "value: 1\n"),
    "json": ("audit.json", '{"value":1}\n'),
    "xml": ("audit.xml", "<root/>\n"),
    "properties": ("audit.properties", "value=1\n"),
    "python": ("audit.py", "value = 'example'\n"),
    "javascript": ("audit.js", "const value = 'example';\n"),
    "typescript": ("audit.ts", "const value: string = 'example';\n"),
    "html": ("audit.html", "<html><body>example</body></html>\n"),
    "css": ("audit.css", "body { color: red; }\n"),
    "php": ("audit.php", "<?php echo 'example';\n"),
    "toml": ("audit.toml", "value = 1\n"),
    "shellscript": ("audit.sh", "echo example\n"),
    "rust": ("main.rs", "fn main() {}\n"),
    "go": ("main.go", "package main\nfunc main() {}\n"),
    "c": ("audit.c", "int main(void) { return 0; }\n"),
    "cpp": ("audit.cpp", "int main() { return 0; }\n"),
    "csharp": ("Audit.cs", "public class Audit { public int Value => 1; }\n"),
    "dart": ("main.dart", "void main() { print('example'); }\n"),
    "kotlin": ("Audit.kt", "fun main() { println(1) }\n"),
    "lua": ("audit.lua", "local value = 1\n"),
    "markdown": ("audit.md", "# Audit example\n"),
    "ruby": ("audit.rb", "value = 1\n"),
    "swift": ("main.swift", "let value = 1\n"),
    "zig": ("audit.zig", "pub fn main() void {}\n"),
}


def source_inventory():
    packs = {}
    for match in re.finditer(r'new Pack\("([^"]+)","[^"]+",(?:true|false),List\.of\(([^)]*)\)\)', PACK_SOURCE.read_text(encoding="utf-8")):
        lang, args = match.groups()
        packs[lang] = re.findall(r'"([^"]+)"', args) or ["frame-properties-lsp"]
    tools = {}
    for line in AUDIT_SOURCE.read_text(encoding="utf-8").splitlines():
        if 'Map.entry("' not in line:
            continue
        fields = re.findall(r'"([^"]*)"', line)
        if len(fields) >= 4:
            tools[fields[0]] = fields[4:]
    if set(packs) != set(SAMPLES) or set(packs) != set(tools):
        raise RuntimeError("Language pack/audit/sample inventory mismatch")
    return packs, tools


def ordinary_under(path: Path, root: Path) -> Path | None:
    try:
        if path.is_file() and path.resolve().is_relative_to(root.resolve()):
            return path
    except OSError:
        pass
    return None


def completed_stage(root: Path) -> Path | None:
    try:
        name = (root / "active").read_text(encoding="utf-8").strip()
        if re.fullmatch(r"server-[a-zA-Z0-9-]+", name):
            stage = root / name
            if stage.is_dir() and not stage.is_symlink():
                return stage
    except OSError:
        pass
    return None


def locate_swift():
    if WINDOWS:
        roots = []
        for key in ("LOCALAPPDATA", "ProgramFiles", "ProgramW6432", "SystemDrive"):
            value = os.environ.get(key)
            if value:
                roots.append(Path(value) / "Programs" / "Swift" if key == "LOCALAPPDATA"
                             else Path(value + "\\") / "Library" / "Developer" if key == "SystemDrive"
                             else Path(value) / "Swift")
        for root in roots:
            for candidate in sorted((root / "Toolchains").glob("*/usr/bin/sourcekit-lsp.exe"), reverse=True):
                if candidate.is_file() and candidate.with_name("swift.exe").is_file():
                    return candidate
    elif platform.system() == "Darwin":
        # Query selection only; never invoke a developer-tool shim which could prompt for install.
        try:
            result = subprocess.run(["/usr/bin/xcode-select", "-p"], capture_output=True, text=True, timeout=3)
            if result.returncode == 0:
                developer = Path(result.stdout.strip())
                for candidate in (developer / "Toolchains/XcodeDefault.xctoolchain/usr/bin/sourcekit-lsp",
                                  developer / "usr/bin/sourcekit-lsp"):
                    if candidate.is_file():
                        return candidate
        except (OSError, subprocess.TimeoutExpired):
            pass
    return None


def locate(lang, command, tools_root, npm_prefix=None):
    if lang == "properties":
        return "bundled-host-server", None
    if lang == "java":
        # The editor owns JDT launch/cache/build-model selection; don't emulate it here.
        return "host-managed-jdtls (separate Frame test)", None
    program = command[0]
    if npm_prefix:
        for suffix in (".cmd", ".exe", ".bat", "") if WINDOWS else ("",):
            exe = ordinary_under(npm_prefix / "node_modules/.bin" / (program + suffix), npm_prefix)
            if exe:
                return "isolated-pinned-npm", [str(exe), *command[1:]]
    if lang == "swift":
        swift = locate_swift()
        if swift:
            return "installed-sdk", [str(swift), *command[1:]]
    external = shutil.which(program)
    if external:
        if lang == "rust":
            exe = Path(external)
            rustup = exe.with_name("rustup.exe" if WINDOWS else "rustup")
            try:
                if rustup.is_file() and os.path.samefile(exe, rustup):
                    rustup_home = Path(os.environ.get("RUSTUP_HOME", str(Path.home() / ".rustup")))
                    import tomllib
                    settings = rustup_home / "settings.toml"
                    default = tomllib.loads(settings.read_text(encoding="utf-8")).get("default_toolchain") if settings.is_file() else None
                    selected = os.environ.get("RUSTUP_TOOLCHAIN") or default
                    if not selected or not re.fullmatch(r"[a-zA-Z0-9][a-zA-Z0-9_.-]{0,159}", selected):
                        return "rustup-proxy-component-not-resolved", None
                    toolchains = rustup_home / "toolchains"
                    if (toolchains / selected).is_dir():
                        candidates = [toolchains / selected]
                    elif default and default.startswith(selected + "-") and (toolchains / default).is_dir():
                        candidates = [toolchains / default]
                    else:
                        candidates = list(toolchains.glob(selected + "-*"))
                    if len(candidates) == 1:
                        component = candidates[0] / "bin" / exe.name
                        if component.is_file():
                            return "installed-rustup-component", [str(component), *command[1:]]
                    # A known missing proxy must not be executed or suppress the
                    # fallback inventory of a complete managed native server.
                    external = None
            except (OSError, ValueError):
                external = None
        if external:
            return "PATH", [external, *command[1:]]
    if tools_root:
        base = tools_root / "managed-lsp" / lang
        try:
            lines = (base / "native-active").read_text(encoding="utf-8").splitlines()
            if len(lines) == 2 and lines[0] == program:
                exe = ordinary_under(base / lines[1], base)
                if exe:
                    return "managed-native", [str(exe), *command[1:]]
        except OSError:
            pass
        stage = completed_stage(base)
        if stage:
            for suffix in (".cmd", ".exe", ".bat", "") if WINDOWS else ("",):
                exe = ordinary_under(stage / "node_modules/.bin" / (program + suffix), stage)
                if exe:
                    return "managed-npm", [str(exe), *command[1:]]
        stage = completed_stage(tools_root / "toolchain-lsp" / lang)
        if stage:
            exe = stage / (program + (".cmd" if WINDOWS else ""))
            if ordinary_under(exe, stage):
                return "managed-toolchain-wrapper (inventory only)", None
        if lang == "xml":
            for jar in base.glob("package-*/lemminx-*.jar"):
                java = shutil.which("java")
                if java and ordinary_under(jar, base):
                    return "managed-java-jar", [java, "-Djavax.xml.accessExternalDTD=", "-jar", str(jar)]
    return ("rustup-proxy-component-not-resolved" if lang == "rust" and shutil.which(program) else "not-resolved"), None


def read_messages(stream, messages):
    try:
        while True:
            headers = {}
            while True:
                line = stream.readline(8193)
                if not line:
                    messages.put(None)
                    return
                if len(line) > 8192 or b":" not in line and line not in (b"\r\n", b"\n"):
                    messages.put(None)
                    return
                if line in (b"\r\n", b"\n"):
                    break
                key, value = line.split(b":", 1)
                headers[key.strip().lower()] = value.strip()
                if len(headers) > 16:
                    messages.put(None)
                    return
            length = int(headers.get(b"content-length", b"0"))
            if not 0 < length <= 2 * 1024 * 1024:
                messages.put(None)
                return
            payload = stream.read(length)
            if len(payload) != length:
                messages.put(None)
                return
            messages.put(json.loads(payload))
    except (OSError, ValueError, UnicodeError):
        messages.put(None)


def send(process, message):
    body = json.dumps({"jsonrpc": "2.0", **message}, separators=(",", ":")).encode("utf-8")
    process.stdin.write(f"Content-Length: {len(body)}\r\n\r\n".encode("ascii") + body)
    process.stdin.flush()


def wait_response(process, messages, request_id, timeout):
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        try:
            message = messages.get(timeout=max(.05, deadline - time.monotonic()))
        except queue.Empty:
            return "timeout", None
        if message is None:
            return "disconnected", None
        if message.get("id") == request_id and "method" not in message:
            if "error" in message:
                return "initialize-error", None
            return "initialized", message.get("result")
        if "method" in message and "id" in message:
            # No provider UI, command execution or user-project configuration supplied.
            result = [None] * len(message.get("params", {}).get("items", [])) if message["method"] == "workspace/configuration" else None
            send(process, {"id": message["id"], "result": result})
    return "timeout", None


def isolated_environment(home, command):
    env = dict(os.environ)
    for key in ("CLIENT_PORT", "CLIENT_HOST", "RUBYOPT", "NODE_OPTIONS", "PYTHONPATH", "GEM_HOME", "GEM_PATH"):
        env.pop(key, None)
    env.update(HOME=str(home), USERPROFILE=str(home), XDG_CACHE_HOME=str(home / "cache"),
               XDG_CONFIG_HOME=str(home / "config"), XDG_DATA_HOME=str(home / "data"),
               DOTNET_CLI_HOME=str(home), DOTNET_SKIP_FIRST_TIME_EXPERIENCE="1",
               DOTNET_CLI_TELEMETRY_OPTOUT="1", GOCACHE=str(home / "go-cache"),
               GOMODCACHE=str(home / "go-mod"), GOPROXY="off", GOSUMDB="off",
               GOTOOLCHAIN="local", CARGO_NET_OFFLINE="true", PUB_CACHE=str(home / "pub-cache"),
               npm_config_offline="true", npm_config_cache=str(home / "npm-cache"))
    if WINDOWS:
        env.update(APPDATA=str(home / "appdata"), LOCALAPPDATA=str(home / "localappdata"))
    env["PATH"] = str(Path(command[0]).parent) + os.pathsep + env.get("PATH", "")
    return env


def fixture(root, lang):
    name, text = SAMPLES[lang]
    file = root / name
    file.write_text(text, encoding="utf-8")
    if lang == "go":
        (root / "go.mod").write_text("module audit.example\n\ngo 1.20\n", encoding="utf-8")
    elif lang == "dart":
        (root / "pubspec.yaml").write_text("name: audit_fixture\nenvironment:\n  sdk: '>=3.0.0 <4.0.0'\n", encoding="utf-8")
    elif lang == "rust":
        (root / "Cargo.toml").write_text('[package]\nname="audit_fixture"\nversion="0.1.0"\nedition="2021"\n', encoding="utf-8")
        (root / "src").mkdir()
        file = root / "src/main.rs"
        file.write_text(text, encoding="utf-8")
    return file


def close_streams(*streams):
    # A peer that exits during initialize may close stdin before our buffer flush.
    # The failure/disconnected receipt must not be replaced by a cleanup exception.
    for stream in streams:
        if stream:
            try:
                stream.close()
            except OSError:
                pass

def probe(lang, command, source, timeout):
    with tempfile.TemporaryDirectory(prefix="frame-lsp-audit-") as directory:
        root = Path(directory)
        home = root / "home"
        home.mkdir()
        workspace = root / "workspace"
        workspace.mkdir()
        file = fixture(workspace, lang)
        env = isolated_environment(home, command)
        launch = list(command)
        # LemMinX must not use the user's cache during this independent handshake.
        if source == "managed-java-jar":
            launch.insert(1, "-Duser.home=" + str(home))
        process = None
        try:
            process = subprocess.Popen(launch, cwd=workspace, env=env,
                                       stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL,
                                       start_new_session=not WINDOWS,
                                       creationflags=subprocess.CREATE_NEW_PROCESS_GROUP if WINDOWS else 0)
            messages = queue.Queue(maxsize=128)
            threading.Thread(target=read_messages, args=(process.stdout, messages), daemon=True).start()
            send(process, {"id": 1, "method": "initialize", "params": {
                "processId": os.getpid(), "rootUri": workspace.as_uri(),
                "workspaceFolders": [{"uri": workspace.as_uri(), "name": "audit"}],
                "capabilities": {"workspace": {"configuration": True, "workspaceFolders": True},
                                 "textDocument": {"publishDiagnostics": {}, "completion": {"completionItem": {"snippetSupport": True, "documentationFormat": ["markdown", "plaintext"], "resolveSupport": {"properties": ["documentation", "detail", "additionalTextEdits"]}}}, "documentSymbol": {}, "formatting": {}, "rename": {"prepareSupport": True}, "hover": {"contentFormat": ["plaintext", "markdown"]}, "signatureHelp": {"signatureInformation": {"documentationFormat": ["plaintext"]}}, "codeAction": {"codeActionLiteralSupport": {"codeActionKind": {"valueSet": ["quickfix", "source.organizeImports", "refactor"]}}}}},
                "trace": "off",
            }})
            outcome, result = wait_response(process, messages, 1, timeout)
            if outcome != "initialized" or not isinstance(result, dict) or not isinstance(result.get("capabilities"), dict):
                return {"protocol": outcome if outcome != "initialized" else "invalid-initialize-result", "advertised": []}
            caps = result["capabilities"]
            advertised = sorted(label for key, label in CAPABILITIES.items()
                                if caps.get(key) is True or isinstance(caps.get(key), dict))
            try:
                send(process, {"method": "initialized", "params": {}})
                send(process, {"method": "textDocument/didOpen", "params": {"textDocument": {
                    "uri": file.as_uri(), "languageId": lang, "version": 1, "text": file.read_text(encoding="utf-8")}}})
                send(process, {"id": 2, "method": "shutdown"})
                wait_response(process, messages, 2, min(3, timeout))
                send(process, {"method": "exit"})
            except (OSError, ValueError):
                pass  # The initialize receipt remains valid; cleanup owns the child.
            return {"protocol": "initialized", "advertised": advertised}
        except (OSError, ValueError, subprocess.SubprocessError):
            return {"protocol": "launch-or-transport-failed", "advertised": []}
        finally:
            if process is not None:
                try:
                    process.wait(timeout=2)
                except subprocess.TimeoutExpired:
                    if WINDOWS:
                        subprocess.run(["taskkill", "/PID", str(process.pid), "/T", "/F"], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, check=False, timeout=5)
                    else:
                        try:
                            os.killpg(process.pid, signal.SIGKILL)
                        except ProcessLookupError:
                            pass
                    process.wait(timeout=5)
                close_streams(process.stdin, process.stdout)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--tools-root", type=Path, help="Optional existing Frame tools directory, read-only inventory")
    parser.add_argument("--probe", action="store_true", help="Start only found direct/PATH/npm/native server executables, in synthetic temporary projects")
    parser.add_argument("--npm-prefix", type=Path, help="An explicitly prepared isolated pinned npm fixture; never installs anything here")
    parser.add_argument("--timeout", type=float, default=15, help="Per-server initialize timeout (seconds)")
    parser.add_argument("--output", type=Path, help="Optional JSON receipt file")
    args = parser.parse_args()
    if not 1 <= args.timeout <= 60:
        parser.error("timeout must be 1–60 seconds")
    packs, tools = source_inventory()

    def one(item):
        lang, command = item
        source, resolved = locate(lang, command, args.tools_root, args.npm_prefix)
        row = {"language": lang, "server": command[0], "source": source,
               "runtime_lookup": {tool: bool(shutil.which(tool)) for tool in tools[lang]}}
        if args.probe and resolved:
            row.update(probe(lang, resolved, source, args.timeout))
        else:
            row.update({"protocol": "not-probed", "advertised": []})
        return row

    # Concurrency is deliberately small; no installation or real project is touched.
    with concurrent.futures.ThreadPoolExecutor(max_workers=3) as pool:
        rows = list(pool.map(one, packs.items()))
    result = {"os": platform.system(), "architecture": platform.machine(), "scope": "lookup and initialize only, no full project/feature parity", "languages": rows}
    output = json.dumps(result, indent=2, ensure_ascii=False)
    if args.output:
        args.output.write_text(output + "\n", encoding="utf-8")
    print(output)


if __name__ == "__main__":
    main()
