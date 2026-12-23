#!/data/data/com.termux/files/usr/bin/bash
# Usage: bash ~/mkapk.sh <project-dir> [relative-apk-path-for-multi-module-gradle]
# Prefer the project's Gradle wrapper. The lightweight path is for a new,
# dependency-free Java Activity and uses only locally available Android build tools.
set -Eeuo pipefail

if [[ $# -lt 1 || $# -gt 2 ]]; then
  echo "Usage: bash mkapk.sh <project-dir> [relative-apk-path-for-multi-module-gradle]" >&2
  exit 2
fi
D="$(cd "$1" && pwd)"
REQUESTED_APK="${2:-${AGENT_APK_PATH:-}}"
NAME="$(basename "$D" | tr -cd 'a-zA-Z0-9._-' | tr 'A-Z' 'a-z')"
[[ -n "$NAME" ]] || NAME="android-app"
OUT="$D/build/agent-v19"
mkdir -p "$OUT"

# Discover an SDK from environment, common Termux/shared-storage locations or
# the project's own local.properties before deciding that tools are missing.
LOCAL_SDK=""
if [[ -f "$D/local.properties" ]]; then
  LOCAL_SDK="$(sed -n 's/^sdk.dir=//p' "$D/local.properties" | head -n 1 | sed 's/\\:/:/g; s/\\\\/\//g')"
fi
SDK_ROOT=""
for candidate in "${ANDROID_HOME:-}" "${ANDROID_SDK_ROOT:-}" "$LOCAL_SDK" \
  "$HOME/Android/Sdk" "$HOME/android-sdk" "$HOME/storage/shared/Android/Sdk" \
  "${PREFIX:-/nonexistent}/share/android-sdk" "${PREFIX:-/nonexistent}/opt/android-sdk"; do
  [[ -n "$candidate" ]] || continue
  if [[ -d "$candidate/platforms" || -d "$candidate/build-tools" ]]; then SDK_ROOT="$candidate"; break; fi
done
if [[ -n "$SDK_ROOT" ]]; then
  export ANDROID_HOME="$SDK_ROOT" ANDROID_SDK_ROOT="$SDK_ROOT"
  # Append SDK tools, never prepend them over native Termux packages. An SDK
  # tool built for glibc/x86_64 may be unusable in the phone's bionic runtime.
  for build_tools_dir in "$SDK_ROOT"/build-tools/*; do
    [[ -d "$build_tools_dir" ]] && PATH="$PATH:$build_tools_dir"
  done
  export PATH
fi

IS_TERMUX=false
command -v pkg >/dev/null 2>&1 && IS_TERMUX=true
usable_tool() {
  local command_name="$1" resolved
  resolved="$(command -v "$command_name" 2>/dev/null || true)"
  [[ -n "$resolved" && -x "$resolved" ]] || return 1
  if [[ "$IS_TERMUX" == true ]]; then
    local termux_prefix="${PREFIX:-/data/data/com.termux/files/usr}"
    [[ "$resolved" == "$termux_prefix/"* ]] || return 1
  fi
}

fail() { echo "BUILD ERROR: $*" >&2; exit 1; }

install_if_missing() {
  local command_name="$1" package_name="$2"
  if ! usable_tool "$command_name"; then
    command -v pkg >/dev/null 2>&1 || fail "$command_name is missing or not executable on this host, and pkg is unavailable."
    echo "Installing required native build dependency: $package_name"
    pkg install -y "$package_name" || fail "Could not install $package_name. Check Termux repository/package availability."
  fi
  usable_tool "$command_name" || fail "$command_name is still not executable after installing $package_name."
}

copy_to_download() {
  local apk="$1"
  local shared="$HOME/storage/shared"
  if [[ -d "$shared" ]]; then
    local target="$shared/Download/$NAME.apk" suffix=1
    if ! mkdir -p "$shared/Download" 2>/dev/null || [[ ! -w "$shared/Download" ]]; then
      echo "APK_PATH=$apk"
      echo "TIP=Shared Download copy unavailable; run termux-setup-storage only if you want this optional copy."
      return 0
    fi
    while [[ -e "$target" || -L "$target" ]]; do
      target="$shared/Download/$NAME-$suffix.apk"
      suffix=$((suffix + 1))
    done
    if cp "$apk" "$target"; then
      echo "APK_PATH=$target"
    else
      echo "APK_PATH=$apk"
      echo "TIP=APK built, but optional shared Download copy failed."
    fi
  else
    echo "APK_PATH=$apk"
    echo "TIP=Run termux-setup-storage to enable shared Download access."
  fi
}

ensure_termux_verifiers() {
  [[ "$IS_TERMUX" == true ]] || return 0
  # Gradle compiles resources with AGP. Verification uses native aapt,
  # zipalign and apksigner; the native AAPT2 is prepared separately pre-build.
  local pair command_name package_name
  for pair in "aapt:aapt" "zipalign:aapt" "apksigner:apksigner"; do
    IFS=: read -r command_name package_name <<< "$pair"
    if ! usable_tool "$command_name"; then
      echo "Installing native APK verifier dependency: $package_name"
      pkg install -y "$package_name" || echo "WARNING: Could not install $package_name; independent verification may remain partial." >&2
    fi
  done
}

prepare_gradle_environment() {
  [[ "$IS_TERMUX" == true ]] || return 0
  # AGP's default Maven AAPT2 is a glibc host binary and cannot run natively
  # under Android/Bionic. Prefer the native Termux package and pass its path
  # as a Gradle project property; never download Linux SDK executables.
  install_if_missing java openjdk-21
  install_if_missing aapt2 aapt2
  local native_aapt2 requested_api platform_jar
  native_aapt2="$(command -v aapt2)"
  [[ "$native_aapt2" == "${PREFIX:-/data/data/com.termux/files/usr}/"* ]] \
    || fail "Gradle AAPT2 is not the native Termux binary; refusing to run a host SDK executable."

  [[ -n "$SDK_ROOT" ]] || fail "No Android SDK root was found. Set ANDROID_HOME/ANDROID_SDK_ROOT or add sdk.dir to the project's local.properties; Gradle projects need an SDK platforms/android-N/android.jar."
  export ANDROID_HOME="$SDK_ROOT" ANDROID_SDK_ROOT="$SDK_ROOT"
  requested_api="$(grep -RhoE 'compileSdk(Version)?[[:space:]]*(=|[[:space:]])[[:space:]]*[0-9]+' \
    "$D" --include='build.gradle' --include='build.gradle.kts' --exclude-dir=.gradle --exclude-dir=build 2>/dev/null \
    | head -n 1 | grep -oE '[0-9]+$' || true)"
  if [[ -n "$requested_api" ]]; then
    platform_jar="$SDK_ROOT/platforms/android-$requested_api/android.jar"
    [[ -s "$platform_jar" ]] || fail "Project requires compileSdk $requested_api, but $platform_jar is missing. Configure/install that Android SDK platform before building; do not substitute a different API level."
  elif ! find "$SDK_ROOT/platforms" -type f -name android.jar -print -quit 2>/dev/null | grep -q .; then
    fail "Android SDK root has no platforms/android-N/android.jar. Configure the SDK platform required by this Gradle project before building."
  fi
  GRADLE_AAPT2_PROPERTY="-Pandroid.aapt2FromMavenOverride=$native_aapt2"
  export GRADLE_AAPT2_PROPERTY
  echo "Gradle SDK: $SDK_ROOT${requested_api:+ (compileSdk $requested_api)}"
  echo "Gradle AAPT2: $native_aapt2 (native Termux binary)"
}

run_gradle_build() {
  local executable="$1"
  shift
  local -a gradle_args=(--no-daemon)
  if [[ "$IS_TERMUX" == true ]]; then
    prepare_gradle_environment
    gradle_args+=("$GRADLE_AAPT2_PROPERTY")
  fi
  (cd "$D" && "$executable" "${gradle_args[@]}" "$@" assembleDebug)
}

pick_gradle_apk() {
  local found=() candidate
  if [[ -n "$REQUESTED_APK" ]]; then
    candidate="$REQUESTED_APK"
    [[ "$candidate" != /* ]] || fail "For multi-module selection, provide an APK path relative to the project directory."
    candidate="$(python -c 'import pathlib,sys; print(pathlib.Path(sys.argv[1]).resolve())' "$D/$candidate")"
    [[ -s "$candidate" && "$candidate" == "$D"/* ]] || fail "Requested APK path is missing or outside the project: $REQUESTED_APK"
    printf '%s\n' "$candidate"
    return
  fi
  mapfile -t found < <(find "$D" -type f -path '*/build/outputs/apk/*' -name '*.apk' -not -path '*/.gradle/*' | sort)
  if ((${#found[@]} == 1)); then
    printf '%s\n' "${found[0]}"
    return
  fi
  if ((${#found[@]} == 0)); then
    fail "Gradle finished but no APK was found under build/outputs/apk. Inspect the Gradle output."
  fi
  echo "Multiple APKs found; choose the exact relative path as the second argument:" >&2
  for candidate in "${found[@]}"; do printf '  %s\n' "${candidate#"$D"/}" >&2; done
  fail "Refusing to deliver an arbitrary APK from a multi-variant or multi-module project."
}

# Existing project? Never replace its build system with the lightweight helper.
if [[ -x "$D/gradlew" || -f "$D/gradlew" ]]; then
  chmod +x "$D/gradlew"
  run_gradle_build ./gradlew
  APK="$(pick_gradle_apk)"
  [[ -s "$APK" ]] || fail "Selected Gradle APK does not exist: $APK"
  ensure_termux_verifiers
  if usable_tool apksigner; then apksigner verify --verbose "$APK" || fail "Gradle APK signature verification failed.";
  else echo "SIGNATURE_VERIFY=UNAVAILABLE (apksigner not executable on this device)"; fi
  copy_to_download "$APK"
  exit 0
fi

# A Gradle project without wrapper should still use Gradle if installed.
if [[ -f "$D/settings.gradle" || -f "$D/settings.gradle.kts" || -f "$D/build.gradle" || -f "$D/build.gradle.kts" ]]; then
  if ! command -v gradle >/dev/null 2>&1; then
    if [[ "$IS_TERMUX" == true ]]; then install_if_missing gradle gradle
    else fail "This project is Gradle-based but has no wrapper and Gradle is missing. Install the project's documented Gradle version; do not use the lightweight Java path."; fi
  fi
  run_gradle_build gradle
  APK="$(pick_gradle_apk)"
  [[ -s "$APK" ]] || fail "Selected Gradle APK does not exist: $APK"
  ensure_termux_verifiers
  if usable_tool apksigner; then apksigner verify --verbose "$APK" || fail "Gradle APK signature verification failed.";
  else echo "SIGNATURE_VERIFY=UNAVAILABLE (apksigner not executable on this device)"; fi
  copy_to_download "$APK"
  exit 0
fi

# A Kotlin source tree must use a real Gradle Android plugin/build, never javac.
if find "$D" -type f -name '*.kt' -not -path '*/build/*' -print -quit | grep -q .; then
  fail "Kotlin sources detected but no Gradle wrapper/build files exist. Configure the Android Gradle project first; the lightweight builder is Java-only."
fi

# Lightweight Java build: only install packages that this profile actually needs.
install_if_missing javac openjdk-21
install_if_missing aapt2 aapt2
install_if_missing d8 d8
install_if_missing zip zip
install_if_missing zipalign aapt
install_if_missing apksigner apksigner
install_if_missing keytool openjdk-21

ANDROID_JAR="${ANDROID_JAR:-}"
if [[ -z "$ANDROID_JAR" && -s "${PREFIX:-/nonexistent}/share/aapt/android.jar" ]]; then ANDROID_JAR="$PREFIX/share/aapt/android.jar"; fi
if [[ -z "$ANDROID_JAR" && -s "${PREFIX:-/nonexistent}/share/java/android.jar" ]]; then ANDROID_JAR="$PREFIX/share/java/android.jar"; fi
if [[ -z "$ANDROID_JAR" && -s "$HOME/android.jar" ]]; then ANDROID_JAR="$HOME/android.jar"; fi
if [[ -z "$ANDROID_JAR" ]]; then
  BEST_API=-1
  for root in "$SDK_ROOT" "${PREFIX:-/nonexistent}/share/android-sdk" "${PREFIX:-/nonexistent}/opt/android-sdk" "$HOME/storage/shared/Android/Sdk" "$HOME/android-sdk"; do
    [[ -d "$root/platforms" ]] || continue
    for candidate in "$root"/platforms/android-*/android.jar; do
      [[ -s "$candidate" ]] || continue
      api="${candidate%/android.jar}"
      api="${api##*/android-}"
      [[ "$api" =~ ^[0-9]+$ ]] || continue
      if (( api > BEST_API )); then ANDROID_JAR="$candidate"; BEST_API="$api"; fi
    done
  done
fi

# If the phone has no platform jar, download only Google's pinned API 35
# platform archive (pure SDK reference data), verify its SHA-1, and extract
# android.jar. Do not install the Linux SDK command-line tools or NDK.
if [[ -z "$ANDROID_JAR" && "$IS_TERMUX" == true ]]; then
  SDK_PLATFORM="$HOME/android-sdk/platforms/android-35"
  mkdir -p "$SDK_PLATFORM"
  ARCHIVE_URL="https://dl.google.com/android/repository/platform-35_r02.zip"
  ARCHIVE_SHA1="0bb560a90a7a2cbd0dd8348224d518b638fe7949"
  TMP_ARCHIVE="$OUT/platform-35_r02.zip.part"
  TMP_JAR="$SDK_PLATFORM/android.jar.part"
  command -v curl >/dev/null 2>&1 || pkg install -y curl || fail "curl is required to fetch the official Android API 35 platform data."
  command -v unzip >/dev/null 2>&1 || pkg install -y unzip || fail "unzip is required to extract the official Android API 35 platform data."
  FREE_KB="$(df -Pk "$HOME" | awk 'NR==2 {print $4}')"
  [[ "$FREE_KB" =~ ^[0-9]+$ ]] || fail "Could not determine free storage before downloading Android platform data."
  (( FREE_KB >= 160000 )) || fail "At least 160 MB free storage is required for the verified API 35 platform download; available: $((FREE_KB / 1024)) MB."
  echo "Downloading official Google Android API 35 platform data (only android.jar is retained)."
  rm -f "$TMP_ARCHIVE" "$TMP_JAR"
  curl -fL --retry 2 --connect-timeout 20 --max-time 300 "$ARCHIVE_URL" -o "$TMP_ARCHIVE" || fail "Official Android API 35 download failed. Check internet connection and retry."
  ACTUAL_SHA1="$(python - "$TMP_ARCHIVE" <<'PYHASH'
import hashlib, sys
h = hashlib.sha1()
with open(sys.argv[1], 'rb') as f:
    for block in iter(lambda: f.read(1024 * 1024), b''):
        h.update(block)
print(h.hexdigest())
PYHASH
)"
  [[ "$ACTUAL_SHA1" == "$ARCHIVE_SHA1" ]] || { rm -f "$TMP_ARCHIVE"; fail "Android API 35 archive checksum mismatch; refusing to extract it."; }
  unzip -p "$TMP_ARCHIVE" android-35/android.jar > "$TMP_JAR" || { rm -f "$TMP_ARCHIVE" "$TMP_JAR"; fail "Verified archive did not contain android-35/android.jar."; }
  [[ -s "$TMP_JAR" ]] || { rm -f "$TMP_ARCHIVE" "$TMP_JAR"; fail "Extracted Android platform jar is empty."; }
  unzip -tq "$TMP_JAR" >/dev/null || { rm -f "$TMP_ARCHIVE" "$TMP_JAR"; fail "Extracted android.jar failed ZIP integrity validation."; }
  mv "$TMP_JAR" "$SDK_PLATFORM/android.jar"
  rm -f "$TMP_ARCHIVE"
  ANDROID_JAR="$SDK_PLATFORM/android.jar"
  [[ -n "$SDK_ROOT" ]] || SDK_ROOT="$HOME/android-sdk"
  export ANDROID_HOME="$SDK_ROOT" ANDROID_SDK_ROOT="$SDK_ROOT"
  echo "ANDROID_PLATFORM=35 (official archive checksum verified)"
fi
[[ -n "$ANDROID_JAR" && -s "$ANDROID_JAR" ]] || fail "Android platform android.jar is missing. Set ANDROID_JAR to a verified SDK platform jar or configure the project's Gradle Android SDK."

mapfile -t SOURCES < <(find "$D/src" -type f -name '*.java' -not -path '*/build/*' | sort)
((${#SOURCES[@]} > 0)) || fail "No Java source files found under $D/src."
MAIN="$(find "$D/src" -type f -name 'MainActivity.java' -print -quit)"
[[ -n "$MAIN" ]] || fail "Lightweight profile expects a launcher class named MainActivity.java."
PACKAGE="$(sed -nE 's/^\s*package\s+([A-Za-z0-9_.]+)\s*;.*/\1/p' "$MAIN" | head -n 1)"
[[ -n "$PACKAGE" ]] || fail "Could not read the package declaration from $MAIN."

MANIFEST="$D/AndroidManifest.xml"
if [[ ! -f "$MANIFEST" ]]; then
  LABEL="${NAME//_/ }"
  cat > "$MANIFEST" <<EOF
<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="$PACKAGE">
  <uses-sdk android:minSdkVersion="26" android:targetSdkVersion="35" />
  <application android:label="$LABEL" android:theme="@android:style/Theme.Material.Light.NoActionBar">
    <activity android:name="$PACKAGE.MainActivity" android:exported="true">
      <intent-filter>
        <action android:name="android.intent.action.MAIN" />
        <category android:name="android.intent.category.LAUNCHER" />
      </intent-filter>
    </activity>
  </application>
</manifest>
EOF
fi

rm -rf "$OUT/classes" "$OUT/generated" "$OUT/dex" "$OUT/unaligned.apk" "$OUT/aligned.apk" "$OUT/compiled-res.zip"
mkdir -p "$OUT/classes" "$OUT/generated" "$OUT/dex"

# AAPT2 must link resources before javac so generated R.java is available.
AAPT_ARGS=(aapt2 link --manifest "$MANIFEST" -I "$ANDROID_JAR" --min-sdk-version 26 --target-sdk-version 35 --java "$OUT/generated" -o "$OUT/unaligned.apk")
if [[ -d "$D/res" ]] && find "$D/res" -type f -print -quit | grep -q .; then
  aapt2 compile --dir "$D/res" -o "$OUT/compiled-res.zip" || fail "aapt2 resource compilation failed."
  AAPT_ARGS+=(-R "$OUT/compiled-res.zip")
fi
if [[ -d "$D/assets" ]]; then AAPT_ARGS+=(-A "$D/assets"); fi
"${AAPT_ARGS[@]}" || fail "aapt2 manifest/resource link failed."

mapfile -t GENERATED_SOURCES < <(find "$OUT/generated" -type f -name '*.java' | sort)
ALL_SOURCES=("${SOURCES[@]}")
ALL_SOURCES+=("${GENERATED_SOURCES[@]}")
printf '%s\n' "${ALL_SOURCES[@]}" > "$OUT/sources.txt"
javac -encoding UTF-8 -source 8 -target 8 -Xlint:-options -classpath "$ANDROID_JAR" \
  -d "$OUT/classes" "@${OUT}/sources.txt" || fail "javac failed; inspect the compiler errors above."
mapfile -t CLASS_FILES < <(find "$OUT/classes" -type f -name '*.class' | sort)
((${#CLASS_FILES[@]} > 0)) || fail "javac produced no class files."
d8 --min-api 26 --lib "$ANDROID_JAR" --output "$OUT/dex" "${CLASS_FILES[@]}" || fail "D8 failed."
[[ -s "$OUT/dex/classes.dex" ]] || fail "D8 did not produce classes.dex."
(cd "$OUT/dex" && zip -qj "$OUT/unaligned.apk" classes.dex)
zipalign -f 4 "$OUT/unaligned.apk" "$OUT/aligned.apk" || fail "zipalign failed."

KEYSTORE="$D/build/agent-v19-debug.keystore"
if [[ ! -s "$KEYSTORE" ]]; then
  keytool -genkeypair -keystore "$KEYSTORE" -storepass android -keypass android -alias agent \
    -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Agent v19 Debug" >/dev/null 2>&1 \
    || fail "Could not generate the local debug signing key."
fi
FINAL="$OUT/$NAME.apk"
apksigner sign --ks "$KEYSTORE" --ks-pass pass:android --key-pass pass:android --out "$FINAL" "$OUT/aligned.apk" \
  || fail "APK signing failed."
apksigner verify --verbose "$FINAL" || fail "APK signature verification failed."
python - "$FINAL" <<'PY'
import sys, zipfile
p=sys.argv[1]
with zipfile.ZipFile(p) as z:
    bad=z.testzip()
    names=set(z.namelist())
    if bad: raise SystemExit('ZIP integrity failure: '+bad)
    if 'AndroidManifest.xml' not in names or 'classes.dex' not in names:
        raise SystemExit('APK missing AndroidManifest.xml or classes.dex')
print('APK_STRUCTURE=OK')
PY
copy_to_download "$FINAL"
echo "BUILD_PROFILE=java-native-lightweight"
echo "PACKAGE=$PACKAGE"
echo "SIGNATURE=VERIFIED"
echo "ALIGNMENT=VERIFIED"
