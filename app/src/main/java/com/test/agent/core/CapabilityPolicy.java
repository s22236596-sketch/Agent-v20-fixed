package com.test.agent.core;

import java.util.Collections;
import java.util.Set;

/**
 * Deterministic task-aware MCP capability filtering. Small local models should
 * see the tools that can advance the active task, not an undifferentiated dump.
 */
public final class CapabilityPolicy {
    private CapabilityPolicy() { }

    public static boolean relevant(GoalResolver.Kind kind, String name, Set<String> capabilities) {
        if (kind == null || name == null || kind == GoalResolver.Kind.CHAT) return false;
        Set<String> caps = capabilities == null ? Collections.<String>emptySet() : capabilities;

        // Backward-compatible specialist tool names remain useful even when
        // older servers do not publish x-agent-capabilities metadata.
        if ("phone_status".equals(name)) return true;
        if (name.startsWith("blender_")) return kind == GoalResolver.Kind.BLENDER_3D;
        if ("verify_apk".equals(name)) return isAndroid(kind);
        if ("delete_path".equals(name)) return kind == GoalResolver.Kind.TERMUX_TASK;

        if (!caps.isEmpty()) {
            if (hasAny(caps, "universal", "general", "discovery", "filesystem", "filesystem_write",
                    "shell", "termux", "process", "background_jobs")) return true;
            if (caps.contains("android_build")) return isAndroid(kind);
            if (caps.contains("blender")) return kind == GoalResolver.Kind.BLENDER_3D;
            if (hasAny(caps, "git", "repository")) return kind == GoalResolver.Kind.GIT_PROJECT;
            if (caps.contains("python")) return kind == GoalResolver.Kind.PYTHON_PROJECT
                    || kind == GoalResolver.Kind.CODE_ARTIFACT;
            if (caps.contains("code")) return kind == GoalResolver.Kind.CODE_ARTIFACT
                    || kind == GoalResolver.Kind.PYTHON_PROJECT || isAndroid(kind);
            return false;
        }

        // Known core tools from early MCP servers had no metadata tags.
        return "list_directory".equals(name) || "read_file".equals(name) || "write_file".equals(name)
                || "search_files".equals(name) || "shell_exec".equals(name)
                || "start_background_job".equals(name) || "job_status".equals(name)
                || "job_logs".equals(name) || "stop_job".equals(name);
    }

    private static boolean isAndroid(GoalResolver.Kind kind) {
        return kind == GoalResolver.Kind.ANDROID_APP || kind == GoalResolver.Kind.ANDROID_BUILD;
    }

    private static boolean hasAny(Set<String> values, String... choices) {
        for (String choice : choices) if (values.contains(choice)) return true;
        return false;
    }
}
