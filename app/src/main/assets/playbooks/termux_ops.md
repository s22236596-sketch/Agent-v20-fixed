# Termux operations playbook

1. Discover first with `phone_status`; do not guess that a binary, directory or permission exists.
2. Read/list tools are safe preflight. Full shell tools require locally enabled Full Control. If disabled, explain the exact local command to enable it; never pretend to have run commands.
3. Use the current Termux user permissions only. Do not claim Android root access or access to other apps' private data.
4. Before `pkg install`, check `command -v` and install only the missing package needed by the requested task. Avoid blanket upgrades and unrelated packages.
5. Use background jobs for long builds/downloads/installations and verify final exit code and logs.
6. Do not delete or recursively overwrite unrelated data. Work in a project-specific directory and ask before destructive operations outside it.
7. Prefer local-only services. Start remote tunnels only when the user explicitly asks for remote access.
