package com.test.agent.core;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The model's reply is either a normal answer (kind "") or one action. */
public final class ToolReply {
    public final String kind, arg;
    /** What the model said before the action line; kept on screen. */
    public String prose = "";

    private ToolReply(String kind, String arg) {
        this.kind = kind;
        this.arg = arg;
    }

    private static final Pattern ACTION = Pattern.compile(
            // "Tool:" in any case counts only before an MCP alias (s0_name), so prose
            // like "Run: ..." or "Search: ..." is never executed by accident.
            "(?m)^[ \\t*`]*(?:(RUN|TOOL|SEARCH|IMAGES|REMEMBER):"
            + "|((?i:tool))[*`]*:(?=[ \\t*`]*[A-Za-z0-9]*_[\\w.-]+[ \\t*`]*\\{))[ \\t*`]*(?<=[ \\t:*`])");

    public static ToolReply read(String reply) {
        Matcher m = ACTION.matcher(reply);
        if (!m.find()) return new ToolReply("", reply.trim());
        String kind = m.group(1) != null ? m.group(1) : "TOOL";
        String rest = reply.substring(m.end());
        // A command ends with its fence or first blank line, so chat after it is never executed.
        if (kind.equals("RUN")) {
            Matcher fence = Pattern.compile("(?s)^\\s*```[\\w-]*\\n(.*?)\\n[ \\t]*```").matcher(rest);
            if (fence.find()) rest = fence.group(1);
            else if (!rest.contains("<<")) rest = rest.trim().split("\n\\s*\n", 2)[0];
        }
        String arg = rest.replaceAll("(?m)^```\\w*[ \\t]*$", "").trim();
        if (!kind.equals("RUN") && !kind.equals("TOOL")) arg = arg.split("\n")[0].trim();
        if (arg.length() > 1 && arg.startsWith("`") && arg.endsWith("`")) arg = arg.substring(1, arg.length() - 1);
        ToolReply result = new ToolReply(kind, arg);
        result.prose = reply.substring(0, m.start()).replaceAll("(?m)^```\\w*[ \\t]*$", "").trim();
        return result;
    }

    private static final Pattern REFUSAL = Pattern.compile("(?is)(nahin?|नहीं)\\s+(\\S+\\s+){0,3}?(sakta|sakti|paunga)|sambhav nah?i|language model|text[- ]based|capabilities ke bahar|Android Studio (ka use|ki zaroorat)|\\bI (cannot|can't|am unable)");

    public static boolean refuses(String reply) {
        return REFUSAL.matcher(reply).find();
    }

    /** Commands that can destroy things or hide arbitrary inline execution are asked about every time. */
    private static final Pattern DANGEROUS_COMMAND = Pattern.compile(
            "(?is)(?:^|[;&|\\n])\\s*(?:"
                    + "rm\\s+[^\\n]+|rmdir\\s+\\S+|unlink\\s+\\S+|find\\s+[^\\n]*\\s-delete\\b|"
                    + "mkfs(?:\\.[\\w-]+)?|mkswap|wipefs|dd\\s+if=|parted\\s+|"
                    + "\\b(?:pkg|apt|pip3?)\\s+(?:uninstall|remove|purge)\\b|"
                    + "\\bgit\\s+(?:reset\\s+--hard|restore\\s+\\.|checkout\\s+--\\s+\\.|clean\\s+-[a-z]*f|branch\\s+-D|push\\s+.*(?:-f|--force))|"
                    + "truncate\\s+|shred\\s+|chmod\\s+-R\\s+777|chown\\s+-R|mv\\s+[^\\n]+|cp\\s+-[^\\n]*f\\s+|"
                    + "\\b(?:sudo|su|tsu)\\s+|\\b(?:kill|pkill|killall)\\s+|\\b(?:reboot|shutdown)\\b|"
                    + "\\b(?:curl|wget)\\b[^\\n]*\\|\\s*(?:sh|bash)\\b|"
                    + "\\b(?:cloudflared|ngrok|frpc)\\b|\\bcta\\s+(?:tunnel-start|install-cloudflared)\\b|"
                    + "\\bssh\\b[^\\n]*(?:\\s-R\\b|RemoteForward)|\\btailscale\\s+funnel\\b|\\badb\\s+tcpip\\b|"
                    + "\\b(?:python|python3|bash|sh|node|ruby|perl)\\s+-[ce]\\b"
                    + ")");

    private static final Pattern DELETING_COMMAND = Pattern.compile(
            "(?is)(?:^|[;&|\\n])\\s*(?:(?:rm|rmdir|unlink|shred|truncate|wipefs|mkfs)\\b|dd\\s+if=|find\\s+[^\\n]*\\s-delete\\b"
                    + "|(?:pkg|apt|pip3?)\\s+(?:uninstall|remove|purge)\\b|git\\s+(?:clean\\s+-[a-z]*f|reset\\s+--hard))");

    /** Commands that remove data or packages. They run only when the user asked for removal. */
    public static boolean deletes(String command) {
        return command != null && DELETING_COMMAND.matcher(command).find();
    }

    public static boolean dangerous(String command) {
        return command != null && DANGEROUS_COMMAND.matcher(command).find();
    }
}
