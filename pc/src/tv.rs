//! TV mode: a full-screen home page on the monitor, moved through with the phone's arrows. Films play in VLC;
//! services open as web pages in a window of their own, with sign-ins apart from the user's browser. Everything here
//! lives on one thread and is gone when TV mode is closed.
use crate::films::{self, Who};
use crate::hub::{Act, Ev, What};
use crate::net::App;
use crate::util::wide;
use crate::vlc;
use serde_json::{Value, json};
use std::cell::RefCell;
use std::path::PathBuf;
use std::sync::atomic::{AtomicBool, AtomicIsize, Ordering::SeqCst};
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};
use webview2_com::Microsoft::Web::WebView2::Win32::*;
use webview2_com::{
    AddScriptToExecuteOnDocumentCreatedCompletedHandler, CallDevToolsProtocolMethodCompletedHandler, CreateCoreWebView2ControllerCompletedHandler,
    CreateCoreWebView2EnvironmentCompletedHandler, DownloadStartingEventHandler, ExecuteScriptCompletedHandler, NavigationStartingEventHandler,
    NewWindowRequestedEventHandler, PermissionRequestedEventHandler, ProcessFailedEventHandler, WebMessageReceivedEventHandler,
    WebResourceRequestedEventHandler, take_pwstr,
};
use windows::Win32::Devices::Display::*;
use windows::Win32::Foundation::*;
use windows::Win32::Graphics::Gdi::*;
use windows::Win32::System::Com::{COINIT_APARTMENTTHREADED, CoInitializeEx, CoUninitialize};
use windows::Win32::System::LibraryLoader::GetModuleHandleW;
use windows::Win32::System::Threading::{OpenProcess, PROCESS_SYNCHRONIZE, PROCESS_TERMINATE, TerminateProcess};
use windows::Win32::UI::HiDpi::{DPI_AWARENESS_CONTEXT_PER_MONITOR_AWARE_V2, GetDpiForWindow, SetThreadDpiAwarenessContext};
use windows::Win32::UI::Input::KeyboardAndMouse::*;
use windows::Win32::UI::Shell::SHCreateMemStream;
use windows::Win32::UI::WindowsAndMessaging::*;
use windows::core::{BOOL, Interface, PCWSTR, PWSTR, w};

/// The services on the home page: name, address, colour. A phone or the page only ever names one by its place here.
const SERVICES: [(&str, &str, &str); 4] = [
    ("Hotstar", "https://www.hotstar.com/in/home", "#123a8c"),
    ("Prime Video", "https://www.primevideo.com/", "#0f79af"),
    ("Netflix", "https://www.netflix.com/browse", "#a3121a"),
    ("YouTube", "https://www.youtube.com/", "#c8281f"),
];
/// The home page's own address. Nothing on a network answers to it; every answer comes from `answer` below.
const HOME: &str = "https://tv.red-deck.invalid/";
const PAGE: &str = include_str!("tv/home.html");
const ARROWS: &str = include_str!("tv/arrows.js");
const FONT: &[u8] = include_bytes!("../../phone/assets/outfit.ttf");
/// Web pages are made for a desk; from a sofa they have to be larger. This many of a page's points fill the width.
const ACROSS: f64 = 1536.0;

const CLASS: PCWSTR = w!("RedDeckTv");
const WAKE: u32 = WM_APP + 1;
/// Timers: how the service's page is doing, and the film list after VLC wrote down where it was.
const LOOK: usize = 1;
const AGAIN: usize = 2;
const SHOT: usize = 3;

/// The complete list of keys on the phone's TV remote.
#[derive(Clone, Copy, PartialEq, Debug)]
pub enum Key {
    Up,
    Down,
    Left,
    Right,
    Ok,
    Back,
    Home,
    Play,
    Louder,
    Quieter,
    Open,
    Close,
}

impl Key {
    pub fn parse(v: &Value) -> Option<Key> {
        Some(match v["a"].as_str()? {
            "up" => Key::Up,
            "down" => Key::Down,
            "left" => Key::Left,
            "right" => Key::Right,
            "ok" => Key::Ok,
            "back" => Key::Back,
            "home" => Key::Home,
            "play" => Key::Play,
            "louder" => Key::Louder,
            "quieter" => Key::Quieter,
            "open" => Key::Open,
            "close" => Key::Close,
            _ => return None,
        })
    }
    fn name(self) -> &'static str {
        match self {
            Key::Up => "up",
            Key::Down => "down",
            Key::Left => "left",
            Key::Right => "right",
            Key::Ok => "ok",
            Key::Back => "back",
            Key::Play => "play",
            _ => "",
        }
    }
}

pub enum Msg {
    Key(Key),
    /// Something from the film list, in the words the phone gets too.
    Line(String),
    /// The film VLC has open, and whether it plays; None when it is closed or came to its end.
    Vlc(Option<(String, bool)>),
}

/// What the other parts of the program know of TV mode.
#[derive(Default)]
pub struct Tv {
    on: AtomicBool,
    wnd: AtomicIsize,
    todo: Mutex<Vec<Msg>>,
    state: Mutex<String>,
}

impl Tv {
    pub fn on(&self) -> bool {
        self.on.load(SeqCst)
    }

    /// What the phones were told last.
    pub fn state(&self) -> String {
        let s = self.state.lock().unwrap();
        if s.is_empty() { json!({"t": "tv", "on": false}).to_string() } else { s.clone() }
    }

    pub fn tell(&self, m: Msg) {
        if !self.on() {
            return;
        }
        let mut t = self.todo.lock().unwrap();
        if t.len() < 200 {
            t.push(m);
        }
        drop(t);
        let h = self.wnd.load(SeqCst);
        if h != 0 {
            let _ = unsafe { PostMessageW(Some(HWND(h as _)), WAKE, WPARAM(0), LPARAM(0)) };
        }
    }
}

/// A key from a phone. Only `Open` starts anything while TV mode is closed.
pub fn key(app: &Arc<App>, k: Key) {
    if k == Key::Open && !app.tv.on.swap(true, SeqCst) {
        app.tv.todo.lock().unwrap().clear();
        let app = app.clone();
        std::thread::spawn(move || {
            if let Err(e) = run(&app) {
                off(&app);
                log(&format!("error {e}"));
                note(&app, "TV mode could not start. Windows' part for web pages (WebView2) may be missing");
            }
        });
        return;
    }
    app.tv.tell(Msg::Key(k));
}

fn off(app: &App) {
    app.tv.wnd.store(0, SeqCst);
    app.tv.on.store(false, SeqCst);
    say(app, json!({"t": "tv", "on": false}));
}

/// The browser part ends by itself once its pages are closed and it wrote everything down. If it does not, it is
/// ended, unless TV mode is on again and uses it.
fn over(app: &App, p: HANDLE) {
    let from = Instant::now();
    unsafe {
        while MsgWaitForMultipleObjects(Some(&[p]), false, 500, QS_ALLINPUT) != WAIT_OBJECT_0 {
            let mut m = MSG::default();
            while PeekMessageW(&mut m, None, 0, 0, PM_REMOVE).as_bool() {
                DispatchMessageW(&m);
            }
            if app.tv.on() {
                break;
            }
            if from.elapsed() > Duration::from_secs(10) {
                log("ended the browser");
                let _ = TerminateProcess(p, 0);
                break;
            }
        }
        log(&format!("browser over {}", from.elapsed().as_millis()));
        let _ = CloseHandle(p);
    }
}

fn say(app: &App, v: Value) {
    let s = v.to_string();
    let mut old = app.tv.state.lock().unwrap();
    if *old == s {
        return;
    }
    old.clone_from(&s);
    drop(old);
    for c in app.clients.lock().unwrap().clone() {
        c.send(&s);
    }
}

fn note(app: &App, s: &str) {
    let s = json!({"t": "note", "s": s}).to_string();
    for c in app.clients.lock().unwrap().clone() {
        c.send(&s);
    }
}

/// Tests read here what happened.
fn log(s: &str) {
    if let Some(f) = crate::test_arg("--tv-log") {
        use std::io::Write;
        let _ = std::fs::OpenOptions::new().create(true).append(true).open(f).and_then(|mut f| writeln!(f, "{s}"));
    }
}

#[derive(Clone)]
struct View {
    control: ICoreWebView2Controller,
    page: ICoreWebView2,
}

#[derive(Clone, PartialEq)]
enum At {
    Home,
    Site(usize),
    /// The film's id and name, when it was asked for, and whether VLC had it open since.
    Film(String, String, Instant, bool),
}

struct Screen {
    app: Arc<App>,
    wnd: HWND,
    env: Option<ICoreWebView2Environment>,
    home: Option<View>,
    site: Option<View>,
    at: At,
    plays: bool,
    /// The page a video was made to fill the screen on, so that it is done once only.
    filled: String,
    browser: Option<HANDLE>,
    /// A film that was left before VLC had it open; it must not come up later.
    dropped: Option<(String, Instant)>,
}

thread_local! {
    static S: RefCell<Option<Screen>> = const { RefCell::new(None) };
}

/// Only for reading or changing a field: the browser may call back in the middle of any call made to it.
fn with<R>(f: impl FnOnce(&mut Screen) -> R) -> Option<R> {
    S.with(|s| s.try_borrow_mut().ok()?.as_mut().map(f))
}

fn run(app: &Arc<App>) -> windows::core::Result<()> {
    unsafe {
        let _ = CoInitializeEx(None, COINIT_APARTMENTTHREADED);
        SetThreadDpiAwarenessContext(DPI_AWARENESS_CONTEXT_PER_MONITOR_AWARE_V2);
        let mut v = PWSTR::null();
        GetAvailableCoreWebView2BrowserVersionString(None, &mut v)?;
        if take_pwstr(v).is_empty() {
            return Err(E_FAIL.into());
        }
        let inst: HINSTANCE = GetModuleHandleW(None)?.into();
        let class = WNDCLASSEXW {
            cbSize: size_of::<WNDCLASSEXW>() as u32,
            lpfnWndProc: Some(proc),
            hInstance: inst,
            hCursor: LoadCursorW(None, IDC_ARROW)?,
            hbrBackground: HBRUSH(GetStockObject(BLACK_BRUSH).0),
            lpszClassName: CLASS,
            ..Default::default()
        };
        RegisterClassExW(&class); // the second time it is there already
        let r = monitor();
        let h = CreateWindowExW(WINDOW_EX_STYLE(0), CLASS, w!("Red Deck TV"), WS_POPUP | WS_CLIPCHILDREN, r.left, r.top, r.right - r.left, r.bottom - r.top, None, None, Some(inst), None)?;
        S.set(Some(Screen { app: app.clone(), wnd: h, env: None, home: None, site: None, at: At::Home, plays: false, filled: String::new(), browser: None, dropped: None }));
        let _ = ShowWindow(h, SW_SHOW);
        crate::desk::front(h);
        app.tv.wnd.store(h.0 as isize, SeqCst);
        if crate::test_arg("--tv-shot").is_some() {
            SetTimer(Some(h), SHOT, 700, None);
        }
        tell_phones();
        let dir = wide(&app.dir.join("tv").to_string_lossy());
        let made = CreateCoreWebView2EnvironmentWithOptions(None, PCWSTR(dir.as_ptr()), None, &CreateCoreWebView2EnvironmentCompletedHandler::create(Box::new(
            |r, env| {
                match (r, env) {
                    (Ok(()), Some(env)) => {
                        with(|s| s.env = Some(env.clone()));
                        view(&env, |v| home(&v));
                    }
                    _ => fail(),
                }
                Ok(())
            },
        )));
        if made.is_err() {
            fail();
        }
        let mut m = MSG::default();
        while GetMessageW(&mut m, None, 0, 0).as_bool() {
            let _ = TranslateMessage(&m);
            DispatchMessageW(&m);
        }
        let browser = with(|s| s.browser.take()).flatten();
        S.set(None);
        off(app);
        if let Some(p) = browser {
            over(app, p);
        }
        CoUninitialize();
    }
    Ok(())
}

/// The browser part does not work: says so and closes.
fn fail() {
    if let Some((app, h)) = with(|s| (s.app.clone(), s.wnd)) {
        log("failed");
        note(&app, "The TV page could not be shown on the PC");
        let _ = unsafe { PostMessageW(Some(h), WM_CLOSE, WPARAM(0), LPARAM(0)) };
    }
}

/// Where the TV goes: a monitor beside the laptop's own screen if there is one, else the main one.
fn monitor() -> RECT {
    unsafe {
        let info = |h: HMONITOR| {
            let mut i = MONITORINFOEXW::default();
            i.monitorInfo.cbSize = size_of::<MONITORINFOEXW>() as u32;
            GetMonitorInfoW(h, &mut i as *mut _ as _).as_bool().then_some(i)
        };
        extern "system" fn each(h: HMONITOR, _: HDC, _: *mut RECT, l: LPARAM) -> BOOL {
            unsafe { (*(l.0 as *mut Vec<HMONITOR>)).push(h) };
            true.into()
        }
        let mut all: Vec<HMONITOR> = vec![];
        let _ = EnumDisplayMonitors(None, None, Some(each), LPARAM(&mut all as *mut _ as isize));
        let main = MonitorFromPoint(POINT::default(), MONITOR_DEFAULTTOPRIMARY);
        let outside = external();
        let is = |h: &HMONITOR| info(*h).is_some_and(|i| outside.iter().any(|o| o[..] == i.szDevice[..]));
        let one = if is(&main) { main } else { all.into_iter().find(is).unwrap_or(main) };
        info(one).map_or(RECT { left: 0, top: 0, right: 1280, bottom: 720 }, |i| i.monitorInfo.rcMonitor)
    }
}

/// The names of the screens that are not built into the laptop.
fn external() -> Vec<[u16; 32]> {
    let mut out = vec![];
    unsafe {
        let (mut np, mut nm) = (0, 0);
        if GetDisplayConfigBufferSizes(QDC_ONLY_ACTIVE_PATHS, &mut np, &mut nm).is_err() {
            return out;
        }
        let mut paths = vec![DISPLAYCONFIG_PATH_INFO::default(); np as usize];
        let mut modes = vec![DISPLAYCONFIG_MODE_INFO::default(); nm as usize];
        if QueryDisplayConfig(QDC_ONLY_ACTIVE_PATHS, &mut np, paths.as_mut_ptr(), &mut nm, modes.as_mut_ptr(), None).is_err() {
            return out;
        }
        for p in &paths[..np as usize] {
            let inside = [DISPLAYCONFIG_OUTPUT_TECHNOLOGY_INTERNAL, DISPLAYCONFIG_OUTPUT_TECHNOLOGY_DISPLAYPORT_EMBEDDED, DISPLAYCONFIG_OUTPUT_TECHNOLOGY_LVDS];
            if inside.contains(&p.targetInfo.outputTechnology) {
                continue;
            }
            let mut n = DISPLAYCONFIG_SOURCE_DEVICE_NAME::default();
            n.header.r#type = DISPLAYCONFIG_DEVICE_INFO_GET_SOURCE_NAME;
            n.header.size = size_of::<DISPLAYCONFIG_SOURCE_DEVICE_NAME>() as u32;
            (n.header.adapterId, n.header.id) = (p.sourceInfo.adapterId, p.sourceInfo.id);
            if DisplayConfigGetDeviceInfo(&mut n.header) == 0 {
                out.push(n.viewGdiDeviceName);
            }
        }
    }
    out
}

/// Makes a web page that fills the window. It may only show something; it gets no windows, downloads or devices.
fn view(env: &ICoreWebView2Environment, then: impl FnOnce(View) -> windows::core::Result<()> + 'static) {
    let Some(h) = with(|s| s.wnd) else { return };
    let done = CreateCoreWebView2ControllerCompletedHandler::create(Box::new(move |r, control| {
        let Some(control) = control.filter(|_| r.is_ok()) else {
            fail();
            return Ok(());
        };
        let made = (|| unsafe {
            let page = control.CoreWebView2()?;
            let mut r = RECT::default();
            GetClientRect(h, &mut r)?;
            control.SetBounds(r)?;
            let s = page.Settings()?;
            s.SetAreDevToolsEnabled(false)?;
            s.SetAreDefaultContextMenusEnabled(false)?;
            s.SetIsStatusBarEnabled(false)?;
            s.SetIsZoomControlEnabled(false)?;
            s.SetAreHostObjectsAllowed(false)?;
            s.SetIsWebMessageEnabled(false)?;
            if let Ok(s) = s.cast::<ICoreWebView2Settings4>() {
                s.SetAreBrowserAcceleratorKeysEnabled(false)?;
                s.SetIsPasswordAutosaveEnabled(false)?;
                s.SetIsGeneralAutofillEnabled(false)?;
            }
            if let Ok(p) = page.cast::<ICoreWebView2_13>() {
                p.Profile()?.SetPreferredColorScheme(COREWEBVIEW2_PREFERRED_COLOR_SCHEME_DARK)?;
            }
            let mut t = 0;
            page.add_PermissionRequested(&PermissionRequestedEventHandler::create(Box::new(|_, a| a.map_or(Ok(()), |a| a.SetState(COREWEBVIEW2_PERMISSION_STATE_DENY)))), &mut t)?;
            if let Ok(p) = page.cast::<ICoreWebView2_4>() {
                p.add_DownloadStarting(&DownloadStartingEventHandler::create(Box::new(|_, a| a.map_or(Ok(()), |a| a.SetCancel(true)))), &mut t)?;
            }
            let v = View { control, page };
            then(v)
        })();
        if let Err(e) = made {
            log(&format!("view {e}"));
            fail();
        }
        Ok(())
    }));
    if unsafe { env.CreateCoreWebView2Controller(h, &done) }.is_err() {
        fail();
    }
}

enum Broken {
    Browser,
    Page,
}

/// What a report of an ended process means. Most are helpers, for graphics or sound, which come back by themselves.
fn broken(a: Option<ICoreWebView2ProcessFailedEventArgs>) -> Option<Broken> {
    let mut k = COREWEBVIEW2_PROCESS_FAILED_KIND::default();
    unsafe { a?.ProcessFailedKind(&mut k) }.ok()?;
    log(&format!("process ended, kind {}", k.0));
    match k {
        COREWEBVIEW2_PROCESS_FAILED_KIND_BROWSER_PROCESS_EXITED => Some(Broken::Browser),
        COREWEBVIEW2_PROCESS_FAILED_KIND_RENDER_PROCESS_EXITED => Some(Broken::Page),
        _ => None,
    }
}

/// Runs what a callback wants later, from the message loop; the browser does not like being closed inside its own call.
fn later(m: Msg) {
    if let Some(app) = with(|s| s.app.clone()) {
        app.tv.tell(m);
    }
}

fn home(v: &View) -> windows::core::Result<()> {
    let Some(app) = with(|s| s.app.clone()) else { return Ok(()) };
    unsafe {
        v.page.Settings()?.SetIsWebMessageEnabled(true)?;
        let mut t = 0;
        let dir = app.dir.join("pictures");
        v.page.AddWebResourceRequestedFilter(w!("*"), COREWEBVIEW2_WEB_RESOURCE_CONTEXT_ALL)?;
        v.page.add_WebResourceRequested(&WebResourceRequestedEventHandler::create(Box::new(move |_, a| {
            let Some(a) = a else { return Ok(()) };
            let mut u = PWSTR::null();
            a.Request()?.Uri(&mut u)?;
            let (kind, body) = answer(&take_pwstr(u), &dir).unwrap_or_default();
            let head = format!("Content-Type: {kind}\r\nCache-Control: no-cache\r\nContent-Security-Policy: default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; img-src 'self' data:; font-src 'self'");
            let (code, word) = if body.is_empty() { (404, w!("Not found")) } else { (200, w!("OK")) };
            let s = SHCreateMemStream(Some(&body));
            let Some(Some(env)) = with(|s| s.env.clone()) else { return Ok(()) };
            a.SetResponse(&env.CreateWebResourceResponse(s.as_ref(), code, word, PCWSTR(wide(&head).as_ptr()))?)
        })), &mut t)?;
        v.page.add_NavigationStarting(&NavigationStartingEventHandler::create(Box::new(|_, a| {
            let Some(a) = a else { return Ok(()) };
            let mut u = PWSTR::null();
            a.Uri(&mut u)?;
            if take_pwstr(u) != HOME { a.SetCancel(true) } else { Ok(()) }
        })), &mut t)?;
        v.page.add_WebMessageReceived(&WebMessageReceivedEventHandler::create(Box::new(|_, a| {
            let Some(a) = a else { return Ok(()) };
            let mut m = PWSTR::null();
            a.WebMessageAsJson(&mut m)?;
            if let Ok(v) = serde_json::from_str(&take_pwstr(m)) {
                wish(&v);
            }
            Ok(())
        })), &mut t)?;
        v.page.add_ProcessFailed(&ProcessFailedEventHandler::create(Box::new(|p, a| {
            match broken(a) {
                Some(Broken::Browser) => fail(),
                Some(Broken::Page) => return p.map_or(Ok(()), |p| p.Reload()),
                None => {}
            }
            Ok(())
        })), &mut t)?;
        let mut pid = 0;
        v.page.BrowserProcessId(&mut pid)?;
        let browser = OpenProcess(PROCESS_SYNCHRONIZE | PROCESS_TERMINATE, false, pid).ok();
        with(|s| (s.home, s.browser) = (Some(v.clone()), browser));
        v.page.Navigate(PCWSTR(wide(HOME).as_ptr()))?;
        v.control.MoveFocus(COREWEBVIEW2_MOVE_FOCUS_REASON_PROGRAMMATIC)
    }
}

/// The few things the home page can load: itself, its font, and the pictures of films by their id.
fn answer(url: &str, pictures: &std::path::Path) -> Option<(&'static str, Vec<u8>)> {
    let what = url.strip_prefix(HOME)?.split('?').next()?;
    match what {
        "" => Some(("text/html; charset=utf-8", PAGE.as_bytes().to_vec())),
        "outfit.ttf" => Some(("font/ttf", FONT.to_vec())),
        _ => {
            let id = what.strip_prefix("p/")?.strip_suffix(".jpg")?;
            let fine = !id.is_empty() && id.len() < 80 && id.bytes().all(|b| b.is_ascii_alphanumeric() || b == b'-' || b == b'_');
            Some(("image/jpeg", std::fs::read(pictures.join(format!("{id}.jpg"))).ok().filter(|_| fine)?))
        }
    }
}

/// What the home page asks for: a film or a service by its place in a list the PC sent, never an address or a file.
fn wish(v: &Value) {
    let Some(app) = with(|s| s.app.clone()) else { return };
    let id = v["id"].as_str().unwrap_or("").to_string();
    match v["t"].as_str() {
        Some("ready") => {
            let all: Vec<_> = SERVICES.iter().map(|s| json!({"name": s.0, "color": s.2})).collect();
            post(&json!({"t": "services", "list": all}).to_string());
            let _ = app.films.send(films::Msg::List(Who::Tv));
            log("home");
        }
        Some("pic") => {
            let _ = app.films.send(films::Msg::Picture(Who::Tv, id));
        }
        Some("film") => {
            let Some(title) = app.shelf.lock().unwrap().iter().find(|f| f.id == id).map(|f| f.title.clone()) else { return };
            let at = v["at"].as_i64().filter(|a| (0..=172_800_000).contains(a)).unwrap_or(0);
            with(|s| {
                s.dropped = None;
                s.at = At::Film(id.clone(), title, Instant::now(), false);
                s.plays = true;
            });
            films::HURRY.store(true, SeqCst);
            let _ = app.films.send(films::Msg::Open(Who::Tv, id, at));
            log("film");
            tell_phones();
        }
        Some("site") => {
            if let Some(n) = v["n"].as_u64().map(|n| n as usize).filter(|n| *n < SERVICES.len()) {
                site(n);
            }
        }
        Some("close") => later(Msg::Key(Key::Close)),
        _ => {}
    }
}

fn post(json: &str) {
    if let Some(Some(v)) = with(|s| s.home.clone()) {
        let _ = unsafe { v.page.PostWebMessageAsJson(PCWSTR(wide(json).as_ptr())) };
    }
}

/// Web pages are encrypted ones only. A test has a page of its own.
fn allowed(url: &str) -> bool {
    url.starts_with("https://") || url.starts_with("about:") || crate::test_arg("--tv-site").is_some_and(|t| url.starts_with(&t))
}

/// Opens a service over the home page.
fn site(n: usize) {
    let Some(Some(env)) = with(|s| {
        (s.at, s.filled, s.plays) = (At::Site(n), String::new(), false);
        s.env.clone()
    }) else {
        return;
    };
    log(&format!("site {}", SERVICES[n].0));
    tell_phones();
    view(&env, move |v| unsafe {
        // Home was pressed before it was there.
        if with(|s| s.at != At::Site(n) || s.site.is_some()).unwrap_or(true) {
            return v.control.Close();
        }
        let mut r = RECT::default();
        let h = with(|s| s.wnd).unwrap_or_default();
        GetClientRect(h, &mut r)?;
        v.control.SetZoomFactor((r.right as f64 / ACROSS * 96.0 / GetDpiForWindow(h).max(96) as f64).clamp(0.5, 4.0))?;
        let mut t = 0;
        v.page.add_NavigationStarting(&NavigationStartingEventHandler::create(Box::new(|_, a| {
            let Some(a) = a else { return Ok(()) };
            let mut u = PWSTR::null();
            a.Uri(&mut u)?;
            if allowed(&take_pwstr(u)) { Ok(()) } else { a.SetCancel(true) }
        })), &mut t)?;
        v.page.add_NewWindowRequested(&NewWindowRequestedEventHandler::create(Box::new(|p, a| {
            let (Some(p), Some(a)) = (p, a) else { return Ok(()) };
            a.SetHandled(true)?;
            let mut u = PWSTR::null();
            a.Uri(&mut u)?;
            let u = take_pwstr(u);
            if allowed(&u) { p.Navigate(PCWSTR(wide(&u).as_ptr())) } else { Ok(()) }
        })), &mut t)?;
        v.page.add_ProcessFailed(&ProcessFailedEventHandler::create(Box::new(|_, a| {
            // The home page says it when the whole browser part is gone.
            if let Some(Broken::Page) = broken(a) {
                later(Msg::Key(Key::Home));
            }
            Ok(())
        })), &mut t)?;
        v.page.AddScriptToExecuteOnDocumentCreated(PCWSTR(wide(ARROWS).as_ptr()), &AddScriptToExecuteOnDocumentCreatedCompletedHandler::create(Box::new(|_, _| Ok(()))))?;
        let url = crate::test_arg("--tv-site").unwrap_or_else(|| SERVICES[n].1.into());
        v.page.Navigate(PCWSTR(wide(&url).as_ptr()))?;
        v.control.MoveFocus(COREWEBVIEW2_MOVE_FOCUS_REASON_PROGRAMMATIC)?;
        let h = with(|s| {
            s.site = Some(v.clone());
            s.wnd
        });
        if let Some(Some(v)) = with(|s| s.home.clone()) {
            let _ = v.control.SetIsVisible(false);
        }
        SetTimer(h, LOOK, 1200, None);
        Ok(())
    });
}

/// Back to the home page, from wherever it is. A service is closed for good, which frees its memory.
fn go_home() {
    let Some((app, h, was, site, home)) = with(|s| {
        s.plays = false;
        let was = std::mem::replace(&mut s.at, At::Home);
        if let At::Film(id, _, from, false) = &was {
            s.dropped = Some((id.clone(), *from));
        }
        (s.app.clone(), s.wnd, was, s.site.take(), s.home.clone())
    }) else {
        return;
    };
    unsafe {
        let _ = KillTimer(Some(h), LOOK);
        if let Some(v) = home {
            let _ = v.control.SetIsVisible(true);
            let _ = v.control.MoveFocus(COREWEBVIEW2_MOVE_FOCUS_REASON_PROGRAMMATIC);
        }
        if let Some(v) = site {
            let _ = v.control.Close();
        }
        if matches!(was, At::Film(..)) {
            end_film(&app);
            SetTimer(Some(h), AGAIN, 2500, None);
        }
        if was != At::Home {
            crate::desk::front(h);
        }
    }
    log("home again");
    tell_phones();
}

/// Closes VLC, which then writes down where the film was. In a test only its own VLC is stopped.
fn end_film(app: &App) {
    let test = crate::test_arg("--hand").is_some();
    let pids: Vec<u32> = crate::audio::programs().into_iter().filter(|p| p.1 == "vlc.exe").map(|p| p.0).collect();
    match vlc::window(&pids).filter(|_| !test) {
        Some((h, _)) => {
            let _ = unsafe { PostMessageW(Some(h), WM_CLOSE, WPARAM(0), LPARAM(0)) };
        }
        None => {
            if let Some(l) = vlc::current_link() {
                let _ = vlc::ask(&l, Some(vlc::Cmd::Stop));
            }
        }
    }
    let _ = app.hub.send(Ev::Look);
}

fn tell_phones() {
    let Some((app, v)) = with(|s| {
        let (at, name) = match &s.at {
            At::Home => ("home", "Home"),
            At::Site(n) => ("site", SERVICES[*n].0),
            At::Film(_, t, ..) => ("film", t.as_str()),
        };
        (s.app.clone(), json!({"t": "tv", "on": true, "at": at, "name": name, "play": s.plays}))
    }) else {
        return;
    };
    say(&app, v);
}

fn act(m: Msg) {
    let Some((app, h, at, site)) = with(|s| (s.app.clone(), s.wnd, s.at.clone(), s.site.clone())) else { return };
    match m {
        Msg::Line(s) => {
            // A film that cannot be opened leads back here; the reason is for the phone, which is in the hand.
            if let Some(why) = serde_json::from_str::<Value>(&s).ok().filter(|v| v["t"] == "note").and_then(|v| Some(v["s"].as_str()?.to_string())) {
                note(&app, &why);
                go_home();
            } else {
                post(&s);
            }
        }
        Msg::Vlc(now) => {
            let At::Film(id, title, from, seen) = at else {
                let late = with(|s| s.dropped.take_if(|d| now.as_ref().is_some_and(|n| n.0 == d.0) || d.1.elapsed() > Duration::from_secs(30))).flatten();
                if late.is_some_and(|d| now.is_some_and(|n| n.0 == d.0)) {
                    log("ended a late film");
                    end_film(&app);
                    crate::desk::front(h);
                }
                return;
            };
            let here = now.filter(|n| n.0 == id);
            if let Some((_, plays)) = here {
                with(|s| {
                    s.at = At::Film(id, title, from, true);
                    s.plays = plays;
                });
                if !seen && let Some(Some(v)) = with(|s| s.home.clone()) {
                    let _ = unsafe { v.control.SetIsVisible(false) }; // nothing is drawn behind the film
                }
                tell_phones();
            } else if seen || from.elapsed() > Duration::from_secs(25) {
                go_home();
            }
        }
        Msg::Key(Key::Close) => {
            let _ = unsafe { PostMessageW(Some(h), WM_CLOSE, WPARAM(0), LPARAM(0)) };
        }
        Msg::Key(Key::Open) => {
            if !matches!(at, At::Film(..)) {
                crate::desk::front(h);
            }
        }
        Msg::Key(k @ (Key::Louder | Key::Quieter)) => volume(k),
        Msg::Key(Key::Home) if at != At::Home => go_home(),
        Msg::Key(k) => match at {
            At::Home => post(&json!({"t": "key", "k": if k == Key::Home { "top" } else { k.name() }}).to_string()),
            At::Site(_) => {
                if let Some(v) = site {
                    ask(&v, k.name());
                } else if k == Key::Back {
                    go_home();
                }
            }
            At::Film(..) => {
                let what = match k {
                    Key::Left => What::Skip(-10_000),
                    Key::Right => What::Skip(10_000),
                    Key::Ok | Key::Play => What::Toggle,
                    Key::Up => return volume(Key::Louder),
                    Key::Down => return volume(Key::Quieter),
                    _ => return go_home(),
                };
                let _ = app.hub.send(Ev::Do(Act { player: crate::hub::VLC.into(), what }));
            }
        },
    }
}

/// The same as the volume keys of a keyboard: Windows shows how loud it is by itself.
fn volume(k: Key) {
    if let Some(f) = crate::test_arg("--hand") {
        use std::io::Write;
        let _ = std::fs::OpenOptions::new().create(true).append(true).open(f).and_then(|mut f| writeln!(f, "{k:?}"));
        return;
    }
    let vk = if k == Key::Louder { VK_VOLUME_UP } else { VK_VOLUME_DOWN };
    let one = |f| INPUT { r#type: INPUT_KEYBOARD, Anonymous: INPUT_0 { ki: KEYBDINPUT { wVk: vk, dwFlags: f, ..Default::default() } } };
    unsafe { SendInput(&[one(KEYBD_EVENT_FLAGS(0)), one(KEYEVENTF_KEYUP)], size_of::<INPUT>() as i32) };
}

/// Lets our script in the service's page answer to a key, and does what only the PC can: a real click or key press.
fn ask(v: &View, k: &'static str) {
    let js = wide(&format!("window.__redDeck?window.__redDeck('{k}'):{{}}"));
    let w = v.clone();
    let done = ExecuteScriptCompletedHandler::create(Box::new(move |_, s| {
        if let Ok(a) = serde_json::from_str::<Value>(&s) {
            answered(&w, k, &a);
        }
        Ok(())
    }));
    let _ = unsafe { v.page.ExecuteScript(PCWSTR(js.as_ptr()), &done) };
}

/// The page could answer anything. Only a place inside it and four known keys are listened to.
fn answered(v: &View, k: &str, a: &Value) {
    let place = |n: &str| {
        let p = |i: usize| a[n][i].as_f64().filter(|x| (0.0..20_000.0).contains(x));
        Some((p(0)?, p(1)?))
    };
    if k == "state" {
        let plays = a["play"] == true;
        let new = with(|s| std::mem::replace(&mut s.plays, plays) != plays);
        if new == Some(true) {
            tell_phones();
        }
        if let Some(t) = a["title"].as_str() {
            log(&format!("page {t}"));
        }
        let mut u = PWSTR::null();
        let url = unsafe { v.page.Source(&mut u) }.map(|_| take_pwstr(u)).unwrap_or_default();
        if a["fill"] == true && with(|s| s.filled != url).unwrap_or(false) {
            with(|s| s.filled = url);
            press(v, "f");
        }
        return;
    }
    if let Some(e) = a["error"].as_str() {
        log(&format!("script {e}"));
    }
    if let Some((x, y)) = place("tap") {
        log(&format!("tap {x:.0},{y:.0}"));
        for (kind, n) in [("mouseMoved", 0), ("mousePressed", 1), ("mouseReleased", 1)] {
            tool(v, "Input.dispatchMouseEvent", json!({"type": kind, "x": x, "y": y, "button": if n > 0 { "left" } else { "none" }, "clickCount": n}));
        }
    } else if let Some((x, y)) = place("hover") {
        tool(v, "Input.dispatchMouseEvent", json!({"type": "mouseMoved", "x": x, "y": y}));
    } else if let Some(key) = a["key"].as_str() {
        press(v, key);
    } else if k == "back" && a["done"] != true {
        let mut can = BOOL(0);
        if unsafe { v.page.CanGoBack(&mut can) }.is_ok() && can.as_bool() {
            let _ = unsafe { v.page.GoBack() };
        } else {
            later(Msg::Key(Key::Home));
        }
    }
}

fn press(v: &View, key: &str) {
    let (code, vk, text) = match key {
        "ArrowLeft" | "ArrowRight" => (key, if key == "ArrowLeft" { 37 } else { 39 }, ""),
        "Escape" => (key, 27, ""),
        " " => ("Space", 32, " "),
        "f" => ("KeyF", 70, "f"),
        _ => return,
    };
    log(&format!("key {code}"));
    let mut down = json!({"type": if text.is_empty() { "rawKeyDown" } else { "keyDown" }, "key": key, "code": code, "windowsVirtualKeyCode": vk});
    if !text.is_empty() {
        down["text"] = text.into();
    }
    tool(v, "Input.dispatchKeyEvent", down);
    tool(v, "Input.dispatchKeyEvent", json!({"type": "keyUp", "key": key, "code": code, "windowsVirtualKeyCode": vk}));
}

fn tool(v: &View, what: &str, how: Value) {
    let none = CallDevToolsProtocolMethodCompletedHandler::create(Box::new(|_, _| Ok(())));
    let _ = unsafe { v.page.CallDevToolsProtocolMethod(PCWSTR(wide(what).as_ptr()), PCWSTR(wide(&how.to_string()).as_ptr()), &none) };
}

/// A picture of what is shown, for tests.
fn picture(to: PathBuf) {
    use windows::Win32::System::Com::{STREAM_SEEK_SET, StructuredStorage::CreateStreamOnHGlobal};
    let Some(Some(v)) = with(|s| s.site.clone().or(s.home.clone())) else { return };
    unsafe {
        let Ok(s) = CreateStreamOnHGlobal(HGLOBAL::default(), true) else { return };
        let out = s.clone();
        let done = webview2_com::CapturePreviewCompletedHandler::create(Box::new(move |_| {
            let (mut all, mut b) = (vec![], vec![0u8; 1 << 16]);
            out.Seek(0, STREAM_SEEK_SET, None)?;
            loop {
                let mut n = 0;
                let _ = out.Read(b.as_mut_ptr() as _, b.len() as u32, Some(&mut n));
                if n == 0 {
                    break;
                }
                all.extend_from_slice(&b[..n as usize]);
            }
            let _ = std::fs::write(&to, all);
            Ok(())
        }));
        let _ = v.page.CapturePreview(COREWEBVIEW2_CAPTURE_PREVIEW_IMAGE_FORMAT_PNG, &s, &done);
    }
}

extern "system" fn proc(h: HWND, m: u32, wp: WPARAM, lp: LPARAM) -> LRESULT {
    unsafe {
        match m {
            WAKE => {
                let all = with(|s| std::mem::take(&mut *s.app.tv.todo.lock().unwrap())).unwrap_or_default();
                all.into_iter().for_each(act);
            }
            WM_TIMER if wp.0 == LOOK => {
                if let Some(Some(v)) = with(|s| s.site.clone()) {
                    ask(&v, "state");
                }
            }
            WM_TIMER if wp.0 == SHOT => {
                if let Some(f) = crate::test_arg("--tv-shot") {
                    picture(f.into());
                }
            }
            WM_TIMER => {
                let _ = KillTimer(Some(h), wp.0);
                if let Some(app) = with(|s| s.app.clone()) {
                    let _ = app.films.send(films::Msg::List(Who::Tv));
                }
            }
            WM_SIZE => {
                let mut r = RECT::default();
                let _ = GetClientRect(h, &mut r);
                for v in with(|s| [s.home.clone(), s.site.clone()]).into_iter().flatten().flatten() {
                    let _ = v.control.SetBounds(r);
                }
            }
            WM_SETFOCUS => {
                if let Some(Some(v)) = with(|s| s.site.clone().or(s.home.clone())) {
                    let _ = v.control.MoveFocus(COREWEBVIEW2_MOVE_FOCUS_REASON_PROGRAMMATIC);
                }
            }
            WM_DISPLAYCHANGE => {
                let r = monitor();
                let _ = SetWindowPos(h, None, r.left, r.top, r.right - r.left, r.bottom - r.top, SWP_NOZORDER | SWP_NOACTIVATE);
            }
            WM_CLOSE => {
                let gone = with(|s| (s.app.clone(), matches!(s.at, At::Film(..)), s.site.take(), s.home.take(), s.env.take()));
                if let Some((app, film, site, home, _env)) = gone {
                    for v in [site, home].into_iter().flatten() {
                        let _ = v.control.Close();
                    }
                    if film {
                        end_film(&app);
                    }
                    log("closed");
                }
                let _ = DestroyWindow(h);
            }
            WM_DESTROY => PostQuitMessage(0),
            _ => return DefWindowProcW(h, m, wp, lp),
        }
        LRESULT(0)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn only_known_keys() {
        let k = |a: &str| Key::parse(&json!({"a": a}));
        assert_eq!((k("up"), k("close")), (Some(Key::Up), Some(Key::Close)));
        assert!(k("https://example.com").is_none() && Key::parse(&json!({})).is_none());
    }
    #[test]
    fn the_home_page_loads_only_its_own_things() {
        let d = std::env::temp_dir().join(format!("red-deck-tv-{}", std::process::id()));
        std::fs::create_dir_all(d.join("pictures")).unwrap();
        std::fs::write(d.join("pictures").join("ab-1.jpg"), b"x").unwrap();
        std::fs::write(d.join("secret.jpg"), b"x").unwrap();
        let a = |u: &str| answer(&format!("{HOME}{u}"), &d.join("pictures")).is_some();
        assert!(a("") && a("outfit.ttf") && a("p/ab-1.jpg") && a("p/ab-1.jpg?2"));
        assert!(!a("p/../secret.jpg") && !a("p/..\\secret.jpg") && !a("p/none.jpg") && !a("settings.json"));
        assert!(answer("https://example.com/", &d).is_none());
        std::fs::remove_dir_all(d).unwrap();
    }
    #[test]
    fn only_encrypted_pages() {
        assert!(allowed("https://www.netflix.com/") && !allowed("http://www.netflix.com/") && !allowed("file:///c:/x") && !allowed("ms-settings:"));
    }
}
