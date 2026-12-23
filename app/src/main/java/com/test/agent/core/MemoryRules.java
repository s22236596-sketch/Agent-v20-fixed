package com.test.agent.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** What is worth remembering, and which saved notes matter for a message. */
public final class MemoryRules {
    private static Pattern p(String r) {
        return Pattern.compile(r, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    }

    private static final Pattern SECRET = p("\\b(?:password|passcode|otp|pin|cvv|aadhaar|aadhar|card\\s*number|account\\s*number)\\b");
    private static final Pattern NAME = p("\\bmera\\s+na+m\\s+([\\p{L}]+(?:\\s+[\\p{L}]+)?)\\s+(?:hai|he|h)\\b");
    private static final Pattern DISLIKE = p("\\bmujhe\\s+(.{2,40}?)\\s+(?:pasand\\s+(?:nahi|nahin)|(?:nahi|nahin)\\s+pasand)\\b");
    private static final Pattern LIKE = p("\\bmujhe\\s+(.{2,40}?)\\s+(?:bahut\\s+)?(?:pasand|accha\\s+lagta|achha\\s+lagta)\\b");
    private static final Pattern LIVES = p("\\b(?:main|mai|mein)\\s+(.{2,30}?)\\s+(?:me|mein|se)\\s+(?:rehta|rehti|hu|hoon)\\b");
    private static final Pattern MINE = p("^(?:mera|meri|mere)\\s+((?:favou?rite\\s+)?(?:phone|city|shehar|gaon|school|college|kaam|job|bhai|behen|dost|birthday|game|colou?r|khana|gana|team|movie|language))\\s+(?:ka\\s+naam\\s+)?(.{1,40}?)\\s+(?:hai|he|h)$");

    public static boolean isSecret(String s) {
        return SECRET.matcher(s).find();
    }

    /** A short note taken from the user's own words, or null. */
    public static String capture(String text) {
        String t = text.trim().replaceAll("[.!]+$", "");
        if (t.endsWith("?") || isSecret(t) || t.length() > 200) return null;
        Matcher m;
        if ((m = NAME.matcher(t)).find()) return "Name: " + m.group(1);
        if (t.matches("(?i).*\\b(?:kya|kaise|kyu|kyun)\\b.*")) return null;
        if ((m = DISLIKE.matcher(t)).find()) return "Dislikes: " + m.group(1);
        if ((m = LIKE.matcher(t)).find()) return "Likes: " + m.group(1);
        if ((m = LIVES.matcher(t)).find()) return "Rehne ki jagah: " + m.group(1);
        if ((m = MINE.matcher(t)).find()) return "Mera " + m.group(1) + ": " + m.group(2);
        return null;
    }

    private static List<String> words(String s) {
        List<String> out = new ArrayList<>();
        for (String w : s.toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{M}\\p{N}]+")) {
            if (w.length() > 2 && !"mera meri mere hai kya aur the koi".contains(w)) out.add(w);
        }
        return out;
    }

    public static boolean matches(String note, String query) {
        List<String> n = words(note);
        for (String w : words(query)) {
            if (n.contains(w)) return true;
        }
        return false;
    }

    /** Notes to show the model: the name, matching notes, then the newest, within a small budget. */
    public static String relevant(List<String> notes, String query, int maxChars) {
        List<String> pick = new ArrayList<>();
        for (String n : notes) if (n.startsWith("Naam:") || matches(n, query)) pick.add(n);
        for (int i = notes.size() - 1; i >= 0 && pick.size() < 5; i--) {
            if (!pick.contains(notes.get(i))) pick.add(notes.get(i));
        }
        StringBuilder sb = new StringBuilder();
        for (String n : pick) {
            if (sb.length() + n.length() + 3 > maxChars) continue;
            sb.append("- ").append(n).append('\n');
        }
        return sb.toString();
    }
}
