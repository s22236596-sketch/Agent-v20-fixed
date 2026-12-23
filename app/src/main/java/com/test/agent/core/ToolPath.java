package com.test.agent.core;

/** Repairs the paths small models commonly send to the Termux file tools. */
public final class ToolPath {
    private ToolPath() { }

    /** listing: list_directory/search_files, where "/" or "" can only mean "start at home". */
    public static String fix(String raw, boolean listing) {
        String p = raw == null ? "" : raw.trim();
        if (listing && (p.isEmpty() || p.equals("/") || p.equals(".") || p.equals("./"))) return "~";
        // The server expands "~" but not shell variables.
        return p.replaceFirst("^(\\$HOME|\\$\\{HOME\\})(?=/|$)", "~");
    }
}
