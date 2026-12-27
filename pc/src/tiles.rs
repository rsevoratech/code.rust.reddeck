//! The shortcuts on the phone: web pages and apps the user wrote into a text file on this PC. The phone names a tile
//! only by an id; an address never comes from it.
use std::path::{Path, PathBuf};
use std::time::SystemTime;
use windows::Win32::Foundation::PROPERTYKEY;
use windows::Win32::UI::Shell::{BHID_EnumItems, IEnumShellItems, IShellItem2, SIGDN_NORMALDISPLAY};
use windows::core::{GUID, Interface};

use crate::desk::{TARGET, id_of, item, text};

const START: &str = "# The tiles on your phone, one per line:   Name | address | words in the tab's title\r
#\r
# The address has to start with https://. The words, with commas between them, tell Red Deck that the page is already\r
# open; without them it looks for the name. An app on this PC with exactly the same name is opened instead of the page.\r
# A picture for a tile goes into the folder \"shortcuts\" beside this file, named like the tile, such as YouTube.ico.\r
\r
YouTube | https://www.youtube.com/\r
WhatsApp | https://web.whatsapp.com/\r
";

/// An installed app: how Windows starts it, and what its windows belong to.
#[derive(Clone, Debug, PartialEq)]
pub struct Installed {
    name: String,
    pub start: String,
    pub source: String,
}

#[derive(Clone, Debug, PartialEq)]
pub struct Tile {
    pub id: String,
    pub name: String,
    pub url: Option<String>,
    words: Vec<String>,
    pub app: Option<Installed>,
    /// What its picture is taken from: the user's own file, else the app.
    pub sign: Option<String>,
}

fn changed(p: &Path) -> Option<SystemTime> {
    std::fs::metadata(p).and_then(|m| m.modified()).ok()
}

/// Only encrypted web pages, and nothing Windows could read as more than one address.
fn address(s: &str) -> Option<String> {
    let fine = s.strip_prefix("https://").is_some_and(|r| r.starts_with(|c: char| c.is_ascii_alphanumeric()));
    (fine && s.len() <= 500 && s.chars().all(|c| c.is_ascii_graphic() && c != '"')).then(|| s.into())
}

fn parse(all: &str, apps: &[Installed], pictures: &Path) -> Vec<Tile> {
    let mut out: Vec<Tile> = vec![];
    for l in all.trim_start_matches('\u{feff}').lines().map(str::trim).filter(|l| !l.is_empty() && !l.starts_with('#')) {
        let mut parts = l.split('|').map(str::trim);
        let name: String = parts.next().unwrap_or("").chars().take(40).collect();
        let url = parts.next().unwrap_or("");
        let mut words: Vec<String> = parts.next().unwrap_or("").split(',').map(|w| w.trim().into()).filter(|w: &String| !w.is_empty()).collect();
        if words.is_empty() {
            words.push(name.clone());
        }
        let plain = !name.contains(['\\', '/', ':', '*', '?', '"', '<', '>']);
        let own = pictures.join(format!("{name}.ico"));
        let when = changed(&own).filter(|_| plain);
        // With a new picture it is a new tile to the phone, which then asks for the picture again.
        let id = id_of(&format!("tile {name} {url} {when:?}"));
        if !name.is_empty() && !out.iter().any(|t| t.id == id) {
            let app = apps.iter().find(|a| a.name.eq_ignore_ascii_case(&name)).cloned();
            let sign = when.map(|_| own.display().to_string()).or_else(|| Some(app.as_ref()?.source.clone()));
            out.push(Tile { id, name, url: address(url), words, app, sign });
        }
    }
    out.truncate(24);
    out
}

/// Which tile an open tab belongs to. Sites put their name at one end of the title, mostly the last; so a video about
/// another site still belongs to the site that shows it, and a search for a site is not the site.
pub fn owner<'a>(title: &str, tiles: &'a [Tile]) -> Option<&'a Tile> {
    let title = [" | ", " \u{2013} ", " \u{2014} ", " : ", ": "].iter().fold(title.to_string(), |t, s| t.replace(s, " - "));
    let mut parts: Vec<&str> = title.split(" - ").map(str::trim).collect();
    // "(2) WhatsApp": two new messages
    if let Some((n, rest)) = parts[0].strip_prefix('(').and_then(|r| r.split_once(") "))
        && n.chars().all(|c| c.is_ascii_digit() || c == '+')
    {
        parts[0] = rest;
    }
    if matches!(parts.last(), Some(&"Google Search" | &"Search")) {
        return None;
    }
    // "Watch a show on JioHotstar"
    let last = parts.pop().unwrap_or("");
    let ends = |w: &String| last.strip_suffix(w.as_str()).is_some_and(|r| r.is_empty() || r.ends_with(" on ") || r.ends_with(" at "));
    let by = |f: &dyn Fn(&String) -> bool| tiles.iter().find(|t| t.words.iter().any(f));
    by(&ends).or_else(|| parts.iter().find_map(|p| by(&|w| w == p)))
}

const ARGUMENTS: PROPERTYKEY = PROPERTYKEY { fmtid: GUID::from_u128(0x436F2667_14E2_4FEB_B30A_146C53B5B674), pid: 100 };
const APP_ID: PROPERTYKEY = crate::desk::APP_ID;

/// The apps in Windows' own list that have the name of a shortcut. Only their details are read, not everyone's.
fn installed(all: &str) -> Vec<Installed> {
    let wanted: Vec<String> = all.lines().filter_map(|l| l.split('|').next()).map(|n| n.trim().to_lowercase()).collect();
    let mut out = vec![];
    let Some(folder) = item("shell:AppsFolder") else { return out };
    let Ok(list) = (unsafe { folder.BindToHandler::<_, IEnumShellItems>(None, &BHID_EnumItems) }) else { return out };
    loop {
        let mut one = [None];
        if unsafe { list.Next(&mut one, None) }.is_err() {
            return out;
        }
        let Some(i) = one[0].take() else { return out };
        let Some(name) = text(unsafe { i.GetDisplayName(SIGDN_NORMALDISPLAY) }).filter(|n| wanted.contains(&n.to_lowercase())) else { continue };
        let Ok(i) = i.cast::<IShellItem2>() else { continue };
        let get = |k: &PROPERTYKEY| text(unsafe { i.GetString(k) });
        let Some(id) = get(&APP_ID) else { continue };
        let store = format!("shell:AppsFolder\\{id}");
        // An ordinary program is known by its file; one that needs more than that is left to Windows.
        let file = get(&TARGET).filter(|f| f.to_lowercase().ends_with(".exe") && get(&ARGUMENTS).is_none());
        let source = file.unwrap_or(store);
        out.push(Installed { name, start: source.clone(), source });
    }
}

pub struct Tiles {
    dir: PathBuf,
    /// When the file and the folder of pictures were last changed.
    read: [Option<SystemTime>; 2],
    pub list: Vec<Tile>,
}

pub fn file(dir: &Path) -> PathBuf {
    dir.join("shortcuts.txt")
}

/// The file to edit, with an explanation and examples when there was none.
pub fn ready_file(dir: &Path) -> std::io::Result<PathBuf> {
    let f = file(dir);
    if !f.exists() {
        std::fs::write(&f, START)?;
    }
    Ok(f)
}

impl Tiles {
    pub fn new(dir: PathBuf) -> Tiles {
        Tiles { dir, read: [None; 2], list: vec![] }
    }

    /// Reads the file again when it was changed.
    pub fn refresh(&mut self) {
        let (f, pictures) = (file(&self.dir), self.dir.join("shortcuts"));
        let now = [changed(&f), changed(&pictures)];
        if now != self.read {
            self.read = now;
            let all = std::fs::read_to_string(&f).unwrap_or_default();
            self.list = if all.is_empty() { vec![] } else { parse(&all, &installed(&all), &pictures) };
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    const FILE: &str = "\u{feff}# mine\r\nYouTube | https://www.youtube.com/\r\n\r\nHotstar|https://www.hotstar.com/in/home|JioHotstar, Hotstar\r\nPrime Video | https://www.primevideo.com/\r\nAmazon | https://www.amazon.in/ | Amazon.in\r\n";
    fn who(title: &str) -> Option<String> {
        owner(title, &parse(FILE, &[], Path::new("none"))).map(|t| t.name.clone())
    }
    #[test]
    fn the_file_is_read() {
        let t = parse(FILE, &[Installed { name: "youtube".into(), start: "a.exe".into(), source: "a.exe".into() }], Path::new("none"));
        assert_eq!((t[0].sign.as_deref(), t[1].sign.as_deref()), (Some("a.exe"), None));
        assert_eq!(t.iter().map(|t| t.name.as_str()).collect::<Vec<_>>(), ["YouTube", "Hotstar", "Prime Video", "Amazon"]);
        assert!(t[0].app.is_some() && t[1].app.is_none());
        assert_eq!(t[1].words, ["JioHotstar", "Hotstar"]);
        assert_eq!(t[0].url.as_deref(), Some("https://www.youtube.com/"));
        assert_eq!(parse(START, &[], Path::new("none")).len(), 2);
    }
    #[test]
    fn only_web_pages() {
        for no in ["http://a.b/", "file:///c:/a.exe", "C:\\a.exe", "https://", "https:///x", "https://a b", "https://a\" -x", "javascript:1", ""] {
            assert_eq!(address(no), None, "{no}");
        }
        assert!(address("https://a.b/c?d=e&f=%20#g").is_some());
    }
    #[test]
    fn open_pages_are_recognised() {
        assert_eq!(who("(2) YouTube").as_deref(), Some("YouTube"));
        assert_eq!(who("Prime Video: a trailer - YouTube").as_deref(), Some("YouTube"));
        assert_eq!(who("Prime Video: Watch movies, TV shows, sports, and live TV").as_deref(), Some("Prime Video"));
        assert_eq!(who("Watch a show S1 Episode 19 on JioHotstar").as_deref(), Some("Hotstar"));
        assert_eq!(who("Shows, Movies - JioHotstar").as_deref(), Some("Hotstar"));
        assert_eq!(who("A lamp : Amazon.in: Home & Kitchen").as_deref(), Some("Amazon"));
        for no in ["YouTube - Google Search", "youtube", "About Amazon", "How to use YouTube", "NotYouTube", "", "() - "] {
            assert_eq!(who(no), None, "{no}");
        }
    }
}
