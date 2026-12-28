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
        TestPhone.check("only a film left in the middle is gone on with", s.last() == s.first && new Shelves(new JSONArray().put(film("Beta", 2020, 0, null))).last() == null
                && new Shelves(new JSONArray().put(film("Beta", 2020, 9, 0).put("part", true))).last() == null && new Shelves(null).last() == null);
        TestPhone.check("shelves: " + s.rows.get(0).name + ", " + s.groups.get(0).name, s.rows.size() == 1 && s.groups.size() == 1 && s.rows.get(0).begun && s.rows.get(0).films.size() == 1
                && s.groups.get(0).name.equals("Rocky") && s.groups.get(0).films.get(0).getInt("year") == 1976);
        TestPhone.check("all by name", s.all.get(0).getString("title").equals("beta") && s.all.size() == 4);
        a.put(film("Alpha", 2026, 0, null).put("part", true)).put(film("Rocky III", 1982, 0, null).put("part", true));
        s = new Shelves(a);
        TestPhone.check("what is still downloading has a shelf of its own", s.coming.size() == 2 && s.groups.get(0).films.size() == 2 && s.all.size() == 6);
        s = new Shelves(new JSONArray().put(film("Alpha", 2026, 0, null).put("part", true)).put(film("Beta", 2020, 0, null)));
        TestPhone.check("and is not the large one on top", s.first.getString("title").equals("Beta"));
        byte[] j = "..????eye 703 461".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        j[2] = (byte) 0xff;
        j[3] = (byte) 0xfe;
        j[4] = 0;
        j[5] = 13;
        float[] eye = Eye.read(j), none = Eye.read(new byte[] {(byte) 0xff, (byte) 0xd8, (byte) 0xff, (byte) 0xe0, 0, 4, 1, 2});
        j[5] = 99; // says more than there is
        TestPhone.check("a picture tells where to look", eye[0] == .703f && eye[1] == .461f && none[0] == .5f && Eye.read(j)[0] == .5f);
        TestPhone.check("and no edge is ever seen", Eye.shift(100, 300, .7f, .5f) == -160 && Eye.shift(100, 300, .99f, .5f) == -200 && Eye.shift(100, 300, .01f, .5f) == 0 && Eye.shift(100, 100, .9f, .5f) == 0);
        java.util.List<JSONObject> t = new java.util.ArrayList<>();
        for (String n : new String[] {"a", "b", "on", "c", "sound"}) t.add(new JSONObject().put("n", n).put(n, true));
        Shelves.tabs(t);
        StringBuilder o = new StringBuilder();
        for (JSONObject x : t) o.append(x.getString("n")).append(' ');
        TestPhone.check("tabs: the one with sound, the one in view, the others as they were", o.toString().equals("sound on a b c "));
        TestPhone.check("nothing at all is no error", new Shelves(null).first == null);
    }
}
