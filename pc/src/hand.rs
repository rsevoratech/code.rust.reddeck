//! The magic remote: a phone moves this PC's pointer, clicks and scrolls. That reaches everything one can click, so it
//! is off until it is switched on in the window of this PC. There is no text and no key but Ctrl, held only while the
//! wheel turns to zoom. Windows itself keeps the
//! pointer of a program out of its own questions (administrator rights) and the lock screen.
use serde_json::Value;
use std::io::Write;
use std::sync::atomic::{AtomicBool, Ordering::SeqCst};
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};
use windows::Win32::Foundation::POINT;
use windows::Win32::Graphics::Gdi::{GetMonitorInfoW, MONITOR_DEFAULTTONEAREST, MONITOR_DEFAULTTONULL, MONITORINFO, MonitorFromPoint};
use windows::Win32::UI::Input::KeyboardAndMouse::*;
use windows::Win32::UI::WindowsAndMessaging::{GetCursorPos, SetCursorPos};

/// The complete list of what the remote can do.
#[derive(Debug, PartialEq, Clone, Copy)]
pub enum Do {
    /// Ten-thousandths of the width of the monitor the pointer is on.
    By(i32, i32),
    /// 120 is one notch of a wheel.
    Wheel(i32),
    /// One step larger (1) or smaller (-1).
    Zoom(i32),
    Click,
    /// Holds the left button, to drag.
    Down,
    Up,
    /// The right button.
    Menu,
    /// The button on the side of a mouse, which goes a page back.
    Back,
}

impl Do {
    pub fn parse(v: &Value) -> Option<Do> {
        let n = |k: &str, most: i64| Some(v[k].as_i64()?.clamp(-most, most) as i32);
        Some(match v["a"].as_str()? {
            "by" => Do::By(n("x", 5000)?, n("y", 5000)?),
            "wheel" => Do::Wheel(n("y", 1200)?),
            "in" => Do::Zoom(1),
            "out" => Do::Zoom(-1),
            "click" => Do::Click,
            "down" => Do::Down,
            "up" => Do::Up,
            "menu" => Do::Menu,
            "back" => Do::Back,
            _ => return None,
        })
    }
}

struct State {
    /// Parts of a point that are still to be moved.
    rest: (f64, f64),
    held: bool,
    last: Instant,
}

pub struct Hand {
    pub on: AtomicBool,
    state: Mutex<State>,
}

fn event(f: MOUSE_EVENT_FLAGS, data: i32) -> INPUT {
    INPUT { r#type: INPUT_MOUSE, Anonymous: INPUT_0 { mi: MOUSEINPUT { dwFlags: f, mouseData: data as u32, ..Default::default() } } }
}

fn send(all: &[INPUT]) {
    unsafe { SendInput(all, size_of::<INPUT>() as i32) };
}

fn mouse(what: &[(MOUSE_EVENT_FLAGS, i32)]) {
    send(&what.iter().map(|(f, data)| event(*f, *data)).collect::<Vec<_>>());
}

/// The wheel with Ctrl, which zooms almost everywhere. Sent as one, so Ctrl can never stay pressed.
fn zoom(step: i32) {
    let ctrl = |f| INPUT { r#type: INPUT_KEYBOARD, Anonymous: INPUT_0 { ki: KEYBDINPUT { wVk: VK_CONTROL, dwFlags: f, ..Default::default() } } };
    let wheel = event(MOUSEEVENTF_WHEEL, step * 120);
    if unsafe { GetAsyncKeyState(VK_CONTROL.0 as i32) } < 0 {
        send(&[wheel]); // the user holds it at the keyboard; it is not ours to let go
    } else {
        send(&[ctrl(KEYBD_EVENT_FLAGS(0)), wheel, ctrl(KEYEVENTF_KEYUP)]);
    }
}

/// Where the pointer goes: over to another monitor, but not beyond the edge of the last one.
fn moved(rest: &mut (f64, f64), x: i32, y: i32) {
    unsafe {
        let mut p = POINT::default();
        let mut m = MONITORINFO { cbSize: size_of::<MONITORINFO>() as u32, ..Default::default() };
        if GetCursorPos(&mut p).is_err() || !GetMonitorInfoW(MonitorFromPoint(p, MONITOR_DEFAULTTONEAREST), &mut m).as_bool() {
            return;
        }
        let r = m.rcMonitor;
        let one = (r.right - r.left) as f64 / 10_000.0;
        let (dx, dy) = (rest.0 + x as f64 * one, rest.1 + y as f64 * one);
        *rest = (dx.fract(), dy.fract());
        let mut to = POINT { x: p.x + dx as i32, y: p.y + dy as i32 };
        if MonitorFromPoint(to, MONITOR_DEFAULTTONULL).is_invalid() {
            to = POINT { x: to.x.clamp(r.left, r.right - 1), y: to.y.clamp(r.top, r.bottom - 1) };
        }
        let _ = SetCursorPos(to.x, to.y);
        mouse(&[(MOUSEEVENTF_MOVE, 0)]); // counts as the user being here, so the screen stays on
    }
}

impl Hand {
    pub fn new(on: bool) -> Arc<Hand> {
        Arc::new(Hand { on: AtomicBool::new(on), state: Mutex::new(State { rest: (0.0, 0.0), held: false, last: Instant::now() }) })
    }

    pub fn act(self: &Arc<Hand>, what: Do) {
        let mut s = self.state.lock().unwrap();
        s.last = Instant::now();
        match what {
            Do::Down if s.held => return,
            Do::Up if !s.held => return,
            Do::Down | Do::Up => s.held = what == Do::Down,
            _ => {}
        }
        if what == Do::Down {
            // A phone that vanishes in the middle of dragging must not leave the button pressed.
            let me = self.clone();
            std::thread::spawn(move || {
                while me.state.lock().is_ok_and(|s| s.held && s.last.elapsed() < Duration::from_secs(3)) {
                    std::thread::sleep(Duration::from_millis(500));
                }
                me.let_go();
            });
        }
        if let Some(f) = crate::test_arg("--hand") {
            // Tests do not touch the user's pointer.
            let _ = std::fs::OpenOptions::new().create(true).append(true).open(f).and_then(|mut f| writeln!(f, "{what:?}"));
            return;
        }
        match what {
            Do::By(x, y) => moved(&mut s.rest, x, y),
            Do::Wheel(n) => mouse(&[(MOUSEEVENTF_WHEEL, n)]),
            Do::Zoom(step) => zoom(step),
            Do::Click => mouse(&[(MOUSEEVENTF_LEFTDOWN, 0), (MOUSEEVENTF_LEFTUP, 0)]),
            Do::Down => mouse(&[(MOUSEEVENTF_LEFTDOWN, 0)]),
            Do::Up => mouse(&[(MOUSEEVENTF_LEFTUP, 0)]),
            Do::Menu => mouse(&[(MOUSEEVENTF_RIGHTDOWN, 0), (MOUSEEVENTF_RIGHTUP, 0)]),
            Do::Back => mouse(&[(MOUSEEVENTF_XDOWN, 1), (MOUSEEVENTF_XUP, 1)]),
        }
    }

    pub fn let_go(self: &Arc<Hand>) {
        self.act(Do::Up);
    }

    pub fn allow(self: &Arc<Hand>, on: bool) {
        self.on.store(on, SeqCst);
        self.let_go();
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;
    #[test]
    fn only_listed_actions_within_limits() {
        let p = |v: Value| Do::parse(&v);
        assert_eq!(p(json!({"a": "by", "x": 12, "y": -3})), Some(Do::By(12, -3)));
        assert_eq!(p(json!({"a": "by", "x": 9_000_000_000i64, "y": 0})), Some(Do::By(5000, 0)));
        assert_eq!(p(json!({"a": "wheel", "y": -99999})), Some(Do::Wheel(-1200)));
        assert_eq!((p(json!({"a": "in"})), p(json!({"a": "out", "y": 50}))), (Some(Do::Zoom(1)), Some(Do::Zoom(-1))));
        for no in [json!({"a": "by", "x": 1}), json!({"a": "by", "x": 1.5, "y": 0}), json!({"a": "key", "k": "a"}), json!({}), json!({"a": "text", "s": "x"})] {
            assert_eq!(p(no), None);
        }
    }
    /// Moves the real pointer a little and back: cargo test pointer -- --ignored
    #[test]
    #[ignore]
    fn pointer_really_moves() {
        let at = || {
            let mut p = POINT::default();
            unsafe { GetCursorPos(&mut p).unwrap() };
            (p.x, p.y)
        };
        let h = Hand::new(true);
        let from = at();
        let to = Instant::now();
        for _ in 0..50 {
            h.act(Do::By(3, 0));
        }
        let (there, took) = (at(), to.elapsed());
        for _ in 0..50 {
            h.act(Do::By(-3, 0));
        }
        println!("{from:?} -> {there:?} -> {:?}, {took:?} for 50 steps", at());
        assert!((there.0 - from.0).abs() > 10 && there.1 == from.1);
        assert!((at().0 - from.0).abs() <= 1);
    }
}
