# Agent v19 Termux MCP security model

## Network

- MCP binds to `127.0.0.1` only, not `0.0.0.0`.
- Every POST to `/mcp` requires a bearer token checked with constant-time comparison.
- The server rejects unexpected browser Origins. Health is a small local GET endpoint and does not expose secrets.
- No remote tunnel is started or installed by the app setup or default installer.

## Access levels

- Default `full_access` is false.
- Discovery and read operations are available in the restricted profile.
- Authenticated shell execution/background jobs and destructive file deletion require locally enabled Full Control.
- Once Full Control is enabled, ordinary requested local Termux file/shell/build operations can run without a confirmation at every step. Intentional overwrites, destructive commands and high-impact Blender execution still require Agent-app approval.
- `delete_path` and `stop_job` re-check Full Control at dispatch time; hiding tools from `tools/list` is not the only enforcement.
- Full Control is bounded by Termux's Android UID and granted OS permissions. It does not grant root or another app's private data access.

## Filesystem

- File tools resolve paths and restrict them to Termux home and the Termux shared-storage symlink.
- The tool refuses to delete Termux home, the agent directory and filesystem root.
- File reads enforce byte limits before allocating the file content; writes have a 5 MB payload limit.
- Secret and settings files are written with mode `0600`; private directories use `0700` where supported.

## Secrets

- MCP bearer token and the Blender bridge token are stored separately in `~/.claude-termux-agent/secrets.json`.
- App-side MCP credentials are encrypted with AES-GCM using Android Keystore.
- Tokens are not passed as process command-line arguments and should not be sent in screenshots or ordinary chat.
- Model-visible file contents, short-command output and background-job logs redact exact configured bearer-token values, Bearer/Basic authorization headers, credential-bearing URLs, token query parameters, dotenv assignments, and common JSON/YAML API-key, token, secret and password fields. This is defense in depth, not a reason to print secrets in commands.
- Rotating the bearer token invalidates the previous credential; update the Agent app MCP entry.

## Blender

- The bridge binds to `127.0.0.1:8766`.
- Every request requires the separate Blender token and is rejected if missing or incorrect.
- Socket worker threads only handle network/authentication and queue requests; `bpy` operations are drained on Blender's main thread.
- Only four concurrent client sockets are accepted to bound resource use.
- `blender_run_python` executes code inside Blender's Python environment and is classified high-impact; enable only for a trusted Blender instance.

## User approvals and dangerous operations

The Android app asks before destructive/high-impact MCP actions even when ordinary requested-task automation is enabled. The local Termux Full Control switch is a separate owner-controlled gate. Do not enable root escalation, unrestricted remote exposure, or destructive commands against important data.


## Owner consent and tool exposure

The MCP server binds to `127.0.0.1` and requires a static bearer token. Read and ordinary project file tools are available in restricted mode; shell execution, background shell jobs, stop-job and delete tools are hidden and rejected unless the owner enables Full Control locally with `cta enable-full-control`. This runs only inside the Termux app's Android UID and granted storage access; it is not root. The Android Agent still asks before destructive operations, explicit overwrites and high-impact Blender scripts.

Model-facing file tools cannot read or modify server settings, credentials, runtime job state, managed server scripts, common personal credential stores, project `.env` secrets, or private signing-key files. Safe templates such as `.env.example` remain readable. Normal project files remain inside Termux home/shared storage, with explicit overwrite semantics. A remote tunnel is not installed or started by default.
