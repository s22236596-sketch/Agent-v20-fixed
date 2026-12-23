#!/usr/bin/env python3
"""Agent v19 Termux MCP server.

One localhost-only server, Python stdlib only, static bearer authentication,
modern stateless MCP (2026-07-28) plus a 2025 initialize/session compatibility path.
"""
from __future__ import annotations

import hashlib
import hmac
import json
import os
import platform
import re
import secrets
import shutil
import signal
import shlex
import socket
import subprocess
import sys
import threading
import time
import zipfile
import xml.etree.ElementTree as ET
from datetime import datetime, timezone
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from typing import Any

VERSION = "19.0.0"
PROTOCOL_CURRENT = "2026-07-28"
PROTOCOL_LEGACY = {"2025-11-25", "2025-06-18", "2025-03-26"}
BASE = Path.home() / ".claude-termux-agent"
RUN = BASE / "run"
LOGS = BASE / "logs"
JOBS = BASE / "jobs"
SETTINGS = BASE / "settings.json"
SECRETS = BASE / "secrets.json"
HOST = "127.0.0.1"
PORT = int(os.environ.get("AGENT_MCP_PORT", "8765"))
BLENDER_HOST = "127.0.0.1"
BLENDER_PORT = 8766
MAX_BODY = 8 * 1024 * 1024
MAX_TOOL_OUTPUT = 50_000
CLIENT_INFO = {"name": "agent-v19", "version": VERSION}
SERVER_INFO = {"name": "agent-termux-mcp", "title": "Agent v19 Termux MCP", "version": VERSION}

for _folder in (BASE, RUN, LOGS, JOBS):
    _folder.mkdir(parents=True, exist_ok=True)
try:
    os.chmod(BASE, 0o700)
    for _folder in (RUN, LOGS, JOBS):
        os.chmod(_folder, 0o700)
except OSError:
    pass


def load_json(path: Path, default: Any) -> Any:
    try:
        return json.loads(path.read_text(encoding="utf-8"))
    except Exception:
        return default


def atomic_json(path: Path, value: Any, mode: int = 0o600) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    temp = path.with_name(path.name + ".tmp-" + secrets.token_hex(4))
    temp.write_text(json.dumps(value, ensure_ascii=False, indent=2), encoding="utf-8")
    os.chmod(temp, mode)
    os.replace(temp, path)
    try:
        os.chmod(path, mode)
    except OSError:
        pass


def load_settings() -> dict:
    value = load_json(SETTINGS, {})
    # Only the JSON boolean true may enable shell access. A string such as
    # "false" must never become truthy and silently enable Full Control.
    return {"full_access": isinstance(value, dict) and value.get("full_access") is True}


def get_secrets() -> dict:
    return load_json(SECRETS, {})


def get_token() -> str:
    return str(get_secrets().get("bearer_token", ""))


def get_blender_token() -> str:
    value = str(get_secrets().get("blender_token", ""))
    return value


def json_text(value: Any) -> str:
    return json.dumps(value, ensure_ascii=False, indent=2, default=str)


def redact_sensitive_output(value: str) -> str:
    """Prevent local MCP/Blender bearer credentials appearing in model-visible logs."""
    output = str(value)
    try:
        secrets_data = get_secrets()
    except Exception:
        secrets_data = {}
    for key in ("bearer_token", "blender_token"):
        secret = secrets_data.get(key, "") if isinstance(secrets_data, dict) else ""
        if isinstance(secret, str) and len(secret) >= 12:
            output = output.replace(secret, "[REDACTED_SECRET]")
    # Also mask common credential forms if a command or config file echoed them.
    output = re.sub(r"(?i)(authorization\s*[:=]\s*bearer\s+)[A-Za-z0-9._~+/-]{12,}",
                    r"\1[REDACTED_SECRET]", output)
    output = re.sub(r"(?i)(https?://)[^/@\s]+@", r"\1[REDACTED_CREDENTIALS]@", output)
    output = re.sub(r"(?i)([?&](?:access_token|refresh_token|token|api[_-]?key|apikey|password|secret)=)[^&#\s]+",
                    r"\1[REDACTED_SECRET]", output)
    output = re.sub(r"(?i)(authorization\s*[:=]\s*basic\s+)[A-Za-z0-9+/=]+",
                    r"\1[REDACTED_SECRET]", output)
    # JSON/YAML-style quoted keys are common in app config files and are not
    # covered by the line-oriented dotenv assignment pattern below.
    output = re.sub(
        r"(?i)([\"']?[A-Z0-9_.-]*(?:TOKEN|SECRET|PASSWORD|API[_-]?KEY|ACCESS[_-]?KEY|PRIVATE[_-]?KEY)[A-Z0-9_.-]*[\"']?\s*[:=]\s*)(?:\"[^\"\r\n]*\"|'[^'\r\n]*'|[^,\r\n}\s]+)",
        r'\1"[REDACTED_SECRET]"', output)
    output = re.sub(
        r"(?im)(^\s*[\"']?[A-Z0-9_.-]*(?:TOKEN|SECRET|PASSWORD|API[_-]?KEY|ACCESS[_-]?KEY|PRIVATE[_-]?KEY)[A-Z0-9_.-]*[\"']?\s*[:=]\s*)([^\r\n]+)",
        r"\1[REDACTED_SECRET]", output)
    return output


def tool_result(value: Any, is_error: bool = False) -> dict:
    text = value if isinstance(value, str) else json_text(value)
    result = {"content": [{"type": "text", "text": text}], "isError": bool(is_error)}
    if not isinstance(value, str):
        result["structuredContent"] = value
    return result


def safe_cwd(value: str | None) -> str:
    if not value:
        return str(Path.home())
    p = Path(value).expanduser().resolve()
    if not p.exists() or not p.is_dir():
        raise ValueError(f"Working directory does not exist or is not a directory: {p}")
    return str(p)


def shell_binary() -> str:
    candidates = [os.environ.get("SHELL", ""), "/data/data/com.termux/files/usr/bin/bash",
                  "/data/data/com.termux/files/usr/bin/sh", "/bin/bash", "/bin/sh"]
    for item in candidates:
        if item and Path(item).exists():
            return item
    return "/bin/sh"


def run_shell(command: str, cwd: str | None = None, timeout: int = 90) -> dict:
    if not isinstance(command, str) or not command.strip():
        raise ValueError("command must be a non-empty string")
    timeout = max(1, min(int(timeout), 120))
    proc = subprocess.Popen(
        [shell_binary(), "-lc", command], cwd=safe_cwd(cwd), stdin=subprocess.DEVNULL,
        stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, errors="replace",
        start_new_session=True, env=os.environ.copy())
    try:
        output, _ = proc.communicate(timeout=timeout)
        return {"exit_code": proc.returncode, "timed_out": False,
                "output": redact_sensitive_output(output[-MAX_TOOL_OUTPUT:])}
    except subprocess.TimeoutExpired:
        try:
            os.killpg(proc.pid, signal.SIGTERM)
            time.sleep(0.7)
            if proc.poll() is None:
                os.killpg(proc.pid, signal.SIGKILL)
        except Exception:
            pass
        output, _ = proc.communicate()
        return {"exit_code": proc.returncode, "timed_out": True,
                "output": redact_sensitive_output(output[-MAX_TOOL_OUTPUT:])}


def _supervise_job(job_id: str, proc: subprocess.Popen, log_handle) -> None:
    try:
        code = proc.wait()
        (JOBS / f"{job_id}.exit").write_text(str(code), encoding="ascii")
        meta_path = JOBS / f"{job_id}.json"
        meta = load_json(meta_path, {})
        if meta:
            meta["finished_at"] = datetime.now(timezone.utc).isoformat()
            meta["exit_code"] = code
            meta["status"] = "finished"
            atomic_json(meta_path, meta)
    except Exception as exc:
        try:
            (JOBS / f"{job_id}.supervisor-error").write_text(str(exc), encoding="utf-8")
        except Exception:
            pass
    finally:
        try:
            log_handle.close()
        except Exception:
            pass


def start_job(command: str, cwd: str | None = None) -> dict:
    if not isinstance(command, str) or not command.strip():
        raise ValueError("command must be a non-empty string")
    job_id = secrets.token_hex(5)
    log_path = JOBS / f"{job_id}.log"
    meta_path = JOBS / f"{job_id}.json"
    resolved_cwd = safe_cwd(cwd)
    log_handle = open(log_path, "ab", buffering=0)
    # The shell wrapper writes the exit code itself, so the result survives an
    # MCP-server restart and does not depend only on an in-memory supervisor.
    exit_path = JOBS / f"{job_id}.exit"
    wrapped_command = (
        # Keep the wrapper itself out of errexit mode so even a command that
        # enables `set -e` in its subshell still records its final exit code.
        "set +e\n(\n" + command + "\n)\n"
        "__agent_v19_rc=$?\n"
        "printf '%s' \"$__agent_v19_rc\" > " + shlex.quote(str(exit_path)) + "\n"
        "exit \"$__agent_v19_rc\"\n"
    )
    try:
        proc = subprocess.Popen(
            [shell_binary(), "-lc", wrapped_command], cwd=resolved_cwd, stdin=subprocess.DEVNULL,
            stdout=log_handle, stderr=subprocess.STDOUT, start_new_session=True,
            env=os.environ.copy())
    except Exception:
        log_handle.close()
        raise
    meta = {"id": job_id, "pid": proc.pid, "start_ticks": process_start_ticks(proc.pid),
            "command": command, "cwd": resolved_cwd,
            "started_at": datetime.now(timezone.utc).isoformat(), "log": str(log_path), "status": "running"}
    atomic_json(meta_path, meta)
    threading.Thread(target=_supervise_job, args=(job_id, proc, log_handle), daemon=True,
                     name=f"job-supervisor-{job_id}").start()
    return {"job_id": job_id, "pid": proc.pid, "status": "running",
            "message": "Background job started. Poll job_status and job_logs until it finishes."}


def read_job(job_id: str) -> dict:
    if not re.fullmatch(r"[a-f0-9]{10}", str(job_id)):
        raise ValueError("Invalid job id")
    meta = load_json(JOBS / f"{job_id}.json", None)
    if not isinstance(meta, dict):
        raise ValueError("Job not found")
    return meta


def pid_alive(pid: int) -> bool:
    try:
        os.kill(int(pid), 0)
        return True
    except ProcessLookupError:
        return False
    except PermissionError:
        return True


def process_start_ticks(pid: int) -> str | None:
    """Linux /proc start-time field, used to detect PID reuse safely."""
    try:
        raw = Path(f"/proc/{int(pid)}/stat").read_text(encoding="ascii")
        close = raw.rfind(")")
        fields_after_comm = raw[close + 2:].split()
        return fields_after_comm[19] if len(fields_after_comm) > 19 else None
    except Exception:
        return None


def job_process_alive(meta: dict) -> bool:
    pid = int(meta.get("pid", -1))
    if not pid_alive(pid):
        return False
    expected = meta.get("start_ticks")
    actual = process_start_ticks(pid)
    # If /proc is unavailable, retain basic liveness but never infer completion.
    return actual == str(expected) if expected is not None and actual is not None else True


def job_status(job_id: str) -> dict:
    meta = read_job(job_id)
    exit_file = JOBS / f"{job_id}.exit"
    exit_code = None
    if exit_file.exists():
        try:
            exit_code = int(exit_file.read_text(encoding="ascii").strip())
        except Exception:
            pass
    alive = job_process_alive(meta)
    log_path = Path(meta.get("log", ""))
    # Persisted exit status is authoritative; a quickly recycled PID must not look active.
    status = "finished" if exit_code is not None else ("running" if alive else "stopped_or_process_lost")
    return {"job_id": job_id, "status": status, "exit_code": exit_code,
            "started_at": meta.get("started_at"), "finished_at": meta.get("finished_at"),
            "log_size": log_path.stat().st_size if log_path.exists() else 0,
            "supervisor_error": (JOBS / f"{job_id}.supervisor-error").read_text(encoding="utf-8")
            if (JOBS / f"{job_id}.supervisor-error").exists() else None}


def job_logs(job_id: str, max_chars: int = 12000) -> dict:
    meta = read_job(job_id)
    path = Path(meta.get("log", ""))
    if not path.exists():
        return {"job_id": job_id, "output": "No log file found."}
    max_chars = max(500, min(int(max_chars), 30000))
    with open(path, "rb") as handle:
        handle.seek(max(0, path.stat().st_size - max_chars * 4))
        raw = handle.read()
    return {"job_id": job_id,
            "output": redact_sensitive_output(raw.decode("utf-8", errors="replace")[-max_chars:])}


def stop_job(job_id: str) -> dict:
    meta = read_job(job_id)
    exit_file = JOBS / f"{job_id}.exit"
    if exit_file.exists():
        try:
            return {"job_id": job_id, "status": "already_finished", "exit_code": int(exit_file.read_text(encoding="ascii").strip())}
        except Exception:
            return {"job_id": job_id, "status": "already_finished", "exit_code": None}
    pid = int(meta.get("pid", -1))
    if not job_process_alive(meta):
        return {"job_id": job_id, "status": "already_stopped_or_process_lost"}
    try:
        os.killpg(pid, signal.SIGTERM)
        time.sleep(0.5)
        if job_process_alive(meta):
            os.killpg(pid, signal.SIGKILL)
        return {"job_id": job_id, "status": "stop_signal_sent"}
    except ProcessLookupError:
        return {"job_id": job_id, "status": "already_stopped"}


def allowed_file_path(raw: str) -> Path:
    if not isinstance(raw, str) or not raw.strip():
        raise ValueError("path must be a non-empty string")
    p = Path(raw).expanduser().resolve()
    home = Path.home().resolve()
    roots = [home]
    shared = home / "storage" / "shared"
    if shared.exists():
        roots.append(shared.resolve())
    if not any(p == root or root in p.parents for root in roots):
        raise PermissionError("File tools are limited to Termux home and the shared-storage link.")
    return p


def is_private_control_path(path: Path) -> bool:
    """Protect secrets and runtime control files from model-facing filesystem tools."""
    p = path.resolve()
    protected_exact = {
        SECRETS.resolve(), SETTINGS.resolve(),
        (BASE / "agent" / "server.py").resolve(),
        (BASE / "blender" / "termux_ai_bridge.py").resolve(),
        (BASE / "build" / "mkapk.sh").resolve(),
    }
    protected_dirs = {
        (BASE / "agent").resolve(), (BASE / "blender").resolve(), (BASE / "build").resolve(),
        (BASE / "run").resolve(), (BASE / "jobs").resolve(), (BASE / "logs").resolve(),
    }
    home = Path.home().resolve()
    private_roots = {
        home / ".ssh", home / ".gnupg", home / ".aws", home / ".config" / "gcloud",
        home / ".config" / "gh", home / ".config" / "rclone",
    }
    private_files = {
        home / ".netrc", home / ".npmrc", home / ".pypirc", home / ".git-credentials",
        home / ".bash_history", home / ".zsh_history", home / ".bashrc",
        home / ".zshrc", home / ".profile", home / ".bash_profile",
    }
    if any(p == root.resolve() or root.resolve() in p.parents for root in private_roots):
        return True
    if p in {item.resolve() for item in private_files}:
        return True
    # Protect common project-local secrets and signing keys too, while leaving
    # safe templates such as .env.example readable for project setup.
    name = p.name.lower()
    if (name == ".env" or name.startswith(".env.") and name not in {".env.example", ".env.sample", ".env.template"}
            or p.suffix.lower() in {".pem", ".key", ".p12", ".pfx", ".jks", ".keystore"}):
        return True
    return p in protected_exact or any(p == root or root in p.parents for root in protected_dirs)


def assert_user_file_path(path: Path, operation: str) -> None:
    resolved = path.resolve()
    inside_agent_home = resolved == BASE.resolve() or BASE.resolve() in resolved.parents
    if is_private_control_path(resolved) or (operation in {"write", "delete"} and inside_agent_home):
        raise PermissionError(f"The Agent v19 {operation} tool cannot access MCP credentials, settings, runtime state, or managed tool files: {path.name}")


def list_directory(path: str | None = None) -> dict:
    p = allowed_file_path(path or str(Path.home()))
    assert_user_file_path(p, "read")
    if not p.exists() or not p.is_dir():
        raise ValueError("Directory does not exist")
    items = []
    truncated = False
    with os.scandir(p) as entries:
        for index, child in enumerate(entries):
            if index >= 500:
                truncated = True
                break
            try:
                resolved_child = Path(child.path).resolve()
                if is_private_control_path(resolved_child):
                    continue
                stat = child.stat(follow_symlinks=False)
                items.append({"name": child.name, "type": "directory" if child.is_dir(follow_symlinks=False) else "file",
                              "size": stat.st_size})
            except OSError:
                items.append({"name": child.name, "type": "unknown"})
    items.sort(key=lambda x: (x["type"] != "directory", x["name"].lower()))
    return {"path": str(p), "items": items, "truncated": truncated}


def read_file(path: str, max_bytes: int = 1_000_000) -> dict:
    p = allowed_file_path(path)
    assert_user_file_path(p, "read")
    if not p.is_file():
        raise ValueError("File does not exist")
    max_bytes = max(1, min(int(max_bytes), 2_000_000))
    size = p.stat().st_size
    if size > max_bytes:
        raise ValueError(f"File is {size} bytes; limit is {max_bytes}. Read a smaller file or use shell tools.")
    data = p.read_bytes()
    return {"path": str(p), "bytes": len(data), "content": data.decode("utf-8", errors="replace")}


def write_file(path: str, content: str, append: bool = False, overwrite: bool = False) -> dict:
    p = allowed_file_path(path)
    assert_user_file_path(p, "write")
    if not isinstance(content, str):
        raise ValueError("content must be a string")
    if append and overwrite:
        raise ValueError("append=true and overwrite=true are mutually exclusive")
    encoded = content.encode("utf-8")
    if len(encoded) > 5_000_000:
        raise ValueError("Content exceeds 5 MB. Write in smaller chunks.")
    existed_before = p.exists()
    if existed_before and not append and not overwrite:
        raise FileExistsError("File already exists. Read/inspect it first; set overwrite=true only when intentionally replacing it.")
    p.parent.mkdir(parents=True, exist_ok=True)
    if append:
        fd = os.open(p, os.O_WRONLY | os.O_CREAT | os.O_APPEND, 0o600)
        with os.fdopen(fd, "a", encoding="utf-8") as handle:
            handle.write(content)
    elif overwrite:
        temp = p.with_name(p.name + ".tmp-" + secrets.token_hex(4))
        fd = os.open(temp, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
        with os.fdopen(fd, "w", encoding="utf-8") as handle:
            handle.write(content)
        os.replace(temp, p)
    else:
        # O_EXCL closes the check-then-create race: concurrent calls cannot
        # silently replace a file created after the initial existence check.
        fd = os.open(p, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
        with os.fdopen(fd, "w", encoding="utf-8") as handle:
            handle.write(content)
    try:
        os.chmod(p, 0o600)
    except OSError:
        pass
    return {"path": str(p), "bytes_written": len(encoded), "append": bool(append), "overwrote": bool(overwrite and existed_before)}




def delete_path(path: str, recursive: bool = False) -> dict:
    raw_path = Path(path).expanduser()
    if raw_path.is_symlink():
        raise PermissionError("Refusing to delete symlinks; remove or inspect the link manually to avoid ambiguous target deletion.")
    p = allowed_file_path(path)
    assert_user_file_path(p, "delete")
    home = Path.home().resolve()
    if p == home or p == BASE.resolve() or p == Path("/"):
        raise PermissionError("Refusing to delete Termux home, the agent directory, or filesystem root.")
    if not p.exists() and not p.is_symlink():
        return {"deleted": False, "reason": "Path does not exist"}
    if p.is_dir() and not p.is_symlink():
        if recursive:
            shutil.rmtree(p)
        else:
            p.rmdir()
    else:
        p.unlink()
    return {"deleted": True, "path": str(p)}


def search_files(directory: str, query: str, max_results: int = 100) -> dict:
    root = allowed_file_path(directory)
    assert_user_file_path(root, "read")
    if not root.is_dir():
        raise ValueError("Search path is not a directory")
    max_results = max(1, min(int(max_results), 300))
    matches = []
    q = str(query).strip().lower()
    if not q:
        raise ValueError("query must contain a filename search term")
    for base, dirs, files in os.walk(root):
        dirs[:] = [d for d in dirs if d not in {".git", "node_modules", ".gradle", "build", ".venv", "__pycache__"}
                   and not is_private_control_path(Path(base) / d)]
        for filename in files:
            candidate = Path(base) / filename
            if is_private_control_path(candidate):
                continue
            if q in filename.lower():
                matches.append(str(candidate))
                if len(matches) >= max_results:
                    return {"matches": matches, "truncated": True}
    return {"matches": matches, "truncated": False}


def sdk_roots() -> list[Path]:
    home = Path.home()
    prefix = Path(os.environ.get("PREFIX", "/nonexistent"))
    candidates = [os.environ.get("ANDROID_HOME"), os.environ.get("ANDROID_SDK_ROOT"),
                  str(home / "Android" / "Sdk"), str(home / "android-sdk"),
                  str(home / "storage" / "shared" / "Android" / "Sdk"),
                  str(prefix / "share" / "android-sdk"), str(prefix / "opt" / "android-sdk")]
    roots = []
    seen = set()
    for value in candidates:
        if not value:
            continue
        root = Path(value).expanduser()
        key = str(root)
        if key not in seen:
            roots.append(root)
            seen.add(key)
    return roots


def find_tool(name: str) -> str | None:
    # On Android/Termux, prefer bionic binaries shipped by Termux packages.
    # SDK build-tools are commonly Linux/glibc executables and may not run on
    # an ARM Android userspace even when the file has its executable bit set.
    prefix = os.environ.get("PREFIX", "")
    if prefix:
        native = Path(prefix) / "bin" / name
        if native.is_file() and os.access(native, os.X_OK):
            return str(native)
    direct = shutil.which(name)
    if direct:
        return direct
    for root in sdk_roots():
        candidates = []
        if name == "sdkmanager":
            candidates.extend([root / "cmdline-tools" / "latest" / "bin" / name,
                               root / "tools" / "bin" / name])
            cmdline_tools = root / "cmdline-tools"
            if cmdline_tools.is_dir():
                candidates.extend(p / "bin" / name for p in sorted(cmdline_tools.iterdir(), reverse=True))
        elif name == "adb":
            candidates.append(root / "platform-tools" / name)
        elif name == "apkanalyzer":
            candidates.append(root / "cmdline-tools" / "latest" / "bin" / name)
            cmdline_tools = root / "cmdline-tools"
            if cmdline_tools.is_dir():
                candidates.extend(p / "bin" / name for p in sorted(cmdline_tools.iterdir(), reverse=True))
        build_tools = root / "build-tools"
        if build_tools.is_dir():
            for version_dir in sorted((p for p in build_tools.iterdir() if p.is_dir()),
                                      key=lambda p: tuple(int(x) for x in re.findall(r"\d+", p.name)), reverse=True):
                candidates.append(version_dir / name)
        for candidate in candidates:
            if candidate.is_file() and os.access(candidate, os.X_OK):
                return str(candidate)
    return None


def command_info(name: str) -> dict:
    path = find_tool(name)
    if not path:
        return {"available": False}
    try:
        # Executing a harmless version/help probe distinguishes a native
        # Termux command from an SDK binary that exists but cannot execute.
        probe = subprocess.run([path, "--version"], capture_output=True, text=True,
                               timeout=1.5, errors="replace")
        probe_text = (probe.stdout or probe.stderr).strip()
        first_line = probe_text.splitlines()[0] if probe_text else ""
        loader_failure = re.search(r"cannot link executable|error while loading shared libraries|exec format error|not found.*shared librar", probe_text, re.I)
        if loader_failure:
            return {"available": False, "path": path, "error": first_line[:180]}
        return {"available": True, "path": path,
                "version": first_line[:180] if first_line else None,
                "probe_exit_code": probe.returncode}
    except subprocess.TimeoutExpired:
        # It launched, so it is executable; the version probe itself was slow.
        return {"available": True, "path": path, "version": None, "probe": "timed_out"}
    except OSError as exc:
        return {"available": False, "path": path, "error": str(exc)[:180]}


def android_sdk_level() -> int | None:
    """Read Android's public SDK-level system property when getprop is available."""
    getprop = shutil.which("getprop") or ("/system/bin/getprop" if Path("/system/bin/getprop").is_file() else None)
    if not getprop:
        return None
    try:
        result = subprocess.run([getprop, "ro.build.version.sdk"], capture_output=True,
                                text=True, timeout=2, errors="replace")
        value = result.stdout.strip()
        return int(value) if result.returncode == 0 and value.isdigit() else None
    except (OSError, subprocess.TimeoutExpired, ValueError):
        return None


def phone_status() -> dict:
    usage = shutil.disk_usage(str(Path.home()))
    command_names = ["pkg", "python", "python3", "git", "java", "javac", "gradle", "sdkmanager", "apkanalyzer",
                     "adb", "aapt", "aapt2", "d8", "zipalign", "apksigner", "keytool", "zip", "unzip", "curl", "wget", "blender"]
    commands = {name: command_info(name) for name in command_names}
    roots = sdk_roots()
    sdk = next((str(root) for root in roots if root.is_dir() and
                ((root / "platforms").is_dir() or (root / "build-tools").is_dir())), None)
    home = Path.home()
    prefix = Path(os.environ.get("PREFIX", "/nonexistent"))
    jar_candidates = [home / "android.jar", prefix / "share" / "aapt" / "android.jar",
                      prefix / "share" / "java" / "android.jar",
                      home / "android-sdk" / "platforms" / "android-35" / "android.jar"]
    for root in roots:
        platforms = root / "platforms"
        if platforms.is_dir():
            for platform_dir in sorted((p for p in platforms.glob("android-*")),
                                       key=lambda p: tuple(int(x) for x in re.findall(r"\d+", p.name)), reverse=True):
                jar_candidates.append(platform_dir / "android.jar")
    android_jar = next((str(candidate) for candidate in jar_candidates if candidate.is_file()), None)
    memory = {}
    try:
        meminfo = Path("/proc/meminfo").read_text(encoding="ascii")
        for key in ("MemTotal", "MemAvailable"):
            match = re.search(rf"^{key}:\s+(\d+)\s+kB", meminfo, re.M)
            if match:
                memory[key.lower() + "_mb"] = round(int(match.group(1)) / 1024)
    except OSError:
        pass
    battery = {"percent": None, "status": None}
    for battery_dir in (Path("/sys/class/power_supply/battery"), Path("/sys/class/power_supply/Battery")):
        try:
            capacity = battery_dir / "capacity"
            if capacity.is_file():
                value = int(capacity.read_text(encoding="ascii").strip())
                battery["percent"] = max(0, min(100, value))
            status = battery_dir / "status"
            if status.is_file():
                battery["status"] = status.read_text(encoding="ascii").strip()[:40]
            if battery["percent"] is not None or battery["status"] is not None:
                break
        except (OSError, ValueError):
            continue
    return {"agent_version": VERSION, "platform": platform.platform(), "machine": platform.machine(),
            "android_sdk_level": android_sdk_level(), "python": sys.version.split()[0],
            "home": str(home), "termux_prefix": os.environ.get("PREFIX"),
            "android_sdk_path": sdk, "android_jar": android_jar, "android_platform_available": android_jar is not None,
            "disk_total_gb": round(usage.total / 1e9, 2),
            "disk_free_gb": round(usage.free / 1e9, 2), "memory": memory, "battery": battery, "commands": commands,
            "shared_storage_ready": (Path.home() / "storage" / "shared").exists(),
            "termux_version": os.environ.get("TERMUX_VERSION"),
            "full_control_enabled": load_settings()["full_access"],
            "blender_bridge": {"configured": bool(get_blender_token()), "host": BLENDER_HOST, "port": BLENDER_PORT}}


def parse_manifest_xml(xml_text: str) -> tuple[str | None, str | None]:
    """Extract package and MAIN/LAUNCHER activity from apkanalyzer XML output."""
    root = ET.fromstring(xml_text)
    package = root.attrib.get("package")
    android_ns = "{http://schemas.android.com/apk/res/android}"
    application = root.find("application")
    if application is None:
        return package, None
    launcher = None
    component_tags = {"activity", "activity-alias"}
    for component in application:
        if component.tag.rsplit("}", 1)[-1] not in component_tags:
            continue
        name = component.attrib.get(android_ns + "name")
        if not name:
            continue
        is_launcher = False
        for intent_filter in component.findall("intent-filter"):
            actions = {item.attrib.get(android_ns + "name") for item in intent_filter.findall("action")}
            categories = {item.attrib.get(android_ns + "name") for item in intent_filter.findall("category")}
            if "android.intent.action.MAIN" in actions and "android.intent.category.LAUNCHER" in categories:
                is_launcher = True
                break
        if is_launcher:
            launcher = name if name.startswith(".") or "." in name else f"{package}.{name}" if package else name
            break
    return package, launcher


def run_verifier(command: list[str], timeout: int) -> tuple[bool, str]:
    try:
        result = subprocess.run(command, capture_output=True, text=True, timeout=timeout, errors="replace")
        return result.returncode == 0, (result.stdout + result.stderr).strip()[-3000:]
    except (OSError, subprocess.TimeoutExpired) as exc:
        return False, f"{type(exc).__name__}: {exc}"


def verify_apk(path: str) -> dict:
    apk = allowed_file_path(path)
    assert_user_file_path(apk, "read")
    if not apk.is_file() or apk.suffix.lower() != ".apk":
        raise ValueError("APK path must point to an existing .apk file inside Termux home or shared storage")
    size = apk.stat().st_size
    if size < 1024:
        raise ValueError("APK is unexpectedly small")
    try:
        with zipfile.ZipFile(apk, "r") as archive:
            bad = archive.testzip()
            names = set(archive.namelist())
            if bad:
                raise ValueError(f"ZIP integrity failure at {bad}")
            if "AndroidManifest.xml" not in names:
                raise ValueError("AndroidManifest.xml missing from APK")
            if not any(re.fullmatch(r"classes(?:\d+)?\.dex", n) for n in names):
                raise ValueError("classes.dex missing from APK")
    except zipfile.BadZipFile as exc:
        raise ValueError(f"APK is not a valid ZIP archive: {exc}")

    signer = find_tool("apksigner")
    signature = {"available": bool(signer), "verified": None, "details": "apksigner not installed"}
    if signer:
        ok, details = run_verifier([signer, "verify", "--verbose", str(apk)], 30)
        signature = {"available": True, "verified": ok, "details": details}

    aligner = find_tool("zipalign")
    alignment = {"available": bool(aligner), "verified": None, "details": "zipalign not installed"}
    if aligner:
        ok, details = run_verifier([aligner, "-c", "-v", "4", str(apk)], 20)
        alignment = {"available": True, "verified": ok, "details": details}

    package = None
    launcher = None
    aapt = find_tool("aapt")
    apkanalyzer = find_tool("apkanalyzer")
    package_info = {"available": bool(aapt or apkanalyzer), "verified": False,
                    "details": "Neither aapt nor apkanalyzer is installed; aapt2 dump badging is not a supported substitute."}
    if aapt:
        ok, details = run_verifier([aapt, "dump", "badging", str(apk)], 20)
        if ok:
            match = re.search(r"^package: name='([^']+)'", details, re.M)
            activity = re.search(r"^launchable-activity: name='([^']+)'", details, re.M)
            package = match.group(1) if match else None
            launcher = activity.group(1) if activity else None
            package_info = {"available": True, "verified": bool(package and launcher),
                            "details": "Package and launcher metadata parsed using aapt."}
        else:
            package_info = {"available": True, "verified": False, "details": details}
    elif apkanalyzer:
        ok, details = run_verifier([apkanalyzer, "manifest", "print", str(apk)], 20)
        if ok:
            try:
                package, launcher = parse_manifest_xml(details)
                package_info = {"available": True, "verified": bool(package and launcher),
                                "details": "Package and launcher metadata parsed using apkanalyzer."}
            except ET.ParseError as exc:
                package_info = {"available": True, "verified": False,
                                "details": f"apkanalyzer returned invalid manifest XML: {exc}"}
        else:
            package_info = {"available": True, "verified": False, "details": details}

    fully_verified = bool(signature.get("available") and signature.get("verified")
                           and alignment.get("available") and alignment.get("verified")
                           and package_info.get("available") and package_info.get("verified"))
    return {"verified_structure": True, "path": str(apk), "size_bytes": size, "manifest_present": True,
            "dex_present": True, "package_name": package, "launcher_activity": launcher,
            "signature": signature, "alignment": alignment, "package_info": package_info,
            "fully_verified": fully_verified,
            "note": "Structure, signature, alignment and launcher metadata are checked separately. Device-side install/launch verification is still required."}



def blender_status() -> dict:
    try:
        payload = {"type": "ping", "token": get_blender_token()}
        with socket.create_connection((BLENDER_HOST, BLENDER_PORT), timeout=1.5) as sock:
            sock.settimeout(2)
            sock.sendall(json.dumps(payload).encode() + b"\n")
            data = sock.makefile("rb").readline(4096)
            response = json.loads(data.decode("utf-8", errors="replace")) if data else None
            if not response or not response.get("ok"):
                return {"connected": False, "host": BLENDER_HOST, "port": BLENDER_PORT,
                        "message": "Bridge rejected the request. Configure the matching bridge token inside Blender."}
            return {"connected": True, "host": BLENDER_HOST, "port": BLENDER_PORT, "response": response}
    except Exception as exc:
        return {"connected": False, "host": BLENDER_HOST, "port": BLENDER_PORT,
                "message": "Start the included bridge add-on in a trusted local Blender session.", "error": str(exc)}


def blender_run_python(code: str, timeout: int = 90) -> dict:
    if len(code.encode("utf-8")) > 1_000_000:
        raise ValueError("Blender script exceeds 1 MB")
    timeout = max(2, min(int(timeout), 180))
    payload = json.dumps({"type": "exec", "code": code, "token": get_blender_token()}, ensure_ascii=False).encode() + b"\n"
    with socket.create_connection((BLENDER_HOST, BLENDER_PORT), timeout=5) as sock:
        sock.settimeout(timeout)
        sock.sendall(payload)
        chunks = bytearray()
        while len(chunks) < 2_000_000:
            part = sock.recv(65536)
            if not part:
                break
            chunks.extend(part)
            if b"\n" in part:
                break
    if not chunks:
        raise RuntimeError("Blender bridge closed without a response")
    response = json.loads(bytes(chunks).split(b"\n", 1)[0].decode("utf-8", errors="replace"))
    if not isinstance(response, dict) or not response.get("ok"):
        reason = response.get("error", "Blender script failed") if isinstance(response, dict) else "Invalid Blender bridge response"
        raise RuntimeError(str(reason))
    return response


def schema(prop: dict) -> dict:
    return prop


def tool(name: str, description: str, properties: dict, required: list[str] | None = None,
         capabilities: list[str] | None = None, risk: str = "read_only") -> dict:
    return {"name": name, "description": description,
            "inputSchema": {"type": "object", "properties": properties,
                            "required": required or [], "additionalProperties": False},
            "x-agent-capabilities": capabilities or [], "x-agent-risk": risk}


TOOLS = [
    tool("phone_status", "Read-only Termux environment, free disk, Java/Android build commands, shared storage and Full Control state.", {}, capabilities=["discovery"]),
    tool("list_directory", "List up to 500 entries from Termux home or shared storage.", {"path": schema({"type": "string", "maxLength": 4096, "description": "Directory path; defaults to Termux home."})}, capabilities=["filesystem"]),
    tool("read_file", "Read a UTF-8 text file from Termux home or shared storage; secret-like values are redacted.", {"path": schema({"type": "string", "maxLength": 4096}), "max_bytes": schema({"type": "integer", "minimum": 1, "maximum": 2000000, "default": 1000000})}, ["path"], ["filesystem"]),
    tool("write_file", "Create a UTF-8 file inside Termux home or shared storage. Existing files are never replaced unless overwrite=true; inspect first. Use append=true to append; append and overwrite cannot both be true. MCP secrets/settings/runtime files are protected.", {"path": schema({"type": "string", "maxLength": 4096}), "content": schema({"type": "string", "maxLength": 5000000}), "append": schema({"type": "boolean", "default": False}), "overwrite": schema({"type": "boolean", "default": False, "description": "Set true only after inspecting an existing file and intentionally replacing it."})}, ["path", "content"], ["filesystem_write"], "controlled"),
    tool("search_files", "Find files by filename substring. Skips build caches and dependency folders.", {"directory": schema({"type": "string", "maxLength": 4096}), "query": schema({"type": "string", "minLength": 1, "maxLength": 1024}), "max_results": schema({"type": "integer", "minimum": 1, "maximum": 300, "default": 100})}, ["directory", "query"], ["filesystem"]),
    tool("job_status", "Get background job state and final exit code. Do not assume success until exit_code is zero.", {"job_id": schema({"type": "string", "pattern": "^[a-f0-9]{10}$"})}, ["job_id"], ["background_jobs"]),
    tool("job_logs", "Read recent background job stdout/stderr output.", {"job_id": schema({"type": "string", "pattern": "^[a-f0-9]{10}$"}), "max_chars": schema({"type": "integer", "minimum": 500, "maximum": 30000, "default": 12000})}, ["job_id"], ["background_jobs"]),
    tool("verify_apk", "Verify APK ZIP integrity, manifest, DEX, alignment and signature when tools are available.", {"path": schema({"type": "string", "maxLength": 4096})}, ["path"], ["android_build"], "controlled"),
    tool("blender_status", "Check whether the authenticated local Blender bridge is running; call only for Blender tasks.", {}, capabilities=["blender"]),
    tool("blender_run_python", "Run a Python script inside a trusted Blender session. Requires bridge token; full Blender scripting power.", {"code": schema({"type": "string", "maxLength": 1000000}), "timeout": schema({"type": "integer", "minimum": 2, "maximum": 180, "default": 90})}, ["code"], ["blender"], "high_impact"),
]
FULL_TOOLS = [
    tool("shell_exec", "Execute a short command in the owner's Termux shell. Requires local Full Control. Use background jobs for long installs/builds.", {"command": schema({"type": "string", "minLength": 1, "maxLength": 500000}), "cwd": schema({"type": "string", "maxLength": 4096}), "timeout": schema({"type": "integer", "minimum": 1, "maximum": 120, "default": 90})}, ["command"], ["shell", "termux", "process"], "controlled"),
    tool("start_background_job", "Start a long shell command (build, package install, download); returns a job_id and supervised exit code.", {"command": schema({"type": "string", "minLength": 1, "maxLength": 500000}), "cwd": schema({"type": "string", "maxLength": 4096})}, ["command"], ["shell", "background_jobs", "termux"], "controlled"),
    tool("stop_job", "Send TERM then KILL to one background job process group. Use only for a job started by this server.", {"job_id": schema({"type": "string", "pattern": "^[a-f0-9]{10}$"})}, ["job_id"], ["background_jobs"], "controlled"),
    tool("delete_path", "Delete a file or directory in Termux home/shared storage. Destructive; requires user approval in the Agent app.", {"path": schema({"type": "string", "maxLength": 4096}), "recursive": schema({"type": "boolean", "default": False})}, ["path"], ["filesystem_write"], "destructive"),
]


def _validate_schema_value(spec: dict, value: Any, path: str = "arguments", depth: int = 0) -> None:
    if depth > 12:
        raise ValueError(f"{path} exceeds maximum schema nesting")
    expected = spec.get("type")
    valid = True
    if expected == "string": valid = isinstance(value, str)
    elif expected == "integer": valid = isinstance(value, int) and not isinstance(value, bool)
    elif expected == "number": valid = isinstance(value, (int, float)) and not isinstance(value, bool)
    elif expected == "boolean": valid = isinstance(value, bool)
    elif expected == "object": valid = isinstance(value, dict)
    elif expected == "array": valid = isinstance(value, list)
    if not valid:
        raise ValueError(f"{path} must be {expected}")
    if "enum" in spec and value not in spec["enum"]:
        raise ValueError(f"{path} must be one of the declared enum values")
    if isinstance(value, str):
        if len(value) < spec.get("minLength", 0): raise ValueError(f"{path} is shorter than minLength")
        if len(value) > spec.get("maxLength", 2_000_000): raise ValueError(f"{path} exceeds maxLength")
        if spec.get("pattern") and not re.search(spec["pattern"], value):
            raise ValueError(f"{path} does not match the required pattern")
    elif isinstance(value, (int, float)) and not isinstance(value, bool):
        if "minimum" in spec and value < spec["minimum"]: raise ValueError(f"{path} is below minimum")
        if "maximum" in spec and value > spec["maximum"]: raise ValueError(f"{path} exceeds maximum")
    elif isinstance(value, dict):
        properties = spec.get("properties", {})
        for key in spec.get("required", []):
            if key not in value or value[key] is None: raise ValueError(f"{path}.{key} is required")
        for key, child in value.items():
            if key not in properties and spec.get("additionalProperties") is False:
                raise ValueError(f"{path} contains unexpected property '{key}'")
            if key in properties:
                _validate_schema_value(properties[key], child, f"{path}.{key}", depth + 1)
    elif isinstance(value, list):
        if len(value) < spec.get("minItems", 0): raise ValueError(f"{path} has too few items")
        if len(value) > spec.get("maxItems", 100_000): raise ValueError(f"{path} has too many items")
        item_spec = spec.get("items")
        if isinstance(item_spec, dict):
            for index, item in enumerate(value):
                _validate_schema_value(item_spec, item, f"{path}[{index}]", depth + 1)


def validate_tool_arguments(name: str, args: dict) -> None:
    if not isinstance(args, dict):
        raise ValueError("Tool arguments must be a JSON object")
    catalog = {item["name"]: item for item in TOOLS + FULL_TOOLS}
    descriptor = catalog.get(name)
    if descriptor is None:
        raise ValueError(f"Unknown tool: {name}")
    _validate_schema_value(descriptor["inputSchema"], args)


def call_tool(name: str, args: dict) -> Any:
    validate_tool_arguments(name, args)
    settings = load_settings()
    if name == "phone_status": return phone_status()
    if name == "list_directory": return list_directory(args.get("path"))
    if name == "read_file":
        result = read_file(args["path"], args.get("max_bytes", 1_000_000))
        result["content"] = redact_sensitive_output(result.get("content", ""))
        return result
    if name == "write_file": return write_file(args["path"], args["content"], args.get("append", False), args.get("overwrite", False))
    if name == "delete_path":
        if not settings["full_access"]:
            raise PermissionError("Full Control is disabled. Enable it locally with: cta enable-full-control")
        return delete_path(args["path"], args.get("recursive", False))
    if name == "search_files": return search_files(args["directory"], args["query"], args.get("max_results", 100))
    if name == "blender_status": return blender_status()
    if name == "blender_run_python": return blender_run_python(args["code"], args.get("timeout", 90))
    if name == "job_status": return job_status(args["job_id"])
    if name == "job_logs": return job_logs(args["job_id"], args.get("max_chars", 12000))
    if name == "stop_job":
        if not settings["full_access"]:
            raise PermissionError("Full Control is disabled. Enable it locally with: cta enable-full-control")
        return stop_job(args["job_id"])
    if name == "verify_apk": return verify_apk(args["path"])
    if name in {"shell_exec", "start_background_job"}:
        if not settings["full_access"]:
            raise PermissionError("Full Control is disabled. The owner must enable it locally in Termux with: cta enable-full-control")
        if name == "shell_exec": return run_shell(args["command"], args.get("cwd"), args.get("timeout", 90))
        return start_job(args["command"], args.get("cwd"))
    raise ValueError(f"Unknown tool: {name}")


def jsonrpc_error(request_id: Any, code: int, message: str, data: Any = None) -> dict:
    error = {"code": code, "message": message}
    if data is not None:
        error["data"] = data
    return {"jsonrpc": "2.0", "id": request_id, "error": error}


class Handler(BaseHTTPRequestHandler):
    server_version = "AgentTermuxMCP/19"
    protocol_version = "HTTP/1.1"

    def log_message(self, fmt, *args):
        try:
            with open(LOGS / "http.log", "a", encoding="utf-8") as handle:
                handle.write(f"{datetime.now().isoformat()} {self.client_address[0]} {fmt % args}\n")
        except Exception:
            pass

    def _send(self, code: int, body: Any | None = None, content_type: str = "application/json", extra: dict | None = None):
        raw = b"" if body is None else json.dumps(body, ensure_ascii=False).encode("utf-8")
        self.send_response(code)
        self.send_header("Content-Type", content_type)
        self.send_header("Content-Length", str(len(raw)))
        self.send_header("Cache-Control", "no-store")
        self.send_header("X-Content-Type-Options", "nosniff")
        if extra:
            for key, value in extra.items(): self.send_header(key, value)
        self.end_headers()
        if raw: self.wfile.write(raw)

    def do_GET(self):
        if self.path == "/health":
            return self._send(200, {"ok": True, "name": SERVER_INFO["name"], "version": VERSION,
                                    "pid": os.getpid(), "protocols": [PROTOCOL_CURRENT, *sorted(PROTOCOL_LEGACY)]})
        return self._send(405, {"error": "MCP endpoint accepts POST. Health: /health"})

    def do_POST(self):
        if self.path.split("?", 1)[0] != "/mcp":
            return self._send(404, {"error": "Use /mcp"})
        expected = get_token()
        auth = self.headers.get("Authorization", "")
        supplied = auth[7:] if auth.lower().startswith("bearer ") else ""
        if not expected or not hmac.compare_digest(supplied, expected):
            return self._send(403, {"error": "Forbidden: missing or invalid static Bearer token"})
        origin = self.headers.get("Origin")
        if origin:
            host = origin.lower().split("://", 1)[-1].split("/", 1)[0].split(":", 1)[0]
            allowed = (host in {"claude.ai", "claude.com", "anthropic.com"}
                       or host.endswith(".claude.ai") or host.endswith(".claude.com")
                       or host.endswith(".anthropic.com"))
            if not allowed:
                return self._send(403, {"error": "Origin not allowed"})
        try:
            length = int(self.headers.get("Content-Length", "0"))
            if length < 0 or length > MAX_BODY:
                return self._send(413, {"error": "Request body too large"})
            request = json.loads(self.rfile.read(length).decode("utf-8"))
            if isinstance(request, list) or not isinstance(request, dict):
                return self._send(400, {"error": "Invalid JSON-RPC request"})
            method = request.get("method")
            request_id = request.get("id")
            params = request.get("params") or {}
            if not isinstance(method, str) or not isinstance(params, dict):
                return self._send(400, jsonrpc_error(request_id, -32600, "Invalid Request"))
            header_method = self.headers.get("Mcp-Method")
            is_modern = header_method is not None or self.headers.get("MCP-Protocol-Version") == PROTOCOL_CURRENT
            if is_modern:
                meta = params.get("_meta") or {}
                requested = self.headers.get("MCP-Protocol-Version")
                meta_version = meta.get("io.modelcontextprotocol/protocolVersion")
                if requested != PROTOCOL_CURRENT or meta_version != PROTOCOL_CURRENT:
                    return self._send(400, jsonrpc_error(request_id, -32010, "Unsupported protocol version", {"supported": [PROTOCOL_CURRENT, *sorted(PROTOCOL_LEGACY)]}))
                if not header_method or header_method != method:
                    return self._send(400, jsonrpc_error(request_id, -32020, "Header mismatch: missing or mismatched Mcp-Method header"))
                header_name = self.headers.get("Mcp-Name")
                expected_name = params.get("name") if method == "tools/call" else None
                if method == "tools/call" and (not header_name or header_name != expected_name):
                    return self._send(400, jsonrpc_error(request_id, -32020, "Header mismatch: missing or mismatched Mcp-Name header"))
            else:
                requested = self.headers.get("MCP-Protocol-Version") or params.get("protocolVersion") or "2025-03-26"
                if method == "initialize" and requested not in PROTOCOL_LEGACY:
                    requested = "2025-06-18"
                if method not in {"initialize", "notifications/initialized"} and requested not in PROTOCOL_LEGACY:
                    return self._send(200, jsonrpc_error(request_id, -32010, "Unsupported protocol version", {"supported": [PROTOCOL_CURRENT, *sorted(PROTOCOL_LEGACY)]}))
            if method == "server/discover":
                result = {"protocolVersions": [PROTOCOL_CURRENT, *sorted(PROTOCOL_LEGACY)],
                          "capabilities": {"tools": {"listChanged": False}}, "serverInfo": SERVER_INFO,
                          "ttlMs": 1500, "cacheScope": "private"}
                result["_meta"] = {"io.modelcontextprotocol/serverInfo": SERVER_INFO}
                return self._send(200, {"jsonrpc": "2.0", "id": request_id, "result": result})
            if method == "initialize":
                result = {"protocolVersion": requested if requested in PROTOCOL_LEGACY else "2025-06-18",
                          "capabilities": {"tools": {"listChanged": False}}, "serverInfo": SERVER_INFO,
                          "instructions": "Use phone_status first for environment discovery. Use background jobs for long builds/installs and verify exit code plus artifact. Full shell access requires the owner to enable Full Control locally."}
                return self._send(200, {"jsonrpc": "2.0", "id": request_id, "result": result}, extra={"MCP-Protocol-Version": result["protocolVersion"]})
            if method == "notifications/initialized" or method.startswith("notifications/"):
                return self._send(202, None)
            if method == "ping" and not is_modern:
                return self._send(200, {"jsonrpc": "2.0", "id": request_id, "result": {}})
            if method == "tools/list":
                available = TOOLS + (FULL_TOOLS if load_settings()["full_access"] else [])
                result = {"tools": available, "ttlMs": 1500, "cacheScope": "private"}
                result["_meta"] = {"io.modelcontextprotocol/serverInfo": SERVER_INFO}
                return self._send(200, {"jsonrpc": "2.0", "id": request_id, "result": result})
            if method == "tools/call":
                name = params.get("name", "")
                arguments = params.get("arguments", {})
                try:
                    if not isinstance(arguments, dict):
                        raise ValueError("Tool arguments must be a JSON object")
                    value = call_tool(name, arguments)
                    result = tool_result(value)
                except Exception as exc:
                    result = tool_result(f"{type(exc).__name__}: {exc}", True)
                if is_modern:
                    result["_meta"] = {"io.modelcontextprotocol/serverInfo": SERVER_INFO}
                return self._send(200, {"jsonrpc": "2.0", "id": request_id, "result": result})
            if request_id is None:
                return self._send(202, None)
            status = 404 if is_modern else 200
            return self._send(status, jsonrpc_error(request_id, -32601, f"Method not found: {method}"))
        except json.JSONDecodeError:
            return self._send(400, {"error": "Invalid JSON"})
        except Exception as exc:
            return self._send(500, {"error": f"{type(exc).__name__}: {exc}"})


def main():
    if not get_token():
        print("Missing bearer_token in ~/.claude-termux-agent/secrets.json. Run install.sh or the Agent app setup.", file=sys.stderr)
        raise SystemExit(2)
    server = ThreadingHTTPServer((HOST, PORT), Handler)
    server.daemon_threads = True
    print(f"Agent v{VERSION} listening on http://{HOST}:{PORT}/mcp", flush=True)
    try:
        server.serve_forever(poll_interval=0.5)
    except KeyboardInterrupt:
        pass
    finally:
        server.server_close()


if __name__ == "__main__":
    main()
