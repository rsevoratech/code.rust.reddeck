package com.rsevora.reddeck;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.function.Predicate;
import org.json.JSONObject;

/** TV mode, used with the keys of the phone's remote. */
public final class TestTv {
    static TestPhone.Phone p;
    static Path dir, log;
    static int read;

    static JSONObject tv(int ms, Predicate<JSONObject> want) throws InterruptedException {
        long end = System.currentTimeMillis() + ms;
        while (System.currentTimeMillis() < end) {
            JSONObject m = p.wait("tv", (int) Math.max(1, end - System.currentTimeMillis()));
            if (m != null && want.test(m)) return m;
        }
        return null;
    }

    static boolean at(int ms, String where) throws InterruptedException {
        return tv(ms, m -> m.getBoolean("on") && m.getString("at").equals(where)) != null;
    }

    /** Waits for a line written after the last one waited for; milliseconds, or -1. */
    static long says(String s, int ms) throws Exception {
        long from = System.currentTimeMillis();
        do {
            List<String> all = Files.exists(log) ? Files.readAllLines(log) : List.of();
            for (int i = read; i < all.size(); i++) {
                if (all.get(i).startsWith(s)) {
                    read = i + 1;
                    return System.currentTimeMillis() - from;
                }
            }
            Thread.sleep(20);
        } while (System.currentTimeMillis() - from < ms);
        return -1;
    }

    static void keys(String... all) throws InterruptedException {
        for (String k : all) {
            p.link.tv(k);
            Thread.sleep(330);
        }
    }

    /** Moves, presses OK and looks whether that was the one, clicked in its middle by a real click. */
    static void picks(String id, String... way) throws Exception {
        keys(way);
        Thread.sleep(450); // the page may still be scrolling
        p.link.tv("ok");
        boolean ok = says("page clicked " + id + " real off 0", 4000) >= 0 || says("page clicked " + id + " real off 1", 100) >= 0;
        TestPhone.check(String.join(" ", way) + " OK chooses " + id, ok);
        if (!ok) System.out.println("      last: " + Files.readAllLines(log).subList(Math.max(0, Files.readAllLines(log).size() - 3), Files.readAllLines(log).size()));
    }

    /** Waits until a text box is chosen, or none any more. */
    static JSONObject box(String kind) throws InterruptedException {
        JSONObject now = new JSONObject(p.tv);
        Predicate<JSONObject> is = m -> kind == null ? m.isNull("box") : !m.isNull("box") && m.getJSONObject("box").getString("kind").equals(kind);
        if (!is.test(now)) now = tv(3000, is);
        TestPhone.check(kind == null ? "the phone is told that no text box is chosen" : "the phone is told of the box: " + kind, now != null);
        return now == null || kind == null ? new JSONObject().put("n", 0) : now.getJSONObject("box");
    }

    /** From the top of the home page down to the first film, whatever stands above it. */
    static JSONObject film() throws InterruptedException {
        keys("home");
        for (int i = 0; i < 5; i++) {
            Thread.sleep(300);
            p.wait("none", 100); // takes in what the PC said meanwhile
            JSONObject m = new JSONObject(p.tv);
            if (!m.isNull("film")) return m;
            keys("down");
        }
        return null;
    }

    static boolean never(String... what) throws Exception {
        Thread.sleep(1500); // the title is looked at every 1.2 seconds
        return Files.readAllLines(log).stream().noneMatch(s -> java.util.Arrays.stream(what).anyMatch(s::contains));
    }

    static void typing() throws Exception {
        keys("right", "ok");
        JSONObject b = box("search");
        long n = b.getLong("n");
        TestPhone.check("with what it asks for", b.optString("hint").equals("Search films") && b.optString("text").isEmpty());
        long from = System.currentTimeMillis();
        String odd = "night's \"\\ \u0c95\u0ca8\u0ccd\u0ca8\u0ca1 </script>";
        for (int i = 1; i <= odd.length(); i++) p.link.type(n, odd.substring(0, i));
        TestPhone.check("text shows on the TV as it is typed (" + (says("page box q " + odd, 4000) >= 0 ? System.currentTimeMillis() - from : -1) + " ms)", last().equals("page box q " + odd));
        keep("typed");
        p.link.type(n - 1, "wrong");
        p.link.type(n, "x".repeat(201));
        p.link.type(n, "two\nlines");
        TestPhone.check("text for another box, too long or in lines goes nowhere", never("wrong", "xxxx", "lines"));
        p.link.type(n, "");
        TestPhone.check("it can be cleared", says("page box q empty", 3000) >= 0);
        p.link.type(n, "night");
        says("page box q night", 3000);
        p.link.enter(n);
        TestPhone.check("the end of a search is a real Enter", says("page enter q real", 3000) >= 0);
        keys("down");
        box(null);
        p.link.type(n, "lost");
        TestPhone.check("after an arrow nothing is typed any more", never("lost"));
        keys("ok");
        b = box("text");
        p.link.type(b.getLong("n"), "a@b.c");
        TestPhone.check("a name is typed", b.optString("hint").equals("Email or number") && says("page box mail a@b.c", 3000) >= 0);
        p.link.enter(b.getLong("n"));
        b = box("password"); // the next empty box of the form
        p.link.type(b.getLong("n"), "se");
        p.link.type(b.getLong("n"), "secret-1");
        TestPhone.check("and a password", says("page box pass secret-1", 3000) >= 0);
        p.link.enter(b.getLong("n"));
        TestPhone.check("the last box ends with Enter", says("page enter pass real", 3000) >= 0);
        TestPhone.check("the PC tells and writes down nothing of it", !p.tv.contains("secret") && !p.tv.contains("a@b") && Files.readAllLines(log).stream().noneMatch(s -> !s.startsWith("page ") && (s.contains("secret") || s.contains("a@b") || s.contains("night"))));
        keys("down", "ok");
        b = box("number");
        for (String s : new String[] {"1", "12", "123", "1234"}) {
            p.link.type(b.getLong("n"), s);
            Thread.sleep(120);
        }
        TestPhone.check("a code goes into its four boxes", says("page box code 1234", 3000) >= 0);
        p.link.type(b.getLong("n"), "19");
        TestPhone.check("and can be put right", says("page box code 19", 3000) >= 0);
        keep("code");
        keys("ok");
        TestPhone.check("OK on a box asks for the text once more", tv(3000, m -> !m.isNull("box") && m.getJSONObject("box").getLong("n") != 0) != null);
        keys("down", "ok");
        b = box("pin");
        p.link.type(b.getLong("n"), "4321");
        TestPhone.check("a PIN goes into its boxes too", says("page box pin 4321", 3000) >= 0);
        TestPhone.check("and is not told", b.optString("text").isEmpty() && !p.tv.contains("4321"));
    }

    static String last() throws Exception {
        return Files.readAllLines(log).get(read - 1);
    }

    static void keep(String name) throws Exception {
        if (dir.resolve("shots").toFile().isDirectory()) {
            Thread.sleep(1700);
            Files.copy(dir.resolve("shot.png"), dir.resolve("shots").resolve("tv-" + name + ".png"), StandardCopyOption.REPLACE_EXISTING);
        }
    }

    public static void main(String[] a) {
        try {
            dir = Paths.get(a[0]);
            log = dir.resolve("tv.txt");
            all();
        } catch (Throwable e) {
            e.printStackTrace(System.out);
            System.exit(99);
        }
        System.out.println(TestPhone.bad == 0 ? "ALL GOOD" : TestPhone.bad + " WRONG");
        System.exit(TestPhone.bad);
    }

    private static void all() throws Exception {
        p = new TestPhone.Phone(Link.Pc.fromQr(new String(Files.readAllBytes(dir.resolve("qr.txt")), "UTF-8")));
        TestPhone.check("the phone is told that TV mode is closed", tv(8000, m -> !m.getBoolean("on")) != null);
        for (String k : new String[] {"ok", "home", "https://example.com", "down"}) p.link.tv(k);
        p.link.type(1, "x");
        TestPhone.check("no key but the first starts it", tv(1500, m -> m.getBoolean("on")) == null && !Files.exists(log));

        p.link.tv("open");
        TestPhone.check("it opens at home", at(5000, "home"));
        long t = says("home", 20000);
        TestPhone.check("the home page is there (" + t + " ms)", t >= 0);
        Thread.sleep(1500);
        keep("home");
        JSONObject m = new JSONObject(p.tv);
        TestPhone.check("the phone has the services in their colours", m.getJSONArray("apps").length() == 4 && m.getJSONArray("apps").getJSONArray(2).getString(0).equals("Netflix"));
        keys("home", "down");
        boolean set = tv(2000, x -> x.isNull("film") && x.isNull("n")) != null;
        keys("ok");
        TestPhone.check("a set opens and shows its films", set && tv(3000, x -> !x.isNull("film") && x.getString("at").equals("home")) != null);
        keep("set");
        keys("back");
        TestPhone.check("Back leads to the set again", tv(3000, x -> x.isNull("film") && x.isNull("n")) != null);
        m = film();
        TestPhone.check("the phone is told which film is chosen", m != null && m.getString("at").equals("home") && m.getString("name").startsWith("Test"));
        keep("films");
        keys("ok");
        keep("page");
        TestPhone.check("OK opens the film's page and plays nothing yet", new JSONObject(p.tv).getString("at").equals("home") && Files.readAllLines(log).stream().noneMatch(s -> s.startsWith("film")));
        String one = m.getString("name");
        keys("down", "ok");
        m = tv(3000, x -> !x.isNull("film") && !x.getString("name").equals(one));
        TestPhone.check("the other film of its set is on it", m != null && m.getString("name").startsWith("Test"));
        keys("back", "home", "right", "right");
        m = tv(3000, x -> x.optInt("n", -1) == 2);
        TestPhone.check("and which service", m != null && m.getString("at").equals("home") && m.getString("name").equals("Netflix"));
        keep("row");
        p.link.tv("ok");
        m = tv(4000, x -> x.optString("at").equals("site"));
        TestPhone.check("the third service opens, and says so at once", m != null && m.getString("name").equals("Netflix") && m.getBoolean("busy"));
        t = says("shown", 15000);
        TestPhone.check("its page is shown once it drew something (" + t + " ms)", t >= 0 && tv(2000, x -> !x.getBoolean("busy")) != null);
        TestPhone.check("it is the page", says("page Test service", 4000) >= 0);

        picks("a1", "right");
        picks("a2", "right");
        keep("site");
        picks("b2", "down");
        picks("c3", "down", "right");
        picks("c8", "right", "right", "right", "right", "right");
        picks("a4", "up", "up", "right", "right", "right", "right", "right", "right");
        picks("d4", "down", "down", "down", "down", "down");
        keep("far");

        p.link.tv("home");
        TestPhone.check("Home leaves the service", at(3000, "home"));
        TestPhone.check("which goes to sleep", says("asleep", 5000) >= 0);
        Thread.sleep(500);
        p.link.tv("ok");
        t = says("shown", 5000);
        TestPhone.check("the same one is there again at once (" + t + " ms)", t >= 0 && t < 1000 && says("page ", 4000) >= 0);
        picks("d4"); // where it was left
        p.link.tv("site0");
        m = tv(4000, x -> x.optInt("n", -1) == 0);
        TestPhone.check("a service straight from another one", m != null && m.getString("at").equals("site") && says("shown", 15000) >= 0 && says("page Test service", 4000) >= 0);
        picks("home", "right", "up", "left", "left", "left");
        keys("right", "ok");
        TestPhone.check("a link for a new window stays in this one", says("page Page two", 6000) >= 0);
        picks("far", "right", "down", "right"); // from a menu along the side into the page
        keys("back");
        TestPhone.check("Back goes a page back", says("page ", 6000) >= 0 && at(1500, "home") == false);
        Thread.sleep(800);
        keys("right", "up", "left", "left", "left", "right", "right", "right", "ok");
        Thread.sleep(600);
        keep("question");
        picks("no", "right", "right");
        keys("back");
        TestPhone.check("Back closes a question of the page", says("page dialog closed", 5000) >= 0);
        keys("left", "ok");
        TestPhone.check("a film of the service opens", says("page A film", 6000) >= 0);
        TestPhone.check("the phone sees it play, and that it fills the screen", tv(5000, x -> x.optBoolean("play") && x.optBoolean("watch")) != null);
        keys("on10");
        TestPhone.check("ten seconds on", says("page got ArrowRight", 4000) >= 0);
        keys("back10");
        TestPhone.check("ten seconds back", says("page got ArrowLeft", 4000) >= 0);
        keys("right");
        TestPhone.check("right skips in the film", says("page got ArrowRight", 4000) >= 0);
        keys("ok");
        TestPhone.check("OK is the film's own pause", says("page got Space", 4000) >= 0);
        keys("play");
        TestPhone.check("the play key pauses", tv(4000, x -> x.optString("at").equals("site") && !x.optBoolean("play")) != null);
        keys("up");
        Thread.sleep(600);
        keep("film");
        keys("right", "ok");
        TestPhone.check("up brings the film's buttons, which can be chosen", says("page next", 4000) >= 0);
        keys("on10");
        TestPhone.check("ten seconds on work while a button is chosen", says("page got ArrowRight", 4000) >= 0);
        keys("up", "left");
        TestPhone.check("on the time bar left goes back in the film", says("page got ArrowLeft", 4000) >= 0);
        keys("ok");
        TestPhone.check("and OK pauses instead of jumping", says("page got Space", 4000) >= 0);
        keys("up", "ok");
        TestPhone.check("a menu that opens by itself opens", says("page menu open", 4000) >= 0);
        Thread.sleep(1400);
        TestPhone.check("and stays open", Files.readAllLines(log).stream().noneMatch(s -> s.contains("menu closed")));
        keep("menu");
        keys("down", "ok");
        TestPhone.check("the second of its list is chosen", says("page chose English", 4000) >= 0);
        Thread.sleep(1300);
        keys("ok");
        TestPhone.check("it opens again", says("page menu open", 4000) >= 0);
        Thread.sleep(400);
        keys("back");
        TestPhone.check("Back closes it, not the film", says("page menu closed", 4000) >= 0);
        keys("back", "back");
        TestPhone.check("Back leaves the film", says("page Test service", 6000) >= 0 || says("page ", 100) >= 0);
        TestPhone.check("the phone is told that no film is there any more", !new JSONObject(p.tv).optBoolean("watch") || tv(4000, x -> !x.optBoolean("watch")) != null);
        Thread.sleep(800);
        keys("right", "up", "left", "left", "left", "left", "right", "right", "right", "right", "ok");
        TestPhone.check("a page with cards that are no links", says("page Cards", 6000) >= 0);
        Thread.sleep(600);
        picks("k1", "right"); // past the menus nobody sees
        keep("cards");
        picks("watch", "right"); // in the window that says nowhere that it is one
        keys("down", "down");
        Thread.sleep(500);
        long taps2 = Files.readAllLines(log).stream().filter(s -> s.startsWith("tap") || s.contains(" false ")).count();
        p.link.tv("ok");
        Thread.sleep(700);
        TestPhone.check("what is scrolled away is not pressed", Files.readAllLines(log).stream().filter(s -> s.startsWith("tap") || s.contains(" false ")).count() == taps2);
        p.link.tv("ok");
        Thread.sleep(500);
        TestPhone.check("but shown again first", Files.readAllLines(log).stream().filter(s -> s.startsWith("tap")).count() == taps2 + 1);
        keys("back");
        TestPhone.check("Back closes that window by its own button", says("page window closed", 4000) >= 0);
        picks("k2", "right");
        keys("back");
        TestPhone.check("and again", says("page window closed", 4000) >= 0);
        picks("k6", "right", "right", "right", "right"); // the row has to move on for it
        keep("moved");
        keys("back");
        says("page window closed", 4000);
        keys("down");
        Thread.sleep(400);
        p.link.tv("ok");
        TestPhone.check("down goes to a picture, not to its title", says("page clicked p", 4000) >= 0 && !last().contains("-"));
        keys("down");
        Thread.sleep(400);
        p.link.tv("ok");
        TestPhone.check("and on to the next picture, past the small button", says("page clicked q", 4000) >= 0 && !last().contains("-"));
        keys("back");
        TestPhone.check("back to the first page", says("page Test service", 6000) >= 0 || says("page ", 100) >= 0);
        Thread.sleep(800);
        keys("right", "up", "left", "left", "left", "left", "left", "right", "right", "right", "right", "right", "ok");
        TestPhone.check("a page with text boxes", says("page Boxes", 6000) >= 0);
        Thread.sleep(600);
        typing();
        long n = new JSONObject(p.tv).isNull("box") ? 0 : new JSONObject(p.tv).getJSONObject("box").getLong("n");
        keys("home");
        TestPhone.check("and then the service", at(5000, "home"));
        p.link.type(n, "lost");
        TestPhone.check("at home nothing is typed", says("typed", 700) < 0 && new JSONObject(p.tv).isNull("box"));

        film();
        keys("ok", "ok");
        m = tv(4000, x -> x.optString("at").equals("film"));
        TestPhone.check("a film of one's own opens", m != null && m.getBoolean("play") && m.getString("name").startsWith("Test"));
        t = p.until("vlc", 8000, x -> x.getBoolean("on") && !x.optString("film").isEmpty());
        TestPhone.check("VLC plays it (" + t + " ms)", t >= 0);
        long pos = p.player("vlc").getLong("pos");
        Thread.sleep(700);
        p.link.tv("right");
        TestPhone.check("right skips ten seconds", p.until("vlc", 4000, x -> x.getLong("pos") > pos + 8000) >= 0);
        p.link.tv("ok");
        TestPhone.check("OK pauses", tv(4000, x -> x.optString("at").equals("film") && !x.getBoolean("play")) != null);
        p.link.tv("play");
        TestPhone.check("play goes on", tv(4000, x -> x.optString("at").equals("film") && x.getBoolean("play")) != null);
        p.link.tv("back");
        boolean home = at(4000, "home"), over = false;
        for (int i = 0; i < 25 && !over; i++) {
            p.wait("none", 200); // takes in what the PC says meanwhile
            over = p.player("vlc") == null || !p.player("vlc").getBoolean("on");
        }
        TestPhone.check("Back ends the film", home && over);
        if (!home || !over) System.out.println("      home " + home + ", VLC " + p.player("vlc"));
        p.link.tv("site3");
        TestPhone.check("a service straight from home", tv(4000, x -> x.optString("at").equals("site") && x.optInt("n", -1) == 3) != null);
        p.link.tv("back");
        TestPhone.check("Back leaves it while it is still on its way", at(3000, "home"));
        Thread.sleep(500);
        film();
        p.link.tv("play"); // the same film, left again at once
        Thread.sleep(150);
        p.link.tv("back");
        boolean stays = false;
        for (int i = 0; i < 25; i++) {
            p.wait("none", 200);
            stays = p.player("vlc") == null || !p.player("vlc").getBoolean("on");
        }
        TestPhone.check("a film left while it starts does not come up later", stays && new JSONObject(p.tv).getString("at").equals("home"));
        keys("louder", "quieter");
        List<String> hand = Files.readAllLines(dir.resolve("hand.txt"));
        TestPhone.check("louder and quieter", hand.contains("Louder") && hand.contains("Quieter"));
        for (int i = 41; i <= 73; i++) p.link.loud(i);
        TestPhone.check("the volume can be dragged, and the phone is told", tv(3000, x -> x.optInt("vol", -1) == 73) != null && Files.readAllLines(dir.resolve("hand.txt")).contains("Loud(73)"));
        p.link.loud(101);
        TestPhone.check("but not beyond its line", tv(700, x -> x.optInt("vol", -1) != 73) == null);
        Thread.sleep(500);
        keep("again");

        p.link.tv("close");
        TestPhone.check("it closes", tv(4000, x -> !x.getBoolean("on")) != null && says("closed", 2000) >= 0);
        Thread.sleep(800);
        p.link.tv("open");
        TestPhone.check("and opens again (" + (t = says("home", 15000)) + " ms)", t >= 0);
        p.link.tv("close");
        TestPhone.check("and closes again", tv(4000, x -> !x.getBoolean("on")) != null);
    }
}
