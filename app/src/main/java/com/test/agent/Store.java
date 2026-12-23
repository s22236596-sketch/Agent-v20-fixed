package com.test.agent;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/** Chat, memory and later-tasks, kept in private files on the phone. Main thread only. */
final class Store {
    static final class Note {
        String text, by;
        long time;

        Note(String text, String by, long time) {
            this.text = text;
            this.by = by;
            this.time = time;
        }
    }

    static final class Later {
        final String text;
        final long at;

        Later(String text, long at) {
            this.text = text;
            this.at = at;
        }
    }

    private final File dir;
    final List<Model.Item> chat = new ArrayList<>();
    final List<Note> memory = new ArrayList<>();
    final List<Later> later = new ArrayList<>();

    Store(Context c) {
        dir = c.getFilesDir();
        try {
            JSONArray a = read("chat.json");
            for (int i = 0; i < a.length(); i++) chat.add(Model.Item.from(a.getJSONObject(i)));
            a = read("memory.json");
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                memory.add(new Note(o.getString("x"), o.optString("by"), o.optLong("at")));
            }
            a = read("later.json");
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                later.add(new Later(o.getString("x"), o.getLong("at")));
            }
        } catch (Exception e) {
            android.util.Log.w("Agent", "store read failed", e);
        }
    }

    private JSONArray read(String name) {
        try {
            return new JSONArray(new String(Files.readAllBytes(new File(dir, name).toPath()), StandardCharsets.UTF_8));
        } catch (Exception e) {
            return new JSONArray();
        }
    }

    private void write(String name, JSONArray a) {
        File tmp = new File(dir, name + ".tmp");
        try (OutputStream out = new FileOutputStream(tmp)) {
            out.write(a.toString().getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            return;
        }
        if (!tmp.renameTo(new File(dir, name))) tmp.delete();
    }

    void saveChat() {
        while (chat.size() > 300) chat.remove(0);
        try {
            JSONArray a = new JSONArray();
            for (Model.Item i : chat) a.put(i.json());
            write("chat.json", a);
        } catch (Exception e) {
            android.util.Log.w("Agent", "chat save failed", e);
        }
    }

    boolean addNote(String text, String by) {
        String t = text.trim();
        if (t.isEmpty()) return false;
        for (Note n : memory) if (n.text.equalsIgnoreCase(t)) return false;
        // A new name replaces the old one.
        if (t.startsWith("Naam:")) memory.removeIf(n -> n.text.startsWith("Naam:"));
        memory.add(new Note(t, by, System.currentTimeMillis()));
        saveMemory();
        return true;
    }

    List<String> noteTexts() {
        List<String> out = new ArrayList<>();
        for (Note n : memory) out.add(n.text);
        return out;
    }

    void saveMemory() {
        try {
            JSONArray a = new JSONArray();
            for (Note n : memory) a.put(new JSONObject().put("x", n.text).put("by", n.by).put("at", n.time));
            write("memory.json", a);
        } catch (Exception e) {
            android.util.Log.w("Agent", "memory save failed", e);
        }
    }

    void saveLater() {
        try {
            JSONArray a = new JSONArray();
            for (Later l : later) a.put(new JSONObject().put("x", l.text).put("at", l.at));
            write("later.json", a);
        } catch (Exception e) {
            android.util.Log.w("Agent", "schedule save failed", e);
        }
    }
}
