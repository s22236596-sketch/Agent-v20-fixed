package com.test.agent.core;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Splits a reply (also a half-streamed one) into what is spoken and what belongs on a file card. */
public final class ReplyView {
    public static final class FilePart {
        public final String path, content;
        public final boolean done;

        FilePart(String path, String content, boolean done) {
            this.path = path;
            this.content = content;
            this.done = done;
        }
    }

    public String speech = "";
    public final List<FilePart> files = new ArrayList<>();

    private static final Pattern ACTION = Pattern.compile(
            "^[ \\t*`]*(?:(?:RUN|TOOL|SEARCH|IMAGES|REMEMBER)[*`]*:.*|(?i:run)[*`]*\\s+`[^`]+`.*|s\\d+_\\w+\\s*(?:\\{|\\().*)");

    /** keepCode: a plain chat answer may show code; during work, code never goes into the speech bubble. */
    public static ReplyView read(String raw, boolean keepCode) {
        ReplyView view = new ReplyView();
        String[] lines = ReplyNormalizer.normalize(raw).split("\n", -1);
        StringBuilder speech = new StringBuilder();
        boolean acting = false;
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            Matcher header = ReplyNormalizer.HEADER.matcher(line);
            if (header.matches() && (line.startsWith("FILE:") || next(lines, i).startsWith("```"))) {
                int k = i + 1;
                while (k < lines.length && lines[k].trim().isEmpty()) k++;
                StringBuilder body = new StringBuilder();
                boolean done = false, opened = k < lines.length && lines[k].trim().startsWith("```");
                if (opened) {
                    for (k++; k < lines.length; k++) {
                        if (lines[k].trim().equals("```")) { done = true; break; }
                        body.append(lines[k]).append('\n');
                    }
                }
                // Until the block opens the name may still be arriving: no card for half a path.
                if (!opened) continue;
                String path = ToolPath.fix(header.group(1).trim(), false);
                if (!path.startsWith("~/") && !path.startsWith("/")) path = "~/agent-projects/code/" + path;
                view.files.add(new FilePart(path, body.toString(), done));
                i = k;
            } else if (ACTION.matcher(line).matches()) {
                acting = true;
            } else if (line.trim().startsWith("```")) {
                int k = i + 1;
                StringBuilder block = new StringBuilder(line).append('\n');
                for (; k < lines.length; k++) {
                    block.append(lines[k]).append('\n');
                    if (lines[k].trim().equals("```")) break;
                }
                if (keepCode && !acting) speech.append(block);
                i = k;
            } else if (!acting && !partialWord(line, i == lines.length - 1)) {
                speech.append(line).append('\n');
            }
        }
        view.speech = speech.toString().replaceAll("\n{3,}", "\n\n").trim();
        return view;
    }

    /** A last line that is still turning into "FILE:" or "RUN:" is not shown yet. */
    private static boolean partialWord(String line, boolean last) {
        String s = line.trim();
        return last && !s.isEmpty() && ("FILE:".startsWith(s) || "RUN:".startsWith(s) || "TOOL:".startsWith(s)
                || "SEARCH:".startsWith(s));
    }

    private static String next(String[] lines, int i) {
        for (int k = i + 1; k < lines.length; k++) if (!lines[k].trim().isEmpty()) return lines[k].trim();
        return "";
    }
}
