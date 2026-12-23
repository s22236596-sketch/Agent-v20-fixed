package com.test.agent.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Decides whether to search, what to search, how many queries, and how long results stay reusable. */
public final class SearchPolicy {
    public static final int AUTO = 0, WHEN_ASKED = 1, OFF = 2;

    private static Pattern p(String r) {
        return Pattern.compile(r, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    }

    private static final Pattern NO = p("\\b(?:search\\s+(?:mat|nahi|na)|bina\\s+search|no\\s+search|offline)\\b");
    private static final Pattern ASKED = p("\\b(?:search|google|net\\s+(?:se|pe|par)|internet|online|dhundo|dhoondo|source|link)\\b");
    private static final Pattern FAST = p("\\b(?:price|rate|score|weather|mausam|stock|bhav|kitne\\s+k[aei])\\b");
    private static final Pattern NEWS = p("\\b(?:aaj|abhi|today|latest|news|khabar|naya|nayi|new|current|recent|live|2026|2027)\\b");
    private static final Pattern FACT = p("\\b(?:who\\s+is|kaun\\s+(?:hai|h|jeeta|bana)|release\\s+date|kab\\s+(?:aayega|aaega|hai|launch|hoga)|winner|result|election)\\b");
    private static final Pattern PERSONAL = p("\\b(?:kaise\\s+ho|kya\\s+kar\\s+rahe|mera|meri|mere|tum(?:hara|hari)?|aap(?:ka|ki)?|likh\\s*do|likho|banao|code)\\b");
    private static final Pattern VERSUS = p("\\s+(?:vs\\.?|versus|ya\\s+phir)\\s+");
    private static final Pattern NOISE = p("\\b(?:please|plz|bhai|zara|mujhe|batao|bata\\s+do|search|karke|karo|kar\\s+do|google|net\\s+(?:se|pe|par)|internet\\s+(?:se|pe|par)|online|dhundo|dhoondo|compare|kya|hai|h|ka|ki|ke|me|mein)\\b");
    private static final Pattern PRONOUN = p("^(?:uska|uski|uske|iska|iski|iske|us|is)\\b\\s*");

    /** Why a search is needed, or null when the answer should come without the internet. */
    public static String reason(String text, int mode) {
        if (mode == OFF || NO.matcher(text).find()) return null;
        if (ASKED.matcher(text).find()) return "aapne search bola";
        if (mode == WHEN_ASKED || PERSONAL.matcher(text).find()) return null;
        if (FAST.matcher(text).find()) return "price/score/weather keeps changing";
        if (FACT.matcher(text).find()) return "taaza fact chahiye";
        if (NEWS.matcher(text).find()) return "fresh information requested";
        return null;
    }

    public static String topic(String text) {
        return NOISE.matcher(text).replaceAll(" ").replaceAll("[?!,]", " ").replaceAll("\\s+", " ").trim();
    }

    /** One query, or one per side of a comparison (three at most). "uski price" borrows the last topic. */
    public static List<String> queries(String text, String lastTopic, int mode) {
        List<String> out = new ArrayList<>();
        if (reason(text, mode) == null) return out;
        String q = topic(text);
        Matcher m = PRONOUN.matcher(q);
        if (lastTopic != null && !lastTopic.isEmpty()) {
            if (m.find()) q = lastTopic + " " + q.substring(m.end());
            else if (q.split("\\s+").length == 1 && FAST.matcher(q).matches()) q = lastTopic + " " + q;
        }
        q = q.trim();
        if (q.isEmpty()) return out;
        for (String side : VERSUS.split(q)) {
            if (!side.trim().isEmpty() && out.size() < 3) out.add(side.trim());
        }
        return out;
    }

    /** How long a saved result may be reused, in milliseconds. */
    public static long ttlMillis(String query) {
        if (FAST.matcher(query).find()) return 30L * 60 * 1000;
        if (NEWS.matcher(query).find()) return 2L * 60 * 60 * 1000;
        return 7L * 24 * 60 * 60 * 1000;
    }

    public static String key(String query) {
        return query.toLowerCase(Locale.ROOT).trim().replaceAll("\\s+", " ");
    }
}
