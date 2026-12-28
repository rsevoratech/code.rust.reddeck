//! The small window (pairing picture and a few switches) and the tray icon.
use crate::net::{self, App};
use crate::store::{PAIR_TIME, Pairing};
use crate::util::wide;
use crate::{desk, films, setup, system, tiles};
use std::cell::RefCell;
use std::sync::Arc;
use std::sync::atomic::{AtomicIsize, Ordering::SeqCst};
use std::time::Instant;
use windows::Win32::Foundation::*;
use windows::Win32::Graphics::Dwm::{DWMWA_USE_IMMERSIVE_DARK_MODE, DwmSetWindowAttribute};
use windows::Win32::Graphics::Gdi::*;
use windows::Win32::System::LibraryLoader::GetModuleHandleW;
use windows::Win32::UI::Controls::{DRAWITEMSTRUCT, ODS_FOCUS, ODS_SELECTED};
use windows::Win32::UI::HiDpi::{AdjustWindowRectExForDpi, GetDpiForSystem, GetDpiForWindow};
use windows::Win32::UI::Input::KeyboardAndMouse::SetFocus;
use windows::Win32::UI::Shell::*;
use windows::Win32::UI::WindowsAndMessaging::*;
use windows::core::{BOOL, PCWSTR, w};

pub const CLASS: PCWSTR = w!("RedDeckWindow");
const TRAY: u32 = WM_APP + 1;
const REFRESH: u32 = WM_APP + 2;
pub const SHOW: u32 = WM_APP + 3;
const LISTEN: u32 = WM_APP + 4;

const BG: u32 = 0x171012;
const KEY: u32 = 0x33262a;
const DOWN: u32 = 0x4a383e;
const INK: u32 = 0xfff6f2;
const DIM: u32 = 0xcbb6b4;
const HOT: u32 = 0xff5a4d;
const HOT_INK: u32 = 0x2a0508;

const PAIR: usize = 101;
const WIFI: usize = 102;
const FILMS: usize = 103;
const BOOT: usize = 104;
const FORGET: usize = 105;
pub const QUIT: usize = 106;
const TILES: usize = 107;
const REMOTE: usize = 108;
const BUTTONS: [usize; 8] = [PAIR, WIFI, FILMS, TILES, REMOTE, BOOT, FORGET, QUIT];

const W: i32 = 400;
const H: i32 = 664;
/// Where the countdown under the QR picture stands.
const COUNT: i32 = 458;

static WINDOW: AtomicIsize = AtomicIsize::new(0);

pub fn refresh() {
    post(REFRESH);
}
fn post(m: u32) {
    let h = WINDOW.load(SeqCst);
    if h != 0 {
        unsafe {
            let _ = PostMessageW(Some(HWND(h as _)), m, WPARAM(0), LPARAM(0));
        }
    }
}

struct Ui {
    app: Arc<App>,
    buttons: Vec<(usize, HWND)>,
    fonts: [HFONT; 3],
    icon: HICON,
    pair_from: Option<Instant>,
    note: String,
    installed: bool,
    boot_on: bool,
    listening: bool,
    taskbar: u32,
}

thread_local!(static UI: RefCell<Option<Ui>> = const { RefCell::new(None) });

fn with<R>(f: impl FnOnce(&mut Ui) -> R) -> Option<R> {
    UI.with(|u| u.try_borrow_mut().ok()?.as_mut().map(f))
}

fn color(c: u32) -> COLORREF {
    COLORREF((c & 0xff) << 16 | c & 0xff00 | c >> 16)
}

fn px(h: HWND, v: i32) -> i32 {
    v * unsafe { GetDpiForWindow(h) } as i32 / 96
}

pub fn run(app: Arc<App>, quiet: bool) -> windows::core::Result<()> {
    unsafe {
        let inst: HINSTANCE = GetModuleHandleW(None)?.into();
        let icon = load_icon(inst, SM_CXSMICON);
        let class = WNDCLASSEXW {
            cbSize: size_of::<WNDCLASSEXW>() as u32,
            lpfnWndProc: Some(proc),
            hInstance: inst,
            hCursor: LoadCursorW(None, IDC_ARROW)?,
            hbrBackground: CreateSolidBrush(color(BG)),
            hIcon: load_icon(inst, SM_CXICON),
            hIconSm: icon,
            lpszClassName: CLASS,
            ..Default::default()
        };
        RegisterClassExW(&class);
        let style = WS_OVERLAPPED | WS_CAPTION | WS_SYSMENU | WS_MINIMIZEBOX | WS_CLIPCHILDREN;
        let dpi = GetDpiForSystem();
        let mut r = RECT { left: 0, top: 0, right: W * dpi as i32 / 96, bottom: H * dpi as i32 / 96 };
        AdjustWindowRectExForDpi(&mut r, style, false, WINDOW_EX_STYLE(0), dpi)?;
        let (cw, ch) = (r.right - r.left, r.bottom - r.top);
        let (x, y) = ((GetSystemMetrics(SM_CXSCREEN) - cw) / 2, (GetSystemMetrics(SM_CYSCREEN) - ch) / 2);
        let h = CreateWindowExW(WINDOW_EX_STYLE(0), CLASS, w!("Red Deck"), style, x, y, cw, ch, None, None, Some(inst), None)?;
        let dark = BOOL(1);
        let _ = DwmSetWindowAttribute(h, DWMWA_USE_IMMERSIVE_DARK_MODE, &dark as *const _ as _, 4);
        let mut buttons = vec![];
        for id in BUTTONS {
            let s = WS_CHILD | WS_TABSTOP | WINDOW_STYLE(BS_OWNERDRAW as u32);
            let b = CreateWindowExW(WINDOW_EX_STYLE(0), w!("BUTTON"), w!(""), s, 0, 0, 0, 0, Some(h), Some(HMENU(id as _)), Some(inst), None)?;
            buttons.push((id, b));
        }
        let u = Ui {
            app,
            buttons,
            fonts: Default::default(),
            icon,
            pair_from: None,
            note: String::new(),
            installed: setup::is_installed(),
            boot_on: system::starts_with_windows(),
            listening: false,
            taskbar: RegisterWindowMessageW(w!("TaskbarCreated")),
        };
        UI.with(|c| *c.borrow_mut() = Some(u));
        WINDOW.store(h.0 as isize, SeqCst);
        fonts(h);
        tray(h, true);
        update(h);
        // Asking about the firewall takes a moment, so it does not hold up the window.
        std::thread::spawn(|| {
            if system::wifi_allowed() {
                post(LISTEN);
            }
        });
        if !quiet {
            let _ = ShowWindow(h, SW_SHOW);
        }
        let mut m = MSG::default();
        while GetMessageW(&mut m, None, 0, 0).as_bool() {
            if !IsDialogMessageW(h, &m).as_bool() {
                let _ = TranslateMessage(&m);
                DispatchMessageW(&m);
            }
        }
        Ok(())
    }
}

fn fonts(h: HWND) {
    let make = |size: i32, weight: i32| unsafe {
        CreateFontW(
            -px(h, size), 0, 0, 0, weight, 0, 0, 0, DEFAULT_CHARSET, OUT_DEFAULT_PRECIS, CLIP_DEFAULT_PRECIS,
            CLEARTYPE_QUALITY, 0, w!("Segoe UI"),
        )
    };
    let new = [make(26, 600), make(16, 400), make(15, 600)];
    with(|u| {
        for f in std::mem::replace(&mut u.fonts, new) {
            unsafe {
                let _ = DeleteObject(f.into());
            }
        }
    });
}

fn label(u: &Ui, id: usize) -> &'static str {
    match id {
        PAIR if u.pair_from.is_some() => "Stop pairing",
        PAIR => "Pair a phone",
        WIFI => "Allow on Wi-Fi",
        FILMS => "Film folder",
        TILES => "Shortcuts",
        REMOTE if u.app.hand.on.load(SeqCst) => "Magic remote: on",
        REMOTE => "Magic remote: off",
        BOOT if !u.installed => "Install on this PC",
        BOOT if u.boot_on => "Starts with Windows",
        BOOT => "Start with Windows",
        FORGET => "Forget phones",
        _ => "Quit",
    }
}

/// Puts the buttons that make sense now in two columns at the bottom.
fn update(h: HWND) {
    let Some(list) = with(|u| {
        if u.pair_from.is_some() && !u.app.pairing.lock().unwrap().as_ref().is_some_and(|p| p.alive()) {
            u.pair_from = None;
            *u.app.pairing.lock().unwrap() = None;
            unsafe {
                let _ = KillTimer(Some(h), 1);
            }
        }
        let open = u.app.open.load(SeqCst);
        let phones = !u.app.store.lock().unwrap().phones.is_empty();
        u.buttons
            .iter()
            .map(|(id, b)| {
                // Beside the QR picture stands only what belongs to pairing.
                let fits = u.pair_from.is_none() || matches!(*id, PAIR | WIFI | QUIT);
                (*b, label(u, *id), fits && (*id != WIFI || !open) && (*id != FORGET || phones))
            })
            .collect::<Vec<_>>()
    }) else {
        return;
    };
    let (gap, high) = (8, 44);
    let shown = list.iter().filter(|b| b.2).count() as i32;
    let rows = (shown + 1) / 2;
    let wide_one = shown % 2 == 1; // an odd count gives the first button the whole row
    let mut n = if wide_one { -1 } else { 0 };
    for (b, text, show) in list {
        unsafe {
            if show {
                let (col, row, w) = if n < 0 { (0, 0, W - 40) } else { (n % 2, n / 2 + wide_one as i32, (W - 40 - gap) / 2) };
                let (x, y) = (20 + col * (w + gap), H - 20 - (rows - row) * (high + gap) + gap);
                let _ = SetWindowTextW(b, PCWSTR(wide(text).as_ptr()));
                let _ = SetWindowPos(b, None, px(h, x), px(h, y), px(h, w), px(h, high), SWP_NOZORDER | SWP_NOACTIVATE);
                n += 1;
            }
            let _ = ShowWindow(b, if show { SW_SHOWNA } else { SW_HIDE });
        }
    }
    unsafe {
        let _ = RedrawWindow(Some(h), None, None, RDW_INVALIDATE | RDW_ALLCHILDREN | RDW_ERASE);
    }
}

fn text(dc: HDC, f: HFONT, c: u32, s: &str, r: RECT, how: DRAW_TEXT_FORMAT) -> i32 {
    unsafe {
        SelectObject(dc, f.into());
        SetTextColor(dc, color(c));
        SetBkMode(dc, TRANSPARENT);
        let mut r = r;
        DrawTextW(dc, &mut s.encode_utf16().collect::<Vec<_>>(), &mut r, how | DT_NOPREFIX)
    }
}

fn fill(dc: HDC, r: RECT, c: u32) {
    unsafe {
        let b = CreateSolidBrush(color(c));
        FillRect(dc, &r, b);
        let _ = DeleteObject(b.into());
    }
}

fn paint(h: HWND) {
    unsafe {
        let mut ps = PAINTSTRUCT::default();
        let dc = BeginPaint(h, &mut ps);
        with(|u| {
            let area = |x: i32, y: i32, w: i32, hh: i32| RECT { left: px(h, x), top: px(h, y), right: px(h, x + w), bottom: px(h, y + hh) };
            let [big, small, _] = u.fonts;
            text(dc, big, INK, "Red Deck", area(20, 16, W - 40, 36), DT_LEFT | DT_SINGLELINE);
            let names: Vec<String> = u.app.clients.lock().unwrap().iter().map(|c| c.name.clone()).collect();
            let phones = u.app.store.lock().unwrap().phones.len();
            let status = if !names.is_empty() {
                format!("Connected: {}", names.join(", "))
            } else if phones > 0 {
                "Waiting for your phone".into()
            } else {
                "No phone paired yet".into()
            };
            text(dc, small, DIM, &status, area(20, 54, W - 40, 24), DT_LEFT | DT_SINGLELINE | DT_END_ELLIPSIS);
            let pair = if u.pair_from.is_some() { net::pair_text(&u.app) } else { None };
            let code = pair.and_then(|t| qrcodegen::QrCode::encode_text(&t, qrcodegen::QrCodeEcc::Low).ok());
            let wrap = DT_LEFT | DT_WORDBREAK;
            if let Some(q) = code {
                let n = q.size() + 8; // four white squares on each side, as the standard asks
                let one = (px(h, 364) / n).max(1);
                let (left, top) = ((px(h, W) - one * n) / 2, px(h, 86));
                let whole = ps.rcPaint.top < px(h, COUNT);
                if whole {
                    fill(dc, RECT { left, top, right: left + one * n, bottom: top + one * n }, 0xffffff);
                }
                for y in 0..if whole { q.size() } else { 0 } {
                    let mut x = 0;
                    while x < q.size() {
                        let from = x;
                        while x < q.size() && q.get_module(x, y) {
                            x += 1;
                        }
                        if x > from {
                            let (l, t) = (left + (from + 4) * one, top + (y + 4) * one);
                            fill(dc, RECT { left: l, top: t, right: l + (x - from) * one, bottom: t + one }, 0);
                        }
                        x += 1;
                    }
                }
                let s = PAIR_TIME.saturating_sub(u.pair_from.map(|t| t.elapsed()).unwrap_or_default()).as_secs();
                let (t, c) = if u.app.open.load(SeqCst) {
                    (format!("Scan this with Red Deck on the phone ({s} s)"), INK)
                } else {
                    (format!("First press \"Allow on Wi-Fi\" below ({s} s)"), HOT)
                };
                text(dc, small, c, &t, area(20, COUNT, W - 40, 24), DT_CENTER | DT_SINGLELINE);
            } else {
                let mut tips = vec![];
                if !u.note.is_empty() {
                    tips.push(u.note.clone());
                }
                if !u.app.open.load(SeqCst) {
                    tips.push("Wi-Fi is off for Red Deck, so only a USB cable works. \"Allow on Wi-Fi\" adds a firewall rule for this program and devices on the same network.".into());
                }
                let films = u.app.store.lock().unwrap().films.clone().map(Into::into).or_else(films::default_folder);
                tips.push(match films {
                    Some(f) => format!("Films shown on the phone: {}", f.display()),
                    None => "Choose a film folder to play films from the phone.".into(),
                });
                let mut y = 100;
                for t in tips {
                    let r = area(20, y, W - 40, 200);
                    let high = text(dc, small, INK, &t, r, wrap);
                    y += high * 96 / GetDpiForWindow(h) as i32 + 14;
                }
            }
        });
        let _ = EndPaint(h, &ps);
    }
}

fn draw_button(d: &DRAWITEMSTRUCT) {
    with(|u| unsafe {
        let hot = d.CtlID as usize == PAIR;
        let down = d.itemState.0 & ODS_SELECTED.0 != 0;
        fill(d.hDC, d.rcItem, BG);
        let b = CreateSolidBrush(color(if hot { HOT } else if down { DOWN } else { KEY }));
        let edge = d.itemState.0 & ODS_FOCUS.0 != 0;
        let pen = CreatePen(PS_SOLID, 2, color(if edge { INK } else if hot { HOT } else if down { DOWN } else { KEY }));
        let (ob, op) = (SelectObject(d.hDC, b.into()), SelectObject(d.hDC, pen.into()));
        let (r, k) = (d.rcItem, (d.rcItem.bottom - d.rcItem.top) / 2);
        let _ = RoundRect(d.hDC, r.left + 1, r.top + 1, r.right, r.bottom, k, k);
        SelectObject(d.hDC, ob);
        SelectObject(d.hDC, op);
        let _ = DeleteObject(b.into());
        let _ = DeleteObject(pen.into());
        let c = if hot { HOT_INK } else { INK };
        text(d.hDC, u.fonts[2], c, label(u, d.CtlID as usize), r, DT_CENTER | DT_VCENTER | DT_SINGLELINE);
    });
}

/// Whether the remote is allowed is part of what a phone knows about this PC.
fn tell_phones(u: &Ui) {
    for c in u.app.clients.lock().unwrap().iter() {
        let _ = u.app.desk.send(desk::Msg::Look(c.clone(), String::new()));
    }
}

fn click(h: HWND, id: usize) {
    match id {
        PAIR => {
            with(|u| {
                let stop = u.pair_from.is_some();
                *u.app.pairing.lock().unwrap() = if stop { None } else { Some(Pairing::new()) };
                u.pair_from = if stop { None } else { Some(Instant::now()) };
                u.note.clear();
                unsafe {
                    if stop {
                        let _ = KillTimer(Some(h), 1);
                    } else {
                        SetTimer(Some(h), 1, 1000, None);
                    }
                }
            });
        }
        WIFI => {
            std::thread::spawn(|| {
                if system::allow_wifi() {
                    post(LISTEN);
                }
            });
        }
        FILMS => {
            if let Some(f) = system::pick_folder(h) {
                with(|u| {
                    let done = u.app.store.lock().unwrap().set_films(f);
                    u.note = done.err().map(|e| format!("The folder could not be saved: {e}")).unwrap_or_default();
                    for c in u.app.clients.lock().unwrap().iter() {
                        let _ = u.app.films.send(films::Msg::List(films::Who::Phone(c.clone())));
                    }
                });
            }
        }
        TILES => {
            with(|u| {
                let pad = std::env::var("SystemRoot").unwrap_or("C:\\Windows".into()) + "\\System32\\notepad.exe";
                let open = tiles::ready_file(&u.app.dir).and_then(|f| std::process::Command::new(pad).arg(f).spawn());
                u.note = open.err().map(|e| format!("The shortcuts could not be opened: {e}")).unwrap_or_default();
            });
        }
        REMOTE => {
            with(|u| {
                let on = !u.app.hand.on.load(SeqCst);
                let done = u.app.store.lock().unwrap().set_remote(on);
                u.app.hand.allow(on);
                u.note = match done {
                    Err(e) => format!("That could not be saved: {e}"),
                    Ok(()) if on => "Your paired phones can now move the pointer and click anything on this PC. Press again to stop that.".into(),
                    Ok(()) => String::new(),
                };
                tell_phones(u);
            });
        }
        BOOT => {
            with(|u| {
                let me = std::env::current_exe();
                if !u.installed {
                    // The installer closes this window and opens the installed program.
                    if let Err(e) = me.and_then(|m| std::process::Command::new(m).arg("--install").spawn()) {
                        u.note = format!("The installer did not start: {e}");
                    }
                    return;
                }
                system::start_with_windows(me.ok().as_deref().filter(|_| !u.boot_on));
                u.boot_on = system::starts_with_windows();
            });
        }
        FORGET => {
            with(|u| {
                if let Err(e) = u.app.store.lock().unwrap().forget_all() {
                    u.note = format!("The phones could not be removed: {e}");
                }
                u.app.hand.allow(false);
                for c in u.app.clients.lock().unwrap().iter() {
                    c.close();
                }
            });
        }
        QUIT => unsafe {
            let _ = DestroyWindow(h);
            return;
        },
        _ => return,
    }
    update(h);
}

/// Opens the Wi-Fi side once the firewall rule is there.
fn listen(h: HWND) {
    with(|u| {
        if u.listening {
            return;
        }
        match net::listen(u.app.clone(), std::net::Ipv4Addr::UNSPECIFIED, u.app.port) {
            Ok(()) => {
                u.listening = true;
                u.app.open.store(true, SeqCst);
                let _ = net::answer_searches(u.app.clone()); // without it the phone needs a fixed address
            }
            Err(e) => u.note = format!("Another program uses Red Deck's port: {e}"),
        }
    });
    update(h);
}

fn show(h: HWND) {
    unsafe {
        let _ = ShowWindow(h, SW_SHOW);
        let _ = ShowWindow(h, SW_RESTORE);
        let _ = SetForegroundWindow(h);
        if let Some(Some(b)) = with(|u| u.buttons.first().map(|b| b.1)) {
            let _ = SetFocus(Some(b));
        }
    }
}

fn tray(h: HWND, add: bool) {
    let icon = with(|u| u.icon).unwrap_or_default();
    let mut d = NOTIFYICONDATAW {
        cbSize: size_of::<NOTIFYICONDATAW>() as u32,
        hWnd: h,
        uID: 1,
        uFlags: NIF_ICON | NIF_MESSAGE | NIF_TIP,
        uCallbackMessage: TRAY,
        hIcon: icon,
        ..Default::default()
    };
    for (a, b) in d.szTip.iter_mut().zip("Red Deck".encode_utf16()) {
        *a = b;
    }
    unsafe {
        let _ = Shell_NotifyIconW(if add { NIM_ADD } else { NIM_DELETE }, &d);
    }
}

extern "system" fn proc(h: HWND, m: u32, wp: WPARAM, lp: LPARAM) -> LRESULT {
    unsafe {
        match m {
            WM_PAINT => paint(h),
            WM_DRAWITEM => draw_button(&*(lp.0 as *const DRAWITEMSTRUCT)),
            WM_COMMAND if (wp.0 >> 16) as u32 == BN_CLICKED => click(h, wp.0 & 0xffff),
            REFRESH => update(h),
            WM_TIMER => {
                let on = with(|u| u.app.pairing.lock().unwrap().as_ref().is_some_and(|p| p.alive())).unwrap_or(false);
                if on {
                    let r = RECT { left: 0, top: px(h, COUNT), right: px(h, W), bottom: px(h, COUNT + 24) };
                    let _ = InvalidateRect(Some(h), Some(&r), true);
                } else {
                    update(h);
                }
            }
            LISTEN => listen(h),
            SHOW => show(h),
            TRAY if matches!(lp.0 as u32, WM_LBUTTONUP | WM_RBUTTONUP) => show(h),
            WM_DPICHANGED => {
                fonts(h);
                let r = &*(lp.0 as *const RECT);
                let _ = SetWindowPos(h, None, r.left, r.top, r.right - r.left, r.bottom - r.top, SWP_NOZORDER | SWP_NOACTIVATE);
                update(h);
            }
            WM_CLOSE => {
                let _ = ShowWindow(h, SW_HIDE);
            }
            WM_DESTROY => {
                tray(h, false);
                WINDOW.store(0, SeqCst);
                PostQuitMessage(0);
            }
            _ if with(|u| u.taskbar == m && m != 0).unwrap_or(false) => tray(h, true),
            _ => return DefWindowProcW(h, m, wp, lp),
        }
        LRESULT(0)
    }
}

/// The icon in this program file, see build.rs.
fn load_icon(inst: HINSTANCE, size: SYSTEM_METRICS_INDEX) -> HICON {
    unsafe {
        let n = GetSystemMetrics(size);
        LoadImageW(Some(inst), PCWSTR(1 as _), IMAGE_ICON, n, n, LR_SHARED).map(|i| HICON(i.0)).unwrap_or_default()
    }
}
