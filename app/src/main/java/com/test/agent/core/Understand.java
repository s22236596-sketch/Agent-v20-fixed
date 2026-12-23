package com.test.agent.core;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** First look at a message: is it about the current task, an old one, memory, a later time, or new work? */
public final class Understand {
    public enum Kind { STOP, STOP_ALL, STATUS, HISTORY, REPEAT, CONTINUE, MEM_ADD, MEM_LIST, MEM_FORGET, MEM_CLEAR, SCHEDULE, URGENT, NORMAL }

    public static final class Result {
        public final Kind kind;
        public final String rest;
        public final long delayMs;

        Result(Kind kind, String rest, long delayMs) {
            this.kind = kind;
            this.rest = rest;
            this.delayMs = delayMs;
        }
    }

    private static Pattern p(String r) {
        return Pattern.compile(r, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    }

    private static final Pattern STOP_ALL = p("^(?:sab(?:\\s+kuch)?\\s+(?:roko|rok\\s*do|band\\s*karo|cancel(?:\\s*karo)?)|stop\\s+all)$");
    private static final Pattern STOP = p("^(?:ruko|ruk\\s*ja(?:o)?|stop(?:\\s+karo)?|band\\s*karo|bas(?:\\s+karo)?|cancel(?:\\s+karo)?|roko|rok\\s*do|mat\\s*karo|rehne\\s*do)$");
    private static final Pattern STATUS = p("^(?:status(?:\\s+(?:batao|kya\\s+hai))?|(?:abhi\\s+)?kya\\s+(?:kar|chal)\\s+(?:rahe|raha|rahi)\\s+(?:ho|hai|h)|kitna\\s+(?:hua|baki|baaki)(?:\\s+hai)?|kaha(?:n)?\\s+tak\\s+(?:hua|pahu[n]?cha)|(?:kaam\\s+)?ho\\s+gaya\\s+kya)\\??$");
    private static final Pattern HISTORY = p("^(?:(?:mera\\s+)?(?:pichla|pichle|purana|purane|aakhri|last)\\s+(?:kaam|task|sawaa?l|command)s?(?:\\s+(?:kya\\s+(?:tha|the)|kab\\s+(?:tha|kiya)|dikhao|batao))?|maine\\s+(?:kab\\s+)?kya\\s+(?:pucha|poocha|kaha|bola)(?:\\s+tha)?|history(?:\\s+dikhao)?)\\??$");
    private static final Pattern REPEAT = p("^(?:(?:wahi|vahi|same)\\s+(?:kaam\\s+)?)?(?:(?:phir|fir)\\s+se|dobara|repeat)(?:\\s+(?:karo|kar\\s*do|chalao))?$");
    private static final Pattern CONTINUE = p("^(?:aage\\s+(?:karo|badho)|continue(?:\\s+karo)?|jaa?ri\\s+rakho|wahi\\s+se\\s+(?:karo|shuru\\s+karo))$");
    private static final Pattern MEM_CLEAR = p("^(?:sab(?:\\s+kuch)?\\s+(?:bhool|bhul)\\s+jao|(?:memory|yaad)\\s+(?:saaf|clear|delete)\\s*(?:karo|kar\\s*do)?)$");
    private static final Pattern MEM_LIST = p("^(?:(?:tumhe\\s+|aapko\\s+)?(?:mere\\s+baare\\s+me\\s+)?kya(?:\\s+kya)?\\s+yaad\\s+hai|memory\\s+dikhao|mere\\s+baare\\s+me\\s+kya\\s+(?:pata|jante)\\s*(?:hai|ho)?)\\??$");
    private static final Pattern MEM_ADD_A = p("^(?:yaad\\s+(?:rakh(?:na|o)?(?:\\s+lo)?|kar\\s*lo)|remember)\\s*(?:ki\\s+|that\\s+|:\\s*)?(.+)$");
    private static final Pattern MEM_ADD_B = p("^(.+?)[,\\s]+(?:(?:ye|isko|ise)\\s+)?yaad\\s+rakh(?:na|o|\\s+lo|\\s+lena)$");
    private static final Pattern MEM_FORGET = p("^(?:(.+?)\\s+(?:wali\\s+baat\\s+)?(?:ko\\s+)?(?:(?:bhool|bhul)\\s+(?:jao|ja)|memory\\s+se\\s+(?:hatao|hata\\s*do))|forget\\s+(.+))$");
    private static final Pattern URGENT = p("^(?:sab\\s+chho?d\\s*(?:ke|kar)|ruk\\s*(?:ke|kar)\\s+pehle|abhi\\s+turant)[\\s,:]+(.+)$");
    private static final Pattern AFTER = p("^(?:is|us)ke\\s+baad[\\s,:]+(.+)$");
    private static final String UNIT = "(second|sec|minute|min|ghante|ghanta|hour)s?";
    private static final Pattern IN_A = p("^(\\d{1,4})\\s*" + UNIT + "\\s+(?:ke\\s+)?(?:baad|bad|me|mein)\\s+(.+)$");
    private static final Pattern IN_B = p("^(.+?)\\s+(\\d{1,4})\\s*" + UNIT + "\\s+(?:ke\\s+)?(?:baad|bad)$");
    private static final Pattern AT = p("^(?:aaj\\s+)?(?:(subah|dopahar|shaam|sham|raat)\\s+)?(\\d{1,2})(?:[:.](\\d\\d))?\\s*baje\\s+(.+)$");

    private static Result of(Kind k) {
        return new Result(k, "", 0);
    }

    private static long unit(String u) {
        String x = u.toLowerCase(java.util.Locale.ROOT);
        return x.startsWith("s") ? 1000L : x.startsWith("m") ? 60_000L : 3_600_000L;
    }

    /** nowSeconds is the time of day, used for "6 baje". */
    public static Result read(String raw, int nowSeconds) {
        String t = CommandRouter.clean(raw);
        Matcher m;
        if (STOP_ALL.matcher(t).matches()) return of(Kind.STOP_ALL);
        if (STOP.matcher(t).matches()) return of(Kind.STOP);
        if (STATUS.matcher(t).matches()) return of(Kind.STATUS);
        if (HISTORY.matcher(t).matches()) return of(Kind.HISTORY);
        if (REPEAT.matcher(t).matches()) return of(Kind.REPEAT);
        if (CONTINUE.matcher(t).matches()) return of(Kind.CONTINUE);
        if (MEM_CLEAR.matcher(t).matches()) return of(Kind.MEM_CLEAR);
        if (MEM_LIST.matcher(t).matches()) return of(Kind.MEM_LIST);
        if ((m = MEM_ADD_A.matcher(t)).matches() || (m = MEM_ADD_B.matcher(t)).matches()) {
            return new Result(Kind.MEM_ADD, m.group(1).trim(), 0);
        }
        if ((m = MEM_FORGET.matcher(t)).matches()) {
            return new Result(Kind.MEM_FORGET, (m.group(1) != null ? m.group(1) : m.group(2)).trim(), 0);
        }
        if ((m = URGENT.matcher(t)).matches()) return new Result(Kind.URGENT, m.group(1), 0);
        if ((m = IN_A.matcher(t)).matches()) {
            return new Result(Kind.SCHEDULE, m.group(3), Long.parseLong(m.group(1)) * unit(m.group(2)));
        }
        if ((m = IN_B.matcher(t)).matches()) {
            return new Result(Kind.SCHEDULE, m.group(1), Long.parseLong(m.group(2)) * unit(m.group(3)));
        }
        if ((m = AT.matcher(t)).matches() && !m.group(4).matches("(?i).*\\b(?:kya|kyu|kaise|kaun)\\b.*")) {
            int h = Integer.parseInt(m.group(2));
            int min = m.group(3) == null ? 0 : Integer.parseInt(m.group(3));
            if (h <= 23 && min <= 59) return new Result(Kind.SCHEDULE, m.group(4), until(m.group(1), h, min, nowSeconds));
        }
        if ((m = AFTER.matcher(t)).matches()) return new Result(Kind.NORMAL, m.group(1), 0);
        return new Result(Kind.NORMAL, raw.trim(), 0);
    }

    private static long until(String part, int h, int min, int now) {
        int day = 24 * 3600;
        if (part != null) {
            String x = part.toLowerCase(java.util.Locale.ROOT);
            if (x.equals("subah")) h = h % 12;
            else if (x.equals("raat")) h = h == 12 ? 0 : h < 5 ? h : h % 12 + 12;
            else h = h % 12 + 12;
        }
        int wait = Math.floorMod(h * 3600 + min * 60 - now, day);
        if (part == null && h >= 1 && h <= 12) {
            wait = Math.min(wait, Math.floorMod((h + 12) % 24 * 3600 + min * 60 - now, day));
        }
        return (wait == 0 ? day : wait) * 1000L;
    }
}
