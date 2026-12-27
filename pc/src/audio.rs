//! Volume per program, the same sliders as in the Windows volume mixer.
use windows::Win32::Foundation::{CloseHandle, SIZE};
use windows::Win32::Graphics::Gdi::{BITMAPINFO, BITMAPINFOHEADER, DIB_RGB_COLORS, DeleteObject, GetDC, GetDIBits, ReleaseDC};
use windows::Win32::Media::Audio::{
    AudioSessionStateActive, DEVICE_STATE_ACTIVE, IAudioSessionControl2, IAudioSessionManager2, IMMDeviceEnumerator, ISimpleAudioVolume,
    MMDeviceEnumerator, eRender,
};
use windows::Win32::System::Com::{CLSCTX_ALL, CoCreateInstance};
use windows::Win32::System::Diagnostics::ToolHelp::{
    CreateToolhelp32Snapshot, PROCESSENTRY32W, Process32FirstW, Process32NextW, TH32CS_SNAPPROCESS,
};
use windows::Win32::System::Threading::{
    OpenProcess, PROCESS_NAME_WIN32, PROCESS_QUERY_LIMITED_INFORMATION, QueryFullProcessImageNameW,
};
use windows::Win32::UI::Shell::{IShellItemImageFactory, SHCreateItemFromParsingName, SIIGBF_ICONONLY};
use windows::core::{Interface, PCWSTR, PWSTR};

/// Running programs as (process id, lower-case file name).
pub fn programs() -> Vec<(u32, String)> {
    let mut out = vec![];
    unsafe {
        let Ok(snap) = CreateToolhelp32Snapshot(TH32CS_SNAPPROCESS, 0) else { return out };
        let mut e = PROCESSENTRY32W { dwSize: size_of::<PROCESSENTRY32W>() as u32, ..Default::default() };
        let mut more = Process32FirstW(snap, &mut e).is_ok();
        while more {
            let n = e.szExeFile.iter().position(|c| *c == 0).unwrap_or(e.szExeFile.len());
            // The hidden VLC that makes film pictures is not a player.
            if e.th32ProcessID != crate::films::WORKER.load(std::sync::atomic::Ordering::SeqCst) {
                out.push((e.th32ProcessID, String::from_utf16_lossy(&e.szExeFile[..n]).to_lowercase()));
            }
            more = Process32NextW(snap, &mut e).is_ok();
        }
        let _ = CloseHandle(snap);
    }
    out
}

fn sessions(programs: &[(u32, String)]) -> windows::core::Result<Vec<(String, ISimpleAudioVolume)>> {
    let mut out = vec![];
    unsafe {
        let all: IMMDeviceEnumerator = CoCreateInstance(&MMDeviceEnumerator, None, CLSCTX_ALL)?;
        let devices = all.EnumAudioEndpoints(eRender, DEVICE_STATE_ACTIVE)?;
        for d in 0..devices.GetCount()? {
            let Ok(m) = devices.Item(d).and_then(|d| d.Activate::<IAudioSessionManager2>(CLSCTX_ALL, None)) else {
                continue; // a device that is just being unplugged
            };
            // Some devices refuse this question; that must not hide the programs on the others.
            let Ok(list) = m.GetSessionEnumerator() else { continue };
            for i in 0..list.GetCount().unwrap_or(0) {
                let Ok(c) = list.GetSession(i).and_then(|s| s.cast::<IAudioSessionControl2>()) else { continue };
                let pid = c.GetProcessId().unwrap_or(0);
                if let Some((_, name)) = programs.iter().find(|p| p.0 == pid && pid != 0) {
                    if let Ok(v) = c.cast() {
                        out.push((name.clone(), v));
                    }
                }
            }
        }
    }
    Ok(out)
}

/// What a program does with the sound.
#[derive(Clone, PartialEq)]
pub struct Sound {
    pub program: String,
    /// In percent: the loudest of its parts, 0 when muted.
    pub volume: u8,
    /// Whether it is making sound now.
    pub active: bool,
}

pub fn sounds(programs: &[(u32, String)]) -> Vec<Sound> {
    let mut out: Vec<Sound> = vec![];
    for (program, v) in sessions(programs).unwrap_or_default() {
        let muted = unsafe { v.GetMute() }.is_ok_and(|m| m.as_bool());
        let Ok(l) = (unsafe { v.GetMasterVolume() }) else { continue };
        let volume = if muted { 0 } else { (l * 100.0).round() as u8 };
        let state = v.cast::<IAudioSessionControl2>().and_then(|c| unsafe { c.GetState() });
        let active = state.is_ok_and(|s| s == AudioSessionStateActive);
        match out.iter_mut().find(|o| o.program == program) {
            Some(o) => (o.volume, o.active) = (o.volume.max(volume), o.active || active),
            None => out.push(Sound { program, volume, active }),
        }
    }
    out
}

/// How large icons are sent, and how large they are asked for.
pub const ICON: i32 = 128;
const ASKED: i32 = 256;

/// The icon of a running program.
pub fn icon(programs: &[(u32, String)], program: &str) -> Option<Vec<u8>> {
    let pid = programs.iter().find(|p| p.1 == program)?.0;
    unsafe {
        let h = OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION, false, pid).ok()?;
        let (mut b, mut n) = ([0u16; 1024], 1024u32);
        let r = QueryFullProcessImageNameW(h, PROCESS_NAME_WIN32, PWSTR(b.as_mut_ptr()), &mut n);
        let _ = CloseHandle(h);
        r.ok()?;
        picture(&String::from_utf16_lossy(&b[..n as usize]), ICON)
    }
}

/// The icon of a program file, Store app or .ico file as size x size points of blue, green, red and alpha.
pub fn picture(name: &str, size: i32) -> Option<Vec<u8>> {
    unsafe {
        let item: IShellItemImageFactory = SHCreateItemFromParsingName(PCWSTR(crate::util::wide(name).as_ptr()), None).ok()?;
        let bmp = item.GetImage(SIZE { cx: ASKED, cy: ASKED }, SIIGBF_ICONONLY).ok()?;
        let mut info = BITMAPINFO {
            bmiHeader: BITMAPINFOHEADER {
                biSize: size_of::<BITMAPINFOHEADER>() as u32,
                biWidth: ASKED,
                biHeight: -ASKED,
                biPlanes: 1,
                biBitCount: 32,
                ..Default::default()
            },
            ..Default::default()
        };
        let mut px = vec![0u8; (ASKED * ASKED * 4) as usize];
        let dc = GetDC(None);
        let lines = GetDIBits(dc, bmp, 0, ASKED as u32, Some(px.as_mut_ptr() as _), &mut info, DIB_RGB_COLORS);
        ReleaseDC(None, dc);
        let _ = DeleteObject(bmp.into());
        (lines == ASKED).then(|| tidy(&px, ASKED as usize, size as usize)).flatten()
    }
}

/// Part of a picture: left, top, right, bottom, the last two not included.
type Part = (usize, usize, usize, usize);

/// Cuts the empty rim off an icon and draws it smoothly in the wanted size. Store apps come as a small
/// sign on a large plate of the Windows colour; those are cut closer and get round corners.
fn tidy(px: &[u8], n: usize, out: usize) -> Option<Vec<u8>> {
    let at = |x: usize, y: usize| -> [i32; 4] { std::array::from_fn(|k| px[(y * n + x) * 4 + k] as i32) };
    let around = |p: Part, on: &dyn Fn([i32; 4]) -> bool| -> Option<Part> {
        let mut r: Option<Part> = None;
        for y in p.1..p.3 {
            for x in p.0..p.2 {
                if on(at(x, y)) {
                    let o = r.unwrap_or((x, y, x + 1, y + 1));
                    r = Some((o.0.min(x), o.1, o.2.max(x + 1), y + 1));
                }
            }
        }
        r
    };
    let far = |a: [i32; 4], b: [i32; 4]| (0..4).map(|k| (a[k] - b[k]).abs()).max().unwrap_or(0);
    let seen = |c: [i32; 4]| c[3] > 8;
    let mut part = around((0, 0, n, n), &seen)?;
    // Windows puts a thin frame around an icon that exists only in a small size.
    let (mx, my) = ((part.0 + part.2) / 2, (part.1 + part.3) / 2);
    let sides = |d: usize| [(mx, part.1 + d), (mx, part.3 - 1 - d), (part.0 + d, my), (part.2 - 1 - d, my)].map(|p| seen(at(p.0, p.1)));
    if part.2 - part.0 > 40 && part.3 - part.1 > 40 && sides(0) == [true; 4] && sides(6) == [false; 4] {
        part = around((part.0 + 6, part.1 + 6, part.2 - 6, part.3 - 6), &seen)?;
    }
    let mut plate = false;
    for _ in 0..3 {
        let c = at(part.0, part.1);
        let corners = [at(part.2 - 1, part.1), at(part.0, part.3 - 1), at(part.2 - 1, part.3 - 1)];
        if c[3] < 255 || corners.iter().any(|o| far(*o, c) > 12) {
            break;
        }
        plate = true;
        let Some(sign) = around(part, &|o| far(o, c) > 40) else { break };
        let (side, whole) = ((sign.2 - sign.0).max(sign.3 - sign.1), (part.2 - part.0).max(part.3 - part.1));
        if side * 10 > whole * 6 {
            break;
        }
        let edge = at(sign.0, sign.1);
        let rim = around(sign, &|o| far(o, edge) > 12);
        // The other colours inside do not touch its border.
        let nested = far(edge, c) > 40 && rim.is_none_or(|r| r.0 > sign.0 && r.1 > sign.1 && r.2 < sign.2 && r.3 < sign.3);
        if nested {
            part = sign; // an icon with a ground of its own
            continue;
        }
        let half = side * 4 / 5;
        let (x, y) = ((sign.0 + sign.2) / 2, (sign.1 + sign.3) / 2);
        part = (x.saturating_sub(half).max(part.0), y.saturating_sub(half).max(part.1), (x + half).min(part.2), (y + half).min(part.3));
        break;
    }
    let (w, h) = ((part.2 - part.0) as f32, (part.3 - part.1) as f32);
    let side = w.max(h);
    let (left, top, step) = (part.0 as f32 - (side - w) / 2.0, part.1 as f32 - (side - h) / 2.0, side / out as f32);
    let (mut r, corner) = (vec![0u8; out * out * 4], out as f32 * 0.24);
    for y in 0..out {
        for x in 0..out {
            let mut sum = [0i32; 4];
            for s in 0..16 {
                let (u, v) = (x as f32 + (s % 4) as f32 / 4.0 + 0.125, y as f32 + (s / 4) as f32 / 4.0 + 0.125);
                let (dx, dy) = (corner - u.min(out as f32 - u), corner - v.min(out as f32 - v));
                if plate && dx > 0.0 && dy > 0.0 && dx.hypot(dy) > corner {
                    continue;
                }
                let (sx, sy) = (left + u * step, top + v * step);
                if sx >= part.0 as f32 && sy >= part.1 as f32 && sx < part.2 as f32 && sy < part.3 as f32 {
                    let c = at(sx as usize, sy as usize);
                    (0..4).for_each(|k| sum[k] += c[k]);
                }
            }
            (0..4).for_each(|k| r[(y * out + x) * 4 + k] = (sum[k] / 16) as u8);
        }
    }
    Some(r)
}

pub fn set_volume(program: &str, percent: u8) {
    for (name, v) in sessions(&programs()).unwrap_or_default() {
        if name == program {
            unsafe {
                let _ = v.SetMasterVolume(percent.min(100) as f32 / 100.0, std::ptr::null());
                if percent > 0 {
                    let _ = v.SetMute(false, std::ptr::null());
                }
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    fn draw(n: usize, f: impl Fn(usize, usize) -> [u8; 4]) -> Vec<u8> {
        (0..n * n).flat_map(|i| f(i % n, i / n)).collect()
    }
    #[test]
    fn small_icons_lose_the_frame() {
        let n = 128;
        let mut px = vec![0u8; n * n * 4];
        for y in 0..n {
            for x in 0..n {
                let edge = |v: usize| v < 5 || v >= n - 5; // as thick as Windows draws it
                let (frame, sign) = (edge(x) != edge(y), (56..72).contains(&x) && (56..72).contains(&y));
                if frame || sign {
                    px[(y * n + x) * 4..][..4].copy_from_slice(if sign { &[10, 200, 10, 255] } else { &[255; 4] });
                }
            }
        }
        let out = tidy(&px, n, 32).unwrap();
        assert_eq!(out[(16 * 32 + 16) * 4..][..4], [10, 200, 10, 255]);
        assert_eq!(out[(16 * 32 + 2) * 4..][..4], [10, 200, 10, 255]);
    }
    #[test]
    fn icons_lose_their_rim_and_plate() {
        const RED: [u8; 4] = [0, 0, 200, 255];
        const GREEN: [u8; 4] = [0, 200, 0, 255];
        const WHITE: [u8; 4] = [255; 4];
        let within = |x: usize, y: usize, a: usize, b: usize| (a..b).contains(&x) && (a..b).contains(&y);
        let get = |p: &[u8], x: usize, y: usize| -> [u8; 4] { p[(y * 32 + x) * 4..][..4].try_into().unwrap() };
        // A small round thing on nothing fills the picture; its corners stay empty.
        let p = tidy(&draw(64, |x, y| if (x as i32 - 32).pow(2) + (y as i32 - 32).pow(2) < 64 { GREEN } else { [0; 4] }), 64, 32).unwrap();
        assert!(get(&p, 16, 1) != [0; 4] && get(&p, 0, 0) == [0; 4]);
        // Two bars on a plate: closer, the plate stays, its corners are round.
        let p = tidy(&draw(64, |x, y| if within(x, y, 26, 38) && x / 2 != 16 { WHITE } else { RED }), 64, 32).unwrap();
        assert!(get(&p, 0, 0) == [0; 4] && get(&p, 16, 1) == RED);
        assert!((0..32 * 32).filter(|i| get(&p, i % 32, i / 32)[0] > 100).count() > 150);
        // A sign with a ground of its own on a plate: the plate goes.
        let p = tidy(&draw(64, |x, y| if within(x, y, 28, 34) { WHITE } else if within(x, y, 20, 44) { GREEN } else { RED }), 64, 32).unwrap();
        assert!((0..32 * 32).all(|i| get(&p, i % 32, i / 32)[2] < 190 || get(&p, i % 32, i / 32)[1] > 190));
        assert!(tidy(&[0; 64 * 64 * 4], 64, 32).is_none());
    }
}
