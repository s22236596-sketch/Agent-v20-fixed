# Agent v19 — Termux MCP (Hinglish guide)

Ye folder Agent v19 Android app ke liye ek **single local Termux MCP server** deta hai. Server sirf `127.0.0.1:8765` par listen karta hai; remote tunnel default mein install/start nahi hota.

## Agent app se setup

1. Agent v19 app mein MCP setup action chalao.
2. App jo setup command clipboard par copy kare, use Termux mein paste karke Enter dabao.
3. Termux `cta start` se local server start karega. App connection check karegi.
4. Read-only discovery aur file-reading tools available honge. Shell/build/package tools default mein OFF rahenge.
5. Full Termux shell ki zaroorat ho tabhi Termux mein `cta enable-full-control` chalao. Agent app mein MCP tools refresh/reconnect karo. Iske baad local Termux MCP ke normal requested file/shell/build steps automatically chal sakte hain; har command par alag approval nahi maanga jayega.

## ZIP se manual setup

Termux mein repository ZIP extract karke:

```bash
cd termux-mcp
bash install.sh
```

Installer Python sirf tab install karta hai jab absent ho. Ye v19 server, `cta`, APK helper, Blender bridge aur docs install karta hai. Installer Full Control ke liye local confirmation maangta hai.

## Useful commands

```bash
cta start
cta status
cta access-status
cta enable-full-control
cta disable-full-control
cta build ~/projects/my-java-calculator
cta keep-awake on       # Sirf long foreground build ke dauran, optional
cta keep-awake off
cta token
cta blender-token
cta logs
cta stop
```

`cta build <project-directory>` Android build helper chalata hai. Pehle existing Gradle wrapper/project use hota hai. Agar multiple Gradle APK outputs milen, exact relative path second argument mein do; helper random variant deliver nahi karega. Lightweight fallback sirf Java Activity ke liye hai; Kotlin, Compose, AndroidX ya dependency-heavy apps ke liye Gradle chahiye. Gradle path Termux ke native `aapt2` ko `android.aapt2FromMavenOverride` ke through use karta hai, kyunki Android SDK ke Maven se aaye glibc binaries Bionic par execute nahi hote. Iske liye `ANDROID_HOME`/`ANDROID_SDK_ROOT` ya project `local.properties` mein real SDK root hona chahiye aur project ke exact `compileSdk` ka `platforms/android-N/android.jar` installed hona chahiye. Lightweight Java path existing SDK platform jar reuse karta hai; agar jar nahi milta aur device Termux hai, to sirf Google ka official Android API 35 platform archive download karta hai, published SHA-1 verify karta hai aur archive se keval `android.jar` rakhta hai. Linux SDK command-line tools/NDK indiscriminately install nahi hote. Existing file par `write_file` default overwrite nahi karega; pehle inspect karke explicit `overwrite=true` dena zaroori hai.

## Agent ka automatic workflow

Har prompt mein `APK`, `build`, `download`, `GitHub clone` ya `Blender install` likhna zaroori nahi. GoalResolver intent aur active conversation se deliverable samajhta hai. Pehle `phone_status`, phir project/workspace inspection hota hai. Chhote local models ke context ko bachane ke liye tools stage ke hisaab se dikhte hain: pehle read/list/search, inspection ke baad write/shell, background job start hone ke baad uska status/logs, aur build finish hone ke baad APK verification. Agent executor hidden tool alias ko bhi reject karta hai.

Android project ke liye existing Gradle/Kotlin project preserve hota hai; lightweight builder sirf nayi dependency-free Java app ke liye hai. Blender, GitHub clone, SDK ya packages tabhi aate hain jab actual goal ko zaroorat ho aur preflight mein missing milen.

## Tool groups

- **Discovery:** `phone_status` — device architecture, storage, toolchain, SDK path, shared storage, Full Control aur Blender bridge.
- **Files:** `list_directory`, `read_file`, `write_file`, `search_files` — Termux home aur shared storage tak.
- **Jobs:** `job_status`, `job_logs`; Full Control ON hone par `start_background_job`, `stop_job`.
- **Build:** `verify_apk` — APK ZIP/manifest/DEX aur signature status alag-alag.
- **Shell:** Full Control ON hone par `shell_exec`, `start_background_job`.
- **Blender:** `blender_status`, `blender_run_python` — sirf apne trusted Blender process mein authenticated localhost bridge ke through.

## Blender bridge

App/installer bridge file ko yahan install karta hai:

```text
~/.claude-termux-agent/blender/termux_ai_bridge.py
```

Is file ko apne Blender build mein add-on ke roop mein install/enable karo (sirf Text Editor mein run karna kaafi nahi, kyunki private token Add-on Preferences mein store hota hai). Blender UI mein Edit → Preferences → Add-ons → Termux AI Local Bridge kholkar `cta blender-token` se mila token set karo. Phir 3D View → Sidebar → Termux AI panel se Start Bridge dabao. Token `.blend` scene ke andar save nahi hota; `blender_status` connection verify karega.

Blender app/add-on support Android build ke hisaab se vary kar sakta hai. Termux MCP server chalna Blender bridge ke available hone ki guarantee nahi hai.

## Security

- Full Control ka matlab sirf Termux app ke apne Android UID/permissions ke andar shell commands hai; root nahi. Sirf settings file ka real JSON boolean `true` shell tools enable karta hai; string `"false"` ya number `1` nahi.
- Shell/build tools OFF by default hain. Local `cta enable-full-control` se explicitly enable karo. Enable hone ke baad normal requested Termux steps autonomous hain; destructive actions aur overwrite Agent app mein approval maangte hain.
- MCP bearer token aur Blender token alag hain; dono ko private rakho. File, shell aur job output mein common token/password/API-key patterns, JSON/YAML secret fields, credential URLs aur Bearer/Basic Authorization headers redact hote hain.
- Server localhost-only hai. Cloudflare tunnel ya koi remote tunnel setup mein automatically install/start nahi hota.
- Kisi remote tunnel ko jaan-boojhkar start karne se powerful shell endpoint remote network path par expose ho sakta hai. Bearer authentication disable mat karo.
- Remote MCP ke liye HTTPS required hai; HTTP sirf local loopback Termux server ke liye allowed hai. Redirect same origin tak limited hai.
- 15% ya usse kam battery aur charging off hone par app heavy install/download/clone/build rok deti hai; safe source preparation kar sakti hai.
- `cta start` wake lock automatically nahi leta. Long foreground build ke liye zaroorat par `cta keep-awake on` use karo, phir `cta keep-awake off`.
- Android permission dialogs, background limits aur shared-storage approval ko bypass nahi kiya ja sakta.

Detailed policy: `docs/SECURITY.md`.
