//! VLC through its own web interface, which answers only on this PC and only with a password.
//! Red Deck switches it on by itself. A VLC that was already open before that is still picked up,
//! through the same messages a keyboard's media keys send; the rest follows at its next start.
use crate::util::{b64, random};
use serde_json::Value;
use std::io::{self, Read, Write};
use std::net::{Ipv4Addr, SocketAddr, TcpStream};
use std::path::{Path, PathBuf};
use std::time::Duration;
use windows::Win32::Foundation::{ERROR_SUCCESS, HWND, LPARAM, WPARAM};
use windows::Win32::System::Registry::{HKEY_LOCAL_MACHINE, RRF_RT_REG_SZ, RegGetValueW};
use windows::Win32::UI::WindowsAndMessaging::*;
use windows::core::{BOOL, w};

pub const PORT: u16 = 47815;

pub static OTHER_FILE: std::sync::OnceLock<PathBuf> = std::sync::OnceLock::new();

pub fn settings_file() -> Option<PathBuf> {
    if let Some(f) = OTHER_FILE.get() {
        return Some(f.clone()); // only set by tests
    }
    Some(PathBuf::from(std::env::var_os("APPDATA")?).join("vlc").join("vlcrc"))
}

fn value<'a>(text: &'a str, key: &str) -> Option<&'a str> {
    text.lines().find_map(|l| l.strip_prefix(key)?.strip_prefix('=')).map(str::trim).filter(|v| !v.is_empty())
}

/// Where to reach VLC, if it was connected.
#[derive(Clone, PartialEq)]
pub struct Link {
    pub port: u16,
    pub password: String,
}

pub fn link(text: &str) -> Option<Link> {
    let on = value(text, "extraintf")?.split(':').any(|x| x == "http");
    let port = value(text, "http-port")?.parse().ok()?;
    on.then(|| Link { port, password: value(text, "http-password").unwrap_or("").into() }).filter(|l| !l.password.is_empty())
}

fn set(text: &str, key: &str, new: &str) -> String {
    let nl = if text.contains("\r\n") { "\r\n" } else { "\n" };
    let (on, off) = (format!("{key}="), format!("#{key}="));
    let line = format!("{on}{new}");
    let mut done = false;
    let mut out: Vec<String> = vec![];
    for l in text.lines() {
        if l.starts_with(&on) || l.starts_with(&off) {
            if !done {
                out.push(line.clone());
            }
            done = true;
        } else {
            out.push(l.into());
        }
    }
    if !done {
        out.push(line);
    }
    out.join(nl) + nl
}

pub fn connected_text(text: &str, password: &str) -> String {
    let more = match value(text, "extraintf") {
        Some(v) if v.split(':').any(|x| x == "http") => v.to_string(),
        Some(v) => format!("{v}:http"),
        None => "http".into(),
    };
    let t = set(text, "extraintf", &more);
    let t = set(&t, "http-host", "127.0.0.1");
    let t = set(&t, "http-port", &PORT.to_string());
    set(&t, "http-password", password)
}

/// Switches the web interface on where that was not done yet. The first time, the settings from
/// before are kept beside the file.
pub fn ensure_link() {
    let (Some(file), Some(_)) = (settings_file(), program()) else { return };
    let old = match std::fs::read_to_string(&file) {
        Ok(t) => t,
        Err(e) if e.kind() == io::ErrorKind::NotFound => String::new(),
        Err(_) => return,
    };
    if link(&old).is_some() {
        return;
    }
    let keep = file.with_file_name("vlcrc.before-red-deck");
    if !old.is_empty() && !keep.exists() && std::fs::write(&keep, &old).is_err() {
        return;
    }
    let password: String = random::<16>().iter().map(|b| format!("{b:02x}")).collect();
    if let Some(d) = file.parent() {
        let _ = std::fs::create_dir_all(d);
    }
    let tmp = file.with_file_name("vlcrc.red-deck-new");
    let _ = std::fs::write(&tmp, connected_text(&old, &password)).and_then(|_| std::fs::rename(&tmp, &file));
}

/// The settings with our web interface switched off again; any other interface stays.
fn undone_text(text: &str) -> String {
    let left: Vec<&str> = value(text, "extraintf").unwrap_or("").split(':').filter(|x| !x.is_empty() && *x != "http").collect();
    let t = set(text, "extraintf", &left.join(":"));
    let t = [("http-host", ""), ("http-port", "8080"), ("http-password", "")].iter().fold(t, |t, (k, v)| set(&t, k, v));
    let nl = if t.contains("\r\n") { "\r\n" } else { "\n" };
    let off = |l: &str| ["http-host=", "http-port=", "http-password="].iter().any(|k| l.starts_with(k)) || l == "extraintf=";
    t.lines().map(|l| if off(l) { format!("#{l}{nl}") } else { format!("{l}{nl}") }).collect()
}

/// Switches the web interface off again, if it is the one Red Deck switched on.
pub fn undo_link() {
    let Some(file) = settings_file() else { return };
    let Ok(old) = std::fs::read_to_string(&file) else { return };
    if link(&old).is_some_and(|l| l.port == PORT) {
        let tmp = file.with_file_name("vlcrc.red-deck-new");
        let _ = std::fs::write(&tmp, undone_text(&old)).and_then(|_| std::fs::rename(&tmp, &file));
    }
}

/// Where VLC is installed.
pub fn program() -> Option<PathBuf> {
    let mut b = [0u16; 512];
    let mut n = size_of_val(&b) as u32;
    let r = unsafe {
        RegGetValueW(HKEY_LOCAL_MACHINE, w!("SOFTWARE\\VideoLAN\\VLC"), w!("InstallDir"), RRF_RT_REG_SZ, None, Some(b.as_mut_ptr() as _), Some(&mut n))
    };
    let len = (n as usize / 2).saturating_sub(1);
    let p = PathBuf::from(String::from_utf16_lossy(b.get(..len)?)).join("vlc.exe");
    (r == ERROR_SUCCESS && p.exists()).then_some(p)
}

pub fn current_link() -> Option<Link> {
    link(&std::fs::read_to_string(settings_file()?).ok()?)
}

#[derive(Clone, Copy)]
pub enum Cmd {
    Toggle,
    Pause,
    Stop,
    Prev,
    Next,
    Full,
    Seek(i64),
    Volume(u8),
    Audio(i64),
    Subs(i64),
    /// How much later the subtitles come, in milliseconds.
    Delay(i64),
}

impl Cmd {
    fn query(self) -> String {
        match self {
            Cmd::Toggle => "pl_pause".into(),
            Cmd::Pause => "pl_forcepause".into(), // leaves a paused one paused
            Cmd::Stop => "pl_stop".into(),
            Cmd::Prev => "pl_previous".into(),
            Cmd::Next => "pl_next".into(),
            Cmd::Full => "fullscreen".into(),
            Cmd::Seek(s) => format!("seek&val={}", s.max(0)),
            Cmd::Volume(p) => format!("volume&val={}", p.min(200) as u32 * 256 / 100),
            Cmd::Audio(n) => format!("audio_track&val={n}"),
            Cmd::Subs(n) => format!("subtitle_track&val={n}"),
            Cmd::Delay(ms) => format!("subdelay&val={}", ms as f64 / 1000.0),
        }
    }
}

/// Asks VLC for its state, after an optional command.
pub fn ask(l: &Link, cmd: Option<Cmd>) -> io::Result<Value> {
    request(l, &cmd.map(|c| c.query()).unwrap_or_default())
}

fn encoded(s: &str, keep: &[u8]) -> String {
    s.bytes().map(|b| if b.is_ascii_alphanumeric() || keep.contains(&b) { (b as char).to_string() } else { format!("%{b:02X}") }).collect()
}

/// Plays a file, full screen, from a place in seconds.
pub fn open(l: &Link, file: &Path, from: i64) -> io::Result<()> {
    let path = file.to_string_lossy().replace('\\', "/");
    let uri = format!("file:///{}", encoded(&path, b"-_.~/:"));
    let start = if from > 0 { format!("&option=start-time%3D{from}") } else { String::new() };
    let v = request(l, &format!("in_play&input={}{start}", encoded(&uri, b"-_.~")))?;
    if v["fullscreen"] != Value::Bool(true) && v["fullscreen"].as_i64() != Some(1) {
        // The picture needs a moment to be there before it can fill the screen.
        std::thread::sleep(Duration::from_millis(700));
        let v = request(l, "")?;
        if v["fullscreen"] != Value::Bool(true) && v["fullscreen"].as_i64() != Some(1) {
            request(l, "fullscreen")?;
        }
    }
    Ok(())
}

fn request(l: &Link, command: &str) -> io::Result<Value> {
    let addr = SocketAddr::from((Ipv4Addr::LOCALHOST, l.port));
    let mut s = TcpStream::connect_timeout(&addr, Duration::from_millis(300))?;
    s.set_read_timeout(Some(Duration::from_millis(1200)))?;
    s.set_write_timeout(Some(Duration::from_millis(500)))?;
    let q = if command.is_empty() { String::new() } else { format!("?command={command}") };
    let auth = b64(format!(":{}", l.password).as_bytes());
    write!(s, "GET /requests/status.json{q} HTTP/1.0\r\nHost: 127.0.0.1\r\nAuthorization: Basic {auth}\r\n\r\n")?;
    let mut b = vec![];
    // Ends at the length VLC names, or when it closes the connection.
    let mut part = [0u8; 4096];
    loop {
        if let Some(h) = b.windows(4).position(|w| w == b"\r\n\r\n") {
            let head = String::from_utf8_lossy(&b[..h]).to_lowercase();
            if !head.lines().next().unwrap_or("").contains(" 200") {
                return Err(io::Error::other("VLC refused"));
            }
            let len = head.lines().find_map(|l| l.strip_prefix("content-length:")?.trim().parse::<usize>().ok());
            if len.is_some_and(|n| b.len() >= h + 4 + n) {
                return serde_json::from_slice(&b[h + 4..]).map_err(io::Error::other);
            }
        }
        if b.len() > 256 * 1024 {
            return Err(io::Error::other("answer too long"));
        }
        let n = s.read(&mut part)?;
        if n == 0 {
            let h = b.windows(4).position(|w| w == b"\r\n\r\n").ok_or(io::Error::other("no answer"))?;
            return serde_json::from_slice(&b[h + 4..]).map_err(io::Error::other);
        }
        b.extend_from_slice(&part[..n]);
    }
}

/// The main window of a VLC without the web interface, and what its title says is open.
pub fn window(pids: &[u32]) -> Option<(HWND, String)> {
    struct Find<'a>(&'a [u32], Option<(HWND, String)>);
    extern "system" fn each(h: HWND, l: LPARAM) -> BOOL {
        let f = unsafe { &mut *(l.0 as *mut Find) };
        let (mut pid, mut b) = (0, [0u16; 400]);
        let n = unsafe {
            GetWindowThreadProcessId(h, Some(&mut pid));
            if f.0.contains(&pid) { GetWindowTextW(h, &mut b) } else { 0 }
        };
        let t = String::from_utf16_lossy(&b[..n as usize]);
        if t.contains("VLC") {
            let name = t.rsplit_once(" - ").map(|x| x.0.to_string()).unwrap_or_default();
            if f.1.as_ref().is_none_or(|o| o.1.is_empty()) {
                f.1 = Some((h, name));
            }
        }
        true.into()
    }
    let mut f = Find(pids, None);
    unsafe {
        let _ = EnumWindows(Some(each), LPARAM(&mut f as *mut _ as isize));
    }
    f.1
}

/// Presses a media key on that window only.
pub fn press(h: HWND, cmd: Cmd) {
    // APPCOMMAND_MEDIA_PLAY_PAUSE, _NEXTTRACK and _PREVIOUSTRACK
    let key: isize = match cmd {
        Cmd::Toggle => 14,
        Cmd::Next => 11,
        Cmd::Prev => 12,
        _ => return,
    };
    unsafe {
        let _ = PostMessageW(Some(h), WM_APPCOMMAND, WPARAM(h.0 as usize), LPARAM(key << 16));
    }
}

/// Audio tracks and subtitles as (number, name).
pub fn tracks(v: &Value) -> (Vec<(i64, String)>, Vec<(i64, String)>) {
    let (mut audio, mut subs) = (vec![], vec![]);
    let Some(cat) = v["information"]["category"].as_object() else { return (audio, subs) };
    for (k, s) in cat {
        // "Stream 2"; the word changes with VLC's language, the number does not.
        let Some(n) = k.rsplit(' ').next().and_then(|n| n.parse::<i64>().ok()) else { continue };
        let Some(s) = s.as_object() else { continue };
        let get = |k: &str| s.get(k).and_then(Value::as_str).filter(|x| !x.is_empty());
        let name = match (get("Language"), get("Description")) {
            (Some(l), Some(d)) if l != d => format!("{l}, {d}"),
            (Some(l), _) => l.into(),
            (_, Some(d)) => d.into(),
            _ => String::new(),
        };
        let list = match get("Type") {
            Some("Audio") => &mut audio,
            Some("Subtitle") => &mut subs,
            _ => continue,
        };
        list.push((n, name));
    }
    for l in [&mut audio, &mut subs] {
        l.sort();
        for (i, t) in l.iter_mut().enumerate() {
            t.1 = if t.1.is_empty() { format!("Track {}", i + 1) } else { t.1.chars().take(40).collect() };
        }
    }
    (audio, subs)
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;
    const RC: &str = "[core]\r\n#extraintf=\r\n#http-host=\r\nvolume-step=5\r\n#http-port=8080\r\n#http-password=\r\n";
    #[test]
    fn connecting_touches_only_our_lines() {
        let on = connected_text(RC, "abc");
        assert!(link(&on).unwrap() == Link { port: PORT, password: "abc".into() });
        assert!(on.contains("volume-step=5\r\n") && on.contains("\nhttp-host=127.0.0.1\r\n"));
        assert_eq!(on.lines().count(), RC.lines().count());
    }
    #[test]
    fn undoing_brings_the_old_text_back() {
        assert_eq!(undone_text(&connected_text(RC, "abc")), RC);
        assert!(undone_text(&connected_text("extraintf=rc\n", "p")).starts_with("extraintf=rc\n#http-host="));
    }
    #[test]
    fn other_interfaces_are_kept() {
        let on = connected_text("extraintf=rc\n", "p");
        assert!(on.contains("extraintf=rc:http\n"));
        assert_eq!(connected_text(&on, "p"), on);
    }
    #[test]
    fn no_link_without_password() {
        assert!(link("extraintf=http\nhttp-port=8080\n").is_none());
        assert!(link(RC).is_none());
    }
    #[test]
    fn the_delay_is_told_in_seconds() {
        assert_eq!((Cmd::Delay(-1250).query(), Cmd::Delay(0).query()), ("subdelay&val=-1.25".into(), "subdelay&val=0".into()));
    }
    #[test]
    fn tracks_from_status() {
        let v = json!({"information": {"category": {
            "meta": {"filename": "a.mkv"},
            "Stream 0": {"Type": "Video"},
            "Stream 2": {"Type": "Audio", "Language": "English", "Description": "Commentary"},
            "Stream 1": {"Type": "Audio", "Language": "Kannada"},
            "Stream 3": {"Type": "Subtitle"}}}});
        let (a, s) = tracks(&v);
        assert_eq!(a, [(1, "Kannada".to_string()), (2, "English, Commentary".to_string())]);
        assert_eq!(s, [(3, "Track 1".to_string())]);
    }
}
