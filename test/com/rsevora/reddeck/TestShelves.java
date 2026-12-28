package com.rsevora.reddeck;

import org.json.JSONArray;
import org.json.JSONObject;

/** How the films are sorted into shelves. */
final class TestShelves {
    private static JSONObject film(String title, int year, long at, Integer last) {
        return new JSONObject().put("id", title).put("title", title).put("year", year).put("at", at).put("last", last == null ? JSONObject.NULL : last);
    }

    static void run() {
        TestPhone.check("a series has one name", Shelves.series("Rocky IV").equals("Rocky") && Shelves.series("Rocky").equals("Rocky")
                && Shelves.series("Salaar Cease Fire - Part 1").equals("Salaar Cease Fire") && Shelves.series("1917").equals("1917") && Shelves.series("Hi Nanna").equals("Hi Nanna"));
        JSONArray a = new JSONArray().put(film("Rocky II", 1979, 0, null)).put(film("Zeta", 2020, 50, 1)).put(film("Rocky", 1976, 70, 0)).put(film("beta", 2001, 0, null));
        Shelves s = new Shelves(a);
        TestPhone.check("the last one seen is on top", s.first.getString("title").equals("Rocky"));
        TestPhone.check("shelves: " + s.rows.get(0).name + ", " + s.rows.get(1).name, s.rows.size() == 2 && s.rows.get(0).begun && s.rows.get(0).films.size() == 1
                && s.rows.get(1).name.equals("Rocky") && s.rows.get(1).films.get(0).getInt("year") == 1976);
        TestPhone.check("all by name", s.all.get(0).getString("title").equals("beta") && s.all.size() == 4);
        a.put(film("Alpha", 2026, 0, null).put("part", true)).put(film("Rocky III", 1982, 0, null).put("part", true));
        s = new Shelves(a);
        Shelves.Shelf last = s.rows.get(s.rows.size() - 1);
        TestPhone.check("what is still downloading has a shelf of its own", last.name.equals("Still downloading") && last.films.size() == 2 && s.rows.get(1).films.size() == 2 && s.all.size() == 6);
        s = new Shelves(new JSONArray().put(film("Alpha", 2026, 0, null).put("part", true)).put(film("Beta", 2020, 0, null)));
        TestPhone.check("and is not the large one on top", s.first.getString("title").equals("Beta"));
        TestPhone.check("nothing at all is no error", new Shelves(null).first == null);
    }
}
