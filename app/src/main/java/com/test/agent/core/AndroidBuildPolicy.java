package com.test.agent.core;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Recognizes real Android build invocations and distinguishes harmless tool
 * inspection from commands that may mutate an Android project or APK.
 */
public final class AndroidBuildPolicy {
    private static final Pattern BUILD = Pattern.compile(
            "(?is)(?:^|[;&|\\n]\\s*)(?:\\S*/)?gradlew?\\b.*\\b(?:assemble[A-Za-z0-9_]*|bundle[A-Za-z0-9_]*|build)\\b"
                    + "|(?:^|[;&|\\n]\\s*)cta\\s+build\\b"
                    + "|(?:^|[;&|\\n]\\s*)(?:bash\\s+)?(?:\\S*/)?mkapk\\.sh\\b"
                    + "|(?:^|[;&|\\n]\\s*)(?:\\S*/)?aapt2\\s+link\\b"
                    + "|(?:^|[;&|\\n]\\s*)(?:\\S*/)?d8\\s+"
                    + "|(?:^|[;&|\\n]\\s*)(?:\\S*/)?zipalign\\s+"
                    + "|(?:^|[;&|\\n]\\s*)(?:\\S*/)?apksigner\\s+sign\\b");

    private static final Pattern READ_ONLY_COMMAND = Pattern.compile(
            "(?is)^(?:cd\\s+[^;&|]+|pwd|ls|find|grep|rg|cat|head|tail|stat|file|du|df|which|whereis|"
                    + "command\\s+-v|java\\s+(?:-version|--version)|javac\\s+(?:-version|--version)|"
                    + "gradle[w]?\\s+(?:-version|--version)|aapt2\\s+(?:--version|version)|"
                    + "git\\s+(?:status|log|show|diff|branch)|unzip\\s+(?:-l|-t)|zipinfo|"
                    + "sha256sum|sha1sum|md5sum|free|uname|getprop|id|whoami|env|printenv|echo|printf|"
                    + "sort|wc)(?:\\s+.*)?$");

    private AndroidBuildPolicy() { }

    public static boolean isBuildCommand(String command) {
        return command != null && BUILD.matcher(command.trim()).find();
    }

    /** A deliberately small allow-list: unknown shell commands count as mutations. */
    public static boolean isReadOnlyInspection(String command) {
        if (command == null || command.trim().isEmpty()) return false;
        String normalized = command.trim().toLowerCase(Locale.ROOT);
        if (normalized.contains(">") || normalized.contains("<") || normalized.contains("`")
                || normalized.contains("$(") || normalized.contains("${")) return false;
        String[] segments = normalized.split("&&|\\|\\||[;|\\n]", -1);
        for (String raw : segments) {
            String segment = raw.trim();
            if (segment.isEmpty()) continue;
            if (!READ_ONLY_COMMAND.matcher(segment).matches()) return false;
            // `find -delete` and `find -exec` are not inspection operations.
            if (segment.matches("(?s).*\\bfind\\b.*(?:-delete|-exec(?:dir)?|-fprint|\\|\\s*sh).*")) return false;
            // Only the explicit read-only sed form is allowed; the general sed
            // command is not in the command allow-list.
        }
        return true;
    }

    public static boolean invalidatesBuildAttempt(String command) {
        return command != null && !command.trim().isEmpty()
                && !isBuildCommand(command) && !isReadOnlyInspection(command);
    }
}
