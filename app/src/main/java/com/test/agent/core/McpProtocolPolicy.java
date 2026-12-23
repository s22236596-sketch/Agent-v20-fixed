package com.test.agent.core;

import java.util.Locale;

/** Deterministic downgrade policy for servers that predate stateless MCP discovery. */
public final class McpProtocolPolicy {
    private McpProtocolPolicy() { }

    public static boolean shouldFallbackToLegacy(String failureMessage) {
        String message = failureMessage == null ? "" : failureMessage.toLowerCase(Locale.ROOT);
        return message.contains("unsupported protocol version")
                || message.contains("method not found")
                || message.contains("unknown method")
                || message.contains("-32601")
                || message.contains("http 404")
                || message.contains("not found: server/discover");
    }
}
