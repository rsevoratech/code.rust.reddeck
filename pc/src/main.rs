//! Red Deck, PC side: lets a paired phone control what plays here.
#![windows_subsystem = "windows"]
mod audio;
mod desk;
mod films;
mod hub;
mod media;
mod net;
mod store;
mod system;
mod ui;
mod util;
mod vlc;

use std::path::PathBuf;
use std::sync::atomic::{AtomicBool, AtomicUsize};
use std::sync::{Arc, Mutex};
use windows::Win32::Foundation::{ERROR_ALREADY_EXISTS, GetLastError};
use windows::Win32::System::Threading::CreateMutexW;
use windows::Win32::UI::HiDpi::{DPI_AWARENESS_CONTEXT_PER_MONITOR_AWARE_V2, SetProcessDpiAwarenessContext};
use windows::Win32::UI::WindowsAndMessaging::{FindWindowW, MB_ICONERROR, MB_OK, MessageBoxW, PostMessageW};
use windows::core::{PCWSTR, w};

const PORT: u16 = 47811;

/// A setting for tests, which only exists in test builds.
fn test_arg(name: &str) -> Option<String> {
    if !cfg!(debug_assertions) {
        return None;
    }
    let mut a = std::env::args().skip_while(|a| a != name);
    a.next()?;
    a.next()
}

fn stop(why: &str) -> ! {
    unsafe {
        MessageBoxW(None, PCWSTR(util::wide(why).as_ptr()), w!("Red Deck"), MB_OK | MB_ICONERROR);
    }
    std::process::exit(1)
}

fn main() {
    unsafe {
        let _ = SetProcessDpiAwarenessContext(DPI_AWARENESS_CONTEXT_PER_MONITOR_AWARE_V2);
    }
    let port = test_arg("--port").and_then(|p| p.parse().ok()).unwrap_or(PORT);
    let quiet = std::env::args().any(|a| a == "--quiet");
    let name = util::wide(&format!("Local\\RedDeck-{port}"));
    let _one = unsafe {
        let m = CreateMutexW(None, false, PCWSTR(name.as_ptr()));
        if GetLastError() == ERROR_ALREADY_EXISTS {
            if let (false, Ok(h)) = (quiet, FindWindowW(ui::CLASS, None)) {
                let _ = PostMessageW(Some(h), ui::SHOW, Default::default(), Default::default());
            }
            return;
        }
        m
    };
    let dir = test_arg("--dir")
        .map(PathBuf::from)
        .or_else(|| Some(PathBuf::from(std::env::var_os("LOCALAPPDATA")?).join("Red Deck")))
        .unwrap_or_else(|| stop("Windows did not name a folder for settings."));
    if let Some(f) = test_arg("--vlcrc") {
        let _ = vlc::OTHER_FILE.set(f.into());
    }
    let store = store::Store::open(&dir).unwrap_or_else(|e| stop(&format!("Red Deck could not read its settings.\n{e}")));
    let (tx, rx) = std::sync::mpsc::channel();
    let (films_tx, films_rx) = std::sync::mpsc::channel();
    let (desk_tx, desk_rx) = std::sync::mpsc::channel();
    let app = Arc::new(net::App {
        store: Mutex::new(store),
        pairing: Mutex::new(None),
        clients: Mutex::new(vec![]),
        hub: tx,
        films: films_tx,
        desk: desk_tx,
        playing: AtomicBool::new(false),
        shelf: Mutex::new(vec![]),
        port,
        open: AtomicBool::new(false),
        waiting: AtomicUsize::new(0),
        changed: Box::new(ui::refresh),
    });
    if let Some(f) = test_arg("--pair-file") {
        *app.pairing.lock().unwrap() = Some(store::Pairing::new());
        let _ = std::fs::write(f, net::pair_text(&app).unwrap_or_default());
    }
    // This door is for a phone on a USB cable. It is only reachable from this PC itself.
    if let Err(e) = net::listen(app.clone(), std::net::Ipv4Addr::LOCALHOST, port + 1) {
        stop(&format!("Another program uses Red Deck's port.\n{e}"));
    }
    if let Some(f) = test_arg("--films") {
        app.store.lock().unwrap().films = Some(f);
    }
    let a = app.clone();
    std::thread::spawn(move || hub::run(a, rx));
    let a = app.clone();
    std::thread::spawn(move || films::run(a, dir, films_rx));
    let (a, pins) = (app.clone(), test_arg("--pins").map(PathBuf::from).or_else(desk::default_pins));
    std::thread::spawn(move || desk::run(a, pins, desk_rx));
    vlc::ensure_link();
    if let Err(e) = ui::run(app, quiet) {
        stop(&format!("The window could not be opened.\n{e}"));
    }
}
