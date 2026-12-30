//! The large pointer of TV mode. Windows' own is too small to be seen from a sofa. It is a small window that no click
//! reaches, lies over Windows' pointer while a phone moves that, and goes when the phone lies still.
use std::cell::Cell;
use std::time::{Duration, Instant};
use windows::Win32::Foundation::*;
use windows::Win32::Graphics::Gdi::*;
use windows::Win32::UI::WindowsAndMessaging::*;
use windows::core::w;

/// How long it stays without being moved.
const STAYS: Duration = Duration::from_secs(4);
/// A pointer elsewhere than where the phone left it is moved by a mouse, unless the phone moved it only just now.
const JUST: Duration = Duration::from_millis(300);
const EVERY: u32 = 40;
/// The arrow's corners, with its height as 1; the tip is at 0, 0. What it is wide, and the room for its shadow.
const SHAPE: [(f32, f32); 4] = [(0.0, 0.0), (0.0, 0.94), (0.25, 0.70), (0.63, 0.69)];
const WIDE: f32 = 0.63;
const ROOM: f32 = 0.2;
const ROUND: f32 = 0.045;
const EDGE: f32 = 0.05;

pub struct Pointer {
    wnd: HWND,
    owner: HWND,
    timer: usize,
    dc: HDC,
    old: HGDIOBJ,
    map: HBITMAP,
    size: SIZE,
    tip: i32,
    at: Cell<POINT>,
    moved: Cell<Instant>,
    /// How solid it is, 0 to 255; 0 when it is not there.
    solid: Cell<u8>,
}

impl Pointer {
    /// `high` is the height of the TV. The owner gets the timer, with this number.
    pub fn new(owner: HWND, high: i32, timer: usize) -> windows::core::Result<Pointer> {
        let tall = (high as f32 / 21.0).clamp(36.0, 160.0);
        let (px, wide, high) = draw(tall);
        unsafe {
            let ex = WS_EX_LAYERED | WS_EX_TRANSPARENT | WS_EX_NOACTIVATE | WS_EX_TOOLWINDOW | WS_EX_TOPMOST;
            let wnd = CreateWindowExW(ex, w!("Button"), None, WS_POPUP, 0, 0, wide, high, Some(owner), None, None, None)?;
            let dc = CreateCompatibleDC(None);
            let head = BITMAPINFOHEADER { biSize: size_of::<BITMAPINFOHEADER>() as u32, biWidth: wide, biHeight: -high, biPlanes: 1, biBitCount: 32, ..Default::default() };
            let mut bits = std::ptr::null_mut();
            let map = match CreateDIBSection(Some(dc), &BITMAPINFO { bmiHeader: head, ..Default::default() }, DIB_RGB_COLORS, &mut bits, None, 0) {
                Ok(m) if !bits.is_null() => m,
                r => {
                    let _ = DeleteDC(dc);
                    let _ = DestroyWindow(wnd);
                    return Err(r.err().unwrap_or(E_FAIL.into()));
                }
            };
            std::ptr::copy_nonoverlapping(px.as_ptr(), bits as *mut u32, px.len());
            let old = SelectObject(dc, map.into());
            Ok(Pointer { wnd, owner, timer, dc, old, map, size: SIZE { cx: wide, cy: high }, tip: (tall * ROOM) as i32, at: Cell::default(), moved: Cell::new(Instant::now()), solid: Cell::new(0) })
        }
    }

    pub fn there(&self) -> bool {
        self.solid.get() > 0
    }

    /// The phone moved Windows' pointer.
    pub fn follow(&self) {
        let mut p = POINT::default();
        if unsafe { GetCursorPos(&mut p) }.is_ok() {
            self.to(p);
        }
    }

    fn to(&self, p: POINT) {
        self.at.set(p);
        self.moved.set(Instant::now());
        let (x, y) = (p.x - self.tip, p.y - self.tip);
        unsafe {
            if self.solid.replace(255) == 255 {
                let _ = SetWindowPos(self.wnd, None, x, y, 0, 0, SWP_NOSIZE | SWP_NOZORDER | SWP_NOACTIVATE | SWP_NOOWNERZORDER | SWP_NOREDRAW);
            } else {
                self.paint(255);
                let _ = SetWindowPos(self.wnd, Some(HWND_TOPMOST), x, y, 0, 0, SWP_NOSIZE | SWP_NOACTIVATE | SWP_NOOWNERZORDER | SWP_SHOWWINDOW);
                SetTimer(Some(self.owner), self.timer, EVERY, None);
            }
        }
    }

    /// Every now and then while it is there. Whether it went.
    pub fn look(&self) -> bool {
        let quiet = self.moved.get().elapsed();
        let mut p = POINT::default();
        if quiet > JUST && unsafe { GetCursorPos(&mut p) }.is_ok() && p != self.at.get() {
            self.hide();
        } else if quiet > STAYS {
            match self.solid.get().saturating_sub(40) {
                0 => self.hide(),
                n => {
                    self.solid.set(n);
                    self.paint(n);
                }
            }
        }
        !self.there()
    }

    pub fn hide(&self) {
        self.solid.set(0);
        unsafe {
            let _ = KillTimer(Some(self.owner), self.timer);
            let _ = ShowWindow(self.wnd, SW_HIDE);
        }
    }

    fn paint(&self, solid: u8) {
        let how = BLENDFUNCTION { BlendOp: AC_SRC_OVER as u8, SourceConstantAlpha: solid, AlphaFormat: AC_SRC_ALPHA as u8, ..Default::default() };
        let _ = unsafe { UpdateLayeredWindow(self.wnd, None, None, Some(&self.size), Some(self.dc), Some(&POINT::default()), COLORREF(0), Some(&how), ULW_ALPHA) };
    }
}

impl Drop for Pointer {
    fn drop(&mut self) {
        self.hide();
        unsafe {
            let _ = DestroyWindow(self.wnd);
            SelectObject(self.dc, self.old);
            let _ = DeleteObject(self.map.into());
            let _ = DeleteDC(self.dc);
        }
    }
}

/// How far a point is from the edge of the arrow; less than 0 inside.
fn away(x: f32, y: f32) -> f32 {
    let (mut near, mut sign) = (f32::MAX, 1.0);
    for i in 0..SHAPE.len() {
        let (a, b) = (SHAPE[i], SHAPE[(i + SHAPE.len() - 1) % SHAPE.len()]);
        let (e, w) = ((b.0 - a.0, b.1 - a.1), (x - a.0, y - a.1));
        let t = ((w.0 * e.0 + w.1 * e.1) / (e.0 * e.0 + e.1 * e.1)).clamp(0.0, 1.0);
        near = near.min((w.0 - e.0 * t).hypot(w.1 - e.1 * t));
        let c = (y >= a.1, y < b.1, e.0 * w.1 > e.1 * w.0);
        if c == (true, true, true) || c == (false, false, false) {
            sign = -sign;
        }
    }
    near * sign
}

/// The arrow, light with a dark edge and a soft shadow, as Windows wants it: colours already times how solid they are.
fn draw(tall: f32) -> (Vec<u32>, i32, i32) {
    let (wide, high) = (((WIDE + 2.0 * ROOM) * tall).ceil() as i32, ((1.0 + 2.0 * ROOM) * tall).ceil() as i32);
    let mut out = Vec::with_capacity((wide * high) as usize);
    for y in 0..high {
        for x in 0..wide {
            let (u, v) = ((x as f32 + 0.5) / tall - ROOM, (y as f32 + 0.5) / tall - ROOM);
            // Rounded corners must not move the tip.
            let d = away(u, v) - ROUND * 0.4;
            let cover = |d: f32| (0.5 - d * tall).clamp(0.0, 1.0);
            let (light, dark) = (cover(d), cover(d - EDGE));
            let s = (1.0 - (away(u, v - 0.035) - EDGE) / 0.13).clamp(0.0, 1.0);
            let shade = 0.5 * s * s;
            let solid = dark + shade * (1.0 - dark);
            let part = |ink: f32, edge: f32| ((ink * light + edge * (dark - light).max(0.0)).min(255.0 * solid)).round() as u32;
            let (r, g, b) = (part(255.0, 12.0), part(246.0, 8.0), part(242.0, 9.0));
            out.push(((solid * 255.0).round() as u32) << 24 | r << 16 | g << 8 | b);
        }
    }
    (out, wide, high)
}

#[cfg(test)]
mod tests {
    use super::*;
    /// Shows it, so it is run on a hidden desktop: cargo test really_there -- --ignored
    #[test]
    #[ignore]
    fn really_there() {
        unsafe {
            let owner = CreateWindowExW(WINDOW_EX_STYLE(0), w!("Button"), None, WS_POPUP | WS_VISIBLE, 0, 0, 800, 600, None, None, None, None).unwrap();
            let p = Pointer::new(owner, 1440, 6).unwrap();
            assert!(!p.there() && !IsWindowVisible(p.wnd).as_bool());
            for at in [POINT { x: 300, y: 200 }, POINT { x: 420, y: 260 }] {
                p.to(at);
                let mut r = RECT::default();
                GetWindowRect(p.wnd, &mut r).unwrap();
                assert!(IsWindowVisible(p.wnd).as_bool() && (r.left + p.tip, r.top + p.tip) == (at.x, at.y) && r.right - r.left == p.size.cx);
                // A click there goes to what lies below.
                assert_eq!(WindowFromPoint(POINT { x: at.x + 6, y: at.y + 20 }), owner);
            }
            assert!(!p.look() && p.solid.get() == 255);
            p.moved.set(Instant::now() - STAYS - EVERY_NOW);
            let mut n = 0;
            while !p.look() {
                n += 1;
            }
            assert!(n == 6 && !IsWindowVisible(p.wnd).as_bool());
            let wnd = p.wnd;
            drop(p);
            assert!(!IsWindow(Some(wnd)).as_bool());
            let _ = DestroyWindow(owner);
        }
        std::fs::write(std::env::var("RED_DECK_DONE").unwrap(), "ok").unwrap();
    }
    const EVERY_NOW: Duration = Duration::from_millis(EVERY as u64);
    #[test]
    fn a_light_arrow_with_its_tip_where_it_points() {
        let (px, wide, high) = draw(68.0);
        assert_eq!(px.len(), (wide * high) as usize);
        let tip = (68.0 * ROOM) as i32;
        let at = |x: i32, y: i32| px[((tip + y) * wide + tip + x) as usize];
        assert_eq!(at(6, 20), 0xfffff6f2);
        assert!(at(0, 0) >> 24 == 255 && at(-10, -10) >> 24 < 20 && at(40, 10) >> 24 < 40);
        // No colour is stronger than it is solid, and nothing is cut off at the sides.
        assert!(px.iter().all(|p| [p >> 16 & 255, p >> 8 & 255, p & 255].iter().all(|c| *c <= (p >> 24) + 1)));
        assert!((0..wide).all(|x| px[x as usize] >> 24 < 8 && px[((high - 1) * wide + x) as usize] >> 24 < 8));
        assert!((0..high).all(|y| px[(y * wide) as usize] >> 24 < 8 && px[(y * wide + wide - 1) as usize] >> 24 < 8));
        if let Ok(f) = std::env::var("RED_DECK_POINTER") {
            let mut b = format!("P7\nWIDTH {wide}\nHEIGHT {high}\nDEPTH 4\nMAXVAL 255\nTUPLTYPE RGB_ALPHA\nENDHDR\n").into_bytes();
            px.iter().for_each(|p| b.extend([(p >> 16) as u8, (p >> 8) as u8, *p as u8, (p >> 24) as u8]));
            std::fs::write(f, b).unwrap();
        }
    }
}
