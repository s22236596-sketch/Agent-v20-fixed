package com.test.agent.core;

/**
 * Turn-by-turn MCP tool exposure. The model only sees tools that are safe and
 * useful at the current workflow stage; the executor must enforce this same
 * allow-list even if the model invents an alias.
 */
public final class ToolExposurePolicy {
    private ToolExposurePolicy() { }

    public static boolean exposed(GoalResolver.Kind kind, String name, int actionsAttempted,
                                  boolean hasKnownJobs, boolean hasPendingJobs,
                                  boolean buildAttempted, boolean explicitApkVerification,
                                  boolean blenderReady) {
        if (kind == null || name == null || kind == GoalResolver.Kind.CHAT) return false;
        if ("phone_status".equals(name)) return false; // already run as deterministic preflight

        if ("list_directory".equals(name) || "read_file".equals(name)
                || "search_files".equals(name)) return true;
        if ("write_file".equals(name)) return actionsAttempted >= 1;
        if ("delete_path".equals(name)) return kind == GoalResolver.Kind.TERMUX_TASK;

        boolean android = kind == GoalResolver.Kind.ANDROID_APP || kind == GoalResolver.Kind.ANDROID_BUILD;
        if ("verify_apk".equals(name)) {
            return android && (explicitApkVerification || (buildAttempted && !hasPendingJobs));
        }
        if ("job_status".equals(name) || "job_logs".equals(name)) return hasKnownJobs;
        if ("stop_job".equals(name)) return hasPendingJobs;

        if (name.startsWith("blender_")) {
            if (kind != GoalResolver.Kind.BLENDER_3D) return false;
            return "blender_status".equals(name) || ("blender_run_python".equals(name) && blenderReady);
        }

        if ("shell_exec".equals(name) || "start_background_job".equals(name)) {
            // A direct Termux operation may execute after phone_status preflight.
            // Project tasks must inspect the workspace before shell/build operations.
            return kind == GoalResolver.Kind.TERMUX_TASK || actionsAttempted >= 1;
        }
        return false;
    }
}
