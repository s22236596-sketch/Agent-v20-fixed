package com.test.agent.core;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** "FILE: path" followed by a fenced block. No JSON escaping, which small models cannot do for whole files. */
public final class FileBlocks {
    private static final Pattern BLOCK = Pattern.compile(
            "(?m)^[ \\t*#`]*FILE:[ \\t*`]*([^\\n`*]+?)[ \\t*`]*\\n[ \\t]*```[^\\n]*\\n((?s:.*?))\\n?^[ \\t]*```[ \\t]*$");

    private FileBlocks() { }

    /** {path, content} pairs. A block without its closing fence is cut off and is not returned. */
    public static List<String[]> read(String reply) {
        List<String[]> out = new ArrayList<>();
        Matcher m = BLOCK.matcher(reply == null ? "" : reply);
        while (m.find()) {
            String path = ToolPath.fix(m.group(1).trim(), false);
            if (path.startsWith("/") || path.contains("..")) continue;
            if (!path.startsWith("~/")) path = "~/agent-projects/code/" + path;
            out.add(new String[]{path, m.group(2) + "\n"});
        }
        return out;
    }

    /** The reply without file contents, so code inside a file is never taken for an action. */
    public static String strip(String reply) {
        String rest = BLOCK.matcher(reply == null ? "" : reply).replaceAll("");
        return rest.replaceFirst("(?ms)^[ \\t*#`]*FILE:.*", "");
    }

    public static boolean unfinished(String reply) {
        return reply != null && BLOCK.matcher(reply).replaceAll("").matches("(?s).*(?m:^)[ \\t*#`]*FILE:.*");
    }
}
