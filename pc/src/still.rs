//! Judges the pictures a film could have, and prepares the best one: black bars off, a face found, small enough to
//! send. All of it with what Windows brings along, on this PC.
use crate::media::wait_for as wait;
use windows::Graphics::Imaging::*;
use windows::Media::FaceAnalysis::FaceDetector;
use windows::Storage::Streams::{Buffer, DataReader, DataWriter, InMemoryRandomAccessStream};

/// A picture this good is taken at once; the best possible is 3.
pub const GOOD: f32 = 2.2;
/// Too dark or too empty to show at all.
const POOR: f32 = 0.35;
/// So wide is a picture looked at, and so wide is it sent.
const LOOK: u32 = 640;
const WIDE: u32 = 1280;

pub struct Still {
    decoder: BitmapDecoder,
    /// Left, top, width and height of what is not black bars, in the picture's own points.
    part: [u32; 4],
    /// Where a face is, or else the middle, in thousandths of that part.
    eye: [u32; 2],
    pub score: f32,
}

/// Kept while pictures are being made, because it takes a while to load.
pub fn detector() -> Option<FaceDetector> {
    wait(FaceDetector::CreateAsync(), 5000)
}

fn open(data: &[u8]) -> Option<BitmapDecoder> {
    let s = InMemoryRandomAccessStream::new().ok()?;
    let w = DataWriter::CreateDataWriter(&s).ok()?;
    w.WriteBytes(data).ok()?;
    w.StoreAsync().and_then(|o| o.join()).ok()?;
    w.DetachStream().ok()?;
    s.Seek(0).ok()?;
    wait(BitmapDecoder::CreateAsync(&s), 3000)
}

pub fn judge(data: &[u8], faces: Option<&FaceDetector>) -> Option<Still> {
    let decoder = open(data)?;
    let (w, h) = (decoder.PixelWidth().ok()?, decoder.PixelHeight().ok()?);
    if w < 64 || h < 64 || w > 8000 || h > 8000 {
        return None;
    }
    let sw = w.min(LOOK);
    let sh = (h * sw / w).max(1);
    let t = BitmapTransform::new().ok()?;
    t.SetScaledWidth(sw).ok()?;
    t.SetScaledHeight(sh).ok()?;
    t.SetInterpolationMode(BitmapInterpolationMode::Fant).ok()?;
    // Windows makes no gray one straight from a file.
    let color = wait(
        decoder.GetSoftwareBitmapTransformedAsync(
            BitmapPixelFormat::Bgra8,
            BitmapAlphaMode::Ignore,
            &t,
            ExifOrientationMode::IgnoreExifOrientation,
            ColorManagementMode::DoNotColorManage,
        ),
        5000,
    )?;
    let gray = SoftwareBitmap::Convert(&color, BitmapPixelFormat::Gray8).ok()?;
    let px = bytes(&gray, sw * sh)?;
    let [l, u, pw, ph] = trim(&px, sw as usize, sh as usize);
    // The largest face counts, when it is inside the picture.
    let mut face: Option<(f32, f32, f32)> = None;
    for f in faces.and_then(|d| wait(d.DetectFacesAsync(&gray), 5000)).into_iter().flatten() {
        let Ok(b) = f.FaceBox() else { continue };
        let (x, y) = (b.X as f32 + b.Width as f32 / 2.0 - l as f32, b.Y as f32 + b.Height as f32 / 2.0 - u as f32);
        let inside = x > 0.0 && y > 0.0 && x < pw as f32 && y < ph as f32;
        if inside && face.is_none_or(|f| b.Width as f32 > f.2) {
            face = Some((x, y, b.Width as f32));
        }
    }
    let score = score(&px, sw as usize, [l, u, pw, ph], face.map_or(0.0, |f| f.2 / pw as f32));
    let eye = face.map_or([500, 450], |f| [(f.0 * 1000.0 / pw as f32) as u32, (f.1 * 1000.0 / ph as f32) as u32]);
    let full = |n: usize| n as u32 * w / sw;
    let part = [full(l), full(u), full(pw).min(w - full(l)), full(ph).min(h - full(u))];
    (score > POOR).then_some(Still { decoder, part, eye, score })
}

fn bytes(b: &SoftwareBitmap, n: u32) -> Option<Vec<u8>> {
    let to = Buffer::Create(n).ok()?;
    b.CopyToBuffer(&to).ok()?;
    let mut v = vec![0; to.Length().ok()? as usize];
    DataReader::FromBuffer(&to).ok()?.ReadBytes(&mut v).ok()?;
    (v.len() == n as usize).then_some(v)
}

/// What is left without black bars: left, top, width, height.
fn trim(px: &[u8], w: usize, h: usize) -> [usize; 4] {
    let row = |y: usize| px[y * w..(y + 1) * w].iter().all(|p| *p < 24);
    let col = |x: usize| (0..h).all(|y| px[y * w + x] < 24);
    let (mut t, mut l) = (0, 0);
    while t < h * 22 / 100 && row(t) && row(h - 1 - t) {
        t += 1;
    }
    while l < w * 30 / 100 && col(l) && col(w - 1 - l) {
        l += 1;
    }
    // The edge itself is half black.
    let (t, l) = (if t > 0 { t + 1 } else { 0 }, if l > 0 { l + 1 } else { 0 });
    [l, t, w - 2 * l, h - 2 * t]
}

/// Light, contrast and sharpness, up to 1.8 together, and up to 1.2 for a face. `face` is its part of the width.
fn score(px: &[u8], w: usize, [l, t, pw, ph]: [usize; 4], face: f32) -> f32 {
    let (mut n, mut sum, mut square, mut edge) = (0u64, 0u64, 0u64, 0u64);
    for y in (t..t + ph).step_by(2) {
        let r = &px[y * w + l..y * w + l + pw];
        for x in (1..pw).step_by(2) {
            let p = r[x] as u64;
            (n, sum, square) = (n + 1, sum + p, square + p * p);
            edge += p.abs_diff(r[x - 1] as u64);
        }
    }
    let n = n.max(1) as f32;
    let mean = sum as f32 / n;
    let dev = (square as f32 / n - mean * mean).max(0.0).sqrt();
    let up = |v: f32| v.clamp(0.0, 1.0);
    let light = up((mean - 16.0) / 40.0) * up((240.0 - mean) / 40.0);
    light * (up(dev / 45.0) + 0.8 * up(edge as f32 / n / 5.0) + 1.2 * up(face / 0.09))
}

impl Still {
    /// The finished JPEG. Where the face is stands in its comment, so it is never apart from the picture.
    pub fn jpeg(&self) -> Option<Vec<u8>> {
        let [l, t, w, h] = self.part;
        let (dw, dh) = (self.decoder.PixelWidth().ok()?, self.decoder.PixelHeight().ok()?);
        let to = WIDE.min(w);
        let s = |n: u32| (n as u64 * to as u64 / w as u64) as u32;
        let (tw, th) = (to, s(h).max(1));
        let f = BitmapTransform::new().ok()?;
        f.SetScaledWidth(s(dw).max(s(l) + tw)).ok()?;
        f.SetScaledHeight(s(dh).max(s(t) + th)).ok()?;
        f.SetInterpolationMode(BitmapInterpolationMode::Fant).ok()?;
        f.SetBounds(BitmapBounds { X: s(l), Y: s(t), Width: tw, Height: th }).ok()?;
        let (exif, color) = (ExifOrientationMode::IgnoreExifOrientation, ColorManagementMode::DoNotColorManage);
        let px = wait(self.decoder.GetPixelDataTransformedAsync(BitmapPixelFormat::Bgra8, BitmapAlphaMode::Ignore, &f, exif, color), 8000)?;
        let px = px.DetachPixelData().ok()?;
        comment(encode(&px, tw, th)?, &format!("eye {} {}", self.eye[0], self.eye[1]))
    }
}

/// Points in blue, green, red and nothing, as a JPEG.
pub fn encode(px: &[u8], w: u32, h: u32) -> Option<Vec<u8>> {
    let out = InMemoryRandomAccessStream::new().ok()?;
    let e = wait(BitmapEncoder::CreateAsync(BitmapEncoder::JpegEncoderId().ok()?, &out), 3000)?;
    e.SetPixelData(BitmapPixelFormat::Bgra8, BitmapAlphaMode::Ignore, w, h, 96.0, 96.0, px).ok()?;
    e.FlushAsync().and_then(|a| a.join()).ok()?;
    let n = out.Size().ok()? as u32;
    let r = DataReader::CreateDataReader(&out.GetInputStreamAt(0).ok()?).ok()?;
    r.LoadAsync(n).and_then(|o| o.join()).ok()?;
    let mut v = vec![0; n as usize];
    r.ReadBytes(&mut v).ok()?;
    Some(v)
}

/// Puts a comment right behind the start of a JPEG.
fn comment(mut jpeg: Vec<u8>, text: &str) -> Option<Vec<u8>> {
    if !jpeg.starts_with(&[0xff, 0xd8]) {
        return None;
    }
    let n = text.len() + 2;
    let mut c = vec![0xff, 0xfe, (n >> 8) as u8, n as u8];
    c.extend(text.as_bytes());
    jpeg.splice(2..2, c);
    Some(jpeg)
}

#[cfg(test)]
mod tests {
    use super::*;
    /// Stripes on gray, with bars of black above and below.
    fn sample(w: usize, h: usize, bar: usize, light: u8) -> Vec<u8> {
        (0..w * h).map(|i| if i / w < bar || i / w >= h - bar { 3 } else if i % w % 14 < 7 { light } else { light.saturating_add(90) }).collect()
    }
    #[test]
    fn bars_are_found() {
        assert_eq!(trim(&sample(100, 60, 8, 60), 100, 60), [0, 9, 100, 42]);
        assert_eq!(trim(&sample(100, 60, 0, 60), 100, 60), [0, 0, 100, 60]);
    }
    #[test]
    fn dark_and_empty_ones_lose() {
        let all = [0, 0, 100, 60];
        let s = |light, face| score(&sample(100, 60, 0, light), 100, all, face);
        assert!(score(&[2; 6000], 100, all, 0.0) < POOR && score(&[120; 6000], 100, all, 0.0) < POOR);
        assert!(s(60, 0.0) > POOR && s(60, 0.0) < GOOD && s(60, 0.12) > GOOD && s(60, 0.12) < 3.01);
        assert!(s(0, 0.0) < s(60, 0.0));
    }
    #[test]
    fn a_picture_is_trimmed_and_remembers_its_eye() {
        unsafe {
            windows::Win32::System::Com::CoIncrementMTAUsage().unwrap();
        }
        // A bitmap file as Windows reads it, 200 x 120 with bars of 16.
        let gray = sample(200, 120, 16, 60);
        let mut f = vec![b'B', b'M'];
        for n in [54 + 200 * 120 * 4, 0, 54, 40, 200, 120, 1 | 32 << 16, 0, 0, 0, 0, 0, 0u32] {
            f.extend(n.to_le_bytes());
        }
        f.extend(gray.iter().flat_map(|p| [*p, *p, *p, 255]));
        let s = judge(&f, None).unwrap();
        assert_eq!((s.part, s.eye), ([0, 17, 200, 86], [500, 450]));
        let j = s.jpeg().unwrap();
        assert_eq!(&j[..17], b"\xff\xd8\xff\xfe\x00\x0deye 500 450");
        let again = open(&j).unwrap();
        assert_eq!((again.PixelWidth().unwrap(), again.PixelHeight().unwrap()), (200, 86));
        assert!(judge(b"no picture", None).is_none());
    }
    /// Shows what is thought of pictures: set LOOK_AT to a folder, cargo test pictures_are_judged -- --ignored --nocapture
    #[test]
    #[ignore]
    fn pictures_are_judged() {
        unsafe {
            windows::Win32::System::Com::CoIncrementMTAUsage().unwrap();
        }
        let d = detector();
        for e in std::fs::read_dir(std::env::var("LOOK_AT").unwrap()).unwrap().flatten() {
            let t = std::time::Instant::now();
            let s = std::fs::read(e.path()).ok().and_then(|b| judge(&b, d.as_ref()));
            println!("{:?} {:?} {:?}", e.file_name(), s.map(|s| (s.score, s.eye, s.part)), t.elapsed());
        }
    }
}
