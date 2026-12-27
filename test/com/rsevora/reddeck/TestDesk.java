package com.rsevora.reddeck;

import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.function.Predicate;
import org.json.JSONArray;
import org.json.JSONObject;

/** Apps, windows and browser tabs, asked for as the phone does it. */
public final class TestDesk {
    static JSONObject now;

    /** Asks like the open screen does until the answer looks as wanted; milliseconds, or -1. */
    static long until(TestPhone.Phone p, int ms, Predicate<JSONObject> want) throws InterruptedException {
        long from = System.currentTimeMillis();
        while (System.currentTimeMillis() - from < ms) {
            p.link.desk("");
            JSONObject m = p.wait("desk", 3000);
            if (m != null) now = m;
            if (now != null && want.test(now)) return System.currentTimeMillis() - from;
            Thread.sleep(200);
        }
        return -1;
    }

    static JSONObject find(JSONArray a, String key, String value) {
        for (int i = 0; i < a.length(); i++) if (a.getJSONObject(i).getString(key).equals(value)) return a.getJSONObject(i);
        return null;
    }

    static JSONObject tab(JSONObject m, String title) {
        JSONArray b = m.getJSONArray("browsers");
        for (int i = 0; i < b.length(); i++) {
            JSONObject t = find(b.getJSONObject(i).getJSONArray("tabs"), "title", title);
            if (t != null) return t;
        }
        return null;
    }

    public static void main(String[] a) throws Exception {
        TestPhone.Phone p = new TestPhone.Phone(Link.Pc.fromQr(new String(Files.readAllBytes(Paths.get(a[0])), "UTF-8")));
        TestPhone.check("pairing", "in".equals(p.word(8000)));
        long t = until(p, 8000, m -> find(m.getJSONArray("apps"), "name", "Test pad") != null);
        TestPhone.check("the pinned app is listed (" + t + " ms)", t >= 0);
        JSONObject pad = find(now.getJSONArray("apps"), "name", "Test pad");
        TestPhone.check("it is pinned and closed", pad.getBoolean("pin") && pad.getJSONArray("wins").length() == 0);
        String id = pad.getString("id");

        for (String no : new String[] {"C:\\Windows\\System32\\calc.exe", "calc.exe", "..\\..\\x.lnk"}) p.link.desk("app", no);
        JSONObject n = p.wait("note", 4000);
        TestPhone.check("only ids from the list are accepted", n != null && n.getString("s").contains("not open"));

        p.link.icon(id);
        JSONObject i;
        do i = p.wait("icon", 4000); // the players send theirs too
        while (i != null && !i.getString("id").equals(id));
        TestPhone.check("its icon arrives", i != null && !i.isNull("data"));

        p.link.desk("app", id);
        t = until(p, 9000, m -> find(m.getJSONArray("apps"), "id", id).getJSONArray("wins").length() == 1);
        TestPhone.check("a tap starts it (" + t + " ms)", t >= 0);
        if (t >= 0) {
            p.link.desk("shut", find(now.getJSONArray("apps"), "id", id).getJSONArray("wins").getJSONObject(0).getString("id"));
            t = until(p, 6000, m -> find(m.getJSONArray("apps"), "id", id).getJSONArray("wins").length() == 0);
            TestPhone.check("the cross closes its window (" + t + " ms)", t >= 0);
        }

        String one = "First page - Test site", two = "Second page - Test site";
        t = until(p, 25000, m -> tab(m, one) != null && tab(m, two) != null);
        TestPhone.check("both browser tabs are listed (" + t + " ms)", t >= 0);
        if (t >= 0) {
            for (String title : new String[] {one, two}) {
                p.link.desk("tab", tab(now, title).getString("id"));
                t = until(p, 5000, m -> tab(m, title) != null && tab(m, title).getBoolean("on"));
                TestPhone.check("a tap shows \"" + title + "\" (" + t + " ms)", t >= 0);
            }
            while (p.wait("desk", 700) != null) { }
            p.link.desk(now.getString("tag"));
            TestPhone.check("nothing is sent while nothing changes", p.wait("desk", 1500) == null);
            p.link.desk("shuttab", tab(now, one).getString("id"));
            t = until(p, 5000, m -> tab(m, one) == null && tab(m, two) != null);
            TestPhone.check("the cross closes a tab (" + t + " ms)", t >= 0);
        }
        p.link.stop();
        System.out.println(TestPhone.bad == 0 ? "ALL GOOD" : TestPhone.bad + " WRONG");
        System.exit(TestPhone.bad);
    }
}
