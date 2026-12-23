# Agent v19 — Local Android / Termux Work Agent

Agent v19 redesigns the task planner and Termux execution path so a user can state an outcome naturally instead of naming every implementation step. For example, **“calculator app banao”** should be resolved as an Android application project, preflight the phone's toolchain, create the project, build it when the environment supports it, and verify the resulting APK. The user does not have to separately say “Kotlin”, “APK”, “Gradle”, “compile” or “Termux” unless those are actual preferences.

This repository contains the Android app source, the unified local Termux MCP server, project playbooks and acceptance prompts. It is source code, not a claim that every Android device/build toolchain has been runtime-validated.

## What changed in v19

- **GoalResolver:** deterministic intent classification for Android apps/builds, Python, Git repositories, Blender, Termux operations, source-code artifacts and normal conversation. Short technology refinements such as “Kotlin mein likho” stay attached to an active app goal; unrelated questions such as “story batao” do not inherit an old build task.
- **Conversation continuity:** active task goal/type/stack are persisted. Recent chat is supplied to the LLM, while stale history is not allowed to override a new independent request.
- **Environment preflight:** `phone_status` reports CPU architecture, free storage, Java/Gradle/Android tools, SDK path, shared-storage readiness, Full Control state and Blender bridge status.
- **Capability-aware, staged MCP:** tool descriptions, full `inputSchema`, capabilities and risk metadata are passed to the model. A turn-by-turn exposure policy starts with workspace inspection, unlocks writes/shell after inspection, exposes job polling only after a job exists, and exposes APK verification only after a build attempt completes. The executor enforces the same allow-list, so invented/hidden aliases are rejected. Unrelated specialist tools (for example Blender during an APK task) stay hidden.
- **Small-model context management:** compact phone preflight facts and stage-specific schemas replace a giant all-tools prompt. Optional playbook/environment/memory sections are removed before history, and a minimal task contract is used as a final fallback for 2K-token profiles. If the contract still cannot fit, no malformed tool call is attempted.
- **Unified Termux server:** one localhost MCP server replaces the previous duplicate 8765 servers. Modern `2026-07-28` stateless requests are primary; legacy `2025` initialization remains available for older clients.
- **Supervised jobs:** long jobs have persistent logs and a shell-written exit-code marker, so completion can still be checked after an MCP server restart.
- **APK verification:** inspect ZIP integrity, manifest, DEX and signing result. Structure verification and signature verification are reported separately.
- **Just-in-time dependencies:** inspect first, install only the tools needed by the selected workflow. A calculator does not install Blender, Cloudflared or clone an unrelated GitHub project.
- **Android build profiles:** preserve an existing Gradle/Kotlin project; use the included lightweight helper only for a new dependency-free Java Activity project.
- **Credentials:** MCP connection credentials in Android preferences are encrypted with Android Keystore AES-GCM. Termux secrets use restrictive file permissions. Model-visible file, shell and job output redact configured bearer tokens, common secret-key assignments, credential-bearing URLs, token query parameters and Basic/Bearer authorization headers. The Blender token lives in Blender add-on preferences rather than a shareable `.blend` scene.
- **MCP endpoint transport:** local Termux may use HTTP on loopback; remote MCP endpoints must use HTTPS. Redirects are followed only within the same origin (scheme, host and effective port), so bearer tokens are not forwarded to a different service on the same host.
- **Battery behavior:** heavy installs, downloads, Git clones and builds are blocked by the app when the phone reports 15% battery or less while not charging. Safe source preparation can continue. `cta start` does not acquire a wake lock; use `cta keep-awake on` deliberately for a longer foreground job and release it with `cta keep-awake off`.
- **Default local-only:** server binds to `127.0.0.1`; no tunnel is installed or started by default. Full shell access is disabled until the Termux owner explicitly enables it. After that local opt-in, ordinary requested Termux file/shell/build steps can run autonomously; destructive operations, intentional overwrites and Blender code execution still require approval.

## Architecture

```text
User message + recent conversation
             |
             v
       GoalResolver
             |
     Intent / active goal
             |
             v
   Environment preflight
        phone_status
             |
             v
  Playbook + capability registry
             |
             v
   LLM plan / tool selection
             |
     Schema validation
             |
   Risk / permission gate
             |
             v
      Termux MCP server
       /      |       \
   Files   Shell/jobs   Blender bridge
             |
      Logs + exit status
             |
             v
   Artifact verification
```

### Workflow principles

1. Understand the intended outcome before choosing tools.
2. Read the existing workspace and device capabilities before changing the environment.
3. Reuse an existing compatible build system and project.
4. Ask only when the request is genuinely ambiguous or a high-impact/destructive action needs approval.
5. Use background jobs for long installs/builds and poll until an exit code is known.
6. Repair from actual error output, with a bounded retry budget.
7. Never report a generated artifact as complete until its path and verification result are known.

## Android app build

The project uses Android Gradle Plugin 8.7.3, Kotlin Android plugin 2.3.21, Java 17, `compileSdk 35`, and LiteRT-LM Android 0.21.0. Build on a machine/container with a compatible JDK and Android SDK:

```bash
./gradlew --no-daemon assembleDebug
```

Expected output:

```text
app/build/outputs/apk/debug/app-debug.apk
```

The signing configuration uses the repository's `app/test.keystore` for development/testing. Keep this key private; it is not a production release key. Version code/name are set to `19` / `19.0.0` so this build can update the earlier test build when signed with the same key.

## Termux MCP setup

### From the Agent app

Use the app's MCP setup action. It copies one setup command to the clipboard. Paste it in Termux and press Enter. The command installs the v19 server, `cta` helper, APK helper and authenticated Blender bridge. It starts only the localhost MCP server. Shell/build tools remain disabled until explicitly enabled.

### From this repository ZIP

```bash
cd termux-mcp
bash install.sh
```

The installer only installs Python if it is missing, preserves existing secrets/settings, and prompts before enabling Full Control. Then:

```bash
cta start
cta status
cta enable-full-control   # only when you intend to allow shell/build/package commands
```

Useful commands:

```bash
cta disable-full-control
cta access-status
cta build ~/projects/my-java-app
cta keep-awake on   # optional during a long foreground build
cta keep-awake off
cta token
cta blender-token
cta logs
cta stop
```

`cta build` uses `$HOME/.claude-termux-agent/build/mkapk.sh`. That helper first prefers a project's Gradle wrapper or Gradle project. Its lightweight path is intentionally limited to a new dependency-free Java Activity. On Termux it prefers native `openjdk-21`, `aapt2`, `d8`, `zip`, `aapt` (for `zipalign`) and `apksigner` packages. For an existing Gradle project it passes the native Termux `aapt2` path as `android.aapt2FromMavenOverride` and checks that the configured SDK contains the exact `compileSdk` platform jar. Gradle Kotlin/Compose/AndroidX projects still need a correctly configured Android SDK root and compatible Android Gradle Plugin/toolchain; the helper reports missing SDK components instead of trying to run Linux-host Android binaries on Bionic. For the lightweight Java path, if no local platform jar exists, it downloads only Google's official API 35 platform archive, verifies the published SHA-1 before extracting `android.jar`, and deletes the archive afterward. It does not indiscriminately install Linux SDK command-line tools or the NDK.

## Permissions and boundaries

- **Full Control** means commands under the Termux app's Android UID and granted filesystem permissions. It does not mean Android root, bypassing Android permission prompts, or access to other apps' private data.
- MCP listens on `127.0.0.1` only. Do not expose it through a tunnel unless you intentionally need remote access and understand that this exposes a powerful shell endpoint. Bearer authentication remains enabled.
- File tools are limited to Termux home and the shared-storage link. Destructive deletion is separately gated and refuses to delete Termux home or the agent directory.
- The Blender add-on executes Python inside a trusted Blender process. It uses a separate local token; enable it only in your own trusted Blender session.
- Shell and Blender operations can modify files and consume battery/storage. Keep backups of important work. Wake locks are opt-in and should be released when no longer needed.

## Project layout

- `app/src/main/java/com/test/agent/Agent.java` — agent orchestration, MCP discovery, tool plan/execution and task UI.
- `app/src/main/java/com/test/agent/Mcp.java` — modern/legacy MCP client and credential persistence.
- `app/src/main/java/com/test/agent/core/McpProtocolPolicy.java` — safe downgrade to the 2025 session protocol when a server lacks modern discovery.
- `app/src/main/java/com/test/agent/SecretStore.java` — Android Keystore credential encryption.
- `app/src/main/java/com/test/agent/core/GoalResolver.java` — deterministic user-intent and follow-up resolution.
- `app/src/main/java/com/test/agent/core/CapabilityPolicy.java` — deterministic task-aware MCP tool filtering.
- `app/src/main/java/com/test/agent/core/ToolExposurePolicy.java` — workflow-stage allow-list mirrored by the executor.
- `app/src/main/java/com/test/agent/core/ResourcePolicy.java` — low-battery guard for heavy operations.
- `app/src/main/java/com/test/agent/core/AndroidBuildPolicy.java` — precise build-command and workspace-mutation detection.
- `app/src/main/assets/playbooks/` — workflow instructions by task type.
- `app/src/main/assets/termux_server.py` — bundled unified Termux MCP server.
- `app/src/main/assets/mkapk.sh` — Java-only lightweight APK helper.
- `termux-mcp/` — separately installable server, `cta`, Blender bridge, builder and docs.
- `tests/CoreTest.java` — pure-Java command/intent tests.

## Test plan

Use `TEST_PROMPTS.md` for the acceptance matrix. The final validation should include pure-Java core tests, Python unit tests and compile checks, Bash syntax checks, MCP protocol/tool-schema checks, Android Gradle build, and a real Termux/Android smoke test. A container build is not a substitute for validating on the target Android phone.

## Known limitations

- Android's SDK/build tool availability in Termux varies by package source and device. The app must report a missing SDK platform/tool instead of inventing a successful build.
- The lightweight helper is not a replacement for Gradle and cannot compile Kotlin, Compose, AndroidX or arbitrary plugin-based apps.
- The Android app's local model is still responsible for code quality and planning. Goal resolution, deterministic workflow stages, phone preflight, complete MCP schemas, argument validation and artifact checks reduce common errors but do not make a small local model infallible. Phone RAM/battery information may be unavailable on some Android builds; the agent must not invent a value.
- Blender is a separate Android application; Termux hosts only the authenticated localhost bridge client/server components.
- Android background limits and OEM battery management can stop Termux unless the user permits background use.
