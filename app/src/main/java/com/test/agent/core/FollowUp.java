package com.test.agent.core;

import java.util.regex.Pattern;

/** Link requests, and follow-ups such as "image dikhao" or "or koi news". */
public final class FollowUp {
    private static Pattern p(String r) {
        return Pattern.compile(r, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    }

    private static final Pattern LINK = p("\\b(?:links?|url)\\b");
    private static final Pattern WANT = p("\\b(?:do|dedo|de\\s*do|dena|dijiye|chahiye|bhejo|bhej\\s*do|batao|bata\\s*do|dikhao|nikalo|nikal\\s*do|lao|la\\s*do|send|share|give)\\b|\\b(?:links?|url)\\s*$");
    private static final Pattern USE = p("\\b(?:links?|url)\\b.*\\b(?:click|tap|press|dabao|daba\\s*do|kholo|khol\\s*do|open|copy)\\b|\\b(?:is|ye|yeh)\\b.*\\b(?:links?|url)\\b.*\\bshare\\b");
    private static final Pattern TO_SOMEONE = p("\\bko\\b.*\\b(?:links?|url)\\s+(?:bhejo|bhej\\s*do|send|share)|\\bwhatsapp\\b");
    private static final Pattern NOISE = p("\\b(?:links?|url|website|site|web|browser|chrome|google|search|net|internet|open|on|kholo|mat|maat|nahin|nahi|karo|kar|karke|kardo|karna|do|de|dedo|dena|dijiye|chahiye|bhejo|bhej|batao|bata|dikhao|dikha|send|share|give|show|images?|photos?|pics?|pictures?|tasveer|news|khabar|khabrein|aur|or|koi|bhi|more|another|next|dusra|dusri|doosra|doosri|aaj|abhi|latest|taza|taaza|naya|nayi|kaisa|kaisi|kaise|dikhta|dikhti|lagta|lagti|kya|kaun|hai|hain|h|tha|thi|ye|yeh|iska|iski|iske|uska|uski|uske|isko|usko|wala|wali|ka|ki|ke|ko|se|pe|par|me|mein|mujhe|muje|hame|please|plz|bhai|yaar|zara|jara|na|ab|to|toh|jo|the|a|of|sirf|bas|direct|seedha|chal|sake|sakta|sakti|bare|baare|dono|saat|sath|saath|bola|boli|batya|dekho|dekh|deke)\\b");
    private static final Pattern MARK = p("\\b(?:images?|photos?|pics?|pictures?|tasveer|news|khabar|khabrein|search|aur|or|more)\\b");
    private static final Pattern PICTURES = p("\\b(?:images?|photos?|pics?|pictures?|tasveer)\\b");

    public static boolean isLinkRequest(String t) {
        return LINK.matcher(t).find() && WANT.matcher(t).find() && !USE.matcher(t).find() && !TO_SOMEONE.matcher(t).find();
    }

    /** What the message is about, without the asking words. Empty means "the same thing as before". */
    public static String subject(String t) {
        String s = t.replaceAll("(?i)\\bopen[\\s-]*(weight|source)", "open_$1");
        s = NOISE.matcher(s).replaceAll(" ").replace("open_", "open ");
        return s.replaceAll("[?!,]+|\\.(?!\\w)", " ").replaceAll("\\s+", " ").trim();
    }

    public static boolean isFollowUp(String t) {
        return subject(t).isEmpty() && MARK.matcher(t).find();
    }

    public static boolean wantsPictures(String t) {
        return PICTURES.matcher(t).find();
    }
}
