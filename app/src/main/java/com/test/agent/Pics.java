package com.test.agent;

import android.content.*;
import android.graphics.*;
import android.net.Uri;
import android.provider.MediaStore;
import android.view.View;
import android.widget.*;
import org.json.JSONObject;
import java.io.*;
import java.net.*;
import java.util.*;
import java.util.regex.Pattern;

/** Topic pictures from Wikipedia (no key needed): name, image, short text, source and save. */
final class Pics {
    static final Pattern ONLY = Pattern.compile("(?i)\\b(images?|photos?|pics?|pictures?|tasveer)\\b");
    static final Pattern ABOUT = Pattern.compile("(?i)\\b(bare|baare|bade)\\s+(me|mein)\\b|\\bkais[aei]\\s+(dikht[aie]|lagt[aie])\\b|\\bkaun\\s+(hai|tha|thi)\\b");
    private static final String FILLER = "(?i)\\b(images?|photos?|pics?|pictures?|tasveer|ke|ki|ka|bare|baare|bade|me|mein|batao|bataiye|dikhao|dikha|do|kya|kaun|kaisa|kaisi|kaise|dikhta|dikhti|lagta|lagti|web|search|se|hai|hain|tha|thi|mujhe|show|of)\\b";

    static List<String[]> findAll(String text) {
        List<String[]> out = new ArrayList<>();
        String[] parts = text.split("(?i),|\\s+(?:aur|or|and)\\s+");
        for (String part : parts) {
            String topic = part.replaceAll(FILLER, " ").replaceAll("\\s+", " ").trim();
            if (topic.length() < 2 || out.size() >= 4) continue;
            String[] hit = find(topic);
            if (hit == null && topic.contains(" ")) hit = find(topic.substring(0, topic.lastIndexOf(' ')));
            List<String[]> web = web(topic, parts.length == 1 ? 3 : 1, hit == null ? "" : hit[0].split("\\|", 4)[3]);
            if (!web.isEmpty()) out.addAll(web);
            else if (hit != null) out.add(hit);
        }
        return out;
    }

    /** Web image search (DuckDuckGo). Empty when it fails, then Wikipedia is used. */
    private static List<String[]> web(String topic, int count, String about) {
        List<String[]> out = new ArrayList<>();
        try {
            String q = URLEncoder.encode(topic, "UTF-8");
            java.util.regex.Matcher v = Pattern.compile("vqd=[\"']?([\\d-]+)").matcher(
                    new String(get("https://duckduckgo.com/?iax=images&ia=images&q=" + q), "UTF-8"));
            if (!v.find()) return out;
            org.json.JSONArray r = new JSONObject(new String(get("https://duckduckgo.com/i.js?o=json&p=1&q=" + q
                    + "&vqd=" + v.group(1)), "UTF-8")).getJSONArray("results");
            for (int i = 0; i < r.length() && out.size() < count; i++) {
                JSONObject o = r.getJSONObject(i);
                String text = out.isEmpty() && !about.isEmpty() ? about : o.getString("title");
                String name = count > 1 ? topic + " " + (out.size() + 1) : topic;
                out.add(new String[]{"IMG|" + o.getString("thumbnail") + "|" + name + "|" + text.replace('|', ' '), o.getString("url")});
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    private static String[] find(String topic) {
        try {
            String url = "https://en.wikipedia.org/w/api.php?action=query&format=json&generator=search&gsrlimit=1"
                    + "&prop=pageimages%7Cextracts%7Cinfo&piprop=thumbnail&pithumbsize=800&exintro=1&explaintext=1"
                    + "&exsentences=2&inprop=url&gsrsearch=" + URLEncoder.encode(topic, "UTF-8");
            JSONObject pages = new JSONObject(new String(get(url), "UTF-8")).getJSONObject("query").getJSONObject("pages");
            JSONObject p = pages.getJSONObject(pages.keys().next());
            return new String[]{"IMG|" + p.getJSONObject("thumbnail").getString("source") + "|"
                    + p.getString("title").replace('|', ' ') + "|" + p.optString("extract").replace('|', ' '),
                    p.getString("fullurl")};
        } catch (Exception e) {
            return null;
        }
    }

    private static byte[] get(String url) throws IOException {
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        h.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 13) AgentApp/1.0");
        h.setRequestProperty("Referer", "https://duckduckgo.com/");
        h.setConnectTimeout(10000);
        h.setReadTimeout(15000);
        try (InputStream in = h.getInputStream()) {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            byte[] b = new byte[8192];
            for (int n; (n = in.read(b)) > 0; ) o.write(b, 0, n);
            return o.toByteArray();
        }
    }

    static View card(Context c, String[] l) {
        String[] f = l[0].split("\\|", 4);
        LinearLayout box = Ui.column(c);
        int d = Ui.dp(c, 12);
        box.setPadding(d, d, d, d);
        box.setBackground(Ui.round(c, Ui.CARD, 18, Ui.LINE));
        box.addView(Ui.text(c, f[2], 16, Ui.GOLD));
        ImageView img = new ImageView(c);
        img.setAdjustViewBounds(true);
        img.setMinimumHeight(Ui.dp(c, 140));
        box.addView(img, new LinearLayout.LayoutParams(-1, -2));
        TextView about = Ui.text(c, f.length > 3 ? f[3] : "", 14, Ui.TEXT);
        box.addView(about);
        TextView link = Ui.text(c, "🔗 " + l[1], 13, Ui.BLUE);
        link.setPadding(0, d, 0, 0);
        link.setOnClickListener(v -> {
            try {
                c.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(l[1])).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } catch (Exception e) {
                Toast.makeText(c, "No browser found", Toast.LENGTH_SHORT).show();
            }
        });
        box.addView(link);
        Bitmap[] got = {null};
        TextView save = Ui.text(c, "⬇ Save image", 14, Ui.GREEN);
        save.setPadding(0, d, 0, 0);
        save.setOnClickListener(v -> {
            String w = "android.permission.WRITE_EXTERNAL_STORAGE";
            if (android.os.Build.VERSION.SDK_INT < 29 && c instanceof android.app.Activity && c.checkSelfPermission(w) != 0) {
                ((android.app.Activity) c).requestPermissions(new String[]{w}, 7);
                Toast.makeText(c, "Permission dekar Save dobara dabayein", Toast.LENGTH_SHORT).show();
            } else {
                Toast.makeText(c, save(c, got[0], f[2]) ? "Saved to Pictures" : "Could not save", Toast.LENGTH_SHORT).show();
            }
        });
        box.addView(save);
        new Thread(() -> {
            try {
                byte[] b = get(f[1]);
                Bitmap bm = BitmapFactory.decodeByteArray(b, 0, b.length);
                img.post(() -> {
                    got[0] = bm;
                    img.setImageBitmap(bm);
                });
            } catch (Exception e) {
                img.post(() -> about.append("\n(Image load nahi hui)"));
            }
        }).start();
        return box;
    }

    private static boolean save(Context c, Bitmap bm, String name) {
        if (bm == null) return false;
        ContentValues v = new ContentValues();
        v.put(MediaStore.Images.Media.DISPLAY_NAME, name.replaceAll("[^\\w ]", "_") + ".jpg");
        v.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
        try {
            Uri u = c.getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v);
            try (OutputStream o = c.getContentResolver().openOutputStream(u)) {
                return bm.compress(Bitmap.CompressFormat.JPEG, 92, o);
            }
        } catch (Exception e) {
            return false;
        }
    }
}
