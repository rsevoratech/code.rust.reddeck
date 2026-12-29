package com.rsevora.reddeck;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import org.json.JSONArray;
import org.json.JSONObject;

/** Plays the phone against a real Red Deck, with the app's own link code. */
public final class TestPhone {
    static int bad;

    static void check(String what, boolean ok) {
        System.out.println((ok ? "ok    " : "WRONG ") + what);
        if (!ok) bad++;
    }

    static final class Phone implements Link.Listener {
        final LinkedBlockingQueue<Object> in = new LinkedBlockingQueue<>();
        final Link link;
        JSONObject last;
        String tv;
        int art, icons;

        Phone(Link.Pc pc) {
            link = new Link(pc, "Test phone", this);
            link.start();
        }

        public void connected(Link.Pc pc) { in.add("in"); }
        public void message(JSONObject m) {
            if (m.optString("t").equals("tv")) tv = m.toString();
            in.add(m);
        }
        public void lost() { in.add("lost"); }
        public void refused(String why) { in.add("no " + why); }

        String word(int ms) throws InterruptedException {
            long end = System.currentTimeMillis() + ms;
            while (true) {
                Object o = in.poll(Math.max(1, end - System.currentTimeMillis()), TimeUnit.MILLISECONDS);
                if (o == null || o instanceof String) return (String) o;
            }
        }

        JSONObject player(String id) {
            JSONArray a = last == null ? new JSONArray() : last.getJSONArray("players");
            for (int i = 0; i < a.length(); i++) if (a.getJSONObject(i).getString("id").toLowerCase().contains(id)) return a.getJSONObject(i);
            return null;
        }

        JSONObject wait(String kind, int ms) throws InterruptedException {
            long end = System.currentTimeMillis() + ms;
            while (true) {
                Object o = in.poll(Math.max(1, end - System.currentTimeMillis()), TimeUnit.MILLISECONDS);
                if (o == null) return null;
                if (o instanceof JSONObject && ((JSONObject) o).getString("t").equals(kind)) return (JSONObject) o;
                if (o instanceof JSONObject && ((JSONObject) o).getString("t").equals("state")) last = (JSONObject) o;
            }
        }

        /** Waits until the player looks as asked; returns milliseconds, or -1. */
        long until(String id, int ms, Predicate<JSONObject> p) throws InterruptedException {
            long from = System.nanoTime();
            while (true) {
                JSONObject now = player(id);
                if (now != null && p.test(now)) return (System.nanoTime() - from) / 1000000;
                long left = ms - (System.nanoTime() - from) / 1000000;
                Object o = left <= 0 ? null : in.poll(left, TimeUnit.MILLISECONDS);
                if (o == null) return -1;
                if (o instanceof JSONObject) {
                    JSONObject m = (JSONObject) o;
                    if (m.getString("t").equals("state")) last = m;
                    if (m.getString("t").equals("art")) art++;
                    if (m.getString("t").equals("icon") && !m.isNull("data")) icons++;
                }
            }
        }
    }

    static Link.Pc copy(Link.Pc p) {
        return Link.Pc.fromJson(p.json());
    }

    static void controls(Phone p, String id) throws InterruptedException {
        String real = p.player(id).getString("id");
        boolean on = p.player(id).getBoolean("on");
        p.link.send(real, "seek", 60000);
        long t = p.until(id, 4000, x -> Math.abs(x.getLong("pos") - 60000) < 2500);
        check(id + ": jump to 1:00 (" + t + " ms)", t >= 0);
        p.link.send(real, "skip", -10000);
        t = p.until(id, 4000, x -> Math.abs(x.getLong("pos") - 50000) < 2500);
        check(id + ": back 10 seconds (" + t + " ms)", t >= 0);
        for (int v = 90; v >= 30; v -= 5) p.link.send(real, "vol", v);
        t = p.until(id, 4000, x -> Math.abs(x.optInt("vol", -9) - 30) <= 1);
        check(id + ": volume by sliding to 30 (" + t + " ms)", t >= 0);
        p.link.send(real, "toggle", null);
        t = p.until(id, 4000, x -> x.getBoolean("on") != on);
        check(id + ": pause (" + t + " ms)", t >= 0);
        p.link.send(real, "seek", 90000);
        t = p.until(id, 4000, x -> Math.abs(x.getLong("pos") - 90000) < 1500);
        check(id + ": jump while paused (" + t + " ms)", t >= 0);
        int most = p.player(id).getInt("most");
        p.link.send(real, "vol", 200);
        t = p.until(id, 3000, x -> x.optInt("vol", -9) == most);
        check(id + ": as loud as it can be, " + most + " % (" + t + " ms)", t >= 0 && most == (id.equals("vlc") ? 200 : 100));
        p.link.send(real, "vol", 100);
        p.until(id, 3000, x -> x.optInt("vol", -9) == 100);
        p.link.send(real, "toggle", null);
        t = p.until(id, 4000, x -> x.getBoolean("on") == on);
        check(id + ": play again (" + t + " ms)", t >= 0);
    }

    static void films(Phone p) throws InterruptedException {
        p.link.films();
        JSONObject list = p.wait("films", 5000);
        JSONArray a = list == null ? new JSONArray() : list.getJSONArray("list");
        check("the film is listed with a clean name", a.length() == 1 && a.getJSONObject(0).getString("title").equals("Test Film") && a.getJSONObject(0).getInt("year") == 2020);
        if (a.length() != 1) return;
        String id = a.getJSONObject(0).getString("id");
        p.link.open("../../secret", 0);
        p.link.open(id, 600000);
        long t = p.until("vlc", 8000, x -> x.getString("title").equals("Test Film") && Math.abs(x.getLong("pos") - 602000) < 4000);
        check("a tap plays the film from 10:00 (" + t + " ms)", t >= 0 && p.player("vlc").getString("film").equals(id));
        p.link.picture(id);
        check("no picture is made while a film plays", p.wait("pic", 5000) == null);
        p.link.send("vlc", "toggle", null);
        JSONObject pic = p.wait("pic", 30000);
        check("a film without a picture says so", pic != null && pic.isNull("data"));
        check("app icons arrive (" + p.icons + ")", p.icons >= 2);
    }

    public static void main(String[] a) throws Exception {
        String qr = new String(Files.readAllBytes(Paths.get(a[0])), "UTF-8");
        Link.Pc pc = Link.Pc.fromQr(qr);
        check("picture text is understood", pc != null);
        check("other pictures are not", Link.Pc.fromQr("https://example.com") == null && Link.Pc.fromQr(qr.replace("RDK2", "RDK9")) == null);

        Link.Pc liar = Link.Pc.fromQr(qr);
        liar.print = (liar.print.charAt(0) == 'A' ? "B" : "A") + liar.print.substring(1);
        Phone fooled = new Phone(liar);
        check("a PC with another certificate is not trusted", fooled.word(4000) == null && liar.code != null);
        fooled.link.stop();

        Link.Pc guess = Link.Pc.fromQr(qr);
        guess.code = "x" + guess.code.substring(1);
        check("a wrong code is refused", "no code".equals(new Phone(guess).word(8000)));

        Phone p = new Phone(pc);
        check("pairing", "in".equals(p.word(8000)) && pc.id != null && pc.key != null && pc.code == null);
        check("the same code does not work twice", "no code".equals(new Phone(Link.Pc.fromQr(qr)).word(8000)));

        check("VLC is listed", p.until("vlc", 9000, x -> !x.getBoolean("basic") && x.getLong("dur") > 100000) >= 0);
        check("the Windows player is listed", p.until("powershell", 9000, x -> x.getLong("dur") > 100000) >= 0);
        if (p.player("vlc") != null) controls(p, "vlc");
        if (p.player("powershell") != null) controls(p, "powershell");
        // The test build only writes down that it would lock, and pauses only the players of this test.
        p.link.lock();
        check("locking pauses VLC", p.until("vlc", 4000, x -> !x.getBoolean("on")) >= 0);
        check("and every other player", p.until("powershell", 4000, x -> !x.getBoolean("on")) >= 0);
        p.link.lock();
        check("one that is paused stays so", p.until("vlc", 1500, x -> x.getBoolean("on")) < 0 && !p.player("powershell").getBoolean("on"));
        p.link.send("vlc", "toggle", null);
        check("VLC can go on", p.until("vlc", 4000, x -> x.getBoolean("on")) >= 0);
        p.link.send(p.player("powershell").getString("id"), "toggle", null);
        check("and the other player", p.until("powershell", 4000, x -> x.getBoolean("on")) >= 0);
        JSONArray tracks = p.player("vlc").getJSONArray("audio");
        check("VLC's audio track is listed", tracks.length() == 1);
        if (tracks.length() == 1) {
            int n = tracks.getJSONArray(0).getInt(0);
            p.link.send("vlc", "audio", n);
            check("audio track is chosen", p.until("vlc", 3000, x -> x.optInt("audioOn", -9) == n) >= 0);
        }
        for (int ms : new int[] {500, -1250, 0}) {
            p.link.send("vlc", "delay", ms);
            check("subtitles " + ms + " ms later", p.until("vlc", 3000, x -> x.optInt("delay", -9) == ms) >= 0);
        }
        p.link.send("vlc", "delay", 90000);
        p.link.send("vlc", "run", "calc.exe");
        p.link.send("vlc", "vol", 5000);
        p.link.send("nobody", "toggle", null);
        check("unknown wishes change nothing", p.until("vlc", 1500, x -> x.optInt("vol") != 100 || x.optInt("delay", -9) != 0) < 0);
        System.out.println("      covers received: " + p.art);

        films(p);

        Link.Pc thief = copy(pc);
        thief.key = "A" + thief.key.substring(1).toLowerCase();
        check("a wrong key is refused", "no unknown".equals(new Phone(thief).word(8000)));

        Phone again = new Phone(copy(pc));
        check("coming back with the key", "in".equals(again.word(8000)));
        check("the old connection ends", "lost".equals(p.word(3000)));
        p.link.stop();

        check("what comes after a goodbye does not keep the PC busy", goodbye(pc.port + 1));

        // Strangers: silence, noise, and more connections than allowed.
        long from = System.currentTimeMillis();
        Socket quiet = new Socket();
        quiet.connect(new InetSocketAddress("127.0.0.1", pc.port + 1), 2000);
        quiet.setSoTimeout(12000);
        Socket noise = new Socket("127.0.0.1", pc.port + 1);
        noise.setSoTimeout(5000);
        noise.getOutputStream().write("GET / HTTP/1.1\r\n\r\n".getBytes());
        check("noise is cut off", ended(noise));
        Socket[] many = new Socket[20];
        for (int i = 0; i < many.length; i++) many[i] = new Socket("127.0.0.1", pc.port + 1);
        int cut = 0;
        for (Socket s : many) {
            s.setSoTimeout(150);
            if (ended(s)) cut++;
        }
        check("only a few strangers may wait (" + cut + " of 20 cut)", cut >= 14);
        check("a silent stranger is cut off after " + (ended(quiet) ? System.currentTimeMillis() - from : -1) + " ms",
                System.currentTimeMillis() - from < 11000);
        for (Socket s : many) s.close();
        again.link.send("vlc", "toggle", null);
        check("the phone still works after that", again.until("vlc", 4000, x -> !x.getBoolean("on")) >= 0);
        long pid = Long.parseLong(a[1]);
        java.time.Duration c0 = cpu(pid);
        again.until("none", 8000, x -> false);
        System.out.printf("with a phone: %.2f %% of one processor core%n", cpu(pid).minus(c0).toMillis() / 80.0);
        again.link.stop();
        System.out.println(bad == 0 ? "ALL GOOD" : bad + " WRONG");
        System.exit(bad);
    }

    /** Ends the encrypted part, then sends one more byte. The PC has to hang up instead of looking at it for ever. */
    static boolean goodbye(int port) throws Exception {
        javax.net.ssl.SSLContext c = javax.net.ssl.SSLContext.getInstance("TLS");
        c.init(null, new javax.net.ssl.TrustManager[] {new javax.net.ssl.X509TrustManager() {
            public void checkClientTrusted(java.security.cert.X509Certificate[] x, String s) { }
            public void checkServerTrusted(java.security.cert.X509Certificate[] x, String s) { }
            public java.security.cert.X509Certificate[] getAcceptedIssuers() { return new java.security.cert.X509Certificate[0]; }
        }}, null);
        try (Socket raw = new Socket("127.0.0.1", port)) {
            raw.setSoTimeout(3000);
            javax.net.ssl.SSLSocket s = (javax.net.ssl.SSLSocket) c.getSocketFactory().createSocket(raw, "127.0.0.1", port, false);
            s.startHandshake();
            s.shutdownOutput();
            Thread.sleep(300);
            raw.getOutputStream().write(1);
            return ended(raw);
        }
    }

    static java.time.Duration cpu(long pid) {
        return ProcessHandle.of(pid).flatMap(p -> p.info().totalCpuDuration()).orElse(java.time.Duration.ZERO);
    }

    static boolean ended(Socket s) {
        try {
            while (s.getInputStream().read() >= 0) { }
            return true;
        } catch (java.net.SocketTimeoutException e) {
            return false;
        } catch (IOException e) {
            return true;
        }
    }
}
