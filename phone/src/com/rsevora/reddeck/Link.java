package com.rsevora.reddeck;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.util.Base64;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * The encrypted link to the PC. Uses nothing from Android, so it is also tested on the PC.
 * The PC is trusted only when its certificate has the fingerprint from the QR picture.
 */
final class Link {
    /** Everything needed to find and recognise the PC. */
    static final class Pc {
        String ip, print, name, id, key;
        int port;
        /** Only while pairing. */
        String code;

        static Pc fromQr(String s) {
            String[] p = s.split("\\|", -1);
            if (p.length != 5 || !p[0].equals("RDK2")) return null;
            Pc pc = new Pc();
            try {
                pc.ip = p[1];
                pc.port = Integer.parseInt(p[2]);
                pc.print = p[3];
                pc.code = p[4];
                pc.name = "the PC";
                boolean ip = pc.ip.matches("[0-9]{1,3}(\\.[0-9]{1,3}){3}");
                boolean port = pc.port > 0 && pc.port < 65535;
                return ip && port && Base64.getDecoder().decode(pc.print).length == 32 ? pc : null;
            } catch (IllegalArgumentException e) {
                return null;
            }
        }

        JSONObject json() throws JSONException {
            return new JSONObject().put("ip", ip).put("port", port).put("print", print)
                    .put("name", name).put("id", id).put("key", key);
        }

        static Pc fromJson(JSONObject o) throws JSONException {
            Pc pc = new Pc();
            pc.ip = o.getString("ip");
            pc.port = o.getInt("port");
            pc.print = o.getString("print");
            pc.name = o.getString("name");
            pc.id = o.getString("id");
            pc.key = o.getString("key");
            return pc;
        }
    }

    /** Called from the link's own thread. */
    interface Listener {
        /** Signed in. While pairing the PC object now has its id and key and should be saved. */
        void connected(Pc pc);
        void message(JSONObject m);
        void lost();
        /** The PC does not know this phone (any more), or the code was wrong or too old. */
        void refused(String why);
        /** Told for every way tried, so the screen can say what is going on. */
        default void trying(String way) {}
        default void failed(String way, String why) {}
        /** The PC answered in none of the ways. It is tried again all the time. */
        default void away() {}
    }

    private static final int MAX_LINE = 2 * 1024 * 1024;
    private final Pc pc;
    private final String phone;
    private final Listener out;
    private final ExecutorService writer = Executors.newSingleThreadExecutor();
    private volatile boolean stopped;
    private volatile SSLSocket socket;
    private Thread thread;

    Link(Pc pc, String phone, Listener out) {
        this.pc = pc;
        this.phone = phone;
        this.out = out;
    }

    void start() {
        thread = new Thread(this::run, "link");
        thread.start();
    }

    void stop() {
        stopped = true;
        thread.interrupt();
        writer.shutdownNow();
        // Closing can wait for the network, which the screen's thread must not.
        new Thread(this::close, "close").start();
    }

    private void close() {
        SSLSocket s = socket;
        socket = null;
        if (s != null) {
            try {
                s.close();
            } catch (IOException e) {
                // It is gone either way.
            }
        }
    }

    void send(String player, String action, Object value) {
        try {
            JSONObject o = new JSONObject().put("t", "do").put("p", player).put("a", action);
            if (value != null) o.put("v", value);
            write(o.toString());
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Asks for the film list. */
    void films() {
        write("{\"t\":\"films\"}");
    }

    void picture(String film) {
        film("pic", film, 0);
    }

    /** Plays a film from a place in milliseconds. */
    void open(String film, long at) {
        film("open", film, at);
    }

    /** Asks what is open on the PC; it answers when that is not what the phone has. */
    void desk(String has) {
        ask("desk", "has", has, null);
    }

    void icon(String app) {
        ask("icon", "id", app, null);
    }

    /** A small picture of an open window. */
    void shot(String window) {
        ask("shot", "id", window, null);
    }

    void desk(String action, String id) {
        ask("desk-do", "id", id, action);
    }

    /** The movement that has not been sent yet. */
    private int[] waiting;

    /** Moves the PC's pointer. When the network is slow, movements that wait become one. */
    void move(int x, int y) {
        int[] by = {x, y};
        synchronized (writer) {
            if (waiting != null) {
                waiting[0] += x;
                waiting[1] += y;
                return;
            }
            waiting = by;
        }
        write(() -> {
            synchronized (writer) {
                if (waiting == by) waiting = null;
                return "{\"t\":\"hand\",\"a\":\"by\",\"x\":" + by[0] + ",\"y\":" + by[1] + "}";
            }
        });
    }

    void wheel(int n) {
        act("{\"t\":\"hand\",\"a\":\"wheel\",\"y\":" + n + "}");
    }

    /** Locks the PC, as Windows and L would. */
    void lock() {
        act("{\"t\":\"lock\"}");
    }

    /** A key of TV mode's remote; "open" and "close" start and end it. */
    void tv(String key) {
        act("{\"t\":\"tv\",\"a\":\"" + key + "\"}");
    }

    /** How loud the PC is to be, 0 to 100. */
    void loud(int n) {
        act("{\"t\":\"tv\",\"a\":\"vol\",\"v\":" + n + "}");
    }

    /** What stands in the text box of the service on the TV now; the number is the one the PC gave this box. */
    void type(long box, String s) {
        try {
            write(new JSONObject().put("t", "type").put("n", box).put("s", s).toString());
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    void enter(long box) {
        write("{\"t\":\"type\",\"a\":\"enter\",\"n\":" + box + "}");
    }

    /** One of the remote's fixed actions. */
    void hand(String action) {
        act("{\"t\":\"hand\",\"a\":\"" + action + "\"}");
    }

    /** What moves after a click must not be joined to what moved before it, or the click lands elsewhere. */
    private void act(String line) {
        synchronized (writer) {
            waiting = null;
        }
        write(line);
    }

    private void ask(String what, String key, String value, String action) {
        try {
            write(new JSONObject().put("t", what).put(key, value).putOpt("a", action).toString());
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    private void film(String what, String film, long at) {
        try {
            write(new JSONObject().put("t", what).put("id", film).put("at", at).toString());
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    private void write(String line) {
        write(() -> line);
    }

    private void write(java.util.function.Supplier<String> what) {
        if (stopped) return;
        try {
            writer.execute(() -> {
                String line = what.get();
                SSLSocket s = socket;
                if (s == null) return;
                try {
                    s.getOutputStream().write((line + "\n").getBytes(StandardCharsets.UTF_8));
                } catch (IOException e) {
                    close();
                }
            });
        } catch (java.util.concurrent.RejectedExecutionException e) {
            // Stopped in the same moment.
        }
    }

    private void run() {
        int wait = 500;
        while (!stopped) {
            boolean was = false;
            Set<InetSocketAddress> places = new LinkedHashSet<>();
            places.add(new InetSocketAddress(pc.ip, pc.port));
            places.add(new InetSocketAddress("127.0.0.1", pc.port + 1)); // USB cable
            for (InetSocketAddress a : places) {
                if (!was && !stopped) was = attempt(a);
            }
            if (!was && !stopped) {
                String ip = search();
                if (ip != null && !ip.equals(pc.ip)) was = attempt(new InetSocketAddress(ip, pc.port));
            }
            if (!was && !stopped) out.away();
            wait = was ? 500 : Math.min(wait * 2, 8000);
            try {
                Thread.sleep(wait);
            } catch (InterruptedException e) {
                return;
            }
        }
    }

    /** Connects and stays until the connection ends. Returns whether it got as far as signing in. */
    private boolean attempt(InetSocketAddress a) {
        boolean in = false;
        String way = a.getAddress().isLoopbackAddress() ? "USB cable" : "Wi-Fi, " + a.getAddress().getHostAddress();
        out.trying(way);
        try (Socket plain = new Socket()) {
            plain.connect(a, 2500);
            plain.setTcpNoDelay(true);
            plain.setSoTimeout(8000);
            SSLContext tls = SSLContext.getInstance("TLS");
            tls.init(null, new TrustManager[] {new OnlyThisPc(pc.print)}, null);
            try (SSLSocket s = (SSLSocket) tls.getSocketFactory().createSocket(plain, a.getHostString(), a.getPort(), true)) {
                s.startHandshake();
                JSONObject hello = new JSONObject();
                if (pc.code != null) hello.put("t", "pair").put("code", pc.code).put("name", phone);
                else hello.put("t", "hello").put("id", pc.id).put("key", pc.key);
                OutputStream o = s.getOutputStream();
                o.write((hello + "\n").getBytes(StandardCharsets.UTF_8));
                InputStream i = s.getInputStream();
                Lines lines = new Lines(i);
                JSONObject r = new JSONObject(lines.next());
                if (!r.optString("t").equals("ok")) {
                    stopped = true;
                    out.refused(r.optString("why"));
                    return false;
                }
                pc.name = r.optString("pc", pc.name);
                if (pc.code != null) {
                    pc.id = r.getString("id");
                    pc.key = r.getString("key");
                    pc.code = null;
                }
                String ip = a.getAddress().getHostAddress();
                if (!a.getAddress().isLoopbackAddress()) pc.ip = ip;
                in = true;
                socket = s;
                if (stopped) return true;
                out.connected(pc);
                s.setSoTimeout(20000);
                boolean asked = false;
                while (!stopped) {
                    try {
                        JSONObject m = new JSONObject(lines.next());
                        asked = false;
                        if (!m.optString("t").equals("pong")) out.message(m);
                    } catch (java.net.SocketTimeoutException e) {
                        if (asked) break; // no answer to the last question either
                        asked = true;
                        write("{\"t\":\"ping\"}");
                    }
                }
            }
        } catch (IOException | JSONException | java.security.GeneralSecurityException e) {
            // The caller tries again later.
            if (!in && !stopped) out.failed(way, why(e));
        } finally {
            socket = null;
        }
        if (in && !stopped) out.lost();
        return in;
    }

    private static String why(Exception e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof CertificateException) return "that is another PC";
        }
        if (e instanceof java.net.SocketTimeoutException) return "no answer";
        if (e instanceof java.net.ConnectException || e instanceof java.net.NoRouteToHostException) return "not reachable";
        return e.toString();
    }

    /** Asks the network for the PC, for when the router gave it a new address. */
    private String search() {
        try (DatagramSocket s = new DatagramSocket()) {
            s.setBroadcast(true);
            s.setSoTimeout(900);
            byte[] q = ("RDK?" + pc.print).getBytes(StandardCharsets.US_ASCII);
            s.send(new DatagramPacket(q, q.length, InetAddress.getByName("255.255.255.255"), pc.port));
            DatagramPacket r = new DatagramPacket(new byte[16], 16);
            s.receive(r);
            boolean ok = new String(r.getData(), 0, r.getLength(), StandardCharsets.US_ASCII).equals("RDK!");
            return ok ? r.getAddress().getHostAddress() : null; // who it really is shows in the certificate
        } catch (IOException e) {
            return null;
        }
    }

    private static final class Lines {
        private final InputStream in;
        private final byte[] b = new byte[16 * 1024];
        private int at, end;
        private final ByteArrayOutputStream line = new ByteArrayOutputStream();

        Lines(InputStream in) {
            this.in = in;
        }

        /** Keeps what it has when the wait times out, so the next call goes on from there. */
        String next() throws IOException {
            while (true) {
                for (int i = at; i < end; i++) {
                    if (b[i] == '\n') {
                        line.write(b, at, i - at);
                        at = i + 1;
                        String s = line.toString("UTF-8");
                        line.reset();
                        return s;
                    }
                }
                line.write(b, at, end - at);
                at = end = 0;
                if (line.size() > MAX_LINE) throw new IOException("too long");
                int n = in.read(b);
                if (n < 0) throw new IOException("closed");
                end = n;
            }
        }
    }

    private static final class OnlyThisPc implements X509TrustManager {
        private final byte[] print;

        OnlyThisPc(String print) {
            this.print = Base64.getDecoder().decode(print);
        }

        @Override
        public void checkServerTrusted(X509Certificate[] c, String how) throws CertificateException {
            try {
                byte[] is = MessageDigest.getInstance("SHA-256").digest(c[0].getEncoded());
                if (!MessageDigest.isEqual(is, print)) throw new CertificateException("another PC");
            } catch (java.security.NoSuchAlgorithmException e) {
                throw new CertificateException(e);
            }
        }

        @Override
        public void checkClientTrusted(X509Certificate[] c, String how) throws CertificateException {
            throw new CertificateException("not a server");
        }

        @Override
        public X509Certificate[] getAcceptedIssuers() {
            return new X509Certificate[0];
        }
    }
}
