package com.test.agent.core;

import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Rule based Hinglish command reader. A 2B model is weak at picking tools,
 * so common commands are handled here and work even without a model.
 */
public final class CommandRouter {
    public enum Kind { ACTIONS, AGENT, CHAT }

    public static final class Plan {
        public final Kind kind;
        public final List<Action> actions;

        Plan(Kind kind, List<Action> actions) {
            this.kind = kind;
            this.actions = actions;
        }
    }

    private static final int F = Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE;

    private static Pattern p(String regex) {
        return Pattern.compile(regex, F);
    }

    private static final String BEFORE = "\\s+(?:pe|par|me|mein|kholo|khol|open)\\b";
    private static final String DO = "(?:\\s*(?:kar\\s*do|kardo|karo|karna|kar|do|de|dena|dijiye|karke))?";
    private static final String OPEN = "(?:kholo|khol\\s*do|khol|open\\s*karo|open\\s*kar\\s*do|open|on\\s*kar(?:o|\\s*do|\\s*de)?|start\\s*kar(?:o|\\s*do)|khol\\s*de|kholna|chalu\\s*kar\\s*do|chalu\\s*karo|launch\\s*karo|launch)";
    private static final String ON = "(?:\\s+(?:pe|par|me|mein|mai)(?:\\s+(?:jaake|jake|jaakar|jakar|ja\\s*kar))?)";

    private static final Pattern URL = p("\\b((?:https?://)\\S+|(?:www\\.)?[a-z0-9][a-z0-9-]*(?:\\.[a-z0-9-]+)*\\.(?:com|in|org|net|io|co|ai|app|dev|edu|gov)(?:/\\S*)?)");
    private static final Pattern SITE_SEARCH = p("^(youtube|google|amazon|flipkart|wikipedia)(?:\\.com|\\.in)?" + ON + "\\s+(.+?)\\s+(?:search" + DO + "|dhundo|dhoondo|chalao|chala\\s*do|bajao|dikhao|lagao|laga\\s*do)$");
    private static final Pattern DOMAIN_SEARCH = p("^(\\S+\\.\\S+)" + ON + "\\s+(.+?)\\s+(?:search" + DO + "|dhundo|dhoondo)$");
    private static final Pattern BROWSER_SEARCH = p("^(?:browser|chrome)" + ON + "\\s+(.+?)\\s+(?:search" + DO + "|dhundo|dhoondo)$");
    private static final Pattern OPEN_END = p("^(.+?)\\s+(?:app\\s+|website\\s+|site\\s+)?" + OPEN + "$");
    private static final Pattern OPEN_START = p("^(?:open|launch)\\s+(.+?)$");
    private static final Pattern TAP_END = p("^(.+?)\\s+(?:(?:button|option|link)\\s+)?(?:(?:pe|par|ko)\\s+)?(?:click|tap|press|dabao|daba\\s*do|dabaao)" + DO + "$");
    private static final Pattern TAP_START = p("^(?:click|tap|press)\\s+(?:on\\s+)?(.+)$");
    private static final Pattern TYPE_END = p("^(.+?)\\s+(?:likho|likh\\s*do|type\\s*karo|type\\s*kar\\s*do|type)$");
    private static final Pattern TYPE_START = p("^type\\s+(.+)$");
    private static final Pattern DOWN = p("^(?:thoda\\s+)?(?:(?:neeche|niche|nichay|down)\\s+(?:ki\\s+taraf\\s+)?(?:scroll" + DO + "|jao)|scroll\\s+down)$");
    private static final Pattern UP = p("^(?:thoda\\s+)?(?:(?:upar|uper|oopar|up)\\s+(?:ki\\s+taraf\\s+)?(?:scroll" + DO + "|jao)|scroll\\s+up)$");
    private static final Pattern BACK = p("^(?:go\\s+)?(?:back|wapas|vapas|peeche|piche)(?:\\s+(?:jao|ja|aao|karo))?$");
    private static final Pattern HOME = p("^(?:go\\s+)?home(?:\\s+screen)?(?:\\s+(?:pe|par))?(?:\\s+(?:jao|ja|karo))?$");
    private static final Pattern RECENTS = p("^recent(?:s|\\s+apps)?(?:\\s+(?:dikhao|" + OPEN + "))?$");
    private static final Pattern NOTIF = p("^notifications?(?:\\s+(?:dikhao|" + OPEN + "))$");
    private static final Pattern WAIT = p("^(?:thoda\\s+)?(?:wait|ruko|ruk\\s*jao)(?:\\s+karo)?$");
    private static final Pattern INSTALL = p("\\b(?:apk)\\b.*\\binstall\\b|\\binstall\\b.*\\bapk\\b|\\.apk\\b.*\\binstall\\b|\\binstall\\b.*\\.apk\\b");
    private static final Pattern QUESTION = p("\\b(?:kaise|kese|kyu|kyun|kyo|why|how|matlab|samjhao|samjha\\s*do|batao|bata\\s*do)\\b|^(?:kya|what|who|kaun)\\b|\\?\\s*$");
    private static final Pattern SCREEN_WORDS = p("\\b(?:screen|page|website|site|app|browser|chrome|form|login|cart)\\b");
    private static final Pattern VERB_WORDS = p("\\b(?:karo|kar\\s*do|kardo|kholo|dabao|bharo|bhar\\s*do|chalao|lagao|select|add|jao|bhejo|download|click)\\b");

    private static final String DOKAR = "(?:\\s+(?:karo|kar\\s*do|kardo|kar\\s*de|kar|karna|karke|kijiye|do))?";
    private static final Pattern ACCESS = p("^accessibility\\s+(?:on|settings?|kholo|chalu).*$");
    private static final Pattern SKIP_AD = p("^(?:ad\\s+skip|skip\\s+ad)(?:\\s+(?:karo|kar\\s*do|kardo|do))?$");
    private static final Pattern READ = p("^(?:(?:is|ye|meri)\\s+)?screen\\s+(?:(?:pe|par|me)\\s+kya\\s+(?:likha\\s+)?(?:hai|h)|padho|padh\\s*do|padhkar\\s+batao|read" + DOKAR + ")\\??$");
    private static final Pattern INSTALL_STORE = p("^(?:(?:play\\s*store)(?:\\s+(?:se|me|pe))\\s+(.+?)|(.+?)\\s+play\\s*store\\s+(?:se|me|pe))\\s+(?:install|download)" + DOKAR + "$");
    private static final Pattern INSTALL_END = p("^(.+?)\\s+(?:app\\s+|application\\s+)?(?:ko\\s+)?install" + DOKAR + "$");
    private static final Pattern INSTALL_START = p("^install\\s+(.+?)(?:\\s+app)?" + DOKAR + "$");
    private static final Pattern BROWSER_OPEN = p("^(?:browser|chrome)" + ON + "\\s+(.+?)\\s+" + OPEN + "$");
    private static final Pattern PLAYWORD = p("(?:chalao|chala\\s*do|lagao|laga\\s*do|bajao|baja\\s*do|play\\s*karo)$");
    private static final Pattern LEFT = p("^(?:left|baaye|baye)\\s+(?:swipe|scroll)" + DOKAR + "$|^swipe\\s+left$");
    private static final Pattern RIGHT = p("^(?:right|daaye|daye)\\s+(?:swipe|scroll)" + DOKAR + "$|^swipe\\s+right$");
    private static final Pattern JUST_OPEN = p("^(?:(?:usko|use|isko|ise)\\s+)?" + OPEN + "$");

    private static final Pattern FILLER = p("^(?:please|plz|pls|zara|jara|bhai|bro|ek\\s+kaam\\s+karo|ab|mera|mere\\s+liye)\\s+|\\s+(?:please|plz|pls|na|yaar|bhai)$");
    private static final Pattern PERM_NOTE = p("\\s*(?:(?:aur|but|lekin)\\s+)?(?:har\\s+(?:step|baar)\\s+)?(?:(?:mujhse|mujhe)\\s+)?(?:(?:permission|parmission|parmision)\\s+(?:lekar|leke|le\\s*kar|lena|maang\\s*kar|maangna|mang\\s*ke)|(?:puch|pooch|poochh|puchh)\\s*(?:kar|ke)(?:\\s+karna)?|ask\\s+(?:me\\s+)?(?:first|before))\\s*");
    private static final Pattern SEQ = p("\\s*(?:,|\\bauru?\\s+(?:phir|fir)\\b|\\buske\\s+baad\\b|\\band\\s+then\\b|\\bphir\\b|\\bfir\\b|\\bthen\\b|\\baur\\b)\\s*|(?<=\\b(?:karo|kholo|chalao|lagao|jao|dabao|bhejo|do))\\s+or\\s+");

    /** True only when the user's own message asks to be consulted. */
    private static final Pattern TERMUX_WEB = p("^(?=.*\\btermux\\b)(?=.*\\b(?:chrome|browser|website)\\b)(?=.*\\b(?:install|download)\\b)(?!.*play\\s*store)");
    private static final Pattern MAYBE = p("\\b(?:karo|kro|kardo|krdo|chahiye|chala\\w*|laga\\w*|dikha\\w*|khol\\w*|band|bhej\\w*|on|off|open|start|play|install|download|search|click|send|set|call|bol\\w*|message|msg)\\b");

    /** Worth asking the model whether this is a phone command. */
    public static boolean maybeCommand(String text) {
        return MAYBE.matcher(text.replaceAll("(?i)open[\\s-]*(?:weight|source)", "")).find();
    }

    /** Reads the model's one-line answer; null means it is ordinary chat. */
    public static Plan fromModel(String answer) {
        String line = answer.trim().split("\n")[0].replaceAll("[`\"*]", "").trim();
        if (line.equalsIgnoreCase("TASK")) return new Plan(Kind.AGENT, Collections.<Action>emptyList());
        Plan plan = route(line);
        return plan.kind == Kind.CHAT ? null : plan;
    }

    private static final String SENDW = "\\s+(?:bhejo|bhej\\s*do|send\\s*karo|send\\s*kar\\s*do|send|bol\\s*do|bolo)$";
    private static final Pattern WA_FIRST = p("^whatsapp(?:\\s+(?:pe|par|me|mein))?\\s+(.+?)\\s+ko\\s+(.+?)" + SENDW);
    private static final Pattern WA_NAME = p("^(.+?)\\s+ko\\s+whatsapp\\s+(?:pe|par|me|mein)\\s+(.+?)" + SENDW);
    private static final Pattern APP_SEARCH = p("^(.{2,25}?)\\s+(?:me|mein|pe|par)\\s+(.+?)\\s+search(?:\\s*(?:karo|kar\\s*do))?$");

    private static final String MSG = "\\s+(?:message|msg)\\s+(?:karo|kar\\s*do|bhejo|bhej\\s*do)\\s+(?:ki\\s+)?(.+)$";
    private static final Pattern WA_MSG = p("^(?:whatsapp\\s+(?:pe|par|me|mein)\\s+)?(.+?)\\s+ko\\s+(?:whatsapp\\s+(?:pe\\s+|par\\s+|me\\s+)?)?" + MSG.substring(3));
    private static final Pattern WA_EN = p("^send\\s+(.+?)\\s+to\\s+(.+?)\\s+(?:on|in)\\s+whatsapp$");

    private static final Pattern WA_SAY = p("^(?:whatsapp\\s+(?:pe|par|me|mein)\\s+)?(.+?)\\s+ko\\s+(?:whatsapp\\s+(?:pe|par|me|mein)\\s+)?(?:bol\\s*do|bolo|keh\\s*do|likho|likh\\s*do|bhej\\s*do|bhejo)\\s+ki\\s+(.+)$");
    private static final Pattern NEGATED = p("(?:\\b(?:website|site|browser|chrome|app)\\s+)?(?:\\b(?:on|open|kholo|khol)\\s+)?\\b(?:mat|maat)\\s+(?:karo|kholo|karna|kholna|kar)\\b");
    private static final Pattern MCP_SETUP = p("\\bmcp\\s+(?:server\\s+)?(?:ko\\s+)?(?:set\\s*-?\\s*up|banao|bana\\s*do|lagao|laga\\s*do|chalu|start|chalao|install)\\b|\\bset\\s*-?\\s*up\\b.*\\bmcp\\b|^termux\\s+set\\s*-?\\s*up(?:\\s+karo)?$");
    private static final Pattern TERMUX_IN = p("^termux\\s+(?:me|mein|pe|par|mai|main)\\b");
    private static final Pattern THEN_FIND = p("^(?:(?:usme|isme|waha|wahan)\\s+(?:pe\\s+)?)?(.+?)\\s+(search(?:\\s*(?:karo|kar\\s*do))?|dhundo|chalao|lagao|bajao)$");

    private static final Pattern HERE = p("^(?:(?:is\\s*me|ismein|is\\s+mein|yaha[n]?\\s+(?:pe|par)|yahan|ab|usme|us\\s+me)\\s+)+");
    private static final Pattern IN_SEND = p("^(?:(?:ye|isko|message)\\s+)?(?:send|bhej)(?:\\s*(?:karo|kar\\s*do|kardo|do|de))?$");
    private static final Pattern IN_SEARCH_ONLY = p("^search(?:\\s*(?:karo|kar\\s*do|kardo))?$");
    private static final Pattern IN_SEARCH = p("^(?:search\\s+(?:karo\\s+|kar\\s+)?(.+)|(.+?)\\s+(?:search(?:\\s*(?:karo|kar\\s*do|kardo))?|dhundo|dhoondo|dhundh?\\s*do))$");
    private static final Pattern IN_BUTTON = p("^(?:(?:video|post|song|gaana|reel|isko|ise|ye)\\s+)?(like|subscribe|share|comment|follow|pause|play|mute|unmute|download|save|copy|skip)(?:\\s+(?:video|post|song|ad|button))?(?:\\s*(?:karo|kar\\s*do|kardo|do))?$");
    private static final Pattern IN_SHOW = p("^(comment|description|menu|status)s?\\s+(?:dikhao|dekho|kholo)$");
    private static final Pattern IN_NEXT = p("^(?:next|agla|agli)(?:\\s+(wala|wali|video|reel|short|song|gaana|page))?(?:\\s+(?:karo|chalao|dikhao|lagao|bajao))?$");
    private static final Pattern IN_FIRST = p("^(?:pehla|pehli|pahla|pahli|first)(?:\\s+(?:wala|wali))?(?:\\s+(?:video|song|gaana))?\\s+(?:chalao|kholo|dabao|play\\s*karo|lagao|open\\s*karo|bajao)$");
    private static final Pattern IN_PLAY = p("^(.+?\\b(?:songs?|gaana|gaane|videos?|music))\\s+(?:chalao|bajao|lagao|chala\\s*do|baja\\s*do|laga\\s*do)$");
    private static final Pattern IN_TYPE = p("^(?:(?:likho|type\\s+karo|type)\\s+(?:ki\\s+)?(.+)|(.+?)\\s+(?:likho|likh\\s*do|type\\s*karo|type\\s*kar\\s*do))$");
    private static final Pattern WRITING = p("\\b(?:application|letter|email|essay|poem|code|story|kahani|kavita|caption|paragraph|joke|shayari|recipe|plan)\\b");
    private static final Pattern IN_TAP = p("^(.+?)(?:\\s+(?:button|option|icon|tab))?(?:\\s+(?:pe|par|ko))?\\s+(?:click|tap|press|dabao|daba\\s*do|select|choose|chuno|kholo|khol\\s*do|open\\s*karo|open)(?:\\s*(?:karo|kar\\s*do|kardo|do))?$");
    private static final Pattern TALK = p("\\b(?:bata|batao|samjha|samjhao|suna|sunao|likh|baat|batt|translate|explain|summary|calculate|hisab)(?:\\s+(?:karo|kar\\s*do|do))?$");
    private static final Pattern ORDER = p("(?:karo|kar\\s*do|kardo|karna|karein|kijiye|dabao|bharo|bhar\\s*do|chalao|lagao|kholo|bhejo|chuno|hatao|hata\\s*do|mitao|daalo|dalo|daal\\s*do|dal\\s*do|nikalo|badlo|badal\\s*do)$");

    /** A command from the floating chat is about the app on screen. Null means it is just talk. */
    public static Plan inApp(String raw) {
        String text = clean(HERE.matcher(clean(raw)).replaceAll(""));
        if (text.isEmpty() || QUESTION.matcher(text).find()) return null;
        Matcher m;
        if (IN_SEND.matcher(text).matches()) return actions(new Action(Action.Type.SEND));
        if (IN_SEARCH_ONLY.matcher(text).matches()) return actions(new Action(Action.Type.TAP, "search"));
        if ((m = IN_BUTTON.matcher(text)).matches()) return actions(new Action(Action.Type.TAP, m.group(1).toLowerCase(Locale.ROOT)));
        if ((m = IN_SHOW.matcher(text)).matches()) return actions(new Action(Action.Type.TAP, m.group(1).toLowerCase(Locale.ROOT)));
        if ((m = IN_NEXT.matcher(text)).matches()) {
            boolean song = m.group(1) != null && m.group(1).matches("(?i)song|gaana");
            return actions(song ? new Action(Action.Type.TAP, "next") : new Action(Action.Type.SCROLL_DOWN));
        }
        if (IN_FIRST.matcher(text).matches()) return actions(new Action(Action.Type.PLAY_FIRST));
        if (TALK.matcher(text).find()) return null;
        if ((m = IN_PLAY.matcher(text)).matches()) {
            return new Plan(Kind.ACTIONS, list(new Action(Action.Type.SEARCH_BOX, m.group(1)),
                    new Action(Action.Type.WAIT), new Action(Action.Type.PLAY_FIRST)));
        }
        if ((m = IN_SEARCH.matcher(text)).matches()) {
            return actions(new Action(Action.Type.SEARCH_BOX, m.group(1) != null ? m.group(1) : m.group(2)));
        }
        if ((m = IN_TYPE.matcher(text)).matches()) {
            String v = m.group(1) != null ? m.group(1) : m.group(2);
            return WRITING.matcher(v).find() ? null : actions(new Action(Action.Type.TYPE, unquote(v)));
        }
        if ((m = IN_TAP.matcher(text)).matches()) {
            String target = m.group(1).replaceAll("(?i)\\s+(?:(?:ki|ka|wali|wala)\\s+)?(?:chat|video|profile|folder)$", "").trim();
            if (target.split("\\s+").length <= 4) return actions(new Action(Action.Type.TAP, unquote(target)));
        }
        if (ORDER.matcher(text).find() && !WRITING.matcher(text).find() && text.split("\\s+").length > 1) return new Plan(Kind.AGENT, Collections.<Action>emptyList());
        return null;
    }

    /** Adds what people usually leave out when typing or pasting an MCP URL. */
    public static String mcpUrl(String url) {
        String u = url.replaceAll("\\s", "").replace("0.0.0.0", "127.0.0.1");
        if (u.isEmpty() || u.matches("(?i)^https?://.*")) return u;
        return (u.matches("(?i)^(?:127\\.0\\.0\\.1|localhost)(?:[:/].*)?$") ? "http://" : "https://") + u;
    }

    public static boolean wantsPermission(String text) {
        Matcher m = PERM_NOTE.matcher(text);
        return m.find() && !m.group().trim().isEmpty();
    }

    public static Plan route(String raw) {
        String text = clean(PERM_NOTE.matcher(raw).replaceAll(" "));
        text = clean(NEGATED.matcher(text).replaceAll(" "));
        if (text.isEmpty()) return chat();

        Matcher m;
        if (SKIP_AD.matcher(text).matches()) return actions(new Action(Action.Type.TAP, "skip"));
        if (ACCESS.matcher(text).matches()) return actions(new Action(Action.Type.ACCESS));
        if (READ.matcher(text).matches()) return actions(new Action(Action.Type.READ_SCREEN));
        // Shell commands keep their own commas and words, so they are read before splitting.
        String wt = !text.contains(" ko ") ? text : text.replaceAll(
                "(?i)^whatsapp\\s+(?:open\\s*karo|on\\s*karo|khol\\s*ke|kholkar|kholo|khol|open)\\s+(?:(?:aur|or|phir|fir|and)\\s+)?", "whatsapp pe ");
        boolean onWhatsApp = wt.toLowerCase(Locale.ROOT).contains("whatsapp");
        Matcher wa;
        String name = null, body = null;
        if (onWhatsApp && ((wa = WA_MSG.matcher(wt)).matches() || (wa = WA_SAY.matcher(wt)).matches())) {
            name = wa.group(1);
            body = wa.group(2);
        } else if ((wa = WA_FIRST.matcher(wt)).matches() || (wa = WA_NAME.matcher(wt)).matches()) {
            name = wa.group(1);
            body = wa.group(2);
        } else if (onWhatsApp && (wa = WA_EN.matcher(wt)).matches()) {
            name = wa.group(2);
            body = wa.group(1);
        }
        if (name != null) {
            return new Plan(Kind.ACTIONS, list(new Action(Action.Type.OPEN_TARGET, "whatsapp"),
                    new Action(Action.Type.TAP, "search"), new Action(Action.Type.TYPE, name), new Action(Action.Type.WAIT),
                    new Action(Action.Type.TAP_CONTACT, name), new Action(Action.Type.WAIT),
                    new Action(Action.Type.TYPE, body), new Action(Action.Type.SEND, name + ": " + body)));
        }
        if (MCP_SETUP.matcher(text).find() && !QUESTION.matcher(text).find()) return actions(new Action(Action.Type.MCP_SETUP));
        if (TERMUX_IN.matcher(text).find() && !QUESTION.matcher(text).find()) {
            return new Plan(Kind.AGENT, Collections.<Action>emptyList());
        }
        if (TERMUX_WEB.matcher(text).find() && !QUESTION.matcher(text).find()) {
            return actions(new Action(Action.Type.INSTALL_GITHUB, "termux"));
        }
        if (INSTALL.matcher(text).find() && !QUESTION.matcher(text).find()) {
            Matcher u = URL.matcher(text);
            while (u.find()) {
                if (u.group(1).toLowerCase(Locale.ROOT).contains(".apk")) {
                    return actions(new Action(Action.Type.INSTALL_URL, withScheme(u.group(1))));
                }
            }
            return actions(new Action(Action.Type.INSTALL_PICK));
        }
        if (QUESTION.matcher(text).find()) return chat();

        String[] parts = SEQ.split(text);
        if (parts.length > 1) {
            List<Action> all = new ArrayList<>();
            boolean every = true;
            for (String part : parts) {
                String c = clean(part);
                if (c.isEmpty()) continue;
                List<Action> one = single(c);
                // "x install karo aur phir kholo" opens what was just installed.
                if (JUST_OPEN.matcher(c).matches() && !all.isEmpty()
                        && all.get(all.size() - 1).type.name().startsWith("INSTALL")) {
                    one = list(new Action(Action.Type.OPEN_TARGET, all.get(all.size() - 1).arg));
                }
                // "youtube kholo aur lofi chalao", "spotify kholo aur arijit search karo"
                Matcher f = THEN_FIND.matcher(c);
                if (one == null && !all.isEmpty() && all.get(all.size() - 1).type == Action.Type.OPEN_TARGET && f.matches()) {
                    if (all.get(all.size() - 1).arg.equalsIgnoreCase("youtube")) {
                        all.set(all.size() - 1, new Action(Action.Type.OPEN_URL, searchUrl("youtube", f.group(1))));
                        one = f.group(2).toLowerCase(Locale.ROOT).startsWith("search") || f.group(2).equalsIgnoreCase("dhundo")
                                ? list() : list(new Action(Action.Type.PLAY_FIRST));
                    } else {
                        one = list(new Action(Action.Type.SEARCH_BOX, f.group(1)));
                    }
                }
                if (one == null) {
                    every = false;
                    break;
                }
                all.addAll(one);
            }
            if (every && !all.isEmpty()) return new Plan(Kind.ACTIONS, all);
        }
        // A multi-step sentence we only partly understand goes to the agent, not to a greedy rule.
        boolean multiStep = parts.length > 1 && VERB_WORDS.matcher(text).find()
                && (SCREEN_WORDS.matcher(text).find() || single(clean(parts[0])) != null);
        if (multiStep) return new Plan(Kind.AGENT, Collections.<Action>emptyList());

        List<Action> one = single(text);
        if (one != null) return new Plan(Kind.ACTIONS, one);
        if (SCREEN_WORDS.matcher(text).find() && VERB_WORDS.matcher(text).find()) {
            return new Plan(Kind.AGENT, Collections.<Action>emptyList());
        }
        return chat();
    }

    private static List<Action> single(String s) {
        Matcher m;
        if (DOWN.matcher(s).matches()) return list(new Action(Action.Type.SCROLL_DOWN));
        if (UP.matcher(s).matches()) return list(new Action(Action.Type.SCROLL_UP));
        if (BACK.matcher(s).matches()) return list(new Action(Action.Type.BACK));
        if (HOME.matcher(s).matches()) return list(new Action(Action.Type.HOME));
        if (RECENTS.matcher(s).matches()) return list(new Action(Action.Type.RECENTS));
        if (NOTIF.matcher(s).matches()) return list(new Action(Action.Type.NOTIFICATIONS));
        if (WAIT.matcher(s).matches()) return list(new Action(Action.Type.WAIT));

        if (LEFT.matcher(s).matches()) return list(new Action(Action.Type.SWIPE_LEFT));
        if (RIGHT.matcher(s).matches()) return list(new Action(Action.Type.SWIPE_RIGHT));
        if ((m = INSTALL_STORE.matcher(s)).matches()) {
            return list(new Action(Action.Type.INSTALL_STORE, m.group(1) != null ? m.group(1) : m.group(2)));
        }
        m = INSTALL_END.matcher(s);
        if (!m.matches()) m = INSTALL_START.matcher(s);
        if (m.matches() && m.group(1).trim().split("\\s+").length <= 4) {
            return list(new Action(Action.Type.INSTALL_APP, m.group(1)));
        }

        if ((m = SITE_SEARCH.matcher(s)).matches()) {
            List<Action> out = list(new Action(Action.Type.OPEN_URL, searchUrl(m.group(1), m.group(2))));
            if (m.group(1).equalsIgnoreCase("youtube") && PLAYWORD.matcher(s).find()) {
                out.add(new Action(Action.Type.PLAY_FIRST));
            }
            return out;
        }
        if ((m = BROWSER_OPEN.matcher(s)).matches()) {
            String t = m.group(1).trim();
            return list(new Action(Action.Type.OPEN_URL,
                    URL.matcher(t).matches() ? withScheme(t) : searchUrl("google", t)));
        }
        if ((m = BROWSER_SEARCH.matcher(s)).matches()) {
            return list(new Action(Action.Type.OPEN_URL, searchUrl("google", m.group(1))));
        }
        if ((m = DOMAIN_SEARCH.matcher(s)).matches() && URL.matcher(m.group(1)).matches()) {
            List<Action> out = new ArrayList<>();
            out.add(new Action(Action.Type.OPEN_URL, withScheme(m.group(1))));
            out.add(new Action(Action.Type.WAIT));
            out.add(new Action(Action.Type.SEARCH_BOX, m.group(2)));
            return out;
        }
        if ((m = APP_SEARCH.matcher(s)).matches()) {
            return list(new Action(Action.Type.OPEN_TARGET, m.group(1)), new Action(Action.Type.SEARCH_BOX, m.group(2)));
        }
        m = OPEN_END.matcher(s);
        if (!m.matches()) m = OPEN_START.matcher(s);
        if (m.matches()) {
            String target = m.group(1).replaceAll("(?i)\\s+(?:ko|app|website|site)$", "").trim();
            if (URL.matcher(target).matches()) {
                return list(new Action(Action.Type.OPEN_URL, withScheme(target)));
            }
            if (target.split("\\s+").length <= 3) return list(new Action(Action.Type.OPEN_TARGET, target));
            return null;
        }
        if (URL.matcher(s).matches()) return list(new Action(Action.Type.OPEN_URL, withScheme(s)));

        m = TAP_END.matcher(s);
        if (!m.matches()) m = TAP_START.matcher(s);
        if (m.matches()) return list(new Action(Action.Type.TAP, unquote(m.group(1))));

        m = TYPE_END.matcher(s);
        if (!m.matches()) m = TYPE_START.matcher(s);
        // "email likh do" is a writing request, not typing: require quotes or a short value.
        if (m.matches()) {
            String value = m.group(1).trim();
            boolean quoted = value.matches("^[\"'\u201c\u2018].*[\"'\u201d\u2019]$");
            if (quoted || s.toLowerCase(Locale.ROOT).contains("type")) {
                return list(new Action(Action.Type.TYPE, unquote(value)));
            }
        }
        return null;
    }

    static String clean(String s) {
        String t = s.trim().replaceAll("(?i)\\b(?:wats?app|whatsap+|watsaap|vatsapp)\\b", "whatsapp")
                .replaceAll("(?i)\\b(?:you\\s+tube|u\\s*tube|youtub)\\b", "youtube")
                .replaceAll("(?i)\\bwp(?=" + BEFORE + ")", "whatsapp").replaceAll("(?i)\\byt(?=" + BEFORE + ")", "youtube")
                .replaceAll("(?i)\\bfb(?=" + BEFORE + ")", "facebook").replaceAll("(?i)\\bkr(?=\\s+(?:do|de)\\b)", "kar")
                .replaceAll("(?i)\\b(?:term[ae]x|tarmux)\\b", "termux")
                .replaceAll("(?i)\\bdownloaded\\s+", "").replaceAll("(?i)\\bte+mux\\b", "termux").replaceAll("(?i)\\b(?:github|website)\\s+(?:se|from)\\s+", "").replaceAll("(?i)\\bkro\\b", "karo").replaceAll("(?i)\\bkrd([oe])\\b", "kar d$1")
                .replaceAll("\\s+", " ").replaceAll("[.!\u0964]+$", "").trim();
        String before;
        do {
            before = t;
            t = FILLER.matcher(t).replaceAll("").trim();
        } while (!before.equals(t));
        return t;
    }

    private static String unquote(String s) {
        return s.trim().replaceAll("^[\"'\u201c\u2018]+|[\"'\u201d\u2019]+$", "");
    }

    public static String withScheme(String url) {
        return url.toLowerCase(Locale.ROOT).startsWith("http") ? url : "https://" + url;
    }

    static String searchUrl(String site, String query) {
        String q;
        try {
            q = URLEncoder.encode(query.trim(), "UTF-8");
        } catch (java.io.UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
        switch (site.toLowerCase(Locale.ROOT)) {
            case "youtube": return "https://www.youtube.com/results?search_query=" + q;
            case "amazon": return "https://www.amazon.in/s?k=" + q;
            case "flipkart": return "https://www.flipkart.com/search?q=" + q;
            case "wikipedia": return "https://en.wikipedia.org/w/index.php?search=" + q;
            default: return "https://www.google.com/search?q=" + q;
        }
    }

    private static List<Action> list(Action... a) {
        return new ArrayList<>(java.util.Arrays.asList(a));
    }

    private static Plan actions(Action a) {
        return new Plan(Kind.ACTIONS, list(a));
    }

    private static Plan chat() {
        return new Plan(Kind.CHAT, Collections.<Action>emptyList());
    }
}
