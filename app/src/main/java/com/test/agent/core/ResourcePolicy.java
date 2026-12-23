package com.test.agent.core;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Deterministic low-battery guard for operations that may install packages,
 * download large dependencies, clone repositories or compile projects.
 * Safe source editing and inspection are deliberately not blocked.
 */
public final class ResourcePolicy {
    private static final Pattern HEAVY = Pattern.compile(
            "(?s).*(?:\\bpkg\\s+(?:install|update|upgrade)\\b"
                    + "|\\bapt(?:-get)?\\s+(?:install|update|upgrade)\\b"
                    + "|\\bpip3?\\s+install\\b"
                    + "|\\b(?:npm|pnpm|yarn)\\s+(?:install|ci)\\b"
                    + "|\\bnpm\\s+run\\s+build\\b"
                    + "|\\bgit\\s+clone\\b|\\b(?:curl|wget)\\b"
                    + "|\\b(?:gradle|gradlew)\\b.*\\b(?:assemble[A-Za-z0-9_]*|bundle[A-Za-z0-9_]*|build)\\b"
                    + "|\\bcmake\\s+--build\\b|\\bcargo\\s+build\\b|\\bmake\\s+-j\\b"
                    + "|\\bcta\\s+build\\b|\\bmkapk\\.sh\\b|\\bsdkmanager\\b"
                    + "|\\baapt2\\s+(?:compile|link)\\b|\\bd8\\s+--|\\bzipalign\\s+|\\bapksigner\\s+sign\\b).*",
            Pattern.CASE_INSENSITIVE);

    private ResourcePolicy() { }

    public static boolean isResourceIntensiveAction(String toolName, String command) {
        if (!"shell_exec".equals(toolName) && !"start_background_job".equals(toolName)) return false;
        return command != null && HEAVY.matcher(command.toLowerCase(Locale.ROOT)).matches();
    }

    public static boolean shouldPause(boolean lowBatteryNonCharging, String toolName, String command) {
        return lowBatteryNonCharging && isResourceIntensiveAction(toolName, command);
    }
}
