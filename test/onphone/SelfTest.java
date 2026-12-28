package com.rsevora.reddeck;

import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.json.JSONObject;

/** Runs on the phone, shrunk by the same rules as the app. */
public final class SelfTest {
    public static void main(String[] a) throws Exception {
        byte[] y = Files.readAllBytes(Paths.get(a[0]));
        QrText.look(y, 1920, 1920, 1080);
        long t = System.nanoTime();
        QrText.Look l = QrText.look(y, 1920, 1920, 1080);
        long ms = (System.nanoTime() - t) / 1000000;
        boolean ok = l.text != null && Link.Pc.fromQr(l.text) != null && l.corners.size() >= 3;
        System.out.println((ok ? "ok    " : "WRONG ") + "picture read on the phone (" + ms + " ms, " + l.corners.size() + " corners)");
        LinkedBlockingQueue<String> in = new LinkedBlockingQueue<>();
        Link link = new Link(Link.Pc.fromQr(new String(Files.readAllBytes(Paths.get(a[1])), "UTF-8").trim()), "On-phone test", new Link.Listener() {
            public void connected(Link.Pc pc) { in.add("connected to " + (pc.name.isEmpty() ? "?" : "the PC")); }
            public void message(JSONObject m) { in.add("message " + m.optString("t")); }
            public void lost() { in.add("lost"); }
            public void refused(String why) { in.add("refused " + why); }
            public void failed(String way, String why) { System.out.println("      " + way.replaceAll("[0-9.]{7,}", "...") + ": " + why); }
        });
        link.start();
        String one = in.poll(12, TimeUnit.SECONDS), two = in.poll(6, TimeUnit.SECONDS);
        System.out.println(("connected to the PC".equals(one) && two != null && two.startsWith("message ") ? "ok    " : "WRONG ") + "pairing from the phone: " + one + ", " + two);
        System.exit(0);
    }
}
