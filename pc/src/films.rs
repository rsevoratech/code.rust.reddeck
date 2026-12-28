//! The film folder: what is in it, where each film was left, a picture of each, and playing one.
//! The phone only ever names a film by the number it got in the list, never by a path.
use crate::hub::Ev;
use crate::net::{App, Client};
use crate::still::{self, Still};
use crate::util::{b64, sha256, wide};
use crate::vlc;
use serde_json::json;
use std::collections::{HashMap, HashSet};
use std::io::{Read, Seek, SeekFrom};
use std::os::windows::process::CommandExt;
use std::path::{Path, PathBuf};
use std::process::{Command, Stdio};
use std::sync::atomic::{AtomicBool, AtomicU32, Ordering::SeqCst};
use std::sync::mpsc::{Receiver, RecvTimeoutError};
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant, UNIX_EPOCH};
use windows::Media::FaceAnalysis::FaceDetector;
use windows::Win32::Foundation::PROPERTYKEY;
use windows::Win32::System::Com::{COINIT_MULTITHREADED, CoInitializeEx};
use windows::Win32::System::SystemInformation::{GlobalMemoryStatusEx, MEMORYSTATUSEX};
use windows::Win32::System::Threading::{CREATE_NO_WINDOW, IDLE_PRIORITY_CLASS};
use windows::Win32::UI::Shell::{IShellItem2, SHCreateItemFromParsingName};
use windows::core::{GUID, PCWSTR};

/// Who asks: a phone, or the home page of TV mode.
#[derive(Clone)]
pub enum Who {
    Phone(Arc<Client>),
    Tv,
}

impl Who {
    fn send(&self, app: &App, line: &str) {
        match self {
            Who::Phone(c) => c.send(line),
            Who::Tv => app.tv.tell(crate::tv::Msg::Line(line.into())),
        }
    }
    fn is(&self, other: &Who) -> bool {
        match (self, other) {
            (Who::Phone(a), Who::Phone(b)) => Arc::ptr_eq(a, b),
            (Who::Tv, Who::Tv) => true,
            _ => false,
        }
    }
    fn here(&self, app: &App) -> bool {
        match self {
            Who::Phone(c) => app.clients.lock().unwrap().iter().any(|o| Arc::ptr_eq(o, c)),
            Who::Tv => app.tv.on(),
        }
    }
}

pub enum Msg {
    List(Who),
    Picture(Who, String),
    Open(Who, String, i64),
}

#[derive(Clone, Debug, PartialEq)]
pub struct Film {
    pub id: String,
    pub path: PathBuf,
    pub title: String,
    pub year: Option<u16>,
    pub tag: &'static str,
    modified: u64,
}

const KINDS: [&str; 11] = ["mkv", "mp4", "avi", "mov", "m4v", "webm", "ts", "wmv", "flv", "mpg", "mpeg"];
const SMALLEST: u64 = 30 * 1024 * 1024; // leaves out trailers and samples
const MOST: usize = 1000;

/// The hidden VLC that is making a picture right now; it is not the user's player.
pub static WORKER: AtomicU32 = AtomicU32::new(0);
/// The phone wants to see a film, so making pictures stops at once.
pub static HURRY: AtomicBool = AtomicBool::new(false);

/// Where in a film a picture is looked for, in hundredths. Not near the end, which would give it away.
const SPOTS: [i64; 6] = [20, 34, 12, 46, 27, 56];

pub fn default_folder() -> Option<PathBuf> {
    let own = std::env::var_os("USERPROFILE").map(|p| PathBuf::from(p).join("Videos"));
    [Some(PathBuf::from("D:\\Movies")), own].into_iter().flatten().find(|p| p.is_dir())
}

pub fn scan(root: &Path) -> Vec<Film> {
    let mut out = vec![];
    let mut todo = vec![(root.to_path_buf(), 0)];
    while let Some((dir, depth)) = todo.pop() {
        for e in std::fs::read_dir(&dir).into_iter().flatten().flatten() {
            let (Ok(kind), path) = (e.file_type(), e.path()) else { continue };
            if kind.is_dir() && depth < 4 {
                todo.push((path, depth + 1)); // links to other places are not followed
                continue;
            }
            let ext = path.extension().map(|x| x.to_string_lossy().to_lowercase()).unwrap_or_default();
            let Ok(m) = e.metadata() else { continue };
            if !kind.is_file() || !KINDS.contains(&ext.as_str()) || m.len() < SMALLEST || out.len() >= MOST || sample(&path, m.len()) {
                continue;
            }
            let (title, year, tag) = name(&path.file_stem().unwrap_or_default().to_string_lossy());
            // The number at the end changes when the pictures are made in another way, so that all are made anew.
            let hash = sha256(format!("{}|3", path.to_string_lossy().to_lowercase()).as_bytes());
            let modified = m.modified().ok().and_then(|t| t.duration_since(UNIX_EPOCH).ok()).map_or(0, |d| d.as_secs());
            let id = b64(&hash[..9]).replace('+', "-").replace('/', "_"); // also a file name
            out.push(Film { id, path, title, year, tag, modified });
        }
    }
    out.sort_by_key(|f| std::cmp::Reverse(f.modified));
    out
}

/// The short piece that comes along with some films.
fn sample(p: &Path, size: u64) -> bool {
    let low = |s: Option<&std::ffi::OsStr>| s.unwrap_or_default().to_string_lossy().to_lowercase();
    let name = low(p.file_stem());
    let end = name.strip_suffix("sample").is_some_and(|s| s.is_empty() || s.ends_with(['-', '.', '_', ' ']));
    size < 1 << 30 && (end || name.starts_with("sample-") || low(p.parent().and_then(|d| d.file_name())) == "sample")
}

/// The upright poster that lies beside a film, when the folder is that film's own.
fn poster(film: &Path) -> Option<Vec<u8>> {
    let dir = film.parent()?;
    let films = std::fs::read_dir(dir).ok()?.flatten().filter(|e| {
        let p = e.path();
        let ext = p.extension().map(|x| x.to_string_lossy().to_lowercase()).unwrap_or_default();
        KINDS.contains(&ext.as_str()) && e.metadata().is_ok_and(|m| m.len() >= SMALLEST && !sample(&p, m.len()))
    });
    if films.count() != 1 {
        return None;
    }
    ["poster.jpg", "folder.jpg", "cover.jpg", "poster.png", "folder.png", "cover.png"]
        .iter()
        .map(|n| dir.join(n))
        .find(|p| std::fs::metadata(p).is_ok_and(|m| (20_000..12_000_000).contains(&m.len())))
        .and_then(|p| std::fs::read(p).ok())
}

/// Whether all of a file is there. A download has its full size from the start, and what is still missing is empty;
/// a film never has a long empty stretch. A last small gap can be missed, which does no harm.
fn whole(p: &Path) -> bool {
    const SPOTS: u64 = 32;
    let Ok(mut f) = std::fs::File::open(p) else { return false };
    let size = f.metadata().map_or(0, |m| m.len());
    let mut b = vec![0; 64 * 1024];
    for i in 0..SPOTS {
        // Not in their order, so that a gap is found soon.
        let at = (i * 13 % SPOTS * 2 + 1) * (size / (SPOTS * 2));
        if f.seek(SeekFrom::Start(at)).is_err() {
            return false;
        }
        match f.read(&mut b) {
            Ok(n) if b[..n].iter().any(|x| *x != 0) => {}
            _ => return false,
        }
    }
    true
}

/// Changes when something was written to the file.
fn stamp(p: &Path) -> (u64, u128) {
    let Ok(m) = std::fs::metadata(p) else { return (0, 0) };
    (m.len(), m.modified().ok().and_then(|t| t.duration_since(UNIX_EPOCH).ok()).map_or(0, |d| d.as_nanos()))
}

/// "www.site - The.Film.2024.1080p.WEB" becomes ("The Film", 2024, "1080p").
pub fn name(stem: &str) -> (String, Option<u16>, &'static str) {
    let low = stem.to_lowercase();
    let tag = if low.contains("2160p") || low.contains("4k") || low.contains("uhd") {
        "4K"
    } else if low.contains("1080p") {
        "1080p"
    } else if low.contains("720p") {
        "720p"
    } else {
        ""
    };
    let mut s = stem.to_string();
    if low.starts_with("www.") {
        if let Some(i) = s.find("- ").or_else(|| s.find(' ')) {
            s = s[i + 1..].trim_start_matches([' ', '-']).to_string();
        }
    }
    if s.matches(['.', '_']).count() > s.matches(' ').count() {
        s = s.replace(['.', '_'], " ");
    }
    const JUNK: [&str; 26] = [
        "2160p", "1080p", "720p", "480p", "4k", "uhd", "hd", "hq", "hdr", "hdrip", "web", "web-dl", "webdl", "webrip", "bluray",
        "blu-ray", "brrip", "bdrip", "dvdrip", "x264", "x265", "hevc", "h264", "h265", "esub", "aac",
    ];
    let (mut year, mut end, mut at) = (None, s.len(), 0);
    for word in s.split_inclusive(' ') {
        let w = word.trim().trim_matches(['(', ')', '[', ']', '{', '}', ',', '-']);
        let y = w.parse::<u16>().ok().filter(|y| w.len() == 4 && (1900..2100).contains(y));
        // A film can be called "1917", so the first word is never the end.
        if at > 0 && (y.is_some() || JUNK.contains(&w.to_lowercase().as_str()) || word.starts_with(['[', '{'])) {
            year = y;
            end = at;
            break;
        }
        at += word.len();
    }
    let t = s[..end].trim_matches([' ', '-', '(', '[', '.', '_']);
    let mut t: String = if t.is_empty() { stem.into() } else { t.chars().take(120).collect() };
    if t == t.to_lowercase() {
        // Some files are named in small letters only.
        let mut first = true;
        t = t.chars().map(|c| if std::mem::replace(&mut first, c == ' ') { c.to_uppercase().next().unwrap_or(c) } else { c }).collect();
    }
    (t, year, tag)
}

/// Where VLC says each file was left, in milliseconds, with the lower-case file name, the last one first.
fn left_at() -> Vec<(String, i64)> {
    let test = crate::test_arg("--vlcrc").map(|f| PathBuf::from(f).with_file_name("vlc-qt-interface.ini"));
    let file = test.or_else(|| Some(PathBuf::from(std::env::var_os("APPDATA")?).join("vlc\\vlc-qt-interface.ini")));
    let text = file.and_then(|f| std::fs::read(f).ok());
    recent(&String::from_utf8_lossy(&text.unwrap_or_default()))
}

fn recent(ini: &str) -> Vec<(String, i64)> {
    let part = ini.split("[RecentsMRL]").nth(1).unwrap_or("").split("\n[").next().unwrap_or("");
    let row = |k: &str| -> Vec<String> {
        let l = part.lines().find_map(|l| l.strip_prefix(k)).unwrap_or("");
        // Entries with a comma inside are written in quotes.
        let (mut out, mut one, mut quoted) = (vec![], String::new(), false);
        for c in l.chars() {
            match c {
                '"' => quoted = !quoted,
                ',' if !quoted => out.push(std::mem::take(&mut one).trim().to_string()),
                _ => one.push(c),
            }
        }
        out.push(one.trim().to_string());
        out
    };
    let mut out: Vec<(String, i64)> = vec![];
    for (f, t) in row("list=").iter().zip(row("times=")) {
        let file = percent_decoded(f.rsplit('/').next().unwrap_or("")).to_lowercase();
        if let Ok(t) = t.parse::<i64>()
            && t > 0
            && !out.iter().any(|o| o.0 == file)
        {
            out.push((file, t));
        }
    }
    out
}

fn percent_decoded(s: &str) -> String {
    let (b, mut out, mut i) = (s.as_bytes(), vec![], 0);
    while i < b.len() {
        let hex = (b[i] == b'%').then(|| s.get(i + 1..i + 3)).flatten().and_then(|h| u8::from_str_radix(h, 16).ok());
        out.push(hex.unwrap_or(b[i]));
        i += if hex.is_some() { 3 } else { 1 };
    }
    String::from_utf8_lossy(&out).into()
}

/// The length Windows reads from the file, in milliseconds.
fn length(p: &Path) -> i64 {
    const DURATION: PROPERTYKEY = PROPERTYKEY { fmtid: GUID::from_u128(0x64440490_4C8B_11D1_8B70_080036B11A03), pid: 3 };
    unsafe {
        let item: windows::core::Result<IShellItem2> =
            SHCreateItemFromParsingName(PCWSTR(wide(&p.to_string_lossy()).as_ptr()), None);
        item.and_then(|i| i.GetUInt64(&DURATION)).map_or(0, |d| (d / 10_000) as i64)
    }
}

/// What takes a while to find out about a film.
struct Known {
    stamp: (u64, u128),
    /// In milliseconds, 0 when unknown.
    length: i64,
    /// It is still being downloaded.
    part: bool,
}

struct Shelf {
    app: Arc<App>,
    dir: PathBuf,
    known: HashMap<String, Known>,
    /// Films that are new or have changed, still to be looked at, and who waits for that.
    todo: Vec<String>,
    asking: Vec<Who>,
    /// No picture could be made of these; not tried again until they change.
    without: HashSet<String>,
    /// The film a picture is being chosen for, how many spots were seen, and the best so far.
    trying: Option<(String, usize, Option<Still>)>,
    faces: Option<FaceDetector>,
}

pub fn run(app: Arc<App>, dir: PathBuf, rx: Receiver<Msg>) {
    unsafe {
        let _ = CoInitializeEx(None, COINIT_MULTITHREADED);
    }
    let mut s = Shelf { app, dir: dir.join("pictures"), known: HashMap::new(), todo: vec![], asking: vec![], without: HashSet::new(), trying: None, faces: None };
    let mut later: Vec<(Who, String)> = vec![];
    loop {
        // Pictures take seconds each, so everything else goes first.
        let m = if later.is_empty() && s.todo.is_empty() {
            (s.trying, s.faces) = (None, None);
            let Ok(m) = rx.recv() else { return };
            Some(m)
        } else {
            let now = !s.todo.is_empty() || later.iter().any(|l| s.may_work(&l.1));
            match rx.recv_timeout(if now { Duration::ZERO } else { Duration::from_secs(3) }) {
                Err(RecvTimeoutError::Disconnected) => return,
                m => m.ok(),
            }
        };
        match m {
            Some(Msg::List(c)) => s.list(&c),
            Some(Msg::Open(c, id, at)) => {
                HURRY.store(false, SeqCst);
                if let Err(why) = s.open(&id, at) {
                    c.send(&s.app, &json!({"t": "note", "s": why}).to_string());
                }
            }
            Some(Msg::Picture(c, id)) if s.file(&id).is_some_and(|f| f.exists()) => s.send_picture(&c, &id),
            Some(Msg::Picture(c, id)) => {
                if !later.iter().any(|l| l.1 == id && l.0.is(&c)) && later.len() < 100 {
                    later.push((c, id));
                }
            }
            None if !s.todo.is_empty() => s.look(),
            None => {
                later.retain(|l| l.0.here(&s.app));
                // One that needs less goes first when there is no room for the next.
                let begun = later.iter().position(|l| s.trying.as_ref().is_some_and(|t| t.0 == l.1)).filter(|i| s.may_work(&later[*i].1));
                let Some(i) = begun.or_else(|| later.iter().position(|l| s.may_work(&l.1))) else { continue };
                // One look at a time, so that whatever the phone asks meanwhile never waits long.
                if s.make_picture(&later[i].1) {
                    let (c, id) = later.remove(i);
                    s.send_picture(&c, &id);
                }
            }
        }
    }
}

/// The memory it takes to make a picture: up to 300 MB for a 4K film, below 100 for a smaller one.
fn room(f: Option<&Film>) -> u64 {
    (if f.is_some_and(|f| f.tag == "4K") { 330 } else { 160 }) * 1024 * 1024
}

impl Shelf {
    /// Pictures have to wait while a film plays or memory is short.
    fn may_work(&self, id: &str) -> bool {
        let mut m = MEMORYSTATUSEX { dwLength: size_of::<MEMORYSTATUSEX>() as u32, ..Default::default() };
        let room = unsafe { GlobalMemoryStatusEx(&mut m) }.is_err() || m.ullAvailPhys > room(self.film(id).as_ref());
        room && !self.app.playing.load(SeqCst)
    }

    fn film(&self, id: &str) -> Option<Film> {
        self.app.shelf.lock().unwrap().iter().find(|f| f.id == id).cloned()
    }

    /// Only for films in the list, so an id can never lead to another file.
    fn file(&self, id: &str) -> Option<PathBuf> {
        self.film(id).map(|f| self.dir.join(f.id + ".jpg"))
    }

    fn root(&self) -> Option<PathBuf> {
        self.app.store.lock().unwrap().films.clone().map(PathBuf::from).or_else(default_folder)
    }

    fn list(&mut self, c: &Who) {
        let root = self.root();
        let films = root.as_deref().map(scan).unwrap_or_default();
        *self.app.shelf.lock().unwrap() = films.clone();
        self.tidy(&films);
        self.send_list(c, &films);
        // Looking into a film can take half a second, so the list does not wait for it.
        self.todo = films.iter().rev().filter(|f| self.known.get(&f.id).is_none_or(|k| k.stamp != stamp(&f.path))).map(|f| f.id.clone()).collect();
        if !self.todo.is_empty() && !self.asking.iter().any(|a| a.is(c)) {
            self.asking.push(c.clone());
        }
    }

    /// Looks into the next film; after the last one the list goes out again.
    fn look(&mut self) {
        if let Some(f) = self.todo.pop().and_then(|id| self.film(&id)) {
            let k = Known { stamp: stamp(&f.path), length: length(&f.path), part: !whole(&f.path) };
            self.without.remove(&f.id);
            self.known.insert(f.id, k);
        }
        if self.todo.is_empty() {
            let films = self.app.shelf.lock().unwrap().clone();
            for c in std::mem::take(&mut self.asking).iter().filter(|a| a.here(&self.app)) {
                self.send_list(c, &films);
            }
        }
    }

    /// Deletes the pictures of films that are gone.
    fn tidy(&self, films: &[Film]) {
        for e in std::fs::read_dir(&self.dir).into_iter().flatten().flatten().filter(|_| !films.is_empty()) {
            let p = e.path();
            let known = p.file_stem().is_some_and(|s| films.iter().any(|f| s == f.id.as_str()));
            if !known && p.extension().is_some_and(|x| x == "jpg") {
                let _ = std::fs::remove_file(p);
            }
        }
    }

    fn send_list(&self, c: &Who, films: &[Film]) {
        let left = left_at();
        let list: Vec<_> = films
            .iter()
            .map(|f| {
                let file = f.path.file_name().unwrap_or_default().to_string_lossy().to_lowercase();
                let (dur, part) = self.known.get(&f.id).map_or((0, false), |k| (k.length, k.part));
                // The end credits count as seen.
                let place = left.iter().position(|l| l.0 == file && (dur == 0 || l.1 < dur * 95 / 100));
                let at = place.map_or(0, |i| left[i].1);
                json!({"id": f.id, "title": f.title, "year": f.year, "tag": f.tag, "dur": dur, "at": at, "last": place, "part": part})
            })
            .collect();
        let root = self.root();
        let folder = root.as_deref().and_then(|r| r.file_name()).map(|n| n.to_string_lossy().into_owned());
        c.send(&self.app, &json!({"t": "films", "list": list, "folder": folder}).to_string());
    }

    fn send_picture(&self, c: &Who, id: &str) {
        if let Who::Tv = c {
            // Its page reads the file itself.
            let ok = self.file(id).is_some_and(|f| f.exists());
            return c.send(&self.app, &json!({"t": "pic", "id": id, "ok": ok}).to_string());
        }
        let data = self.file(id).and_then(|f| std::fs::read(f).ok()).filter(|d| d.len() < 1024 * 1024);
        c.send(&self.app, &json!({"t": "pic", "id": id, "data": data.map(|d| b64(&d))}).to_string());
    }

    /// Takes the next look at a film whose picture is still to be chosen. True when that is settled.
    fn make_picture(&mut self, id: &str) -> bool {
        let (Some(f), Some(to)) = (self.film(id), self.file(id)) else { return true };
        if to.exists() || self.without.contains(id) || self.known.get(id).is_some_and(|k| k.part) {
            return true;
        }
        if self.faces.is_none() {
            self.faces = still::detector();
        }
        let (mut turn, mut best) = match self.trying.take() {
            Some(t) if t.0 == id => (t.1, t.2),
            _ => (0, None),
        };
        // One that came with the film was made to be looked at.
        if turn == 0
            && let Some(s) = poster(&f.path).and_then(|d| still::judge(&d, self.faces.as_ref()))
        {
            (turn, best) = (SPOTS.len(), Some(s));
        }
        if turn < SPOTS.len() {
            let from = self.known.get(id).filter(|k| k.length > 0).map_or(1500 + turn as i64 * 900, |k| k.length * SPOTS[turn] / 100_000);
            match self.frame(&f.path, from) {
                None => {
                    self.trying = Some((id.into(), turn, best)); // disturbed; the same spot again later
                    return false;
                }
                Some(data) => {
                    let s = still::judge(&data, self.faces.as_ref());
                    if s.as_ref().is_some_and(|s| best.as_ref().is_none_or(|b| s.score > b.score)) {
                        best = s;
                    }
                    turn += 1;
                }
            }
        }
        if turn < SPOTS.len() && best.as_ref().is_none_or(|b| b.score < still::GOOD) {
            self.trying = Some((id.into(), turn, best));
            return false;
        }
        let new = self.dir.join("new.jpg");
        let done = best.and_then(|b| b.jpeg()).is_some_and(|j| {
            std::fs::create_dir_all(&self.dir).is_ok() && std::fs::write(&new, j).is_ok() && std::fs::rename(&new, &to).is_ok()
        });
        if !done {
            self.without.insert(id.into());
        }
        true
    }

    /// Lets a hidden VLC at the lowest priority save the frame at that second; empty when it could not. None when it
    /// was stopped because the user wants to see a film.
    fn frame(&self, film: &Path, from: i64) -> Option<Vec<u8>> {
        let tmp = self.dir.join("new");
        let _ = std::fs::remove_dir_all(&tmp);
        let (Some(vlc), Ok(_)) = (vlc::program(), std::fs::create_dir_all(&tmp)) else { return Some(vec![]) };
        let child = Command::new(vlc)
            .args(["-I", "dummy", "--dummy-quiet", "--ignore-config", "--no-one-instance", "--no-audio", "--aout", "adummy", "--no-spu", "--no-osd"])
            .args(["--avcodec-hw=none", "--avcodec-threads=1", "--avcodec-skiploopfilter=4", "--vout=dummy", "--video-filter=scene"])
            .args(["--scene-format=jpg", "--scene-width=1280", "--scene-ratio=1000", "--scene-prefix=p", "--run-time=1", "--play-and-exit"])
            .arg(format!("--scene-path={}", tmp.display()))
            .arg(format!("--start-time={from}"))
            .arg(film)
            .arg("vlc://quit")
            .creation_flags(CREATE_NO_WINDOW.0 | IDLE_PRIORITY_CLASS.0)
            .stdin(Stdio::null())
            .stdout(Stdio::null())
            .stderr(Stdio::null())
            .spawn();
        let mut disturbed = false;
        if let Ok(mut child) = child {
            WORKER.store(child.id(), SeqCst);
            let end = Instant::now() + Duration::from_secs(40);
            while matches!(child.try_wait(), Ok(None)) && Instant::now() < end && !disturbed {
                std::thread::sleep(Duration::from_millis(80));
                disturbed = self.app.playing.load(SeqCst) || HURRY.load(SeqCst);
            }
            let _ = child.kill();
            let _ = child.wait();
            WORKER.store(0, SeqCst);
        }
        let made = std::fs::read_dir(&tmp).into_iter().flatten().flatten().map(|e| e.path()).next();
        let data = made.and_then(|m| std::fs::read(m).ok()).unwrap_or_default();
        let _ = std::fs::remove_dir_all(&tmp);
        (!disturbed).then_some(data)
    }

    fn open(&self, id: &str, at: i64) -> Result<(), &'static str> {
        let f = self.film(id).filter(|f| f.path.exists()).ok_or("That film is not there any more")?;
        let from = (at / 1000).max(0);
        let there = vlc::current_link().is_some_and(|l| vlc::open(&l, &f.path, from).is_ok());
        if !there {
            let vlc = vlc::program().ok_or("VLC is not installed on the PC")?;
            // Starts VLC, or hands the film to the one that is open.
            let mut c = Command::new(vlc);
            c.args(["--started-from-file", "--fullscreen"]).arg(&f.path);
            if from > 0 {
                c.arg(format!(":start-time={from}"));
            }
            c.stdin(Stdio::null()).stdout(Stdio::null()).stderr(Stdio::null()).spawn().map_err(|_| "VLC could not be started")?;
        }
        for wait in [300, 1200, 2500] {
            std::thread::sleep(Duration::from_millis(wait));
            let _ = self.app.hub.send(Ev::Look);
            if wait == 1200 {
                // The film may have opened behind other windows.
                let pids: Vec<u32> = crate::audio::programs().into_iter().filter(|p| p.1 == "vlc.exe").map(|p| p.0).collect();
                if let Some((h, _)) = vlc::window(&pids) {
                    crate::desk::front(h);
                }
            }
        }
        Ok(())
    }
}

pub type List = Mutex<Vec<Film>>;

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn names_are_cleaned() {
        let n = |s: &str| {
            let (t, y, q) = name(s);
            format!("{t}|{}|{q}", y.unwrap_or(0))
        };
        assert_eq!(n("www.Site.company - ENE Repeat (2026) 4K HQ TRUE WEB-DL - HEVC - (DD+5.1)"), "ENE Repeat|2026|4K");
        assert_eq!(n("Rocky.II.1979.2160p.4K.BluRay.x265.10bit.AAC5.1-[YTS.MX]"), "Rocky II|1979|4K");
        assert_eq!(n("www.Site.tel - Salaar Cease Fire - Part 1 (2023) [Telugu - 1080p HQ]"), "Salaar Cease Fire - Part 1|2023|1080p");
        assert_eq!(n("Hi Nanna (2023) Telugu"), "Hi Nanna|2023|");
        assert_eq!(n("Vanakkam Chennai HD"), "Vanakkam Chennai|0|");
        assert_eq!(n("1917.2019.1080p"), "1917|2019|1080p");
        assert_eq!(n("2012"), "2012|0|");
        assert_eq!(n("rush.hour.2.2001.4khdr-kc"), "Rush Hour 2|2001|4K");
        assert_eq!(n("ಚಿತ್ರ (2020)"), "ಚಿತ್ರ|2020|");
    }
    #[test]
    fn places_where_films_were_left() {
        let ini = "[General]\nx=1\n\n[RecentsMRL]\nlist=file:///D:/M/A%20B.mkv, \"file:///D:/M/C, D.mkv\", file:///D:/E.mkv\ntimes=125000, 9000, -1\n[Other]\nlist=no\n";
        let r = recent(ini);
        assert_eq!(r, [("a b.mkv".to_string(), 125000), ("c, d.mkv".to_string(), 9000)]);
        assert!(recent("").is_empty());
    }
    #[test]
    fn a_download_is_told_from_a_film() {
        let p = std::env::temp_dir().join(format!("red-deck-whole-{}.mkv", std::process::id()));
        let mut b = vec![7u8; 40 << 20];
        std::fs::write(&p, &b).unwrap();
        let all = whole(&p);
        b[..200_000].fill(0); // some leave room at the start
        std::fs::write(&p, &b).unwrap();
        let room = whole(&p);
        let before = stamp(&p);
        b[20 << 20..24 << 20].fill(0);
        std::fs::write(&p, &b).unwrap();
        let gap = whole(&p);
        let after = stamp(&p);
        std::fs::remove_file(&p).unwrap();
        assert!(all && room && !gap && !whole(&p) && before != after);
    }
    #[test]
    fn a_poster_belongs_to_one_film() {
        let d = std::env::temp_dir().join(format!("red-deck-poster-{}", std::process::id()));
        std::fs::create_dir_all(&d).unwrap();
        let film = |n: &str| std::fs::File::create(d.join(n)).unwrap().set_len(SMALLEST).unwrap();
        film("One.mkv");
        std::fs::write(d.join("www.site.jpg"), vec![1; 30_000]).unwrap();
        let other = poster(&d.join("One.mkv"));
        std::fs::write(d.join("folder.jpg"), vec![2; 30_000]).unwrap();
        let own = poster(&d.join("One.mkv"));
        film("Two.mkv");
        let shared = poster(&d.join("One.mkv"));
        std::fs::remove_dir_all(&d).unwrap();
        assert!(other.is_none() && own.is_some_and(|p| p[0] == 2) && shared.is_none());
    }
    #[test]
    fn samples_are_left_out() {
        let s = |p: &str| sample(Path::new(p), 400 << 20);
        assert!(s("D:/M/Rush/Sample.mkv") && s("D:/M/Sample/rush-kc.mkv") && s("D:/M/rush-sample.mkv"));
        assert!(!s("D:/M/Sampled (2004).mkv") && !s("D:/M/Free Resample.mkv") && !sample(Path::new("D:/M/Sample.mkv"), 3 << 30));
    }
    #[test]
    fn scan_finds_only_real_films() {
        let d = std::env::temp_dir().join(format!("red-deck-films-{}", std::process::id()));
        std::fs::create_dir_all(d.join("Sub")).unwrap();
        for (n, size) in [("Big.2020.720p.mkv", SMALLEST), ("small.mkv", 10), ("note.txt", SMALLEST), ("Sub/Two (1999).mp4", SMALLEST)] {
            std::fs::File::create(d.join(n)).unwrap().set_len(size).unwrap();
        }
        let mut t: Vec<_> = scan(&d).into_iter().map(|f| (f.title, f.year)).collect();
        t.sort();
        std::fs::remove_dir_all(&d).unwrap();
        assert_eq!(t, [("Big".to_string(), Some(2020)), ("Two".to_string(), Some(1999))]);
    }
}
