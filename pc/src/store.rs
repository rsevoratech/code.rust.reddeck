//! This PC's identity and the paired phones, in one file only this Windows account can read.
use crate::util::{b64, protect, random, same_secret, sha256, unb64};
use serde_json::{Value, json};
use std::path::{Path, PathBuf};
use std::time::{Duration, Instant};

pub struct Phone {
    pub id: String,
    pub name: String,
    hash: [u8; 32],
}

pub struct Store {
    file: PathBuf,
    pub cert: Vec<u8>,
    pub key: Vec<u8>,
    pub phones: Vec<Phone>,
    /// The film folder, when another than the usual one was chosen.
    pub films: Option<String>,
    /// Whether paired phones may move the pointer.
    pub remote: bool,
}

pub const MAX_PHONES: usize = 4;

impl Store {
    pub fn open(dir: &Path) -> Result<Store, String> {
        std::fs::create_dir_all(dir).map_err(|e| e.to_string())?;
        let file = dir.join("red-deck.dat");
        if file.exists() {
            // A file that is there but unreadable is an error: replacing it would silently unpair.
            let raw = std::fs::read(&file).map_err(|e| e.to_string())?;
            return Self::parse(&file, &raw).ok_or_else(|| format!("{} is damaged", file.display()));
        }
        let key = rcgen::KeyPair::generate().map_err(|e| e.to_string())?;
        let cert = rcgen::CertificateParams::new(vec!["red-deck".to_string()])
            .and_then(|p| p.self_signed(&key))
            .map_err(|e| e.to_string())?;
        let s = Store { file, cert: cert.der().to_vec(), key: key.serialize_der(), phones: vec![], films: None, remote: false };
        s.save()?;
        Ok(s)
    }

    fn parse(file: &Path, raw: &[u8]) -> Option<Store> {
        let v: Value = serde_json::from_slice(&protect(raw, false)?).ok()?;
        let mut phones = vec![];
        for p in v["phones"].as_array()? {
            phones.push(Phone {
                id: p["id"].as_str()?.into(),
                name: p["name"].as_str()?.into(),
                hash: unb64(p["hash"].as_str()?)?.try_into().ok()?,
            });
        }
        Some(Store { file: file.into(), cert: unb64(v["cert"].as_str()?)?, key: unb64(v["key"].as_str()?)?, phones, films: v["films"].as_str().map(String::from), remote: v["remote"] == true })
    }

    fn save(&self) -> Result<(), String> {
        let phones: Vec<Value> =
            self.phones.iter().map(|p| json!({"id": p.id, "name": p.name, "hash": b64(&p.hash)})).collect();
        let v = json!({"cert": b64(&self.cert), "key": b64(&self.key), "phones": phones, "films": self.films, "remote": self.remote});
        let data = protect(v.to_string().as_bytes(), true).ok_or("Windows could not protect the data")?;
        let tmp = self.file.with_extension("new");
        std::fs::write(&tmp, data).and_then(|_| std::fs::rename(&tmp, &self.file)).map_err(|e| e.to_string())
    }

    pub fn fingerprint(&self) -> [u8; 32] {
        sha256(&self.cert)
    }

    /// Adds a phone and returns the id and key it signs in with. Only the key's hash is kept.
    pub fn add_phone(&mut self, name: &str) -> Result<(String, String), String> {
        if self.phones.len() >= MAX_PHONES {
            return Err("too many phones".into());
        }
        let (id, key) = (b64(&random::<9>()), b64(&random::<32>()));
        self.phones.push(Phone { id: id.clone(), name: clean_name(name), hash: sha256(key.as_bytes()) });
        if let Err(e) = self.save() {
            self.phones.pop();
            return Err(e);
        }
        Ok((id, key))
    }

    pub fn check(&self, id: &str, key: &str) -> Option<&Phone> {
        let h = sha256(key.as_bytes());
        self.phones.iter().find(|p| p.id == id && same_secret(&p.hash, &h))
    }

    pub fn set_films(&mut self, folder: String) -> Result<(), String> {
        self.films = Some(folder);
        self.save()
    }

    pub fn set_remote(&mut self, on: bool) -> Result<(), String> {
        self.remote = on;
        self.save()
    }

    pub fn forget_all(&mut self) -> Result<(), String> {
        self.phones.clear();
        self.remote = false; // the next phone has to be allowed anew
        self.save()
    }
}

fn clean_name(s: &str) -> String {
    let n: String = s.chars().filter(|c| !c.is_control()).take(32).collect();
    if n.trim().is_empty() { "Phone".into() } else { n.trim().into() }
}

/// The code inside the QR picture: works once, for two minutes, and stops after three wrong tries.
pub struct Pairing {
    pub code: String,
    until: Instant,
    wrong: u8,
}

pub const PAIR_TIME: Duration = Duration::from_secs(120);

impl Pairing {
    pub fn new() -> Pairing {
        Pairing { code: b64(&random::<16>()).trim_end_matches('=').into(), until: Instant::now() + PAIR_TIME, wrong: 0 }
    }
    pub fn alive(&self) -> bool {
        self.wrong < 3 && Instant::now() < self.until
    }
}

/// Uses up the code if it is right.
pub fn try_code(p: &mut Option<Pairing>, code: &str) -> bool {
    let Some(x) = p.as_mut() else { return false };
    let ok = x.alive() && same_secret(x.code.as_bytes(), code.as_bytes());
    if !ok {
        x.wrong += 1;
    }
    if ok || !x.alive() {
        *p = None;
    }
    ok
}

#[cfg(test)]
mod tests {
    use super::*;
    fn dir(n: &str) -> PathBuf {
        let d = std::env::temp_dir().join(format!("red-deck-test-{}-{n}", std::process::id()));
        let _ = std::fs::remove_dir_all(&d);
        d
    }
    #[test]
    fn phones_survive_a_restart_and_keys_are_checked() {
        let d = dir("store");
        let (id, key, print) = {
            let mut s = Store::open(&d).unwrap();
            let (id, key) = s.add_phone("vivo\n1818").unwrap();
            (id, key, s.fingerprint())
        };
        let mut s = Store::open(&d).unwrap();
        assert_eq!(s.fingerprint(), print);
        assert_eq!(s.check(&id, &key).unwrap().name, "vivo1818");
        assert!(s.check(&id, "wrong").is_none());
        assert!(s.check("wrong", &key).is_none());
        assert!(!s.remote);
        s.set_remote(true).unwrap();
        assert!(Store::open(&d).unwrap().remote);
        s.forget_all().unwrap();
        let s = Store::open(&d).unwrap();
        assert!(s.check(&id, &key).is_none() && !s.remote);
        std::fs::remove_dir_all(&d).unwrap();
    }
    #[test]
    fn damaged_file_is_not_replaced() {
        let d = dir("damaged");
        std::fs::create_dir_all(&d).unwrap();
        std::fs::write(d.join("red-deck.dat"), b"garbage").unwrap();
        assert!(Store::open(&d).is_err());
        assert_eq!(std::fs::read(d.join("red-deck.dat")).unwrap(), b"garbage");
        std::fs::remove_dir_all(&d).unwrap();
    }
    #[test]
    fn code_works_once_and_stops_after_three_wrong_tries() {
        let mut p = Some(Pairing::new());
        let code = p.as_ref().unwrap().code.clone();
        assert!(!try_code(&mut p, "x"));
        assert!(try_code(&mut p, &code));
        assert!(!try_code(&mut p, &code));
        let mut p = Some(Pairing::new());
        let code = p.as_ref().unwrap().code.clone();
        for _ in 0..3 {
            assert!(!try_code(&mut p, "x"));
        }
        assert!(!try_code(&mut p, &code));
        let mut p = Some(Pairing { code: "a".into(), until: Instant::now() - Duration::from_secs(1), wrong: 0 });
        assert!(!try_code(&mut p, "a"));
    }
}
