//! The two things that touch Windows settings, each only after a click: the firewall rule and
//! starting with Windows.
use crate::util::wide;
use std::os::windows::process::CommandExt;
use windows::Win32::Foundation::{CloseHandle, ERROR_SUCCESS};
use windows::Win32::System::Registry::{
    HKEY_CURRENT_USER, REG_SZ, RRF_RT_REG_SZ, RegDeleteKeyValueW, RegGetValueW, RegSetKeyValueW,
};
use windows::Win32::System::Threading::{CREATE_NO_WINDOW, INFINITE, WaitForSingleObject};
use windows::Win32::UI::Shell::{SEE_MASK_NOCLOSEPROCESS, SHELLEXECUTEINFOW, ShellExecuteExW};
use windows::Win32::UI::WindowsAndMessaging::SW_HIDE;
use windows::core::{PCWSTR, w};

fn exe() -> String {
    std::env::current_exe().map(|p| p.display().to_string()).unwrap_or_default()
}

fn netsh() -> String {
    std::env::var("SystemRoot").unwrap_or("C:\\Windows".into()) + "\\System32\\netsh.exe"
}

/// Whether the firewall rule for exactly this program file exists.
pub fn wifi_allowed() -> bool {
    let out = std::process::Command::new(netsh())
        .args(["advfirewall", "firewall", "show", "rule", "name=Red Deck", "verbose"])
        .creation_flags(CREATE_NO_WINDOW.0)
        .output();
    out.is_ok_and(|o| String::from_utf8_lossy(&o.stdout).to_lowercase().contains(&exe().to_lowercase()))
}

/// Asks for administrator approval and adds the rule: this program only, and only from
/// devices on the same network.
pub fn allow_wifi() -> bool {
    let (file, args) = (
        wide(&netsh()),
        wide(&format!(
            "advfirewall firewall add rule name=\"Red Deck\" dir=in action=allow program=\"{}\" remoteip=localsubnet profile=any",
            exe()
        )),
    );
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
        if ShellExecuteExW(&mut i).is_err() {
            return false;
        }
        WaitForSingleObject(i.hProcess, INFINITE);
        let _ = CloseHandle(i.hProcess);
    }
    wifi_allowed()
}

const RUN: PCWSTR = w!("Software\\Microsoft\\Windows\\CurrentVersion\\Run");

pub fn starts_with_windows() -> bool {
    unsafe { RegGetValueW(HKEY_CURRENT_USER, RUN, w!("Red Deck"), RRF_RT_REG_SZ, None, None, None) == ERROR_SUCCESS }
}

pub fn start_with_windows(on: bool) {
    unsafe {
        if on {
            let v = wide(&format!("\"{}\" --quiet", exe()));
            let _ = RegSetKeyValueW(HKEY_CURRENT_USER, RUN, w!("Red Deck"), REG_SZ.0, Some(v.as_ptr() as _), v.len() as u32 * 2);
        } else {
            let _ = RegDeleteKeyValueW(HKEY_CURRENT_USER, RUN, w!("Red Deck"));
        }
    }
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
