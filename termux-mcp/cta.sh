#!/data/data/com.termux/files/usr/bin/bash
set -euo pipefail
BASE="$HOME/.claude-termux-agent"
RUN="$BASE/run"
LOGS="$BASE/logs"
mkdir -p "$RUN" "$LOGS"

valid_pid() {
  local f="$1" p cmdline
  [[ -f "$f" ]] || return 1
  p="$(cat "$f" 2>/dev/null || true)"
  [[ "$p" =~ ^[0-9]+$ ]] && kill -0 "$p" 2>/dev/null || return 1
  [[ -r "/proc/$p/cmdline" ]] || return 1
  cmdline="$(tr '\0' ' ' < "/proc/$p/cmdline" 2>/dev/null || true)"
  case "$f" in
    "$RUN/server.pid") [[ "$cmdline" == *"$BASE/agent/server.py"* ]] ;;
    "$RUN/tunnel.pid") [[ "$cmdline" == *"cloudflared tunnel"* && "$cmdline" == *"127.0.0.1:8765"* ]] ;;
    *) return 1 ;;
  esac
}
read_setting() {
  python - "$BASE/settings.json" <<'PY'
import json, sys
from pathlib import Path
p = Path(sys.argv[1])
d = json.loads(p.read_text()) if p.exists() else {}
print('ENABLED' if isinstance(d, dict) and d.get('full_access') is True else 'DISABLED')
PY
}
write_setting() {
  python - "$BASE/settings.json" "$1" <<'PY'
import json, os, sys
from pathlib import Path
p = Path(sys.argv[1])
d = json.loads(p.read_text()) if p.exists() else {}
d['full_access'] = sys.argv[2] == 'enable-full-control'
t = p.with_suffix('.tmp')
t.write_text(json.dumps(d, indent=2), encoding='utf-8')
os.chmod(t, 0o600)
t.replace(p)
os.chmod(p, 0o600)
print('Full Control ' + ('ENABLED' if d['full_access'] else 'DISABLED') + '.')
PY
}
case "${1:-help}" in
  start)
    if ! command -v python >/dev/null 2>&1; then
      echo "Python missing. Install only the MCP runtime: pkg install python" >&2
      exit 1
    fi
    if valid_pid "$RUN/server.pid"; then
      echo "Agent v19 MCP already running (PID $(cat "$RUN/server.pid"))."
    else
      rm -f "$RUN/server.pid"
      nohup python "$BASE/agent/server.py" >> "$LOGS/server.log" 2>&1 < /dev/null &
      echo $! > "$RUN/server.pid"
      sleep 1
    fi
    python - "$BASE/agent/server.py" "$RUN/server.pid" <<'PY'
import json, os, sys, urllib.request
server_script, pid_file = sys.argv[1:]
with urllib.request.urlopen('http://127.0.0.1:8765/health', timeout=4) as r:
    info = json.loads(r.read().decode())
if info.get('name') != 'agent-termux-mcp' or info.get('version') != '19.0.0':
    raise SystemExit('Port 8765 is occupied by a different service. Stop it or change AGENT_MCP_PORT before starting v19.')
pid = int(info.get('pid') or 0)
try:
    cmdline = open(f'/proc/{pid}/cmdline', 'rb').read()
except OSError:
    raise SystemExit('The MCP health endpoint responded, but its process identity could not be verified.')
if os.fsencode(server_script) not in cmdline:
    raise SystemExit('The MCP health endpoint is not owned by this Agent v19 installation; refusing to adopt its PID.')
with open(pid_file, 'w', encoding='ascii') as handle:
    handle.write(str(pid))
os.chmod(pid_file, 0o600)
print('Health: OK · ' + info['name'] + ' v' + info['version'] + ' · PID ' + str(pid))
PY

    echo "MCP: http://127.0.0.1:8765/mcp"
    echo "Full Control: $(read_setting)"
    echo "Wake lock: not acquired automatically; use 'cta keep-awake on' for a long foreground build."
    echo "Remote tunnel: OFF (local-only by default)" ;;
  stop)
    for f in "$RUN/tunnel.pid" "$RUN/server.pid"; do
      if valid_pid "$f"; then kill "$(cat "$f")" 2>/dev/null || true; fi
      rm -f "$f"
    done
    echo "Server stop signals sent. Separately launched background jobs may continue." ;;
  status)
    echo "=== Agent v19 Termux ==="
    if valid_pid "$RUN/server.pid"; then echo "MCP: RUNNING (PID $(cat "$RUN/server.pid"))"; else echo "MCP: STOPPED"; fi
    if valid_pid "$RUN/tunnel.pid"; then echo "Tunnel: RUNNING (PID $(cat "$RUN/tunnel.pid"))"; else echo "Tunnel: STOPPED"; fi
    echo "Full Control: $(read_setting)"
    echo "Builder: $BASE/build/mkapk.sh"
    echo "MCP URL: http://127.0.0.1:8765/mcp" ;;
  enable-full-control|disable-full-control)
    write_setting "$1"
    echo "This affects only the Termux app's own Android sandbox permissions; it does not grant root or access to other apps' private data."
    echo "Refresh MCP tools in the Agent app." ;;
  access-status) echo "Full Control: $(read_setting)" ;;
  keep-awake)
    case "${2:-}" in
      on)
        if command -v termux-wake-lock >/dev/null 2>&1; then
          termux-wake-lock
          echo "Wake lock enabled for this Termux session. Turn it off with: cta keep-awake off"
        else
          echo "Termux:API command not available; no package was installed." >&2
          exit 1
        fi
        ;;
      off)
        command -v termux-wake-unlock >/dev/null 2>&1 && termux-wake-unlock || true
        echo "Wake lock released."
        ;;
      *) echo "Usage: cta keep-awake on|off" >&2; exit 2 ;;
    esac
    ;;
  token|blender-token)
    python - "$BASE/secrets.json" "$1" <<'PY'
import json, sys
from pathlib import Path
d = json.loads(Path(sys.argv[1]).read_text())
key = 'blender_token' if sys.argv[2] == 'blender-token' else 'bearer_token'
print(d[key])
PY
    ;;
  rotate-token)
    python - "$BASE/secrets.json" <<'PY'
import json, os, secrets, sys
from pathlib import Path
p = Path(sys.argv[1]); d = json.loads(p.read_text())
d['bearer_token'] = secrets.token_urlsafe(48)
t = p.with_suffix('.tmp'); t.write_text(json.dumps(d, indent=2), encoding='utf-8')
os.chmod(t, 0o600); t.replace(p); os.chmod(p, 0o600)
print('MCP token rotated. Update the token in Agent app MCP settings; the old token is invalid.')
PY
    ;;
  build)
    shift
    [[ $# -ge 1 && $# -le 2 ]] || { echo "Usage: cta build <project-directory> [relative-apk-path]" >&2; exit 2; }
    exec bash "$BASE/build/mkapk.sh" "$@" ;;
  install-cloudflared)
    if ! command -v cloudflared >/dev/null 2>&1; then
      echo "Installing cloudflared only because you explicitly requested a remote tunnel."
      pkg install -y cloudflared
    else echo "cloudflared is already installed."; fi
    ;;
  tunnel-start)
    if ! command -v cloudflared >/dev/null 2>&1; then
      echo "Missing cloudflared. Run only if remote access is intended: cta install-cloudflared" >&2
      exit 1
    fi
    if valid_pid "$RUN/tunnel.pid"; then echo "Tunnel already running."; else
      : > "$LOGS/cloudflared.log"
      nohup cloudflared tunnel --no-autoupdate --url http://127.0.0.1:8765 >> "$LOGS/cloudflared.log" 2>&1 < /dev/null &
      echo $! > "$RUN/tunnel.pid"
    fi
    echo "Remote tunnel requested. Treat its URL as a secret and keep MCP bearer authentication enabled. See: cta tunnel-logs" ;;
  logs) tail -n 100 -f "$LOGS/server.log" ;;
  tunnel-logs) tail -n 100 -f "$LOGS/cloudflared.log" ;;
  boot-install)
    mkdir -p "$HOME/.termux/boot"
    cat > "$HOME/.termux/boot/start-agent-v19" <<'BOOT'
#!/data/data/com.termux/files/usr/bin/bash
sleep 15
cta start
BOOT
    chmod 700 "$HOME/.termux/boot/start-agent-v19"
    echo "Optional boot script installed. Termux:Boot must be separately installed and opened once." ;;
  help|*)
    cat <<'HELP'
Agent v19 commands:
  cta start                  Start the local MCP server
  cta stop                   Stop the server and optional tunnel
  cta status                 Show server, tunnel and Full Control state
  cta enable-full-control    Enable Termux shell/build tools (no root)
  cta disable-full-control   Disable shell/build tools
  cta access-status          Show Full Control state
  cta keep-awake on|off      Explicitly hold/release a Termux wake lock
  cta token                  Show the private MCP bearer token
  cta blender-token          Show the local Blender bridge token
  cta rotate-token           Rotate the MCP token
  cta build <project-dir> [apk-relative-path]  Run the bundled Android APK builder
  cta install-cloudflared    Install the optional tunnel only on request
  cta tunnel-start           Start the optional remote tunnel
  cta logs                   Follow MCP server logs
  cta tunnel-logs            Follow tunnel logs
  cta boot-install           Install optional Termux:Boot startup script
HELP
    ;;
esac
