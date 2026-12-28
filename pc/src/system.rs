//! The two things that touch Windows settings: the firewall rule, only after a click, and starting with Windows. And
//! locking the PC; there is no way to unlock it from here.
use crate::util::wide;
use std::os::windows::process::CommandExt;
use std::path::{Path, PathBuf};
use windows::Win32::Foundation::{CloseHandle, ERROR_SUCCESS};
use windows::Win32::System::Registry::{
    HKEY_CURRENT_USER, REG_SZ, RRF_RT_REG_SZ, RegDeleteKeyValueW, RegGetValueW, RegSetKeyValueW,
};
use windows::Win32::System::Threading::{CREATE_NO_WINDOW, INFINITE, WaitForSingleObject};
use windows::Win32::UI::Shell::{SEE_MASK_NOCLOSEPROCESS, SHELLEXECUTEINFOW, ShellExecuteExW};
use windows::Win32::UI::WindowsAndMessaging::SW_HIDE;
use windows::core::{PCWSTR, w};

fn exe() -> PathBuf {
    std::env::current_exe().unwrap_or_default()
}

fn netsh() -> String {
    std::env::var("SystemRoot").unwrap_or("C:\\Windows".into()) + "\\System32\\netsh.exe"
}

/// The firewall's own words about the rules with our name, in small letters.
fn rules() -> String {
    if crate::test_arg("--firewall").is_some() {
        return String::new(); // the installer's test leaves the firewall alone
    }
    let out = std::process::Command::new(netsh())
        .args(["advfirewall", "firewall", "show", "rule", "name=Red Deck", "verbose"])
        .creation_flags(CREATE_NO_WINDOW.0)
        .output();
    out.map(|o| String::from_utf8_lossy(&o.stdout).to_lowercase()).unwrap_or_default()
}

/// Whether there is a rule of ours, for any place of the program.
pub fn has_rule() -> bool {
    rules().contains("reddeck.exe")
}

/// Whether the rule for exactly this program file exists.
pub fn allowed(file: &Path) -> bool {
    let end = format!(" {}", file.display()).to_lowercase();
    rules().lines().any(|l| l.trim_end().ends_with(&end))
}

pub fn wifi_allowed() -> bool {
    allowed(&exe())
}

pub fn allow_wifi() -> bool {
    allow(&exe())
}

/// Asks for administrator approval and runs Windows' own firewall tool.
fn firewall(args: &str) {
    let (file, args) = (wide(&netsh()), wide(&format!("advfirewall firewall {args}")));
    let mut i = SHELLEXECUTEINFOW {
        cbSize: size_of::<SHELLEXECUTEINFOW>() as u32,
        fMask: SEE_MASK_NOCLOSEPROCESS,
        lpVerb: w!("runas"),
        lpFile: PCWSTR(file.as_ptr()),
        lpParameters: PCWSTR(args.as_ptr()),
        nShow: SW_HIDE.0,
        ..Default::default()
    };
    unsafe {
        if ShellExecuteExW(&mut i).is_ok() {
            WaitForSingleObject(i.hProcess, INFINITE);
            let _ = CloseHandle(i.hProcess);
        }
    }
}

/// Lets devices on the same network reach this program file only. A rule for another place is moved, so none is
/// left over.
pub fn allow(file: &Path) -> bool {
    let what = format!("dir=in action=allow program=\"{}\" remoteip=localsubnet profile=any", file.display());
    let how = if has_rule() { "set rule name=\"Red Deck\" new" } else { "add rule name=\"Red Deck\"" };
    firewall(&format!("{how} {what}"));
    allowed(file)
}

pub fn remove_rule() {
    firewall("delete rule name=\"Red Deck\"");
}

const RUN: PCWSTR = w!("Software\\Microsoft\\Windows\\CurrentVersion\\Run");

pub fn starts_with_windows() -> bool {
    unsafe { RegGetValueW(HKEY_CURRENT_USER, RUN, w!("Red Deck"), RRF_RT_REG_SZ, None, None, None) == ERROR_SUCCESS }
}

/// Starts this program file with Windows, or none.
pub fn start_with_windows(file: Option<&Path>) {
    unsafe {
        if let Some(f) = file {
            let v = wide(&format!("\"{}\" --quiet", f.display()));
            let _ = RegSetKeyValueW(HKEY_CURRENT_USER, RUN, w!("Red Deck"), REG_SZ.0, Some(v.as_ptr() as _), v.len() as u32 * 2);
        } else {
            let _ = RegDeleteKeyValueW(HKEY_CURRENT_USER, RUN, w!("Red Deck"));
        }
    }
}

/// The same as Windows and L. The hub then pauses what plays; it can still be controlled.
pub fn lock() -> bool {
    if let Some(f) = crate::test_arg("--hand") {
        use std::io::Write;
        return std::fs::OpenOptions::new().create(true).append(true).open(f).and_then(|mut f| writeln!(f, "Lock")).is_ok();
    }
    unsafe { windows::Win32::System::Shutdown::LockWorkStation() }.is_ok()
}

/// Lets the user choose a folder.
pub fn pick_folder(owner: windows::Win32::Foundation::HWND) -> Option<String> {
    use windows::Win32::System::Com::*;
    use windows::Win32::UI::Shell::{FOS_FORCEFILESYSTEM, FOS_PICKFOLDERS, FileOpenDialog, IFileOpenDialog, SIGDN_FILESYSPATH};
    unsafe {
        let _ = CoInitializeEx(None, COINIT_APARTMENTTHREADED);
        let d: IFileOpenDialog = CoCreateInstance(&FileOpenDialog, None, CLSCTX_ALL).ok()?;
        d.SetOptions(d.GetOptions().ok()? | FOS_PICKFOLDERS | FOS_FORCEFILESYSTEM).ok()?;
        d.Show(Some(owner)).ok()?;
        let name = d.GetResult().ok()?.GetDisplayName(SIGDN_FILESYSPATH).ok()?;
        let s = name.to_string().ok();
        CoTaskMemFree(Some(name.0 as _));
        s
    }
}
