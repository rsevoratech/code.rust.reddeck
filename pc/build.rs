//! Draws the icon and puts it into the program file, so no picture or resource tool is needed.
//! It is a letter D that is also a dial, with the rest of the deck behind it. The phone's copy of the shape is in
//! phone/res/drawable/icon_front.xml, in the same units: the plate covers 18 to 90 of 108.
use std::{env, fs, path::Path};

const SIZES: [usize; 6] = [16, 20, 24, 32, 48, 96];

/// The colour at one point, or nothing beside the plate.
fn at(x: f32, y: f32, small: bool) -> Option<[f32; 3]> {
    let near = |x: f32, y: f32, cx: f32, cy: f32, r: f32| (x - cx).powi(2) + (y - cy).powi(2) <= r * r;
    let (dx, dy) = (((x - 54.0).abs() - 18.0).max(0.0), ((y - 54.0).abs() - 18.0).max(0.0));
    if dx * dx + dy * dy > 18.0 * 18.0 {
        return None;
    }
    let shade = ((x - 39.0).hypot(y - 28.0) / 65.0).min(1.0);
    let plate = [58.0 - 40.0 * shade, 29.0 - 18.0 * shade, 32.0 - 20.0 * shade];
    // Small icons show the shape larger and leave the last layer out.
    let (x, y) = if small { ((x - 54.0) / 1.24 + 51.0, (y - 54.0) / 1.24 + 54.0) } else { (x, y) };
    // The mark on the dial: the distance to a short line at 45 degrees.
    let t = ((x - 45.5 + 54.0 - y) / 2.0).clamp(2.44, 5.35);
    if near(x, y, 45.5 + t, 54.0 - t, if small { 2.0 } else { 1.65 }) {
        return Some([210.0, 50.0, 47.0]);
    }
    if near(x, y, 45.5, 54.0, 10.8) {
        return Some([255.0, 246.0, 242.0]);
    }
    let up = (y - 54.0).abs();
    let straight = (28.0..=45.5).contains(&x) && up <= 22.0 && near(x.min(33.0), up.max(17.0), 33.0, 17.0, 5.0);
    if straight || x > 45.5 && near(x, y, 45.5, 54.0, 22.0) {
        return Some([255.0, 90.0, 77.0]);
    }
    if x > 55.5 && near(x, y, 55.5, 54.0, 18.3) && !near(x, y, 45.5, 54.0, 24.4) {
        return Some([188.0, 62.0, 58.0]);
    }
    if !small && x > 64.5 && near(x, y, 64.5, 54.0, 15.0) && !near(x, y, 55.5, 54.0, 20.7) {
        return Some([128.0, 40.0, 45.0]);
    }
    Some(plate)
}

/// One size the way icon files hold it: a header, the rows from the bottom up, and an empty mask.
fn picture(n: usize) -> Vec<u8> {
    let mut out = vec![];
    for v in [40, n as u32, 2 * n as u32, 1 | 32 << 16, 0, 0, 0, 0, 0, 0] {
        out.extend(v.to_le_bytes());
    }
    const FINE: usize = 8;
    for y in (0..n).rev() {
        for x in 0..n {
            let (mut sum, mut hits) = ([0.0; 3], 0.0);
            for i in 0..FINE * FINE {
                let p = |a: usize, b: usize| 18.0 + 72.0 * (a as f32 + (b as f32 + 0.5) / FINE as f32) / n as f32;
                if let Some(c) = at(p(x, i % FINE), p(y, i / FINE), n <= 24) {
                    hits += 1.0;
                    (0..3).for_each(|k| sum[k] += c[k]);
                }
            }
            let part = |k: usize| if hits > 0.0 { (sum[k] / hits) as u8 } else { 0 };
            out.extend([part(2), part(1), part(0), (hits * 255.0 / (FINE * FINE) as f32) as u8]);
        }
    }
    out.resize(out.len() + n.div_ceil(32) * 4 * n, 0);
    out
}

/// One entry of a Windows resource file.
fn entry(kind: u16, id: u16, data: &[u8]) -> Vec<u8> {
    let word = |v: u16| if kind == 0 { 0 } else { v };
    let mut out = [(data.len() as u32).to_le_bytes(), 32u32.to_le_bytes()].concat();
    for v in [0xffff, kind, 0xffff, id, 0, 0, word(0x1010), 0, 0, 0, 0, 0] {
        out.extend(v.to_le_bytes());
    }
    out.extend(data);
    out.resize(out.len().next_multiple_of(4), 0);
    out
}

fn main() {
    println!("cargo:rerun-if-changed=build.rs");
    let (mut file, mut group) = (entry(0, 0, &[]), vec![0, 0, 1, 0, SIZES.len() as u8, 0]);
    for (i, n) in SIZES.into_iter().enumerate() {
        let p = picture(n);
        group.extend([n as u8, n as u8, 0, 0, 1, 0, 32, 0]);
        group.extend((p.len() as u32).to_le_bytes());
        group.extend((i as u16 + 1).to_le_bytes());
        file.extend(entry(3, i as u16 + 1, &p)); // 3: a picture, 14: the list of them
    }
    file.extend(entry(14, 1, &group));
    let to = Path::new(&env::var("OUT_DIR").unwrap()).join("icon.res");
    fs::write(&to, file).unwrap();
    println!("cargo:rustc-link-arg-bins={}", to.display());
}
