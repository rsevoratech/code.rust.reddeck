//! Joins the players into one list, sends it to the phone when it changes and carries out taps.
//! With no phone connected this thread sleeps and Windows is not asked for anything.
use crate::films::Film;
use crate::media::Media;
use crate::net::{App, Client};
use crate::util::b64;
use crate::{audio, vlc};
use serde_json::{Value, json};
use std::collections::HashMap;
use std::sync::Arc;
use std::sync::atomic::Ordering::SeqCst;
use std::sync::mpsc::{Receiver, RecvTimeoutError, Sender};
use std::time::{Duration, Instant};
use windows::Win32::System::Com::{COINIT_MULTITHREADED, CoInitializeEx};

pub enum Ev {
    Joined(Arc<Client>),
    Left,
    Sessions,
    Changed,
    /// Something was started here; look now instead of at the next turn.
    Look,
    Do(Act),
    /// The PC was locked: whatever plays is paused.
    Hush,
}

/// The complete list of things a phone may do in this version.
#[derive(Clone, Copy, PartialEq, Debug)]
pub enum What {
    Toggle,
    Prev,
    Next,
    Seek(i64),
    Skip(i64),
    Volume(u8),
    Audio(i64),
    Subs(i64),
    /// How much later the subtitles come, in milliseconds.
    Delay(i64),
    Full,
}

pub struct Act {
    pub player: String,
    pub what: What,
}

impl Act {
    pub fn parse(v: &Value) -> Option<Act> {
        let n = v["v"].as_i64();
        let what = match v["a"].as_str()? {
            "toggle" => What::Toggle,
            "prev" => What::Prev,
            "next" => What::Next,
            "seek" => What::Seek(n.filter(|n| (0..=172_800_000).contains(n))?),
            "skip" => What::Skip(n.filter(|n| (-600_000..=600_000).contains(n))?),
            "vol" => What::Volume(n.filter(|n| (0..=200).contains(n))? as u8), // above 100 only VLC goes
            "audio" => What::Audio(n.filter(|n| (-1..1000).contains(n))?),
            "subs" => What::Subs(n.filter(|n| (-1..1000).contains(n))?),
            "delay" => What::Delay(n.filter(|n| (-60_000..=60_000).contains(n))?),
            "full" => What::Full,
            _ => return None,
        };
        Some(Act { player: v["p"].as_str()?.into(), what })
    }
}

#[derive(Clone, Default, Debug)]
pub struct Player {
    pub id: String,
    pub name: String,
    pub title: String,
    pub by: String,
    pub playing: bool,
    pub pos: i64,
    pub dur: i64,
    pub prev: bool,
    pub next: bool,
    pub seek: bool,
    pub vol: Option<u8>,
    /// Can go to 200 %.
    pub loud: bool,
    pub audio: Vec<(i64, String)>,
    pub subs: Vec<(i64, String)>,
    pub audio_on: Option<i64>,
    pub subs_on: Option<i64>,
    /// How much later the subtitles come, in milliseconds.
    pub delay: i64,
    pub full: Option<bool>,
    /// A VLC that was open before Red Deck: only its simple keys work until it is started again.
    pub basic: bool,
    /// The film in the library, when it is one.
    pub film: String,
}

impl Player {
    fn json(&self, with_pos: bool) -> Value {
        let list = |l: &[(i64, String)]| l.iter().map(|t| json!([t.0, t.1])).collect::<Vec<_>>();
        let mut v = json!({"id": self.id, "name": self.name, "title": self.title, "by": self.by, "on": self.playing,
            "dur": self.dur, "prev": self.prev, "next": self.next, "seek": self.seek, "vol": self.vol, "most": if self.loud { 200 } else { 100 },
            "audio": list(&self.audio), "subs": list(&self.subs), "audioOn": self.audio_on, "subsOn": self.subs_on, "delay": self.delay,
            "full": self.full, "basic": self.basic, "film": self.film});
        if with_pos {
            v["pos"] = self.pos.into();
        }
        v
    }
}

/// True when the phone, which counts on by itself, would now show something wrong.
fn differs(old: &[Player], new: &[Player], passed: Duration) -> bool {
    old.len() != new.len()
        || old.iter().zip(new).any(|(a, b)| {
            let expected = a.pos + if a.playing { passed.as_millis() as i64 } else { 0 };
            a.json(false) != b.json(false) || (expected - b.pos).abs() > 1500
        })
}

#[derive(Default)]
struct Vlc {
    link: Option<vlc::Link>,
    state: Option<Value>,
    pids: Vec<u32>,
    sound: Option<audio::Sound>,
    audio_on: Option<i64>,
    subs_on: Option<i64>,
    file: String,
}

pub const VLC: &str = "vlc";

impl Vlc {
    fn refresh(&mut self, cmd: Option<vlc::Cmd>) {
        if self.pids.is_empty() {
            *self = Vlc::default();
            return;
        }
        if self.link.is_none() || self.state.is_none() {
            self.link = vlc::current_link();
        }
        self.state = self.link.as_ref().and_then(|l| vlc::ask(l, cmd).ok());
        if self.state.is_none() && let Some(c) = cmd {
            match c {
                vlc::Cmd::Volume(v) => {
                    audio::set_volume("vlc.exe", v);
                    self.sound.iter_mut().for_each(|s| s.volume = v);
                }
                _ => {
                    if let Some((h, _)) = vlc::window(&self.pids) {
                        vlc::press(h, c);
                    }
                }
            }
        }
        let file = self.meta("filename");
        if file != self.file {
            (self.file, self.audio_on, self.subs_on) = (file, None, None);
        }
        match cmd {
            Some(vlc::Cmd::Audio(n)) => self.audio_on = Some(n),
            Some(vlc::Cmd::Subs(n)) => self.subs_on = Some(n),
            _ => {}
        }
    }
    fn meta(&self, k: &str) -> String {
        let v = self.state.as_ref().map(|s| &s["information"]["category"]["meta"][k]);
        v.and_then(Value::as_str).unwrap_or("").chars().take(200).collect()
    }
    fn player(&self, films: &[Film]) -> Option<Player> {
        if self.pids.is_empty() {
            return None;
        }
        let base = Player { id: VLC.into(), name: "VLC".into(), ..Default::default() };
        let film = |file: &str| films.iter().find(|f| f.path.file_name().is_some_and(|n| n.to_string_lossy() == file));
        let Some(s) = &self.state else {
            let open = vlc::window(&self.pids).map(|w| w.1).unwrap_or_default();
            let f = film(&open);
            return Some(Player {
                title: f.map(|f| f.title.clone()).unwrap_or(open),
                by: f.map(about).unwrap_or_default(),
                film: f.map(|f| f.id.clone()).unwrap_or_default(),
                playing: self.sound.as_ref().is_some_and(|s| s.active),
                vol: self.sound.as_ref().map(|s| s.volume),
                prev: true,
                next: true,
                basic: true,
                ..base
            });
        };
        let secs = |k: &str| s[k].as_f64().unwrap_or(0.0).max(0.0);
        let dur = (secs("length") * 1000.0) as i64;
        let exact = (s["position"].as_f64().unwrap_or(0.0) * dur as f64) as i64;
        let (audio, subs) = vlc::tracks(s);
        let f = film(&self.file);
        let title = f.map(|f| f.title.clone()).unwrap_or_else(|| self.meta("title"));
        let stopped = s["state"] == "stopped";
        Some(Player {
            title: if stopped { String::new() } else if title.is_empty() { self.file.clone() } else { title },
            by: f.map(about).unwrap_or_else(|| self.meta("artist")),
            film: f.map(|f| f.id.clone()).unwrap_or_default(),
            playing: s["state"] == "playing",
            pos: if dur > 0 { exact.clamp(0, dur) } else { (secs("time") * 1000.0) as i64 },
            dur,
            prev: true,
            next: true,
            seek: dur > 0,
            vol: Some((secs("volume") * 100.0 / 256.0).round().min(200.0) as u8),
            loud: true,
            audio,
            subs,
            audio_on: self.audio_on,
            subs_on: self.subs_on,
            delay: (s["subtitledelay"].as_f64().unwrap_or(0.0) * 1000.0).round() as i64,
            full: Some(s["fullscreen"].as_bool().unwrap_or_else(|| s["fullscreen"].as_i64() == Some(1))),
            ..base
        })
    }
}

fn about(f: &Film) -> String {
    let year = f.year.map(|y| y.to_string()).unwrap_or_default();
    [year.as_str(), f.tag].into_iter().filter(|s| !s.is_empty()).collect::<Vec<_>>().join(" \u{b7} ")
}

struct Hub {
    app: Arc<App>,
    tell: Sender<Ev>,
    media: Option<Media>,
    vlc: Vlc,
    players: Vec<Player>,
    at: Instant,
    /// What Windows said last, and when; asked again only after it reports a change.
    others: Vec<(String, Player)>,
    others_at: Instant,
    /// What runs and makes sound, looked up every few seconds.
    programs: Vec<(u32, String)>,
    sounds: Vec<audio::Sound>,
    icons: HashMap<String, Value>,
    looked_at: Option<Instant>,
    art: HashMap<String, (String, Value)>,
}

pub fn run(app: Arc<App>, rx: Receiver<Ev>) {
    unsafe {
        let _ = CoInitializeEx(None, COINIT_MULTITHREADED);
    }
    let tell = app.hub.clone();
    let mut h = Hub { app, tell, media: None, vlc: Vlc::default(), players: vec![], at: Instant::now(), others: vec![], others_at: Instant::now(), programs: vec![], sounds: vec![], icons: HashMap::new(), looked_at: None, art: HashMap::new() };
    loop {
        if h.app.clients.lock().unwrap().is_empty() && !h.app.tv.on() {
            (h.media, h.vlc, h.players, h.looked_at) = (None, Vlc::default(), vec![], None);
            h.art.clear();
            match rx.recv() {
                Ok(e) => h.step(vec![e], &rx),
                Err(_) => return,
            }
        } else {
            // VLC does not report changes by itself, so it is asked while a phone looks on.
            let tick = if h.vlc.state.is_some() { 1000 } else { 2500 };
            match rx.recv_timeout(Duration::from_millis(tick)) {
                Ok(e) => h.step(vec![e], &rx),
                Err(RecvTimeoutError::Timeout) => h.step(vec![], &rx),
                Err(_) => return,
            }
        }
    }
}

impl Hub {
    fn step(&mut self, mut evs: Vec<Ev>, rx: &Receiver<Ev>) {
        // Windows reports one change as several events; taps are not kept waiting.
        if matches!(evs.first(), Some(Ev::Changed | Ev::Sessions)) {
            std::thread::sleep(Duration::from_millis(40));
        }
        evs.extend(rx.try_iter().take(200));
        let (mut joined, mut full, mut sessions, mut hush) = (vec![], self.media.is_none(), false, false);
        let mut acts: Vec<Act> = vec![];
        for e in evs {
            match e {
                Ev::Joined(c) => joined.push(c),
                Ev::Left => {}
                Ev::Sessions => sessions = true,
                Ev::Changed | Ev::Look => full = true,
                Ev::Hush => hush = true,
                Ev::Do(a) => {
                    // While a slider moves only its last place matters.
                    if let (Some(l), What::Volume(_) | What::Seek(_)) = (acts.last_mut(), a.what)
                        && l.player == a.player
                        && std::mem::discriminant(&l.what) == std::mem::discriminant(&a.what)
                    {
                        *l = a;
                    } else {
                        acts.push(a);
                    }
                }
            }
        }
        if self.app.clients.lock().unwrap().is_empty() && !self.app.tv.on() {
            return;
        }
        if self.media.is_none() {
            self.media = Media::open(&self.tell);
        } else if sessions {
            self.media.as_mut().unwrap().reload();
        }
        for a in &acts {
            self.act(a);
        }
        if hush {
            self.hush();
            full = true;
        }
        // After a tap the answer has to be right at once, not a few seconds later.
        let fresh = full || sessions || !joined.is_empty() || acts.iter().any(|a| a.player != VLC);
        self.refresh(&joined, fresh);
    }

    /// Pauses what plays at this moment and leaves the rest as it is.
    fn hush(&mut self) {
        self.refresh(&[], true);
        // A test pauses only what it started, never what the user listens to.
        let test = crate::test_arg("--hand").is_some();
        let mine = !test || crate::test_arg("--only").is_some();
        for (_, p) in self.others.iter().filter(|o| o.1.playing && mine) {
            if let Some(s) = self.media.iter().flat_map(|m| &m.list).find(|s| s.id == p.id) {
                s.pause();
            }
        }
        if self.players.iter().any(|p| p.id == VLC && p.playing) {
            if self.vlc.state.is_some() {
                self.vlc.refresh(Some(vlc::Cmd::Pause));
            } else if !test {
                self.vlc.refresh(Some(vlc::Cmd::Toggle));
            }
        }
    }

    fn act(&mut self, a: &Act) {
        let Some(p) = self.players.iter().find(|p| p.id == a.player) else { return };
        // Counted from where it is now, not from where it was when last asked.
        let here = p.pos + if p.playing { self.at.elapsed().as_millis() as i64 } else { 0 };
        let to = |by: i64| (here + by).clamp(0, (p.dur - 500).max(0));
        if a.player == VLC {
            use vlc::Cmd;
            let cmd = match a.what {
                What::Toggle => Cmd::Toggle,
                What::Prev => Cmd::Prev,
                What::Next => Cmd::Next,
                What::Full => Cmd::Full,
                What::Volume(v) => Cmd::Volume(v),
                What::Audio(n) => Cmd::Audio(n),
                What::Subs(n) => Cmd::Subs(n),
                What::Delay(ms) => Cmd::Delay(ms),
                What::Seek(ms) => Cmd::Seek(ms / 1000),
                What::Skip(by) => Cmd::Seek(to(by) / 1000),
            };
            self.vlc.refresh(Some(cmd));
            return;
        }
        let Some(s) = self.media.as_ref().and_then(|m| m.list.iter().find(|s| s.id == a.player)) else { return };
        match a.what {
            What::Toggle => s.toggle(),
            What::Prev => s.prev(),
            What::Next => s.next(),
            What::Seek(ms) if p.seek => s.seek(ms.min(p.dur)),
            What::Skip(by) if p.seek => s.seek(to(by)),
            What::Volume(v) => audio::set_volume(&s.program, v),
            _ => {}
        }
    }

    fn refresh(&mut self, joined: &[Arc<Client>], full: bool) {
        if full || self.looked_at.is_none_or(|t| t.elapsed() > Duration::from_secs(4)) {
            self.programs = audio::programs();
            self.sounds = audio::sounds(&self.programs);
            self.vlc.pids = self.programs.iter().filter(|p| p.1 == "vlc.exe").map(|p| p.0).collect();
            self.vlc.sound = self.sounds.iter().find(|s| s.program == "vlc.exe").cloned();
            self.looked_at = Some(Instant::now());
        }
        self.vlc.refresh(None);
        if full {
            self.others_at = Instant::now();
            // Newer VLC versions also tell Windows; one VLC is enough.
            let only = crate::test_arg("--only"); // a test leaves the players of the user alone
            let list = self.media.iter().flat_map(|m| &m.list).filter(|s| s.program != "vlc.exe" && only.as_ref().is_none_or(|o| *o == s.program));
            self.others = list.filter_map(|s| Some((s.program.clone(), s.player()?))).collect();
        }
        let passed = self.others_at.elapsed().as_millis() as i64;
        let mut new: Vec<Player> = vec![];
        for (program, p) in &self.others {
            let mut p = p.clone();
            if p.playing && p.dur > 0 {
                p.pos = (p.pos + passed).min(p.dur);
            }
            p.vol = self.sounds.iter().find(|s| s.program == *program).map(|s| s.volume);
            new.push(p);
        }
        new.extend(self.vlc.player(&self.app.shelf.lock().unwrap()));
        self.app.playing.store(new.iter().any(|p| p.id == VLC && p.playing), SeqCst);
        if self.app.tv.on() {
            // A film that came to its end counts as closed; its title is gone then.
            let film = new.iter().find(|p| p.id == VLC && !p.film.is_empty() && !p.title.is_empty());
            self.app.tv.tell(crate::tv::Msg::Vlc(film.map(|p| (p.film.clone(), p.playing))));
        }
        let all = self.app.clients.lock().unwrap().clone();
        let old: Vec<_> = all.iter().filter(|c| !joined.iter().any(|j| Arc::ptr_eq(c, j))).cloned().collect();
        let text = json!({"t": "state", "players": new.iter().map(|p| p.json(true)).collect::<Vec<_>>()}).to_string();
        let changed = differs(&self.players, &new, self.at.elapsed());
        for c in if changed { &old[..] } else { &[] }.iter().chain(joined) {
            c.send(&text);
        }
        if changed || !joined.is_empty() {
            self.at = Instant::now();
            self.players = new;
        }
        self.send_icons(&old, joined);
        self.send_art(&old, joined);
    }

    fn send_icons(&mut self, old: &[Arc<Client>], joined: &[Arc<Client>]) {
        for p in &self.players {
            let new = !self.icons.contains_key(&p.id);
            if new {
                let program = self.others.iter().find(|o| o.1.id == p.id).map_or("vlc.exe", |o| o.0.as_str());
                let data = audio::icon(&self.programs, program).map(|b| b64(&b));
                self.icons.insert(p.id.clone(), json!({"t": "icon", "id": p.id, "size": audio::ICON, "data": data}));
            }
            let text = self.icons[&p.id].to_string();
            for c in if new { old } else { &[] }.iter().chain(joined) {
                c.send(&text);
            }
        }
    }

    fn send_art(&mut self, old: &[Arc<Client>], joined: &[Arc<Client>]) {
        for c in joined {
            for (_, v) in self.art.values() {
                c.send(&v.to_string());
            }
        }
        let Some(m) = &self.media else { return };
        self.art.retain(|id, _| m.list.iter().any(|s| s.id == *id));
        for s in &m.list {
            let Some(p) = self.players.iter().find(|p| p.id == s.id) else { continue };
            let key = format!("{}\n{}", p.title, p.by);
            if self.art.get(&s.id).is_some_and(|a| a.0 == key) {
                continue;
            }
            let data = s.art().map(|b| b64(&b));
            let v = json!({"t": "art", "id": s.id, "data": data});
            for c in old.iter().chain(joined) {
                c.send(&v.to_string());
            }
            self.art.insert(s.id.clone(), (key, v));
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn only_known_actions_in_range() {
        let p = |a: &str, v: Value| Act::parse(&json!({"p": "x", "a": a, "v": v})).map(|a| a.what);
        assert_eq!(p("vol", 40.into()), Some(What::Volume(40)));
        assert_eq!(p("vol", 201.into()), None);
        assert_eq!(p("vol", (-1).into()), None);
        assert_eq!(p("vol", "40".into()), None);
        assert_eq!(p("subs", (-1).into()), Some(What::Subs(-1)));
        assert_eq!(p("skip", 10_000_000.into()), None);
        assert_eq!(p("run", "calc".into()), None);
        assert!(Act::parse(&json!({"a": "toggle"})).is_none());
    }
    #[test]
    fn steady_playing_is_not_sent_again() {
        let a = Player { playing: true, pos: 5000, dur: 90_000, ..Default::default() };
        let b = Player { pos: 8000, ..a.clone() };
        let s = Duration::from_secs;
        assert!(!differs(&[a.clone()], &[b.clone()], s(3)));
        assert!(differs(&[a.clone()], &[b.clone()], s(0)));
        assert!(differs(&[a.clone()], &[], s(3)));
        assert!(differs(&[a.clone()], &[Player { vol: Some(3), ..b }], s(3)));
    }
}
