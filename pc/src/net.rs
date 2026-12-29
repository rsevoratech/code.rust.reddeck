//! The encrypted link. Every connection is TLS with this PC's own certificate, which the phone
//! recognises by the fingerprint it read from the QR picture. Nothing is answered before sign-in.
use crate::{desk, films, hand, tv};
use crate::films::Who;
use crate::hub::Ev;
use crate::store::{Pairing, Store, try_code};
use rustls::ServerConnection;
use rustls::pki_types::{CertificateDer, PrivateKeyDer, PrivatePkcs8KeyDer};
use serde_json::{Value, json};
use std::io::{self, Read, Write};
use std::net::{IpAddr, Ipv4Addr, Shutdown, TcpListener, TcpStream, UdpSocket};
use std::sync::atomic::{AtomicBool, AtomicUsize, Ordering::SeqCst};
use std::sync::mpsc::Sender;
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};

const SIGN_IN_TIME: Duration = Duration::from_secs(8);
const QUIET_TIME: Duration = Duration::from_secs(60);
const MAX_LINE: usize = 2048;
const MAX_WAITING: usize = 6;

pub struct App {
    pub store: Mutex<Store>,
    pub pairing: Mutex<Option<Pairing>>,
    pub clients: Mutex<Vec<Arc<Client>>>,
    pub hub: Sender<Ev>,
    pub films: Sender<films::Msg>,
    pub desk: Sender<desk::Msg>,
    pub hand: Arc<hand::Hand>,
    pub tv: tv::Tv,
    /// Where the settings are.
    pub dir: std::path::PathBuf,
    /// Whether VLC plays something now; background work waits meanwhile.
    pub playing: AtomicBool,
    /// The films last listed.
    pub shelf: films::List,
    pub port: u16,
    /// Whether the phone can reach this PC over Wi-Fi (the firewall rule is there).
    pub open: AtomicBool,
    pub waiting: AtomicUsize,
    /// Called when something shown in the window changed.
    pub changed: Box<dyn Fn() + Send + Sync>,
}

pub struct Client {
    sock: TcpStream,
    tls: Mutex<ServerConnection>,
    pub id: String,
    pub name: String,
}

fn bad(e: impl ToString) -> io::Error {
    io::Error::other(e.to_string())
}

fn write_out(sock: &TcpStream, tls: &mut ServerConnection) -> io::Result<()> {
    while tls.wants_write() {
        tls.write_tls(&mut &*sock)?;
    }
    Ok(())
}

fn send_on(sock: &TcpStream, tls: &mut ServerConnection, line: &str) -> io::Result<()> {
    for part in line.as_bytes().chunks(16 * 1024) {
        tls.writer().write_all(part)?;
        write_out(sock, tls)?;
    }
    tls.writer().write_all(b"\n")?;
    write_out(sock, tls)
}

impl Client {
    /// Sends one message; a phone that no longer takes it is disconnected.
    pub fn send(&self, line: &str) {
        let r = send_on(&self.sock, &mut self.tls.lock().unwrap(), line);
        if r.is_err() {
            self.close();
        }
    }
    pub fn close(&self) {
        let _ = self.sock.shutdown(Shutdown::Both);
    }
}

/// Reads lines. The lock on the connection is never held while waiting for the network.
struct Lines {
    plain: Vec<u8>,
}

impl Lines {
    fn next(&mut self, sock: &TcpStream, tls: &Mutex<ServerConnection>, end: Option<Instant>) -> io::Result<String> {
        let mut raw = [0u8; 4096];
        loop {
            if let Some(i) = self.plain.iter().position(|b| *b == b'\n') {
                let rest = self.plain.split_off(i + 1);
                let mut line = std::mem::replace(&mut self.plain, rest);
                line.pop();
                return String::from_utf8(line).map_err(bad);
            }
            if self.plain.len() > MAX_LINE {
                return Err(bad("line too long"));
            }
            let wait = match end {
                Some(t) => t.checked_duration_since(Instant::now()).filter(|d| d.as_millis() > 0).ok_or(bad("too slow"))?,
                None => QUIET_TIME,
            };
            sock.set_read_timeout(Some(wait))?;
            let n = (&mut &*sock).read(&mut raw)?;
            if n == 0 {
                return Err(bad("closed"));
            }
            let mut tls = tls.lock().unwrap();
            let mut left = &raw[..n];
            while !left.is_empty() {
                if tls.read_tls(&mut left)? == 0 {
                    return Err(bad("closed")); // it said goodbye; what it sends after that is never read
                }
                let state = tls.process_new_packets();
                write_out(sock, &mut tls)?; // also carries the reason for a refusal
                let have = state.map_err(bad)?.plaintext_bytes_to_read();
                let at = self.plain.len();
                self.plain.resize(at + have, 0);
                tls.reader().read_exact(&mut self.plain[at..])?;
            }
        }
    }
}

pub fn tls_config(store: &Store) -> Result<Arc<rustls::ServerConfig>, String> {
    // Deprecated only for lacking post-quantum key exchange, which Android 9 cannot do either.
    #[allow(deprecated)]
    let provider = Arc::new(rustls::crypto::ring::default_provider());
    let key = PrivateKeyDer::Pkcs8(PrivatePkcs8KeyDer::from(store.key.clone()));
    rustls::ServerConfig::builder_with_provider(provider)
        .with_protocol_versions(&[&rustls::version::TLS13, &rustls::version::TLS12])
        .and_then(|b| b.with_no_client_auth().with_single_cert(vec![CertificateDer::from(store.cert.clone())], key))
        .map(Arc::new)
        .map_err(|e| e.to_string())
}

fn near(ip: IpAddr) -> bool {
    match ip {
        IpAddr::V4(a) => a.is_private() || a.is_loopback() || a.is_link_local(),
        _ => false,
    }
}

/// Listens on the given address until the program ends.
pub fn listen(app: Arc<App>, addr: Ipv4Addr, port: u16) -> io::Result<()> {
    let l = TcpListener::bind((addr, port))?;
    let config = tls_config(&app.store.lock().unwrap()).map_err(bad)?;
    std::thread::spawn(move || {
        for s in l.incoming() {
            let Ok(s) = s else {
                std::thread::sleep(Duration::from_millis(200));
                continue;
            };
            let ok = s.peer_addr().is_ok_and(|p| near(p.ip()));
            if !ok || app.waiting.fetch_add(1, SeqCst) >= MAX_WAITING {
                if ok {
                    app.waiting.fetch_sub(1, SeqCst);
                }
                continue;
            }
            let (app, config) = (app.clone(), config.clone());
            std::thread::spawn(move || {
                let _ = serve(app, s, config);
            });
        }
    });
    Ok(())
}

/// Counts a connection as waiting until it signed in or ended.
struct Waiting<'a>(&'a App);
impl Drop for Waiting<'_> {
    fn drop(&mut self) {
        self.0.waiting.fetch_sub(1, SeqCst);
    }
}

fn serve(app: Arc<App>, sock: TcpStream, config: Arc<rustls::ServerConfig>) -> io::Result<()> {
    let waiting = Waiting(&app);
    sock.set_nodelay(true)?;
    sock.set_write_timeout(Some(Duration::from_secs(4)))?;
    let tls = Mutex::new(ServerConnection::new(config).map_err(bad)?);
    let mut lines = Lines { plain: vec![] };
    let first = lines.next(&sock, &tls, Some(Instant::now() + SIGN_IN_TIME))?;
    let v: Value = serde_json::from_str(&first).map_err(bad)?;
    let (id, name) = match sign_in(&app, &v) {
        Ok((id, name, answer)) => {
            send_on(&sock, &mut tls.lock().unwrap(), &answer.to_string())?;
            (id, name)
        }
        Err(why) => {
            std::thread::sleep(Duration::from_millis(400)); // makes guessing slow
            return send_on(&sock, &mut tls.lock().unwrap(), &json!({"t": "no", "why": why}).to_string());
        }
    };
    drop(waiting);
    let me = Arc::new(Client { sock, tls, id, name });
    {
        let mut c = app.clients.lock().unwrap();
        // The same phone coming back replaces its old connection.
        c.retain(|o| {
            let old = o.id == me.id;
            if old {
                o.close();
            }
            !old
        });
        c.push(me.clone());
    }
    let _ = app.hub.send(Ev::Joined(me.clone()));
    me.send(&app.tv.state());
    (app.changed)();
    while let Ok(line) = lines.next(&me.sock, &me.tls, None) {
        let Ok(v) = serde_json::from_str::<Value>(&line) else { break };
        match v["t"].as_str() {
            Some("ping") => me.send("{\"t\":\"pong\"}"),
            Some("films") => {
                let _ = app.films.send(films::Msg::List(Who::Phone(me.clone())));
            }
            Some("pic") => {
                let _ = app.films.send(films::Msg::Picture(Who::Phone(me.clone()), v["id"].as_str().unwrap_or("").into()));
            }
            Some("open") => {
                let at = v["at"].as_i64().filter(|a| (0..=172_800_000).contains(a)).unwrap_or(0);
                films::HURRY.store(true, SeqCst);
                let _ = app.films.send(films::Msg::Open(Who::Phone(me.clone()), v["id"].as_str().unwrap_or("").into(), at));
            }
            Some("desk") => {
                let _ = app.desk.send(desk::Msg::Look(me.clone(), v["has"].as_str().unwrap_or("").into()));
            }
            Some("icon") => {
                let _ = app.desk.send(desk::Msg::Icon(me.clone(), v["id"].as_str().unwrap_or("").into()));
            }
            Some("shot") => {
                let _ = app.desk.send(desk::Msg::Shot(me.clone(), v["id"].as_str().unwrap_or("").into()));
            }
            Some("desk-do") => {
                if let Some(d) = desk::Do::parse(&v) {
                    let _ = app.desk.send(desk::Msg::Do(me.clone(), d));
                }
            }
            Some("hand") => match hand::Do::parse(&v) {
                Some(d) if app.hand.on.load(SeqCst) => app.hand.act(d),
                Some(hand::Do::By(..) | hand::Do::Wheel(_)) => {}
                _ => me.send("{\"t\":\"note\",\"s\":\"Magic remote is off on the PC\"}"),
            },
            Some("tv") => {
                if let Some(k) = tv::Key::parse(&v) {
                    tv::key(&app, k);
                }
            }
            Some("type") => {
                if let Some(m) = tv::typed(&v) {
                    app.tv.tell(m);
                }
            }
            Some("lock") => {
                if crate::system::lock() {
                    let _ = app.hub.send(Ev::Hush);
                } else {
                    me.send("{\"t\":\"note\",\"s\":\"Windows did not lock the PC\"}");
                }
            }
            Some("do") => {
                if let Some(a) = crate::hub::Act::parse(&v) {
                    let _ = app.hub.send(Ev::Do(a));
                }
            }
            _ => break,
        }
    }
    me.close();
    app.hand.let_go();
    app.clients.lock().unwrap().retain(|c| !Arc::ptr_eq(c, &me));
    let _ = app.hub.send(Ev::Left);
    (app.changed)();
    Ok(())
}

fn host() -> String {
    std::env::var("COMPUTERNAME").unwrap_or_else(|_| "PC".into())
}

fn sign_in(app: &App, v: &Value) -> Result<(String, String, Value), &'static str> {
    let s = |k: &str| v[k].as_str().unwrap_or("");
    match s("t") {
        "hello" => {
            let store = app.store.lock().unwrap();
            let p = store.check(s("id"), s("key")).ok_or("unknown")?;
            Ok((p.id.clone(), p.name.clone(), json!({"t": "ok", "pc": host()})))
        }
        "pair" => {
            if !try_code(&mut app.pairing.lock().unwrap(), s("code")) {
                (app.changed)();
                return Err("code");
            }
            let mut store = app.store.lock().unwrap();
            let (id, key) = store.add_phone(s("name")).map_err(|_| "full")?;
            let name = store.phones.last().map(|p| p.name.clone()).unwrap_or_default();
            Ok((id.clone(), name, json!({"t": "ok", "id": id, "key": key, "pc": host()})))
        }
        _ => Err("what"),
    }
}

/// The address phones on the same network reach this PC at. Nothing is sent for this.
pub fn own_address() -> Option<Ipv4Addr> {
    let s = UdpSocket::bind((Ipv4Addr::UNSPECIFIED, 0)).ok()?;
    s.connect((Ipv4Addr::new(192, 0, 2, 1), 9)).ok()?;
    match s.local_addr().ok()?.ip() {
        IpAddr::V4(a) if !a.is_loopback() && !a.is_unspecified() => Some(a),
        _ => None,
    }
}

/// This PC's fingerprint as text, without the filling signs at the end.
fn print_text(app: &App) -> String {
    crate::util::b64(&app.store.lock().unwrap().fingerprint()).trim_end_matches('=').into()
}

/// What the QR picture says.
pub fn pair_text(app: &App) -> Option<String> {
    let p = app.pairing.lock().unwrap();
    let code = &p.as_ref().filter(|p| p.alive())?.code;
    let ip = own_address().unwrap_or(Ipv4Addr::LOCALHOST);
    // Every character less makes the squares larger and easier to scan.
    Some(format!("RDK2|{ip}|{}|{}|{code}", app.port, print_text(app)))
}

/// Answers a paired phone that lost the address. It has to name this PC's fingerprint, so
/// other devices on the network learn nothing.
pub fn answer_searches(app: Arc<App>) -> io::Result<()> {
    let s = UdpSocket::bind((Ipv4Addr::UNSPECIFIED, app.port))?;
    let want = format!("RDK?{}", print_text(&app));
    std::thread::spawn(move || {
        let mut b = [0u8; 128];
        loop {
            match s.recv_from(&mut b) {
                Ok((n, from)) if near(from.ip()) && b[..n] == *want.as_bytes() => {
                    let _ = s.send_to(b"RDK!", from);
                }
                Ok(_) => {}
                Err(_) => std::thread::sleep(Duration::from_millis(200)),
            }
        }
    });
    Ok(())
}
