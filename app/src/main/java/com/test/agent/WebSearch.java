package com.test.agent;

import android.content.Context;
import android.net.Uri;
import android.text.Html;

import com.test.agent.core.SearchPolicy;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Background web search (no browser window). Results are saved and reused until they go stale. */
final class WebSearch {
    static final class Hit {
        final String title, url, snippet;

        Hit(String title, String url, String snippet) {
            this.title = title;
            this.url = url;
            this.snippet = snippet;
        }
    }

    static final class Result {
        final List<Hit> hits = new ArrayList<>();
        boolean reused;
    }

    private static final Pattern LINK = Pattern.compile(
            "<a[^>]*class=\"result__a\"[^>]*href=\"([^\"]+)\"[^>]*>(.*?)</a>", Pattern.DOTALL);
    private static final Pattern SNIPPET = Pattern.compile(
            "class=\"result__snippet\"[^>]*>(.*?)</a>", Pattern.DOTALL);

    private final java.io.File cache;

    WebSearch(Context c) {
        cache = new java.io.File(c.getFilesDir(), "links.json");
    }

    /** Saved searches as {query, first link}. */
    java.util.List<String[]> saved() {
        java.util.List<String[]> out = new ArrayList<>();
        JSONObject store = readStore();
        for (Iterator<String> it = store.keys(); it.hasNext(); ) {
            String k = it.next();
            try {
                out.add(new String[]{k, store.getJSONObject(k).getJSONArray("hits").getJSONObject(0).getString("u")});
            } catch (Exception ignored) {
                // damaged entry
            }
        }
        return out;
    }

    synchronized void remove(String query) {
        JSONObject store = readStore();
        store.remove(query);
        try {
            Files.write(cache.toPath(), store.toString().getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) {
            // the link just stays in the list
        }
    }

    void clearSaved() {
        cache.delete();
    }

    synchronized Result search(String query) throws Exception {
        Result r = new Result();
        String key = SearchPolicy.key(query);
        JSONObject store = readStore();
        JSONObject saved = store.optJSONObject(key);
        if (saved != null && System.currentTimeMillis() - saved.optLong("at") < SearchPolicy.ttlMillis(query)) {
            JSONArray a = saved.getJSONArray("hits");
            for (int i = 0; i < a.length(); i++) {
                JSONObject h = a.getJSONObject(i);
                r.hits.add(new Hit(h.getString("t"), h.getString("u"), h.getString("s")));
            }
            r.reused = true;
            return r;
        }

        try {
            duckDuckGo(query, r.hits);
        } catch (Exception ignored) {
            // fall through to Wikipedia
        }
        if (r.hits.isEmpty()) wikipedia(query, r.hits);
        if (!r.hits.isEmpty()) save(store, key, r.hits);
        return r;
    }

    private void duckDuckGo(String query, List<Hit> out) throws Exception {
        try {
            duckPage(query, out);
            if (!out.isEmpty()) return;
        } catch (Exception limited) {
            // HTTP 429 and friends: use the news feed below
        }
        String rss = download("https://news.google.com/rss/search?q=" + URLEncoder.encode(query, "UTF-8"));
        Matcher m = Pattern.compile("<item><title>(.*?)</title><link>(.*?)</link>.*?<pubDate>(.*?)</pubDate>").matcher(rss);
        while (out.size() < 5 && m.find()) {
            out.add(new Hit(android.text.Html.fromHtml(m.group(1), 0).toString(), m.group(2), m.group(3)));
        }
    }

    private void duckPage(String query, List<Hit> out) throws Exception {
        String html = download("https://html.duckduckgo.com/html/?q=" + URLEncoder.encode(query, "UTF-8"));
        Matcher links = LINK.matcher(html);
        List<int[]> spans = new ArrayList<>();
        List<String[]> found = new ArrayList<>();
        while (links.find() && found.size() < 8) {
            spans.add(new int[]{links.start(), links.end()});
            found.add(new String[]{links.group(1), links.group(2)});
        }
        for (int i = 0; i < found.size() && out.size() < 4; i++) {
            String url = realUrl(found.get(i)[0]);
            if (url == null) continue;
            int next = i + 1 < spans.size() ? spans.get(i + 1)[0] : html.length();
            Matcher s = SNIPPET.matcher(html.substring(spans.get(i)[1], next));
            out.add(new Hit(plain(found.get(i)[1]), url, s.find() ? plain(s.group(1)) : ""));
        }
    }

    private void wikipedia(String query, List<Hit> out) throws Exception {
        String json = download("https://en.wikipedia.org/w/api.php?action=query&list=search&format=json&srlimit=3&srsearch="
                + URLEncoder.encode(query, "UTF-8"));
        JSONArray a = new JSONObject(json).getJSONObject("query").getJSONArray("search");
        for (int i = 0; i < a.length(); i++) {
            String title = a.getJSONObject(i).getString("title");
            out.add(new Hit(title, "https://en.wikipedia.org/wiki/" + Uri.encode(title.replace(' ', '_')),
                    plain(a.getJSONObject(i).getString("snippet"))));
        }
    }

    /** DuckDuckGo wraps links in a redirect. Ads are skipped. */
    private static String realUrl(String href) {
        String h = href.replace("&amp;", "&");
        if (h.startsWith("//")) h = "https:" + h;
        if (h.contains("duckduckgo.com/y.js")) return null;
        if (h.contains("uddg=")) h = Uri.parse(h).getQueryParameter("uddg");
        return h != null && h.startsWith("http") && !h.contains("duckduckgo.com") ? h : null;
    }

    /** Readable text of a page, cut short so a small model can take it. */
    String pageText(String url, int maxChars) throws Exception {
        String html = download(url)
                .replaceAll("(?is)<(script|style|nav|header|footer|noscript|svg)[^>]*>.*?</\\1>", " ");
        String text = plain(html);
        return text.length() > maxChars ? text.substring(0, maxChars) : text;
    }

    private static String plain(String html) {
        return Html.fromHtml(html, Html.FROM_HTML_MODE_LEGACY).toString()
                .replace('\uFFFC', ' ').replaceAll("\\s+", " ").trim();
    }

    private static String download(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        try {
            c.setConnectTimeout(8000);
            c.setReadTimeout(8000);
            c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36");
            if (c.getResponseCode() != 200) throw new Exception("HTTP " + c.getResponseCode());
            try (InputStream in = c.getInputStream()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while (out.size() < 600_000 && (n = in.read(buf)) > 0) out.write(buf, 0, n);
                return new String(out.toByteArray(), StandardCharsets.UTF_8);
            }
        } finally {
            c.disconnect();
        }
    }

    private JSONObject readStore() {
        try {
            return new JSONObject(new String(Files.readAllBytes(cache.toPath()), StandardCharsets.UTF_8));
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    private void save(JSONObject store, String key, List<Hit> hits) throws Exception {
        JSONArray a = new JSONArray();
        for (Hit h : hits) a.put(new JSONObject().put("t", h.title).put("u", h.url).put("s", h.snippet));
        store.put(key, new JSONObject().put("at", System.currentTimeMillis()).put("hits", a));
        while (store.length() > 100) {
            String oldest = null;
            long at = Long.MAX_VALUE;
            for (Iterator<String> it = store.keys(); it.hasNext(); ) {
                String k = it.next();
                long t = store.getJSONObject(k).optLong("at");
                if (t < at) {
                    at = t;
                    oldest = k;
                }
            }
            store.remove(oldest);
        }
        Files.write(cache.toPath(), store.toString().getBytes(StandardCharsets.UTF_8));
    }
}
