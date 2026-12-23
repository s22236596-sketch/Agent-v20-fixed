package com.test.agent.core;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** WhatsApp nicknames, and which chats may be sent to without asking again. */
public final class Contacts {
    public static final class C {
        public final String nick, title;
        public final boolean trusted;

        C(String nick, String title, boolean trusted) {
            this.nick = nick;
            this.title = title;
            this.trusted = trusted;
        }
    }

    public final List<C> list = new ArrayList<>();

    public static Contacts parse(String saved) {
        Contacts c = new Contacts();
        for (String line : saved.split("\n")) {
            String[] f = line.split("\t");
            if (f.length == 3) c.list.add(new C(f[0], f[1], f[2].equals("1")));
        }
        return c;
    }

    public String text() {
        StringBuilder s = new StringBuilder();
        for (C c : list) s.append(c.nick).append('\t').append(c.title).append('\t').append(c.trusted ? "1" : "0").append('\n');
        return s.toString();
    }

    private static String tidy(String s) {
        return s.replaceAll("[\\t\\n]", " ").trim();
    }

    public C find(String nick) {
        for (C c : list) if (c.nick.equalsIgnoreCase(nick.trim())) return c;
        return null;
    }

    public void remove(String nick) {
        list.removeIf(c -> c.nick.equalsIgnoreCase(nick.trim()));
    }

    public void put(String nick, String title, boolean trusted) {
        remove(nick);
        if (!tidy(nick).isEmpty() && !tidy(title).isEmpty()) list.add(new C(tidy(nick), tidy(title), trusted));
    }

    /** The name to search for in WhatsApp. */
    public String title(String nick) {
        C c = find(nick);
        return c == null ? nick : c.title;
    }

    /** True only when this exact chat was approved for this nickname before. */
    public boolean trusted(String nick, String chat) {
        C c = find(nick);
        return c != null && c.trusted && chat != null && c.title.equalsIgnoreCase(chat.trim());
    }

    private static Pattern p(String r) {
        return Pattern.compile(r, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    }

    private static final Pattern NICK = p("^(.+?)\\s+(?:ka|ki)\\s+nick\\s*name\\s+(.+?)(?:\\s+(?:hai|h))?$");
    private static final Pattern NAMED = p("^(.+?)\\s+(?:ka|ki)\\s+(?:whatsapp\\s+(?:(?:pe|par|wala)\\s+)?)?(?:naam|name)\\s+(?:whatsapp\\s+(?:pe|par|me|mein)\\s+)?(.+?)\\s+(?:hai|h)$");
    private static final Pattern SAVED = p("^(.+?)\\s+(?:ko\\s+)?whatsapp\\s+(?:pe|par|me|mein)\\s+(.+?)\\s+(?:naam|name)\\s+se\\s+(?:save\\s+)?(?:hai|h)$");
    private static final Pattern SEND = p("^(.+?)\\s+ko\\s+(?:.+?\\s+(?:bhejo|bhej\\s*do|bol\\s*do|bolo|keh\\s*do|send\\s*karo|send\\s*kar\\s*do)|(?:message|msg|bol\\s*do|bolo|keh\\s*do)\\b.*)$");

    /** "Mom ka nickname ammi hai" and similar: returns {nickname, WhatsApp name}, else null. */
    public static String[] teach(String text) {
        String t = CommandRouter.clean(text);
        if (t.matches("(?i).*\\b(?:kya|kaun|kaise)\\b.*") || t.endsWith("?")) return null;
        Matcher m = NICK.matcher(t);
        if (m.matches()) return new String[]{m.group(2), m.group(1)};
        m = SAVED.matcher(t);
        if (m.matches()) return new String[]{m.group(1), m.group(2)};
        m = NAMED.matcher(t);
        if (m.matches() && t.toLowerCase().contains("whatsapp")) return new String[]{m.group(1), m.group(2)};
        return null;
    }

    /** A message to a known nickname means WhatsApp even when the app is not named. */
    public String withWhatsApp(String text) {
        String t = CommandRouter.clean(text);
        if (t.toLowerCase().contains("whatsapp")) return text;
        Matcher m = SEND.matcher(t);
        return m.matches() && find(m.group(1)) != null ? "whatsapp pe " + t : text;
    }
}
