//! Small pictures of open windows, taken only when the phone shows that screen and asks. Nothing is written to the
//! disk. Which windows may be pictured is decided in desk.rs; a program that hides its window from being recorded is
//! left out here. This has a thread of its own, because a hung program may keep Windows waiting.
use crate::net::Client;
use crate::still;
use crate::util::b64;
use serde_json::json;
use std::sync::Arc;
use std::sync::mpsc::Receiver;
use windows::Win32::Foundation::{HWND, RECT};
use windows::Win32::Graphics::Dwm::{DWMWA_EXTENDED_FRAME_BOUNDS, DwmGetWindowAttribute};
use windows::Win32::Graphics::Gdi::*;
use windows::Win32::Storage::Xps::{PRINT_WINDOW_FLAGS, PrintWindow};
use windows::Win32::System::Com::{COINIT_MULTITHREADED, CoInitializeEx};
use windows::Win32::UI::WindowsAndMessaging::{GetWindowDisplayAffinity, GetWindowRect, IsHungAppWindow, IsIconic, IsWindow};

pub struct Ask {
    pub to: Arc<Client>,
    pub id: String,
    pub window: isize,
}

pub fn run(rx: Receiver<Ask>) {
    unsafe {
        let _ = CoInitializeEx(None, COINIT_MULTITHREADED);
    }
    for a in rx {
        let data = take(HWND(a.window as _));
        a.to.send(&json!({"t": "shot", "id": a.id, "data": data.map(|d| b64(&d))}).to_string());
    }
}

const WIDE: i32 = 480;

/// A JPEG of the window as it looks now, also when others lie on top of it. None for one that is minimised.
fn take(h: HWND) -> Option<Vec<u8>> {
    unsafe {
        let mut hides = 0;
        let _ = GetWindowDisplayAffinity(h, &mut hides);
        if !IsWindow(Some(h)).as_bool() || IsIconic(h).as_bool() || IsHungAppWindow(h).as_bool() || hides != 0 {
            return None;
        }
        let mut all = RECT::default();
        GetWindowRect(h, &mut all).ok()?;
        // Without the invisible edge Windows puts around a window to take hold of it.
        let mut seen = all;
        let _ = DwmGetWindowAttribute(h, DWMWA_EXTENDED_FRAME_BOUNDS, &mut seen as *mut _ as _, size_of::<RECT>() as u32);
        let (w, high) = (all.right - all.left, all.bottom - all.top);
        let (sw, sh) = (seen.right - seen.left, seen.bottom - seen.top);
        if !(50..=8000).contains(&w) || !(50..=8000).contains(&high) || sw < 50 || sh < 50 {
            return None;
        }
        let (tw, th) = (WIDE.min(sw), (WIDE.min(sw) * sh / sw).clamp(1, 2 * WIDE));
        let large = Paper::new(w, high)?;
        let small = Paper::new(tw, th)?;
        // The first way also works for windows drawn by the graphics card, the second where that gives nothing.
        for how in [2, 0] {
            if !PrintWindow(h, large.dc, PRINT_WINDOW_FLAGS(how)).as_bool() {
                continue;
            }
            SetStretchBltMode(small.dc, HALFTONE);
            let _ = SetBrushOrgEx(small.dc, 0, 0, None);
            let _ = StretchBlt(small.dc, 0, 0, tw, th, Some(large.dc), seen.left - all.left, seen.top - all.top, sw, sh, SRCCOPY);
            let _ = GdiFlush();
            let px = small.points();
            if !blank(px) {
                return still::encode(px, tw as u32, th as u32);
            }
        }
        None
    }
}

/// One colour all over: nothing was drawn.
fn blank(px: &[u8]) -> bool {
    px.chunks_exact(4).all(|p| p[..3] == px[..3])
}

/// A picture in memory that Windows can draw on.
struct Paper {
    dc: HDC,
    map: HBITMAP,
    bits: *mut u8,
    size: usize,
}

impl Paper {
    fn new(w: i32, h: i32) -> Option<Paper> {
        unsafe {
            let dc = CreateCompatibleDC(None);
            let head = BITMAPINFOHEADER { biSize: size_of::<BITMAPINFOHEADER>() as u32, biWidth: w, biHeight: -h, biPlanes: 1, biBitCount: 32, ..Default::default() };
            let mut bits = std::ptr::null_mut();
            let Ok(map) = CreateDIBSection(Some(dc), &BITMAPINFO { bmiHeader: head, ..Default::default() }, DIB_RGB_COLORS, &mut bits, None, 0) else {
                let _ = DeleteDC(dc);
                return None;
            };
            SelectObject(dc, map.into());
            Some(Paper { dc, map, bits: bits as _, size: (w * h * 4) as usize })
        }
    }
    fn points(&self) -> &[u8] {
        unsafe { std::slice::from_raw_parts(self.bits, self.size) }
    }
}

impl Drop for Paper {
    fn drop(&mut self) {
        unsafe {
            let _ = DeleteDC(self.dc);
            let _ = DeleteObject(self.map.into());
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn nothing_drawn_is_no_picture() {
        assert!(blank(&[7, 7, 7, 0, 7, 7, 7, 255]) && !blank(&[7, 7, 7, 0, 7, 8, 7, 0]));
        assert!(take(HWND(1 as _)).is_none());
        let p = Paper::new(40, 30).unwrap();
        assert!(p.points().len() == 4800 && blank(p.points()));
    }
}
