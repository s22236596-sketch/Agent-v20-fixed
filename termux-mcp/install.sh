#!/data/data/com.termux/files/usr/bin/bash
set -euo pipefail
umask 077

SRC="$(cd "$(dirname "$0")" && pwd)"
BASE="$HOME/.claude-termux-agent"
PREFIX="${PREFIX:-/data/data/com.termux/files/usr}"

if ! command -v pkg >/dev/null 2>&1; then
  echo "ERROR: Run this installer inside Termux, not Android shell." >&2
  exit 1
fi
if ! command -v python >/dev/null 2>&1; then
  echo "Python is required for the MCP server; installing only Python."
  pkg install -y python
fi

# Stop only a process whose command line points to this agent's own server.
# Never kill an arbitrary process merely because it happens to use port 8765.
for PIDFILE in "$BASE/run/server.pid" "$BASE/server.pid"; do
  if [[ -f "$PIDFILE" ]]; then
    OLD_PID="$(cat "$PIDFILE" 2>/dev/null || true)"
    case "$OLD_PID" in
      ''|*[!0-9]*) ;;
      *)
        OLD_CMD="$(tr '\0' ' ' < "/proc/$OLD_PID/cmdline" 2>/dev/null || true)"
        case "$OLD_CMD" in
          *"$BASE/agent/server.py"*)
            kill -TERM "$OLD_PID" 2>/dev/null || true
            for _ in 1 2 3 4 5; do
              kill -0 "$OLD_PID" 2>/dev/null || break
              sleep 1
            done
            OLD_CMD="$(tr '\0' ' ' < "/proc/$OLD_PID/cmdline" 2>/dev/null || true)"
            case "$OLD_CMD" in *"$BASE/agent/server.py"*) kill -KILL "$OLD_PID" 2>/dev/null || true ;; esac
            ;;
        esac
        ;;
    esac
    rm -f "$PIDFILE"
  fi
done
# Retire only the known legacy script located directly inside this agent home.
python - "$BASE" <<'PY'
import os, signal, sys
from pathlib import Path
base = Path(sys.argv[1]).resolve()
for entry in Path('/proc').iterdir():
    if not entry.name.isdigit():
        continue
    try:
        argv = [part.decode(errors='replace') for part in (entry / 'cmdline').read_bytes().split(b'\0') if part]
        if any(Path(arg).resolve() == (base / 'agent_mcp.py') for arg in argv[1:]):
            os.kill(int(entry.name), signal.SIGTERM)
    except (OSError, ValueError, ProcessLookupError):
        pass
PY
if [[ -f "$HOME/.bashrc" ]]; then sed -i '/agent_mcp.py/d' "$HOME/.bashrc"; fi

mkdir -p "$BASE/agent" "$BASE/blender" "$BASE/build" "$BASE/docs" "$BASE/logs" "$BASE/run" "$BASE/jobs"
chmod 700 "$BASE" "$BASE/agent" "$BASE/blender" "$BASE/build" "$BASE/docs" "$BASE/logs" "$BASE/run" "$BASE/jobs"
cp -f "$SRC/agent/server.py" "$BASE/agent/server.py"
cp -f "$SRC/blender/termux_ai_bridge.py" "$BASE/blender/termux_ai_bridge.py"
cp -f "$SRC/mkapk.sh" "$BASE/build/mkapk.sh"
cp -f "$SRC/README_HINGLISH.md" "$BASE/README_HINGLISH.md"
cp -f "$SRC/docs/SECURITY.md" "$BASE/docs/SECURITY.md"
cp -f "$SRC/cta.sh" "$PREFIX/bin/cta"
chmod 700 "$PREFIX/bin/cta" "$BASE/build/mkapk.sh"
chmod 600 "$BASE/agent/server.py" "$BASE/blender/termux_ai_bridge.py"

python - "$BASE" <<'PY'
import json, os, secrets, sys
from pathlib import Path
base = Path(sys.argv[1])
settings = base / 'settings.json'
if not settings.exists():
    settings.write_text(json.dumps({'full_access': False}, indent=2), encoding='utf-8')
secrets_file = base / 'secrets.json'
data = json.loads(secrets_file.read_text(encoding='utf-8')) if secrets_file.exists() else {}
data.setdefault('bearer_token', secrets.token_urlsafe(48))
data.setdefault('blender_token', secrets.token_urlsafe(32))
secrets_file.write_text(json.dumps(data, indent=2), encoding='utf-8')
for path in (settings, secrets_file):
    os.chmod(path, 0o600)
PY

printf '\nAgent v19 MCP server installed. Default mode is local-only.\n'
printf 'The Android Agent app can connect to: http://127.0.0.1:8765/mcp\n'
printf 'Start it with: cta start\n'
printf 'Optional Android SDK builder: cta build <project-directory>\n'
printf 'Full shell/build tools are disabled by default.\n'
read -r -p 'Enable Full Control now? Type YES to allow commands under Termux permissions (no root): ' CONFIRM
if [[ "$CONFIRM" == "YES" ]]; then cta enable-full-control; else cta disable-full-control; fi
cta start
printf '\nInstall complete. Run termux-setup-storage only when shared Download access is needed.\n'
