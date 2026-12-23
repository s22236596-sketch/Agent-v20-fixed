# Agent v20 changes

- Loose model output (`RUN` without colon, `# File:`, `<think>`) is now understood; earlier it was only printed in chat.
- Speech, command and file create/edit are separate cards with live tokens and a wait indicator.
- The model answers every message. Rules now go in a real system instruction with short examples; thinking is switched off through the model template.
- Code only blocks an action on a pure greeting (the model is asked again).
- Delete/uninstall commands are blocked unless the message asked for removal.
- APK requests stay in Java; without a shell the app says exactly what to enable.
- Not verified here: Android APK build and real-device run (no Android SDK or network).

---

# Agent v19 implementation status

## Delivered in this source package

- Deterministic intent resolution for Hindi/Hinglish app, code, Android, Termux, Git, Python and Blender requests, including contextual follow-ups and ambiguous short prompts.
- Stage-aware workflow planning, task playbooks, task-scoped MCP capability exposure, full tool schemas and executor-side argument validation.
- A unified localhost Termux MCP server with optional explicitly enabled Full Control, validated tool arguments, supervised job exit states, protected paths, secret redaction and APK structure/signature reporting.
- Modern stateless MCP transport with a constrained legacy compatibility path.
- APK-build state tracking, low-battery safeguards, native Termux AAPT2 preference and exact compileSdk platform checks.
- Authenticated Blender bridge with token stored in Blender add-on preferences rather than the saved scene.
- Identical canonical Termux server, CLI, APK builder and Blender bridge copies bundled in the Android app.
- Regression tests and a CI workflow that runs the validation suites before the Android debug build.

## Final checks run in this environment

| Check | Result |
|---|---:|
| MCP/Python unit tests | 24/24 passed |
| Pure-Java core regression tests | 390/390 passed |
| Python compile checks | Passed |
| Bash syntax checks | Passed |
| Bundled asset parity (4 files) | Passed |

## Android APK build status

The Android APK was **not built in this environment**. The Gradle wrapper attempted to download Gradle 8.9 from `services.gradle.org`, but DNS/network access was unavailable (`UnknownHostException`). No Android SDK installation was detected either. This is an environment/toolchain blocker; it is not evidence that the Android app compiles successfully or unsuccessfully.

Build on a network-enabled machine with JDK 17+ and Android SDK platform 35/build tools installed:

```bash
./gradlew --no-daemon :app:assembleDebug
```

Expected output:

```text
app/build/outputs/apk/debug/app-debug.apk
```

The repository CI workflow also performs the Python, shell, asset-parity and pure-Java checks before invoking the Android Gradle build. A real-device Termux/MCP/Blender smoke test remains necessary after installation.

## Important permissions note

The Termux MCP server listens on localhost. Shell/build tools remain disabled until the owner explicitly enables Full Control in Termux with `cta enable-full-control`. This does not grant Android root or bypass Android permissions. Keep the development signing keystore private; it is included because this project uses it to sign test builds consistently for in-place updates.
