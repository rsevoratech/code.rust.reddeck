//! What is open on this PC: apps with their windows, the apps pinned to the taskbar, and the tabs of
//! Edge and Chrome. The phone names each only by an id from the last list, never by a path or address.
//! Nothing is looked up unless the phone shows this screen.
use crate::audio;
use crate::net::{App, Client};
use crate::shots::Ask;
use crate::tiles::{self, Tile, Tiles};
use crate::util::{b64, sha256, wide};
use serde_json::{Value, json};
use std::collections::{HashMap, VecDeque};
use std::path::PathBuf;
use std::sync::Arc;
use std::sync::mpsc::{Receiver, RecvTimeoutError, Sender};
use std::time::{Duration, Instant, SystemTime};
use windows::Win32::Foundation::{CloseHandle, ERROR_SUCCESS, HWND, LPARAM, PROPERTYKEY, WPARAM};
use windows::Win32::Graphics::Dwm::{DWMWA_CLOAKED, DwmGetWindowAttribute};
use windows::Win32::Storage::Packaging::Appx::GetApplicationUserModelId;
use windows::Win32::System::Com::{CLSCTX_INPROC_SERVER, COINIT_MULTITHREADED, CoCreateInstance, CoInitializeEx, CoTaskMemFree};
use windows::Win32::System::Ole::SafeArrayDestroy;
use windows::Win32::System::Threading::{
    GetCurrentProcessId, OpenProcess, PROCESS_NAME_WIN32, PROCESS_QUERY_LIMITED_INFORMATION, QueryFullProcessImageNameW,
};
use windows::Win32::System::Variant::VARIANT;
use windows::Win32::UI::Accessibility::*;
use windows::Win32::UI::Input::KeyboardAndMouse::{INPUT, INPUT_MOUSE, SendInput};
use windows::Win32::UI::Shell::PropertiesSystem::{IPropertyStore, SHGetPropertyStoreForWindow};
use windows::Win32::UI::Shell::{IShellItem2, SHCreateItemFromParsingName, SIGDN_NORMALDISPLAY, ShellExecuteW};
use windows::Win32::UI::WindowsAndMessaging::*;
use windows::core::{BOOL, GUID, PCWSTR, PWSTR, w};

pub enum Msg {
    /// Send the list, unless the phone already has this one.
    Look(Arc<Client>, String),
    Icon(Arc<Client>, String),
    /// A small picture of a window.
    Shot(Arc<Client>, String),
    Do(Arc<Client>, Do),
}

/// The complete list of things a phone may do here.
#[derive(Debug, PartialEq)]
pub enum Do {
    /// Bring an app to the front, or start it when it is pinned and closed.
    App(String),
    Window(String),
    /// The same as a click on the cross: the app can still ask to save.
    Shut(String),
    Tab(String),
    ShutTab(String),
    /// Load a tab's page again. The tab in view stays in view.
    Reload(String),
    /// Go to one of the user's shortcuts, or open it.
    Tile(String),
}

impl Do {
    pub fn parse(v: &Value) -> Option<Do> {
        let id = v["id"].as_str().filter(|s| !s.is_empty() && s.len() <= 80)?.to_string();
        Some(match v["a"].as_str()? {
            "app" => Do::App(id),
            "win" => Do::Window(id),
            "shut" => Do::Shut(id),
            "tab" => Do::Tab(id),
            "shuttab" => Do::ShutTab(id),
            "reload" => Do::Reload(id),
            "tile" => Do::Tile(id),
            _ => return None,
        })
    }
}

#[derive(Clone)]
struct Win {
    h: isize,
    title: String,
    /// A private browser window: neither its title nor its tabs leave this PC.
    private: bool,
    /// Whether the phone may have a picture of it: never one of a private window, nor of one that could be.
    shown: bool,
}

impl Win {
    fn hwnd(&self) -> HWND {
        HWND(self.h as _)
    }
    fn id(&self) -> String {
        format!("{:x}", self.h)
    }
}

#[derive(Clone)]
struct Open {
    id: String,
    name: String,
    /// What Windows calls it: the program file, or "shell:AppsFolder\..." for a Store app.
    source: String,
    pin: Option<PathBuf>,
    wins: Vec<Win>,
}

struct Tab {
    id: String,
    on: bool,
    /// The shortcut whose page this is.
    tile: Option<String>,
    win: isize,
    part: IUIAutomationElement,
}

pub fn id_of(source: &str) -> String {
    b64(&sha256(source.to_lowercase().as_bytes())[..9]).replace('+', "-").replace('/', "_")
}

pub fn text(p: windows::core::Result<PWSTR>) -> Option<String> {
    let p = p.ok()?;
    let s = unsafe { p.to_string() }.ok();
    unsafe { CoTaskMemFree(Some(p.0 as _)) };
    s.filter(|s| !s.is_empty())
}

pub fn item(name: &str) -> Option<IShellItem2> {
    unsafe { SHCreateItemFromParsingName(PCWSTR(wide(name).as_ptr()), None).ok() }
}

const DESCRIPTION: PROPERTYKEY = PROPERTYKEY { fmtid: GUID::from_u128(0x0CEF7D53_FA64_11D1_A203_0000F81FEDEE), pid: 3 };
pub const TARGET: PROPERTYKEY = PROPERTYKEY { fmtid: GUID::from_u128(0xB9B4B3FC_2B51_4A42_B5D8_324146AFCF25), pid: 2 };
pub const APP_ID: PROPERTYKEY = PROPERTYKEY { fmtid: GUID::from_u128(0x9F4C2855_9F79_4B39_A8D0_E1D42DE1D5F3), pid: 5 };

fn windir() -> String {
    std::env::var("SystemRoot").unwrap_or("C:\\Windows".into())
}

/// The apps the user pinned to the taskbar.
fn pinned(dir: &PathBuf) -> Vec<Open> {
    let mut out = vec![];
    for e in std::fs::read_dir(dir).into_iter().flatten().flatten() {
        let p = e.path();
        if !p.extension().is_some_and(|x| x.eq_ignore_ascii_case("lnk")) {
            continue;
        }
        let name = p.file_stem().unwrap_or_default().to_string_lossy().into_owned();
        let Some(i) = item(&p.to_string_lossy()) else { continue };
        let get = |k: &PROPERTYKEY| text(unsafe { i.GetString(k) });
        let source = if get(&APP_ID).is_some_and(|a| a == "Microsoft.Windows.Explorer") {
            windir() + "\\explorer.exe"
        } else {
            get(&TARGET).unwrap_or_else(|| p.to_string_lossy().into_owned())
        };
        out.push(Open { id: id_of(&source), name, source, pin: Some(p), wins: vec![] });
    }
    out.sort_by_key(|a| a.name.to_lowercase());
    out
}

fn title(h: HWND) -> String {
    let mut b = [0u16; 400];
    let n = unsafe { GetWindowTextW(h, &mut b) };
    String::from_utf16_lossy(&b[..n as usize])
}

fn class(h: HWND) -> String {
    let mut b = [0u16; 100];
    let n = unsafe { GetClassNameW(h, &mut b) };
    String::from_utf16_lossy(&b[..n as usize])
}

/// The windows one would find in the taskbar, the front one first.
fn windows() -> Vec<HWND> {
    extern "system" fn each(h: HWND, l: LPARAM) -> BOOL {
        let out = unsafe { &mut *(l.0 as *mut Vec<HWND>) };
        unsafe {
            let style = WINDOW_EX_STYLE(GetWindowLongPtrW(h, GWL_EXSTYLE) as u32);
            let owned = GetWindow(h, GW_OWNER).is_ok_and(|o| !o.is_invalid());
            let app = style.contains(WS_EX_APPWINDOW) || !(owned || style.contains(WS_EX_TOOLWINDOW) || style.contains(WS_EX_NOACTIVATE));
            let (mut hidden, mut pid) = (0u32, 0);
            let _ = DwmGetWindowAttribute(h, DWMWA_CLOAKED, &mut hidden as *mut _ as _, 4);
            GetWindowThreadProcessId(h, Some(&mut pid));
            if app && IsWindowVisible(h).as_bool() && hidden == 0 && pid != GetCurrentProcessId() && GetWindowTextLengthW(h) > 0
                && !matches!(class(h).as_str(), "Progman" | "WorkerW" | "Shell_TrayWnd")
            {
                out.push(h);
            }
        }
        true.into()
    }
    let mut out = vec![];
    unsafe {
        let _ = EnumWindows(Some(each), LPARAM(&mut out as *mut _ as isize));
    }
    out
}

fn source(h: HWND) -> Option<String> {
    unsafe {
        if class(h) == "ApplicationFrameWindow" {
            // Store apps live in a window of Windows itself, which carries the app's name.
            let s: IPropertyStore = SHGetPropertyStoreForWindow(h).ok()?;
            let id = s.GetValue(&APP_ID).ok()?.to_string();
            return (!id.is_empty()).then(|| format!("shell:AppsFolder\\{id}"));
        }
        let mut pid = 0;
        GetWindowThreadProcessId(h, Some(&mut pid));
        let p = OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION, false, pid).ok()?;
        let (mut b, mut n) = ([0u16; 1024], 1024u32);
        let r = QueryFullProcessImageNameW(p, PROCESS_NAME_WIN32, PWSTR(b.as_mut_ptr()), &mut n);
        let file = String::from_utf16_lossy(&b[..n as usize]);
        let (mut a, mut l) = ([0u16; 256], 256u32);
        let store = file.contains("\\WindowsApps\\") && GetApplicationUserModelId(p, &mut l, Some(PWSTR(a.as_mut_ptr()))) == ERROR_SUCCESS;
        let _ = CloseHandle(p);
        r.ok()?;
        Some(if store { format!("shell:AppsFolder\\{}", String::from_utf16_lossy(&a[..(l as usize).saturating_sub(1)])) } else { file })
    }
}

fn app_name(source: &str) -> String {
    let i = item(source);
    let said = i.and_then(|i| unsafe {
        if source.starts_with("shell:") { text(i.GetDisplayName(SIGDN_NORMALDISPLAY)) } else { text(i.GetString(&DESCRIPTION)) }
    });
    let file = || source.rsplit(['\\', '!']).next().unwrap_or("").trim_end_matches(".exe").to_string();
    said.unwrap_or_else(file).chars().take(60).collect()
}

fn browser(source: &str) -> bool {
    let s = source.to_lowercase();
    s.ends_with("\\msedge.exe") || s.ends_with("\\chrome.exe")
}

fn is_private(name: &str) -> bool {
    name.contains("InPrivate") || name.contains("(Incognito)")
}

/// Browsers whose private windows cannot be told from the others here, so there are no pictures of them at all.
fn unsure(source: &str) -> bool {
    let s = source.to_lowercase();
    ["firefox", "mozilla", "brave", "opera", "vivaldi", "tor browser", "browser", "iexplore", "arc.exe", "chromium"].iter().any(|b| s.contains(b))
}

/// Brings a window to the front. False when Windows did not let it.
pub fn front(h: HWND) -> bool {
    unsafe {
        if IsIconic(h).as_bool() {
            let _ = ShowWindowAsync(h, SW_RESTORE);
        }
        // Windows lets only the program with the latest input change the front window; a mouse
        // movement of nothing counts as that.
        let nothing = INPUT { r#type: INPUT_MOUSE, ..Default::default() };
        SendInput(&[nothing], size_of::<INPUT>() as i32);
        let _ = SetForegroundWindow(h);
        for _ in 0..12 {
            let f = GetForegroundWindow();
            // An open question of the app counts too.
            if f == h || GetAncestor(f, GA_ROOTOWNER) == h {
                return true;
            }
            std::thread::sleep(Duration::from_millis(50));
        }
        false
    }
}

/// Lets Windows open an app or a page. Only called with what came from this PC: a pinned app or a shortcut.
fn start(what: &str) -> Result<(), &'static str> {
    if let (true, Some(f)) = (what.starts_with("https://"), crate::test_arg("--opened")) {
        let _ = std::fs::write(f, what); // tests do not open pages in the user's browser
        return Ok(());
    }
    let file = wide(what);
    let r = unsafe {
        SendInput(&[INPUT { r#type: INPUT_MOUSE, ..Default::default() }], size_of::<INPUT>() as i32);
        let _ = AllowSetForegroundWindow(ASFW_ANY);
        ShellExecuteW(None, w!("open"), PCWSTR(file.as_ptr()), None, None, SW_SHOWNORMAL)
    };
    if r.0 as isize > 32 { Ok(()) } else { Err("Windows could not start that") }
}

/// Waits until something looks as wanted.
fn wait<T>(ms: u64, mut look: impl FnMut() -> Option<T>) -> Option<T> {
    let end = Instant::now() + Duration::from_millis(ms);
    loop {
        let r = look();
        if r.is_some() || Instant::now() > end {
            return r;
        }
        std::thread::sleep(Duration::from_millis(150));
    }
}

#[derive(Debug, PartialEq, Default)]
struct Named {
    title: String,
    group: String,
    sound: bool,
    asleep: bool,
    pinned: bool,
}

/// Browsers add notes to a tab's name, such as " - Sleeping - Memory usage - 76.0 MB".
fn named(full: &str) -> Named {
    let mut n = Named::default();
    let mut s = full;
    while let Some((rest, last)) = s.rsplit_once(" - ") {
        let mb = last.ends_with(" MB") || last.ends_with(" GB") || last.ends_with(" KB");
        if mb && let Some(r) = rest.strip_suffix(" - Memory usage").or(rest.strip_suffix(" - High memory usage")) {
            s = r;
            continue;
        }
        let group = last.strip_prefix("Part of tab group ").or(last.strip_prefix("Part of group "));
        match last {
            "Sleeping" | "Discarded" | "Inactive tab" => n.asleep = true,
            "Audio playing" | "Playing audio" => n.sound = true,
            "Pinned" => n.pinned = true,
            "Audio muted" | "Muted" | "Unpinned" => {}
            _ if group.is_some() => n.group = group.unwrap_or("").chars().take(40).collect(),
            _ => break,
        }
        s = rest;
    }
    n.title = s.trim().chars().take(160).collect();
    n
}

/// Reads the tab bars of browser windows the way a screen reader does.
struct Reader {
    ui: IUIAutomation2,
    parts: IUIAutomationCacheRequest,
    tabs: IUIAutomationCacheRequest,
    all: IUIAutomationCondition,
    is_tab: IUIAutomationCondition,
    is_button: IUIAutomationCondition,
    is_edit: IUIAutomationCondition,
    /// Where each window has its address, if that could be found.
    places: HashMap<isize, Option<IUIAutomationElement>>,
    /// Where each window has its tab bar, so it is searched only once.
    bars: HashMap<isize, (IUIAutomationElement, bool)>,
}

impl Reader {
    fn new() -> windows::core::Result<Reader> {
        unsafe {
            let ui: IUIAutomation2 = CoCreateInstance(&CUIAutomation8, None, CLSCTX_INPROC_SERVER)?;
            ui.SetAutoSetFocus(false)?;
            // A browser that hangs must not hang this.
            ui.SetConnectionTimeout(1500)?;
            ui.SetTransactionTimeout(1500)?;
            let parts = ui.CreateCacheRequest()?;
            for p in [UIA_ControlTypePropertyId, UIA_ClassNamePropertyId, UIA_NamePropertyId] {
                parts.AddProperty(p)?;
            }
            let tabs = ui.CreateCacheRequest()?;
            for p in [UIA_NamePropertyId, UIA_SelectionItemIsSelectedPropertyId] {
                tabs.AddProperty(p)?;
            }
            let kind = |k: UIA_CONTROLTYPE_ID| ui.CreatePropertyCondition(UIA_ControlTypePropertyId, &VARIANT::from(k.0));
            let (all, is_tab, is_button) = (ui.CreateTrueCondition()?, kind(UIA_TabItemControlTypeId)?, kind(UIA_ButtonControlTypeId)?);
            let is_edit = kind(UIA_EditControlTypeId)?;
            Ok(Reader { parts, tabs, all, is_tab, is_button, is_edit, places: HashMap::new(), bars: HashMap::new(), ui })
        }
    }

    /// Finds the tab bar and whether the window is a private one.
    fn search(&self, h: HWND) -> Option<(IUIAutomationElement, bool)> {
        self.find(h, |k| k == UIA_TabControlTypeId)
    }

    /// Goes through the frame of a browser window. Never into the web page.
    fn find(&self, h: HWND, want: impl Fn(UIA_CONTROLTYPE_ID) -> bool) -> Option<(IUIAutomationElement, bool)> {
        unsafe {
            let mut todo = VecDeque::from([(self.ui.ElementFromHandleBuildCache(h, &self.parts).ok()?, 0)]);
            let (mut private, mut seen) = (false, 0);
            while let Some((e, depth)) = todo.pop_front() {
                seen += 1;
                let kind = e.CachedControlType().unwrap_or_default();
                let class = e.CachedClassName().unwrap_or_default().to_string();
                private |= is_private(&e.CachedName().unwrap_or_default().to_string());
                if want(kind) {
                    return Some((e, private));
                }
                let page = kind == UIA_DocumentControlTypeId || kind == UIA_ToolBarControlTypeId || kind == UIA_EditControlTypeId;
                if page || depth > 9 || seen > 150 || matches!(class.as_str(), "MultiContentsView" | "ContentsWebView" | "Chrome_RenderWidgetHostHWND") {
                    continue;
                }
                let Ok(l) = e.FindAllBuildCache(TreeScope_Children, &self.all, &self.parts) else { continue };
                for i in 0..l.Length().unwrap_or(0) {
                    todo.extend(l.GetElement(i).ok().map(|c| (c, depth + 1)));
                }
            }
            None
        }
    }

    fn list(&mut self, h: HWND) -> Option<(Vec<(String, Named, bool, IUIAutomationElement)>, bool)> {
        for fresh in [false, true] {
            if fresh || !self.bars.contains_key(&(h.0 as isize)) {
                let b = self.search(h)?;
                self.bars.insert(h.0 as isize, b);
            }
            let (bar, private) = &self.bars[&(h.0 as isize)];
            if *private {
                return Some((vec![], true));
            }
            let Ok(l) = (unsafe { bar.FindAllBuildCache(TreeScope_Descendants, &self.is_tab, &self.tabs) }) else { continue };
            let mut out = vec![];
            for i in 0..unsafe { l.Length() }.unwrap_or(0).min(300) {
                let Ok(e) = (unsafe { l.GetElement(i) }) else { continue };
                let name = unsafe { e.CachedName() }.unwrap_or_default().to_string();
                let on = unsafe { e.GetCachedPropertyValue(UIA_SelectionItemIsSelectedPropertyId) }.is_ok_and(|v| bool::try_from(&v).unwrap_or(false));
                let Some(id) = number(&e) else { continue };
                out.push((id, named(&name), on, e));
            }
            if !out.is_empty() {
                return Some((out, false));
            }
        }
        None
    }

    /// What stands in the address bar. Nothing is kept of it but what tiles::page takes for an address.
    fn address(&mut self, h: HWND) -> Option<String> {
        let k = h.0 as isize;
        if !self.places.contains_key(&k) {
            let bar = self.find(h, |k| k == UIA_ToolBarControlTypeId).map(|b| b.0);
            let edit = bar.and_then(|b| unsafe { b.FindFirst(TreeScope_Descendants, &self.is_edit) }.ok());
            self.places.insert(k, edit);
        }
        let e = self.places[&k].as_ref()?;
        match unsafe { e.GetCurrentPropertyValue(UIA_ValueValuePropertyId) } {
            Ok(v) => Some(v.to_string()),
            Err(_) => {
                self.places.remove(&k); // it is looked for again next time
                None
            }
        }
    }

    fn chosen(&self, e: &IUIAutomationElement) -> bool {
        unsafe { e.GetCurrentPropertyValue(UIA_SelectionItemIsSelectedPropertyId) }.is_ok_and(|v| bool::try_from(&v).unwrap_or(false))
    }

    fn select(&self, e: &IUIAutomationElement) -> bool {
        unsafe { e.GetCurrentPatternAs::<IUIAutomationSelectionItemPattern>(UIA_SelectionItemPatternId).and_then(|p| p.Select()) }.is_ok()
    }

    /// Presses the tab's own cross. Narrow tabs show it only while they are the chosen one.
    fn close(&self, e: &IUIAutomationElement) -> bool {
        for again in [false, true] {
            if again {
                self.select(e);
                std::thread::sleep(Duration::from_millis(150));
            }
            let press = unsafe {
                e.FindFirst(TreeScope_Children, &self.is_button)
                    .and_then(|b| b.GetCurrentPatternAs::<IUIAutomationInvokePattern>(UIA_InvokePatternId))
                    .and_then(|p| p.Invoke())
            };
            if press.is_ok() {
                return true;
            }
        }
        false
    }
}

/// The number Windows keeps for a part of a window as long as it exists.
fn number(e: &IUIAutomationElement) -> Option<String> {
    unsafe {
        let a = e.GetRuntimeId().ok()?;
        let s = a.as_ref().filter(|a| a.cDims == 1 && a.cbElements == 4).map(|a| {
            let n = std::slice::from_raw_parts(a.pvData as *const i32, a.rgsabound[0].cElements as usize);
            n.iter().map(|n| format!("{n:x}")).collect::<Vec<_>>().join(".")
        });
        let _ = SafeArrayDestroy(a);
        s.filter(|s| !s.is_empty() && s.len() <= 80)
    }
}

struct Desk {
    pins: Option<PathBuf>,
    /// The pinned apps, and when their folder was last changed.
    pinned: (Option<SystemTime>, Vec<Open>),
    names: HashMap<String, String>,
    apps: Vec<Open>,
    tabs: Vec<Tab>,
    tiles: Tiles,
    /// The address each tab had when it was last in view, and its title then. Never leaves this PC.
    pages: HashMap<String, (String, String)>,
    remote: bool,
    /// Without the addresses.
    quick: bool,
    reader: Option<Reader>,
}

pub fn default_pins() -> Option<PathBuf> {
    Some(PathBuf::from(std::env::var_os("APPDATA")?).join("Microsoft\\Internet Explorer\\Quick Launch\\User Pinned\\TaskBar"))
}

impl Desk {
    fn new(pins: Option<PathBuf>, dir: PathBuf) -> Desk {
        Desk { pins, pinned: (None, vec![]), names: HashMap::new(), apps: vec![], tabs: vec![], tiles: Tiles::new(dir), pages: HashMap::new(), remote: false, quick: false, reader: None }
    }
}

pub fn run(app: Arc<App>, pins: Option<PathBuf>, rx: Receiver<Msg>, shots: Sender<Ask>) {
    unsafe {
        let _ = CoInitializeEx(None, COINIT_MULTITHREADED);
    }
    let mut d = Desk::new(pins, app.dir.clone());
    loop {
        let m = if d.reader.is_some() {
            match rx.recv_timeout(Duration::from_secs(30)) {
                Err(RecvTimeoutError::Timeout) => {
                    // Nobody looks any more; the browsers need not keep anything ready.
                    (d.reader, d.tabs) = (None, vec![]);
                    continue;
                }
                r => r.ok(),
            }
        } else {
            rx.recv().ok()
        };
        d.remote = app.hand.on.load(std::sync::atomic::Ordering::SeqCst);
        match m {
            None => return,
            Some(Msg::Look(c, has)) => {
                // Finding the address bars takes a second the first time, so the first answer does not wait for it.
                let first = d.reader.is_none();
                d.quick = first;
                let tag = d.send(&c, &has);
                d.quick = false;
                if first {
                    d.send(&c, &tag);
                }
            }
            Some(Msg::Icon(c, id)) => {
                let app = d.apps.iter().find(|a| a.id == id).map(|a| a.source.clone());
                // Tiles show their picture larger.
                let size = if app.is_some() { audio::ICON } else { 192 };
                let from = app.or_else(|| d.tiles.list.iter().find(|t| t.id == id)?.sign.clone());
                let data = from.and_then(|f| audio::picture(&f, size)).map(|b| b64(&b));
                c.send(&json!({"t": "icon", "id": id, "size": size, "data": data}).to_string());
            }
            Some(Msg::Shot(c, id)) => {
                if let Some(w) = d.apps.iter().flat_map(|a| &a.wins).find(|w| w.shown && !w.private && w.id() == id) {
                    let _ = shots.send(Ask { to: c, window: w.h, id });
                }
            }
            Some(Msg::Do(c, what)) => {
                if let Err(why) = d.act(&what) {
                    c.send(&json!({"t": "note", "s": why}).to_string());
                }
                std::thread::sleep(Duration::from_millis(200));
                d.send(&c, "");
                let _ = app.hub.send(crate::hub::Ev::Look);
            }
        }
    }
}

const GONE: &str = "That is not open any more";

fn show(h: HWND) -> Result<(), &'static str> {
    if front(h) { Ok(()) } else { Err("Windows kept another window in front") }
}

impl Desk {
    fn look(&mut self) -> Value {
        if let Some(dir) = &self.pins {
            let changed = std::fs::metadata(dir).and_then(|m| m.modified()).ok();
            if changed.is_none() || changed != self.pinned.0 {
                self.pinned = (changed, pinned(dir));
            }
        }
        let mut apps = self.pinned.1.clone();
        let mut more: Vec<Open> = vec![];
        let front = unsafe { GetForegroundWindow() }.0 as isize;
        for h in windows() {
            let Some(source) = source(h) else { continue };
            let id = id_of(&source);
            let t = title(h);
            // A browser window may be shown once its tab bar said that it is no private one.
            let win = Win { h: h.0 as isize, private: browser(&source) && is_private(&t), shown: !browser(&source) && !unsure(&source), title: t };
            if let Some(a) = apps.iter_mut().chain(&mut more).find(|a| a.id == id) {
                a.wins.push(win);
                continue;
            }
            let name = self.names.entry(source.clone()).or_insert_with(|| app_name(&source)).clone();
            more.push(Open { id, name, source, pin: None, wins: vec![win] });
        }
        more.sort_by_key(|a| a.name.to_lowercase());
        apps.extend(more);

        self.tiles.refresh();
        self.tabs.clear();
        let (mut browsers, mut whole) = (vec![], true);
        if self.reader.is_none() {
            self.reader = Reader::new().ok();
        }
        if let Some(r) = &mut self.reader {
            r.bars.retain(|h, _| apps.iter().any(|a| a.wins.iter().any(|w| w.h == *h)));
            r.places.retain(|h, e| e.is_some() && apps.iter().any(|a| a.wins.iter().any(|w| w.h == *h)));
            for a in apps.iter_mut().filter(|a| browser(&a.source)) {
                for w in a.wins.iter_mut().filter(|w| !w.private) {
                    if unsafe { IsHungAppWindow(w.hwnd()) }.as_bool() {
                        whole = false;
                        continue;
                    }
                    let Some((list, private)) = r.list(w.hwnd()) else {
                        whole = false;
                        continue;
                    };
                    w.private = private;
                    w.shown = !private;
                    let mut tabs = vec![];
                    // Only the tab in view shows its address; it is remembered for when another one is.
                    if !self.quick
                        && let Some((id, n, _, part)) = list.iter().find(|t| t.2)
                        && let Some(page) = r.address(w.hwnd()).as_deref().and_then(tiles::page)
                        && r.chosen(part)
                    {
                        self.pages.insert(id.clone(), (page, n.title.clone()));
                    }
                    for (id, n, on, part) in list {
                        let page = self.pages.get(&id).filter(|p| on || p.1 == n.title).map(|p| p.0.as_str());
                        let tile = tiles::owner(page, &n.title, &self.tiles.list).map(|t| t.id.clone());
                        tabs.push(json!({"id": id, "title": n.title, "on": on, "sound": n.sound, "asleep": n.asleep, "group": n.group, "pinned": n.pinned, "tile": tile}));
                        self.tabs.push(Tab { id, on, tile, win: w.h, part });
                    }
                    if !tabs.is_empty() {
                        browsers.push(json!({"win": w.id(), "app": a.id, "name": a.name, "tabs": tabs}));
                    }
                }
            }
        }
        // A browser that could not be read just now has not closed its tabs.
        if whole {
            let open: std::collections::HashSet<&str> = self.tabs.iter().map(|t| t.id.as_str()).collect();
            self.pages.retain(|id, _| open.contains(id.as_str()));
        }
        let list: Vec<_> = apps
            .iter()
            .map(|a| {
                let wins: Vec<_> = a
                    .wins
                    .iter()
                    .map(|w| json!({"id": w.id(), "title": if w.private { "Private window" } else { w.title.as_str() }, "private": w.private, "shot": w.shown}))
                    .collect();
                json!({"id": a.id, "name": a.name, "pin": a.pin.is_some(), "front": a.wins.iter().any(|w| w.h == front), "wins": wins})
            })
            .collect();
        self.apps = apps;
        let tiles: Vec<_> = self
            .tiles
            .list
            .iter()
            .map(|t| json!({"id": t.id, "name": t.name, "open": self.window_of(t).is_some() || self.tab_of(t).is_some()}))
            .collect();
        json!({"t": "desk", "apps": list, "browsers": browsers, "tiles": tiles, "remote": self.remote})
    }

    /// The window of a shortcut's app.
    fn window_of(&self, t: &Tile) -> Option<HWND> {
        let source = &t.app.as_ref()?.source;
        Some(self.apps.iter().find(|a| a.source.eq_ignore_ascii_case(source))?.wins.first()?.hwnd())
    }

    /// The tab that shows a shortcut's page; one that is in view already comes first.
    fn tab_of(&self, t: &Tile) -> Option<&Tab> {
        let mine = || self.tabs.iter().filter(|x| x.tile.as_ref() == Some(&t.id));
        mine().find(|x| x.on).or_else(|| mine().next())
    }

    /// Goes to a shortcut's app or page where it is open, and opens it where it is not.
    fn tile(&mut self, id: &str) -> Result<(), &'static str> {
        self.look();
        let t = self.tiles.list.iter().find(|t| t.id == id).ok_or("That shortcut is not on the PC any more")?.clone();
        if let Some(w) = self.window_of(&t) {
            return show(w);
        }
        if let Some(x) = self.tab_of(&t) {
            return self.choose(x);
        }
        if let Some(a) = &t.app {
            start(&a.start)?;
            let w = wait(6000, || windows().into_iter().find(|h| source(*h).is_some_and(|s| s.eq_ignore_ascii_case(&a.source))));
            return w.map_or(Ok(()), show);
        }
        let before: Vec<String> = self.tabs.iter().map(|x| x.id.clone()).collect();
        start(t.url.as_ref().ok_or("That shortcut needs an address with https://")?)?;
        // The new tab may be in a window behind others.
        let w = wait(5000, || {
            self.look();
            self.tabs.iter().find(|x| !before.contains(&x.id)).map(|x| HWND(x.win as _))
        });
        w.map_or(Ok(()), show)
    }

    fn choose(&self, t: &Tab) -> Result<(), &'static str> {
        if !self.reader.as_ref().is_some_and(|r| r.select(&t.part)) {
            return Err(GONE);
        }
        show(HWND(t.win as _))
    }

    fn reload(&self, t: &Tab) -> Result<(), &'static str> {
        const REFRESH: isize = 3 << 16; // what the refresh key of a keyboard sends; it is for the tab in view
        let h = HWND(t.win as _);
        let r = self.reader.as_ref().ok_or(GONE)?;
        let before = self.tabs.iter().find(|x| x.win == t.win && x.on && x.id != t.id);
        if before.is_some() && !r.select(&t.part) {
            return Err(GONE);
        }
        let sent = unsafe { SendMessageTimeoutW(h, WM_APPCOMMAND, WPARAM(t.win as usize), LPARAM(REFRESH), SMTO_ABORTIFHUNG, 1500, None) };
        if let Some(b) = before {
            r.select(&b.part);
        }
        if sent.0 != 0 { Ok(()) } else { Err("The browser did not refresh that tab") }
    }

    /// Returns what the phone has now.
    fn send(&mut self, c: &Client, has: &str) -> String {
        let mut v = self.look();
        let tag = b64(&sha256(v.to_string().as_bytes())[..9]);
        if tag != has {
            v["tag"] = tag.clone().into();
            c.send(&v.to_string());
        }
        tag
    }

    fn win(&self, id: &str) -> Option<HWND> {
        let w = self.apps.iter().flat_map(|a| &a.wins).find(|w| w.id() == id)?.hwnd();
        unsafe { IsWindow(Some(w)) }.as_bool().then_some(w)
    }

    fn act(&mut self, what: &Do) -> Result<(), &'static str> {
        match what {
            Do::App(id) => {
                let a = self.apps.iter().find(|a| a.id == *id).ok_or(GONE)?;
                if let Some(w) = a.wins.first() {
                    return show(w.hwnd());
                }
                start(&a.pin.as_ref().ok_or(GONE)?.to_string_lossy())?;
                wait(5000, || windows().into_iter().find(|h| source(*h).is_some_and(|s| id_of(&s) == *id)));
                Ok(())
            }
            Do::Window(id) => show(self.win(id).ok_or(GONE)?),
            Do::Shut(id) => {
                let h = self.win(id).ok_or(GONE)?;
                unsafe { PostMessageW(Some(h), WM_CLOSE, WPARAM(0), LPARAM(0)) }.map_err(|_| "Windows did not allow closing that")?;
                for _ in 0..15 {
                    if !unsafe { IsWindow(Some(h)) }.as_bool() {
                        return Ok(());
                    }
                    std::thread::sleep(Duration::from_millis(100));
                }
                front(h);
                Err("It is still open and may be asking something on the PC")
            }
            Do::Tab(id) => {
                self.choose(self.tabs.iter().find(|t| t.id == *id).ok_or(GONE)?)
            }
            Do::Tile(id) => self.tile(id),
            Do::Reload(id) => {
                self.look(); // which tab is in view may have changed since
                self.reload(self.tabs.iter().find(|t| t.id == *id).ok_or(GONE)?)
            }
            Do::ShutTab(id) => {
                let t = self.tabs.iter().find(|t| t.id == *id).ok_or(GONE)?;
                let done = self.reader.as_ref().is_some_and(|r| r.close(&t.part));
                if done { Ok(()) } else { Err("The browser does not let that tab be closed") }
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn notes_are_taken_off_tab_names() {
        let n = named("A - B - Part of tab group Moments - Discarded - Memory usage - 36.8 MB");
        assert_eq!((n.title.as_str(), n.group.as_str(), n.asleep), ("A - B", "Moments", true));
        assert_eq!(named("Song - YouTube - Audio playing"), Named { title: "Song - YouTube".into(), sound: true, ..Default::default() });
        assert_eq!(named("My 5 MB").title, "My 5 MB");
        assert_eq!(named("Disk - 5 MB").title, "Disk - 5 MB");
        assert!(named("Mail - Pinned").pinned);
    }
    #[test]
    fn private_windows_are_known() {
        assert!(is_private("Bank - [InPrivate] - Microsoft Edge") && is_private("Bank - Google Chrome (Incognito)"));
        assert!(!is_private("Bank - Google Chrome"));
        assert!(unsure("C:\\Program Files\\Mozilla Firefox\\firefox.exe") && unsure("D:\\Tor Browser\\Browser\\x.exe") && !unsure("C:\\Windows\\explorer.exe"));
    }
    #[test]
    fn only_known_wishes() {
        let p = |a: &str, id: &str| Do::parse(&json!({"a": a, "id": id}));
        assert_eq!(p("tab", "2a.1"), Some(Do::Tab("2a.1".into())));
        assert_eq!(p("tile", "x"), Some(Do::Tile("x".into())));
        assert_eq!(p("reload", "x"), Some(Do::Reload("x".into())));
        assert_eq!(p("run", "calc.exe"), None);
        assert_eq!(p("app", ""), None);
        assert_eq!(p("app", &"x".repeat(200)), None);
        assert!(Do::parse(&json!({"a": "app", "id": 5})).is_none());
    }
    /// Counts what is open on this PC and how long that takes. Prints no names.
    #[test]
    #[ignore]
    fn measure_this_pc() {
        unsafe {
            let _ = CoInitializeEx(None, COINIT_MULTITHREADED);
        }
        let mut d = Desk::new(default_pins(), PathBuf::from(std::env::var_os("LOCALAPPDATA").unwrap()).join("Red Deck"));
        for _ in 0..5 {
            let t = Instant::now();
            let v = d.look();
            let pins = d.apps.iter().filter(|a| a.pin.is_some()).count();
            let wins: usize = d.apps.iter().map(|a| a.wins.len()).sum();
            println!("{} ms: {} apps, {pins} pinned, {wins} windows, {} tabs, {} bytes", t.elapsed().as_millis(), d.apps.len(), d.tabs.len(), v.to_string().len());
        }
        for a in &d.apps {
            println!("{} | {} | open {} | icon {}", a.name, a.source.rsplit('\\').next().unwrap_or(""), a.wins.len(), audio::picture(&a.source, 128).is_some());
        }
        if let Some(mut r) = d.reader.take() {
            for w in d.apps.iter().filter(|a| browser(&a.source)).flat_map(|a| &a.wins).filter(|w| !w.private) {
                for round in 0..3 {
                    let t = Instant::now();
                    let a = r.address(w.hwnd());
                    println!("address, round {round}: {:?}, bar known {}, says something {}, is an address {}", t.elapsed(), r.places.get(&w.h).is_some_and(|p| p.is_some()), a.is_some(), a.as_deref().and_then(tiles::page).is_some());
                }
            }
        }
        for t in &d.tiles.list {
            let picture = t.sign.as_ref().is_some_and(|s| audio::picture(s, 192).is_some());
            println!("tile {} | app {} | window {} | tab {} | picture {picture}", t.name, t.app.is_some(), d.window_of(t).is_some(), d.tab_of(t).is_some());
        }
        let mut ids: Vec<_> = d.tabs.iter().map(|t| t.id.clone()).collect();
        ids.sort();
        ids.dedup();
        assert_eq!(ids.len(), d.tabs.len());
    }
}
