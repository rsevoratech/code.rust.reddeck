//! Everything that tells Windows it is playing something: Spotify, browsers and others.
use crate::hub::{Ev, Player};
use std::cell::Cell;
use std::sync::mpsc::Sender;
use std::time::{Duration, Instant};
use windows::Foundation::TypedEventHandler;
use windows::Media::Control::{
    GlobalSystemMediaTransportControlsSession as Session, GlobalSystemMediaTransportControlsSessionManager as Manager,
    GlobalSystemMediaTransportControlsSessionPlaybackStatus as Status,
};
use windows::Storage::Streams::DataReader;
use windows::Win32::System::SystemInformation::GetSystemTimeAsFileTime;
use windows::core::{Result, RuntimeType};
use windows_future::{AsyncStatus, IAsyncOperation};

/// Waits for Windows, but not for ever: a hung program must not stop the others.
fn wait<T: RuntimeType + 'static>(op: Result<IAsyncOperation<T>>) -> Option<T> {
    wait_for(op, 900)
}

pub fn wait_for<T: RuntimeType + 'static>(op: Result<IAsyncOperation<T>>, ms: u64) -> Option<T> {
    let op = op.ok()?;
    let end = Instant::now() + Duration::from_millis(ms);
    loop {
        match op.Status().ok()? {
            AsyncStatus::Completed => return op.GetResults().ok(),
            AsyncStatus::Started if Instant::now() < end => std::thread::sleep(Duration::from_millis(4)),
            _ => {
                let _ = op.Cancel();
                return None;
            }
        }
    }
}

pub struct Playing {
    pub id: String,
    pub program: String,
    session: Session,
    tokens: [i64; 3],
    /// A jump just asked for: where to, the report that was current then, and when. Players often
    /// report their new place seconds later; until then this is what the phone is told.
    asked: Cell<Option<(i64, i64, Instant)>>,
}

impl Drop for Playing {
    fn drop(&mut self) {
        let _ = self.session.RemoveMediaPropertiesChanged(self.tokens[0]);
        let _ = self.session.RemovePlaybackInfoChanged(self.tokens[1]);
        let _ = self.session.RemoveTimelinePropertiesChanged(self.tokens[2]);
    }
}

pub struct Media {
    manager: Manager,
    token: i64,
    tell: Sender<Ev>,
    pub list: Vec<Playing>,
}

impl Drop for Media {
    fn drop(&mut self) {
        let _ = self.manager.RemoveSessionsChanged(self.token);
    }
}

/// (name shown, program that makes the sound)
pub fn who(app_id: &str) -> (String, String) {
    let l = app_id.to_lowercase();
    for (part, name, exe) in [
        ("spotify", "Spotify", "spotify.exe"),
        ("msedge", "Edge", "msedge.exe"),
        ("chrome", "Chrome", "chrome.exe"),
        ("firefox", "Firefox", "firefox.exe"),
        ("vlc", "VLC", "vlc.exe"),
    ] {
        if l.contains(part) {
            return (name.into(), exe.into());
        }
    }
    // "Maker.App_abc123!App" or "program.exe"
    let base = l.split(['!', '_']).next().unwrap_or(&l).trim_end_matches(".exe");
    let base = base.rsplit(['.', '\\']).next().unwrap_or(base);
    let mut c = base.chars();
    let name = c.next().map(|f| f.to_uppercase().collect::<String>() + c.as_str()).unwrap_or("Player".into());
    (name.chars().take(14).collect(), format!("{base}.exe"))
}

const MS: i64 = 10_000;

fn now() -> i64 {
    let t = unsafe { GetSystemTimeAsFileTime() };
    (t.dwHighDateTime as i64) << 32 | t.dwLowDateTime as i64
}

impl Media {
    pub fn open(tell: &Sender<Ev>) -> Option<Media> {
        let manager = wait(Manager::RequestAsync())?;
        let t = tell.clone();
        let token = manager
            .SessionsChanged(&TypedEventHandler::new(move |_, _| {
                let _ = t.send(Ev::Sessions);
                Ok(())
            }))
            .ok()?;
        let mut m = Media { manager, token, tell: tell.clone(), list: vec![] };
        m.reload();
        Some(m)
    }

    pub fn reload(&mut self) {
        self.list.clear();
        let Ok(all) = self.manager.GetSessions() else { return };
        for session in all {
            let Ok(id) = session.SourceAppUserModelId() else { continue };
            let id = id.to_string();
            if self.list.iter().any(|p| p.id == id) {
                continue;
            }
            let t = [self.tell.clone(), self.tell.clone(), self.tell.clone()];
            let [a, b, c] = t;
            let tokens = [
                session.MediaPropertiesChanged(&TypedEventHandler::new(move |_, _| {
                    let _ = a.send(Ev::Changed);
                    Ok(())
                })),
                session.PlaybackInfoChanged(&TypedEventHandler::new(move |_, _| {
                    let _ = b.send(Ev::Changed);
                    Ok(())
                })),
                session.TimelinePropertiesChanged(&TypedEventHandler::new(move |_, _| {
                    let _ = c.send(Ev::Changed);
                    Ok(())
                })),
            ]
            .map(|t| t.unwrap_or_default());
            let program = who(&id).1;
            self.list.push(Playing { id, program, session, tokens, asked: Cell::new(None) });
        }
    }
}

impl Playing {
    /// Position and length in milliseconds.
    fn timeline(&self, playing: bool) -> Option<(i64, i64)> {
        let t = self.session.GetTimelineProperties().ok()?;
        let (start, end) = (t.StartTime().ok()?.Duration, t.EndTime().ok()?.Duration);
        let mut pos = t.Position().ok()?.Duration;
        let at = t.LastUpdatedTime().ok()?.UniversalTime;
        if playing && at > 0 {
            pos += (now() - at).max(0);
        }
        let len = end - start;
        // Live streams report no length, or a nonsense one.
        if len <= 0 || len > 48 * 3_600_000 * MS {
            return Some((0, 0));
        }
        if let Some((to, report, when)) = self.asked.get() {
            if report == at && when.elapsed() < Duration::from_secs(7) {
                let passed = if playing { when.elapsed().as_millis() as i64 } else { 0 };
                return Some(((to + passed).clamp(0, len / MS), len / MS));
            }
            self.asked.set(None);
        }
        Some(((pos - start).clamp(0, len) / MS, len / MS))
    }

    pub fn player(&self) -> Option<Player> {
        let info = self.session.GetPlaybackInfo().ok()?;
        let c = info.Controls().ok()?;
        let playing = info.PlaybackStatus().ok()? == Status::Playing;
        let on = |r: Result<bool>| r.unwrap_or(false);
        let (pos, dur) = self.timeline(playing).unwrap_or((0, 0));
        let p = wait(self.session.TryGetMediaPropertiesAsync());
        let text = |r: Option<windows::core::HSTRING>| r.map(|h| h.to_string().chars().take(200).collect()).unwrap_or_default();
        Some(Player {
            id: self.id.clone(),
            name: who(&self.id).0,
            title: text(p.as_ref().and_then(|p| p.Title().ok())),
            by: text(p.as_ref().and_then(|p| p.Artist().ok())),
            playing,
            pos,
            dur,
            prev: on(c.IsPreviousEnabled()),
            next: on(c.IsNextEnabled()),
            seek: dur > 0 && on(c.IsPlaybackPositionEnabled()),
            ..Default::default()
        })
    }

    pub fn art(&self) -> Option<Vec<u8>> {
        let p = wait(self.session.TryGetMediaPropertiesAsync())?;
        let s = wait(p.Thumbnail().ok()?.OpenReadAsync())?;
        let size = s.Size().ok()?;
        if size == 0 || size > 1024 * 1024 {
            return None;
        }
        let r = DataReader::CreateDataReader(&s).ok()?;
        let load = r.LoadAsync(size as u32).ok()?;
        let end = Instant::now() + Duration::from_millis(900);
        while load.Status().ok()? == AsyncStatus::Started && Instant::now() < end {
            std::thread::sleep(Duration::from_millis(4));
        }
        let mut b = vec![0u8; load.GetResults().ok()? as usize];
        r.ReadBytes(&mut b).ok()?;
        Some(b)
    }

    pub fn toggle(&self) {
        wait(self.session.TryTogglePlayPauseAsync());
    }
    pub fn pause(&self) {
        wait(self.session.TryPauseAsync());
    }
    pub fn next(&self) {
        wait(self.session.TrySkipNextAsync());
    }
    pub fn prev(&self) {
        wait(self.session.TrySkipPreviousAsync());
    }
    pub fn seek(&self, ms: i64) {
        let Ok(t) = self.session.GetTimelineProperties() else { return };
        let start = t.StartTime().map(|t| t.Duration).unwrap_or(0);
        let report = t.LastUpdatedTime().map(|t| t.UniversalTime).unwrap_or(0);
        if wait(self.session.TryChangePlaybackPositionAsync(start + ms * MS)) == Some(true) {
            self.asked.set(Some((ms, report, Instant::now())));
        }
    }
}

#[cfg(test)]
mod tests {
    use super::who;
    #[test]
    fn names() {
        assert_eq!(who("Spotify.exe"), ("Spotify".into(), "spotify.exe".into()));
        assert_eq!(who("SpotifyAB.SpotifyMusic_zpdnekdrzrea0!Spotify").1, "spotify.exe");
        assert_eq!(who("MSEdge").0, "Edge");
        assert_eq!(who("Microsoft.ZuneMusic_8wekyb3d8bbwe!Microsoft.ZuneMusic").0, "Zunemusic");
        assert_eq!(who("foobar2000.exe"), ("Foobar2000".into(), "foobar2000.exe".into()));
    }
}
