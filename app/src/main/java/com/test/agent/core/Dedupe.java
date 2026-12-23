package com.test.agent.core;

import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

/** Small models loop; this removes the repeated parts of an answer. */
public final class Dedupe {
    private Dedupe() { }

    private static String key(String s) {
        return s.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+", "");
    }

    /** Drops long paragraphs that already appeared. Code is left exactly as it is. */
    public static String paragraphs(String text) {
        if (text == null || text.contains("```")) return text;
        Set<String> seen = new LinkedHashSet<>();
        StringBuilder out = new StringBuilder();
        for (String p : text.split("\n\\s*\n")) {
            String k = key(p);
            if (k.length() > 40 && !seen.add(k)) continue;
            if (out.length() > 0) out.append("\n\n");
            out.append(p);
        }
        return out.toString();
    }

    /** True when two answers share most of their words. */
    public static boolean similar(String a, String b) {
        Set<String> x = words(a), y = words(b);
        if (x.size() < 8 || y.size() < 8) return !x.isEmpty() && x.equals(y);
        Set<String> both = new LinkedHashSet<>(x);
        both.retainAll(y);
        return both.size() * 10 >= Math.max(x.size(), y.size()) * 8;
    }

    private static Set<String> words(String s) {
        Set<String> out = new LinkedHashSet<>();
        for (String w : (s == null ? "" : s).toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{N}]+")) if (!w.isEmpty()) out.add(w);
        return out;
    }
}
