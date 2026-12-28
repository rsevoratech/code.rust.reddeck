package com.rsevora.reddeck;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONObject;

/** Sorts the films into shelves, and browser tabs. Uses nothing from Android, so it is also tested on the PC. */
final class Shelves {
    static final class Shelf {
        final String name;
        final List<JSONObject> films;
        /** Films someone is in the middle of, shown wide with how far. */
        final boolean begun;

        Shelf(String name, List<JSONObject> films, boolean begun) {
            this.name = name;
            this.films = films;
            this.begun = begun;
        }
    }

    /** The large one on top: where one was last, else the newest. */
    JSONObject first;
    final List<Shelf> rows = new ArrayList<>();
    /** Films that belong together, each group in the order they came out. */
    final List<Shelf> groups = new ArrayList<>();
    /** Not all there yet. */
    final List<JSONObject> coming = new ArrayList<>();
    /** All of them by name. */
    final List<JSONObject> all = new ArrayList<>();

    /** The list comes with the newest first. */
    Shelves(JSONArray list) {
        List<JSONObject> fresh = new ArrayList<>(), begun = new ArrayList<>();
        Map<String, List<JSONObject>> series = new LinkedHashMap<>();
        for (int i = 0; list != null && i < list.length(); i++) {
            JSONObject f = list.optJSONObject(i);
            all.add(f);
            if (f.optLong("at") > 0) begun.add(f);
            if (f.optBoolean("part")) {
                coming.add(f); // not a film to choose from yet
                continue;
            }
            if (fresh.size() < 10) fresh.add(f);
            series.computeIfAbsent(series(f.optString("title")).toLowerCase(), k -> new ArrayList<>()).add(f);
        }
        begun.sort(Comparator.comparingInt(f -> f.optInt("last")));
        first = !begun.isEmpty() ? begun.get(0) : !fresh.isEmpty() ? fresh.get(0) : coming.isEmpty() ? null : coming.get(0);
        if (begun.size() > 1) rows.add(new Shelf("Continue watching", begun.subList(1, begun.size()), true));
        if (all.size() > 6 && !fresh.isEmpty()) rows.add(new Shelf("Recently added", fresh, false));
        for (List<JSONObject> s : series.values()) {
            if (s.size() < 2) continue;
            s.sort(Comparator.comparingInt(f -> f.optInt("year")));
            groups.add(new Shelf(series(s.get(0).optString("title")), s, false));
        }
        all.sort(Comparator.comparing(f -> f.optString("title"), String.CASE_INSENSITIVE_ORDER));
    }

    /** The film someone was in last and did not finish, or null. */
    JSONObject last() {
        return first != null && first.optLong("at") > 0 && !first.optBoolean("part") ? first : null;
    }

    /** What makes sound first, then the one in view of each window; the others stay as in the browser. */
    static void tabs(List<JSONObject> t) {
        t.sort(Comparator.comparingInt(o -> o.optBoolean("sound") ? 0 : o.optBoolean("on") ? 1 : 2));
    }

    private static final Pattern NUMBER = Pattern.compile("^(.+?)[\\s:,-]+(?:(?:Part|Chapter|Vol\\.?|Volume)\\s+)?(?:[IVX]{1,5}|\\d{1,2})(?:[\\s:,-].*)?$");

    /** "Rocky IV" and "Rocky" both belong to "Rocky". */
    static String series(String title) {
        Matcher m = NUMBER.matcher(title);
        return m.matches() ? m.group(1) : title;
    }
}
