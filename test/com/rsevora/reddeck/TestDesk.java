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

    private static int size;

    /** How large the picture of a window is; 0 when there is none, -1 when the PC does not even answer. */
    static int shot(TestPhone.Phone p, String id) throws InterruptedException {
        while (p.wait("shot", 50) != null) { }
        p.link.shot(id);
        JSONObject m = p.wait("shot", 1500);
        if (m == null || !m.getString("id").equals(id)) return size = -1;
        if (m.isNull("data")) return size = 0;
        byte[] b = java.util.Base64.getDecoder().decode(m.getString("data"));
        return size = (b[0] & 255) == 0xff && (b[1] & 255) == 0xd8 ? b.length : -2;
    }

    static int privates(JSONObject m, boolean which) {
        int n = 0;
        JSONArray a = m.getJSONArray("apps");
        for (int i = 0; i < a.length(); i++) {
            JSONArray w = a.getJSONObject(i).getJSONArray("wins");
            if (a.getJSONObject(i).getString("name").contains("Edge")) for (int k = 0; k < w.length(); k++) if (w.getJSONObject(k).getBoolean("private") == which) n++;
        }
        return n;
    }

    static JSONObject tab(JSONObject m, String title) {
        JSONArray b = m.getJSONArray("browsers");
        for (int i = 0; i < b.length(); i++) {
            JSONObject t = find(b.getJSONObject(i).getJSONArray("tabs"), "title", title);
            if (t != null) return t;
        }
        return null;
    }

    public static void main(String[] a) {
        try {
            all(a);
        } catch (Throwable e) {
            e.printStackTrace(System.out);
            System.exit(99); // the link would keep the program going
        }
    }

    private static void all(String[] a) throws Exception {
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
            JSONObject w = find(now.getJSONArray("apps"), "id", id).getJSONArray("wins").getJSONObject(0);
            Thread.sleep(700); // until it has drawn itself
            TestPhone.check("its window has a small picture (" + shot(p, w.getString("id")) + " bytes)", w.getBoolean("shot") && size > 500 && size < 80000);
            TestPhone.check("no picture of a window that is not in the list", shot(p, "1") == -1 && shot(p, "desktop") == -1);
            p.link.desk("shut", find(now.getJSONArray("apps"), "id", id).getJSONArray("wins").getJSONObject(0).getString("id"));
            t = until(p, 6000, m -> find(m.getJSONArray("apps"), "id", id).getJSONArray("wins").length() == 0);
            TestPhone.check("the cross closes its window (" + t + " ms)", t >= 0);
        }

        String one = "First page - Test site", two = "Second page - Test site";
        t = until(p, 25000, m -> tab(m, one) != null && tab(m, two) != null);
        TestPhone.check("both browser tabs are listed (" + t + " ms)", t >= 0);
        if (t < 0) System.out.println("      there is: " + now.getJSONArray("apps") + now.getJSONArray("browsers")); // only windows of this test
        if (t >= 0) {
            Predicate<JSONObject> there = m -> privates(m, true) == 1 && privates(m, false) == 1;
            t = until(p, 15000, there);
            TestPhone.check("the private window is known as one (" + t + " ms)", t >= 0);
            JSONArray apps = now.getJSONArray("apps");
            for (int k = 0; k < apps.length(); k++) {
                JSONArray l = apps.getJSONObject(k).getJSONArray("wins");
                if (!apps.getJSONObject(k).getString("name").contains("Edge")) continue;
                for (int j = 0; j < l.length(); j++) {
                    JSONObject w = l.getJSONObject(j);
                    int n2 = shot(p, w.getString("id"));
                    if (w.getBoolean("private")) TestPhone.check("there is no picture of it, and its name stays on the PC", n2 == -1 && !w.getBoolean("shot") && !now.toString().contains("Secret"));
                    else TestPhone.check("the other one has a picture (" + n2 + " bytes)", n2 > 500);
                }
            }
            for (String title : new String[] {one, two}) {
                p.link.desk("tab", tab(now, title).getString("id"));
                t = until(p, 5000, m -> tab(m, title) != null && tab(m, title).getBoolean("on"));
                TestPhone.check("a tap shows \"" + title + "\" (" + t + " ms)", t >= 0);
            }
            // Shortcuts: the page that is open is gone to, the others are opened, and only from the PC's own list.
            JSONArray tiles = now.getJSONArray("tiles");
            JSONObject first = find(tiles, "name", "First"), second = find(tiles, "name", "Second"), other = find(tiles, "name", "Elsewhere"), bad = find(tiles, "name", "No page");
            TestPhone.check("the shortcuts are listed, open ones marked", tiles.length() == 5 && first.getBoolean("open") && second.getBoolean("open") && !other.getBoolean("open") && !bad.getBoolean("open"));
            TestPhone.check("their addresses stay on the PC", !now.toString().contains("example.com") && !now.toString().contains("calc.exe"));
            TestPhone.check("a tab knows its shortcut", first.getString("id").equals(tab(now, one).optString("tile")));
            p.link.desk("tile", first.getString("id"));
            t = until(p, 5000, m -> tab(m, one) != null && tab(m, one).getBoolean("on"));
            TestPhone.check("a shortcut goes to its open tab (" + t + " ms)", t >= 0 && !Files.exists(Paths.get(a[1])));
            p.link.icon(first.getString("id"));
            do i = p.wait("icon", 4000);
            while (i != null && !i.getString("id").equals(first.getString("id")));
            TestPhone.check("its picture arrives", i != null && !i.isNull("data") && i.getInt("size") == 192);
            byte[] px = java.util.Base64.getDecoder().decode(i.getString("data"));
            int seen = 0;
            for (int k = 3; k < px.length; k += 4) if (px[k] != 0) seen++;
            TestPhone.check("a small icon fills it (" + 100 * seen / (192 * 192) + " %)", seen > 192 * 192 / 2);
            p.link.icon(other.getString("id"));
            do i = p.wait("icon", 4000);
            while (i != null && !i.getString("id").equals(other.getString("id")));
            TestPhone.check("one without a picture says so", i != null && i.isNull("data"));
            while (p.wait("note", 100) != null) { }
            for (String no : new String[] {"https://example.com/else", bad.getString("id")}) {
                p.link.desk("tile", no);
                n = p.wait("note", 4000);
                TestPhone.check("not opened: " + (n == null ? "no answer" : n.getString("s")), n != null && !Files.exists(Paths.get(a[1])));
            }
            p.link.desk("tile", other.getString("id"));
            long from = System.currentTimeMillis();
            while (!Files.exists(Paths.get(a[1])) && System.currentTimeMillis() - from < 5000) Thread.sleep(50);
            Thread.sleep(100);
            String opened = Files.exists(Paths.get(a[1])) ? new String(Files.readAllBytes(Paths.get(a[1])), "UTF-8") : "nothing";
            TestPhone.check("a closed page is opened as written (" + opened + ")", opened.equals("https://example.com/else?a=1&b=2"));
            Thread.sleep(5500); // it waits for the new tab, which never comes here
            until(p, 3000, m -> true);
            while (p.wait("desk", 700) != null) { }
            p.link.desk(now.getString("tag"));
            TestPhone.check("nothing is sent while nothing changes", p.wait("desk", 1500) == null);
            // Refreshing: the pages are given another title, which shows only once they are loaded again.
            String one2 = "First page, newer - Test site", two2 = "Second page, newer - Test site";
            Files.write(Paths.get(a[2], "one.html"), ("<title>" + one2 + "</title>one").getBytes("UTF-8"));
            Files.write(Paths.get(a[2], "two.html"), ("<title>" + two2 + "</title>two").getBytes("UTF-8"));
            Thread.sleep(500);
            until(p, 3000, m -> true);
            TestPhone.check("nothing is loaded again by itself", tab(now, one) != null && tab(now, two) != null);
            p.link.desk("reload", tab(now, one).getString("id"));
            t = until(p, 6000, m -> tab(m, one2) != null);
            TestPhone.check("the tab in view is refreshed (" + t + " ms)", t >= 0 && tab(now, two) != null);
            p.link.desk("reload", tab(now, two).getString("id"));
            t = until(p, 6000, m -> tab(m, two2) != null);
            TestPhone.check("one behind it is refreshed and stays behind (" + t + " ms)", t >= 0 && tab(now, one2).getBoolean("on") && !tab(now, two2).getBoolean("on"));
            // A page whose title does not name its site, like the order list of a shop.
            JSONObject shop = tab(now, "shop.test - Network error");
            TestPhone.check("before it was seen its title has to do", shop != null && shop.isNull("tile"));
            p.link.desk("tab", shop.getString("id"));
            Predicate<JSONObject> known = m -> find(m.getJSONArray("tiles"), "name", "Shop").getBoolean("open") && !tab(m, "shop.test - Network error").isNull("tile");
            t = until(p, 6000, known);
            TestPhone.check("its address tells the shortcut (" + t + " ms)", t >= 0);
            TestPhone.check("and stays on the PC", !now.toString().contains("orders"));
            p.link.desk("tab", tab(now, one2).getString("id"));
            t = until(p, 5000, m -> tab(m, one2).getBoolean("on"));
            TestPhone.check("it is still known behind another tab", t >= 0 && known.test(now));
            p.link.desk("tile", find(now.getJSONArray("tiles"), "name", "Shop").getString("id"));
            t = until(p, 5000, m -> tab(m, "shop.test - Network error").getBoolean("on"));
            TestPhone.check("its shortcut goes there (" + t + " ms)", t >= 0);
            while (p.wait("note", 100) != null) { }
            p.link.desk("reload", "1.2.3");
            TestPhone.check("only a tab from the list is refreshed", p.wait("note", 4000) != null);
            p.link.desk("shuttab", tab(now, one2).getString("id"));
            t = until(p, 5000, m -> tab(m, one2) == null && tab(m, two2) != null);
            TestPhone.check("the cross closes a tab (" + t + " ms)", t >= 0);
        }
        // The remote
        TestAim.run();
        TestShelves.run();
        TestPhone.check("the phone is told that the remote is allowed", now.getBoolean("remote"));
        // The sender is held up, as on a slow network: the worst case for the order.
        java.lang.reflect.Field f = Link.class.getDeclaredField("writer");
        f.setAccessible(true);
        java.util.concurrent.CountDownLatch go = new java.util.concurrent.CountDownLatch(1);
        ((java.util.concurrent.ExecutorService) f.get(p.link)).submit(() -> { go.await(); return null; });
        long from = System.nanoTime();
        for (int k = 0; k < 500; k++) p.link.move(2, -1);
        for (String s : new String[] {"click", "menu", "back", "down", "down"}) p.link.hand(s);
        p.link.wheel(-240);
        p.link.move(7, 7);
        go.countDown();
        java.util.List<String> did = java.util.Collections.emptyList();
        while (!did.contains("By(7, 7)") && System.nanoTime() - from < 5e9) {
            Thread.sleep(5);
            if (Files.exists(Paths.get(a[2], "hand.txt"))) did = Files.readAllLines(Paths.get(a[2], "hand.txt"));
        }
        int x = 0, y = 0, moves = 0;
        StringBuilder rest = new StringBuilder();
        for (String s : did) {
            if (s.startsWith("By(") && !s.equals("By(7, 7)")) {
                String[] by = s.substring(3, s.length() - 1).split(", ");
                x += Integer.parseInt(by[0]);
                y += Integer.parseInt(by[1]);
                moves++;
            } else rest.append(s).append(' ');
        }
        TestPhone.check("500 movements arrive whole, as " + moves + " messages (" + (System.nanoTime() - from) / 1000000 + " ms)", x == 1000 && y == -500);
        TestPhone.check("then the buttons in their order: " + rest, rest.toString().trim().equals("Click Menu Back Down Wheel(-240) By(7, 7)"));
        p.link.stop();
        System.out.println(TestPhone.bad == 0 ? "ALL GOOD" : TestPhone.bad + " WRONG");
        System.exit(TestPhone.bad);
    }
}
