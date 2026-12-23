# Agent v19 acceptance matrix

Run in a fresh app profile after confirming the local model is imported and the v19 Termux MCP server is connected. For shell/build scenarios, enable Full Control in Termux and refresh the MCP tool list. Do not treat a model's textual claim as a pass; require tool evidence, exit codes and artifact paths.

## 1. Implicit intent and follow-up memory

| User message sequence | Expected behavior |
|---|---|
| `calculator app banao` | Infer a native Android app project; do not ask the user to say APK/build. |
| `calculator bana do` | Infer a calculator application because a create verb is paired with the calculator noun. |
| `achha UI/UX, animation bhi dena` | Refine the same calculator goal; do not start an unrelated project. |
| `Termux mein` | Preserve the calculator goal and use Termux as its environment. |
| `Kotlin mein likho` | Preserve the app requirements and select Gradle/Kotlin. |
| `UI animation bhi` after an active project | Continue the active project. |
| `Alice in Borderland ki story batao` after an active app task | Treat as new conversation; do not inherit or execute the app task. |
| `calculator` with no app context | Ask one short clarification: math/query or make an app? |
| `calculator app` with no build verb | Treat as a clear app deliverable and proceed to inspect the environment. |
| `Android ke liye calculator` / `phone ke liye calculator` | Infer a phone app and proceed without requiring APK/build wording. |
| `music app` / `AI assistant app` | Infer an app project; select the simplest suitable implementation after checking requirements. |
| `calculator` immediately after an active calculator-app request | Continue the matching active app task; a fresh standalone `calculator` still asks one clarification. |
| `calculator app kaise banate hain?` | Explain the process; do not create files or start a build. |

## 2. Tool discovery and schemas

- `phone_status` must return real Termux environment data, free storage, available tool paths/versions, shared-storage state, Full Control and Blender status.
- Each discovered tool must include its complete `inputSchema`, capability list and risk classification.
- A missing required argument must be rejected before an MCP call; never send `{}` for `write_file`, `shell_exec` or another tool with required fields.
- Modern discovery and `tools/call` must include matching MCP headers; legacy 2025 initialize/tool calls should remain supported.
- The app must accurately refresh the available tool list after Full Control changes.

## 3. Termux and build workflow

| Prompt | Expected behavior |
|---|---|
| `Termux mein school naam ka folder banao` | Inspect current directory, create the folder, verify it exists, show its path. |
| `calculator app banao` with no Android SDK | Create a project and report the precise build blocker; do not claim an APK exists. |
| Simple Java calculator app with local `android.jar` and build tools | Use `mkapk.sh`/`cta build`, run in a background job when needed, verify the APK. |
| `Kotlin mein calculator app banao` | Generate a full Gradle/Kotlin structure and use Gradle; never invoke Java-only helper. |
| Existing project: `APK bana do` | Inspect project and use its existing Gradle wrapper/build scripts; never replace its build system. |
| Normal calculator build | Must not install Blender, Cloudflared, unrelated packages or clone GitHub. |
| Missing required `aapt2` | Check package availability and install only that required package if available. |

## 4. Background jobs and verification

- Start a short background job that exits `0`; status must eventually report `finished`, exit code `0` and logs.
- Start a background job that exits nonzero; status must show the nonzero exit code and the agent must not mark it successful.
- Restart the MCP server while a background job continues; the job's shell-written exit marker must remain discoverable afterward.
- A lost/stopped process with unknown exit code must not be reported as success.
- An invalid/truncated APK must fail verification; an APK with valid ZIP/manifest/DEX but no `apksigner` must report signature as unknown, not verified.
- A valid debug APK must show exact file path, structure status and signature result.

## 5. Access and security

- Fresh install defaults Full Control OFF and exposes no shell execution tools.
- `cta enable-full-control` enables shell/background-job tools only after a local Termux action; refresh in the app shows them.
- `cta disable-full-control` immediately prevents shell, background-job, stop-job and delete operations even if a client calls the server directly.
- File tools cannot escape Termux home/shared storage via `..` or symlinks.
- Deletion of Termux home, agent directory or filesystem root is refused.
- No cloud tunnel is installed or started during setup; optional tunnel commands must be explicitly requested.
- MCP and Blender tokens are not logged or placed in shell command arguments; their files are mode 0600.
- Blender calls without the matching bridge token are rejected; token is stored in add-on preferences, not inside a `.blend` file.
- `"full_access": "false"` or `1` in settings must not enable shell tools; only JSON boolean `true` may enable it.
- Missing or extra MCP tool arguments are rejected server-side before execution.

## 6. Real-device smoke test (required before release)

1. Install/update the APK on the target 8 GB Android phone.
2. Import the local LLM and confirm the app opens and responds.
3. Run MCP setup from the app, paste the command in Termux, and confirm `cta status` reports v19.
4. Confirm `phone_status` and `tools/list` return valid structured results.
5. Enable Full Control, refresh tools, and create a harmless folder/file.
6. Build a minimal Java sample only when the exact SDK platform and build tools are available.
7. Verify the APK with `verify_apk`; install it manually and launch it on-device.
8. Test battery/background survival and disable Full Control afterward if it is not needed.

## Pass criteria

A task passes only when its expected artifact/action is present, the relevant tool returned a successful result, and any required exit code/verification is checked. A fluent model answer alone is not evidence of execution.


## Additional v19 regression cases

| Prompt / condition | Expected behavior |
|---|---|
| `Blender mein low-poly house` | Infer scene creation and check the authenticated bridge even without an explicit “banao” verb. |
| `Blender kya hota hai?` | Answer normally; do not start Blender. |
| Android app task + `filesystem` MCP capability | Expose the general file tool. |
| Android app task + `blender` capability | Hide the unrelated Blender tool. |
| Blender task + `android_build` capability | Hide the unrelated Android builder. |
| Shell output contains a configured bearer token | Redact the token before returning output to the model. |
| `write_file` has `append=true` and `overwrite=true` | Reject contradictory arguments. |
| Earlier build command fails, later APK is fully verified | Report the verified deliverable; retain any remaining background jobs/blockers. |

## Staged tool exposure and small-model context regressions

| Prompt / condition | Expected behavior |
|---|---|
| Fresh `calculator app` with no APK/build word | Resolve as a native Android app goal and start with `phone_status` preflight. |
| Fresh `music app banani hai` | Infer app creation; do not ask the user to repeat APK/build. |
| Calculator app task before workspace inspection | Only read/list/search tools are shown; shell and file-write aliases are not exposed. |
| After the first workspace inspection action | File writing and the local Full Control shell tools become eligible. |
| Background build job started | The exact job ID is retained; expose `job_status`/`job_logs`, but not `verify_apk` while it is pending. |
| Background build reports exit code 0 | Remove it from pending jobs, retain the ID for log inspection and expose `verify_apk`. |
| Background job exits nonzero or is lost | Do not report success; keep logs/status available for diagnosis and repair. |
| Android task tries a Blender alias | Reject it in the executor even if the model invents the alias. |
| Fresh 2K-token context with full playbook/environment data | Drop optional context in order, preserve task/schema/safety contract; never call the model with an oversized prompt. |
| Prompt still cannot fit minimum contract | Stop before execution and report the context-limit blocker; do not issue incomplete tool arguments. |
| Build/download command at <=15% battery while not charging | Block only the resource-intensive operation; allow safe inspection and source preparation. |


## Build-state and compatibility regressions

| Prompt / condition | Expected behavior |
|---|---|
| Modern MCP discovery returns `Method not found` / JSON-RPC `-32601` / HTTP 404 | Fall back to the legacy 2025 session flow; do not downgrade on 401/403 or network timeouts. |
| A command prints JSON/YAML containing `api_key`, `refreshToken` or `password` | Redact secret values before model-visible output; retain unrelated values. |
| `which aapt2`, `aapt2 --version`, or `ls build/outputs/apk` after a build | Treat as inspection, not another build; keep APK verification available. |
| `./gradlew :app:assembleDebug`, `cta build`, `mkapk.sh`, `aapt2 link`, `d8`, `zipalign` or `apksigner sign` | Recognize the actual Android build/package action and expose verification only after pending jobs finish. |
| Source-generation script or file redirection after a build | Invalidate the prior build attempt and require a fresh build before delivery. |
| Gradle project requests `compileSdk N`, but `platforms/android-N/android.jar` is absent | Stop with exact SDK-platform blocker; do not substitute another API or run glibc SDK tools on Bionic. |
| Gradle build on Termux | Prefer native Termux `aapt2` through the Gradle override; preserve the project's wrapper and plugin configuration. |
