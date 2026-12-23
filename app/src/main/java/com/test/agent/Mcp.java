package com.test.agent;

import com.test.agent.core.CommandRouter;
import com.test.agent.core.McpProtocolPolicy;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** MCP Streamable HTTP client: modern stateless 2026 first, 2025 session fallback. */
final class Mcp {
    static final String CURRENT_PROTOCOL = "2026-07-28";
    private static final String LEGACY_PROTOCOL = "2025-06-18";
    private String url;
    private final String token;
    private String session;
    private int id;
    private boolean modern;
    private String protocol = LEGACY_PROTOCOL;

    Mcp(String url, String token) throws Exception {
        this.url = validatedEndpoint(url);
        this.token = token == null ? "" : token.trim();
        try {
            JSONObject discoverParams = new JSONObject().put("_meta", meta());
            JSONObject discovered = post("server/discover", discoverParams, true, true, null);
            JSONObject result = discovered.optJSONObject("result");
            JSONArray versions = result == null ? null : result.optJSONArray("protocolVersions");
            if (contains(versions, CURRENT_PROTOCOL)) {
                modern = true;
                protocol = CURRENT_PROTOCOL;
                return;
            }
        } catch (Exception discoveryFailure) {
            if (!McpProtocolPolicy.shouldFallbackToLegacy(discoveryFailure.getMessage())) throw discoveryFailure;
            // A 404 or JSON-RPC -32601 means this server predates stateless discovery;
            // an explicit unsupported-version response also means it needs the 2025 path.
        }
        modern = false;
        protocol = LEGACY_PROTOCOL;
        sendLegacy("initialize", new JSONObject().put("protocolVersion", LEGACY_PROTOCOL)
                .put("capabilities", new JSONObject())
                .put("clientInfo", new JSONObject().put("name", "Agent").put("version", "2.2")), true);
        sendLegacy("notifications/initialized", new JSONObject(), false);
    }


    /** Local MCP may use HTTP; remote MCP must use HTTPS to protect bearer credentials. */
    static String validatedEndpoint(String raw) throws Exception {
        String normalized = CommandRouter.mcpUrl(raw == null ? "" : raw);
        URI endpoint = new URI(normalized).normalize();
        String scheme = endpoint.getScheme() == null ? "" : endpoint.getScheme().toLowerCase(java.util.Locale.ROOT);
        String host = endpoint.getHost();
        if (!("http".equals(scheme) || "https".equals(scheme)) || host == null || host.isEmpty())
            throw new IllegalArgumentException("MCP URL must be a valid http(s) URL with a hostname.");
        if (endpoint.getUserInfo() != null || endpoint.getFragment() != null)
            throw new IllegalArgumentException("MCP URL cannot contain embedded credentials or a fragment.");
        boolean loopback = "localhost".equalsIgnoreCase(host) || "127.0.0.1".equals(host)
                || "[::1]".equalsIgnoreCase(host) || "::1".equals(host);
        if ("http".equals(scheme) && !loopback)
            throw new IllegalArgumentException("Remote MCP servers must use HTTPS; HTTP is allowed only for localhost Termux.");
        if ("0.0.0.0".equals(host))
            throw new IllegalArgumentException("0.0.0.0 is a bind address, not a safe MCP destination. Use 127.0.0.1 for local Termux.");
        return endpoint.toASCIIString();
    }

    private static boolean sameOrigin(URL from, URL next) {
        int fromPort = from.getPort() >= 0 ? from.getPort() : from.getDefaultPort();
        int nextPort = next.getPort() >= 0 ? next.getPort() : next.getDefaultPort();
        return next.getUserInfo() == null && next.getRef() == null
                && from.getProtocol().equalsIgnoreCase(next.getProtocol())
                && from.getHost().equalsIgnoreCase(next.getHost()) && fromPort == nextPort;
    }

    private static boolean contains(JSONArray values, String target) {
        if (values == null) return false;
        for (int i = 0; i < values.length(); i++) if (target.equals(values.optString(i))) return true;
        return false;
    }

    private JSONObject meta() throws Exception {
        return new JSONObject()
                .put("io.modelcontextprotocol/protocolVersion", CURRENT_PROTOCOL)
                .put("io.modelcontextprotocol/clientInfo", new JSONObject().put("name", "Agent").put("version", "19.0"))
                .put("io.modelcontextprotocol/clientCapabilities", new JSONObject());
    }

    private JSONObject send(String method, JSONObject params, boolean reply) throws Exception {
        if (!modern) return sendLegacy(method, params, reply);
        JSONObject p = new JSONObject(params.toString()).put("_meta", meta());
        JSONObject response = post(method, p, reply, true, method.equals("tools/call") ? params.optString("name", null) : null);
        if (!reply) return null;
        return resultOrThrow(response);
    }

    private JSONObject sendLegacy(String method, JSONObject params, boolean reply) throws Exception {
        JSONObject response = post(method, params, reply, false, null);
        if (!reply) return null;
        if (response.has("result")) {
            if (response.has("_http_session")) session = response.optString("_http_session", null);
            String sid = response.optString("_http_session", "");
            if (!sid.isEmpty()) session = sid;
        }
        return resultOrThrow(response);
    }

    private JSONObject resultOrThrow(JSONObject response) throws Exception {
        if (response.has("error")) {
            JSONObject error = response.optJSONObject("error");
            throw new Exception(error == null ? response.optString("error") : error.optString("message", "MCP error"));
        }
        JSONObject result = response.optJSONObject("result");
        if (result == null) throw new Exception("MCP response did not contain a result");
        return result;
    }

    /** Returns the complete JSON-RPC envelope (and stores legacy session response header). */
    private JSONObject post(String method, JSONObject params, boolean reply, boolean stateless, String name) throws Exception {
        JSONObject body = new JSONObject().put("jsonrpc", "2.0").put("method", method).put("params", params);
        int requestId = reply ? ++id : 0;
        if (reply) body.put("id", requestId);
        for (int hop = 0; ; hop++) {
            HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
            try {
                connection.setConnectTimeout(10000);
                connection.setReadTimeout(910000);
                connection.setInstanceFollowRedirects(false);
                connection.setRequestMethod("POST");
                connection.setDoOutput(true);
                connection.setRequestProperty("Content-Type", "application/json");
                connection.setRequestProperty("Accept", "application/json, text/event-stream");
                connection.setRequestProperty("User-Agent", "Agent/19 (MCP client)");
                connection.setRequestProperty("MCP-Protocol-Version", stateless ? CURRENT_PROTOCOL : LEGACY_PROTOCOL);
                if (stateless) {
                    connection.setRequestProperty("Mcp-Method", method);
                    if (name != null && !name.isEmpty()) connection.setRequestProperty("Mcp-Name", name);
                }
                if (!token.isEmpty()) connection.setRequestProperty("Authorization", "Bearer " + token);
                if (!stateless && session != null) connection.setRequestProperty("Mcp-Session-Id", session);
                connection.getOutputStream().write(body.toString().getBytes(StandardCharsets.UTF_8));
                int code = connection.getResponseCode();
                String redirect = connection.getHeaderField("Location");
                if ((code == 301 || code == 302 || code == 307 || code == 308) && redirect != null && hop < 3) {
                    URL from = new URL(url), next = new URL(from, redirect);
                    // Never forward a bearer token across scheme/port boundaries, even on the same host.
                    if (sameOrigin(from, next)) {
                        url = next.toString();
                        continue;
                    }
                }
                if (code >= 300) throw new Exception(explain(code, connection));
                if (!stateless && connection.getHeaderField("Mcp-Session-Id") != null)
                    session = connection.getHeaderField("Mcp-Session-Id");
                if (!reply) return new JSONObject().put("accepted", true);
                return readJsonRpc(connection);
            } finally {
                connection.disconnect();
            }
        }
    }

    private static JSONObject readJsonRpc(HttpURLConnection connection) throws Exception {
        String type = connection.getContentType() == null ? "" : connection.getContentType().toLowerCase();
        StringBuilder json = new StringBuilder();
        if (type.contains("text/event-stream")) {
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(connection.getInputStream(), StandardCharsets.UTF_8))) {
                for (String line; (line = reader.readLine()) != null; ) {
                    if (line.startsWith("data:")) {
                        String data = line.substring(5).trim();
                        if (data.isEmpty() || "[DONE]".equals(data)) continue;
                        try {
                            JSONObject candidate = new JSONObject(data);
                            if (candidate.has("result") || candidate.has("error")) return candidate;
                        } catch (Exception ignored) {
                            // Ignore non-JSON progress/event data and continue reading the stream.
                        }
                    }
                }
            }
        } else {
            try (InputStream input = connection.getInputStream(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[8192];
                int read;
                while ((read = input.read(buffer)) != -1) {
                    output.write(buffer, 0, read);
                    if (output.size() > 4 * 1024 * 1024) throw new Exception("MCP response too large");
                }
                json.append(output.toString("UTF-8"));
            }
            return new JSONObject(json.toString().trim());
        }
        throw new Exception("MCP SSE response ended without a JSON-RPC result");
    }

    private static String explain(int code, HttpURLConnection connection) {
        String said = "";
        try (InputStream in = connection.getErrorStream()) {
            byte[] bytes = new byte[1000];
            int n = in == null ? 0 : in.read(bytes);
            if (n > 0) said = new String(bytes, 0, n, StandardCharsets.UTF_8).replaceAll("<[^>]*>", " ").replaceAll("\\s+", " ").trim();
        } catch (Exception ignored) { }
        String hint = code == 401 || code == 403 ? "Bearer token ya server access policy check karo"
                : code == 404 ? "MCP endpoint URL ke end me /mcp check karo"
                : code == 421 ? "server Host header reject kar raha hai"
                : code == 405 || code == 406 ? "ye Streamable HTTP MCP endpoint nahin lagta"
                : code >= 500 ? "server error" : "";
        return "HTTP " + code + (hint.isEmpty() ? "" : " (" + hint + ")") + (said.isEmpty() ? "" : "\nServer: " + said);
    }

    static String why(Exception error) {
        String message = String.valueOf(error.getMessage());
        return message.toLowerCase().contains("cleartext")
                ? "http:// sirf 127.0.0.1 / localhost par chalta hai, baaki ke liye https:// lagao" : message;
    }

    static List<String[]> servers(Prefs prefs) {
        List<String[]> out = new ArrayList<>();
        String raw = prefs.text("mcp_list_enc");
        boolean legacyPlaintext = false;
        if (!raw.isEmpty()) {
            try { raw = SecretStore.decrypt(raw); }
            catch (Exception ignored) { raw = ""; }
        } else {
            raw = prefs.text("mcp_list");
            legacyPlaintext = !raw.isEmpty();
        }
        try {
            JSONArray array = new JSONArray(raw.isEmpty() ? "[]" : raw);
            for (int i = 0; i < array.length(); i++) {
                JSONArray server = array.getJSONArray(i);
                out.add(new String[]{server.getString(0), server.getString(1), server.optString(2, "1")});
            }
        } catch (org.json.JSONException ignored) { }
        if (out.isEmpty() && prefs.text("mcp_list_enc").isEmpty() && !prefs.text("mcp_url").isEmpty()) {
            out.add(new String[]{prefs.text("mcp_url"), prefs.text("mcp_token"), "1"});
            legacyPlaintext = true;
        }
        // One-time migration: protect old plain SharedPreferences credentials with AndroidKeyStore AES-GCM.
        if (legacyPlaintext && !out.isEmpty()) {
            save(prefs, out);
            prefs.setText("mcp_list", "");
            prefs.setText("mcp_url", "");
            prefs.setText("mcp_token", "");
        }
        return out;
    }

    static List<String[]> enabled(Prefs prefs) {
        List<String[]> out = servers(prefs);
        out.removeIf(server -> !server[2].equals("1"));
        return out;
    }

    static void save(Prefs prefs, List<String[]> list) {
        JSONArray array = new JSONArray();
        for (String[] server : list) array.put(new JSONArray().put(server[0]).put(server[1]).put(server[2]));
        try {
            prefs.setText("mcp_list_enc", SecretStore.encrypt(array.toString()));
            prefs.setText("mcp_list", "");
        } catch (Exception error) {
            throw new IllegalStateException("AndroidKeyStore could not protect MCP credentials: " + error.getMessage(), error);
        }
    }

    static void put(Prefs prefs, String old, String url, String token) {
        List<String[]> list = servers(prefs);
        int at = list.size();
        for (int i = list.size() - 1; i >= 0; i--) {
            if (list.get(i)[0].equals(old) || list.get(i)[0].equals(url)) {
                list.remove(i);
                at = i;
            }
        }
        list.add(Math.min(at, list.size()), new String[]{url, token, "1"});
        save(prefs, list);
    }

    JSONArray tools() throws Exception {
        return send("tools/list", new JSONObject(), true).getJSONArray("tools");
    }

    String describe() throws Exception {
        JSONArray all = tools();
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < all.length(); i++) {
            JSONObject item = all.getJSONObject(i);
            out.append(item.optString("name")).append('\n')
                    .append("  description: ").append(item.optString("description")).append('\n')
                    .append("  schema: ").append(item.optJSONObject("inputSchema") == null ? "{}" : item.optJSONObject("inputSchema").toString()).append('\n')
                    .append("  capabilities: ").append(item.optJSONArray("x-agent-capabilities")).append('\n')
                    .append("  risk: ").append(item.optString("x-agent-risk", "controlled")).append('\n');
        }
        return out.toString();
    }

    String call(String name, String args) throws Exception {
        JSONObject result = send("tools/call", new JSONObject().put("name", name)
                .put("arguments", new JSONObject(args)), true);
        JSONArray content = result.optJSONArray("content");
        StringBuilder text = new StringBuilder(result.optBoolean("isError") ? "error: " : "");
        for (int i = 0; content != null && i < content.length(); i++) {
            JSONObject block = content.optJSONObject(i);
            if (block != null) text.append(block.optString("text", ""));
        }
        if (text.length() == 0 && result.has("structuredContent")) text.append(result.optJSONObject("structuredContent"));
        if (result.optBoolean("isError")) throw new Exception(text.toString());
        return text.toString();
    }
}
