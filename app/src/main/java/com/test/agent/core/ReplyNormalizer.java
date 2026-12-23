package com.test.agent.core;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Small models write the action words loosely. This turns their usual variants into the exact form. */
public final class ReplyNormalizer {
    private ReplyNormalizer() { }

    /** "# File: a.py", "**File:** a.py" and "FILE: a.py" are the same header. */
    static final Pattern HEADER = Pattern.compile(
            "^[ \\t>]*(?:#{1,6}[ \\t]*|//[ \\t]*)?[*`]*(?i:file)[*`]*[ \\t]*:[ \\t*`]*([^\\n`*]+?)[ \\t*`]*$");
    private static final Pattern BARE_RUN = Pattern.compile("^[ \\t]*[*`]*RUN[*`]*[ \\t]*:?[ \\t]*[*`]*$");

    /** Removes what the reader must never see or act on: thinking and end-of-turn marks. */
    public static String clean(String raw) {
        if (raw == null) return "";
        String s = raw.replaceAll("(?s)<think>.*?</think>", "");
        int open = s.indexOf("<think>");
        if (open >= 0) s = s.substring(0, open);
        int close = s.lastIndexOf("</think>");
        if (close >= 0) s = s.substring(close + 8);
        Matcher end = Pattern.compile("<end_of_turn>|<\\|im_end\\|>|<\\|endoftext\\|>").matcher(s);
        if (end.find()) s = s.substring(0, end.start());
        return s.trim();
    }

    public static String normalize(String raw) {
        String[] lines = clean(raw).split("\n", -1);
        StringBuilder out = new StringBuilder();
        boolean fence = false;
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            if (line.trim().startsWith("```")) {
                fence = !fence;
            } else if (!fence) {
                String next = nextFilled(lines, i);
                Matcher header = HEADER.matcher(line);
                if (header.matches() && next.startsWith("```")) {
                    line = "FILE: " + header.group(1);
                } else if (BARE_RUN.matcher(line).matches()) {
                    // "RUN" above a file header or a comment is noise, not a command.
                    if (next.isEmpty() || next.startsWith("#") || HEADER.matcher(next).matches()) continue;
                    line = "RUN:";
                }
            }
            out.append(line);
            if (i < lines.length - 1) out.append('\n');
        }
        return out.toString().trim();
    }

    private static String nextFilled(String[] lines, int i) {
        for (int k = i + 1; k < lines.length; k++) if (!lines[k].trim().isEmpty()) return lines[k].trim();
        return "";
    }
}
