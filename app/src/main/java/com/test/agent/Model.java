package com.test.agent;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** What the chat shows. Changed only on the main thread; app screen and floating chat draw the same list. */
final class Model {
    static final int USER = 0, BOT = 1, TASK = 2, NOTE = 3;
    static final int RUN = 0, OK = 1, FAIL = 2, STOPPED = 3;

    /** Command and file cards are stored as text: "TOOL|title|state" or "FILE|title|state", then the body. */
    static boolean isCard(String text) {
        return text.startsWith("TOOL|") || text.startsWith("FILE|");
    }

    static final class Step {
        String text, note = "";
        int state = RUN;

        Step(String text) {
            this.text = text;
        }
    }

    static final class Item {
        final long id;
        final int type;
        String text;
        long time = System.currentTimeMillis();
        long endTime;
        int state = OK;
        final List<Step> steps = new ArrayList<>();
        /** {label, url} */
        final List<String[]> links = new ArrayList<>();
        /** {label, command sent when tapped} */
        final List<String[]> options = new ArrayList<>();

        private static long last;

        Item(int type, String text) {
            this(nextId(), type, text);
        }

        private Item(long id, int type, String text) {
            this.id = id;
            this.type = type;
            this.text = text;
        }

        private static synchronized long nextId() {
            last = Math.max(System.currentTimeMillis(), last + 1);
            return last;
        }

        JSONObject json() throws JSONException {
            JSONArray s = new JSONArray();
            for (Step x : steps) s.put(new JSONObject().put("t", x.text).put("n", x.note).put("s", x.state));
            return new JSONObject().put("id", id).put("y", type).put("x", text).put("at", time).put("end", endTime)
                    .put("s", state).put("steps", s).put("links", pairs(links)).put("opts", pairs(options));
        }

        static Item from(JSONObject o) throws JSONException {
            Item i = new Item(o.getLong("id"), o.getInt("y"), o.optString("x"));
            i.time = o.optLong("at");
            i.endTime = o.optLong("end");
            // A card left waiting when the app closed will never get its answer.
            if (isCard(i.text)) i.text = i.text.replaceFirst("^((?:TOOL|FILE)\\|[^|\n]*\\|)(?:run|write)\n", "$1stop\n");
            i.state = o.optInt("s", OK);
            if (i.state == RUN) i.state = STOPPED; // app was closed in the middle
            JSONArray s = o.optJSONArray("steps");
            for (int k = 0; s != null && k < s.length(); k++) {
                JSONObject x = s.getJSONObject(k);
                Step step = new Step(x.getString("t"));
                step.note = x.optString("n");
                step.state = x.optInt("s") == RUN ? STOPPED : x.optInt("s");
                i.steps.add(step);
            }
            unpairs(o.optJSONArray("links"), i.links);
            unpairs(o.optJSONArray("opts"), i.options);
            return i;
        }

        private static JSONArray pairs(List<String[]> list) {
            JSONArray a = new JSONArray();
            for (String[] p : list) a.put(new JSONArray().put(p[0]).put(p[1]));
            return a;
        }

        private static void unpairs(JSONArray a, List<String[]> out) throws JSONException {
            for (int k = 0; a != null && k < a.length(); k++) {
                out.add(new String[]{a.getJSONArray(k).getString(0), a.getJSONArray(k).getString(1)});
            }
        }
    }
}
