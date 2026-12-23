package com.test.agent.core;

import java.util.Locale;
import java.util.regex.Pattern;

/** Decides in code what a small model keeps getting wrong: is this talk, or work? */
public final class MessageGate {
    private MessageGate() { }

    private static final String GREETING = "(?:hi+|hello+|hey+|hlo|helo+|namaste|salaam|salam|assalamu ?alaikum"
            + "|good (?:morning|evening|night)|thanks?|thank you|shukriya|bye|kaise ho|kaisa hai|kya haal(?: hai)?"
            + "|tum kaun ho|kaun ho tum|who are you|how are you)";
    private static final Pattern SMALL_TALK = Pattern.compile(
            "^(?:" + GREETING + "(?:\\s+(?:bhai|ji|agent|bro))?[\\s,!?.]*)+$");
    private static final Pattern WORK = Pattern.compile(
            "\\b(?:karo|kardo|kar do|karna|banao|bana|banno|banado|install|run|chalao|chala|dekho|check|likho|fix|theek"
            + "|sahi|file|folder|delete|hatao|download|build|open|kholo|zip|search|server|error|bhejo)\\b");

    private static String low(String s) {
        return s == null ? "" : s.trim().toLowerCase(Locale.ROOT);
    }

    private static boolean has(String text, String regex) {
        return Pattern.compile(regex).matcher(low(text)).find();
    }

    public static boolean smallTalk(String s) {
        return SMALL_TALK.matcher(low(s)).matches();
    }

    public static boolean knowledgeQuestion(String s) {
        return has(s, "\\b(?:kya hota hai|kya hai|what is|samjhao|explain|kaise kaam|difference|farak|why)\\b")
                && !WORK.matcher(low(s)).find();
    }

    public static boolean asksDelete(String s) {
        return has(s, "\\b(?:delete|hatao|hata do|mitao|mita do|remove|uninstall|clean|saaf|udao|rm)\\b");
    }

    public static boolean androidApp(String s) {
        return has(s, "\\b(?:apk|android app)\\b")
                && has(s, "\\b(?:banao|bana|banno|banado|build|chahiye|provide|make|create)\\b");
    }

    public static boolean wantsPython(String s) {
        return has(s, "\\b(?:python|kivy|flask|beeware)\\b");
    }

    /** "kar diya" after the agent asked for a set-up step. */
    public static boolean confirmation(String s) {
        return low(s).matches("(?:haan\\s+)?(?:kar diya|ho gaya|kar liya|chala diya|enable kar diya|done)[\\s.!]*");
    }
}
