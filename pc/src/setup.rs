//! Puts Red Deck on this PC, for this Windows account only, and takes it off again.
//! `RedDeck.exe --install` also updates an installed one; `--uninstall` is what Windows' list of apps calls.
use crate::util::wide;
use crate::{system, ui, vlc};
use std::os::windows::process::CommandExt;
use std::path::{Path, PathBuf};
use std::process::Command;
use windows::Win32::Foundation::{CloseHandle, ERROR_SUCCESS, LPARAM, WAIT_OBJECT_0, WPARAM};
use windows::Win32::System::Com::{
    CLSCTX_INPROC_SERVER, COINIT_APARTMENTTHREADED, CoCreateInstance, CoInitializeEx, IPersistFile,
};
use windows::Win32::System::Registry::{
    HKEY_CURRENT_USER, REG_DWORD, REG_SZ, RRF_RT_REG_SZ, RegDeleteTreeW, RegGetValueW, RegSetKeyValueW,
};
use windows::Win32::System::Threading::{CREATE_NO_WINDOW, OpenProcess, PROCESS_SYNCHRONIZE, WaitForSingleObject};
use windows::Win32::UI::Shell::{IShellLinkW, ShellLink};
use windows::Win32::UI::WindowsAndMessaging::*;
use windows::core::{Interface, PCWSTR, w};

const KEY: PCWSTR = w!("Software\\Microsoft\\Windows\\CurrentVersion\\Uninstall\\Red Deck");

fn folder(var: &str) -> Result<PathBuf, String> {
    let p = std::env::var_os(var).map(PathBuf::from).filter(|p| p.is_absolute());
    p.ok_or_else(|| format!("Windows did not name the folder {var}."))
}

fn home() -> Result<PathBuf, String> {
    Ok(folder("LOCALAPPDATA")?.join("Programs").join("Red Deck"))
}

fn start_menu() -> Result<PathBuf, String> {
    Ok(folder("APPDATA")?.join("Microsoft\\Windows\\Start Menu\\Programs\\Red Deck.lnk"))
}

fn same(a: &Path, b: &Path) -> bool {
    a.to_string_lossy().eq_ignore_ascii_case(&b.to_string_lossy())
}

/// Whether this is the installed program and not a copy somewhere else.
pub fn is_installed() -> bool {
    home().is_ok_and(|h| std::env::current_exe().is_ok_and(|e| same(&e, &h.join("RedDeck.exe"))))
}

/// Closes a running Red Deck the way its Quit button does, and waits until its file is free.
fn close_running() -> Result<(), String> {
    unsafe {
        let Ok(h) = FindWindowW(ui::CLASS, None) else { return Ok(()) };
        let mut id = 0;
        GetWindowThreadProcessId(h, Some(&mut id));
        let p = OpenProcess(PROCESS_SYNCHRONIZE, false, id).map_err(|e| e.to_string())?;
        let _ = PostMessageW(Some(h), WM_COMMAND, WPARAM(ui::QUIT), LPARAM(0));
        let gone = WaitForSingleObject(p, 10_000) == WAIT_OBJECT_0;
        let _ = CloseHandle(p);
        gone.then_some(()).ok_or("The running Red Deck did not close.".into())
    }
}

fn set_text(name: PCWSTR, v: &str) -> Result<(), String> {
    let v = wide(v);
    unsafe { RegSetKeyValueW(HKEY_CURRENT_USER, KEY, name, REG_SZ.0, Some(v.as_ptr() as _), v.len() as u32 * 2) }
        .ok()
        .map_err(|e| e.to_string())
}

fn set_number(name: PCWSTR, v: u32) -> Result<(), String> {
    unsafe { RegSetKeyValueW(HKEY_CURRENT_USER, KEY, name, REG_DWORD.0, Some(&v as *const u32 as _), 4) }
        .ok()
        .map_err(|e| e.to_string())
}

fn make_link(at: &Path, exe: &Path) -> windows::core::Result<()> {
    unsafe {
        let _ = CoInitializeEx(None, COINIT_APARTMENTTHREADED);
        let l: IShellLinkW = CoCreateInstance(&ShellLink, None, CLSCTX_INPROC_SERVER)?;
        l.SetPath(PCWSTR(wide(&exe.to_string_lossy()).as_ptr()))?;
        l.SetDescription(w!("Your phone as a control deck for this PC"))?;
        l.cast::<IPersistFile>()?.Save(PCWSTR(wide(&at.to_string_lossy()).as_ptr()), true)
    }
}

/// Installs or updates, then starts the installed program with the other arguments of this one.
pub fn install() -> Result<(), String> {
    let (me, home) = (std::env::current_exe().map_err(|e| e.to_string())?, home()?);
    let (exe, new, link) = (home.join("RedDeck.exe"), home.join("RedDeck.new"), start_menu()?);
    let say = |what: &'static str| move |e: std::io::Error| format!("{what}\n{e}");
    std::fs::create_dir_all(&home).map_err(say("The folder could not be made."))?;
    let first = unsafe { RegGetValueW(HKEY_CURRENT_USER, KEY, w!("DisplayName"), RRF_RT_REG_SZ, None, None, None) != ERROR_SUCCESS };
    let moves = !same(&me, &exe);
    if moves {
        std::fs::copy(&me, &new).map_err(say("The program could not be copied."))?;
    }
    // Who allowed Wi-Fi before gets the rule moved to the new place; anyone else is asked by the button in the window.
    if system::has_rule() && !system::allowed(&exe) {
        system::allow(&exe);
    }
    close_running()?;
    if moves {
        std::fs::rename(&new, &exe).map_err(say("The program could not be replaced."))?;
    }
    if let Some(d) = link.parent() {
        std::fs::create_dir_all(d).map_err(say("The Start menu could not be reached."))?;
    }
    make_link(&link, &exe).map_err(|e| format!("The Start menu entry could not be made.\n{e}"))?;
    let path = exe.display().to_string();
    set_text(w!("DisplayName"), "Red Deck")?;
    set_text(w!("DisplayVersion"), env!("CARGO_PKG_VERSION"))?;
    set_text(w!("Publisher"), "Rsevora")?;
    set_text(w!("DisplayIcon"), &path)?;
    set_text(w!("InstallLocation"), &home.display().to_string())?;
    set_text(w!("UninstallString"), &format!("\"{path}\" --uninstall"))?;
    set_text(w!("QuietUninstallString"), &format!("\"{path}\" --uninstall --quiet"))?;
    set_number(w!("EstimatedSize"), std::fs::metadata(&exe).map_or(0, |m| m.len() as u32 / 1024))?;
    set_number(w!("NoModify"), 1)?;
    set_number(w!("NoRepair"), 1)?;
    // An update leaves this the way the user set it.
    if first || system::starts_with_windows() {
        system::start_with_windows(Some(&exe));
    }
    let rest = std::env::args().skip(1).filter(|a| a != "--install");
    Command::new(&exe).args(rest).current_dir(&home).spawn().map_err(say("The installed program did not start."))?;
    Ok(())
}

/// Takes everything away that Red Deck put on this PC. Nothing else in its folders is touched.
pub fn uninstall(quiet: bool) -> Result<(), String> {
    let ask = w!("Remove Red Deck from this PC?\n\nPaired phones, your shortcuts, the film pictures it made and the sign-ins of TV mode are deleted. Your films stay.");
    if !quiet && unsafe { MessageBoxW(None, ask, w!("Red Deck"), MB_YESNO | MB_ICONQUESTION | MB_DEFBUTTON2) } != IDYES {
        return Ok(());
    }
    let (home, data) = (home()?, folder("LOCALAPPDATA")?.join("Red Deck"));
    close_running()?;
    system::start_with_windows(None);
    let _ = std::fs::remove_file(start_menu()?);
    vlc::undo_link();
    if system::has_rule() {
        system::remove_rule();
    }
    for d in ["pictures", "shortcuts"] {
        let _ = std::fs::remove_dir_all(data.join(d));
    }
    // The browser part of TV mode lets go of its files a moment after the program ended.
    for _ in 0..30 {
        if std::fs::remove_dir_all(data.join("tv")).is_ok() || !data.join("tv").exists() {
            break;
        }
        std::thread::sleep(std::time::Duration::from_millis(200));
    }
    for f in ["red-deck.dat", "shortcuts.txt"] {
        let _ = std::fs::remove_file(data.join(f));
    }
    let _ = std::fs::remove_dir(&data); // only when it is empty
    unsafe {
        let _ = RegDeleteTreeW(HKEY_CURRENT_USER, KEY);
    }
    // A running program cannot delete its own file, so Windows does it a moment later. The folder's name is
    // handed over apart from the command, so nothing in it can be taken for a command.
    let cmd = std::env::var("SystemRoot").unwrap_or("C:\\Windows".into()) + "\\System32\\cmd.exe";
    let _ = Command::new(cmd)
        .raw_arg("/d /c ping -n 3 127.0.0.1 >nul & del /q \"%RED_DECK%\\RedDeck.exe\" \"%RED_DECK%\\RedDeck.new\" & rd \"%RED_DECK%\"")
        .env("RED_DECK", &home)
        .current_dir(std::env::temp_dir())
        .creation_flags(CREATE_NO_WINDOW.0)
        .spawn();
    Ok(())
}
