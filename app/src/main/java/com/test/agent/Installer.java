package com.test.agent;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.os.Build;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.IntConsumer;

/** Downloads APKs and installs them through Android's PackageInstaller. */
final class Installer {
    private Installer() {
    }

    static void install(Context c, InputStream apk) throws Exception {
        PackageInstaller installer = c.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams params =
                new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        int id = installer.createSession(params);
        try (PackageInstaller.Session session = installer.openSession(id)) {
            try (OutputStream out = session.openWrite("app.apk", 0, -1)) {
                byte[] buf = new byte[65536];
                int n;
                while ((n = apk.read(buf)) > 0) out.write(buf, 0, n);
                session.fsync(out);
            }
            int flags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= 31) flags |= PendingIntent.FLAG_MUTABLE;
            PendingIntent done = PendingIntent.getBroadcast(c, id, new Intent(c, InstallReceiver.class), flags);
            session.commit(done.getIntentSender());
        } catch (Exception e) {
            installer.abandonSession(id);
            throw e;
        }
    }

    static void installFile(Context c, File file) throws Exception {
        try (InputStream in = new FileInputStream(file)) {
            install(c, in);
        }
    }

    private static HttpURLConnection open(String url) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setConnectTimeout(10000);
        conn.setReadTimeout(30000);
        conn.setRequestProperty("User-Agent", "AgentApp");
        if (conn.getResponseCode() != 200) {
            int code = conn.getResponseCode();
            conn.disconnect();
            throw new Exception("Download fail: HTTP " + code);
        }
        return conn;
    }

    static File download(Context c, String url, AtomicBoolean cancel, IntConsumer percent) throws Exception {
        File file = new File(c.getCacheDir(), "download.apk");
        HttpURLConnection conn = open(url);
        try (InputStream in = conn.getInputStream(); OutputStream out = new FileOutputStream(file)) {
            long size = conn.getContentLengthLong(), done = 0;
            int shown = -1, n;
            byte[] buf = new byte[65536];
            while ((n = in.read(buf)) > 0) {
                if (cancel.get()) throw new Exception("Stopped");
                out.write(buf, 0, n);
                done += n;
                int pct = size > 0 ? (int) (done * 100 / size) : 0;
                if (pct >= shown + 5) {
                    shown = pct;
                    percent.accept(pct);
                }
            }
        } finally {
            conn.disconnect();
        }
        return file;
    }

    /** The newest APK for this phone from a project's official GitHub releases. */
    static String latestGithubApk(String repo) throws Exception {
        HttpURLConnection conn = open("https://api.github.com/repos/" + repo + "/releases/latest");
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (InputStream in = conn.getInputStream()) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        } finally {
            conn.disconnect();
        }
        JSONArray assets = new JSONObject(out.toString("UTF-8")).getJSONArray("assets");
        for (String want : new String[]{"arm64-v8a", "universal"}) {
            for (int i = 0; i < assets.length(); i++) {
                String name = assets.getJSONObject(i).getString("name");
                if (name.endsWith(".apk") && name.contains(want)) {
                    return assets.getJSONObject(i).getString("browser_download_url");
                }
            }
        }
        throw new Exception("No APK for this phone in the release");
    }
}
