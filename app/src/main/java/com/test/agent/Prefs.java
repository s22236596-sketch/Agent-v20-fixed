package com.test.agent;

import android.content.Context;
import android.content.SharedPreferences;

final class Prefs {
    static final int LOW = 0, MEDIUM = 1, MAX = 2;
    static final String[] SPEED_NAMES = {"Low", "Medium", "Max"};
    static final int AUTO = 0, CHAT = 1, TASK = 2;

    private final SharedPreferences sp;

    Prefs(Context c) {
        sp = c.getSharedPreferences("agent", Context.MODE_PRIVATE);
    }

    String text(String key) { return sp.getString(key, ""); }
    void setText(String key, String v) { sp.edit().putString(key, v).apply(); }
    int num(String key, int def) { return sp.getInt(key, def); }
    void setNum(String key, int v) { sp.edit().putInt(key, v).apply(); }
    boolean on(String key, boolean def) { return sp.getBoolean(key, def); }
    void setOn(String key, boolean v) { sp.edit().putBoolean(key, v).apply(); }

    void removeStartingWith(String prefix) {
        SharedPreferences.Editor e = sp.edit();
        for (String k : sp.getAll().keySet()) if (k.startsWith(prefix)) e.remove(k);
        e.apply();
    }

    int speed() { return num("speed", MEDIUM); }
    int mode() { return num("mode", AUTO); }
    int searchMode() { return num("search_mode", 0); }
    boolean autoMemory() { return on("auto_memory", true); }
    boolean moneyGuard() { return on("money_guard", true); }
    boolean showCat() { return on("cat", true); }

    String modelPath() { return sp.getString("model", ""); }
    void modelPath(String v) { sp.edit().putString("model", v).apply(); }

    /** Set while the GPU is loading. Still set on next start means the driver crashed the app. */
    boolean gpuPending() { return on("gpu_pending", false); }
    @android.annotation.SuppressLint("ApplySharedPref")
    void gpuPending(boolean v) { sp.edit().putBoolean("gpu_pending", v).commit(); }
}
