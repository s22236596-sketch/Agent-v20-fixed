package com.test.agent;

import android.content.Context;
import android.util.Log;


import java.io.File;
import java.util.concurrent.atomic.AtomicBoolean;

/** Wraps LiteRT-LM. All calls happen on the agent's single worker thread. */
final class LlmEngine {
    interface Partial {
        void onText(String textSoFar);
    }

    private final Context app;
    private final Prefs prefs;
    private LiteRt llm;
    volatile String gpuNote = "";
    private int loadedSpeed = -1;
    private String loadedPath = "";
    volatile String backendName = "";
    /** For the status card. */
    volatile boolean loading, ready;
    volatile long loadStarted, loadSeconds;
    volatile float tokensPerSecond;
    volatile String error = "";
    Runnable changed = () -> { };

    LlmEngine(Context c) {
        app = c.getApplicationContext();
        prefs = new Prefs(app);
    }

    boolean hasModel() {
        String p = prefs.modelPath();
        return p.endsWith(".litertlm") && new File(p).exists();
    }

    /** Context window in tokens (input + output). */
    private int contextTokens() {
        int s = prefs.speed();
        return s == Prefs.LOW ? 2048 : 4096;
    }

    private int reservedForReply() {
        int s = prefs.speed();
        return s == Prefs.LOW ? 512 : s == Prefs.MEDIUM ? 1024 : 1536;
    }

    /** Changes when a file with the same name is imported again. */
    private String modelKey() {
        File f = new File(prefs.modelPath());
        return f.getPath() + ":" + f.length() + ":" + f.lastModified();
    }

    boolean needsLoad() {
        return llm == null || loadedSpeed != prefs.speed() || !loadedPath.equals(modelKey());
    }

    void load() throws Exception {
        if (!needsLoad()) return;
        close();
        if (!hasModel()) throw new IllegalStateException("Import a model first (Settings → Model)");
        loading = true;
        error = "";
        gpuNote = "";
        loadStarted = System.currentTimeMillis();
        changed.run();
        try {
            // A crash in the GPU driver leaves the flag set; next time go straight to CPU.
            if (prefs.gpuPending()) {
                prefs.gpuPending(false);
                prefs.setOn("gpu_broken", true);
            }
            if (prefs.speed() != Prefs.LOW && !prefs.on("gpu_broken", false)) {
                prefs.gpuPending(true);
                try {
                    llm = create(true);
                    backendName = "GPU";
                } catch (Throwable t) {
                    Log.w("Agent", "GPU load failed, using CPU", t);
                    gpuNote = "GPU failed, using CPU: " + t.getMessage();
                } finally {
                    prefs.gpuPending(false);
                }
            }
            if (llm == null) {
                llm = create(false);
                backendName = "CPU";
            }
            loadedSpeed = prefs.speed();
            loadedPath = modelKey();
            loadSeconds = (System.currentTimeMillis() - loadStarted) / 1000;
            ready = true;
        } catch (Throwable t) {
            error = "Model failed to load. Use a .litertlm file and free some RAM. " + t.getMessage();
            throw new Exception(error);
        } finally {
            loading = false;
            changed.run();
        }
    }

    private LiteRt create(boolean gpu) {
        return new LiteRt(prefs.modelPath(), gpu, contextTokens(), app.getCacheDir().getAbsolutePath());
    }

    /** True when the prompt still leaves room for a reply (about 3 characters per token). */
    boolean fits(String prompt) throws Exception {
        load();
        return prompt.length() / 3 <= contextTokens() - reservedForReply();
    }

    String generate(String prompt, float temperature, AtomicBoolean cancel, Partial partial) throws Exception {
        load();
        java.util.function.Consumer<String> sink = text -> {
            if (partial != null && !cancel.get()) partial.onText(visible(text));
        };
        String out;
        // Same crash guard as loading: some GPU drivers only fail on the first reply.
        boolean gpu = backendName.equals("GPU");
        if (gpu) prefs.gpuPending(true);
        try {
            out = llm.generate(prompt, temperature, reservedForReply(), cancel, sink);
        } catch (Exception e) {
            if (!gpu) throw e;
            prefs.setOn("gpu_broken", true);
            close();
            load();
            gpuNote = "GPU failed, using CPU: " + e.getMessage();
            out = llm.generate(prompt, temperature, reservedForReply(), cancel, sink);
        } finally {
            if (gpu) prefs.gpuPending(false);
        }
        if (llm.getSpeed() > 0) tokensPerSecond = llm.getSpeed();
        changed.run();
        return visible(out);
    }

    private static String visible(String s) {
        return com.test.agent.core.ReplyNormalizer.clean(s);
    }

    void close() {
        if (llm != null) {
            try {
                llm.close();
            } catch (Throwable t) {
                Log.w("Agent", "close failed", t);
            }
            llm = null;
        }
        ready = false;
        changed.run();
    }
}
